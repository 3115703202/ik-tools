package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 5.6.57：使用台账。
 *
 * 92 个工具，真正每天用的往往不到十个，剩下的只是想不起来在哪。
 * 这一页把本地记录摊开：本月开过几次、累计几次、最后一次什么时候、最近按顺序用过哪些。
 * 数据在 Usage（ik_usage）里，和「匿名统计」是两回事 —— 关掉上报不影响这里。
 */
public class UsageActivity extends BaseActivity {

    private static final int TAB_WEEK = 3;
    private static final int TAB_MONTH = 0;
    private static final int TAB_ALL = 1;
    private static final int TAB_RECENT = 2;

    private int tab = TAB_MONTH;
    private LinearLayout listBox;
    private TextView tabMonth, tabAll, tabRecent, tabWeek;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 5.6.67：从「本周小结」点进来直接落在本周榜
        tab = getIntent().getIntExtra("tab", TAB_MONTH);
        if (tab < 0 || tab > 3) tab = TAB_MONTH;
        setContentView(buildUi());
        render();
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

        root.addView(Tools.pageTitle(this, t("使用台账")));
        TextView sub = new TextView(this);
        sub.setText(t("只记录工具 id 与打开次数，存在本机。关掉匿名统计也不影响这里的排序。"));
        sub.setTextSize(12.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(6), 0, dp(12));
        sub.setLineSpacing(dp(2), 1f);
        root.addView(sub);

        // 三个数字
        LinearLayout stat = card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // 5.6.63：第一格换成「本周打开」，最近习惯比历史总量更值得看
        row.addView(statCell(t("本周打开"), String.valueOf(Usage.weekTotal(this))),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(statCell(t("本月打开"), String.valueOf(monthTotal())),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(statCell(t("累计打开"), String.valueOf(Usage.total(this))),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        stat.addView(row);

        // 5.6.60：加一条覆盖率进度，一眼看到 93 项里还剩多少没碰过
        int usedN = Usage.distinct(this);
        int allN = Math.max(Tools.ALL.length, 1);
        android.widget.ProgressBar pb = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        pb.setMax(allN);
        pb.setProgress(Math.min(usedN, allN));
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF3BD68A));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(4));
        plp.topMargin = dp(12);
        stat.addView(pb, plp);

        TextView cov = new TextView(this);
        cov.setText(tf("本周用过 %s 项", String.valueOf(Usage.distinctWeek(this)))
                + " · " + tf("%s / %s 项已用过", String.valueOf(usedN), String.valueOf(allN))
                + " · " + tf("还剩 %s 项没碰过", String.valueOf(Math.max(allN - usedN, 0))));
        cov.setTextSize(11.5f);
        cov.setTextColor(Tools.subTextColor(this));
        cov.setPadding(0, dp(6), 0, 0);
        stat.addView(cov);

        root.addView(stat, cardLp());

        // 分段
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabWeek = UiKit.button(this, t("本周榜"), false, () -> setTab(TAB_WEEK));
        tabMonth = UiKit.button(this, t("本月榜"), false, () -> setTab(TAB_MONTH));
        tabAll = UiKit.button(this, t("累计榜"), false, () -> setTab(TAB_ALL));
        tabRecent = UiKit.button(this, t("最近"), false, () -> setTab(TAB_RECENT));
        LinearLayout.LayoutParams t0 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        t0.rightMargin = dp(8);
        tabs.addView(tabWeek, t0);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.rightMargin = dp(8);
        tabs.addView(tabMonth, tp);
        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp2.rightMargin = dp(8);
        tabs.addView(tabAll, tp2);
        tabs.addView(tabRecent, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(12);
        root.addView(tabs, tlp);

        LinearLayout list = card();
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        list.addView(listBox);
        root.addView(list, cardLp());

        // 操作
        LinearLayout ops = new LinearLayout(this);
        ops.setOrientation(LinearLayout.HORIZONTAL);
        TextView exp = UiKit.button(this, t("复制台账"), false, this::exportText);
        TextView clr = UiKit.button(this, t("清空记录"), false, this::confirmClear);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ep.rightMargin = dp(8);
        ops.addView(exp, ep);
        ops.addView(clr, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(ops);

        // 5.6.58：搜索框记下的词单独清，不连带台账
        if (!Usage.searches(this).isEmpty()) {
            TextView cs = UiKit.button(this, t("清空搜索历史"), false, this::confirmClearSearch);
            LinearLayout.LayoutParams csp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            csp.topMargin = dp(8);
            root.addView(cs, csp);
        }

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

    private View statCell(String label, String value) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(20f);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(0xFF3BD68A);
        c.addView(v);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11.5f);
        l.setTextColor(0xFF7E889B);
        l.setPadding(0, dp(2), 0, 0);
        c.addView(l);
        return c;
    }

