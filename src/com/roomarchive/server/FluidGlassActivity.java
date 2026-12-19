package com.roomarchive.server;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.KeyEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.List;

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
            }
        });
        web.loadUrl(URL);
        setContentView(web);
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

    public class Bridge {
        @JavascriptInterface
        public String stats() {
            JSONObject o = new JSONObject();
            try {
                List<SandboxStore.App> apps = SandboxStore.list(FluidGlassActivity.this);
                long bytes = 0;
                for (SandboxStore.App a : apps) {
                    bytes += SandboxStore.dataSize(FluidGlassActivity.this, a.pkg);
                }
                o.put("apps", apps.size());
                o.put("mb", Math.round(bytes / 1048576.0 * 10) / 10.0);
                o.put("plugins", pluginCount());
                o.put("rules", blockRules());
                o.put("cache", Math.round(dirSize(getCacheDir()) / 1048576.0 * 10) / 10.0);
                o.put("ver", versionName());
            } catch (Throwable t) {
                try {
                    o.put("apps", 0);
                    o.put("mb", 0);
                    o.put("plugins", 0);
                    o.put("rules", 0);
                    o.put("cache", 0);
                    o.put("ver", "?");
                } catch (Throwable ignored) {}
            }
            return o.toString();
        }
    }

    /** 广告拦截规则条数：hosts + paths 两段之和 */
    private int blockRules() {
        try (InputStream in = getAssets().open("adblock_rules.json")) {
            byte[] buf = new byte[in.available()];
            int n = in.read(buf);
            JSONObject o = new JSONObject(new String(buf, 0, Math.max(0, n), "UTF-8"));
            int hosts = o.optJSONArray("hosts") == null ? 0 : o.optJSONArray("hosts").length();
            int paths = o.optJSONArray("paths") == null ? 0 : o.optJSONArray("paths").length();
            return hosts + paths;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static long dirSize(java.io.File dir) {
        if (dir == null || !dir.exists()) return 0;
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return dir.length();
        long sum = 0;
        for (java.io.File f : kids) sum += f.isDirectory() ? dirSize(f) : f.length();
        return sum;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private int pluginCount() {
        try (InputStream in = getAssets().open("plugins.json")) {
            byte[] buf = new byte[in.available()];
            int n = in.read(buf);
            String txt = new String(buf, 0, Math.max(0, n), "UTF-8").trim();
            if (txt.startsWith("[")) return new JSONArray(txt).length();
            JSONObject o = new JSONObject(txt);
            JSONArray arr = o.optJSONArray("plugins");
            return arr == null ? 0 : arr.length();
        } catch (Throwable t) {
            return 0;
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
