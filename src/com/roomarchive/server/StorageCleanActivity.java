package com.roomarchive.server;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 5.6.56：空间清理。
 *
 * 装了几十个页面、几十个 WebView、几百次导出的机器，缓存很快就能堆到几百兆。
 * 这一页只做两件事：把「可以再生」的空间算清楚给你看，然后一键放掉。
 *
 * 口径（刻意保守）：只清缓存、代码缓存、外部缓存、WebView 缓存、诊断日志、临时半截文件。
 * 不碰设置、卡密、隐藏清单、备份 zip、插件、下载产物 —— 删了就找不回来的东西一律不勾。
 */
public class StorageCleanActivity extends BaseActivity {

    /** 一个可清理项。 */
    private static final class Item {
        final String label;
        final String desc;
        File[] roots;
        long size;
        boolean on = true;
        TextView sizeView;
        TextView tick;

        Item(String label, String desc, File... roots) {
            this.label = label;
            this.desc = desc;
            this.roots = roots;
        }
    }

    private final List<Item> items = new ArrayList<>();
    private LinearLayout listBox;
    private TextView totalView;
    private TextView state;
    private LinearLayout bigBox;
    private LinearLayout prodBox;
    private LinearLayout prodHead;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        File files = getFilesDir();
        File data = files.getParentFile() == null ? files : files.getParentFile();
        File webview = new File(data, "app_webview");

        items.add(new Item("内部缓存", "WebView 之外的应用缓存", getCacheDir()));
        items.add(new Item("代码缓存", "运行时编译出的临时 dex", codeCacheDir()));
        items.add(new Item("外部缓存", "相册、分享产生的临时文件", externalCache()));
        items.add(new Item("WebView 缓存", "网页用过的图片与脚本",
                new File(webview, "Default/HTTP Cache"),
                new File(webview, "Default/Code Cache"),
                new File(webview, "Default/Cache"),
                new File(webview, "Default/Service Worker/CacheStorage")));
        items.add(new Item("诊断日志", "自检与报错留的会话日志",
                new File(files, "diag")));
        items.add(new Item("临时半截文件", "下载中断留下的 .part / .tmp",
                files, new File(data, "no_backup")));

