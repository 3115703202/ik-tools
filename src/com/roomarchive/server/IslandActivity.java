package com.roomarchive.server;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** 灵动岛：白底设置页，5 项必需权限逐项授权，全部通过后才能启动。 */
public class IslandActivity extends BaseActivity {
    private LinearLayout permBox;
    private TextView progress, startBtn;
    private LinearLayout settingsBox;
    private boolean settingsBuilt = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Tools.applyStatusBar(this);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), 0, dp(20), dp(36));
        sv.addView(root);
        UiKit.skirtBars(this, sv, dp(18), 0);

        root.addView(UiKit.header(this, "DYNAMIC ISLAND", I18n.t(getApplicationContext(), "IK 灵动岛"),
                I18n.t(getApplicationContext(), "把通知、充电、音量、音乐收进顶部胶囊；先完成 5 项必需权限。")));

        progress = new TextView(this);
        progress.setTextSize(13);
        progress.setTextColor(0xFF9A6A2F);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = dp(6);
        root.addView(progress, plp);

        permBox = new LinearLayout(this);
        permBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = dp(14);
        root.addView(permBox, blp);

        startBtn = new TextView(this);
        startBtn.setGravity(Gravity.CENTER);
        startBtn.setTextSize(15);
        startBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        startBtn.setPadding(0, dp(15), 0, dp(15));
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(-1, -2);
        stp.topMargin = dp(14);
        root.addView(startBtn, stp);
        startBtn.setOnClickListener(v -> tryStart());

        TextView refresh = new TextView(this);
        refresh.setText(I18n.t(getApplicationContext(), "我已授权完成"));
        refresh.setGravity(Gravity.CENTER);
        refresh.setTextSize(14);
        refresh.setTextColor(Tools.accentColor(this));
        refresh.setPadding(0, dp(13), 0, dp(13));
        refresh.setBackground(Tools.liquidGlassCard(this, 14));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(12);
        root.addView(refresh, rlp);
        refresh.setOnClickListener(v -> refresh());

        settingsBox = new LinearLayout(this);
        settingsBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams setlp = new LinearLayout.LayoutParams(-1, -2);
        setlp.topMargin = dp(34);
        root.addView(settingsBox, setlp);

        setContentView(sv);
        refresh();
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    private boolean overlay() { return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this); }
    private boolean listener() {
        try {
            if (Build.VERSION.SDK_INT >= 27) return ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                    .isNotificationListenerAccessGranted(new ComponentName(this, IslandNotificationListener.class));
        } catch (Throwable ignored) {}
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(getPackageName());
    }
    private boolean access() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/" + IkAccessibilityService.class.getName());
    }
    private boolean battery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return Build.VERSION.SDK_INT < 23 || pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) { return false; }
    }
    private boolean notif() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }
    private int granted() {
        int n = 0; if (overlay()) n++; if (listener()) n++; if (notif()) n++; if (access()) n++; if (battery()) n++; return n;
    }

    private void refresh() {
        int n = granted();
        progress.setText(I18n.t(getApplicationContext(), "必需权限：") + n + I18n.t(getApplicationContext(), "/5 · 全部授权后才能继续"));
        progress.setTextColor(n == 5 ? 0xFF22C55E : 0xFFF59E0B);
        permBox.removeAllViews();
        addRow(I18n.t(getApplicationContext(), "悬浮窗权限"), overlay(), () -> {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); }
            catch (Throwable t) { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)); }
        });
        addRow(I18n.t(getApplicationContext(), "通知使用权"), listener(), () -> {
            try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
            catch (Throwable t) { Toast.makeText(this, I18n.t(getApplicationContext(), "请到系统设置开启通知使用权"), Toast.LENGTH_LONG).show(); }
        });
        addRow(I18n.t(getApplicationContext(), "通知权限"), notif(), () -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9);
            else Toast.makeText(this, I18n.t(getApplicationContext(), "当前系统无需单独通知权限"), Toast.LENGTH_SHORT).show();
        });
        addRow(I18n.t(getApplicationContext(), "无障碍总开关（必须开启）"), access(), () -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Throwable t) { Toast.makeText(this, I18n.t(getApplicationContext(), "请到系统设置开启无障碍"), Toast.LENGTH_LONG).show(); }
        });
        addRow(I18n.t(getApplicationContext(), "忽略电池优化（必须开启）"), battery(), () -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Throwable t) {
                try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Throwable ignored) {}
            }
        });
        if (n == 5) {
            startBtn.setText(IslandService.isRunning() ? I18n.t(getApplicationContext(), "灵动岛运行中 · 点击进入通用设置") : I18n.t(getApplicationContext(), "启动灵动岛"));
            startBtn.setTextColor(Color.WHITE);
            startBtn.setBackground(Tools.pillButton(this, 46, true));
        } else {
            startBtn.setText(I18n.t(getApplicationContext(), "请先完成权限"));
            startBtn.setTextColor(Tools.subTextColor(this));
            startBtn.setBackground(Tools.liquidGlassCard(this, 23));
        }
        buildSettings();
    }

    private void addRow(String label, boolean ok, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(11), dp(16), dp(11));
        row.setBackground(Tools.glassCard(this, 18));
        TextView btn = new TextView(this);
        btn.setText(ok ? I18n.t(getApplicationContext(), "已授权") : I18n.t(getApplicationContext(), "去授权"));
        btn.setTextSize(13);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(18), dp(9), dp(18), dp(9));
        btn.setTextColor(ok ? 0xFF22C55E : Tools.accentColor(this));
        btn.setBackground(Tools.tintPill(this, ok ? 0xFF22C55E : Tools.accentColor(this), 13));
        row.addView(btn, new LinearLayout.LayoutParams(-2, -2));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(16);
        tv.setTextColor(Tools.textColor(this));
        tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.leftMargin = dp(14);
        row.addView(tv, tlp);
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(10);
        permBox.addView(row, rlp);
    }

    private void buildSettings() {
        if (settingsBuilt) return;
        settingsBuilt = true;
        TextView h = new TextView(this);
        h.setText(I18n.t(getApplicationContext(), "通用"));
        h.setTextSize(22);
        h.setTextColor(Tools.textColor(this));
        h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        settingsBox.addView(h);
        TextView note = new TextView(this);
        note.setText(I18n.t(getApplicationContext(), "常驻、横屏隐藏、通知/充电/音量/音乐/响铃/解锁/锁屏"));
        note.setTextSize(12);
        note.setTextColor(Tools.subTextColor(this));
        note.setPadding(0, dp(4), 0, dp(10));
        settingsBox.addView(note);
        addSwitch(I18n.t(getApplicationContext(), "常驻显示"), "always", true);
        addSwitch(I18n.t(getApplicationContext(), "横屏自动隐藏"), "hide_land", true);
        addSwitch(I18n.t(getApplicationContext(), "来消息时显示"), "notify", true);
        addSwitch(I18n.t(getApplicationContext(), "充电时显示"), "charge", true);
        addSwitch(I18n.t(getApplicationContext(), "调音量时显示"), "volume", false);
        addSwitch(I18n.t(getApplicationContext(), "播放音乐时显示"), "music", false);
        addSwitch(I18n.t(getApplicationContext(), "响铃/静音时显示"), "ringer", false);
        addSwitch(I18n.t(getApplicationContext(), "解锁时显示"), "unlock", false);
        addSwitch(I18n.t(getApplicationContext(), "锁屏时显示"), "lock", false);
        TextView size = new TextView(this);
        size.setText(I18n.t(getApplicationContext(), "外观尺寸"));
        size.setTextSize(18); size.setTextColor(Tools.textColor(this)); size.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        size.setPadding(0, dp(18), 0, dp(4)); settingsBox.addView(size);
        addSeek(I18n.t(getApplicationContext(), "紧凑胶囊宽度"), "cap_w", 110, 230, 156);
        addSeek(I18n.t(getApplicationContext(), "展开卡片宽度"), "exp_w", 220, 380, 272);
        addSeek(I18n.t(getApplicationContext(), "展开卡片高度(0=自适应)"), "exp_h", 0, 400, 0);
        addSeek(I18n.t(getApplicationContext(), "整体透明度 %"), "alpha", 40, 100, 100);
        addSeek(I18n.t(getApplicationContext(), "顶部偏移"), "offset_y", 0, 80, 6);

        TextView look = new TextView(this);
        look.setText(I18n.t(getApplicationContext(), "外观与行为"));
        look.setTextSize(18); look.setTextColor(Tools.textColor(this));
        look.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        look.setPadding(0, dp(18), 0, dp(4));
        settingsBox.addView(look);
        addChoice(I18n.t(getApplicationContext(), "皮肤"), "skin", new String[]{I18n.t(getApplicationContext(), "深色"), I18n.t(getApplicationContext(), "浅色"), I18n.t(getApplicationContext(), "毛玻璃")}, 0);
        addChoice(I18n.t(getApplicationContext(), "位置"), "pos", new String[]{I18n.t(getApplicationContext(), "居中"), I18n.t(getApplicationContext(), "靠左"), I18n.t(getApplicationContext(), "靠右")}, 0);
        addSwitch(I18n.t(getApplicationContext(), "显示实时网速"), "show_speed", true);
        addSwitch(I18n.t(getApplicationContext(), "显示电池温度"), "show_temp", true);
        addSwitch(I18n.t(getApplicationContext(), "低电量时静态显示"), "low_power_static", false);
        addSwitch(I18n.t(getApplicationContext(), "夜间免打扰（23:00-07:00）"), "dnd", false);
        addAction(I18n.t(getApplicationContext(), "上岛白名单"), I18n.t(getApplicationContext(), "只允许选中的应用把通知投到岛上"), this::pickWhitelist);
        addAction(I18n.t(getApplicationContext(), "在岛上开始 5 分钟倒计时"), I18n.t(getApplicationContext(), "演示倒计时胶囊"), () -> {
            sendBroadcast(new android.content.Intent("com.roomarchive.server.ISLAND_TIMER")
                    .setPackage(getPackageName())
                    .putExtra("sec", 300L).putExtra("label", I18n.t(getApplicationContext(), "专注")));
            Toast.makeText(this, I18n.t(getApplicationContext(), "已下发倒计时"), Toast.LENGTH_SHORT).show();
        });
        addAction(I18n.t(getApplicationContext(), "模拟一笔下载进度"), I18n.t(getApplicationContext(), "演示下载进度条"), () -> {
            sendBroadcast(new android.content.Intent("com.roomarchive.server.ISLAND_PROGRESS")
                    .setPackage(getPackageName())
                    .putExtra("pct", 46).putExtra("name", "IK工具箱.apk"));
            Toast.makeText(this, I18n.t(getApplicationContext(), "已下发下载进度 46%"), Toast.LENGTH_SHORT).show();
        });
    }

    private void addChoice(String label, String key, String[] options, int def) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTextColor(Tools.subTextColor(this));
        l.setPadding(0, dp(10), 0, dp(6));
        settingsBox.addView(l);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        android.content.SharedPreferences sp = getSharedPreferences("ik_island", MODE_PRIVATE);
        int cur = sp.getInt(key, def);
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(options[i]);
            chip.setTextSize(12);
            chip.setGravity(android.view.Gravity.CENTER);
            chip.setTextColor(Tools.textColor(this));
            chip.setPadding(0, dp(9), 0, dp(9));
            chip.setBackground(Tools.tintPill(this, cur == i ? Tools.accentColor(this) : 0x22FFFFFF, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                sp.edit().putInt(key, idx).apply();
                for (int k = 0; k < row.getChildCount(); k++) {
                    row.getChildAt(k).setBackground(Tools.tintPill(this,
                            k == idx ? Tools.accentColor(this) : 0x22FFFFFF, 12));
                }
                sendBroadcast(new android.content.Intent("com.roomarchive.server.ISLAND_RESIZE")
                        .setPackage(getPackageName()));
            });
            row.addView(chip);
        }
        settingsBox.addView(row);
    }

    private void addAction(String title, String sub, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(Tools.glassCard(this, 14));
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(Tools.textColor(this));
        row.addView(t);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(11);
        s.setTextColor(Tools.subTextColor(this));
        row.addView(s);
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        settingsBox.addView(row, lp);
    }

    private void pickWhitelist() {
        try {
            android.content.Intent main = new android.content.Intent(android.content.Intent.ACTION_MAIN);
            main.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> apps = getPackageManager().queryIntentActivities(main, 0);
            java.util.LinkedHashMap<String, String> map = new java.util.LinkedHashMap<>();
            for (android.content.pm.ResolveInfo ri : apps) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName())) continue;
                if (!map.containsKey(pkg)) map.put(pkg, String.valueOf(ri.loadLabel(getPackageManager())));
                if (map.size() >= 40) break;
            }
            final String[] pkgs = map.keySet().toArray(new String[0]);
            final String[] labels = map.values().toArray(new String[0]);
            String saved = getSharedPreferences("ik_island", MODE_PRIVATE).getString("whitelist", "");
            boolean[] checked = new boolean[pkgs.length];
            for (int i = 0; i < pkgs.length; i++) checked[i] = saved.contains(pkgs[i]);
            new android.app.AlertDialog.Builder(this)
                    .setTitle(I18n.t(getApplicationContext(), "允许上岛的应用（不选=全部允许）"))
                    .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                    .setPositiveButton(I18n.t(getApplicationContext(), "保存"), (d, w) -> {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < pkgs.length; i++) if (checked[i]) sb.append(pkgs[i]).append(',');
                        getSharedPreferences("ik_island", MODE_PRIVATE).edit()
                                .putString("whitelist", sb.toString()).apply();
                        Toast.makeText(this, sb.length() == 0 ? I18n.t(getApplicationContext(), "已设为全部允许") : I18n.t(getApplicationContext(), "白名单已保存"), Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "读取应用列表失败：") + t, Toast.LENGTH_LONG).show();
        }
    }

    private void addSeek(String label, String key, int min, int max, int def) {
        TextView l = new TextView(this); l.setText(label); l.setTextSize(13); l.setTextColor(Tools.subTextColor(this)); l.setPadding(0, dp(10), 0, 0); settingsBox.addView(l);
        android.widget.SeekBar sb = new android.widget.SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, getSharedPreferences("ik_island", MODE_PRIVATE).getInt(key, def) - min));
        sb.setPadding(0, dp(6), 0, dp(6));
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar bar, int p, boolean fromUser) {
                getSharedPreferences("ik_island", MODE_PRIVATE).edit().putInt(key, min + p).apply();
                sendBroadcast(new Intent("com.roomarchive.server.ISLAND_RESIZE").setPackage(getPackageName()));
            }
            public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        settingsBox.addView(sb);
    }

    private void addSwitch(String label, String key, boolean def) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextSize(15);
        sw.setTextColor(Tools.textColor(this));
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setChecked(getSharedPreferences("ik_island", MODE_PRIVATE).getBoolean(key, def));
        sw.setOnCheckedChangeListener((buttonView, isChecked) ->
                getSharedPreferences("ik_island", MODE_PRIVATE).edit().putBoolean(key, isChecked).apply());
        settingsBox.addView(sw);
    }

    private void tryStart() {
        if (granted() < 5) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "还有权限未授权，全部通过后才能启动"), Toast.LENGTH_LONG).show();
            refresh();
            return;
        }
        try {
            Fg.start(this, IslandService.class);
            Toast.makeText(this, I18n.t(getApplicationContext(), "灵动岛已启动"), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "启动失败：") + t, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private GradientDrawable bg(int fill, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);
        return d;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
