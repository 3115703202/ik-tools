package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * v5.5.130：系统通话样式通知。
 *
 * 用户不要 IK 自己画的那个大圆头像来电页，要「系统来电那个页面」。
 * 事实：自管账号的通话界面按 Android 定义归应用自己画，系统电话（InCallUI）不会替它画；
 * 想让系统亲自出界面，只有「IK 当默认拨号应用 + 自己实现 InCallService」一条路，
 * 那条会把真 SIM 来电也接管过来，风险由用户承担。
 *
 * 折中但真实有效的做法：用 Android 12 起的 CallStyle 通知——
 * 这条通知由系统渲染成「通话样式」：锁屏上是全屏通话界面，亮屏时是带接听/挂断的系统横幅，
 * 按钮和排版都是系统的，不是 IK 画的。点接听才进 IK 的通话页（对白/录音/统计照旧）。
 */
public final class SimCallNotifier {

    public static final int NOTI_ID = 2021;
    static final String CH = "ik_simcall_calls";
    static final String PREF = "ik_simcall";

    private static Ringtone ringtone;
    private static Vibrator vib;
    private static Handler handler;
    private static Runnable timeout;
    private static String curName = "";
    private static String curNumber = "";

    private SimCallNotifier() {}

    /** 系统能不能替我们渲染通话样式通知。 */
    public static boolean supported(Context c) {
        return why(c).isEmpty();
    }

