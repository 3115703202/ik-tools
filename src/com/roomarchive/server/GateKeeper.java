package com.roomarchive.server;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * 5.6.74：Application 级闸门兜底。
 *
 * 前几版只把卡密闸门放在 SplashActivity 和 MainActivity.onCreate。真机上「还是不弹卡密」
 * 的最可能漏点就在这里：已经有一个活着的任务栈时，点图标回到前台走的是「恢复已有任务」，
 * 不会重新 onCreate，闸门那段代码根本不执行；单例 Activity 走 onNewIntent 也一样。
 * 结果就是有卡没卡都能直接看到主界面。
 *
 * 这里改成监听每一次 Activity 真正回到前台（onActivityResumed），只要当前页不是卡密页、
 * 又判定为需要拦截，就立刻把卡密页拉起来。覆盖的入口因此变成「所有路径」：
 * 图标冷启、最近任务恢复、通知/快捷方式跳转、内部跳转、onNewIntent 复用实例。
 *
 * 三个自我保护：
 *   1) 卡密页自己 resume 时跳过（否则自己拉自己死循环）；
 *   2) 1.5 秒内只拉一次（防止多页连续 resume 时叠出多个卡密页）；
 *   3) 只 finish 主界面这种「壳」，工具页不 finish——用户手上的进度不能被闸门吃掉，
 *      卡密页直接盖在上面。
 */
public final class GateKeeper {

    private static final long DEBOUNCE_MS = 1500L;
    private static long lastLaunchAt = 0L;
    private static String lastFrom = "";

    private GateKeeper() {}

    public static void install(Application app) {
        try {
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) { }
                @Override public void onActivityStarted(Activity a) { }
                @Override public void onActivityResumed(Activity a) { enforce(a); }
                @Override public void onActivityPaused(Activity a) { }
                @Override public void onActivityStopped(Activity a) { }
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
                @Override public void onActivityDestroyed(Activity a) { }
            });
        } catch (Throwable t) {
            try { DiagLog.e("卡密", "gate-keeper install failed", t); } catch (Throwable ignored) {}
        }
    }

    private static void enforce(Activity a) {
        try {
            if (a == null) return;
            String cls = a.getClass().getName();
            if (a instanceof LicenseActivity) return;
            if (cls.endsWith(".SplashActivity")) return;      // 启动页自己会判、会 arm
            if (cls.contains("GateHost")) return;

            Context c = a.getApplicationContext();
            long now = System.currentTimeMillis();
            if (now - lastLaunchAt < DEBOUNCE_MS) return;

            String code = LicenseActivity.gateRequired(c);
            if (!code.startsWith("GATE")) return;

            lastLaunchAt = now;
            lastFrom = cls;
            try { DiagLog.mark("卡密", "gate-keeper", code + " @" + shortName(cls)); } catch (Throwable ignored) {}

            Intent i = new Intent(a, LicenseActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // gate：强制弹登录框（本机可能存着过期卡，不能按「有卡」静默放过）
            // cover：这次是盖在用户原有页面上，激活后应该回到那一页，而不是重开主界面
            i.putExtra("gate", true);
            i.putExtra("cover", true);
            a.startActivity(i);

            // 主界面这种壳可以直接结束；工具页保留，让卡密页盖在上面
            if (cls.endsWith(".MainActivity") || cls.endsWith(".MainActivityKt")) {
                try { a.finish(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            try { DiagLog.e("卡密", "gate-keeper enforce failed", t); } catch (Throwable ignored) {}
        }
    }

    private static String shortName(String cls) {
        if (cls == null) return "";
        int i = cls.lastIndexOf('.');
        return i < 0 ? cls : cls.substring(i + 1);
    }

    /** 给诊断页：最近一次兜底拉起发生在哪个页面。 */
    public static String lastLaunch() {
        return lastFrom + (lastLaunchAt == 0 ? "" : (" @" + new java.text.SimpleDateFormat(
                "HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date(lastLaunchAt))));
    }
}
