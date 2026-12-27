package com.roomarchive.server;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * 本地录音替换：把用户选中的音频重封装为 M4A，替换“录音”目录里最近一条 rec_*.m4a。
 * 原文件先备份成 .bak；只支持带音轨的音频，视频会忽略画面。
 * 不做系统通话录音篡改 —— 那需要系统签名/root，普通无线调试做不到。
 */
public class AudioReplacer {

    public static File recDir(Context c) {
        File d = new File(FileStore.outDir(c), "录音");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File latest(Context c) {
        File[] fs = recDir(c).listFiles((dir, name) ->
                name.startsWith("rec_") && name.endsWith(".m4a") && !name.endsWith(".bak"));
        if (fs == null || fs.length == 0) return null;
        File best = fs[0];
        for (File f : fs) if (f.lastModified() > best.lastModified()) best = f;
        return best;
    }

    public static String latestName(Context c) {
        File f = latest(c);
        return f == null ? "" : f.getName();
    }

    public static File replaceLatest(Context c, Uri uri) throws Exception {
        File dir = recDir(c);
        File src = new File(dir, ".ik_audio_src_" + System.currentTimeMillis());
        copyUri(c, uri, src);
        return replaceTemp(c, src);
    }

    /** 供录音库直接选本地文件，避免再绕 file:// URI。 */
    public static File replaceLatest(Context c, File source) throws Exception {
        File dir = recDir(c);
        File src = new File(dir, ".ik_audio_src_" + System.currentTimeMillis());
        copyFile(source, src);
        return replaceTemp(c, src);
    }

    /** 标准化的替换：任意音频先转成 AAC 44.1kHz（可选单声道 / 增益），再装进录音目录。 */
    public static File replaceNormalized(Context c, Uri uri, int targetChannels, float gain, String[] note) throws Exception {
        File dir = recDir(c);
        File src = new File(dir, ".ik_audio_src_" + System.currentTimeMillis());
        copyUri(c, uri, src);
        File out = new File(dir, ".ik_audio_out_" + System.currentTimeMillis() + ".m4a");
        try {
            AudioTranscoder.Result r = AudioTranscoder.normalize(c, Uri.fromFile(src), out, targetChannels, gain);
            if (note != null && note.length > 0) note[0] = r.note;
            if (r.file != null && !r.file.equals(out)) {
                out.delete();
                out = r.file;
            }
        } catch (Throwable t) {
            out.delete();
            throw new IOException(t.getMessage() == null ? I18n.t("转码失败") : t.getMessage());
        } finally {
            src.delete();
        }
        return install(c, out);
    }

    /** 直接给本地文件做标准化替换（录音库里的音频走这条）。 */
    public static File replaceNormalized(Context c, File source, int targetChannels, float gain, String[] note) throws Exception {
        File dir = recDir(c);
        File src = new File(dir, ".ik_audio_src_" + System.currentTimeMillis());
        copyFile(source, src);
        File out = new File(dir, ".ik_audio_out_" + System.currentTimeMillis() + ".m4a");
        try {
            AudioTranscoder.Result r = AudioTranscoder.normalize(c, Uri.fromFile(src), out, targetChannels, gain);
            if (note != null && note.length > 0) note[0] = r.note;
            if (r.file != null && !r.file.equals(out)) {
                out.delete();
                out = r.file;
            }
        } catch (Throwable t) {
            out.delete();
            throw new IOException(t.getMessage() == null ? I18n.t("转码失败") : t.getMessage());
        } finally {
            src.delete();
        }
        return install(c, out);
    }

    private static File replaceTemp(Context c, File src) throws Exception {
        File dir = recDir(c);
        File out = new File(dir, ".ik_audio_out_" + System.currentTimeMillis() + ".m4a");
        try {
            remux(src, out);
        } catch (Throwable t) {
            src.delete();
            out.delete();
            throw new IOException(I18n.t("这段音频无法封装为 M4A（需要 AAC 音轨），请先转成 M4A 再选"));
        } finally {
            src.delete();
        }
        return install(c, out);
    }

    /** 把已经做好的 m4a 装入录音目录：最近一条先备份 .bak，再顶上去。 */
    private static File install(Context c, File out) throws Exception {
        File dir = recDir(c);
        File target = latest(c);
        if (target == null) {
            target = new File(dir, "rec_replaced_" + System.currentTimeMillis() + ".m4a");
        } else {
            File bak = new File(target.getAbsolutePath() + ".bak");
            if (bak.exists()) bak.delete();
            if (!target.renameTo(bak)) {
                copyFile(target, bak);
                target.delete();
            }
        }
        if (!out.renameTo(target)) {
            copyFile(out, target);
            out.delete();
        }
        return target;
    }

    private static void remux(File in, File out) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(in.getAbsolutePath());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.toLowerCase(Locale.US).startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0 || fmt == null) throw new IOException(I18n.t("没有音轨"));
            ex.selectTrack(track);
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outTrack = mux.addTrack(fmt);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocate(1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, ex.getSampleTime(), flags);
                mux.writeSampleData(outTrack, buf, info);
                ex.advance();
            }
            mux.stop();
        } finally {
            try { if (mux != null) mux.release(); } catch (Throwable ignored) {}
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private static void copyUri(Context c, Uri uri, File dst) throws Exception {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = c.getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException(I18n.t("读不到音频"));
            out = new FileOutputStream(dst);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
        }
    }
}
