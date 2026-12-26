package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 模拟通话进行中的前台服务（v5.5.147）。
 *
 * 对齐「游龙工具插件」的 DelayedCallService（foregroundServiceType = phoneCall）：
 * 来电已经交给系统 Telecom 画之后，进程里挂一个 PHONE_CALL 类型的前台服务，
 * 切后台 / 锁屏时系统的「返回通话」入口有据可依，进程也不容易被 ROM 当场回收。
 *
 * 类型申请失败（部分 ROM 对 phoneCall 类型额外校验）就退成普通前台服务，
 * 绝不因为这一层把来电本身搞崩——所有失败都吞掉。
 */
public class SimCallForegroundService extends Service {

    private static final String CH = "ik_simcall_active";
    private static final int NID = 0x5150;

    public static void start(Context c, String name, String number) {
        try {
            Intent i = new Intent(c, SimCallForegroundService.class);
            i.putExtra("name", name == null ? "" : name);
            i.putExtra("number", number == null ? "" : number);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) {}
    }

    public static void stop(Context c) {
        try { c.stopService(new Intent(c, SimCallForegroundService.class)); } catch (Throwable ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String name = intent == null ? "" : intent.getStringExtra("name");
        String number = intent == null ? "" : intent.getStringExtra("number");
        if (name == null || name.isEmpty()) name = I18n.t("未知号码");
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationChannel ch = new NotificationChannel(CH, I18n.t("模拟通话进行中"),
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            } catch (Throwable ignored) {}
        }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CH);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_simcall)
                .setContentTitle(I18n.t("模拟通话中 · ") + name)
                .setContentText(number)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_CALL)
                .setShowWhen(false);
        try {
            Intent open = new Intent(this, SimCallActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            b.setContentIntent(android.app.PendingIntent.getActivity(this, 0, open,
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
        } catch (Throwable ignored) {}
        Notification n = b.build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL);
            } else {
                startForeground(NID, n);
            }
        } catch (Throwable t) {
            // phoneCall 类型被 ROM 拒：退成普通前台服务，通知继续挂着
            try { startForeground(NID, n); } catch (Throwable ignored) {}
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        try { stopForeground(true); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
