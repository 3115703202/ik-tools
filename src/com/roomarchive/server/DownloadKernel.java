package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 下载内核选择。
 *
 * <p>IK 分片：2MB 分片、多连接、断点位图，适合大多数 HTTP/网盘直链。
 * 兼容单线程：强制单连接，适合不支持 Range、老服务器或低内存设备。</p>
 */
public final class DownloadKernel {
    public static final String PREF = "ik_dl";
    public static final String KEY = "kernel";
    public static final String IK = "ik";
    public static final String COMPAT = "compat";

    private DownloadKernel() {}

    public static String get(Context c) {
        if (c == null) return IK;
        try {
            String v = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, IK);
            return COMPAT.equals(v) ? COMPAT : IK;
        } catch (Throwable t) {
            return IK;
        }
    }

    public static void set(Context c, String kernel) {
        if (c == null) return;
        String v = COMPAT.equals(kernel) ? COMPAT : IK;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, v).apply();
    }

    public static String label(String kernel) {
        return COMPAT.equals(kernel) ? "兼容单线程" : "IK 分片";
    }

    public static String next(String kernel) {
        return COMPAT.equals(kernel) ? IK : COMPAT;
    }
}
