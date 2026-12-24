package com.roomarchive.server;

import android.content.Context;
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
    private boolean unlocked = false;
    private long sessionUntil = 0;

    public AdminBridge(Context c) { ctx = c.getApplicationContext(); }

    private String pwd() {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("pwd", DEF_PWD);
    }

    /**
     * 5.5.155：密码不再以明文数字躺在 SharedPreferences 里。
     * 存法改成 PBKDF2（随机 16 字节盐 + 12 万次迭代 + SHA-256，低版本回退 SHA-1），
     * 字段 pwd_h = "迭代次数:盐hex:摘要hex"。root 拿到 prefs 也只是一段哈希。
     * 老用户第一次登录成功时自动迁移，原来的明文 pwd 字段随即删掉。
     */
    private static final int PBKDF2_ITER = 120_000;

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

    @JavascriptInterface
    public String lockState() {
        long until = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong("lockUntil", 0);
        long left = until - System.currentTimeMillis();
        return left > 0 ? String.valueOf((left + 999) / 1000) : "0";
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

    @JavascriptInterface
    public boolean auth(String pwd) {
        String p = pwd == null ? "" : pwd.replaceAll("[^0-9]", "");
        boolean ok = verify(p);
        if (ok) audit("后台登录成功");
        return ok;
    }

    /**
     * 5.5.155：密码校验只走这一个入口。
     * 以前 data(pwd) 自带一条"带对密码就临时放行"的分支，不经过失败计数、也不看 lockUntil，
     * 等于给暴力猜密码开了个不限速的后门；现在两个入口共用同一套计数与锁定。
     */
    private boolean verify(String clean) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (sp.getLong("lockUntil", 0) > System.currentTimeMillis()) return false;
        final String v = clean == null ? "" : clean;
        boolean ok = matches(v);
        if (ok) {
            unlocked = true;
            sessionUntil = System.currentTimeMillis() + sessionLen();
            android.content.SharedPreferences.Editor e = sp.edit().putInt("fail", 0).remove("lockUntil");
            // 老格式（明文数字）登录成功后顺手迁移成哈希，之后明文不再落盘
            if (!hasHash(sp.getAll())) storePwd(e, v);
            e.apply();
        } else {
            int fail = sp.getInt("fail", 0) + 1;
            android.content.SharedPreferences.Editor e = sp.edit().putInt("fail", fail);
            // 失败锁定指数升级：5 次 1 分钟，10 次 5 分钟，15 次 15 分钟
            if (fail >= 5) {
                long lock = fail >= 15 ? 15 * 60000L : (fail >= 10 ? 5 * 60000L : 60000L);
                e.putLong("lockUntil", System.currentTimeMillis() + lock).putInt("fail", 0);
                audit("密码连错，锁定 " + (lock / 60000) + " 分钟");
            } else {
                // 5.5.156：单次输错也留痕，事后能看出是不是有人在试
                audit("密码错误（连续第 " + fail + " 次）");
            }
            DiagLog.mark("本地工具", "auth-fail", "n=" + fail);
            e.apply();
        }
        return ok;
    }

    /** 最近 50 条后台操作，JSON 数组，倒序。 */
    @JavascriptInterface
    public String auditLog() {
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

    @JavascriptInterface
    public String changePwd(String oldP, String newP) {
        if (!sessionOk()) return "未登录";
        String o = oldP == null ? "" : oldP.replaceAll("[^0-9]", "");
        String n = newP == null ? "" : newP.replaceAll("[^0-9]", "");
        if (!matches(o)) return "原密码不对";
        if (n.length() < 6 || n.length() > 12) return "新密码需 6-12 位数字";
        android.content.SharedPreferences.Editor ce = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putInt("fail", 0).remove("lockUntil");
        storePwd(ce, n);
        ce.apply();
        audit("修改后台密码");
        sessionUntil = System.currentTimeMillis() + sessionLen();
        return "ok";
    }

    @JavascriptInterface
    public boolean copy(String text) {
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

    @JavascriptInterface
    public boolean saveNotice(String json) {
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

    @JavascriptInterface
    public String data(String pwd) {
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