    private void setTab(int which) {
        tab = which;
        render();
    }

    private void paintTabs() {
        paintTab(tabWeek, tab == TAB_WEEK);
        paintTab(tabMonth, tab == TAB_MONTH);
        paintTab(tabAll, tab == TAB_ALL);
        paintTab(tabRecent, tab == TAB_RECENT);
    }

    private void paintTab(TextView v, boolean on) {
        if (v == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(999));
        if (on) {
            g.setColor(0xFF14B8A6);
            v.setTextColor(Color.WHITE);
        } else {
            g.setColor(0x14FFFFFF);
            g.setStroke(dp(1), 0x33FFFFFF);
            v.setTextColor(0xFFB8C2D4);
        }
        v.setBackground(g);
    }

    // ---------------------------------------------------------------- 列表

    private void render() {
        paintTabs();
        listBox.removeAllViews();
        List<String> ids;
        boolean byCount = true;
        if (tab == TAB_WEEK) {
            ids = Usage.topWeek(this, 20);
        } else if (tab == TAB_MONTH) {
            ids = Usage.topMonth(this, 20);
        } else if (tab == TAB_ALL) {
            ids = Usage.topAll(this, 20);
        } else {
            ids = Usage.recent(this);
            byCount = false;
        }
        if (ids.isEmpty()) {
            TextView e = new TextView(this);
            e.setText(t("还没有记录。随便打开几个工具，这里就会有数据。"));
            e.setTextSize(12.5f);
            e.setTextColor(0xFF7E889B);
            e.setPadding(0, dp(6), 0, dp(6));
            e.setLineSpacing(dp(2), 1f);
            listBox.addView(e);
            return;
        }
        int rank = 0;
        for (String id : ids) {
            Tools.Tool tool = findTool(id);
            if (tool == null) continue;
            rank++;
            long cnt = -1;
            if (byCount) {
                if (tab == TAB_WEEK) cnt = Usage.weekCount(this, id);
                else if (tab == TAB_MONTH) cnt = Usage.monthCount(this, id);
                else cnt = Usage.count(this, id);
            }
            listBox.addView(row(rank, tool, cnt));
        }
    }

    private Tools.Tool findTool(String id) {
        for (Tools.Tool t0 : Tools.ALL) if (t0.id.equals(id)) return t0;
        return null;
    }

