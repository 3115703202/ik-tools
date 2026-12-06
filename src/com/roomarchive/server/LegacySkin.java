package com.roomarchive.server;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

/**
 * 旧页面统一皮肤（2026 UI 2.0 兼容层）。
 *
 * 很多早期 Java 页面仍是 2022 年的白底 + 深灰字，没有接 Compose 或液态玻璃。
 * 这里不逐页硬改布局，而是在 BaseActivity 内容挂载后做一次轻量遍历：
 * - 近白色的页面底 → bgWithGlow 冷光渐变
 * - 近白色的卡片底 → liquidGlassCard 半透明玻璃
 * - 深色近灰文字（仅深色主题）→ 主题文字色，避免深底深字看不见
 * 彩色按钮、彩色状态胶囊、图片、WebView、相机预览都不动。
 */
final class LegacySkin {

    private LegacySkin() {}

    static void apply(Activity a) {
        try {
            // 相机取景 / 全屏色彩测试 / 画布类页面有自己的取景层，不能铺底也不能改字色
            String name = a.getClass().getSimpleName();
            if (name.equals("AICameraActivity") || name.equals("LensActivity")
                    || name.equals("PanoramaActivity") || name.equals("QrScanActivity")
                    || name.equals("ShikongActivity") || name.equals("ScreenTestActivity")
                    || name.equals("PetActivity")) {
                return;
            }
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null || content.getChildCount() == 0) return;
            View root = content.getChildAt(0);
            boolean dark = Tools.isDark(a);
            if (isPlainLight(root.getBackground()) || root.getBackground() == null) {
                root.setBackground(Tools.bgWithGlow(a));
            }
            walk(a, root, true, dark, 0);
        } catch (Throwable ignored) {
        }
    }

    private static void walk(Activity a, View v, boolean root, boolean dark, int depth) {
        if (v == null || depth > 60) return;
        if (v instanceof android.webkit.WebView || v instanceof android.view.SurfaceView
                || v instanceof android.view.TextureView) return;
        if (!root && isPlainLight(v.getBackground())) {
            float radius = 18f;
            if (v instanceof EditText) radius = 12f;
            v.setBackground(Tools.liquidGlassCard(a, radius));
        }
        if (dark && v instanceof TextView) {
            tintText(a, (TextView) v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                walk(a, g.getChildAt(i), false, dark, depth + 1);
            }
        }
    }

    private static void tintText(Activity a, TextView tv) {
        int color = tv.getCurrentTextColor();
        if (isNearGrayDark(color)) {
            tv.setTextColor(Color.alpha(color) == 0 ? color : Tools.textColor(a));
        }
        try {
            ColorStateList hint = tv.getHintTextColors();
            if (hint != null) {
                int hc = hint.getDefaultColor();
                if (isNearGrayDark(hc) || isNearGrayMid(hc)) {
                    tv.setHintTextColor(Tools.subTextColor(a));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 只在“近白/近浅灰”的实心底上动手，保留品牌色、渐变、LayerDrawable。 */
    private static boolean isPlainLight(Drawable d) {
        int c = solidColor(d);
        if (c == 0) return false;
        if (Color.alpha(c) < 220) return false;
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return min >= 214 && (max - min) <= 28;
    }

    private static int solidColor(Drawable d) {
        try {
            if (d instanceof ColorDrawable) {
                return ((ColorDrawable) d).getColor();
            }
            if (d instanceof GradientDrawable) {
                if (Build.VERSION.SDK_INT >= 24) {
                    ColorStateList cs = ((GradientDrawable) d).getColor();
                    if (cs != null) return cs.getDefaultColor();
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 近灰且偏深：典型旧文案 0xFF111114 / 0xFF33333A / 0xFF6B6B75。 */
    private static boolean isNearGrayDark(int c) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return (max - min) <= 22 && max < 120;
    }

    private static boolean isNearGrayMid(int c) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return (max - min) <= 22 && max < 190;
    }
}
