package com.roomarchive.server;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 5.5.142：骨架屏与空态。
 *
 * 之前加载中基本是一行"加载中…"灰字，列表为空就是一行"暂无数据"，
 * 页面在这两个状态下看着像坏了。这里统一成：加载中用呼吸骨架条，空态用图标块 + 标题 + 说明。
 */
public final class Skeleton {

    /** 骨架条：n 行，宽度依次收窄，1.2s 呼吸 */
    public static View loading(Context c, int rows) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Tools.dp(c, 14);
        box.setPadding(pad, pad, pad, pad);
        box.setBackground(Tools.liquidGlassCard(c, 16));
        int n = Math.max(1, Math.min(rows, 6));
        for (int i = 0; i < n; i++) {
            View bar = new View(c);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Tools.dp(c, 6));
            g.setColor(0x33FFFFFF);
            bar.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    i % 3 == 2 ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                    Tools.dp(c, 12));
            if (i % 3 == 2) lp.width = Tools.dp(c, 140);
            lp.bottomMargin = Tools.dp(c, 10);
            box.addView(bar, lp);
            breathe(bar, i * 120L);
        }
        return box;
    }

    /** 空态：图标块 + 标题 + 说明，整块 200ms 淡入 */
    public static View empty(Context c, String title, String desc) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Tools.dp(c, 22);
        box.setPadding(pad, pad, pad, pad);

        TextView icon = new TextView(c);
        icon.setText("○");
        icon.setTextSize(26);
        icon.setTextColor(0x66FFFFFF);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Tools.liquidGlassCard(c, 18));
        box.addView(icon, new LinearLayout.LayoutParams(Tools.dp(c, 56), Tools.dp(c, 56)));

        TextView t = new TextView(c);
        t.setText(title == null ? "" : title);
        t.setTextSize(14);
        t.setTextColor(Tools.textColor(c));
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Tools.dp(c, 12);
        box.addView(t, tlp);

        if (desc != null && !desc.isEmpty()) {
            TextView d = new TextView(c);
            d.setText(desc);
            d.setTextSize(12);
            d.setTextColor(Tools.subTextColor(c));
            d.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Tools.dp(c, 6);
            box.addView(d, dlp);
        }

        box.setAlpha(0f);
        box.animate().alpha(1f).setDuration(UiMotion.PRESS).setInterpolator(UiMotion.EASE).start();
        return box;
    }

    /** 呼吸：0.45 到 0.85 来回，页面销毁时自动停 */
    private static void breathe(final View v, long delay) {
        try {
            final android.animation.ObjectAnimator anim = android.animation.ObjectAnimator
                    .ofFloat(v, "alpha", 0.85f, 0.45f);
            anim.setDuration(600);
            anim.setStartDelay(delay);
            anim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            anim.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            anim.setInterpolator(UiMotion.EASE);
            v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {}
                @Override public void onViewDetachedFromWindow(View view) {
                    try { anim.cancel(); } catch (Throwable ignored) {}
                }
            });
            anim.start();
        } catch (Throwable ignored) {}
    }

    private Skeleton() {}
}
