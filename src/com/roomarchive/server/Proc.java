package com.roomarchive.server;

import android.os.Build;
import android.os.SystemClock;

import java.util.concurrent.TimeUnit;

/** Java 8 Process timeout API 只在 Android 8.0+ 可用；7.x 用轮询兜底，避免 NoSuchMethodError。 */
public final class Proc {

    private Proc() {}

    /** 最多等待 ms 毫秒；进程已退出返回 true，超时返回 false。 */
    public static boolean waitFor(Process p, long ms) throws InterruptedException {
        if (p == null) return true;
        if (Build.VERSION.SDK_INT >= 26) {
            return p.waitFor(ms, TimeUnit.MILLISECONDS);
        }
        long deadline = SystemClock.elapsedRealtime() + Math.max(0, ms);
        while (true) {
            try {
                p.exitValue();
                return true;
            } catch (IllegalThreadStateException alive) {
                if (SystemClock.elapsedRealtime() >= deadline) return false;
                Thread.sleep(40);
            }
        }
    }

    public static boolean isAlive(Process p) {
        if (p == null) return false;
        try {
            p.exitValue();
            return false;
        } catch (IllegalThreadStateException alive) {
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void destroyForcibly(Process p) {
        if (p == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) p.destroyForcibly();
            else p.destroy();
        } catch (Throwable ignored) {
        }
    }
}
