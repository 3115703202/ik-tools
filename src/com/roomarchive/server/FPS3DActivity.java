package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.app.ActivityManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class FPS3DActivity extends BaseActivity {

    private WebView wv;
    private GyroBridge gyro;
    private LanBridge lan;
    private boolean loadErrorShown = false;
    /** 温度轮询：每 20 秒读一次机身温度，分级推给页面做降档（原来只在 onResume 查一次）。 */
    private final Handler thermalH = new Handler(Looper.getMainLooper());
    private int thermalRunnableLevel = -1;
    private final Runnable thermalTick = new Runnable() {
        @Override public void run() {
            pushThermal();
            thermalH.postDelayed(this, 20000);
        }
    };

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P0.attach(this, I18n.t("3D 枪战"));
        if (!PluginGate.ensure(this, "fps")) return;
        final String pageUrl = PluginManager.fileUrl(this, "fps", "fps3d.html");
        if (pageUrl == null) { finish(); return; }

        // 全屏沉浸 + 常亮
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // 横竖屏都跟随系统：竖屏有专门的 HUD 收紧布局，不再把屏幕锁死
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

        wv = new WebView(this);
        wv.setBackgroundColor(0xFF000000);

        WebSettings st = wv.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setUseWideViewPort(true);
        st.setLoadWithOverviewMode(true);
        // 扩展包在 files/plugins 下，允许页面加载同目录 js / 图片
        st.setAllowFileAccess(true);
        if (Build.VERSION.SDK_INT >= 16) {
            st.setAllowFileAccessFromFileURLs(true);
            st.setAllowUniversalAccessFromFileURLs(true);
        }
        st.setMediaPlaybackRequiresUserGesture(false);
        st.setSupportZoom(false);
        st.setBuiltInZoomControls(false);
        st.setDisplayZoomControls(false);
        st.setCacheMode(WebSettings.LOAD_NO_CACHE);
        // 系统字体缩放不能把游戏 HUD 撑歪，3D 页固定 100% 字号
        st.setTextZoom(100);
        st.setJavaScriptCanOpenWindowsAutomatically(false);
        if (Build.VERSION.SDK_INT >= 21) {
            st.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (url != null && url.contains("fps3d.html")) {
                    P0.action(I18n.t("3D 枪战"), I18n.t("加载完成"), url);
                    String cb = Telemetry.getBase(FPS3DActivity.this);
                    if (!cb.isEmpty()) {
                        view.evaluateJavascript("window.IK_CLOUD_BASE=" + org.json.JSONObject.quote(cb), null);
                    }
                    // 设备分级：把真实 RAM / 核数 / 像素密度推给页面，WebView 里的 navigator 常缺这些
                    view.evaluateJavascript("window.IKDeviceInfo&&IKDeviceInfo(" + deviceInfoJson() + ")", null);
                    view.evaluateJavascript("window.IKThermal&&IKThermal(0,0)", null);
                }
            }

            @Override public void onReceivedError(WebView view, int errorCode,
                                                  String description, String failingUrl) {
                if (failingUrl == null || !failingUrl.equals(view.getUrl())) return;
                P0.action(I18n.t("3D 枪战"), I18n.t("加载失败"), failingUrl + " · " + description + " (" + errorCode + ")");
                showLoadError(description);
            }

            @Override public boolean onRenderProcessGone(WebView view,
                                                         android.webkit.RenderProcessGoneDetail detail) {
                P0.action(I18n.t("3D 枪战"), I18n.t("渲染进程退出"), detail == null ? "" : detail.toString());
                showLoadError(I18n.t("渲染进程被系统回收"));
                return true;
            }
        });
        wv.setVerticalScrollBarEnabled(false);
        wv.setHorizontalScrollBarEnabled(false);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        wv.setLongClickable(false);
        wv.setOnLongClickListener(v -> true);

        gyro = new GyroBridge(this);
        wv.addJavascriptInterface(gyro, "IKGyro");
        lan = new LanBridge(wv);
        wv.addJavascriptInterface(lan, "IKLan");
        wv.loadUrl(pageUrl);
        setContentView(wv);

        hideSystemBars();
    }

    private void showLoadError(String why) {
        runOnUiThread(() -> {
            if (isFinishing() || loadErrorShown) return;
            loadErrorShown = true;
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("游戏页面没加载出来"))
                    .setMessage((why == null ? I18n.t("未知原因") : why)
                            + I18n.t("\n\n可以重试；多次失败请检查插件包是否完整。"))
                    .setNegativeButton(I18n.t("退出"), (d, w) -> finish())
                    .setPositiveButton(I18n.t("重试"), (d, w) -> {
                        loadErrorShown = false;
                        recreate();
                    })
                    .show();
        });
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 19) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onPause() {
        super.onPause();
        thermalH.removeCallbacks(thermalTick);
        if (gyro != null) gyro.pause();
        if (wv != null) {
            // 切到后台先让游戏暂停，回来不会已经被打死
            wv.evaluateJavascript("(function(){try{if(window.IKPause)window.IKPause();}catch(e){}})()", null);
            wv.onPause();
            wv.pauseTimers();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gyro != null) gyro.resume();
        if (wv != null) {
            wv.onResume();
            wv.resumeTimers();
        }
        checkThermal();
        thermalH.removeCallbacks(thermalTick);
        thermalH.postDelayed(thermalTick, 12000);
    }

    /** 真实硬件信息：RAM(GB) / 逻辑核数 / 像素密度 / 屏幕尺寸，页面据此定档位。 */
    private String deviceInfoJson() {
        float ramGB = 0f;
        boolean low = false;
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                ramGB = mi.totalMem / 1073741824f;
                low = mi.lowMemory;
            }
        } catch (Throwable ignored) {}
        int cores = Runtime.getRuntime().availableProcessors();
        float dpr = getResources().getDisplayMetrics().density;
        int wdp = getResources().getConfiguration().screenWidthDp;
        int hdp = getResources().getConfiguration().screenHeightDp;
        return "{\"ramGB\":" + String.format(Locale.US, "%.1f", ramGB)
                + ",\"cores\":" + cores
                + ",\"dpr\":" + String.format(Locale.US, "%.2f", dpr)
                + ",\"w\":" + wdp + ",\"h\":" + hdp
                + ",\"low\":" + low + "}";
    }

    /** 每 20 秒一次：温度 0–3 级推给页面，级别变了页面才真正改像素比，避免反复重排。 */
    private void pushThermal() {
        if (wv == null) return;
        try {
            Intent it = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (it == null) return;
            int deci = it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int plugged = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            int pct = scale > 0 ? Math.round(level * 100f / scale) : 100;
            int lv = thermalLevel(deci, pct, plugged);
            thermalRunnableLevel = lv;
            // 级别没变也推一次：页面按当前温度刷新读数，只有级别变化才真正改像素比
            wv.evaluateJavascript("window.IKThermal&&IKThermal(" + lv + ","
                    + (deci > 0 ? String.format(Locale.US, "%.1f", deci / 10f) : "0") + ")", null);
        } catch (Throwable ignored) {}
    }

    /** 温度分级：<38 正常 0，38–41 温热 1，41–43.5 偏热 2，≥43.5 过热 3；低电量无充电至少 2 级。 */
    private static int thermalLevel(int deciC, int pct, int plugged) {
        int lv;
        if (deciC <= 0) lv = 0;
        else if (deciC < 380) lv = 0;
        else if (deciC < 410) lv = 1;
        else if (deciC < 435) lv = 2;
        else lv = 3;
        if (pct <= 15 && plugged == 0) lv = Math.max(lv, 2);
        return lv;
    }

    /** 温度过高或低电量时自动降画质，避免掉帧、发烫、突然关机 */
    private void checkThermal() {
        try {
            Intent it = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (it == null || wv == null) return;
            int temp = it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int plugged = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            int pct = scale > 0 ? Math.round(level * 100f / scale) : 100;
            boolean hot = temp >= 420;
            boolean low = pct <= 15 && plugged == 0;
            if (hot || low) {
                String why = hot ? I18n.t("设备温度偏高") : I18n.t("电量偏低");
                wv.evaluateJavascript("(function(){try{window.IKPerf&&IKPerf('low','" + why + "');}catch(e){}})()", null);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (wv == null) return;
        // 系统转屏是瞬切，先压暗再淡回，遮住 WebView 重排的一帧错位
        wv.animate().cancel();
        wv.setAlpha(0.35f);
        wv.animate().alpha(1f).setStartDelay(90).setDuration(UiMotion.FADE)
                .setInterpolator(UiMotion.EASE_OUT).start();
        wv.postDelayed(() -> {
            if (wv != null) {
                wv.evaluateJavascript("(function(){try{window.IKOrientation&&IKOrientation.refresh();" +
                        "if(window.IKResize)IKResize();}catch(e){}})()", null);
            }
        }, 110);
    }

    @Override
    public void onBackPressed() {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("退出对局"))
                .setMessage(I18n.t("当前战绩会保存在本机，确定退出 3D 枪战？"))
                .setNegativeButton(I18n.t("继续游戏"), null)
                .setPositiveButton(I18n.t("退出"), (d, w) -> {
                    try {
                        if (wv != null) wv.evaluateJavascript("(function(){try{window.IKPause&&IKPause();}catch(e){}})()", null);
                    } catch (Throwable ignored) {}
                    finish();
                })
                .show();
    }

    @Override
    protected void onDestroy() {
        thermalH.removeCallbacks(thermalTick);
        if (gyro != null) gyro.close();
        if (lan != null) lan.close();
        if (wv != null) {
            wv.destroy();
            wv = null;
        }
        super.onDestroy();
    }



    /**
     * 局域网单挑桥：TCP 45873 上跑一个极简 WebSocket 服务端。
     * 房主页面收消息走 IKLanOn(json) 回调（不再轮询），对手页面用原生 WebSocket 直连。
     */
    static class LanBridge {
        static final int PORT = 45873;
        private final WebView page;
        private volatile String state = "idle";
        private volatile String detail = "";
        private volatile boolean stopping = false;
        private ServerSocket server;
        private Socket socket;
        private InputStream in;
        private OutputStream out;
        private Thread acceptThread, readThread, writeThread;
        private final LinkedBlockingQueue<String> outbox = new LinkedBlockingQueue<>();
        private final java.util.concurrent.ConcurrentLinkedQueue<String> inbox = new java.util.concurrent.ConcurrentLinkedQueue<>();

        LanBridge(WebView wv) { page = wv; }

        @JavascriptInterface public int port() { return PORT; }

        @JavascriptInterface public String status() { return state + "|" + detail; }

        @JavascriptInterface public void setCloudBase(String base) {
            if (App.get() != null) Telemetry.setBase(App.get(), base);
        }

        @JavascriptInterface public String localIp() {
            try {
                Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
                if (ifs == null) return "";
                for (NetworkInterface nif : Collections.list(ifs)) {
                    if (!nif.isUp() || nif.isLoopback()) continue;
                    for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                        if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                            return addr.getHostAddress();
                        }
                    }
                }
            } catch (Throwable ignored) {}
            return "";
        }

        @JavascriptInterface public boolean startHost() {
            stopAll();
            stopping = false;
            state = "hosting"; detail = "";
            acceptThread = new Thread(() -> {
                try {
                    ServerSocket ss = new ServerSocket();
                    ss.setReuseAddress(true);
                    ss.bind(new InetSocketAddress(PORT));
                    server = ss;
                    Socket s = ss.accept();
                    handshake(s);
                    attach(s);
                } catch (Throwable e) {
                    if (!stopping && !"connected".equals(state)) {
                        state = "error";
                        detail = I18n.t("开房失败：") + msg(e);
                    }
                }
            }, "ik-lan-host");
            acceptThread.setDaemon(true);
            acceptThread.start();
            return true;
        }

        /** 对手侧由网页原生 WebSocket 直连，这里仅做兜底提示 */
        @JavascriptInterface public boolean join(String ip) {
            state = "error";
            detail = I18n.t("请用房间码连接");
            return false;
        }

        @JavascriptInterface public void send(String json) {
            if (json == null || !"connected".equals(state)) return;
            if (outbox.size() > 120) outbox.poll();
            outbox.offer(json);
        }

        /** 兼容旧调用；WebSocket 下不再需要轮询 */
        @JavascriptInterface public String poll() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 20; i++) {
                String m = inbox.poll();
                if (m == null) break;
                sb.append(m).append('\n');
            }
            return sb.toString();
        }

        @JavascriptInterface public void stop() { stopAll(); state = "closed"; detail = ""; }

        // ---------------- WebSocket ----------------

        private void handshake(Socket s) throws Exception {
            InputStream raw = s.getInputStream();
            OutputStream os = s.getOutputStream();
            String key = null;
            int guard = 0;
            while (guard++ < 80) {
                String line = readLine(raw);
                if (line == null || line.isEmpty()) break;
                int c = line.indexOf(':');
                if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("Sec-WebSocket-Key")) {
                    key = line.substring(c + 1).trim();
                }
            }
            if (key == null) throw new Exception(I18n.t("不是 WebSocket 握手"));
            String magic = key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
            byte[] sha = java.security.MessageDigest.getInstance("SHA-1").digest(magic.getBytes("UTF-8"));
            String accept = android.util.Base64.encodeToString(sha, android.util.Base64.NO_WRAP);
            String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            os.write(resp.getBytes("UTF-8"));
            os.flush();
        }

        private void attach(Socket s) throws Exception {
            socket = s;
            s.setTcpNoDelay(true);
            in = s.getInputStream();
            out = s.getOutputStream();
            detail = s.getInetAddress().getHostAddress();
            state = "connected";

            readThread = new Thread(() -> {
                try {
                    while (!stopping) {
                        String m = readFrame();
                        if (m == null) break;
                        if (m.isEmpty()) continue;
                        if (m.length() > 400) m = m.substring(0, 400);
                        deliver(m);
                    }
                } catch (Throwable ignored) {}
                if (!stopping) { state = "closed"; detail = I18n.t("对手已断开"); }
            }, "ik-lan-read");
            readThread.setDaemon(true);
            readThread.start();

            writeThread = new Thread(() -> {
                try {
                    while (!stopping) {
                        String line = outbox.take();
                        writeFrame(line);
                    }
                } catch (Throwable ignored) {}
            }, "ik-lan-write");
            writeThread.setDaemon(true);
            writeThread.start();
        }

        private void deliver(String msg) {
            inbox.offer(msg);
            if (page == null) return;
            final String js = "window.IKLanOn&&window.IKLanOn(" + org.json.JSONObject.quote(msg) + ")";
            page.post(() -> {
                try { page.evaluateJavascript(js, null); } catch (Throwable ignored) {}
            });
        }

        private String readFrame() throws Exception {
            int b0 = in.read();
            if (b0 < 0) return null;
            int op = b0 & 0x0f;
            int b1 = in.read();
            if (b1 < 0) return null;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7f;
            if (len == 126) {
                len = ((in.read() & 0xff) << 8) | (in.read() & 0xff);
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | (in.read() & 0xff);
            }
            if (len > 64 * 1024) throw new Exception(I18n.t("帧过大"));
            byte[] mask = new byte[4];
            if (masked) readFully(mask);
            byte[] data = new byte[(int) len];
            readFully(data);
            if (masked) for (int i = 0; i < data.length; i++) data[i] ^= mask[i % 4];
            if (op == 8) return null;                        // close
            if (op == 9) { writeFrameRaw(10, data); return ""; } // ping -> pong
            if (op == 10) return "";
            return new String(data, "UTF-8");
        }

        private void writeFrame(String text) throws Exception {
            writeFrameRaw(1, text.getBytes("UTF-8"));
        }

        private synchronized void writeFrameRaw(int op, byte[] data) throws Exception {
            if (out == null) return;
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            b.write(0x80 | op);
            int len = data.length;
            if (len < 126) {
                b.write(len);
            } else if (len < 65536) {
                b.write(126);
                b.write((len >> 8) & 0xff);
                b.write(len & 0xff);
            } else {
                b.write(127);
                for (int i = 7; i >= 0; i--) b.write((int) (((long) len >> (8 * i)) & 0xff));
            }
            b.write(data, 0, data.length);
            out.write(b.toByteArray());
            out.flush();
        }

        private void readFully(byte[] buf) throws Exception {
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r < 0) throw new java.io.EOFException();
                off += r;
            }
        }

        private String readLine(InputStream is) throws Exception {
            StringBuilder sb = new StringBuilder();
            int c;
            while ((c = is.read()) >= 0) {
                if (c == '\n') break;
                if (c != '\r') sb.append((char) c);
                if (sb.length() > 512) break;
            }
            if (c < 0 && sb.length() == 0) return null;
            return sb.toString();
        }

        void close() { stopAll(); }

        private void stopAll() {
            stopping = true;
            state = "idle"; detail = "";
            try { if (server != null) server.close(); } catch (Throwable ignored) {}
            try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
            server = null; socket = null; in = null; out = null;
            if (acceptThread != null) acceptThread.interrupt();
            if (readThread != null) readThread.interrupt();
            if (writeThread != null) writeThread.interrupt();
            acceptThread = null; readThread = null; writeThread = null;
            outbox.clear(); inbox.clear();
        }

        private String msg(Throwable e) {
            String m = e.getMessage();
            return (m == null || m.isEmpty()) ? e.getClass().getSimpleName() : m;
        }
    }

    /** 原生陀螺仪/旋转矢量瞄准，向网页暴露 IKGyro.read()，返回自上次读取以来的 yaw/pitch 增量（弧度）。 */
    static class GyroBridge implements SensorEventListener {
        private SensorManager sm;
        private final Sensor sensor;
        private final Context ctx;
        private boolean enabled = false;
        private boolean resumed = true;
        private boolean hasLast = false;
        private float lastYaw = 0f, lastPitch = 0f;
        private long lastGyroTs = 0L;
        private float accYaw = 0f, accPitch = 0f;

        GyroBridge(Context c) {
            ctx = c;
            sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
            Sensor s = null;
            if (sm != null) {
                s = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
                if (s == null) s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
                if (s == null) s = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            }
            sensor = s;
        }

        @JavascriptInterface public boolean available() { return sensor != null; }

        @JavascriptInterface public void setEnabled(boolean on) {
            synchronized (this) {
                enabled = on;
                hasLast = false;
                lastGyroTs = 0L;
                accYaw = 0f; accPitch = 0f;
                if (on && resumed) register();
                else unregister();
            }
        }

        @JavascriptInterface public void reset() {
            synchronized (this) {
                hasLast = false;
                lastGyroTs = 0L;
                accYaw = 0f; accPitch = 0f;
            }
        }

        @JavascriptInterface public String read() {
            synchronized (this) {
                String out = String.format(Locale.US, "%.5f,%.5f", accYaw, accPitch);
                accYaw = 0f; accPitch = 0f;
                return out;
            }
        }

        void pause() {
            synchronized (this) {
                resumed = false;
                unregister();
                hasLast = false;
                lastGyroTs = 0L;
                accYaw = 0f; accPitch = 0f;
            }
        }

        void resume() {
            synchronized (this) {
                resumed = true;
                if (enabled) register();
            }
        }

        void close() {
            synchronized (this) {
                enabled = false;
                unregister();
                sm = null;
            }
        }

        private void register() {
            if (sm != null && sensor != null && enabled && resumed) {
                // 多次 setEnabled/onResume 可能重复注册，先解绑再挂，避免一份数据回调两次
                sm.unregisterListener(this);
                hasLast = false;
                lastGyroTs = 0L;
                accYaw = 0f;
                accPitch = 0f;
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
            }
        }

        private void unregister() {
            if (sm != null) sm.unregisterListener(this);
        }

        @Override public void onSensorChanged(SensorEvent e) {
            if (!enabled || !resumed || e.values == null || e.values.length < 3) return;
            if (sensor != null && sensor.getType() == Sensor.TYPE_GYROSCOPE) {
                if (e.timestamp == 0) return;
                if (lastGyroTs == 0L) { lastGyroTs = e.timestamp; return; }
                float dt = (e.timestamp - lastGyroTs) / 1e9f;
                lastGyroTs = e.timestamp;
                if (dt <= 0f || dt > 0.2f) return;
                // 设备坐标：绕 Y 轴是左右转（yaw），绕 X 轴是抬头/低头（pitch）。
                // 原实现把 X 当 yaw、Y 当 pitch，只有旋转矢量机型正常，纯陀螺仪机型会斜着飘。
                accYaw -= e.values[1] * dt;
                accPitch -= e.values[0] * dt;
                return;
            }
            float[] r = new float[9];
            float[] outR = new float[9];
            float[] ori = new float[3];
            try {
                SensorManager.getRotationMatrixFromVector(r, e.values);
                int rotation = 0;
                if (ctx instanceof Activity) {
                    rotation = ((Activity) ctx).getWindowManager().getDefaultDisplay().getRotation();
                }
                int ax = SensorManager.AXIS_X, ay = SensorManager.AXIS_Y;
                if (rotation == Surface.ROTATION_90) { ax = SensorManager.AXIS_Y; ay = SensorManager.AXIS_MINUS_X; }
                else if (rotation == Surface.ROTATION_270) { ax = SensorManager.AXIS_MINUS_Y; ay = SensorManager.AXIS_X; }
                else if (rotation == Surface.ROTATION_180) { ax = SensorManager.AXIS_MINUS_X; ay = SensorManager.AXIS_MINUS_Y; }
                SensorManager.remapCoordinateSystem(r, ax, ay, outR);
                SensorManager.getOrientation(outR, ori);
            } catch (Throwable ignored) { return; }

            if (!hasLast) {
                lastYaw = ori[0]; lastPitch = ori[1]; hasLast = true;
                return;
            }
            float dy = wrap(ori[0] - lastYaw);
            float dp = ori[1] - lastPitch;
            lastYaw = ori[0]; lastPitch = ori[1];
            // 原先这里取负，JS 默认又乘 -1，左右被翻了两次；这里改回正向，JS 默认即朝正确方向。
            // 手抖/传感器零漂别直接进视角：小于约 0.03°/帧 的增量丢掉
            if (Math.abs(dy) > 0.00015f) accYaw += dy;
            if (Math.abs(dp) > 0.00015f) accPitch += dp;
        }

        private float wrap(float a) {
            while (a > (float)Math.PI) a -= (float)(Math.PI * 2);
            while (a < -(float)Math.PI) a += (float)(Math.PI * 2);
            return a;
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    }
}
