package com.roomarchive.server;

import android.content.Intent;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** 灵动岛通知监听：只把通知标题/正文发给 IslandService，不存储、不上传。 */
public class IslandNotificationListener extends NotificationListenerService {
    private String lastLine = "";
    private long lastAt = 0;

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            String pkg = sbn.getPackageName();
            if ("com.roomarchive.server".equals(pkg)) return;
            // 常驻通知（下载、天气、系统状态）不弹，音乐除外
            boolean music = "transport".equals(sbn.getNotification().category);
            if (!music && (sbn.getNotification().flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0) return;
            CharSequence title = sbn.getNotification().extras.getCharSequence("android.title");
            CharSequence text = sbn.getNotification().extras.getCharSequence("android.text");
            Intent i = new Intent("com.roomarchive.server.ISLAND_NOTIFY");
            i.setPackage(getPackageName());
            i.putExtra("pkg", pkg);
            i.putExtra("title", title == null ? "" : title.toString());
            i.putExtra("text", text == null ? "" : text.toString());
            String line = (title == null ? "" : title.toString()) + (text == null ? "" : text.toString());
            if (line.trim().isEmpty()) return;
            long now = System.currentTimeMillis();
            if (line.equals(lastLine) && now - lastAt < 3000) return;
            lastLine = line; lastAt = now;
            i.putExtra("music", music);
            sendBroadcast(i);
        } catch (Throwable ignored) {}
    }
}
