package com.roomarchive.server;

/**
 * P2 设计令牌（Java 侧）。
 *
 * 上游 fluidglass-ui 的材质参数原本只活在 CSS 里，原生代码要用时只能抄十六进制。
 * 这里把 DESIGN_SYSTEM.md 的固定值收成一处：颜色跟 res/values/colors.xml 一一对应，
 * 尺寸跟 res/values/dimens.xml 一一对应。改一处两边都知道。
 *
 * 硬性禁止（DESIGN_SYSTEM.md 原文，别在这里加）：
 * 方形卡片、粗重边框、高频大理石纹、默认折线图。图表上游只有 CSS 没有绘制代码，开了是空画布。
 */
public final class UiTokens {

    // ===== 三色 =====
    public static final int A = 0xFF00E7D2;      // glass_a 主光
    public static final int B = 0xFF3CC8FF;      // glass_b 次光
    public static final int C = 0xFF075F68;      // glass_c 底材

    public static final int KLEIN_A = 0xFF3158FF;
    public static final int KLEIN_B = 0xFFFF6531;
    public static final int KLEIN_C = 0xFF20252E;

    public static final int CHROME_A = 0xFFEEF2F3;
    public static final int CHROME_B = 0xFF6C7780;
    public static final int CHROME_C = 0xFF11171D;

    // ===== 材质 =====
    /** 底材不透明度，对应 CSS --surface-opacity */
    public static final float SURFACE_OPACITY = 0.08f;
    /** 背景模糊半径（px，WebView 里即 dp） */
    public static final int BLUR = 16;
    /** 噪点强度，对应 CSS .fg-noise opacity */
    public static final float NOISE = 0.075f;

    // ===== 几何（canonical 卡片） =====
    public static final int CARD_HEIGHT = 144;
    public static final int CARD_RADIUS = 30;
    public static final int GAP = 14;

    /** 条带模式：圆角按卡片高度的 19% 收，144→27、116→22、104→20，与 canonical 30/144 同比例 */
    public static final float STRIP_RADIUS_RATIO = 0.19f;

    /** 条带模式的卡间距：canonical 14 压到 10，横滑时一屏能多露一点 */
    public static final int STRIP_GAP = 10;

    /** 条带模式数值字号 = 卡高 × 该系数（canonical 38/144 ≈ 0.264，条带给小卡更大视觉权重取 0.30） */
    public static final float VALUE_FONT_RATIO = 0.30f;

    public static int stripRadius(int heightDp) {
        int r = Math.round(heightDp * STRIP_RADIUS_RATIO);
        return Math.max(12, Math.min(CARD_RADIUS, r));
    }

    private UiTokens() {}
}
