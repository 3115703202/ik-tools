package com.roomarchive.server;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.roomarchive.server.netdisk.AccountStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 网盘账号登录：只做官方网页登录，不收集账号密码。
 * 登录完成后从 WebView 的 Cookie / localStorage 取会话，交给 AccountStore 加密保存。
 */
public class AccountLoginActivity extends BaseActivity {
    public static final String EXTRA_PLATFORM = "platform";

    /**
     * 网盘网页登录必须走桌面 UA：手机 UA 会被重定向到下载 App / 精简页，
     * 官方登录框根本不会渲染。这里固定桌面 Chrome，避免各平台判断成手机端。
     */
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private String platform = "quark";
    private WebView web;

    @Override protected void onPause() {
        super.onPause();
        if (web != null) { try { web.onPause(); } catch (Throwable ignored) {} }
    }

    @Override protected void onResume() {
        super.onResume();
        if (web != null) { try { web.onResume(); } catch (Throwable ignored) {} }
    }

    @Override protected void onDestroy() {
        if (web != null) {
            try { web.stopLoading(); web.loadUrl("about:blank"); web.destroy(); } catch (Throwable ignored) {}
            web = null;
        }
        super.onDestroy();
    }
    private TextView status;
    private Button saveBtn;
    private volatile boolean saving;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        platform = getIntent().getStringExtra(EXTRA_PLATFORM);
        if (platform == null) platform = "quark";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(12), dp(14), dp(8));
        TextView back = new TextView(this);
        back.setText(I18n.t("‹ 返回"));
        back.setTextSize(14);
        back.setTextColor(Tools.accentColor(this));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(platformName() + I18n.t(" 登录"));
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(bar);

        status = new TextView(this);
        status.setText(I18n.t("已按电脑版网页加载（网盘登录框只在 PC 页面出现）。完成官方登录后点底部「保存账号」，只保存会话，不保存密码。"));
        status.setTextSize(11);
        status.setTextColor(Tools.subTextColor(this));
        status.setPadding(dp(16), dp(4), dp(16), dp(8));
        root.addView(status);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setUserAgentString(DESKTOP_UA);
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setSupportMultipleWindows(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        try {
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        } catch (Throwable ignored) {}
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int p) {
                if (p >= 80 && !saving) status.setText(I18n.t("页面已加载。完成登录后点底部保存。"));
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (u == null) return false;
                if (u.startsWith("intent://") || u.startsWith("quark://") || u.startsWith("ucloud://")
                        || u.startsWith("alipays://") || u.startsWith("weixin://")) return true;
                return false;
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(dp(14), dp(8), dp(14), dp(16));
        Button refresh = pillButton(I18n.t("刷新"), false);
        refresh.setOnClickListener(v -> web.reload());
        bottom.addView(refresh, new LinearLayout.LayoutParams(0, dp(44), 0.35f));
        saveBtn = pillButton(I18n.t("我已登录，保存账号"), true);
        saveBtn.setOnClickListener(v -> save());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        sp.setMarginStart(dp(8));
        bottom.addView(saveBtn, sp);
        root.addView(bottom);

        setContentView(root);
        web.loadUrl(loginUrl());
    }

    private String platformName() {
        if ("uc".equals(platform)) return "UC";
        if ("pan123".equals(platform)) return I18n.t("123 云盘");
        if ("baidu".equals(platform)) return I18n.t("百度网盘");
        if ("pan115".equals(platform)) return I18n.t("115 网盘");
        if ("xunlei".equals(platform)) return I18n.t("迅雷云盘");
        if ("guangya".equals(platform)) return I18n.t("光鸭云盘");
        if ("c139".equals(platform)) return I18n.t("139 云盘");
        if ("lanzou".equals(platform)) return I18n.t("蓝奏云");
        if ("ilanzou".equals(platform)) return I18n.t("蓝奏优享");
        if ("feijipan".equals(platform)) return I18n.t("小飞机网盘");
        if ("ctfile".equals(platform)) return I18n.t("城通网盘");
        return I18n.t("夸克");
    }

    private String loginUrl() {
        if ("uc".equals(platform)) return "https://drive.uc.cn/";
        if ("pan123".equals(platform)) return "https://yun.123pan.cn/";
        if ("baidu".equals(platform)) return "https://pan.baidu.com/";
        if ("pan115".equals(platform)) return "https://115.com/";
        if ("xunlei".equals(platform)) return "https://pan.xunlei.com/";
        if ("guangya".equals(platform)) return "https://www.guangyapan.com/";
        if ("c139".equals(platform)) return "https://yun.139.com/";
        if ("lanzou".equals(platform)) return "https://pc.woozooo.com/";
        if ("ilanzou".equals(platform)) return "https://www.ilanzou.com/";
        if ("feijipan".equals(platform)) return "https://www.feijipan.com/";
        if ("ctfile".equals(platform)) return "https://www.ctfile.com/";
        return "https://pan.quark.cn/";
    }

    private void save() {
        if (saving) return;
        saving = true;
        saveBtn.setEnabled(false);
        saveBtn.setText(I18n.t("读取登录状态…"));
        status.setText(I18n.t("正在读取登录会话…"));
        if ("pan123".equals(platform)) {
            web.evaluateJavascript("(function(){try{return localStorage.getItem('authorToken')||''}catch(e){return ''}})()",
                    value -> complete(readJs(value)));
        } else if ("xunlei".equals(platform)) {
            web.evaluateJavascript("(function(){try{return localStorage.getItem('access_token')||localStorage.getItem('accessToken')||localStorage.getItem('xunlei_access_token')||''}catch(e){return ''}})()",
                    value -> complete(readJs(value)));
        } else if ("guangya".equals(platform)) {
            web.evaluateJavascript("(function(){try{return localStorage.getItem('access_token')||localStorage.getItem('accessToken')||localStorage.getItem('token')||''}catch(e){return ''}})()",
                    value -> complete(readJs(value)));
        } else if ("c139".equals(platform)) {
            web.evaluateJavascript("(function(){try{return localStorage.getItem('token')||localStorage.getItem('authorization')||''}catch(e){return ''}})()",
                    value -> complete(readJs(value)));
        } else if ("feijipan".equals(platform)) {
            web.evaluateJavascript("(function(){try{return localStorage.getItem('userId')||localStorage.getItem('user_id')||localStorage.getItem('uid')||localStorage.getItem('userId')||''}catch(e){return ''}})()",
                    value -> complete(readJs(value)));
        } else {
            complete("");
        }
    }

    private String readJs(String value) {
        if (value == null || "null".equals(value)) return "";
        try {
            JSONArray a = new JSONArray("[" + value + "]");
            return a.optString(0);
        } catch (Throwable t) {
            return value.replace("\"", "").trim();
        }
    }

    private void complete(String token) {
        String cookie = cookie();
        if (cookie.length() == 0 && token.length() == 0) {
            fail(I18n.t("没有读到登录状态，请先在页面里完成登录"));
            return;
        }
        if ("quark".equals(platform) && !cookie.contains("__pus=") && !cookie.contains("__puus=")) {
            fail(I18n.t("Cookie 里没有登录令牌，请确认页面显示已登录"));
            return;
        }
        if ("uc".equals(platform) && cookie.length() < 10) {
            fail(I18n.t("没有读到 UC 登录 Cookie，请确认页面显示已登录"));
            return;
        }
        if ("pan123".equals(platform) && token.length() == 0) {
            fail(I18n.t("没有读到 123 登录 token，请重新登录后再保存"));
            return;
        }
        if ("baidu".equals(platform) && !cookie.contains("BDUSS=")) {
            fail(I18n.t("没有读到百度 BDUSS，请确认页面显示已登录"));
            return;
        }
        if ("pan115".equals(platform) && cookie.length() < 10) {
            fail(I18n.t("没有读到 115 登录 Cookie，请确认页面显示已登录"));
            return;
        }
        if ("xunlei".equals(platform) && token.length() == 0) {
            fail(I18n.t("没有读到迅雷 access token，请在网页里退出后重新登录"));
            return;
        }
        if ("guangya".equals(platform) && token.length() == 0) {
            fail(I18n.t("没有读到光鸭 access token，请在网页里退出后重新登录"));
            return;
        }
        if ("c139".equals(platform) && cookie.length() < 10 && token.length() == 0) {
            fail(I18n.t("没有读到 139 登录会话，请确认页面显示已登录"));
            return;
        }
        if ("lanzou".equals(platform) && cookie.length() < 10) {
            fail(I18n.t("没有读到蓝奏云登录 Cookie，请确认页面显示已登录"));
            return;
        }
        if ("ilanzou".equals(platform) && cookie.length() < 10) {
            fail(I18n.t("没有读到蓝奏优享登录 Cookie，请确认页面显示已登录"));
            return;
        }
        if ("feijipan".equals(platform) && cookie.length() < 10 && token.length() == 0) {
            fail(I18n.t("没有读到小飞机登录会话，请确认页面显示已登录"));
            return;
        }
        if ("ctfile".equals(platform) && cookie.length() < 10) {
            fail(I18n.t("没有读到城通登录 Cookie，请确认页面显示已登录"));
            return;
        }
        new Thread(() -> {
            String nick = nickname(cookie, token);
            final boolean ok = AccountStore.get(this).save(platform,
                    nick == null || nick.length() == 0 ? platformName() + I18n.t("账号") : nick,
                    cookie, token, true) != null;
            runOnUiThread(() -> {
                saving = false;
                if (ok) {
                    Toast.makeText(this, I18n.t("账号已加密保存"), Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                } else {
                    fail(I18n.t("保存失败：系统 Keystore 不可用"));
                }
            });
        }, "ik-account-save").start();
    }

    private void fail(String msg) {
        saving = false;
        saveBtn.setEnabled(true);
        saveBtn.setText(I18n.t("我已登录，保存账号"));
        status.setText(msg);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private String cookie() {
        String[] hosts;
        if ("uc".equals(platform)) hosts = new String[]{"https://drive.uc.cn", "https://pc-api.uc.cn"};
        else if ("pan123".equals(platform)) hosts = new String[]{"https://yun.123pan.cn", "https://www.123pan.com", "https://www.123865.com"};
        else if ("baidu".equals(platform)) hosts = new String[]{"https://pan.baidu.com", "https://passport.baidu.com"};
        else if ("pan115".equals(platform)) hosts = new String[]{"https://115.com", "https://webapi.115.com", "https://passport.115.com"};
        else if ("xunlei".equals(platform)) hosts = new String[]{"https://pan.xunlei.com", "https://api-pan.xunlei.com"};
        else if ("guangya".equals(platform)) hosts = new String[]{"https://www.guangyapan.com", "https://api.guangyapan.com"};
        else if ("c139".equals(platform)) hosts = new String[]{"https://yun.139.com", "https://mail.10086.cn"};
        else if ("lanzou".equals(platform)) hosts = new String[]{"https://pc.woozooo.com", "https://up.woozooo.com", "https://www.lanzou.com", "https://www.lanzoui.com"};
        else if ("ilanzou".equals(platform)) hosts = new String[]{"https://www.ilanzou.com", "https://apis.ilanzou.com", "https://apix.ilanzou.com"};
        else if ("feijipan".equals(platform)) hosts = new String[]{"https://www.feijipan.com", "https://api.feijipan.com"};
        else if ("ctfile".equals(platform)) hosts = new String[]{"https://www.ctfile.com", "https://webapi.ctfile.com"};
        else hosts = new String[]{"https://pan.quark.cn", "https://drive-pc.quark.cn"};
        Map<String, String> kv = new LinkedHashMap<>();
        for (String h : hosts) {
            String raw = null;
            try { raw = CookieManager.getInstance().getCookie(h); } catch (Throwable ignored) {}
            if (raw == null) continue;
            for (String part : raw.split(";")) {
                int eq = part.indexOf('=');
                if (eq > 0) kv.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : kv.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private String nickname(String cookie, String token) {
        try {
            String url;
            String auth = null;
            if ("uc".equals(platform)) {
                url = "https://drive.uc.cn/account/info";
            } else if ("pan123".equals(platform)) {
                url = "https://yun.123pan.cn/b/api/user/info";
                auth = "Bearer " + token;
            } else if ("quark".equals(platform)) {
                url = "https://pan.quark.cn/account/info";
            } else {
                return "";
            }
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36");
            if (cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
            if (auth != null) c.setRequestProperty("Authorization", auth);
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            c.disconnect();
            JSONObject root = new JSONObject(sb.toString());
            JSONObject d = root.optJSONObject("data");
            if (d == null) return "";
            String n = d.optString("nickname");
            if (n.length() == 0) n = d.optString("Nickname");
            if (n.length() == 0) n = d.optString("nickName");
            if (n.length() == 0) n = d.optString("userName");
            return n;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private Button pillButton(String text, boolean filled) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(filled ? Color.WHITE : Tools.textColor(this));
        b.setBackground(Tools.pillButton(this, 42, filled));
        return b;
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
}
