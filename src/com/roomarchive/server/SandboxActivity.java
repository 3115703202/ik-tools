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

    private static final int REQ_APK = 1201;

    private LinearLayout list;
    private TextView empty;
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

        empty = new TextView(this);
        empty.setText("沙箱是空的。点上面那个按钮选个 APK 试试。");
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
                }
                refresh();
            });
        }, "sandbox-import").start();
    }

    private void refresh() {
        List<SandboxStore.App> apps = SandboxStore.list(this);
        list.removeAllViews();
        empty.setVisibility(apps.isEmpty() ? View.VISIBLE : View.GONE);
        for (SandboxStore.App a : apps) list.addView(row(a));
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
        TextView name = new TextView(this);
        name.setText(a.label);
        name.setTextSize(14.5f);
        name.setTextColor(Tools.textColor(this));
        mid.addView(name);
        TextView meta = new TextView(this);
        meta.setText(a.pkg + " · " + (a.ver.isEmpty() ? "?" : a.ver) + " · "
                + String.format("%.1f MB", a.size / 1048576f) + " · target " + a.targetSdk);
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
        top.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

        card.addView(top);

        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.END);
        acts.setPadding(0, dp(8), 0, 0);

        TextView open = pill("打开");
        open.setOnClickListener(v -> launch(a));
        acts.addView(open);

        TextView del = pill("删除");
        del.setTextColor(0xFFFF8A80);
        del.setOnClickListener(v -> confirmDelete(a));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = dp(8);
        del.setLayoutParams(dlp);
        acts.addView(del);

        card.addView(acts);
        return card;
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

    private void startSandbox(SandboxStore.App a) {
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
                .setMessage("APK 和它在沙箱里的数据一起删掉，系统里本来就没装过。")
                .setPositiveButton("删除", (d, w) -> {
                    SandboxStore.delete(this, a.pkg);
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
