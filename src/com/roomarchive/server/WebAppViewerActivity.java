/** 网页转应用：全屏打开（WebView 壳，顶部迷你工具条） */
package com.roomarchive.server;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

public class WebAppViewerActivity extends BaseActivity {

    private WebView wv;
    private String name;
    private String type;
    private String content;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Tools.applyStatusBar(this);
        name = getIntent().getStringExtra("name");
        type = getIntent().getStringExtra("type");
        content = getIntent().getStringExtra("content");
        if (name == null) name = "";
        if (type == null) type = "url";
        if (content == null) content = "";

        boolean dark = Tools.isDark(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(Tools.bgColor(this));

        // 顶部工具条：返回 | 标题 | 刷新
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(dark ? 0xFF1C212E : 0xFFFFFFFF);
        bar.setPadding(dp(8), dp(10), dp(8), dp(10));

        TextView back = new TextView(this);
        back.setText(I18n.t("返回"));
        back.setTextSize(15);
        back.setTextColor(Color.rgb(37, 99, 235));
        back.setPadding(dp(6), dp(4), dp(10), dp(4));
        back.setClickable(true);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        bar.addView(back);

        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setSingleLine(true);
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView refresh = new TextView(this);
        refresh.setText(I18n.t("刷新"));
        refresh.setTextSize(14);
        refresh.setTextColor(Color.rgb(37, 99, 235));
        Icons.attachToText(refresh, "refresh", Color.rgb(37, 99, 235), 14, 4);
        refresh.setPadding(dp(10), dp(4), dp(6), dp(4));
        refresh.setClickable(true);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (wv != null) wv.reload();
            }
        });
        bar.addView(refresh);

        outer.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // WebView
        wv = new WebView(this);
        wv.setBackgroundColor(Tools.bgColor(this));
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        // 本地 assets 页面（失控进化房型库）本身就是 file:// 地址，type=url 时也必须放行，
        // 否则 WebView 会直接显示 404。只放行 android_asset，外部 file:// 仍拦截。
        boolean assetPage = content != null && content.startsWith("file:///android_asset/");
        s.setAllowFileAccess("html".equals(type) || assetPage);
        s.setAllowFileAccessFromFileURLs(assetPage);
        s.setAllowUniversalAccessFromFileURLs(assetPage);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView v, String u) {
                // 外部网页不能借 file:// 读本机文件；本地 assets 内的相对资源仍可用
                if (u != null && u.startsWith("file:") && !u.startsWith("file:///android_asset/")) {
                    android.widget.Toast.makeText(WebAppViewerActivity.this,
                            I18n.t("已拦截本地文件访问"), android.widget.Toast.LENGTH_SHORT).show();
                    return true;
                }
                return false;
            }
        });
        wv.setWebChromeClient(new WebChromeClient());
        outer.addView(wv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(outer);
        load();
    }

    private void load() {
        if ("html".equals(type)) {
            wv.loadDataWithBaseURL("file:///android_asset/",
                    content, "text/html", "UTF-8", null);
        } else {
            String u = content == null ? "" : content.trim();
            if (u.startsWith("file:") && !u.startsWith("file:///android_asset/")) {
                android.widget.Toast.makeText(this, I18n.t("已拦截本地文件访问"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            // 内置 assets 页必须保持 file:/// 原样加载。旧逻辑只判断 http/https，
            // 会把它拼成 https://file///android_asset/index.html，WebView 报 ERR_NAME_NOT_RESOLVED。
            if (u.startsWith("file:///android_asset/")) {
                wv.loadUrl(u);
                return;
            }
            // 只给“看起来像域名/路径”的地址补 https，已有 scheme 的地址不要重复拼。
            if (!u.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")) u = "https://" + u;
            wv.loadUrl(u);
        }
    }

    @Override
    public void onBackPressed() {
        if (wv != null && wv.canGoBack()) {
            wv.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (wv != null) {
            wv.stopLoading();
            wv.destroy();
            wv = null;
        }
        super.onDestroy();
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
