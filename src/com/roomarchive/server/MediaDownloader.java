package com.roomarchive.server;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 七平台媒体保存器：图片、图文 ZIP、视频、B站 DASH 合轨、动图、明文 HLS。 */
public final class MediaDownloader {

    public interface Listener {
        void onStart(String label);
        void onProgress(int percent, String label);
        void onDone(String message);
        void onError(String message);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private MediaDownloader() {}

    public static void downloadVideo(final Context ctx, final MediaParser.Result r, final Listener l) {
        new Thread(() -> {
            File tmpVideo = null, tmpAudio = null;
            try {
                if (isEmpty(r.videoUrl)) throw new Exception(I18n.t("没有解析到视频直链"));
                String base = r.safeBaseName();
                UI.post(() -> l.onStart(r.platform + I18n.t(" 视频")));

                if (r.videoUrl.toLowerCase(Locale.US).contains(".m3u8")) {
                    File out = mediaTemp(ctx, ".ts", "hls");
                    Hls.download(r.videoUrl, out, r, (percent, done, total) ->
                            UI.post(() -> l.onProgress(percent, "HLS " + human(done) + " / " + human(total))));
                    String where = MediaStoreSaver.saveVideo(ctx, out, base + ".ts");
                    delete(out);
                    if (where == null) throw new Exception(I18n.t("视频写入相册失败"));
                    UI.post(() -> l.onDone(I18n.t("已保存到") + where));
                    return;
                }

                if (!isEmpty(r.audioUrl)) {
                    tmpVideo = new File(ctx.getCacheDir(), "ik_mux_v_" + System.currentTimeMillis() + ".mp4");
                    tmpAudio = new File(ctx.getCacheDir(), "ik_mux_a_" + System.currentTimeMillis() + ".m4a");
                    final long[] last = {0};
                    downloadTo(r.videoUrl, tmpVideo, headers(r, r.referer), (percent, done, total) ->
                            UI.post(() -> l.onProgress(percent < 0 ? -1 : percent * 70 / 100,
                                    I18n.t("视频流 ") + human(done) + " / " + human(total))));
                    downloadTo(r.audioUrl, tmpAudio, headers(r, r.referer), (percent, done, total) ->
                            UI.post(() -> l.onProgress(percent < 0 ? -1 : 70 + percent * 20 / 100,
                                    I18n.t("音频流 ") + human(done) + " / " + human(total))));
                    UI.post(() -> l.onProgress(92, I18n.t("正在合并音视频")));
                    File out = mediaTemp(ctx, ".mp4", "mux");
                    try {
                        Muxer.merge(tmpVideo, tmpAudio, out);
                    } catch (Throwable t) {
                        // 合轨失败不让用户空手而归：保留视频轨，明确标注无声。
                        File silent = mediaTemp(ctx, I18n.t("_无声.mp4"), "silent");
                        if (!tmpVideo.renameTo(silent)) copy(tmpVideo, silent);
                        String where = MediaStoreSaver.saveVideo(ctx, silent, base + I18n.t("_无声.mp4"));
                        delete(silent);
                        if (where == null) throw new Exception(I18n.t("视频写入相册失败"));
                        UI.post(() -> l.onDone(I18n.t("音轨合并失败，已保存无声视频到") + where));
                        return;
                    }
                    String where = MediaStoreSaver.saveVideo(ctx, out, base + ".mp4");
                    delete(out);
                    if (where == null) throw new Exception(I18n.t("视频写入相册失败"));
                    UI.post(() -> l.onDone(I18n.t("已保存到") + where));
                    return;
                }

                File out = mediaTemp(ctx, ".mp4", "video");
                downloadTo(r.videoUrl, out, headers(r, r.referer), (percent, done, total) ->
                        UI.post(() -> l.onProgress(percent, human(done) + " / " + human(total))));
                String where = MediaStoreSaver.saveVideo(ctx, out, base + ".mp4");
                delete(out);
                if (where == null) throw new Exception(I18n.t("视频写入相册失败"));
                UI.post(() -> l.onDone(I18n.t("已保存到") + where));
            } catch (Throwable t) {
                UI.post(() -> l.onError(msg(t)));
            } finally {
                delete(tmpVideo);
                delete(tmpAudio);
            }
        }, "media-video").start();
    }

