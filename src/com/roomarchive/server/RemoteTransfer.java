package com.roomarchive.server;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 手机控手机 · 文件传输（流式）。
 *
 * 之前下载 / 上传 / 批量装 APK 都是把整个文件读成 byte[] 再处理，
 * 一个几百 MB 的录屏或视频包直接就 OOM。这里统一改成按 32KB 块边收边写、
 * 边读边发，内存占用和文件大小无关，同时给进度回调。
 */
public final class RemoteTransfer {

    /** 进度回调；cancelled 返回 true 时尽快停手。 */
    public interface Progress {
        void onProgress(long done, long total);

        boolean cancelled();
    }

    private RemoteTransfer() {}

    /** 远端文件大小，拿不到返回 -1（只用于算百分比，不影响传输） */
    public static long sizeOf(AdbRemote adb, String remote) {
        if (adb == null || !adb.isReady()) return -1;
        try {
            String s = adb.exec("stat -c %s " + RemoteFiles.quote(remote) + " 2>/dev/null || wc -c < "
                    + RemoteFiles.quote(remote), 8000);
            if (s == null) return -1;
            for (String line : s.split("\n")) {
                line = line.trim();
                if (line.isEmpty()) continue;
                try {
                    long v = Long.parseLong(line);
                    if (v >= 0) return v;
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    /**
     * 把远端文件流式拉到本地。
     *
     * @return 实际写入字节数
     */
    public static long pullToFile(final AdbRemote adb, final String remote, File local,
                                  final Progress p) throws IOException {
        if (adb == null || !adb.isReady()) throw new IOException("未连接");
        final long total = sizeOf(adb, remote);
        final long[] done = {0};
        File parent = local.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(local)) {
            long n = adb.pullStream(remote, (data, len) -> {
                if (p != null && p.cancelled()) throw new IOException("已取消");
                out.write(data, 0, len);
                done[0] += len;
                if (p != null) p.onProgress(done[0], total);
            });
            out.flush();
            return n;
        }
    }

    /**
     * 把本地文件流式推到远端。
     *
     * @return 实际发送字节数
     */
    public static long pushFile(final AdbRemote adb, final File local, final String remote,
                                final Progress p) throws IOException {
        if (adb == null || !adb.isReady()) throw new IOException("未连接");
        final long total = local.length();
        final long[] done = {0};
        try (final InputStream in = new FileInputStream(local)) {
            return adb.pushStream(remote, 0644, total, (buf, off, len) -> {
                if (p != null && p.cancelled()) return -1;
                int n = in.read(buf, off, len);
                if (n > 0) {
                    done[0] += n;
                    if (p != null) p.onProgress(done[0], total);
                }
                return n;
            });
        }
    }

    /** 把本地目录内容写到远端单个文件的辅助：仅用于小文本 */
    public static void writeText(AdbRemote adb, String remote, String text) throws IOException {
        byte[] data = text.getBytes("UTF-8");
        adb.push(data, remote);
    }

    /** 供 UI 显示的进度文本 */
    public static String label(long done, long total) {
        if (total <= 0) return RemoteFiles.human(done);
        int pct = (int) Math.min(100, done * 100 / total);
        return pct + "% · " + RemoteFiles.human(done) + " / " + RemoteFiles.human(total);
    }

    /** 确保本地目录存在 */
    public static File dir(File base) {
        if (base != null && !base.exists()) base.mkdirs();
        return base;
    }

    /** 去掉扩展名，用于生成不重名的目标文件 */
    public static String baseName(String name) {
        int i = name.lastIndexOf('.');
        return i > 0 ? name.substring(0, i) : name;
    }

    /** 同名文件自动加 (1)(2)，不覆盖已有下载 */
    public static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = baseName(name);
        String ext = name.substring(base.length());
        for (int i = 1; i < 1000; i++) {
            File t = new File(dir, base + "(" + i + ")" + ext);
            if (!t.exists()) return t;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    /** 直接写 ByteArrayOutputStream 的落地版（保留给老调用方） */
    public static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
