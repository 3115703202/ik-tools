package com.roomarchive.server;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 崩溃采集：只在本机留一份最近崩溃堆栈，供「关于 → 反馈」复制，
 * 不上传、不联网、不收集设备标识。
 */
public class CrashLogger implements Thread.UncaughtExceptionHandler {

    private final Context app;
    private final Thread.UncaughtExceptionHandler prev;

    private CrashLogger(Context c, Thread.UncaughtExceptionHandler p) {
        app = c.getApplicationContext();
        prev = p;
    }

    public static void install(Context c) {
        try {
            Thread.UncaughtExceptionHandler cur = Thread.getDefaultUncaughtExceptionHandler();
            if (cur instanceof CrashLogger) return;
            Thread.setDefaultUncaughtExceptionHandler(new CrashLogger(c, cur));
        } catch (Throwable ignored) {}
    }

    @Override
    public void uncaughtException(Thread t, Throwable e) {
        try { write(t, e); } catch (Throwable ignored) {}
        // 5.6.78：先留一份「一眼能看懂」的摘要（语言/线程/异常首行/最近日志），长堆栈照样存
        try { Stability.noteCrash(app, t, e); } catch (Throwable ignored) {}
        try { recover(); } catch (Throwable ignored) {}
        if (prev != null) prev.uncaughtException(t, e);
    }

    /**
     * 5.6.68 崩溃自愈。
     *
     * 现实情况：英文界面在个别机型上还有没定位到的组合期异常，用户看到的就是「切英文 → 点首页 → 秒退」。
     * 抓不到根因的前提下，至少别让用户每次都白崩一次：
     *   1) 英文崩 → 自动关掉英文（下次界面是中文，不会再撞同一处）；
     *   2) 打开稳定模式（关动效、关背景模糊），少一半渲染路径；
     *   3) 用系统闹钟服务把自己拉起来。进程马上要被系统杀掉，只有系统层面的定时器还活着，
     *      setAndAllowWhileIdle 不需要精确闹钟权限，1.5 秒后自动回到主界面。
     * 24 小时内最多自动拉起 2 次，避免真死循环把手机拖垮。
     */
    private void recover() {
        android.content.SharedPreferences cfg = app.getSharedPreferences("ik_crash", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long win = cfg.getLong("crash_recover_at", 0L);
        int cnt = cfg.getInt("crash_recover_n", 0);
        if (now - win > 24L * 3600_000L) { win = now; cnt = 0; }
        boolean en = I18n.isEn(app);
        // 只有英文崩溃才值得自动重来；中文崩了反复重启对用户毫无意义
        if (!en || cnt >= 2) return;
        I18n.setEn(app, false);
        SafeMode.forceCalm(app);
        cfg.edit().putLong("crash_recover_at", win).putInt("crash_recover_n", cnt + 1).apply();
        scheduleRelaunch();
    }

    private void scheduleRelaunch() {
        try {
            android.content.Intent i = new android.content.Intent(app, MainActivity.class);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
            int flags = android.os.Build.VERSION.SDK_INT >= 23
                    ? android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(app, 9911, i, flags);
            android.app.AlarmManager am =
                    (android.app.AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            long at = System.currentTimeMillis() + 1500L;
            if (android.os.Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(android.app.AlarmManager.RTC, at, pi);
            else am.set(android.app.AlarmManager.RTC, at, pi);
        } catch (Throwable ignored) {}
    }

    private void write(Thread t, Throwable e) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("time: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date()));
        pw.println("thread: " + t.getName());
        try {
            android.content.pm.PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            pw.println("version: " + pi.versionName + " (" + pi.versionCode + ")");
        } catch (Throwable ignored) {}
        pw.println("sdk: " + android.os.Build.VERSION.SDK_INT + " " + android.os.Build.MODEL);
        pw.println("---");
        e.printStackTrace(pw);
        pw.flush();
        File dir = new File(app.getFilesDir(), "crash");
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, "last.txt");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(sw.toString().getBytes("UTF-8"));
        } catch (Throwable ignored) {}
        try { com.roomarchive.server.DiagLog.crash(sw.toString()); } catch (Throwable ignored) {}
        // 5.6.80：清理历史备份时把关键文件排除掉。
        // 原来的写法是「listFiles() 超过 3 个就删前面几个」，而 listFiles 顺序不保证，
        // last_en.txt（英文崩溃留档）和 summary.txt（崩溃摘要）很可能被自己删掉——
        // 那正是我们最需要留下的证据。现在只轮换真正的历史备份，按修改时间保留最近 3 个。
        try {
            File[] all = dir.listFiles();
            if (all != null) {
                java.util.List<File> hist = new java.util.ArrayList<>();
                for (File x : all) {
                    String nm = x.getName();
                    if ("last.txt".equals(nm) || "last_en.txt".equals(nm) || "summary.txt".equals(nm)) continue;
                    hist.add(x);
                }
                hist.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                for (int i = 3; i < hist.size(); i++) {
                    try { hist.get(i).delete(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    /** 给反馈页读取最近一次崩溃文本 */
    public static String last(Context c) {
        try {
            File f = new File(new File(c.getFilesDir(), "crash"), "last.txt");
            if (!f.exists()) return "";
            byte[] b = new byte[(int) Math.min(f.length(), 64 * 1024)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int off = 0, r;
                while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
                return new String(b, 0, off, "UTF-8");
            }
        } catch (Throwable t) { return ""; }
    }

    /** 用户手动清空崩溃记录 */
    public static void clear(Context c) {
        try {
            File d = new File(c.getFilesDir(), "crash");
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) f.delete();
        } catch (Throwable ignored) {}
    }
}
