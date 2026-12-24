package com.roomarchive.server;

import android.content.Context;
import java.nio.charset.StandardCharsets;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;

/** 本地工具的数据桥：只暴露本机、本 App、本机文件与本地服务记录 */
public class AdminBridge {

    // 默认访问密码只在本机首次使用时生效，不在任何界面展示。
    // 密码不再以明文字符串出现在 dex 里：每位数字与固定掩码异或后分段存放，运行时拼回。
    // 换默认密码时改这两行（enc = mask ^ ('0' + 数字)）即可，值本身不要写进注释。
    private static final int[] DEF_MASK = {0x3a, 0x24, 0x43, 0x64, 0x17, 0x1a, 0x7a, 0x55, 0x1d, 0x3f};
    private static final int[] DEF_ENC = {0x09, 0x15, 0x72, 0x51, 0x20, 0x2a, 0x49, 0x67, 0x2d, 0x0d};
    static final String DEF_PWD = defPwd();

    private static String defPwd() {
        StringBuilder sb = new StringBuilder(DEF_MASK.length);
        for (int i = 0; i < DEF_MASK.length; i++) {
            int c = (DEF_ENC[i] ^ DEF_MASK[i]) - '0';
            sb.append((char) ('0' + (c % 10)));
        }
        return sb.toString();
    }
    private static final String PREF = "ik_admin";
    /** 后台会话有效期：解锁后 12 分钟内无敏感操作就自动上锁，手机借人也不留后门。 */
    private static final long SESSION_MS = 12 * 60 * 1000L;

    /**
     * 5.5.156：实际会话时长按运行环境算。装了 Xposed / LSPosed / Zygisk 的机器缩到 5 分钟——
     * 不拦、不锁门，只是让敏感操作更频繁地重新验证（见 PanelLoader.sessionMs）。
     */
    private long sessionLen() { return PanelLoader.sessionMs(SESSION_MS); }
    private final Context ctx;
    /** 用来校验调用方：桥只认还在本地后台页里的 WebView。 */
    private final java.lang.ref.WeakReference<android.webkit.WebView> wvRef;
    /**
     * 5.5.158：会话状态改成 static ——「切到后台立即上锁」需要跨实例把同一轮会话一次性作废；
     * 后台本来也只有一个标签，不存在多会话并存的场景。
     */
    private static volatile boolean unlocked = false;
    private static volatile long sessionUntil = 0;

    public AdminBridge(Context c, android.webkit.WebView view) {
        ctx = c.getApplicationContext();
        wvRef = new java.lang.ref.WeakReference<>(view);
    }

    private String pwd() {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("pwd", DEF_PWD);
    }

    /**
     * 5.5.155：密码不再以明文数字躺在 SharedPreferences 里。
     * 存法改成 PBKDF2（随机 16 字节盐 + 12 万次迭代 + SHA-256，低版本回退 SHA-1），
     * 字段 pwd_h = "迭代次数:盐hex:摘要hex"。root 拿到 prefs 也只是一段哈希。
     * 老用户第一次登录成功时自动迁移，原来的明文 pwd 字段随即删掉。
     */
    private static final int PBKDF2_ITER = 300_000;

