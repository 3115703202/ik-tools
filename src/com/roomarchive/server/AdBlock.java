package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 内置浏览器广告拦截：按域名后缀 + 路径片段命中，直接返回空响应，不经过网络。
 *
 * v5.0.58：规则改为 assets JSON（可随版本更新）、统计落盘、支持白名单与自定义规则。
 * v5.5.66：接入 4 套开源域名规则（约 22.6 万个唯一域名），改成 64 位哈希 + 二分匹配，
 *           支持逐列表开关。域名规则不再以字符串常驻内存，低配机也不会因规则表膨胀而卡死。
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

    private static final long[] EMPTY_LONG = new long[0];
    private static final List<ListDef> LISTS = new ArrayList<>();
    private static long[] BLOCK = EMPTY_LONG;
    private static long[] ALLOW = EMPTY_LONG;
    private static int activeLists = 0;

    private static volatile boolean loaded = false;
    private static String version = "1";
    private static String updated = "";

    private static int total = 0;
    private static int today = 0;
    private static String dayKey = "";
    private static boolean dirty = false;

    private AdBlock() {}

    /** 一条可独立开关的规则列表。 */
    static final class ListDef {
        final String id;
        final String name;
        final String desc;
        final String license;
        final String source;
        final String homepage;
        final int count;
        final int allowCount;
        final boolean defaultOn;
        boolean enabled;

        ListDef(String id, String name, String desc, String license, String source,
                String homepage, int count, int allowCount, boolean defaultOn) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.license = license;
            this.source = source;
            this.homepage = homepage;
            this.count = count;
            this.allowCount = allowCount;
            this.defaultOn = defaultOn;
            this.enabled = defaultOn;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static synchronized void ensure(Context c) {
        if (loaded) return;
        HOSTS.clear(); PATHS.clear(); WHITELIST.clear(); CUSTOM.clear(); RECENT.clear();
        LISTS.clear(); BLOCK = EMPTY_LONG; ALLOW = EMPTY_LONG; activeLists = 0;
        version = "1";
        updated = "";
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

        loadLists(c);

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

    /** 读取 adblock/lists.json 与各列表二进制，合并成一张排序哈希表。 */
    private static void loadLists(Context c) {
        try (InputStream in = c.getAssets().open("adblock/lists.json")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            org.json.JSONObject meta = new org.json.JSONObject(bo.toString("UTF-8"));
            version = meta.optString("version", version);
            updated = meta.optString("updated", updated);
            org.json.JSONArray arr = meta.optJSONArray("lists");
            if (arr == null) return;

            String savedIds = sp(c).getString("lists", null);
            Set<String> enabledIds = savedIds == null ? null : splitIds(savedIds);

            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                ListDef def = new ListDef(
                        o.optString("id"), o.optString("name"), o.optString("desc"),
                        o.optString("license"), o.optString("source"), o.optString("homepage"),
                        o.optInt("count", 0), o.optInt("allow", 0), o.optBoolean("default", true));
                def.enabled = enabledIds == null ? def.defaultOn : enabledIds.contains(def.id);
                LISTS.add(def);
            }

            long[][] blocks = new long[LISTS.size()][];
            long[][] allows = new long[LISTS.size()][];
            for (int i = 0; i < LISTS.size(); i++) {
                ListDef d = LISTS.get(i);
                if (!d.enabled) { blocks[i] = EMPTY_LONG; allows[i] = EMPTY_LONG; continue; }
                long[][] data = readList(c, d.id);
                blocks[i] = data[0];
                allows[i] = data[1];
                activeLists++;
            }

            // 把旧版 adblock_rules.json 的 223 个域名也并入总表，避免升级后反而少规则
            long[] legacy = new long[HOSTS.size()];
            int li = 0;
            for (String h : HOSTS) legacy[li++] = hash(h);
            BLOCK = merge(blocks, legacy);
            ALLOW = merge(allows, EMPTY_LONG);
        } catch (Throwable ignored) {
            // lists.json 缺失或损坏时，继续用旧版 249 条规则
            LISTS.clear();
            BLOCK = EMPTY_LONG;
            ALLOW = EMPTY_LONG;
            activeLists = 0;
        }
    }

    private static long[][] readList(Context c, String id) throws Exception {
        try (InputStream in = c.getAssets().open("adblock/" + id + ".bin")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            byte[] raw = bo.toByteArray();
            if (raw.length < 12 || raw[0] != 'I' || raw[1] != 'K' || raw[2] != 'A' || raw[3] != 'B')
                throw new Exception("bad adblock list " + id);
            ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
            int blockCount = bb.getInt(4);
            int allowCount = bb.getInt(8);
            if (blockCount < 0 || allowCount < 0 || blockCount > 5000000 || allowCount > 5000000)
                throw new Exception("bad adblock count " + id);
            if (raw.length != 12 + 8L * (blockCount + allowCount)) throw new Exception("bad adblock size " + id);
            long[] blocks = new long[blockCount];
            long[] allows = new long[allowCount];
            bb.position(12);
            for (int i = 0; i < blockCount; i++) blocks[i] = bb.getLong();
            for (int i = 0; i < allowCount; i++) allows[i] = bb.getLong();
            return new long[][]{blocks, allows};
        }
    }

    private static long[] merge(long[][] blocks, long[] extra) {
        int total = extra.length;
        for (long[] b : blocks) total += b.length;
        long[] all = new long[total];
        int p = 0;
        for (long[] b : blocks) {
            System.arraycopy(b, 0, all, p, b.length);
            p += b.length;
        }
        System.arraycopy(extra, 0, all, p, extra.length);
        Arrays.sort(all);
        int u = 0;
        for (int i = 0; i < all.length; i++) {
            if (u == 0 || all[i] != all[u - 1]) all[u++] = all[i];
        }
        return u == all.length ? all : Arrays.copyOf(all, u);
    }

    private static Set<String> splitIds(String s) {
        Set<String> out = new LinkedHashSet<>();
        if (s == null) return out;
        for (String x : s.split(",")) {
            String t = x.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static String joinIds(Set<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String s : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }

    /** 与构建脚本 build_rules.py 完全一致的 FNV-1a 64 + Murmur3 finalizer。 */
    private static long hash(String s) {
        long h = 0xCBF29CE484222325L;
        byte[] bytes;
        try { bytes = s.getBytes("UTF-8"); }
        catch (Throwable t) { bytes = s.getBytes(); }
        for (byte b : bytes) {
            h ^= (b & 0xFF);
            h *= 0x100000001B3L;
        }
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    private static boolean has(long[] table, long key) {
        int lo = 0, hi = table.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long v = table[mid];
            if (v < key) lo = mid + 1;
            else if (v > key) hi = mid - 1;
            else return true;
        }
        return false;
    }

    /** 对 host 及其每一级父域名做匹配；父域名命中同样算拦截。 */
    private static boolean hashHit(long[] table, String host) {
        if (table.length == 0 || host == null) return false;
        String h = host;
        while (h != null && !h.isEmpty()) {
            if (has(table, hash(h))) return true;
            int dot = h.indexOf('.');
            if (dot < 0) break;
            h = h.substring(dot + 1);
        }
        return false;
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
                        if (HOSTS.contains(h) || CNAME.contains(h) || hashHit(BLOCK, h)) {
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

    static int ruleCount(Context c) { ensure(c); return BLOCK.length + CUSTOM.size() + PATHS.size(); }

    static int domainCount(Context c) { ensure(c); return BLOCK.length; }

    static int activeListCount(Context c) { ensure(c); return activeLists; }

    static List<ListDef> lists(Context c) { ensure(c); return new ArrayList<>(LISTS); }

    static boolean listEnabled(Context c, String id) {
        ensure(c);
        for (ListDef d : LISTS) if (d.id.equals(id)) return d.enabled;
        return false;
    }

    static void setListEnabled(Context c, String id, boolean enabled) {
        ensure(c);
        Set<String> ids = new LinkedHashSet<>();
        for (ListDef d : LISTS) {
            if (d.id.equals(id)) d.enabled = enabled;
            if (d.enabled) ids.add(d.id);
        }
        sp(c).edit().putString("lists", joinIds(ids)).apply();
        reload();
        dirty = true;
    }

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
            if (blockedHost(host)) return true;

            String path = u.getPath();
            if (path != null) {
                String p = path.toLowerCase(Locale.US);
                for (String seg : PATHS) if (p.contains(seg)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * 只按域名判断，不做 URL/Uri 解析与路径匹配。
     * 全局 VPN 的 DNS 查询每个包都会走这里，避免高频 Uri.parse 拖慢解析。
     */
    static boolean blockedHost(String host) {
        if (host == null) return false;
        try {
            host = host.trim().toLowerCase(Locale.US);
            if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            if (host.isEmpty()) return false;
            if (isWhitelisted(host)) return false;
            if (CNAME.contains(host)) return true;

            // 列表里的全局例外优先：@@||ad.azure.com^ 这类不能误拦
            if (hashHit(ALLOW, host)) return false;

            // 域名：逐级后缀匹配，a.b.doubleclick.net 也命中
            String h = host;
            while (h != null && h.contains(".")) {
                if (HOSTS.contains(h)) return true;
                h = h.substring(h.indexOf('.') + 1);
            }
            return hashHit(BLOCK, host);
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
