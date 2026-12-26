package com.roomarchive.server;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.Locale;

/** 网络测速：TCP 握手延迟 + CDN 下载速度 */
public class SpeedTestActivity extends BaseActivity {

    private static final String[] TEST_URLS = {
            "https://aka.doubaocdn.com/s/UJHdONTjaZ",
            "https://aka.doubaocdn.com/s/Oeg0Yn6mk6"
    };
    private static final String HOST = "223.5.5.5";

    private TextView pingText, downText, peakText, stateText, btn;
    private ProgressBar bar;
    private boolean running = false;
    private volatile boolean destroyed = false;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(18), dp(24), dp(18), dp(24));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("网络测速"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t("延迟 + 下载速度 · 用的是 CDN 实测，不是估算"));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(16));
        root.addView(sub);

        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.setGravity(Gravity.CENTER);
        root.addView(cards);
        pingText = card(cards, I18n.t("延迟"), "-- ms");
        downText = card(cards, I18n.t("下载"), "-- Mbps");
        peakText = card(cards, I18n.t("峰值"), "-- Mbps");

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        bp.topMargin = dp(18);
        root.addView(bar, bp);

        stateText = new TextView(this);
        stateText.setTextSize(12);
        stateText.setTextColor(Tools.subTextColor(this));
        stateText.setGravity(Gravity.CENTER);
        stateText.setPadding(0, dp(10), 0, dp(14));
        root.addView(stateText);

        btn = new TextView(this);
        btn.setText(I18n.t("开始测速"));
        btn.setTextSize(15);
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Tools.pillButton(this, 50, true));
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
        btn.setOnClickListener(v -> start());
        root.addView(btn);

        TextView tip = new TextView(this);
        tip.setText(I18n.t("测试会消耗约 10–20MB 流量，建议 Wi-Fi 下测。延迟取 3 次 TCP 握手平均。"));
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));

        historyText = new TextView(this);
        historyText.setTextSize(12);
        historyText.setTextColor(Tools.subTextColor(this));
        historyText.setPadding(0, dp(16), 0, 0);
        historyText.setLineSpacing(dp(3), 1f);
        root.addView(historyText);
        renderHistory();
        tip.setPadding(dp(4), dp(16), dp(4), 0);
        root.addView(tip);

        setContentView(sv);
    }

    private TextView card(LinearLayout parent, String name, String init) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(10), dp(16), dp(10), dp(16));
        c.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        c.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(init);
        t.setTextSize(19);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        c.addView(t);

        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(11);
        n.setTextColor(Tools.subTextColor(this));
        n.setGravity(Gravity.CENTER);
        n.setPadding(0, dp(4), 0, 0);
        c.addView(n);
        parent.addView(c);
        return t;
    }

    private void start() {
        if (running) return;
        running = true;
        btn.setText(I18n.t("测速中…"));
        pingText.setText("-- ms");
        downText.setText("-- Mbps");
        peakText.setText("-- Mbps");
        bar.setProgress(0);
        stateText.setText(I18n.t("正在测延迟…"));
        new Thread(() -> {
            long ping = ping();
            ui.post(() -> {
                if (destroyed) return;
                pingText.setText(ping < 0 ? I18n.t("不通") : ping + " ms");
                stateText.setText(I18n.t("正在测下载…"));
            });
            download(ping);
        }).start();
    }

    private long ping() {
        long sum = 0, best = Long.MAX_VALUE;
        int ok = 0;
        for (int i = 0; i < 3; i++) {
            long t0 = System.nanoTime();
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(HOST, 443), 3000);
                long ms = (System.nanoTime() - t0) / 1_000_000;
                sum += ms;
                best = Math.min(best, ms);
                ok++;
            } catch (Throwable ignored) {}
            try { Thread.sleep(200); } catch (Throwable ignored) {}
        }
        return ok == 0 ? -1 : sum / ok;
    }

    private void download(long ping) {
        Throwable last = null;
        for (String testUrl : TEST_URLS) {
            try {
                downloadFrom(testUrl, ping);
                return;
            } catch (Throwable t) {
                last = t;
            }
        }
        final String msg = last == null ? I18n.t("未知错误") : String.valueOf(last.getMessage());
        ui.post(() -> {
            running = false;
            if (destroyed) return;
            btn.setText(I18n.t("再测一次"));
            bar.setProgress(0);
            downText.setText("--");
            peakText.setText("--");
            stateText.setText(I18n.t("测速失败：节点不可用（") + msg + "）");
        });
    }

    private void downloadFrom(String testUrl, long ping) throws Exception {
        long total = 0;
        long t0 = System.currentTimeMillis();
        double peak = 0;
        long lastT = t0, lastB = 0;
        URL u = new URL(testUrl);
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(10000);
        c.setRequestProperty("Range", "bytes=0-");
        c.setRequestProperty("User-Agent", "IKToolbox/speedtest");
        try {
            int code = c.getResponseCode();
            if (code != 200 && code != 206) {
                throw new java.io.IOException("HTTP " + code);
            }
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    long now = System.currentTimeMillis();
                    if (now - t0 > 10000) break;
                    if (now - lastT >= 300) {
                        double mbps = (total - lastB) * 8.0 / ((now - lastT) / 1000.0) / 1_000_000;
                        peak = Math.max(peak, mbps);
                        double avg = total * 8.0 / ((now - t0) / 1000.0) / 1_000_000;
                        final int pct = (int) Math.min(100, (now - t0) / 100.0);
                        final double fAvg = avg, fPeak = peak;
                        final long fTotal = total;
                        ui.post(() -> {
                            if (destroyed) return;
                            bar.setProgress(pct);
                            downText.setText(String.format(Locale.US, "%.1f", fAvg));
                            peakText.setText(String.format(Locale.US, "%.1f", fPeak));
                            stateText.setText(I18n.t("已下载 ") + (fTotal / 1024 / 1024) + "MB …");
                        });
                        lastT = now;
                        lastB = total;
                    }
                }
            }
        } finally {
            c.disconnect();
        }
        if (total <= 0) throw new java.io.IOException(I18n.t("没有收到数据"));
        final long dt = Math.max(1, System.currentTimeMillis() - t0);
        final double avg = total * 8.0 / (dt / 1000.0) / 1_000_000;
        final long fTotal = total;
        final long fPing = ping;
        final double fPeak = Math.max(avg, peak);
        ui.post(() -> {
            running = false;
            if (destroyed) return;
            btn.setText(I18n.t("再测一次"));
            bar.setProgress(100);
            downText.setText(String.format(Locale.US, "%.1f", avg));
            peakText.setText(String.format(Locale.US, "%.1f", fPeak));
            stateText.setText(String.format(Locale.US,
                    I18n.t("完成 · 下载 %.1f MB / %.1f 秒 · 延迟 %s"), fTotal / 1024.0 / 1024.0,
                    dt / 1000.0, fPing < 0 ? I18n.t("不通") : fPing + " ms"));
            if (fTotal > 0) saveHistory(fPing, avg, fPeak);
        });
    }

    private TextView historyText;

    private void saveHistory(long ping, double avg, double peak) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    getSharedPreferences("ik_speed", MODE_PRIVATE).getString("history", "[]"));
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("t", new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                    .format(new java.util.Date()));
            o.put("ping", ping);
            o.put("down", Math.round(avg * 10) / 10.0);
            o.put("peak", Math.round(peak * 10) / 10.0);
            org.json.JSONArray n = new org.json.JSONArray();
            n.put(o);
            for (int i = 0; i < arr.length() && n.length() < 5; i++) n.put(arr.getJSONObject(i));
            getSharedPreferences("ik_speed", MODE_PRIVATE).edit()
                    .putString("history", n.toString()).apply();
        } catch (Exception ignored) {
        }
        renderHistory();
    }

    private void renderHistory() {
        if (historyText == null) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    getSharedPreferences("ik_speed", MODE_PRIVATE).getString("history", "[]"));
            if (arr.length() == 0) {
                historyText.setText(I18n.t("历史记录：暂无"));
                return;
            }
            StringBuilder sb = new StringBuilder(I18n.t("最近测速\n"));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                sb.append(o.optString("t")).append("  ↓")
                        .append(o.optDouble("down")).append(" Mbps  ")
                        .append(o.optLong("ping") < 0 ? I18n.t("不通") : o.optLong("ping") + " ms")
                        .append("\n");
            }
            historyText.setText(sb.toString().trim());
        } catch (Exception e) {
            historyText.setText(I18n.t("历史记录：读取失败"));
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override
    protected void onDestroy() {
        destroyed = true;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
