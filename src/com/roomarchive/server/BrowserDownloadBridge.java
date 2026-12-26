package com.roomarchive.server;

import android.app.AlertDialog;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.widget.Toast;

import com.roomarchive.server.netdisk.DownloadSource;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * v5.5.131：浏览器下载直链抓取 + 转交 IK 分片内核。
 *
 * 以前浏览器点「下载」是丢给系统 DownloadManager：单连接、慢、还经常因为防盗链下成 0 字节。
 * 现在改成：
 *   1) 先按浏览器拿到的地址自己跟一遍 301/302/307，拿到真正的文件地址（下载站基本都给中间页）；
 *   2) 顺手把最终地址的 Content-Length、Accept-Ranges、Content-Disposition 取回来，
 *      判断服务器吃不吃 Range（吃就能多线程分段）；
 *   3) 把「真直链 + Referer + Cookie + UA」交给 IK 的 PanDownloader 分片内核，多连接并发拉，
 *      带断点、前台服务通知，下完 .apk 直接拉起安装。
 * 只有解析失败（拿不到地址或服务器拒绝）才回落到系统下载。
 */
public final class BrowserDownloadBridge {

    private BrowserDownloadBridge() {}

    /** 同一个地址 5 分钟内重复点，直接复用上次解析结果（下载站解析一次要跳好几跳） */
    private static final java.util.HashMap<String, Info> CACHE = new java.util.HashMap<>();
    private static final long CACHE_TTL = 5 * 60 * 1000L;

    /** 页面没给 UA 或对方不认时用这个，别拿 Java 默认 UA 去请求（一多半站直接 403） */
    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/122.0.0.0 Mobile Safari/537.36";

    private static String originOf(String page) {
        try {
            java.net.URL u = new java.net.URL(page);
            String port = u.getPort() > 0 ? ":" + u.getPort() : "";
            return u.getProtocol() + "://" + u.getHost() + port + "/";
        } catch (Throwable t) {
            return "";
        }
    }

    /** 页面里出现过的文件直链（fetch/XHR/a[download]/window.open 抓到的），给 blob 兜底用 */
    private static final java.util.LinkedList<String> CANDIDATES = new java.util.LinkedList<>();

    /** 正在解析的地址，防连点重复建任务 */
    private static final java.util.Set<String> INFLIGHT =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /** JS 侧把候选直链回传进来；只收 http(s)，只做记录，不碰文件 */
    public static class JsBridge {
        @android.webkit.JavascriptInterface
        public void candidate(String url) { noteCandidate(url); }
    }

    static void noteCandidate(String url) {
        if (url == null) return;
        String u = url.trim();
        if (u.length() < 8 || u.length() > 2000) return;
        String low = u.toLowerCase(Locale.US);
        if (!low.startsWith("http://") && !low.startsWith("https://")) return;
        boolean looksFile = low.contains(".apk") || low.contains(".zip") || low.contains(".xapk")
                || low.contains(".apks") || low.contains(".exe") || low.contains("download")
                || low.contains("down.php") || low.contains("/file/");
        if (!looksFile) return;
        synchronized (CANDIDATES) {
            CANDIDATES.remove(u);
            CANDIDATES.addFirst(u);
            while (CANDIDATES.size() > 30) CANDIDATES.removeLast();
        }
    }

    /** 最近一次页面里出现过的文件直链 */
    public static String lastCandidate() {
        synchronized (CANDIDATES) {
            return CANDIDATES.isEmpty() ? null : CANDIDATES.getFirst();
        }
    }

    /** 页面里累计记下的候选直链（去重、最近的在前），给"批量抓这一页"用 */
    public static java.util.List<String> candidates() {
        synchronized (CANDIDATES) {
            return new java.util.ArrayList<>(CANDIDATES);
        }
    }

    /** 页面里全是 blob 时用：把候选直链交给内核 */
    public static boolean handOffCandidate(Activity act, String pageUrl, String ua) {
        String c = lastCandidate();
        if (c == null) return false;
        return handOff(act, c, pageUrl, ua, null, null, -1);
    }

