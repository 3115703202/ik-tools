package com.roomarchive.server;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 网络抓包 · 数据层（5.6.102 / 662 新增）
 *
 * 两条来源合到一个环形缓冲里：
 *   1) web —— 插件网页 / 内置浏览器里的 fetch、XHR、WebSocket、资源加载（JS 钩子 + JS 桥）
 *   2) vpn —— 整机流量的 HTTP 明文与 HTTPS 连接元数据（本地代理，见 NetProxy / NetCaptureVpnService）
 *
 * 只存内存 + 手动导出 HAR，不落库、不上传。条数与正文都有硬上限，长局也不会吃内存。
 */
public class NetCapture {

    public static final String PREF = "ik_netcap";
    public static final String K_WEB = "on_web";
    public static final String K_VPN = "on_vpn";
    public static final String K_BODY = "keep_body";
    public static final String K_MITM = "mitm_on";
    public static final String K_MITM_SKIP = "mitm_skip";
    public static final String K_MAX = "max_items";
    /** 5.6.113：单条正文上限可调（4KB / 16KB / 64KB） */
    public static final String K_BODYMAX = "body_max";
    /** 5.6.113：抓取规则（只抓关心的 App / 域名 / 方法 / 状态码） */
    public static final String K_RULE = "cap_rule";

    /** 环形缓冲上限（条） */
    public static final int DEF_MAX = 800;
    /** 单条正文最多留多少字符 */
    public static final int BODY_MAX = 4096;
    /** 全部正文加起来的内存预算（字符） */
    public static final int BODY_BUDGET = 4 * 1024 * 1024;

    public static final String SRC_WEB = "web";
    public static final String SRC_VPN = "vpn";

    /** 一条记录 */
    public static class Rec {
        public long id;
        public long ts;
        public String src = SRC_WEB;
        public String kind = "";          // xhr / fetch / ws / res / http / https / dns
        public String method = "";
        public String url = "";
        public String host = "";
        public int status;
        public long ms;
        public long reqSize = -1;
        public long resSize = -1;
        public String reqBody = "";
        public String resBody = "";
        public String err = "";
        public String sni = "";
        public Map<String, String> reqHeaders = new TreeMap<>();
        public Map<String, String> resHeaders = new TreeMap<>();
        public String note = "";          // 备注：比如「明文转发」「隧道已建立」
        public int uid = -1;              // 这条请求由哪个 App 发出（-1 = 查不到；网页抓包记本 App）
        public String pkg = "";           // 包名
        public String appLabel = "";      // 应用名（跟随当前语言）
        public long session;              // 5.6.112：属于第几段抓包（会话分段，便于改版前后对比）

        public boolean failed() {
            boolean noStatus = status == 0 && !"res".equals(kind) && !"ws".equals(kind);
            return !err.isEmpty() || status >= 400 || noStatus;
        }

        public String mime() {
            String ct = resHeaders.get("content-type");
            if (ct == null) ct = resHeaders.get("Content-Type");
            return ct == null ? "" : ct;
        }
    }

    /** 汇总统计 */
    public static class Stats {
        public int total;
        public int web;
        public int vpn;
        public int fail;
        public int slow;
        public long avgMs;
        public int hosts;
        public String topHost = "";
        public int topHostN;
        public int apps;          // 抓到几个应用（整机记录按包名去重）
        public String topApp = "";     // 最频繁的应用名
        public int topAppN;
        public int hook;          // 钩子回执条数（判断网页抓包链路通没通）
        public int decrypted;     // 5.6.109：真解出正文的 HTTPS 条数
    }

    private static final ArrayDeque<Rec> LIST = new ArrayDeque<>();
    private static final AtomicInteger SEQ = new AtomicInteger(0);
    private static long bodyChars = 0;
    private static final List<Runnable> LISTENERS = new ArrayList<>();

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static boolean webOn(Context c) {
        try { return sp(c).getBoolean(K_WEB, false); } catch (Throwable t) { return false; }
    }

    public static boolean vpnOn(Context c) {
        try { return sp(c).getBoolean(K_VPN, false); } catch (Throwable t) { return false; }
    }

    public static void setWebOn(Context c, boolean v) {
        try { sp(c).edit().putBoolean(K_WEB, v).apply(); } catch (Throwable ignored) {}
        if (!v) clear();   // 关掉就清空，别让上一次的旧数据挂着
    }

    public static void setVpnOn(Context c, boolean v) {
        try { sp(c).edit().putBoolean(K_VPN, v).apply(); } catch (Throwable ignored) {}
    }

    /**
     * 5.6.109：「这个域名别再解了」清单。
     *
     * 现实：开着解密去抓一个不信任用户 CA 的 App，它只会连不上——这时候最该做的不是让用户
     * 每次手动关开关，而是第一次撞墙就把域名记下来，之后同域名自动走原隧道。
     * 所以这条清单是自愈用的：握手失败自动进、抓包页可一键清空重试。
     */
    public static java.util.Set<String> mitmSkip(Context c) {
        try {
            java.util.Set<String> got = sp(c).getStringSet(K_MITM_SKIP, null);
            if (got == null) return new java.util.LinkedHashSet<>();
            return new java.util.LinkedHashSet<>(got);
        } catch (Throwable t) {
            return new java.util.LinkedHashSet<>();
        }
    }

    public static boolean mitmSkipHas(Context c, String host) {
        if (host == null || host.isEmpty()) return false;
        try { return mitmSkip(c).contains(host); } catch (Throwable t) { return false; }
    }

    public static void addMitmSkip(Context c, String host) {
        if (host == null || host.isEmpty()) return;
        try {
            java.util.Set<String> set = mitmSkip(c);
            if (set.contains(host) || set.size() > 500) return;
            set.add(host);
            sp(c).edit().putStringSet(K_MITM_SKIP, set).apply();
        } catch (Throwable ignored) {}
    }

    public static void clearMitmSkip(Context c) {
        try { sp(c).edit().remove(K_MITM_SKIP).apply(); } catch (Throwable ignored) {}
    }

