package com.roomarchive.server;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

import java.util.ArrayList;
import java.util.List;

/**
 * WebView 生命周期统一治理。
 * 之前只有 3D 枪战 / 世界大战 / 魔方 / 网页游戏自己处理，浏览器、网盘网页、网页应用、
 * 快件查询、失空、登录这些页面切后台后 JS 定时器、动画、音乐都还在跑，既费电又拖慢别的应用。
 */
public class WebViews {

    /** 从内容根递归找出所有 WebView（页面自己 setContentView 的都能覆盖到）。 */
    public static List<WebView> find(Activity a) {
        List<WebView> out = new ArrayList<>();
        try {
            View root = a.findViewById(android.R.id.content);
            collect(root, out, 0);
        } catch (Throwable ignored) {}
        return out;
    }

    private static void collect(View v, List<WebView> out, int depth) {
        if (v == null || depth > 40) return;
        if (v instanceof WebView) {
            out.add((WebView) v);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                try { collect(g.getChildAt(i), out, depth + 1); } catch (Throwable ignored) {}
            }
        }
    }

    /** 切后台：停渲染、停定时器（定时器接口在部分 SDK 上是静态、部分是实例，用反射统一）。 */
    public static void pause(Activity a) {
        List<WebView> list = find(a);
        for (WebView w : list) {
            try { w.onPause(); } catch (Throwable ignored) {}
            // 嵌了流体玻璃的页面：手动停掉引擎的 rAF，onPause 不一定覆盖到
            try { w.evaluateJavascript("window.FluidGlassMaterial&&window.FluidGlassMaterial.pause();", null); } catch (Throwable ignored) {}
        }
        callTimers("pauseTimers", list.isEmpty() ? null : list.get(0));
    }

    public static void resume(Activity a) {
        List<WebView> list = find(a);
        callTimers("resumeTimers", list.isEmpty() ? null : list.get(0));
        for (WebView w : list) {
            try { w.onResume(); } catch (Throwable ignored) {}
            try { w.evaluateJavascript("window.FluidGlassMaterial&&window.FluidGlassMaterial.resume();", null); } catch (Throwable ignored) {}
        }
    }

    private static void callTimers(String name, WebView sample) {
        try {
            java.lang.reflect.Method m = WebView.class.getMethod(name);
            Object target = java.lang.reflect.Modifier.isStatic(m.getModifiers()) ? null : sample;
            if (!java.lang.reflect.Modifier.isStatic(m.getModifiers()) && target == null) return;
            m.invoke(target);
        } catch (Throwable ignored) {}
    }

    /** 页面销毁：先静音再 destroy，避免 destroy 时还在放音频。 */
    public static void destroy(Activity a) {
        for (WebView w : find(a)) {
            try {
                w.stopLoading();
                w.loadUrl("about:blank");
                w.clearHistory();
                w.removeAllViews();
                w.destroy();
            } catch (Throwable ignored) {}
        }
    }
}
