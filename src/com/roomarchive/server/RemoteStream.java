package com.roomarchive.server;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * 手机控手机的画面流：对方跑 screenrecord 吐 H.264，这边 MediaCodec 硬解到 Surface。
 * 比逐帧 screencap 快一个量级（PNG 那套每帧要编码 + 整张图传回来，这条只传增量）。
 */
public class RemoteStream implements AdbRemote.StreamListener {

    public interface Cb {
        /** 第一帧解出来了，带真实画面尺寸。 */
        void onFirstFrame(int w, int h);
        /** 流停了（正常结束或出错）。 */
        void onStopped(String why);
        /** 大约每秒一次：帧率 + 码率。 */
        void onStats(float fps, int kbps);
    }

    private static final int MAX_SIDE = 1280;      // 编码长边上限，再大对方手机烫
    private static final int TIMEOUT_US = 8000;

    private final AdbRemote adb;
    private final Surface surface;
    private final int devW, devH;
    private final Cb cb;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private volatile boolean running;
    private AdbRemote.Stream stream;
    private MediaCodec codec;
    private Thread drainThread;
    private int encW, encH;
    private int brKbps = 4000;
    private long ptsUs = 0;

    private final ByteArrayOutputStream pending = new ByteArrayOutputStream(256 * 1024);
    private byte[] sps, pps;
    private boolean firstFrameSent = false;

    private long frameCount = 0, byteCount = 0, statT0 = System.currentTimeMillis();

    public RemoteStream(AdbRemote adb, Surface surface, int devW, int devH, Cb cb) {
        this.adb = adb;
        this.surface = surface;
        this.devW = devW;
        this.devH = devH;
        this.cb = cb;
        int[] sz = encodeSize(devW, devH);
        this.encW = sz[0];
        this.encH = sz[1];
    }

    public int encWidth() { return encW; }
    public int encHeight() { return encH; }

    /** 编码尺寸按 16 对齐，长边压到 MAX_SIDE 以内，比例不变。 */
    public static int[] encodeSize(int w, int h) {
        if (w <= 0 || h <= 0) return new int[]{720, 1280};
        float s = Math.min(1f, MAX_SIDE / (float) Math.max(w, h));
        int w2 = Math.max(16, ((int) (w * s) / 16) * 16);
        int h2 = Math.max(16, ((int) (h * s) / 16) * 16);
        return new int[]{w2, h2};
    }

    public void start(int bitrateKbps) {
        if (running) return;
        brKbps = bitrateKbps;
        running = true;
        firstFrameSent = false;
        ptsUs = 0;
        sps = null;
        pps = null;
        synchronized (pending) { pending.reset(); }
        openScreenRecord(bitrateKbps);
    }

    private void openScreenRecord(int bitrateKbps) {
        String cmd = "screenrecord --output-format=h264 --bit-rate " + (bitrateKbps * 1000)
                + " --size " + encW + "x" + encH
                + " --time-limit 180 -";
        try {
            stream = adb.openBinaryStream("exec:" + cmd, this);
        } catch (Throwable t) {
            running = false;
            post(() -> cb.onStopped("视频流打不开：" + t.getMessage()));
        }
    }

    private void post(Runnable r) { ui.post(r); }

    // ================= 收到 H.264 数据 =================

    @Override
    public void onData(byte[] data, int len) {
        if (!running) return;
        byteCount += len;
        byte[] buf;
        synchronized (pending) {
            pending.write(data, 0, len);
            buf = pending.toByteArray();
            pending.reset();
        }
        int off = 0;
        int n = buf.length;
        while (true) {
            int start = findStart(buf, off);
            if (start < 0) {
                // 没有新的起始码，末尾可能是被切断的半截，留着下次拼
                if (off < n) stash(buf, off, n - off);
                break;
            }
            int next = findStart(buf, start + 4);
            if (next < 0) {
                // 还没有下一个 NAL，整段先存着
                stash(buf, start, n - start);
                break;
            }
            handleNal(buf, start, next);
            off = next;
        }
        // 别让待拼缓冲无限涨
        synchronized (pending) {
            if (pending.size() > 512 * 1024) pending.reset();
        }
    }

