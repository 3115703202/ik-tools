package com.roomarchive.server;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.roomarchive.server.netdisk.DownloadSource;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 网盘下载任务持久化。只存任务与进度，不存响应体。
 * attemptGeneration 用来让暂停/恢复后的旧线程写进度时自动失效。
 */
public final class DownloadTaskStore extends SQLiteOpenHelper {

    public static final int STATUS_QUEUED = 0;
    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_PAUSED = 2;
    public static final int STATUS_DONE = 3;
    public static final int STATUS_FAILED = 4;
    public static final int STATUS_CANCELED = 5;

    private static final String DB = "ik_download_tasks.db";
    private static final int VERSION = 3;
    private static volatile DownloadTaskStore INSTANCE;

    public static final class Task {
        public long id;
        public String url = "";
        public String fileName = "";
        public String destPath = "";
        public String referer = "";
        public String cookie = "";
        public String headers = "{}";
        public String platform = "";
        public String refreshRef = "";
        public String pipelineStage = "";
        public String cleanupId = "";
        public String sourceAccountId = "";
        public String kernel = "";
        public String error = "";
        public String md5 = "";
        public long downloaded;
        public long total;
        public long chunkSize = 2L * 1024L * 1024L;
        public int connections = 0;
        public int status = STATUS_QUEUED;
        public int attemptGeneration;
        public long createdAt;
        public long updatedAt;

        public boolean active() {
            return status == STATUS_QUEUED || status == STATUS_RUNNING || status == STATUS_PAUSED;
        }

        public File dest() {
            return new File(destPath);
        }

        public File part() {
            return new File(destPath + ".part");
        }

        public File map() {
            return new File(destPath + ".part.map");
        }

        public int pct() {
            return total > 0 ? (int) Math.max(0, Math.min(100, downloaded * 100 / total)) : 0;
        }

        public String display() {
            String size = total > 0
                    ? String.format(java.util.Locale.US, "%.1f/%.1f MB", downloaded / 1e6, total / 1e6)
                    : String.format(java.util.Locale.US, "%.1f MB", downloaded / 1e6);
            // 让"多线程/单连接"在列表里看得见，而不是只说"下载中"
            String chunkTag = "";
            if (connections > 1 && chunkSize > 0) {
                long mb = chunkSize / (1024L * 1024L);
                chunkTag = mb >= 1 ? " · " + mb + I18n.t("MB 分片")
                        : " · " + (chunkSize / 1024L) + I18n.t("KB 分片");
            }
            String tag = DownloadKernel.COMPAT.equals(kernel) ? I18n.t(" · 兼容单连接")
                    : (connections > 1 ? " · " + connections + I18n.t(" 线程") + chunkTag : "");
            if (status == STATUS_DONE) return fileName + I18n.t(" · 已完成") + tag + " · " + size;
            if (status == STATUS_FAILED) return fileName + I18n.t(" · 失败") + tag + "：" + error;
            if (status == STATUS_CANCELED) return fileName + I18n.t(" · 已取消") + tag;
            if (status == STATUS_PAUSED) {
                String hint = (error != null && !error.isEmpty()) ? " · " + error : "";
                return fileName + I18n.t(" · 已暂停") + tag + hint + " " + pct() + "% · " + size;
            }
            return fileName + " · " + (status == STATUS_QUEUED ? I18n.t("排队中") : I18n.t("下载中")) + tag
                    + " " + pct() + "% · " + size;
        }