    public static String why(Context c) {
        if (Build.VERSION.SDK_INT < 31) return I18n.t("系统低于 Android 12，不支持通话样式通知");
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return I18n.t("系统没有通知服务");
            if (!nm.areNotificationsEnabled()) return I18n.t("IK 的通知被关了，去设置里打开");
            if (Build.VERSION.SDK_INT >= 33
                    && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return I18n.t("没有通知权限，去设置里给 IK 开通知");
            }
        } catch (Throwable t) {
            return I18n.t("读通知状态失败：") + t.getClass().getSimpleName();
        }
        return "";
    }

    /** 不是默认拨号应用时，系统 InCallUI 不会画自管通话，这条通知就是最接近系统界面的东西。 */
    public static String describeMode(Context c) {
        if (!supported(c)) return why(c);
        return I18n.t("系统通话样式通知 · 锁屏为系统来电界面");
    }

    /** 发一条系统通话样式来电通知；返回空串表示已发出，否则是原因。 */
    @android.annotation.SuppressLint("NewApi")
    public static String show(Context ctx, String name, String number) {
        String bad = why(ctx);
        if (!bad.isEmpty()) return bad;
        curName = name == null || name.isEmpty() ? I18n.t("未知号码") : name;
        curNumber = number == null ? "" : number;

        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return I18n.t("系统没有通知服务");
            NotificationChannel ch = nm.getNotificationChannel(CH);
            if (ch == null) {
                ch = new NotificationChannel(CH, I18n.t("模拟来电（系统样式）"),
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription(I18n.t("以系统通话样式在锁屏/横幅上展示模拟来电"));
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                ch.enableVibration(false);
                ch.setSound(null, null);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }

            Intent answer = new Intent(ctx, SimCallActivity.class)
                    .putExtra("incoming", true)
                    .putExtra("answered", true)
                    .putExtra("name", curName)
                    .putExtra("number", curNumber)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int pf = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent answerPi = PendingIntent.getActivity(ctx, 2101, answer, pf);

            // v5.5.195：锁屏/息屏时给系统一个 fullScreenIntent，系统才会把来电页整屏铺出来；
            // 点通知本体应该是"进来电页响铃"，不是直接接听，所以单独一个 PendingIntent。
            Intent incoming = new Intent(ctx, SimCallActivity.class)
                    .putExtra("incoming", true)
                    .putExtra("name", curName)
                    .putExtra("number", curNumber)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent incomingPi = PendingIntent.getActivity(ctx, 2100, incoming, pf);

            Intent decline = new Intent(ctx, SimCallAlarmReceiver.class)
                    .setAction(SimCallAlarmReceiver.ACTION_DECLINE);
            PendingIntent declinePi = PendingIntent.getBroadcast(ctx, 2102, decline, pf);

            android.app.Person person = new android.app.Person.Builder()
                    .setName(curName)
                    .setImportant(true)
                    .setUri("tel:" + curNumber)
                    .build();

            Notification.Builder b = new Notification.Builder(ctx, CH)
                    .setSmallIcon(R.drawable.ic_simcall)
                    .setStyle(Notification.CallStyle.forIncomingCall(person, declinePi, answerPi))
                    .setCategory(Notification.CATEGORY_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(incomingPi)
                    .setFullScreenIntent(incomingPi, true);
            try { b.setTimeoutAfter(60000L); } catch (Throwable ignored) {}
            try { b.setColor(0xFF2563EB); } catch (Throwable ignored) {}

            nm.notify(NOTI_ID, b.build());

            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().putString("noti_name", curName)
                    .putString("noti_number", curNumber)
                    .putLong("noti_at", System.currentTimeMillis()).apply();

            startRing(ctx);
            startVibrate(ctx);
            startTimeout(ctx);
            return "";
        } catch (Throwable t) {
            String m = t.getMessage();
            return I18n.t("通话样式通知没发出去 · ") + t.getClass().getSimpleName()
                    + (m == null || m.isEmpty() ? "" : "：" + m);
        }
    }

    /** 撤通知 + 停铃 + 停震动。 */
    public static void dismiss(Context ctx) {
        if (ctx == null) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_ID);
        } catch (Throwable ignored) {}
        stopRing();
        stopVibrate();
        stopTimeout();
    }

    // ===================== 铃声 / 震动 / 60 秒未接 =====================

    private static void startRing(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (sp.getInt("ring_style", 0) == 1) return; // 仅震动
            Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            ringtone = RingtoneManager.getRingtone(ctx, u);
            if (ringtone != null) {
                if (Build.VERSION.SDK_INT >= 28) ringtone.setLooping(true);
                try {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) ringtone.setStreamType(AudioManager.STREAM_RING);
                } catch (Throwable ignored) {}
                ringtone.play();
            }
        } catch (Throwable ignored) {}
    }

    private static void stopRing() {
        try { if (ringtone != null && ringtone.isPlaying()) ringtone.stop(); } catch (Throwable ignored) {}
        ringtone = null;
    }

    private static void startVibrate(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (sp.getInt("vib_mode", 0) == 2) return; // 不震动
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
            if (mode == AudioManager.RINGER_MODE_SILENT) return;
            vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) return;
            long[] p = {0, 800, 700};
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(p, 0));
            else vib.vibrate(p, 0);
        } catch (Throwable ignored) {}
    }

    private static void stopVibrate() {
        try { if (vib != null) vib.cancel(); } catch (Throwable ignored) {}
        vib = null;
    }

    private static void startTimeout(final Context ctx) {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        if (timeout != null) handler.removeCallbacks(timeout);
        timeout = () -> {
            saveMissed(ctx, curName, curNumber);
            dismiss(ctx);
            notifyMissed(ctx);
        };
        handler.postDelayed(timeout, 60000);
    }

    private static void stopTimeout() {
        try { if (handler != null && timeout != null) handler.removeCallbacks(timeout); } catch (Throwable ignored) {}
        if (handler != null) handler.removeCallbacksAndMessages(null);
        timeout = null;
    }

    /** 记一条未接（和悬浮层写同一个 records，列表里能一起看到）。 */
    public static void saveMissed(Context ctx, String name, String number) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String line = (name == null || name.isEmpty() ? number : name) + "|"
                    + (number == null ? "" : number) + I18n.t("|未接|")
                    + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date()) + "|";
            String all = sp.getString("records", "");
            StringBuilder sb = new StringBuilder(line);
            int n = 0;
            for (String s : all.split("\n")) {
                if (s.trim().isEmpty()) continue;
                if (++n > 8) break;
                sb.append('\n').append(s);
            }
            sp.edit().putString("records", sb.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private static void notifyMissed(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String ch = "ik_simcall_missed";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel c = new NotificationChannel(ch, I18n.t("模拟来电提醒"),
                        NotificationManager.IMPORTANCE_DEFAULT);
                c.setDescription(I18n.t("模拟未接来电的提醒"));
                nm.createNotificationChannel(c);
            }
            Intent i = new Intent(ctx, SimCallActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(ctx, 3011, i, fl);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, ch) : new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.sym_call_missed)
                    .setContentTitle(I18n.t("模拟未接来电"))
                    .setContentText((curName.isEmpty() ? I18n.t("未知号码") : curName) + I18n.t(" · 响铃 60 秒无人接"))
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(2011, b.build());
        } catch (Throwable ignored) {}
    }
}
