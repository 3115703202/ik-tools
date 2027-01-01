package com.roomarchive.server;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 帧率监测开关：深色玻璃状态层 + 两个主操作。 */
public class FpsActivity extends BaseActivity {

    private boolean pendingOverlay = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        P2.attach(this, I18n.t("帧率监测"));
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), 0, dp(20), dp(32));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));
        UiKit.skirtBars(this, sv, dp(18), 0);

        root.addView(UiKit.header(this, "PERFORMANCE", I18n.t("帧率监测"),
                I18n.t("实时悬浮窗显示 FPS 与每帧耗时；低于 30 帧会变红。进游戏前开，退出后关。")));

        // 状态主卡
        LinearLayout hero = UiKit.panel(this);
        hero.addView(UiKit.chip(this, "LIVE OVERLAY", 0xFF22C55E), new LinearLayout.LayoutParams(-2, -2));
        TextView big = new TextView(this);
        big.setText("60");
        big.setTextSize(52);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        big.setTextColor(Tools.textColor(this));
        big.setPadding(0, dp(10), 0, 0);
        hero.addView(big);
        TextView unit = new TextView(this);
        unit.setText("FPS · 悬浮窗每 0.5 秒刷新");
        unit.setTextSize(13);
        unit.setTextColor(Tools.subTextColor(this));
        hero.addView(unit);

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.VERTICAL);
        stats.setPadding(0, dp(12), 0, 0);
        stats.addView(UiKit.statRow(this, I18n.t("采样窗口"), I18n.t("0.5 秒"), Tools.textColor(this)));
        stats.addView(UiKit.statRow(this, I18n.t("绘制方式"), I18n.t("系统 Choreographer"), Tools.textColor(this)));
        stats.addView(UiKit.statRow(this, I18n.t("低帧提示"), I18n.t("低于 30 帧变红"), 0xFFF59E0B));
        hero.addView(stats);
        root.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout chartPanel = UiKit.panel(this);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, -2);
        chp.topMargin = dp(12);
        chartPanel.addView(UiKit.chip(this, I18n.t("最近 60 秒"), 0xFF38BDF8), new LinearLayout.LayoutParams(-2, -2));
        final FpsCurveView curve = new FpsCurveView(this);
        chartPanel.addView(curve, new LinearLayout.LayoutParams(-1, dp(120)));
        final TextView chartStat = new TextView(this);
        chartStat.setTextSize(12);
        chartStat.setTextColor(Tools.subTextColor(this));
        chartStat.setPadding(0, dp(6), 0, 0);
        chartStat.setText("采集 1 秒后显示曲线 · 绿线为 60fps 参考");
        chartPanel.addView(chartStat);
        root.addView(chartPanel, chp);
        startSampling(curve, chartStat);

        TextView open = UiKit.button(this, I18n.t("开启悬浮 FPS"), true, () -> {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                P2.permission(this, I18n.t("需要悬浮窗权限"),
                        I18n.t("悬浮 FPS 要盖在游戏画面最上层，必须开启「显示在其他应用上层」。帧率只在本机计算，不联网、不采集画面。"),
                        I18n.t("去开启"), () -> {
                            pendingOverlay = true;
                            try {
                                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:" + getPackageName())));
                            } catch (Throwable t) {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName())));
                            }
                        });
                return;
            }
            startFps();
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, dp(50));
        olp.topMargin = dp(14);
        root.addView(open, olp);

        TextView close = UiKit.button(this, I18n.t("关闭悬浮 FPS"), false, () -> {
            stopService(new Intent(this, FpsService.class));
            P2.put(this, I18n.t("帧率监测"), "running", "0");
            DiagLog.mark(I18n.t("帧率监测"), "stop", "user");
            Toast.makeText(this, I18n.t("已关闭"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(50));
        clp.topMargin = dp(10);
        root.addView(close, clp);

        LinearLayout tip = UiKit.panel(this);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(14);
        TextView t = new TextView(this);
        t.setText("需要「显示在其他应用上层」权限，悬浮窗才能盖在游戏上。帧率数据只在本机计算，不联网。");
        t.setTextSize(12);
        t.setTextColor(Tools.subTextColor(this));
        t.setLineSpacing(dp(3), 1f);
        tip.addView(t);
        root.addView(tip, tlp);

        setContentView(sv);
    }

    private android.view.Choreographer.FrameCallback cb;
    private boolean sampling;

    private void startSampling(final FpsCurveView curve, final TextView stat) {
        sampling = true;
        final long[] last = {System.nanoTime()};
        final int[] frames = {0};
        final java.util.ArrayList<Float> durs = new java.util.ArrayList<>();
        cb = new android.view.Choreographer.FrameCallback() {
            @Override public void doFrame(long ns) {
                if (!sampling) return;
                float ms = (ns - last[0]) / 1_000_000f;
                last[0] = ns;
                if (ms > 0 && ms < 1000) {
                    durs.add(ms);
                    if (durs.size() > 600) durs.remove(0);
                    frames[0]++;
                }
                long now = System.currentTimeMillis();
                if (now - lastSec >= 1000) {
                    float fps = frames[0] * 1000f / Math.max(1, now - lastSec);
                    curve.push(fps);
                    frames[0] = 0;
                    lastSec = now;
                    java.util.List<Float> sorted = new java.util.ArrayList<>(durs);
                    java.util.Collections.sort(sorted, (a, b) -> Float.compare(b, a));
                    int idx = Math.max(0, sorted.size() / 100);
                    float low = sorted.isEmpty() ? 0 : 1000f / Math.max(1f, sorted.get(Math.min(idx, sorted.size() - 1)));
                    float avg = 0;
                    for (float f : sorted) avg += f;
                    avg = sorted.isEmpty() ? 0 : sorted.size() * 1000f / avg;
                    stat.setText(String.format(java.util.Locale.US,
                            I18n.t("当前 %.0f · 平均 %.0f · 1%% Low %.0f · 卡顿(>32ms) %d 次"),
                            fps, avg, low, countJank(sorted)));
                }
                android.view.Choreographer.getInstance().postFrameCallback(this);
            }
        };
        android.view.Choreographer.getInstance().postFrameCallback(cb);
    }

    private long lastSec = System.currentTimeMillis();

    private int countJank(java.util.List<Float> sorted) {
        int n = 0;
        for (float f : sorted) if (f > 32) n++;
        return n;
    }

    @Override protected void onPause() {
        super.onPause();
        sampling = false;
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingOverlay) {
            pendingOverlay = false;
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                startFps();
            } else {
                P2.toast(this, I18n.t("悬浮窗仍未授权，可再次点“开启悬浮 FPS”"));
            }
        }
        if (cb != null && !sampling) {
            sampling = true;
            lastSec = System.currentTimeMillis();
            android.view.Choreographer.getInstance().postFrameCallback(cb);
        }
    }

    private void startFps() {
        try {
            Fg.start(this, FpsService.class);
            P2.put(this, I18n.t("帧率监测"), "running", "1");
            DiagLog.mark(I18n.t("帧率监测"), "start", "overlay=ok");
            Toast.makeText(this, I18n.t("已开启悬浮 FPS"), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            P2.error(this, I18n.t("悬浮 FPS 没起来"),
                    I18n.t("系统拒绝了悬浮服务，常见于厂商省电限制。可到应用设置允许后台运行后重试。"),
                    this::startFps);
            DiagLog.e(I18n.t("帧率监测"), "start", t);
        }
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
