package com.larpcode.android;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.appcompat.app.AppCompatActivity;
import java.io.File;
import java.io.FileInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class MainActivity extends AppCompatActivity {
    private static final String SERVER_URL = "http://127.0.0.1:4096";
    private WebView webView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean loaded = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent serviceIntent = new Intent(this, LarpCodeService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        webView.setWebViewClient(new WebViewClient());
        setContentView(webView);

        pollStatus();
    }

    private void pollStatus() {
        if (loaded) return;
        new Thread(() -> {
            String status = readStatus();
            boolean up = isServerUp();
            handler.post(() -> {
                if (up) {
                    loaded = true;
                    webView.loadUrl(SERVER_URL);
                } else {
                    webView.loadData(
                        "<html><body style='background:#111;color:#eee;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;padding:24px;text-align:center'>"
                        + "<div><h2>LarpCode Android</h2><p style='color:#4ade80'>" + escapeHtml(status) + "</p></div></body></html>",
                        "text/html",
                        "UTF-8"
                    );
                    handler.postDelayed(this::pollStatus, 2000);
                }
            });
        }).start();
    }

    private String readStatus() {
        File f = new File(getFilesDir(), "status.txt");
        if (!f.exists()) return "Initializing...";
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int n = fis.read(data);
            return n > 0 ? new String(data, 0, n, StandardCharsets.UTF_8) : "Initializing...";
        } catch (Exception e) {
            return "Initializing...";
        }
    }

    private boolean isServerUp() {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(SERVER_URL).openConnection();
            conn.setConnectTimeout(500);
            conn.setReadTimeout(500);
            int code = conn.getResponseCode();
            return code >= 200 && code < 500;
        } catch (Exception e) {
            return false;
        }
    }

    private String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
