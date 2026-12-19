package com.roomarchive.server;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.KeyEvent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;



/**
 * 流体玻璃：直接跑 fluidglass-ui 的原版实现（Apache-2.0）。
 *
 * assets/fluidglass/index.html 是该仓库 references/canonical-demo-single-file.html 的拷贝，
 * 按它自己的 INTEGRATION_GUIDE「方式 B」只改了业务外壳：标题、品牌文案、三张卡的文案与
 * storageKey。Shader、材质 CSS、engine.js 一行没动，面板设置全部原样可用。
 *
 * Java 这边只做两件事：给 WebView 开 WebGL/JS，以及把 IK 本地的真实数字喂给页面。
 */
public class FluidGlassActivity extends BaseActivity {

    private static final String URL = "file:///android_asset/fluidglass/index.html";

    private WebView web;
    private FrameLayout content;
    private TextView deadTip;
    private boolean qualityApplied;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, "流体玻璃");
        Tools.applyStatusBar(this);
        getWindow().setStatusBarColor(0xFF050706);
        getWindow().setNavigationBarColor(0xFF050706);

        web = new WebView(this);
        web.setBackgroundColor(0xFF050706);
        content = new FrameLayout(this);
        content.setBackgroundColor(0xFF050706);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.addJavascriptInterface(new Bridge(), "IK");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                feed();
                applyQualityOnce();
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                // P3：渲染进程退出不要连带宿主闪退，换成可重建的静态提示
                showDeadTip();
                try { if (v.getParent() instanceof FrameLayout) ((FrameLayout) v.getParent()).removeView(v); } catch (Throwable ignored) {}
                try { v.destroy(); } catch (Throwable ignored) {}
                web = null;
                return true;
            }
        });
        web.loadUrl(URL);
        content.addView(web, new FrameLayout.LayoutParams(-1, -1));
        deadTip = buildDeadTip();
        content.addView(deadTip, new FrameLayout.LayoutParams(-1, -1));
        setContentView(content);
    }

    /** 按设备状况给一次档位：省电给 eco，低内存给 fallback；auto 不动。 */
    private void applyQualityOnce() {
        if (qualityApplied || web == null) return;
        qualityApplied = true;
        String q = GlassQuality.decide(this);
        boolean rm = GlassQuality.reduced(this);
        StringBuilder js = new StringBuilder("(function(){try{");
        if (!GlassQuality.AUTO.equals(q)) {
            js.append("window.FluidGlassMaterial&&window.FluidGlassMaterial.setQuality('").append(q).append("');");
        }
        if (rm) {
            js.append("var st=document.createElement('style');st.id='ikReduce';");
            js.append("st.textContent='.fg-card{transition:none!important}.fg-fluid-fallback{animation:none!important}';");
            js.append("if(!document.getElementById('ikReduce'))document.head.appendChild(st);");
        }
        js.append("}catch(e){}})();");
        web.evaluateJavascript(js.toString(), null);
    }

    /** 渲染进程没了之后的静态页：说明 + 重建按钮，不留黑屏。 */
    private TextView buildDeadTip() {
        TextView tv = new TextView(this);
        tv.setGravity(Gravity.CENTER);
        tv.setText("玻璃渲染进程已退出\n点此重新加载");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(0xFFC8E6DF);
        tv.setLineSpacing(dp(6), 1f);
        tv.setVisibility(View.GONE);
        tv.setOnClickListener(v -> recreate());
        return tv;
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void showDeadTip() {
        try {
            if (deadTip != null) deadTip.setVisibility(View.VISIBLE);
            if (content != null) content.setBackgroundColor(Color.BLACK);
        } catch (Throwable ignored) {}
    }

    /** 把 IK 的本地数字推给页面：只改卡片的数值文本，不动材质参数。 */
    private void feed() {
        String js =
                "(function(){"
                        + "try{"
                        + "var d=JSON.parse(window.IK.stats());"
                        + "var cards=document.querySelectorAll('.fg-card');"
                        + "var vals=[d.apps, d.mb, d.plugins, d.rules, d.cache, d.ver];"
                        + "for(var i=0;i<cards.length && i<vals.length;i++){"
                        + "  var el=cards[i].querySelector('.fg-value');"
                        + "  if(el) el.textContent=String(vals[i]);"
                        + "}"
                        + "var ex=document.getElementById('fluidGlassExport'); if(ex) ex.style.display='none';"
                        + "}catch(e){}"
                        + "})();";
        web.evaluateJavascript(js, null);
    }

    /** 数据来自 GlassStats，与首页/关于/插件中心的玻璃面同一份口径 */
    public class Bridge {
        @JavascriptInterface
        public String stats() {
            return GlassStats.json(FluidGlassActivity.this);
        }
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK && web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            web.evaluateJavascript("window.FluidGlassMaterial && window.FluidGlassMaterial.resume();", null);
            feed();
        }
    }

    @Override
    protected void onPause() {
        if (web != null) {
            // 页面滚到后台就别再跑 WebGL 循环，省电
            web.evaluateJavascript("window.FluidGlassMaterial && window.FluidGlassMaterial.pause();", null);
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("IK");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