    /** 5.6.108：HTTPS 解密开关（老库 8888 端口那条路之外，整机抓包的解密态）。默认关，开了才有 MITM。 */
    public static boolean mitmOn(Context c) {
        try { return sp(c).getBoolean(K_MITM, false); } catch (Throwable t) { return false; }
    }

    public static void setMitmOn(Context c, boolean v) {
        try { sp(c).edit().putBoolean(K_MITM, v).apply(); } catch (Throwable ignored) {}
    }

    public static int bodyMax(Context c) {
        try {
            int v = sp(c).getInt(K_BODYMAX, BODY_MAX);
            if (v <= 0) return BODY_MAX;
            return Math.min(v, 65536);
        } catch (Throwable t) {
            return BODY_MAX;
        }
    }

    public static void setBodyMax(Context c, int v) {
        try { sp(c).edit().putInt(K_BODYMAX, Math.max(1024, Math.min(65536, v))).apply(); } catch (Throwable ignored) {}
    }

    /**
     * 抓取规则：三张表都为空的项表示「不限」，非空项必须命中。
     * 目的是长局里只留关心的流量，别让无关 App 把 800 条挤满。
     */
    public static class Rule {
        public String apps = "";
        public String hosts = "";
        public String methods = "";
        public String codes = "";

        public boolean empty() { return apps.isEmpty() && hosts.isEmpty() && methods.isEmpty() && codes.isEmpty(); }

        public boolean hit(Rec r) {
            if (r == null) return true;
            if (!apps.isEmpty() && !any(apps, (r.pkg == null ? "" : r.pkg) + "|" + (r.appLabel == null ? "" : r.appLabel))) return false;
            if (!hosts.isEmpty() && !any(hosts, r.host == null ? "" : r.host)) return false;
            if (!methods.isEmpty() && !anyExact(methods, r.method)) return false;
            if (!codes.isEmpty() && !codeHit(codes, r.status)) return false;
            return true;
        }

        private static boolean any(String list, String v) {
            String s = v == null ? "" : v.toLowerCase(Locale.US);
            for (String t : list.split("[,，\\s]+")) {
                String x = t.trim().toLowerCase(Locale.US);
                if (!x.isEmpty() && s.contains(x)) return true;
            }
            return false;
        }

        private static boolean anyExact(String list, String v) {
            String s = v == null ? "" : v.trim().toUpperCase(Locale.US);
            for (String t : list.split("[,，\\s]+")) {
                if (t.trim().toUpperCase(Locale.US).equals(s)) return true;
            }
            return false;
        }

