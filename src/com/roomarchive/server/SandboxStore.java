package com.roomarchive.server;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 沙箱应用库：APK 只当普通文件存，系统里不注册；解析图标、版本、入口。 */
public final class SandboxStore {

    public static final class App {
        public String pkg = "", label = "", ver = "", apk = "", launch = "";
        public int code = 0, targetSdk = 0;
        public long size = 0;
        public boolean nativeLib = false, multiProc = false;
        public String lastError = "";
        public Bitmap icon;

        public String why() {
            if (nativeLib) return "带原生库：会自动解压并预装基础库，它自己的 so 仍需它自己按沙箱路径加载";
            if (multiProc) return "需要多进程，单进程沙箱跑不了它的分进程组件";
            if (targetSdk > 30) return "targetSdk " + targetSdk + "，高版本限制多，可能起不来";
            return "";
        }
    }

    public static File root(Context c) {
        File d = new File(c.getFilesDir(), "sandbox");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File dirOf(Context c, String pkg) {
        return new File(root(c), pkg);
    }

    public static List<App> list(Context c) {
        List<App> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            App a = read(c, d);
            if (a != null) out.add(a);
        }
        java.util.Collections.sort(out, (x, y) -> x.label.compareToIgnoreCase(y.label));
        return out;
    }

    public static App get(Context c, String pkg) {
        File d = dirOf(c, pkg);
        return d.isDirectory() ? read(c, d) : null;
    }

