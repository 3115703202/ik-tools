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

            // v5.5.199：默认不再指望系统画界面（MIUI/HyperOS 不给第三方通话账号画，
            // 且不回报失败，旧的「等 5 秒再发通知」在小米上必然空屏）。
            // 现在只有用户主动选了「先交给系统」才走系统通道，并且 1.8 秒没画面就铺 IK 悬浮层。
            boolean handToSystem = !"overlay".equals(sp.getString("ui_mode", "system"));
            final String fn2 = name, fnum2 = number;
            if (handToSystem) {
                boolean accepted = false;
                try {
                    accepted = SimCallConnectionService.ensureRegistered(ctx)
                            && SimCallConnectionService.startIncoming(ctx, name, number);
                } catch (Throwable ignored) {}
                if (accepted) {
                    sp.edit().putString("pop_result", "延时来电 · 已交给系统来电界面响铃")
                            .putLong("pop_at", System.currentTimeMillis()).apply();
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        boolean drawing = false;
                        try {
                            android.media.AudioManager am =
                                    (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                            int mode = am == null ? -1 : am.getMode();
                            drawing = SimCallConnectionService.wasUiShown()
                                    || (SimCallConnectionService.connectionCreated
                                        && (mode == android.media.AudioManager.MODE_RINGTONE
                                            || mode == android.media.AudioManager.MODE_IN_CALL));
                        } catch (Throwable ignored) {}
                        if (drawing) return;
                        String oe = SimCallOverlay.isShowing() ? "" : SimCallOverlay.show(ctx, fn2, fnum2);
                        if (oe.isEmpty()) {
                            sp.edit().putString("pop_result", "延时来电 · 这台 ROM 没画系统来电页，已铺 IK 全屏悬浮层").apply();
                        } else {
                            String ne2 = SimCallNotifier.show(ctx, fn2, fnum2);
                            sp.edit().putString("pop_result", ne2.isEmpty()
                                    ? "延时来电 · 已发系统样式通知（悬浮层：" + oe + "）"
                                    : "延时来电 · 弹不出来：" + oe + " · " + ne2).apply();
                        }
                    }, 1800);
                    return;
                }
            }

            // v5.5.128：先把全屏悬浮层铺出来（不受后台启动限制，成功率最高），
            // 铺不上再用后台拉起 Activity / 全屏通知兜底。
            String ovErr = SimCallOverlay.isShowing() ? "" : SimCallOverlay.show(ctx, name, number);
            if (ovErr.isEmpty()) {
                sp.edit().putString("pop_result", "延时来电 · 全屏悬浮层已铺上")
                        .putLong("pop_at", System.currentTimeMillis()).apply();
                return;
            }

            boolean canPop = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
            String report;
            if (canPop) {
                // 有悬浮窗权限：系统对这类应用豁免后台启动限制，直接拉起全屏界面最稳
                if (SimCallActivity.startFromBackground(ctx, full)) {
                    report = "";
                } else {
                    report = "后台拉起界面被拦（已用全屏通知兜底）";
                }
                // 界面拉起来的同时也发一条全屏通知兜底：万一被拦，系统还能替我们弹
                String ne = SimCallActivity.notifyFullScreen(ctx, name, number);
                if (!report.isEmpty()) report = report + (ne.isEmpty() ? "" : " · " + ne);
            } else {
                // 没有悬浮窗权限：交给系统用全屏通知展示
                String ne = SimCallActivity.notifyFullScreen(ctx, name, number);
                report = ne.isEmpty() ? "" : ne;
            }
            sp.edit().putString("pop_result",
                    report.isEmpty() ? "延时来电 · 已通过系统通知/悬浮窗弹出" : (ovErr + " · " + report))
                    .putLong("pop_at", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }
}
