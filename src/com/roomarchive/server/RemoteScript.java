package com.roomarchive.server;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 手机控手机 · 脚本执行器。
 *
 * 在原来「点击 / 滑动 / 按键 / 输入」四种步骤上加了三种：
 *   sleep     纯等待
 *   waitText  等界面上出现某段文字（uiautomator dump）
 *   findTap   等画面里出现某张小图，出现就点它（模板匹配）
 * 录制的原始节奏（t 字段）默认保留，也可以关掉按顺序连打。
 */
public final class RemoteScript {

    public interface Log { void on(String s); }

    public static final String K_TAP = "tap";
    public static final String K_SWIPE = "swipe";
    public static final String K_KEY = "key";
    public static final String K_TEXT = "text";
    public static final String K_SLEEP = "sleep";
    public static final String K_WAIT_TEXT = "waitText";
    public static final String K_FIND_TAP = "findTap";

    private RemoteScript() {}

    /**
     * @param loops      -1 表示无限循环
     * @param keepTiming 是否按录制时的相对时间等待
     */
    public static void run(AdbRemote adb, List<JSONObject> steps, int loops, boolean keepTiming,
                           AtomicBoolean stop, Log log) {
        if (adb == null || !adb.isReady() || steps == null || steps.isEmpty()) return;
        int round = 0;
        while (stop == null || !stop.get()) {
            if (loops >= 0 && round >= loops) break;
            round++;
            long base = System.currentTimeMillis();
            for (JSONObject o : steps) {
                if (stop != null && stop.get()) return;
                try {
                    if (keepTiming && o.has("t")) {
                        long target = base + o.optInt("t", 0);
                        long now = System.currentTimeMillis();
                        if (target > now) DouyinRemote.sleep(target - now, stop);
                    }
                    String k = o.optString("k");
                    if (K_TAP.equals(k)) {
                        adb.exec("input tap " + o.optInt("x") + " " + o.optInt("y"), 5000);
                    } else if (K_SWIPE.equals(k)) {
                        adb.exec("input swipe " + o.optInt("x") + " " + o.optInt("y")
                                + " " + o.optInt("x2") + " " + o.optInt("y2")
                                + " " + Math.max(80, o.optInt("d", 200)), 6000);
                    } else if (K_KEY.equals(k)) {
                        adb.exec("input keyevent " + o.optInt("c"), 5000);
                    } else if (K_TEXT.equals(k)) {
                        String s = o.optString("s", "");
                        if (!isAscii(s)) {
                            // 中文走剪贴板：让被控端 IK 写剪贴板，再粘贴
                            String b64 = android.util.Base64.encodeToString(
                                    s.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
                            adb.exec("am broadcast -a " + PlatformRemote.ACTION_CLIP + " --es b64 " + b64, 6000);
                            DouyinRemote.sleep(400, stop);
                            adb.exec("input keyevent 279", 4000);
                        } else {
                            adb.exec("input text " + s.replace(" ", "%s"), 5000);
                        }
                    } else if (K_SLEEP.equals(k)) {
                        DouyinRemote.sleep(Math.max(100, o.optInt("ms", 1000)), stop);
                    } else if (K_WAIT_TEXT.equals(k)) {
                        String want = o.optString("s", "");
                        long to = Math.max(2000, o.optInt("to", 15000));
                        if (log != null) log.on("等界面出现「" + want + "」");
                        boolean ok = UiText.waitText(adb, want, to, stop);
                        if (log != null) log.on(ok ? ("看到了「" + want + "」") : ("等超时：" + want));
                    } else if (K_FIND_TAP.equals(k)) {
                        String img = o.optString("img", "");
                        long to = Math.max(2000, o.optInt("to", 15000));
                        float th = (float) Math.max(0.5, Math.min(0.99, o.optDouble("th", 0.86)));
                        if (log != null) log.on("在画面里找目标图");
                        boolean hit = findAndTap(adb, img, th, to, stop);
                        if (log != null) log.on(hit ? "找到并点了" : "超时没找到目标图");
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    /** 循环截图找图，命中就点中心，返回是否命中 */
    private static boolean findAndTap(AdbRemote adb, String imgPath, float th, long timeoutMs,
                                      AtomicBoolean stop) {
        if (imgPath == null || imgPath.isEmpty()) return false;
        Bitmap raw = BitmapFactory.decodeFile(imgPath);
        if (raw == null) return false;
        // 模板只编译一次：灰度数组按倍率缓存，整轮找图复用
        final ImageMatch.Tpl tpl = ImageMatch.compile(raw);
        if (tpl == null) return false;
        long end = System.currentTimeMillis() + timeoutMs;
        try {
            while (System.currentTimeMillis() < end) {
                if (stop != null && stop.get()) return false;
                byte[] png = adb.screencap();
                if (png != null && png.length > 0) {
                    Bitmap big = BitmapFactory.decodeByteArray(png, 0, png.length);
                    if (big != null) {
                        int[] pt = ImageMatch.find(big, tpl, th);
                        big.recycle();
                        if (pt != null) {
                            adb.exec("input tap " + pt[0] + " " + pt[1], 5000);
                            return true;
                        }
                    }
                }
                DouyinRemote.sleep(600, stop);
            }
        } finally {
            try { raw.recycle(); } catch (Throwable ignored) {}
        }
        return false;
    }

    private static boolean isAscii(String s) {
        return s.matches("[\\x20-\\x7E]+");
    }
}
