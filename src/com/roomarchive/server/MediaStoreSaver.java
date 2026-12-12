package com.roomarchive.server;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 网盘解析出的图片/视频写入系统相册目录。
 * Android 10+ 走 MediaStore（Pictures/IK工具箱、Movies/IK工具箱），不依赖“所有文件访问”；
 * 旧系统直接写公共目录并触发媒体扫描。写入失败时回落到应用专属目录，文件不会丢。
 */
public final class MediaStoreSaver {

    public static final String ALBUM = "IK工具箱";

    private MediaStoreSaver() {}

    /** 保存图片到系统相册，返回展示给用户的位置说明。 */
    public static String saveImage(Context c, File src, String displayName) {
        return save(c, src, displayName, false);
    }

    /** 保存视频到系统相册，返回展示给用户的位置说明。 */
    public static String saveVideo(Context c, File src, String displayName) {
        return save(c, src, displayName, true);
    }

    private static String save(Context c, File src, String displayName, boolean video) {
        if (src == null || !src.isFile()) return null;
        String safe = safeName(displayName, video ? ".mp4" : ".jpg");
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                String r = saveScoped(c, src, safe, video);
                if (r != null) return r;
            } catch (Throwable ignored) {
            }
        }
        try {
            return saveLegacy(c, src, safe, video);
        } catch (Throwable t) {
            File fallback = new File(FileStore.appDir(c), safe);
            try {
                copy(src, fallback);
                return "应用目录/" + fallback.getName();
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static String saveScoped(Context c, File src, String name, boolean video) throws Exception {
        ContentResolver cr = c.getContentResolver();
        Uri collection = video
                ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        String rel = (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/" + ALBUM;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime(name, video));
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = cr.insert(collection, v);
        if (uri == null) throw new Exception("相册不接受写入");
        try (InputStream in = new FileInputStream(src);
             OutputStream out = cr.openOutputStream(uri)) {
            if (out == null) throw new Exception("无法打开相册输出流");
            copy(in, out);
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(uri, done, null, null);
        return (video ? "相册 Movies/" : "相册 Pictures/") + ALBUM + "/" + name;
    }

    private static String saveLegacy(Context c, File src, String name, boolean video) throws Exception {
        File base = Environment.getExternalStoragePublicDirectory(
                video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES);
        File dir = new File(base, ALBUM);
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建相册目录");
        File out = unique(dir, name);
        copy(src, out);
        try {
            MediaScannerConnection.scanFile(c, new String[]{out.getAbsolutePath()},
                    new String[]{mime(name, video)}, null);
        } catch (Throwable ignored) {}
        return (video ? "相册 Movies/" : "相册 Pictures/") + ALBUM + "/" + out.getName();
    }

    /** 保留目录里的旧同名文件，不覆盖用户已有素材。 */
    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; i < 10000; i++) {
            File n = new File(dir, stem + "_" + i + ext);
            if (!n.exists()) return n;
        }
        return new File(dir, System.currentTimeMillis() + ext);
    }

    private static String safeName(String name, String fallbackExt) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) n = "IK_" + System.currentTimeMillis();
        n = n.replace('/', '_').replace('\\', '_').replace(':', '_');
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 ? n.substring(dot) : "";
            n = n.substring(0, Math.min(100, dot > 0 ? dot : n.length())) + ext;
        }
        String low = n.toLowerCase(java.util.Locale.US);
        if (!low.endsWith(".jpg") && !low.endsWith(".jpeg") && !low.endsWith(".png")
                && !low.endsWith(".webp") && !low.endsWith(".gif")
                && !low.endsWith(".mp4") && !low.endsWith(".ts") && !low.endsWith(".webm")) {
            n += fallbackExt;
        }
        return n;
    }

    private static String mime(String name, boolean video) {
        String low = name == null ? "" : name.toLowerCase(java.util.Locale.US);
        if (video) {
            if (low.endsWith(".webm")) return "video/webm";
            if (low.endsWith(".ts")) return "video/mp2t";
            return "video/mp4";
        }
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    private static void copy(File from, File to) throws Exception {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            copy(in, out);
        }
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }
}
