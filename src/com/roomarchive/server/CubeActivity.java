package com.roomarchive.server;

import android.Manifest;
import android.app.AlertDialog;
import android.content.SharedPreferences;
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
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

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
    private boolean updateDialogShown;
    private boolean updatingPlugin;
    private AlertDialog updateProgress;
    private static final String UPDATE_PREFS = "cube_update_prompt";
    private static final long SNOOZE_MS = 24L * 60L * 60L * 1000L;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("魔方还原器"));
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

        web.loadDataWithBaseURL("https://ik.local/", readPage(),
                "text/html", "UTF-8", null);

        // 打开魔方后自动检查插件更新；只提示已安装的插件，内置页面不打扰。
        ui.postDelayed(this::beginPluginUpdateCheck, 1200L);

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
        String asset = readAssetPage();
        String plugin = readPluginPage();
        if (plugin != null) {
            String av = pageVersion(asset);
            String pv = pageVersion(plugin);
            if (compareVersion(pv, av) >= 0) {
                P0.action(I18n.t("魔方还原器"), I18n.t("使用插件版"), pv);
                return plugin;
            }
            P0.action(I18n.t("魔方还原器"), I18n.t("插件版本较旧，使用内置版"), pv + " < " + av);
        }
        return asset;
    }

    private String readAssetPage() {
        try (InputStream in = getAssets().open("cube.html");
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            P0.fail(I18n.t("魔方还原器"), I18n.t("读取内置页面"), t);
            return errorPage();
        }
    }

    private String readPluginPage() {
        java.io.File f = PluginManager.file(this, "cube", "cube.html");
        if (f == null) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            P0.fail(I18n.t("魔方还原器"), I18n.t("读取插件页面"), t);
            return null;
        }
    }

    private static String pageVersion(String html) {
        if (html == null) return "0";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("CUBE_VER\\s*=\\s*['\"]([0-9.]+)['\"]")
                .matcher(html);
        return m.find() ? m.group(1) : "0";
    }

    private static int compareVersion(String a, String b) {
        String[] aa = String.valueOf(a == null ? "" : a).replaceAll("^[vV]", "").split("[^0-9]+");
        String[] bb = String.valueOf(b == null ? "" : b).replaceAll("^[vV]", "").split("[^0-9]+");
        int n = Math.max(aa.length, bb.length);
        for (int i = 0; i < n; i++) {
            int x = 0, y = 0;
            try { if (i < aa.length && aa[i].length() > 0) x = Integer.parseInt(aa[i]); } catch (Throwable ignored) {}
            try { if (i < bb.length && bb[i].length() > 0) y = Integer.parseInt(bb[i]); } catch (Throwable ignored) {}
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    /** 交给全局插件更新器：打开魔方时只检查魔方插件，不重复实现一套下载逻辑。 */
    private void beginPluginUpdateCheck() {
        if (isFinishing()) return;
        PluginAutoUpdater.maybeCheck(this, "cube");
    }

    private void offerCubeUpdateIfAny() {
        if (isFinishing() || isDestroyed() || updatingPlugin || updateDialogShown) return;
        if (!PluginManager.isInstalled(this, "cube")) return;
        final PluginManager.Plugin p = PluginManager.find("cube");
        if (p == null || !p.compatible(PluginManager.appCode(this))) return;
        final String installed = PluginManager.installedVersion(this, "cube");
        if (compareVersion(p.version, installed) <= 0) return;
        int st = PluginManager.state(this, "cube");
        if (st == PluginManager.STATE_QUEUED || st == PluginManager.STATE_DOWNLOADING
                || st == PluginManager.STATE_INSTALLING || st == PluginManager.STATE_WAITING_WIFI) return;

        SharedPreferences sp = getSharedPreferences(UPDATE_PREFS, MODE_PRIVATE);
        if (p.version.equals(sp.getString("skip_version", ""))
                && System.currentTimeMillis() < sp.getLong("skip_until", 0L)) return;

        updateDialogShown = true;
        try {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("发现魔方插件新版本"))
                    .setMessage(I18n.t("已安装 v") + installed + I18n.t("，线上已更新到 v") + p.version + "。\n"
                            + I18n.t("更新包 ") + PluginManager.formatSize(p.bytes)
                            + I18n.t("，下载完成后自动刷新魔方页面；存档、成绩和设置都会保留。"))
                    .setPositiveButton(I18n.t("立即更新"), (d, w) -> startPluginUpdate(p))
                    .setNegativeButton(I18n.t("稍后"), (d, w) -> snoozeCubeUpdate(p.version))
                    .setOnCancelListener(d -> snoozeCubeUpdate(p.version))
                    .show();
        } catch (Throwable t) {
            updateDialogShown = false;
            P0.fail(I18n.t("魔方还原器"), I18n.t("显示插件更新提示"), t);
        }
    }

    private void startPluginUpdate(final PluginManager.Plugin p) {
        if (isFinishing() || updatingPlugin) return;
        if (PluginManager.wifiOnly(this) && !PluginManager.isWifiConnected(this)) {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("当前不是 Wi-Fi"))
                    .setMessage(I18n.t("你开启了「仅 Wi-Fi 下载」。魔方插件只有 ")
                            + PluginManager.formatSize(p.bytes) + I18n.t("，可以本次改用移动网络立即更新。"))
                    .setPositiveButton(I18n.t("本次用流量"), (d, w) -> {
                        PluginManager.setWifiOnly(this, false);
                        runPluginInstall(p);
                    })
                    .setNegativeButton(I18n.t("等 Wi-Fi"), (d, w) -> snoozeCubeUpdate(p.version))
                    .show();
            return;
        }
        runPluginInstall(p);
    }

    private void runPluginInstall(final PluginManager.Plugin p) {
        if (isFinishing() || updatingPlugin) return;
        updatingPlugin = true;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        TextView line = new TextView(this);
        line.setTextSize(12.5f);
        line.setTextColor(0xFF475569);
        line.setText("准备下载 v" + p.version + "…");
        box.addView(line);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(4));
        blp.topMargin = dp(12);
        box.addView(bar, blp);

        updateProgress = new AlertDialog.Builder(this)
                .setTitle(I18n.t("正在更新魔方插件"))
                .setView(box)
                .setCancelable(false)
                .create();
        try { updateProgress.show(); } catch (Throwable ignored) {}

        new Thread(() -> {
            try {
                PluginManager.downloadAndInstall(getApplicationContext(), p,
                        (done, total) -> runOnUiThread(() -> {
                            if (updateProgress == null || !updatingPlugin) return;
                            int pct = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
                            line.setText("下载中 " + PluginManager.formatSize(done) + " / "
                                    + PluginManager.formatSize(total) + " · " + pct + "%");
                            bar.setProgress(total > 0 ? (int) Math.min(1000, done * 1000 / total) : 0);
                        }));
                runOnUiThread(() -> finishPluginInstall(p));
            } catch (Throwable t) {
                String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                runOnUiThread(() -> failPluginInstall(p, msg));
            }
        }, "cube-plugin-install").start();
    }

    private void finishPluginInstall(PluginManager.Plugin p) {
        updatingPlugin = false;
        if (updateProgress != null) {
            try { updateProgress.dismiss(); } catch (Throwable ignored) {}
            updateProgress = null;
        }
        getSharedPreferences(UPDATE_PREFS, MODE_PRIVATE).edit()
                .remove("skip_version").remove("skip_until").apply();
        P0.action(I18n.t("魔方还原器"), I18n.t("插件自动更新完成"), "v" + p.version);
        Toast.makeText(this, I18n.t("魔方插件已更新到 v") + p.version, Toast.LENGTH_SHORT).show();
        if (web != null && !isFinishing() && !isDestroyed()) {
            web.setVisibility(View.INVISIBLE);
            web.loadDataWithBaseURL("https://ik.local/", readPage(),
                    "text/html", "UTF-8", null);
        }
    }

    private void failPluginInstall(PluginManager.Plugin p, String msg) {
        updatingPlugin = false;
        if (updateProgress != null) {
            try { updateProgress.dismiss(); } catch (Throwable ignored) {}
            updateProgress = null;
        }
        P0.fail(I18n.t("魔方还原器"), I18n.t("插件自动更新失败"), new RuntimeException(msg));
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("更新失败"))
                .setMessage(msg + I18n.t("\n已下载的部分会保留，可以重试。"))
                .setPositiveButton(I18n.t("重试"), (d, w) -> runPluginInstall(p))
                .setNegativeButton(I18n.t("稍后"), (d, w) -> snoozeCubeUpdate(p.version))
                .show();
    }

    private void snoozeCubeUpdate(String version) {
        getSharedPreferences(UPDATE_PREFS, MODE_PRIVATE).edit()
                .putString("skip_version", version)
                .putLong("skip_until", System.currentTimeMillis() + SNOOZE_MS)
                .apply();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static String errorPage() {
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                + "<body style='background:#060a12;color:#f3f7ff;font-family:sans-serif;padding:28px'>"
                + I18n.t("<h2>魔方页面读取失败</h2><p style='color:#93a1b8'>请到「扩展插件」重新安装魔方，或反馈问题。</p>")
                + "</body></html>";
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
        if (updateProgress != null) {
            try { updateProgress.dismiss(); } catch (Throwable ignored) {}
            updateProgress = null;
        }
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
