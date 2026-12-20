package com.roomarchive.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 手机控手机 · 远程应用管理：列表、停用、清数据、冻结解冻、导出安装包。 */
public final class RemoteApps {

    private RemoteApps() {}

    /** 第三方应用包名（-3），已排序 */
    public static List<String> thirdParty(AdbRemote adb) {
        return packages(adb, "pm list packages -3");
    }

    /** 全部包名（含系统），已排序；冻结/解冻时用得到 */
    public static List<String> all(AdbRemote adb) {
        return packages(adb, "pm list packages");
    }

    private static List<String> packages(AdbRemote adb, String cmd) {
        List<String> out = new ArrayList<>();
        if (adb == null || !adb.isReady()) return out;
        try {
            String s = adb.exec(cmd, 20000);
            for (String line : s.split("\n")) {
                line = line.trim();
                if (line.startsWith("package:")) out.add(line.substring(8));
            }
        } catch (Throwable ignored) {}
        Collections.sort(out);
        return out;
    }

    public static String uninstall(AdbRemote adb, String pkg) {
        return run(adb, "pm uninstall --user 0 " + pkg, 40000);
    }

    public static String forceStop(AdbRemote adb, String pkg) {
        return run(adb, "am force-stop " + pkg, 15000);
    }

    public static String clear(AdbRemote adb, String pkg) {
        return run(adb, "pm clear " + pkg, 20000);
    }

    /** 冻结：对当前用户禁用，图标还在但点不开，可随时解冻 */
    public static String freeze(AdbRemote adb, String pkg) {
        return run(adb, "pm disable-user --user 0 " + pkg, 20000);
    }

    public static String unfreeze(AdbRemote adb, String pkg) {
        return run(adb, "pm enable --user 0 " + pkg, 20000);
    }

    /** 取已安装 APK 的第一条路径（split 应用会返回多条，取 base） */
    public static String apkPath(AdbRemote adb, String pkg) {
        if (adb == null || !adb.isReady()) return "";
        try {
            String s = adb.exec("pm path " + pkg, 12000);
            for (String line : s.split("\n")) {
                line = line.trim();
                if (line.startsWith("package:")) return line.substring(8);
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /** 把对方已装应用的安装包拉回本地，返回本地文件路径（失败返回空串） */
    public static String exportApk(AdbRemote adb, String pkg, java.io.File dir, String fileName) {
        String path = apkPath(adb, pkg);
        if (path.isEmpty()) return "";
        try {
            byte[] data = adb.pull(path);
            if (data == null || data.length == 0) return "";
            java.io.File f = new java.io.File(dir, fileName);
            try (java.io.OutputStream o = new java.io.FileOutputStream(f)) {
                o.write(data);
            }
            return f.getAbsolutePath();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String run(AdbRemote adb, String cmd, int timeout) {
        if (adb == null || !adb.isReady()) return "未连接";
        try {
            String s = adb.exec(cmd, timeout);
            return s == null || s.trim().isEmpty() ? "已执行" : s.trim();
        } catch (Throwable t) {
            return "失败：" + t.getMessage();
        }
    }
}
