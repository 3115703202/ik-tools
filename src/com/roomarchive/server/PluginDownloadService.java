package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 插件下载前台服务：退出插件中心/锁屏后继续下载，串行队列，支持仅 Wi-Fi 与失败重试。
 */
public class PluginDownloadService extends Service {

    public static final String ACTION_ENQUEUE = "com.roomarchive.server.PLUGIN_ENQUEUE";
    public static final String ACTION_CANCEL = "com.roomarchive.server.PLUGIN_CANCEL";
    public static final String ACTION_STATE = "com.roomarchive.server.PLUGIN_STATE";
    public static final String ACTION_RESUME = "com.roomarchive.server.PLUGIN_RESUME";
    public static final String EXTRA_ID = "plugin_id";

    private static final String CHANNEL = "ik_plugin_download";
    private static final int NOTIF_ID = 4210;
    private static final String QUEUE_KEY = "plugin_queue";

    private ExecutorService pool;
    private volatile boolean processing;
    private ConnectivityManager.NetworkCallback netCallback;
    private PowerManager.WakeLock wakeLock;

    public static void enqueue(Context c, String id) {
        Intent it = new Intent(c, PluginDownloadService.class);
        it.setAction(ACTION_ENQUEUE);
        it.putExtra(EXTRA_ID, id);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(it);
        else c.startService(it);
    }

    public static void cancel(Context c, String id) {
        Intent it = new Intent(c, PluginDownloadService.class);
        it.setAction(ACTION_CANCEL);
        it.putExtra(EXTRA_ID, id);
        try { c.startService(it); } catch (Throwable ignored) {}
    }

    public static boolean isQueued(Context c, String id) {
        return queue(c).contains(id);
    }

    /** 进程被杀/系统回收后，重新进入插件中心时把未完成任务重新拉起。 */
    public static void resumePending(Context c) {
        if (queue(c).isEmpty()) return;
        Intent it = new Intent(c, PluginDownloadService.class);
        it.setAction(ACTION_RESUME);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(it);
        else c.startService(it);
    }

    private static List<String> queue(Context c) {
        String s = c.getSharedPreferences(PluginManager.PREFS, Context.MODE_PRIVATE)
                .getString(QUEUE_KEY, "");
        List<String> out = new ArrayList<>();
        if (s == null || s.trim().isEmpty()) return out;
        for (String x : s.split(",")) if (!x.trim().isEmpty() && !out.contains(x.trim())) out.add(x.trim());
        return out;
    }

    private static void saveQueue(Context c, List<String> q) {
        StringBuilder b = new StringBuilder();
        for (String x : q) {
            if (b.length() > 0) b.append(',');
            b.append(x);
        }
        c.getSharedPreferences(PluginManager.PREFS, Context.MODE_PRIVATE)
                .edit().putString(QUEUE_KEY, b.toString()).apply();
    }

    private static void addQueue(Context c, String id) {
        List<String> q = queue(c);
        if (!q.contains(id)) q.add(id);
        saveQueue(c, q);
    }

