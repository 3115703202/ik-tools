package com.roomarchive.server;

import android.Manifest;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;

/** 扩展插件中心：本体安装后按需下载，不额外装 APK。 */
public class PluginCenterActivity extends BaseActivity {

    private LinearLayout list;
    private TextView summary;
    private final Map<String, ProgressBar> bars = new HashMap<>();
    private final Map<String, TextView> states = new HashMap<>();
    private final Map<String, TextView> buttons = new HashMap<>();
    private volatile boolean alive = true;
    private String autoId;
    private GlassStrip.Host glassStrip;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private BroadcastReceiver receiver;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            refreshDownloading();
            ui.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        autoId = getIntent() == null ? null : getIntent().getStringExtra(PluginManager.EXTRA_PLUGIN);
        PluginManager.loadCatalog(this);
        PluginManager.recoverAll(this);
        PluginDownloadService.resumePending(this);
        askNotificationPermission();
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                renderAll();
            }
        };
        IntentFilter f = new IntentFilter(PluginDownloadService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, f);
        new Thread(() -> PluginManager.refreshCatalog(this, (updated, message) ->
                runOnUiThread(this::renderAll)), "ik-plugin-catalog").start();

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(18), dp(16), dp(30));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t("扩展插件")));

        // P1-3：插件中心页头下方一条横滑玻璃
        int stripH = Math.round(getResources().getDimension(R.dimen.glass_card_height_strip_page)
                / getResources().getDisplayMetrics().density);
        glassStrip = GlassStrip.createHost(this, stripH, 46);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1,
                getResources().getDimensionPixelSize(R.dimen.glass_card_height_strip_page) + dp(8));
        glp.topMargin = dp(6);
        root.addView(glassStrip, glp);

        TextView tip = new TextView(this);
        tip.setText(I18n.t("本体已经瘦身，下面的功能改成安装后再下载。\n")
                + I18n.t("下载的是 zip 扩展包，直接解压进 IK 私有目录，不装 APK、不添桌面图标。"));
        tip.setTextSize(12.5f);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(3), 1f);
        tip.setPadding(0, dp(2), 0, dp(10));
        root.addView(tip);

        summary = new TextView(this);
        summary.setTextSize(12);
        summary.setTextColor(Tools.accentColor(this));
        summary.setPadding(0, 0, 0, dp(6));
        root.addView(summary);

        Switch wifi = new Switch(this);
        wifi.setText(I18n.t("仅 Wi-Fi 下载（推荐）"));
        wifi.setTextSize(12.5f);
        wifi.setTextColor(Tools.subTextColor(this));
        wifi.setChecked(PluginManager.wifiOnly(this));
        wifi.setPadding(0, dp(2), 0, dp(8));
        wifi.setOnCheckedChangeListener((button, checked) -> PluginManager.setWifiOnly(this, checked));
        root.addView(wifi);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        TextView check = new TextView(this);
        final TextView checkBtn = check;
        checkBtn.setText(I18n.t("检查插件更新"));
        checkBtn.setTextSize(12.5f);
        checkBtn.setTextColor(Tools.accentColor(this));
        checkBtn.setGravity(Gravity.CENTER);
        checkBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        checkBtn.setBackground(Tools.pillButton(this, 32, false));
        LinearLayout.LayoutParams ckp = new LinearLayout.LayoutParams(-2, -2);
        ckp.topMargin = dp(2);
        ckp.bottomMargin = dp(10);
        root.addView(checkBtn, ckp);
        checkBtn.setOnClickListener(v -> {
            checkBtn.setEnabled(false);
            checkBtn.setAlpha(0.5f);
            checkBtn.setText(I18n.t("检查中…"));
            new Thread(() -> PluginManager.refreshCatalog(this, (ok, msg) -> runOnUiThread(() -> {
                checkBtn.setEnabled(true);
                checkBtn.setAlpha(1f);
                checkBtn.setText(I18n.t("检查插件更新"));
                renderAll();
                int n = PluginAutoUpdater.pendingCount(this);
                if (n > 0) {
                    PluginAutoUpdater.forceCheck(this);
                } else {
                    Toast.makeText(this, ok ? I18n.t("检查完成：全部已是最新版本") : I18n.t("检查失败：") + msg,
                            Toast.LENGTH_SHORT).show();
                }
            })), "ik-plugin-check").start();
        });

        root.addView(list);

        setContentView(sv);
        renderAll();

        if (autoId != null) {
            list.postDelayed(() -> startDownload(autoId, true), 350);
        }
        ui.post(ticker);
    }

    private void renderAll() {
        if (list == null || summary == null) return;
        int installed = 0;
        long used = 0;
        for (PluginManager.Plugin p : PluginManager.CATALOG) {
            if (PluginManager.isInstalled(this, p.id)) {
                installed++;
                used += PluginManager.installedBytes(this, p.id);
            }
        }
        int updates = PluginAutoUpdater.pendingCount(this);
        summary.setText(I18n.t("已装 ") + installed + " / " + PluginManager.CATALOG.length
                + I18n.t(" 个扩展 · 占用 ") + PluginManager.formatSize(used)
                + (updates > 0 ? " · " + updates + I18n.t(" 个可更新") : I18n.t(" · 已是最新"))
                + I18n.t(" · 不装扩展也能正常用本体"));

        list.removeAllViews();
        bars.clear();
        states.clear();
        buttons.clear();
        for (PluginManager.Plugin p : PluginManager.CATALOG) addRow(p);
    }

    private void addRow(final PluginManager.Plugin p) {
        boolean on = PluginManager.isInstalled(this, p.id);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(Tools.pillButton(this, 18, false));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(10);
        list.addView(card, clp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1));

        TextView title = new TextView(this);
        title.setText(p.name);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        names.addView(title);

        TextView desc = new TextView(this);
        desc.setText(p.desc);
        desc.setTextSize(11.5f);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(dp(2), 1f);
        desc.setPadding(0, dp(3), 0, 0);
        names.addView(desc);

        final TextView btn = new TextView(this);
        btn.setText(on ? I18n.t("删除") : I18n.t("下载"));
        btn.setTextSize(12.5f);
        btn.setTextColor(on ? 0xFFFF8A80 : Tools.accentColor(this));
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(16), dp(7), dp(16), dp(7));
        btn.setBackground(Tools.pillButton(this, 32, false));
        head.addView(btn);
        buttons.put(p.id, btn);

        TextView state = new TextView(this);
        state.setTextSize(11.5f);
        state.setPadding(0, dp(7), 0, 0);
        card.addView(state);
        states.put(p.id, state);
        applyState(p, state, btn, null);

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(3));
        blp.topMargin = dp(8);
        card.addView(bar, blp);
        bars.put(p.id, bar);

        btn.setOnClickListener(v -> {
            if (PluginManager.isInstalled(this, p.id) && !PluginManager.needsUpdate(this, p)) {
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("删除 ") + p.name + "？")
                        .setMessage(I18n.t("只删扩展包，不动本体。下次用到时会再提示下载。"))
                        .setPositiveButton(I18n.t("删除"), (d, w) -> {
                            PluginManager.uninstall(this, p.id);
                            Toast.makeText(this, I18n.t("已删除 ") + p.name, Toast.LENGTH_SHORT).show();
                            renderAll();
                        })
                        .setNegativeButton(I18n.t("取消"), null)
                        .show();
            } else {
                startDownload(p.id, false);
            }
        });
    }

    private void applyState(PluginManager.Plugin p, TextView state, TextView btn, ProgressBar bar) {
        boolean on = PluginManager.isInstalled(this, p.id);
        boolean update = PluginManager.needsUpdate(this, p);
        int st = PluginManager.state(this, p.id);
        long done = PluginManager.stateDone(this, p.id);
        long total = PluginManager.stateTotal(this, p.id);
        String msg = PluginManager.stateMsg(this, p.id);
        if (on && !update) {
            state.setTextColor(0xFF7EE2A8);
            state.setText(I18n.t("已安装 · ") + PluginManager.formatSize(PluginManager.installedBytes(this, p.id)));
            btn.setText(I18n.t("删除"));
            btn.setTextColor(0xFFFF8A80);
            btn.setEnabled(true);
            btn.setAlpha(1f);
            if (bar != null) bar.setVisibility(View.GONE);
            return;
        }
        if (update && st != PluginManager.STATE_DOWNLOADING && st != PluginManager.STATE_QUEUED) {
            state.setTextColor(Tools.accentColor(this));
            state.setText(I18n.t("已安装 v") + PluginManager.installedVersion(this, p.id)
                    + I18n.t(" · 可更新到 v") + p.version);
            btn.setText(I18n.t("更新"));
            btn.setTextColor(Tools.accentColor(this));
            btn.setEnabled(true);
            btn.setAlpha(1f);
            if (bar != null) bar.setVisibility(View.GONE);
            return;
        }
        if (st == PluginManager.STATE_DOWNLOADING || st == PluginManager.STATE_QUEUED
                || st == PluginManager.STATE_WAITING_WIFI || st == PluginManager.STATE_INSTALLING) {
            state.setTextColor(Tools.accentColor(this));
            if (st == PluginManager.STATE_WAITING_WIFI) {
                state.setText(I18n.t("等待 Wi-Fi · 已下载 ") + PluginManager.formatSize(done) + I18n.t("，连上 Wi-Fi 自动继续"));
            } else if (st == PluginManager.STATE_QUEUED) {
                state.setText(I18n.t("排队中 · ") + PluginManager.formatSize(p.bytes));
            } else if (st == PluginManager.STATE_INSTALLING) {
                state.setText(I18n.t("校验并安装…"));
            } else {
                int pct = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
                state.setText(I18n.t("下载中 ") + PluginManager.formatSize(done) + " / "
                        + PluginManager.formatSize(total) + " · " + pct + "%");
            }
            btn.setText(I18n.t("下载中"));
            btn.setTextColor(Tools.accentColor(this));
            btn.setEnabled(false);
            btn.setAlpha(0.45f);
            if (bar != null) {
                bar.setVisibility(View.VISIBLE);
                bar.setProgress(total > 0 ? (int) Math.min(1000, done * 1000 / total) : 0);
            }
            return;
        }
        if (st == PluginManager.STATE_FAILED) {
            state.setTextColor(0xFFFF8A80);
            state.setText(I18n.t("上次失败：") + (msg == null ? I18n.t("网络异常") : msg) + I18n.t(" · 可重试，已下载部分会续传"));
            btn.setText("重试");
            btn.setTextColor(Tools.accentColor(this));
            btn.setEnabled(true);
            btn.setAlpha(1f);
            if (bar != null) bar.setVisibility(View.GONE);
            return;
        }
        state.setTextColor(Tools.subTextColor(this));
        state.setText(I18n.t("扩展包 ") + PluginManager.formatSize(p.bytes) + I18n.t(" · 下载后立即可用"));
        btn.setText("下载");
        btn.setTextColor(Tools.accentColor(this));
        btn.setEnabled(true);
        btn.setAlpha(1f);
        if (bar != null) bar.setVisibility(View.GONE);
    }

    private void refreshDownloading() {
        for (PluginManager.Plugin p : PluginManager.CATALOG) {
            TextView state = states.get(p.id);
            TextView btn = buttons.get(p.id);
            ProgressBar bar = bars.get(p.id);
            if (state != null && btn != null) applyState(p, state, btn, bar);
        }
    }

    private void startDownload(final String id, boolean auto) {
        final PluginManager.Plugin p = PluginManager.find(id);
        if (p == null) return;
        if (PluginManager.isInstalled(this, id) && !PluginManager.needsUpdate(this, p)) {
            if (auto) Toast.makeText(this, p.name + I18n.t(" 已安装"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!p.compatible(PluginManager.appCode(this))) {
            Toast.makeText(this, I18n.t("需要先升级 IK 本体才能安装这个扩展"), Toast.LENGTH_LONG).show();
            return;
        }
        if (PluginManager.wifiOnly(this) && !PluginManager.isWifiConnected(this)) {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("当前不是 Wi-Fi"))
                    .setMessage(I18n.t("你开启了「仅 Wi-Fi 下载」。可以连接 Wi-Fi 后自动继续，也可以本次改用移动网络。"))
                    .setPositiveButton(I18n.t("等 Wi-Fi"), (d, w) -> {
                        PluginManager.setState(this, id, PluginManager.STATE_WAITING_WIFI, 0, 0, I18n.t("等待 Wi-Fi"));
                        PluginDownloadService.enqueue(this, id);
                        renderAll();
                    })
                    .setNegativeButton(I18n.t("本次用流量"), (d, w) -> {
                        PluginManager.setWifiOnly(this, false);
                        PluginDownloadService.enqueue(this, id);
                        renderAll();
                    })
                    .show();
            return;
        }
        PluginDownloadService.enqueue(this, id);
        renderAll();
        Toast.makeText(this, p.name + I18n.t(" 已加入下载队列"), Toast.LENGTH_SHORT).show();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4210);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        renderAll();
        ui.removeCallbacks(ticker);
        ui.post(ticker);
    }

    @Override
    protected void onPause() {
        alive = false;
        ui.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        alive = false;
        ui.removeCallbacks(ticker);
        try { if (receiver != null) unregisterReceiver(receiver); } catch (Throwable ignored) {}
        try { if (glassStrip != null) { glassStrip.destroy(); glassStrip = null; } } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
