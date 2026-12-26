package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 手机控手机（主控端）
 * 无线 / USB 两种接入，走标准 ADB 通道：
 * 投屏 + 触摸镜像操作、按键、文字、文件互传 / 装 APK / 卸载、脚本录制回放。
 */
public class RemoteControlActivity extends BaseActivity {

    /** 5.6.0：ADB 层接入 t() 后状态串会跟着语言变，比较必须中英都认，否则英文模式状态灯永远灰。 */
    private boolean isConnectedText(String s) {
        return s != null && ("已连接".equals(s) || "Connected".equals(s) || t("已连接").equals(s));
    }

    private boolean isPendingText(String s) {
        if (s == null) return false;
        return s.contains("中") || s.contains("授权") || s.contains("连接")
                || s.contains("onnect") || s.contains("uthoriz") || s.contains("air");
    }

    private String t(String zh) { return I18n.tr(this, zh); }

    private static final String PREF = "ik_remote_ctrl";
    private static final int REQ_PICK_PUSH = 1001;
    private static final int REQ_PICK_APK = 1002;
    private static final int REQ_PICK_TPL = 1003;        // 找图点击的模板图
    private static final int REQ_PICK_BATCH_APK = 1004;  // 批量下发用的 APK
    private static final int REQ_PICK_PAIR = 1005;       // 相册识别配对码
    private String pendingUploadDir = "/sdcard/Download/";
    private java.util.function.Consumer<java.io.File> tplCb = null;

    private final AdbRemote adb = new AdbRemote();
    private final AdbRemote inputAdb = new AdbRemote();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    /** 画面双指缩放 / 平移：只动显示层，注入坐标照旧走反变换，点哪还是哪。 */
    private float viewS = 1f, viewTx = 0f, viewTy = 0f;
    private boolean pinching = false;
    private float pinchD0 = 1f, pinchS0 = 1f, pinchTx0 = 0f, pinchTy0 = 0f, pinchMX0 = 0f, pinchMY0 = 0f;

