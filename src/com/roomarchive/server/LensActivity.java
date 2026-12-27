package com.roomarchive.server;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.PermissionRequest;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** 看见 · LENS 网页版：直接加载用户指定的识别网页，保留摄像头权限与页面交互。 */
public class LensActivity extends BaseActivity {
    private static final String SP = "ik_lens";
    private String url;
    private WebView web;
    private ProgressBar bar;
    private android.widget.TextView errorView;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        Tools.applyStatusBar(this);
        String saved = getSharedPreferences(SP, MODE_PRIVATE).getString("url", null);
        if (saved == null) {
            try { PluginGate.ensure(this, "lens"); } catch (Throwable ignored) {}
        }
        url = saved != null ? saved : defaultUrl();
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070B10);
        web = new WebView(this);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, dp(2), android.view.Gravity.TOP);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        root.addView(bar, blp);

        errorView = new android.widget.TextView(this);
        errorView.setText("内置识别页打不开\n点这里重试，长按可更换地址");
        errorView.setTextSize(14);
        errorView.setTextColor(0xFFE5EDF7);
        errorView.setGravity(android.view.Gravity.CENTER);
        errorView.setBackgroundColor(0xEE070B10);
        errorView.setVisibility(View.GONE);
        errorView.setOnClickListener(v -> {
            errorView.setVisibility(View.GONE);
            web.loadUrl(url);
        });
        errorView.setOnLongClickListener(v -> {
            final android.widget.EditText input = new android.widget.EditText(this);
            input.setText(url);
            input.setTextSize(13);
            new android.app.AlertDialog.Builder(this)
                    .setTitle("自定义网页地址")
                    .setView(input)
                    .setPositiveButton(I18n.t("加载"), (d, w) -> {
                        String u = input.getText().toString().trim();
                        if (!u.startsWith("http")) u = "https://" + u;
                        url = u;
                        getSharedPreferences(SP, MODE_PRIVATE).edit().putString("url", u).apply();
                        errorView.setVisibility(View.GONE);
                        web.loadUrl(u);
                    })
                    .setNegativeButton("恢复默认", (d, w) -> {
                        url = defaultUrl();
                        getSharedPreferences(SP, MODE_PRIVATE).edit().remove("url").apply();
                        web.loadUrl(url);
                    })
                    .show();
            return true;
        });
        root.addView(errorView, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setAllowFileAccess(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setAllowUniversalAccessFromFileURLs(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setUserAgentString(ws.getUserAgentString() + " IKToolbox/5.5.3");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) { return false; }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                try {
                    if (request == null || request.getUrl() == null) return null;
                    String host = request.getUrl().getHost();
                    if (!"ik.local".equalsIgnoreCase(host)) return null;
                    String path = request.getUrl().getPath();
                    if (path == null || !path.startsWith("/lens/")) return null;
                    String rel = path.substring(1);
                    InputStream is = null;
                    try { is = PluginManager.open(LensActivity.this, "lens", rel); } catch (Throwable ignored) {}
                    if (is == null) {
                        try { is = getAssets().open(rel); } catch (Throwable ignored) {}
                    }
                    if (is == null) {
                        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                                cors(), new ByteArrayInputStream("missing: ".getBytes("UTF-8")));
                    }
                    return new WebResourceResponse(mimeOf(rel), encodingOf(rel), 200, "OK", cors(), is);
                } catch (Throwable t) {
                    return null;
                }
            }
            @Override public void onPageFinished(WebView v, String u) {
                bar.setVisibility(View.GONE);
                errorView.setVisibility(View.GONE);
            }
            @Override public void onReceivedError(WebView v, android.webkit.WebResourceRequest req,
                                                  android.webkit.WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    errorView.setVisibility(View.VISIBLE);
                    bar.setVisibility(View.GONE);
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                bar.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
                bar.setProgress(p);
            }
            @Override public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    if (request.getResources() != null) request.grant(request.getResources());
                    else request.deny();
                });
            }
        });
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 7);
        }
        web.loadUrl(url);
    }

    private Map<String, String> cors() {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Access-Control-Allow-Headers", "*");
        h.put("Cache-Control", "no-cache");
        return h;
    }

    private String mimeOf(String rel) {
        String r = rel.toLowerCase(java.util.Locale.US);
        if (r.endsWith(".html") || r.endsWith(".htm")) return "text/html";
        if (r.endsWith(".js")) return "application/javascript";
        if (r.endsWith(".json")) return "application/json";
        if (r.endsWith(".css")) return "text/css";
        if (r.endsWith(".wasm")) return "application/wasm";
        if (r.endsWith(".png")) return "image/png";
        if (r.endsWith(".jpg") || r.endsWith(".jpeg")) return "image/jpeg";
        if (r.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    private String encodingOf(String rel) {
        String m = mimeOf(rel);
        if (m.startsWith("text/") || m.contains("json") || m.contains("javascript") || m.contains("svg")) return "UTF-8";
        return null;
    }

    /** 用本地 https 域名承载插件文件，避免 file:// 下 fetch 模型被 WebView 拒绝。 */
    private String defaultUrl() {
        return "https://ik.local/lens/index.html";
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == 7 && web != null) web.reload();
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (web != null) { web.stopLoading(); web.destroy(); web = null; }
        super.onDestroy();
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
