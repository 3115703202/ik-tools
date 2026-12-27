package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.StatFs;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 扩展包管理：本体只保留小体积代码，LENS / 物体识别 / 房型库 / 内核 / 黄历 /
 * 世界大战 / 3D 枪战 / 归属地都按需下载 zip，解压到 files/plugins/&lt;id&gt;/。
 *
 * 5.5.10：
 *  - 插件清单 plugins.json 动态化，ECDSA 签名校验，失败自动回退内置清单。
 *  - 下载支持 Range 断点续传、双地址重试、仅 Wi-Fi、前台服务队列。
 *  - 安装改为 staging → backup → 原子替换，失败回滚；解压前做空间和 zip 炸弹限制。
 */
public final class PluginManager {

    private PluginManager() {}

    public static final String EXTRA_PLUGIN = "plugin_id";
    public static final String PREFS = "ik_prefs";
    public static final String KEY_WIFI_ONLY = "plugin_wifi_only";

    /** 插件清单签名公钥（ECDSA P-256，X.509 DER Base64）。 */
    private static final String CATALOG_PUBKEY =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEcjf35yl/FKTknTdFQ+bSiKy/4CgCtVh7c0YgRb6WP4BArOt+beO7dOfXXwK4KUAiy0ftVpbh4PJ5Ho4T7ew11g==";

    private static final String[] CATALOG_URLS = {
            "https://3115703202.github.io/ik-tools/plugins.json",
            "https://raw.githubusercontent.com/3115703202/ik-tools/main/plugins.json"
    };

    private static final long MAX_ZIP_BYTES = 360L * 1024L * 1024L;
    private static final long MAX_UNZIP_BYTES = 512L * 1024L * 1024L;
    private static final int MAX_ZIP_ENTRIES = 6000;
    private static final long ZIP_RATIO_LIMIT = 220L;

    public static final class Plugin {
        public final String id;
        public final String name;
        public final String desc;
        public final long bytes;
        public final String md5;
        public final String url;
        public final String mirror;
        public final String version;
        public final int minApp;
        public final String deps;

        Plugin(String id, String name, String desc, long bytes, String md5,
               String url, String mirror, String version, int minApp, String deps) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.bytes = bytes;
            this.md5 = md5 == null ? "" : md5.toLowerCase(Locale.US);
            this.url = url;
            this.mirror = mirror;
            this.version = version == null ? "1.0" : version;
            this.minApp = minApp;
            this.deps = deps == null ? "" : deps;
        }

        public boolean compatible(int appCode) {
            return minApp <= 0 || appCode >= minApp;
        }