    public static void downloadImages(final Context ctx, final MediaParser.Result r, final Listener l) {
        new Thread(() -> {
            try {
                if (r.images.isEmpty()) throw new Exception(I18n.t("这篇作品没有图片"));
                int n = r.images.size();
                for (int i = 0; i < n; i++) {
                    final int index = i + 1;
                    String ext = extOf(r.images.get(i));
                    File out = mediaTemp(ctx, ext, "img" + index);
                    UI.post(() -> l.onStart("第 " + index + " / " + n + I18n.t(" 张")));
                    downloadTo(r.images.get(i), out, headers(r, r.referer), (percent, done, total) -> {
                        int overall = (int) (((index - 1) + Math.max(0, percent) / 100.0) * 100 / n);
                        UI.post(() -> l.onProgress(overall, I18n.t("第 ") + index + " / " + n + I18n.t(" 张")));
                    });
                    MediaStoreSaver.saveImage(ctx, out, r.safeBaseName() + "_" + index + ext);
                    delete(out);
                }
                UI.post(() -> l.onDone(I18n.t("已保存 ") + n + I18n.t(" 张图片到相册 Pictures/") + MediaStoreSaver.ALBUM));
            } catch (Throwable t) {
                UI.post(() -> l.onError(msg(t)));
            }
        }, "media-images").start();
    }

    public static void downloadMotion(final Context ctx, final MediaParser.Result r, final Listener l) {
        new Thread(() -> {
            try {
                if (!hasMotion(r)) throw new Exception(I18n.t("这篇作品没有动图"));
                int n = 0;
                for (int i = 0; i < r.motionUrls.size(); i++) {
                    if (isEmpty(r.motionUrls.get(i))) continue;
                    n++;
                    final int index = n;
                    File out = mediaTemp(ctx, ".mp4", "motion" + index);
                    UI.post(() -> l.onStart("动图 " + index));
                    downloadTo(r.motionUrls.get(i), out, headers(r, r.referer), (percent, done, total) ->
                            UI.post(() -> l.onProgress(percent, I18n.t("动图 ") + index + " " + human(done))));
                    MediaStoreSaver.saveVideo(ctx, out, r.safeBaseName() + I18n.t("_动图_") + index + ".mp4");
                    delete(out);
                }
                final int count = n;
                UI.post(() -> l.onDone(I18n.t("已保存 ") + count + I18n.t(" 个动图到相册 Movies/") + MediaStoreSaver.ALBUM));
            } catch (Throwable t) {
                UI.post(() -> l.onError(msg(t)));
            }
        }, "media-motion").start();
    }

