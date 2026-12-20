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
        return connections + " 条";
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