        public DownloadSource toSource() {
            DownloadSource s = new DownloadSource();
            s.url = url;
            s.fileName = fileName;
            s.size = total;
            s.referer = referer;
            s.cookie = cookie;
            s.refreshRef = refreshRef;
            s.cleanupId = cleanupId;
            s.sourceAccountId = sourceAccountId;
            s.kernel = kernel;
        s.connections = connections;
        s.chunkSize = chunkSize;
            try {
                JSONObject o = new JSONObject(headers == null ? "{}" : headers);
                Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    s.headers.put(k, o.optString(k, ""));
                }
            } catch (Throwable ignored) {}
            return s;
        }
    }

    private DownloadTaskStore(Context c) {
        super(c.getApplicationContext(), DB, null, VERSION);
    }

    public static DownloadTaskStore get(Context c) {
        if (INSTANCE == null) {
            synchronized (DownloadTaskStore.class) {
                if (INSTANCE == null) INSTANCE = new DownloadTaskStore(c);
            }
        }
        return INSTANCE;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE download_task ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "url TEXT NOT NULL DEFAULT '',"
                + "file_name TEXT NOT NULL DEFAULT '',"
                + "dest_path TEXT NOT NULL DEFAULT '',"
                + "referer TEXT NOT NULL DEFAULT '',"
                + "cookie TEXT NOT NULL DEFAULT '',"
                + "headers TEXT NOT NULL DEFAULT '{}',"
                + "platform TEXT NOT NULL DEFAULT '',"
                + "status INTEGER NOT NULL DEFAULT 0,"
                + "downloaded INTEGER NOT NULL DEFAULT 0,"
                + "total INTEGER NOT NULL DEFAULT 0,"
                + "chunk_size INTEGER NOT NULL DEFAULT 2097152,"
                + "connections INTEGER NOT NULL DEFAULT 0,"
                + "pipeline_stage TEXT NOT NULL DEFAULT '',"
                + "attempt_generation INTEGER NOT NULL DEFAULT 0,"
                + "cleanup_id TEXT NOT NULL DEFAULT '',"
                + "refresh_ref TEXT NOT NULL DEFAULT '',"
                + "source_account_id TEXT NOT NULL DEFAULT '',"
                + "kernel TEXT NOT NULL DEFAULT 'ik',"
                + "error TEXT NOT NULL DEFAULT '',"
                + "md5 TEXT NOT NULL DEFAULT '',"
                + "created_at INTEGER NOT NULL DEFAULT 0,"
                + "updated_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX idx_download_status ON download_task(status, updated_at)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // v1 的任务表没有 kernel 列；覆盖安装时补列，老任务按 IK 分片恢复。
            try {
                db.execSQL("ALTER TABLE download_task ADD COLUMN kernel TEXT NOT NULL DEFAULT 'ik'");
            } catch (Throwable ignored) {
                // 列已存在（部分 ROM 或重复升级）时忽略。
            }
        }
        if (oldVersion < 3) {
            // v2 的任务表没有 connections 列；老任务写 0，运行时按默认 16 处理。
            try {
                db.execSQL("ALTER TABLE download_task ADD COLUMN connections INTEGER NOT NULL DEFAULT 0");
            } catch (Throwable ignored) {
                // 列已存在时忽略。
            }
        }
    }

    public synchronized long create(DownloadSource s, String platform, File dest) {
        ContentValues v = new ContentValues();
        v.put("url", s.url == null ? "" : s.url);
        v.put("file_name", dest.getName());
        v.put("dest_path", dest.getAbsolutePath());
        v.put("referer", s.referer == null ? "" : s.referer);
        v.put("cookie", s.cookie == null ? "" : s.cookie);
        v.put("headers", headersJson(s.headers));
        v.put("platform", platform == null ? "" : platform);
        v.put("status", STATUS_QUEUED);
        v.put("downloaded", 0);
        v.put("total", Math.max(0, s.size));
        v.put("chunk_size", s.chunkSize > 0 ? s.chunkSize : DownloadTuning.DEF_CHUNK);
        v.put("connections", s.connections > 0 ? s.connections : DownloadTuning.DEF_CONNECTIONS);
        v.put("refresh_ref", s.refreshRef == null ? "" : s.refreshRef);
        v.put("cleanup_id", s.cleanupId == null ? "" : s.cleanupId);
        v.put("source_account_id", s.sourceAccountId == null ? "" : s.sourceAccountId);
        v.put("kernel", s.kernel == null || s.kernel.length() == 0 ? DownloadKernel.IK : s.kernel);
        long now = System.currentTimeMillis();
        v.put("created_at", now);
        v.put("updated_at", now);
        return getWritableDatabase().insert("download_task", null, v);
    }

    public synchronized Task get(long id) {
        Cursor c = getReadableDatabase().query("download_task", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null);
        try { return c.moveToFirst() ? read(c) : null; }
        finally { c.close(); }
    }

    public synchronized List<Task> list() {
        List<Task> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("download_task", null, null, null, null, null,
                "CASE status WHEN 1 THEN 0 WHEN 0 THEN 1 WHEN 2 THEN 2 WHEN 4 THEN 3 WHEN 3 THEN 4 ELSE 5 END, updated_at DESC");
        try {
            while (c.moveToNext()) out.add(read(c));
        } finally { c.close(); }
        return out;
    }

    public synchronized int beginAttempt(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE download_task SET attempt_generation=attempt_generation+1,"
                + " status=" + STATUS_RUNNING + ", error='', updated_at=? WHERE id=?",
                new Object[]{System.currentTimeMillis(), id});
        Cursor c = db.query("download_task", new String[]{"attempt_generation"}, "id=?",
                new String[]{String.valueOf(id)}, null, null, null);
        try { return c.moveToFirst() ? c.getInt(0) : 0; }
        finally { c.close(); }
    }

    public synchronized void progress(long id, int gen, long done, long total) {
        ContentValues v = new ContentValues();
        v.put("downloaded", Math.max(0, done));
        if (total > 0) v.put("total", total);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("download_task", v,
                "id=? AND attempt_generation=? AND status=?",
                new String[]{String.valueOf(id), String.valueOf(gen), String.valueOf(STATUS_RUNNING)});
    }

    /** 进程被结束后留下的"假下载中"，改成可续传的暂停态 */
    public synchronized void markInterrupted(long id) {
        ContentValues v = new ContentValues();
        v.put("status", STATUS_PAUSED);
        v.put("error", I18n.t("上次下载被系统中断，点继续可续传"));
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("download_task", v, "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void pause(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE download_task SET status=" + STATUS_PAUSED + ","
                + " attempt_generation=attempt_generation+1, updated_at=? WHERE id=?",
                new Object[]{System.currentTimeMillis(), id});
    }

    public synchronized void cancel(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE download_task SET status=" + STATUS_CANCELED + ","
                + " attempt_generation=attempt_generation+1, updated_at=? WHERE id=?",
                new Object[]{System.currentTimeMillis(), id});
    }

    public synchronized void done(long id, int gen, String md5) {
        ContentValues v = new ContentValues();
        v.put("status", STATUS_DONE);
        v.put("downloaded", new File(getDestPath(id)).length());
        v.put("md5", md5 == null ? "" : md5);
        v.put("error", "");
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("download_task", v,
                "id=? AND attempt_generation=?", new String[]{String.valueOf(id), String.valueOf(gen)});
    }

    public synchronized void fail(long id, int gen, String error) {
        ContentValues v = new ContentValues();
        v.put("status", STATUS_FAILED);
        v.put("error", error == null ? I18n.t("未知错误") : error);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("download_task", v,
                "id=? AND attempt_generation=?", new String[]{String.valueOf(id), String.valueOf(gen)});
    }

    public synchronized void updateSource(long id, DownloadSource s) {
        ContentValues v = new ContentValues();
        v.put("url", s.url == null ? "" : s.url);
        v.put("referer", s.referer == null ? "" : s.referer);
        v.put("cookie", s.cookie == null ? "" : s.cookie);
        v.put("headers", headersJson(s.headers));
        if (s.size > 0) v.put("total", s.size);
        if (s.connections > 0) v.put("connections", s.connections);
        if (s.chunkSize > 0) v.put("chunk_size", s.chunkSize);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("download_task", v, "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void clearFinished() {
        try {
            getWritableDatabase().delete("download_task", "status IN (?,?,?)",
                    new String[]{String.valueOf(STATUS_DONE), String.valueOf(STATUS_FAILED), String.valueOf(STATUS_CANCELED)});
        } catch (Throwable ignored) {}
    }

    public synchronized void resetPart(long id) {
        Task t = get(id);
        if (t == null) return;
        try { t.part().delete(); } catch (Throwable ignored) {}
        try { t.map().delete(); } catch (Throwable ignored) {}
        ContentValues v = new ContentValues();
        v.put("downloaded", 0);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("download_task", v, "id=?", new String[]{String.valueOf(id)});
    }

    private String getDestPath(long id) {
        Task t = get(id);
        return t == null ? "" : t.destPath;
    }

    private static String headersJson(Map<String, String> h) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, String> e : h.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) o.put(e.getKey(), e.getValue());
            }
        } catch (Throwable ignored) {}
        return o.toString();
    }

    private static Task read(Cursor c) {
        Task t = new Task();
        t.id = c.getLong(c.getColumnIndexOrThrow("id"));
        t.url = c.getString(c.getColumnIndexOrThrow("url"));
        t.fileName = c.getString(c.getColumnIndexOrThrow("file_name"));
        t.destPath = c.getString(c.getColumnIndexOrThrow("dest_path"));
        t.referer = c.getString(c.getColumnIndexOrThrow("referer"));
        t.cookie = c.getString(c.getColumnIndexOrThrow("cookie"));
        t.headers = c.getString(c.getColumnIndexOrThrow("headers"));
        t.platform = c.getString(c.getColumnIndexOrThrow("platform"));
        t.status = c.getInt(c.getColumnIndexOrThrow("status"));
        t.downloaded = c.getLong(c.getColumnIndexOrThrow("downloaded"));
        t.total = c.getLong(c.getColumnIndexOrThrow("total"));
        t.chunkSize = c.getLong(c.getColumnIndexOrThrow("chunk_size"));
        t.connections = c.getInt(c.getColumnIndexOrThrow("connections"));
        t.pipelineStage = c.getString(c.getColumnIndexOrThrow("pipeline_stage"));
        t.attemptGeneration = c.getInt(c.getColumnIndexOrThrow("attempt_generation"));
        t.cleanupId = c.getString(c.getColumnIndexOrThrow("cleanup_id"));
        t.refreshRef = c.getString(c.getColumnIndexOrThrow("refresh_ref"));
        t.sourceAccountId = c.getString(c.getColumnIndexOrThrow("source_account_id"));
        t.kernel = c.getString(c.getColumnIndexOrThrow("kernel"));
        t.error = c.getString(c.getColumnIndexOrThrow("error"));
        t.md5 = c.getString(c.getColumnIndexOrThrow("md5"));
        t.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        t.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        return t;
    }
}
