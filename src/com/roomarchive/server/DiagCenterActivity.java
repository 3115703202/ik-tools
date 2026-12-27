package com.roomarchive.server;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.Settings;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/**
 * 诊断中心（5.6.88）。
 *
 * 之前的状态全散在各处：卡密在卡密页、崩溃在崩溃记录、坏链在链接巡检、词典漏词在英文漏词页、
 * 快传接收箱、虚拟机占用、冷启动耗时……一个「它到底怎么了」要开七八个页面才拼得出来，
 * 我这边每次都要让你去找，来回两轮才拿到一条线索。
 *
 * 这一页只做一件事：把已经算好的状态**摆在一屏里**，加一句结论（几项要注意），
 * 点「复制全部」就是一份能直接发我的文本。不联网、不新增采集，只读本机已有数据。
 */
public class DiagCenterActivity extends BaseActivity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout body;
    private TextView verdict;
    private TextView trend;
    private StringBuilder plain = new StringBuilder();
    /** 问题清单：label / 值 / 跳转动作，点一行直接去处理，不用自己找页面 */
    private final java.util.List<Object[]> issues = new java.util.ArrayList<>();
    private int warns = 0;

    /**
     * 我的页入口的副标题：只算「注意项个数」，不建视图、不读大文件。
     * 入口上直接写「3 项注意」比「全部状态一屏」有用——不用点进去才知道有事。
     */
    public static String quickSummary(android.content.Context c) {
        int n = 0;
        try { if (!LicenseStore.isActive(c, null)) n++; } catch (Throwable ignored) {}
        try {
            PowerManager pm = (PowerManager) c.getSystemService(android.content.Context.POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(c.getPackageName())) n++;
        } catch (Throwable ignored) {}
        try {
            StatFs sf = new StatFs(android.os.Environment.getExternalStorageDirectory().getPath());
            if (sf.getAvailableBytes() < 1073741824L) n++;
        } catch (Throwable ignored) {}
        try { if (I18n.misses().size() > 0) n++; } catch (Throwable ignored) {}
        try { if (!Stability.recentCrashLine(c).isEmpty()) n++; } catch (Throwable ignored) {}
        try { if (Stability.isLocked(c)) n++; } catch (Throwable ignored) {}
        try {
            for (SandboxStore.App a : SandboxStore.list(c)) if (a.crashCount >= 3) { n++; break; }
        } catch (Throwable ignored) {}
        return n == 0 ? I18n.tr(c, "全部正常 · 一键复制发人")
                : I18n.tf(c, I18n.t("%s 项注意 · 点开处理"), String.valueOf(n));
    }

    private String t(String zh) { return I18n.tr(this, zh); }
    private String tf(String zhTpl, Object... args) { return I18n.tf(this, zhTpl, args); }
    private int dp(float v) { return Tools.dp(this, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Tools.applyStatusBar(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(28));
        root.setBackground(Tools.bgWithGlow(this));

        root.addView(Tools.pageTitle(this, t("诊断中心")));

        TextView hint = new TextView(this);
        hint.setText(t("本机各模块的当前状态，只读，不上传。出问题时点「复制全部」发我，比来回问快。"));
        hint.setTextSize(12);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setPadding(0, dp(6), 0, dp(10));
        root.addView(hint);

        verdict = new TextView(this);
        verdict.setTextSize(13.5f);
        verdict.setTypeface(Typeface.DEFAULT_BOLD);
        verdict.setTextColor(Tools.textColor(this));
        verdict.setPadding(dp(14), dp(12), dp(14), dp(12));
        verdict.setBackground(Tools.liquidGlassCard(this, 16));
        verdict.setText(t("正在读取…"));
        root.addView(verdict);

        trend = new TextView(this);
        trend.setTextSize(11.5f);
        trend.setTextColor(Tools.subTextColor(this));
        trend.setPadding(dp(16), dp(4), dp(16), 0);
        root.addView(trend);

        LinearLayout row1 = new LinearLayout(this);
        row1.setPadding(0, dp(10), 0, 0);
        row1.addView(pill(t("复制全部"), () -> {
            copyText(plain.toString());
            Tools.snackbar(this, tf(I18n.t("已复制 %s 行"), String.valueOf(plain.toString().split("\n").length)), null, null);
        }));
        row1.addView(pill(t("复制问题"), () -> {
            if (issues.isEmpty()) {
                Tools.snackbar(this, t("没有需要注意的项"), null, null);
                return;
            }
            copyText(issueText());
            Tools.snackbar(this, tf(I18n.t("已复制 %s 项"), String.valueOf(issues.size())), null, null);
        }));
        row1.addView(pill(t("分享"), this::share));
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setPadding(0, dp(6), 0, 0);
        row2.addView(pill(t("刷新"), this::reload));
        row2.addView(pill(t("导出文件"), this::exportFile));
        row2.addView(pill(t("崩溃记录"), () -> open(CrashLogActivity.class)));
        root.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setPadding(0, dp(6), 0, 0);
        row3.addView(pill(t("总日志"), () -> open(TotalLogActivity.class)));
        row3.addView(pill(t("链接巡检"), () -> open(LinkCheckActivity.class)));
        root.addView(row3);

        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(10), 0, 0);
        root.addView(body);

        sv.addView(root);
        setContentView(sv);

        reload();
    }

    private TextView pill(String label, Runnable r) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(12.5f);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(Tools.textColor(this));
        v.setPadding(dp(14), dp(8), dp(14), dp(8));
        v.setBackground(Tools.pillButton(this, 34, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        lp.bottomMargin = dp(4);
        v.setLayoutParams(lp);
        v.setOnClickListener(x -> r.run());
        return v;
    }

    private void open(Class<?> c) {
        try { startActivity(new Intent(this, c)); } catch (Throwable ignored) {}
    }

    /** 整页重算：数据全部来自本机已有的静态方法，单个取不到只让那一行显示「读取失败」 */
    private void reload() {
        body.removeAllViews();
        plain.setLength(0);
        issues.clear();
        warns = 0;
        plain.append("IK 工具箱诊断 · ")
             .append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                     .format(new java.util.Date()))
             .append('\n');

        section("安装与启动");
        kv("版本", safe(() -> versionName() + " · " + versionCode()));
        kv("机型", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + " · Android " + android.os.Build.VERSION.RELEASE
                + " · sdk " + android.os.Build.VERSION.SDK_INT
                + " · " + android.os.Build.SUPPORTED_ABIS[0]);
        kv("冷启动", safe(() -> Boot.describe(this)));
        kv("完整性", safe(() -> {
            ApkSelfCheck.Result r = ApkSelfCheck.run(this);
            return (r.tampered() ? t("异常 · ") : t("正常 · ")) + (r.detail == null ? "" : r.detail);
        }));

        section("卡密");
        kv("本体卡", safe(() -> LicenseStore.word(this, null)),
                () -> open(LicenseActivity.class));
        kv("闸门", safe(() -> LicenseStore.enforce(this) ? t("开启（未激活直接拦）") : t("关闭")));
        kv("临时放行", safe(() -> {
            long until = LicenseStore.bypassUntil(this);
            long left = until - System.currentTimeMillis();
            return left > 0 ? tf(I18n.t("还剩 %s 分钟"), String.valueOf(left / 60000))
                    : t("无");
        }));

        section("稳定性");
        kv("稳定模式", safe(() -> Stability.isLocked(this) ? t("已进入（关动效/跳后台任务）") : t("未进入")));
        kv("崩溃计数", safe(() -> Stability.winText(this)));
        kv("静默恢复", safe(() -> CrashLogger.silentState(this)));
        kv("电池", safe(() -> {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return t("读不到");
            boolean ok = pm.isIgnoringBatteryOptimizations(getPackageName());
            return ok ? t("已加入白名单（后台任务不会被系统掐）")
                    : warn(t("未加入白名单，后台任务可能被系统掐"));
        }), () -> {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignored) {}
        });
        kv("最近崩溃", safe(() -> {
            String s = Stability.recentCrashLine(this);
            return s.isEmpty() ? t("无") : warn(s);
        }), () -> open(CrashLogActivity.class));

        section("语言");
        kv("当前", safe(() -> I18n.isEn(this) ? "English" : "中文"));
        kv("词典", safe(() -> I18n.dictCount(this) + t(" 条")));
        kv("漏词", safe(() -> {
            int n = I18n.misses().size();
            return n > 0 ? warn(n + t(" 条")) : n + t(" 条");
        }), () -> open(CrashLogActivity.class));

        section("网络与链接");
        kv("坏链巡检", safe(() -> LinkWatch.notifyState(this)),
                () -> open(LinkCheckActivity.class));

        section("IK 快传");
        kv("接收", safe(() -> {
            IKShare e = IKShare.get(this);
            return e != null && e.allowReceive ? t("正在接收（别人可以推进来）") : t("未开启");
        }), () -> open(IKShareActivity.class));
        kv("接收箱", safe(() -> {
            IKShare e = IKShare.get(this);
            long used = e == null ? 0 : e.inboxUsed();
            return String.format(java.util.Locale.CHINA, "%.1f MB · 剩余 %.1f GB",
                    used / 1048576f, (e == null ? 0 : e.freeSpace()) / 1073741824f);
        }));

        section("虚拟机");
        kv("应用", safe(() -> {
            java.util.List<SandboxStore.App> l = SandboxStore.list(this);
            int crash = 0;
            for (SandboxStore.App a : l) if (a.crashCount > 0) crash++;
            return tf(I18n.t("%s 个 · 崩溃过 %s 个"), String.valueOf(l.size()), String.valueOf(crash));
        }));
        kv("运行中", safe(() -> tf(I18n.t("%s 个"), String.valueOf(SandboxRuntime.runningCount()))));
        // 5.6.94：沙箱里最后动过的是哪个应用——「是不是最近都没碰过」一眼能看出来
        kv("最近打开", safe(() -> {
            SandboxStore.App top = null;
            for (SandboxStore.App a : SandboxStore.list(this)) {
                if (a.lastRunAt > 0 && (top == null || a.lastRunAt > top.lastRunAt)) top = a;
            }
            if (top == null) return t("还没打开过任何应用");
            return top.label + " · " + SandboxStore.days96(System.currentTimeMillis() - top.lastRunAt);
        }), () -> open(SandboxActivity.class));
        // 5.6.93：崩一次是偶发，崩三次就是它跑不起来。这一项以前得自己进虚拟机一个个看
        kv("反复崩溃", safe(() -> {
            int n = 0;
            for (SandboxStore.App a : SandboxStore.list(this)) if (a.crashCount >= 3) n++;
            return n == 0 ? t("没有（最多崩 2 次）")
                    : warn(tf(I18n.t("%s 个应用崩过 3 次以上"), String.valueOf(n)));
        }), () -> open(SandboxActivity.class));
        kv("回收站", safe(() -> tf(I18n.t("%s 个 · %.1f MB"),
                String.valueOf(SandboxStore.trashList(this).size()),
                SandboxStore.trashSize(this) / 1048576f)),
                () -> open(SandboxActivity.class));

        section("下载");
        kv("下载队列", safe(() -> {
            int run = 0, fail = 0, done = 0;
            for (DownloadCenter.Task t : DownloadCenter.tasks()) {
                if (t.error != null) fail++;
                else if (t.finished) done++;
                else run++;
            }
            if (run + fail + done == 0) return t("队列为空");
            String v = tf(I18n.t("%s 个 · 进行中 %s · 失败 %s · 完成 %s"),
                    String.valueOf(run + fail + done), String.valueOf(run),
                    String.valueOf(fail), String.valueOf(done));
            return fail > 0 ? warn(v) : v;
        }), () -> open(DownloadActivity.class));

        section("备份");
        kv("本地备份", safe(() -> {
            long[] st = BackupCenterActivity.backupStat(this);
            if (st[0] == 0) return t("还没有备份");
            return tf(I18n.t("%s 个 · %.1f MB · 最近 %s"),
                    String.valueOf(st[0]), st[1] / 1048576f,
                    SandboxStore.days96(System.currentTimeMillis() - st[2]));
        }), () -> open(BackupCenterActivity.class));

        section("存储");
        kv("可用空间", safe(() -> {
            StatFs sf = new StatFs(android.os.Environment.getExternalStorageDirectory().getPath());
            long free = sf.getAvailableBytes();
            String v = String.format(java.util.Locale.CHINA, "%.1f GB", free / 1073741824d);
            return free < 1073741824L ? warn(t("余量不足 1 GB，装包/导出可能失败") + " · " + v) : v;
        }));
        kv("App 数据", safe(() -> {
            long n = dirSize(getFilesDir());
            return String.format(java.util.Locale.CHINA, "%.1f MB", n / 1048576f);
        }));
        kv("缓存", safe(() -> String.format(java.util.Locale.CHINA, "%.1f MB",
                dirSize(getCacheDir()) / 1048576f)));
        kv("可清理", safe(() -> {
            long n = dirSize(getCacheDir()) + dirSize(getCodeCacheDir())
                    + DiagLog.fileSize() + SandboxStore.trashSize(this);
            String v = String.format(java.util.Locale.CHINA, "%.1f MB", n / 1048576f);
            return n > 524288000L ? warn(v + t("（超过 500 MB，建议清一次）")) : v;
        }), () -> open(StorageCleanActivity.class));

        String head = warns == 0
                ? t("全部正常 · 没有需要处理的项")
                : tf(I18n.t("%s 项需要注意（下面标了「注意」）"), String.valueOf(warns));
        verdict.setText(head);
        verdict.setTextColor(warns == 0 ? 0xFF10B981 : 0xFFF59E0B);
        plain.append("\n结论: ").append(head).append('\n');
        noteTrend();
        renderIssues();
        ui.post(() -> Tools.snackbar(this, t("已读取本机状态"), null, null));
    }

    /**
     * 与上次体检对比：只看「注意项个数」的走势。
     * 只存两个数（时间 + 个数），不存任何内容；用来回答「这次比上次是好了还是坏了」。
     */
    private void noteTrend() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("ik_diag", MODE_PRIVATE);
            int prevN = sp.getInt("last_n", -1);
            long prevAt = sp.getLong("last_at", 0L);
            String txt;
            if (prevN < 0) {
                txt = t("这是第一次体检，下次会显示与本次的对比");
            } else {
                long mins = Math.max(0L, (System.currentTimeMillis() - prevAt) / 60000L);
                String ago = mins < 60 ? tf(I18n.t("%s 分钟前"), String.valueOf(mins))
                        : tf(I18n.t("%s 小时前"), String.valueOf(mins / 60));
                int d = warns - prevN;
                txt = tf(I18n.t("上次 %s：%s 项"), ago, String.valueOf(prevN))
                        + (d > 0 ? tf(I18n.t(" · 比上次多 %s 项"), String.valueOf(d))
                        : d < 0 ? tf(I18n.t(" · 比上次少 %s 项"), String.valueOf(-d))
                        : t(" · 与上次持平"));
            }
            trend.setText(txt);
            plain.append(I18n.t("对比: ")).append(txt).append('\n');
            sp.edit().putInt("last_n", warns).putLong("last_at", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {
            trend.setText("");
        }
    }

    private void section(String name) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(14), dp(10), dp(14), dp(10));
        wrap.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        wrap.setLayoutParams(lp);

        TextView h = new TextView(this);
        h.setText(name);
        h.setTextSize(13f);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(0xFF8B5CF6);
        h.setPadding(0, 0, 0, dp(4));
        wrap.addView(h);
        body.addView(wrap);
        plain.append('\n').append("[").append(name).append("]").append('\n');
        wrap.setTag(h);
    }

    private String warn(String s) { return t("注意") + " · " + s; }

    private String issueText() {
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("IK 工具箱 · 需要注意的项")).append('\n');
        for (Object[] it : issues) sb.append("- ").append(it[0]).append("：").append(it[1]).append('\n');
        return sb.toString();
    }

    /** 把「注意」项单独列一张卡：每条都能点，直接到处理它的那个页面 */
    private void renderIssues() {
        if (issues.isEmpty()) return;
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(14), dp(10), dp(14), dp(10));
        wrap.setBackground(Tools.liquidGlassCard(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        wrap.setLayoutParams(lp);

        TextView h = new TextView(this);
        h.setText(tf(I18n.t("问题清单（%s 项）· 点一行直接去处理"), String.valueOf(issues.size())));
        h.setTextSize(13f);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(0xFFF59E0B);
        h.setPadding(0, 0, 0, dp(4));
        wrap.addView(h);

        for (Object[] it : issues) {
            TextView row = new TextView(this);
            row.setText("• " + it[0] + "：" + it[1]);
            row.setTextSize(12f);
            row.setTextColor(Tools.textColor(this));
            row.setPadding(dp(8), dp(7), dp(8), dp(7));
            row.setBackground(Tools.pillButton(this, 30, false));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.topMargin = dp(5);
            row.setLayoutParams(rlp);
            row.setOnClickListener(v -> {
                try { ((Runnable) it[2]).run(); } catch (Throwable ignored) {}
            });
            wrap.addView(row);
        }
        body.addView(wrap);
    }

    private void share() {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, t("IK 工具箱诊断"));
            i.putExtra(Intent.EXTRA_TEXT, plain.toString());
            startActivity(Intent.createChooser(i, t("分享诊断")));
        } catch (Throwable e) {
            Tools.snackbar(this, t("这台机器上找不到可分享的应用"), null, null);
        }
    }

    /** 一行键值；值里带「注意」前缀的会算进结论条 */
    private void kv(String key, String value) {
        LinearLayout wrap = (LinearLayout) body.getChildAt(body.getChildCount() - 1);
        if (wrap == null) return;
        TextView row = new TextView(this);
        row.setText(key + "：" + (value == null ? t("读取失败") : value));
        row.setTextSize(12f);
        row.setTextColor(Tools.textColor(this));
        row.setLineSpacing(dp(2), 1f);
        row.setPadding(0, dp(2), 0, dp(2));
        wrap.addView(row);
        plain.append(key).append(": ").append(value == null ? "-" : value).append('\n');
    }

    private void kv(String key, String value, Runnable go) {
        kv(key, value);
        if (value != null && value.contains(t("注意")) && go != null) {
            issues.add(new Object[]{key, value, go});
        }
    }

    private String safe(Throwing s) {
        try {
            String v = s.get();
            if (v == null) return t("读取失败");
            if (v.contains("注意")) warns++;
            return v;
        } catch (Throwable e) {
            return t("读取失败");
        }
    }

    private interface Throwing { String get() throws Throwable; }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private String versionCode() {
        try {
            android.content.pm.PackageInfo pi =
                    getPackageManager().getPackageInfo(getPackageName(), 0);
            return String.valueOf(android.os.Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Throwable t) {
            return "?";
        }
    }

    private static long dirSize(File d) {
        if (d == null || !d.exists()) return 0;
        if (d.isFile()) return d.length();
        long n = 0;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) n += dirSize(f);
        return n;
    }

    private void exportFile() {
        new Thread(() -> {
            String msg;
            File dir = new File(android.os.Environment.getExternalStorageDirectory(),
                    "Download/IK工具箱/诊断");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                msg = t("导出失败：Download/IK工具箱 写不进去");
            } else {
                String name = "诊断-" + new java.text.SimpleDateFormat("MMdd-HHmm", java.util.Locale.CHINA)
                        .format(new java.util.Date()) + ".txt";
                File f = new File(dir, name);
                try {
                    java.io.FileOutputStream out = new java.io.FileOutputStream(f);
                    out.write(plain.toString().getBytes("UTF-8"));
                    out.close();
                    msg = tf(I18n.t("已导出 %s（%.1f KB）"), name, f.length() / 1024f);
                } catch (Throwable e) {
                    msg = tf(I18n.t("导出失败：%s"), String.valueOf(e.getMessage()));
                }
            }
            final String m = msg;
            ui.post(() -> Tools.snackbar(this, m, null, null));
        }, "diag-export").start();
    }

    private void copyText(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Activity.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik-diag", s));
        } catch (Throwable ignored) {}
    }
}