    public static void downloadZip(final Context ctx, final MediaParser.Result r, final Listener l) {
        new Thread(() -> {
            File tmpDir = null;
            try {
                if (r.images.isEmpty()) throw new Exception(I18n.t("这篇作品没有图片"));
                File dir = FileStore.outDir(ctx);
                tmpDir = new File(ctx.getCacheDir(), "ik_media_zip_" + System.currentTimeMillis());
                if (!tmpDir.exists() && !tmpDir.mkdirs()) throw new Exception(I18n.t("无法创建临时目录"));
                int n = r.images.size();
                File[] parts = new File[n];
                for (int i = 0; i < n; i++) {
                    final int index = i + 1;
                    parts[i] = new File(tmpDir, String.format(Locale.US, "%02d", index) + extOf(r.images.get(i)));
                    UI.post(() -> l.onStart("打包第 " + index + " / " + n + I18n.t(" 张")));
                    downloadTo(r.images.get(i), parts[i], headers(r, r.referer), (percent, done, total) -> {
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
        }, "media-zip").start();
    }

    // =====================================================================

    static Map<String, String> headers(MediaParser.Result r, String referer) {
        java.util.LinkedHashMap<String, String> h = new java.util.LinkedHashMap<>();
        h.put("User-Agent", r == null || isEmpty(r.userAgent) ? MediaParser.DESKTOP_UA : r.userAgent);
        h.put("Referer", referer == null || referer.length() == 0
                ? (r == null ? "" : r.referer) : referer);
        h.put("Accept", "*/*");
        h.put("Accept-Encoding", "identity");
        h.put("Cache-Control", "no-cache");
        return h;
    }

    private interface ByteProgress {
        void on(int percent, long done, long total);
    }

    static void downloadTo(String urlStr, File dest, Map<String, String> headers, ByteProgress cb)
            throws Exception {
        HttpURLConnection c = null;
        FileOutputStream fos = null;
        InputStream is = null;
        try {
            c = (HttpURLConnection) new URL(urlStr.replace(" ", "%20")).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(90000);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getValue() != null) c.setRequestProperty(e.getKey(), e.getValue());
            }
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
            byte[] buf = new byte[64 * 1024];
            long done = 0, last = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 220) {
                    last = now;
                    int p = total > 0 ? (int) Math.min(99, done * 100 / total) : -1;
                    if (cb != null) cb.on(p, done, total);
                }
            }
            fos.flush();
            if (done <= 0) throw new Exception(I18n.t("下载到 0 字节，链接可能已失效"));
            if (cb != null) cb.on(100, done, total > 0 ? total : done);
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

    // =====================================================================
    // DASH 合轨
    // =====================================================================

    private static final class Muxer {
        static void merge(File video, File audio, File out) throws Exception {
            MediaExtractor vEx = new MediaExtractor();
            MediaExtractor aEx = new MediaExtractor();
            MediaMuxer mux = null;
            try {
                vEx.setDataSource(video.getAbsolutePath());
                aEx.setDataSource(audio.getAbsolutePath());
                int vTrack = firstTrack(vEx, "video/");
                int aTrack = firstTrack(aEx, "audio/");
                if (vTrack < 0 || aTrack < 0) throw new Exception(I18n.t("合轨失败：缺少视频或音频轨"));

                mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                MediaFormat vf = vEx.getTrackFormat(vTrack);
                MediaFormat af = aEx.getTrackFormat(aTrack);
                int vOut = mux.addTrack(vf);
                int aOut = mux.addTrack(af);
                mux.start();

                long durationUs = Math.max(duration(vf), duration(af));
                copyTrack(vEx, vTrack, mux, vOut, durationUs);
                copyTrack(aEx, aTrack, mux, aOut, durationUs);
            } finally {
                try { if (mux != null) mux.stop(); } catch (Throwable ignored) {}
                try { if (mux != null) mux.release(); } catch (Throwable ignored) {}
                try { vEx.release(); } catch (Throwable ignored) {}
                try { aEx.release(); } catch (Throwable ignored) {}
            }
        }

        private static long duration(MediaFormat f) {
            try {
                if (f.containsKey(MediaFormat.KEY_DURATION)) return f.getLong(MediaFormat.KEY_DURATION);
            } catch (Throwable ignored) {}
            return 0;
        }

        private static int firstTrack(MediaExtractor ex, String prefix) {            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith(prefix)) {
                    ex.selectTrack(i);
                    return i;
                }
            }
            return -1;
        }

        private static void copyTrack(MediaExtractor ex, int track, MediaMuxer mux, int outTrack,
                                      long durationUs) {
            ByteBuffer buf = ByteBuffer.allocateDirect(1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            ex.selectTrack(track);
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                long pts = ex.getSampleTime();
                info.set(0, size, pts, ex.getSampleFlags());
                mux.writeSampleData(outTrack, buf, info);
                ex.advance();
                if (pts > durationUs + 1000000L) break;
            }
        }
    }

    // =====================================================================
    // 明文 HLS
    // =====================================================================

