package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 所有已安装扩展包的自动更新入口。
 *
 * <p>主界面启动时检查全部插件；PluginGate 进入某个插件页时只检查该插件。
 * 发现新版后弹一个汇总框，可一次更新全部；同一批版本选择“稍后”后静默 24 小时。
 * 下载、MD5 校验、原子替换全部复用 PluginManager，不额外装 APK。</p>
 */
public final class PluginAutoUpdater {

    private static final String PREFS = "ik_plugin_auto_update";
    private static final String KEY_SKIP_SIG = "skip_sig";
    private static final String KEY_SKIP_UNTIL = "skip_until";
    private static final long SNOOZE_MS = 24L * 60L * 60L * 1000L;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean checking;
    private static boolean active;

    private PluginAutoUpdater() {}

    private static final class Update {
        final PluginManager.Plugin plugin;
        final String installed;

        Update(PluginManager.Plugin plugin, String installed) {
            this.plugin = plugin;
            this.installed = installed;
        }
    }

    /**
     * @param onlyId null 表示检查全部已安装插件；非 null 时只检查该插件（PluginGate / 魔方页使用）。
     */
    /** 自动检查节流：同一次启动/回前台 10 分钟内不重复拉清单。 */
    private static final long AUTO_INTERVAL_MS = 10L * 60L * 1000L;
    private static long lastAutoAt = 0L;

    public static void maybeCheck(final Activity a, final String onlyId) {
        if (a == null) return;
        if (onlyId == null) {
            long now = System.currentTimeMillis();
            if (now - lastAutoAt < AUTO_INTERVAL_MS) return;
            lastAutoAt = now;
        }
        attempt(a, onlyId, 5);
    }

    /** 手动检查（插件中心按钮）：不走 10 分钟节流，仍然只弹一个框。 */
    public static void forceCheck(final Activity a) {
        lastAutoAt = System.currentTimeMillis();
        attempt(a, null, 6);
    }

    /** 当前已装且可更新的数量（插件中心汇总用，不联网）。 */
    public static int pendingCount(Context c) {
        int n = 0;
        for (PluginManager.Plugin p : PluginManager.CATALOG) {
            if (p == null || !PluginManager.isInstalled(c, p.id)) continue;
            if (!p.compatible(PluginManager.appCode(c))) continue;
            if (PluginManager.needsUpdate(c, p)) n++;
        }
        return n;
    }

    /**
     * 窗口焦点来得晚（冷启动 / 从别的页回来）时不能直接放弃：
     * 原来这里一次拿不到焦点就 checking=false 退出，导致“自动检查”看起来没实现。
     */
    private static void attempt(final Activity a, final String onlyId, final int tries) {
        if (a == null || checking || active) return;
        checking = true;
        UI.postDelayed(() -> {
            if (!alive(a)) {
                checking = false;
                return;
            }
            if (!canPrompt(a)) {
                checking = false;
                if (tries > 0) {
                    UI.postDelayed(() -> attempt(a, onlyId, tries - 1), 1200L);
                }
                return;
            }
            try {
                PluginManager.loadCatalog(a);
            } catch (Throwable ignored) {}
            List<Update> local = collect(a, onlyId);
            if (!local.isEmpty()) {
                checking = false;
                show(a, local, onlyId);
                return;
            }
            new Thread(() -> {
                try {
                    PluginManager.refreshCatalog(a, (updated, message) -> UI.post(() -> {
                        checking = false;
                        if (!canPrompt(a)) return;
                        List<Update> fresh = collect(a, onlyId);
                        if (!fresh.isEmpty()) show(a, fresh, onlyId);
                    }));
                } catch (Throwable t) {
                    UI.post(() -> checking = false);
                }
            }, "plugin-auto-catalog").start();
        }, 1200L);
    }

    private static boolean alive(Activity a) {
        return !a.isFinishing() && !a.isDestroyed();
    }

    private static boolean canPrompt(Activity a) {
        return alive(a) && a.hasWindowFocus();
    }

