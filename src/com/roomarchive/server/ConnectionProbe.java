package com.roomarchive.server;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 直链连接测速：同一文件依次跑 8/16/32 条连接，各最多 15 秒，
 * 用来判断服务端是按连接限速还是按 IP 总量限速。
 */
public final class ConnectionProbe {

    public interface Callback {
        void onResult(String text);
        void onError(String msg);
    }

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/122.0.0.0 Mobile Safari/537.36";
    private static final int[] TIERS = {8, 16, 32};
    private static final long BLOCK = 2L * 1024L * 1024L;
    private static final long MAX_BYTES = 32L * 1024L * 1024L;

    private ConnectionProbe() {}

    public static void start(Context ctx, String url, String referer, Callback cb) {
        final Context app = ctx.getApplicationContext();
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                Info info = info(app, url, referer);
                if (!info.ranges || info.total <= 0) {
                    ui.post(() -> cb.onError(I18n.t("该直链不支持 Range 分片，连接数无效")));
                    return;
                }
                long cap = Math.min(MAX_BYTES, Math.max(8L * 1024L * 1024L, info.total / 8));
                StringBuilder sb = new StringBuilder();
                sb.append(I18n.t("文件：")).append(mb(info.total)).append(" MB\n");
                double[] speeds = new double[TIERS.length];
                int best = 0;
                for (int i = 0; i < TIERS.length; i++) {
                    speeds[i] = measure(app, url, referer, info.total, TIERS[i], cap);
                    sb.append(TIERS[i]).append(I18n.t(" 条："))
                            .append(String.format(Locale.US, "%.2f", speeds[i])).append(" MB/s\n");
                    if (speeds[i] > speeds[best]) best = i;
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                }
                sb.append(I18n.t("\n建议：")).append(TIERS[best]).append(I18n.t(" 条连接"));
                if (best == 0 && speeds[1] < speeds[0] * 1.05 && speeds[2] < speeds[0] * 1.05) {
                    sb.append(I18n.t("（继续加连接不涨，服务端更像按 IP 总量限速）"));
                } else {
                    sb.append(I18n.t("（加到 ")).append(TIERS[best]).append(I18n.t(" 条收益最高）"));
                }
                final String text = sb.toString();
                ui.post(() -> cb.onResult(text));
            } catch (Throwable t) {
                String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                ui.post(() -> cb.onError(I18n.t("测速失败：") + m));
            }
        }, "ik-conn-probe").start();
    }

    private static final class Info {
        boolean ranges;
        long total;
    }

    private static Info info(Context ctx, String url, String referer) throws Exception {
        HttpURLConnection c = open(ctx, url, referer, 0, 0);
        try {
            c.connect();
            int code = c.getResponseCode();
            Info info = new Info();
            if (code == 206) {
                info.ranges = true;
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try { info.total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }
                    catch (Throwable ignored) {}
                }
            } else if (code == 200) {
                info.total = c.getContentLengthLong();
            } else {
                throw new Exception("HTTP " + code);
            }
            if (info.total <= 0) throw new Exception(I18n.t("拿不到文件大小"));
            return info;
        } finally {
            try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static double measure(Context ctx, String url, String referer, long total,
                                  int tier, long cap) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tier);
        AtomicLong bytes = new AtomicLong(0);
        AtomicBoolean stop = new AtomicBoolean(false);
        long start = System.currentTimeMillis();
        for (int i = 0; i < tier; i++) {
            final int worker = i;
            pool.execute(() -> {
                long round = 0;
                while (!stop.get() && bytes.get() < cap) {
                    long offset = (worker * BLOCK + round * tier * BLOCK) % Math.max(1, total - BLOCK);
                    long end = Math.min(total - 1, offset + BLOCK - 1);
                    HttpURLConnection c = null;
                    try {
                        c = open(ctx, url, referer, offset, end);
                        c.connect();
                        int code = c.getResponseCode();
                        if (code != 206) return;
                        InputStream in = c.getInputStream();
                        byte[] buf = new byte[32 * 1024];
                        int r;
                        while (!stop.get() && bytes.get() < cap && (r = in.read(buf)) > 0) {
                            bytes.addAndGet(r);
                        }
                        try { in.close(); } catch (Throwable ignored) {}
                    } catch (Throwable ignored) {
                        return;
                    } finally {
                        if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
                    }
                    round++;
                }
            });
        }
        while (System.currentTimeMillis() - start < 15000L && bytes.get() < cap) {
            try { Thread.sleep(50); } catch (InterruptedException e) { break; }
        }
        stop.set(true);
        pool.shutdownNow();
        try { pool.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        double sec = Math.max(1.0, (System.currentTimeMillis() - start) / 1000.0);
        return bytes.get() / sec / 1048576.0;
    }

    private static HttpURLConnection open(Context ctx, String url, String referer,
                                          long start, long end) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url.replace(" ", "%20")).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(10000);
        c.setRequestMethod("GET");
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Range", "bytes=" + start + "-" + end);
        if (referer != null && referer.length() > 0) c.setRequestProperty("Referer", referer);
        try {
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null && cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
        } catch (Throwable ignored) {}
        return c;
    }

    private static String mb(long bytes) {
        return String.format(Locale.US, "%.1f", bytes / 1048576.0);
    }
}