        /** 支持 200 / 2xx / 200-299 ，逗号分隔 */
        static boolean codeHit(String list, int code) {
            if (code <= 0) return false;
            for (String t0 : list.split("[,，\\s]+")) {
                String t = t0.trim().toLowerCase(Locale.US);
                if (t.isEmpty()) continue;
                try {
                    if (t.length() == 3 && t.endsWith("xx")) {
                        if (code / 100 == t.charAt(0) - '0') return true;
                    } else {
                        int d = t.indexOf('-');
                        if (d > 0) {
                            int a = Integer.parseInt(t.substring(0, d).trim());
                            int b = Integer.parseInt(t.substring(d + 1).trim());
                            if (code >= a && code <= b) return true;
                        } else if (Integer.parseInt(t) == code) {
                            return true;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            return false;
        }

        public String text() {
            if (empty()) return "不限（全部流量）";
            StringBuilder sb = new StringBuilder();
            if (!apps.isEmpty()) sb.append("App ").append(apps).append(" · ");
            if (!hosts.isEmpty()) sb.append("域名 ").append(hosts).append(" · ");
            if (!methods.isEmpty()) sb.append("方法 ").append(methods).append(" · ");
            if (!codes.isEmpty()) sb.append("状态 ").append(codes);
            String s = sb.toString();
            return s.endsWith(" · ") ? s.substring(0, s.length() - 3) : s;
        }
    }

    private static Rule RCACHE = null;

    /** 5.6.115：被规则挡掉的累计条数（挡住也要让用户看得见，不然以为抓不到了） */
    private static final java.util.concurrent.atomic.AtomicInteger BLOCKED =
            new java.util.concurrent.atomic.AtomicInteger();
    /** 临时放行：开了之后规则不生效，方便「先看看全量再回去设规则」 */
    private static volatile boolean bypass;

    public static int blockedCount() { return BLOCKED.get(); }

    public static void clearBlocked() { BLOCKED.set(0); }

    public static boolean ruleBypass() { return bypass; }

    public static void setRuleBypass(boolean on) { bypass = on; }

    public static Rule rule(Context c) {
        Rule r = RCACHE;
        if (r != null) return r;
        r = new Rule();
        try {
            String j = sp(c).getString(K_RULE, "");
            if (j != null && !j.isEmpty()) {
                JSONObject o = new JSONObject(j);
                r.apps = o.optString("apps", "");
                r.hosts = o.optString("hosts", "");
                r.methods = o.optString("methods", "");
                r.codes = o.optString("codes", "");
            }
        } catch (Throwable ignored) {}
        RCACHE = r;
        return r;
    }

    public static void setRule(Context c, Rule r) {
        try {
            JSONObject o = new JSONObject();
            o.put("apps", r.apps == null ? "" : r.apps.trim());
            o.put("hosts", r.hosts == null ? "" : r.hosts.trim());
            o.put("methods", r.methods == null ? "" : r.methods.trim());
            o.put("codes", r.codes == null ? "" : r.codes.trim());
            sp(c).edit().putString(K_RULE, o.toString()).apply();
        } catch (Throwable ignored) {}
        RCACHE = r;
    }

    public static boolean keepBody(Context c) {
        try { return sp(c).getBoolean(K_BODY, true); } catch (Throwable t) { return true; }
    }

    public static void setKeepBody(Context c, boolean v) {
        try { sp(c).edit().putBoolean(K_BODY, v).apply(); } catch (Throwable ignored) {}
    }

    public static int maxItems(Context c) {
        try { return sp(c).getInt(K_MAX, DEF_MAX); } catch (Throwable t) { return DEF_MAX; }
    }

    public static void addListener(Runnable r) {
        if (r != null && !LISTENERS.contains(r)) LISTENERS.add(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    private static void fire() {
        final List<Runnable> copy = new ArrayList<>(LISTENERS);
        if (copy.isEmpty()) return;
        MAIN.post(() -> {
            for (Runnable r : copy) {
                try { r.run(); } catch (Throwable ignored) {}
            }
        });
    }

    public static final String K_SESSION = "session_id";

    /** 当前会话号（从 1 开始自增，存在 prefs） */
    public static long sessionId(Context c) {
        try { return sp(c).getLong(K_SESSION, 1); } catch (Throwable t) { return 1; }
    }

    /** 开新一段：返回新的会话号 */
    public static long newSession(Context c) {
        try {
            long v = sessionId(c) + 1;
            sp(c).edit().putLong(K_SESSION, v).apply();
            return v;
        } catch (Throwable t) {
            return 1;
        }
    }

    /** 统一入口：加一条记录 */
    public static Rec push(Context c, Rec r) {
        if (r == null) return null;
        if (r.ts <= 0) r.ts = System.currentTimeMillis();
        if (r.host == null || r.host.isEmpty()) r.host = hostOf(r.url);
        // 网页抓包一定是本 App 的 WebView 发出去的，整机记录则由代理侧查到的 uid 决定
        if (r.uid < 0 && SRC_WEB.equals(r.src)) r.uid = android.os.Process.myUid();
        if (r.pkg == null || r.pkg.isEmpty()) {
            String[] a = appOf(c, r.uid);
            r.pkg = a[0];
            if (r.appLabel == null || r.appLabel.isEmpty()) r.appLabel = a[1];
        }
        try {
            Rule rule = rule(c);
            if (!bypass && rule != null && !rule.empty() && !rule.hit(r)) {
                BLOCKED.incrementAndGet();
                return null;
            }
        } catch (Throwable ignored) {}
        if (!keepBody(c)) { r.reqBody = ""; r.resBody = ""; }
        int bmax = bodyMax(c);
        r.reqBody = cut(r.reqBody, bmax);
        r.resBody = cut(r.resBody, bmax);
        r.id = SEQ.incrementAndGet();
        if (r.session <= 0) r.session = sessionId(c);

        synchronized (LIST) {
            LIST.addLast(r);
            bodyChars += r.reqBody.length() + r.resBody.length();
            int cap = Math.max(100, Math.min(3000, maxItems(c)));
            while (LIST.size() > cap) {
                Rec old = LIST.pollFirst();
                if (old != null) bodyChars -= old.reqBody.length() + old.resBody.length();
            }
            // 正文总预算超了：从最老的开始丢正文，条数保留（只看 URL/状态也还有用）
            while (bodyChars > BODY_BUDGET && LIST.size() > 1) {
                Rec old = LIST.peekFirst();
                if (old == null) break;
                int n = old.reqBody.length() + old.resBody.length();
                if (n == 0) break;
                old.reqBody = "";
                old.resBody = "";
                old.note = old.note.isEmpty() ? "正文已丢弃（超内存预算）" : old.note;
                bodyChars -= n;
            }
        }
        fire();
        // 5.6.111：异步落盘（队列 + 后台单线程，抓包线程里不做 IO）
        try { NetCapStore.append(c, r); } catch (Throwable ignored) {}
        return r;
    }

    /** 整机抓包里的连接记录（代理与服务直接调） */
    public static Rec pushVpn(Context c, String kind, String method, String url, int status,
                              long ms, long reqSize, long resSize, String sni, String note) {
        Rec r = new Rec();
        r.src = SRC_VPN;
        r.kind = kind;
        r.method = method;
        r.url = url;
        r.status = status;
        r.ms = ms;
        r.reqSize = reqSize;
        r.resSize = resSize;
        r.sni = sni == null ? "" : sni;
        r.note = note == null ? "" : note;
        return push(c, r);
    }

    /* =================== App 归属（记录旁边那个应用图标） =================== */

    private static final java.util.HashMap<Integer, String[]> UID_INFO = new java.util.HashMap<>();
    private static final java.util.HashMap<String, android.graphics.drawable.Drawable> ICONS = new java.util.HashMap<>();

    /**
     * uid → {包名, 应用名}。解析不到给 {"", ""}。
     * 结果按 uid 缓存：列表每次重绘都会问，不能每次都去 PackageManager 查。
     */
    public static String[] appOf(Context c, int uid) {
        if (uid < 0 || c == null) return new String[]{"", ""};
        synchronized (UID_INFO) {
            String[] hit = UID_INFO.get(uid);
            if (hit != null) return hit;
        }
        String pkg = "";
        String label = "";
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            String n = pm.getNameForUid(uid);
            if (n != null && !n.isEmpty()) {
                // 共享 uid 时可能是「包名:共享名」，取冒号前的包名
                int i = n.indexOf(':');
                pkg = i > 0 ? n.substring(0, i) : n;
                try {
                    android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    CharSequence l = pm.getApplicationLabel(ai);
                    label = l == null ? pkg : l.toString();
                } catch (Throwable t) {
                    label = pkg;
                }
            }
        } catch (Throwable ignored) {}
        String[] out = new String[]{pkg, label};
        synchronized (UID_INFO) { UID_INFO.put(uid, out); }
        return out;
    }

    /** 包名对应的应用图标（按包名缓存，取不到返回 null，界面就不画图标） */
    public static android.graphics.drawable.Drawable iconOf(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty() || c == null) return null;
        synchronized (ICONS) {
            if (ICONS.containsKey(pkg)) return ICONS.get(pkg);
        }
        android.graphics.drawable.Drawable d = null;
        try {
            d = c.getPackageManager().getApplicationIcon(pkg);
        } catch (Throwable ignored) {}
        synchronized (ICONS) { ICONS.put(pkg, d); }
        return d;
    }

    /** 包名 → 应用名（界面按包名筛的时候要用） */
    public static String labelOf(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty() || c == null) return "";
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            CharSequence l = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (l != null && l.length() > 0) return l.toString();
        } catch (Throwable ignored) {}
        return pkg;
    }

    /** 清空记录时把包名缓存留着（App 不会变），只清图标之外的统计无关 */
    public static void clearAppCache() {
        synchronized (ICONS) { ICONS.clear(); }
        synchronized (UID_INFO) { UID_INFO.clear(); }
    }

    public static List<Rec> snapshot() {
        synchronized (LIST) { return new ArrayList<>(LIST); }
    }

    public static int size() {
        synchronized (LIST) { return LIST.size(); }
    }

    /** 删掉一条（长按菜单用） */
    public static boolean remove(long id) {
        boolean hit = false;
        synchronized (LIST) {
            java.util.Iterator<Rec> it = LIST.iterator();
            while (it.hasNext()) {
                Rec r = it.next();
                if (r.id == id) {
                    bodyChars -= r.reqBody.length() + r.resBody.length();
                    it.remove();
                    hit = true;
                    break;
                }
            }
        }
        if (hit) fire();
        return hit;
    }

    /** 删掉一条并把被删的那条交回（抓包页「撤销」用） */
    public static Rec removeAndGet(long id) {
        Rec hit = null;
        synchronized (LIST) {
            java.util.Iterator<Rec> it = LIST.iterator();
            while (it.hasNext()) {
                Rec r = it.next();
                if (r.id == id) {
                    bodyChars -= r.reqBody.length() + r.resBody.length();
                    it.remove();
                    hit = r;
                    break;
                }
            }
        }
        if (hit != null) fire();
        return hit;
    }

    /** 把删掉的那条按原时间点放回去（撤销） */
    public static void restore(Rec r) {
        if (r == null) return;
        synchronized (LIST) {
            java.util.ArrayList<Rec> a = new java.util.ArrayList<>(LIST);
            a.add(r);
            a.sort((x, y) -> Long.compare(x.ts, y.ts));
            LIST.clear();
            LIST.addAll(a);
            bodyChars += r.reqBody.length() + r.resBody.length();
        }
        fire();
    }

    public static void clear() {
        synchronized (LIST) {
            LIST.clear();
            bodyChars = 0;
        }
        fire();
    }

    /**
     * 5.6.111：把盘上上次的记录灌回内存（界面一开就能看到上次抓的）。
     * 只恢复最近几百条，且恢复完不清盘——盘上的按天数滚动删。
     */
    public static void restore(List<Rec> old) {
        if (old == null || old.isEmpty()) return;
        synchronized (LIST) {
            for (Rec r : old) {
                if (r == null) continue;
                r.id = SEQ.incrementAndGet();
                LIST.addLast(r);
                bodyChars += r.reqBody.length() + r.resBody.length();
            }
            int cap = 3000;
            while (LIST.size() > cap) {
                Rec o = LIST.pollFirst();
                if (o != null) bodyChars -= o.reqBody.length() + o.resBody.length();
            }
            while (bodyChars > BODY_BUDGET && LIST.size() > 1) {
                Rec o = LIST.peekFirst();
                if (o == null) break;
                int n = o.reqBody.length() + o.resBody.length();
                if (n == 0) break;
                o.reqBody = "";
                o.resBody = "";
                bodyChars -= n;
            }
        }
        fire();
    }

    /** 清空内存 + 清空盘上记录 */
    public static void clearAll(Context c) {
        clear();
        try { NetCapStore.clearAll(c); } catch (Throwable ignored) {}
    }

    public static Stats stats() {
        Stats s = new Stats();
        Map<String, Integer> byHost = new TreeMap<>();
        java.util.HashSet<String> byApp = new java.util.HashSet<>();
        Map<String, Integer> appN = new TreeMap<>();
        Map<String, String> appName = new TreeMap<>();
        long sum = 0;
        synchronized (LIST) {
            for (Rec r : LIST) {
                s.total++;
                if (SRC_VPN.equals(r.src)) s.vpn++; else s.web++;
                if (r.failed()) s.fail++;
                if (r.ms >= 1000) s.slow++;
                sum += Math.max(0, r.ms);
                String h = r.host == null ? "" : r.host;
                if (!h.isEmpty()) byHost.put(h, byHost.containsKey(h) ? byHost.get(h) + 1 : 1);
                if (r.pkg != null && !r.pkg.isEmpty()) {
                    byApp.add(r.pkg);
                    appN.put(r.pkg, appN.containsKey(r.pkg) ? appN.get(r.pkg) + 1 : 1);
                    if (r.appLabel != null && !r.appLabel.isEmpty()) appName.put(r.pkg, r.appLabel);
                }
                if ("hook".equals(r.kind)) s.hook++;
                if (r.note != null && r.note.startsWith("HTTPS 已解密")) s.decrypted++;
            }
        }
        s.avgMs = s.total == 0 ? 0 : sum / s.total;
        s.hosts = byHost.size();
        s.apps = byApp.size();
        for (Map.Entry<String, Integer> e : appN.entrySet()) {
            if (e.getValue() > s.topAppN) {
                s.topAppN = e.getValue();
                String nm = appName.get(e.getKey());
                s.topApp = nm == null || nm.isEmpty() ? e.getKey() : nm;
            }
        }
        for (Map.Entry<String, Integer> e : byHost.entrySet()) {
            if (e.getValue() > s.topHostN) { s.topHostN = e.getValue(); s.topHost = e.getKey(); }
        }
        return s;
    }

    public static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            Uri u = Uri.parse(url);
            String h = u.getHost();
            if (h != null && !h.isEmpty()) return h;
            if (url.startsWith("file://")) return "本地文件";
            if (url.startsWith("data:")) return "内联数据";
            return "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "…(共 " + s.length() + " 字符)";
    }

