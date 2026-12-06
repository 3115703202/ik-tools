package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** 极简走势图：两条折线（电池温度 / 内存占用），带自适应刻度。 */
public class TrendView extends View {

    private final float[] temp = new float[60];
    private final float[] mem = new float[60];
    private int count = 0;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TrendView(Context c) { super(c); }

    public void push(float t, float m) {
        if (count < temp.length) {
            temp[count] = t; mem[count] = m; count++;
        } else {
            System.arraycopy(temp, 1, temp, 0, temp.length - 1);
            System.arraycopy(mem, 1, mem, 0, mem.length - 1);
            temp[temp.length - 1] = t; mem[mem.length - 1] = m;
        }
        invalidate();
    }

    public void reset() { count = 0; invalidate(); }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        float w = getWidth(), h = getHeight();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(0x22FFFFFF);
        for (int i = 1; i < 4; i++) {
            float y = h * i / 4f;
            cv.drawLine(0, y, w, y, p);
        }
        if (count < 2) {
            p.setColor(0x66FFFFFF);
            cv.drawText("采集中…", 12, h / 2, p);
            return;
        }
        drawLine(cv, temp, w, h, 0xFFF59E0B, 20f, 60f);
        drawLine(cv, mem, w, h, 0xFF38BDF8, 0f, 100f);
    }

    private void drawLine(Canvas cv, float[] arr, float w, float h, int color, float min, float max) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f);
        p.setColor(color);
        Path path = new Path();
        for (int i = 0; i < count; i++) {
            float x = w * i / (float) (arr.length - 1);
            float v = Math.max(min, Math.min(max, arr[i]));
            float y = h - (v - min) / (max - min) * h;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        cv.drawPath(path, p);
    }
}
