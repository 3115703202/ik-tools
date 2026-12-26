package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import com.mobilervc.engine.Native;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 把 mobile-rvc 的原生实时引擎接到 IK 的 AudioRecord / 注入链路。
 * 引擎只做 float32 单声道 48k 的转换；麦克风采集与 Shizuku 注入仍由 IK 负责。
 */
public final class RvcBridge {

    private static final String TAG = "IKRvcBridge";
    public static final int SR = 48000;

    private long handle;
    private ParcelFileDescriptor capReadPfd, capWritePfd, playReadPfd, playWritePfd;
    private BufferedOutputStream captureOut;
    private BufferedInputStream playbackIn;
    private final ByteBuffer outBuf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
    private final byte[] readBuf = new byte[4096];

    public static boolean available() {
        return Native.ensureLoaded();
    }

    public static String loadError() {
        return Native.loadError();
    }

    /** 加载模型并启动管道驱动；失败抛异常。 */
    public synchronized void open(Context ctx, File modelDir, float pitch, float indexRate) throws Exception {
        if (!Native.ensureLoaded()) throw new IllegalStateException(I18n.t("RVC native 库不可用：") + Native.loadError());
        if (!RvcAssets.ready(ctx)) throw new IllegalStateException(I18n.t("RVC 基础模型未就绪"));
        if (!modelDir.isDirectory()) throw new IllegalStateException(I18n.t("音色模型目录不存在"));

        close();
        handle = Native.create(RvcAssets.dir(ctx).getAbsolutePath());
        if (handle == 0) throw new IllegalStateException(I18n.t("RVC 引擎创建失败"));

        JSONObject cfg = new JSONObject();
        cfg.put("sample_rate", SR);
        cfg.put("block_time", 0.25);
        cfg.put("crossfade_time", 0.05);
        cfg.put("extra_time", 0.50);
        cfg.put("f0_method", "fcpe");
        cfg.put("threads", 4);
        cfg.put("parallel_f0", false);
        JSONObject r = new JSONObject(Native.load(handle, modelDir.getAbsolutePath(), cfg.toString()));
        if (r.has("error")) throw new IllegalStateException(I18n.t("模型加载失败：") + r.getString("error"));
        setParams(pitch, indexRate);

        int[] cap = Native.createPipe();
        int[] play = Native.createPipe();
        if (cap == null || cap.length < 2 || play == null || play.length < 2)
            throw new IllegalStateException(I18n.t("RVC 管道创建失败"));
        capReadPfd = ParcelFileDescriptor.adoptFd(cap[0]);
        capWritePfd = ParcelFileDescriptor.adoptFd(cap[1]);
        playReadPfd = ParcelFileDescriptor.adoptFd(play[0]);
        playWritePfd = ParcelFileDescriptor.adoptFd(play[1]);
        captureOut = new BufferedOutputStream(new FileOutputStream(capWritePfd.getFileDescriptor()), 8192);
        playbackIn = new BufferedInputStream(new FileInputStream(playReadPfd.getFileDescriptor()), 8192);

        JSONObject opts = new JSONObject();
        opts.put("local_input", false);
        opts.put("local_output", false);
        opts.put("input_preset", 10);
        opts.put("sample_rate", SR);
        opts.put("max_queue_blocks", 2);
        opts.put("warmup", true);
        JSONObject s = new JSONObject(Native.start(handle, opts.toString(),
                capReadPfd.getFd(), playWritePfd.getFd()));
        if (s.has("error")) throw new IllegalStateException(I18n.t("RVC 启动失败：") + s.getString("error"));
        Log.i(TAG, I18n.t("RVC 引擎已启动: ") + s);
    }

    public synchronized void setParams(float pitch, float indexRate) {
        if (handle == 0) return;
        try {
            Native.setParams(handle, pitch, 0f, indexRate, 0.5f, -60f, false, false);
        } catch (Throwable t) {
            Log.w(TAG, "setParams", t);
        }
    }

    /** 送入 48k 单声道 PCM；调用线程会被管道背压阻塞，这是有意的限流。 */
    public void feed(short[] pcm, int count) throws Exception {
        if (captureOut == null) return;
        outBuf.clear();
        int n = Math.min(count, pcm.length);
        for (int i = 0; i < n; i++) outBuf.putFloat(pcm[i] / 32768.0f);
        captureOut.write(outBuf.array(), 0, n * 4);
        captureOut.flush();
    }

    /** 读取 count 个 48k 单声道 float 样本；不足时阻塞等待。 */
    public void read(float[] dst, int count) throws Exception {
        if (playbackIn == null) throw new IllegalStateException(I18n.t("RVC 未启动"));
        int need = count * 4;
        int got = 0;
        while (got < need) {
            int n = playbackIn.read(readBuf, got, need - got);
            if (n < 0) throw new IllegalStateException(I18n.t("RVC 输出管道已关闭"));
            got += n;
        }
        ByteBuffer bb = ByteBuffer.wrap(readBuf, 0, need).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) dst[i] = bb.getFloat();
    }

    public String status() {
        if (handle == 0) return "{}";
        try { return Native.status(handle); } catch (Throwable t) { return "{\"error\":\"" + t.getMessage() + "\"}"; }
    }

    public synchronized void close() {
        if (handle != 0) {
            try { Native.stop(handle); } catch (Throwable ignored) {}
        }
        // 先关 Java 流，再释放 fd；顺序反了会让阻塞中的 read/write 抛 Bad file descriptor
        try { if (captureOut != null) captureOut.close(); } catch (Throwable ignored) {}
        try { if (playbackIn != null) playbackIn.close(); } catch (Throwable ignored) {}
        captureOut = null;
        playbackIn = null;
        closePfd(capReadPfd); closePfd(capWritePfd); closePfd(playReadPfd); closePfd(playWritePfd);
        capReadPfd = capWritePfd = playReadPfd = playWritePfd = null;
        if (handle != 0) {
            try { Native.destroy(handle); } catch (Throwable ignored) {}
            handle = 0;
        }
    }

    private static void closePfd(ParcelFileDescriptor p) {
        if (p != null) try { p.close(); } catch (Throwable ignored) {}
    }
}
