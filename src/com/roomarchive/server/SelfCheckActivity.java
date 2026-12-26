package com.roomarchive.server;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** 本机自检：把「检查 bug」做成真实可运行的诊断，不造假数据、不空壳。 */
public class SelfCheckActivity extends BaseActivity {

    private LinearLayout rows;
    private TextView summary;
    private TextView rerun;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int pass, warn, fail;
    private static final int REQ_FIX = 3001;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);
        root.addView(Tools.pageTitle(this, I18n.t("本机自检")));
        TextView sub = new TextView(this);
        sub.setText(I18n.t("逐项检查存储、网络、权限、传感器和安装环境；只在本机执行，不上传任何数据。"));
        sub.setTextSize(13);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(6), 0, dp(12));
        root.addView(sub);

        summary = new TextView(this);
        summary.setText(I18n.t("准备检测…"));
        summary.setTextSize(14);
        summary.setTextColor(Tools.textColor(this));
        summary.setPadding(dp(14), dp(12), dp(14), dp(12));
        summary.setBackground(Tools.liquidGlassCard(this, 16));
        root.addView(summary);

        rerun = UiKit.button(this, I18n.t("重新检测"), true, this::runChecks);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(48));
        blp.topMargin = dp(12);
        root.addView(rerun, blp);

        TextView copy = UiKit.button(this, I18n.t("复制报告 / 分享"), false, this::shareReport);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(48));
        clp.topMargin = dp(8);
        root.addView(copy, clp);

        TextView fix = UiKit.button(this, I18n.t("修复权限 / 打开系统设置"), false, this::showFixMenu);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, dp(48));
        flp.topMargin = dp(8);
        root.addView(fix, flp);

        // 纯逻辑自检：不碰网络和权限，只跑底层纯函数，改坏了能立刻看出来
        TextView logic = UiKit.button(this, I18n.t("跑一遍纯逻辑自检"), false, this::runLogicCheck);
        LinearLayout.LayoutParams llp2 = new LinearLayout.LayoutParams(-1, dp(48));
        llp2.topMargin = dp(8);
        root.addView(logic, llp2);

        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(12);
        root.addView(rows, rlp);

        setContentView(sv);
        FileStore.ensurePermission(this);
        runChecks();
    }

    private void runChecks() {
        rows.removeAllViews();
        pass = warn = fail = 0;
        summary.setText(I18n.t("检测中…"));
        rerun.setEnabled(false);
        new Thread(() -> {
            checkStorage();
            checkNetwork();
            ui.post(() -> {
                checkPermissions();
                checkSensors();
                checkEnvironment();
                summary.setText(I18n.t("完成：通过 ") + pass + I18n.t(" 项 · 需注意 ") + warn + I18n.t(" 项 · 失败 ") + fail + " 项");
                rerun.setEnabled(true);
                if (fail == 0 && warn == 0) summary.setText(I18n.t("全部通过 · 当前版本运行环境正常"));
            });
        }).start();
    }

    private void add(final String name, final String detail, final int level, final String report) {
        if (level == 0) pass++; else if (level == 1) warn++; else fail++;
        ui.post(() -> {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            row.setBackground(Tools.liquidGlassCard(this, 14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(7);
            row.setLayoutParams(lp);
            TextView mark = new TextView(this);
            mark.setText(level == 0 ? "✓" : (level == 1 ? "!" : "✕"));
            mark.setTextSize(16);
            mark.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            mark.setTextColor(level == 0 ? 0xFF16A34A : (level == 1 ? 0xFFD97706 : 0xFFDC2626));
            mark.setGravity(Gravity.CENTER);
            mark.setWidth(dp(28));
            row.addView(mark);
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            tlp.leftMargin = dp(8);
            TextView n = new TextView(this);
            n.setText(name);
            n.setTextSize(14);
            n.setTextColor(Tools.textColor(this));
            n.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            text.addView(n);
            TextView d = new TextView(this);
            d.setText(detail);
            d.setTextSize(11);
            d.setTextColor(Tools.subTextColor(this));
            d.setPadding(0, dp(2), 0, 0);
            text.addView(d);
            row.addView(text, tlp);
            rows.addView(row);
            row.setAlpha(0f);
            row.setTranslationX(dp(12));
            row.animate().alpha(1f).translationX(0f).setDuration(UiMotion.CARD)
                    .setInterpolator(UiMotion.EASE_OUT).start();
        });
    }

    /**
     * 纯逻辑自检：格式换算、名字去重、路径拼接、JSON 往返、二维码编解码、
     * 找图自匹配这些纯函数跑一遍，全绿说明底层没被改坏。
     */
    private void runLogicCheck() {
        summary.setText(I18n.t("逻辑自检跑着…"));
        new Thread(() -> {
            final java.util.List<LogicSelfTest.Case> list = LogicSelfTest.run((c2, done, total) -> {});
            int okCount = 0;
            StringBuilder bad = new StringBuilder();
            for (LogicSelfTest.Case c2 : list) {
                if (c2.ok) okCount++;
                else bad.append("· ").append(c2.name).append("：").append(c2.detail).append('\n');
            }
            final int ok = okCount;
            final int total = list.size();
            final String failText = bad.toString().trim();
            ui.post(() -> {
                summary.setText(ok == total
                        ? (I18n.t("逻辑自检全部通过 · ") + ok + "/" + total + I18n.t(" 项"))
                        : (I18n.t("逻辑自检 ") + ok + "/" + total + I18n.t(" 项通过\n") + failText));
                summary.setTextColor(ok == total ? Tools.textColor(this) : 0xFFDC2626);
                Toast.makeText(this, ok == total ? (I18n.t("逻辑自检 ") + total + I18n.t(" 项全通过"))
                        : (I18n.t("有 ") + (total - ok) + I18n.t(" 项没过，详情见顶部")), Toast.LENGTH_SHORT).show();
            });
        }, "ik-logic-check").start();
    }

    private void showFixMenu() {
        String[] items = {
                I18n.t("申请相机 + 麦克风权限"),
                I18n.t("打开通知设置"),
                I18n.t("打开悬浮窗授权"),
                I18n.t("打开安装未知应用授权"),
                I18n.t("打开无障碍设置")
        };
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("修复权限"))
                .setItems(items, (d, which) -> {
                    try {
                        if (which == 0) {
                            java.util.ArrayList<String> req = new java.util.ArrayList<>();
                            if (!granted(Manifest.permission.CAMERA)) req.add(Manifest.permission.CAMERA);
                            if (!granted(Manifest.permission.RECORD_AUDIO)) req.add(Manifest.permission.RECORD_AUDIO);
                            if (req.isEmpty()) {
                                Toast.makeText(this, I18n.t("相机和麦克风都已授权"), Toast.LENGTH_SHORT).show();
                            } else {
                                requestPermissions(req.toArray(new String[0]), REQ_FIX);
                            }
                        } else if (which == 1) {
                            if (Build.VERSION.SDK_INT >= 26) {
                                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                            } else {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName())));
                            }
                        } else if (which == 2) {
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())));
                        } else if (which == 3) {
                            if (Build.VERSION.SDK_INT >= 26) {
                                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + getPackageName())));
                            } else {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName())));
                            }
                        } else if (which == 4) {
                            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                        }
                    } catch (Throwable t) {
                        Toast.makeText(this, I18n.t("无法打开系统设置：") + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_FIX) {
            Toast.makeText(this, I18n.t("权限结果已返回，正在重新检测"), Toast.LENGTH_SHORT).show();
            runChecks();
        }
    }

    private void checkStorage() {
        try {
            File dir = FileStore.outDir(this);
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, ".selfcheck_" + System.currentTimeMillis());
            FileOutputStream out = new FileOutputStream(f);
            out.write("ok".getBytes());
            out.close();
            boolean read = f.length() == 2;
            f.delete();
            if (read) add(I18n.t("存储读写"), I18n.t("产物目录可写：") + dir.getAbsolutePath(), 0, I18n.t("存储：通过"));
            else add(I18n.t("存储读写"), I18n.t("写入后读取异常"), 2, I18n.t("存储：失败"));
        } catch (Throwable t) {
            add(I18n.t("存储读写"), I18n.t("无法写入产物目录：") + t.getMessage(), 2, I18n.t("存储：失败 ") + t.getMessage());
        }
    }

    private void checkNetwork() {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL(UpdateChecker.OFFICIAL_URL).openConnection();
            c.setConnectTimeout(7000);
            c.setReadTimeout(7000);
            c.setRequestMethod("HEAD");
            int code = c.getResponseCode();
            c.disconnect();
            if (code >= 200 && code < 500) add(I18n.t("官网连通"), "HTTP " + code + I18n.t(" · 可检查更新"), 0, I18n.t("官网：HTTP ") + code);
            else add(I18n.t("官网连通"), "HTTP " + code + I18n.t(" · 可稍后重试"), 1, I18n.t("官网：HTTP ") + code);
        } catch (Throwable t) {
            add(I18n.t("官网连通"), I18n.t("当前网络无法访问官网（内置更新仍可用）"), 1, I18n.t("官网：不可达 ") + t.getClass().getSimpleName());
        }
    }

    private void checkPermissions() {
        boolean cam = granted(Manifest.permission.CAMERA);
        add(I18n.t("相机权限"), cam ? I18n.t("已授权，AI 拍照 / 看见可用") : I18n.t("未授权，首次使用会请求"), cam ? 0 : 1, I18n.t("相机：") + (cam ? "已授权" : "未授权"));
        boolean mic = granted(Manifest.permission.RECORD_AUDIO);
        add(I18n.t("麦克风权限"), mic ? I18n.t("已授权，录音 / 分贝 / 变声可用") : I18n.t("未授权，首次使用会请求"), mic ? 0 : 1, "麦克风：" + (mic ? I18n.t("已授权") : I18n.t("未授权")));
        boolean notify = true;
        if (Build.VERSION.SDK_INT >= 24) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            notify = nm != null && nm.areNotificationsEnabled();
        }
        add(I18n.t("通知权限"), notify ? I18n.t("通知已开启，公告与下载进度可提醒") : I18n.t("通知被关闭，去系统设置开启"), notify ? 0 : 1, I18n.t("通知：") + (notify ? I18n.t("开") : I18n.t("关")));
        boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        add(I18n.t("悬浮窗"), overlay ? I18n.t("已允许，灵动岛 / FPS 悬浮可用") : I18n.t("未允许，悬浮类功能需授权"), overlay ? 0 : 1, I18n.t("悬浮窗：") + (overlay ? I18n.t("开") : I18n.t("关")));
        boolean unknown = Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
        add(I18n.t("安装未知应用"), unknown ? I18n.t("已允许，应用内更新可直接安装") : I18n.t("未允许，更新时需手动授权"), unknown ? 0 : 1, I18n.t("安装未知应用：") + (unknown ? "开" : "关"));
        boolean a11y = accessibilityEnabled();
        add(I18n.t("无障碍服务"), a11y ? I18n.t("已开启，自动点击 / 安装确认可用") : I18n.t("未开启，自动点击需手动授权"), a11y ? 0 : 1, I18n.t("无障碍：") + (a11y ? "开" : "关"));
        boolean shizuku = isPackageInstalled("moe.shizuku.privileged.api");
        add("Shizuku", shizuku ? I18n.t("已安装，可尝试免 root 高级操作") : I18n.t("未安装，不影响普通功能"), shizuku ? 0 : 1, "Shizuku：" + (shizuku ? I18n.t("已安装") : I18n.t("未安装")));
    }

    private void checkSensors() {
        android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(Context.SENSOR_SERVICE);
        int n = sm == null ? 0 : sm.getSensorList(android.hardware.Sensor.TYPE_ALL).size();
        boolean gyro = sm != null && sm.getDefaultSensor(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR) != null;
        add(I18n.t("传感器"), "共 " + n + I18n.t(" 个 · 游戏旋转矢量") + (gyro ? "可用" : "不可用"), gyro ? 0 : 1,
                I18n.t("传感器：") + n + I18n.t(" 个，陀螺仪") + (gyro ? "可用" : "不可用"));
        WebView probe = null;
        String wv = "";
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo wp = WebView.getCurrentWebViewPackage();
                if (wp != null) wv = wp.versionName;
            }
            probe = new WebView(this);
            if (wv.isEmpty()) wv = I18n.t("可用");
            add(I18n.t("WebView 内核"), I18n.t("版本 ") + wv, 0, "WebView：" + wv);
        } catch (Throwable t) {
            add(I18n.t("WebView 内核"), I18n.t("初始化失败：") + t.getMessage(), 2, I18n.t("WebView：失败"));
        } finally {
            if (probe != null) probe.destroy();
        }
    }

    private void checkEnvironment() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            add(I18n.t("版本信息"), "v" + pi.versionName + " · code " + pi.versionCode, 0,
                    I18n.t("版本：v") + pi.versionName + " (" + pi.versionCode + ")");
        } catch (Throwable ignored) {}
        int sdk = Build.VERSION.SDK_INT;
        add(I18n.t("系统版本"), "Android " + sdk + " · " + Build.MANUFACTURER + " " + Build.MODEL, sdk >= 23 ? 0 : 1,
                I18n.t("系统：Android ") + sdk + " / " + Build.MANUFACTURER + " " + Build.MODEL);
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager) getSystemService(Context.BATTERY_SERVICE);
            int pct = bm == null ? -1 : bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            add(I18n.t("电池状态"), pct >= 0 ? I18n.t("电量 ") + pct + "%" : I18n.t("读取失败"), pct >= 0 ? 0 : 1, I18n.t("电池：") + pct + "%");
        } catch (Throwable ignored) {}
    }

    private boolean granted(String p) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isPackageInstalled(String p) {
        try { getPackageManager().getPackageInfo(p, 0); return true; } catch (Throwable e) { return false; }
    }

    private boolean accessibilityEnabled() {
        try {
            AccessibilityManager am = (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null) return false;
            List<AccessibilityServiceInfo> list = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            for (AccessibilityServiceInfo i : list) {
                String p = i.getId();
                if (p != null && p.startsWith(getPackageName())) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private String report() {
        StringBuilder sb = new StringBuilder(I18n.t("IK工具箱 本机自检\n"));
        sb.append(I18n.t("版本：")).append(Build.MODEL).append(" / Android ").append(Build.VERSION.SDK_INT).append("\n");
        sb.append(I18n.t("通过 ")).append(pass).append(I18n.t("，需注意 ")).append(warn).append("，失败 ").append(fail).append("\n\n");
        for (int i = 0; i < rows.getChildCount(); i++) {
            View v = rows.getChildAt(i);
            if (v instanceof LinearLayout) {
                LinearLayout row = (LinearLayout) v;
                for (int j = 0; j < row.getChildCount(); j++) {
                    View c = row.getChildAt(j);
                    if (c instanceof TextView) sb.append(((TextView) c).getText()).append(j == 0 ? " " : "\n");
                    if (c instanceof LinearLayout) {
                        LinearLayout t = (LinearLayout) c;
                        for (int k = 0; k < t.getChildCount(); k++) {
                            TextView tv = (TextView) t.getChildAt(k);
                            sb.append(tv.getText()).append(k == 0 ? "：" : "\n");
                        }
                    }
                }
            }
        }
        return sb.toString();
    }

    private void shareReport() {
        String r = report();
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, r);
        startActivity(Intent.createChooser(i, I18n.t("分享自检报告")));
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
