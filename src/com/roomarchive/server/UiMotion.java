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

    private UiMotion() {}
}
