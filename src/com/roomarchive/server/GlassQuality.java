package com.roomarchive.server;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

/**
 * P3 降级策略：这一台机器现在该给玻璃哪一档。
 *
 * 三种结果，对应上游 quality 档位：
 *   AUTO     —— 不动，让引擎自己判断（有 WebGL 就 high/balanced）
 *   ECO      —— 省电模式或内存吃紧：降帧、降粒子，玻璃还在流动
 *   FALLBACK —— 低内存机：完全不建 GL 上下文，走上游的 CSS 漂移版（.fg-card.is-fallback）
 *
 * 另外系统把动画关掉（ANIMATOR_DURATION_SCALE=0）时，即使不降档也要关掉卡片 transition
 * 与 fallback 漂移动画，这个判断复用 P2.reduceMotion。
 */
public final class GlassQuality {

    public static final String AUTO = "auto";
    public static final String ECO = "eco";
    public static final String FALLBACK = "fallback";

    private GlassQuality() {}

    /** 当前设备该用的档位。 */
    public static String decide(Context c) {
        if (c == null) return AUTO;
        try {
            // 低内存机：连 GL 上下文都不建，直接 CSS 漂移
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                if (am.isLowRamDevice()) return FALLBACK;
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long totalGb = mi.totalMem / (1024L * 1024L * 1024L);
                if (totalGb > 0 && totalGb <= 3) return FALLBACK;
            }
            // 省电模式：降档但仍流动
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isPowerSaveMode()) return ECO;
        } catch (Throwable ignored) {}
        return AUTO;
    }

    /** 系统关了动画：玻璃卡不做 transition，fallback 也不做漂移。 */
    public static boolean reduced(Context c) {
        return P2.reduceMotion(c);
    }

    /** 给人看的一句话，开发者后台/诊断用。 */
    public static String describe(Context c) {
        String q = decide(c);
        StringBuilder sb = new StringBuilder(q);
        sb.append(reduced(c) ? I18n.t(" · 减动效") : "");
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isPowerSaveMode()) sb.append(I18n.t(" · 省电模式"));
        } catch (Throwable ignored) {}
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null && am.isLowRamDevice()) sb.append(I18n.t(" · 低内存机"));
        } catch (Throwable ignored) {}
        if (Build.VERSION.SDK_INT >= 31) sb.append(" · API").append(Build.VERSION.SDK_INT);
        return sb.toString();
    }
}
