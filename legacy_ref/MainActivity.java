package com.roomarchive.server;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;

/**
 * IK工具箱 · 主界面（分类板块 + 底部导航）
 * 板块：娱乐 / 工具栏 / 系统功能；底部：首页 / 收藏 / 我的
 */
public class MainActivity extends BaseActivity {

    private android.widget.ScrollView mScroll;
    private Runnable pendingSearch;
    private android.os.Handler searchHandler;
    private boolean noticeDialogShown = false;
    private View entTitleView;
    private View allCardView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyDarkChrome();
        try {
            buildUi();
        } catch (Throwable t) {
            android.util.Log.e("IK_MAIN", "buildUi failed", t);
            buildFallbackUi(t);
        }
        autoCheckUpdate();
        NoticeCenter.fetch(this, () -> runOnUiThread(() -> {
            if (NoticeCenter.shouldShow(this)) {
                showNoticeDialog();
                NoticeCenter.markShown(this);
            }
        }));
        // 公告只在首次安装后第一次打开时弹（记录 SharedPreferences，杀后台重进不再弹）
        boolean noticed = getSharedPreferences("ik", MODE_PRIVATE).getBoolean("noticed_v316", false);
        if (!noticed) {
            showNoticeDialog();
            getSharedPreferences("ik", MODE_PRIVATE).edit().putBoolean("noticed_v316", true).apply();
        }
        // 从 Shizuku 切回来时主动补授权
        App.resumeCheck();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyDarkChrome();
        Presence.ping(this);
        checkClipboardForLink();
        checkShizukuStatus();
    }

    /** Shizuku 主动检测：先拉binder，再判断状态，没运行就弹窗引导 */
    private void checkShizukuStatus() {
        try {
            // 1. 主动从 Shizuku App 拿 binder（App后启动时sticky可能丢）
            ShizukuManager.requestBinderFromManager(this);
            // 2. 检测是否连接
            boolean connected = ShizukuManager.isConnected();
            if (connected) {
                // 3. 已连接但没授权 → 自动请求授权
                if (!ShizukuManager.isAuthorized()) {
                    App.autoRequestPermission();
                }
            } else {
                // 4. 没运行 → 弹窗引导（只弹一次）
                boolean asked = getSharedPreferences("ik", MODE_PRIVATE).getBoolean("shizuku_asked", false);
                if (!asked && ShizukuManager.isShizukuInstalled(this)) {
                    getSharedPreferences("ik", MODE_PRIVATE).edit().putBoolean("shizuku_asked", true).apply();
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("Shizuku 未运行")
                            .setMessage("强制卸载/停用等高级功能需要 Shizuku 授权。\n\n请打开 Shizuku App 并启动服务（无线调试或ADB）。")
                            .setPositiveButton("去开启", (d, w) -> ShizukuManager.openShizuku(this))
                            .setNegativeButton("以后再说", null)
                            .show();
                }
            }
        } catch (Throwable ignored) {}
    }

    /** 剪贴板自动监听：复制了分享链接就弹窗问要不要解析 */
    private void checkClipboardForLink() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            android.content.ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence t = cd.getItemAt(0).getText();
            if (t == null) return;
            String text = t.toString().trim();
            if (text.isEmpty()) return;
            // 判断是不是链接
            boolean isLink = text.startsWith("http://") || text.startsWith("https://")
                    || text.startsWith("magnet:") || text.startsWith("thunder://");
            if (!isLink) return;
            // 避免重复弹：记录上次处理过的剪贴板内容
            String last = getSharedPreferences("ik", MODE_PRIVATE).getString("last_clip", "");
            if (last.equals(text)) return;
            getSharedPreferences("ik", MODE_PRIVATE).edit().putString("last_clip", text).apply();
            // 弹窗
            new android.app.AlertDialog.Builder(this)
                    .setTitle("检测到分享链接")
                    .setMessage("要打开网盘解析吗？\n\n" + (text.length() > 60 ? text.substring(0, 60) + "…" : text))
                    .setPositiveButton("去解析", (d, w) -> startActivity(new android.content.Intent(this, NetDiskActivity.class)))
                    .setNegativeButton("忽略", null)
                    .show();
        } catch (Throwable ignored) {}
    }

    /** 启动后静默检查更新：发现新版本弹窗，不打扰其它操作 */
    private void autoCheckUpdate() {
        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final UpdateChecker.Result r = UpdateChecker.check(
                                UpdateChecker.defaultUrl(MainActivity.this), myVersion());
                        if (r.error != null || r.code <= 0) return;   // 失败/无清单：静默
                        try {
                            int cur = getPackageManager()
                                    .getPackageInfo(getPackageName(), 0).versionCode;
                            if (r.code <= cur) return;                // 已是最新：静默
                        } catch (Exception e) {
                            return;
                        }
                        h.post(new Runnable() {
                            @Override
                            public void run() {
                                showUpdateDialog(r);
                            }
                        });
                    }
                }).start();
            }
        }, 3000);
    }

    private String myVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** 公告弹窗：参考 Shizuku 样式——白色圆角大卡片 + 左侧图标 + 名称/版本 + GitHub 链接 */
    private void showNoticeDialog() {
        if (noticeDialogShown) return;
        noticeDialogShown = true;
        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(this).create();
        d.setCancelable(false);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        // 白色卡片背景（Shizuku 风格：极浅蓝灰底，大圆角）
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.rgb(240, 245, 250));
        cardBg.setCornerRadius(dp(24));
        box.setBackground(cardBg);
        box.setPadding(dp(22), dp(22), dp(22), dp(18));

        // ===== 头部：图标 + 名称 + 版本（照 Shizuku 卡片）=====
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        // 左侧方形图标（蓝紫渐变底 + "IK"）
        TextView icon = new TextView(this);
        icon.setText("IK");
        icon.setTextSize(22);
        icon.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        icon.setTextColor(Color.WHITE);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable ib = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(99, 102, 241), Color.rgb(139, 92, 246)});
        ib.setCornerRadius(dp(14));
        icon.setBackground(ib);
        head.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        nameCol.setPadding(dp(14), 0, 0, 0);
        TextView name = new TextView(this);
        Brand.apply(name);
        name.setTextSize(20);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setTextColor(Color.rgb(28, 32, 48));
        nameCol.addView(name);
        TextView ver = new TextView(this);
        ver.setText("3.1.6");
        ver.setTextSize(13);
        ver.setTextColor(Color.rgb(120, 130, 145));
        nameCol.addView(ver);
        head.addView(nameCol);
        box.addView(head);

        box.addView(spacer(14));

        // 公告正文
        String nt = NoticeCenter.title(this);
        String nb = NoticeCenter.body(this);
        TextView b1 = new TextView(this);
        b1.setText(nt.isEmpty() ? "本软件永久免费 · 无广告 · 无收费" : nt);
        b1.setTextSize(14);
        b1.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b1.setTextColor(Color.rgb(28, 32, 48));
        box.addView(b1);
        box.addView(spacer(6));

        TextView b2 = new TextView(this);
        b2.setText(nb.isEmpty() ? "如遇到收费、卡密，是诈骗软件，请勿相信！" : nb);
        b2.setLineSpacing(0, 1.3f);
        b2.setTextSize(12);
        b2.setTextColor(Color.rgb(220, 80, 70));
        box.addView(b2);
        box.addView(spacer(10));

        TextView b3 = new TextView(this);
        b3.setText(nb.isEmpty() ? "v4.5.47：扫码取景修复 + 更新兜底版本码修正 + 相机/下载续传加固"
                : NoticeCenter.time(this));
        b3.setTextSize(12);
        b3.setTextColor(Color.rgb(100, 110, 125));
        b3.setLineSpacing(0, 1.3f);
        box.addView(b3);

        box.addView(spacer(12));

        // 蓝色下划线链接（Shizuku 风格）
        TextView link = new TextView(this);
        link.setText("在 GitHub 查看项目与最新版本");
        link.setTextSize(13);
        link.setTextColor(Color.rgb(37, 99, 235));
        link.getPaint().setUnderlineText(true);
        link.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://github.com/3115703202/ik-tools")));
                } catch (Exception ignored) {
                }
            }
        });
        box.addView(link);

        box.addView(spacer(18));

        // 底部按钮：照 Shizuku 深色圆角胶囊
        Button ok = new Button(this);
        ok.setText("知道了");
        ok.setTextSize(15);
        ok.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ok.setTextColor(Color.WHITE);
        ok.setAllCaps(false);
        GradientDrawable okBg = new GradientDrawable();
        okBg.setColor(Color.rgb(15, 76, 92));
        okBg.setCornerRadius(dp(26));
        ok.setBackground(okBg);
        box.addView(ok, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });

        d.setView(box, dp(20), 0, dp(20), 0);
        d.show();
        d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
    }

    private void showUpdateDialog(final UpdateChecker.Result r) {
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        b.setTitle("发现新版本 v" + r.version);
        b.setMessage(r.note == null || r.note.length() == 0 ? "点击下载并安装" : r.note);
        b.setPositiveButton("立即更新", new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface d, int w) {
                startDownload(r.apkUrl);
            }
        });
        b.setNegativeButton("稍后", null);
        b.show();
    }

    private void startDownload(final String apkUrl) {
        final android.app.ProgressDialog prog = new android.app.ProgressDialog(this);
        prog.setTitle("下载更新");
        prog.setMessage("正在下载安装包…");
        prog.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);
        prog.setMax(100);
        prog.setCancelable(false);
        prog.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final File apk = UpdateChecker.download(MainActivity.this, apkUrl,
                        myVersion(), new UpdateChecker.Progress() {
                            @Override
                            public void onProgress(int percent) {
                                if (percent >= 0) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            prog.setProgress(percent);
                                        }
                                    });
                                }
                            }
                        });
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        prog.dismiss();
                        if (apk != null) {
                            try {
                                UpdateChecker.install(MainActivity.this, apk);
                            } catch (Exception e) {
                                android.widget.Toast.makeText(MainActivity.this,
                                        "无法打开安装器：请在系统设置中允许安装未知应用",
                                        android.widget.Toast.LENGTH_LONG).show();
                            }
                        } else {
                            android.widget.Toast.makeText(MainActivity.this,
                                    "下载失败，请检查网络后重试", android.widget.Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private LinearLayout allGrid;
    private String category = "全部";
    private final TextView[] catChips = new TextView[4];

    /** 兜底首页：任何新布局异常都不让 App 闪退。 */
    private void buildFallbackUi(Throwable err) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(18), dp(26), dp(18), dp(20));
        TextView title = new TextView(this);
        Brand.apply(title);
        title.setTextSize(24);
        title.setTextColor(0xFF111114);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("首页布局加载失败，已进入安全模式\n" + err.getClass().getSimpleName()
                + (err.getMessage() == null ? "" : "：" + err.getMessage()));
        sub.setTextSize(12);
        sub.setTextColor(0xFFB42318);
        sub.setGravity(Gravity.CENTER);
        sub.setTextIsSelectable(true);
        sub.setPadding(dp(8), dp(8), dp(8), dp(12));
        root.addView(sub);
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (Tools.Tool t : Tools.ALL) {
            TextView b = pill(t.name);
            b.setOnClickListener(v -> open(t));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
            lp.topMargin = dp(8);
            list.addView(b, lp);
        }
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
    }

    private void buildUi() {
        FrameLayout frame = new FrameLayout(this);
        android.widget.ImageView bg = new android.widget.ImageView(this);
        int bgId = getResources().getIdentifier("bg_home", "drawable", getPackageName());
        if (bgId != 0) bg.setImageResource(bgId);
        else bg.setBackgroundColor(0xFFDCEBF7);
        bg.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        bg.setScaleX(1.04f);
        bg.setScaleY(1.07f);
        frame.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        View scrim = new View(this);
        GradientDrawable scrimBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xD9060D18, 0xFA04070D});
        scrim.setBackground(scrimBg);
        frame.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(18), dp(22), dp(18), 0);
        frame.addView(outer, new FrameLayout.LayoutParams(-1, -1));

        outer.addView(topHeader(), new LinearLayout.LayoutParams(-1, dp(52)));

        // 搜索条
        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint("搜索 76 项工具…");
        search.setTextSize(15);
        search.setTextColor(0xFFF3F7FF);
        search.setHintTextColor(0xFF7E8DA6);
        search.setSingleLine(true);
        search.setBackground(round(0xCC111A2A, 28, 0x3DFFFFFF, 1));
        search.setPadding(dp(18), 0, dp(16), 0);
        search.setElevation(dp(3));
        search.setCompoundDrawablesWithIntrinsicBounds(Icons.of(this, "objdetect", 0xFF8FA6C8, 19), null, null, null);
        search.setCompoundDrawablePadding(dp(10));
        search.setOnFocusChangeListener((v, hasFocus) -> search.animate()
                .translationY(hasFocus ? -dp(2) : 0f)
                .setDuration(180)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start());
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1, dp(52));
        searchLp.topMargin = dp(10);
        outer.addView(search, searchLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setPadding(0, dp(16), 0, dp(104));
        mScroll = scroll;
        scroll.setOnScrollChangeListener((v, sx, sy, oldSx, oldSy) -> {
            float shift = Math.min(dp(18), sy * 0.08f);
            bg.setTranslationY(-shift);
        });
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        renderAll(root, "");
        searchHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
                final String q = s.toString().trim();
                pendingSearch = () -> renderAll(root, q);
                searchHandler.postDelayed(pendingSearch, 160);
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (pendingSearch != null) {
                searchHandler.removeCallbacks(pendingSearch);
                pendingSearch.run();
                pendingSearch = null;
            }
            return false;
        });
        outer.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout nav = bottomNav(0);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        nlp.setMargins(dp(16), 0, dp(16), dp(12));
        frame.addView(nav, nlp);
        setContentView(frame);
    }

    private void renderAll(LinearLayout root, String query) {
        root.removeAllViews();
        entTitleView = null;
        if (query != null && query.length() > 0) {
            List<Tools.Tool> hit = new java.util.ArrayList<>();
            String q = query.toLowerCase();
            for (Tools.Tool t : Tools.ALL) {
                if ((t.name == null ? "" : t.name.toLowerCase()).contains(q)
                        || (t.desc == null ? "" : t.desc.toLowerCase()).contains(q)) hit.add(t);
            }
            LinearLayout card = glassCard();
            card.addView(sectionTitle(hit.isEmpty() ? "没有找到「" + query + "」" : "搜索结果"));
            if (!hit.isEmpty()) addToolGrid(card, hit);
            root.addView(card, topLp(0));
            return;
        }

        // 新首页：液态玻璃主视觉 → 常用工具 → 全部服务
        try {
            LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(-1, dp(188));
            root.addView(heroPanel(), heroLp);
        } catch (Throwable t) { addError(root, "首页主视觉", t); }
        try { root.addView(quickToolsSection(), topLp(14)); }
        catch (Throwable t) { addError(root, "常用工具", t); }

        // 全部服务入口与完整能力列表
        try { allCardView = allCard(); root.addView(allCardView, topLp(14)); }
        catch (Throwable t) { addError(root, "全部服务", t); }

        try { addAccordion(root, "性能提升", byIds("fpsmon", "shield", "adblock"), false); }
        catch (Throwable t) { addError(root, "性能提升", t); }
        try { addAccordion(root, "实用工具栏", byIds("island", "simcall", "rotate", "localai", "metal", "lens"), true); }
        catch (Throwable t) { addError(root, "实用工具栏", t); }
        try { addAccordion(root, "工具栏", toolsIn(Tools.SEC_TOOL), false); }
        catch (Throwable t) { addError(root, "工具栏", t); }
        try { entTitleView = addAccordion(root, "娱乐", toolsIn(Tools.SEC_ENT), true); }
        catch (Throwable t) { addError(root, "娱乐", t); }

        TextView foot = new TextView(this);
        foot.setText("IK工具箱 4.5.61 · 核心能力本地运行 · 网页功能需联网");
        foot.setTextSize(10);
        foot.setTextColor(0xCCFFFFFF);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(14), 0, dp(6));
        root.addView(foot);
    }

    /** 顶部标题栏：IK 工具箱 + 工具数量胶囊 + 设置入口 */
    private View topHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.HORIZONTAL);
        titleBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("IK 工具箱");
        title.setTextSize(24);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF7FAFF);
        title.setIncludeFontPadding(false);
        titleBox.addView(title);

        TextView count = new TextView(this);
        count.setText("76 TOOLS");
        count.setTextSize(9);
        count.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        count.setTextColor(0xFF9FC8FF);
        count.setGravity(Gravity.CENTER);
        count.setPadding(dp(7), dp(3), dp(7), dp(3));
        count.setBackground(round(0x332F6BFF, 999, 0x4D6EA8FF, 1));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = dp(9);
        titleBox.addView(count, clp);
        row.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1f));

        android.widget.ImageView setting = new android.widget.ImageView(this);
        setting.setImageDrawable(Icons.of(this, "settings", 0xFFCFE1FF, 19));
        setting.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        setting.setBackground(round(0x33121C2E, 19, 0x33FFFFFF, 1));
        setting.setClickable(true);
        setting.setOnClickListener(v -> {
            v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).withEndAction(() -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
                startActivity(new Intent(MainActivity.this, UserCenterActivity.class));
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            }).start();
        });
        row.addView(setting, new LinearLayout.LayoutParams(dp(38), dp(38)));
        return row;
    }

    /** 首页主视觉：液态玻璃图 + 暗色渐变 + 两行文案，点击跳到全部服务 */
    private View heroPanel() {
        FrameLayout card = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF091120);
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), 0x40FFFFFF);
        card.setBackground(bg);
        card.setClipToOutline(true);
        Tools.setElevation(card, 10);

        android.widget.ImageView image = new android.widget.ImageView(this);
        image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        int rid = getResources().getIdentifier("ui_hero_glass", "drawable", getPackageName());
        if (rid != 0) image.setImageResource(rid);
        card.addView(image, new FrameLayout.LayoutParams(-1, -1));

        View shade = new View(this);
        GradientDrawable shadeBg = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF2070B12, 0x5C070B12, 0x00070B12});
        shade.setBackground(shadeBg);
        card.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(17));
        TextView title = new TextView(this);
        title.setText("76 项工具 · 全部能用");
        title.setTextSize(23);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        title.setShadowLayer(dp(6), 0, dp(2), 0xB0000000);
        content.addView(title);
        TextView sub = new TextView(this);
        sub.setText("本地优先 · 不做空壳 · 持续更新");
        sub.setTextSize(12);
        sub.setTextColor(0xFFC2D8FA);
        sub.setPadding(0, dp(5), 0, 0);
        content.addView(sub);
        TextView more = new TextView(this);
        more.setText("查看全部  →");
        more.setTextSize(13);
        more.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        more.setTextColor(0xFF9FD4FF);
        more.setPadding(0, dp(10), 0, 0);
        content.addView(more);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        card.addView(content, clp);
        card.setClickable(true);
        card.setOnClickListener(v -> scrollToAll());
        Tools.addTiltPress(card);
        card.post(() -> {
            card.setAlpha(0f);
            card.setTranslationY(dp(12));
            card.animate().alpha(1f).translationY(0f).setDuration(420)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.2f)).start();
        });
        return card;
    }

    /** 常用工具：两列 2×2 大卡，直接打开对应功能 */
    private View quickToolsSection() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(2), 0, dp(2), dp(10));
        TextView title = new TextView(this);
        title.setText("常用工具");
        title.setTextSize(23);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF4F8FF);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView all = new TextView(this);
        all.setText("全部  →");
        all.setTextSize(12);
        all.setTextColor(0xFF8FB7E8);
        all.setPadding(dp(6), dp(6), dp(2), dp(6));
        all.setClickable(true);
        all.setOnClickListener(v -> scrollToAll());
        head.addView(all);
        box.addView(head, new LinearLayout.LayoutParams(-1, -2));

        String[][] items = {
                {"fps", "3D 枪战", "5V5 · 88×88 地图"},
                {"lens", "看见 LENS", "物体识别 · 人物骨架"},
                {"localai", "本地 AI", "离线模型 · 秒回"},
                {"server", "网络穿透", "Cloudflare / FRP 隧道"}};
        for (int i = 0; i < items.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                Tools.Tool t = byId(items[j][0]);
                View tile = quickTile(t, items[j][1], items[j][2]);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(108), 1f);
                if (j == i) lp.rightMargin = dp(6); else lp.leftMargin = dp(6);
                row.addView(tile, lp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rlp.topMargin = dp(10);
            box.addView(row, rlp);
        }
        return box;
    }

    private View quickTile(Tools.Tool t, String name, String desc) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(13), dp(12), dp(13), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC121C2E);
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), 0x3DFFFFFF);
        card.setBackground(bg);
        Tools.setElevation(card, 6);

        FrameLayout iconTile = new FrameLayout(this);
        if (t != null) iconTile.setBackground(Tools.iconTile(this, t.color, 38, 13));
        android.widget.ImageView icon = new android.widget.ImageView(this);
        if (t != null) icon.setImageDrawable(Icons.tool(this, t, 21));
        icon.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        iconTile.addView(icon, new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER));
        card.addView(iconTile, new FrameLayout.LayoutParams(dp(38), dp(38)));

        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF3F7FF);
        title.setPadding(0, dp(8), 0, 0);
        card.addView(title);
        TextView sub = new TextView(this);
        sub.setText(desc);
        sub.setTextSize(10);
        sub.setTextColor(0xFF9FB2CD);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(3), 0, 0);
        card.addView(sub);

        if (t != null) {
            card.setClickable(true);
            card.setOnClickListener(v -> open(t));
            Tools.addTiltPress(card);
        }
        return card;
    }

    private void scrollToAll() {
        if (mScroll == null || allCardView == null) return;
        final android.widget.ScrollView sv = mScroll;
        final View target = allCardView;
        sv.post(() -> sv.smoothScrollTo(0, Math.max(0, target.getTop() - dp(8))));
    }

    private LinearLayout commonCard() {
        LinearLayout card = glassCard();
        card.addView(sectionTitle("常用服务"));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        String[][] items = {{"rotate", "强制竖横屏"}, {"godmode", "上帝模式"}, {"localai", "离线AI"}, {"simcall", "模拟通话"}};
        for (int i = 0; i < items.length; i += 2) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                Tools.Tool t = byId(items[j][0]);
                TextView pill = pill(items[j][1]);
                if (t != null) pill.setOnClickListener(v -> open(t));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(58), 1);
                if (j == i) lp.rightMargin = dp(6); else lp.leftMargin = dp(6);
                r.addView(pill, lp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rlp.topMargin = dp(10);
            row.addView(r, rlp);
        }
        card.addView(row);
        return card;
    }

    private LinearLayout allCard() {
        LinearLayout card = glassCard();
        card.addView(sectionTitle("全部服务"));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(4), 0, dp(10));
        String[] names = {"全部", "工具", "娱乐", "生活"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(names[i]);
            chip.setTextSize(15);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(14), dp(10), dp(14), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            if (i > 0) lp.leftMargin = dp(6);
            chips.addView(chip, lp);
            catChips[i] = chip;
            chip.setOnClickListener(v -> { category = names[idx]; refreshChips(); fillAllGrid(); });
        }
        card.addView(chips);
        allGrid = new LinearLayout(this);
        allGrid.setOrientation(LinearLayout.VERTICAL);
        card.addView(allGrid);
        refreshChips();
        fillAllGrid();
        return card;
    }

    private void refreshChips() {
        for (int i = 0; i < catChips.length; i++) {
            if (catChips[i] == null) continue;
            boolean on = category.equals(catChips[i].getText().toString());
            catChips[i].setTextColor(on ? 0xFFFFFFFF : 0xFFC1CFE4);
            if (on) {
                GradientDrawable cg = new GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xFF2563EB, 0xFF7C3AED});
                cg.setCornerRadius(dp(999));
                catChips[i].setBackground(cg);
            } else {
                catChips[i].setBackground(round(0x33FFFFFF, 999, 0x33FFFFFF, 1));
            }
        }
    }

    private void fillAllGrid() {
        if (allGrid == null) return;
        allGrid.removeAllViews();
        List<Tools.Tool> list;
        if (category.equals("工具")) list = toolsIn(Tools.SEC_TOOL);
        else if (category.equals("娱乐")) list = toolsIn(Tools.SEC_ENT);
        else if (category.equals("生活")) list = toolsIn(Tools.SEC_SYS);
        else list = byIds("metal", "desktop", "adblock", "shield", "rotate", "island", "fpsmon", "pet");
        addToolGrid(allGrid, list);
    }

    private void addToolGrid(LinearLayout parent, List<Tools.Tool> list) {
        for (int i = 0; i < list.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(58), 1);
                if (j == i) lp.rightMargin = dp(5); else lp.leftMargin = dp(5);
                if (j >= list.size()) {
                    row.addView(new View(this), lp);
                } else {
                    Tools.Tool t = list.get(j);
                    TextView pill = pill(t.name);
                    pill.setOnClickListener(v -> open(t));
                    row.addView(pill, lp);
                }
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rlp.topMargin = dp(10);
            parent.addView(row, rlp);
        }
    }

    private LinearLayout addAccordion(LinearLayout root, String title, List<Tools.Tool> list, boolean open) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = topLp(14);
        root.addView(box, blp);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), 0, dp(16), 0);
        head.setBackground(round(0xCC141D2D, 18, 0x33FFFFFF, 1));
        TextView ht = new TextView(this);
        ht.setText(title);
        ht.setTextSize(18);
        ht.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ht.setTextColor(0xFFF2F7FF);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = new TextView(this);
        arrow.setText(open ? "⌃" : "⌄");
        arrow.setTextSize(22);
        arrow.setTextColor(0xFF8FA4C0);
        head.addView(arrow);
        box.addView(head, new LinearLayout.LayoutParams(-1, dp(54)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(10), dp(10), dp(10), dp(6));
        body.setBackground(round(0x99101827, 18, 0x2EFFFFFF, 1));
        addToolGrid(body, list);
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        box.addView(body, new LinearLayout.LayoutParams(-1, -2));
        box.setTag(open);
        final boolean[] opened = {open};
        Tools.addPressAnimation(head);
        head.setOnClickListener(v -> {
            boolean now = !opened[0];
            opened[0] = now;
            body.animate().cancel();
            if (now) {
                body.setVisibility(View.VISIBLE);
                body.setAlpha(0f);
                body.setTranslationY(-dp(8));
                body.animate().alpha(1f).translationY(0f)
                        .setDuration(260)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            } else {
                body.animate().alpha(0f).translationY(-dp(8))
                        .setDuration(180)
                        .withEndAction(() -> {
                            if (!opened[0]) body.setVisibility(View.GONE);
                        })
                        .start();
            }
            arrow.animate().cancel();
            arrow.animate().rotationBy(180).setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
            arrow.postDelayed(() -> arrow.setText(now ? "⌃" : "⌄"), 110);
        });
        return box;
    }

    private void addError(LinearLayout root, String label, Throwable t) {
        android.util.Log.e("IK_MAIN", label + " failed", t);
        TextView err = new TextView(this);
        err.setText("【" + label + "加载失败】" + t.getClass().getSimpleName()
                + (t.getMessage() == null ? "" : "：" + t.getMessage()));
        err.setTextSize(11);
        err.setTextColor(0xFFB42318);
        err.setPadding(dp(8), dp(8), dp(8), dp(8));
        err.setTextIsSelectable(true);
        root.addView(err, topLp(6));
    }

    private LinearLayout glassCard() { return glassCard(0xCC101827); }

    private LinearLayout glassCard(int color) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        c.setBackground(round(color, 24, 0x3DFFFFFF, 1));
        c.setElevation(dp(4));
        return c;
    }

    private TextView sectionTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(23);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(0xFFF4F8FF);
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private TextView pill(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(16);
        v.setTextColor(0xFFF1F6FF);
        v.setGravity(Gravity.CENTER);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setPadding(dp(8), 0, dp(8), 0);
        v.setBackground(round(0xCC162033, 999, 0x40FFFFFF, 1));
        v.setClickable(true);
        return v;
    }

    private View heroCards() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, dp(2));
        String[][] cards = {
                {"离线 AI", "4 个 GGUF", "本地推理\n短答约 1 秒", "0"},
                {"真实 Telecom", "PhoneAccount", "系统来电\n接听/挂断", "0"},
                {"灵动岛", "5 / 5 权限", "通知、音乐\n充电都上岛", "0"}};
        int[] colors = {0xFF0F766E, 0xFF1D4ED8, 0xFF7C3AED};
        for (int i = 0; i < cards.length; i++) {
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(dp(12), dp(14), dp(12), dp(12));
            c.setBackground(round(0xF2FFFFFF, 18, 0x55FFFFFF, 1));
            TextView tag = new TextView(this);
            tag.setText(cards[i][0]);
            tag.setTextSize(14);
            tag.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tag.setTextColor(colors[i]);
            tag.setSingleLine(true);
            c.addView(tag);
            TextView big = new TextView(this);
            big.setText(cards[i][1]);
            big.setTextSize(17);
            big.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            big.setTextColor(0xFF1A1A1F);
            big.setPadding(0, dp(4), 0, 0);
            big.setSingleLine(true);
            c.addView(big);
            TextView d = new TextView(this);
            d.setText(cards[i][2]);
            d.setTextSize(10);
            d.setTextColor(0xFF6E6E78);
            d.setPadding(0, dp(4), 0, 0);
            c.addView(d);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(112), 1);
            if (i > 0) lp.leftMargin = dp(6);
            row.addView(c, lp);
        }
        return row;
    }

    private LinearLayout.LayoutParams topLp(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(top);
        return lp;
    }

    private Tools.Tool byId(String id) {
        for (Tools.Tool t : Tools.ALL) if (id.equals(t.id)) return t;
        return null;
    }

    private List<Tools.Tool> byIds(String... ids) {
        List<Tools.Tool> out = new java.util.ArrayList<>();
        for (String id : ids) { Tools.Tool t = byId(id); if (t != null) out.add(t); }
        return out;
    }

    private List<Tools.Tool> toolsIn(String sec) {
        return Tools.ofSection(sec);
    }

    private void open(Tools.Tool t) {
        if (t == null) return;
        try {
            startActivity(new Intent(this, t.activity));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Throwable e) {
            Toast.makeText(this, "打开失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 首页固定深色：状态栏/导航栏统一深底浅图标，避免浅色系统主题下看不清 */
    private void applyDarkChrome() {
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                getWindow().setStatusBarColor(0xFF060C16);
                getWindow().setNavigationBarColor(0xFF04070D);
            }
            if (Build.VERSION.SDK_INT >= 23) {
                int flags = getWindow().getDecorView().getSystemUiVisibility();
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                getWindow().getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        if (searchHandler != null && pendingSearch != null) {
            searchHandler.removeCallbacks(pendingSearch);
        }
        pendingSearch = null;
        super.onDestroy();
    }

    private GradientDrawable round(int fill, int radius) { return round(fill, radius, 0, 0); }

    private GradientDrawable round(int fill, int radius, int stroke, int sw) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (sw > 0) g.setStroke(dp(sw), stroke);
        return g;
    }

    /** 游戏库 tab：滚动到娱乐板块 */
    private void scrollToSection() {
        if (mScroll == null || entTitleView == null) return;
        final android.widget.ScrollView sv = mScroll;
        final View target = entTitleView;
        sv.post(new Runnable() {
            @Override
            public void run() {
                int top = target.getTop();
                if (top > 0) sv.smoothScrollTo(0, top);
            }
        });
    }

    /** 板块：标题 + 两列卡片；返回标题 View（供滚动定位） */
    private View addSection(LinearLayout root, String sectionName, List<Tools.Tool> list) {
        TextView st = new TextView(this);
        st.setText(sectionName);
        st.setTextSize(16);
        st.setTextColor(Tools.isDark(this) ? 0xFFD7E3FF : 0xFF1E2634);
        st.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        st.setPadding(dp(4), dp(14), dp(4), dp(10));
        root.addView(st);

        LinearLayout row = null;
        for (int i = 0; i < list.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                root.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            final Tools.Tool t = list.get(i);
            View card = toolCard(t);
            card.setAlpha(0f);
            card.setTranslationY(dp(18));
            card.setScaleX(0.96f);
            card.setScaleY(0.96f);
            final int delay = Math.min(420, i * 38);
            card.postDelayed(() -> card.animate()
                    .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setDuration(380)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.3f))
                    .start(), delay);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(152), 1f);
            if (i % 2 == 0) clp.setMarginEnd(dp(8));
            row.addView(card, clp);
        }
        if (list.size() % 2 == 1) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        }
        return st;
    }

    /** 开源液态玻璃库是否可用：依赖标准安卓渲染管线（RenderEffect / GL）。
     *  华为 HarmonyOS、荣耀系、以及 API 31 以下设备渲染不兼容（会出黑卡），走内置液态玻璃。 */
    private static boolean liquidGlassLibOk() {
        return false; // 华为设备出黑卡，统一用内置渲染
    }

    /** 单个功能卡：emoji 图标 + 名称行(含火爆标签) + 描述 + 收藏星
     *  卡片容器 = 开源液态玻璃（标准安卓用 Liquid-Glass-Android，HarmonyOS/老系统用内置渲染） */
    private View toolCard(final Tools.Tool t) {
        boolean dark = Tools.isDark(this);

        FrameLayout card;
        if (liquidGlassLibOk()) {
            // 标准安卓（API 31+，非华为系）：用开源项目 Liquid-Glass-Android 原生渲染
            com.example.liquidglass.LiquidGlassView lv = new com.example.liquidglass.LiquidGlassView(this);
            lv.setCornerRadius(dp(22));
            lv.setMaterial(com.example.liquidglass.GlassMaterial.REGULAR);
            lv.setAccessibilityMode(com.example.liquidglass.GlassAccessibilityMode.FORCE_FULL);
            lv.setEnableAdaptiveTint(false);
            lv.setOverLight(true);
            lv.setEnableBackdropBlur(true);
            lv.setUseHardwareBlurWhenPossible(true);
            lv.setBlurAmount(22f);
            lv.setSaturation(1.4f);
            lv.setEnableEdgeHighlight(true);
            lv.setEnableShadow(true);
            lv.setEnableChromaticAberration(true);
            lv.setEnableChromaticDispersion(true);
            lv.setHighQualityBlur(true);
            lv.setPadding(dp(10), dp(12), dp(10), dp(8));
            Tools.setElevation(lv, 12);
            lv.setClickable(true);
            lv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).withEndAction(() -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.5f)).start();
                        startActivity(new Intent(MainActivity.this, t.activity));
                        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                    }).start();
                }
            });
            card = lv;
        } else {
            // HarmonyOS / 华为荣耀 / 低版本安卓：开源库渲染管线不兼容会出黑卡，
            // 自动使用内置液态玻璃渲染（半透明磨砂 + 高光 + 内阴影 + 边缘亮边，零依赖全兼容）
            FrameLayout fl = new FrameLayout(this);
            fl.setBackground(Tools.liquidGlassCard(this, 22));
            Tools.setElevation(fl, 12);
            fl.setClickable(true);
            fl.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).withEndAction(() -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.5f)).start();
                        startActivity(new Intent(MainActivity.this, t.activity));
                        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                    }).start();
                }
            });
            card = fl;
        }

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);

        // 图标衬底（40dp 圆角方块 + 24dp 矢量图标）
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(Tools.iconTile(this, t.color, 40, 12));
        android.widget.ImageView iconIv = new android.widget.ImageView(this);
        iconIv.setImageDrawable(Icons.tool(this, t, 24));
        iconIv.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        tile.addView(iconIv, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        inner.addView(tile);
        inner.addView(spacer(6));

        // 名称 + 火爆标签同一行
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER);
        TextView name = new TextView(this);
        name.setText(t.name);
        name.setTextSize(14);
        name.setTextColor(Tools.textColor(this));
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        nameRow.addView(name);
        if (t.hot) {
            TextView hot = new TextView(this);
            hot.setText("火爆");
            hot.setTextSize(10);
            hot.setTextColor(Color.WHITE);
            hot.setGravity(Gravity.CENTER);
            hot.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            GradientDrawable hb = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.rgb(255, 60, 48), Color.rgb(255, 140, 20)});
            hb.setCornerRadius(dp(9));
            hot.setPadding(dp(7), dp(2), dp(7), dp(2));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(19));
            hlp.setMarginStart(dp(6));
            hot.setLayoutParams(hlp);
            nameRow.addView(hot);
        }
        inner.addView(nameRow);

        inner.addView(spacer(3));

        TextView desc = new TextView(this);
        desc.setText(t.desc);
        desc.setTextSize(10);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setGravity(Gravity.CENTER);
        desc.setMaxLines(2);
        inner.addView(desc);

        card.addView(inner);

        // 收藏星（右下角，矢量图标 fav）
        final TextView star = new TextView(this);
        star.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.BOTTOM | Gravity.END);
        star.setLayoutParams(slp);
        updateFavIcon(star, Tools.isFav(this, t.id));
        star.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean now = !Tools.isFav(MainActivity.this, t.id);
                Tools.setFav(MainActivity.this, t.id, now);
                updateFavIcon(star, now);
                Toast.makeText(MainActivity.this,
                        now ? "已加入收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
            }
        });
        Tools.addTiltPress(card);
        card.addView(star);

        return card;
    }

    /** 刷新收藏星图标（fav key，选中 0xFFF59E0B / 未选 subTextColor，15dp） */
    private void updateFavIcon(TextView star, boolean fav) {
        int c = fav ? 0xFFF59E0B : Tools.subTextColor(MainActivity.this);
        star.setCompoundDrawablesWithIntrinsicBounds(
                Icons.of(MainActivity.this, "fav", c, 15), null, null, null);
    }

    /** 底部导航：白圆角卡片 + 4 等项（首页/收藏/游戏库/我的），参考 Shizuku 卡片风格 */
    private LinearLayout bottomNav(int active) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        // 深色液态玻璃悬浮导航
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6101725);
        bg.setCornerRadius(dp(28));
        bg.setStroke(dp(1), 0x40FFFFFF);
        bar.setBackground(bg);
        bar.setElevation(dp(18));
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));

        bar.addView(navItem("home", "首页", active == 0, 0));
        bar.addView(navItem("fav", "收藏", active == 1, 1));
        bar.addView(navItem("game", "游戏库", active == 2, 2));
        bar.addView(navItem("user", "我的", active == 3, 3));
        return bar;
    }

    private LinearLayout navItem(String iconKey, String label, boolean active, final int tab) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, dp(8), 0, dp(6));

        // 图标容器：固定大小圆胶囊，选中变色，尺寸不变
        android.widget.FrameLayout iconWrap = new android.widget.FrameLayout(this);
        GradientDrawable ebg = new GradientDrawable();
        ebg.setCornerRadius(dp(15));
        if (active) {
            ebg.setOrientation(GradientDrawable.Orientation.TL_BR);
            ebg.setColors(new int[]{0xFF2563EB, 0xFF7C3AED});
        } else {
            ebg.setColor(0x00000000);
        }
        iconWrap.setBackground(ebg);
        FrameLayout.LayoutParams iwlp = new FrameLayout.LayoutParams(dp(38), dp(30));
        iconWrap.setLayoutParams(iwlp);

        android.widget.ImageView e = new android.widget.ImageView(this);
        int iconColor = active ? Color.WHITE : 0xFF8FA2BD;
        e.setImageDrawable(Icons.nav(this, iconKey, iconColor, 22));
        e.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(dp(22), dp(22));
        elp.gravity = Gravity.CENTER;
        iconWrap.addView(e, elp);
        item.addView(iconWrap);
        if (active) {
            iconWrap.setScaleX(0.72f);
            iconWrap.setScaleY(0.72f);
            iconWrap.setAlpha(0.65f);
            iconWrap.post(() -> iconWrap.animate().scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(420)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start());
        }

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11);
        l.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
        l.setIncludeFontPadding(false);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(4), 0, 0);
        l.setTextColor(active ? 0xFFA9C7FF : 0xFF8FA2BD);
        item.addView(l, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        item.setLayoutParams(new LinearLayout.LayoutParams(0,
                dp(68), 1f));
        item.setClickable(true);
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.animate().scaleX(0.86f).scaleY(0.86f).setDuration(80).withEndAction(() -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(260)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(1.5f)).start();
                    if (tab == 1) {
                        startActivity(new Intent(MainActivity.this, FavoritesActivity.class));
                    } else if (tab == 2) {
                        scrollToSection();
                    } else if (tab == 3) {
                        startActivity(new Intent(MainActivity.this, UserCenterActivity.class));
                    }
                    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                }).start();
            }
        });
        return item;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
