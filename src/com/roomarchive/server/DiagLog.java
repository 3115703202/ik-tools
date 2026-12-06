package com.roomarchive.server;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * 轻量诊断日志：内存环形缓冲 + 本机文件轮转，不联网、不上传。
 *
 * <p>5.5.18 第 1 步的公共底座：各功能只调 mark/i/e，关于页统一导出。
 * 日志只保留最近 400 行和 512KB 文件，避免长期运行占空间。</p>
 */
public final class DiagLog {

    private static final String TAG = "IKDiag";
    private static final int MAX_LINES = 400;
    private static final long MAX_FILE = 512 * 1024L;
    private static final Object LOCK = new Object();
    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final SimpleDateFormat TIME =
            new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.CHINA);

    private static File logFile;
    private static boolean initialized;

    private DiagLog() {}

    public static void init(Context c) {
        if (c == null) return;
        synchronized (LOCK) {
            if (initialized) return;
            try {
                File dir = new File(c.getApplicationContext().getFilesDir(), "diag");
                if (!dir.exists()) dir.mkdirs();
                logFile = new File(dir, "session.log");
                rotateIfNeeded();
                initialized = true;
                mark("系统", "诊断日志", "初始化");
            } catch (Throwable t) {
                Log.w(TAG, "init failed", t);
            }
        }
    }

    /** 记录一条模块动作，result 只写结果，不写密码、Token、文件内容。 */
    public static void mark(String module, String action, String result) {
        record("I", safe(module), safe(action) + " → " + safe(result), null);
    }

    public static void i(String tag, String msg) {
        record("I", safe(tag), safe(msg), null);
    }

    public static void e(String tag, String msg, Throwable t) {
        record("E", safe(tag), safe(msg), t);
    }

    /** 崩溃堆栈单独落一条，限制长度，避免把环形缓冲撑爆。 */
    public static void crash(String text) {
        String s = text == null ? "" : text;
        if (s.length() > 16000) s = s.substring(0, 16000) + "\n…（已截断）";
        record("E", "CRASH", s, null);
    }

    /** 供关于页导出：返回内存中最近日志的纯文本。 */
    public static String snapshot() {
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            for (String line : RING) sb.append(line).append('\n');
            return sb.toString();
        }
    }

    /** 返回文件尾部最近日志，文件不存在时退回内存快照。 */
    public static String tail(int maxChars) {
        int cap = Math.max(2000, maxChars);
        synchronized (LOCK) {
            if (logFile == null || !logFile.isFile()) return snapshot();
            try (FileInputStream in = new FileInputStream(logFile)) {
                long len = logFile.length();
                long start = Math.max(0, len - cap);
                in.skip(start);
                byte[] b = new byte[(int) Math.min(cap, len - start)];
                int off = 0, r;
                while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
                String s = new String(b, 0, off, "UTF-8");
                if (start > 0) {
                    int nl = s.indexOf('\n');
                    if (nl >= 0) s = s.substring(nl + 1);
                }
                return s;
            } catch (Throwable t) {
                return snapshot();
            }
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            RING.clear();
            try {
                if (logFile != null && logFile.exists()) logFile.delete();
            } catch (Throwable ignored) {}
        }
    }

    private static void record(String level, String tag, String msg, Throwable t) {
        String line;
        synchronized (LOCK) {
            line = TIME.format(new Date()) + " [" + level + "][" + tag + "] " + msg;
            if (t != null) {
                line += "\n" + Log.getStackTraceString(t);
            }
            if (line.length() > 5000) line = line.substring(0, 5000) + "…";
            RING.addLast(line);
            while (RING.size() > MAX_LINES) RING.removeFirst();
            appendLocked(line + "\n");
        }
    }

    private static void appendLocked(String line) {
        if (logFile == null) return;
        try {
            rotateIfNeeded();
            try (FileOutputStream out = new FileOutputStream(logFile, true)) {
                out.write(line.getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {}
    }

    private static void rotateIfNeeded() {
        try {
            if (logFile == null || !logFile.isFile() || logFile.length() < MAX_FILE) return;
            File old = new File(logFile.getParentFile(), "session.1.log");
            if (old.exists()) old.delete();
            logFile.renameTo(old);
        } catch (Throwable ignored) {}
    }

    private static String safe(String s) {
        if (s == null) return "";
        return s.replace('\n', ' ').replace('\r', ' ');
    }
}