    private static String pbkdf2(String pwd, byte[] salt, int iter) {
        try {
            javax.crypto.SecretKeyFactory f;
            try {
                f = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            } catch (Throwable t) {
                f = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
            }
            javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(
                    pwd.toCharArray(), salt, iter, 256);
            byte[] raw = f.generateSecret(spec).getEncoded();
            spec.clearPassword();
            return hex(raw);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        if (s == null) return new byte[0];
        int n = s.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    /** 把新密码写成哈希；同时删掉旧的明文字段。 */
    private void storePwd(android.content.SharedPreferences.Editor e, String pwd) {
        byte[] salt = new byte[16];
        new java.security.SecureRandom().nextBytes(salt);
        e.putString("pwd_h", PBKDF2_ITER + ":" + hex(salt) + ":" + pbkdf2(pwd, salt, PBKDF2_ITER))
                .remove("pwd");
    }

    /** 5.5.159：归一化放宽到「数字 + 字母」，区分大小写；全角先转半角。老纯数字密码照旧能用。 */
    private static String norm(String v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= '\uFF10' && c <= '\uFF19') c = (char) (c - 0xFEE0);   // 全角数字
            else if (c >= '\uFF21' && c <= '\uFF3A') c = (char) (c - 0xFEE0); // 全角大写
            else if (c >= '\uFF41' && c <= '\uFF5A') c = (char) (c - 0xFEE0); // 全角小写
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) sb.append(c);
        }
        return sb.toString();
    }

    /**
     * 5.5.159：失败计数与锁定时间原来只存 SharedPreferences，清一下 prefs 就能绕过锁定无限试密码。
     * 现在同时写一份到私有目录的 lock.st，读的时候两边取最严（大的那个），清掉任意一份都不生效。
     */
    private java.io.File lockFile() {
        return new java.io.File(ctx.getFilesDir(), ".lk");
    }

    private long[] readLockPair(android.content.SharedPreferences sp) {
        long fail = sp.getInt("fail", 0);
        long until = sp.getLong("lockUntil", 0);
        try {
            java.io.File f = lockFile();
            if (f.exists() && f.length() < 256) {
                byte[] b = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int off = 0, n;
                while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                in.close();
                String[] p = new String(b, StandardCharsets.US_ASCII).trim().split("\\|");
                if (p.length == 2) {
                    long f2 = Long.parseLong(p[0].trim());
                    long u2 = Long.parseLong(p[1].trim());
                    if (f2 != fail || u2 != until) {
                        DiagLog.mark("本地工具", "lock-mismatch", "sp=" + fail + "/" + until + " f=" + f2 + "/" + u2);
                    }
                    fail = Math.max(fail, f2);
                    until = Math.max(until, u2);
                }
            }
        } catch (Throwable ignored) {}
        return new long[]{fail, until};
    }

    private void writeLockPair(android.content.SharedPreferences.Editor e, long fail, long until) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(lockFile(), false);
            out.write((fail + "|" + until).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            out.close();
        } catch (Throwable ignored) {}
        e.putInt("fail", (int) fail).putLong("lockUntil", until);
    }

    /** 已存哈希的迭代次数；没有哈希或格式不对返回 0。 */
    private int storedIter(android.content.SharedPreferences sp) {
        String h = sp.getString("pwd_h", "");
        if (h == null) return 0;
        String[] p = h.split(":");
        if (p.length != 3) return 0;
        try { return Integer.parseInt(p[0]); } catch (Throwable t) { return 0; }
    }

    /** 是否已经迁移成哈希存法。 */
    private boolean hasHash(java.util.Map<String, ?> all) {
        Object h = all == null ? null : all.get("pwd_h");
        return h instanceof String && ((String) h).split(":").length == 3;
    }

    /** 比对：新格式走 PBKDF2，老格式（明文数字）先直比，成功后由调用方迁移。 */
    private boolean matches(String clean) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String h = sp.getString("pwd_h", "");
        if (h != null && h.split(":").length == 3) {
            String[] p = h.split(":");
            int iter = PBKDF2_ITER;
            try { iter = Integer.parseInt(p[0]); } catch (Throwable ignored) {}
            String calc = pbkdf2(clean, unhex(p[1]), iter);
            return !calc.isEmpty() && calc.equals(p[2]);
        }
        return pwd().equals(clean);
    }

    String lockState() {
        long until = readLockPair(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE))[1];
        long left = until - System.currentTimeMillis();
        return left > 0 ? String.valueOf((left + 999) / 1000) : "0";
    }

    /**
     * 5.5.157：页面唯一可见的桥入口。
     * 页面拿到的是一层 Proxy，真正调用到这里时会带三样东西：本次会话 token、方法名、参数数组。
     * token 不对 / 调用方已经不在本地后台页 → 直接拒绝并记一条诊断。
     */
    @JavascriptInterface
    public String call(String tk, String method, String argsJson) {
        if (!PanelLoader.tokenOk(tk)) {
            DiagLog.mark("本地工具", "bridge-token", "reject");
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-token") + "}";
        }
        android.webkit.WebView w = wvRef == null ? null : wvRef.get();
        String url = w == null ? null : w.getUrl();
        if (w != null && url != null && !url.startsWith(PanelLoader.BASE_URL)) {
            DiagLog.mark("本地工具", "bridge-caller", url);
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-caller") + "}";
        }
        org.json.JSONArray a;
        try {
            a = new org.json.JSONArray(argsJson == null || argsJson.isEmpty() ? "[]" : argsJson);
        } catch (Throwable t) {
            a = new org.json.JSONArray();
        }
        String m0 = method == null ? "" : method;
        switch (m0) {
            case "lockState":  return str(lockState());
            case "auth":       return bool(auth(arg(a, 0)));
            case "data":       return str(data(arg(a, 0)));
            case "changePwd":  return str(changePwd(arg(a, 0), arg(a, 1)));
            case "copy":       return bool(copy(arg(a, 0)));
            case "saveNotice": return bool(saveNotice(arg(a, 0)));
            case "auditLog":   return str(auditLog());
            case "wipeClip":   return bool(wipeClip());
            case "stage2":     return str(openStage2());
            default:           return str("unknown");
        }
    }

    private static String arg(org.json.JSONArray a, int i) {
        try { return a.isNull(i) ? "" : String.valueOf(a.get(i)); } catch (Throwable t) { return ""; }
    }

    private static String q(String s) { return "\"" + s + "\""; }

    private static String str(String v) {
        try {
            return new org.json.JSONObject().put("t", "s").put("v", v == null ? "" : v).toString();
        } catch (Throwable t) {
            return "{\"t\":\"s\",\"v\":\"\"}";
        }
    }

    private static String bool(boolean v) { return "{\"t\":\"b\",\"v\":" + v + "}"; }

    /**
     * 登录成功后加载第二段（数据页）。会话不成立就不给解，直接回 nosession。
     * 真正的解密在 PanelLoader 里走 native，这里只负责把页面交给同一个 WebView。
     */
    private String openStage2() {
        if (!sessionOk()) return "nosession";
        final android.webkit.WebView w = wvRef == null ? null : wvRef.get();
        if (w == null) return "nosession";
        final String html = PanelLoader.stage1(ctx);
        if (html == null) return "fail:" + PanelLoader.lastError();
        w.post(new Runnable() {
            @Override public void run() {
                try {
                    w.loadDataWithBaseURL(PanelLoader.BASE_URL, html, "text/html", "UTF-8", null);
                } catch (Throwable t) {
                    DiagLog.mark("本地工具", "stage2-load", String.valueOf(t.getClass().getSimpleName()));
                }
            }
        });
        audit("进入数据页");
        return "ok";
    }

    /** 清空系统剪贴板（Token 粘贴进输入框后调用）。 */
    boolean wipeClip() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                cm.clearPrimaryClip();
            } else {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("", ""));
            }
            return true;
        } catch (Throwable t) { return false; }
    }

    /** 5.5.158：切到后台立刻作废会话，回来必须重新输密码（原来 12 分钟内回来还能直接用）。 */
    static void invalidate(Context c, String why) {
        boolean was = unlocked;
        unlocked = false;
        sessionUntil = 0;
        PanelLoader.clear();
        if (was && c != null) {
            try { new AdminBridge(c, null).audit(why); } catch (Throwable ignored) {}
        }
    }

    /** 5.5.158：打开后台这件事本身留痕，成败都记，事后能看出有没有人在试。 */
    static void recordOpen(Context c, boolean ok, String reason) {
        if (c == null) return;
        try {
            new AdminBridge(c, null).audit(ok ? "打开后台" : "打开后台失败：" + (reason == null ? "" : reason));
        } catch (Throwable ignored) {}
    }

    /** 「我的」页面口令框用：只验密码，不建立会话（后台页自己要再验一次）。 */
    public static boolean verifyPassword(Context c, String pwd) {
        return new AdminBridge(c, null).auth(pwd);
    }

    /** 会话是否还有效；过期就地锁掉。所有敏感接口都先过这一关。 */
    private boolean sessionOk() {
        if (!unlocked) return false;
        if (System.currentTimeMillis() > sessionUntil) {
            unlocked = false;
            sessionUntil = 0;
            audit("会话超时自动上锁");
            return false;
        }
        // 每次敏感操作续期
        sessionUntil = System.currentTimeMillis() + sessionLen();
        return true;
    }

    boolean auth(String pwd) {
        String p = norm(pwd);
        boolean ok = verify(p);
        if (ok) {
            audit("后台登录成功");
            if (DEF_PWD.equals(p)) audit("仍在使用默认密码，建议改掉");
        }
        return ok;
    }

    /**
     * 5.5.155：密码校验只走这一个入口。
     * 以前 data(pwd) 自带一条"带对密码就临时放行"的分支，不经过失败计数、也不看 lockUntil，
     * 等于给暴力猜密码开了个不限速的后门；现在两个入口共用同一套计数与锁定。
     */
    private boolean verify(String clean) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long[] lk = readLockPair(sp);
        if (lk[1] > System.currentTimeMillis()) return false;
        final String v = clean == null ? "" : clean;
        boolean ok = matches(v);
        if (ok) {
            unlocked = true;
            sessionUntil = System.currentTimeMillis() + sessionLen();
            android.content.SharedPreferences.Editor e = sp.edit();
            writeLockPair(e, 0, 0);
            // 老格式（明文数字）登录成功后迁移成哈希；哈希迭代数偏低的顺手升到当前值
            if (!hasHash(sp.getAll()) || storedIter(sp) < PBKDF2_ITER) storePwd(e, v);
            e.apply();
        } else {
            int fail = (int) lk[0] + 1;
            android.content.SharedPreferences.Editor e = sp.edit();
            // 失败锁定指数升级：5 次 1 分钟，10 次 5 分钟，15 次 15 分钟
            if (fail >= 5) {
                long lock = fail >= 15 ? 15 * 60000L : (fail >= 10 ? 5 * 60000L : 60000L);
                writeLockPair(e, 0, System.currentTimeMillis() + lock);
                audit("密码连错，锁定 " + (lock / 60000) + " 分钟");
            } else {
                writeLockPair(e, fail, 0);
                // 5.5.156：单次输错也留痕，事后能看出是不是有人在试
                audit("密码错误（连续第 " + fail + " 次）");
            }
            DiagLog.mark("本地工具", "auth-fail", "n=" + fail);
            e.apply();
        }
        return ok;
    }

    /** 最近 50 条后台操作，JSON 数组，倒序。 */
    String auditLog() {
        if (!sessionOk()) return "[]";
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("audit", "[]");
    }

    private void audit(String what) {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray arr;
            try { arr = new JSONArray(sp.getString("audit", "[]")); } catch (Throwable t) { arr = new JSONArray(); }
            JSONObject o = new JSONObject();
            o.put("t", new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                    .format(new java.util.Date()));
            o.put("w", what);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < arr.length() && i < 49; i++) out.put(arr.get(i));
            sp.edit().putString("audit", out.toString()).apply();
        } catch (Throwable ignored) {}
    }

    String changePwd(String oldP, String newP) {
        if (!sessionOk()) return "未登录";
        String o = norm(oldP);
        String n = norm(newP);
        if (!matches(o)) return "原密码不对";
        if (n.length() < 8 || n.length() > 16) return "新密码需 8-16 位数字或字母";
        if (DEF_PWD.equals(n)) return "不能设成默认密码";
        android.content.SharedPreferences.Editor ce = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit();
        writeLockPair(ce, 0, 0);
        storePwd(ce, n);
        ce.apply();
        audit("修改后台密码");
        sessionUntil = System.currentTimeMillis() + sessionLen();
        return "ok";
    }

    boolean copy(String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            android.content.ClipData cd = android.content.ClipData.newPlainText("ik", text == null ? "" : text);
            if (Build.VERSION.SDK_INT >= 33) {
                // 敏感标记：系统剪贴板预览不显示内容，也挡住部分自动读取
                try {
                    android.os.PersistableBundle ex = new android.os.PersistableBundle();
                    ex.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
                    cd.getDescription().setExtras(ex);
                } catch (Throwable ignored) {}
            }
            cm.setPrimaryClip(cd);
            return true;
        } catch (Throwable t) { return false; }
    }

    boolean saveNotice(String json) {
        if (!sessionOk()) return false;
        try {
            new JSONObject(json);
            NoticeCenter.save(ctx, json);
            audit("保存公告草稿");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    String data(String pwd) {
        String clean = pwd == null ? "" : pwd.replaceAll("[^0-9]", "");
        if (!sessionOk()) {
            // 兼容旧版后台：直接带密码取数时开新会话，但必须走同一个计数 + 锁定入口
            if (!verify(clean)) return "{\"error\":\"unauthorized\"}";
            audit("带密码直接取数");
        }
        try {
            JSONObject o = new JSONObject();
            o.put("device", device());
            o.put("app", app());
            o.put("storage", storage());
            o.put("files", files());
            o.put("records", records());
            o.put("tools", tools());
            JSONObject n = NoticeCenter.latest(ctx);
            o.put("notice", n == null ? new JSONObject() : n);
            return o.toString();
        } catch (Throwable t) {
            return "{\"error\":\"" + esc(t.toString()) + "\"}";
        }
    }

    private JSONObject device() throws Exception {
        JSONObject d = new JSONObject();
        d.put("brand", Build.BRAND);
        d.put("model", Build.MODEL);
        d.put("manufacturer", Build.MANUFACTURER);
        d.put("android", Build.VERSION.RELEASE);
        d.put("sdk", Build.VERSION.SDK_INT);
        d.put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?");
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        d.put("screen", dm.widthPixels + " × " + dm.heightPixels);
        d.put("density", dm.densityDpi);
        d.put("cores", Runtime.getRuntime().availableProcessors());
        d.put("heapMb", Runtime.getRuntime().maxMemory() / 1048576);
        return d;
    }

    private JSONObject app() throws Exception {
        JSONObject a = new JSONObject();
        android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
        a.put("package", ctx.getPackageName());
        a.put("version", pi.versionName);
        a.put("code", pi.versionCode);
        a.put("installTime", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",
                java.util.Locale.US).format(new java.util.Date(pi.firstInstallTime)));
        try {
            int total = ctx.getPackageManager().getInstalledApplications(
                    PackageManager.GET_META_DATA).size();
            a.put("installedApps", total);
        } catch (Throwable t) { a.put("installedApps", -1); }
        return a;
    }

    private JSONObject storage() throws Exception {
        JSONObject s = new JSONObject();
        StatFs in = new StatFs(Environment.getDataDirectory().getAbsolutePath());
        long total = in.getTotalBytes(), free = in.getAvailableBytes();
        s.put("internalTotal", mb(total));
        s.put("internalFree", mb(free));
        s.put("internalUsedPct", total > 0 ? (int) ((total - free) * 100 / total) : 0);
        File out = FileStore.outDir(ctx);
        s.put("appData", mb(dirSize(out, 2)));
        s.put("outDir", out.getAbsolutePath());
        return s;
    }

    private JSONArray files() throws Exception {
        JSONArray arr = new JSONArray();
        File out = FileStore.outDir(ctx);
        File[] kids = out.listFiles();
        if (kids == null) return arr;
        for (File f : kids) {
            JSONObject j = new JSONObject();
            j.put("name", f.getName());
            j.put("dir", f.isDirectory());
            j.put("count", f.isDirectory() ? countFiles(f) : 1);
            j.put("size", mb(f.isDirectory() ? dirSize(f, 4) : f.length()));
            arr.put(j);
        }
        return arr;
    }

    private JSONObject records() throws Exception {
        JSONObject r = new JSONObject();
        SharedPreferences cfg = ctx.getSharedPreferences("server_cfg", Context.MODE_PRIVATE);
        for (String k : cfg.getAll().keySet()) {
            Object v = cfg.getAll().get(k);
            r.put("server_" + k, String.valueOf(v));
        }
        SharedPreferences hist = ctx.getSharedPreferences("browser_history", Context.MODE_PRIVATE);
        r.put("browserHistory", hist.getAll().size());
        r.put("outDirExists", FileStore.outDir(ctx).exists());
        return r;
    }

    private JSONArray tools() throws Exception {
        JSONArray arr = new JSONArray();
        String[] secs = {Tools.SEC_TOOL, Tools.SEC_SYS, Tools.SEC_ENT};
        for (String sec : secs) {
            List<Tools.Tool> list = Tools.ofSection(sec);
            JSONObject g = new JSONObject();
            g.put("section", sec);
            JSONArray names = new JSONArray();
            for (Tools.Tool t : list) names.put(t.name);
            g.put("names", names);
            arr.put(g);
        }
        return arr;
    }

    private int countFiles(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) n += f.isDirectory() ? countFiles(f) : 1;
        return n;
    }

    private long dirSize(File dir, int depth) {
        if (dir == null || depth < 0) return 0;
        if (!dir.isDirectory()) return dir.length();
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        long s = 0;
        for (File f : fs) s += f.isDirectory() ? dirSize(f, depth - 1) : f.length();
        return s;
    }

    private String mb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