    /* =================== WebView 挂载 + JS 钩子 =================== */

    /** 给页面用的桥对象 */
    public static class Bridge {
        private final Context app;

        Bridge(Context c) { this.app = c.getApplicationContext(); }

        @JavascriptInterface
        public void push(String json) {
            if (app == null) return;
            if (!webOn(app)) return;
            try {
                JSONObject o = new JSONObject(json == null ? "{}" : json);
                Rec r = new Rec();
                r.src = SRC_WEB;
                r.kind = o.optString("t", "xhr");
                r.method = o.optString("m", "GET").toUpperCase(Locale.ROOT);
                r.url = o.optString("u", "");
                r.status = o.optInt("st", 0);
                r.ms = o.optLong("ms", 0);
                r.err = o.optString("err", "");
                r.sni = o.optString("sni", "");
                r.reqBody = o.optString("req", "");
                r.resBody = o.optString("res", "");
                long sz = o.optLong("sz", -1);
                r.reqSize = r.reqBody.length();
                r.resSize = sz >= 0 ? sz : r.resBody.length();
                JSONObject h = o.optJSONObject("h");
                if (h != null) {
                    JSONArray ks = h.names();
                    if (ks != null) for (int i = 0; i < ks.length(); i++) {
                        String k = ks.optString(i, "");
                        r.reqHeaders.put(k, String.valueOf(h.opt(k)));
                    }
                }
                JSONObject rh = o.optJSONObject("rh");
                if (rh != null) {
                    JSONArray ks = rh.names();
                    if (ks != null) for (int i = 0; i < ks.length(); i++) {
                        String k = ks.optString(i, "");
                        r.resHeaders.put(k, String.valueOf(rh.opt(k)));
                    }
                }
                // WebSocket 与资源：这类没有正文，别当失败
                if ("res".equals(r.kind) || "ws".equals(r.kind)) {
                    if (r.status == 0) r.status = 200;
                }
                NetCapture.push(app, r);
            } catch (Throwable ignored) {}
        }

