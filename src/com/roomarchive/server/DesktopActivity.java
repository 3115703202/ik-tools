package com.roomarchive.server;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 手机变电脑：自适应横屏桌面。
 * v5.5.85：分类 tab + 拼音搜索（全拼/首字母）+ 空态三态 + 最近使用可清空。
 */
public class DesktopActivity extends BaseActivity {

    private static final String SP = "desktop_state";
    private static final String KEY_RECENT = "recents";
    private static final String KEY_CAT = "category";
    private static final String ALL = "全部";

    private LinearLayout recentRow;
    private LinearLayout tabRow;
    private HorizontalScrollView hsTabs;
    private GlassStrip.Host glassTop;
    private GridLayout grid;
    private LinearLayout emptyBox;
    private TextView emptyTitle;
    private TextView emptyHint;
    private TextView emptyAction;
    private TextView countLabel;
    private EditText search;
    private TextView clearBtn;
    private int columns;

    private String category = ALL;
    private String query = "";

    @Override
    protected void onResume() {
        super.onResume();
        if (glassTop != null) glassTop.refresh();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        Tools.applyStatusBar(this);
        getWindow().setStatusBarColor(0xFF0A1018);

        int widthDp = getResources().getConfiguration().screenWidthDp;
        columns = Math.max(3, Math.min(6, widthDp / 130));
        category = getSharedPreferences(SP, MODE_PRIVATE).getString(KEY_CAT, ALL);
        if (!ALL.equals(category) && !allCategories().contains(category)) category = ALL;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A1018);
        root.setPadding(dp(18), dp(12), dp(18), dp(10));

        // P1-1：首页顶部一条横滑玻璃（原版 fluidglass 直跑，只换业务外壳）
        int stripHome = Math.round(getResources().getDimension(R.dimen.glass_card_height_strip_home)
                / getResources().getDisplayMetrics().density);
        glassTop = GlassStrip.createHost(this, stripHome, 24);
        root.addView(glassTop, new LinearLayout.LayoutParams(-1,
                getResources().getDimensionPixelSize(R.dimen.glass_card_height_strip_home) + dp(8)));

        root.addView(buildBar(), new LinearLayout.LayoutParams(-1, dp(48)));
        root.addView(buildTabs(), new LinearLayout.LayoutParams(-1, dp(40)));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        sv.addView(body);

        LinearLayout recentHead = new LinearLayout(this);
        recentHead.setOrientation(LinearLayout.HORIZONTAL);
        recentHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView recentTitle = new TextView(this);
        recentTitle.setText(I18n.t("最近使用"));
        recentTitle.setTextSize(10);
        recentTitle.setTextColor(0xFF7E93A6);
        recentTitle.setPadding(dp(4), dp(12), 0, dp(6));
        recentHead.addView(recentTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView clearRecent = new TextView(this);
        clearRecent.setText(I18n.t("清空"));
        clearRecent.setTextSize(10);
        clearRecent.setTextColor(0xFF5F7285);
        clearRecent.setPadding(dp(12), dp(10), dp(4), dp(4));
        clearRecent.setOnClickListener(v -> {
            getSharedPreferences(SP, MODE_PRIVATE).edit().remove(KEY_RECENT).apply();
            buildRecent();
        });
        recentHead.addView(clearRecent);
        body.addView(recentHead);

        recentRow = new LinearLayout(this);
        recentRow.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(recentRow);

        countLabel = new TextView(this);
        countLabel.setTextSize(10);
        countLabel.setTextColor(0xFF5F7285);
        countLabel.setPadding(dp(4), dp(10), 0, 0);
        body.addView(countLabel);

        grid = new GridLayout(this);
        grid.setColumnCount(columns);
        grid.setPadding(0, dp(2), 0, dp(14));
        body.addView(grid);

        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        emptyBox.setPadding(0, dp(28), 0, dp(28));
        emptyTitle = new TextView(this);
        emptyTitle.setTextSize(13);
        emptyTitle.setTextColor(0xFF9FB4C6);
        emptyTitle.setGravity(Gravity.CENTER);
        emptyBox.addView(emptyTitle);
        emptyHint = new TextView(this);
        emptyHint.setTextSize(10.5f);
        emptyHint.setTextColor(0xFF5F7285);
        emptyHint.setGravity(Gravity.CENTER);
        emptyHint.setPadding(0, dp(6), 0, 0);
        emptyBox.addView(emptyHint);
        emptyAction = new TextView(this);
        emptyAction.setTextSize(11);
        emptyAction.setTextColor(Color.WHITE);
        emptyAction.setGravity(Gravity.CENTER);
        emptyAction.setPadding(dp(16), dp(8), dp(16), dp(8));
        emptyAction.setBackground(bg(0xFF1E3A52, 16));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
        alp.topMargin = dp(12);
        emptyAction.setLayoutParams(alp);
        emptyBox.addView(emptyAction);
        emptyBox.setVisibility(View.GONE);
        body.addView(emptyBox);

        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        buildRecent();
        render();
    }

