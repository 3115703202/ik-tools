package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 全屏悬浮窗来电通道（v5.5.128）。
 *
 * 为什么要单独做这一层：
 * Android 10 之后，后台应用 startActivity 会被系统直接丢掉（红米/HyperOS 还额外有一道
 * 「后台弹出界面」的限制）。全屏通知的 fullScreenIntent 在 Android 14 起默认被拒，
 * 用户不在通知设置里单独允许就永远不弹。这就是「点了模拟来电什么也不显示」的真正原因。
 *
 * 唯一不受这条限制的通道是「显示在其他应用上层」：拿到悬浮窗权限后，应用可以直接
 * 往屏幕上铺一层全屏窗口，不需要任何 Activity 启动豁免。同类电话模拟 App 能在各家
 * ROM 上稳定弹出来，靠的就是这条路——画的是它自己的界面，不是系统来电界面。
 *
 * 这里的定位很清楚：悬浮层只负责「叫醒 + 接/挂两个动作」，点接听后再拉起正式的通话页，
 * 后面的对白、录音、统计都还在 SimCallActivity 里跑，不重复实现。
 */
public final class SimCallOverlay {

    public static final String PREF = "ik_simcall";

    private static WindowManager wm;
    private static View view;
    private static Ringtone ringtone;
    private static Vibrator vib;
    private static Handler handler;
    private static Runnable timeout;
    private static boolean showing;
    private static boolean silent;
    private static android.os.PowerManager.WakeLock screenWake;
    private static String curName = "";
    private static String curNumber = "";
    private static long ringStart;

    private SimCallOverlay() {}

    /** 悬浮窗权限是否给了（没有这一项，全屏通道就不存在） */
    public static boolean supported(Context ctx) {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isShowing() {
        return showing;
    }

    public static String show(final Context ctx, String name, String number) {
        return show(ctx, name, number, true);
    }

    /**
     * 铺一层全屏来电。
     *
     * @param ringNow false = 先静音铺上（还给系统留 1.8 秒判断它自己要不要画），
     *                由调用方之后调 {@link #startRingNow(Context)} 再响
     * @return 空串表示铺上了，否则是铺不上的原因（页面会把这句原样显示出来）
     */
    public static String show(final Context ctx, String name, String number, boolean ringNow) {
        if (!supported(ctx)) return I18n.t("没有悬浮窗权限，全屏通道用不了");
        if (showing) return "";
        try {
            final String nm = (name == null || name.trim().isEmpty())
                    ? (number == null || number.trim().isEmpty() ? I18n.t("未知号码") : number)
                    : name.trim();
            final String no = number == null ? "" : number.trim();
            curName = nm;
            curNumber = no;
            ringStart = System.currentTimeMillis();

            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return I18n.t("取不到窗口服务");

            FrameLayout root = build(ctx, nm, no);
            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                            // v5.5.195：锁屏/息屏时也得能盖上去，否则"锁屏来电"看着像没弹
                            | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lp.setTitle(I18n.t("IK 模拟来电"));
            wm.addView(root, lp);
            view = root;
            showing = true;
            // 息屏时把屏幕点亮，不然图层铺好了也看不见
            try {
                android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null && !pm.isInteractive()) {
                    screenWake = pm.newWakeLock(
                            android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                    | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "ik:simcall-overlay");
                    screenWake.setReferenceCounted(false);
                    screenWake.acquire(15000);
                }
            } catch (Throwable ignored) {}

            silent = !ringNow;
            if (ringNow) {
                startRing(ctx);
                startVibrate(ctx);
            }
            wake(ctx);
            startTimeout(ctx);
            return "";        } catch (Throwable t) {
            dismissInternal(false);
            String m = t.getMessage();
            return I18n.t("悬浮层没铺上 · ") + t.getClass().getSimpleName()
                    + (m == null || m.isEmpty() ? "" : "：" + m);
        }
    }

    public static void dismiss() {
        dismissInternal(true);
    }

    /** 静音铺上之后补响（探针确认系统没画界面时才调） */
    public static void startRingNow(Context ctx) {
        if (!showing || !silent) return;
        silent = false;
        ringStart = System.currentTimeMillis();
        startRing(ctx);
        startVibrate(ctx);
        if (handler != null && timeout != null) {
            handler.removeCallbacks(timeout);
            handler.postDelayed(timeout, 60000);
        }
    }

