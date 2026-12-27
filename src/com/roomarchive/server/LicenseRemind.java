package com.roomarchive.server;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Calendar;
import java.util.List;
import java.util.Set;

/**
 * 5.6.54：卡密到期主动提醒。
 *
 * 每天 09:00 跑一次检查，只在「剩 7 / 3 / 1 / 0 天」这几个节点提醒，同一张卡同一天只提醒一次。
 * 用普通闹钟（不是精确闹钟），避免要用户去开「精确闹钟」权限；晚到几小时也能接受。
 * 重启后由 LicenseRemindReceiver 的 BOOT_COMPLETED 重新排上。
 */
public final class LicenseRemind {

    public static final String CH = "ik_license_remind";
    public static final String ACTION = "com.roomarchive.server.LICENSE_REMIND";
    private static final int REQ = 0x1A5C;
    private static final int NID = 7311;
    private static final String SP = "ik_license";
    private static final String K_ON = "remindOn";
    private static final String K_LAST = "remindLast";

    private LicenseRemind() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** 默认开。 */
    public static boolean enabled(Context c) {
        return sp(c).getBoolean(K_ON, true);
    }

    public static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(K_ON, on).apply();
        if (on) schedule(c);
        else cancel(c);
    }

    private static PendingIntent alarmPi(Context c) {
        Intent i = new Intent(c, LicenseRemindReceiver.class);
        i.setAction(ACTION);
        int flag = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                : PendingIntent.FLAG_UPDATE_CURRENT;
        return PendingIntent.getBroadcast(c, REQ, i, flag);
    }

    /** 排到下一个 09:00；每次触发后自己再排下一天。 */
    public static void schedule(Context c) {
        if (!enabled(c)) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 9);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_MONTH, 1);
        try {
            am.set(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), alarmPi(c));
        } catch (Throwable ignored) {}
    }

    public static void cancel(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            am.cancel(alarmPi(c));
        } catch (Throwable ignored) {}
    }

    /** 一句话概括当前授权状态，给卡密页顶部汇总用。 */
    public static String summary(Context c) {
        List<License.Info> cards = LicenseStore.all(c);
        if (cards.isEmpty()) return I18n.t("还没有卡密：功能不受限，卡密只是授权凭证");
        Set<String> bad = LicenseStore.revoked(c);
        int now = License.dayOf(System.currentTimeMillis());
        int usable = 0, soon = 0, dead = 0, minLeft = Integer.MAX_VALUE;
        for (License.Info i : cards) {
            boolean expired = !i.permanent && now > i.expire;
            if (bad.contains(i.code) || expired) { dead++; continue; }
            usable++;
            if (i.permanent) continue;
            int left = i.expire - now;
            if (left <= 7) soon++;
            if (left < minLeft) minLeft = left;
        }
        if (usable == 0) return count(dead, I18n.t("张卡已过期或作废"));
        if (minLeft == Integer.MAX_VALUE) return String.format(I18n.t("%d 张可用，其中含永久授权"), usable);
        if (soon > 0) {
            return String.format(I18n.t("%d 张可用，%d 张 7 天内到期（最快剩 %d 天）"),
                    usable, soon, Math.max(0, minLeft));
        }
        return String.format(I18n.t("%d 张可用，最快剩 %d 天到期"), usable, Math.max(0, minLeft));
    }

    private static String count(int n, String tail) {
        return n + " " + tail;
    }

    /**
     * 5.6.80：下次检查时间。原来只显示「卡还剩几天」，用户不知道提醒到底还在不在跑。
     * 这里按 schedule() 的同一套算法算出下一次 09:00，界面直接写出来。
     */
    public static String nextAtText(Context c) {
        if (!enabled(c)) return I18n.t("到期提醒已关闭");
        try {
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 9);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_MONTH, 1);
            String when = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                    .format(cal.getTime());
            return I18n.t("下次检查 ") + when;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 检查一次并提醒；返回本次提醒的卡数（0 表示没到节点或已提醒过）。 */
    public static int check(Context c) {
        if (!enabled(c)) return 0;
        Set<String> bad = LicenseStore.revoked(c);
        int now = License.dayOf(System.currentTimeMillis());
        License.Info best = null;
        int bestLeft = Integer.MAX_VALUE;
        for (License.Info i : LicenseStore.all(c)) {
            if (bad.contains(i.code)) continue;
            if (i.permanent) continue;
            if (!i.activeNow()) continue;
            int left = i.expire - now;
            if (left < bestLeft) { bestLeft = left; best = i; }
        }
        if (best == null) return 0;
        if (bestLeft != 7 && bestLeft != 3 && bestLeft != 1 && bestLeft != 0) return 0;
        String key = (best.code.hashCode() & 0x7FFFFFFF) + "|" + bestLeft + "|" + now;
        if (key.equals(sp(c).getString(K_LAST, ""))) return 0;
        sp(c).edit().putString(K_LAST, key).apply();
        push(c, best, bestLeft);
        return 1;
    }

    private static void push(Context c, License.Info info, int left) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, I18n.t("卡密到期提醒"),
                        NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription(I18n.t("卡密快到期时提醒一次，不会天天打扰"));
                nm.createNotificationChannel(ch);
            }
            String what = info.kind == License.KIND_PLUGIN
                    ? I18n.t("插件") + " " + (info.plugin.isEmpty() ? "?" : info.plugin)
                    : I18n.t("IK 本体");
            String title = left <= 0 ? I18n.t("卡密今天到期") : I18n.t("卡密快到期了");
            String text = left <= 0
                    ? String.format(I18n.t("%s 今天到期（%s），到期后需续期"), what, License.dayStr(info.expire))
                    : String.format(I18n.t("%s 还剩 %d 天（%s 到期）"), what, left, License.dayStr(info.expire));
            Intent open = new Intent(c, LicenseActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, NID, open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            Notification n = (Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CH) : new Notification.Builder(c))
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(NID, n);
        } catch (Throwable ignored) {}
    }
}
