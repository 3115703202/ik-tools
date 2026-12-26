package com.roomarchive.server;

import android.app.DatePickerDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 黄历：农历、干支、建除十二神、值神、宜忌、冲煞、吉时、方位、彭祖百忌。
 * 数据按年离线打包（1900–2100），当前年按需解压，最多缓存 4 年，不联网。
 */
public class AlmanacActivity extends BaseActivity {

    private static final String[] HOURS = {"子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥"};
    private static final String[] RANGE = {"23-1", "1-3", "3-5", "5-7", "7-9", "9-11",
            "11-13", "13-15", "15-17", "17-19", "19-21", "21-23"};
    private static final String[] WEEK = {"日", "一", "二", "三", "四", "五", "六"};

    private final Map<String, String[]> data = new HashMap<>();
    private final java.util.LinkedHashSet<Integer> loadedYears = new java.util.LinkedHashSet<>();
    private final java.util.HashSet<Integer> loadingYears = new java.util.HashSet<>();
    private static final int MIN_YEAR = 1900, MAX_YEAR = 2100;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Calendar cur = Calendar.getInstance();
    private LinearLayout content;
    private TextView dateTitle, lunarTitle, loadHint;
    private volatile boolean destroyed;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Tools.applyStatusBar(this);
        if (!PluginGate.ensure(this, "almanac")) return;
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t(getApplicationContext(), "黄历")));

        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), "农历干支 · 宜忌冲煞 · 吉时方位 · 离线可用"));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, dp(12));
        root.addView(sub);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.addView(navBtn("‹", -1), new LinearLayout.LayoutParams(dp(46), dp(42)));
        dateTitle = new TextView(this);
        dateTitle.setTextSize(15);
        dateTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dateTitle.setTextColor(Tools.textColor(this));
        dateTitle.setGravity(Gravity.CENTER);
        dateTitle.setOnClickListener(v -> pickDate());
        nav.addView(dateTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        nav.addView(navBtn("›", 1), new LinearLayout.LayoutParams(dp(46), dp(42)));
        root.addView(nav);

        lunarTitle = new TextView(this);
        lunarTitle.setTextSize(12);
        lunarTitle.setTextColor(Tools.accentColor(this));
        lunarTitle.setGravity(Gravity.CENTER);
        lunarTitle.setPadding(0, dp(2), 0, dp(8));
        root.addView(lunarTitle);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
        qlp.bottomMargin = dp(8);
        root.addView(quick, qlp);
        quick.addView(smallBtn(I18n.t(getApplicationContext(), "今天"), () -> {
            cur = Calendar.getInstance();
            render();
        }), weight());
        quick.addView(smallBtn(I18n.t(getApplicationContext(), "分享"), () -> share()), weight());
        quick.addView(smallBtn(I18n.t(getApplicationContext(), "复制宜忌"), () -> copyYiJi()), weight());

        loadHint = new TextView(this);
        loadHint.setText(I18n.t(getApplicationContext(), "正在读取黄历数据…"));
        loadHint.setTextSize(12);
        loadHint.setTextColor(Tools.subTextColor(this));
        loadHint.setGravity(Gravity.CENTER);
        loadHint.setPadding(0, dp(20), 0, dp(20));
        root.addView(loadHint);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setVisibility(android.view.View.GONE);
        root.addView(content);

        setContentView(sv);
        load();
    }

    private TextView navBtn(String text, int delta) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(22);
        t.setTextColor(Tools.accentColor(this));
        t.setGravity(Gravity.CENTER);
        t.setBackground(Tools.liquidGlassCard(this, 12));
        t.setOnClickListener(v -> {
            cur.add(Calendar.DAY_OF_MONTH, delta);
            render();
        });
        return t;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        return lp;
    }

    private TextView smallBtn(String text, Runnable r) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(Tools.accentColor(this));
        t.setBackground(Tools.pillButton(this, 38, false));
        t.setOnClickListener(v -> r.run());
        return t;
    }

    /** 首次进入：只加载今年 */
    private void load() {
        ensureYear(cur.get(Calendar.YEAR));
    }

    /** 按年懒加载：assets/almanac/YYYY.bin.gz，最多保留 4 年，翻年不卡 */
    private void ensureYear(final int year) {
        if (year < MIN_YEAR || year > MAX_YEAR) {
            loadHint.setText(I18n.t(getApplicationContext(), "收录范围 ") + MIN_YEAR + "–" + MAX_YEAR + I18n.t(getApplicationContext(), " 年"));
            loadHint.setVisibility(android.view.View.VISIBLE);
            return;
        }
        synchronized (loadingYears) {
            if (loadedYears.contains(year) || loadingYears.contains(year)) return;
            loadingYears.add(year);
        }
        new Thread(() -> {
            Map<String, String[]> yearMap = new HashMap<>();
            String err = null;
            try (InputStream in = new GZIPInputStream(
                    PluginManager.open(AlmanacActivity.this, "almanac", "almanac/" + year + ".bin"))) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                JSONObject obj = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
                Iterator<String> it = obj.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    org.json.JSONArray a = obj.getJSONArray(k);
                    String[] v = new String[a.length()];
                    for (int i = 0; i < a.length(); i++) v[i] = a.optString(i, "");
                    yearMap.put(k, v);
                }
            } catch (Throwable t) {
                err = t.getMessage();
            }
            final String e = err;
            final Map<String, String[]> got = yearMap;
            ui.post(() -> {
                if (destroyed) return;
                synchronized (loadingYears) { loadingYears.remove(year); }
                if (e != null) {
                    loadHint.setText(I18n.t(getApplicationContext(), "黄历数据读取失败：") + e);
                    loadHint.setVisibility(android.view.View.VISIBLE);
                    return;
                }
                data.putAll(got);
                loadedYears.add(year);
                // 只留最近 4 年，避免长期使用把 200 年都堆在内存
                while (loadedYears.size() > 4) {
                    Integer oldest = loadedYears.iterator().next();
                    loadedYears.remove(oldest);
                    String prefix = String.format(Locale.US, "%04d-", oldest);
                    data.keySet().removeIf(kk -> kk.startsWith(prefix));
                }
                loadHint.setVisibility(android.view.View.GONE);
                content.setVisibility(android.view.View.VISIBLE);
                render();
            });
        }, "almanac-" + year).start();
    }

    private String key() {
        return String.format(Locale.US, "%04d-%02d-%02d",
                cur.get(Calendar.YEAR), cur.get(Calendar.MONTH) + 1, cur.get(Calendar.DAY_OF_MONTH));
    }

    private void pickDate() {
        DatePickerDialog dlg = new DatePickerDialog(this, (v, y, m, d) -> {
            cur.set(y, m, d);
            render();
        }, cur.get(Calendar.YEAR), cur.get(Calendar.MONTH), cur.get(Calendar.DAY_OF_MONTH));
        try {
            Calendar min = Calendar.getInstance(), max = Calendar.getInstance();
            min.set(MIN_YEAR, 0, 1); max.set(MAX_YEAR, 11, 31);
            dlg.getDatePicker().setMinDate(min.getTimeInMillis());
            dlg.getDatePicker().setMaxDate(max.getTimeInMillis());
        } catch (Throwable ignored) {}
        dlg.show();
        // 范围限制在数据覆盖区间
    }

    private void render() {
        if (content == null) return;
        String k = key();
        String[] d = data.get(k);
        int year = cur.get(Calendar.YEAR);
        if (d == null && year >= MIN_YEAR && year <= MAX_YEAR) {
            lunarTitle.setText(I18n.t(getApplicationContext(), "正在读取 ") + year + I18n.t(getApplicationContext(), " 年黄历…"));
            content.removeAllViews();
            loadHint.setText(I18n.t(getApplicationContext(), "正在读取 ") + year + I18n.t(getApplicationContext(), " 年黄历…"));
            loadHint.setVisibility(android.view.View.VISIBLE);
            content.setVisibility(android.view.View.VISIBLE);
            ensureYear(year);
            return;
        }
        String week = I18n.t(this, WEEK[cur.get(Calendar.DAY_OF_WEEK) - 1]);
        dateTitle.setText(String.format(Locale.US, I18n.t(getApplicationContext(), "%04d-%02d-%02d 周%s"),
                cur.get(Calendar.YEAR), cur.get(Calendar.MONTH) + 1, cur.get(Calendar.DAY_OF_MONTH), week));
        content.removeAllViews();
        if (d == null) {
            lunarTitle.setText(I18n.t(getApplicationContext(), "该日期不在收录范围（1900–2100）"));
            return;
        }
        // 0农历 1干支 2建除 3值神 4冲 5煞 6宜 7忌 8方位 9彭祖 10纳音 11吉时 12星宿 13节气 14星座
        lunarTitle.setText(I18n.t(getApplicationContext(), "农历") + d[0] + " · " + d[1] + " · " + d[14] + I18n.t(getApplicationContext(), "座"));

        LinearLayout head = card();
        TextView off = new TextView(this);
        off.setText(d[2] + I18n.t(getApplicationContext(), "日 · 值神") + d[3]);
        off.setTextSize(15);
        off.setTypeface(Typeface.DEFAULT_BOLD);
        off.setTextColor(Tools.textColor(this));
        head.addView(off);

        TextView meta = new TextView(this);
        meta.setText(d[4] + " " + d[5] + " · " + d[10] + " · " + d[12]
                + (d[13].isEmpty() || d[13].equals(I18n.t(getApplicationContext(), "无")) ? "" : " · " + d[13]));
        meta.setTextSize(12);
        meta.setTextColor(Tools.subTextColor(this));
        meta.setPadding(0, dp(4), 0, dp(10));
        head.addView(meta);
        head.addView(chips(I18n.t(getApplicationContext(), "宜"), d[6], 0xFF16A34A));
        head.addView(chips(I18n.t(getApplicationContext(), "忌"), d[7], 0xFFDC2626));
        content.addView(head);

        LinearLayout hours = card();
        TextView ht = new TextView(this);
        ht.setText(I18n.t(getApplicationContext(), "吉时"));
        ht.setTextSize(14);
        ht.setTypeface(Typeface.DEFAULT_BOLD);
        ht.setTextColor(Tools.textColor(this));
        hours.addView(ht);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, dp(8), 0, 0);
        String luck = d[11];
        for (int row = 0; row < 4; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                int i = row * 3 + col;
                boolean good = i < luck.length() && luck.charAt(i) == '吉';
                TextView cell = new TextView(this);
                cell.setText(HOURS[i] + "时\n" + RANGE[i] + "点\n" + (good ? I18n.t(getApplicationContext(), "吉") : I18n.t(getApplicationContext(), "凶")));
                cell.setTextSize(11);
                cell.setGravity(Gravity.CENTER);
                cell.setTextColor(good ? 0xFF16A34A : 0xFF94A3B8);
                cell.setPadding(0, dp(7), 0, dp(7));
                cell.setBackground(Tools.glassCard(this, 10));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                line.addView(cell, lp);
            }
            grid.addView(line);
        }
        hours.addView(grid);
        content.addView(hours);

        LinearLayout info = card();
        row(info, I18n.t(getApplicationContext(), "财喜福"), d[8]);
        row(info, I18n.t(getApplicationContext(), "彭祖百忌"), d[9]);
        row(info, I18n.t(getApplicationContext(), "星宿"), d[12]);
        row(info, I18n.t(getApplicationContext(), "纳音"), d[10]);
        row(info, I18n.t(getApplicationContext(), "节气"), d[13].isEmpty() || d[13].equals(I18n.t(getApplicationContext(), "无")) ? I18n.t(getApplicationContext(), "无节气交接") : d[13]);
        content.addView(info);

        TextView tip = new TextView(this);
        tip.setText(I18n.t(getApplicationContext(), "传统民俗参考，不作决策依据 · 数据离线内置 1900–2100，按年加载"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(14), 0, 0);
        content.addView(tip);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout chips(String label, String list, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(4), 0, dp(4));
        TextView tag = new TextView(this);
        tag.setText(label);
        tag.setTextSize(12);
        tag.setTypeface(Typeface.DEFAULT_BOLD);
        tag.setTextColor(android.graphics.Color.WHITE);
        tag.setGravity(Gravity.CENTER);
        tag.setBackground(Tools.pillButton(this, 24, true));
        // 用色块区分宜/忌
        tag.getBackground().setTint(color);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(30), dp(24));
        tlp.rightMargin = dp(8);
        tlp.topMargin = dp(2);
        row.addView(tag, tlp);

        TextView body = new TextView(this);
        body.setText(list.replace(" ", " / "));
        body.setTextSize(13);
        body.setTextColor(Tools.textColor(this));
        body.setLineSpacing(dp(3), 1f);
        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));
        return row;
    }

    private void row(LinearLayout parent, String key, String value) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding(0, dp(5), 0, dp(5));
        TextView k = new TextView(this);
        k.setText(key);
        k.setTextSize(12);
        k.setTextColor(Tools.subTextColor(this));
        line.addView(k, new LinearLayout.LayoutParams(dp(66), -2));
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(12);
        v.setTextColor(Tools.textColor(this));
        line.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
        parent.addView(line);
    }

    private void copyYiJi() {
        String[] d = data.get(key());
        if (d == null) { ensureYear(cur.get(Calendar.YEAR)); return; }
        if (d == null) { toast(I18n.t(getApplicationContext(), "当前日期无数据")); return; }
        String text = key() + I18n.t(getApplicationContext(), " 农历") + d[0] + I18n.t(getApplicationContext(), "\n宜：") + d[6] + I18n.t(getApplicationContext(), "\n忌：") + d[7]
                + "\n" + d[4] + " " + d[5] + I18n.t(getApplicationContext(), " 值神") + d[3] + " " + d[2] + "日";
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(I18n.t(getApplicationContext(), "黄历"), text));
            toast(I18n.t(getApplicationContext(), "宜忌已复制"));
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "复制失败"));
        }
    }

    private void share() {
        String[] d = data.get(key());
        if (d == null) { ensureYear(cur.get(Calendar.YEAR)); return; }
        if (d == null) { toast(I18n.t(getApplicationContext(), "当前日期无数据")); return; }
        String text = I18n.t(getApplicationContext(), "【黄历】") + key() + I18n.t(getApplicationContext(), " 农历") + d[0] + I18n.t(getApplicationContext(), "\n宜：") + d[6] + I18n.t(getApplicationContext(), "\n忌：") + d[7]
                + "\n" + d[4] + " " + d[5] + I18n.t(getApplicationContext(), " · 值神") + d[3] + " · " + d[2] + I18n.t(getApplicationContext(), "日\n来自 IK工具箱");
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(i, I18n.t(getApplicationContext(), "分享黄历")));
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "分享失败"));
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