    private static final class Hls {
        static void download(String url, File out, MediaParser.Result r, ByteProgress cb) throws Exception {
            Map<String, String> h = headers(r, r.referer);
            String text = getText(url, h);
            String mediaUrl = url;
            if (text.contains("#EXT-X-STREAM-INF")) {
                mediaUrl = pickVariant(url, text);
                text = getText(mediaUrl, h);
            }
            if (text.contains("#EXT-X-KEY") && text.contains("METHOD=AES-128")) {
                throw new Exception(I18n.t("这是 AES-128 加密 HLS，当前不破解加密流"));
            }
            List<String> segs = new ArrayList<>();
            for (String line : text.split("\\r?\\n")) {
                String s = line.trim();
                if (s.length() == 0 || s.startsWith("#")) continue;
                segs.add(new URL(new URL(mediaUrl), s).toString());
            }
            if (segs.isEmpty()) throw new Exception(I18n.t("HLS 播放列表里没有分片"));
            FileOutputStream fos = new FileOutputStream(out);
            long total = 0, done = 0;
            int idx = 0;
            try {
                for (String seg : segs) {
                    idx++;
                    long before = done;
                    downloadTo(seg, new File(out.getAbsolutePath() + ".part"), h, null);
                    File part = new File(out.getAbsolutePath() + ".part");
                    java.io.FileInputStream in = new java.io.FileInputStream(part);
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                    }
                    in.close();
                    part.delete();
                    if (cb != null) cb.on(idx * 100 / segs.size(), done, total);
                }
                fos.flush();
            } finally {
                try { fos.close(); } catch (Throwable ignored) {}
            }
            if (done <= 0) throw new Exception(I18n.t("HLS 下载到 0 字节"));
        }

        private static String pickVariant(String base, String text) throws Exception {
            String best = null;
            long bestBw = -1;
            String[] lines = text.split("\\r?\\n");
            for (int i = 0; i < lines.length; i++) {
                String s = lines[i].trim();
                if (!s.startsWith("#EXT-X-STREAM-INF")) continue;
                long bw = 0;
                int at = s.indexOf("BANDWIDTH=");
                if (at >= 0) {
                    try {
                        int end = at + 10;
                        while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
                        bw = Long.parseLong(s.substring(at + 10, end));
                    } catch (Throwable ignored) {}
                }
                for (int k = i + 1; k < lines.length; k++) {
                    String u = lines[k].trim();
                    if (u.length() == 0 || u.startsWith("#")) continue;
                    if (bw > bestBw) {
                        bestBw = bw;
                        best = u;
                    }
                    break;
                }
            }
            if (best == null) throw new Exception(I18n.t("HLS 主播放列表解析失败"));
            return new URL(new URL(base), best).toString();
        }

        private static String getText(String url, Map<String, String> h) throws Exception {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(true);
                if (h != null) for (Map.Entry<String, String> e : h.entrySet()) {
                    if (e.getValue() != null) c.setRequestProperty(e.getKey(), e.getValue());
                }
                int code = c.getResponseCode();
                if (code != 200) throw new Exception(I18n.t("HLS 播放列表 HTTP ") + code);
                BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
                br.close();
                return sb.toString();
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    // =====================================================================
    // 文件工具
    // =====================================================================

    private static void copy(File from, File to) throws Exception {
        try (InputStream in = new java.io.FileInputStream(from);
             FileOutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void scan(Context ctx, File f) {
        try { MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, null, null); }
        catch (Throwable ignored) {}
    }

    /** 下载先落缓存，成功后再交给相册，避免半截文件出现在相册里。 */
    private static File mediaTemp(Context ctx, String ext, String tag) {
        String e = ext == null || ext.isEmpty() ? ".bin" : ext;
        return new File(ctx.getCacheDir(), "ik_media_" + tag + "_" + System.currentTimeMillis() + e);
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

    private static boolean hasMotion(MediaParser.Result r) {
        if (r.motionUrls == null) return false;
        for (String s : r.motionUrls) if (s != null && s.length() > 0) return true;
        return false;
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().length() == 0;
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

    private static void delete(File f) {
        if (f != null) try { f.delete(); } catch (Throwable ignored) {}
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