    /** 队列里/正在下的任务是不是同一个入口地址（浏览器抓的直链会把入口写进 refreshRef） */
    private static String activeDuplicate(android.content.Context ctx, String entry) {
        try {
            java.util.List<DownloadTaskStore.Task> list = DownloadTaskStore.get(ctx).list();
            for (DownloadTaskStore.Task t : list) {
                if (t == null) continue;
                if (t.status != DownloadTaskStore.STATUS_RUNNING
                        && t.status != DownloadTaskStore.STATUS_QUEUED) continue;
                String ref = t.refreshRef == null ? "" : t.refreshRef;
                if (ref.contains(entry)) return t.fileName;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 解析结果 */
    static final class Info {
        String url;        // 跟随重定向后的真直链
        String name;       // 文件名
        String mime;
        long size;         // 字节数，未知为 -1
        boolean ranged;    // 服务器吃 Range，可分段
        String error;      // 非空表示失败原因
        int hops;          // 跳了几次
        long at;           // 缓存时间
        final java.util.List<String> chain = new java.util.ArrayList<>(); // 逐跳记录，诊断用
    }

    /**
     * 点下载时调用。返回 true 表示已接管（异步解析并交给内核），false 表示应回落系统下载。
     */
    public static boolean handOff(final Activity act, final String rawUrl, final String pageUrl,
                                  final String ua, final String disposition, final String mime,
                                  long knownLen) {
        if (act == null || rawUrl == null) return false;
        final String u = rawUrl.trim();
        if (u.isEmpty()) return false;
        String lower = u.toLowerCase(Locale.US);
        if (lower.startsWith("blob:") || lower.startsWith("data:") || lower.startsWith("javascript:")) {
            // 页面自己生成的 blob/data 链接没有网络地址，内核拿不到，只能回落系统下载
            toast(act, I18n.t("这个下载是网页临时生成的（blob），抓不到直链，已交给系统下载"));
            return false;
        }
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;

        final String cookie = safeCookie(u);
        // 这个入口已经在队列里或者正在下：拦一下，别重复建任务（已完成的不拦，允许重下）
        try {
            String dup = activeDuplicate(act, u);
            if (dup != null) {
                toast(act, I18n.t("这个文件已经在下了：") + dup);
                return true;
            }
        } catch (Throwable ignored) {}
        // 同一地址正在解析时别再起一份，否则连点会冒出好几个同样的任务
        if (!INFLIGHT.add(u)) {
            toast(act, I18n.t("这个链接正在抓真实地址，稍等一下，别重复点"));
            return true;
        }
        toast(act, I18n.t("正在抓真实下载地址…"));
        new Thread(() -> {
            try {
            final Info info = resolve(u, pageUrl, ua, cookie);
            if (info.url == null) {
                act.runOnUiThread(() -> {
                    toast(act, I18n.t("直链没抓到（") + info.error + I18n.t("），已改用系统下载"));
                    startSystem(act, u, disposition, mime);
                });
                return;
            }
            // 跟到的其实是一个网页（下载站常见：中间页 HTML 冒充下载），别把 HTML 当文件存下来
            String mt = info.mime == null ? "" : info.mime.toLowerCase(Locale.US);
            if (mt.contains("text/html") && (info.size < 0 || info.size < 512 * 1024)) {
                act.runOnUiThread(() -> {
                    if (act instanceof BrowserActivity) {
                        ((BrowserActivity) act).openDownloadLanding(info.url);
                    } else {
                        toast(act, I18n.t("这条链接跟到的是网页，不是文件；请在页面里点真正的下载按钮"));
                    }
                });
                return;
            }

            String name = info.name;
            if (name == null || name.trim().isEmpty()) {
                name = URLUtil.guessFileName(u, disposition, mime);
            }
            if (name == null || name.trim().isEmpty()) name = "download.bin";
            name = sanitize(name);
            String lowerName = name.toLowerCase(Locale.US);
            // 地址没扩展名、但服务器明说是安装包：补上 .apk，后面才能自动拉起安装器
            if (info.mime != null && info.mime.contains("package-archive") && !lowerName.endsWith(".apk")) {
                name = name + ".apk";
            } else if (!lowerName.contains(".") && info.size > 1024) {
                String guess = URLUtil.guessFileName(info.url, disposition, info.mime);
                if (guess != null) {
                    String gl = guess.toLowerCase(Locale.US);
                    if (gl.endsWith(".apk") || gl.endsWith(".zip")) name = sanitize(guess);
                }
            }

            final String fname = name;
            final Runnable launch = () -> {
            DownloadSource src = new DownloadSource();
            src.url = info.url;
            src.referer = pageUrl == null ? "" : pageUrl;
            src.cookie = cookie == null ? "" : cookie;
            src.fileName = fname;
            src.size = info.size > 0 ? info.size : Math.max(0, knownLen);
            if (ua != null && !ua.isEmpty()) src.headers.put("User-Agent", ua);
            if (cookie != null && !cookie.isEmpty()) src.headers.put("Cookie", cookie);
            if (pageUrl != null && !pageUrl.isEmpty()) src.headers.put("Referer", pageUrl);
            // 记下"用户点的是哪个入口地址、从哪个页面点的"，直链过期后内核靠它自动重抓
            try {
                org.json.JSONObject ref = new org.json.JSONObject();
                ref.put("platform", "browser");
                ref.put("url", u);
                ref.put("page", pageUrl == null ? "" : pageUrl);
                src.refreshRef = ref.toString();
            } catch (Throwable ignored) {}
            // 服务器不吃 Range 或者长度不明，就老实单连接，免得内核反复重试
            if (!info.ranged || info.size <= 0) {
                src.connections = 1;
                src.kernel = DownloadKernel.COMPAT;
            }

            final long t0 = System.currentTimeMillis();
            final boolean isApk = fname.toLowerCase(Locale.US).endsWith(".apk")
                    || (info.mime != null && info.mime.contains("package-archive"));
            PanDownloader.Listener l = new PanDownloader.Listener() {
                @Override public void onStart(String n, long total) {
                    if (isApk) act.runOnUiThread(() -> toast(act, I18n.t("开始下载安装包：") + n));
                }
                @Override public void onProgress(String n, int percent, long done, long total) {}
                @Override public void onDone(File file) {
                    long ms = Math.max(1, System.currentTimeMillis() - t0);
                    double mb = file == null ? 0 : file.length() / 1048576.0;
                    double sp = mb * 1000.0 / ms;
                    String stat = String.format(Locale.US, I18n.t("下载完成：%.1f MB · %.1f 秒 · 平均 %.1f MB/s"),
                            mb, ms / 1000.0, sp);
                    act.runOnUiThread(() -> {
                        toast(act, stat);
                        afterDone(act, file);
                    });
                }
                @Override public void onError(String msg) {
                    act.runOnUiThread(() -> toast(act, I18n.t("下载失败：") + msg));
                }
            };
            try {
                PanDownloader.start(act, src, "", l);
            } catch (Throwable t) {
                final String why = t.getClass().getSimpleName();
                act.runOnUiThread(() -> {
                    toast(act, I18n.t("交给下载内核失败：") + why + I18n.t("，已改用系统下载"));
                    startSystem(act, u, disposition, mime);
                });
                return;
            }
            final String speed = info.ranged && info.size > 3L * 1024 * 1024 ? I18n.t("多线程分段") : I18n.t("单连接");
            final String sizeTxt = info.size > 0
                    ? String.format(Locale.US, "%.1f MB", info.size / 1048576.0) : I18n.t("大小未知");
            final String hops = info.hops > 0 ? I18n.t(" · 跳过 ") + info.hops + I18n.t(" 次跳转") : "";
            final String finalName = fname;
            act.runOnUiThread(() -> toast(act, I18n.t("已抓直链 · ") + sizeTxt + " · " + speed + hops + "\n" + finalName));
            };

            gateStart(act, info, name, launch, u, disposition, mime);
            } finally {
                INFLIGHT.remove(u);
            }
        }, "ik-dl-resolve").start();
        return true;
    }

    /** 启动前把关：空间不够直接说清楚；移动数据下大文件先问一句 */
    private static void gateStart(final Activity act, final Info info, String name,
                                  final Runnable launch, final String rawUrl,
                                  final String disposition, final String mime) {
        final long need = info.size > 0 ? info.size : 0;
        if (need > 0) {
            try {
                File dir = FileStore.outDir(act);
                android.os.StatFs st = new android.os.StatFs(dir.getAbsolutePath());
                long free = st.getAvailableBytes();
                if (free < need + 32L * 1024 * 1024) {
                    final long f = free;
                    act.runOnUiThread(() -> toast(act, String.format(Locale.US,
                            I18n.t("存储空间不够：要 %.1f MB，只剩 %.1f MB，先清点空间"), need / 1048576.0, f / 1048576.0)));
                    return;
                }
            } catch (Throwable ignored) {}
        }
        if (need > 5L * 1024 * 1024 && isMetered(act)) {
            act.runOnUiThread(() -> {
                try {
                    new AlertDialog.Builder(act)
                            .setTitle(I18n.t("正在用移动数据"))
                            .setMessage(String.format(Locale.US,
                                    I18n.t("这个文件 %.1f MB，下完大概吃掉同样多的流量。"), need / 1048576.0))
                            .setPositiveButton(I18n.t("就用流量下"), (d, w) -> new Thread(launch).start())
                            .setNeutralButton(I18n.t("交给系统下载"), (d, w) -> startSystem(act, rawUrl, disposition, mime))
                            .setNegativeButton(I18n.t("取消"), null)
                            .show();
                } catch (Throwable t) {
                    new Thread(launch).start();
                }
            });
            return;
        }
        launch.run();
    }

    private static boolean isMetered(android.content.Context c) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    c.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) return false;
            if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false;
            return !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Throwable t) {
            return false;
        }
    }

