package com.roomarchive.server;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 抖音 WebView 兜底：加载分享页后钩住页面里的 _ROUTER_DATA、RENDER_DATA 和详情 XHR，
 * 把作品 JSON 交回 DouyinParser 解析。只在 HTTP 直取失败时启用。
 */
public final class DouyinWebViewParser {

    public interface Callback {
        void onResult(MediaParser.Result result);
        void onError(String message);
    }

    private static final Pattern VIDEO_ID = Pattern.compile("/(?:share/)?(video|note)/(\\d+)");
    private static final Pattern ANY_ID = Pattern.compile("(?:item_ids|modal_id|aweme_id)=(\\d+)");

    private final Activity activity;
    private final String pageUrl;
    private final String id;
    private final String type;
    private final Callback callback;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicBoolean done = new AtomicBoolean(false);
    private WebView web;
    private FrameLayout host;

    private DouyinWebViewParser(Activity activity, String url, Callback cb) {
        this.activity = activity;
        this.callback = cb;
        String kind = "video";
        String vid = null;
        Matcher m = VIDEO_ID.matcher(url == null ? "" : url);
        if (m.find()) {
            kind = m.group(1);
            vid = m.group(2);
        }
        if (vid == null) {
            Matcher a = ANY_ID.matcher(url == null ? "" : url);
            if (a.find()) vid = a.group(1);
        }
        this.id = vid == null ? "" : vid;
        this.type = kind;
        String direct = DouyinParser.extractUrl(url);
        this.pageUrl = vid == null
                ? (direct == null ? "" : direct)
                : "https://www.iesdouyin.com/share/" + kind + "/" + vid + "/";
    }

    public static void parse(Activity activity, String url, Callback cb) {
        if (activity == null || cb == null) return;
        try {
            new DouyinWebViewParser(activity, url, cb).start();
        } catch (Throwable t) {
            cb.onError(t.getMessage() == null ? I18n.t("WebView 兜底启动失败") : t.getMessage());
        }
    }

    private void start() {
        if (pageUrl.length() == 0) {
            fail(I18n.t("无法提取抖音作品 ID"));
            return;
        }
        web = new WebView(activity);
        web.setBackgroundColor(Color.TRANSPARENT);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(DouyinParser.UA);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        try { s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW); } catch (Throwable ignored) {}
        web.addJavascriptInterface(new Bridge(), "IKBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                inject(view);
            }
        });
        host = new FrameLayout(activity);
        host.setAlpha(0f);
        host.addView(web, new FrameLayout.LayoutParams(1, 1));
        activity.addContentView(host, new ViewGroup.LayoutParams(1, 1));
        web.loadUrl(pageUrl);
        ui.postDelayed(() -> fail(I18n.t("抖音 WebView 没有拿到作品数据，链接可能失效或需要登录")), 15000);
    }

    private void inject(WebView view) {
        String js = "(function(){"
                + "function send(v){try{if(v){IKBridge.onData(String(v));}}catch(e){}}"
                + "function grab(){"
                + "try{if(window._ROUTER_DATA)send(JSON.stringify(window._ROUTER_DATA));}catch(e){}"
                + "try{if(window.__INITIAL_STATE__)send(JSON.stringify(window.__INITIAL_STATE__));}catch(e){}"
                + "try{var el=document.getElementById('RENDER_DATA');if(el)send(decodeURIComponent(el.innerText));}catch(e){}"
                + "}"
                + "setTimeout(grab,600);setTimeout(grab,2200);"
                + "try{var op=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){this.__ik_u=u;return op.apply(this,arguments);};"
                + "var sd=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(){"
                + "this.addEventListener('load',function(){try{if(this.__ik_u&&/aweme\\/(v1\\/web\\/)?detail/.test(this.__ik_u))send(this.responseText);}catch(e){}});"
                + "return sd.apply(this,arguments);};}catch(e){}"
                + "try{var f=window.fetch;if(f){window.fetch=function(){return f.apply(this,arguments).then(function(r){try{if(/aweme\\/(v1\\/web\\/)?detail/.test(r.url))r.clone().text().then(send);}catch(e){}return r;});};}}catch(e){}"
                + "})();";
        try { view.evaluateJavascript(js, null); } catch (Throwable ignored) {}
    }

    private final class Bridge {
        @JavascriptInterface
        public void onData(String json) {
            if (json == null || json.length() < 20 || done.get()) return;
            try {
                DouyinParser.Result d = DouyinParser.parseRouterData(json, pageUrl, id, type);
                if (d == null) return;
                if (!done.compareAndSet(false, true)) return;
                MediaParser.Result r = new MediaParser.Result();
                r.platform = "抖音";
                r.id = d.id;
                r.type = d.isNote() ? "note" : "video";
                r.title = d.title;
                r.author = d.author;
                r.cover = d.cover;
                r.videoUrl = d.videoUrl;
                r.musicUrl = d.musicUrl;
                r.pageUrl = pageUrl;
                r.referer = "https://www.douyin.com/";
                r.userAgent = DouyinParser.UA;
                r.durationMs = d.durationMs;
                r.images.addAll(d.images);
                r.motionUrls.addAll(d.motionUrls);
                while (r.motionUrls.size() < r.images.size()) r.motionUrls.add("");
                for (String s : r.motionUrls) if (s != null && s.length() > 0) r.hasMotion = true;
                ui.post(() -> {
                    cleanup();
                    callback.onResult(r);
                });
            } catch (Throwable ignored) {
                // 页面可能先抛来一个不含作品的 XHR，继续等下一个。
            }
        }
    }

    private void fail(String message) {
        if (!done.compareAndSet(false, true)) return;
        ui.post(() -> {
            cleanup();
            callback.onError(message);
        });
    }

    private void cleanup() {
        try {
            if (host != null) {
                host.removeAllViews();
                ViewGroup parent = (ViewGroup) host.getParent();
                if (parent != null) parent.removeView(host);
                host = null;
            }
            if (web != null) {
                web.stopLoading();
                web.loadUrl("about:blank");
                web.destroy();
                web = null;
            }
        } catch (Throwable ignored) {}
    }
}
