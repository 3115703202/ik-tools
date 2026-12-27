package com.roomarchive.server;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/**
 * 把原版 fluidglass 嵌进原生页面，做「一条横滑玻璃」。
 *
 * 还是同一份 assets/fluidglass/index.html，不改材质、不改 shader、不改引擎；
 * 只在页面加载完之后注入一段 IK 适配 CSS：把 6 张大卡的纵向栅格改成横向滚动条，
 * 隐藏上游的标题栏与设置按钮，背景透明，让玻璃贴着页面自己的深色底。
 *
 * P3 起多一层保护：
 *  · 按设备状况给档（省电/低内存走 eco 或 fallback，见 GlassQuality）
 *  · 系统关动画时关掉卡片 transition 与漂移动画
 *  · 每条玻璃都带一个原生兜底条：WebView 崩了、渲染进程被杀、三秒没出卡片，就换成静态文字条，
 *    点一下直接进独立玻璃页，绝不留白屏。
 */
public final class GlassStrip {

    private static final String URL = "file:///android_asset/fluidglass/index.html";

    /** 探活：1.6 秒后还没出现卡片就认为没起来 */
    private static final long PROBE_DELAY = 1600;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public static WebView create(Activity a, int heightDp, int cardPct) {
        return create(a, heightDp, cardPct, null);
    }

    /**
     * @param a        宿主页面
     * @param heightDp 这条玻璃的视觉高度（dp），卡片高度也跟着它走；取值见 res/values/dimens.xml 的 glass_card_height_strip_*
     * @param cardPct  每张卡占视口的百分比，横屏首页给 22，竖屏给 42
     * @param onDead   渲染进程被杀时的回调，用来切原生兜底
     */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public static WebView create(final Activity a, int heightDp, int cardPct, final Runnable onDead) {
        WebView w = new WebView(a);
        w.setBackgroundColor(Color.TRANSPARENT);
        w.setVerticalScrollBarEnabled(false);
        w.setHorizontalScrollBarEnabled(false);
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        try { w.setLayerType(View.LAYER_TYPE_HARDWARE, null); } catch (Throwable ignored) {}

        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);

