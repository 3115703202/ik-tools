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
        if (prev != null) prev.uncaughtException(t, e);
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
        // 只留最近一份，避免占空间
        File[] all = dir.listFiles();
        if (all != null && all.length > 3) {
            for (int i = 0; i < all.length - 3; i++) {
                if (!all[i].equals(f)) all[i].delete();
            }
        }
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
