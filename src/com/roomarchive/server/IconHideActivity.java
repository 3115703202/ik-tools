package com.roomarchive.server;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 图标隐身：停用第三方应用的桌面入口（activity），图标从桌面消失，
 * 但包和全部数据都保留，可以直接从 IK 内部按组件名拉起。
 *
 * 第三方应用需要 Shizuku / 内置特权提供的 shell 身份执行 pm；
 * IK 自己的图标则用 activity-alias 开关完成，不需要任何权限。
 * 自己的恢复入口：常驻通知 + 拨号 *#*#9527#*#*。
 */
public class IconHideActivity extends BaseActivity {

    private static final String PREF = "ik_icon_hide";
    private static final String KEY_HIDDEN = "hidden_pkgs";
    /** 用 pm hide 整包隐藏，桌面、设置应用列表、最近任务都看不到。 */
    private static final String KEY_PKG_HIDDEN = "pkg_hidden";
    /** 用 pm disable-user 整包停用，作为整包隐藏失败后的第二层兜底。 */
    private static final String KEY_PKG_DISABLED = "pkg_disabled";
    private static final String KEY_SELF = "self_hidden";
    private static final String KEY_SELF_ALIAS = "self_alias";
    private static final String KEY_TEMP = "temp_pkgs";
    /** 用户自己钉的常用：列表里单独一栏，排在最近隐藏之前。 */
    private static final String KEY_FAV = "fav_pkgs";
    private static final String NOTIFY_CHANNEL = "ikhide";
    /** 失败/被拒记录用的告警色，跟全局玻璃 UI 的冷光青蓝区分开。 */
    private static final int DANGER = 0xFFFF6B6B;
    private static final int NOTIFY_ID = 1001;
    static final String ACTION_RESTORE_ICON = "com.roomarchive.server.RESTORE_ICON";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<AppEntry> allApps = new ArrayList<>();
    private boolean loading = false;
    private String query = "";

    private LinearLayout hiddenBox, appsBox, historyBox;
    private TextView hiddenCount, selfStatus, selfButton, emptyHidden, emptyApps, historyCount;
    private EditText search;
    /** 每次进前台只跟系统对账一次，避免来回切页面反复跑 shell。 */
    private boolean reconciled = false;

