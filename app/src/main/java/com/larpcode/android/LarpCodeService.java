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
import java.io.File;

public class LarpCodeService extends Service {
    private static final String TAG = "LarpCodeService";
    private static final String CHANNEL_ID = "larpcode_server";
    private Process serverProcess;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("LarpCode")
                .setContentText("Running Bun + LarpCode server on :4096")
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .build();
        startForeground(1, notification);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LarpCode::ServerWakeLock");
            wakeLock.acquire(10 * 60 * 1000L);
        }

        new Thread(this::startServer).start();
    }

    private void startServer() {
        try {
            File filesDir = getFilesDir();
            File prootBin = new File(filesDir, "usr/bin/proot");
            File rootfs = new File(filesDir, "rootfs");
            File tmpDir = new File(filesDir, "tmp");
            if (!tmpDir.exists()) tmpDir.mkdirs();

            if (!prootBin.exists() || !rootfs.exists()) {
                Log.w(TAG, "proot or rootfs not found in " + filesDir.getAbsolutePath());
                return;
            }

            ProcessBuilder pb = new ProcessBuilder(
                prootBin.getAbsolutePath(),
                "--link2symlink",
                "-0",
                "-r", rootfs.getAbsolutePath(),
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-w", "/opt/larpcode",
                "/usr/bin/env", "-i",
                "HOME=/root",
                "PATH=/root/.bun/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TERM=xterm-256color",
                "/root/.bun/bin/bun", "run", "dev"
            );
            pb.environment().put("PROOT_TMP_DIR", tmpDir.getAbsolutePath());
            pb.environment().put("LD_LIBRARY_PATH", new File(filesDir, "usr/lib").getAbsolutePath());
            pb.redirectErrorStream(true);
            serverProcess = pb.start();
            serverProcess.waitFor();
        } catch (Exception e) {
            Log.e(TAG, "Failed to start LarpCode server", e);
        }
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
