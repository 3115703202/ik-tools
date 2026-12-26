package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 网盘应用内下载页：不跳出浏览器。
 * 分享页在本应用内打开，用户登录 / 填提取码后点页面里的「下载」，
 * 下载请求会被本 Activity 拦截并交给内置下载器，直接存进「IK工具箱」目录。
 */
public class NetDiskWebActivity extends BaseActivity {

    public static final String EXTRA_URL = "url";

    /** 网盘分享页 / 登录页统一用桌面 UA，避免站点返回“请下载 App”的手机精简页。 */
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private WebView web;
    private TextView statusText;
    private FrameLayout shell;
    private LinearLayout downloadOverlay;
    private TextView downloadName;
    private TextView downloadMeta;
    private ProgressBar downloadBar;
    private String pageUrl;
    private final List<String> captured = new ArrayList<>();
    private TextView captureBtn;

    private static final String CAPTURE_JS =
            "(function(){if(window.__ikCapture)return;window.__ikCapture=1;var seen={};"
            + "function send(u){try{if(!u)return;var x=new URL(u,location.href).href;"
            + "if(x.indexOf('http')!==0&&x.indexOf('blob:')!==0)return;if(seen[x])return;seen[x]=1;"
            + "IkBridge.capture(x,'');}catch(e){}}"
            + "var f=window.fetch;if(f){window.fetch=function(){var p=f.apply(this,arguments);"
            + "try{p.then(function(r){send(r&&r.url);});}catch(e){}return p;};}"
            + "var o=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){"
            + "try{send(u);}catch(e){}return o.apply(this,arguments);};"
            + "var w=window.open;window.open=function(u){try{send(u);}catch(e){}return w.apply(this,arguments);};"
            + "document.addEventListener('click',function(e){try{var a=e.target&&e.target.closest?e.target.closest('a'):null;"
            + "if(a)send(a.href);}catch(x){}},true);"
            + "setInterval(function(){try{var e=performance.getEntriesByType('resource');"
            + "for(var i=0;i<e.length;i++)send(e[i].name);}catch(x){}},2500);})();";

    public final class Bridge {
        @JavascriptInterface
        public void capture(String url, String kind) {
            if (url == null) return;
            synchronized (captured) {
                if (captured.contains(url)) return;
                if (captured.size() >= 80) captured.remove(0);
                captured.add(url);
            }
            runOnUiThread(() -> {
                if (captureBtn != null) captureBtn.setText(I18n.t("直链 ") + captured.size());
            });
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null || url.length() == 0) {
            Toast.makeText(this, I18n.t("链接为空"), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        pageUrl = url;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));

        // 顶栏
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView back = new TextView(this);
        back.setText(I18n.t("‹ 返回"));
        back.setTextSize(15);
        back.setTextColor(Tools.accentColor(this));
        back.setClickable(true);
        back.setOnClickListener(v -> finish());
        bar.addView(back);