    // ===================== 直链解析 =====================

    static Info resolve(String url, String referer, String ua, String cookie) {
        String cacheKey = url + "|" + (referer == null ? "" : referer);
        Info cached = CACHE.get(cacheKey);
        if (cached != null && System.currentTimeMillis() - cached.at < CACHE_TTL) return cached;
        String useUa = (ua == null || ua.trim().isEmpty()) ? DEFAULT_UA : ua;
        Info fresh = resolve0(url, referer, useUa, cookie);
        String firstErr = null;

        // 被防盗链挡了（401/403）就换姿势再来，别一次失败就回落系统下载
        String err = fresh.error == null ? "" : fresh.error;
        if (err.contains("401") || err.contains("403")) {
            firstErr = err;
            Info alt = resolve0(url, "", useUa, cookie);                       // 1) 干脆不带 Referer
            if (alt.error == null && alt.url != null) fresh = alt;
            else if (referer != null && !referer.isEmpty()) {
                String origin = originOf(referer);
                if (!origin.isEmpty()) {
                    alt = resolve0(url, origin, useUa, cookie);                // 2) 只带站点根当 Referer
                    if (alt.error == null && alt.url != null) fresh = alt;
                }
            }
            if ((fresh.error != null) && DEFAULT_UA.equals(useUa) == false) {
                Info desktop = resolve0(url, referer, DEFAULT_UA, cookie);     // 3) 换标准移动 UA
                if (desktop.error == null && desktop.url != null) fresh = desktop;
            }
        }
        if (fresh.url != null) {
            if (firstErr != null) {
                fresh.chain.add(0, I18n.t("首个请求被拒（") + firstErr + I18n.t("），已自动换 Referer/UA 重试后抓到"));
            }
            fresh.at = System.currentTimeMillis();
            if (CACHE.size() > 40) CACHE.clear();
            CACHE.put(cacheKey, fresh);
        }
        return fresh;
    }

