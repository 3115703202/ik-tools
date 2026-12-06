package com.roomarchive.server;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * IK工具箱 · 更新检查公共模块
 * 供「检查更新」页面与主界面启动自检共用：读清单、比对版本、下载、安装。
 */
public class UpdateChecker {

    /** 检查结果（error 非空表示失败） */
    public static class Result {
        public String version = "";
        public int code = 0;
        public String apkUrl = "";
        public String note = "";
        public String error = null;
        /** true 表示来自内置兜底信息（官网不可达时） */
        public boolean fallback = false;
    }

    /** 下载进度回调（0-100；总长未知时为 -1） */
    public interface Progress {
        void onProgress(int percent);
    }

    /** 官网 OTA 地址（GitHub Pages 官网，无水印；国内可达性兜底在 App 内切换逻辑） */
    public static final String OFFICIAL_URL =
            "https://3115703202.github.io/ik-tools/";

    /**
     * 内置兜底更新信息：官网（github.io）在国内偶尔不稳定，检查失败时自动降级到
     * 本组常量，保证用户始终能看到最新版本与可下载的国内直链。
     * 每次发版必须与官网 OTA 标记同步更新。
     */
    public static final String FALLBACK_VERSION = "v5.5.17";
    public static final int FALLBACK_CODE = 358;
    public static final String FALLBACK_URL = "https://aka.doubaocdn.com/s/OTVKM5VCic";
    public static final String FALLBACK_NOTE = "官网暂不可达，已切换到内置更新信息；下载走国内直链（v5.5.17 稳定版）";

    /** 可更新的国内镜像清单：jsDelivr 固定地址，仓库里改 latest.json 就能让旧版拿到最新 APK。 */
    public static final String FALLBACK_MANIFEST =
            "https://3115703202.github.io/ik-tools/latest.json";

    /** 判断是否为官网地址（只有官网失败时才允许降级到内置信息） */
    private static boolean isOfficial(String url) {
        return url != null && (url.contains("github.io") || url.contains("ik-tools"));
    }

    /** 构造一个“内置兜底”结果 */
    static Result fallbackResult() {
        Result remote = readManifest(FALLBACK_MANIFEST + "?ts=" + System.currentTimeMillis());
        if (remote != null) {
            remote.fallback = true;
            remote.note = "官网暂不可达，已切换到国内镜像清单";
            return remote;
        }
        Result r = new Result();
        r.version = FALLBACK_VERSION;
        r.code = FALLBACK_CODE;
        r.apkUrl = FALLBACK_URL;
        r.note = FALLBACK_NOTE;
        r.fallback = true;
        return r;
    }

