package com.roomarchive.server;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * 5.5.142：统一玻璃轻提示。
 *
 * 系统 Toast 在 Android 11+ 由系统绘制（带应用图标、灰底），样式不受应用控制，
 * 所以在需要和玻璃 UI 对齐的位置改用这条：顶部滑入 240ms、停留 2.2s、滑出 200ms。
 * 只用于页面内的短提示；跨页面的后台提示仍然走系统 Toast（避免 Activity 已结束时无处可挂）。
 */
public final class GlassToast {

    private static final String TAG = "ik_glass_toast";

    public static void show(Activity a, String msg) {
        if (a == null || msg == null || msg.isEmpty()) return;
        try {
            if (a.isFinishing()) return;
            if (android.os.Build.VERSION.SDK_INT >= 17 && a.isDestroyed()) return;
            final ViewGroup root = a.findViewById(android.R.id.content);
            if (root == null) return;
            // 同一条提示不叠罗汉：先把上一条撤掉
            View old = root.findViewWithTag(TAG);
            if (old != null) root.removeView(old);

            final TextView t = new TextView(a);
            t.setTag(TAG);
            t.setText(msg);
            t.setTextSize(13);
            t.setTextColor(0xFFF3F7FF);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(a, 18), dp(a, 12), dp(a, 18), dp(a, 12));
            t.setBackground(Tools.liquidGlassCard(a, 18));
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                t.setElevation(dp(a, 10));
            }

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            // 让开状态栏和页面标题，不遮返回键
            lp.topMargin = dp(a, 72);
            t.setAlpha(0f);
            t.setTranslationY(-dp(a, 12));
            root.addView(t, lp);
            t.animate().alpha(1f).translationY(0f)
                    .setDuration(UiMotion.FADE)
                    .setInterpolator(UiMotion.EASE_OUT)
                    .start();

            t.postDelayed(() -> {
                try {
                    t.animate().alpha(0f).translationY(-dp(a, 8))
                            .setDuration(200)
                            .setInterpolator(UiMotion.EASE)
                            .withEndAction(() -> {
                                try { root.removeView(t); } catch (Throwable ignored) {}
                            })
                            .start();
                } catch (Throwable ignored) {}
            }, 2200);
        } catch (Throwable ignored) {}
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }

    private GlassToast() {}
}
