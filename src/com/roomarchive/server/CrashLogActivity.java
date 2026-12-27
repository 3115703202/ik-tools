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
        // 5.6.71：把「本次冷启动闸门怎么判的」也摆在这一页。
        // 「还是不弹卡密」这种问题原来是纯猜——现在这里直接写清楚是 GATE（拦了）、
        // PASS（有可用本体卡所以放行）还是 BYPASS（逃生口放行中），一眼能定位。
        try {
            stateTv.setText(stateTv.getText() + I18n.t("\n启动闸门：") + LicenseActivity.GateTrace.describe(this));
        } catch (Throwable ignored) {}
        // 5.6.72：把两条最容易「看不见」的状态也摆出来——
        // 卡密页自己有没有起不来（失败几次、是否已自动放行），以及口令审计的 native 通道是不是已经降级。
        try {
            stateTv.setText(stateTv.getText() + I18n.t("\n卡密页：") + LicenseActivity.GateGuard.describe(this));
        } catch (Throwable ignored) {}
        try {
            stateTv.setText(stateTv.getText() + I18n.t("\n口令审计通道：")
                    + (AdminBridge.nativeAuditOff(this) ? I18n.t("native 已降级（改用 Java 链）") : I18n.t("native 正常")));
        } catch (Throwable ignored) {}
        // 5.6.74：闸门现在由 Application 层兜底，这里把「最近一次是谁触发的兜底」也写出来，
        // 以及英文模式在本进程里累积的漏词条数——英文残留到底还剩多少，不用再靠我猜。
        try {
            String gk = GateKeeper.lastLaunch();
            stateTv.setText(stateTv.getText() + I18n.t("\n闸门兜底：")
                    + (gk.isEmpty() ? I18n.t("本次没有触发") : gk));
        } catch (Throwable ignored) {}
        try {
            int miss = I18n.misses().size();
            String line = I18n.t("\n英文漏词：") + miss + I18n.t(" 条");
            if (miss > 0) line = line + I18n.t("（切英文点一圈页面后点「复制」，漏词会一起带上）");
            stateTv.setText(stateTv.getText() + line);
        } catch (Throwable ignored) {}
        try {
            String boot = Boot.describe(this);
            if (!boot.isEmpty()) stateTv.setText(stateTv.getText() + I18n.t("\n冷启动耗时：") + boot);
        } catch (Throwable ignored) {}
        String en = readCrash("last_en.txt");
        if (enBtn != null) enBtn.setVisibility(en.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
        if (!en.isEmpty()) {
            stateTv.setText(stateTv.getText() + I18n.t("\n另有英文界面崩溃留档 last_en.txt（安全模式自动回落前存下的那份）"));
        }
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
