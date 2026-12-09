package com.roomarchive.server;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 魔方还原器：插件优先的单文件 HTML（3D 上色 / 六面拍照 / 实时扫描 / 自动求解）。
 * 已安装 cube 插件时读取 files/plugins/cube/cube.html，未安装才回退内置 assets；
 * 页面仍用 https://ik.local/ 作为 base URL，保证 WebView 里 getUserMedia 处于安全上下文；
 * 摄像头权限走 WebChromeClient.onPermissionRequest + 系统 CAMERA 运行时权限。
 */
public class CubeActivity extends BaseActivity {

    private static final int REQ_CAMERA = 7301;
    private WebView web;
    private ProgressBar loading;
    private PermissionRequest pendingCameraRequest;
    private boolean backPending;
    private int backToken;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, "魔方还原器");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(6, 10, 18));

        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(6, 10, 18));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        try {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        } catch (Throwable ignored) {}

        loading = new ProgressBar(this);
        loading.setIndeterminate(true);
        try {
            loading.setIndeterminateTintList(ColorStateList.valueOf(Color.rgb(14, 165, 233)));
        } catch (Throwable ignored) {}
        web.setVisibility(View.INVISIBLE);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (loading != null) loading.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (loading != null) loading.setVisibility(View.GONE);
                view.setVisibility(View.VISIBLE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    if (loading != null) loading.setVisibility(View.GONE);
                    view.setVisibility(View.VISIBLE);
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> handleWebPermission(request));
            }
        });

        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = android.view.Gravity.CENTER;
        root.addView(loading, lp);
        setContentView(root);

        String plugin = PluginManager.fileUrl(this, "cube", "cube.html");
        if (plugin != null) P0.action("魔方还原器", "使用插件版", PluginManager.installedVersion(this, "cube"));
        web.loadDataWithBaseURL("https://ik.local/", readPage(),
                "text/html", "UTF-8", null);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    private void handleWebPermission(PermissionRequest request) {
        boolean video = false;
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) {
                video = true;
                break;
            }
        }
        if (!video) {
            request.deny();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
        } else {
            pendingCameraRequest = request;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA || pendingCameraRequest == null) return;
        boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        try {
            if (ok) pendingCameraRequest.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else pendingCameraRequest.deny();
        } catch (Throwable ignored) {}
        pendingCameraRequest = null;
    }

    private String readPage() {
        try (InputStream in = PluginManager.open(this, "cube", "cube.html");
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            P0.fail("魔方还原器", "读取插件页面", t);
            return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                    + "<body style='background:#060a12;color:#f3f7ff;font-family:sans-serif;padding:28px'>"
                    + "<h2>魔方页面读取失败</h2><p style='color:#93a1b8'>请到「扩展插件」重新安装魔方，或反馈问题。</p>"
                    + "</body></html>";
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) {
            try { web.evaluateJavascript("try{window.closeCameraFromNative&&window.closeCameraFromNative()}catch(e){}", null); } catch (Throwable ignored) {}
            try { web.onPause(); web.pauseTimers(); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            try { web.onResume(); web.resumeTimers(); } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        if (backPending) return;
        backPending = true;
        final int token = ++backToken;
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(() -> {
            if (!backPending || token != backToken) return;
            backPending = false;
            if (web != null && web.canGoBack()) web.goBack();
            else finish();
        }, 600);
        final WebView view = web;
        view.evaluateJavascript(
                "(function(){try{return window.handleBackFromNative&&window.handleBackFromNative()?'1':'0'}catch(e){return '0'}})()",
                value -> {
                    if (!backPending || token != backToken) return;
                    ui.removeCallbacksAndMessages(null);
                    backPending = false;
                    if ("\"1\"".equals(value)) return;
                    if (view.canGoBack()) view.goBack();
                    else CubeActivity.super.onBackPressed();
                });
    }

    @Override
    protected void onDestroy() {
        backToken++;
        ui.removeCallbacksAndMessages(null);
        if (web != null) {
            try { web.evaluateJavascript("try{window.closeCameraFromNative&&window.closeCameraFromNative()}catch(e){}", null); } catch (Throwable ignored) {}
            try { web.stopLoading(); } catch (Throwable ignored) {}
            try { web.loadUrl("about:blank"); } catch (Throwable ignored) {}
            try { web.destroy(); } catch (Throwable ignored) {}
            web = null;
        }
        super.onDestroy();
    }
}