    private static final class AppEntry {
        String pkg;
        String label;
        Drawable icon;
        boolean system;
        final List<ComponentName> comps = new ArrayList<>();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("图标隐身"));
        buildUi();
        loadApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSelf();
        rehideTemp();
        if (!reconciled) {
            reconciled = true;
            reconcileWithSystem();
        }
        if (!loading) loadApps();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));

        TextView title = Tools.pageTitle(this, I18n.t("图标隐身"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t("桌面/抽屉消失 · 第三方连设置列表一起隐藏 · IK 内可打开"));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        root.addView(buildSelfCard(), lp(0));
        root.addView(buildHistoryCard(), lp(12));
        root.addView(buildHiddenCard(), lp(12));
        root.addView(buildAppsCard(), lp(12));

        scroll.addView(root);
        setContentView(scroll);
    }

    private LinearLayout card(int radius) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Tools.glassCard(this, radius));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        return c;
    }

    private LinearLayout buildSelfCard() {
        LinearLayout card = card(22);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView glyph = new TextView(this);
        glyph.setText("◈");
        glyph.setTextSize(24);
        glyph.setTextColor(Tools.accentColor(this));
        glyph.setGravity(Gravity.CENTER);
        glyph.setBackground(Tools.iconTile(this, Tools.accentColor(this), 44, 14));
        head.addView(glyph, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView name = new TextView(this);
        name.setText("IK工具箱（本应用）");
        name.setTextSize(16);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Tools.textColor(this));
        texts.addView(name);
        selfStatus = new TextView(this);
        selfStatus.setTextSize(12);
        selfStatus.setTextColor(Tools.subTextColor(this));
        selfStatus.setPadding(0, dp(3), 0, 0);
        texts.addView(selfStatus);
        head.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        selfButton = new TextView(this);
        selfButton.setTextSize(14);
        selfButton.setTypeface(Typeface.DEFAULT_BOLD);
        selfButton.setGravity(Gravity.CENTER);
        selfButton.setPadding(0, dp(12), 0, dp(12));
        selfButton.setClickable(true);
        selfButton.setOnClickListener(v -> {
            if (isSelfHidden(this)) {
                if (restoreSelf(this)) {
                    Toast.makeText(this, I18n.t("桌面图标已恢复"), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, I18n.t("恢复失败，试试拨号 *#*#9527#*#*"), Toast.LENGTH_LONG).show();
                }
                refreshSelf();
            } else {
                confirmHideSelf();
            }
        });
        card.addView(selfButton, topLp(12));

        TextView tip = new TextView(this);
        tip.setText(I18n.t("IK 自己：桌面和抽屉会消失，设置应用列表仍会留一条（Android 限制，普通权限抹不掉）。恢复靠常驻通知或拨 *#*#9527#*#*；旧快捷方式会自动尝试删除，删不掉的长按删一次。"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(2), 1.0f);
        tip.setPadding(0, dp(10), 0, 0);
        card.addView(tip);
        return card;
    }

    private LinearLayout buildHistoryCard() {
        LinearLayout card = card(20);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Tools.sectionTitle(this, I18n.t("隐藏记录")), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        historyCount = new TextView(this);
        historyCount.setTextSize(11);
        historyCount.setTextColor(Tools.subTextColor(this));
        historyCount.setPadding(0, 0, dp(8), 0);
        titleRow.addView(historyCount);

        TextView all = new TextView(this);
        all.setText(I18n.t("全部"));
        all.setTextSize(11);
        all.setTextColor(Tools.accentColor(this));
        all.setPadding(dp(8), dp(4), dp(2), dp(4));
        all.setClickable(true);
        all.setOnClickListener(v -> showAllHistory());
        titleRow.addView(all);
        card.addView(titleRow);

        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(historyBox, topLp(6));

        TextView note = new TextView(this);
        note.setText(I18n.t("隐藏 / 恢复 / 从 IK 打开都会留一条，最近 6 条在这里，点开可看详情或照着再做一次。")
                + I18n.t("重装 IK 后清单不会丢：系统里 hidden 状态还在，进页面会自动对账找回；")
                + I18n.t("同时会写一份 Download/IK工具箱/图标隐身备份.json。"));
        note.setTextSize(11);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(2), 1.0f);
        note.setPadding(0, dp(10), 0, 0);
        card.addView(note);
        return card;
    }

    private void renderHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        List<IconHideHistory.Item> items = IconHideHistory.list(this);
        historyCount.setText(items.isEmpty() ? "" : items.size() + I18n.t(" 条"));
        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(I18n.t("还没有记录。隐藏第一个应用后会出现在这里"));
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(14), 0, dp(4));
            historyBox.addView(empty);
            return;
        }
        Set<String> hidden = hiddenPrefs().getStringSet(KEY_HIDDEN,
                new LinkedHashSet<String>());
        int n = Math.min(6, items.size());
        for (int i = 0; i < n; i++) {
            historyBox.addView(buildHistoryRow(items.get(i), hidden), topLp(6));
        }
        if (items.size() > n) {
            TextView more = new TextView(this);
            more.setText(I18n.t("还有 ") + (items.size() - n) + I18n.t(" 条，点右上「全部」"));
            more.setTextSize(11);
            more.setTextColor(Tools.subTextColor(this));
            more.setGravity(Gravity.CENTER);
            more.setPadding(0, dp(8), 0, 0);
            historyBox.addView(more);
        }
    }

    private View buildHistoryRow(final IconHideHistory.Item it, Set<String> hidden) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Tools.glassCard(this, 14));
        row.setPadding(dp(10), dp(8), dp(8), dp(8));
        row.setClickable(true);
        Tools.addPressAnimation(row);

        TextView dot = new TextView(this);
        dot.setText(IconHideHistory.ACT_RESTORE.equals(it.action) ? "↺"
                : (IconHideHistory.ACT_BLOCKED.equals(it.action) ? "!"
                : (IconHideHistory.ACT_OPEN.equals(it.action) ? "▷"
                : (IconHideHistory.ACT_FIND.equals(it.action) ? "◎" : "◐"))));
        dot.setTextSize(15);
        dot.setGravity(Gravity.CENTER);
        int color = !it.ok || IconHideHistory.ACT_BLOCKED.equals(it.action)
                ? DANGER : Tools.accentColor(this);
        dot.setTextColor(color);
        dot.setBackground(Tools.iconTile(this, color, 32, 10));
        row.addView(dot, new LinearLayout.LayoutParams(dp(32), dp(32)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(6), 0);
        TextView title = new TextView(this);
        String label = it.label == null || it.label.length() == 0 ? it.pkg : it.label;
        title.setText(label + " · " + it.actionWord());
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setSingleLine(true);
        texts.addView(title);
        TextView sub = new TextView(this);
        String mw = IconHideHistory.modeWord(it.mode);
        sub.setText((mw.length() > 0 ? mw + " · " : "") + IconHideHistory.ago(it.time)
                + (it.ok ? "" : I18n.t(" · 未成功")));
        sub.setTextSize(10);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setSingleLine(true);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (IconHideHistory.ACT_HIDE.equals(it.action) && it.ok) {
            final boolean isHidden = hidden.contains(it.pkg);
            TextView act = smallButton(isHidden ? I18n.t("能恢复") : I18n.t("再隐藏"), false);
            act.setOnClickListener(v -> {
                AppEntry e = resolveEntry(it.pkg);
                if (isHidden) restoreApp(e); else hideApp(e);
            });
            row.addView(act, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)));
        }

        row.setOnClickListener(v -> showHistoryDetail(it));
        return row;
    }

    private void showHistoryDetail(IconHideHistory.Item it) {
        String mw = IconHideHistory.modeWord(it.mode);
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("应用：")).append(it.label == null || it.label.length() == 0 ? it.pkg : it.label).append("\n");
        sb.append(I18n.t("包名：")).append(it.pkg).append("\n");
        sb.append(I18n.t("动作：")).append(it.actionWord()).append(it.ok ? "" : I18n.t("（失败）")).append("\n");
        if (mw.length() > 0) sb.append(I18n.t("方式：")).append(mw).append("\n");
        sb.append(I18n.t("时间：")).append(IconHideHistory.ago(it.time)).append("\n");
        if (it.extra != null && it.extra.length() > 0) sb.append(I18n.t("备注：")).append(it.extra).append("\n");
        sb.append(I18n.t("\n这份记录只对本机有效；目标应用的隐藏状态系统会一直记着，卸载 IK 不会解开。"));
        final String text = sb.toString();
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("记录详情"))
                .setMessage(text)
                .setNegativeButton(I18n.t("关闭"), null)
                .setNeutralButton(I18n.t("复制"), (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("ik_hide_hist", text));
                        toast(I18n.t("已复制"));
                    }
                })
                .show();
    }

    private void showAllHistory() {
        List<IconHideHistory.Item> items = IconHideHistory.list(this);
        if (items.isEmpty()) {
            toast(I18n.t("还没有记录"));
            return;
        }
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        for (IconHideHistory.Item it : items) {
            TextView line = new TextView(this);
            String label = it.label == null || it.label.length() == 0 ? it.pkg : it.label;
            String mw = IconHideHistory.modeWord(it.mode);
            line.setText(IconHideHistory.ago(it.time) + "  " + label + " · " + it.actionWord()
                    + (mw.length() > 0 ? "（" + mw + "）" : ""));
            line.setTextSize(12);
            line.setTextColor(it.ok ? Tools.textColor(this) : DANGER);
            line.setPadding(0, dp(6), 0, dp(6));
            box.addView(line);
        }
        sv.addView(box);

        final StringBuilder dump = new StringBuilder(I18n.t("IK工具箱 图标隐身记录\n"));
        for (IconHideHistory.Item it : items) {
            dump.append(IconHideHistory.ago(it.time)).append("  ").append(it.pkg)
                    .append("  ").append(it.action).append("  ").append(it.mode)
                    .append(it.ok ? "" : "  FAIL").append("\n");
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("全部记录 · ") + items.size() + I18n.t(" 条"))
                .setView(sv)
                .setNegativeButton(I18n.t("关闭"), null)
                .setNeutralButton(I18n.t("复制全部"), (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("ik_hide_hist", dump.toString()));
                        toast(I18n.t("已复制 ") + items.size() + I18n.t(" 条"));
                    }
                })
                .setPositiveButton(I18n.t("清空记录"), (d, w) -> {
                    IconHideHistory.clear(this);
                    renderHistory();
                    toast(I18n.t("记录已清空（隐藏状态不受影响）"));
                })
                .show();
    }

    /**
     * 跟系统实况对账：把系统里 hidden=true 的包补回「已隐藏」列表。
     *
     * 这条链路是重装了 IK 之后唯一能自救的东西——pm hide 的状态记在目标应用身上，
     * 卸载 IK 不会解开，旧版本却只把清单存在 IK 自己的 SharedPreferences 里，
     * 一重装就等于把钥匙弄丢了，应用还在但页面里一片空白。
     */
    private void reconcileWithSystem() {
        if (!ShizukuManager.isConnected() || !ShizukuManager.isAuthorized()) return;
        new Thread(() -> {
            LinkedHashSet<String> found = new LinkedHashSet<>();
            LinkedHashSet<String> disabled = new LinkedHashSet<>();
            String backupNames = "";
            try {
                List<IconHideHistory.Item> backup = IconHideHistory.readBackup(this);
                Map<String, String> bakLabel = new LinkedHashMap<>();
                Map<String, String> bakMode = new LinkedHashMap<>();
                for (IconHideHistory.Item b : backup) {
                    bakLabel.put(b.pkg, b.label);
                    bakMode.put(b.pkg, b.mode);
                }
                Map<String, IconHideHistory.Item> last = IconHideHistory.lastHideByPkg(this);

                // pm list -u（含被隐藏/数据残留）减去普通列表 = 候选
                String withU = ShizukuManager.execShell(this, new String[]{"sh", "-c",
                        "pm list packages --user 0 -u | sed 's/^package://'"});
                String plain = ShizukuManager.execShell(this, new String[]{"sh", "-c",
                        "pm list packages --user 0 | sed 's/^package://'"});
                LinkedHashSet<String> cand = new LinkedHashSet<>();
                if (withU != null && !withU.contains("Exception")) {
                    for (String p : withU.split("\\s+")) {
                        if (p.length() > 0 && p.contains(".")) cand.add(p);
                    }
                }
                if (plain != null && !plain.contains("Exception")) {
                    for (String p : plain.split("\\s+")) {
                        if (p.length() > 0) cand.remove(p);
                    }
                }
                cand.addAll(bakLabel.keySet());
                cand.addAll(last.keySet());
                cand.remove(getPackageName());

                for (String p : cand) {
                    if (p.length() == 0 || p.startsWith("package:") || !p.contains(".")) continue;
                    String dump = ShizukuManager.execShell(this, new String[]{"dumpsys", "package", p});
                    if (dump == null) continue;
                    if (dump.contains("hidden=true")) {
                        found.add(p);
                    } else if (dump.contains("enabled=false")) {
                        // 整包停用；只在备份/历史里出现过才算 IK 干的，避免把用户自己停用的系统应用抢进来
                        if (bakLabel.containsKey(p) || last.containsKey(p)) disabled.add(p);
                    }
                }

                Set<String> hidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_HIDDEN,
                        new LinkedHashSet<String>()));
                Set<String> pkgHidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                        new LinkedHashSet<String>()));
                Set<String> pkgDisabled = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_DISABLED,
                        new LinkedHashSet<String>()));
                int added = 0;
                for (String p : found) {
                    pkgDisabled.remove(p);
                    pkgHidden.add(p);
                    if (hidden.add(p)) {
                        added++;
                        IconHideHistory.record(this, p, bakLabel.containsKey(p) ? bakLabel.get(p)
                                        : labelOf(p), IconHideHistory.ACT_FIND,
                                KEY_PKG_HIDDEN, true, I18n.t("系统里 hidden=true，重装后自动找回"));
                    }
                }
                for (String p : disabled) {
                    if (found.contains(p)) continue;
                    pkgHidden.remove(p);
                    pkgDisabled.add(p);
                    if (hidden.add(p)) {
                        added++;
                        IconHideHistory.record(this, p, bakLabel.containsKey(p) ? bakLabel.get(p)
                                        : labelOf(p), IconHideHistory.ACT_FIND,
                                KEY_PKG_DISABLED, true, I18n.t("系统里 enabled=false，重装后自动找回"));
                    }
                }
                hiddenPrefs().edit().putStringSet(KEY_HIDDEN, hidden)
                        .putStringSet(KEY_PKG_HIDDEN, pkgHidden)
                        .putStringSet(KEY_PKG_DISABLED, pkgDisabled).apply();
                writeBackup(hidden, pkgHidden, pkgDisabled);
                if (added > 0) {
                    final int n = added;
                    ui.post(() -> {
                        toast(I18n.t("从系统里找回 ") + n + I18n.t(" 个之前藏起来的应用"));
                        renderAll();
                    });
                } else {
                    ui.post(this::renderAll);
                }
            } catch (Throwable t) {
                Log.w("IconHide", "reconcile failed: " + t.getMessage());
            }
        }, "ik-iconhide-reconcile").start();
    }

    /** 拿不到图标列表（整包隐藏后 query 查不到）时的保底：直接问 PackageManager 要名字和图。 */
    private AppEntry resolveEntry(String pkg) {
        AppEntry e = findApp(pkg);
        if (e != null) return e;
        e = new AppEntry();
        e.pkg = pkg;
        e.label = pkg;
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg,
                    PackageManager.MATCH_UNINSTALLED_PACKAGES
                            | PackageManager.MATCH_DISABLED_COMPONENTS);
            e.label = getPackageManager().getApplicationLabel(ai).toString();
            e.icon = getPackageManager().getApplicationIcon(ai);
            e.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable ignored) {}
        return e;
    }

    private String labelOf(String pkg) {
        return resolveEntry(pkg).label;
    }

    private void writeBackup(Set<String> hidden, Set<String> pkgHidden, Set<String> pkgDisabled) {
        Map<String, String> labels = new LinkedHashMap<>();
        for (String p : hidden) labels.put(p, labelOf(p));
        IconHideHistory.writeBackup(this, hidden, pkgHidden, pkgDisabled, labels);
    }

    private LinearLayout buildHiddenCard() {
        LinearLayout card = card(20);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Tools.sectionTitle(this, I18n.t("已隐藏")), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        hiddenCount = new TextView(this);
        hiddenCount.setTextSize(12);
        hiddenCount.setTextColor(Tools.subTextColor(this));
        titleRow.addView(hiddenCount);

        TextView export = new TextView(this);
        export.setText(I18n.t("导出清单"));
        export.setTextSize(11);
        export.setTextColor(Tools.accentColor(this));
        export.setPadding(dp(10), dp(4), dp(2), dp(4));
        export.setClickable(true);
        export.setOnClickListener(v -> {
            Set<String> hs = hiddenPrefs().getStringSet(KEY_HIDDEN,
                    new java.util.HashSet<String>());
            StringBuilder sb = new StringBuilder(I18n.t("IK工具箱 隐身清单\n"));
            for (String p : hs) sb.append(p).append("\n");
            sb.append(I18n.t("\n恢复命令：\n"));
            for (String p : hs) sb.append("pm enable ").append(p).append("\n");
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("ik_hide", sb.toString()));
                Toast.makeText(this, I18n.t("已复制 ") + hs.size() + I18n.t(" 个包的清单"), Toast.LENGTH_SHORT).show();
            }
        });
        titleRow.addView(export);
        card.addView(titleRow);

        hiddenBox = new LinearLayout(this);
        hiddenBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(hiddenBox, topLp(8));

        TextView note = new TextView(this);
        note.setText(I18n.t("列表按「常用 → 最近隐藏 → 其他」排。点行尾星标可把某个应用钉进常用（自己定，随时取消），最近隐藏过的不必再找。\n第三方应用优先用 pm hide 整包隐藏，桌面、设置列表、最近任务都看不到；从 IK 点「打开」会临时恢复，回到 IK 自动重新隐藏。"));
        note.setTextSize(11);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(2), 1.0f);
        note.setPadding(0, dp(10), 0, 0);
        card.addView(note);
        return card;
    }

    private LinearLayout buildAppsCard() {
        LinearLayout card = card(20);
        card.addView(Tools.sectionTitle(this, I18n.t("可隐藏的应用")));

        search = new EditText(this);
        search.setHint(I18n.t("搜应用名或包名"));
        search.setTextSize(13);
        search.setTextColor(Tools.textColor(this));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setSingleLine(true);
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setBackground(Tools.glassCard(this, 18));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.US);
                renderApps();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        card.addView(search, topLp(10));

        appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(appsBox, topLp(8));

        emptyApps = new TextView(this);
        emptyApps.setTextSize(12);
        emptyApps.setTextColor(Tools.subTextColor(this));
        emptyApps.setGravity(Gravity.CENTER);
        emptyApps.setPadding(0, dp(18), 0, dp(8));
        card.addView(emptyApps);
        return card;
    }

    /** 读已装应用（含被隐藏的组件，否则恢复时找不到组件名）。 */
    private void loadApps() {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            final List<AppEntry> result = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                Intent main = new Intent(Intent.ACTION_MAIN);
                main.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> list = pm.queryIntentActivities(main,
                        PackageManager.MATCH_DISABLED_COMPONENTS);
                Map<String, AppEntry> map = new LinkedHashMap<>();
                for (ResolveInfo ri : list) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null || pkg.equals(getPackageName())) continue;
                    AppEntry e = map.get(pkg);
                    if (e == null) {
                        e = new AppEntry();
                        e.pkg = pkg;
                        try {
                            e.label = ri.loadLabel(pm).toString();
                        } catch (Throwable t) {
                            e.label = pkg;
                        }
                        try {
                            e.icon = ri.loadIcon(pm);
                        } catch (Throwable ignored) {}
                        ApplicationInfo ai = ri.activityInfo.applicationInfo;
                        e.system = ai != null
                                && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                        map.put(pkg, e);
                    }
                    ComponentName cn = new ComponentName(pkg, ri.activityInfo.name);
                    if (!e.comps.contains(cn)) e.comps.add(cn);
                }
                result.addAll(map.values());
                Collections.sort(result, new Comparator<AppEntry>() {
                    @Override public int compare(AppEntry a, AppEntry b) {
                        return a.label.compareToIgnoreCase(b.label);
                    }
                });
            } catch (Throwable ignored) {}
            ui.post(() -> {
                allApps.clear();
                allApps.addAll(result);
                loading = false;
                syncHiddenPrefs();
                renderAll();
            });
        }, "ik-iconhide-load").start();
    }

    /** 应用被卸载后，把 prefs 里的死条目清掉。 */
    private void syncHiddenPrefs() {
        Set<String> hidden = hiddenPrefs().getStringSet(KEY_HIDDEN,
                new LinkedHashSet<String>());
        Set<String> alive = new LinkedHashSet<>();
        for (String pkg : hidden) {
            boolean found = false;
            for (AppEntry e : allApps) {
                if (e.pkg.equals(pkg)) { found = true; break; }
            }
            if (!found) {
                // pm hide 之后应用不会出现在普通 query 结果里，但包还在。
                try {
                    getPackageManager().getPackageInfo(pkg,
                            PackageManager.MATCH_UNINSTALLED_PACKAGES
                                    | PackageManager.MATCH_DISABLED_COMPONENTS);
                    found = true;
                } catch (Throwable ignored) {}
            }
            if (found) alive.add(pkg);
        }
        if (alive.size() != hidden.size()) {
            hiddenPrefs().edit().putStringSet(KEY_HIDDEN, alive).apply();
        }
    }

    private void renderAll() {
        renderHistory();
        renderHidden();
        renderApps();
    }

    private void renderHidden() {
        hiddenBox.removeAllViews();
        Set<String> hidden = hiddenPrefs().getStringSet(KEY_HIDDEN,
                new LinkedHashSet<String>());
        Set<String> fav = hiddenPrefs().getStringSet(KEY_FAV,
                new LinkedHashSet<String>());
        hiddenCount.setText(hidden.isEmpty() ? "" : hidden.size() + I18n.t(" 个"));

        if (hidden.isEmpty()) {
            emptyHidden = new TextView(this);
            emptyHidden.setText(I18n.t("还没有隐藏的应用\n隐藏后图标从桌面消失，在这里点「打开」照样进"));
            emptyHidden.setTextSize(12);
            emptyHidden.setTextColor(Tools.subTextColor(this));
            emptyHidden.setGravity(Gravity.CENTER);
            emptyHidden.setLineSpacing(dp(2), 1.0f);
            emptyHidden.setPadding(0, dp(16), 0, dp(6));
            hiddenBox.addView(emptyHidden);
            return;
        }

        List<String> favList = new ArrayList<>();
        for (String p : hidden) if (fav.contains(p)) favList.add(p);
        java.util.Collections.sort(favList, (a, b) -> labelOf(a).compareToIgnoreCase(labelOf(b)));

        // 最近隐藏：按历史里最近一次「已隐藏」的时间排，最多 3 个，已进常用的不重复出现
        List<String> recent = new ArrayList<>();
        for (IconHideHistory.Item it : IconHideHistory.list(this)) {
            if (!IconHideHistory.ACT_HIDE.equals(it.action) || !it.ok) continue;
            if (!hidden.contains(it.pkg) || fav.contains(it.pkg)) continue;
            if (recent.contains(it.pkg)) continue;
            recent.add(it.pkg);
            if (recent.size() >= 3) break;
        }

        List<String> rest = new ArrayList<>();
        for (String p : hidden) {
            if (fav.contains(p) || recent.contains(p)) continue;
            rest.add(p);
        }
        java.util.Collections.sort(rest, (a, b) -> labelOf(a).compareToIgnoreCase(labelOf(b)));

        if (!favList.isEmpty()) {
            hiddenBox.addView(groupLabel(I18n.t("常用 · ") + favList.size()));
            for (String p : favList) hiddenBox.addView(buildRow(resolveEntry(p), true), topLp(6));
        }
        if (!recent.isEmpty()) {
            hiddenBox.addView(groupLabel((favList.isEmpty() ? "" : "") + I18n.t("最近隐藏")));
            for (String p : recent) hiddenBox.addView(buildRow(resolveEntry(p), true), topLp(6));
        }
        if (!rest.isEmpty()) {
            hiddenBox.addView(groupLabel(favList.isEmpty() && recent.isEmpty() ? "" : I18n.t("其他已隐藏")));
            for (String p : rest) hiddenBox.addView(buildRow(resolveEntry(p), true), topLp(6));
        }
    }

    /** 分组小标题：左边一条细线 + 文字，空标题就整行不占位。 */
    private TextView groupLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setTextColor(Tools.accentColor(this));
        t.setPadding(0, dp(12), 0, 0);
        return t;
    }

    private boolean isFav(String pkg) {
        return hiddenPrefs().getStringSet(KEY_FAV, new LinkedHashSet<String>()).contains(pkg);
    }

    private void toggleFav(AppEntry e) {
        Set<String> fav = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_FAV,
                new LinkedHashSet<String>()));
        boolean on;
        if (fav.contains(e.pkg)) {
            fav.remove(e.pkg);
            on = false;
        } else {
            fav.add(e.pkg);
            on = true;
        }
        hiddenPrefs().edit().putStringSet(KEY_FAV, fav).apply();
        IconHideHistory.record(this, e.pkg, e.label,
                on ? "fav_add" : "fav_del", "", true, on ? I18n.t("加入常用") : I18n.t("移出常用"));
        toast(on ? I18n.t("已加入常用：「") + e.label + "」" : I18n.t("已移出常用"));
        renderAll();
    }

    private void renderApps() {
        if (appsBox == null) return;
        appsBox.removeAllViews();
        Set<String> hidden = hiddenPrefs().getStringSet(KEY_HIDDEN,
                new LinkedHashSet<String>());

        int shown = 0;
        List<AppEntry> ordered = new ArrayList<>();
        for (AppEntry e : allApps) {
            if (!hidden.contains(e.pkg) && isFav(e.pkg)) ordered.add(e);
        }
        for (AppEntry e : allApps) {
            if (!hidden.contains(e.pkg) && !isFav(e.pkg)) ordered.add(e);
        }
        for (AppEntry e : ordered) {
            if (hidden.contains(e.pkg)) continue;
            if (query.length() > 0
                    && !e.label.toLowerCase(Locale.US).contains(query)
                    && !e.pkg.toLowerCase(Locale.US).contains(query)) continue;
            appsBox.addView(buildRow(e, false), topLp(8));
            shown++;
        }

        if (shown == 0) {
            emptyApps.setVisibility(View.VISIBLE);
            emptyApps.setText(query.length() > 0 ? I18n.t("没搜到") : (loading ? I18n.t("正在读取应用…") : I18n.t("没有可隐藏的应用")));
        } else {
            emptyApps.setVisibility(View.GONE);
            emptyApps.setText("");
        }
    }

    private View buildRow(AppEntry e, boolean hidden) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Tools.glassCard(this, 16));
        row.setPadding(dp(10), dp(10), dp(10), dp(10));

        ImageView icon = new ImageView(this);
        if (e.icon != null) icon.setImageDrawable(e.icon);
        row.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(6), 0);
        TextView label = new TextView(this);
        label.setText(e.label + (e.system ? I18n.t("  ·  系统") : ""));
        label.setTextSize(14);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(Tools.textColor(this));
        label.setSingleLine(true);
        texts.addView(label);
        TextView pkg = new TextView(this);
        boolean temp = hidden && hiddenPrefs().getStringSet(KEY_TEMP,
                new LinkedHashSet<String>()).contains(e.pkg);
        boolean full = hidden && hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                new LinkedHashSet<String>()).contains(e.pkg);
        pkg.setText(e.pkg + (hidden
                ? (temp ? I18n.t(" · 临时恢复中") : (full ? I18n.t(" · 已完全隐藏") : I18n.t(" · 已隐藏")))
                : ""));
        pkg.setTextSize(10);
        pkg.setTextColor(hidden ? Tools.accentColor(this) : Tools.subTextColor(this));
        pkg.setSingleLine(true);
        texts.addView(pkg);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView star = smallButton(isFav(e.pkg) ? "★" : "☆", false);
        star.setTextColor(isFav(e.pkg) ? 0xFFFFC857 : Tools.subTextColor(this));
        star.setPadding(dp(8), 0, dp(8), 0);
        star.setOnClickListener(v -> toggleFav(e));
        row.addView(star, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));

        if (hidden) {
            TextView open = smallButton(I18n.t("打开"), false);
            open.setOnClickListener(v -> launchHidden(e));
            row.addView(open, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
            TextView restore = smallButton(I18n.t("恢复"), true);
            restore.setOnClickListener(v -> restoreApp(e));
            row.addView(restore, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
            ((LinearLayout.LayoutParams) restore.getLayoutParams()).leftMargin = dp(6);
        } else {
            TextView hide = smallButton(I18n.t("隐藏"), true);
            hide.setOnClickListener(v -> {
                if (e.system) confirmHideSystem(e); else hideApp(e);
            });
            row.addView(hide, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
        }
        return row;
    }

    private TextView smallButton(String text, boolean filled) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(filled ? Color.WHITE : Tools.accentColor(this));
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setBackground(Tools.pillButton(this, 34, filled));
        b.setClickable(true);
        Tools.addPressAnimation(b);
        return b;
    }

    // ================= 第三方应用：隐藏 / 恢复 / 内部启动 =================

    private void hideApp(AppEntry e) {
        P0.confirm(this, I18n.t("隐藏应用"), I18n.t("将隐藏「") + e.label + I18n.t("」并从桌面/最近任务移除，目标应用会被结束进程。\n")
                        + I18n.t("需要时可在 IK 里点「打开」临时恢复，或点「恢复」彻底还原。"),
                () -> doHideApp(e));
    }

    private void doHideApp(AppEntry e) {
        ensureShell(() -> runShell(() -> {
            List<String> originalComps = componentNames(e.pkg);
            // 先走整包隐藏：pm hide 之后桌面、设置应用列表、最近任务里都没有，
            // 这才是“完全隐身”。失败再退回停用启动组件。
            if (!e.system) {
                String hide = ShizukuManager.execShell(this, new String[]{
                        "pm", "hide", "--user", "0", e.pkg});
                if (!failed(hide) && hide != null && !hide.contains("Exception")) {
                    rememberHidden(e.pkg, KEY_PKG_HIDDEN);
                    IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_HIDE,
                            KEY_PKG_HIDDEN, true, I18n.t("pm hide 成功"));
                    removeLauncherShortcuts(this, e.pkg, e.label, originalComps);
                    P0.action(I18n.t("图标隐身"), I18n.t("整包隐藏"), e.label + " · " + e.pkg);
                    ui.post(() -> {
                        toast(I18n.t("已完全隐藏「") + e.label + I18n.t("」：桌面和设置里都看不到；从 IK 可打开/恢复"));
                        renderAll();
                    });
                    return;
                }
                Log.w("IconHide", "pm hide failed: " + brief(hide));
            }

            // 整包隐藏不行，再按启动组件禁用；逐个执行，避免最后一条成功掩盖前面的失败。
            List<String> comps = originalComps;
            if (comps.isEmpty()) {
                if (e.system) {
                    toast(I18n.t("这个系统应用没有可停用的桌面入口"));
                    return;
                }
                toast(I18n.t("找不到启动组件，试一下整包停用"));
                String dis = ShizukuManager.execShell(this, new String[]{
                        "pm", "disable-user", "--user", "0", e.pkg});
                if (!failed(dis)) {
                    rememberHidden(e.pkg, KEY_PKG_DISABLED);
                    IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_HIDE,
                            KEY_PKG_DISABLED, true, I18n.t("pm disable-user 成功"));
                    removeLauncherShortcuts(this, e.pkg, e.label, originalComps);
                    P0.action(I18n.t("图标隐身"), I18n.t("整包停用"), e.label + " · " + e.pkg);
                    ui.post(() -> {
                        toast(I18n.t("已完全停用「") + e.label + I18n.t("」，桌面图标已消失"));
                        renderAll();
                    });
                } else {
                    showError(I18n.t("隐藏失败"), dis);
                }
                return;
            }

            int ok = 0;
            String lastError = null;
            for (String c : comps) {
                String out = ShizukuManager.execShell(this, new String[]{
                        "pm", "disable-user", "--user", "0", c});
                if (failed(out)) {
                    // 有些 ROM 对组件级 disable-user 拦截，但对整包停用放行。
                    lastError = out;
                } else {
                    ok++;
                }
            }
            if (ok == 0 && !e.system) {
                String dis = ShizukuManager.execShell(this, new String[]{
                        "pm", "disable-user", "--user", "0", e.pkg});
                if (!failed(dis)) {
                    rememberHidden(e.pkg, KEY_PKG_DISABLED);
                    IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_HIDE,
                            KEY_PKG_DISABLED, true, I18n.t("pm disable-user 成功"));
                    removeLauncherShortcuts(this, e.pkg, e.label, originalComps);
                    P0.action(I18n.t("图标隐身"), I18n.t("整包停用"), e.label + " · " + e.pkg);
                    ui.post(() -> {
                        toast(I18n.t("已完全停用「") + e.label + I18n.t("」，桌面图标已消失"));
                        renderAll();
                    });
                    return;
                }
                showError(I18n.t("隐藏失败：ROM 拦截了 shell 改组件状态"), lastError);
                return;
            }
            if (ok == 0) {
                showError(I18n.t("隐藏失败"), lastError);
                return;
            }
            rememberHidden(e.pkg, null);
            IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_HIDE,
                    "comp", true, I18n.t("停用 ") + ok + I18n.t(" 个桌面入口"));
            removeLauncherShortcuts(this, e.pkg, e.label, comps);
            ui.post(() -> {
                toast(I18n.t("已隐藏「") + e.label + I18n.t("」，桌面图标会消失"));
                renderAll();
            });
        }));
    }

    private void rememberHidden(String pkg, String mode) {
        Set<String> set = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_HIDDEN,
                new LinkedHashSet<String>()));
        set.add(pkg);
        Set<String> temp = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_TEMP,
                new LinkedHashSet<String>()));
        temp.remove(pkg);
        Set<String> pkgHidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                new LinkedHashSet<String>()));
        Set<String> pkgDisabled = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_DISABLED,
                new LinkedHashSet<String>()));
        pkgHidden.remove(pkg);
        pkgDisabled.remove(pkg);
        if (KEY_PKG_HIDDEN.equals(mode)) pkgHidden.add(pkg);
        if (KEY_PKG_DISABLED.equals(mode)) pkgDisabled.add(pkg);
        hiddenPrefs().edit().putStringSet(KEY_HIDDEN, set)
                .putStringSet(KEY_TEMP, temp)
                .putStringSet(KEY_PKG_HIDDEN, pkgHidden)
                .putStringSet(KEY_PKG_DISABLED, pkgDisabled).apply();
        writeBackup(set, pkgHidden, pkgDisabled);
    }

    private void confirmHideSystem(AppEntry e) {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("隐藏系统应用？"))
                .setMessage("「" + e.label + I18n.t("」是系统应用。只停用桌面入口，包和数据都保留，")
                        + I18n.t("随时可以在本页「恢复」。继续？"))
                .setNegativeButton(I18n.t("取消"), null)
                .setPositiveButton(I18n.t("隐藏"), (d, w) -> doHideApp(e))
                .show();
    }

    private void restoreApp(AppEntry e) {
        ensureShell(() -> runShell(() -> {
            Set<String> pkgHidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                    new LinkedHashSet<String>()));
            Set<String> pkgDisabled = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_DISABLED,
                    new LinkedHashSet<String>()));
            if (pkgHidden.contains(e.pkg)) {
                String out = unhidePkg(e.pkg);
                if (failed(out)) {
                    // 5.5.149：先把「到底有没有被隐藏」问清楚。
                    // 旧版本 hide 的成败判定不严，可能只留下一条没实际生效的记录，
                    // 这时候再死磕 pm unhide 只会一直报 MANAGE_USERS。
                    Boolean real = reallyHidden(e.pkg);
                    if (Boolean.TRUE.equals(real)) {
                        // 真被整包隐藏了，而 shell 又没有 MANAGE_USERS：先把组件恢复可用，再明确告知
                        ShizukuManager.execShell(this, new String[]{"pm", "enable", "--user", "0", e.pkg});
                        final String raw = out;
                        ui.post(() -> showRestoreBlocked(e, raw));
                        return;
                    }
                    P0.action(I18n.t("图标隐身"), I18n.t("清除失效隐藏记录"),
                            e.label + " · " + e.pkg + " · " + (real == null ? I18n.t("状态未知") : I18n.t("系统里并未隐藏")));
                }
            } else {
                String out;
                if (pkgDisabled.contains(e.pkg)) {
                    out = ShizukuManager.execShell(this, new String[]{
                            "pm", "enable", "--user", "0", e.pkg});
                } else {
                    List<String> comps = componentNames(e.pkg);
                    if (comps.isEmpty()) {
                        toast(I18n.t("找不到组件，可能应用已卸载"));
                        return;
                    }
                    StringBuilder cmd = new StringBuilder();
                    for (String c : comps) cmd.append("pm enable --user 0 ").append(q(c)).append("; ");
                    out = ShizukuManager.execShell(this, new String[]{"sh", "-c", cmd.toString()});
                }
                if (failed(out)) {
                    showError(I18n.t("恢复失败"), out);
                    return;
                }
            }
            String how = pkgHidden.contains(e.pkg) ? KEY_PKG_HIDDEN
                    : (pkgDisabled.contains(e.pkg) ? KEY_PKG_DISABLED : "comp");
            IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_RESTORE,
                    how, true, "");
            clearHiddenRecord(e, false);
            ui.post(() -> {
                toast(I18n.t("已恢复「") + e.label + "」");
                renderAll();
            });
        }));
    }

    /**
     * 解除整包隐藏：先走 Shizuku 的 shell，被 ROM 拦（MANAGE_USERS 不在 shell 手里）再用 root 兜底。
     * 返回最后一条命令的输出，调用方用 failed() 判断。
     */
    private String unhidePkg(String pkg) {
        String out = ShizukuManager.execShell(this, new String[]{"pm", "unhide", "--user", "0", pkg});
        if (!failed(out)) return out;
        String viaRoot = WirelessDebugHelper.execSu("pm unhide --user 0 " + q(pkg));
        if (!failed(viaRoot)) {
            P0.action(I18n.t("图标隐身"), I18n.t("root 解除隐藏"), pkg);
            return viaRoot;
        }
        return out;
    }

    /**
     * 读系统里这个包的 hidden 标记。
     * 返回 TRUE = 确实被整包隐藏，FALSE = 系统里没隐藏，null = 读不到（当未知处理）。
     */
    private Boolean reallyHidden(String pkg) {
        try {
            String dump = ShizukuManager.execShell(this, new String[]{"dumpsys", "package", pkg});
            if (dump == null || dump.isEmpty()) return null;
            int i = dump.indexOf("User 0:");
            String seg = i >= 0 ? dump.substring(i, Math.min(dump.length(), i + 4000)) : dump;
            if (seg.contains("hidden=true")) return true;
            if (seg.contains("hidden=false")) return false;
        } catch (Throwable ignored) {}
        return null;
    }

    /** 恢复失败且确实被隐藏时的说明页：给出原因和能做的事，不再只丢一串英文堆栈。 */
    private void showRestoreBlocked(AppEntry e, String raw) {
        boolean root = WirelessDebugHelper.hasRoot();
        IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_BLOCKED,
                KEY_PKG_HIDDEN, false, I18n.t("ROM 拒绝 pm unhide：") + brief(raw));
        String msg = I18n.t("系统拒绝了「pm unhide」：\n") + brief(raw) + "\n\n"
                + I18n.t("原因：整包隐藏/解除隐藏都锁在 MANAGE_USERS 这个系统级权限后面。Shizuku 的身份是 shell（uid 2000），")
                + I18n.t("华为/荣耀这类 ROM 只把它给系统组件，所以 shell 直接被拒。")
                + (root
                ? I18n.t("\n\nroot 通道也试过了，仍然没成功。可以去系统「设置 → 应用」里手动启用这个应用，再回来点一次「恢复」。")
                : I18n.t("\n\n这台机器没有 root，shell 解不开这个隐藏。如果应用在系统「设置 → 应用」里还能看到，进去手动启用即可；")
                + I18n.t("如果设置里也找不到，就只能靠 root 或重装系统级别的手段了。"))
                + I18n.t("\n\n要不要只清除 IK 里的隐藏记录？清掉之后它就不再出现在「已隐藏」列表，IK 也不会再拦着它。");
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("恢复失败：ROM 不给 shell 解除隐藏"))
                .setMessage(msg)
                .setNegativeButton(I18n.t("关闭"), null)
                .setPositiveButton(I18n.t("仅清除 IK 记录"), (d, w) -> clearHiddenRecord(e, true))
                .show();
    }

    /** 把某个包从 IK 的三份隐藏记录里摘掉；quiet=false 时由调用方统一提示。 */
    private void clearHiddenRecord(AppEntry e, boolean announce) {
        Set<String> set = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_HIDDEN,
                new LinkedHashSet<String>()));
        set.remove(e.pkg);
        Set<String> temp = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_TEMP,
                new LinkedHashSet<String>()));
        temp.remove(e.pkg);
        Set<String> pkgHidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                new LinkedHashSet<String>()));
        pkgHidden.remove(e.pkg);
        Set<String> pkgDisabled = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_DISABLED,
                new LinkedHashSet<String>()));
        pkgDisabled.remove(e.pkg);
        if (announce) {
            IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_CLEAR,
                    "", true, I18n.t("只清 IK 记录，系统隐藏状态未变"));
        }
        writeBackup(set, pkgHidden, pkgDisabled);
        hiddenPrefs().edit().putStringSet(KEY_HIDDEN, set)
                .putStringSet(KEY_TEMP, temp)
                .putStringSet(KEY_PKG_HIDDEN, pkgHidden)
                .putStringSet(KEY_PKG_DISABLED, pkgDisabled).apply();
        if (announce) {
            toast(I18n.t("已清除「") + e.label + I18n.t("」的隐藏记录"));
            renderAll();
        }
    }

    /**
     * 从 IK 内部启动被隐藏的应用。
     *
     * Android 不允许显式启动被停用的组件，而停用/启用组件都会触发 PMS 杀进程，
     * 所以这里采用“临时恢复”策略：enable 组件 -> am start 拉起 -> 回到 IK 时再自动 disable。
     * 应用使用期间桌面图标会短暂回来，回到 IK 后立刻消失，应用本体不受影响。
     */
    private void launchHidden(AppEntry e) {
        ensureShell(() -> runShell(() -> {
            Set<String> pkgHidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                    new LinkedHashSet<String>()));
            Set<String> pkgDisabled = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_DISABLED,
                    new LinkedHashSet<String>()));
            String launch;
            String back;
            if (pkgHidden.contains(e.pkg)) {
                // 5.5.149：同恢复流程，先尝试 shell，再 root；两者都失败但系统里其实没隐藏，就直接拉起
                String uh = unhidePkg(e.pkg);
                if (failed(uh) && Boolean.TRUE.equals(reallyHidden(e.pkg))) {
                    final String raw = uh;
                    ui.post(() -> showError(I18n.t("启动失败：ROM 不给 shell 解除隐藏"), raw));
                    return;
                }
                launch = "monkey -p " + q(e.pkg) + " -c android.intent.category.LAUNCHER 1";
                back = "pm hide --user 0 " + q(e.pkg);
            } else if (pkgDisabled.contains(e.pkg)) {
                launch = "pm enable --user 0 " + q(e.pkg) + "; "
                        + "monkey -p " + q(e.pkg) + " -c android.intent.category.LAUNCHER 1";
                back = "pm disable-user --user 0 " + q(e.pkg);
            } else {
                List<String> comps = componentNames(e.pkg);
                if (comps.isEmpty()) {
                    toast(I18n.t("找不到启动组件"));
                    return;
                }
                String primary = comps.get(0);
                StringBuilder cmd = new StringBuilder();
                for (String c : comps) cmd.append("pm enable --user 0 ").append(q(c)).append("; ");
                cmd.append("am start --user 0 -n ").append(q(primary));
                launch = cmd.toString();
                StringBuilder backCmd = new StringBuilder();
                for (String c : comps) backCmd.append("pm disable-user --user 0 ").append(q(c)).append("; ");
                back = backCmd.toString();
            }
            String out = ShizukuManager.execShell(this, new String[]{"sh", "-c", launch});
            if (failed(out)) {
                // 启动失败就把隐藏状态加回去，保持桌面不可见。
                ShizukuManager.execShell(this, new String[]{"sh", "-c", back});
                showError(I18n.t("启动失败"), out);
                return;
            }
            Set<String> temp = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_TEMP,
                    new LinkedHashSet<String>()));
            temp.add(e.pkg);
            hiddenPrefs().edit().putStringSet(KEY_TEMP, temp).apply();
            IconHideHistory.record(this, e.pkg, e.label, IconHideHistory.ACT_OPEN,
                    pkgHidden.contains(e.pkg) ? KEY_PKG_HIDDEN
                            : (pkgDisabled.contains(e.pkg) ? KEY_PKG_DISABLED : "comp"),
                    true, "");
            ui.post(() -> {
                toast(I18n.t("正在打开「") + e.label + I18n.t("」，回到 IK 会自动重新隐藏"));
                renderAll();
            });
        }));
    }

    /** 回到 IK 时，把临时恢复过图标的隐藏应用重新停用。 */
    private void rehideTemp() {
        final Set<String> temp = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_TEMP,
                new LinkedHashSet<String>()));
        if (temp.isEmpty()) return;
        if (!ShizukuManager.isConnected() || !ShizukuManager.isAuthorized()) return;
        new Thread(() -> {
            Set<String> hidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_HIDDEN,
                    new LinkedHashSet<String>()));
            Set<String> pkgHidden = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_HIDDEN,
                    new LinkedHashSet<String>()));
            Set<String> pkgDisabled = new LinkedHashSet<>(hiddenPrefs().getStringSet(KEY_PKG_DISABLED,
                    new LinkedHashSet<String>()));
            for (String pkg : temp) {
                if (!hidden.contains(pkg)) continue;
                String cmd;
                if (pkgHidden.contains(pkg)) {
                    cmd = "pm hide --user 0 " + q(pkg);
                } else if (pkgDisabled.contains(pkg)) {
                    cmd = "pm disable-user --user 0 " + q(pkg);
                } else {
                    List<String> comps = componentNames(pkg);
                    StringBuilder sb = new StringBuilder();
                    for (String c : comps) sb.append("pm disable-user --user 0 ").append(q(c)).append("; ");
                    if (sb.length() == 0) continue;
                    cmd = sb.toString();
                }
                ShizukuManager.execShell(this, new String[]{"sh", "-c", cmd});
            }
            hiddenPrefs().edit().remove(KEY_TEMP).apply();
            ui.post(this::renderAll);
        }, "ik-iconhide-rehide").start();
    }

    private List<String> componentNames(String pkg) {
        List<String> list = new ArrayList<>();
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setPackage(pkg);
            List<ResolveInfo> ris = getPackageManager().queryIntentActivities(i,
                    PackageManager.MATCH_DISABLED_COMPONENTS);
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo == null) continue;
                list.add(pkg + "/" + ri.activityInfo.name);
            }
        } catch (Throwable ignored) {}
        return list;
    }

    /**
     * 尝试通知桌面删除旧快捷方式。禁用组件后，部分桌面会把旧快捷方式点成“应用详情”；
     * 这里在隐藏前先广播移除，能删掉的 ROM 就不会再残留。
     */
    private static void removeLauncherShortcuts(Context c, String pkg, String label, List<String> comps) {
        try {
            List<String> targets = new ArrayList<>();
            List<String> names = new ArrayList<>();
            if (comps != null && !comps.isEmpty()) {
                for (String full : comps) {
                    String cls = full.substring(full.indexOf('/') + 1);
                    targets.add(cls);
                    names.add(label);
                }
            } else if (c.getPackageName().equals(pkg)) {
                for (Object[] p : SkinActivity.PRESETS) {
                    targets.add(pkg + ".alias." + p[0]);
                    // Default 在 Manifest 里的 label 是「IK工具箱」，不是皮肤页的说明文案。
                    names.add("Default".equals(p[0]) ? "IK工具箱" : (String) p[1]);
                }
            }
            for (int i = 0; i < targets.size(); i++) {
                String cls = targets.get(i);
                if (cls.startsWith(pkg)) cls = cls.substring(pkg.length());
                Intent target = new Intent(Intent.ACTION_MAIN);
                target.addCategory(Intent.CATEGORY_LAUNCHER);
                target.setClassName(pkg, cls);
                Intent remove = new Intent("com.android.launcher.action.UNINSTALL_SHORTCUT");
                remove.putExtra(Intent.EXTRA_SHORTCUT_NAME, names.get(i));
                remove.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target);
                remove.putExtra("duplicate", false);
                c.sendBroadcast(remove);
                Intent remove2 = new Intent("com.android.launcher.action.REMOVE_SHORTCUT");
                remove2.putExtra(Intent.EXTRA_SHORTCUT_NAME, names.get(i));
                remove2.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target);
                c.sendBroadcast(remove2);
            }
        } catch (Throwable ignored) {}
    }

    private AppEntry findApp(String pkg) {
        for (AppEntry e : allApps) if (e.pkg.equals(pkg)) return e;
        return null;
    }

    // ================= 自己的图标：alias 开关 + 通知/拨号恢复 =================

    static boolean isSelfHidden(Context c) {
        return c.getSharedPreferences(PREF, 0).getBoolean(KEY_SELF, false);
    }

    private static String currentSkinAlias(Context c) {
        return c.getSharedPreferences("ik_skin", 0).getString("alias", "Default");
    }

    /** 隐藏自己：关掉所有 launcher alias，桌面图标消失；Splash 仍然可以被显式启动。 */
    private static boolean hideSelf(Context c) {
        boolean allDisabled = false;
        try {
            PackageManager pm = c.getPackageManager();
            String pkg = c.getPackageName();
            String alias = currentSkinAlias(c);
            SharedPreferences sp = c.getSharedPreferences(PREF, 0);
            sp.edit().putString(KEY_SELF_ALIAS, alias).putBoolean(KEY_SELF, true).apply();
            // 先广播删掉桌面旧快捷方式，再停 alias；否则旧快捷方式点开会被系统导向应用详情。
            removeLauncherShortcuts(c, pkg, null, null);
            removeSplashShortcuts(c);
            for (Object[] p : SkinActivity.PRESETS) {
                pm.setComponentEnabledSetting(
                        new ComponentName(pkg, pkg + ".alias." + p[0]),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            }
            // 校验：某些 ROM 上 setComponentEnabledSetting 会静默失败，必须回读状态。
            int left = 0;
            for (Object[] p : SkinActivity.PRESETS) {
                ComponentName cn = new ComponentName(pkg, pkg + ".alias." + p[0]);
                if (pm.getComponentEnabledSetting(cn) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    // 第二层兜底：有 Shizuku/特权时用 shell 再停一次。
                    try {
                        ShizukuManager.execShell(c, new String[]{"pm", "disable-user", "--user", "0", cn.flattenToString()});
                    } catch (Throwable ignored) { }
                    if (pm.getComponentEnabledSetting(cn) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) left++;
                }
            }
            allDisabled = left == 0;
            // 有些桌面要等进程重启才重新读组件状态；状态确认全关后主动退出，
            // 让桌面立刻刷新，避免“设置已隐藏但图标还挂着”。
            if (allDisabled) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) { }
                }, 1200);
            } else {
                sp.edit().putBoolean(KEY_SELF, false).apply();
            }
            // 有些桌面会延迟重建快捷方式，停用后再补一次。
            removeLauncherShortcuts(c, pkg, null, null);
            showRecoveryNotification(c);
            return allDisabled;
        } catch (Throwable t) {
            try { c.getSharedPreferences(PREF, 0).edit().putBoolean(KEY_SELF, false).apply(); } catch (Throwable ignored) { }
            return false;
        }
    }

    /** 兼容旧版「应用外观 → 生成桌面快捷方式」：目标指向 SplashActivity，不随 alias 一起消失。 */
    private static void removeSplashShortcuts(Context c) {
        try {
            String pkg = c.getPackageName();
            String[] names = new String[]{Brand.name(c), I18n.t("IK工具箱"), I18n.t("IK工具箱（原版图标）")};
            for (String name : names) {
                Intent target = new Intent(Intent.ACTION_MAIN);
                target.addCategory(Intent.CATEGORY_LAUNCHER);
                target.setClassName(pkg, pkg + ".SplashActivity");
                for (String action : new String[]{
                        "com.android.launcher.action.UNINSTALL_SHORTCUT",
                        "com.android.launcher.action.REMOVE_SHORTCUT"}) {
                    Intent i = new Intent(action);
                    i.putExtra(Intent.EXTRA_SHORTCUT_NAME, name);
                    i.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target);
                    i.putExtra("duplicate", false);
                    c.sendBroadcast(i);
                }
            }
            if (Build.VERSION.SDK_INT >= 25) {
                android.content.pm.ShortcutManager sm = (android.content.pm.ShortcutManager)
                        c.getSystemService(Context.SHORTCUT_SERVICE);
                if (sm != null) {
                    java.util.List<String> ids = new ArrayList<>();
                    for (android.content.pm.ShortcutInfo si : sm.getPinnedShortcuts()) {
                        if (pkg.equals(si.getPackage())) ids.add(si.getId());
                    }
                    if (!ids.isEmpty()) sm.disableShortcuts(ids, I18n.t("IK 图标已隐藏"));
                }
            }
        } catch (Throwable ignored) { }
    }

    /** 恢复自己：只把隐藏前正在用的那套 alias 打开，保留用户的换图标设置。 */
    static boolean restoreSelf(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            String pkg = c.getPackageName();
            SharedPreferences sp = c.getSharedPreferences(PREF, 0);
            String alias = sp.getString(KEY_SELF_ALIAS, currentSkinAlias(c));
            boolean exists = false;
            for (Object[] p : SkinActivity.PRESETS) {
                if (((String) p[0]).equals(alias)) { exists = true; break; }
            }
            if (!exists) alias = "Default";
            pm.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".alias." + alias),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
            sp.edit().putBoolean(KEY_SELF, false).apply();
            cancelRecoveryNotification(c);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static void showRecoveryNotification(Context c) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(NOTIFY_CHANNEL,
                        I18n.t("图标隐身恢复入口"), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(I18n.t("IK 桌面图标被隐藏时，从这里回来"));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }

            Intent open = new Intent(c, SplashActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent openPi = PendingIntent.getActivity(c, 1002, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Intent restore = new Intent(c, HideRestoreReceiver.class);
            restore.setAction(ACTION_RESTORE_ICON);
            PendingIntent restorePi = PendingIntent.getBroadcast(c, 1003, restore,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, NOTIFY_CHANNEL)
                    : new Notification.Builder(c);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(I18n.t("IK工具箱图标已隐藏"))
                    .setContentText(I18n.t("点这里打开 IK；或拨 *#*#9527#*#* 恢复桌面图标"))
                    .setContentIntent(openPi)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .addAction(new Notification.Action.Builder(
                            android.R.drawable.ic_menu_revert, I18n.t("恢复桌面图标"), restorePi).build());
            nm.notify(NOTIFY_ID, b.build());
        } catch (Throwable ignored) {}
    }

    static void cancelRecoveryNotification(Context c) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Throwable ignored) {}
    }

    private void confirmHideSelf() {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("隐藏 IK 的桌面图标？"))
                .setMessage(I18n.t("桌面会找不到 IK，隐藏后 App 会自动退出到桌面，这是正常的。\n\n")
                        + I18n.t("回来两种方式：\n")
                        + I18n.t("1. 通知栏常驻的「IK工具箱图标已隐藏」点一下；\n")
                        + I18n.t("2. 拨号盘输入 *#*#9527#*#*。\n\n")
                        + I18n.t("会尝试自动删掉桌面旧快捷方式；如果旧图标还在，点它会进应用详情，")
                        + I18n.t("长按删掉即可。应用本体和数据都在，随时可恢复。继续？"))
                .setNegativeButton(I18n.t("取消"), null)
                .setPositiveButton(I18n.t("隐藏"), (d, w) -> {
                    if (hideSelf(this)) {
                        toast(I18n.t("已隐藏。通知栏可回，或拨 *#*#9527#*#*"));
                    } else {
                        toast(I18n.t("隐藏失败"));
                    }
                    refreshSelf();
                })
                .show();
    }

    private void refreshSelf() {
        if (selfButton == null) return;
        boolean hidden = isSelfHidden(this);
        selfStatus.setText(hidden
                ? I18n.t("桌面图标已隐藏 · 通知栏 / 拨号可恢复")
                : I18n.t("桌面图标正常 · 隐藏后仍能从 IK 内部打开"));
        selfButton.setText(hidden ? I18n.t("恢复桌面图标") : I18n.t("隐藏桌面图标"));
        selfButton.setTextColor(hidden ? Tools.accentColor(this) : Color.WHITE);
        selfButton.setBackground(Tools.pillButton(this, 44, !hidden));
    }

    // ================= 工具 =================

    private SharedPreferences hiddenPrefs() {
        return getSharedPreferences(PREF, 0);
    }

    /** shell 调用放后台，避免 Shizuku 超时把 UI 卡死。 */
    private void runShell(Runnable action) {
        new Thread(() -> {
            try { action.run(); } catch (Throwable t) {
                ui.post(() -> toast(I18n.t("执行异常：") + t.getMessage()));
            }
        }, "ik-iconhide-shell").start();
    }

    private void ensureShell(Runnable action) {
        if (ShizukuManager.isConnected() && ShizukuManager.isAuthorized()) {
            action.run();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("需要 Shizuku 授权"))
                .setMessage(I18n.t("隐藏第三方应用的桌面入口要用 shell 身份执行 pm。")
                        + I18n.t("先到「无线调试」把 Shizuku 连上并授权，回来再试。"))
                .setNegativeButton(I18n.t("取消"), null)
                .setPositiveButton(I18n.t("去无线调试"), (d, w) -> openWirelessDebug())
                .show();
    }

    private void openWirelessDebug() {
        try {
            startActivity(new Intent(this, WirelessDebugActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("无线调试页打不开，请从 IK 首页「无线调试」进入"), Toast.LENGTH_LONG).show();
        }
    }

    /** shell 参数加单引号，防止组件名里的 $ 被 sh 当成变量展开。 */
    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static boolean failed(String out) {
        if (out == null) return true;
        String s = out.toLowerCase(Locale.US);
        return s.contains("error") || s.contains("exception") || s.contains("失败")
                || s.contains("invalid") || s.contains("unknown package")
                || s.contains("denial") || s.contains("not found") || s.contains("does not exist");
    }

    private static String brief(String out) {
        if (out == null) return I18n.t("没有返回");
        String s = out.trim().replace('\n', ' ');
        return s.length() > 100 ? s.substring(0, 100) + "…" : s;
    }

    private void showError(String title, String out) {
        P0.action(I18n.t("图标隐身"), title, out);
        String s = out == null ? I18n.t("没有返回") : out.trim();
        if (s.length() == 0) s = I18n.t("没有返回");
        if (s.length() > 1800) s = s.substring(0, 1800) + I18n.t("\n…（已截断）");
        final String msg = s;
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(I18n.t("知道了"), null)
                .show());
    }

    private void toast(String s) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(this, s, Toast.LENGTH_LONG).show();
        } else {
            ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show());
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private LinearLayout.LayoutParams topLp(int topDp) {
        return lp(topDp);
    }

    /** 通知里的「恢复桌面图标」按钮。 */
    public static class HideRestoreReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (restoreSelf(context)) {
                Toast.makeText(context, I18n.t("桌面图标已恢复"), Toast.LENGTH_SHORT).show();
            }
        }
    }
}
