package com.roomarchive.server;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import dalvik.system.DexClassLoader;

/**
 * 沙箱运行时：一套 APK 的 ClassLoader / Resources / Application / 假 Context，
 * 再把宿主 ActivityThread 的 Instrumentation 换掉，让桩 Activity 真正变成目标 Activity。
 *
 * 第一版定位：单进程、单栈、无 native 的普通 APK 先跑通；跑不了的要报原因，不白屏。
 */
public final class SandboxRuntime {

    /** 每个沙箱包一份环境；LRU 只留最近 3 份，超出的关掉 ClassLoader，别一直钉着。 */
    private static final int MAX_ENV = 3;
    private static final java.util.LinkedHashMap<String, SandboxEnv> ENVS =
            new java.util.LinkedHashMap<String, SandboxEnv>(4, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, SandboxEnv> e) {
                    if (size() <= MAX_ENV) return false;
                    closeQuietly(e.getValue());
                    return true;
                }
            };
    /** 兼容旧调用：最近一次装上的环境。业务逻辑一律走 ENVS。 */
    private static volatile SandboxEnv env;
    private static volatile Instrumentation original;
    /** 某个 Activity 实例对应的目标类名（不再用全局变量，两个应用同时开着也不会串）。 */
    private static final java.util.WeakHashMap<Activity, String> ACT_CLASS = new java.util.WeakHashMap<>();

    static void closeQuietly(SandboxEnv e) {
        if (e == null) return;
        try {
            java.lang.reflect.Method m = ClassLoader.class.getDeclaredMethod("close");
            m.setAccessible(true);
            m.invoke(e.loader);
        } catch (Throwable ignored) {}
    }
    private static volatile Activity lastSandboxActivity;
    private static volatile Context hostRef;

    // ================= 环境 =================

    public static final class SandboxEnv {
        public final String pkg;
        public final String apk;
        public final String launch;
        public final ClassLoader loader;
        public final Resources res;
        public final Application app;
        public final Context ctx;
        private final File dataDir;
        /** 降级启动的原因：非空表示 Application 没按原样跑起来，但页面已经拉起来了。 */
        public final String degraded;

        private SandboxEnv(String pkg, String apk, String launch, ClassLoader loader,
                           Resources res, Application app, Context ctx, File dataDir, String degraded) {
            this.pkg = pkg; this.apk = apk; this.launch = launch;
            this.loader = loader; this.res = res; this.app = app; this.ctx = ctx;
            this.dataDir = dataDir;
            this.degraded = degraded == null ? "" : degraded;
        }

        void fixActivity(Activity a) {
            try {
                Field f = ContextThemeWrapper.class.getDeclaredField("mResources");
                f.setAccessible(true);
                f.set(a, res);
            } catch (Throwable ignored) {}
            try {
                Field f = ContextWrapper.class.getDeclaredField("mBase");
                f.setAccessible(true);
                Object base = f.get(a);
                if (base != null) {
                    Field r = base.getClass().getDeclaredField("mResources");
                    r.setAccessible(true);
                    r.set(base, res);
                }
            } catch (Throwable ignored) {}
            try {
                Field f = Activity.class.getDeclaredField("mApplication");
                f.setAccessible(true);
                f.set(a, app);
            } catch (Throwable ignored) {}
        }

        File data() { return dataDir; }
    }

    /** 假 Context：包名、资源、目录全指向沙箱，系统里查不到这个应用。 */
    static final class Box extends ContextWrapper {
        private final String pkg;
        private final Resources res;
        private final File data;

        Box(Context base, String pkg, Resources res, File data) {
            super(base);
            this.pkg = pkg; this.res = res; this.data = data;
        }

        @Override public String getPackageName() { return pkg; }
        @Override public String getOpPackageName() { return pkg; }
        @Override public Resources getResources() { return res; }
        @Override public AssetManager getAssets() { return res.getAssets(); }
        @Override public Context getApplicationContext() { return this; }

        @Override public File getFilesDir() { return mk("files"); }
        @Override public File getCacheDir() { return mk("cache"); }
        @Override public File getNoBackupFilesDir() { return mk("nobackup"); }
        @Override public File getDir(String name, int mode) { return mk("app_" + name); }
        @Override public File getDatabasePath(String name) { return new File(mk("databases"), name); }
        @Override public File getExternalFilesDir(String type) {
            File f = new File(data, "external" + (type == null ? "" : "/" + type));
            f.mkdirs();
            return f;
        }
        @Override public File getExternalCacheDir() {
            File f = new File(data, "external_cache");
            f.mkdirs();
            return f;
        }
        @Override public File getCodeCacheDir() { return mk("code_cache"); }
        @Override public File getObbDir() { return mk("obb"); }
        @Override public File[] getExternalFilesDirs(String type) {
            return new File[]{getExternalFilesDir(type)};
        }
        @Override public File[] getExternalCacheDirs() {
            return new File[]{getExternalCacheDir()};
        }
        @Override public File[] getExternalMediaDirs() {
            return new File[]{mk("external_media")};
        }

        private File mk(String name) {
            File f = new File(data, name);
            if (!f.exists()) f.mkdirs();
            return f;
        }
    }

    public static SandboxEnv env() { return env; }

    /** 建环境：资源、ClassLoader、Application 一次性装好。 */


    public static void forget(String pkg) {
        SandboxEnv gone = ENVS.remove(pkg);
        closeQuietly(gone);
        if (env != null && env.pkg.equals(pkg)) env = null;
    }

    public static SandboxEnv create(Context host, String pkg) throws Exception {
        hostRef = host.getApplicationContext();
        SandboxEnv hit = ENVS.get(pkg);
        if (hit != null) return hit;
        SandboxStore.App meta = SandboxStore.get(host, pkg);
        if (meta == null) throw new VmError("E-VM-001", "沙箱里没有这个包：" + pkg);
        String apk = meta.apk;

        File dataDir = new File(SandboxStore.dirOf(host, pkg), "data");
        dataDir.mkdirs();

        // 资源
        AssetManager am = AssetManager.class.getConstructor().newInstance();
        Method addPath = AssetManager.class.getMethod("addAssetPath", String.class);
        Object cookie = addPath.invoke(am, apk);
        if (cookie instanceof Integer && ((Integer) cookie) == 0) throw new VmError("E-VM-002", "APK 资源挂载失败（包可能损坏或加固）");
        DisplayMetrics dm = host.getResources().getDisplayMetrics();
        Configuration cfg = new Configuration(host.getResources().getConfiguration());
        Resources res = new Resources(am, dm, cfg);

        // 类加载：parent 挂到 BootClassLoader 链，避免宿主类污染
        File dexOut = new File(dataDir, "dex");
        dexOut.mkdirs();
        File libDir = new File(dataDir, "lib");
        int abiState = abiMatch(apk);
        if (abiState < 0) {
            throw new VmError("E-VM-003", "这个包的原生库和本机 ABI 不匹配（本机 " + mainAbi()
                    + "），装得进去但一跑就会崩，已拦下");
        }
        try { System.setProperty("java.io.tmpdir", box0(host, dataDir, "cache")); } catch (Throwable ignored) {}
        int soCount = extractSo(apk, libDir);
        int preloaded = soCount > 0 ? preloadBaseSo(libDir) : 0;
        int preloadedAll = soCount > 0 ? preloadAllSo(libDir) : 0;
        ClassLoader parent = ClassLoader.getSystemClassLoader().getParent();
        DexClassLoader loader = new DexClassLoader(apk, dexOut.getAbsolutePath(),
                libDir.getAbsolutePath(), parent);

        Box box = new Box(host.getApplicationContext(), pkg, res, dataDir);

        // Application：尽量按原样跑；跑不动就降级，别让整个包直接判死。
        PackageInfo pi = host.getPackageManager().getPackageArchiveInfo(apk,
                PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES);
        ApplicationInfo ai = pi == null ? null : pi.applicationInfo;
        if (ai != null) {
            ai.sourceDir = apk;
            ai.publicSourceDir = apk;
            ai.dataDir = dataDir.getAbsolutePath();
            ai.deviceProtectedDataDir = dataDir.getAbsolutePath();
            ai.nativeLibraryDir = libDir.getAbsolutePath();
            ai.splitSourceDirs = new String[]{apk};
            ai.splitPublicSourceDirs = new String[]{apk};
        }
        String degraded = "";
        Application app = null;
        String appCls = ai == null ? null : ai.className;
        if (appCls != null && !appCls.isEmpty() && !"android.app.Application".equals(appCls)) {
            try {
                app = (Application) loader.loadClass(appCls).newInstance();
            } catch (Throwable t) {
                degraded = "E-VM-006 启动类 " + appCls + " 装不上（" + deepReason(t) + "）";
            }
        }
        if (app == null) app = new Application();

        boolean attached = false;
        String attachErr = "";
        try {
            attachApp(app, box);
            attached = true;
        } catch (Throwable t) {
            attachErr = deepReason(t);
        }
        if (!attached) {
            // 只把 base context 塞进去，跳过 attach 里的 LoadedApk 绑定：能救回一大半
            // 在 Application 阶段炸掉的包（MultiDex、加固校验、统计 SDK 初始化……）。
            try {
                Method abc = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
                abc.setAccessible(true);
                abc.invoke(app, box);
                attached = true;
                degraded = joinReason(degraded, "启动流程在 Application 阶段报错，已用半绑定模式继续（" + attachErr + "）");
            } catch (Throwable t2) {
                degraded = joinReason(degraded, "Application 初始化失败：" + attachErr);
            }
        }
        if (!attached) {
            Application fallback = new Application();
            try {
                attachApp(fallback, box);
                app = fallback;
                attached = true;
            } catch (Throwable t3) {
                throw new Exception("Application 初始化失败：" + attachErr
                        + "\n系统兜底也失败：" + deepReason(t3));
            }
        }
        // 先把它声明的 ContentProvider 装上，再跑 onCreate——顺序反了几乎所有带 SDK 的包都会崩。
        String provNote = installProviders(host, box, apk, pkg);
        try {
            app.onCreate();
        } catch (Throwable t) {
            degraded = joinReason(degraded, "E-VM-007 Application.onCreate 崩了：" + deepReason(t));
        }
        if (!provNote.isEmpty()) degraded = joinReason(degraded, provNote);
        SandboxEnv made = new SandboxEnv(pkg, apk, meta.launch, loader, res, app, box, dataDir,
                degraded + (soCount == 0 ? "" : "（原生库 " + soCount + " 个，基础库预装 " + preloaded
                        + " 个，整包预装 " + preloadedAll + " 个）"));
        ENVS.put(pkg, made);
        return made;
    }

    /** 有错误码的失败：UI 显示码，用户一句话就能说清是哪类问题。 */
    public static final class VmError extends Exception {
        public final String code;
        public VmError(String code, String msg) { super(msg); this.code = code; }
    }

    public static String mainAbi() {
        String[] a = android.os.Build.SUPPORTED_ABIS;
        return a != null && a.length > 0 ? a[0] : "arm64-v8a";
    }

    /** 返回 0=没有原生库，1=有匹配 ABI，-1=有 so 但没有一个匹配本机。 */
    private static int abiMatch(String apk) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
            boolean anyLib = false, match = false;
            String abi = mainAbi();
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (!n.startsWith("lib/") || !n.endsWith(".so")) continue;
                anyLib = true;
                String[] seg = n.split("/");
                if (seg.length > 2 && abi.equals(seg[1])) { match = true; break; }
            }
            if (!anyLib) return 0;
            return match ? 1 : -1;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String box0(Context host, File dataDir, String name) {
        File f = new File(dataDir, name);
        if (!f.exists()) f.mkdirs();
        return f.getAbsolutePath();
    }

    /**
     * 把包里声明的 ContentProvider 装进当前进程。
     * 不装的话，凡是初始化 SDK 时 getContentResolver().call/query 自己的 Provider 的应用，一进首页就崩。
     * 返回一句说明（空=全部装好），失败不抛，只记录。
     */
    private static String installProviders(Context host, Context box, String apk, String pkg) {
        try {
            PackageInfo pi = host.getPackageManager().getPackageArchiveInfo(apk,
                    PackageManager.GET_PROVIDERS | PackageManager.GET_META_DATA);
            if (pi == null || pi.providers == null || pi.providers.length == 0) return "";
            java.util.ArrayList<android.content.pm.ProviderInfo> list = new java.util.ArrayList<>();
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            int skipped = 0;
            for (android.content.pm.ProviderInfo p : pi.providers) {
                if (p == null || p.name == null) continue;
                if (p.authority != null && !seen.add(p.authority)) { skipped++; continue; }
                p.packageName = pkg;
                p.applicationInfo = pi.applicationInfo;
                list.add(p);
            }
            if (list.isEmpty()) return "";
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            java.lang.reflect.Method m = at.getDeclaredMethod("installContentProviders", Context.class, java.util.List.class);
            m.setAccessible(true);
            m.invoke(thread, box, list);
            return skipped > 0 ? "（Provider " + list.size() + " 个已装，" + skipped + " 个重名跳过）"
                    : "（Provider " + list.size() + " 个已装）";
        } catch (Throwable t) {
            return "E-VM-008 Provider 没装上：" + deepReason(t);
        }
    }

    /** 常见 C++ 运行时/基础库先按顺序装上；App 自己的 so 仍交给它自己的 ClassLoader 去找。 */
    private static final String[] BASE_SO = {
            "libc++_shared.so", "libgnustl_shared.so", "libstdc++.so",
            "liblog.so", "libandroid.so", "libjnigraphics.so", "libz.so",
            "libGLESv2.so", "libEGL.so", "libOpenSLES.so", "libOpenMAXAL.so", "libmediandk.so"
    };

    /**
     * 把这个包里所有 so 都按绝对路径试着装一遍（多轮，先装依赖已就绪的）。
     * 这样 App 自己调 System.loadLibrary 时命中已加载的库，绕开它自己找不到沙箱目录的问题；
     * 装不上的（JNI_OnLoad 里找不到它自己的类）就留给它自己按正常路径加载。
     */
    private static int preloadAllSo(File libDir) {
        File[] files = libDir.listFiles((d, n) -> n.endsWith(".so"));
        if (files == null || files.length == 0) return 0;
        java.util.ArrayList<File> left = new java.util.ArrayList<>();
        for (File f : files) left.add(f);
        int ok = 0;
        for (int pass = 0; pass < 3 && !left.isEmpty(); pass++) {
            java.util.Iterator<File> it = left.iterator();
            while (it.hasNext()) {
                File f = it.next();
                try {
                    System.load(f.getAbsolutePath());
                    ok++;
                    it.remove();
                } catch (Throwable ignored) {}
            }
        }
        return ok;
    }

    private static int preloadBaseSo(File libDir) {
        int ok = 0;
        for (String name : BASE_SO) {
            File f = new File(libDir, name);
            if (!f.isFile()) continue;
            try { System.load(f.getAbsolutePath()); ok++; } catch (Throwable ignored) {}
        }
        return ok;
    }

    private static void attachApp(Application app, Context base) throws Exception {
        Method attach = Application.class.getDeclaredMethod("attach", Context.class);
        attach.setAccessible(true);
        attach.invoke(app, base);
    }

    private static String joinReason(String a, String b) {
        if (a == null || a.isEmpty()) return b;
        if (b == null || b.isEmpty()) return a;
        return a + "；" + b;
    }

    /** 把异常链展开成一句人话：最内层原因在前，外层包一层往右追。 */
    public static String deepReason(Throwable t) {
        if (t == null) return "";
        java.util.ArrayList<String> chain = new java.util.ArrayList<>();
        Throwable cur = t;
        int guard = 0;
        while (cur != null && guard++ < 8) {
            String one = cur.getClass().getSimpleName();
            if (cur.getMessage() != null && !cur.getMessage().isEmpty()) one += "：" + cur.getMessage();
            chain.add(one);
            Throwable next = cur.getCause();
            if (next == cur) break;
            cur = next;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = chain.size() - 1; i >= 0; i--) {
            if (sb.length() > 0) sb.append(" ← ");
            sb.append(chain.get(i));
        }
        return sb.toString();
    }

    /** 把 APK 里当前架构的 .so 解到沙箱目录，让 System.loadLibrary 有机会找到。 */
    private static int extractSo(String apk, File libDir) {
        libDir.mkdirs();
        int count = 0;
        String abi = android.os.Build.SUPPORTED_ABIS != null && android.os.Build.SUPPORTED_ABIS.length > 0
                ? android.os.Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
            byte[] buf = new byte[64 * 1024];
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.startsWith("lib/" + abi + "/") || !n.endsWith(".so")) continue;
                File out = new File(libDir, n.substring(n.lastIndexOf('/') + 1));
                try (java.io.InputStream in = z.getInputStream(e);
                     java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                    int r;
                    while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                }
                count++;
            }
        } catch (Throwable ignored) {}
        return count;
    }

    // ================= Instrumentation 接管 =================

    static final class SandboxInstr extends Instrumentation {
        final Instrumentation base;

        SandboxInstr(Instrumentation base) { this.base = base; }

        @Override
        public Activity newActivity(ClassLoader cl, String className, Intent intent)
                throws InstantiationException, IllegalAccessException, ClassNotFoundException {
            if (SandboxProxyActivity.class.getName().equals(className)) {
                String pkg = intent == null ? null : intent.getStringExtra("pkg");
                String cls = intent == null ? null : intent.getStringExtra("cls");
                SandboxEnv e = pkg == null ? env : ENVS.get(pkg);
                if (e == null) throw new InstantiationException("E-VM-009 沙箱环境已释放，重新点一次应用");
                if (cls == null || cls.isEmpty()) cls = e.launch;
                Activity a = (Activity) e.loader.loadClass(cls).newInstance();
                ACT_CLASS.put(a, cls);
                lastSandboxActivity = a;
                Intent orig = intent == null ? null : (Intent) intent.getParcelableExtra("orig");
                if (orig != null) {
                    try {
                        java.lang.reflect.Field fi = Activity.class.getDeclaredField("mIntent");
                        fi.setAccessible(true);
                        fi.set(a, orig);
                    } catch (Throwable ignored) {}
                }
                return a;
            }
            try {
                return base.newActivity(cl, className, intent);
            } catch (Throwable t) {
                return super.newActivity(cl, className, intent);
            }
        }

        @Override
        public void callActivityOnCreate(Activity activity, Bundle icicle) {
            if (activity == lastSandboxActivity) {
                try { env.fixActivity(activity); } catch (Throwable ignored) {}
            }
            try {
                base.callActivityOnCreate(activity, icicle);
            } catch (Throwable t) {
                fail(activity, t);
            }
        }

        @Override
        public void callActivityOnResume(Activity activity) {
            try {
                base.callActivityOnResume(activity);
            } catch (Throwable t) {
                fail(activity, t);
            }
        }

        private void fail(Activity activity, Throwable t) {
            try {
                String msg = deepReason(t);
                android.widget.Toast.makeText(activity.getApplicationContext(),
                        "这个页面在沙箱里崩了：" + msg, android.widget.Toast.LENGTH_LONG).show();
                SandboxEnv e = env;
                if (e != null) {
                    SandboxStore.setLastError(hostRef, e.pkg, "E-VM-010 " + msg);
                    SandboxStore.markCrash(hostRef, e.pkg);
                }
                activity.finish();
            } catch (Throwable ignored) {}
        }

        @Override
        public void callActivityOnDestroy(Activity activity) {
            try { base.callActivityOnDestroy(activity); } catch (Throwable ignored) {}
            if (activity == lastSandboxActivity) {
                lastSandboxActivity = null;
                restore();
            }
        }

        public boolean execStartActivity(Context who, IBinder contextThread, IBinder token,
                                         Activity target, Intent intent, int requestCode, Bundle options) {
            try {
                ComponentName cn = intent == null ? null : intent.getComponent();
                String cur = who == null ? null : who.getPackageName();
                SandboxEnv e = cur == null ? null : ENVS.get(cur);
                if (e != null && cn != null && e.pkg.equals(cn.getPackageName())) {
                    Intent p = new Intent(who, SandboxProxyActivity.class);
                    p.putExtra("pkg", e.pkg);
                    p.putExtra("cls", cn.getClassName());
                    p.putExtra("orig", new Intent(intent));
                    who.startActivity(p);
                    return true;
                }
            } catch (Throwable ignored) {}
            try {
                Method m = Instrumentation.class.getMethod("execStartActivity", Context.class,
                        IBinder.class, IBinder.class, Activity.class, Intent.class, int.class, Bundle.class);
                m.setAccessible(true);
                Object r = m.invoke(base, who, contextThread, token, target, intent, requestCode, options);
                return r instanceof Boolean && (Boolean) r;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    private static Object activityThread() throws Exception {
        Class<?> c = Class.forName("android.app.ActivityThread");
        Method m = c.getMethod("currentActivityThread");
        return m.invoke(null);
    }

    private static Field instrField() throws Exception {
        Class<?> c = Class.forName("android.app.ActivityThread");
        Field f = c.getDeclaredField("mInstrumentation");
        f.setAccessible(true);
        return f;
    }

    public static void install(SandboxEnv e, String cls) throws Exception {
        env = e;
        ENVS.put(e.pkg, e);
        Object at = activityThread();
        Field f = instrField();
        Instrumentation cur = (Instrumentation) f.get(at);
        if (cur instanceof SandboxInstr) return;
        original = cur;
        f.set(at, new SandboxInstr(cur));
    }

    public static void restore() {
        try {
            Object at = activityThread();
            Field f = instrField();
            Instrumentation cur = (Instrumentation) f.get(at);
            if (cur instanceof SandboxInstr) {
                f.set(at, ((SandboxInstr) cur).base);
            }
        } catch (Throwable ignored) {}
        original = null;
    }

    public static void release() {
        restore();
        env = null;
    }
}
