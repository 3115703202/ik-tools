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
    /** 云端地址缓存 10 分钟：换服务器后老用户最多 10 分钟自动跟过去，不会一直打旧机器。 */
    private static final long BASE_TTL = 10 * 60 * 1000L;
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
                    .putString("base", v)
                    .putLong("base_ts", System.currentTimeMillis())
                    .apply();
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
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        synchronized (BASE_LOCK) {
            long now = System.currentTimeMillis();
            // 显式设置的地址只信任 10 分钟；旧版本留下的 Sealos 地址会自动过期，
            // 不会再让老用户一直上报到已经下线的服务器。
            String explicit = sp.getString("base", "");
            long explicitTs = sp.getLong("base_ts", 0L);
            if (isHttp(explicit) && explicitTs > 0 && now - explicitTs < BASE_TTL) {
                return explicit;
            }
            String cached = sp.getString("remote_base", "");
            long cachedTs = sp.getLong("remote_base_ts", 0L);
            if (isHttp(cached) && cachedTs > 0 && now - cachedTs < BASE_TTL) {
                return cached;
            }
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
                if (isHttp(v)) {
                    sp.edit()
                            .putString("remote_base", v)
                            .putLong("remote_base_ts", now)
                            .apply();
                    return v;
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            // 云端暂时拉不到时，退回上一次可用地址，别直接断掉统计。
            if (isHttp(explicit)) return explicit;
            if (isHttp(cached)) return cached;
            return "";
        }
    }

    private static boolean isHttp(String v) {
        return v != null && v.startsWith("http");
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
            String target = resolveBaseBlocking(app);
            if (!target.isEmpty()) post(app, target + "/api/ping", id, v, t, "open");
        }, "ik-telemetry-ping").start();
    }

    public static void event(Context c, String tool, String ev) {
        if (c == null || !isEnabled(c)) return;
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
            String target = resolveBaseBlocking(app);
            if (!target.isEmpty()) post(app, target + "/api/event", id, v, t, e);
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

    // ---------------- 5.6.73：服务器停摆时的退避 ----------------
    //
    // 私有云这台机器这段时间一直 503（容器活着、平台接入层不通），但 App 每次开工具还是照常
    // POST 一次心跳，一次 6 秒超时，白等还费电。改成一个失败就退避：
    // 连续失败 1 次等 30 秒、2 次 1 分钟……最多 30 分钟；成功一次立刻清零。

    private static final String K_BO_UNTIL = "bo_until";
    private static final String K_BO_STREAK = "bo_streak";

    private static boolean backedOff(Context c) {
        try {
            return System.currentTimeMillis() <
                    c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(K_BO_UNTIL, 0);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void noteResult(Context c, boolean ok) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (ok) {
                if (sp.getInt(K_BO_STREAK, 0) != 0) sp.edit().putInt(K_BO_STREAK, 0).putLong(K_BO_UNTIL, 0).apply();
                return;
            }
            int streak = Math.min(sp.getInt(K_BO_STREAK, 0) + 1, 8);
            long wait = Math.min(30L * 60000L, 15000L << Math.min(streak, 7));
            sp.edit().putInt(K_BO_STREAK, streak)
                    .putLong(K_BO_UNTIL, System.currentTimeMillis() + wait).apply();
        } catch (Throwable ignored) {}
    }

    private static void post(String url, String id, String v, String tool) {
        post(url, id, v, tool, "open");
    }

    private static void post(String url, String id, String v, String tool, String ev) {
        post(null, url, id, v, tool, ev);
    }

    private static void post(Context c, String url, String id, String v, String tool, String ev) {
        if (c != null && backedOff(c)) return;
        HttpURLConnection conn = null;
        boolean ok = false;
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
            int code = conn.getResponseCode();
            ok = code >= 200 && code < 500;
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
            if (c != null) noteResult(c, ok);
        }
    }
}
