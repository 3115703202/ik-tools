package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * 下载前台服务：把下载进程钉在前台，切后台、锁屏、清最近任务都不再被系统回收。
 * 只负责保活、WakeLock 与一条汇总通知，真正的下载线程在 DownloadCenter / PanDownloader 里。
 */
public class DownloadService extends Service {

    private static final String CH = "ik_download_fg";
    private static final int ID = 0xDD02;
    private static long lastSync = 0;
    private static PowerManager.WakeLock wake;

    public static void start(Context c) {
        try {
            Intent i = new Intent(c, DownloadService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Throwable ignored) {}
    }

    public static void stop(Context c) {
        try { c.stopService(new Intent(c, DownloadService.class)); } catch (Throwable ignored) {}
    }

    /** PanDownloader 进度入口；name 仅用于调试，实际标题从活动任务取。 */
    public static void syncPan(Context c, String name, int pct, long done) {
        sync(c);
    }

    /** 由下载引擎在进度变化时调用，节流 600ms 重建一次通知 */
    public static void sync(Context c) {
        if (c == null) return;
        int active = 0, pct = 0;
        String name = null;
        long done = 0, total = 0;

        int panActive = PanDownloader.activeCount();
        if (panActive > 0) {
            active += panActive;
            name = PanDownloader.activeName();
            pct = Math.max(0, PanDownloader.activePct());
        }
        for (DownloadCenter.Task t : DownloadCenter.tasks()) {
            if (t.finished || t.canceled || t.error != null) continue;
            active++;
            if (name == null) name = t.name;
            done += t.done;
            total += t.total;
        }
        if (active == 0) {
            releaseWake();
            stop(c);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSync < 600) return;
        lastSync = now;
        acquireWake(c);
        if (pct <= 0 && total > 0) pct = (int) (done * 100 / total);
        Notification n = build(c, active == 1 && name != null ? name : (I18n.t("正在下载 ") + active + " 个文件"),
                pct, total <= 0 && panActive == 0);
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID, n);
        } catch (Throwable ignored) {}
    }

    private static void acquireWake(Context c) {
        try {
            if (wake == null) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                if (pm == null) return;
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IK:download");
                wake.setReferenceCounted(false);
            }
            if (!wake.isHeld()) wake.acquire(10 * 60 * 1000L);
        } catch (Throwable ignored) {}
    }

    private static void releaseWake() {
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Throwable ignored) {}
    }

    private static Notification build(Context c, String text, int pct, boolean indeterminate) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(CH, I18n.t("下载保活"), NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
        Intent open = new Intent(c, DownloadActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 2, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("IK 下载中心")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (indeterminate) b.setProgress(100, 0, true);
        else b.setProgress(100, Math.max(0, Math.min(100, pct)), false);
        return b.build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        acquireWake(this);
        startForeground(ID, build(this, I18n.t("准备下载…"), 0, true));
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        releaseWake();
        try { stopForeground(true); } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