    private static List<Update> collect(Context c, String onlyId) {
        List<Update> out = new ArrayList<>();
        for (PluginManager.Plugin p : PluginManager.CATALOG) {
            if (p == null) continue;
            if (onlyId != null && !onlyId.equals(p.id)) continue;
            if (!PluginManager.isInstalled(c, p.id)) continue;
            if (!p.compatible(PluginManager.appCode(c))) continue;
            if (!PluginManager.needsUpdate(c, p)) continue;
            int st = PluginManager.state(c, p.id);
            if (st == PluginManager.STATE_QUEUED || st == PluginManager.STATE_DOWNLOADING
                    || st == PluginManager.STATE_INSTALLING || st == PluginManager.STATE_WAITING_WIFI) {
                continue;
            }
            out.add(new Update(p, PluginManager.installedVersion(c, p.id)));
        }
        return out;
    }

    private static String signature(List<Update> items) {
        StringBuilder b = new StringBuilder();
        for (Update u : items) {
            if (b.length() > 0) b.append(',');
            b.append(u.plugin.id).append('=').append(u.plugin.version);
        }
        return b.toString();
    }

    private static boolean snoozed(Activity a, String sig) {
        SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sig.equals(sp.getString(KEY_SKIP_SIG, ""))
                && System.currentTimeMillis() < sp.getLong(KEY_SKIP_UNTIL, 0L);
    }

