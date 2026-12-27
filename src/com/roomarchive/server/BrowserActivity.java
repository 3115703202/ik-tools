package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.DownloadListener;
import android.app.DownloadManager;
import android.net.Uri;
import android.widget.ProgressBar;
import android.text.Editable;
import android.text.TextWatcher;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.TreeMap;
import java.util.Random;

/** 内置浏览器：Via 风格轻量浏览器（多标签 / 无图模式 / 起始页） */
public class BrowserActivity extends BaseActivity {

    private LinearLayout tabBar;
    private LinearLayout content;
    /** v5.5.132：页面顶部的下载状态条，点一下进下载中心 */
    private TextView dlBar;
    private EditText addressBox;
    private Button btnNoImage;
    private List<WebView> tabs = new ArrayList<WebView>();
    private boolean adminAllowed = false;
    // 浏览器标识(UA)切换
    private int uaMode = 0;
    private static final int UA_RANDOM = 8;
    private static final String UA_PREF_KEY = "browser_ua_mode";
    private static final String[] UA_NAMES = {
            I18n.t("默认(安卓)"), I18n.t("电脑 Windows"), I18n.t("电脑 Mac"), I18n.t("iPhone 手机"),
            I18n.t("iPad 平板"), I18n.t("微信内置浏览器"), I18n.t("百度App"), I18n.t("谷歌搜索蜘蛛"),
            I18n.t("随机（每个新标签换电脑/手机/平板）")};
    private static final String[] UA_VALUES = {
            "",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1",
            "Mozilla/5.0 (iPad; CPU OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1",
            "Mozilla/5.0 (Linux; Android 10; PEX-AL00 Build/HUAWEIPEX-AL00) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/78.0.3904.108 Mobile Safari/537.36 MicroMessenger/8.0.30.2260 WeChat/arm64 Weixin",
            "Mozilla/5.0 (Linux; Android 10; PEX-AL00 Build/HUAWEIPEX-AL00) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/78.0.3904.108 Mobile Safari/537.36 baiduboxapp/13.31.0.10",
            "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)"};
    private int currentTab = 0;
    /** 5.5.182（0011）：本轮会话「已开太久」只提示一次。 */
    private boolean longSessionWarned = false;
    // v5.0.60：进度条 / 站点标识 / 地址联想 / 无痕
    private ProgressBar progress;
    private TextView lockView;
    private LinearLayout suggestPanel;
    private boolean incognito = false;
    private static final String BM_PREF = "browser_bookmarks";
    private static final String INCOGNITO_KEY = "browser_incognito";
    private boolean noImage = false;