    /** 读最新清单（给官网失败时用），超时短，读不到就回内置快照。 */
    private static Result readManifest(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(6000);
            c.setRequestProperty("User-Agent", "IKToolbox/update");
            c.connect();
            if (c.getResponseCode() != 200) { c.disconnect(); return null; }
            InputStream is = c.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            c.disconnect();
            JSONObject jo = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            int code = jo.optInt("versionCode", 0);
            String ver = jo.optString("version", "");
            String apk = jo.optString("apkUrl", "");
            if (code > 0 && apk.startsWith("http")) {
                Result r = new Result();
                r.code = code;
                r.version = ver;
                r.apkUrl = apk;
                return r;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 从 SharedPreferences 取用户配置的清单地址；未配置给官网 OTA（也可填局域网 ik-update.json） */
    public static String defaultUrl(Context c) {
        SharedPreferences p = c.getSharedPreferences("ik_prefs", Context.MODE_PRIVATE);
        String saved = p.getString("ota_url", "");
        if (saved != null) {
            String s = saved.trim().toLowerCase(java.util.Locale.US);
            // 旧版误存的本机地址（127.0.0.1/localhost）迁移为官网，避免手机连不上自己
            if (s.startsWith("http://127.") || s.startsWith("http://localhost")
                    || s.startsWith("https://127.") || s.startsWith("https://localhost")) {
                p.edit().remove("ota_url").apply();
                return OFFICIAL_URL;
            }
            if (!saved.trim().isEmpty()) return saved.trim();
        }
        return OFFICIAL_URL;
    }

    /** 官网页面内嵌的 OTA 标记：IK-OTA:VER=v3.0.2|CODE=100|URL=直链 */
    private static final java.util.regex.Pattern OTA_MARK =
            java.util.regex.Pattern.compile(
                    "IK-OTA:VER=(v?[0-9.]+)\\|CODE=(\\d+)\\|URL=(\\S+)");

    /** 阻塞式检查（需在子线程调用）：GET 地址 → 解析 → 拼接相对 apkUrl */
    public static Result check(String url, String myVersion) {
        Result r = new Result();
        try {
            URL u = new URL(url);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "IKToolbox/" + myVersion);
            c.connect();
            int code = c.getResponseCode();
            if (code != 200) {
                c.disconnect();
                // 官网不可达 → 自动降级到内置更新信息，保证用户仍能看到新版本
                if (isOfficial(url)) return fallbackResult();
                r.error = "服务器返回 " + code;
                return r;
            }
            InputStream is = c.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            c.disconnect();
            String body = new String(bos.toByteArray(), "UTF-8");

            // 模式一：官网 HTML 内嵌 OTA 标记（机器可读，随每次发版更新）
            java.util.regex.Matcher m = OTA_MARK.matcher(body);
            if (m.find()) {
                r.version = m.group(1);
                r.code = Integer.parseInt(m.group(2));
                r.apkUrl = m.group(3);
                r.note = "官网发布的新版本";
                return r;
            }

            // 模式二：局域网/自建 JSON 清单（ik-update.json）
            JSONObject jo = new JSONObject(body);
            r.code = jo.optInt("versionCode", 0);
            r.version = jo.optString("version", "");
            r.note = jo.optString("note", "");
            String apk = jo.optString("apkUrl", "");
            if (!apk.startsWith("http") && apk.length() > 0) {
                // 相对路径 → 与清单地址同一主机，部署只需改一个字段
                int slash = url.indexOf("/", 8);
                String base = slash > 0 ? url.substring(0, slash) : url;
                apk = base + "/" + (apk.startsWith("/") ? apk.substring(1) : apk);
            }
            r.apkUrl = apk;
            if (r.code <= 0 || r.apkUrl.length() == 0) {
                r.error = "清单格式不对（缺 versionCode 或 apkUrl）";
            }
            return r;
        } catch (Exception e) {
            // 官网网络异常/被劫持 → 自动降级到内置更新信息；自定义地址失败仍如实报错
            if (isOfficial(url)) return fallbackResult();
            r.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return r;
        }
    }

    /** 检查后的下载地址选择：官网不可达时优先内置国内直链 */
    public static String effectiveApkUrl(Result r) {
        if (r != null && r.fallback && (r.apkUrl == null || r.apkUrl.length() == 0)) {
            return FALLBACK_URL;
        }
        return r == null ? FALLBACK_URL : r.apkUrl;
    }

    /** 阻塞式下载（需在子线程调用）：存到下载目录，返回 APK 文件；失败返回 null。
     *  官网/GitHub 下载失败时自动改用内置国内直链重试一次。 */
    public static File download(Context ctx, String apkUrl, String myVersion, Progress progress) {
        File f = doDownload(ctx, apkUrl, myVersion, progress);
        if (f == null && apkUrl != null && !apkUrl.equals(FALLBACK_URL)) {
            // 主下载地址失败（GitHub 被墙/超时）→ 自动切国内直链
            f = doDownload(ctx, FALLBACK_URL, myVersion, progress);
        }
        return f;
    }

    private static File doDownload(Context ctx, String apkUrl, String myVersion, Progress progress) {
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = ctx.getFilesDir();
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, "ik_toolbox_update.apk");
        File part = new File(dir, "ik_toolbox_update.apk.part");
        try {
            URL u = new URL(apkUrl);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "IKToolbox/" + myVersion);
            // 避免 CDN 返回压缩流导致 Content-Length 与实际落盘长度对不上
            c.setRequestProperty("Accept-Encoding", "identity");
            // 断点续传：上次下到一半的 .part 接着下，弱网不用从头再来
            long have = part.exists() ? part.length() : 0;
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            c.connect();
            int code = c.getResponseCode();
            if (code == 200 && have > 0) {
                // 服务端不支持 Range，只能重下
                if (part.exists()) part.delete();
                have = 0;
            } else if (code != 200 && code != 206) {
                c.disconnect();
                return null;
            }
            long len = c.getContentLength();
            long total = len > 0 ? len + (code == 206 ? have : 0) : 0;
            try (InputStream is = c.getInputStream();
                 FileOutputStream fos = new FileOutputStream(part, code == 206 && have > 0)) {
                byte[] buf = new byte[8192];
                int n;
                long done = code == 206 ? have : 0;
                while ((n = is.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    done += n;
                    if (progress != null) {
                        if (total > 0) progress.onProgress((int) (done * 100 / total));
                        else progress.onProgress(-1);
                    }
                }
                fos.flush();
            }
            c.disconnect();
            if (total > 0 && part.length() != total) {
                // 连接被提前关闭时 InputStream 可能正常 EOF，必须比对 Content-Length
                part.delete();
                return null;
            }
            if (part.length() < 10L * 1024 * 1024) {
                part.delete();
                return null;
            }
            // 落盘后再让 PackageManager 解析一次，截断/损坏/非 IK 包直接判失败，
            // 不再把坏包交给系统安装器（那会只显示“无效安装包”，看不出真实原因）
            PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(part.getAbsolutePath(), 0);
            if (pi == null || !"com.roomarchive.server".equals(pi.packageName)
                    || pi.versionCode <= 0) {
                part.delete();
                return null;
            }
            if (out.exists() && !out.delete()) {
                part.delete();
                return null;
            }
            if (!part.renameTo(out)) {
                part.delete();
                return null;
            }
            return out;
        } catch (Exception e) {
            try { part.delete(); } catch (Throwable ignored) {}
            return null;
        }
    }

