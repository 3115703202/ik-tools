package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/**
 * 液态玻璃波形条：有 Visualizer 就用真实电平，没有就走轻微随机呼吸，
 * 保证「正在放」这件事看得见。
 */
public class WaveView extends View {

    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float[] levels = new float[28];
    private boolean active;
    private boolean dark;
    private final Random rnd = new Random();

    public WaveView(Context c) {
        super(c);
        bar.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Tools.dp(c, 1));
        line.setColor(0x33FFFFFF);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    public void setDark(boolean d) {
        dark = d;
        invalidate();
    }

    public void setActive(boolean a) {
        active = a;
        if (!a) {
            for (int i = 0; i < levels.length; i++) levels[i] = 0.06f;
        }
        invalidate();
    }

    /** 真实电平：0~1 的数组，长度不限，会拉伸到柱子数量。 */
    public void setLevels(float[] in) {
        if (in == null || in.length == 0) return;
        for (int i = 0; i < levels.length; i++) {
            int idx = i * in.length / levels.length;
            float v = in[Math.min(in.length - 1, idx)];
            levels[i] = levels[i] * 0.45f + v * 0.55f;
        }
        invalidate();
    }

    /** 没有可视化权限时，用随机呼吸假装电平，避免条子一动不动。 */
    public void tickIdle() {
        if (active) {
            for (int i = 0; i < levels.length; i++) {
                float target = 0.18f + rnd.nextFloat() * 0.62f;
                levels[i] = levels[i] * 0.7f + target * 0.3f;
            }
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        int n = levels.length;
        float gap = w * 0.008f;
        float bw = (w - gap * (n - 1)) / n;
        int top = dark ? 0xFF9DECFF : 0xFF3FB8D8;
        int bottom = dark ? 0xFF8F7BFF : 0xFF7D6BFF;
        bar.setShader(new LinearGradient(0, 0, 0, h, top, bottom, Shader.TileMode.CLAMP));

        for (int i = 0; i < n; i++) {
            float v = Math.max(0.05f, Math.min(1f, levels[i]));
            float bh = Math.max(Tools.dp(getContext(), 3), h * v);
            float left = i * (bw + gap);
            float cy = h / 2f;
            rect.set(left, cy - bh / 2f, left + bw, cy + bh / 2f);
            float r = Math.min(bw / 2f, Tools.dp(getContext(), 3));
            c.drawRoundRect(rect, r, r, bar);
        }
    }
}
