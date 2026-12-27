package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/**
 * 崩溃记录。
 *
 * 原来堆栈只写进 files/crash/last.txt，用户根本看不到，报 Bug 只能靠猜。
 * 这里把最近一次崩溃完整显示出来，可选/可复制/可分享/可清空。
 */
public class CrashLogActivity extends BaseActivity {

    private TextView body;
    private TextView stateTv;
    private TextView enBtn;
    private TextView stabilityBtn;
    private LinearLayout diagBox;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t("崩溃记录")));

        stateTv = new TextView(this);
        stateTv.setTextSize(12);
        stateTv.setTextColor(Tools.subTextColor(this));
        stateTv.setPadding(0, dp(6), 0, dp(10));
        root.addView(stateTv);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        btnRow.addView(btn(I18n.t("复制"), 0x3310B981, v -> copy()));
        btnRow.addView(btn(I18n.t("分享"), 0x3310B981, v -> share()));
        btnRow.addView(btn(I18n.t("清空"), 0x33EF4444, v -> clearAll()));
        root.addView(btnRow);

        // 5.5.111：留一个自助出口。英文界面真崩在渲染线程时（Java 抓不到），
        // 这里能一键切回中文并重启，不至于被卡在闪退循环里。
        LinearLayout btnRow2 = new LinearLayout(this);
        btnRow2.setGravity(Gravity.CENTER_VERTICAL);
        btnRow2.setPadding(0, dp(8), 0, 0);
        btnRow2.addView(btn(I18n.t("切回中文并重启"), 0x33F59E0B, v -> forceZh()));
        enBtn = btn(I18n.t("复制英文留档"), 0x3310B981, v -> copyEn());
        enBtn.setVisibility(android.view.View.GONE);
        btnRow2.addView(enBtn);
        root.addView(btnRow2);

        // 5.6.78：导出 + 解除稳定模式。
        // 导出＝把崩溃摘要、堆栈、状态行、英文漏词、诊断日志合成一个 txt，存到 Download/IK工具箱，
        // 再拉起系统分享面板，用户可以直接发给我，不用再截图对字。
        LinearLayout btnRow3 = new LinearLayout(this);
        btnRow3.setGravity(Gravity.CENTER_VERTICAL);
        btnRow3.setPadding(0, dp(8), 0, 0);
        btnRow3.addView(btn(I18n.t("导出诊断文件"), 0x3322C55E, v -> exportDiag()));
        // 5.6.79：英文自检。英文那条路上的偶发崩溃一直拿不到坐标，这里让 App 自己跑一遍
        // 五个页签，每翻一页落一次盘——崩在哪页，下次打开这页就能看到。
        LinearLayout btnRow4 = new LinearLayout(this);
        btnRow4.setGravity(Gravity.CENTER_VERTICAL);
        btnRow4.setPadding(0, dp(8), 0, 0);
        btnRow4.addView(btn(I18n.t("英文自检"), 0x334C6FFF, v -> startEnProbe()));
        root.addView(btnRow4);

        // 5.6.80：诊断摘要改成键值两列。原来十几条状态全拼进一个 TextView，一堆 \n 挤在一起，
        // 既不好读也不好复制——这是被反复吐槽的「字挤成一坨」。现在一行一项，左键右值，
        // 超长的（兜底原因、崩溃摘要）最多占 3 行，点一下弹全文。
        diagBox = new LinearLayout(this);
        diagBox.setOrientation(LinearLayout.VERTICAL);
        diagBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        diagBox.setBackground(cardBg());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = dp(10);
        root.addView(diagBox, dlp);
        LinearLayout.LayoutParams stLp = null;
        stabilityBtn = btn(I18n.t("解除稳定模式"), 0x33F59E0B, v -> unlockStability());
        btnRow3.addView(stabilityBtn);
        root.addView(btnRow3);

        body = new TextView(this);
        body.setTextSize(11.5f);
        body.setTextColor(Tools.textColor(this));
        body.setTextIsSelectable(true);
        body.setPadding(dp(14), dp(12), dp(14), dp(12));
        body.setBackground(cardBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        root.addView(body, lp);

        setContentView(sv);
        refresh();
    }

    private void refresh() {
        String text = CrashLogger.last(this);
        File dir = new File(getFilesDir(), "crash");
        int n = 0;
        File[] fs = dir.listFiles();
        if (fs != null) n = fs.length;
        if (text == null || text.trim().isEmpty()) {
            stateTv.setText(I18n.t("还没有崩溃记录。当前运行正常，这条链路只在对端真的崩过一次之后才有内容。"));
            body.setText(I18n.t("（空）"));
        } else {
            String first = text.contains("\n") ? text.substring(0, text.indexOf('\n')) : text;
            stateTv.setText(I18n.t("最近一次崩溃：") + first.replace("time: ", "")
                    + I18n.t("\n目录文件数 ") + n + I18n.t("（只留最近 3 份，不上传）"));
            body.setText(text);
        }
        // 5.6.80：状态区改成键值行渲染
        if (diagBox != null) diagBox.removeAllViews();
        addKv("启动闸门", safe(() -> LicenseActivity.GateTrace.describe(this)), false);
        addKv("卡密页", safe(() -> LicenseActivity.GateGuard.describe(this)), true);
        addKv("口令审计通道", safe(() -> AdminBridge.nativeAuditOff(this)
                ? I18n.t("native 已降级（改用 Java 链）") : I18n.t("native 正常")), false);
        addKv("闸门兜底", safe(() -> {
            String gk = GateKeeper.lastLaunch();
            return gk == null || gk.isEmpty() ? I18n.t("本次没有触发") : gk;
        }), true);
        addKv("英文漏词", safe(() -> I18n.misses().size() + I18n.t(" 条")), false);
        addKv("冷启动", safe(() -> Boot.describe(this)), false);
        addKv("英文自检", safe(() -> Probe.describe(this)), true);
        addKv("坏链通知", safe(() -> LinkWatch.notifyState(this)), false);
        addKv("稳定模式", safe(() -> {
            String st = Stability.describe(this);
            return st == null || st.isEmpty() ? I18n.t("未开启") : st;
        }), true);
        addKv("崩溃摘要", safe(() -> {
            String sum = Stability.summary(this);
            if (sum == null || sum.trim().isEmpty()) return "";
            int cut = sum.indexOf("--- ");
            return (cut > 0 ? sum.substring(0, cut) : sum).trim();
        }), true);
        if (diagBox != null && diagBox.getChildCount() == 0) diagBox.setVisibility(View.GONE);
        String en = readCrash("last_en.txt");
        if (enBtn != null) enBtn.setVisibility(en.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
        if (!en.isEmpty()) {
            stateTv.setText(stateTv.getText() + I18n.t("\n另有英文界面崩溃留档 last_en.txt（安全模式自动回落前存下的那份）"));
        }
        if (stabilityBtn != null) {
            boolean locked = false;
            try { locked = Stability.isLocked(this); } catch (Throwable ignored) {}
            stabilityBtn.setVisibility(locked ? View.VISIBLE : View.GONE);
        }
    }

    private interface Getter { String get() throws Throwable; }

    /** 任何一条状态取值抛异常都不许影响整页渲染。 */
    private String safe(Getter g) {
        try {
            String v = g.get();
            return v == null ? "" : v;
        } catch (Throwable t) {
            return I18n.t("读取失败");
        }
    }

    /** 一行「键 : 值」。空值直接跳过（不占一行空白）。长文本最多 3 行，点击看全文。 */
    private void addKv(String k, String v, boolean longText) {
        if (diagBox == null || v == null) return;
        String val = v.trim();
        if (val.isEmpty()) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView kt = new TextView(this);
        kt.setText(I18n.t(k));
        kt.setTextSize(11f);
        kt.setTextColor(Tools.subTextColor(this));
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(dp(84), -2);
        kt.setLayoutParams(klp);
        row.addView(kt);

        TextView vt = new TextView(this);
        vt.setText(val);
        vt.setTextSize(12f);
        vt.setTextColor(Tools.textColor(this));
        vt.setMaxLines(longText ? 3 : 2);
        vt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        vt.setTextIsSelectable(true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, -2, 1f);
        vt.setLayoutParams(vlp);
        if (longText || val.length() > 40) {
            vt.setOnClickListener(x -> new android.app.AlertDialog.Builder(this)
                    .setTitle(k)
                    .setMessage(val)
                    .setPositiveButton(I18n.t("复制"), (d, w) -> {
                        try {
                            android.content.ClipboardManager cm =
                                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_kv", val));
                            toast(I18n.t("已复制"));
                        } catch (Throwable ignored) {}
                    })
                    .setNegativeButton(I18n.t("关闭"), null)
                    .show());
        }
        row.addView(vt);
        diagBox.addView(row);
    }

    /** 读 crash 目录下指定文件，没有就返回空串 */
    private String readCrash(String name) {
        try {
            File f = new File(new File(getFilesDir(), "crash"), name);
            if (!f.exists()) return "";
            byte[] b = new byte[(int) Math.min(f.length(), 64 * 1024)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int off = 0, r;
                while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
                return new String(b, 0, off, "UTF-8");
            }
        } catch (Throwable t) {
            return "";
        }
    }

    /** 一键回落中文并重启到主界面 */
    private void forceZh() {
        try {
            I18n.setEn(this, false);
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            finish();
            toast(I18n.t("已切回中文，正在重启界面"));
        } catch (Throwable t) {
            toast(I18n.t("切换失败：") + t);
        }
    }

    private boolean isLockedNow() {
        try { return Stability.isLocked(this); } catch (Throwable t) { return false; }
    }

    /** 5.6.79：跑一轮英文自检。 */
    private void startEnProbe() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t("英文自检"))
                .setMessage(I18n.t("会强制切到英文，自动依次打开 5 个页签（每页约 1.4 秒），全程 8 秒左右，结束后自动切回原语言。"
                        + "如果某一页把 App 搞崩了，下次打开这一页会写明「中断在第几步、哪一页」，那就是崩溃点。要开始吗？")
                        + (isLockedNow() ? "\n\n" + I18n.t("注意：当前在稳定模式下（动效与背景模糊已关），自检环境与正常使用时不同，"
                        + "通过也不代表正常模式一定不崩。建议解除稳定模式后再跑一次。") : ""))
                .setPositiveButton(I18n.t("开始自检"), (d, w) -> {
                    Probe.clearFail(this);
                    Probe.begin(this);
                    try {
                        Intent i = new Intent(this, MainActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(i);
                    } catch (Throwable t) {
                        Probe.cancel(this);
                        toast(I18n.t("启动失败：") + t);
                    }
                    finish();
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    /** 5.6.78：一键导出诊断文件并拉起分享面板。 */
    private void exportDiag() {
        toast(I18n.t("正在导出…"));
        final android.content.Context ctx = this;
        new Thread(() -> {
            File f = null;
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("IK 工具箱 诊断导出\n");
                String ver = "?";
                try {
                    android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                    ver = pi.versionName + " (" + pi.versionCode + ")";
                } catch (Throwable ignored) {}
                sb.append("版本：").append(ver).append("\n");
                sb.append("时间：").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                        java.util.Locale.CHINA).format(new java.util.Date())).append("\n");
                sb.append("机型：").append(android.os.Build.MODEL).append(" / sdk ")
                        .append(android.os.Build.VERSION.SDK_INT).append("\n");
                sb.append("语言：").append(I18n.isEn(this) ? "en" : "zh").append("\n\n");

                String probe = Probe.describe(this);
                if (probe != null && !probe.trim().isEmpty()) {
                    sb.append("==== 英文自检 ====\n").append(probe.trim()).append("\n\n");
                }
                String sum = Stability.summary(this);
                if (!sum.trim().isEmpty()) sb.append("==== 崩溃摘要 ====\n").append(sum.trim()).append("\n\n");
                String crash = CrashLogger.last(this);
                if (!crash.trim().isEmpty()) sb.append("==== 崩溃堆栈 ====\n").append(crash.trim()).append("\n\n");
                sb.append("==== 状态 ====\n").append(stateTv == null ? "" :
                        stateTv.getText().toString()).append("\n\n");
                java.util.List<String> miss = I18n.misses();
                if (!miss.isEmpty()) {
                    sb.append("==== 英文漏词 (").append(miss.size()).append(") ====\n");
                    for (String x : miss) sb.append(x).append("\n");
                    sb.append("\n");
                }
                try {
                    String tail = DiagLog.tail(8000);
                    if (tail != null && !tail.trim().isEmpty()) {
                        sb.append("==== 诊断日志 tail ====\n").append(tail.trim()).append("\n");
                    }
                } catch (Throwable ignored) {}

                File dir = FileStore.publicDir(this);
                if (dir == null || !FileStore.writable(dir)) dir = FileStore.outDir(this);
                if (dir != null && !dir.exists()) dir.mkdirs();
                String name = "IK-诊断-" + new java.text.SimpleDateFormat("MMdd-HHmmss",
                        java.util.Locale.CHINA).format(new java.util.Date()) + ".txt";
                f = new File(dir, name);
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    out.write(sb.toString().getBytes("UTF-8"));
                }
            } catch (Throwable t) {
                f = null;
            }
            final File outFile = f;
            runOnUiThread(() -> {
                if (outFile == null) {
                    toast(I18n.t("导出失败：写文件被拒"));
                    return;
                }
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    android.net.Uri u = IkFileProvider.uriFor(ctx, outFile);
                    if (u != null) {
                        i.putExtra(Intent.EXTRA_STREAM, u);
                        i.setClipData(ClipData.newRawUri("diag", u));
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                    i.putExtra(Intent.EXTRA_SUBJECT, I18n.t("IK 工具箱 诊断"));
                    startActivity(Intent.createChooser(i, I18n.t("导出诊断文件")));
                    toast(I18n.t("已导出：") + outFile.getName());
                } catch (Throwable t) {
                    toast(I18n.t("文件已保存：") + outFile.getAbsolutePath());
                }
            });
        }, "ik-diag-export").start();
    }

    /** 5.6.78：解除稳定模式（清计数、恢复自动任务与动效）。 */
    private void unlockStability() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t("解除稳定模式"))
                .setMessage(I18n.t("解除后恢复动效与自动后台任务。如果 App 又开始闪退，会再次自动进入稳定模式。继续？"))
                .setPositiveButton(I18n.t("解除"), (d, w) -> {
                    Stability.unlock(this);
                    refresh();
                    toast(I18n.t("已解除稳定模式"));
                })
                .setNegativeButton(I18n.t("取消"), null).show();
    }

    private void copyEn() {
        String text = readCrash("last_en.txt");
        if (text.trim().isEmpty()) { toast(I18n.t("没有英文留档")); return; }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_crash_en", text));
            toast(I18n.t("已复制英文留档"));
        } catch (Throwable t) {
            toast(I18n.t("复制失败"));
        }
    }

    private void copy() {
        String text = CrashLogger.last(this);
        if (text == null || text.trim().isEmpty()) text = stateTv.getText().toString();
        if (text == null || text.trim().isEmpty()) { toast(I18n.t("没有可复制的记录")); return; }
        // 5.6.74：把英文漏词一起附在末尾，用户复制一次就是把「堆栈 + 闸门状态 + 漏词清单」全拿走
        try {
            java.util.List<String> m = I18n.misses();
            if (!m.isEmpty()) {
                StringBuilder sb = new StringBuilder(text);
                sb.append("\n\n==== i18n-miss (").append(m.size()).append(") ====\n");
                for (String x : m) sb.append(x).append("\n");
                text = sb.toString();
            }
        } catch (Throwable ignored) {}
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_crash", text));
            toast(I18n.t("已复制完整堆栈"));
        } catch (Throwable t) {
            toast(I18n.t("复制失败"));
        }
    }

    private void share() {
        String text = CrashLogger.last(this);
        if (text == null || text.trim().isEmpty()) { toast(I18n.t("没有可分享的记录")); return; }
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, I18n.t("IK 工具箱 崩溃记录"));
            i.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(i, I18n.t("分享崩溃记录")));
        } catch (Throwable t) {
            toast(I18n.t("没有可用的分享目标"));
        }
    }

    private void clearAll() {
        new android.app.AlertDialog.Builder(this)
                .setMessage(I18n.t("会删掉本机所有崩溃记录，删了不能恢复。继续？"))
                .setPositiveButton(I18n.t("清空"), (d, w) -> {
                    CrashLogger.clear(this);
                    refresh();
                    toast(I18n.t("已清空"));
                })
                .setNegativeButton(I18n.t("取消"), null).show();
    }

    private TextView btn(String label, int bg, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12.5f);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        t.setBackground(pillBg(bg));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private android.graphics.drawable.GradientDrawable cardBg() {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(14));
        g.setColor(Tools.cardColor(this));
        return g;
    }

    private android.graphics.drawable.GradientDrawable pillBg(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(20));
        g.setColor(color);
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
