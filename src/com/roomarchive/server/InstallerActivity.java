package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 内置安装器：
 * 1) Shizuku 静默安装（shell 身份 pm install，完全不弹系统界面）
 * 2) Root 静默安装（su -c pm install）
 * 3) 普通安装 + 自动点击安装确认（没 root 没 Shizuku 时的兜底）
 */
public class InstallerActivity extends BaseActivity {

    private LinearLayout listBox;
    private TextView status, log;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean destroyed = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("安装器"));
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("安装器"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(12);
        status.setLineSpacing(dp(4), 1f);
        status.setTextColor(Tools.subTextColor(this));
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(8), 0, dp(10));
        root.addView(status);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);

        Button refresh = pill(I18n.t("刷新 APK"), true);
        refresh.setOnClickListener(v -> refreshList());
        actions.addView(refresh);

        Button pick = pill(I18n.t("选文件"), false);
        pick.setOnClickListener(v -> pickFile());
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(42));
        pp.leftMargin = dp(8);
        pick.setLayoutParams(pp);
        actions.addView(pick);

        Button a11y = pill(I18n.t("自动确认"), false);
        a11y.setOnClickListener(v -> {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            Toast.makeText(this, I18n.t("在无障碍里找到「IK工具箱 · 无障碍总开关」开启一次"), Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(42));
        ap.leftMargin = dp(8);
        a11y.setLayoutParams(ap);
        actions.addView(a11y);
        root.addView(actions);

        status.post(this::refreshStatus);
        cleanImportedApks();

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lbp.topMargin = dp(12);
        listBox.setLayoutParams(lbp);
        root.addView(listBox);

        log = new TextView(this);
        log.setTextSize(12);
        log.setTextColor(Tools.subTextColor(this));
        log.setPadding(dp(10), dp(10), dp(10), dp(10));
        log.setTextIsSelectable(true);
        android.graphics.drawable.Drawable lg = Tools.liquidGlassCard(this, 12);
        log.setBackground(lg);
        LinearLayout.LayoutParams lgp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lgp.topMargin = dp(12);
        log.setLayoutParams(lgp);
        log.setText(I18n.t("日志：等待安装"));
        root.addView(log);

        setContentView(sv);
        refreshList();
        handleIncoming(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    /** 从系统「打开方式 / 分享」进来：取 URI，导入后直接走静默安装，不再弹方式选择。 */
    private void handleIncoming(Intent it) {
        if (it == null) return;
        String action = it.getAction();
        if (!Intent.ACTION_VIEW.equals(action) && !Intent.ACTION_SEND.equals(action)) return;
        Uri u = it.getData();
        if (u == null) u = it.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) return;
        String name = displayName(u);
        String low = name == null ? "" : name.toLowerCase(Locale.US);
        boolean apk = low.endsWith(".apk");
        if (!apk) {
            String mime = it.getType();
            apk = mime != null && mime.contains("android.package-archive");
        }
        if (!apk) {
            append(I18n.t("收到 ") + (name == null ? u.toString() : name) + I18n.t("：不是 APK，压缩包请先解压再装"));
            toastLong(I18n.t("只处理 .apk；7z / zip 先解压"));
            return;
        }
        append(I18n.t("外部打开：") + (name == null ? "APK" : name) + I18n.t("，准备静默安装"));
        DiagLog.mark(I18n.t("安装器"), I18n.t("外部打开"), String.valueOf(name));
        importUri(u, true);
    }

    private String displayName(Uri u) {
        try (android.database.Cursor c = getContentResolver().query(u,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Throwable ignored) {
        }
        String p = u.getLastPathSegment();
        return p == null ? null : p.substring(p.lastIndexOf('/') + 1);
    }

    /** 没有特权通道时按 Root → 普通安装逐级退，不静默失败 */
    private void autoSilentInstall(final File apk) {
        preflight(apk, () -> {
            if (ShizukuManager.canSilentInstall()) {
                append(I18n.t("检测到特权通道，直接静默安装"));
                silentByShizuku(apk);
                return;
            }
            if (hasRoot()) {
                append(I18n.t("检测到 Root，直接静默安装"));
                silentByRoot(apk);
                return;
            }
            append(I18n.t("没有特权通道也没有 Root，改走系统安装器（会弹安装界面）"));
            normalInstall(apk);
        });
    }

    private Button pill(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(primary ? Color.WHITE : Tools.accentColor(this));
        b.setBackground(primary ? Tools.pillButton(this, 42, true) : Tools.pillButton(this, 42, false));
        return b;
    }

    private void refreshStatus() {
        boolean shizuku = PrivChannel.authorized();
        boolean root = hasRoot();
        boolean auto = isInstallClickOn();
        status.setText(I18n.t("从下载页长按 APK → 打开方式 → IK工具箱，可直接静默安装。\n特权通道：") + (shizuku
                        ? PrivChannel.statusText(this)
                        : (PrivChannel.installed(this) ? I18n.t("已装未授权") : I18n.t("未安装（核心 / Shizuku 任一）")))
                + "　Root：" + (root ? I18n.t("可用") : I18n.t("无"))
                + I18n.t("\n自动确认点击：") + (auto ? "已开启" : "未开启")
                + I18n.t("\n静默安装需要特权通道或 Root 任一可用；都没有时用「普通安装」自动点掉确认框"));
        status.setTextColor(shizuku || root ? Tools.textColor(this) : Tools.subTextColor(this));
    }

    private boolean hasRoot() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            boolean exited = Proc.waitFor(p, 2000);
            if (!exited) return false;
            String line;
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()))) {
                line = r.readLine();
            }
            return line != null && line.contains("uid=0");
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private boolean isInstallClickOn() {
        try {
            String e = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return e != null && e.contains(getPackageName() + "/" + IkAccessibilityService.class.getName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void refreshList() {
        listBox.removeAllViews();
        List<File> apks = new ArrayList<>();
        File base = FileStore.outDir(this);
        collect(base, apks);
        collect(new File(base, I18n.t("下载")), apks);
        if (apks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(I18n.t("还没找到 APK。去「下载中心」下载，或用右上「选文件」挑一个。"));
            empty.setTextColor(Tools.subTextColor(this));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(20), 0, 0);
            listBox.addView(empty);
            return;
        }
        Collections.sort(apks, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : apks) listBox.addView(row(f));
        refreshStatus();
    }

    private void collect(File dir, List<File> out) {
        if (dir == null || !dir.isDirectory()) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".apk")) out.add(f);
        }
    }

    private View row(final File apk) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        android.graphics.drawable.Drawable bg = Tools.liquidGlassCard(this, 12);
        row.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(apk.getName());
        name.setTextSize(13);
        name.setTextColor(Tools.textColor(this));
        name.setSingleLine(true);
        texts.addView(name);

        TextView meta = new TextView(this);
        meta.setText(describe(apk));
        meta.setTextSize(11);
        meta.setTextColor(Tools.subTextColor(this));
        texts.addView(meta);
        row.addView(texts);

        Button install = new Button(this);
        install.setText(I18n.t("安装"));
        install.setTextSize(12);
        install.setOnClickListener(v -> chooseMethod(apk));
        row.addView(install);
        return row;
    }

    private String describe(File f) {
        String base = fmtSize(f.length());
        try {
            PackageManager pm = getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (info != null) {
                info.applicationInfo.sourceDir = f.getAbsolutePath();
                info.applicationInfo.publicSourceDir = f.getAbsolutePath();
                String label = pm.getApplicationLabel(info.applicationInfo).toString();
                return label + " · " + info.packageName + " · " + info.versionName
                        + " (" + info.versionCode + ") · " + base;
            }
        } catch (Throwable ignored) {
        }
        return base;
    }

    /**
     * 安装前验证：解析失败=下载不完整/不是 APK。
     * 这里只做“能不能装”的体检，不再把 APK 包名和 IK 本体绑定：
     * 外部导入的第三方 APK 也走完整安装流程。
     */
    private void preflight(final File apk, final Runnable onOk) {
        if (apk == null || !apk.isFile() || apk.length() < 4096) {
            append(I18n.t("失败：安装包不存在或过小（可能没下载完）"));
            toastLong(I18n.t("安装包不完整，请重新下载"));
            return;
        }
        android.content.pm.PackageInfo pi = getPackageManager()
                .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (pi == null) {
            append(I18n.t("失败：无法解析安装包 ") + apk.getName() + "（" + apk.length() + I18n.t(" 字节）"));
            toastLong(I18n.t("安装包损坏或不是 APK，请重新下载"));
            return;
        }
        // 空间预检：安装过程需要解压与 dex2oat，按包体 1.5 倍预留，不够就直接说清楚
        try {
            long need = (long) (apk.length() * 1.5);
            android.os.StatFs stat = new android.os.StatFs(apk.getParentFile().getAbsolutePath());
            long free = stat.getAvailableBytes();
            if (free < need) {
                append(I18n.t("失败：存储空间不足，需要约 ") + (need / 1048576) + I18n.t(" MB，可用 ")
                        + (free / 1048576) + " MB");
                toastLong(I18n.t("存储空间不足，清理后再装（安装包 ") + (apk.length() / 1048576) + I18n.t(" MB，建议留 1.5 倍空间）"));
                return;
            }
        } catch (Throwable ignored) {
        }
        boolean self = getPackageName().equals(pi.packageName);
        int installed = -1;
        try { installed = getPackageManager().getPackageInfo(pi.packageName, 0).versionCode; }
        catch (Throwable ignored) {}
        append(I18n.t("校验通过：") + pi.packageName + I18n.t(" 目标 ") + pi.versionCode
                + (installed > 0 ? I18n.t(" / 已装 ") + installed : I18n.t(" / 未安装"))
                + " · " + (self ? I18n.t("IK 本体") : I18n.t("第三方应用")));

        if (self && installed > pi.versionCode) {
            append(I18n.t("注意：这是降级安装，Android 默认拒绝覆盖（Failure [null] 多为此原因）"));
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("降级安装"))
                    .setMessage(I18n.t("已装 ") + installed + I18n.t("，要装的是 ") + pi.versionCode
                            + I18n.t("。系统默认不允许低版本覆盖。\n有 Root/无线调试时可尝试强制覆盖；否则先卸载再装。"))
                    .setPositiveButton(I18n.t("仍尝试覆盖"), (d, w) -> onOk.run())
                    .setNeutralButton(I18n.t("卸载后安装"), (d, w) -> uninstallPackage(pi.packageName))
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
            return;
        }

        if (!self && installed > 0) {
            // 第三方 APK 与已装应用同包名：签名相同可覆盖，签名不同系统会拒绝。
            // 这不是 IK 的包名校验，必须让用户自己决定继续还是卸载旧版。
            append(I18n.t("提示：第三方 APK 与已装应用同包名（已装 v") + installed + I18n.t("），签名不同会被系统拒绝"));
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("第三方应用同包名"))
                    .setMessage(I18n.t("要装的是第三方 APK：") + pi.packageName + "\n"
                            + I18n.t("手机里已经有同包名应用 v") + installed + "。\n\n"
                            + I18n.t("签名相同可以直接覆盖；签名不同系统会报“包名/签名冲突”，")
                            + I18n.t("需要先卸载旧版。这里不会按 IK 本体包名拦截。"))
                    .setPositiveButton(I18n.t("继续安装"), (d, w) -> onOk.run())
                    .setNeutralButton(I18n.t("卸载旧版"), (d, w) -> uninstallPackage(pi.packageName))
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
            return;
        }

        onOk.run();
    }

    private void uninstallPackage(String pkg) {
        Safety.confirm(this, I18n.t("卸载旧版"),
                I18n.t("将打开系统卸载页处理 ") + pkg + I18n.t("。\n\n卸载会清除该应用数据，确认继续？"),
                () -> {
                    try {
                        DiagLog.mark(I18n.t("安装器"), I18n.t("卸载旧版"), pkg);
                        startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
                    } catch (Throwable t) {
                        DiagLog.e(I18n.t("安装器"), I18n.t("卸载跳转失败"), t);
                        toastLong(I18n.t("请到系统设置 → 应用管理里卸载 ") + pkg);
                    }
                });
    }

    private void toastLong(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    /** 把 pm/系统安装器的原始错误翻译成能直接照做的提示。 */
    private String friendlyInstallError(String raw) {
        String r = raw == null ? I18n.t("安装失败") : raw.trim();
        String low = r.toLowerCase(Locale.US);
        if (low.contains("update_incompatible") || low.contains("signatures")
                || low.contains("signature") || r.contains("签名") || r.contains(I18n.t("包名"))) {
            return r + I18n.t("\n\n这通常是“同包名但签名不同”（不是 IK 拦截第三方）：")
                    + I18n.t("先卸载手机里已有的同包名应用，再安装这个 APK。");
        }
        if (low.contains("version downgrade") || r.contains("降级")) {
            return r + I18n.t("\n\n这是降级安装：先卸载已装高版本，或用 Root/无线调试强制覆盖。");
        }
        if (low.contains("insufficient_storage") || r.contains("空间不足")) {
            return r + I18n.t("\n\n手机存储空间不足，清理后再装。");
        }
        if (low.contains("older_sdk") || low.contains("failed_older")) {
            return r + I18n.t("\n\n这个 APK 要求更高的 Android 系统版本，当前手机版本过低。");
        }
        if (low.contains("no_matching_abis") || low.contains("abis")) {
            return r + I18n.t("\n\n这个 APK 的 CPU 架构与手机不匹配，请下载对应架构版本。");
        }
        if (low.contains("user_restricted") || low.contains("blocked")) {
            return r + I18n.t("\n\n系统限制了当前安装方式：请在系统设置允许本应用安装未知应用，或改用系统安装器。");
        }
        return r;
    }

    private void chooseMethod(final File apk) {
        DiagLog.mark(I18n.t("安装器"), I18n.t("选择安装"), apk == null ? "null" : apk.getName());
        if (apk != null) P0.statePut(this, I18n.t("安装器"), "last_apk", apk.getAbsolutePath());
        preflight(apk, () -> chooseMethodConfirmed(apk));
    }

    private void chooseMethodConfirmed(final File apk) {
        // 无线调试已授权时不再弹选择框，直接走 Shizuku 静默安装
        if (ShizukuManager.canSilentInstall()) {
            silentByShizuku(apk);
            return;
        }
        String[] items = new String[]{
                I18n.t("静默安装（无线调试 / Shizuku）"), I18n.t("静默安装（Root）"), I18n.t("普通安装 + 自动确认")
        };
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("安装 ") + apk.getName())
                .setItems(items, (d, which) -> {
                    if (which == 0) silentByShizuku(apk);
                    else if (which == 1) silentByRoot(apk);
                    else normalInstall(apk);
                })
                .show();
    }

    private void silentByShizuku(final File apk) {
        if (!ShizukuManager.isConnected() || !ShizukuManager.isAuthorized()) {
            DiagLog.mark(I18n.t("安装器"), I18n.t("Shizuku 被拒"), I18n.t("通道未连接或未授权"));
            append(I18n.t("Shizuku 没连上，去「无线调试」页连一下，或先在 Shizuku App 授权"));
            ShizukuManager.requestPermission(this);
            refreshStatus();
            return;
        }
        append(I18n.t("Shizuku 静默安装：") + apk.getName());
        DiagLog.mark(I18n.t("安装器"), I18n.t("Shizuku 静默安装"), apk.getName());
        new Thread(() -> {
            String out = ShizukuManager.installApk(this, apk);
            final String r = out == null ? I18n.t("Shizuku 未连接") : friendlyInstallError(out);
            ui.post(() -> {
                append(r);
                DiagLog.mark(I18n.t("安装器"), I18n.t("Shizuku 结果"), r.startsWith("成功") || r.contains("Success") ? "成功" : "失败");
                if (r.startsWith("成功") || r.contains("Success")) {
                    P0.statePut(this, I18n.t("安装器"), "last_result", I18n.t("成功 ") + apk.getName());
                    cleanupImported(apk);
                    Toast.makeText(this, I18n.t("安装完成"), Toast.LENGTH_SHORT).show();
                    refreshList();
                } else {
                    P0.statePut(this, I18n.t("安装器"), "last_result", I18n.t("失败 ") + apk.getName());
                    Toast.makeText(this, I18n.t("静默安装失败，可改用系统安装器"), Toast.LENGTH_LONG).show();
                    new AlertDialog.Builder(this)
                            .setTitle(I18n.t("静默安装失败"))
                            .setMessage(r + I18n.t("\n\n是否改用系统安装器手动完成？"))
                            .setPositiveButton(I18n.t("改用系统安装器"), (d, w) -> normalInstall(apk))
                            .setNegativeButton(I18n.t("取消"), null)
                            .show();
                }
            });
        }).start();
    }

    private void silentByRoot(final File apk) {
        if (!hasRoot()) {
            append(I18n.t("这台机子没有 root（su 不可用），用不了 root 静默安装"));
            return;
        }
        append(I18n.t("Root 静默安装：") + apk.getName());
        DiagLog.mark(I18n.t("安装器"), I18n.t("Root 静默安装"), apk.getName());
        new Thread(() -> {
            String r;
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c",
                        "pm install -r -d -t " + shellQuote(apk.getAbsolutePath())});
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
                int code = p.waitFor();
                r = "exit " + code + "\n" + sb.toString().trim();
            } catch (Throwable t) {
                r = I18n.t("Root 执行失败：") + t.getMessage();
            }
            final String out = friendlyInstallError(r);
            ui.post(() -> {
                append(out);
                DiagLog.mark(I18n.t("安装器"), I18n.t("Root 结果"), out.contains("Success") || out.contains("成功") ? "成功" : "失败");
                if (out.contains("Success") || out.contains("成功")) {
                    cleanupImported(apk);
                    Toast.makeText(this, I18n.t("安装完成"), Toast.LENGTH_SHORT).show();
                    refreshList();
                }
            });
        }).start();
    }

    private void normalInstall(final File apk) {
        try {
            if (!Safety.canInstallPackages(this)) {
                append(I18n.t("系统未允许 IK 安装未知应用，先开启「安装未知应用」权限再装。"));
                DiagLog.mark(I18n.t("安装器"), I18n.t("普通安装"), I18n.t("缺少未知来源权限"));
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("需要安装权限"))
                        .setMessage(I18n.t("Android 8 及以上需要单独允许本应用安装 APK。\n\n")
                                + I18n.t("点「去开启」后，在系统页面允许「IK工具箱」，返回再点安装。"))
                        .setPositiveButton(I18n.t("去开启"), (d, w) -> Safety.openInstallPermission(this))
                        .setNegativeButton(I18n.t("取消"), null)
                        .show();
                return;
            }
            Uri uri = IkFileProvider.uriFor(this, apk);
            if (uri == null) {
                append(I18n.t("生成安装地址失败"));
                DiagLog.mark(I18n.t("安装器"), I18n.t("普通安装"), I18n.t("URI 生成失败"));
                return;
            }
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            DiagLog.mark(I18n.t("安装器"), I18n.t("普通安装"), I18n.t("交给系统 ") + apk.getName());
            startActivity(it);
            append(I18n.t("已交给系统安装器；若没开「自动确认点击」，需要手动点安装。"));
        } catch (Throwable t) {
            DiagLog.e(I18n.t("安装器"), I18n.t("普通安装失败"), t);
            append(I18n.t("普通安装失败：") + friendlyInstallError(t.getMessage()));
        }
    }

    private String describeApk(File f) {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageArchiveInfo(f.getAbsolutePath(), android.content.pm.PackageManager.GET_SIGNATURES);
            if (pi == null) return I18n.t("APK 解析失败：可能不是有效安装包");
            StringBuilder sb = new StringBuilder();
            sb.append("APK：").append(pi.packageName)
                    .append("  v").append(pi.versionName)
                    .append(" (").append(pi.versionCode).append(")\n");
            sb.append(I18n.t("大小：")).append(String.format(java.util.Locale.US, "%.1f MB",
                    f.length() / 1024.0 / 1024.0)).append("\n");
            if (pi.signatures != null && pi.signatures.length > 0) {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                byte[] d = md.digest(pi.signatures[0].toByteArray());
                StringBuilder hex = new StringBuilder();
                for (byte b : d) hex.append(String.format("%02x", b));
                sb.append(I18n.t("签名 SHA-256：")).append(hex);
            }
            return sb.toString();
        } catch (Throwable t) {
            return I18n.t("APK 信息读取失败：") + t.getMessage();
        }
    }

    private void pickFile() {
        // 很多文件管理器会把 .apk 报成 application/octet-stream，只筛 APK MIME 会看不到文件。
        // 用 */* + EXTRA_MIME_TYPES，再补一个 ACTION_GET_CONTENT 兜底。
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("*/*");
        it.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.android.package-archive", "application/octet-stream", "*/*"
        });
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(it, 9001);
        } catch (Throwable first) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("*/*");
                fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(fallback, 9002);
            } catch (Throwable t) {
                Toast.makeText(this, I18n.t("打不开文件选择器：") + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if ((req != 9001 && req != 9002) || res != RESULT_OK || data == null || data.getData() == null) return;
        importUri(data.getData(), false);
    }

    /** 把外部 URI 复制成本地 APK，再交给安装流程；autoSilent=true 表示直接静默装 */
    private void importUri(final Uri u, final boolean autoSilent) {
        // 复制 APK 可能几百 MB，放主线程会直接 ANR
        new Thread(() -> {
            File tmp = null;
            try {
                tmp = new File(getCacheDir(), "外部导入_" + System.currentTimeMillis() + ".apk");
                try (java.io.InputStream in = getContentResolver().openInputStream(u);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                    if (in == null) throw new java.io.IOException(I18n.t("无法读取所选文件"));
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (tmp.length() < 4096) throw new java.io.IOException(I18n.t("所选文件不是有效的 APK（内容为空）"));
                try (java.io.FileInputStream in = new java.io.FileInputStream(tmp)) {
                    int p = in.read(), k = in.read();
                    if (p != 'P' || k != 'K') throw new java.io.IOException(I18n.t("所选文件不是 APK（缺少 ZIP 头）"));
                }
                final File done = tmp;
                final String info = describeApk(done);
                ui.post(() -> {
                    if (destroyed) return;
                    append(I18n.t("已导入：") + info);
                    if (autoSilent) autoSilentInstall(done);
                    else chooseMethod(done);
                    refreshList();
                });
            } catch (Throwable t) {
                if (tmp != null) {
                    try { tmp.delete(); } catch (Throwable ignored) {}
                }
                ui.post(() -> append(I18n.t("导入失败：") + t.getMessage()
                        + I18n.t("；请确认选的是 .apk 文件，而不是压缩包或改名文件")));
            }
        }, "apk-import").start();
    }

    /** 外部打开进来的临时包，装完就删，别在缓存里越堆越多 */
    private void cleanupImported(File f) {
        try {
            if (f != null && f.getName().startsWith("外部导入_") && f.getParentFile() != null
                    && f.getParentFile().getAbsolutePath().equals(getCacheDir().getAbsolutePath())) {
                if (f.delete()) DiagLog.mark(I18n.t("安装器"), I18n.t("清理临时包"), f.getName());
            }
        } catch (Throwable ignored) {
        }
    }

    private void cleanImportedApks() {
        try {
            File dir = getCacheDir();
            File[] fs = dir.listFiles();
            if (fs == null) return;
            for (File f : fs) {
                if (f.isFile() && f.getName().startsWith("外部导入_") && f.getName().endsWith(".apk")) {
                    try { f.delete(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void append(String s) {
        if (destroyed || log == null) return;
        log.setText(I18n.t("日志：\n") + s);
    }

    private String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
    /** 单引号包裹并转义，避免文件名里的引号/分号注入 root shell */
    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

}