        public String[] urls() {
            if (mirror == null || mirror.trim().isEmpty() || mirror.equals(url)) {
                return new String[]{url};
            }
            return new String[]{url, mirror.trim()};
        }
    }

    /** 内置清单：网络失败或签名不通过时仍然可用。 */
    private static final Plugin[] BUILTIN = {
            new Plugin("lens", I18n.t("看见 LENS 视觉包"),
                    I18n.t("上帝之眼网页版 · 三个本地视觉模型 · 摄像头推理"),
                    10590945L, "fd429daa160c69e0111a77f4dde5d739", "https://aka.doubaocdn.com/s/9RWH6TN5pA", Links.PLUGIN_MIRROR + "lens-1.1.zip", "1.1", 350, ""),
            new Plugin("objdetect", I18n.t("物体识别模型包"),
                    I18n.t("COCO 检测 + MobileNet 分类 · 人物/车辆/常见物体"),
                    6179448L, "872499cad5a415e219ffe30ac2347208", "https://aka.doubaocdn.com/s/eFM5h42yO9", Links.PLUGIN_MIRROR + "objdetect-1.0.zip", "1.0", 350, ""),
            new Plugin("shikong", I18n.t("失控进化房型库"),
                    I18n.t("Rust 房型检索网页 · 离线单页 · 收藏与搜索"),
                    4634865L, "43e9ab680bbcbaeabc100cb74976329f", "https://aka.doubaocdn.com/s/eWeArN9Lgl", Links.PLUGIN_MIRROR + "shikong-1.0.zip", "1.0", 350, ""),
            new Plugin("core", I18n.t("内置特权核心"),
                    I18n.t("基于 Stellar 的 ADB 核心 APK · 无线调试 / Root 启动"),
                    4494598L, "ea5907aaa54cc5230dc20616782e688e", "https://aka.doubaocdn.com/s/3fikxlk8NT", Links.PLUGIN_MIRROR + "core-1.0.zip", "1.0", 350, ""),
            new Plugin("almanac", I18n.t("黄历 1900–2100"),
                    I18n.t("201 年农历干支 / 宜忌 / 冲煞 / 吉时数据"),
                    1948370L, "015656c5f30d02ac1d07ab252b3934ec", "https://aka.doubaocdn.com/s/FOpC9IghBh", Links.PLUGIN_MIRROR + "almanac-1.0.zip", "1.0", 350, ""),
            new Plugin("worldwar", I18n.t("世界大战"),
                    I18n.t("真实地图四时代 · 历史事件链 · 科技树 / 内政 / 将领"),
                    696021L, "42fca63f79faddf61b36975db68f2703", "https://aka.doubaocdn.com/s/851WzvtB7A", Links.PLUGIN_MIRROR + "worldwar-9.27.0.zip", "9.27.0", 350, ""),
            new Plugin("cube", I18n.t("魔方还原器 · 齿轮/金字塔"),
                    I18n.t("二阶至五阶 · 齿轮魔方 · 金字塔魔方 · 3D 上色 · 拍照 · 操作记录还原"),
                    228841L, "2ee4fab76133d45cf9ddee5d7121b3a2", "https://aka.doubaocdn.com/s/DdnG2ekhjK", Links.PLUGIN_MIRROR + "cube-1.4.5.zip", "1.4.5", 385, ""),
            new Plugin("fps", I18n.t("3D 枪战"),
                    I18n.t("Three.js 真 3D · 三兵种 / 爆头 / 掉落 / 雷达"),
                    487916L, "f1d5feba910f9c107104f14bcd069323", "https://aka.doubaocdn.com/s/cIWU2dlufQ", Links.PLUGIN_MIRROR + "fps-1.6.zip", "1.6", 350, ""),
            new Plugin("house3d", I18n.t("3D 建家模拟器"),
                    I18n.t("Rust 真表 · 真 3D 蜂窝/炮塔/拆家 · 实战推演与施工清单"),
                    253584L, "f904ac8eb2a0af68bbbb8ed8aae947b5", "https://aka.doubaocdn.com/s/Jqyel9ii5A", Links.PLUGIN_MIRROR + "house3d-1.14.0.zip", "1.14.0", 350, ""),
            new Plugin("phonelookup", I18n.t("手机归属地库"),
                    I18n.t("离线号段库 · 省市 / 运营商 / 区号查询"),
                    1146013L, "af8fe5de8603785dd80db0f22630c629", "https://aka.doubaocdn.com/s/UQ7AezZMMv", Links.PLUGIN_MIRROR + "phonelookup-1.0.zip", "1.0", 350, "")
    };

    /** 当前生效清单；可被签名 plugins.json 热替换。 */
    public static volatile Plugin[] CATALOG = BUILTIN;

    public interface CatalogCallback {
        void onCatalog(boolean updated, String message);
    }

    public static Plugin find(String id) {
        if (id == null) return null;
        for (Plugin p : CATALOG) if (p.id.equals(id)) return p;
        return null;
    }

    public static int appCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return Integer.MAX_VALUE;
        }
    }

    /** 读取本地缓存清单；启动时调用。 */
    public static void loadCatalog(Context c) {
        File f = new File(c.getFilesDir(), "plugins.json");
        if (!f.isFile()) return;
        try {
            String payload = verifySignedPayload(readText(f, 2 * 1024 * 1024));
            if (payload == null) return;
            Plugin[] list = parseCatalog(c, payload);
            if (list.length > 0) CATALOG = list;
        } catch (Throwable ignored) {
        }
    }

    /** 后台刷新签名清单；失败保留内置/缓存清单。 */
    public static void refreshCatalog(Context c, CatalogCallback cb) {
        String err = I18n.t("清单暂不可用");
        for (String base : CATALOG_URLS) {
            HttpURLConnection conn = null;
            try {
                URL u = new URL(base + "?ts=" + System.currentTimeMillis());
                conn = (HttpURLConnection) u.openConnection();
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(9000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "IKToolbox/plugins");
                conn.setRequestProperty("Cache-Control", "no-cache");
                int code = conn.getResponseCode();
                if (code != 200) {
                    err = "HTTP " + code;
                    continue;
                }
                String text = readText(conn.getInputStream(), 2 * 1024 * 1024);
                String payload = verifySignedPayload(text);
                if (payload == null) {
                    err = I18n.t("签名校验失败");
                    continue;
                }
                Plugin[] list = parseCatalog(c, payload);
                if (list.length == 0) {
                    err = I18n.t("清单为空");
                    continue;
                }
                CATALOG = list;
                writeAtomic(new File(c.getFilesDir(), "plugins.json"), text.getBytes(StandardCharsets.UTF_8));
                if (cb != null) cb.onCatalog(true, I18n.t("已更新 ") + list.length + I18n.t(" 个扩展"));
                return;
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        if (cb != null) cb.onCatalog(false, err);
    }

    private static String verifySignedPayload(String wrapper) {
        try {
            JSONObject jo = new JSONObject(wrapper);
            String payload = jo.optString("payload", "");
            String sig = jo.optString("signature", "");
            if (payload.isEmpty() || sig.isEmpty()) return null;
            byte[] payloadBytes = Base64.decode(payload, Base64.DEFAULT);
            byte[] sigBytes = Base64.decode(sig, Base64.DEFAULT);
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(
                    new X509EncodedKeySpec(Base64.decode(CATALOG_PUBKEY, Base64.DEFAULT)));
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initVerify(key);
            s.update(payloadBytes);
            if (!s.verify(sigBytes)) return null;
            return new String(payloadBytes, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Plugin[] parseCatalog(Context c, String payload) throws Exception {
        JSONObject root = new JSONObject(payload);
        JSONArray arr = root.optJSONArray("plugins");
        if (arr == null) return new Plugin[0];
        int myCode = appCode(c);
        List<Plugin> out = new ArrayList<>();
        Pattern idOk = Pattern.compile("[a-z0-9_-]{1,32}");
        Pattern md5Ok = Pattern.compile("[0-9a-fA-F]{32}");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "").trim();
            String name = o.optString("name", id).trim();
            String desc = o.optString("desc", "").trim();
            String url = o.optString("url", "").trim();
            String mirror = o.optString("url2", o.optString("mirror", "")).trim();
            String md5 = o.optString("md5", "").trim();
            long bytes = o.optLong("size", o.optLong("bytes", 0));
            int minApp = o.optInt("minApp", o.optInt("minAppCode", 0));
            String version = o.optString("version", "1.0");
            String deps = o.optString("deps", o.optString("dependencies", ""));
            if (!idOk.matcher(id).matches()) continue;
            if (!url.startsWith("http")) continue;
            if (!mirror.isEmpty() && !mirror.startsWith("http")) mirror = "";
            if (!md5Ok.matcher(md5).matches()) continue;
            if (bytes <= 0) continue;
            if (minApp > 0 && minApp > myCode) continue;
            out.add(new Plugin(id, name, desc, bytes, md5, url, mirror, version, minApp, deps));
        }
        return out.toArray(new Plugin[0]);
    }

    public static File dir(Context c, String id) {
        return new File(c.getFilesDir(), "plugins/" + id);
    }

    private static File pluginsRoot(Context c) {
        return new File(c.getFilesDir(), "plugins");
    }

    /** 已安装扩展包里的文件；没有返回 null。 */
    public static File file(Context c, String id, String rel) {
        if (rel == null) return null;
        File root = dir(c, id);
        File f = new File(root, rel);
        try {
            String rootPath = root.getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(rootPath)) return null;
        } catch (IOException e) {
            return null;
        }
        return f.isFile() ? f : null;
    }

    /** 扩展包文件优先，找不到再回退旧版 assets。 */
    public static InputStream open(Context c, String id, String rel) throws IOException {
        File f = file(c, id, rel);
        if (f != null) return new BufferedInputStream(new FileInputStream(f));
        return c.getAssets().open(rel);
    }

    /** 用于 WebView 的 file:// 地址；未安装返回 null。 */
    public static String fileUrl(Context c, String id, String rel) {
        File f = file(c, id, rel);
        if (f == null) return null;
        return "file://" + f.getAbsolutePath();
    }

    public static boolean isInstalled(Context c, String id) {
        File marker = new File(dir(c, id), ".installed");
        return marker.isFile();
    }

    public static String installedVersion(Context c, String id) {
        File marker = new File(dir(c, id), ".installed");
        if (!marker.isFile()) return "";
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(new FileInputStream(marker), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("version=")) return line.substring(8).trim();
            }
        } catch (Throwable ignored) {}
        return "1.0";
    }

    public static boolean needsUpdate(Context c, Plugin p) {
        return p != null && isInstalled(c, p.id)
                && compareVersion(p.version, installedVersion(c, p.id)) > 0;
    }

    /** 语义化版本比较：只比较数字段，1.1 > 1.0.9，7.0.0 > 6.8.0；非数字段忽略。 */
    private static int compareVersion(String a, String b) {
        String[] aa = String.valueOf(a == null ? "" : a).replaceAll("^[vV]", "").split("[^0-9]+");
        String[] bb = String.valueOf(b == null ? "" : b).replaceAll("^[vV]", "").split("[^0-9]+");
        int n = Math.max(aa.length, bb.length);
        for (int i = 0; i < n; i++) {
            int x = 0, y = 0;
            try { if (i < aa.length && !aa[i].isEmpty()) x = Integer.parseInt(aa[i]); } catch (Throwable ignored) {}
            try { if (i < bb.length && !bb[i].isEmpty()) y = Integer.parseInt(bb[i]); } catch (Throwable ignored) {}
            if (x != y) return x > y ? 1 : -1;
        }
        return 0;
    }

    public static long installedBytes(Context c, String id) {
        return isInstalled(c, id) ? sizeOf(dir(c, id)) : 0L;
    }

    public static long totalInstalledBytes(Context c) {
        long n = 0;
        for (Plugin p : CATALOG) n += installedBytes(c, p.id);
        return n;
    }

    public static String formatSize(long n) {
        if (n >= 1024L * 1024L * 1024L) return String.format(Locale.US, "%.2f GB", n / 1073741824.0);
        if (n >= 1024L * 1024L) return String.format(Locale.US, "%.1f MB", n / 1048576.0);
        if (n >= 1024L) return String.format(Locale.US, "%.0f KB", n / 1024.0);
        return n + " B";
    }

    public static String md5(File f) {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean isWifiConnected(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            NetworkCapabilities cap = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return cap != null && (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean wifiOnly(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WIFI_ONLY, true);
    }

    public static void setWifiOnly(Context c, boolean v) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WIFI_ONLY, v).apply();
    }

    public static long freeBytes(Context c) {
        try {
            StatFs s = new StatFs(c.getFilesDir().getAbsolutePath());
            return s.getAvailableBytes();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void requireSpace(Context c, long need, String what) throws IOException {
        long free = freeBytes(c);
        if (free > 0 && free < need) {
            throw new IOException(what + I18n.t("空间不足：需要 ") + formatSize(need) + I18n.t("，可用 ") + formatSize(free));
        }
    }

    /** 下载并安装。必须在后台线程调用。 */
    public static void downloadAndInstall(Context c, Plugin p, Progress cb) throws Exception {
        if (p == null) throw new IOException(I18n.t("未知扩展包"));
        if (p.url == null || !p.url.startsWith("http")) throw new IOException(I18n.t("下载地址未配置"));
        if (!p.compatible(appCode(c))) throw new IOException(I18n.t("需要先升级 IK 本体"));
        requireSpace(c, p.bytes * 2 + 16L * 1024L * 1024L, I18n.t("下载"));

        File part = new File(c.getCacheDir(), "ikplugin-" + p.id + "-" + safe(p.md5) + ".part");
        String last = I18n.t("下载失败");
        String[] urls = p.urls();
        for (int attempt = 0; attempt < 3; attempt++) {
            String url = urls[attempt % urls.length];
            try {
                downloadOnce(c, p, url, part, cb);
                if (p.md5 != null && !p.md5.isEmpty()) {
                    String got = md5(part);
                    if (!p.md5.equalsIgnoreCase(got)) {
                        deleteRecursively(part);
                        throw new IOException(I18n.t("MD5 校验失败，请重试"));
                    }
                }
                installZip(c, p, part);
                deleteRecursively(part);
                return;
            } catch (Exception e) {
                last = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (attempt < 2) {
                    try { Thread.sleep(1500L * (attempt + 1)); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException(I18n.t("已取消"));
                    }
                }
            }
        }
        throw new IOException(last);
    }

    private static void downloadOnce(Context c, Plugin p, String url, File part, Progress cb) throws Exception {
        HttpURLConnection conn = null;
        try {
            long have = part.isFile() ? part.length() : 0L;
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(45000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "IKToolbox/" + appCode(c));
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-");
            int code = conn.getResponseCode();
            if (code == 416) {
                deleteRecursively(part);
                throw new IOException(I18n.t("续传位置失效，请重试"));
            }
            if (code != 200 && code != 206) throw new IOException("HTTP " + code);
            if (code == 200 && have > 0) {
                deleteRecursively(part);
                have = 0L;
            }
            long len = conn.getContentLengthLong();
            long total = len > 0 ? len + (code == 206 ? have : 0L) : p.bytes;
            if (total > MAX_ZIP_BYTES) throw new IOException(I18n.t("插件包超过大小上限"));
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(part, code == 206 && have > 0))) {
                byte[] buf = new byte[64 * 1024];
                long done = code == 206 ? have : 0L;
                if (cb != null && done > 0) cb.onProgress(done, total);
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                    done += r;
                    if (p.bytes > 0 && done > p.bytes + 1024 * 1024) throw new IOException(I18n.t("下载内容超过清单大小"));
                    if (cb != null) cb.onProgress(done, total);
                }
            }
            if (!part.isFile() || part.length() == 0) throw new IOException(I18n.t("下载为空"));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 解压到 staging，校验后整体替换；失败自动回滚到上一版。 */
    public static void installZip(Context c, String id, File zip) throws IOException {
        Plugin p = find(id);
        if (p == null) throw new IOException(I18n.t("未知扩展包"));
        installZip(c, p, zip);
    }

    public static void installZip(Context c, Plugin p, File zip) throws IOException {
        if (zip == null || !zip.isFile()) throw new IOException(I18n.t("安装包不存在"));
        if (zip.length() <= 0 || zip.length() > MAX_ZIP_BYTES) throw new IOException(I18n.t("安装包大小异常"));
        recoverPending(c, p.id);

        File root = pluginsRoot(c);
        if (!root.exists() && !root.mkdirs()) throw new IOException(I18n.t("无法创建插件目录"));
        File staging = new File(root, ".staging-" + p.id);
        deleteRecursively(staging);
        if (!staging.mkdirs()) throw new IOException(I18n.t("无法创建临时目录"));
        String tmpRoot = staging.getCanonicalPath() + File.separator;
        long total = 0;
        int entries = 0;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ZIP_ENTRIES) throw new IOException(I18n.t("压缩包文件数异常"));
                String name = e.getName();
                if (name == null || name.isEmpty()) continue;
                name = name.replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) throw new IOException(I18n.t("压缩包路径异常"));
                File out = new File(staging, name);
                if (!out.getCanonicalPath().startsWith(tmpRoot)) throw new IOException(I18n.t("压缩包路径越界"));
                if (e.isDirectory()) {
                    if (!out.exists() && !out.mkdirs()) throw new IOException(I18n.t("无法创建目录"));
                } else {
                    long declared = e.getSize();
                    if (declared > 0 && e.getCompressedSize() > 0
                            && declared / Math.max(1L, e.getCompressedSize()) > ZIP_RATIO_LIMIT) {
                        throw new IOException(I18n.t("压缩包压缩比异常"));
                    }
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException(I18n.t("无法创建目录"));
                    try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                        byte[] buf = new byte[64 * 1024];
                        int r;
                        while ((r = zis.read(buf)) > 0) {
                            total += r;
                            if (total > MAX_UNZIP_BYTES) throw new IOException(I18n.t("解压后体积超过上限"));
                            os.write(buf, 0, r);
                        }
                    }
                }
                zis.closeEntry();
            }
        } catch (IOException e) {
            deleteRecursively(staging);
            throw e;
        }
        requireSpace(c, total / 2 + 32L * 1024L * 1024L, I18n.t("安装"));
        writeMarker(staging, p);

        File dest = dir(c, p.id);
        File backup = new File(root, ".backup-" + p.id);
        deleteRecursively(backup);
        if (dest.exists() && !dest.renameTo(backup)) {
            deleteRecursively(staging);
            throw new IOException(I18n.t("无法备份旧版本"));
        }
        if (!staging.renameTo(dest)) {
            if (backup.exists()) backup.renameTo(dest);
            deleteRecursively(staging);
            throw new IOException(I18n.t("无法替换插件目录"));
        }
        deleteRecursively(backup);
    }

    private static void writeMarker(File dir, Plugin p) throws IOException {
        try (FileOutputStream fo = new FileOutputStream(new File(dir, ".installed"))) {
            fo.write(("installed=" + System.currentTimeMillis() + "\nversion=" + p.version
                    + "\nmd5=" + p.md5 + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 启动/安装前恢复上次中断的替换。 */
    public static void recoverPending(Context c, String id) {
        File root = pluginsRoot(c);
        File dest = dir(c, id);
        File backup = new File(root, ".backup-" + id);
        if (backup.exists()) {
            if (!dest.exists()) backup.renameTo(dest);
            else deleteRecursively(backup);
        }
        deleteRecursively(new File(root, ".staging-" + id));
    }

    public static void recoverAll(Context c) {
        File root = pluginsRoot(c);
        File[] fs = root.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".backup-")) recoverPending(c, n.substring(".backup-".length()));
            else if (n.startsWith(".staging-")) deleteRecursively(f);
        }
    }

    public static void uninstall(Context c, String id) {
        deleteRecursively(dir(c, id));
        File p = new File(c.getCacheDir(), "ikplugin-" + id + "-");
        File[] fs = c.getCacheDir().listFiles();
        if (fs != null) for (File f : fs) {
            if (f.getName().startsWith("ikplugin-" + id + "-") && f.getName().endsWith(".part")) {
                deleteRecursively(f);
            }
        }
        setState(c, id, STATE_NONE, 0, 0, "");
    }

    public static final int STATE_NONE = 0;
    public static final int STATE_QUEUED = 1;
    public static final int STATE_DOWNLOADING = 2;
    public static final int STATE_INSTALLING = 3;
    public static final int STATE_DONE = 4;
    public static final int STATE_FAILED = 5;
    public static final int STATE_WAITING_WIFI = 6;

    public static void setState(Context c, String id, int state, long done, long total, String msg) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        p.edit().putInt("plugin_state_" + id, state)
                .putLong("plugin_done_" + id, done)
                .putLong("plugin_total_" + id, total)
                .putString("plugin_msg_" + id, msg == null ? "" : msg)
                .putLong("plugin_ts_" + id, System.currentTimeMillis()).apply();
    }

    public static int state(Context c, String id) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("plugin_state_" + id, STATE_NONE);
    }

    public static long stateDone(Context c, String id) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("plugin_done_" + id, 0);
    }

    public static long stateTotal(Context c, String id) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("plugin_total_" + id, 0);
    }

    public static String stateMsg(Context c, String id) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("plugin_msg_" + id, "");
    }

    public interface Progress {
        void onProgress(long done, long total);
    }

    private static String safe(String s) {
        if (s == null) return "x";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 12; i++) {
            char ch = s.charAt(i);
            if ((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) b.append(ch);
        }
        return b.length() == 0 ? "x" : b.toString();
    }

    private static String readText(File f, int max) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return readText(in, max);
        }
    }

    private static String readText(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > max) throw new IOException(I18n.t("清单过大"));
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeAtomic(File f, byte[] data) throws IOException {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (f.exists() && !f.delete()) throw new IOException(I18n.t("无法替换清单"));
        if (!tmp.renameTo(f)) throw new IOException(I18n.t("无法写入清单"));
    }

    private static long sizeOf(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long n = 0;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) n += sizeOf(x);
        return n;
    }

    public static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File x : fs) deleteRecursively(x);
        }
        f.delete();
    }
}
