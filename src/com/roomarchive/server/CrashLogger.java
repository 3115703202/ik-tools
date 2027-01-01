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
        boolean silent = false;
        try { silent = wantSilent(t); } catch (Throwable ignored) {}
        try { write(t, e); } catch (Throwable ignored) {}
        // 5.6.78：先留一份「一眼能看懂」的摘要（语言/线程/异常首行/最近日志），长堆栈照样存
        try { Stability.noteCrash(app, t, e, silent); } catch (Throwable ignored) {}
        boolean handled = false;
        try { handled = recover(silent, e); } catch (Throwable ignored) {}
        if (handled) { killSelf(); return; }
        if (prev != null) prev.uncaughtException(t, e);
    }

    /**
     * 5.6.86：静默恢复（这一版的核心）。
     *
     * 以前不管恢不恢复，最后都把异常交回系统 → 用户先看到系统弹的「IK 工具箱 已停止」，
     * 点了才退，1.5 秒后再自己起来。所以之前十几版里「自愈」明明写了，
     * 用户的感受仍然是「还是闪退」——那一屏已经弹出来了。
     *
     * 现在的判定：只有「界面在前台 + 主线程崩 + 24 小时内第 1/2 次」才静默，
     * 我们自己写堆栈、自己排重启、自己结束进程，系统不会弹任何框。
     * 第 3 次起照旧交回系统：真死循环不能一直藏，得让用户看见。
     */
    private boolean wantSilent(Thread t) {
        if (!App.uiVisible) return false;
        if (t == null) return false;
        if (android.os.Looper.getMainLooper().getThread() != t) return false;
        android.content.SharedPreferences cfg =
                app.getSharedPreferences("ik_crash", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long win = cfg.getLong("silent_win", 0L);
        int n = cfg.getInt("silent_n", 0);
        if (now - win > 24L * 3600_000L) { win = now; n = 0; }
        return n < 2;
    }

    /** 记录一次自动恢复：次数、时间、异常首行，界面上「崩溃记录」能读到 */
    private void markSilent(Throwable e) {
        android.content.SharedPreferences cfg =
                app.getSharedPreferences("ik_crash", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long win = cfg.getLong("silent_win", 0L);
        int n = cfg.getInt("silent_n", 0);
        if (now - win > 24L * 3600_000L) { win = now; n = 0; }
        String brief = e == null ? "?" : (e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : (": " + e.getMessage())));
        if (brief.length() > 80) brief = brief.substring(0, 80);
        String at = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(now));
        cfg.edit().putLong("silent_win", win).putInt("silent_n", n + 1)
                .putString("silent_at", at).putString("silent_last", brief)
                .putBoolean("silent_tip", true).apply();
    }

    /** 自己结束进程：AlarmManager 的闹钟在系统进程里，进程死了照样会到点把我们拉起来 */
    private void killSelf() {
        try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) {}
    }

    /** 「我的 → 崩溃记录」里那行「静默恢复」 */
    public static String silentState(Context c) {
        try {
            android.content.SharedPreferences cfg =
                    c.getSharedPreferences("ik_crash", Context.MODE_PRIVATE);
            long win = cfg.getLong("silent_win", 0L);
            int n = cfg.getInt("silent_n", 0);
            if (n <= 0 || System.currentTimeMillis() - win > 24L * 3600_000L) return "0 次";
            String at = cfg.getString("silent_at", "");
            String last = cfg.getString("silent_last", "");
            return "24 小时内 " + n + " 次" + (at.isEmpty() ? "" : (" · 最近 " + at))
                    + (last.isEmpty() ? "" : (" · " + last));
        } catch (Throwable t) {
            return "读取失败";
        }
    }

    /** 下次进主界面时消费一次「上次已自动恢复」的提示，返回 true 表示要提示 */
    public static boolean consumeTip(Context c) {
        try {
            android.content.SharedPreferences cfg =
                    c.getSharedPreferences("ik_crash", Context.MODE_PRIVATE);
            if (!cfg.getBoolean("silent_tip", false)) return false;
            cfg.edit().putBoolean("silent_tip", false).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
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
    private boolean recover(boolean silent, Throwable e) {
        android.content.SharedPreferences cfg = app.getSharedPreferences("ik_crash", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long win = cfg.getLong("crash_recover_at", 0L);
        int cnt = cfg.getInt("crash_recover_n", 0);
        if (now - win > 24L * 3600_000L) { win = now; cnt = 0; }
        boolean en = I18n.isEn(app);
        // 英文崩了值得回中文重来；中文再反复无脑重启对用户没意义，所以「回中文」还是限 2 次
        boolean doEn = en && cnt < 2;
        // 5.6.107：开发者入口这条链路（口令校验 / 入口弹窗 / 后台解密）崩了，中文界面也自动拉起来一次。
        // 用户看到的就不再是「输完密码秒退」，而是「回到首页 + 一句已自动恢复」，第二次进会走安全通道。
        boolean doEntry = entryPath(e) && cnt < 2;
        if (!doEn && !silent && !doEntry) return false;
        if (doEntry) {
            cfg.edit().putLong("crash_recover_at", win).putInt("crash_recover_n", cnt + 1)
                    .putBoolean("silent_tip", true).apply();
            try { DiagLog.mark("本地工具", "entry-recover", "relaunch"); } catch (Throwable ignored) {}
        }
        if (doEn) {
            I18n.setEn(app, false);
            SafeMode.forceCalm(app);
            cfg.edit().putLong("crash_recover_at", win).putInt("crash_recover_n", cnt + 1).apply();
        }
        if (silent) markSilent(e);
        // 排不上闹钟就不能结束进程——否则进程一死就再也起不来，比闪退更糟。这时退回系统弹框。
        if (!scheduleRelaunch()) return false;
        return true;
    }

    /** 这次崩溃是不是发生在开发者入口那条链路上（口令校验 / 入口弹窗 / 后台解密）。 */
    private boolean entryPath(Throwable e) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            String st = sw.toString();
            return st.contains("AdminBridge") || st.contains("MineScreen") || st.contains("PanelLoader")
                    || st.contains("DevGate");
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean scheduleRelaunch() {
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
            if (am == null) return false;
            long at = System.currentTimeMillis() + 1500L;
            if (android.os.Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(android.app.AlarmManager.RTC, at, pi);
            else am.set(android.app.AlarmManager.RTC, at, pi);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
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
