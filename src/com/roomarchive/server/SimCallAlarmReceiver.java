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

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences("ik_simcall", Context.MODE_PRIVATE);
            if (!sp.getBoolean("alarm_pending", false)) return;
            String name = sp.getString("alarm_name", "张三");
            String number = sp.getString("alarm_number", "13800138000");
            sp.edit().putBoolean("alarm_pending", false).apply();

            // 已经有通话界面在跑就不重复弹
            if (SimCallActivity.current() != null) {
                try {
                    SimCallActivity.current().showIncomingUi(name, number);
                    return;
                } catch (Throwable ignored) {}
            }

            Intent full = new Intent(ctx, SimCallActivity.class)
                    .putExtra("incoming", true)
                    .putExtra("name", name)
                    .putExtra("number", number)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);

            boolean canPop = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
            if (canPop) {
                try {
                    ctx.startActivity(full);
                } catch (Throwable t) {
                    SimCallActivity.notifyFullScreen(ctx, name, number);
                }
            } else {
                // 没有悬浮窗权限：交给系统用全屏通知展示
                SimCallActivity.notifyFullScreen(ctx, name, number);
            }
        } catch (Throwable ignored) {}
    }
}
