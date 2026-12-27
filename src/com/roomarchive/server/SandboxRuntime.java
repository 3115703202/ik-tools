package com.roomarchive.server;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.ComponentCallbacks2;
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
    /** 本次启动从哪一刻开始算（198 冷/热启动耗时）。 */
    private static volatile long bootAt = 0;
    private static volatile boolean bootCold = true;
    private static volatile boolean warnedThreads = false;
    /** 兼容旧调用：最近一次装上的环境。业务逻辑一律走 ENVS。 */
    private static volatile SandboxEnv env;
    private static volatile Instrumentation original;
    /** 某个 Activity 实例对应的目标类名（不再用全局变量，两个应用同时开着也不会串）。 */
    private static final java.util.WeakHashMap<Activity, String> ACT_CLASS = new java.util.WeakHashMap<>();
    /**
     * 某个 Activity 属于哪个沙箱环境。5.6.41 起不再用「最近一次装上的 env」去挂资源／记崩溃：
     * A 应用跳到 B 应用、或两个沙箱 App 同时开着时，旧写法会把 B 的资源挂到 A 的页面上。
     */
    private static final java.util.WeakHashMap<Activity, SandboxEnv> ENVOF = new java.util.WeakHashMap<>();

    static void closeQuietly(SandboxEnv e) {
        if (e == null) return;
        try { if (hostRef != null && e.app != null) hostRef.unregisterComponentCallbacks(e.app); } catch (Throwable ignored) {}
        try {
            java.lang.reflect.Method m = ClassLoader.class.getDeclaredMethod("close");
            m.setAccessible(true);
            m.invoke(e.loader);
        } catch (Throwable ignored) {}
    }
    /**
     * 请求码回传（D 段）：沙箱应用 startActivityForResult 打开自己的另一个页面时，结果要还给发起者。
     * 5.6.44 起改成「一个 pkg#req 可以挂多个发起者」：同一个页面可能同时挂着选图和应用内二级页，
     * 都用 requestCode=1，以前单值映射后发起的会把先发起的顶掉，回传就送给了错的页面。
     */
    private static final class Wait {
        final java.lang.ref.WeakReference<Activity> ref;
        final long at;
        final int code;
        Wait(Activity a, int code) {
            this.ref = new java.lang.ref.WeakReference<>(a);
            this.at = System.currentTimeMillis();
            this.code = code;
        }
    }
    private static final java.util.HashMap<String, java.util.ArrayList<Wait>> WAITERS = new java.util.HashMap<>();
    /** 最近 12 条请求回传事件：发起 → 登记 → 回传/取消/超时，链路断在哪一环一眼能看。 */
    private static final java.util.ArrayDeque<String> ASKS = new java.util.ArrayDeque<>();
    private static final int ASK_KEEP = 12;
    /** 超过 3 分钟没回传的请求按超时处理并丢掉（E-VM-020），否则表会一直涨。 */
    private static final long WAIT_TTL = 180_000L;
    private static volatile Activity lastSandboxActivity;
    private static volatile Context hostRef;

    // ---------- 请求回传记录（D 段，可验证） ----------

    private static void ask(String pkg, int req, String what, String state) {
        String line;
        try {
            line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date())
                    + "  " + (pkg == null ? "?" : pkg) + "  #" + req
                    + "  " + what + " → " + state;
        } catch (Throwable t) {
            line = pkg + " #" + req + " " + what + " → " + state;
        }
        synchronized (ASKS) {
            ASKS.addFirst(line);
            while (ASKS.size() > ASK_KEEP) ASKS.removeLast();
        }
        try { if (hostRef != null) SandboxStore.appendAsk(hostRef, line); } catch (Throwable ignored) {}
    }

    /** 虚拟机列表里「请求回传记录」用：最近 12 条，新的在上。 */
    public static java.util.List<String> asks() {
        synchronized (ASKS) { return new java.util.ArrayList<>(ASKS); }
    }

    public static void clearAsks() {
        synchronized (ASKS) { ASKS.clear(); }
    }

    private static void putWait(String pkg, int req, Activity a) {
        if (pkg == null || a == null) return;
        String k = pkg + "#" + req;
        synchronized (WAITERS) {
            java.util.ArrayList<Wait> l = WAITERS.get(k);
            if (l == null) { l = new java.util.ArrayList<>(2); WAITERS.put(k, l); }
            java.util.ArrayList<Wait> keep = new java.util.ArrayList<>(l.size() + 1);
            for (Wait w : l) if (w.ref.get() != null) keep.add(w);
            keep.add(new Wait(a, req));
            WAITERS.put(k, keep);
        }
    }

    /** 取最晚登记的那个发起者（同一 pkg#req 多个时，后发起的先收结果）。 */
    private static Activity popWait(String pkg, int req) {
        String k = pkg + "#" + req;
        synchronized (WAITERS) {
            java.util.ArrayList<Wait> l = WAITERS.get(k);
            if (l == null) return null;
            for (int i = l.size() - 1; i >= 0; i--) {
                Activity a = l.get(i).ref.get();
                l.remove(i);
                if (a != null) {
                    if (l.isEmpty()) WAITERS.remove(k);
                    return a;
                }
            }
            WAITERS.remove(k);
            return null;
        }
    }

    /** 每 60s 扫一次：超过 3 分钟没回传的请求记超时（E-VM-020）并丢掉。 */
    private static void pruneWaits() {
        long now = System.currentTimeMillis();
        java.util.ArrayList<String> gone = new java.util.ArrayList<>();
        synchronized (WAITERS) {
            java.util.Iterator<java.util.Map.Entry<String, java.util.ArrayList<Wait>>> it =
                    WAITERS.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<String, java.util.ArrayList<Wait>> en = it.next();
                java.util.ArrayList<Wait> l = en.getValue();
                for (int i = l.size() - 1; i >= 0; i--) {
                    Wait w = l.get(i);
                    if (w.ref.get() == null) { l.remove(i); continue; }
                    if (now - w.at > WAIT_TTL) {
                        l.remove(i);
                        String pkg = en.getKey();
                        int h = pkg.lastIndexOf('#');
                        gone.add((h > 0 ? pkg.substring(0, h) : pkg) + "|" + w.code);
                    }
                }
                if (l.isEmpty()) it.remove();
            }
        }
        for (String g : gone) {
            int p = g.lastIndexOf('|');
            ask(g.substring(0, p), Integer.parseInt(g.substring(p + 1)),
                    I18n.t("等待结果"), I18n.t("超时未回传 E-VM-020"));
            try {
                DiagLog.e(I18n.t("沙箱"), I18n.t("E-VM-020 请求超时未回传：") + g, null);
            } catch (Throwable ignored) {}
        }
    }

    static {
        try {
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    try { pruneWaits(); } catch (Throwable ignored) {}
                    h.postDelayed(this, 60_000);
                }
            }, 60_000);
        } catch (Throwable ignored) {}
    }

    // ================= 环境 =================

    public static final class SandboxEnv {
        public final String pkg;
        public final String apk;
        public final String launch;
        public final ClassLoader loader;
        public volatile Resources res;
        private final AssetManager assets;
        public final Application app;
        public final Context ctx;
        private final File dataDir;
        /** 降级启动的原因：非空表示 Application 没按原样跑起来，但页面已经拉起来了。 */
        public final String degraded;
        /** 隐私模式（176）：页面创建时加 FLAG_SECURE，最近任务里不留内容。 */
        public boolean secure = false;
        /** 首帧是否已经记过（只记第一次 resume）。 */
        boolean frameDone = false;

        private SandboxEnv(String pkg, String apk, String launch, ClassLoader loader,
                           Resources res, AssetManager assets, Application app, Context ctx,
                           File dataDir, String degraded) {
            this.pkg = pkg; this.apk = apk; this.launch = launch;
            this.loader = loader; this.res = res; this.assets = assets; this.app = app; this.ctx = ctx;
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

        /** 目标 Activity 在它自己 manifest 里声明的方向 / 软键盘模式（H 段），按类名缓存。 */
        private final java.util.HashMap<String, int[]> winCfg = new java.util.HashMap<>();

        /**
         * 沙箱页实际跑的是宿主窗口，目标应用 manifest 里的 android:screenOrientation 和
         * windowSoftInputMode 都不会自动生效：
         *  - 不设方向：横屏游戏被按当前方向挤压、裁切成一条；
         *  - 不设软输入：登录框被键盘整个盖住（宿主 Proxy 没声明 adjustResize，默认是 pan）。
         * 这里按目标 Activity 自己声明的值补上。返回 {screenOrientation, softInputMode}。
         */
        int[] winCfg(String cls) {
            if (cls == null) return new int[]{-1, 0};
            synchronized (winCfg) {
                int[] hit = winCfg.get(cls);
                if (hit != null) return hit;
            }
            // screenOrientation 未声明是 SCREEN_ORIENTATION_UNSPECIFIED(-1)，横屏是 0 —— 0 不能当「没设」
            int[] val = new int[]{-1, 0};
            try {
                PackageInfo pi = (hostRef == null ? null : hostRef.getPackageManager())
                        .getPackageArchiveInfo(apk, PackageManager.GET_ACTIVITIES);
                if (pi != null && pi.activities != null) {
                    for (android.content.pm.ActivityInfo ai : pi.activities) {
                        if (ai == null || ai.name == null) continue;
                        String full = ai.name.startsWith(".") ? pkg + ai.name
                                : (ai.name.indexOf('.') < 0 ? pkg + "." + ai.name : ai.name);
                        if (full.equals(cls)) {
                            val[0] = ai.screenOrientation;
                            val[1] = ai.softInputMode;
                            break;
                        }
                    }
                }
            } catch (Throwable ignored) {}
            synchronized (winCfg) { winCfg.put(cls, val); }
            return val;
        }

        /**
         * 宿主的字体大小 / 深色模式 / 语言变了，沙箱里那份 Resources 还是旧的。
         * 这里按新 Configuration 重建一份并替换掉，长按详情里的「配置」也能看出来。
         */
        void syncConfig(Configuration cfg) {
            try {
                DisplayMetrics dm = new DisplayMetrics();
                dm.setTo(hostRef == null ? Resources.getSystem().getDisplayMetrics()
                        : hostRef.getResources().getDisplayMetrics());
                Resources fresh = new Resources(assets, dm, new Configuration(cfg));
                res = fresh;
            } catch (Throwable ignored) {}
        }

        String configBrief() {
            try {
                Configuration c = res.getConfiguration();
                return I18n.t("语言 ") + c.locale + I18n.t(" · 深色 ") + ((c.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES ? I18n.t("是") : I18n.t("否"))
                        + I18n.t(" · 字缩 ") + String.format(java.util.Locale.US, "%.2f", c.fontScale);
            } catch (Throwable t) {
                return "";
            }
        }
    }

    /** 假 Context：包名、资源、目录全指向沙箱，系统里查不到这个应用。 */
    static final class Box extends ContextWrapper {
        private final String pkg;
        private final Resources res;
        private final File data;
        private final String apkPath;

        Box(Context base, String pkg, Resources res, File data, String apkPath) {
            super(base);
            this.pkg = pkg; this.res = res; this.data = data;
            this.apkPath = apkPath;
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
        @Override public String getPackageCodePath() { return apkPath; }
        @Override public String getPackageResourcePath() { return apkPath; }
        @Override public File getDataDir() { return data; }

        /**
         * SQLite 打开数据库时如果父目录不存在，会甩一句「unable to open database file」，
         * 看不出是路径问题。先建父目录再交给系统实现。
         */
        @Override public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(
                String name, int mode, android.database.sqlite.SQLiteDatabase.CursorFactory factory) {
            try {
                File db = getDatabasePath(name);
                File parent = db.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
            } catch (Throwable ignored) {}
            return super.openOrCreateDatabase(name, mode, factory);
        }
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

    /** create() 收尾统一走这里：记一次冷启动耗时。 */
    private static SandboxEnv done(Context host, String pkg, SandboxEnv e) {
        try {
            e.secure = SandboxStore.isSecure(host, pkg);
            SandboxStore.recordStart(host, pkg, Math.max(1, System.currentTimeMillis() - bootAt), bootCold);
        } catch (Throwable ignored) {}
        return e;
    }

    public static SandboxEnv env() { return env; }

    /** 这个包现在是不是开着（列表上打「运行中」用）。 */
    public static boolean isRunning(String pkg) {
        return pkg != null && ENVS.containsKey(pkg);
    }

    public static int runningCount() { return ENVS.size(); }

    /**
     * C 段：同一个包已经开着页面时再点开，会新起一个 Activity 实例，两个实例共用同一个 Application 单例，
     * 静态状态互相「以为已经初始化过了」，表现是列表空、页面串、登录态打架。这里先把旧页面关掉。
     * @return 关掉的页面数
     */
    public static int finishFor(String pkg) {
        if (pkg == null) return 0;
        int n = 0;
        try {
            for (java.util.Map.Entry<Activity, SandboxEnv> en
                    : new java.util.ArrayList<>(ENVOF.entrySet())) {
                SandboxEnv e = en.getValue();
                Activity a = en.getKey();
                if (e == null || a == null || !pkg.equals(e.pkg)) continue;
                try { a.runOnUiThread(a::finish); n++; } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return n;
    }

    /**
     * 一键停止（建议 183/184 的「温和停止」）：先让沙箱里那个页面正常走完 onPause→onStop→onDestroy，
     * 再把加载器一起释放。之前只能靠用户自己返回，退出后 ClassLoader 还钉在宿主里。
     */
    public static boolean stopAll() {
        boolean any = lastSandboxActivity != null || !ENVS.isEmpty();
        final Activity a = lastSandboxActivity;
        if (a != null) {
            try { a.runOnUiThread(a::finish); } catch (Throwable ignored) {}
        }
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                try { releaseAll(); } catch (Throwable ignored) {}
            }, 700);
        } catch (Throwable ignored) {}
        return any;
    }

    /** 把所有沙箱环境的 ClassLoader 关掉，内存和句柄一起还回去（建议 166 冻结/停止共用）。 */
    public static void releaseAll() {
        for (SandboxEnv e : new java.util.ArrayList<>(ENVS.values())) closeQuietly(e);
        ENVS.clear();
        env = null;
        restore();
    }

    /** 建环境：资源、ClassLoader、Application 一次性装好。 */


    public static void forget(String pkg) {
        SandboxEnv gone = ENVS.remove(pkg);
        closeQuietly(gone);
        if (env != null && env.pkg.equals(pkg)) env = null;
    }

    public static SandboxEnv create(Context host, String pkg) throws Exception {
        hostRef = host.getApplicationContext();
        bootAt = System.currentTimeMillis();
        SandboxEnv hit = ENVS.get(pkg);
        if (hit != null) {
            // 热启动：环境已经在内存里，基本是 0 成本
            bootCold = false;
            try { SandboxStore.recordStart(host, pkg, Math.max(0, System.currentTimeMillis() - bootAt), false); }
            catch (Throwable ignored) {}
            return hit;
        }
        bootCold = true;
        SandboxStore.App meta = SandboxStore.get(host, pkg);
        if (meta == null) throw new VmError("E-VM-001", I18n.t("沙箱里没有这个包：") + pkg);
        String apk = meta.apk;

        File dataDir = new File(SandboxStore.dirOf(host, pkg), "data");
        dataDir.mkdirs();
        // 5.6.41（建议 185）：上次被系统杀掉时留的 .tmp / .lock 会让应用自锁在「加载中」，
        // 启动前先扫一遍清掉；只动这些残留文件，files / databases 不碰。
        try {
            long stale = SandboxStore.cleanStale(host, pkg);
            if (stale > 0) DiagLog.mark(I18n.t("沙箱"), I18n.t("清掉残留锁/临时文件"),
                    pkg + " " + stale + " B");
        } catch (Throwable ignored) {}

        long t0 = System.currentTimeMillis();
        // 资源
        AssetManager am = AssetManager.class.getConstructor().newInstance();
        Method addPath = AssetManager.class.getMethod("addAssetPath", String.class);
        Object cookie = addPath.invoke(am, apk);
        if (cookie instanceof Integer && ((Integer) cookie) == 0) throw new VmError("E-VM-002", I18n.t("APK 资源挂载失败（包可能损坏或加固）"));
        DisplayMetrics dm = host.getResources().getDisplayMetrics();
        Configuration cfg = new Configuration(host.getResources().getConfiguration());
        Resources res = new Resources(am, dm, cfg);

        // 类加载：parent 挂到 BootClassLoader 链，避免宿主类污染
        File dexOut = new File(dataDir, "dex");
        dexOut.mkdirs();
        File libDir = new File(dataDir, "lib");
        int abiState = abiMatch(apk);
        if (abiState < 0) {
            throw new VmError("E-VM-003", I18n.t("这个包的原生库和本机 ABI 不匹配（本机 ") + mainAbi()
                    + I18n.t("），装得进去但一跑就会崩，已拦下"));
        }
        long t1 = System.currentTimeMillis();
        try {
            System.setProperty("java.io.tmpdir", box0(host, dataDir, "cache"));
            // 有些 native 库用 user.dir 拼相对路径；不设就落到宿主目录，读不到自己的资源
            System.setProperty("user.dir", dataDir.getAbsolutePath());
        } catch (Throwable ignored) {}

        int[] soStat = extractSo(apk, libDir);
        int soCount = soStat[0];
        String soReport = soCount > 0 ? preloadBaseSo(libDir) : "";
        long ts2 = System.currentTimeMillis();

        // findLibrary 指向沙箱 lib 目录：App 自己调 System.loadLibrary 就能命中，
        // 不用再把它包里所有 so 硬 load 进宿主进程（那样多开不同版本的同名库必冲突）。
        ClassLoader parent = ClassLoader.getSystemClassLoader().getParent();
        SandboxDex loader = new SandboxDex(apk, dexOut.getAbsolutePath(),
                libDir.getAbsolutePath(), parent);

        Box box = new Box(host.getApplicationContext(), pkg, res, dataDir, apk);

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
            // 这四样以前是 0/null，某些包会判成「安装包异常」或让引导流程重跑
            long installedAt = meta.installedAt > 0 ? meta.installedAt : System.currentTimeMillis();
            pi.firstInstallTime = installedAt;
            pi.lastUpdateTime = installedAt;
            try { pi.getClass().getField("installerPackageName").set(pi, host.getPackageName()); } catch (Throwable ignored) {}
            try {
                // 给一份稳定但假的签名摘要（按包名派生），SDK 自查签名时不会因为「空签名」直接退出
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                pi.signatures = new android.content.pm.Signature[]{
                        new android.content.pm.Signature(md.digest(pkg.getBytes("UTF-8")))};
            } catch (Throwable ignored) {}
        }
        String degraded = "";
        Application app = null;
        String appCls = ai == null ? null : ai.className;
        if (appCls != null && !appCls.isEmpty() && !"android.app.Application".equals(appCls)) {
            try {
                app = (Application) loader.loadClass(appCls).newInstance();
            } catch (Throwable t) {
                degraded = I18n.t("E-VM-006 启动类 ") + appCls + I18n.t(" 装不上（") + deepReason(t) + "）";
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
                degraded = joinReason(degraded, I18n.t("启动流程在 Application 阶段报错，已用半绑定模式继续（") + attachErr + "）");
            } catch (Throwable t2) {
                degraded = joinReason(degraded, I18n.t("Application 初始化失败：") + attachErr);
            }
        }
        if (!attached) {
            Application fallback = new Application();
            try {
                attachApp(fallback, box);
                app = fallback;
                attached = true;
            } catch (Throwable t3) {
                throw new Exception(I18n.t("Application 初始化失败：") + attachErr
                        + I18n.t("\n系统兜底也失败：") + deepReason(t3));
            }
        }
        // 先把它声明的 ContentProvider 装上，再跑 onCreate——顺序反了几乎所有带 SDK 的包都会崩。
        String provNote = installProviders(host, box, apk, pkg);
        try {
            app.onCreate();
        } catch (Throwable t) {
            degraded = joinReason(degraded, I18n.t("E-VM-007 Application.onCreate 崩了：") + deepReason(t));
        }
        if (!provNote.isEmpty()) degraded = joinReason(degraded, provNote);
        long t3 = System.currentTimeMillis();
        SandboxEnv made = new SandboxEnv(pkg, apk, meta.launch, loader, res, am, app, box, dataDir,
                degraded + (soCount == 0 ? "" : I18n.t("（原生库 ") + soCount + I18n.t(" 个，基础库预装情况：") + soReport + "）"));
        ENVS.put(pkg, made);
        // 宿主的内存回调转给沙箱 Application：很多应用靠 onTrimMemory 清图片缓存，
        // 不转的话它以为自己一直在前台，内存只会越吃越多。
        try { host.getApplicationContext().registerComponentCallbacks((ComponentCallbacks2) app); } catch (Throwable ignored) {}
        try {
            SandboxStore.setLaunchReport(host, pkg, String.format(java.util.Locale.US,
                    I18n.t("资源 %dms · 解 so %dms · 建加载器+App %dms · 合计 %dms"),
                    t1 - t0, ts2 - t1, t3 - ts2, t3 - t0));
            if (soReport != null && soReport.length() > 0) SandboxStore.setSoReport(host, pkg, soReport);
            if (soCount > 0) SandboxStore.setLibStat(host, pkg, soCount);
            String miss = drainMissing();
            if (!miss.isEmpty()) SandboxStore.setMissingSo(host, pkg, miss);
        } catch (Throwable ignored) {}
        return done(host, pkg, made);
    }

    /**
     * 带 findLibrary 的 ClassLoader：System.loadLibrary 会走调用方 ClassLoader 的 findLibrary，
     * 指到沙箱 lib 目录，应用自己的 so 就能按正常名字找到，
     * 不必把它包里全部 so 预先 load 进宿主进程（那是多开冲突与 JNI_OnLoad 崩宿主的来源）。
     */
    static final class SandboxDex extends DexClassLoader {
        private final String libDir;

        SandboxDex(String dexPath, String optDir, String libDir, ClassLoader parent) {
            super(dexPath, optDir, libDir, parent);
            this.libDir = libDir;
        }

        @Override public String findLibrary(String name) {
            try {
                String n = name.startsWith("lib") ? name : "lib" + name;
                File f = new File(libDir, n.endsWith(".so") ? n : n + ".so");
                if (f.isFile()) return f.getAbsolutePath();
                // E 段：App 明确要了某个 so 但沙箱 lib 目录里没有 —— 这就是「装了打不开」
                // 最常见的原因（dlopen failed: library "libX.so" not found）。记下名字，启动后汇总给用户。
                noteMissing(n.endsWith(".so") ? n : n + ".so");
            } catch (Throwable ignored) {}
            return super.findLibrary(name);
        }
    }

    /** 本次启动里 App 请求过、但沙箱里没有的原生库（E 段）。 */
    private static final java.util.LinkedHashSet<String> MISSING_SO = new java.util.LinkedHashSet<>();

    static void noteMissing(String so) {
        if (so == null || so.isEmpty()) return;
        synchronized (MISSING_SO) {
            if (MISSING_SO.size() >= 20) return;
            MISSING_SO.add(so);
        }
    }

    static String drainMissing() {
        synchronized (MISSING_SO) {
            if (MISSING_SO.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String s : MISSING_SO) {
                if (sb.length() > 0) sb.append("、");
                sb.append(s);
            }
            MISSING_SO.clear();
            return sb.toString();
        }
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
            return skipped > 0 ? "（Provider " + list.size() + I18n.t(" 个已装，") + skipped + I18n.t(" 个重名跳过）")
                    : "（Provider " + list.size() + I18n.t(" 个已装）");
        } catch (Throwable t) {
            return I18n.t("E-VM-008 Provider 没装上：") + deepReason(t);
        }
    }

    /** 常见 C++ 运行时/基础库先按顺序装上；App 自己的 so 交给 findLibrary 按需找。 */
    private static final String[] BASE_SO = {
            "libc++_shared.so", "libgnustl_shared.so", "libstdc++.so",
            "liblog.so", "libandroid.so", "libjnigraphics.so", "libz.so",
            "libGLESv2.so", "libEGL.so", "libOpenSLES.so", "libOpenMAXAL.so", "libmediandk.so"
    };

    /**
     * 只预装基础 C++ 运行时，并给每个库 1.5 秒预算、整体 8 秒预算。
     * 以前是把包里所有 so 三轮硬 load，某个库卡住会拖死整个安装流程，
     * 而且同名库在多开时会互相顶掉。
     */
    private static String preloadBaseSo(File libDir) {
        long deadline = System.currentTimeMillis() + 8000L;
        StringBuilder sb = new StringBuilder();
        int ok = 0, miss = 0, bad = 0, slow = 0;
        for (String name : BASE_SO) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) { sb.append(I18n.t("超预算跳过剩余")); break; }
            File f = new File(libDir, name);
            if (!f.isFile()) { miss++; continue; }
            long one = System.currentTimeMillis();
            try {
                System.load(f.getAbsolutePath());
                ok++;
                long cost = System.currentTimeMillis() - one;
                if (cost > 1500L) slow++;
            } catch (Throwable t) {
                bad++;
                // E 段：以前只说「X 失败」，用户看不出是缺依赖还是 ABI 不对。带上错误首行。
                String why = deepReason(t);
                int cut = why.indexOf('\n');
                if (cut > 0) why = why.substring(0, cut);
                if (why.length() > 70) why = why.substring(0, 70) + "…";
                if (sb.length() > 0) sb.append("、");
                sb.append(name).append(I18n.t(" 失败（")).append(why).append("）");
            }
        }
        if (sb.length() == 0) sb.append(I18n.t("基础库缺 ")).append(miss).append(I18n.t(" 个，装上 ")).append(ok).append(I18n.t(" 个"));
        if (bad > 0) sb.append(I18n.t("，失败 ")).append(bad);
        if (slow > 0) sb.append(I18n.t("，慢库 ")).append(slow);
        return sb.toString();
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

    /**
     * 只解当前主 ABI 的 .so（别的架构解出来也用不上，白白占一半空间），
     * 解之前校验 ELF 头与 e_machine，解完 chmod 755——权限不对 dlopen 只会甩一句含糊的 failed。
     * 返回 {解出数量, 因架构/格式跳过数量}。
     */
    private static int[] extractSo(String apk, File libDir) {
        libDir.mkdirs();
        int count = 0, skipped = 0;
        String abi = mainAbi();
        int wantMachine = machineOf(abi);
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
            byte[] buf = new byte[64 * 1024];
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.startsWith("lib/" + abi + "/") || !n.endsWith(".so")) continue;
                File out = new File(libDir, n.substring(n.lastIndexOf('/') + 1));
                try (java.io.InputStream in = z.getInputStream(e);
                     java.io.FileOutputStream os = new java.io.FileOutputStream(out)) {
                    int r;
                    while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                }
                if (!elfMatches(out, wantMachine)) {
                    out.delete();
                    skipped++;
                    continue;
                }
                try { android.system.Os.chmod(out.getAbsolutePath(), 0755); } catch (Throwable ignored) {}
                count++;
            }
        } catch (Throwable ignored) {}
        return new int[]{count, skipped};
    }

    /** arm64-v8a=0xB7, armeabi-v7a=0x28, x86=0x03, x86_64=0x3E */
    private static int machineOf(String abi) {
        if (abi == null) return -1;
        switch (abi) {
            case "arm64-v8a": return 0xB7;
            case "armeabi-v7a": case "armeabi": return 0x28;
            case "x86": return 0x03;
            case "x86_64": return 0x3E;
            default: return -1;
        }
    }

    /** 读 ELF 头：magic 0x7F 'E' 'L' 'F'、64/32 位标记与 e_machine 是否对得上。 */
    private static boolean elfMatches(File f, int wantMachine) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] h = new byte[20];
            int off = 0, r;
            while (off < h.length && (r = in.read(h, off, h.length - off)) > 0) off += r;
            if (off < 20) return false;
            if ((h[0] & 0xFF) != 0x7F || h[1] != 'E' || h[2] != 'L' || h[3] != 'F') return false;
            boolean is64 = h[4] == 2;
            boolean want64 = wantMachine == 0xB7 || wantMachine == 0x3E;
            if (is64 != want64) return false;
            int machine = (h[18] & 0xFF) | ((h[19] & 0xFF) << 8);
            return wantMachine < 0 || machine == wantMachine;
        } catch (Throwable t) {
            return false;
        }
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
                if (e == null) throw new InstantiationException(I18n.t("E-VM-009 沙箱环境已释放，重新点一次应用"));
                if (cls == null || cls.isEmpty()) cls = e.launch;
                // 5.6.40：异常分三类，别再一律抛给系统变成「应用已停止」
                Class<?> k;
                try {
                    k = e.loader.loadClass(cls);
                } catch (ClassNotFoundException cnf) {
                    throw new ClassNotFoundException(I18n.t("E-VM-006 找不到启动类 ") + cls
                            + I18n.t("（多半是加固壳或入口被抽走）"), cnf);
                } catch (Throwable t) {
                    throw new InstantiationException(I18n.t("E-VM-016 类加载异常：") + deepReason(t));
                }
                Activity a;
                try {
                    a = (Activity) k.newInstance();
                } catch (InstantiationException | IllegalAccessException ie) {
                    throw new InstantiationException(I18n.t("E-VM-015 页面构造失败（可能构造函数私有、或做了签名校验）：")
                            + deepReason(ie));
                } catch (Throwable t) {
                    throw new InstantiationException(I18n.t("E-VM-017 页面实例化异常：") + deepReason(t));
                }
                ACT_CLASS.put(a, cls);
                ENVOF.put(a, e);
                // 记住停在哪一页：应用把二级页当首页用时，下次能直接回去
                try { SandboxStore.setLastCls(hostRef, e.pkg, cls); } catch (Throwable ignored) {}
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
            SandboxEnv own = ENVOF.get(activity);
            if (ACT_CLASS.containsKey(activity) && own != null) {
                try { own.fixActivity(activity); } catch (Throwable ignored) {}
                // H 段：沙箱页的窗口是宿主的窗口，硬件加速开关跟着宿主 Activity 走。
                // 不开的话 SurfaceView / TextureView 会走软件路径——界面在跑、按钮能点，画面全黑，
                // 这就是很多人说的「进游戏只有声音没有画面」。这里显式打开。
                try {
                    activity.getWindow().setFlags(
                            android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                            android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
                } catch (Throwable ignored) {}
                // H 段：把目标 Activity 自己声明的屏幕方向、软键盘模式补上（宿主 Proxy 上没有这两项）
                try {
                    String cls = ACT_CLASS.get(activity);
                    int[] wc = own.winCfg(cls);
                    if (wc[0] != -1 && wc[0] != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                        activity.setRequestedOrientation(wc[0]);
                    }
                    if (wc[1] != 0) {
                        activity.getWindow().setSoftInputMode(wc[1]);
                    }
                } catch (Throwable ignored) {}
                // 隐私模式（176）：这一页不许截屏，最近任务里也不留内容
                if (own.secure) {
                    try {
                        activity.getWindow().addFlags(
                                android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    } catch (Throwable ignored) {}
                }
            }
            try {
                base.callActivityOnCreate(activity, icicle);
            } catch (Throwable t) {
                fail(activity, t);
            }
        }

        @Override
        public void callActivityOnResume(Activity activity) {
            // 5.6.40：转屏 / 改字体 / 切深色后，Activity 的 Resources 会被系统换回宿主的，
            // 不重新挂一次就会看到「设置页变成 IK 的样子」「文字大小突然变回默认」。
            // 5.6.41：按 Activity 自己的环境挂，不再用「最近装上的那个环境」。
            SandboxEnv own = ENVOF.get(activity);
            if (own == null) own = env;
            if (ACT_CLASS.containsKey(activity) && own != null) {
                try { own.fixActivity(activity); } catch (Throwable ignored) {}
            }
            try {
                base.callActivityOnResume(activity);
            } catch (Throwable t) {
                fail(activity, t);
            }
            // 首帧耗时（198）：只记第一次 resume，冷/热启动都能看出放开屏用了多久
            if (own != null && !own.frameDone && bootAt > 0) {
                own.frameDone = true;
                try { SandboxStore.recordFrame(hostRef, own.pkg, Math.max(1, System.currentTimeMillis() - bootAt)); }
                catch (Throwable ignored) {}
            }
            // 线程看门狗（214/215）：沙箱和 IK 同进程，线程爆了会先卡死宿主
            if (!warnedThreads) {
                int th = SandboxWatch.threadCount();
                if (th > 250) {
                    warnedThreads = true;
                    try {
                        android.widget.Toast.makeText(hostRef,
                                I18n.t("这个应用开了 ") + th + I18n.t(" 个线程，IK 可能会变卡；卡住了可以在虚拟机列表里「停止全部沙箱」。"),
                                android.widget.Toast.LENGTH_LONG).show();
                        DiagLog.e(I18n.t("沙箱"), I18n.t("E-VM-019 线程数过多：") + th, null);
                    } catch (Throwable ignored) {}
                }
            }
        }

        @Override
        public void callActivityOnStart(Activity activity) {
            try { base.callActivityOnStart(activity); } catch (Throwable t) { fail(activity, t); }
        }

        @Override
        public void callActivityOnRestart(Activity activity) {
            try { base.callActivityOnRestart(activity); } catch (Throwable t) { fail(activity, t); }
        }

        @Override
        public void callActivityOnStop(Activity activity) {
            // onStop 里的异常不该把页面关掉：很多应用在这里写盘/取消注册，崩了也只是没清干净
            try { base.callActivityOnStop(activity); } catch (Throwable t) {
                try { DiagLog.e(I18n.t("沙箱"), I18n.t("onStop 抛异常：") + deepReason(t), t); } catch (Throwable ignored) {}
            }
        }

        @Override
        public void callActivityOnPause(Activity activity) {
            try { base.callActivityOnPause(activity); } catch (Throwable t) {
                try { DiagLog.e(I18n.t("沙箱"), I18n.t("onPause 抛异常：") + deepReason(t), t); } catch (Throwable ignored) {}
            }
        }

        @Override
        public void callActivityOnSaveInstanceState(Activity activity, Bundle outState) {
            try { base.callActivityOnSaveInstanceState(activity, outState); } catch (Throwable ignored) {}
        }

        @Override
        public void callActivityOnRestoreInstanceState(Activity activity, Bundle saved) {
            try { base.callActivityOnRestoreInstanceState(activity, saved); } catch (Throwable ignored) {}
        }

        @Override
        public void callActivityOnNewIntent(Activity activity, Intent intent) {
            try { base.callActivityOnNewIntent(activity, intent); } catch (Throwable ignored) {}
        }

        private void fail(Activity activity, Throwable t) {
            try {
                String msg = deepReason(t);
                android.widget.Toast.makeText(activity.getApplicationContext(),
                        I18n.t("这个页面在沙箱里崩了：") + msg, android.widget.Toast.LENGTH_LONG).show();
                SandboxEnv e = ENVOF.get(activity);
                if (e == null) e = env;
                if (e != null) {
                    // 5.6.41：带机型/方向/内存的完整现场按次归档，别让第二次崩溃盖掉第一次
                    String ctx = I18n.t("机型：") + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                            + " · SDK " + android.os.Build.VERSION.SDK_INT
                            + I18n.t(" · 页面：") + ACT_CLASS.get(activity)
                            + "\n" + I18n.t("资源：") + SandboxWatch.sample(hostRef)
                            + "\n" + I18n.t("原因：") + msg;
                    SandboxStore.recordCrash(hostRef, e.pkg, "E-VM-010 " + ctx);
                    SandboxStore.markCrash(hostRef, e.pkg);
                }
                activity.finish();
            } catch (Throwable ignored) {}
        }

        @Override
        public void callActivityOnDestroy(Activity activity) {
            SandboxEnv own = ENVOF.remove(activity);
            try { base.callActivityOnDestroy(activity); } catch (Throwable ignored) {}
            if (activity == lastSandboxActivity) {
                lastSandboxActivity = null;
                restore();
                // 沙箱最后一个页面退出：量一次 fd / 线程，并按无痕开关决定要不要清缓存
                SandboxEnv e = own != null ? own : env;
                if (e != null && hostRef != null) {
                    SandboxWatch.afterExit(hostRef, e.pkg);
                    // E 段：整场下来缺过的库再收一次 —— 很多应用是点进某个功能才 loadLibrary 的，
                    // 只在启动时收会漏掉这些。
                    String miss = drainMissing();
                    if (!miss.isEmpty()) {
                        try { SandboxStore.setMissingSo(hostRef, e.pkg, miss); } catch (Throwable ignored) {}
                    }
                }
            }
        }

        public boolean execStartActivity(Context who, IBinder contextThread, IBinder token,
                                         Activity target, Intent intent, int requestCode, Bundle options) {
            try {
                ComponentName cn = intent == null ? null : intent.getComponent();
                String cur = who == null ? null : who.getPackageName();
                SandboxEnv e = cur == null ? null : ENVS.get(cur);
                boolean sandboxCaller = e != null;
                if (sandboxCaller && (cn == null || !e.pkg.equals(cn.getPackageName()))
                        && requestCode < 0 && intent != null) {
                    // 沙箱里点链接、分享、拨号这类「跳去别的应用」的 Intent：
                    // 以前直接交给 base 用假包名去启动，系统按假包名查不到权限/没有 Activity，
                    // 表现就是点了没反应。这里改用宿主身份启动，并带 NEW_TASK（不是从真 Activity 起）。
                    try {
                        Intent out = new Intent(intent);
                        out.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        if (hostRef != null) hostRef.startActivity(out); else who.startActivity(out);
                        DiagLog.mark(I18n.t("沙箱"), I18n.t("外部跳转"), String.valueOf(intent.getAction()));
                        return true;
                    } catch (Throwable t) {
                        final String why = deepReason(t);
                        DiagLog.e(I18n.t("沙箱"), I18n.t("E-VM-014 沙箱内打开外部页面失败：") + why, t);
                        if (hostRef instanceof Context) {
                            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                                    android.widget.Toast.makeText(hostRef,
                                            I18n.t("沙箱里打不开这个外部页面（E-VM-014）：")
                                                    + (why.isEmpty() ? I18n.t("系统没有对应应用") : why),
                                            android.widget.Toast.LENGTH_LONG).show());
                        }
                        return true;
                    }
                }
                if (sandboxCaller && cn != null && e.pkg.equals(cn.getPackageName())) {
                    Intent p = new Intent(who, SandboxProxyActivity.class);
                    p.putExtra("pkg", e.pkg);
                    p.putExtra("cls", cn.getClassName());
                    p.putExtra("orig", new Intent(intent));
                    if (requestCode >= 0 && target != null) {
                        // 记下发起者与请求码：桩页退出时把结果（或「已取消」）还回去，
                        // 否则应用内选图、登录回跳这类流程永远停在「已取消」。
                        p.putExtra("req", requestCode);
                        putWait(e.pkg, requestCode, target);
                        ask(e.pkg, requestCode, I18n.t("沙箱页 ") + cn.getClassName(), I18n.t("已登记等待"));
                        target.startActivityForResult(p, requestCode);
                    } else {
                        who.startActivity(p);
                    }
                    return true;
                }
            } catch (Throwable ignored) {}
            try {
                // 外部选择器（选图/选文件）带请求码来的：把发起者登记进等待表，
                // 系统把结果交给桩页后，deliverResult 会按 pkg#req 送回沙箱里那个页面。
                String cp = who == null ? null : who.getPackageName();
                if (cp != null && ENVS.containsKey(cp) && requestCode >= 0 && target != null) {
                    putWait(cp, requestCode, target);
                    String what = intent == null ? I18n.t("外部页面")
                            : (intent.getAction() != null ? intent.getAction()
                               : String.valueOf(intent.getComponent()));
                    ask(cp, requestCode, I18n.t("外部选择 ") + what, I18n.t("已登记等待"));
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

    /** 宿主配置变了（字体 / 深色 / 语言 / 旋转）：重建每个沙箱环境的 Resources。 */
    static void onConfigChanged(Configuration cfg) {
        if (cfg == null) return;
        for (SandboxEnv e : new java.util.ArrayList<>(ENVS.values())) {
            try { e.syncConfig(cfg); } catch (Throwable ignored) {}
        }
        Activity a = lastSandboxActivity;
        if (a != null) {
            try {
                SandboxEnv e = ENVOF.get(a);
                if (e == null) e = ENVS.get(a.getPackageName());
                if (e != null) e.fixActivity(a);
            } catch (Throwable ignored) {}
        }
    }

    /** 桩页收到权限结果：转给沙箱里真正的那个 Activity。 */
    static void deliverPermissions(int req, String[] perms, int[] grants) {
        Activity a = lastSandboxActivity;
        if (a == null) return;
        try {
            java.lang.reflect.Method m = Activity.class.getDeclaredMethod("onRequestPermissionsResult",
                    int.class, String[].class, int[].class);
            m.setAccessible(true);
            m.invoke(a, req, perms, grants);
        } catch (Throwable ignored) {}
    }

    /** 桩页收到新 Intent（singleTop）：转给沙箱 Activity 的 onNewIntent。 */
    static void deliverNewIntent(Intent intent) {
        Activity a = lastSandboxActivity;
        if (a == null) return;
        try {
            java.lang.reflect.Method m = Activity.class.getDeclaredMethod("onNewIntent", Intent.class);
            m.setAccessible(true);
            m.invoke(a, intent);
        } catch (Throwable ignored) {}
    }

    /** 桩页返回结果：交给发起它的沙箱 Activity。 */
    static void deliverResult(Activity proxy, int req, int res, Intent data) {
        try {
            String pkg = proxy.getIntent() == null ? null : proxy.getIntent().getStringExtra("pkg");
            if (pkg == null) return;
            Activity target = popWait(pkg, req);
            if (target == null) {
                ask(pkg, req, I18n.t("回传"), I18n.t("没有等待中的发起者，结果丢弃"));
                return;
            }
            ask(pkg, req, I18n.t("回传"), (res == Activity.RESULT_OK ? "OK" : "code " + res)
                    + (data == null ? I18n.t(" · 无数据") : ""));
            java.lang.reflect.Method m = Activity.class.getDeclaredMethod("onActivityResult",
                    int.class, int.class, Intent.class);
            m.setAccessible(true);
            m.invoke(target, req, res, data);
        } catch (Throwable ignored) {}
    }

    /** 桩页销毁但没回结果（用户直接返回）：补一条 RESULT_CANCELED，别让发起者一直等。 */
    static void deliverCancel(Activity proxy) {
        try {
            Intent it = proxy.getIntent();
            if (it == null || !it.hasExtra("req")) return;
            deliverResult(proxy, it.getIntExtra("req", -1), Activity.RESULT_CANCELED, null);
        } catch (Throwable ignored) {}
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
