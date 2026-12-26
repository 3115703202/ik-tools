package com.roomarchive.server;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 物流查询：自动识别快递公司，内置网页结果，保留历史。 */
public class ExpressActivity extends BaseActivity {

    private static final String SP = "express_history";
    private EditText input;
    private TextView companyView, historyView;
    private WebView web;
    private LinearLayout webBox;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P2.attach(this, I18n.t("物流查询"));
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t("物流查询")));

        TextView hint = new TextView(this);
        hint.setText("输入单号，自动识别快递公司并查询");
        hint.setTextSize(13);
        hint.setTextColor(Tools.subTextColor(this));
        root.addView(hint);
        root.addView(spacer(10));

        input = new EditText(this);
        input.setHint("如 SF1234567890");
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(Tools.textColor(this));
        input.setHintTextColor(Tools.subTextColor(this));
        input.setBackgroundColor(Tools.cardColor(this));
        input.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.addView(input, new LinearLayout.LayoutParams(-1, dp(48)));
        root.addView(spacer(10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button query = new Button(this);
        query.setText("查询");
        query.setAllCaps(false);
        query.setTextColor(Color.WHITE);
        query.setBackground(Tools.pillButton(this, 48, true));
        row.addView(query, new LinearLayout.LayoutParams(0, dp(48), 1f));

        Button paste = new Button(this);
        paste.setText("粘贴");
        paste.setAllCaps(false);
        paste.setTextColor(Color.WHITE);
        paste.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        plp.leftMargin = dp(8);
        row.addView(paste, plp);
        root.addView(row);

        companyView = new TextView(this);
        companyView.setTextSize(12);
        companyView.setTextColor(Tools.accentColor(this));
        companyView.setPadding(0, dp(8), 0, 0);
        root.addView(companyView);

        webBox = new LinearLayout(this);
        webBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(webBox, new LinearLayout.LayoutParams(-1, dp(520)));

        root.addView(spacer(12));
        TextView histTitle = new TextView(this);
        histTitle.setText("最近查询");
        histTitle.setTextSize(12);
        histTitle.setTextColor(Tools.subTextColor(this));
        root.addView(histTitle);
        historyView = new TextView(this);
        historyView.setTextSize(13);
        historyView.setTextColor(Tools.textColor(this));
        historyView.setPadding(0, dp(6), 0, 0);
        historyView.setOnLongClickListener(v -> {
            P2.copy(this, I18n.t("快递单号"), historyView.getText().toString());
            return true;
        });
        root.addView(historyView);

        Button shareHist = new Button(this);
        shareHist.setText("分享最近查询");
        shareHist.setAllCaps(false);
        shareHist.setTextColor(Tools.textColor(this));
        shareHist.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(-1, dp(48));
        shp.topMargin = dp(8);
        root.addView(shareHist, shp);
        shareHist.setOnClickListener(v -> {
            String s = getSharedPreferences(SP, MODE_PRIVATE).getString("list", "");
            if (s.isEmpty()) {
                P2.toast(this, I18n.t("还没有查询记录"));
                return;
            }
            P2.shareText(this, I18n.t("最近快递查询"), s);
        });

        query.setOnClickListener(v -> doQuery());
        paste.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemAt(0) != null) {
                input.setText(cm.getPrimaryClip().getItemAt(0).coerceToText(this));
            }
        });

        setContentView(sv);
        renderHistory();
    }

    private void doQuery() {
        String no = input.getText().toString().trim().replace(" ", "");
        if (TextUtils.isEmpty(no)) {
            Toast.makeText(this, I18n.t("输入单号"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (no.length() < 5 || no.length() > 40) {
            P2.error(this, I18n.t("单号长度不对"), I18n.t("快递单号通常为 5–40 位，请检查是否漏输或多粘贴了空格、符号。"), null);
            return;
        }
        if (!no.matches("[A-Za-z0-9-]+")) {
            P2.error(this, I18n.t("单号格式不对"), I18n.t("单号只应包含字母、数字和短横线。请去掉中文、空格或其他符号后重试。"), null);
            return;
        }
        companyView.setText("正在识别快递公司…");
        DiagLog.mark(I18n.t("物流查询"), "query", no.length() + " chars");
        final String[] hit = detectCompany(no);
        final String fc = hit[0], fn = hit[1];
        h.postDelayed(() -> {
            companyView.setText(fc.isEmpty() ? I18n.t("未识别到公司，按通用查询") : I18n.t("识别为：") + fn);
            showWeb(no, fc);
            saveHistory(no + (fn.isEmpty() ? "" : "  " + fn));
        }, 120);
    }

    /** 本地号段/前缀识别，不再请求已要求 key 的快递100自动识别接口。 */
    private String[] detectCompany(String no) {
        String s = no.toUpperCase(Locale.US);
        if (s.startsWith("SF")) return new String[]{"shunfeng", I18n.t("顺丰速运")};
        if (s.startsWith("YT")) return new String[]{"yuantong", I18n.t("圆通速递")};
        if (s.startsWith("ZTO")) return new String[]{"zhongtong", I18n.t("中通快递")};
        if (s.startsWith("STO")) return new String[]{"shentong", I18n.t("申通快递")};
        if (s.startsWith("YD")) return new String[]{"yunda", I18n.t("韵达快递")};
        if (s.startsWith("JD")) return new String[]{"jd", I18n.t("京东物流")};
        if (s.startsWith("JT")) return new String[]{"jtexpress", I18n.t("极兔速递")};
        if (s.startsWith("DB")) return new String[]{"debangwuliu", I18n.t("德邦快递")};
        if (s.startsWith("EMS") || s.startsWith("EA") || s.startsWith("EB")) {
            return new String[]{"ems", I18n.t("EMS/邮政")};
        }
        if (s.startsWith("YZ")) return new String[]{"youzhengguonei", I18n.t("邮政快递包裹")};
        return new String[]{"", ""};
    }

    private void showWeb(String no, String com) {
        webBox.removeAllViews();
        if (web != null) {
            try { web.destroy(); } catch (Throwable ignored) {}
        }
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                DiagLog.mark(I18n.t("物流查询"), "page-ok", no);
            }

            @Override
            public void onReceivedError(WebView view, android.webkit.WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    showWebError(no, com, error == null ? I18n.t("网页加载失败") : String.valueOf(error.getDescription()));
                }
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                showWebError(no, com, description == null ? I18n.t("网页加载失败") : description);
            }
        });
        String url = "https://www.kuaidi100.com/chaxun?nu=" + URLEncoder.encode(no)
                + (com.isEmpty() ? "" : "&com=" + com);
        web.loadUrl(url);
        webBox.addView(web, new LinearLayout.LayoutParams(-1, -1));
    }

    private void showWebError(String no, String com, String why) {
        if (isFinishing()) return;
        webBox.removeAllViews();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(18), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Tools.cardColor(this));
        bg.setCornerRadius(dp(16));
        box.setBackground(bg);
        TextView t = new TextView(this);
        t.setText("物流网页没有加载出来\n" + why + I18n.t("\n\n单号已保留，可点下面重试，或复制单号到浏览器查询。"));
        t.setTextSize(13);
        t.setTextColor(Tools.textColor(this));
        t.setLineSpacing(dp(3), 1f);
        box.addView(t);
        Button retry = new Button(this);
        retry.setText("重试");
        retry.setAllCaps(false);
        retry.setTextColor(Color.WHITE);
        retry.setBackground(Tools.pillButton(this, 48, true));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(48));
        rlp.topMargin = dp(10);
        box.addView(retry, rlp);
        retry.setOnClickListener(v -> showWeb(no, com));
        Button copy = new Button(this);
        copy.setText("复制单号");
        copy.setAllCaps(false);
        copy.setTextColor(Tools.textColor(this));
        copy.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(48));
        clp.topMargin = dp(8);
        box.addView(copy, clp);
        copy.setOnClickListener(v -> P2.copy(this, I18n.t("快递单号"), no));
        webBox.addView(box, new LinearLayout.LayoutParams(-1, -2));
        DiagLog.mark(I18n.t("物流查询"), "page-fail", why);
    }

    private void saveHistory(String line) {
        android.content.SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
        List<String> list = new ArrayList<>();
        list.add(line);
        for (String s : sp.getString("list", "").split("\n")) {
            if (!s.isEmpty() && !s.equals(line) && list.size() < 8) list.add(s);
        }
        sp.edit().putString("list", android.text.TextUtils.join("\n", list)).apply();
        renderHistory();
    }

    private void renderHistory() {
        String s = getSharedPreferences(SP, MODE_PRIVATE).getString("list", "");
        historyView.setText(s.isEmpty() ? I18n.t("暂无记录（长按可复制）") : s);
    }

    private String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return sb.toString();
    }

    private void copy(String s) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("express", s));
        Toast.makeText(this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            try { web.destroy(); } catch (Throwable ignored) {}
            web = null;
        }
        super.onDestroy();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
