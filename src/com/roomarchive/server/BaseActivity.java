package com.roomarchive.server;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

/** 公共基类：去标题栏，状态栏随主题自适应（深色深底深图标 / 浅色浅底浅图标） */
public class BaseActivity extends Activity {

    /** onCreate 时的主题版本号，onResume 发现不一致就整页重建 */
    private int themeEpoch = -1;
    /** onCreate 时的语言版本号，切中英文后让所有已开的页面自己重建 */
    private int langEpoch = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        themeEpoch = Tools.themeEpoch(this);
        langEpoch = I18n.epoch(this);
        Tools.applyStatusBar(this);
        try {
            // 页面入场/退场：340ms 原版曲线，系统关动画时直接跳过
            if (!P2.reduceMotion(this)) {
                overridePendingTransition(R.anim.ui_page_in, R.anim.ui_page_out);
            }
        } catch (Throwable ignored) {}
    }

    /** 统一内容入场：轻微缩放 + 上浮淡入，让页面切换不再硬切。 */
    @Override
    public void onContentChanged() {
        super.onContentChanged();
        try {
            android.view.ViewGroup content = (android.view.ViewGroup) findViewById(android.R.id.content);
            if (content != null && content.getChildCount() > 0) {
                View v = content.getChildAt(0);
                if (P2.reduceMotion(this) || P2.skipEnterMotion(this)) {
                    // 系统动画关闭 / 全屏取景页：直接显示，避免闪白和晕动。
                    v.setAlpha(1f);
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                    v.setTranslationX(0f);
                    v.setTranslationY(0f);
                } else if (isScrollContainer(v)) {
                    // 5.5.141：滚动页只做淡入，不再整页位移缩放。
                    // 之前 ScrollView 自己位移一次、里面那层 LinearLayout 又被当成"卡片"位移一次，
                    // 两层叠在一起看着像整页浮了两遍，真正的卡片反而没动。
                    v.setAlpha(0f);
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                    v.setTranslationX(0f);
                    v.setTranslationY(0f);
                    v.animate().alpha(1f)
                            .setDuration(UiMotion.FADE)
                            .setInterpolator(UiMotion.EASE)
                            .start();
                    staggerCards(v);
                } else {
                    v.setAlpha(0f);
                    v.setScaleX(0.97f);
                    v.setScaleY(0.97f);
                    v.setTranslationX(dp(10));
                    v.setTranslationY(dp(12));
                    v.animate()
                            .alpha(1f)
                            .scaleX(1f).scaleY(1f)
                            .translationX(0f)
                            .translationY(0f)
                            .setDuration(UiMotion.PANEL)
                            .setInterpolator(UiMotion.EASE_OUT)
                            .start();
                    staggerCards(v);
                }
                // 统一旧页面皮肤：内容挂载后补一层冷光底 / 玻璃卡 / 主题字色
                // P2：再补 48dp 触控热区与无障碍描述，所有旧页面一次覆盖。
                v.postDelayed(() -> {
                    LegacySkin.apply(BaseActivity.this);
                    P2.polish(v);
                    Tools.installPressFeedback(v);
                    I18n.apply(v);
                }, 30);
            }
        } catch (Throwable ignored) {}
    }

    /** ScrollView / HorizontalScrollView 这类整页滚动容器 */
    private boolean isScrollContainer(View v) {
        return v instanceof android.widget.ScrollView
                || v instanceof android.widget.HorizontalScrollView;
    }

    /**
     * 找到真正装着卡片的容器再错峰。
     * 页面普遍是 ScrollView → LinearLayout → 卡片，错峰要落在最后一层的子节点上，
     * 之前只取 content 第一个子 View 的子节点，滚动页里等于每页只有一层在动。
     * 这里最多往下钻三层：滚动容器穿过去，单壳容器也穿过去，直到遇到有多子节点的容器。
     */
    private ViewGroup findStaggerHost(View v) {
        View cur = v;
        for (int depth = 0; depth < 3; depth++) {
            if (!(cur instanceof ViewGroup)) return null;
            ViewGroup g = (ViewGroup) cur;
            if (g.getChildCount() == 0) return null;
            if (g.getChildCount() == 1) {
                View inner = g.getChildAt(0);
                if (inner instanceof ViewGroup) {
                    cur = inner;
                    continue;
                }
                return g;
            }
            return g;
        }
        return cur instanceof ViewGroup ? (ViewGroup) cur : null;
    }

    /** 卡片错峰入场：首屏最多 8 块，一块块浮上来 */
    private void staggerCards(View pageRoot) {
        ViewGroup host = findStaggerHost(pageRoot);
        if (host == null) return;
        int n = Math.min(8, host.getChildCount());
        for (int i = 0; i < n; i++) {
            View c = host.getChildAt(i);
            if (c == null || c.getVisibility() != View.VISIBLE) continue;
            if (c == pageRoot) continue;
            c.setAlpha(0f);
            c.setTranslationY(dp(18));
            c.setTranslationX(dp(6));
            try {
                c.setCameraDistance(6000f * getResources().getDisplayMetrics().density);
                c.setRotationY(5.5f);
                c.setRotationX(2.5f);
            } catch (Throwable ignored) {}
            c.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .translationX(0f)
                    .rotationY(0f)
                    .rotationX(0f)
                    .setStartDelay(40L + i * UiMotion.STAGGER)
                    .setDuration(UiMotion.CARD)
                    .setInterpolator(UiMotion.EASE_OUT)
                    .start();
        }
    }
    /** 重建前先确认自己还活着：已经 finish / 已销毁时再调 recreate 会直接抛异常。 */
    private void safeRecreate() {
        try {
            if (isFinishing()) return;
            if (android.os.Build.VERSION.SDK_INT >= 17 && isDestroyed()) return;
            recreate();
        } catch (Throwable ignored) {}
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 所有旧功能页返回统一走“回退”转场，不再硬切。 */
    @Override
    public void finish() {
        super.finish();
        try {
            if (!P2.reduceMotion(this)) {
                overridePendingTransition(R.anim.ui_back_in, R.anim.ui_back_out);
            }
        } catch (Throwable ignored) {}
    }

    /** 切后台：所有页面里的 WebView 一起停渲染与定时器，回来再恢复。 */
    @Override
    protected void onPause() {
        super.onPause();
        WebViews.pause(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        WebViews.resume(this);
        // 网络抓包开着时，给本页所有 WebView 补挂钩子（页面进前台就会记请求）
        try { NetCapture.attachAll(this); } catch (Throwable ignored) {}
        // 5.6.66：跟随系统时，系统切了深色就 bump epoch，下面的比较会触发整页重建
        if (Tools.themeMode(this) == Tools.THEME_SYSTEM) Tools.syncSystemTheme(this);
        int now = Tools.themeEpoch(this);
        if (themeEpoch >= 0 && now != themeEpoch) {
            themeEpoch = now;
            Tools.applyStatusBar(this);
            safeRecreate();
            return;
        }
        int langNow = I18n.epoch(this);
        if (langEpoch >= 0 && langNow != langEpoch) {
            langEpoch = langNow;
            safeRecreate();
            return;
        }
        // 部分页面在 onResume 里动态加卡片 / 列表，补一次轻量皮肤
        ViewGroup content = findViewById(android.R.id.content);
        if (content != null) content.postDelayed(() -> {
            LegacySkin.apply(this);
            P2.polish(content);
            Tools.installPressFeedback(content);
            I18n.apply(content);
        }, 60);
    }
}
