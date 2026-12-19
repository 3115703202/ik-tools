package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * DawnUI 交互的 Android 复刻集（只借交互思路，代码全部重写）。
 * 每个小件都能单独塞进 IK 任何页面，配色统一走深蓝黑 + 冷光。
 */
public final class GlassDemos {

    private static final int CYAN = 0xFF00E7D2, SKY = 0xFF3CC8FF, DEEP = 0xFF075F68;
    private static final int INK = 0xCC07121A, LINE = 0x33B8F5EF, TXT = 0xFFDDF7F2;

    private static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static View create(Context c, String key) {
        switch (key) {
            case "drops":   return new MergeDrops(c);
            case "rubber":  return new RubberSearch(c);
            case "rocker":  return new Rocker(c);
            case "bars":    return new BarsFade(c);
            case "snap":    return new SnapGrid(c);
            case "bloom":   return new Bloom(c);
            case "meter":   return new LiquidMeter(c);
            case "goo":     return new GooeyButton(c);
            default:        return new MergeDrops(c);
        }
    }

    // ============ 公共底座 ============
    abstract static class Demo extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;
        long t0 = 0;

        Demo(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(d);
            line.setColor(LINE);
        }

        float now() {
            if (t0 == 0) t0 = System.nanoTime();
            return (System.nanoTime() - t0) / 1e9f;
        }
    }

    // ============ 1. 融合水滴 ============
    static class MergeDrops extends Demo {
        boolean merged = false;

        MergeDrops(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { merged = !merged; invalidate(); }
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), t = now();
            float cx = w / 2f, cy = h / 2f;
            float gap = merged ? 0f : (float) (Math.abs(Math.sin(t * .9f)) * w * .16f);
            float r = Math.min(w, h) * .17f;
            float ax = cx - r - gap / 2, bx = cx + r + gap / 2;

            // 中间那座桥：离得越近越粗，模拟表面张力
            float bridge = r * 1.5f * (1f - gap / (w * .16f + .001f));
            if (bridge > 1) {
                Path path = new Path();
                path.moveTo(ax, cy - bridge * .32f);
                path.quadTo(cx, cy + bridge * .55f, bx, cy - bridge * .32f);
                path.quadTo(cx, cy - bridge * .55f, ax, cy - bridge * .32f);
                p.setShader(null);
                p.setColor(0xFF0E6E74);
                p.setAlpha(230);
                cv.drawPath(path, p);
            }

            for (float x : new float[]{ax, bx}) {
                RadialGradient g = new RadialGradient(x - r * .3f, cy - r * .35f, r * 1.5f,
                        new int[]{0xFFBFFFF5, CYAN, DEEP}, new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP);
                p.setShader(g);
                p.setAlpha(235);
                cv.drawCircle(x, cy, r, p);
            }
            p.setShader(null);
            line.setColor(0x55FFFFFF);
            cv.drawCircle(ax, cy, r, line);
            cv.drawCircle(bx, cy, r, line);
            postInvalidateOnAnimation();
        }
    }

    // ============ 2. 橡皮搜索框 ============
    static class RubberSearch extends Demo {
        float pull = 0f;
        long pressAt = 0;
        boolean pressed = false;

        RubberSearch(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: pressed = true; pressAt = System.nanoTime(); break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: pressed = false; break;
            }
            invalidate();
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float target = pressed ? 1f : 0f;
            pull += (target - pull) * .18f;
            float bw = w * (.62f + .26f * pull), bh = h * (.42f - .08f * pull);
            RectF r = new RectF((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f);
            p.setShader(null);
            p.setColor(INK);
            p.setAlpha(235);
            cv.drawRoundRect(r, bh / 2f, bh / 2f, p);
            line.setColor(0x55A9F4EC);
            cv.drawRoundRect(r, bh / 2f, bh / 2f, line);
            // 光标跟着拉伸
            p.setColor(CYAN);
            p.setAlpha(220);
            float cx = r.left + bh * .55f + pull * d * 3;
            cv.drawRect(cx, r.centerY() - bh * .18f, cx + Math.max(d, bh * .05f), r.centerY() + bh * .18f, p);
            postInvalidateOnAnimation();
        }
    }

    // ============ 3. 翘板开关 ============
    static class Rocker extends Demo {
        boolean on = false;
        float pos = 0f;

        Rocker(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { on = !on; invalidate(); }
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            pos += ((on ? 1f : 0f) - pos) * .2f;
            float bw = Math.min(w * .52f, h * 1.9f), bh = Math.min(h * .52f, bw * .46f);
            RectF r = new RectF((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f);

            p.setShader(null);
            p.setColor(on ? 0x3300E7D2 : INK);
            p.setAlpha(on ? 255 : 235);
            cv.drawRoundRect(r, bh / 2f, bh / 2f, p);
            line.setColor(0x55A9F4EC);
            cv.drawRoundRect(r, bh / 2f, bh / 2f, line);

            // 翘板：靠近哪端哪端压下去（透视用 skew 代替 camera 3D）
            float knob = bh * .78f;
            float cx = r.left + knob * .6f + (bw - knob * 1.2f) * pos;
            Path k = new Path();
            RectF kr = new RectF(cx, r.centerY() - knob / 2f, cx + knob, r.centerY() + knob / 2f);
            k.addRoundRect(kr, knob * .32f, knob * .32f, Path.Direction.CW);
            Matrix m = new Matrix();
            m.setSkew(0f, (pos - .5f) * .35f, r.centerX(), r.centerY());
            k.transform(m);
            RadialGradient g = new RadialGradient(cx + knob * .3f, r.centerY() - knob * .3f, knob,
                    new int[]{0xFFFFFFFF, 0xFFB9FFF4, 0xFF12A79F}, new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
            p.setShader(g);
            cv.drawPath(k, p);
            postInvalidateOnAnimation();
        }
    }

    // ============ 4. 柱状淡入 ============
    static class BarsFade extends Demo {
        BarsFade(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), t = now();
            float bw = w * .10f, gap = bw * .55f;
            float total = bw * 3 + gap * 2;
            for (int i = 0; i < 3; i++) {
                float phase = (float) ((Math.sin(t * 3.2f - i * .7f) + 1) / 2);
                float bh = h * (.22f + .46f * phase);
                float x = (w - total) / 2 + i * (bw + gap);
                p.setShader(null);
                p.setColor(CYAN);
                p.setAlpha((int) (90 + 140 * phase));
                RectF r = new RectF(x, h / 2f - bh / 2f, x + bw, h / 2f + bh / 2f);
                cv.drawRoundRect(r, bw / 2f, bw / 2f, p);
            }
            postInvalidateOnAnimation();
        }
    }

    // ============ 5. 吸附网格 ============
    static class SnapGrid extends Demo {
        int cellX = 0, cellY = 0;
        float dx = 0, dy = 0;
        boolean dragging = false;

        SnapGrid(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float w = getWidth(), h = getHeight(), cs = Math.min(w, h) / 3f;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_MOVE: {
                    float cx = e.getX() / cs, cy = e.getY() / cs;
                    cellX = Math.max(0, Math.min(2, (int) cx));
                    cellY = Math.max(0, Math.min(2, (int) cy));
                    dx = e.getX() - (cellX + .5f) * cs;
                    dy = e.getY() - (cellY + .5f) * cs;
                    dragging = e.getActionMasked() == MotionEvent.ACTION_MOVE;
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), cs = Math.min(w, h) / 3f;
            float ox = (w - cs * 3) / 2f, oy = (h - cs * 3) / 2f;
            line.setColor(0x22A9F4EC);
            for (int i = 0; i <= 3; i++) {
                cv.drawLine(ox + i * cs, oy, ox + i * cs, oy + cs * 3, line);
                cv.drawLine(ox, oy + i * cs, ox + cs * 3, oy + i * cs, line);
            }
            // 目标格高亮
            p.setShader(null);
            p.setColor(0x2200E7D2);
            cv.drawRect(ox + cellX * cs, oy + cellY * cs, ox + (cellX + 1) * cs, oy + (cellY + 1) * cs, p);

            float size = cs * .56f;
            float sx = ox + (cellX + .5f) * cs + dx * (dragging ? 1 : 0);
            float sy = oy + (cellY + .5f) * cs + dy * (dragging ? 1 : 0);
            RectF r = new RectF(sx - size / 2, sy - size / 2, sx + size / 2, sy + size / 2);
            RadialGradient g = new RadialGradient(sx, sy, size, new int[]{0xFF9FF7EC, CYAN, 0xFF0A5E66},
                    new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
            p.setShader(g);
            p.setAlpha(240);
            cv.drawRoundRect(r, size * .28f, size * .28f, p);
            postInvalidateOnAnimation();
        }
    }

    // ============ 6. 花开开关 ============
    static class Bloom extends Demo {
        boolean open = false;
        float k = 0f;

        Bloom(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { open = !open; invalidate(); }
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            k += ((open ? 1f : 0f) - k) * .16f;
            float cx = w / 2f, cy = h / 2f;
            float base = Math.min(w, h) * .13f;
            int petals = 6;
            for (int i = 0; i < petals; i++) {
                float ang = (float) (i * 360f / petals + k * 24f);
                float spread = base * (1f + 2.1f * k);
                float px = (float) (cx + Math.cos(Math.toRadians(ang)) * spread);
                float py = (float) (cy + Math.sin(Math.toRadians(ang)) * spread);
                float r = base * (.62f + .38f * k);
                p.setShader(null);
                p.setColor(i % 2 == 0 ? CYAN : SKY);
                p.setAlpha((int) (120 + 100 * k));
                cv.drawCircle(px, py, r, p);
            }
            p.setColor(0xFFE9FFFB);
            p.setAlpha((int) (200 + 55 * k));
            cv.drawCircle(cx, cy, base * (.72f + .18f * k), p);
            postInvalidateOnAnimation();
        }
    }

    // ============ 7. 液体高度计 ============
    static class LiquidMeter extends Demo {
        float level = .34f;

        LiquidMeter(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN || e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                level = 1f - Math.max(0f, Math.min(1f, e.getY() / getHeight()));
                invalidate();
                return true;
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), t = now();
            float bw = Math.min(w * .34f, h * .40f);
            RectF r = new RectF((w - bw) / 2f, h * .12f, (w + bw) / 2f, h * .88f);
            p.setShader(null);
            p.setColor(INK);
            p.setAlpha(230);
            cv.drawRoundRect(r, bw / 2f, bw / 2f, p);

            cv.save();
            Path clip = new Path();
            clip.addRoundRect(r, bw / 2f, bw / 2f, Path.Direction.CW);
            cv.clipPath(clip);
            float top = r.bottom - r.height() * level;
            // 波浪
            Path wave = new Path();
            wave.moveTo(r.left, top);
            for (float x = r.left; x <= r.right; x += 4) {
                float y = top + (float) Math.sin((x / w) * 6.28f * 1.6f + t * 3f) * d * 2.2f;
                wave.lineTo(x, y);
            }
            wave.lineTo(r.right, r.bottom);
            wave.lineTo(r.left, r.bottom);
            wave.close();
            RadialGradient g = new RadialGradient(r.centerX(), top, r.height() * .8f,
                    new int[]{0xFF8FF7E9, 0xFF12B9B5, 0xFF064A52}, new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
            p.setShader(g);
            p.setAlpha(240);
            cv.drawPath(wave, p);
            cv.restore();

            line.setColor(0x55A9F4EC);
            cv.drawRoundRect(r, bw / 2f, bw / 2f, line);
            postInvalidateOnAnimation();
        }
    }

    // ============ 8. 粘滞按钮 ============
    static class GooeyButton extends Demo {
        float press = 0f;
        boolean down = false;

        GooeyButton(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: down = true; break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: down = false; break;
            }
            invalidate();
            return true;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            press += ((down ? 1f : 0f) - press) * .2f;
            float bw = w * (.56f + .10f * press), bh = h * (.34f - .06f * press);
            RectF r = new RectF((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f);
            p.setShader(null);
            p.setColor(0x3300E7D2);
            p.setAlpha((int) (150 + 90 * press));
            cv.drawRoundRect(r, bh / 2f, bh / 2f, p);
            line.setColor(0x88A9F4EC);
            cv.drawRoundRect(r, bh / 2f, bh / 2f, line);
            p.setShader(null);
            p.setColor(TXT);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(bh * .42f);
            cv.drawText("按住", r.centerX(), r.centerY() + bh * .14f, p);
            postInvalidateOnAnimation();
        }
    }

    private GlassDemos() {}
}
