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
    private android.widget.EditText search;
    private List<SandboxStore.App> all = new java.util.ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, "虚拟机");
        setContentView(buildUi());
        refresh();
    }

    private int dp(float v) { return Tools.dp(this, v); }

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
        logo.setImageDrawable(Icons.of(this, "sandbox", 0xFF8B5CF6, 20));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(20), dp(20));
        llp.rightMargin = dp(8);
        bar.addView(logo, llp);
        TextView title = new TextView(this);
        title.setText("虚拟机");
        title.setTextSize(19);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        root.addView(bar);

        TextView sub = new TextView(this);
        sub.setText("APK 不装进系统，直接丢进沙箱运行。第一版只跑普通单进程应用：带 .so 原生库、要多进程、依赖 Google 服务的会标红，跑不了会写明原因。");
        sub.setTextSize(11.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setLineSpacing(dp(3), 1f);
        sub.setPadding(0, dp(6), 0, dp(10));
        root.addView(sub);

        TextView add = new TextView(this);
        add.setText("＋ 选 APK 装进沙箱");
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

        TextView fromInstalled = pillMini("从已装应用加");
        fromInstalled.setOnClickListener(v -> pickInstalled());
        tools.addView(fromInstalled);

        TextView help = pillMini("帮助");
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.leftMargin = dp(8);
        help.setLayoutParams(hlp);
        help.setOnClickListener(v -> showFaq());
        tools.addView(help);

        multiBtn = pillMini("多选");
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
        mlp.leftMargin = dp(8);
        multiBtn.setLayoutParams(mlp);
        multiBtn.setOnClickListener(v -> toggleMulti());
        tools.addView(multiBtn);

        TextView clearAll = pillMini("清空全部");
        clearAll.setTextColor(0xFFFF8A80);
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(-2, -2);
        clp2.leftMargin = dp(8);
        clearAll.setLayoutParams(clp2);
        clearAll.setOnClickListener(v -> clearAll());
        tools.addView(clearAll);
        root.addView(tools);

        recentBar = new LinearLayout(this);
        recentBar.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView rhs = new android.widget.HorizontalScrollView(this);
        rhs.setHorizontalScrollBarEnabled(false);
        rhs.addView(recentBar);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(8);
        root.addView(rhs, rlp);

        searchTick = this::render;
        search = new android.widget.EditText(this);
        search.setHint("搜应用名或包名");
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

        empty = new TextView(this);
        empty.setText("三步：① 点「选 APK 装进沙箱」 ② 等它装好 ③ 点应用直接跑\n"
                + "只跑普通应用；带原生库 / 要多进程 / 依赖 Google 服务的可能起不来，列表会标红并写清原因。\n"
                + "卡住先点「帮助」看常见问题，或长按应用复制诊断。");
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

    private void pickApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.android.package-archive", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_APK);
        } catch (Throwable t) {
            Tools.snackbar(this, "这台手机没有可用的文件选择器", null, null);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_APK || res != Activity.RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        Tools.snackbar(this, "正在解析安装包…", null, null);
        new Thread(() -> {
            String err = null;
            SandboxStore.App app = null;
            try {
                app = SandboxStore.importApk(this, uri);
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String e = err;
            final SandboxStore.App a = app;
            ui.post(() -> {
                if (e != null) {
                    Tools.snackbar(this, "导入失败：" + e, null, null);
                } else {
                    Tools.snackbar(this, "已装进沙箱：" + a.label, null, null);
                    askPin(a);
                }
                refresh();
            });
        }, "sandbox-import").start();
    }

    private void refresh() {
        all = SandboxStore.list(this);
        List<SandboxStore.App> apps = all;
        long total = 0;
        for (SandboxStore.App a : apps) total += SandboxStore.dataSize(this, a.pkg);
        if (statTv != null) {
            statTv.setText(apps.size() + " 个应用 · 共占 " + String.format("%.1f MB", total / 1048576f));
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
        tag.setText("最近");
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
            if (a.icon != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(a.icon);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(18), dp(18));
                ilp.rightMargin = dp(6);
                chip.addView(iv, ilp);
            }
            TextView tv = new TextView(this);
            tv.setText(a.label.length() > 8 ? a.label.substring(0, 8) + "…" : a.label);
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
        String q = search == null ? "" : search.getText().toString().trim().toLowerCase();
        list.removeAllViews();
        if (firstLoad) {
            for (int i = 0; i < 3; i++) list.addView(skeleton());
            empty.setVisibility(View.GONE);
            return;
        }
        int shown = 0;
        for (SandboxStore.App a : all) {
            if (!q.isEmpty()
                    && !a.label.toLowerCase().contains(q)
                    && !a.pkg.toLowerCase().contains(q)) continue;
            list.addView(row(a));
            shown++;
        }
        empty.setText(all.isEmpty()
                ? "三步：① 点「选 APK 装进沙箱」 ② 等它装好 ③ 点应用直接跑\n"
                  + "只跑普通应用；带原生库 / 要多进程 / 依赖 Google 服务的可能起不来，列表会标红并写清原因。\n"
                  + "卡住先点「帮助」看常见问题，或长按应用复制诊断。"
                : "没有匹配「" + q + "」的应用");
        empty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
    }

    private View row(final SandboxStore.App a) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(10));
        card.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(10);
        card.setLayoutParams(clp);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView iv = new ImageView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(42), dp(42));
        ilp.rightMargin = dp(10);
        iv.setLayoutParams(ilp);
        Bitmap icon = a.icon;
        if (icon != null) iv.setImageBitmap(icon);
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
        if (a.pinned) {
            TextView pinTag = new TextView(this);
            pinTag.setText("置顶");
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
        meta.setText(a.pkg + " · " + (a.ver.isEmpty() ? "?" : a.ver) + " · "
                + String.format("%.1f MB", a.size / 1048576f)
                + "（沙箱占 " + String.format("%.1f MB", SandboxStore.dataSize(this, a.pkg) / 1048576f) + "）"
                + " · target " + a.targetSdk
                + " · 兼容 " + a.score() + " 分（" + a.scoreWord() + "）");
        meta.setTextSize(10.5f);
        meta.setTextColor(Tools.subTextColor(this));
        meta.setPadding(0, dp(3), 0, 0);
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
            err.setText("上次没起来：" + a.lastError);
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

        TextView open = pill("打开");
        open.setOnClickListener(v -> launch(a));
        acts.addView(open);

        TextView pin = pill("建桌面图标");
        pin.setOnClickListener(v -> pinShortcut(a));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = dp(8);
        pin.setLayoutParams(plp);
        acts.addView(pin);

        TextView del = pill("删除");
        del.setTextColor(0xFFFF8A80);
        del.setOnClickListener(v -> confirmDelete(a));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = dp(8);
        del.setLayoutParams(dlp);
        acts.addView(del);

        if (multi) acts.setVisibility(View.GONE);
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

    /** 绿=跑过没崩，黄=崩过一次，红=评分低，灰=还没跑过。 */
    private int stateColor(SandboxStore.App a) {
        if (a.score() < 50 || a.crashCount >= 2) return 0xFFFF6B6B;
        if (a.crashCount > 0 || (a.lastError != null && !a.lastError.isEmpty())) return 0xFFFFC46B;
        if (a.runCount > 0) return 0xFF66D9A0;
        return 0xFF6B7280;
    }

    private void showRowMenu(final SandboxStore.App a) {
        String[] items = {a.pinned ? "取消置顶" : "置顶", "诊断信息", "多选管理", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setItems(items, (d, w) -> {
                    if (w == 0) {
                        SandboxStore.setPinned(this, a.pkg, !a.pinned);
                        refresh();
                        Tools.snackbar(this, a.pinned ? "已取消置顶" : "已置顶", null, null);
                    } else if (w == 1) {
                        showDiag(a);
                    } else if (w == 2) {
                        toggleMulti();
                    } else {
                        confirmDelete(a);
                    }
                }).show();
    }

    private void toggleMulti() {
        multi = !multi;
        if (!multi) sel.clear();
        if (multiBtn != null) multiBtn.setText(multi ? "退出多选" : "多选");
        render();
    }

    private void toggleSel(String pkg) {
        if (sel.contains(pkg)) sel.remove(pkg); else sel.add(pkg);
        if (multiBtn != null) multiBtn.setText(sel.isEmpty() ? "退出多选" : "退出多选 · 已选 " + sel.size());
        render();
        if (!sel.isEmpty()) {
            Tools.snackbar(this, "已选 " + sel.size() + " 个", "删除", () -> confirmDeleteSel());
        }
    }

    private void confirmDeleteSel() {
        if (sel.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("删除 " + sel.size() + " 个沙箱应用？")
                .setMessage("只删沙箱里的那一份，系统里原本没装它。\n要恢复可以重新选 APK 装进来。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    for (String p : new java.util.ArrayList<>(sel)) { SandboxStore.trash(this, p); SandboxRuntime.forget(p); }
                    sel.clear();
                    multi = false;
                    if (multiBtn != null) multiBtn.setText("多选");
                    refresh();
                }).show();
    }

    private void showFaq() {
        String text = "① 为什么装不上？\n"
                + "· 选的是分卷 APK（.apks / .xapk）——本版只吃单个 .apk\n"
                + "· 包名和沙箱里已有的重了——先在列表删掉旧的\n\n"
                + "② 为什么点开没反应 / 白屏？\n"
                + "· 它带自己的 .so 原生库，或做了签名/目录校验，发现不在系统安装目录就退出\n"
                + "· 需要多进程、依赖 Google 服务、或用了加固壳\n"
                + "长按这一项 →「诊断信息」，最下面的原因就是它挂在哪一步。\n\n"
                + "③ 换了字体大小/深色模式，沙箱里没跟着变？\n"
                + "· 本版会在宿主配置变化后重建沙箱资源；如果还是旧的，退出重进这个应用。\n\n"
                + "④ 「建桌面图标」建出来的图标打不开？\n"
                + "· 图标走 iksandbox:// 协议，得先把 IK 本体留在后台别被系统清掉。\n\n"
                + "⑤ 沙箱占多少空间？\n"
                + "· 每个应用独立目录，列表里写着「沙箱占」。删掉就回收，回收站还能捞回来。\n\n"
                + "⑥ 能不能同时开两个应用？\n"
                + "· 本版单栈：A 跳到 B 可以，但同时在两个窗口里跑不行，下一版做独立进程。";
        new AlertDialog.Builder(this)
                .setTitle("虚拟机 · 常见问题")
                .setMessage(text)
                .setNegativeButton("关闭", null)
                .setPositiveButton("复制", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("faq", text));
                    Tools.snackbar(this, "已复制", null, null);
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
            names.add(String.valueOf(ai.loadLabel(getPackageManager())) + "\n" + ai.packageName);
        }
        if (apps.isEmpty()) {
            Tools.snackbar(this, "这台机器上没有第三方应用可选", null, null);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("从已装应用里挑一个进沙箱")
                .setItems(names.toArray(new String[0]), (d, which) -> importFrom(apps.get(which)))
                .show();
    }

    private void importFrom(final android.content.pm.ApplicationInfo ai) {
        Tools.snackbar(this, "正在拷贝 " + ai.loadLabel(getPackageManager()) + "…", null, null);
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
                Tools.snackbar(this, e != null ? "导入失败：" + e : "已装进沙箱：" + a.label, null, null);
                refresh();
                if (e == null && a != null) askPin(a);
            });
        }, "sandbox-import").start();
    }

    private void clearAll() {
        new AlertDialog.Builder(this)
                .setTitle("清空全部沙箱应用？")
                .setMessage("沙箱里的 APK 和它们的数据会一起删掉，系统里本来就没装过。")
                .setPositiveButton("清空", (d, w) -> {
                    for (SandboxStore.App a : SandboxStore.list(this)) {
                        SandboxRuntime.forget(a.pkg);
                        SandboxStore.delete(this, a.pkg);
                    }
                    refresh();
                })
                .setNegativeButton("取消", null)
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
                .setTitle("在桌面建个图标？")
                .setMessage(a.label + "\n建好以后点桌面图标就直接打开，不用再进工具箱。")
                .setPositiveButton("建", (d, w) -> pinShortcut(a))
                .setNegativeButton("不用", null)
                .show();
    }

    private void pinShortcut(final SandboxStore.App a) {
        // 沙箱图标以前每点一次就往桌面加一个（固定 id 也拦不住桌面重复 pin），
        // 同一个应用点三次桌面就有三个，这也是「图标重复」的常见来源。记下已建的包，重复先问。
        android.content.SharedPreferences sp = getSharedPreferences("ik_sandbox_icon", MODE_PRIVATE);
        String slot = "pin_" + a.pkg;
        if (sp.getBoolean(slot, false)) {
            new AlertDialog.Builder(this)
                    .setTitle("桌面上已经有「" + a.label + "」的图标了")
                    .setMessage("再点一次会再加一个。旧的不要了，长按桌面图标删掉就行。")
                    .setPositiveButton("再加一个", (d, w) -> {
                        boolean ok2 = Shortcuts.install(this, a.pkg, a.label, a.launch, a.icon);
                        Tools.snackbar(this, ok2 ? "已请求系统添加图标，确认一下就行"
                                : "这个桌面不支持自动添加：长按 IK 图标能在快捷方式里找到它", null, null);
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        boolean ok = Shortcuts.install(this, a.pkg, a.label, a.launch, a.icon);
        if (ok) {
            sp.edit().putBoolean(slot, true).apply();
            Tools.snackbar(this, "已请求系统添加图标，确认一下就行", null, null);
        } else {
            Tools.snackbar(this, "这个桌面不支持自动添加：长按 IK 图标能在快捷方式里找到它", null, null);
        }
    }

    private void launch(SandboxStore.App a) {
        String why = a.why();
        if (!why.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("这个包大概跑不起来")
                    .setMessage(why + "\n\n仍然可以试一次，起不来会直接告诉你原因。")
                    .setPositiveButton("试一下", (d, w) -> startSandbox(a))
                    .setNegativeButton("算了", null)
                    .show();
            return;
        }
        startSandbox(a);
    }

    /** 长按应用：一段可复制的诊断，比截图有用。 */
    private void showDiag(final SandboxStore.App a) {
        final String text = SandboxStore.diag(this, a.pkg);
        new AlertDialog.Builder(this)
                .setTitle("诊断 · " + a.label)
                .setMessage(text.length() > 1500 ? text.substring(0, 1500) + "\n…（复制看全）" : text)
                .setPositiveButton("复制全部", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("IK 虚拟机诊断", text));
                    Tools.snackbar(this, "已复制 " + text.length() + " 字", null, null);
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void startSandbox(SandboxStore.App a) {
        String broken = SandboxStore.integrity(this, a.pkg);
        if (!broken.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("这个包要用不了了")
                    .setMessage(broken + "\n\n重新导入一次这个 APK 就能修好。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        SandboxStore.markRun(this, a.pkg);
        try {
            Intent i = new Intent(this, SandboxEntryActivity.class);
            i.putExtra("pkg", a.pkg);
            i.putExtra("cls", a.launch);
            startActivity(i);
        } catch (Throwable t) {
            Tools.snackbar(this, "启动失败：" + t, null, null);
        }
    }

    private void confirmDelete(final SandboxStore.App a) {
        new AlertDialog.Builder(this)
                .setTitle("删除 " + a.label + "？")
                .setMessage("先移到回收站，7 天内还能找回来；系统里本来就没装过它。")
                .setPositiveButton("移到回收站", (d, w) -> {
                    SandboxRuntime.forget(a.pkg);
                    SandboxStore.trash(this, a.pkg);
                    refresh();
                    Tools.snackbar(this, "已移到回收站（7 天后自动清理）", null, null);
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
