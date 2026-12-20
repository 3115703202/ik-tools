package com.roomarchive.server;

import java.util.Locale;

/**
 * 被控端设备状态：一次 shell 往返取回电量、温度、内存、存储，拼成一行给控制页顶部显示。
 * 全部走 ADB shell 读取，被控端不需要装任何东西。
 */
public final class RemoteStatus {

    public static final class Info {
        public int level = -1;      // 电量百分比
        public int temp = -1;       // 电池温度（0.1℃）
        public long memTotal = 0;   // KB
        public long memFree = 0;    // KB（可用）
        public long diskTotal = 0;  // KB
        public long diskFree = 0;   // KB

        public boolean ok() {
            return level >= 0 || memTotal > 0 || diskTotal > 0;
        }

        public String line() {
            StringBuilder sb = new StringBuilder();
            if (level >= 0) sb.append("电量 ").append(level).append('%');
            if (temp > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(String.format(Locale.US, "%.1f℃", temp / 10f));
            }
            if (memTotal > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("内存 ").append(kb(memTotal - memFree)).append('/').append(kb(memTotal));
            }
            if (diskTotal > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("存储 ").append(kb(diskTotal - diskFree)).append('/').append(kb(diskTotal));
            }
            return sb.toString();
        }

        private static String kb(long v) {
            if (v <= 0) return "0";
            double g = v / 1048576.0;
            if (g >= 1) return String.format(Locale.US, "%.1fG", g);
            return String.format(Locale.US, "%.0fM", v / 1024.0);
        }
    }

    /** 一次 shell 把三样都拿回来，比连发三条命令省往返。 */
    public static Info read(AdbRemote adb) {
        Info in = new Info();
        if (adb == null) return in;
        String out;
        try {
            out = adb.exec("dumpsys battery; echo ---MEM; cat /proc/meminfo; echo ---DISK; df /data", 12000);
        } catch (Throwable t) {
            return in;
        }
        if (out == null) return in;
        String mem = "", disk = "";
        int mi = out.indexOf("---MEM");
        int di = out.indexOf("---DISK");
        if (mi >= 0) {
            int end = di > mi ? di : out.length();
            mem = out.substring(mi + 6, end);
        }
        if (di >= 0) disk = out.substring(di + 8);

        for (String line : out.split("\n")) {
            String t = line.trim();
            if (t.startsWith("level:") && in.level < 0) {
                in.level = num(t.substring(6), -1);
            } else if (t.startsWith("temperature:") && in.temp < 0) {
                in.temp = num(t.substring(12), -1);
            }
        }
        for (String line : mem.split("\n")) {
            String t = line.trim();
            if (t.startsWith("MemTotal:")) in.memTotal = (long) num(t.replace("MemTotal:", "").replace("kB", "").trim(), 0);
            else if (t.startsWith("MemAvailable:")) in.memFree = (long) num(t.replace("MemAvailable:", "").replace("kB", "").trim(), 0);
        }
        // df 第一行是表头，取最后一行的 total / available（单位 KB）
        String[] rows = disk.split("\n");
        for (int i = rows.length - 1; i >= 0; i--) {
            String[] p = rows[i].trim().split("\\s+");
            if (p.length >= 4 && isNum(p[1]) && isNum(p[3])) {
                in.diskTotal = (long) num(p[1], 0);
                in.diskFree = (long) num(p[3], 0);
                break;
            }
        }
        return in;
    }

    private static boolean isNum(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static int num(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }
}