    private View buildBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        TextView logo = new TextView(this);
        logo.setText(I18n.t("IK 桌面"));
        logo.setTextSize(18);
        logo.setTextColor(Color.WHITE);
        logo.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bar.addView(logo);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(bg(0xFF152232, 8));
        box.setPadding(dp(8), 0, dp(4), 0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        blp.leftMargin = dp(16);
        blp.rightMargin = dp(14);

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint(I18n.t("搜功能 / 拼音，如 bianse、mf"));
        search.setTextSize(12);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(0xFF7E93A6);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(0, 0, 0, 0);
        box.addView(search, new LinearLayout.LayoutParams(0, dp(34), 1f));

        clearBtn = new TextView(this);
        clearBtn.setText("×");
        clearBtn.setTextSize(16);
        clearBtn.setTextColor(0xFF9FB4C6);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(v -> search.setText(""));
        box.addView(clearBtn, new LinearLayout.LayoutParams(dp(26), dp(26)));
        bar.addView(box, blp);

        TextView exit = new TextView(this);
        exit.setText(I18n.t("退出"));
        exit.setTextSize(12);
        exit.setTextColor(0xFF9FB4C6);
        exit.setPadding(dp(12), dp(6), dp(12), dp(6));
        exit.setBackground(bg(0xFF152232, 8));
        exit.setOnClickListener(v -> finish());
        bar.addView(exit);

        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int bb, int d) {}
            public void onTextChanged(CharSequence c, int a, int bb, int d) {}
            public void afterTextChanged(Editable e) {
                query = e.toString().trim();
                clearBtn.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                render(false);
            }
        });
        return bar;
    }

    private View buildTabs() {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hsTabs = hs;
        hs.setHorizontalScrollBarEnabled(false);
        hs.setFillViewport(false);
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        hs.addView(tabRow);
        for (String c : allCategories()) {
            TextView chip = new TextView(this);
            chip.setText(ALL.equals(c) ? I18n.t(this, "全部") : I18n.t(this, c));
            chip.setTextSize(11);
            chip.setTag(c);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                category = (String) v.getTag();
                getSharedPreferences(SP, MODE_PRIVATE).edit().putString(KEY_CAT, category).apply();
                paintTabs();
                render();
            });
            tabRow.addView(chip);
        }
        paintTabs();
        return hs;
    }

    private void paintTabs() {
        for (int i = 0; i < tabRow.getChildCount(); i++) {
            TextView chip = (TextView) tabRow.getChildAt(i);
            boolean on = category.equals(chip.getTag());
            chip.setTextColor(on ? Color.WHITE : 0xFF8FA5B8);
            chip.setBackground(bg(on ? 0xFF1E3A52 : 0xFF121D29, 16));
            chip.setTypeface(on ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
            if (on) {
                UiMotion.select(chip);
                try { hsTabs.smoothScrollTo(Math.max(0, chip.getLeft() - dp(40)), 0); } catch (Throwable ignored) {}
            }
        }
    }

    private List<String> allCategories() {
        List<String> out = new ArrayList<>();
        out.add(ALL);
        for (Tools.Tool t : Tools.ALL) {
            if (t.id.equals("desktop")) continue;
            String g = Tools.groupOf(t.id);
            if (!out.contains(g)) out.add(g);
        }
        return out;
    }

    private void buildRecent() {
        recentRow.removeAllViews();
        List<Tools.Tool> list = recentTools();
        if (list.isEmpty()) {
            TextView t = new TextView(this);
            t.setText(I18n.t("打开过的功能会出现在这里，长按可以置顶"));
            t.setTextSize(11);
            t.setTextColor(0xFF5F7285);
            t.setPadding(dp(4), dp(2), 0, dp(2));
            recentRow.addView(t);
            return;
        }
        for (Tools.Tool t : list) {
            TextView chip = new TextView(this);
            chip.setText(Tools.name(this, t));
            chip.setTextSize(11);
            chip.setTextColor(Color.WHITE);
            chip.setPadding(dp(12), dp(8), dp(12), dp(8));
            chip.setBackground(bg(0xFF16283A, 16));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> open(t));
            chip.setOnLongClickListener(v -> { remember(t.id); buildRecent(); return true; });
            chip.setFocusable(true);
            recentRow.addView(chip);
        }
    }

    private void render() { render(true); }

    /** animate=false 用于搜索输入这种高频刷新，避免每敲一个字全表闪一遍 */
    private void render(boolean animate) {
        grid.removeAllViews();
        int count = 0;
        String q = norm(query);
        for (Tools.Tool t : Tools.ALL) {
            if (t.activity == null || t.id.equals("desktop")) continue;
            if (!ALL.equals(category) && !category.equals(Tools.groupOf(t.id))) continue;
            if (!q.isEmpty() && !matches(t, q)) continue;
            grid.addView(cell(t), cellParams());
            count++;
        }
        boolean searching = !q.isEmpty() || !ALL.equals(category);
        countLabel.setVisibility(searching && count > 0 ? View.VISIBLE : View.GONE);
        countLabel.setText("「" + (q.isEmpty() ? category : query) + I18n.t("」找到 ") + count + I18n.t(" 个功能"));
        grid.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        emptyBox.setVisibility(count > 0 ? View.GONE : View.VISIBLE);
        if (count == 0) {
            if (!q.isEmpty()) {
                emptyTitle.setText(I18n.t("没有匹配「") + query + I18n.t("」的功能"));
                emptyHint.setText(I18n.t("试试拼音（bianse / mf）、换个词，或者回到全部"));
                emptyAction.setText(I18n.t("清空搜索"));
                emptyAction.setOnClickListener(v -> search.setText(""));
            } else {
                emptyTitle.setText(I18n.t(this, ALL.equals(category) ? "全部" : category) + I18n.t(this, " 里暂时没有功能"));
                emptyHint.setText(I18n.t("切到「全部」看看完整清单"));
                emptyAction.setText(I18n.t("回到全部"));
                emptyAction.setOnClickListener(v -> {
                    category = ALL;
                    getSharedPreferences(SP, MODE_PRIVATE).edit().putString(KEY_CAT, ALL).apply();
                    paintTabs();
                    render();
                });
            }
        }
        if (animate && count > 0) UiMotion.staggerIn(grid);
    }

    /** 归一化：小写、去空格与连接符，中文全角空格也清掉。 */
    private String norm(String s) {
        return s == null ? "" : s.toLowerCase().replace(" ", "").replace("-", "").replace("\u3000", "");
    }

    private boolean matches(Tools.Tool t, String q) {
        if (norm(t.name).contains(q) || norm(t.desc).contains(q) || t.id.toLowerCase().contains(q)) return true;
        if (norm(I18n.t(this, t.name)).contains(q) || norm(I18n.t(this, t.desc)).contains(q)) return true;
        String py = Tools.pinyinOf(t.id).toLowerCase();
        if (py.isEmpty()) return false;
        for (String part : py.split(" ")) {
            if (!part.isEmpty() && part.contains(q)) return true;
        }
        return false;
    }

    private GridLayout.LayoutParams cellParams() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = dp(78);
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        return lp;
    }

    private View cell(Tools.Tool t) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(12), dp(12), dp(12), dp(10));
        cell.setBackground(bg(0xFF111C28, 10));
        cell.setFocusable(true);

        TextView nm = new TextView(this);
        nm.setText(Tools.name(this, t));
        nm.setTextSize(13);
        nm.setTextColor(Color.WHITE);
        nm.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        cell.addView(nm);

        TextView ds = new TextView(this);
        ds.setText(Tools.desc(this, t));
        ds.setTextSize(9);
        ds.setTextColor(0xFF8FA5B8);
        ds.setMaxLines(2);
        ds.setPadding(0, dp(3), 0, 0);
        cell.addView(ds);

        cell.setOnClickListener(v -> open(t));
        cell.setOnFocusChangeListener((v, has) ->
                v.setBackground(bg(has ? 0xFF1E3A52 : 0xFF111C28, 10)));
        return cell;
    }

    private void open(Tools.Tool t) {
        remember(t.id);
        try {
            startActivity(new Intent(this, t.activity));
        } catch (Throwable e) {
            android.widget.Toast.makeText(this, I18n.t(this, "打不开 ") + Tools.name(this, t) + I18n.t(this, "：") + e.getMessage(),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 最近使用：最多 8 个，新用的置顶，重复只留一个。 */
    private void remember(String id) {
        SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
        Set<String> set = new LinkedHashSet<>();
        set.add(id);
        for (String s : sp.getString(KEY_RECENT, "").split(",")) {
            if (!s.isEmpty() && set.size() < 8) set.add(s);
        }
        sp.edit().putString(KEY_RECENT, android.text.TextUtils.join(",", set)).apply();
        buildRecent();
    }

    private List<Tools.Tool> recentTools() {
        List<Tools.Tool> out = new ArrayList<>();
        SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
        for (String id : sp.getString(KEY_RECENT, "").split(",")) {
            for (Tools.Tool t : Tools.ALL) {
                if (t.id.equals(id)) { out.add(t); break; }
            }
            if (out.size() >= 6) break;
        }
        return out;
    }

    private GradientDrawable bg(int fill, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(r));
        return d;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
