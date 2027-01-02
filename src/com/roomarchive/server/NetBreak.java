package com.roomarchive.server;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 5.6.113：断点拦截。
 *
 * 解密后的 HTTP/1.1 请求在「发往上游之前」先挂起，等抓包页给指令：
 * 放行 / 改 URL·头·体后放行 / 直接丢弃。超时默认放行，绝不把连接永久卡死。
 * h2 只记录不改（帧层改写要重算 HPACK 与流控，风险高于收益）。
 */
final class NetBreak {

    public static final String K_ON = "break_on";
    public static final String K_MATCH = "break_match";

    private static final AtomicLong SEQ = new AtomicLong();
    private static final ArrayBlockingQueue<Hit> QUEUE = new ArrayBlockingQueue<>(16);
    private static final List<Hit> PENDING = new ArrayList<>();

    static boolean enabled(Context c) {
        try { return sp(c).getBoolean(K_ON, false); } catch (Throwable t) { return false; }
    }

    static void setEnabled(Context c, boolean v) {
        try { sp(c).edit().putBoolean(K_ON, v).apply(); } catch (Throwable ignored) {}
        if (!v) releaseAll();
    }

    static String match(Context c) {
        try {
            String s = sp(c).getString(K_MATCH, "");
            return s == null ? "" : s.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    static void setMatch(Context c, String v) {
        try { sp(c).edit().putString(K_MATCH, v == null ? "" : v.trim()).apply(); } catch (Throwable ignored) {}
    }

    /** 这条要不要拦：关键字为空 = 全拦，否则 URL 里含任一关键字才拦。 */
    static boolean want(Context c, String url) {
        if (!enabled(c)) return false;
        String m = match(c);
        if (m.isEmpty()) return true;
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        for (String t : m.split("[,，\\s]+")) {
            String x = t.trim().toLowerCase(Locale.US);
            if (!x.isEmpty() && u.contains(x)) return true;
        }
        return false;
    }

    /** 一条待处理。字段都是 volidate 级别的一次性写读，够用。 */
    static final class Hit {
        final long id = SEQ.incrementAndGet();
        final long ts = System.currentTimeMillis();
        final String host;
        final String method;
        String url;
        Map<String, String> headers;
        byte[] body;
        final CountDownLatch done = new CountDownLatch(1);
        volatile int action;          // 0 等待 / 1 放行 / 2 改后放行 / 3 丢弃 / 9 超时放行
        volatile String newUrl;
        volatile String newHeaders;    // 整块文本，一行一个
        volatile String newBody;

        Hit(String host, String method, String url, Map<String, String> h, byte[] b) {
            this.host = host;
            this.method = method;
            this.url = url;
            this.headers = h;
            this.body = b;
        }

        boolean modified() { return action == 2; }
    }

    static List<Hit> pending() {
        synchronized (PENDING) { return new ArrayList<>(PENDING); }
    }

    static void releaseAll() {
        List<Hit> copy;
        synchronized (PENDING) {
            copy = new ArrayList<>(PENDING);
            PENDING.clear();
        }
        for (Hit h : copy) {
            if (h.action == 0) h.action = 1;
            h.done.countDown();
        }
        QUEUE.clear();
    }

    static void answer(Hit h, int action, String url, String headers, String body) {
        if (h == null) return;
        h.newUrl = url;
        h.newHeaders = headers;
        h.newBody = body;
        if (h.action == 0) h.action = action;
        h.done.countDown();
        synchronized (PENDING) { PENDING.remove(h); }
    }

    /** 挂起这条请求，最多等 timeout 毫秒，超时 auto-pass。 */
    static Hit hold(String host, String method, String url, Map<String, String> headers, byte[] body, int timeoutMs) {
        Hit h = new Hit(host, method, url, headers, body);
        synchronized (PENDING) { PENDING.add(h); }
        try { QUEUE.offer(h); } catch (Throwable ignored) {}
        try {
            if (!h.done.await(Math.max(3000, timeoutMs), TimeUnit.MILLISECONDS)) {
                h.action = 9;
                synchronized (PENDING) { PENDING.remove(h); }
            }
        } catch (Throwable ignored) {
            h.action = 9;
        }
        return h;
    }

    /** 待处理数量（给角标用） */
    static int count() {
        synchronized (PENDING) { return PENDING.size(); }
    }

    static Map<String, String> parseHeaders(String text) {
        Map<String, String> m = new LinkedHashMap<>();
        if (text == null) return m;
        for (String line : text.split("\r?\n")) {
            int c = line.indexOf(':');
            if (c > 0) m.put(line.substring(0, c).trim().toLowerCase(Locale.US), line.substring(c + 1).trim());
        }
        return m;
    }

    static String headersText(Map<String, String> h) {
        if (h == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : h.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\n");
        return sb.toString();
    }

    private static android.content.SharedPreferences sp(Context c) {
        return c.getSharedPreferences(NetCapture.PREF, Context.MODE_PRIVATE);
    }
}
