package com.roomarchive.server;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 应用备份：把已装应用的 APK 拷到 Download/IK工具箱/应用备份 */
public class AppBackupActivity extends BaseActivity {

    private LinearLayout listBox;
    private TextView status, batchBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<ApplicationInfo> apps = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("应用备份"));
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(18), dp(24), dp(18), dp(24));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("应用备份"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        status = new TextView(this);
        status.setText(I18n.t("正在扫描已安装应用…"));
        status.setTextSize(12);
        status.setTextColor(Tools.subTextColor(this));
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(6), 0, dp(12));
        root.addView(status);

        batchBtn = new TextView(this);
        batchBtn.setText(I18n.t("一键备份全部用户应用"));
        batchBtn.setTextSize(14);
        batchBtn.setTextColor(0xFFFFFFFF);
        batchBtn.setGravity(Gravity.CENTER);
        batchBtn.setBackground(Tools.pillButton(this, 46, true));
        batchBtn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
        batchBtn.setOnClickListener(v -> batchBackup());
        root.addView(batchBtn);

        TextView restoreBtn = new TextView(this);
        restoreBtn.setText(I18n.t("从备份恢复（APK / 拆分 ZIP）"));
        restoreBtn.setTextSize(14);
        restoreBtn.setTextColor(Tools.textColor(this));
        restoreBtn.setGravity(Gravity.CENTER);
        restoreBtn.setBackground(Tools.liquidGlassCard(this, 46));
        restoreBtn.setClickable(true);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        rlp.topMargin = dp(8);
        restoreBtn.setOnClickListener(v -> showRestoreMenu());
        root.addView(restoreBtn, rlp);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        root.addView(listBox, lp);

        setContentView(sv);
        FileStore.ensurePermission(this);
        if ("1".equals(P0.stateGet(this, "应用备份", "batch_running", "0"))) {
            status.setText(I18n.t("上次批量备份未正常收尾；已保留完成的文件，可重新备份补齐缺失项"));
            P0.action(I18n.t("应用备份"), I18n.t("恢复"), I18n.t("发现未完成批量任务"));
            P0.statePut(this, I18n.t("应用备份"), "batch_running", "0");
        }
        loadApps();
    }

    private void loadApps() {
        new Thread(() -> {
            try {
                PackageManager pm = getPackageManager();
                List<ApplicationInfo> all = pm.getInstalledApplications(0);
                apps.clear();
                for (ApplicationInfo a : all) {
                    if ((a.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    if (a.sourceDir == null) continue;
                    apps.add(a);
                }
                Collections.sort(apps, (a, b) -> pm.getApplicationLabel(a).toString()
                        .compareToIgnoreCase(pm.getApplicationLabel(b).toString()));
            } catch (Throwable ignored) {}
            ui.post(() -> {
                status.setText(I18n.t("共 ") + apps.size() + I18n.t(" 个用户应用 · 备份到 Download/IK工具箱/应用备份"));
                listBox.removeAllViews();
                for (ApplicationInfo a : apps) listBox.addView(row(a));
            });
        }).start();
    }

    private LinearLayout row(final ApplicationInfo a) {
        PackageManager pm = getPackageManager();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(pm.getApplicationLabel(a));
        name.setTextSize(14);
        name.setTextColor(Tools.textColor(this));
        texts.addView(name);
        TextView meta = new TextView(this);
        String size = "?";
        try { size = String.format(Locale.US, "%.1f MB", new File(a.sourceDir).length() / 1024.0 / 1024.0); }
        catch (Throwable ignored) {}
        meta.setText(a.packageName + " · " + size);
        meta.setTextSize(10);
        meta.setTextColor(Tools.subTextColor(this));
        texts.addView(meta);
        row.addView(texts);

        TextView doBackup = new TextView(this);
        doBackup.setText(I18n.t("备份"));
        doBackup.setTextSize(12);
        doBackup.setTextColor(Tools.accentColor(this));
        doBackup.setPadding(dp(10), dp(6), dp(10), dp(6));
        doBackup.setOnClickListener(v -> backup(a));
        row.addView(doBackup);
        return row;
    }

    private void backup(ApplicationInfo a) {
        new Thread(() -> {
            String r = doCopy(a);
            P0.action(I18n.t("应用备份"), I18n.t("单个备份"), r);
            ui.post(() -> {
                Toast.makeText(this, r, Toast.LENGTH_SHORT).show();
                status.setText(I18n.t("最近：") + r);
            });
        }).start();
    }

    private void batchBackup() {
        long need = 0L;
        for (ApplicationInfo a : apps) {
            try { need += new File(a.sourceDir).length(); } catch (Throwable ignored) {}
        }
        long free = backupDir().getUsableSpace();
        String msg = I18n.t("将备份 ") + apps.size() + I18n.t(" 个用户应用，约 ")
                + String.format(Locale.US, "%.1f", need / 1024.0 / 1024.0) + " MB。\n"
                + I18n.t("目标空间剩余 ") + String.format(Locale.US, "%.1f", free / 1024.0 / 1024.0) + " MB。\n"
                + I18n.t("过程中请保持屏幕常亮，已存在的完整备份会自动跳过。");
        if (need > 0 && free > 0 && free < need) {
            msg += I18n.t("\n\n注意：剩余空间可能不够，失败项会记录下来，不会写坏已有文件。");
        }
        P0.confirm(this, I18n.t("开始批量备份"), msg, this::doBatchBackup);
    }

    private void doBatchBackup() {
        batchBtn.setEnabled(false);
        batchBtn.setText(I18n.t("备份中…"));
        P0.statePut(this, I18n.t("应用备份"), "batch_running", "1");
        P0.action(I18n.t("应用备份"), I18n.t("批量开始"), I18n.t("共 ") + apps.size() + I18n.t(" 个"));
        new Thread(() -> {
            int ok = 0, fail = 0;
            int total = apps.size();
            int index = 0;
            for (ApplicationInfo a : apps) {
                index++;
                final int fIndex = index, fTotal = total;
                ui.post(() -> status.setText(I18n.t("备份中 ") + fIndex + "/" + fTotal + I18n.t(" · 请勿锁屏")));
                String r = doCopy(a);
                if (r.startsWith("已备份")) ok++; else fail++;
                P0.action(I18n.t("应用备份"), I18n.t("批量项"), r);
            }
            final int fok = ok, ffail = fail;
            P0.statePut(this, I18n.t("应用备份"), "batch_running", "0");
            P0.action(I18n.t("应用备份"), I18n.t("批量完成"), I18n.t("成功 ") + fok + I18n.t("，失败 ") + ffail);
            ui.post(() -> {
                batchBtn.setEnabled(true);
                batchBtn.setText(I18n.t("一键备份全部用户应用"));
                status.setText(I18n.t("完成：成功 ") + fok + I18n.t(" 个，失败 ") + ffail + I18n.t(" 个"));
            });
        }).start();
    }

    private File backupDir() {
        File dir = new File(FileStore.outDir(this), I18n.t("应用备份"));
        dir.mkdirs();
        return dir;
    }

    private void showRestoreMenu() {
        File dir = backupDir();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".apk") || n.endsWith(".zip"));
        if (files == null || files.length == 0) {
            Toast.makeText(this, I18n.t("还没有备份文件；先点上方「一键备份全部用户应用」"), Toast.LENGTH_LONG).show();
            return;
        }
        java.util.Arrays.sort(files, (a, b) -> b.lastModified() < a.lastModified() ? -1 : 1);
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = files[i].getName();
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("选择要恢复的备份"))
                .setItems(names, (d, which) -> restore(files[which]))
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private void restore(final File file) {
        P0.confirm(this, I18n.t("恢复备份"), I18n.t("将覆盖安装 ") + file.getName()
                + I18n.t("。系统会把它当成一次普通安装；应用数据是否保留取决于系统与签名。"), () -> doRestore(file));
    }

    private void doRestore(final File file) {
        P0.action(I18n.t("应用备份"), I18n.t("恢复开始"), file.getName());
        new Thread(() -> {
            try {
                if (file.getName().toLowerCase(Locale.US).endsWith(".apk")) {
                    if (ShizukuManager.canSilentInstall()) {
                        String sr = ShizukuManager.installApk(this, file);
                        String msg = sr != null && sr.startsWith("成功")
                                ? I18n.t("已通过无线调试静默恢复：") + file.getName()
                                : I18n.t("无线调试恢复失败：") + sr;
                        P0.action(I18n.t("应用备份"), I18n.t("静默恢复"), msg);
                        ui.post(() -> status.setText(msg));
                        return;
                    }
                    Uri uri = IkFileProvider.uriFor(this, file);
                    if (uri == null) throw new IllegalStateException(I18n.t("无法读取备份文件"));
                    Intent it = new Intent(Intent.ACTION_VIEW);
                    it.setDataAndType(uri, "application/vnd.android.package-archive");
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(it);
                    P0.action(I18n.t("应用备份"), I18n.t("打开系统安装器"), file.getName());
                    ui.post(() -> status.setText(I18n.t("已打开系统安装器：") + file.getName()));
                } else {
                    restoreSplitZip(file);
                }
            } catch (Throwable t) {
                P0.fail(I18n.t("应用备份"), I18n.t("恢复"), t);
                ui.post(() -> Toast.makeText(this,
                        I18n.t("恢复失败：") + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()),
                        Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /** 拆分包备份：把 base.apk / split APK 写入 PackageInstaller 会话，保留完整拆分包结构。 */
    private void restoreSplitZip(File zip) throws Exception {
        File tmp = new File(getCacheDir(), "restore_" + System.currentTimeMillis());
        tmp.mkdirs();
        File base = null;
        List<File> apks = new ArrayList<>();
        try (ZipFile zf = new ZipFile(zip)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory() || !e.getName().toLowerCase(Locale.US).endsWith(".apk")) continue;
                String name = new File(e.getName()).getName();
                File out = new File(tmp, name);
                try (InputStream in = zf.getInputStream(e);
                     OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
                apks.add(out);
                if (name.equalsIgnoreCase("base.apk")) base = out;
            }
        }
        if (base == null || apks.isEmpty()) throw new IllegalStateException(I18n.t("ZIP 里没有 base.apk"));
        android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(base.getAbsolutePath(), 0);
        String pkg = pi == null ? null : pi.packageName;
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (pkg != null) params.setAppPackageName(pkg);
        int id = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(id);
        try {
            for (File apk : apks) {
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite(apk.getName(), 0, apk.length())) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    session.fsync(out);
                }
            }
            Intent result = new Intent(this, InstallResultReceiver.class)
                    .setAction("com.roomarchive.server.INSTALL_RESULT");
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(this, id, result, flags);
            session.commit(pending.getIntentSender());
        } finally {
            session.close();
        }
        ui.post(() -> status.setText(I18n.t("已提交系统安装器：") + zip.getName()));
    }

    private String doCopy(ApplicationInfo a) {
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("应用备份"));
            dir.mkdirs();
            String label;
            try { label = getPackageManager().getApplicationLabel(a).toString(); }
            catch (Throwable t) { label = a.packageName; }
            label = label.replaceAll("[\\/:*?\"<>|]", "_");
            String[] splits = a.splitSourceDirs;
            if (splits != null && splits.length > 0) {
                File target = new File(dir, label + "-" + a.packageName + "-split.zip");
                if (target.exists() && target.length() > 0) return I18n.t("已备份（已存在）") + target.getName();
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(target))) {
                    addZip(zos, "base.apk", a.sourceDir);
                    for (String sp : splits) if (sp != null) addZip(zos, new File(sp).getName(), sp);
                }
                return I18n.t("已备份（拆分包）") + target.getName();
            }
            File target = new File(dir, label + "-" + a.packageName + ".apk");
            long srcLen = new File(a.sourceDir).length();
            if (target.exists() && target.length() == srcLen && srcLen > 0) {
                return I18n.t("已备份（校验一致）") + target.getName();
            }
            File tmp = new File(dir, target.getName() + ".part");
            if (tmp.exists()) tmp.delete();
            try (FileInputStream in = new FileInputStream(a.sourceDir);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int n;
                long copied = 0;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); copied += n; }
                out.getFD().sync();
                if (srcLen > 0 && copied != srcLen) throw new Exception(I18n.t("写入不完整 ") + copied + "/" + srcLen);
            }
            if (target.exists()) target.delete();
            if (!tmp.renameTo(target)) throw new Exception(I18n.t("无法落盘"));
            String md5 = md5(target);
            return I18n.t("已备份 ") + target.getName() + " · MD5 " + md5;
        } catch (Throwable t) {
            return I18n.t("失败：") + t.getMessage();
        }
    }

    private String md5(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.substring(0, 8);
        } catch (Throwable t) {
            return "-";
        }
    }

    private void addZip(java.util.zip.ZipOutputStream zos, String name, String path) throws Exception {
        zos.putNextEntry(new java.util.zip.ZipEntry(name));
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        }
        zos.closeEntry();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
