package com.roomarchive.server;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 无线调试工作台：
 * 1. 按 Android 版本分流：7~10 只能 USB / root；11+ 才有系统无线调试与配对码。
 * 2. 真实读取网络、本机 IP、系统无线调试开关、adbd TLS/TCP 端口。
 * 3. 用 NsdManager 扫描局域网里的 _adb-tls-connect / _adb-tls-pairing 服务，拿真实动态端口。
 * 4. 生成电脑端 adb pair / adb connect / adb devices 命令，支持复制。
 * 5. Shizuku 四态 + 冻结 / Sui / root 识别、授权失败入口、电池白名单入口。
 * 6. 提供受限的 Shizuku Shell 控制台（不是 ADB，不冒充 ADB）。
 */
public class WirelessDebugActivity extends BaseActivity {

    private static final String SVC_CONNECT = "_adb-tls-connect._tcp.";
    private static final String SVC_PAIR = "_adb-tls-pairing._tcp.";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final ExecutorService binderExecutor = Executors.newSingleThreadExecutor();

    private TextView stateTitle, stateDetail, diagnoseText;
    private Button btnPrimary, btnSecondary;
    private LinearLayout stepBox;

    private TextView netText, switchText, portText, pairPortText;
    private Button scanBtn, enableWirelessBtn;

    private EditText connectPortInput, pairPortInput, pairCodeInput;
    private Button copyConnectBtn, copyPairBtn, copyDevicesBtn;
    private TextView cmdPreview;

    private EditText shellInput;
    private Button shellRunBtn;
    private TextView shellOutput;

    private LinearLayout pairBox;
    private Button batteryBtn, detailBtn;
    private TextView shizukuMetaText, batteryStateText;

    private boolean polling = false;
    private boolean destroyed = false;
    private boolean authRetryDone = false;   // 待授权时只自动重试一次，避免状态来回跳
    private String lastStateKey = "";
    private String lastDiagnosis = "";
    private String lastNetLine = "", lastSwitchLine = "", lastPortLine = "", lastPairLine = "";
    private boolean binderPullInFlight = false;
    private long lastBinderPullAt = 0L;
    private boolean rootChecked = false;
    private boolean rootAvailable = false;
    private boolean rootChecking = false;
    private boolean fallbackMode = false;

    private boolean refreshInFlight = false;
    private boolean refreshPending = false;
    private long refreshGeneration = 0L;
    private Snapshot snap = new Snapshot();

    private NsdManager nsdManager;
    private NsdManager.DiscoveryListener connectDiscovery, pairDiscovery;
    private WifiManager.MulticastLock multicastLock;
    private volatile boolean discovering = false;
    private boolean connectDiscoveryFailed = false, pairDiscoveryFailed = false;
    private final Set<String> resolving = Collections.synchronizedSet(new HashSet<>());
    private final java.util.ArrayDeque<ResolveReq> resolveQueue = new java.util.ArrayDeque<>();
    private boolean resolvingOne = false;
    private volatile int scanGeneration = 0;
    private volatile int discoveredConnectPort = -1;
    private volatile int discoveredPairPort = -1;
    private String discoveredConnectHost, discoveredPairHost;
    private int otherDeviceServices = 0;
    private Runnable scanTimeout;
    private boolean autoScanDone = false;
    private boolean scanAuto = false;
    /** 自动扫描失败后的退避重试次数（0/1/2） */
    private int autoScanRetry = 0;
    private boolean portsStale = false;

    private ConnectivityManager.NetworkCallback networkCallback;
    private String lastNetworkKey = "";
    private boolean networkCallbackReady = false;
    private boolean resumed = false;

    /** 一次后台探测的结果；所有 UI 只读它，避免在 UI 线程 spawn getprop / su / binder。 */
    private static final class Snapshot {
        boolean wifi;
        String networkLabel = I18n.t("网络状态未知");
        WirelessDebugHelper.NetInfo net = new WirelessDebugHelper.NetInfo();
        int wirelessEnabled = -1;
        int tlsPort = -1;
        int tcpPort = -1;
        boolean shizukuInstalled;
        boolean clientPermissionDeclared;
        boolean shizukuConnected;
        boolean shizukuAuthorized;
        boolean frozen;
        boolean sui;
        String shizukuAppVersion;
        int shizukuServiceVersion = -1;
        boolean batteryIgnoring;
        String rootManager;
        int userId;
        String ip() { return net != null ? net.ip : null; }
        boolean lan() { return net != null && net.hasLan(); }
    }

