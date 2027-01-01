package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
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

/** 广告拦截：内置浏览器请求级 + 本地 VPN 的全局 DNS 过滤。 */
public class AdBlockActivity extends BaseActivity {
    private static final int REQ_VPN = 8801;

    private TextView hitBig, todayText, statText, recentBox;
    private LinearLayout listBox, topBox;
    private TextView topEmpty;
    private Switch vpnSwitch;
    private TextView vpnStatus, vpnHint;
    private boolean vpnSwitchUpdating;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), 0, dp(20), dp(34));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));
        UiKit.skirtBars(this, sv, dp(18), 0);

        root.addView(UiKit.header(this, "AD BLOCK", I18n.t(getApplicationContext(), "广告拦截"),
                I18n.t(getApplicationContext(), "双模式：内置浏览器请求级拦截 + 本地 VPN 的全局 DNS 过滤。开了全局模式，其他 App 里的独立广告域名也会被拦，不接管全部流量。")));

        LinearLayout hero = UiKit.panel(this);
        hero.addView(UiKit.chip(this, I18n.t(getApplicationContext(), "本次运行"), Tools.accentColor(this)), new LinearLayout.LayoutParams(-2, -2));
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
        title.setText(I18n.t(getApplicationContext(), "启用广告拦截"));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        texts.addView(title);
        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), "浏览器与全局 VPN 共用这套规则 · 支持自定义/白名单"));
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
        title2.setText(I18n.t(getApplicationContext(), "外观过滤"));
        title2.setTextSize(15);
        title2.setTextColor(Tools.textColor(this));
        texts2.addView(title2);
        TextView sub2 = new TextView(this);
        sub2.setText(I18n.t(getApplicationContext(), "隐藏页面里的空广告位与推广 iframe"));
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
        root.addView(buildVpnPanel(), lp());
        root.addView(buildListsPanel(), lp());

        TextView addBtn = UiKit.button(this, I18n.t(getApplicationContext(), "添加自定义规则"), false, this::askCustom);
        root.addView(addBtn, buttonLp());
        TextView wlBtn = UiKit.button(this, I18n.t(getApplicationContext(), "管理白名单"), false, this::askWhitelist);
        root.addView(wlBtn, buttonLp());
        TextView reset = UiKit.button(this, I18n.t(getApplicationContext(), "清空本次拦截计数"), false, () -> {
            getSharedPreferences("ik_adblock", MODE_PRIVATE).edit()
                    .putInt("total", 0).putInt("today", 0).putString("recent", "").apply();
            AdBlock.resetForUi(this);
            refreshStats();
        });
        root.addView(reset, buttonLp());
        TextView selfTest = UiKit.button(this, I18n.t(getApplicationContext(), "规则自测（10 条样例）"), false, this::runSelfTest);
        root.addView(selfTest, buttonLp());
        TextView sources = UiKit.button(this, I18n.t(getApplicationContext(), "规则来源与许可"), false, this::showSources);
        root.addView(sources, buttonLp());
        TextView rulesBtn = UiKit.button(this, I18n.t(getApplicationContext(), "规则热更（从网址拉取）"), false, this::askRemoteRules);
        root.addView(rulesBtn, buttonLp());

        LinearLayout topPanel = UiKit.panel(this);
        TextView topTitle = new TextView(this);
        topTitle.setText(I18n.t(getApplicationContext(), "按站点 Top（拦截最多）"));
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
        topEmpty.setText(I18n.t(getApplicationContext(), "还没有站点统计"));
        topPanel.addView(topEmpty);
        LinearLayout.LayoutParams tpl = lp();
        tpl.topMargin = dp(12);
        root.addView(topPanel, tpl);

        LinearLayout note = UiKit.panel(this);
        TextView tip = new TextView(this);
        tip.setText(I18n.t(getApplicationContext(), "最近拦截（最多 10 条）"));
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
        t2.setText(I18n.t(getApplicationContext(), "适用范围\n内置浏览器模式按域名和路径拦请求；全局 VPN 模式只过滤系统 DNS，能管其他 App 的独立广告域名，但不接管全部流量。两种模式共用同一套规则与计数，被拦的请求不会上传任何浏览记录。\n\n内置 4 套开源域名规则，默认约 22.6 万个唯一域名；可逐列表关闭，也可以继续叠加自定义域名与远端规则。"));
        t2.setTextSize(12);
        t2.setTextColor(Tools.subTextColor(this));
        t2.setLineSpacing(dp(4), 1f);
        info.addView(t2);
        LinearLayout.LayoutParams ip = lp();
        ip.topMargin = dp(12);
        root.addView(info, ip);

        setContentView(sv);
        refreshStats();
        refreshVpn();
    }

    private LinearLayout.LayoutParams lp() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams buttonLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(48));
        p.topMargin = dp(12);
        return p;
    }

    private LinearLayout buildVpnPanel() {
        LinearLayout panel = UiKit.panel(this);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(I18n.t(getApplicationContext(), "全局拦截（VPN）"));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(UiKit.chip(this, I18n.t(getApplicationContext(), "DNS 级"), Tools.accentColor(this)), new LinearLayout.LayoutParams(-2, -2));
        panel.addView(top);

        vpnStatus = new TextView(this);
        vpnStatus.setTextSize(12);
        vpnStatus.setPadding(0, dp(7), 0, 0);
        panel.addView(vpnStatus);

        TextView desc = new TextView(this);
        desc.setText(I18n.t(getApplicationContext(), "开启后建立本地 VPN，只接管 DNS 查询：命中广告域名直接返回 NXDOMAIN，其余查询原样转发。网页、视频、下载仍走原网络，不降速。"));
        desc.setTextSize(11);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setPadding(0, dp(5), 0, dp(8));
        desc.setLineSpacing(dp(3), 1f);
        panel.addView(desc);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(I18n.t(getApplicationContext(), "启用全局 DNS 拦截"));
        t.setTextSize(15);
        t.setTextColor(Tools.textColor(this));
        texts.addView(t);
        TextView s = new TextView(this);
        s.setText(I18n.t(getApplicationContext(), "首次开启需系统 VPN 授权；通知栏常驻，可随时关闭"));
        s.setTextSize(11);
        s.setTextColor(Tools.subTextColor(this));
        s.setPadding(0, dp(3), 0, 0);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        vpnSwitch = new Switch(this);
        vpnSwitch.setOnCheckedChangeListener((v, ok) -> {
            if (vpnSwitchUpdating) return;
            if (ok) requestVpn();
            else {
                AdBlockVpnService.stop(this);
                vpnStatus.postDelayed(this::refreshVpn, 450);
            }
        });
        row.addView(vpnSwitch);
        panel.addView(row);

        vpnHint = new TextView(this);
        vpnHint.setTextSize(11);
        vpnHint.setLineSpacing(dp(3), 1f);
        vpnHint.setPadding(0, dp(10), 0, 0);
        panel.addView(vpnHint);

        TextView guide = UiKit.button(this, I18n.t(getApplicationContext(), "为什么有的广告还拦不掉？"), false, () ->
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t(getApplicationContext(), "全局模式的边界"))
                        .setMessage(I18n.t(getApplicationContext(), "能拦：广告 SDK、统计上报、开屏广告等使用独立域名的请求。\n\n")
                                + I18n.t(getApplicationContext(), "拦不了：\n")
                                + I18n.t(getApplicationContext(), "· 广告和正文同一个域名（例如部分信息流、YouTube 视频内广告）\n")
                                + I18n.t(getApplicationContext(), "· HTTPS 路径级广告（需要 MITM 证书，风险和兼容性都高，暂不做）\n")
                                + I18n.t(getApplicationContext(), "· App 使用 DoH / 私人 DNS 绕过系统 DNS\n\n")
                                + I18n.t(getApplicationContext(), "全局模式只改 DNS，不读取你的网页内容，也不上传浏览记录。"))
                        .setPositiveButton(I18n.t(getApplicationContext(), "知道了"), null)
                        .show());
        panel.addView(guide, buttonLp());
        return panel;
    }

    private void requestVpn() {
        try {
            Intent prep = VpnService.prepare(this);
            if (prep != null) {
                startActivityForResult(prep, REQ_VPN);
                return;
            }
            startVpnNow();
        } catch (Throwable t) {
            setVpnSwitch(false);
            toast(I18n.t(getApplicationContext(), "无法请求 VPN 授权：") + t.getMessage());
        }
    }

    private void startVpnNow() {
        AdBlockVpnService.start(this);
        setVpnSwitch(true);
        vpnStatus.postDelayed(this::refreshVpn, 900);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VPN) {
            if (res == RESULT_OK) {
                startVpnNow();
            } else {
                setVpnSwitch(false);
                AdBlockVpnService.stop(this);
                toast(I18n.t(getApplicationContext(), "未授权 VPN，全局拦截没有开启"));
                refreshVpn();
            }
        }
    }

    private void setVpnSwitch(boolean on) {
        if (vpnSwitch == null) return;
        vpnSwitchUpdating = true;
        vpnSwitch.setChecked(on);
        vpnSwitchUpdating = false;
    }

    private void refreshVpn() {
        if (vpnStatus == null) return;
        boolean running = AdBlockVpnService.isRunning();
        boolean wanted = getSharedPreferences("ik_adblock", MODE_PRIVATE).getBoolean("vpn_on", false);
        setVpnSwitch(running || wanted);

        if (running) {
            vpnStatus.setText(I18n.t(getApplicationContext(), "● 已开启 · DNS 过滤运行中"));
            vpnStatus.setTextColor(0xFF22C55E);
        } else if (wanted) {
            vpnStatus.setText(I18n.t(getApplicationContext(), "● 正在建立 VPN…"));
            vpnStatus.setTextColor(Tools.accentColor(this));
        } else {
            vpnStatus.setText(I18n.t(getApplicationContext(), "○ 未开启 · 目前只拦内置浏览器"));
            vpnStatus.setTextColor(Tools.subTextColor(this));
        }

        String err = AdBlockVpnService.lastError();
        if (!running && !err.isEmpty()) {
            vpnStatus.setText(I18n.t(getApplicationContext(), "● 启动失败：") + err);
            vpnStatus.setTextColor(0xFFEF4444);
        }

        if (privateDnsOn()) {
            vpnHint.setText(I18n.t(getApplicationContext(), "⚠ 系统“私人 DNS”已开启，会绕过本机 DNS 过滤。请到系统设置 → 网络 → 私人 DNS 选择“关闭”，否则全局模式基本无效。"));
            vpnHint.setTextColor(0xFFF59E0B);
        } else {
            vpnHint.setText(I18n.t(getApplicationContext(), "全局模式只过滤 DNS 域名，不接管全部流量；同域广告、HTTPS 路径广告拦不了。若某个 App 广告没少，通常是它用了 DoH 或广告与正文同域。"));
            vpnHint.setTextColor(Tools.subTextColor(this));
        }

        // 建立 VPN 有几百毫秒到一两秒的延迟，页面开着时轻量轮询一次状态。
        if (!running && wanted) {
            vpnStatus.postDelayed(this::refreshVpn, 1200);
        }
    }

    private boolean privateDnsOn() {
        if (Build.VERSION.SDK_INT < 28) return false;
        try {
            String mode = Settings.Global.getString(getContentResolver(), "private_dns_mode");
            return mode != null && !"off".equals(mode);
        } catch (Throwable t) {
            return false;
        }
    }

    private LinearLayout buildListsPanel() {
        LinearLayout panel = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText(I18n.t(getApplicationContext(), "规则列表"));
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        panel.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), "默认开启 4 套基线；切换后立即重建匹配表，不重启浏览器。"));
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
            meta.setText(String.format(Locale.US, I18n.t(getApplicationContext(), "%,d 个域名 · %s"), def.count, def.license));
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
                toast(def.name + (ok ? I18n.t(getApplicationContext(), " 已启用") : I18n.t(getApplicationContext(), " 已关闭")));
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
              .append(String.format(Locale.US, I18n.t(getApplicationContext(), "%,d 个域名 · %s"), def.count, def.license)).append('\n')
              .append(def.source).append('\n')
              .append(def.homepage).append("\n\n");
        }
        sb.append(I18n.t(getApplicationContext(), "规则只用于 IK 内置浏览器的请求级拦截；原始列表版权归各作者所有。"));
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "规则来源与许可"))
                .setMessage(sb.toString())
                .setPositiveButton(I18n.t(getApplicationContext(), "好"), null)
                .show();
    }

    private void runSelfTest() {
        String[][] cases = {
                {"https://doubleclick.net/ad.js", "1", I18n.t(getApplicationContext(), "经典广告域名")},
                {"https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "1", I18n.t(getApplicationContext(), "Google 广告脚本")},
                {"https://example.com/adserver/banner.js", "1", I18n.t(getApplicationContext(), "路径片段命中")},
                {"https://example.com/index.html", "0", I18n.t(getApplicationContext(), "普通站点放行")},
                {"https://www.baidu.com/", "0", I18n.t(getApplicationContext(), "百度主站放行")},
                {"https://api.map.baidu.com/getscript", "0", I18n.t(getApplicationContext(), "地图 SDK 不误伤")},
                {"https://www.youtube.com/", "0", I18n.t(getApplicationContext(), "视频主站不误伤")},
                {"https://www.taobao.com/", "0", I18n.t(getApplicationContext(), "电商主站不误伤")},
                {"https://github.com/", "0", I18n.t(getApplicationContext(), "代码站放行")},
                {"https://ad.azure.com/", "0", I18n.t(getApplicationContext(), "规则例外放行")}
        };
        int pass = 0;
        StringBuilder sb = new StringBuilder();
        for (String[] c : cases) {
            boolean got = AdBlock.blocked(c[0]);
            boolean want = "1".equals(c[1]);
            boolean ok = got == want;
            if (ok) pass++;
            sb.append(ok ? "✓ " : "✗ ")
              .append(c[2]).append("：").append(got ? I18n.t(getApplicationContext(), "拦截") : I18n.t(getApplicationContext(), "放行"))
              .append(want == got ? "" : I18n.t(getApplicationContext(), "（应为 ") + (want ? I18n.t(getApplicationContext(), "拦截") : I18n.t(getApplicationContext(), "放行")) + "）").append('\n');
        }
        sb.append('\n').append(I18n.t(getApplicationContext(), "域名规则 ")).append(String.format(Locale.US, "%,d", AdBlock.domainCount(this))).append(I18n.t(getApplicationContext(), " 个"))
          .append(I18n.t(getApplicationContext(), " · 列表 ")).append(AdBlock.activeListCount(this)).append("/").append(AdBlock.lists(this).size())
          .append(I18n.t(getApplicationContext(), " · 规则 v")).append(AdBlock.version(this))
          .append(I18n.t(getApplicationContext(), "\nCNAME 伪装拦截 ")).append(AdBlock.cnameCount(this)).append(I18n.t(getApplicationContext(), " 个"));
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "规则自测 ") + pass + "/" + cases.length)
                .setMessage(sb.toString())
                .setPositiveButton(I18n.t(getApplicationContext(), "好"), null)
                .show();
    }

    private void askRemoteRules() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setHint(I18n.t(getApplicationContext(), "https://…/adblock_rules.json（hosts / paths 数组）"));
        in.setText(getSharedPreferences("ik_adblock", MODE_PRIVATE).getString("remote_url", ""));
        in.setSingleLine(false);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "规则热更"))
                .setMessage(I18n.t(getApplicationContext(), "下载同格式 JSON 覆盖本地缓存，立即生效；清空网址可删除远端规则。"))
                .setView(in)
                .setPositiveButton(I18n.t(getApplicationContext(), "拉取"), (d, w) -> {
                    String u = in.getText().toString().trim();
                    getSharedPreferences("ik_adblock", MODE_PRIVATE).edit()
                            .putString("remote_url", u).apply();
                    if (u.isEmpty()) {
                        java.io.File f = new java.io.File(getFilesDir(), "adblock_remote.json");
                        if (f.exists()) f.delete();
                        AdBlock.reload();
                        toast(I18n.t(getApplicationContext(), "已移除远端规则"));
                        return;
                    }
                    toast(I18n.t(getApplicationContext(), "正在拉取规则…"));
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
                                throw new Exception(I18n.t(getApplicationContext(), "缺少 hosts/paths 字段"));
                            java.io.File f = new java.io.File(getFilesDir(), "adblock_remote.json");
                            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(f)) {
                                fo.write(txt.getBytes("UTF-8"));
                            }
                        } catch (Throwable t) {
                            err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                        }
                        final String fe = err;
                        runOnUiThread(() -> {
                            if (fe != null) { toast(I18n.t(getApplicationContext(), "拉取失败：") + fe); return; }
                            AdBlock.reload();
                            toast(I18n.t(getApplicationContext(), "规则已更新并生效"));
                        });
                    }).start();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void askCustom() {
        final EditText et = new EditText(this);
        et.setHint(I18n.t(getApplicationContext(), "例如 ads.example.com"));
        et.setTextSize(14);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "添加广告域名"))
                .setView(et)
                .setPositiveButton(I18n.t(getApplicationContext(), "添加"), (d, w) -> {
                    AdBlock.addCustom(this, et.getText().toString());
                    AdBlock.flush(this);
                    refreshStats();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void askWhitelist() {
        Set<String> wl = AdBlock.whitelist(this);
        final EditText et = new EditText(this);
        et.setHint(I18n.t(getApplicationContext(), "整站放行，例如 example.com"));
        et.setTextSize(14);
        StringBuilder sb = new StringBuilder();
        for (String w : wl) sb.append(w).append('\n');
        TextView cur = new TextView(this);
        cur.setTextSize(12);
        cur.setTextColor(Tools.subTextColor(this));
        cur.setText(wl.isEmpty() ? I18n.t(getApplicationContext(), "当前没有白名单") : I18n.t(getApplicationContext(), "当前：") + sb.toString().trim());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), 0, dp(20), 0);
        box.addView(cur);
        box.addView(et);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "白名单"))
                .setView(box)
                .setPositiveButton(I18n.t(getApplicationContext(), "添加"), (d, w) -> {
                    wl.add(et.getText().toString().trim());
                    AdBlock.setWhitelist(this, wl);
                    refreshStats();
                })
                .setNeutralButton(I18n.t(getApplicationContext(), "清空"), (d, w) -> {
                    wl.clear();
                    AdBlock.setWhitelist(this, wl);
                    refreshStats();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    @Override protected void onPause() {
        super.onPause();
        AdBlock.flush(this);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStats();
        refreshVpn();
    }

    private void refreshStats() {
        if (statText == null) return;
        int total = AdBlock.hits(this);
        int today = AdBlock.todayHits(this);
        hitBig.setText(String.valueOf(total));
        statText.setText(I18n.t(getApplicationContext(), "个广告请求已被拦下"));
        todayText.setText(I18n.t(getApplicationContext(), "今日 ") + today + I18n.t(getApplicationContext(), " 次 · ") + String.format(Locale.US, "%,d", AdBlock.domainCount(this))
                + I18n.t(getApplicationContext(), " 个域名 · ") + AdBlock.activeListCount(this) + "/" + AdBlock.lists(this).size()
                + I18n.t(getApplicationContext(), " 列表 · 规则 v") + AdBlock.version(this)
                + I18n.t(getApplicationContext(), " · 约省 ") + AdBlock.savedText(this)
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
                recentBox.setText(I18n.t(getApplicationContext(), "还没有拦截记录"));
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