    private static void snooze(Activity a, String sig) {
        a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SKIP_SIG, sig)
                .putLong(KEY_SKIP_UNTIL, System.currentTimeMillis() + SNOOZE_MS)
                .apply();
    }

    private static long totalBytes(List<Update> items) {
        long n = 0;
        for (Update u : items) n += u.plugin.bytes;
        return n;
    }

    private static void show(final Activity a, final List<Update> items, final String onlyId) {
        if (items.isEmpty() || !canPrompt(a)) return;
        final String sig = signature(items);
        if (snoozed(a, sig)) return;

        active = true;
        final boolean[] started = {false};
        StringBuilder msg = new StringBuilder();
        msg.append(items.size() == 1 ? I18n.t("已安装的这个扩展包有新版本：\n\n") : I18n.t("以下已安装扩展包有新版本：\n\n"));
        for (Update u : items) {
            msg.append("· ").append(u.plugin.name)
                    .append("  ").append(u.installed).append(" → ").append(u.plugin.version)
                    .append("  ").append(PluginManager.formatSize(u.plugin.bytes)).append('\n');
        }
        msg.append(I18n.t("\n下载后直接在 IK 私有目录替换，不装额外 APK；存档和设置都会保留。"));

        String title = items.size() == 1
                ? I18n.t("发现「") + items.get(0).plugin.name + I18n.t("」新版本")
                : I18n.t("发现 ") + items.size() + I18n.t(" 个插件可更新");

        AlertDialog d = new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(msg.toString())
                .setPositiveButton(items.size() == 1 ? I18n.t("立即更新") : I18n.t("全部更新"), (x, w) -> {
                    started[0] = true;
                    begin(a, items, onlyId);
                })
                .setNegativeButton(I18n.t("稍后"), (x, w) -> {
                    snooze(a, sig);
                    active = false;
                })
                .setOnCancelListener(x -> {
                    snooze(a, sig);
                    active = false;
                })
                .create();
        d.setOnDismissListener(x -> {
            if (!started[0]) active = false;
        });
        try {
            d.show();
        } catch (Throwable t) {
            active = false;
        }
    }

    private static void begin(final Activity a, final List<Update> items, final String onlyId) {
        if (!alive(a)) {
            active = false;
            return;
        }
        if (PluginManager.wifiOnly(a) && !PluginManager.isWifiConnected(a)) {
            new AlertDialog.Builder(a)
                    .setTitle(I18n.t("当前不是 Wi-Fi"))
                    .setMessage(I18n.t("你开启了「仅 Wi-Fi 下载」。本次更新共 ")
                            + PluginManager.formatSize(totalBytes(items))
                            + I18n.t("，可以本次改用移动网络立即更新。"))
                    .setPositiveButton(I18n.t("本次用流量"), (x, w) -> {
                        PluginManager.setWifiOnly(a, false);
                        install(a, items, onlyId, true);
                    })
                    .setNegativeButton(I18n.t("等 Wi-Fi"), (x, w) -> {
                        snooze(a, signature(items));
                        active = false;
                    })
                    .setOnCancelListener(x -> {
                        snooze(a, signature(items));
                        active = false;
                    })
                    .show();
            return;
        }
        install(a, items, onlyId, false);
    }

    private static void install(final Activity a, final List<Update> items, final String onlyId,
                                final boolean restoreWifi) {
        if (!alive(a)) {
            active = false;
            return;
        }
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), dp(a, 4));
        final TextView line = new TextView(a);
        line.setTextSize(12.5f);
        line.setTextColor(0xFF475569);
        line.setText("准备更新 " + items.size() + I18n.t(" 个插件…"));
        box.addView(line);
        final ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(a, 4));
        lp.topMargin = dp(a, 12);
        box.addView(bar, lp);

        final AlertDialog progress = new AlertDialog.Builder(a)
                .setTitle(I18n.t("正在更新插件"))
                .setView(box)
                .setCancelable(false)
                .create();
        try {
            progress.show();
        } catch (Throwable ignored) {}

        new Thread(() -> {
            final List<Update> failed = new ArrayList<>();
            final List<String> okIds = new ArrayList<>();
            try {
                for (int i = 0; i < items.size(); i++) {
                    if (a.isFinishing() || a.isDestroyed()) break;
                    final Update u = items.get(i);
                    final int index = i;
                    UI.post(() -> {
                        line.setText("正在更新 " + (index + 1) + "/" + items.size() + "："
                                + u.plugin.name);
                        bar.setProgress(0);
                    });
                    try {
                        PluginManager.downloadAndInstall(a.getApplicationContext(), u.plugin,
                                (done, total) -> UI.post(() -> {
                                    if (progress.isShowing() && !a.isFinishing()) {
                                        int pct = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
                                        line.setText(u.plugin.name + I18n.t("  下载中 ")
                                                + PluginManager.formatSize(done) + " / "
                                                + PluginManager.formatSize(total) + " · " + pct + "%");
                                        bar.setProgress(total > 0
                                                ? (int) Math.min(1000, done * 1000 / total) : 0);
                                    }
                                }));
                        okIds.add(u.plugin.id);
                    } catch (Throwable t) {
                        failed.add(u);
                    }
                }
            } finally {
                UI.post(() -> {
                    try {
                        if (progress.isShowing()) progress.dismiss();
                    } catch (Throwable ignored) {}
                    active = false;
                    if (restoreWifi) PluginManager.setWifiOnly(a, true);
                    if (a.isFinishing() || a.isDestroyed()) return;
                    result(a, items, failed, okIds, onlyId);
                });
            }
        }, "plugin-auto-install").start();
    }

    private static void result(final Activity a, final List<Update> items,
                               final List<Update> failed, final List<String> okIds,
                               final String onlyId) {
        String title = failed.isEmpty() ? I18n.t("插件更新完成") : I18n.t("部分插件更新失败");
        StringBuilder msg = new StringBuilder();
        msg.append(I18n.t("成功 ")).append(okIds.size())
                .append(I18n.t(" 个，失败 ")).append(failed.size()).append(I18n.t(" 个。"));
        if (!failed.isEmpty()) {
            msg.append("\n\n");
            for (Update u : failed) {
                msg.append("· ").append(u.plugin.name).append("： ")
                        .append(PluginManager.stateMsg(a, u.plugin.id)).append('\n');
            }
        }
        final boolean currentUpdated = onlyId != null && okIds.contains(onlyId);
        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(msg.toString())
                .setPositiveButton(currentUpdated ? I18n.t("重新载入") : I18n.t("知道了"), (x, w) -> {
                    if (currentUpdated) {
                        try {
                            a.recreate();
                        } catch (Throwable ignored) {}
                    }
                })
                .setOnCancelListener(x -> active = false);
        if (!failed.isEmpty()) {
            b.setNegativeButton(I18n.t("重试失败"), (x, w) -> {
                active = true;
                install(a, failed, onlyId, false);
            });
        }
        try {
            b.show();
        } catch (Throwable t) {
            Toast.makeText(a, I18n.t("插件已更新，重新进入功能后生效"), Toast.LENGTH_LONG).show();
        }
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}
