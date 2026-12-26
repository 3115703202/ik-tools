package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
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

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 内置特权：随 IK APK 分发一个基于 Stellar / Shizuku 的特权核心。
 * 核心包名固定 roro.stellar.manager（Stellar 服务端硬编码该 manager 包名），
 * 安装后由核心自己用无线调试 / 有线 ADB / Root 启动服务，不再依赖外部 Shizuku App。
 */
public class PrivilegeCoreActivity extends BaseActivity {

    private static final String CORE_PKG = "roro.stellar.manager";
    private static final String ASSET = "ik_core.apk";
    private static final String ACTION_INSTALL_RESULT =
            "com.roomarchive.server.PRIV_CORE_INSTALL_RESULT";

    private TextView stateTitle, stateDetail, coreMeta, tip, primaryBtn, secondaryBtn;
    private TextView versionText, disguiseStateText, aliasHint;
    private BroadcastReceiver installReceiver;
    private boolean receiverRegistered = false;
    private boolean installing = false;
    private String lastAliasError = "";

    /** 核心 APK 内已有的 activity-alias，和核心包里的清单一一对应。 */
    private static final String[] CORE_ALIAS_KEYS =
            {"Default", "Calc", "Photo", "Files", "Camera", "Weather", "Settings"};
    /** 核心 v1.3.1 起的免 Shizuku 换图标通道：广播由核心自己改自己的 alias。 */
    private static final String ACTION_CORE_ALIAS =
            "com.roomarchive.server.SWITCH_CORE_ALIAS";
    /** v1.3.2 起的前台兜底：华为等 ROM 会拦截跨应用广播，改用显式 Activity 触发。 */
    private static final String CORE_ALIAS_ACTIVITY =
            "roro.stellar.manager.IkAliasActivity";
    private static final String[] CORE_ALIAS_LABELS =
            {"原图标", "计算器", "相册", "文件管理", "相机", "天气", "设置"};
    /** 各家桌面包名：重启桌面进程能让它重建图标列表，清掉 alias 切换后残留的死图标。 */
    private static final String[] LAUNCHER_PKGS = {
            "com.huawei.android.launcher", "com.hihonor.android.launcher",
            "com.android.launcher3", "com.miui.home"};
    /** 隐身态：7 个别名全关，桌面不留任何图标，只能从 IK 里恢复。 */
    private static final String HIDDEN_KEY = "__none__";
    private static final String[] CHIP_LABELS =
            {"原图标", "隐身", "计算器", "相册", "文件管理", "相机", "天气", "设置"};
    private static final String[] CHIP_KEYS =
            {"Default", HIDDEN_KEY, "Calc", "Photo", "Files", "Camera", "Weather", "Settings"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t(getApplicationContext(), I18n.t("内置特权")));
        // 核心页本身负责「安装 / 更新 / 打开」，不能因为 core 扩展包没装就把整页关掉。
        // 旧逻辑走 PluginGate.ensure 后直接 return，用户看到的就是闪一下立刻退出，误判成闪退。
        try {
            buildUi();
        } catch (Throwable t) {
            P0.fail(I18n.t(getApplicationContext(), I18n.t("内置特权")), "buildUi", t);
            buildFallbackUi(t);
            return;
        }
        installReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                        PackageInstaller.STATUS_FAILURE);
                P0.action(I18n.t(getApplicationContext(), I18n.t("内置特权")), I18n.t("安装回调"), "status=" + status);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    // -1：系统要弹安装确认页，必须把 EXTRA_INTENT 拉起来，
                    // 不能当成失败；用户确认后系统会再发一次 SUCCESS/FAILURE。
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try {
                            startActivity(confirm);
                        } catch (Throwable t) {
                            installing = false;
                            Toast.makeText(PrivilegeCoreActivity.this,
                                    I18n.t(getApplicationContext(), I18n.t("打不开系统安装确认页：")) + t.getMessage(), Toast.LENGTH_LONG).show();
                            refresh();
                        }
                    } else {
                        installing = false;
                        Toast.makeText(PrivilegeCoreActivity.this,
                                I18n.t(getApplicationContext(), I18n.t("系统没有返回安装确认页，请重试")), Toast.LENGTH_LONG).show();
                        refresh();
                    }
                    return;
                }
                installing = false;
                if (status == PackageInstaller.STATUS_SUCCESS) {
                    P0.action(I18n.t(getApplicationContext(), I18n.t("内置特权")), I18n.t("核心安装"), I18n.t("成功"));
                    Toast.makeText(PrivilegeCoreActivity.this,
                            I18n.t(getApplicationContext(), I18n.t("特权核心装好了，打开它启动服务")), Toast.LENGTH_SHORT).show();
                    refresh();
                    launchCore();
                } else {
                    String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    P0.action(I18n.t(getApplicationContext(), I18n.t("内置特权")), I18n.t("核心安装"), I18n.t("失败 ") + (msg == null ? status : msg));
                    Toast.makeText(PrivilegeCoreActivity.this,
                            I18n.t(getApplicationContext(), I18n.t("没装成：")) + (msg == null ? I18n.t(getApplicationContext(), I18n.t("状态 ")) + status : msg),
                            Toast.LENGTH_LONG).show();
                    refresh();
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_INSTALL_RESULT);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(installReceiver, filter);
            }
            receiverRegistered = true;
        } catch (Throwable ignored) {}
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onDestroy() {
        if (receiverRegistered && installReceiver != null) {
            try { unregisterReceiver(installReceiver); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    /** 兜底页：即使核心页某块构造异常，也留在本页给出可执行的修复入口，而不是闪退。 */
    private void buildFallbackUi(Throwable t) {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(24));
        scroll.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t(getApplicationContext(), I18n.t("内置特权")));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView body = new TextView(this);
        body.setText(I18n.t(getApplicationContext(), I18n.t("核心页加载失败，已拦下异常没有让 App 退出。\n\n"))
                + I18n.t(getApplicationContext(), I18n.t("可以先重试；仍然失败就重新安装 IK 覆盖包，核心授权和设置会保留。\n\n"))
                + I18n.t(getApplicationContext(), I18n.t("错误：")) + (t == null ? I18n.t(getApplicationContext(), I18n.t("未知")) : String.valueOf(t.getMessage())));
        body.setTextSize(13);
        body.setTextColor(Tools.subTextColor(this));
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, dp(14), 0, 0);
        root.addView(body);

        TextView retry = new TextView(this);
        retry.setText(I18n.t(getApplicationContext(), I18n.t("重新加载")));
        retry.setTextSize(15);
        retry.setTypeface(Typeface.DEFAULT_BOLD);
        retry.setTextColor(Color.WHITE);
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(0, dp(14), 0, dp(14));
        retry.setBackground(Tools.pillButton(this, 26, true));
        retry.setClickable(true);
        retry.setOnClickListener(v -> recreate());
        root.addView(retry, lp(18));

        TextView center = new TextView(this);
        center.setText(I18n.t(getApplicationContext(), I18n.t("打开插件中心检查核心扩展包")));
        center.setTextSize(13);
        center.setTextColor(Tools.accentColor(this));
        center.setGravity(Gravity.CENTER);
        center.setPadding(0, dp(12), 0, dp(10));
        center.setClickable(true);
        center.setOnClickListener(v -> {
            try { startActivity(new Intent(this, PluginCenterActivity.class)); }
            catch (Throwable ignored) {}
        });
        root.addView(center, lp(8));

        setContentView(scroll);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));

        TextView title = Tools.pageTitle(this, I18n.t(getApplicationContext(), I18n.t("内置特权")));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), I18n.t("仿游龙 · 自带 ADB 核心，不依赖外部 Shizuku App")));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, 0);
        root.addView(sub);

        root.addView(buildStateCard(), lp(16));
        root.addView(buildTerminalCard(), lp(12));
        root.addView(buildUpdateCard(), lp(12));
        root.addView(buildDisguiseCard(), lp(12));
        root.addView(buildHowCard(), lp(12));
        root.addView(buildLicenseCard(), lp(12));

        scroll.addView(root);
        setContentView(scroll);
    }

    private LinearLayout card(int radius) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Tools.glassCard(this, radius));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        return card;
    }

    /** 特权终端：核心激活后本机直接跑 shell，不用连电脑 / 不用配对。 */
    private LinearLayout buildTerminalCard() {
        LinearLayout card = card(22);
        card.addView(Tools.sectionTitle(this, I18n.t(getApplicationContext(), I18n.t("特权终端"))));

        TextView desc = new TextView(this);
        desc.setTextSize(12);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(dp(2), 1.0f);
        desc.setText(I18n.t(getApplicationContext(), I18n.t("核心激活后直接在本机执行 shell 命令（等价于 adb shell），不用连电脑、不用配对。"))
                + I18n.t(getApplicationContext(), I18n.t("像改密度、杀进程、禁组件这类命令，输入就执行；也可以填 IP 去连别的设备。")));
        card.addView(desc, topLp(6));

        TextView open = new TextView(this);
        open.setTextSize(15);
        open.setTypeface(Typeface.DEFAULT_BOLD);
        open.setTextColor(Color.WHITE);
        open.setGravity(Gravity.CENTER);
        open.setPadding(0, dp(14), 0, dp(14));
        open.setBackground(Tools.pillButton(this, 26, true));
        open.setClickable(true);
        open.setText(I18n.t(getApplicationContext(), I18n.t("打开终端 · 本机直接执行")));
        open.setOnClickListener(v -> {
            try { startActivity(new Intent(this, AdbTerminalActivity.class)); }
            catch (Throwable t) { Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("打不开终端：")) + t, Toast.LENGTH_SHORT).show(); }
        });
        card.addView(open, topLp(12));
        return card;
    }

    private LinearLayout buildStateCard() {
        LinearLayout card = card(22);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView icon = new TextView(this);
        icon.setText("◆");
        icon.setTextSize(22);
        icon.setTextColor(Tools.accentColor(this));
        icon.setGravity(Gravity.CENTER);
        head.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, 0, 0);
        stateTitle = new TextView(this);
        stateTitle.setTextSize(18);
        stateTitle.setTypeface(Typeface.DEFAULT_BOLD);
        stateTitle.setTextColor(Tools.textColor(this));
        titles.addView(stateTitle);
        stateDetail = new TextView(this);
        stateDetail.setTextSize(12);
        stateDetail.setTextColor(Tools.subTextColor(this));
        stateDetail.setPadding(0, dp(3), 0, 0);
        titles.addView(stateDetail);
        head.addView(titles, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        coreMeta = new TextView(this);
        coreMeta.setTextSize(11);
        coreMeta.setTextColor(Tools.subTextColor(this));
        coreMeta.setPadding(0, dp(10), 0, 0);
        coreMeta.setClickable(true);
        coreMeta.setOnClickListener(v -> refresh());
        card.addView(coreMeta);

        primaryBtn = new TextView(this);
        primaryBtn.setTextSize(15);
        primaryBtn.setTypeface(Typeface.DEFAULT_BOLD);
        primaryBtn.setTextColor(Color.WHITE);
        primaryBtn.setGravity(Gravity.CENTER);
        primaryBtn.setPadding(0, dp(14), 0, dp(14));
        primaryBtn.setBackground(Tools.pillButton(this, 26, true));
        primaryBtn.setClickable(true);
        card.addView(primaryBtn, topLp(12));

        secondaryBtn = new TextView(this);
        secondaryBtn.setTextSize(13);
        secondaryBtn.setTextColor(Tools.accentColor(this));
        secondaryBtn.setGravity(Gravity.CENTER);
        secondaryBtn.setPadding(0, dp(12), 0, dp(2));
        secondaryBtn.setClickable(true);
        card.addView(secondaryBtn, topLp(2));

        tip = new TextView(this);
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(2), 1.0f);
        tip.setPadding(0, dp(10), 0, 0);
        card.addView(tip);
        return card;
    }

    /** 核心版本与更新：比对包里内置核心和已安装核心，不再让用户去猜有没有新版。 */
    private LinearLayout buildUpdateCard() {
        LinearLayout card = card(22);
        card.addView(Tools.sectionTitle(this, I18n.t(getApplicationContext(), I18n.t("核心版本与更新"))));

        TextView desc = new TextView(this);
        desc.setText(I18n.t(getApplicationContext(), I18n.t("检查安装包内自带的核心版本和手机里已装的核心版本。发现新版可一键覆盖安装，数据不会丢。")));
        desc.setTextSize(12);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(dp(2), 1.0f);
        desc.setPadding(0, dp(6), 0, 0);
        card.addView(desc);

        versionText = new TextView(this);
        versionText.setTextSize(13);
        versionText.setTextColor(Tools.textColor(this));
        versionText.setLineSpacing(dp(3), 1.0f);
        versionText.setPadding(0, dp(10), 0, 0);
        card.addView(versionText);

        TextView check = new TextView(this);
        check.setText(I18n.t(getApplicationContext(), I18n.t("检查核心更新")));
        check.setTextSize(14);
        check.setTypeface(Typeface.DEFAULT_BOLD);
        check.setTextColor(Color.WHITE);
        check.setGravity(Gravity.CENTER);
        check.setPadding(0, dp(12), 0, dp(12));
        check.setBackground(Tools.pillButton(this, 24, true));
        check.setClickable(true);
        check.setOnClickListener(v -> checkCoreUpdate());
        card.addView(check, topLp(10));

        TextView beat = new TextView(this);
        beat.setText(I18n.t(getApplicationContext(), I18n.t("核心心跳检测")));
        beat.setTextSize(14);
        beat.setTextColor(Tools.accentColor(this));
        beat.setGravity(Gravity.CENTER);
        beat.setPadding(0, dp(10), 0, dp(10));
        beat.setClickable(true);
        beat.setOnClickListener(v -> {
            if (!PrivChannel.authorized()) {
                P0.action(I18n.t(getApplicationContext(), I18n.t("内置特权")), I18n.t("心跳被拒"), I18n.t("通道未授权"));
                Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("通道还没授权，先激活无线调试或打开核心授权")), Toast.LENGTH_LONG).show();
                return;
            }
            beat.setText(I18n.t(getApplicationContext(), I18n.t("检测中…")));
            new Thread(() -> {
                long t0 = System.currentTimeMillis();
                String out = null;
                try {
                    out = ShizukuManager.execShell(this, new String[]{"id"});
                } catch (Throwable t) {
                    out = "ERR " + t;
                }
                long cost = System.currentTimeMillis() - t0;
                final boolean ok = out != null && out.contains("uid=");
                final String detail = ok ? (I18n.t(getApplicationContext(), I18n.t("uid 行：")) + out.trim().split("\n")[0]) : (I18n.t(getApplicationContext(), "返回：") + out);
                runOnUiThread(() -> {
                    P0.action(I18n.t(getApplicationContext(), I18n.t("内置特权")), I18n.t("心跳"), ok ? I18n.t("正常 ") + cost + "ms" : I18n.t("失败 ") + P0.snip(detail, 300));
                    beat.setText(ok ? (I18n.t(getApplicationContext(), I18n.t("心跳正常 · ")) + cost + "ms") : (I18n.t(getApplicationContext(), I18n.t("心跳失败 · ")) + cost + "ms"));
                    Toast.makeText(this, detail, Toast.LENGTH_LONG).show();
                });
            }).start();
        });
        card.addView(beat, topLp(4));
        return card;
    }

    /** 核心伪装图标 + 其他应用伪装入口。 */
    private LinearLayout buildDisguiseCard() {
        LinearLayout card = card(22);
        card.addView(Tools.sectionTitle(this, I18n.t(getApplicationContext(), I18n.t("核心伪装图标"))));

        TextView desc = new TextView(this);
        desc.setText(I18n.t(getApplicationContext(), I18n.t("把桌面上的「IK 特权核心」伪装成计算器、相册、文件管理等普通应用，或者直接隐身。只换名字和图标，核心服务不受影响。")));
        desc.setTextSize(12);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(dp(2), 1.0f);
        desc.setPadding(0, dp(6), 0, 0);
        card.addView(desc);

        disguiseStateText = new TextView(this);
        disguiseStateText.setTextSize(12);
        disguiseStateText.setTextColor(Tools.accentColor(this));
        disguiseStateText.setPadding(0, dp(8), 0, 0);
        card.addView(disguiseStateText);

        for (int row = 0; row < 2; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setPadding(0, dp(row == 0 ? 10 : 6), 0, 0);
            int start = row * 4;
            int count = Math.min(4, CHIP_KEYS.length - start);
            for (int i = 0; i < count; i++) {
                int idx = start + i;
                TextView chip = aliasChip(I18n.t(this, CHIP_LABELS[idx]), CHIP_KEYS[idx]);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) p.setMarginStart(dp(6));
                line.addView(chip, p);
            }
            card.addView(line);
        }

        aliasHint = new TextView(this);
        aliasHint.setText(I18n.t(getApplicationContext(), I18n.t("核心 v1.3.2 起由核心自己改自己的桌面图标，不需要 Shizuku，也不会再走华为会拦截的 pm 命令。")));
        aliasHint.setTextSize(11);
        aliasHint.setTextColor(Tools.subTextColor(this));
        aliasHint.setLineSpacing(dp(2), 1.0f);
        aliasHint.setPadding(0, dp(8), 0, 0);
        card.addView(aliasHint);

        TextView refresh = new TextView(this);
        refresh.setText(I18n.t(getApplicationContext(), I18n.t("桌面留了旧图标？点这里刷新")));
        refresh.setTextSize(12);
        refresh.setTextColor(Tools.accentColor(this));
        refresh.setGravity(Gravity.CENTER);
        refresh.setPadding(0, dp(10), 0, dp(10));
        refresh.setBackground(Tools.glassCard(this, 16));
        refresh.setClickable(true);
        refresh.setOnClickListener(v -> {
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("正在刷新桌面…")), Toast.LENGTH_SHORT).show();
            refreshLauncherAsync(true);
        });
        card.addView(refresh, topLp(10));

        TextView other = new TextView(this);
        other.setText(I18n.t(getApplicationContext(), I18n.t("伪装其他应用 →")));
        other.setTextSize(13);
        other.setTextColor(Tools.accentColor(this));
        other.setGravity(Gravity.CENTER);
        other.setPadding(0, dp(12), 0, dp(10));
        other.setBackground(Tools.glassCard(this, 18));
        other.setClickable(true);
        other.setOnClickListener(v -> startActivity(new Intent(this, AppDisguiseActivity.class)));
        card.addView(other, topLp(10));
        return card;
    }

    private TextView aliasChip(String label, String key) {
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextSize(12);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(6), dp(10), dp(6), dp(10));
        chip.setTextColor(Tools.textColor(this));
        chip.setBackground(Tools.glassCard(this, 16));
        chip.setClickable(true);
        chip.setOnClickListener(v -> applyCoreAlias(key, label));
        return chip;
    }


    private LinearLayout buildHowCard() {
        LinearLayout card = card(20);
        card.addView(Tools.sectionTitle(this, I18n.t(getApplicationContext(), I18n.t("怎么用"))));
        TextView body = new TextView(this);
        body.setText(I18n.t(getApplicationContext(), I18n.t("1. 点「安装特权核心」，系统弹一次安装确认；核心就在 IK 安装包里，不用另外下载。\n"))
                + I18n.t(getApplicationContext(), I18n.t("2. 装完会自动打开「IK 特权核心」，选 无线调试 / 有线 ADB / Root 启动。\n"))
                + I18n.t(getApplicationContext(), I18n.t("3. 无线调试启动时按核心里的提示，打开系统无线调试、输入配对码；只需一次。\n"))
                + I18n.t(getApplicationContext(), I18n.t("4. 服务起来后回到 IK，无线调试页会显示已连接，应用管理可以直接用特权操作。\n\n"))
                + I18n.t(getApplicationContext(), I18n.t("核心和 IK 是两个包：核心负责 shell 特权，IK 只负责界面和调用。这样升级 IK 不会掉服务。")));
        body.setTextSize(12);
        body.setTextColor(Tools.subTextColor(this));
        body.setLineSpacing(dp(2), 1.0f);
        body.setPadding(0, dp(8), 0, 0);
        card.addView(body);
        return card;
    }

    private LinearLayout buildLicenseCard() {
        LinearLayout card = card(20);
        card.addView(Tools.sectionTitle(this, I18n.t(getApplicationContext(), I18n.t("来源与许可"))));
        TextView body = new TextView(this);
        body.setText(I18n.t(getApplicationContext(), I18n.t("核心基于 Stellar 1.1（MPL-2.0，Copyright roro2239 / RoRo Studio）官方 release 修改，内含 Shizuku 代码（Apache-2.0，Copyright RikkaApps）。"))
                + I18n.t(getApplicationContext(), I18n.t("核心不是 Stellar 或 Shizuku 官方产品，与其作者/组织没有隶属、合作、代理或背书关系；"))
                + I18n.t(getApplicationContext(), I18n.t("「Stellar」「Shizuku」名称与商标归各自权利人，仅用于说明代码来源。\n\n"))
                + I18n.t(getApplicationContext(), I18n.t("IK 只改了核心的应用名和图标，未改服务逻辑；核心源码与许可证随核心提供。")));
        body.setTextSize(11);
        body.setTextColor(Tools.subTextColor(this));
        body.setLineSpacing(dp(2), 1.0f);
        body.setPadding(0, dp(8), 0, 0);
        card.addView(body);
        return card;
    }

    private void refresh() {
        if (stateTitle == null || primaryBtn == null || secondaryBtn == null || tip == null) return;
        boolean installed = isCoreInstalled();
        if (installed) {
            stateTitle.setText(I18n.t(getApplicationContext(), I18n.t("核心已装")));
            stateTitle.setTextColor(Tools.accentColor(this));
            stateDetail.setText(I18n.t(getApplicationContext(), I18n.t("打开核心启动服务，回来就能用")));
            coreMeta.setText(I18n.t(getApplicationContext(), I18n.t("包名 ")) + CORE_PKG + "  ·  " + coreVersion() + I18n.t(getApplicationContext(), I18n.t("  ·  约 5.1 MB · 点此刷新")));
            primaryBtn.setText(installing ? I18n.t(getApplicationContext(), I18n.t("正在安装…")) : I18n.t(getApplicationContext(), I18n.t("打开 IK 特权核心")));
            primaryBtn.setEnabled(!installing);
            primaryBtn.setOnClickListener(v -> launchCore());
            secondaryBtn.setText(I18n.t(getApplicationContext(), I18n.t("卸载核心")));
            secondaryBtn.setOnClickListener(v -> uninstallCore());
            tip.setText(I18n.t(getApplicationContext(), I18n.t("服务被杀后，打开核心点启动就能恢复；建议在核心设置里把电池优化设为不限制。")));
        } else {
            stateTitle.setText(I18n.t(getApplicationContext(), I18n.t("核心没装")));
            stateTitle.setTextColor(Color.rgb(255, 170, 60));
            stateDetail.setText(I18n.t(getApplicationContext(), I18n.t("核心已经在 IK 安装包里，装一次就行")));
            coreMeta.setText(I18n.t(getApplicationContext(), I18n.t("内置版本 ")) + bundledCoreName() + I18n.t(getApplicationContext(), I18n.t("  ·  5.2 MB  ·  不用外部下载")));
            primaryBtn.setText(installing ? I18n.t(getApplicationContext(), I18n.t("正在安装…")) : I18n.t(getApplicationContext(), I18n.t("安装 IK 特权核心")));
            primaryBtn.setEnabled(!installing);
            primaryBtn.setOnClickListener(v -> installCore());
            secondaryBtn.setText(I18n.t(getApplicationContext(), I18n.t("先开安装权限")));
            secondaryBtn.setOnClickListener(v -> openUnknownSourceSettings());
            tip.setText(ShizukuManager.isConnected()
                    ? I18n.t(getApplicationContext(), I18n.t("无线调试已连接：授权后优先静默安装，不弹系统安装器；没授权时才走系统安装页。"))
                    : I18n.t(getApplicationContext(), I18n.t("安装确认由系统弹；如果提示未知来源，先允许 IK工具箱安装应用。")));
        }
        refreshVersionAndDisguise();
    }

    private void refreshVersionAndDisguise() {
        if (versionText != null) {
            int installedCode = installedCoreCode();
            int bundledCode = bundledCoreCode();
            String installedName = installedCoreName();
            String bundledName = bundledCoreName();
            if (installedCode <= 0) {
                versionText.setText(I18n.t(getApplicationContext(), I18n.t("内置核心：v")) + bundledName + I18n.t(getApplicationContext(), "（") + bundledCode + I18n.t(getApplicationContext(), "）\n")
                        + I18n.t(getApplicationContext(), I18n.t("已安装：未安装\n装好后这里会显示版本对比。")));
            } else if (installedCode < bundledCode) {
                versionText.setText(I18n.t(getApplicationContext(), I18n.t("发现核心新版本：v")) + bundledName + I18n.t(getApplicationContext(), "（") + bundledCode + I18n.t(getApplicationContext(), "）\n")
                        + I18n.t(getApplicationContext(), I18n.t("当前已装：v")) + installedName + I18n.t(getApplicationContext(), "（") + installedCode + I18n.t(getApplicationContext(), I18n.t("）\n点下面按钮可直接覆盖更新，数据保留。")));
            } else {
                versionText.setText(I18n.t(getApplicationContext(), I18n.t("内置核心：v")) + bundledName + I18n.t(getApplicationContext(), "（") + bundledCode + I18n.t(getApplicationContext(), "）\n")
                        + I18n.t(getApplicationContext(), I18n.t("已安装：v")) + installedName + I18n.t(getApplicationContext(), "（") + installedCode + I18n.t(getApplicationContext(), I18n.t("）\n当前已是最新版本。")));
            }
        }
        if (disguiseStateText != null) {
            if (!isCoreInstalled()) {
                disguiseStateText.setText(I18n.t(getApplicationContext(), I18n.t("当前桌面图标：核心未安装")));
            } else {
                String key = currentCoreAlias();
                String label = key.equals(HIDDEN_KEY) ? I18n.t(getApplicationContext(), "已隐身（桌面无图标）") : key;
                for (int i = 0; i < CHIP_KEYS.length; i++) {
                    if (CHIP_KEYS[i].equals(key)) { label = I18n.t(this, CHIP_LABELS[i]); break; }
                }
                disguiseStateText.setText(I18n.t(getApplicationContext(), I18n.t("当前桌面图标：")) + label);
            }
        }
        if (aliasHint != null) {
            int installed = installedCoreCode();
            int bundled = bundledCoreCode();
            if (installed <= 0) {
                aliasHint.setText(I18n.t(getApplicationContext(), I18n.t("先安装核心。核心 v1.3.2 起由它自己改自己的桌面图标，不需要 Shizuku。")));
                aliasHint.setTextColor(Tools.subTextColor(this));
            } else if (installed < bundled) {
                aliasHint.setText(I18n.t(getApplicationContext(), I18n.t("当前核心 v")) + installedCoreName() + I18n.t(getApplicationContext(), I18n.t(" 没有前台兜底通道；先点上面「检查核心更新」升到 v"))
                        + bundledCoreName() + I18n.t(getApplicationContext(), I18n.t("，再来换图标。")));
                aliasHint.setTextColor(0xFFFFC46B);
            } else {
                aliasHint.setText(I18n.t(getApplicationContext(), I18n.t("核心 v")) + installedCoreName()
                        + I18n.t(getApplicationContext(), I18n.t("：广播走不通时会自动用前台 Activity 兜底，不依赖 Shizuku / pm；"))
                        + I18n.t(getApplicationContext(), I18n.t("如果系统拦截了核心自启动，去系统设置允许「IK 特权核心」自启动后重试。")));
                aliasHint.setTextColor(Tools.subTextColor(this));
            }
        }
    }

    private int installedCoreCode() {
        try { return getPackageManager().getPackageInfo(CORE_PKG, 0).versionCode; }
        catch (Throwable t) { return 0; }
    }

    private String installedCoreName() {
        try { return getPackageManager().getPackageInfo(CORE_PKG, 0).versionName; }
        catch (Throwable t) { return I18n.t(getApplicationContext(), I18n.t("未知")); }
    }

    private int bundledCoreCode() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(PluginManager.open(this, "core", "core_version.txt")));
            String[] lines = r.readLine().trim().split("\\s+");
            r.close();
            return Integer.parseInt(lines[0]);
        } catch (Throwable t) { return 0; }
    }

    private String bundledCoreName() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(PluginManager.open(this, "core", "core_version.txt")));
            r.readLine();
            String name = r.readLine();
            r.close();
            return name == null ? I18n.t(getApplicationContext(), I18n.t("未知")) : name.trim();
        } catch (Throwable t) { return I18n.t(getApplicationContext(), I18n.t("未知")); }
    }

    private String currentCoreAlias() {
        for (String key : CORE_ALIAS_KEYS) {
            if (coreAliasMatches(key)) return key;
        }
        PackageManager pm = getPackageManager();
        for (String key : CORE_ALIAS_KEYS) {
            try {
                if (pm.getComponentEnabledSetting(new ComponentName(CORE_PKG,
                        CORE_PKG + ".alias." + key))
                        == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return key;
            } catch (Throwable ignored) {}
        }
        return HIDDEN_KEY;
    }

    /**
     * 华为 / 部分 ROM 的 pm 没有 CHANGE_COMPONENT_ENABLED_STATE 权限，shell 改别的应用
     * 组件会被 SecurityException 拒绝，set-component-enabled 也不是所有 ROM 都有。
     * v1.3.1 核心内置 IkAliasReceiver，由核心用自己的包身份改自己的 alias，不需要 Shizuku。
     */
    private boolean switchCoreAliasByCore(String key) {
        lastAliasError = "";
        // 1) 先发显式广播：核心进程活着时最快，也最安静。
        try {
            Intent it = new Intent(ACTION_CORE_ALIAS);
            it.setPackage(CORE_PKG);
            it.setComponent(new ComponentName(CORE_PKG, CORE_PKG + ".IkAliasReceiver"));
            it.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            it.putExtra("key", key);
            sendBroadcast(it);
            if (waitForAlias(key, 1400L)) return true;
            lastAliasError = "broadcast timeout";
        } catch (Throwable t) {
            lastAliasError = "broadcast: " + t.getMessage();
        }

        // 2) 广播被华为等 ROM 拦截时，显式拉起核心的透明 Activity。
        //    用户点按钮时 IK 在前台，跨应用启动前台 Activity 不受后台启动限制。
        try {
            final Intent it = new Intent();
            it.setComponent(new ComponentName(CORE_PKG, CORE_ALIAS_ACTIVITY));
            it.putExtra("key", key);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION
                    | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
            runOnUiThread(() -> {
                try {
                    startActivity(it);
                } catch (Throwable t) {
                    lastAliasError = "activity: " + t.getMessage();
                }
            });
            if (waitForAlias(key, 3600L)) return true;
            lastAliasError += "；activity timeout";
        } catch (Throwable t) {
            lastAliasError += "；activity: " + t.getMessage();
        }
        return false;
    }

    private boolean waitForAlias(String key, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (coreAliasMatches(key)) return true;
            try { Thread.sleep(100L); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return coreAliasMatches(key);
    }

    private boolean coreAliasMatches(String key) {
        PackageManager pm = getPackageManager();
        for (String k : CORE_ALIAS_KEYS) {
            try {
                int state = pm.getComponentEnabledSetting(new ComponentName(CORE_PKG,
                        CORE_PKG + ".alias." + k));
                boolean on = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
                if (k.equals(key)) {
                    if (!on) return false;
                } else if (on) {
                    return false;
                }
            } catch (Throwable ignored) {
                return false;
            }
        }
        return true;
    }

    /** 不同 ROM 的 pm 子命令不完全一样：依次试 set-component-enabled、cmd package、enable/disable。 */
    private boolean setCoreAliasState(String comp, boolean enable) {
        String out = ShizukuManager.execPm(this, new String[]{
                enable ? "enable" : "disable", "--user", "0", comp});
        if (!shellFailed(out)) return true;
        lastAliasError = "pm " + (enable ? "enable" : "disable") + " -> " + out;
        out = ShizukuManager.execPm(this, new String[]{
                "set-component-enabled", "--user", "0", comp, enable ? "1" : "0"});
        if (!shellFailed(out)) return true;
        lastAliasError += "\nset-component-enabled -> " + out;
        out = ShizukuManager.execShell(this, new String[]{
                "cmd", "package", "set-component-enabled", "--user", "0",
                comp, enable ? "enabled" : "disabled"});
        if (!shellFailed(out)) return true;
        lastAliasError += "\ncmd package -> " + out;
        return false;
    }

    private boolean shellFailed(String out) {
        if (out == null) return true;
        String s = out.toLowerCase(java.util.Locale.US);
        return s.contains("失败") || s.contains("执行异常") || s.contains("执行超时")
                || s.contains("error") || s.contains("exception") || s.contains("unknown")
                || s.contains("invalid") || s.contains("denial") || s.contains("denied")
                || s.contains("not found") || s.contains("permission");
    }

    private void checkCoreUpdate() {
        int installed = installedCoreCode();
        int bundled = bundledCoreCode();
        if (installed <= 0) {
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("核心还没安装，直接点上面的「安装 IK 特权核心」")), Toast.LENGTH_LONG).show();
            return;
        }
        if (installed >= bundled) {
            refreshVersionAndDisguise();
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("已是最新核心 v")) + installedCoreName(), Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), I18n.t("发现核心新版本")))
                .setMessage(I18n.t(getApplicationContext(), I18n.t("当前 v")) + installedCoreName() + I18n.t(getApplicationContext(), I18n.t(" → 最新 v")) + bundledCoreName()
                        + I18n.t(getApplicationContext(), I18n.t("\n\n覆盖安装不会清掉核心的授权和设置。")))
                .setPositiveButton(I18n.t(getApplicationContext(), I18n.t("立即更新")), (d, w) -> installCore())
                .setNegativeButton(I18n.t(getApplicationContext(), I18n.t("稍后")), null)
                .show();
    }

    private void applyCoreAlias(String key, String label) {
        if (!isCoreInstalled()) {
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("先安装核心，再换图标")), Toast.LENGTH_LONG).show();
            return;
        }
        if (installedCoreCode() < bundledCoreCode()) {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t(getApplicationContext(), I18n.t("先更新核心")))
                    .setMessage(I18n.t(getApplicationContext(), I18n.t("当前核心 v")) + installedCoreName() + I18n.t(getApplicationContext(), I18n.t(" 还没有伪装图标，"))
                            + I18n.t(getApplicationContext(), I18n.t("更新到 v")) + bundledCoreName() + I18n.t(getApplicationContext(), I18n.t(" 后再切换。")))
                    .setPositiveButton(I18n.t(getApplicationContext(), I18n.t("立即更新")), (d, w) -> installCore())
                    .setNegativeButton(I18n.t(getApplicationContext(), I18n.t("稍后")), null)
                    .show();
            return;
        }
        Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("正在切换核心图标…")), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                // 先全部关掉、留一点间隔、再开目标别名。
                // 华为/鸿蒙桌面在一次刷新里同时看到「旧别名关、新别名开」时，常只加新图标、
                // 不删旧图标，结果桌面上出现两个图标；分两步走让桌面先移除旧图标。
                switchCoreAliasByCore(HIDDEN_KEY);
                try { Thread.sleep(900L); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                if (switchCoreAliasByCore(key)) {
                    runOnUiThread(() -> {
                        refreshVersionAndDisguise();
                        Toast.makeText(this, key.equals(HIDDEN_KEY)
                                        ? I18n.t(getApplicationContext(), I18n.t("已隐身：桌面上不再留核心图标，需要时回 IK 里恢复"))
                                        : I18n.t(getApplicationContext(), I18n.t("核心桌面图标已换成「")) + label + "」",
                                Toast.LENGTH_SHORT).show();
                    });
                    refreshLauncherAsync(false);
                    return;
                }
                runOnUiThread(() -> new AlertDialog.Builder(this)
                        .setTitle(I18n.t(getApplicationContext(), I18n.t("切换失败")))
                        .setMessage(I18n.t(getApplicationContext(), I18n.t("核心 v1.3.2 的广播和前台通道都没有响应。\n\n"))
                                + I18n.t(getApplicationContext(), I18n.t("先去系统设置 → 应用 → 应用启动管理，把「IK 特权核心」设为允许自启动/允许后台活动，"))
                                + I18n.t(getApplicationContext(), I18n.t("再回来重试；核心不需要 Shizuku 授权。\n\n"))
                                + I18n.t(getApplicationContext(), I18n.t("如果核心还不是 v1.3.2，点下面「更新核心」先升级。")))
                        .setPositiveButton(I18n.t(getApplicationContext(), I18n.t("更新核心")), (d, w) -> installCore())
                        .setNegativeButton(I18n.t(getApplicationContext(), I18n.t("知道了")), null)
                        .show());
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this,
                        I18n.t(getApplicationContext(), I18n.t("切换失败：")) + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "core-disguise").start();
    }

    /**
     * 桌面残留图标：优先重启桌面进程让系统重建图标列表。
     * 华为/鸿蒙对 am force-stop 桌面返回 "Permission denied for newProc"，
     * 这一步必然失败，所以再退一步：把 HOME 重新拉到前台，让桌面重读图标数据；
     * 两条都无效时只提示用户手动处理，不再把报错误报给用户。
     */
    private void refreshLauncherAsync(boolean manual) {
        new Thread(() -> {
            int mode = 0;           // 0 失败，1 桌面进程已重启，2 桌面已重新加载
            String err = I18n.t(getApplicationContext(), I18n.t("Shizuku 未连接"));
            try {
                if (ShizukuManager.isConnected()) {
                    for (String pkg : LAUNCHER_PKGS) {
                        String out = ShizukuManager.execShell(this,
                                new String[]{"am", "force-stop", pkg});
                        if (!shellFailed(out)) { mode = 1; break; }
                        err = out == null ? I18n.t(getApplicationContext(), I18n.t("无返回")) : out.trim().trim();
                    }
                    if (mode == 0) {
                        // 华为拦截 force-stop，改成让桌面重新走一遍 onResume，多数机型会重读图标
                        String home = ShizukuManager.execShell(this, new String[]{
                                "am", "start", "-a", "android.intent.action.MAIN",
                                "-c", "android.intent.category.HOME", "-f", "0x10200000"});
                        if (!shellFailed(home)) mode = 2;
                        else err = home == null ? err : home.trim().trim();
                    }
                }
            } catch (Throwable t) {
                err = t.getMessage();
            }
            final int how = mode;
            final String detail = err;
            runOnUiThread(() -> {
                if (!manual) return;
                String msg;
                if (how == 1) msg = I18n.t(getApplicationContext(), I18n.t("桌面已重启，残留的旧图标应该消失了"));
                else if (how == 2) msg = I18n.t(getApplicationContext(), I18n.t("华为不让第三方重启桌面，已经让桌面重新加载一次；旧图标还在的话，长按拖走或重启一次手机"));
                else msg = I18n.t(getApplicationContext(), I18n.t("刷新桌面没成功（")) + detail + I18n.t(getApplicationContext(), I18n.t("）。长按旧图标拖走，或重启一次手机"));
                Toast.makeText(this, msg, how == 1 ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
            });
        }, "launcher-refresh").start();
    }

    private boolean isCoreInstalled() {
        try { getPackageManager().getPackageInfo(CORE_PKG, 0); return true; }
        catch (Throwable t) { return false; }
    }

    private String coreVersion() {
        try { return "v" + getPackageManager().getPackageInfo(CORE_PKG, 0).versionName; }
        catch (Throwable t) { return I18n.t(getApplicationContext(), I18n.t("版本未知")); }
    }

    private void launchCore() {
        if (!isCoreInstalled()) {
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("核心还没安装，先点上面的安装按钮")), Toast.LENGTH_LONG).show();
            return;
        }
        // 1) 优先用系统给出的启动页（换过 activity-alias 的机型也能正确落到当前图标）
        Intent it = null;
        try { it = getPackageManager().getLaunchIntentForPackage(CORE_PKG); }
        catch (Throwable ignored) {}
        // 2) 桌面图标被隐身 / alias 被关时系统可能给 null，直接显式拉起已导出的主 Activity
        if (it == null) {
            it = new Intent(Intent.ACTION_MAIN);
            it.addCategory(Intent.CATEGORY_LAUNCHER);
            it.setComponent(new ComponentName(CORE_PKG, CORE_PKG + ".MainActivity"));
        }
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(it);
        } catch (Throwable t) {
            P0.fail(I18n.t(getApplicationContext(), I18n.t("内置特权")), "launchCore", t);
            // 启动页被 ROM 拦了：退到应用详情，至少让用户能打开、清缓存或卸载重装
            try {
                Intent detail = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + CORE_PKG));
                detail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(detail);
                Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("核心启动页被系统拦截，已打开应用详情；可在这里打开或卸载重装")),
                        Toast.LENGTH_LONG).show();
            } catch (Throwable t2) {
                Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("打开核心失败：")) + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void uninstallCore() {
        try {
            Intent it = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + CORE_PKG));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("打不开卸载页：")) + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openUnknownSourceSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("允许 IK工具箱安装应用后，再回来点安装")), Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("已经允许安装应用，直接点上面的按钮")), Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("去系统设置 → 应用 → 特殊权限 → 安装未知应用")), Toast.LENGTH_LONG).show();
        }
    }

    private void installCore() {
        if (installing) return;
        // 无线调试（Shizuku）已授权时优先静默装；它不需要「未知来源」权限。
        final boolean viaShizuku = ShizukuManager.canSilentInstall();
        if (!viaShizuku && Build.VERSION.SDK_INT >= 26
                && !getPackageManager().canRequestPackageInstalls()) {
            openUnknownSourceSettings();
            return;
        }
        installing = true;
        refresh();
        new Thread(() -> {
            try {
                File apk = new File(getCacheDir(), "ik_core.apk");
                try (InputStream in = PluginManager.open(this, "core", ASSET);
                     OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (viaShizuku) {
                    String sr = ShizukuManager.installApk(this, apk);
                    if (sr != null && sr.startsWith("成功")) {
                        installing = false;
                        runOnUiThread(() -> {
                            refresh();
                            Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("已用无线调试静默安装核心")),
                                    Toast.LENGTH_SHORT).show();
                            launchCore();
                        });
                        return;
                    }
                    final String fail = sr == null ? I18n.t(getApplicationContext(), I18n.t("Shizuku 未连接")) : sr;
                    runOnUiThread(() -> Toast.makeText(this,
                            I18n.t(getApplicationContext(), I18n.t("无线调试安装没成功，改用系统安装器：")) + fail,
                            Toast.LENGTH_LONG).show());
                }
                // 没有无线调试授权时，直接拉起系统安装器：不依赖 PackageInstaller 广播的
                // STATUS_PENDING_USER_ACTION / EXTRA_INTENT，避免部分 ROM 返回 -1 却不给 Intent。
                android.net.Uri uri = IkFileProvider.uriFor(this, apk);
                if (uri != null) {
                    Intent view = new Intent(Intent.ACTION_INSTALL_PACKAGE);
                    view.setDataAndType(uri, "application/vnd.android.package-archive");
                    view.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
                    view.putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, getPackageName());
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(view);
                    } catch (Throwable first) {
                        // 部分 ROM 只认 ACTION_VIEW
                        Intent view2 = new Intent(Intent.ACTION_VIEW);
                        view2.setDataAndType(uri, "application/vnd.android.package-archive");
                        view2.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(view2);
                    }
                    installing = false;
                    runOnUiThread(() -> {
                        refresh();
                        Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("已打开系统安装器，点「安装」确认")), Toast.LENGTH_LONG).show();
                    });
                    return;
                }

                PackageInstaller installer = getPackageManager().getPackageInstaller();
                // 清掉上次失败残留的会话，避免状态 -1 / Files still open
                try {
                    for (PackageInstaller.SessionInfo si : installer.getMySessions()) {
                        try { installer.abandonSession(si.getSessionId()); } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {}
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setSize(apk.length());
                int sessionId = installer.createSession(params);
                PendingIntent pending = PendingIntent.getBroadcast(this, 100,
                        new Intent(ACTION_INSTALL_RESULT).setPackage(getPackageName()),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                PackageInstaller.Session session = installer.openSession(sessionId);
                try {
                    OutputStream out = session.openWrite("ik_core", 0, apk.length());
                    InputStream in = new java.io.FileInputStream(apk);
                    try {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        out.flush();
                        session.fsync(out);
                    } finally {
                        try { in.close(); } catch (Throwable ignored) {}
                        // PackageInstaller 要求所有写入流关闭后才能 commit，否则抛 "Files still open"
                        try { out.close(); } catch (Throwable ignored) {}
                    }
                    session.commit(pending.getIntentSender());
                } finally {
                    try { session.close(); } catch (Throwable ignored) {}
                }
            } catch (Throwable t) {
                installing = false;
                runOnUiThread(() -> {
                    refresh();
                    Toast.makeText(this, I18n.t(getApplicationContext(), I18n.t("安装失败：")) + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }, "ik-core-install").start();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private LinearLayout.LayoutParams topLp(int topDp) {
        return lp(topDp);
    }
}