        /** 页面里报错也能留一条，排查用 */
        @JavascriptInterface
        public void note(String kind, String msg) {
            if (app == null || !webOn(app)) return;
            Rec r = new Rec();
            r.src = SRC_WEB;
            r.kind = kind == null ? "js" : kind;
            if ("hook".equals(r.kind)) {
                // 钩子挂上时回一条：看到这条就说明网页抓包的链路是通的
                r.status = 200;
                r.method = "HOOK";
                r.ms = 0;
                r.url = msg == null ? "" : msg;
                r.host = "钩子";
                r.note = "网页钩子已挂上";
            } else {
                r.err = msg == null ? "" : msg;
                r.url = "";
                r.host = "页面脚本";
            }
            NetCapture.push(app, r);
        }
    }

    /** 已挂过桥的 WebView（WeakHashMap，页面销毁自动回收，不会再挂第二遍） */
    private static final java.util.WeakHashMap<WebView, Boolean> ATTACHED = new java.util.WeakHashMap<>();

    /** 给一个 WebView 挂桥（幂等，同一个 WebView 只挂一次） */
    public static void attach(WebView wv) {
        if (wv == null) return;
        synchronized (ATTACHED) {
            if (ATTACHED.containsKey(wv)) { inject(wv); return; }
        }
        try {
            wv.addJavascriptInterface(new Bridge(wv.getContext()), "IKNet");
        } catch (Throwable ignored) {}
        synchronized (ATTACHED) { ATTACHED.put(wv, Boolean.TRUE); }
        inject(wv);
    }

    /** 把钩子脚本注入页面（页面已加载时立刻生效，之后的请求都会记录） */
    public static void inject(WebView wv) {
        if (wv == null) return;
        final WebView v = wv;
        for (int delay : new int[]{0, 600, 1500}) {
            try {
                v.postDelayed(() -> {
                    try {
                        if (!webOn(v.getContext())) return;
                        v.evaluateJavascript(js(), null);
                    } catch (Throwable ignored) {}
                }, delay);
            } catch (Throwable ignored) {}
        }
    }

