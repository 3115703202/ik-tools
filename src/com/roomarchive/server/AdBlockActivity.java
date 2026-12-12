package com.roomarchive.server;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 广告拦截 · 内置浏览器：按域名 + 路径直接拦掉广告请求，不建 VPN、不改系统。 */
public class AdBlockActivity extends BaseActivity {
    private TextView hitBig, todayText, statText, recentBox;
    private LinearLayout listBox, topBox;
    private TextView topEmpty;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(34));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));

        root.addView(UiKit.header(this, "AD BLOCK", "广告拦截",
                "只在 IK 内置浏览器里生效：4 套开源规则、20 万级域名，按域名和路径拦掉广告请求，不建 VPN、不改系统。"));

        LinearLayout hero = UiKit.panel(this);
        hero.addView(UiKit.chip(this, "本次运行", Tools.accentColor(this)), new LinearLayout.LayoutParams(-2, -2));
        hitBig = new TextView(this);
        hitBig.setText("0");
        hitBig.setTextSize(44);
        Tools.tabular(hitBig);
        hitBig.setTypeface(Typeface.DEFAULT_BOLD);
        hitBig.setTextColor(Tools.textColor(this));
        hitBig.setPadding(0, dp(8), 0, 0);
        hero.addView(hitBig);
        statText = new TextView(this);
        statText.setTextSize(13);
        statText.setTextColor(Tools.subTextColor(this));
        hero.addView(statText);
        todayText = new TextView(this);
        todayText.setTextSize(12);
        todayText.setTextColor(Tools.subTextColor(this));
        todayText.setPadding(0, dp(6), 0, 0);
        hero.addView(todayText);
        root.addView(hero, lp());

        LinearLayout panel = UiKit.panel(this);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("启用广告拦截");
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        texts.addView(title);
        TextView sub = new TextView(this);
        sub.setText("规则随版本更新 · 支持自定义域名与白名单");
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, 0);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(AdBlock.on(this));
        sw.setOnCheckedChangeListener((v, ok) -> AdBlock.setOn(this, ok));
        row.addView(sw);
        panel.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, dp(10), 0, 0);
        LinearLayout texts2 = new LinearLayout(this);
        texts2.setOrientation(LinearLayout.VERTICAL);
        TextView title2 = new TextView(this);
        title2.setText("外观过滤");
        title2.setTextSize(15);
        title2.setTextColor(Tools.textColor(this));
        texts2.addView(title2);
        TextView sub2 = new TextView(this);
        sub2.setText("隐藏页面里的空广告位与推广 iframe");
        sub2.setTextSize(11);
        sub2.setTextColor(Tools.subTextColor(this));
        texts2.addView(sub2);
        row2.addView(texts2, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw2 = new Switch(this);
        sw2.setChecked(AdBlock.cosmeticOn(this));
        sw2.setOnCheckedChangeListener((v, ok) -> AdBlock.setCosmetic(this, ok));
        row2.addView(sw2);
        panel.addView(row2);
        root.addView(panel, lp());
        root.addView(buildListsPanel(), lp());

        TextView addBtn = UiKit.button(this, "添加自定义规则", false, this::askCustom);
        root.addView(addBtn, buttonLp());
        TextView wlBtn = UiKit.button(this, "管理白名单", false, this::askWhitelist);
        root.addView(wlBtn, buttonLp());
        TextView reset = UiKit.button(this, "清空本次拦截计数", false, () -> {
            getSharedPreferences("ik_adblock", MODE_PRIVATE).edit()
                    .putInt("total", 0).putInt("today", 0).putString("recent", "").apply();
            AdBlock.resetForUi(this);
            refreshStats();
        });
        root.addView(reset, buttonLp());
        TextView selfTest = UiKit.button(this, "规则自测（10 条样例）", false, this::runSelfTest);
        root.addView(selfTest, buttonLp());
        TextView sources = UiKit.button(this, "规则来源与许可", false, this::showSources);
        root.addView(sources, buttonLp());
        TextView rulesBtn = UiKit.button(this, "规则热更（从网址拉取）", false, this::askRemoteRules);
        root.addView(rulesBtn, buttonLp());

        LinearLayout topPanel = UiKit.panel(this);
        TextView topTitle = new TextView(this);
        topTitle.setText("按站点 Top（拦截最多）");
        topTitle.setTextSize(14);
        topTitle.setTypeface(Typeface.DEFAULT_BOLD);
        topTitle.setTextColor(Tools.textColor(this));
        topPanel.addView(topTitle);
        topBox = new LinearLayout(this);
        topBox.setOrientation(LinearLayout.VERTICAL);
        topBox.setPadding(0, dp(6), 0, 0);
        topPanel.addView(topBox);
        topEmpty = new TextView(this);
        topEmpty.setTextSize(12);
        topEmpty.setTextColor(Tools.subTextColor(this));
        topEmpty.setText("还没有站点统计");
        topPanel.addView(topEmpty);
        LinearLayout.LayoutParams tpl = lp();
        tpl.topMargin = dp(12);
        root.addView(topPanel, tpl);

        LinearLayout note = UiKit.panel(this);
        TextView tip = new TextView(this);
        tip.setText("最近拦截（最多 10 条）");
        tip.setTextSize(14);
        tip.setTypeface(Typeface.DEFAULT_BOLD);
        tip.setTextColor(Tools.textColor(this));
        note.addView(tip);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, 0);
        note.addView(listBox);
        recentBox = new TextView(this);
        recentBox.setTextSize(12);
        recentBox.setTextColor(Tools.subTextColor(this));
        note.addView(recentBox);
        LinearLayout.LayoutParams np = lp();
        np.topMargin = dp(12);
        root.addView(note, np);

        LinearLayout info = UiKit.panel(this);
        TextView t2 = new TextView(this);
        t2.setText("适用范围\n这是 IK 内置浏览器的请求级拦截，不是系统级 VPN；其他 App 内的广告不在范围内。被拦的请求不会上传任何浏览记录。\n\n内置 4 套开源域名规则，默认约 22.6 万个唯一域名；可逐列表关闭，也可以继续叠加自定义域名与远端规则。");
        t2.setTextSize(12);
        t2.setTextColor(Tools.subTextColor(this));
        t2.setLineSpacing(dp(4), 1f);
        info.addView(t2);
        LinearLayout.LayoutParams ip = lp();
        ip.topMargin = dp(12);
        root.addView(info, ip);

        setContentView(sv);
        refreshStats();
    }

    private LinearLayout.LayoutParams lp() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams buttonLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(48));
        p.topMargin = dp(12);
        return p;
    }

    private LinearLayout buildListsPanel() {
        LinearLayout panel = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText("规则列表");
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        panel.addView(title);

        TextView sub = new TextView(this);
        sub.setText("默认开启 4 套基线；切换后立即重建匹配表，不重启浏览器。");
        sub.setTextSize(11);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, dp(6));
        panel.addView(sub);

        List<AdBlock.ListDef> lists = AdBlock.lists(this);
        for (AdBlock.ListDef def : lists) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(9), 0, dp(9));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(def.name);
            name.setTextSize(14);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(Tools.textColor(this));
            texts.addView(name);

            TextView meta = new TextView(this);
            meta.setText(String.format(Locale.US, "%,d 个域名 · %s", def.count, def.license));
            meta.setTextSize(11);
            meta.setTextColor(Tools.subTextColor(this));
            meta.setPadding(0, dp(2), 0, 0);
            texts.addView(meta);

            TextView desc = new TextView(this);
            desc.setText(def.desc);
            desc.setTextSize(11);
            desc.setTextColor(Tools.subTextColor(this));
            desc.setPadding(0, dp(2), 0, 0);
            texts.addView(desc);
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

            Switch sw = new Switch(this);
            sw.setChecked(def.enabled);
            sw.setOnCheckedChangeListener((v, ok) -> {
                AdBlock.setListEnabled(this, def.id, ok);
                refreshStats();
                toast(def.name + (ok ? " 已启用" : " 已关闭"));
            });
            row.addView(sw);
            panel.addView(row);
        }
        return panel;
    }

    private void showSources() {
        StringBuilder sb = new StringBuilder();
        for (AdBlock.ListDef def : AdBlock.lists(this)) {
            sb.append(def.name).append('\n')
              .append(String.format(Locale.US, "%,d 个域名 · %s", def.count, def.license)).append('\n')
              .append(def.source).append('\n')
              .append(def.homepage).append("\n\n");
        }
        sb.append("规则只用于 IK 内置浏览器的请求级拦截；原始列表版权归各作者所有。");
        new AlertDialog.Builder(this)
                .setTitle("规则来源与许可")
                .setMessage(sb.toString())
                .setPositiveButton("好", null)
                .show();
    }

    private void runSelfTest() {
        String[][] cases = {
                {"https://doubleclick.net/ad.js", "1", "经典广告域名"},
                {"https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "1", "Google 广告脚本"},
                {"https://example.com/adserver/banner.js", "1", "路径片段命中"},
                {"https://example.com/index.html", "0", "普通站点放行"},
                {"https://www.baidu.com/", "0", "百度主站放行"},
                {"https://api.map.baidu.com/getscript", "0", "地图 SDK 不误伤"},
                {"https://www.youtube.com/", "0", "视频主站不误伤"},
                {"https://www.taobao.com/", "0", "电商主站不误伤"},
                {"https://github.com/", "0", "代码站放行"},
                {"https://ad.azure.com/", "0", "规则例外放行"}
        };
        int pass = 0;
        StringBuilder sb = new StringBuilder();
        for (String[] c : cases) {
            boolean got = AdBlock.blocked(c[0]);
            boolean want = "1".equals(c[1]);
            boolean ok = got == want;
            if (ok) pass++;
            sb.append(ok ? "✓ " : "✗ ")
              .append(c[2]).append("：").append(got ? "拦截" : "放行")
              .append(want == got ? "" : "（应为 " + (want ? "拦截" : "放行") + "）").append('\n');
        }
        sb.append('\n').append("域名规则 ").append(String.format(Locale.US, "%,d", AdBlock.domainCount(this))).append(" 个")
          .append(" · 列表 ").append(AdBlock.activeListCount(this)).append("/").append(AdBlock.lists(this).size())
          .append(" · 规则 v").append(AdBlock.version(this))
          .append("\nCNAME 伪装拦截 ").append(AdBlock.cnameCount(this)).append(" 个");
        new AlertDialog.Builder(this)
                .setTitle("规则自测 " + pass + "/" + cases.length)
                .setMessage(sb.toString())
                .setPositiveButton("好", null)
                .show();
    }

    private void askRemoteRules() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setHint("https://…/adblock_rules.json（hosts / paths 数组）");
        in.setText(getSharedPreferences("ik_adblock", MODE_PRIVATE).getString("remote_url", ""));
        in.setSingleLine(false);
        new AlertDialog.Builder(this)
                .setTitle("规则热更")
                .setMessage("下载同格式 JSON 覆盖本地缓存，立即生效；清空网址可删除远端规则。")
                .setView(in)
                .setPositiveButton("拉取", (d, w) -> {
                    String u = in.getText().toString().trim();
                    getSharedPreferences("ik_adblock", MODE_PRIVATE).edit()
                            .putString("remote_url", u).apply();
                    if (u.isEmpty()) {
                        java.io.File f = new java.io.File(getFilesDir(), "adblock_remote.json");
                        if (f.exists()) f.delete();
                        AdBlock.reload();
                        toast("已移除远端规则");
                        return;
                    }
                    toast("正在拉取规则…");
                    new Thread(() -> {
                        String err = null;
                        try {
                            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                                    new java.net.URL(u).openConnection();
                            c.setConnectTimeout(8000);
                            c.setReadTimeout(12000);
                            c.setRequestProperty("User-Agent", "IKTools");
                            int code = c.getResponseCode();
                            if (code != 200) throw new Exception("HTTP " + code);
                            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                            try (java.io.InputStream is = c.getInputStream()) {
                                byte[] b = new byte[8192]; int n;
                                while ((n = is.read(b)) > 0) bo.write(b, 0, n);
                            }
                            String txt = bo.toString("UTF-8");
                            org.json.JSONObject o = new org.json.JSONObject(txt);
                            if (o.optJSONArray("hosts") == null && o.optJSONArray("paths") == null)
                                throw new Exception("缺少 hosts/paths 字段");
                            java.io.File f = new java.io.File(getFilesDir(), "adblock_remote.json");
                            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(f)) {
                                fo.write(txt.getBytes("UTF-8"));
                            }
                        } catch (Throwable t) {
                            err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                        }
                        final String fe = err;
                        runOnUiThread(() -> {
                            if (fe != null) { toast("拉取失败：" + fe); return; }
                            AdBlock.reload();
                            toast("规则已更新并生效");
                        });
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void askCustom() {
        final EditText et = new EditText(this);
        et.setHint("例如 ads.example.com");
        et.setTextSize(14);
        new AlertDialog.Builder(this)
                .setTitle("添加广告域名")
                .setView(et)
                .setPositiveButton("添加", (d, w) -> {
                    AdBlock.addCustom(this, et.getText().toString());
                    AdBlock.flush(this);
                    refreshStats();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askWhitelist() {
        Set<String> wl = AdBlock.whitelist(this);
        final EditText et = new EditText(this);
        et.setHint("整站放行，例如 example.com");
        et.setTextSize(14);
        StringBuilder sb = new StringBuilder();
        for (String w : wl) sb.append(w).append('\n');
        TextView cur = new TextView(this);
        cur.setTextSize(12);
        cur.setTextColor(Tools.subTextColor(this));
        cur.setText(wl.isEmpty() ? "当前没有白名单" : "当前：" + sb.toString().trim());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), 0, dp(20), 0);
        box.addView(cur);
        box.addView(et);
        new AlertDialog.Builder(this)
                .setTitle("白名单")
                .setView(box)
                .setPositiveButton("添加", (d, w) -> {
                    wl.add(et.getText().toString().trim());
                    AdBlock.setWhitelist(this, wl);
                    refreshStats();
                })
                .setNeutralButton("清空", (d, w) -> {
                    wl.clear();
                    AdBlock.setWhitelist(this, wl);
                    refreshStats();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override protected void onPause() {
        super.onPause();
        AdBlock.flush(this);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStats();
    }

    private void refreshStats() {
        if (statText == null) return;
        int total = AdBlock.hits(this);
        int today = AdBlock.todayHits(this);
        hitBig.setText(String.valueOf(total));
        statText.setText("个广告请求已被拦下");
        todayText.setText("今日 " + today + " 次 · " + String.format(Locale.US, "%,d", AdBlock.domainCount(this))
                + " 个域名 · " + AdBlock.activeListCount(this) + "/" + AdBlock.lists(this).size()
                + " 列表 · 规则 v" + AdBlock.version(this)
                + " · 约省 " + AdBlock.savedText(this)
                + (AdBlock.updated(this).isEmpty() ? "" : " · " + AdBlock.updated(this)));
        if (topBox != null) {
            topBox.removeAllViews();
            List<String> sites = AdBlock.topSites(this);
            topEmpty.setVisibility(sites.isEmpty() ? View.VISIBLE : View.GONE);
            for (String site : sites) {
                TextView t = new TextView(this);
                t.setText("· " + site);
                t.setTextSize(12);
                t.setTextColor(Tools.subTextColor(this));
                t.setPadding(0, dp(3), 0, dp(3));
                topBox.addView(t);
            }
        }
        List<String> recent = AdBlock.recent(this);
        if (listBox != null) {
            listBox.removeAllViews();
            if (recent.isEmpty()) {
                recentBox.setText("还没有拦截记录");
            } else {
                recentBox.setText("");
                int n = Math.min(10, recent.size());
                for (int i = 0; i < n; i++) {
                    TextView t = new TextView(this);
                    t.setText("· " + recent.get(i));
                    t.setTextSize(12);
                    t.setTextColor(Tools.subTextColor(this));
                    t.setPadding(0, dp(3), 0, dp(3));
                    listBox.addView(t);
                }
            }
        }
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
