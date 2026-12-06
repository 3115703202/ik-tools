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
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 手机变电脑：自适应横屏桌面，支持搜索、最近使用、键盘焦点。 */
public class DesktopActivity extends BaseActivity {

    private static final String SP = "desktop_state";
    private static final String KEY_RECENT = "recents";

    private LinearLayout recentRow;
    private GridLayout grid;
    private TextView empty;
    private int columns;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        Tools.applyStatusBar(this);
        getWindow().setStatusBarColor(0xFF0A1018);

        int widthDp = getResources().getConfiguration().screenWidthDp;
        columns = Math.max(3, Math.min(6, widthDp / 130));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A1018);
        root.setPadding(dp(18), dp(12), dp(18), dp(10));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        TextView logo = new TextView(this);
        logo.setText("IK 桌面");
        logo.setTextSize(18);
        logo.setTextColor(Color.WHITE);
        logo.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bar.addView(logo);

        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("搜索功能…");
        search.setTextSize(12);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(0xFF7E93A6);
        search.setBackground(bg(0xFF152232, 8));
        search.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        slp.leftMargin = dp(16);
        slp.rightMargin = dp(16);
        bar.addView(search, slp);

        TextView exit = new TextView(this);
        exit.setText("退出");
        exit.setTextSize(12);
        exit.setTextColor(0xFF9FB4C6);
        exit.setPadding(dp(12), dp(6), dp(12), dp(6));
        exit.setBackground(bg(0xFF152232, 8));
        exit.setOnClickListener(v -> finish());
        bar.addView(exit);
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(48)));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        sv.addView(body);

        TextView recentTitle = new TextView(this);
        recentTitle.setText("最近使用");
        recentTitle.setTextSize(10);
        recentTitle.setTextColor(0xFF7E93A6);
        recentTitle.setPadding(dp(4), dp(12), 0, dp(6));
        body.addView(recentTitle);

        recentRow = new LinearLayout(this);
        recentRow.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(recentRow);

        grid = new GridLayout(this);
        grid.setColumnCount(columns);
        grid.setPadding(0, dp(8), 0, dp(14));
        body.addView(grid);

        empty = new TextView(this);
        empty.setText("没有匹配的功能");
        empty.setTextSize(13);
        empty.setTextColor(0xFF7E93A6);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(30), 0, dp(30));
        empty.setVisibility(View.GONE);
        body.addView(empty);

        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        buildRecent();
        buildGrid("");
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(Editable e) { buildGrid(e.toString().trim()); }
        });
    }

    private void buildRecent() {
        recentRow.removeAllViews();
        List<Tools.Tool> list = recentTools();
        if (list.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("打开过的功能会出现在这里");
            t.setTextSize(11);
            t.setTextColor(0xFF5F7285);
            t.setPadding(dp(4), dp(2), 0, dp(2));
            recentRow.addView(t);
            return;
        }
        for (Tools.Tool t : list) {
            TextView chip = new TextView(this);
            chip.setText(t.name);
            chip.setTextSize(11);
            chip.setTextColor(Color.WHITE);
            chip.setPadding(dp(12), dp(8), dp(12), dp(8));
            chip.setBackground(bg(0xFF16283A, 16));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> open(t));
            chip.setFocusable(true);
            recentRow.addView(chip);
        }
    }

    private void buildGrid(String query) {
        grid.removeAllViews();
        int count = 0;
        for (Tools.Tool t : Tools.ALL) {
            if (t.activity == null || t.id.equals("desktop")) continue;
            if (!query.isEmpty()) {
                String q = query.toLowerCase();
                if (!t.name.toLowerCase().contains(q) && !t.desc.toLowerCase().contains(q)) continue;
            }
            grid.addView(cell(t), cellParams());
            count++;
        }
        empty.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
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
        nm.setText(t.name);
        nm.setTextSize(13);
        nm.setTextColor(Color.WHITE);
        nm.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        cell.addView(nm);

        TextView ds = new TextView(this);
        ds.setText(t.desc);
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
            android.widget.Toast.makeText(this, "打不开 " + t.name + "：" + e.getMessage(),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void remember(String id) {
        SharedPreferences sp = getSharedPreferences(SP, MODE_PRIVATE);
        Set<String> set = new LinkedHashSet<>();
        set.add(id);
        for (String s : sp.getString(KEY_RECENT, "").split(",")) {
            if (!s.isEmpty() && set.size() < 8) set.add(s);
        }
        sp.edit().putString(KEY_RECENT, android.text.TextUtils.join(",", set)).apply();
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
