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
                mark("系统", I18n.t("诊断日志"), I18n.t("初始化"));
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

    /**
     * 总日志页用的历史：上一份轮转文件 + 当前文件尾部。
     * tail() 只看当前文件，轮转之后旧内容就翻不到了，总日志不能这样。
     */
    public static String history(int maxChars) {
        int cap = Math.max(8000, maxChars);
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            if (logFile == null) return snapshot();
            File dir = logFile.getParentFile();
            String old = readTail(new File(dir, "session.1.log"), cap / 2);
            String cur = readTail(logFile, cap);
            if (old.length() > 0) sb.append(old);
            if (old.length() > 0 && !old.endsWith("\n")) sb.append('\n');
            sb.append(cur);
            if (sb.length() == 0) return snapshot();
            return sb.toString();
        }
    }

    /** 两个日志文件加起来的字节数，总日志页拿来显示“占多大”。 */
    public static long fileSize() {
        synchronized (LOCK) {
            long n = 0;
            try {
                if (logFile == null) return 0;
                File dir = logFile.getParentFile();
                File[] fs = new File[]{new File(dir, "session.1.log"), logFile};
                for (File f : fs) if (f != null && f.isFile()) n += f.length();
            } catch (Throwable ignored) {}
            return n;
        }
    }

    private static String readTail(File f, int cap) {
        if (f == null || !f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            long len = f.length();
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
            return "";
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

    /*
     * 5.5.162：诊断日志是会被用户复制出去发给别人的（贴群里、发我），
     * 里面原来会带云盘 file_token、下载直链的签名参数、长哈希。
     * 落盘前统一打码：长 hex / base64 段、URL 里的 token/key/sign/pwd 参数。
     */
    static String scrub(String s) {
        if (s == null || s.isEmpty()) return s;
        try {
            String r = s;
            // token=xxx / key=xxx / sign=xxx / pwd=xxx / password=xxx
            r = r.replaceAll("(?i)((?:token|key|sign|signature|pwd|password|secret)=)[^&\\s\"']+", "$1***");
            // 32 位及以上的连续十六进制（file_token、md5、hash 一类）：只留头 6 尾 4
            java.util.regex.Matcher hm = java.util.regex.Pattern
                    .compile("\\b[0-9a-fA-F]{32,}\\b").matcher(r);
            StringBuffer sb = new StringBuffer(r.length());
            while (hm.find()) {
                String g = hm.group();
                hm.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                        g.substring(0, 6) + "…" + g.substring(g.length() - 4)));
            }
            hm.appendTail(sb);
            r = sb.toString();
            // 5.5.183（0108）：GitHub 令牌前缀串（ghp_/gho_/ghu_/ghs_/ghr_/github_pat_）一律抹掉
            r = java.util.regex.Pattern
                    .compile("(?:gh[pousr]_[A-Za-z0-9]{10,}|github_pat_[A-Za-z0-9_]{10,})")
                    .matcher(r).replaceAll("***");
            // aka.doubaocdn.com/s/xxxx 这类短链只留域名
            r = java.util.regex.Pattern.compile("(https?://[^/\\s]+/s/)[A-Za-z0-9_-]{4,}")
                    .matcher(r).replaceAll("$1***");
            return r;
        } catch (Throwable t) {
            return s;
        }
    }

    private static void record(String level, String tag, String msg, Throwable t) {
        msg = scrub(msg);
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
