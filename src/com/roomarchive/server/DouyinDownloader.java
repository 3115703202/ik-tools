package com.roomarchive.server;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 抖音无水印视频 / 图文原图保存器；写入 IK工具箱 目录并通知相册。 */
public final class DouyinDownloader {

    public interface Listener {
        void onStart(String label);
        void onProgress(int percent, String label);
        void onDone(String message);
        void onError(String message);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private DouyinDownloader() {}

    public static void downloadVideo(final Context ctx, final DouyinParser.Result r, final Listener l) {
        new Thread(() -> {
            try {
                if (r.videoUrl == null || r.videoUrl.length() == 0) throw new Exception(I18n.t("没有解析到视频直链"));
                File dir = FileStore.outDir(ctx);
                File out = uniqueFile(dir, r.safeBaseName() + ".mp4");
                UI.post(() -> l.onStart("无水印视频"));
                downloadTo(r.videoUrl, out, (percent, done, total) ->
                        UI.post(() -> l.onProgress(percent, I18n.t("无水印视频 ") + human(done) + " / " + human(total))));
                scan(ctx, out);
                UI.post(() -> l.onDone(I18n.t("已保存到 IK工具箱：") + out.getName()));
            } catch (Throwable t) {
                UI.post(() -> l.onError(msg(t)));
            }
        }, "dy-video").start();
    }

    public static void downloadImages(final Context ctx, final DouyinParser.Result r, final Listener l) {
        new Thread(() -> {
            try {
                if (r.images.isEmpty()) throw new Exception(I18n.t("这篇图文没有图片"));
                File dir = FileStore.outDir(ctx);
                int n = r.images.size();
                for (int i = 0; i < n; i++) {
                    final int index = i + 1;
                    String ext = extOf(r.images.get(i));
                    File out = uniqueFile(dir, r.safeBaseName() + "_" + index + ext);
                    UI.post(() -> l.onStart("第 " + index + " / " + n + I18n.t(" 张")));
                    downloadTo(r.images.get(i), out, (percent, done, total) -> {
                        int overall = (int) (((index - 1) + Math.max(0, percent) / 100.0) * 100 / n);
                        UI.post(() -> l.onProgress(overall, I18n.t("第 ") + index + " / " + n + I18n.t(" 张")));
                    });
                    scan(ctx, out);
                }
                UI.post(() -> l.onDone(I18n.t("已保存 ") + n + I18n.t(" 张图片到 IK工具箱")));
            } catch (Throwable t) {
                UI.post(() -> l.onError(msg(t)));
            }
        }, "dy-images").start();
    }