    private static void removeQueue(Context c, String id) {
        List<String> q = queue(c);
        q.remove(id);
        saveQueue(c, q);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        pool = Executors.newSingleThreadExecutor();
        PluginManager.loadCatalog(this);
        PluginManager.recoverAll(this);
        createChannel();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                netCallback = new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network network) {
                        if (PluginManager.wifiOnly(PluginDownloadService.this)
                                && PluginManager.isWifiConnected(PluginDownloadService.this)) {
                            process();
                        }
                    }
                };
                cm.registerDefaultNetworkCallback(netCallback);
            }
        } catch (Throwable ignored) {}
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IK:plugin-download");
                wakeLock.setReferenceCounted(false);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIF_ID, notification(I18n.t("插件下载"), I18n.t("准备中…"), 0, 0, false));
        String action = intent == null ? null : intent.getAction();
        String id = intent == null ? null : intent.getStringExtra(EXTRA_ID);
        if (ACTION_RESUME.equals(action)) {
            // 队列已经持久化，直接继续处理。
        } else if (ACTION_CANCEL.equals(action) && id != null) {
            removeQueue(this, id);
            PluginManager.setState(this, id, PluginManager.STATE_NONE, 0, 0, I18n.t("已取消"));
        } else if (id != null) {
            addQueue(this, id);
            PluginManager.setState(this, id, PluginManager.STATE_QUEUED, 0, 0, I18n.t("排队中"));
        }
        process();
        return START_NOT_STICKY;
    }

    private synchronized void process() {
        if (processing) return;
        processing = true;
        pool.execute(() -> {
            try {
                while (true) {
                    List<String> q = queue(this);
                    if (q.isEmpty()) {
                        stopForeground(true);
                        stopSelf();
                        return;
                    }
                    String id = q.get(0);
                    PluginManager.Plugin p = PluginManager.find(id);
                    if (p == null) {
                        removeQueue(this, id);
                        continue;
                    }
                    if (PluginManager.isInstalled(this, id) && !PluginManager.needsUpdate(this, p)) {
                        removeQueue(this, id);
                        PluginManager.setState(this, id, PluginManager.STATE_DONE, 0, 0, I18n.t("已安装"));
                        broadcast(id);
                        continue;
                    }
                    if (PluginManager.wifiOnly(this) && !PluginManager.isWifiConnected(this)) {
                        PluginManager.setState(this, id, PluginManager.STATE_WAITING_WIFI, 0, 0, I18n.t("等待 Wi-Fi"));
                        updateNotification(p.name + I18n.t(" 等待 Wi-Fi"), I18n.t("连接 Wi-Fi 后自动继续，已下载部分会保留"), 0, 0, true);
                        broadcast(id);
                        return; // 保持前台，网络回调会再次触发
                    }
                    downloadOne(p);
                }
            } finally {
                processing = false;
                releaseWake();
            }
        });
    }

    private void downloadOne(PluginManager.Plugin p) {
        acquireWake();
        PluginManager.setState(this, p.id, PluginManager.STATE_DOWNLOADING, 0, p.bytes, I18n.t("下载中"));
        updateNotification(p.name, I18n.t("准备下载 ") + PluginManager.formatSize(p.bytes), 0, p.bytes, true);
        broadcast(p.id);
        try {
            PluginManager.downloadAndInstall(this, p, (done, total) -> {
                PluginManager.setState(this, p.id, PluginManager.STATE_DOWNLOADING, done, total, I18n.t("下载中"));
                updateNotification(p.name,
                        PluginManager.formatSize(done) + " / " + PluginManager.formatSize(total),
                        done, total, true);
                broadcast(p.id);
            });
            PluginManager.setState(this, p.id, PluginManager.STATE_DONE, p.bytes, p.bytes, I18n.t("安装完成"));
            updateNotification(p.name, I18n.t("安装完成"), p.bytes, p.bytes, false);
            removeQueue(this, p.id);
            broadcast(p.id);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            PluginManager.setState(this, p.id, PluginManager.STATE_FAILED, 0, p.bytes, msg);
            updateNotification(p.name, I18n.t("下载失败：") + msg, 0, p.bytes, false);
            removeQueue(this, p.id);
            broadcast(p.id);
        } finally {
            releaseWake();
        }
    }

    private void broadcast(String id) {
        Intent it = new Intent(ACTION_STATE);
        it.setPackage(getPackageName());
        it.putExtra(EXTRA_ID, id);
        sendBroadcast(it);
    }

    private void acquireWake() {
        try {
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(30 * 60 * 1000L);
        } catch (Throwable ignored) {}
    }

    private void releaseWake() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("插件下载"),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(I18n.t("扩展插件下载与安装进度"));
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification notification(String title, String text, long done, long total, boolean ongoing) {
        Intent open = new Intent(this, PluginCenterActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pi)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true);
        if (total > 0) {
            b.setProgress(1000, (int) Math.min(1000, done * 1000 / total), false);
        } else {
            b.setProgress(0, 0, true);
        }
        return b.build();
    }

    private void updateNotification(String title, String text, long done, long total, boolean ongoing) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, notification(title, text, done, total, ongoing));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        processing = false;
        releaseWake();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && netCallback != null) cm.unregisterNetworkCallback(netCallback);
        } catch (Throwable ignored) {}
        if (pool != null) pool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