    /**
     * 页面上挂的钩子：fetch / XHR / WebSocket / 资源计时。
     * 只读、不改请求本身；正文截到 4KB，避免长响应把内存吃穿。
     */
    public static String js() {
        return "(function(){if(window.__iknet)return;window.__iknet=1;var B=window.IKNet;if(!B)return;"
            + "try{B.note('hook',location.href);}catch(e){}"
            + "var MAX=4096,QA=[],QT=0;"
            + "function cut(s){s=String(s==null?'':s);return s.length>MAX?(s.slice(0,MAX)+'…(共'+s.length+'字符)'):s;}"
            + "function send(o){try{B.push(JSON.stringify(o));}catch(e){try{B.note('js','push失败 '+e);}catch(x){}}}"
            + "function hdrs(h){var o={};try{if(!h)return o;"
            + "if(typeof h==='string'){h.split(/\\r?\\n/).forEach(function(l){var i=l.indexOf(':');if(i>0)o[l.slice(0,i).trim()]=l.slice(i+1).trim();});return o;}"
            + "if(typeof h.forEach==='function'&&!Array.isArray(h)){h.forEach(function(v,k){o[k]=String(v);});}"
            + "else if(Array.isArray(h)){h.forEach(function(p){if(p&&p.length===2)o[p[0]]=String(p[1]);});}"
            + "else{Object.keys(h).forEach(function(k){o[k]=String(h[k]);});}}catch(e){}return o;}"
            + "var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send,XH=XMLHttpRequest.prototype.setRequestHeader;"
            + "XMLHttpRequest.prototype.open=function(m,u){this.__ik={t:'xhr',m:m,u:u,h:{},t0:0};return XO.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.setRequestHeader=function(k,v){try{if(this.__ik)this.__ik.h[k]=String(v);}catch(e){}return XH.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(b){var x=this,n=x.__ik||{t:'xhr',m:'GET',u:'',h:{},t0:0};n.t0=Date.now();"
            + "try{if(typeof b==='string')n.req=cut(b);else if(b)n.req='[非文本请求体]';}catch(e){}"
            + "function fin(){if(n.done)return;n.done=1;try{n.ms=Date.now()-n.t0;n.st=x.status;try{n.res=cut(x.responseText);}catch(e){n.res='[二进制或不可读]';}"
            + "try{n.rh=hdrs(x.getAllResponseHeaders());}catch(e){}n.sz=n.res?n.res.length:0;send(n);}catch(e){}}"
            + "if(x.addEventListener){x.addEventListener('loadend',fin);x.addEventListener('error',function(){n.err='XHR 网络错误';fin();});}"
            + "return XS.apply(this,arguments);};"
            + "if(window.fetch){var F=window.fetch;window.fetch=function(inp,init){var u=(typeof inp==='string')?inp:((inp&&inp.url)||'');"
            + "var m=((init&&init.method)||(inp&&inp.method)||'GET');var t0=Date.now();"
            + "var o={t:'fetch',m:m,u:u,h:hdrs(init&&init.headers),t0:t0,req:(init&&typeof init.body==='string')?cut(init.body):''};"
            + "return F.apply(this,arguments).then(function(r){var c=null;try{c=r.clone();}catch(e){}o.st=r.status;o.ms=Date.now()-t0;"
            + "try{o.rh=hdrs(r.headers);}catch(e){}"
            + "if(c&&c.text){c.text().then(function(tx){o.res=cut(tx);o.sz=tx.length;send(o);}).catch(function(){send(o);});}else{send(o);}return r;})"
            + ".catch(function(e){o.ms=Date.now()-t0;o.err=String(e);send(o);throw e;});};}"
            + "var WO=window.WebSocket;if(WO){window.WebSocket=function(u,p){var w=new WO(u,p);var t0=Date.now();"
            + "send({t:'ws',m:'WS',u:u,st:101,ms:Date.now()-t0,res:'握手已发出'});"
            + "try{w.addEventListener('open',function(){send({t:'ws',m:'WS',u:u,st:101,ms:Date.now()-t0,res:'已连接'});});"
            + "w.addEventListener('close',function(){send({t:'ws',m:'WS',u:u,st:100,ms:Date.now()-t0,res:'已断开'});});}catch(e){}return w;};"
            + "if(WO.prototype)window.WebSocket.prototype=WO.prototype;window.WebSocket.CONNECTING=0;window.WebSocket.OPEN=1;window.WebSocket.CLOSING=2;window.WebSocket.CLOSED=3;}"
            + "try{new PerformanceObserver(function(l){l.getEntries().forEach(function(e){"
            + "if(e.initiatorType==='xmlhttprequest'||e.initiatorType==='fetch'||e.initiatorType==='beacon')return;"
            + "send({t:'res',m:'GET',u:e.name,st:0,ms:Math.round(e.duration||0),sz:Math.round(e.transferSize||0)});});})"
            + ".observe({entryTypes:['resource']});}catch(e){}"
            + "window.addEventListener('error',function(ev){try{B.note('js',String(ev.message||'')+' @'+(ev.filename||'')+':'+(ev.lineno||0));}catch(e){}},true);"
            + "})();";
    }

    /** 已挂上桥的 WebView 数量（抓包页用来判断网页抓包到底有没有挂进页面） */
    public static int webAttached() {
        synchronized (ATTACHED) { return ATTACHED.size(); }
    }

    /** 从 Activity 里把现存 WebView 全部挂上（幂等；BaseActivity 每个页面进前台都会调一次） */
    public static void attachAll(Activity a) {
        if (a == null) return;
        try {
            if (!webOn(a)) return;
        } catch (Throwable t) {
            return;
        }
        try {
            for (WebView w : WebViews.find(a)) {
                attach(w);
                inject(w);
            }
        } catch (Throwable ignored) {}
    }

    /* =================== 导出 =================== */

    /** 生成一条的 cURL（方便直接拿去命令行复现） */
    public static String curl(Rec r) {
        if (r == null) return "";
        StringBuilder sb = new StringBuilder("curl -X ").append(r.method.isEmpty() ? "GET" : r.method)
                .append(" '").append(r.url).append("'");
        for (Map.Entry<String, String> e : r.reqHeaders.entrySet()) {
            String k = e.getKey();
            if (k == null || k.isEmpty()) continue;
            String lk = k.toLowerCase(Locale.ROOT);
            if (lk.startsWith(":") || lk.equals("content-length") || lk.equals("host")) continue;
            sb.append(" \\\n  -H '").append(k).append(": ").append(String.valueOf(e.getValue()).replace("'", "'\\''")).append("'");
        }
        if (r.reqBody != null && !r.reqBody.isEmpty() && !r.reqBody.startsWith("[非文本")) {
            sb.append(" \\\n  --data-raw '").append(r.reqBody.replace("'", "'\\''")).append("'");
        }
        return sb.toString();
    }

    /** 导出 HAR（Chrome DevTools / Charles / Postman 都能直接导入） */
    public static File exportHar(Context c) throws Exception {
        return exportHar(c, snapshot(), "");
    }

    /**
     * 只导出给定这批（界面上筛了什么就导什么）。
     * tag 非空时写进文件名，免得导完分不清是哪一次筛选出来的。
     */
    public static File exportHar(Context c, List<Rec> list, String tag) throws Exception {
        if (list == null) list = snapshot();
        String json = harJson(c, list);
        File dir = new File(FileStore.outDir(c), "抓包");
        if (!dir.exists()) dir.mkdirs();
        String suffix = (tag == null || tag.isEmpty()) ? "" : "-" + tag;
        File f = new File(dir, "netcap-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + suffix + ".har");
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
        }
        return f;
    }

    /** 5.6.112：同一份 HAR 既能落文件，也能直接给 PC 看板当下载内容 */
    public static String harJson(List<Rec> list) throws Exception {
        return harJson(null, list);
    }

