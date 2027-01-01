package com.roomarchive.server;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 安全中心（5.5.151 由「安全护盾」升级）：
 *   档位卡 → 现在能管到什么程度
 *   自检卡 → 这份 IK 有没有被动过
 *   模块卡 → 安全模块装没装，一键装卸
 *   网关卡 → 严格模式 / 允许毁灭级 / 最近审计
 *   风险卡 → 应用权限组合评分（原权限扫描升级为打分）
 *
 * 全部本地计算，不联网、不上传应用清单。
 */
public class SecurityShieldActivity extends BaseActivity {
    private LinearLayout list;
    private TextView summary;
    private TextView highBig;
    private TextView scanBtn;
    private TextView shareBtn;
    private String lastReport = "";

    private LinearLayout tierCard;
    private LinearLayout selfCard;
    private LinearLayout modCard;
    private LinearLayout gateCard;

    private PrivilegeTier.Info tierInfo;
    private ApkSelfCheck.Result selfResult;
    /** 审计按级别过滤：空串=全部。 */
    private String logFilter = "";
    /** 审计关键词搜索（5.5.154）：空串=不搜。 */
    private String logQuery = "";
    /** 是否展开全部审计（默认只显示最近 8 条）。 */
    private boolean logShowAll = false;
    /** 等用户用系统面板选位置的审计文本。 */
    private String pendingAudit = "";
    private static final int REQ_AUDIT_SAF = 0x9A31;
    /** root 管理器（Magisk / KernelSU / APatch），S1/S2 时给出实据。 */
    private String rootTool = "";

