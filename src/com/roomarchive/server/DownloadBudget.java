package com.roomarchive.server;

import java.util.HashMap;
import java.util.Map;

/**
 * 全局下载连接预算。
 *
 * <p>三层配额：全局总连接、单平台连接、单任务目标连接。只有三层都满足才允许
 * 建立一条 HTTP 连接；429/503 时全局和任务同时降速，冷却后逐步恢复。</p>
 */
public final class DownloadBudget {

    public interface StopCheck {
        boolean stopped();
    }

    public static final class TaskWindow {
        private volatile int target;
        private volatile int active;
        private final int max;
        private volatile long coolUntil;

        TaskWindow(int start, int max) {
            this.max = Math.max(1, max);
            this.target = Math.max(1, Math.min(this.max, start));
        }

        public int target() { return target; }
        public int active() { return active; }
        public int max() { return max; }

        public void setTarget(int v) {
            target = Math.max(1, Math.min(max, v));
        }

        public void throttle(int retryAfter) {
            int sec = Math.max(5, Math.min(30, retryAfter > 0 ? retryAfter : 5));
            coolUntil = Math.max(coolUntil, System.currentTimeMillis() + sec * 1000L);
            target = Math.max(1, target / 2);
        }

        public void recover(long now) {
            if (now < coolUntil + 5000L) return;
            if (target < max) target = Math.min(max, target + 1);
        }

        void acquired() { active++; }
        void released() { if (active > 0) active--; }
    }

    public final class Lease implements AutoCloseable {
        private final String platform;
        private final TaskWindow window;
        private boolean closed;

        private Lease(String platform, TaskWindow window) {
            this.platform = platform;
            this.window = window;
        }

        @Override public void close() {
            synchronized (lock) {
                if (closed) return;
                closed = true;
                if (active > 0) active--;
                int n = platformActive(platform);
                if (n <= 1) platformActive.remove(platform);
                else platformActive.put(platform, n - 1);
                if (window != null) window.released();
                lock.notifyAll();
            }
        }
    }

    private static final DownloadBudget INSTANCE = new DownloadBudget();

    public static DownloadBudget get() { return INSTANCE; }

    private final Object lock = new Object();
    private final Map<String, Integer> platformActive = new HashMap<>();
    private int baseLimit = DownloadTuning.DEF_GLOBAL;
    private int effectiveLimit = DownloadTuning.DEF_GLOBAL;
    private int active;
    private long coolUntil;
    private long lastThrottle;
    private long lastRecover;
    private boolean configured;

    private DownloadBudget() {}

    public void configure(int base) {
        synchronized (lock) {
            baseLimit = Math.max(8, Math.min(128, base));
            if (!configured) {
                effectiveLimit = baseLimit;
                configured = true;
            } else if (effectiveLimit > baseLimit) {
                effectiveLimit = baseLimit;
            }
        }
    }

    public TaskWindow newWindow(int start, int max) {
        return new TaskWindow(start, max);
    }

    /**
     * 申请一条连接。返回 null 表示任务已暂停/取消，调用方应抛 PauseSignal。
     */
    public Lease acquire(String platform, TaskWindow window, StopCheck stop) {
        String p = platform == null ? "" : platform;
        synchronized (lock) {
            while (true) {
                if (stop != null && stop.stopped()) return null;
                recoverLocked(System.currentTimeMillis());
                int platformLimit = DownloadTuning.platformMax(p);
                if (active < effectiveLimit
                        && platformActive(p) < platformLimit
                        && window != null
                        && window.active() < window.target()) {
                    active++;
                    platformActive.put(p, platformActive(p) + 1);
                    window.acquired();
                    return new Lease(p, window);
                }
                try {
                    lock.wait(200L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
    }

    public void throttle(String platform, int retryAfter) {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            lastThrottle = now;
            int sec = Math.max(5, Math.min(30, retryAfter > 0 ? retryAfter : 5));
            coolUntil = Math.max(coolUntil, now + sec * 1000L);
            effectiveLimit = Math.max(4, effectiveLimit / 2);
            lock.notifyAll();
        }
    }

    public int active() {
        synchronized (lock) { return active; }
    }

    public int effectiveLimit() {
        synchronized (lock) { return effectiveLimit; }
    }

    private void recoverLocked(long now) {
        if (now - lastRecover < 5000L) return;
        lastRecover = now;
        if (now < coolUntil + 5000L) return;
        if (now - lastThrottle < 10000L) return;
        if (effectiveLimit < baseLimit) {
            effectiveLimit = Math.min(baseLimit, effectiveLimit + 2);
        }
    }

    private int platformActive(String p) {
        Integer n = platformActive.get(p);
        return n == null ? 0 : n;
    }
}