    private static String appVer(Context c) {
        if (c == null) return "?";
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    public static String harJson(Context c, List<Rec> list) throws Exception {
        if (list == null) list = snapshot();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);
        JSONObject log = new JSONObject();
        log.put("version", "1.2");
        JSONObject creator = new JSONObject();
        creator.put("name", "IK 工具箱 · 网络抓包");
        creator.put("version", appVer(c));
        log.put("creator", creator);
        JSONArray entries = new JSONArray();
        for (Rec r : list) {
            JSONObject e = new JSONObject();
            e.put("startedDateTime", iso.format(new Date(r.ts)));
            e.put("time", r.ms);
            JSONObject req = new JSONObject();
            req.put("method", r.method.isEmpty() ? "GET" : r.method);
            req.put("url", r.url);
            String hv = "h2".equals(r.kind) ? "HTTP/2" : ("ws".equals(r.kind) ? "HTTP/1.1" : "HTTP/1.1");
            req.put("httpVersion", hv);
            JSONArray hs = new JSONArray();
            for (Map.Entry<String, String> x : r.reqHeaders.entrySet()) {
                JSONObject h = new JSONObject();
                h.put("name", x.getKey());
                h.put("value", String.valueOf(x.getValue()));
                hs.put(h);
            }
            req.put("headers", hs);
            JSONArray qs = new JSONArray();
            int qi = r.url == null ? -1 : r.url.indexOf('?');
            if (qi > 0 && qi < r.url.length() - 1) {
                for (String kv : r.url.substring(qi + 1).split("&")) {
                    if (kv.isEmpty()) continue;
                    int eq = kv.indexOf('=');
                    JSONObject qp = new JSONObject();
                    try {
                        qp.put("name", java.net.URLDecoder.decode(eq < 0 ? kv : kv.substring(0, eq), "UTF-8"));
                        qp.put("value", eq < 0 ? "" : java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8"));
                    } catch (Throwable ex) {
                        qp.put("name", eq < 0 ? kv : kv.substring(0, eq));
                        qp.put("value", eq < 0 ? "" : kv.substring(eq + 1));
                    }
                    qs.put(qp);
                }
            }
            req.put("queryString", qs);
            JSONObject post = new JSONObject();
            post.put("mimeType", "text/plain");
            post.put("text", r.reqBody == null ? "" : r.reqBody);
            req.put("postData", post);
            req.put("headersSize", -1);
            req.put("bodySize", r.reqSize);
            e.put("request", req);

            JSONObject res = new JSONObject();
            res.put("status", r.status);
            res.put("statusText", r.status == 0 ? "" : String.valueOf(r.status));
            res.put("httpVersion", "h2".equals(r.kind) ? "HTTP/2" : "HTTP/1.1");
            JSONArray rhs = new JSONArray();
            for (Map.Entry<String, String> x : r.resHeaders.entrySet()) {
                JSONObject h = new JSONObject();
                h.put("name", x.getKey());
                h.put("value", String.valueOf(x.getValue()));
                rhs.put(h);
            }
            res.put("headers", rhs);
            JSONObject content = new JSONObject();
            content.put("size", r.resSize);
            content.put("mimeType", r.mime());
            content.put("text", r.resBody == null ? "" : r.resBody);
            res.put("content", content);
            res.put("headersSize", -1);
            res.put("bodySize", r.resSize);
            e.put("response", res);

            JSONObject cache = new JSONObject();
            e.put("cache", cache);
            JSONObject tim = new JSONObject();
            tim.put("wait", r.ms);
            e.put("timings", tim);
            JSONObject extra = new JSONObject();
            extra.put("app", r.appLabel);
            extra.put("package", r.pkg);
            extra.put("uid", r.uid);
            extra.put("source", r.src);
            extra.put("kind", r.kind);
            extra.put("sni", r.sni);
            extra.put("note", r.note);
            extra.put("error", r.err);
            e.put("_ik", extra);
            entries.put(e);
        }
        log.put("entries", entries);
        JSONObject root = new JSONObject();
        root.put("log", log);
        return root.toString(1);
    }

    /** 导出人读的文本清单（排查时贴给别人看更方便） */
    public static File exportTxt(Context c) throws Exception {
        return exportTxt(c, snapshot(), "");
    }

    public static File exportTxt(Context c, List<Rec> list, String tag) throws Exception {
        if (list == null) list = snapshot();
        StringBuilder sb = new StringBuilder();
        sb.append("# IK 网络抓包 · ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())).append('\n');
        sb.append("# 共 ").append(list.size()).append(" 条")
          .append(tag == null || tag.isEmpty() ? "" : "（筛选：" + tag + "）").append("\n\n");
        SimpleDateFormat hms = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        for (Rec r : list) {
            sb.append('[').append(hms.format(new Date(r.ts))).append("] ")
              .append(SRC_VPN.equals(r.src) ? "整机" : "网页").append(" · ")
              .append(r.kind).append(" · ").append(r.method).append(' ')
              .append(r.url).append(" → ").append(r.status)
              .append(r.appLabel == null || r.appLabel.isEmpty() ? "" : " · " + r.appLabel)
              .append(" · ").append(r.ms).append("ms");
            if (!r.sni.isEmpty()) sb.append(" · SNI=").append(r.sni);
            if (r.resSize >= 0) sb.append(" · ").append(r.resSize).append("B");
            if (!r.err.isEmpty()) sb.append(" · 错误:").append(r.err);
            sb.append('\n');
        }
        File dir = new File(FileStore.outDir(c), "抓包");
        if (!dir.exists()) dir.mkdirs();
        String suffix = (tag == null || tag.isEmpty()) ? "" : "-" + tag;
        File f = new File(dir, "netcap-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + suffix + ".txt");
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
        }
        return f;
    }

    /** 导出域名汇总 CSV（丢进表格就能排序、画图） */
    public static File exportCsv(Context c, List<Rec> list, String tag) throws Exception {
        if (list == null) list = snapshot();
        java.util.TreeMap<String, long[]> byHost = new java.util.TreeMap<>();   // 次数 成功 失败 累计耗时 最大耗时 上行 下行
        java.util.TreeMap<String, java.util.TreeSet<String>> apps = new java.util.TreeMap<>();
        for (Rec r : list) {
            String h = r.host == null || r.host.isEmpty() ? "（未知域名）" : r.host;
            long[] v = byHost.get(h);
            if (v == null) {
                v = new long[]{0, 0, 0, 0, 0, 0, 0};
                byHost.put(h, v);
                apps.put(h, new java.util.TreeSet<>());
            }
            v[0]++;
            if (r.failed()) v[2]++; else v[1]++;
            v[3] += Math.max(0, r.ms);
            v[4] = Math.max(v[4], r.ms);
            v[5] += Math.max(0, r.reqSize);
            v[6] += Math.max(0, r.resSize);
            if (r.appLabel != null && !r.appLabel.isEmpty()) apps.get(h).add(r.appLabel);
        }
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');   // BOM：Excel 直接双击打开不乱码
        sb.append("域名,次数,成功,失败,平均耗时ms,最大耗时ms,上行字节,下行字节,涉及应用\n");
        for (Map.Entry<String, long[]> e : byHost.entrySet()) {
            long[] v = e.getValue();
            long avg = v[0] == 0 ? 0 : v[3] / v[0];
            sb.append(csv(e.getKey())).append(',').append(v[0]).append(',').append(v[1]).append(',')
              .append(v[2]).append(',').append(avg).append(',').append(v[4]).append(',')
              .append(v[5]).append(',').append(v[6]).append(',')
              .append(csv(joinApps(apps.get(e.getKey())))).append('\n');
        }
        File dir = new File(FileStore.outDir(c), "抓包");
        if (!dir.exists()) dir.mkdirs();
        String suffix = (tag == null || tag.isEmpty()) ? "" : "-" + tag;
        File f = new File(dir, "netcap-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + suffix + "-域名汇总.csv");
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
        }
        return f;
    }

    private static String joinApps(java.util.TreeSet<String> s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String x : s) {
            if (i > 0) sb.append(' ');
            sb.append(x);
            if (++i >= 4) break;
        }
        if (s.size() > 4) sb.append(" 等 ").append(s.size()).append(" 个");
        return sb.toString();
    }

    private static String csv(String s) {
        if (s == null) return "";
        boolean need = s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0;
        String v = s.replace("\"", "\"\"");
        return need ? "\"" + v + "\"" : v;
    }

    /* ---------------- 抓包会话快照（插件改版前后对比） ---------------- */

    /** 一份快照：记下当时每个「方法 + URL」出现几次、最后状态、最后耗时、累计下行 */
    public static final class Ses {
        public String name = "";
        public long ts;
        public int total;
        public final java.util.TreeMap<String, long[]> byUrl = new java.util.TreeMap<>();  // 次数 状态 耗时 下行
    }

    private static final java.util.List<Ses> SES = new java.util.ArrayList<>();

    public static Ses snapSession(String name) {
        Ses s = new Ses();
        s.name = (name == null || name.isEmpty())
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date()) : name;
        s.ts = System.currentTimeMillis();
        List<Rec> all = snapshot();
        s.total = all.size();
        for (Rec r : all) {
            String key = (r.method == null || r.method.isEmpty() ? "GET" : r.method) + " " + (r.url == null ? "" : r.url);
            long[] v = s.byUrl.get(key);
            if (v == null) {
                v = new long[]{0, 0, 0, 0};
                s.byUrl.put(key, v);
            }
            v[0]++;
            v[1] = r.status;
            v[2] = r.ms;
            v[3] += Math.max(0, r.resSize);
        }
        synchronized (SES) {
            SES.add(s);
            while (SES.size() > 4) SES.remove(0);
        }
        return s;
    }

