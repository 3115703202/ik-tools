package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.Random;

/**
 * 全屏代码雨：纯绘制的背景装饰，不读任何系统数据、不联网。
 * 字库里只有 0/1 和几个假字符，刻意避开真实协议名，避免看起来像在干什么真事。
 */
public class MatrixRainView extends View {

    private static final char[] GLYPHS = "01ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄ".toCharArray();

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int[] y;
    private int[] speed;
    private char[][] glyph;
    private float density = 0.55f;
    private int color = 0xFF2BE06B;
    private boolean wantRun, attached, windowVisible = true, viewVisible = true;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!shouldRun()) return;
            invalidate();
            handler.postDelayed(this, 70);
        }
    };

    public MatrixRainView(Context c) {
        super(c);
        paint.setTypeface(android.graphics.Typeface.MONOSPACE);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    public void setRainColor(int c) {
        color = c;
        invalidate();
    }

    /** 0.3 = 稀一点，0.8 = 密一点 */
    public void setDensity(float d) {
        density = Math.max(0.2f, Math.min(0.9f, d));
        rebuild();
    }

    public void setRunning(boolean on) {
        wantRun = on;
        sync();
    }

    private boolean shouldRun() {
        return wantRun && attached && windowVisible && viewVisible && getVisibility() == VISIBLE;
    }

    private void sync() {
        handler.removeCallbacks(tick);
        if (shouldRun()) {
            rebuild();
            handler.post(tick);
        } else {
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        sync();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowVisible = visibility == VISIBLE;
        sync();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        viewVisible = visibility == VISIBLE;
        sync();
    }

    private void rebuild() {
        int w = Math.max(1, getWidth());
        float step = getContext().getResources().getDisplayMetrics().density * 14f;
        int cols = Math.max(6, (int) (w / step));
        y = new int[cols];
        speed = new int[cols];
        glyph = new char[cols][];
        int rows = Math.max(8, (int) (getHeight() / (step * 1.35f)));
        for (int i = 0; i < cols; i++) {
            y[i] = -rnd.nextInt(rows);
            speed[i] = 1 + rnd.nextInt(3);
            glyph[i] = new char[Math.max(6, rows)];
            for (int j = 0; j < glyph[i].length; j++) glyph[i][j] = GLYPHS[rnd.nextInt(GLYPHS.length)];
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        rebuild();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (y == null || getHeight() == 0) return;
        float step = getContext().getResources().getDisplayMetrics().density * 14f;
        int rows = Math.max(8, (int) (getHeight() / (step * 1.35f)));
        paint.setTextSize(step * 0.92f);

        for (int i = 0; i < y.length; i++) {
            if (rnd.nextFloat() > density) continue;
            int head = y[i];
            for (int k = 0; k < 9; k++) {
                int row = head - k;
                if (row < 0 || row >= rows) continue;
                int alpha = 255 - k * 20;
                if (alpha <= 10) continue;
                paint.setColor(color);
                paint.setAlpha(alpha);
                if (k == 0) paint.setAlpha(255);
                char g = glyph[i][(row + k * 3) % glyph[i].length];
                if (rnd.nextInt(6) == 0) g = GLYPHS[rnd.nextInt(GLYPHS.length)];
                c.drawText(String.valueOf(g), i * step + 2, row * step * 1.35f + step, paint);
            }
            y[i] += speed[i];
            if (y[i] > rows + 12) {
                y[i] = -rnd.nextInt(20);
                speed[i] = 1 + rnd.nextInt(3);
            }
        }
    }

    public void release() {
        wantRun = false;
        handler.removeCallbacks(tick);
    }
}
