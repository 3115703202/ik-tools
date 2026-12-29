package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/** 公告中心：后台推一条到官网 notice.json，所有装了 App 的人下次打开就能收到 */
public class NoticeCenter {

    static final String URL = "https://3115703202.github.io/ik-tools/notice.json";
    /** 5.6.101：公告三个源依次重试。Pages 偶发 502 时以前直接放弃、继续用旧缓存，
     *  结果新公告永远弹不出来（5.6.100 真机就弹回了 5.5.217）。 */
    static final String[] SOURCES = {
            "https://3115703202.github.io/ik-tools/notice.json",
            "https://raw.githubusercontent.com/3115703202/ik-tools/gh-pages/notice.json",
            "https://cdn.jsdelivr.net/gh/3115703202/ik-tools@gh-pages/notice.json"
    };
    /** 包内自带的最新公告（构建时从线上 notice.json 同步），断网/全源挂掉时的兜底 */
    private static final String BUILTIN = "notice_builtin.json";
    private static String builtinRaw = null;
    private static final String PREF = "ik_notice";

    /** 读 assets 里自带的那份公告；只读一次，之后用内存副本 */
    static String builtin(Context c) {
        if (builtinRaw != null) return builtinRaw;
        if (c == null) return "";
        try {
            java.io.InputStream in = c.getAssets().open(BUILTIN);
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            builtinRaw = sb.toString().trim();
            return builtinRaw;
        } catch (Throwable t) {
            builtinRaw = "";
            return "";
        }
    }

    /** 包内公告比本地缓存新就覆盖（断网也能弹对的那一条） */
    static boolean adoptBuiltin(Context c) {
        String raw = builtin(c);
        if (raw == null || !raw.startsWith("{")) return false;
        try {
            JSONObject o = new JSONObject(raw);
            if (o.optString("title", "").length() == 0) return false;
            if (idOf(o) >= idOf(latest(c))) { save(c, o.toString()); return true; }
        } catch (Throwable ignored) {}
        return false;
    }

    public static JSONObject latest(Context c) {
        String raw = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("json", "");
        if (raw == null || raw.isEmpty()) return null;
        try { return new JSONObject(raw); } catch (Throwable t) { return null; }
    }

    public static void save(Context c, String json) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("json", json).apply();
    }

    /**
     * 5.5.178：公告 id 归一化。
     * 以前直接读 optLong("id")，而线上 notice.json 的 id 从 5.5.165 起写成了 "5.5.165-506"
     * 这种版本号串——optLong 解不出来就当 0，于是 id > seen 永远不成立，
     * 后面十几版公告在 App 里一次都没弹过（只有「我的」里的公告入口能看到）。
     * 现在按 versionCode → 纯数字 id → 版本号折数 的顺序归一，落到同一个量级（5xx）。
     */
    static long idOf(JSONObject o) {
        if (o == null) return 0;
        long code = o.optLong("versionCode", 0);
        if (code > 0) return code;
        Object raw = o.opt("id");
        if (raw instanceof Number) {
            long v = ((Number) raw).longValue();
            if (v > 0) return v;
        }
        String ver = o.optString("version", "");
        if (ver == null || ver.trim().isEmpty()) ver = String.valueOf(raw == null ? "" : raw);
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?").matcher(ver);
            if (m.find()) {
                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                int cc = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
                return a * 10000L + b * 100L + cc;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    public static void markShown(Context c) {
        long id = idOf(latest(c));
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putLong("seen", id).apply();
    }

    public static boolean shouldShow(Context c) {
        JSONObject o = latest(c);
        if (o == null) return false;
        long id = idOf(o);
        if (id <= 0) return false;
        if (body(c).trim().isEmpty() && title(c).trim().isEmpty()) return false;
        long seen = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong("seen", 0);
        // 老版本存过 "202612242345" 这种时间戳式 id，量级完全不同；按 0（没看过）处理，别把人永久挡在门外
        if (seen >= 1_000_000_000L) seen = 0;
        return id > seen;
    }

    public static String title(Context c) {
        JSONObject o = latest(c);
        return o == null ? "" : o.optString("title", "");
    }

    public static String body(Context c) {
        JSONObject o = latest(c);
        if (o == null) return "";
        // 线上 notice.json 用 message/body，旧后台用 content，三个字段都兼容
        String s = o.optString("message", "");
        if (s == null || s.trim().isEmpty()) s = o.optString("body", "");
        if (s == null || s.trim().isEmpty()) s = o.optString("content", "");
        return s == null ? "" : s;
    }

    public static String time(Context c) {
        JSONObject o = latest(c);
        if (o == null) return "";
        String s = o.optString("time", "");
        if (s == null || s.trim().isEmpty()) s = o.optString("version", "");
        return s == null ? "" : s;
    }

    /** 后台拉一次最新公告，缓存到本地；三个源依次试，全失败就用包内兜底 */
    public static void fetch(Context c, Runnable done) {
        new Thread(() -> {
            boolean ok = false;
            for (int i = 0; i < SOURCES.length && !ok; i++) {
                String src = SOURCES[i];
                HttpURLConnection conn = null;
                try {
                    String sep = src.contains("?") ? "&" : "?";
                    conn = (HttpURLConnection) new URL(src + sep + "t=" + System.currentTimeMillis()).openConnection();
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(6000);
                    conn.setRequestProperty("User-Agent", "IK-Tools");
                    conn.setInstanceFollowRedirects(true);
                    if (conn.getResponseCode() == 200) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        br.close();
                        String raw = sb.toString().trim();
                        if (raw.startsWith("{")) {
                            JSONObject o = new JSONObject(raw);
                            // 只收不比本地新的公告，避免服务端回滚/缓存错位把新公告覆盖成旧的
                            if (o.optString("title", "").length() > 0
                                    && idOf(o) >= idOf(latest(c))) {
                                save(c, o.toString());
                                ok = true;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) { try { conn.disconnect(); } catch (Throwable ignored) {} }
                }
            }
            if (!ok) adoptBuiltin(c);
            if (done != null) done.run();
        }).start();
    }
}
