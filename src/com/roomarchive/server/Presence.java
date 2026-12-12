package com.roomarchive.server;

import android.content.Context;

/** 兼容旧调用：统一转到私有云的匿名统计，不再使用公开 ntfy 话题。 */
public class Presence {
    public static void ping(Context c) {
        Telemetry.ping(c);
    }
}
