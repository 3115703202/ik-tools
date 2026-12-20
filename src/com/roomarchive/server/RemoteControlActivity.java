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

    private static final String PREF = "ik_remote_ctrl";
    private static final int REQ_PICK_PUSH = 1001;
    private static final int REQ_PICK_APK = 1002;

    private final AdbRemote adb = new AdbRemote();
    private final AdbRemote inputAdb = new AdbRemote();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private EditText hostIn, portIn;
    private LinearLayout connectCard, tipRowView;
    private int mode = 0;
    private TextView stateTv, hintTv, fpsTv, recordTv, overlayTv;
    private ImageView screenView;
    private FrameLayout screenBox;
    private android.view.SurfaceView surfaceView;
    private RemoteStream vstream;
    // 抖音专区
    private String calibKey = null;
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
    private boolean reconnecting = false;
    private WifiManager.WifiLock wifiLock;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, "手机控手机");
        mode = getIntent().getIntExtra("mode", 0);
        setContentView(buildUi());
        SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
        hostIn.setText(sp.getString("host", ""));
        portIn.setText(sp.getString("port", "5555"));
        intervalMs = sp.getInt("interval", 260);
        sampleSize = sp.getInt("sample", 1);
        useStream = sp.getBoolean("stream", true);
        applyMode();
    }

    /** 按入口页选的模式调初始值和提示，少让用户自己猜。 */
    private void applyMode() {
        stateTv.setOnClickListener(v -> {
            if (adb.isReady()) {
                new AlertDialog.Builder(this).setTitle("断开连接？")
                        .setPositiveButton("断开", (d, w) -> disconnect())
                        .setNegativeButton("继续用", null).show();
            }
        });
        if (mode == 3) {
            hostIn.setText("127.0.0.1");
            portIn.setText("5555");
            hintTv.setText("数据线模式：先在电脑上跑 adb forward tcp:5555 tcp:5555，再点连接");
        } else if (mode == 2) {
            hintTv.setText("无线调试模式：对方在开发者选项开「无线调试」，把 IP 和端口填上面；11 以上要配对码（在这台配对一次）");
        } else if (mode == 1) {
            hintTv.setText("对方 IK 开「被控端」会直接显示 IP:5555，照抄填上面；第一次连要在那台点允许");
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

    private void collapsePanel(boolean hidden) {
        if (connectCard != null) connectCard.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if (tipRowView != null) tipRowView.setVisibility(hidden ? View.GONE : View.VISIBLE);
    }

    // ================= UI =================

    private int col(int c) { return c; }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(8));
        root.setBackground(Tools.bgWithGlow(this));

        // 顶栏
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(14), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("手机控手机");
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        stateTv = new TextView(this);
        stateTv.setText("未连接");
        stateTv.setTextSize(11);
        stateTv.setTextColor(Tools.subTextColor(this));
        stateTv.setPadding(dp(10), dp(5), dp(10), dp(5));
        stateTv.setBackground(pill(0x3322D3EE, 20));
        bar.addView(stateTv);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        // 连接卡
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.setBackground(Tools.liquidGlassCard(this, 16));
        hostIn = new EditText(this);
        hostIn.setHint("对方 IP，如 192.168.1.23");
        hostIn.setHintTextColor(Tools.subTextColor(this));
        hostIn.setTextColor(Tools.textColor(this));
        hostIn.setTextSize(13);
        hostIn.setSingleLine(true);
        hostIn.setInputType(InputType.TYPE_CLASS_TEXT);
        hostIn.setBackground(null);
        card.addView(hostIn, new LinearLayout.LayoutParams(0, -2, 1f));
        portIn = new EditText(this);
        portIn.setText("5555");
        portIn.setTextColor(Tools.textColor(this));
        portIn.setTextSize(13);
        portIn.setSingleLine(true);
        portIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        portIn.setBackground(null);
        card.addView(portIn, new LinearLayout.LayoutParams(dp(52), -2));
        TextView connBtn = pillBtn("连接", 0xFF0EA5E9);
        connBtn.setOnClickListener(v -> {
            if (adb.isReady()) { disconnect(); } else { doConnect(); }
        });
        card.addView(connBtn);
        connectCard = card;
        root.addView(card, lp(-1, -2, 0, 8, 0, 0));

        // 扫描 / 保存提示行
        LinearLayout tipRow = new LinearLayout(this);
        tipRow.setGravity(Gravity.CENTER_VERTICAL);
        hintTv = new TextView(this);
        hintTv.setText("对方开「无线调试」或插 USB 后再连；不会静默，首次要在那台机上点允许");
        hintTv.setTextSize(10.5f);
        hintTv.setTextColor(Tools.subTextColor(this));
        tipRow.addView(hintTv, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView scan = pillBtn("扫局域网", 0x9922D3EE);
        scan.setOnClickListener(v -> scanLan());
        tipRow.addView(scan);
        tipRowView = tipRow;
        root.addView(tipRow, lp(-1, -2, 0, 6, 0, 6));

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
        overlayTv.setText("连接后画面会出现在这里\n点一下＝点屏幕，拖动＝滑动，长按＝长按");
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
        attachTouch();
        root.addView(screenBox, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 按键行
        LinearLayout keys = new LinearLayout(this);
        keys.setGravity(Gravity.CENTER);
        String[] names = {"◀ 返回", "● 主页", "■ 任务", "⏻ 电源", "音量+", "音量-"};
        int[] codes = {4, 3, 187, 26, 24, 25};
        for (int i = 0; i < names.length; i++) {
            final int code = codes[i];
            TextView t = pillBtn(names[i], 0x22FFFFFF);
            t.setTextSize(11.5f);
            t.setOnClickListener(v -> keyAsync(code));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), 0, dp(2), 0);
            keys.addView(t, p);
        }
        root.addView(keys, lp(-1, -2, 0, 8, 0, 6));

        // 功能行
        LinearLayout funcs = new LinearLayout(this);
        funcs.setGravity(Gravity.CENTER);
        TextView fileBtn = pillBtn("文件", 0x33A78BFA);
        fileBtn.setOnClickListener(v -> showFileMenu());
        TextView scriptBtn = pillBtn("脚本", 0x33F59E0B);
        scriptBtn.setOnClickListener(v -> showScriptMenu());
        TextView inputBtn = pillBtn("输入", 0x3322D3EE);
        inputBtn.setOnClickListener(v -> showInputDialog());
        TextView qBtn = pillBtn("画质", 0x3310B981);
        qBtn.setOnClickListener(v -> showQuality());
        TextView moreBtn = pillBtn("更多", 0x33FFFFFF);
        moreBtn.setOnClickListener(v -> showMore());
        recordTv = pillBtn("● 录制", 0x33EF4444);
        recordTv.setOnClickListener(v -> toggleRecord());
        View[] all = {fileBtn, scriptBtn, inputBtn, qBtn, moreBtn, recordTv};
        for (View v : all) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), 0, dp(2), 0);
            funcs.addView(v, p);
        }
        root.addView(funcs, new LinearLayout.LayoutParams(-1, -2));
        return root;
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
        if (host.isEmpty()) { toast("先填对方 IP"); return; }
        int port;
        try { port = Integer.parseInt(ps.isEmpty() ? "5555" : ps); } catch (Throwable t) { port = 5555; }
        getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("host", host).putString("port", String.valueOf(port)).apply();
        setState("连接中…", 0x33F59E0B);
        hintTv.setText("正在连接 " + host + ":" + port + " …");
        // USB：127.0.0.1 走 adb forward 由外部提供；这里直接按 IP
        final int fport = port;
        adb.connect(this, host, fport, (state, msg) -> ui.post(() -> {
            if ("ready".equals(state)) {
                setState("已连接", 0x3310B981);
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
                overlayTv.setText("正在取第一帧…");
                startMirror();
                queryDevice();
                openInputChannel(hostIn.getText().toString().trim(), fport);
            } else if ("auth".equals(state)) {
                setState("待授权", 0x33F59E0B);
                hintTv.setText(msg);
                showAuthTip();
            } else if ("connecting".equals(state)) {
                hintTv.setText(msg);
            } else {
                setState("未连接", 0x33EF4444);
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
                .setTitle("去那台手机上点「允许」")
                .setMessage("第一次连接时，被控手机屏幕会弹「允许 USB 调试吗？」\n\n"
                        + "· 勾选「始终允许」再点允许，下次就不用再弹\n"
                        + "· 如果一直没弹窗：把开发者选项里的「撤销 USB 调试授权」点一下，再重连\n"
                        + "· 无线调试（Android 11+）需要在那台机上「使用配对码配对」，配对端口不是 5555")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void disconnect() {
        keepAlive(false);
        collapsePanel(false);
        overlayTv.setText("已断开。改地址或换台手机再连。");
        overlayTv.setVisibility(View.VISIBLE);
        if (surfaceView != null) surfaceView.setVisibility(View.GONE);
        fpsTv.setText("");
        stopMirror();
        inputAdb.close();
        adb.close();
        setState("未连接", 0x33EF4444);
    }

    private void setState(String s, int color) {
        stateTv.setText(s);
        stateTv.setBackground(pill(color, 20));
    }

    private void queryDevice() {
        worker.submit(() -> {
            String size = adb.exec("wm size");
            String model = adb.exec("getprop ro.product.model");
            parseSize(size);
            String battery = adb.exec("dumpsys battery | grep level");
            ui.post(() -> hintTv.setText("设备：" + model.trim() + " · " + size.replace("\n", " ").trim()
                    + " · " + battery.trim()));
        });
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
        setState("扫描中…", 0x33F59E0B);
        hintTv.setText("正在扫本网段 5555 端口…");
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
                setState("未连接", 0x33EF4444);
                if (found.isEmpty()) {
                    hintTv.setText("没扫到。确认对方开了「无线调试（网络端口 5555）」并和本机同 Wi-Fi，或直接插 USB");
                    return;
                }
                String[] arr = found.toArray(new String[0]);
                hintTv.setText("扫到 " + arr.length + " 台，点选一台连接");
                new AlertDialog.Builder(this)
                        .setTitle("发现设备")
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
        overlayTv.setText("正在建立视频流…");
        overlayTv.setVisibility(View.VISIBLE);
        ui.postDelayed(() -> {
            if (streaming && !streamFirstFrame) {
                toast("这台没配合视频流，自动换成逐帧模式");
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
        final int bitrate = intervalMs <= 200 ? 6000 : intervalMs <= 320 ? 4000 : 2500;
        vstream = new RemoteStream(adb, s, devW, devH, new RemoteStream.Cb() {
            @Override public void onFirstFrame(int w, int h) {
                ui.post(() -> {
                    streamFirstFrame = true;
                    vidW = w; vidH = h;
                    overlayTv.setVisibility(View.GONE);
                    if (surfaceView != null) surfaceView.setLayoutParams(fitParams(w, h));
                    setState("已连接 · 视频流", 0x3310B981);
                });
            }
            @Override public void onStopped(String why) {
                ui.post(() -> {
                    if (!streaming) return;
                    streaming = false;
                    releaseStream();
                    toast("视频流断了：" + why);
                    switchToPng();
                });
            }
            @Override public void onStats(final float fps, final int kbps) {
                ui.post(() -> fpsTv.setText(String.format("%.0f fps · %d kbps · 视频流", fps, kbps)));
            }
        });
        vstream.start(bitrate);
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
        if (mirroring) startPng(); else { overlayTv.setVisibility(View.VISIBLE); overlayTv.setText("已断开"); }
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
                                fpsTv.setText(String.format("%.1f fps · %dx%d · 逐帧", frames * 1000f / spent, devW, devH));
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
        ui.post(() -> setState("重连中…", 0x33F59E0B));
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
                    setState("已连接", 0x3310B981);
                    openInputChannel(host, port);
                    if (!mirroring) startMirror();
                    else { if (useStream) startVideo(); else startPng(); }
                } else {
                    mirroring = false;
                    keepAlive(false);
                    collapsePanel(false);
                    overlayTv.setText("连接断了，重连三次没成功。\n换地址或让对方重新开一次调试再连。");
                    overlayTv.setVisibility(View.VISIBLE);
                    setState("已断开", 0x33EF4444);
                }
            });
        }, "reconnect").start();
    }

    private void stopMirror() {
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
        });
    }

    private void showQuality() {
        new AlertDialog.Builder(this)
                .setTitle("缩放")
                .setSingleChoiceItems(new String[]{"适应屏宽（推荐）", "填满裁切（看细节）", "原尺寸 1:1"}, zoomMode,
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
        final String[] names = {"视频流 · 高清（6 Mbps，推荐）", "视频流 · 标准（4 Mbps）",
                "视频流 · 省流（2.5 Mbps）", "逐帧兼容（老设备 / 视频流不出画时才用）"};
        int checked;
        if (useStream) checked = intervalMs <= 200 ? 0 : intervalMs <= 320 ? 1 : 2;
        else checked = 3;
        new AlertDialog.Builder(this)
                .setTitle("画面")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    if (which == 0) { useStream = true; intervalMs = 180; }
                    else if (which == 1) { useStream = true; intervalMs = 280; }
                    else if (which == 2) { useStream = true; intervalMs = 460; }
                    else { useStream = false; sampleSize = 1; }
                    getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                            .putBoolean("stream", useStream)
                            .putInt("interval", intervalMs).putInt("sample", sampleSize).apply();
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
                case MotionEvent.ACTION_UP: {
                    float ux = e.getX(), uy = e.getY();
                    long dt = System.currentTimeMillis() - downT;
                    if (calibKey != null) {
                        int[] cp = mapToDevice(ux, uy);
                        if (cp == null) { toast("画面还没出来，等出来再点"); return true; }
                        saveCalib(calibKey, cp[0] / (float) Math.max(1, devW), cp[1] / (float) Math.max(1, devH));
                        return true;
                    }
                    int[] a = mapToDevice(downX, downY);
                    int[] b2 = mapToDevice(ux, uy);
                    if (a == null || b2 == null) { toast("还没画面"); return true; }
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
        int tw = devW > 0 ? devW : vidW, th = devH > 0 ? devH : vidH;
        if (tw <= 0 || th <= 0) return null;
        if (streaming && surfaceView != null && vidW > 0) {
            float w = surfaceView.getWidth(), h = surfaceView.getHeight();
            if (w <= 0 || h <= 0) return null;
            float bx = (vx - surfaceView.getLeft()) / w, by = (vy - surfaceView.getTop()) / h;
            if (bx < 0 || by < 0 || bx > 1 || by > 1) return null;
            return new int[]{(int) (bx * tw), (int) (by * th)};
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
        return new int[]{px, py};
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
        et.setHint("英文 / 数字可以直接打；中文请在那台机上长按输入框粘贴");
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this)
                .setTitle("远程输入")
                .setView(et)
                .setPositiveButton("发送", (d, w) -> {
                    String s = et.getText().toString();
                    if (!s.isEmpty()) {
                        sendInput("input text '" + s.replace("'", "").replace("\"", "").replace(" ", "%s") + "'");
                        if (recording) addEvent("text", 0, 0, 0, 0, 0, s);
                    }
                })
                .setNeutralButton("清空框", (d, w) -> worker.submit(() -> {
                    for (int i = 0; i < 40; i++) sendInput("input keyevent 67");
                }))
                .setNegativeButton("取消", null)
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
            ui.post(() -> recordTv.setText("● 录制 " + n));
        } catch (Throwable ignored) {}
    }

    private void toggleRecord() {
        if (playing) { toast("回放中，先停"); return; }
        if (!recording) {
            recorded.clear();
            recording = true;
            recordT0 = System.currentTimeMillis();
            recordTv.setText("● 录制 0");
            recordTv.setBackground(pill(0x66EF4444, 14));
            toast("开始录制：接下来你的点击 / 滑动都会被记下");
        } else {
            recording = false;
            recordTv.setText("● 录制");
            recordTv.setBackground(pill(0x33EF4444, 14));
            int n = recorded.size();
            if (n == 0) { toast("没录到动作"); return; }
            saveScriptDialog(n);
        }
    }

    private void saveScriptDialog(int n) {
        EditText et = new EditText(this);
        et.setText("动作 " + n + " 步");
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this)
                .setTitle("保存脚本")
                .setView(et)
                .setPositiveButton("保存", (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) name = "脚本 " + System.currentTimeMillis() % 10000;
                    saveScript(name);
                })
                .setNegativeButton("不保存", null)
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
            toast("已保存：" + name + "（" + arr.length() + " 步）");
        } catch (Throwable t) {
            toast("保存失败：" + t.getMessage());
        }
    }

    private void showScriptMenu() {
        String[] items = {"回放上次录的", "脚本列表 / 回放 / 删除", "录制说明"};
        new AlertDialog.Builder(this)
                .setTitle("自动化脚本")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        synchronized (recorded) {
                            if (recorded.isEmpty()) { toast("还没录"); return; }
                        }
                        askLoop();
                    } else if (which == 1) {
                        listScripts();
                    } else {
                        new AlertDialog.Builder(this)
                                .setMessage("1. 点「● 录制」开始\n2. 在镜像画面上正常操作对方手机（点击 / 滑动 / 按键 / 输入都会记下）\n"
                                        + "3. 再点一次停止 → 起名保存\n4. 回放：按原节奏重放，可设循环次数\n\n"
                                        + "适合：每日签到、重复点按流程、批量测试。")
                                .setPositiveButton("知道了", null).show();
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
            if (names.isEmpty()) { toast("还没有脚本"); return; }
            Collections.sort(names);
            String[] arr = names.toArray(new String[0]);
            new AlertDialog.Builder(this)
                    .setTitle("脚本")
                    .setItems(arr, (d, which) -> {
                        String name = arr[which];
                        new AlertDialog.Builder(this)
                                .setTitle(name)
                                .setItems(new String[]{"回放", "删除"}, (d2, w2) -> {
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
                                            toast("已删");
                                        } catch (Throwable ignored) {}
                                    }
                                }).show();
                    }).show();
        } catch (Throwable ignored) {}
    }

    private void askLoop() {
        final String[] items = {"1 次", "3 次", "5 次", "10 次", "无限循环（点停止结束）"};
        final int[] loops = {1, 3, 5, 10, -1};
        new AlertDialog.Builder(this)
                .setTitle("循环次数")
                .setItems(items, (d, which) -> playScript(loops[which])).show();
    }

    private void playScript(int loops) {
        if (!adb.isReady()) { toast("先连接"); return; }
        List<JSONObject> ev;
        synchronized (recorded) { ev = new ArrayList<>(recorded); }
        if (ev.isEmpty()) { toast("没有动作"); return; }
        playing = true;
        toast("开始回放" + (loops < 0 ? "（无限）" : " ×" + loops));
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
                recordTv.setText("● 录制");
                toast("回放结束");
            });
        }, "replay").start();
        recordTv.setText("■ 停止");
        recordTv.setOnClickListener(v -> {
            playing = false;
            recordTv.setText("● 录制");
            recordTv.setOnClickListener(v2 -> toggleRecord());
        });
    }

    // ================= 文件 =================

    private void showFileMenu() {
        String[] items = {"浏览对方文件并下载", "上传文件到对方", "安装 APK", "卸载应用", "把当前画面存本地"};
        new AlertDialog.Builder(this)
                .setTitle("文件与安装")
                .setItems(items, (d, which) -> {
                    if (!adb.isReady()) { toast("先连接"); return; }
                    if (which == 0) browse("/sdcard");
                    else if (which == 1) pickFile(REQ_PICK_PUSH);
                    else if (which == 2) pickFile(REQ_PICK_APK);
                    else if (which == 3) listPackages();
                    else saveLastShot();
                }).show();
    }

    private void browse(String path) {
        worker.submit(() -> {
            String out = adb.exec("ls -1p " + path + " 2>/dev/null");
            List<String> items = new ArrayList<>();
            String parent = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : path;
            if (parent.isEmpty()) parent = "/";
            items.add("⬆ 上一级  " + parent);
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
                .setTitle("下载")
                .setMessage(remote)
                .setPositiveButton("拉到本机", (d, w) -> download(remote))
                .setNeutralButton("删除它", (d, w) -> new AlertDialog.Builder(this)
                        .setMessage("确定删掉对方机器上的这个文件？")
                        .setPositiveButton("删", (d2, w2) -> worker.submit(() -> {
                            adb.exec("rm -f '" + remote + "'", 8000);
                            toast("已删");
                        }))
                        .setNegativeButton("算了", null).show())
                .setNegativeButton("取消", null).show();
    }

    private void download(String remote) {
        setState("下载中", 0x33F59E0B);
        worker.submit(() -> {
            try {
                byte[] data = adb.pull(remote);
                String name = remote.substring(remote.lastIndexOf('/') + 1);
                java.io.File dir = getExternalFilesDir("remote");
                if (dir == null) dir = getFilesDir();
                java.io.File f = new java.io.File(dir, name);
                try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(data); }
                final java.io.File ff = f;
                ui.post(() -> {
                    setState("已连接", 0x3310B981);
                    toast("已存到 " + ff.getAbsolutePath());
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState("已连接", 0x3310B981);
                    toast("下载失败：" + t.getMessage());
                });
            }
        });
    }

    private void pickFile(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(req == REQ_PICK_APK ? "application/vnd.android.package-archive" : "*/*");
        try { startActivityForResult(i, req); } catch (Throwable t) { toast("打不开文件选择器"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_PICK_PUSH) upload(uri);
        else if (req == REQ_PICK_APK) installApk(uri);
    }

    private void upload(Uri uri) {
        setState("上传中", 0x33F59E0B);
        worker.submit(() -> {
            try {
                byte[] data = readAll(uri);
                String name = queryName(uri);
                String remote = "/sdcard/Download/" + name;
                adb.push(data, remote);
                ui.post(() -> {
                    setState("已连接", 0x3310B981);
                    toast("已传到 " + remote);
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState("已连接", 0x3310B981);
                    toast("上传失败：" + t.getMessage());
                });
            }
        });
    }

    private void installApk(Uri uri) {
        setState("安装中", 0x33F59E0B);
        worker.submit(() -> {
            try {
                byte[] data = readAll(uri);
                adb.push(data, "/data/local/tmp/ik_push.apk");
                String out = adb.exec("pm install -r /data/local/tmp/ik_push.apk", 120000);
                adb.exec("rm -f /data/local/tmp/ik_push.apk", 5000);
                ui.post(() -> {
                    setState("已连接", 0x3310B981);
                    new AlertDialog.Builder(this)
                            .setTitle("安装结果")
                            .setMessage(out.trim().isEmpty() ? "无输出" : out.trim())
                            .setPositiveButton("好", null).show();
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    setState("已连接", 0x3310B981);
                    toast("安装失败：" + t.getMessage());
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
                if (arr.length == 0) { toast("没读到第三方应用"); return; }
                new AlertDialog.Builder(this)
                        .setTitle("卸载（第三方应用 " + arr.length + "）")
                        .setItems(arr, (d, which) -> {
                            final String p = arr[which];
                            worker.submit(() -> {
                                String r = adb.exec("pm uninstall --user 0 " + p, 30000);
                                ui.post(() -> new AlertDialog.Builder(this)
                                        .setTitle(p)
                                        .setMessage(r.trim().isEmpty() ? "无输出" : r.trim())
                                        .setPositiveButton("好", null).show());
                            });
                        }).show();
            });
        });
    }

    private void saveLastShot() {
        if (lastPng == null) { toast("还没有画面"); return; }
        try {
            java.io.File dir = getExternalFilesDir("shots");
            if (dir == null) dir = getFilesDir();
            java.io.File f = new java.io.File(dir, "remote_" + System.currentTimeMillis() + ".png");
            try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(lastPng); }
            toast("已存 " + f.getAbsolutePath());
        } catch (Throwable t) {
            toast("保存失败");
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
        if (!adb.isReady()) { toast("先连接被控机"); return; }
        final DouyinRemote.Config cfg = DouyinTaskService.loadConfig(this);

        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(16));
        box.setBackgroundColor(0xF5070B12);

        TextView title = new TextView(this);
        title.setText("抖音专区 · 远程刷");
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        box.addView(title);

        douyinStatusTv = new TextView(this);
        douyinStatusTv.setTextSize(11);
        douyinStatusTv.setTextColor(Tools.subTextColor(this));
        douyinStatusTv.setPadding(0, dp(5), 0, dp(8));
        douyinStatusTv.setText("正在检测被控机的抖音…");
        box.addView(douyinStatusTv);

        final EditText etCount = numIn(cfg.count);
        final EditText etStay = numIn(cfg.staySec);
        box.addView(twoCol("刷几条", etCount, "每条停留（秒）", etStay));

        final EditText etLike = numIn(cfg.likePct);
        final EditText etFollow = numIn(cfg.followPct);
        box.addView(twoCol("双击点赞概率 %", etLike, "关注概率 %", etFollow));

        final EditText etFav = numIn(cfg.favPct);
        final EditText etCmt = numIn(cfg.commentPct);
        box.addView(twoCol("收藏概率 %", etFav, "评论概率 %", etCmt));

        box.addView(capOf("评论文案（中文需要被控端也装了 IK 工具箱）"));
        final EditText etText = new EditText(this);
        etText.setText(cfg.comment);
        etText.setHint("例如：这个真不错");
        etText.setHintTextColor(Tools.subTextColor(this));
        etText.setTextColor(Tools.textColor(this));
        etText.setTextSize(13);
        etText.setSingleLine(true);
        etText.setPadding(dp(10), dp(7), dp(10), dp(7));
        etText.setBackground(Tools.liquidGlassCard(this, 10));
        box.addView(etText);

        box.addView(capOf("关注 / 收藏 / 评论按钮的位置（点一下回画面里选）"));
        LinearLayout calRow = new LinearLayout(this);
        calRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView cFollow = pillBtn(cfg.hasFollow() ? "关注 ✓" : "校准关注", 0x33F59E0B);
        cFollow.setOnClickListener(v -> startCalib("follow", "点抖音的「+ 关注」按钮"));
        TextView cFav = pillBtn(cfg.hasFav() ? "收藏 ✓" : "校准收藏", 0x3310B981);
        cFav.setOnClickListener(v -> startCalib("fav", "点抖音的「收藏（星星）」按钮"));
        TextView cCmt = pillBtn(cfg.hasCommentPoint() ? "评论 ✓" : "校准评论", 0x3322D3EE);
        cCmt.setOnClickListener(v -> startCalib("comment", "点抖音的「评论气泡」按钮"));
        View[] cals = {cFollow, cFav, cCmt};
        for (View v : cals) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(2), dp(2), dp(2), dp(2));
            calRow.addView(v, p);
        }
        box.addView(calRow);

        LinearLayout openRow = new LinearLayout(this);
        openRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView openDy = pillBtn("打开抖音", 0x44FE2C55);
        openDy.setOnClickListener(v -> {
            douyinWorker.submit(() -> {
                String pkg = DouyinRemote.installed(adb);
                if (pkg.isEmpty()) { ui.post(() -> toast("被控机没装抖音")); return; }
                boolean ok = DouyinRemote.launch(adb, pkg);
                ui.post(() -> toast(ok ? "已拉起抖音" : "拉起失败，可能被系统限制"));
            });
        });
        TextView grab = pillBtn("抓当前作品", 0x3322D3EE);
        grab.setOnClickListener(v -> {
            if (douyinStatusTv != null) douyinStatusTv.setText("正在读当前界面的作品链接…");
            douyinWorker.submit(() -> {
                String link = DouyinRemote.grabLink(adb);
                ui.post(() -> {
                    if (link.isEmpty()) {
                        if (douyinStatusTv != null) douyinStatusTv.setText("没抓到链接：让对方点开作品，再点「分享 → 复制链接」后重试");
                    } else {
                        if (douyinStatusTv != null) douyinStatusTv.setText("抓到：" + link);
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
        TextView start = pillBtn("开始刷", 0x5510B981);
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
        TextView stopBtn = pillBtn("停止", 0x55EF4444);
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
        TextView sch = pillBtn("定时每天刷", 0x33A78BFA);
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
                toast(exact ? ("已设置每天 " + pad2(hh) + ":" + pad2(mm) + " 自动刷")
                        : ("已设置每天 " + pad2(hh) + ":" + pad2(mm) + "，系统可能延后几分钟"));
            }, 8, 0, true).show();
        });
        TextView cancelSch = pillBtn("取消定时", 0x22FFFFFF);
        cancelSch.setOnClickListener(v -> {
            DouyinScheduleReceiver.cancel(this);
            toast("定时已取消");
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
        note.setText("全部动作走 ADB 注入，不需要 root。评论是中文时，靠被控端的 IK 写剪贴板再粘贴；"
                + "被控端没装 IK 就只能发英文数字。刷的时候投屏会慢一点，属正常。");
        box.addView(note);

        sc.addView(box);
        douyinDialog = new AlertDialog.Builder(this)
                .setView(sc)
                .setNegativeButton("关闭", null)
                .create();
        douyinDialog.show();

        douyinWorker.submit(() -> {
            final String pkg = DouyinRemote.installed(adb);
            final boolean ik = DouyinRemote.hasIK(adb);
            ui.post(() -> {
                if (douyinStatusTv == null) return;
                douyinStatusTv.setText(pkg.isEmpty()
                        ? "被控机没装抖音（标准版 / 极速版都没找到）"
                        : ("已装 " + ("com.ss.android.ugc.aweme.lite".equals(pkg) ? "抖音极速版" : "抖音")
                        + (ik ? " · 被控端有 IK，可发中文评论" : " · 被控端没装 IK，评论只能英文数字")));
            });
        });
    }

    private String pad2(int v) { return v < 10 ? "0" + v : String.valueOf(v); }

    private void startCalib(String key, String tip) {
        calibKey = key;
        if (douyinDialog != null) douyinDialog.dismiss();
        toast(tip + "，点一下就记住");
    }

    private void saveCalib(String key, float nx, float ny) {
        SharedPreferences sp = getSharedPreferences("ik_douyin_task", Context.MODE_PRIVATE);
        SharedPreferences.Editor e = sp.edit();
        if ("follow".equals(key)) e.putFloat("fx", nx).putFloat("fy", ny);
        else if ("fav".equals(key)) e.putFloat("vx", nx).putFloat("vy", ny);
        else e.putFloat("cx", nx).putFloat("cy", ny);
        e.apply();
        String name = "follow".equals(key) ? "关注" : ("fav".equals(key) ? "收藏" : "评论");
        calibKey = null;
        toast(name + "位置已记住 " + Math.round(nx * 100) + "% / " + Math.round(ny * 100) + "%");
    }

    private void startDouyinRun(DouyinRemote.Config cfg, String host, int port) {
        if (douyinRunning) { toast("已经在跑了"); return; }
        douyinRunning = true;
        douyinStop.set(false);
        final int w = devW > 0 ? devW : 1080;
        final int h = devH > 0 ? devH : 2400;
        setState("抖音刷起", 0x44FE2C55);
        toast("开始刷 " + cfg.count + " 条，点「抖音 → 停止」可打断");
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
                        setState("已连接", 0x3310B981);
                    }));
        });
    }

    private void stopDouyin() {
        douyinStop.set(true);
        DouyinTaskService.requestStop();
        toast("已发停止信号");
    }

    private void showGrabResult(final String link) {
        new AlertDialog.Builder(this)
                .setTitle("抓到抖音链接")
                .setMessage(link)
                .setPositiveButton("解析并下载", (d, w2) -> douyinWorker.submit(() -> {
                    try {
                        final DouyinParser.Result r = DouyinParser.parse(link);
                        ui.post(() -> {
                            DouyinDownloader.Listener l = new DouyinDownloader.Listener() {
                                @Override public void onStart(String label) { toast("开始下载：" + label); }
                                @Override public void onProgress(int percent, String label) {
                                    if (douyinStatusTv != null) douyinStatusTv.setText(label + " " + percent + "%");
                                }
                                @Override public void onDone(String message) { toast(message); }
                                @Override public void onError(String message) { toast(message); }
                            };
                            if (r.videoUrl != null && !r.videoUrl.isEmpty()) DouyinDownloader.downloadVideo(this, r, l);
                            else DouyinDownloader.downloadImages(this, r, l);
                        });
                    } catch (Throwable t) {
                        ui.post(() -> toast("解析失败：" + t.getMessage()));
                    }
                }))
                .setNeutralButton("复制链接", (d, w2) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("douyin", link));
                    toast("已复制");
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showMore() {
        String[] items = {"锁屏 / 亮屏", "解锁（上滑）", "回主桌面", "重启对方设备（需授权）", "连接说明", "我这台当被控端"};
        new AlertDialog.Builder(this)
                .setTitle("更多")
                .setItems(items, (d, which) -> {
                    if (!adb.isReady()) { toast("先连接"); return; }
                    if (which == 0) keyAsync(26);
                    else if (which == 1) {
                        worker.submit(() -> adb.swipe(devW / 2, (int) (devH * 0.8), devW / 2, (int) (devH * 0.2), 260));
                    } else if (which == 2) keyAsync(3);
                    else if (which == 3) new AlertDialog.Builder(this)
                            .setMessage("会让对方手机立刻重启，没保存的东西可能丢。继续？")
                            .setPositiveButton("重启", (d2, w2) -> worker.submit(() -> adb.exec("reboot", 5000)))
                            .setNegativeButton("取消", null).show();
                    else if (which == 4) showHelp();
                    else startActivity(new Intent(this, RemoteHostActivity.class));
                }).show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setMessage("【无线】两台在同一 Wi-Fi：\n"
                        + "1. 对方进「开发者选项 → 无线调试」，打开\n"
                        + "2. 点「使用配对码配对设备」拿到配对码（配对端口和 5555 不是同一个）\n"
                        + "3. 对方「无线调试」页面上会显示 IP:端口（形如 192.168.1.23:5555）\n"
                        + "4. 这里填 IP 和端口连，第一次对方要点「允许」\n\n"
                        + "【USB】对方插上本机：\n"
                        + "用 OTG 或经电脑 adb forward 到 127.0.0.1:5555 后，填 127.0.0.1:5555\n\n"
                        + "【为什么还要点允许】Android 系统级的调试授权，任何 App 都不能绕过。")
                .setPositiveButton("知道了", null).show();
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
        playing = false;
        recording = false;
        stopMirror();
        douyinStop.set(true);
        douyinWorker.shutdownNow();
        inputAdb.close();
        adb.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
