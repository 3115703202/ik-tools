package com.roomarchive.server;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * 轻量文件提供者：供分享功能把 App 内文件以 content:// 暴露给系统分享面板
 * （Android 7.0+ 禁止直接分享 file:// Uri，否则抛 FileUriExposedException）。
 *
 * 5.5.146 修两个真问题：
 * 1) query() 原来直接 return null。系统分享面板（华为分享、微信、QQ 等）靠 query
 *    读 OpenableColumns.DISPLAY_NAME / SIZE，读不到就显示"无文件名"，有些 ROM 还会
 *    判定"文件信息取不到"一直等到 60 秒，报「执行时间超过一分钟」。
 * 2) uriFor() 只认"文件正好躺在公共目录根下"，提取APK / 应用备份这些子目录里的文件
 *    全部走缓存整份复制，40MB 的包在点分享时同步拷一遍，面板迟迟不出。现在公共目录
 *    支持多级子路径，直接映射、零拷贝。
 */
public class IkFileProvider extends ContentProvider {

    private static final String TAG = "IkFileProvider";
    public static final String AUTHORITY = "com.roomarchive.server.files";
    private static final String ROOT_PUB = "pub";
    private static final String ROOT_DL = "dl";
    private static final String ROOT_SHARE = "share";

    @Override
    public boolean onCreate() {
        return true;
    }

    /**
     * 把 content:// 解析成真实文件。uri 形如
     *   content://com.roomarchive.server.files/pub/提取APK/xxx.apk
     *   content://com.roomarchive.server.files/dl/xxx.zip
     *   content://com.roomarchive.server.files/share/xxx.png
     */
    private File resolveFile(Uri uri) {
        if (uri == null) return null;
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() < 2) return null;
        String root = segs.get(0);
        File base;
        if (ROOT_PUB.equals(root)) {
            base = FileStore.publicDir(getContext());
        } else if (ROOT_DL.equals(root)) {
            base = getContext() == null ? null : getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (base == null && getContext() != null) base = getContext().getFilesDir();
        } else if (ROOT_SHARE.equals(root)) {
            base = getContext() == null ? null : getContext().getCacheDir();
        } else {
            return null;
        }
        if (base == null) return null;
        File cur = base;
        for (int i = 1; i < segs.size(); i++) {
            String s = segs.get(i);
            if (s == null || s.isEmpty() || ".".equals(s) || "..".equals(s)) return null;
            if (s.indexOf('/') >= 0 || s.indexOf('\\') >= 0) return null;
            cur = new File(cur, s);
        }
        try {
            String basePath = base.getCanonicalPath() + File.separator;
            if (!cur.getCanonicalPath().startsWith(basePath)) return null;
        } catch (Throwable t) {
            return null;
        }
        return cur.isFile() ? cur : null;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveFile(uri);
        if (f == null) throw new FileNotFoundException("file missing: " + uri);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** 为任意文件生成可分享的 content:// uri：在公共目录/下载目录下的直接映射，其他目录才拷到缓存。 */
    public static Uri uriFor(android.content.Context c, File f) {
        try {
            File pubDir = FileStore.publicDir(c);
            File dlDir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            String pub = pubDir == null ? null : pubDir.getCanonicalPath();
            String dl = dlDir == null ? null : dlDir.getCanonicalPath();
            String path = f.getCanonicalPath();
            String rel = null;
            String root = null;
            if (pub != null && path.startsWith(pub + File.separator)) {
                rel = path.substring(pub.length() + 1);
                root = ROOT_PUB;
            } else if (dl != null && path.startsWith(dl + File.separator)) {
                rel = path.substring(dl.length() + 1);
                root = ROOT_DL;
            }
            if (rel != null) {
                Uri.Builder b = new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(root);
                for (String seg : rel.split("/")) {
                    if (seg.isEmpty()) continue;
                    b.appendPath(seg);
                }
                return b.build();
            }
            // 私有目录：拷一份到缓存再暴露（调用方应在后台线程执行）
            File cache = new File(c.getCacheDir(), f.getName());
            boolean fresh = cache.exists() && cache.length() == f.length()
                    && cache.lastModified() == f.lastModified();
            if (!fresh) {
                File tmp = new File(c.getCacheDir(), f.getName() + ".share.tmp");
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
                try {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    out.getFD().sync();
                } finally {
                    try { in.close(); } catch (Throwable ignored) {}
                    try { out.close(); } catch (Throwable ignored) {}
                }
                if (cache.exists()) cache.delete();
                if (!tmp.renameTo(cache)) throw new java.io.IOException("cache rename failed");
                cache.setLastModified(f.lastModified());
            }
            return new Uri.Builder().scheme("content").authority(AUTHORITY)
                    .appendPath(ROOT_SHARE).appendPath(cache.getName()).build();
        } catch (Throwable t) {
            Log.w(TAG, "uriFor failed: " + t.getMessage());
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        File f = resolveFile(uri);
        String name = f != null ? f.getName() : (uri.getLastPathSegment() == null ? "" : uri.getLastPathSegment());
        String lower = name.toLowerCase(java.util.Locale.US);
        if (lower.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".zip")) return "application/zip";
        if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".log")) return "text/plain";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    /**
     * 分享面板会来问文件名和大小。返回 MatrixCursor 而不是 null，
     * 否则华为分享显示"无文件名"、部分 ROM 一直等到 60 秒报超时。
     */
    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = resolveFile(uri);
        if (f == null) return null;
        if (projection == null || projection.length == 0) {
            projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        }
        String[] cols = new String[projection.length];
        Object[] vals = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            String col = projection[i];
            cols[i] = col;
            if (OpenableColumns.DISPLAY_NAME.equals(col)) {
                vals[i] = f.getName();
            } else if (OpenableColumns.SIZE.equals(col)) {
                vals[i] = f.length();
            } else {
                vals[i] = null;
            }
        }
        MatrixCursor c = new MatrixCursor(cols, 1);
        c.addRow(vals);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
