package com.roomarchive.server;

import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/** 电池信息：容量、健康度、电流功率、温度、电压、循环次数 */
public class BatteryHealthActivity extends BaseActivity {

    private LinearLayout cards;
    private TextView summary;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable tick;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(18), dp(24), dp(18), dp(24));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("电池健康"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        summary = new TextView(this);
        summary.setTextSize(12);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0, dp(6), 0, dp(14));
        root.addView(summary);

        cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        root.addView(cards);

        setContentView(sv);
        tick = () -> {
            refresh();
            ui.postDelayed(tick, 2000);
        };
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    private void refresh() {
        Intent it = null;
        try {
            it = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) {}

        BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
        int level = it == null ? -1 : it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = it == null ? 100 : it.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (scale <= 0) scale = 100;
        int pct = level >= 0 ? (int) Math.round(level * 100.0 / scale) : -1;
        if (pct < 0 || pct > 100) {
            try {
                int cap = bm == null ? -1 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (cap >= 0 && cap <= 100) pct = cap;
            } catch (Throwable ignored) {}
        }
        if (pct < 0 || pct > 100) pct = 0;

        int status = it == null ? -1 : it.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int health = it == null ? -1 : it.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        int temp = it == null ? 0 : it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        int volt = it == null ? 0 : it.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
        String tech = it == null ? null : it.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);

        if (volt <= 0) volt = (int) readLong("/sys/class/power_supply/battery/voltage_now");
        if (volt > 100000) volt = volt / 1000; // 部分机型给微伏
        if (temp <= 0) {
            long t = readLong("/sys/class/power_supply/battery/temp");
            if (t > 0) temp = (int) t;
        }
        if (tech == null || tech.trim().isEmpty()) tech = readText("/sys/class/power_supply/battery/technology");

        long cur = 0;
        try { cur = bm == null ? 0 : bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW); } catch (Throwable ignored) {}
        if (cur == 0) cur = readLong("/sys/class/power_supply/battery/current_now");
        if (Math.abs(cur) > 20_000_000L) cur = cur / 1000; // 微安转毫安前的异常值修正

        long design = readFirst("/sys/class/power_supply/battery/charge_full_design",
                "/sys/class/power_supply/battery/charge_full_design_avg",
                "/sys/class/power_supply/bms/charge_full_design");
        long full = readFirst("/sys/class/power_supply/battery/charge_full",
                "/sys/class/power_supply/battery/charge_full_avg",
                "/sys/class/power_supply/bms/charge_full");
        long cycles = readFirst("/sys/class/power_supply/battery/cycle_count",
                "/sys/class/power_supply/bms/cycle_count");
        long chargeCounter = 0;
        try { chargeCounter = bm == null ? 0 : bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER); } catch (Throwable ignored) {}
        if (chargeCounter <= 0) chargeCounter = readFirst("/sys/class/power_supply/battery/charge_counter");

        // 有些机型只给 charge_counter，用当前电量反推满电容量
        if (full <= 0 && chargeCounter > 0 && pct > 0) full = Math.round(chargeCounter * 100.0 / pct);
        String healthPct = "--";
        if (design > 0 && full > 0) {
            double hp = full * 100.0 / design;
            if (hp > 20 && hp < 200) healthPct = String.format(Locale.US, "%.1f%%", hp);
        }

        String statusName = status == BatteryManager.BATTERY_STATUS_CHARGING ? I18n.t("充电中")
                : status == BatteryManager.BATTERY_STATUS_FULL ? I18n.t("已充满")
                : status == BatteryManager.BATTERY_STATUS_DISCHARGING ? I18n.t("放电中")
                : status == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? I18n.t("未充电") : I18n.t("未知");
        String healthName;
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD: healthName = I18n.t("良好"); break;
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: healthName = I18n.t("过热"); break;
            case BatteryManager.BATTERY_HEALTH_DEAD: healthName = I18n.t("损坏"); break;
            case BatteryManager.BATTERY_HEALTH_COLD: healthName = I18n.t("过冷"); break;
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: healthName = I18n.t("过压"); break;
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE: healthName = I18n.t("异常"); break;
            default: healthName = I18n.t("未知");
        }

        double watt = Math.abs(cur) / 1_000_000.0 * (volt / 1000.0);
        summary.setText(pct + "% · " + statusName + " · " + healthName);
        cards.removeAllViews();
        add(I18n.t("电量"), pct + " %");
        add(I18n.t("状态"), statusName);
        add(I18n.t("系统健康"), healthName);
        add(I18n.t("健康度（满电/设计）"), healthPct);
        add(I18n.t("设计容量"), design > 0 ? (design / 1000) + " mAh" : "—");
        add(I18n.t("当前满电容量"), full > 0 ? (full / 1000) + " mAh" : "—");
        add(I18n.t("循环次数"), cycles >= 0 ? String.valueOf(cycles) : "—");
        add(I18n.t("电流"), cur == 0 ? "—" : String.format(Locale.US, "%.0f mA", cur / 1000.0));
        add(I18n.t("功率"), (cur == 0 || volt <= 0) ? "—" : String.format(Locale.US, "%.2f W", watt));
        add(I18n.t("电压"), volt > 0 ? String.format(Locale.US, "%.2f V", volt / 1000.0) : "—");
        add(I18n.t("温度"), temp > 0 ? String.format(Locale.US, "%.1f ℃", temp / 10.0) : "—");
        add(I18n.t("电池技术"), tech == null || tech.trim().isEmpty() ? "—" : tech.trim());

        double mA = Math.abs(cur) / 1000.0;
        if (mA > 20 && full > 0 && pct > 0) {
            if (status == BatteryManager.BATTERY_STATUS_CHARGING) {
                double need = full * (100 - pct) / 100.0;
                add(I18n.t("预计充满"), fmtDur(need / mA));
            } else if (status == BatteryManager.BATTERY_STATUS_DISCHARGING) {
                double left = full * pct / 100.0;
                add(I18n.t("预计可用"), fmtDur(left / mA));
            }
            add(I18n.t("估算方式"), I18n.t("剩余容量 ÷ 当前电流，随负载波动"));
        } else {
            add(I18n.t("预计续航"), I18n.t("电流样本不足，稍后再看"));
        }
    }

    private long readFirst(String... paths) {
        for (String p : paths) {
            long v = readLong(p);
            if (v > 0) return v;
        }
        return -1;
    }

    private String readText(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String s = r.readLine();
            return s == null ? "" : s.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private String fmtDur(double hours) {
        if (hours <= 0 || hours > 999) return "--";
        int h = (int) hours;
        int m = (int) Math.round((hours - h) * 60);
        if (m == 60) { h++; m = 0; }
        return h > 0 ? h + I18n.t(" 小时 ") + m + I18n.t(" 分") : m + I18n.t(" 分钟");
    }

    private void add(String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        row.setLayoutParams(lp);
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(13);
        n.setTextColor(Tools.subTextColor(this));
        n.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(n);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(14);
        v.setTextColor(Tools.textColor(this));
        row.addView(v);
        cards.addView(row);
    }

    private long readLong(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String s = r.readLine();
            return s == null ? -1 : Long.parseLong(s.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