        setContentView(buildUi());
        Thread th = new Thread(this::measureAll);
        th.setDaemon(true);
        th.start();
    }

    private String t(String zh) { return I18n.tr(this, zh); }
    private String tf(String tpl, Object... a) { return I18n.tf(this, tpl, a); }
    private int dp(float v) { return Tools.dp(this, v); }

    // ---------------------------------------------------------------- 界面

    private View buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, t("空间清理")));
        TextView sub = new TextView(this);
        sub.setText(t("算清楚缓存占了多少，再一键放掉。设置、卡密、备份、插件、下载的文件都不会动。"));
        sub.setTextSize(12.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(6), 0, dp(12));
        sub.setLineSpacing(dp(2), 1f);
        root.addView(sub);

        // 可清理项
        LinearLayout card = card();
        TextView h1 = title(t("可以清掉的空间"));
        card.addView(h1);

        totalView = new TextView(this);
        totalView.setTextSize(24f);
        totalView.setTypeface(Typeface.DEFAULT_BOLD);
        totalView.setTextColor(0xFF3BD68A);
        totalView.setPadding(0, dp(4), 0, 0);
        totalView.setText("—");
        card.addView(totalView);

        TextView totalSub = new TextView(this);
        totalSub.setText(t("勾选的总量，清完这里会归零"));
        totalSub.setTextSize(11.5f);
        totalSub.setTextColor(0xFF7E889B);
        totalSub.setPadding(0, dp(2), 0, dp(8));
        card.addView(totalSub);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(listBox);
        renderItems();

        TextView clean = UiKit.button(this, t("清理所选"), true, this::confirmClean);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(12);
        card.addView(clean, clp);

        state = new TextView(this);
        state.setTextSize(12f);
        state.setTextColor(0xFF7E889B);
        state.setPadding(dp(2), dp(8), dp(2), 0);
        state.setLineSpacing(dp(2), 1f);
        card.addView(state);

        root.addView(card, cardLp());

        // 大文件
        LinearLayout big = card();
        big.addView(title(t("应用内部的大文件")));
        TextView bigSub = new TextView(this);
        bigSub.setText(t("只做展示，不提供删除：这些多是插件、模型、存档。"));
        bigSub.setTextSize(11.5f);
        bigSub.setTextColor(0xFF7E889B);
        bigSub.setPadding(0, dp(3), 0, dp(6));
        big.addView(bigSub);
        bigBox = new LinearLayout(this);
        bigBox.setOrientation(LinearLayout.VERTICAL);
        big.addView(bigBox);
        root.addView(big, cardLp());

        // 产物目录
        LinearLayout prod = card();
        prodHead = new LinearLayout(this);
        prodHead.setOrientation(LinearLayout.HORIZONTAL);
        prodHead.setGravity(Gravity.CENTER_VERTICAL);
        prodHead.addView(title(t("Download/IK工具箱 占用")),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView open = UiKit.button(this, t("打开目录"), false, () -> openOutDir());
        prodHead.addView(open);
        prod.addView(prodHead);
        TextView prodSub = new TextView(this);
        prodSub.setText(t("你下载、录屏、导出得到的东西都在这里，按需要自己留。"));
        prodSub.setTextSize(11.5f);
        prodSub.setTextColor(0xFF7E889B);
        prodSub.setPadding(0, dp(3), 0, dp(6));
        prod.addView(prodSub);
        prodBox = new LinearLayout(this);
        prodBox.setOrientation(LinearLayout.VERTICAL);
        prod.addView(prodBox);
        root.addView(prod, cardLp());

        return sv;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x0DFFFFFF);
        g.setCornerRadius(dp(16));
        c.setBackground(g);
        return c;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        return lp;
    }

    private TextView title(String s) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(14f);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(Color.WHITE);
        v.setPadding(0, 0, 0, dp(2));
        return v;
    }

    private void renderItems() {
        listBox.removeAllViews();
        for (Item it : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            it.tick = new TextView(this);
            it.tick.setTextSize(13f);
            it.tick.setGravity(Gravity.CENTER);
            it.tick.setWidth(dp(22));
            it.tick.setHeight(dp(22));
            it.tick.setOnClickListener(v -> {
                it.on = !it.on;
                paintTick(it);
                sumTotal();
            });
            row.addView(it.tick);

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(dp(8), 0, dp(8), 0);
            TextView name = new TextView(this);
            name.setText(t(it.label));
            name.setTextSize(13.5f);
            name.setTextColor(Color.WHITE);
            mid.addView(name);
            TextView desc = new TextView(this);
            desc.setText(t(it.desc));
            desc.setTextSize(11f);
            desc.setTextColor(0xFF7E889B);
            mid.addView(desc);
            row.addView(mid, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            it.sizeView = new TextView(this);
            it.sizeView.setTextSize(12.5f);
            it.sizeView.setTextColor(0xFFB8C2D4);
            it.sizeView.setText("…");
            row.addView(it.sizeView);

            row.setOnClickListener(v -> {
                it.on = !it.on;
                paintTick(it);
                sumTotal();
            });
            listBox.addView(row);
            paintTick(it);
        }
    }

    private void paintTick(Item it) {
        if (it.tick == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(6));
        if (it.on) {
            g.setColor(0xFF14B8A6);
            it.tick.setText("✓");
            it.tick.setTextColor(Color.WHITE);
        } else {
            g.setColor(0x1AFFFFFF);
            g.setStroke(dp(1), 0x40FFFFFF);
            it.tick.setText("");
        }
        it.tick.setBackground(g);
    }

    private void sumTotal() {
        long s = 0;
        for (Item it : items) if (it.on) s += it.size;
        totalView.setText(sizeText(s));
    }

    // ---------------------------------------------------------------- 统计

    private void measureAll() {
        for (Item it : items) {
            long v = 0;
            if (it.roots != null) {
                for (File r : it.roots) {
                    if (r == null) continue;
                    if ("临时半截文件".equals(it.label)) v += tempSize(r, 0);
                    else v += size(r);
                }
            }
            it.size = v;
        }
        List<File> bigs = topFiles();
        List<Object[]> prods = prodDirs();
        runOnUiThread(() -> {
            for (Item it : items) if (it.sizeView != null) it.sizeView.setText(sizeText(it.size));
            sumTotal();
            renderBig(bigs);
            renderProds(prods);
        });
    }

    private long size(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long s = 0;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) s += size(x);
        return s;
    }

    /** 只算半截文件，避免把整个目录算成"临时"。 */
    private long tempSize(File dir, int depth) {
        if (dir == null || depth > 4 || !dir.exists()) return 0;
        if (dir.isFile()) {
            String n = dir.getName().toLowerCase(Locale.US);
            return (n.endsWith(".part") || n.endsWith(".tmp") || n.endsWith(".download")) ? dir.length() : 0;
        }
        long s = 0;
        File[] fs = dir.listFiles();
        if (fs != null) for (File x : fs) s += tempSize(x, depth + 1);
        return s;
    }

    /** 内部存储里体积最大的几项，跳过缓存与 so。 */
    private List<File> topFiles() {
        List<File> out = new ArrayList<>();
        File data = getFilesDir().getParentFile();
        if (data == null) return out;
        collect(data, 0, out);
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.length(), a.length());
            }
        });
        return out.size() > 8 ? new ArrayList<>(out.subList(0, 8)) : out;
    }

    private void collect(File dir, int depth, List<File> out) {
        if (dir == null || depth > 4) return;
        String n = dir.getName();
        if (depth > 0 && ("cache".equals(n) || "code_cache".equals(n)
                || "lib".equals(n) || "app_webview".equals(n))) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                collect(f, depth + 1, out);
            } else if (f.length() >= 3L * 1024 * 1024) {
                out.add(f);
            }
        }
    }

    private void renderBig(List<File> files) {
        bigBox.removeAllViews();
        if (files.isEmpty()) {
            TextView e = new TextView(this);
            e.setText(t("没有超过 3 MB 的单文件"));
            e.setTextSize(12f);
            e.setTextColor(0xFF7E889B);
            e.setPadding(0, dp(4), 0, 0);
            bigBox.addView(e);
            return;
        }
        File data = getFilesDir().getParentFile();
        for (File f : files) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView p = new TextView(this);
            String path = f.getAbsolutePath();
            if (data != null && path.startsWith(data.getAbsolutePath())) {
                path = "…" + path.substring(data.getAbsolutePath().length());
            }
            p.setText(path);
            p.setTextSize(11.5f);
            p.setTextColor(0xFFB8C2D4);
            p.setSingleLine(true);
            p.setEllipsize(android.text.TextUtils.TruncateAt.START);
            row.addView(p, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView sz = new TextView(this);
            sz.setText(sizeText(f.length()));
            sz.setTextSize(11.5f);
            sz.setTextColor(0xFF7E889B);
            sz.setPadding(dp(8), 0, 0, 0);
            row.addView(sz);
            bigBox.addView(row);
        }
    }

    private List<Object[]> prodDirs() {
        List<Object[]> out = new ArrayList<>();
        try {
            File d = FileStore.outDir(StorageCleanActivity.this);
            if (d == null || !d.exists()) return out;
            File[] fs = d.listFiles();
            if (fs == null) return out;
            for (File f : fs) {
                if (!f.isDirectory()) continue;
                int n = count(f);
                out.add(new Object[]{f.getName(), size(f), n});
            }
            Collections.sort(out, new Comparator<Object[]>() {
                @Override
                public int compare(Object[] a, Object[] b) {
                    return Long.compare((Long) b[1], (Long) a[1]);
                }
            });
        } catch (Throwable ignored) {
        }
        return out;
    }

    private int count(File dir) {
        int n = 0;
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        for (File f : fs) n += f.isDirectory() ? count(f) : 1;
        return n;
    }

    private void renderProds(List<Object[]> rows) {
        prodBox.removeAllViews();
        if (rows.isEmpty()) {
            TextView e = new TextView(this);
            e.setText(t("还没有产物目录"));
            e.setTextSize(12f);
            e.setTextColor(0xFF7E889B);
            e.setPadding(0, dp(4), 0, 0);
            prodBox.addView(e);
            return;
        }
        for (Object[] r : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(5), 0, dp(5));

            TextView n = new TextView(this);
            n.setText((String) r[0]);
            n.setTextSize(12.5f);
            n.setTextColor(Color.WHITE);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(n, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView sz = new TextView(this);
            sz.setText(tf("%s · %s 个文件", sizeText((Long) r[1]), String.valueOf((Integer) r[2])));
            sz.setTextSize(11.5f);
            sz.setTextColor(0xFF7E889B);
            sz.setPadding(dp(8), 0, 0, 0);
            row.addView(sz);
            prodBox.addView(row);
        }
    }

    // ---------------------------------------------------------------- 清理

    private void confirmClean() {
        long total = 0;
        for (Item it : items) if (it.on) total += it.size;
        if (total <= 0) {
            Tools.snackbar(this, t("现在没有可清理的空间"), null, null);
            return;
        }
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(t("清理所选空间"))
                    .setMessage(tf("会释放约 %s。设置、卡密、备份、插件、下载的文件都不会动。", sizeText(total)))
                    .setPositiveButton(t("清理"), (d, w) -> doClean())
                    .setNegativeButton(t("取消"), null)
                    .show();
        } catch (Throwable e) {
            Tools.snackbar(this, t("打不开确认框：") + e.getMessage(), null, null);
        }
    }

    private void openOutDir() {
        try {
            File d = FileStore.outDir(StorageCleanActivity.this);
            if (d == null || !d.exists()) {
                Tools.snackbar(this, t("目录还没生成"), null, null);
                return;
            }
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW);
            i.setDataAndType(IkFileProvider.uriFor(this, d), "resource/folder");
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable e) {
            try {
                File d = FileStore.outDir(StorageCleanActivity.this);
                Tools.snackbar(this, t("系统没有支持打开文件夹的应用，路径是：")
                        + (d == null ? "" : "\n" + d.getAbsolutePath()), null, null);
            } catch (Throwable ignored) {
            }
        }
    }

    private void doClean() {
        long before = 0;
        for (Item it : items) if (it.on) before += it.size;
        for (Item it : items) {
            if (!it.on || it.roots == null) continue;
            for (File r : it.roots) {
                if (r == null) continue;
                if ("临时半截文件".equals(it.label)) rmTemp(r, 0);
                else rmTree(r);
                // 缓存目录删掉后要重建，否则系统缓存 API 会拿到空指针
                if (("内部缓存".equals(it.label) || "代码缓存".equals(it.label))
                        && r.getParentFile() != null) {
                    try { r.mkdirs(); } catch (Throwable ignored) { }
                }
            }
        }
        // 通知系统把缩略图与缓存统计刷新一遍
        try { sendBroadcast(new android.content.Intent(android.content.Intent.ACTION_MEDIA_SCANNER_SCAN_FILE,
                android.net.Uri.fromFile(getFilesDir()))); } catch (Throwable ignored) { }

        state.setTextColor(0xFF3BD68A);
        state.setText(tf("清理完成，释放了 %s。下次统计会重新算一遍。", sizeText(before)));
        Tools.snackbar(this, t("清理完成"), null, null);
        Thread th = new Thread(this::measureAll);
        th.setDaemon(true);
        th.start();
    }

    private void rmTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isFile()) {
            try { f.delete(); } catch (Throwable ignored) { }
            return;
        }
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) rmTree(x);
        try { f.delete(); } catch (Throwable ignored) { }
    }

    private void rmTemp(File dir, int depth) {
        if (dir == null || depth > 4 || !dir.exists()) return;
        if (dir.isFile()) {
            String n = dir.getName().toLowerCase(Locale.US);
            if (n.endsWith(".part") || n.endsWith(".tmp") || n.endsWith(".download")) {
                try { dir.delete(); } catch (Throwable ignored) { }
            }
            return;
        }
        File[] fs = dir.listFiles();
        if (fs != null) for (File x : fs) rmTemp(x, depth + 1);
    }

    // ---------------------------------------------------------------- 杂项

    private File codeCacheDir() {
        try { return getCodeCacheDir(); } catch (Throwable e) { return null; }
    }

    private File externalCache() {
        try { return getExternalCacheDir(); } catch (Throwable e) { return null; }
    }

    private String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.2f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
    }
}
