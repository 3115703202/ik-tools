package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 英文漏词自检（5.6.51）。
 *
 * 英文模式下凡是有中文原文没查到英文词条的，I18n 都会按「首次出现」记一条
 * i18n-miss 诊断日志；这个页面把那份记录直接摆出来，不用再去总日志里筛。
 *
 * 用法：切到 English → 各页面点一圈 → 回这里看还差哪些原文 → 复制 / 导出后补词典。
 * 数据只在本机，不联网、不上传。
 */
public class I18nCheckActivity extends BaseActivity {

    private static final int MAX_SHOW = 600;

    private final List<String> items = new ArrayList<>();
    private TextView summary, emptyTv;
    private ListView list;
    private Adapter adapter;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("英文漏词自检"));
        buildUi();
        reload();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(14), dp(18), dp(14), dp(10));

        TextView title = Tools.pageTitle(this, I18n.t("英文漏词自检"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        summary = new TextView(this);
        summary.setTextSize(11.5f);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0, dp(6), 0, dp(8));
        root.addView(summary);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(btn(I18n.t("刷新"), false, v -> reload()));
        row.addView(btn(I18n.t("复制"), false, v -> copyAll()));
        row.addView(btn(I18n.t("导出"), false, v -> export()));
        row.addView(btn(I18n.t("清空"), true, v -> {
            I18n.clearMisses();
            reload();
            toast(I18n.t("已清空本进程记录，重新点一圈页面再看"));
        }));
        root.addView(row);

        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setBackgroundColor(Color.TRANSPARENT);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            if (pos < 0 || pos >= items.size()) return;
            copyOne(items.get(pos));
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        emptyTv = new TextView(this);
        emptyTv.setTextSize(12);
        emptyTv.setTextColor(Tools.subTextColor(this));
        emptyTv.setGravity(Gravity.CENTER);
        emptyTv.setPadding(dp(10), dp(12), dp(10), dp(6));
        emptyTv.setText(I18n.t("没有漏词。切到 English 后把各页面点一圈，再回这里刷新。"));
        root.addView(emptyTv);

        TextView foot = new TextView(this);
        foot.setText(I18n.t("判定口径：只有中文原文在词典里查不到才算漏词；数字模板（共 {n} 项）会先归一成 {n} 再查。点任意一条复制，长清单用「复制」或「导出」整批发给开发者。"));
        foot.setTextSize(10.5f);
        foot.setTextColor(Tools.subTextColor(this));
        foot.setLineSpacing(dp(2), 1.0f);
        root.addView(foot);

        setContentView(root);
    }

    // ===================== 数据 =====================

    private void reload() {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        // 1) 本进程累积（最新、最准）
        for (String s : I18n.misses()) {
            if (s != null && !s.trim().isEmpty()) set.add(s);
        }
        // 2) 诊断日志里历史记录（跨进程，重启也能看到上次走查的漏词）
        try {
            String text = DiagLog.history(200 * 1024);
            for (String raw : text.split("\n")) {
                int i = raw.indexOf("[i18n-miss] ");
                if (i < 0) continue;
                String msg = raw.substring(i + "[i18n-miss] ".length());
                if (!msg.trim().isEmpty()) set.add(msg);
            }
        } catch (Throwable ignored) {}

        items.clear();
        for (String s : set) {
            if (items.size() >= MAX_SHOW) break;
            items.add(s);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        if (emptyTv != null) emptyTv.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        if (summary != null) {
            summary.setText(I18n.t("词典 ") + I18n.dictCount(this) + I18n.t(" 条 · ")
                    + (I18n.isEn(this) ? "English" : I18n.t("中文")) + I18n.t(" · 本次漏词 ")
                    + items.size() + I18n.t(" 条"));
        }
    }

    private String body() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            sb.append(i + 1).append(". ").append(items.get(i)).append('\n');
        }
        return sb.toString();
    }

    private void copyAll() {
        if (items.isEmpty()) {
            toast(I18n.t("当前没有可复制的内容"));
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("ik_i18n_miss", body()));
        toast(I18n.t("已复制 ") + items.size() + I18n.t(" 条"));
        P0.action(I18n.t("英文漏词自检"), I18n.t("复制"), items.size() + I18n.t(" 条"));
    }

    private void copyOne(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("ik_i18n_miss_one", s));
        toast(I18n.t("已复制这条原文"));
    }

    private void export() {
        if (items.isEmpty()) {
            toast(I18n.t("当前没有可导出的内容"));
            return;
        }
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("日志"));
            if (!dir.exists() && !dir.mkdirs()) dir = new File(getFilesDir(), "diag");
            String stamp = new SimpleDateFormat("MMdd-HHmm", Locale.US).format(new Date());
            File f = new File(dir, "英文漏词-" + stamp + ".txt");
            StringBuilder sb = new StringBuilder(I18n.t("IK工具箱 英文漏词自检 · ") + Brand.name(this)
                    + I18n.t("\n导出时间：") + stamp + I18n.t("\n词典条数：") + I18n.dictCount(this) + "\n\n");
            sb.append(body());
            FileOutputStream out = new FileOutputStream(f);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
            toast(I18n.t("已导出：") + f.getAbsolutePath());
            P0.action(I18n.t("英文漏词自检"), I18n.t("导出"), f.getAbsolutePath());
        } catch (Throwable t) {
            toast(I18n.t("导出失败：") + t.getMessage());
        }
    }

    // ===================== 视图 =====================

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int pos, View cv, ViewGroup parent) {
            LinearLayout box = new LinearLayout(I18nCheckActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(13), dp(11), dp(13), dp(11));
            box.setBackground(Tools.glassCard(I18nCheckActivity.this, 14));

            TextView idx = new TextView(I18nCheckActivity.this);
            idx.setText("#" + (pos + 1));
            idx.setTextSize(10);
            idx.setTextColor(Tools.subTextColor(I18nCheckActivity.this));
            box.addView(idx);

            TextView tv = new TextView(I18nCheckActivity.this);
            tv.setText(items.get(pos));
            tv.setTextSize(12.5f);
            tv.setTextColor(Tools.textColor(I18nCheckActivity.this));
            tv.setLineSpacing(dp(2), 1.05f);
            box.addView(tv);
            return box;
        }
    }

    private View btn(String text, boolean warn, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(12.5f);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(9), dp(14), dp(9));
        b.setTextColor(warn ? 0xFFFF9A6B : Tools.textColor(this));
        b.setBackground(Tools.glassCard(this, 999));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        Tools.touch48(b);
        return b;
    }

    private void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
