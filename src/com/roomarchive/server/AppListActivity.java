package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 应用管理：提取 APK / 查看信息 / 停用 / 卸载 */
public class AppListActivity extends BaseActivity {

    private PackageManager pm;
    private LinearLayout listBox;
    private EditText searchInput;
    private final List<AppEntry> allApps = new ArrayList<>();

    private static class AppEntry {
        ApplicationInfo info;
        String label;
        String pkg;
        String version;
        Drawable icon;
        long size;
        long installTime;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pm = getPackageManager();
        // Shizuku 授权结果监听：授权成功后自动重试等待中的操作
        rikka.shizuku.Shizuku.addRequestPermissionResultListener(
                new rikka.shizuku.Shizuku.OnRequestPermissionResultListener() {
                    @Override
                    public void onRequestPermissionResult(int requestCode, int grantResult) {
                        if (requestCode == ShizukuManager.REQ_PERMISSION
                                && grantResult == PackageManager.PERMISSION_GRANTED) {
                            final Runnable r = pendingAction;
                            pendingAction = null;
                            if (r != null) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        r.run();
                                    }
                                });
                            }
                        }
                    }
                });
        buildUi();
        loadApps("");
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(18));
        scroll.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t(getApplicationContext(), "应用管理"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView tip = new TextView(this);
        tip.setText(I18n.t(getApplicationContext(), "点击应用可选择：提取安装包 / 查看信息 / 停用 / 卸载\nShizuku 强制操作：静默停用/卸载（配合无线调试激活，免 root）\n提取的 APK 自动保存到工具箱目录，可在「我的文件」查看分享"));
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setGravity(Gravity.CENTER);
        root.addView(tip);
        root.addView(spacer(10));

        searchInput = new EditText(this);
        searchInput.setHint(I18n.t(getApplicationContext(), "搜索应用…"));
        searchInput.setTextColor(Tools.textColor(this));
        searchInput.setSingleLine(true);
        searchInput.setTextSize(14);
        android.graphics.drawable.GradientDrawable sBg = new android.graphics.drawable.GradientDrawable();
        sBg.setColor(Tools.cardColor(this));
        sBg.setCornerRadius(Tools.dp(this, 12));
        sBg.setStroke(Tools.dp(this, 1),
                Tools.isDark(this) ? 0xFF2A3040 : 0xFFE4E8EE);
        searchInput.setBackground(sBg);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                loadApps(s.toString());
            }
        });
        root.addView(searchInput);
        final TextView sortChip = new TextView(this);
        sortChip.setTextSize(12);
        sortChip.setTextColor(Tools.accentColor(this));
        sortChip.setPadding(0, dp(8), 0, dp(2));
        final String[] sortNames = {I18n.t(getApplicationContext(), "排序：名称"), I18n.t(getApplicationContext(), "排序：体积从大到小"), I18n.t(getApplicationContext(), "排序：最近安装")};
        sortChip.setText(sortNames[sortMode]);
        sortChip.setOnClickListener(v -> {
            sortMode = (sortMode + 1) % 3;
            sortChip.setText(sortNames[sortMode]);
            loadApps(searchInput.getText().toString());
        });
        root.addView(sortChip);
        root.addView(spacer(10));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        setContentView(scroll);
    }

    private int sortMode = 0;

    private void loadApps(String keyword) {
        listBox.removeAllViews();
        allApps.clear();
        try {
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : apps) {
                AppEntry e = new AppEntry();
                e.info = ai;
                e.pkg = ai.packageName;
                try {
                    e.label = pm.getApplicationLabel(ai).toString();
                } catch (Exception ex) {
                    e.label = e.pkg;
                }
                try {
                    PackageInfo pi = pm.getPackageInfo(e.pkg, 0);
                    e.version = pi.versionName == null ? "" : pi.versionName;
                } catch (Exception ex) {
                    e.version = "";
                }
                try {
                    e.icon = pm.getApplicationIcon(ai);
                } catch (Exception ex) {
                    e.icon = null;
                }
                try { e.size = new java.io.File(ai.sourceDir).length(); } catch (Throwable t) { e.size = 0; }
                try { e.installTime = pm.getPackageInfo(e.pkg, 0).firstInstallTime; } catch (Throwable t) { e.installTime = 0; }
                allApps.add(e);
            }
            Collections.sort(allApps, new Comparator<AppEntry>() {
                @Override
                public int compare(AppEntry a, AppEntry b) {
                    if (sortMode == 1) return Long.compare(b.size, a.size);
                    if (sortMode == 2) return Long.compare(b.installTime, a.installTime);
                    return a.label.compareToIgnoreCase(b.label);
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "读取应用列表失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.US);
        int shown = 0;
        for (AppEntry e : allApps) {
            if (!kw.isEmpty()
                    && !e.label.toLowerCase(Locale.US).contains(kw)
                    && !e.pkg.toLowerCase(Locale.US).contains(kw)) {
                continue;
            }
            listBox.addView(appRow(e));
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(I18n.t(getApplicationContext(), "没有匹配的应用"));
            empty.setTextColor(Color.rgb(150, 156, 166));
            empty.setGravity(Gravity.CENTER);
            listBox.addView(empty);
        }
    }

    private View appRow(final AppEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.rgb(228, 232, 238));
        row.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);

        ImageView icon = new ImageView(this);
        if (e.icon != null) {
            try {
                Bitmap bm = ((BitmapDrawable) e.icon).getBitmap();
                if (bm != null) {
                    icon.setImageBitmap(Bitmap.createScaledBitmap(bm, dp(44), dp(44), true));
                }
            } catch (Exception ignored) {
            }
        }
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        row.addView(icon);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(e.label);
        name.setTextSize(15);
        name.setTextColor(Color.rgb(30, 38, 52));
        name.setSingleLine(true);
        texts.addView(name);
        TextView meta = new TextView(this);
        meta.setText(e.pkg + "  v" + e.version);
        meta.setTextSize(11);
        meta.setTextColor(Color.rgb(140, 148, 158));
        meta.setSingleLine(true);
        texts.addView(meta);
        row.addView(texts);

        Button more = new Button(this);
        more.setText("···");
        more.setTextSize(14);
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showActions(e);
            }
        });
        row.addView(more);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showActions(e);
            }
        });
        return row;
    }

    private void showActions(final AppEntry e) {
        String[] actions = {I18n.t(getApplicationContext(), "查看信息"), I18n.t(getApplicationContext(), "提取安装包 (APK)"), I18n.t(getApplicationContext(), "停用（跳系统详情）"), I18n.t(getApplicationContext(), "卸载（系统确认）"), I18n.t(getApplicationContext(), "Shizuku 强制操作")};
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(e.label);
        b.setItems(actions, new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface d, int which) {
                switch (which) {
                    case 0: showInfo(e); break;
                    case 1: extractApk(e); break;
                    case 2: disableApp(e); break;
                    case 3: uninstallApp(e); break;
                    case 4: showShizukuMenu(e); break;
                }
            }
        });
        b.show();
    }

    /** Shizuku 高级操作：静默停用/启用/卸载（需 Shizuku，配合无线调试激活，免 root） */
    private void showShizukuMenu(final AppEntry e) {
        String[] items = {I18n.t(getApplicationContext(), "强制停用（静默，可恢复）"),
                I18n.t(getApplicationContext(), "恢复启用"),
                I18n.t(getApplicationContext(), "强制卸载（含数据）"),
                I18n.t(getApplicationContext(), "静默卸载（保留数据）")};
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(I18n.t(getApplicationContext(), "Shizuku 强制操作 · ") + e.label);
        b.setItems(items, new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface d, int which) {
                final Runnable act;
                switch (which) {
                    case 0: act = new Runnable() { public void run() { runPm(e, "disable", new Runnable() { public void run() { Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "已强制停用 ") + e.label, Toast.LENGTH_LONG).show(); } }); } }; break;
                    case 1: act = new Runnable() { public void run() { runPm(e, "enable", new Runnable() { public void run() { Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "已恢复启用 ") + e.label, Toast.LENGTH_LONG).show(); } }); } }; break;
                    case 2: act = new Runnable() { public void run() { runPm(e, "uninstall", new Runnable() { public void run() { Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "已强制卸载 ") + e.label, Toast.LENGTH_LONG).show(); } }); } }; break;
                    default: act = new Runnable() { public void run() { runPm(e, "uninstallUser", new Runnable() { public void run() { Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "已静默卸载（保留数据）") + e.label, Toast.LENGTH_LONG).show(); } }); } }; break;
                }
                ensureShizuku(act);
            }
        });
        b.show();
    }

    private Runnable pendingAction;  // 等待 Shizuku 授权后自动重试的操作

    private final android.os.Handler retryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable retryTask;      // 自动重试连接的轮询任务

    private void startShizukuRetry(final Runnable action) {
        stopShizukuRetry();
        retryTask = new Runnable() {
            int tries = 0;
            @Override
            public void run() {
                tries++;
                if (isFinishing() || isDestroyed() || tries > 80) return;  // 最多约 2 分钟
                if (ShizukuManager.isConnected()) {
                    stopShizukuRetry();
                    if (!ShizukuManager.isAuthorized()) {
                        pendingAction = action;
                        Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "已连接 Shizuku，请在授权弹窗中点击「允许」"), Toast.LENGTH_LONG).show();
                        ShizukuManager.requestPermission(AppListActivity.this);
                    } else {
                        action.run();
                    }
                    return;
                }
                retryHandler.postDelayed(this, 1500);
            }
        };
        retryHandler.post(retryTask);
    }

    private void stopShizukuRetry() {
        if (retryTask != null) {
            retryHandler.removeCallbacks(retryTask);
            retryTask = null;
        }
    }

    @Override
    protected void onDestroy() {
        stopShizukuRetry();
        super.onDestroy();
    }

    /** 检查 Shizuku 状态并引导，就绪后执行操作 */
    private void ensureShizuku(final Runnable action) {
        if (!PrivChannel.installed(this)) {
            AlertDialog.Builder b = new AlertDialog.Builder(this);
            b.setTitle(I18n.t(getApplicationContext(), "需要特权通道"));
            b.setMessage(I18n.t(getApplicationContext(), "强制停用/卸载需要特权通道：官方 Shizuku 或 IK 内置核心，任一即可，功能完全通用。\n\n两条路都免 root，用「无线调试」激活一次即可。"));
            b.setPositiveButton(I18n.t(getApplicationContext(), "选择通道"), new android.content.DialogInterface.OnClickListener() {
                @Override
                public void onClick(android.content.DialogInterface d, int w) {
                    PrivChannel.openPicker(AppListActivity.this);
                }
            });
            b.setNegativeButton(I18n.t(getApplicationContext(), "取消"), null);
            b.show();
            return;
        }
        if (!ShizukuManager.isConnected()) {
            AlertDialog.Builder b = new AlertDialog.Builder(this);
            b.setTitle(I18n.t(getApplicationContext(), "特权通道未运行"));
            b.setMessage(I18n.t(getApplicationContext(), "通道已安装但未启动（官方 Shizuku 或内置核心都算）。\n\n打开对应 App：\n· 有 root：直接「通过 root 启动」\n· 无 root（Android 11+）：「通过无线调试启动」，按提示输入配对码\n\n本页会自动检测连接，连上后自动弹出授权框，无需回来再点。"));
            b.setPositiveButton(I18n.t(getApplicationContext(), "选择通道"), new android.content.DialogInterface.OnClickListener() {
                @Override
                public void onClick(android.content.DialogInterface d, int w) {
                    PrivChannel.openPicker(AppListActivity.this);
                    startShizukuRetry(action);
                }
            });
            b.setNegativeButton(I18n.t(getApplicationContext(), "取消"), new android.content.DialogInterface.OnClickListener() {
                @Override
                public void onClick(android.content.DialogInterface d, int w) {
                    // 即使取消也后台继续检测，方便用户去 Shizuku 重启后自动衔接
                    startShizukuRetry(action);
                }
            });
            b.show();
            return;
        }
        if (!ShizukuManager.isAuthorized()) {
            pendingAction = action;
            Toast.makeText(this, I18n.t(getApplicationContext(), "请在特权授权弹窗中点击「允许」，授权后会自动执行"), Toast.LENGTH_LONG).show();
            ShizukuManager.requestPermission(this);
            return;
        }
        action.run();
    }

    /** 在子线程执行 pm 操作，结果回主线程提示 */
    private void runPm(final AppEntry e, final String op, final Runnable success) {
        if (e == null || e.pkg == null) return;
        Toast.makeText(this, I18n.t(getApplicationContext(), "正在执行…"), Toast.LENGTH_SHORT).show();
        final String[] result = {null};
        new Thread(new Runnable() {
            @Override
            public void run() {
                switch (op) {
                    case "disable": result[0] = ShizukuManager.disableApp(AppListActivity.this, e.pkg); break;
                    case "enable": result[0] = ShizukuManager.enableApp(AppListActivity.this, e.pkg); break;
                    case "uninstall": result[0] = ShizukuManager.uninstallApp(AppListActivity.this, e.pkg); break;
                    case "uninstallUser": result[0] = ShizukuManager.uninstallUserApp(AppListActivity.this, e.pkg); break;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        String r = result[0];
                        if (r != null && r.startsWith("失败") || r != null && r.contains("异常") || r != null && r.contains("拒绝")) {
                            Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "失败：") + r, Toast.LENGTH_LONG).show();
                        } else if (r != null) {
                            if (success != null) success.run();
                            else Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "成功：") + r, Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "Shizuku 未连接，请先激活"), Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    /** 查看信息：包名/版本/大小/时间/SDK/权限数等 */
    private void showInfo(AppEntry e) {
        try {
            PackageInfo pi = pm.getPackageInfo(e.pkg, PackageManager.GET_PERMISSIONS);
            long size = new File(e.info.sourceDir).length();
            int permCount = pi.requestedPermissions == null ? 0 : pi.requestedPermissions.length;
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
            String isSys = (e.info.flags & ApplicationInfo.FLAG_SYSTEM) != 0 ? I18n.t(getApplicationContext(), "是（系统应用）") : I18n.t(getApplicationContext(), "否");
            StringBuilder sb = new StringBuilder();
            sb.append(I18n.t(getApplicationContext(), "名称：")).append(e.label).append("\n");
            sb.append(I18n.t(getApplicationContext(), "包名：")).append(e.pkg).append("\n");
            sb.append(I18n.t(getApplicationContext(), "版本名：")).append(e.version).append("\n");
            sb.append(I18n.t(getApplicationContext(), "版本号：")).append(pi.versionCode).append("\n");
            sb.append(I18n.t(getApplicationContext(), "目标 SDK：")).append(pi.applicationInfo.targetSdkVersion).append("\n");
            sb.append(I18n.t(getApplicationContext(), "系统应用：")).append(isSys).append("\n");
            sb.append(I18n.t(getApplicationContext(), "占用大小：")).append(fmtSize(size)).append("\n");
            sb.append(I18n.t(getApplicationContext(), "安装时间：")).append(fmt.format(new Date(pi.firstInstallTime))).append("\n");
            sb.append(I18n.t(getApplicationContext(), "更新时间：")).append(fmt.format(new Date(pi.lastUpdateTime))).append("\n");
            sb.append(I18n.t(getApplicationContext(), "申请权限：")).append(permCount).append(I18n.t(getApplicationContext(), " 项\n"));
            sb.append(I18n.t(getApplicationContext(), "APK 路径：")).append(e.info.sourceDir);
            AlertDialog.Builder b = new AlertDialog.Builder(this);
            b.setTitle(I18n.t(getApplicationContext(), "应用信息"));
            b.setMessage(sb.toString());
            b.setPositiveButton(I18n.t(getApplicationContext(), "知道了"), null);
            b.show();
        } catch (Exception ex) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "读取信息失败：") + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 提取 APK 到工具箱目录 */
    /**
     * 提取安装包。
     * 5.5.145 修三个真问题：
     * 1) 拆分包（App Bundle）原来只复制 base.apk，装到别的手机上必然失败——现在 base + 所有 split 打成 zip；
     * 2) 文件名不截断，长应用名加版本号会超 255 字节，直接 FileNotFoundException；
     * 3) 直接写目标文件，中途失败留半截"成品"——现在先写 .part，校验字节数再改名。
     */
    private void extractApk(final AppEntry e) {
        final Toast wait = Toast.makeText(this, I18n.t(getApplicationContext(), "正在提取安装包…"), Toast.LENGTH_LONG);
        wait.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder msg = new StringBuilder();
                try {
                    final String[] splits = e.info.splitSourceDirs;
                    final boolean multi = splits != null && splits.length > 0;
                    File dir = new File(FileStore.outDir(AppListActivity.this), "提取APK");
                    if (!dir.exists() && !dir.mkdirs()) throw new Exception(I18n.t(getApplicationContext(), "无法创建目录 ") + dir.getAbsolutePath());
                    String safe = e.label == null ? e.pkg : e.label.replaceAll("[\\\\/:*?\"<>|\\s]", "_");
                    if (safe.length() > 40) safe = safe.substring(0, 40);
                    String ver = e.version == null ? "" : e.version.replaceAll("[\\\\/:*?\"<>|\\s]", "_");
                    if (ver.length() > 16) ver = ver.substring(0, 16);
                    String baseName = safe + (ver.isEmpty() ? "" : "_v" + ver);
                    final java.util.List<File> parts = new ArrayList<File>();
                    final File dst;
                    if (multi) {
                        dst = new File(dir, baseName + "_拆分" + (splits.length + 1) + "件.zip");
                        File tmp = new File(dir, dst.getName() + ".part");
                        java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(
                                new java.io.BufferedOutputStream(new FileOutputStream(tmp), 65536));
                        try {
                            addZipEntry(zos, "base.apk", new File(e.info.sourceDir));
                            for (String sp : splits) {
                                if (sp == null) continue;
                                addZipEntry(zos, "split_" + new File(sp).getName(), new File(sp));
                            }
                            zos.finish();
                        } finally {
                            try { zos.close(); } catch (Throwable ignored) {}
                        }
                        if (tmp.length() <= 0) throw new Exception(I18n.t(getApplicationContext(), "打包结果为空"));
                        if (dst.exists()) dst.delete();
                        if (!tmp.renameTo(dst)) throw new Exception(I18n.t(getApplicationContext(), "无法落盘 ") + dst.getName());
                        msg.append(I18n.t(getApplicationContext(), "类型：拆分包（App Bundle）\n分片：")).append(splits.length + 1).append(I18n.t(getApplicationContext(), " 个\n"));
                    } else {
                        dst = new File(dir, baseName + ".apk");
                        File src = new File(e.info.sourceDir);
                        long total = src.length();
                        if (total <= 0) throw new Exception(I18n.t(getApplicationContext(), "源文件为空：") + src.getAbsolutePath());
                        File tmp = new File(dir, dst.getName() + ".part");
                        FileInputStream is = new FileInputStream(src);
                        OutputStream os = new FileOutputStream(tmp);
                        byte[] buf = new byte[65536];
                        int n;
                        long done = 0;
                        int lastStep = -1;
                        try {
                            while ((n = is.read(buf)) > 0) {
                                os.write(buf, 0, n);
                                done += n;
                                int pct = (int) (done * 100 / total);
                                if (pct / 10 != lastStep) {
                                    lastStep = pct / 10;
                                    final int fp = pct;
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            wait.setText(I18n.t(getApplicationContext(), "正在提取安装包… ") + fp + "%");
                                            wait.show();
                                        }
                                    });
                                }
                            }
                            os.flush();
                            if (os instanceof FileOutputStream) {
                                try { ((FileOutputStream) os).getFD().sync(); } catch (Throwable ignored) {}
                            }
                        } finally {
                            try { os.close(); } catch (Throwable ignored) {}
                            try { is.close(); } catch (Throwable ignored) {}
                        }
                        if (done != total) throw new Exception(I18n.t(getApplicationContext(), "写入不完整 ") + done + "/" + total + I18n.t(getApplicationContext(), " 字节"));
                        if (dst.exists()) dst.delete();
                        if (!tmp.renameTo(dst)) throw new Exception(I18n.t(getApplicationContext(), "无法落盘 ") + dst.getName());
                        msg.append(I18n.t(getApplicationContext(), "类型：单包 APK\n"));
                    }
                    if (multi) {
                        // 安装要用原始的 base + split 文件流，不能拿 zip 去 install-multiple
                        parts.add(new File(e.info.sourceDir));
                        for (String sp : splits) if (sp != null) parts.add(new File(sp));
                    } else {
                        parts.add(dst);
                    }
                    final String md5 = md5Of(dst);
                    final long size = dst.length();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            wait.cancel();
                            new AlertDialog.Builder(AppListActivity.this)
                                    .setTitle(I18n.t(getApplicationContext(), "提取成功"))
                                    .setMessage(msg + I18n.t(getApplicationContext(), "文件：") + dst.getName()
                                            + I18n.t(getApplicationContext(), "\n大小：") + fmtSize(size)
                                            + "\nMD5：" + md5
                                            + I18n.t(getApplicationContext(), "\n目录：") + dst.getParent())
                                    .setPositiveButton(I18n.t(getApplicationContext(), "安装"), (d, w) -> installExtracted(e, parts, multi))
                                    .setNeutralButton(I18n.t(getApplicationContext(), "分享"), (d, w) -> shareApk(dst))
                                    .setNegativeButton(I18n.t(getApplicationContext(), "关闭"), null)
                                    .show();
                        }
                    });
                } catch (final Throwable ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            wait.cancel();
                            Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "提取失败：") + ex.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "ik-extract-apk").start();
    }

    /** 提取完直接装：有 Shizuku 走特权通道（拆分包用 install-multiple），没有再回落系统安装器。 */
    private void installExtracted(final AppEntry e, final java.util.List<File> parts, final boolean multi) {
        final Toast t = Toast.makeText(this, I18n.t(getApplicationContext(), "正在安装 ") + e.label + " …", Toast.LENGTH_SHORT);
        t.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String r;
                if (multi) r = ShizukuManager.installSplitApks(AppListActivity.this, parts);
                else r = ShizukuManager.installApk(AppListActivity.this, parts.get(0));
                if (r == null) {
                    if (!multi) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                t.cancel();
                                try {
                                    Intent it = new Intent(Intent.ACTION_VIEW);
                                    it.setDataAndType(IkFileProvider.uriFor(AppListActivity.this, parts.get(0)),
                                            "application/vnd.android.package-archive");
                                    it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                                    startActivity(it);
                                } catch (Throwable e2) {
                                    Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "系统安装器打不开：") + e2.getMessage(),
                                            Toast.LENGTH_LONG).show();
                                }
                            }
                        });
                        return;
                    }
                    r = I18n.t(getApplicationContext(), "没有可用的 Shizuku 特权通道。拆分包必须成套安装：把 zip 里的 base.apk 和 split_*.apk 一起交给 MT 管理器，或到「应用备份」用这个应用重新备份后安装。");
                }
                final String res = r;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        t.cancel();
                        Toast.makeText(AppListActivity.this,
                                res.startsWith("成功") ? I18n.t(getApplicationContext(), "安装完成：") + e.label : I18n.t(getApplicationContext(), "安装结果：") + res,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "ik-install-extracted").start();
    }

    private void addZipEntry(java.util.zip.ZipOutputStream zos, String name, File f) throws Exception {
        zos.putNextEntry(new java.util.zip.ZipEntry(name));
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
        zos.closeEntry();
    }

    private String md5Of(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                StringBuilder sb = new StringBuilder();
                for (byte b : md.digest()) sb.append(String.format("%02x", b));
                return sb.toString();
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            return "-";
        }
    }

    /** 本地分享 APK：不再依赖 catbox / 0x0 / tmpfiles 等易失效的第三方上传站。 */
    private void shareApk(final File apkFile) {
        final Toast t = Toast.makeText(this, I18n.t(getApplicationContext(), "正在准备分享…"), Toast.LENGTH_SHORT);
        t.show();
        // 5.5.146：uriFor 在私有目录要整份拷缓存，40MB 的包不能放主线程做，否则分享面板迟迟不出
        new Thread(new Runnable() {
            @Override
            public void run() {
                final android.net.Uri uri = IkFileProvider.uriFor(AppListActivity.this, apkFile);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        t.cancel();
                        if (uri == null) {
                            Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "分享失败：无法生成文件地址"), Toast.LENGTH_LONG).show();
                            return;
                        }
                        try {
                            Intent it = new Intent(Intent.ACTION_SEND);
                            it.setType("application/vnd.android.package-archive");
                            it.putExtra(Intent.EXTRA_STREAM, uri);
                            it.putExtra(Intent.EXTRA_SUBJECT, apkFile.getName());
                            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(it, I18n.t(getApplicationContext(), "分享 APK")));
                        } catch (Throwable e) {
                            Toast.makeText(AppListActivity.this, I18n.t(getApplicationContext(), "分享失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "ik-share-apk").start();
    }

    /** 停用：打开系统应用详情页（详情页内有"停用"按钮，由系统完成停用） */
    private void disableApp(AppEntry e) {
        try {
            Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + e.pkg));
            startActivity(it);
        } catch (Exception ex) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "无法打开应用详情：") + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 卸载：调用系统卸载流程（需用户确认） */
    private void uninstallApp(AppEntry e) {
        try {
            Intent it = new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                    Uri.parse("package:" + e.pkg));
            startActivity(it);
        } catch (Exception ex) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "无法发起卸载：") + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
        return String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
