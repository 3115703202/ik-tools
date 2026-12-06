package com.roomarchive.server;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 文件回收站：删除先进回收站，可还原或彻底清空。 */
public class TrashBin {

    public static File dir(Context c) {
        File d = new File(FileStore.outDir(c), ".trash");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 移入回收站；返回是否成功。 */
    public static boolean move(Context c, File f) {
        if (f == null || !f.exists()) return true;
        try {
            File d = dir(c);
            String name = System.currentTimeMillis() + "_" + f.getName();
            File dst = new File(d, name);
            if (f.renameTo(dst)) return true;
            // 跨分区时退化为复制后删除
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
            return f.delete() || !f.exists();
        } catch (Throwable t) {
            return false;
        }
    }

    public static List<File> list(Context c) {
        List<File> out = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.isFile()) out.add(f);
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    /** 还原：去掉时间戳前缀，放回原目录；重名自动加序号。 */
    public static File restore(Context c, File f, File targetDir) {
        try {
            String n = f.getName();
            int i = n.indexOf('_');
            String base = i > 0 ? n.substring(i + 1) : n;
            if (targetDir == null || !targetDir.exists()) targetDir = FileStore.outDir(c);
            File dst = new File(targetDir, base);
            int k = 1;
            while (dst.exists()) {
                int dot = base.lastIndexOf('.');
                String stem = dot > 0 ? base.substring(0, dot) : base;
                String ext = dot > 0 ? base.substring(dot) : "";
                dst = new File(targetDir, stem + "(" + (k++) + ")" + ext);
            }
            if (f.renameTo(dst)) return dst;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            in.close();
            out.close();
            f.delete();
            return dst;
        } catch (Throwable t) {
            return null;
        }
    }

    public static long size(Context c) {
        long s = 0;
        for (File f : list(c)) s += f.length();
        return s;
    }
}