    private static void dismissInternal(boolean stopAll) {
        showing = false;
        silent = false;
        try {
            if (screenWake != null && screenWake.isHeld()) screenWake.release();
        } catch (Throwable ignored) {}
        screenWake = null;
        if (handler != null && timeout != null) {
            try { handler.removeCallbacks(timeout); } catch (Throwable ignored) {}
        }
        if (stopAll) {
            stopRing();
            stopVibrate();
        }
        try {
            if (wm != null && view != null) wm.removeViewImmediate(view);
        } catch (Throwable ignored) {}
        view = null;
        wm = null;
        curName = "";
        curNumber = "";
    }

    // ===================== 界面 =====================

    /** 号码分段显示，跟通话页保持一致 */
    private static String fmtNumber(String num) {
        if (num == null) return "";
        String digits = num.replaceAll("[^0-9+]", "");
        if (digits.length() == 11) {
            return digits.substring(0, 3) + " " + digits.substring(3, 7) + " " + digits.substring(7);
        }
        if (digits.length() > 7) return digits.substring(0, 3) + " " + digits.substring(3);
        return num;
    }

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static FrameLayout build(final Context ctx, final String name, final String number) {
        FrameLayout root = new FrameLayout(ctx);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF06121C, 0xFF08161F, 0xFF040C12});
        root.setBackground(bg);
        root.setClickable(true);
        root.setFocusable(true);
        // 状态栏区域也铺满，来电界面不允许露出后面那层
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(ctx, 22), dp(ctx, 64), dp(ctx, 22), dp(ctx, 34));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(col, clp);

        TextView tag = new TextView(ctx);
        // v5.5.194：角标带上本通走的通道，别让人以为这一定进了系统通话
        tag.setText(I18n.t("模拟来电 · IK · ") + SimCallDiag.label());
        tag.setTextSize(11.5f);
        tag.setTextColor(0xFF7FE3C8);
        tag.setLetterSpacing(0.14f);
        col.addView(tag);

        // 头像
        TextView av = new TextView(ctx);
        av.setText(name.substring(0, 1));
        av.setTextSize(40f);
        av.setTypeface(Typeface.DEFAULT_BOLD);
        av.setTextColor(0xFF0A2A22);
        av.setGravity(Gravity.CENTER);
        GradientDrawable avBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF6EE7C4, 0xFF38BDF8});
        avBg.setShape(GradientDrawable.OVAL);
        av.setBackground(avBg);
        int sz = dp(ctx, 96);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(sz, sz);
        alp.topMargin = dp(ctx, 46);
        col.addView(av, alp);

        TextView nm = new TextView(ctx);
        nm.setText(name);
        nm.setTextSize(30f);
        nm.setTypeface(Typeface.DEFAULT_BOLD);
        nm.setTextColor(Color.WHITE);
        nm.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(ctx, 22);
        col.addView(nm, nlp);

        TextView meta = new TextView(ctx);
        StringBuilder sb = new StringBuilder();
        if (!number.isEmpty()) sb.append(fmtNumber(number));
        try {
            PhoneLocator.Result r = PhoneLocator.find(ctx, number);
            if (r != null) {
                String c = r.carrier == null ? "" : r.carrier;
                String loc = ((r.province == null ? "" : r.province) + " " + (r.city == null ? "" : r.city)).trim();
                String extra = (c + " " + loc).trim();
                if (!extra.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(extra);
            }
        } catch (Throwable ignored) {}
        meta.setText(sb.length() == 0 ? I18n.t("未知号码") : sb.toString());
        meta.setTextSize(13f);
        meta.setTextColor(0xFF9FB6C4);
        meta.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(ctx, 8);
        col.addView(meta, mlp);

        TextView hint = new TextView(ctx);
        hint.setText(I18n.t("铃声来自本机 · 不会真的拨出去"));
        hint.setTextSize(10.5f);
        hint.setTextColor(0xFF63798A);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(ctx, 14);
        col.addView(hint, hlp);

        // 把按钮推到底部
        View spacer = new View(ctx);
        col.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(ctx, 26);
        col.addView(btns, blp);

        btns.addView(callBtn(ctx, I18n.t("挂断"), 0xFFF05252, v -> {
            saveMissed(ctx, name, number);
            dismissInternal(true);
            toastSafe(ctx, I18n.t("已挂断（记为未接来电）"));
        }));
        View gap = new View(ctx);
        btns.addView(gap, new LinearLayout.LayoutParams(dp(ctx, 64), 1));

        btns.addView(callBtn(ctx, I18n.t("接听"), 0xFF25C08A, v -> {
            stopRing();
            stopVibrate();
            dismissInternal(true);
            openCallPage(ctx, name, number);
        }));

        root.setAlpha(0f);
        root.setTranslationY(dp(ctx, 18));
        root.animate().alpha(1f).translationY(0f).setDuration(220).start();
        return root;
    }

    private static View callBtn(final Context ctx, String label, int color, final View.OnClickListener click) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView circle = new TextView(ctx);
        circle.setText(label.substring(0, 1));
        circle.setTextSize(18f);
        circle.setTypeface(Typeface.DEFAULT_BOLD);
        circle.setTextColor(0xFF06120F);
        circle.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        circle.setBackground(g);
        int cs = dp(ctx, 68);
        box.addView(circle, new LinearLayout.LayoutParams(cs, cs));

        TextView t = new TextView(ctx);
        t.setText(label);
        t.setTextSize(11.5f);
        t.setTextColor(0xFFC7D8E2);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(ctx, 8);
        box.addView(t, tlp);

        View.OnClickListener both = v -> {
            v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).withEndAction(() -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                click.onClick(v);
            }).start();
        };
        box.setOnClickListener(both);
        circle.setOnClickListener(both);
        return box;
    }

    // ===================== 接听 → 正式通话页 =====================

    private static void openCallPage(Context ctx, String name, String number) {
        try {
            Intent i = new Intent(ctx, SimCallActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra("incoming", true);
            i.putExtra("answered", true);
            i.putExtra("name", name);
            i.putExtra("number", number);
            ctx.startActivity(i);
        } catch (Throwable t) {
            toastSafe(ctx, I18n.t("通话页没起来 · ") + t.getClass().getSimpleName());
        }
    }

    // ===================== 铃声 / 震动 / 亮屏 =====================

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
        try {
            if (ringtone != null && ringtone.isPlaying()) ringtone.stop();
        } catch (Throwable ignored) {}
        ringtone = null;
    }

    private static void startVibrate(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (sp.getInt("vib_mode", 0) == 2) return; // 不震动
            vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) return;
            long[] p = {0, 800, 700};
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
            if (mode == AudioManager.RINGER_MODE_SILENT) return;
            if (Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(VibrationEffect.createWaveform(p, 0));
            } else {
                vib.vibrate(p, 0);
            }
        } catch (Throwable ignored) {}
    }

    private static void stopVibrate() {
        try { if (vib != null) vib.cancel(); } catch (Throwable ignored) {}
        vib = null;
    }

    private static void wake(Context ctx) {
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            android.os.PowerManager.WakeLock w = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "IK:simcall-overlay");
            w.acquire(15000);
        } catch (Throwable ignored) {}
    }

    private static void startTimeout(final Context ctx) {
        handler = new Handler(Looper.getMainLooper());
        timeout = () -> {
            if (!showing) return;
            long sec = (System.currentTimeMillis() - ringStart) / 1000;
            if (sec < 60) {
                handler.postDelayed(timeout, (60 - sec) * 1000L);
                return;
            }
            saveMissed(ctx, curName, curNumber);
            dismissInternal(true);
            notifyMissed(ctx);
        };
        handler.postDelayed(timeout, 60000);
    }

    // ===================== 记录 / 通知 =====================

    private static void saveMissed(Context ctx, String name, String number) {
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
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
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
                    .setContentText((curName.isEmpty() ? I18n.t("未知号码") : curName)
                            + I18n.t(" · 响铃 60 秒无人接"))
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(2011, b.build());
        } catch (Throwable ignored) {}
    }

    private static void toastSafe(Context ctx, String msg) {
        try {
            android.widget.Toast.makeText(ctx.getApplicationContext(), msg,
                    android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }
}
