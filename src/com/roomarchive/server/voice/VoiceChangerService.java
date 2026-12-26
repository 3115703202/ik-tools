package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import java.util.HashSet;
import java.util.Set;

import com.roomarchive.server.R;
import com.roomarchive.server.RealtimeVoiceActivity;
import com.roomarchive.server.ShizukuManager;

import rikka.shizuku.Shizuku;

/** 实时变声前台服务：持有 Shizuku 注入连接、音频引擎和悬浮窗。 */
public class VoiceChangerService extends Service {

    private static final String TAG = "IKVoiceService";
    public static final String ACTION_START = "com.roomarchive.server.voice.START";
    public static final String ACTION_STOP = "com.roomarchive.server.voice.STOP";
    public static final String ACTION_UPDATE = "com.roomarchive.server.voice.UPDATE";
    public static final String ACTION_FLOAT_ON = "com.roomarchive.server.voice.FLOAT_ON";
    public static final String ACTION_FLOAT_OFF = "com.roomarchive.server.voice.FLOAT_OFF";
    public static final String ACTION_RECORD = "com.roomarchive.server.voice.RECORD";
    public static final String EXTRA_SECONDS = "seconds";

    private static final int NOTIF_ID = 9201;
    private static final String CHANNEL = "ik_voice_changer";

    private static volatile VoiceConfig sharedConfig = new VoiceConfig();
    private static volatile VoiceChangerService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private VoiceInjectClient injector;
    private VoiceEngine engine;
    private VoiceFloatWindow floating;
    private volatile boolean starting;
    private volatile boolean started;
    private static final long FIRST_TIMEOUT = 12000L;
    private static final long RETRY_TIMEOUT = 12000L;
    private volatile int bindAttempt = 0;

    private final Runnable slowHint = () -> {
        if (starting && !started) {
            VoiceState.publish(I18n.t("注入进程还在启动：Shizuku 第一次拉起要几秒，最多等 12 秒"));
        }
    };

    private final Runnable retryOrFail = new Runnable() {
        @Override public void run() {
            if (!starting || started) return;
            if (bindAttempt < 1) {
                bindAttempt++;
                VoiceState.publish(I18n.t("第一次没接到注入通道，自动再试一次…"));
                try {
                    final VoiceInjectClient c = injector;
                    // 5.5.143：重试不再只是再 bind 一次，而是先杀掉可能卡死的 :voice 进程再重来
                    if (c != null) c.hardReset();
                } catch (Throwable ignored) {}
                if (starting && !started) {
                    main.removeCallbacks(this);
                    main.postDelayed(this, RETRY_TIMEOUT);
                }
                return;
            }
            fail(I18n.t("注入服务连接超时：等了 ") + (FIRST_TIMEOUT + RETRY_TIMEOUT) / 1000 + I18n.t(" 秒，Shizuku 也没把注入进程的通道交回来。\n\n")
                    + I18n.t("当前状态：") + diag() + "\n\n"
                    + I18n.t("按这个顺序试：\n")
                    + I18n.t("1. 打开 Shizuku，确认它显示“正在运行”，不是“已停止”\n")
                    + I18n.t("2. 回来点“一键检测 / 重新绑定”，会清掉旧记录重新拉一次\n")
                    + I18n.t("3. 还不行：Shizuku 里把 IK 的授权关掉再打开，退后台重开 IK\n")
                    + I18n.t("4. 小米/红米：应用管理 → IK → 省电策略改成“无限制”，否则注入进程刚起就被系统杀"));
        }
    };

