package com.roomarchive.server;

import android.util.Base64;

import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 手机控手机 · 多平台短视频专区。
 *
 * 抖音那套逻辑（上滑 / 停留 / 双击点赞 / 关注收藏评论 / 抓链接）抽出来，
 * 换成不同平台的包名和链接规则，快手、小红书、视频号共用一份实现。
 * 微信视频号的入口在微信里，这里只能负责「打开微信」+ 之后的通用手势，
 * 进视频号那一步需要人工点，面板里会写清楚。
 */
public final class PlatformRemote {

    public static final String ACTION_CLIP = "com.roomarchive.server.SET_CLIP";

    public interface Step { void onStep(String text); }

    public interface Done { void onDone(boolean ok, String msg); }

    public static final class Platform {
        public final String key;
        public final String label;
        public final String pkg;
        public final String pkgAlt;
        public final String hint;

        Platform(String key, String label, String pkg, String pkgAlt, String hint) {
            this.key = key;
            this.label = label;
            this.pkg = pkg;
            this.pkgAlt = pkgAlt;
            this.hint = hint;
        }

        /** 显示用（静态常量存中文，避免类加载时把语言钉死）。 */
        public String label() { return I18n.t(label); }

        public String hint() { return I18n.t(hint); }
    }

    public static final Platform DOUYIN = new Platform("douyin", "抖音",
            "com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite", "双击中部点赞");
    public static final Platform KUAISHOU = new Platform("kuaishou", "快手",
            "com.smile.gifmaker", "com.kuaishou.nebula", "双击中部点赞");
    public static final Platform XHS = new Platform("xhs", "小红书",
            "com.xingin.xhs", "", "双击中部点赞，爱心在左下方");
    public static final Platform WXCH = new Platform("wxch", "微信视频号",
            "com.tencent.mm", "", "先手动进「发现 → 视频号」，再开始刷");

    public static final Platform[] ALL = {DOUYIN, KUAISHOU, XHS, WXCH};

    public static Platform byKey(String key) {
        for (Platform p : ALL) if (p.key.equals(key)) return p;
        return DOUYIN;
    }

    /** 刷视频参数。三个按钮点是归一化坐标，-1 表示没校准 */
    public static final class Config {
        public int count = 20;
        public int staySec = 6;
        public int likePct = 30;
        public int followPct = 0;
        public int favPct = 0;
        public int commentPct = 0;
        public String comment = "";
        /** 只有界面出现这个关键词才评论，空串表示不筛 */
        public String keyword = "";
        /** 界面上已经是「已赞」就跳过，省一次误触 */
        public boolean skipLiked = true;
        public float followX = -1, followY = -1;
        public float favX = -1, favY = -1;
        public float commentX = -1, commentY = -1;

        public boolean hasFollow() { return followX >= 0 && followY >= 0; }

        public boolean hasFav() { return favX >= 0 && favY >= 0; }

        public boolean hasCommentPoint() { return commentX >= 0 && commentY >= 0; }
    }

    private PlatformRemote() {}