    public static List<Ses> sessions() {
        synchronized (SES) { return new ArrayList<>(SES); }
    }

    /** 自检产生的临时快照不该留在用户的历史里 */
    public static void dropSessions(String namePrefix) {
        synchronized (SES) {
            java.util.Iterator<Ses> it = SES.iterator();
            while (it.hasNext()) {
                Ses s = it.next();
                if (s.name != null && s.name.startsWith(namePrefix)) it.remove();
            }
        }
    }

    /** 两份快照的差异：新出现的请求、消失的请求、状态变了的 */
    public static String diffSessions(Ses old, Ses now) {
        if (old == null || now == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(old.name).append(" → ").append(now.name).append('\n');
        sb.append("条目 ").append(old.total).append(" → ").append(now.total)
          .append(" · 去重 URL ").append(old.byUrl.size()).append(" → ").append(now.byUrl.size()).append("\n\n");
        java.util.List<String> addList = new ArrayList<>();
        java.util.List<String> goneList = new ArrayList<>();
        java.util.List<String> chgList = new ArrayList<>();
        int add = 0, gone = 0, chg = 0;
        for (Map.Entry<String, long[]> e : now.byUrl.entrySet()) {
            long[] n = e.getValue();
            long[] o = old.byUrl.get(e.getKey());
            if (o == null) {
                add++;
                if (addList.size() < 40) addList.add("· " + e.getKey() + " · " + n[0] + " 次 · " + n[1]);
            } else if (o[1] != n[1]) {
                chg++;
                if (chgList.size() < 40) {
                    chgList.add("· " + e.getKey() + " · " + o[1] + " → " + n[1] + " · " + o[2] + "ms → " + n[2] + "ms");
                }
            }
        }
        for (String k : old.byUrl.keySet()) {
            if (!now.byUrl.containsKey(k)) {
                gone++;
                if (goneList.size() < 40) goneList.add("· " + k);
            }
        }
        sb.append("新增 ").append(add).append(" · 消失 ").append(gone).append(" · 状态变了 ").append(chg).append("\n\n");
        if (!addList.isEmpty()) {
            sb.append("[新增]\n");
            for (String x : addList) sb.append(x).append('\n');
            sb.append('\n');
        }
        if (!goneList.isEmpty()) {
            sb.append("[消失]\n");
            for (String x : goneList) sb.append(x).append('\n');
            sb.append('\n');
        }
        if (!chgList.isEmpty()) {
            sb.append("[状态变了]\n");
            for (String x : chgList) sb.append(x).append('\n');
            sb.append('\n');
        }
        if (add == 0 && gone == 0 && chg == 0) sb.append("两次快照的 URL 集合与状态完全一致。");
        return sb.toString().trim();
    }

    /** 自检用：造一条假记录，验证缓冲 / 统计 / 导出链路 */
    public static Rec fake(Context c, String url, int status, long ms) {
        Rec r = new Rec();
        r.src = SRC_WEB;
        r.kind = "xhr";
        r.method = "GET";
        r.url = url;
        r.status = status;
        r.ms = ms;
        r.resBody = "{\"ok\":1}";
        r.resSize = 8;
        r.reqSize = 0;
        return push(c, r);
    }
}
