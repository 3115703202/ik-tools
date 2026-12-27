package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 5.6.78：崩溃熔断（Stability）。
 *
 * 为什么还要再加一层：SafeMode 只看「上次没活到界面出来」，且只对英文回落中文。
 * 但真机上「切英文 → 回首页 → 秒退」反复出现，用户又从来没把堆栈发出来，说明
 * 光「回落一次语言」不够——崩溃可能是同一个原因连崩好几次，用户连崩溃记录页都进不去。
 *
 * 这一层只看结果，不猜原因：
 *   - 每次进程起来记 bootAt；主界面真正画完记 readyAt；
 *   - 下次启动时如果「上回 bootAt 在、readyAt 没跟上」或「上回有崩溃落盘」，算一次异常启动；
 *   - 连续两次异常启动 → 进「稳定模式」：强制中文 + 关动效与背景模糊 + 跳过所有自动网络任务
 *     （后台巡检、插件自动检查、匿名心跳），只保留手动功能，保证用户至少能进到「崩溃记录」；
 *   - 每崩溃一次留一份「崩溃摘要」（时间/语言/线程/异常首行/最近日志尾），
 *     一句话就能判断是中文还是英文崩的、崩在哪个模块。
 *
 * 稳定模式是可见的：主界面顶部会出现一条可点的横幅，点开就是崩溃记录页，
 * 那里能一键导出成 txt 分享出来。用户不进设置也能脱困，也能把证据拿出来。
 */
public final class Stability {

    private static final String SP = "ik_stab";
    private static final String K_BOOT = "bootAt";
    private static final String K_READY = "readyAt";
    private static final String K_STRIKE = "strikes";
    private static final String K_LOCKED = "locked";
    private static final String K_LOCK_AT = "lockedAt";
    private static final String K_LAST = "lastExit";
    /** 5.6.79：运行期崩溃窗口（不只启动即崩）。 */
    private static final String K_WIN = "crashWin";
    private static final String K_WIN_N = "crashWinN";
    /** 运行期 24 小时内崩这么多次也熔断。 */
    private static final int RUNTIME_LOCK_AFTER = 3;

    /** 连续几次异常启动后进稳定模式。2 次足够：一次可能是偶发，两次就是必现。 */
    private static final int LOCK_AFTER = 2;

    private static boolean lockedThisRun = false;
    private static boolean checked = false;

    private Stability() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** App.onCreate 里调（放在 SafeMode 之后、所有自动任务之前）。 */
    public static void onAppStart(Context c) {
        try {
            if (c == null) return;
            Context app = c.getApplicationContext();
            SharedPreferences p = sp(app);
            long bootAt = p.getLong(K_BOOT, 0L);
            long readyAt = p.getLong(K_READY, 0L);
            long crashAt = crashFileAt(app);

            boolean badExit = false;
            if (bootAt > 0L && readyAt < bootAt) badExit = true;         // 上次没活到第一帧
            if (crashAt > 0L && crashAt >= bootAt && bootAt > 0L) badExit = true; // 上次有崩溃落盘

            int strikes = p.getInt(K_STRIKE, 0);
            if (badExit) strikes++; else strikes = 0;
            if (strikes >= LOCK_AFTER && !p.getBoolean(K_LOCKED, false)) {
                lock(app, p, strikes);
            }
            lockedThisRun = p.getBoolean(K_LOCKED, false);
            p.edit()
                    .putLong(K_BOOT, System.currentTimeMillis())
                    .putLong(K_READY, 0L)
                    .putInt(K_STRIKE, Math.min(strikes, 9))
                    .apply();
            checked = true;
        } catch (Throwable ignored) {}
    }

