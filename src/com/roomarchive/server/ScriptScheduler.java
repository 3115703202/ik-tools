package com.roomarchive.server;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;

/** 手机控手机 · 通用定时：把任意脚本按每天 / 每 N 小时自动跑一次。 */
public final class ScriptScheduler {

    public static final String PREF = "ik_script_task";
    public static final String ACTION = "com.roomarchive.server.SCRIPT_ALARM";
    private static final int REQ = 0x5C71;

    private ScriptScheduler() {}

    /** 存下这次要跑的任务；脚本内容一起存，服务端不依赖页面还开着 */
    public static void save(Context c, String name, String host, int port, JSONArray steps,
                            int loops, int hour, int minute, int intervalH) {
        if (c == null) return;
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit()
                .putString("name", name == null ? "" : name)
                .putString("host", host == null ? "" : host)
                .putInt("port", port)
                .putString("steps", steps == null ? "[]" : steps.toString())
                .putInt("loops", loops)
                .putInt("hour", hour)
                .putInt("minute", minute)
                .putInt("intervalH", intervalH)
                .apply();
    }

    public static String name(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("name", "");
    }

    public static boolean hasTask(Context c) {
        String s = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("steps", "[]");
        return s != null && s.length() > 4;
    }

    /** @return true = 精确闹钟排上了；false = 系统没给精确闹钟，改用宽松模式 */
    public static boolean scheduleDaily(Context c, int hour, int minute) {
        if (c == null) return false;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        long at = nextAt(hour, minute, 0);
        PendingIntent pi = pi(c);
        boolean exact = true;
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) exact = false;
        } catch (Throwable ignored) {}
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (Throwable t) {
            try { am.set(AlarmManager.RTC_WAKEUP, at, pi); } catch (Throwable ignored) {}
            exact = false;
        }
        return exact;
    }

    /** 每 N 小时跑一次（第一次在 N 小时后） */
    public static boolean scheduleInterval(Context c, int hours) {
        if (c == null || hours <= 0) return scheduleDaily(c, 8, 0);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        long at = System.currentTimeMillis() + hours * 3600_000L;
        PendingIntent pi = pi(c);
        boolean exact = true;
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) exact = false;
        } catch (Throwable ignored) {}
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (Throwable t) {
            try { am.set(AlarmManager.RTC_WAKEUP, at, pi); } catch (Throwable ignored) {}
            exact = false;
        }
        return exact;
    }

    /** 服务跑完后再按配置排下一次 */
    public static void reschedule(Context c) {
        if (c == null) return;
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        int interval = sp.getInt("intervalH", 0);
        if (interval > 0) scheduleInterval(c, interval);
        else scheduleDaily(c, sp.getInt("hour", 8), sp.getInt("minute", 0));
    }

    public static void cancel(Context c) {
        if (c == null) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pi(c));
        } catch (Throwable ignored) {}
    }

    private static PendingIntent pi(Context c) {
        Intent i = new Intent(c, ScriptAlarmReceiver.class).setAction(ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, REQ, i, flags);
    }

    private static long nextAt(int hour, int minute, int intervalH) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, hour)));
        cal.set(java.util.Calendar.MINUTE, Math.max(0, Math.min(59, minute)));
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long at = cal.getTimeInMillis();
        if (intervalH > 0) at += intervalH * 3600_000L;
        if (at <= System.currentTimeMillis()) at += 24 * 3600_000L;
        return at;
    }
}
