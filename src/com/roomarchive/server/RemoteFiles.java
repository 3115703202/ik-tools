package com.roomarchive.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 手机控手机 · 远程文件工具：目录列表、打包、重命名、删除、新建目录。 */
public final class RemoteFiles {

    public static final class Entry {
        public String name = "";
        public boolean dir = false;
        public long size = 0;

        public String label() {
            if (dir) return "📁 " + name;
            return "📄 " + name + (size > 0 ? "  " + human(size) : "");
        }
    }

    private RemoteFiles() {}

    /** 列一层目录。返回 null 表示读失败（权限或路径不存在）。 */
    public static List<Entry> list(AdbRemote adb, String path) {
        if (adb == null || !adb.isReady()) return null;
        List<Entry> out = new ArrayList<>();
        try {
            // -a 连隐藏文件一起，-p 给目录补斜杠，后面按斜杠判断是否目录
            String s = adb.exec("ls -apl " + quote(path) + " 2>&1", 15000);
            if (s == null) return null;
            boolean denied = false;
            for (String line : s.split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("total ")) continue;
                if (line.startsWith("ls:") || line.contains("Permission denied") || line.contains("No such file")) {
                    denied = true;
                    continue;
                }
                // 形如：-rw-rw---- 1 root sdcard_rw 1234 2026-12-20 10:00 name
                String[] parts = line.split("\\s+");
                if (parts.length < 6) continue;
                String perms = parts[0];
                if (perms.isEmpty()) continue;
                char t = perms.charAt(0);
                if (t != '-' && t != 'd' && t != 'l') continue;
                // 文件名可能带空格：从第 7 段开始拼
                StringBuilder name = new StringBuilder();
                for (int i = 6; i < parts.length; i++) {
                    if (name.length() > 0) name.append(' ');
                    name.append(parts[i]);
                }
                if (name.length() == 0) continue;
                Entry e = new Entry();
                e.name = name.toString();
                e.dir = t == 'd' || e.name.endsWith("/");
                if (e.dir && e.name.endsWith("/")) e.name = e.name.substring(0, e.name.length() - 1);
                try { e.size = Long.parseLong(parts[4]); } catch (Throwable ignored) {}
                out.add(e);
            }
            if (out.isEmpty() && denied) return null;
        } catch (Throwable ignored) {
            return null;
        }
        Collections.sort(out, (a, b) -> {
            if (a.dir != b.dir) return a.dir ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return out;
    }

    public static String parentOf(String path) {
        if (path == null || path.isEmpty()) return "/";
        String p = path;
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        int i = p.lastIndexOf('/');
        if (i <= 0) return "/";
        return p.substring(0, i);
    }

    public static String join(String dir, String name) {
        if (dir == null || dir.isEmpty()) return "/" + name;
        return dir.endsWith("/") ? dir + name : dir + "/" + name;
    }

    /** 把整个目录打成 tar.gz，方便一次拉回本地（不压缩太多，图省电） */
    public static String tarDir(AdbRemote adb, String dir, String tarPath) {
        if (adb == null || !adb.isReady()) return "";
        try {
            String parent = parentOf(dir);
            String base = dir.substring(dir.lastIndexOf('/') + 1);
            adb.exec("cd " + quote(parent) + " && tar -czf " + quote(tarPath) + " " + quote(base), 120000);
            String chk = adb.exec("ls -l " + quote(tarPath), 12000);
            return chk != null && chk.contains(tarPath) ? tarPath : "";
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean mkdir(AdbRemote adb, String path) {
        return adb != null && adb.isReady() && adb.exec("mkdir -p " + quote(path), 12000) != null;
    }

    public static boolean rename(AdbRemote adb, String from, String to) {
        return adb != null && adb.isReady()
                && adb.exec("mv -f " + quote(from) + " " + quote(to), 20000) != null;
    }

    public static boolean delete(AdbRemote adb, String path) {
        if (adb == null || !adb.isReady()) return false;
        try {
            adb.exec("rm -rf " + quote(path), 30000);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String quote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    public static String human(long v) {
        if (v >= 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.1fG", v / 1073741824.0);
        if (v >= 1024L * 1024) return String.format(java.util.Locale.US, "%.1fM", v / 1048576.0);
        if (v >= 1024) return String.format(java.util.Locale.US, "%.0fK", v / 1024.0);
        return v + "B";
    }
}
