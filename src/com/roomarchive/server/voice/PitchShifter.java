package com.roomarchive.server.voice;

import java.util.Arrays;

/**
 * 流式颗粒变调器：输入 48 kHz 单声道 float，输出同长度，音高按 ratio 改变、时长不变。
 *
 * 原理：把输入切成 20 ms 颗粒，颗粒内部按 ratio 重采样，再以 50% 重叠做 Hann 窗叠加。
 * 每输出 10 ms 只推进 10 ms 输入，因此不会越跑越快/越慢；代价是约 43 ms 固定延迟。
 * 第一版不做共振峰迁移，音色会偏“电子”，但比直接改播放速率自然，也不会改变语速。
 */
public final class PitchShifter {

    public static final int SAMPLE_RATE = 48000;
    private static final int FRAME = 960;          // 20 ms
    private static final int HOP = FRAME / 2;      // 10 ms
    private static final int CAP = 32768;          // 约 0.68 s
    private static final int MASK = CAP - 1;
    private static final int DELAY = 2048;         // 约 43 ms 固定延迟，ratio=2 时仍留 124 样本余量

    private final float[] ring = new float[CAP];
    private final float[] ola = new float[FRAME];
    private final float[] window = new float[FRAME];

    private long write;
    private long readBase;
    private boolean primed;

    public PitchShifter() {
        for (int i = 0; i < FRAME; i++) {
            window[i] = 0.5f - 0.5f * (float) Math.cos(2.0 * Math.PI * i / (FRAME - 1));
        }
    }

    public void reset() {
        Arrays.fill(ring, 0f);
        Arrays.fill(ola, 0f);
        write = 0;
        readBase = 0;
        primed = false;
    }

    public void push(float[] in, int len) {
        if (in == null) return;
        int n = Math.min(len, in.length);
        for (int i = 0; i < n; i++) {
            ring[(int) (write & MASK)] = in[i];
            write++;
        }
    }

    public void pushSilence(int len) {
        for (int i = 0; i < len; i++) {
            ring[(int) (write & MASK)] = 0f;
            write++;
        }
    }

    /**
     * 处理并写出。返回写出的样本数（0 表示还在预缓冲）。
     * 输出长度通常等于已 push 的长度；ratio 只改变颗粒内采样密度。
     */
    public int process(float[] out, int maxOut, float ratio) {
        if (out == null || maxOut <= 0) return 0;
        float r = Math.max(0.5f, Math.min(2.0f, ratio));
        if (!primed) {
            if (write < DELAY + HOP) return 0;
            readBase = write - DELAY;
            primed = true;
        }
        int made = 0;
        int need = (int) (FRAME * r) + 4;
        while (made + HOP <= maxOut) {
            if (write - readBase < need) break;
            // 防止长时间卡顿后读指针被新数据覆盖
            if (write - readBase > CAP - 2048) {
                readBase = write - CAP / 2;
            }
            for (int i = 0; i < FRAME; i++) {
                double pos = readBase + i * (double) r;
                long ip = (long) pos;
                float frac = (float) (pos - ip);
                float a = ring[(int) (ip & MASK)];
                float b = ring[(int) ((ip + 1) & MASK)];
                ola[i] += (a + (b - a) * frac) * window[i];
            }
            for (int i = 0; i < HOP; i++) {
                out[made + i] = ola[i];
            }
            made += HOP;
            System.arraycopy(ola, HOP, ola, 0, FRAME - HOP);
            Arrays.fill(ola, FRAME - HOP, FRAME, 0f);
            readBase += HOP;
        }
        return made;
    }
}
