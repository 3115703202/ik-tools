package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** RVC 基础模型包（HuBERT/FCPE/合成器模板）的安装与下载。 */
public final class RvcAssets {

    private static final String TAG = "IKRvcAssets";
    public static final String DIR = "rvc";
    /** 与 5.5.53 Release 资产同名；改版本时同步改这里。 */
    public static final String BASE_URL = "https://aka.doubaocdn.com/s/ifdHhV8gwk";
    private static final String[] BASE_URLS = {
            BASE_URL,
            "https://github.com/3115703202/ik-tools/releases/download/5.5.53/rvc-base.zip"
    };
    public static final long BASE_SIZE = 243_051_670L;
    /** Apache-2.0 的 VCTK 示例女声（p231），只含 .pth，不含索引。 */
    public static final String SAMPLE_URL = "https://aka.doubaocdn.com/s/rsACvKqadV";
    public static final long SAMPLE_SIZE = 55_193_241L;
    private static final String[] SAMPLE_URLS = {
            SAMPLE_URL,
            "https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p231/Fp231.pth?download=true"
    };
    public static final String BASE_SHA256 =
            "2e269d91c3a4d8aa7a854e4aae94b98590485386b0b12f6c17fbd1148f12793a";

    public interface Progress {
        void onProgress(long done, long total, String stage);
    }

    private RvcAssets() {}

    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), DIR);
    }

    public static boolean ready(Context ctx) {
        File d = dir(ctx);
        if (!new File(d, "hubert/manifest.json").isFile()) return false;
        if (!new File(d, "fcpe/manifest.json").isFile()) return false;
        File[] synth = new File(d, "synth").listFiles();
        return synth != null && synth.length > 0;
    }

    public static String status(Context ctx) {
        if (ready(ctx)) return I18n.t("基础模型已就绪");
        File d = dir(ctx);
        if (!d.isDirectory()) return I18n.t("还没有下载 RVC 基础模型（约 232MB）");
        return I18n.t("基础模型不完整，请重新下载或导入基础包");
    }

    /** 下载并解压基础包；失败时抛出带中文原因的异常。 */
    public static void download(Context ctx, Progress p) throws Exception {
        File zip = new File(ctx.getCacheDir(), "rvc-base.zip");
        if (!zip.isFile() || zip.length() != BASE_SIZE) {
            HttpURLConnection c = null;
            IOException last = null;
            for (String url : BASE_URLS) {
                try { c = open(url); break; }
                catch (IOException e) { last = e; }
            }
            if (c == null) throw last == null ? new IOException(I18n.t("无法连接模型服务器")) : last;
            long total = c.getContentLengthLong();
            if (total <= 0) total = BASE_SIZE;
            if (p != null) p.onProgress(0, total, I18n.t("连接模型服务器"));
            InputStream in = new BufferedInputStream(c.getInputStream(), 1 << 20);
            FileOutputStream out = new FileOutputStream(zip);
            byte[] buf = new byte[1 << 20];
            long done = 0;
            int n;
            try {
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (p != null) p.onProgress(done, total, I18n.t("下载基础模型"));
                }
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
                try { out.close(); } catch (Throwable ignored) {}
                c.disconnect();
            }
            if (done < 10_000_000L) throw new IOException(I18n.t("下载不完整（") + done + I18n.t(" 字节）"));
        }
        installZip(ctx, zip, p);
        // 安装成功后不保留 232MB 的压缩包缓存
        //noinspection ResultOfMethodCallIgnored
        zip.delete();
    }

    /** 下载 VCTK 示例女声 .pth，返回本地文件；只在基础模型已就绪时调用。 */
    public static File downloadSample(Context ctx, Progress p) throws Exception {
        File out = new File(ctx.getCacheDir(), "vctk-p231.pth");
        if (out.isFile() && out.length() == SAMPLE_SIZE) return out;
        HttpURLConnection c = null;
        IOException last = null;
        for (String url : SAMPLE_URLS) {
            try { c = open(url); break; }
            catch (IOException e) { last = e; }
        }
        if (c == null) throw last == null ? new IOException(I18n.t("无法连接示例音色服务器")) : last;
        long total = c.getContentLengthLong();
        if (total <= 0) total = SAMPLE_SIZE;
        InputStream in = new BufferedInputStream(c.getInputStream(), 1 << 20);
        FileOutputStream fo = new FileOutputStream(out);
        byte[] buf = new byte[1 << 20];
        long done = 0;
        int n;
        try {
            while ((n = in.read(buf)) >= 0) {
                fo.write(buf, 0, n);
                done += n;
                if (p != null) p.onProgress(done, total, I18n.t("下载示例音色"));
            }
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { fo.close(); } catch (Throwable ignored) {}
            c.disconnect();
        }
        if (out.length() != SAMPLE_SIZE) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw new IOException(I18n.t("示例音色下载不完整（") + out.length() + I18n.t(" 字节）"));
        }
        return out;
    }

    /** 从本地 zip 或 SAF 流安装；zip 内可以直接是 rvc/...，也可以直接是 hubert/...。 */
    public static void installZip(Context ctx, File zip, Progress p) throws Exception {
        try (InputStream in = new BufferedInputStream(new FileInputStream(zip), 1 << 20)) {
            installZip(ctx, in, p);
        }
    }

    public static void installZip(Context ctx, InputStream raw, Progress p) throws Exception {
        File tmp = new File(ctx.getFilesDir(), DIR + ".tmp");
        deleteTree(tmp);
        long done = 0;
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw, 1 << 20))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String name = e.getName().replace('\\', '/');
                if (name.startsWith(DIR + "/")) name = name.substring(DIR.length() + 1);
                if (name.isEmpty() || e.isDirectory() || name.contains("..")) continue;
                File out = new File(tmp, name);
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                    throw new IOException(I18n.t("无法创建目录 ") + parent);
                try (FileOutputStream fo = new FileOutputStream(out)) {
                    byte[] buf = new byte[1 << 20];
                    int n;
                    while ((n = zip.read(buf)) >= 0) {
                        fo.write(buf, 0, n);
                        done += n;
                        if (p != null) p.onProgress(done, BASE_SIZE, I18n.t("解压基础模型"));
                    }
                }
            }
        }
        if (!new File(tmp, "hubert/manifest.json").isFile()) {
            deleteTree(tmp);
            throw new IllegalArgumentException(I18n.t("不是 RVC 基础包（缺少 hubert/manifest.json）"));
        }
        File dest = dir(ctx);
        deleteTree(dest);
        if (!tmp.renameTo(dest)) {
            deleteTree(tmp);
            throw new IOException(I18n.t("无法把基础模型移动到 ") + dest);
        }
        if (p != null) p.onProgress(BASE_SIZE, BASE_SIZE, I18n.t("基础模型已就绪"));
    }

    public static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static HttpURLConnection open(String url) throws IOException {
        URL u = new URL(url);
        HttpURLConnection c = null;
        for (int i = 0; i < 8; i++) {
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(20_000);
            c.setReadTimeout(60_000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "IK-Tools-RVC");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("HTTP " + code + I18n.t(" 没有跳转地址"));
                u = new URL(u, loc);
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code + "：" + url);
            }
            return c;
        }
        throw new IOException(I18n.t("跳转次数过多"));
    }
}