    private View row(int rank, Tools.Tool tool, long cnt) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(7), 0, dp(7));
        r.setClickable(true);
        r.setOnClickListener(v -> {
            try {
                Usage.open(this, tool.id);
                Intent i = new Intent(this, tool.activity);
                startActivity(i);
                render();
            } catch (Throwable e) {
                Tools.snackbar(this, t("打不开：") + e.getMessage(), null, null);
            }
        });

        TextView idx = new TextView(this);
        idx.setText(String.valueOf(rank));
        idx.setTextSize(12f);
        idx.setTextColor(rank <= 3 ? 0xFF3BD68A : 0xFF7E889B);
        idx.setGravity(Gravity.CENTER);
        idx.setWidth(dp(24));
        r.addView(idx);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(6), 0, dp(8), 0);
        TextView name = new TextView(this);
        name.setText(I18n.t(tool.name));
        name.setTextSize(13.5f);
        name.setTextColor(Color.WHITE);
        name.setSingleLine(true);
        mid.addView(name);
        TextView meta = new TextView(this);
        long last = Usage.lastTs(this, tool.id);
        meta.setText(last > 0 ? t("最后 ") + timeText(last) : t("没有时间记录"));
        meta.setTextSize(11f);
        meta.setTextColor(0xFF7E889B);
        mid.addView(meta);
        r.addView(mid, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView num = new TextView(this);
        if (cnt >= 0) {
            num.setText(tf("%s 次", String.valueOf(cnt)));
        } else {
            num.setText(t("最近"));
        }
        num.setTextSize(12.5f);
        num.setTextColor(0xFFB8C2D4);
        r.addView(num);

        // 5.6.59：最近这一栏允许单条移除——Usage.forget 早就有了，之前没有入口
        if (cnt < 0) {
            TextView del = new TextView(this);
            del.setText("✕");
            del.setTextSize(13f);
            del.setTextColor(0xFF7E889B);
            del.setGravity(Gravity.CENTER);
            del.setPadding(dp(10), dp(2), 0, dp(2));
            del.setClickable(true);
            del.setOnClickListener(v -> {
                Usage.forget(this, tool.id);
                render();
                Tools.snackbar(this, t("已从最近移除"), null, null);
            });
            r.addView(del);
        }
        return r;
    }

    private int monthTotal() {
        int s = 0;
        for (Tools.Tool tool : Tools.ALL) s += Usage.monthCount(this, tool.id);
        return s;
    }

    private String timeText(long ms) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    // ---------------------------------------------------------------- 操作

    private void exportText() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(tf("IK 工具箱使用台账 · %s", Usage.monthKey())).append('\n');
            sb.append(tf("累计打开 %s 次，用过 %s 个工具", String.valueOf(Usage.total(this)),
                    String.valueOf(Usage.distinct(this)))).append('\n');
            sb.append("---- ").append(t("本月榜")).append(" ----\n");
            List<String> m = Usage.topMonth(this, 20);
            for (int i = 0; i < m.size(); i++) {
                Tools.Tool tool = findTool(m.get(i));
                if (tool == null) continue;
                sb.append(i + 1).append(". ").append(I18n.t(tool.name)).append("  ")
                        .append(Usage.monthCount(this, m.get(i))).append(t(" 次")).append('\n');
            }
            sb.append("---- ").append(t("累计榜")).append(" ----\n");
            List<String> a = Usage.topAll(this, 20);
            for (int i = 0; i < a.size(); i++) {
                Tools.Tool tool = findTool(a.get(i));
                if (tool == null) continue;
                sb.append(i + 1).append(". ").append(I18n.t(tool.name)).append("  ")
                        .append(Usage.count(this, a.get(i))).append(t(" 次")).append('\n');
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("ik-usage", sb.toString()));
            Tools.snackbar(this, t("台账已复制"), null, null);
        } catch (Throwable e) {
            Tools.snackbar(this, t("复制失败：") + e.getMessage(), null, null);
        }
    }

    private void confirmClearSearch() {
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(t("清空搜索历史"))
                    .setMessage(t("只清掉工具页搜索框里记下的词，使用次数和台账不受影响。"))
                    .setPositiveButton(t("清空"), (d, w) -> {
                        Usage.clearSearches(this);
                        render();
                        Tools.snackbar(this, t("已清空搜索历史"), null, null);
                    })
                    .setNegativeButton(t("取消"), null)
                    .show();
        } catch (Throwable e) {
            Tools.snackbar(this, t("打不开确认框：") + e.getMessage(), null, null);
        }
    }

    private void confirmClear() {
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(t("清空使用记录"))
                    .setMessage(t("清空后首页「常用工具」会回到默认的四项，最近使用也会清空。工具本身不受影响。"))
                    .setPositiveButton(t("清空"), (d, w) -> {
                        Usage.clear(this);
                        render();
                        Tools.snackbar(this, t("已清空"), null, null);
                    })
                    .setNegativeButton(t("取消"), null)
                    .show();
        } catch (Throwable e) {
            Tools.snackbar(this, t("打不开确认框：") + e.getMessage(), null, null);
        }
    }
}
