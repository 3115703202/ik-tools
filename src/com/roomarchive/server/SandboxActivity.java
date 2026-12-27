package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * 虚拟机（沙箱应用库）
 * 选 APK → 装进沙箱（系统里不注册）→ 列表里点开直接跑 → 可删。
 * 第一版边界：单进程、单栈、无 native 的普通 APK。
 */
public class SandboxActivity extends BaseActivity {

    private Runnable searchTick;

    private static final int REQ_APK = 1201;

    private LinearLayout list, recentBar;
    private TextView empty, statTv, multiBtn;
    private boolean multi = false;
    private final java.util.LinkedHashSet<String> sel = new java.util.LinkedHashSet<>();
    private boolean firstLoad = true;
    /** 一次只画 30 行，多了一页页加载：应用装到上百个时，一次性 addView 会明显卡。 */
    private static final int PAGE = 30;
    private int shownLimit = PAGE;
    private boolean compact = false;
    /** 0 全部 / 1 能跑 / 2 有问题 */
    private int filter = 0;
    /** 0 默认（置顶·最近）/ 1 名称 / 2 大小 */
    private int sortBy = 0;
    private android.widget.EditText search;
    private LinearLayout histBar;
    private List<SandboxStore.App> all = new java.util.ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, t("虚拟机"));
        android.content.SharedPreferences ui94 = getSharedPreferences("ik_sandbox_ui", 0);
        compact = ui94.getBoolean("compact", false);
        // 5.6.94：筛选与排序记下来。以前每次进来都回到「全部 · 置顶最近」，
        // 想持续盯着「崩溃过」或「内存休眠」那批，得每次重设一遍
        filter = ui94.getInt("filter", 0);
        sortBy = ui94.getInt("sort", 0);
        setContentView(buildUi());
        refresh();
    }

    private int dp(float v) { return Tools.dp(this, v); }

    private String t(String zh) { return I18n.tr(this, zh); }

    /** 5.6.87：本页统一剪贴板写入（Tools 里没有这个辅助，之前几处分头写过一遍） */
    private void copyText(String s) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("ik", s));
        } catch (Throwable ignored) {}
    }

    private String tf(String zhTpl, Object... args) { return I18n.tf(this, zhTpl, args); }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(16));
        root.setBackground(Tools.bgWithGlow(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(14), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(Icons.of(this,"sandbox", 0xFF8B5CF6, 20));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(20), dp(20));
        llp.rightMargin = dp(8);
        bar.addView(logo, llp);
        TextView title = new TextView(this);
        title.setText(t("虚拟机"));
        title.setTextSize(19);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        root.addView(bar);

        TextView sub = new TextView(this);
        sub.setText(t("APK 不装进系统，直接丢进沙箱运行。第一版只跑普通单进程应用：带 .so 原生库、要多进程、依赖 Google 服务的会标红，跑不了会写明原因。"));
        sub.setTextSize(11.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setLineSpacing(dp(3), 1f);
        sub.setPadding(0, dp(6), 0, dp(10));
        root.addView(sub);

        TextView add = new TextView(this);
        add.setText(t("＋ 选 APK 装进沙箱"));
        add.setTextSize(13.5f);
        add.setGravity(Gravity.CENTER);
        add.setTextColor(Tools.textColor(this));
        add.setPadding(0, dp(12), 0, dp(12));
        add.setBackground(Tools.liquidGlassCard(this, 14));
        add.setOnClickListener(v -> pickApk());
        root.addView(add);

        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(0, dp(10), 0, 0);
        statTv = new TextView(this);
        statTv.setTextSize(11);
        statTv.setTextColor(Tools.subTextColor(this));
        tools.addView(statTv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView fromInstalled = pillMini(t("从已装应用加"));
        fromInstalled.setOnClickListener(v -> pickInstalled());
        tools.addView(fromInstalled);

        TextView help = pillMini(t("帮助"));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.leftMargin = dp(8);
        help.setLayoutParams(hlp);
        help.setOnClickListener(v -> showFaq());
        tools.addView(help);

        TextView denseBtn = pillMini(compact ?t("舒适") :t("紧凑"));
        LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(-2, -2);
        dlp2.leftMargin = dp(8);
        denseBtn.setLayoutParams(dlp2);
        denseBtn.setOnClickListener(v -> {
            compact = !compact;
            getSharedPreferences("ik_sandbox_ui", 0).edit().putBoolean("compact", compact).apply();
            Tools.snackbar(this, compact ?t("已切紧凑：一屏多看几行") :t("已切舒适：按钮回到卡片上"), null, null);
            recreate();
        });
        tools.addView(denseBtn);

        multiBtn = pillMini(t("多选"));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
        mlp.leftMargin = dp(8);
        multiBtn.setLayoutParams(mlp);
        multiBtn.setOnClickListener(v -> toggleMulti());
        tools.addView(multiBtn);

        TextView more = pillMini(t("更多"));
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(-2, -2);
        clp2.leftMargin = dp(8);
        more.setLayoutParams(clp2);
        more.setOnClickListener(v -> showMore());
        tools.addView(more);
        root.addView(tools);

        recentBar = new LinearLayout(this);
        recentBar.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView rhs = new android.widget.HorizontalScrollView(this);
        rhs.setHorizontalScrollBarEnabled(false);
        rhs.addView(recentBar);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(8);
        root.addView(rhs, rlp);

        searchTick = () -> { shownLimit = PAGE; render(); };
        search = new android.widget.EditText(this);
        search.setHint(t("搜应用名或包名"));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setTextColor(Tools.textColor(this));
        search.setTextSize(12.5f);
        search.setSingleLine(true);
        search.setBackground(Tools.liquidGlassCard(this, 12));
        search.setPadding(dp(12), dp(8), dp(12), dp(8));
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                ui.removeCallbacks(searchTick);
                ui.postDelayed(searchTick, 220);
            }
            public void afterTextChanged(android.text.Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(8);
        root.addView(search, slp);

        // 5.6.94：搜过的词留一行。反复找同一个应用时不用每次重新打字
        histBar = new LinearLayout(this);
        histBar.setOrientation(LinearLayout.HORIZONTAL);
        histBar.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.HorizontalScrollView hhs = new android.widget.HorizontalScrollView(this);
        hhs.setHorizontalScrollBarEnabled(false);
        hhs.addView(histBar);
        LinearLayout.LayoutParams hlp94 = new LinearLayout.LayoutParams(-1, -2);
        hlp94.topMargin = dp(6);
        root.addView(hhs, hlp94);
        refreshHist();

        empty = new TextView(this);
        empty.setText(t("三步：① 点「选 APK 装进沙箱」 ② 等它装好 ③ 点应用直接跑\n"
                + t("只跑普通应用；带原生库 / 要多进程 / 依赖 Google 服务的可能起不来，列表会标红并写清原因。\n")
                + t("卡住先点「帮助」看常见问题，或长按应用复制诊断。")));
        empty.setTextSize(12);
        empty.setTextColor(Tools.subTextColor(this));
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(24), 0, dp(24));
        root.addView(empty);

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
        lp.topMargin = dp(10);
        root.addView(sv, lp);
        return root;
    }

    /** 搜索历史：最多 6 个词，去重、新词在前，只存本地。 */
    private java.util.List<String> searchHist() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String raw = getSharedPreferences("ik_sandbox_ui", 0).getString("hist", "");
            if (raw != null) for (String x : raw.split("\n")) if (!x.trim().isEmpty()) out.add(x.trim());
        } catch (Throwable ignored) {}
        return out;
    }

    private void rememberSearch(String q) {
        if (q == null || q.length() < 2) return;
        java.util.List<String> h = searchHist();
        if (!h.isEmpty() && h.get(0).equals(q)) return;
        h.remove(q);
        h.add(0, q);
        while (h.size() > 6) h.remove(h.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String x : h) sb.append(x).append('\n');
        getSharedPreferences("ik_sandbox_ui", 0).edit().putString("hist", sb.toString()).apply();
        ui.post(this::refreshHist);
    }

    private void refreshHist() {
        if (histBar == null) return;
        histBar.removeAllViews();
        final java.util.List<String> h = searchHist();
        if (h.isEmpty()) {
            histBar.setVisibility(android.view.View.GONE);
            return;
        }
        histBar.setVisibility(android.view.View.VISIBLE);
        TextView lbl = new TextView(this);
        lbl.setText(t("最近搜过"));
        lbl.setTextSize(10.5f);
        lbl.setTextColor(Tools.subTextColor(this));
        lbl.setPadding(0, 0, dp(6), 0);
        histBar.addView(lbl);
        for (String w : h) {
            TextView chip = new TextView(this);
            chip.setText(w);
            chip.setTextSize(11);
            chip.setTextColor(Tools.textColor(this));
            chip.setBackground(Tools.liquidGlassCard(this, 10));
            chip.setPadding(dp(9), dp(4), dp(9), dp(4));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(6);
            chip.setLayoutParams(cp);
            chip.setOnClickListener(v -> {
                if (search != null) {
                    search.setText(w);
                    search.setSelection(w.length());
                }
            });
            histBar.addView(chip);
        }
        TextView clr = new TextView(this);
        clr.setText(t("清空"));
        clr.setTextSize(10.5f);
        clr.setTextColor(Tools.subTextColor(this));
        clr.setPadding(dp(6), dp(4), 0, dp(4));
        clr.setOnClickListener(v -> {
            getSharedPreferences("ik_sandbox_ui", 0).edit().remove("hist").apply();
            refreshHist();
        });
        histBar.addView(clr);
    }

    private void pickApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
               "application/vnd.android.package-archive","application/octet-stream"});
        // 5.6.39：允许一次选多个 APK，配方迁移时不用一个一个点
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_APK);
        } catch (Throwable t) {
            Tools.snackbar(this, t("这台手机没有可用的文件选择器"), null, null);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_APK || res != Activity.RESULT_OK || data == null) return;
        // 5.6.39：支持一次选多个 APK，串行导入（同时解包会让低内存机型更卡）
        final java.util.ArrayList<Uri> uris = new java.util.ArrayList<>();
        if (data.getClipData() != null) {
            android.content.ClipData cd = data.getClipData();
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        Tools.snackbar(this, uris.size() > 1
                ? tf(I18n.t("正在解析 %s 个安装包…"), String.valueOf(uris.size()))
                : t("正在解析安装包…"), null, null);
        new Thread(() -> {
            final StringBuilder okSb = new StringBuilder();
            int okCount = 0;
            String lastErr = null;
            // 5.6.81：多选导入时把每一条失败都记下来。原来只留「最后一条」的
            // 错误信息，选五个包坏了两个、两个原因还不一样的时候，用户只能看到
            // 其中一个——等于白丢一半信息。
            final java.util.ArrayList<String> fails = new java.util.ArrayList<>();
            SandboxStore.App lastOk = null;
            for (int i = 0; i < uris.size(); i++) {
                try {
                    SandboxStore.App app = SandboxStore.importApk(this, uris.get(i));
                    if (app != null) {
                        okCount++;
                        lastOk = app;
                        if (okSb.length() > 0) okSb.append("、");
                        okSb.append(app.label);
                    }
                } catch (Throwable t) {
                    String m = (t.getMessage() == null ? t.toString() : t.getMessage());
                    lastErr = m;
                    if (uris.size() > 1) {
                        String tag = uris.get(i).getLastPathSegment();
                        fails.add((tag == null ? ("#" + (i + 1)) : tag) + "：" + m);
                    }
                }
            }
            final int okN = okCount;
            final String okNames = okSb.toString();
            final String err = lastErr;
            final SandboxStore.App a = lastOk;
            ui.post(() -> {
                if (okN == 0) {
                    if (fails.size() > 1) {
                        StringBuilder fb = new StringBuilder(t("导入失败："));
                        int lim = Math.min(fails.size(), 3);
                        for (int i = 0; i < lim; i++) {
                            if (i > 0) fb.append("\n");
                            fb.append("· ").append(fails.get(i));
                        }
                        if (fails.size() > lim) fb.append("\n").append(tf(I18n.t("…还有 %s 条"), String.valueOf(fails.size() - lim)));
                        new AlertDialog.Builder(this)
                                .setTitle(tf(I18n.t("%s 个安装包都没进来"), String.valueOf(fails.size())))
                                .setMessage(fb.toString())
                                .setPositiveButton(t("知道了"), null)
                                .show();
                        refresh();
                        return;
                    }
                    Tools.snackbar(this, t("导入失败：") + (err == null ? t("未知原因") : err), null, null);
                } else if (okN == 1) {
                    // C 段：降级覆盖要单独说一句，否则用户以为是升级成功，打开发现存档读不回来
                    if (a != null && a.downgrade) {
                        new AlertDialog.Builder(this)
                                .setTitle(t("这次装的是更低的版本"))
                                .setMessage(tf(I18n.t("原来的版本是 %s，这次导入的是 %s。"),
                                                String.valueOf(a.oldCode), String.valueOf(a.code))
                                        + "\n" + t("沙箱是覆盖安装、原数据会留着，但新装的旧版本可能读不回旧版本的存档或数据库，表现为闪退、列表空。\n\n建议先「清数据」再打开它。"))
                                .setPositiveButton(t("知道了"), (d, w) -> askPin(a))
                                .setNeutralButton(t("直接清数据"), (d, w) -> {
                                    long freed = SandboxStore.clearData(this, a.pkg);
                                    refresh();
                                    Tools.snackbar(this, tf(I18n.t("已清掉 %s MB 数据"), String.format(java.util.Locale.US, "%.1f", freed / 1048576f)), null, null);
                                })
                                .show();
                    } else {
                        Tools.snackbar(this, tf(I18n.t("已装进沙箱：%s（同包导入会保留原数据）"), okNames), null, null);
                        if (a != null) askPin(a);
                    }
                } else {
                    String msg = tf(I18n.t("已装进沙箱 %s 个：%s"), String.valueOf(okN), okNames);
                    if (!fails.isEmpty()) {
                        StringBuilder fb = new StringBuilder(tf(I18n.t("\n%s 个没进来："), String.valueOf(fails.size())));
                        int lim = Math.min(fails.size(), 3);
                        for (int i = 0; i < lim; i++) fb.append("\n· ").append(fails.get(i));
                        msg = msg + fb;
                    } else if (err != null) {
                        msg = msg + tf(I18n.t("\n有 1 个失败：%s"), err);
                    }
                    Tools.snackbar(this, msg, null, null);
                }
                refresh();
            });
        },"sandbox-import").start();
    }

    private void refresh() {
        all = SandboxStore.list(this);
        List<SandboxStore.App> apps = all;
        long total = 0;
        for (SandboxStore.App a : apps) total += SandboxStore.dataSize(this, a.pkg);
        if (statTv != null) {
            int okCount = 0, badCount = 0;
        for (SandboxStore.App a : apps) {
            if (a.score() < 50 || a.crashCount > 0) badCount++;
            else if (a.score() >= 70) okCount++;
        }
        long cache = 0;
        for (SandboxStore.App a : apps) cache += SandboxStore.cacheSize(this, a.pkg);
        String statText = tf(I18n.t("%s 个应用 · 共占 %s MB"), apps.size(), String.format("%.1f", total / 1048576f));
        if (cache > 0) statText = statText + tf(I18n.t("（缓存 %s MB）"), String.format("%.0f", cache / 1048576f));
        if (!apps.isEmpty()) statText = statText + tf(I18n.t(" · 能跑 %s · 有问题 %s"), okCount, badCount);
        int run = SandboxRuntime.runningCount();
        if (run > 0) statText = statText + tf(I18n.t(" · 运行中 %s"), run);
        statTv.setText(statText);
        }
        firstLoad = false;
        renderRecent();
        render();
    }

    /** 最近使用横条：按上次运行时间取前 5 个，点一下就开。 */
    private void renderRecent() {
        if (recentBar == null) return;
        recentBar.removeAllViews();
        java.util.List<SandboxStore.App> rec = new java.util.ArrayList<>();
        for (SandboxStore.App a : all) if (a.lastRunAt > 0) rec.add(a);
        java.util.Collections.sort(rec, (x, y) -> x.lastRunAt > y.lastRunAt ? -1 : (x.lastRunAt == y.lastRunAt ? 0 : 1));
        int n = Math.min(5, rec.size());
        if (n == 0) return;
        TextView tag = new TextView(this);
        tag.setText(t("最近"));
        tag.setTextSize(10.5f);
        tag.setTextColor(Tools.subTextColor(this));
        tag.setPadding(0, dp(6), dp(6), 0);
        recentBar.addView(tag);
        for (int i = 0; i < n; i++) {
            final SandboxStore.App a = rec.get(i);
            LinearLayout chip = new LinearLayout(this);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(8), dp(4), dp(10), dp(4));
            chip.setBackground(Tools.liquidGlassCard(this, 12));
            {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(a.icon != null ? a.icon : SandboxStore.placeholder(a.label));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(18), dp(18));
                ilp.rightMargin = dp(6);
                chip.addView(iv, ilp);
            }
            TextView tv = new TextView(this);
            tv.setText(a.label.length() > 8 ? a.label.substring(0, 8) +"…" : a.label);
            tv.setTextSize(11);
            tv.setTextColor(Tools.textColor(this));
            chip.addView(tv);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.rightMargin = dp(8);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(v -> launch(a));
            recentBar.addView(chip);
        }
    }

    /** 按搜索框过滤后重画列表。 */
    private void render() {
        String q = search == null ?"" : search.getText().toString().trim().toLowerCase();
        rememberSearch(q);
        list.removeAllViews();
        if (firstLoad) {
            for (int i = 0; i < 3; i++) list.addView(skeleton());
            empty.setVisibility(View.GONE);
            return;
        }
        java.util.List<SandboxStore.App> pool = new java.util.ArrayList<>();
        for (SandboxStore.App a : all) {
            if (filter == 1 && !(a.score() >= 70 && a.crashCount == 0
                    && (a.lastError == null || a.lastError.isEmpty()))) continue;
            if (filter == 2 && !(a.score() < 50 || a.crashCount > 0
                    || (a.lastError != null && !a.lastError.isEmpty()))) continue;
            if (filter == 3 && a.crashCount <= 0) continue;
            if (filter == 4 && a.installedAt < System.currentTimeMillis() - 7L * 86400000L) continue;
            // 5.6.93：休眠档。装了一堆「半年没点」比「崩溃过」更常见，但以前只能靠记忆判断
            if (filter == 5 && a.idleDays < 30) continue;
            pool.add(a);
        }
        if (sortBy == 1) {
            java.util.Collections.sort(pool, (x, y) -> x.label.compareToIgnoreCase(y.label));
        } else if (sortBy == 2) {
            java.util.Collections.sort(pool, (x, y) -> x.size > y.size ? -1 : (x.size == y.size ? 0 : 1));
        } else if (sortBy == 3) {
            java.util.Collections.sort(pool, (x, y) -> x.installedAt > y.installedAt ? -1
                    : (x.installedAt == y.installedAt ? 0 : 1));
        } else if (sortBy == 4) {
            // 崩得多的排前面：同一批应用里先把「反复起不来」的挑出来，不用一页页翻红字
            java.util.Collections.sort(pool, (x, y) -> y.crashCount - x.crashCount);
        } else if (sortBy == 5) {
            // 启动慢的排前面，没启动过的（0）排最后
            java.util.Collections.sort(pool, (x, y) -> Long.compare(y.lastStartMs, x.lastStartMs));
        } else if (sortBy == 6) {
            // 最近打开过谁：想接着用昨天那个，不用在几百个名字里翻
            java.util.Collections.sort(pool, (x, y) -> Long.compare(y.lastRunAt, x.lastRunAt));
        }
        final String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");
        java.util.List<SandboxStore.App> hit = new java.util.ArrayList<>();
        for (SandboxStore.App a : pool) {
            boolean ok = true;
            for (String w : words) {
                String name = a.label.toLowerCase();
                String pkg = a.pkg.toLowerCase();
                String ver = a.ver == null ? "" : a.ver.toLowerCase();
                if (!name.contains(w) && !pkg.contains(w) && !ver.contains(w)) { ok = false; break; }
            }
            if (!ok) continue;
            hit.add(a);
        }
        int shown = 0;
        int limit = Math.min(shownLimit, hit.size());
        for (int i = 0; i < limit; i++) {
            list.addView(row(hit.get(i)));
            shown++;
        }
        if (hit.size() > limit) {
            TextView more = pillMini(tf(I18n.t("加载更多 · 还有 %s 个"), hit.size() - limit));
            more.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
            mp.topMargin = dp(2);
            more.setLayoutParams(mp);
            more.setOnClickListener(v -> {
                shownLimit = Math.min(shownLimit + PAGE, hit.size());
                render();
            });
            list.addView(more);
        }
        if (filter != 0 && shown == 0 && hit.isEmpty() && !all.isEmpty() && q.isEmpty()) {
            empty.setText(t(filter == 1 ?t("现在没有「能跑」的应用：跑通过的才进这一档\n点「更多」里改回「全部」看看")
                    : filter == 3 ? t("这里一个都没崩过，挺稳\n点「更多」里改回「全部」看看")
                    :t("现在没有「有问题」的应用，好事\n点「更多」里改回「全部」看看")));
        } else
        empty.setText(all.isEmpty()
                ? t("三步：① 点「选 APK 装进沙箱」 ② 等它装好 ③ 点应用直接跑\n"
                  + t("只跑普通应用；带原生库 / 要多进程 / 依赖 Google 服务的可能起不来，列表会标红并写清原因。\n")
                  + t("卡住先点「帮助」看常见问题，或长按应用复制诊断。"))
                : tf(I18n.t("没有匹配「%s」的应用"), q));
        empty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
        if (shown == 0 && !q.isEmpty()) {
            empty.setText(tf(I18n.t("没有匹配「%s」的应用\n点搜索框右边的 × 清掉关键字再看"), q));
        }
    }

    private View row(final SandboxStore.App a) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(compact ? 9 : 12), dp(compact ? 8 : 12),
                dp(compact ? 9 : 12), dp(compact ? 7 : 10));
        card.setBackground(Tools.liquidGlassCard(this, compact ? 13 : 16));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(compact ? 6 : 10);
        card.setLayoutParams(clp);
        // 无障碍：读屏时读「名字 · 状态 · 版本」，而不是把图标和一堆碎片念一遍
        card.setContentDescription(tf(I18n.t("%s · %s · 版本 %s"), a.label, stateWord(a),
                a.ver.isEmpty() ? t("未知") : a.ver));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView iv = new ImageView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                dp(compact ? 30 : 42), dp(compact ? 30 : 42));
        ilp.rightMargin = dp(compact ? 7 : 10);
        iv.setLayoutParams(ilp);
        Bitmap icon = a.icon;
        if (icon == null) icon = SandboxStore.placeholder(a.label);
        iv.setImageBitmap(icon);
        top.addView(iv);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = new TextView(this);
        dot.setText("●");
        dot.setTextSize(9);
        dot.setTextColor(stateColor(a));
        dot.setPadding(0, 0, dp(4), dp(1));
        nameRow.addView(dot);
        TextView name = new TextView(this);
        name.setText(a.label);
        name.setTextSize(14.5f);
        name.setTextColor(Tools.textColor(this));
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nameRow.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        if (SandboxRuntime.isRunning(a.pkg)) {
            TextView runTag = new TextView(this);
            runTag.setText(t("运行中"));
            runTag.setTextSize(9.5f);
            runTag.setTextColor(0xFF66D9A0);
            runTag.setPadding(dp(6), 0, 0, 0);
            nameRow.addView(runTag);
        }
        if (a.frozen) {
            TextView fzTag = new TextView(this);
            fzTag.setText(t("已冻结"));
            fzTag.setTextSize(9.5f);
            fzTag.setTextColor(0xFF8AB4F8);
            fzTag.setPadding(dp(6), 0, 0, 0);
            nameRow.addView(fzTag);
        } else if (SandboxStore.dormant(this, a)) {
            TextView slTag = new TextView(this);
            slTag.setText(t("已休眠"));
            slTag.setTextSize(9.5f);
            slTag.setTextColor(0xFFB0B7C3);
            slTag.setPadding(dp(6), 0, 0, 0);
            nameRow.addView(slTag);
        }
        if (a.secure) {
            TextView scTag = new TextView(this);
            scTag.setText("🔒");
            scTag.setTextSize(9.5f);
            scTag.setPadding(dp(6), 0, 0, 0);
            nameRow.addView(scTag);
        }
        if (a.pinned) {
            TextView pinTag = new TextView(this);
            pinTag.setText(t("置顶"));
            pinTag.setTextSize(9.5f);
            pinTag.setTextColor(Tools.accentColor(this));
            pinTag.setPadding(dp(6), 0, 0, 0);
            nameRow.addView(pinTag);
        }
        if (multi && sel.contains(a.pkg)) {
            TextView ck = new TextView(this);
            ck.setText("✓");
            ck.setTextSize(13);
            ck.setTextColor(Tools.accentColor(this));
            ck.setPadding(dp(6), 0, 0, 0);
            nameRow.addView(ck);
        }
        mid.addView(nameRow);
        TextView meta = new TextView(this);
        meta.setText(tf(I18n.t("%s · %s · %s MB（沙箱占 %s MB） · target %s · 兼容 %s 分（%s）"),
                a.pkg, a.ver.isEmpty() ?"?" : a.ver, String.format("%.1f", a.size / 1048576f),
                String.format("%.1f", SandboxStore.dataSize(this, a.pkg) / 1048576f),
                a.targetSdk, a.score(), a.scoreWord()));
        StringBuilder mtext = new StringBuilder(meta.getText());
        if (a.lastStartMs > 0) {
            mtext.append(" · ").append(tf(I18n.t("上次启动 %s ms"), String.valueOf(a.lastStartMs)));
        }
        if (a.crashCount > 0) {
            mtext.append(" · ").append(tf(I18n.t("崩过 %s 次"), String.valueOf(a.crashCount)));
        }
        String delta = startDelta(a);
        if (!delta.isEmpty()) mtext.append(" · ").append(delta);
        String ago = agoShort(a.lastRunAt);
        if (!ago.isEmpty()) mtext.append(" · ").append(ago);
        meta.setText(mtext.toString());
        meta.setTextSize(compact ? 9.5f : 10.5f);
        meta.setTextColor(Tools.subTextColor(this));
        meta.setPadding(0, dp(compact ? 1 : 3), 0, 0);
        meta.setMaxLines(compact ? 1 : 2);
        if (compact) meta.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        mid.addView(meta);
        String why = a.why();
        if (!why.isEmpty()) {
            TextView warn = new TextView(this);
            warn.setText("⚠ " + why);
            warn.setTextSize(10.5f);
            warn.setTextColor(0xFFFFC46B);
            warn.setPadding(0, dp(3), 0, 0);
            mid.addView(warn);
        }
        if (a.lastError != null && !a.lastError.isEmpty()) {
            TextView err = new TextView(this);
            err.setText(t("上次没起来：") + a.lastError);
            err.setTextSize(10.5f);
            err.setTextColor(0xFFFF8A80);
            err.setMaxLines(2);
            err.setEllipsize(android.text.TextUtils.TruncateAt.END);
            err.setPadding(0, dp(3), 0, 0);
            mid.addView(err);
        }
        top.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

        card.addView(top);

        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.END);
        acts.setPadding(0, dp(8), 0, 0);

        TextView open = pill(t("打开"));
        open.setOnClickListener(v -> launch(a));
        acts.addView(open);

        TextView pin = pill(t("建桌面图标"));
        pin.setOnClickListener(v -> pinShortcut(a));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = dp(8);
        pin.setLayoutParams(plp);
        acts.addView(pin);

        TextView del = pill(t("删除"));
        del.setTextColor(0xFFFF8A80);
        del.setOnClickListener(v -> confirmDelete(a));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = dp(8);
        del.setLayoutParams(dlp);
        acts.addView(del);

        if (multi || compact) acts.setVisibility(View.GONE);
        card.addView(acts);
        card.setOnClickListener(v -> {
            if (multi) { toggleSel(a.pkg); return; }
            launch(a);
        });
        card.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            if (multi) { toggleSel(a.pkg); return true; }
            showRowMenu(a);
            return true;
        });
        Tools.addPressAnimation(card);
        if (multi && sel.contains(a.pkg)) card.setAlpha(0.75f);
        return card;
    }

    /** 列表里的涨跌提示：只写方向与毫秒差，不重复整段耗时 */
    private String startDelta(SandboxStore.App a) {
        long[] xs = parseStarts(a.starts);
        if (xs.length < 2) return "";
        long d = xs[0] - xs[1];
        if (Math.abs(d) < 50) return "";
        return d > 0 ? tf(I18n.t("比上次慢 %s ms"), String.valueOf(d))
                : tf(I18n.t("比上次快 %s ms"), String.valueOf(-d));
    }

    /** 5.6.93：时间戳对人没用，「3 小时前打开」才好判断这个应用还新不新。 */
    private String agoShort(long ms) {
        if (ms <= 0) return "";
        long d = System.currentTimeMillis() - ms;
        if (d < 60000L) return t("刚刚打开");
        long min = d / 60000L;
        if (min < 60) return tf(I18n.t("%s 分钟前打开"), String.valueOf(min));
        long h = min / 60;
        if (h < 24) return tf(I18n.t("%s 小时前打开"), String.valueOf(h));
        long day = h / 24;
        if (day < 30) return tf(I18n.t("%s 天前打开"), String.valueOf(day));
        return tf(I18n.t("%s 个月前打开"), String.valueOf(day / 30));
    }

    /** 最近真的用过哪几个：一屏看完，可整段复制，不必按排序一页页翻。 */
    private void showRecentRank() {
        java.util.List<SandboxStore.App> l = new java.util.ArrayList<>(all);
        l.sort((x, y) -> Long.compare(y.lastRunAt, x.lastRunAt));
        int n = 0;
        StringBuilder sb = new StringBuilder();
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (SandboxStore.App a : l) {
            if (a.lastRunAt <= 0) continue;
            if (n >= 10) break;
            n++;
            String line = a.label + " · " + agoShort(a.lastRunAt)
                    + tf(I18n.t(" · 打开 %s 次"), String.valueOf(a.runCount))
                    + (a.crashCount > 0 ? tf(I18n.t(" · 崩过 %s 次"), String.valueOf(a.crashCount)) : "");
            sb.append(n).append(". ").append(line).append('\n');
            labels.add(line);
        }
        if (labels.isEmpty()) {
            Tools.snackbar(this, t("还没有打开记录，进一个应用再回来"), null, null);
            return;
        }
        final String text = t("最近打开（前 10）\n") + sb;
        new AlertDialog.Builder(this)
                .setTitle(t("最近打开排行"))
                .setMessage(text)
                .setPositiveButton(t("复制"), (d, w) -> {
                    copyText(text);
                    Tools.snackbar(this, t("已复制"), null, null);
                })
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    private long[] parseStarts(String raw) {
        if (raw == null || raw.isEmpty()) return new long[0];
        String[] ps = raw.split(",");
        java.util.ArrayList<Long> out = new java.util.ArrayList<>();
        for (String p : ps) {
            if (p.isEmpty()) continue;
            try {
                out.add(Long.parseLong(p.substring(0, p.length() - 1)));
            } catch (Throwable ignored) {}
        }
        long[] r = new long[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** 绿=跑过没崩，黄=崩过一次，红=评分低，灰=还没跑过。 */
    private boolean tooNew(SandboxStore.App a) {
        return a.minSdk > 0 && a.minSdk > android.os.Build.VERSION.SDK_INT;
    }

    private int stateColor(SandboxStore.App a) {
        if (tooNew(a)) return 0xFFFF6B6B;
        if (a.score() < 50 || a.crashCount >= 2) return 0xFFFF6B6B;
        if (a.crashCount > 0 || (a.lastError != null && !a.lastError.isEmpty())) return 0xFFFFC46B;
        if (a.runCount > 0) return 0xFF66D9A0;
        return 0xFF6B7280;
    }

    private void showRowMenu(final SandboxStore.App a) {
        // 5.6.40：能回到上次那一页（应用内二级页当首页用的时候很省事）
        boolean hasLast = a.lastCls != null && !a.lastCls.isEmpty() && !a.lastCls.equals(a.launch);
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        list.add(a.pinned ? t("取消置顶") : t("置顶"));
        list.add(t("重命名"));
        if (hasLast) list.add(t("从上次的页面继续"));
        list.add(a.incognito ? t("关闭无痕（退出不清缓存）") : t("开启无痕（退出清缓存）"));
        list.add(a.secure ? t("关闭隐私模式（允许截屏）") : t("开启隐私模式（禁止截屏）"));
        list.add(a.frozen ? t("解冻") : t("冻结（释放内存）"));
        list.add(t("应用信息"));
        list.add(t("活动时间线"));
        list.add(t("诊断信息"));
        list.add(t("复制包名"));
        list.add(t("复制版本号"));
        list.add(t("导出 APK"));
        list.add(t("分享 APK"));
        list.add(t("清除应用数据"));
        list.add(t("多选管理"));
        list.add(t("删除"));
        final String[] items = list.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setItems(items, (d, w) -> {
                    int i = 0;
                    if (w == i++) {
                        SandboxStore.setPinned(this, a.pkg, !a.pinned);
                        refresh();
                        Tools.snackbar(this, a.pinned ?t("已取消置顶") :t("已置顶"), null, null);
                    } else if (w == i++) {
                        askRename(a);
                    } else if (hasLast && w == i++) {
                        startSandboxAt(a, a.lastCls);
                    } else if (w == i++) {
                        SandboxStore.setIncognito(this, a.pkg, !a.incognito);
                        refresh();
                        Tools.snackbar(this, a.incognito
                                ? t("无痕已关闭：退出后缓存留着，下次开更快")
                                : t("无痕已开启：退出后自动清缓存与网页数据"), null, null);
                    } else if (w == i++) {
                        SandboxStore.setSecure(this, a.pkg, !a.secure);
                        refresh();
                        Tools.snackbar(this, a.secure
                                ? t("隐私模式已关：可以截屏了")
                                : t("隐私模式已开：下次打开禁止截屏，最近任务不留预览"), null, null);
                    } else if (w == i++) {
                        freezeToggle(a);
                    } else if (w == i++) {
                        showInfo(a);
                    } else if (w == i++) {
                        showTimeline(a);
                    } else if (w == i++) {
                        showDiag(a);
                    } else if (w == i++) {
                        copyText(a.pkg);
                        Tools.snackbar(this, t("包名已复制"), null, null);
                    } else if (w == i++) {
                        String v = (a.ver == null || a.ver.isEmpty() ? "?" : a.ver);
                        copyText(a.pkg + " " + v);
                        Tools.snackbar(this, tf(I18n.t("已复制 %s"), a.pkg + " " + v), null, null);
                    } else if (w == i++) {
                        exportApk(a);
                    } else if (w == i++) {
                        shareApk(a);
                    } else if (w == i++) {
                        confirmClearData(a);
                    } else if (w == i++) {
                        toggleMulti();
                    } else {
                        confirmDelete(a);
                    }
                }).show();
    }

    /**
     * 活动时间线（5.6.92）：最近 12 次「启动 / 崩溃」的时间点 + 最近 8 次启动耗时走势。
     * 用来回答「它是从什么时候开始崩的」「装完第一次慢不慢」，比只给一个 lastError 有用。
     */
    private void showTimeline(final SandboxStore.App a) {
        StringBuilder sb = new StringBuilder();
        sb.append(tf(I18n.t("累计打开 %s 次，崩过 %s 次"), String.valueOf(a.runCount), String.valueOf(a.crashCount)))
          .append('\n');
        String trend = SandboxStore.startTrend(a);
        if (!trend.isEmpty()) sb.append(t("启动趋势：")).append(trend).append('\n');
        String tl = SandboxStore.timelineText(a);
        if (tl.isEmpty()) {
            sb.append('\n').append(t("还没有启动记录，打开一次再回来看。"));
        } else {
            sb.append('\n').append(t("最近事件：")).append('\n').append(tl);
        }
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("活动时间线 · %s"), a.label))
                .setMessage(sb.toString())
                .setPositiveButton(t("复制"), (d, w) -> {
                    copyText(sb.toString());
                    Tools.snackbar(this, t("已复制"), null, null);
                })
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    /** 5.6.87：改显示名。名字只是标签，包名、数据、存档都不动。 */
    private void askRename(final SandboxStore.App a) {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setText(a.label);
        et.setSingleLine(true);
        et.setSelection(et.getText().length());
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this)
                .setTitle(t("改个名字"))
                .setView(et)
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("保存"), (d, w) -> {
                    String v = et.getText().toString().trim();
                    if (v.isEmpty()) { Tools.snackbar(this, t("名字不能为空"), null, null); return; }
                    SandboxStore.setLabel(this, a.pkg, v);
                    refresh();
                    Tools.snackbar(this, tf(I18n.t("已改名为「%s」"), v), null, null);
                }).show();
    }

    /**
     * 5.6.87：把沙箱里的 apk 导出去。
     * 以前装进沙箱的包只进不出——想发同事、想留个备份，只能去翻文件管理器找私有目录（普通文件管理器还进不去）。
     */
    private void exportApk(final SandboxStore.App a) {
        new Thread(() -> {
            java.io.File src = new java.io.File(a.apk);
            String msg;
            if (!src.isFile()) {
                msg = t("这个应用的 APK 已经不在了（可能被清过）");
            } else {
                java.io.File dir = new java.io.File(android.os.Environment.getExternalStorageDirectory(),
                        "Download/IK工具箱/虚拟机导出");
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    msg = t("导出失败：Download/IK工具箱 写不进去");
                } else {
                    String base = (a.label == null || a.label.isEmpty() ? a.pkg : a.label)
                            .replaceAll("[\\\\/:*?\"<>|]", "_");
                    java.io.File dst = new java.io.File(dir, base + "-" + a.ver + ".apk");
                    try {
                        java.io.FileInputStream in = new java.io.FileInputStream(src);
                        java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                        byte[] b = new byte[65536];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                        try { in.close(); } catch (Throwable ignored) {}
                        try { out.close(); } catch (Throwable ignored) {}
                        msg = tf(I18n.t("已导出 %s（%.1f MB）"), dst.getName(), dst.length() / 1048576f);
                    } catch (Throwable e) {
                        msg = tf(I18n.t("导出失败：%s"), String.valueOf(e.getMessage()));
                    }
                }
            }
            final String m = msg;
            runOnUiThread(() -> Tools.snackbar(this, m, t("复制路径"), () -> {
                copyText(android.os.Environment.getExternalStorageDirectory()
                        + "/Download/IK工具箱/虚拟机导出");
            }));
        }, "sb-export").start();
    }

    /** 5.6.87：「更多 → 启动最慢」：谁拖时间一目了然，不用一个个点进详情。 */
    private void showSlowStart() {
        java.util.List<SandboxStore.App> pool = new java.util.ArrayList<>();
        for (SandboxStore.App a : all) if (a.lastStartMs > 0) pool.add(a);
        if (pool.isEmpty()) {
            Tools.snackbar(this, t("还没有启动记录：先任意打开一个应用再回来"), null, null);
            return;
        }
        java.util.Collections.sort(pool, (x, y) -> x.lastStartMs > y.lastStartMs ? -1
                : (x.lastStartMs == y.lastStartMs ? 0 : 1));
        StringBuilder sb = new StringBuilder();
        int n = Math.min(8, pool.size());
        for (int i = 0; i < n; i++) {
            SandboxStore.App a = pool.get(i);
            sb.append(i + 1).append(". ").append(a.label)
              .append(" · ").append(a.lastStartMs).append(t(" ms"))
              .append(a.lastCold ? t(" · 冷启动") : t(" · 热启动"));
            if (a.lastFrameMs > 0) sb.append(t(" · 首帧 ")).append(a.lastFrameMs).append(t(" ms"));
            sb.append("\n");
        }
        final String text = sb.toString().trim();
        new AlertDialog.Builder(this)
                .setTitle(t("启动最慢的几个"))
                .setMessage(text)
                .setNegativeButton(t("关闭"), null)
                .setPositiveButton(t("复制"), (d, w) -> {
                    copyText(text);
                    Tools.snackbar(this, t("已复制"), null, null);
                }).show();
    }

    /** 冻结 / 解冻（165 / 166）：冻结只放掉加载器与句柄，APK 与数据一分不动。 */
    private void freezeToggle(final SandboxStore.App a) {
        if (a.frozen) {
            SandboxStore.setFrozen(this, a.pkg, false);
            refresh();
            Tools.snackbar(this, t("已解冻，下次打开会重新加载"), null, null);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("冻结「%s」？"), a.label))
                .setMessage(t("冻结会把它的类加载器和占用的句柄放掉，数据、登录态、存档都保留。") + "\n"
                        + t("再点开会自动解冻，只是那次启动会慢一点。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("冻结"), (d, w) -> {
                    SandboxRuntime.forget(a.pkg);
                    SandboxStore.setFrozen(this, a.pkg, true);
                    refresh();
                    Tools.snackbar(this, t("已冻结：内存和句柄已释放，数据保留"), null, null);
                })
                .show();
    }

    /** 从指定页面启动（走「上次的页面继续」时用）。 */
    private void startSandboxAt(SandboxStore.App a, String cls) {
        if (a.frozen) SandboxStore.setFrozen(this, a.pkg, false);
        SandboxStore.markRun(this, a.pkg);
        try {
            Intent i = new Intent(this, SandboxEntryActivity.class);
            i.putExtra("pkg", a.pkg);
            i.putExtra("cls", cls);
            startActivity(i);
        } catch (Throwable t) {
            Tools.snackbar(this, t("启动失败：") + t, null, null);
        }
    }

    private void toggleMulti() {
        multi = !multi;
        if (!multi) sel.clear();
        if (multiBtn != null) multiBtn.setText(multi ?t("退出多选") :t("多选"));
        render();
    }

    private void toggleSel(String pkg) {
        if (sel.contains(pkg)) sel.remove(pkg); else sel.add(pkg);
        if (multiBtn != null) multiBtn.setText(sel.isEmpty() ?t("退出多选") :t("退出多选 · 已选 ") + sel.size());
        render();
        if (!sel.isEmpty()) {
            Tools.snackbar(this, tf(I18n.t("已选 %s 个"), sel.size()), t("批量…"), this::batchMenu);
        }
    }

    /** 多选以前只能批量删——「装了一批要全导出」「清理时想全冻结」都得一个个点。这里补齐。 */
    private void batchMenu() {
        if (sel.isEmpty()) return;
        final String[] items = {
                t("删除（进回收站）"), t("导出 APK"), t("置顶"), t("取消置顶"),
                t("冻结"), t("解冻"), t("建桌面图标"), t("复制包名")
        };
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("已选 %s 个 · 批量操作"), String.valueOf(sel.size())))
                .setItems(items, (d, w) -> {
                    if (w == 0) { confirmDeleteSel(); return; }
                    if (w == 1) { exportSel(); return; }
                    java.util.List<String> ps = new java.util.ArrayList<>(sel);
                    if (w == 2 || w == 3) {
                        boolean pin = w == 2;
                        for (String pkg : ps) SandboxStore.setPinned(this, pkg, pin);
                        Tools.snackbar(this, tf(I18n.t("已置顶 %s 个"), String.valueOf(ps.size())), null, null);
                    } else if (w == 4 || w == 5) {
                        boolean fz = w == 4;
                        for (String pkg : ps) SandboxStore.setFrozen(this, pkg, fz);
                        Tools.snackbar(this, tf(I18n.t("已处理 %s 个"), String.valueOf(ps.size())), null, null);
                    } else if (w == 6) {
                        int ok = 0;
                        for (SandboxStore.App a : all) {
                            if (!sel.contains(a.pkg)) continue;
                            try {
                                if (Shortcuts.install(this, a.pkg, a.label, a.launch, a.icon)) ok++;
                            } catch (Throwable ignored) {}
                        }
                        Tools.snackbar(this, tf(I18n.t("已请求添加 %s 个图标，去桌面确认"), String.valueOf(ok)), null, null);
                    } else if (w == 7) {
                        // 报 Bug 时对方要的就是一串包名，一个个长按复制太慢
                        StringBuilder sb = new StringBuilder();
                        for (SandboxStore.App a : all) if (sel.contains(a.pkg)) sb.append(a.pkg).append('\n');
                        copyText(sb.toString().trim());
                        Tools.snackbar(this, tf(I18n.t("已复制 %s 个包名"), String.valueOf(sel.size())), null, null);
                    }
                    sel.clear();
                    multi = false;
                    if (multiBtn != null) multiBtn.setText(t("多选"));
                    refresh();
                }).show();
    }

    /** 批量导出：一个线程拷完再报一次总数，不逐条弹 snackbar 刷屏 */
    private void exportSel() {
        final java.util.List<SandboxStore.App> picks = new java.util.ArrayList<>();
        for (SandboxStore.App a : all) if (sel.contains(a.pkg)) picks.add(a);
        if (picks.isEmpty()) return;
        new Thread(() -> {
            java.io.File dir = new java.io.File(android.os.Environment.getExternalStorageDirectory(),
                    "Download/IK工具箱/虚拟机导出");
            int ok = 0, miss = 0;
            if (!dir.isDirectory() && !dir.mkdirs()) {
                runOnUiThread(() -> Tools.snackbar(this, t("导出失败：Download/IK工具箱 写不进去"), null, null));
                return;
            }
            for (SandboxStore.App a : picks) {
                java.io.File src = new java.io.File(a.apk);
                if (!src.isFile()) { miss++; continue; }
                String base = (a.label == null || a.label.isEmpty() ? a.pkg : a.label)
                        .replaceAll("[\\/:*?\"<>|]", "_");
                java.io.File dst = new java.io.File(dir, base + "-" + a.ver + ".apk");
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(src);
                    java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    try { in.close(); } catch (Throwable ignored) {}
                    try { out.close(); } catch (Throwable ignored) {}
                    ok++;
                } catch (Throwable e) { miss++; }
            }
            final int fok = ok, fmiss = miss;
            runOnUiThread(() -> {
                Tools.snackbar(this, fmiss == 0
                        ? tf(I18n.t("已导出 %s 个到 虚拟机导出/"), String.valueOf(fok))
                        : tf(I18n.t("导出 %s 个，%s 个没成（APK 不在了或写不进）"),
                             String.valueOf(fok), String.valueOf(fmiss)), null, null);
                sel.clear();
                multi = false;
                if (multiBtn != null) multiBtn.setText(t("多选"));
                refresh();
            });
        }, "sb-export-sel").start();
    }

    private void confirmDeleteSel() {
        if (sel.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("删除 %s 个沙箱应用？"), sel.size()))
                .setMessage(t("只删沙箱里的那一份，系统里原本没装它。\n要恢复可以重新选 APK 装进来。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("删除"), (d, w) -> {
                    for (String p : new java.util.ArrayList<>(sel)) { SandboxStore.trash(this, p); SandboxRuntime.forget(p); }
                    sel.clear();
                    multi = false;
                    if (multiBtn != null) multiBtn.setText(t("多选"));
                    refresh();
                }).show();
    }

    private void showFaq() {
        String text = t("① 为什么装不上？\n")
                + t("· 选的是分卷 APK（.apks / .xapk）——本版只吃单个 .apk\n")
                + t("· 包名和沙箱里已有的重了——先在列表删掉旧的\n\n")
                + t("② 为什么点开没反应 / 白屏？\n")
                + t("· 它带自己的 .so 原生库，或做了签名/目录校验，发现不在系统安装目录就退出\n")
                + t("· 需要多进程、依赖 Google 服务、或用了加固壳\n")
                + t("长按这一项 →「诊断信息」，最下面的原因就是它挂在哪一步。\n\n")
                + t("③ 换了字体大小/深色模式，沙箱里没跟着变？\n")
                + t("· 本版会在宿主配置变化后重建沙箱资源；如果还是旧的，退出重进这个应用。\n\n")
                + t("④ 「建桌面图标」建出来的图标打不开？\n")
                + t("· 图标走 iksandbox:// 协议，得先把 IK 本体留在后台别被系统清掉。\n\n")
                + t("⑤ 沙箱占多少空间？\n")
                + t("· 每个应用独立目录，列表里写着「沙箱占」。删掉就回收，回收站还能捞回来。\n\n")
                + t("⑥ 能不能同时开两个应用？\n")
                + t("· 本版单栈：A 跳到 B 可以，但不能同时在两个窗口里跑；多开要改数据目录与 Provider 安装路径，还没做。") + "\n\n"
                + t("⑦ 这只是虚拟机，不是安全容器") + "\n"
                + t("· 沙箱应用和 IK 跑在同一个进程、同一个 uid 下，只做了文件命名空间隔离；") + "\n"
                + t("· 密码、证件照这类敏感东西别只靠沙箱藏。") + "\n\n"
                + t("⑧ 无痕有什么用？") + "\n"
                + t("· 长按应用 →「开启无痕」，退出后自动清掉缓存和网页数据（登录态保留）；") + "\n"
                + t("· 想让登录态也没，配合「清除应用数据」用。");
        new AlertDialog.Builder(this)
                .setTitle(t("虚拟机 · 常见问题"))
                .setMessage(t(text))
                .setNegativeButton(t("关闭"), null)
                .setPositiveButton(t("复制"), (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("faq", text));
                    Tools.snackbar(this, t("已复制"), null, null);
                }).show();
    }

    /** 首屏还没读完目录时的占位卡，比空白屏不吓人。 */
    private View skeleton() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(10);
        card.setLayoutParams(clp);
        View l1 = new View(this);
        l1.setBackgroundColor(0x22FFFFFF);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(dp(120), dp(13));
        card.addView(l1, lp1);
        View l2 = new View(this);
        l2.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-1, dp(10));
        lp2.topMargin = dp(8);
        card.addView(l2, lp2);
        View l3 = new View(this);
        l3.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(dp(180), dp(10));
        lp3.topMargin = dp(6);
        card.addView(l3, lp3);
        return card;
    }

    private TextView pillMini(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11.5f);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        t.setBackground(Tools.liquidGlassCard(this, 11));
        return t;
    }

    /** 从本机已安装应用里挑一个进沙箱，省得先去文件管理器找 APK。 */
    private void pickInstalled() {
        final java.util.List<android.content.pm.ApplicationInfo> apps = new java.util.ArrayList<>();
        final java.util.List<String> names = new java.util.ArrayList<>();
        for (android.content.pm.ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
            if (ai.packageName.equals(getPackageName())) continue;
            if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            apps.add(ai);
            names.add(String.valueOf(ai.loadLabel(getPackageManager())) +"\n" + ai.packageName);
        }
        if (apps.isEmpty()) {
            Tools.snackbar(this, t("这台机器上没有第三方应用可选"), null, null);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(t("从已装应用里挑一个进沙箱"))
                .setItems(names.toArray(new String[0]), (d, which) -> importFrom(apps.get(which)))
                .show();
    }

    private void importFrom(final android.content.pm.ApplicationInfo ai) {
        Tools.snackbar(this, tf(I18n.t("正在拷贝 %s…"), ai.loadLabel(getPackageManager())), null, null);
        new Thread(() -> {
            String err = null;
            SandboxStore.App app = null;
            try {
                app = SandboxStore.importInstalled(this, ai.sourceDir);
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String e = err;
            final SandboxStore.App a = app;
            ui.post(() -> {
                Tools.snackbar(this, e != null ?t("导入失败：") + e :t("已装进沙箱：") + a.label, null, null);
                refresh();
                if (e == null && a != null) askPin(a);
            });
        },"sandbox-import").start();
    }

    private void showMore() {
        int trashCount = SandboxStore.trashList(this).size();
        final String[] items = {
               t("筛选：") + filterWord(),
               t("排序：") + sortWord(),
               trashCount > 0 ? tf(I18n.t("回收站（%s 个·%.1f MB）"), String.valueOf(trashCount),
                        SandboxStore.trashSize(this) / 1048576f) : t("回收站（空）"),
               t("清沙箱缓存"),
               t("清理残留锁文件"),
               SandboxRuntime.runningCount() > 0
                       ? tf(I18n.t("停止全部运行中的沙箱（%s 个）"), SandboxRuntime.runningCount())
                       : t("停止全部运行中的沙箱（没有在跑的）"),
               tf(I18n.t("自动休眠：%s（30 天未用标「已休眠」）"), SandboxStore.autoSleep(this) ? t("开") : t("关")),
               t("导出清单（JSON）"),
               t("导出全部诊断"),
               t("校验全部完整性"),
               tf(I18n.t("请求回传记录（%s 条）"), String.valueOf(SandboxStore.asks(this).size())),
               t("存储占用排行"),
               t("启动最慢的几个"),
               frozenCount() > 0
                       ? tf(I18n.t("解除全部冻结（%s 个）"), String.valueOf(frozenCount()))
                       : t("解除全部冻结（没有冻结的）"),
               t("最近打开排行"),
               t("清空全部")
        };
        new AlertDialog.Builder(this)
                .setTitle(t("虚拟机 · 更多"))
                .setItems(items, (d, w) -> {
                    if (w == 0) pickFilter();
                    else if (w == 1) pickSort();
                    else if (w == 2) openTrash();
                    else if (w == 3) clearSandboxCache();
                    else if (w == 4) cleanStaleAll();
                    else if (w == 5) stopAllSandbox();
                    else if (w == 6) toggleAutoSleep();
                    else if (w == 7) exportManifest();
                    else if (w == 8) exportAllDiag();
                    else if (w == 9) verifyAll();
                    else if (w == 10) openAsks();
                    else if (w == 11) showStorageRank();
                    else if (w == 12) showSlowStart();
                    else if (w == 13) unfreezeAll();
                    else if (w == 14) showRecentRank();
                    else clearAll();
                }).show();
    }

    /**
     * D 段：请求回传记录。沙箱里点「选图片 / 拍照 / 登录回跳 / 应用内二级页」全靠 requestCode 回传，
     * 断了的表现就是「点了没反应」「回来还是已取消」。这里把发起→登记→回传/取消/超时串起来给人看。
     */
    private void openAsks() {
        final java.util.List<String> all = SandboxStore.asks(this);
        if (all.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle(t("请求回传记录"))
                    .setMessage(t("还没有记录。\n\n沙箱里操作一次「选图片」「拍照」「分享回跳」或打开应用内二级页，这里就会出现一条：谁发起、请求码多少、有没有收到结果。"))
                    .setPositiveButton(t("知道了"), null)
                    .show();
            return;
        }
        int n = Math.min(all.size(), 15);
        StringBuilder sb = new StringBuilder();
        for (int i = all.size() - n; i < all.size(); i++) {
            sb.append(all.get(i)).append('\n');
        }
        sb.append('\n').append(t("超时未回传（E-VM-020）= 应用发了请求但系统没把结果送回来，\n通常是那个应用依赖了沙箱里没有的服务。"));
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("请求回传记录（最近 %s 条）"), String.valueOf(n)))
                .setMessage(sb.toString())
                .setNeutralButton(t("清空记录"), (d, w) -> {
                    SandboxStore.clearAsks(this);
                    SandboxRuntime.clearAsks();
                    Tools.snackbar(this, t("已清空请求回传记录"), null, null);
                })
                .setPositiveButton(t("关闭"), null)
                .show();
    }

    /** 建议 183/184：一键停止，走正常生命周期（温和停止），不硬杀宿主进程。 */
    private void stopAllSandbox() {
        int n = SandboxRuntime.runningCount();
        if (n <= 0) {
            Tools.snackbar(this, t("现在没有在跑的沙箱应用"), null, null);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(t("停止全部沙箱？"))
                .setMessage(tf(I18n.t("会关掉现在运行中的 %s 个沙箱页面，并释放它们占的内存。"), n) + "\n"
                        + t("数据、登录态都保留，下次打开照旧。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("停止"), (d, w) -> {
                    SandboxRuntime.stopAll();
                    Tools.snackbar(this, t("已停止，内存已释放"), null, null);
                    ui.postDelayed(this::refresh, 900);
                })
                .show();
    }

    private void toggleAutoSleep() {
        boolean on = SandboxStore.autoSleep(this);
        SandboxStore.setAutoSleep(this, !on);
        refresh();
        Tools.snackbar(this, on
                ? t("自动休眠已关：不再标「已休眠」")
                : t("自动休眠已开：30 天没用的应用会标「已休眠」"), null, null);
    }

    /** 建议 185：应用被杀后留下的 .tmp/.lock 会让人以为「打不开了」，这里手动扫一遍。 */
    private void cleanStaleAll() {
        long[] r = SandboxStore.cleanStaleAll(this);
        if (r[1] <= 0) {
            Tools.snackbar(this, t("没有残留的锁/临时文件，很干净"), null, null);
        } else {
            Tools.snackbar(this, tf(I18n.t("清掉 %s 个残留文件，释放 %s KB"),
                    String.valueOf(r[1]),
                    String.format(java.util.Locale.US, "%.0f", r[0] / 1024f)), null, null);
        }
        refresh();
    }

    /** 回收站：删掉的应用在这里留 7 天，能单个还原，也能彻底删。 */
    private void openTrash() {
        final java.util.List<SandboxStore.App> ts = SandboxStore.trashList(this);
        if (ts.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle(t("回收站是空的"))
                    .setMessage(t("在列表里删掉的应用会先放到这里，7 天内都能还原。"))
                    .setPositiveButton(t("知道了"), null)
                    .show();
            return;
        }
        final String[] items = new String[ts.size()];
        for (int i = 0; i < ts.size(); i++) {
            SandboxStore.App a = ts.get(i);
            long left = 7L * 24 * 3600 * 1000 - (System.currentTimeMillis() - a.installedAt);
            long days = Math.max(0, left / (24L * 3600 * 1000));
            items[i] = a.label + " · " + String.format("%.1f MB", a.size / 1048576f)
                    + tf(I18n.t(" · 还剩 %s 天"), String.valueOf(days));
        }
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("回收站 · %s 个"), String.valueOf(ts.size())))
                .setItems(items, (d, w) -> askTrashAction(ts.get(w)))
                .setNeutralButton(t("清空回收站"), (d, w) -> purgeTrash())
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    private void askTrashAction(final SandboxStore.App a) {
        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setMessage(tf(I18n.t("这个应用现在在回收站里，%s。\n\n还原后原来的数据（存档、登录状态）都还在。"),
                        String.format("%.1f MB", a.size / 1048576f)))
                .setPositiveButton(t("还原"), (d, w) -> {
                    String err = SandboxStore.restore(this, a.pkg);
                    if (err.isEmpty()) {
                        Tools.snackbar(this, tf(I18n.t("已还原 %s"), a.label), null, null);
                        refresh();
                    } else {
                        Tools.snackbar(this, err, null, null);
                    }
                })
                .setNeutralButton(t("彻底删除"), (d, w) -> new AlertDialog.Builder(this)
                        .setTitle(tf(I18n.t("彻底删除「%s」？"), a.label))
                        .setMessage(t("它的 APK 和沙箱数据会一起删掉，不能再恢复。"))
                        .setNegativeButton(t("取消"), null)
                        .setPositiveButton(t("删除"), (d2, w2) -> {
                            SandboxStore.deleteTrashEntry(this, a.pkg);
                            Tools.snackbar(this, t("已彻底删除"), null, null);
                            openTrash();
                            refresh();
                        })
                        .show())
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    /** 「更多」里那两行摘要用同一份词，避免筛选/排序扩档后文案漏改 */
    private String filterWord() {
        switch (filter) {
            case 1: return t("能跑");
            case 2: return t("有问题");
            case 3: return t("崩溃过");
            case 4: return t("最近 7 天装的");
            case 5: return t("30 天没用（休眠）");
            default: return t("全部");
        }
    }

    private String sortWord() {
        switch (sortBy) {
            case 1: return t("名称");
            case 2: return t("大小");
            case 3: return t("安装时间");
            case 4: return t("崩溃次数");
            case 5: return t("启动耗时");
            case 6: return t("最近打开");
            default: return t("置顶·最近");
        }
    }

    private int frozenCount() {
        int n = 0;
        for (SandboxStore.App a : all) if (a.frozen) n++;
        return n;
    }

    /** 应用一多，冻结是一个个点的；这里一次解掉，省得翻列表找那几个「已冻结」 */
    private void unfreezeAll() {
        int n = frozenCount();
        if (n == 0) {
            Tools.snackbar(this, t("现在没有冻结的应用"), null, null);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(t("解除全部冻结？"))
                .setMessage(tf(I18n.t("会把 %s 个应用的「已冻结」标记去掉，应用本身和数据都不动。"), String.valueOf(n)))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("解除"), (d, w) -> {
                    int c = 0;
                    for (SandboxStore.App a : all) {
                        if (a.frozen) {
                            SandboxStore.setFrozen(this, a.pkg, false);
                            c++;
                        }
                    }
                    refresh();
                    Tools.snackbar(this, tf(I18n.t("已解除 %s 个"), String.valueOf(c)), null, null);
                }).show();
    }

    private void pickFilter() {
        String[] f = {t("全部"), t("只看能跑"), t("只看有问题"), t("只看崩溃过的"),
                t("只看最近 7 天装的"), t("只看 30 天没用的（休眠）")};
        new AlertDialog.Builder(this)
                .setTitle(t("筛选"))
                .setSingleChoiceItems(f, filter, (d, w) -> {
                    filter = w;
                    getSharedPreferences("ik_sandbox_ui", 0).edit().putInt("filter", w).apply();
                    shownLimit = PAGE;
                    render();
                    d.dismiss();
                }).show();
    }

    private void pickSort() {
        String[] f = {t("置顶 · 最近运行"), t("按名称"), t("按大小"), t("按安装时间（新在前）"),
                t("按崩溃次数（多的在前）"), t("按启动耗时（慢的在前）"), t("按最近打开（新的在前）")};
        new AlertDialog.Builder(this)
                .setTitle(t("排序"))
                .setSingleChoiceItems(f, sortBy, (d, w) -> {
                    sortBy = w;
                    getSharedPreferences("ik_sandbox_ui", 0).edit().putInt("sort", w).apply();
                    shownLimit = PAGE;
                    render();
                    d.dismiss();
                }).show();
    }

    private void clearSandboxCache() {
        long total = 0;
        for (SandboxStore.App a : SandboxStore.list(this)) total += SandboxStore.cacheSize(this, a.pkg);
        if (total <= 0) {
            Tools.snackbar(this, t("没有可清的缓存"), null, null);
            return;
        }
        final long t = total;
        new AlertDialog.Builder(this)
                .setTitle(t("清沙箱缓存？"))
                .setMessage(t("可回收 ") + String.format("%.1f MB", t / 1048576f)
                        + t("\n只删 dex 优化产物和 cache 临时文件，APK、应用数据、数据库都不动。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("清理"), (d, w) -> {
                    long freed = 0;
                    for (SandboxStore.App a : SandboxStore.list(this)) freed += SandboxStore.clearCache(this, a.pkg);
                    Tools.snackbar(this, t("已清出 ") + String.format("%.1f MB", freed / 1048576f)
                            + t("，下次打开应用会重新生成"), null, null);
                    refresh();
                }).show();
    }

    private void exportManifest() {
        java.io.File f = SandboxStore.exportManifest(this);
        if (f == null || !f.exists()) {
            Tools.snackbar(this, t("导出失败：Download/IK工具箱 写不进去"), null, null);
            return;
        }
        Tools.snackbar(this, tf(I18n.t("已导出 %s（%s KB）"), f.getName(), f.length() / 1024), t("复制路径"), () -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("path", f.getAbsolutePath()));
        });
    }

    private void clearAll() {
        new AlertDialog.Builder(this)
                .setTitle(t("清空全部沙箱应用？"))
                .setMessage(t("沙箱里的 APK 和它们的数据会一起删掉，系统里本来就没装过。"))
                .setPositiveButton(t("清空"), (d, w) -> {
                    for (SandboxStore.App a : SandboxStore.list(this)) {
                        SandboxRuntime.forget(a.pkg);
                        SandboxStore.delete(this, a.pkg);
                    }
                    refresh();
                })
                .setNegativeButton(t("取消"), null)
                .show();
    }

    private TextView pill(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(7), dp(16), dp(7));
        t.setBackground(Tools.liquidGlassCard(this, 12));
        return t;
    }

    /** 导入完先问一句，省得用户自己去找按钮。 */
    private void askPin(final SandboxStore.App a) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle(t("在桌面建个图标？"))
                .setMessage(tf(I18n.t("%s\n建好以后点桌面图标就直接打开，不用再进工具箱。"), a.label))
                .setPositiveButton(t("建"), (d, w) -> pinShortcut(a))
                .setNegativeButton(t("不用"), null)
                .show();
    }

    private void pinShortcut(final SandboxStore.App a) {
        // 沙箱图标以前每点一次就往桌面加一个（固定 id 也拦不住桌面重复 pin），
        // 同一个应用点三次桌面就有三个，这也是「图标重复」的常见来源。记下已建的包，重复先问。
        android.content.SharedPreferences sp = getSharedPreferences("ik_sandbox_icon", MODE_PRIVATE);
        String slot ="pin_" + a.pkg;
        if (sp.getBoolean(slot, false)) {
            new AlertDialog.Builder(this)
                    .setTitle(tf(I18n.t("桌面上已经有「%s」的图标了"), a.label))
                    .setMessage(t("再点一次会再加一个。旧的不要了，长按桌面图标删掉就行。"))
                    .setPositiveButton(t("再加一个"), (d, w) -> {
                        boolean ok2 = Shortcuts.install(this, a.pkg, a.label, a.launch, a.icon);
                        Tools.snackbar(this, ok2 ?t("已请求系统添加图标，确认一下就行")
                                :t("这个桌面不支持自动添加：长按 IK 图标能在快捷方式里找到它"), null, null);
                    })
                    .setNegativeButton(t("取消"), null)
                    .show();
            return;
        }
        boolean ok = Shortcuts.install(this, a.pkg, a.label, a.launch, a.icon);
        if (ok) {
            sp.edit().putBoolean(slot, true).apply();
            Tools.snackbar(this, t("已请求系统添加图标，确认一下就行"), null, null);
        } else {
            Tools.snackbar(this, t("这个桌面不支持自动添加：长按 IK 图标能在快捷方式里找到它"), null, null);
        }
    }

    private void launch(SandboxStore.App a) {
        String why = a.why();
        if (!why.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle(t("这个包大概跑不起来"))
                    .setMessage(why + t("\n\n仍然可以试一次，起不来会直接告诉你原因。"))
                    .setPositiveButton(t("试一下"), (d, w) -> startSandbox(a))
                    .setNegativeButton(t("算了"), null)
                    .show();
            return;
        }
        startSandbox(a);
    }

    /** 长按应用：一段可复制的诊断，比截图有用。 */
    /**
     * 5.6.79：存储占用排行。
     * 虚拟机用久了，「装了几个小应用，手机却少了一两个 G」是最常见的疑问——
     * 现有界面只在单个应用详情里显示沙箱占多少，用户没法一眼看出是谁最占地方。
     * 这里按「APK + 沙箱数据」合计降序排前 12 名，点一项直接进它自己的清数据流程。
     */
    private void showStorageRank() {
        new Thread(() -> {
            final java.util.List<SandboxStore.App> apps =
                    new java.util.ArrayList<>(SandboxStore.list(SandboxActivity.this));
            final long[] data = new long[apps.size()];
            long totalApk = 0, totalData = 0;
            for (int i = 0; i < apps.size(); i++) {
                SandboxStore.App a = apps.get(i);
                data[i] = SandboxStore.dataSize(SandboxActivity.this, a.pkg);
                totalApk += a.size;
                totalData += data[i];
            }
            final long fApk = totalApk, fData = totalData;
            runOnUiThread(() -> {
                if (apps.isEmpty()) {
                    Tools.snackbar(this, t("沙箱里还没有应用"), null, null);
                    return;
                }
                Integer[] idx = new Integer[apps.size()];
                for (int i = 0; i < idx.length; i++) idx[i] = i;
                java.util.Arrays.sort(idx, (x, y) -> {
                    long sx = apps.get(x).size + data[x], sy = apps.get(y).size + data[y];
                    return sx > sy ? -1 : (sx == sy ? 0 : 1);
                });
                int n = Math.min(12, idx.length);
                String[] items = new String[n];
                for (int i = 0; i < n; i++) {
                    SandboxStore.App a = apps.get(idx[i]);
                    float mb = (a.size + data[idx[i]]) / 1048576f;
                    items[i] = a.label + "　" + String.format(java.util.Locale.CHINA, "%.1f MB", mb)
                            + t("（应用 ") + String.format(java.util.Locale.CHINA, "%.1f", a.size / 1048576f)
                            + t(" / 数据 ") + String.format(java.util.Locale.CHINA, "%.1f", data[idx[i]] / 1048576f)
                            + "）";
                }
                new AlertDialog.Builder(SandboxActivity.this)
                        .setTitle(t("存储占用排行 · 合计 ")
                                + String.format(java.util.Locale.CHINA, "%.1f MB", (fApk + fData) / 1048576f))
                        .setItems(items, (d, w) -> {
                            SandboxStore.App a = apps.get(idx[w]);
                            if (a != null) showInfo(a);
                        })
                        .setNegativeButton(t("关闭"), null)
                        .show();
            });
        }, "ik-sandbox-rank").start();
    }

    private void showInfo(final SandboxStore.App a) {
        final String text = SandboxStore.info(this, a.pkg);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTextColor(Tools.textColor(this));
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(18), dp(8), dp(18), dp(8));
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("应用信息 · %s"), a.label))
                .setView(sv)
                .setPositiveButton(t("复制"), (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(t("IK 应用信息"), text));
                    Tools.snackbar(this, t("已复制"), null, null);
                })
                // 5.6.98：详情页只能看和复制，想把装好的包发给另一台机器还得退出去找文件
                .setNeutralButton(t("分享 APK"), (d, w) -> shareApk(a))
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    /** 5.6.98/99：把沙箱里装好的包发给另一台机器（行菜单与详情页共用一份实现）。 */
    private void shareApk(final SandboxStore.App a) {
        try {
            java.io.File f = a.apk == null ? null : new java.io.File(a.apk);
            if (f == null || !f.exists()) {
                Tools.snackbar(this, t("APK 不在了，可能被清过缓存"), null, null);
                return;
            }
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
            i.setType("application/vnd.android.package-archive");
            i.putExtra(android.content.Intent.EXTRA_STREAM, IkFileProvider.uriFor(this, f));
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(android.content.Intent.createChooser(i, t("分享 APK")));
        } catch (Throwable e) {
            Tools.snackbar(this, t("分享失败：") + e, null, null);
        }
    }

    private void confirmClearData(final SandboxStore.App a) {
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("清除「%s」的应用数据？"), a.label))
                .setMessage(t("会删掉它的 files、数据库、存档、缓存与 dex 产物，\nAPK 和记录留着，下次打开等于全新安装。\n这个操作不能撤销。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("清除"), (d, w) -> {
                    long freed = SandboxStore.clearData(this, a.pkg);
                    Tools.snackbar(this, tf(I18n.t("已清除 %s MB，数据清空"), String.format("%.1f", freed / 1048576f)), null, null);
                    refresh();
                }).show();
    }

    private void verifyAll() {
        if (all.isEmpty()) {
            Tools.snackbar(this, t("沙箱里还没有应用"), null, null);
            return;
        }
        java.util.List<String> broken = SandboxStore.verifyAll(this);
        if (broken.isEmpty()) {
            Tools.snackbar(this, tf(I18n.t("全部 %s 个应用校验通过，apk 没被改过"), all.size()), null, null);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String b : broken) sb.append("· ").append(b).append("\n");
        new AlertDialog.Builder(this)
                .setTitle(tf(I18n.t("%s 个文件不对"), broken.size()))
                .setMessage(sb.toString().trim() + t("\n\n这几项建议删掉重新导入。"))
                .setPositiveButton(t("知道了"), null)
                .show();
    }

    private void purgeTrash() {
        new AlertDialog.Builder(this)
                .setTitle(t("清空回收站？"))
                .setMessage(t("删除过的应用会在回收站留 7 天，清空后就彻底找不回来了。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("清空"), (d, w) -> {
                    long freed = SandboxStore.purgeTrashAll(this);
                    Tools.snackbar(this, tf(I18n.t("回收站已清空，释放 %s MB"),
                            String.format("%.1f", freed / 1048576f)), null, null);
                    refresh();
                }).show();
    }

    private void exportAllDiag() {
        if (all.isEmpty()) {
            Tools.snackbar(this, t("沙箱里还没有应用，没东西可导出"), null, null);
            return;
        }
        java.io.File f = SandboxStore.exportAllDiag(this);
        if (f == null || !f.exists()) {
            Tools.snackbar(this, t("导出失败：Download/IK工具箱 写不进去"), null, null);
            return;
        }
        Tools.snackbar(this, t("已导出 ") + f.getName() +"（" + f.length() / 1024 +" KB）", t("复制路径"), () -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("path", f.getAbsolutePath()));
        });
    }

    private String stateWord(SandboxStore.App a) {
        if (tooNew(a)) return tf(I18n.t("系统版本不够（要 %s）"), a.minSdk);
        if (a.score() < 50 || a.crashCount >= 2) return t("兼容性偏低");
        if (a.crashCount > 0) return tf(I18n.t("崩过 %s 次"), a.crashCount);
        if (a.lastError != null && !a.lastError.isEmpty()) return t("上次没起来");
        if (a.runCount > 0) return t("跑通过");
        return t("还没跑过");
    }

    /** E-VM-0xx 翻成人话，诊断里直接附在处理建议上。 */
    private String codeExplain(String err) {
        if (err == null) return "";
        if (err.contains("E-VM-001")) return t("沙箱里已经没有这个包，重新导入");
        if (err.contains("E-VM-002")) return t("APK 资源挂不上：包损坏或加了壳");
        if (err.contains("E-VM-003")) return t("原生库与本机 ABI 不匹配");
        if (err.contains("E-VM-004")) return t("APK 读不出来（路径没了或没权限）");
        if (err.contains("E-VM-006")) return t("启动类装不上：多半是加固或入口被抽走");
        if (err.contains("E-VM-007")) return t("Application.onCreate 崩了：常见于签名/目录校验");
        if (err.contains("E-VM-008")) return t("应用声明的 Provider 没装上（ROM 限制）");
        if (err.contains("E-VM-009")) return t("沙箱环境被回收，再点一次应用");
        if (err.contains("E-VM-010")) return t("页面创建时抛异常，看最近日志");
        if (err.contains("E-VM-011")) return t("记录丢失，删掉重新导入");
        if (err.contains("E-VM-012")) return t("APK 文件被清理了，重新导入");
        if (err.contains("E-VM-013")) return t("APK 大小变了：文件被改过或没拷完");
        if (err.contains("E-VM-014")) return t("沙箱里打不开这个外部页面（系统没有对应应用）");
        return "";
    }

    private void showDiag(final SandboxStore.App a) {
        final String raw = SandboxStore.diag(this, a.pkg);
        String err = a.lastError == null ?"" : a.lastError;
        String advice = codeExplain(err);
        StringBuilder sb = new StringBuilder();
        sb.append(t("【基本信息】\n"))
          .append(t("名称　")).append(a.label).append("\n")
          .append(t("包名　")).append(a.pkg).append("\n")
          .append(t("版本　")).append(a.ver.isEmpty() ?t("未知") : a.ver).append("\n")
          .append(t("大小　")).append(String.format("%.1f MB", a.size / 1048576f))
          .append(t("（沙箱占 ")).append(String.format("%.1f MB", SandboxStore.dataSize(this, a.pkg) / 1048576f)).append("）\n")
          .append("targetSdk ").append(a.targetSdk).append(t(" · 原生库 ")).append(a.nativeLib).append(t(" 个\n\n"))
          .append(t("【运行情况】\n"))
          .append(t("状态　")).append(stateWord(a)).append(t(" · 兼容 ")).append(a.score()).append(t(" 分（")).append(a.scoreWord()).append("）\n")
          .append(t("跑过　")).append(a.runCount).append(t(" 次 · 崩 ")).append(a.crashCount).append(t(" 次\n"));
        if (!err.isEmpty()) {
            sb.append(t("上次错误　")).append(err).append("\n");
            if (!advice.isEmpty()) sb.append(t("处理建议　")).append(advice).append("\n");
        }
        sb.append(t("\n【原始诊断】\n")).append(raw);
        final String text = sb.toString();
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTextColor(Tools.textColor(this));
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(18), dp(8), dp(18), dp(8));
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(t("诊断 · ") + a.label)
                .setView(sv)
                .setPositiveButton(t("复制全部"), (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(t("IK 虚拟机诊断"), text));
                    Tools.snackbar(this, t("已复制 ") + text.length() + t(" 字"), null, null);
                })
                .setNeutralButton(t("只复制错误"), (d, w) -> {
                    if (err.isEmpty()) { Tools.snackbar(this, t("这个应用没有错误记录"), null, null); return; }
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(t("IK 虚拟机错误"),
                            err + (advice.isEmpty() ?"" :"\n→ " + advice)));
                    Tools.snackbar(this, t("错误已复制"), null, null);
                })
                .setNegativeButton(t("关闭"), null)
                .show();
    }

    private void startSandbox(SandboxStore.App a) {
        // 5.6.38：虚拟机是「宿主进程里再跑一个 App」，内存不够时起不来会表现为闪退，
        // 以前只能事后看错误码。这里先看一次可用内存，能救就直接告诉用户怎么救。
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long avail = mi.availMem / 1048576L;
                long thr = mi.lowMemory ? 260L : 160L;
                if (avail < thr) {
                    new AlertDialog.Builder(this)
                            .setTitle(t("内存不太够"))
                            .setMessage(tf(I18n.t("现在系统只剩 %s MB 可用，虚拟机里的应用很容易被系统直接杀掉。\n\n建议：关掉后台的其他应用，或者先把沙箱里不用的应用删掉，再打开它。"),
                                    String.valueOf(avail)))
                            .setPositiveButton(t("仍然启动"), (d, w) -> doStartSandbox(a))
                            .setNegativeButton(t("先算了"), null)
                            .show();
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        doStartSandbox(a);
    }

    private void doStartSandbox(SandboxStore.App a) {
        String broken = SandboxStore.integrity(this, a.pkg);
        if (!broken.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle(t("这个包要用不了了"))
                    .setMessage(broken + t("\n\n重新导入一次这个 APK 就能修好。"))
                    .setPositiveButton(t("知道了"), null)
                    .show();
            return;
        }
        if (a.frozen) SandboxStore.setFrozen(this, a.pkg, false);
        SandboxStore.markRun(this, a.pkg);
        // C 段：这个包刚才还开着页面（用户按 Home 回过桌面再点回来），直接再开会得到第二个实例，
        // 两个实例共用同一个 Application 单例，静态状态互相当成「已经初始化过」，表现是列表空/页面串。
        final int closed = SandboxRuntime.finishFor(a.pkg);
        if (closed > 0) {
            Tools.snackbar(this, t("已关掉这个应用留下的旧页面，避免两个实例抢同一份数据"), null, null);
            ui.postDelayed(() -> reallyStart(a), 420);
            return;
        }
        reallyStart(a);
    }

    private void reallyStart(SandboxStore.App a) {
        try {
            Intent i = new Intent(this, SandboxEntryActivity.class);
            i.putExtra("pkg", a.pkg);
            i.putExtra("cls", a.launch);
            startActivity(i);
        } catch (Throwable t) {
            Tools.snackbar(this, t("启动失败：") + t, null, null);
        }
    }

    private void confirmDelete(final SandboxStore.App a) {
        new AlertDialog.Builder(this)
                .setTitle(t("删除 ") + a.label +"？")
                .setMessage(t("先移到回收站，7 天内还能找回来；系统里本来就没装过它。"))
                .setPositiveButton(t("移到回收站"), (d, w) -> {
                    SandboxRuntime.forget(a.pkg);
                    SandboxStore.trash(this, a.pkg);
                    refresh();
                    Tools.snackbar(this, t("已移到回收站（7 天后自动清理）"), null, null);
                })
                .setNegativeButton(t("取消"), null)
                .show();
    }
}
