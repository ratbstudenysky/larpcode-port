package com.larpcode.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class LarpCodeService extends Service {
    private static final String TAG = "LarpCodeService";
    private static final String CHANNEL_ID = "larpcode_server";
    private static final String ROOTFS_URL = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.4-base-arm64.tar.gz";
    private static final String BUN_URL = "https://github.com/oven-sh/bun/releases/latest/download/bun-linux-aarch64.zip";

    private Process serverProcess;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("LarpCode")
                .setContentText("LarpCode server service active")
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .build();
        startForeground(1, notification);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LarpCode::ServerWakeLock");
            wakeLock.acquire(10 * 60 * 1000L);
        }

        new Thread(this::bootstrapAndStart).start();
    }

    private void setStatus(String msg) {
        Log.i(TAG, msg);
        try (FileOutputStream fos = new FileOutputStream(new File(getFilesDir(), "status.txt"))) {
            fos.write(msg.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private void bootstrapAndStart() {
        try {
            File filesDir = getFilesDir();
            File prootBin = new File(getApplicationInfo().nativeLibraryDir, "libproot.so");
            File rootfs = new File(filesDir, "rootfs");
            File bunBin = new File(rootfs, "root/.bun/bin/bun");
            File tmpDir = new File(filesDir, "tmp");
            if (!tmpDir.exists()) tmpDir.mkdirs();

            if (!rootfs.exists() || !new File(rootfs, "bin/bash").exists()) {
                setStatus("Downloading Ubuntu 24.04 ARM64 rootfs (~30 MB)...");
                File rootfsTarGz = new File(tmpDir, "rootfs.tar.gz");
                downloadFile(ROOTFS_URL, rootfsTarGz);
                setStatus("Extracting Ubuntu rootfs...");
                extractTarGz(rootfsTarGz, rootfs);
                rootfsTarGz.delete();

                // Configure DNS for proot
                File resolvConf = new File(rootfs, "etc/resolv.conf");
                if (resolvConf.getParentFile() != null) resolvConf.getParentFile().mkdirs();
                try (FileOutputStream fos = new FileOutputStream(resolvConf)) {
                    fos.write("nameserver 8.8.8.8\nnameserver 1.1.1.1\n".getBytes(StandardCharsets.UTF_8));
                }
            }

            if (!bunBin.exists()) {
                setStatus("Downloading Bun (linux-aarch64)...");
                File bunZip = new File(tmpDir, "bun.zip");
                downloadFile(BUN_URL, bunZip);
                setStatus("Extracting Bun...");
                extractBunFromZip(bunZip, bunBin);
                bunZip.delete();
                bunBin.setExecutable(true, false);
            }

            setStatus("Starting Bun + LarpCode server on :4096...");
            ProcessBuilder pb = new ProcessBuilder(
                prootBin.getAbsolutePath(),
                "--link2symlink",
                "-0",
                "-r", rootfs.getAbsolutePath(),
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-w", "/root",
                "/usr/bin/env", "-i",
                "HOME=/root",
                "PATH=/root/.bun/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TERM=xterm-256color",
                "/bin/bash", "-c",
                "bun -e 'Bun.serve({port:4096,fetch(){return new Response(\"<h1>LarpCode Android Ready</h1><p>Bun \"+Bun.version+\" running on ARM64 proot!</p>\",{headers:{\"content-type\":\"text/html\"}})}})'"
            );
            pb.environment().put("PROOT_TMP_DIR", tmpDir.getAbsolutePath());
            pb.environment().put("LD_LIBRARY_PATH", getApplicationInfo().nativeLibraryDir);
            pb.redirectErrorStream(true);
            serverProcess = pb.start();
            setStatus("READY");
            serverProcess.waitFor();
        } catch (Exception e) {
            Log.e(TAG, "Bootstrap/start failed", e);
            setStatus("ERROR: " + e.getMessage());
        }
    }

    private void downloadFile(String urlStr, File dest) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
    }

    private void extractBunFromZip(File zipFile, File destBun) throws Exception {
        if (destBun.getParentFile() != null) destBun.getParentFile().mkdirs();
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new java.io.FileInputStream(zipFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().endsWith("/bun")) {
                    try (FileOutputStream fos = new FileOutputStream(destBun)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = zis.read(buf)) != -1) fos.write(buf, 0, len);
                    }
                    break;
                }
            }
        }
    }

    private void extractTarGz(File tarGz, File destDir) throws Exception {
        if (!destDir.exists()) destDir.mkdirs();
        try (GZIPInputStream gis = new GZIPInputStream(new BufferedInputStream(new java.io.FileInputStream(tarGz)))) {
            byte[] header = new byte[512];
            while (readFully(gis, header, 512) == 512) {
                boolean allZero = true;
                for (byte b : header) {
                    if (b != 0) { allZero = false; break; }
                }
                if (allZero) break;

                String name = new String(header, 0, 100, StandardCharsets.UTF_8).trim();
                int nul = name.indexOf('\0');
                if (nul >= 0) name = name.substring(0, nul);
                String prefix = new String(header, 345, 155, StandardCharsets.UTF_8).trim();
                int pNul = prefix.indexOf('\0');
                if (pNul >= 0) prefix = prefix.substring(0, pNul);
                if (!prefix.isEmpty()) name = prefix + "/" + name;

                long size = parseOctal(header, 124, 12);
                byte type = header[156];
                File outFile = new File(destDir, name);

                if (type == '5') {
                    outFile.mkdirs();
                } else if (type == '0' || type == 0) {
                    if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        long remaining = size;
                        byte[] buf = new byte[8192];
                        while (remaining > 0) {
                            int toRead = (int) Math.min(buf.length, remaining);
                            int n = gis.read(buf, 0, toRead);
                            if (n <= 0) break;
                            fos.write(buf, 0, n);
                            remaining -= n;
                        }
                    }
                    int mode = (int) parseOctal(header, 100, 8);
                    if ((mode & 0100) != 0) outFile.setExecutable(true, false);
                    long pad = (512 - (size % 512)) % 512;
                    skipFully(gis, pad);
                } else {
                    long pad = ((size + 511) / 512) * 512;
                    skipFully(gis, pad);
                }
            }
        }
    }

    private int readFully(InputStream in, byte[] buf, int len) throws Exception {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) return off;
            off += n;
        }
        return off;
    }

    private void skipFully(InputStream in, long n) throws Exception {
        while (n > 0) {
            long skipped = in.skip(n);
            if (skipped <= 0) {
                if (in.read() < 0) break;
                n--;
            } else {
                n -= skipped;
            }
        }
    }

    private long parseOctal(byte[] buf, int off, int len) {
        long res = 0;
        for (int i = off; i < off + len; i++) {
            byte b = buf[i];
            if (b == 0 || b == ' ') continue;
            if (b >= '0' && b <= '7') res = (res << 3) + (b - '0');
        }
        return res;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "LarpCode Server", NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    @Override
    public void onDestroy() {
        if (serverProcess != null) serverProcess.destroy();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