    public static String installed(AdbRemote adb, Platform p) {
        if (adb == null || !adb.isReady() || p == null) return "";
        try {
            String out = adb.exec("pm list packages " + p.pkg, 6000);
            if (out != null && out.contains("package:" + p.pkg)) return p.pkg;
            if (p.pkgAlt != null && !p.pkgAlt.isEmpty()) {
                out = adb.exec("pm list packages " + p.pkgAlt, 6000);
                if (out != null && out.contains("package:" + p.pkgAlt)) return p.pkgAlt;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    public static boolean launch(AdbRemote adb, String pkg) {
        if (adb == null || !adb.isReady() || pkg == null || pkg.isEmpty()) return false;
        try {
            adb.exec("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1", 10000);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Pattern linkPattern(Platform p) {
        if (p == DOUYIN) return Pattern.compile(
                "https?://(?:v\\.douyin\\.com/[A-Za-z0-9_\\-]+|(?:www\\.)?douyin\\.com/(?:video|note)/\\d+)");
        if (p == KUAISHOU) return Pattern.compile(
                "https?://(?:v\\.kuaishou\\.com/[A-Za-z0-9_\\-]+|(?:www\\.)?kuaishou\\.com/(?:short-video|fw/photo)/[A-Za-z0-9_\\-]+)");
        if (p == XHS) return Pattern.compile(
                "https?://(?:xhslink\\.com/[A-Za-z0-9_\\-]+|(?:www\\.)?xiaohongshu\\.com/(?:explore|discovery/item)/[A-Za-z0-9]+)");
        return Pattern.compile("https?://(?:channels\\.weixin\\.qq\\.com|weixin\\.qq\\.com)/\\S+");
    }

    /** 抓当前页面的作品链接 */
    public static String grabLink(AdbRemote adb, Platform p) {
        if (adb == null || !adb.isReady()) return "";
        String xml = UiText.dump(adb);
        if (xml.isEmpty()) return "";
        Matcher m = linkPattern(p).matcher(xml);
        return m.find() ? m.group() : "";
    }

    /**
     * 连续上滑抓多个作品链接（作者主页 / 推荐流都能用）。
     * 去重后返回，最多 max 条；不点任何按钮，纯读页面文本。
     */
    public static List<String> grabMany(AdbRemote adb, Platform p, int max, int w, int h,
                                       AtomicBoolean stop, Step cb) {
        List<String> out = new ArrayList<>();
        if (adb == null || !adb.isReady()) return out;
        Set<String> seen = new LinkedHashSet<>();
        Pattern pat = linkPattern(p);
        int loops = Math.max(1, max);
        for (int i = 0; i < loops; i++) {
            if (stop != null && stop.get()) break;
            String xml = UiText.dump(adb);
            Matcher m = pat.matcher(xml);
            while (m.find()) seen.add(m.group());
            if (cb != null) cb.onStep(I18n.t("已抓 ") + seen.size() + I18n.t(" 条，继续下滑…"));
            if (seen.size() >= max) break;
            int cx = (int) (w * 0.5);
            try {
                adb.exec("input swipe " + cx + " " + (int) (h * 0.78) + " " + cx + " "
                        + (int) (h * 0.26) + " 260", 6000);
            } catch (Throwable ignored) {}
            DouyinRemote.sleep(1600, stop);
        }
        out.addAll(seen);
        if (out.size() > max) out = new ArrayList<>(out.subList(0, max));
        return out;
    }

    /**
     * 自动刷一条流：上滑 → 停留 → 按概率点赞 / 关注 / 收藏 / 评论。
     * 关键词筛选与「已赞跳过」都要 dump 界面，会慢一点，所以做成可选。
     */
    public static void run(AdbRemote adb, Platform p, Config cfg, int w, int h,
                           AtomicBoolean stop, Step cb, Done done) {
        if (adb == null || !adb.isReady()) { done.onDone(false, I18n.t("还没连上被控机")); return; }
        String pkg = installed(adb, p);
        if (pkg.isEmpty()) { done.onDone(false, I18n.t("被控机没装") + p.label()); return; }
        if (w <= 0 || h <= 0) { w = 1080; h = 2400; }
        Random rnd = new Random();
        boolean canChinese = DouyinRemote.hasIK(adb);
        boolean needDump = cfg.skipLiked
                || (cfg.keyword != null && !cfg.keyword.trim().isEmpty());

        if (p != WXCH) {
            launch(adb, pkg);
            DouyinRemote.sleep(2600, stop);
        }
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
            DouyinRemote.sleep(stay, stop);
            if (stop.get()) break;

            String page = needDump ? UiText.dump(adb) : "";

            boolean liked = page.contains("已赞") || page.contains("取消赞") || page.contains("取消点赞");
            if (rnd.nextInt(100) < cfg.likePct && !(cfg.skipLiked && liked)) {
                int lx = w / 2 + rnd.nextInt(Math.max(1, w / 8)) - w / 16;
                int ly = (int) (h * (0.42 + rnd.nextDouble() * 0.16));
                tap(adb, lx, ly);
                DouyinRemote.sleep(110, stop);
                tap(adb, lx, ly);
                DouyinRemote.sleep(260, stop);
            }
            if (cfg.hasFollow() && rnd.nextInt(100) < cfg.followPct) {
                tap(adb, (int) (cfg.followX * w), (int) (cfg.followY * h));
                DouyinRemote.sleep(420, stop);
            }
            if (cfg.hasFav() && rnd.nextInt(100) < cfg.favPct) {
                tap(adb, (int) (cfg.favX * w), (int) (cfg.favY * h));
                DouyinRemote.sleep(420, stop);
            }
            boolean keywordOk = true;
            String kw = cfg.keyword == null ? "" : cfg.keyword.trim();
            if (!kw.isEmpty() && page.isEmpty()) page = UiText.dump(adb);
            if (!kw.isEmpty()) keywordOk = page.contains(kw);
            if (cfg.hasCommentPoint() && !cfg.comment.trim().isEmpty()
                    && keywordOk && rnd.nextInt(100) < cfg.commentPct) {
                cb.onStep(I18n.t("第 ") + i + "/" + cfg.count + I18n.t(" 条 · 发评论"));
                comment(adb, cfg, w, h, canChinese);
                DouyinRemote.sleep(600, stop);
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
            DouyinRemote.sleep(1300, null);
            String text = cfg.comment.trim();
            boolean ascii = text.matches("[\\x20-\\x7E]+");
            if (ascii) {
                adb.exec("input text " + text.replace(" ", "%s"), 5000);
            } else if (canChinese) {
                String b64;
                try {
                    b64 = Base64.encodeToString(text.getBytes("UTF-8"), Base64.NO_WRAP);
                } catch (UnsupportedEncodingException e) {
                    b64 = "";
                }
                adb.exec("am broadcast -a " + ACTION_CLIP + " --es b64 " + b64, 6000);
                DouyinRemote.sleep(450, null);
                adb.exec("input keyevent 279", 4000);
            }
            DouyinRemote.sleep(700, null);
            adb.exec("input keyevent 4", 4000);
        } catch (Throwable ignored) {}
    }

    private static void tap(AdbRemote adb, int x, int y) {
        try { adb.exec("input tap " + x + " " + y, 5000); } catch (Throwable ignored) {}
    }
}
