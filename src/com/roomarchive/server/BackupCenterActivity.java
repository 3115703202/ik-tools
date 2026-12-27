package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 5.6.55：备份与恢复中心。
 *
 * 解决一件具体的事：换机、重装、刷机以后，卡密、隐藏应用清单、快传设置、草稿这些还在不在。
 * 做法是把选中的几类 SharedPreferences 原样导成 zip（meta.json + data.json）放到
 * Download/IK工具箱/数据备份/，恢复时先自动把当前状态再备份一份，再往里写。
 * 全程本地，不联网。
 */
public class BackupCenterActivity extends BaseActivity {

    private static final String DIRNAME = "数据备份";

    /** 一个可备份模块：key + 中文名 + 相关 SP。 */
    private static final class Mod {
        final String key;
        final String label;
        final String[] sps;
        boolean on = true;

        Mod(String key, String label, String... sps) {
            this.key = key;
            this.label = label;
            this.sps = sps;
        }
    }

    private final List<Mod> mods = new ArrayList<>();
    private LinearLayout listBox;
    private LinearLayout rowsBox;
    private TextView statTv;
    private TextView state;
    private TextView dirTv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        mods.add(new Mod("app", "应用设置与主题", "ik_tools", "ik_skin", "ik_prefs", "play_pref"));
        mods.add(new Mod("license", "卡密与授权", "ik_license"));
        mods.add(new Mod("hide", "隐藏应用与历史", "ik_icon_hide"));
        mods.add(new Mod("share", "IK 快传", "ikshare_pref", "ik_share"));
        mods.add(new Mod("draft", "文本草稿", "editor_draft"));
        mods.add(new Mod("remote", "服务器与远程配置", "server_cfg", "ik_server"));
        mods.add(new Mod("sandbox", "沙箱与面板状态", "ik_sandbox_ui", "ik_sandbox_icon", "ik_panel_diag"));
        mods.add(new Mod("pet", "奶蛙与桌面小组件", "ik_pet", "ik_island", "ik_metal"));
        setContentView(buildUi());
        refreshList();
    }

    private String t(String zh) { return I18n.tr(this, zh); }
    private String tf(String tpl, Object... a) { return I18n.tf(this, tpl, a); }
    private int dp(float v) { return Tools.dp(this, v); }

    // ---------------------------------------------------------------- 界面

    private View buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, t("备份与恢复")));
        TextView sub = new TextView(this);
        sub.setText(t("把卡密、隐藏应用、快传设置这些导成一个 zip；换机重装后导回来。全程不联网。"));
        sub.setTextSize(12.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(6), 0, dp(12));
        sub.setLineSpacing(dp(2), 1f);
        root.addView(sub);

        // 导出区
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(0x0DFFFFFF);
        cg.setCornerRadius(dp(16));
        card.setBackground(cg);

        TextView h1 = new TextView(this);
        h1.setText(t("导出这几类数据"));
        h1.setTextSize(14f);
        h1.setTypeface(Typeface.DEFAULT_BOLD);
        h1.setTextColor(Color.WHITE);
        card.addView(h1);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(6), 0, 0);
        card.addView(listBox);
        renderMods();

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, dp(10), 0, 0);
        TextView all = UiKit.button(this, t("全选"), false, () -> {
            for (Mod m : mods) m.on = true;
            renderMods();
        });
        TextView none = UiKit.button(this, t("全不选"), false, () -> {
            for (Mod m : mods) m.on = false;
            renderMods();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(8);
        acts.addView(all, lp);
        acts.addView(none, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(acts);

        TextView exp = UiKit.button(this, t("导出备份"), true, this::doExport);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(10);
        card.addView(exp, elp);

        state = new TextView(this);
        state.setTextSize(12f);
        state.setTextColor(0xFF7E889B);
        state.setPadding(dp(2), dp(8), dp(2), 0);
        state.setLineSpacing(dp(2), 1f);
        card.addView(state);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(12);
        root.addView(card, clp);

        // 备份列表
        LinearLayout listCard = new LinearLayout(this);
        listCard.setOrientation(LinearLayout.VERTICAL);
        listCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable lg = new GradientDrawable();
        lg.setColor(0x0DFFFFFF);
        lg.setCornerRadius(dp(16));
        listCard.setBackground(lg);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h2 = new TextView(this);
        h2.setText(t("已有备份"));
        h2.setTextSize(14f);
        h2.setTypeface(Typeface.DEFAULT_BOLD);
        h2.setTextColor(Color.WHITE);
        head.addView(h2, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = new TextView(this);
        refresh.setText(t("刷新"));
        refresh.setTextSize(12f);
        refresh.setTextColor(0xFF66D9FF);
        refresh.setOnClickListener(v -> refreshList());
        head.addView(refresh);
        listCard.addView(head);

        TextView tip = new TextView(this);
        tip.setText(t("点一项恢复；长按分享 / 复制路径 / 删除。恢复前会先自动备份当前状态。"));
        tip.setTextSize(11.5f);
        tip.setTextColor(0xFF6B7688);
        tip.setPadding(0, dp(6), 0, dp(6));
        listCard.addView(tip);

        // 5.6.96：备份越攒越多，占了多少、要不要清一清，以前只能自己进目录看
        statTv = new TextView(this);
        statTv.setTextSize(11.5f);
        statTv.setTextColor(0xFF9AA6BA);
        statTv.setPadding(0, 0, 0, dp(6));
        listCard.addView(statTv);

        // 5.6.100：备份只会越攒越多，清理以前得一个个长按删
        TextView clean = new TextView(this);
        clean.setText(t("清理旧备份（保留最近 3 个）"));
        clean.setTextSize(11.5f);
        clean.setTextColor(0xFFF5B94A);
        clean.setPadding(dp(2), 0, dp(2), dp(8));
        clean.setClickable(true);
        clean.setOnClickListener(v -> cleanOld());
        listCard.addView(clean);

        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rowsBox = rows;
        listCard.addView(rows);
        root.addView(listCard);

        // 目录
        LinearLayout dirBox = new LinearLayout(this);
        dirBox.setOrientation(LinearLayout.VERTICAL);
        dirBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable dg = new GradientDrawable();
        dg.setColor(0x0AFFFFFF);
        dg.setCornerRadius(dp(14));
        dirBox.setBackground(dg);
        TextView dl = new TextView(this);
        dl.setText(t("备份保存在这里（长按复制路径）"));
        dl.setTextSize(11.5f);
        dl.setTextColor(0xFF7E889B);
        dirBox.addView(dl);
        dirTv = new TextView(this);
        dirTv.setText(backupDir().getAbsolutePath());
        dirTv.setTextSize(12f);
        dirTv.setTypeface(Typeface.MONOSPACE);
        dirTv.setTextColor(0xFFBFD2FF);
        dirTv.setPadding(0, dp(6), 0, 0);
        dirTv.setOnLongClickListener(v -> {
            copyText(dirTv.getText().toString(), t("路径已复制"));
            return true;
        });
        dirBox.addView(dirTv);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(12);
        root.addView(dirBox, dlp);
        return sv;
    }

    private void renderMods() {
        listBox.removeAllViews();
        for (Mod m : mods) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(9), dp(2), dp(9));
            TextView box = new TextView(this);
            box.setText(m.on ? "✓" : "");
            box.setTextSize(12f);
            box.setTypeface(Typeface.DEFAULT_BOLD);
            box.setGravity(Gravity.CENTER);
            box.setTextColor(m.on ? 0xFF0A1020 : Color.TRANSPARENT);
            GradientDrawable bd = new GradientDrawable();
            bd.setCornerRadius(dp(6));
            if (m.on) {
                bd.setColors(new int[]{0xFF4A8CFF, 0xFF8B5CF6});
                bd.setOrientation(GradientDrawable.Orientation.TL_BR);
            } else {
                bd.setColor(0x14FFFFFF);
                bd.setStroke(dp(1), 0x33FFFFFF);
            }
            box.setBackground(bd);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(20), dp(20));
            blp.rightMargin = dp(10);
            row.addView(box, blp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView lab = new TextView(this);
            lab.setText(m.label);
            lab.setTextSize(13f);
            lab.setTextColor(Color.WHITE);
            col.addView(lab);
            TextView sub = new TextView(this);
            sub.setText(keySummary(m));
            sub.setTextSize(11f);
            sub.setTextColor(0xFF6B7688);
            sub.setPadding(0, dp(3), 0, 0);
            col.addView(sub);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView cnt = new TextView(this);
            cnt.setText(m.on ? t("计入") : t("跳过"));
            cnt.setTextSize(11f);
            cnt.setTextColor(m.on ? 0xFF66D9FF : 0xFF6B7688);
            row.addView(cnt);

            row.setOnClickListener(v -> {
                m.on = !m.on;
                renderMods();
            });
            listBox.addView(row);
        }
    }

    /** 显示「N 项键值」，让人知道这类数据有没有内容，避免导出个空包。 */
    private String keySummary(Mod m) {
        int n = 0;
        try {
            for (String name : m.sps) {
                n += getSharedPreferences(name, 0).getAll().size();
            }
        } catch (Throwable ignored) {}
        return n == 0 ? tf("%s 项 · 当前为空", n) : tf("%s 项键值", n);
    }

    // ---------------------------------------------------------------- 目录

    /** 5.6.96：诊断中心要一行「备份」，这里给个数、总量与最近一次时间。 */
    public static long[] backupStat(android.content.Context c) {
        long cnt = 0, total = 0, latest = 0;
        try {
            File base = FileStore.outDir(c);
            if (base == null) base = new File(c.getFilesDir(), "IK工具箱");
            File d = new File(base, DIRNAME);
            File[] fs = d.listFiles((dd, n) -> n.toLowerCase(Locale.US).endsWith(".zip"));
            if (fs != null) for (File f : fs) {
                cnt++;
                total += f.length();
                if (f.lastModified() > latest) latest = f.lastModified();
            }
        } catch (Throwable ignored) {}
        return new long[]{cnt, total, latest};
    }

    private File backupDir() {
        File base = FileStore.outDir(this);
        if (base == null) base = new File(getFilesDir(), "IK工具箱");
        File d = new File(base, DIRNAME);
        if (!d.exists()) {
            try { d.mkdirs(); } catch (Throwable ignored) {}
        }
        return d;
    }

    // ---------------------------------------------------------------- 导出

    private void doExport() {
        List<Mod> sel = new ArrayList<>();
        for (Mod m : mods) if (m.on) sel.add(m);
        if (sel.isEmpty()) {
            state.setText(t("至少选一类再导出"));
            state.setTextColor(0xFFDC2626);
            return;
        }
        try {
            File f = exportTo(sel, "ik-backup");
            state.setTextColor(0xFF7E889B);
            state.setText(tf("已导出：%s（%s）", f.getName(), sizeText(f.length()))
                    + "\n" + t("换机后在这一页点它就能恢复。"));
            refreshList();
            Tools.snackbar(this, t("备份已导出"), null, null);
        } catch (Throwable e) {
            state.setTextColor(0xFFDC2626);
            state.setText(t("导出失败：") + e.getMessage());
        }
    }

    private File exportTo(List<Mod> sel, String prefix) throws Exception {
        JSONObject data = new JSONObject();
        JSONArray keys = new JSONArray();
        for (Mod m : sel) {
            JSONObject sps = new JSONObject();
            for (String name : m.sps) sps.put(name, dump(getSharedPreferences(name, 0)));
            data.put(m.key, sps);
            keys.put(m.key);
        }
        String vn = "?";
        int vc = 0;
        try {
            android.content.pm.PackageInfo pi =
                    getPackageManager().getPackageInfo(getPackageName(), 0);
            vn = pi.versionName == null ? "?" : pi.versionName;
            vc = pi.versionCode;
        } catch (Throwable ignored) {}
        JSONObject meta = new JSONObject();
        meta.put("app", "IK");
        meta.put("versionName", vn);
        meta.put("versionCode", vc);
        meta.put("time", System.currentTimeMillis());
        meta.put("modules", keys);
        JSONArray labs = new JSONArray();
        for (Mod m : sel) labs.put(m.key + "=" + m.label);
        meta.put("labels", labs);

        File d = backupDir();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File f = new File(d, prefix + "-" + stamp + ".zip");
        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(f));
        try {
            put(zos, "meta.json", meta.toString());
            put(zos, "data.json", data.toString());
        } finally {
            zos.close();
        }
        return f;
    }

    private void put(ZipOutputStream zos, String name, String body) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(body.getBytes("UTF-8"));
        zos.closeEntry();
    }

    private JSONObject dump(SharedPreferences sp) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                if (v instanceof Boolean) o.put(e.getKey(), (Boolean) v);
                else if (v instanceof Integer) o.put(e.getKey(), (Integer) v);
                else if (v instanceof Long) o.put(e.getKey(), (Long) v);
                else if (v instanceof Float) o.put(e.getKey(), ((Float) v).doubleValue());
                else if (v instanceof String) o.put(e.getKey(), (String) v);
                else if (v instanceof Set) {
                    JSONArray arr = new JSONArray();
                    for (Object x : (Set<?>) v) arr.put(String.valueOf(x));
                    o.put(e.getKey(), arr);
                }
            }
        } catch (Throwable ignored) {}
        return o;
    }

    // ---------------------------------------------------------------- 列表

    private void refreshList() {
        LinearLayout rows = rowsBox;
        if (rows == null) return;
        rows.removeAllViews();
        File[] fs = backupDir().listFiles((d, n) -> n.toLowerCase(Locale.US).endsWith(".zip"));
        if (statTv != null) {
            long total = 0;
            int cnt = 0;
            long newest = 0;
            if (fs != null) for (File f : fs) {
                total += f.length();
                cnt++;
                if (f.lastModified() > newest) newest = f.lastModified();
            }
            if (cnt == 0) {
                statTv.setText(t("还没有备份，占 0 B"));
                statTv.setTextColor(0xFF6B7688);
            } else {
                String line = tf(I18n.t("共 %s 个备份 · 合计 %s"), String.valueOf(cnt), sizeText(total));
                // 5.6.98：光有总数看不出「上一次备份是多久前」，换机前最怕的是以为备了
                line += tf(I18n.t(" · 最近 %s"), ago(newest));
                statTv.setText(total > 300L * 1024 * 1024
                        ? line + t("（超过 300 MB，旧备份可以删几个）") : line);
                statTv.setTextColor(total > 300L * 1024 * 1024 ? 0xFFF5B94A : 0xFF9AA6BA);
            }
        }
        if (fs == null || fs.length == 0) {
            TextView none = new TextView(this);
            none.setText(t("还没有备份，上面点「导出备份」生成第一个。"));
            none.setTextSize(12f);
            none.setTextColor(0xFF6B7688);
            none.setPadding(dp(2), dp(4), dp(2), dp(4));
            rows.addView(none);
            return;
        }
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : fs) addRow(rows, f);
    }

    /** 5.6.100：保留最近 3 个，其余按时间从旧到新列出来确认后删除。 */
    private void cleanOld() {
        File[] fs = backupDir().listFiles((d, n) -> n.toLowerCase(Locale.US).endsWith(".zip"));
        if (fs == null || fs.length <= 3) {
            Tools.snackbar(this, t("备份不超过 3 个，不用清理"), null, null);
            return;
        }
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        long bytes = 0;
        int cnt = 0;
        for (int i = 3; i < fs.length; i++) { bytes += fs[i].length(); cnt++; }
        final int keep = 3;
        final long fbytes = bytes;
        final int fcnt = cnt;
        new AlertDialog.Builder(this)
                .setTitle(t("清理旧备份？"))
                .setMessage(tf(I18n.t("会删掉最早的 %s 个备份，腾出 %s；\n最近 %s 个保留不动。删除不能撤销。"),
                        String.valueOf(fcnt), sizeText(fbytes), String.valueOf(keep)))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("清理"), (d, w) -> {
                    int ok = 0;
                    for (int i = keep; i < fs.length; i++) if (fs[i].delete()) ok++;
                    refreshList();
                    Tools.snackbar(this, tf(I18n.t("已清理 %s 个，腾出 %s"), String.valueOf(ok), sizeText(fbytes)), null, null);
                }).show();
    }

    private void addRow(LinearLayout parent, File f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x10FFFFFF);
        bg.setCornerRadius(dp(12));
        row.setBackground(bg);

        TextView name = new TextView(this);
        name.setText(f.getName());
        name.setTextSize(12.5f);
        name.setTypeface(Typeface.MONOSPACE);
        name.setTextColor(Color.WHITE);
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setTextSize(11.5f);
        meta.setTextColor(0xFF9AA6BA);
        meta.setPadding(0, dp(5), 0, 0);
        meta.setText(timeText(f.lastModified()) + " · " + sizeText(f.length()) + "\n" + readMeta(f));
        row.addView(meta);

        row.setOnClickListener(x -> confirmRestore(f));
        // 5.6.96：换机前最常见的动作是「把这个 zip 发出去」，原来只能先去文件管理器里找
        row.setOnLongClickListener(x -> {
            final String[] acts = {t("分享这个备份"), t("复制文件路径"), t("删除")};
            new android.app.AlertDialog.Builder(this)
                    .setTitle(f.getName())
                    .setItems(acts, (d, w) -> {
                        if (w == 0) {
                            try {
                                android.content.Intent i = new android.content.Intent(
                                        android.content.Intent.ACTION_SEND);
                                i.setType("application/zip");
                                android.net.Uri u = android.net.Uri.fromFile(f);
                                i.putExtra(android.content.Intent.EXTRA_STREAM, u);
                                i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                startActivity(android.content.Intent.createChooser(i, t("分享备份")));
                            } catch (Throwable t2) {
                                // 7.0+ 直接传 file:// 会被拦，退回复制路径让用户自己挑应用发送
                                copyText(f.getAbsolutePath(), t("已复制路径，去聊天窗粘贴"));
                            }
                        } else if (w == 1) {
                            copyText(f.getAbsolutePath(), t("路径已复制"));
                        } else {
                            new android.app.AlertDialog.Builder(this)
                                    .setTitle(t("删除这个备份？"))
                                    .setMessage(f.getName())
                                    .setPositiveButton(t("删除"), (d2, w2) -> {
                                        try { f.delete(); } catch (Throwable ignored) {}
                                        refreshList();
                                    })
                                    .setNegativeButton(t("取消"), null)
                                    .show();
                        }
                    })
                    .setNegativeButton(t("取消"), null)
                    .show();
            return true;
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        parent.addView(row, lp);
    }

    private String readMeta(File f) {
        try {
            JSONObject meta = readEntry(f, "meta.json");
            if (meta == null) return t("不是本工具导出的备份");
            JSONArray labs = meta.optJSONArray("labels");
            StringBuilder sb = new StringBuilder();
            if (labs != null) {
                for (int i = 0; i < labs.length(); i++) {
                    String s = labs.optString(i, "");
                    int eq = s.indexOf('=');
                    if (sb.length() > 0) sb.append("、");
                    sb.append(eq > 0 ? s.substring(eq + 1) : s);
                }
            }
            return tf("v%s · 含 %s", meta.optString("versionName", "?"), sb);
        } catch (Throwable e) {
            return t("读取失败");
        }
    }

    private JSONObject readEntry(File f, String name) {
        ZipInputStream zis = null;
        try {
            zis = new ZipInputStream(new FileInputStream(f));
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                if (!name.equals(e.getName())) continue;
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = zis.read(buf)) > 0) bos.write(buf, 0, n);
                return new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            }
        } catch (Throwable ignored) {
        } finally {
            if (zis != null) try { zis.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    // ---------------------------------------------------------------- 恢复

    private void confirmRestore(File f) {
        JSONObject meta = readEntry(f, "meta.json");
        if (meta == null) {
            Tools.snackbar(this, t("这个 zip 里没有 meta.json，不是本工具导出的"), null, null);
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(t("恢复会覆盖同名的设置项，选中的这几类都会被替换成备份里的内容。"));
        sb.append("\n\n");
        sb.append(t("来源：") + f.getName());
        sb.append("\n");
        sb.append(tf("导出时版本 v%s", meta.optString("versionName", "?")));
        sb.append("\n\n");
        sb.append(t("确认前会先把当前状态自动备份一份，弄错了能退回来。"));
        new android.app.AlertDialog.Builder(this)
                .setTitle(t("恢复这个备份？"))
                .setMessage(sb.toString())
                .setPositiveButton(t("恢复"), (d, w) -> doRestore(f))
                .setNegativeButton(t("取消"), null)
                .show();
    }

    private void doRestore(File f) {
        try {
            JSONObject data = readEntry(f, "data.json");
            if (data == null) {
                state.setText(t("这个包里没有 data.json，恢复不了"));
                state.setTextColor(0xFFDC2626);
                return;
            }
            // 1) 先自动备份当前状态（全模块）
            List<Mod> all = new ArrayList<>(mods);
            File safety = exportTo(all, "before-restore");
            // 2) 再写入
            int spCount = 0, keyCount = 0;
            java.util.Iterator<String> mk = data.keys();
            while (mk.hasNext()) {
                String modKey = mk.next();
                JSONObject sps = data.optJSONObject(modKey);
                if (sps == null) continue;
                Mod m = modOf(modKey);
                if (m == null) continue; // 未知模块不写，避免把陌生数据塞进来
                for (String name : m.sps) {
                    JSONObject one = sps.optJSONObject(name);
                    if (one == null) continue;
                    SharedPreferences.Editor ed = getSharedPreferences(name, 0).edit().clear();
                    java.util.Iterator<String> ik = one.keys();
                    while (ik.hasNext()) {
                        String k = ik.next();
                        Object v = one.opt(k);
                        if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
                        else if (v instanceof Integer) ed.putInt(k, (Integer) v);
                        else if (v instanceof Long) ed.putLong(k, (Long) v);
                        else if (v instanceof Double) ed.putFloat(k, ((Double) v).floatValue());
                        else if (v instanceof String) ed.putString(k, (String) v);
                        else if (v instanceof JSONArray) {
                            Set<String> set = new java.util.HashSet<>();
                            JSONArray arr = (JSONArray) v;
                            for (int i = 0; i < arr.length(); i++) set.add(arr.optString(i));
                            ed.putStringSet(k, set);
                        }
                        keyCount++;
                    }
                    ed.commit();
                    spCount++;
                }
            }
            state.setTextColor(0xFF3BD68A);
            state.setText(tf("已恢复 %s 个存储、%s 个键值", spCount, keyCount)
                    + "\n" + t("恢复前的状态另存为：") + safety.getName()
                    + "\n" + t("主题、语言这类设置要退出 App 重进才完全生效。"));
            Tools.snackbar(this, t("恢复完成"), null, null);
            refreshList();
        } catch (Throwable e) {
            state.setTextColor(0xFFDC2626);
            state.setText(t("恢复失败：") + e.getMessage());
        }
    }

    private Mod modOf(String key) {
        for (Mod m : mods) if (m.key.equals(key)) return m;
        return null;
    }

    // ---------------------------------------------------------------- 杂项

    /** 5.6.98：备份时间用相对说法，「3 天前」比一个日期更能判断要不要重备。 */
    private String ago(long ms) {
        long d = System.currentTimeMillis() - ms;
        if (d < 0) d = 0;
        long m = d / 60000L;
        if (m < 1) return t("刚刚");
        if (m < 60) return tf(I18n.t("%s 分钟前"), String.valueOf(m));
        long h = m / 60;
        if (h < 24) return tf(I18n.t("%s 小时前"), String.valueOf(h));
        long day = h / 24;
        if (day < 30) return tf(I18n.t("%s 天前"), String.valueOf(day));
        return tf(I18n.t("%s 个月前"), String.valueOf(day / 30));
    }

    private String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / 1048576.0);
    }

    private String timeText(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    private void copyText(String s, String toast) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("ik-backup", s));
            Tools.snackbar(this, toast, null, null);
        } catch (Throwable e) {
            Tools.snackbar(this, t("复制失败：") + e, null, null);
        }
    }
}
