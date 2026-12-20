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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 手机控手机 · 定时脚本服务。
 * 闹钟到点后在这里连上被控机，把存下来的脚本跑一遍，跑完按配置排下一次。
 */
public class RemoteScriptService extends Service {

    public static final String ACTION_RUN = "com.roomarchive.server.SCRIPT_RUN";
    private static final String CH = "ik_script_task";
    private static final int NID = 0x0D7B;

    private static final AtomicBoolean stopFlag = new AtomicBoolean(false);

    public static void requestStop() {
        stopFlag.set(true);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NID, buildNotification("定时脚本 · 准备连接"));
        stopFlag.set(false);
        final String host;
        final int port;
        final List<JSONObject> steps = new ArrayList<>();
        final int loops;
        try {
            SharedPreferences sp = getSharedPreferences(ScriptScheduler.PREF, Context.MODE_PRIVATE);
            host = sp.getString("host", "");
            port = sp.getInt("port", 5555);
            loops = Math.max(1, sp.getInt("loops", 1));
            JSONArray a = new JSONArray(sp.getString("steps", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) steps.add(o);
            }
        } catch (Throwable t) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (host.isEmpty() || steps.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        new Thread(() -> {
            AdbRemote adb = new AdbRemote();
            try {
                final Object lock = new Object();
                final boolean[] done = {false};
                adb.connect(this, host, port, (state, msg) -> {
                    if ("ready".equals(state) || "closed".equals(state)) {
                        synchronized (lock) {
                            done[0] = true;
                            lock.notifyAll();
                        }
                    }
                });
                long end = System.currentTimeMillis() + 20000;
                synchronized (lock) {
                    while (!done[0] && System.currentTimeMillis() < end) {
                        try { lock.wait(500); } catch (InterruptedException ignored) {}
                    }
                }
                if (!adb.isReady()) {
                    notifyText("定时脚本 · 连不上被控机 " + host + ":" + port);
                    return;
                }
                notifyText("定时脚本 · 开始执行 " + steps.size() + " 步");
                RemoteScript.run(adb, steps, loops, false, stopFlag, s -> notifyText("定时脚本 · " + s));
                notifyText("定时脚本 · 执行完成");
            } catch (Throwable t) {
                notifyText("定时脚本 · 出错：" + t.getMessage());
            } finally {
                try { adb.close(); } catch (Throwable ignored) {}
                try { ScriptScheduler.reschedule(this); } catch (Throwable ignored) {}
                stopSelf();
            }
        }, "ik-script-task").start();
        return START_NOT_STICKY;
    }

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "定时脚本",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, RemoteControlActivity.class);
        int pf = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) pf |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, pf);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        b.setContentTitle("IK 手机控手机").setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true).setContentIntent(pi);
        return b.build();
    }

    private void notifyText(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NID, buildNotification(text));
        } catch (Throwable ignored) {}
    }
}
