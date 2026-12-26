package com.roomarchive.server;

import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** 世界大战：真实世界地图 + 真实国家，AI 自行开战吞并 */
public class WorldWarActivity extends BaseActivity {

    private WebView wv;
    private String pageUrl;

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P0.attach(this, I18n.t("世界大战"));
        // 世界大战页面直接使用 APK 内置资源：插件目录可能缺文件/版本旧，
        // 之前 fileUrl 只认插件，插件没装好就会直接 finish，表现就是“点进去玩不了”。
        pageUrl = "file:///android_asset/worldwar.html";
        boolean bundled = false;
        try { getAssets().open("worldwar.html").close(); bundled = true; } catch (Throwable ignored) {}
        if (!bundled) {
            if (!PluginGate.ensure(this, "worldwar")) return;
            pageUrl = PluginManager.fileUrl(this, "worldwar", "worldwar.html");
            if (pageUrl == null) { finish(); return; }
        }

        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 竖屏是主布局，横屏也有专门的双栏/侧栏适配；跟随系统旋转，不再锁死
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

        wv = new WebView(this);
        wv.setBackgroundColor(0xFF070C14);

        WebSettings st = wv.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setAllowFileAccess(true);
        st.setUseWideViewPort(false);
        st.setLoadWithOverviewMode(false);
        st.setSupportZoom(false);
        st.setBuiltInZoomControls(false);
        st.setDisplayZoomControls(false);
        st.setCacheMode(WebSettings.LOAD_NO_CACHE);
        st.setTextZoom(100);
        st.setJavaScriptCanOpenWindowsAutomatically(false);
        if (Build.VERSION.SDK_INT >= 16) {
            st.setAllowFileAccessFromFileURLs(true);
            st.setAllowUniversalAccessFromFileURLs(true);
        }
        if (Build.VERSION.SDK_INT >= 21) {
            st.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        final android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        final android.widget.LinearLayout mask = new android.widget.LinearLayout(this);
        mask.setOrientation(android.widget.LinearLayout.VERTICAL);
        mask.setGravity(android.view.Gravity.CENTER);
        mask.setBackgroundColor(0xFF070C14);
        android.widget.ProgressBar pb = new android.widget.ProgressBar(this);
        pb.setIndeterminate(true);
        mask.addView(pb);
        final android.widget.TextView tip = new android.widget.TextView(this);
        tip.setText(I18n.t("正在加载世界地图…"));
        tip.setTextColor(0xFF9FB3C8);
        tip.setTextSize(13);
        tip.setGravity(android.view.Gravity.CENTER);
        tip.setPadding(0, 24, 0, 0);
        mask.addView(tip);
        final android.widget.TextView retry = new android.widget.TextView(this);
        retry.setText(I18n.t("加载失败，点此重试"));
        retry.setTextColor(0xFF6EE7FF);
        retry.setTextSize(14);
        retry.setPadding(24, 24, 24, 24);
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(v -> {
            retry.setVisibility(View.GONE);
            pb.setVisibility(View.VISIBLE);
            tip.setText(I18n.t("正在加载世界地图…"));
            wv.loadUrl(pageUrl);
        });
        mask.addView(retry);
        wrap.addView(wv);
        wrap.addView(mask, new android.widget.FrameLayout.LayoutParams(-1, -1));

        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (url == null || !url.contains("worldwar.html")) return;
                P0.action(I18n.t("世界大战"), I18n.t("加载完成"), url);
                String cb = Telemetry.getBase(WorldWarActivity.this);
                if (!cb.isEmpty()) {
                    view.evaluateJavascript("window.IK_CLOUD_BASE=" + org.json.JSONObject.quote(cb), null);
                }
                mask.animate().alpha(0f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).withEndAction(() -> {
                    mask.setVisibility(View.GONE);
                    mask.setAlpha(1f);
                }).start();
                // WebView 首次加载时窗口可能还是 0x0，页面里的 canvas 会按 0 尺寸初始化；
                // 布局完成后再强制 resize 几次，避免“有菜单、地图全黑、点不到国家”。
                for (long d : new long[]{60, 240, 600, 1200}) {
                    view.postDelayed(() -> {
                        try {
                            view.evaluateJavascript("(function(){try{if(window.IKResize)IKResize();window.dispatchEvent(new Event('resize'));}catch(e){}})()", null);
                        } catch (Throwable ignored) {}
                    }, d);
                }
            }
            @Override public void onReceivedError(WebView view, int code, String desc, String url) {
                if (url != null && url.contains("worldwar.html")) {
                    P0.action(I18n.t("世界大战"), I18n.t("加载失败"), url + " · " + desc + " (" + code + ")");
                    mask.setVisibility(View.VISIBLE);
                    mask.setAlpha(1f);
                    pb.setVisibility(View.GONE);
                    tip.setText(I18n.t("地图加载失败：") + desc);
                    retry.setVisibility(View.VISIBLE);
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (Build.VERSION.SDK_INT >= 23 && req != null && req.isForMainFrame()) {
                    String d = err == null ? I18n.t("未知错误") : String.valueOf(err.getDescription());
                    P0.action(I18n.t("世界大战"), I18n.t("加载失败"), req.getUrl() + " · " + d);
                    mask.setVisibility(View.VISIBLE);
                    mask.setAlpha(1f);
                    pb.setVisibility(View.GONE);
                    tip.setText(I18n.t("地图加载失败：") + d);
                    retry.setVisibility(View.VISIBLE);
                }
            }
        });
        wv.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                return true;
            }
        });
        wv.setVerticalScrollBarEnabled(false);
        wv.setHorizontalScrollBarEnabled(false);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        wv.setLongClickable(false);
        wv.setOnLongClickListener(v -> true);
        // 不要给 WebView 设 LAYER_TYPE_HARDWARE：部分机型/驱动上 canvas 会直接黑屏。
        // 先 setContentView 让 WebView 完成测量，再 loadUrl；否则 innerWidth/innerHeight 可能是 0。
        setContentView(wrap);
        hideSystemBars();
        wv.addJavascriptInterface(new CloudBridge(), "IKCloud");
        wv.postDelayed(() -> {
            if (wv != null) wv.loadUrl(pageUrl);
        }, 80);
    }

    /** 只负责把私有云地址交给 APK 统计模块；不读取任何设备数据。 */
    static class CloudBridge {
        @android.webkit.JavascriptInterface public void setCloudBase(String base) {
            if (App.get() != null) Telemetry.setBase(App.get(), base);
        }
        @android.webkit.JavascriptInterface public String getCloudBase() {
            return App.get() == null ? "" : Telemetry.getBase(App.get());
        }
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 19) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (wv == null) return;
        wv.animate().cancel();
        wv.setAlpha(0.35f);
        wv.animate().alpha(1f).setStartDelay(90).setDuration(UiMotion.FADE)
                .setInterpolator(UiMotion.EASE_OUT).start();
        wv.postDelayed(() -> {
            if (wv != null) {
                wv.evaluateJavascript("(function(){try{window.IKOrientation&&IKOrientation.refresh();" +
                        "if(window.IKResize)IKResize();}catch(e){}})()", null);
            }
        }, 110);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (wv != null) {
            // 后台不再推进世界，回来接着打
            wv.evaluateJavascript("(function(){try{window.dispatchEvent(new Event('blur'));}catch(e){}})()", null);
            wv.onPause();
            wv.pauseTimers();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wv != null) {
            wv.onResume();
            wv.resumeTimers();
            wv.postDelayed(() -> {
                try {
                    wv.evaluateJavascript("(function(){try{if(window.IKResize)IKResize();window.dispatchEvent(new Event('resize'));}catch(e){}})()", null);
                } catch (Throwable ignored) {}
            }, 120);
        }
    }

    @Override
    protected void onDestroy() {
        if (wv != null) {
            try { wv.stopLoading(); } catch (Throwable ignored) {}
            try { wv.destroy(); } catch (Throwable ignored) {}
            wv = null;
        }
        super.onDestroy();
    }
}
