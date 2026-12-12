package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * 匿名使用统计：只上报安装哈希、版本、工具 ID 和时间。
 * 不读取通讯录、已安装应用列表、文件、位置。
 */
public final class Telemetry {

    private static final String PREF = "ik_telemetry";
    /** 部署后填入私有云地址，例如 https://xxx.altare.gg；为空时读取云端配置。 */
    public static final String DEFAULT_BASE = "";
    /** 公共配置：只放服务器地址，改这里不用重新发 APK。 */
    private static final String CONFIG_URL = "https://3115703202.github.io/ik-tools/cloud.json";
    private static final long PING_GAP = 55_000L;
    private static final Object BASE_LOCK = new Object();

    private Telemetry() {}

    public static boolean isEnabled(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getBoolean("enabled", true);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putBoolean("enabled", on).apply();
        } catch (Throwable ignored) {}
    }

    public static void setBase(Context c, String base) {
        try {
            String v = base == null ? "" : base.trim();
            while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString("base", v).apply();
        } catch (Throwable ignored) {}
    }

    private static String base(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String b = sp.getString("base", "");
            if (b != null && !b.isEmpty()) return b;
            b = sp.getString("remote_base", "");
            if (b != null && !b.isEmpty()) return b;
        } catch (Throwable ignored) {}
        return DEFAULT_BASE;
    }

    /** 本地没有地址时，从 GitHub Pages 的 cloud.json 读取，避免换服务器还要重发 APK。 */
    public static String resolveBaseBlocking(Context c) {
        String b = base(c);
        if (b != null && b.startsWith("http")) return b;
        synchronized (BASE_LOCK) {
            b = base(c);
            if (b != null && b.startsWith("http")) return b;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(CONFIG_URL).openConnection();
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                conn.setRequestMethod("GET");
                InputStream in = conn.getInputStream();
                BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                JSONObject o = new JSONObject(sb.toString());
                String v = o.optString("base", "").trim();
                while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
                if (v.startsWith("http")) {
                    c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                            .putString("remote_base", v).apply();
                    return v;
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            return "";
        }
    }

    public static String getBase(Context c) {
        return c == null ? "" : base(c);
    }

    public static String installId(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String old = sp.getString("id", "");
            if (old != null && old.length() >= 16) return old;
            String salt = Long.toHexString(System.nanoTime()) + Integer.toHexString(c.hashCode());
            String aid = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (aid == null) aid = "unknown";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest((aid + "|" + salt + "|ik").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format(Locale.US, "%02x", h[i]));
            String id = sb.toString();
            sp.edit().putString("id", id).apply();
            return id;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static void ping(Context c) {
        ping(c, lastTool(c));
    }

    public static void ping(Context c, String tool) {
        if (c == null || !isEnabled(c)) return;
        final String b = base(c);
        final Context app = c.getApplicationContext();
        try {
            SharedPreferences sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            if (now - sp.getLong("lastPing", 0) < PING_GAP) return;
            sp.edit().putLong("lastPing", now).putString("lastTool", tool == null ? "" : tool).apply();
        } catch (Throwable ignored) {}
        final String id = installId(app);
        final String v = version(app);
        final String t = tool == null ? "" : tool;
        new Thread(() -> {
            String target = b.startsWith("http") ? b : resolveBaseBlocking(app);
            if (!target.isEmpty()) post(target + "/api/ping", id, v, t);
        }, "ik-telemetry-ping").start();
    }

    public static void event(Context c, String tool, String ev) {
        if (c == null || !isEnabled(c)) return;
        final String b = base(c);
        final Context app = c.getApplicationContext();
        final String id = installId(app);
        final String v = version(app);
        final String t = tool == null ? "" : tool;
        final String e = "close".equals(ev) ? "close" : "open";
        try {
            app.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString("lastTool", t).apply();
        } catch (Throwable ignored) {}
        new Thread(() -> {
            String target = b.startsWith("http") ? b : resolveBaseBlocking(app);
            if (!target.isEmpty()) post(target + "/api/event", id, v, t, e);
        }, "ik-telemetry-event").start();
    }

    public static String lastTool(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString("lastTool", "");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String version(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v == null ? "?" : v;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void post(String url, String id, String v, String tool) {
        post(url, id, v, tool, "open");
    }

    private static void post(String url, String id, String v, String tool, String ev) {
        HttpURLConnection conn = null;
        try {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("v", v);
            o.put("tool", tool);
            o.put("ev", ev);
            o.put("model", Build.BRAND + " " + Build.MODEL);
            byte[] body = o.toString().getBytes(StandardCharsets.UTF_8);
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            conn.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
