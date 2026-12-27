package com.roomarchive.server;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

/** 左侧旋转悬浮球：点击切换方向，可拖动。 */
public class RotateBallService extends Service {
    public static boolean RUNNING = false;
    private WindowManager wm;
    private TextView ball;
    private WindowManager.LayoutParams lp;
    private float downX, downY;
    private int startX, startY;
    private boolean moved;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        Fg.go(this, "overlay", I18n.t("旋转悬浮球运行中"), 34);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ball = new TextView(this);
        ball.setText("↻");
        ball.setTextSize(20);
        ball.setGravity(Gravity.CENTER);
        ball.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xCC6B7280);
        g.setStroke(dp(1), 0x33FFFFFF);
        ball.setBackground(g);
        lp = new WindowManager.LayoutParams(dp(54), dp(54),
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        lp.x = dp(8);
        try { wm.addView(ball, lp); RUNNING = true; } catch (Throwable t) { stopSelf(); return; }
        ball.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX(); downY = e.getRawY(); startX = lp.x; startY = lp.y; moved = false; return true;
                }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    int dx = (int) (e.getRawX() - downX), dy = (int) (e.getRawY() - downY);
                    if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
                    lp.x = startX + dx; lp.y = startY + dy;
                    try { wm.updateViewLayout(ball, lp); } catch (Throwable ignored) {}
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_UP) {
                    if (!moved) cycle();
                    return true;
                }
                return false;
            }
        });
    }

    private void cycle() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(this)) {
            Toast.makeText(this, "请先在 App 内允许修改系统设置", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            int cur = Settings.System.getInt(getContentResolver(), Settings.System.USER_ROTATION, 0);
            int next = (cur + 1) % 4;
            Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
            Settings.System.putInt(getContentResolver(), Settings.System.USER_ROTATION, next);
            Toast.makeText(this, "方向 " + (next * 90) + "°", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "切换失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override public void onDestroy() {
        try { if (ball != null && wm != null) wm.removeView(ball); } catch (Throwable ignored) {}
        RUNNING = false;
        super.onDestroy();
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
