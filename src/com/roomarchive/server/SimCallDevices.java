package com.roomarchive.server;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * v5.5.199：模拟通话的「这台机器到底能不能弹出来」体检器。
 *
 * 以前只有一行 heatLine，而且只判断悬浮窗。小米/红米这一档真正卡人的是三件：
 * ①「显示在其他应用上层」没开 → 悬浮层铺不上；
 * ②「后台弹出界面」被 MIUI 默认关掉 → 应用在后台 startActivity 被静默丢弃，什么都不显示；
 * ③ 通知渠道被降级 / 没有全屏通知权限 → 锁屏那边也不弹。
 * 华为、荣耀默认放行第 ②，所以同一版在这两台机器正常、在小米就是没反应。
 *
 * 这里只做能真查到状态的项目（悬浮窗 / 通知 / 全屏通知 / 精确闹钟 / 电池优化），
 * 查不到的一律写「去开」而不是编一个假的「已开启」。
 */
public final class SimCallDevices {

    private SimCallDevices() {}

    /** 厂商短名：小米 / 红米 / 华为 / 荣耀 / OPPO / vivo / 三星 / 其他 */
    public static String brand() {
        String man = safe(Build.MANUFACTURER).toLowerCase();
        String br = safe(Build.BRAND).toLowerCase();
        if (man.contains("xiaomi") || br.contains("xiaomi") || br.contains("redmi")
                || man.contains("redmi") || !miuiVer().isEmpty()) return I18n.t("小米 / 红米");
        if (man.contains("honor") || br.contains("honor")) return I18n.t("荣耀");
        if (man.contains("huawei") || br.contains("huawei")) return I18n.t("华为");
        if (man.contains("oppo") || br.contains("oppo") || br.contains("realme")) return "OPPO / realme";
        if (man.contains("vivo") || br.contains("vivo") || br.contains("iqoo")) return "vivo / iQOO";
        if (man.contains("samsung")) return I18n.t("三星");
        if (man.contains("oneplus")) return I18n.t("一加");
        if (man.contains("meizu")) return I18n.t("魅族");
        String m = safe(Build.MANUFACTURER);
        return m.isEmpty() ? I18n.t("本机") : m;
    }

    private static String safe(String s) { return s == null ? "" : s; }

    /** MIUI/HyperOS 版本号，非小米为空 */
    public static String miuiVer() {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method m = c.getMethod("get", String.class);
            Object v = m.invoke(null, "ro.miui.ui.version.name");
            return v == null ? "" : v.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean isMiui() { return !miuiVer().isEmpty() || brand().startsWith(I18n.t("小米")); }

    /** 这一档厂商是不是有独立的「后台弹出界面」开关 */
    public static boolean hasBgStartGate() {
        String b = brand();
        return b.startsWith(I18n.t("小米")) || b.startsWith("OPPO") || b.startsWith("vivo")
                || b.startsWith(I18n.t("一加")) || b.startsWith(I18n.t("魅族"));
    }

    // ===================== 状态查询 =====================

    public static boolean overlayOk(Context c) {
        return SimCallOverlay.supported(c);
    }

    public static boolean notiOk(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return false;
            if (Build.VERSION.SDK_INT >= 33
                    && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Android 14 起 fullScreenIntent 要单独授权；14 以下返回 null 表示「系统没这个开关」 */
    public static Boolean fullScreenOk(Context c) {
        if (Build.VERSION.SDK_INT < 34) return null;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            return nm.canUseFullScreenIntent();
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean exactAlarmOk(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 31) return true;
            android.app.AlarmManager am =
                    (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean batteryOk(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    // ===================== 跳转 =====================

    private static boolean go(Activity a, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Intent appDetail(Activity a) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + a.getPackageName()));
    }

    /** 悬浮窗（显示在其他应用上层） */
    public static void openOverlay(Activity a) {
        if (!go(a, new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + a.getPackageName())))) {
            openAppPerm(a);
        }
    }

    /**
     * 「后台弹出界面 / 锁屏显示 / 自启动」这些厂商权限，走各自的权限编辑页。
     * MIUI：miui.intent.action.APP_PERM_EDITOR + extra_pkgname，参数跟权限页一模一样。
     */
    public static void openAppPerm(Activity a) {
        if (isMiui()) {
            Intent i = new Intent("miui.intent.action.APP_PERM_EDITOR");
            i.setClassName("com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity");
            i.putExtra("extra_pkgname", a.getPackageName());
            if (go(a, i)) return;
            Intent i2 = new Intent("miui.intent.action.APP_PERM_EDITOR");
            i2.setClassName("com.miui.securitycenter",
                    "com.miui.permcenter.permissions.AppPermissionsEditorActivity");
            i2.putExtra("extra_pkgname", a.getPackageName());
            if (go(a, i2)) return;
        }
        String b = brand();
        if (b.startsWith(I18n.t("华为")) || b.startsWith(I18n.t("荣耀"))) {
            Intent i = new Intent();
            i.setClassName("com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity");
            if (go(a, i)) return;
            i.setClassName("com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity");
            if (go(a, i)) return;
        }
        if (b.startsWith("OPPO")) {
            Intent i = new Intent();
            i.setClassName("com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity");
            if (go(a, i)) return;
        }
        if (b.startsWith("vivo")) {
            Intent i = new Intent();
            i.setClassName("com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity");
            if (go(a, i)) return;
        }
        go(a, appDetail(a));
    }

    /** 自启动（被厂商后台清理杀掉，定时来电就不会响） */
    public static void openAutoStart(Activity a) { openAppPerm(a); }

    /** 通知设置（含 Android 14 的全屏通知开关） */
    public static void openNoti(Activity a) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                if (go(a, new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:" + a.getPackageName())))) return;
            } catch (Throwable ignored) {}
        }
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName());
        if (!go(a, i)) go(a, appDetail(a));
    }

