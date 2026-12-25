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

    private LinearLayout listBox;
    private TextView summary;

    private int dp(float v) { return Tools.dp(this, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, "手机控手机");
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
        title.setText("接收箱");
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        TextView rescan = new TextView(this);
        rescan.setText("重扫");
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

        ScrollView sv = new ScrollView(this);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, 0, 0, dp(20));
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    private void refresh() {
        listBox.removeAllViews();
        File dir = ApkWatch.inbox(this);
        List<File> all = ApkWatch.listAll(this);
        int apks = 0;
        for (File f : all) if (ApkWatch.isApk(f)) apks++;
        summary.setText("目录：" + dir.getAbsolutePath()
                + "\n共 " + all.size() + " 个文件，其中 " + apks + " 个安装包。"
                + "手机控手机里「下载」和「打包下载」拉回来的东西都在这里。");

        if (all.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还是空的。\n\n在手机控手机里连上对方 → 工具页「文件管理」→ 选一个文件「下载」，拉回来就会出现在这儿；对方机器上的安装包也会自动被认出来。");
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setLineSpacing(dp(4), 1f);
            empty.setPadding(dp(6), dp(20), dp(6), 0);
            listBox.addView(empty);
            return;
        }

        // 安装包优先
        for (File f : all) {
            if (ApkWatch.isApk(f)) listBox.addView(row(f, true));
        }
        for (File f : all) {
            if (!ApkWatch.isApk(f)) listBox.addView(row(f, false));
        }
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
        act.setText(apk ? "安装" : "打开");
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
                    .setItems(new String[]{"分享", "删除", "看路径"}, (d2, w) -> {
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
            toast("没有能打开它的应用");
        }
    }

    private void share(File f) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_STREAM, IkFileProvider.uriFor(this, f));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享 " + f.getName()));
        } catch (Throwable t) {
            toast("分享失败");
        }
    }

    private void confirmDelete(final File f) {
        new AlertDialog.Builder(this)
                .setTitle("删除 " + f.getName() + "？")
                .setMessage("只是删本机接收箱里的这一份，对方机器上那份还在。")
                .setPositiveButton("删掉", (d, w) -> {
                    boolean ok = f.delete();
                    toast(ok ? "已删" : "删除失败");
                    refresh();
                })
                .setNegativeButton("算了", null).show();
    }

    private String when(long t) {
        return new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date(t));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
