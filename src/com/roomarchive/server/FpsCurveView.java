package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** 60 秒帧率折线：横轴 60 个采样点，纵轴 0–120 fps */
public class FpsCurveView extends View {

    private final float[] data = new float[60];
    private int count = 0;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public FpsCurveView(Context c) { super(c); }

    public void push(float fps) {
        if (count < data.length) data[count++] = fps;
        else {
            System.arraycopy(data, 1, data, 0, data.length - 1);
            data[data.length - 1] = fps;
        }
        invalidate();
    }

    public void clear() { count = 0; invalidate(); }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(0x22FFFFFF);
        for (int i = 1; i < 4; i++) cv.drawLine(0, h * i / 4, w, h * i / 4, p);
        // 60fps 参考线
        p.setColor(0x5534D399);
        cv.drawLine(0, h - h * 60 / 120f, w, h - h * 60 / 120f, p);
        if (count < 2) return;
        p.setStrokeWidth(2);
        p.setColor(0xFF38BDF8);
        Path path = new Path();
        for (int i = 0; i < count; i++) {
            float x = w * i / (float) (data.length - 1);
            float v = Math.max(0, Math.min(120, data[i]));
            float y = h - v / 120f * h;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        cv.drawPath(path, p);
    }
}
