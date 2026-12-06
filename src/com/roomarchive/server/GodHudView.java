package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * 上帝模式 HUD：只画准星、网格、地平线和刻度，不拦截触摸。
 * 5.5.1 起并入物体识别，由底部「上帝模式」开关显隐，不再单独占一个工具入口。
 */
public class GodHudView extends View {

    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public GodHudView(Context c) {
        super(c);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        setClickable(false);
        setFocusable(false);
        text.setColor(0xCC7CFFCB);
        text.setTextSize(11f * getResources().getDisplayMetrics().scaledDensity);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(1f);
        grid.setColor(0x337CFFCB);
        for (int i = 1; i < 6; i++) {
            float x = w * i / 6f, y = h * i / 6f;
            c.drawLine(x, 0, x, h, grid);
            c.drawLine(0, y, w, y, grid);
        }

        grid.setColor(0xAA7CFFCB);
        grid.setStrokeWidth(1.6f);
        float cx = w / 2f, cy = h / 2f;
        c.drawCircle(cx, cy, Math.min(w, h) * 0.12f, grid);
        c.drawLine(cx - 28, cy, cx - 9, cy, grid);
        c.drawLine(cx + 9, cy, cx + 28, cy, grid);
        c.drawLine(cx, cy - 28, cx, cy - 9, grid);
        c.drawLine(cx, cy + 9, cx, cy + 28, grid);

        grid.setColor(0x557CFFCB);
        grid.setStrokeWidth(1f);
        c.drawLine(0, h * 0.62f, w, h * 0.62f, grid);
        for (int i = 0; i <= 10; i++) {
            float x = w * i / 10f;
            float len = (i % 5 == 0) ? 12 : 6;
            c.drawLine(x, h * 0.62f - len, x, h * 0.62f + len, grid);
        }

        text.setColor(0xCC7CFFCB);
        c.drawText("GOD MODE  //  LOCAL VISION", 18, 34, text);
        text.setColor(0x887CFFCB);
        c.drawText("CROSSHAIR  ·  GRID  ·  RANGE", 18, 52, text);
        text.setColor(0x997CFFCB);
        String foot = "OBSERVE  ·  NO UPLOAD";
        c.drawText(foot, w - text.measureText(foot) - 18, h - 20, text);
    }
}
