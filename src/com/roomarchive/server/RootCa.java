package com.roomarchive.server;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 5.6.113：把 IK 抓包 CA 装进系统信任区（root）。
 *
 * 为什么值得做：Android 7 之后 App 默认不认用户证书，只有系统信任区的 CA 才能被
 * 绝大多数 App 接受——不装这一步，「整机抓包」永远只看到域名，看不到正文。
 *
 * 两条路：
 *   1) 直接写 /system/etc/security/cacerts/<hash>.0（老设备、system 可写才成功）；
 *   2) 生成 Magisk 模块 zip 到 Download，用户自己在 Magisk 里刷入后重启。
 * Android 10 之后系统分区基本都是只读动态分区，1) 大概率失败，所以 2) 是主路径。
 */
final class RootCa {

    static final class Result {
        boolean ok;
        String msg = "";
        File zip;
    }

    /** 试一下这台设备有没有可用的 su（10 秒超时，不阻塞界面太久）。 */
    static boolean hasRoot() {
        try {
            Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            String out = read(p, 4000);
            try { p.waitFor(); } catch (Throwable ignored) {}
            return out != null && out.contains("uid=0");
        } catch (Throwable t) {
            return false;
        }
    }

    /** 系统按「证书 subject 的 hash」找文件名，两个算法都写一份，命中率最高。 */
    static String[] hashes(byte[] der) {
        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            X509Certificate x = (X509Certificate) cf.generateCertificate(new java.io.ByteArrayInputStream(der));
            byte[] enc = x.getSubjectX500Principal().getEncoded();
            String a = le(MessageDigest.getInstance("MD5").digest(enc));
            String b = le(MessageDigest.getInstance("SHA-1").digest(enc));
            return new String[]{a, b};
        } catch (Throwable t) {
            return new String[]{"9a8b7c6d"};
        }
    }

    private static String le(byte[] d) {
        int a = d[0] & 0xFF, b = d[1] & 0xFF, c = d[2] & 0xFF, e = d[3] & 0xFF;
        return String.format(java.util.Locale.US, "%02x%02x%02x%02x", e, c, b, a);
    }

    /** 主入口：先试直写系统分区，再补一个 Magisk 模块兜底。 */
    static Result install(Context c) {
        Result r = new Result();
        byte[] der;
        try {
            der = CaptureCa.caDer(c);
            if (der == null || der.length == 0) {
                r.msg = "CA 还没生成，先打开一次抓包页再来";
                return r;
            }
        } catch (Throwable t) {
            r.msg = "取 CA 失败：" + t.getClass().getSimpleName();
            return r;
        }
        // 先落一份到自己的私有目录，root 侧从这儿 cp，省得处理管道转义
        File local = new File(c.getFilesDir(), "ikca_sys.der");
        try {
            FileOutputStream o = new FileOutputStream(local);
            o.write(der);
            o.getFD().sync();
            o.close();
        } catch (Throwable t) {
            r.msg = "写临时文件失败：" + t.getClass().getSimpleName();
            return r;
        }

        String[] h = hashes(der);
        StringBuilder sb = new StringBuilder();
        boolean wrote = false;
        if (hasRoot()) {
            String cmd = "mkdir -p /data/local/tmp/ikca && cp " + local.getAbsolutePath() + " /data/local/tmp/ikca/ca.der"
                    + " ; (mount -o rw,remount /system 2>/dev/null || mount -o rw,remount / 2>/dev/null) ; "
                    + forEach(h, "cat /data/local/tmp/ikca/ca.der > /system/etc/security/cacerts/", ".0 ; chmod 644 /system/etc/security/cacerts/", ".0")
                    + " ; ls -l /system/etc/security/cacerts/" + h[0] + ".0 2>&1";
            String out = runRoot(cmd, 20000);
            sb.append("直写系统分区：").append(out == null ? "无输出" : out.trim()).append('\n');
            wrote = out != null && out.contains(h[0] + ".0") && !out.contains("No such file")
                    && !out.contains("Permission denied") && !out.contains("Read-only");
        } else {
            sb.append("这台设备没拿到 root（su 不可用），只能走 Magisk 模块。\n");
        }

        File zip = magiskModule(c, der, h);
        if (zip != null) {
            r.zip = zip;
            sb.append("Magisk 模块已生成：").append(zip.getAbsolutePath()).append('\n');
        }
        try {
            CaptureCa.resetInstalledCache();
        } catch (Throwable ignored) {}

        boolean installed;
        try { installed = CaptureCa.installed(c); } catch (Throwable t) { installed = false; }
        r.ok = installed || wrote || zip != null;
        sb.append(installed ? "系统信任区里已经能看到这张 CA 了。" : "系统还没认到这张 CA（直写失败就走模块，刷入后重启生效）。");
        r.msg = sb.toString().trim();
        return r;
    }

    private static String forEach(String[] h, String pre, String mid, String post) {
        StringBuilder sb = new StringBuilder();
        for (String x : h) {
            if (sb.length() > 0) sb.append(" ; ");
            sb.append(pre).append(x).append(mid).append(x).append(post);
        }
        return sb.toString();
    }

    /** 生成标准 Magisk 模块：重启后 CA 就在系统信任区里。 */
    private static File magiskModule(Context c, byte[] der, String[] h) {
        try {
            File out = FileStore.outDir(c);
            if (out == null) out = c.getExternalFilesDir(null);
            if (out == null) return null;
            File dir = new File(out, "抓包");
            if (!dir.exists()) dir.mkdirs();
            File zip = new File(dir, "IK抓包CA-系统证书.zip");
            if (zip.exists()) zip.delete();
            ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip));
            entry(z, "module.prop",
                    "id=ik_capture_ca\nname=IK 抓包 CA\nversion=1.0\nversionCode=1\n"
                            + "author=IK Tools\ndescription=把 IK 抓包 CA 装进系统信任区（重启后生效）\n");
            entry(z, "system/etc/security/cacerts/" + h[0] + ".0", new String(der, "ISO-8859-1"));
            String alt = new String(der, "ISO-8859-1");
            entry(z, "system/etc/security/cacerts/" + h[1] + ".0", alt);
            entry(z, "README.txt", "刷入本模块后重启，IK 抓包 CA 即进入系统信任区。\n"
                    + "文件名：" + h[0] + ".0 / " + h[1] + ".0\n卸载模块或删除文件即可移除。\n");
            z.close();
            return zip;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void entry(ZipOutputStream z, String name, String body) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(body.getBytes("ISO-8859-1"));
        z.closeEntry();
    }

    private static String runRoot(String cmd, int timeoutMs) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            String out = read(p, timeoutMs);
            try { p.waitFor(); } catch (Throwable ignored) {}
            return out;
        } catch (Throwable t) {
            return "执行失败：" + t.getClass().getSimpleName();
        }
    }

    private static String read(Process p, int timeoutMs) {
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        Thread t = new Thread(() -> {
            try {
                InputStream in = p.getInputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) {
                    bo.write(b, 0, n);
                    if (bo.size() > 64 * 1024) break;
                }
            } catch (Throwable ignored) {}
        });
        t.setDaemon(true);
        t.start();
        try { t.join(timeoutMs); } catch (Throwable ignored) {}
        try { return new String(bo.toByteArray(), "UTF-8"); } catch (Throwable e) { return ""; }
    }
}