        w.addJavascriptInterface(new Bridge(a), "IK");
        final int h = heightDp, p = cardPct;
        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                inject(v, h, p);
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                // P3：渲染进程被杀（内存紧张、驱动崩）时不要连带宿主闪退
                try { ((ViewGroup) v.getParent()).removeView(v); } catch (Throwable ignored) {}
                try { v.destroy(); } catch (Throwable ignored) {}
                if (onDead != null) onDead.run();
                return true;
            }
        });
        w.loadUrl(URL);
        return w;
    }

    /**
     * 带原生兜底的玻璃条。返回的 Host 直接当 View 加进布局，
     * 刷新数据用 host.refresh()，页面销毁用 host.destroy()。
     */
    public static Host createHost(Activity a, int heightDp, int cardPct) {
        Host host = new Host(a);
        int px = Math.round(heightDp * a.getResources().getDisplayMetrics().density);
        View fb = buildFallback(a, heightDp);
        host.addView(fb, new FrameLayout.LayoutParams(-1, px));
        fb.setVisibility(View.GONE);

        final WebView web = create(a, heightDp, cardPct, host::showFallback);
        host.addView(web, new FrameLayout.LayoutParams(-1, px));
        host.bind(web, fb);

        // 探活：渲染完成 1.6 秒还没卡片（WebGL 与 CSS 都没起来）就换兜底
        web.postDelayed(() -> {
            if (host.isDead()) return;
            try {
                web.evaluateJavascript("(document.querySelectorAll('.fg-card').length>0)?'1':'0'",
                        v -> {
                            if (host.isDead()) return;
                            if (v == null || !v.contains("1")) host.showFallback();
                        });
            } catch (Throwable t) {
                host.showFallback();
            }
        }, PROBE_DELAY);
        return host;
    }

    /** 注入适配层 + 真实数字 + 设备档位。只动业务外壳（布局、隐藏按钮），不碰材质参数。 */
    public static void inject(WebView w, int heightDp, int cardPct) {
        if (w == null) return;
        Context ctx = w.getContext();
        String quality = GlassQuality.decide(ctx);
        boolean reduced = GlassQuality.reduced(ctx);

        String css = ":root{--fg-card-height:var(--ik-h,104px);--fg-card-radius:" + UiTokens.stripRadius(heightDp) + "px}"
                + "html,body{background:transparent!important;overflow:hidden!important}"
                + ".fg-shell{display:block!important;padding:0!important;margin:0!important;max-width:none!important;min-height:0!important;height:auto!important}"
                + ".fg-toolbar{display:none!important}"
                + ".fg-grid{display:flex!important;grid-template-columns:none!important;gap:" + UiTokens.STRIP_GAP + "px!important;"
                + "overflow-x:auto!important;overflow-y:hidden!important;max-width:none!important;width:100%!important;"
                + "padding:2px 0 6px!important;scroll-snap-type:x mandatory}"
                + ".fg-grid::-webkit-scrollbar{display:none}"
                + ".fg-card{flex:0 0 var(--ik-card,60%)!important;height:var(--fg-card-height)!important;min-height:0!important;scroll-snap-align:center}"
                + ".fg-content{padding:12px 14px 12px 16px!important}"
                + ".fg-value{font-size:calc(var(--ik-h,104px)*" + UiTokens.VALUE_FONT_RATIO + ")!important;line-height:1!important}"
                + ".ik-row{white-space:nowrap!important;overflow:hidden!important;max-width:100%!important}"
                + ".fg-unit{position:absolute!important;top:11px!important;right:12px!important;bottom:auto!important;margin:0!important;font-size:9px!important;line-height:1!important;opacity:.55}"
                + ".fg-title{font-size:13px!important;margin-bottom:3px!important}"
                + ".fg-eyebrow{font-size:9px!important;margin-bottom:2px!important}"
                + ".fg-change{display:none!important}"
                // P3：系统关了动画，卡片不做 transition，漂移层也停
                + ".ik-reduce .fg-card{transition:none!important}"
                + ".ik-reduce .fg-fluid-fallback{animation:none!important}";

        StringBuilder js = new StringBuilder("(function(){try{");
        js.append("document.documentElement.style.setProperty('--ik-h','").append(heightDp).append("px');");
        js.append("document.documentElement.style.setProperty('--ik-card','").append(cardPct).append("%');");
        js.append("if(!document.getElementById('ikStripCss')){");
        js.append("  var st=document.createElement('style');st.id='ikStripCss';st.textContent=\"").append(css).append("\";");
        js.append("  document.head.appendChild(st);");
        js.append("}");
        js.append("document.body.classList.add('ik-strip');");
        if (reduced) js.append("document.body.classList.add('ik-reduce');");
        js.append("var d=JSON.parse(window.IK.stats());");
        js.append("var vals=[d.apps,d.mb,d.plugins,d.rules,d.cache,d.ver];");
        js.append("var cards=document.querySelectorAll('.fg-card');");
        js.append("for(var i=0;i<cards.length&&i<vals.length;i++){");
        js.append("  var el=cards[i].querySelector('.fg-value');if(el){el.textContent=String(vals[i]);var row=el.parentNode;if(row)row.classList.add('ik-row');}");
        js.append("}");
        js.append("var ex=document.getElementById('fluidGlassExport');if(ex)ex.style.display='none';");
        js.append("var sb=document.getElementById('fluidGlassSettingsButton');if(sb)sb.style.display='none';");
        // 档位：不是 auto 才动，auto 交给引擎自己判断
        if (!GlassQuality.AUTO.equals(quality)) {
            js.append("try{window.FluidGlassMaterial&&window.FluidGlassMaterial.setQuality('").append(quality).append("');}catch(e){}");
        }
        js.append("}catch(e){}})();");
        w.evaluateJavascript(js.toString(), null);
    }

    /** 数据变了（装完插件、清完缓存）再推一次，不重载页面。 */
    public static void refresh(WebView w) {
        if (w == null) return;
        String js = "(function(){try{var d=JSON.parse(window.IK.stats());"
                + "var vals=[d.apps,d.mb,d.plugins,d.rules,d.cache,d.ver];"
                + "var cards=document.querySelectorAll('.fg-card');"
                + "for(var i=0;i<cards.length&&i<vals.length;i++){"
                + "  var el=cards[i].querySelector('.fg-value');if(el){el.textContent=String(vals[i]);var row=el.parentNode;if(row)row.classList.add('ik-row');}"
                + "}}catch(e){}})();";
        w.evaluateJavascript(js, null);
    }

    // ===== 原生兜底条 =====

    private static View buildFallback(Activity a, int heightDp) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        float d = a.getResources().getDisplayMetrics().density;
        int padH = Math.round(16 * d), padV = Math.round(10 * d);
        box.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x1400E7D2, 0x0A3CC8FF, 0x1411171D});
        bg.setCornerRadius(UiTokens.stripRadius(heightDp) * d);
        bg.setStroke(Math.max(1, Math.round(d)), 0x2E99FFED);
        box.setBackground(bg);

        TextView eyebrow = new TextView(a);
        eyebrow.setText("静态玻璃 · 已降档");
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        eyebrow.setLetterSpacing(0.08f);
        eyebrow.setTextColor(0xFF82A69D);
        box.addView(eyebrow);

        TextView line = new TextView(a);
        line.setText(fallbackText(a));
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        line.setTextColor(0xFFF3FFFB);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        line.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Math.round(4 * d);
        box.addView(line, lp);

        TextView hint = new TextView(a);
        hint.setText("点此打开完整玻璃");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        hint.setTextColor(0xFF3CC8FF);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2);
        lp2.topMargin = Math.round(2 * d);
        box.addView(hint, lp2);

        box.setOnClickListener(v -> {
            try {
                a.startActivity(new Intent(a, FluidGlassActivity.class));
            } catch (Throwable ignored) {}
        });
        return box;
    }

    private static String fallbackText(Context c) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(GlassStats.json(c));
            return I18n.t("沙箱 ") + o.optString("apps", "0") + I18n.t(" 个 · 占用 ") + o.optString("mb", "0")
                    + I18n.t(" MB · 插件 ") + o.optString("plugins", "0") + I18n.t(" 个 · v") + o.optString("ver", "?");
        } catch (Throwable t) {
            return I18n.t("沙箱与插件统计暂不可用");
        }
    }

    // ===== Host =====

    /** 一条玻璃 + 它的兜底条。外部只碰 refresh / destroy。 */
    public static final class Host extends FrameLayout {
        private WebView web;
        private View fallback;
        private boolean dead;

        Host(Activity a) {
            super(a);
            setClipToPadding(false);
        }

        void bind(WebView w, View fb) {
            this.web = w;
            this.fallback = fb;
        }

        public void refresh() {
            if (dead) return;
            GlassStrip.refresh(web);
        }

        void showFallback() {
            if (dead) return;
            dead = true;
            try { if (web != null) web.setVisibility(View.GONE); } catch (Throwable ignored) {}
            try { if (fallback != null) fallback.setVisibility(View.VISIBLE); } catch (Throwable ignored) {}
        }

        boolean isDead() { return dead; }

        public void destroy() {
            try {
                if (web != null) {
                    web.removeJavascriptInterface("IK");
                    web.stopLoading();
                    web.loadUrl("about:blank");
                    web.destroy();
                }
            } catch (Throwable ignored) {}
            web = null;
            fallback = null;
        }
    }

    static class Bridge {
        private final WeakReference<Context> ref;

        Bridge(Context c) { this.ref = new WeakReference<>(c); }

        @JavascriptInterface
        public String stats() {
            Context c = ref.get();
            return c == null ? "{}" : GlassStats.json(c);
        }
    }

    private GlassStrip() {}
}