    public static void downloadZip(final Context ctx, final DouyinParser.Result r, final Listener l) {
        new Thread(() -> {
            File tmpDir = null;
            try {
                if (r.images.isEmpty()) throw new Exception(I18n.t("这篇图文没有图片"));
                File dir = FileStore.outDir(ctx);
                tmpDir = new File(ctx.getCacheDir(), "dy_zip_" + System.currentTimeMillis());
                if (!tmpDir.exists() && !tmpDir.mkdirs()) throw new Exception(I18n.t("无法创建临时目录"));
                int n = r.images.size();
                File[] parts = new File[n];
                for (int i = 0; i < n; i++) {
                    final int index = i + 1;
                    parts[i] = new File(tmpDir, String.format(Locale.US, "%02d", index) + extOf(r.images.get(i)));
                    UI.post(() -> l.onStart("打包第 " + index + " / " + n + I18n.t(" 张")));
                    downloadTo(r.images.get(i), parts[i], (percent, done, total) -> {
                        int overall = (int) (((index - 1) + Math.max(0, percent) / 100.0) * 80 / n);
                        UI.post(() -> l.onProgress(overall, I18n.t("打包第 ") + index + " / " + n + I18n.t(" 张")));
                    });
                }
                File zip = uniqueFile(dir, r.safeBaseName() + ".zip");
                UI.post(() -> l.onProgress(82, I18n.t("正在压缩 ") + n + I18n.t(" 张图片")));
                try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip))) {
                    byte[] buf = new byte[32 * 1024];
                    for (int i = 0; i < n; i++) {
                        ZipEntry e = new ZipEntry(parts[i].getName());
                        zos.putNextEntry(e);
                        try (InputStream in = new java.io.FileInputStream(parts[i])) {
                            int len;
                            while ((len = in.read(buf)) > 0) zos.write(buf, 0, len);
                        }
                        zos.closeEntry();
                        final int p = 82 + (i + 1) * 16 / n;
                        final int idx = i + 1;
                        UI.post(() -> l.onProgress(p, I18n.t("压缩 ") + idx + " / " + n));
                    }
                }
                scan(ctx, zip);
                UI.post(() -> l.onDone(I18n.t("已保存 ZIP：") + zip.getName()));
            } catch (Throwable t) {
                UI.post(() -> l.onError(msg(t)));
            } finally {
                deleteTree(tmpDir);
            }
        }, "dy-zip").start();
    }

    // ------------------------------------------------------------------

    private interface ByteProgress {
        void on(int percent, long done, long total);
    }

    private static void downloadTo(String urlStr, File dest, ByteProgress cb) throws Exception {
        HttpURLConnection c = null;
        FileOutputStream fos = null;
        InputStream is = null;
        try {
            c = (HttpURLConnection) new URL(urlStr.replace(" ", "%20")).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", DouyinParser.UA);
            c.setRequestProperty("Referer", "https://www.douyin.com/");
            c.setRequestProperty("Cache-Control", "no-cache");
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.connect();
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new Exception(I18n.t("服务器返回 HTTP ") + code);
            String type = c.getContentType();
            long total = c.getContentLengthLong();
            if (type != null && type.toLowerCase(Locale.US).contains("text/html")
                    && (total <= 0 || total < 300 * 1024)) {
                throw new Exception(I18n.t("返回的是网页不是文件，链接可能已失效"));
            }
            is = c.getInputStream();
            fos = new FileOutputStream(dest);
            byte[] buf = new byte[32 * 1024];
            long done = 0, last = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 220) {
                    last = now;
                    int p = total > 0 ? (int) Math.min(99, done * 100 / total) : -1;
                    cb.on(p, done, total);
                }
            }
            fos.flush();
            if (done <= 0) throw new Exception(I18n.t("下载到 0 字节，链接可能已失效"));
            cb.on(100, done, total > 0 ? total : done);
        } catch (Throwable t) {
            try { if (fos != null) fos.close(); } catch (Throwable ignored) {}
            fos = null;
            if (dest.exists()) dest.delete();
            throw t;
        } finally {
            try { if (fos != null) fos.close(); } catch (Throwable ignored) {}
            try { if (is != null) is.close(); } catch (Throwable ignored) {}
            try { if (c != null) c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static void scan(Context ctx, File f) {
        try {
            MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, null, null);
        } catch (Throwable ignored) {}
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            File n = new File(dir, base + "_" + i + ext);
            if (!n.exists()) return n;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    private static String extOf(String url) {
        try {
            String p = new URL(url).getPath().toLowerCase(Locale.US);
            int dot = p.lastIndexOf('.');
            if (dot >= 0) {
                String e = p.substring(dot);
                if (e.matches("\\.(jpg|jpeg|png|webp|gif|heic|bmp)")) return e;
            }
        } catch (Throwable ignored) {}
        return ".jpg";
    }

    private static String human(long n) {
        if (n <= 0) return I18n.t("未知大小");
        if (n < 1024 * 1024) return String.format(Locale.US, "%.0f KB", n / 1024.0);
        return String.format(Locale.US, "%.1f MB", n / 1024.0 / 1024.0);
    }

    private static String msg(Throwable t) {
        String m = t == null ? null : t.getMessage();
        if (m == null || m.trim().length() == 0) m = t == null ? I18n.t("未知错误") : t.getClass().getSimpleName();
        return m;
    }

    private static void deleteTree(File f) {
        if (f == null) return;
        try {
            File[] fs = f.listFiles();
            if (fs != null) for (File x : fs) deleteTree(x);
            f.delete();
        } catch (Throwable ignored) {}
    }
}