    /** 超时那一刻的底层状态，直接写进提示，省得用户再来回问。 */
    private String diag() {
        StringBuilder sb = new StringBuilder();
        try { sb.append("Shizuku v").append(Shizuku.getVersion()); } catch (Throwable t) { sb.append(I18n.t("Shizuku 版本读不到")); }
        try { sb.append(Shizuku.pingBinder() ? I18n.t("，binder 通") : I18n.t("，binder 断")); } catch (Throwable t) { sb.append(I18n.t("，binder 读不到")); }
        try {
            sb.append(Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ? I18n.t("，授权已给") : I18n.t("，授权没给"));
        } catch (Throwable t) { sb.append(I18n.t("，授权状态读不到")); }
        sb.append(I18n.t("，注入进程拉了 ")).append(bindAttempt + 1).append(I18n.t(" 次都没回执"));
        try {
            sb.append(ShizukuManager.voiceUserServiceAlive(this)
                    ? I18n.t("（:voice 进程在，说明进程起了但没交出 binder）")
                    : I18n.t("（:voice 进程不在，说明 Shizuku 没能把它拉起来）"));
        } catch (Throwable ignored) {}
        return sb.toString();
    }
    private int[] lastUids = new int[0];
    private boolean foregroundStarted;
    private boolean failed;

    public static VoiceConfig config() {
        return sharedConfig.clone();
    }

    public static boolean isRunning() {
        return VoiceState.running;
    }

