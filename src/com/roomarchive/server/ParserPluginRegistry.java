package com.roomarchive.server;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import dalvik.system.DexClassLoader;
import dalvik.system.DexFile;

/**
 * 第 6 步：ParserPlugin 注册中心。
 *
 * <p>内置解析器固定存在；外部插件只从应用私有目录 {@code files/parser_plugins} 加载，
 * 不做插件市场、不自动下载。插件与主程序同权限运行，导入时必须由用户明确确认。</p>
 */
public final class ParserPluginRegistry {

    private static final String DIR = "parser_plugins";
    private static final String INDEX = "index.json";
    private static final long MAX_PLUGIN_BYTES = 12L * 1024 * 1024;

    private static volatile ParserPluginRegistry instance;

    public static final class Entry {
        public String id = "";
        public String name = "";
        public String version = "";
        public String className = "";
        public String fileName = "";
        public String sha256 = "";
        public boolean enabled = true;
        public boolean builtin = false;
        public String error = "";
        public ParserPlugin plugin;
    }

    private final Context app;
    private final File dir;
    private final File indexFile;
    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private volatile String lastUsed = "";
    private volatile String lastError = "";
    private volatile boolean initialized;

    private ParserPluginRegistry(Context c) {
        app = c.getApplicationContext();
        dir = new File(app.getFilesDir(), DIR);
        indexFile = new File(dir, INDEX);
        if (!dir.exists()) dir.mkdirs();
    }

    public static ParserPluginRegistry get() {
        ParserPluginRegistry r = instance;
        if (r == null) {
            synchronized (ParserPluginRegistry.class) {
                r = instance;
                if (r == null) {
                    Context c = PanDownloader.AppCtx.get();
                    if (c == null) c = App.get();
                    r = new ParserPluginRegistry(c);
                    instance = r;
                }
            }
        }
        r.init();
        return r;
    }

    public static void init(Context c) {
        if (c == null) return;
        get();
    }

    private synchronized void init() {
        if (initialized) return;
        Entry builtin = new Entry();
        builtin.id = "builtin.media";
        builtin.name = I18n.t("内置媒体解析");
        builtin.version = "5.5";
        builtin.builtin = true;
        builtin.enabled = true;
        builtin.plugin = new BuiltinMediaParserPlugin();
        entries.add(builtin);
        reloadLocked();
        initialized = true;
    }

    /** 重新扫描外部插件目录；失败项保留在列表里，方便用户看到原因。 */
    public synchronized void reload() {
        for (Entry e : new ArrayList<>(entries)) {
            if (!e.builtin) entries.remove(e);
        }
        reloadLocked();
    }

