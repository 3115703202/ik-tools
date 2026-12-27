package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.List;

/**
 * 5.5.153 每周静默巡检。
 *
 * 只在后台按现有风险评分扫一遍，**只在出现高风险应用时才发一条通知**，
 * 不弹窗、不自动卸载、不上传。默认开启，可在安全中心的命令网关卡里关掉。
 *
 * 不引 WorkManager：IK 没有这条依赖，为一个 7 天的定时任务把整套调度器拉进来不划算。
 * 改成「启动时看一眼上次扫描时间」——用户至少每周会开一次工具箱，够用。
 */
public final class SecuritySweep {

    private static final String PREF = "ik_sweep";
    private static final String CHANNEL = "ik_security";
    private static final int NOTIFY_ID = 0xDD02;
    private static final long WEEK = 7L * 86400000L;

    private SecuritySweep() {}

    public static boolean enabled(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("enabled", true);
    }

    public static void setEnabled(Context c, boolean on) {
        if (c == null) return;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("enabled", on).apply();
    }

    public static long lastAt(Context c) {
        if (c == null) return 0L;
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong("last_at", 0L);
    }

    public static String lastText(Context c) {
        long at = lastAt(c);
        if (at <= 0) return "还没跑过";
        long days = (System.currentTimeMillis() - at) / 86400000L;
        String when = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date(at));
        return when + (days <= 0 ? "（今天）" : "（" + days + I18n.t(" 天前）"));
    }

    /** App 启动时调：距上次超过 7 天才跑，跑在后台线程。 */
    public static void maybeRun(Context c) {
        if (c == null || !enabled(c)) return;
        if (System.currentTimeMillis() - lastAt(c) < WEEK) return;
        runNow(c, true);
    }

    /** 手动触发（安全中心按钮），也走这里。 */
    public static void runNow(final Context c, final boolean notify) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                SharedPreferences sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                // 先占位，避免用户连续启动几次 App 同时跑扫描
                sp.edit().putLong("last_at", System.currentTimeMillis()).apply();
                List<AppRiskScanner.Item> risky = AppRiskScanner.scanInstalled(app, AppRiskScanner.HIGH);
                sp.edit().putLong("last_at", System.currentTimeMillis())
                        .putInt("last_high", risky.size()).apply();
                if (notify && !risky.isEmpty()) post(app, risky.size(), risky.get(0).name);
                DiagLog.mark("安全巡检", "sweep", risky.size() + " high");
            } catch (Throwable t) {
                DiagLog.e("安全巡检", "sweep", t instanceof Exception ? (Exception) t : new Exception(t));
            }
        }, "ik-sweep").start();
    }

    private static void post(Context c, int count, String sample) {
        try {
            NotificationManager nm =
                    (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        I18n.t(c, "安全巡检"), NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription(I18n.t(c, "每周一次的应用风险巡检结果"));
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(c, SecurityShieldActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            int flags = Build.VERSION.SDK_INT >= 23
                    ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getActivity(c, 0x51, i, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle(I18n.t(c, "有 " + count + " 个高风险应用"))
                    .setContentText(I18n.isEn(c)
                            ? "e.g. " + sample + "　tap for reasons; nothing is uninstalled"
                            : I18n.t("例如：") + sample + I18n.t("　点开看评分理由，不会自动卸载"))
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTIFY_ID, b.build());
        } catch (Throwable ignored) {
            // 没给通知权限就算了，扫描结果仍然留在安全中心页面里
        }
    }
}
