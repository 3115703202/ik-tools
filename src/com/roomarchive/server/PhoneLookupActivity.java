package com.roomarchive.server;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.*;

public class PhoneLookupActivity extends BaseActivity {

    private EditText input;
    private LinearLayout resultBox;
    private TextView historyView;
    private String lastResult = "";
    private Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P2.attach(this, I18n.t("手机归属地"));
        Tools.applyStatusBar(this);
        if (!PluginGate.ensure(this, "phonelookup")) return;

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        root.addView(Tools.pageTitle(this, I18n.t("手机归属地")));

        TextView sub = new TextView(this);
        sub.setText("离线号段库 · 无需联网，输入即可查");
        sub.setTextSize(13);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, dp(14));
        root.addView(sub);

        // 输入卡片
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));

        input = new EditText(this);
        input.setHint("输入手机号，可多行/逗号分隔批量查询");
        input.setTextSize(17);
        input.setInputType(InputType.TYPE_CLASS_PHONE);
        input.setSingleLine(false);
        input.setMinLines(1);
        input.setMaxLines(5);
        input.setTextColor(Tools.textColor(this));
        input.setHintTextColor(Tools.subTextColor(this));
        input.setBackground(null);
        input.setPadding(0, dp(6), 0, dp(6));
        card.addView(input);

        Button btn = new Button(this);
        btn.setText("查询");
        btn.setTextSize(16);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setBackground(Tools.pillButton(this, 48, true));
        btn.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lp.topMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> lookup());
        Tools.addPressAnimation(btn);
        card.addView(btn);

        root.addView(card);

        resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL);
        resultBox.setPadding(0, dp(16), 0, 0);
        root.addView(resultBox);

        Button share = new Button(this);
        share.setText("分享查询结果");
        share.setAllCaps(false);
        share.setTextSize(14);
        share.setTextColor(Tools.textColor(this));
        share.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(-1, dp(48));
        shp.topMargin = dp(10);
        root.addView(share, shp);
        share.setOnClickListener(v -> {
            if (lastResult.isEmpty()) {
                tip(I18n.t("先查一个号码"));
                return;
            }
            P2.shareText(this, I18n.t("手机归属地"), lastResult);
        });

        TextView histTitle = new TextView(this);
        histTitle.setText("最近查询");
        histTitle.setTextSize(12);
        histTitle.setTextColor(Tools.subTextColor(this));
        histTitle.setPadding(0, dp(18), 0, dp(4));
        root.addView(histTitle);
        historyView = new TextView(this);
        historyView.setTextSize(13);
        historyView.setTextColor(Tools.textColor(this));
        historyView.setLineSpacing(dp(3), 1f);
        historyView.setOnLongClickListener(v -> {
            P2.copy(this, I18n.t("归属地查询历史"), historyView.getText().toString());
            return true;
        });
        root.addView(historyView);
        renderHistory();

        sv.addView(root);
        setContentView(sv);

        // 预热号段库（后台线程，避免首次点击卡顿）
        new Thread(() -> PhoneLocator.ensureLoaded(this)).start();
    }

    private void lookup() {
        String raw = input.getText().toString().trim();
        java.util.List<String> many = new java.util.ArrayList<>();
        for (String part : raw.split("[^0-9]+")) {
            String p = part;
            if (p.length() == 13 && p.startsWith("86")) p = p.substring(2);
            if (p.length() == 11 && p.startsWith("1")) many.add(p);
        }
        if (many.size() > 1) {
            batchQuery(many);
            return;
        }
        String phone = raw.replaceAll("[^0-9]", "");
        if (phone.length() == 13 && phone.startsWith("86")) phone = phone.substring(2);
        if (phone.length() == 0) {
            tip(I18n.t("请输入手机号"));
            return;
        }
        if (phone.length() != 11) {
            tip(I18n.t("手机号应为 11 位，当前 ") + phone.length() + I18n.t(" 位"));
            return;
        }
        if (!phone.startsWith("1")) {
            tip("手机号应以 1 开头，请检查是否输错");
            return;
        }

        resultBox.removeAllViews();
        final String p = phone;
        showLoading();

        new Thread(() -> {
            PhoneLocator.Result r;
            try {
                r = PhoneLocator.find(this, p);
            } catch (Throwable t) {
                r = null;
            }
            final PhoneLocator.Result res = r;
            final boolean loaded = PhoneLocator.recordCount() > 0;
            ui.post(() -> {
                resultBox.removeAllViews();
                if (res != null) {
                    showResult(res);
                    addHistory(p + "  →  " + res.province + " " + res.city + " · " + res.carrier);
                } else showNotFound(p, loaded);
            });
        }).start();
    }

    private void batchQuery(java.util.List<String> list) {
        resultBox.removeAllViews();
        showLoading();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            for (String p : list) {
                String line;
                try {
                    PhoneLocator.Result r = PhoneLocator.find(this, p);
                    line = r == null ? p + I18n.t("  → 未收录")
                            : p + "  →  " + r.province + " " + r.city + " · " + r.carrier;
                } catch (Throwable t) {
                    line = p + I18n.t("  → 查询失败");
                }
                sb.append(line).append("\n");
            }
            final String out = sb.toString().trim();
            ui.post(() -> {
                resultBox.removeAllViews();
                lastResult = out;
                TextView tv = new TextView(this);
                tv.setText(out);
                tv.setTextSize(14);
                tv.setTextColor(Tools.textColor(this));
                tv.setLineSpacing(dp(6), 1f);
                tv.setPadding(dp(16), dp(16), dp(16), dp(16));
                tv.setBackground(Tools.liquidGlassCard(this, 16));
                tv.setOnLongClickListener(v -> {
                    P2.copy(this, I18n.t("归属地批量结果"), out);
                    return true;
                });
                resultBox.addView(tv);
                for (String line : out.split("\n")) {
                    if (!line.trim().isEmpty()) addHistory(line);
                }
            });
        }).start();
    }

    private void showLoading() {
        resultBox.removeAllViews();
        TextView t = new TextView(this);
        t.setText("查询中…");
        t.setTextSize(14);
        t.setTextColor(Tools.subTextColor(this));
        resultBox.addView(t);
    }

    private void showNotFound(String phone, boolean dbLoaded) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 18));

        TextView title = new TextView(this);
        title.setText(dbLoaded ? I18n.t("未查到该号段") : I18n.t("号段库读取失败"));
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        card.addView(title);

        TextView d = new TextView(this);
        d.setTextSize(13);
        d.setTextColor(Tools.subTextColor(this));
        d.setPadding(0, dp(8), 0, 0);
        d.setText(dbLoaded
                ? I18n.t("号码 ") + phone + I18n.t(" 的号段可能较新，内置库未收录。可换其他号码再试。")
                : I18n.t("号段库是扩展包，去「扩展插件」下载“手机归属地库”后再查。"));
        card.addView(d);

        resultBox.addView(card);
    }

    private void showResult(PhoneLocator.Result r) {
        lastResult = I18n.t("手机归属地\n号码：") + r.phone + I18n.t("\n归属：") + r.province + " " + r.city
                + I18n.t("\n运营商：") + r.carrier + I18n.t("\n号段：") + r.prefix + "xxxx"
                + (r.areaCode == null || r.areaCode.isEmpty() ? "" : I18n.t("\n区号：") + r.areaCode)
                + (r.zipCode == null || r.zipCode.isEmpty() ? "" : I18n.t("\n邮编：") + r.zipCode);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 20));

        TextView loc = new TextView(this);
        loc.setText(r.province + " · " + r.city);
        loc.setTextSize(22);
        loc.setTypeface(Typeface.DEFAULT_BOLD);
        loc.setTextColor(Tools.textColor(this));
        card.addView(loc);

        TextView carrier = new TextView(this);
        carrier.setText(r.carrier);
        carrier.setTextSize(14);
        carrier.setTextColor(Tools.accentColor(this));
        carrier.setPadding(0, dp(6), 0, dp(14));
        card.addView(carrier);

        addRow(card, I18n.t("号码"), r.phone);
        addRow(card, I18n.t("号段"), r.prefix + "xxxx");
        addRow(card, I18n.t("省份"), r.province);
        addRow(card, I18n.t("城市"), r.city);
        addRow(card, I18n.t("运营商"), r.carrier);
        addRow(card, I18n.t("区号"), r.areaCode);
        addRow(card, I18n.t("邮编"), r.zipCode);

        resultBox.addView(card);
    }

    private void addRow(LinearLayout parent, String k, String v) {
        if (v == null || v.length() == 0) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));

        TextView key = new TextView(this);
        key.setText(k);
        key.setTextSize(13);
        key.setTextColor(Tools.subTextColor(this));
        key.setWidth(dp(64));
        row.addView(key);

        TextView val = new TextView(this);
        val.setText(v);
        val.setTextSize(14);
        val.setTextColor(Tools.textColor(this));
        row.addView(val);

        parent.addView(row);
    }

    private void addHistory(String line) {
        if (line == null || line.trim().isEmpty()) return;
        String old = P2.get(this, I18n.t("手机归属地"), "history", "");
        java.util.List<String> list = new java.util.ArrayList<>();
        list.add(line.trim());
        for (String s : old.split("\n")) {
            if (!s.trim().isEmpty() && !s.equals(line.trim()) && list.size() < 8) list.add(s);
        }
        P2.put(this, I18n.t("手机归属地"), "history", android.text.TextUtils.join("\n", list));
        renderHistory();
    }

    private void renderHistory() {
        if (historyView == null) return;
        String s = P2.get(this, I18n.t("手机归属地"), "history", "");
        historyView.setText(s.isEmpty() ? I18n.t("暂无记录（长按可复制）") : s);
    }

    private void tip(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
