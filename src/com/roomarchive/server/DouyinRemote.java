package com.roomarchive.server;

import android.util.Base64;

import java.io.UnsupportedEncodingException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 手机控手机 · 抖音专区。
 * 全部动作都通过 ADB shell 的 input 注入完成，不依赖被控端装插件；
 * 只有「发中文评论」需要被控端也装了 IK 工具箱（用广播把文案写进它的剪贴板再粘贴）。
 */
public final class DouyinRemote {

    public static final String PKG = "com.ss.android.ugc.aweme";
    public static final String PKG_LITE = "com.ss.android.ugc.aweme.lite";
    public static final String IK_PKG = "com.roomarchive.server";

    public static final String ACTION_CLIP = "com.roomarchive.server.SET_CLIP";

    public interface Step { void onStep(String text); }
    public interface Done { void onDone(boolean ok, String msg); }

    /** 刷视频参数；三个点的坐标是归一化比例（0~1），-1 表示没校准 */
    public static final class Config {
        public int count = 20;
        public int staySec = 6;
        public int likePct = 30;
        public int followPct = 0;
        public int favPct = 0;
        public int commentPct = 0;
        public String comment = "";
        public float followX = -1, followY = -1;
        public float favX = -1, favY = -1;
        public float commentX = -1, commentY = -1;

        public boolean hasFollow() { return followX >= 0 && followY >= 0; }
        public boolean hasFav() { return favX >= 0 && favY >= 0; }
        public boolean hasCommentPoint() { return commentX >= 0 && commentY >= 0; }
    }

    private DouyinRemote() {}

    /** 返回被控端装的是标准版还是极速版，都没装返回空串 */
    public static String installed(AdbRemote adb) {
        if (adb == null || !adb.isReady()) return "";
        try {
            String out = adb.exec("pm list packages " + PKG, 5000);
            if (out != null && out.contains("package:" + PKG)) return PKG;
            out = adb.exec("pm list packages " + PKG_LITE, 5000);
            if (out != null && out.contains("package:" + PKG_LITE)) return PKG_LITE;
        } catch (Throwable ignored) {}
        return "";
    }

