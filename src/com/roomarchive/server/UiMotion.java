package com.roomarchive.server;

import android.animation.TimeInterpolator;

/**
 * 动效 token：数值直接对齐 fluidglass-ui 的 CSS，不凭手感拍。
 *
 * 上游原文（references/fluid-glass-material.css）：
 *   .fg-card   transition: transform .28s cubic-bezier(.2,.8,.2,1), box-shadow .28s ease, border-color .28s ease
 *   .fg-panel  transition: transform .34s cubic-bezier(.2,.8,.2,1), opacity .24s ease
 *   .fg-backdrop / toast / switch  .24s / .2s / .2s ease
 *
 * 原生动画统一走这里，别每个页面各写一套时长。
 */
public final class UiMotion {

    /** 卡片位移/缩放/玻璃层位移动画：280ms */
    public static final int CARD = 280;
    /** 面板、抽屉、整页入场：340ms */
    public static final int PANEL = 340;
    /** 淡入淡出、遮罩、Toast、开关：240ms */
    public static final int FADE = 240;
    /** 极短反馈（按压、轻点回弹）：200ms */
    public static final int PRESS = 200;

    /** 子块错峰间隔，按 1/10 个 PANEL 取整 */
    public static final int STAGGER = 34;

    /** cubic-bezier(.2,.8,.2,1)：起步快、收尾软，原版所有 transform 都用这条 */
    public static final TimeInterpolator EASE_OUT = new TimeInterpolator() {
        @Override
        public float getInterpolation(float t) {
            // 三次贝塞尔 (0.2,0.8) (0.2,1) 的解析解太贵，这里用等价的近似：先快后慢的双段幂函数
            if (t <= 0f) return 0f;
            if (t >= 1f) return 1f;
            float fast = 1f - (float) Math.pow(1f - t, 3.2f);   // 主要位移
            float tail = (float) Math.sin(t * Math.PI * .5);     // 收尾压平
            return fast * .72f + tail * .28f;
        }
    };

    /** 原版的 linear/ease 段：用于透明度变化 */
    public static final TimeInterpolator EASE = new TimeInterpolator() {
        @Override
        public float getInterpolation(float t) {
            if (t <= 0f) return 0f;
            if (t >= 1f) return 1f;
            return t * t * (3f - 2f * t);
        }
    };


    /** 按下：缩到 0.98，PRESS 时长，原版曲线 */
    public static void pressIn(android.view.View v) {
        v.animate().scaleX(0.98f).scaleY(0.98f)
                .setDuration(PRESS).setInterpolator(EASE_OUT).start();
    }

    /** 松开：回到 1，用 CARD 时长收尾，比按下慢一点，手感不弹跳 */
    public static void pressOut(android.view.View v) {
        v.animate().scaleX(1f).scaleY(1f)
                .setDuration(CARD).setInterpolator(EASE_OUT).start();
    }

    /** 子块错峰入场：用于列表/栅格渲染完之后，超出 12 个不再延迟，避免长列表拖尾 */
    public static void staggerIn(android.view.ViewGroup group) {
        int n = Math.min(group.getChildCount(), 12);
        for (int i = 0; i < n; i++) {
            android.view.View c = group.getChildAt(i);
            if (c == null || c.getVisibility() != android.view.View.VISIBLE) continue;
            c.setAlpha(0f);
            c.setTranslationY(group.getResources().getDisplayMetrics().density * 10f);
            c.animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * STAGGER)
                    .setDuration(CARD)
                    .setInterpolator(EASE_OUT)
                    .start();
        }
    }

    /** 选中反馈：给当前 tab 一个轻微放大回位，替代没有指示器的硬切 */
    public static void select(android.view.View v) {
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.animate().scaleX(1f).scaleY(1f)
                .setDuration(CARD).setInterpolator(EASE_OUT).start();
    }

    private UiMotion() {}
}
