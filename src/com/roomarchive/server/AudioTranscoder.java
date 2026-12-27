package com.roomarchive.server;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

/**
 * 把任意音频统一成标准 M4A（AAC-LC 44.1kHz）。
 *
 * 两条路：
 * - 已经是 AAC 且参数一致 → 直接重封装，零损失、几乎瞬间完成；
 * - 其他情况（MP3/WAV/采样率不对/要改声道）→ 解码成 PCM 再编码成 AAC，
 *   顺带做线性重采样、声道混合和统一增益，出来的文件不会再爆音。
 */
public class AudioTranscoder {

    public static final int DEFAULT_RATE = 44100;
    public static final int DEFAULT_BITRATE = 128000;

    public static class Result {
        public File file;
        public int sampleRate;
        public int channels;
        public boolean transcoded;
        public String note = "";
    }

    /**
     * @param targetChannels 0=保持原声道，1=单声道，2=立体声
     * @param gain           线性增益，1.0 表示不放大
     */
    public static Result normalize(Context c, Uri src, File out, int targetChannels, float gain) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        Result r = new Result();
        try {
            ex.setDataSource(c, src, null);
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
            if (track < 0 || fmt == null) throw new IOException(I18n.t("这个文件里没有音轨"));
            ex.selectTrack(track);

            String mime = fmt.getString(MediaFormat.KEY_MIME, "");
            int inRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : DEFAULT_RATE;
            int inCh = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            int outCh = targetChannels <= 0 ? inCh : targetChannels;
            boolean aac = mime != null && (mime.contains("mp4a") || mime.contains("aac"));

            r.sampleRate = inRate;
            r.channels = inCh;

            if (aac && inRate == DEFAULT_RATE && outCh == inCh && gain <= 1.0001f) {
                remux(ex, fmt, track, out);
                r.file = out;
                r.transcoded = false;
                r.note = I18n.t("直接重封装（无需转码）");
                return r;
            }

            transcode(ex, fmt, track, out, DEFAULT_RATE, outCh, Math.max(0.1f, Math.min(3f, gain)));
            r.file = out;
            r.sampleRate = DEFAULT_RATE;
            r.channels = outCh;
            r.transcoded = true;
            r.note = I18n.t("已转码为 AAC 44.1kHz ") + (outCh == 1 ? I18n.t("单声道") : I18n.t("立体声"));
            return r;
        } finally {
            try {
                ex.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /* ---------------- 重封装 ---------------- */

    private static void remux(MediaExtractor ex, MediaFormat fmt, int track, File out) throws Exception {
        MediaMuxer mux = null;
        try {
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outTrack = mux.addTrack(fmt);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocate(1024 * 512);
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
            try {
                if (mux != null) mux.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /* ---------------- 解码 → 重采样 → 编码 ---------------- */

    private static void transcode(MediaExtractor ex, MediaFormat inFmt, int track, File out,
                                  int outRate, int outCh, float gain) throws Exception {
        MediaCodec dec = null, enc = null;
        MediaMuxer mux = null;
        try {
            String mime = inFmt.getString(MediaFormat.KEY_MIME);
            dec = MediaCodec.createDecoderByType(mime);
            dec.configure(inFmt, null, null, 0);
            dec.start();

            MediaFormat encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, outRate, outCh);
            encFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            encFmt.setInteger(MediaFormat.KEY_BIT_RATE, DEFAULT_BITRATE);
            encFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            enc.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();

            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            Resampler rs = new Resampler(outRate, outCh, gain);
            Encoder writer = new Encoder(enc, mux, outRate, outCh);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            boolean inputDone = false;
            boolean outputDone = false;
            long guard = 0;
            while (!outputDone && guard++ < 2000000L) {
                if (!inputDone) {
                    int idx = dec.dequeueInputBuffer(8000);
                    if (idx >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(idx);
                        int size = ib == null ? -1 : ex.readSampleData(ib, 0);
                        if (size < 0) {
                            dec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            long pts = ex.getSampleTime();
                            dec.queueInputBuffer(idx, 0, size, pts, 0);
                            ex.advance();
                        }
                    }
                }

                int dIdx = dec.dequeueOutputBuffer(info, 8000);
                if (dIdx >= 0) {
                    ByteBuffer ob = dec.getOutputBuffer(dIdx);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        short[] pcm = readShorts(ob);
                        short[] converted = rs.process(pcm);
                        if (converted.length > 0) writer.write(converted, false);
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    dec.releaseOutputBuffer(dIdx, false);
                    if (eos) {
                        short[] rest = rs.flush();
                        if (rest.length > 0) writer.write(rest, false);
                        writer.write(new short[0], true);
                    }
                } else if (dIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        rs.setInputRate(of.getInteger(MediaFormat.KEY_SAMPLE_RATE));
                    }
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        rs.setInputChannels(of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    }
                }
                outputDone = writer.isDone();
            }
            writer.finish();
        } finally {
            try {
                if (enc != null) {
                    enc.stop();
                    enc.release();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (dec != null) {
                    dec.stop();
                    dec.release();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (mux != null) mux.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static short[] readShorts(ByteBuffer buf) {
        ByteBuffer le = buf.order(ByteOrder.LITTLE_ENDIAN);
        int n = le.remaining() / 2;
        short[] out = new short[n];
        le.asShortBuffer().get(out);
        return out;
    }

    /* ---------------- PCM 重采样 / 声道混合 ---------------- */

    private static final class Resampler {
        private int outRate;
        private int outCh;
        private float gain;
        private int inRate = DEFAULT_RATE;
        private int inCh = 2;
        private double pos = 0;
        private short[] carry;   // 上一块最后一个输入帧，供跨块插值

        Resampler(int outRate, int outCh, float gain) {
            this.outRate = outRate;
            this.outCh = outCh;
            this.gain = gain;
        }

        void setInputRate(int r) {
            if (r > 0) inRate = r;
        }

        void setInputChannels(int c) {
            if (c > 0) inCh = c;
        }

        short[] process(short[] in) {
            if (in == null || in.length == 0) return new short[0];
            int frames = in.length / Math.max(1, inCh);
            if (frames <= 0) return new short[0];

            // 拼接上一块遗留帧，保证插值连续
            short[] data;
            int offset;
            if (carry != null) {
                data = new short[in.length + carry.length];
                System.arraycopy(carry, 0, data, 0, carry.length);
                System.arraycopy(in, 0, data, carry.length, in.length);
                offset = carry.length / Math.max(1, inCh);
                carry = null;
            } else {
                data = in;
                offset = 0;
            }
            int total = data.length / Math.max(1, inCh);
            int start = (int) Math.floor(pos);
            if (start < 0) start = 0;

            double step = (double) inRate / (double) outRate;
            double p = start;
            int cap = (int) ((total - start) * step) + 8;
            if (cap < 8) cap = 8;
            short[] out = new short[Math.max(0, cap) * outCh];
            int written = 0;

            while (p < total - 1) {
                int i0 = (int) Math.floor(p);
                int i1 = i0 + 1;
                double f = p - i0;
                if (i1 >= total) break;
                for (int ch = 0; ch < outCh; ch++) {
                    double a = sample(data, i0, ch);
                    double b = sample(data, i1, ch);
                    double v = a + (b - a) * f;
                    v *= gain;
                    if (v > 32767) v = 32767;
                    if (v < -32768) v = -32768;
                    if (written < out.length) out[written++] = (short) v;
                }
                p += step;
            }

            // 留最后一帧给下一块做插值
            carry = new short[inCh];
            int lastFrame = total - 1;
            for (int ch = 0; ch < inCh; ch++) {
                carry[ch] = data[lastFrame * inCh + ch];
            }
            pos = p - total;

            short[] trimmed = new short[written];
            System.arraycopy(out, 0, trimmed, 0, written);
            return trimmed;
        }

        short[] flush() {
            carry = null;
            pos = 0;
            return new short[0];
        }

        private double sample(short[] data, int frame, int ch) {
            int idx;
            if (inCh == outCh) {
                idx = frame * inCh + ch;
            } else if (inCh > outCh) {
                double sum = 0;
                for (int i = 0; i < inCh; i++) sum += data[frame * inCh + i];
                return sum / inCh;
            } else {
                idx = frame * inCh + (ch % inCh);
            }
            if (idx < 0 || idx >= data.length) return 0;
            return data[idx];
        }
    }

    /* ---------------- 编码封装 ---------------- */

    private static final class Encoder {
        private MediaCodec enc;
        private MediaMuxer mux;
        private int track = -1;
        private boolean started;
        private boolean done;
        private long frames;
        private int rate;
        private int channels;
        private MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        Encoder(MediaCodec enc, MediaMuxer mux, int rate, int channels) {
            this.enc = enc;
            this.mux = mux;
            this.rate = rate;
            this.channels = channels;
        }

        void write(short[] pcm, boolean eos) {
            int channels = Math.max(1, this.channels);
            ByteBuffer bytes = ByteBuffer.allocateDirect(Math.max(2, pcm.length * 2));
            bytes.order(ByteOrder.LITTLE_ENDIAN);
            bytes.asShortBuffer().put(pcm);
            bytes.position(0);

            int offset = 0;
            boolean eosQueued = false;
            long deadline = System.currentTimeMillis() + 20000;
            while (true) {
                if (offset < bytes.capacity() || (eos && !eosQueued)) {
                    int idx = enc.dequeueInputBuffer(8000);
                    if (idx >= 0) {
                        ByteBuffer ib = enc.getInputBuffer(idx);
                        int chunk = 0;
                        if (ib != null) {
                            ib.clear();
                            chunk = Math.min(ib.capacity(), bytes.capacity() - offset);
                            if (chunk > 0) {
                                bytes.position(offset);
                                bytes.limit(offset + chunk);
                                ib.put(bytes);
                            }
                        }
                        long pts = frames * 1000000L / rate;
                        int flags = 0;
                        if (eos && offset + chunk >= bytes.capacity()) {
                            flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM;
                            eosQueued = true;
                        }
                        enc.queueInputBuffer(idx, 0, Math.max(0, chunk), pts, flags);
                        frames += Math.max(0, chunk) / (2L * channels);
                        offset += Math.max(0, chunk);
                    }
                }
                drain();
                if (done) return;
                if (!eos && offset >= bytes.capacity()) break;
                if (eosQueued && done) return;
                if (System.currentTimeMillis() > deadline) return;
            }
            drain();
        }

        private void drain() {
            try {
                while (true) {
                    int idx = enc.dequeueOutputBuffer(info, 0);
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) return;
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!started) {
                            track = mux.addTrack(enc.getOutputFormat());
                            mux.start();
                            started = true;
                        }
                        continue;
                    }
                    if (idx < 0) continue;
                    ByteBuffer ob = enc.getOutputBuffer(idx);
                    boolean cfg = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (ob != null && info.size > 0 && !cfg && started) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        mux.writeSampleData(track, ob, info);
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    enc.releaseOutputBuffer(idx, false);
                    if (eos) {
                        done = true;
                        return;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        void finish() {
            if (started && !done) {
                try {
                    drain();
                } catch (Throwable ignored) {
                }
            }
            if (started) {
                try {
                    mux.stop();
                } catch (Throwable ignored) {
                }
            }
        }

        boolean isDone() {
            return done;
        }
    }
}
