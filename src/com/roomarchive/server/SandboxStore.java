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

import org.json.JSONArray;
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
        public int code = 0, targetSdk = 0, minSdk = 0;
        public long size = 0;
        public boolean nativeLib = false, multiProc = false;
        public String lastError = "";
        public String sha256 = "";
        /** 用户钉在顶部的应用：排在最近使用之前。 */
        public boolean pinned = false;
        /** 上次启动的四阶段耗时，装/启动时写入，详情页直接看。 */
        public String launchReport = "";
        /** 原生库预装明细：缺哪些、失败哪些、慢库几个。 */
        public String soReport = "";
        /** 上次退出时停在哪一页（Activity 类名）；为空表示只在首页待过。 */
        public String lastCls = "";
        /** 无痕：退出就清缓存、WebView 数据，data 保留（174）。 */
        public boolean incognito = false;
        /** 上次退出的 fd/线程/可用内存快照（216）。 */
        public String watch = "";
        /** fd 连续上涨次数：满 3 次提示疑似泄漏（217）。 */
        public int fdGrow = 0;
        /** 崩溃归档最近一次的摘要（204）。 */
        public String lastCrashBrief = "";
        /** 已冻结：数据留着，ClassLoader 已释放（165 / 166）。 */
        public boolean frozen = false;
        /** 距上次使用多少天，用来判断「已休眠」（201）。 */
        public int idleDays = 0;
        /** 隐私模式：这个应用在最近任务里不留截图、也不许截屏（176）。 */
        public boolean secure = false;
        /** 上次启动耗时与是冷是热（198）。 */
        public long lastStartMs = 0;
        public boolean lastCold = true;
        /** 上次首帧耗时（放开屏用了多久）。 */
        public long lastFrameMs = 0;
        /** 最近 8 次启动：`毫秒c` / `毫秒h`（c 冷 h 热），逗号分隔、新的在前。 */
        public String starts = "";
        /** 最近 12 次「启动 / 崩溃」事件：`epoch毫秒S` 或 `epoch毫秒C`，逗号分隔、新的在前。 */
        public String events = "";
        public long installedAt = 0, lastRunAt = 0;
        public int runCount = 0, crashCount = 0;
        public Bitmap icon;
        /** 分包/分进程组件个数（Activity/Service/Receiver/Provider 里带 android:process 的）。
         *  以前只数 Service，把「推送/拉起/独立进程」类的也算漏了。 */
        public int procCount = 0;
        /** 解出来的原生库个数（E 段）。 */
        public int libCount = 0;
        /** App 请求过但沙箱里没有的 so，顿号分隔（E 段）。 */
        public String missingSo = "";
        /** 引擎：Unity / Unreal / Flutter / React Native / Cocos，空表示原生或纯 Java（H 段）。 */
        public String engine = "";
        /** 本次导入是不是「降级覆盖」：装的版本比原来的低，旧数据可能读不回来。只在导入结果里用，不写盘。 */
        public boolean downgrade = false;
        public int oldCode = 0;

        /** 0–100 的兼容性自评：扣分项全部可在界面上解释，不做玄学。 */
        public int score() {
            int v = 100;
            if (nativeLib) v -= 35;
            if (multiProc) v -= 25;
            if (heavyEngine()) v -= 25;
            if (targetSdk > 30) v -= 10;
            if (lastError != null && !lastError.isEmpty()) v -= 20;
            return Math.max(0, v);
        }

        /** 自带渲染循环的重型引擎：单进程沙箱里基本起不来，别让人白试半小时。 */
        public boolean heavyEngine() {
            return "Unity".equals(engine) || "Unreal".equals(engine);
        }

        public String scoreWord() {
            int v = score();
            if (v >= 85) return I18n.t("应该能跑");
            if (v >= 60) return I18n.t("可能不稳");
            if (v >= 35) return I18n.t("风险较高");
            return I18n.t("大概率跑不起来");
        }

        public String why() {
            if (heavyEngine()) {
                return I18n.t("这是 ") + engine + I18n.t(" 引擎做的应用：自带渲染与线程循环，沙箱里通常只出黑屏或直接退出");
            }
            if (nativeLib) return I18n.t("带原生库：会自动解压并预装基础库，它自己的 so 仍需它自己按沙箱路径加载");
            if (multiProc) {
                return I18n.t("需要多进程（")
                        + (procCount > 0 ? procCount + I18n.t(" 个分进程组件") : I18n.t("分进程组件"))
                        + I18n.t("），单进程沙箱跑不了它的分进程");
            }
            if (targetSdk > 30) return "targetSdk " + targetSdk + I18n.t("，高版本限制多，可能起不来");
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
        purgeTrash(c);
        List<App> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            App a = read(c, d);
            if (a != null) out.add(a);
        }
        // 置顶 → 最近运行（没用过的排后面）→ 名字，找常用的不用翻
        java.util.Collections.sort(out, (x, y) -> {
            if (x.pinned != y.pinned) return x.pinned ? -1 : 1;
            if (x.lastRunAt != y.lastRunAt) return x.lastRunAt > y.lastRunAt ? -1 : 1;
            return x.label.compareToIgnoreCase(y.label);
        });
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

    /** meta 先写 .tmp 再 rename：中途被杀不会留下半截 JSON 把整个列表读空。 */
    private static void writeMeta(File d, org.json.JSONObject o) {
        try {
            File tmp = new File(d, "meta.json.tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(o.toString().getBytes("UTF-8"));
                out.flush();
            }
            File dst = new File(d, "meta.json");
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst)) {
                try (InputStream in = new java.io.FileInputStream(tmp);
                     OutputStream out = new FileOutputStream(dst)) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
                tmp.delete();
            }
        } catch (Throwable ignored) {}
    }

    /** 5.6.87：改显示名。写进 meta 的 label，重进列表/诊断/分享都跟着变；
     *  再次导入 APK 时 read() 优先用 meta 里的 label，所以名字不会被覆盖回去。 */
    public static void setLabel(Context c, String pkg, String name) {
        if (c == null || pkg == null || pkg.isEmpty()) return;
        String v = name == null ? "" : name.trim();
        if (v.length() > 40) v = v.substring(0, 40);
        putField(c, pkg, "label", v);
    }

    /** 置顶 / 取消置顶。 */
    public static void setPinned(Context c, String pkg, boolean pinned) {
        putField(c, pkg, "pinned", pinned);
    }

    public static void setLaunchReport(Context c, String pkg, String text) {
        putField(c, pkg, "launchReport", text == null ? "" : text);
    }

    /** 记下这个应用停在哪个页面，下次能「从上次页面继续」。 */
    public static void setLastCls(Context c, String pkg, String cls) {
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            if (cls != null && cls.equals(o.optString("lastCls", ""))) return;
            o.put("lastCls", cls == null ? "" : cls);
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    public static void setSoReport(Context c, String pkg, String text) {
        putField(c, pkg, "soReport", text == null ? "" : text);
    }

    /** 这个包解出来多少个原生库（E 段，详情页显示用）。 */
    public static void setLibStat(Context c, String pkg, int count) {
        putField(c, pkg, "libCount", count);
    }

    /**
     * App 请求过、但沙箱里没有的原生库（E 段）。
     * 这是「装得进去、点开就崩」最常见的原因：dlopen failed，库名对不上。
     * 有了这份清单，用户能直接看到缺的是哪个 so，而不用去猜。
     */
    public static void setMissingSo(Context c, String pkg, String list) {
        if (list == null || list.isEmpty()) return;
        try {
            String old = "";
            App a = get(c, pkg);
            if (a != null) old = a.missingSo == null ? "" : a.missingSo;
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
            for (String s : (old + "、" + list).split("、")) {
                String t = s.trim();
                if (!t.isEmpty()) set.add(t);
            }
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (String s : set) {
                if (n++ >= 20) break;
                if (sb.length() > 0) sb.append("、");
                sb.append(s);
            }
            putField(c, pkg, "missingSo", sb.toString());
        } catch (Throwable ignored) {}
    }

    /** 隐私模式（176）：最近任务的缩略图不留内容，也禁止截屏。 */
    public static void setSecure(Context c, String pkg, boolean on) {
        putField(c, pkg, "secure", on);
    }

    /** 快速判断（沙箱页每次创建都要问一次，别每次都解析整份 meta）。 */
    public static boolean isSecure(Context c, String pkg) {
        try {
            File meta = new File(dirOf(c, pkg), "meta.json");
            if (!meta.exists()) return false;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            return o.optBoolean("secure");
        } catch (Throwable t) {
            return false;
        }
    }

    /** 记录一次启动耗时（198）：冷启动还是热启动分开记。 */
    public static void recordStart(Context c, String pkg, long ms, boolean cold) {
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            o.put("startMs", ms);
            o.put("startCold", cold);
            o.put("startCount", o.optInt("startCount") + 1);
            o.put("frameMs", 0);
            // 5.6.92：留最近 8 次耗时，详情里能看出「越来越慢」还是「装完第一次慢」
            String[] old = o.optString("starts", "").split(",");
            StringBuilder sb = new StringBuilder(ms + (cold ? "c" : "h"));
            int keep = 0;
            for (String x : old) {
                if (x.isEmpty()) continue;
                if (keep >= 7) break;
                sb.append(',').append(x);
                keep++;
            }
            o.put("starts", sb.toString());
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    /** 首帧时间：从开始装环境到页面第一次 resume。 */
    public static void recordFrame(Context c, String pkg, long ms) {
        putField(c, pkg, "frameMs", ms);
    }

    /** 冻结（165）：数据留着，只释放加载器与句柄；点开就解冻。 */
    public static void setFrozen(Context c, String pkg, boolean frozen) {
        putField(c, pkg, "frozen", frozen);
    }

    /** 自动休眠开关（202）：默认开，30 天没用过的在列表上标「已休眠」。 */
    public static boolean autoSleep(Context c) {
        try { return c.getSharedPreferences("ik_sandbox_ui", 0).getBoolean("autosleep", true); }
        catch (Throwable t) { return true; }
    }

    public static void setAutoSleep(Context c, boolean on) {
        try { c.getSharedPreferences("ik_sandbox_ui", 0).edit().putBoolean("autosleep", on).apply(); }
        catch (Throwable ignored) {}
    }

    /** 是否算「已休眠」：30 天没用且自动休眠开着。 */
    public static boolean dormant(Context c, App a) {
        return a != null && autoSleep(c) && a.idleDays >= 30;
    }

    /** 无痕开关（174）。 */
    public static void setIncognito(Context c, String pkg, boolean on) {
        putField(c, pkg, "incognito", on);
    }

    /** 退出时的 fd / 线程快照，并按「连续上涨」计泄漏可疑度（216 / 217）。 */
    public static void recordWatch(Context c, String pkg, String snap, int fd, int threads) {
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            int last = o.optInt("fdLast", 0);
            int grow = o.optInt("fdGrow", 0);
            // 涨 8 个 fd 以上才计数：正常应用上下浮动几个是缓存池，不算泄漏
            if (last > 0 && fd > last + 8) grow++;
            else if (last > 0) grow = 0;
            o.put("watch", snap == null ? "" : snap);
            o.put("fdLast", fd > 0 ? fd : last);
            o.put("threadLast", threads > 0 ? threads : o.optInt("threadLast"));
            o.put("fdGrow", grow);
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    /** 往这个包的备注里追加一句（同一句不重复写）。 */
    public static void appendNote(Context c, String pkg, String note) {
        if (note == null || note.isEmpty()) return;
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            String old = o.optString("lastError", "");
            if (old.contains(note)) return;
            o.put("lastError", note);
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    /**
     * 请求回传流水（D 段）：沙箱里点「选图片 / 拍照 / 登录回跳 / 应用内二级页」都要靠 requestCode 回传，
     * 这条链路断了表现就是「点了没反应」「回来还是已取消」。日志落在沙箱根目录 asks.log，只留最近 40 行。
     */
    public static void appendAsk(Context c, String line) {
        if (c == null || line == null || line.isEmpty()) return;
        try {
            File f = new File(root(c), "asks.log");
            java.util.ArrayList<String> keep = new java.util.ArrayList<>();
            if (f.exists()) {
                try (java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
                    String s;
                    while ((s = r.readLine()) != null) if (!s.trim().isEmpty()) keep.add(s);
                }
            }
            keep.add(line);
            while (keep.size() > 40) keep.remove(0);
            StringBuilder sb = new StringBuilder();
            for (String s : keep) sb.append(s).append('\n');
            try (java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                out.write(sb.toString().getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {}
    }

    /** 读回传流水（最近 40 条，旧→新）。 */
    public static java.util.List<String> asks(Context c) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        try {
            File f = new File(root(c), "asks.log");
            if (!f.exists()) return out;
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
                String s;
                while ((s = r.readLine()) != null) if (!s.trim().isEmpty()) out.add(s);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 清掉回传流水。 */
    public static void clearAsks(Context c) {
        try { new File(root(c), "asks.log").delete(); } catch (Throwable ignored) {}
    }

    /**
     * 崩溃归档（204）：每次崩溃写 crashes/<时间>.txt，只留最近 5 份。
     * 以前只保留「最后一条错误」，同一个应用崩第二次就把第一次的现场盖掉了。
     */
    public static void recordCrash(Context c, String pkg, String text) {
        if (c == null || pkg == null || pkg.isEmpty()) return;
        String body = text == null ? "" : text;
        setLastError(c, pkg, body);
        try {
            File dir = new File(dirOf(c, pkg), "crashes");
            if (!dir.exists()) dir.mkdirs();
            String name = new java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.US)
                    .format(new java.util.Date()) + ".txt";
            String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date());
            try (OutputStream out = new FileOutputStream(new File(dir, name))) {
                out.write((stamp + "\n" + body + "\n").getBytes("UTF-8"));
            }
            File[] fs = dir.listFiles();
            if (fs != null && fs.length > 5) {
                java.util.Arrays.sort(fs, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
                for (int i = 0; i < fs.length - 5; i++) fs[i].delete();
            }
            String brief = body.length() > 120 ? body.substring(0, 120) : body;
            putField(c, pkg, "lastCrashBrief", brief);
        } catch (Throwable ignored) {}
    }

    /** 归档了几份崩溃日志。 */
    public static int crashFiles(Context c, String pkg) {
        File[] fs = new File(dirOf(c, pkg), "crashes").listFiles();
        return fs == null ? 0 : fs.length;
    }

    /**
     * 启动前清残留（185）：应用上次被系统杀掉时，data 里常留 .tmp / .lock，
     * 再打开就自锁在「加载中」。这一步只清这些残留，不碰 files / databases。
     */
    public static long cleanStale(Context c, String pkg) {
        File data = new File(dirOf(c, pkg), "data");
        long[] acc = new long[]{0, 0};
        cleanStaleIn(data, acc, 0);
        return acc[0];
    }

    /** 一次清掉所有沙箱应用的残留锁/临时文件，返回 {释放字节, 文件个数}。 */
    public static long[] cleanStaleAll(Context c) {
        long bytes = 0, files = 0;
        for (App a : list(c)) {
            long[] r = cleanStale2(c, a.pkg);
            bytes += r[0];
            files += r[1];
        }
        return new long[]{bytes, files};
    }

    private static long[] cleanStale2(Context c, String pkg) {
        File data = new File(dirOf(c, pkg), "data");
        long[] acc = new long[]{0, 0};
        cleanStaleIn(data, acc, 0);
        return acc;
    }

    private static void cleanStaleIn(File dir, long[] acc, int depth) {
        if (dir == null || depth > 3) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                // dex 产物目录只清里面的 .tmp；缓存与 webview 交给无痕／清缓存
                cleanStaleIn(f, acc, depth + 1);
                continue;
            }
            String n = f.getName().toLowerCase(java.util.Locale.US);
            boolean stale = n.endsWith(".lock") || n.endsWith(".lck") || n.endsWith(".tmp")
                    || n.endsWith(".lock~") || n.startsWith("tmp_");
            if (stale) {
                long len = f.length();
                if (f.delete()) acc[0] += len;
            }
        }
    }

    /**
     * 无痕清空（174 / 175）：cache、code_cache、WebView 数据、外部缓存全删；
     * files / databases（登录态、存档）按用户选择保留——文档里也是这个口径。
     */
    public static long incognitoWipe(Context c, String pkg) {
        File data = new File(dirOf(c, pkg), "data");
        long freed = 0;
        String[] dirs = {"cache", "code_cache", "app_webview", "app_textures",
                "external_cache", "app_webview_tmp", "tmp"};
        for (String d : dirs) {
            File f = new File(data, d);
            if (f.exists()) {
                freed += sizeOf(f);
                deleteChildren(f);
            }
        }
        return freed;
    }

    private static void putField(Context c, String pkg, String k, Object v) {
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            o.put(k, v);
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    /** 记一次运行 / 一次崩溃，用于列表排序和"这个包崩过几次"。 */
    public static void markRun(Context c, String pkg) {
        bump(c, pkg, "runCount", "lastRunAt");
        noteEvent(c, pkg, 'S');
    }

    public static void markCrash(Context c, String pkg) {
        bump(c, pkg, "crashCount", "lastRunAt");
        noteEvent(c, pkg, 'C');
    }

    /** 最近 12 次「启动/崩溃」时间点，用来回答「什么时候开始崩的」。 */
    private static void noteEvent(Context c, String pkg, char kind) {
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            JSONObject o = new JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            String[] old = o.optString("events", "").split(",");
            StringBuilder sb = new StringBuilder(System.currentTimeMillis() + String.valueOf(kind));
            int keep = 0;
            for (String x : old) {
                if (x.isEmpty()) continue;
                if (keep >= 11) break;
                sb.append(',').append(x);
                keep++;
            }
            o.put("events", sb.toString());
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    private static void bump(Context c, String pkg, String counter, String stamp) {
        try {
            File d = dirOf(c, pkg);
            File meta = new File(d, "meta.json");
            if (!meta.exists()) return;
            org.json.JSONObject o = new org.json.JSONObject(new String(readAll(new java.io.FileInputStream(meta)), "UTF-8"));
            o.put(counter, o.optInt(counter) + 1);
            if (stamp != null) o.put(stamp, System.currentTimeMillis());
            writeMeta(d, o);
        } catch (Throwable ignored) {}
    }

    private static String sha256Of(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** APK 还在不在、大小对不对：文件被系统清理器删掉是常见事故。 */
    public static String integrity(Context c, String pkg) {
        App a = get(c, pkg);
        if (a == null) return I18n.t("E-VM-011 记录丢失");
        File apk = new File(a.apk);
        if (!apk.exists()) return I18n.t("E-VM-012 APK 文件已丢失，请重新安装");
        if (a.size > 0 && apk.length() != a.size) return I18n.t("E-VM-013 APK 大小变了，文件可能损坏");
        return "";
    }

    /** 删除先挪进回收站，7 天后自动清；用户手滑还能救回来。 */
    public static void trash(Context c, String pkg) {
        try {
            File src = dirOf(c, pkg);
            if (!src.exists()) return;
            File dir = new File(root(c), ".trash");
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, pkg);
            if (dst.exists()) deleteDir(dst);
            if (!src.renameTo(dst)) { deleteDir(src); }
        } catch (Throwable ignored) {}
    }

    /** 回收站里的应用：删掉但还没到期的，按删除时间（目录 mtime）从新到旧。 */
    public static List<App> trashList(Context c) {
        List<App> out = new ArrayList<>();
        try {
            File dir = new File(root(c), ".trash");
            File[] kids = dir.listFiles();
            if (kids == null) return out;
            for (File k : kids) {
                if (!k.isDirectory()) continue;
                App a = read(c, k);
                if (a == null) {
                    // APK 被系统清掉但目录还在，也列出来，至少能让用户看到并彻底删掉
                    a = new App();
                    a.pkg = k.getName();
                    a.label = k.getName();
                }
                a.installedAt = k.lastModified();
                out.add(a);
            }
            java.util.Collections.sort(out, (x, y) -> x.installedAt > y.installedAt ? -1 : 1);
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 从回收站还原一个应用；返回空串表示成功，否则是原因。 */
    public static String restore(Context c, String pkg) {
        try {
            File src = new File(new File(root(c), ".trash"), pkg);
            if (!src.isDirectory()) return I18n.t("回收站里已经没有这个应用了");
            File dst = dirOf(c, pkg);
            if (dst.exists()) deleteDir(dst);
            if (!src.renameTo(dst)) return I18n.t("还原失败：目录被占用，先关掉沙箱里正在运行的应用再试");
            return "";
        } catch (Throwable t) {
            return I18n.t("还原失败：") + (t.getMessage() == null ? t.toString() : t.getMessage());
        }
    }

    /** 彻底删掉回收站里的一个应用。 */
    public static void deleteTrashEntry(Context c, String pkg) {
        try { deleteDir(new File(new File(root(c), ".trash"), pkg)); } catch (Throwable ignored) {}
    }

    /** 彻底清空回收站（不是只清 7 天前的），返回释放的字节数。 */
    public static long purgeTrashAll(Context c) {
        long freed = 0;
        try {
            File dir = new File(root(c), ".trash");
            File[] kids = dir.listFiles();
            if (kids == null) return 0;
            for (File k : kids) {
                freed += sizeOf(k);
                deleteDir(k);
            }
        } catch (Throwable ignored) {
        }
        return freed;
    }

    /** 回收站占用。 */
    public static long trashSize(Context c) {
        try {
            return sizeOf(new File(root(c), ".trash"));
        } catch (Throwable t) {
            return 0;
        }
    }

    public static void purgeTrash(Context c) {
        try {
            File dir = new File(root(c), ".trash");
            File[] kids = dir.listFiles();
            if (kids == null) return;
            long cut = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
            for (File k : kids) if (k.lastModified() < cut) deleteDir(k);
        } catch (Throwable ignored) {}
    }

    /** 给用户一键复制的一段诊断：版本、机型、包信息、上次错误。 */
    public static String diag(Context c, String pkg) {
        StringBuilder sb = new StringBuilder();
        App a = get(c, pkg);
        String ver = "";
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            ver = pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable ignored) {}
        sb.append(I18n.t("IK 版本：")).append(ver).append("\n");
        sb.append("Android：").append(android.os.Build.VERSION.RELEASE)
                .append(" (SDK ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        sb.append(I18n.t("机型：")).append(android.os.Build.MANUFACTURER).append(" ").append(android.os.Build.MODEL).append("\n");
        sb.append("ABI：");
        String[] abis = android.os.Build.SUPPORTED_ABIS;
        if (abis != null) for (String x : abis) sb.append(x).append(' ');
        sb.append("\n");
        if (a == null) { sb.append(I18n.t("应用：已删除\n")); return sb.toString(); }
        sb.append(I18n.t("包名：")).append(a.pkg).append("\n");
        sb.append(I18n.t("版本：")).append(a.ver).append(" (").append(a.code).append(")\n");
        sb.append("targetSdk：").append(a.targetSdk).append("\n");
        sb.append(I18n.t("大小：")).append(a.size).append(I18n.t(" B，沙箱占 ")).append(dataSize(c, pkg)).append(" B\n");
        sb.append(I18n.t("原生库：")).append(a.nativeLib ? I18n.t("有") : I18n.t("无"))
                .append(I18n.t("，多进程：")).append(a.multiProc ? I18n.t("要") : I18n.t("不要")).append("\n");
        sb.append(I18n.t("兼容评分：")).append(a.score()).append(" / 100（").append(a.scoreWord()).append("）\n");
        sb.append(I18n.t("运行 ")).append(a.runCount).append(I18n.t(" 次，崩溃 ")).append(a.crashCount).append(I18n.t(" 次\n"));
        sb.append(I18n.t("上次错误：")).append(a.lastError.isEmpty() ? I18n.t("无") : a.lastError).append("\n");
        sb.append(I18n.t("完整性：")).append(integrity(c, pkg).isEmpty() ? "OK" : integrity(c, pkg)).append("\n");
        sb.append(I18n.t("置顶：")).append(a.pinned ? I18n.t("是") : I18n.t("否")).append("\n");
        sb.append(I18n.t("无痕（退出清缓存）：")).append(a.incognito ? I18n.t("开") : I18n.t("关")).append("\n");
        if (a.lastStartMs > 0) sb.append(launchWord(a)).append("\n");
        if (a.watch != null && !a.watch.isEmpty())
            sb.append(I18n.t("上次退出：")).append(a.watch)
                    .append(a.fdGrow >= 3 ? I18n.t("（fd 连续上涨，疑似泄漏）") : "").append("\n");
        int cf = crashFiles(c, pkg);
        if (cf > 0) sb.append(I18n.t("崩溃归档：")).append(cf).append(I18n.t(" 份（最多留 5 份）")).append("\n");
        if (a.lastCls != null && !a.lastCls.isEmpty() && !a.lastCls.equals(a.launch))
            sb.append(I18n.t("上次页面：")).append(shortName(a.lastCls)).append("\n");
        if (a.launchReport != null && !a.launchReport.isEmpty()) sb.append(I18n.t("上次启动：")).append(a.launchReport).append("\n");
        if (a.soReport != null && !a.soReport.isEmpty()) sb.append(I18n.t("原生库：")).append(a.soReport).append("\n");
        try {
            File logs = new File(dirOf(c, pkg), "logs");
            File[] ls = logs.listFiles();
            if (ls != null && ls.length > 0) {
                File last = ls[0];
                for (File f : ls) if (f.lastModified() > last.lastModified()) last = f;
                String txt = new String(readAll(new java.io.FileInputStream(last)), "UTF-8");
                if (txt.length() > 2000) txt = txt.substring(txt.length() - 2000);
                sb.append(I18n.t("---- 最近日志 ----\n")).append(txt);
            }
        } catch (Throwable ignored) {}
        return sb.toString();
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
                a.minSdk = o.optInt("minSdk");
                a.launch = o.optString("launch", "");
                a.nativeLib = o.optBoolean("nativeLib");
                a.multiProc = o.optBoolean("multiProc");
                a.engine = o.optString("engine", "");
                a.libCount = o.optInt("libCount", 0);
                a.missingSo = o.optString("missingSo", "");
                a.procCount = o.optInt("procCount", 0);
                a.lastError = o.optString("lastError", "");
                a.sha256 = o.optString("sha256", "");
                a.installedAt = o.optLong("installedAt");
                a.lastRunAt = o.optLong("lastRunAt");
                a.runCount = o.optInt("runCount");
                a.crashCount = o.optInt("crashCount");
                a.pinned = o.optBoolean("pinned");
                a.launchReport = o.optString("launchReport", "");
                a.soReport = o.optString("soReport", "");
                a.lastCls = o.optString("lastCls", "");
                a.incognito = o.optBoolean("incognito");
                a.watch = o.optString("watch", "");
                a.fdGrow = o.optInt("fdGrow");
                a.lastCrashBrief = o.optString("lastCrashBrief", "");
                a.frozen = o.optBoolean("frozen");
                a.secure = o.optBoolean("secure");
                a.lastStartMs = o.optLong("startMs");
                a.lastCold = o.optBoolean("startCold", true);
                a.lastFrameMs = o.optLong("frameMs");
                a.starts = o.optString("starts", "");
                a.events = o.optString("events", "");
                if (a.lastRunAt > 0)
                    a.idleDays = (int) Math.max(0, (System.currentTimeMillis() - a.lastRunAt) / 86400000L);
            }
            File icon = new File(d, "icon.png");
            if (icon.exists()) {
                try {
                    a.icon = android.graphics.BitmapFactory.decodeFile(icon.getAbsolutePath());
                } catch (Throwable ignored) {}
            }
            if (a.label == null || a.label.isEmpty()) a.label = a.pkg;
            // 5.6.70：老版本装进来的包没有 icon.png（那会儿解析失败就没写），这里补一张并存回去
            if (a.icon == null) {
                a.icon = placeholder(a.label);
                try (OutputStream o = new FileOutputStream(icon)) {
                    a.icon.compress(Bitmap.CompressFormat.PNG, 100, o);
                } catch (Throwable ignored) {}
            }
            return a;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 5.6.70：图标兜底。
     * 未安装的 APK 用 PackageManager.loadIcon() 经常拿不到图（自适应图标、分包资源、
     * 某些手机 rom 直接返回默认 icon 或抛异常），以前 a.icon 就是 null，
     * 沙箱列表那一格空着，看着像「装了但没图标」，桌面快捷方式也可能没图。
     * 这里统一生成一张首字色块，保证任何情况下都有东西可画。
     */
    public static Bitmap placeholder(String label) {
        int size = 96;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        int[] pal = {0xFF4C6FFF, 0xFF8B5CF6, 0xFF12B886, 0xFFE8590C,
                0xFFE03131, 0xFF0CA678, 0xFF7048E8, 0xFF1C7ED6};
        String s = label == null ? "" : label.trim();
        p.setColor(pal[Math.abs((s.isEmpty() ? "?" : s).hashCode()) % pal.length]);
        cv.drawRoundRect(0, 0, size, size, size * 0.3f, size * 0.3f, p);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(size * 0.5f);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        String ch = s.isEmpty() ? "?" : s.substring(0, 1).toUpperCase(java.util.Locale.US);
        android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(ch, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, p);
        return bmp;
    }

    /** 从系统文件选择器拿到的 APK 导入沙箱，返回解析结果。 */
    public static App importApk(Context c, Uri uri) throws Exception {
        String name = displayName(c, uri);
        if (name != null) {
            String low = name.toLowerCase();
            if (low.endsWith(".apks") || low.endsWith(".xapk") || low.endsWith(".apkm")
                    || low.endsWith(".zip")) {
                throw new Exception(I18n.t("这是分卷/打包格式（") + name + I18n.t("），沙箱只吃单个 .apk。\n")
                        + I18n.t("先把里面的 base.apk 解出来再选它。"));
            }
        }
        long envSize = sizeOfUri(c, uri);
        long free = freeBytes(c.getCacheDir());
        if (envSize > 0 && free > 0 && free < envSize + envSize / 4 + 100L * 1048576L) {
            throw new Exception(I18n.t("空间不够：这个包 ") + String.format("%.1f MB", envSize / 1048576f)
                    + I18n.t("，本机只剩 ") + String.format("%.1f MB", free / 1048576f) + "。\n"
                    + I18n.t("先「更多 → 清沙箱缓存」或删几个用不上的沙箱应用再来。"));
        }
        File tmp = new File(c.getCacheDir(), "sandbox_import.apk");
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new Exception(I18n.t("读不到安装包"));
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return finishImport(c, tmp);
    }

    private static long sizeOfUri(Context c, Uri uri) {
        android.database.Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.SIZE}, null, null, null);
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) return cur.getLong(0);
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        try {
            android.content.res.AssetFileDescriptor fd = c.getContentResolver().openAssetFileDescriptor(uri, "r");
            if (fd != null) {
                long len = fd.getLength();
                fd.close();
                return len < 0 ? 0 : len;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static long freeBytes(File dir) {
        try {
            return dir.getUsableSpace();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String displayName(Context c, Uri uri) {
        android.database.Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return null;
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
        if (parsed == null) { tmp.delete(); throw new Exception(I18n.t("不是有效 APK，或解析失败")); }

        File d = dirOf(c, parsed.pkg);
        App old = d.exists() ? get(c, parsed.pkg) : null;
        // 以前直接 deleteDir(d)：同一个包再导入一次，它的 files / 数据库 / 缓存全没了。
        // 现在只换 apk 和 meta，其余目录原样留着——同包重装等于「覆盖安装，存档保留」。
        d.mkdirs();
        File dest = new File(d, "app.apk");
        if (dest.exists()) dest.delete();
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
        o.put("minSdk", parsed.minSdk);
        o.put("launch", parsed.launch);
        o.put("nativeLib", parsed.nativeLib);
        o.put("multiProc", parsed.multiProc);
        o.put("engine", parsed.engine == null ? "" : parsed.engine);
        o.put("libCount", parsed.libCount);
        o.put("missingSo", parsed.missingSo == null ? "" : parsed.missingSo);
        o.put("procCount", parsed.procCount);
        // 降级覆盖：装的版本比原来低，旧数据（数据库/存档）可能读不回来。只在这次导入结果里提示，不写盘。
        parsed.oldCode = old == null ? 0 : old.code;
        parsed.downgrade = old != null && parsed.code > 0 && old.code > 0 && parsed.code < old.code;
        parsed.sha256 = sha256Of(dest);
        parsed.installedAt = System.currentTimeMillis();
        o.put("sha256", parsed.sha256);
        // 覆盖导入时保留首次安装时间与运行统计，别把「装过几次、崩过几次」抹掉
        parsed.installedAt = old != null && old.installedAt > 0
                ? old.installedAt : parsed.installedAt;
        o.put("installedAt", parsed.installedAt);
        o.put("runCount", old == null ? 0 : old.runCount);
        o.put("crashCount", old == null ? 0 : old.crashCount);
        o.put("lastRunAt", old == null ? 0 : old.lastRunAt);
        o.put("pinned", old != null && old.pinned);
        o.put("lastError", old == null ? "" : old.lastError);
        o.put("score", parsed.score());
        writeMeta(d, o);
        // 旧版的 dex 产物对应旧 apk，留着会让新版本跑在旧代码上
        deleteChildren(new File(d, "dex"));
        return parsed;
    }

    public static App parse(Context c, String path) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(path,
                    PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                            | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS);
            if (pi == null || pi.applicationInfo == null) return null;
            ApplicationInfo ai = pi.applicationInfo;
            ai.sourceDir = path;
            ai.publicSourceDir = path;

            App a = new App();
            a.pkg = pi.packageName;
            a.ver = pi.versionName == null ? "" : pi.versionName;
            a.code = pi.versionCode;
            a.targetSdk = ai.targetSdkVersion;
            try { a.minSdk = ai.minSdkVersion; } catch (Throwable ignored) {}
            try {
                CharSequence lb = ai.loadLabel(pm);
                a.label = lb == null ? pi.packageName : lb.toString();
            } catch (Throwable t) {
                a.label = pi.packageName;
            }
            try {
                a.icon = toBitmap(ai.loadIcon(pm));
            } catch (Throwable ignored) {}
            if (a.icon == null) a.icon = placeholder(a.label);

            if (pi.services != null) {
                for (ServiceInfo s : pi.services) {
                    if (s.processName != null && s.processName.contains(":")) {
                        a.multiProc = true; a.procCount++;
                    }
                }
            }
            // 5.6.45：分进程不只出现在 Service 上，推送/拉起/独立 UI 常常挂在 Activity / Receiver /
            // Provider 的 android:process 上，只数 Service 会把「明明有多进程却提示能跑」漏过去。
            try {
                if (pi.activities != null) for (android.content.pm.ActivityInfo x : pi.activities) {
                    if (x.processName != null && x.processName.contains(":")) { a.multiProc = true; a.procCount++; }
                }
                if (pi.receivers != null) for (android.content.pm.ActivityInfo x : pi.receivers) {
                    if (x.processName != null && x.processName.contains(":")) { a.multiProc = true; a.procCount++; }
                }
                if (pi.providers != null) for (android.content.pm.ProviderInfo x : pi.providers) {
                    if (x.processName != null && x.processName.contains(":")) { a.multiProc = true; a.procCount++; }
                }
            } catch (Throwable ignored) {}
            a.nativeLib = hasSo(path);
            a.engine = engineOf(path);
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

    /**
     * H 段：按 APK 里的标志性文件认出引擎。用户最常问的就是「为什么这个游戏装进来点开就黑屏」——
     * Unity / Unreal 这类自带渲染线程与 GL 上下文的，在单进程沙箱里基本只有黑屏一条路，
     * 先认出来直接告诉他，比让他反复试半小时强。
     */
    public static String engineOf(String path) {
        boolean unity = false, unreal = false, flutter = false, rn = false, cocos = false, hermes = false, bundle = false;
        try (ZipFile z = new ZipFile(path)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("lib/")) {
                    String f = n.substring(n.lastIndexOf('/') + 1);
                    if (f.equals("libunity.so") || f.equals("libil2cpp.so") || f.equals("libmonobdwgc-2.0.so")) unity = true;
                    else if (f.startsWith("libUE4") || f.startsWith("libUnreal")) unreal = true;
                    else if (f.equals("libflutter.so")) flutter = true;
                    else if (f.equals("libhermes.so") || f.equals("libhermes-executor.so")
                            || f.equals("libreactnativejni.so")) { rn = true; hermes = true; }
                    else if (f.equals("libcocos2djs.so") || f.equals("libcocos2d.so")
                            || f.equals("libcocos.so")) cocos = true;
                } else if (n.equals("assets/index.android.bundle")) {
                    bundle = true;
                }
            }
        } catch (Throwable ignored) {}
        if (unreal) return "Unreal";
        if (unity) return "Unity";
        if (flutter) return "Flutter";
        if (rn || (bundle && hermes)) return "React Native";
        if (bundle) return "React Native";
        if (cocos) return "Cocos";
        return "";
    }

    /** 设备支持的 OpenGL ES 版本，形如 3.2（H 段）。 */
    public static String glWord(Context c) {
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                android.content.pm.ConfigurationInfo ci = am.getDeviceConfigurationInfo();
                if (ci != null && ci.reqGlEsVersion > 0) {
                    int v = ci.reqGlEsVersion;
                    return ((v >> 16) & 0xffff) + "." + ((v >> 12) & 0xf);
                }
            }
        } catch (Throwable ignored) {}
        return "?";
    }

    /** 引擎的中文说明，给详情页与启动前提示用。 */
    public static String engineWord(String engine) {
        if (engine == null || engine.isEmpty()) return I18n.t("原生或纯 Java（最好跑的一类）");
        if ("Unity".equals(engine)) return I18n.t("Unity 游戏引擎（自带渲染线程，沙箱里通常黑屏）");
        if ("Unreal".equals(engine)) return I18n.t("Unreal 引擎（对 GL/多线程要求高，沙箱里基本起不来）");
        if ("Flutter".equals(engine)) return I18n.t("Flutter（自带 Skia 渲染，多数能跑，个别版本白屏）");
        if ("React Native".equals(engine)) return I18n.t("React Native（JS 引擎 + 原生桥，界面类通常能跑）");
        if ("Cocos".equals(engine)) return I18n.t("Cocos 引擎（2D 小游戏居多，多数能跑）");
        return engine;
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
    /** 应用信息：权限、组件、签名、ABI —— 都是只读 apk 就能拿到的，用来判断「这个包能不能进来」。 */
    /** 毫秒差变「3 天 / 2 小时」；没有时返回空串，别在界面上写一串 0。 */
    static String days96(long ms) {
        if (ms < 0) return "";
        long min = ms / 60000L;
        if (min < 1) return I18n.t("刚刚");
        if (min < 60) return min + I18n.t(" 分钟前");
        long h = min / 60;
        if (h < 24) return h + I18n.t(" 小时前");
        return (h / 24) + I18n.t(" 天前");
    }

    public static String info(Context c, String pkg) {
        StringBuilder sb = new StringBuilder();
        App a = get(c, pkg);
        if (a == null) return I18n.t("E-VM-011 记录丢失");
        File apk = new File(dirOf(c, pkg), "app.apk");
        sb.append(I18n.t("名称　")).append(a.label).append("\n")
          .append(I18n.t("包名　")).append(a.pkg).append("\n")
          .append(I18n.t("版本　")).append(a.ver.isEmpty() ? "?" : a.ver)
          .append("（").append(a.code).append("）\n")
          .append("targetSdk ").append(a.targetSdk).append(" · minSdk ")
          .append(a.minSdk > 0 ? a.minSdk : "?").append("\n")
          .append(I18n.t("大小　")).append(String.format("%.1f MB", a.size / 1048576f)).append("\n");
        // 5.6.94：装进来多久、上次什么时候真的点过——判断「要不要清」比看安装包大小有用
        java.text.SimpleDateFormat f94 = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
        sb.append(I18n.t("装入　")).append(a.installedAt > 0 ? f94.format(new java.util.Date(a.installedAt)) : "?")
          .append(a.installedAt > 0 ? "（" + days96(System.currentTimeMillis() - a.installedAt) + "）" : "")
          .append("\n")
          .append(I18n.t("上次打开　")).append(a.lastRunAt > 0 ? f94.format(new java.util.Date(a.lastRunAt))
                  + "（" + days96(System.currentTimeMillis() - a.lastRunAt) + "）" : I18n.t("还没打开过"))
          .append(I18n.t(" · 打开 ")).append(a.runCount).append(I18n.t(" 次"))
          .append(a.crashCount > 0 ? I18n.t(" · 崩 ") + a.crashCount + I18n.t(" 次") : "")
          .append("\n\n");
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(),
                    PackageManager.GET_PERMISSIONS | PackageManager.GET_ACTIVITIES
                            | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS
                            | PackageManager.GET_SIGNATURES);
            if (pi != null) {
                String[] perms = pi.requestedPermissions;
                sb.append(I18n.t("【权限】")).append(perms == null ? 0 : perms.length).append(I18n.t(" 个\n"));
                if (perms != null) {
                    for (int i = 0; i < perms.length && i < 20; i++) {
                        sb.append("· ").append(perms[i].replace("android.permission.", "")).append("\n");
                    }
                    if (perms.length > 20) sb.append(I18n.t("…还有 ")).append(perms.length - 20).append(I18n.t(" 个\n"));
                }
                sb.append(I18n.t("\n【组件】\n"));
                sb.append("Activity ").append(pi.activities == null ? 0 : pi.activities.length)
                  .append(" · Service ").append(pi.services == null ? 0 : pi.services.length)
                  .append(" · Receiver ").append(pi.receivers == null ? 0 : pi.receivers.length).append("\n");
                if (pi.activities != null) {
                    for (int i = 0; i < pi.activities.length && i < 8; i++) {
                        sb.append("· ").append(shortName(pi.activities[i].name)).append("\n");
                    }
                    if (pi.activities.length > 8) sb.append(I18n.t("…还有 ")).append(pi.activities.length - 8).append(I18n.t(" 个\n"));
                }
                if (pi.signatures != null && pi.signatures.length > 0) {
                    try {
                        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                        byte[] d = md.digest(pi.signatures[0].toByteArray());
                        StringBuilder hex = new StringBuilder();
                        for (byte x : d) hex.append(String.format("%02x", x));
                        sb.append(I18n.t("\n【签名 SHA-256】\n")).append(hex).append("\n");
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            sb.append(I18n.t("读包信息失败：")).append(deepMsg(t)).append("\n");
        }
        // ABI：扫 zip 里的 lib/<abi>/
        java.util.TreeSet<String> abis = new java.util.TreeSet<>();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("lib/") && n.endsWith(".so")) {
                    String[] seg = n.split("/");
                    if (seg.length > 2) abis.add(seg[1]);
                }
            }
        } catch (Throwable ignored) {}
        sb.append("\n【ABI】").append(abis.isEmpty() ? I18n.t("没有原生库（纯 Java，最容易跑）") : android.text.TextUtils.join(" / ", abis)).append("\n");
        sb.append(I18n.t("本机 ")).append(android.os.Build.SUPPORTED_ABIS.length > 0 ? android.os.Build.SUPPORTED_ABIS[0] : "?").append("\n");
        int[] dex = dexStats(apk);
        sb.append("\n【DEX】").append(dex[1]).append(I18n.t(" 个文件 · 方法数 ")).append(dex[0]).append("\n");
        // E 段：原生库。缺库是「装得进去、点开就崩」最常见的解释，清单直接列出来
        if (a.libCount > 0 || (a.missingSo != null && !a.missingSo.isEmpty())) {
            sb.append(I18n.t("\n【原生库】")).append(a.libCount).append(I18n.t(" 个"))
              .append(a.soReport != null && !a.soReport.isEmpty() ? " · " + a.soReport : "").append("\n");
            if (a.missingSo != null && !a.missingSo.isEmpty()) {
                sb.append(I18n.t("缺少被请求的库：")).append(a.missingSo).append("\n")
                  .append(I18n.t("（这几只库它运行时要用，沙箱里没有，通常就是它闪退的原因）")).append("\n");
            }
        }
        // H 段：设备图形能力。沙箱页已强制硬件加速，显卡太老时 GL 版本能直接解释黑屏/花屏。
        sb.append(I18n.t("【图形】")).append("OpenGL ES ").append(glWord(c))
          .append(I18n.t(" · 沙箱页已强制硬件加速")).append("\n");
        // H 段：引擎与分进程，这两条最能解释「为什么点开黑屏 / 为什么后台功能不工作」
        sb.append(I18n.t("\n【引擎】")).append(engineWord(a.engine)).append("\n");
        if (a.multiProc) {
            sb.append(I18n.t("【多进程】")).append(a.procCount > 0 ? a.procCount : 1)
              .append(I18n.t(" 个分进程组件：主进程能跑，分进程（推送/拉起/独立界面）不会起来")).append("\n");
        }
        sb.append(I18n.t("\n【沙箱数据】")).append(String.format("%.1f MB", dataSize(c, pkg) / 1048576f))
          .append(I18n.t(" · 缓存 ")).append(String.format("%.1f MB", cacheSize(c, pkg) / 1048576f)).append("\n");
        if (a.incognito) sb.append(I18n.t("【无痕】退出后自动清缓存与 WebView 数据")).append("\n");
        if (a.secure) sb.append(I18n.t("【隐私模式】最近任务不留截图，禁止截屏")).append("\n");
        if (a.lastStartMs > 0) {
            sb.append(launchWord(a)).append("\n");
        }
        String trend = startTrend(a);
        if (!trend.isEmpty()) sb.append(I18n.t("【启动趋势】")).append(trend).append("\n");
        String tl = timelineText(a);
        if (!tl.isEmpty()) sb.append(I18n.t("【活动时间线】")).append("\n").append(tl);
        if (a.watch != null && !a.watch.isEmpty()) sb.append(I18n.t("【上次退出】")).append(a.watch).append("\n");
        int cf = crashFiles(c, pkg);
        if (cf > 0) sb.append(I18n.t("【崩溃归档】")).append(cf).append(I18n.t(" 份")).append("\n");
        // C 段：把「沙箱能做什么、不能做什么」写在详情里，省得一个个试
        sb.append(I18n.t("【沙箱边界】")).append(I18n.t("同一个包只能开一个实例（不能双开）；没有 Google 服务；"
                + "沙箱里起不了独立的 native 进程。")).append("\n")
          .append(I18n.t("它的网页界面（WebView）和 IK 共用同一份网页缓存，登录态可能互相串；要彻底分开请单独装一个。")).append("\n");
        return sb.toString();
    }

    /** 最近几次启动的走势：拿最新两次比，涨跌写清多少毫秒。 */
    public static String startTrend(App a) {
        long[] xs = parseStarts(a.starts);
        if (xs.length < 2) return "";
        long now = xs[0], prev = xs[1];
        long d = now - prev;
        if (Math.abs(d) < 50) return I18n.t("和上次差不多");
        return String.format(java.util.Locale.US, "%.2fs → %.2fs（%s %d ms）", prev / 1000f, now / 1000f,
                d > 0 ? I18n.t("慢了") : I18n.t("快了"), Math.abs(d));
    }

    private static long[] parseStarts(String raw) {
        if (raw == null || raw.isEmpty()) return new long[0];
        String[] ps = raw.split(",");
        java.util.List<Long> out = new java.util.ArrayList<>();
        for (String p : ps) {
            if (p.isEmpty()) continue;
            try {
                out.add(Long.parseLong(p.substring(0, p.length() - 1)));
            } catch (Throwable ignored) {}
        }
        long[] r = new long[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** 「12-27 18:40 启动 / 12-27 18:41 崩溃」的时间线纯文本，新的在前、最多 12 条。 */
    public static String timelineText(App a) {
        if (a.events == null || a.events.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US);
        int n = 0;
        for (String p : a.events.split(",")) {
            if (p.length() < 2) continue;
            char k = p.charAt(p.length() - 1);
            long t;
            try {
                t = Long.parseLong(p.substring(0, p.length() - 1));
            } catch (Throwable e) {
                continue;
            }
            sb.append("· ").append(f.format(new java.util.Date(t)))
              .append(' ').append(k == 'C' ? I18n.t("崩溃") : I18n.t("启动")).append('\n');
            if (++n >= 12) break;
        }
        return sb.toString();
    }

    /** 给界面用：读某个包的 App（不扫全目录）。 */
    public static App peek(Context c, String pkg) {
        for (App a : list(c)) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    /** 「冷启动 1.2s · 首帧 1.8s」这种人话（198）。 */
    private static String launchWord(App a) {
        String w = (a.lastCold ? I18n.t("冷启动 ") : I18n.t("热启动 "))
                + String.format(java.util.Locale.US, "%.1fs", a.lastStartMs / 1000f);
        if (a.lastFrameMs > 0)
            w += I18n.t(" · 首帧 ") + String.format(java.util.Locale.US, "%.1fs", a.lastFrameMs / 1000f);
        return I18n.t("【启动耗时】") + w;
    }

    /** 数 apk 里 classes*.dex 的方法数（dex 头 0x58 处是 method_ids_size），顺带数文件个数。 */
    private static int[] dexStats(File apk) {
        long methods = 0;
        int files = 0;
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.endsWith(".dex") || n.contains("/")) continue;
                files++;
                java.io.InputStream in = z.getInputStream(e);
                byte[] head = new byte[8];
                if (in.read(head) == 8 && head[0] == 'd' && head[1] == 'e' && head[2] == 'x') {
                    java.io.InputStream full = z.getInputStream(e);
                    byte[] buf = new byte[92];
                    int got = 0;
                    while (got < 92) {
                        int r = full.read(buf, got, 92 - got);
                        if (r <= 0) break;
                        got += r;
                    }
                    full.close();
                    if (got == 92) {
                        long v = (buf[0x58] & 0xffL) | ((buf[0x59] & 0xffL) << 8)
                                | ((buf[0x5a] & 0xffL) << 16) | ((buf[0x5b] & 0xffL) << 24);
                        methods += v;
                    }
                }
                in.close();
            }
        } catch (Throwable ignored) {}
        return new int[]{(int) Math.min(methods, Integer.MAX_VALUE), files};
    }

    private static String shortName(String full) {
        if (full == null) return "";
        int i = full.lastIndexOf('.');
        return i > 0 ? full.substring(i + 1) : full;
    }

    private static String deepMsg(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String m = c.getMessage();
        return (m == null || m.isEmpty()) ? c.getClass().getSimpleName() : m;
    }

    /** 把所有沙箱应用的诊断拼成一份文件，出问题一次带走。 */
    public static File exportAllDiag(Context c) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(I18n.t("IK 虚拟机诊断 · ")).append(android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", System.currentTimeMillis())).append("\n");
            sb.append(I18n.t("机型 ")).append(android.os.Build.MANUFACTURER).append(" ").append(android.os.Build.MODEL)
              .append(" · Android ").append(android.os.Build.VERSION.RELEASE)
              .append(" · ABI ").append(android.os.Build.SUPPORTED_ABIS.length > 0 ? android.os.Build.SUPPORTED_ABIS[0] : "?").append("\n");
            sb.append("IK ").append(versionName(c)).append("\n\n");
            for (App a : list(c)) {
                sb.append("========== ").append(a.label).append(" ==========\n");
                sb.append(diag(c, a.pkg)).append("\n\n");
            }
            File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS), I18n.t("IK工具箱"));
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "虚拟机诊断-" + android.text.format.DateFormat.format("MMdd-HHmm", System.currentTimeMillis()) + ".txt");
            FileOutputStream os = new FileOutputStream(out);
            os.write(sb.toString().getBytes("UTF-8"));
            os.close();
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String versionName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 清除应用数据：删 files / 数据库 / cache / dex，apk 与记录留着，等于「清数据重来」。 */
    public static long clearData(Context c, String pkg) {
        File d = dirOf(c, pkg);
        long before = dataSize(c, pkg);
        for (String n : new String[]{"files", "databases", "cache", "code_cache",
                "no_backup", "app_webview", "dex", "tmp"}) {
            deleteChildren(new File(d, n));
        }
        long after = dataSize(c, pkg);
        putField(c, pkg, "lastError", "");
        putField(c, pkg, "crashCount", 0);
        putField(c, pkg, "missingSo", "");
        return Math.max(0, before - after);
    }

    /** 校验所有沙箱 apk 的 sha256，返回损坏的包名列表（对照 meta 里记的 sha256）。 */
    public static java.util.List<String> verifyAll(Context c) {
        java.util.List<String> broken = new java.util.ArrayList<>();
        for (App a : list(c)) {
            File apk = new File(dirOf(c, a.pkg), "app.apk");
            if (!apk.exists()) {
                broken.add(a.label + I18n.t("（apk 丢了）"));
                continue;
            }
            if (a.sha256 == null || a.sha256.isEmpty()) continue;
            String now = sha256Of(apk);
            if (now != null && !now.equalsIgnoreCase(a.sha256)) broken.add(a.label + I18n.t("（文件被改过或没拷完）"));
        }
        return broken;
    }

    /** 可回收的缓存（dex 优化产物 + cache 里的临时文件），不动 apk / files / 数据库。 */
    public static long cacheSize(Context c, String pkg) {
        File d = dirOf(c, pkg);
        return sizeOf(new File(d, "dex")) + sizeOf(new File(d, "cache"));
    }

    public static long clearCache(Context c, String pkg) {
        File d = dirOf(c, pkg);
        long before = cacheSize(c, pkg);
        deleteChildren(new File(d, "cache"));
        deleteChildren(new File(d, "dex"));
        long after = cacheSize(c, pkg);
        return Math.max(0, before - after);
    }

    private static void deleteChildren(File f) {
        File[] kids = f == null ? null : f.listFiles();
        if (kids == null) return;
        for (File k : kids) deleteDir(k);
    }

    /** 导出清单：重装 IK 后照这份 JSON 能知道沙箱里原本装了什么（APK 本身要重新导入）。 */
    public static File exportManifest(Context c) {
        try {
            JSONArray arr = new JSONArray();
            for (App a : list(c)) {
                JSONObject o = new JSONObject();
                o.put("pkg", a.pkg);
                o.put("label", a.label);
                o.put("ver", a.ver);
                o.put("size", a.size);
                o.put("targetSdk", a.targetSdk);
                o.put("minSdk", a.minSdk);
                o.put("score", a.score());
                o.put("crashCount", a.crashCount);
                o.put("lastError", a.lastError == null ? "" : a.lastError);
                o.put("dataSize", dataSize(c, a.pkg));
                o.put("nativeLib", a.nativeLib);
                o.put("engine", a.engine == null ? "" : a.engine);
                o.put("procCount", a.procCount);
                o.put("libCount", a.libCount);
                o.put("missingSo", a.missingSo == null ? "" : a.missingSo);
                o.put("pinned", a.pinned);
                o.put("runCount", a.runCount);
                o.put("installedAt", a.installedAt);
                o.put("lastRunAt", a.lastRunAt);
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("app", I18n.t("IK 虚拟机清单"));
            root.put("exportedAt", System.currentTimeMillis());
            root.put("count", arr.length());
            root.put("items", arr);
            File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS), I18n.t("IK工具箱"));
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "虚拟机清单.json");
            java.io.FileOutputStream os = new java.io.FileOutputStream(out);
            os.write(root.toString(2).getBytes("UTF-8"));
            os.close();
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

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
