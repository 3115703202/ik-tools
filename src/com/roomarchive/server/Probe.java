package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 5.6.79：英文自检探针（Probe）。
 *
 * 「切英文 → 回首页 → 秒退」这条问题追了好几个版本，一直卡在同一件事上：
 * 用户只能报「又崩了」，拿不到是哪一页崩的，我也不可能在一台看不见的手机上逐页试。
 *
 * 这个探针把「偶发崩溃」变成「有坐标的崩溃」，做法非常朴素：
 *   1) 用户点「英文自检」→ 强制切英文 → 重新进主界面；
 *   2) 主界面自动每 1.4 秒翻一个页签，每翻到一页就把「现在在第几步、哪一页」写进 SP；
 *   3) 全部走完 → 恢复原语言，记一次通过；
 *   4) 如果某一页把进程搞崩了，写盘的最后一步就停在那页；下次启动读到 active 仍为真，
 *      就知道「上次自检在第 N 步（页签名）中断」——崩溃点直接落在某个页面上。
 *
 * 全程约 8 秒，不联网、不上传，只写本地。
 */
public final class Probe {

    private static final String SP = "ik_probe";
    private static final String K_ACTIVE = "active";
    private static final String K_STEP = "step";
    private static final String K_NAME = "stepName";
    private static final String K_AT = "at";
    private static final String K_ORIG_EN = "origEn";
    private static final String K_PASS_N = "passN";
    private static final String K_FAIL_AT = "failAt";
    private static final String K_FAIL_NAME = "failName";
    private static final String K_FAIL_TIME = "failTime";
    private static final String K_NOTICE = "notice";

    private Probe() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** 开始一轮自检：记住原语言、强制英文、步数清零。 */
    public static void begin(Context c) {
        try {
            boolean wasEn = I18n.isEn(c);
            sp(c).edit()
                    .putBoolean(K_ACTIVE, true)
                    .putInt(K_STEP, 0)
                    .putString(K_NAME, "")
                    .putLong(K_AT, System.currentTimeMillis())
                    .putBoolean(K_ORIG_EN, wasEn)
                    .apply();
            I18n.setEn(c, true);
            DiagLog.i("probe", "en-probe begin");
        } catch (Throwable ignored) {}
    }

    public static boolean running(Context c) {
        try {
            return sp(c).getBoolean(K_ACTIVE, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 记录「现在走到第几步、哪一页」。必须在翻页之前写，崩了才能落在这页上。 */
    public static void step(Context c, String pageName) {
        try {
            SharedPreferences p = sp(c);
            if (!p.getBoolean(K_ACTIVE, false)) return;
            p.edit()
                    .putInt(K_STEP, p.getInt(K_STEP, 0) + 1)
                    .putString(K_NAME, pageName == null ? "" : pageName)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 走完了：恢复原语言、标记通过、清 active。 */
    public static void end(Context c) {
        try {
            SharedPreferences p = sp(c);
            boolean origEn = p.getBoolean(K_ORIG_EN, false);
            I18n.setEn(c, origEn);
            p.edit()
                    .putBoolean(K_ACTIVE, false)
                    .putInt(K_PASS_N, p.getInt(K_PASS_N, 0) + 1)
                    .apply();
            DiagLog.i("probe", "en-probe pass, restored lang=" + (origEn ? "en" : "zh"));
        } catch (Throwable ignored) {}
    }

    /** 用户主动取消：恢复原语言、清 active，不算通过也不算失败。 */
    public static void cancel(Context c) {
        try {
            SharedPreferences p = sp(c);
            boolean origEn = p.getBoolean(K_ORIG_EN, false);
            I18n.setEn(c, origEn);
            p.edit().putBoolean(K_ACTIVE, false).apply();
        } catch (Throwable ignored) {}
    }

    /**
     * 启动时调一次：如果 active 还是真，说明上次自检没走完（进程崩了）。
     * 把「崩在第 N 步（哪一页）」落成一条诊断并清 active，返回一行可读描述（没有则空串）。
     *
     * 注意：这里不恢复原语言。中断说明英文那条路上确实有崩溃，先留在中文，
     * 让用户能正常打开 App 看结果；要再试，点「重跑自检」就行。
     */
    public static String consumeInterrupted(Context c) {
        try {
            SharedPreferences p = sp(c);
            if (!p.getBoolean(K_ACTIVE, false)) return "";
            int step = p.getInt(K_STEP, 0);
            String name = p.getString(K_NAME, "");
            long at = p.getLong(K_AT, 0L);
            p.edit()
                    .putBoolean(K_ACTIVE, false)
                    .putInt(K_FAIL_AT, step)
                    .putString(K_FAIL_NAME, name)
                    .putLong(K_FAIL_TIME, at)
                    .putBoolean(K_NOTICE, true)
                    .apply();
            String line = "en-probe interrupted at step " + step
                    + (name.isEmpty() ? "" : " (" + name + ")");
            DiagLog.i("probe", line);
            return line;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 供界面显示：上一次自检的结果描述（通过次数 / 中断在第几步）。 */
    public static String describe(Context c) {
        try {
            SharedPreferences p = sp(c);
            int pass = p.getInt(K_PASS_N, 0);
            int failAt = p.getInt(K_FAIL_AT, 0);
            String failName = p.getString(K_FAIL_NAME, "");
            long failTime = p.getLong(K_FAIL_TIME, 0L);
            I18n.t("英文自检");
            StringBuilder sb = new StringBuilder();
            if (pass > 0) {
                sb.append(I18n.t("通过次数：")).append(pass);
            }
            if (failAt > 0) {
                if (sb.length() > 0) sb.append(" · ");
                String when = failTime <= 0 ? "" : new java.text.SimpleDateFormat("MM-dd HH:mm",
                        java.util.Locale.CHINA).format(new java.util.Date(failTime)) + " ";
                sb.append(when).append(I18n.t("中断在第 ")).append(failAt)
                        .append(I18n.t(" 步，页面：")).append(failName);
            }
            if (p.getBoolean(K_ACTIVE, false)) {
                sb.append(I18n.t("正在跑"));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 取一次「上次自检中断」提醒（只返回一次真），供主界面弹一次 Toast。 */
    public static boolean takeNotice(Context c) {
        try {
            SharedPreferences p = sp(c);
            if (!p.getBoolean(K_NOTICE, false)) return false;
            p.edit().putBoolean(K_NOTICE, false).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 清掉上一次的中断记录（重跑前调）。 */
    public static void clearFail(Context c) {
        try {
            sp(c).edit().putInt(K_FAIL_AT, 0).putString(K_FAIL_NAME, "").putLong(K_FAIL_TIME, 0).apply();
        } catch (Throwable ignored) {}
    }
}
