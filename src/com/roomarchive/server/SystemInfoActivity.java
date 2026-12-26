package com.roomarchive.server;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.util.Collections;
import java.net.InetAddress;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 系统信息：电池/Wi-Fi/网速/网络Ping */
public class SystemInfoActivity extends BaseActivity {

    private TextView batteryView, wifiView, netView, pingView;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean testing = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t("系统信息")));

        batteryView = infoCard(root, I18n.t("电池"), I18n.t("读取中…"));
        wifiView = infoCard(root, I18n.t("Wi-Fi / 网络"), I18n.t("读取中…"));
        netView = infoCard(root, I18n.t("网速测试"), I18n.t("点下方按钮开始"));
        pingView = infoCard(root, "Ping", I18n.t("点下方按钮测试"));

        // 按钮
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        android.widget.Button btnNet = smallBtn(I18n.t("测网速"));
        btnNet.setOnClickListener(v -> testSpeed());
        row.addView(btnNet, new LinearLayout.LayoutParams(0, dp(44), 1f));

        android.widget.Button btnPing = smallBtn(I18n.t("Ping 百度"));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        pp.setMarginStart(dp(10));
        btnPing.setOnClickListener(v -> testPing());
        row.addView(btnPing, pp);

        root.addView(row);
        setContentView(sv);

        try {
            registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) {}
        updateBattery(null);
        h.postDelayed(() -> updateBattery(null), 800);
        updateWifi();
    }

    private TextView infoCard(LinearLayout root, String title, String val) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(Tools.liquidGlassCard(this, 16));
        Tools.setElevation(card, 6);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.accentColor(this));
        card.addView(t);
        TextView v = new TextView(this);
        v.setText(val);
        v.setTextSize(12);
        v.setTextColor(Tools.textColor(this));
        v.setPadding(0, dp(6), 0, 0);
        card.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        root.addView(card);
        return v;
    }

    private android.widget.Button smallBtn(String text) {
        android.widget.Button b = new android.widget.Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        b.setBackground(Tools.pillButton(this, 42, true));
        return b;
    }

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            updateBattery(i);
        }
    };

    private void updateBattery(Intent i) {
        int level = i == null ? -1 : i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i == null ? 100 : i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (scale <= 0) scale = 100;
        int pct = level >= 0 ? (int) Math.round(level * 100.0 / scale) : -1;
        if (pct < 0 || pct > 100) {
            try {
                BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
                int cap = bm == null ? -1 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (cap >= 0 && cap <= 100) pct = cap;
            } catch (Throwable ignored) {}
        }
        if (pct < 0 || pct > 100) pct = 0;
        int status = i == null ? -1 : i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int health = i == null ? -1 : i.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        float temp = i == null ? 0 : i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int volt = i == null ? 0 : i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
        if (volt <= 0) {
            long v = readLong("/sys/class/power_supply/battery/voltage_now");
            if (v > 100000) v /= 1000;
            volt = (int) Math.max(0, v);
        }
        String charge = status == BatteryManager.BATTERY_STATUS_CHARGING ? I18n.t("充电中")
                : status == BatteryManager.BATTERY_STATUS_DISCHARGING ? I18n.t("放电中")
                : status == BatteryManager.BATTERY_STATUS_FULL ? I18n.t("已充满")
                : status == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? I18n.t("未充电") : I18n.t("未知");
        String healthName = health == BatteryManager.BATTERY_HEALTH_GOOD ? I18n.t("良好")
                : health == BatteryManager.BATTERY_HEALTH_OVERHEAT ? I18n.t("过热")
                : health == BatteryManager.BATTERY_HEALTH_DEAD ? I18n.t("损坏") : I18n.t("未知");
        batteryView.setText(String.format(Locale.getDefault(),
                I18n.t("电量：%d%%\n温度：%.1f°C\n电压：%dmV\n状态：%s\n健康：%s"),
                pct, temp, volt, charge, healthName));
    }

    private long readLong(String path) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(path))) {
            String s = r.readLine();
            return s == null ? -1 : Long.parseLong(s.trim());
        } catch (Throwable t) { return -1; }
    }

    private void updateWifi() {
        String ssid = I18n.t("未连接 Wi-Fi");
        String ip = "—";
        int rssi = 0, speed = 0;
        boolean wifi = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
            wifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            if (n != null) {
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null) {
                    for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                        if (la.getAddress() instanceof Inet4Address && !la.getAddress().isLoopbackAddress()) {
                            ip = la.getAddress().getHostAddress();
                            break;
                        }
                    }
                }
            }
            if (wifi) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
                if (wi != null) {
                    if (wi.getSSID() != null) ssid = wi.getSSID().replace("\"", "");
                    rssi = wi.getRssi();
                    speed = wi.getLinkSpeed();
                }
            }
        } catch (Throwable ignored) {}
        if ("—".equals(ip)) {
            try {
                for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                    for (java.net.InetAddress a : Collections.list(ni.getInetAddresses())) {
                        if (a instanceof Inet4Address && !a.isLoopbackAddress()) { ip = a.getHostAddress(); break; }
                    }
                    if (!"—".equals(ip)) break;
                }
            } catch (Throwable ignored) {}
        }
        if (wifi) {
            wifiView.setText(String.format(Locale.getDefault(),
                    I18n.t("Wi-Fi：%s\nIP：%s\n信号：%d dBm\n链路速率：%d Mbps"),
                    ssid, ip, rssi, speed));
        } else {
            wifiView.setText("Wi-Fi：未连接\n当前网络 IP：" + ip);
        }
    }

    private void testSpeed() {
        if (testing) return;
        testing = true;
        netView.setText("测试中…");
        new Thread(() -> {
            try {
                URL u = new URL("https://www.baidu.com");
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(5000);
                long t0 = System.currentTimeMillis();
                c.connect();
                int code = c.getResponseCode();
                long dt = System.currentTimeMillis() - t0;
                c.disconnect();
                String result = code == 200
                        ? String.format(Locale.getDefault(), I18n.t("连接成功 · %dms\n延迟：%.0fms"), dt, (float) dt)
                        : "HTTP " + code;
                h.post(() -> { netView.setText(result); testing = false; });
            } catch (Exception e) {
                h.post(() -> { netView.setText("失败：" + e.getMessage()); testing = false; });
            }
        }).start();
    }

    private void testPing() {
        pingView.setText("Ping 中…");
        new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                InetAddress addr = InetAddress.getByName("www.baidu.com");
                long dt = System.currentTimeMillis() - t0;
                boolean ok = addr.isReachable(3000);
                String result = ok
                        ? String.format(Locale.getDefault(), I18n.t("可达 · %s · %dms"), addr.getHostAddress(), dt)
                        : I18n.t("超时");
                h.post(() -> pingView.setText(result));
            } catch (Exception e) {
                h.post(() -> pingView.setText("失败：" + e.getMessage()));
            }
        }).start();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) {}
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
}
