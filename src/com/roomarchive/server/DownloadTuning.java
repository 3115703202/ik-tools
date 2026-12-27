package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 下载连接调参。
 *
 * <p>默认 16 条，按平台上限封顶；全局预算防止批量任务把连接数堆爆。
 * 老任务没有 connections 字段时按默认 16 处理。</p>
 */
public final class DownloadTuning {

    public static final String PREF = "ik_dl";
    public static final String KEY_CONNECTIONS = "connections";
    public static final String KEY_GLOBAL = "global_connections";
    public static final String KEY_ADAPTIVE = "adaptive";
    public static final String KEY_SLOW_START = "slow_start";
    public static final String KEY_CHUNK_MB = "chunk_mb";
    public static final String KEY_SCHEDULER = "scheduler_v2";
    /** 同时下几个任务（任务级并发，跟单任务开几条连接不是一回事） */
    public static final String KEY_TASKS = "concurrent_tasks";
    /** 智能分片：按文件大小自动定分片，避免小文件切不出足够分片、大文件切太碎 */
    public static final String KEY_SMART = "smart_chunk";
    /** Wi-Fi 断掉切到移动数据时，自动暂停大文件，别把流量闷头烧完 */
    public static final String KEY_PAUSE_METERED = "pause_on_metered";

    private static final long MB = 1024L * 1024L;
    public static final boolean DEF_SMART = true;

    public static final int DEF_CONNECTIONS = 16;
    public static final int DEF_GLOBAL = 64;
    public static final long DEF_CHUNK = 4L * 1024L * 1024L;
    public static final int DEF_TASKS = 3;

    private DownloadTuning() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 同时下载任务数：连点一堆下载时，多的老实排队，避免每个都半速 */
    public static int getConcurrentTasks(Context c) {
        try {
            return clamp(sp(c).getInt(KEY_TASKS, DEF_TASKS), 1, 6);
        } catch (Throwable t) {
            return DEF_TASKS;
        }
    }

    public static void setConcurrentTasks(Context c, int v) {
        sp(c).edit().putInt(KEY_TASKS, clamp(v, 1, 6)).apply();
    }

    public static int getConnections(Context c) {
        try {
            int v = sp(c).getInt(KEY_CONNECTIONS, DEF_CONNECTIONS);
            return clamp(v, 1, 32);
        } catch (Throwable t) {
            return DEF_CONNECTIONS;
        }
    }

    public static void setConnections(Context c, int v) {
        if (c == null) return;
        sp(c).edit().putInt(KEY_CONNECTIONS, clamp(v, 1, 32)).apply();
    }

    public static int getGlobalLimit(Context c) {
        try {
            return clamp(sp(c).getInt(KEY_GLOBAL, DEF_GLOBAL), 8, 128);
        } catch (Throwable t) {
            return DEF_GLOBAL;
        }
    }

    public static boolean isAdaptive(Context c) {
        try {
            return sp(c).getBoolean(KEY_ADAPTIVE, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean isSlowStart(Context c) {
        try {
            return sp(c).getBoolean(KEY_SLOW_START, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean isSchedulerEnabled(Context c) {
        try {
            return sp(c).getBoolean(KEY_SCHEDULER, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static long getChunkSize(Context c) {
        try {
            int mb = clamp(sp(c).getInt(KEY_CHUNK_MB, 4), 1, 8);
            return mb * 1024L * 1024L;
        } catch (Throwable t) {
            return DEF_CHUNK;
        }
    }

    public static boolean isSmart(Context c) {
        try {
            return sp(c).getBoolean(KEY_SMART, DEF_SMART);
        } catch (Throwable t) {
            return DEF_SMART;
        }
    }

    public static boolean isPauseOnMetered(Context c) {
        try {
            return sp(c).getBoolean(KEY_PAUSE_METERED, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setPauseOnMetered(Context c, boolean on) {
        if (c == null) return;
        sp(c).edit().putBoolean(KEY_PAUSE_METERED, on).apply();
    }

    public static void setSmart(Context c, boolean on) {
        if (c == null) return;
        sp(c).edit().putBoolean(KEY_SMART, on).apply();
    }

    /**
     * 智能分片：按文件大小挑分片粒度。
     *
     * <p>原来固定 4MB，一个 20MB 的包只切出 5 个分片，就算开了 16 条线程也只有 5 条在干活；
     * 反过来几百 MB 的包切 4MB 会切出上百片，位图和小请求开销又不划算。</p>
     */
    public static long smartChunk(long total) {
        if (total <= 0) return DEF_CHUNK;
        long chunk;
        if (total < 8 * MB) chunk = MB;
        else if (total < 64 * MB) chunk = 2 * MB;
        else if (total < 256 * MB) chunk = 4 * MB;
        else chunk = 8 * MB;
        // 至少切出 8 片，不然并发上不去；最小 512KB 兜底
        while (chunk > 512L * 1024L && total / chunk < 8) chunk /= 2;
        return chunk;
    }

    /** 分片数够不够撑满并发：分片太少时把连接数压回去，别开一堆空转线程。 */
    public static int smartConn(long total, long chunk, int max) {
        if (total <= 0 || chunk <= 0) return max;
        long chunks = (total + chunk - 1) / chunk;
        return (int) Math.max(1, Math.min(max, chunks));
    }

    /** 平台单任务硬上限：夸克/123/小飞机/蓝奏给 24，其余统一 16。 */
    public static int platformMax(String platform) {
        String p = platform == null ? "" : platform;
        if ("quark".equals(p) || "pan123".equals(p)
                || "feijipan".equals(p) || "lanzou".equals(p)) {
            return 24;
        }
        return 16;
    }

    public static int effectiveMax(Context c, String platform) {
        return Math.min(getConnections(c), platformMax(platform));
    }

    public static String label(int connections) {
        return connections + I18n.t(" 条连接");
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
