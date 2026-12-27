package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * IK 快传 5.5.200 · 传输速度小曲线
 *
 * 一条 60 个采样点的折线（最近约 18 秒），配一条淡淡的中轴。
 * 只有一个用途：速度掉下去的时候能一眼看出是「一直慢」还是「刚掉」，
 * 排查「为什么这次只有 2MB/s」不用再靠猜。
 */
public class IKShareSpeed extends View {

    private static final int N = 60;
    private final float[] v = new float[N];
    private int at = 0;
    private int count = 0;
    private float peak = 1f;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axis = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path area = new Path();

    public IKShareSpeed(Context c) {
        super(c);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(1.6f));
        line.setColor(0xFF22D3EE);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0x2222D3EE);
        axis.setStyle(Paint.Style.STROKE);
        axis.setStrokeWidth(dp(0.7f));
        axis.setColor(0x33FFFFFF);
        text.setColor(0x88A8C4E6);
        text.setTextSize(dp(9));
    }

    private float dp(float x) { return x * getResources().getDisplayMetrics().density; }

    public void reset() {
        at = 0;
        count = 0;
        peak = 1f;
        invalidate();
    }

    /** 引擎每 300ms 回一次速度，直接喂进来；>0 才算一个采样 */
    public void push(double mb) {
        if (mb < 0) mb = 0;
        v[at] = (float) mb;
        at = (at + 1) % N;
        if (count < N) count++;
        if (v[at == 0 ? N - 1 : at - 1] > peak) peak = v[at == 0 ? N - 1 : at - 1];
        if (peak <= 0.05f) peak = 1f;
        invalidate();
    }

    @Override protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float top = dp(2), bottom = h - dp(11);
        cv.drawLine(0, (top + bottom) / 2, w, (top + bottom) / 2, axis);
        if (count < 2) {
            cv.drawText("等第一个速度样本…", dp(2), h - dp(2), text);
            return;
        }
        float stepX = (float) w / (N - 1);
        path.reset();
        area.reset();
        int start = count < N ? 0 : at;
        boolean first = true;
        for (int i = 0; i < count; i++) {
            int idx = (start + i) % N;
            float x = i * stepX;
            float y = bottom - (v[idx] / peak) * (bottom - top);
            if (first) {
                path.moveTo(x, y);
                area.moveTo(x, bottom);
                area.lineTo(x, y);
                first = false;
            } else {
                path.lineTo(x, y);
                area.lineTo(x, y);
            }
        }
        area.lineTo((count - 1) * stepX, bottom);
        area.close();
        cv.drawPath(area, fill);
        cv.drawPath(path, line);
        cv.drawText(String.format(java.util.Locale.US, I18n.t("峰值 %.1f MB/s"), peak), dp(2), h - dp(2), text);
    }
}