    /** 安装 APK：无线调试已授权时优先 Shizuku 静默装，否则走系统安装器。 */
    public static void install(Context ctx, File apk) {
        if (apk == null || !apk.isFile()) {
            android.widget.Toast.makeText(ctx, "安装包不存在，请重新下载", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (ctx.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0) == null) {
            android.widget.Toast.makeText(ctx, "安装包无效（下载不完整），请重新下载", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (ShizukuManager.canSilentInstall()) {
            new Thread(() -> {
                String r = ShizukuManager.installApk(ctx, apk);
                android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                if (r != null && r.startsWith("成功")) {
                    h.post(() -> android.widget.Toast.makeText(ctx,
                            "已用无线调试静默安装，完成后重新打开 IK",
                            android.widget.Toast.LENGTH_LONG).show());
                } else {
                    h.post(() -> android.widget.Toast.makeText(ctx,
                            "无线调试静默安装失败，改用系统安装器：" + r,
                            android.widget.Toast.LENGTH_LONG).show());
                    h.post(() -> {
                        try { installSystem(ctx, apk); }
                        catch (Throwable t) {
                            android.widget.Toast.makeText(ctx, "安装失败：" + t.getMessage(),
                                    android.widget.Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }, "ik-update-shizuku").start();
            return;
        }
        installSystem(ctx, apk);
    }

    private static void installSystem(Context ctx, File apk) {
        try {
            Uri u = Uri.parse("content://com.roomarchive.server.files/dl/" + apk.getName());
            ctx.grantUriPermission(ctx.getPackageName(), u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(u, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(it);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
