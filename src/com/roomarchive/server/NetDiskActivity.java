package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.roomarchive.server.netdisk.Account;
import com.roomarchive.server.netdisk.AccountStore;
import com.roomarchive.server.netdisk.AccountTransfer;
import com.roomarchive.server.netdisk.DownloadSource;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 链接解析：抖音无水印 / 网盘直链，粘贴即下；历史+收藏+分享面板 */
public class NetDiskActivity extends BaseActivity {
    private volatile boolean destroyed;

    private EditText input;
    private LinearLayout resultBox;
    private LinearLayout historyBox;
    private LinearLayout favBox;
    private LinearLayout accountBox;
    private TextView accountStatus;
    private volatile boolean douyinBusy;
    private volatile boolean douyinDownloading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("网盘解析"));
        FileStore.ensurePermission(this);
        buildUi();
        // 分享面板进来的：从其他App分享文本
        Intent it = getIntent();
        if (it != null && Intent.ACTION_SEND.equals(it.getAction()) && "text/plain".equals(it.getType())) {
            String shared = it.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null) {
                input.setText(shared.trim());
                parse();
            }
        } else if (input.getText().toString().trim().isEmpty()) {
            String last = P0.stateGet(this, I18n.t("网盘解析"), "last_text", "");
            if (last != null && !last.isEmpty()) {
                input.setText(last);
                input.setSelection(input.getText().length());
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (accountBox != null) renderAccounts();
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("网盘解析"));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("链接解析 · 12 平台账号 · 批量下载");
        subtitle.setTextSize(11);
        subtitle.setTextColor(Tools.subTextColor(this));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        // 账号区前置：登录按钮不再藏在解析按钮下面
        LinearLayout accountCard = new LinearLayout(this);
        accountCard.setOrientation(LinearLayout.VERTICAL);
        accountCard.setPadding(dp(14), dp(14), dp(14), dp(12));
        accountCard.setBackground(Tools.liquidGlassCard(this, 20));
        Tools.setElevation(accountCard, 8);

        LinearLayout accountHead = new LinearLayout(this);
        accountHead.setOrientation(LinearLayout.HORIZONTAL);
        accountHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView accountTitle = new TextView(this);
        accountTitle.setText("网盘账号");
        accountTitle.setTextSize(15);
        accountTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        accountTitle.setTextColor(Tools.textColor(this));
        accountHead.addView(accountTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button manage = pillButton(I18n.t("管理全部"), false);
        manage.setOnClickListener(v -> startActivity(new Intent(NetDiskActivity.this, AccountCenterActivity.class)));
        accountHead.addView(manage, new LinearLayout.LayoutParams(dp(92), dp(34)));
        accountCard.addView(accountHead);

        accountStatus = new TextView(this);
        accountStatus.setTextSize(11);
        accountStatus.setTextColor(Tools.subTextColor(this));
        accountStatus.setPadding(0, dp(4), 0, dp(8));
        accountCard.addView(accountStatus);

        accountBox = new LinearLayout(this);
        accountBox.setOrientation(LinearLayout.VERTICAL);
        accountCard.addView(accountBox);

        TextView accountHint = new TextView(this);
        accountHint.setText("点平台名直接登录；登录后大文件走你的账号取链，只保存官方会话，不保存密码。");
        accountHint.setTextSize(10);
        accountHint.setTextColor(Tools.subTextColor(this));
        accountHint.setPadding(0, dp(8), 0, 0);
        accountCard.addView(accountHint);
        root.addView(accountCard);
        root.addView(spacer(12));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));
        Tools.setElevation(card, 8);

        TextView lbl = new TextView(this);
        lbl.setText("粘贴分享链接");
        lbl.setTextSize(14);
        lbl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        lbl.setTextColor(Tools.textColor(this));
        card.addView(lbl);
        card.addView(spacer(6));

        TextView linkHint = new TextView(this);
        linkHint.setText("提取码可一起粘贴，解析时自动识别；支持网盘链接与短视频链接。");
        linkHint.setTextSize(10);
        linkHint.setTextColor(Tools.subTextColor(this));
        card.addView(linkHint);
        card.addView(spacer(8));

        input = new EditText(this);
        input.setHint(I18n.t("粘贴分享链接：蓝奏 / 夸克 / UC / 123 / 百度 / 115 / 迅雷 / 光鸭 / 139 / 小飞机 / 城通；抖音 / 小红书 / B站 / 快手 / 微博 / AcFun / Pixiv 也可"));
        input.setTextSize(13);
        input.setSingleLine(false);
        input.setMinLines(2);
        input.setTextColor(Tools.textColor(this));
        input.setHintTextColor(Tools.subTextColor(this));
        android.graphics.drawable.Drawable ibg = Tools.liquidGlassCard(this, 12);
        input.setBackground(ibg);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.addView(input);
        card.addView(spacer(12));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button pasteBtn = pillButton(I18n.t("读剪贴板"), false);
        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
                    input.setText(cd.getItemAt(0).getText().toString().trim());
                    Toast.makeText(this, I18n.t("已读取"), Toast.LENGTH_SHORT).show();
                }
            }
        });
        btnRow.addView(pasteBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        Button parseBtn = pillButton(I18n.t("解析"), true);
        parseBtn.setOnClickListener(v -> parse());
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        pp.setMarginStart(dp(10));
        btnRow.addView(parseBtn, pp);
        card.addView(btnRow);
        root.addView(card);
        root.addView(spacer(16));

        resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(resultBox);

        TextView hLbl = new TextView(this);
        hLbl.setText("历史记录");
        hLbl.setTextSize(14);
        hLbl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        hLbl.setTextColor(Tools.textColor(this));
        root.addView(hLbl);
        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(historyBox);
        root.addView(spacer(12));

        TextView fLbl = new TextView(this);
        fLbl.setText("收藏");
        fLbl.setTextSize(14);
        fLbl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        fLbl.setTextColor(Tools.textColor(this));
        root.addView(fLbl);
        favBox = new LinearLayout(this);
        favBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(favBox);
        root.addView(spacer(18));

        Button plugins = pillButton(I18n.t("解析插件（ParserPlugin）"), false);
        plugins.setOnClickListener(v -> startActivity(new Intent(NetDiskActivity.this, ParserPluginActivity.class)));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        root.addView(plugins, pl);
        TextView pluginHint = new TextView(this);
        pluginHint.setText("解析插件可扩展第三方解析源；不需要时保持关闭。");
        pluginHint.setTextSize(10);
        pluginHint.setTextColor(Tools.subTextColor(this));
        pluginHint.setPadding(dp(2), dp(6), dp(2), 0);
        root.addView(pluginHint);

        setContentView(sv);
        renderAccounts();
        refreshLists();
    }

    private void renderAccounts() {
        if (accountBox == null || accountStatus == null) return;
        accountBox.removeAllViews();
        String[][] platforms = new String[][]{
                {"quark", I18n.t("夸克")}, {"uc", "UC"}, {"pan123", "123"},
                {"baidu", I18n.t("百度")}, {"pan115", "115"}, {"xunlei", I18n.t("迅雷")},
                {"guangya", I18n.t("光鸭")}, {"c139", "139"}, {"lanzou", I18n.t("蓝奏")},
                {"ilanzou", I18n.t("蓝奏优享")}, {"feijipan", I18n.t("小飞机")}, {"ctfile", I18n.t("城通")}
        };
        int logged = 0;
        for (String[] p : platforms) if (AccountStore.get(this).has(p[0])) logged++;
        accountStatus.setText("已登录 " + logged + I18n.t(" / 12 个平台") + (logged == 0 ? I18n.t(" · 先登录再解析大文件") : I18n.t(" · 主号会自动用于取链")));

        LinearLayout row = null;
        for (int i = 0; i < platforms.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dp(7);
                accountBox.addView(row, rlp);
            }
            final String id = platforms[i][0];
            final boolean has = AccountStore.get(this).has(id);
            Button chip = new Button(this);
            chip.setText(platforms[i][1] + (has ? "  ✓" : I18n.t("  登录")));
            chip.setAllCaps(false);
            chip.setTextSize(11);
            chip.setMinHeight(0);
            chip.setMinWidth(0);
            chip.setPadding(dp(4), 0, dp(4), 0);
            chip.setTextColor(has ? Color.WHITE : Tools.textColor(this));
            chip.setBackground(Tools.pillButton(this, 34, has));
            chip.setOnClickListener(v -> {
                if (has) {
                    startActivity(new Intent(NetDiskActivity.this, AccountCenterActivity.class));
                } else {
                    Intent it = new Intent(NetDiskActivity.this, AccountLoginActivity.class);
                    it.putExtra(AccountLoginActivity.EXTRA_PLATFORM, id);
                    startActivity(it);
                }
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            cp.setMarginEnd(dp(6));
            row.addView(chip, cp);
        }
    }

    private void parse() {
        String text = input.getText().toString().trim();
        if (TextUtils.isEmpty(text)) {
            P0.action(I18n.t("网盘解析"), I18n.t("解析被拒"), I18n.t("输入为空"));
            Toast.makeText(this, I18n.t("请先粘贴链接"), Toast.LENGTH_SHORT).show();
            return;
        }
        String url = DouyinParser.extractUrl(text);
        if (url == null) url = extractUrl(text);
        if (url == null) {
            P0.action(I18n.t("网盘解析"), I18n.t("解析被拒"), "未识别到链接");
            Toast.makeText(this, I18n.t("未识别到链接"), Toast.LENGTH_SHORT).show();
            return;
        }
        String platform = detectPlatform(url);
        P0.statePut(this, I18n.t("网盘解析"), "last_text", text);
        P0.action(I18n.t("网盘解析"), I18n.t("解析"), platform + " · " + url);
        saveHistory(url);
        if (url.startsWith("magnet:") || url.startsWith("thunder://")) {
            showMagnet(platform, url);
            return;
        }
        if (isDirectFile(url)) {
            downloadDirect(platform, url);
            return;
        }
        if (MediaParser.isMediaUrl(url)) {
            parseDouyin(url);
            return;
        }
        if (isVideoLink(url)) {
            doVideoParse(platform, url);
            return;
        }
        if (I18n.t("蓝奏云").equals(platform)) {
            resolveLanzou(url, findPwd(text));
            return;
        }
        String key = NetDiskResolver.detect(url);
        if (key.length() > 0) {
            resolveNetDisk(platform, url, findPwd(text));
            return;
        }
        // 其他网盘分享页：在应用内打开并接管下载
        openInApp(platform, url);
    }

    /** 本身就是一个文件直链 */
    private boolean isDirectFile(String url) {
        String p = url.split("\\?")[0].toLowerCase(java.util.Locale.US);
        String[] exts = {".zip", ".rar", ".7z", ".tar", ".gz", ".apk", ".mp4", ".mkv", ".avi",
                ".mp3", ".flac", ".m4a", ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt",
                ".jpg", ".jpeg", ".png", ".gif", ".webp", ".txt", ".iso", ".exe", ".ipa"};
        for (String e : exts) if (p.endsWith(e)) return true;
        return false;
    }

    /** 直链：内置下载器直接下到 IK工具箱 */
    private void downloadDirect(String platform, String url) {
        downloadDirect(platform, url, null);
    }

    private void downloadDirect(String platform, String url, String referer) {
        NetDiskResolver.Item it = new NetDiskResolver.Item();
        String fname = I18n.t("直链文件");
        try {
            String path = url.split("\\?")[0];
            String tail = path.substring(path.lastIndexOf('/') + 1);
            if (tail.length() > 0) fname = URLDecoder.decode(tail, "UTF-8");
        } catch (Throwable ignored) {}
        it.name = fname;
        it.displayName = fname;
        it.directUrl = url;
        it.referer = referer;
        startGlassDownload(it, platform, url, "");
    }

    /** 批量下载：不切换结果页，直接把选中文件丢进下载队列。 */
    private void enqueueSilent(String platformHint, NetDiskResolver.Item item,
                               String shareUrl, String sharePwd) {
        if (item == null || item.directUrl == null || item.directUrl.isEmpty()) return;
        DownloadSource src = new DownloadSource();
        src.url = item.directUrl;
        src.fileName = item.displayName == null || item.displayName.length() == 0 ? item.name : item.displayName;
        src.referer = item.referer == null ? "" : item.referer;
        src.cookie = item.cookie == null ? "" : item.cookie;
        src.size = item.size;
        src.cleanupId = item.cleanupId == null ? "" : item.cleanupId;
        src.sourceAccountId = item.sourceAccountId == null ? "" : item.sourceAccountId;
        src.refreshRef = item.refreshRef == null ? "" : item.refreshRef;
        String platformKey = "";
        try { platformKey = NetDiskResolver.detect(shareUrl); } catch (Throwable ignored) {}
        if (platformKey.isEmpty()) {
            try { platformKey = NetDiskResolver.detect(item.directUrl); } catch (Throwable ignored) {}
        }
        if (src.refreshRef.length() == 0 && shareUrl != null && shareUrl.startsWith("http")) {
            try {
                JSONObject ref = new JSONObject();
                ref.put("platform", platformKey);
                ref.put("url", shareUrl);
                ref.put("pwd", sharePwd == null ? "" : sharePwd);
                src.refreshRef = ref.toString();
            } catch (Throwable ignored) {}
        }
        PanDownloader.start(this, src, platformKey, null);
    }

    /** 液态玻璃下载卡：进度、速度、完成/失败都在同一条卡里 */
    private void startGlassDownload(final NetDiskResolver.Item item) {
        startGlassDownload(item, "", "", "");
    }

    private void startGlassDownload(final NetDiskResolver.Item item, String platformHint,
                                    final String shareUrl, final String sharePwd) {
        resultBox.removeAllViews();
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 10);

        TextView head = new TextView(this);
        head.setText("正在下载");
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);

        final TextView name = new TextView(this);
        name.setText(item.displayName == null || item.displayName.length() == 0 ? I18n.t("文件") : item.displayName);
        name.setTextSize(13);
        name.setTextColor(Tools.textColor(this));
        name.setPadding(0, dp(7), 0, dp(3));
        name.setMaxLines(2);
        card.addView(name);

        final TextView status = new TextView(this);
        status.setText("连接中…");
        status.setTextSize(11);
        status.setTextColor(Tools.subTextColor(this));
        status.setPadding(0, dp(2), 0, dp(8));
        card.addView(status);

        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        try { bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Tools.accentColor(this))); } catch (Throwable ignored) {}
        card.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(8)));

        final TextView speed = new TextView(this);
        speed.setText("0.0 MB/s · 阶梯提速中");
        speed.setTextSize(11);
        speed.setTextColor(Tools.subTextColor(this));
        speed.setPadding(0, dp(8), 0, 0);
        card.addView(speed);

        final Button pause = pillButton(I18n.t("暂停"), false);
        pause.setVisibility(View.GONE);
        final Button cancel = pillButton(I18n.t("取消"), false);
        cancel.setVisibility(View.GONE);
        final LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        actionRow.addView(pause, plp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        clp.leftMargin = dp(8);
        actionRow.addView(cancel, clp);
        card.addView(actionRow);

        final Button again = pillButton(I18n.t("返回解析"), false);
        again.setVisibility(View.GONE);
        again.setOnClickListener(v -> {
            Intent it = new Intent(NetDiskActivity.this, NetDiskActivity.class);
            startActivity(it);
        });
        card.addView(again, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40)));

        resultBox.addView(card);

        if (item.cookie != null && item.cookie.length() > 0 && item.directUrl != null) {
            try { CookieManager.getInstance().setCookie(item.directUrl, item.cookie); } catch (Throwable ignored) {}
        }

        DownloadSource src = new DownloadSource();
        src.url = item.directUrl;
        src.fileName = item.displayName == null || item.displayName.length() == 0 ? item.name : item.displayName;
        src.referer = item.referer == null ? "" : item.referer;
        src.cookie = item.cookie == null ? "" : item.cookie;
        src.size = item.size;
        src.cleanupId = item.cleanupId == null ? "" : item.cleanupId;
        src.sourceAccountId = item.sourceAccountId == null ? "" : item.sourceAccountId;
        src.refreshRef = item.refreshRef == null ? "" : item.refreshRef;
        String platformKey = "";
        try { platformKey = NetDiskResolver.detect(shareUrl); } catch (Throwable ignored) {}
        if (platformKey.isEmpty()) {
            try { platformKey = NetDiskResolver.detect(item.directUrl); } catch (Throwable ignored) {}
        }
        if (src.refreshRef.length() == 0 && shareUrl != null && shareUrl.startsWith("http")) {
            try {
                JSONObject ref = new JSONObject();
                ref.put("platform", platformKey);
                ref.put("url", shareUrl);
                ref.put("pwd", sharePwd == null ? "" : sharePwd);
                src.refreshRef = ref.toString();
            } catch (Throwable ignored) {}
        }
        final PanDownloader.Handle[] handle = new PanDownloader.Handle[1];
        final boolean[] paused = {false};
        handle[0] = PanDownloader.start(this, src, platformKey, new PanDownloader.Listener() {
            @Override public void onStart(String n, long total) {
                name.setText(n);
                if (total > 0) status.setText("共 " + NetDiskResolver.formatSize(total));
                pause.setVisibility(View.VISIBLE);
                cancel.setVisibility(View.VISIBLE);
                pause.setText("暂停");
            }
            @Override public void onProgress(String n, int percent, long done, long total) {
                if (percent >= 0) bar.setProgress(percent);
                status.setText(NetDiskResolver.formatSize(done) + " / " + NetDiskResolver.formatSize(total));
            }
            @Override public void onSpeed(double mbps, int conns, int target) {
                String conn = target > 1 ? (conns + "/" + target + I18n.t(" 连接")) : "单连接";
                speed.setText(String.format(java.util.Locale.US, "%.1f MB/s · %s", mbps, conn));
            }
            @Override public void onState(String state) {
                paused[0] = I18n.t("已暂停").equals(state);
                pause.setText(paused[0] ? I18n.t("继续") : I18n.t("暂停"));
                status.setText(state);
            }
            @Override public void onDone(java.io.File file) {
                pause.setVisibility(View.GONE);
                cancel.setVisibility(View.GONE);
                head.setText("下载完成");
                head.setTextColor(Color.rgb(0, 170, 90));
                bar.setProgress(100);
                status.setText("已保存到 IK工具箱：" + file.getAbsolutePath());
                speed.setText("文件已落盘，可直接在文件管理里打开");
                again.setVisibility(View.VISIBLE);
            }
            @Override public void onError(String msg) {
                pause.setVisibility(View.GONE);
                cancel.setVisibility(View.GONE);
                head.setText("下载失败");
                head.setTextColor(Color.rgb(210, 60, 60));
                status.setText(msg == null ? I18n.t("未知错误") : msg);
                speed.setText("可点“返回解析”重新尝试，或改用应用内页面下载");
                again.setVisibility(View.VISIBLE);
            }
        });
        pause.setOnClickListener(v -> {
            if (handle[0] == null) return;
            if (paused[0]) {
                handle[0].resume();
                paused[0] = false;
                pause.setText("暂停");
                status.setText("继续下载…");
            } else {
                handle[0].pause();
                paused[0] = true;
                pause.setText("继续");
                status.setText("已暂停，可切后台或锁屏");
            }
        });
        cancel.setOnClickListener(v -> {
            if (handle[0] != null) handle[0].cancel();
            pause.setVisibility(View.GONE);
            cancel.setVisibility(View.GONE);
            head.setText("已取消");
            status.setText("已删除未完成分片");
            again.setVisibility(View.VISIBLE);
        });
    }

    /** 网盘多平台解析：蓝奏 / 蓝奏优享 / 夸克 / UC / 123 / 百度 / 115 / 迅雷 / 光鸭 / 139 / 城通 / 小飞机 / GitHub */
    private void resolveNetDisk(final String platform, final String url, final String pwd) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 10);

        TextView head = new TextView(this);
        head.setText("正在解析 " + platform);
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);

        TextView tip = new TextView(this);
        tip.setText("正在读取分享目录并获取直链，文件较大时需要多等几秒。");
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(8), 0, dp(10));
        card.addView(tip);

        ProgressBar bar = new ProgressBar(this);
        try { bar.getIndeterminateDrawable().setTint(Tools.accentColor(this)); } catch (Throwable ignored) {}
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(28), dp(28));
        bp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(bar, bp);
        resultBox.addView(card);

        String accountKey = "";
        try { accountKey = NetDiskResolver.detect(url); } catch (Throwable ignored) {}
        String storedCookie = accountKey.length() == 0 ? "" : AccountStore.get(this).cookieFor(accountKey);
        String storedToken = accountKey.length() == 0 ? "" : AccountStore.get(this).tokenFor(accountKey);
        NetDiskResolver.setSeedToken(storedToken);
        final String seedCookie = storedCookie.length() > 0 ? storedCookie : cookieFor(url);
        new Thread(() -> {
            NetDiskResolver.Result r = null;
            try {
                NetDiskResolver.setSeedCookie(seedCookie);
                r = NetDiskResolver.resolve(url, pwd);
            } catch (Throwable t) {
                P0.fail(I18n.t("网盘解析"), I18n.t("解析异常 ") + platform, t);
            }
            final NetDiskResolver.Result fr = r;
            runOnUiThread(() -> {
                if (destroyed) return;
                if (fr == null) {
                    resultBox.removeAllViews();
                    Toast.makeText(this, I18n.t("解析失败：接口异常，可换网络或稍后重试"),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                showNetDiskResult(platform, fr);
            });
        }).start();
    }

    private String cookieFor(String url) {
        try {
            String u = url == null ? "" : url.toLowerCase(java.util.Locale.US);
            String host = null;
            if (u.contains("quark.cn")) host = "https://pan.quark.cn";
            else if (u.contains("uc.cn")) host = "https://drive.uc.cn";
            else if (u.contains("123pan") || u.contains("123865")) {
                String a = CookieManager.getInstance().getCookie("https://www.123pan.com");
                String b = CookieManager.getInstance().getCookie("https://yun.123pan.cn");
                String c = CookieManager.getInstance().getCookie("https://www.123865.com");
                StringBuilder sb = new StringBuilder();
                for (String x : new String[]{a, b, c}) {
                    if (x != null && x.length() > 0) {
                        if (sb.length() > 0) sb.append("; ");
                        sb.append(x);
                    }
                }
                return sb.toString();
            }
            else if (u.contains("feijipan")) host = "https://www.feijipan.com";
            else if (u.contains("ctfile")) host = "https://www.ctfile.com";
            else if (u.contains("ilanzou")) host = "https://www.ilanzou.com";
            else if (u.contains("lanzou")) host = "https://pc.woozooo.com";
            else if (u.contains("github")) host = "https://github.com";
            return host == null ? "" : CookieManager.getInstance().getCookie(host);
        } catch (Throwable t) {
            return "";
        }
    }

    private void showNetDiskResult(final String platform, final NetDiskResolver.Result r) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 10);

        TextView head = new TextView(this);
        head.setText(r.title != null && r.title.length() > 0 ? r.title : (I18n.t("识别：") + platform));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);

        TextView sub = new TextView(this);
        String line = platform + " · " + (r.items.size() > 0 ? (r.items.size() + I18n.t(" 个文件")) : I18n.t("未读取到文件"));
        sub.setText(line);
        sub.setTextSize(11);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(5), 0, dp(8));
        card.addView(sub);
        P0.action(I18n.t("网盘解析"), I18n.t("结果"), platform + I18n.t(" · 文件 ") + r.items.size()
                + (r.error == null || r.error.isEmpty() ? I18n.t(" · 成功") : " · " + r.error));

        final TextView kernelChip = new TextView(this);
        final String[] kernel = {DownloadKernel.get(this)};
        kernelChip.setTextSize(11);
        kernelChip.setTextColor(Tools.accentColor(this));
        kernelChip.setText("下载内核：" + DownloadKernel.label(kernel[0]) + I18n.t(" · 点此切换（仅影响新任务）"));
        kernelChip.setPadding(0, 0, 0, dp(8));
        kernelChip.setOnClickListener(v -> {
            final String[] labels = {I18n.t("IK 分片（推荐）"), I18n.t("兼容单线程")};
            final String[] values = {DownloadKernel.IK, DownloadKernel.COMPAT};
            int checked = DownloadKernel.COMPAT.equals(kernel[0]) ? 1 : 0;
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("选择下载内核"))
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        kernel[0] = values[which];
                        DownloadKernel.set(this, kernel[0]);
                        kernelChip.setText("下载内核：" + DownloadKernel.label(kernel[0])
                                + I18n.t(" · 点此切换（仅影响新任务）"));
                        d.dismiss();
                    })
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
        });
        card.addView(kernelChip);

        final TextView connChip = new TextView(this);
        connChip.setTextSize(11);
        connChip.setTextColor(Tools.accentColor(this));
        final String connPlatform = platform;
        Runnable refreshConnChip = () -> {
            int selected = DownloadTuning.getConnections(this);
            int effective = DownloadTuning.effectiveMax(this, connPlatform);
            String extra = effective < selected ? I18n.t("（平台上限 ") + effective + "）" : "";
            connChip.setText("连接：" + selected + I18n.t(" 条 · 点此调整") + extra + I18n.t("（仅影响新任务）"));
        };
        refreshConnChip.run();
        connChip.setPadding(0, 0, 0, dp(8));
        connChip.setOnClickListener(v -> {
            final int[] values = {8, 16, 32};
            String[] labels = {I18n.t("8 条（保守）"), I18n.t("16 条（推荐）"), I18n.t("32 条（激进，按平台封顶）")};
            int checked = 1;
            int current = DownloadTuning.getConnections(this);
            for (int i = 0; i < values.length; i++) if (values[i] == current) checked = i;
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("下载连接数"))
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        DownloadTuning.setConnections(this, values[which]);
                        refreshConnChip.run();
                        d.dismiss();
                    })
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
        });
        card.addView(connChip);

        if (r.error != null && r.error.length() > 0) {
            TextView err = new TextView(this);
            err.setText("没解析成功：" + r.error);
            err.setTextSize(12);
            err.setTextColor(Color.rgb(205, 65, 65));
            err.setPadding(0, dp(4), 0, dp(10));
            card.addView(err);
        } else if (r.note != null && r.note.length() > 0) {
            TextView note = new TextView(this);
            note.setText(r.note);
            note.setTextSize(11);
            note.setTextColor(Tools.subTextColor(this));
            note.setPadding(0, 0, 0, dp(8));
            card.addView(note);
        }

        String lowAll = ((r.error == null ? "" : r.error) + " " + (r.note == null ? "" : r.note))
                .toLowerCase(java.util.Locale.US);
        boolean needBrowser = r.needsLogin
                || lowAll.contains(I18n.t("登录")) || lowAll.contains(I18n.t("会员")) || lowAll.contains("login")
                || lowAll.contains(I18n.t("验证")) || lowAll.contains("captcha");
        for (NetDiskResolver.Item x : r.items) {
            String e = x.error == null ? "" : x.error.toLowerCase(java.util.Locale.US);
            if (e.contains(I18n.t("登录")) || e.contains(I18n.t("会员")) || e.contains("login")
                    || e.contains(I18n.t("验证")) || e.contains("captcha")) { needBrowser = true; break; }
        }

        // 文件行（勾选后可批量入队）
        final List<NetDiskResolver.Item> selectable = new ArrayList<>();
        final List<CheckBox> selectableBoxes = new ArrayList<>();
        final Button batchBtn = pillButton(I18n.t("下载选中（0）"), false);
        final Runnable[] refreshBatch = new Runnable[1];
        refreshBatch[0] = () -> {
            int n = 0;
            for (NetDiskResolver.Item x : selectable) if (x.selected) n++;
            batchBtn.setText("下载选中（" + n + "）");
            batchBtn.setEnabled(n > 0);
        };
        for (int i = 0; i < r.items.size(); i++) {
            final NetDiskResolver.Item it = r.items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            final boolean canSelect = !it.dir && it.directUrl != null && it.directUrl.length() > 0;
            CheckBox cb = new CheckBox(this);
            cb.setEnabled(canSelect);
            cb.setChecked(canSelect && it.selected);
            cb.setOnCheckedChangeListener((b, checked) -> {
                it.selected = checked;
                refreshBatch[0].run();
            });
            row.addView(cb, new LinearLayout.LayoutParams(dp(34), dp(38)));
            if (canSelect) {
                selectable.add(it);
                selectableBoxes.add(cb);
            }

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView nm = new TextView(this);
            nm.setText((it.dir ? "📁 " : "📄 ") + it.displayName);
            nm.setTextSize(12);
            nm.setTextColor(Tools.textColor(this));
            nm.setMaxLines(2);
            left.addView(nm);

            TextView meta = new TextView(this);
            String m = it.dir ? I18n.t("文件夹") : NetDiskResolver.formatSize(it.size);
            if (it.error != null && it.error.length() > 0) m = it.error;
            meta.setText(m);
            meta.setTextSize(10);
            meta.setTextColor(it.error != null && it.error.length() > 0
                    ? Color.rgb(205, 65, 65) : Tools.subTextColor(this));
            meta.setMaxLines(2);
            left.addView(meta);
            row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            final boolean itemBrowser = needBrowser
                    || (it.error != null && (it.error.contains(I18n.t("登录")) || it.error.contains(I18n.t("会员"))
                    || it.error.contains(I18n.t("验证")) || it.error.contains("captcha")));
            final String pkey = NetDiskResolver.detect(r.sourceUrl);
            final boolean canTransfer = !it.dir && (it.directUrl == null || it.directUrl.length() == 0)
                    && AccountTransfer.supports(pkey) && AccountStore.get(this).has(pkey);
            Button act = pillButton(it.dir ? I18n.t("打开页面") : (it.directUrl.length() > 0 ? I18n.t("下载")
                            : (canTransfer ? I18n.t("转存下载") : (itemBrowser ? I18n.t("浏览器下载") : I18n.t("页面下载")))),
                    it.directUrl.length() > 0 || canTransfer);
            act.setOnClickListener(v -> {
                if (it.directUrl != null && it.directUrl.length() > 0) {
                    startGlassDownload(it, r.platform, r.sourceUrl, r.pwd);
                } else if (canTransfer) {
                    transferAndDownload(pkey, r, it);
                } else if (itemBrowser) {
                    openInApp(platform, r.sourceUrl);
                } else {
                    Intent i2 = new Intent(NetDiskActivity.this, NetDiskWebActivity.class);
                    i2.putExtra(NetDiskWebActivity.EXTRA_URL, r.sourceUrl);
                    startActivity(i2);
                }
            });
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(86), dp(38));
            ap.setMarginStart(dp(8));
            row.addView(act, ap);
            card.addView(row);

            if (i < r.items.size() - 1) {
                View div = new View(this);
                div.setBackgroundColor(Color.argb(28, 128, 128, 128));
                card.addView(div, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
            }
        }

        card.addView(spacer(12));
        if (!selectable.isEmpty()) {
            CheckBox all = new CheckBox(this);
            all.setText("全选可下载文件");
            all.setTextSize(11);
            all.setTextColor(Tools.subTextColor(this));
            all.setOnCheckedChangeListener((b, checked) -> {
                for (int i = 0; i < selectable.size(); i++) {
                    selectable.get(i).selected = checked;
                    selectableBoxes.get(i).setChecked(checked);
                }
                refreshBatch[0].run();
            });
            card.addView(all);
            batchBtn.setOnClickListener(v -> {
                int n = 0;
                for (NetDiskResolver.Item x : selectable) {
                    if (!x.selected) continue;
                    if (n >= 8) break;
                    enqueueSilent(platform, x, r.sourceUrl, r.pwd);
                    n++;
                }
                Toast.makeText(this, n == 0 ? I18n.t("先勾选文件") : ("已加入 " + n + I18n.t(" 个下载任务")),
                        Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
            blp.topMargin = dp(6);
            card.addView(batchBtn, blp);
            refreshBatch[0].run();
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button open = pillButton(I18n.t("应用内打开"), false);
        open.setOnClickListener(v -> openInApp(platform, r.sourceUrl));
        actions.addView(open, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button copy = pillButton(I18n.t("复制原链接"), false);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("url", r.sourceUrl));
            Toast.makeText(this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        cp.setMarginStart(dp(8));
        actions.addView(copy, cp);

        Button retry = pillButton(I18n.t("重试"), true);
        retry.setOnClickListener(v -> resolveNetDisk(platform, r.sourceUrl, r.pwd));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        rp.setMarginStart(dp(8));
        actions.addView(retry, rp);

        if (needBrowser && r.items.size() > 0) {
            Button login = pillButton(I18n.t("应用内登录"), true);
            login.setOnClickListener(v -> openInApp(platform, r.sourceUrl));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.setMarginStart(dp(8));
            actions.addView(login, lp);
        }

        card.addView(actions);
        resultBox.addView(card);
    }

    /** 大文件 / 登录限制：用已登录账号转存到临时目录，再从自己的网盘取链。 */
    private void transferAndDownload(final String platformKey, final NetDiskResolver.Result r,
                                     final NetDiskResolver.Item item) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(I18n.t("正在转存到临时目录并取链…"));
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            try {
                DownloadSource src = AccountTransfer.transfer(this, platformKey, "", r, item);
                runOnUiThread(() -> {
                    if (destroyed) return;
                    pd.dismiss();
                    NetDiskResolver.Item it = new NetDiskResolver.Item();
                    it.name = src.fileName;
                    it.displayName = src.fileName;
                    it.size = src.size;
                    it.directUrl = src.url;
                    it.referer = src.referer;
                    it.cookie = src.cookie;
                    it.cleanupId = src.cleanupId;
                    it.sourceAccountId = src.sourceAccountId;
                    it.refreshRef = src.refreshRef;
                    startGlassDownload(it, r.platform, r.sourceUrl, r.pwd);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    pd.dismiss();
                    Toast.makeText(this, I18n.t("转存失败：") + (e.getMessage() == null ? I18n.t("未知错误") : e.getMessage()),
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "ik-netdisk-transfer").start();
    }

    /** 需要登录 / 会员 / 验证码的平台，完整版直接交给系统浏览器 */
    private void openExternal(String url) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("没有可用的浏览器，已复制链接"), Toast.LENGTH_LONG).show();
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("url", url));
        }
    }

    /** 从粘贴文本里找提取码 */
    private String findPwd(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:提取码|密码|pwd|passwd)\\s*[：:=]?\\s*([a-zA-Z0-9]{4,6})",
                        java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** 蓝奏云免登录直解；失败则回退到应用内页面下载 */
    private void resolveLanzou(final String shareUrl, final String pwd) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        TextView head = new TextView(this);
        head.setText(I18n.t("正在解析 蓝奏云"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);
        ProgressBar bar = new ProgressBar(this);
        try { bar.getIndeterminateDrawable().setTint(Tools.accentColor(this)); } catch (Throwable ignored) {}
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(28), dp(28));
        bp.gravity = Gravity.CENTER_HORIZONTAL;
        bp.topMargin = dp(10);
        card.addView(bar, bp);
        resultBox.addView(card);

        new Thread(() -> {
            String[] err = new String[1];
            String direct = LanzouResolver.resolve(shareUrl, pwd, err);
            runOnUiThread(() -> {
                if (destroyed) return;
                if (direct != null && direct.length() > 0) {
                    NetDiskResolver.Result r = new NetDiskResolver.Result();
                    r.platform = I18n.t("蓝奏云");
                    r.sourceUrl = shareUrl;
                    r.pwd = pwd == null ? "" : pwd;
                    NetDiskResolver.Item it = new NetDiskResolver.Item();
                    it.name = I18n.t("蓝奏云文件");
                    it.displayName = I18n.t("蓝奏云文件（直链已解析）");
                    it.directUrl = direct;
                    it.referer = shareUrl;
                    r.items.add(it);
                    showNetDiskResult(I18n.t("蓝奏云"), r);
                } else {
                    Toast.makeText(this, I18n.t("直链解析没成功（") + (err[0] == null ? I18n.t("页面结构变化") : err[0])
                            + I18n.t("），改用应用内下载"), Toast.LENGTH_LONG).show();
                    openInApp(I18n.t("蓝奏云"), shareUrl);
                }
            });
        }).start();
    }

    /** 应用内打开分享页，下载由本应用接管 */
    private void openInApp(String platform, String url) {
        showResult(platform, url, null);
    }

    /** 磁力/迅雷：无内置 BT 引擎，明确说明而不是假装能下 */
    private void showMagnet(String platform, String url) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));

        TextView p = new TextView(this);
        p.setText("识别：" + platform);
        p.setTextSize(15);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextColor(Tools.accentColor(this));
        card.addView(p);

        TextView tip = new TextView(this);
        tip.setText(I18n.t("内置下载器不支持 BT/磁力（需要 P2P 引擎），磁力链接请复制后用专门客户端打开。\n直链下载 4 条起步，按速度自动加到设定值；遇到 429/503 会自动降速，恢复后回升；小于 1MB 的文件不分片。"));
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(8), 0, dp(8));
        card.addView(tip);

        Button copyBtn = pillButton(I18n.t("复制链接"), true);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("url", url));
            Toast.makeText(this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
        });
        card.addView(copyBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)));
        resultBox.addView(card);
    }

    private boolean isVideoLink(String url) {
        String u = url.toLowerCase(java.util.Locale.US);
        return u.contains("douyin.com") || u.contains("iesdouyin.com") || u.contains("tiktok.com")
                || u.contains("bilibili.com") || u.contains("b23.tv")
                || u.contains("kuaishou.com") || u.contains("chenzhongtech.com")
                || u.contains("xiaohongshu.com") || u.contains("xhslink.com");
    }

    // ================= 抖音无水印（本机解析，不走第三方接口） =================

    private void parseDouyin(final String url) {
        if (douyinBusy) {
            Toast.makeText(this, I18n.t("正在解析，请稍等"), Toast.LENGTH_SHORT).show();
            return;
        }
        douyinBusy = true;
        showDouyinLoading(MediaParser.platformOf(url));
        new Thread(() -> {
            MediaParser.Result r = null;
            String err = null;
            try {
                r = MediaParser.parse(url);
            } catch (Throwable t) {
                err = t.getMessage() == null ? I18n.t("解析失败") : t.getMessage();
            }
            final MediaParser.Result fr = r;
            final String fe = err;
            runOnUiThread(() -> {
                if (destroyed) return;
                if (fr != null) {
                    douyinBusy = false;
                    showDouyinResult(fr, url);
                } else if (I18n.t("抖音").equals(MediaParser.platformOf(url))) {
                    // HTTP 分享页没拿到数据时，用隐藏 WebView 执行页面脚本并钩住详情 XHR。
                    startDouyinWebFallback(url, fe);
                } else {
                    douyinBusy = false;
                    showDouyinError(fe, url);
                }
            });
        }, "media-parse").start();
    }

    private void startDouyinWebFallback(final String url, final String firstError) {
        DouyinWebViewParser.parse(this, url, new DouyinWebViewParser.Callback() {
            @Override public void onResult(MediaParser.Result r) {
                douyinBusy = false;
                if (destroyed) return;
                if (r != null) showDouyinResult(r, url);
                else showDouyinError(firstError, url);
            }

            @Override public void onError(String message) {
                douyinBusy = false;
                if (destroyed) return;
                showDouyinError(message == null || message.length() == 0 ? firstError : message, url);
            }
        });
    }

    private void showDouyinLoading(String platform) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));

        TextView head = new TextView(this);
        head.setText((platform == null || platform.length() == 0 ? I18n.t("媒体") : platform) + I18n.t(" · 本机解析"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Tools.accentColor(this));
        card.addView(head);

        TextView tip = new TextView(this);
        tip.setText(I18n.t("正在展开分享短链、读取作品数据和播放地址…\n链接与 Cookie 只在本机请求，不经过第三方解析站。"));
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(8), 0, dp(10));
        card.addView(tip);

        ProgressBar bar = new ProgressBar(this);
        card.addView(bar, new LinearLayout.LayoutParams(dp(36), dp(36)));
        resultBox.addView(card);
    }

    private void showDouyinError(String message, final String url) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));

        TextView head = new TextView(this);
        head.setText(MediaParser.platformOf(url) + I18n.t("解析失败"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Color.rgb(239, 68, 68));
        card.addView(head);

        TextView msg = new TextView(this);
        msg.setText(message == null || message.length() == 0 ? I18n.t("没有拿到作品数据") : message);
        msg.setTextSize(12);
        msg.setTextColor(Tools.subTextColor(this));
        msg.setPadding(0, dp(8), 0, dp(10));
        card.addView(msg);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button retry = pillButton(I18n.t("重试"), true);
        retry.setOnClickListener(v -> parseDouyin(url));
        row.addView(retry, new LinearLayout.LayoutParams(0, dp(42), 1f));
        Button open = pillButton(I18n.t("应用内打开"), false);
        open.setOnClickListener(v -> openInApp(MediaParser.platformOf(url), url));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp.setMarginStart(dp(8));
        row.addView(open, lp);
        card.addView(row);
        resultBox.addView(card);
    }

    private void showDouyinResult(final MediaParser.Result r, final String sourceUrl) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));
        Tools.setElevation(card, 8);

        TextView head = new TextView(this);
        head.setText(r.platform + (r.isNote() ? I18n.t("图文 · 本机解析") : I18n.t("视频 · 本机解析")));
        head.setTextSize(14);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Color.rgb(5, 150, 105));
        card.addView(head);

        TextView title = new TextView(this);
        title.setText(r.displayTitle());
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setPadding(0, dp(7), 0, 0);
        title.setMaxLines(3);
        card.addView(title);

        if (r.author != null && r.author.trim().length() > 0) {
            TextView author = new TextView(this);
            author.setText("@" + r.author);
            author.setTextSize(12);
            author.setTextColor(Tools.subTextColor(this));
            author.setPadding(0, dp(4), 0, 0);
            card.addView(author);
        }

        if (r.cover != null && r.cover.length() > 0) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            android.graphics.drawable.Drawable bg = Tools.liquidGlassCard(this, 14);
            iv.setBackground(bg);
            iv.setClipToOutline(true);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(190));
            ip.topMargin = dp(12);
            card.addView(iv, ip);
            loadDouyinCover(iv, r.cover, r);
        }

        TextView kind = new TextView(this);
        if (r.isNote()) {
            kind.setText("图文作品 · " + r.images.size() + I18n.t(" 张原图 · 单张/打包都可保存")
                    + (r.hasMotion ? I18n.t(" · 含动图") : ""));
        } else if (!isEmpty(r.audioUrl)) {
            kind.setText("DASH 音视频已就绪 · 下载后自动合轨为 MP4");
        } else if (r.videoUrl.toLowerCase(java.util.Locale.US).contains(".m3u8")) {
            kind.setText("HLS 视频 · 下载后保存为 TS");
        } else {
            kind.setText("视频直链已就绪 · 保存为 MP4");
        }
        kind.setTextSize(12);
        kind.setTextColor(Tools.subTextColor(this));
        kind.setPadding(0, dp(10), 0, dp(10));
        card.addView(kind);

        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        bar.setVisibility(View.GONE);
        card.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(8)));

        final TextView status = new TextView(this);
        status.setTextSize(11);
        status.setTextColor(Tools.subTextColor(this));
        status.setVisibility(View.GONE);
        status.setPadding(0, dp(6), 0, 0);
        card.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, 0);

        if (r.isNote()) {
            Button all = pillButton(I18n.t("保存全部图片（") + r.images.size() + I18n.t(" 张）"), true);
            all.setOnClickListener(v -> startDouyinDownload(r, false, false, bar, status));
            row.addView(all, new LinearLayout.LayoutParams(0, dp(42), 1f));

            Button zip = pillButton(I18n.t("打包 ZIP"), false);
            zip.setOnClickListener(v -> startDouyinDownload(r, false, true, bar, status));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            lp.setMarginStart(dp(8));
            row.addView(zip, lp);
        } else {
            Button video = pillButton(I18n.t("下载无水印视频"), true);
            video.setOnClickListener(v -> startDouyinDownload(r, true, false, bar, status));
            row.addView(video, new LinearLayout.LayoutParams(0, dp(42), 1f));

            Button copy = pillButton(I18n.t("复制直链"), false);
            copy.setOnClickListener(v -> copyText(r.videoUrl, I18n.t("直链已复制")));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            lp.setMarginStart(dp(8));
            row.addView(copy, lp);
        }
        card.addView(row);

        if (r.hasMotion) {
            LinearLayout motionRow = new LinearLayout(this);
            motionRow.setOrientation(LinearLayout.HORIZONTAL);
            motionRow.setPadding(0, dp(8), 0, 0);
            Button motion = pillButton(I18n.t("保存动图视频"), true);
            motion.setOnClickListener(v -> startMotionDownload(r, bar, status));
            motionRow.addView(motion, new LinearLayout.LayoutParams(0, dp(40), 1f));
            card.addView(motionRow);
        }

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(8), 0, 0);

        Button copyPage = pillButton(I18n.t("复制作品链接"), false);
        copyPage.setOnClickListener(v -> copyText(sourceUrl, I18n.t("作品链接已复制")));
        row2.addView(copyPage, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button fav = pillButton(I18n.t("收藏"), false);
        fav.setOnClickListener(v -> {
            saveFav(sourceUrl);
            refreshLists();
            Toast.makeText(this, I18n.t("已收藏"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        fp.setMarginStart(dp(8));
        row2.addView(fav, fp);
        card.addView(row2);

        resultBox.addView(card);
    }

    private void startDouyinDownload(final MediaParser.Result r, final boolean video,
                                     final boolean zip, final ProgressBar bar,
                                     final TextView status) {
        MediaDownloader.Listener l = beginMediaTask(bar, status);
        if (l == null) return;
        if (video) MediaDownloader.downloadVideo(this, r, l);
        else if (zip) MediaDownloader.downloadZip(this, r, l);
        else MediaDownloader.downloadImages(this, r, l);
    }

    private void startMotionDownload(final MediaParser.Result r, final ProgressBar bar,
                                     final TextView status) {
        MediaDownloader.Listener l = beginMediaTask(bar, status);
        if (l == null) return;
        MediaDownloader.downloadMotion(this, r, l);
    }

    private MediaDownloader.Listener beginMediaTask(final ProgressBar bar, final TextView status) {
        if (douyinDownloading) {
            Toast.makeText(this, I18n.t("已有下载任务进行中"), Toast.LENGTH_SHORT).show();
            return null;
        }
        douyinDownloading = true;
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        status.setVisibility(View.VISIBLE);
        status.setText("准备保存…");
        return new MediaDownloader.Listener() {
            @Override public void onStart(String label) {
                if (destroyed) return;
                status.setText(label + I18n.t(" · 准备中…"));
            }
            @Override public void onProgress(int percent, String label) {
                if (destroyed) return;
                if (percent >= 0) bar.setProgress(Math.min(100, percent));
                status.setText(label + (percent >= 0 ? " · " + percent + "%" : ""));
            }
            @Override public void onDone(String message) {
                douyinDownloading = false;
                if (destroyed) return;
                bar.setVisibility(View.VISIBLE);
                bar.setProgress(100);
                status.setText("✅ " + message);
                Toast.makeText(NetDiskActivity.this, message, Toast.LENGTH_LONG).show();
            }
            @Override public void onError(String message) {
                douyinDownloading = false;
                if (destroyed) return;
                status.setText("❌ " + message);
                Toast.makeText(NetDiskActivity.this, I18n.t("保存失败：") + message, Toast.LENGTH_LONG).show();
            }
        };
    }

    private void loadDouyinCover(final ImageView iv, final String url, final MediaParser.Result r) {
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(25000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", r == null || r.userAgent == null
                        ? MediaParser.DESKTOP_UA : r.userAgent);
                c.setRequestProperty("Referer", r == null || r.referer == null
                        ? "https://www.douyin.com/" : r.referer);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                final Bitmap bm = BitmapFactory.decodeStream(c.getInputStream(), null, o);
                if (bm != null && !destroyed) runOnUiThread(() -> iv.setImageBitmap(bm));
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
            }
        }, "media-cover").start();
    }

    private void copyText(String text, String toast) {
        if (text == null || text.length() == 0) {
            Toast.makeText(this, I18n.t("没有可复制的内容"), Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("url", text));
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
    }

    private void doVideoParse(String platform, String url) {
        // 抖音走本机 DouyinParser；其他平台不再请求第三方解析站，直接在应用内打开分享页。
        showResult(platform, url, null);
    }

    private String extractUrl(String text) {
        String[] words = text.split("[\\s\\n]+");
        for (String w : words) {
            w = w.trim();
            if (w.startsWith("http://") || w.startsWith("https://") || w.startsWith("magnet:") || w.startsWith("thunder://")) return w;
        }
        if (text.startsWith("http") || text.startsWith("magnet:") || text.startsWith("thunder://")) return text;
        return null;
    }

    private String detectPlatform(String url) {
        String u = url.toLowerCase(java.util.Locale.US);
        if (u.contains("magnet:")) return I18n.t("磁力链接");
        if (u.contains("thunder://")) return I18n.t("迅雷链接");
        if (u.contains("douyin.com") || u.contains("iesdouyin.com")) return "抖音";
        if (u.contains("tiktok.com")) return "TikTok";
        if (u.contains("bilibili.com") || u.contains("b23.tv")) return "B站";
        if (u.contains("kuaishou.com") || u.contains("chenzhongtech.com")) return I18n.t("快手");
        if (u.contains("xiaohongshu.com") || u.contains("xhslink.com")) return I18n.t("小红书");
        if (u.contains("pan.baidu.com") || u.contains("yun.baidu.com")) return I18n.t("百度网盘");
        if (u.contains("alipan.com") || u.contains("aliyundrive.com")) return I18n.t("阿里云盘");
        if (u.contains("pan.quark.cn") || u.contains("quark.cn")) return I18n.t("夸克网盘");
        if (u.contains("drive.uc.cn") || u.contains("fast.uc.cn")) return I18n.t("UC 网盘");
        if (u.contains("115.com")) return I18n.t("115网盘");
        if (u.contains("ilanzou")) return I18n.t("蓝奏优享");
        if (u.contains("lanzou")) return I18n.t("蓝奏云");
        if (u.contains("xunlei.com") || u.contains("xlpan")) return I18n.t("迅雷网盘");
        if (u.contains("weiyun.com")) return I18n.t("微云");
        if (u.contains("123pan.com") || u.contains("123pan.cn") || u.contains("123865.com")
                || u.contains("123684.com") || u.contains("123912.com")) return I18n.t("123云盘");
        if (u.contains("feijipan.com") || u.contains("feijix.com")) return I18n.t("小飞机网盘");
        if (u.contains("ctfile.com") || u.contains("545c.com")) return I18n.t("城通网盘");
        if (u.contains("github.com") || u.contains("githubusercontent.com")) return "GitHub";
        return I18n.t("未知链接");
    }

    private void showResult(String platform, String url, String directLink) {
        resultBox.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));
        Tools.setElevation(card, 8);

        TextView p = new TextView(this);
        p.setText("识别：" + platform);
        p.setTextSize(15);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextColor(Tools.accentColor(this));
        card.addView(p);
        card.addView(spacer(8));

        if (directLink == null || directLink.isEmpty()) {
            TextView how = new TextView(this);
            how.setText("在应用内打开分享页，登录 / 填提取码后点页面里的下载按钮，文件会直接存进 IK工具箱，不跳浏览器。");
            how.setTextSize(11);
            how.setTextColor(Tools.subTextColor(this));
            how.setPadding(0, dp(6), 0, dp(6));
            card.addView(how);
        }

        TextView u = new TextView(this);
        u.setText(url);
        u.setTextSize(11);
        u.setTextColor(Tools.subTextColor(this));
        u.setMaxLines(3);
        card.addView(u);

        if (directLink != null && !directLink.isEmpty()) {
            card.addView(spacer(10));
            TextView dl = new TextView(this);
            dl.setText("✅ 直链解析成功");
            dl.setTextSize(13);
            dl.setTextColor(Color.rgb(0, 160, 80));
            dl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            card.addView(dl);
            TextView dlUrl = new TextView(this);
            dlUrl.setText(directLink);
            dlUrl.setTextSize(10);
            dlUrl.setTextColor(Tools.subTextColor(this));
            dlUrl.setMaxLines(3);
            card.addView(dlUrl);

            TextView probe = new TextView(this);
            probe.setText("⚡ 连接测速：8 / 16 / 32 条各测一次");
            probe.setTextSize(11);
            probe.setTextColor(Tools.accentColor(this));
            probe.setPadding(0, dp(8), 0, 0);
            probe.setOnClickListener(v -> {
                ProgressDialog pd = new ProgressDialog(this);
                pd.setMessage(I18n.t("正在测速，约 45 秒…"));
                pd.setCancelable(false);
                pd.show();
                ConnectionProbe.start(this, directLink, url, new ConnectionProbe.Callback() {
                    @Override public void onResult(String text) {
                        if (isFinishing()) return;
                        pd.dismiss();
                        new AlertDialog.Builder(NetDiskActivity.this)
                                .setTitle(I18n.t("连接测速结果"))
                                .setMessage(text)
                                .setPositiveButton(I18n.t("知道了"), null)
                                .show();
                    }
                    @Override public void onError(String msg) {
                        if (isFinishing()) return;
                        pd.dismiss();
                        Toast.makeText(NetDiskActivity.this, msg, Toast.LENGTH_LONG).show();
                    }
                });
            });
            card.addView(probe);
        }

        card.addView(spacer(12));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button openBtn = pillButton(directLink != null && !directLink.isEmpty() ? I18n.t("下载到本机") : I18n.t("应用内解析下载"), true);
        openBtn.setOnClickListener(v -> {
            try {
                String target = (directLink != null && !directLink.isEmpty()) ? directLink : url;
                if (directLink != null && !directLink.isEmpty()) {
                    // 有直链：丢给内置下载器
                    Intent it = new Intent(this, DownloadActivity.class);
                    it.putExtra("url", target);
                    it.putExtra("name", I18n.t("网盘文件_") + System.currentTimeMillis());
                    it.putExtra("auto_start", true);
                    startActivity(it);
                    Toast.makeText(this, I18n.t("已加入下载"), Toast.LENGTH_SHORT).show();
                } else {
                    Intent it = new Intent(NetDiskActivity.this, NetDiskWebActivity.class);
                    it.putExtra(NetDiskWebActivity.EXTRA_URL, target);
                    startActivity(it);
                }
            } catch (Exception e) {
                Toast.makeText(this, I18n.t("无法打开"), Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(openBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));

        Button copyBtn = pillButton(I18n.t("复制"), false);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            String target = (directLink != null && !directLink.isEmpty()) ? directLink : url;
            cm.setPrimaryClip(ClipData.newPlainText("url", target));
            Toast.makeText(this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        cp.setMarginStart(dp(8));
        row.addView(copyBtn, cp);

        Button favBtn = pillButton(I18n.t("收藏"), false);
        favBtn.setOnClickListener(v -> {
            saveFav(url);
            refreshLists();
            Toast.makeText(this, I18n.t("已收藏"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        fp.setMarginStart(dp(8));
        row.addView(favBtn, fp);

        card.addView(row);
        resultBox.addView(card);
    }

    private void saveHistory(String url) {
        android.content.SharedPreferences sp = getSharedPreferences("netdisk_history", MODE_PRIVATE);
        TreeMap<String, String> map = new TreeMap<>();
        for (Map.Entry<String, ?> en : sp.getAll().entrySet()) map.put(en.getKey(), String.valueOf(en.getValue()));
        map.put(String.valueOf(System.currentTimeMillis()), url);
        while (map.size() > 50) map.remove(map.firstKey());
        android.content.SharedPreferences.Editor e = sp.edit().clear();
        for (Map.Entry<String, String> en : map.entrySet()) e.putString(en.getKey(), en.getValue());
        e.apply();
    }

    private void saveFav(String url) {
        getSharedPreferences("netdisk_fav", MODE_PRIVATE).edit()
                .putString(String.valueOf(System.currentTimeMillis()), url).apply();
    }

    private void refreshLists() {
        historyBox.removeAllViews();
        favBox.removeAllViews();
        renderList(historyBox, "netdisk_history", false);
        renderList(favBox, "netdisk_fav", true);
    }

    private void renderList(LinearLayout box, String spName, boolean isFav) {
        android.content.SharedPreferences sp = getSharedPreferences(spName, MODE_PRIVATE);
        TreeMap<String, String> map = new TreeMap<>();
        for (Map.Entry<String, ?> en : sp.getAll().entrySet()) map.put(en.getKey(), String.valueOf(en.getValue()));
        List<String> keys = new ArrayList<>(map.keySet());
        java.util.Collections.reverse(keys);
        if (keys.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(isFav ? I18n.t("暂无收藏") : I18n.t("暂无历史"));
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setPadding(0, dp(8), 0, dp(8));
            box.addView(empty);
            return;
        }
        for (String k : keys) {
            final String url = map.get(k);
            final String key = k;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            android.graphics.drawable.Drawable bg = Tools.liquidGlassCard(this, 10);
            row.setBackground(bg);
            TextView t = new TextView(this);
            t.setText(detectPlatform(url) + "\n" + (url.length() > 50 ? url.substring(0, 50) + "…" : url));
            t.setTextSize(12);
            t.setTextColor(Tools.textColor(this));
            t.setMaxLines(2);
            row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(v -> { input.setText(url); parse(); });
            row.setOnLongClickListener(v -> {
                getSharedPreferences(spName, MODE_PRIVATE).edit().remove(key).apply();
                refreshLists();
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(4), 0, 0);
            row.setLayoutParams(lp);
            box.addView(row);
        }
    }

    private Button pillButton(String text, boolean filled) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(filled ? Color.WHITE : Tools.textColor(this));
        b.setBackground(Tools.pillButton(this, 42, filled));
        return b;
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
    private boolean isEmpty(String s) { return s == null || s.trim().length() == 0; }
    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