    /** 记下上一次在沙箱里崩的原因，回列表能直接看到，不用再猜。 */
    public static void setLastError(Context c, String pkg, String err) {
        if (c == null || pkg == null || pkg.isEmpty()) return;
        try {
            File meta = new File(dirOf(c, pkg), "meta.json");
            JSONObject o = meta.exists()
                    ? new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"))
                    : new JSONObject();
            o.put("lastError", err == null ? "" : err);
            try (OutputStream out = new FileOutputStream(meta)) {
                out.write(o.toString().getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {}
    }

    private static App read(Context c, File d) {
        try {
            File apk = new File(d, "app.apk");
            if (!apk.exists()) return null;
            App a = new App();
            a.pkg = d.getName();
            a.apk = apk.getAbsolutePath();
            a.size = apk.length();
            File meta = new File(d, "meta.json");
            if (meta.exists()) {
                JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
                a.label = o.optString("label", a.pkg);
                a.ver = o.optString("ver", "");
                a.code = o.optInt("code");
                a.targetSdk = o.optInt("targetSdk");
                a.launch = o.optString("launch", "");
                a.nativeLib = o.optBoolean("nativeLib");
                a.multiProc = o.optBoolean("multiProc");
                a.lastError = o.optString("lastError", "");
            }
            File icon = new File(d, "icon.png");
            if (icon.exists()) {
                try {
                    a.icon = android.graphics.BitmapFactory.decodeFile(icon.getAbsolutePath());
                } catch (Throwable ignored) {}
            }
            if (a.label == null || a.label.isEmpty()) a.label = a.pkg;
            return a;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 从系统文件选择器拿到的 APK 导入沙箱，返回解析结果。 */
    public static App importApk(Context c, Uri uri) throws Exception {
        File tmp = new File(c.getCacheDir(), "sandbox_import.apk");
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new Exception("读不到安装包");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return finishImport(c, tmp);
    }

    /** 从本机已安装应用里挑一个，把它的 APK 拷进沙箱。 */
    public static App importInstalled(Context c, String apkPath) throws Exception {
        File tmp = new File(c.getCacheDir(), "sandbox_import.apk");
        try (InputStream in = new java.io.FileInputStream(apkPath);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return finishImport(c, tmp);
    }

    private static App finishImport(Context c, File tmp) throws Exception {
        App parsed = parse(c, tmp.getAbsolutePath());
        if (parsed == null) { tmp.delete(); throw new Exception("不是有效 APK，或解析失败"); }

        File d = dirOf(c, parsed.pkg);
        if (d.exists()) deleteDir(d);
        d.mkdirs();
        File dest = new File(d, "app.apk");
        if (!tmp.renameTo(dest)) {
            try (InputStream in = new java.io.FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            tmp.delete();
        }
        parsed.apk = dest.getAbsolutePath();
        parsed.size = dest.length();
        if (parsed.icon != null) {
            try (OutputStream o = new FileOutputStream(new File(d, "icon.png"))) {
                parsed.icon.compress(Bitmap.CompressFormat.PNG, 100, o);
            } catch (Throwable ignored) {}
        }
        JSONObject o = new JSONObject();
        o.put("label", parsed.label);
        o.put("ver", parsed.ver);
        o.put("code", parsed.code);
        o.put("targetSdk", parsed.targetSdk);
        o.put("launch", parsed.launch);
        o.put("nativeLib", parsed.nativeLib);
        o.put("multiProc", parsed.multiProc);
        try (OutputStream out = new FileOutputStream(new File(d, "meta.json"))) {
            out.write(o.toString().getBytes("UTF-8"));
        }
        return parsed;
    }

    public static App parse(Context c, String path) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(path,
                    PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES);
            if (pi == null || pi.applicationInfo == null) return null;
            ApplicationInfo ai = pi.applicationInfo;
            ai.sourceDir = path;
            ai.publicSourceDir = path;

            App a = new App();
            a.pkg = pi.packageName;
            a.ver = pi.versionName == null ? "" : pi.versionName;
            a.code = pi.versionCode;
            a.targetSdk = ai.targetSdkVersion;
            try {
                CharSequence lb = ai.loadLabel(pm);
                a.label = lb == null ? pi.packageName : lb.toString();
            } catch (Throwable t) {
                a.label = pi.packageName;
            }
            try {
                a.icon = toBitmap(ai.loadIcon(pm));
            } catch (Throwable ignored) {}

            if (pi.services != null) {
                for (ServiceInfo s : pi.services) {
                    if (s.processName != null && s.processName.contains(":")) { a.multiProc = true; break; }
                }
            }
            a.nativeLib = hasSo(path);
            a.launch = resolveLaunch(path, pi, ai);
            if (a.launch == null || a.launch.isEmpty()) return null;
            return a;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean hasSo(String path) {
        try (ZipFile z = new ZipFile(path)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("lib/") && n.endsWith(".so")) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 先按 PackageParser 找带 LAUNCHER 的 Activity，反射不成再按名字猜。 */
    private static String resolveLaunch(String path, PackageInfo pi, ApplicationInfo ai) {
        String launcher = parseLauncherByReflect(path);
        if (launcher != null && !launcher.isEmpty()) return launcher;

        if (pi.activities != null && pi.activities.length > 0) {
            for (android.content.pm.ActivityInfo act : pi.activities) {
                if (act.name != null && act.name.equals(ai.className)) return act.name;
            }
            for (android.content.pm.ActivityInfo act : pi.activities) {
                String n = act.name == null ? "" : act.name.toLowerCase();
                if (n.endsWith(".mainactivity") || n.contains("main") || n.contains("splash")
                        || n.contains("launch") || n.contains("welcome") || n.contains("start")) {
                    return act.name;
                }
            }
            return pi.activities[0].name;
        }
        return ai.className != null && !ai.className.isEmpty() ? ai.className : null;
    }

    private static String parseLauncherByReflect(String path) {
        try {
            Class<?> ppCls = Class.forName("android.content.pm.PackageParser");
            Object parser = ppCls.getConstructor(String.class).newInstance(path);
            Method parse = null;
            for (Method m : ppCls.getMethods()) {
                if (!m.getName().equals("parsePackage")) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length >= 2 && p[0] == File.class && p[1] == int.class) { parse = m; break; }
            }
            if (parse == null) return null;
            Object pkgObj;
            if (parse.getParameterTypes().length == 2) {
                pkgObj = parse.invoke(parser, new File(path), 0);
            } else if (parse.getParameterTypes().length == 3) {
                pkgObj = parse.invoke(parser, new File(path), 0, true);
            } else {
                pkgObj = parse.invoke(parser, new File(path), 0, true, true);
            }
            if (pkgObj == null) return null;
            Field fActs = pkgObj.getClass().getField("activities");
            Object acts = fActs.get(pkgObj);
            if (!(acts instanceof List)) return null;
            for (Object act : (List<?>) acts) {
                Field fCls = act.getClass().getField("className");
                String cls = String.valueOf(fCls.get(act));
                Field fIntents = act.getClass().getField("intents");
                Object intents = fIntents.get(act);
                if (!(intents instanceof List)) continue;
                for (Object info : (List<?>) intents) {
                    if (hasAction(info, "android.intent.action.MAIN")
                            && hasAction(info, "android.intent.category.LAUNCHER")) {
                        return cls;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean hasAction(Object intentInfo, String want) {
        for (String fname : new String[]{"actions", "mActions"}) {
            try {
                Field f = intentInfo.getClass().getField(fname);
                Object v = f.get(intentInfo);
                if (v instanceof List) {
                    for (Object s : (List<?>) v) if (want.equals(String.valueOf(s))) return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private static Bitmap toBitmap(Drawable d) {
        if (d == null) return null;
        int w = Math.max(1, d.getIntrinsicWidth());
        int h = Math.max(1, d.getIntrinsicHeight());
        float scale = Math.min(128f / w, 128f / h);
        int bw = Math.max(1, (int) (w * scale)), bh = Math.max(1, (int) (h * scale));
        Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        d.setBounds(0, 0, bw, bh);
        d.draw(cv);
        return bmp;
    }

    /** 沙箱里这个应用占了多大（含解出来的 so 和它自己的数据）。 */
    public static long dataSize(Context c, String pkg) {
        return sizeOf(dirOf(c, pkg));
    }

    private static long sizeOf(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long n = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) n += sizeOf(k);
        return n;
    }

    public static void delete(Context c, String pkg) {
        deleteDir(dirOf(c, pkg));
    }

    private static void deleteDir(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteDir(k);
        f.delete();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try (InputStream i = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }
}