    public static boolean hasIK(AdbRemote adb) {
        try {
            String out = adb.exec("pm list packages " + IK_PKG, 5000);
            return out != null && out.contains("package:" + IK_PKG);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 用 monkey 拉起到前台，比写死 Activity 名稳 */
    public static boolean launch(AdbRemote adb, String pkg) {
        if (adb == null || !adb.isReady() || pkg == null || pkg.isEmpty()) return false;
        try {
            adb.exec("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1", 9000);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 从当前界面抓抖音分享链接：作品详情页的链接藏在 uiautomator 的文本里 */
    public static String grabLink(AdbRemote adb) {
        if (adb == null || !adb.isReady()) return "";
        try {
            adb.exec("uiautomator dump /sdcard/ik_dy.xml", 9000);
            String xml = adb.exec("cat /sdcard/ik_dy.xml", 9000);
            if (xml == null || xml.isEmpty()) return "";
            Matcher m = Pattern.compile("https?://v\\.douyin\\.com/[A-Za-z0-9_\\-]+").matcher(xml);
            if (m.find()) return m.group();
            m = Pattern.compile("https?://(?:www\\.)?douyin\\.com/(?:video|note)/\\d+").matcher(xml);
            if (m.find()) return m.group();
        } catch (Throwable ignored) {}
        return "";
    }

    /**
     * 自动刷：上滑 → 停留 → 按概率点赞（双击）→ 关注 / 收藏 / 评论。
     * 整个过程可以被 stop 打断，每步都会回调当前进度。
     */
    public static void run(AdbRemote adb, Config cfg, int w, int h,
                           AtomicBoolean stop, Step cb, Done done) {
        if (adb == null || !adb.isReady()) { done.onDone(false, I18n.t("还没连上被控机")); return; }
        String pkg = installed(adb);
        if (pkg.isEmpty()) { done.onDone(false, I18n.t("被控机没装抖音")); return; }
        if (w <= 0 || h <= 0) { w = 1080; h = 2400; }
        Random rnd = new Random();

        boolean canChinese = hasIK(adb);
        launch(adb, pkg);
        sleep(2600, stop);
        if (stop.get()) { done.onDone(true, I18n.t("已停止")); return; }

        int doneCount = 0;
        for (int i = 1; i <= cfg.count; i++) {
            if (stop.get()) break;
            cb.onStep(I18n.t("第 ") + i + "/" + cfg.count + I18n.t(" 条"));

            int cx = (int) (w * (0.46 + rnd.nextDouble() * 0.08));
            int y1 = (int) (h * (0.76 + rnd.nextDouble() * 0.06));
            int y2 = (int) (h * (0.24 + rnd.nextDouble() * 0.06));
            int dur = 220 + rnd.nextInt(200);
            try {
                adb.exec("input swipe " + cx + " " + y1 + " " + cx + " " + y2 + " " + dur, 6000);
            } catch (Throwable ignored) {}

            int stay = (int) (cfg.staySec * 1000L * (0.75 + rnd.nextDouble() * 0.5));
            sleep(stay, stop);
            if (stop.get()) break;

            if (rnd.nextInt(100) < cfg.likePct) {
                // 双击屏幕中间＝点赞，抖音的通用手势，不吃机型差异
                int lx = w / 2 + rnd.nextInt(Math.max(1, w / 8)) - w / 16;
                int ly = (int) (h * (0.42 + rnd.nextDouble() * 0.16));
                tap(adb, lx, ly);
                sleep(110, stop);
                tap(adb, lx, ly);
                sleep(260, stop);
            }
            if (cfg.hasFollow() && rnd.nextInt(100) < cfg.followPct) {
                tap(adb, (int) (cfg.followX * w), (int) (cfg.followY * h));
                sleep(420, stop);
            }
            if (cfg.hasFav() && rnd.nextInt(100) < cfg.favPct) {
                tap(adb, (int) (cfg.favX * w), (int) (cfg.favY * h));
                sleep(420, stop);
            }
            if (cfg.hasCommentPoint() && !cfg.comment.trim().isEmpty()
                    && rnd.nextInt(100) < cfg.commentPct) {
                cb.onStep(I18n.t("第 ") + i + "/" + cfg.count + I18n.t(" 条 · 发评论"));
                comment(adb, cfg, w, h, canChinese);
                sleep(600, stop);
            }
            doneCount = i;
        }
        done.onDone(true, stop.get()
                ? (I18n.t("已停止，刷了 ") + doneCount + I18n.t(" 条"))
                : (I18n.t("刷完 ") + doneCount + I18n.t(" 条")));
    }

    private static void comment(AdbRemote adb, Config cfg, int w, int h, boolean canChinese) {
        try {
            adb.exec("input tap " + (int) (cfg.commentX * w) + " " + (int) (cfg.commentY * h), 5000);
            sleep(1300, null);
            String text = cfg.comment.trim();
            boolean ascii = text.matches("[\\x20-\\x7E]+");
            if (ascii) {
                adb.exec("input text " + text.replace(" ", "%s"), 5000);
            } else if (canChinese) {
                // 中文：让被控端自己把文案写进剪贴板，再按一次粘贴键
                String b64;
                try {
                    b64 = Base64.encodeToString(text.getBytes("UTF-8"), Base64.NO_WRAP);
                } catch (UnsupportedEncodingException e) {
                    b64 = "";
                }
                adb.exec("am broadcast -a " + ACTION_CLIP + " --es b64 " + b64, 6000);
                sleep(450, null);
                adb.exec("input keyevent 279", 4000);
            }
            sleep(700, null);
            adb.exec("input keyevent 4", 4000);
        } catch (Throwable ignored) {}
    }

    private static void tap(AdbRemote adb, int x, int y) {
        try { adb.exec("input tap " + x + " " + y, 5000); } catch (Throwable ignored) {}
    }

    /** 分段睡，stop 一置位就尽快退出 */
    public static void sleep(long ms, AtomicBoolean stop) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (stop != null && stop.get()) return;
            try {
                Thread.sleep(Math.min(200, Math.max(20, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
