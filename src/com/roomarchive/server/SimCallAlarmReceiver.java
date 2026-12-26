package com.roomarchive.server;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

/**
 * v5.5.116：延时来电的闹钟接收器。
 *
 * 以前延时全靠 Activity 里的 Handler 计时，红米/小米这类激进清后台的机型，
 * 息屏或切走了十几分钟后进程被回收，到点就什么都不发生。
 * 现在改用 AlarmManager（setExactAndAllowWhileIdle，免省电模式吞掉），
 * 到点由系统叫醒这里：有悬浮窗权限就直接拉起全屏来电界面（系统对这种权限是豁免后台启动限制的），
 * 没权限就发一条带 fullScreenIntent 的高优先级来电通知，由系统全屏展示。
 */
public class SimCallAlarmReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.roomarchive.server.SIMCALL_FIRE";
    /** 通知上的「挂断」按钮 */
    public static final String ACTION_HANGUP = "com.roomarchive.server.SIMCALL_HANGUP";
    /** v5.5.130：系统通话样式通知上的「拒绝」（挂断并记未接） */
    public static final String ACTION_DECLINE = "com.roomarchive.server.SIMCALL_DECLINE";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null || intent == null) return;
        SharedPreferences sp = ctx.getSharedPreferences("ik_simcall", Context.MODE_PRIVATE);
        if (ACTION_DECLINE.equals(intent.getAction())) {
            // 系统通话样式通知上的挂断：撤通知、停铃、记一条未接、关掉可能开着的页面
            SimCallNotifier.saveMissed(ctx, sp.getString("noti_name", ""), sp.getString("noti_number", ""));
            SimCallNotifier.dismiss(ctx);
            try {
                SimCallActivity a = SimCallActivity.current();
                if (a != null) a.finish();
            } catch (Throwable ignored) {}
            sp.edit().putBoolean("alarm_pending", false).apply();
            return;
        }
        if (ACTION_HANGUP.equals(intent.getAction())) {
            // 通知栏上的「挂断」：撤通知 + 关掉来电界面
            try {
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(intent.getIntExtra("noti", 2001));
            } catch (Throwable ignored) {}
            try {
                SimCallActivity a = SimCallActivity.current();
                if (a != null) a.finish();
            } catch (Throwable ignored) {}
            sp.edit().putBoolean("alarm_pending", false).apply();
            return;
        }
        try {
            if (!sp.getBoolean("alarm_pending", false)) return;
            String name = sp.getString("alarm_name", I18n.t("张三"));
            String number = sp.getString("alarm_number", "13800138000");
            sp.edit().putBoolean("alarm_pending", false).apply();

            // v5.5.207：延时来电也只剩一条路——交给系统；系统不收就用系统通话样式通知。
            // 不再拉 Activity、不再铺悬浮层：IK 一屏都不画。
            SimCallTalk.record(I18n.t("来电"));
            boolean accepted = false;
            String why = "";
            try {
                accepted = SimCallConnectionService.ensureRegistered(ctx)
                        && SimCallConnectionService.startIncoming(ctx, name, number);
                if (!accepted) why = SimCallConnectionService.lastError;
            } catch (Throwable t) {
                why = t.getClass().getSimpleName();
            }
            if (accepted) {
                sp.edit().putString("pop_result", I18n.t("延时来电 · 已交给系统来电界面响铃（IK 不画界面）"))
                        .putLong("pop_at", System.currentTimeMillis()).apply();
                return;
            }
            String ne2 = SimCallNotifier.show(ctx, name, number);
            sp.edit().putString("pop_result", ne2.isEmpty()
                            ? I18n.t("延时来电 · 系统不收（") + (why == null ? "" : why) + I18n.t("），已发系统通话样式通知")
                            : I18n.t("延时来电 · 系统不收（") + (why == null ? "" : why) + I18n.t("），通知也发不出：") + ne2)
                    .putLong("pop_at", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }
}
