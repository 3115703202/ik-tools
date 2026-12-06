package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 内置浏览器广告拦截：按域名后缀 + 路径片段命中，直接返回空响应，不经过网络。
 * v5.0.58：规则改为 assets JSON（可随版本更新）、统计落盘、支持白名单与自定义规则。
 */
public final class AdBlock {

    private static final String PREF = "ik_adblock";
    private static final Set<String> HOSTS = new HashSet<>();
    private static final List<String> PATHS = new ArrayList<>();
    private static final Set<String> WHITELIST = new HashSet<>();
    private static final Set<String> CUSTOM = new HashSet<>();
    private static final List<String> RECENT = new ArrayList<>();
    // v5.0.59：CNAME 伪装 / 按站点统计 / 省流估算
    private static final Set<String> CNAME = new HashSet<>();
    private static final Map<String, Integer> SITES = new LinkedHashMap<>();
    private static long saved = 0;
    private static final ExecutorService DNS = Executors.newSingleThreadExecutor();

    private static volatile boolean loaded = false;
    private static String version = "1";
    private static String updated = "";

    private static int total = 0;
    private static int today = 0;
    private static String dayKey = "";
    private static boolean dirty = false;

    private AdBlock() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static synchronized void ensure(Context c) {
        if (loaded) return;
        HOSTS.clear(); PATHS.clear(); WHITELIST.clear(); CUSTOM.clear(); RECENT.clear();
        try (InputStream in = c.getAssets().open("adblock_rules.json")) {
            byte[] buf = new byte[in.available()];
            int n = in.read(buf);
            String txt = new String(buf, 0, Math.max(0, n), "UTF-8");
            org.json.JSONObject o = new org.json.JSONObject(txt);
            version = o.optString("version", "1");
            updated = o.optString("updated", "");
            org.json.JSONArray hs = o.optJSONArray("hosts");
            if (hs != null) for (int i = 0; i < hs.length(); i++) HOSTS.add(hs.optString(i).toLowerCase(Locale.US));
            org.json.JSONArray ps = o.optJSONArray("paths");
            if (ps != null) for (int i = 0; i < ps.length(); i++) PATHS.add(ps.optString(i).toLowerCase(Locale.US));
        } catch (Throwable ignored) {
            // 资源缺失时退回最小集合，保证功能不空转
            HOSTS.add("doubleclick.net");
            HOSTS.add("googlesyndication.com");
        }

        // 远端规则缓存（规则热更）：同格式 JSON，覆盖式合并
        try {
            java.io.File rf = new java.io.File(c.getApplicationContext().getFilesDir(), "adblock_remote.json");
            if (rf.exists()) {
                byte[] raw = new byte[(int) rf.length()];
                try (java.io.FileInputStream fin = new java.io.FileInputStream(rf)) {
                    int off = 0, rr;
                    while (off < raw.length && (rr = fin.read(raw, off, raw.length - off)) > 0) off += rr;
                }
                org.json.JSONObject o = new org.json.JSONObject(new String(raw, "UTF-8"));
                String rv = o.optString("version", "0");
                version = version + "+r" + rv;
                org.json.JSONArray hs = o.optJSONArray("hosts");
                if (hs != null) for (int i = 0; i < hs.length(); i++) {
                    String h = hs.optString(i).toLowerCase(Locale.US).trim();
                    if (!h.isEmpty()) HOSTS.add(h);
                }
                org.json.JSONArray ps = o.optJSONArray("paths");
                if (ps != null) for (int i = 0; i < ps.length(); i++) {
                    String pa = ps.optString(i).toLowerCase(Locale.US).trim();
                    if (!pa.isEmpty()) PATHS.add(pa);
                }
            }
        } catch (Throwable ignored) {}

        SharedPreferences p = sp(c);
        total = p.getInt("total", 0);
        today = p.getInt("today", 0);
        dayKey = p.getString("day", "");
        String todayKey = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (!todayKey.equals(dayKey)) { today = 0; dayKey = todayKey; }

        for (String s : split(p.getString("wl", ""))) WHITELIST.add(s);
        for (String s : split(p.getString("custom", ""))) {
            CUSTOM.add(s);
            HOSTS.add(s);
        }
        for (String s : split(p.getString("recent", ""))) {
            if (!s.isEmpty()) RECENT.add(s);
        }
        for (String s : split(p.getString("cname", ""))) if (!s.isEmpty()) CNAME.add(s);
        for (String s : split(p.getString("sites", ""))) {
            int i = s.lastIndexOf(':');
            if (i > 0) {
                try { SITES.put(s.substring(0, i), Integer.parseInt(s.substring(i + 1))); } catch (Throwable ignored) {}
            }
        }
        saved = p.getLong("saved", 0);
        loaded = true;
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String x : s.split("\n")) {
            String t = x.trim().toLowerCase(Locale.US);
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static String join(Iterable<String> it) {
        StringBuilder sb = new StringBuilder();
        for (String s : it) {
            if (s == null || s.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }

    static boolean on(Context c) { return sp(c).getBoolean("on", true); }

    static void setOn(Context c, boolean v) { sp(c).edit().putBoolean("on", v).apply(); }

    static void hit(Context c, String host) {
        hit(c, host, null, null);
    }

    /** pageHost 用于「按站点 Top」，path 用于省流估算 */
    static void hit(Context c, String host, String pageHost, String path) {
        ensure(c);
        total++;
        today++;
        dirty = true;
        if (host != null) {
            RECENT.add(0, host);
            while (RECENT.size() > 20) RECENT.remove(RECENT.size() - 1);
        }
        String site = siteOf(pageHost);
        if (site != null) {
            Integer n = SITES.get(site);
            SITES.put(site, n == null ? 1 : n + 1);
            while (SITES.size() > 40) {
                String first = SITES.keySet().iterator().next();
                SITES.remove(first);
            }
        }
        saved += estimateBytes(path);
    }

    private static String siteOf(String url) {
        if (url == null) return null;
        try {
            String h = android.net.Uri.parse(url).getHost();
            if (h == null) return null;
            h = h.toLowerCase(Locale.US);
            if (h.startsWith("www.")) h = h.substring(4);
            return h;
        } catch (Throwable t) { return null; }
    }

    private static long estimateBytes(String path) {
        String p = path == null ? "" : path.toLowerCase(Locale.US);
        if (p.endsWith(".png") || p.endsWith(".jpg") || p.endsWith(".jpeg")
                || p.endsWith(".gif") || p.endsWith(".webp")) return 62 * 1024L;
        if (p.endsWith(".js")) return 48 * 1024L;
        if (p.endsWith(".css")) return 12 * 1024L;
        if (p.endsWith(".mp4") || p.endsWith(".m3u8")) return 900 * 1024L;
        return 9 * 1024L;
    }

    static long savedBytes(Context c) { ensure(c); return saved; }

    static int cnameCount(Context c) { ensure(c); return CNAME.size(); }

    static String savedText(Context c) {
        long b = savedBytes(c);
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024f);
        return String.format(Locale.US, "%.2f MB", b / 1048576f);
    }

    static List<String> topSites(Context c) {
        ensure(c);
        List<Map.Entry<String, Integer>> es = new ArrayList<>(SITES.entrySet());
        es.sort((a, b) -> b.getValue() - a.getValue());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(8, es.size()); i++) {
            out.add(es.get(i).getKey() + " · " + es.get(i).getValue());
        }
        return out;
    }

    static void addCname(Context c, String host) {
        ensure(c);
        if (host == null) return;
        String t = host.trim().toLowerCase(Locale.US);
        if (t.isEmpty() || CNAME.contains(t)) return;
        CNAME.add(t);
        dirty = true;
    }

    /** 异步查 CNAME：一级域名伪装成自己的域名时，看它实际指向哪 */
    static void probeCname(final Context c, final String host) {
        if (host == null || host.isEmpty()) return;
        ensure(c);
        if (CNAME.contains(host)) return;
        try {
            DNS.execute(() -> {
                try {
                    java.net.InetAddress addr = java.net.InetAddress.getByName(host);
                    String canon = addr.getCanonicalHostName();
                    if (canon == null) return;
                    canon = canon.toLowerCase(Locale.US);
                    if (canon.equals(host)) return;
                    String h = canon;
                    while (h != null && h.contains(".")) {
                        if (HOSTS.contains(h) || CNAME.contains(h)) {
                            addCname(c, host);
                            flush(c);
                            return;
                        }
                        h = h.substring(h.indexOf('.') + 1);
                    }
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    static int hits(Context c) { ensure(c); return total; }

    static int todayHits(Context c) { ensure(c); return today; }

    static List<String> recent(Context c) { ensure(c); return new ArrayList<>(RECENT); }

    static String version(Context c) { ensure(c); return version; }

    static String updated(Context c) { ensure(c); return updated; }

    /** 规则热更后强制重新加载，不需要重启 App */
    static synchronized void reload() { loaded = false; }

    static int ruleCount(Context c) { ensure(c); return HOSTS.size() + PATHS.size(); }

    static Set<String> whitelist(Context c) { ensure(c); return new HashSet<>(WHITELIST); }

    static void setWhitelist(Context c, Set<String> wl) {
        ensure(c);
        WHITELIST.clear();
        for (String s : wl) {
            String t = s.trim().toLowerCase(Locale.US);
            if (!t.isEmpty()) WHITELIST.add(t);
        }
        flush(c);
    }

    static Set<String> custom(Context c) { ensure(c); return new HashSet<>(CUSTOM); }

    static void addCustom(Context c, String host) {
        ensure(c);
        String t = host == null ? "" : host.trim().toLowerCase(Locale.US);
        if (t.isEmpty()) return;
        CUSTOM.add(t);
        HOSTS.add(t);
        flush(c);
    }

    static void removeCustom(Context c, String host) {
        ensure(c);
        CUSTOM.remove(host);
        HOSTS.remove(host);
        flush(c);
    }

    static void flush(Context c) {
        if (!loaded) return;
        sp(c).edit()
                .putInt("total", total)
                .putInt("today", today)
                .putString("day", dayKey)
                .putString("wl", join(WHITELIST))
                .putString("custom", join(CUSTOM))
                .putString("recent", join(RECENT))
                .putString("cname", join(CNAME))
                .putString("sites", joinSites())
                .putLong("saved", saved)
                .apply();
        dirty = false;
    }

    static boolean blocked(String url) {
        if (url == null) return false;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.US);
            if (isWhitelisted(host)) return false;
            if (CNAME.contains(host)) return true;

            // 域名：逐级后缀匹配，a.b.doubleclick.net 也命中
            String h = host;
            while (h != null && h.contains(".")) {
                if (HOSTS.contains(h)) return true;
                h = h.substring(h.indexOf('.') + 1);
            }
            String path = u.getPath();
            if (path != null) {
                String p = path.toLowerCase(Locale.US);
                for (String seg : PATHS) if (p.contains(seg)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isWhitelisted(String host) {
        String h = host;
        while (h != null && h.contains(".")) {
            if (WHITELIST.contains(h)) return true;
            h = h.substring(h.indexOf('.') + 1);
        }
        return false;
    }

    private static String joinSites() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : SITES.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey()).append(':').append(e.getValue());
        }
        return sb.toString();
    }

    static boolean hasDirty() { return dirty; }

    static boolean cosmeticOn(Context c) { return sp(c).getBoolean("cosmetic", true); }

    static void setCosmetic(Context c, boolean v) { sp(c).edit().putBoolean("cosmetic", v).apply(); }

    /** 页面“清空计数”用：内存与磁盘一起归零 */
    static void resetForUi(Context c) {
        ensure(c);
        total = 0;
        today = 0;
        RECENT.clear();
        SITES.clear();
        saved = 0;
        dirty = true;
        flush(c);
    }

    static String hostOf(String url) {
        try { return android.net.Uri.parse(url).getHost(); } catch (Throwable t) { return null; }
    }
}
