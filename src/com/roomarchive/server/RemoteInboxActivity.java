package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/**
 * 接收箱：手机控手机从对方拉回来的文件都在这儿。
 * 5.5.186 新增。安装包排在最上面并直接给「安装」，其余文件给「打开 / 分享 / 删除」。
 */
public class RemoteInboxActivity extends BaseActivity {

    private String t(String zh) { return I18n.tr(this, zh); }

    private LinearLayout listBox;
    private TextView summary;
    // 5.5.202：接收箱以前只分「安装包 / 其他」两堆，几百个文件只能一路往下翻。
    // 现在按类型筛 + 按名字搜，跟快传接收页一套用法。
    private int filter = 0;          // 0 全部 1 安装包 2 图片视频 3 文档 4 其他
    private String query = "";
    private TextView chips[] = new TextView[5];

    private int dp(float v) { return Tools.dp(this, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, t("手机控手机"));
        setContentView(buildUi());
        refresh();
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), 0);
        root.setBackground(Tools.bgWithGlow(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(12), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(t("接收箱"));
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        TextView rescan = new TextView(this);
        rescan.setText(t("重扫"));
        rescan.setTextSize(12);
        rescan.setTextColor(Tools.textColor(this));
        rescan.setPadding(dp(10), dp(6), dp(10), dp(6));
        rescan.setBackground(Tools.liquidGlassCard(this, 12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.leftMargin = dp(10);
        rescan.setOnClickListener(v -> refresh());
        bar.addView(rescan, rlp);
        root.addView(bar);

        summary = new TextView(this);
        summary.setTextSize(11.5f);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setLineSpacing(dp(3), 1f);
        summary.setPadding(dp(2), dp(6), 0, dp(10));
        root.addView(summary);

        LinearLayout fRow = new LinearLayout(this);
        fRow.setGravity(Gravity.CENTER_VERTICAL);
        final String[] names = {t("全部"), t("安装包"), t("图片视频"), t("文档"), t("其他")};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView ch = new TextView(this);
            ch.setText(names[i]);
            ch.setTextSize(11f);
            ch.setPadding(dp(11), dp(5), dp(11), dp(5));
            ch.setBackground(Tools.liquidGlassCard(this, 14));
            ch.setTextColor(idx == filter ? 0xFF67E8F9 : Tools.subTextColor(this));
            chips[i] = ch;
            ch.setOnClickListener(v -> { filter = idx; paintChips(); refresh(); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) clp.leftMargin = dp(6);
            fRow.addView(ch, clp);
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(fRow);
        root.addView(hs, new LinearLayout.LayoutParams(-1, -2));

        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint(t("搜文件名"));
        search.setTextSize(12);
        search.setSingleLine(true);
        search.setTextColor(Tools.textColor(this));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setBackground(Tools.liquidGlassCard(this, 12));
        search.setPadding(dp(12), dp(7), dp(12), dp(7));
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence x, int a, int b, int c) {
                query = x == null ? "" : x.toString().trim().toLowerCase(java.util.Locale.US);
                refresh();
            }
            @Override public void afterTextChanged(android.text.Editable e) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(8);
        slp.bottomMargin = dp(4);
        root.addView(search, slp);

        ScrollView sv = new ScrollView(this);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, 0, 0, dp(20));
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    private void paintChips() {
        for (int i = 0; i < chips.length; i++) {
            if (chips[i] == null) continue;
            chips[i].setTextColor(i == filter ? 0xFF67E8F9 : Tools.subTextColor(this));
        }
    }

    private static boolean isPicVid(File f) {
        String n = f.getName().toLowerCase(java.util.Locale.US);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
                || n.endsWith(".gif") || n.endsWith(".heic") || n.endsWith(".bmp")
                || n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".mov") || n.endsWith(".avi")
                || n.endsWith(".webm") || n.endsWith(".m4v") || n.endsWith(".3gp");
    }

    private static boolean isDoc(File f) {
        String n = f.getName().toLowerCase(java.util.Locale.US);
        return n.endsWith(".txt") || n.endsWith(".log") || n.endsWith(".pdf") || n.endsWith(".md")
                || n.endsWith(".doc") || n.endsWith(".docx") || n.endsWith(".xls") || n.endsWith(".xlsx")
                || n.endsWith(".ppt") || n.endsWith(".pptx") || n.endsWith(".json") || n.endsWith(".csv")
                || n.endsWith(".xml") || n.endsWith(".html");
    }

    private boolean pass(File f) {
        boolean apk = ApkWatch.isApk(f);
        boolean pv = isPicVid(f);
        boolean doc = isDoc(f);
        if (filter == 1 && !apk) return false;
        if (filter == 2 && !pv) return false;
        if (filter == 3 && !doc) return false;
        if (filter == 4 && (apk || pv || doc)) return false;
        if (!query.isEmpty() && !f.getName().toLowerCase(java.util.Locale.US).contains(query)) return false;
        return true;
    }

    private void refresh() {
        listBox.removeAllViews();
        File dir = ApkWatch.inbox(this);
        List<File> all = ApkWatch.listAll(this);
        int apks = 0, pv = 0, doc = 0;
        for (File f : all) {
            if (ApkWatch.isApk(f)) apks++;
            else if (isPicVid(f)) pv++;
            else if (isDoc(f)) doc++;
        }
        summary.setText(t("目录：") + dir.getAbsolutePath()
                + t("\n共 ") + all.size() + t(" 个：") + apks + t(" 安装包 · ") + pv + t(" 图片视频 · ") + doc + t(" 文档 · ")
                + (all.size() - apks - pv - doc) + t(" 其他")
                + t("\n手机控手机里「下载」和「打包下载」拉回来的东西都在这里。"));

        if (all.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(t("还是空的。\n\n在手机控手机里连上对方 → 工具页「文件管理」→ 选一个文件「下载」，拉回来就会出现在这儿；对方机器上的安装包也会自动被认出来。"));
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setLineSpacing(dp(4), 1f);
            empty.setPadding(dp(6), dp(20), dp(6), 0);
            listBox.addView(empty);
            return;
        }

        java.util.List<File> apkL = new java.util.ArrayList<>(), pvL = new java.util.ArrayList<>(),
                docL = new java.util.ArrayList<>(), othL = new java.util.ArrayList<>();
        for (File f : all) {
            if (!pass(f)) continue;
            if (ApkWatch.isApk(f)) apkL.add(f);
            else if (isPicVid(f)) pvL.add(f);
            else if (isDoc(f)) docL.add(f);
            else othL.add(f);
        }
        if (apkL.isEmpty() && pvL.isEmpty() && docL.isEmpty() && othL.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(t("这个筛选下没有文件，换个类型或清掉搜索词。"));
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setPadding(dp(6), dp(20), dp(6), 0);
            listBox.addView(empty);
            return;
        }
        // 全部时分组，选了具体类型就不再套标题
        boolean grouped = filter == 0;
        if (!apkL.isEmpty()) {
            if (grouped) listBox.addView(groupBar(t("安装包 · ") + apkL.size(), 0xFF0EA5E9));
            for (File f : apkL) listBox.addView(row(f, true));
        }
        if (!pvL.isEmpty()) {
            if (grouped) listBox.addView(groupBar(t("图片视频 · ") + pvL.size(), 0xFF22D3EE));
            for (File f : pvL) listBox.addView(row(f, false));
        }
        if (!docL.isEmpty()) {
            if (grouped) listBox.addView(groupBar(t("文档 · ") + docL.size(), 0xFFA78BFA));
            for (File f : docL) listBox.addView(row(f, false));
        }
        if (!othL.isEmpty()) {
            if (grouped) listBox.addView(groupBar(t("其他 · ") + othL.size(), 0xFF64748B));
            for (File f : othL) listBox.addView(row(f, false));
        }
    }

    private View groupBar(String t, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(11f);
        v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        v.setTextColor(color);
        v.setLetterSpacing(0.06f);
        v.setPadding(dp(4), dp(9), dp(4), dp(5));
        return v;
    }

    private View row(final File f, boolean apk) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(11), dp(12), dp(11));
        card.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(9);
        card.setLayoutParams(lp);

        ImageView ic = new ImageView(this);
        android.graphics.drawable.Drawable d = apk ? ApkWatch.icon(f) : null;
        if (d != null) ic.setImageDrawable(d);
        else ic.setImageDrawable(Icons.of(this, apk ? "installer" : "files", apk ? 0xFF0EA5E9 : 0xFF64748B, 22));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(26), dp(26));
        ilp.rightMargin = dp(10);
        card.addView(ic, ilp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(apk ? ApkWatch.describe(f) : f.getName());
        name.setTextSize(12.5f);
        name.setTextColor(Tools.textColor(this));
        name.setLineSpacing(dp(2), 1f);
        col.addView(name);
        if (!apk) {
            TextView sub = new TextView(this);
            sub.setText(RemoteFiles.human(f.length()) + " · " + when(f.lastModified()));
            sub.setTextSize(10.5f);
            sub.setTextColor(Tools.subTextColor(this));
            sub.setPadding(0, dp(2), 0, 0);
            col.addView(sub);
        }
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView act = new TextView(this);
        act.setText(apk ? t("安装") : t("打开"));
        act.setTextSize(11.5f);
        act.setTextColor(0xFFFFFFFF);
        act.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                apk ? new int[]{0xFF0EA5E9, 0xFF06B6D4} : new int[]{0x33000000, 0x33000000});
        g.setCornerRadius(dp(12));
        act.setBackground(g);
        act.setOnClickListener(v -> {
            if (apk) ApkWatch.install(this, f);
            else openAny(f);
        });
        card.addView(act);

        card.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle(f.getName())
                    .setItems(new String[]{t("分享"), t("删除"), t("看路径")}, (d2, w) -> {
                        if (w == 0) share(f);
                        else if (w == 1) confirmDelete(f);
                        else toast(f.getAbsolutePath());
                    }).show();
            return true;
        });
        return card;
    }

    private void openAny(File f) {
        try {
            String n = f.getName().toLowerCase(java.util.Locale.US);
            String type = n.endsWith(".mp4") ? "video/mp4"
                    : n.endsWith(".png") ? "image/png"
                    : n.endsWith(".jpg") || n.endsWith(".jpeg") ? "image/jpeg"
                    : n.endsWith(".txt") || n.endsWith(".log") ? "text/plain"
                    : "*/*";
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(IkFileProvider.uriFor(this, f), type);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable t) {
            toast(t("没有能打开它的应用"));
        }
    }

    private void share(File f) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_STREAM, IkFileProvider.uriFor(this, f));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, t("分享 ") + f.getName()));
        } catch (Throwable t) {
            toast(t("分享失败"));
        }
    }

    private void confirmDelete(final File f) {
        new AlertDialog.Builder(this)
                .setTitle(t("删除 ") + f.getName() + "？")
                .setMessage(t("只是删本机接收箱里的这一份，对方机器上那份还在。"))
                .setPositiveButton(t("删掉"), (d, w) -> {
                    boolean ok = f.delete();
                    toast(ok ? t("已删") : t("删除失败"));
                    refresh();
                })
                .setNegativeButton(t("算了"), null).show();
    }

    private String when(long t) {
        return new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date(t));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