    private void stash(byte[] b, int off, int len) {
        synchronized (pending) { pending.write(b, off, len); }
    }

    /** 找 00 00 01（三字节或四字节起始码），返回 NAL 头位置。 */
    private static int findStart(byte[] b, int from) {
        for (int i = Math.max(0, from); i + 3 < b.length; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) return i + 3;
        }
        return -1;
    }

    private void handleNal(byte[] b, int start, int end) {
        if (end <= start) return;
        int type = b[start] & 0x1F;
        if (type == 7) {
            sps = Arrays.copyOfRange(b, start, end);
            return;
        }
        if (type == 8) {
            pps = Arrays.copyOfRange(b, start, end);
            if (sps != null && codec == null) initCodec();
            return;
        }
        if (type != 1 && type != 5) return;         // 只要图像帧
        if (codec == null) return;
        feed(start, end, b);
    }

    private void initCodec() {
        try {
            MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH);
            fmt.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(sps));
            fmt.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(pps));
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.configure(fmt, surface, null, 0);
            codec.start();
            startDrain();
        } catch (Throwable t) {
            codec = null;
            running = false;
            post(() -> cb.onStopped("解码器起不来：" + t.getMessage()));
        }
    }

    private void feed(int start, int end, byte[] b) {
        MediaCodec c = codec;
        if (c == null) return;
        try {
            int idx = c.dequeueInputBuffer(TIMEOUT_US);
            if (idx < 0) return;                     // 解码器忙，这帧丢掉，别堆积
            java.nio.ByteBuffer in = c.getInputBuffer(idx);
            if (in == null) return;
            in.clear();
            in.put(b, start, end - start);
            c.queueInputBuffer(idx, 0, end - start, ptsUs, 0);
            ptsUs += 33000;                          // 名义 30fps 时间戳，只为让解码器按序出帧
        } catch (Throwable ignored) {}
    }

    private void startDrain() {
        final MediaCodec c = codec;
        drainThread = new Thread(() -> {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (running && c == codec) {
                try {
                    int idx = c.dequeueOutputBuffer(info, 20000);
                    if (idx >= 0) {
                        c.releaseOutputBuffer(idx, true);
                        frameCount++;
                        if (!firstFrameSent) {
                            firstFrameSent = true;
                            final int w = encW, h = encH;
                            post(() -> cb.onFirstFrame(w, h));
                        }
                    } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = c.getOutputFormat();
                        final int w = of.getInteger(MediaFormat.KEY_WIDTH, encW);
                        final int h = of.getInteger(MediaFormat.KEY_HEIGHT, encH);
                        if (!firstFrameSent) {
                            firstFrameSent = true;
                            post(() -> cb.onFirstFrame(w, h));
                        }
                    }
                } catch (Throwable t) {
                    break;
                }
                long now = System.currentTimeMillis();
                long dt = now - statT0;
                if (dt >= 1000) {
                    final float fps = frameCount * 1000f / dt;
                    final int kbps = (int) (byteCount * 8 / dt);
                    frameCount = 0;
                    byteCount = 0;
                    statT0 = now;
                    post(() -> cb.onStats(fps, kbps));
                }
            }
        }, "h264-drain");
        drainThread.start();
    }

    @Override
    public void onClose() {
        if (!running) return;
        // screenrecord 到 --time-limit 会自己退出，这里换一条新的继续播
        closeCodec();
        final int br = brKbps;
        ui.postDelayed(() -> {
            if (running) {
                sps = null;
                pps = null;
                synchronized (pending) { pending.reset(); }
                openScreenRecord(br);
            }
        }, 200);
    }

    public void stop() {
        running = false;
        try { if (stream != null) stream.close(); } catch (Throwable ignored) {}
        stream = null;
        closeCodec();
    }

    private void closeCodec() {
        final MediaCodec c = codec;
        codec = null;
        if (c != null) {
            try { c.stop(); } catch (Throwable ignored) {}
            try { c.release(); } catch (Throwable ignored) {}
        }
        if (drainThread != null) {
            drainThread.interrupt();
            drainThread = null;
        }
    }
}
