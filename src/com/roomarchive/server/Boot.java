package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.Choreographer;

/**
 * 5.6.76：冷启动耗时打点。
 *
 * 用户多次反馈「一打开要等一会儿」，但没有具体数字就只能互相猜。这里做最朴素的事：
 *   起点：App.onCreate（进程起来后第一段我们自己的代码，用 uptimeMillis，不含系统 fork 时间）；
 *   终点：主界面第一帧真的画完（Choreographer 的 frame 回调）。
 * 两个数相减写进 SharedPreferences，崩溃记录页与诊断文件直接显示「上次冷启动 x.x 秒」。
 *
 * 只在「进程新起后第一次进主界面」记一次；热启动、切后台回来都不记，避免数字失真。
 */
public final class Boot {

    private static final String SP = "ik_boot";
    private static final String K_START = "startAt";
    private static final String K_LAST = "lastMs";
    private static final String K_LAST_AT = "lastAt";
    private static final String K_N = "n";
    /** 5.6.78：最近 5 次的耗时（毫秒），逗号分隔，用于取中位数。单次数字在低端机上抖得厉害。 */
    private static final String K_HIST = "hist";
    private static final int HIST_MAX = 5;

    private static long startAt = 0L;
    private static boolean marked = false;

    private Boot() {}

    /** App.onCreate 最前面调一次。 */
    public static void markProcessStart(Context c) {
        try {
            startAt = SystemClock.uptimeMillis();
            marked = false;
            c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                    .edit().putLong(K_START, startAt).apply();
        } catch (Throwable ignored) {}
    }

    /** 主界面的第一帧画完后调一次；重复调用只有第一次生效。 */
    public static void armFirstFrame(Context c) {
        final Context app = c == null ? null : c.getApplicationContext();
        if (app == null) return;
        synchronized (Boot.class) {
            if (marked) return;
            marked = true;
        }
        try {
            Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
                @Override public void doFrame(long frameTimeNanos) {
                    // 直接用回调发生时的 uptime 作终点：多算不到一帧（<16ms），但绝不会算出负数或离谱值
                    long ms = Math.max(0, SystemClock.uptimeMillis() - startAt);
                    try {
                        if (startAt <= 0) return;
                        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
                        sp.edit().putLong(K_LAST, ms)
                                .putLong(K_LAST_AT, System.currentTimeMillis())
                                .putInt(K_N, sp.getInt(K_N, 0) + 1)
                                .putString(K_HIST, pushHist(sp.getString(K_HIST, ""), ms))
                                .apply();
                        DiagLog.i("boot", "cold-start " + ms + "ms");
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** 追加一次记录并只留最近 HIST_MAX 次；格式 "812,903,1104"。 */
    private static String pushHist(String old, long ms) {
        try {
            java.util.ArrayDeque<Long> q = new java.util.ArrayDeque<>();
            if (old != null && !old.trim().isEmpty()) {
                for (String x : old.split(",")) {
                    try { q.addLast(Long.parseLong(x.trim())); } catch (Throwable ignored) {}
                }
            }
            q.addLast(ms);
            while (q.size() > HIST_MAX) q.removeFirst();
            StringBuilder sb = new StringBuilder();
            for (Long v : q) {
                if (sb.length() > 0) sb.append(',');
                sb.append(v);
            }
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(ms);
        }
    }

    /** 最近几次的中位数（毫秒）；不足两次就用最后一次。没有记录返回 0。 */
    public static long medianMs(Context c) {
        try {
            String hist = c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                    .getString(K_HIST, "");
            java.util.ArrayList<Long> list = new java.util.ArrayList<>();
            if (hist != null && !hist.trim().isEmpty()) {
                for (String x : hist.split(",")) {
                    try { list.add(Long.parseLong(x.trim())); } catch (Throwable ignored) {}
                }
            }
            if (list.isEmpty()) return lastMs(c);
            java.util.Collections.sort(list);
            return list.get(list.size() / 2);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 「上次冷启动 x.x 秒」；没记录返回空串。 */
    public static String describe(Context c) {
        try {
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
            long ms = sp.getLong(K_LAST, 0);
            if (ms <= 0) return "";
            long at = sp.getLong(K_LAST_AT, 0);
            String when = at <= 0 ? "" : new java.text.SimpleDateFormat("MM-dd HH:mm",
                    java.util.Locale.CHINA).format(new java.util.Date(at));
            String out = String.format(java.util.Locale.CHINA, "%.1f s", ms / 1000.0)
                    + (when.isEmpty() ? "" : " · " + when);
            // 5.6.78：再补一个最近几次的中位数，单次数字受冷缓存影响太大
            int n = sp.getInt(K_N, 0);
            long med = medianMs(c);
            if (n >= 2 && med > 0) {
                out = out + " · " + I18n.t("近几次中位数 ")
                        + String.format(java.util.Locale.CHINA, "%.1f s", med / 1000.0)
                        + " (" + (n > HIST_MAX ? HIST_MAX : n) + ")";
            }
            return out;
        } catch (Throwable t) {
            return "";
        }
    }

    public static long lastMs(Context c) {
        try {
            return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE).getLong(K_LAST, 0);
        } catch (Throwable t) {
            return 0;
        }
    }
}
