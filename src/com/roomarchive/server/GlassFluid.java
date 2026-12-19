package com.roomarchive.server;

import android.graphics.Bitmap;

/**
 * 流体玻璃材质（Android 版）
 * 算法照搬 fluidglass-ui（Apache-2.0，github.com/csuyincs-creator/fluidglass-ui）的片元着色器：
 * 两层 fbm 域扭曲 → 混色 + 暗部 → 两个 plume 光团 → reveal 左右分布 → 高光 / 焦散 → 边缘淡出。
 * 这里用 CPU 在低分辨率位图上算，再放大绘制，省掉每张卡片一套 GL 上下文。
 */
public final class GlassFluid {

    public Bitmap bitmap;
    private int w, h;
    private int[] buf;

    // 可调参数（对应材质 token）
    public int colorA = 0x00E7D2, colorB = 0x3CC8FF, colorC = 0x075F68;
    public float speed = 2f;          // 0~2
    public float intensity = 1.25f;   // .35~1.6，IK 默认比网页稍收一点，别糊
    public float surface = 0.10f;     // 材质白度
    public float pointer = 1.2f;
    public float seed = 1.7f;

    // 指针 / 陀螺仪输入
    public float mouseX = 0.5f, mouseY = 0.5f;
    private float mouseMix = 0f;
    private float targetMix = 0f;

    private float time = 0f;

    public void setSize(int pxW, int pxH) {
        if (pxW <= 0 || pxH <= 0) return;
        if (pxW == w && pxH == h && bitmap != null) return;
        w = pxW; h = pxH;
        if (bitmap != null) bitmap.recycle();
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        buf = new int[w * h];
    }

    public boolean ready() { return bitmap != null && w > 0; }

    public void poke(float x, float y) {
        mouseX = Math.max(0, Math.min(1, x));
        mouseY = Math.max(0, Math.min(1, y));
        targetMix = 1f;
    }

    public void release() { targetMix = 0f; }

    /** dt 秒。返回 true 表示这一帧有新内容。 */
    public boolean step(float dt) {
        if (!ready()) return false;
        mouseMix += (targetMix - mouseMix) * Math.min(1f, dt * 4f);
        time += dt;
        render();
        return true;
    }

    // ================= 数学工具 =================

    private static float clamp(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }

