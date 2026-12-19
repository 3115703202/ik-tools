package com.roomarchive.server;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * 玻璃卡片：底层流体 + 表面高光 + 边缘光 + 指标文字。
 * 视觉 token 对齐 fluidglass-ui：圆角 30dp、144dp 高、surface 0.08~0.10。
 */
public class GlassCard extends View {

    private final GlassFluid fluid = new GlassFluid();
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Matrix shaderMatrix = new Matrix();
    private BitmapShader shader;

    private String eyebrow = "SIGNAL", label = "Metric", value = "12", unit = "units";
    private float change = 20f;
    private long lastFrame = 0;

    private final int radius;
    private final float density;

    public GlassCard(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;
        radius = (int) (26 * density);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);   // BitmapShader + 渐变在软件层更稳
        setWillNotDraw(false);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(density);
    }

    public GlassCard config(int a, int b, int c, float seed, float speed) {
        fluid.colorA = a;
        fluid.colorB = b;
        fluid.colorC = c;
        fluid.seed = seed;
        fluid.speed = speed;
        return this;
    }

    public GlassCard text(String eyebrow, String label, String value, String unit, float change) {
        this.eyebrow = eyebrow;
        this.label = label;
        this.value = value;
        this.unit = unit;
        this.change = change;
        invalidate();
        return this;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        int bw = 76;
        int bh = Math.max(20, Math.round(bw * h / (float) Math.max(1, w)));
        fluid.setSize(bw, bh);
        shader = null;
        clip.reset();
        clip.addRoundRect(0, 0, w, h, radius, radius, Path.Direction.CW);
    }

    private void ensureShader(int w, int h) {
        if (shader != null || fluid.bitmap == null) return;
        shader = new BitmapShader(fluid.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        bitmapPaint.setShader(shader);
        float sx = w / (float) fluid.bitmap.getWidth();
        float sy = h / (float) fluid.bitmap.getHeight();
        shaderMatrix.reset();
        shaderMatrix.setScale(sx, sy);
        shader.setLocalMatrix(shaderMatrix);
        // 材质表面：极轻的一层冷白，让玻璃有厚度
        tintPaint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0x14FFFFFF, 0x04FFFFFF, 0x0022D3EE, 0x10000000},
                new float[]{0f, .32f, .68f, 1f}, Shader.TileMode.CLAMP));
        // 内缘光：左上偏亮，右下收
        rimPaint.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0x66FFFFFF, 0x14FFFFFF, 0x00FFFFFF, 0x33FFFFFF},
                new float[]{0f, .35f, .7f, 1f}, Shader.TileMode.CLAMP));
        glowPaint.setShader(new RadialGradient(w * .5f, -h * .25f, h * 1.1f,
                new int[]{0x2222D3EE, 0x00000000}, null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        ensureShader(w, h);

        long now = System.nanoTime();
        if (lastFrame != 0) {
            float dt = (now - lastFrame) / 1e9f;
            if (dt > 0.033f) {                      // 锁 30fps 以内，别为一张卡片把手机烤了
                fluid.step(Math.min(dt, 0.08f));
                lastFrame = now;
            }
        } else {
            lastFrame = now;
            fluid.step(0.016f);
        }

        canvas.save();
        canvas.clipPath(clip);
        // 底：深色玻璃
        canvas.drawColor(0xCC050A0F);
        if (fluid.ready()) canvas.drawRect(0, 0, w, h, bitmapPaint);
        canvas.drawRect(0, 0, w, h, tintPaint);
        canvas.drawRect(0, 0, w, h, glowPaint);

        // 顶部高光宽带
        Paint top = new Paint(Paint.ANTI_ALIAS_FLAG);
        top.setShader(new LinearGradient(0, 0, 0, h * .28f,
                0x1AFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h * .28f, top);
        canvas.restore();

        // 边框
        canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, radius, radius, rimPaint);

        // 文字
        float pad = 16 * density;
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(9.5f * density);
        textPaint.setColor(0xAA9BE7DC);
        textPaint.setLetterSpacing(0.14f);
        canvas.drawText(eyebrow, pad, pad + 8 * density, textPaint);

        textPaint.setLetterSpacing(0f);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        textPaint.setTextSize(11.5f * density);
        textPaint.setColor(0xCCE7FBF7);
        canvas.drawText(label, pad, pad + 26 * density, textPaint);

        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(34 * density);
        textPaint.setColor(0xFFF3FFFB);
        canvas.drawText(value, pad, h - pad - 12 * density, textPaint);
        float vw = textPaint.measureText(value);
        textPaint.setTextSize(11 * density);
        textPaint.setColor(0x99CFEDE6);
        canvas.drawText(unit, pad + vw + 6 * density, h - pad - 14 * density, textPaint);

        boolean up = change >= 0;
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(11 * density);
        textPaint.setColor(up ? 0xCC6BF0C9 : 0xCCFF9C8A);
        String chg = (up ? "▲ " : "▼ ") + Math.round(Math.abs(change)) + "%";
        canvas.drawText(chg, pad, h - pad + 2 * density, textPaint);
        textPaint.setColor(0x77CFEDE6);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        canvas.drawText("较上一周期", pad + textPaint.measureText(chg) + 8 * density, h - pad + 2 * density, textPaint);

        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                fluid.poke(e.getX() / getWidth(), e.getY() / getHeight());
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                fluid.release();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
