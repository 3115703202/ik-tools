package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * v5.5.207：无界面对白。
 *
 * 来电界面和通话页都交回系统之后，台词只能在没有界面的情况下念：
 * 系统接听 → 这里按剧本一句一句念（TTS），挂断就停。
 * 没有 Activity、没有窗口、没有悬浮层，纯粹后台。
 */
public final class SimCallTalk {

    static final String PREF = "ik_simcall";

    private static final Handler h = new Handler(Looper.getMainLooper());
    private static TextToSpeech tts;
    private static boolean ready;
    private static String[] lines = new String[0];
    private static int idx;
    private static boolean running;
    private static Context app;
    private static String who = "";

    private SimCallTalk() {}

    /** 系统接听后调用：把台词念出来 */
    public static synchronized void start(Context c, String name, String number) {
        if (c == null) return;
        app = c.getApplicationContext();
        stopInternal(false);
        running = true;
        who = name == null || name.trim().isEmpty() ? (number == null ? "" : number) : name.trim();
        lines = loadLines(app);
        idx = 0;
        record(I18n.t("接通"));
        if (tts == null) {
            tts = new TextToSpeech(app, status -> {
                ready = status == TextToSpeech.SUCCESS;
                if (!ready) SimCallDiag.note(I18n.t("对白 [E-T1] TTS 初始化失败 ") + status);
                else {
                    try { tts.setLanguage(Locale.CHINA); } catch (Throwable ignored) {}
                    synchronized (SimCallTalk.class) { if (running) next(); }
                }
            });
        } else {
            ready = true;
            next();
        }
    }

    /** 挂断/被拒时调用 */
    public static synchronized void stop(Context c) {
        stopInternal(true);
        if (c != null) record(I18n.t("挂断"));
    }

    private static void stopInternal(boolean speakStop) {
        running = false;
        h.removeCallbacksAndMessages(null);
        if (tts != null) {
            try { if (speakStop) tts.stop(); } catch (Throwable ignored) {}
        }
        idx = 0;
    }

    private static void next() {
        if (!running || idx >= lines.length) return;
        final String line = lines[idx];
        if (ready && tts != null) {
            try { tts.speak(line, TextToSpeech.QUEUE_FLUSH, null, "simcall"); } catch (Throwable ignored) {}
            SimCallDiag.note(I18n.t("对白第 ") + (idx + 1) + I18n.t(" 句：") + line);
        }
        int gap = 2200 + line.length() * 220;
        idx++;
        h.postDelayed(() -> {
            if (!running) return;
            if (idx < lines.length) next();
            else SimCallDiag.note(I18n.t("对白念完，等对方挂断"));
        }, gap);
    }

    /** 剧本：我的剧本优先，其次内置场景，最后兜底一句 */
    private static String[] loadLines(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String custom = sp.getString("custom_script", "");
        if (custom != null && !custom.trim().isEmpty()) {
            List<String> list = new ArrayList<>();
            for (String one : custom.split("\n")) {
                String t = one.trim();
                if (!t.isEmpty() && list.size() < 3) list.add(t);
            }
            if (!list.isEmpty()) return list.toArray(new String[0]);
        }
        int scene = sp.getInt("scene", 0);
        if (scene > 0 && scene <= SimCallActivity.SCENES.length) {
            String[] sc = SimCallActivity.SCENES[scene - 1];
            List<String> list = new ArrayList<>();
            for (int i = 1; i < sc.length && list.size() < 3; i++) list.add(sc[i]);
            if (!list.isEmpty()) return list.toArray(new String[0]);
        }
        String script = sp.getString("script", I18n.t("喂，你好。"));
        return new String[]{script == null || script.trim().isEmpty() ? I18n.t("喂，你好。") : script};
    }

    /** 记录写进同一份 pref（与设置页那 9 条记录同一处） */
    static void record(String type) {
        if (app == null) return;
        try {
            SharedPreferences sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String line = who + "|" + "" + "|" + type + "|"
                    + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date()) + "|";
            String all = sp.getString("records", "");
            StringBuilder sb = new StringBuilder(line);
            int n = 0;
            for (String s : all.split("\n")) {
                if (s.trim().isEmpty()) continue;
                if (++n > 8) break;
                sb.append('\n').append(s);
            }
            sp.edit().putString("records", sb.toString()).apply();
        } catch (Throwable ignored) {}
    }
}