    public static void openExactAlarm(Activity a) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (go(a, new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + a.getPackageName())))) return;
            } catch (Throwable ignored) {}
        }
        go(a, appDetail(a));
    }

    public static void openBattery(Activity a) {
        try {
            if (go(a, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + a.getPackageName())))) return;
        } catch (Throwable ignored) {}
        try {
            if (go(a, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return;
        } catch (Throwable ignored) {}
        go(a, appDetail(a));
    }

    /** 体检一整行的文案：状态 + 该做什么 */
    public static String line(Context c, String what) {
        switch (what) {
            case "overlay":
                return overlayOk(c) ? I18n.t("已允许") : I18n.t("没开 · 后台/锁屏弹不出全屏");
            case "noti": {
                if (!notiOk(c)) return I18n.t("没开 · 横幅和锁屏都收不到");
                Boolean fs = fullScreenOk(c);
                if (fs == null) return I18n.t("已允许");
                return fs ? I18n.t("已允许（含全屏通知）") : I18n.t("通知开了，但「全屏通知」没开");
            }
            case "bg":
                return I18n.t("系统默认关 · 小米/OPPO/vivo 必须手动开");
            case "alarm":
                return exactAlarmOk(c) ? I18n.t("已允许") : I18n.t("没开 · 定时的来电可能不响");
            case "battery":
                return batteryOk(c) ? I18n.t("已忽略电池优化") : I18n.t("没加白名单 · 息屏久了会被清后台");
            default:
                return "";
        }
    }

    /** 诊断文本，自检里可整段复制 */
    public static String dump(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("品牌：")).append(brand());
        if (isMiui()) sb.append(" · MIUI ").append(miuiVer());
        sb.append(" · Android ").append(Build.VERSION.RELEASE)
                .append("（API ").append(Build.VERSION.SDK_INT).append("）\n");
        sb.append(I18n.t("悬浮窗：")).append(line(c, "overlay")).append('\n');
        sb.append(I18n.t("通知：")).append(line(c, "noti")).append('\n');
        if (hasBgStartGate()) sb.append(I18n.t("后台弹出界面：")).append(line(c, "bg")).append('\n');
        sb.append(I18n.t("精确闹钟：")).append(line(c, "alarm")).append('\n');
        sb.append(I18n.t("电池：")).append(line(c, "battery")).append('\n');
        return sb.toString();
    }

    public static boolean isEmpty(String s) { return TextUtils.isEmpty(s); }
}
