package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * 卡密存储与状态。
 *
 * 存的是「卡密原文」而不是解析结果：每次要用都重新验签，
 * 这样别人改了本地文件把 expire 改成 2099 也没用 —— 签名对不上直接失效。
 * 在线兜底（sync）只是把「服务器认为作废/过期」的结论带回来，不取代离线验签。
 */
public final class LicenseStore {

    private static final String SP = "ik_license";
    private static final String K_CARDS = "cards";
    private static final String K_ENFORCE = "enforce";
    private static final String K_SERVER = "server";
    private static final String K_LAST_SYNC = "lastSync";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private LicenseStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    // ---------------- 卡列表 ----------------

    private static JSONArray raw(Context c) {
        try {
            String s = sp(c).getString(K_CARDS, "[]");
            return new JSONArray(s == null || s.isEmpty() ? "[]" : s);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    private static void save(Context c, JSONArray arr) {
        sp(c).edit().putString(K_CARDS, arr.toString()).apply();
        invalidateCache();
    }

    /** 所有卡（含已过期 / 验签失败的，界面上要能把「这张卡坏了」说清楚）。 */
    public static List<License.Info> all(Context c) {
        List<License.Info> out = new ArrayList<>();
        JSONArray arr = raw(c);
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String code = o.optString("code", "");
                if (code.isEmpty()) continue;
                License.Info info = License.parse(code);
                info.code = code;
                out.add(info);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    /** 这台机器上一次校验失败、被服务器判作废的卡密。 */
    public static java.util.Set<String> revoked(Context c) {
        java.util.HashSet<String> set = new java.util.HashSet<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("revoked", "[]"));
            for (int i = 0; i < arr.length(); i++) set.add(arr.optString(i));
        } catch (Throwable ignored) {}
        return set;
    }

    private static void markRevoked(Context c, String code, boolean bad) {
        try {
            java.util.Set<String> set = revoked(c);
            if (bad) set.add(code); else set.remove(code);
            JSONArray arr = new JSONArray();
            for (String s : set) arr.put(s);
            sp(c).edit().putString("revoked", arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    // ---------------- 激活 / 移除 ----------------

    /** 激活一张卡：验签 + 判期 + 存下来。失败抛 License.Err。 */
    public static License.Info activate(Context c, String code) throws License.Err {
        License.Info info = License.verify(code, "");
        String norm = info.code;
        JSONArray arr = raw(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && norm.equalsIgnoreCase(o.optString("code", ""))) {
                // 已经激活过：刷新时间，不重复存
                return info;
            }
        }
        try {
            JSONObject o = new JSONObject();
            o.put("code", norm);
            o.put("addedAt", System.currentTimeMillis());
            o.put("device", deviceId(c));
            arr.put(o);
            save(c, arr);
        } catch (Throwable ignored) {}
        return info;
    }

    public static void remove(Context c, String code) {
        invalidateCache();
        JSONArray arr = raw(c);
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (o.optString("code", "").equalsIgnoreCase(code)) continue;
            next.put(o);
        }
        save(c, next);
        markRevoked(c, code, false);
    }

    // ---------------- 查询 ----------------

    /**
     * 某个插件（plugin 为空表示本体）现在能不能用。
     * 规则：插件专属卡优先，本体卡也能开插件；同优先级取到期最晚的。
     */
    public static License.Info activeFor(Context c, String plugin) {
        License.Info best = null;
        java.util.Set<String> bad = revoked(c);
        int now = License.dayOf(System.currentTimeMillis());
        for (License.Info info : all(c)) {
            if (bad.contains(info.code)) continue;
            if (!info.permanent && now > info.expire) continue;
            boolean usable = (plugin == null || plugin.isEmpty())
                    ? info.kind == License.KIND_BODY
                    : (info.kind == License.KIND_BODY
                        || (info.kind == License.KIND_PLUGIN && plugin.equals(info.plugin)));
            if (!usable) continue;
            if (best == null) { best = info; continue; }
            int bestEnd = best.permanent ? Integer.MAX_VALUE : best.expire;
            int thisEnd = info.permanent ? Integer.MAX_VALUE : info.expire;
            // 插件专属优先（同类里要比本体卡更「专」）
            boolean thisSpecial = info.kind == License.KIND_PLUGIN;
            boolean bestSpecial = best.kind == License.KIND_PLUGIN;
            if (thisSpecial && !bestSpecial) { best = info; continue; }
            if (thisSpecial == bestSpecial && thisEnd > bestEnd) best = info;
        }
        if (best != null) best.left = best.permanent ? 0 : Math.max(0, best.expire - now);
        return best;
    }

    // 5.6.73：冷启动时 SplashActivity 和 MainActivity 会各判一次「有没有可用本体卡」，
    // 每次都要把整张卡列表 JSON 解析一遍（含验签）。加一层 4 秒的进程内缓存，
    // 激活/删除卡时立刻失效，判定结果不会滞后。
    private static volatile long bodyAt = 0;
    private static volatile boolean bodyOk = false;

    /** 卡列表或被吊销表一变就调它，让缓存立刻失效。 */
    public static void invalidateCache() {
        bodyAt = 0;
    }

    public static boolean isActive(Context c, String plugin) {
        if (plugin == null || plugin.isEmpty()) {
            long now = System.currentTimeMillis();
            if (bodyAt != 0 && now - bodyAt < 4000) return bodyOk;
            boolean r = activeFor(c, plugin) != null;
            bodyOk = r;
            bodyAt = now;
            return r;
        }
        return activeFor(c, plugin) != null;
    }

    /** 一句话状态，给「我的」页和插件启动提示用。 */
    public static String word(Context c, String plugin) {
        License.Info i = activeFor(c, plugin);
        if (i == null) return I18n.t("未激活");
        if (i.permanent) return I18n.t("已激活 · 永久");
        return String.format(I18n.t("已激活 · 剩 %d 天"), i.left);
    }

    // ---------------- 开关：默认不锁任何功能 ----------------

    /**
     * 是否真的用卡密拦功能。默认关。
     * 为什么要这个开关：卡密是后加的能力，直接拦会把这台已经在用的机器锁在外面；
     * 先在开发者后台里手动打开，确认发卡端和客户端对得上，再正式启用。
     */
    public static boolean enforce(Context c) {
        // 5.6.70：默认改成开。卡密现在是进 App 的硬闸（见 LicenseActivity.needsGate），
        // 这个开关留着只是给「功能级」拦截用，默认与闸门一致，别再一个开一个关。
        return sp(c).getBoolean(K_ENFORCE, true);
    }

    public static void setEnforce(Context c, boolean on) {
        sp(c).edit().putBoolean(K_ENFORCE, on).apply();
    }

    /**
     * 5.6.70：开发者逃生口。卡密成了硬闸以后，万一发卡端和客户端对不上、
     * 或者开发机自己没卡，就会连 App 都进不去。这里记一个到期时间戳，
     * 只有「我的 → 开发者入口」里那套口令校验通过才会写，普通人拿不到。
     */
    public static long bypassUntil(Context c) {
        return sp(c).getLong("bypass_until", 0);
    }

    public static void setBypass(Context c, long ms) {
        sp(c).edit().putLong("bypass_until", System.currentTimeMillis() + Math.max(60000L, ms)).apply();
    }

    public static void clearBypass(Context c) {
        sp(c).edit().remove("bypass_until").apply();
    }

    public static String serverUrl(Context c) {
        return sp(c).getString(K_SERVER, "");
    }

    public static void setServerUrl(Context c, String url) {
        sp(c).edit().putString(K_SERVER, url == null ? "" : url.trim()).apply();
    }

    public static long lastSync(Context c) {
        return sp(c).getLong(K_LAST_SYNC, 0);
    }

    public static String deviceId(Context c) {
        try {
            String s = sp(c).getString("device", "");
            if (s != null && !s.isEmpty()) return s;
            String id = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            sp(c).edit().putString("device", id).apply();
            return id;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    // ---------------- 在线兜底 ----------------

    /**
     * 联网向发卡端核对一次：服务器回「作废」就本地也停用，回「有效」就刷新时间。
     * 服务器没配、断网、超时都只是跳过，绝不因为联不上就把用户的卡废掉。
     */
    public static String sync(Context c) {
        String base = serverUrl(c);
        if (base == null || base.isEmpty()) return I18n.t("没配服务器地址，只做离线校验");
        List<License.Info> cards = all(c);
        if (cards.isEmpty()) return I18n.t("还没有激活任何卡密");
        int ok = 0, bad = 0;
        String firstErr = null;
        for (License.Info info : cards) {
            HttpURLConnection conn = null;
            try {
                URL u = new URL(base.replaceAll("/+$", "") + "/api/verify");
                conn = (HttpURLConnection) u.openConnection();
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(5000);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                JSONObject req = new JSONObject();
                req.put("code", info.code);
                req.put("device", deviceId(c));
                req.put("plugin", info.plugin);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(req.toString().getBytes(UTF8));
                }
                int code = conn.getResponseCode();
                if (code != 200) { bad++; if (firstErr == null) firstErr = "HTTP " + code; continue; }
                java.io.InputStream in = conn.getInputStream();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                JSONObject resp = new JSONObject(new String(bos.toByteArray(), UTF8));
                boolean valid = resp.optBoolean("valid", false);
                if (valid) {
                    markRevoked(c, info.code, false);
                    ok++;
                } else {
                    markRevoked(c, info.code, true);
                    bad++;
                    if (firstErr == null) firstErr = resp.optString("reason", I18n.t("服务器说这张卡不可用"));
                }
            } catch (Throwable t) {
                if (firstErr == null) firstErr = t.getClass().getSimpleName();
                bad++;
            } finally {
                if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
        sp(c).edit().putLong(K_LAST_SYNC, System.currentTimeMillis()).apply();
        if (ok > 0 && bad == 0) {
            return String.format(I18n.t("已向服务器核对 %d 张卡，全部有效"), ok);
        }
        if (ok > 0) {
            return String.format(I18n.t("核对完成：%d 张有效，%d 张有问题（%s）"), ok, bad,
                    firstErr == null ? "?" : firstErr);
        }
        return String.format(I18n.t("核对没成功：%s"), firstErr == null ? I18n.t("未知原因") : firstErr)
                + "\n" + I18n.t("离线校验照常可用，不影响已激活的功能。");
    }
}
