package com.roomarchive.server;

/**
 * 手机控手机 · 读被控机界面文本。
 *
 * uiautomator dump 是系统自带能力，不需要 root，也不需要被控端装任何东西。
 * 一次 dump 大概 0.6~1.5 秒，所以只在「等文字出现」和「关键词筛选」时用，
 * 不要放进每一步的循环里。
 */
public final class UiText {

    private static final String TMP = "/sdcard/ik_ui_dump.xml";

    private UiText() {}

    /** 当前界面的 XML；失败返回空串 */
    public static String dump(AdbRemote adb) {
        if (adb == null || !adb.isReady()) return "";
        try {
            adb.exec("uiautomator dump " + TMP, 15000);
            String xml = adb.exec("cat " + TMP, 15000);
            return xml == null ? "" : xml;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 界面上有没有这段文字（包含匹配） */
    public static boolean hasText(AdbRemote adb, String text) {
        if (text == null || text.isEmpty()) return false;
        String xml = dump(adb);
        return !xml.isEmpty() && xml.contains(text);
    }

    /**
     * 等文字出现。
     *
     * @return true = 等到了；false = 超时
     */
    public static boolean waitText(AdbRemote adb, String text, long timeoutMs,
                                   java.util.concurrent.atomic.AtomicBoolean stop) {
        long end = System.currentTimeMillis() + Math.max(1000, timeoutMs);
        while (System.currentTimeMillis() < end) {
            if (stop != null && stop.get()) return false;
            if (hasText(adb, text)) return true;
            DouyinRemote.sleep(700, stop);
        }
        return false;
    }
}
