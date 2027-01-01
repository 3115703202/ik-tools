package com.roomarchive.server;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 旧版 Java 页面统一外壳（2026 UI 2.0）。
 * 目标：让早期没有接 Compose / 液态玻璃的页面，也能拿到同一套
 * 「深色玻璃 + 冷光渐变 + 大标题 + 返回胶囊」的视觉，而不是各自平铺白底。
 */
public final class UiKit {

    private UiKit() {}

    /**
     * 让滚动根容器避开状态栏 / 导航栏。
     * 这些页面都开了 SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN，窗口铺到状态栏底下，
     * 如果只在内容 LinearLayout 上加内边距，滚上去的内容还是会钻到时间栏下面被压住；
     * 所以内边距要加在 ScrollView 自己身上（clipToPadding 默认开着，内容不越过这条线）。
     * 只有窗口真的铺到系统栏底下时 inset 才是非 0，普通窗口补 0，不会多出一块空白。
     */
    public static void skirtBars(final Activity a, final ScrollView sv, final int extraTop, final int extraBottom) {
        sv.setClipToPadding(true);
        sv.setPadding(0, extraTop, 0, extraBottom);
        if (Build.VERSION.SDK_INT < 21) return;
        sv.post(new Runnable() {
            @Override public void run() {
                try {
                    WindowInsets wi = a.getWindow().getDecorView().getRootWindowInsets();
                    if (wi == null) return;
                    int t = Math.max(0, wi.getSystemWindowInsetTop());
                    int b = Math.max(0, wi.getSystemWindowInsetBottom());
                    if (t == 0 && b == 0) return;
                    sv.setPadding(0, extraTop + t, 0, extraBottom + b);
                } catch (Throwable ignored) {}
            }
        });
    }

    /** 统一页头：返回胶囊 + 小标签 + 渐变标题 + 一句说明。 */
    public static LinearLayout header(Activity a, String kicker, String title, String sub) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(a);
        back.setText("‹");
        back.setTextSize(28);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setGravity(Gravity.CENTER);
        back.setTextColor(Tools.isDark(a) ? 0xFFF3F7FF : 0xFF0B1526);
        back.setBackground(Tools.liquidGlassCard(a, 21));
        back.setOnClickListener(v -> a.finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(a, 42), dp(a, 42));
        top.addView(back, blp);

        TextView mark = new TextView(a);
        mark.setText("IK · " + kicker);
        mark.setTextSize(10);
        mark.setLetterSpacing(0.14f);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setTextColor(Tools.accentColor(a));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1);
        mlp.leftMargin = dp(a, 12);
        top.addView(mark, mlp);

        box.addView(top);

        TextView t = Tools.pageTitle(a, title);
        t.setTextSize(28);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(a, 18);
        box.addView(t, tlp);

        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(a);
            s.setText(sub);
            s.setTextSize(13);
            s.setTextColor(Tools.subTextColor(a));
            s.setLineSpacing(dp(a, 2), 1f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = dp(a, 7);
            slp.bottomMargin = dp(a, 18);
            box.addView(s, slp);
        }
        return box;
    }

    /** 统一玻璃面板：页面里所有内容块都套这个，不再出现实心白卡。 */
    public static LinearLayout panel(Context c) {
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16));
        p.setBackground(Tools.liquidGlassCard(c, 20));
        Tools.setElevation(p, 8);
        return p;
    }

    /** 小标签胶囊：用于状态、分类、数字。 */
    public static TextView chip(Context c, String text, int color) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(11);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(color);
        v.setPadding(dp(c, 11), dp(c, 5), dp(c, 11), dp(c, 5));
        v.setBackground(Tools.tintPill(c, color, 12));
        return v;
    }

    /** 主按钮：filled 蓝紫渐变 / ghost 玻璃描边。 */
    public static TextView button(Context c, String text, boolean filled, Runnable action) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(15);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(filled ? 0xFFFFFFFF : Tools.textColor(c));
        v.setBackground(filled ? Tools.pillButton(c, 48, true) : Tools.liquidGlassCard(c, 24));
        v.setOnClickListener(x -> action.run());
        Tools.addPressAnimation(v);
        return v;
    }


    /** 统一玻璃弹窗：替代系统白色 AlertDialog，按钮也用同一套主/次样式。 */
    public static android.app.Dialog sheet(final Context c, String title, String message,
                                           String posText, final Runnable posAction,
                                           String negText, final Runnable negAction) {
        final android.app.Dialog d = new android.app.Dialog(c);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 16));
        box.setBackground(Tools.liquidGlassCard(c, 24));

        TextView t = new TextView(c);
        t.setText(title == null ? "" : title);
        t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(c));
        box.addView(t);

        if (message != null && !message.isEmpty()) {
            TextView m = new TextView(c);
            m.setText(message);
            m.setTextSize(13);
            m.setTextColor(Tools.subTextColor(c));
            m.setLineSpacing(dp(c, 3), 1f);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
            mlp.topMargin = dp(c, 10);
            box.addView(m, mlp);
        }

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(c, 16);
        if (negText != null) {
            TextView neg = button(c, negText, false, () -> {
                d.dismiss();
                if (negAction != null) negAction.run();
            });
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, dp(c, 46), 1);
            nlp.rightMargin = dp(c, 10);
            row.addView(neg, nlp);
        }
        TextView pos = button(c, posText == null ? "确定" : posText, true, () -> {
            d.dismiss();
            if (posAction != null) posAction.run();
        });
        row.addView(pos, new LinearLayout.LayoutParams(0, dp(c, 46), 1));
        box.addView(row);

        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setLayout(dp(c, 320), -2);
            w.setDimAmount(0.55f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        d.show();
        return d;
    }

    /** 统一玻璃进度弹窗，替代系统白色 ProgressDialog。 */
    public static android.app.Dialog progress(Context c, String title) {
        android.app.Dialog d = new android.app.Dialog(c);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        d.setCancelable(false);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 18));
        box.setBackground(Tools.liquidGlassCard(c, 24));

        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(c));
        box.addView(t);

        android.widget.ProgressBar bar = new android.widget.ProgressBar(c, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(c, 8));
        blp.topMargin = dp(c, 14);
        box.addView(bar, blp);

        TextView pct = new TextView(c);
        pct.setText("0%");
        pct.setTextSize(12);
        pct.setTextColor(Tools.subTextColor(c));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = dp(c, 8);
        box.addView(pct, plp);

        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setLayout(dp(c, 300), -2);
            w.setDimAmount(0.55f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        d.show();
        return d;
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** 一行键值：左说明 / 右状态。 */
    public static LinearLayout statRow(Context c, String k, String v, int color) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(c, 9), 0, dp(c, 9));
        TextView key = new TextView(c);
        key.setText(k);
        key.setTextSize(13);
        key.setTextColor(Tools.subTextColor(c));
        row.addView(key, new LinearLayout.LayoutParams(0, -2, 1));
        TextView val = new TextView(c);
        val.setText(v);
        val.setTextSize(13);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setTextColor(color);
        row.addView(val);
        return row;
    }
}