    private void reloadLocked() {
        JSONArray arr = readIndex();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Entry e = new Entry();
            e.id = o.optString("id", "");
            e.name = o.optString("name", "");
            e.version = o.optString("version", "");
            e.className = o.optString("class", "");
            e.fileName = o.optString("file", "");
            e.sha256 = o.optString("sha256", "");
            e.enabled = o.optBoolean("enabled", true);
            if (e.fileName.length() == 0) continue;
            File f = new File(dir, e.fileName);
            if (!f.isFile()) {
                e.error = I18n.t("插件文件已丢失");
                entries.add(e);
                continue;
            }
            try {
                e.plugin = loadPlugin(f, e.className);
                if (e.id.length() == 0) e.id = e.plugin.id();
                if (e.name.length() == 0) e.name = e.plugin.name();
                if (e.version.length() == 0) e.version = e.plugin.version();
            } catch (Throwable t) {
                e.error = msg(t);
            }
            entries.add(e);
        }
    }

    public List<Entry> list() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    public int externalCount() {
        int n = 0;
        for (Entry e : entries) if (!e.builtin) n++;
        return n;
    }

    public boolean canParse(String url) {
        return MediaParser.isBuiltinMediaUrl(url) || externalCanParse(url);
    }

    /** 只判断外部插件，供 MediaParser 反向查询，避免内置判断递归。 */
    public boolean externalCanParse(String url) {
        if (url == null) return false;
        for (Entry e : entries) {
            if (e.builtin || !e.enabled || e.plugin == null || e.error.length() > 0) continue;
            try {
                if (e.plugin.match(url)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public String labelFor(String url) {
        if (url == null) return "";
        for (Entry e : orderedExternal()) {
            if (!e.enabled || e.plugin == null || e.error.length() > 0) continue;
            try {
                if (e.plugin.match(url)) return e.plugin.name();
            } catch (Throwable ignored) {
            }
        }
        return MediaParser.builtinPlatformOf(url);
    }

    /**
     * 先外部插件（优先级从高到低），再内置解析器。
     * 单个插件异常只记日志，不阻断后面的解析器。
     */
    public MediaParser.Result parse(String url) {
        lastUsed = "";
        lastError = "";
        for (Entry e : orderedExternal()) {
            if (!e.enabled || e.plugin == null || e.error.length() > 0) continue;
            try {
                if (!e.plugin.match(url)) continue;
                MediaParser.Result r = e.plugin.parse(url);
                if (r != null) {
                    lastUsed = e.id;
                    return r;
                }
            } catch (Throwable t) {
                lastError = e.name + "：" + msg(t);
            }
        }
        for (Entry e : entries) {
            if (!e.builtin || !e.enabled || e.plugin == null) continue;
            try {
                if (!e.plugin.match(url)) continue;
                MediaParser.Result r = e.plugin.parse(url);
                if (r != null) {
                    lastUsed = e.id;
                    return r;
                }
            } catch (Throwable t) {
                lastError = msg(t);
            }
        }
        return null;
    }

    private List<Entry> orderedExternal() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (!e.builtin) out.add(e);
        out.sort(Comparator.comparingInt((Entry e) -> e.plugin == null ? -1 : e.plugin.priority()).reversed());
        return out;
    }

    public String lastUsed() { return lastUsed; }
    public String lastError() { return lastError; }

    /** 导入本地插件文件。调用方负责把 SAF Uri 复制成临时文件。 */
    public Entry importFile(File src, String displayName) throws Exception {
        if (src == null || !src.isFile()) throw new Exception(I18n.t("插件文件不存在"));
        String lower = src.getName().toLowerCase(Locale.US);
        if (!lower.endsWith(".apk") && !lower.endsWith(".jar")) {
            throw new Exception(I18n.t("只支持 .apk 或 .jar 插件"));
        }
        if (src.length() <= 0 || src.length() > MAX_PLUGIN_BYTES) {
            throw new Exception(I18n.t("插件文件需在 12MB 以内"));
        }
        String safe = displayName == null ? src.getName() : displayName;
        safe = safe.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.length() == 0) safe = "plugin.apk";
        if (!safe.toLowerCase(Locale.US).endsWith(".apk") && !safe.toLowerCase(Locale.US).endsWith(".jar")) {
            safe = safe + ".apk";
        }
        File dst = new File(dir, System.currentTimeMillis() + "_" + safe);
        copy(src, dst);
        // Android 14 起 DexClassLoader 要求代码文件只读；先置只读再加载。
        dst.setReadOnly();
        try {
            Entry e = install(dst);
            e.name = e.name == null || e.name.length() == 0 ? safe : e.name;
            persist();
            return e;
        } catch (Throwable t) {
            dst.delete();
            throw t instanceof Exception ? (Exception) t : new Exception(msg(t));
        }
    }

    private Entry install(File f) throws Exception {
        ParserPlugin p = loadFirst(f);
        if (p == null) throw new Exception(I18n.t("没有找到实现 ParserPlugin 的类"));
        String id = p.id();
        if (id == null || !id.matches("[A-Za-z0-9._-]{3,80}")) {
            throw new Exception(I18n.t("插件 id 不合法：") + id);
        }
        for (Entry old : new ArrayList<>(entries)) {
            if (!old.builtin && id.equals(old.id)) {
                entries.remove(old);
                try { new File(dir, old.fileName).delete(); } catch (Throwable ignored) {}
            }
        }
        Entry e = new Entry();
        e.id = id;
        e.name = p.name();
        e.version = p.version();
        e.className = p.getClass().getName();
        e.fileName = f.getName();
        e.sha256 = sha256(f);
        e.enabled = true;
        e.plugin = p;
        entries.add(e);
        return e;
    }

    public void setEnabled(Entry e, boolean enabled) {
        if (e == null || e.builtin) return;
        e.enabled = enabled;
        persist();
    }

    public void delete(Entry e) {
        if (e == null || e.builtin) return;
        entries.remove(e);
        try { new File(dir, e.fileName).delete(); } catch (Throwable ignored) {}
        persist();
    }

    public File dir() { return dir; }

    private ParserPlugin loadFirst(File f) throws Exception {
        List<String> classes = dexClasses(f);
        for (String cn : classes) {
            try {
                ParserPlugin p = instantiate(f, cn);
                if (p != null) return p;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private ParserPlugin loadPlugin(File f, String className) throws Exception {
        if (className != null && className.length() > 0) {
            try {
                ParserPlugin p = instantiate(f, className);
                if (p != null) return p;
            } catch (Throwable ignored) {
                // 插件升级后类名可能变，继续按 dex 扫描兜底。
            }
        }
        ParserPlugin p = loadFirst(f);
        if (p == null) throw new Exception(I18n.t("插件类加载失败"));
        return p;
    }

    private ParserPlugin instantiate(File f, String className) throws Exception {
        if (className == null || className.length() == 0) return null;
        File opt = new File(app.getCacheDir(), "plugin_dex");
        if (!opt.exists()) opt.mkdirs();
        DexClassLoader loader = new DexClassLoader(f.getAbsolutePath(), opt.getAbsolutePath(),
                null, ParserPlugin.class.getClassLoader());
        Class<?> c = Class.forName(className, true, loader);
        if (!ParserPlugin.class.isAssignableFrom(c) || c.isInterface()) return null;
        Object o = c.getDeclaredConstructor().newInstance();
        return (ParserPlugin) o;
    }

    private List<String> dexClasses(File f) throws Exception {
        List<String> out = new ArrayList<>();
        // APK/JAR 是 zip，DexFile 不能直接扫描 zip；先把 classes*.dex 抽到缓存再枚举。
        if (isZip(f)) {
            File scanDir = new File(app.getCacheDir(), "plugin_scan/" + sha256(f));
            if (!scanDir.exists()) scanDir.mkdirs();
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(f)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> ze = zip.entries();
                int i = 0;
                while (ze.hasMoreElements()) {
                    java.util.zip.ZipEntry e = ze.nextElement();
                    String n = e.getName();
                    if (n == null || !n.matches("classes[0-9]*\\.dex")) continue;
                    File dexFile = new File(scanDir, "classes_" + (i++) + ".dex");
                    try (InputStream in = zip.getInputStream(e);
                         FileOutputStream fos = new FileOutputStream(dexFile)) {
                        byte[] buf = new byte[32 * 1024];
                        int r;
                        while ((r = in.read(buf)) > 0) fos.write(buf, 0, r);
                    }
                    dexFile.setReadOnly();
                    collect(dexFile, out);
                }
            }
            return out;
        }
        collect(f, out);
        return out;
    }

    private static boolean isZip(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        return n.endsWith(".apk") || n.endsWith(".jar") || n.endsWith(".zip");
    }

    private void collect(File dexFile, List<String> out) throws Exception {
        DexFile dex = new DexFile(dexFile);
        Enumeration<String> en = dex.entries();
        while (en.hasMoreElements()) {
            String cn = en.nextElement();
            if (cn == null) continue;
            if (cn.startsWith("android.") || cn.startsWith("androidx.")
                    || cn.startsWith("java.") || cn.startsWith("kotlin.")
                    || cn.startsWith("org.jetbrains.") || cn.startsWith("com.roomarchive.server.")) {
                continue;
            }
            if (!out.contains(cn)) out.add(cn);
        }
    }

    private JSONArray readIndex() {
        try {
            if (!indexFile.isFile()) return new JSONArray();
            String s = new String(readAll(indexFile), "UTF-8");
            return new JSONArray(s);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    private synchronized void persist() {
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : entries) {
                if (e.builtin) continue;
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("name", e.name);
                o.put("version", e.version);
                o.put("class", e.className);
                o.put("file", e.fileName);
                o.put("sha256", e.sha256);
                o.put("enabled", e.enabled);
                arr.put(o);
            }
            try (FileOutputStream fos = new FileOutputStream(indexFile)) {
                fos.write(arr.toString(2).getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {
        }
    }

    public static String sha256(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static byte[] readAll(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void copy(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static String msg(Throwable t) {
        if (t == null) return I18n.t("未知错误");
        String s = t.getMessage();
        return s == null || s.length() == 0 ? t.getClass().getSimpleName() : s;
    }
}
