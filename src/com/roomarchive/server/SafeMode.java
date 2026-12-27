package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 启动安全模式。
 *
 * 5.5.111 加这层兜底的原因：英文界面切换那条路上，崩溃有可能发生在渲染线程（native），
 * Java 的 UncaughtExceptionHandler 抓不到，用户就会一直卡在「打开 → 秒退」的循环里，
 * 连「我的 → 崩溃记录」都进不去。
 *
 * 做法不猜原因，只看结果：
 *   - 每次启动记一个 boot_at；
 *   - UI 真正画出来之后再记一个 ui_ready_at；
 *   - 下次启动时，如果上回的 boot_at 还在、ui_ready_at 却没跟上（说明上次没活到界面出来），
 *     或者 crash/last.txt 的时间晚于上回启动 —— 就判定上次是异常退出。
 * 这种情况下如果当前是英文，自动回落中文，并把崩溃原文另存一份 last_en.txt 留证据。
 * 用户至少能正常进 App，也能把证据发出来。
 */
public final class SafeMode {

    private static final String PREF = "ik_safe";
    private static final String KEY_BOOT = "boot_at";
    private static final String KEY_READY = "ui_ready_at";
    private static final String KEY_FELL_BACK = "fell_back";
    private static final String KEY_CALM = "calm";

    private static boolean fellBackThisRun = false;

    private SafeMode() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** Application.onCreate 里调：判定上次是否异常退出，必要时回落语言。 */
    public static void onAppStart(Context c) {
        try {
            if (c == null) return;
            Context app = c.getApplicationContext();
            SharedPreferences p = sp(app);
            long bootAt = p.getLong(KEY_BOOT, 0L);
            long readyAt = p.getLong(KEY_READY, 0L);
            long crashAt = crashFileAt(app);

            boolean badExit = false;
            if (bootAt > 0L && readyAt < bootAt) badExit = true;      // 上次没活到界面出来
            if (crashAt > 0L && crashAt >= bootAt) badExit = true;    // 上次有 Java 崩溃落盘

            if (badExit && I18n.isEn(app)) {
                // 崩溃原文另存一份，auto 回落不改动它，避免被下一次崩溃覆盖后查不到
                copyCrash(app, "last.txt", "last_en.txt");
                I18n.setEn(app, false);
                fellBackThisRun = true;
                // 同时进稳定模式：关掉全部动效与背景模糊，只保证能用。
                // 英文这条路上如果还有没定位到的组合期异常，稳定模式下也不会再撞上。
                p.edit().putBoolean(KEY_FELL_BACK, true).putBoolean(KEY_CALM, true).apply();
            }
            p.edit()
                    .putLong(KEY_BOOT, System.currentTimeMillis())
                    .putLong(KEY_READY, 0L)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 主界面第一帧出来之后调一次：标记「这次启动是好的」。 */
    public static void onUiReady(Context c) {
        try {
            if (c == null) return;
            sp(c.getApplicationContext()).edit()
                    .putLong(KEY_READY, System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 刚启动就掉回中文时返回 true（只会返回一次），供主界面提示用户。 */
    public static boolean consumeFallback(Context c) {
        try {
            if (fellBackThisRun) {
                fellBackThisRun = false;
                if (c != null) sp(c.getApplicationContext()).edit().putBoolean(KEY_FELL_BACK, false).apply();
                return true;
            }
            if (c == null) return false;
            SharedPreferences p = sp(c.getApplicationContext());
            if (p.getBoolean(KEY_FELL_BACK, false)) {
                p.edit().putBoolean(KEY_FELL_BACK, false).apply();
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 5.6.68：崩溃自愈时主动打开稳定模式（关动效与背景模糊），减少二次崩溃。 */
    public static void forceCalm(Context c) {
        try {
            if (c == null) return;
            sp(c.getApplicationContext()).edit().putBoolean(KEY_CALM, true).apply();
        } catch (Throwable ignored) {}
    }

    /** 稳定模式：崩溃回落后自动打开，关动效关模糊，只为保证界面能开。 */
    public static boolean calm(Context c) {
        try {
            return sp(c.getApplicationContext()).getBoolean(KEY_CALM, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用户在「崩溃记录」里重试英文时调用：退出稳定模式，重新给一次机会。 */
    public static void clearCalm(Context c) {
        try {
            sp(c.getApplicationContext()).edit().putBoolean(KEY_CALM, false).apply();
        } catch (Throwable ignored) {}
    }

    private static long crashFileAt(Context c) {
        try {
            File f = new File(new File(c.getFilesDir(), "crash"), "last.txt");
            return f.exists() ? f.lastModified() : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static void copyCrash(Context c, String from, String to) {
        try {
            File dir = new File(c.getFilesDir(), "crash");
            File src = new File(dir, from);
            if (!src.exists()) return;
            File dst = new File(dir, to);
            byte[] b = new byte[(int) Math.min(src.length(), 128 * 1024)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(src)) {
                int off = 0, r;
                while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
            }
            try (FileOutputStream out = new FileOutputStream(dst)) {
                out.write(b);
            }
        } catch (Throwable ignored) {}
    }
}
