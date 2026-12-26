package com.roomarchive.server;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** 失控进化房型库：内置网页 + 关键词搜索 + 收藏 */
public class ShikongActivity extends BaseActivity {

    private static final String SP = "ik_shikong_fav";
    private WebView wv;

    @Override protected void onPause() {
        super.onPause();
        if (wv != null) { try { wv.onPause(); } catch (Throwable ignored) {} }
    }

    @Override protected void onResume() {
        super.onResume();
        if (wv != null) { try { wv.onResume(); } catch (Throwable ignored) {} }
    }

    @Override protected void onDestroy() {
        if (wv != null) {
            try { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy(); } catch (Throwable ignored) {}
            wv = null;
        }
        super.onDestroy();
    }
    private EditText search;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!PluginGate.ensure(this, "shikong")) return;
        String portalUrl = PluginManager.fileUrl(this, "shikong", "index.html");
        if (portalUrl == null) { finish(); return; }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1020);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Tools.dp(this, 12), Tools.dp(this, 8), Tools.dp(this, 12), Tools.dp(this, 8));
        bar.setBackgroundColor(0xFF111A2B);

        search = new EditText(this);
        search.setHint(I18n.t("搜房型名 / 编号"));
        search.setHintTextColor(0xFF7C8AA0);
        search.setTextColor(Color.WHITE);
        search.setTextSize(14);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        bar.addView(search, new LinearLayout.LayoutParams(0, -2, 1));

        TextView go = chip(I18n.t("搜索"));
        go.setOnClickListener(v -> doSearch(search.getText().toString().trim()));
        bar.addView(go);
        TextView fav = chip(I18n.t("收藏"));
        fav.setOnClickListener(v -> addFav());
        bar.addView(fav);
        TextView list = chip(I18n.t("收藏夹"));
        list.setOnClickListener(v -> showFav());
        bar.addView(list);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        wv = new WebView(this);
        WebSettings st = wv.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setAllowFileAccess(true);
        st.setAllowFileAccessFromFileURLs(true);
        st.setAllowUniversalAccessFromFileURLs(true);
        st.setUseWideViewPort(true);
        st.setLoadWithOverviewMode(true);
        st.setBuiltInZoomControls(true);
        st.setDisplayZoomControls(false);
        st.setJavaScriptCanOpenWindowsAutomatically(true);
        st.setUserAgentString(st.getUserAgentString() + " MicroMessenger/8.0.40");
        wv.setWebChromeClient(new android.webkit.WebChromeClient());
        wv.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (u == null) return false;
                if (u.startsWith("file://") || u.startsWith("about:") || u.startsWith("javascript:")) return false;
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    try {
                        Intent it = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u));
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(it);
                        return true;
                    } catch (Throwable ignored) {}
                }
                return false;
            }
            @Override public void onReceivedError(WebView v, android.webkit.WebResourceRequest req,
                                                  android.webkit.WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    Toast.makeText(ShikongActivity.this, I18n.t("链接打不开，已尝试外部浏览器"), Toast.LENGTH_SHORT).show();
                }
            }
        });
        wv.loadUrl(portalUrl);
        root.addView(wv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private TextView chip(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(0xFF6EE7FF);
        t.setPadding(Tools.dp(this, 10), Tools.dp(this, 6), Tools.dp(this, 10), Tools.dp(this, 6));
        return t;
    }

    private void doSearch(final String q) {
        if (q.isEmpty()) { Toast.makeText(this, I18n.t("输入关键词再搜"), Toast.LENGTH_SHORT).show(); return; }
        String js = "(function(){var q=" + jsStr(q) + ".toLowerCase();"
                + "var as=document.querySelectorAll('a,li,div.card,tr');var hit=0,first=null;"
                + "as.forEach(function(el){if(el.children.length>6)return;"
                + "var t=(el.innerText||'').toLowerCase();"
                + "if(t.indexOf(q)>=0){hit++;el.style.outline='2px solid #f59e0b';if(!first)first=el;}"
                + "else{el.style.outline='';}});"
                + "if(first)first.scrollIntoView({block:'center'});"
                + "window.__ikHit=hit;})()";
        wv.evaluateJavascript(js, v -> Toast.makeText(this, I18n.t("命中 ") + v + I18n.t(" 处"), Toast.LENGTH_SHORT).show());
    }

    private void addFav() {
        wv.evaluateJavascript("(function(){return JSON.stringify({u:location.href,t:(document.title||'房型库')});})()", v -> {
            try {
                String raw = v;
                if (raw != null && raw.startsWith("\"") && raw.endsWith("\"")) {
                    raw = raw.substring(1, raw.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
                }
                org.json.JSONObject o = new org.json.JSONObject(raw);
                SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
                org.json.JSONArray arr = new org.json.JSONArray(sp.getString("items", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    if (o.optString("u").equals(arr.optJSONObject(i).optString("u"))) {
                        Toast.makeText(this, I18n.t("已经在收藏夹里"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                arr.put(o);
                sp.edit().putString("items", arr.toString()).apply();
                Toast.makeText(this, I18n.t("已收藏"), Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, I18n.t("收藏失败：") + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showFav() {
        final SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
        final org.json.JSONArray arr;
        final List<String> names = new ArrayList<>();
        final List<String> urls = new ArrayList<>();
        try {
            arr = new org.json.JSONArray(sp.getString("items", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                names.add(o.optString("t", I18n.t("未命名")));
                urls.add(o.optString("u"));
            }
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("收藏夹读取失败"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (names.isEmpty()) { Toast.makeText(this, I18n.t("收藏夹是空的"), Toast.LENGTH_SHORT).show(); return; }
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t("收藏夹"))
                .setItems(names.toArray(new String[0]), (d, i) -> wv.loadUrl(urls.get(i)))
                .setNeutralButton(I18n.t("清空"), (d, w) -> sp.edit().remove("items").apply())
                .show();
    }

    private String jsStr(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    @Override public void onBackPressed() {
        if (wv != null && wv.canGoBack()) { wv.goBack(); return; }
        super.onBackPressed();
    }
}