    private volatile boolean scanning = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        P2.attach(this, I18n.t("安全中心"));
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), 0, dp(20), dp(34));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));
        UiKit.skirtBars(this, sv, dp(18), 0);

        root.addView(UiKit.header(this, "SECURITY CENTER", I18n.t("安全中心"),
                I18n.t("看清楚现在能管到什么程度、这份 IK 有没有被动过、哪些应用权限组合有点危险。全部本地计算。")));

        tierCard = UiKit.panel(this);
        root.addView(tierCard, topGap(0));

        selfCard = UiKit.panel(this);
        root.addView(selfCard, topGap(10));

        modCard = UiKit.panel(this);
        root.addView(modCard, topGap(10));

        gateCard = UiKit.panel(this);
        root.addView(gateCard, topGap(10));

        // ---------------- 风险评分卡
        LinearLayout hero = UiKit.panel(this);
        hero.addView(UiKit.chip(this, I18n.t("高风险应用"), 0xFFF59E0B), new LinearLayout.LayoutParams(-2, -2));
        highBig = new TextView(this);
        highBig.setText("—");
        highBig.setTextSize(44);
        highBig.setTypeface(Typeface.DEFAULT_BOLD);
        highBig.setTextColor(Tools.textColor(this));
        highBig.setPadding(0, dp(6), 0, 0);
        hero.addView(highBig);
        summary = new TextView(this);
        summary.setTextSize(13);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setText(I18n.t("正在扫描本机应用…"));
        hero.addView(summary);
        root.addView(hero, topGap(10));

        TextView merged = new TextView(this);
        merged.setText(I18n.t("与「隐私检查」共用同一套权限口径，点这里回到隐私检查 →"));
        merged.setTextSize(12);
        merged.setTextColor(Tools.accentColor(this));
        merged.setPadding(0, dp(8), 0, dp(2));
        merged.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, PrivacyCheckActivity.class)));
        root.addView(merged);

        scanBtn = UiKit.button(this, I18n.t("重新扫描"), true, this::scan);
        root.addView(scanBtn, topGap(12, 50));

        shareBtn = UiKit.button(this, I18n.t("分享安全报告"), false, () -> {
            if (lastReport.isEmpty()) {
                P2.toast(this, I18n.t("先完成一次扫描"));
                return;
            }
            P2.shareText(this, I18n.t("IK 安全中心报告"), lastReport);
        });
        shareBtn.setAlpha(0.5f);
        shareBtn.setEnabled(false);
        root.addView(shareBtn, topGap(8, 48));

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list, topGap(12, -2));

        setContentView(sv);

        renderTier(null);
        renderSelf(null);
        renderModule(new RootModuleInstaller.State(), false);
        renderGate();
        loadTier();
        loadSelf();
        loadModule();
        scan();
    }

    // ================================================================ 档位

    private void loadTier() { loadTier(false); }

    private void loadTier(boolean force) {
        if (force) PrivilegeTier.invalidate();
        PrivilegeTier.detectAsync(this, force, info -> {
            String tool = "";
            try {
                if (info != null && info.tier != PrivilegeTier.Tier.S0) {
                    tool = RootModuleInstaller.toolName(this);
                }
            } catch (Throwable ignored) {
            }
            final String ft = tool;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                tierInfo = info;
                rootTool = ft;
                renderTier(info);
                updateShareReady();
            });
        });
    }

    private void renderTier(PrivilegeTier.Info info) {
        if (tierCard == null) return;
        tierCard.removeAllViews();
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView k = new TextView(this);
        k.setText(I18n.t("当前能力档位"));
        k.setTextSize(12);
        k.setTextColor(Tools.subTextColor(this));
        top.addView(k, new LinearLayout.LayoutParams(0, -2, 1));
        TextView re = UiKit.chip(this, I18n.t("重新检测"), Tools.accentColor(this));
        re.setOnClickListener(v -> {
            P2.toast(this, I18n.t("正在检测 root / Shizuku / 模块…"));
            loadTier(true);
        });
        top.addView(re);
        tierCard.addView(top);

        if (info == null) {
            TextView wait = new TextView(this);
            wait.setText(I18n.t("检测中…"));
            wait.setTextSize(15);
            wait.setTextColor(Tools.textColor(this));
            wait.setPadding(0, dp(8), 0, 0);
            tierCard.addView(wait);
            return;
        }

        TextView big = new TextView(this);
        big.setText(info.headline());
        big.setTextSize(26);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        big.setTextColor(info.tier == PrivilegeTier.Tier.S2 ? 0xFF22C55E
                : info.tier == PrivilegeTier.Tier.S1 ? 0xFFF59E0B : 0xFFEF4444);
        big.setPadding(0, dp(6), 0, 0);
        tierCard.addView(big);

        TextView promise = new TextView(this);
        promise.setText(info.promise());
        promise.setTextSize(12);
        promise.setTextColor(Tools.textColor(this));
        promise.setLineSpacing(dp(3), 1f);
        promise.setPadding(0, dp(4), 0, 0);
        tierCard.addView(promise);

        TextView detail = new TextView(this);
        detail.setText(info.detail(this));
        detail.setTextSize(11);
        detail.setTextColor(Tools.subTextColor(this));
        detail.setLineSpacing(dp(3), 1f);
        detail.setPadding(0, dp(8), 0, 0);
        tierCard.addView(detail);

        if (!rootTool.isEmpty()) {
            TextView tool = new TextView(this);
            tool.setText(I18n.t("root 管理器：") + rootTool + I18n.t("（实测，不是读配置猜的）"));
            tool.setTextSize(11);
            tool.setTextColor(0xFF22C55E);
            tool.setPadding(0, dp(6), 0, 0);
            tierCard.addView(tool);
        }
    }

    // ================================================================ 自检

    private void loadSelf() {
        new Thread(() -> {
            ApkSelfCheck.Result r = null;
            try {
                r = ApkSelfCheck.run(SecurityShieldActivity.this);
            } catch (Throwable ignored) {
            }
            final ApkSelfCheck.Result f = r;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                selfResult = f;
                renderSelf(f);
                updateShareReady();
            });
        }, "ik-selfcheck-ui").start();
    }

    private void renderSelf(ApkSelfCheck.Result r) {
        if (selfCard == null) return;
        selfCard.removeAllViews();
        TextView title = new TextView(this);
        title.setText(I18n.t("安装包自检"));
        title.setTextSize(12);
        title.setTextColor(Tools.subTextColor(this));
        selfCard.addView(title);

        boolean bad = r != null && r.tampered();
        TextView head = new TextView(this);
        head.setText(r == null ? I18n.t("检查中…") : (bad ? "⚠ " + r.headline() : "✓ " + r.headline()));
        head.setTextSize(16);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(r == null ? Tools.textColor(this) : (bad ? 0xFFEF4444 : 0xFF22C55E));
        head.setPadding(0, dp(6), 0, 0);
        selfCard.addView(head);

        TextView detail = new TextView(this);
        detail.setText(r == null ? I18n.t("正在核对 dex 与签名指纹…") : r.report());
        detail.setTextSize(11);
        detail.setTextColor(Tools.subTextColor(this));
        detail.setLineSpacing(dp(3), 1f);
        detail.setPadding(0, dp(6), 0, 0);
        selfCard.addView(detail);

        if (r != null) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView again = UiKit.button(this, I18n.t("重新自检"), false, () -> {
                renderSelf(null);
                loadSelf();
            });
            row.addView(again, new LinearLayout.LayoutParams(0, dp(44), 1));
            TextView base = UiKit.button(this, I18n.t("重建基线"), false, () -> UiKit.sheet(this,
                    I18n.t("重建签名基线"),
                    I18n.t("把自己当前的签名指纹记为基线。只有在你确认这份 IK 是自己装的正版时才点；如果确实被人换过包，重建基线等于把「被改过」当成正常。"),
                    I18n.t("重建"), () -> {
                        ApkSelfCheck.resetBaseline(this);
                        P2.toast(this, I18n.t("基线已更新"));
                        renderSelf(null);
                        loadSelf();
                    }, I18n.t("取消"), null));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(44), 1);
            blp.leftMargin = dp(10);
            row.addView(base, blp);
            selfCard.addView(row, topGap(10));
        }
    }

    // ================================================================ 安全模块

    private void loadModule() {
        new Thread(() -> {
            boolean root = false;
            RootModuleInstaller.State st = new RootModuleInstaller.State();
            try {
                root = WirelessDebugHelper.hasRoot();
                if (root) st = RootModuleInstaller.state(this);
            } catch (Throwable ignored) {
            }
            final RootModuleInstaller.State f = st;
            final boolean fr = root;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                renderModule(f, fr);
            });
        }, "ik-module").start();
    }

    private void renderModule(RootModuleInstaller.State st, boolean root) {
        if (modCard == null) return;
        modCard.removeAllViews();
        TextView title = new TextView(this);
        title.setText(I18n.t("安全模块（") + RootModuleInstaller.MOD_ID + "）");
        title.setTextSize(12);
        title.setTextColor(Tools.subTextColor(this));
        modCard.addView(title);

        TextView head = new TextView(this);
        boolean on = st != null && st.installed;
        head.setText(st == null ? I18n.t("读取中…") : (on ? "✓ " + st.summary(this) : I18n.t("未安装")));
        head.setTextSize(15);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(on ? 0xFF22C55E : Tools.textColor(this));
        head.setPadding(0, dp(6), 0, 0);
        modCard.addView(head);

        TextView note = new TextView(this);
        note.setText(I18n.t("模块只做三件事：建 /data/adb/ik_shield、记安装时间与机型、开机后写一份状态。不改系统分区、不 hook 任何进程、不动 SELinux —— 卸掉就干净了。"));
        note.setTextSize(11);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(0, dp(6), 0, 0);
        modCard.addView(note);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView inst = UiKit.button(this, on ? I18n.t("重新安装") : I18n.t("安装模块"), true, () -> {
            if (!WirelessDebugHelper.hasRoot()) {
                UiKit.sheet(this, I18n.t("需要 root"),
                        I18n.t("安装模块要写 /data/adb，必须有 root。现在只有 Shizuku 的话最高只能到 S1（路径接管），")
                                + I18n.t("网关照样管 IK 自己发起的命令。"),
                        I18n.t("知道了"), null, null, null);
                return;
            }
            UiKit.sheet(this, I18n.t("安装安全模块"),
                    I18n.t("会通过 Magisk / KernelSU / APatch 依次尝试安装，全失败再退回直接写模块目录。安装后需要重启才生效。"),
                    I18n.t("开始安装"), this::doInstallModule, I18n.t("取消"), null);
        });
        inst.setEnabled(root);
        inst.setAlpha(root ? 1f : 0.5f);
        row.addView(inst, new LinearLayout.LayoutParams(0, dp(46), 1));
        if (on) {
            TextView rm = UiKit.button(this, I18n.t("移除"), false, () -> UiKit.sheet(this, I18n.t("移除安全模块"),
                    I18n.t("会删掉模块目录与 /data/adb/ik_shield，重启后彻底生效。"),
                    I18n.t("移除"), this::doRemoveModule, I18n.t("取消"), null));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, dp(46), 1);
            rlp.leftMargin = dp(10);
            row.addView(rm, rlp);
        }
        modCard.addView(row, topGap(10));
    }

    private void doInstallModule() {
        final android.app.Dialog d = UiKit.progress(this, I18n.t("正在安装安全模块…"));
        new Thread(() -> {
            String msg;
            try {
                msg = RootModuleInstaller.install(this);
            } catch (Throwable t) {
                msg = I18n.t("安装异常：") + P0.errorText(t);
            }
            final String f = msg;
            runOnUiThread(() -> {
                if (d != null) try { d.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                UiKit.sheet(this, I18n.t("安装结果"), f, I18n.t("知道了"), null, null, null);
                loadModule();
                loadTier();
            });
        }, "ik-module-install").start();
    }

    private void doRemoveModule() {
        final android.app.Dialog d = UiKit.progress(this, I18n.t("正在移除…"));
        new Thread(() -> {
            String msg;
            try {
                msg = RootModuleInstaller.uninstall(this);
            } catch (Throwable t) {
                msg = I18n.t("移除异常：") + P0.errorText(t);
            }
            final String f = msg;
            runOnUiThread(() -> {
                if (d != null) try { d.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                P2.toast(this, f);
                loadModule();
                loadTier();
            });
        }, "ik-module-remove").start();
    }

    // ================================================================ 网关

    private void renderGate() {
        if (gateCard == null) return;
        gateCard.removeAllViews();

        TextView title = new TextView(this);
        title.setText(I18n.t("命令网关"));
        title.setTextSize(12);
        title.setTextColor(Tools.subTextColor(this));
        gateCard.addView(title);

        TextView desc = new TextView(this);
        desc.setText(I18n.t("IK 自己发起的 root / Shizuku 命令都会先过这里分级。只读命令直接放行；改包状态记一条审计；动系统分区、格式化、刷机这类毁灭级一律拒绝。"));
        desc.setTextSize(11);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(dp(3), 1f);
        desc.setPadding(0, dp(4), 0, 0);
        gateCard.addView(desc);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(10), 0, 0);

        final TextView strictChip = UiKit.chip(this,
                I18n.t("严格模式 · ") + (CommandGate.strict(this) ? I18n.t("开") : I18n.t("关")),
                CommandGate.strict(this) ? 0xFFEF4444 : Tools.accentColor(this));
        strictChip.setOnClickListener(v -> {
            boolean next = !CommandGate.strict(this);
            CommandGate.setStrict(this, next);
            strictChip.setText(I18n.t("严格模式 · ") + (next ? "开" : "关"));
            strictChip.setTextColor(next ? 0xFFFFFFFF : Tools.textColor(this));
            strictChip.setBackground(next ? Tools.tintPill(this, 0xFFEF4444, 20) : Tools.tintPill(this, 0xFF334155, 20));
            P2.toast(this, next ? I18n.t("严格模式已开：HIGH 级命令也会被拦") : I18n.t("严格模式已关：HIGH 级放行并记审计"));
        });
        chips.addView(strictChip);

        final TextView extremeChip = UiKit.chip(this,
                I18n.t("毁灭级 · ") + (CommandGate.allowExtreme(this) ? I18n.t("允许") : I18n.t("禁止")),
                CommandGate.allowExtreme(this) ? 0xFFEF4444 : 0xFF22C55E);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = dp(8);
        extremeChip.setOnClickListener(v -> {
            if (CommandGate.allowExtreme(this)) {
                CommandGate.setAllowExtreme(this, false);
                extremeChip.setText(I18n.t("毁灭级 · 禁止"));
                extremeChip.setTextColor(0xFF22C55E);
                P2.toast(this, I18n.t("已恢复禁止毁灭级命令"));
                return;
            }
            UiKit.sheet(this, I18n.t("允许毁灭级命令？"),
                    I18n.t("会放开格式化分区、写 boot、清 recovery、加载内核模块这类不可恢复的操作。IK 自己是永远不会对这些命令自动放行的，只有你在这个开关打开期间、每条命令单独确认才会执行。"),
                    I18n.t("我明白，打开"), () -> {
                        CommandGate.setAllowExtreme(this, true);
                        extremeChip.setText(I18n.t("毁灭级 · 允许"));
                        extremeChip.setTextColor(0xFFEF4444);
                        P2.toast(this, I18n.t("已允许毁灭级（仍然每条单独确认）"));
                    }, I18n.t("取消"), null);
        });
        chips.addView(extremeChip, clp);
        gateCard.addView(chips);

        TextView counts = new TextView(this);
        counts.setText(I18n.t("审计统计：HIGH ") + CommandGate.count(this, "HIGH")
                + " · EXTREME " + CommandGate.count(this, "EXTREME")
                + " · MEDIUM " + CommandGate.count(this, "MEDIUM"));
        counts.setTextSize(11);
        counts.setTextColor(Tools.subTextColor(this));
        counts.setPadding(0, dp(10), 0, 0);
        gateCard.addView(counts);

        LinearLayout frow = new LinearLayout(this);
        frow.setOrientation(LinearLayout.HORIZONTAL);
        frow.setPadding(0, dp(10), 0, 0);
        final String[][] filters = {{"", I18n.t("全部")}, {"HIGH", "HIGH"}, {"EXTREME", "EXTREME"}, {"MEDIUM", "MEDIUM"}};
        for (int i = 0; i < filters.length; i++) {
            final String key = filters[i][0];
            boolean on = logFilter.equals(key);
            TextView chip = UiKit.chip(this, filters[i][1],
                    on ? Tools.accentColor(this) : 0xFF334155);
            if (i > 0) {
                LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(-2, -2);
                lp0.leftMargin = dp(6);
                frow.addView(chip, lp0);
            } else {
                frow.addView(chip);
            }
            chip.setOnClickListener(v -> {
                logFilter = key;
                renderGate();
            });
        }
        gateCard.addView(frow);

        // ---- 搜索行（5.5.154）：回车或点放大镜生效，避免每敲一个字就重建整页
        LinearLayout srow = new LinearLayout(this);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        srow.setPadding(0, dp(10), 0, 0);
        final EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint(I18n.t("搜命令关键词，比如包名、mount、pm"));
        search.setText(logQuery);
        search.setTextSize(11);
        search.setHintTextColor(Tools.subTextColor(this));
        search.setTextColor(Tools.textColor(this));
        search.setBackground(Tools.tintPill(this, 0xFF1E293B, 16));
        search.setPadding(dp(12), dp(6), dp(12), dp(6));
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                logQuery = search.getText().toString().trim();
                logShowAll = !logQuery.isEmpty();
                renderGate();
                return true;
            }
            return false;
        });
        srow.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        if (!logQuery.isEmpty()) {
            TextView reset = UiKit.chip(this, I18n.t("清空搜索"), 0xFF334155);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
            rlp.leftMargin = dp(8);
            reset.setOnClickListener(v -> {
                logQuery = "";
                renderGate();
            });
            srow.addView(reset, rlp);
        }
        gateCard.addView(srow);

        final int limit = logShowAll ? 60 : 8;
        List<String> log = CommandGate.recentFiltered(this, logFilter, logQuery, limit);
        final int hitTotal = CommandGate.countFiltered(this, logFilter, logQuery);
        if (log.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(logQuery.isEmpty()
                    ? (logFilter.isEmpty() ? I18n.t("还没有拦截或敏感操作记录。")
                        : I18n.t("这个级别最近 ") + CommandGate.KEEP_DAYS + I18n.t(" 天没有记录。"))
                    : I18n.t("没有包含「") + logQuery + I18n.t("」的记录。"));
            empty.setTextSize(11);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setPadding(0, dp(6), 0, 0);
            gateCard.addView(empty);
        } else {
            LinearLayout hrow = new LinearLayout(this);
            hrow.setGravity(Gravity.CENTER_VERTICAL);
            hrow.setPadding(0, dp(10), 0, dp(4));
            TextView head = new TextView(this);
            head.setText(I18n.t("显示 ") + log.size() + I18n.t(" / 共 ") + hitTotal + I18n.t(" 条")
                    + (logFilter.isEmpty() ? "" : " · " + logFilter)
                    + (logQuery.isEmpty() ? "" : I18n.t(" · 搜「") + logQuery + "」")
                    + I18n.t("　保留 ") + CommandGate.KEEP_DAYS + I18n.t(" 天"));
            head.setTextSize(11);
            head.setTextColor(Tools.textColor(this));
            hrow.addView(head, new LinearLayout.LayoutParams(0, -2, 1));
            if (hitTotal > limit) {
                TextView more = UiKit.chip(this, I18n.t("展开全部 ") + Math.min(hitTotal, 60), Tools.accentColor(this));
                more.setOnClickListener(v -> {
                    logShowAll = true;
                    renderGate();
                });
                hrow.addView(more);
            } else if (logShowAll && hitTotal > 8) {
                TextView less = UiKit.chip(this, I18n.t("收起"), 0xFF334155);
                less.setOnClickListener(v -> {
                    logShowAll = false;
                    renderGate();
                });
                hrow.addView(less);
            }
            gateCard.addView(hrow);
            for (String line : log) {
                TextView t = new TextView(this);
                t.setText(line);
                t.setTextSize(10);
                t.setTextColor(line.contains("EXTREME") ? 0xFFEF4444
                        : line.contains(I18n.t("拦截")) ? 0xFFF59E0B : Tools.subTextColor(this));
                t.setLineSpacing(dp(2), 1f);
                t.setPadding(dp(2), dp(3), dp(2), 0);
                gateCard.addView(t);
            }
        }

        // ---- 阻断箱：被拦下的命令，可对这一类操作放行一次
        List<String[]> blocked = CommandGate.blocked(this);
        if (!blocked.isEmpty()) {
            TextView bh = new TextView(this);
            bh.setText(I18n.t("等你决定的拦截 · ") + blocked.size() + I18n.t(" 条"));
            bh.setTextSize(11);
            bh.setTextColor(0xFFF59E0B);
            bh.setPadding(0, dp(14), 0, dp(4));
            gateCard.addView(bh);

            for (int i = 0; i < blocked.size() && i < 3; i++) {
                final String[] b = blocked.get(i);
                final String kind = b[0];
                final String risk = b[1];
                final String cmd = b[2];

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(Tools.liquidGlassCard(this, 16));

                TextView head = new TextView(this);
                head.setText(risk + " · " + b[3]);
                head.setTextSize(10);
                head.setTextColor(0xFFEF4444);
                row.addView(head);

                TextView c = new TextView(this);
                c.setText(cmd);
                c.setTextSize(11);
                c.setTextColor(Tools.textColor(this));
                c.setLineSpacing(dp(2), 1f);
                c.setPadding(0, dp(3), 0, dp(6));
                row.addView(c);

                if ("SHIELD_SELF".equals(kind)) {
                    TextView no = new TextView(this);
                    no.setText(I18n.t("这条动的是 IK 自己，没有放行选项。"));
                    no.setTextSize(10);
                    no.setTextColor(Tools.subTextColor(this));
                    row.addView(no);
                } else {
                    TextView once = UiKit.button(this, I18n.t("这一类操作放行一次"), false, () -> UiKit.sheet(this,
                            I18n.t(this, "放行一次？"),
                            I18n.t(this, "这一类操作只放行一次，15 分钟内重做那个功能才有效，执行完自动失效，照样写审计。")
                                    + I18n.t("具体这条命令不会自动重跑，你需要回去自己再点一次。"),
                            I18n.t(this, "放行一次"), () -> {
                                CommandGate.grantOnce(kind);
                                CommandGate.dropBlocked(this, kind, cmd);
                                P2.toast(this, I18n.t(this, "已放行一次，回去重做刚才那个操作即可"));
                                renderGate();
                            }, I18n.t(this, "算了"), null));
                    row.addView(once, topGap(4, 38));
                }
                gateCard.addView(row, topGap(6));
            }

            TextView bn = new TextView(this);
            bn.setText(I18n.t("「放行一次」只放同一类操作、只放一次、15 分钟内有效；动 IK 自身的命令永远没有这个选项。"));
            bn.setTextSize(10);
            bn.setTextColor(Tools.subTextColor(this));
            bn.setLineSpacing(dp(2), 1f);
            bn.setPadding(0, dp(6), 0, 0);
            gateCard.addView(bn);
        }

        LinearLayout act = new LinearLayout(this);
        act.setOrientation(LinearLayout.HORIZONTAL);
        TextView export = UiKit.button(this, I18n.t("导出审计"), false, this::showExport);
        act.addView(export, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView clear = UiKit.button(this, I18n.t("清空审计"), false, () -> UiKit.sheet(this, I18n.t("清空审计"),
                I18n.t("只清掉展示用的日志，不会改变任何开关状态。"),
                I18n.t("清空"), () -> {
                    CommandGate.clearLog(this);
                    renderGate();
                }, I18n.t("取消"), null));
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(0, dp(42), 1);
        clp2.leftMargin = dp(10);
        act.addView(clear, clp2);
        gateCard.addView(act, topGap(10));

        // ---- 每周静默巡检
        LinearLayout sweepRow = new LinearLayout(this);
        sweepRow.setGravity(Gravity.CENTER_VERTICAL);
        sweepRow.setPadding(0, dp(12), 0, 0);
        final TextView sweepChip = UiKit.chip(this,
                I18n.t("每周巡检 · ") + (SecuritySweep.enabled(this) ? I18n.t("开") : I18n.t("关")),
                SecuritySweep.enabled(this) ? 0xFF22C55E : 0xFF334155);
        sweepChip.setOnClickListener(v -> {
            boolean next = !SecuritySweep.enabled(this);
            SecuritySweep.setEnabled(this, next);
            P2.toast(this, next ? I18n.t("已开：每 7 天后台扫一次，只有高危才通知") : I18n.t("已关：不再后台巡检"));
            renderGate();
        });
        sweepRow.addView(sweepChip);
        TextView sweepNote = new TextView(this);
        sweepNote.setText(I18n.t("上次：") + SecuritySweep.lastText(this) + I18n.t("　只通知高风险，不弹窗、不卸载"));
        sweepNote.setTextSize(10);
        sweepNote.setTextColor(Tools.subTextColor(this));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1);
        slp.leftMargin = dp(8);
        sweepRow.addView(sweepNote, slp);
        TextView sweepNow = UiKit.chip(this, I18n.t("立即巡检"), Tools.accentColor(this));
        sweepNow.setOnClickListener(v -> {
            SecuritySweep.runNow(this, false);
            P2.toast(this, I18n.t("已在后台巡检，跑完回这一页看结果"));
            DiagLog.mark(I18n.t("安全中心"), "sweep-now", "manual");
        });
        sweepRow.addView(sweepNow);
        gateCard.addView(sweepRow);
    }

    private void showExport() {
        final String text = CommandGate.exportText(this);
        int lines = text.split("\n").length;
        UiKit.sheet(this, I18n.t("导出审计"),
                I18n.t("共 ") + lines + I18n.t(" 行，保留最近 ") + CommandGate.KEEP_DAYS + I18n.t(" 天。")
                        + I18n.t("复制可以直接贴给别人；存成文件可以存到「下载」，文件管理器和电脑连 USB 都能直接看到。"),
                I18n.t("复制"), () -> {
                    P2.copy(this, I18n.t("命令网关审计"), text);
                    P2.toast(this, I18n.t("已复制到剪贴板"));
                },
                I18n.t("存成文件"), () -> chooseWhere(text));
    }

    /** 5.5.154：私有目录在 Android 11+ 用系统文件管理器基本进不去，改成存公共「下载」或让用户自己选。 */
    private void chooseWhere(final String text) {
        UiKit.sheet(this, I18n.t("存到哪里"),
                I18n.t("「下载/IK」：文件管理器、电脑连 USB 都能直接看到。")
                        + I18n.t("另存到：自己挑任意位置（网盘、U 盘、社交软件都能收）。"),
                I18n.t("存到「下载」"), () -> saveAuditPublic(text),
                I18n.t("另存到…"), () -> saveAuditSaf(text));
    }

    private String auditName() {
        return "ik-audit-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA)
                .format(new Date()) + ".txt";
    }

    /** 存公共下载目录：API29+ 走 MediaStore（不需要存储权限）；更低版本写 Download/IK，失败自动转「另存到…」。 */
    private void saveAuditPublic(String text) {
        final String name = auditName();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/IK");
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new java.io.IOException(I18n.t("系统没有给出写入位置"));
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new java.io.IOException(I18n.t("打不开写入流"));
                try {
                    os.write(text.getBytes("UTF-8"));
                } finally {
                    os.close();
                }
                P2.toast(this, I18n.t("已存到「下载/IK/") + name + I18n.t("」，文件管理器能看到"));
                DiagLog.mark(I18n.t("安全中心"), "audit-export", "MediaStore:" + uri);
                return;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "IK");
            if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException(I18n.t("建目录失败"));
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            try {
                fos.write(text.getBytes("UTF-8"));
            } finally {
                fos.close();
            }
            P2.toast(this, I18n.t("已存到 ") + f.getAbsolutePath());
            DiagLog.mark(I18n.t("安全中心"), "audit-export", f.getAbsolutePath());
        } catch (Throwable t) {
            P2.toast(this, I18n.t("存到「下载」失败：") + P0.errorText(t) + I18n.t("，改用自己选位置"));
            saveAuditSaf(text);
        }
    }

    /** 系统「另存为」面板（SAF），任何版本都不需要权限。 */
    private void saveAuditSaf(String text) {
        pendingAudit = text == null ? "" : text;
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TITLE, auditName());
            startActivityForResult(i, REQ_AUDIT_SAF);
        } catch (Throwable t) {
            pendingAudit = "";
            P2.toast(this, I18n.t("打不开保存面板：") + P0.errorText(t));
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_AUDIT_SAF) return;
        final String text = pendingAudit == null ? "" : pendingAudit;
        pendingAudit = "";
        if (res != RESULT_OK || data == null || data.getData() == null) {
            P2.toast(this, I18n.t("已取消保存"));
            return;
        }
        try {
            OutputStream os = getContentResolver().openOutputStream(data.getData());
            if (os == null) throw new java.io.IOException(I18n.t("打不开目标文件"));
            try {
                os.write(text.getBytes("UTF-8"));
            } finally {
                os.close();
            }
            P2.toast(this, I18n.t("已保存到你选的位置"));
            DiagLog.mark(I18n.t("安全中心"), "audit-saf", data.getData().toString());
        } catch (Throwable t) {
            P2.toast(this, I18n.t("保存失败：") + P0.errorText(t));
        }
    }

    // ================================================================ 风险评分

    private void scan() {
        if (list == null || scanning) return;
        scanning = true;
        list.removeAllViews();
        highBig.setText("…");
        summary.setText(I18n.t("正在后台按权限组合打分，安装较多时约需几秒…"));
        if (scanBtn != null) {
            scanBtn.setEnabled(false);
            scanBtn.setAlpha(0.55f);
            scanBtn.setText(I18n.t("扫描中…"));
        }
        DiagLog.mark(I18n.t("安全中心"), "scan-start", P2.widthDp(this) + "dp");
        new Thread(() -> {
            List<AppRiskScanner.Item> risky = new ArrayList<>();
            int total = 0;
            String err = null;
            try {
                PackageManager pm = getPackageManager();
                total = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS).size();
                risky = AppRiskScanner.scanInstalled(this, AppRiskScanner.MID);
            } catch (Throwable t) {
                err = P0.errorText(t);
            }
            final List<AppRiskScanner.Item> fr = risky;
            final int ft = total;
            final String fe = err;
            runOnUiThread(() -> renderScan(fr, ft, fe));
        }, "security-scan").start();
    }

    private void renderScan(List<AppRiskScanner.Item> risky, int total, String err) {
        scanning = false;
        if (isFinishing()) return;
        if (scanBtn != null) {
            scanBtn.setEnabled(true);
            scanBtn.setAlpha(1f);
            scanBtn.setText(I18n.t("重新扫描"));
        }
        if (err != null) {
            highBig.setText("—");
            summary.setText(I18n.t("扫描没有完成：") + err);
            P2.error(this, I18n.t("扫描失败"), I18n.t("读取应用列表被系统拒绝或超时。可重试，或在系统设置里允许本应用查询已安装应用。"), this::scan);
            DiagLog.e(I18n.t("安全中心"), "scan", new Exception(err));
            return;
        }
        int high = 0;
        for (AppRiskScanner.Item it : risky) if (it.score >= AppRiskScanner.HIGH) high++;

        highBig.setText(String.valueOf(high));
        summary.setText(I18n.t("已扫描 ") + total + I18n.t(" 个应用 · 评分≥") + AppRiskScanner.HIGH + I18n.t(" 的 ")
                + high + I18n.t(" 个 · 下面只列前 12 个"));

        StringBuilder rep = new StringBuilder();
        rep.append(I18n.t("IK工具箱 · 安全中心报告\n"))
                .append(I18n.t("设备：")).append(P0.deviceSummary()).append('\n')
                .append(I18n.t("时间：")).append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                        .format(new Date())).append('\n');
        if (tierInfo != null) {
            rep.append(I18n.t("档位：")).append(tierInfo.headline()).append(" —— ").append(tierInfo.promise()).append('\n');
        }
        if (selfResult != null) {
            rep.append(I18n.t("自检：")).append(selfResult.headline()).append('\n');
        }
        rep.append(I18n.t("已扫描：")).append(total).append(I18n.t(" 个应用\n"))
                .append(I18n.t("高风险（≥")).append(AppRiskScanner.HIGH).append(I18n.t(" 分）：")).append(high).append(I18n.t(" 个\n\n"));

        for (int i = 0; i < risky.size() && i < 12; i++) {
            AppRiskScanner.Item it = risky.get(i);
            LinearLayout row = UiKit.panel(this);
            row.setPadding(dp(15), dp(12), dp(15), dp(12));
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText(it.name);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(Tools.textColor(this));
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            top.addView(UiKit.chip(this, it.score + (I18n.isEn(this) ? " pts · " : I18n.t(" 分 · "))
                    + it.levelText(this), it.color()));
            row.addView(top);
            TextView pkg = new TextView(this);
            pkg.setText(it.pkg);
            pkg.setTextSize(11);
            pkg.setTextColor(Tools.subTextColor(this));
            pkg.setPadding(0, dp(4), 0, 0);
            row.addView(pkg);
            if (!it.reasons.isEmpty()) {
                TextView why = new TextView(this);
                why.setText(it.reasonText(this));
                why.setTextSize(11);
                why.setTextColor(it.color());
                why.setLineSpacing(dp(2), 1f);
                why.setPadding(0, dp(6), 0, 0);
                row.addView(why);
            }
            row.setOnClickListener(v -> UiKit.sheet(this, it.name,
                    AppRiskScanner.report(it, this) + I18n.t("\n\n这一步只看不删：要卸载请自己去系统设置的「应用」里操作。"),
                    I18n.t("去应用信息"), () -> {
                        try {
                            startActivity(new android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:" + it.pkg)));
                        } catch (Throwable t) {
                            P2.toast(this, I18n.t("打不开应用信息：") + P0.errorText(t));
                        }
                    }, I18n.t("关闭"), null));
            list.addView(row, topGap(8));
            rep.append(i + 1).append(". ").append(it.name).append(" (").append(it.pkg).append(") · ")
                    .append(it.score).append(I18n.t(" 分\n   ")).append(it.reasonText()).append('\n');
        }

        if (risky.isEmpty()) {
            LinearLayout okBox = UiKit.panel(this);
            TextView ok = new TextView(this);
            ok.setText(I18n.t("没有评分达到 ") + AppRiskScanner.MID + I18n.t(" 分的应用。"));
            ok.setTextSize(13);
            ok.setTextColor(0xFF22C55E);
            okBox.addView(ok);
            list.addView(okBox, new LinearLayout.LayoutParams(-1, -2));
            rep.append(I18n.t("没有评分达到 ")).append(AppRiskScanner.MID).append(I18n.t(" 分的应用。\n"));
        }

        rep.append(I18n.t("\n说明：这是按权限组合、无障碍服务、隐藏图标、安装来源做的启发式打分，不是杀毒引擎；快递、输入法、银行类应用天然会拿很多权限。本报告只做可见化，不自动卸载、不上传。"));
        lastReport = rep.toString();
        AppRiskScanner.saveLast(this, I18n.t("最近一次：") + total + I18n.t(" 个应用 / 高风险 ") + high + " 个");
        updateShareReady();
        DiagLog.mark(I18n.t("安全中心"), "scan-done", total + " apps / " + risky.size() + " flagged");

        TextView note = new TextView(this);
        note.setText(I18n.t("说明：这是按权限组合、无障碍服务、隐藏图标、安装来源做的启发式打分，不是杀毒引擎；快递、输入法、银行类应用天然会拿很多权限。这里只做可见化，不自动卸载。"));
        note.setTextSize(11);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(dp(4), dp(16), dp(4), 0);
        list.addView(note);
    }

    private void updateShareReady() {
        if (shareBtn == null) return;
        boolean ready = !lastReport.isEmpty() || (tierInfo != null && selfResult != null);
        if (ready && lastReport.isEmpty()) {
            // 扫描还没回来时，先把档位+自检记进报告，扫完会覆盖
            StringBuilder sb = new StringBuilder(I18n.t("IK工具箱 · 安全中心\n"));
            if (tierInfo != null) sb.append(I18n.t("档位：")).append(tierInfo.headline()).append('\n');
            if (selfResult != null) sb.append(I18n.t("自检：")).append(selfResult.headline()).append('\n');
            sb.append(I18n.t("风险评分尚未完成。"));
            lastReport = sb.toString();
        }
        shareBtn.setEnabled(true);
        shareBtn.setAlpha(1f);
    }

    // ================================================================

    private LinearLayout.LayoutParams topGap(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(top);
        return lp;
    }

    private LinearLayout.LayoutParams topGap(int top, int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,
                height > 0 ? dp(height) : height);
        lp.topMargin = dp(top);
        return lp;
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
