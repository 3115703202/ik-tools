package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.mobilervc.engine.Native;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 导入的 RVC 音色模型：filesDir/rvc_models/&lt;id&gt;/，由 native importModel 生成。 */
public final class RvcModelStore {

    public static final class Model {
        public final String id;
        public final File dir;
        public final String name;
        public final String version;
        public final int sampleRate;
        public final boolean hasIndex;
        public final int speakers;

        Model(String id, File dir, String name, String version, int sampleRate, boolean hasIndex, int speakers) {
            this.id = id; this.dir = dir; this.name = name; this.version = version;
            this.sampleRate = sampleRate; this.hasIndex = hasIndex; this.speakers = speakers;
        }

        public String summary() {
            return name + " · " + version + " · " + (sampleRate / 1000) + "k" + (hasIndex ? I18n.t(" · 含索引") : "");
        }
    }

    private RvcModelStore() {}

    public static File root(Context ctx) {
        File r = new File(ctx.getFilesDir(), "rvc_models");
        //noinspection ResultOfMethodCallIgnored
        r.mkdirs();
        return r;
    }

    public static List<Model> list(Context ctx) {
        List<Model> out = new ArrayList<>();
        File[] dirs = root(ctx).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            File meta = new File(d, "model.json");
            if (!d.isDirectory() || !meta.isFile()) continue;
            try {
                JSONObject j = new JSONObject(readText(meta));
                out.add(new Model(d.getName(), d, j.optString("name", d.getName()),
                        j.optString("version", "RVC"), j.optInt("tgt_sr", 40000),
                        j.optBoolean("has_index", false), j.optInt("n_spk", 1)));
            } catch (Throwable ignored) {}
        }
        Collections.sort(out, Comparator.comparing(m -> m.name.toLowerCase()));
        return out;
    }

    public static Model find(Context ctx, String id) {
        if (id == null || id.isEmpty()) return null;
        // 直接按 id 定位，避免页面每 0.7 秒刷新时把所有 model.json 都读一遍。
        File d = new File(root(ctx), id);
        File meta = new File(d, "model.json");
        if (!d.isDirectory() || !meta.isFile()) return null;
        try {
            JSONObject j = new JSONObject(readText(meta));
            return new Model(d.getName(), d, j.optString("name", d.getName()),
                    j.optString("version", "RVC"), j.optInt("tgt_sr", 40000),
                    j.optBoolean("has_index", false), j.optInt("n_spk", 1));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Model importModel(Context ctx, Uri pth, Uri index, String title) throws Exception {
        String base = title;
        if (base == null || base.trim().isEmpty()) base = displayName(ctx, pth);
        File cache = new File(ctx.getCacheDir(), "rvc_import");
        //noinspection ResultOfMethodCallIgnored
        cache.mkdirs();
        File pthFile = new File(cache, "model.pth");
        File idxFile = index == null ? null : new File(cache, "model.index");
        try {
            copy(ctx, pth, pthFile);
            if (idxFile != null) copy(ctx, index, idxFile);
            return importModelFiles(ctx, pthFile, idxFile, base);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            pthFile.delete();
            if (idxFile != null) {
                //noinspection ResultOfMethodCallIgnored
                idxFile.delete();
            }
        }
    }

    /** 从本地文件导入（示例音色下载后直接调用）。 */
    public static Model importModelFiles(Context ctx, File pthFile, File idxFile, String title) throws Exception {
        if (!Native.ensureLoaded()) throw new IllegalStateException(I18n.t("RVC 引擎不可用：") + Native.loadError());
        if (!RvcAssets.ready(ctx)) throw new IllegalStateException(I18n.t("请先下载或导入 RVC 基础模型"));
        String base = title;
        if (base == null || base.trim().isEmpty()) base = I18n.t("RVC 音色");
        if (base.toLowerCase().endsWith(".pth")) base = base.substring(0, base.length() - 4);
        base = base.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        if (base.isEmpty()) base = I18n.t("RVC 音色");
        String id = base + "_" + (System.currentTimeMillis() % 100000);
        File dir = new File(root(ctx), id);
        try {
            JSONObject r = new JSONObject(Native.importModel(
                    RvcAssets.dir(ctx).getAbsolutePath(), pthFile.getAbsolutePath(),
                    idxFile == null ? "" : idxFile.getAbsolutePath(), dir.getAbsolutePath(), base));
            if (r.has("error")) throw new IllegalArgumentException(r.getString("error"));
        } catch (Throwable t) {
            RvcAssets.deleteTree(dir);
            if (t instanceof Exception) throw (Exception) t;
            throw new IllegalStateException(t);
        }
        Model m = find(ctx, id);
        if (m == null) throw new IllegalStateException(I18n.t("模型导入后未生成 model.json"));
        return m;
    }

    public static void attachIndex(Context ctx, Model model, Uri index) throws Exception {
        File cache = new File(ctx.getCacheDir(), "rvc_import");
        //noinspection ResultOfMethodCallIgnored
        cache.mkdirs();
        File idx = new File(cache, "attach.index");
        try {
            copy(ctx, index, idx);
            JSONObject r = new JSONObject(Native.attachIndex(model.dir.getAbsolutePath(), idx.getAbsolutePath()));
            if (r.has("error")) throw new IllegalArgumentException(r.getString("error"));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            idx.delete();
        }
    }

    public static void delete(Model model) {
        RvcAssets.deleteTree(model.dir);
    }

    public static String displayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String s = c.getString(0);
                if (s != null && !s.isEmpty()) return s;
            }
        } catch (Throwable ignored) {}
        String last = uri.getLastPathSegment();
        return last == null ? I18n.t("RVC 音色") : last;
    }

    private static void copy(Context ctx, Uri uri, File out) throws Exception {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException(I18n.t("无法读取所选文件"));
        try (FileOutputStream fo = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) >= 0) fo.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String readText(File f) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) >= 0) bos.write(b, 0, n);
        }
        return bos.toString("UTF-8");
    }
}
