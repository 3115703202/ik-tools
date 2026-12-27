package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * IK 快传 5.5.200 · 传输保活
 *
 * 以前快传没有任何前台服务、也没有 WifiLock：大文件传到一半切后台或锁屏，
 * Activity 不可见后进程被系统冻结、WiFi 进省电休眠，连接直接断。
 * 这里补三样：
 *  1. 前台服务 + 常驻通知（写清在传什么、进度多少，点通知回快传页）
 *  2. PARTIAL_WAKE_LOCK（CPU 别睡）
 *  3. WIFI_MODE_FULL_HIGH_PERF 的 WifiLock（WiFi 别降频、别休眠）
 *
 * 只做保活，不承载任何传输逻辑；传输仍在 IKShare 里。停止由使用方判定：
 * 既不在接收、也没有发送在进行时才 stop，避免一边停接收把发送的锁也收了。
 */
public class IKShareService extends Service {

    public static final String ACTION_START = "com.roomarchive.server.IKSHARE_START";
    public static final String ACTION_STOP = "com.roomarchive.server.IKSHARE_STOP";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_PROGRESS = "progress";   // <0 表示不确定进度

    private static final String CHANNEL = "ik_share_run";
    private static final int NOTI_ID = 0x4D52;

    private static volatile boolean alive = false;
    private static long lastNotifyAt = 0;

    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;

    public static boolean isAlive() { return alive; }

    /** 拉起（或更新）前台服务。已在前台时只刷新文案，不重复申请锁。 */
    public static void start(Context c, String text, int progress) {
        if (c == null) return;
        try {
            Intent i = new Intent(c, IKShareService.class);
            i.setAction(ACTION_START);
            i.putExtra(EXTRA_TEXT, text);
            i.putExtra(EXTRA_PROGRESS, progress);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) {}
    }

    /** 传输进度刷新。节流到最多每 800ms 一次，免得通知栏一直在抖 */
    public static void tick(Context c, String text, int progress) {
        if (c == null) return;
        long now = System.currentTimeMillis();
        if (now - lastNotifyAt < 800) return;
        lastNotifyAt = now;
        start(c, text, progress);
    }

    public static void stop(Context c) {
        if (c == null) return;
        try { c.stopService(new Intent(c, IKShareService.class)); } catch (Throwable ignored) {}
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        alive = true;
        ensureChannel();
        try { startForeground(NOTI_ID, build(I18n.t("IK 快传运行中"), -1)); } catch (Throwable ignored) {}
        acquire();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(a)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // 5.6.83：这里原来是 START_STICKY。服务被系统回收后，Android 会拿一个 null intent
        // 把它重新拉起来——于是「没有接收、也没有发送」的状态下也会挂一个前台服务，
        // 还顺手 acquire 了 2 小时的 PARTIAL_WAKE_LOCK 和 WIFI_MODE_FULL_HIGH_PERF，
        // 用户看到的就是「快传明明关了，通知栏一直挂着、电也掉得快」。
        // 真正需要它时（开始接收 / 开始发送 / 传输进度）Activity 会主动 start，
        // 所以这里不需要粘性重启。
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String text = intent == null ? null : intent.getStringExtra(EXTRA_TEXT);
        int p = intent == null ? -1 : intent.getIntExtra(EXTRA_PROGRESS, -1);
        if (text == null || text.isEmpty()) text = I18n.t("IK 快传运行中");
        try {
            Notification n = build(text, p);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTI_ID, n);
            startForeground(NOTI_ID, n);
        } catch (Throwable ignored) {}
        acquire();     // 被系统杀掉重启后锁会丢，这里补回来
        return START_STICKY;
    }

    @Override public void onDestroy() {
        alive = false;
        release();
        // 5.6.83：以前只 release 锁，通知交给系统去收——部分机型（尤其 MIUI / EMUI）
        // 前台服务停了通知还挂在通知栏，点进去是一个已经没在传的快传页。
        try { stopForeground(true); } catch (Throwable ignored) {}
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_ID);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    // ───────────────── 锁 ─────────────────

    private void acquire() {
        try {
            if (wake == null || !wake.isHeld()) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ikshare:io");
                    wake.setReferenceCounted(false);
                    wake.acquire(2 * 60 * 60 * 1000L);   // 兜底 2 小时，防泄漏
                }
            }
        } catch (Throwable ignored) {}
        try {
            if (wifi == null || !wifi.isHeld()) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ikshare:wifi");
                    wifi.setReferenceCounted(false);
                    wifi.acquire();
                }
            }
        } catch (Throwable ignored) {}
    }

    private void release() {
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Throwable ignored) {}
        try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Throwable ignored) {}
        wake = null;
        wifi = null;
    }

    // ───────────────── 通知 ─────────────────

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("IK 快传传输中"),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }

    private Notification build(String text, int progress) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(getApplicationInfo().icon)
                .setContentTitle("IK 快传")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (progress >= 0) {
            b.setProgress(100, Math.min(100, progress), progress <= 0);
        } else {
            b.setProgress(0, 0, true);
        }
        try {
            Intent it = new Intent(this, IKShareActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            b.setContentIntent(PendingIntent.getActivity(this, 0x4D52, it,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } catch (Throwable ignored) {}
        return b.build();
    }
}