    /** 不吃缓存：直链过期重取时必须拿新的 */
    static Info resolveFresh(String url, String referer, String ua, String cookie) {
        Info fresh = resolve0(url, referer, ua, cookie);
        if (fresh != null && fresh.url != null) {
            fresh.at = System.currentTimeMillis();
            CACHE.put(url + "|" + (referer == null ? "" : referer), fresh);
        }
        return fresh;
    }

    private static Info resolve0(String url, String referer, String ua, String cookie) {
        Info info = new Info();
        info.size = -1;
        String cur = url;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(cur).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(12000);
                c.setReadTimeout(15000);
                c.setRequestMethod("GET");
                // 只要头不要体：Range 0-0 能拿到 Content-Range（总长度）又不把整个文件拉下来
                c.setRequestProperty("Range", "bytes=0-0");
                c.setRequestProperty("Accept-Encoding", "identity");
                if (ua != null && !ua.isEmpty()) c.setRequestProperty("User-Agent", ua);
                if (referer != null && !referer.isEmpty()) c.setRequestProperty("Referer", referer);
                if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);

                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) {
                        info.error = I18n.t("跳转没给地址");
                        return info;
                    }
                    String next = new URL(new URL(cur), loc).toString();
                    info.chain.add(I18n.t("第 ") + (info.hops + 1) + I18n.t(" 跳 · ") + code + " → " + next);
                    cur = next;
                    info.hops++;
                    c.disconnect();
                    continue;
                }
                if (code != 200 && code != 206) {
                    info.error = "HTTP " + code;
                    info.chain.add(I18n.t("最终 · ") + code + " · " + cur
                            + (code == 403 || code == 401 ? I18n.t("（被防盗链拦了，已试过换 Referer/UA）") : ""));
                    return info;
                }
                info.url = cur;
                info.mime = c.getContentType();
                String cd = c.getHeaderField("Content-Disposition");
                long len = c.getContentLengthLong();
                if (code == 206) {
                    info.ranged = true;
                    String cr = c.getHeaderField("Content-Range"); // bytes 0-0/1234567
                    long total = parseTotal(cr);
                    if (total > 0) len = total;
                } else {
                    String ar = c.getHeaderField("Accept-Ranges");
                    info.ranged = ar != null && ar.toLowerCase(Locale.US).contains("bytes");
                }
                info.size = len;
                info.chain.add(I18n.t("最终 · ") + code + " · " + cur);
                info.chain.add(I18n.t("类型 ") + (info.mime == null ? I18n.t("未知") : info.mime)
                        + I18n.t(" · 大小 ") + (len > 0 ? String.format(Locale.US, "%.2f MB", len / 1048576.0) : I18n.t("未知"))
                        + " · " + (info.ranged ? I18n.t("服务器支持分段（可多线程）") : I18n.t("不支持分段（只能单连接）")));
                info.name = URLUtil.guessFileName(cur, cd, info.mime);
                if (info.name != null) info.name = sanitize(info.name);
                return info;
            } catch (Throwable t) {
                info.error = brief(t);
                return info;
            } finally {
                if (c != null) {
                    try { c.disconnect(); } catch (Throwable ignored) {}
                }
            }
        }
        info.error = I18n.t("跳转太多（超过 8 次）");
        return info;
    }

    private static long parseTotal(String contentRange) {
        if (contentRange == null) return -1;
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash == contentRange.length() - 1) return -1;
        try { return Long.parseLong(contentRange.substring(slash + 1).trim()); }
        catch (Throwable t) { return -1; }
    }

    private static String brief(Throwable e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        if (m.contains("Unable to resolve host")) return I18n.t("域名解析失败");
        if (e instanceof java.net.SocketTimeoutException) return I18n.t("连接超时");
        if (m.contains("Cleartext")) return I18n.t("明文 HTTP 被系统拦了");
        return m.length() > 50 ? m.substring(0, 50) : m;
    }

    static String sanitize(String name) {
        String n = name.replace('/', '_').replace('\\', '_').replace(':', '_')
                .replace('*', '_').replace('?', '_').replace('"', '_')
                .replace('<', '_').replace('>', '_').replace('|', '_');
        n = n.replace("..", "_").trim();
        if (n.isEmpty()) n = "download.bin";
        if (n.length() > 120) {
            String ext = "";
            int dot = n.lastIndexOf('.');
            if (dot > 0) ext = n.substring(dot);
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n;
    }

    static String safeCookie(String url) {
        try { return CookieManager.getInstance().getCookie(url); }
        catch (Throwable t) { return null; }
    }

    // ===================== 下载完成后 =====================

    private static void afterDone(Activity act, File f) {
        if (f == null || !f.exists()) {
            toast(act, I18n.t("下载完成但文件不见了：") + (f == null ? "?" : f.getAbsolutePath()));
            return;
        }
        String n = f.getName().toLowerCase(Locale.US);
        if (!n.endsWith(".apk")) {
            toast(act, I18n.t("下载完成：") + f.getName() + " · " + (f.length() / 1048576) + " MB");
            return;
        }
        try {
            if (ShizukuManager.canSilentInstall()) {
                toast(act, I18n.t("安装包下好了，正在静默安装：") + f.getName());
                new Thread(() -> {
                    String r = ShizukuManager.installApk(act, f);
                    boolean ok = r != null && r.startsWith("成功");
                    act.runOnUiThread(() -> toast(act,
                            ok ? I18n.t("已装好：") + f.getName() : I18n.t("静默安装没成功，弹安装器：") + r));
                    if (!ok) act.runOnUiThread(() -> openInstaller(act, f));
                }, "ik-browser-install").start();
                return;
            }
        } catch (Throwable ignored) {}
        openInstaller(act, f);
    }

    private static void openInstaller(Activity act, File f) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(IkFileProvider.uriFor(act, f), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            toast(act, I18n.t("已拉起安装器；若提示未知来源，允许 IK工具箱 安装应用即可"));
        } catch (Throwable t) {
            toast(act, I18n.t("打不开安装器：") + t.getClass().getSimpleName());
        }
    }

    // ===================== 兜底：系统下载 =====================

    static void startSystem(Activity act, String url, String disposition, String mime) {
        try {
            String fileName = URLUtil.guessFileName(url, disposition, mime);
            android.app.DownloadManager.Request req =
                    new android.app.DownloadManager.Request(Uri.parse(url));
            if (mime != null) req.setMimeType(mime);
            req.setTitle(fileName);
            req.setDescription(I18n.t("IK 浏览器下载"));
            req.setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS, fileName);
            String cookie = safeCookie(url);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            android.app.DownloadManager dm =
                    (android.app.DownloadManager) act.getSystemService(Activity.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(req);
                toast(act, I18n.t("已交给系统下载：") + fileName);
            }
        } catch (Throwable t) {
            toast(act, I18n.t("下载失败：") + t.getClass().getSimpleName());
        }
    }

    private static void toast(android.content.Context c, String msg) {
        try { Toast.makeText(c, msg, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
    }
}