    private static float smoothstep(float a, float b, float x) {
        float t = clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static float mix(float a, float b, float t) { return a + (b - a) * t; }

    private static float hash(float x, float y) {
        float px = fract(x * 123.34f), py = fract(y * 456.21f);
        float d = px * (px + 45.32f) + py * (py + 45.32f);
        px += d;
        py += d;
        return fract(px * py);
    }

    private static float fract(float v) { return v - (float) Math.floor(v); }

    private static float noise(float x, float y) {
        float ix = (float) Math.floor(x), iy = (float) Math.floor(y);
        float fx = x - ix, fy = y - iy;
        fx = fx * fx * (3f - 2f * fx);
        fy = fy * fy * (3f - 2f * fy);
        float a = hash(ix, iy), b = hash(ix + 1, iy);
        float c = hash(ix, iy + 1), d = hash(ix + 1, iy + 1);
        return mix(mix(a, b, fx), mix(c, d, fx), fy);
    }

    /** 5 个倍频的 fbm，旋转矩阵跟着色器里一致。 */
    private static float fbm(float x, float y) {
        float value = 0f, amp = .53f;
        for (int i = 0; i < 5; i++) {
            value += amp * noise(x, y);
            float nx = (0.80f * x - 0.60f * y) * 2.02f + 17.13f;
            float ny = (0.60f * x + 0.80f * y) * 2.02f + 9.27f;
            x = nx; y = ny;
            amp *= .49f;
        }
        return value;
    }

    private static float softBlob(float px, float py, float cx, float cy, float radius, float softness) {
        float dx = px - cx, dy = py - cy;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        return 1f - smoothstep(radius - softness, radius + softness, d);
    }

    // ================= 主渲染 =================

    private void render() {
        final float t = time * speed;
        final float aspect = w / (float) Math.max(1, h);
        final float ar = ((colorA >> 16) & 0xFF) / 255f, ag = ((colorA >> 8) & 0xFF) / 255f, ab = (colorA & 0xFF) / 255f;
        final float br = ((colorB >> 16) & 0xFF) / 255f, bg = ((colorB >> 8) & 0xFF) / 255f, bb = (colorB & 0xFF) / 255f;
        final float cr = ((colorC >> 16) & 0xFF) / 255f, cg = ((colorC >> 8) & 0xFF) / 255f, cb = (colorC & 0xFF) / 255f;
        final float mx = (mouseX - .5f) * aspect, my = (mouseY - .5f);
        final float seedVecX = seed * 1.713f, seedVecY = seed * .937f;
        final float invW = 1f / w, invH = 1f / h;

        int idx = 0;
        for (int y = 0; y < h; y++) {
            float uvY = (y + .5f) * invH;
            for (int x = 0; x < w; x++, idx++) {
                float uvX = (x + .5f) * invW;

                float px = (uvX - .5f) * aspect;
                float py = (uvY - .5f);

                // 指针推力：像戳在液体上
                float dx = px - mx, dy = py - my;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                float field = (float) Math.exp(-dist * dist * 7.2f) * mouseMix * pointer;
                if (field > 0.0001f) {
                    float nx = dx / Math.max(dist, .035f), ny = dy / Math.max(dist, .035f);
                    px += nx * field * .115f;
                    py += ny * field * .115f;
                }

                float w1 = fbm(px * 1.22f + seedVecX + t * .075f, py * 1.22f + seedVecY - t * .052f);
                float w2 = fbm(px * 1.54f - seedVecX * .37f - t * .057f + w1 * .82f,
                        py * 1.54f - seedVecY * .37f + t * .064f + w1 * .82f);
                float qx = px + (w1 - .5f) * (.58f * intensity);
                float qy = py + (w2 - .5f) * (.58f * intensity);

                float broad = fbm(qx * 1.12f + t * .041f, qy * 1.12f - t * .033f);
                float detail = fbm(qx * 2.18f - t * .083f + broad * .95f, qy * 2.18f + t * .057f + broad * .95f);

                float ribbon = .5f + .5f * (float) Math.sin(qx * 3.15f + qy * .76f + detail * 5f + t * .25f + seed);
                float colorMix = smoothstep(.16f, .88f, broad * .61f + ribbon * .39f);
                float fr = mix(ar, br, colorMix), fg = mix(ag, bg, colorMix), fb = mix(ab, bb, colorMix);

                float shadow = smoothstep(.43f, .84f,
                        detail * .69f + (.5f + .5f * (float) Math.sin(qy * 4.2f - qx * .8f - t * .17f)) * .31f);
                fr = mix(fr, cr, shadow * .74f);
                fg = mix(fg, cg, shadow * .74f);
                fb = mix(fb, cb, shadow * .74f);

                float plume1 = softBlob(px, py, aspect * .23f + .12f * (float) Math.sin(t * .08f + seed),
                        .16f * (float) Math.cos(t * .11f + seed), .52f, .38f);
                float plume2 = softBlob(px, py, aspect * .39f + .10f * (float) Math.cos(t * .07f - seed),
                        -.24f + .11f * (float) Math.sin(t * .09f), .43f, .34f);
                float haze = clamp(plume1 * .72f + plume2 * .58f, 0f, 1f);

                float reveal = smoothstep(.055f, .735f,
                        uvX + (.5f - broad) * .27f + .070f * (float) Math.sin(uvY * 4f + t * .12f));
                reveal *= mix(.70f, 1f, haze);
                reveal = clamp(reveal * intensity, 0f, 1f);

                float spec = powf(clamp(1f - Math.abs(detail - .52f) * 2f, 0f, 1f), 5f) * reveal;
                float caustic = powf(clamp(.52f + .48f * (float) Math.sin((qx - qy) * 5.2f + detail * 7f - t * .18f), 0f, 1f), 7f) * reveal;

                float glowMix = spec * .18f + caustic * .09f;
                float gr = mix(fr, .34f, glowMix), gg = mix(fg, 1f, glowMix), gb = mix(fb, .90f, glowMix);
                float hazeMul = .78f + .25f * haze;
                gr *= hazeMul; gg *= hazeMul; gb *= hazeMul;
                float surMul = 1f - surface * .34f * .30f;
                gr *= surMul; gg *= surMul; gb *= surMul;

                float filament = smoothstep(.48f, .86f, detail) * reveal;
                float density = clamp(reveal * (.36f + .48f * haze) + filament * .22f + field * .28f, 0f, 1f);
                float alpha = clamp(.035f * haze + density * (.24f + .50f * intensity) + spec * .08f + surface * density * .14f, 0f, .92f);

                float ex = (uvX - .5f), ey = (uvY - .5f) * .92f;
                float edgeFade = smoothstep(1.08f, .70f, (float) Math.sqrt(ex * ex + ey * ey));
                alpha *= edgeFade;

                int ia = (int) (clamp(alpha, 0f, 1f) * 255);
                if (ia <= 0) { buf[idx] = 0; continue; }
                int ir = (int) (clamp(gr, 0f, 1f) * 255);
                int ig = (int) (clamp(gg, 0f, 1f) * 255);
                int ib = (int) (clamp(gb, 0f, 1f) * 255);
                buf[idx] = (ia << 24) | (ir << 16) | (ig << 8) | ib;
            }
        }
        bitmap.setPixels(buf, 0, w, 0, 0, w, h);
    }

    private static float powf(float v, float e) { return (float) Math.pow(clamp(v, 0f, 1f), e); }
}
