package com.roomarchive.server;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 网络抓包（5.6.102 / 662 新增）
 *
 * 两个开关：
 *   · 网页抓包 —— 插件网页与内置浏览器里的 fetch / XHR / WebSocket / 资源加载（JS 钩子，免 root 免证书）
 *   · 整机抓包 —— 所有 App 的 HTTP 明文 + HTTPS 连接元数据（VpnService 把系统代理指到本地代理）
 *
 * 抓到的数据只在内存里，最多 800 条，随时可导 HAR / TXT 到 Download/IK工具箱/抓包。
 */
public class NetCaptureActivity extends BaseActivity {

    private static final int REQ_VPN = 8802;
    private static final int RENDER_MAX = 200;

    private TextView big, statLine, subLine, emptyText, listHead;
    private LinearLayout listBox, filterRow;
    private EditText search;
    private Switch swWeb, swVpn, swBody;
    private boolean updating = false;
    private boolean refreshPending = false;

    private String filter = "all";
    private String query = "";
    private String appPkg = "";                 // 只看某个应用（点行内图标设置）
    private TextView appChip;                    // 当前应用筛选的提示胶囊
    private final java.text.SimpleDateFormat hms = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), 0, dp(20), dp(34));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));
        UiKit.skirtBars(this, sv, dp(18), 0);

        root.addView(UiKit.header(this, "NET CAPTURE", I18n.t(getApplicationContext(), "网络抓包"),
                I18n.t(getApplicationContext(), "两种抓法：插件网页里的请求（免 root、免证书，连正文都能看）；整机的 HTTP 明文与 HTTPS 连接元数据（域名/SNI/字节数/耗时，内容不解密）。")));

        // hero：条数 + 统计
        LinearLayout hero = UiKit.panel(this);
        hero.addView(UiKit.chip(this, I18n.t(getApplicationContext(), "本次抓包"), Tools.accentColor(this)),
                new LinearLayout.LayoutParams(-2, -2));
        big = new TextView(this);
        big.setText("0");
        big.setTextSize(46);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        big.setTextColor(Tools.textColor(this));
        Tools.tabular(big);
        big.setPadding(0, dp(8), 0, 0);
        hero.addView(big);
        statLine = new TextView(this);
        statLine.setTextSize(13);
        statLine.setTextColor(Tools.subTextColor(this));
        hero.addView(statLine);
        subLine = new TextView(this);
        subLine.setTextSize(12);
        subLine.setTextColor(Tools.subTextColor(this));
        subLine.setPadding(0, dp(6), 0, 0);
        subLine.setLineSpacing(dp(3), 1f);
        hero.addView(subLine);
        root.addView(hero, lp());

        // 开关面板
        LinearLayout swPanel = UiKit.panel(this);
        swWeb = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "网页抓包"),
                I18n.t(getApplicationContext(), "插件网页 / 内置浏览器里的 fetch、XHR、WebSocket、静态资源；能看到请求头、响应头与正文"),
                NetCapture.webOn(this), v -> onWeb(v));
        view(swPanel, dp(10));
        swVpn = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "整机抓包"),
                I18n.t(getApplicationContext(), "所有 App 走本地代理：HTTP 看全文，HTTPS 只到域名/SNI/字节（需授权 VPN；与广告拦截互斥）"),
                NetCapture.vpnOn(this), v -> onVpn(v));
        view(swPanel, dp(10));
        swBody = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "保留正文"),
                I18n.t(getApplicationContext(), "关掉只留 URL / 状态 / 耗时，长局更省内存（正文单条上限 4KB）"),
                NetCapture.keepBody(this), v -> NetCapture.setKeepBody(this, v));
        root.addView(swPanel, lp());

        // 筛选
        LinearLayout filPanel = UiKit.panel(this);
        TextView fh = new TextView(this);
        fh.setText(I18n.t(getApplicationContext(), "筛选"));
        fh.setTextSize(13);
        fh.setTypeface(Typeface.DEFAULT_BOLD);
        fh.setTextColor(Tools.textColor(this));
        filPanel.addView(fh);
        filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, dp(10), 0, 0);
        filPanel.addView(filterRow);

        appChip = new TextView(this);
        appChip.setTextSize(12);
        appChip.setTypeface(Typeface.DEFAULT_BOLD);
        appChip.setGravity(Gravity.CENTER);
        appChip.setPadding(dp(12), dp(7), dp(12), dp(7));
        appChip.setTextColor(0xFFFFFFFF);
        appChip.setBackground(Tools.pillButton(this, 18, true));
        appChip.setVisibility(View.GONE);
        appChip.setOnClickListener(v -> { appPkg = ""; refreshUI(); });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
        alp.topMargin = dp(8);
        filPanel.addView(appChip, alp);

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint(I18n.t(getApplicationContext(), "按域名或 URL 关键字过滤"));
        search.setTextSize(13);
        search.setTextColor(Tools.textColor(this));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setBackground(Tools.liquidGlassCard(this, 16));
        search.setPadding(dp(14), dp(9), dp(14), dp(9));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                refreshUI();
            }
            public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(10);
        filPanel.addView(search, slp);
        LinearLayout.LayoutParams fp = lp();
        fp.topMargin = dp(12);
        root.addView(filPanel, fp);
        buildFilterChips();

        // 列表
        LinearLayout listPanel = UiKit.panel(this);
        listHead = new TextView(this);
        listHead.setTextSize(13);
        listHead.setTypeface(Typeface.DEFAULT_BOLD);
        listHead.setTextColor(Tools.textColor(this));
        listPanel.addView(listHead);
        emptyText = new TextView(this);
        emptyText.setTextSize(12);
        emptyText.setTextColor(Tools.subTextColor(this));
        emptyText.setPadding(0, dp(10), 0, dp(2));
        emptyText.setLineSpacing(dp(3), 1f);
        listPanel.addView(emptyText);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(6), 0, 0);
        listPanel.addView(listBox);
        LinearLayout.LayoutParams lpp = lp();
        lpp.topMargin = dp(12);
        root.addView(listPanel, lpp);

        // 操作
        TextView har = UiKit.button(this, I18n.t(getApplicationContext(), "导出 HAR"), true, this::doExportHar);
        root.addView(har, buttonLp());
        TextView txt = UiKit.button(this, I18n.t(getApplicationContext(), "导出文本清单"), false, this::doExportTxt);
        root.addView(txt, buttonLp());
        TextView test = UiKit.button(this, I18n.t(getApplicationContext(), "自检（造 3 条样例 + 验导出）"), false, this::doSelfTest);
        root.addView(test, buttonLp());
        TextView clr = UiKit.button(this, I18n.t(getApplicationContext(), "清空记录"), false, () -> {
            NetCapture.clear();
            refreshUI();
            toast(I18n.t(getApplicationContext(), "已清空"));
        });
        root.addView(clr, buttonLp());

        // 说明
        LinearLayout info = UiKit.panel(this);
        TextView it = new TextView(this);
        it.setText(I18n.t(getApplicationContext(),
                "能抓到什么\n"
              + "· 网页抓包：插件网页和内置浏览器里 XHR/fetch 的 URL、方法、状态码、耗时、请求头/响应头、请求体/响应体，WebSocket 的握手与断开，还有静态资源的耗时与传输量。\n"
              + "· 整机抓包：所有 App 的 HTTP 明文请求（含头和正文）；HTTPS 只有 CONNECT 隧道、域名、SNI、上下行字节数和耗时。\n\n"
              + "为什么 HTTPS 内容看不到\n"
              + "Android 7 起，第三方 App 默认只信任系统 CA，不信任用户自己装的证书。不 root 就没有办法替别的 App 解密 HTTPS——这不是本功能没做，是系统限制。要解内容，得把 CA 装进系统证书区（root 后做），或者在 App 自己的 WebView 里抓（也就是上面的网页抓包）。\n\n"
              + "数据去哪了\n"
              + "只在当前进程内存里，最多 800 条，单条正文最多 4KB，页面退出后清空；不写数据库、不上传。导出才会落到 Download/IK工具箱/抓包。\n\n"
              + "两个开关会互相顶：整机抓包和广告拦截都是 VPN，同一时刻系统只允许一个，开这个会顺手把那个关掉。"));
        it.setTextSize(12);
        it.setTextColor(Tools.subTextColor(this));
        it.setLineSpacing(dp(4), 1f);
        info.addView(it);
        LinearLayout.LayoutParams ip = lp();
        ip.topMargin = dp(12);
        root.addView(info, ip);

        setContentView(sv);
        hookRefresh();
        refreshUI();
    }

    /* ---------------- UI 辅助 ---------------- */

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams lp() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams buttonLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(48));
        p.topMargin = dp(12);
        return p;
    }

    private void view(LinearLayout parent, int h) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(-1, h));
    }

    /** 开关回调（不直接用 OnCheckedChangeListener，省得每个 lambda 都写两个参数） */
    private interface BoolOn {
        void on(boolean v);
    }

    private Switch addSwitchRow(LinearLayout panel, String title, String sub, boolean checked, final BoolOn l) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        texts.addView(t);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(11);
        s.setTextColor(Tools.subTextColor(this));
        s.setPadding(0, dp(4), dp(8), 0);
        s.setLineSpacing(dp(2), 1f);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        updating = true;
        sw.setChecked(checked);
        updating = false;
        sw.setOnCheckedChangeListener((v, ok) -> {
            if (updating) return;
            l.on(ok);
        });
        row.addView(sw);
        panel.addView(row);
        return sw;
    }

    private void buildFilterChips() {
        filterRow.removeAllViews();
        String[][] f = {
                {"all", I18n.t(getApplicationContext(), "全部")},
                {"web", I18n.t(getApplicationContext(), "网页")},
                {"vpn", I18n.t(getApplicationContext(), "整机")},
                {"fail", I18n.t(getApplicationContext(), "失败")},
                {"slow", I18n.t(getApplicationContext(), "慢 ≥1s")}
        };
        for (String[] x : f) {
            TextView v = new TextView(this);
            v.setText(x[1]);
            v.setTextSize(12);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setGravity(Gravity.CENTER);
            v.setPadding(dp(12), dp(7), dp(12), dp(7));
            boolean on = filter.equals(x[0]);
            v.setTextColor(on ? 0xFFFFFFFF : Tools.subTextColor(this));
            v.setBackground(on ? Tools.pillButton(this, 18, true) : Tools.liquidGlassCard(this, 18));
            final String key = x[0];
            v.setOnClickListener(y -> { filter = key; buildFilterChips(); refreshUI(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = dp(8);
            filterRow.addView(v, p);
        }
    }

    /* ---------------- 开关 ---------------- */

    private void onWeb(boolean on) {
        NetCapture.setWebOn(this, on);
        if (on) {
            NetCapture.attachAll(this);
            toast(I18n.t(getApplicationContext(), "网页抓包已开：打开插件页面就会自动挂钩子"));
        }
        refreshUI();
    }

    private void onVpn(boolean on) {
        if (!on) {
            NetCaptureVpnService.stop(this);
            toast(I18n.t(getApplicationContext(), "整机抓包已停"));
            big.postDelayed(this::refreshUI, 700);
            return;
        }
        try {
            Intent prep = VpnService.prepare(this);
            if (prep != null) {
                startActivityForResult(prep, REQ_VPN);
                return;
            }
            startVpnNow();
        } catch (Throwable t) {
            setSwitch(swVpn, false);
            toast(I18n.t(getApplicationContext(), "无法请求 VPN 授权：") + P0.errorText(t));
        }
    }

    private void startVpnNow() {
        NetCaptureVpnService.start(this);
        setSwitch(swVpn, true);
        toast(I18n.t(getApplicationContext(), "整机抓包已开 · 代理 127.0.0.1:") + NetCaptureVpnService.PORT
                + I18n.t(getApplicationContext(), "，打开别的 App 用一会儿再回来看"));
        big.postDelayed(this::refreshUI, 1200);
    }

    private void setSwitch(Switch sw, boolean on) {
        if (sw == null) return;
        updating = true;
        sw.setChecked(on);
        updating = false;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VPN) {
            if (res == RESULT_OK) {
                startVpnNow();
            } else {
                setSwitch(swVpn, false);
                NetCaptureVpnService.stop(this);
                toast(I18n.t(getApplicationContext(), "没给 VPN 授权，整机抓包开不了（网页抓包不受影响）"));
                refreshUI();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            NetCapture.attachAll(this);
        } catch (Throwable ignored) {}
        refreshUI();
    }

    @Override
    protected void onDestroy() {
        NetCapture.removeListener(pendingRefresh);
        super.onDestroy();
    }

    /* ---------------- 刷新 ---------------- */

    /** 多条记录短时间涌入时合并刷新，避免每来一条就重排一次列表 */
    private final Runnable pendingRefresh = this::refreshUI;
    private android.os.Handler handler;

    private void hookRefresh() {
        handler = new android.os.Handler(getMainLooper());
        NetCapture.addListener(() -> {
            if (refreshPending || handler == null) return;
            refreshPending = true;
            handler.postDelayed(() -> {
                refreshPending = false;
                if (!isFinishing() && !isDestroyed()) refreshUI();
            }, 240);
        });
    }

    private void refreshUI() {
        if (big == null) return;
        NetCapture.Stats st = NetCapture.stats();
        big.setText(String.valueOf(st.total));
        statLine.setText(I18n.t(getApplicationContext(), "网页 ") + st.web
                + I18n.t(getApplicationContext(), " · 整机 ") + st.vpn
                + I18n.t(getApplicationContext(), " · 失败 ") + st.fail
                + I18n.t(getApplicationContext(), " · 慢请求 ") + st.slow);
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t(getApplicationContext(), "平均耗时 ")).append(st.avgMs).append("ms");
        sb.append(" · ").append(st.hosts).append(I18n.t(getApplicationContext(), " 个域名"));
        if (st.apps > 0) sb.append(" · ").append(st.apps).append(I18n.t(getApplicationContext(), " 个应用"));
        if (!st.topApp.isEmpty()) {
            sb.append(I18n.t(getApplicationContext(), " · 最频繁应用 ")).append(st.topApp)
                    .append(" (").append(st.topAppN).append(')');
        }
        if (!st.topHost.isEmpty()) {
            sb.append(I18n.t(getApplicationContext(), " · 最频繁 ")).append(st.topHost).append(" (").append(st.topHostN).append(')');
        }
        sb.append('\n').append(I18n.t(getApplicationContext(), "整机抓包状态："))
                .append(NetCaptureVpnService.isRunning() ? I18n.t(getApplicationContext(), "运行中 · 端口 ")
                        + NetCaptureVpnService.PORT : I18n.t(getApplicationContext(), "未启动"));
        int hooked = NetCapture.webAttached();
        sb.append('\n').append(I18n.t(getApplicationContext(), "网页钩子：已挂 ")).append(hooked)
                .append(I18n.t(getApplicationContext(), " 个 WebView"));
        if (hooked == 0) sb.append(I18n.t(getApplicationContext(), "（回插件页面刷新一下才会挂上）"));
        else if (st.web == 0) sb.append(I18n.t(getApplicationContext(), "（去插件页面点几下就有记录）"));
        subLine.setText(sb.toString());

        setSwitch(swWeb, NetCapture.webOn(this));
        setSwitch(swVpn, NetCapture.vpnOn(this));
        setSwitch(swBody, NetCapture.keepBody(this));

        renderList();
    }

    private List<NetCapture.Rec> filtered() {
        List<NetCapture.Rec> all = NetCapture.snapshot();
        List<NetCapture.Rec> out = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) {   // 新的在上面
            NetCapture.Rec r = all.get(i);
            if ("web".equals(filter) && !NetCapture.SRC_WEB.equals(r.src)) continue;
            if ("vpn".equals(filter) && !NetCapture.SRC_VPN.equals(r.src)) continue;
            if ("fail".equals(filter) && !r.failed()) continue;
            if ("slow".equals(filter) && r.ms < 1000) continue;
            if (!appPkg.isEmpty() && !appPkg.equals(r.pkg)) continue;
            if (!query.isEmpty()) {
                String hay = (r.url == null ? "" : r.url);
                String h = (r.host == null ? "" : r.host);
                if (!hay.toLowerCase(Locale.ROOT).contains(query) && !h.toLowerCase(Locale.ROOT).contains(query)) continue;
            }
            out.add(r);
            if (out.size() >= 2000) break;
        }
        return out;
    }

    private void renderList() {
        List<NetCapture.Rec> list = filtered();
        listBox.removeAllViews();
        // 折叠：来源 + 方法 + URL + 应用 + 状态 相同的，只铺最新一条，旁边标 ×N
        java.util.LinkedHashMap<String, Integer> idx = new java.util.LinkedHashMap<>();
        java.util.HashMap<String, Integer> cnt = new java.util.HashMap<>();
        List<NetCapture.Rec> uniq = new ArrayList<>();
        for (NetCapture.Rec r : list) {
            String k = r.src + "|" + r.method + "|" + r.url + "|" + r.pkg + "|" + r.status;
            if (!idx.containsKey(k)) {
                idx.put(k, uniq.size());
                uniq.add(r);
                cnt.put(k, 1);
            } else {
                cnt.put(k, cnt.get(k) + 1);
            }
        }
        listHead.setText(I18n.t(getApplicationContext(), "请求列表") + " · " + list.size()
                + I18n.t(getApplicationContext(), " 条")
                + (uniq.size() == list.size() ? "" : " · " + uniq.size() + I18n.t(getApplicationContext(), " 行")));
        refreshAppChip();
        if (list.isEmpty()) {
            emptyText.setVisibility(View.VISIBLE);
            emptyText.setText(NetCapture.size() == 0
                    ? I18n.t(getApplicationContext(), "还没抓到东西。开「网页抓包」后回插件页面点几下；或者开「整机抓包」后去别的 App 里逛逛，再回来这里。")
                    : I18n.t(getApplicationContext(), "当前筛选条件下没有记录，换个筛选或清空搜索词。"));
            return;
        }
        emptyText.setVisibility(View.GONE);
        int n = Math.min(uniq.size(), RENDER_MAX);
        for (int i = 0; i < n; i++) {
            NetCapture.Rec r = uniq.get(i);
            String k = r.src + "|" + r.method + "|" + r.url + "|" + r.pkg + "|" + r.status;
            Integer c = cnt.get(k);
            listBox.addView(rowView(r, c == null ? 1 : c));
        }
        if (uniq.size() > n) {
            TextView more = new TextView(this);
            more.setText(I18n.t(getApplicationContext(), "还有 ") + (uniq.size() - n)
                    + I18n.t(getApplicationContext(), " 行没铺开（导 HAR 能看全）"));
            more.setTextSize(11);
            more.setTextColor(Tools.subTextColor(this));
            more.setPadding(0, dp(8), 0, 0);
            listBox.addView(more);
        }
    }

    /** 应用筛选胶囊：只在点了某个应用图标之后出现，点它取消 */
    private void refreshAppChip() {
        if (appChip == null) return;
        if (appPkg.isEmpty()) {
            appChip.setVisibility(View.GONE);
            return;
        }
        appChip.setVisibility(View.VISIBLE);
        appChip.setText(I18n.t(getApplicationContext(), "只看 ") + NetCapture.labelOf(this, appPkg) + "  ×");
    }

    /** 长按一条记录：复制、只看这个应用、删掉这条 */
    private void showRowMenu(NetCapture.Rec r) {
        final List<String> items = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        items.add(I18n.t(getApplicationContext(), "复制 URL"));
        acts.add(() -> { copy(r.url); toast(I18n.t(getApplicationContext(), "URL 已复制")); });
        items.add(I18n.t(getApplicationContext(), "复制 cURL"));
        acts.add(() -> { copy(NetCapture.curl(r)); toast(I18n.t(getApplicationContext(), "cURL 已复制")); });
        items.add(I18n.t(getApplicationContext(), "复制全文"));
        acts.add(() -> { copy(fullText(r)); toast(I18n.t(getApplicationContext(), "全部内容已复制")); });
        if (!r.pkg.isEmpty()) {
            items.add(I18n.t(getApplicationContext(), "只看这个应用：")
                    + (r.appLabel == null || r.appLabel.isEmpty() ? r.pkg : r.appLabel));
            acts.add(() -> { appPkg = r.pkg; refreshUI(); });
        }
        items.add(I18n.t(getApplicationContext(), "删掉这条"));
        acts.add(() -> {
            NetCapture.remove(r.id);
            refreshUI();
            toast(I18n.t(getApplicationContext(), "已删掉这条"));
        });
        new android.app.AlertDialog.Builder(this)
                .setItems(items.toArray(new String[0]), (d, i) -> {
                    try { acts.get(i).run(); } catch (Throwable ignored) {}
                })
                .show();
    }

    /** 导出文件名里的筛选标记，避免几次导出分不清 */
    private String exportTag() {
        StringBuilder sb = new StringBuilder();
        if (!"all".equals(filter)) {
            if ("web".equals(filter)) sb.append("web");
            else if ("vpn".equals(filter)) sb.append("vpn");
            else if ("fail".equals(filter)) sb.append("fail");
            else if ("slow".equals(filter)) sb.append("slow");
        }
        if (!appPkg.isEmpty()) {
            if (sb.length() > 0) sb.append('-');
            sb.append(appPkg.replace('.', '_'));
        }
        if (!query.isEmpty()) {
            if (sb.length() > 0) sb.append('-');
            sb.append(query.replaceAll("[^a-zA-Z0-9]", "_"));
        }
        String out = sb.toString();
        return out.length() > 40 ? out.substring(0, 40) : out;
    }

    private View rowView(NetCapture.Rec r, int dup) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.setBackground(Tools.liquidGlassCard(this, 14));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(8);
        box.setLayoutParams(bp);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        int color = r.failed() ? 0xFFEF4444 : (r.ms >= 1000 ? 0xFFF59E0B : 0xFF34D399);
        TextView st = UiKit.chip(this, r.status == 0 ? (r.failed() ? "ERR" : "—") : String.valueOf(r.status), color);
        top.addView(st);

        TextView m = new TextView(this);
        m.setText((NetCapture.SRC_VPN.equals(r.src)
                ? I18n.t(getApplicationContext(), "整机")
                : I18n.t(getApplicationContext(), "网页"))
                + "·" + (r.method == null ? "" : r.method));
        m.setTextSize(10);
        m.setTypeface(Typeface.DEFAULT_BOLD);
        m.setTextColor(Tools.accentColor(this));
        m.setPadding(dp(8), 0, 0, 0);
        top.addView(m);

        TextView t = new TextView(this);
        StringBuilder meta = new StringBuilder();
        meta.append(String.format(Locale.US, "%dms", r.ms));
        if (r.resSize > 0) meta.append(" · ").append(sizeText(r.resSize));
        t.setText(meta.toString());
        t.setTextSize(10);
        t.setTextColor(Tools.subTextColor(this));
        t.setSingleLine(true);
        t.setPadding(dp(8), 0, 0, 0);
        top.addView(t);
        if (dup > 1) {
            TextView dn = new TextView(this);
            dn.setText("×" + dup);
            dn.setTextSize(9);
            dn.setTypeface(Typeface.DEFAULT_BOLD);
            dn.setTextColor(Tools.accentColor(this));
            dn.setPadding(dp(8), 0, 0, 0);
            top.addView(dn);
        }
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));

        TextView tt = new TextView(this);
        tt.setText(hms.format(new java.util.Date(r.ts)));
        tt.setTextSize(9);
        tt.setTextColor(Tools.subTextColor(this));
        top.addView(tt);
        box.addView(top);

        // 名称左边挂应用图标：一眼看出这条是谁发的
        LinearLayout hostRow = new LinearLayout(this);
        hostRow.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.Drawable ic = NetCapture.iconOf(this, r.pkg);
        if (ic != null) {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageDrawable(ic);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(17), dp(17));
            ilp.rightMargin = dp(7);
            if (!r.pkg.isEmpty()) {
                iv.setOnClickListener(v -> {
                    appPkg = r.pkg;
                    refreshUI();
                    toast(I18n.t(getApplicationContext(), "只看 ") + r.appLabel);
                });
            }
            hostRow.addView(iv, ilp);
        }
        TextView host = new TextView(this);
        host.setText(r.host == null || r.host.isEmpty() ? r.url : r.host);
        host.setTextSize(13);
        host.setTypeface(Typeface.DEFAULT_BOLD);
        host.setTextColor(Tools.textColor(this));
        host.setSingleLine(true);
        host.setEllipsize(TextUtils.TruncateAt.END);
        hostRow.addView(host, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(hostRow);

        // SNI 标记和路径走同一行：放 top 行一旦域名长就把「SNI」挤成竖排单字，很难看
        String pathStr = pathOf(r.url);
        boolean showPath = pathStr != null && !pathStr.isEmpty() && !"/".equals(pathStr);
        if (!r.sni.isEmpty() || showPath) {
            android.text.SpannableStringBuilder pb = new android.text.SpannableStringBuilder();
            if (!r.sni.isEmpty()) {
                int s0 = pb.length();
                pb.append("SNI");
                pb.setSpan(new android.text.style.ForegroundColorSpan(0xFF60A5FA), s0, pb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (showPath) {
                if (pb.length() > 0) pb.append(" · ");
                pb.append(pathStr);
            }
            TextView path = new TextView(this);
            path.setText(pb);
            path.setTextSize(11);
            path.setTextColor(Tools.subTextColor(this));
            path.setSingleLine(true);
            path.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(path);
        }

        if (!r.err.isEmpty()) {
            TextView er = new TextView(this);
            er.setText(r.err);
            er.setTextSize(11);
            er.setTextColor(0xFFEF4444);
            er.setSingleLine(true);
            box.addView(er);
        }

        box.setOnClickListener(v -> openDetail(r));
        box.setOnLongClickListener(v -> { showRowMenu(r); return true; });
        Tools.addPressAnimation(box);
        return box;
    }

    private String pathOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String p = u.getPath();
            if (p == null) p = "/";
            if (u.getQuery() != null) p += "?" + u.getQuery();
            return p;
        } catch (Throwable t) {
            return url;
        }
    }

    private String sizeText(long n) {
        if (n < 0) return "";
        if (n < 1024) return n + "B";
        if (n < 1024 * 1024) return String.format(Locale.US, "%.1fKB", n / 1024.0);
        return String.format(Locale.US, "%.1fMB", n / 1048576.0);
    }

    /* ---------------- 详情 ---------------- */

    private void openDetail(NetCapture.Rec r) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(Tools.liquidGlassCard(this, 22));

        TextView title = new TextView(this);
        title.setText(r.host == null || r.host.isEmpty() ? I18n.t(getApplicationContext(), "请求详情") : r.host);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        box.addView(title);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(8), 0, 0);
        sv.addView(body, new ScrollView.LayoutParams(-1, -2));

        add(body, I18n.t(getApplicationContext(), "来源"),
                (NetCapture.SRC_VPN.equals(r.src) ? I18n.t(getApplicationContext(), "整机") : I18n.t(getApplicationContext(), "网页"))
                        + " · " + r.kind);
        String appText;
        if (r.appLabel != null && !r.appLabel.isEmpty()) {
            appText = r.appLabel + (r.pkg.isEmpty() ? "" : "（" + r.pkg + "）")
                    + (r.uid >= 0 ? " · uid " + r.uid : "");
        } else {
            appText = I18n.t(getApplicationContext(), "未知应用")
                    + (r.uid >= 0 ? " · uid " + r.uid : I18n.t(getApplicationContext(), "（系统未给出归属）"));
        }
        add(body, I18n.t(getApplicationContext(), "发起应用"), appText);
        add(body, I18n.t(getApplicationContext(), "方法"), r.method);
        add(body, I18n.t(getApplicationContext(), "URL"), r.url);
        add(body, I18n.t(getApplicationContext(), "状态"), String.valueOf(r.status));
        add(body, I18n.t(getApplicationContext(), "耗时"), r.ms + "ms");
        if (r.reqSize >= 0) add(body, I18n.t(getApplicationContext(), "请求大小"), sizeText(r.reqSize));
        if (r.resSize >= 0) add(body, I18n.t(getApplicationContext(), "响应大小"), sizeText(r.resSize));
        if (!r.sni.isEmpty()) add(body, "SNI", r.sni);
        if (!r.note.isEmpty()) add(body, I18n.t(getApplicationContext(), "备注"),
                I18n.t(getApplicationContext(), r.note));
        if (!r.err.isEmpty()) add(body, I18n.t(getApplicationContext(), "错误"), r.err);
        if (!r.reqHeaders.isEmpty()) add(body, I18n.t(getApplicationContext(), "请求头"), mapText(r.reqHeaders));
        if (r.reqBody != null && !r.reqBody.isEmpty()) add(body, I18n.t(getApplicationContext(), "请求体"), r.reqBody);
        if (!r.resHeaders.isEmpty()) add(body, I18n.t(getApplicationContext(), "响应头"), mapText(r.resHeaders));
        if (r.resBody != null && !r.resBody.isEmpty()) add(body, I18n.t(getApplicationContext(), "响应体"), r.resBody);

        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1);
        sp.topMargin = dp(8);
        box.addView(sv, sp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(12), 0, 0);
        TextView cpUrl = UiKit.button(this, I18n.t(getApplicationContext(), "复制 URL"), false, () -> {
            copy(r.url);
            toast(I18n.t(getApplicationContext(), "URL 已复制"));
        });
        TextView cpCurl = UiKit.button(this, I18n.t(getApplicationContext(), "复制 cURL"), false, () -> {
            copy(NetCapture.curl(r));
            toast(I18n.t(getApplicationContext(), "cURL 已复制"));
        });
        TextView cpAll = UiKit.button(this, I18n.t(getApplicationContext(), "复制全文"), false, () -> {
            copy(fullText(r));
            toast(I18n.t(getApplicationContext(), "全部内容已复制"));
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(46), 1);
        bp.rightMargin = dp(8);
        btns.addView(cpUrl, bp);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, dp(46), 1);
        bp2.rightMargin = dp(8);
        btns.addView(cpCurl, bp2);
        btns.addView(cpAll, new LinearLayout.LayoutParams(0, dp(46), 1));
        box.addView(btns);

        TextView close = UiKit.button(this, I18n.t(getApplicationContext(), "关闭"), true, d::dismiss);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(46));
        clp.topMargin = dp(10);
        box.addView(close, clp);

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.78f));
        }
        d.show();
    }

    private void add(LinearLayout parent, String k, String v) {
        TextView t = new TextView(this);
        t.setText(k + "：" + (v == null ? "" : v));
        t.setTextSize(12);
        t.setTextColor(Tools.textColor(this));
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, 0, 0, dp(7));
        t.setTextIsSelectable(true);
        parent.addView(t);
    }

    private String mapText(Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        }
        return sb.toString().trim();
    }

    private String fullText(NetCapture.Rec r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.method).append(' ').append(r.url).append('\n');
        sb.append("app=").append(r.appLabel == null || r.appLabel.isEmpty() ? "?" : r.appLabel)
                .append(r.pkg.isEmpty() ? "" : " (" + r.pkg + ")").append('\n');
        sb.append("status=").append(r.status).append(" time=").append(r.ms).append("ms\n\n");
        sb.append(I18n.t(getApplicationContext(), "[请求头]\n")).append(mapText(r.reqHeaders)).append("\n\n");
        if (r.reqBody != null && !r.reqBody.isEmpty()) sb.append(I18n.t(getApplicationContext(), "[请求体]\n")).append(r.reqBody).append("\n\n");
        sb.append(I18n.t(getApplicationContext(), "[响应头]\n")).append(mapText(r.resHeaders)).append("\n\n");
        if (r.resBody != null && !r.resBody.isEmpty()) sb.append(I18n.t(getApplicationContext(), "[响应体]\n")).append(r.resBody);
        if (!r.err.isEmpty()) sb.append(I18n.t(getApplicationContext(), "\n[错误] ")).append(r.err);
        return sb.toString();
    }

    private void copy(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("IK netcap", s));
        } catch (Throwable ignored) {}
    }

    /* ---------------- 导出 / 自检 ---------------- */

    private void doExportHar() {
        try {
            List<NetCapture.Rec> picked = filtered();
            if (picked.isEmpty()) {
                toast(I18n.t(getApplicationContext(), "当前筛选下没有记录可导"));
                return;
            }
            File f = NetCapture.exportHar(this, picked, exportTag());
            UiKit.sheet(this, I18n.t(getApplicationContext(), "已导出 HAR"),
                    I18n.t(getApplicationContext(), "这次只导当前筛选出来的 ") + picked.size()
                            + I18n.t(getApplicationContext(), " 条（不是全部记录）。\n\n") + f.getAbsolutePath()
                            + "\n\n" + I18n.t(getApplicationContext(), "Chrome DevTools、Charles、Postman 都能直接导入。"),
                    I18n.t(getApplicationContext(), "知道了"), null, null, null).show();
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "导出失败：") + P0.errorText(t));
        }
    }

    private void doExportTxt() {
        try {
            List<NetCapture.Rec> picked = filtered();
            if (picked.isEmpty()) {
                toast(I18n.t(getApplicationContext(), "当前筛选下没有记录可导"));
                return;
            }
            File f = NetCapture.exportTxt(this, picked, exportTag());
            UiKit.sheet(this, I18n.t(getApplicationContext(), "已导出文本"),
                    I18n.t(getApplicationContext(), "这次只导当前筛选出来的 ") + picked.size()
                            + I18n.t(getApplicationContext(), " 条。\n\n") + f.getAbsolutePath(),
                    I18n.t(getApplicationContext(), "知道了"), null, null, null).show();
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "导出失败：") + P0.errorText(t));
        }
    }

    private void doSelfTest() {
        StringBuilder sb = new StringBuilder();
        List<NetCapture.Rec> before = NetCapture.snapshot();
        int mark = before.size();
        try {
            NetCapture.fake(this, "https://self-test.ik/xhr-ok", 200, 34);
            NetCapture.Rec e = NetCapture.fake(this, "https://self-test.ik/xhr-404", 404, 88);
            e.err = "HTTP 404";
            NetCapture.Rec slow = NetCapture.fake(this, "https://self-test.ik/slow", 200, 1680);
            slow.kind = "fetch";
            NetCapture.Stats st = NetCapture.stats();
            sb.append(I18n.t(getApplicationContext(), "1) 追加 3 条样例：")).append(st.total >= mark + 3 ? "通过" : "失败").append('\n');

            List<NetCapture.Rec> now = NetCapture.snapshot();
            NetCapture.Rec last = now.isEmpty() ? null : now.get(now.size() - 1);
            boolean okLast = last != null && "https://self-test.ik/slow".equals(last.url)
                    && !last.failed() && last.ms >= 1000;
            sb.append(I18n.t(getApplicationContext(), "2) 环形缓冲末条顺序与字段：")).append(okLast ? "通过" : "失败").append('\n');

            int fails = 0;
            for (NetCapture.Rec r : now) if (r.url != null && r.url.contains("self-test") && r.failed()) fails++;
            sb.append(I18n.t(getApplicationContext(), "3) 失败判定：")).append(fails == 1 ? "通过（1 条 404）" : "失败（" + fails + " 条）").append('\n');

            String curl = NetCapture.curl(last);
            sb.append(I18n.t(getApplicationContext(), "4) cURL 生成：")).append(curl != null && curl.contains("curl -X")).append('\n');

            File har = NetCapture.exportHar(this);
            boolean okHar = har.exists() && har.length() > 200;
            sb.append(I18n.t(getApplicationContext(), "5) HAR 导出：")).append(okHar ? "通过 " + har.length() + " 字节" : "失败").append('\n');
            sb.append("    ").append(har.getAbsolutePath()).append('\n');

            File txt = NetCapture.exportTxt(this);
            sb.append(I18n.t(getApplicationContext(), "6) 文本导出：")).append(txt.exists() && txt.length() > 50 ? "通过" : "失败").append('\n');

            String sni = NetProxy.sniOf(null);
            sb.append(I18n.t(getApplicationContext(), "7) SNI 解析（空输入不崩）：")).append(sni.isEmpty() ? "通过" : "异常").append('\n');

            // 清掉自检产生的三条，别污染真实记录
            sb.append(I18n.t(getApplicationContext(), "8) 清理样例：")).append("已清空全部记录（自检会清一次，重新抓即可）").append('\n');
            NetCapture.clear();
        } catch (Throwable t) {
            sb.append(I18n.t(getApplicationContext(), "自检中断：")).append(P0.errorText(t));
        }
        UiKit.sheet(this, I18n.t(getApplicationContext(), "自检结果"), sb.toString(),
                I18n.t(getApplicationContext(), "知道了"), null, null, null).show();
        refreshUI();
    }

    private void toast(String s) {
        try { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
    }
}