        TextView title = new TextView(this);
        title.setText(shortDomain(url));
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView copy = new TextView(this);
        copy.setText(I18n.t("复制链接"));
        copy.setTextSize(12);
        copy.setTextColor(Tools.subTextColor(this));
        copy.setClickable(true);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("url", pageUrl));
            Toast.makeText(this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
        });
        bar.addView(copy);

        captureBtn = new TextView(this);
        captureBtn.setText(I18n.t("直链 0"));
        captureBtn.setTextSize(12);
        captureBtn.setTextColor(Tools.accentColor(this));
        captureBtn.setPadding(dp(10), 0, 0, 0);
        captureBtn.setClickable(true);
        captureBtn.setOnClickListener(v -> showCaptured());
        bar.addView(captureBtn);

        root.addView(bar);

        // 提示条
        statusText = new TextView(this);
        statusText.setTextSize(11);
        statusText.setTextColor(Tools.subTextColor(this));
        statusText.setPadding(dp(14), dp(6), dp(14), dp(8));
        statusText.setText(I18n.t("登录 / 输入提取码后点页面里的下载按钮，文件会直接存进「IK工具箱」，不会跳浏览器。"));
        root.addView(statusText);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setUserAgentString(DESKTOP_UA);
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setSupportMultipleWindows(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        try {
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        } catch (Throwable ignored) {
        }
        web.addJavascriptInterface(new Bridge(), "IkBridge");

        web.setWebChromeClient(new WebChromeClient() {
            // 网盘常用 window.open 触发下载，不接管就会被丢掉（点了没反应）
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                                          android.os.Message resultMsg) {
                final WebView tmp = new WebView(NetDiskWebActivity.this);
                tmp.getSettings().setUserAgentString(DESKTOP_UA);
                tmp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, String u) {
                        if (u != null && u.startsWith("http")) web.loadUrl(u);
                        tmp.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(tmp);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 60) {
                    try { view.evaluateJavascript(CAPTURE_JS, null); } catch (Throwable ignored) {}
                }
                if (newProgress >= 100 && statusText != null) {
                    statusText.setText(I18n.t("登录 / 输入提取码后点页面里的下载按钮，文件会直接存进「IK工具箱」，不会跳浏览器。"));
                }
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String u) {
                if (u.startsWith("magnet:") || u.startsWith("thunder://")) {
                    Toast.makeText(NetDiskWebActivity.this, I18n.t("磁力/迅雷链接暂不支持内置下载"), Toast.LENGTH_SHORT).show();
                    return true;
                }
                if (u.startsWith("intent://") || u.startsWith("weixin://") || u.startsWith("alipays://")) {
                    return true; // 不跳出应用
                }
                // 网盘客户端专属 scheme：不拦死，交给系统，至少别让用户点了没反应
                if (u.startsWith("baiduboxapp://") || u.startsWith("quark://")
                        || u.startsWith("pdsbrowser://") || u.startsWith("alipan://")
                        || u.startsWith("ucloud://") || u.startsWith("thunder://")) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable t) {
                        Toast.makeText(NetDiskWebActivity.this,
                                I18n.t("需要对应的网盘 App 才能继续，请先在页面里完成登录再点下载"),
                                Toast.LENGTH_LONG).show();
                    }
                    return true;
                }
                pageUrl = u;
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String u) {
                pageUrl = u;
                try { view.evaluateJavascript(CAPTURE_JS, null); } catch (Throwable ignored) {}
            }
        });

        web.setDownloadListener((dlUrl, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (dlUrl.startsWith("blob:") || dlUrl.startsWith("data:")) {
                Toast.makeText(this, I18n.t("该链接暂不支持内置下载，试试页面里的其他下载按钮"), Toast.LENGTH_LONG).show();
                return;
            }
            startDownload(dlUrl, pageUrl);
        });

        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        shell = new FrameLayout(this);
        shell.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(shell);

        web.loadUrl(url);
    }

    private boolean looksDownloadable(String u) {
        String x = u == null ? "" : u.toLowerCase(java.util.Locale.US);
        if (x.startsWith("blob:")) return true;
        if (x.contains("download") || x.contains("/dl/") || x.contains("getfile")
                || x.contains("file/download")) return true;
        String p = x.split("\\?")[0];
        for (String e : new String[]{".zip", ".rar", ".7z", ".tar", ".gz", ".apk", ".mp4",
                ".mkv", ".avi", ".mp3", ".flac", ".m4a", ".pdf", ".doc", ".docx", ".xls",
                ".xlsx", ".ppt", ".pptx", ".jpg", ".jpeg", ".png", ".gif", ".webp", ".txt",
                ".iso", ".exe", ".ipa", ".m3u8", ".ts"}) {
            if (p.endsWith(e)) return true;
        }
        return false;
    }

    private void showCaptured() {
        final List<String> list = new ArrayList<>();
        synchronized (captured) {
            for (String u : captured) if (looksDownloadable(u)) list.add(u);
        }
        if (list.isEmpty()) {
            Toast.makeText(this, I18n.t("还没抓到可下载的直链，先在页面里点一次下载/播放"), Toast.LENGTH_LONG).show();
            return;
        }
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            String u = list.get(i);
            items[i] = (u.startsWith("blob:") ? "[blob] " : "") + shortUrl(u);
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("抓到的直链（点一条开始下载）"))
                .setItems(items, (d, which) -> {
                    String u = list.get(which);
                    if (u.startsWith("blob:")) {
                        Toast.makeText(this, I18n.t("这是 blob 临时地址，请直接点页面里的下载按钮"), Toast.LENGTH_LONG).show();
                    } else {
                        startDownload(u, pageUrl);
                    }
                })
                .setNegativeButton(I18n.t("关闭"), null)
                .show();
    }

    private String shortUrl(String u) {
        if (u == null) return "";
        try {
            String noQuery = u.split("\\?")[0];
            String tail = noQuery.substring(noQuery.lastIndexOf('/') + 1);
            if (tail.length() > 42) tail = tail.substring(0, 20) + "…" + tail.substring(tail.length() - 16);
            return tail.length() == 0 ? u : tail + "  ·  " + new java.net.URL(u).getHost();
        } catch (Throwable t) {
            return u.length() > 80 ? u.substring(0, 80) + "…" : u;
        }
    }

    private void startDownload(final String dlUrl, final String referer) {
        showDownloadCard();

        PanDownloader.start(this, dlUrl, referer, null, new PanDownloader.Listener() {
            @Override public void onStart(String name, long total) {
                if (downloadName != null) downloadName.setText(name);
                if (downloadMeta != null) {
                    downloadMeta.setText(total > 0 ? (total / 1024 / 1024) + I18n.t("MB · 正在连接")
                            : I18n.t("正在连接"));
                }
            }
            @Override public void onProgress(String name, int percent, long done, long total) {
                if (downloadMeta != null) {
                    String size = (done / 1024 / 1024) + "MB"
                            + (total > 0 ? " / " + (total / 1024 / 1024) + "MB" : "");
                    downloadMeta.setText(percent >= 0 ? (percent + "% · " + size) : size);
                }
                if (downloadBar != null && percent >= 0) {
                    downloadBar.setIndeterminate(false);
                    downloadBar.setProgress(percent);
                }
            }
            @Override public void onDone(File file) {
                dismissDownloadCard();
                showDone(file);
            }
            @Override public void onError(String msg) {
                dismissDownloadCard();
                Toast.makeText(NetDiskWebActivity.this,
                        I18n.t("下载失败：") + msg + I18n.t("\n（大文件或需要登录的网盘，请先在本页登录再点下载）"),
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    /** 液态玻璃下载卡，替代旧 ProgressDialog */
    private void showDownloadCard() {
        if (shell == null) return;
        dismissDownloadCard();

        LinearLayout mask = new LinearLayout(this);
        mask.setOrientation(LinearLayout.VERTICAL);
        mask.setGravity(Gravity.CENTER);
        mask.setPadding(dp(24), 0, dp(24), 0);
        mask.setBackgroundColor(Color.argb(150, 0, 0, 0));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 12);

        TextView head = new TextView(this);
        head.setText(I18n.t("正在下载到 IK工具箱"));
        head.setTextSize(15);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);

        downloadName = new TextView(this);
        downloadName.setText(I18n.t("连接中…"));
        downloadName.setTextSize(12);
        downloadName.setTextColor(Tools.textColor(this));
        downloadName.setMaxLines(2);
        downloadName.setPadding(0, dp(10), 0, dp(4));
        card.addView(downloadName);

        downloadMeta = new TextView(this);
        downloadMeta.setText(I18n.t("正在获取文件信息"));
        downloadMeta.setTextSize(11);
        downloadMeta.setTextColor(Tools.subTextColor(this));
        downloadMeta.setPadding(0, 0, 0, dp(12));
        card.addView(downloadMeta);

        downloadBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        downloadBar.setIndeterminate(true);
        downloadBar.setMax(100);
        try { downloadBar.getProgressDrawable().setTint(Tools.accentColor(this)); } catch (Throwable ignored) {}
        card.addView(downloadBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));

        TextView tip = new TextView(this);
        tip.setText(I18n.t("完成后会显示保存路径，可返回解析继续下载其他文件。"));
        tip.setTextSize(10);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(12), 0, 0);
        card.addView(tip);

        mask.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        shell.addView(mask, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        downloadOverlay = mask;
    }

    private void dismissDownloadCard() {
        if (downloadOverlay != null && shell != null) {
            shell.removeView(downloadOverlay);
        }
        downloadOverlay = null;
        downloadName = null;
        downloadMeta = null;
        downloadBar = null;
    }

    private void showDone(File f) {
        if (shell == null) return;
        dismissDownloadCard();

        LinearLayout mask = new LinearLayout(this);
        mask.setOrientation(LinearLayout.VERTICAL);
        mask.setGravity(Gravity.CENTER);
        mask.setPadding(dp(24), 0, dp(24), 0);
        mask.setBackgroundColor(Color.argb(150, 0, 0, 0));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 12);

        TextView head = new TextView(this);
        head.setText(I18n.t("已保存到 IK工具箱"));
        head.setTextSize(15);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);

        TextView info = new TextView(this);
        info.setText(f.getName() + "\n" + (f.length() / 1024 / 1024) + "MB\n" + f.getParent());
        info.setTextSize(11);
        info.setTextColor(Tools.subTextColor(this));
        info.setPadding(0, dp(10), 0, dp(14));
        card.addView(info);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button open = glassButton(I18n.t("打开"), true);
        open.setOnClickListener(v -> {
            try {
                Intent it = new Intent(Intent.ACTION_VIEW);
                it.setDataAndType(IkFileProvider.uriFor(this, f), guessMime(f.getName()));
                it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } catch (Throwable e) {
                Toast.makeText(this, I18n.t("没有能打开该文件的应用"), Toast.LENGTH_SHORT).show();
            }
        });
        actions.addView(open, new LinearLayout.LayoutParams(0, dp(42), 1f));

        Button close = glassButton(I18n.t("继续下载"), false);
        close.setOnClickListener(v -> {
            if (downloadOverlay != null && shell != null) shell.removeView(downloadOverlay);
            downloadOverlay = null;
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        cp.setMarginStart(dp(8));
        actions.addView(close, cp);
        card.addView(actions);

        mask.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        shell.addView(mask, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        downloadOverlay = mask;
    }

    private Button glassButton(String text, boolean filled) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(filled ? Color.WHITE : Tools.textColor(this));
        b.setBackground(Tools.pillButton(this, 42, filled));
        return b;
    }

    private String guessMime(String name) {
        String n = name.toLowerCase(java.util.Locale.US);
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".zip")) return "application/zip";
        return "*/*";
    }

    private String shortDomain(String u) {
        try {
            String host = Uri.parse(u).getHost();
            return host == null ? I18n.t("网盘下载") : host;
        } catch (Throwable t) {
            return I18n.t("网盘下载");
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        dismissDownloadCard();
        try {
            if (web != null) {
                web.stopLoading();
                web.destroy();
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
