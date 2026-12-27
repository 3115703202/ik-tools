package com.roomarchive.server;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * IK 快传 5.5.193
 * 四个入口共用这一个页面：工具格 / 长按图标静态快捷方式 / 桌面固定图标 / 系统分享面板。
 * 四页骨架：发送 · 接收 · 记录 · 设置
 */
public class IKShareActivity extends Activity implements IKShare.L {

    private IKShare eng;
    private IKShareP2p p2p;

    private LinearLayout pageSend, pageRecv, pageHist, pageSet;
    private TextView[] tabs;
    private LinearLayout root;

    private LinearLayout nearBox;      // 附近设备列表
    private TextView pickTxt;          // 已选文件数
    private TextView progTxt;          // 进度文字
    private ProgressBar progBar;
    private TextView recvSwitch;       // 接收开关
    private TextView codeTxt;
    private ImageView qrImg;
    private TextView urlTxt;
    private TextView linkTxt;          // 当前链路
    private TextView p2pTxt;           // 三档状态
    private TextView histBox;

    private final List<IKShare.Peer> peers = new ArrayList<>();
    // 后台线程会往里加文件，主线程同时读，必须同步包一层
    private final List<File> picked = java.util.Collections.synchronizedList(new ArrayList<>());
    private final List<File> recvFiles = new ArrayList<>();
    private IKShare.Peer chosen;

    private boolean receiving = false;
    // v5.5.200：传输保活（前台服务 + CPU/WiFi 锁）、屏幕常亮、速度曲线
    private boolean sending = false;
    private IKShareSpeed speedV;
    private TextView pauseBtn;                                     // 5.5.201 暂停/继续
    private final java.util.HashMap<String, TextView> qLabel = new java.util.HashMap<>();
    private final java.util.HashMap<String, android.widget.ProgressBar> qProg = new java.util.HashMap<>();
    private final List<IKShare.Peer> selected = new ArrayList<>();  // 5.5.201 多选设备
    private TextView pageSendBtn;
    // 5.5.201：接收页支持按类型筛 + 按名字搜，不再只有 8 条
    private int recvFilter = 0;          // 0 全部 1 安装包 2 图片视频 3 其他
    private String recvQuery = "";
    private TextView recvCountTxt;

