package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 悬浮窗类服务的统一前台化。
 * Android 8 以后后台 Service 会被系统很快回收；FPS / 宠物 / 灵动岛要常驻，
 * 就必须在前台服务里跑，否则用户切到游戏时悬浮窗正好消失。
 */
public final class Fg {
    private Fg() {}

    public static void start(Context c, Class<? extends Service> cls) {
        Intent i = new Intent(c, cls);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void go(Service s, String channelId, String content, int id) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(channelId, I18n.t("IK 悬浮工具"),
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                NotificationManager nm = (NotificationManager) s.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(s, channelId)
                : new Notification.Builder(s);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("IK工具箱")
                .setContentText(content)
                .setOngoing(true);
        // 这里不能吞异常：startForegroundService 后 5 秒内必须 foreground，否则系统会直接崩服务
        s.startForeground(id, b.build());
    }
}
