package com.roomarchive.server;

/**
 * 全局限速（v5.5.139）。
 *
 * <p>之前下载中心那个"限速"开关只作用在老的单连接队列上，浏览器抓直链走的是分片内核，
 * 压根不读这个值——所以设了 512 KB/s 照样跑满。这里做成一个全局令牌桶，
 * 分片内核和单连接内核每次落盘前都按字节领通行证，多任务同时下也共用这一份预算。</p>
 */
public final class BandwidthLimiter {

    /** 令牌窗口：100ms 补一次，手感接近"实时限速"而不是一秒一卡 */
    private static final double WINDOW_MS = 100.0;

    private static final Object LOCK = new Object();
    private static volatile int kbps;          // 0 = 不限速
    private static double avail;               // 当前可用字节
    private static long lastFill;

    private BandwidthLimiter() {}

    public static void setKbps(int v) {
        synchronized (LOCK) {
            kbps = Math.max(0, v);
            avail = 0;
            lastFill = 0;
            LOCK.notifyAll();
        }
    }

    public static int getKbps() {
        return kbps;
    }

    public static boolean enabled() {
        return kbps > 0;
    }

    /**
     * 按字节领通行证，不够就等。限速为 0 时立即返回，不产生任何开销。
     *
     * @param bytes 这次要写盘的字节数
     * @param stop  任务停止检查，暂停/取消时立刻退出等待
     */
    public static void acquire(int bytes, DownloadBudget.StopCheck stop) {
        if (kbps <= 0) return;
        long need = Math.max(1, bytes);
        int guard = 0;
        while (guard++ < 4000) {
            if (stop != null && stop.stopped()) return;
            synchronized (LOCK) {
                int rateKbps = kbps;
                if (rateKbps <= 0) return;
                long now = System.currentTimeMillis();
                if (lastFill == 0) lastFill = now;
                double perMs = rateKbps * 1024.0 / 1000.0;   // 字节/毫秒
                // 桶容量：至少容得下一次要写的量，否则大块永远等不满
                double cap = Math.max(perMs * WINDOW_MS, need);
                avail = Math.min(cap, avail + perMs * Math.max(0, now - lastFill));
                lastFill = now;
                if (avail >= need) {
                    avail -= need;
                    return;
                }
                double lack = need - avail;
                long wait = (long) Math.ceil(lack / Math.max(0.001, perMs));
                wait = Math.max(10, Math.min(80, wait));
                try {
                    LOCK.wait(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
