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
    private static final int RENDER_STEP = 40;   // 首屏先铺 40 行，滚动不用一次建 200 个 View

    private TextView big, statLine, subLine, emptyText, listHead;
    private LinearLayout listBox, filterRow;
    private EditText search;
    private Switch swWeb, swVpn, swBody, swMitm, swPersist;
    private TextView caState;
    /** 5.6.112：当前会话显示 / PC 看板地址 / 自动加载用的滚动容器 */
    private TextView segLine, pcAddr;
    private Switch swPc;
    private ScrollView rootSv;
    private boolean autoLoadLock = false;
    private boolean updating = false;
    private boolean refreshPending = false;

    private String filter = "all";
    private String query = "";
    private String appPkg = "";
    /** 5.6.110：只看某个域名（长按记录 → 只看这个域名），和 appPkg 可叠加 */
    private String hostOnly = "";                 // 只看某个应用（点行内图标设置）
    private TextView appChip;                    // 当前应用筛选的提示胶囊
    private TextView hostChip;                   // 5.6.110：当前域名筛选的提示胶囊
    private TextView warnBar;                    // 连续失败警示
    private TextView undoBar;                    // 删除后的「撤销」
    private NetCapture.Rec undoRec;              // 刚删掉的那条
    private int renderLimit = RENDER_STEP;       // 当前已铺多少行
    private final java.text.SimpleDateFormat hms = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        ScrollView sv = new ScrollView(this);
        rootSv = sv;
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

        // 连续失败警示：同一个域名最近几条全挂时，不用自己翻列表才发现
        warnBar = new TextView(this);
        warnBar.setTextSize(12);
        warnBar.setTextColor(0xFFF59E0B);
        warnBar.setPadding(dp(14), dp(9), dp(14), dp(9));
        warnBar.setBackground(Tools.liquidGlassCard(this, 14));
        warnBar.setVisibility(View.GONE);
        warnBar.setOnClickListener(v -> { filter = "fail"; renderLimit = RENDER_STEP; buildFilterChips(); refreshUI(); });
        LinearLayout.LayoutParams wlp = lp();
        wlp.topMargin = dp(10);
        root.addView(warnBar, wlp);

        // 开关面板
        LinearLayout swPanel = UiKit.panel(this);
        swWeb = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "网页抓包"),
                I18n.t(getApplicationContext(), "插件网页 / 内置浏览器里的 fetch、XHR、WebSocket、静态资源；能看到请求头、响应头与正文"),
                NetCapture.webOn(this), v -> onWeb(v));
        view(swPanel, dp(10));
        swVpn = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "整机抓包"),
                I18n.t(getApplicationContext(), "所有 App 走本地代理：HTTP 看全文；开着下面的 HTTPS 解密还能看正文（需授权 VPN；与广告拦截互斥）"),
                NetCapture.vpnOn(this), v -> onVpn(v));
        view(swPanel, dp(10));
        swBody = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "保留正文"),
                I18n.t(getApplicationContext(), "关掉只留 URL / 状态 / 耗时，长局更省内存（正文单条上限 4KB）"),
                NetCapture.keepBody(this), v -> NetCapture.setKeepBody(this, v));
        view(swPanel, dp(10));
        // 5.6.111：记录落盘，重启/被回收后还能捞回来
        swPersist = addSwitchRow(swPanel,
                I18n.t(getApplicationContext(), "记住记录"),
                I18n.t(getApplicationContext(), "记录写进应用私有目录（一天一个文件、只留最近 3 天），重启或被杀后还能看到上次抓的；关掉就只存内存，退出即清"),
                NetCapStore.persistOn(this), v -> onPersist(v));
        root.addView(swPanel, lp());

        // 5.6.108：HTTPS 要解出正文，得先有一张能被系统认的 CA。这块专门管它
        LinearLayout caPanel = UiKit.panel(this);
        TextView caTitle = new TextView(this);
        caTitle.setText(I18n.t(getApplicationContext(), "HTTPS 证书"));
        caTitle.setTextSize(13);
        caTitle.setTypeface(Typeface.DEFAULT_BOLD);
        caTitle.setTextColor(Tools.textColor(this));
        caPanel.addView(caTitle);

        caState = new TextView(this);
        caState.setTextSize(11);
        caState.setTextColor(Tools.subTextColor(this));
        caState.setPadding(0, dp(6), 0, dp(8));
        caState.setLineSpacing(dp(2), 1f);
        caPanel.addView(caState);

        swMitm = addSwitchRow(caPanel,
                I18n.t(getApplicationContext(), "HTTPS 解密"),
                I18n.t(getApplicationContext(), "开了才解正文：代理按域名现签证书做中间人。不信任用户 CA 的 App 会连不上（Android 7 起大多数第三方 App 都这样），要抓它们得把证书装进系统信任区或 root 后装进系统区"),
                NetCapture.mitmOn(this), v -> onMitm(v));

        LinearLayout caBtns = new LinearLayout(this);
        caBtns.setOrientation(LinearLayout.HORIZONTAL);
        caBtns.setPadding(0, dp(10), 0, 0);
        caBtns.addView(caBtn(I18n.t(getApplicationContext(), "装到系统(root)"), v -> installRootCa()), rowLp());
        caBtns.addView(caBtn(I18n.t(getApplicationContext(), "导出证书"), v -> exportCa()), rowLp());
        caBtns.addView(caBtn(I18n.t(getApplicationContext(), "去安装"), v -> installCa()), rowLp());
        caBtns.addView(caBtn(I18n.t(getApplicationContext(), "清空跳过"), v -> {
            NetCapture.clearMitmSkip(this);
            refreshCaState();
            toast(I18n.t(getApplicationContext(), "已清空：下次访问会重新尝试解密"));
        }), rowLp());
        caBtns.addView(caBtn(I18n.t(getApplicationContext(), "重建"), v -> resetCa()), rowLp());
        // 四颗按钮一行放不下，包一层横滚，别被屏幕右边裁掉
        android.widget.HorizontalScrollView caScroll = new android.widget.HorizontalScrollView(this);
        caScroll.setHorizontalScrollBarEnabled(false);
        caScroll.addView(caBtns, new android.widget.FrameLayout.LayoutParams(-2, -2));
        caPanel.addView(caScroll, new LinearLayout.LayoutParams(-1, -2));
        root.addView(caPanel, lp());
        caState.setText(I18n.t(getApplicationContext(), "正在准备证书…"));
        // 5.6.112：会话分段 —— 一次排查一段，别和上一次的混成一锅
        LinearLayout segPanel = UiKit.panel(this);
        TextView segTitle = new TextView(this);
        segTitle.setText(I18n.t(getApplicationContext(), "抓包分段"));
        segTitle.setTextSize(13);
        segTitle.setTypeface(Typeface.DEFAULT_BOLD);
        segTitle.setTextColor(Tools.textColor(this));
        segPanel.addView(segTitle);
        segLine = new TextView(this);
        segLine.setTextSize(11);
        segLine.setTextColor(Tools.subTextColor(this));
        segLine.setPadding(0, dp(6), 0, dp(9));
        segLine.setLineSpacing(dp(2), 1f);
        segPanel.addView(segLine);
        LinearLayout segBtns = new LinearLayout(this);
        segBtns.setOrientation(LinearLayout.HORIZONTAL);
        segBtns.addView(caBtn(I18n.t(getApplicationContext(), "开新一段"), v -> newSegment()), rowLp());
        segBtns.addView(caBtn(I18n.t(getApplicationContext(), "只看本段"), v -> {
            filter = "sess";
            renderLimit = RENDER_STEP;
            buildFilterChips();
            refreshUI();
        }), rowLp());
        segPanel.addView(segBtns, new LinearLayout.LayoutParams(-1, -2));
        root.addView(segPanel, lp());

        // 5.6.112：电脑上看 —— 手机起个只走局域网的小服务，电脑浏览器里翻记录比手机舒服太多
        LinearLayout pcPanel = UiKit.panel(this);
        TextView pcTitle = new TextView(this);
        pcTitle.setText(I18n.t(getApplicationContext(), "电脑上看（PC 看板）"));
        pcTitle.setTextSize(13);
        pcTitle.setTypeface(Typeface.DEFAULT_BOLD);
        pcTitle.setTextColor(Tools.textColor(this));
        pcPanel.addView(pcTitle);
        pcAddr = new TextView(this);
        pcAddr.setTextSize(11);
        pcAddr.setTextColor(Tools.subTextColor(this));
        pcAddr.setPadding(0, dp(0), 0, dp(8));
        pcAddr.setLineSpacing(dp(2), 1f);
        pcAddr.setOnClickListener(v -> {
            if (NetCapServer.isRunning() && !NetCapServer.url().isEmpty()) {
                copy(NetCapServer.url());
                toast(I18n.t(getApplicationContext(), "看板地址已复制，粘到电脑浏览器里打开"));
            }
        });
        swPc = addSwitchRow(pcPanel,
                I18n.t(getApplicationContext(), "开启看板"),
                I18n.t(getApplicationContext(), "手机和电脑连同一个 WiFi，电脑浏览器打开下面的地址：实时列表、点开看头与正文、复制 cURL、下载 HAR。只接受同网段访问，每次开启换一个 6 位口令，关掉即停"),
                NetCapServer.isRunning(), v -> onPcBoard(v));
        pcPanel.addView(pcAddr);
        root.addView(pcPanel, lp());
        // RSA 2048 两把钥匙首次生成要几百毫秒，别堵在主线程上
        new Thread(() -> {
            try { CaptureCa.ensure(this); } catch (Throwable ignored) {}
            runOnUiThread(this::refreshCaState);
        }, "ca-init").start();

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
        // 七档筛选一行放不下，包一层横向滚动，不再被屏幕右边裁掉
        android.widget.HorizontalScrollView fhs = new android.widget.HorizontalScrollView(this);
        fhs.setHorizontalScrollBarEnabled(false);
        fhs.addView(filterRow, new android.widget.FrameLayout.LayoutParams(-2, -2));
        filPanel.addView(fhs, new LinearLayout.LayoutParams(-1, -2));

        appChip = new TextView(this);
        appChip.setTextSize(12);
        appChip.setTypeface(Typeface.DEFAULT_BOLD);
        appChip.setGravity(Gravity.CENTER);
        appChip.setPadding(dp(12), dp(7), dp(12), dp(7));
        appChip.setTextColor(0xFFFFFFFF);
        appChip.setBackground(Tools.pillButton(this, 18, true));
        appChip.setVisibility(View.GONE);
        appChip.setOnClickListener(v -> { appPkg = ""; renderLimit = RENDER_STEP; refreshUI(); });
        // 两个胶囊并排一行，都不占额外高度
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
        alp.topMargin = dp(8);
        chipRow.addView(appChip, alp);

        hostChip = new TextView(this);
        hostChip.setTextSize(12);
        hostChip.setTypeface(Typeface.DEFAULT_BOLD);
        hostChip.setGravity(Gravity.CENTER);
        hostChip.setPadding(dp(12), dp(7), dp(12), dp(7));
        hostChip.setTextColor(0xFFFFFFFF);
        hostChip.setBackground(Tools.pillButton(this, 18, true));
        hostChip.setVisibility(View.GONE);
        hostChip.setMaxWidth(dp(200));
        hostChip.setSingleLine(true);
        hostChip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        hostChip.setOnClickListener(v -> { hostOnly = ""; renderLimit = RENDER_STEP; refreshUI(); });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.topMargin = dp(8);
        hlp.leftMargin = dp(8);
        chipRow.addView(hostChip, hlp);
        filPanel.addView(chipRow, new LinearLayout.LayoutParams(-1, -2));

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint(I18n.t(getApplicationContext(), "搜 URL / 域名 / 请求头 / 响应体内容"));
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
                renderLimit = RENDER_STEP;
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

        // 删除后的撤销条（6 秒内可点回来）
        undoBar = new TextView(this);
        undoBar.setTextSize(12);
        undoBar.setTypeface(Typeface.DEFAULT_BOLD);
        undoBar.setTextColor(0xFFFFFFFF);
        undoBar.setGravity(Gravity.CENTER);
        undoBar.setPadding(dp(14), dp(10), dp(14), dp(10));
        undoBar.setBackground(Tools.pillButton(this, 18, true));
        undoBar.setVisibility(View.GONE);
        undoBar.setOnClickListener(v -> {
            if (undoRec != null) {
                NetCapture.restore(undoRec);
                undoRec = null;
            }
            undoBar.setVisibility(View.GONE);
            refreshUI();
            toast(I18n.t(getApplicationContext(), "已恢复那条记录"));
        });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-1, -2);
        ulp.topMargin = dp(10);
        root.addView(undoBar, ulp);

        // 操作
        TextView har = UiKit.button(this, I18n.t(getApplicationContext(), "导出 HAR"), true, this::doExportHar);
        root.addView(har, buttonLp());
        TextView txt = UiKit.button(this, I18n.t(getApplicationContext(), "导出文本清单"), false, this::doExportTxt);
        root.addView(txt, buttonLp());
        TextView tools = UiKit.button(this, I18n.t(getApplicationContext(), "更多分析：慢请求排行 / 按域名聚合 / 按应用流量 / 快照对比"), false, this::openTools);
        root.addView(tools, buttonLp());
        TextView test = UiKit.button(this, I18n.t(getApplicationContext(), "自检（造 3 条样例 + 验导出）"), false, this::doSelfTest);
        root.addView(test, buttonLp());
        TextView clr = UiKit.button(this, I18n.t(getApplicationContext(), "清空记录"), false, () -> {
            NetCapture.clearAll(this);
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
              + "· HTTPS 解密：开了以后代理才是中间人——按访问的域名现签证书，正文和响应都能看。代价是不信任「IK 抓包 CA」的 App 会连不上（Android 7 起第三方 App 默认不信任用户证书），所以要么把证书装进系统信任区，要么就只在自家 App 里用。\n\n"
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

        restoreFromDisk();

        // 5.6.112：滚到离底不远就自动再铺一批，不用每次去点「再显示」
        sv.setOnScrollChangeListener((android.view.View.OnScrollChangeListener) (v, x, y, ox, oy) -> {
            if (autoLoadLock || rootSv == null) return;
            int bottom = v.getBottom();
            View child = rootSv.getChildAt(0);
            int contentH = child == null ? 0 : child.getHeight();
            if (contentH <= 0) return;
            int seen = y + bottom;
            if (contentH - seen > dp(300)) return;
            if (renderLimit >= RENDER_MAX) return;
            autoLoadLock = true;
            renderLimit = Math.min(RENDER_MAX, renderLimit + RENDER_STEP);
            renderList();
            rootSv.postDelayed(() -> autoLoadLock = false, 260);
        });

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

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = dp(8);
        return p;
    }

    private TextView caBtn(String label, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(9), dp(14), dp(9));
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(Tools.pillButton(this, 18, true));
        b.setOnClickListener(l);
        return b;
    }

    private void refreshCaState() {
        try {
            if (caState == null) return;
            if (!CaptureCa.ensure(this)) {
                caState.setText(I18n.t(getApplicationContext(), "证书生成失败：再点一次「重建」试试"));
                return;
            }
            String fp = CaptureCa.fpSha256(this);
            String show = fp.length() > 16 ? fp.substring(0, 8) + "…" + fp.substring(fp.length() - 12) : fp;
            boolean in = CaptureCa.installed(this);
            // 5.6.115：证书刚进系统信任区那一刻，把「不再解密」清单清掉——
            // 以前装完还要自己去点「清空跳过」，不点就仍然只看到域名，最容易被当成"抓包没用"
            if (lastInstalled != null && !lastInstalled && in) {
                int n = NetCapture.mitmSkip(this).size();
                NetCapture.clearMitmSkip(this);
                toast(n > 0
                        ? I18n.t(getApplicationContext(), "证书已进系统信任区，已清空 ") + n
                          + I18n.t(getApplicationContext(), " 个「不再解密」域名：重新打开别的 App 就会解出来")
                        : I18n.t(getApplicationContext(), "证书已进系统信任区：重新打开别的 App 就会解出来"));
            }
            lastInstalled = in;
            StringBuilder cs = new StringBuilder();
            cs.append(I18n.t(getApplicationContext(), "指纹")).append(' ').append(show);
            long exp = CaptureCa.expireAt(this);
            if (exp > 0) {
                long days = Math.max(0, (exp - System.currentTimeMillis()) / 86400000L);
                String ymd = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                        .format(new java.util.Date(exp));
                cs.append(" · ").append(I18n.t(getApplicationContext(), "到期 ")).append(ymd)
                        .append(I18n.t(getApplicationContext(), "（还剩 ")).append(days).append(I18n.t(getApplicationContext(), " 天）"));
            }
            cs.append('\n').append(in
                    ? I18n.t(getApplicationContext(), "状态：已装进系统信任区，HTTPS 正文可以解")
                    : I18n.t(getApplicationContext(), "状态：还没进系统信任区。点「装到系统(root)」一步到位；走「去安装」只能装进用户区，多数 App 仍不认（Android 7 起只信任系统 CA）"));
            int skip = NetCapture.mitmSkip(this).size();
            if (skip > 0) {
                cs.append('\n').append(I18n.t(getApplicationContext(), "已跳过 ")).append(skip)
                        .append(I18n.t(getApplicationContext(), " 个域名（握手失败自动记下，走原隧道）；装好证书后点「清空跳过」重试"));
            }
            caState.setText(cs.toString());
            caState.setOnLongClickListener(v -> {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("ca-fp", CaptureCa.fpSha256(this)));
                    toast(I18n.t(getApplicationContext(), "指纹已复制"));
                } catch (Throwable ignored) {}
                return true;
            });
        } catch (Throwable ignored) {}
    }

    private void onMitm(boolean on) {
        NetCapture.setMitmOn(this, on);
        if (on && !CaptureCa.installed(this)) {
            toast(I18n.t(getApplicationContext(), "已开解密，但证书还没进系统信任区：点上面「装到系统(root)」，没 root 会给你一个 Magisk 模块"));
        } else if (on) {
            toast(I18n.t(getApplicationContext(), "HTTPS 解密已开：重新去别的 App 里刷新页面才会看到正文"));
        }
        refreshCaState();
    }

    private void exportCa() {
        try {
            File f = CaptureCa.exportPem(this);
            if (f == null) {
                toast(I18n.t(getApplicationContext(), "导出失败：存储目录不可写，先给个存储权限"));
                return;
            }
            toast(I18n.t(getApplicationContext(), "已导出：") + f.getAbsolutePath());
            try {
                android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
                i.setType("application/x-x509-ca-cert");
                i.putExtra(android.content.Intent.EXTRA_STREAM, IkFileProvider.uriFor(this, f));
                i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(android.content.Intent.createChooser(i, I18n.t(getApplicationContext(), "证书发给谁")));
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "导出失败：") + t.getClass().getSimpleName());
        }
    }

    private void installCa() {
        try {
            if (!CaptureCa.ensure(this)) {
                toast(I18n.t(getApplicationContext(), "证书还没生成"));
                return;
            }
            byte[] der = CaptureCa.caDer(this);
            java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
            ks.load(null, null);
            java.security.cert.Certificate cert = java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(der));
            ks.setCertificateEntry("ik-capture-ca", cert);
            File p12 = new File(getCacheDir(), "ik-capture-ca.p12");
            java.io.FileOutputStream o = new java.io.FileOutputStream(p12);
            ks.store(o, "ik".toCharArray());
            o.close();
            byte[] body = new byte[(int) p12.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(p12);
            int off = 0;
            while (off < body.length) {
                int n = in.read(body, off, body.length - off);
                if (n <= 0) break;
                off += n;
            }
            in.close();
            android.content.Intent i = android.security.KeyChain.createInstallIntent();
            i.putExtra(android.security.KeyChain.EXTRA_PKCS12, body);
            i.putExtra(android.security.KeyChain.EXTRA_NAME, "IK 抓包 CA");
            startActivity(i);
        } catch (Throwable t) {
            // 有的 ROM 不让直接弹安装器，退一步：把证书导出好，带用户去安全设置自己装
            try {
                exportCa();
                toast(I18n.t(getApplicationContext(), "这台机器不让直接弹安装框：已把证书导出到下载目录，去系统设置里选「安装证书 → CA 证书」"));
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {}
        }
    }

    /** 5.6.111：记住记录开关 */
    /* ---------------- 5.6.112 新功能 ---------------- */

    /** 开新一段：老记录留在磁盘（如果开着「记住记录」），内存里只留新的一段，方便对比改版前后 */
    private void newSegment() {
        final long now = NetCapture.sessionId(this);
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "开新一段抓包？"))
                .setMessage(I18n.t(getApplicationContext(), "当前是第 ") + now + I18n.t(getApplicationContext(), " 段，已抓 ")
                        + NetCapture.size() + I18n.t(getApplicationContext(), " 条。开新一段会把内存里的列表清空（磁盘上「记住记录」存下的还在），之后抓的都算第 ")
                        + (now + 1) + I18n.t(getApplicationContext(), " 段。"))
                .setNegativeButton(I18n.t(getApplicationContext(), "算了"), null)
                .setPositiveButton(I18n.t(getApplicationContext(), "开新一段"), (d, w) -> {
                    long v = NetCapture.newSession(this);
                    NetCapture.clear();
                    filter = "sess";
                    renderLimit = RENDER_STEP;
                    buildFilterChips();
                    refreshUI();
                    toast(I18n.t(getApplicationContext(), "第 ") + v + I18n.t(getApplicationContext(), " 段开始"));
                })
                .show();
    }

    private void refreshSeg() {
        if (segLine == null) return;
        long cur = NetCapture.sessionId(this);
        List<NetCapture.Rec> all = NetCapture.snapshot();
        int inCur = 0;
        int segs = 0;
        long last = -1;
        for (NetCapture.Rec r : all) {
            if (r.session == cur) inCur++;
            if (r.session != last) { segs++; last = r.session; }
        }
        String t = I18n.t(getApplicationContext(), "当前第 ") + cur + I18n.t(getApplicationContext(), " 段 · 本段 ")
                + inCur + I18n.t(getApplicationContext(), " 条");
        if (all.size() > inCur) t += I18n.t(getApplicationContext(), " · 另有 ") + (all.size() - inCur)
                + I18n.t(getApplicationContext(), " 条来自以前的段");
        if (segs > 1) t += I18n.t(getApplicationContext(), "（共 ") + segs + I18n.t(getApplicationContext(), " 段）");
        segLine.setText(t);
    }

    private void onPcBoard(boolean on) {
        if (on) {
            try {
                NetCapServer.start(this);
                refreshPcAddr();
                if (NetCapServer.wifiIp().isEmpty()) {
                    toast(I18n.t(getApplicationContext(), "看板已在跑，但没拿到 WiFi 地址：先连上 WiFi（别只开热点）再回来看地址"));
                } else {
                    toast(I18n.t(getApplicationContext(), "看板已开，电脑浏览器打开下面的地址"));
                }
            } catch (Throwable t) {
                toast(I18n.t(getApplicationContext(), "看板起不来：") + P0.errorText(t));
            }
        } else {
            NetCapServer.stop();
            refreshPcAddr();
            toast(I18n.t(getApplicationContext(), "看板已关"));
        }
    }

    private void refreshPcAddr() {
        if (pcAddr == null) return;
        if (!NetCapServer.isRunning()) {
            pcAddr.setText(I18n.t(getApplicationContext(), "看板没开。开了以后这里会显示形如 http://192.168.x.x:8788/?k=123456 的地址，点一下复制。"));
            return;
        }
        String u = NetCapServer.url();
        if (u.isEmpty()) {
            pcAddr.setText(I18n.t(getApplicationContext(), "看板在跑（端口 8788），但没拿到局域网地址：确认连的是 WiFi 而不是移动数据。"));
            return;
        }
        pcAddr.setText(u + "\n" + I18n.t(getApplicationContext(), "点这里复制 · 只对同一 WiFi 的设备开放 · 口令每次开启都变"));
        pcAddr.setTextColor(Tools.accentColor(this));
    }

    /** 重发：抓包最有用的下一步是「改一个参数再打一次」 */
    private void showReplay(NetCapture.Rec r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(6));

        TextView t1 = new TextView(this);
        t1.setText(I18n.t(getApplicationContext(), "URL"));
        t1.setTextSize(12);
        t1.setTextColor(Tools.subTextColor(this));
        box.addView(t1);
        final EditText eu = new EditText(this);
        eu.setText(r.url == null ? "" : r.url);
        eu.setTextSize(12);
        eu.setSingleLine(false);
        eu.setMaxLines(3);
        eu.setTextColor(Tools.textColor(this));
        eu.setBackground(Tools.liquidGlassCard(this, 14));
        eu.setPadding(dp(12), dp(8), dp(12), dp(8));
        box.addView(eu);

        TextView t2 = new TextView(this);
        t2.setText(I18n.t(getApplicationContext(), "请求体（GET 可留空）"));
        t2.setTextSize(12);
        t2.setTextColor(Tools.subTextColor(this));
        t2.setPadding(0, dp(10), 0, 0);
        box.addView(t2);
        final EditText eb = new EditText(this);
        eb.setText(r.reqBody == null ? "" : r.reqBody);
        eb.setTextSize(12);
        eb.setMinLines(3);
        eb.setMaxLines(8);
        eb.setGravity(Gravity.TOP | Gravity.START);
        eb.setTextColor(Tools.textColor(this));
        eb.setBackground(Tools.liquidGlassCard(this, 14));
        eb.setPadding(dp(12), dp(8), dp(12), dp(8));
        box.addView(eb);

        TextView tip = new TextView(this);
        tip.setText(I18n.t(getApplicationContext(), "方法沿用 ") + (r.method == null || r.method.isEmpty() ? "GET" : r.method)
                + I18n.t(getApplicationContext(), "，请求头照原记录抄（去掉 Host / Content-Length）。重发走的不是代理，结果会作为新的一条记录出现在列表里。"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(10), 0, 0);
        tip.setLineSpacing(dp(2), 1f);
        box.addView(tip);

        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "重发请求"))
                .setView(box)
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .setPositiveButton(I18n.t(getApplicationContext(), "发送"), (d, w) -> {
                    String u = eu.getText() == null ? "" : eu.getText().toString().trim();
                    String b = eb.getText() == null ? "" : eb.getText().toString();
                    if (u.isEmpty()) { toast(I18n.t(getApplicationContext(), "URL 不能空着")); return; }
                    toast(I18n.t(getApplicationContext(), "已发出，回来在列表里看结果"));
                    NetReplay.send(this, r, u, r.method, b, (ok, note) -> {
                        toast(note);
                        refreshUI();
                    });
                })
                .show();
    }

    /** 瀑布时序图：一堆请求的先后与重叠，列表里看不出来 */
    private void showWaterfall() {
        List<NetCapture.Rec> all = NetCapture.snapshot();
        if (all.isEmpty()) { toast(I18n.t(getApplicationContext(), "还没有记录")); return; }
        int from = Math.max(0, all.size() - 40);
        final List<NetCapture.Rec> sel = new ArrayList<>(all.subList(from, all.size()));
        java.util.Collections.sort(sel, (a, b) -> Long.compare(a.ts, b.ts));

        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(12));
        box.setBackground(Tools.liquidGlassCard(this, 22));

        TextView title = new TextView(this);
        long start = sel.get(0).ts;
        long end = start;
        for (NetCapture.Rec r : sel) end = Math.max(end, r.ts + Math.max(r.ms, 1));
        title.setText(I18n.t(getApplicationContext(), "瀑布时序 · 最近 ") + sel.size()
                + I18n.t(getApplicationContext(), " 条 · 跨度 ") + (end - start) + "ms");
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        box.addView(title);

        ScrollView sv = new ScrollView(this);
        WaterfallView wv = new WaterfallView(sel);
        sv.addView(wv, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1);
        sp.topMargin = dp(10);
        box.addView(sv, sp);

        TextView close = UiKit.button(this, I18n.t(getApplicationContext(), "关闭"), true, d::dismiss);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(46));
        clp.topMargin = dp(10);
        box.addView(close, clp);

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.94f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.8f));
        }
        d.show();
    }

    /** 横条按时间轴画：左窄条是发出，长度是耗时，颜色区分明文/解密/失败 */
    private class WaterfallView extends View {
        private final List<NetCapture.Rec> list;
        private final android.graphics.Paint bar = new android.graphics.Paint();
        private final android.graphics.Paint txt = new android.graphics.Paint();
        private final android.graphics.Paint grid = new android.graphics.Paint();
        private final int rowH = dp(26);
        private final int padL = dp(112);
        private final int padR = dp(10);
        private final int padT = dp(18);
        private final long t0;
        private final long span;

        WaterfallView(List<NetCapture.Rec> l) {
            super(NetCaptureActivity.this);
            this.list = l;
            long s0 = l.isEmpty() ? 0 : l.get(0).ts;
            long e0 = s0;
            for (NetCapture.Rec r : l) e0 = Math.max(e0, r.ts + Math.max(r.ms, 1));
            this.t0 = s0;
            this.span = Math.max(1, e0 - s0);
            bar.setAntiAlias(true);
            txt.setAntiAlias(true);
            grid.setAntiAlias(true);
            txt.setTextSize(dp(10));
            txt.setColor(Tools.subTextColor(NetCaptureActivity.this));
            grid.setColor(0x22FFFFFF);
            grid.setStrokeWidth(dp(1));
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = padT + list.size() * rowH + dp(26);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            int w = getWidth();
            int plotW = Math.max(dp(20), w - padL - padR);
            // 时间网格：0/25/50/75/100%
            for (int i = 0; i <= 4; i++) {
                float x = padL + plotW * i / 4f;
                c.drawLine(x, padT - dp(6), x, padT + list.size() * rowH, grid);
                String lb = (span * i / 4) + "ms";
                c.drawText(lb, x - txt.measureText(lb) / 2f, padT - dp(10), txt);
            }
            for (int i = 0; i < list.size(); i++) {
                NetCapture.Rec r = list.get(i);
                float y = padT + i * rowH;
                // 行底细线
                c.drawLine(0, y + rowH - dp(1), w, y + rowH - dp(1), grid);
                // 左侧标签：域名（截断）
                String host = r.host == null || r.host.isEmpty() ? r.url : r.host;
                if (host == null) host = "";
                String label = host;
                while (txt.measureText(label) > padL - dp(46) && label.length() > 4) {
                    label = label.substring(0, label.length() - 2);
                }
                if (!label.equals(host)) label = label + "…";
                float ty = y + rowH / 2f + dp(4);
                c.drawText(label, dp(2), ty, txt);
                // 状态色块
                int col;
                String note = r.note == null ? "" : r.note;
                if (r.failed()) col = 0xFFFF6B6B;
                else if (note.startsWith("HTTPS 已解密")) col = 0xFF3FD6A4;
                else if (NetCapture.SRC_WEB.equals(r.src)) col = 0xFF6FA8FF;
                else col = 0xFFA88BFF;
                bar.setColor(col);
                float x0 = padL + plotW * (r.ts - t0) / (float) span;
                float bw = Math.max(dp(3), plotW * Math.max(r.ms, 1) / (float) span);
                if (x0 + bw > w - padR) bw = Math.max(dp(3), w - padR - x0);
                android.graphics.RectF rf = new android.graphics.RectF(
                        x0, y + dp(6), x0 + bw, y + rowH - dp(7));
                c.drawRoundRect(rf, dp(3), dp(3), bar);
                // 右侧耗时
                String msS = r.ms + "ms";
                c.drawText(msS, w - padR - txt.measureText(msS), ty, txt);
            }
            // 图例
            float ly = padT + list.size() * rowH + dp(14);
            String[] lg = {I18n.t(getApplicationContext(), "网页"), I18n.t(getApplicationContext(), "整机"),
                    I18n.t(getApplicationContext(), "已解密"), I18n.t(getApplicationContext(), "失败")};
            int[] lc = {0xFF6FA8FF, 0xFFA88BFF, 0xFF3FD6A4, 0xFFFF6B6B};
            float lx = padL;
            for (int i = 0; i < lg.length; i++) {
                bar.setColor(lc[i]);
                c.drawRoundRect(new android.graphics.RectF(lx, ly - dp(7), lx + dp(9), ly + dp(1)), dp(2), dp(2), bar);
                c.drawText(lg[i], lx + dp(13), ly, txt);
                lx += dp(13) + txt.measureText(lg[i]) + dp(14);
            }
        }
    }

    private void onPersist(boolean on) {
        NetCapStore.setPersistOn(this, on);
        if (on) {
            toast(I18n.t(getApplicationContext(), "开了：之后的记录会存到应用私有目录（只留最近 3 天）"));
        } else {
            toast(I18n.t(getApplicationContext(), "关了：清掉今天已存的，之后只留内存"));
            NetCapStore.clearAll(this);
        }
    }

    private void resetCa() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "重建证书"))
                .setMessage(I18n.t(getApplicationContext(), "旧的 CA 立即作废：已经装进系统的旧证书要手动删掉再装新的，否则 HTTPS 会全部握手失败。确定重建？"))
                .setNegativeButton(I18n.t(getApplicationContext(), "算了"), null)
                .setPositiveButton(I18n.t(getApplicationContext(), "重建"), (d, w) -> {
                    CaptureCa.reset(this);
                    CaptureCa.ensure(this);
                    // 旧证书签的域名全都解不开了，旧跳过记录没有参考价值，一并清掉
                    NetCapture.clearMitmSkip(this);
                    lastInstalled = false;
                    refreshCaState();
                    toast(I18n.t(getApplicationContext(), "新的 CA 已生成，跳过清单已清空，记得重新导出/装到系统"));
                })
                .show();
    }

    private void buildFilterChips() {
        filterRow.removeAllViews();
        String[][] f = {
                {"all", I18n.t(getApplicationContext(), "全部")},
                {"web", I18n.t(getApplicationContext(), "网页")},
                {"vpn", I18n.t(getApplicationContext(), "整机")},
                {"fail", I18n.t(getApplicationContext(), "失败")},
                {"http4xx", I18n.t(getApplicationContext(), "4xx/5xx")},
                {"slow", I18n.t(getApplicationContext(), "慢 ≥1s")},
                {"slow3", I18n.t(getApplicationContext(), "慢 ≥3s")},
                {"dec", I18n.t(getApplicationContext(), "已解密")},
                {"sess", I18n.t(getApplicationContext(), "本段")}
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
            v.setOnClickListener(y -> { filter = key; renderLimit = RENDER_STEP; buildFilterChips(); refreshUI(); });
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

    /** 5.6.111：开页先把上次存的记录捞回来（后台读盘，回主线程灌进内存） */
    private void restoreFromDisk() {
        if (!NetCapStore.persistOn(this)) return;
        new Thread(() -> {
            final java.util.List<NetCapture.Rec> old = NetCapStore.load(getApplicationContext());
            if (old.isEmpty()) return;
            runOnUiThread(() -> {
                NetCapture.restore(old);
                refreshUI();
                toast(I18n.t(getApplicationContext(), "已恢复上次 ") + old.size()
                        + I18n.t(getApplicationContext(), " 条记录"));
            });
        }, "netcap-load").start();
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
        String statTxt = I18n.t(getApplicationContext(), "网页 ") + st.web
                + I18n.t(getApplicationContext(), " · 整机 ") + st.vpn
                + I18n.t(getApplicationContext(), " · 失败 ") + st.fail
                + I18n.t(getApplicationContext(), " · 慢请求 ") + st.slow;
        // 5.6.109：解出正文的条数单列出来，一眼知道解密到底有没有生效
        if (st.decrypted > 0) statTxt += I18n.t(getApplicationContext(), " · 已解密 ") + st.decrypted;
        statLine.setText(statTxt);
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
        int blocked = NetCapture.blockedCount();
        if (blocked > 0) {
            sb.append('\n').append(I18n.t(getApplicationContext(), "抓取规则挡掉 ")).append(blocked)
              .append(I18n.t(getApplicationContext(), " 条"))
              .append(NetCapture.ruleBypass() ? I18n.t(getApplicationContext(), "（当前临时放行中，规则不生效）")
                                             : I18n.t(getApplicationContext(), "（工具箱里可临时放行看清全量）"));
        }
        if (hooked == 0) sb.append(I18n.t(getApplicationContext(), "（回插件页面刷新一下才会挂上）"));
        else if (st.web == 0) sb.append(I18n.t(getApplicationContext(), "（去插件页面点几下就有记录）"));
        subLine.setText(sb.toString());

        setSwitch(swWeb, NetCapture.webOn(this));
        setSwitch(swVpn, NetCapture.vpnOn(this));
        setSwitch(swBody, NetCapture.keepBody(this));
        if (swMitm != null) setSwitch(swMitm, NetCapture.mitmOn(this));

        refreshCaState();   // 放在 renderList 前：装完证书刷新页面时就能检测到跃变并清掉跳过清单
        renderList();
        updateWarn();
        refreshSeg();
        refreshPcAddr();
    }

    /** 5.6.115：证书有没有进系统信任区，用它判断跃变（null 表示还没测过） */
    private Boolean lastInstalled = null;

    /**
     * 顶部警示条，按「越根本越靠前」排三条：
     *   1) 开了解密但证书没进系统区 —— 这时所有 HTTPS 都只有域名，最该先修
     *   2) 断点有请求挂着 —— 不处理的话那条连接就被 60 秒超时放行
     *   3) 某域名连续失败 —— 点一下切「失败」筛选
     */
    private void updateWarn() {
        if (warnBar == null) return;
        boolean caMiss = NetCapture.mitmOn(this) && !CaptureCa.installed(this);
        if (caMiss) {
            warnBar.setText(I18n.t(getApplicationContext(), "⚠ 已开「HTTPS 解密」，但证书还没进系统信任区：别的 App 只能看到域名 · 点这里装到系统(root)"));
            warnBar.setOnClickListener(v -> installRootCa());
            warnBar.setVisibility(View.VISIBLE);
            return;
        }
        int pend = NetBreak.count();
        if (pend > 0) {
            warnBar.setText(I18n.t(getApplicationContext(), "⏸ 断点有 ") + pend
                    + I18n.t(getApplicationContext(), " 条请求挂着等你处理（60 秒不管会自动放行）· 点这里处理"));
            warnBar.setOnClickListener(v -> showBreak());
            warnBar.setVisibility(View.VISIBLE);
            return;
        }
        warnBar.setOnClickListener(v -> { filter = "fail"; renderLimit = RENDER_STEP; buildFilterChips(); refreshUI(); });
        List<NetCapture.Rec> all = NetCapture.snapshot();
        java.util.HashMap<String, Integer> streak = new java.util.HashMap<>();
        java.util.HashSet<String> dead = new java.util.HashSet<>();
        String pick = "";
        int pickRun = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            NetCapture.Rec r = all.get(i);
            String h = r.host == null || r.host.isEmpty() ? I18n.t(getApplicationContext(), "（未知域名）") : r.host;
            if (dead.contains(h)) continue;
            if (r.failed()) {
                int s = streak.containsKey(h) ? streak.get(h) + 1 : 1;
                streak.put(h, s);
                if (s >= 3 && pick.isEmpty()) {
                    pick = h;
                    pickRun = s;
                }
            } else {
                streak.put(h, 0);
                dead.add(h);
            }
        }
        if (pick.isEmpty() || "fail".equals(filter)) {
            warnBar.setVisibility(View.GONE);
            return;
        }
        int failN = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            NetCapture.Rec r = all.get(i);
            String h = r.host == null || r.host.isEmpty() ? I18n.t(getApplicationContext(), "（未知域名）") : r.host;
            if (h.equals(pick) && r.failed()) failN++;
        }
        warnBar.setText(I18n.t(getApplicationContext(), "⚠ 连续失败：") + pick
                + I18n.t(getApplicationContext(), " 最近 ") + pickRun
                + I18n.t(getApplicationContext(), " 条全失败（该域名共失败 ") + failN
                + I18n.t(getApplicationContext(), " 次）· 点这里只看失败"));
        warnBar.setVisibility(View.VISIBLE);
    }

    /** 5.6.113：只看最近一段时间的请求（0 = 全部） */
    private long timeWin = 0;

    private List<NetCapture.Rec> filtered() {
        List<NetCapture.Rec> all = NetCapture.snapshot();
        List<NetCapture.Rec> out = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) {   // 新的在上面
            NetCapture.Rec r = all.get(i);
            if ("web".equals(filter) && !NetCapture.SRC_WEB.equals(r.src)) continue;
            if ("vpn".equals(filter) && !NetCapture.SRC_VPN.equals(r.src)) continue;
            if ("fail".equals(filter) && !r.failed()) continue;
            if ("slow".equals(filter) && r.ms < 1000) continue;
            if ("slow3".equals(filter) && r.ms < 3000) continue;
            if ("http4xx".equals(filter) && r.status < 400) continue;
            if (!appPkg.isEmpty() && !appPkg.equals(r.pkg)) continue;
            if (!hostOnly.isEmpty() && !hostOnly.equals(r.host)) continue;
            if ("dec".equals(filter) && (r.note == null || !r.note.startsWith("HTTPS 已解密"))) continue;
            // 5.6.112：只看本段，改版前后对比时不用自己过滤
            if ("sess".equals(filter) && r.session != NetCapture.sessionId(this)) continue;
            if (timeWin > 0 && System.currentTimeMillis() - r.ts > timeWin * 1000L) continue;
            if (!query.isEmpty() && !matchQuery(r)) continue;
            out.add(r);
            if (out.size() >= 2000) break;
        }
        return out;
    }

    /**
     * 5.6.111：搜索不再只看 URL 和域名。
     * 抓包里要找一个 token、一个字段名，全在头和正文里，以前只能一条条点开看。
     */
    private boolean matchQuery(NetCapture.Rec r) {
        String q = query;
        String hay = (r.url == null ? "" : r.url) + "\n" + (r.host == null ? "" : r.host);
        if (hay.toLowerCase(Locale.ROOT).contains(q)) return true;
        for (Map.Entry<String, String> e : r.reqHeaders.entrySet()) {
            if (e.getKey() != null && e.getKey().toLowerCase(Locale.ROOT).contains(q)) return true;
            if (e.getValue() != null && e.getValue().toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        for (Map.Entry<String, String> e : r.resHeaders.entrySet()) {
            if (e.getKey() != null && e.getKey().toLowerCase(Locale.ROOT).contains(q)) return true;
            if (e.getValue() != null && e.getValue().toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        if (q.length() >= 2) {
            if (r.reqBody != null && r.reqBody.toLowerCase(Locale.ROOT).contains(q)) return true;
            if (r.resBody != null && r.resBody.toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        String st = String.valueOf(r.status);
        return q.length() >= 3 && st.contains(q);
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
        int cap = Math.min(uniq.size(), RENDER_MAX);
        int n = Math.min(cap, renderLimit);
        for (int i = 0; i < n; i++) {
            NetCapture.Rec r = uniq.get(i);
            String k = r.src + "|" + r.method + "|" + r.url + "|" + r.pkg + "|" + r.status;
            Integer c = cnt.get(k);
            listBox.addView(rowView(r, c == null ? 1 : c));
        }
        if (uniq.size() > n) {
            boolean capped = n >= cap;
            TextView more = new TextView(this);
            more.setText(capped
                    ? I18n.t(getApplicationContext(), "还有 ") + (uniq.size() - n)
                            + I18n.t(getApplicationContext(), " 行没铺开（一次最多铺 ") + RENDER_MAX
                            + I18n.t(getApplicationContext(), " 行，导 HAR 能看全）")
                    : I18n.t(getApplicationContext(), "再显示 ") + Math.min(RENDER_STEP, uniq.size() - n)
                            + I18n.t(getApplicationContext(), " 行 · 还有 ") + (uniq.size() - n) + I18n.t(getApplicationContext(), " 行"));
            more.setTextSize(11);
            more.setTypeface(Typeface.DEFAULT_BOLD);
            more.setTextColor(Tools.accentColor(this));
            more.setGravity(Gravity.CENTER);
            more.setPadding(0, dp(10), 0, dp(4));
            if (!capped) {
                more.setOnClickListener(v -> {
                    renderLimit = Math.min(RENDER_MAX, renderLimit + RENDER_STEP);
                    renderList();
                });
            }
            listBox.addView(more);
        }
    }

    /** 域名筛选胶囊：长按记录选了「只看这个域名」之后出现，点掉恢复 */
    private void refreshHostChip() {
        if (hostChip == null) return;
        if (hostOnly.isEmpty()) {
            hostChip.setVisibility(View.GONE);
            return;
        }
        hostChip.setVisibility(View.VISIBLE);
        hostChip.setText(hostOnly + "  ×");
    }

    /** 应用筛选胶囊：只在点了某个应用图标之后出现，点它取消 */
    private void refreshAppChip() {
        refreshHostChip();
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
            acts.add(() -> { appPkg = r.pkg; renderLimit = RENDER_STEP; refreshUI(); });
        }
        if (r.host != null && !r.host.isEmpty()) {
            items.add(I18n.t(getApplicationContext(), "只看这个域名：") + r.host);
            acts.add(() -> { hostOnly = r.host; renderLimit = RENDER_STEP; refreshUI(); toast(I18n.t(getApplicationContext(), "只看 ") + r.host); });
        }
        items.add(I18n.t(getApplicationContext(), "删掉这条"));
        acts.add(() -> {
            undoRec = NetCapture.removeAndGet(r.id);
            refreshUI();
            showUndo();
        });
        new android.app.AlertDialog.Builder(this)
                .setItems(items.toArray(new String[0]), (d, i) -> {
                    try { acts.get(i).run(); } catch (Throwable ignored) {}
                })
                .show();
    }

    /** 导出文件名里的筛选标记，避免几次导出分不清 */
    /** 删除后可撤销：底部条 6 秒内点一下就把那条放回去 */
    private void showUndo() {
        if (undoBar == null) return;
        undoBar.setText(I18n.t(getApplicationContext(), "已删掉这条 · 点这里撤销"));
        undoBar.setVisibility(View.VISIBLE);
        if (handler == null) handler = new android.os.Handler(getMainLooper());
        handler.postDelayed(() -> {
            if (undoBar != null) undoBar.setVisibility(View.GONE);
            undoRec = null;
        }, 6000);
    }

    /** 把导出文件丢进系统分享面板，不用自己进 Download 目录翻 */
    private void shareFile(File f, String mime) {
        try {
            android.net.Uri u = IkFileProvider.uriFor(this, f);
            if (u == null) {
                toast(I18n.t(getApplicationContext(), "分享失败：拿不到文件地址"));
                return;
            }
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, I18n.t(getApplicationContext(), "分享到")));
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "分享失败：") + P0.errorText(t));
        }
    }

    /* ---------------- 更多分析 ---------------- */

    private void openTools() {
        final List<String> items = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        items.add(I18n.t(getApplicationContext(), "瀑布时序图（最近 40 条的先后与重叠）"));
        acts.add(this::showWaterfall);
        items.add(I18n.t(getApplicationContext(), "慢请求排行 Top 10"));
        acts.add(this::showSlowRank);
        items.add(I18n.t(getApplicationContext(), "按域名聚合"));
        acts.add(this::showHostGroups);
        items.add(I18n.t(getApplicationContext(), "按应用流量"));
        acts.add(this::showAppTraffic);
        items.add(I18n.t(getApplicationContext(), "连续失败检查"));
        acts.add(this::showFailChains);
        items.add(I18n.t(getApplicationContext(), "存一份快照（改版前后对比用）"));
        acts.add(this::snapNow);
        items.add(I18n.t(getApplicationContext(), "对比最近两份快照"));
        acts.add(this::diffSessions);
        items.add(I18n.t(getApplicationContext(), "导出 CSV 汇总（域名）"));
        acts.add(this::doExportCsv);
        items.add(I18n.t(getApplicationContext(), "正文上限（" + (NetCapture.bodyMax(this) >= 65536 ? "64KB"
                : NetCapture.bodyMax(this) >= 16384 ? "16KB" : "4KB") + "）"));
        acts.add(this::chooseBodyMax);
        items.add(I18n.t(getApplicationContext(), "时间范围（" + (timeWin <= 0 ? "全部" : timeWin < 120 ? "近 1 分钟"
                : timeWin < 900 ? "近 5 分钟" : "近 1 小时") + "）"));
        acts.add(this::chooseTimeWin);
        items.add(I18n.t(getApplicationContext(), "抓取规则（" + NetCapture.rule(this).text() + "）"));
        acts.add(this::editRule);
        items.add(I18n.t(getApplicationContext(), (NetCapture.ruleBypass() ? "规则临时放行中 · 点一下恢复规则" : "规则临时放行（先看全量）"))
                + (NetCapture.blockedCount() > 0 ? " · 已挡 " + NetCapture.blockedCount() + " 条" : ""));
        acts.add(this::toggleBypass);
        items.add(I18n.t(getApplicationContext(), "断点拦截（改包 / 丢弃）"
                + (NetBreak.pending().isEmpty() ? "" : " · 待处理 " + NetBreak.pending().size() + " 条")));
        acts.add(this::showBreak);
        items.add(I18n.t(getApplicationContext(), "对比两条记录"));
        acts.add(this::compareTwo);
        items.add(I18n.t(getApplicationContext(), "导出脱敏诊断包"));
        acts.add(this::exportDiag);
        items.add(I18n.t(getApplicationContext(), "把 CA 装进系统信任区（root · 自担风险）"));
        acts.add(this::installRootCa);
        new android.app.AlertDialog.Builder(this)
                .setItems(items.toArray(new String[0]), (d, i) -> {
                    try { acts.get(i).run(); } catch (Throwable t) { toast(P0.errorText(t)); }
                })
                .show();
    }

    /* ---------------- 5.6.113 新增 ---------------- */

    private void chooseBodyMax() {
        int cur = NetCapture.bodyMax(this);
        final int[] opts = {4096, 16384, 65536};
        final String[] show = {"4KB（省内存）", "16KB（看全普通接口）", "64KB（大响应也留）"};
        int sel = cur >= 65536 ? 2 : cur >= 16384 ? 1 : 0;
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "单条正文上限"))
                .setSingleChoiceItems(show, sel, (d, i) -> {
                    NetCapture.setBodyMax(this, opts[i]);
                    d.dismiss();
                    toast(I18n.t(getApplicationContext(), "正文上限已改，新抓的请求才生效"));
                    refreshUI();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void chooseTimeWin() {
        final long[] opts = {0, 60, 300, 3600};
        final String[] show = {I18n.t(getApplicationContext(), "全部"), I18n.t(getApplicationContext(), "近 1 分钟"),
                I18n.t(getApplicationContext(), "近 5 分钟"), I18n.t(getApplicationContext(), "近 1 小时")};
        int sel = 0;
        for (int i = 0; i < opts.length; i++) if (timeWin == opts[i]) sel = i;
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "只看最近一段"))
                .setSingleChoiceItems(show, sel, (d, i) -> {
                    timeWin = opts[i];
                    renderLimit = RENDER_STEP;
                    d.dismiss();
                    refreshUI();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    /** 抓取规则：四行文本，空 = 不限 */
    private void toggleBypass() {
        boolean on = !NetCapture.ruleBypass();
        NetCapture.setRuleBypass(on);
        toast(on ? I18n.t(getApplicationContext(), "规则已临时放行：之后全部流量都抓，再点一次恢复")
                 : I18n.t(getApplicationContext(), "规则已恢复生效"));
        refreshUI();
    }

    private void editRule() {
        NetCapture.Rule r = NetCapture.rule(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));
        String[] hint = {I18n.t(getApplicationContext(), "App：包名或应用名，逗号分隔"),
                I18n.t(getApplicationContext(), "域名：片段，逗号分隔"),
                I18n.t(getApplicationContext(), "方法：GET,POST（空 = 不限）"),
                I18n.t(getApplicationContext(), "状态码：200,4xx,200-299（空 = 不限）")};
        String[] val = {r.apps, r.hosts, r.methods, r.codes};
        final android.widget.EditText[] eds = new android.widget.EditText[4];
        for (int i = 0; i < 4; i++) {
            android.widget.EditText e = new android.widget.EditText(this);
            e.setHint(hint[i]);
            e.setText(val[i]);
            e.setTextSize(13);
            e.setSingleLine(true);
            eds[i] = e;
            box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "抓取规则（只留下命中的）"))
                .setView(box)
                .setPositiveButton(I18n.t(getApplicationContext(), "保存"), (d, w) -> {
                    NetCapture.Rule nr = new NetCapture.Rule();
                    nr.apps = eds[0].getText().toString();
                    nr.hosts = eds[1].getText().toString();
                    nr.methods = eds[2].getText().toString();
                    nr.codes = eds[3].getText().toString();
                    NetCapture.setRule(this, nr);
                    NetCapture.clearBlocked();
                    toast(I18n.t(getApplicationContext(), "规则已存：") + nr.text());
                    refreshUI();
                })
                .setNeutralButton(I18n.t(getApplicationContext(), "清空（不限）"), (d, w) -> {
                    NetCapture.setRule(this, new NetCapture.Rule());
                    NetCapture.clearBlocked();
                    toast(I18n.t(getApplicationContext(), "规则已清空，全部流量都抓"));
                    refreshUI();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void showBreak() {
        final java.util.List<NetBreak.Hit> list = NetBreak.pending();
        String title = I18n.t(getApplicationContext(), "断点拦截") + (list.isEmpty() ? "" : " · 待处理 " + list.size());
        StringBuilder sb = new StringBuilder();
        if (NetBreak.enabled(this)) {
            sb.append(I18n.t(getApplicationContext(), "已开启")).append(" · ")
              .append(I18n.t(getApplicationContext(), "只对 HTTP/1.1 生效（h2 只记录不改）")).append('\n')
              .append(I18n.t(getApplicationContext(), "也可以在电脑看板上改：PC 看板开着时，页面上会自己冒出「断点处理」区，改完立刻发出去"))
              .append('\n');
            String m = NetBreak.match(this);
            sb.append(I18n.t(getApplicationContext(), "匹配：")).append(m.isEmpty() ? I18n.t(getApplicationContext(), "全部请求") : m).append('\n');
        } else {
            sb.append(I18n.t(getApplicationContext(), "未开启：请求不会停，抓到就记")).append('\n');
        }
        sb.append('\n');
        for (int i = 0; i < Math.min(list.size(), 8); i++) {
            NetBreak.Hit h = list.get(i);
            sb.append(i + 1).append(". ").append(h.method).append(' ').append(trim(h.url, 60)).append('\n');
        }
        final String txt = sb.toString().trim();
        new android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(txt)
                .setPositiveButton(NetBreak.enabled(this) ? I18n.t(getApplicationContext(), "关掉") : I18n.t(getApplicationContext(), "开起来"),
                        (d, w) -> {
                            boolean on = !NetBreak.enabled(this);
                            NetBreak.setEnabled(this, on);
                            toast(on ? I18n.t(getApplicationContext(), "断点已开：匹配的请求会停在这里等你处理")
                                     : I18n.t(getApplicationContext(), "断点已关，待处理的全部放行"));
                            refreshUI();
                        })
                .setNeutralButton(I18n.t(getApplicationContext(), "匹配关键字"), (d, w) -> editBreakMatch())
                .setNegativeButton(list.isEmpty() ? I18n.t(getApplicationContext(), "知道了") : I18n.t(getApplicationContext(), "处理待处理"),
                        (d, w) -> { if (!list.isEmpty()) handleBreak(list); })
                .show();
    }

    private void editBreakMatch() {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setText(NetBreak.match(this));
        e.setHint(I18n.t(getApplicationContext(), "URL 含这些词才停，逗号分隔；空 = 全部停"));
        e.setTextSize(13);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "断点匹配"))
                .setView(box)
                .setPositiveButton(I18n.t(getApplicationContext(), "保存"), (d, w) -> {
                    NetBreak.setMatch(this, e.getText().toString());
                    toast(I18n.t(getApplicationContext(), "已保存"));
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void handleBreak(java.util.List<NetBreak.Hit> list) {
        String[] show = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            NetBreak.Hit h = list.get(i);
            show[i] = h.method + " " + trim(h.url, 46) + (h.body != null && h.body.length > 0 ? " · " + h.body.length + "B" : "");
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "待处理请求"))
                .setItems(show, (d, i) -> editBreakHit(list.get(i)))
                .setNeutralButton(I18n.t(getApplicationContext(), "全部放行"), (d, w) -> {
                    NetBreak.releaseAll();
                    toast(I18n.t(getApplicationContext(), "全部放行"));
                    refreshUI();
                })
                .show();
    }

    private void editBreakHit(final NetBreak.Hit h) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));
        final android.widget.EditText eu = new android.widget.EditText(this);
        eu.setText(h.url);
        eu.setTextSize(12);
        eu.setSingleLine(true);
        final android.widget.EditText eh = new android.widget.EditText(this);
        eh.setText(NetBreak.headersText(h.headers));
        eh.setTextSize(12);
        eh.setMaxLines(4);
        final android.widget.EditText eb = new android.widget.EditText(this);
        eb.setText(h.body == null ? "" : new String(h.body, java.nio.charset.StandardCharsets.UTF_8));
        eb.setTextSize(12);
        eb.setMaxLines(4);
        box.addView(labelBox(I18n.t(getApplicationContext(), "URL")));
        box.addView(eu);
        box.addView(labelBox(I18n.t(getApplicationContext(), "请求头（一行一个）")));
        box.addView(eh);
        box.addView(labelBox(I18n.t(getApplicationContext(), "请求体")));
        box.addView(eb);
        new android.app.AlertDialog.Builder(this)
                .setTitle(h.method + " " + trim(h.url, 40))
                .setView(box)
                .setPositiveButton(I18n.t(getApplicationContext(), "改完放行"), (d, w) -> {
                    NetBreak.answer(h, 2, eu.getText().toString(), eh.getText().toString(), eb.getText().toString());
                    toast(I18n.t(getApplicationContext(), "已按改后的内容发出去"));
                    refreshUI();
                })
                .setNeutralButton(I18n.t(getApplicationContext(), "原样放行"), (d, w) -> {
                    NetBreak.answer(h, 1, null, null, null);
                    refreshUI();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "丢弃"), (d, w) -> {
                    NetBreak.answer(h, 3, null, null, null);
                    toast(I18n.t(getApplicationContext(), "这条已丢弃，上游收不到"));
                    refreshUI();
                })
                .show();
    }

    private TextView labelBox(String s) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(11);
        v.setTextColor(Tools.subTextColor(this));
        v.setPadding(0, dp(8), 0, dp(2));
        return v;
    }

    /** 选两条记录做对比：URL / 状态 / 耗时 / 头 / 正文，逐行标差异 */
    private void compareTwo() {
        final List<NetCapture.Rec> list = filtered();
        if (list.size() < 2) {
            toast(I18n.t(getApplicationContext(), "至少要有两条记录才能对比"));
            return;
        }
        final List<NetCapture.Rec> top = list.subList(0, Math.min(30, list.size()));
        String[] show = new String[top.size()];
        for (int i = 0; i < top.size(); i++) {
            NetCapture.Rec r = top.get(i);
            show[i] = "#" + r.id + " " + (r.method.isEmpty() ? "GET" : r.method) + " " + trim(r.url, 44) + " · " + r.status;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "选第一条"))
                .setItems(show, (d, i) -> {
                    final NetCapture.Rec a = top.get(i);
                    new android.app.AlertDialog.Builder(this)
                            .setTitle(I18n.t(getApplicationContext(), "选第二条（和 #") + a.id + I18n.t(getApplicationContext(), " 比）"))
                            .setItems(show, (d2, j) -> showDiff(a, top.get(j)))
                            .show();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void showDiff(NetCapture.Rec a, NetCapture.Rec b) {
        StringBuilder sb = new StringBuilder();
        sb.append("#").append(a.id).append("  vs  #").append(b.id).append('\n');
        diff1(sb, I18n.t(getApplicationContext(), "URL"), a.url, b.url);
        diff1(sb, I18n.t(getApplicationContext(), "状态"), String.valueOf(a.status), String.valueOf(b.status));
        diff1(sb, I18n.t(getApplicationContext(), "耗时"), a.ms + "ms", b.ms + "ms");
        diff1(sb, I18n.t(getApplicationContext(), "上行"), a.reqSize + "B", b.reqSize + "B");
        diff1(sb, I18n.t(getApplicationContext(), "下行"), a.resSize + "B", b.resSize + "B");
        sb.append('\n').append(I18n.t(getApplicationContext(), "请求头差异：")).append('\n');
        diffMap(sb, a.reqHeaders, b.reqHeaders);
        sb.append('\n').append(I18n.t(getApplicationContext(), "响应头差异：")).append('\n');
        diffMap(sb, a.resHeaders, b.resHeaders);
        sb.append('\n').append(I18n.t(getApplicationContext(), "请求体差异：")).append('\n');
        diff1(sb, "body", a.reqBody, b.reqBody);
        sb.append('\n').append(I18n.t(getApplicationContext(), "响应体差异：")).append('\n');
        diff1(sb, "body", a.resBody, b.resBody);
        final String txt = sb.toString().trim();
        UiKit.sheet(this, I18n.t(getApplicationContext(), "两条对比"), txt,
                I18n.t(getApplicationContext(), "复制"), () -> { copy(txt); toast(I18n.t(getApplicationContext(), "已复制")); },
                I18n.t(getApplicationContext(), "知道了"), null).show();
    }

    private void diff1(StringBuilder sb, String name, String a, String b) {
        String x = a == null ? "" : a;
        String y = b == null ? "" : b;
        if (x.equals(y)) {
            sb.append("= ").append(name).append("：").append(trim(x, 90)).append('\n');
        } else {
            sb.append("- ").append(name).append("：").append(trim(x, 90)).append('\n');
            sb.append("+ ").append(name).append("：").append(trim(y, 90)).append('\n');
        }
    }

    private void diffMap(StringBuilder sb, Map<String, String> a, Map<String, String> b) {
        java.util.TreeSet<String> keys = new java.util.TreeSet<>();
        keys.addAll(a.keySet());
        keys.addAll(b.keySet());
        int n = 0;
        for (String k : keys) {
            String x = a.get(k), y = b.get(k);
            if (x == null) {
                sb.append("+ ").append(k).append(": ").append(trim(y, 60)).append('\n');
                n++;
            } else if (y == null) {
                sb.append("- ").append(k).append(": ").append(trim(x, 60)).append('\n');
                n++;
            } else if (!x.equals(y)) {
                sb.append("~ ").append(k).append(": ").append(trim(x, 40)).append(" → ").append(trim(y, 40)).append('\n');
                n++;
            }
            if (n > 40) { sb.append("…… 差异太多，只列前 40 项\n"); break; }
        }
        if (n == 0) sb.append("（完全一致）\n");
    }

    /** 脱敏：认证类头打码，正文里的 token/password 也打码，再拼成一份可发给别人看的诊断文本 */
    private void exportDiag() {
        StringBuilder sb = new StringBuilder();
        sb.append("IK 工具箱 · 抓包诊断包\n");
        String ver = "?", vc = "?";
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            ver = pi.versionName == null ? "?" : pi.versionName;
            vc = String.valueOf(pi.versionCode);
        } catch (Throwable ignored) {}
        sb.append("版本：").append(ver).append(" / ").append(vc).append('\n');
        sb.append("机型：").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
          .append(" · Android ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        sb.append("抓包：网页 ").append(NetCapture.webOn(this) ? "开" : "关").append(" · 整机 ")
          .append(NetCapture.vpnOn(this) ? "开" : "关").append(" · 解密 ").append(NetCapture.mitmOn(this) ? "开" : "关")
          .append(" · 正文上限 ").append(NetCapture.bodyMax(this)).append('\n');
        sb.append("规则：").append(NetCapture.rule(this).text()).append('\n');
        sb.append("断点：").append(NetBreak.enabled(this) ? "开" : "关").append(" · 匹配 ").append(NetBreak.match(this)).append('\n');
        sb.append("CA 装进系统信任区：").append(CaptureCa.installed(this) ? "是" : "否").append('\n');
        sb.append("代理端口：").append(NetCaptureVpnService.PORT).append(" · 看板端口：").append(NetCapServer.PORT).append('\n');
        List<NetCapture.Rec> list = filtered();
        sb.append("\n—— 最近 ").append(Math.min(50, list.size())).append(" 条（已脱敏）——\n");
        for (int i = 0; i < Math.min(50, list.size()); i++) {
            NetCapture.Rec r = list.get(i);
            sb.append('\n').append('#').append(r.id).append(' ')
              .append(r.method.isEmpty() ? "GET" : r.method).append(' ').append(r.url)
              .append(" · ").append(r.status).append(" · ").append(r.ms).append("ms");
            if (r.note != null && !r.note.isEmpty()) sb.append(" · ").append(r.note);
            sb.append('\n');
            for (Map.Entry<String, String> e : r.reqHeaders.entrySet()) {
                sb.append("  > ").append(e.getKey()).append(": ").append(maskHeader(e.getKey(), e.getValue())).append('\n');
            }
            for (Map.Entry<String, String> e : r.resHeaders.entrySet()) {
                sb.append("  < ").append(e.getKey()).append(": ").append(maskHeader(e.getKey(), e.getValue())).append('\n');
            }
            if (r.reqBody != null && !r.reqBody.isEmpty()) sb.append("  > ").append(maskBody(r.reqBody)).append('\n');
            if (r.resBody != null && !r.resBody.isEmpty()) sb.append("  < ").append(maskBody(r.resBody)).append('\n');
        }
        final String txt = sb.toString();
        new Thread(() -> {
            try {
                File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS), "IK工具箱/抓包");
                if (!dir.exists()) dir.mkdirs();
                String name = "诊断-" + new java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".txt";
                File f = new File(dir, name);
                java.io.FileOutputStream o = new java.io.FileOutputStream(f);
                o.write(txt.getBytes("UTF-8"));
                o.getFD().sync();
                o.close();
                runOnUiThread(() -> toast(I18n.t(getApplicationContext(), "诊断包已存：") + f.getAbsolutePath()));
            } catch (Throwable t) {
                runOnUiThread(() -> toast(P0.errorText(t)));
            }
        }).start();
    }

    private static final String[] SECRET_KEYS = {
            "authorization", "cookie", "set-cookie", "token", "x-auth", "x-token", "secret",
            "password", "passwd", "session", "sid", "sign", "signature", "api-key", "apikey", "x-api-key"
    };

    private String maskHeader(String k, String v) {
        if (v == null) return "";
        String key = k == null ? "" : k.toLowerCase(Locale.ROOT);
        for (String s : SECRET_KEYS) {
            if (key.contains(s)) {
                return mask(v);
            }
        }
        return v;
    }

    private String maskBody(String body) {
        if (body == null) return "";
        String out = body;
        for (String k : new String[]{"password", "passwd", "pwd", "token", "secret", "access_token", "refresh_token", "sid"}) {
            out = out.replaceAll("(?i)(\"" + k + "\"\\s*[:=]\\s*\")([^\"]{3,})\"", "$1" + "***" + "\"");
            out = out.replaceAll("(?i)([?&]" + k + "=)([^&\\s]{3,})", "$1***");
        }
        return out;
    }

    private String mask(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.length() <= 8) return "***";
        return s.substring(0, 4) + "***" + s.substring(s.length() - 2);
    }

    private void installRootCa() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "把 CA 装进系统信任区"))
                .setMessage(I18n.t(getApplicationContext(), "需要 root。会先试直接写 /system/etc/security/cacerts，"
                        + "失败再生成一个 Magisk 模块到 Download/IK工具箱/抓包，你在 Magisk 里刷入后重启。\n\n"
                        + "装进系统信任区后，绝大多数 App 的 HTTPS 正文就都能看了；也能随时删文件或卸模块撤销。"))
                .setPositiveButton(I18n.t(getApplicationContext(), "开始"), (d, w) -> {
                    toast(I18n.t(getApplicationContext(), "正在装，稍等（要 root 授权）"));
                    new Thread(() -> {
                        final RootCa.Result r = RootCa.install(this);
                        runOnUiThread(() -> UiKit.sheet(this,
                                I18n.t(getApplicationContext(), "装机结果") + (r.ok ? " · 有产出" : " · 没成"),
                                r.msg,
                                I18n.t(getApplicationContext(), "复制"), () -> { copy(r.msg); toast(I18n.t(getApplicationContext(), "已复制")); },
                                I18n.t(getApplicationContext(), "知道了"), () -> refreshUI()).show());
                    }).start();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "算了"), null)
                .show();
    }

    private static String trim(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private void showSlowRank() {
        List<NetCapture.Rec> list = filtered();
        if (list.isEmpty()) {
            toast(I18n.t(getApplicationContext(), "当前筛选下没有记录"));
            return;
        }
        java.util.TreeMap<String, long[]> m = new java.util.TreeMap<>();
        for (NetCapture.Rec r : list) {
            String k = (r.method == null || r.method.isEmpty() ? "GET" : r.method) + " " + r.url;
            long[] v = m.get(k);
            if (v == null) {
                v = new long[]{0, 0, 0};
                m.put(k, v);
            }
            v[0]++;
            v[1] = Math.max(v[1], r.ms);
            v[2] += r.ms;
        }
        List<Map.Entry<String, long[]>> es = new ArrayList<>(m.entrySet());
        es.sort((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]));
        StringBuilder sb = new StringBuilder();
        sb.append("按最大耗时排 · 当前筛选 ").append(list.size())
          .append(" 条 · 去重 URL ").append(es.size()).append(" 个\n\n");
        int i = 0;
        for (Map.Entry<String, long[]> e : es) {
            if (i >= 10) break;
            i++;
            long[] v = e.getValue();
            sb.append(i).append(". ").append(v[1]).append("ms · ").append(v[0])
              .append(" 次 · 平均 ").append(v[2] / v[0]).append("ms\n   ").append(e.getKey()).append('\n');
        }
        final String txt = sb.toString().trim();
        UiKit.sheet(this, I18n.t(getApplicationContext(), "慢请求排行"), txt,
                I18n.t(getApplicationContext(), "复制"), () -> { copy(txt); toast(I18n.t(getApplicationContext(), "已复制")); },
                I18n.t(getApplicationContext(), "知道了"), null).show();
    }

    private void showHostGroups() {
        List<NetCapture.Rec> list = filtered();
        if (list.isEmpty()) {
            toast(I18n.t(getApplicationContext(), "当前筛选下没有记录"));
            return;
        }
        java.util.TreeMap<String, long[]> m = new java.util.TreeMap<>();   // 次数 失败 累计耗时 最大 上行 下行
        for (NetCapture.Rec r : list) {
            String h = r.host == null || r.host.isEmpty() ? "（未知域名）" : r.host;
            long[] v = m.get(h);
            if (v == null) {
                v = new long[]{0, 0, 0, 0, 0, 0};
                m.put(h, v);
            }
            v[0]++;
            if (r.failed()) v[1]++;
            v[2] += Math.max(0, r.ms);
            v[4] += Math.max(0, r.reqSize);
            v[5] += Math.max(0, r.resSize);
            v[3] = Math.max(v[3], r.ms);
        }
        List<Map.Entry<String, long[]>> es = new ArrayList<>(m.entrySet());
        es.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        StringBuilder sb = new StringBuilder();
        sb.append("按请求次数排 · 当前筛选 ").append(list.size()).append(" 条 · ").append(es.size()).append(" 个域名\n\n");
        for (Map.Entry<String, long[]> e : es) {
            long[] v = e.getValue();
            sb.append(e.getKey()).append('\n')
              .append("   ").append(v[0]).append(" 次 · 失败 ").append(v[1])
              .append(" · 平均 ").append(v[2] / Math.max(1, v[0])).append("ms · 最大 ").append(v[3]).append("ms")
              .append(" · ↑").append(sizeText(v[4])).append(" ↓").append(sizeText(v[5])).append('\n');
        }
        final String txt = sb.toString().trim();
        UiKit.sheet(this, I18n.t(getApplicationContext(), "按域名聚合"), txt,
                I18n.t(getApplicationContext(), "复制"), () -> { copy(txt); toast(I18n.t(getApplicationContext(), "已复制")); },
                I18n.t(getApplicationContext(), "知道了"), null).show();
    }

    private void showAppTraffic() {
        List<NetCapture.Rec> list = filtered();
        if (list.isEmpty()) {
            toast(I18n.t(getApplicationContext(), "当前筛选下没有记录"));
            return;
        }
        java.util.TreeMap<String, long[]> m = new java.util.TreeMap<>();   // 次数 上行 下行 失败
        java.util.TreeMap<String, java.util.HashSet<String>> hosts = new java.util.TreeMap<>();
        int unknown = 0;
        for (NetCapture.Rec r : list) {
            String name = r.appLabel == null || r.appLabel.isEmpty() ? "" : r.appLabel;
            if (name.isEmpty()) {
                unknown++;
                name = "未知应用（系统未给出归属）";
            }
            long[] v = m.get(name);
            if (v == null) {
                v = new long[]{0, 0, 0, 0};
                m.put(name, v);
                hosts.put(name, new java.util.HashSet<>());
            }
            v[0]++;
            v[1] += Math.max(0, r.reqSize);
            v[2] += Math.max(0, r.resSize);
            if (r.failed()) v[3]++;
            if (r.host != null) hosts.get(name).add(r.host);
        }
        List<Map.Entry<String, long[]>> es = new ArrayList<>(m.entrySet());
        es.sort((a, b) -> Long.compare((b.getValue()[1] + b.getValue()[2]), (a.getValue()[1] + a.getValue()[2])));
        StringBuilder sb = new StringBuilder();
        sb.append("按上下行字节排 · 当前筛选 ").append(list.size()).append(" 条\n\n");
        for (Map.Entry<String, long[]> e : es) {
            long[] v = e.getValue();
            sb.append(e.getKey()).append('\n')
              .append("   ↑").append(sizeText(v[1])).append(" ↓").append(sizeText(v[2]))
              .append(" · ").append(v[0]).append(" 次 · 失败 ").append(v[3])
              .append(" · ").append(hosts.get(e.getKey()).size()).append(" 个域名\n");
        }
        if (unknown > 0) {
            sb.append("\n其中 ").append(unknown).append(" 条查不到归属（Android 10 以下或连接未走代理）。");
        }
        final String txt = sb.toString().trim();
        UiKit.sheet(this, I18n.t(getApplicationContext(), "按应用流量"), txt,
                I18n.t(getApplicationContext(), "复制"), () -> { copy(txt); toast(I18n.t(getApplicationContext(), "已复制")); },
                I18n.t(getApplicationContext(), "知道了"), null).show();
    }

    private void showFailChains() {
        List<NetCapture.Rec> all = NetCapture.snapshot();
        if (all.isEmpty()) {
            toast(I18n.t(getApplicationContext(), "还没抓到记录"));
            return;
        }
        java.util.TreeMap<String, int[]> m = new java.util.TreeMap<>();   // 失败 总 连续
        java.util.HashMap<String, Integer> streak = new java.util.HashMap<>();
        java.util.HashSet<String> dead = new java.util.HashSet<>();
        for (int i = all.size() - 1; i >= 0; i--) {
            NetCapture.Rec r = all.get(i);
            String h = r.host == null || r.host.isEmpty() ? "（未知域名）" : r.host;
            int[] v = m.get(h);
            if (v == null) {
                v = new int[]{0, 0, 0};
                m.put(h, v);
            }
            v[1]++;
            if (r.failed()) v[0]++;
            if (!dead.contains(h)) {
                if (r.failed()) {
                    int s = streak.containsKey(h) ? streak.get(h) + 1 : 1;
                    streak.put(h, s);
                    if (s > v[2]) v[2] = s;
                } else {
                    streak.put(h, 0);
                    dead.add(h);
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        int bad = 0;
        for (Map.Entry<String, int[]> e : m.entrySet()) {
            int[] v = e.getValue();
            if (v[0] == 0) continue;
            bad++;
            sb.append(e.getKey()).append('\n')
              .append("   失败 ").append(v[0]).append(" / 共 ").append(v[1])
              .append(" 次 · 最近最多连续失败 ").append(v[2]).append(" 次\n");
        }
        if (bad == 0) {
            toast(I18n.t(getApplicationContext(), "没有失败记录"));
            return;
        }
        final String txt = ("有失败的域名 " + bad + " 个（按时间从新到旧统计连续次数）\n\n" + sb.toString().trim());
        UiKit.sheet(this, I18n.t(getApplicationContext(), "连续失败检查"), txt,
                I18n.t(getApplicationContext(), "复制"), () -> { copy(txt); toast(I18n.t(getApplicationContext(), "已复制")); },
                I18n.t(getApplicationContext(), "知道了"), null).show();
    }

    private void snapNow() {
        NetCapture.Ses s = NetCapture.snapSession("");
        toast(I18n.t(getApplicationContext(), "已存快照：") + s.name + I18n.t(getApplicationContext(), " · ") + s.total
                + I18n.t(getApplicationContext(), " 条（最多留 4 份）"));
    }

    private void diffSessions() {
        List<NetCapture.Ses> ss = NetCapture.sessions();
        if (ss.size() < 2) {
            toast(I18n.t(getApplicationContext(), "至少存两份快照才能对比（先存一份，改完插件再存一份）"));
            return;
        }
        NetCapture.Ses old = ss.get(ss.size() - 2);
        NetCapture.Ses now = ss.get(ss.size() - 1);
        final String txt = NetCapture.diffSessions(old, now);
        UiKit.sheet(this, I18n.t(getApplicationContext(), "快照对比"), txt,
                I18n.t(getApplicationContext(), "复制"), () -> { copy(txt); toast(I18n.t(getApplicationContext(), "已复制")); },
                I18n.t(getApplicationContext(), "知道了"), null).show();
    }

    private void doExportCsv() {
        try {
            List<NetCapture.Rec> picked = filtered();
            if (picked.isEmpty()) {
                toast(I18n.t(getApplicationContext(), "当前筛选下没有记录可导"));
                return;
            }
            final File f = NetCapture.exportCsv(this, picked, exportTag());
            final java.util.HashSet<String> hosts = new java.util.HashSet<>();
            for (NetCapture.Rec r : picked) if (r.host != null) hosts.add(r.host);
            UiKit.sheet(this, I18n.t(getApplicationContext(), "已导出 CSV 汇总"),
                    I18n.t(getApplicationContext(), "当前筛选 ") + picked.size()
                            + I18n.t(getApplicationContext(), " 条，汇总成 ") + hosts.size()
                            + I18n.t(getApplicationContext(), " 个域名的一行。\n\n") + f.getAbsolutePath()
                            + "\n\n" + I18n.t(getApplicationContext(), "带 BOM，Excel / WPS 双击打开不乱码。"),
                    I18n.t(getApplicationContext(), "分享文件"), () -> shareFile(f, "text/csv"),
                    I18n.t(getApplicationContext(), "知道了"), null).show();
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "导出失败：") + P0.errorText(t));
        }
    }

    private String exportTag() {
        StringBuilder sb = new StringBuilder();
        if (!"all".equals(filter)) {
            if ("web".equals(filter)) sb.append("web");
            else if ("vpn".equals(filter)) sb.append("vpn");
            else if ("fail".equals(filter)) sb.append("fail");
            else if ("slow".equals(filter)) sb.append("slow");
            else if ("slow3".equals(filter)) sb.append("slow3");
            else if ("http4xx".equals(filter)) sb.append("http4xx");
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
                    renderLimit = RENDER_STEP;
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
        String hist = historyText(r);
        if (!hist.isEmpty()) add(body, I18n.t(getApplicationContext(), "这个 URL 前几次"), hist);
        if (!r.reqHeaders.isEmpty()) add(body, I18n.t(getApplicationContext(), "请求头"), mapText(r.reqHeaders));
        if (r.reqBody != null && !r.reqBody.isEmpty())
            add(body, I18n.t(getApplicationContext(), "请求体"), prettyBody(r.reqBody, r.reqHeaders));
        if (!r.resHeaders.isEmpty()) add(body, I18n.t(getApplicationContext(), "响应头"), mapText(r.resHeaders));
        if (r.resBody != null && !r.resBody.isEmpty())
            add(body, I18n.t(getApplicationContext(), "响应体"), prettyBody(r.resBody, r.resHeaders));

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

        // 5.6.110：抓包最常干的事就是把返回的正文掏出去，单独给一颗，不用从「全文」里再抠
        TextView cpBody = UiKit.button(this, I18n.t(getApplicationContext(), "复制响应体"), false, () -> {
            if (r.resBody == null || r.resBody.isEmpty()) {
                toast(I18n.t(getApplicationContext(), "这条没有响应正文（可能没解开，或对方没回 body）"));
                return;
            }
            copy(r.resBody);
            toast(I18n.t(getApplicationContext(), "响应体已复制（") + r.resBody.length() + I18n.t(getApplicationContext(), " 字符）"));
        });
        LinearLayout.LayoutParams bp3 = new LinearLayout.LayoutParams(-1, dp(46));
        bp3.topMargin = dp(8);
        box.addView(cpBody, bp3);

        // 5.6.112：看完就想改一个参数再打一次，这颗按钮就是为了省这一步
        TextView replay = UiKit.button(this, I18n.t(getApplicationContext(), "重发（可改 URL / 请求体）"), false, () -> {
            d.dismiss();
            showReplay(r);
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(46));
        rlp.topMargin = dp(8);
        box.addView(replay, rlp);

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

    /**
     * 5.6.110：正文按内容铺开。
     * 以前不管什么内容都硬塞进 TextView——JSON 挤成一坨没法看，二进制塞一屏乱码还卡。
     */
    /** 详情页正文最多铺多少字符：64KB 档整段 JSON 展开会把 TextView 拖死，其余靠「复制正文」拿 */
    private static final int PREVIEW_MAX = 8000;

    private String previewCut(String s, int total) {
        if (s == null) return "";
        if (s.length() <= PREVIEW_MAX) return s;
        return s.substring(0, PREVIEW_MAX) + "\n\n"
                + I18n.t(getApplicationContext(), "（预览到 8000 字符，原文 ") + total
                + I18n.t(getApplicationContext(), " 字符；用下面「复制正文」拿全部）");
    }

    private String prettyBody(String body, Map<String, String> headers) {
        if (body == null || body.isEmpty()) return "";
        String raw = body;
        String tail = "";
        int ci = raw.lastIndexOf("…(共 ");
        if (ci > 0) {
            tail = raw.substring(ci);
            raw = raw.substring(0, ci);
        }
        String t = raw.trim();
        // 二进制判定：控制字符密度高就别当文本铺
        int scan = Math.min(t.length(), 400);
        int ctrl = 0;
        for (int i = 0; i < scan; i++) {
            char c = t.charAt(i);
            if (c != '\n' && c != '\r' && c != '\t' && c < 0x20) ctrl++;
        }
        if (scan > 0 && ctrl * 20 > scan) {
            return I18n.t(getApplicationContext(), "（二进制内容 · ") + body.length()
                    + I18n.t(getApplicationContext(), " 字符，不是文本，这里不铺开）");
        }
        if (t.startsWith("{") || t.startsWith("[")) {
            try {
                String pretty = t.startsWith("{")
                        ? new org.json.JSONObject(t).toString(2)
                        : new org.json.JSONArray(t).toString(2);
                String out = tail.isEmpty() ? pretty
                        : pretty + "\n\n" + I18n.t(getApplicationContext(), "（上面是截断后的片段 · ")
                                + tail.replace("…(共 ", "").replace(")", "") + "）";
                return previewCut(out, body.length());
            } catch (Throwable ignored) { }
        }
        String ct = headerOf(headers, "content-type");
        if (!ct.isEmpty() && (ct.contains("image/") || ct.contains("audio/") || ct.contains("video/")
                || ct.contains("octet-stream") || ct.contains("zip") || ct.contains("font"))) {
            return I18n.t(getApplicationContext(), "（") + ct + I18n.t(getApplicationContext(), " 类型的二进制内容 · ")
                    + body.length() + I18n.t(getApplicationContext(), " 字符，这里不铺开）");
        }
        return body;
    }

    private String headerOf(Map<String, String> headers, String name) {
        if (headers == null) return "";
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue() == null ? "" : e.getValue().toLowerCase(Locale.ROOT);
            }
        }
        return "";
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

    /** 同一个方法 + URL 最近几次的耗时与状态，接口抖不抖一眼看到 */
    private String historyText(NetCapture.Rec r) {
        if (r.url == null || r.url.isEmpty()) return "";
        List<NetCapture.Rec> all = NetCapture.snapshot();
        List<NetCapture.Rec> past = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0 && past.size() < 4; i--) {
            NetCapture.Rec x = all.get(i);
            if (x.id == r.id) continue;
            if (!r.url.equals(x.url)) continue;
            if (!String.valueOf(r.method).equals(String.valueOf(x.method))) continue;
            past.add(x);
        }
        if (past.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        long d = r.ms - past.get(0).ms;
        sb.append("本次 ").append(r.ms).append("ms");
        if (Math.abs(d) >= 50) {
            sb.append(d > 0 ? "（比上一次慢 " + d + "ms）" : "（比上一次快 " + (-d) + "ms）");
        }
        sb.append(" · 缓冲里最近 ").append(past.size() + 1).append(" 条\n");
        for (NetCapture.Rec x : past) {
            long ago = Math.max(0, r.ts - x.ts);
            sb.append("· ").append(agoText(ago)).append("前 ")
              .append(x.status == 0 ? "连接" : String.valueOf(x.status))
              .append(" · ").append(x.ms).append("ms\n");
        }
        return sb.toString().trim();
    }

    private String agoText(long ms) {
        long s = ms / 1000;
        if (s < 60) return Math.max(1, s) + " 秒";
        if (s < 3600) return (s / 60) + " 分";
        return (s / 3600) + " 小时";
    }

    private String mapText(Map<String, String> m) {        StringBuilder sb = new StringBuilder();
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
                    I18n.t(getApplicationContext(), "分享文件"), () -> shareFile(f, "application/json"),
                    I18n.t(getApplicationContext(), "知道了"), null).show();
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
                    I18n.t(getApplicationContext(), "分享文件"), () -> shareFile(f, "text/plain"),
                    I18n.t(getApplicationContext(), "知道了"), null).show();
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

            File csv = NetCapture.exportCsv(this, NetCapture.snapshot(), "");
            boolean okCsv = csv.exists() && csv.length() > 40;
            sb.append(I18n.t(getApplicationContext(), "8) CSV 汇总导出：")).append(okCsv ? "通过 " + csv.length() + " 字节" : "失败").append('\n');

            int sizeBefore = NetCapture.size();
            NetCapture.Rec victim = now.isEmpty() ? null : now.get(0);
            NetCapture.Rec got = victim == null ? null : NetCapture.removeAndGet(victim.id);
            boolean removed = got != null && NetCapture.size() == sizeBefore - 1;
            NetCapture.restore(got);
            boolean back = NetCapture.size() == sizeBefore;
            sb.append(I18n.t(getApplicationContext(), "9) 删单条 + 撤销："))
              .append(removed && back ? "通过" : "失败（删 " + removed + " / 恢复 " + back + "）").append('\n');

            NetCapture.snapSession("自检 A");
            NetCapture.fake(this, "https://self-test.ik/only-in-b", 200, 12);
            NetCapture.snapSession("自检 B");
            List<NetCapture.Ses> ss = NetCapture.sessions();
            String diff = ss.size() < 2 ? "" : NetCapture.diffSessions(ss.get(ss.size() - 2), ss.get(ss.size() - 1));
            boolean okDiff = diff.contains("新增 1") && diff.contains("only-in-b");
            NetCapture.dropSessions("自检 ");   // 别把自检快照留在用户的历史里
            sb.append(I18n.t(getApplicationContext(), "10) 快照对比（应查出 1 条新增）：")).append(okDiff ? "通过" : "失败").append('\n');

            // 清掉自检产生的样例，别污染真实记录
            sb.append(I18n.t(getApplicationContext(), "11) 清理样例：")).append("已清空全部记录（自检会清一次，重新抓即可）").append('\n');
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
