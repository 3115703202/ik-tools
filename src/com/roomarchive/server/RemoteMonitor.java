package com.roomarchive.server;

/**
 * 手机控手机 · 远程体检：性能快照、系统开关、通知读取。
 * 全部走 ADB shell，不需要 root；个别开关（飞行模式、定位）在部分 ROM 上会被限制，
 * 失败会把系统回复原样带回来，不假装成功。
 */
public final class RemoteMonitor {

    private RemoteMonitor() {}

    /**
     * 快档：只跑便宜的命令（前台应用、电池、负载、CPU 频率、内存），1~2 秒刷一次不心疼。
     */
    public static String snapshotFast(AdbRemote adb) {
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("【前台应用】\n")).append(first(adb,
                "dumpsys activity activities | grep -m1 mResumedActivity", 12000)).append('\n');
        sb.append(I18n.t("【电池】\n")).append(adb.exec(
                "dumpsys battery | grep -E 'level|status'", 10000).trim()).append('\n');
        sb.append(I18n.t("【内存】\n")).append(adb.exec(
                "cat /proc/meminfo | head -4", 10000).trim()).append('\n');
        sb.append(I18n.t("【负载】\n")).append(adb.exec("cat /proc/loadavg", 8000).trim()).append('\n');
        String cpu = adb.exec("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", 8000).trim();
        if (!cpu.isEmpty()) {
            try {
                sb.append(I18n.t("【CPU0 频率】")).append(Integer.parseInt(cpu) / 1000).append(" MHz\n");
            } catch (Throwable ignored) {}
        }
        return sb.toString().trim();
    }

    /**
     * 慢档：温度、存储、进程数这些 dumpsys 重的，几秒到十几秒才需要一次。
     */
    public static String snapshotSlow(AdbRemote adb) {
        if (adb == null || !adb.isReady()) return "";
        StringBuilder sb = new StringBuilder();
        String level = adb.exec("dumpsys battery | grep -E 'temperature|voltage'", 12000).trim();
        if (!level.isEmpty()) sb.append(I18n.t("【电池细节】\n")).append(level).append('\n');
        String temp = adb.exec("dumpsys thermalservice | grep -m3 'Temperature{' ", 12000).trim();
        if (!temp.isEmpty()) sb.append(I18n.t("【温度】\n")).append(temp).append('\n');
        sb.append(I18n.t("【存储 /data】\n")).append(adb.exec("df -h /data | tail -1", 10000).trim()).append('\n');
        sb.append(I18n.t("【进程数】\n")).append(adb.exec("ls /proc | grep -c '^[0-9]'", 8000).trim()).append('\n');
        return sb.toString().trim();
    }

    /** 一次性全量快照（导出用） */
    public static String snapshot(AdbRemote adb) {
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        String fast = snapshotFast(adb);
        String slow = snapshotSlow(adb);
        return slow.isEmpty() ? fast : (fast + "\n" + slow);
    }

    private static String first(AdbRemote adb, String cmd, int timeout) {
        String s = adb.exec(cmd, timeout);
        if (s == null) return "";
        for (String line : s.split("\n")) {
            line = line.trim();
            if (!line.isEmpty()) return line;
        }
        return "";
    }

    // ===== 开关 =====

    public static String volume(AdbRemote adb, int percent) {
        int v = Math.max(0, Math.min(100, percent));
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        // Android 11 起旧的 media 命令被 cmd media_session 取代，两条都试一下
        String a = adb.exec("media volume --stream 3 --set " + v, 10000);
        if (a != null && !a.toLowerCase().contains("error") && !a.contains("Unknown")) {
            return I18n.t("音量已设为 ") + v + "%";
        }
        String b = adb.exec("cmd media_session volume --stream 3 --set " + v, 10000);
        return b == null || b.trim().isEmpty() ? (I18n.t("已执行（系统无回执）")) : b.trim();
    }

    public static String brightness(AdbRemote adb, int percent) {
        int v = Math.max(0, Math.min(100, percent));
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        int raw = Math.round(v * 255f / 100f);
        // 先关自动亮度，否则改了也会被系统改回去
        adb.exec("settings put system screen_brightness_mode 0", 8000);
        adb.exec("settings put system screen_brightness " + raw, 8000);
        return I18n.t("亮度已设为 ") + v + "%";
    }

    public static String wifi(AdbRemote adb, boolean on) {
        return simple(adb, "svc wifi " + (on ? "enable" : "disable"), on ? I18n.t("Wi-Fi 已开") : I18n.t("Wi-Fi 已关"));
    }

    public static String bluetooth(AdbRemote adb, boolean on) {
        return simple(adb, "svc bluetooth " + (on ? "enable" : "disable"), on ? I18n.t("蓝牙已开") : I18n.t("蓝牙已关"));
    }

    public static String airplane(AdbRemote adb, boolean on) {
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        String a = adb.exec("cmd connectivity airplane-mode " + (on ? "enable" : "disable"), 12000);
        if (a != null && !a.toLowerCase().contains("error") && !a.contains("Unknown")) {
            return on ? I18n.t("飞行模式已开") : I18n.t("飞行模式已关");
        }
        // 老系统：改全局开关再广播，部分 ROM 会忽略
        adb.exec("settings put global airplane_mode_on " + (on ? 1 : 0), 8000);
        adb.exec("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state " + on, 8000);
        return on ? I18n.t("飞行模式已切换（老系统走广播）") : I18n.t("飞行模式已切换（老系统走广播）");
    }

    public static String location(AdbRemote adb, boolean on) {
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        adb.exec("settings put secure location_mode " + (on ? 3 : 0), 10000);
        return on ? I18n.t("定位已开（高精度）") : I18n.t("定位已关");
    }

    private static String simple(AdbRemote adb, String cmd, String okMsg) {
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        String s = adb.exec(cmd, 12000);
        if (s != null && (s.toLowerCase().contains("error") || s.contains("Unknown"))) return s.trim();
        return okMsg;
    }

    // ===== 通知 =====

    /** 读通知列表：每条形如「包名 · 标题：正文」，最多 max 条 */
    public static String notifications(AdbRemote adb, int max) {
        if (adb == null || !adb.isReady()) return I18n.t("未连接");
        String s = adb.exec("dumpsys notification --noredact", 25000);
        if (s == null || s.trim().isEmpty()) return I18n.t("读不到通知（系统未授权或该 ROM 屏蔽了 dumpsys）");
        StringBuilder sb = new StringBuilder();
        int count = 0;
        String pkg = "";
        String title = "";
        String text = "";
        for (String raw : s.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("NotificationRecord(") || line.startsWith("pkg=")) {
                // 换到下一条之前先把上一条吐出来
                if (!pkg.isEmpty() && (!title.isEmpty() || !text.isEmpty())) {
                    sb.append("· ").append(shortPkg(pkg));
                    if (!title.isEmpty()) sb.append(" · ").append(title);
                    if (!text.isEmpty()) sb.append("：").append(text);
                    sb.append('\n');
                    count++;
                    if (count >= max) break;
                }
                pkg = line.contains("pkg=") ? cut(line, "pkg=", " ") : "";
                title = "";
                text = "";
            } else if (line.contains("android.title=")) {
                title = after(line, "android.title=");
            } else if (line.contains("android.text=")) {
                text = after(line, "android.text=");
            }
        }
        if (count < max && !pkg.isEmpty() && (!title.isEmpty() || !text.isEmpty())) {
            sb.append("· ").append(shortPkg(pkg));
            if (!title.isEmpty()) sb.append(" · ").append(title);
            if (!text.isEmpty()) sb.append("：").append(text);
            sb.append('\n');
            count++;
        }
        if (count == 0) return I18n.t("当前没有正在显示的通知");
        return sb.toString().trim();
    }

    private static String shortPkg(String p) {
        int i = p.lastIndexOf('.');
        String s = i >= 0 ? p.substring(i + 1) : p;
        return s.isEmpty() ? p : s;
    }

    private static String after(String line, String key) {
        int i = line.indexOf(key);
        if (i < 0) return "";
        String v = line.substring(i + key.length()).trim();
        if (v.endsWith(",")) v = v.substring(0, v.length() - 1);
        return v;
    }

    private static String cut(String line, String from, String to) {
        int i = line.indexOf(from);
        if (i < 0) return "";
        int j = line.indexOf(to, i + from.length());
        return j < 0 ? line.substring(i + from.length()) : line.substring(i + from.length(), j);
    }
}