    private static final String HOME_URL = "about:start";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 5.5.156：关掉 WebView 远程调试端口（debuggable 包默认会开，chrome://inspect 能直接读 DOM）
        try { WebView.setWebContentsDebuggingEnabled(false); } catch (Throwable ignored) {}
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("浏览器"));
        incognito = getSharedPreferences("browser", MODE_PRIVATE).getBoolean(INCOGNITO_KEY, false);
        uaMode = getSharedPreferences("browser", MODE_PRIVATE).getInt(UA_PREF_KEY, 0);
        if (uaMode < 0 || uaMode > UA_RANDOM) uaMode = 0;
        if (incognito) { try { CookieManager.getInstance().setAcceptCookie(false); } catch (Throwable ignored) {} }
        buildUi();
        adminAllowed = getIntent().getBooleanExtra("admin", false);
        // 支持外部直达：Intent 带 url 时直接打开该网页（用于功能卡/分享）
        String intentUrl = getIntent().getStringExtra("url");
        if (intentUrl != null && !intentUrl.trim().isEmpty()) {
            String intentTitle = getIntent().getStringExtra("title");
            openTab(intentUrl.trim(), intentTitle != null ? intentTitle : I18n.t("网页"));
        } else if (adminAllowed) {
            openAdminTab();
        } else {
            openTab(HOME_URL, I18n.t("起始页"));
        }
        setContentView(content);
    }

    private void buildUi() {
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        // ===== 顶部：地址栏 =====
        // 5.5.144：原来是"实色长条 + 三个裸控件"，现在收成一条玻璃胶囊，
        // 地址框单独圆角，前往键做成圆形主色按钮，和首页的玻璃语言对齐。
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(6), dp(6), dp(6));
        top.setBackground(Tools.liquidGlassCard(this, 20));

        addressBox = new EditText(this);
        addressBox.setHint(I18n.t("输入网址或搜索内容"));
        addressBox.setTextSize(14);
        addressBox.setTextColor(Tools.textColor(this));
        addressBox.setSingleLine(true);
        addressBox.setSelectAllOnFocus(true);
        android.graphics.drawable.Drawable addrBg = Tools.liquidGlassCard(this, 10);
        addressBox.setBackground(addrBg);
        addressBox.setPadding(dp(12), dp(4), dp(12), dp(4));
        addressBox.setHintTextColor(0xFF7E8AA0);
        addressBox.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN) {
                    navigate();
                    return true;
                }
                return false;
            }
        });
        lockView = new TextView(this);
        lockView.setText(I18n.t("页"));
        lockView.setTextSize(11);
        lockView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        lockView.setGravity(android.view.Gravity.CENTER);
        lockView.setTextColor(Tools.accentColor(this));
        lockView.setPadding(0, 0, 0, 0);
        android.graphics.drawable.Drawable lockBg = Tools.liquidGlassCard(this, 10);
        lockView.setBackground(lockBg);
        lockView.setContentDescription(I18n.t("站点标识"));
        lockView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSiteInfo(); }
        });
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        lockLp.rightMargin = dp(6);
        top.addView(lockView, lockLp);
        top.addView(addressBox, new LinearLayout.LayoutParams(0, dp(40), 1f));

        TextView go = new TextView(this);
        go.setText("→");
        go.setTextSize(17);
        go.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        go.setTextColor(0xFFFFFFFF);
        go.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable goBg = new android.graphics.drawable.GradientDrawable();
        goBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        goBg.setColor(Tools.accentColor(this));
        go.setBackground(goBg);
        go.setContentDescription(I18n.t("打开这个网址"));
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { navigate(); }
        });
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        goLp.leftMargin = dp(6);
        top.addView(go, goLp);

        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.setMargins(dp(8), dp(8), dp(8), dp(2));
        content.addView(top, topLp);

        // 加载进度条（3dp，细线）
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgress(0);
        progress.setVisibility(View.GONE);
        progress.getProgressDrawable().setColorFilter(Tools.accentColor(this),
                android.graphics.PorterDuff.Mode.SRC_IN);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(2));
        progLp.setMargins(dp(16), dp(2), dp(16), 0);
        content.addView(progress, progLp);

        // v5.5.132：下载中在页面顶部常驻一条，进度/速度/文件名一目了然
        dlBar = new TextView(this);
        dlBar.setTextSize(11);
        dlBar.setTextColor(0xFFFFFFFF);
        android.graphics.drawable.GradientDrawable dlBg = new android.graphics.drawable.GradientDrawable();
        dlBg.setCornerRadius(dp(14));
        dlBg.setColor(0xE62563EB);
        dlBar.setBackground(dlBg);
        dlBar.setPadding(dp(14), dp(7), dp(14), dp(7));
        dlBar.setSingleLine(true);
        dlBar.setVisibility(View.GONE);
        dlBar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(BrowserActivity.this, DownloadActivity.class)); }
                catch (Throwable ignored) {}
            }
        });
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlLp.setMargins(dp(8), dp(4), dp(8), dp(2));
        content.addView(dlBar, dlLp);

        // 地址栏联想面板
        suggestPanel = new LinearLayout(this);
        suggestPanel.setOrientation(LinearLayout.VERTICAL);
        suggestPanel.setVisibility(View.GONE);
        android.graphics.drawable.Drawable spBg = Tools.liquidGlassCard(this, 12);
        suggestPanel.setBackground(spBg);
        suggestPanel.setPadding(dp(6), dp(4), dp(6), dp(4));
        content.addView(suggestPanel);

        addressBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (addressBox.hasFocus()) showSuggestions(s.toString().trim());
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        // ===== 标签栏 =====
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackgroundColor(Tools.isDark(this) ? 0xFF161B27 : 0xFFF2F4F8);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(tabBar);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        content.addView(hsv, tabLp);

        // ===== 网页区 =====
        LinearLayout pageWrap = new LinearLayout(this);
        pageWrap.setOrientation(LinearLayout.VERTICAL);
        pageWrap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        content.addView(pageWrap);

        // 把 pageWrap 存为成员用于 addTab
        pageContainer = pageWrap;
        // 左缘右滑返回（v5.0.60）
        final float[] downX = new float[1];
        final float[] downY = new float[1];
        pageWrap.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    downX[0] = e.getX(); downY[0] = e.getY();
                } else if (e.getAction() == android.view.MotionEvent.ACTION_UP) {
                    float dx = e.getX() - downX[0], dy = Math.abs(e.getY() - downY[0]);
                    if (downX[0] < dp(24) && dx > dp(64) && dy < dp(48)) back();
                }
                return false;
            }
        });

        // ===== 底部工具栏 =====
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(6), dp(6), dp(6), dp(6));
        bottom.setBackground(Tools.liquidGlassCard(this, 20));

        btnNoImage = toolButton(I18n.t("无图"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleNoImage();
            }
        });
        bottom.addView(btnNoImage, new LinearLayout.LayoutParams(0, dp(44), 1f));
        Button btnUa = toolButton("UA", new View.OnClickListener() {
            @Override public void onClick(View v) { clickUaPicker(); }
        });
        btnUa.setTextColor(Tools.accentColor(this));
        btnUa.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        btnUa.setContentDescription(I18n.t("浏览器标识切换：电脑 / 手机 / 平板"));
        bottom.addView(btnUa, new LinearLayout.LayoutParams(0, dp(44), 1f));
        bottom.addView(toolButton("←", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                back();
            }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        bottom.addView(toolButton("→", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                forward();
            }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        bottom.addView(toolButton(I18n.t("刷新"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                reload();
            }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        bottom.addView(toolButton(I18n.t("更多"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMoreMenu();
            }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        bottom.addView(toolButton(I18n.t("历史"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHistory();
            }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        bottom.addView(toolButton("＋", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openTab(HOME_URL, I18n.t("起始页"));
            }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams bottomLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bottomLp.setMargins(dp(8), dp(2), dp(8), dp(8));
        content.addView(bottom, bottomLp);
    }

    private LinearLayout pageContainer;

    private Button toolButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(Tools.textColor(this));
        b.setAllCaps(false);
        b.setBackgroundColor(0x00000000);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setIncludeFontPadding(false);
        b.setGravity(android.view.Gravity.CENTER);
        b.setOnClickListener(l);
        return b;
    }

    // ================= 标签管理 =================

    private void openTab(String url, String title) { openTab(url, title, false, null); }

    private void openTab(String url, String title, boolean adminMode) { openTab(url, title, adminMode, null); }

    /** adminHtml 非空时直接把内存里的页面源码交给 WebView，不读磁盘上的明文文件。 */
    private void openTab(String url, String title, boolean adminMode, String adminHtml) {
        if (tabs.size() >= 5) {
            // 标签回收：优先关掉最久没看的那一个（这里用非当前的最左标签）
            int victim = currentTab == 0 ? 1 : 0;
            closeTab(victim);
            Toast.makeText(this, I18n.t("标签已满，自动回收最旧标签"), Toast.LENGTH_SHORT).show();
        }
        final WebView wv = new WebView(this);
        applyUa(wv, uaMode);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        // 管理后台改为内存解密加载（密文在 assets），不再需要 file:// 读 assets；
        // 普通网页也一律关掉文件访问，防止外部页面通过 file:// 子资源读取本机文件
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setDomStorageEnabled(true);
        // 5.5.155：后台页面不需要这些能力，一律关掉，缩小攻击面
        s.setDatabaseEnabled(false);
        s.setSaveFormData(false);
        s.setGeolocationEnabled(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        if (Build.VERSION.SDK_INT >= 21) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setBlockNetworkImage(noImage);
        // v5.5.132：下载站基本用 window.open 开下载页，不开多窗口会把当前页顶掉
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // 5.5.164：WebView 默认白底，深色界面打开瞬间会白一下；统一压成页面底色
        try { wv.setBackgroundColor(android.graphics.Color.rgb(5, 7, 13)); } catch (Throwable ignored) {}
        if (adminMode) {
            wv.setTag("admin");
            // 5.6.52：后台页里是卡密、设备号、密钥状态，一律不让截屏/录屏，
            // 顺带把「最近任务」预览也糊掉，人离开时不会在任务列表里露出卡密
            try {
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            } catch (Throwable ignored) {}
            // 后台页没有任何外链图片，直接禁掉网络图片加载，少一个外发面
            try { s.setBlockNetworkImage(true); } catch (Throwable ignored) {}
            // 5.5.157：后台页面不吃自动填充，别让输入法/密码管理器把内容记下来
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    wv.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
                }
            } catch (Throwable ignored) {}
            // 5.5.156：本地工具页不需要多窗口/新开窗，页面里 window.open 一律不开（注入脚本也置空了）
            s.setSupportMultipleWindows(false);
            s.setJavaScriptCanOpenWindowsAutomatically(false);
            // 5.5.161：别的 App 用悬浮窗盖住页面骗点击（改密码/发公告都是真写操作）时一律不响应
            wv.setFilterTouchesWhenObscured(true);
            // 5.5.181：token 与这个 WebView 绑定，页面还没开始加载就先绑好
            PanelLoader.bindOwner(wv);
            wv.addJavascriptInterface(new AdminBridge(this, wv), "AdminBridge");
        } else {
            // 只记录页面里出现过的文件直链，不接触文件和本地数据
            wv.addJavascriptInterface(new BrowserDownloadBridge.JsBridge(), "IKDL");
        }
        wv.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                                  String mimeType, long contentLength) {
                String low = url == null ? "" : url.toLowerCase(java.util.Locale.US);
                // v5.5.132：页面给的是 blob/data（临时生成），但钩子前面抓到过真文件地址，就用真地址
                if (low.startsWith("blob:") || low.startsWith("data:")) {
                    if (BrowserDownloadBridge.handOffCandidate(BrowserActivity.this, wv.getUrl(), userAgent)) return;
                }
                // v5.5.131：先自己跟跳转抓真直链，再交给 IK 分片内核多线程下；抓不到才回落系统下载
                if (BrowserDownloadBridge.handOff(BrowserActivity.this, url, wv.getUrl(),
                        userAgent, contentDisposition, mimeType, contentLength)) return;
                startDownload(url, contentDisposition, mimeType);
            }
        });
        wv.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                try {
                    WebView.HitTestResult r = wv.getHitTestResult();
                    if (r == null) return false;
                    int type = r.getType();
                    String extra = r.getExtra();
                    if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE && extra != null) {
                        showLinkMenu(extra, null); return true;
                    }
                    if (type == WebView.HitTestResult.IMAGE_TYPE
                            || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                        showLinkMenu(type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ? extra : null, extra);
                        return true;
                    }
                } catch (Throwable ignored) {}
                return false;
            }
        });
        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (tabs.indexOf(view) == currentTab) {
                    progress.setVisibility(View.VISIBLE);
                    progress.setProgress(5);
                    updateLock(url);
                }
                // 页面自己的脚本执行前先装钩子，才能抓到 fetch/XHR/window.open 里的下载地址
                if (!"admin".equals(view.getTag())) {
                    try { view.evaluateJavascript(HOOK_JS, null); } catch (Throwable ignored) {}
                }
            }

            @Override public void onReceivedError(WebView view, int errorCode,
                                                  String description, String failingUrl) {
                if (failingUrl == null || !failingUrl.equals(view.getUrl())) return;
                P0.action(I18n.t("浏览器"), I18n.t("加载失败"), failingUrl + " · " + description + " (" + errorCode + ")");
                String why = description == null ? I18n.t("未知错误") : description;
                String safe = failingUrl.replace("&", "&amp;").replace("<", "&lt;");
                String html = "<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'>"
                        + "<body style='font-family:sans-serif;padding:28px;background:#f8fafc;color:#111827'>"
                        + I18n.t("<h3>页面没加载出来</h3><p style='color:#6b7280;font-size:13px;word-break:break-all'>")
                        + safe + "</p><p style='color:#6b7280;font-size:13px'>"
                        + why.replace("<", "&lt;") + "</p>"
                        + I18n.t("<button onclick='history.back()' style='padding:10px 18px;border:0;border-radius:10px;background:#10b981;color:#fff'>返回上一页</button>")
                        + "</body>";
                view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
            }

            @Override public boolean onRenderProcessGone(WebView view,
                                                         android.webkit.RenderProcessGoneDetail detail) {
                String url = view.getUrl();
                if (url == null || url.startsWith("about:")) url = HOME_URL;
                P0.action(I18n.t("浏览器"), I18n.t("渲染进程退出"), url + " · " + (detail == null ? "" : detail.toString()));
                recoverCrashedTab(view, url);
                return true;
            }


            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse r = blockAd(request, true);
                if (r != null) return r;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(view, request.getUrl().toString());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(view, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (tabs.indexOf(view) == currentTab) {
                    // 5.5.142：进度条走完不硬切，180ms 淡出后收起
                    try {
                        progress.animate().alpha(0f).setDuration(180)
                                .setInterpolator(UiMotion.EASE)
                                .withEndAction(() -> {
                                    try {
                                        progress.setVisibility(View.GONE);
                                        progress.setAlpha(1f);
                                    } catch (Throwable ignored) {}
                                }).start();
                    } catch (Throwable ignored) {
                        progress.setVisibility(View.GONE);
                    }
                    updateLock(url);
                    addressBox.setText(url);
                }
                // CSS 外观过滤：把空广告位/推广位直接收起，页面不留白块
                try {
                    if (AdBlock.on(BrowserActivity.this) && AdBlock.cosmeticOn(BrowserActivity.this)) {
                        view.evaluateJavascript(COSMETIC_JS, null);
                    }
                } catch (Throwable ignored) {}
                updateTabTitles();
                // 记录历史（跳过 about:start 和空 URL）
                if (url != null && !url.startsWith("about:") && !url.startsWith("data:")) {
                    String title = view.getTitle();
                    if (title == null || title.isEmpty()) title = url;
                    saveHistory(url, title);
                    P0.statePut(BrowserActivity.this, I18n.t("浏览器"), "last_url", url);
                }
            }
        });
        // Worker 里的请求不走 shouldInterceptRequest，单独挂 ServiceWorkerClient
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(
                        new android.webkit.ServiceWorkerClient() {
                            @Override
                            public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                                return blockAd(request, false);
                            }
                        });
            } catch (Throwable ignored) {}
        }
        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                      android.webkit.JsPromptResult result) {
                if ("admin".equals(view.getTag())) {   // 本地工具页没有 prompt 需求，全拒
                    result.cancel();
                    return true;
                }
                return super.onJsPrompt(view, url, message, defaultValue, result);
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message,
                                       final android.webkit.JsResult result) {
                if (!"admin".equals(view.getTag())) {
                    return super.onJsConfirm(view, url, message, result);
                }
                // 5.5.157：后台里的二次确认走系统弹窗，确定才继续
                try {
                    new android.app.AlertDialog.Builder(BrowserActivity.this)
                            .setTitle(I18n.t("请确认"))
                            .setMessage(message)
                            .setPositiveButton(I18n.t("确定"), (d, w) -> {
                                DiagLog.mark(I18n.t("本地工具"), "confirm", message);
                                result.confirm();
                            })
                            .setNegativeButton(I18n.t("取消"), (d, w) -> result.cancel())
                            .setOnCancelListener(d -> result.cancel())
                            .show();
                } catch (Throwable t) {
                    result.cancel();
                }
                return true;
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                updateTabTitles();
            }
            @Override
            public void onProgressChanged(WebView view, int p) {
                if (tabs.indexOf(view) != currentTab) return;
                // 5.5.142：进度用带过渡的 setProgress(int, boolean)，不再一格一格硬跳；
                // 到 100 先不隐藏，交给 onPageFinished 做淡出，避免"进度条突然消失"。
                if (p < 100) {
                    if (progress.getVisibility() != View.VISIBLE) {
                        progress.setAlpha(0f);
                        progress.setVisibility(View.VISIBLE);
                        progress.animate().alpha(1f).setDuration(120).start();
                    }
                    try { progress.setProgress(p, true); } catch (Throwable ignored) { progress.setProgress(p); }
                } else {
                    try { progress.setProgress(100, true); } catch (Throwable ignored) { progress.setProgress(100); }
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                                          android.os.Message resultMsg) {
                // 下载站十有八九是 window.open('down.php?...')：这里把新窗口的地址接住，
                // 像文件就抓直链交给内核，不像文件就老实开个新标签，绝不顶掉当前页
                final WebView bridge = new WebView(BrowserActivity.this);
                bridge.getSettings().setJavaScriptEnabled(true);
                bridge.setWebViewClient(new WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                        popupUrl(u, v);
                        return true;
                    }
                    @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                        popupUrl(r.getUrl() == null ? null : r.getUrl().toString(), v);
                        return true;
                    }
                    @Override public void onPageStarted(WebView v, String u, android.graphics.Bitmap b) {
                        if (u != null && !u.startsWith("about:")) popupUrl(u, v);
                    }
                });
                try {
                    WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
                    t.setWebView(bridge);
                    resultMsg.sendToTarget();
                } catch (Throwable t) {
                    try { bridge.destroy(); } catch (Throwable ignored) {}
                    return false;
                }
                return true;
            }
        });

        tabs.add(wv);
        int idx = tabs.size() - 1;
        pageContainer.addView(wv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        addTabChip(idx, title);
        switchTo(idx);
        if (HOME_URL.equals(url)) {
            String startHtml = START_PAGE;
            try {
                String last = P0.stateGet(this, I18n.t("浏览器"), "last_url", "");
                if (last != null && (last.startsWith("http://") || last.startsWith("https://"))) {
                    String host = android.net.Uri.parse(last).getHost();
                    if (host == null || host.isEmpty()) host = I18n.t("上次页面");
                    String card = "<div style='margin:18px 16px;padding:14px 16px;border-radius:14px;"
                            + "background:#ffffff;border:1px solid #e5e7eb;font-family:sans-serif'>"
                            + I18n.t("<div style='font-size:12px;color:#6b7280'>继续上次</div>")
                            + "<a href='" + last.replace("'", "%27") + "' style='display:block;margin-top:6px;"
                            + "font-size:15px;color:#059669;text-decoration:none;word-break:break-all'>"
                            + host.replace("<", "&lt;") + " ›</a></div>";
                    startHtml = START_PAGE.replace("</body>", card + "</body>");
                }
            } catch (Throwable t) {
                P0.fail(I18n.t("浏览器"), I18n.t("起始页恢复"), t);
            }
            wv.loadDataWithBaseURL(null, startHtml, "text/html", "UTF-8", null);
        } else if (adminHtml != null) {
            // 管理页：源码只在内存里，origin 固定为虚拟域名，方便页面内相对路径与 localStorage
            wv.loadDataWithBaseURL(PanelLoader.BASE_URL, adminHtml, "text/html", "UTF-8", null);
        } else {
            wv.loadUrl(url);
        }
    }

    /** 渲染进程崩溃后，销毁坏 WebView 并用同一 URL 重开，不让整页白屏。 */
    private void recoverCrashedTab(WebView dead, String url) {
        int idx = tabs.indexOf(dead);
        if (idx < 0) return;
        if (url != null && url.startsWith(PanelLoader.BASE_URL)) {
            // 本地工具页没有真实资源，恢复只能重新解密；5.5.181：崩溃恢复必须回到登录页，
            // 不能带着崩溃前的会话直接重开（以前只 openAdminTab，sessionAlive 时才会作废，边界上会留一个活会话）
            AdminBridge.invalidate(this, AdminBridge.INV_CRASH, I18n.t("后台页渲染进程崩溃"));
            try { pageContainer.removeView(dead); } catch (Throwable ignored) {}
            try { dead.destroy(); } catch (Throwable ignored) {}
            if (idx < tabs.size()) tabs.remove(idx);
            if (idx < chips.size()) { Button c = chips.remove(idx); tabBar.removeView(c); }
            if (tabs.isEmpty()) currentTab = 0; else currentTab = Math.min(currentTab, tabs.size() - 1);
            openAdminTab();
            P0.action(I18n.t("浏览器"), I18n.t("恢复本地工具页"), "reload");
            return;
        }
        String title = dead.getTitle() == null ? I18n.t("恢复页") : dead.getTitle();
        try { pageContainer.removeView(dead); } catch (Throwable ignored) {}
        try { dead.destroy(); } catch (Throwable ignored) {}
        tabs.remove(idx);
        if (idx < chips.size()) {
            Button c = chips.remove(idx);
            tabBar.removeView(c);
        }
        if (tabs.isEmpty()) {
            currentTab = 0;
            openTab(url, title + I18n.t(" · 恢复"));
        } else {
            currentTab = Math.min(currentTab, tabs.size() - 1);
            switchTo(currentTab);
            openTab(url, title + I18n.t(" · 恢复"));
        }
        P0.action(I18n.t("浏览器"), I18n.t("恢复页面"), url);
        Toast.makeText(this, I18n.t("页面渲染进程重启，已恢复当前网址"), Toast.LENGTH_LONG).show();
    }

    private void addTabChip(final int idx, String title) {
        // 5.5.144：标签改成玻璃胶囊，当前标签用主色描边；长按仍是关闭
        final Button chip = new Button(this);
        chip.setText(title);
        chip.setTextSize(12);
        chip.setAllCaps(false);
        chip.setIncludeFontPadding(false);
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setTextColor(Tools.textColor(this));
        chip.setBackground(Tools.liquidGlassCard(this, 14));
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTo(idx);
            }
        });
        chip.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                closeTab(idx);
                return true;
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        lp.setMargins(dp(6), dp(6), dp(0), dp(6));
        chip.setLayoutParams(lp);
        tabBar.addView(chip);
        chips.add(chip);
        paintTabChips();
    }

    private List<Button> chips = new ArrayList<Button>();

    /** 5.5.144：当前标签用主色描边，其余保持玻璃底，切换时一眼看出在哪一页。 */
    private void paintTabChips() {
        for (int i = 0; i < chips.size(); i++) {
            Button c = chips.get(i);
            if (c == null) continue;
            if (i == currentTab) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setCornerRadius(dp(14));
                g.setColor(Tools.isDark(this) ? 0x33FFFFFF : 0x1A000000);
                g.setStroke(dp(1), Tools.accentColor(this));
                c.setBackground(g);
                c.setTextColor(Tools.accentColor(this));
            } else {
                c.setBackground(Tools.liquidGlassCard(this, 14));
                c.setTextColor(Tools.textColor(this));
            }
        }
    }

    /** 5.5.168：原生弹窗显示自检，可长按复制；不经过网页，也不需要会话。 */
    private void showDiag() {
        try {
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            android.widget.TextView tv = new android.widget.TextView(this);
            tv.setText(AdminBridge.diag(this));
            tv.setTextSize(12f);
            tv.setTextColor(0xFFDFE9F3);
            tv.setPadding(48, 32, 48, 48);
            tv.setTextIsSelectable(true);
            sv.addView(tv);
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("环境自检"))
                    .setView(sv)
                    .setPositiveButton(I18n.t("关闭"), null)
                    .setNeutralButton(I18n.t("复制"), (d, w) -> {
                        AdminBridge.copyText(this, tv.getText().toString());
                        Toast.makeText(this, I18n.t("已复制到剪贴板"), Toast.LENGTH_SHORT).show();
                    })
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("自检不可用：") + t.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    /** 5.5.167：后台标签被切到别的标签后面，超过 60 秒就自动作废（明文别在内存里躺着）。 */
    // 5.5.182（0541）：数字统一从 AdminBridge.LockPolicy 取，改策略只改一处
    private static final long ADMIN_BG_LOCK_MS = AdminBridge.LockPolicy.BG_TAB_MS;
    /**
     * 5.5.171：切后台不再“立刻”上锁。
     * 以前 onPause 里同步 lockAdminTabs，结果是——后台点「复制审计」、切到微信粘贴，
     * 复制的内容已经在切出去那一刻被 wipeClipNow 抹掉，回来还得重登。这个功能因此等于废的。
     * 现在改成切出去先挂一个 15 秒的短锁：15 秒内回来，会话与页面都还在；
     * 超过 15 秒才整体上锁并清剪贴板。
     */
    private static final long PENDING_LOCK_MS = AdminBridge.LockPolicy.BG_SHORT_MS;
    private final Runnable pendingBgLock = new Runnable() {
        @Override public void run() {
            lockAdminTabs(I18n.t("切到后台超过 15 秒，会话已上锁"));
        }
    };
    private void schedulePendingBgLock() {
        try {
            barHandler.removeCallbacks(pendingBgLock);
            barHandler.postDelayed(pendingBgLock, PENDING_LOCK_MS);
        } catch (Throwable ignored) {}
    }
    private void cancelPendingBgLock() {
        try { barHandler.removeCallbacks(pendingBgLock); } catch (Throwable ignored) {}
    }

    private final Runnable adminBgLock = new Runnable() {
        @Override public void run() {
            WebView cur = currentWebView();
            if (cur != null && "admin".equals(cur.getTag())) return;
            for (WebView v : tabs) {
                if (v != null && "admin".equals(v.getTag())) {
                    lockAdminTabs(I18n.t("后台在其它标签停留超过 60 秒"));
                    return;
                }
            }
        }
    };

    private void scheduleAdminBgLock() {
        try {
            barHandler.removeCallbacks(adminBgLock);
            barHandler.postDelayed(adminBgLock, ADMIN_BG_LOCK_MS);
        } catch (Throwable ignored) {}
    }

    private void cancelAdminBgLock() {
        try { barHandler.removeCallbacks(adminBgLock); } catch (Throwable ignored) {}
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // 5.5.167：系统吃紧时先扔掉解密出来的数据页明文（登录页缓存留着，免得再输密码）
        if (level >= TRIM_MEMORY_MODERATE) {
            try { PanelLoader.clear(); } catch (Throwable ignored) {}
        }
    }

    private void switchTo(int idx) {
        if (idx < 0 || idx >= tabs.size()) return;
        currentTab = idx;
        for (int i = 0; i < tabs.size(); i++) {
            tabs.get(i).setVisibility(i == idx ? View.VISIBLE : View.GONE);
        }
        paintTabChips();
        updateTabTitles();
        String url = tabs.get(idx).getUrl();
        addressBox.setText(url == null ? "" : url);
        if ("admin".equals(tabs.get(idx).getTag())) cancelAdminBgLock(); else scheduleAdminBgLock();
    }

    private void closeTab(int idx) {
        if (tabs.size() <= 1) {
            Toast.makeText(this, I18n.t("至少保留一个标签"), Toast.LENGTH_SHORT).show();
            return;
        }
        WebView wv = tabs.get(idx);
        final String undoUrl = wv.getUrl();
        final String undoTitle = wv.getTitle() == null ? I18n.t("标签") : wv.getTitle();
        // 5.5.155：关掉本地工具页就把解密出来的明文从内存里擦掉，别留着等别人 dump
        if ("admin".equals(wv.getTag())) PanelLoader.clear();
        pageContainer.removeView(wv);
        wv.destroy();
        tabs.remove(idx);
        Button c = chips.get(idx);
        tabBar.removeView(c);
        chips.remove(idx);
        if (currentTab >= tabs.size()) currentTab = tabs.size() - 1;
        if (currentTab == idx) {
            switchTo(currentTab);
        } else if (currentTab > idx) {
            currentTab--;
            switchTo(currentTab);
        }
        updateTabTitles();
        if (undoUrl != null) {
            Tools.snackbar(this, I18n.t("已关闭：") + undoTitle, I18n.t("撤销"), () -> {
                // 本地工具页的源码只在内存里，撤销要重新解密打开，直接 loadUrl 会白屏
                if (undoUrl.startsWith(PanelLoader.BASE_URL)) openAdminTab();
                else openTab(undoUrl, undoTitle);
            });
        }
    }

    private void updateTabTitles() {
        for (int i = 0; i < chips.size(); i++) {
            WebView wv = tabs.get(i);
            String t = wv.getTitle();
            if (t == null || t.isEmpty()) t = I18n.t("标签") + (i + 1);
            if (t.length() > 6) t = t.substring(0, 6) + "…";
            chips.get(i).setText(t);
            if (i == currentTab) {
                chips.get(i).setTextColor(Color.WHITE);
                chips.get(i).setBackgroundColor(Color.rgb(37, 99, 235));
            } else {
                chips.get(i).setTextColor(Color.rgb(80, 88, 100));
                chips.get(i).setBackgroundColor(Color.rgb(225, 228, 234));
            }
        }
    }

    // ================= 操作 =================

    private void navigate() {
        String input = addressBox.getText().toString().trim();
        if (input.isEmpty()) return;
        // 带协议前缀的地址（http/https/自定义协议）
        if (input.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            if (input.startsWith("http://") || input.startsWith("https://")) {
                WebView wv = currentWebView();
                if (wv != null) wv.loadUrl(input);
            } else {
                externalOpen(input);
            }
            return;
        }
        String url;
        if (isUrl(input)) {
            url = "https://" + input;
        } else {
            url = "https://www.baidu.com/s?wd=" + java.net.URLEncoder.encode(input);
        }
        WebView wv = currentWebView();
        if (wv != null) wv.loadUrl(url);
    }

    private void openAdminTab() {
        // 5.5.157：每次打开换一个新的会话 token，然后只解第一段（登录页）；
        // 数据页要等密码过了才由 AdminBridge.stage2 触发解密加载
        // 5.5.179：重开后台要真“重开”——以前只换 token 不动会话，
        // 于是后台里点「重新加载」/再从入口进一次，页面回到登录框，全局会话却还是“已登录”，
        // 桥里的 data() 照样能调。现在重开就作废上一轮。
        if (AdminBridge.sessionAlive()) AdminBridge.invalidate(this, AdminBridge.INV_REOPEN, I18n.t("上一轮会话作废"));
        longSessionWarned = false;   // 5.5.182：新一轮登录重新计「开太久」提示
        PanelLoader.newSession();
        String html = PanelLoader.stage0(this);
        if (html == null) {
            AdminBridge.recordOpen(this, false, PanelLoader.lastError());
            Toast.makeText(this, I18n.t("本地工具打不开：") + PanelLoader.lastError(), Toast.LENGTH_LONG).show();
            openTab(HOME_URL, I18n.t("起始页"));
            return;
        }
        // 5.5.163：已经有一个后台标签就复用它。以前每点一次就新开一个，
        // 每个标签里都是一份解密好的明文页，上锁要锁一堆，内存里也白白多几份。
        for (int i = 0; i < tabs.size(); i++) {
            WebView old = tabs.get(i);
            if (old != null && "admin".equals(old.getTag())) {
                try { old.stopLoading(); } catch (Throwable ignored) {}
                try { old.clearHistory(); } catch (Throwable ignored) {}
                PanelLoader.bindOwner(old);
                try {
                    old.loadDataWithBaseURL(PanelLoader.BASE_URL, html, "text/html", "UTF-8", null);
                } catch (Throwable ignored) {}
                if (i < chips.size()) { currentTab = i; switchTo(i); }
                AdminBridge.recordOpen(this, true, I18n.t("复用已有标签"));
                return;
            }
        }
        AdminBridge.recordOpen(this, true, null);
        // 标签标题保持中性，避免普通用户从标签栏看出这是后台
        openTab(PanelLoader.BASE_URL, I18n.t("本地工具"), true, html);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 统一处理链接：网页链接在 WebView 内打开，自定义协议跳转外部应用 */
    private boolean handleUrl(WebView view, String url) {
        if (url == null) return false;
        // 管理后台的 JS 桥只允许留在内存加载的管理页里；任何外跳都换到普通标签，避免外部页面拿到桥
        // 5.5.161：管理标签只认自己的 BASE_URL。
        // 以前 javascript:/data: 是放行的——桥是挂在 WebView 上的，换成 data: 文档后桥照样能调，
        // 等于留了个替换整页内容的入口；现在除 about:blank 外全部拦掉，http(s) 一律甩到普通标签。
        if ("admin".equals(view.getTag())) {
            if (url.startsWith("ik://admin")) {   // 5.5.164：兜底页的「重新加载」
                adminAllowed = true;
                openAdminTab();
                return true;
            }
            if (url.startsWith("ik://diag")) {    // 5.5.168：打不开时直接在兜底页做自检
                showDiag();
                return true;
            }
            if (url.startsWith(PanelLoader.BASE_URL)) return true;   // 同源跳转吞掉，避免白页
            if (url.startsWith("about:")) return false;
            if (url.startsWith("http://") || url.startsWith("https://")) {
                openTab(url, I18n.t("外部页面"), false);
                return true;
            }
            P0.action(I18n.t("浏览器"), I18n.t("拦截管理页外跳"), url);
            return true;
        }
        // 浏览器不读取任意本地文件，只允许 assets 内的起始页/管理页，防 file:// 隐私泄露
        if (url.startsWith("ik://admin")) {
            // 入口只负责打开本地管理页，真正的密码校验在 admin.html + AdminBridge 内完成
            adminAllowed = true;
            openAdminTab();
            return true;
        }
        if (url.startsWith("ik://diag")) {
            showDiag();
            return true;
        }
        if (url.startsWith("file:") && !url.startsWith("file:///android_asset/")) {
            Toast.makeText(this, I18n.t("已拦截本地文件访问"), Toast.LENGTH_SHORT).show();
            return true;
        }
        if (url.startsWith("http://") || url.startsWith("https://")
                || url.startsWith("about:") || url.startsWith("data:")
                || url.startsWith("file:") || url.startsWith("javascript:")) {
            view.loadUrl(url);
            return true;
        }
        externalOpen(url);
        return true;
    }

    /** 自定义协议（bytedance://、weixin://、mqq:// 等）→ 唤起系统对应 App */
    private void externalOpen(String url) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            String scheme = url.contains("://") ? url.substring(0, url.indexOf("://")) : url;
            Toast.makeText(this, I18n.t("已调用系统打开 ") + scheme + I18n.t(" 协议"), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("没有应用能打开这个链接：") + url, Toast.LENGTH_LONG).show();
        }
    }

    private boolean isUrl(String s) {
        if (s.contains(" ")) return false;
        return s.contains(".") && !s.endsWith(".");
    }

    private WebView currentWebView() {
        if (tabs.isEmpty()) return null;
        return tabs.get(currentTab);
    }

    private void back() {
        WebView wv = currentWebView();
        if (wv != null && wv.canGoBack()) {
            wv.goBack();
        } else if (wv != null) {
            openTab(HOME_URL, I18n.t("起始页"));
            closeTab(currentTab);
        }
    }

    private void forward() {
        WebView wv = currentWebView();
        if (wv != null && wv.canGoForward()) wv.goForward();
    }

    private void reload() {
        WebView wv = currentWebView();
        if (wv != null) wv.reload();
    }

    // 浏览器标识(UA)切换：电脑/手机/平板/微信/百度/蜘蛛等
    private int randomUaMode() {
        return 1 + new Random().nextInt(4); // Windows / Mac / iPhone / iPad
    }

    private void applyUa(WebView wv, int mode) {
        if (wv == null) return;
        int m = mode == UA_RANDOM ? randomUaMode() : mode;
        if (m <= 0 || m >= UA_VALUES.length) {
            wv.getSettings().setUserAgentString(null);
        } else {
            wv.getSettings().setUserAgentString(UA_VALUES[m]);
        }
    }

    private void clickUaPicker() {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("切换浏览器标识 (UA)"))
                .setSingleChoiceItems(UA_NAMES, uaMode, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        uaMode = which;
                        getSharedPreferences("browser", MODE_PRIVATE).edit().putInt(UA_PREF_KEY, which).apply();
                        for (WebView wv : tabs) applyUa(wv, which);
                        WebView cur = currentWebView();
                        if (cur != null) cur.reload();
                        d.dismiss();
                        Toast.makeText(BrowserActivity.this,
                                which == UA_RANDOM ? I18n.t("已切换为：随机 UA（每个新标签自动换）") : I18n.t("已切换为：") + UA_NAMES[which],
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private void toggleNoImage() {
        noImage = !noImage;
        for (WebView wv : tabs) {
            wv.getSettings().setBlockNetworkImage(noImage);
            if (noImage) wv.reload();
        }
        btnNoImage.setText(noImage ? I18n.t("有图") : I18n.t("无图"));
        Toast.makeText(this, noImage ? I18n.t("无图模式已开启（省流量）") : I18n.t("无图模式已关闭"), Toast.LENGTH_SHORT).show();
    }

    /** 5.5.184（0555）：非后台页按返回，第一次只提示，2 秒内再按才真退出。 */
    private long backPressedAt = 0L;

    @Override
    public void onBackPressed() {
        WebView wv = currentWebView();
        // 5.5.166：后台标签按返回键不再「退回上一页」，直接作废会话并退出，页面历史里不留明文。
        if (wv != null && "admin".equals(wv.getTag())) {
            // 5.5.179：这里原来先 invalidate() 再 lockAdminTabs()，
            // 而 178 给 lockAdminTabs 加了“没有会话/过期痕迹就跳过”的前置判断——
            // 先作废会话，判断就永远为假，页面不再换回登录页，解密出来的明文就留在历史里。
            // lockAdminTabs 内部本来就会 invalidate + 清剪贴板（且只清自己复制过的），这里只调它。
            lockAdminTabs(I18n.t("按返回键离开后台"));
            super.onBackPressed();
            return;
        }
        if (wv != null && wv.canGoBack()) {
            wv.goBack();
        } else {
            // 5.5.184（0555）：手滑一下就把浏览器退掉、标签全没，是最常被抱怨的一处。
            // 第一次按只提示，2 秒内再按才交回系统。
            long t = android.os.SystemClock.elapsedRealtime();
            if (t - backPressedAt > 2000L) {
                backPressedAt = t;
                toast(I18n.t("再按一次返回退出"));
                return;
            }
            backPressedAt = 0L;
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        try { CookieManager.getInstance().setAcceptCookie(true); } catch (Throwable ignored) {}
        // 5.5.179：barTick / pendingBgLock / adminBgLock 都是 postDelayed 在跑，
        // 以前销毁时没撤，runnable 一直持有 Activity（连 WebView 一起泄漏），
        // 析构后还有可能被调起来刷新下载栏。这里统一清掉。
        try { barHandler.removeCallbacksAndMessages(null); } catch (Throwable ignored) {}
        super.onDestroy();
        for (WebView wv : tabs) {
            try { wv.stopLoading(); } catch (Throwable ignored) {}
            wv.destroy();
        }
        tabs.clear();
    }

    // ================= 起始页 =================

    private static final String START_PAGE = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width, initial-scale=1, viewport-fit=cover'>"
            + "<style>"
            + ":root{--bg:#f3f5f8;--card:#fff;--ink:#1a2332;--sub:#8a94a6;--line:#e6eaf0}"
            + "@media (prefers-color-scheme:dark){:root{--bg:#0B0F14;--card:#141A24;--ink:#E8EEF5;--sub:#93A0B4;--line:#232C3A}}"
            + "*{box-sizing:border-box}"
            + "body{background:var(--bg);font-family:-apple-system,'PingFang SC',sans-serif;margin:0;padding:26px 16px 40px;color:var(--ink)}"
            + "h1{font-size:23px;text-align:center;margin:16px 0 4px;letter-spacing:.5px}"
            + "p.sub{text-align:center;color:var(--sub);font-size:12.5px;margin:0 0 20px}"
            + "form{display:flex;gap:8px;max-width:460px;margin:0 auto 22px}"
            + "input{flex:1;height:44px;border-radius:14px;border:1px solid var(--line);background:var(--card);"
            + "color:var(--ink);padding:0 14px;font-size:14px;outline:none}"
            + "button{height:44px;padding:0 16px;border:none;border-radius:14px;background:#2F6BFF;color:#fff;font-size:14px}"
            + ".grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;max-width:460px;margin:0 auto}"
            + ".site{background:var(--card);border:1px solid var(--line);border-radius:16px;padding:12px 4px;"
            + "text-align:center;text-decoration:none;transition:transform .15s;"
            + "-webkit-touch-callout:none;-webkit-user-select:none;user-select:none}"
            + ".site:active{transform:scale(.95)}"
            + ".site b{display:block;font-size:12px;color:var(--ink);margin-top:7px;font-weight:500}"
            + ".ico{width:34px;height:34px;border-radius:11px;display:inline-flex;align-items:center;"
            + "justify-content:center;font-size:16px;color:#fff;font-weight:600}"
            + ".foot{text-align:center;color:var(--sub);font-size:11.5px;margin-top:26px}"
            + "</style></head><body>"
            + I18n.t("<h1>时空浏览器</h1><p class='sub'>轻量 · 多标签 · 广告拦截 · 阅读模式</p>")
            + I18n.t("<form action='https://www.baidu.com/s' method='get'><input name='wd' placeholder='搜索或输入网址' autocomplete='off'><button>搜索</button></form>")
            + "<div class='grid'>"
            + tile("https://www.baidu.com","#2932e1", I18n.t("百"), I18n.t("百度"))
            + tile("https://www.douyin.com","#111111", I18n.t("抖"), I18n.t("抖音"))
            + tile("https://www.bilibili.com","#fb7299","B", I18n.t("B站"))
            + tile("https://www.zhihu.com","#056de8", I18n.t("知"), I18n.t("知乎"))
            + tile("https://weibo.com","#e6162d", I18n.t("微"), I18n.t("微博"))
            + tile("https://www.taobao.com","#ff5000", I18n.t("淘"), I18n.t("淘宝"))
            + tile("https://www.jd.com","#e1251b", I18n.t("京"), I18n.t("京东"))
            + tile("https://github.com","#24292f","G","GitHub")
            + tile("https://juejin.cn","#1e80ff", I18n.t("掘"), I18n.t("掘金"))
            + tile("https://www.163.com","#dd0000", I18n.t("网"), I18n.t("网易"))
            + tile("https://www.qq.com","#1d6ff2", I18n.t("腾"), I18n.t("腾讯"))
            + I18n.t("</div><div class='foot'>时空工具箱 · 内置浏览器</div>")
            + "<script>(function(){var dy=document.querySelector(\"a[href='https://www.douyin.com']\");"
            + "var bl=document.querySelector(\"a[href='https://www.bilibili.com']\");var arm=0,ht=0,hold=false;"
            + "function clearHold(){if(ht){clearTimeout(ht);ht=0;}}"
            + "if(dy){dy.addEventListener('touchstart',function(){hold=false;clearHold();"
            + "ht=setTimeout(function(){arm=Date.now();hold=true;if(navigator.vibrate)navigator.vibrate(15);},900);},{passive:true});"
            + "dy.addEventListener('touchend',function(e){clearHold();if(hold){e.preventDefault();hold=false;}},{passive:false});"
            + "dy.addEventListener('touchcancel',function(){clearHold();hold=false;},{passive:true});"
            + "dy.addEventListener('click',function(e){if(hold){e.preventDefault();hold=false;}});}"
            + "if(bl){bl.addEventListener('click',function(e){"
            + "if(Date.now()-arm<5000){e.preventDefault();arm=0;location.href='ik://admin';}});}})();</script></body></html>";

    private static String tile(String href, String color, String ico, String name) {
        return "<a class='site' href='" + href + "'><span class='ico' style='background:" + color + "'>"
                + ico + "</span><b>" + name + "</b></a>";
    }

    // ================= 历史记录 =================

    private static final String HIST_PREF = "browser_history";

    private void saveHistory(String url, String title) {
        if (incognito) return;
        try {
            android.content.SharedPreferences sp = getSharedPreferences(HIST_PREF, MODE_PRIVATE);
            // TreeMap 按时间戳倒序
            TreeMap<String, String> map = new TreeMap<String, String>();
            for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
                map.put(en.getKey(), String.valueOf(en.getValue()));
            }
            map.put(String.valueOf(System.currentTimeMillis()), title + "\n" + url);
            // 最多保留 100 条
            while (map.size() > 100) map.remove(map.firstKey());
            android.content.SharedPreferences.Editor e = sp.edit().clear();
            for (Map.Entry<String, String> en : map.entrySet()) e.putString(en.getKey(), en.getValue());
            e.apply();
        } catch (Throwable ignored) {
        }
    }

    private void showHistory() {
        android.content.SharedPreferences sp = getSharedPreferences(HIST_PREF, MODE_PRIVATE);
        TreeMap<String, String> map = new TreeMap<String, String>();
        for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
            map.put(en.getKey(), String.valueOf(en.getValue()));
        }
        if (map.isEmpty()) {
            Toast.makeText(this, I18n.t("暂无历史记录"), Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String[]> items = new ArrayList<String[]>(); // [title, url]
        final List<String> keys = new ArrayList<String>();
        // 倒序（最新在前）
        List<String> keysDesc = new ArrayList<String>(map.keySet());
        java.util.Collections.reverse(keysDesc);
        for (String k : keysDesc) {
            String v = (String) map.get(k);
            int nl = v.indexOf('\n');
            String title = nl > 0 ? v.substring(0, nl) : v;
            String url = nl > 0 ? v.substring(nl + 1) : v;
            items.add(new String[]{title, url});
            keys.add(k);
        }
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            labels[i] = items.get(i)[0] + "\n" + items.get(i)[1];
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("历史记录（") + items.size() + I18n.t("条）"))
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        String url = items.get(which)[1];
                        WebView wv = currentWebView();
                        if (wv != null) wv.loadUrl(url);
                    }
                })
                .setNeutralButton(I18n.t("清空"), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        getSharedPreferences(HIST_PREF, MODE_PRIVATE).edit().clear().apply();
                        Toast.makeText(BrowserActivity.this, I18n.t("历史已清空"), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(I18n.t("关闭"), null)
                .show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final String COSMETIC_JS = "(function(){try{"
            + "var sels=['.adsbygoogle','[id^=\"ad-\"]','[id^=\"ads-\"]','[class^=\"ad-\"]','[class*=\" ad-\"]','[class*=\"adsbygoogle\"]','[data-ad-slot]','iframe[src*=\"doubleclick.net\"]','iframe[src*=\"googlesyndication.com\"]'];"
            + "for(var i=0;i<sels.length;i++){var es=document.querySelectorAll(sels[i]);"
            + "for(var j=0;j<es.length;j++){var e=es[j];var r=e.getBoundingClientRect();"
            + "if(r.height<420&&r.width<900){e.style.setProperty('display','none','important');}}}}"
            + "}catch(err){}})();";

    /** 命中规则时返回空响应；Worker 请求没有 isForMainFrame，按子资源处理 */
    private WebResourceResponse blockAd(WebResourceRequest request, boolean checkMainFrame) {
        try {
            if (request == null) return null;
            String url = request.getUrl().toString();
            boolean mainFrame = false;
            if (checkMainFrame) {
                try { mainFrame = request.isForMainFrame(); } catch (Throwable ignored) {}
            }
            if (mainFrame || !AdBlock.on(this) || !AdBlock.blocked(url)) return null;
            String host = AdBlock.hostOf(url);
            String path = request.getUrl().getPath();
            AdBlock.hit(this, host, currentPageUrl(), path);
            AdBlock.flush(this);
            AdBlock.probeCname(this, host);
            String mime = "text/plain";
            if (path != null) {
                String lp = path.toLowerCase(java.util.Locale.US);
                if (lp.endsWith(".js")) mime = "application/javascript";
                else if (lp.endsWith(".css")) mime = "text/css";
                else if (lp.endsWith(".png")) mime = "image/png";
                else if (lp.endsWith(".jpg") || lp.endsWith(".jpeg")) mime = "image/jpeg";
                else if (lp.endsWith(".gif")) mime = "image/gif";
                else if (lp.endsWith(".webp")) mime = "image/webp";
            }
            return new WebResourceResponse(mime, "utf-8", new java.io.ByteArrayInputStream(new byte[0]));
        } catch (Throwable t) {
            return null;
        }
    }

    private String currentPageUrl() {
        try {
            if (tabs != null && currentTab >= 0 && currentTab < tabs.size()) return tabs.get(currentTab).getUrl();
        } catch (Throwable ignored) {}
        return null;
    }

    // ================= v5.0.60 新增能力 =================

    /** 地址栏联想：历史匹配 + 直接搜索 */
    private void showSuggestions(String q) {
        if (suggestPanel == null) return;
        suggestPanel.removeAllViews();
        if (q.isEmpty()) { suggestPanel.setVisibility(View.GONE); return; }
        List<String> hits = new ArrayList<>();
        android.content.SharedPreferences hp = getSharedPreferences(HIST_PREF, MODE_PRIVATE);
        java.util.TreeMap<String, String> sorted = new java.util.TreeMap<>(
                (java.util.Map<String, String>) (java.util.Map) hp.getAll());
        for (String v : sorted.descendingMap().values()) {
            int i = v.indexOf('\n');
            String u = i >= 0 ? v.substring(i + 1) : v;
            String t = i >= 0 ? v.substring(0, i) : u;
            String low = (u + " " + t).toLowerCase(java.util.Locale.US);
            if (low.contains(q.toLowerCase(java.util.Locale.US)) && !hits.contains(u)) {
                hits.add(u);
                if (hits.size() >= 4) break;
            }
        }
        for (final String u : hits) addSuggestRow("↗  " + u, () -> { addressBox.setText(u); addressBox.clearFocus(); hideSuggestions(); navigate(); });
        addSuggestRow(I18n.t("🔍  搜索 “") + q + "”", () -> { addressBox.clearFocus(); hideSuggestions(); navigate(); });
        suggestPanel.setVisibility(View.VISIBLE);
    }

    private void addSuggestRow(String text, Runnable r) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setSingleLine(true);
        tv.setTextColor(Tools.textColor(this));
        tv.setPadding(dp(10), dp(10), dp(10), dp(10));
        tv.setOnClickListener(v -> r.run());
        suggestPanel.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void hideSuggestions() {
        if (suggestPanel != null) suggestPanel.setVisibility(View.GONE);
    }

    /** 地址栏站点标识：用单字标符，避免部分机型 emoji 不显示 */
    private void updateLock(String url) {
        if (lockView == null) return;
        if (url == null) { lockView.setText(I18n.t("页")); lockView.setTextColor(0xFF8A94A6); return; }
        if (url.startsWith("https://")) { lockView.setText(I18n.t("安")); lockView.setTextColor(0xFF1B9C63); }
        else if (url.startsWith("http://")) { lockView.setText(I18n.t("险")); lockView.setTextColor(0xFFE0902B); }
        else if (url.startsWith("file:///android_asset/")) { lockView.setText(I18n.t("本")); lockView.setTextColor(Tools.accentColor(this)); }
        else if (url.startsWith("about:")) { lockView.setText(I18n.t("页")); lockView.setTextColor(0xFF8A94A6); }
        else { lockView.setText(I18n.t("网")); lockView.setTextColor(0xFF8A94A6); }
    }

    private void showSiteInfo() {
        String url = currentPageUrl();
        if (url == null) { toast(I18n.t("还没有打开网页")); return; }
        String host = "";
        try { host = Uri.parse(url).getHost(); } catch (Throwable ignored) {}
        boolean safe = url.startsWith("https://");
        new AlertDialog.Builder(this)
                .setTitle(safe ? I18n.t("连接安全") : I18n.t("连接不安全"))
                .setMessage(I18n.t("域名：") + (host == null ? "-" : host)
                        + I18n.t("\n协议：") + (safe ? I18n.t("HTTPS 加密") : I18n.t("HTTP 明文"))
                        + I18n.t("\n广告拦截：") + (AdBlock.on(this) ? I18n.t("已开启") : I18n.t("已关闭"))
                        + (incognito ? I18n.t("\n模式：无痕") : ""))
                .setPositiveButton(I18n.t("本站放行"), (d, w) -> allowCurrentSite())
                .setNegativeButton(I18n.t("关闭"), null)
                .show();
    }

    /** 更多菜单 */
    private void showMoreMenu() {
        final String[] items = {I18n.t("页内查找"), I18n.t("阅读模式"), incognito ? I18n.t("退出无痕") : I18n.t("无痕模式"),
                I18n.t("添加书签"), I18n.t("书签列表"), I18n.t("浏览器标识（电脑/手机/平板）"), I18n.t("本站放行/恢复"), I18n.t("下载内容"), I18n.t("清除缓存"), I18n.t("关闭当前标签"),
                I18n.t("抓这一页的全部下载链接（可多选）")};
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("浏览器工具"))
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0: findInPage(); break;
                        case 1: readerMode(); break;
                        case 2: toggleIncognito(); break;
                        case 3: addBookmark(); break;
                        case 4: showBookmarks(); break;
                        case 5: clickUaPicker(); break;
                        case 6: allowCurrentSite(); break;
                        case 7: openDownloads(); break;
                        case 8: clearBrowsingData(); break;
                        case 9: closeTab(currentTab); break;
                        case 10: batchGrabLinks(); break;
                    }
                })
                .show();
    }

    /** 资源页/分卷页常见一次要下十几个文件：扫整页链接，勾选后批量交给分片内核 */
    private void batchGrabLinks() {
        final WebView wv = currentWebView();
        if (wv == null) { toast(I18n.t("先打开一个网页")); return; }
        toast(I18n.t("正在扫这一页的文件链接…"));
        final String js = "(function(){var out=[],seen={};"
                + "var ok=function(u){if(!u)return false;u=String(u);if(!/^https?:/i.test(u))return false;"
                + "return /(\\.apk|\\.xapk|\\.apks|\\.zip|\\.rar|\\.7z|\\.tar\\.gz|\\.tgz|\\.exe|\\.pdf|\\.mp4|\\.mkv|\\.iso|\\.ipa|down\\.php|\\/download|downloading)/i.test(u);};"
                + "var add=function(u){if(!ok(u))return;u=String(u).slice(0,2000);if(seen[u])return;seen[u]=1;out.push(u);};"
                + "try{var as=document.querySelectorAll('a[href]');for(var i=0;i<as.length;i++){add(as[i].href);}}catch(e){}"
                + "try{var ds=document.querySelectorAll('[data-url],[data-href],[data-download],[data-src]');"
                + "for(var j=0;j<ds.length;j++){add(ds[j].getAttribute('data-url'));add(ds[j].getAttribute('data-href'));"
                + "add(ds[j].getAttribute('data-download'));add(ds[j].getAttribute('data-src'));}}catch(e){}"
                + "return JSON.stringify(out.slice(0,60));})()";
        try {
            wv.evaluateJavascript(js, value -> {
                java.util.List<String> urls = new java.util.ArrayList<>();
                try {
                    String inner = value;
                    if (inner != null && inner.length() > 1) {
                        if (inner.startsWith("\"")) inner = (String) new org.json.JSONTokener(inner).nextValue();
                        org.json.JSONArray arr = new org.json.JSONArray(inner);
                        for (int i = 0; i < arr.length(); i++) {
                            String u = arr.optString(i, "");
                            if (!u.isEmpty() && !urls.contains(u)) urls.add(u);
                        }
                    }
                } catch (Throwable ignored) {}
                for (String c : BrowserDownloadBridge.candidates()) if (!urls.contains(c)) urls.add(c);
                if (urls.isEmpty()) { toast(I18n.t("这一页没扫到文件链接，长按具体那个链接点下载试试")); return; }
                showBatchDialog(urls);
            });
        } catch (Throwable t) {
            toast(I18n.t("扫链接失败：") + t.getMessage());
        }
    }

    private void showBatchDialog(final java.util.List<String> urls) {
        final String[] labels = new String[urls.size()];
        final boolean[] checked = new boolean[urls.size()];
        for (int i = 0; i < urls.size(); i++) {
            labels[i] = shortLink(urls.get(i));
            checked[i] = false;
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("这一页扫到 ") + urls.size() + I18n.t(" 个链接，勾上要下的"))
                .setMultiChoiceItems(labels, checked, (d, which, on) -> checked[which] = on)
                .setPositiveButton(I18n.t("全部勾选"), (d, w) -> {
                    for (int i = 0; i < checked.length; i++) checked[i] = true;
                    enqueueBatch(urls, checked);
                })
                .setNeutralButton(I18n.t("只下勾上的"), (d, w) -> enqueueBatch(urls, checked))
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private void enqueueBatch(java.util.List<String> urls, boolean[] checked) {
        String page = currentPageUrl();
        int n = 0;
        for (int i = 0; i < urls.size(); i++) {
            if (!checked[i]) continue;
            BrowserDownloadBridge.handOff(this, urls.get(i), page, null, null, null, -1);
            n++;
        }
        if (n == 0) toast(I18n.t("一个都没勾，先勾上再点"));
        else toast(I18n.t("已加入 ") + n + I18n.t(" 个下载任务，下载中心能看到进度（同时下几个可在那里调）"));
    }

    private String shortLink(String u) {
        try {
            java.net.URL url = new java.net.URL(u);
            String p = url.getPath();
            String name = p.substring(p.lastIndexOf('/') + 1);
            if (name.isEmpty()) name = p;
            if (name.length() > 42) name = name.substring(0, 39) + "…";
            return url.getHost() + " / " + name;
        } catch (Throwable t) {
            return u.length() > 48 ? u.substring(0, 45) + "…" : u;
        }
    }

    private void findInPage() {
        final WebView wv = currentWebView();
        if (wv == null) return;
        final EditText et = new EditText(this);
        et.setHint(I18n.t("输入要查找的文字"));
        et.setTextSize(14);
        et.setPadding(dp(14), dp(10), dp(14), dp(10));
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("页内查找"))
                .setView(et)
                .setPositiveButton(I18n.t("查找"), (d, w) -> {
                    String q = et.getText().toString().trim();
                    if (!q.isEmpty()) { wv.findAllAsync(q); wv.findNext(true); toast(I18n.t("已高亮，重复查找会跳到下一处")); }
                })
                .setNeutralButton(I18n.t("下一个"), (d, w) -> wv.findNext(true))
                .setNegativeButton(I18n.t("清除"), (d, w) -> wv.clearMatches())
                .show();
    }

    /** 阅读模式：抽取正文，套干净排版 */
    private void readerMode() {
        final WebView wv = currentWebView();
        if (wv == null) return;
        wv.evaluateJavascript("(function(){try{"
                + "var t=document.title||'';"
                + "var a=document.querySelector('article')||document.querySelector('main')||document.body;"
                + "var txt=a.innerText.replace(/\\n{3,}/g,'\\n\\n');"
                + "return JSON.stringify({t:t,x:txt});}catch(e){return JSON.stringify({t:'',x:''});}})()",
                value -> {
                    try {
                        String raw = value;
                        if (raw != null && raw.startsWith("\"") && raw.endsWith("\"")) {
                            raw = raw.substring(1, raw.length() - 1).replace("\\\"", "\"")
                                    .replace("\\\\", "\\").replace("\\n", "\n").replace("\\t", "\t");
                        }
                        org.json.JSONObject o = new org.json.JSONObject(raw);
                        String title = o.optString("t", I18n.t("阅读模式"));
                        String text = o.optString("x", "");
                        if (text.trim().length() < 60) { toast(I18n.t("这页没有可提取的正文")); return; }
                        wv.loadDataWithBaseURL(null, readerHtml(title, text), "text/html", "UTF-8", null);
                    } catch (Throwable t) { toast(I18n.t("阅读模式解析失败")); }
                });
    }

    private String readerHtml(String title, String text) {
        boolean dark = Tools.isDark(this);
        String bg = dark ? "#0B0F14" : "#F7F8FA";
        String card = dark ? "#141A24" : "#FFFFFF";
        String ink = dark ? "#E8EEF5" : "#1A2332";
        String sub = dark ? "#9AA6B8" : "#7A8494";
        String esc = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{margin:0;background:" + bg + ";padding:18px 16px 60px;"
                + "font-family:-apple-system,'PingFang SC',sans-serif;}"
                + ".c{background:" + card + ";border-radius:18px;padding:20px 18px;max-width:680px;margin:0 auto;}"
                + "h1{font-size:21px;line-height:1.45;color:" + ink + ";margin:0 0 6px}"
                + ".m{color:" + sub + ";font-size:12px;margin-bottom:18px}"
                + "p{font-size:16px;line-height:1.9;color:" + ink + ";margin:0 0 18px;text-align:justify}"
                + "</style></head><body><div class='c'><h1>" + title.replace("<", "&lt;")
                + I18n.t("</h1><div class='m'>阅读模式 · 已去干扰</div>")
                + ("<p>" + esc.replace("\n\n", "</p><p>").replace("\n", "<br>") + "</p>")
                + "</div></body></html>";
    }

    private void toggleIncognito() {
        incognito = !incognito;
        try {
            CookieManager.getInstance().setAcceptCookie(!incognito);
            CookieManager.getInstance().setAcceptThirdPartyCookies(currentWebView(), !incognito);
        } catch (Throwable ignored) {}
        getSharedPreferences("browser", MODE_PRIVATE).edit().putBoolean(INCOGNITO_KEY, incognito).apply();
        toast(incognito ? I18n.t("无痕模式：不记历史、不存 Cookie") : I18n.t("已退出无痕模式"));
        if (incognito) {
            WebView wv = currentWebView();
            if (wv != null) wv.clearHistory();
        }
    }

    private void addBookmark() {
        String url = currentPageUrl();
        if (url == null) { toast(I18n.t("当前没有网页")); return; }
        String title = currentWebView() != null && currentWebView().getTitle() != null
                ? currentWebView().getTitle() : url;
        Set<String> bm = new LinkedHashSet<>(java.util.Arrays.asList(
                getSharedPreferences("browser", MODE_PRIVATE).getString(BM_PREF, "").split("\n")));
        bm.remove("");
        bm.add(title + "\t" + url);
        getSharedPreferences("browser", MODE_PRIVATE).edit()
                .putString(BM_PREF, android.text.TextUtils.join("\n", bm)).apply();
        toast(I18n.t("已加入书签"));
    }

    private void showBookmarks() {
        String all = getSharedPreferences("browser", MODE_PRIVATE).getString(BM_PREF, "");
        final List<String> urls = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        for (String line : all.split("\n")) {
            int i = line.indexOf('\t');
            if (i <= 0) continue;
            names.add(line.substring(0, i));
            urls.add(line.substring(i + 1));
        }
        if (names.isEmpty()) { toast(I18n.t("还没有书签，先点“添加书签”")); return; }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("书签"))
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    WebView wv = currentWebView();
                    if (wv != null) wv.loadUrl(urls.get(i));
                })
                .setNeutralButton(I18n.t("管理"), (d, w) -> {
                    new AlertDialog.Builder(this)
                            .setTitle(I18n.t("删除书签"))
                            .setItems(names.toArray(new String[0]), (dd, idx) -> {
                                List<String> keep = new ArrayList<>();
                                for (int k = 0; k < names.size(); k++) {
                                    if (k != idx) keep.add(names.get(k) + "\t" + urls.get(k));
                                }
                                getSharedPreferences("browser", MODE_PRIVATE).edit()
                                        .putString(BM_PREF, android.text.TextUtils.join("\n", keep))
                                        .apply();
                                toast(I18n.t("已删除：") + names.get(idx));
                            })
                            .setNegativeButton(I18n.t("取消"), null)
                            .show();
                })
                .show();
    }

    private void allowCurrentSite() {
        String url = currentPageUrl();
        if (url == null) { toast(I18n.t("当前没有网页")); return; }
        String host = AdBlock.hostOf(url);
        if (host == null) { toast(I18n.t("这个页面没有域名")); return; }
        Set<String> wl = AdBlock.whitelist(this);
        if (wl.contains(host)) { wl.remove(host); toast(I18n.t("已恢复对 ") + host + I18n.t(" 的拦截")); }
        else { wl.add(host); toast(I18n.t("已放行 ") + host + I18n.t("，刷新生效")); }
        AdBlock.setWhitelist(this, wl);
    }

    private void openDownloads() {
        try {
            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
        } catch (Throwable t) {
            toast(I18n.t("系统没有下载管理器，可在文件管理里找 Download 目录"));
        }
    }

    private void startDownload(String url, String disposition, String mime) {
        try {
            String fileName = android.webkit.URLUtil.guessFileName(url, disposition, mime);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setMimeType(mime);
            req.setTitle(fileName);
            req.setDescription(I18n.t("时空浏览器下载"));
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm != null) { dm.enqueue(req); toast(I18n.t("已加入下载：") + fileName); }
        } catch (Throwable t) {
            toast(I18n.t("下载失败：") + t.getClass().getSimpleName());
        }
    }

    private void clearBrowsingData() {
        try {
            if (!tabs.isEmpty()) { for (WebView w : tabs) w.clearCache(true); }
            CookieManager.getInstance().removeAllCookies(null);
            WebStorage.getInstance().deleteAllData();
            toast(I18n.t("缓存与 Cookie 已清除"));
        } catch (Throwable t) { toast(I18n.t("清除失败")); }
    }

    private void showLinkMenu(final String link, final String image) {
        final List<String> acts = new ArrayList<>();
        if (link != null) {
            acts.add(I18n.t("在新标签打开"));
            acts.add(I18n.t("用 IK 加速下载（抓直链多线程）"));
            acts.add(I18n.t("诊断这个链接（抓不到时用）"));
            acts.add(I18n.t("复制链接"));
        }
        if (image != null) { acts.add(I18n.t("保存图片")); acts.add(I18n.t("复制图片地址")); }
        if (acts.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setItems(acts.toArray(new String[0]), (d, i) -> {
                    String a = acts.get(i);
                    if (I18n.t("在新标签打开").equals(a)) openTab(link, I18n.t("新标签"));
                    else if (I18n.t("用 IK 加速下载（抓直链多线程）").equals(a)) {
                        if (!BrowserDownloadBridge.handOff(BrowserActivity.this, link, currentPageUrl(),
                                null, null, null, -1)) {
                            toast(I18n.t("这个链接抓不到直链，先点开页面再点下载"));
                        }
                    }
                    else if (I18n.t("诊断这个链接（抓不到时用）").equals(a)) {
                        try {
                            Intent di = new Intent(BrowserActivity.this, DownloadDiagActivity.class);
                            di.putExtra("url", link);
                            startActivity(di);
                        } catch (Throwable t) {
                            toast(I18n.t("打不开诊断：") + t.getMessage());
                        }
                    }
                    else if (I18n.t("复制链接").equals(a) || I18n.t("复制图片地址").equals(a)) {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("url", link != null ? link : image));
                        toast(I18n.t("已复制"));
                    } else if (I18n.t("保存图片").equals(a)) startDownload(image, null, "image/*");
                }).show();
    }

    /** 装给页面的钩子：fetch / XHR / a[download] 点击 / window.open 里的地址都回传一次 */
    private static final String HOOK_JS =
            "(function(){if(window.__ikdl)return;window.__ikdl=1;"
            + "var send=function(u){try{if(u&&/^https?:/i.test(u))IKDL.candidate(String(u).slice(0,2000));}catch(e){}};"
            + "var of=window.fetch;if(of)window.fetch=function(){var a=arguments[0];"
            + "var u=(typeof a==='string')?a:(a&&a.url);if(u)send(u);return of.apply(this,arguments);};"
            + "var ox=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){if(u)send(u);"
            + "return ox.apply(this,arguments);};"
            + "var oc=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){"
            + "if(this.href)send(this.href);return oc.apply(this,arguments);};"
            + "document.addEventListener('click',function(e){var t=e.target;while(t&&t.tagName!=='A')t=t.parentElement;"
            + "if(t&&t.href)send(t.href);},true);"
            + "var oo=window.open;window.open=function(u){if(u)send(u);return oo.apply(this,arguments);};"
            + "})();";

    /** 新窗口里的地址：像文件就抓直链交给内核，否则开新标签 */
    private void popupUrl(String u, final WebView bridge) {
        if (u == null || u.isEmpty() || u.startsWith("about:")) return;
        final String url = u;
        final String low = url.toLowerCase(java.util.Locale.US);
        runOnUiThread(() -> {
            boolean looksFile = low.contains(".apk") || low.contains(".xapk") || low.contains(".apks")
                    || low.contains(".zip") || low.contains("down.php") || low.contains("/download")
                    || low.contains("downloading");
            if (looksFile) {
                if (!BrowserDownloadBridge.handOff(BrowserActivity.this, url, currentPageUrl(),
                        null, null, null, -1)) {
                    openTab(url, I18n.t("新标签"));
                }
            } else {
                openTab(url, I18n.t("新标签"));
            }
            try { bridge.destroy(); } catch (Throwable ignored) {}
        });
    }

    /** 点下载结果其实是个网页：打开它，让用户在页面里点真正的下载按钮 */
    public void openDownloadLanding(String url) {
        if (url == null || url.isEmpty()) return;
        openTab(url, I18n.t("下载页"));
        toast(I18n.t("这条下载链接跟到的是网页，已打开它，在页面里点真正的下载按钮"));
    }

    /** 下载状态条：数据取自真正在跑的分片内核（PanDownloader），800ms 刷一次 */
    private void refreshDownloadBar() {
        if (dlBar == null) return;
        int pan = PanDownloader.activeCount();
        DownloadCenter.Task legacy = null;
        int legacyN = 0;
        try {
            for (DownloadCenter.Task t : DownloadCenter.tasks()) {
                if (t.finished || t.canceled || t.error != null) continue;
                legacyN++;
                if (legacy == null) legacy = t;
            }
        } catch (Throwable ignored) {}

        if (pan <= 0 && legacy == null) {
            if (dlBar.getVisibility() == View.VISIBLE) {
                dlBar.animate().alpha(0f).translationY(-dp(8)).setDuration(200)
                        .setInterpolator(UiMotion.EASE)
                        .withEndAction(() -> {
                            try {
                                dlBar.setVisibility(View.GONE);
                                dlBar.setAlpha(1f);
                                dlBar.setTranslationY(0f);
                            } catch (Throwable ignored) {}
                        }).start();
            }
            return;
        }
        String txt;
        if (pan > 0) {
            txt = PanDownloader.activeSummary();
            if (pan > 1) txt = I18n.t("共 ") + pan + I18n.t(" 个 · ") + txt;
        } else {
            txt = (legacyN > 1 ? I18n.t("共 ") + legacyN + I18n.t(" 个 · ") : "") + legacy.display();
        }
        dlBar.setText("↓ " + txt + I18n.t(" · 点这里看下载中心"));
        if (dlBar.getVisibility() != View.VISIBLE) {
            // 5.5.142：抓到直链时下载条从上方滑入，不再凭空出现
            dlBar.setVisibility(View.VISIBLE);
            dlBar.setAlpha(0f);
            dlBar.setTranslationY(-dp(10));
            dlBar.animate().alpha(1f).translationY(0f)
                    .setDuration(UiMotion.CARD)
                    .setInterpolator(UiMotion.EASE_OUT)
                    .start();
        }
    }

    private final android.os.Handler barHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable barTick = new Runnable() {
        private int n = 0;
        @Override public void run() {
            try { refreshDownloadBar(); } catch (Throwable ignored) {}
            // 5.5.171：前台巡检——会话到期后不要把解密出来的数据页继续摆在屏幕上。
            // 800ms 一跳太密，每 5 跳（约 4 秒）查一次即可。
            if (++n % 5 == 0) {
                try {
                    WebView cur = currentWebView();
                    if (cur != null && "admin".equals(cur.getTag()) && AdminBridge.sessionExpired()) {
                        lockAdminTabs(I18n.t("会话到期，已自动上锁"));
                    }
                    // 5.5.182（0011）：会话开太久（>24 分钟）提醒一次，别让一屏设备数据在前台挂小半天
                    if (cur != null && "admin".equals(cur.getTag()) && AdminBridge.sessionAlive()
                            && !longSessionWarned
                            && AdminBridge.sessionAgeMs() > 24 * 60 * 1000L) {
                        longSessionWarned = true;
                        Toast.makeText(BrowserActivity.this,
                                I18n.t("后台已连续开着 24 分钟以上，建议退出重开一次（敏感页不建议长时间停留）"),
                                Toast.LENGTH_LONG).show();
                    }
                } catch (Throwable ignored) {}
            }
            barHandler.postDelayed(this, 800);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        // 5.5.167：人在前台且停在后台标签上，就不再计离屏时间
        WebView curOnResume = currentWebView();
        if (curOnResume != null && "admin".equals(curOnResume.getTag())) cancelAdminBgLock();
        cancelPendingBgLock();   // 5.5.171：15 秒内回来，撤销那次挂起的上锁
        // 5.5.182（0641）：审计写盘失败过就明确告诉用户一句，别让人以为操作都记上了
        try {
            if (AdminBridge.auditWriteFailed()) {
                AdminBridge.clearAuditWriteFailed();
                Toast.makeText(this, I18n.t("审计落盘失败，最近的操作可能没记上（检查存储空间）"),
                        Toast.LENGTH_LONG).show();
            }
        } catch (Throwable ignored) {}
        // 5.5.172：回前台第一件事——
        // ① 会话在后台已经过期就立刻上锁，不再等那 4 秒巡检把明文晾在屏幕上；
        // ② 后台清不掉的剪贴板（Android 10+ 禁止后台读写）在这里补一刀。
        try {
            boolean hasAdminTab = false;
            for (WebView v : tabs) {
                if (v != null && "admin".equals(v.getTag())) { hasAdminTab = true; break; }
            }
            // 5.5.180：原来只在“当前正停在后台标签”时检查过期。
            // 人是停在普通标签回来的话，后台那份数据页明文就一直在那儿，没人管。
            if (hasAdminTab && AdminBridge.sessionExpired()) {
                lockAdminTabs(I18n.t("会话在后台已到期，回来即上锁"));
            } else if (AdminBridge.clipDirty() && !AdminBridge.sessionAlive()) {
                AdminBridge.wipeClipNow(this);
            }
        } catch (Throwable ignored) {}
        // 5.5.164：onPause 里挂起的 WebView 在这里恢复，回来继续跑
        for (WebView v : tabs) {
            try { if (v != null) v.onResume(); } catch (Throwable ignored) {}
        }
        try {
            DownloadCenter.init(this);
            DownloadCenter.bind(t -> runOnUiThread(BrowserActivity.this::refreshDownloadBar));
            refreshDownloadBar();
            barHandler.removeCallbacks(barTick);
            barHandler.postDelayed(barTick, 400);
        } catch (Throwable ignored) {}
    }

    /** 5.5.161：会话锁死时页面里那句兜底文案（stage0 解不出来时用）。 */
    private static final String LOCK_HTML =
            "<!doctype html><meta name=viewport content=\"width=device-width,initial-scale=1\">"
          + "<body style=\"margin:0;height:100vh;display:flex;align-items:center;justify-content:center;"
          + "background:#0b0f14;color:#dfe9f3;font-family:system-ui,sans-serif\">"
          + "<div style=\"text-align:center;padding:24px\">"
          + I18n.t("<div style=\"font-size:17px;margin-bottom:8px\">会话已上锁</div>")
          + I18n.t("<div style=\"font-size:13px;color:#8a9aab\">请返回「我的」重新打开本地工具</div>")
          + "<a href=\"ik://admin\" style=\"display:inline-block;margin-top:18px;padding:10px 22px;border-radius:12px;"
          + "background:rgba(0,212,255,.14);border:1px solid rgba(0,212,255,.4);color:#7fe9ff;"
          + I18n.t("font-size:14px;text-decoration:none\">重新加载</a>")
          + "<a href=\"ik://diag\" style=\"display:inline-block;margin:18px 0 0 10px;padding:10px 22px;border-radius:12px;"
          + "background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.18);color:#9fb3c8;"
          + I18n.t("font-size:14px;text-decoration:none\">环境自检</a>")
          + "</div></body>";

    /** 把管理标签真正锁死：作废会话、停加载、清历史与缓存，再换回登录页。 */
    private void lockAdminTabs(String why) {
        boolean any = false;
        for (WebView v : tabs) {
            if (v != null && "admin".equals(v.getTag())) { any = true; break; }
        }
        if (!any) return;
        // 5.5.178：以前不管有没有会话，切到别的标签 60 秒 / 切后台 15 秒就一路锁下来，
        // 结果是——从没登录过后台的人，只是在别的标签看网页，
        // 剪贴板里复制的东西会被 wipeClipNow 清掉，后台标签也被重载一遍。
        // 没有会话、也没有“过期痕迹”时什么都没得锁，直接跳过。
        boolean hadSession = AdminBridge.sessionAlive() || AdminBridge.sessionExpired();
        if (!hadSession) return;
        AdminBridge.invalidate(this, AdminBridge.INV_LOCK, why);
        // 5.5.178：只清自己复制出去的（copy/copyText 置脏），不顺手把人别处复制的内容也抹掉
        if (AdminBridge.clipDirty()) AdminBridge.wipeClipNow(this);
        for (WebView v : tabs) {
            if (v != null && "admin".equals(v.getTag())) {
                try { lockAdminView(v); } catch (Throwable ignored) {}
            }
        }
    }

    /** 静态入口：空闲自动上锁（AdminBridge 里）也走这一套。 */
    static void lockAdminView(android.webkit.WebView v) {
        if (v == null) return;
        try { v.stopLoading(); } catch (Throwable ignored) {}
        String html = null;
        try { html = PanelLoader.stage0(v.getContext()); } catch (Throwable ignored) {}
        if (html == null || html.length() < 200) {
            // 5.5.163：解不出登录页时把原因写在页面上，方便用户截图反馈（不含密钥信息）
            String why = I18n.t("登录页无法解密");
            try {
                String le = PanelLoader.lastError();
                if (le != null && !le.isEmpty()) why += "：" + le;
            } catch (Throwable ignored) {}
            html = LOCK_HTML.replace(I18n.t("请返回「我的」重新打开本地工具"),
                    android.text.TextUtils.htmlEncode(why));
        }
        try { v.clearHistory(); } catch (Throwable ignored) {}
        try { v.clearFormData(); } catch (Throwable ignored) {}
        try { v.clearCache(true); } catch (Throwable ignored) {}
        try {
            v.loadDataWithBaseURL(PanelLoader.BASE_URL, html, "text/html", "UTF-8", null);
        } catch (Throwable ignored) {}
    }

    /**
     * 5.5.184（0547）：部分 ROM（尤其省电模式下的国产系统）切后台只走 onStop、不保证走 onPause。
     * 那些机型上短锁从来没排上，后台明文就一直裸着。这里不重复上锁，只在「还没排上」时补排一次；
     * schedulePendingBgLock 内部会先 removeCallbacks，重复调用等于把计时从 15 秒重新算起，安全。
     */
    @Override
    protected void onStop() {
        try {
            boolean adminAlive = false;
            for (WebView v : tabs) {
                if (v != null && "admin".equals(v.getTag())) { adminAlive = true; break; }
            }
            if (adminAlive && AdminBridge.sessionAlive()) schedulePendingBgLock();
        } catch (Throwable ignored) {}
        super.onStop();
    }

    @Override
    protected void onPause() {
        // 5.5.156：退到后台就把解密出来的页面明文擦掉（页面已渲染的不受影响，重载会重新解密）
        // 5.5.161：以前切后台只是把会话作废，数据页还摆在屏幕上、还能按返回翻回去。
        // 现在连页面带历史缓存一起换回登录页，回前台看到的就是登录框。
        cancelAdminBgLock();   // 5.5.167：已经整体上锁，不再需要离屏计时
        // 5.5.171：只挂短锁，不再同步上锁——否则“复制出去粘贴”这条路走不通（剪贴板会被当场清掉）
        // 5.5.180：以前只有“当前停在后台标签”才排 15 秒短锁。
        // 于是“登录后台 → 切到普通网页标签 → 再切去别的 App”这条路上根本没人计时，
        // 只剩离开后台标签时排的那个 60 秒兜着，后台页明文和会话就这么裸着。
        // 现在只要还有后台标签、会话也还在，就一律排短锁。
        boolean adminAlive = false;
        for (WebView v : tabs) {
            if (v != null && "admin".equals(v.getTag())) { adminAlive = true; break; }
        }
        if (adminAlive && AdminBridge.sessionAlive()) schedulePendingBgLock();
        // 5.5.164：把 WebView 也一起挂起，切后台后不再跑 JS 计时器、动画和网络轮询（省电，也少留活动痕迹）
        for (WebView v : tabs) {
            try { if (v != null) v.onPause(); } catch (Throwable ignored) {}
        }
        try { barHandler.removeCallbacks(barTick); } catch (Throwable ignored) {}
        try { DownloadCenter.bind(null); } catch (Throwable ignored) {}
        super.onPause();
    }

    private void toast(String s) {
        // 5.5.142：页面内提示改用玻璃条，和整体 UI 一致（后台/跨页提示仍用系统 Toast）
        GlassToast.show(this, s);
    }
}
