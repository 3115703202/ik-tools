package com.roomarchive.server;

import android.app.ActivityManager;
import android.content.Context;

import java.io.File;
import java.io.FileInputStream;

/**
 * 沙箱运行卫生（1000 条建议 185 / 216 / 217 / 174）：
 *
 * 沙箱是在宿主进程里再跑一个 App，所以「跑完不干净」的代价比系统安装大得多——
 * 泄漏的 fd、线程、缓存全挂在 IK 自己身上。这里在每次退出沙箱时量一次，
 * 连续三次上涨就当成泄漏提示出来，而不是等整机卡了才猜。
 *
 * 无痕模式（174）在这里收尾：退出即清 cache / code_cache / WebView 数据。
 */
public final class SandboxWatch {

    private SandboxWatch() {}

    /** 本进程当前打开的 fd 数：泄漏最直观的一个指标。 */
    public static int fdCount() {
        try {
            String[] ls = new File("/proc/self/fd").list();
            return ls == null ? -1 : ls.length;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 线程数直接从 /proc/self/status 读，比 Thread.activeCount 准（含 native 起的）。 */
    public static int threadCount() {
        try (FileInputStream in = new FileInputStream("/proc/self/status")) {
            byte[] buf = new byte[4096];
            int n = in.read(buf);
            if (n <= 0) return -1;
            String s = new String(buf, 0, n, "UTF-8");
            int i = s.indexOf("Threads:");
            if (i < 0) return -1;
            int j = i + 8;
            StringBuilder sb = new StringBuilder();
            while (j < s.length()) {
                char c = s.charAt(j);
                if (c < '0' || c > '9') break;
                sb.append(c);
                j++;
            }
            return sb.length() == 0 ? -1 : Integer.parseInt(sb.toString());
        } catch (Throwable t) {
            return -1;
        }
    }

    public static long availMb(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return -1;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.availMem / 1048576L;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 一行快照：「fd 132 · 线程 41 · 可用 3.2 GB」。 */
    public static String sample(Context c) {
        int fd = fdCount(), th = threadCount();
        long mb = availMb(c);
        return I18n.t("fd ") + (fd < 0 ? "?" : String.valueOf(fd))
                + I18n.t(" · 线程 ") + (th < 0 ? "?" : String.valueOf(th))
                + I18n.t(" · 可用 ") + (mb < 0 ? "?" : String.format(java.util.Locale.US, "%.1f GB", mb / 1024f));
    }

    /**
     * 沙箱最后一个页面销毁后调用：落一条快照、判断 fd 是否连续上涨、无痕则清缓存。
     */
    public static void afterExit(Context c, String pkg) {
        if (c == null || pkg == null || pkg.isEmpty()) return;
        try {
            int fd = fdCount(), th = threadCount();
            SandboxStore.recordWatch(c, pkg, sample(c), fd, th);
            SandboxStore.App a = SandboxStore.get(c, pkg);
            if (a != null && a.fdGrow >= 3) {
                SandboxStore.appendNote(c, pkg, I18n.t("E-VM-018 连续 3 次退出时 fd 都在涨，这个应用可能有资源泄漏"));
            }
            if (a != null && a.incognito) {
                long freed = SandboxStore.incognitoWipe(c, pkg);
                DiagLog.mark(I18n.t("沙箱"), I18n.t("无痕清空"),
                        pkg + " " + String.format(java.util.Locale.US, "%.1f MB", freed / 1048576f));
            }
        } catch (Throwable ignored) {}
    }
}
