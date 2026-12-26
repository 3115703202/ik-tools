package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * 第 6 步：解析插件管理页。
 * 只做本地导入 / 启停 / 删除；不做插件市场，不联网下载插件。
 */
public class ParserPluginActivity extends BaseActivity {

    private static final int REQ_IMPORT = 6106;

    private LinearLayout listBox;
    private TextView summary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ParserPluginRegistry.init(this);
        buildUi();
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t("解析插件")));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 20));
        Tools.setElevation(card, 8);

        TextView warn = new TextView(this);
        warn.setText("ParserPlugin · 本地导入\n"
                + I18n.t("插件只负责「链接 → 媒体结果」，不接触 Cookie、账号和下载内核。\n")
                + I18n.t("外部插件与主程序同进程、同权限运行，只导入你信任的文件。本版不做插件市场，也不会自动下载插件。"));
        warn.setTextSize(12);
        warn.setTextColor(Tools.subTextColor(this));
        warn.setLineSpacing(dp(3), 1f);
        card.addView(warn);
        card.addView(spacer(12));

        summary = new TextView(this);
        summary.setTextSize(13);
        summary.setTextColor(Tools.textColor(this));
        summary.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(summary);
        card.addView(spacer(10));

        Button importBtn = pillButton(I18n.t("导入 .apk / .jar 插件"), true);
        importBtn.setOnClickListener(v -> pickPlugin());
        card.addView(importBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
        card.addView(spacer(8));

        Button reloadBtn = pillButton(I18n.t("重新加载插件"), false);
        reloadBtn.setOnClickListener(v -> {
            ParserPluginRegistry.get().reload();
            renderList();
            Toast.makeText(this, I18n.t("已重新加载"), Toast.LENGTH_SHORT).show();
        });
        card.addView(reloadBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40)));

        root.addView(card);
        root.addView(spacer(14));

        LinearLayout nativeCard = new LinearLayout(this);
        nativeCard.setOrientation(LinearLayout.VERTICAL);
        nativeCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        nativeCard.setBackground(Tools.liquidGlassCard(this, 18));
        TextView nl = new TextView(this);
        nl.setText("Native 引擎槽");
        nl.setTextSize(14);
        nl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        nl.setTextColor(Tools.textColor(this));
        nativeCard.addView(nl);
        nativeCard.addView(spacer(6));
        TextView ns = new TextView(this);
        ns.setText(NativeEngineSlot.status(this)
                + I18n.t("\nHLS 由 Java 处理；BT 未启用。只有确实需要时再放自研 .so，不让来路不明的库进包。"));
        ns.setTextSize(12);
        ns.setTextColor(Tools.subTextColor(this));
        ns.setLineSpacing(dp(3), 1f);
        nativeCard.addView(ns);
        root.addView(nativeCard);
        root.addView(spacer(14));

        TextView lbl = new TextView(this);
        lbl.setText("已安装");
        lbl.setTextSize(14);
        lbl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        lbl.setTextColor(Tools.textColor(this));
        root.addView(lbl);
        root.addView(spacer(8));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        TextView foot = new TextView(this);
        foot.setText("插件目录：应用私有 files/parser_plugins\n"
                + I18n.t("卸载应用会一起删除；插件解析异常只影响当前链接，不会阻断内置解析。"));
        foot.setTextSize(11);
        foot.setTextColor(Tools.subTextColor(this));
        foot.setLineSpacing(dp(3), 1f);
        root.addView(spacer(14));
        root.addView(foot);

        setContentView(sv);
        renderList();
    }

    private void renderList() {
        ParserPluginRegistry reg = ParserPluginRegistry.get();
        List<ParserPluginRegistry.Entry> list = reg.list();
        summary.setText("内置 1 个 · 外部 " + reg.externalCount() + I18n.t(" 个 · ")
                + NativeEngineSlot.routeLabel("java") + I18n.t(" 下载"));
        listBox.removeAllViews();
        for (ParserPluginRegistry.Entry e : list) {
            listBox.addView(entryCard(e));
            listBox.addView(spacer(8));
        }
    }

    private View entryCard(ParserPluginRegistry.Entry e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(Tools.liquidGlassCard(this, 16));

        TextView title = new TextView(this);
        title.setText(e.name + (e.version == null || e.version.length() == 0 ? "" : "  v" + e.version));
        title.setTextSize(14);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        card.addView(title);

        TextView meta = new TextView(this);
        String state;
        if (e.builtin) state = I18n.t("内置 · 始终启用");
        else if (e.error != null && e.error.length() > 0) state = I18n.t("加载失败：") + e.error;
        else state = e.enabled ? I18n.t("已启用") : I18n.t("已停用");
        meta.setText(e.id + "\n" + state
                + (e.sha256 == null || e.sha256.length() == 0 ? "" : "\nSHA-256 " + e.sha256));
        meta.setTextSize(11);
        meta.setTextColor(Tools.subTextColor(this));
        meta.setLineSpacing(dp(2), 1f);
        card.addView(meta);

        if (!e.builtin) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button toggle = pillButton(e.enabled ? I18n.t("停用") : I18n.t("启用"), false);
            toggle.setOnClickListener(v -> {
                ParserPluginRegistry.get().setEnabled(e, !e.enabled);
                renderList();
            });
            row.addView(toggle, new LinearLayout.LayoutParams(0, dp(38), 1f));

            Button del = pillButton(I18n.t("删除"), false);
            del.setOnClickListener(v -> confirmDelete(e));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            lp.setMarginStart(dp(8));
            row.addView(del, lp);
            card.addView(spacer(8));
            card.addView(row);
        }
        return card;
    }

    private void confirmDelete(ParserPluginRegistry.Entry e) {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("删除插件"))
                .setMessage(I18n.t("删除「") + e.name + I18n.t("」？插件文件会从应用私有目录移除。"))
                .setNegativeButton(I18n.t("取消"), null)
                .setPositiveButton(I18n.t("删除"), (d, w) -> {
                    ParserPluginRegistry.get().delete(e);
                    renderList();
                    Toast.makeText(this, I18n.t("已删除"), Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void pickPlugin() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/vnd.android.package-archive", "application/java-archive"});
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("没有可用的文件选择器"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != Activity.RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        File tmp = null;
        try {
            String name = displayName(uri);
            String lower = name.toLowerCase(java.util.Locale.US);
            String suffix = lower.endsWith(".jar") ? ".jar" : ".apk";
            tmp = new File(getCacheDir(), "ik_plugin_" + System.currentTimeMillis() + suffix);
            try (InputStream in = getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                if (in == null) throw new Exception(I18n.t("无法读取文件"));
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            ParserPluginRegistry.Entry e = ParserPluginRegistry.get().importFile(tmp, name);
            Toast.makeText(this, I18n.t("已导入：") + e.name, Toast.LENGTH_SHORT).show();
            renderList();
        } catch (Throwable t) {
            String m = t.getMessage();
            Toast.makeText(this, I18n.t("导入失败：") + (m == null ? t.getClass().getSimpleName() : m),
                    Toast.LENGTH_LONG).show();
        } finally {
            if (tmp != null) tmp.delete();
        }
    }

    private String displayName(Uri uri) {
        String name = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = c.getString(i);
            }
        } catch (Throwable ignored) {
        }
        if (name == null || name.length() == 0) name = "plugin.apk";
        return name;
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

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
