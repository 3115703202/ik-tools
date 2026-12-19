package com.roomarchive.server;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.lang.ref.WeakReference;

/**
 * 把原版 fluidglass 嵌进原生页面，做「一条横滑玻璃」。
 *
 * 还是同一份 assets/fluidglass/index.html，不改材质、不改 shader、不改引擎；
 * 只在页面加载完之后注入一段 IK 适配 CSS：把 6 张大卡的纵向栅格改成横向滚动条，
 * 隐藏上游的标题栏与设置按钮，背景透明，让玻璃贴着页面自己的深色底。
 *
 * 全应用最多开 3 个这样的面（首页 / 关于 / 插件中心），每个页面一个实例，
 * 切后台由 WebViews.pause 统一停渲染。
 */
public final class GlassStrip {

    private static final String URL = "file:///android_asset/fluidglass/index.html";

    /**
     * @param a        宿主页面
     * @param heightDp 这条玻璃的视觉高度（dp），卡片高度也跟着它走；取值见 res/values/dimens.xml 的 glass_card_height_strip_*
     * @param cardPct  每张卡占视口的百分比，横屏首页给 22，竖屏给 42
     */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public static WebView create(Activity a, int heightDp, int cardPct) {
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
        });
        w.loadUrl(URL);
        return w;
    }

    /** 注入适配层 + 真实数字。只动业务外壳（布局、隐藏按钮），不碰材质参数。 */
    public static void inject(WebView w, int heightDp, int cardPct) {
        if (w == null) return;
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
                + ".fg-value{font-size:calc(var(--ik-h,104px)*" + UiTokens.VALUE_FONT_RATIO + ")!important;line-height:1!important}"+ ".ik-row{white-space:nowrap!important;overflow:hidden!important;max-width:100%!important}"+ ".fg-unit{position:absolute!important;top:11px!important;right:12px!important;bottom:auto!important;margin:0!important;font-size:9px!important;line-height:1!important;opacity:.55}"
                + ".fg-title{font-size:13px!important;margin-bottom:3px!important}"
                + ".fg-eyebrow{font-size:9px!important;margin-bottom:2px!important}"
                + ".fg-change{display:none!important}";

        String js = "(function(){try{"
                + "document.documentElement.style.setProperty('--ik-h','" + heightDp + "px');"
                + "document.documentElement.style.setProperty('--ik-card','" + cardPct + "%');"
                + "if(!document.getElementById('ikStripCss')){"
                + "  var st=document.createElement('style');st.id='ikStripCss';st.textContent=\"" + css + "\";"
                + "  document.head.appendChild(st);"
                + "}"
                + "document.body.classList.add('ik-strip');"
                + "var d=JSON.parse(window.IK.stats());"
                + "var vals=[d.apps,d.mb,d.plugins,d.rules,d.cache,d.ver];"
                + "var cards=document.querySelectorAll('.fg-card');"
                + "for(var i=0;i<cards.length&&i<vals.length;i++){"
                + "  var el=cards[i].querySelector('.fg-value');if(el){el.textContent=String(vals[i]);var row=el.parentNode;if(row)row.classList.add('ik-row');}"
                + "}"
                + "var ex=document.getElementById('fluidGlassExport');if(ex)ex.style.display='none';"
                + "var sb=document.getElementById('fluidGlassSettingsButton');if(sb)sb.style.display='none';"
                + "}catch(e){}})();";
        w.evaluateJavascript(js, null);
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
