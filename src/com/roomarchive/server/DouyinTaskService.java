package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 抖音定时刷的前台服务。
 * 闹钟到点后由 DouyinScheduleReceiver 拉起，自己重连被控机、按保存的参数刷完再退出。
 * 连接信息与参数都从 SharedPreferences 读，所以主控端只要成功连过一次就行。
 */
public class DouyinTaskService extends Service {

    public static final String ACTION_RUN = "com.roomarchive.server.DOUYIN_RUN";
    public static final String CHANNEL = "ik_douyin";
    private static final int NID = 0x0D7A;

    private static final AtomicBoolean running = new AtomicBoolean(false);
    private static final AtomicBoolean stopFlag = new AtomicBoolean(false);

    public static boolean isRunning() { return running.get(); }

    public static void requestStop() { stopFlag.set(true); }

    /** 参数落盘：主控端点「开始」或「定时」时调用 */
    public static void saveTask(Context c, String host, int port, DouyinRemote.Config cfg, int schedHour, int schedMin) {
        SharedPreferences sp = c.getSharedPreferences("ik_douyin_task", Context.MODE_PRIVATE);
        SharedPreferences.Editor e = sp.edit();
        e.putString("host", host == null ? "" : host);
        e.putInt("port", port);
        e.putInt("count", cfg.count);
        e.putInt("stay", cfg.staySec);
        e.putInt("like", cfg.likePct);
        e.putInt("follow", cfg.followPct);
        e.putInt("fav", cfg.favPct);
        e.putInt("comment", cfg.commentPct);
        e.putString("text", cfg.comment == null ? "" : cfg.comment);
        e.putFloat("fx", cfg.followX);
        e.putFloat("fy", cfg.followY);
        e.putFloat("vx", cfg.favX);
        e.putFloat("vy", cfg.favY);
        e.putFloat("cx", cfg.commentX);
        e.putFloat("cy", cfg.commentY);
        e.putInt("hour", schedHour);
        e.putInt("min", schedMin);
        e.apply();
    }

    public static DouyinRemote.Config loadConfig(Context c) {
        SharedPreferences sp = c.getSharedPreferences("ik_douyin_task", Context.MODE_PRIVATE);
        DouyinRemote.Config cfg = new DouyinRemote.Config();
        cfg.count = sp.getInt("count", 20);
        cfg.staySec = sp.getInt("stay", 6);
        cfg.likePct = sp.getInt("like", 30);
        cfg.followPct = sp.getInt("follow", 0);
        cfg.favPct = sp.getInt("fav", 0);
        cfg.commentPct = sp.getInt("comment", 0);
        cfg.comment = sp.getString("text", "");
        cfg.followX = sp.getFloat("fx", -1);
        cfg.followY = sp.getFloat("fy", -1);
        cfg.favX = sp.getFloat("vx", -1);
        cfg.favY = sp.getFloat("vy", -1);
        cfg.commentX = sp.getFloat("cx", -1);
        cfg.commentY = sp.getFloat("cy", -1);
        return cfg;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running.get()) {
            notify(I18n.t("已经在跑了"), I18n.t("抖音任务正在进行"));
            return START_NOT_STICKY;
        }
        SharedPreferences sp = getSharedPreferences("ik_douyin_task", MODE_PRIVATE);
        final String host = sp.getString("host", "");
        final int port = sp.getInt("port", 5555);
        final DouyinRemote.Config cfg = loadConfig(this);

        startForeground(NID, buildNotification(I18n.t("准备连接 ") + host + ":" + port, 0));
        running.set(true);
        stopFlag.set(false);

        new Thread(() -> {
            AdbRemote adb = new AdbRemote();
            try {
                final Object lock = new Object();
                final boolean[] ok = {false};
                adb.connect(this, host, port, (state, msg) -> {
                    if ("ready".equals(state)) {
                        synchronized (lock) { ok[0] = true; lock.notifyAll(); }
                    } else if ("closed".equals(state)) {
                        synchronized (lock) { lock.notifyAll(); }
                    }
                });
                synchronized (lock) {
                    long end = System.currentTimeMillis() + 20000;
                    while (!ok[0] && !adb.isReady() && System.currentTimeMillis() < end) {
                        try { lock.wait(500); } catch (InterruptedException ignored) {}
                        if (adb.isReady()) break;
                    }
                }
                if (!adb.isReady()) {
                    notify(I18n.t("没连上被控机"), adb.lastError() == null ? I18n.t("检查那台机是否还在同一 Wi-Fi") : adb.lastError());
                    return;
                }
                int[] size = sizeOf(adb);
                final AtomicInteger idx = new AtomicInteger(0);
                DouyinRemote.run(adb, cfg, size[0], size[1], stopFlag,
                        step -> startForeground(NID, buildNotification(step, idx.incrementAndGet())),
                        (success, msg) -> notify(success ? I18n.t("抖音任务结束") : I18n.t("抖音任务失败"), msg));
            } finally {
                try { adb.close(); } catch (Throwable ignored) {}
                running.set(false);
                stopSelf();
            }
        }, "douyin-task").start();
        return START_NOT_STICKY;
    }

    private int[] sizeOf(AdbRemote adb) {
        int w = 1080, h = 2400;
        try {
            String out = adb.exec("wm size", 5000);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(Override|Physical) size:\\s*(\\d+)x(\\d+)").matcher(out == null ? "" : out);
            int ox = 0, oy = 0, px = 0, py = 0;
            while (m.find()) {
                int a = Integer.parseInt(m.group(2)), b = Integer.parseInt(m.group(3));
                if ("Override".equals(m.group(1))) { ox = a; oy = b; } else { px = a; py = b; }
            }
            if (ox > 0) { w = ox; h = oy; } else if (px > 0) { w = px; h = py; }
        } catch (Throwable ignored) {}
        return new int[]{w, h};
    }

    private Notification buildNotification(String text, int progress) {
        ensureChannel();
        Intent i = new Intent(this, RemoteControlActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(I18n.t("抖音任务进行中"))
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(pi);
        return b.build();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("抖音任务"), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private void notify(String title, String text) {
        try {
            ensureChannel();
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_launcher).setContentTitle(title).setContentText(text)
                    .setAutoCancel(true);
            nm.notify(NID + 1, b.build());
        } catch (Throwable ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
