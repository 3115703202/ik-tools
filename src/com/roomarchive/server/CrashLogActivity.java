package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.app.AlertDialog;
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
    private TextView archiveBtn;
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

        // 5.6.81：按钮从四排零散改成三排、按语义分组。
        // 原来第一排是「复制/分享/清空」——把「清空」和复制放一起，手滑一下证据就没了；
        // 导出、自检、解除稳定模式又各自独占一排，四行按钮加起来比正文还高。
        // 现在：取证一排、诊断一排、逃生一排。
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        btnRow.addView(btn(I18n.t("复制"), 0x3310B981, v -> copy()));
        btnRow.addView(btn(I18n.t("复制全部"), 0x338B5CF6, v -> copyAllDiag()));
        btnRow.addView(btn(I18n.t("分享"), 0x3310B981, v -> share()));
        root.addView(btnRow);

        LinearLayout btnRow3 = new LinearLayout(this);
        btnRow3.setGravity(Gravity.CENTER_VERTICAL);
        btnRow3.setPadding(0, dp(8), 0, 0);
        btnRow3.addView(btn(I18n.t("导出诊断文件"), 0x3322C55E, v -> exportDiag()));
        // 5.6.79：英文自检。英文那条路上的偶发崩溃一直拿不到坐标，这里让 App 自己跑一遍
        // 五个页签，每翻一页落一次盘——崩在哪页，下次打开这页就能看到。
        btnRow3.addView(btn(I18n.t("英文自检"), 0x334C6FFF, v -> startEnProbe()));
        enBtn = btn(I18n.t("复制英文留档"), 0x3310B981, v -> copyEn());
        enBtn.setVisibility(android.view.View.GONE);
        btnRow3.addView(enBtn);
        root.addView(btnRow3);

        // 5.5.111：留一个自助出口。英文界面真崩在渲染线程时（Java 抓不到），
        // 这里能一键切回中文并重启，不至于被卡在闪退循环里。
        // 清空挪到这一排最后、和两个逃生按钮放一起，不再和「复制」做邻居。
        LinearLayout btnRow2 = new LinearLayout(this);
        btnRow2.setGravity(Gravity.CENTER_VERTICAL);
        btnRow2.setPadding(0, dp(8), 0, 0);
        // 5.6.93：以前只留最近一份全文，前两次崩在哪儿是查不到的
        archiveBtn = btn(I18n.t("崩溃归档"), 0x336366F1, v -> showArchives());
        archiveBtn.setVisibility(android.view.View.GONE);
        btnRow2.addView(archiveBtn);
        btnRow2.addView(btn(I18n.t("切回中文并重启"), 0x33F59E0B, v -> forceZh()));
        stabilityBtn = btn(I18n.t("解除稳定模式"), 0x33F59E0B, v -> unlockStability());
        stabilityBtn.setVisibility(android.view.View.GONE);
        btnRow2.addView(stabilityBtn);
        btnRow2.addView(btn(I18n.t("清空"), 0x33EF4444, v -> clearAll()));
        root.addView(btnRow2);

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
            String when = first.replace("time: ", "").trim();
            stateTv.setText(I18n.t("最近一次崩溃：") + agoWord(when)
                    + I18n.t("（") + when + I18n.t("）")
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
        addKv("最近页签", safe(() -> {
            android.content.SharedPreferences ikp = getSharedPreferences("ik", MODE_PRIVATE);
            String tab = ikp.getString("last_tab", "");
            String at = ikp.getString("last_tab_at", "");
            if (tab == null || tab.isEmpty()) return "";
            return I18n.t(tab) + (at == null || at.isEmpty() ? "" : " · " + at);
        }), false);
        addKv("最近翻译", safe(() -> I18n.lastTranslate(this)), true);
        addKv("英文漏词", safe(() -> I18n.misses().size() + I18n.t(" 条")), false);
        addKv("冷启动", safe(() -> Boot.describe(this)), false);
        addKv("英文自检", safe(() -> Probe.describe(this)), true);
        addKv("坏链通知", safe(() -> LinkWatch.notifyState(this)), false);
        addKv("稳定模式", safe(() -> {
            String st = Stability.describe(this);
            return st == null || st.isEmpty() ? I18n.t("未开启") : st;
        }), true);
        // 5.6.82：24 小时崩溃次数——这是「会不会突然进稳定模式」的直接依据
        addKv("崩溃计数", safe(() -> Stability.winText(this)), false);
        addKv("静默恢复", safe(() -> CrashLogger.silentState(this)), true);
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
        if (archiveBtn != null) {
            int hist = histFiles().size();
            archiveBtn.setVisibility(hist > 0 ? View.VISIBLE : View.GONE);
            if (hist > 0) archiveBtn.setText(I18n.t("崩溃归档（") + hist + I18n.t("）"));
        }
        if (stabilityBtn != null) {
            boolean locked = false;
            try { locked = Stability.isLocked(this); } catch (Throwable ignored) {}
            stabilityBtn.setVisibility(locked ? View.VISIBLE : View.GONE);
        }
    }

    /** 崩溃目录里真正的历史备份（排除 last/summary/en 三份专用文件），按时间新在前。 */
    private java.util.List<File> histFiles() {
        java.util.List<File> out = new java.util.ArrayList<>();
        try {
            File dir = new File(getFilesDir(), "crash");
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) {
                String nm = f.getName();
                if ("last.txt".equals(nm) || "last_en.txt".equals(nm) || "summary.txt".equals(nm)) continue;
                out.add(f);
            }
            out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        } catch (Throwable ignored) {}
        return out;
    }

    private String readAll(File f) {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String ln;
            while ((ln = r.readLine()) != null) sb.append(ln).append('\n');
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return "(" + t.getClass().getSimpleName() + ")";
        }
    }

    /** 「12-27 21:14 · java.lang.NullPointerException: …」——一眼能认出是哪一类崩。 */
    private String histLabel(File f) {
        String body = readAll(f);
        String time = "";
        String cause = "";
        String ver = "";
        String[] lines = body.split("\n");
        for (String ln : lines) {
            if (ln.startsWith("time: ")) time = ln.substring(6).trim();
            else if (ln.startsWith("version: ")) ver = ln.substring(9).trim();
            else if (ln.startsWith("---") && lines.length > 0) { /* 后面才是堆栈 */ }
        }
        int cut = body.indexOf("---\n");
        if (cut >= 0) {
            String rest = body.substring(cut + 4).trim();
            int nl = rest.indexOf('\n');
            cause = nl > 0 ? rest.substring(0, nl) : rest;
        }
        if (cause.isEmpty()) cause = body.isEmpty() ? I18n.t("（空文件）") : body.split("\n")[0];
        if (cause.length() > 60) cause = cause.substring(0, 60) + "…";
        String when = time.length() >= 16 ? time.substring(5, 16) : new java.text.SimpleDateFormat(
                "MM-dd HH:mm", java.util.Locale.CHINA).format(new java.util.Date(f.lastModified()));
        // 5.6.94：带上版本号，才分得清「上一版崩、这版还崩不崩」
        return when + (ver.isEmpty() ? "" : " · v" + ver) + " · " + cause;
    }

    /** 崩溃归档：最多 3 份历史备份，点一条看全文，省得去文件管理器里翻。 */
    private void showArchives() {
        final java.util.List<File> hist = histFiles();
        if (hist.isEmpty()) {
            toast(I18n.t("没有历史归档"));
            return;
        }
        final String[] items = new String[hist.size()];
        for (int i = 0; i < hist.size(); i++) items[i] = histLabel(hist.get(i));
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("崩溃归档（最近 ") + hist.size() + I18n.t(" 次）"))
                .setItems(items, (d, w) -> {
                    final String text = readAll(hist.get(w));
                    new AlertDialog.Builder(this)
                            .setTitle(items[w])
                            .setMessage(text)
                            .setPositiveButton(I18n.t("复制"), (dd, ww) -> {
                                try {
                                    android.content.ClipboardManager cm =
                                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                    if (cm != null) cm.setPrimaryClip(
                                            ClipData.newPlainText("ik_crash_hist", text));
                                    toast(I18n.t("已复制 ") + text.length() + I18n.t(" 字"));
                                } catch (Throwable t2) {
                                    toast(I18n.t("复制失败：") + t2.getClass().getSimpleName());
                                }
                            })
                            .setNegativeButton(I18n.t("关闭"), null)
                            .show();
                })
                .setNegativeButton(I18n.t("关闭"), null)
                .show();
    }

    /** 5.6.81：「2026-12-28 21:14:03」这种绝对时间对判断没有用，人想知道的是「多久以前」。 */
    private String agoWord(String when) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.CHINA);
            java.util.Date d = f.parse(when.trim());
            if (d == null) return when.trim();
            long ms = System.currentTimeMillis() - d.getTime();
            if (ms < 0) return I18n.t("刚刚");
            long min = ms / 60000L;
            if (min < 1) return I18n.t("刚刚");
            if (min < 60) return min + I18n.t(" 分钟前");
            long h = min / 60;
            if (h < 24) return h + I18n.t(" 小时前");
            long day = h / 24;
            if (day < 30) return day + I18n.t(" 天前");
            return I18n.t("很久以前");
        } catch (Throwable t) {
            return when.trim();
        }
    }

    /**
     * 5.6.81：一键把所有诊断贴进剪贴板。
     *
     * 之前只有「导出诊断文件」——先落盘、再弹分享面板、再选发到哪。用户反复卡在
     * 「你得告诉我崩在哪」这一步，其实就是取证据太麻烦。现在按一下，版式与页面上一模一样，
     * 直接粘到聊天框里就能发，不用找文件。
     */
    private void copyAllDiag() {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("IK 工具箱 · 崩溃诊断\n");
            sb.append("ver: ").append(getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName).append("\n");
            sb.append("model: ").append(android.os.Build.MODEL).append(" / sdk ")
                    .append(android.os.Build.VERSION.SDK_INT).append("\n");
            sb.append("lang: ").append(I18n.isEn(this) ? "en" : "zh").append("\n\n");
            if (stateTv != null && stateTv.getText() != null) {
                sb.append(stateTv.getText().toString().trim()).append("\n\n");
            }
            if (diagBox != null && diagBox.getChildCount() > 0) {
                for (int i = 0; i < diagBox.getChildCount(); i++) {
                    android.view.View row = diagBox.getChildAt(i);
                    if (!(row instanceof android.view.ViewGroup)) continue;
                    android.view.ViewGroup g = (android.view.ViewGroup) row;
                    if (g.getChildCount() < 2) continue;
                    android.view.View k0 = g.getChildAt(0), v0 = g.getChildAt(1);
                    if (!(k0 instanceof TextView) || !(v0 instanceof TextView)) continue;
                    String k = ((TextView) k0).getText().toString();
                    String v = ((TextView) v0).getText().toString();
                    if (v == null || v.trim().isEmpty()) continue;
                    sb.append(k).append("：").append(v).append("\n");
                }
                sb.append("\n");
            }
            if (body != null && body.getText() != null && !body.getText().toString().equals(I18n.t("（空）"))) {
                sb.append("--- 最近一次崩溃全文 ---\n").append(body.getText().toString().trim()).append("\n");
            }
        } catch (Throwable t) {
            sb.append("\n(拼装诊断时出错: ").append(t.getClass().getSimpleName()).append(")");
        }
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_diag", sb.toString()));
            toast(I18n.t("已复制全部诊断（") + sb.length() + I18n.t(" 字）"));
        } catch (Throwable t) {
            toast(I18n.t("复制失败：") + t.getClass().getSimpleName());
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