    /** 顶部设备状态条：电量 / 温度 / 内存 / 存储，12 秒刷一次。 */
    private TextView statusTv;
    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            refreshStatus();
            ui.postDelayed(this, 12000);
        }
    };

    private EditText hostIn, portIn;
    private LinearLayout connectCard, tipRowView;
    private int mode = 0;
    private TextView stateTv, hintTv, fpsTv, recordTv, overlayTv;
    private ImageView screenView;
    private FrameLayout screenBox;
    // ===== 5.5.184：甲壳虫式布局的容器与设备卡元件 =====
    private FrameLayout pageBox;
    private LinearLayout pageDev, pageTools, pageCmd, pageSet, tabBar;
    private TextView[] tabs;
    private LinearLayout connRow, devInfoBox;
    private View devDot;
    private TextView devChip, devName, devMeta;
    private TextView cmdOut;
    private EditText cmdIn;
    // ===== 5.5.186：接收箱入口 =====
    private TextView inboxBtn;
    // ===== 5.5.185：全屏、命令历史 =====
    private LinearLayout topBar;
    private boolean fullscreen = false;
    private final List<String> cmdHistory = new ArrayList<>();
    private int histIdx = 0;
    private android.view.SurfaceView surfaceView;
    private RemoteStream vstream;
    // 抖音专区
    private String calibKey = null;
    private String calibPlatformKey = null;      // 多平台校准时记是哪个平台
    private TextView platformStatusTv;
    // 体检面板
    private AlertDialog perfDialog;
    private TextView perfTv;
    private volatile boolean perfRunning = false;
    private Thread perfThread;
    private final java.util.concurrent.atomic.AtomicBoolean douyinStop =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile boolean douyinRunning = false;
    private TextView douyinStatusTv;
    private AlertDialog douyinDialog;
    private final ExecutorService douyinWorker = Executors.newSingleThreadExecutor();
    private volatile boolean streaming = false;     // 视频流模式跑着
    private boolean useStream = true;               // true 走 H.264，false 走逐帧 PNG
    private int vidW = 0, vidH = 0;                 // 视频流真实画面尺寸
    private boolean streamFirstFrame = false;

    private volatile boolean mirroring = false;
    private Thread mirrorThread;
    private Bitmap lastBmp;
    private byte[] lastPng;
    private int devW = 0, devH = 0;
    private int physW = 0, physH = 0;
    private int intervalMs = 260;
    private int sampleSize = 1;
    private volatile long frames = 0;
    private volatile long fpsT0 = 0;

    private boolean recording = false;
    private final List<JSONObject> recorded = new ArrayList<>();
    private long recordT0 = 0;
    private volatile boolean playing = false;

    private boolean pushingApk = false;
    private int zoomMode = 0;              // 0 适应 1 填满 2 原尺寸
    private int failStreak = 0;            // 连续取帧失败次数
    private int streamLevel = 3;           // 视频档位 3 高清 / 2 标准 / 1 省流 / 0 低延迟
    private float calDx = 0, calDy = 0;    // 触摸偏移微调（像素，基于被控机分辨率）
    private float calSx = 1f, calSy = 1f;  // 触摸比例微调（多数设备是 1.0）
    private int slowTicks = 0;             // 连续低帧次数，用来触发自动降档
    private boolean reconnecting = false;
    private WifiManager.WifiLock wifiLock;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, t("手机控手机"));
        mode = getIntent().getIntExtra("mode", 0);
        setContentView(buildUi());
        SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
        hostIn.setText(sp.getString("host", ""));
        portIn.setText(sp.getString("port", "5555"));
        intervalMs = sp.getInt("interval", 260);
        streamLevel = sp.getInt("stream_level", 3);
        calDx = sp.getFloat("touch_dx", 0f);
        calDy = sp.getFloat("touch_dy", 0f);
        calSx = sp.getFloat("touch_sx", 1f);
        calSy = sp.getFloat("touch_sy", 1f);
        sampleSize = sp.getInt("sample", 1);
        useStream = sp.getBoolean("stream", true);
        // 5.5.185：入口页「最近连接」点进来时带地址，直接回填并自动连一次
        final String eh = getIntent().getStringExtra("host");
        final String ep = getIntent().getStringExtra("port");
        if (eh != null && !eh.trim().isEmpty()) {
            hostIn.setText(eh.trim());
            if (ep != null && !ep.trim().isEmpty()) portIn.setText(ep.trim());
        }
        applyMode();
        refreshInboxBadge();
        if (eh != null && !eh.trim().isEmpty()) {
            hostIn.postDelayed(() -> { try { doConnect(); } catch (Throwable ignored) {} }, 260);
        }
    }

    /** 按入口页选的模式调初始值和提示，少让用户自己猜。 */
    private void applyMode() {
        stateTv.setOnClickListener(v -> {
            if (adb.isReady()) {
                new AlertDialog.Builder(this).setTitle(t("断开连接？"))
                        .setPositiveButton(t("断开"), (d, w) -> disconnect())
                        .setNegativeButton(t("继续用"), null).show();
            }
        });
        if (mode == 3) {
            hostIn.setText("127.0.0.1");
            portIn.setText("5555");
            hintTv.setText(t("数据线模式：先在电脑上跑 adb forward tcp:5555 tcp:5555，再点连接"));
        } else if (mode == 2) {
            hintTv.setText(t("无线调试模式：对方在开发者选项开「无线调试」，把 IP 和端口填上面；11 以上要配对码（在这台配对一次）"));
        } else if (mode == 1) {
            hintTv.setText(t("对方 IK 开「被控端」会直接显示 IP:5555，照抄填上面；第一次连要在那台点允许"));
        }
    }

    private void keepAlive(boolean on) {
        try {
            if (on) {
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null && wifiLock == null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ik:remote");
                    wifiLock.setReferenceCounted(false);
                    wifiLock.acquire();
                }
            } else {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
                wifiLock = null;
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 5.5.184：连接后不再“把整张卡藏起来”，而是把输入行收起、露出设备卡信息区——
     * 甲壳虫那种「连上了就告诉你连的是哪台」的做法，比断掉整块 UI 更有底。
     */
    private void collapsePanel(boolean hidden) {
        if (connRow != null) connRow.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if (tipRowView != null) tipRowView.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if (devInfoBox != null) devInfoBox.setVisibility(hidden ? View.VISIBLE : View.GONE);
        if (connectCard != null) connectCard.setVisibility(View.VISIBLE);
    }

    // ================= UI =================

    private int col(int c) { return c; }

    // ===== 5.5.184：甲壳虫式首页（设备卡 + 快捷工具宫格 + 底部四标签）=====

    /** 首次进入时的三句话，保留原来的引导。 */
    private String modeHint() {
        if (mode == 3) return t("数据线模式：先在电脑上跑 adb forward tcp:5555 tcp:5555，再点连接");
        if (mode == 2) return t("无线调试：对方开「无线调试」后把 IP 和端口填进来；Android 11+ 还要在这台用配对码配一次");
        if (mode == 1) return t("对方 IK 开「被控端」会直接显示 IP:5555，照抄填进来；第一次连要在那台点允许");
        return t("对方开「无线调试」或插 USB 后再连；不会静默，首次要在那台机上点允许");
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(8), dp(12), dp(4));
        root.setBackground(Tools.bgWithGlow(this));

        // ---------- 顶栏 ----------
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(12), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(t("手机控手机"));
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        stateTv = new TextView(this);
        stateTv.setText(t("未连接"));
        stateTv.setTextSize(11);
        stateTv.setTextColor(Tools.subTextColor(this));
        stateTv.setPadding(dp(10), dp(5), dp(10), dp(5));
        stateTv.setBackground(pill(0x3322D3EE, 20));
        stateTv.setOnClickListener(v -> {
            if (adb.isReady()) {
                new AlertDialog.Builder(this).setTitle(t("断开连接？"))
                        .setPositiveButton(t("断开"), (d, w) -> disconnect())
                        .setNegativeButton(t("继续用"), null).show();
            }
        });
        bar.addView(stateTv);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        topBar = bar;

        // ---------- 内容区（四页切换） ----------
        pageBox = new FrameLayout(this);
        pageDev = devPage();
        pageTools = toolsPage();
        pageCmd = cmdPage();
        pageSet = setPage();
        pageBox.addView(pageDev, new FrameLayout.LayoutParams(-1, -1));
        pageBox.addView(pageTools, new FrameLayout.LayoutParams(-1, -1));
        pageBox.addView(pageCmd, new FrameLayout.LayoutParams(-1, -1));
        pageBox.addView(pageSet, new FrameLayout.LayoutParams(-1, -1));
        root.addView(pageBox, new LinearLayout.LayoutParams(-1, 0, 1f));

        // ---------- 底部标签 ----------
        tabBar = new LinearLayout(this);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setPadding(dp(2), dp(4), dp(2), dp(6));
        String[] tabNames = {t("设备"), t("工具"), t("命令"), t("设置")};
        tabs = new TextView[tabNames.length];
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(tabNames[i]);
            t.setTextSize(12);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(8), 0, dp(8));
            t.setOnClickListener(v -> showTab(idx));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), 0, dp(2), 0);
            tabBar.addView(t, p);
            tabs[i] = t;
        }
        root.addView(tabBar, new LinearLayout.LayoutParams(-1, -2));

        applyMode();
        showTab(0);
        return root;
    }

    /** 设备页：连接卡 / 设备卡 + 镜像 + 按键。 */
    private LinearLayout devPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(4), 0, 0);

        // 连接卡：未连接时是输入行；连上以后收成一张设备卡（绿点 + 型号 + 地址 + 系统）
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(Tools.liquidGlassCard(this, 16));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        devDot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(0xFF64748B);
        devDot.setBackground(dg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(7);
        head.addView(devDot, dlp);
        devChip = new TextView(this);
        devChip.setText(t("未连接 · 填地址后点连接"));
        devChip.setTextSize(11);
        devChip.setTextColor(Tools.subTextColor(this));
        head.addView(devChip, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView scan = pillBtn(t("扫局域网"), 0x9922D3EE);
        scan.setTextSize(11);
        scan.setOnClickListener(v -> scanLan());
        head.addView(scan);
        card.addView(head);

        // 设备卡信息区（连上才显示）
        LinearLayout devInfo = new LinearLayout(this);
        devInfo.setOrientation(LinearLayout.VERTICAL);
        devInfo.setVisibility(View.GONE);
        devName = new TextView(this);
        devName.setText("");
        devName.setTextSize(16);
        devName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        devName.setTextColor(Tools.textColor(this));
        devName.setPadding(0, dp(6), 0, 0);
        devInfo.addView(devName);
        devMeta = new TextView(this);
        devMeta.setText("");
        devMeta.setTextSize(11);
        devMeta.setTextColor(Tools.subTextColor(this));
        devMeta.setPadding(0, dp(3), 0, 0);
        devInfo.addView(devMeta);
        // 5.5.186：接收箱入口。平时只显示「N 个安装包」，没有就藏起来
        inboxBtn = new TextView(this);
        inboxBtn.setTextSize(11.5f);
        inboxBtn.setTextColor(0xFF38BDF8);
        inboxBtn.setPadding(0, dp(7), 0, 0);
        inboxBtn.setVisibility(View.GONE);
        inboxBtn.setOnClickListener(v -> startActivity(new Intent(this, RemoteInboxActivity.class)));
        devInfo.addView(inboxBtn);
        card.addView(devInfo);
        this.devInfoBox = devInfo;

        // 输入行（断开时显示）
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, 0);
        hostIn = new EditText(this);
        hostIn.setHint(t("对方 IP，如 192.168.1.23"));
        hostIn.setHintTextColor(Tools.subTextColor(this));
        hostIn.setTextColor(Tools.textColor(this));
        hostIn.setTextSize(13);
        hostIn.setSingleLine(true);
        hostIn.setInputType(InputType.TYPE_CLASS_TEXT);
        hostIn.setBackground(null);
        row.addView(hostIn, new LinearLayout.LayoutParams(0, -2, 1f));
        portIn = new EditText(this);
        portIn.setText("5555");
        portIn.setTextColor(Tools.textColor(this));
        portIn.setTextSize(13);
        portIn.setSingleLine(true);
        portIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        portIn.setBackground(null);
        row.addView(portIn, new LinearLayout.LayoutParams(dp(50), -2));
        TextView connBtn = pillBtn(t("连接"), 0xFF0EA5E9);
        connBtn.setOnClickListener(v -> {
            if (adb.isReady()) { disconnect(); } else { doConnect(); }
        });
        row.addView(connBtn);
        connRow = row;
        card.addView(row);

        connectCard = card;
        page.addView(card, lp(-1, -2, 0, 0, 0, 0));

        // 提示行（局域网友好提示 + 多设备入口）
        LinearLayout tipRow = new LinearLayout(this);
        tipRow.setGravity(Gravity.CENTER_VERTICAL);
        hintTv = new TextView(this);
        hintTv.setText(modeHint());
        hintTv.setTextSize(10.5f);
        hintTv.setTextColor(Tools.subTextColor(this));
        tipRow.addView(hintTv, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView devBtn = pillBtn(t("设备"), 0x9922D3EE);
        devBtn.setTextSize(11);
        devBtn.setOnClickListener(v -> showDevices());
        LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(-2, -2);
        devLp.setMargins(dp(6), 0, 0, 0);
        tipRow.addView(devBtn, devLp);
        tipRowView = tipRow;
        page.addView(tipRow, lp(-1, -2, 0, 6, 0, 6));

        // 镜像区
        screenBox = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF05070A);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), 0x33FFFFFF);
        screenBox.setBackground(bg);
        screenView = new ImageView(this);
        screenView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        screenBox.addView(screenView, new FrameLayout.LayoutParams(-1, -1));
        overlayTv = new TextView(this);
        overlayTv.setText(t("连接后画面会出现在这里\n点一下＝点屏幕，拖动＝滑动，长按＝长按"));
        overlayTv.setTextSize(12);
        overlayTv.setGravity(Gravity.CENTER);
        overlayTv.setTextColor(0x66FFFFFF);
        screenBox.addView(overlayTv, new FrameLayout.LayoutParams(-1, -1));
        fpsTv = new TextView(this);
        fpsTv.setTextSize(10);
        fpsTv.setTextColor(0x88FFFFFF);
        fpsTv.setPadding(dp(8), dp(4), dp(8), dp(4));
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2);
        flp.gravity = Gravity.TOP | Gravity.END;
        screenBox.addView(fpsTv, flp);

        statusTv = new TextView(this);
        statusTv.setTextSize(10);
        statusTv.setTextColor(0xCCEAF1FB);
        statusTv.setPadding(dp(8), dp(5), dp(8), dp(5));
        GradientDrawable stBg = new GradientDrawable();
        stBg.setColor(0x7705070A);
        stBg.setCornerRadius(dp(9));
        statusTv.setBackground(stBg);
        statusTv.setVisibility(View.GONE);
        FrameLayout.LayoutParams stlp = new FrameLayout.LayoutParams(-2, -2);
        stlp.gravity = Gravity.TOP | Gravity.START;
        stlp.setMargins(dp(8), dp(8), 0, 0);
        screenBox.addView(statusTv, stlp);

        // 5.5.185：投屏全屏。横屏看对方操作时顶栏和底栏占掉太多，点这个就只剩画面；
        // 再点同一位置恢复（按钮跟着画留在右下角，不会因为隐藏了栏而找不到出口）。
        TextView fullBtn = new TextView(this);
        fullBtn.setText("⛶");
        fullBtn.setTextSize(15);
        fullBtn.setTextColor(0xE6FFFFFF);
        fullBtn.setGravity(Gravity.CENTER);
        GradientDrawable fb = new GradientDrawable();
        fb.setColor(0x8805070A);
        fb.setCornerRadius(dp(9));
        fullBtn.setBackground(fb);
        fullBtn.setPadding(dp(8), dp(2), dp(8), dp(2));
        fullBtn.setOnClickListener(v -> setFullscreen(!fullscreen));
        FrameLayout.LayoutParams fbp = new FrameLayout.LayoutParams(-2, -2);
        fbp.gravity = Gravity.BOTTOM | Gravity.END;
        fbp.setMargins(0, 0, dp(8), dp(8));
        screenBox.addView(fullBtn, fbp);
        attachTouch();
        page.addView(screenBox, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 按键行
        LinearLayout keys = new LinearLayout(this);
        keys.setGravity(Gravity.CENTER);
        String[] names = {t("◀ 返回"), t("● 主页"), t("■ 任务"), t("⏻ 电源"), t("音量+"), t("音量-")};
        int[] codes = {4, 3, 187, 26, 24, 25};
        for (int i = 0; i < names.length; i++) {
            final int code = codes[i];
            TextView t = pillBtn(names[i], 0x22FFFFFF);
            t.setTextSize(11);
            t.setOnClickListener(v -> keyAsync(code));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), 0, dp(2), 0);
            keys.addView(t, p);
        }
        page.addView(keys, lp(-1, -2, 0, 8, 0, 6));
        return page;
    }

    /** 工具页：甲壳虫同款六宫格 + 一行扩展。 */
    private LinearLayout toolsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(6), 0, 0);

        TextView sec = new TextView(this);
        sec.setText(t("快捷工具"));
        sec.setTextSize(14);
        sec.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sec.setTextColor(Tools.textColor(this));
        sec.setPadding(dp(2), dp(2), 0, dp(8));
        page.addView(sec);

        LinearLayout r1 = new LinearLayout(this);
        r1.setGravity(Gravity.CENTER);
        LinearLayout r2 = new LinearLayout(this);
        r2.setGravity(Gravity.CENTER);
        View[] tiles = {
                tile("AP", t("应用管理"), 0xFFF59E0B, v -> { if (ready()) showAppMenu(); }),
                tile("FD", t("文件管理"), 0xFF06B6D4, v -> { if (ready()) fileBrowser("/sdcard"); }),
                tile("PS", t("进程管理"), 0xFF22C55E, v -> showProcesses()),
                tile("LG", t("日志查看"), 0xFFA78BFA, v -> showLogcat()),
                tile("SC", t("投屏控制"), 0xFFF472B6, v -> showQualityMenu()),
                tile(">_", t("命令控制台"), 0xFFEF4444, v -> showTab(2))
        };
        for (int i = 0; i < tiles.length; i++) {
            LinearLayout target = i < 3 ? r1 : r2;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(4), dp(4), dp(4), dp(4));
            target.addView(tiles[i], p);
        }
        page.addView(r1, new LinearLayout.LayoutParams(-1, -2));
        page.addView(r2, new LinearLayout.LayoutParams(-1, -2));

        TextView sec2 = new TextView(this);
        sec2.setText(t("常用"));
        sec2.setTextSize(12);
        sec2.setTextColor(Tools.subTextColor(this));
        sec2.setPadding(dp(2), dp(14), 0, dp(6));
        page.addView(sec2);

        LinearLayout funcs = new LinearLayout(this);
        funcs.setGravity(Gravity.CENTER);
        TextView fileBtn = pillBtn(t("文件"), 0x33A78BFA);
        fileBtn.setOnClickListener(v -> showFileMenu());
        TextView scriptBtn = pillBtn(t("脚本"), 0x33F59E0B);
        scriptBtn.setOnClickListener(v -> showScriptMenu());
        TextView inputBtn = pillBtn(t("输入"), 0x3322D3EE);
        inputBtn.setOnClickListener(v -> showInputDialog());
        TextView qBtn = pillBtn(t("快捷"), 0x3310B981);
        qBtn.setOnClickListener(v -> showQuickMenu());
        TextView moreBtn = pillBtn(t("工具台"), 0x33F472B6);
        moreBtn.setOnClickListener(v -> showToolbox());
        recordTv = pillBtn(t("● 录制"), 0x33EF4444);
        recordTv.setOnClickListener(v -> toggleRecord());
        View[] all = {fileBtn, scriptBtn, inputBtn, qBtn, moreBtn, recordTv};
        for (View v : all) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), 0, dp(2), 0);
            funcs.addView(v, p);
        }
        page.addView(funcs, new LinearLayout.LayoutParams(-1, -2));

        // 5.5.186：接收箱独占一行，带安装包计数——拉回来的 apk 都在这儿装
        TextView inbox = pillBtn(t("接收箱 · 从对方拉回来的文件"), 0x2238BDF8);
        inbox.setTextSize(12);
        final TextView inboxRef = inbox;
        inbox.setOnClickListener(v -> startActivity(new Intent(this, RemoteInboxActivity.class)));
        page.addView(inbox, lp(-1, -2, 0, 10, 0, 0));
        inbox.post(() -> {
            try {
                String b = ApkWatch.badge(this);
                inboxRef.setText(b.isEmpty() ? t("接收箱 · 从对方拉回来的文件") : t("接收箱 · ") + b + t("，点开装"));
            } catch (Throwable ignored) {}
        });

        TextView tip = new TextView(this);
        tip.setText(t("六宫格对应：AP 装/卸/强停 · FD 浏览上传 · PS 进程强停 · LG logcat · SC 画质与码率 · >_ 直接敲 shell"));
        tip.setTextSize(10.5f);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(3), 1f);
        tip.setPadding(dp(2), dp(12), 0, 0);
        page.addView(tip);
        return page;
    }

    /** 命令页：输出 + 输入 + 快捷命令。 */
    private LinearLayout cmdPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(6), 0, 0);

        TextView sec = new TextView(this);
        sec.setText(t("命令控制台"));
        sec.setTextSize(14);
        sec.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sec.setTextColor(Tools.textColor(this));
        sec.setPadding(dp(2), dp(2), 0, dp(8));
        page.addView(sec);

        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.liquidGlassCard(this, 14));
        cmdOut = new TextView(this);
        cmdOut.setText(t("连上以后在这里敲命令，结果就打在下面。\n例如 wm size / dumpsys battery / pm list packages -3"));
        cmdOut.setTextSize(11);
        cmdOut.setTextColor(Tools.subTextColor(this));
        cmdOut.setPadding(dp(12), dp(10), dp(12), dp(10));
        cmdOut.setTextIsSelectable(true);
        cmdOut.setTypeface(android.graphics.Typeface.MONOSPACE);
        // 5.5.186：行距放开一点，长日志（dumpsys 之类）不再挤成一坨
        cmdOut.setLineSpacing(dp(1.5f), 1.06f);
        sv.addView(cmdOut, new ScrollView.LayoutParams(-1, -2));
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, 0);
        cmdIn = new EditText(this);
        cmdIn.setHint(t("adb shell 命令，如 screencap -p /sdcard/a.png"));
        cmdIn.setHintTextColor(Tools.subTextColor(this));
        cmdIn.setTextColor(Tools.textColor(this));
        cmdIn.setTextSize(12.5f);
        cmdIn.setSingleLine(true);
        cmdIn.setInputType(InputType.TYPE_CLASS_TEXT);
        cmdIn.setBackground(Tools.liquidGlassCard(this, 14));
        cmdIn.setPadding(dp(12), dp(9), dp(12), dp(9));
        cmdIn.setTypeface(android.graphics.Typeface.MONOSPACE);
        row.addView(cmdIn, new LinearLayout.LayoutParams(0, -2, 1f));
        // 5.5.185：命令历史。上一条/下一条翻最近 10 条，省得同一个 dumpsys 反复手敲。
        TextView prev = pillBtn("‹", 0x22FFFFFF);
        prev.setTextSize(14);
        prev.setOnClickListener(v -> histStep(-1));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
        pp.setMargins(dp(6), 0, 0, 0);
        row.addView(prev, pp);
        TextView next = pillBtn("›", 0x22FFFFFF);
        next.setTextSize(14);
        next.setOnClickListener(v -> histStep(1));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
        np.setMargins(dp(4), 0, 0, 0);
        row.addView(next, np);

        TextView run = pillBtn(t("执行"), 0xFF0EA5E9);
        run.setOnClickListener(v -> runShell(cmdIn.getText().toString()));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
        rp.setMargins(dp(6), 0, 0, 0);
        row.addView(run, rp);
        page.addView(row, new LinearLayout.LayoutParams(-1, -2));

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(0, dp(8), 0, dp(2));
        String[][] quick = {
                {"wm size", "wm size"},
                {t("电池"), "dumpsys battery"},
                {t("三方应用"), "pm list packages -3"},
                {t("日志"), "logcat -d -t 200"},
                {t("亮屏"), "input keyevent 224"},
                {t("熄屏"), "input keyevent 223"},
                {t("重启"), "reboot"}
        };
        for (String[] qc : quick) {
            TextView c = pillBtn(qc[0], 0x22FFFFFF);
            c.setTextSize(11);
            c.setOnClickListener(v -> {
                if (cmdIn != null) cmdIn.setText(qc[1]);
                runShell(qc[1]);
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.setMargins(dp(3), 0, dp(3), 0);
            chips.addView(c, cp);
        }
        hs.addView(chips, new android.widget.HorizontalScrollView.LayoutParams(-2, -2));
        page.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        return page;
    }

    /** 设置页：把原来散在工具台里的入口按甲壳虫的「设置」摆成一列。 */
    private LinearLayout setPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(6), 0, 0);
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        // 5.5.186：设置项按「连接 / 画面 / 自动化 / 关于」分四组，不再一条长清单
        list.addView(setGroup(t("连接")));
        list.addView(setRow(t("我的设备"), t("多台记忆 / 一键切换 / 批量下发"), v -> showDevices()));
        list.addView(setRow(t("配对二维码"), t("生成给对方扫 / 从相册识别"), v -> showPairQr()));
        list.addView(setRow(t("连接说明"), t("配对码、端口、常见连不上"), v -> showHelp()));
        list.addView(setRow(t("被控端（反向）"), t("把这台交给别人控制"), v ->
                startActivity(new Intent(this, RemoteHostActivity.class))));

        list.addView(setGroup(t("画面与手感")));
        list.addView(setRow(t("画质与码率"), t("现在：") + levelName(streamLevel), v -> showQualityMenu()));
        list.addView(setRow(t("触摸校准"), t("点偏了、滑不动时调"), v -> showTouchCalib()));
        list.addView(setRow(t("截图与录屏"), t("一键存档 / 长时间录屏"), v -> showGroupA()));

        list.addView(setGroup(t("自动化与诊断")));
        list.addView(setRow(t("自动化脚本"), t("录制回放 / 找图点击 / 定时"), v -> showScriptMenu()));
        list.addView(setRow(t("监看与体检"), t("性能、系统开关、通知、换机"), v -> showGroupD()));
        list.addView(setRow(t("接收箱"), t("拉回来的文件与安装包"), v ->
                startActivity(new Intent(this, RemoteInboxActivity.class))));

        TextView tip = new TextView(this);
        tip.setText(t("所有操作都走标准 ADB，不加无障碍、不装守护进程；断开后对方那台不会留任何东西。"));
        tip.setTextSize(10.5f);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(3), 1f);
        tip.setPadding(dp(4), dp(12), dp(4), dp(10));
        list.addView(tip);

        sv.addView(list, new ScrollView.LayoutParams(-1, -2));
        page.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        return page;
    }

    /** 5.5.186：设置页分组小标题 */
    private View setGroup(String name) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(11f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(0xFF22D3EE);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(6), dp(12), dp(6), dp(2));
        return t;
    }

    private View setRow(String title, String sub, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.setBackground(Tools.liquidGlassCard(this, 14));
        LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(-1, -2);
        lp0.setMargins(0, dp(4), 0, dp(4));
        r.setLayoutParams(lp0);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13.5f);
        t.setTextColor(Tools.textColor(this));
        col.addView(t);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(10.5f);
        s.setTextColor(Tools.subTextColor(this));
        s.setPadding(0, dp(2), 0, 0);
        col.addView(s);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(Tools.subTextColor(this));
        r.addView(arrow);
        r.setOnClickListener(click);
        return r;
    }

    /** 甲壳虫式图标块：彩色圆角方块 + 两字母代号 + 下方文字。 */
    private View tile(String tag, String label, int color, View.OnClickListener click) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(4), dp(12), dp(4), dp(10));
        box.setBackground(Tools.liquidGlassCard(this, 16));

        TextView badge = new TextView(this);
        badge.setText(tag);
        badge.setTextSize(12.5f);
        badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        badge.setTextColor(0xFFFFFFFF);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{color, shade(color, 0.62f)});
        g.setCornerRadius(dp(15));
        badge.setBackground(g);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(44), dp(44));
        box.addView(badge, bp);

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(11.5f);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(7), 0, 0);
        box.addView(t);
        // 5.5.186：按下缩到 0.95，抬手弹回——甲壳虫那种点一下有回弹的手感
        box.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start();
            } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                    || e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
            }
            return false;
        });
        box.setOnClickListener(click);
        return box;
    }

    private int shade(int c, float f) {
        int r = (int) (((c >> 16) & 0xFF) * f);
        int g = (int) (((c >> 8) & 0xFF) * f);
        int b = (int) ((c & 0xFF) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** 5.5.186：设备卡上刷新「接收箱里有 N 个安装包」。 */
    private void refreshInboxBadge() {
        if (inboxBtn == null) return;
        String b = ApkWatch.badge(this);
        if (b.isEmpty()) {
            inboxBtn.setVisibility(View.GONE);
        } else {
            inboxBtn.setText(b + t(" → 点开装"));
            inboxBtn.setVisibility(View.VISIBLE);
        }
    }

    /** 5.5.185：投屏全屏——只留画面，顶栏与底部标签一起收起。 */
    private void setFullscreen(boolean on) {
        fullscreen = on;
        if (topBar != null) topBar.setVisibility(on ? View.GONE : View.VISIBLE);
        if (tabBar != null) tabBar.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) {
            showTab(0);
            toast(t("已全屏，点画面右下角 ⛶ 恢复"));
        }
    }

    /** 切页；顶部状态与底部高亮一起换。 */
    private void showTab(int i) {
        if (pageDev == null) return;
        View[] pages = {pageDev, pageTools, pageCmd, pageSet};
        for (int k = 0; k < pages.length; k++) {
            boolean on = k == i;
            pages[k].setVisibility(on ? View.VISIBLE : View.GONE);
        }
        // 5.5.186：切页加一点淡入 + 8dp 上滑，不再硬切；只对新出现的那页做，不打断输入法
        View cur = pages[i];
        cur.setAlpha(0f);
        cur.setTranslationY(dp(8));
        cur.animate().alpha(1f).translationY(0f).setDuration(180)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        for (int k = 0; k < tabs.length; k++) {
            boolean on = k == i;
            tabs[k].setTextColor(on ? 0xFF22D3EE : Tools.subTextColor(this));
            tabs[k].setTypeface(on ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
            tabs[k].setBackground(on ? pill(0x2222D3EE, 14) : null);
            tabs[k].animate().scaleX(on ? 1.06f : 1f).scaleY(on ? 1.06f : 1f)
                    .setDuration(150).start();
        }
    }

    /** 命令页跑一条 shell，把结果追加到输出区（只保留最近 8000 字）。 */
    private void runShell(final String cmd0) {
        final String cmd = cmd0 == null ? "" : cmd0.trim();
        if (cmd.isEmpty()) return;
        if (!ready()) return;
        // 5.5.185：进历史（去重、最多 10 条），下标回到末尾
        try {
            cmdHistory.remove(cmd);
            cmdHistory.add(cmd);
            while (cmdHistory.size() > 10) cmdHistory.remove(0);
            histIdx = cmdHistory.size();
        } catch (Throwable ignored) {}
        appendCmd("$ " + cmd + "\n");
        worker.submit(() -> {
            String out;
            try {
                out = adb.exec(cmd, 15000);
            } catch (Throwable t) {
                out = t("执行异常：") + t.getClass().getSimpleName();
            }
            final String f = out == null || out.trim().isEmpty() ? t("(无输出)") : out.trim();
            ui.post(() -> appendCmd(f + "\n\n"));
        });
    }

    /** 5.5.185：历史命令上下翻；到头就停住，不绕回。 */
    private void histStep(int dir) {
        if (cmdHistory.isEmpty() || cmdIn == null) return;
        int n = cmdHistory.size();
        if (histIdx > n) histIdx = n;
        int to = histIdx + dir;
        if (to < 0) to = 0;
        if (to > n) to = n;
        histIdx = to;
        cmdIn.setText(to == n ? "" : cmdHistory.get(to));
        try { cmdIn.setSelection(cmdIn.getText().length()); } catch (Throwable ignored) {}
    }

    private void appendCmd(String s) {
        if (cmdOut == null) return;
        String old = cmdOut.getText().toString();
        // 第一次用的时候把引导语换掉
        if (old.startsWith(t("连上以后在这里敲命令"))) old = "";
        String all = old + s;
        if (all.length() > 8000) all = all.substring(all.length() - 8000);
        cmdOut.setText(all);
        if (all.length() > 0) {
            cmdOut.setTextColor(0xFFCBD5E1);
            if (cmdOut.getParent() instanceof ScrollView) {
                final ScrollView sv = (ScrollView) cmdOut.getParent();
                sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            }
        }
    }

    /** 进程管理：ps -A 取前 25 条按内存排序，点一条能强停。 */
    /**
     * 5.5.185：进程管理加了两条入口——原来只有「按内存前 25 条」，
     * 想找一个具体应用得在几百个进程里翻。现在可以先按名称过滤，或只看三方应用。
     */
    private void showProcesses() {
        if (!ready()) return;
        String[] items = {t("按内存排序（前 25 条）"), t("只找某个应用（按名称过滤）"), t("只看三方应用")};
        new AlertDialog.Builder(this)
                .setTitle(t("进程管理"))
                .setItems(items, (d, w) -> {
                    if (w == 0) loadProcesses("", false);
                    else if (w == 1) askProcessFilter();
                    else loadProcesses("", true);
                }).show();
    }

    private void askProcessFilter() {
        EditText et = new EditText(this);
        et.setHint(t("包名或进程名的一部分，如 wechat"));
        et.setTextColor(Tools.textColor(this));
        et.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(t("按名称过滤"))
                .setView(et)
                .setPositiveButton(t("查"), (d, w) -> loadProcesses(et.getText().toString().trim(), false))
                .setNegativeButton(t("取消"), null).show();
    }

    private void loadProcesses(final String filter, final boolean thirdParty) {
        toast(t("正在读进程…"));
        worker.submit(() -> {
            final String cmd;
            if (thirdParty) {
                // 三方应用的 uid 都在 10000 以上，系统应用是 1000/1001 那一档
                cmd = "ps -A -o PID,RES,NAME,UID | awk '$4>=10000' | head -40";
            } else if (filter == null || filter.isEmpty()) {
                cmd = "ps -A -o PID,RES,NAME | head -40";
            } else {
                cmd = "ps -A -o PID,RES,NAME | grep -i '" + filter.replace("'", "") + "' | head -40";
            }
            String out = adb.exec(cmd, 15000);
            final String raw = out == null ? "" : out;
            ui.post(() -> {
                List<String> rows = new ArrayList<>();
                final List<String> names = new ArrayList<>();
                for (String line : raw.split("\n")) {
                    String s = line.trim();
                    if (s.isEmpty() || s.startsWith("PID")) continue;
                    String[] p = s.split("\\s+");
                    if (p.length < 3) continue;
                    String name = thirdParty ? p[2] : p[p.length - 1];
                    String res = p[1];
                    try {
                        long kb = Long.parseLong(res);
                        rows.add(String.format("%8s KB  %s", kb, name));
                    } catch (Throwable t) {
                        rows.add(s);
                    }
                    names.add(name);
                    if (rows.size() >= 25) break;
                }
                if (rows.isEmpty()) {
                    toast(filter.isEmpty() ? t("没读到进程，可能被系统限制") : t("没找到匹配「") + filter + t("」的进程"));
                    return;
                }
                String[] arr = rows.toArray(new String[0]);
                new AlertDialog.Builder(this)
                        .setTitle(t("进程 · 点一条强停"))
                        .setItems(arr, (d, w) -> {
                            final String nm = names.get(w);
                            new AlertDialog.Builder(this)
                                    .setTitle(t("强停 ") + nm + "？")
                                    .setMessage(t("会执行 am force-stop ") + nm + t("。对方那台这个应用立刻退到后台，未保存的内容会丢。"))
                                    .setPositiveButton(t("强停"), (d2, w2) -> worker.submit(() -> {
                                        adb.exec("am force-stop " + nm, 8000);
                                        ui.post(() -> toast(t("已强停 ") + nm));
                                    }))
                                    .setNegativeButton(t("算了"), null).show();
                        })
                        .setNegativeButton(t("关闭"), null)
                        .show();
            });
        });
    }

    /** 日志查看：先挑级别，再拉最近 200 行丢进命令页。 */
    private void showLogcat() {
        if (!ready()) return;
        final String[] names = {t("全部（V 及以上）"), t("只看错误 E"), t("只看警告 W 及以上"), t("只看信息 I 及以上"), t("只看调试 D 及以上")};
        final String[] tags = {"", "*:E", "*:W", "*:I", "*:D"};
        new AlertDialog.Builder(this)
                .setTitle(t("日志级别"))
                .setItems(names, (d, w) -> {
                    showTab(2);
                    final String tag = tags[w];
                    final String cmd = "logcat -d -t 200 -v brief" + (tag.isEmpty() ? "" : " " + tag);
                    appendCmd("$ " + cmd + "\n");
                    worker.submit(() -> {
                        String out = adb.exec(cmd, 20000);
                        final String f = out == null || out.trim().isEmpty() ? t("(没有日志输出)") : out.trim();
                        ui.post(() -> appendCmd(f + "\n\n"));
                    });
                }).show();
    }

    private LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private GradientDrawable pill(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), 0x22FFFFFF);
        return g;
    }

    private TextView pillBtn(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(9), dp(10), dp(9));
        t.setBackground(pill(color, 14));
        return t;
    }

    private int dp(float v) { return Tools.dp(this, v); }

    private void toast(String s) {
        ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    // ================= 连接 =================

    private void doConnect() {
        String host = hostIn.getText().toString().trim();
        String ps = portIn.getText().toString().trim();
        if (host.isEmpty()) { toast(t("先填对方 IP")); return; }
        int port;
        try { port = Integer.parseInt(ps.isEmpty() ? "5555" : ps); } catch (Throwable t) { port = 5555; }
        getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("host", host).putString("port", String.valueOf(port)).apply();
        setState(t("连接中…"), 0x33F59E0B);
        hintTv.setText(t("正在连接 ") + host + ":" + port + " …");
        // USB：127.0.0.1 走 adb forward 由外部提供；这里直接按 IP
        final int fport = port;
        adb.connect(this, host, fport, (state, msg) -> ui.post(() -> {
            if ("ready".equals(state)) {
                setState(t("已连接"), 0x3310B981);
                collapsePanel(true);
                keepAlive(true);
                failStreak = 0;
                try {
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(hostIn.getWindowToken(), 0);
                    hostIn.clearFocus();
                    portIn.clearFocus();
                } catch (Throwable ignored) {}
                overlayTv.setText(t("正在取第一帧…"));
                startMirror();
                queryDevice();
                startStatus();
                openInputChannel(hostIn.getText().toString().trim(), fport);
            } else if ("auth".equals(state)) {
                setState(t("待授权"), 0x33F59E0B);
                hintTv.setText(msg);
                showAuthTip();
            } else if ("connecting".equals(state)) {
                hintTv.setText(msg);
            } else {
                setState(t("未连接"), 0x33EF4444);
                hintTv.setText(msg);
                stopMirror();
            }
        }));
    }

    /** 输入单独一条连接：不再排在投屏取帧后面，点一下 30~50ms 到。 */
    private void openInputChannel(String host, int port) {
        inputAdb.connect(this, host, port, (state, msg) -> {
            if ("ready".equals(state)) {
                new Thread(() -> inputAdb.startFeeder(), "feeder").start();
            }
        });
    }

    private void sendInput(String cmd) {
        if (inputAdb.hasFeeder()) {
            inputAdb.feed(cmd);
        } else if (inputAdb.isReady()) {
            worker.submit(() -> inputAdb.exec(cmd, 6000));
        } else {
            worker.submit(() -> adb.exec(cmd, 6000));
        }
    }

    private boolean authTipShown = false;

    private void showAuthTip() {
        if (authTipShown) return;
        authTipShown = true;
        new AlertDialog.Builder(this)
                .setTitle(t("去那台手机上点「允许」"))
                .setMessage(t("第一次连接时，被控手机屏幕会弹「允许 USB 调试吗？」\n\n")
                        + t("· 勾选「始终允许」再点允许，下次就不用再弹\n")
                        + t("· 如果一直没弹窗：把开发者选项里的「撤销 USB 调试授权」点一下，再重连\n")
                        + t("· 无线调试（Android 11+）需要在那台机上「使用配对码配对」，配对端口不是 5555"))
                .setPositiveButton(t("知道了"), null)
                .show();
    }

    private void disconnect() {
        keepAlive(false);
        collapsePanel(false);
        overlayTv.setText(t("已断开。改地址或换台手机再连。"));
        overlayTv.setVisibility(View.VISIBLE);
        if (surfaceView != null) surfaceView.setVisibility(View.GONE);
        fpsTv.setText("");
        stopStatus();
        resetView();
        stopMirror();
        inputAdb.close();
        adb.close();
        setState(t("未连接"), 0x33EF4444);
    }

    private void setState(String s, int color) {
        stateTv.setText(s);
        stateTv.setBackground(pill(color, 20));
        // 5.5.184：设备卡上的状态点跟着顶栏一起变，绿＝连上，黄＝等授权/连接中，灰＝未连
        if (devDot != null) {
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(isConnectedText(s) ? 0xFF22C55E
                    : isPendingText(s) ? 0xFFF59E0B : 0xFF64748B);
            devDot.setBackground(dg);
        }
        if (devChip != null) {
            String host = hostIn == null ? "" : hostIn.getText().toString().trim();
            String port = portIn == null ? "5555" : portIn.getText().toString().trim();
            if (isConnectedText(s)) {
                devChip.setText(t("已连接 · ") + (mode == 3 ? t("数据线") : t("WiFi 无线调试")));
            } else if (host.isEmpty()) {
                devChip.setText(s + t(" · 填地址后点连接"));
            } else {
                devChip.setText(s + " · " + host + ":" + (port.isEmpty() ? "5555" : port));
            }
        }
    }

    private void queryDevice() {
        worker.submit(() -> {
            String size = adb.exec("wm size");
            String model = adb.exec("getprop ro.product.model");
            String rel = adb.exec("getprop ro.build.version.release");
            String ram = adb.exec("cat /proc/meminfo | head -1");
            parseSize(size);
            String battery = adb.exec("dumpsys battery | grep level");
            final String fModel = model == null ? "" : model.trim();
            final String fSize = size == null ? "" : size.replace("\n", " ").replace("Physical size:", "").replace("Override size:", "").trim();
            final String fRel = rel == null ? "" : rel.trim();
            final String fBat = battery == null ? "" : battery.replace("level:", "").trim();
            final String fRam = ramText(ram);
            ui.post(() -> {
                hintTv.setText(t("设备：") + fModel + " · " + fSize
                        + (fBat.isEmpty() ? "" : t(" · 电量 ") + fBat + "%"));
                // 5.5.184：甲壳虫式设备卡——型号一行、系统/分辨率/内存一行
                if (devName != null) devName.setText(fModel.isEmpty() ? t("已连接的设备") : fModel);
                if (devMeta != null) {
                    StringBuilder sb = new StringBuilder();
                    if (!fRel.isEmpty()) sb.append("Android ").append(fRel);
                    if (!fSize.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(fSize);
                    if (!fRam.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(fRam);
                    if (!fBat.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(t("电量 ")).append(fBat).append("%");
                    devMeta.setText(sb.toString());
                }
            });
        });
    }

    /** meminfo 第一行是总内存，换算成人看的 GB。 */
    private String ramText(String meminfo) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("MemTotal:\\s*(\\d+)\\s*kB").matcher(meminfo == null ? "" : meminfo);
            if (m.find()) {
                long kb = Long.parseLong(m.group(1));
                double gb = kb / 1024.0 / 1024.0;
                return gb >= 1 ? String.format("%.1f GB", gb) : (kb / 1024) + " MB";
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void parseSize(String out) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(Override|Physical) size:\\s*(\\d+)x(\\d+)").matcher(out == null ? "" : out);
            int ox = 0, oy = 0, px = 0, py = 0;
            while (m.find()) {
                int w = Integer.parseInt(m.group(2)), h = Integer.parseInt(m.group(3));
                if ("Override".equals(m.group(1))) { ox = w; oy = h; } else { px = w; py = h; }
            }
            int w = ox > 0 ? ox : px, h = ox > 0 ? oy : py;
            if (w > 0 && h > 0) { physW = w; physH = h; devW = w; devH = h; }
        } catch (Throwable ignored) {}
    }

    // ================= 局域网扫描 =================

    private void scanLan() {
        setState(t("扫描中…"), 0x33F59E0B);
        hintTv.setText(t("正在扫本网段 5555 端口…"));
        worker.submit(() -> {
            List<String> found = new ArrayList<>();
            try {
                String self = localIp();
                String prefix = self.substring(0, self.lastIndexOf('.') + 1);
                List<Thread> ts = new ArrayList<>();
                for (int i = 1; i <= 254; i++) {
                    final String ip = prefix + i;
                    Thread t = new Thread(() -> {
                        try (Socket s = new Socket()) {
                            s.connect(new InetSocketAddress(ip, 5555), 260);
                            synchronized (found) { found.add(ip); }
                        } catch (Throwable ignored) {}
                    });
                    t.start();
                    ts.add(t);
                }
                for (Thread t : ts) t.join(1200);
            } catch (Throwable ignored) {}
            ui.post(() -> {
                setState(t("未连接"), 0x33EF4444);
                if (found.isEmpty()) {
                    hintTv.setText(t("没扫到。确认对方开了「无线调试（网络端口 5555）」并和本机同 Wi-Fi，或直接插 USB"));
                    return;
                }
                String[] arr = found.toArray(new String[0]);
                hintTv.setText(t("扫到 ") + arr.length + t(" 台，点选一台连接"));
                new AlertDialog.Builder(this)
                        .setTitle(t("发现设备"))
                        .setItems(arr, (d, which) -> {
                            hostIn.setText(arr[which]);
                            portIn.setText("5555");
                            doConnect();
                        }).show();
            });
        });
    }

    private String localIp() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip != 0) {
                return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
            }
        } catch (Throwable ignored) {}
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!a.isLoopbackAddress() && a.getHostAddress() != null && a.getHostAddress().indexOf(':') < 0) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "192.168.1.1";
    }

    // ================= 投屏 =================

    private void startMirror() {
        if (mirroring) return;
        if (!adb.isReady()) return;
        // 换画面层（串流 ↔ 截图）先把缩放复位，免得上一次的变换留在新层上
        viewS = 1f; viewTx = 0f; viewTy = 0f;
        mirroring = true;
        frames = 0;
        fpsT0 = System.currentTimeMillis();
        if (useStream) startVideo(); else startPng();
    }

    /** 视频流：对方跑 screenrecord 吐 H.264，这边硬解到 Surface，帧率比逐帧高一个量级。 */
    private void startVideo() {
        streaming = true;
        streamFirstFrame = false;
        if (surfaceView == null) {
            surfaceView = new android.view.SurfaceView(this);
            screenBox.addView(surfaceView, 0, fitParams(devW, devH));
            surfaceView.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
                @Override public void surfaceCreated(android.view.SurfaceHolder h) {
                    beginStream(h.getSurface());
                }
                @Override public void surfaceChanged(android.view.SurfaceHolder h, int fmt, int w, int hh) {
                    if (vstream == null) beginStream(h.getSurface());
                }
                @Override public void surfaceDestroyed(android.view.SurfaceHolder h) {}
            });
            surfaceView.post(() -> {
                if (surfaceView != null) surfaceView.setLayoutParams(fitParams(devW, devH));
                beginStream(surfaceView.getHolder().getSurface());
            });
        } else {
            surfaceView.setVisibility(View.VISIBLE);
            beginStream(surfaceView.getHolder().getSurface());
        }
        attachTouch();
        screenView.setVisibility(View.GONE);
        overlayTv.setText(t("正在建立视频流…"));
        overlayTv.setVisibility(View.VISIBLE);
        ui.postDelayed(() -> {
            if (streaming && !streamFirstFrame) {
                toast(t("这台没配合视频流，自动换成逐帧模式"));
                switchToPng();
            }
        }, 5000);
    }

    /** 画面区域按真实比例居中，缩放档位在这里生效。 */
    private FrameLayout.LayoutParams fitParams(int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -1);
        p.gravity = Gravity.CENTER;
        int bw = screenBox.getWidth(), bh = screenBox.getHeight();
        if (w > 0 && h > 0 && bw > 0 && bh > 0) {
            float s = zoomMode == 0 ? Math.min(bw / (float) w, bh / (float) h)
                    : zoomMode == 1 ? Math.max(bw / (float) w, bh / (float) h) : 1f;
            p.width = Math.max(1, Math.round(w * s));
            p.height = Math.max(1, Math.round(h * s));
        }
        return p;
    }

    private void beginStream(android.view.Surface s) {
        if (!streaming || vstream != null || s == null || !s.isValid()) return;
        final int bitrate = streamBitrate();
        vstream = new RemoteStream(adb, s, devW, devH, new RemoteStream.Cb() {
            @Override public void onFirstFrame(int w, int h) {
                ui.post(() -> {
                    streamFirstFrame = true;
                    vidW = w; vidH = h;
                    overlayTv.setVisibility(View.GONE);
                    if (surfaceView != null) surfaceView.setLayoutParams(fitParams(w, h));
                    setState(t("已连接 · 视频流"), 0x3310B981);
                });
            }
            @Override public void onStopped(String why) {
                ui.post(() -> {
                    if (!streaming) return;
                    streaming = false;
                    releaseStream();
                    toast(t("视频流断了：") + why);
                    switchToPng();
                });
            }
            @Override public void onStats(final float fps, final int kbps) {
                ui.post(() -> {
                    fpsTv.setText(String.format(t("%.0f fps · %d kbps · 视频流 · %s"),
                            fps, kbps, levelName(streamLevel)));
                    // 弱网自降：连续三拍 fps 个位数且码率上不去，说明链路撑不住当前档位
                    if (fps < 10 && kbps < 900) slowTicks++;
                    else slowTicks = 0;
                    if (slowTicks >= 3 && streamLevel > 0) {
                        slowTicks = 0;
                        streamLevel--;
                        toast(t("网速跟不上，自动降到") + levelName(streamLevel));
                        ui.postDelayed(RemoteControlActivity.this::reopenStream, 400);
                    }
                });
            }
        });
        vstream.start(bitrate);
    }

    private int streamBitrate() {
        switch (streamLevel) {
            case 3: return 6000;
            case 2: return 4000;
            case 1: return 2500;
            default: return 1500;
        }
    }

    private String levelName(int lv) {
        if (lv >= 3) return t("高清档");
        if (lv == 2) return t("标准档");
        if (lv == 1) return t("省流档");
        return t("低延迟档");
    }

    /** 换档 = 停掉旧流再按新码率重开，不重新握手 ADB */
    private void reopenStream() {
        if (!streaming || surfaceView == null) return;
        releaseStream();
        ui.postDelayed(() -> {
            if (streaming && surfaceView != null) {
                beginStream(surfaceView.getHolder().getSurface());
            }
        }, 300);
    }

    private void releaseStream() {
        RemoteStream v = vstream;
        vstream = null;
        if (v != null) { try { v.stop(); } catch (Throwable ignored) {} }
    }

    /** 回退逐帧模式（兼容旧设备，画面变慢但一定能出图）。 */
    private void switchToPng() {
        streaming = false;
        streamFirstFrame = false;
        releaseStream();
        useStream = false;
        if (surfaceView != null) surfaceView.setVisibility(View.GONE);
        screenView.setVisibility(View.VISIBLE);
        getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("stream", false).apply();
        if (mirroring) startPng(); else { overlayTv.setVisibility(View.VISIBLE); overlayTv.setText(t("已断开")); }
    }

    /** 逐帧模式：一帧 PNG 一张图，兼容性最好。 */
    private void startPng() {
        if (mirrorThread != null) return;
        frames = 0;
        fpsT0 = System.currentTimeMillis();
        mirrorThread = new Thread(() -> {
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sampleSize;
            while (mirroring && adb.isReady()) {
                long t0 = System.currentTimeMillis();
                byte[] png = adb.screencap();
                if (png != null) {
                    Bitmap bmp = null;
                    try { bmp = BitmapFactory.decodeByteArray(png, 0, png.length, opt); } catch (Throwable ignored) {}
                    if (bmp != null) {
                        lastPng = png;
                        if (devW <= 0) { devW = bmp.getWidth(); devH = bmp.getHeight(); }
                        final Bitmap fb = bmp;
                        frames++;
                        long now = System.currentTimeMillis();
                        final long spent = now - fpsT0;
                        ui.post(() -> {
                            lastBmp = fb;
                            screenView.setImageBitmap(fb);
                            if (overlayTv.getVisibility() == View.VISIBLE) overlayTv.setVisibility(View.GONE);
                            if (spent > 1500) {
                                fpsTv.setText(String.format(t("%.1f fps · %dx%d · 逐帧"), frames * 1000f / spent, devW, devH));
                                frames = 0;
                                fpsT0 = System.currentTimeMillis();
                            }
                        });
                    }
                }
                if (png == null) {
                    if (++failStreak >= 8) {
                        failStreak = 0;
                        if (mirroring) autoReconnect();
                    }
                } else {
                    failStreak = 0;
                }
                long cost = System.currentTimeMillis() - t0;
                long sleep = Math.max(20, intervalMs - cost);
                try { Thread.sleep(sleep); } catch (InterruptedException e) { break; }
            }
            mirrorThread = null;
        }, "mirror");
        mirrorThread.start();
    }

    /** 取帧连续失败就自己重连一次，最多连三轮，连不上就退回连接栏让用户改地址。 */
    private void autoReconnect() {
        if (reconnecting) return;
        reconnecting = true;
        final String host = hostIn.getText().toString().trim();
        final int port = Integer.parseInt(portIn.getText().toString().trim().isEmpty()
                ? "5555" : portIn.getText().toString().trim());
        ui.post(() -> setState(t("重连中…"), 0x33F59E0B));
        new Thread(() -> {
            boolean ok = false;
            for (int i = 0; i < 3 && !ok; i++) {
                try {
                    inputAdb.close();
                    adb.close();
                    final boolean[] done = {false};
                    adb.connect(this, host, port, (state, msg) -> { if ("ready".equals(state)) done[0] = true; });
                    for (int w = 0; w < 40 && !done[0]; w++) Thread.sleep(100);
                    ok = done[0];
                } catch (Throwable ignored) {}
            }
            final boolean good = ok;
            ui.post(() -> {
                reconnecting = false;
                if (good) {
                    setState(t("已连接"), 0x3310B981);
                    openInputChannel(host, port);
                    if (!mirroring) startMirror();
                    else { if (useStream) startVideo(); else startPng(); }
                } else {
                    mirroring = false;
                    keepAlive(false);
                    collapsePanel(false);
                    overlayTv.setText(t("连接断了，重连三次没成功。\n换地址或让对方重新开一次调试再连。"));
                    overlayTv.setVisibility(View.VISIBLE);
                    setState(t("已断开"), 0x33EF4444);
                }
            });
        }, "reconnect").start();
    }

    private void stopMirror() {
        viewS = 1f; viewTx = 0f; viewTy = 0f;
        mirroring = false;
        streaming = false;
        streamFirstFrame = false;
        releaseStream();
        if (mirrorThread != null) mirrorThread.interrupt();
        mirrorThread = null;
        ui.post(() -> {
            screenView.setImageDrawable(null);
            fpsTv.setText("");
            overlayTv.setVisibility(View.VISIBLE);
            applyViewTransform();
        });
    }

    private void showQuality() {
        new AlertDialog.Builder(this)
                .setTitle(t("缩放"))
                .setSingleChoiceItems(new String[]{t("适应屏宽（推荐）"), t("填满裁切（看细节）"), t("原尺寸 1:1")}, zoomMode,
                        (d, w) -> {
                            zoomMode = w;
                            applyZoom();
                            d.dismiss();
                            ui.postDelayed(this::showQualityMenu, 180);
                        }).show();
    }

    private void applyZoom() {
        screenView.setScaleType(zoomMode == 0 ? ImageView.ScaleType.FIT_CENTER
                : zoomMode == 1 ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.CENTER);
        if (surfaceView != null && vidW > 0) surfaceView.setLayoutParams(fitParams(vidW, vidH));
    }

    private void showQualityMenu() {
        final String[] names = {t("视频流 · 高清（6 Mbps，推荐）"), t("视频流 · 标准（4 Mbps）"),
                t("视频流 · 省流（2.5 Mbps）"), t("视频流 · 低延迟（1.5 Mbps，卡的时候用）"),
                t("逐帧兼容（老设备 / 视频流不出画时才用）")};
        int checked;
        if (!useStream) checked = 4;
        else checked = 3 - Math.max(0, Math.min(3, streamLevel));
        new AlertDialog.Builder(this)
                .setTitle(t("画面（弱网会自动往下掉档）"))
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    if (which == 0) { useStream = true; intervalMs = 180; streamLevel = 3; }
                    else if (which == 1) { useStream = true; intervalMs = 280; streamLevel = 2; }
                    else if (which == 2) { useStream = true; intervalMs = 460; streamLevel = 1; }
                    else if (which == 3) { useStream = true; intervalMs = 520; streamLevel = 0; }
                    else { useStream = false; sampleSize = 1; }
                    slowTicks = 0;
                    getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                            .putBoolean("stream", useStream)
                            .putInt("interval", intervalMs).putInt("sample", sampleSize)
                            .putInt("stream_level", streamLevel).apply();
                    d.dismiss();
                    if (mirroring) {
                        stopMirror();
                        ui.postDelayed(this::startMirror, 300);
                    }
                }).show();
    }

    // ================= 触摸 → 注入 =================

    private float downX, downY;
    private long downT;

    private void attachTouch() {
        if (screenBox == null) return;
        screenBox.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); downT = System.currentTimeMillis();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    // 手势被父容器接管：复位按下点，避免下一次点击按旧坐标算位移
                    pinching = false;
                    downX = -1; downY = -1; downT = 0;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN: {
                    downX = -1; downY = -1; downT = 0;
                    if (e.getPointerCount() >= 2) {
                        View layer = mirrorLayer();
                        if (layer != null) {
                            pinching = true;
                            pinchD0 = Math.max(1f, pointerDist(e));
                            pinchMX0 = (e.getX(0) + e.getX(1)) / 2f;
                            pinchMY0 = (e.getY(0) + e.getY(1)) / 2f;
                            pinchS0 = viewS; pinchTx0 = viewTx; pinchTy0 = viewTy;
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!pinching || e.getPointerCount() < 2) return true;
                    View layer = mirrorLayer();
                    if (layer == null) { pinching = false; return true; }
                    float d = Math.max(1f, pointerDist(e));
                    float mx = (e.getX(0) + e.getX(1)) / 2f;
                    float my = (e.getY(0) + e.getY(1)) / 2f;
                    float ns = Math.max(1f, Math.min(4f, pinchS0 * d / pinchD0));
                    // 以按下时的中点为锚：那一点在图上原地不动，两指再带着走
                    float left = layer.getLeft(), top = layer.getTop();
                    float px = layer.getWidth() / 2f, py = layer.getHeight() / 2f;
                    float ux = px + (pinchMX0 - left - pinchTx0 - px) / pinchS0;
                    float uy = py + (pinchMY0 - top - pinchTy0 - py) / pinchS0;
                    viewS = ns;
                    viewTx = mx - left - px - ns * (ux - px);
                    viewTy = my - top - py - ns * (uy - py);
                    clampViewPan();
                    applyViewTransform();
                    return true;
                }
                case MotionEvent.ACTION_POINTER_UP: {
                    if (e.getPointerCount() <= 2) {
                        pinching = false;
                        downX = -1; downY = -1; downT = 0;
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (pinching) { pinching = false; return true; }
                    if (downX < 0 || downT <= 0) return true;
                    float ux = e.getX(), uy = e.getY();
                    long dt = System.currentTimeMillis() - downT;
                    if (calibKey != null) {
                        int[] cp = mapToDevice(ux, uy);
                        if (cp == null) { toast(t("画面还没出来，等出来再点")); return true; }
                        saveCalib(calibKey, cp[0] / (float) Math.max(1, devW), cp[1] / (float) Math.max(1, devH));
                        return true;
                    }
                    int[] a = mapToDevice(downX, downY);
                    int[] b2 = mapToDevice(ux, uy);
                    if (a == null || b2 == null) {
                        if (lastBmp == null && !streaming) toast(t("还没画面"));
                        return true;
                    }
                    float dist = (float) Math.hypot(ux - downX, uy - downY);
                    if (dist < dp(9)) {
                        flashAt(ux, uy);
                        if (dt >= 520) {
                            injectSwipe(a[0], a[1], a[0], a[1], (int) Math.min(2000, dt), true);
                        } else {
                            injectTap(a[0], a[1], true);
                        }
                    } else {
                        int dur = (int) Math.max(120, Math.min(1400, dt));
                        injectSwipe(a[0], a[1], b2[0], b2[1], dur, true);
                    }
                    return true;
                }
            }
            return true;
        });
    }

    private float pointerDist(MotionEvent e) {
        if (e.getPointerCount() < 2) return 1f;
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    /** 当前画面层：串流时是 SurfaceView，截图时是 ImageView。 */
    private View mirrorLayer() {
        if (streaming && surfaceView != null) return surfaceView;
        return screenView;
    }

    /** 屏幕坐标 → 未缩放时的画面层坐标。没缩放时原样返回。 */
    private float[] unmapBox(float vx, float vy) {
        if (viewS == 1f && viewTx == 0f && viewTy == 0f) return new float[]{vx, vy};
        View v = mirrorLayer();
        if (v == null) return new float[]{vx, vy};
        float left = v.getLeft(), top = v.getTop();
        float px = v.getWidth() / 2f, py = v.getHeight() / 2f;
        float ux = px + (vx - left - viewTx - px) / viewS;
        float uy = py + (vy - top - viewTy - py) / viewS;
        return new float[]{left + ux, top + uy};
    }

    private void applyViewTransform() {
        View v = mirrorLayer();
        if (v == null) return;
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(v.getHeight() / 2f);
        v.setScaleX(viewS);
        v.setScaleY(viewS);
        v.setTranslationX(viewTx);
        v.setTranslationY(viewTy);
    }

    /** 放大后别把画面拖出框：边缘停在框边就停手。 */
    private void clampViewPan() {
        View v = mirrorLayer();
        if (v == null || screenBox == null) return;
        float bw = screenBox.getWidth(), bh = screenBox.getHeight();
        float w = v.getWidth(), h = v.getHeight();
        if (bw <= 0 || bh <= 0 || w <= 0 || h <= 0) return;
        float left = v.getLeft(), top = v.getTop();
        float minX = bw - left - w * (1 + viewS) / 2f, maxX = (viewS - 1) * w / 2f - left;
        float minY = bh - top - h * (1 + viewS) / 2f, maxY = (viewS - 1) * h / 2f - top;
        viewTx = minX > maxX ? 0f : Math.max(minX, Math.min(maxX, viewTx));
        viewTy = minY > maxY ? 0f : Math.max(minY, Math.min(maxY, viewTy));
    }

    private void resetView() {
        viewS = 1f;
        viewTx = 0f;
        viewTy = 0f;
        applyViewTransform();
        toast(t("画面已复位 1×"));
    }

    // ================= 设备状态条 =================

    private void startStatus() {
        ui.removeCallbacks(statusTick);
        ui.post(statusTick);
    }

    private void stopStatus() {
        ui.removeCallbacks(statusTick);
        if (statusTv != null) statusTv.setVisibility(View.GONE);
    }

    private void refreshStatus() {
        if (statusTv == null) return;
        if (!adb.isReady()) { statusTv.setVisibility(View.GONE); return; }
        worker.submit(() -> {
            final RemoteStatus.Info inf = RemoteStatus.read(adb);
            ui.post(() -> {
                if (statusTv == null) return;
                String s = inf.line();
                if (s.isEmpty()) { statusTv.setVisibility(View.GONE); return; }
                statusTv.setText(s);
                statusTv.setVisibility(View.VISIBLE);
            });
        });
    }

    // ================= 快捷指令面板 =================

    private void showQuickMenu() {
        final String[] items = {
                t("锁屏 / 唤醒（电源键）"), t("回桌面"), t("返回键"), t("最近任务"),
                t("截屏（存到对方 /sdcard）"), t("音量 +"), t("音量 -"), t("静音切换"),
                t("亮度 30%"), t("亮度 70%"), t("亮度 100%"), t("自动旋转 开/关"),
                t("把本机剪贴板打进对方"), t("画面复位 1×"), t("画质设置")
        };
        new AlertDialog.Builder(this)
                .setTitle(t("快捷指令"))
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: keyAsync(26); break;
                        case 1: keyAsync(3); break;
                        case 2: keyAsync(4); break;
                        case 3: keyAsync(187); break;
                        case 4: quickScreenshot(); break;
                        case 5: keyAsync(24); break;
                        case 6: keyAsync(25); break;
                        case 7: keyAsync(164); break;
                        case 8: setBrightness(76); break;
                        case 9: setBrightness(178); break;
                        case 10: setBrightness(255); break;
                        case 11: toggleAutoRotate(); break;
                        case 12: pasteClipboardToDevice(); break;
                        case 13: resetView(); break;
                        case 14: showQuality(); break;
                    }
                })
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    private void setBrightness(int v) {
        // 先切手动亮度，否则自动亮度会立刻把值改回去
        sendInput("settings put system screen_brightness_mode 0; settings put system screen_brightness " + v);
        toast(t("亮度已设为 ") + Math.round(v * 100f / 255f) + "%");
    }

    private void toggleAutoRotate() {
        worker.submit(() -> {
            String cur = adb.exec("settings get system accelerometer_rotation", 6000);
            String nv = "1".equals(cur == null ? "" : cur.trim()) ? "0" : "1";
            adb.exec("settings put system accelerometer_rotation " + nv, 6000);
            toast(t("自动旋转：") + ("1".equals(nv) ? t("开") : t("关")));
        });
    }

    private void quickScreenshot() {
        final String p = "/sdcard/ik_shot_" + (System.currentTimeMillis() / 1000L) + ".png";
        worker.submit(() -> {
            adb.exec("screencap -p " + p, 20000);
            String ls = adb.exec("ls -l " + p, 8000);
            boolean ok = ls != null && ls.contains(p);
            toast(ok ? t("截屏已存：") + p : t("截屏失败，被控端可能没写权限"));
        });
    }

    private void pasteClipboardToDevice() {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            CharSequence cs = cm == null ? null : cm.getText();
            String s = cs == null ? "" : cs.toString().trim();
            if (s.isEmpty()) { toast(t("本机剪贴板是空的")); return; }
            boolean cut = s.length() > 900;
            if (cut) s = s.substring(0, 900);
            final String txt = s.replace("'", "").replace("\"", "").replace(" ", "%s");
            sendInput("input text '" + txt + "'");
            if (recording) addEvent("text", 0, 0, 0, 0, 0, s);
            toast((cut ? t("太长，只发前 900 字") : t("已发 ") + s.length() + t(" 个字符"))
                    + t("（中文请用对方输入法粘贴）"));
        } catch (Throwable t) {
            toast(t("剪贴板读不到：") + t.getMessage());
        }
    }

    /** 点下去的地方闪一下，手上反馈不用等画面回来。 */
    private void flashAt(float x, float y) {
        try {
            screenView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            final View dot = new View(this);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(0x55FFFFFF);
            dot.setBackground(g);
            int size = dp(26);
            FrameLayout.LayoutParams lp2 = new FrameLayout.LayoutParams(size, size);
            lp2.leftMargin = (int) (x - size / 2f);
            lp2.topMargin = (int) (y - size / 2f);
            screenBox.addView(dot, lp2);
            dot.animate().alpha(0f).scaleX(1.6f).scaleY(1.6f).setDuration(UiMotion.PRESS).setInterpolator(UiMotion.EASE_OUT)
                    .withEndAction(() -> screenBox.removeView(dot)).start();
        } catch (Throwable ignored) {}
    }

    private int[] mapToDevice(float vx, float vy) {
        float[] uv = unmapBox(vx, vy);
        vx = uv[0];
        vy = uv[1];
        int tw = devW > 0 ? devW : vidW, th = devH > 0 ? devH : vidH;
        if (tw <= 0 || th <= 0) return null;
        if (streaming && surfaceView != null && vidW > 0) {
            float w = surfaceView.getWidth(), h = surfaceView.getHeight();
            if (w <= 0 || h <= 0) return null;
            float bx = (vx - surfaceView.getLeft()) / w, by = (vy - surfaceView.getTop()) / h;
            if (bx < 0 || by < 0 || bx > 1 || by > 1) return null;
            return fixPoint((int) (bx * tw), (int) (by * th), tw, th);
        }
        if (lastBmp == null || screenView.getWidth() == 0) return null;
        float bw = lastBmp.getWidth(), bh = lastBmp.getHeight();
        float vw = screenView.getWidth(), vh = screenView.getHeight();
        float scale = zoomMode == 0 ? Math.min(vw / bw, vh / bh)
                : zoomMode == 1 ? Math.max(vw / bw, vh / bh) : 1f;
        float ox = (vw - bw * scale) / 2f, oy = (vh - bh * scale) / 2f;
        float bx = (vx - ox) / scale, by = (vy - oy) / scale;
        if (bx < 0 || by < 0 || bx > bw || by > bh) return null;
        int px = (int) (bx * tw / bw);
        int py = (int) (by * th / bh);
        return fixPoint(px, py, tw, th);
    }

    /**
     * 触摸四角校准的落地：以画面中心为原点做比例缩放，再叠一个整体偏移。
     * 默认 sx=sy=1、dx=dy=0 时结果和原来完全一致。
     */
    private int[] fixPoint(int x, int y, int tw, int th) {
        if (calSx == 1f && calSy == 1f && calDx == 0f && calDy == 0f) {
            return new int[]{Math.max(0, Math.min(tw - 1, x)), Math.max(0, Math.min(th - 1, y))};
        }
        float cx = tw / 2f, cy = th / 2f;
        int nx = Math.round((x - cx) * calSx + cx + calDx);
        int ny = Math.round((y - cy) * calSy + cy + calDy);
        nx = Math.max(0, Math.min(tw - 1, nx));
        ny = Math.max(0, Math.min(th - 1, ny));
        return new int[]{nx, ny};
    }

    /**
     * 触摸四角校准面板。
     *
     * 有些机器（尤其被改过 DPI、或者刘海屏把画面裁掉一点）点按钮总差几个像素，
     * 越靠边缘偏得越多——那就是比例不对；整体一致偏，那就是纯偏移。
     * 这里给两组微调：偏移按像素挪，比例按中心缩放，改完立刻写盘。
     */
    private void showTouchCalib() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(6));

        final TextView val = new TextView(this);
        val.setTextSize(12);
        val.setTextColor(Tools.textColor(this));
        val.setText(calibText());
        box.addView(val);

        TextView tip = new TextView(this);
        tip.setTextSize(10.5f);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setText(t("点哪都整体偏一点 → 调「偏移」；越靠边偏得越多 → 调「比例」。每步 4 px / 0.5%。"));
        tip.setPadding(0, dp(6), 0, dp(4));
        box.addView(tip);

        final Runnable redraw = () -> val.setText(calibText());

        LinearLayout row1 = new LinearLayout(this);
        row1.setGravity(Gravity.CENTER);
        TextView left = pillBtn(t("← 左移"), 0x3310B981);
        left.setOnClickListener(v -> { calDx -= 4; redraw.run(); });
        TextView right = pillBtn(t("右移 →"), 0x3310B981);
        right.setOnClickListener(v -> { calDx += 4; redraw.run(); });
        TextView up = pillBtn(t("↑ 上移"), 0x3310B981);
        up.setOnClickListener(v -> { calDy -= 4; redraw.run(); });
        TextView down = pillBtn(t("下移 ↓"), 0x3310B981);
        down.setOnClickListener(v -> { calDy += 4; redraw.run(); });
        for (View v : new View[]{left, right, up, down}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(2), dp(4), dp(2), dp(4));
            row1.addView(v, lp);
        }
        box.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setGravity(Gravity.CENTER);
        TextView sxm = pillBtn(t("X 缩"), 0x33F59E0B);
        sxm.setOnClickListener(v -> { calSx = round3(calSx - 0.005f); redraw.run(); });
        TextView sxp = pillBtn(t("X 放"), 0x33F59E0B);
        sxp.setOnClickListener(v -> { calSx = round3(calSx + 0.005f); redraw.run(); });
        TextView sym = pillBtn(t("Y 缩"), 0x33F59E0B);
        sym.setOnClickListener(v -> { calSy = round3(calSy - 0.005f); redraw.run(); });
        TextView syp = pillBtn(t("Y 放"), 0x33F59E0B);
        syp.setOnClickListener(v -> { calSy = round3(calSy + 0.005f); redraw.run(); });
        for (View v : new View[]{sxm, sxp, sym, syp}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(4));
            row2.addView(v, lp);
        }
        box.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setGravity(Gravity.CENTER);
        TextView test = pillBtn(t("在四角各点一下试试"), 0x3310B981);
        test.setOnClickListener(v -> toast(t("现在去点屏幕四角，看落点是不是跟你手指对得上")));
        TextView reset = pillBtn(t("恢复默认"), 0x33EF4444);
        reset.setOnClickListener(v -> {
            calDx = 0; calDy = 0; calSx = 1f; calSy = 1f;
            redraw.run();
        });
        LinearLayout.LayoutParams lpA = new LinearLayout.LayoutParams(0, -2, 1.4f);
        lpA.setMargins(dp(2), dp(4), dp(2), dp(4));
        row3.addView(test, lpA);
        LinearLayout.LayoutParams lpB = new LinearLayout.LayoutParams(0, -2, 1f);
        lpB.setMargins(dp(2), dp(4), dp(2), dp(4));
        row3.addView(reset, lpB);
        box.addView(row3);

        new AlertDialog.Builder(this).setTitle(t("触摸四角校准"))
                .setView(box)
                .setPositiveButton(t("保存"), (d, w) -> {
                    getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                            .putFloat("touch_dx", calDx).putFloat("touch_dy", calDy)
                            .putFloat("touch_sx", calSx).putFloat("touch_sy", calSy).apply();
                    toast(t("已保存：") + calibText());
                })
                .setNegativeButton(t("取消"), (d, w) -> {
                    SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
                    calDx = sp.getFloat("touch_dx", 0f);
                    calDy = sp.getFloat("touch_dy", 0f);
                    calSx = sp.getFloat("touch_sx", 1f);
                    calSy = sp.getFloat("touch_sy", 1f);
                }).show();
    }

    private float round3(float v) {
        return Math.round(v * 1000f) / 1000f;
    }

    private String calibText() {
        return String.format(java.util.Locale.US, t("偏移 X %+.0f px · Y %+.0f px   比例 X %.3f · Y %.3f"),
                calDx, calDy, calSx, calSy);
    }

    private void injectTap(int x, int y, boolean recordIt) {
        sendInput("input tap " + x + " " + y);
        if (recordIt) addEvent("tap", x, y, 0, 0, 0);
    }

    private void injectSwipe(int x1, int y1, int x2, int y2, int ms, boolean recordIt) {
        sendInput("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + Math.max(30, ms));
        if (recordIt) addEvent("swipe", x1, y1, x2, y2, ms);
    }

    private void keyAsync(int code) {
        sendInput("input keyevent " + code);
        if (recording) addEvent("key", code, 0, 0, 0, 0);
    }

    private void showInputDialog() {
        EditText et = new EditText(this);
        et.setHint(t("英文 / 数字可以直接打；中文请在那台机上长按输入框粘贴"));
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this)
                .setTitle(t("远程输入"))
                .setView(et)
                .setPositiveButton(t("发送"), (d, w) -> {
                    String s = et.getText().toString();
                    if (!s.isEmpty()) {
                        sendInput("input text '" + s.replace("'", "").replace("\"", "").replace(" ", "%s") + "'");
                        if (recording) addEvent("text", 0, 0, 0, 0, 0, s);
                    }
                })
                .setNeutralButton(t("清空框"), (d, w) -> worker.submit(() -> {
                    for (int i = 0; i < 40; i++) sendInput("input keyevent 67");
                }))
                .setNegativeButton(t("取消"), null)
                .show();
    }

    // ================= 脚本 =================

    private void addEvent(String k, int x, int y, int x2, int y2, int d) {
        addEvent(k, x, y, x2, y2, d, null);
    }

    private void addEvent(String k, int x, int y, int x2, int y2, int d, String text) {
        if (!recording) return;
        try {
            JSONObject o = new JSONObject();
            o.put("k", k);
            o.put("t", (int) (System.currentTimeMillis() - recordT0));
            if ("tap".equals(k)) { o.put("x", x); o.put("y", y); }
            else if ("swipe".equals(k)) { o.put("x", x); o.put("y", y); o.put("x2", x2); o.put("y2", y2); o.put("d", d); }
            else if ("key".equals(k)) { o.put("c", x); }
            else if ("text".equals(k)) { o.put("s", text); }
            synchronized (recorded) { recorded.add(o); }
            int n = recorded.size();
            ui.post(() -> recordTv.setText(t("● 录制 ") + n));
        } catch (Throwable ignored) {}
    }

    private void toggleRecord() {
        if (playing) { toast(t("回放中，先停")); return; }
        if (!recording) {
            recorded.clear();
            recording = true;
            recordT0 = System.currentTimeMillis();
            recordTv.setText(t("● 录制 0"));
            recordTv.setBackground(pill(0x66EF4444, 14));
            toast(t("开始录制：接下来你的点击 / 滑动都会被记下"));
        } else {
            recording = false;
            recordTv.setText(t("● 录制"));
            recordTv.setBackground(pill(0x33EF4444, 14));
            int n = recorded.size();
            if (n == 0) { toast(t("没录到动作")); return; }
            saveScriptDialog(n);
        }
    }

    private void saveScriptDialog(int n) {
        EditText et = new EditText(this);
        et.setText(t("动作 ") + n + t(" 步"));
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this)
                .setTitle(t("保存脚本"))
                .setView(et)
                .setPositiveButton(t("保存"), (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) name = t("脚本 ") + System.currentTimeMillis() % 10000;
                    saveScript(name);
                })
                .setNegativeButton(t("不保存"), null)
                .show();
    }

    private void saveScript(String name) {
        try {
            JSONArray arr = new JSONArray();
            synchronized (recorded) { for (JSONObject o : recorded) arr.put(o); }
            SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONObject all = new JSONObject(sp.getString("scripts", "{}"));
            all.put(name, arr);
            sp.edit().putString("scripts", all.toString()).apply();
            toast(t("已保存：") + name + "（" + arr.length() + t(" 步）"));
        } catch (Throwable t) {
            toast(t("保存失败：") + t.getMessage());
        }
    }

    private void showScriptMenu() {
        String[] items = {t("回放上次录的"), t("脚本列表 / 回放 / 删除 / 定时"), t("保存当前动作队列为脚本"),
                t("加一步（等文字 / 找图点击 / 等待）"), t("定时自动跑"), t("录制说明")};
        new AlertDialog.Builder(this)
                .setTitle(t("自动化脚本"))
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        synchronized (recorded) {
                            if (recorded.isEmpty()) { toast(t("还没录")); return; }
                        }
                        askLoop();
                    } else if (which == 1) {
                        listScripts();
                    } else if (which == 2) {
                        if (recorded.isEmpty()) { toast(t("队列是空的")); return; }
                        saveScriptDialog(recorded.size());
                    } else if (which == 3) {
                        showGroupB();
                    } else if (which == 4) {
                        showSchedule();
                    } else {
                        new AlertDialog.Builder(this)
                                .setMessage(t("1. 点「● 录制」开始\n2. 在镜像画面上正常操作对方手机（点击 / 滑动 / 按键 / 输入都会记下）\n")
                                        + t("3. 再点一次停止 → 起名保存\n4. 回放：按原节奏重放，可设循环次数\n\n")
                                        + t("想加「等界面出现某段字」「等画面出现某个按钮再点」，去「工具台 → 自动化」。\n")
                                        + t("适合：每日签到、重复点按流程、批量测试。"))
                                .setPositiveButton(t("知道了"), null).show();
                    }
                }).show();
    }

    private void listScripts() {
        try {
            SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONObject all = new JSONObject(sp.getString("scripts", "{}"));
            List<String> names = new ArrayList<>();
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) names.add(it.next());
            if (names.isEmpty()) { toast(t("还没有脚本")); return; }
            Collections.sort(names);
            String[] arr = names.toArray(new String[0]);
            new AlertDialog.Builder(this)
                    .setTitle(t("脚本"))
                    .setItems(arr, (d, which) -> {
                        String name = arr[which];
                        new AlertDialog.Builder(this)
                                .setTitle(name)
                                .setItems(new String[]{t("回放"), t("删除")}, (d2, w2) -> {
                                    if (w2 == 0) {
                                        try {
                                            JSONArray a = all.getJSONArray(name);
                                            List<JSONObject> list = new ArrayList<>();
                                            for (int i = 0; i < a.length(); i++) list.add(a.getJSONObject(i));
                                            synchronized (recorded) {
                                                recorded.clear();
                                                recorded.addAll(list);
                                            }
                                            askLoop();
                                        } catch (Throwable ignored) {}
                                    } else {
                                        try {
                                            all.remove(name);
                                            sp.edit().putString("scripts", all.toString()).apply();
                                            toast(t("已删"));
                                        } catch (Throwable ignored) {}
                                    }
                                }).show();
                    }).show();
        } catch (Throwable ignored) {}
    }

    private void askLoop() {
        final String[] items = {t("1 次"), t("3 次"), t("5 次"), t("10 次"), t("无限循环（点停止结束）")};
        final int[] loops = {1, 3, 5, 10, -1};
        new AlertDialog.Builder(this)
                .setTitle(t("循环次数"))
                .setItems(items, (d, which) -> playScript(loops[which])).show();
    }

    private void playScript(int loops) {
        if (!adb.isReady()) { toast(t("先连接")); return; }
        List<JSONObject> ev;
        synchronized (recorded) { ev = new ArrayList<>(recorded); }
        if (ev.isEmpty()) { toast(t("没有动作")); return; }
        playing = true;
        toast(t("开始回放") + (loops < 0 ? t("（无限）") : " ×" + loops));
        new Thread(() -> {
            int round = 0;
            while (playing && (loops < 0 || round < loops)) {
                round++;
                long base = System.currentTimeMillis();
                for (JSONObject o : ev) {
                    if (!playing) break;
                    try {
                        long target = base + o.optInt("t", 0);
                        long now = System.currentTimeMillis();
                        if (target > now) Thread.sleep(target - now);
                        String k = o.optString("k");
                        if ("tap".equals(k)) sendInput("input tap " + o.optInt("x") + " " + o.optInt("y"));
                        else if ("swipe".equals(k)) sendInput("input swipe " + o.optInt("x") + " " + o.optInt("y")
                                + " " + o.optInt("x2") + " " + o.optInt("y2") + " " + Math.max(80, o.optInt("d", 200)));
                        else if ("key".equals(k)) sendInput("input keyevent " + o.optInt("c"));
                        else if ("text".equals(k)) sendInput("input text '" + o.optString("s").replace("'", "").replace(" ", "%s") + "'");
                    } catch (InterruptedException e) {
                        playing = false;
                    } catch (Throwable ignored) {}
                }
            }
            playing = false;
            ui.post(() -> {
                recordTv.setText(t("● 录制"));
                toast(t("回放结束"));
            });
        }, "replay").start();
        recordTv.setText(t("■ 停止"));
        recordTv.setOnClickListener(v -> {
            playing = false;
            recordTv.setText(t("● 录制"));
            recordTv.setOnClickListener(v2 -> toggleRecord());
        });
    }

    // ================= 文件 =================

    private void showFileMenu() {
        String[] items = {t("浏览对方文件（下载 / 新建 / 改名 / 删除 / 打包）"), t("上传文件到对方当前目录"),
                t("安装 APK"), t("应用管理（批量卸载 / 冻结 / 导出）"), t("把当前画面存本地")};
        new AlertDialog.Builder(this)
                .setTitle(t("文件与安装"))
                .setItems(items, (d, which) -> {
                    if (!adb.isReady()) { toast(t("先连接")); return; }
                    if (which == 0) fileBrowser("/sdcard");
                    else if (which == 1) { pendingUploadDir = "/sdcard/Download/"; pickFile(REQ_PICK_PUSH); }
                    else if (which == 2) pickFile(REQ_PICK_APK);
                    else if (which == 3) showAppMenu();
                    else quickShot();
                }).show();
    }

    private void browse(String path) {
        worker.submit(() -> {
            String out = adb.exec("ls -1p " + path + " 2>/dev/null");
            List<String> items = new ArrayList<>();
            String parent = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : path;
            if (parent.isEmpty()) parent = "/";
            items.add(t("⬆ 上一级  ") + parent);
            for (String line : out.split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("ls:")) continue;
                items.add(line);
            }
            final String parentF = parent;
            final String base = path;
            final String[] arr = items.toArray(new String[0]);
            ui.post(() -> new AlertDialog.Builder(this)
                    .setTitle(base)
                    .setItems(arr, (d, which) -> {
                        String pick = arr[which];
                        if (which == 0) { browse(parentF); return; }
                        String full = base.endsWith("/") ? base + pick : base + "/" + pick;
                        if (pick.endsWith("/")) browse(full.replaceAll("/+$", ""));
                        else askDownload(full);
                    }).show());
        });
    }

    private void askDownload(String remote) {
        new AlertDialog.Builder(this)
                .setTitle(t("下载"))
                .setMessage(remote)
                .setPositiveButton(t("拉到本机"), (d, w) -> download(remote))
                .setNeutralButton(t("删除它"), (d, w) -> new AlertDialog.Builder(this)
                        .setMessage(t("确定删掉对方机器上的这个文件？"))
                        .setPositiveButton(t("删"), (d2, w2) -> worker.submit(() -> {
                            adb.exec("rm -f '" + remote + "'", 8000);
                            toast(t("已删"));
                        }))
                        .setNegativeButton(t("算了"), null).show())
                .setNegativeButton(t("取消"), null).show();
    }

    private void download(String remote) {
        setState(t("下载中"), 0x33F59E0B);
        worker.submit(() -> {
            try {
                String name = remote.substring(remote.lastIndexOf('/') + 1);
                java.io.File dir = getExternalFilesDir("remote");
                if (dir == null) dir = getFilesDir();
                RemoteTransfer.dir(dir);
                // 同名不覆盖：自动加 (1)(2)，避免重复下载把上一份冲掉
                final java.io.File f = RemoteTransfer.uniqueFile(dir, name);
                // 流式落盘：几百 MB 的录屏也不会把内存撑爆
                RemoteTransfer.pullToFile(adb, remote, f, new RemoteTransfer.Progress() {
                    @Override public void onProgress(long done, long total) {
                        ui.post(() -> setState(t("下载 ") + RemoteTransfer.label(done, total), 0x33F59E0B));
                    }
                    @Override public boolean cancelled() { return isFinishing(); }
                });
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    toast(t("已存到 ") + f.getAbsolutePath() + "（" + RemoteFiles.human(f.length()) + "）");
                    // 5.5.186：落盘即判。是安装包就直接问一句装不装，不用再去文件管理器里翻
                    if (ApkWatch.isApk(f)) ApkWatch.offer(this, f);
                    refreshInboxBadge();
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    toast(t("下载失败：") + t.getMessage());
                });
            }
        });
    }

    private void pickFile(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(req == REQ_PICK_APK ? "application/vnd.android.package-archive" : "*/*");
        try { startActivityForResult(i, req); } catch (Throwable t) { toast(t("打不开文件选择器")); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_PICK_PUSH) upload(uri);
        else if (req == REQ_PICK_APK) installApk(uri);
        else if (req == REQ_PICK_BATCH_APK) batchPushApk(uri);
        else if (req == REQ_PICK_PAIR) decodePair(uri);
        else if (req == REQ_PICK_TPL) copyTpl(uri);
    }

    /** 把选中的图存成本地模板，交给等待中的脚本步骤用 */
    private void copyTpl(final Uri uri) {
        final java.util.function.Consumer<java.io.File> cb = tplCb;
        tplCb = null;
        if (cb == null) return;
        worker.submit(() -> {
            try {
                byte[] data = readAll(uri);
                java.io.File dir = new java.io.File(getFilesDir(), "tpl");
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir, "tpl_" + System.currentTimeMillis() + ".png");
                try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(data); }
                ui.post(() -> cb.accept(f));
            } catch (Throwable t) {
                ui.post(() -> toast(t("读图失败：") + t.getMessage()));
            }
        });
    }

    private void upload(Uri uri) {
        setState(t("上传中"), 0x33F59E0B);
        worker.submit(() -> {
            java.io.File tmp = null;
            try {
                String name = queryName(uri);
                String remote = pendingUploadDir.endsWith("/")
                        ? pendingUploadDir + name : pendingUploadDir + "/" + name;
                pendingUploadDir = "/sdcard/Download/";
                // 先把内容系统选择器给的文件落到私有缓存，再流式推，避免整包进内存
                tmp = new java.io.File(getCacheDir(), "up_" + System.currentTimeMillis() + ".bin");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new java.io.FileOutputStream(tmp)) {
                    if (in == null) throw new java.io.IOException(t("读不到所选文件"));
                    RemoteTransfer.copy(in, out);
                }
                final java.io.File f = tmp;
                RemoteTransfer.pushFile(adb, f, remote, new RemoteTransfer.Progress() {
                    @Override public void onProgress(long done, long total) {
                        ui.post(() -> setState(t("上传 ") + RemoteTransfer.label(done, total), 0x33F59E0B));
                    }
                    @Override public boolean cancelled() { return isFinishing(); }
                });
                final String r = remote;
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    toast(t("已传到 ") + r);
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    toast(t("上传失败：") + t.getMessage());
                });
            } finally {
                if (tmp != null) tmp.delete();
            }
        });
    }

    private void installApk(Uri uri) {
        setState(t("安装中"), 0x33F59E0B);
        worker.submit(() -> {
            try {
                byte[] data = readAll(uri);
                adb.push(data, "/data/local/tmp/ik_push.apk");
                String out = adb.exec("pm install -r /data/local/tmp/ik_push.apk", 120000);
                adb.exec("rm -f /data/local/tmp/ik_push.apk", 5000);
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    new AlertDialog.Builder(this)
                            .setTitle(t("安装结果"))
                            .setMessage(out.trim().isEmpty() ? t("无输出") : out.trim())
                            .setPositiveButton(t("好"), null).show();
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    toast(t("安装失败：") + t.getMessage());
                });
            }
        });
    }

    private byte[] readAll(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    private String queryName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String s = c.getString(idx);
                    if (s != null && !s.isEmpty()) return s;
                }
            }
        } catch (Throwable ignored) {}
        String s = uri.getLastPathSegment();
        return s == null ? "file_" + System.currentTimeMillis() : s.replaceAll(".*/", "");
    }

    private void listPackages() {
        worker.submit(() -> {
            String out = adb.exec("pm list packages -3", 15000);
            List<String> pkgs = new ArrayList<>();
            for (String line : out.split("\n")) {
                line = line.trim();
                if (line.startsWith("package:")) pkgs.add(line.substring(8));
            }
            Collections.sort(pkgs);
            final String[] arr = pkgs.toArray(new String[0]);
            ui.post(() -> {
                if (arr.length == 0) { toast(t("没读到第三方应用")); return; }
                new AlertDialog.Builder(this)
                        .setTitle(t("卸载（第三方应用 ") + arr.length + "）")
                        .setItems(arr, (d, which) -> {
                            final String p = arr[which];
                            worker.submit(() -> {
                                String r = adb.exec("pm uninstall --user 0 " + p, 30000);
                                ui.post(() -> new AlertDialog.Builder(this)
                                        .setTitle(p)
                                        .setMessage(r.trim().isEmpty() ? t("无输出") : r.trim())
                                        .setPositiveButton(t("好"), null).show());
                            });
                        }).show();
            });
        });
    }

    private void saveLastShot() {
        if (lastPng == null) { toast(t("还没有画面")); return; }
        try {
            java.io.File dir = getExternalFilesDir("shots");
            if (dir == null) dir = getFilesDir();
            java.io.File f = new java.io.File(dir, "remote_" + System.currentTimeMillis() + ".png");
            try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(lastPng); }
            toast(t("已存 ") + f.getAbsolutePath());
        } catch (Throwable t) {
            toast(t("保存失败"));
        }
    }

    // ================= 更多 =================

    // ================= 抖音专区 =================

    private EditText numIn(int v) {
        EditText e = new EditText(this);
        e.setText(String.valueOf(v));
        e.setTextColor(Tools.textColor(this));
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setPadding(dp(10), dp(7), dp(10), dp(7));
        e.setBackground(Tools.liquidGlassCard(this, 10));
        return e;
    }

    private TextView capOf(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(10.5f);
        t.setTextColor(Tools.subTextColor(this));
        t.setPadding(dp(2), dp(6), 0, dp(3));
        return t;
    }

    private LinearLayout twoCol(String l1, View v1, String l2, View v2) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout a = new LinearLayout(this);
        a.setOrientation(LinearLayout.VERTICAL);
        a.addView(capOf(l1));
        a.addView(v1, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.addView(capOf(l2));
        b.addView(v2, new LinearLayout.LayoutParams(-1, -2));
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
        p.setMargins(dp(8), 0, 0, 0);
        r.addView(b, p);
        return r;
    }

    private int intOf(EditText e, int def, int lo, int hi) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            return Math.max(lo, Math.min(hi, v));
        } catch (Throwable t) {
            return def;
        }
    }

    private void showDouyin() {
        if (!adb.isReady()) { toast(t("先连接被控机")); return; }
        calibPlatformKey = null;
        final DouyinRemote.Config cfg = DouyinTaskService.loadConfig(this);

        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(16));
        box.setBackgroundColor(0xF5070B12);

        TextView title = new TextView(this);
        title.setText(t("抖音专区 · 远程刷"));
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        box.addView(title);

        douyinStatusTv = new TextView(this);
        douyinStatusTv.setTextSize(11);
        douyinStatusTv.setTextColor(Tools.subTextColor(this));
        douyinStatusTv.setPadding(0, dp(5), 0, dp(8));
        douyinStatusTv.setText(t("正在检测被控机的抖音…"));
        box.addView(douyinStatusTv);

        final EditText etCount = numIn(cfg.count);
        final EditText etStay = numIn(cfg.staySec);
        box.addView(twoCol(t("刷几条"), etCount, t("每条停留（秒）"), etStay));

        final EditText etLike = numIn(cfg.likePct);
        final EditText etFollow = numIn(cfg.followPct);
        box.addView(twoCol(t("双击点赞概率 %"), etLike, t("关注概率 %"), etFollow));

        final EditText etFav = numIn(cfg.favPct);
        final EditText etCmt = numIn(cfg.commentPct);
        box.addView(twoCol(t("收藏概率 %"), etFav, t("评论概率 %"), etCmt));

        box.addView(capOf(t("评论文案（中文需要被控端也装了 IK 工具箱）")));
        final EditText etText = new EditText(this);
        etText.setText(cfg.comment);
        etText.setHint(t("例如：这个真不错"));
        etText.setHintTextColor(Tools.subTextColor(this));
        etText.setTextColor(Tools.textColor(this));
        etText.setTextSize(13);
        etText.setSingleLine(true);
        etText.setPadding(dp(10), dp(7), dp(10), dp(7));
        etText.setBackground(Tools.liquidGlassCard(this, 10));
        box.addView(etText);

        box.addView(capOf(t("关注 / 收藏 / 评论按钮的位置（点一下回画面里选）")));
        LinearLayout calRow = new LinearLayout(this);
        calRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView cFollow = pillBtn(cfg.hasFollow() ? t("关注 ✓") : t("校准关注"), 0x33F59E0B);
        cFollow.setOnClickListener(v -> startCalib("follow", t("点抖音的「+ 关注」按钮")));
        TextView cFav = pillBtn(cfg.hasFav() ? t("收藏 ✓") : t("校准收藏"), 0x3310B981);
        cFav.setOnClickListener(v -> startCalib("fav", t("点抖音的「收藏（星星）」按钮")));
        TextView cCmt = pillBtn(cfg.hasCommentPoint() ? t("评论 ✓") : t("校准评论"), 0x3322D3EE);
        cCmt.setOnClickListener(v -> startCalib("comment", t("点抖音的「评论气泡」按钮")));
        View[] cals = {cFollow, cFav, cCmt};
        for (View v : cals) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), dp(2), dp(2), dp(2));
            calRow.addView(v, p);
        }
        box.addView(calRow);

        LinearLayout openRow = new LinearLayout(this);
        openRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView openDy = pillBtn(t("打开抖音"), 0x44FE2C55);
        openDy.setOnClickListener(v -> {
            douyinWorker.submit(() -> {
                String pkg = DouyinRemote.installed(adb);
                if (pkg.isEmpty()) { ui.post(() -> toast(t("被控机没装抖音"))); return; }
                boolean ok = DouyinRemote.launch(adb, pkg);
                ui.post(() -> toast(ok ? t("已拉起抖音") : t("拉起失败，可能被系统限制")));
            });
        });
        TextView grab = pillBtn(t("抓当前作品"), 0x3322D3EE);
        grab.setOnClickListener(v -> {
            if (douyinStatusTv != null) douyinStatusTv.setText(t("正在读当前界面的作品链接…"));
            douyinWorker.submit(() -> {
                String link = DouyinRemote.grabLink(adb);
                ui.post(() -> {
                    if (link.isEmpty()) {
                        if (douyinStatusTv != null) douyinStatusTv.setText(t("没抓到链接：让对方点开作品，再点「分享 → 复制链接」后重试"));
                    } else {
                        if (douyinStatusTv != null) douyinStatusTv.setText(t("抓到：") + link);
                        showGrabResult(link);
                    }
                });
            });
        });
        LinearLayout.LayoutParams ph = new LinearLayout.LayoutParams(0, -2, 1f);
        ph.setMargins(dp(2), dp(6), dp(2), 0);
        openRow.addView(openDy, ph);
        LinearLayout.LayoutParams ph2 = new LinearLayout.LayoutParams(0, -2, 1f);
        ph2.setMargins(dp(2), dp(6), dp(2), 0);
        openRow.addView(grab, ph2);
        box.addView(openRow);

        LinearLayout runRow = new LinearLayout(this);
        runRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView start = pillBtn(t("开始刷"), 0x5510B981);
        start.setOnClickListener(v -> {
            DouyinRemote.Config c = new DouyinRemote.Config();
            c.count = intOf(etCount, 20, 1, 2000);
            c.staySec = intOf(etStay, 6, 1, 120);
            c.likePct = intOf(etLike, 30, 0, 100);
            c.followPct = intOf(etFollow, 0, 0, 100);
            c.favPct = intOf(etFav, 0, 0, 100);
            c.commentPct = intOf(etCmt, 0, 0, 100);
            c.comment = etText.getText().toString().trim();
            String host = hostIn.getText().toString().trim();
            int port = 5555;
            try { port = Integer.parseInt(portIn.getText().toString().trim()); } catch (Throwable ignored) {}
            DouyinTaskService.saveTask(this, host, port, c, -1, -1);
            if (douyinDialog != null) douyinDialog.dismiss();
            startDouyinRun(c, host, port);
        });
        TextView stopBtn = pillBtn(t("停止"), 0x55EF4444);
        stopBtn.setOnClickListener(v -> stopDouyin());
        LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(0, -2, 1f);
        pr.setMargins(dp(2), dp(8), dp(2), 0);
        runRow.addView(start, pr);
        LinearLayout.LayoutParams pr2 = new LinearLayout.LayoutParams(0, -2, 1f);
        pr2.setMargins(dp(2), dp(8), dp(2), 0);
        runRow.addView(stopBtn, pr2);
        box.addView(runRow);

        LinearLayout schRow = new LinearLayout(this);
        schRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView sch = pillBtn(t("定时每天刷"), 0x33A78BFA);
        sch.setOnClickListener(v -> {
            final DouyinRemote.Config c = new DouyinRemote.Config();
            c.count = intOf(etCount, 20, 1, 2000);
            c.staySec = intOf(etStay, 6, 1, 120);
            c.likePct = intOf(etLike, 30, 0, 100);
            c.followPct = intOf(etFollow, 0, 0, 100);
            c.favPct = intOf(etFav, 0, 0, 100);
            c.commentPct = intOf(etCmt, 0, 0, 100);
            c.comment = etText.getText().toString().trim();
            String host = hostIn.getText().toString().trim();
            int port = 5555;
            try { port = Integer.parseInt(portIn.getText().toString().trim()); } catch (Throwable ignored) {}
            final String fhost = host;
            final int fport = port;
            new android.app.TimePickerDialog(this, (view, hh, mm) -> {
                DouyinTaskService.saveTask(this, fhost, fport, c, hh, mm);
                boolean exact = DouyinScheduleReceiver.scheduleDaily(this, hh, mm);
                toast(exact ? (t("已设置每天 ") + pad2(hh) + ":" + pad2(mm) + t(" 自动刷"))
                        : (t("已设置每天 ") + pad2(hh) + ":" + pad2(mm) + t("，系统可能延后几分钟")));
            }, 8, 0, true).show();
        });
        TextView cancelSch = pillBtn(t("取消定时"), 0x22FFFFFF);
        cancelSch.setOnClickListener(v -> {
            DouyinScheduleReceiver.cancel(this);
            toast(t("定时已取消"));
        });
        LinearLayout.LayoutParams ps = new LinearLayout.LayoutParams(0, -2, 1f);
        ps.setMargins(dp(2), dp(8), dp(2), 0);
        schRow.addView(sch, ps);
        LinearLayout.LayoutParams ps2 = new LinearLayout.LayoutParams(0, -2, 1f);
        ps2.setMargins(dp(2), dp(8), dp(2), 0);
        schRow.addView(cancelSch, ps2);
        box.addView(schRow);

        TextView note = new TextView(this);
        note.setTextSize(10.5f);
        note.setTextColor(Tools.subTextColor(this));
        note.setPadding(0, dp(10), 0, 0);
        note.setText(t("全部动作走 ADB 注入，不需要 root。评论是中文时，靠被控端的 IK 写剪贴板再粘贴；")
                + t("被控端没装 IK 就只能发英文数字。刷的时候投屏会慢一点，属正常。"));
        box.addView(note);

        sc.addView(box);
        douyinDialog = new AlertDialog.Builder(this)
                .setView(sc)
                .setNegativeButton(t("关闭"), null)
                .create();
        douyinDialog.show();

        douyinWorker.submit(() -> {
            final String pkg = DouyinRemote.installed(adb);
            final boolean ik = DouyinRemote.hasIK(adb);
            ui.post(() -> {
                if (douyinStatusTv == null) return;
                douyinStatusTv.setText(pkg.isEmpty()
                        ? t("被控机没装抖音（标准版 / 极速版都没找到）")
                        : (t("已装 ") + ("com.ss.android.ugc.aweme.lite".equals(pkg) ? t("抖音极速版") : t("抖音"))
                        + (ik ? t(" · 被控端有 IK，可发中文评论") : t(" · 被控端没装 IK，评论只能英文数字"))));
            });
        });
    }

    private String pad2(int v) { return v < 10 ? "0" + v : String.valueOf(v); }

    private void startCalib(String key, String tip) {
        calibKey = key;
        if (douyinDialog != null) douyinDialog.dismiss();
        toast(tip + t("，点一下就记住"));
    }

    private void saveCalib(String key, float nx, float ny) {
        String prefs = calibPlatformKey == null ? "ik_douyin_task" : ("ik_platform_" + calibPlatformKey);
        SharedPreferences sp = getSharedPreferences(prefs, Context.MODE_PRIVATE);
        SharedPreferences.Editor e = sp.edit();
        if ("follow".equals(key)) e.putFloat("fx", nx).putFloat("fy", ny);
        else if ("fav".equals(key)) e.putFloat("vx", nx).putFloat("vy", ny);
        else e.putFloat("cx", nx).putFloat("cy", ny);
        e.apply();
        String name = "follow".equals(key) ? t("关注") : ("fav".equals(key) ? t("收藏") : t("评论"));
        calibKey = null;
        calibPlatformKey = null;
        toast(name + t("位置已记住 ") + Math.round(nx * 100) + "% / " + Math.round(ny * 100) + "%");
    }

    private void startDouyinRun(DouyinRemote.Config cfg, String host, int port) {
        if (douyinRunning) { toast(t("已经在跑了")); return; }
        douyinRunning = true;
        douyinStop.set(false);
        final int w = devW > 0 ? devW : 1080;
        final int h = devH > 0 ? devH : 2400;
        setState(t("抖音刷起"), 0x44FE2C55);
        toast(t("开始刷 ") + cfg.count + t(" 条，点「抖音 → 停止」可打断"));
        douyinWorker.submit(() -> {
            DouyinRemote.run(adb, cfg, w, h, douyinStop,
                    step -> ui.post(() -> {
                        setState(step, 0x44FE2C55);
                        if (douyinStatusTv != null) douyinStatusTv.setText(step);
                    }),
                    (ok, msg) -> ui.post(() -> {
                        douyinRunning = false;
                        toast(msg);
                        if (douyinStatusTv != null) douyinStatusTv.setText(msg);
                        setState(t("已连接"), 0x3310B981);
                    }));
        });
    }

    private void stopDouyin() {
        douyinStop.set(true);
        DouyinTaskService.requestStop();
        toast(t("已发停止信号"));
    }

    private void showGrabResult(final String link) {
        boolean isDouyin = link != null && link.contains("douyin");
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(isDouyin ? t("抓到抖音链接") : t("抓到作品链接"))
                .setMessage(link)
                .setNeutralButton(t("复制链接"), (d, w2) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("link", link));
                    toast(t("已复制"));
                })
                .setNegativeButton(t("关闭"), null);
        if (isDouyin) {
            b.setPositiveButton(t("解析并下载"), (d, w2) -> douyinWorker.submit(() -> {
                try {
                    final DouyinParser.Result r = DouyinParser.parse(link);
                    ui.post(() -> {
                        DouyinDownloader.Listener l = new DouyinDownloader.Listener() {
                            @Override public void onStart(String label) { toast(t("开始下载：") + label); }
                            @Override public void onProgress(int percent, String label) {
                                if (douyinStatusTv != null) douyinStatusTv.setText(label + " " + percent + "%");
                                if (platformStatusTv != null) platformStatusTv.setText(label + " " + percent + "%");
                            }
                            @Override public void onDone(String message) { toast(message); }
                            @Override public void onError(String message) { toast(message); }
                        };
                        if (r.videoUrl != null && !r.videoUrl.isEmpty()) DouyinDownloader.downloadVideo(this, r, l);
                        else DouyinDownloader.downloadImages(this, r, l);
                    });
                } catch (Throwable t) {
                    ui.post(() -> toast(t("解析失败：") + t.getMessage()));
                }
            }));
        }
        b.show();
    }

    private void showMore() {
        String[] items = {t("锁屏 / 亮屏"), t("解锁（上滑）"), t("回主桌面"), t("重启对方设备（需授权）"),
                t("电池优化白名单（防后台被杀）"), t("连接说明"), t("我这台当被控端")};
        new AlertDialog.Builder(this)
                .setTitle(t("更多"))
                .setItems(items, (d, which) -> {
                    if (which == 4) { showBatteryGuide(); return; }
                    if (!adb.isReady()) { toast(t("先连接")); return; }
                    if (which == 0) keyAsync(26);
                    else if (which == 1) {
                        worker.submit(() -> adb.swipe(devW / 2, (int) (devH * 0.8), devW / 2, (int) (devH * 0.2), 260));
                    } else if (which == 2) keyAsync(3);
                    else if (which == 3) new AlertDialog.Builder(this)
                            .setMessage(t("会让对方手机立刻重启，没保存的东西可能丢。继续？"))
                            .setPositiveButton(t("重启"), (d2, w2) -> worker.submit(() -> adb.exec("reboot", 5000)))
                            .setNegativeButton(t("取消"), null).show();
                    else if (which == 5) showHelp();
                    else startActivity(new Intent(this, RemoteHostActivity.class));
                }).show();
    }

    /**
     * 电池优化白名单。
     *
     * 手机控手机断线一半是系统把 IK 或者被控端进程掐了：息屏十分钟就进
     * doze，socket 被回收。这里两头都给入口：本机 IK 直接申请豁免；
     * 被控机用 deviceidle 白名单把包名加进去。
     */
    private void showBatteryGuide() {
        final String[] status = new String[2];
        boolean selfOk = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            selfOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {}
        status[0] = t("本机 IK：") + (selfOk ? t("已豁免（不会被冻结）") : t("未豁免（息屏可能被掐）"));
        status[1] = t("被控机白名单：点下面「检测」再决定");

        new AlertDialog.Builder(this).setTitle(t("电池优化白名单"))
                .setMessage(status[0] + "\n\n" + status[1] + "\n\n" +
                        t("说明：本机豁免后，投屏和脚本在息屏时还能跑；被控机进了 doze 白名单，") +
                        t("系统才不会在熄屏十分钟后回收 ADB 连接。"))
                .setPositiveButton(t("本机申请豁免"), (d, w) -> {
                    try {
                        Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                        i.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Throwable t) {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (Throwable t2) {
                            toast(t("这台系统没有开放该设置页"));
                        }
                    }
                })
                .setNeutralButton(t("检查被控机"), (d, w) -> {
                    if (!ready()) return;
                    worker.submit(() -> {
                        String out = adb.exec("dumpsys deviceidle whitelist 2>/dev/null", 12000);
                        String pkg = "";
                        try {
                            pkg = adb.exec("pm list packages | grep -i roomarchive", 10000).trim();
                        } catch (Throwable ignored) {}
                        final String white = out == null ? "" : out.trim();
                        final boolean hasIk = pkg.contains("roomarchive");
                        ui.post(() -> new AlertDialog.Builder(this)
                                .setTitle(t("被控机 doze 白名单"))
                                .setMessage((white.isEmpty() ? t("读不到白名单（部分 ROM 屏蔽了 deviceidle）") : white)
                                        + t("\n\n被控机") + (hasIk ? t("已装 IK（com.roomarchive.server）") : t("没装 IK，只有 ADB 通道")))
                                .setPositiveButton(hasIk ? t("把 IK 加进白名单") : t("关闭"), (d2, w2) -> {
                                    if (!hasIk) return;
                                    worker.submit(() -> {
                                        adb.exec("dumpsys deviceidle whitelist +com.roomarchive.server", 10000);
                                        ui.post(() -> toast(t("已尝试加入白名单")));
                                    });
                                })
                                .setNegativeButton(t("打开对方设置页"), (d2, w2) -> worker.submit(() ->
                                        adb.exec("am start -a android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS", 10000)))
                                .show());
                    });
                })
                .setNegativeButton(t("关闭"), null).show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setMessage(t("【无线】两台在同一 Wi-Fi：\n")
                        + t("1. 对方进「开发者选项 → 无线调试」，打开\n")
                        + t("2. 点「使用配对码配对设备」拿到配对码（配对端口和 5555 不是同一个）\n")
                        + t("3. 对方「无线调试」页面上会显示 IP:端口（形如 192.168.1.23:5555）\n")
                        + t("4. 这里填 IP 和端口连，第一次对方要点「允许」\n\n")
                        + t("【USB】对方插上本机：\n")
                        + t("用 OTG 或经电脑 adb forward 到 127.0.0.1:5555 后，填 127.0.0.1:5555\n\n")
                        + t("【为什么还要点允许】Android 系统级的调试授权，任何 App 都不能绕过。"))
                .setPositiveButton(t("知道了"), null).show();
    }

    // ================= 工具台（5.5.109 新增） =================

    private boolean connectSync(AdbRemote a, String host, int port, long timeoutMs) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        a.connect(this, host, port, (state, msg) -> {
            if ("ready".equals(state) || "closed".equals(state)) latch.countDown();
        });
        try {
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {}
        return a.isReady();
    }

    private void showToolbox() {
        String[] items = {
                t("① 设备与文件 · 多设备 / 配对码 / 文件 / 应用 / 录屏 / 截图"),
                t("② 自动化 · 脚本步骤 / 找图点击 / 定时 / 模板"),
                t("③ 多平台专区 · 快手 / 小红书 / 视频号 / 抖音"),
                t("④ 监控与体检 · 性能 / 系统开关 / 通知 / 换机 / 触摸校准"),
                t("⑤ 更多 · 锁屏 / 解锁 / 重启 / 被控端 / 电池白名单 / 连接说明")
        };
        new AlertDialog.Builder(this)
                .setTitle(t("工具台"))
                .setItems(items, (d, which) -> {
                    if (which == 0) showGroupA();
                    else if (which == 1) showGroupB();
                    else if (which == 2) showGroupC();
                    else if (which == 3) showGroupD();
                    else showMore();
                }).show();
    }

    private void showGroupA() {
        String[] items = {t("我的设备（多台记忆 / 一键切换 / 批量下发）"), t("配对二维码（生成 / 相册识别）"),
                t("文件管理（浏览 / 上传 / 新建 / 改名 / 删除 / 打包下载）"), t("应用管理（批量卸载 / 强停 / 清数据 / 冻结 / 导出）"),
                t("屏幕录制"), t("一键截图存档")};
        new AlertDialog.Builder(this).setTitle(t("设备与文件"))
                .setItems(items, (d, w) -> {
                    if (w == 0) showDevices();
                    else if (w == 1) showPairQr();
                    else if (w == 2) { if (ready()) fileBrowser("/sdcard"); }
                    else if (w == 3) { if (ready()) showAppMenu(); }
                    else if (w == 4) { if (ready()) startScreenRecord(); }
                    else quickShot();
                }).show();
    }

    private boolean ready() {
        if (!adb.isReady()) { toast(t("先连接被控机")); return false; }
        return true;
    }

    // ---------- 多设备 ----------

    private void showDevices() {
        final List<RemoteDevices.Dev> list = RemoteDevices.load(this);
        final int n = list.size();
        List<String> items = new ArrayList<>();
        for (RemoteDevices.Dev dev : list) items.add(dev.label());
        items.add(t("＋ 把当前填的地址存成设备"));
        items.add(t("批量下发（装 APK / 执行命令 / 跑脚本）"));
        items.add(t("说明"));
        String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle(t("我的设备 · ") + n + t(" 台"))
                .setItems(arr, (d, which) -> {
                    if (which < n) {
                        final RemoteDevices.Dev dev = list.get(which);
                        new AlertDialog.Builder(this).setTitle(dev.label())
                                .setItems(new String[]{t("直接连接"), t("填到上面的输入框"), t("删除这条")}, (d2, w2) -> {
                                    if (w2 == 0) {
                                        hostIn.setText(dev.host);
                                        portIn.setText(String.valueOf(dev.port));
                                        if (!adb.isReady()) doConnect();
                                    } else if (w2 == 1) {
                                        hostIn.setText(dev.host);
                                        portIn.setText(String.valueOf(dev.port));
                                        toast(t("已填入，点「连接」"));
                                    } else {
                                        RemoteDevices.remove(this, dev);
                                        toast(t("已删除"));
                                    }
                                }).show();
                    } else if (which == n) {
                        String h = hostIn.getText().toString().trim();
                        if (h.isEmpty()) { toast(t("先把 IP 填上面")); return; }
                        RemoteDevices.upsert(this, h, h, intOf(portIn, 5555, 1, 65535));
                        toast(t("已存：") + h);
                    } else if (which == n + 1) {
                        batchSend();
                    } else {
                        new AlertDialog.Builder(this)
                                .setMessage(t("存下的设备会记住 IP 和端口，下次进来点一下就切过去，不用重填。\n\n")
                                        + t("批量下发：对存下的所有设备依次执行同一个动作（装同一个 APK / 跑同一条命令 / 跑同一个脚本），")
                                        + t("每台会临时连一次，跑完自动断开。"))
                                .setPositiveButton(t("知道了"), null).show();
                    }
                }).show();
    }

    private void batchSend() {
        final List<RemoteDevices.Dev> list = RemoteDevices.load(this);
        if (list.isEmpty()) { toast(t("还没有存设备")); return; }
        String[] items = {t("装同一个 APK 到所有设备"), t("在所有设备执行同一条命令"), t("在所有设备跑同一个脚本")};
        new AlertDialog.Builder(this).setTitle(t("批量下发 · ") + list.size() + t(" 台"))
                .setItems(items, (d, w) -> {
                    if (w == 0) pickFile(REQ_PICK_BATCH_APK);
                    else if (w == 1) askBatchCmd();
                    else askBatchScript();
                }).show();
    }

    private void askBatchCmd() {
        EditText et = new EditText(this);
        et.setHint(t("例如 input keyevent 26"));
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this).setTitle(t("批量命令"))
                .setView(et)
                .setPositiveButton(t("执行"), (d, w) -> {
                    String cmd = et.getText().toString().trim();
                    if (cmd.isEmpty()) return;
                    runOnAllDevices(t("命令：") + cmd, (a, note) -> a.exec(cmd, 15000));
                })
                .setNegativeButton(t("取消"), null).show();
    }

    private void askBatchScript() {
        try {
            SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONObject all = new JSONObject(sp.getString("scripts", "{}"));
            final List<String> names = new ArrayList<>();
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) names.add(it.next());
            if (names.isEmpty()) { toast(t("还没有脚本")); return; }
            Collections.sort(names);
            new AlertDialog.Builder(this).setTitle(t("选脚本"))
                    .setItems(names.toArray(new String[0]), (d, w) -> {
                        final String name = names.get(w);
                        List<JSONObject> steps = new ArrayList<>();
                        try {
                            JSONArray a = all.getJSONArray(name);
                            for (int i = 0; i < a.length(); i++) steps.add(a.getJSONObject(i));
                        } catch (Throwable ignored) {}
                        final List<JSONObject> fsteps = steps;
                        runOnAllDevices(t("脚本：") + name, (a, note) -> {
                            note.accept(t("执行脚本"));
                            RemoteScript.run(a, fsteps, 1, false, null, st -> note.accept(st));
                            return t("完成");
                        });
                    }).show();
        } catch (Throwable t) {
            toast(t("读脚本失败"));
        }
    }

    private interface DevTask { String run(AdbRemote a, java.util.function.Consumer<String> note); }

    /** 批量下发的实时进度弹窗（每台一行） */
    private AlertDialog batchDialog;
    private TextView batchTv;
    private volatile boolean batchCancel = false;

    /**
     * 对所有存下的设备执行同一个动作。
     *
     * 原来是串行，一台离线要白等 15 秒，五六台就像卡死。现在 3 路并发、
     * 每台一行实时状态（排队 / 连接 / 推送百分比 / 结果），随时可以中断。
     */
    private void runOnAllDevices(final String what, final DevTask task) {
        final List<RemoteDevices.Dev> list = RemoteDevices.load(this);
        if (list.isEmpty()) { toast(t("还没有存设备")); return; }
        batchCancel = false;
        final String[] lines = new String[list.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = list.get(i).label() + t("：排队中");

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));
        batchTv = new TextView(this);
        batchTv.setTextSize(12);
        batchTv.setTextColor(Tools.textColor(this));
        batchTv.setText(joinLines(lines));
        batchTv.setTextIsSelectable(true);
        ScrollView sc = new ScrollView(this);
        sc.addView(batchTv);
        box.addView(sc, new LinearLayout.LayoutParams(-1, dp(220)));
        TextView tipTv = new TextView(this);
        tipTv.setTextSize(10.5f);
        tipTv.setTextColor(Tools.subTextColor(this));
        tipTv.setText(t("3 台并发，跑完自动断开；中途点「中断」会在当前这一步停下。"));
        box.addView(tipTv);

        batchDialog = new AlertDialog.Builder(this).setTitle(t("批量下发 · ") + what + " · " + list.size() + t(" 台"))
                .setView(box)
                .setPositiveButton(t("中断"), (d, w) -> {
                    batchCancel = true;
                    toast(t("已发中断，正在收尾"));
                })
                .setNegativeButton(t("收起"), null)
                .create();
        batchDialog.show();

        setState(t("批量下发中"), 0x33F59E0B);
        worker.submit(() -> {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(list.size());
            for (int i = 0; i < list.size(); i++) {
                final int idx = i;
                final RemoteDevices.Dev dev = list.get(i);
                pool.submit(() -> {
                    try {
                        if (batchCancel) {
                            lines[idx] = dev.label() + t("：已取消");
                            refreshBatch(lines);
                            return;
                        }
                        lines[idx] = dev.label() + t("：连接中…");
                        refreshBatch(lines);
                        AdbRemote tmp = new AdbRemote();
                        if (!connectSync(tmp, dev.host, dev.port, 15000)) {
                            lines[idx] = dev.label() + t("：连不上（") + tmp.lastError() + "）";
                            tmp.close();
                            return;
                        }
                        try {
                            String r = task.run(tmp, note -> {
                                lines[idx] = dev.label() + "：" + note;
                                refreshBatch(lines);
                            });
                            lines[idx] = dev.label() + "：" + (r == null ? t("完成") : r.trim());
                        } catch (Throwable t) {
                            lines[idx] = dev.label() + t("：出错 ") + t.getMessage();
                        } finally {
                            tmp.close();
                        }
                    } finally {
                        refreshBatch(lines);
                        latch.countDown();
                    }
                });
            }
            try { latch.await(); } catch (Throwable ignored) {}
            pool.shutdownNow();
            final String text = joinLines(lines);
            ui.post(() -> {
                setState(t("已连接"), 0x3310B981);
                if (batchTv != null) batchTv.setText(text);
                if (batchDialog != null) {
                    batchDialog.setTitle(t("批量完成 · ") + what);
                    try {
                        batchDialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(t("关闭"));
                    } catch (Throwable ignored) {}
                }
            });
        });
    }

    private String joinLines(String[] lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            if (l == null) continue;
            sb.append(l).append('\n');
        }
        return sb.toString().trim();
    }

    private void refreshBatch(final String[] lines) {
        final String t = joinLines(lines);
        ui.post(() -> { if (batchTv != null) batchTv.setText(t); });
    }

    private void batchPushApk(Uri uri) {
        java.io.File tmp = null;
        try {
            tmp = new java.io.File(getCacheDir(), "batch_" + System.currentTimeMillis() + ".apk");
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new java.io.FileOutputStream(tmp)) {
                if (in == null) throw new java.io.IOException(t("读不到所选安装包"));
                RemoteTransfer.copy(in, out);
            }
        } catch (Throwable t) {
            toast(t("读文件失败：") + t.getMessage());
            return;
        }
        final java.io.File apk = tmp;
        runOnAllDevices(t("装 APK"), (a, note) -> {
            try {
                note.accept(t("推送安装包 ") + RemoteFiles.human(apk.length()));
                RemoteTransfer.pushFile(a, apk, "/data/local/tmp/ik_push.apk", new RemoteTransfer.Progress() {
                    @Override public void onProgress(long done, long total) {
                        note.accept(t("推送 ") + RemoteTransfer.label(done, total));
                    }
                    @Override public boolean cancelled() { return batchCancel; }
                });
            } catch (Throwable t) {
                return t("推送失败：") + t.getMessage();
            }
            note.accept(t("安装中…"));
            String out = a.exec("pm install -r /data/local/tmp/ik_push.apk", 180000);
            a.exec("rm -f /data/local/tmp/ik_push.apk", 5000);
            String r = out == null ? "" : out.trim();
            if (r.contains("Success")) return t("安装成功");
            return r.isEmpty() ? t("无输出") : r;
        });
    }

    // ---------- 配对二维码 ----------

    private void showPairQr() {
        final String host = hostIn.getText().toString().trim();
        final int port = intOf(portIn, 5555, 1, 65535);
        if (host.isEmpty()) { toast(t("先把对方 IP 填上面")); return; }
        final String payload = "ikpair://" + host + ":" + port;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(8));
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(qrBitmap(payload, 560));
        box.addView(iv, new LinearLayout.LayoutParams(-1, dp(240)));
        TextView code = new TextView(this);
        code.setText(payload);
        code.setTextSize(13);
        code.setTextColor(Tools.textColor(this));
        code.setGravity(Gravity.CENTER);
        code.setPadding(0, dp(8), 0, dp(4));
        box.addView(code);
        TextView tip = new TextView(this);
        tip.setText(t("在另一台手机用「相册识别」或扫码工具读这个码，就能拿到地址和端口。")
                + t("首次连接仍要在被控机上点一次「允许调试」，这步谁也绕不过。"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(6), 0, 0);
        box.addView(tip);

        new AlertDialog.Builder(this)
                .setTitle(t("配对二维码"))
                .setView(box)
                .setPositiveButton(t("相册识别"), (d, w) -> pickPairImage())
                .setNeutralButton(t("复制配对串"), (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("ikpair", payload));
                    toast(t("已复制：") + payload);
                })
                .setNegativeButton(t("关闭"), null).show();
    }

    private Bitmap qrBitmap(String text, int size) {
        try {
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter()
                    .encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) px[y * size + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
            }
            return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            return null;
        }
    }

    private void pickPairImage() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(i, REQ_PICK_PAIR); } catch (Throwable t) { toast(t("打不开相册")); }
    }

    private void decodePair(Uri uri) {
        worker.submit(() -> {
            String text = "";
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                Bitmap bmp = BitmapFactory.decodeStream(in);
                if (bmp != null) {
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    int[] px = new int[w * h];
                    bmp.getPixels(px, 0, w, 0, 0, w, h);
                    com.google.zxing.BinaryBitmap bb = new com.google.zxing.BinaryBitmap(
                            new com.google.zxing.common.HybridBinarizer(
                                    new com.google.zxing.RGBLuminanceSource(w, h, px)));
                    com.google.zxing.Result r = new com.google.zxing.MultiFormatReader().decode(bb, null);
                    text = r == null ? "" : r.getText();
                }
            } catch (Throwable t) {
                text = "";
            }
            final String got = text == null ? "" : text.trim();
            ui.post(() -> {
                if (got.isEmpty()) { toast(t("这张图里没读出二维码")); return; }
                String body = got.startsWith("ikpair://") ? got.substring(9) : got;
                int idx = body.lastIndexOf(':');
                if (idx > 0) {
                    String h = body.substring(0, idx);
                    String p = body.substring(idx + 1);
                    hostIn.setText(h);
                    portIn.setText(p);
                    toast(t("已读取 ") + h + ":" + p);
                } else {
                    hostIn.setText(body);
                    toast(t("已读取 ") + body);
                }
            });
        });
    }

    // ---------- 文件管理 ----------

    private void fileBrowser(final String path) {
        pushRecent(path);
        worker.submit(() -> {
            final List<RemoteFiles.Entry> entries = RemoteFiles.list(adb, path);
            final String parent = RemoteFiles.parentOf(path);
            final List<String> items = new ArrayList<>();
            final List<Runnable> acts = new ArrayList<>();
            items.add(t("⬆ 上一级  ") + parent);
            acts.add(() -> fileBrowser(parent));
            for (RemoteFiles.Entry e : entries) {
                final String full = RemoteFiles.join(path, e.name);
                items.add(e.label());
                acts.add(() -> {
                    if (e.dir) fileBrowser(full);
                    else askDownload(full);
                });
            }
            items.add(t("🔍 搜索这一层及以下"));
            acts.add(() -> askSearch(path));
            items.add(t("⭐ 最近去过的目录"));
            acts.add(this::showRecent);
            items.add(t("＋ 新建文件夹"));
            acts.add(() -> askMkdir(path));
            items.add(t("✎ 重命名这一层"));
            acts.add(() -> askRename(path));
            items.add(t("🗑 删除这一层目录"));
            acts.add(() -> confirmDeleteDir(path));
            items.add(t("📦 整目录打包下载"));
            acts.add(() -> tarDownload(path));
            items.add(t("⬆ 上传文件到这里"));
            acts.add(() -> uploadTo(path));

            final String[] arr = items.toArray(new String[0]);
            final Runnable[] fa = acts.toArray(new Runnable[0]);
            ui.post(() -> new AlertDialog.Builder(this)
                    .setTitle(path + "（" + entries.size() + t(" 项）"))
                    .setItems(arr, (d, which) -> {
                        if (which >= 0 && which < fa.length && fa[which] != null) fa[which].run();
                    }).show());
        });
    }

    /** 记最近访问的目录，最多 10 条 */
    private void pushRecent(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) return;
        try {
            SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray old = new JSONArray(sp.getString("recent_dirs", "[]"));
            JSONArray now = new JSONArray();
            now.put(path);
            for (int i = 0; i < old.length() && now.length() < 10; i++) {
                String p = old.optString(i, "");
                if (!p.isEmpty() && !p.equals(path)) now.put(p);
            }
            sp.edit().putString("recent_dirs", now.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private void showRecent() {
        try {
            SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray a = new JSONArray(sp.getString("recent_dirs", "[]"));
            if (a.length() == 0) { toast(t("还没有记录")); return; }
            final List<String> items = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) items.add(a.optString(i, ""));
            items.add(t("🧹 清空记录"));
            final String[] arr = items.toArray(new String[0]);
            new AlertDialog.Builder(this).setTitle(t("最近去过的目录"))
                    .setItems(arr, (d, which) -> {
                        if (which == arr.length - 1) {
                            sp.edit().remove("recent_dirs").apply();
                            toast(t("已清空"));
                        } else {
                            fileBrowser(arr[which]);
                        }
                    }).show();
        } catch (Throwable t) {
            toast(t("读记录失败"));
        }
    }

    /** 在当前目录下按名字搜（-maxdepth 3，避免整盘扫太久） */
    private void askSearch(final String path) {
        EditText et = new EditText(this);
        et.setHint(t("文件名关键词，例如 mp4 / 微信"));
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this).setTitle(t("搜索 ") + path)
                .setView(et)
                .setPositiveButton(t("搜"), (d, w) -> {
                    String kw = et.getText().toString().trim();
                    if (kw.isEmpty()) return;
                    setState(t("搜索中"), 0x33F59E0B);
                    worker.submit(() -> {
                        String out = adb.exec("find " + RemoteFiles.quote(path)
                                + " -maxdepth 3 -iname '*" + kw.replace("'", "") + "*' 2>/dev/null | head -80", 20000);
                        List<String> hits = new ArrayList<>();
                        if (out != null) {
                            for (String line : out.split("\n")) {
                                line = line.trim();
                                if (!line.isEmpty()) hits.add(line);
                            }
                        }
                        final String[] arr = hits.toArray(new String[0]);
                        ui.post(() -> {
                            setState(t("已连接"), 0x3310B981);
                            if (arr.length == 0) { toast(t("没搜到")); return; }
                            new AlertDialog.Builder(this)
                                    .setTitle(t("找到 ") + arr.length + t(" 项"))
                                    .setItems(arr, (d2, w2) -> {
                                        String full = arr[w2];
                                        String name = full.substring(full.lastIndexOf('/') + 1);
                                        if (name.contains(".")) askDownload(full);
                                        else fileBrowser(full);
                                    }).show();
                        });
                    });
                })
                .setNegativeButton(t("取消"), null).show();
    }

    private void askMkdir(final String path) {
        EditText et = new EditText(this);
        et.setHint(t("新文件夹名"));
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this).setTitle(t("新建文件夹"))
                .setView(et)
                .setPositiveButton(t("创建"), (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) return;
                    worker.submit(() -> {
                        boolean ok = RemoteFiles.mkdir(adb, RemoteFiles.join(path, name));
                        ui.post(() -> { toast(ok ? t("已创建") : t("创建失败")); fileBrowser(path); });
                    });
                }).setNegativeButton(t("取消"), null).show();
    }

    private void askRename(final String path) {
        final String base = path.substring(path.lastIndexOf('/') + 1);
        if (base.isEmpty()) { toast(t("根目录不能改名")); return; }
        EditText et = new EditText(this);
        et.setText(base);
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this).setTitle(t("重命名"))
                .setView(et)
                .setPositiveButton(t("改"), (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) return;
                    final String to = RemoteFiles.join(RemoteFiles.parentOf(path), name);
                    worker.submit(() -> {
                        boolean ok = RemoteFiles.rename(adb, path, to);
                        ui.post(() -> { toast(ok ? t("已改名") : t("改名失败（可能没权限）")); fileBrowser(RemoteFiles.parentOf(path)); });
                    });
                }).setNegativeButton(t("取消"), null).show();
    }

    private void confirmDeleteDir(final String path) {
        if ("/sdcard".equals(path) || "/".equals(path)) { toast(t("这个目录不能删")); return; }
        new AlertDialog.Builder(this).setTitle(t("删除目录"))
                .setMessage(t("会连里面的文件一起删，删了找不回：\n") + path)
                .setPositiveButton(t("删掉"), (d, w) -> worker.submit(() -> {
                    boolean ok = RemoteFiles.delete(adb, path);
                    ui.post(() -> { toast(ok ? t("已删") : t("删除失败")); fileBrowser(RemoteFiles.parentOf(path)); });
                }))
                .setNegativeButton(t("算了"), null).show();
    }

    private void tarDownload(final String dir) {
        if (!ready()) return;
        setState(t("打包中"), 0x33F59E0B);
        worker.submit(() -> {
            String name = dir.substring(dir.lastIndexOf('/') + 1);
            if (name.isEmpty()) name = "sdcard";
            String tar = "/sdcard/" + name + "_" + System.currentTimeMillis() % 100000 + ".tar";
            String r = RemoteFiles.tarDir(adb, dir, tar);
            if (r == null) {
                ui.post(() -> { setState(t("已连接"), 0x3310B981); toast(t("打包失败：可能没装 tar 或者空间不足")); });
                return;
            }
            try {
                java.io.File outDir = getExternalFilesDir("remote");
                if (outDir == null) outDir = getFilesDir();
                RemoteTransfer.dir(outDir);
                java.io.File f = RemoteTransfer.uniqueFile(outDir, new java.io.File(tar).getName());
                RemoteTransfer.pullToFile(adb, tar, f, new RemoteTransfer.Progress() {
                    @Override public void onProgress(long done, long total) {
                        ui.post(() -> setState(t("打包下载 ") + RemoteTransfer.label(done, total), 0x33F59E0B));
                    }
                    @Override public boolean cancelled() { return isFinishing(); }
                });
                adb.exec("rm -f " + tar, 5000);
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    new AlertDialog.Builder(this).setTitle(t("打包完成"))
                            .setMessage(t("已存到本机：\n") + f.getAbsolutePath()
                                    + t("\n\n大小 ") + RemoteFiles.human(f.length())
                                    + t("\n在对方机器上的临时包已删掉。"))
                            .setPositiveButton(t("好"), null).show();
                });
            } catch (Throwable t) {
                ui.post(() -> { setState(t("已连接"), 0x3310B981); toast(t("拉回失败：") + t.getMessage()); });
            }
        });
    }

    private void uploadTo(final String dir) {
        pendingUploadDir = dir;
        pickFile(REQ_PICK_PUSH);
    }

    // ---------- 应用管理 ----------

    private void showAppMenu() {
        String[] items = {t("多选批量卸载"), t("多选批量强停"), t("多选批量清数据"), t("多选冻结 / 解冻"),
                t("导出已装 APK 到本机"), t("一键换机（导出清单与应用包）")};
        new AlertDialog.Builder(this).setTitle(t("应用管理"))
                .setItems(items, (d, w) -> {
                    if (w == 0) multiApp("uninstall");
                    else if (w == 1) multiApp("stop");
                    else if (w == 2) multiApp("clear");
                    else if (w == 3) multiApp("freeze");
                    else if (w == 4) exportApks();
                    else showMigrate();
                }).show();
    }

    private void multiApp(final String action) {
        worker.submit(() -> {
            final List<String> pkgs = RemoteApps.thirdParty(adb);
            if (pkgs.isEmpty()) { ui.post(() -> toast(t("没读到第三方应用"))); return; }
            final boolean[] checked = new boolean[pkgs.size()];
            ui.post(() -> {
                String title = "uninstall".equals(action) ? t("多选卸载")
                        : "stop".equals(action) ? t("多选强停")
                        : "clear".equals(action) ? t("多选清数据") : t("多选冻结");
                new AlertDialog.Builder(this)
                        .setTitle(title + t("（勾选后确认）"))
                        .setMultiChoiceItems(pkgs.toArray(new String[0]), checked, (d, which, isChecked) -> checked[which] = isChecked)
                        .setPositiveButton(t("执行"), (d, w) -> {
                            List<String> pick = new ArrayList<>();
                            for (int i = 0; i < checked.length; i++) if (checked[i]) pick.add(pkgs.get(i));
                            if (pick.isEmpty()) { toast(t("没勾")); return; }
                            if ("clear".equals(action)) confirmClear(pick);
                            else if ("uninstall".equals(action)) confirmUninstall(pick);
                            else runAppAction(action, pick);
                        })
                        .setNeutralButton(t("全选"), (d, w) -> {
                            for (int i = 0; i < checked.length; i++) checked[i] = true;
                            toast(t("已全选，再点一次进来执行"));
                        })
                        .setNegativeButton(t("取消"), null).show();
            });
        });
    }

    private void confirmClear(final List<String> pkgs) {
        new AlertDialog.Builder(this).setTitle(t("清数据会退出登录"))
                .setMessage(t("这 ") + pkgs.size() + t(" 个应用的数据会被清掉，登录状态和本地设置都没了。继续？"))
                .setPositiveButton(t("清"), (d, w) -> runAppAction("clear", pkgs))
                .setNegativeButton(t("取消"), null).show();
    }

    private void confirmUninstall(final List<String> pkgs) {
        new AlertDialog.Builder(this).setTitle(t("卸载 ") + pkgs.size() + t(" 个应用"))
                .setMessage(t("只卸当前用户，系统的还能恢复。继续？"))
                .setPositiveButton(t("卸"), (d, w) -> runAppAction("uninstall", pkgs))
                .setNegativeButton(t("取消"), null).show();
    }

    private void runAppAction(final String action, final List<String> pkgs) {
        setState(t("执行中"), 0x33F59E0B);
        worker.submit(() -> {
            StringBuilder sb = new StringBuilder();
            for (String p : pkgs) {
                String r;
                if ("uninstall".equals(action)) r = RemoteApps.uninstall(adb, p);
                else if ("stop".equals(action)) r = RemoteApps.forceStop(adb, p);
                else if ("clear".equals(action)) r = RemoteApps.clear(adb, p);
                else if ("freeze".equals(action)) {
                    // 已冻结就解冻，没冻结就冻结，一个入口两用
                    String state = adb.exec("pm list packages -d " + p, 8000);
                    boolean frozen = state != null && state.contains("package:" + p);
                    r = frozen ? RemoteApps.unfreeze(adb, p) : RemoteApps.freeze(adb, p);
                } else r = "";
                sb.append(p).append(" → ").append(r == null || r.trim().isEmpty() ? t("完成") : r.trim()).append('\n');
            }
            final String text = sb.toString().trim();
            ui.post(() -> {
                setState(t("已连接"), 0x3310B981);
                new AlertDialog.Builder(this).setTitle(t("结果"))
                        .setMessage(text)
                        .setPositiveButton(t("好"), null).show();
            });
        });
    }

    private void exportApks() {
        setState(t("导出中"), 0x33F59E0B);
        worker.submit(() -> {
            List<String> pkgs = RemoteApps.thirdParty(adb);
            java.io.File d0 = getExternalFilesDir("apk_export");
            final java.io.File dir = d0 != null ? d0 : getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            int ok = 0;
            StringBuilder fails = new StringBuilder();
            for (String p : pkgs) {
                String r = RemoteApps.exportApk(adb, p, dir, p + ".apk");
                if (r != null && r.startsWith("ok")) ok++;
                else fails.append(p).append(' ');
            }
            final int okN = ok;
            final int total = pkgs.size();
            final String failText = fails.toString().trim();
            ui.post(() -> {
                setState(t("已连接"), 0x3310B981);
                new AlertDialog.Builder(this).setTitle(t("导出完成"))
                        .setMessage(t("成功 ") + okN + " / " + total + t(" 个\n目录：") + dir.getAbsolutePath()
                                + (failText.isEmpty() ? "" : t("\n\n没导出的：") + failText))
                        .setPositiveButton(t("好"), null).show();
            });
        });
    }

    // ---------- 录屏 / 截图 ----------

    private void startScreenRecord() {
        final EditText et = numIn(60);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("录多少秒（系统单次最长 180 秒）")));
        box.addView(et);
        new AlertDialog.Builder(this).setTitle(t("远程录屏"))
                .setView(box)
                .setPositiveButton(t("开始"), (d, w) -> {
                    int sec = intOf(et, 60, 5, 180);
                    recordScreen(sec);
                })
                .setNegativeButton(t("取消"), null).show();
    }

    private void recordScreen(final int sec) {
        setState(t("录屏中 ") + sec + "s", 0x33EF4444);
        toast(t("正在录对方屏幕 ") + sec + t(" 秒，结束会自动拉回本机"));
        worker.submit(() -> {
            String remote = "/sdcard/ik_rec_" + System.currentTimeMillis() + ".mp4";
            adb.exec("screenrecord --time-limit " + sec + " --bit-rate 6000000 " + remote, sec * 1000 + 20000);
            try {
                java.io.File dir = getExternalFilesDir("record");
                if (dir == null) dir = getFilesDir();
                RemoteTransfer.dir(dir);
                java.io.File f = new java.io.File(dir, "rec_" + System.currentTimeMillis() + ".mp4");
                RemoteTransfer.pullToFile(adb, remote, f, new RemoteTransfer.Progress() {
                    @Override public void onProgress(long done, long total) {
                        ui.post(() -> setState(t("拉回录屏 ") + RemoteTransfer.label(done, total), 0x33EF4444));
                    }
                    @Override public boolean cancelled() { return isFinishing(); }
                });
                adb.exec("rm -f " + remote, 5000);
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    new AlertDialog.Builder(this).setTitle(t("录屏完成"))
                            .setMessage(t("已存到本机：\n") + f.getAbsolutePath()
                                    + t("\n大小 ") + RemoteFiles.human(f.length()))
                            .setPositiveButton(t("好"), null).show();
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState(t("已连接"), 0x3310B981);
                    toast(t("拉回失败：") + t.getMessage() + t("（对方可能不支持 screenrecord）"));
                });
            }
        });
    }

    private void quickShot() {
        if (!ready()) return;
        worker.submit(() -> {
            byte[] png = adb.screencap();
            if (png == null || png.length == 0) { ui.post(() -> toast(t("取画面失败"))); return; }
            try {
                java.io.File dir = getExternalFilesDir("shots");
                if (dir == null) dir = getFilesDir();
                if (!dir.exists()) dir.mkdirs();
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US);
                java.io.File file = new java.io.File(dir, "shot_" + f.format(new java.util.Date()) + ".png");
                try (OutputStream o = new java.io.FileOutputStream(file)) { o.write(png); }
                ui.post(() -> {
                    lastPng = png;
                    toast(t("已存 ") + file.getAbsolutePath());
                });
            } catch (Throwable t) {
                ui.post(() -> toast(t("保存失败")));
            }
        });
    }

    // ---------- 自动化（B 组） ----------

    private void showGroupB() {
        String[] items = {t("录制 / 回放（原来那套）"), t("脚本列表（回放 / 删除 / 定时）"),
                t("加一步 · 等界面出现文字"), t("加一步 · 找图点击"), t("加一步 · 纯等待"),
                t("查看 / 删除当前动作队列"), t("定时自动跑"), t("脚本模板库")};
        new AlertDialog.Builder(this).setTitle(t("自动化"))
                .setItems(items, (d, w) -> {
                    if (w == 0) showScriptMenu();
                    else if (w == 1) listScripts();
                    else if (w == 2) askWaitTextStep();
                    else if (w == 3) askFindTapStep();
                    else if (w == 4) askSleepStep();
                    else if (w == 5) editSteps();
                    else if (w == 6) showSchedule();
                    else showTemplates();
                }).show();
    }

    private void addStep(JSONObject o) {
        synchronized (recorded) { recorded.add(o); }
        int n = recorded.size();
        recordTv.setText(t("● 队列 ") + n);
        toast(t("已加一步，当前共 ") + n + t(" 步（去脚本列表可保存 / 回放）"));
    }

    private void askWaitTextStep() {
        final EditText text = new EditText(this);
        text.setHint(t("要等的文字，例如「签到成功」"));
        text.setTextColor(Tools.textColor(this));
        final EditText to = numIn(15);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("界面出现这段文字就往下走")));
        box.addView(text);
        box.addView(capOf(t("最多等几秒")));
        box.addView(to);
        new AlertDialog.Builder(this).setTitle(t("等界面文字"))
                .setView(box)
                .setPositiveButton(t("加入"), (d, w) -> {
                    String s = text.getText().toString().trim();
                    if (s.isEmpty()) { toast(t("文字不能空")); return; }
                    try {
                        JSONObject o = new JSONObject();
                        o.put("k", "waitText");
                        o.put("s", s);
                        o.put("to", intOf(to, 15, 2, 300) * 1000);
                        o.put("t", 0);
                        addStep(o);
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(t("取消"), null).show();
    }

    private void askFindTapStep() {
        final EditText to = numIn(15);
        final EditText th = numIn(86);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("最多等几秒")));
        box.addView(to);
        box.addView(capOf(t("相似度阈值（65~98，越低越宽松越容易点错）")));
        box.addView(th);
        new AlertDialog.Builder(this).setTitle(t("找图点击"))
                .setView(box)
                .setPositiveButton(t("下一步：选图"), (d, w) -> {
                    final int toSec = intOf(to, 15, 2, 300);
                    final int thV = intOf(th, 86, 65, 98);
                    tplCb = f -> {
                        try {
                            JSONObject o = new JSONObject();
                            o.put("k", "findTap");
                            o.put("img", f.getAbsolutePath());
                            o.put("to", toSec * 1000);
                            o.put("th", thV / 100.0);
                            o.put("t", 0);
                            addStep(o);
                        } catch (Throwable ignored) {}
                    };
                    toast(t("选一张要点的按钮截图（从相册选，尽量只包含按钮本身）"));
                    pickFile(REQ_PICK_TPL);
                })
                .setNegativeButton(t("取消"), null).show();
    }

    private void askSleepStep() {
        final EditText sec = numIn(3);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("等几秒")));
        box.addView(sec);
        new AlertDialog.Builder(this).setTitle(t("纯等待"))
                .setView(box)
                .setPositiveButton(t("加入"), (d, w) -> {
                    try {
                        JSONObject o = new JSONObject();
                        o.put("k", "sleep");
                        o.put("ms", intOf(sec, 3, 1, 600) * 1000);
                        o.put("t", 0);
                        addStep(o);
                    } catch (Throwable ignored) {}
                }).setNegativeButton(t("取消"), null).show();
    }

    private void editSteps() {
        final List<JSONObject> cur;
        synchronized (recorded) { cur = new ArrayList<>(recorded); }
        if (cur.isEmpty()) { toast(t("当前队列是空的")); return; }
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < cur.size(); i++) {
            JSONObject o = cur.get(i);
            String k = o.optString("k");
            String extra;
            if ("tap".equals(k)) extra = t("点 ") + o.optInt("x") + "," + o.optInt("y");
            else if ("swipe".equals(k)) extra = t("划 ") + o.optInt("y") + "→" + o.optInt("y2");
            else if ("key".equals(k)) extra = t("键 ") + o.optInt("c");
            else if ("text".equals(k)) extra = t("输入 ") + o.optString("s");
            else if ("sleep".equals(k)) extra = t("等 ") + (o.optInt("ms") / 1000) + t(" 秒");
            else if ("waitText".equals(k)) extra = t("等「") + o.optString("s") + "」";
            else if ("findTap".equals(k)) extra = t("找图点击");
            else extra = k;
            labels.add((i + 1) + ". " + extra);
        }
        labels.add(t("🗑 清空整个队列"));
        labels.add(t("💾 存成脚本"));
        final String[] arr = labels.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle(t("当前动作队列"))
                .setItems(arr, (d, which) -> {
                    if (which < cur.size()) {
                        new AlertDialog.Builder(this).setTitle(arr[which])
                                .setItems(new String[]{t("删掉这一步"), t("关掉")}, (d2, w2) -> {
                                    if (w2 == 0) {
                                        synchronized (recorded) {
                                            if (which < recorded.size()) recorded.remove(which);
                                        }
                                        recordTv.setText(t("● 队列 ") + recorded.size());
                                        toast(t("已删"));
                                    }
                                }).show();
                    } else if (which == cur.size()) {
                        synchronized (recorded) { recorded.clear(); }
                        recordTv.setText(t("● 队列 0"));
                        toast(t("已清空"));
                    } else {
                        saveScriptDialog(recorded.size());
                    }
                }).show();
    }

    private void showSchedule() {
        final List<JSONObject> cur;
        synchronized (recorded) { cur = new ArrayList<>(recorded); }
        if (cur.isEmpty()) { toast(t("当前队列是空的，先录或加几步")); return; }
        final String curName = ScriptScheduler.name(this);
        String[] items = {t("每天定时跑"), t("每 N 小时跑一次"), t("关掉定时"), t("说明")};
        new AlertDialog.Builder(this).setTitle(t("定时自动跑"))
                .setItems(items, (d, w) -> {
                    if (w == 0) askDaily(cur, curName);
                    else if (w == 1) askEveryHours(cur, curName);
                    else if (w == 2) {
                        ScriptScheduler.cancel(this);
                        toast(t("已关掉定时"));
                    } else {
                        new AlertDialog.Builder(this)
                                .setMessage(t("定时任务由 IK 自己的闹钟触发，到点在后台上连被控机跑一遍，顺便发一条通知。\n\n")
                                        + t("前提：被控机在线、同一 Wi-Fi 或已开放调试端口；本机没被系统冻结。\n")
                                        + t("Android 12 以上如果没给「精确闹钟」权限，会自动退成宽松时间（可能晚几分钟）。"))
                                .setPositiveButton(t("知道了"), null).show();
                    }
                }).show();
    }

    private void askDaily(final List<JSONObject> steps, final String name) {
        final EditText h = numIn(8);
        final EditText m = numIn(0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        LinearLayout a = new LinearLayout(this);
        a.setOrientation(LinearLayout.VERTICAL);
        a.addView(capOf(t("几点（0-23）")));
        a.addView(h);
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.addView(capOf(t("几分（0-59）")));
        b.addView(m);
        box.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        new AlertDialog.Builder(this).setTitle(t("每天几点跑"))
                .setView(box)
                .setPositiveButton(t("保存"), (d, w) -> {
                    int hh = intOf(h, 8, 0, 23), mm = intOf(m, 0, 0, 59);
                    JSONArray arr = new JSONArray();
                    for (JSONObject o : steps) arr.put(o);
                    String host = hostIn.getText().toString().trim();
                    ScriptScheduler.save(this, name, host, intOf(portIn, 5555, 1, 65535), arr, 1, hh, mm, 0);
                    boolean exact = ScriptScheduler.scheduleDaily(this, hh, mm);
                    toast(t("已定每天 ") + pad2(hh) + ":" + pad2(mm) + (exact ? "" : t("（宽松时间）")));
                }).setNegativeButton(t("取消"), null).show();
    }

    private void askEveryHours(final List<JSONObject> steps, final String name) {
        final EditText n = numIn(6);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("每几小时（1-24）")));
        box.addView(n);
        new AlertDialog.Builder(this).setTitle(t("每隔几小时"))
                .setView(box)
                .setPositiveButton(t("保存"), (d, w) -> {
                    int hours = intOf(n, 6, 1, 24);
                    JSONArray arr = new JSONArray();
                    for (JSONObject o : steps) arr.put(o);
                    String host = hostIn.getText().toString().trim();
                    ScriptScheduler.save(this, name, host, intOf(portIn, 5555, 1, 65535), arr, 1, 8, 0, hours);
                    boolean exact = ScriptScheduler.scheduleInterval(this, hours);
                    toast(t("已定每 ") + hours + t(" 小时跑一次") + (exact ? "" : t("（宽松时间）")));
                }).setNegativeButton(t("取消"), null).show();
    }

    private void showTemplates() {
        String[] items = {t("签到类 · 打开 App → 等首页 → 点签到位置"),
                t("浏览类 · 打开 App → 定时上滑 N 次"),
                t("锁屏 / 解锁"), t("清空队列")};
        new AlertDialog.Builder(this).setTitle(t("模板库"))
                .setItems(items, (d, w) -> {
                    if (w == 0) tplSign();
                    else if (w == 1) tplBrowse();
                    else if (w == 2) tplLock();
                    else {
                        synchronized (recorded) { recorded.clear(); }
                        recordTv.setText(t("● 队列 0"));
                        toast(t("已清空"));
                    }
                }).show();
    }

    private void tplSign() {
        EditText pkg = new EditText(this);
        pkg.setHint(t("包名，例如 com.tencent.mm"));
        pkg.setTextColor(Tools.textColor(this));
        EditText wait = new EditText(this);
        wait.setHint(t("首页上的文字，例如「微信」"));
        wait.setTextColor(Tools.textColor(this));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("要打开哪个 App")));
        box.addView(pkg);
        box.addView(capOf(t("等它出现什么文字（可留空）")));
        box.addView(wait);
        new AlertDialog.Builder(this).setTitle(t("签到类模板"))
                .setView(box)
                .setPositiveButton(t("生成"), (d, w) -> {
                    String p = pkg.getText().toString().trim();
                    if (p.isEmpty()) { toast(t("包名不能空")); return; }
                    try {
                        JSONObject open = new JSONObject();
                        open.put("k", "sleep"); open.put("ms", 2500); open.put("t", 0);
                        JSONObject wt = new JSONObject();
                        String txt = wait.getText().toString().trim();
                        if (!txt.isEmpty()) {
                            wt.put("k", "waitText"); wt.put("s", txt); wt.put("to", 12000); wt.put("t", 0);
                        }
                        synchronized (recorded) {
                            recorded.clear();
                            if (wt.length() > 0) recorded.add(wt);
                            recorded.add(open);
                        }
                        // 打开 App 这一步靠命令下发，脚本里没有「启动应用」类型，用一次 findTap 前的等待代替
                        recordTv.setText(t("● 队列 ") + recorded.size());
                        toast(t("模板已生成。先在对方机上把 App 打开，再回放本脚本；点签到按钮请用「找图点击」补一步"));
                    } catch (Throwable ignored) {}
                }).setNegativeButton(t("取消"), null).show();
    }

    private void tplBrowse() {
        final EditText n = numIn(10);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(capOf(t("上滑几次")));
        box.addView(n);
        new AlertDialog.Builder(this).setTitle(t("浏览类模板"))
                .setView(box)
                .setPositiveButton(t("生成"), (d, w) -> {
                    int times = intOf(n, 10, 1, 200);
                    int W = devW > 0 ? devW : 1080;
                    int H = devH > 0 ? devH : 2400;
                    try {
                        synchronized (recorded) {
                            recorded.clear();
                            for (int i = 0; i < times; i++) {
                                JSONObject o = new JSONObject();
                                o.put("k", "swipe");
                                o.put("x", W / 2);
                                o.put("y", (int) (H * 0.78));
                                o.put("x2", W / 2);
                                o.put("y2", (int) (H * 0.26));
                                o.put("d", 260);
                                o.put("t", i * 4000);
                                recorded.add(o);
                            }
                        }
                        recordTv.setText(t("● 队列 ") + recorded.size());
                        toast(t("已生成 ") + times + t(" 次上滑"));
                    } catch (Throwable ignored) {}
                }).setNegativeButton(t("取消"), null).show();
    }

    private void tplLock() {
        try {
            synchronized (recorded) {
                recorded.clear();
                JSONObject k = new JSONObject();
                k.put("k", "key"); k.put("c", 26); k.put("t", 0);
                JSONObject s = new JSONObject();
                s.put("k", "sleep"); s.put("ms", 800); s.put("t", 800);
                JSONObject k2 = new JSONObject();
                k2.put("k", "key"); k2.put("c", 26); k2.put("t", 1600);
                recorded.add(k); recorded.add(s); recorded.add(k2);
            }
            recordTv.setText(t("● 队列 3"));
            toast(t("锁屏 / 亮屏模板已生成"));
        } catch (Throwable ignored) {}
    }

    // ---------- 多平台专区（C 组） ----------

    private void showGroupC() {
        String[] items = new String[PlatformRemote.ALL.length + 1];
        for (int i = 0; i < PlatformRemote.ALL.length; i++) {
            items[i] = PlatformRemote.ALL[i].label() + t(" 专区");
        }
        items[PlatformRemote.ALL.length] = t("说明：各平台差异");
        new AlertDialog.Builder(this).setTitle(t("多平台专区"))
                .setItems(items, (d, w) -> {
                    if (w < PlatformRemote.ALL.length) {
                        if (ready()) showPlatformPanel(PlatformRemote.ALL[w]);
                    } else {
                        new AlertDialog.Builder(this)
                                .setMessage(t("抖音：双击点赞最稳，评论走剪贴板（被控机装了 IK 才能发中文）。\n\n")
                                        + t("快手：极速版包名不同，面板会自动认；点赞逻辑同抖音。\n\n")
                                        + t("小红书：双击也能点赞，但爱心在左下，关注按钮在作者头像旁，三个校准点建议重新点一遍。\n\n")
                                        + t("视频号：在微信里，自动化只能接管「已经进入视频号」之后的滑动和点赞，")
                                        + t("第一次要你手动进「发现 → 视频号」。\n\n")
                                        + t("纯 ADB 读不到这些 App 的内部数据（播放量、粉丝），只能读到界面上显示出来的文字。"))
                                .setPositiveButton(t("知道了"), null).show();
                    }
                }).show();
    }

    private void showPlatformPanel(final PlatformRemote.Platform p) {
        final SharedPreferences sp = getSharedPreferences("ik_platform_" + p.key, Context.MODE_PRIVATE);
        final PlatformRemote.Config cfg = new PlatformRemote.Config();
        cfg.count = sp.getInt("count", 20);
        cfg.staySec = sp.getInt("stay", 6);
        cfg.likePct = sp.getInt("like", 30);
        cfg.followPct = sp.getInt("follow", 0);
        cfg.favPct = sp.getInt("fav", 0);
        cfg.commentPct = sp.getInt("comment", 0);
        cfg.comment = sp.getString("commentText", "");
        cfg.keyword = sp.getString("keyword", "");
        cfg.skipLiked = sp.getBoolean("skipLiked", true);
        cfg.followX = sp.getFloat("fx", -1);
        cfg.followY = sp.getFloat("fy", -1);
        cfg.favX = sp.getFloat("vx", -1);
        cfg.favY = sp.getFloat("vy", -1);
        cfg.commentX = sp.getFloat("cx", -1);
        cfg.commentY = sp.getFloat("cy", -1);

        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(16));
        box.setBackgroundColor(0xF5070B12);

        TextView title = new TextView(this);
        title.setText(p.label() + t(" · 远程刷"));
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText(p.hint());
        sub.setTextSize(11);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, dp(8));
        box.addView(sub);

        final EditText countIn = numIn(cfg.count);
        final EditText stayIn = numIn(cfg.staySec);
        box.addView(twoCol(t("刷几条"), countIn, t("每条停留（秒）"), stayIn));

        final EditText likeIn = numIn(cfg.likePct);
        final EditText followIn = numIn(cfg.followPct);
        box.addView(twoCol(t("点赞概率 %"), likeIn, t("关注概率 %"), followIn));

        final EditText favIn = numIn(cfg.favPct);
        final EditText commentIn = numIn(cfg.commentPct);
        box.addView(twoCol(t("收藏概率 %"), favIn, t("评论概率 %"), commentIn));

        final EditText kwIn = new EditText(this);
        kwIn.setHint(t("只有界面出现这个词才互动，例如 抽奖"));
        kwIn.setText(cfg.keyword);
        kwIn.setHintTextColor(Tools.subTextColor(this));
        kwIn.setTextColor(Tools.textColor(this));
        kwIn.setTextSize(13);
        kwIn.setBackground(Tools.liquidGlassCard(this, 10));
        kwIn.setPadding(dp(10), dp(7), dp(10), dp(7));
        box.addView(capOf(t("关键词筛选（可留空）")));
        box.addView(kwIn);

        final EditText cmIn = new EditText(this);
        cmIn.setHint(t("评论内容，中文需要被控机装 IK"));
        cmIn.setText(cfg.comment);
        cmIn.setHintTextColor(Tools.subTextColor(this));
        cmIn.setTextColor(Tools.textColor(this));
        cmIn.setTextSize(13);
        cmIn.setBackground(Tools.liquidGlassCard(this, 10));
        cmIn.setPadding(dp(10), dp(7), dp(10), dp(7));
        box.addView(capOf(t("评论内容")));
        box.addView(cmIn);

        final android.widget.CheckBox skip = new android.widget.CheckBox(this);
        skip.setText(t("界面显示已赞就跳过（多花一次读界面，但不会重复点）"));
        skip.setTextSize(12);
        skip.setTextColor(Tools.subTextColor(this));
        skip.setChecked(cfg.skipLiked);
        box.addView(skip);

        LinearLayout calibRow = new LinearLayout(this);
        calibRow.setGravity(Gravity.CENTER);
        String[] calibNames = {t("关注点"), t("收藏点"), t("评论点")};
        final String[] calibKeys = {"follow", "fav", "comment"};
        final String keyPre = p.key;
        for (int i = 0; i < 3; i++) {
            final String ck = calibKeys[i];
            TextView b = pillBtn(calibNames[i], 0x33A78BFA);
            b.setTextSize(11.5f);
            b.setOnClickListener(v -> {
                calibPlatformKey = keyPre;
                startCalib(ck, t("点") + p.label() + t("的") + calibNames[keyOf(ck)] + t("按钮位置"));
                if (douyinDialog != null) douyinDialog.dismiss();
            });
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1f);
            lp2.setMargins(dp(2), dp(8), dp(2), 0);
            calibRow.addView(b, lp2);
        }
        box.addView(calibRow);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setGravity(Gravity.CENTER);
        TextView open = pillBtn(t("打开") + p.label(), 0x3322D3EE);
        open.setOnClickListener(v -> douyinWorker.submit(() -> {
            String pkg = PlatformRemote.installed(adb, p);
            if (pkg.isEmpty()) { ui.post(() -> toast(t("被控机没装") + p.label())); return; }
            PlatformRemote.launch(adb, pkg);
            ui.post(() -> toast(t("已拉起 ") + p.label()));
        }));
        TextView grab = pillBtn(t("抓当前作品"), 0x3310B981);
        grab.setOnClickListener(v -> douyinWorker.submit(() -> {
            String link = PlatformRemote.grabLink(adb, p);
            ui.post(() -> {
                if (link.isEmpty()) toast(t("这一页没读到作品链接"));
                else showGrabResult(link);
            });
        }));
        TextView grabMany = pillBtn(t("批量抓主页"), 0x33F59E0B);
        grabMany.setTextSize(11.5f);
        grabMany.setOnClickListener(v -> douyinWorker.submit(() -> {
            int W = devW > 0 ? devW : 1080;
            int H = devH > 0 ? devH : 2400;
            List<String> links = PlatformRemote.grabMany(adb, p, 20, W, H,
                    douyinStop, s -> ui.post(() -> setState(s, 0x44FE2C55)));
            ui.post(() -> showManyResult(p, links));
        }));
        for (View v : new View[]{open, grab, grabMany}) {
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1f);
            lp2.setMargins(dp(2), dp(10), dp(2), 0);
            actionRow.addView(v, lp2);
        }
        box.addView(actionRow);

        final TextView status = new TextView(this);
        status.setText(t("空闲"));
        status.setTextSize(11);
        status.setTextColor(Tools.subTextColor(this));
        status.setPadding(0, dp(10), 0, dp(4));
        box.addView(status);
        platformStatusTv = status;

        LinearLayout runRow = new LinearLayout(this);
        runRow.setGravity(Gravity.CENTER);
        TextView start = pillBtn(t("开始刷"), 0x44FE2C55);
        start.setOnClickListener(v -> {
            cfg.count = intOf(countIn, 20, 1, 500);
            cfg.staySec = intOf(stayIn, 6, 1, 120);
            cfg.likePct = intOf(likeIn, 30, 0, 100);
            cfg.followPct = intOf(followIn, 0, 0, 100);
            cfg.favPct = intOf(favIn, 0, 0, 100);
            cfg.commentPct = intOf(commentIn, 0, 0, 100);
            cfg.comment = cmIn.getText().toString().trim();
            cfg.keyword = kwIn.getText().toString().trim();
            cfg.skipLiked = skip.isChecked();
            sp.edit().putInt("count", cfg.count).putInt("stay", cfg.staySec)
                    .putInt("like", cfg.likePct).putInt("follow", cfg.followPct)
                    .putInt("fav", cfg.favPct).putInt("comment", cfg.commentPct)
                    .putString("commentText", cfg.comment).putString("keyword", cfg.keyword)
                    .putBoolean("skipLiked", cfg.skipLiked).apply();
            startPlatformRun(p, cfg, status);
        });
        TextView stop = pillBtn(t("停止"), 0x33EF4444);
        stop.setOnClickListener(v -> {
            douyinStop.set(true);
            toast(t("已发停止信号"));
        });
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, -2, 1f);
        lp3.setMargins(dp(2), dp(6), dp(2), 0);
        runRow.addView(start, lp3);
        LinearLayout.LayoutParams lp4 = new LinearLayout.LayoutParams(0, -2, 1f);
        lp4.setMargins(dp(2), dp(6), dp(2), 0);
        runRow.addView(stop, lp4);
        box.addView(runRow);

        TextView close = pillBtn(t("关闭"), 0x22FFFFFF);
        close.setOnClickListener(v -> {
            if (douyinDialog != null) douyinDialog.dismiss();
        });
        LinearLayout.LayoutParams lp5 = new LinearLayout.LayoutParams(-1, -2);
        lp5.setMargins(0, dp(12), 0, 0);
        box.addView(close, lp5);

        sc.addView(box);
        douyinDialog = new AlertDialog.Builder(this).setView(sc).create();
        douyinDialog.show();
    }

    private int keyOf(String k) {
        if ("follow".equals(k)) return 0;
        if ("fav".equals(k)) return 1;
        return 2;
    }

    private void startPlatformRun(final PlatformRemote.Platform p, final PlatformRemote.Config cfg,
                                  final TextView status) {
        if (douyinRunning) { toast(t("已经在跑了")); return; }
        douyinRunning = true;
        douyinStop.set(false);
        final int W = devW > 0 ? devW : 1080;
        final int H = devH > 0 ? devH : 2400;
        setState(p.label() + t("刷起"), 0x44FE2C55);
        douyinWorker.submit(() -> PlatformRemote.run(adb, p, cfg, W, H, douyinStop,
                step -> ui.post(() -> {
                    setState(step, 0x44FE2C55);
                    if (status != null) status.setText(step);
                }),
                (ok, msg) -> ui.post(() -> {
                    douyinRunning = false;
                    toast(msg);
                    if (status != null) status.setText(msg);
                    setState(t("已连接"), 0x3310B981);
                })));
    }

    private void showManyResult(final PlatformRemote.Platform p, final List<String> links) {
        if (links == null || links.isEmpty()) { toast(t("没抓到链接")); return; }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < links.size(); i++) sb.append(i + 1).append(". ").append(links.get(i)).append('\n');
        new AlertDialog.Builder(this)
                .setTitle(p.label() + t(" · 抓到 ") + links.size() + t(" 条"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(t("全部复制"), (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("links", sb.toString()));
                    toast(t("已复制"));
                })
                .setNegativeButton(t("关闭"), null).show();
    }

    // ---------- 监控与体检（D 组） ----------

    private void showGroupD() {
        String[] items = {t("实时性能面板（快档 1.5 秒 / 慢档 6 秒）"), t("远程系统开关（音量 / 亮度 / Wi-Fi / 蓝牙 / 飞行 / 定位）"),
                t("读通知"), t("一键换机"), t("触摸四角校准（点不准时用）")};
        new AlertDialog.Builder(this).setTitle(t("监控与体检"))
                .setItems(items, (d, w) -> {
                    if (w == 0) { if (ready()) showPerf(); }
                    else if (w == 1) { if (ready()) showSwitches(); }
                    else if (w == 2) { if (ready()) showNotifs(); }
                    else if (w == 3) showMigrate();
                    else showTouchCalib();
                }).show();
    }

    private void showPerf() {
        final TextView tv = new TextView(this);
        tv.setTextSize(11.5f);
        tv.setTextColor(Tools.textColor(this));
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setTextIsSelectable(true);
        tv.setText(t("读取中…"));
        ScrollView sc = new ScrollView(this);
        sc.addView(tv);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(t("被控机体检"))
                .setView(sc)
                .setPositiveButton(t("关闭"), null)
                .setNeutralButton(t("导出文本"), (d, w) -> exportText("perf", tv.getText().toString()))
                .create();
        perfDialog = dlg;
        perfTv = tv;
        dlg.setOnDismissListener(d -> stopPerf());
        dlg.show();
        startPerf();
    }

    /**
     * 体检面板分频。
     *
     * 原来 2 秒跑一次全量 dumpsys（温度 + 存储 + 电池 + 前台应用），
     * 一次十来回 shell，被控机自己先卡起来。现在拆两档：
     * 快档 1.5 秒（前台应用 / 电池 / 负载 / 内存 / 频率），
     * 慢档 6 秒一次（温度 / 存储 / 进程数），两段拼在一屏显示。
     */
    private void startPerf() {
        stopPerf();
        perfRunning = true;
        perfThread = new Thread(() -> {
            String slowText = "";
            int tick = 0;
            while (perfRunning) {
                try {
                    String fast = RemoteMonitor.snapshotFast(adb);
                    if (tick % 4 == 0) slowText = RemoteMonitor.snapshotSlow(adb);
                    final String text = slowText.isEmpty() ? fast : (fast + "\n" + slowText);
                    ui.post(() -> {
                        if (perfTv != null) perfTv.setText(text);
                    });
                } catch (Throwable t) {
                    ui.post(this::stopPerf);
                    return;
                }
                tick++;
                for (int i = 0; i < 15 && perfRunning; i++) {
                    try { Thread.sleep(100); } catch (InterruptedException e) { break; }
                }
            }
        }, "ik-perf");
        perfThread.start();
    }

    private void stopPerf() {
        perfRunning = false;
        if (perfThread != null) {
            perfThread.interrupt();
            perfThread = null;
        }
    }

    private void exportText(String tag, String content) {
        try {
            java.io.File dir = getFilesDir();
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US);
            java.io.File file = new java.io.File(dir, tag + "_" + f.format(new java.util.Date()) + ".txt");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(file)) {
                o.write(content.getBytes("UTF-8"));
            }
            toast(t("已导出 ") + file.getAbsolutePath());
        } catch (Throwable t) {
            toast(t("导出失败"));
        }
    }

    private void showSwitches() {
        String[] items = {t("音量设成 30%"), t("音量设成 60%"), t("音量设成 100%"), t("亮度设成 30%"), t("亮度设成 70%"),
                t("开 Wi-Fi"), t("关 Wi-Fi"), t("开蓝牙"), t("关蓝牙"), t("开飞行模式"), t("关飞行模式"), t("开定位"), t("关定位")};
        new AlertDialog.Builder(this).setTitle(t("远程开关"))
                .setItems(items, (d, w) -> worker.submit(() -> {
                    String r;
                    if (w == 0) r = RemoteMonitor.volume(adb, 30);
                    else if (w == 1) r = RemoteMonitor.volume(adb, 60);
                    else if (w == 2) r = RemoteMonitor.volume(adb, 100);
                    else if (w == 3) r = RemoteMonitor.brightness(adb, 30);
                    else if (w == 4) r = RemoteMonitor.brightness(adb, 70);
                    else if (w == 5) r = RemoteMonitor.wifi(adb, true);
                    else if (w == 6) r = RemoteMonitor.wifi(adb, false);
                    else if (w == 7) r = RemoteMonitor.bluetooth(adb, true);
                    else if (w == 8) r = RemoteMonitor.bluetooth(adb, false);
                    else if (w == 9) r = RemoteMonitor.airplane(adb, true);
                    else if (w == 10) r = RemoteMonitor.airplane(adb, false);
                    else if (w == 11) r = RemoteMonitor.location(adb, true);
                    else r = RemoteMonitor.location(adb, false);
                    final String msg = r;
                    ui.post(() -> toast(msg));
                })).show();
    }

    private void showNotifs() {
        toast(t("读通知中…"));
        worker.submit(() -> {
            final String text = RemoteMonitor.notifications(adb, 20);
            ui.post(() -> new AlertDialog.Builder(this)
                    .setTitle(t("通知"))
                    .setMessage(text)
                    .setPositiveButton(t("关闭"), null)
                    .setNeutralButton(t("导出文本"), (d, w) -> exportText("notif", text))
                    .show());
        });
    }

    private void showMigrate() {
        new AlertDialog.Builder(this)
                .setMessage(t("一键换机 = 把被控机上的第三方应用清单和安装包搬到本机目录，之后可以再推给新手机。\n\n")
                        + t("不含应用数据（聊天记录、登录状态都在应用私有目录里，纯 ADB 拿不到，除非被控机开了 root 或 IK 无障碍）。\n\n")
                        + t("过程要逐个 pull 安装包，装得多会比较慢，建议只导要的。"))
                .setPositiveButton(t("开始导出"), (d, w) -> {
                    if (!ready()) return;
                    exportApks();
                })
                .setNegativeButton(t("取消"), null).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mirroring) stopMirror();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adb.isReady() && !mirroring) startMirror();
    }

    @Override
    protected void onDestroy() {
        stopStatus();
        try { ui.removeCallbacksAndMessages(null); } catch (Throwable ignored) {}
        playing = false;
        recording = false;
        perfRunning = false;
        if (perfDialog != null) {
            try { perfDialog.dismiss(); } catch (Throwable ignored) {}
        }
        stopPerf();
        stopMirror();
        douyinStop.set(true);
        douyinWorker.shutdownNow();
        inputAdb.close();
        adb.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