    private App.ShizukuStateListener shizukuListener;
    private rikka.shizuku.Shizuku.OnRequestPermissionResultListener permissionListener;
    private final Runnable pollRunnable = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("无线调试"));
        try {
            buildUi();
        } catch (Throwable t) {
            Log.w("IKWldbg", "buildUi failed", t);
            buildFallback(t);
            return;
        }
        permissionListener = new rikka.shizuku.Shizuku.OnRequestPermissionResultListener() {
            @Override
            public void onRequestPermissionResult(final int requestCode, final int grantResult) {
                if (requestCode != ShizukuManager.REQ_PERMISSION) return;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(WirelessDebugActivity.this,
                                grantResult == PackageManager.PERMISSION_GRANTED
                                        ? I18n.t("授权成功，Shizuku 功能可用")
                                        : I18n.t("授权被拒绝。若不再弹窗，去 Shizuku → 授权管理里移除本应用后重新授权"),
                                Toast.LENGTH_LONG).show();
                        refresh();
                    }
                });
            }
        };
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(permissionListener);
        } catch (Throwable t) {
            Log.w("IKWldbg", "add permission listener failed", t);
        }
        shizukuListener = new App.ShizukuStateListener() {
            @Override public void onShizukuBinderChanged(boolean connected) {
                runOnUiThread(new Runnable() {
                    @Override public void run() { refresh(); }
                });
            }
        };
        try {
            App.addShizukuListener(shizukuListener);
        } catch (Throwable t) {
            Log.w("IKWldbg", "add app listener failed", t);
        }
        registerNetworkCallback();
        checkRootOnce();
        restorePorts();
        refresh();
        pullBinderAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (fallbackMode) return;
        resumed = true;
        authRetryDone = false;
        App.resumeCheck();
        refresh();
        pullBinderAsync();
        startPolling();
    }

    @Override
    protected void onPause() {
        resumed = false;
        stopPolling();
        stopDiscovery();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        refreshGeneration++;
        stopPolling();
        stopDiscovery();
        unregisterNetworkCallback();
        io.shutdownNow();
        binderExecutor.shutdownNow();
        if (permissionListener != null) {
            try { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(permissionListener); }
            catch (Throwable ignored) {}
            permissionListener = null;
        }
        if (shizukuListener != null) {
            App.removeShizukuListener(shizukuListener);
            shizukuListener = null;
        }
        super.onDestroy();
    }

    // ================= UI =================

    /** 页面构建失败时也要能打开：给一个最小可用页，至少能进系统设置。 */
    private void buildFallback(Throwable error) {
        fallbackMode = true;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(28));

        TextView title = Tools.pageTitle(this, I18n.t("无线调试"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView msg = new TextView(this);
        msg.setText(I18n.t("页面加载出错了，但系统无线调试还能从这里进。\n\n")
                + (error == null ? I18n.t("未知错误") : (error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : "：" + error.getMessage())))
                + I18n.t("\n\n先点下面「打开系统无线调试」，或在开发者选项里手动打开无线调试。"));
        msg.setTextSize(13);
        msg.setTextColor(Tools.textColor(this));
        msg.setLineSpacing(dp(3), 1.0f);
        msg.setPadding(0, dp(12), 0, dp(8));
        root.addView(msg);

        TextView openSys = actionButton(I18n.t("打开系统无线调试"), true, 48);
        openSys.setOnClickListener(v -> openWirelessDebugSettings());
        root.addView(openSys, topLp(10));

        TextView openShizuku = actionButton(I18n.t("打开 Shizuku"), false, 44);
        openShizuku.setOnClickListener(v -> ShizukuManager.openShizuku(this));
        root.addView(openShizuku, topLp(8));

        TextView openDev = actionButton(I18n.t("打开开发者选项"), false, 44);
        openDev.setOnClickListener(v -> openDevSettings());
        root.addView(openDev, topLp(8));

        scroll.addView(root);
        setContentView(scroll);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(18));

        TextView title = Tools.pageTitle(this, I18n.t("无线调试"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(I18n.t("Shizuku 激活 · 端口扫描 · 电脑 adb 命令"));
        subtitle.setTextSize(12);
        subtitle.setTextColor(Tools.subTextColor(this));
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(6), 0, 0);
        root.addView(subtitle);

        root.addView(buildStateCard(), cardLp(16));
        root.addView(buildCorePromo(), cardLp(12));
        root.addView(buildNetworkCard(), cardLp(12));
        root.addView(buildCommandCard(), cardLp(12));
        stepBox = glassCard();
        root.addView(stepBox, cardLp(12));
        root.addView(buildShizukuCard(), cardLp(12));
        root.addView(buildShellCard(), cardLp(12));
        root.addView(buildSecurityCard(), cardLp(12));

        root.addView(spacer(18));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    private LinearLayout buildStateCard() {
        LinearLayout card = glassCard();
        card.setMinimumHeight(dp(150));

        stateTitle = new TextView(this);
        stateTitle.setText(I18n.t("正在检测…"));
        stateTitle.setTextSize(20);
        stateTitle.setTypeface(Typeface.DEFAULT_BOLD);
        stateTitle.setGravity(Gravity.CENTER);
        card.addView(stateTitle);

        stateDetail = new TextView(this);
        stateDetail.setText(I18n.t("读取网络、Shizuku 与端口状态…"));
        stateDetail.setTextSize(13);
        stateDetail.setGravity(Gravity.CENTER);
        stateDetail.setLineSpacing(dp(3), 1.0f);
        stateDetail.setPadding(0, dp(8), 0, 0);
        stateDetail.setTextColor(Tools.subTextColor(this));
        card.addView(stateDetail);

        diagnoseText = new TextView(this);
        diagnoseText.setTextSize(11);
        diagnoseText.setTextColor(Tools.subTextColor(this));
        diagnoseText.setGravity(Gravity.CENTER);
        diagnoseText.setLineSpacing(dp(2), 1.0f);
        diagnoseText.setPadding(0, dp(8), 0, 0);
        card.addView(diagnoseText);

        btnPrimary = actionButton("", true, 52);
        card.addView(btnPrimary, topLp(12));

        btnSecondary = actionButton("", false, 44);
        card.addView(btnSecondary, topLp(8));
        return card;
    }

    /** 外部 Shizuku 不通时的第二条路：内置特权核心。 */
    private TextView buildCorePromo() {
        TextView b = new TextView(this);
        b.setText(I18n.t("外部 Shizuku 不通？→ 打开「内置特权」，用 IK 自带核心启动 ADB"));
        b.setTextSize(12);
        b.setTextColor(Tools.accentColor(this));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(15), dp(12), dp(15));
        b.setBackground(Tools.glassCard(this, 20));
        b.setClickable(true);
        b.setOnClickListener(v -> startActivity(new Intent(this, PrivilegeCoreActivity.class)));
        return b;
    }

    private LinearLayout buildNetworkCard() {
        LinearLayout card = glassCard();
        card.addView(cardTitle(I18n.t("网络与端口")));

        netText = bodyText();
        card.addView(netText, topLp(8));
        switchText = bodyText();
        card.addView(switchText, topLp(6));
        portText = bodyText();
        card.addView(portText, topLp(6));
        pairPortText = bodyText();
        card.addView(pairPortText, topLp(6));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);

        scanBtn = actionButton(I18n.t("扫描无线调试端口"), false, 40);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(scanBtn, sp);
        scanBtn.setOnClickListener(v -> {
            if (discovering) {
                stopDiscovery();
                Toast.makeText(this, I18n.t("已停止扫描"), Toast.LENGTH_SHORT).show();
            } else {
                startPortScan(false);
            }
        });

        enableWirelessBtn = actionButton(I18n.t("尝试开启开关"), true, 40);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ep.setMarginStart(dp(8));
        row.addView(enableWirelessBtn, ep);
        enableWirelessBtn.setOnClickListener(v -> tryEnableWireless());

        card.addView(row);

        TextView hint = new TextView(this);
        hint.setText(I18n.t("端口由系统 adbd 动态分配，每次打开无线调试、重启或切换 Wi-Fi 都可能变化。"));
        hint.setTextSize(11);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setLineSpacing(dp(2), 1.0f);
        hint.setPadding(0, dp(8), 0, 0);
        card.addView(hint);

        Button manage = actionButton(I18n.t("打开系统无线调试（含已配对设备）"), false, 40);
        card.addView(manage, topLp(8));
        manage.setOnClickListener(v -> openWirelessDebugSettings());
        return card;
    }

    private LinearLayout buildCommandCard() {
        LinearLayout card = glassCard();
        card.addView(cardTitle(I18n.t("电脑端连接命令")));
        TextView desc = subText(I18n.t("这些命令在电脑终端执行。手机端负责发现端口和生成命令，不代替电脑的 adb 客户端。"));
        card.addView(desc, topLp(6));

        connectPortInput = input(I18n.t("连接端口（自动发现 / 可手填）"), InputType.TYPE_CLASS_NUMBER);
        card.addView(connectPortInput, topLp(10));

        pairBox = new LinearLayout(this);
        pairBox.setOrientation(LinearLayout.VERTICAL);
        pairPortInput = input(I18n.t("配对端口（打开系统配对页后自动发现）"), InputType.TYPE_CLASS_NUMBER);
    pairPortInput.setLongClickable(true);
    pairPortInput.setOnLongClickListener(v -> {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            pairPortInput.setText(String.valueOf(cm.getPrimaryClip().getItemAt(0).coerceToText(this)));
            return true;
        }
        return false;
    });
        pairBox.addView(pairPortInput, topLp(8));
        pairCodeInput = input(I18n.t("6 位配对码"), InputType.TYPE_CLASS_NUMBER);
    pairCodeInput.setLongClickable(true);
    pairCodeInput.setOnLongClickListener(v -> {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            pairCodeInput.setText(String.valueOf(cm.getPrimaryClip().getItemAt(0).coerceToText(this)));
            return true;
        }
        return false;
    });
        pairBox.addView(pairCodeInput, topLp(8));
        card.addView(pairBox);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        copyConnectBtn = actionButton(I18n.t("复制连接命令"), true, 40);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(copyConnectBtn, cp);
        copyConnectBtn.setOnClickListener(v -> copyConnectCommand());

        copyPairBtn = actionButton(I18n.t("复制配对命令"), false, 40);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        pp.setMarginStart(dp(8));
        row.addView(copyPairBtn, pp);
        copyPairBtn.setOnClickListener(v -> copyPairCommand());
        card.addView(row, topLp(10));

        copyDevicesBtn = actionButton(I18n.t("复制 adb devices 自检命令"), false, 38);
        card.addView(copyDevicesBtn, topLp(8));
        copyDevicesBtn.setOnClickListener(v -> {
            String cmd = "adb devices";
            cmdPreview.setText(cmd);
            copy(cmd);
            Toast.makeText(this, I18n.t("已复制。电脑上应看到 device；unauthorized 表示手机上还没点允许"), Toast.LENGTH_LONG).show();
        });

        cmdPreview = new TextView(this);
        cmdPreview.setText(I18n.t("adb connect 手机IP:端口"));
        cmdPreview.setTextSize(12);
        cmdPreview.setTextColor(0xFF4ADE80);
        cmdPreview.setTypeface(Typeface.MONOSPACE);
        cmdPreview.setTextIsSelectable(true);
        cmdPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF101827);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0x33FFFFFF);
        cmdPreview.setBackground(bg);
        card.addView(cmdPreview, topLp(10));
        return card;
    }

    private LinearLayout buildShizukuCard() {
        LinearLayout card = glassCard();
        card.addView(cardTitle(I18n.t("Shizuku 权限与保活")));
        TextView desc = subText(I18n.t("授权后本应用才能用 shell 身份执行停用/卸载等操作。")
                + I18n.t("若 Shizuku 被电池优化杀掉，无线调试会反复失效。"));
        card.addView(desc, topLp(6));

        shizukuMetaText = bodyText();
        shizukuMetaText.setTextSize(12);
        card.addView(shizukuMetaText, topLp(8));

        batteryStateText = subText("");
        card.addView(batteryStateText, topLp(6));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        batteryBtn = actionButton(I18n.t("Shizuku 电池白名单"), false, 40);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(batteryBtn, bp);
        batteryBtn.setOnClickListener(v -> openShizukuBattery());

        detailBtn = actionButton(I18n.t("应用详情"), false, 40);
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        dp2.setMarginStart(dp(8));
        row.addView(detailBtn, dp2);
        detailBtn.setOnClickListener(v -> openShizukuDetails());

        card.addView(row, topLp(10));
        return card;
    }

    private LinearLayout buildShellCard() {
        LinearLayout card = glassCard();
        card.addView(cardTitle(I18n.t("Shizuku Shell（不是 ADB）")));
        TextView desc = subText(I18n.t("用 Shizuku 的 shell 身份查系统属性、跑诊断命令。它不是手机内 ADB 客户端，")
                + I18n.t("不能执行 adb pair / adb connect。只在你自己的设备上使用。"));
        card.addView(desc, topLp(6));

        shellInput = input(I18n.t("例如：getprop service.adb.tls.port"), InputType.TYPE_CLASS_TEXT);
        shellInput.setText("getprop service.adb.tls.port");
        card.addView(shellInput, topLp(8));

        shellRunBtn = actionButton(I18n.t("执行命令"), true, 40);
        card.addView(shellRunBtn, topLp(8));
        shellRunBtn.setOnClickListener(v -> runShell());

        shellOutput = new TextView(this);
        shellOutput.setText(I18n.t("等待执行…"));
        shellOutput.setTextSize(11);
        shellOutput.setTextColor(0xFF4ADE80);
        shellOutput.setTypeface(Typeface.MONOSPACE);
        shellOutput.setTextIsSelectable(true);
        shellOutput.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF101827);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0x33FFFFFF);
        shellOutput.setBackground(bg);
        card.addView(shellOutput, topLp(8));
        return card;
    }

    private LinearLayout buildSecurityCard() {
        LinearLayout card = glassCard();
        card.addView(cardTitle(I18n.t("安全与限制")));
        TextView tv = subText(I18n.t("1. Shizuku 授权等于 shell 权限，只授权给自己可信的应用；不要把这台手机交给陌生人配对。\n")
                + I18n.t("2. 配对码由系统生成，必须在电脑上执行 adb pair；Android 不允许普通应用静默开启系统无线调试或代替电脑完成 TLS 配对。\n")
                + I18n.t("3. 关闭无线调试、重启手机、切换 Wi-Fi 或换网络后，端口和配对关系会失效，需要重新打开/配对。\n")
                + I18n.t("4. 公共 Wi-Fi 可能开启 AP 隔离，手机和电脑互相不可见；优先用家用路由器或手机热点。\n")
                + I18n.t("5. 工作资料/多用户下 Shizuku 和无线调试可能不可见，切回主用户再操作。"));
        tv.setTextSize(12);
        card.addView(tv, topLp(8));
        return card;
    }

    // ================= 状态 =================

    /**
     * 所有探测都丢到后台：getprop 会 spawn 进程，su 可能弹授权，Shizuku 是 binder，
     * 这些都不允许在 UI 线程每 2 秒跑一遍。
     */
    private void refresh() {
        if (destroyed || isFinishing() || fallbackMode) return;
        if (refreshInFlight) {
            refreshPending = true;
            return;
        }
        refreshInFlight = true;
        final long gen = ++refreshGeneration;
        try {
            io.execute(() -> {
                Snapshot s = collectSnapshot();
                handler.post(() -> {
                    refreshInFlight = false;
                    if (destroyed || gen != refreshGeneration) return;
                    snap = s;
                    applySnapshot();
                    if (refreshPending) {
                        refreshPending = false;
                        refresh();
                    }
                });
            });
        } catch (Throwable t) {
            refreshInFlight = false;
        }
    }

    /** 当前界面对应哪一个通道包：优先官方，其次核心 */
    private String activePrivPkg() {
        if (PrivChannel.installedOfficial(this)) return ShizukuManager.SHIZUKU_PACKAGE;
        if (PrivChannel.installedCore(this)) return ShizukuManager.CORE_PACKAGE;
        return ShizukuManager.SHIZUKU_PACKAGE;
    }

    private Snapshot collectSnapshot() {
        Snapshot s = new Snapshot();
        s.net = WirelessDebugHelper.getLocalNetwork(this);
        s.wifi = s.net != null && s.net.wifi;
        s.networkLabel = s.net != null ? s.net.networkLabel : WirelessDebugHelper.networkLabel(this);
        s.wirelessEnabled = WirelessDebugHelper.getWirelessDebugEnabled(this);
        s.tlsPort = WirelessDebugHelper.getTlsPort();
        s.tcpPort = WirelessDebugHelper.getTcpPort();
        s.shizukuInstalled = PrivChannel.installed(this);
        s.clientPermissionDeclared = ShizukuManager.isClientPermissionDeclared(this);
        s.shizukuConnected = s.shizukuInstalled && ShizukuManager.isConnected();
        s.shizukuAuthorized = s.shizukuConnected && ShizukuManager.isAuthorized();
        s.frozen = (PrivChannel.installedOfficial(this)
                        && WirelessDebugHelper.isFrozen(this, ShizukuManager.SHIZUKU_PACKAGE))
                || (PrivChannel.installedCore(this)
                        && WirelessDebugHelper.isFrozen(this, ShizukuManager.CORE_PACKAGE));
        s.sui = WirelessDebugHelper.isSuiInstalled(this);
        // 版本号按实际在用的那一侧取，核心用户不能显示“未装 Shizuku”
        s.shizukuAppVersion = ShizukuManager.getAppVersion(this, activePrivPkg());
        s.shizukuServiceVersion = s.shizukuConnected ? ShizukuManager.getServiceVersion() : -1;
        s.batteryIgnoring = WirelessDebugHelper.isIgnoringBatteryOptimizations(this, activePrivPkg());
        s.rootManager = WirelessDebugHelper.rootManagerLabel(this);
        s.userId = WirelessDebugHelper.currentUserId();
        return s;
    }

    private boolean conflictTipShown = false;

    private void applySnapshot() {
        // 两条通道同时装着、且都已连上时提示一次：不是故障，但留着容易互相抢 binder
        if (!conflictTipShown && PrivChannel.bothInstalled(this)
                && ShizukuManager.isConnected()) {
            conflictTipShown = true;
            String src = PrivChannel.source(this);
            Toast.makeText(this, I18n.t("检测到内置核心与官方 Shizuku 同时存在，当前走")
                    + (src.length() > 0 ? src : I18n.t("其中一条"))
                    + I18n.t("。两者功能通用，建议只留一个，减少互相抢连接"), Toast.LENGTH_LONG).show();
        }
        String diagnosis = diagnose(snap);
        if (!diagnosis.equals(lastDiagnosis)) {
            lastDiagnosis = diagnosis;
            setTextIfChanged(diagnoseText, diagnosis);
        }

        int state = currentState();
        // 授权刚下发时服务端可能还没同步，这里只补一次 0.9 秒后的复查，防止状态来回跳
        if (state == 2 && !authRetryDone) {
            authRetryDone = true;
            handler.postDelayed(this::refresh, 900);
        }
        String key = state + "|" + Build.VERSION.SDK_INT + "|" + snap.lan() + "|"
                + snap.wirelessEnabled + "|" + snap.frozen + "|" + snap.sui + "|"
                + rootChecked + "|" + rootAvailable;
        String detail = detailFor(state, snap.lan(), snap.wirelessEnabled, snap.frozen, snap.sui);
        setTextIfChanged(stateDetail, detail);
        if (!key.equals(lastStateKey)) {
            lastStateKey = key;
            renderState(state, snap.lan(), snap.wirelessEnabled, snap.frozen, snap.sui);
            buildSteps(stepsFor(state, snap.lan(), snap.wirelessEnabled, snap.frozen));
        }

        updateNetworkCard();
        updatePortFields();
        updateShellState();
        updateShizukuCard();

        if (!portsStale && !autoScanDone && Build.VERSION.SDK_INT >= 30 && snap.lan()
                && snap.wirelessEnabled != 0 && discoveredConnectPort <= 0) {
            autoScanDone = true;
            handler.postDelayed(() -> {
                if (!destroyed && !discovering) startPortScan(true);
            }, 600);
        }
        portsStale = false;
    }

    private int currentState() {
        if (!snap.shizukuInstalled) {
            return snap.sui ? 5 : 0;
        }
        if (snap.frozen) return 4;
        if (!snap.shizukuConnected) return 1;
        if (!snap.shizukuAuthorized) return 2;
        return 3;
    }

    private String diagnose(Snapshot s) {
        StringBuilder sb = new StringBuilder();
        sb.append("Shizuku App ");
        sb.append(s.shizukuInstalled ? (s.shizukuAppVersion != null ? "v" + s.shizukuAppVersion : I18n.t("已安装")) : I18n.t("未安装"));
        if (s.shizukuConnected) {
            sb.append(I18n.t("  |  服务端 "));
            sb.append(s.shizukuServiceVersion > 0 ? "v" + s.shizukuServiceVersion : I18n.t("版本读取失败"));
            if (s.shizukuAuthorized) sb.append(I18n.t("  |  已授权"));
            else sb.append(I18n.t("  |  待授权"));
        } else {
            sb.append(I18n.t("  |  未连接"));
        }
        sb.append(I18n.t("\n客户端权限："));
        sb.append(s.clientPermissionDeclared
                ? I18n.t("moe.shizuku.manager.permission.API_V23 已声明")
                : I18n.t("缺失！APK 清单没有声明官方 Shizuku 权限，binder 不会下发"));
        sb.append("\n").append(WirelessDebugHelper.sdkLabel());
        sb.append(I18n.t("  |  用户 ")).append(s.userId);
        sb.append("  |  ").append(rootChecked ? (rootAvailable ? I18n.t("有 root") : I18n.t("无 root")) : I18n.t("root 检测中"));
        if (s.rootManager != null) sb.append("（").append(s.rootManager).append("）");
        if (s.sui) sb.append(I18n.t("  |  已装 Sui"));
        if (s.frozen) sb.append(I18n.t("  |  Shizuku 被冻结"));
        if (s.shizukuConnected && !s.shizukuAuthorized) {
            boolean canGrant = ShizukuManager.canGrantRuntimePermissions();
            sb.append(I18n.t("\nADB 授权能力：")).append(canGrant ? I18n.t("正常") : I18n.t("受限（GRANT_RUNTIME_PERMISSIONS 未授予）"));
            if (!canGrant) {
                sb.append(I18n.t("\n→ 开发者选项里打开「USB 调试（安全设置）」或「仅充电模式下允许 ADB 调试」，")
                        + I18n.t("重启 Shizuku 服务后再点「立即授权」。"));
            }
        }
        if (s.shizukuInstalled && ShizukuManager.versionLessThan(s.shizukuAppVersion, "13.0.0")) {
            sb.append(I18n.t("\nShizuku App 低于 v13，无线调试激活可能失败，建议先更新"));
        }
        return sb.toString();
    }

    private String detailFor(int state, boolean lan, int wirelessEnabled, boolean frozen, boolean sui) {
        StringBuilder sb = new StringBuilder();
        if (state == 0) {
            sb.append(I18n.t("特权通道（官方 Shizuku 或内置核心）用无线调试激活一次后\n即可静默停用/卸载应用、读取深度设备信息，两者功能通用"));
        } else if (state == 5) {
            sb.append(I18n.t("检测到 Sui，但没有检测到 Shizuku App。\nSui 是 root 方案；启用模块并重启后，Shizuku 授权能力才可能可用"));
        } else if (state == 4) {
            sb.append(I18n.t("特权通道已安装，但被停用或冻结。\n在应用详情里启用后，再回来刷新"));
        } else if (state == 1) {
            sb.append(I18n.t("特权通道已安装，但本应用尚未连接服务。"));
            if (Build.VERSION.SDK_INT < 30) {
                sb.append(I18n.t("\nAndroid 10 及以下没有系统「无线调试」入口，请用 USB ADB 或 root 启动"));
            } else if (!lan) {
                sb.append(I18n.t("\n当前没有 Wi-Fi/有线局域网，无线调试无法工作"));
            } else if (wirelessEnabled == 0) {
                sb.append(I18n.t("\n系统无线调试开关是关闭的；若通道 App 显示正在运行，可直接去其授权管理允许本应用"));
            } else {
                sb.append(I18n.t("\n若通道显示正在运行：先点「重启 IK 重新绑定」，让服务端重新下发 binder；再不行去通道 App → 授权管理手动允许本应用"));
            }
        } else if (state == 2) {
            sb.append(I18n.t("特权通道已连接，但服务端仍返回未授权。\n")
                    + I18n.t("应用管理开关已开时：先把通道服务停止再重新启动（服务端版本要跟 App 一致），")
                    + I18n.t("回来点「立即授权」；还不行就重启手机后再打开本应用。\n")
                    + I18n.t("若关掉 IK 后核心/Shizuku 变成「未激活」：那是系统回收了核心进程，")
                    + I18n.t("去设置 → 应用 → 应用启动管理，把核心设成「手动管理」并允许自启动/后台活动。"));
        } else {
            sb.append(I18n.t("特权通道已就绪（") + (PrivChannel.source(this).length() > 0 ? PrivChannel.source(this) : I18n.t("任一通道")) + I18n.t("），可用 shell 身份执行系统操作"));
            if (!lan) sb.append(I18n.t("\n没有局域网：无线 ADB 会不可用"));
            else if (wirelessEnabled == 0) sb.append(I18n.t("\n系统无线调试开关关闭：电脑无法 adb connect"));
            else sb.append(I18n.t("\n可扫描端口，复制电脑端 adb 命令"));
        }
        if (sui) sb.append(I18n.t("\n检测到 Sui：如果 Shizuku 启动失败，可在 Sui 里授权后重试"));
        if (rootChecked && rootAvailable) sb.append(I18n.t("\n检测到 root：可在 Shizuku 里选「通过 root 启动」，跳过无线配对"));
        return sb.toString();
    }

    private void renderState(int state, boolean lan, int wirelessEnabled, boolean frozen, boolean sui) {
        if (state == 5) {
            stateTitle.setText(I18n.t("检测到 Sui（无 Shizuku App）"));
            stateTitle.setTextColor(Color.rgb(255, 170, 60));
            btnPrimary.setText(I18n.t("查看 Sui 安装说明"));
            btnPrimary.setBackground(Tools.pillButton(this, 26, true));
            btnPrimary.setOnClickListener(v -> openSuiDetails());
            btnSecondary.setText(I18n.t("刷新状态"));
            btnSecondary.setBackground(Tools.pillButton(this, 22, false));
            btnSecondary.setOnClickListener(v -> {
                WirelessDebugHelper.invalidatePortCache();
                refresh();
                pullBinderAsync();
            });
        } else if (state == 0) {
            stateTitle.setText(I18n.t("需要特权通道"));
            stateTitle.setTextColor(Color.rgb(255, 130, 80));
            btnPrimary.setText(I18n.t("选择通道（核心 / Shizuku）"));
            btnPrimary.setBackground(Tools.pillButton(this, 26, true));
            btnPrimary.setOnClickListener(v -> PrivChannel.openPicker(this));
            btnSecondary.setText(I18n.t("查看官方使用教程"));
            btnSecondary.setBackground(Tools.pillButton(this, 22, false));
            btnSecondary.setOnClickListener(v -> openUrl("https://shizuku.rikka.app/"));
        } else if (state == 4) {
            stateTitle.setText(I18n.t("通道被停用 / 冻结"));
            stateTitle.setTextColor(Color.rgb(255, 130, 80));
            btnPrimary.setText(I18n.t("打开应用详情启用"));
            btnPrimary.setBackground(Tools.pillButton(this, 26, true));
            btnPrimary.setOnClickListener(v -> openShizukuDetails());
            btnSecondary.setText(I18n.t("打开 Shizuku"));
            btnSecondary.setBackground(Tools.pillButton(this, 22, false));
            btnSecondary.setOnClickListener(v -> ShizukuManager.openShizuku(this));
        } else if (state == 1) {
            stateTitle.setText(I18n.t("特权通道未连接"));
            stateTitle.setTextColor(Color.rgb(255, 170, 60));
            btnPrimary.setText(I18n.t("打开通道手动授权"));
            btnPrimary.setBackground(Tools.pillButton(this, 26, true));
            btnPrimary.setOnClickListener(v -> ShizukuManager.openShizuku(this));
            btnSecondary.setText(I18n.t("重启 IK 重新绑定"));
            btnSecondary.setBackground(Tools.pillButton(this, 22, false));
            btnSecondary.setOnClickListener(v -> restartSelfToRebind());
        } else if (state == 2) {
            stateTitle.setText(I18n.t("已连接 · 待授权"));
            stateTitle.setTextColor(Color.rgb(80, 210, 150));
            btnPrimary.setText(I18n.t("立即授权"));
            btnPrimary.setBackground(Tools.pillButton(this, 26, true));
            btnPrimary.setOnClickListener(v -> requestPermission());
            btnSecondary.setText(I18n.t("打开 Shizuku 手动授权"));
            btnSecondary.setBackground(Tools.pillButton(this, 22, false));
            btnSecondary.setOnClickListener(v -> ShizukuManager.openShizuku(this));
        } else {
            stateTitle.setText(I18n.t("已就绪 · ")
                    + (PrivChannel.source(this).length() > 0 ? PrivChannel.source(this) : I18n.t("特权通道可用")));
            stateTitle.setTextColor(Color.rgb(80, 210, 150));
            btnPrimary.setText(I18n.t("去应用管理试试"));
            btnPrimary.setBackground(Tools.pillButton(this, 26, true));
            btnPrimary.setOnClickListener(v -> startActivity(new Intent(this, AppListActivity.class)));
            btnSecondary.setText(I18n.t("重新检测"));
            btnSecondary.setBackground(Tools.pillButton(this, 22, false));
            btnSecondary.setOnClickListener(v -> {
                WirelessDebugHelper.invalidatePortCache();
                WirelessDebugHelper.invalidateRootCache();
                rootChecked = false;
                rootChecking = false;
                checkRootOnce();
                autoScanDone = false;
                refresh();
                pullBinderAsync();
            });
        }
    }

    private void updateNetworkCard() {
        WirelessDebugHelper.NetInfo net = snap.net;
        if (snap.lan() && net != null) {
            String line = (net.wifi ? I18n.t("Wi-Fi：已连接") : I18n.t("有线网络：已连接"))
                    + I18n.t(" · 本机 ") + net.cidr()
                    + (net.gateway != null ? I18n.t(" · 网关 ") + net.gateway : "");
            if (!WirelessDebugHelper.isPrivateIpv4(net.ip)) line += I18n.t("\n注意：这不是常见私网地址，电脑可能不在同一网段");
            setTextIfChanged(netText, line);
            netText.setTextColor(Color.rgb(120, 230, 170));
        } else {
            setTextIfChanged(netText, I18n.t("网络：") + snap.networkLabel + I18n.t("（无线调试需要 Wi-Fi/有线局域网）"));
            netText.setTextColor(Color.rgb(255, 150, 100));
        }

        String switchLine;
        if (Build.VERSION.SDK_INT < 30) {
            switchLine = I18n.t("系统无线调试：Android 10 及以下没有此开关");
            switchText.setTextColor(Color.rgb(255, 170, 60));
        } else if (snap.wirelessEnabled == 1) {
            switchLine = I18n.t("系统无线调试：已开启");
            switchText.setTextColor(Color.rgb(120, 230, 170));
        } else if (snap.wirelessEnabled == 0) {
            switchLine = I18n.t("系统无线调试：已关闭");
            switchText.setTextColor(Color.rgb(255, 150, 100));
        } else {
            switchLine = I18n.t("系统无线调试：状态未知（部分 ROM 不开放读取）");
            switchText.setTextColor(Tools.subTextColor(this));
        }
        setTextIfChanged(switchText, switchLine);

        int tls = portsStale ? -1 : snap.tlsPort;
        int tcp = portsStale ? -1 : snap.tcpPort;
        int shown = discoveredConnectPort > 0 ? discoveredConnectPort
                : (tls > 0 ? tls : (Build.VERSION.SDK_INT < 30 ? tcp : -1));
        if (portsStale) {
            setTextIfChanged(portText, I18n.t("连接端口：网络已变化，正在重新读取…"));
            portText.setTextColor(Tools.subTextColor(this));
        } else if (discoveredConnectPort > 0) {
            setTextIfChanged(portText, I18n.t("连接端口：发现 ") + discoveredConnectPort
                    + (discoveredConnectHost != null ? " @ " + discoveredConnectHost : ""));
            portText.setTextColor(Color.rgb(120, 230, 170));
        } else if (shown > 0) {
            setTextIfChanged(portText, I18n.t("连接端口：系统属性给出 ") + shown + I18n.t("（建议再扫描确认）"));
            portText.setTextColor(Tools.textColor(this));
        } else if (otherDeviceServices > 0) {
            setTextIfChanged(portText, I18n.t("连接端口：只发现其他设备的 ADB 服务，已忽略。确认本机无线调试已打开"));
            portText.setTextColor(Color.rgb(255, 170, 60));
        } else if (Build.VERSION.SDK_INT < 30) {
            setTextIfChanged(portText, I18n.t("连接端口：未发现。先 USB 执行 adb tcpip 5555，或用 root"));
            portText.setTextColor(Color.rgb(255, 170, 60));
        } else {
            setTextIfChanged(portText, I18n.t("连接端口：未发现。先打开系统无线调试，再点扫描"));
            portText.setTextColor(Color.rgb(255, 170, 60));
        }

        if (Build.VERSION.SDK_INT < 30) {
            pairPortText.setVisibility(View.GONE);
        } else {
            pairPortText.setVisibility(View.VISIBLE);
            if (portsStale) {
                setTextIfChanged(pairPortText, I18n.t("配对端口：网络已变化，请重新打开配对页并扫描"));
                pairPortText.setTextColor(Tools.subTextColor(this));
            } else if (discoveredPairPort > 0) {
                setTextIfChanged(pairPortText, I18n.t("配对端口：发现 ") + discoveredPairPort
                        + (discoveredPairHost != null ? " @ " + discoveredPairHost : "")
                        + I18n.t("（保持系统配对页打开）"));
                pairPortText.setTextColor(Color.rgb(120, 230, 170));
            } else {
                setTextIfChanged(pairPortText, I18n.t("配对端口：未发现。在系统「无线调试 → 使用配对码配对设备」页保持打开"));
                pairPortText.setTextColor(Tools.subTextColor(this));
            }
        }

        boolean canEnable = Build.VERSION.SDK_INT >= 30 && snap.shizukuAuthorized;
        enableWirelessBtn.setVisibility(Build.VERSION.SDK_INT >= 30 ? View.VISIBLE : View.GONE);
        enableWirelessBtn.setEnabled(canEnable);
        enableWirelessBtn.setAlpha(canEnable ? 1f : 0.45f);
        pairBox.setVisibility(Build.VERSION.SDK_INT >= 30 ? View.VISIBLE : View.GONE);
        copyPairBtn.setVisibility(Build.VERSION.SDK_INT >= 30 ? View.VISIBLE : View.GONE);
    }

    private void updatePortFields() {
        if (portsStale) return;
        if (discoveredPairPort > 0 && pairPortInput.getText().length() == 0) {
            pairPortInput.setText(String.valueOf(discoveredPairPort));
        }
        int port = discoveredConnectPort > 0 ? discoveredConnectPort
                : (snap.tlsPort > 0 ? snap.tlsPort
                : (Build.VERSION.SDK_INT < 30 ? snap.tcpPort : -1));
        if (port > 0 && connectPortInput.getText().length() == 0) {
            connectPortInput.setText(String.valueOf(port));
        }
        if (Build.VERSION.SDK_INT < 30 && connectPortInput.getText().length() == 0) {
            connectPortInput.setText("5555");
        }
    }

    private void updateShizukuCard() {
        if (shizukuMetaText == null || batteryStateText == null) return;
        if (!snap.shizukuInstalled) {
            setTextIfChanged(shizukuMetaText, I18n.t("Shizuku：未安装"));
            setTextIfChanged(batteryStateText, "");
            batteryStateText.setVisibility(View.GONE);
            return;
        }
        StringBuilder meta = new StringBuilder();
        meta.append("App ").append(snap.shizukuAppVersion != null ? "v" + snap.shizukuAppVersion : I18n.t("版本未知"));
        if (snap.shizukuServiceVersion > 0) meta.append(I18n.t(" · 服务端 v")).append(snap.shizukuServiceVersion);
        meta.append(I18n.t(" · 用户 ")).append(snap.userId);
        if (ShizukuManager.versionLessThan(snap.shizukuAppVersion, "13.0.0")) {
            meta.append(I18n.t("\n版本低于 v13，建议先更新再激活无线调试"));
        }
        setTextIfChanged(shizukuMetaText, meta.toString());
        shizukuMetaText.setTextColor(ShizukuManager.versionLessThan(snap.shizukuAppVersion, "13.0.0")
                ? Color.rgb(255, 170, 60) : Tools.textColor(this));

        batteryStateText.setVisibility(View.VISIBLE);
        if (snap.batteryIgnoring) {
            setTextIfChanged(batteryStateText, I18n.t("电池优化：已加入白名单，Shizuku 不易被系统杀掉"));
            batteryStateText.setTextColor(Color.rgb(120, 230, 170));
            batteryBtn.setText(I18n.t("电池优化已忽略"));
        } else {
            setTextIfChanged(batteryStateText, I18n.t("电池优化：未加入白名单，后台可能被系统杀掉，无线调试会反复失效"));
            batteryStateText.setTextColor(Color.rgb(255, 170, 60));
            batteryBtn.setText(I18n.t("去加电池白名单"));
        }
    }

    private void updateShellState() {
        boolean ok = snap.shizukuAuthorized;
        if (shellRunBtn != null) {
            shellRunBtn.setEnabled(ok);
            shellRunBtn.setAlpha(ok ? 1f : 0.45f);
        }
    }

    private void setTextIfChanged(TextView tv, String text) {
        if (tv == null || text == null) return;
        if (!text.contentEquals(tv.getText())) tv.setText(text);
    }

    // ================= 操作 =================

    /**
     * 重启本应用到无线调试页，强制 Shizuku 服务端把它当成新进程重新下发 binder。
     * Shizuku 只在进程启动 / 安装变化时推送 binder，已运行但没收到时重开本应用是最直接的重绑方式。
     */
    private void restartSelfToRebind() {
        try {
            Intent launch = new Intent(this, WirelessDebugActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 73, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) am.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 900, pi);
            Toast.makeText(this, I18n.t("正在重启 IK，重新绑定 Shizuku…"), Toast.LENGTH_SHORT).show();
            finishAffinity();
            handler.postDelayed(() -> Process.killProcess(Process.myPid()), 350);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("重启失败，请手动划掉 IK 再打开"), Toast.LENGTH_LONG).show();
        }
    }

    private void requestPermission() {
        if (!snap.shizukuConnected) {
            pullBinderAsync();
            Toast.makeText(this, I18n.t("正在连接 Shizuku…"), Toast.LENGTH_SHORT).show();
            handler.postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (ShizukuManager.isConnected()) {
                    if (ShizukuManager.isAuthorized()) {
                        Toast.makeText(this, I18n.t("已获得 Shizuku 授权"), Toast.LENGTH_SHORT).show();
                        refresh();
                    } else {
                        ShizukuManager.requestPermission(this);
                        Toast.makeText(this, I18n.t("已请求授权，请在 Shizuku 弹窗里点允许"), Toast.LENGTH_LONG).show();
                    }
                } else {
                    Toast.makeText(this, I18n.t("Shizuku 服务未连接；请确认 Shizuku 正在运行，并在 Shizuku 里授权本应用"), Toast.LENGTH_LONG).show();
                    ShizukuManager.openShizuku(this);
                }
            }, 1200);
            return;
        }
        if (snap.shizukuAuthorized) {
            Toast.makeText(this, I18n.t("已获得 Shizuku 授权"), Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        ShizukuManager.requestPermission(this);
        Toast.makeText(this, I18n.t("已请求授权，请在弹窗里点允许；没弹窗就去 Shizuku 授权管理"), Toast.LENGTH_LONG).show();
    }

    private void tryEnableWireless() {
        if (Build.VERSION.SDK_INT < 30) {
            P0.action(I18n.t("无线调试"), I18n.t("开启被拒"), I18n.t("Android 10 及以下无系统无线调试"));
            Toast.makeText(this, I18n.t("Android 10 及以下没有系统无线调试，改用 USB adb tcpip 5555"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!snap.shizukuAuthorized) {
            P0.action(I18n.t("无线调试"), I18n.t("开启被拒"), I18n.t("特权通道未授权"));
            Toast.makeText(this, I18n.t("先授予特权通道权限，才能尝试改系统开关"), Toast.LENGTH_LONG).show();
            return;
        }
        enableWirelessBtn.setEnabled(false);
        enableWirelessBtn.setText(I18n.t("正在尝试…"));
        io.execute(() -> {
            // 先读：有些 ROM 对 adb_wifi_enabled 重复写 1 会重建 adbd，
            // 把另一侧（核心/Shizuku）已经建立的 TLS 通道踢掉，表现为“有时候掉线”。
            String before = ShizukuManager.execShell(this,
                    new String[]{"settings", "get", "global", "adb_wifi_enabled"});
            boolean already = before != null && "1".equals(before.trim());
            String out = already ? "already-on" : ShizukuManager.execShell(this,
                    new String[]{"settings", "put", "global", "adb_wifi_enabled", "1"});
            String check = ShizukuManager.execShell(this,
                    new String[]{"settings", "get", "global", "adb_wifi_enabled"});
            WirelessDebugHelper.invalidatePortCache();
            runOnUiThread(() -> {
                if (destroyed) return;
                enableWirelessBtn.setEnabled(true);
                enableWirelessBtn.setText(I18n.t("尝试开启开关"));
                String msg;
                if (check != null && check.trim().contains("1")) {
                    // 写入开关值不等于 adbd 已重启；Android 11+ 通常还要系统界面触发一次。
                    msg = already
                            ? I18n.t("系统无线调试本来就是开启的，已跳过重复写入（避免 adbd 重启挤掉另一条通道）。")
                            + I18n.t("直接扫描端口即可")
                            : I18n.t("开关值已写入 adb_wifi_enabled=1。Android 11+ 的 adbd 还需系统无线调试界面触发，")
                            + I18n.t("若端口没出现，请在开发者选项里手动开关一次");
                    handler.postDelayed(() -> {
                        if (!destroyed) startPortScan(true);
                    }, 1200);
                } else {
                    msg = I18n.t("系统没接受这个开关（") + safe(out) + I18n.t("）。请到开发者选项手动打开无线调试");
                }
                P0.action(I18n.t("无线调试"), I18n.t("尝试开启"), msg);
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                refresh();
            });
        });
    }

    private void runShell() {
        if (!snap.shizukuAuthorized) {
            Toast.makeText(this, I18n.t("先授予特权通道权限"), Toast.LENGTH_LONG).show();
            return;
        }
        String cmd = shellInput.getText().toString().trim();
        if (cmd.length() == 0) return;
        shellRunBtn.setEnabled(false);
        shellOutput.setText(I18n.t("执行中…"));
        io.execute(() -> {
            String out = ShizukuManager.execShell(this, new String[]{"sh", "-c", cmd});
            P0.action(I18n.t("无线调试"), I18n.t("特权命令"), out == null || out.trim().isEmpty() ? I18n.t("无输出") : out);
            runOnUiThread(() -> {
                if (destroyed) return;
                shellRunBtn.setEnabled(true);
                shellOutput.setText(out == null || out.length() == 0 ? I18n.t("（无输出）") : out);
            });
        });
    }

    /** 第 2 步：恢复上次成功复制过的端口，减少每次进页面重扫。 */
    private void restorePorts() {
        try {
            if (connectPortInput != null && connectPortInput.getText().length() == 0) {
                String p = P0.stateGet(this, I18n.t("无线调试"), "connect_port", "");
                if (p != null && p.length() > 0) connectPortInput.setText(p);
            }
            if (pairPortInput != null && pairPortInput.getText().length() == 0) {
                String p = P0.stateGet(this, I18n.t("无线调试"), "pair_port", "");
                if (p != null && p.length() > 0) pairPortInput.setText(p);
            }
        } catch (Throwable t) {
            P0.fail(I18n.t("无线调试"), I18n.t("恢复端口"), t);
        }
    }

    private void copyConnectCommand() {
        if (portsStale) {
            Toast.makeText(this, I18n.t("网络刚变化，正在重新读取，请稍后再复制"), Toast.LENGTH_SHORT).show();
            return;
        }
        String ip = snap.ip();
        if (!snap.lan() || ip == null) {
            Toast.makeText(this, I18n.t("先连接 Wi-Fi 或网线；无线调试不能用移动数据"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!WirelessDebugHelper.isValidIpv4(ip)) {
            Toast.makeText(this, I18n.t("本机 IP 不是 IPv4，无法生成 adb 命令"), Toast.LENGTH_LONG).show();
            return;
        }
        String portText = connectPortInput.getText().toString().trim();
        if (portText.length() == 0) {
            Toast.makeText(this, I18n.t("先扫描端口或手填连接端口"), Toast.LENGTH_LONG).show();
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("端口必须是数字（1-65535）"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!WirelessDebugHelper.isValidPort(port)) {
            Toast.makeText(this, I18n.t("端口超出范围，应为 1-65535"), Toast.LENGTH_LONG).show();
            return;
        }
        String cmd = "adb connect " + ip + ":" + port;
        cmdPreview.setText(cmd);
        copy(cmd);
        P0.statePut(this, I18n.t("无线调试"), "connect_port", String.valueOf(port));
        P0.action(I18n.t("无线调试"), I18n.t("复制连接命令"), I18n.t("端口 ") + port);
        Toast.makeText(this, I18n.t("已复制连接命令，去电脑终端执行"), Toast.LENGTH_LONG).show();
    }

    private void copyPairCommand() {
        if (portsStale) {
            Toast.makeText(this, I18n.t("网络刚变化，正在重新读取，请稍后再复制"), Toast.LENGTH_SHORT).show();
            return;
        }
        String ip = snap.ip();
        if (!snap.lan() || ip == null) {
            Toast.makeText(this, I18n.t("先连接 Wi-Fi 或网线；配对必须在同一局域网"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!WirelessDebugHelper.isValidIpv4(ip)) {
            Toast.makeText(this, I18n.t("本机 IP 不是 IPv4，无法生成 adb 命令"), Toast.LENGTH_LONG).show();
            return;
        }
        String portText = pairPortInput.getText().toString().trim();
        String code = pairCodeInput.getText().toString().trim();
        if (portText.length() == 0) {
            Toast.makeText(this, I18n.t("先打开系统配对页，等自动发现配对端口，或手填"), Toast.LENGTH_LONG).show();
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("配对端口必须是数字（1-65535）"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!WirelessDebugHelper.isValidPort(port)) {
            Toast.makeText(this, I18n.t("配对端口超出范围，应为 1-65535"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!WirelessDebugHelper.isValidPairCode(code)) {
            Toast.makeText(this, I18n.t("配对码必须是系统页显示的 6 位数字"), Toast.LENGTH_LONG).show();
            return;
        }
        String cmd = "adb pair " + ip + ":" + port + " " + code;
        cmdPreview.setText(cmd);
        copy(cmd);
        P0.statePut(this, I18n.t("无线调试"), "pair_port", String.valueOf(port));
        P0.action(I18n.t("无线调试"), I18n.t("复制配对命令"), I18n.t("端口 ") + port);
        Toast.makeText(this, I18n.t("已复制配对命令，去电脑终端执行"), Toast.LENGTH_LONG).show();
    }

    private void copy(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("adb", text));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("复制失败：") + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openDevSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) {}
        }
    }

    /**
     * 直接进系统「无线调试」子页。AOSP / 各家 ROM 的 Activity 名不一样，
     * 逐个试；都不行再退回开发者选项首页，至少不会点了没反应。
     */
    private void openWirelessDebugSettings() {
        String[][] targets = new String[][]{
                {"com.android.settings", "com.android.settings.Settings$WifiDebuggingSettingsActivity"},
                {"com.android.settings", "com.android.settings.wifi.debugging.WifiDebuggingSettingsActivity"},
                {"com.android.settings", "com.android.settings.Settings$WifiDebuggingActivity"},
                {"com.android.settings", "com.android.settings.development.WirelessDebuggingActivity"},
                {"com.android.settings", "com.android.settings.development.WirelessDebuggingFragment"},
        };
        for (String[] target : targets) {
            try {
                Intent it = new Intent();
                it.setComponent(new android.content.ComponentName(target[0], target[1]));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
                return;
            } catch (Throwable ignored) {
            }
        }
        openDevSettings();
        Toast.makeText(this, I18n.t("已打开开发者选项；无线调试在「开发者选项」里"), Toast.LENGTH_LONG).show();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("打不开链接"), Toast.LENGTH_SHORT).show();
        }
    }

    private void openSuiDetails() {
        openUrl("https://github.com/RikkaApps/Sui");
        Toast.makeText(this, I18n.t("Sui 是 Magisk 模块，不是普通 App；在 root 管理器里启用后重启"), Toast.LENGTH_LONG).show();
    }

    private void openShizukuDetails() {
        try {
            Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + activePrivPkg()));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("打不开应用详情，去设置里找对应通道 App"), Toast.LENGTH_LONG).show();
        }
    }

    private void openShizukuBattery() {
        try {
            if (WirelessDebugHelper.isIgnoringBatteryOptimizations(this, activePrivPkg())) {
                Toast.makeText(this, I18n.t("通道已在电池白名单里"), Toast.LENGTH_SHORT).show();
                return;
            }
            Intent it = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + activePrivPkg()));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            Toast.makeText(this, I18n.t("在弹窗里选「允许」，通道进程才不会被后台清理"), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            try {
                Intent it = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
                Toast.makeText(this, I18n.t("在列表里找到对应通道 App → 选「不优化」/「无限制」"), Toast.LENGTH_LONG).show();
            } catch (Throwable t2) {
                Toast.makeText(this, I18n.t("打不开电池优化设置，去设置 → 应用 → Shizuku → 电池"), Toast.LENGTH_LONG).show();
            }
        }
    }

    // ================= 网络变化 =================

    private void registerNetworkCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    handler.post(WirelessDebugActivity.this::onNetworkChanged);
                }

                @Override public void onLost(Network network) {
                    handler.post(WirelessDebugActivity.this::onNetworkChanged);
                }

                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    handler.post(WirelessDebugActivity.this::onNetworkChanged);
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Throwable ignored) {
            networkCallback = null;
        }
    }

    private void unregisterNetworkCallback() {
        if (networkCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(networkCallback);
        } catch (Throwable ignored) {
        }
        networkCallback = null;
    }

    /**
     * Wi-Fi 切换 / 断线 / 换 IP 后，旧的 mDNS 端口和命令立刻失效。
     * 这里清掉旧端口，避免用户复制到过期命令。
     */
    private void onNetworkChanged() {
        if (destroyed) return;
        WirelessDebugHelper.NetInfo ni = WirelessDebugHelper.getLocalNetwork(this);
        String key = (ni.ip == null ? "" : ni.ip) + "|" + ni.wifi + "|" + ni.ethernet;
        if (!networkCallbackReady) {
            networkCallbackReady = true;
            lastNetworkKey = key;
            return;
        }
        if (key.equals(lastNetworkKey)) return;
        lastNetworkKey = key;
        stopDiscovery();
        discoveredConnectPort = -1;
        discoveredPairPort = -1;
        discoveredConnectHost = null;
        discoveredPairHost = null;
        otherDeviceServices = 0;
        autoScanDone = false;
        portsStale = true;
        connectPortInput.setText("");
        pairPortInput.setText("");
        cmdPreview.setText(I18n.t("adb connect 手机IP:端口"));
        if (resumed) {
            Toast.makeText(this, I18n.t("网络已变化，旧端口和命令已清空，请重新扫描"), Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    // ================= 轮询 / binder =================

    private void startPolling() {
        if (polling) return;
        polling = true;
        handler.postDelayed(pollRunnable, 2000);
    }

    private void stopPolling() {
        polling = false;
        handler.removeCallbacks(pollRunnable);
    }

    private void pullBinderAsync() {
        if (binderPullInFlight) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastBinderPullAt < 5000L) return;
        lastBinderPullAt = now;
        binderPullInFlight = true;
        binderExecutor.execute(() -> {
            try {
                // 不能只判断 isConnected：内置核心的 binder 可能已经连上，
                // 但用户在外部 Shizuku 里授权的是另一个服务，必须比较后切换。
                ShizukuManager.reconcileBinder(getApplicationContext());
            } catch (Throwable ignored) {
            } finally {
                binderPullInFlight = false;
            }
        });
    }

    private void checkRootOnce() {
        if (rootChecked || rootChecking) return;
        rootChecking = true;
        io.execute(() -> {
            boolean r = WirelessDebugHelper.hasRoot();
            runOnUiThread(() -> {
                rootAvailable = r;
                rootChecked = true;
                rootChecking = false;
                if (!destroyed) refresh();
            });
        });
    }

    // ================= 端口扫描 =================

    private void startPortScan(boolean auto) {
        if (Build.VERSION.SDK_INT < 30) {
            if (!auto) Toast.makeText(this, I18n.t("Android 10 及以下没有 _adb-tls 服务；用 USB adb tcpip 5555"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!snap.lan()) {
            if (!auto) Toast.makeText(this, I18n.t("先连 Wi-Fi 或网线；无线调试只在局域网内可见"), Toast.LENGTH_LONG).show();
            return;
        }
        if (!auto) autoScanRetry = 0;
        stopDiscovery();
        final int scanGen = ++scanGeneration;
        synchronized (resolveQueue) {
            resolveQueue.clear();
            resolvingOne = false;
        }
        WirelessDebugHelper.invalidatePortCache();
        discoveredConnectPort = -1;
        discoveredPairPort = -1;
        discoveredConnectHost = null;
        discoveredPairHost = null;
        otherDeviceServices = 0;
        connectDiscoveryFailed = false;
        pairDiscoveryFailed = false;
        scanAuto = auto;
        discovering = true;
        scanBtn.setEnabled(true);
        scanBtn.setText(I18n.t("扫描中… 点此停止"));
        scanBtn.setAlpha(1f);
        resolving.clear();
        acquireMulticast();
        refresh();

        if (nsdManager == null) {
            nsdManager = (NsdManager) getSystemService(Context.NSD_SERVICE);
        }
        if (nsdManager == null) {
            finishScan(I18n.t("系统 NSD 服务不可用"));
            return;
        }

        connectDiscovery = makeDiscovery(true, scanGen);
        pairDiscovery = makeDiscovery(false, scanGen);
        try {
            nsdManager.discoverServices(SVC_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectDiscovery);
        } catch (Throwable t) {
            connectDiscovery = null;
            connectDiscoveryFailed = true;
        }
        try {
            nsdManager.discoverServices(SVC_PAIR, NsdManager.PROTOCOL_DNS_SD, pairDiscovery);
        } catch (Throwable t) {
            pairDiscovery = null;
            pairDiscoveryFailed = true;
        }
        if (connectDiscoveryFailed && pairDiscoveryFailed) {
            finishScan(I18n.t("扫描启动失败：系统 NSD 不可用或被 ROM 限制"));
            return;
        }

        scanTimeout = () -> {
            if (!discovering) return;
            boolean found = discoveredConnectPort > 0 || discoveredPairPort > 0;
            boolean wasAuto = scanAuto;
            stopDiscovery();
            if (found) {
                if (!wasAuto) Toast.makeText(this, I18n.t("已发现 ADB 服务，端口已填入"), Toast.LENGTH_SHORT).show();
            } else if (otherDeviceServices > 0) {
                Toast.makeText(this, I18n.t("只发现其他设备的 ADB 服务，已忽略。请确认本机无线调试已打开"),
                        Toast.LENGTH_LONG).show();
            } else if (!wasAuto) {
                Toast.makeText(this, I18n.t("没扫到 ADB 服务：确认无线调试已打开、手机和电脑在同一 Wi-Fi，且没有 AP 隔离"),
                        Toast.LENGTH_LONG).show();
            } else if (autoScanRetry < 2) {
                // 与 Shizuku 同时开 mDNS 时首次发现常被抢；退避重试一轮基本就出端口
                autoScanRetry++;
                final int delay = 1500 * autoScanRetry;
                handler.postDelayed(() -> { if (!destroyed) startPortScan(true); }, delay);
            }
            refresh();
        };
        handler.postDelayed(scanTimeout, 10000);
    }

    private NsdManager.DiscoveryListener makeDiscovery(final boolean connect, final int generation) {
        return new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                if (generation != scanGeneration) return;
                if (connect) connectDiscoveryFailed = true;
                else pairDiscoveryFailed = true;
                if (connectDiscoveryFailed && pairDiscoveryFailed) {
                    runOnUiThread(() -> finishScan(I18n.t("扫描启动失败（错误 ") + errorCode + "）"));
                }
            }

            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}

            @Override public void onDiscoveryStarted(String serviceType) {}

            @Override public void onServiceFound(NsdServiceInfo info) {
                if (!discovering || generation != scanGeneration || info == null) return;
                String name = info.getServiceName();
                String type = info.getServiceType();
                String key = (type == null ? "" : type) + "|" + (name == null ? "" : name);
                if (name == null || !resolving.add(key)) return;
                // NsdManager 同一时刻通常只允许一个 resolve，必须串行，否则本机服务会被
                // FAILURE_ALREADY_ACTIVE 吞掉，表现为“扫描不到端口”
                synchronized (resolveQueue) {
                    resolveQueue.add(new ResolveReq(info, connect, key, generation));
                }
                pumpResolve();
            }

            @Override public void onServiceLost(NsdServiceInfo info) {}
            @Override public void onDiscoveryStopped(String serviceType) {}
        };
    }

    private void pumpResolve() {
        ResolveReq req;
        synchronized (resolveQueue) {
            if (resolvingOne || !discovering) return;
            while (!resolveQueue.isEmpty() && resolveQueue.peek().generation != scanGeneration) {
                resolveQueue.poll();
            }
            if (resolveQueue.isEmpty()) return;
            req = resolveQueue.poll();
            resolvingOne = true;
        }
        if (req.generation != scanGeneration || nsdManager == null) {
            resolveFailed(req, 0);
            return;
        }
        try {
            nsdManager.resolveService(req.info, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    resolveFailed(req, errorCode);
                }

                @Override public void onServiceResolved(NsdServiceInfo serviceInfo) {
                    // 停止/重扫后，上一轮的 resolve 回调可能才回来；它不能清掉新一轮的 resolvingOne，
                    // 否则会并发 resolve 触发 FAILURE_ALREADY_ACTIVE
                    synchronized (resolveQueue) {
                        if (req.generation != scanGeneration) return;
                        resolvingOne = false;
                    }
                    resolving.remove(req.key);
                    if (!discovering || req.generation != scanGeneration) { pumpResolve(); return; }
                    handleResolved(req.connect, serviceInfo);
                    pumpResolve();
                }
            });
        } catch (Throwable t) {
            resolveFailed(req, 0);
        }
    }

    private void resolveFailed(ResolveReq req, int errorCode) {
        synchronized (resolveQueue) {
            if (req.generation != scanGeneration) return;
            resolvingOne = false;
        }
        resolving.remove(req.key);
        pumpResolve();
    }

    private void handleResolved(boolean connect, NsdServiceInfo serviceInfo) {
        if (serviceInfo == null) return;
        String host = serviceInfo.getHost() != null
                ? serviceInfo.getHost().getHostAddress() : null;
        int port = serviceInfo.getPort();
        if (port <= 0) return;
        String local = WirelessDebugHelper.getWifiIp(WirelessDebugActivity.this);
        if (local == null) local = snap.ip();
        // mDNS 可能把局域网里另一台手机/电脑的 ADB 服务扫进来。
        // IPv4 和 IPv6 都必须逐地址比对，不能把别的设备的 IPv6 直接当成本机。
        if (host != null && !WirelessDebugHelper.isLocalHost(host)) {
            otherDeviceServices++;
            runOnUiThread(() -> refresh());
            return;
        }
        boolean loopback = host == null || host.startsWith("127.") || "::1".equals(host)
                || host.equals("0:0:0:0:0:0:0:1");
        // 本机 IPv6 / loopback 不好直接给 adb 用，有局域网 IPv4 就换成 IPv4
        if (loopback || host.contains(":")) {
            if (local != null) host = local;
        }
        if (host == null) return;
        final String finalHost = host;
        if (connect) {
            discoveredConnectHost = finalHost;
            discoveredConnectPort = port;
        } else {
            discoveredPairHost = finalHost;
            discoveredPairPort = port;
        }
        final int finalPort = port;
        runOnUiThread(() -> {
            if (destroyed) return;
            refresh();
            if (connect) {
                connectPortInput.setText(String.valueOf(finalPort));
            } else {
                pairPortInput.setText(String.valueOf(finalPort));
            }
        });
    }

    private void acquireMulticast() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) return;
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return;
            multicastLock = wm.createMulticastLock("ik-adb-nsd");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();
        } catch (Throwable ignored) {
        }
    }

    private void releaseMulticast() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        } catch (Throwable ignored) {
        }
        multicastLock = null;
    }

    private void finishScan(String msg) {
        runOnUiThread(() -> {
            if (destroyed) return;
            stopDiscovery();
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            refresh();
        });
    }

    private void stopDiscovery() {
        if (scanTimeout != null) {
            handler.removeCallbacks(scanTimeout);
            scanTimeout = null;
        }
        if (nsdManager != null) {
            if (connectDiscovery != null) {
                try { nsdManager.stopServiceDiscovery(connectDiscovery); } catch (Throwable ignored) {}
                connectDiscovery = null;
            }
            if (pairDiscovery != null) {
                try { nsdManager.stopServiceDiscovery(pairDiscovery); } catch (Throwable ignored) {}
                pairDiscovery = null;
            }
        }
        discovering = false;
        synchronized (resolveQueue) {
            resolveQueue.clear();
            resolvingOne = false;
        }
        resolving.clear();
        releaseMulticast();
        if (scanBtn != null) {
            scanBtn.setEnabled(true);
            scanBtn.setText(I18n.t("扫描无线调试端口"));
            scanBtn.setAlpha(1f);
        }
    }

    private static final class ResolveReq {
        final NsdServiceInfo info;
        final boolean connect;
        final String key;
        final int generation;
        ResolveReq(NsdServiceInfo info, boolean connect, String key, int generation) {
            this.info = info;
            this.connect = connect;
            this.key = key;
            this.generation = generation;
        }
    }

    // ================= 引导 =================

    private void buildSteps(String[] steps) {
        stepBox.removeAllViews();
        stepBox.addView(cardTitle(I18n.t("分步引导")));
        if (steps == null || steps.length == 0) return;
        for (int i = 0; i < steps.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView num = new TextView(this);
            num.setText(String.valueOf(i + 1));
            num.setTextSize(12);
            num.setTypeface(Typeface.DEFAULT_BOLD);
            num.setTextColor(Color.WHITE);
            num.setGravity(Gravity.CENTER);
            GradientDrawable nb = new GradientDrawable();
            nb.setColor(Tools.accentColor(this));
            nb.setCornerRadius(dp(11));
            num.setBackground(nb);
            row.addView(num, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView tx = new TextView(this);
            tx.setText(steps[i]);
            tx.setTextSize(13);
            tx.setTextColor(Tools.textColor(this));
            tx.setLineSpacing(0, 1.15f);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tp.setMarginStart(dp(10));
            row.addView(tx, tp);
            stepBox.addView(row);
        }

        TextView note = new TextView(this);
        note.setText(I18n.t("注意：无线调试端口会变；配对页不要退出，配对码只显示一次。\n")
                + I18n.t("Shizuku 需要 v13+。Android 11+ 才能用系统「无线调试」；Android 7~10 用 USB ADB 或 root。"));
        note.setTextSize(12);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(0, 1.15f);
        note.setPadding(0, dp(10), 0, 0);
        stepBox.addView(note);
    }

    private String[] stepsFor(int state, boolean lan, int wirelessEnabled, boolean frozen) {
        if (state == 5) {
            return new String[]{
                    I18n.t("确认 Sui 模块已在 root 管理器（Magisk/KernelSU/APatch）里启用"),
                    I18n.t("重启手机后回到本页刷新；Sui 不走系统无线调试配对"),
                    I18n.t("要用 Shizuku App 的无线调试：另装 Shizuku v13+ 并激活"),
            };
        }
        if (state == 0) {
            return new String[]{
                    I18n.t("打开 Shizuku 官网/GitHub 下载安装（需 v13 以上）"),
                    I18n.t("安装后回到本页，点「打开 Shizuku 开始激活」"),
            };
        }
        if (state == 4) {
            return new String[]{
                    I18n.t("设置 → 应用 → Shizuku → 启用（或在应用详情里取消冻结）"),
                    I18n.t("回到本页刷新；若仍被停用，检查是否有冰箱/黑阈/雹 等冻结工具"),
            };
        }
        if (state == 3) {
            return new String[]{
                    I18n.t("Shizuku 已连接且已授权，静默停用/卸载、深度设备信息可用"),
                    I18n.t("要电脑无线 ADB：先扫描端口，再复制 adb connect 命令"),
            };
        }

        if (Build.VERSION.SDK_INT < 30) {
            return new String[]{
                    I18n.t("设置 → 关于手机 → 连点版本号 7 次，打开开发者选项"),
                    I18n.t("开发者选项 → 打开「USB 调试」，USB 连电脑"),
                    I18n.t("电脑执行：adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh"),
                    I18n.t("有 root：在 Shizuku 内选「通过 root 启动」，不用 USB"),
                    I18n.t("Android 10 及以下没有系统无线调试；如需无线 ADB，先 USB 执行 adb tcpip 5555，再 adb connect 手机IP:5555"),
            };
        }

        String brand = (Build.MANUFACTURER + Build.BRAND).toLowerCase(java.util.Locale.US);
        String[] base;
        if (brand.contains("huawei") || brand.contains("honor") || brand.contains("harmony")) {
            base = new String[]{
                    I18n.t("设置 → 系统和更新 → 开发者选项（鸿蒙路径可能不同）"),
                    I18n.t("打开「USB 调试」和「无线调试」"),
                    I18n.t("点「无线调试 → 使用配对码配对设备」，保持这个页面"),
                    I18n.t("打开 Shizuku → 通过无线调试启动 → 输入 6 位配对码"),
                    I18n.t("鸿蒙没有配对码或连不上：用电脑 USB 执行 Shizuku 的 start.sh"),
            };
        } else if (brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")) {
            base = new String[]{
                    I18n.t("设置 → 更多设置 → 开发者选项"),
                    I18n.t("打开「USB 调试」和「无线调试」"),
                    I18n.t("点「无线调试 → 使用配对码配对设备」，保持页面"),
                    I18n.t("打开 Shizuku → 通过无线调试启动 → 输入 6 位配对码"),
                    I18n.t("成功后回本页授权，再扫描端口复制 adb 命令"),
            };
        } else {
            base = new String[]{
                    I18n.t("设置 → 系统 → 开发者选项（不同 ROM 路径略有差异）"),
                    I18n.t("打开「无线调试」，点「使用配对码配对设备」"),
                    I18n.t("保持配对页，打开 Shizuku → 通过无线调试启动"),
                    I18n.t("输入 6 位配对码；成功后回本页授权"),
                    I18n.t("若端口扫描不到：确认同一 Wi-Fi、关闭 AP 隔离、重开无线调试"),
            };
        }
        if (rootChecked && rootAvailable) {
            return new String[]{
                    I18n.t("检测到 root：打开 Shizuku → 通过 root 启动，跳过无线配对"),
                    I18n.t("root 启动成功后回本页授权；电脑无线 ADB 仍按端口连接"),
            };
        }
        if (!lan) {
            return new String[]{
                    I18n.t("先连接 Wi-Fi 或网线（无线调试必须在局域网）"),
                    I18n.t("再打开开发者选项里的「无线调试」"),
                    I18n.t("打开 Shizuku → 通过无线调试启动 → 输入配对码"),
            };
        }
        if (wirelessEnabled == 0) {
            String[] withSwitch = new String[base.length + 1];
            withSwitch[0] = I18n.t("系统无线调试开关是关闭的：先到开发者选项打开「无线调试」");
            System.arraycopy(base, 0, withSwitch, 1, base.length);
            return withSwitch;
        }
        return base;
    }

    // ================= 小工具 =================

    private TextView cardTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Tools.textColor(this));
        return tv;
    }

    private TextView bodyText() {
        TextView tv = new TextView(this);
        tv.setTextSize(13);
        tv.setTextColor(Tools.textColor(this));
        tv.setLineSpacing(dp(2), 1.0f);
        return tv;
    }

    private TextView subText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Tools.subTextColor(this));
        tv.setLineSpacing(dp(2), 1.0f);
        return tv;
    }

    private Button actionButton(String text, boolean primary, int height) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(primary ? 15 : 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? Color.WHITE : Tools.accentColor(this));
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setBackground(Tools.pillButton(this, height, primary));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(height)));
        return b;
    }

    private EditText input(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(13);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setTextColor(Tools.textColor(this));
        e.setHintTextColor(Tools.subTextColor(this));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x22FFFFFF);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0x44FFFFFF);
        e.setBackground(bg);
        return e;
    }

    private LinearLayout glassCard() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(18), dp(18), dp(18), dp(18));
        ll.setBackground(Tools.liquidGlassCard(this, 24));
        Tools.setElevation(ll, 10);
        return ll;
    }

    private LinearLayout.LayoutParams cardLp(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        return lp;
    }

    private LinearLayout.LayoutParams topLp(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        return lp;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private String safe(String s) {
        if (s == null) return I18n.t("无输出");
        s = s.trim();
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }
}
