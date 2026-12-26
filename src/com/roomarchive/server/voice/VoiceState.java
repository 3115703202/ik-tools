package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import java.util.concurrent.CopyOnWriteArrayList;

/** 全局可观察状态：页面、悬浮窗、通知都只读这里。 */
public class VoiceState {

    public interface Listener {
        void onVoiceState();
    }

    public static volatile boolean running;
    public static volatile boolean starting;
    public static volatile String message = I18n.t("未启动");
    public static volatile String error = "";
    public static volatile String presetId = "original";
    public static volatile float level;
    public static volatile int[] targetUids = new int[0];
    public static volatile boolean monitor;
    public static volatile boolean bluetooth;
    public static volatile String lastRecordPath = "";

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    public static void addListener(Listener l) {
        if (l != null) LISTENERS.addIfAbsent(l);
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static void publish(String msg) {
        message = msg == null ? "" : msg;
        notifyAllListeners();
    }

    public static void publishError(String msg) {
        error = msg == null ? "" : msg;
        message = error;
        running = false;
        starting = false;
        notifyAllListeners();
    }

    public static void notifyAllListeners() {
        for (Listener l : LISTENERS) {
            try { l.onVoiceState(); } catch (Throwable ignored) {}
        }
    }
}