    /** 主界面第一帧画完之后调（与 SafeMode.onUiReady 同一处）。 */
    public static void onUiReady(Context c) {
        try {
            if (c == null) return;
            sp(c).edit().putLong(K_READY, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }

    private static void lock(Context app, SharedPreferences p, int strikes) {
        try {
            // 1) 语言回中文：英文是已知最容易崩的那条路，先排除变量
            I18n.setEn(app, false);
            // 2) 关动效与背景模糊
            SafeMode.forceCalm(app);
            // 3) 跳过所有自动网络任务（App 里各模块会读这个开关）
            p.edit().putBoolean("skipAuto", true)
                    .putBoolean(K_LOCKED, true)
                    .putLong(K_LOCK_AT, System.currentTimeMillis())
                    .apply();
            // 4) 留一条诊断：这次是因为连着崩了几次才进来的
            DiagLog.i("stability", "locked after " + strikes + " bad startups");
        } catch (Throwable ignored) {}
    }

    /** 稳定模式是否开着。 */
    public static boolean isLocked(Context c) {
        if (c == null) return false;
        try {
            return sp(c).getBoolean(K_LOCKED, false);
        } catch (Throwable t) {
            return lockedThisRun;
        }
    }

    /** 稳定模式里跳过自动任务（后台巡检 / 插件自动检查 / 静默安全巡检）。 */
    public static boolean skipAuto(Context c) {
        if (c == null) return false;
        try {
            return sp(c).getBoolean("skipAuto", false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用户手动解除：清计数、解锁、恢复自动任务。 */
    public static void unlock(Context c) {
        try {
            sp(c).edit().putBoolean(K_LOCKED, false).putBoolean("skipAuto", false)
                    .putInt(K_STRIKE, 0).putLong(K_LOCK_AT, 0).apply();
            SafeMode.clearCalm(c);
            DiagLog.i("stability", "unlocked by user");
        } catch (Throwable ignored) {}
    }

    /** 崩溃时调用（CrashLogger 里）：记一份能一眼看懂的摘要，不依赖长堆栈。 */
    public static void noteCrash(Context app, Thread t, Throwable e) {
        noteCrash(app, t, e, false);
    }

    /**
     * 5.6.86：多带两个判定，回答「是不是界面在前台崩的」「有没有被静默恢复吞掉」。
     * 这两个字段决定下一版该往哪查：前台 + 静默 = 用户看不见的那类，
     * 后台 + 没静默 = 用户看到「已停止」的那类，两者的修法完全不同。
     */
    public static void noteCrash(Context app, Thread t, Throwable e, boolean silent) {
        try {
            if (app == null || e == null) return;
            Context a = app.getApplicationContext();
            boolean en = I18n.isEn(a);
            String head = e.getClass().getName();
            String msg = e.getMessage();
            if (msg != null && msg.length() > 120) msg = msg.substring(0, 120);
            String where = topFrame(e);
            StringBuilder sb = new StringBuilder();
            sb.append("time: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.CHINA).format(new java.util.Date()));
            sb.append("\nlang: ").append(en ? "en" : "zh");
            sb.append("\nthread: ").append(t == null ? "?" : t.getName());
            sb.append("\nmain: ").append(t != null && android.os.Looper.getMainLooper().getThread() == t ? "yes" : "no");
            sb.append("\ncrash: ").append(head).append(msg == null ? "" : (": " + msg));
            sb.append("\nui: ").append(App.uiVisible ? "前台" : "后台").append(silent ? " · 已静默恢复" : "");
            sb.append("\nframe: ").append(where);
            // 5.6.81：把「最后停在哪一页」「最后翻译的是哪一句」写进摘要。
            // 前者回答「是不是切回首页那一下崩的」，后者回答「是不是某串英文崩的」。
            try {
                android.content.SharedPreferences ikp = a.getSharedPreferences("ik", Context.MODE_PRIVATE);
                String tab = ikp.getString("last_tab", "");
                String tabAt = ikp.getString("last_tab_at", "");
                if (tab != null && !tab.isEmpty()) {
                    sb.append("\ntab: ").append(tab).append(tabAt == null || tabAt.isEmpty() ? "" : (" @" + tabAt));
                }
            } catch (Throwable ignored) {}
            try {
                String lz = I18n.lastTranslateRaw();
                if (lz != null && !lz.isEmpty()) sb.append("\ni18n: ").append(lz);
            } catch (Throwable ignored) {}
            sb.append("\nver: ").append(ver(a));
            sb.append("\nmodel: ").append(android.os.Build.MODEL).append(" / sdk ").append(android.os.Build.VERSION.SDK_INT);
            try {
                String tail = DiagLog.tail(900);
                if (tail != null && !tail.trim().isEmpty()) {
                    sb.append("\n--- 最近日志 ---\n").append(tail.trim());
                }
            } catch (Throwable ignored) {}
            String s = sb.toString();
            writeFile(new File(new File(a.getFilesDir(), "crash"), "summary.txt"), s);

            // 英文崩 → 立刻回落，不等下一次启动（用户这次崩溃后重开就是中文）
            if (en) {
                I18n.setEn(a, false);
                SafeMode.forceCalm(a);
                DiagLog.i("stability", "en crash -> fallback zh");
            }
            // 5.6.79：运行期崩溃也计入。启动熔断只看「没活到第一帧」，
            // 但用户报的很多崩溃是「进了首页、点两下才崩」，那条路原来永远触发不了熔断。
            SharedPreferences p = sp(a);
            long now = System.currentTimeMillis();
            long win = p.getLong(K_WIN, 0L);
            int n = p.getInt(K_WIN_N, 0);
            if (now - win > 24L * 3600_000L) { win = now; n = 0; }
            n++;
            p.edit().putLong(K_WIN, win).putInt(K_WIN_N, n).apply();
            if (n >= RUNTIME_LOCK_AFTER && !p.getBoolean(K_LOCKED, false)) {
                lock(a, p, n);
                DiagLog.i("stability", "runtime crash x" + n + " -> locked");
            }

            // 记一次异常启动事实：即便这次是前台崩溃而不是「没活到第一帧」，
            // 也要让下一次启动能算进 strike。
            sp(a).edit().putLong(K_READY, 0L).apply();
        } catch (Throwable ignored) {}
    }

    /**
     * 5.6.81：一句话概括最近一次崩溃，给「我的 → 崩溃记录」那一行用。
     * 形如「12 分钟前 · 首页 · 英文」。没有崩溃记录返回空串。
     * 用户不用点进去才知道到底崩过没有——入口本身就是一块仪表。
     */
    public static String recentCrashLine(Context c) {
        try {
            String sum = summary(c);
            if (sum == null || sum.trim().isEmpty()) return "";
            String time = null, lang = null, tab = null;
            for (String ln : sum.split("\n")) {
                if (ln.startsWith("time: ")) time = ln.substring(6).trim();
                else if (ln.startsWith("lang: ")) lang = ln.substring(6).trim();
                else if (ln.startsWith("tab: ")) tab = ln.substring(5).trim();
                if (time != null && lang != null && tab != null) break;
            }
            StringBuilder sb = new StringBuilder(agoWord(time));
            if (tab != null && !tab.isEmpty()) {
                // tab 里可能带着 @HH:mm:ss，只取页签名
                int at = tab.indexOf('@');
                sb.append(" · ").append(I18n.t(at > 0 ? tab.substring(0, at).trim() : tab));
            }
            if ("en".equals(lang)) sb.append(" · ").append(I18n.t("英文模式"));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 「2026-12-28 21:14:03」→「12 分钟前」。 */
    private static String agoWord(String when) {
        if (when == null || when.isEmpty()) return I18n.t("最近");
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.CHINA);
            java.util.Date d = f.parse(when);
            if (d == null) return when;
            long ms = System.currentTimeMillis() - d.getTime();
            if (ms < 60000L) return I18n.t("刚刚");
            long min = ms / 60000L;
            if (min < 60) return min + I18n.t(" 分钟前");
            long h = min / 60;
            if (h < 24) return h + I18n.t(" 小时前");
            long day = h / 24;
            if (day < 30) return day + I18n.t(" 天前");
            return I18n.t("很久以前");
        } catch (Throwable t) {
            return when;
        }
    }

    /**
     * 5.6.82：24 小时内的崩溃次数。次数是「会不会进稳定模式」的直接依据，
     * 以前只能等它真锁上才知道已经崩了两次。
     */
    public static int winCount(Context c) {
        try {
            SharedPreferences p = sp(c);
            long win = p.getLong(K_WIN, 0L);
            if (win <= 0) return 0;
            if (System.currentTimeMillis() - win > 24L * 3600_000L) return 0;
            return p.getInt(K_WIN_N, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 一句人话：最近 24 小时崩了几次 / 还差几次进稳定模式。 */
    public static String winText(Context c) {
        int n = winCount(c);
        if (n <= 0) return "";
        if (n >= RUNTIME_LOCK_AFTER) return n + I18n.t(" 次（已到阈值，会进稳定模式）");
        return n + I18n.t(" 次（满 ") + RUNTIME_LOCK_AFTER + I18n.t(" 次自动进稳定模式）");
    }

    /** 崩溃摘要文本（没有返回空串）。 */
    public static String summary(Context c) {
        try {
            File f = new File(new File(c.getFilesDir(), "crash"), "summary.txt");
            if (!f.exists()) return "";
            return readFile(f);
        } catch (Throwable t) {
            return "";
        }
    }

    /** 稳定模式那行说明，供界面展示。 */
    public static String describe(Context c) {
        try {
            SharedPreferences p = sp(c);
            if (!p.getBoolean(K_LOCKED, false)) return "";
            long at = p.getLong(K_LOCK_AT, 0);
            String when = at <= 0 ? "" : new java.text.SimpleDateFormat("MM-dd HH:mm",
                    java.util.Locale.CHINA).format(new java.util.Date(at));
            return I18n.t("稳定模式") + (when.isEmpty() ? "" : " · " + when)
                    + I18n.t("：已切回中文、关闭动效与自动后台任务");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String topFrame(Throwable e) {
        try {
            StackTraceElement[] st = e.getStackTrace();
            for (StackTraceElement el : st) {
                String cn = el.getClassName();
                if (cn == null) continue;
                if (cn.startsWith("java.") || cn.startsWith("android.") || cn.startsWith("kotlin.")) continue;
                return cn + "#" + el.getMethodName() + ":" + el.getLineNumber();
            }
            return st.length > 0 ? st[0].toString() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static String ver(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable t) {
            return "?";
        }
    }

    private static long crashFileAt(Context app) {
        try {
            File f = new File(new File(app.getFilesDir(), "crash"), "last.txt");
            return f.exists() ? f.lastModified() : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static void writeFile(File f, String s) {
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(s.getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {}
    }

    private static String readFile(File f) {
        try {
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
}
