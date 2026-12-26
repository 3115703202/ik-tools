package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * 3D 建家模拟器：插件 house3d 优先（可单独更新），没装插件时直接用本体内置页兜底。
 * 页面是单文件 three.js 场景，本体只负责容器、文件访问和生命周期。
 */
public class House3DActivity extends BaseActivity {

    private WebView wv;
    private boolean loadErrorShown = false;
    private boolean pageLoaded = false;

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P0.attach(this, I18n.t("3D 建家模拟器"));

        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 建家页横竖屏都有布局，跟随系统，不锁死
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);

        PluginManager.loadCatalog(this);
        final String pluginUrl = PluginManager.fileUrl(this, "house3d", "house3d.html");
        final String pageUrl = pluginUrl != null ? pluginUrl : "file:///android_asset/house3d.html";
        final String source = pluginUrl != null ? I18n.t("插件") : I18n.t("内置");

        wv = new WebView(this);
        wv.setBackgroundColor(0xFF05080E);

        WebSettings st = wv.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setUseWideViewPort(true);
        st.setLoadWithOverviewMode(true);
        // 插件在 files/plugins 下，允许页面加载同目录的 house3d.js / three.min.js
        st.setAllowFileAccess(true);
        if (Build.VERSION.SDK_INT >= 16) {
            st.setAllowFileAccessFromFileURLs(true);
            st.setAllowUniversalAccessFromFileURLs(true);
        }
        st.setMediaPlaybackRequiresUserGesture(false);
        st.setSupportZoom(false);
        st.setBuiltInZoomControls(false);
        st.setDisplayZoomControls(false);
        st.setCacheMode(WebSettings.LOAD_NO_CACHE);
        st.setTextZoom(100);
        st.setJavaScriptCanOpenWindowsAutomatically(false);
        if (Build.VERSION.SDK_INT >= 21) {
            st.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (url != null && url.contains("house3d.html")) {
                    pageLoaded = true;
                    P0.action(I18n.t("3D 建家模拟器"), I18n.t("加载完成"), source + " · " + url);
                }
            }

            @Override public void onReceivedError(WebView view, int errorCode,
                                                  String description, String failingUrl) {
                if (failingUrl == null || !failingUrl.equals(view.getUrl())) return;
                P0.action(I18n.t("3D 建家模拟器"), I18n.t("加载失败"), failingUrl + " · " + description + " (" + errorCode + ")");
                showLoadError(description);
            }

            @Override public boolean onRenderProcessGone(WebView view,
                                                         android.webkit.RenderProcessGoneDetail detail) {
                P0.action(I18n.t("3D 建家模拟器"), I18n.t("渲染进程退出"), detail == null ? "" : detail.toString());
                showLoadError(I18n.t("渲染进程被系统回收"));
                return true;
            }
        });
        wv.setVerticalScrollBarEnabled(false);
        wv.setHorizontalScrollBarEnabled(false);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        wv.setLongClickable(false);
        wv.setOnLongClickListener(v -> true);

        wv.loadUrl(pageUrl);
        setContentView(wv);
        hideSystemBars();
    }

    private void showLoadError(String why) {
        runOnUiThread(() -> {
            if (isFinishing() || loadErrorShown) return;
            loadErrorShown = true;
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("建家页面没加载出来"))
                    .setMessage((why == null ? I18n.t("未知原因") : why)
                            + I18n.t("\n\n可以重试；如果装了扩展包，请到「下载与插件」里重新更新 3D 建家模拟器。"))
                    .setNegativeButton(I18n.t("退出"), (d, w) -> finish())
                    .setPositiveButton(I18n.t("重试"), (d, w) -> {
                        loadErrorShown = false;
                        recreate();
                    })
                    .show();
        });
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
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    public void onBackPressed() {
        if (wv == null || !pageLoaded) { finish(); return; }
        // 页面有弹层（路线卡 / 施工清单 / 结果卡）时先关弹层，别直接退出
        wv.evaluateJavascript(
                "(function(){try{var s=document.getElementById('sheet');return (s&&s.classList.contains('on'))?'1':'0';}catch(e){return '0';}})()",
                value -> {
                    if ("\"1\"".equals(value)) {
                        wv.evaluateJavascript(
                                "(function(){try{document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}));}catch(e){}})()",
                                null);
                    } else {
                        finish();
                    }
                });
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (wv != null) {
            try { wv.onPause(); wv.pauseTimers(); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wv != null) {
            try { wv.onResume(); wv.resumeTimers(); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
        if (wv != null) {
            try { wv.destroy(); } catch (Throwable ignored) {}
            wv = null;
        }
        super.onDestroy();
    }
}
