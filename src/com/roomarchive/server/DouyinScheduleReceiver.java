package com.roomarchive.server;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 抖音定时任务的闹钟接收器：到点把 DouyinTaskService 拉起来。
 * 同时负责注册/取消闹钟的静态方法，主控端面板直接调用。
 */
public class DouyinScheduleReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.roomarchive.server.DOUYIN_ALARM";

    @Override
    public void onReceive(Context c, Intent i) {
        try {
            Intent s = new Intent(c, DouyinTaskService.class);
            s.setAction(DouyinTaskService.ACTION_RUN);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Throwable ignored) {}
    }

    private static PendingIntent pi(Context c) {
        Intent i = new Intent(c, DouyinScheduleReceiver.class);
        i.setAction(ACTION_FIRE);
        int flag = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                : PendingIntent.FLAG_UPDATE_CURRENT;
        return PendingIntent.getBroadcast(c, 0x0D7B, i, flag);
    }

    /** 每天的 hh:mm 触发一次；返回 true 表示用上了精确闹钟 */
    public static boolean scheduleDaily(Context c, int hour, int minute) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, hour);
        cal.set(java.util.Calendar.MINUTE, minute);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        boolean exact = true;
        if (Build.VERSION.SDK_INT >= 31) {
            exact = am.canScheduleExactAlarms();
        }
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi(c));
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi(c));
        } catch (SecurityException se) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi(c)); }
            catch (Throwable t) { return false; }
            exact = false;
        }
        return exact;
    }

    public static void cancel(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            try { am.cancel(pi(c)); } catch (Throwable ignored) {}
        }
    }

    public static String describe(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return I18n.t("系统没有闹钟服务");
            PendingIntent p = pi(c);
            return p == null ? I18n.t("没有定时任务") : I18n.t("已设好，到点自动开刷");
        } catch (Throwable t) {
            return I18n.t("没有定时任务");
        }
    }
}