    public static void start(Context ctx, VoiceConfig config) {
        sharedConfig = config.clone();
        Intent i = new Intent(ctx, VoiceChangerService.class).setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable t) {
            VoiceState.publishError(I18n.t("启动前台服务失败：") + t.getClass().getSimpleName());
        }
    }

    public static void update(Context ctx, VoiceConfig config) {
        sharedConfig = config.clone();
        Intent i = new Intent(ctx, VoiceChangerService.class).setAction(ACTION_UPDATE);
        try { ctx.startService(i); } catch (Throwable ignored) {}
    }

    public static void stop(Context ctx) {
        Intent i = new Intent(ctx, VoiceChangerService.class).setAction(ACTION_STOP);
        try { ctx.startService(i); } catch (Throwable ignored) {}
    }

    public static void toggleFloat(Context ctx, boolean on) {
        Intent i = new Intent(ctx, VoiceChangerService.class)
                .setAction(on ? ACTION_FLOAT_ON : ACTION_FLOAT_OFF);
        try { ctx.startService(i); } catch (Throwable ignored) {}
    }

    public static void stopFromNotification(Context ctx) {
        stop(ctx);
    }

    public static VoiceChangerService get() {
        return instance;
    }

    /**
     * 5.5.143：把当前的注入通道整个重置一次（杀 :voice 进程 + 重新 bind）。
     * 「一键检测 / 重新绑定」会调它，让那个按钮真的能救"bind 发出去但没回执"的状态。
     */
    public static boolean resetInject(Context ctx) {
        VoiceChangerService s = instance;
        if (s == null || s.injector == null) return false;
        try {
            s.injector.hardReset();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                VoiceState.publishError(I18n.t("没有麦克风权限：请回到页面点允许，再开始变声"));
                stopSelf();
                return START_NOT_STICKY;
            }
            ensureForeground();
            begin();
        } else if (ACTION_STOP.equals(action)) {
            shutdown(true);
        } else if (ACTION_UPDATE.equals(action)) {
            applyUpdate();
        } else if (ACTION_FLOAT_ON.equals(action)) {
            showFloat();
        } else if (ACTION_FLOAT_OFF.equals(action)) {
            hideFloat();
        } else if (ACTION_RECORD.equals(action)) {
            int sec = intent == null ? 0 : intent.getIntExtra(EXTRA_SECONDS, 0);
            toggleRecord(sec);
        }
        return START_NOT_STICKY;
    }

    private void ensureForeground() {
        try {
            Notification n = buildNotification(I18n.t("实时变声准备中"), I18n.t("正在连接 Shizuku 注入通道"));
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NOTIF_ID, n);
            }
            foregroundStarted = true;
        } catch (Throwable t) {
            Log.w(TAG, "startForeground failed", t);
            VoiceState.publishError(I18n.t("前台服务启动失败：") + t.getClass().getSimpleName());
        }
    }

    private void begin() {
        if (starting || started) return;
        failed = false;
        starting = true;
        VoiceState.starting = true;
        VoiceState.error = "";
        VoiceState.publish(I18n.t("正在连接 Shizuku…"));

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail(I18n.t("没有麦克风权限：请回到页面点允许，再开始变声"));
            return;
        }
        try {
            int auth = ShizukuManager.ensureAuthorized(this);
            if (auth != ShizukuManager.AUTH_OK) {
                if (auth == ShizukuManager.AUTH_DENIED) {
                    try { Shizuku.requestPermission(ShizukuManager.REQ_PERMISSION); } catch (Throwable ignored) {}
                }
                fail(ShizukuManager.authMessage(auth));
                return;
            }
        } catch (Throwable t) {
            fail(I18n.t("检查 Shizuku 失败：") + describe(t));
            return;
        }

        VoiceConfig cfg = sharedConfig.clone();
        if (cfg.targetUids == null || cfg.targetUids.length == 0) {
            cfg.targetUids = defaultTargets();
            sharedConfig = cfg.clone();
        }
        if (cfg.targetUids.length == 0) {
            fail(I18n.t("没有可注入的目标应用：请先选微信、QQ 或游戏"));
            return;
        }

        injector = new VoiceInjectClient(this);
        injector.setListener(new VoiceInjectClient.Listener() {
            @Override public void onReady() {
                main.post(() -> startInjecting(cfg));
            }

            @Override public void onError(String message) {
                main.post(() -> fail(message));
            }

            @Override public void onDisconnected() {
                main.post(() -> {
                    if (started || starting) fail(I18n.t("注入通道断开，请重新开始"));
                });
            }
        });
        injector.connect();
        if (failed || !starting) return;
        bindAttempt = 0;
        clearConnTimers();
        main.postDelayed(slowHint, 8000);
        main.postDelayed(retryOrFail, FIRST_TIMEOUT);
        VoiceState.publish(I18n.t("正在启动 shell 注入服务…"));
    }

    private void clearConnTimers() {
        main.removeCallbacks(slowHint);
        main.removeCallbacks(retryOrFail);
    }

    private void startInjecting(VoiceConfig cfg) {
        if (!starting || started) return;
        clearConnTimers();
        lastUids = cfg.targetUids.clone();
        String err = injector.start(cfg.targetUids, VoiceEngine.SR, 1);
        if (err != null) {
            fail(err);
            return;
        }
        engine = new VoiceEngine(this, injector, cfg, new VoiceEngine.Callback() {
            @Override public void onError(String message) {
                main.post(() -> fail(message));
            }

            @Override public void onStopped() {
                main.post(() -> {
                    VoiceState.running = false;
                    VoiceState.publish(I18n.t("已停止"));
                    shutdown(true);
                });
            }

            @Override public void onRecordingChanged(boolean recording, String path) {
                VoiceState.lastRecordPath = path == null ? "" : path;
                VoiceState.notifyAllListeners();
            }
        });
        VoiceEngine startingEngine = engine;
        new Thread(() -> {
            String err2 = startingEngine.start();
            main.post(() -> {
                if (!starting && !started) {
                    return;
                }
                if (err2 != null) {
                    fail(err2);
                    return;
                }
                started = true;
        starting = false;
        VoiceState.starting = false;
        VoiceState.running = true;
        VoiceState.presetId = cfg.presetId;
        VoiceState.monitor = cfg.monitor;
        VoiceState.bluetooth = cfg.bluetooth;
        VoiceState.targetUids = cfg.targetUids.clone();
                VoiceState.publish((cfg.rvcEnabled ? I18n.t("RVC 变声中 · ") : I18n.t("变声中 · ")) + I18n.t("去微信/QQ/游戏里说话试试"));
                updateNotification();
                if (cfg.floating) showFloat();
            });
        }, "ik-voice-start").start();
    }

    private void applyUpdate() {
        VoiceConfig cfg = sharedConfig.clone();
        if (engine != null) engine.update(cfg);
        if (injector != null && started && !sameUids(lastUids, cfg.targetUids)) {
            lastUids = cfg.targetUids.clone();
            String err = injector.setTargets(cfg.targetUids);
            if (err != null) {
                // 重建注入策略失败时音频引擎还在写旧轨道，必须完整停掉，避免假运行
                fail(err);
                return;
            }
        }
        VoiceState.presetId = cfg.presetId;
        VoiceState.monitor = cfg.monitor;
        VoiceState.bluetooth = cfg.bluetooth;
        VoiceState.targetUids = cfg.targetUids.clone();
        if (cfg.floating) showFloat();
        else hideFloat();
        if (floating != null) floating.sync(cfg);
        updateNotification();
        VoiceState.notifyAllListeners();
    }

    private static boolean sameUids(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    private int[] defaultTargets() {
        Set<String> pkgs = new HashSet<>(VoiceAppPicker.QUICK_PACKAGES);
        return VoiceAppPicker.resolveUids(this, pkgs);
    }

    private void toggleRecord(int seconds) {
        if (engine == null) {
            VoiceState.publishError(I18n.t("请先开始变声，再录音"));
            return;
        }
        if (engine.isRecording()) {
            engine.stopRecording();
            VoiceState.publish(I18n.t("录音已保存，可在页面试听"));
        } else {
            engine.startRecording(seconds == 0 ? -1 : seconds);
            VoiceState.publish(seconds > 0 ? I18n.t("正在录 ") + seconds + I18n.t(" 秒…") : I18n.t("正在录音…"));
        }
    }

    private void fail(String msg) {
        clearConnTimers();
        failed = true;
        starting = false;
        started = false;
        VoiceState.starting = false;
        VoiceState.running = false;
        VoiceState.publishError(msg);
        if (injector != null) {
            injector.disconnect();
            injector = null;
        }
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        hideFloat();
        VoiceState.level = 0f;
        updateNotification();
        if (foregroundStarted) {
            try { stopForeground(true); } catch (Throwable ignored) {}
            foregroundStarted = false;
        }
        stopSelf();
    }

    private void shutdown(boolean stopSelf) {
        clearConnTimers();
        starting = false;
        started = false;
        VoiceState.starting = false;
        VoiceState.running = false;
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        if (injector != null) {
            injector.disconnect();
            injector = null;
        }
        hideFloat();
        if (!failed) {
            VoiceState.error = "";
            VoiceState.publish(I18n.t("已停止"));
        }
        VoiceState.level = 0f;
        if (foregroundStarted) {
            try { stopForeground(true); } catch (Throwable ignored) {}
            foregroundStarted = false;
        }
        if (stopSelf) stopSelf();
    }

    private void showFloat() {
        if (!Settings.canDrawOverlays(this)) {
            VoiceState.publishError(I18n.t("没有悬浮窗权限：请在系统设置里允许 IK 显示在其他应用上层"));
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {}
            return;
        }
        if (floating == null) floating = new VoiceFloatWindow(this);
        floating.show(sharedConfig);
    }

    private void hideFloat() {
        if (floating != null) {
            floating.hide();
            floating = null;
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        shutdown(false);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("实时变声"), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(I18n.t("Shizuku 麦克风注入运行状态"));
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String title, String text) {
        Intent open = new Intent(this, RealtimeVoiceActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                        : PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop = new Intent(this, VoiceChangerService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 2, stop,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                        : PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_pause, I18n.t("停止"), ps).build());
        if (Build.VERSION.SDK_INT >= 21) b.setColor(Color.rgb(99, 102, 241));
        return b.build();
    }

    private void updateNotification() {
        if (!foregroundStarted) return;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                String title = VoiceState.running ? I18n.t("实时变声运行中") : I18n.t("实时变声已停止");
                String text = I18n.t(VoiceState.message);
                if (VoiceState.running && sharedConfig != null && !sharedConfig.rvcEnabled) {
                    text = text + I18n.t(" · 低延迟链路");
                }
                nm.notify(NOTIF_ID, buildNotification(title, text));
            }
        } catch (Throwable ignored) {
        }
    }

    private static String describe(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getClass().getSimpleName()
                + (root.getMessage() == null ? "" : ": " + root.getMessage());
    }
}