    // 5.5.188：接收端热点（第二档）与磁贴跳转
    private String hotSsid = "", hotPwd = "";
    private TextView hotSsidTxt, hotPwdTxt, hotBtn;
    // 5.5.189：接收实时进度 + 热点连接码 + 未完成传输
    private TextView recvProgTxt;
    private android.widget.ProgressBar recvProgBar;
    private ImageView qrJoin;
    private LinearLayout pendBox;
    // 5.5.190：发到一半能停
    private TextView stopSendBtn;
    // 5.5.191：多文件分项进度 + 后台完成提醒
    private TextView queueTxt;
    private LinearLayout queueList;
    // 5.5.192：总速率 + 剩余时间 + 分片占用
    private TextView etaTxt;
    private TextView cacheTxt;
    private long qTotal = 0, qDoneBase = 0, sampT = 0, sampB = 0;
    private double aggMB = 0;
    private boolean queueMode = false;
    private boolean foreground = true;
    // v5.5.197：分享进来的大文件以前在主线程整段拷贝，2GB 视频直接把界面卡死（ANR）。
    // 现在统一走一条后台单线程队列，一次只拷一个，拷完回主线程刷新。
    private final java.util.concurrent.ExecutorService ioq =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicInteger adding =
            new java.util.concurrent.atomic.AtomicInteger();
    // 5.5.193：界面重排（大号百分比、速率胶囊、图标标签栏、记录列表）
    private TextView pctBig, recvPctBig, ratePill;
    // v5.5.198：传输卡没在传就整块收起；热点细节默认折起来，页面不再上下都是空
    private LinearLayout transferCard, hotBody;
    private TextView scanPill, hotStateTxt;
    private LinearLayout histList;
    private int lastTab = 0;
    private static final String[] TAB_ICON = {"send", "download", "history", "settings"};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        eng = IKShare.get(this);
        p2p = new IKShareP2p(this);
        buildUi();
        handleShareIntent(getIntent());
        // 磁贴 / 桌面快捷方式可以指定落到哪一页
        try {
            if (getIntent() != null && getIntent().hasExtra("tab")) {
                showTab(getIntent().getIntExtra("tab", 0));
            }
        } catch (Throwable ignored) {}
        // v5.5.197：开着接收退出页面再进来，原来界面显示「开始接收」、码是 ------
        // 但服务其实还在监听——看着没开、别人却能推进来。现在按引擎真实状态还原。
        try {
            if (eng.isRunning() && eng.allowReceive) restoreReceivingUi();
        } catch (Throwable ignored) {}
        trimOldShareCache();
        askPerm();
        showGuideOnce();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        // 5.5.202：完成通知带着 tab 回来时要真的切过去（以前只有 onCreate 认这个 extra）
        try {
            if (i != null && i.hasExtra("tab")) {
                int t = i.getIntExtra("tab", -1);
                if (t >= 0) showTab(t);
            }
        } catch (Throwable ignored) {}
        handleShareIntent(i);
    }

    /** 第一次进来先讲清三档怎么回事，比让用户自己猜「为什么搜不到」强 */
    private void showGuideOnce() {
        try {
            if (getSharedPreferences("ikshare_pref", MODE_PRIVATE).getBoolean("guide_seen", false)) return;
            getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit().putBoolean("guide_seen", true).apply();
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("IK 快传怎么用"))
                    .setMessage(I18n.t("最省事：两台都装 IK、都连同一个 WiFi，彼此在「附近设备」里能直接看见，点一台就发。\n\n")
                            + I18n.t("对方没装 IK：让他在接收页出二维码后扫一下，浏览器里就能收，iPhone 和电脑也行。\n\n")
                            + I18n.t("没有 WiFi：一方开「热点直连」，另一方「扫码连热点」，照样能传。\n\n")
                            + I18n.t("传输中有常驻通知，切后台、锁屏都不会断。"))
                    .setPositiveButton(I18n.t("知道了"), null)
                    .show();
        } catch (Throwable ignored) {}
    }

    // ───────────────── 系统分享面板进来的文件 ─────────────────

    private void handleShareIntent(Intent it) {
        if (it == null) return;
        String act = it.getAction();
        if (Intent.ACTION_SEND.equals(act)) {
            Uri u = it.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) copyUri(u);
            String txt = it.getStringExtra(Intent.EXTRA_TEXT);
            if (txt != null && !txt.trim().isEmpty()) {
                copyToClip(txt);
                toast(I18n.t("已带入分享文字，去「发送 · 文本」直接发"));
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(act)) {
            ArrayList<Uri> us = it.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (us != null) for (Uri u : us) copyUri(u);
        } else if (it.getData() != null && "ikshare".equals(it.getData().getScheme())) {
            // ikshare://join?ssid=&pwd= 走热点直连；其他情况按接收页处理
            if (it.getData().getQueryParameter("ssid") != null) {
                joinFromUri(it.getDataString());
                return;
            }
            if (it.getData().getQueryParameter("host") != null) {
                showTab(1);
                startReceive();
                String h = it.getData().getQueryParameter("host");
                if (h != null && !h.isEmpty()) {
                    // 扫码进来的：直接填到发送目标
                    toast(I18n.t("已识别对方地址 ") + h);
                }
            }
        }
        refreshPick();
        if (!picked.isEmpty()) showTab(0);
    }

    /** 主线程入口：排进后台队列，拷完再刷新界面 */
    private void copyUri(Uri u) {
        if (u == null) return;
        adding.incrementAndGet();
        ioq.execute(() -> {
            copyUriNow(u);
            runOnUiThread(() -> {
                int left = adding.decrementAndGet();
                refreshPick();
                if (left == 0) {
                    if (picked.isEmpty()) toast(I18n.t("没加进来：文件读不出来，或者已被移走"));
                    else {
                        toast(I18n.t("已加入 ") + picked.size() + I18n.t(" 个文件"));
                        if (lastTab != 0) showTab(0);
                    }
                }
            });
        });
    }

    private void copyUriNow(Uri u) {
        try {
            File dir = new File(getCacheDir(), "ikshare_out");
            if (!dir.exists()) dir.mkdirs();
            String name = displayName(u);
            if (name == null || name.isEmpty()) name = "share_" + System.currentTimeMillis();
            File dst = new File(dir, name);
            int i = 1;
            while (dst.exists()) {
                int dot = name.lastIndexOf('.');
                String base = dot > 0 ? name.substring(0, dot) : name;
                String ext = dot > 0 ? name.substring(dot) : "";
                dst = new File(dir, base + "(" + (i++) + ")" + ext);
            }
            InputStream in = getContentResolver().openInputStream(u);
            if (in == null) return;
            FileOutputStream fo = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            fo.close(); in.close();
            synchronized (picked) { picked.add(dst); }
        } catch (Throwable t) {
            toast(I18n.t("读取分享文件失败：") + t.getMessage());
        }
    }

    private String displayName(Uri u) {
        try {
            Cursor c = getContentResolver().query(u, null, null, null, null);
            if (c != null) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (c.moveToFirst() && idx >= 0) {
                    String s = c.getString(idx);
                    c.close();
                    if (s != null) return s;
                }
                c.close();
            }
        } catch (Throwable ignored) {}
        String p = u.getLastPathSegment();
        return p == null ? null : new File(p).getName();
    }

    private void copyToClip(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ikshare", s));
        } catch (Throwable ignored) {}
    }

    // ───────────────── 权限 ─────────────────

    private void askPerm() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED)
                need.add("android.permission.NEARBY_WIFI_DEVICES");
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.POST_NOTIFICATIONS);
        } else if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1001);
    }

    // ───────────────── UI 骨架 ─────────────────

    private int dp(float v) { return Tools.dp(this, v); }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF070B14);

        // 顶栏：标题 + 一句人话副标题 + 版本胶囊
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(10), dp(16), dp(2));
        LinearLayout topRow = new LinearLayout(this);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(I18n.t("IK 快传"));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setLetterSpacing(0.01f);
        topRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView ver = new TextView(this);
        // 版本号跟着包走，别再硬编码成旧版本
        String vn = "";
        try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
        ver.setText(vn == null || vn.isEmpty() ? "IK" : vn);
        ver.setTextSize(10);
        ver.setTypeface(Typeface.DEFAULT_BOLD);
        ver.setTextColor(0xFF67E8F9);
        ver.setLetterSpacing(0.04f);
        ver.setPadding(dp(9), dp(4), dp(9), dp(4));
        GradientDrawable vg = new GradientDrawable();
        vg.setColor(0x1A22D3EE);
        vg.setCornerRadius(dp(11));
        vg.setStroke(dp(1), 0x3322D3EE);
        ver.setBackground(vg);
        topRow.addView(ver);
        top.addView(topRow);
        TextView sub = new TextView(this);
        sub.setText(I18n.t("发出去、收进来，对方不装也能收"));
        sub.setTextSize(10.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(1), 0, 0);
        top.addView(sub);
        root.addView(top);
        // 标题与内容之间一条渐隐细线，替代生硬的实线分隔
        View hair = new View(this);
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x0022D3EE, 0x5522D3EE, 0x0022D3EE});
        hair.setBackground(hg);
        LinearLayout.LayoutParams hairLp = new LinearLayout.LayoutParams(-1, dp(1));
        hairLp.setMargins(dp(16), 0, dp(16), 0);
        root.addView(hair, hairLp);

        // 内容区
        FrameLayout wrap = new FrameLayout(this);
        pageSend = new LinearLayout(this); pageSend.setOrientation(LinearLayout.VERTICAL);
        pageRecv = new LinearLayout(this); pageRecv.setOrientation(LinearLayout.VERTICAL);
        pageHist = new LinearLayout(this); pageHist.setOrientation(LinearLayout.VERTICAL);
        pageSet  = new LinearLayout(this); pageSet.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(scroll(pageSend));
        wrap.addView(scroll(pageRecv));
        wrap.addView(scroll(pageHist));
        wrap.addView(scroll(pageSet));
        root.addView(wrap, new LinearLayout.LayoutParams(-1, 0, 1f));

        buildSendPage();
        buildRecvPage();
        buildHistPage();
        buildSetPage();

        // 底部四标签：图标在上、文字在下，选中给胶囊底 + 上浮
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(dp(8), dp(5), dp(8), dp(10));
        bar.setBackground(Tools.liquidGlassCard(this, 0));
        tabs = new TextView[4];
        String[] names = {I18n.t("发送"), I18n.t("接收"), I18n.t("记录"), I18n.t("设置")};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(10.5f);
            t.setPadding(0, dp(5), 0, dp(4));
            t.setCompoundDrawablePadding(dp(3));
            t.setOnClickListener(v -> showTab(k));
            tabs[i] = t;
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.setMargins(dp(3), 0, dp(3), 0);
            bar.addView(t, tp);
        }
        root.addView(bar);

        setContentView(root);
        showTab(0);
    }

    private ScrollView scroll(View child) {
        ScrollView sv = new ScrollView(this);
        sv.addView(child, new ScrollView.LayoutParams(-1, -2));
        return sv;
    }

    private void showTab(int i) {
        View[] ps = {pageSend, pageRecv, pageHist, pageSet};
        for (int k = 0; k < 4; k++) ps[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
        // 按标签顺序给方向：往后点从右滑入，往回点从左滑入
        float dir = i >= lastTab ? 1f : -1f;
        lastTab = i;
        ps[i].setAlpha(0f);
        ps[i].setTranslationX(dp(16) * dir);
        ps[i].animate().alpha(1f).translationX(0).setDuration(200)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        for (int k = 0; k < 4; k++) {
            boolean on = k == i;
            int col = on ? 0xFF22D3EE : Tools.subTextColor(this);
            tabs[k].setTextColor(col);
            tabs[k].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabs[k].setBackground(on ? pill(0x1F22D3EE) : null);
            tabs[k].setCompoundDrawablesWithIntrinsicBounds(null, Icons.of(this, TAB_ICON[k], col, 20), null, null);
            tabs[k].animate().translationY(on ? -dp(1) : 0).setDuration(160).start();
        }
    }

    /** 卡片标题：前面一条冷光竖条当视觉锚点 */
    private LinearLayout cardTitle(String title) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View bar = new View(this);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF22D3EE, 0xFF0E7490});
        g.setCornerRadius(dp(2));
        bar.setBackground(g);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(3), dp(15));
        blp.setMargins(0, dp(1), dp(8), 0);
        row.addView(bar, blp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        row.addView(t);
        return row;
    }

    /** 状态胶囊（开关类设置项的右侧） */
    private TextView statePill(boolean on) {
        TextView t = new TextView(this);
        applyPill(t, on);
        t.setTextSize(11);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        return t;
    }

    private void applyPill(TextView t, boolean on) {
        t.setText(on ? I18n.t("已开") : I18n.t("已关"));
        t.setTextColor(on ? 0xFF34D399 : Tools.subTextColor(this));
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? 0x1F34D399 : 0x14FFFFFF);
        g.setCornerRadius(dp(10));
        t.setBackground(g);
    }

    /** 设置项一行：左边标题+说明，右边状态胶囊，整行可点 */
    private LinearLayout setRow(String title, String desc, TextView pillView, Runnable click) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(13), dp(9), dp(13), dp(9));
        row.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13);
        t.setTextColor(Tools.textColor(this));
        col.addView(t);
        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(10.5f);
        d.setTextColor(Tools.subTextColor(this));
        d.setPadding(0, dp(2), 0, 0);
        col.addView(d);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(pillView);
        row.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);
        return row;
    }

    /** 空态：虚线圆角框，比一行灰字更像"这里本来就没东西" */
    private View emptyBox(String text) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x0AFFFFFF);
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), 0x2EFFFFFF, dp(5), dp(4));
        b.setBackground(g);
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setTextColor(Tools.subTextColor(this));
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(dp(1), 1f);
        b.addView(t);
        return b;
    }

    /** 进度条上色：默认灰条太出戏，换成冷光渐变 */
    private void tintBar(ProgressBar pb, boolean warm) {
        try {
            android.content.res.ColorStateList c = android.content.res.ColorStateList.valueOf(
                    warm ? 0xFFFCA5A5 : 0xFF22D3EE);
            pb.setProgressTintList(c);
            pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x1FFFFFFF));
            if (Build.VERSION.SDK_INT >= 21) pb.setProgressTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
        } catch (Throwable ignored) {}
    }

    private GradientDrawable pill(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(14));
        return g;
    }

    private TextView head(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(0xFF22D3EE);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(4), dp(9), dp(4), dp(4));
        return t;
    }

    private TextView hint(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11.5f);
        t.setTextColor(Tools.subTextColor(this));
        t.setLineSpacing(dp(2), 1f);
        t.setPadding(dp(6), dp(4), dp(6), dp(8));
        return t;
    }

    private TextView bigBtn(String s, int bg, int fg, View.OnClickListener c) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(14.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(fg);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF22D3EE, 0xFF0E7490});
        g.setCornerRadius(dp(14));
        t.setBackground(bg == 0 ? g : pill(bg));
        t.setPadding(dp(14), dp(11), dp(14), dp(11));
        t.setOnClickListener(c);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(13), dp(10), dp(13), dp(10));
        c.setBackground(Tools.liquidGlassCard(this, 18));
        return c;
    }

    private LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(-1, -2); }

    /** 小胶囊按钮：一行里放两三个也不挤，比大按钮省一半高度 */
    private TextView chip(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(11.5f);
        t.setTextColor(0xFF67E8F9);
        t.setPadding(dp(11), dp(7), dp(11), dp(7));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x1422D3EE);
        g.setCornerRadius(dp(13));
        g.setStroke(dp(1), 0x3322D3EE);
        t.setBackground(g);
        return t;
    }

    // ───────────────── 发送页 ─────────────────

    private void buildSendPage() {
        pageSend.setPadding(dp(12), 0, dp(12), dp(16));

        // 一条顶卡：本机地址 + 当前链路，右边一颗「扫描」。不再用两块卡各占半屏
        LinearLayout hero = card();
        LinearLayout hrow = new LinearLayout(this);
        hrow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hcol = new LinearLayout(this);
        hcol.setOrientation(LinearLayout.VERTICAL);
        linkTxt = new TextView(this);
        linkTxt.setTextSize(12.5f);
        linkTxt.setTextColor(Tools.textColor(this));
        linkTxt.setSingleLine(true);
        linkTxt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        linkTxt.setText(IKShare.localIp() + ":" + IKShare.PORT);
        hcol.addView(linkTxt);
        p2pTxt = new TextView(this);
        p2pTxt.setTextSize(10.5f);
        p2pTxt.setTextColor(0xFF67E8F9);
        p2pTxt.setSingleLine(true);
        p2pTxt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        p2pTxt.setText(I18n.t("链路：") + eng.linkState());
        p2pTxt.setPadding(0, dp(2), 0, 0);
        hcol.addView(p2pTxt);
        hrow.addView(hcol, new LinearLayout.LayoutParams(0, -2, 1f));
        scanPill = chip(I18n.t("扫描"));
        scanPill.setOnClickListener(v -> doScan());
        hrow.addView(scanPill);
        hero.addView(hrow);
        pageSend.addView(hero, lp());

        // 六个入口：3×2，格子压薄，一屏就能同时看到「选东西」和「附近设备」
        pageSend.addView(head(I18n.t("选要发的东西")));
        pageSend.addView(row(tile(I18n.t("文件"), "files", () -> pickFiles("*/*", 0)),
                tile(I18n.t("相册"), "image", () -> pickFiles("image/* video/*", 1)),
                tile(I18n.t("应用"), "apps", () -> pickFiles("application/vnd.android.package-archive", 2))));
        pageSend.addView(row(tile(I18n.t("文件夹"), "folder", this::pickFolder),
                tile(I18n.t("文本"), "text", this::sendTextDialog),
                tile(I18n.t("清空"), "trash", () -> { synchronized (picked) { picked.clear(); } refreshPick(); })));

        pickTxt = new TextView(this);
        pickTxt.setTextSize(11.5f);
        pickTxt.setTextColor(Tools.subTextColor(this));
        pickTxt.setPadding(dp(4), dp(6), dp(4), 0);
        pickTxt.setText(I18n.t("还没选文件。选完点设备发。"));
        pageSend.addView(pickTxt);

        pageSend.addView(head(I18n.t("附近设备")));
        nearBox = new LinearLayout(this);
        nearBox.setOrientation(LinearLayout.VERTICAL);
        nearBox.addView(hint(I18n.t("还没扫。点右上「扫描」，对方也要开着「开始接收」。")));
        pageSend.addView(nearBox, lp());

        // 热点这两条平时只是小胶囊，不再各占一行大按钮
        LinearLayout hs = new LinearLayout(this);
        hs.setGravity(Gravity.CENTER_VERTICAL);
        hs.setPadding(dp(4), dp(7), 0, 0);
        View j1 = chip(I18n.t("扫码连热点"));
        j1.setOnClickListener(v -> scanJoinCode());
        View j2 = chip(I18n.t("手填 SSID"));
        j2.setOnClickListener(v -> joinHotspotDialog());
        hs.addView(j1);
        LinearLayout.LayoutParams jl = new LinearLayout.LayoutParams(-2, -2);
        jl.setMargins(dp(8), 0, 0, 0);
        hs.addView(j2, jl);
        pageSend.addView(hs, lp());

        // 传输卡：没在传就整块不显示，传起来才出现
        transferCard = card();
        transferCard.addView(cardTitle(I18n.t("传输")));
        LinearLayout pcTop = new LinearLayout(this);
        pcTop.setGravity(Gravity.CENTER_VERTICAL);
        pcTop.setPadding(0, dp(4), 0, 0);
        pctBig = new TextView(this);
        pctBig.setText("0%");
        pctBig.setTextSize(24);
        pctBig.setTypeface(Typeface.DEFAULT_BOLD);
        pctBig.setTextColor(0xFF22D3EE);
        pctBig.setIncludeFontPadding(false);
        pcTop.addView(pctBig, new LinearLayout.LayoutParams(0, -2, 1f));
        ratePill = new TextView(this);
        ratePill.setText(I18n.t("待开始"));
        ratePill.setTextSize(10.5f);
        ratePill.setTypeface(Typeface.DEFAULT_BOLD);
        ratePill.setTextColor(0xFF67E8F9);
        ratePill.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable rp = new GradientDrawable();
        rp.setColor(0x1A22D3EE);
        rp.setCornerRadius(dp(9));
        ratePill.setBackground(rp);
        pcTop.addView(ratePill);
        transferCard.addView(pcTop);
        progTxt = new TextView(this);
        progTxt.setTextSize(11.5f);
        progTxt.setTextColor(Tools.textColor(this));
        progTxt.setText(I18n.t("等待开始"));
        progTxt.setSingleLine(true);
        progTxt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        progTxt.setPadding(0, dp(1), 0, dp(5));
        transferCard.addView(progTxt);
        queueTxt = new TextView(this);
        queueTxt.setTextSize(11);
        queueTxt.setTextColor(Tools.subTextColor(this));
        queueTxt.setVisibility(View.GONE);
        transferCard.addView(queueTxt);
        queueList = new LinearLayout(this);
        queueList.setOrientation(LinearLayout.VERTICAL);
        transferCard.addView(queueList, lp());
        etaTxt = new TextView(this);
        etaTxt.setTextSize(11);
        etaTxt.setTextColor(Tools.subTextColor(this));
        etaTxt.setVisibility(View.GONE);
        etaTxt.setPadding(0, dp(2), 0, dp(3));
        transferCard.addView(etaTxt);
        progBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progBar.setMax(100);
        tintBar(progBar, false);
        transferCard.addView(progBar, lp());
        speedV = new IKShareSpeed(this);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(-1, dp(34));
        svlp.setMargins(0, dp(4), 0, dp(2));
        transferCard.addView(speedV, svlp);
        TextView lockHint = new TextView(this);
        lockHint.setTextSize(10.5f);
        lockHint.setTextColor(Tools.subTextColor(this));
        lockHint.setText(I18n.t("传的时候屏幕保持常亮；切后台、锁屏也不会断（前台服务 + WiFi 锁）"));
        lockHint.setPadding(0, dp(2), 0, dp(5));
        transferCard.addView(lockHint);
        stopSendBtn = bigBtn(I18n.t("停止本次发送"), 0xFF3A2030, 0xFFFCA5A5, v -> {
            eng.cancelSend();
            stopSendBtn.setVisibility(View.GONE);
            progTxt.setText(I18n.t("已请求停止，等这一片传完就停…"));
        });
        stopSendBtn.setVisibility(View.GONE);
        transferCard.addView(stopSendBtn, lp());
        // 5.5.201：暂停 != 停止。暂停只是不再抢片，offset 全留着，点继续接着补
        pauseBtn = bigBtn(I18n.t("暂停"), 0xFF10283C, 0xFF67E8F9, v -> {
            if (eng.isPaused()) {
                eng.resumeSend();
                pauseBtn.setText(I18n.t("暂停"));
                progTxt.setText(I18n.t("继续发送…"));
            } else {
                eng.pauseSend();
                pauseBtn.setText(I18n.t("继续"));
                progTxt.setText(I18n.t("已暂停 · 已传的分片都在，点「继续」接着传"));
                if (ratePill != null) ratePill.setText(I18n.t("已暂停"));
            }
        });
        pauseBtn.setVisibility(View.GONE);
        transferCard.addView(pauseBtn, lp());
        pageSend.addView(transferCard, lp());
        transferCard.setVisibility(View.GONE);
    }

    /** 一排等宽格子，间距统一交给这里，别每处手写 margins */
    private LinearLayout row(View... items) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < items.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            r.addView(items[i], p);
        }
        return r;
    }

    private View tile(String label, String icon, Runnable click) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(3), dp(9), dp(3), dp(8));
        box.setBackground(Tools.liquidGlassCard(this, 16));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(Icons.of(this, icon, 0xFFFFFFFF, 19));
        iv.setPadding(dp(9), dp(9), dp(9), dp(9));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0EA5E9, 0xFF1E3A8A});
        g.setCornerRadius(dp(14));
        iv.setBackground(g);
        box.addView(iv, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(11);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(5), 0, 0);
        box.addView(t);
        box.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) v.animate().scaleX(.95f).scaleY(.95f).setDuration(80).start();
            else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL)
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
            return false;
        });
        box.setOnClickListener(v -> click.run());
        return box;
    }

    private void pickFiles(String mime, int req) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(mime.contains(" ") ? "*/*" : mime);
            if (mime.contains(" ")) i.putExtra(Intent.EXTRA_MIME_TYPES, mime.split(" "));
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, 200 + req);
        } catch (Throwable t) {
            toast(I18n.t("打不开文件选择器：") + t.getMessage());
        }
    }

    private void pickFolder() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            startActivityForResult(i, 300);
        } catch (Throwable t) {
            toast(I18n.t("打不开目录选择器：") + t.getMessage());
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SCAN_JOIN) {
            if (res != RESULT_OK || data == null) return;
            String t = data.getStringExtra(QrScanActivity.EXTRA_TEXT);
            // 5.6.83：扫完什么都没扫到，以前是「静默返回」——用户以为点错了，只会反复扫。
            if (t == null || t.trim().isEmpty()) {
                toast(I18n.t("没扫到内容，对准二维码再扫一次"));
                return;
            }
            joinFromUri(t);
            return;
        }
        if (res != RESULT_OK || data == null) return;
        if (req == 300) {
            Uri tree = data.getData();
            if (tree != null) addFolder(tree);
            return;
        }
        if (data.getClipData() != null) {
            ClipData cd = data.getClipData();
            for (int i = 0; i < cd.getItemCount(); i++) copyUri(cd.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            copyUri(data.getData());
        }
        refreshPick();
        // 加入完成、真正拷完的提示由 copyUri 的队列在结束时给，这里不抢先报数量
    }

    /** 选整个目录：递归列出文件再逐个拷进缓存（后台线程，别在主线程枚举几百个文件） */
    private void addFolder(Uri tree) {
        toast(I18n.t("正在读目录…"));
        ioq.execute(() -> {
            final int n = addFolderNow(tree);
            runOnUiThread(() -> {
                refreshPick();
                toast(n <= 0 ? I18n.t("这个目录里没读到文件") : I18n.t("目录里取了 ") + n + I18n.t(" 个文件"));
                if (n > 0 && lastTab != 0) showTab(0);
            });
        });
    }

    private int addFolderNow(Uri tree) {
        try {
            String docId = DocumentsContract.getTreeDocumentId(tree);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
            Cursor c = getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
            int n = 0;
            if (c != null) {
                while (c.moveToNext()) {
                    String id = c.getString(0);
                    String mime = c.getString(2);
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) continue;
                    Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    copyUriNow(fileUri);
                    n++;
                    if (n > 300) break;
                }
                c.close();
            }
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 分享缓存（cache/ikshare_out）只给发送用，超过 3 天的顺手清掉，别一直占地方 */
    private void trimOldShareCache() {
        try {
            File dir = new File(getCacheDir(), "ikshare_out");
            File[] fs = dir.listFiles();
            if (fs == null) return;
            long cut = System.currentTimeMillis() - 3L * 24 * 3600 * 1000;
            for (File f : fs) if (f.isFile() && f.lastModified() < cut) f.delete();
        } catch (Throwable ignored) {}
    }

    private void refreshPick() {
        if (pickTxt == null) return;
        List<File> snap;
        synchronized (picked) { snap = new ArrayList<>(picked); }
        if (snap.isEmpty()) {
            pickTxt.setText(I18n.t("还没选文件。选完点下面「找设备」。"));
        } else {
            long total = 0;
            for (File f : snap) total += f.length();
            pickTxt.setText(I18n.t("已选 ") + snap.size() + I18n.t(" 个，共 ") + RemoteFiles.human(total)
                    + "（" + snap.get(0).getName() + (snap.size() > 1 ? I18n.t(" 等") : "") + "）");
        }
    }

    // 扫描附近
    private void doScan() {
        peers.clear();
        selected.clear();
        nearBox.removeAllViews();
        nearBox.addView(hint(I18n.t("正在扫描…（同时探 Wi-Fi Direct 和同一 WiFi）")));
        eng.start(this);

        p2p.startP2p(new IKShareP2p.Cb() {
            @Override public void onStage(int stage, String msg) {
                p2pTxt.setText(I18n.t("档") + stage + "：" + msg);
            }
            @Override public void onPeerFound(List<String> names) {
                // 热点模式时这里回的是 ssid|pwd，忽略
            }
            @Override public void onReady(String ip, String note) {
                p2pTxt.setText(I18n.t("已就绪：") + ip + " · " + note);
            }
            @Override public void onFail(String reason) {
                p2pTxt.setText(I18n.t("降级：") + reason);
            }
        });

        eng.discover(peers, this::renderPeers);
    }

    /** 只做局域网发现，不重起 P2P（刚连上对方热点后走这条） */
    private void scanLanOnly() {
        peers.clear();
        selected.clear();
        nearBox.removeAllViews();
        nearBox.addView(hint(I18n.t("已连上对方热点，正在这个网段里找设备…")));
        eng.start(this);
        eng.discover(peers, this::renderPeers);
    }

    private void renderPeers() {
        if (nearBox == null) return;
        nearBox.removeAllViews();
        if (peers.isEmpty()) {
            nearBox.addView(emptyBox(I18n.t("没搜到。让对方也打开 IK 快传 → 接收页 → 点「开始接收」，再扫一次。")
                    + I18n.t("\n同一 WiFi 还搜不到，多半是路由器开了 AP 隔离。")));
            return;
        }
        if (!selected.isEmpty()) {
            pageSendBtn = bigBtn(I18n.t("发给选中的 ") + selected.size() + I18n.t(" 台  ›"), 0xFF0E2A3A, 0xFF67E8F9, v -> {
                if (picked.isEmpty()) { toast(I18n.t("先选要发的东西")); return; }
                startSend();
            });
            LinearLayout.LayoutParams slp = lp();
            slp.setMargins(0, 0, 0, dp(8));
            nearBox.addView(pageSendBtn, slp);
        }
        for (IKShare.Peer p : peers) {
            LinearLayout row = card();
            LinearLayout line = new LinearLayout(IKShareActivity.this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            // 左边一颗状态点：绿=可以发，橙=对方没开接收
            View dot = new View(IKShareActivity.this);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor("-".equals(p.code) ? 0xFFF59E0B : 0xFF34D399);
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dlp.setMargins(0, 0, dp(9), 0);
            line.addView(dot, dlp);
            TextView nm = new TextView(IKShareActivity.this);
            nm.setText(p.name);
            nm.setTextSize(14);
            nm.setTypeface(Typeface.DEFAULT_BOLD);
            nm.setTextColor(Tools.textColor(IKShareActivity.this));
            line.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView ipv = new TextView(IKShareActivity.this);
            ipv.setText(p.ip);
            ipv.setTextSize(11);
            ipv.setTextColor(Tools.subTextColor(IKShareActivity.this));
            line.addView(ipv);
            ImageView go = new ImageView(IKShareActivity.this);
            go.setImageDrawable(Icons.of(IKShareActivity.this, "send", 0xFF67E8F9, 16));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(18), dp(18));
            glp.setMargins(dp(9), 0, 0, 0);
            line.addView(go, glp);
            row.addView(line);
            final boolean sel = selected.contains(p);
            TextView sub = new TextView(IKShareActivity.this);
            sub.setText(p.desc() + (("-".equals(p.code)) ? I18n.t(" · 对方没开接收") : I18n.t(" · 可以发"))
                    + (sel ? I18n.t("  ✓ 已选") : ""));
            sub.setTextSize(11.5f);
            sub.setTextColor(sel ? 0xFF67E8F9 : ("-".equals(p.code) ? 0xFFF59E0B : 0xFF34D399));
            row.addView(sub);
            row.setOnClickListener(v -> {
                if (selected.contains(p)) selected.remove(p);
                else selected.add(p);
                chosen = p;
                renderPeers();
            });
            LinearLayout.LayoutParams pl = lp();
            pl.setMargins(0, 0, 0, dp(8));
            nearBox.addView(row, pl);
        }
    }

    private void startSend() {
        // 5.5.201：可以一次勾几台，按顺序逐台发（同一个安装包发给好几个人不用点两遍）
        final List<IKShare.Peer> targets = new ArrayList<>();
        for (IKShare.Peer p : selected) if (!"-".equals(p.code)) targets.add(p);
        if (targets.isEmpty() && chosen != null && !"-".equals(chosen.code)) targets.add(chosen);
        if (targets.isEmpty()) {
            if (chosen != null && "-".equals(chosen.code)) toast(I18n.t("对方没开接收，让他去接收页点「开始接收」"));
            else toast(I18n.t("先选一台设备"));
            return;
        }
        eng.resetCancel();
        if (picked.isEmpty()) { toast(I18n.t("先选要发的东西")); return; }
        final List<File> queue;
        synchronized (picked) { queue = new ArrayList<>(picked); }
        if (transferCard != null) transferCard.setVisibility(View.VISIBLE);
        sending = true;
        keepScreenOn(true);
        IKShareService.start(this, I18n.t("正在发送 · 准备中"), 0);
        if (speedV != null) speedV.reset();
        progBar.setProgress(0);
        progTxt.setText(targets.size() > 1
                ? I18n.t("准备发给 ") + targets.size() + I18n.t(" 台设备…")
                : I18n.t("开始发给 ") + targets.get(0).name + "…");
        if (pctBig != null) pctBig.setText("0%");
        if (ratePill != null) ratePill.setText(I18n.t("正在测速…"));
        if (stopSendBtn != null) stopSendBtn.setVisibility(View.VISIBLE);
        if (pauseBtn != null) { pauseBtn.setText(I18n.t("暂停")); pauseBtn.setVisibility(View.VISIBLE); }
        qLabel.clear();
        qProg.clear();
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9002);
            }
        } catch (Throwable ignored) {}
        if (queueList != null) queueList.removeAllViews();
        queueMode = queue.size() > 1;
        qTotal = totalBytes(queue) * targets.size();
        qDoneBase = 0;
        sampT = System.currentTimeMillis();
        sampB = 0;
        aggMB = 0;
        if (queueTxt != null) {
            queueTxt.setVisibility(queue.size() > 1 ? View.VISIBLE : View.GONE);
            queueTxt.setText(I18n.t("准备发 ") + queue.size() + I18n.t(" 个 · 共 ") + RemoteFiles.human(totalBytes(queue))
                    + (targets.size() > 1 ? " × " + targets.size() + I18n.t(" 台") : ""));
        }
        if (etaTxt != null) {
            etaTxt.setVisibility(View.VISIBLE);
            etaTxt.setText(I18n.t("总进度 0% · 0/") + RemoteFiles.human(qTotal) + I18n.t(" · 正在测速…"));
        }
        final int[] okRef = {0};
        final int totalFiles = queue.size() * targets.size();
        new Thread(() -> {
            int doneCount = 0;
            outer:
            for (int ti = 0; ti < targets.size(); ti++) {
                final IKShare.Peer t = targets.get(ti);
                for (int qi = 0; qi < queue.size(); qi++) {
                    if (eng.cancelRequested()) break outer;
                    final File f = queue.get(qi);
                    final int idx = qi;
                    final int dev = ti;
                    if (queueMode || targets.size() > 1) runOnUiThread(() -> {
                        if (queueTxt != null) queueTxt.setText((targets.size() > 1
                                ? I18n.t("第 ") + (dev + 1) + "/" + targets.size() + I18n.t(" 台 · ") : "")
                                + I18n.t("第 ") + (idx + 1) + "/" + queue.size() + I18n.t(" 个 · 已完成 ") + okRef[0] + I18n.t(" 个"));
                    });
                    boolean r = eng.sendFileFast(t.ip, t.port, f, t.code, this);
                    qDoneBase += Math.max(0, f.length());
                    doneCount++;
                    if (r) okRef[0]++;
                    else if (eng.cancelRequested()) break outer;
                }
            }
            final int okc = okRef[0];
            final boolean stopped = eng.cancelRequested();
            runOnUiThread(() -> {
                queueMode = false;
                if (stopSendBtn != null) stopSendBtn.setVisibility(View.GONE);
                if (pauseBtn != null) pauseBtn.setVisibility(View.GONE);
                progTxt.setText(stopped ? I18n.t("已停止 · 成功 ") + okc + "/" + totalFiles + I18n.t(" 个（没传完的分片留着可续）")
                        : I18n.t("完成 ") + okc + "/" + totalFiles + I18n.t(" 个"));
                if (queueTxt != null) queueTxt.setText(I18n.t("本批共 ") + totalFiles
                        + I18n.t(" 个 · 成功 ") + okc + I18n.t(" 个") + (stopped ? I18n.t(" · 已停止") : ""));
                if (etaTxt != null) etaTxt.setText((stopped ? I18n.t("已停止") : I18n.t("全部完成"))
                        + I18n.t(" · 共 ") + RemoteFiles.human(qTotal));
                qTotal = 0;
                sending = false;
                keepScreenOn(false);
                if (!receiving) IKShareService.stop(this);
                String who = targets.size() > 1 ? (targets.size() + I18n.t(" 台设备")) : targets.get(0).name;
                eng.saveRecord(now() + I18n.t(" 发送给 ") + who + I18n.t(" · 成功 ") + okc + "/" + totalFiles, true);
                synchronized (picked) { picked.clear(); }
                selected.clear();
                refreshPick();
                loadHistory();
                renderPeers();
                if (!stopped) notifyDone(I18n.t("IK 快传 · 发送完成"),
                        I18n.t("成功 ") + okc + "/" + totalFiles + I18n.t(" 个 → ") + who);
            });
        }).start();
    }

    private static String now() {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US);
        return f.format(new java.util.Date());
    }

    private void sendTextDialog() {
        EditText et = new EditText(this);
        et.setHint(I18n.t("要发的文字、链接、验证码"));
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(3);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("发文字"))
                .setView(et)
                .setPositiveButton(I18n.t("发"), (d, w) -> {
                    String s = et.getText() == null ? "" : et.getText().toString();
                    if (s.trim().isEmpty()) return;
                    if (chosen == null) { toast(I18n.t("先去「附近设备」点一台")); return; }
                    new Thread(() -> {
                        boolean ok = eng.sendText(chosen.ip, chosen.port, s, chosen.code);
                        runOnUiThread(() -> {
                            toast(ok ? I18n.t("已发到对方") : I18n.t("发送失败，检查对方是否还开着接收"));
                            if (ok) eng.saveRecord(now() + I18n.t(" 发了 ") + s.length() + I18n.t(" 字给 ") + chosen.name, true);
                        });
                    }).start();
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    // ───────────────── 第二档：热点（5.5.188 接上界面） ─────────────────

    private void toggleHotspot() {
        if (p2p.isHotspotOn()) {
            p2p.stopHotspot();
            hotSsid = ""; hotPwd = "";
            hotSsidTxt.setText("SSID：—");
            hotPwdTxt.setText(I18n.t("密码：—"));
            hotBtn.setText(I18n.t("开热点"));
            if (hotBody != null) hotBody.setVisibility(View.GONE);
            if (hotStateTxt != null) hotStateTxt.setText(I18n.t("已关 · 没路由器 / AP 隔离时用（第二档）"));
            if (qrJoin != null) { qrJoin.setVisibility(View.GONE); qrJoin.setImageBitmap(null); }
            toast(I18n.t("热点已关"));
            return;
        }
        hotBtn.setText(I18n.t("正在开…"));
        if (hotBody != null) hotBody.setVisibility(View.VISIBLE);
        p2p.startHotspot(new IKShareP2p.Cb() {
            @Override public void onStage(int stage, String msg) {
                p2pTxt.setText(I18n.t("档") + stage + "：" + msg);
            }
            @Override public void onPeerFound(List<String> names) {
                if (names != null && !names.isEmpty() && names.get(0).contains("|")) {
                    String[] a = names.get(0).split("\\|");
                    hotSsid = a.length > 0 ? a[0] : "";
                    hotPwd = a.length > 1 ? a[1] : "";
                    hotSsidTxt.setText("SSID：" + hotSsid);
                    hotPwdTxt.setText(I18n.t("密码：") + hotPwd);
                }
            }
            @Override public void onReady(String ip, String note) {
                boolean on = p2p.isHotspotOn();
                hotBtn.setText(on ? I18n.t("关热点") : I18n.t("开热点"));
                if (hotStateTxt != null && on) hotStateTxt.setText(I18n.t("已开 · 让对方扫码或手填 SSID"));
                if (on) {
                    eng.start(IKShareActivity.this);
                    // 把 SSID / 密码编进二维码，对方扫一下就跳到「连热点」
                    if (!hotSsid.isEmpty()) {
                        String join = "ikshare://join?ssid=" + android.net.Uri.encode(hotSsid)
                                + "&pwd=" + android.net.Uri.encode(hotPwd);
                        qrJoin.setImageBitmap(qr(join));
                        qrJoin.setVisibility(View.VISIBLE);
                    }
                    toast(I18n.t("热点已开，让对方填下面这组 SSID / 密码"));
                }
            }
            @Override public void onFail(String reason) {
                hotBtn.setText(I18n.t("开热点"));
                if (hotStateTxt != null) hotStateTxt.setText(I18n.t("开不起来：") + reason);
                toast(I18n.t("热点开不起来：") + reason);
            }
        });
    }

    private void joinHotspotDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        EditText sIn = new EditText(this);
        sIn.setHint(I18n.t("对方热点名 SSID"));
        sIn.setText(hotSsid);
        EditText pIn = new EditText(this);
        pIn.setHint(I18n.t("热点密码"));
        pIn.setText(hotPwd);
        box.addView(sIn);
        box.addView(pIn);
        TextView tip = new TextView(this);
        tip.setText(I18n.t("先让对方在「接收 · 热点直连」里开热点，把那两行发给你，填这里。Android 10 以上会自动连。"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        box.addView(tip);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("连对方热点"))
                .setView(box)
                .setPositiveButton(I18n.t("连"), (d, w) -> {
                    final String ss = sIn.getText() == null ? "" : sIn.getText().toString().trim();
                    final String pw = pIn.getText() == null ? "" : pIn.getText().toString().trim();
                    if (ss.isEmpty()) { toast(I18n.t("SSID 不能空")); return; }
                    p2pTxt.setText(I18n.t("档2：正在连 ") + ss + "…");
                    p2p.joinHotspot(ss, pw, new IKShareP2p.Cb() {
                        @Override public void onStage(int stage, String msg) {
                            p2pTxt.setText(I18n.t("档") + stage + "：" + msg);
                            if (stage == 2) scanLanOnly();
                        }
                        @Override public void onPeerFound(List<String> names) {}
                        @Override public void onReady(String ip, String note) {}
                        @Override public void onFail(String reason) {
                            p2pTxt.setText(I18n.t("连不上：") + reason);
                        }
                    });
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private static final int REQ_SCAN_JOIN = 8801;

    /** 5.5.189：扫对方热点那张连接码，直接连上去 */
    private void scanJoinCode() {
        try {
            Intent i = new Intent(this, QrScanActivity.class);
            i.putExtra(QrScanActivity.EXTRA_PICK, true);
            startActivityForResult(i, REQ_SCAN_JOIN);
        } catch (Throwable t) {
            toast(I18n.t("打不开扫码器：") + (t.getMessage() == null ? I18n.t("未知") : t.getMessage()));
        }
    }

    /** 解析 ikshare://join?ssid=&pwd=，连上后自动重扫 */
    private void joinFromUri(String raw) {
        try {
            Uri u = Uri.parse(raw.trim());
            String sch = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            // 5.6.83：最容易扫到的其实是对方「接收页」的二维码，那是一条 http 网页接收链接
            // （http://对方IP:端口/s/令牌）。以前这里只查 ssid，查到没有就回一句
            // 「这个码不是热点连接码」，等于最常用的那条路直接堵死。
            // 现在按链接类型分流：网页链接直接开浏览器（在里面就能选文件发给对方）。
            if (sch.startsWith("http")) {
                showTab(0);
                String tip = I18n.t("这是对方的网页接收链接：用浏览器打开，在里面选文件就能传过去。");
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("网页接收链接"))
                        .setMessage(raw.trim() + "\n\n" + tip)
                        .setPositiveButton(I18n.t("用浏览器打开"), (d, w) -> {
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, u));
                            } catch (Throwable t) {
                                copyToClip(raw.trim());
                                toast(I18n.t("没有可用浏览器，链接已复制"));
                            }
                        })
                        .setNeutralButton(I18n.t("复制链接"), (d, w) -> {
                            copyToClip(raw.trim());
                            toast(I18n.t("链接已复制"));
                        })
                        .setNegativeButton(I18n.t("关闭"), null)
                        .show();
                return;
            }
            String ssid = u.getQueryParameter("ssid");
            String pwd = u.getQueryParameter("pwd");
            if (ssid == null || ssid.isEmpty()) {
                // 不是网页链接、也没带热点信息：把扫到的东西原样给出来，别只说一句「不是热点码」
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("扫到的内容"))
                        .setMessage(raw.trim())
                        .setPositiveButton(I18n.t("复制"), (d, w) -> copyToClip(raw.trim()))
                        .setNeutralButton(I18n.t("打开或分享"), (d, w) -> {
                            try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Throwable ignored) {}
                        })
                        .setNegativeButton(I18n.t("关闭"), null)
                        .show();
                return;
            }
            hotSsid = ssid;
            hotPwd = pwd == null ? "" : pwd;
            showTab(0);
            p2pTxt.setText(I18n.t("档2：正在连 ") + ssid + "…");
            p2p.joinHotspot(ssid, hotPwd, new IKShareP2p.Cb() {
                @Override public void onStage(int stage, String msg) {
                    p2pTxt.setText(I18n.t("档") + stage + "：" + msg);
                    if (stage == 2) scanLanOnly();
                }
                @Override public void onPeerFound(List<String> names) {}
                @Override public void onReady(String ip, String note) {}
                @Override public void onFail(String reason) {
                    p2pTxt.setText(I18n.t("连不上：") + reason);
                }
            });
            toast(I18n.t("正在连对方热点：") + ssid);
        } catch (Throwable t) {
            toast(I18n.t("码里没有热点信息"));
        }
    }

    // ───────────────── 接收页 ─────────────────

    private void buildRecvPage() {
        pageRecv.setPadding(dp(12), 0, dp(12), dp(16));

        LinearLayout c = card();
        recvSwitch = bigBtn(I18n.t("开始接收"), 0, 0xFF04121C, v -> {
            if (!receiving) { startReceive(); return; }
            // 5.6.83：有没传完的分片时直接关端口，对方那一头就是「对方没回应」，
            // 白传一大截还要重来。先问一句，把代价说清楚。
            int pending = 0;
            try { pending = eng.pending().size(); } catch (Throwable ignored) {}
            if (pending > 0) {
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("还有 ") + pending + I18n.t(" 个文件没传完"))
                        .setMessage(I18n.t("现在停止接收会断开连接，对方那边会显示失败。已收到的分片会留着，对方重发同一个文件能接着传。"))
                        .setPositiveButton(I18n.t("仍然停止"), (d, w) -> stopReceive())
                        .setNegativeButton(I18n.t("继续收"), null)
                        .show();
                return;
            }
            stopReceive();
        });
        c.addView(recvSwitch);

        // 左边配对码、右边二维码并排：原来上下两截把第一屏全吃掉
        LinearLayout codeRow = new LinearLayout(this);
        codeRow.setGravity(Gravity.CENTER_VERTICAL);
        codeRow.setPadding(0, dp(8), 0, 0);
        LinearLayout codeCol = new LinearLayout(this);
        codeCol.setOrientation(LinearLayout.VERTICAL);
        TextView ck = new TextView(this);
        ck.setText(I18n.t("配对码"));
        ck.setTextSize(10.5f);
        ck.setTextColor(Tools.subTextColor(this));
        codeCol.addView(ck);
        codeTxt = new TextView(this);
        codeTxt.setTextSize(28);
        codeTxt.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeTxt.setTextColor(0xFF22D3EE);
        codeTxt.setLetterSpacing(0.12f);
        codeTxt.setIncludeFontPadding(false);
        codeTxt.setPadding(0, dp(2), 0, dp(2));
        codeTxt.setText("------");
        codeCol.addView(codeTxt);
        TextView cl = new TextView(this);
        cl.setText(I18n.t("点码复制 · 每次换新 · 传完作废"));
        cl.setTextSize(10.5f);
        cl.setTextColor(Tools.subTextColor(this));
        codeCol.addView(cl);
        codeRow.addView(codeCol, new LinearLayout.LayoutParams(0, -2, 1f));

        qrImg = new ImageView(this);
        qrImg.setOnClickListener(v -> qrActions());
        qrImg.setOnLongClickListener(v -> { qrActions(); return true; });
        codeRow.addView(qrImg, new LinearLayout.LayoutParams(dp(96), dp(96)));
        c.addView(codeRow);
        codeTxt.setOnClickListener(v -> {
            if (receiving && eng.code != null && !"--".equals(eng.code)) {
                copyToClip(eng.code); toast(I18n.t("配对码已复制"));
            } else toast(I18n.t("先点「开始接收」才有配对码"));
        });

        urlTxt = new TextView(this);
        urlTxt.setTextSize(10);
        urlTxt.setTextColor(Tools.subTextColor(this));
        urlTxt.setSingleLine(true);
        urlTxt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        urlTxt.setPadding(0, dp(6), 0, 0);
        urlTxt.setText(I18n.t("开接收后这里显示网址"));
        urlTxt.setOnClickListener(v -> {
            String u = eng.webUrl();
            if (!u.isEmpty()) { copyToClip(u); toast(I18n.t("网址已复制")); }
        });
        c.addView(urlTxt);
        pageRecv.addView(c, lp());

        // 对方装没装：两颗小胶囊，不再各占半屏
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.setPadding(dp(4), dp(7), dp(4), 0);
        View a = chip(I18n.t("对方装了 IK"));
        a.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(I18n.t("对方装了 IK"))
                .setMessage(I18n.t("让他打开 IK 快传 → 发送页 → 右上「扫描」，你的设备名会出现在列表里，点一下就能发。\n\n不用扫码，速度也最快。"))
                .setPositiveButton(I18n.t("知道了"), null).show());
        View b = chip(I18n.t("对方没装 IK"));
        b.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(I18n.t("对方没装 IK"))
                .setMessage(I18n.t("让他用相机 / 微信扫上面这个二维码，会直接在浏览器里打开上传页，不用装任何东西。\n\niPhone、电脑都能这样收。")
                        + (eng.webUrl().isEmpty() ? I18n.t("\n\n还没开接收，先点「开始接收」。") : I18n.t("\n\n当前网址：") + eng.webUrl()))
                .setPositiveButton(I18n.t("知道了"), null).show());
        modeRow.addView(a);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.setMargins(dp(8), 0, 0, 0);
        modeRow.addView(b, ml);
        pageRecv.addView(modeRow, lp());

        // 热点：平时一行，点「开热点」才展开细节
        LinearLayout hc = card();
        LinearLayout hrow = new LinearLayout(this);
        hrow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hc2 = new LinearLayout(this);
        hc2.setOrientation(LinearLayout.VERTICAL);
        TextView htitle = new TextView(this);
        htitle.setText(I18n.t("热点直连"));
        htitle.setTextSize(12.5f);
        htitle.setTextColor(Tools.textColor(this));
        hc2.addView(htitle);
        hotStateTxt = new TextView(this);
        hotStateTxt.setTextSize(10.5f);
        hotStateTxt.setTextColor(Tools.subTextColor(this));
        hotStateTxt.setText(I18n.t("没路由器 / AP 隔离时用 · 第二档"));
        hotStateTxt.setPadding(0, dp(2), 0, 0);
        hc2.addView(hotStateTxt);
        hrow.addView(hc2, new LinearLayout.LayoutParams(0, -2, 1f));
        hotBtn = chip(I18n.t("开热点"));
        hotBtn.setOnClickListener(v -> toggleHotspot());
        hrow.addView(hotBtn);
        hc.addView(hrow);

        hotBody = new LinearLayout(this);
        hotBody.setOrientation(LinearLayout.VERTICAL);
        hotBody.setVisibility(View.GONE);
        hotSsidTxt = new TextView(this);
        hotSsidTxt.setTextSize(14);
        hotSsidTxt.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hotSsidTxt.setTextColor(0xFF22D3EE);
        hotSsidTxt.setPadding(0, dp(8), 0, dp(2));
        hotSsidTxt.setText("SSID：—");
        hotSsidTxt.setOnClickListener(v -> {
            if (!hotSsid.isEmpty()) { copyToClip(hotSsid); toast(I18n.t("热点名已复制")); }
        });
        hotBody.addView(hotSsidTxt);
        hotPwdTxt = new TextView(this);
        hotPwdTxt.setTextSize(14);
        hotPwdTxt.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hotPwdTxt.setTextColor(0xFF67E8F9);
        hotPwdTxt.setText(I18n.t("密码：—"));
        hotPwdTxt.setOnClickListener(v -> {
            if (!hotPwd.isEmpty()) { copyToClip(hotPwd); toast(I18n.t("热点密码已复制")); }
        });
        hotBody.addView(hotPwdTxt);
        TextView hh = new TextView(this);
        hh.setText(I18n.t("对方在「发送 · 扫码连热点」里扫下面这码就行，Android 10+ 自动连。"));
        hh.setTextSize(10.5f);
        hh.setTextColor(Tools.subTextColor(this));
        hh.setPadding(0, dp(5), 0, 0);
        hotBody.addView(hh);
        qrJoin = new ImageView(this);
        qrJoin.setVisibility(View.GONE);
        LinearLayout.LayoutParams jp = new LinearLayout.LayoutParams(dp(104), dp(104));
        jp.setMargins(0, dp(7), 0, 0);
        hotBody.addView(qrJoin, jp);
        hc.addView(hotBody, lp());
        pageRecv.addView(hc, lp());

        // 正在收：紧凑一行百分比 + 条
        pageRecv.addView(head(I18n.t("正在收")));
        LinearLayout pc2 = card();
        LinearLayout rp2 = new LinearLayout(this);
        rp2.setGravity(Gravity.CENTER_VERTICAL);
        recvPctBig = new TextView(this);
        recvPctBig.setText("—");
        recvPctBig.setTextSize(21);
        recvPctBig.setTypeface(Typeface.DEFAULT_BOLD);
        recvPctBig.setTextColor(0xFF22D3EE);
        recvPctBig.setIncludeFontPadding(false);
        rp2.addView(recvPctBig, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView rtag = new TextView(this);
        rtag.setText(I18n.t("接收中"));
        rtag.setTextSize(10);
        rtag.setTypeface(Typeface.DEFAULT_BOLD);
        rtag.setTextColor(0xFF67E8F9);
        rtag.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable rg = new GradientDrawable();
        rg.setColor(0x1A22D3EE);
        rg.setCornerRadius(dp(9));
        rtag.setBackground(rg);
        rp2.addView(rtag);
        pc2.addView(rp2);
        recvProgTxt = new TextView(this);
        recvProgTxt.setTextSize(11.5f);
        recvProgTxt.setTextColor(Tools.textColor(this));
        recvProgTxt.setText(I18n.t("空闲。对方开始发的时候这里会实时走。"));
        recvProgTxt.setSingleLine(true);
        recvProgTxt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        recvProgTxt.setPadding(0, dp(1), 0, dp(5));
        pc2.addView(recvProgTxt);
        recvProgBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        recvProgBar.setMax(100);
        tintBar(recvProgBar, false);
        pc2.addView(recvProgBar, lp());
        pageRecv.addView(pc2, lp());

        // 未完成：只有真有断点才占位
        pendBox = new LinearLayout(this);
        pendBox.setOrientation(LinearLayout.VERTICAL);
        pageRecv.addView(pendBox, lp());
        refreshPending();

        LinearLayout recvHead = new LinearLayout(this);
        recvHead.setGravity(Gravity.CENTER_VERTICAL);
        recvHead.setPadding(dp(4), dp(10), dp(4), dp(2));
        TextView rh = new TextView(this);
        rh.setText(I18n.t("收到的文件"));
        rh.setTextSize(11.5f);
        rh.setTypeface(Typeface.DEFAULT_BOLD);
        rh.setLetterSpacing(0.06f);
        rh.setTextColor(Tools.subTextColor(this));
        recvHead.addView(rh, new LinearLayout.LayoutParams(0, -2, 1f));
        recvCountTxt = new TextView(this);
        recvCountTxt.setTextSize(10.5f);
        recvCountTxt.setTextColor(Tools.subTextColor(this));
        recvHead.addView(recvCountTxt);
        pageRecv.addView(recvHead);

        // 类型筛选 + 名字搜索
        LinearLayout fRow = new LinearLayout(this);
        fRow.setGravity(Gravity.CENTER_VERTICAL);
        final String[] fNames = {I18n.t("全部"), I18n.t("安装包"), I18n.t("图片视频"), I18n.t("其他")};
        final TextView[] fChips = new TextView[fNames.length];
        for (int i = 0; i < fNames.length; i++) {
            final int idx = i;
            TextView ch = chip(fNames[i]);
            ch.setTextSize(11);
            fChips[i] = ch;
            applyPill(ch, recvFilter == i);
            ch.setOnClickListener(v -> {
                recvFilter = idx;
                for (int k = 0; k < fNames.length; k++) applyPill(fChips[k], k == idx);
                refreshRecvList();
            });
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) flp.setMargins(dp(6), 0, 0, 0);
            fRow.addView(ch, flp);
        }
        pageRecv.addView(fRow, lp());

        EditText search = new EditText(this);
        search.setHint(I18n.t("搜文件名"));
        search.setTextSize(12);
        search.setSingleLine(true);
        search.setTextColor(Tools.textColor(this));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setBackground(Tools.liquidGlassCard(this, 12));
        search.setPadding(dp(12), dp(7), dp(12), dp(7));
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence x, int a, int b, int c) {
                recvQuery = x == null ? "" : x.toString().trim().toLowerCase(Locale.US);
                refreshRecvList();
            }
            @Override public void afterTextChanged(android.text.Editable e) {}
        });
        LinearLayout.LayoutParams slp2 = lp();
        slp2.setMargins(0, dp(6), 0, dp(2));
        pageRecv.addView(search, slp2);

        recvBox = new LinearLayout(this);
        recvBox.setOrientation(LinearLayout.VERTICAL);
        pageRecv.addView(recvBox, lp());
        pageRecv.addView(hint(I18n.t("贴着手机就能看到的都在这个目录：")
                + (eng.inbox() == null ? "" : eng.inbox().getAbsolutePath())));
        refreshRecvList();
    }

    private LinearLayout recvBox;

    private void refreshRecvList() {
        if (recvBox == null) return;
        recvBox.removeAllViews();
        recvFiles.clear();
        List<File> allRecv = eng.received();
        for (File f : allRecv) {
            String n = f.getName().toLowerCase(Locale.US);
            boolean apk = ApkWatch.isApk(f);
            boolean pic = isImageOrVideo(f);
            if (recvFilter == 1 && !apk) continue;
            if (recvFilter == 2 && !pic) continue;
            if (recvFilter == 3 && (apk || pic)) continue;
            if (!recvQuery.isEmpty() && !n.contains(recvQuery)) continue;
            recvFiles.add(f);
        }
        if (recvCountTxt != null) {
            recvCountTxt.setText(allRecv.isEmpty() ? "" : recvFiles.size() + "/" + allRecv.size() + I18n.t(" 个"));
        }
        if (recvFiles.isEmpty()) {
            recvBox.addView(emptyBox(allRecv.isEmpty()
                    ? I18n.t("还没有。对方发过来就会出现在这里，安装包排最前。")
                    : I18n.t("这个筛选下没有文件，换个类型或清掉搜索词。")));
            return;
        }
        int shown = 0;
        for (File f : recvFiles) {
            if (shown++ >= 30) break;
            boolean apk = ApkWatch.isApk(f);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackground(Tools.liquidGlassCard(this, 16));
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(Icons.of(this, apk ? "apps" : "file",
                    apk ? 0xFF67E8F9 : 0xFF9CA3AF, 17));
            row.addView(iv, new LinearLayout.LayoutParams(dp(24), dp(24)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(9), 0, dp(6), 0);
            TextView nm = new TextView(this);
            nm.setText(f.getName());
            nm.setTextSize(13);
            nm.setTextColor(Tools.textColor(this));
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            col.addView(nm);
            TextView sz = new TextView(this);
            sz.setText(RemoteFiles.human(f.length()) + (apk ? I18n.t(" · 安装包 · 点一下装") : I18n.t(" · 点一下打开")));
            sz.setTextSize(10.5f);
            sz.setTextColor(Tools.subTextColor(this));
            col.addView(sz);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            final File ff = f;
            row.setOnClickListener(v -> {
                if (ApkWatch.isApk(ff)) ApkWatch.install(this, ff);
                else openFile(ff);
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.setMargins(0, 0, 0, dp(7));
            recvBox.addView(row, rlp);
        }
        if (recvFiles.size() > 30) recvBox.addView(hint(I18n.t("还有 ") + (recvFiles.size() - 30)
                + I18n.t(" 个，用上面的筛选或搜索缩小范围")));
    }

    /** 5.5.189：未完成的分片传输（断了没传完的），可一键清掉 */
    private void refreshPending() {
        if (pendBox == null) return;
        pendBox.removeAllViews();
        List<IKShare.Pending> ps = eng.pending();
        // v5.5.198：没有断点就整块不占位，别在接收页摆一个空框
        if (ps.isEmpty()) { pendBox.setVisibility(View.GONE); return; }
        pendBox.setVisibility(View.VISIBLE);
        LinearLayout ph = new LinearLayout(this);
        ph.setGravity(Gravity.CENTER_VERTICAL);
        TextView pt = new TextView(this);
        pt.setText(I18n.t("未完成的传输"));
        pt.setTextSize(11f);
        pt.setTypeface(Typeface.DEFAULT_BOLD);
        pt.setTextColor(0xFFF59E0B);
        pt.setLetterSpacing(0.06f);
        pt.setPadding(dp(4), dp(9), dp(4), dp(4));
        ph.addView(pt);
        pendBox.addView(ph);
        int shown = 0;
        for (IKShare.Pending p : ps) {
            if (shown++ >= 5) break;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            row.setBackground(Tools.liquidGlassCard(this, 16));
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(Icons.of(this, "pause", 0xFFF59E0B, 16));
            row.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView nm = new TextView(this);
            nm.setText(p.name);
            nm.setTextSize(12.5f);
            nm.setTextColor(Tools.textColor(this));
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            nm.setPadding(dp(8), 0, 0, 0);
            row.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView sz = new TextView(this);
            int pct = p.size > 0 ? (int) (p.got * 100 / p.size) : 0;
            sz.setText(pct + "% · " + RemoteFiles.human(p.got) + "/" + RemoteFiles.human(p.size));
            sz.setTextSize(11);
            sz.setTextColor(0xFFF59E0B);
            row.addView(sz);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.setMargins(0, 0, 0, dp(7));
            pendBox.addView(row, rlp);
        }
        if (ps.size() > 5) pendBox.addView(hint(I18n.t("还有 ") + (ps.size() - 5) + I18n.t(" 个未完成")));
        // 5.5.201：能把这几个文件名直接复制给对方，让对方重发同一个文件就能接着传
        pendBox.addView(bigBtn(I18n.t("复制续传提示给对方"), 0xFF10283C, 0xFF67E8F9, v -> {
            StringBuilder sb = new StringBuilder();
            sb.append(I18n.t("上次没传完，麻烦再发一次下面这几个文件（同名同大小），IK 会自动从断了的地方接着传：\n"));
            int i = 0;
            for (IKShare.Pending p : eng.pending()) {
                if (i++ >= 8) break;
                int pct = p.size > 0 ? (int) (p.got * 100 / p.size) : 0;
                sb.append("· ").append(p.name).append(I18n.t("（已到 ")).append(pct).append("%）\n");
            }
            copyToClip(sb.toString());
        }), lp());
        pendBox.addView(bigBtn(I18n.t("清空未完成（断点会丢）"), 0xFF3A2030, 0xFFFCA5A5, v -> {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("清空未完成"))
                    .setMessage(I18n.t("这些是断了没传完的分片，清掉之后对方再传同一个文件会从头开始。确定清？"))
                    .setPositiveButton(I18n.t("清空"), (d, w) -> { eng.clearPending(); refreshPending(); toast(I18n.t("已清空未完成")); })
                    .setNegativeButton(I18n.t("取消"), null).show();
        }), lp());
    }

    private void openFile(File f) {
        try {
            Uri u = IkFileProvider.uriFor(this, f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            String mime = "application/octet-stream";
            if (f.getName().endsWith(".jpg") || f.getName().endsWith(".jpeg")) mime = "image/jpeg";
            else if (f.getName().endsWith(".png")) mime = "image/png";
            else if (f.getName().endsWith(".mp4")) mime = "video/mp4";
            else if (f.getName().endsWith(".txt")) mime = "text/plain";
            else if (f.getName().endsWith(".apk")) mime = "application/vnd.android.package-archive";
            i.setDataAndType(u, mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable t) {
            toast(I18n.t("没有能打开它的应用"));
        }
    }

    private void startReceive() {
        receiving = true;
        eng.allowReceive = true;
        eng.newCode();
        eng.start(this);
        // 接收也挂前台服务：锁屏、切后台时别人照样能推进来
        IKShareService.start(this, I18n.t("正在接收 · 配对码 ") + eng.code, -1);
        // 接收不属于「发送一批」，把发送侧的总进度行清掉，免得接收进度串到那一行
        qTotal = 0;
        if (etaTxt != null) { etaTxt.setText(""); etaTxt.setVisibility(View.GONE); }
        if (recvPctBig != null) recvPctBig.setText("—");
        if (recvProgBar != null) recvProgBar.setProgress(0);
        restoreReceivingUi();
        refreshRecvList();
        refreshPending();
        loadHistory();
        toast(I18n.t("接收已开 · 配对码 ") + eng.code);
    }

    /** 按引擎真实状态把接收页画出来（开接收 / 从后台回来 / 重进页面都走这条） */
    private void restoreReceivingUi() {
        if (recvSwitch == null) return;
        receiving = true;
        if (!IKShareService.isAlive()) IKShareService.start(this, I18n.t("正在接收 · 配对码 ") + eng.code, -1);
        recvSwitch.setText(I18n.t("停止接收"));
        codeTxt.setText(eng.code == null ? "------" : eng.code);
        String url = eng.webUrl();
        urlTxt.setText(url.isEmpty() ? I18n.t("没有可用网络，先连个 WiFi") : url + I18n.t("（点一下复制）"));
        qrImg.setImageBitmap(qr(url));
    }

    private void stopReceive() {
        receiving = false;
        eng.allowReceive = false;
        // v5.5.197：以前只把开关关掉，监听端口一直开着，界面上却写「端口也关了」。
        // 现在真的停服务、真的关端口。
        eng.stop();
        if (!sending) IKShareService.stop(this);
        recvSwitch.setText(I18n.t("开始接收"));
        codeTxt.setText("------");
        urlTxt.setText(I18n.t("已停止，端口也关了"));
        qrImg.setImageBitmap(null);
        if (recvPctBig != null) recvPctBig.setText("—");
        if (recvProgBar != null) recvProgBar.setProgress(0);
        if (recvProgTxt != null) recvProgTxt.setText(I18n.t("还没开始收"));
    }

    /** 5.5.201：二维码能存能分享——拉到微信里直接甩链接比让人对着屏幕扫更省事 */
    private void qrActions() {
        String url = eng.webUrl();
        if (url == null || url.isEmpty()) { toast(I18n.t("还没有可用地址，先连个 WiFi")); return; }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("接收链接"))
                .setMessage(url)
                .setPositiveButton(I18n.t("复制链接"), (d, w) -> copyToClip(url))
                .setNeutralButton(I18n.t("保存二维码"), (d, w) -> saveQrToGallery(url))
                .setNegativeButton(I18n.t("关闭"), null)
                .show();
    }

    private void saveQrToGallery(String content) {
        Bitmap bmp = qr(content);
        if (bmp == null) { toast(I18n.t("二维码生成失败")); return; }
        new Thread(() -> {
            boolean ok = false;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                            "IK快传_" + eng.code + ".png");
                    cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png");
                    cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                            android.os.Environment.DIRECTORY_PICTURES + "/IK快传");
                    cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri uri = getContentResolver().insert(
                            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                        os.flush();
                        os.close();
                        cv.clear();
                        cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                        getContentResolver().update(uri, cv, null, null);
                        ok = true;
                    }
                } else {
                    File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_PICTURES), "IK快传");
                    if (!dir.exists()) dir.mkdirs();
                    File dst = new File(dir, "IK快传_" + eng.code + ".png");
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(dst);
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fo);
                    fo.flush();
                    fo.close();
                    android.media.MediaScannerConnection.scanFile(this,
                            new String[]{dst.getAbsolutePath()}, null, null);
                    ok = true;
                }
            } catch (Throwable ignored) {}
            final boolean f = ok;
            runOnUiThread(() -> toast(f ? I18n.t("二维码已存到相册 · IK快传") : I18n.t("存失败，可以先复制链接")));
        }).start();
    }

    private Bitmap qr(String content) {
        if (content == null || content.isEmpty()) return null;
        try {
            com.google.zxing.qrcode.QRCodeWriter w = new com.google.zxing.qrcode.QRCodeWriter();
            com.google.zxing.common.BitMatrix m = w.encode(content, com.google.zxing.BarcodeFormat.QR_CODE,
                    dp(180), dp(180));
            int wd = m.getWidth(), h = m.getHeight();
            int[] px = new int[wd * h];
            for (int y = 0; y < h; y++)
                for (int x = 0; x < wd; x++)
                    px[y * wd + x] = m.get(x, y) ? 0xFF0B1220 : 0xFFFFFFFF;
            Bitmap bmp = Bitmap.createBitmap(wd, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(px, 0, wd, 0, 0, wd, h);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    // ───────────────── 记录页 ─────────────────

    private void buildHistPage() {
        pageHist.setPadding(dp(12), 0, dp(12), dp(16));
        pageHist.addView(head(I18n.t("最近 50 次")));
        pageHist.addView(hint(I18n.t("收到的那几行可以点开：装安装包、打开文件。文件被清理了会告诉你。")));
        histList = new LinearLayout(this);
        histList.setOrientation(LinearLayout.VERTICAL);
        pageHist.addView(histList, lp());
        loadHistory();
    }

    /** 5.5.203：记录页加「全部 / 只发出 / 只收到」和条数统计，翻几十条找一条太费劲 */
    private int histFilter = 0;

    private void loadHistory() {
        if (histList == null) return;
        histList.removeAllViews();
        List<String> r = eng.records();
        if (r.isEmpty()) {
            histList.addView(emptyBox(I18n.t("还没有记录。传一次就有了。")));
            return;
        }
        int nOut = 0, nIn = 0;
        for (String s : r) {
            if (isOutRecord(s)) nOut++; else nIn++;
        }
        LinearLayout hHead = new LinearLayout(this);
        hHead.setGravity(Gravity.CENTER_VERTICAL);
        hHead.setPadding(0, dp(2), 0, dp(6));
        TextView hSum = new TextView(this);
        hSum.setText(I18n.t("共 ") + r.size() + I18n.t(" 条 · 发出 ") + nOut + I18n.t(" · 收到 ") + nIn);
        hSum.setTextSize(11);
        hSum.setTextColor(Tools.subTextColor(this));
        hHead.addView(hSum, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView hClear = new TextView(this);
        hClear.setText(I18n.t("清空"));
        hClear.setTextSize(11);
        hClear.setTextColor(0xFFFCA5A5);
        hClear.setPadding(dp(10), dp(4), dp(4), dp(4));
        hClear.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(I18n.t("清空记录"))
                .setMessage(I18n.t("只清这 50 条文字记录，接收箱里的文件不动。确定清？"))
                .setPositiveButton(I18n.t("清空"), (d, w) -> { eng.clearRecords(); loadHistory(); toast(I18n.t("记录已清空")); })
                .setNegativeButton(I18n.t("取消"), null).show());
        hHead.addView(hClear);
        histList.addView(hHead);

        LinearLayout hChips = new LinearLayout(this);
        hChips.setPadding(0, 0, 0, dp(6));
        final String[] hNames = {I18n.t("全部"), I18n.t("只发出"), I18n.t("只收到")};
        for (int i = 0; i < hNames.length; i++) {
            final int idx = i;
            TextView hc = chip(hNames[i]);
            hc.setTextSize(11);
            applyPill(hc, histFilter == i);
            hc.setOnClickListener(v -> { histFilter = idx; loadHistory(); });
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) hlp.leftMargin = dp(6);
            hChips.addView(hc, hlp);
        }
        histList.addView(hChips);

        for (String s : r) {
            boolean out = isOutRecord(s);
            if (histFilter == 1 && !out) continue;
            if (histFilter == 2 && out) continue;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackground(Tools.liquidGlassCard(this, 16));
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(Icons.of(this, out ? "send" : "download",
                    out ? 0xFF67E8F9 : 0xFF34D399, 17));
            row.addView(iv, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView t = new TextView(this);
            // 前 11 个字是 "MM-dd HH:mm"，单独一段灰字，剩下的正文更清楚
            String body = bodyOf(s);
            int tabAt = body.indexOf('\t');
            if (tabAt >= 0) body = body.substring(0, tabAt);
            t.setText(body);
            t.setTextSize(12);
            t.setTextColor(Tools.textColor(this));
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            t.setPadding(dp(8), 0, 0, 0);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView tm = new TextView(this);
            tm.setText(s.length() > 11 ? s.substring(0, 11) : "");
            tm.setTextSize(10.5f);
            tm.setTextColor(Tools.subTextColor(this));
            row.addView(tm);
            // v5.5.200：记录里带了文件绝对路径的那几行，点一下就能打开当时那个文件
            final String path = pathOf(s);
            final String rowText = s;
            // 5.6.84：长按一行给出三个动作。以前记录只能「点一下打开文件」，
            // 想把一条记录的内容发给人（或者同一张照片再传一遍）只能自己翻文件夹。
            row.setOnLongClickListener(v -> {
                final File lf = path == null ? null : new File(path);
                boolean has = lf != null && lf.isFile();
                java.util.List<String> acts = new ArrayList<>();
                acts.add(I18n.t("复制这条记录"));
                if (has) { acts.add(I18n.t("打开文件")); acts.add(I18n.t("再发一次")); }
                new AlertDialog.Builder(this)
                        .setTitle(bodyOf(rowText))
                        .setItems(acts.toArray(new String[0]), (d, which) -> {
                            String a = acts.get(which);
                            if (a.equals(I18n.t("复制这条记录"))) {
                                copyToClip(rowText.replace("\t", "\n"));
                                toast(I18n.t("记录已复制"));
                            } else if (a.equals(I18n.t("打开文件"))) {
                                openFile(lf);
                            } else if (a.equals(I18n.t("再发一次"))) {
                                synchronized (picked) {
                                    if (!picked.contains(lf)) picked.add(lf);
                                }
                                refreshPick();
                                showTab(0);
                                toast(I18n.t("已加入发送列表，选一台设备就能发"));
                            }
                        })
                        .setNegativeButton(I18n.t("关闭"), null)
                        .show();
                return true;
            });
            if (path != null) {
                final File pf = new File(path);
                tm.setText((s.length() > 11 ? s.substring(0, 11) : "") + (pf.isFile() ? "  ›" : ""));
                row.setOnClickListener(v -> {
                    if (!pf.isFile()) { toast(I18n.t("这个文件已经被清理了")); return; }
                    if (ApkWatch.isApk(pf)) ApkWatch.install(this, pf);
                    else openFile(pf);
                });
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.setMargins(0, dp(2), 0, dp(2));
            histList.addView(row, rlp);
        }
    }

    // ───────────────── 设置页 ─────────────────

    private void buildSetPage() {
        pageSet.setPadding(dp(12), 0, dp(12), dp(16));
        pageSet.addView(head(I18n.t("链路")));
        LinearLayout c = card();
        TextView t = new TextView(this);
        t.setTextSize(12);
        t.setTextColor(Tools.textColor(this));
        t.setLineSpacing(dp(3), 1f);
        t.setText(I18n.t("档1 Wi-Fi Direct：不靠路由器，两台直连，最快。部分机型被系统阉割会直接退档。\n")
                + I18n.t("档2 本机热点：一方开无网热点，对方自动连，不需要路由器。\n")
                + I18n.t("档3 同一 WiFi：两台连同一个路由器，走局域网广播发现。\n\n")
                + I18n.t("当前：") + eng.linkState() + I18n.t("\n端口：") + IKShare.PORT + I18n.t("（接收时开，停了就关）"));
        c.addView(t);
        pageSet.addView(c, lp());

        pageSet.addView(head(I18n.t("安全")));
        LinearLayout c2 = card();
        TextView t2 = new TextView(this);
        t2.setTextSize(12);
        t2.setTextColor(Tools.textColor(this));
        t2.setLineSpacing(dp(3), 1f);
        t2.setText(I18n.t("• 每次开接收生成新的 6 位配对码，传完作废，不记住任何设备\n")
                + I18n.t("• 网页链接带随机 token，换码即失效\n")
                + I18n.t("• 不收的时候端口是关的，不会常驻监听\n")
                + I18n.t("• 收到的东西先落 App 私有目录；图片视频要不要再存一份到相册，上面「图片视频自动存相册」可关\n")
                + I18n.t("• 传输期间有常驻通知和 WiFi 锁，通知栏能看到当前在传什么\n")
                + I18n.t("• 配对码试错 6 次就锁 1 分钟（再错翻倍，最多锁 10 分钟），撞不进来"));
        c2.addView(t2);
        pageSet.addView(c2, lp());

        pageSet.addView(head(I18n.t("其他")));
        TextView pN = statePill(notifyEnabled());
        pageSet.addView(setRow(I18n.t("后台完成提醒"), I18n.t("App 不在前台时，传完发通知并轻震 120ms"), pN, () -> {
            boolean now = !notifyEnabled();
            getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit()
                    .putBoolean("notify_bg", now).apply();
            applyPill(pN, now);
            toast(now ? I18n.t("传完在通知栏提醒并轻震一下（仅 App 不在前台时）") : I18n.t("已关掉提醒"));
        }));
        TextView pA = statePill(autoApkEnabled());
        pageSet.addView(setRow(I18n.t("收到安装包直接问装"), I18n.t("指纹校验通过后弹「装到本机 / 打开接收箱 / 先放着」"), pA, () -> {
            boolean now = !autoApkEnabled();
            getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit()
                    .putBoolean("auto_apk", now).apply();
            applyPill(pA, now);
            toast(now ? I18n.t("收到 .apk 会直接问你要不要装") : I18n.t("只落到接收箱，不再弹窗"));
        }));

        pageSet.addView(head(I18n.t("传输")));
        // v5.5.200：接收限速。占满带宽时同 WiFi 的其它设备会卡成幻灯片，现在能自己掐
        LinearLayout rlRow = new LinearLayout(this);
        rlRow.setGravity(Gravity.CENTER_VERTICAL);
        rlRow.setPadding(0, dp(4), 0, dp(2));
        TextView rlLab = new TextView(this);
        rlLab.setText(I18n.t("接收限速"));
        rlLab.setTextSize(12);
        rlLab.setTextColor(Tools.textColor(this));
        rlRow.addView(rlLab, new LinearLayout.LayoutParams(0, -2, 1f));
        final int[] speeds = {0, 2, 5, 10, 20};
        android.widget.HorizontalScrollView rlScroll = new android.widget.HorizontalScrollView(this);
        rlScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout rlChips = new LinearLayout(this);
        rlChips.setGravity(Gravity.CENTER_VERTICAL);
        final TextView[] rlTv = new TextView[speeds.length];
        int curSpeed = getSharedPreferences("ikshare_pref", MODE_PRIVATE).getInt("recv_limit", 0);
        for (int i = 0; i < speeds.length; i++) {
            final int sp = speeds[i];
            TextView spChip = chip(sp == 0 ? I18n.t("不限") : sp + " MB/s");
            spChip.setTextSize(11);
            rlTv[i] = spChip;
            applyPill(spChip, curSpeed == sp);
            spChip.setOnClickListener(v -> {
                getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit().putInt("recv_limit", sp).apply();
                eng.recvLimitKB = sp * 1024L;
                for (int k = 0; k < speeds.length; k++) applyPill(rlTv[k], speeds[k] == sp);
                toast(sp == 0 ? I18n.t("不限速") : I18n.t("接收限在 ") + sp + I18n.t(" MB/s 以内"));
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) clp.setMargins(dp(6), 0, 0, 0);
            rlChips.addView(spChip, clp);
        }
        rlScroll.addView(rlChips);
        rlRow.addView(rlScroll);
        pageSet.addView(rlRow, lp());
        eng.recvLimitKB = curSpeed * 1024L;

        // 5.5.203：接收容量上限。以前码一对上就能把手机塞满，塞满之后 App 自己写日志都失败
        LinearLayout capRow = new LinearLayout(this);
        capRow.setGravity(Gravity.CENTER_VERTICAL);
        capRow.setPadding(0, dp(6), 0, dp(2));
        TextView capLab = new TextView(this);
        capLab.setText(I18n.t("接收容量上限"));
        capLab.setTextSize(12);
        capLab.setTextColor(Tools.textColor(this));
        capRow.addView(capLab, new LinearLayout.LayoutParams(0, -2, 1f));
        final int[] caps = {0, 2, 5, 10};
        android.widget.HorizontalScrollView capScroll = new android.widget.HorizontalScrollView(this);
        capScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout capChips = new LinearLayout(this);
        capChips.setGravity(Gravity.CENTER_VERTICAL);
        final TextView[] capTv = new TextView[caps.length];
        int curCap = getSharedPreferences("ikshare_pref", MODE_PRIVATE).getInt("recv_cap_gb", 0);
        for (int i = 0; i < caps.length; i++) {
            final int gb = caps[i];
            TextView capChip = chip(gb == 0 ? I18n.t("不限") : gb + " GB");
            capChip.setTextSize(11);
            capTv[i] = capChip;
            applyPill(capChip, curCap == gb);
            capChip.setOnClickListener(v -> {
                getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit().putInt("recv_cap_gb", gb).apply();
                for (int k = 0; k < caps.length; k++) applyPill(capTv[k], caps[k] == gb);
                toast(gb == 0 ? I18n.t("不限制接收箱总量") : I18n.t("接收箱总量到 ") + gb + I18n.t(" GB 就不再收"));
            });
            LinearLayout.LayoutParams clp3 = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) clp3.setMargins(dp(6), 0, 0, 0);
            capChips.addView(capChip, clp3);
        }
        capScroll.addView(capChips);
        capRow.addView(capScroll);
        pageSet.addView(capRow, lp());

        // 现在到底用了多少、手机还剩多少——这两句比任何开关都实在
        long used = eng.inboxUsed();
        long freeB = eng.freeSpace();
        pageSet.addView(hint(I18n.t("接收箱已用 ") + RemoteFiles.human(used)
                + (freeB > 0 ? I18n.t(" · 手机剩余 ") + RemoteFiles.human(freeB) : "")
                + I18n.t("。空间不够时对方会直接收到「空间不够」，不会传到一半才失败。")), lp());

        // 发送侧限速（手机流量卡/弱网时压一压）
        LinearLayout slRow = new LinearLayout(this);
        slRow.setGravity(Gravity.CENTER_VERTICAL);
        slRow.setPadding(0, dp(6), 0, dp(2));
        TextView slLab = new TextView(this);
        slLab.setText(I18n.t("发送限速"));
        slLab.setTextSize(12);
        slLab.setTextColor(Tools.textColor(this));
        slRow.addView(slLab, new LinearLayout.LayoutParams(0, -2, 1f));
        final int[] sendSpeeds = {0, 2, 5, 10, 20};
        android.widget.HorizontalScrollView slScroll = new android.widget.HorizontalScrollView(this);
        slScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout slChips = new LinearLayout(this);
        slChips.setGravity(Gravity.CENTER_VERTICAL);
        final TextView[] slTv = new TextView[sendSpeeds.length];
        int curSend = getSharedPreferences("ikshare_pref", MODE_PRIVATE).getInt("send_limit", 0);
        for (int i = 0; i < sendSpeeds.length; i++) {
            final int sp = sendSpeeds[i];
            TextView chipV = chip(sp == 0 ? I18n.t("不限") : sp + " MB/s");
            chipV.setTextSize(11);
            slTv[i] = chipV;
            applyPill(chipV, curSend == sp);
            chipV.setOnClickListener(v -> {
                getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit().putInt("send_limit", sp).apply();
                eng.sendLimitKB = sp * 1024L;
                for (int k = 0; k < sendSpeeds.length; k++) applyPill(slTv[k], sendSpeeds[k] == sp);
                toast(sp == 0 ? I18n.t("发送不限速") : I18n.t("发送限在 ") + sp + I18n.t(" MB/s 以内"));
            });
            LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) clp2.setMargins(dp(6), 0, 0, 0);
            slChips.addView(chipV, clp2);
        }
        slScroll.addView(slChips);
        slRow.addView(slScroll);
        pageSet.addView(slRow, lp());
        eng.sendLimitKB = curSend * 1024L;

        // 图片视频收完自动存相册
        TextView pGal = statePill(saveGalleryEnabled());
        pageSet.addView(setRow(I18n.t("图片视频自动存相册"), I18n.t("收到就复制一份到相册 IK快传/，原文件仍在接收箱"), pGal, () -> {
            boolean now = !saveGalleryEnabled();
            getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit().putBoolean("save_gallery", now).apply();
            applyPill(pGal, now);
            toast(now ? I18n.t("收到图片视频会存一份到相册") : I18n.t("只留在接收箱，不进相册"));
        }));

        TextView pStop = statePill(autoStopEnabled());
        pageSet.addView(setRow(I18n.t("收到文件后自动关接收"), I18n.t("收完立刻关端口，别人再想推就得你重新开"), pStop, () -> {
            boolean now = !autoStopEnabled();
            getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit()
                    .putBoolean("auto_stop", now).apply();
            applyPill(pStop, now);
            toast(now ? I18n.t("收到文件后自动停接收、关端口") : I18n.t("接收一直开着，直到你自己点停止"));
        }));
        TextView pSha = statePill(!skipShaEnabled());
        pageSet.addView(setRow(I18n.t("发送前算校验指纹"), I18n.t("关掉能省掉大文件开头十几秒的读盘，代价是不再做传输后校验"),
                pSha, () -> {
            boolean now = !skipShaEnabled();
            getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit()
                    .putBoolean("skip_sha", now).apply();
            applyPill(pSha, !now);
            toast(now ? I18n.t("已关：不再算指纹，传得快一点，但没有传输后校验")
                    : I18n.t("已开：传完会对指纹，坏片不会落盘"));
        }));
        pageSet.addView(hint(I18n.t("传输中会有常驻通知 + WiFi 锁，切后台、锁屏都不会断；")
                + I18n.t("传的时候屏幕保持常亮，传完自动放开。")));

        // 5.5.192：未完成分片占了多少空间，能看见也能手清
        long[] ps = pendingStat();
        cacheTxt = new TextView(this);
        cacheTxt.setTextSize(11.5f);
        cacheTxt.setTextColor(Tools.subTextColor(this));
        cacheTxt.setText(ps[1] == 0 ? I18n.t("未完成分片：没有，缓存是干净的")
                : I18n.t("未完成分片：") + ps[1] + I18n.t(" 份 · 占 ") + RemoteFiles.human(ps[0]) + I18n.t("（这些是断点，留着能续传）"));
        pageSet.addView(cacheTxt, lp());
        if (ps[1] > 0) pageSet.addView(bigBtn(I18n.t("清掉未完成分片"), 0xFF3A2030, 0xFFFCA5A5, v -> {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("清掉未完成分片"))
                    .setMessage(I18n.t("释放约 ") + RemoteFiles.human(ps[0]) + I18n.t("。清掉之后对方再传同一个文件会从头开始。"))
                    .setPositiveButton(I18n.t("清掉"), (d, w) -> {
                        eng.clearPending();
                        long[] st = pendingStat();
                        cacheTxt.setText(I18n.t("未完成分片：没有，缓存是干净的"));
                        if (v instanceof TextView) ((TextView) v).setVisibility(View.GONE);
                        refreshPending();
                        toast(I18n.t("已释放 ") + RemoteFiles.human(ps[0]) + I18n.t("，现在占 ") + RemoteFiles.human(st[0]));
                    })
                    .setNegativeButton(I18n.t("取消"), null).show();
        }), lp());

        pageSet.addView(bigBtn(I18n.t("打开接收箱"), 0xFF12324A, 0xFF67E8F9,
                v -> startActivity(new Intent(this, RemoteInboxActivity.class))), lp());
        pageSet.addView(bigBtn(I18n.t("清理接收箱里的安装包"), 0xFF12324A, 0xFFF59E0B, v -> {
            long[] apk = apkStat();
            if (apk[1] == 0) { toast(I18n.t("接收箱里没有安装包")); return; }
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("清理安装包"))
                    .setMessage(I18n.t("接收箱里有 ") + apk[1] + I18n.t(" 个安装包，占 ") + RemoteFiles.human(apk[0])
                            + I18n.t("。装完的那几个留着没用，清了不影响已装的 App。"))
                    .setPositiveButton(I18n.t("清掉"), (d, w) -> {
                        long freed = 0;
                        int n = 0;
                        for (File f : eng.received()) {
                            if (f.isFile() && f.getName().toLowerCase(java.util.Locale.US).endsWith(".apk")) {
                                long len = f.length();
                                if (f.delete()) { freed += len; n++; }
                            }
                        }
                        refreshRecvList();
                        toast(I18n.t("清掉 ") + n + I18n.t(" 个，释放 ") + RemoteFiles.human(freed));
                    })
                    .setNegativeButton(I18n.t("取消"), null).show();
        }), lp());
        pageSet.addView(bigBtn(I18n.t("清空接收记录"), 0xFF12324A, 0xFFF59E0B, v -> {
            try {
                new File(getExternalFilesDir("ikshare"), "history.txt").delete();
                loadHistory();
                toast(I18n.t("记录已清空"));
            } catch (Throwable ignored) {}
        }), lp());
        pageSet.addView(hint(I18n.t("iOS 只能走档3（同一 WiFi）或扫码网页，苹果不允许第三方开直连。")
                + I18n.t("这是系统限制，不是我们没做。")));
    }

    // ───────────────── 引擎回调（全部已回主线程） ─────────────────

    @Override public void log(String s) {
        if (p2pTxt != null) p2pTxt.setText(s);
    }

    @Override public void progress(String name, long done, long total, double mb) {
        if (progTxt == null) return;
        int pct = total > 0 ? (int) (done * 100 / total) : 0;
        if (sending) {
            if (speedV != null && !eng.isPaused()) speedV.push(mb);
            IKShareService.tick(this, (eng.isPaused() ? I18n.t("已暂停 · ") : "") + name + " · " + pct + "% · "
                    + RemoteFiles.human(done) + "/" + RemoteFiles.human(total), pct);
            // 5.5.201：多文件时每个文件一条自己的细进度，不再只有一个总进度
            if (queueMode && queueList != null && name != null && !name.isEmpty()) {
                TextView lab = qLabel.get(name);
                android.widget.ProgressBar bar = qProg.get(name);
                if (lab == null) {
                    LinearLayout line = new LinearLayout(this);
                    line.setOrientation(LinearLayout.VERTICAL);
                    line.setPadding(0, dp(2), 0, dp(2));
                    lab = new TextView(this);
                    lab.setTextSize(11f);
                    lab.setTextColor(Tools.textColor(this));
                    lab.setSingleLine(true);
                    lab.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                    line.addView(lab, new LinearLayout.LayoutParams(-1, -2));
                    bar = new android.widget.ProgressBar(this, null,
                            android.R.attr.progressBarStyleHorizontal);
                    bar.setMax(100);
                    tintBar(bar, false);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(3));
                    blp.setMargins(0, dp(2), 0, 0);
                    line.addView(bar, blp);
                    queueList.addView(line);
                    while (queueList.getChildCount() > 10) {
                        queueList.removeViewAt(0);
                        qLabel.clear();
                        qProg.clear();
                    }
                    qLabel.put(name, lab);
                    qProg.put(name, bar);
                }
                lab.setText(name + "  " + pct + "%  " + RemoteFiles.human(done) + "/" + RemoteFiles.human(total));
                bar.setProgress(pct);
            }
        }
        progBar.setProgress(pct);
        if (pctBig != null) pctBig.setText(pct + "%");
        if (ratePill != null) {
            boolean busy = mb > 0.05;
            ratePill.setText(busy ? String.format(Locale.US, I18n.t("%.1f MB/s · %d 路"), mb, eng.lastLanes())
                    : I18n.t("正在测速…"));
        }
        String line = name + "  " + pct + "%  " + RemoteFiles.human(done) + "/" + RemoteFiles.human(total)
                + (mb > 0 ? String.format(Locale.US, "  %.1f MB/s", mb) : "");
        progTxt.setText(line);
        // 5.5.192：队列总进度 + 总速率 + 剩余时间（发送侧）
        if (etaTxt != null && qTotal > 0) {
            long nowT = System.currentTimeMillis();
            long doneAll = Math.min(qTotal, qDoneBase + Math.max(0, done));
            long db = doneAll - sampB;
            long dt = nowT - sampT;
            if (dt >= 700) {
                double inst = db / 1048576.0 / Math.max(0.001, dt / 1000.0);
                aggMB = aggMB <= 0 ? inst : (aggMB * 0.6 + inst * 0.4);   // 平滑，别让数字跳
                sampT = nowT;
                sampB = doneAll;
            }
            int all = (int) (doneAll * 100 / Math.max(1, qTotal));
            etaTxt.setText(I18n.t("总进度 ") + all + "% · " + RemoteFiles.human(doneAll) + "/" + RemoteFiles.human(qTotal)
                    + (aggMB > 0.01 ? String.format(Locale.US, " · %.1f MB/s", aggMB) : "")
                    + (aggMB > 0.05 ? " · " + humanEta((qTotal - doneAll) / 1048576.0 / aggMB * 1000) : ""));
        }
        if (recvProgTxt != null) {
            String from = eng.lastFrom;
            recvProgTxt.setText((from == null || from.isEmpty() ? "" : I18n.t("来自 ") + from + " · ")
                    + line + (mb > 0.05 && total > done
                    ? "  ·  " + humanEta((total - done) * 1000.0 / (mb * 1048576.0)) : ""));
            recvProgBar.setProgress(pct);
            if (recvPctBig != null) recvPctBig.setText(pct + "%");
        }
    }

    @Override public void done(String name, File f, boolean ok, String msg) {
        if (progTxt != null) progTxt.setText((ok ? "✓ " : "✗ ") + name + " · " + msg);
        // v5.5.196：结束时把大号百分比和速率胶囊收干净，别停在 97% / 「正在测速…」
        if (pctBig != null) pctBig.setText(ok ? "100%" : "—");
        if (progBar != null && ok) progBar.setProgress(100);
        if (ratePill != null) ratePill.setText(ok ? I18n.t("已完成") : I18n.t("已中断"));
        // 发送队列里逐条记一行，最多留 8 行
        if (queueMode && queueList != null) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = new TextView(this);
            t.setText((ok ? "✓ " : "✗ ") + name + "  " + msg);
            t.setTextSize(11.5f);
            t.setTextColor(ok ? 0xFF34D399 : 0xFFFCA5A5);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            queueList.addView(row);
            while (queueList.getChildCount() > 8) queueList.removeViewAt(0);
        }
        if (queueMode) {
            TextView lab = qLabel.get(name);
            android.widget.ProgressBar bar = qProg.get(name);
            if (lab != null) {
                lab.setText((ok ? "✓ " : "✗ ") + name + (ok ? I18n.t("  已完成") : "  " + msg));
                lab.setTextColor(ok ? 0xFF34D399 : 0xFFFCA5A5);
            }
            if (bar != null) bar.setProgress(ok ? 100 : 0);
        }
        if (ok && receiving) {
            // 5.5.201：照片/视频默认帮你存到相册，否则「传过来在哪看」永远是第一个问题
            if (f != null) galleryMaybe(f, name);
            notifyDone(I18n.t("IK 快传 · 收到 ") + name, msg);
            if (autoStopEnabled()) {
                toast(I18n.t("收到文件，按设置自动关接收"));
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(this::stopReceive, 1200);
            }
            // 5.5.191：收到的是安装包就问一句，用户不用自己翻接收箱
            try {
                if (f != null && autoApkEnabled() && ApkWatch.isApk(f)) {
                    ApkWatch.offer(this, f);   // 复用接收箱那套：装到本机 / 打开接收箱 / 先放着
                }
            } catch (Throwable ignored) {}
        }
        if (ok) {
            if (f != null && f.isFile()) eng.saveRecordFile(now() + " " + msg + " · " + name, f, false);
            else eng.saveRecord(now() + " " + msg + " · " + name, false);
            refreshRecvList();
            refreshPending();
            loadHistory();
        }
    }

    // ───────────────── 生命周期 ─────────────────

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (linkTxt != null) linkTxt.setText(I18n.t("链路：") + eng.linkState());
        refreshRecvList();
    }

    @Override protected void onPause() {
        super.onPause();
        foreground = false;
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { p2p.release(); } catch (Throwable ignored) {}
        try { ioq.shutdownNow(); } catch (Throwable ignored) {}
        if (!receiving) eng.stop();
        if (!receiving && !sending) IKShareService.stop(this);
        keepScreenOn(false);
    }

    private long totalBytes(List<File> fs) {
        long t = 0;
        List<File> snap;
        synchronized (fs) { snap = new ArrayList<>(fs); }
        for (File f : snap) if (f != null) t += Math.max(0, f.length());
        return t;
    }

    /**
     * 5.6.84：记录行方向判定。
     * 新记录在时间后面固定写了 [S] / [R]；老记录没有标记，退回按正文里的中文词判断，
     * 这样切过语言的旧数据也不会整批错位。
     */
    private static boolean isOutRecord(String s) {
        if (s == null) return false;
        if (s.contains(IKShare.TAG_OUT)) return true;
        if (s.contains(IKShare.TAG_IN)) return false;
        return s.contains(I18n.t("发送给")) || s.contains(I18n.t("发了"));
    }

    /** 记录正文：去掉时间前缀和方向标记 */
    private static String bodyOf(String s) {
        if (s == null) return "";
        String b = s.length() > 12 ? s.substring(12) : s;
        if (b.startsWith(IKShare.TAG_OUT)) b = b.substring(IKShare.TAG_OUT.length());
        else if (b.startsWith(IKShare.TAG_IN)) b = b.substring(IKShare.TAG_IN.length());
        return b;
    }

    /** 记录行里 \t 后面那段就是文件绝对路径；没有就返回 null（老记录、发送记录） */
    private static String pathOf(String s) {
        int i = s.indexOf('\t');
        if (i < 0 || i + 1 >= s.length()) return null;
        String p = s.substring(i + 1).trim();
        return p.startsWith("/") ? p : null;
    }

    /** 传输时保持屏幕常亮，收尾一定清掉（否则会一直亮着耗电） */
    private void keepScreenOn(boolean on) {
        try {
            if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) {}
    }

    /** 把毫秒数说成人话：剩 45 秒 / 剩 3 分 20 秒 / 剩 1 小时 5 分 */
    private static String humanEta(double ms) {
        if (ms <= 0 || Double.isNaN(ms) || Double.isInfinite(ms)) return "";
        long sec = Math.round(ms / 1000.0);
        if (sec < 1) return I18n.t("剩不到 1 秒");
        if (sec < 60) return I18n.t("剩 ") + sec + I18n.t(" 秒");
        long m = sec / 60, s2 = sec % 60;
        if (m < 60) return I18n.t("剩 ") + m + I18n.t(" 分") + (s2 > 0 ? " " + s2 + I18n.t(" 秒") : "");
        long h = m / 60;
        return I18n.t("剩 ") + h + I18n.t(" 小时 ") + (m % 60) + I18n.t(" 分");
    }

    /** 接收箱里的安装包占多少字节、几个 */
    private long[] apkStat() {
        long bytes = 0;
        int n = 0;
        try {
            for (File f : eng.received()) {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".apk")) {
                    bytes += f.length();
                    n++;
                }
            }
        } catch (Throwable ignored) {}
        return new long[]{bytes, n};
    }

    /** 未完成分片当前占了多少字节、几份 */
    private long[] pendingStat() {
        long bytes = 0;
        int n = 0;
        try {
            for (IKShare.Pending p : eng.pending()) { bytes += p.got; n++; }
        } catch (Throwable ignored) {}
        return new long[]{bytes, n};
    }

    private boolean saveGalleryEnabled() {
        return getSharedPreferences("ikshare_pref", MODE_PRIVATE).getBoolean("save_gallery", true);
    }

    private static boolean isImageOrVideo(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
                || n.endsWith(".gif") || n.endsWith(".heic") || n.endsWith(".mp4")
                || n.endsWith(".mov") || n.endsWith(".mkv") || n.endsWith(".3gp") || n.endsWith(".webm");
    }

    private static boolean isVideoName(String n) {
        n = n.toLowerCase(Locale.US);
        return n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".mkv")
                || n.endsWith(".3gp") || n.endsWith(".webm");
    }

    /** 按 名字+大小 记一下已经存过的，避免同一张照片存两遍 */
    private boolean gallerySavedBefore(String name, long size) {
        String all = getSharedPreferences("ikshare_pref", MODE_PRIVATE)
                .getString("gallery_saved", "");
        return all.contains("|" + name + "|" + size + "|");
    }

    private void markGallerySaved(String name, long size) {
        String all = getSharedPreferences("ikshare_pref", MODE_PRIVATE).getString("gallery_saved", "");
        String add = "|" + name + "|" + size + "|";
        String next = add + all;
        if (next.length() > 4000) {
            int cut = next.lastIndexOf('|', 3800);
            next = cut > 0 ? next.substring(0, cut) : next.substring(0, 2000);
        }
        getSharedPreferences("ikshare_pref", MODE_PRIVATE).edit().putString("gallery_saved", next).apply();
    }

    /** 收图片/视频后复制到相册（API29+ 走 MediaStore，老的走公共目录 + 媒体扫描） */
    private void galleryMaybe(final File f, final String name) {
        if (f == null || !f.isFile() || !saveGalleryEnabled() || !isImageOrVideo(f)) return;
        final long size = f.length();
        if (gallerySavedBefore(name, size)) return;
        new Thread(() -> {
            boolean done = false;
            try {
                boolean video = isVideoName(f.getName());
                String mime = video ? "video/*" : guessImageMime(f.getName());
                if (Build.VERSION.SDK_INT >= 29) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
                    cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
                    cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                            (video ? android.os.Environment.DIRECTORY_MOVIES
                                    : android.os.Environment.DIRECTORY_PICTURES) + "/IK快传");
                    cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri uri = getContentResolver().insert(video
                            ? android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                            : android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                        java.io.InputStream is = new java.io.FileInputStream(f);
                        byte[] buf = new byte[128 * 1024];
                        int n;
                        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                        is.close();
                        os.flush();
                        os.close();
                        cv.clear();
                        cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                        getContentResolver().update(uri, cv, null, null);
                        done = true;
                    }
                } else {
                    File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                            isVideoName(f.getName()) ? android.os.Environment.DIRECTORY_MOVIES
                                    : android.os.Environment.DIRECTORY_PICTURES), "IK快传");
                    if (!dir.exists()) dir.mkdirs();
                    File dst = new File(dir, f.getName());
                    java.io.InputStream is = new java.io.FileInputStream(f);
                    java.io.OutputStream os = new java.io.FileOutputStream(dst);
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                    is.close();
                    os.flush();
                    os.close();
                    android.media.MediaScannerConnection.scanFile(this,
                            new String[]{dst.getAbsolutePath()}, null, null);
                    done = true;
                }
            } catch (Throwable ignored) {}
            final boolean ok2 = done;
            if (ok2) markGallerySaved(name, size);
            runOnUiThread(() -> toast(ok2 ? I18n.t("已存到相册 · IK快传/") + name : I18n.t("存相册没成功，文件仍在接收箱")));
        }).start();
    }

    private static String guessImageMime(String n) {
        n = n.toLowerCase(Locale.US);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".heic")) return "image/heic";
        return "image/jpeg";
    }

    private boolean autoStopEnabled() {
        return getSharedPreferences("ikshare_pref", MODE_PRIVATE).getBoolean("auto_stop", false);
    }

    private boolean skipShaEnabled() {
        return getSharedPreferences("ikshare_pref", MODE_PRIVATE).getBoolean("skip_sha", false);
    }

    private boolean autoApkEnabled() {
        return getSharedPreferences("ikshare_pref", MODE_PRIVATE).getBoolean("auto_apk", true);
    }

    private boolean notifyEnabled() {
        return getSharedPreferences("ikshare_pref", MODE_PRIVATE).getBoolean("notify_bg", true);
    }

    /** 5.5.191：只在 App 不在前台时才提醒，免得人盯着界面还跳通知 */
    private void notifyDone(String title, String text) { notifyDone(title, text, 2); }

    /** 5.5.202：通知点开直达该去的那一页——传完去记录页看结果，收到东西去记录页看是谁发的 */
    private void notifyDone(String title, String text, final int tab) {
        if (!notifyEnabled() || foreground) return;
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        "ikshare_done", I18n.t("IK 快传完成提醒"), android.app.NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(this, "ikshare_done")
                    : new android.app.Notification.Builder(this);
            b.setSmallIcon(getApplicationInfo().icon)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true);
            try {
                Intent go = new Intent(this, IKShareActivity.class);
                go.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                go.putExtra("tab", tab);
                b.setContentIntent(android.app.PendingIntent.getActivity(this, 0x4D53, go,
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
            } catch (Throwable ignored) {}
            nm.notify(4782, b.build());
        } catch (Throwable ignored) {}
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                v.vibrate(android.os.VibrationEffect.createOneShot(120,
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(120);
            }
        } catch (Throwable ignored) {}
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
