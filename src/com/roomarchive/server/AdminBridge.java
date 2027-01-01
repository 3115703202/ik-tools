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
    /**
     * 5.5.176：会话的登录起点。以前 sessionOk() 每被调一次就往后续 12 分钟，
     * 而数据页右上角那行「剩余时间」是 5 秒一次调 sessionLeft() 的——等于自己给自己续命，
     * 后台开着不动也永远不过期，12 分钟上限形同虚设。现在分两层：
     * 空闲 12 分钟（用户动作才续），以及从登录算起的绝对上限 36 分钟（3 倍），到点必锁。
     */
    private static volatile long sessionStart = 0;
    private static final int ABS_MULT = 3;

    /**
     * 5.5.182（0541）：几把锁集中到一张表。
     * 以前「空闲 90 秒」（页面注入脚本里写死）、「切后台 15 秒」「停在其它标签 60 秒」
     * （BrowserActivity 两个常量）、「空闲 12 分钟 / 绝对 36 分钟」（AdminBridge 静态字段）
     * 分散在三个文件里，改一个忘一个就会出现「明明设了 12 分钟、实际 60 秒就锁」这种对不上的事。
     */
    static final class LockPolicy {
        /** 数据页无操作多久自动上锁（由注入脚本计时触发 lockNow）。 */
        static final long IDLE_MS = 90_000L;
        /** 切到后台多久整体上锁（给「复制审计→切去粘贴」留的窗口）。 */
        static final long BG_SHORT_MS = 15_000L;
        /** 人还留在 App 里、但停在别的标签上多久上锁。 */
        static final long BG_TAB_MS = 60_000L;
        /** 会话空闲上限。 */
        static final long SESSION_IDLE_MS = SESSION_MS;
        /** 从登录算起的绝对上限（倍率）。 */
        static long absMs() { return PanelLoader.sessionMs(SESSION_MS) * ABS_MULT; }

        static String describe() {
            return I18n.t("空闲 ") + (SESSION_IDLE_MS / 60000) + I18n.t(" 分钟 / 绝对 ") + (absMs() / 60000) + I18n.t(" 分钟；")
                    + I18n.t("切后台 ") + (BG_SHORT_MS / 1000) + I18n.t(" 秒锁，停在其它标签 ")
                    + (BG_TAB_MS / 1000) + I18n.t(" 秒锁");
        }
    }

    /**
     * 5.5.182（0011）：本轮会话已经开了多久。绝对上限 36 分钟虽硬，但「开了 24 分钟还一直用」
     * 本身就是风险累积——数据页在前台挂了小半天，锁屏、截图、投屏都可能把它带出去。
     */
    static long sessionAgeMs() {
        if (!unlocked || sessionStart <= 0) return 0;
        long d = nowEl() - sessionStart;
        return d > 0 ? d : 0;
    }

    /** 5.5.182（0641）：审计写盘失败过没有——前台会据此弹一次提示，别让人以为都记上了。 */
    static boolean auditWriteFailed() { return auditWriteFail; }

    /** 提示过一次后清掉，避免每次回前台都弹。 */
    static void clearAuditWriteFailed() { auditWriteFail = false; }

    /**
     * 5.5.181：会话时间一律走 elapsedRealtime（开机计时），不再用 currentTimeMillis。
     * 以前全部用墙钟，用户在设置里把时间往前调就能把 12 分钟续成几小时、往后调就能让自己立刻过期；
     * elapsedRealtime 只在重启后归零，而进程重启本来会话就没了。
     */
    private static long nowEl() {
        try { return android.os.SystemClock.elapsedRealtime(); } catch (Throwable t) { return 0; }
    }

    /**
     * 5.5.181：锁定时间（lockUntil）必须跨重启有效，所以还得存墙钟。
     * 但墙钟可被用户改：改早=提前解锁，改晚=锁到天荒地老。
     * 用「首次取到的墙钟 + 之后经过的开机时长」推算真实时间，偏差超过 2 分钟就判定时间被动过，
     * 走推算值并留一条诊断，这样两种改法都不生效。
     */
    private static volatile long clockWallBase = 0;
    private static volatile long clockElBase = 0;

    static long wallNow() {
        long w = System.currentTimeMillis();
        long e = nowEl();
        long bw = clockWallBase, be = clockElBase;
        if (bw <= 0 || be <= 0 || e < be) {
            clockWallBase = w;
            clockElBase = e;
            return w;
        }
        long expect = bw + (e - be);
        if (Math.abs(w - expect) > 120000L) {
            DiagLog.mark("本地工具", "clock-skew", "jump=" + (w - expect) / 1000 + "s");
            return expect;
        }
        return w;
    }
    /**
     * 5.5.172：剪贴板“可能还留着敏感内容”的标记。
     * Android 10+ 起，后台进程读写剪贴板会被系统直接拒掉——也就是“上锁时顺手清剪贴板”这一步
     * 在后台触发时根本不会成功（异常被 catch 掉，看起来像清了）。所以改成：
     * 复制过就置脏，清成功才置净；回前台发现脏且会话已不在，就补一刀。
     */
    private static volatile boolean clipDirty = false;
    /** 5.5.181：本机是否支持剪贴板「敏感内容」标记（Android 13 起才有）。 */
    private static volatile boolean clipSensitiveOk = true;
    /** 5.5.181：审计写盘是否失败过（以前 commit 的返回值没人看，写失败等于悄悄丢记录）。 */
    private static volatile boolean auditWriteFail = false;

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
    /**
     * 5.5.183（0071）：迭代数从 30 万提到 60 万。现代中端机一次约 0.3–0.6 秒，
     * 只在登录/改密时算一次，不拖累日常使用；root 拿到哈希后离线爆破的成本翻倍。
     * 老用户下次登录成功时自动按新迭代数重存（storedIter < PBKDF2_ITER 那条路）。
     */
    private static final int PBKDF2_ITER = 600_000;

    private static String pbkdf2(String pwd, byte[] salt, int iter) {
        char[] pw = null;
        byte[] raw = null;
        try {
            javax.crypto.SecretKeyFactory f;
            try {
                f = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            } catch (Throwable t) {
                f = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
            }
            // 5.5.184（0075）：明文口令的 char[] 和派生出来的字节都留在堆里等 GC，
            // 这中间只要有一份内存镜像就能捞到。自己拿引用，用完当场填 0。
            pw = pwd.toCharArray();
            javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(pw, salt, iter, 256);
            raw = f.generateSecret(spec).getEncoded();
            spec.clearPassword();
            return hex(raw);
        } catch (Throwable t) {
            return "";
        } finally {
            if (pw != null) java.util.Arrays.fill(pw, '\0');
            if (raw != null) java.util.Arrays.fill(raw, (byte) 0);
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

    /**
     * 把新密码写成哈希；同时删掉旧的明文字段。
     * 5.5.183（0073）：格式升到 v2 —— "v2:迭代数:盐hex:摘要hex"，盐从 16 字节提到 32 字节。
     * 加版本前缀是为了以后换算法（Argon2 / scrypt）时不用再猜这串是什么格式；
     * 老的 "迭代数:盐:摘要" 三段格式继续能读，登录成功后自动重存成 v2。
     */
    private static final String HASH_V2 = "v2";

    private void storePwd(android.content.SharedPreferences.Editor e, String pwd) {
        byte[] salt = new byte[32];
        new java.security.SecureRandom().nextBytes(salt);
        e.putString("pwd_h", HASH_V2 + ":" + PBKDF2_ITER + ":" + hex(salt) + ":"
                + pbkdf2(pwd, salt, PBKDF2_ITER))
                .remove("pwd");
    }

    /** 把 pwd_h 拆成 [迭代数, 盐hex, 摘要hex]；不是这两版格式就返回 null。 */
    private static String[] splitHash(String h) {
        if (h == null || h.isEmpty()) return null;
        String[] p = h.split(":");
        if (p.length == 3) return p;                                  // 旧：iter:salt:hash
        if (p.length == 4 && HASH_V2.equals(p[0])) {                  // 新：v2:iter:salt:hash
            return new String[]{p[1], p[2], p[3]};
        }
        return null;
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

    /** 是否含有会被 norm() 丢掉的字符（全角数字/字母不算，它们会被正常转成半角）。 */
    private static boolean hasIllegal(String v) {
        if (v == null) return false;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= '\uFF10' && c <= '\uFF19') continue;
            if (c >= '\uFF21' && c <= '\uFF3A') continue;
            if (c >= '\uFF41' && c <= '\uFF5A') continue;
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) continue;
            return true;
        }
        return false;
    }

    /**
     * 5.5.159：失败计数与锁定时间原来只存 SharedPreferences，清一下 prefs 就能绕过锁定无限试密码。
     * 现在同时写一份到私有目录，读的时候两边取最严（大的那个），清掉任意一份都不生效。
     * 5.5.182（0601 + 0091）：这一份不再以明文 "fail|until" 躺着——root 能直接读出还剩几分钟封锁、
     * 也能手工把 until 改成 0 立刻解锁。现在文件是 IKLK1 + iv(12) + AES-256-GCM 密文，
     * 明文内容是 "fail|until|crc"，密钥由「安装包签名 SHA-1 + 固定盐」经 PBKDF2 派生，
     * 换签名重打包或换设备都算不出来；prefs 侧也只留 Base64 密文（fail_e / until_e）。
     * 任何一步解不开都按「读不到」处理并回退旧格式，最多丢锁定记录，绝不把人锁在门外。
     */
    private static final String LK_MAGIC = "IKLK1";
    private static final String LK_AAD = "IKLK1|com.roomarchive.server|lock";
    private static final byte[] LK_SALT = {
            0x49, 0x4b, 0x2e, 0x6c, 0x6f, 0x63, 0x6b, 0x2e,
            0x76, 0x31, 0x2d, 0x73, 0x61, 0x6c, 0x74, 0x21};
    private static volatile javax.crypto.SecretKey lkKeyCache = null;

    /** 派生锁定状态用的 AES 密钥；签名取不到（极早期）就退回包名，保证还能自洽读写。 */
    private static javax.crypto.SecretKey lkKey(Context c) {
        javax.crypto.SecretKey k = lkKeyCache;
        if (k != null) return k;
        String mat = null;
        try { mat = PanelLoader.signSha1ForDiag(c); } catch (Throwable ignored) {}
        if (mat == null || mat.length() < 20) mat = c == null ? "ik" : c.getPackageName();
        try {
            javax.crypto.SecretKeyFactory f =
                    javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            javax.crypto.spec.PBEKeySpec spec =
                    new javax.crypto.spec.PBEKeySpec(mat.toCharArray(), LK_SALT, 20000, 256);
            k = f.generateSecret(spec);
            spec.clearPassword();
            lkKeyCache = k;
            return k;
        } catch (Throwable t) {
            return null;
        }
    }

    /** FNV-1a 32 位校验和：手改密文里的数字会让 crc 对不上，整条丢弃。 */
    private static int lkCrc(String s) {
        int h = 0x811c9dc5;
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x01000193; }
        return h;
    }

    private static byte[] lkSeal(Context cx, String plain) {
        try {
            javax.crypto.SecretKey k = lkKey(cx);
            if (k == null) return null;
            byte[] iv = new byte[12];
            new java.security.SecureRandom().nextBytes(iv);
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, k,
                    new javax.crypto.spec.GCMParameterSpec(128, iv));
            c.updateAAD(LK_AAD.getBytes(StandardCharsets.US_ASCII));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.US_ASCII));
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(64);
            out.write(LK_MAGIC.getBytes(StandardCharsets.US_ASCII));
            out.write(iv);
            out.write(ct);
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 解不开一律返回 null（不抛异常，交给调用方回退）。 */
    private static String lkOpen(Context cx, byte[] b) {
        try {
            if (b == null || b.length < 5 + 12 + 16) return null;
            if (!LK_MAGIC.equals(new String(b, 0, 5, StandardCharsets.US_ASCII))) return null;
            javax.crypto.SecretKey k = lkKey(cx);
            if (k == null) return null;
            byte[] iv = java.util.Arrays.copyOfRange(b, 5, 17);
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            c.init(javax.crypto.Cipher.DECRYPT_MODE, k,
                    new javax.crypto.spec.GCMParameterSpec(128, iv));
            c.updateAAD(LK_AAD.getBytes(StandardCharsets.US_ASCII));
            byte[] pt = c.doFinal(b, 17, b.length - 17);
            return new String(pt, StandardCharsets.US_ASCII);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readAllShort(java.io.File f, int cap) {
        try {
            if (f == null || !f.exists() || f.length() <= 0 || f.length() > cap) return null;
            byte[] b = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            in.close();
            return off == b.length ? b : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 解析 "fail|until|crc"；crc 对不上就当没有。 */
    private static long[] parseSealed(String plain) {
        if (plain == null) return null;
        String[] p = plain.split("\\|");
        if (p.length != 3) return null;
        if (!p[2].equals(Integer.toHexString(lkCrc(p[0] + "|" + p[1])))) return null;
        try {
            return new long[]{Long.parseLong(p[0].trim()), Long.parseLong(p[1].trim())};
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 5.5.184（0611）：锁文件名不再固定叫 .lk。
     * 固定名字等于给别的 App 一个明确的落点：只要拿到目录读权限（root / 同签名的旧包 / 备份还原），
     * 闭着眼也知道该改哪个文件。改成首次运行随机 12 位十六进制后缀，名字加密记在自己的 prefs 里；
     * 老版本留下的 .lk 第一次运行时就地改名迁移，历史失败计数不丢。
     */
    private static final String LK_NAME_KEY = "lk_name";

    private static java.io.File lockFile(Context c) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String n = sp.getString(LK_NAME_KEY, "");
            if (n == null || n.length() < 12) {
                byte[] r = new byte[6];
                new java.security.SecureRandom().nextBytes(r);
                StringBuilder sb = new StringBuilder(".lk");
                for (byte x : r) sb.append(String.format("%02x", x & 0xFF));
                n = sb.toString();
                sp.edit().putString(LK_NAME_KEY, n).apply();
            }
            java.io.File f = new java.io.File(c.getFilesDir(), n);
            if (!f.exists()) {
                java.io.File old = new java.io.File(c.getFilesDir(), ".lk");
                if (old.exists()) {
                    try { old.renameTo(f); } catch (Throwable ignored) {}
                }
            }
            return f;
        } catch (Throwable t) {
            return new java.io.File(c.getFilesDir(), ".lk");
        }
    }

    private static long[] readLockPair(Context c, android.content.SharedPreferences sp) {
        long fail = 0, until = 0;
        boolean sealed = false;
        // ① 私有目录加密文件（5.5.182 起）
        try {
            java.io.File f = lockFile(c);
            byte[] b = readAllShort(f, 1024);
            if (b != null) {
                String pt = lkOpen(c, b);
                long[] r = parseSealed(pt);
                if (r != null) {
                    fail = r[0]; until = r[1]; sealed = true;
                } else if (pt == null) {
                    // 不是 IKLK1（旧版明文）才按旧格式读；是 IKLK1 但解不开 → 记一条，不回退明文
                    String head = new String(b, 0, Math.min(5, b.length), StandardCharsets.US_ASCII);
                    if (head.startsWith("IKLK")) {
                        DiagLog.mark("本地工具", "lock-open", "fail");
                    } else {
                        String[] p = new String(b, StandardCharsets.US_ASCII).trim().split("\\|");
                        if (p.length == 2) {
                            fail = Long.parseLong(p[0].trim());
                            until = Long.parseLong(p[1].trim());
                            sealed = true;
                        }
                    }
                } else {
                    DiagLog.mark("本地工具", "lock-tamper", "crc");
                }
            }
        } catch (Throwable ignored) {}
        // ② prefs 里的密文副本（fail_e / until_e），与文件互为旁证
        try {
            String e1 = sp.getString("fail_e", null);
            String e2 = sp.getString("until_e", null);
            if (e1 != null && e2 != null) {
                long[] r = parseSealed(lkOpen(c, android.util.Base64.decode(e1 + e2, android.util.Base64.NO_WRAP)));
                if (r != null) {
                    if (!sealed) { fail = r[0]; until = r[1]; sealed = true; }
                    else if (r[0] != fail || r[1] != until) {
                        DiagLog.mark("本地工具", "lock-mismatch",
                                "f=" + fail + "/" + until + " sp=" + r[0] + "/" + r[1]);
                        fail = Math.max(fail, r[0]);
                        until = Math.max(until, r[1]);
                    }
                }
            }
        } catch (Throwable ignored) {}
        // ③ 旧明文 prefs（升级上来的第一轮还没有密文；读完由写入侧迁移）
        if (!sealed) {
            try {
                fail = Math.max(fail, sp.getInt("fail", 0));
                until = Math.max(until, sp.getLong("lockUntil", 0));
            } catch (Throwable ignored) {}
        }
        return new long[]{fail, until};
    }

    private static void writeLockPair(Context c, android.content.SharedPreferences.Editor e, long fail, long until) {
        String plain = fail + "|" + until + "|" + Integer.toHexString(lkCrc(fail + "|" + until));
        byte[] blob = lkSeal(c, plain);
        if (blob != null) {
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(lockFile(c), false);
                out.write(blob);
                out.flush();
                out.close();
            } catch (Throwable ignored) {}
            try {
                String b64 = android.util.Base64.encodeToString(blob, android.util.Base64.NO_WRAP);
                int cut = b64.length() / 2;
                e.putString("fail_e", b64.substring(0, cut)).putString("until_e", b64.substring(cut));
            } catch (Throwable ignored) {}
            e.remove("fail").remove("lockUntil");
        } else {
            // 派生不出密钥（极端情况）时退回旧行为，宁可弱一点也不能把人锁死
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(lockFile(c), false);
                out.write((fail + "|" + until).getBytes(StandardCharsets.US_ASCII));
                out.flush();
                out.close();
            } catch (Throwable ignored) {}
            e.putInt("fail", (int) fail).putLong("lockUntil", until);
        }
    }

    /** 5.5.162：字符串常量时间比较（长度不同也走满一轮，返回 false）。 */
    private static boolean ctEq(String a, String b) {
        byte[] x = (a == null ? "" : a).getBytes(StandardCharsets.US_ASCII);
        byte[] y = (b == null ? "" : b).getBytes(StandardCharsets.US_ASCII);
        int d = x.length ^ y.length;
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            d |= (i < x.length ? x[i] : 0) ^ (i < y.length ? y[i] : 0);
        }
        return d == 0;
    }

    /** 已存哈希的迭代次数；没有哈希或格式不对返回 0。 */
    private int storedIter(android.content.SharedPreferences sp) {
        String[] p = splitHash(sp.getString("pwd_h", ""));
        if (p == null) return 0;
        try { return Integer.parseInt(p[0]); } catch (Throwable t) { return 0; }
    }

    /** 是否已经迁移成哈希存法。 */
    private static boolean hasHash(java.util.Map<String, ?> all) {
        Object h = all == null ? null : all.get("pwd_h");
        return h instanceof String && splitHash((String) h) != null;
    }

    /** 比对：新格式走 PBKDF2，老格式（明文数字）先直比，成功后由调用方迁移。 */
    private boolean matches(String clean) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String[] p = splitHash(sp.getString("pwd_h", ""));
        if (p != null) {
            int iter = PBKDF2_ITER;
            try { iter = Integer.parseInt(p[0]); } catch (Throwable ignored) {}
            // 5.6.71：哈希头里的迭代次数只允许落在合理区间。原来存了个被改坏的巨大值（或负数）时，
            // 这里会老老实实算上几分钟，界面看起来就是「点了没反应 / 卡死」。
            if (iter < 1000 || iter > 2000000) iter = PBKDF2_ITER;
            String calc = pbkdf2(clean, unhex(p[1]), iter);
            // 5.5.162：常量时间比对，别让「前几位对得上会快一点点」变成可测的侧信道
            return !calc.isEmpty() && ctEq(calc, p[2]);
        }
        return ctEq(pwd(), clean);
    }

    String lockState() {
        long until = readLockPair(ctx, ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE))[1];
        long left = until - wallNow();
        // 5.5.181：lockUntil 是墙钟，用户把时间往后调几小时会算出「还剩几百分钟」。超过最长封禁一档就当异常。
        if (left > 65L * 60000L) {
            DiagLog.mark("本地工具", "lock-skew", "left=" + left / 1000 + "s");
            return "0";
        }
        return left > 0 ? String.valueOf((left + 999) / 1000) : "0";
    }

    /**
     * 5.5.157：页面唯一可见的桥入口。
     * 页面拿到的是一层 Proxy，真正调用到这里时会带三样东西：本次会话 token、方法名、参数数组。
     * token 不对 / 调用方已经不在本地后台页 → 直接拒绝并记一条诊断。
     */
    /**
     * 5.5.183（0012）：桥方法按「要不要会话、要多高的会话」分三级。
     * LV0 免会话（登录本身、上锁、清剪贴板）；LV1 只读（看剩余时间、看审计、复制）；
     * LV2 真正碰数据或写状态（取全量数据、改密、发公告、进数据页）。
     * 分级写在这里，页面那边的白名单（guardJs）只是第一道，真正的判定在 Java 这一侧。
     */
    static final int LV0 = 0, LV1 = 1, LV2 = 2;

    private static int levelOf(String m) {
        switch (m) {
            case "auth": case "lockState": case "wipeClip": case "lockNow": return LV0;
            case "sessionLeft": case "auditLog": case "copyAudit": case "copy": return LV1;
            case "data": case "changePwd": case "saveNotice": case "stage2": return LV2;
            default: return -1;
        }
    }

    /** 5.5.183（0025）：写操作最小间隔。 */
    private static final long WRITE_GAP_MS = 700L;
    private static volatile long lastWriteAt = 0;

    @JavascriptInterface
    public String call(String tk, String method, String argsJson) {
        android.webkit.WebView w = wvRef == null ? null : wvRef.get();
        // 5.5.181：token 不只比串，还要比「是不是这个 WebView 在调」，跨标签复用同一个串也会被拒
        if (!PanelLoader.tokenOk(tk, w == null ? 0 : System.identityHashCode(w))) {
            DiagLog.mark("本地工具", "bridge-token", "reject");
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-token") + "}";
        }
        // 5.5.176：页面已经销毁还在调桥，说明调用方不是我们自己那页，直接拒（原来 w==null 时整段来源校验被跳过）
        if (w == null) {
            DiagLog.mark("本地工具", "bridge-caller", "no-webview");
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-caller") + "}";
        }
        String url = w.getUrl();
        if (url != null && !url.startsWith(PanelLoader.BASE_URL)) {
            DiagLog.mark("本地工具", "bridge-caller", url);
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-caller") + "}";
        }
        // 5.5.180：参数串没人管长度，页面可以塞一份几 MB 的 JSON 进来慢慢解析。
        // 后台真实调用最多就是一段公告、一条密码，64KB 已经富余。
        if (argsJson != null && argsJson.length() > 65536) {
            DiagLog.mark("本地工具", "bridge-args", "too-long:" + argsJson.length());
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-args") + "}";
        }
        org.json.JSONArray a;
        try {
            a = new org.json.JSONArray(argsJson == null || argsJson.isEmpty() ? "[]" : argsJson);
        } catch (Throwable t) {
            a = new org.json.JSONArray();
        }
        String m0 = method == null ? "" : method;
        // 5.5.183（0012）：白名单按会话能力分级，未知方法名在进任何逻辑之前就拒，
        // 不再「先判会话、再返回 unknown」——那样等于给探测者一个可以随意敲的方法面。
        int lv = levelOf(m0);
        if (lv < 0) {
            DiagLog.mark("本地工具", "bridge-method", m0.length() > 24 ? m0.substring(0, 24) : m0);
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("bad-method") + "}";
        }
        // 5.5.162：会话已经过期（12 分钟到 / 被上锁）还在调数据接口，说明页面还停在旧数据上。
        // 与其让它一路报 nosession，直接把页面收回到登录页，省得留一屏过期内容给人看。
        // 5.5.182（清单 0002）：续期只认「用户真动作」。data / auditLog / sessionLeft 这些
        // 页面会自己定时轮询的读接口一律只看不续，否则数据页挂着不动也能一直刷新续命，
        // 12 分钟空闲上限只剩绝对上限兜底。写动作（改密、发公告、复制审计、进数据页）才续。
        boolean touchSession = !("data".equals(m0) || "auditLog".equals(m0) || "sessionLeft".equals(m0));
        if (lv > 0 && !sessionOk(touchSession)) {
            // 5.5.183（0035）：sessionOk() 内部已经记过一条「会话超时自动上锁」，
            // 这里原来再调 lockNow("会话过期自动上锁") 又记一条，同一次过期在审计里出现两行。
            try { lockNowQuiet(); } catch (Throwable ignored) {}
            return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("nosession") + "}";
        }
        // 5.5.183（0025）：改密 / 发公告是写操作，两次之间至少隔 700ms。
        // 真人点不出这个频率；能敲出来的只有脚本在重放同一段调用。
        if (lv == LV2 && ("changePwd".equals(m0) || "saveNotice".equals(m0))) {
            long t = nowEl();
            long last = lastWriteAt;
            lastWriteAt = t;
            if (last > 0 && t - last < WRITE_GAP_MS) {
                DiagLog.mark("本地工具", "bridge-replay", m0);
                return "{" + q("t") + ":" + q("s") + "," + q("v") + ":" + q("too-fast") + "}";
            }
        }
        // 5.5.184（0743）：给每个桥方法记耗时。后台页面是同步调用，某个方法卡 100ms 以上
        // 用户看到的就是「点一下没反应」，而以前这类卡顿只在日志里留一句空话。
        long __t0 = nowEl();
        String __r = dispatch(m0, a);
        long __dt = nowEl() - __t0;
        if (__dt >= 100L) {
            try {
                DiagLog.mark("本地工具", "bridge-slow", m0 + ":" + __dt + "ms");
            } catch (Throwable ignored) {}
        }
        return __r;
    }

    private String dispatch(String m0, org.json.JSONArray a) {
        switch (m0) {
            case "lockState":  return str(lockState());
            case "auth":       return bool(auth(arg(a, 0)));
            case "data":       return str(data(arg(a, 0)));
            case "changePwd":  return str(changePwd(arg(a, 0), arg(a, 1)));
            case "copy":       return bool(copy(arg(a, 0)));
            case "saveNotice": return bool(saveNotice(arg(a, 0)));
            case "auditLog":   return str(auditLog());
            case "wipeClip":   return bool(wipeClip());
            case "lockNow":    return str(lockNow());
            case "sessionLeft": return str(sessionLeft());
            case "copyAudit":  return str(copyAudit());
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
        if (html == null) {
            // 5.5.182（0056）：数据页解不出来时不能只回一个错误串——页面会停在半截（白屏或旧内容），
            // 人也看不出要不要重试。这里记一条审计，并把后台页换回登录页，失败原因写在页面上。
            String why = PanelLoader.lastError();
            audit(I18n.t("数据页加载失败：") + why);
            DiagLog.mark("本地工具", "stage2-fail", why);
            w.post(new Runnable() {
                @Override public void run() {
                    try { BrowserActivity.lockAdminView(w); } catch (Throwable ignored) {}
                }
            });
            return "fail:" + why;
        }
        w.post(new Runnable() {
            @Override public void run() {
                try {
                    w.loadDataWithBaseURL(PanelLoader.BASE_URL, html, "text/html", "UTF-8", null);
                } catch (Throwable t) {
                    DiagLog.mark("本地工具", "stage2-load", String.valueOf(t.getClass().getSimpleName()));
                }
            }
        });
        audit(I18n.t("进入数据页"));
        return "ok";
    }

    /**
     * 5.5.160：页面空闲 90 秒自动上锁（由注入脚本触发）。
     * 会话作废 + 明文擦掉 + 把页面换回登录页，回来必须重新输密码。
     */
    private String lockNow() { return lockNow(I18n.t("空闲自动上锁")); }

    private String lockNow(String why) {
        unlocked = false;
        sessionUntil = 0;
        sessionStart = 0;
        PanelLoader.clear();
        wipeClip();          // 5.5.163：上锁顺手清剪贴板
        audit(why);
        final android.webkit.WebView w = wvRef == null ? null : wvRef.get();
        if (w != null) {
            w.post(new Runnable() {
                @Override public void run() {
                    BrowserActivity.lockAdminView(w);
                }
            });
        }
        return "ok";
    }

    /**
     * 5.5.183（0035）：静默上锁——状态、明文、剪贴板照清，页面照样换回登录页，只是不再写审计。
     * 用在「会话已判定过期」的调用路径上，避免和 sessionOk() 里那条记录撞成两条。
     */
    private String lockNowQuiet() {
        unlocked = false;
        sessionUntil = 0;
        sessionStart = 0;
        PanelLoader.clear();
        wipeClip();
        final android.webkit.WebView w = wvRef == null ? null : wvRef.get();
        if (w != null) {
            w.post(new Runnable() {
                @Override public void run() {
                    try { BrowserActivity.lockAdminView(w); } catch (Throwable ignored) {}
                }
            });
        }
        return "ok";
    }

    /** 清空系统剪贴板（Token 粘贴进输入框后调用）。 */
    /** 上锁时顺手把剪贴板清掉（之前复制过 Token/公告，人走开后还留在剪贴板里）。 */
    static void wipeClipNow(Context c) {
        if (c == null) return;
        try { new AdminBridge(c, null).wipeClip(); } catch (Throwable ignored) {}
    }

    boolean wipeClip() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                cm.clearPrimaryClip();
            } else {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("", ""));
            }
            clipDirty = false;
            return true;
        } catch (Throwable t) {
            // 后台被系统拒绝时走到这里：保持脏，等回前台再补
            return false;
        }
    }

    static boolean clipDirty() { return clipDirty; }
    /**
     * 5.5.181：会话状态收敛成一个判定，sessionAlive / sessionExpired 都从它派生。
     * 5.5.179 那次「按返回键不换回登录页」的回归，根因就是这两个布尔各写一套、谁改了另一边不知道。
     */
    static final int ST_NONE = 0, ST_ALIVE = 1, ST_EXPIRED = 2;

    static int sessionState() {
        long now = nowEl();
        if (!unlocked) return sessionUntil > 0 ? ST_EXPIRED : ST_NONE;
        if (now >= sessionUntil) return ST_EXPIRED;
        if (sessionStart > 0 && now >= sessionStart + sessionMsAbs()) return ST_EXPIRED;
        return ST_ALIVE;
    }

    static boolean sessionAlive() { return sessionState() == ST_ALIVE; }

    private static long sessionMsAbs() { return LockPolicy.absMs(); }

    /**
     * 5.5.182（0010）：会话作废的原因改成枚举。
     * 以前传的是自由字符串，审计里「重新打开后台，上一轮会话作废」「后台页渲染进程崩溃，会话作废」
     * 各写各的，想统计「因为切后台锁了几次、因为崩溃锁了几次」只能靠肉眼数。
     */
    static final int INV_NONE = 0, INV_REOPEN = 1, INV_CRASH = 2, INV_LOCK = 3,
            INV_SWITCH = 4, INV_EXIT = 5, INV_OTHER = 9;

    static String invName(int code) {
        switch (code) {
            case INV_REOPEN: return I18n.t("重开后台");
            case INV_CRASH:  return I18n.t("渲染崩溃");
            case INV_LOCK:   return I18n.t("自动上锁");
            case INV_SWITCH: return I18n.t("切换标签");
            case INV_EXIT:   return I18n.t("离开后台");
            case INV_OTHER:  return I18n.t("其它");
            default:         return I18n.t("无");
        }
    }

    /** 5.5.158：切到后台立刻作废会话，回来必须重新输密码（原来 12 分钟内回来还能直接用）。 */
    static void invalidate(Context c, int code, String why) {
        boolean was = unlocked;
        unlocked = false;
        sessionUntil = 0;
        sessionStart = 0;
        PanelLoader.clear();
        if (was && c != null) {
            try {
                String tail = (why == null || why.isEmpty()) ? "" : "：" + why;
                new AdminBridge(c, null).audit(I18n.t("会话作废[") + invName(code) + "]" + tail);
            } catch (Throwable ignored) {}
        }
    }

    /** 兼容旧调用：没给枚举的按「其它」记，文案照旧。 */
    static void invalidate(Context c, String why) { invalidate(c, INV_OTHER, why); }

    /** 5.5.158：打开后台这件事本身留痕，成败都记，事后能看出有没有人在试。 */
    static void recordOpen(Context c, boolean ok, String reason) {
        if (c == null) return;
        try {
            new AdminBridge(c, null).audit(ok ? I18n.t("打开后台") : I18n.t("打开后台失败：") + (reason == null ? "" : reason));
        } catch (Throwable ignored) {}
    }

    /**
     * 5.6.71：给「我的」页口令框用的公开版本——入口暂停还剩几秒。
     * entryLockLeft 是包内方法，Compose 那边在 ui 包够不着，这里开一个只读转发。
     */
    public static String entryPauseSeconds(Context c) {
        try { return entryLockLeft(c); } catch (Throwable t) { return "0"; }
    }

    /** 「我的」页面口令框用：只验密码，不建立会话（后台页自己要再验一次）。 */
    public static boolean verifyPassword(Context c, String pwd) {
        // 5.5.177：这里原来直接调 auth()，验对就把全局会话建起来了 ——
        // 于是「我的」页只是试了下密码、随后点了取消（根本没进后台），后台会话却还挂着 12 分钟，
        // 这段时间里后台标签里的任何脚本都能调 data()。现在只做校验，验完把会话状态原样还回去：
        // 原来没有会话，验完也没有；原来已经有会话（人在后台里），不会被这条路径顺手清掉。
        boolean wasUnlocked = unlocked;
        long wasUntil = sessionUntil, wasStart = sessionStart;
        boolean ok = false;
        try {
            // 5.5.182（0006）：入口走独立计数，试错不再锁后台，试对也不再洗白后台的失败次数
            ok = new AdminBridge(c, null).verify(norm(pwd), true);
        } catch (Throwable t) {
            // 5.6.70：输错密码时曾经整条链路能把进程带崩（审计/诊断里任何一处抛 Error 都会一路冒到 UI 线程）。
            // 校验函数只允许回答「对/不对」，绝不允许把异常抛给调用方。
            try { DiagLog.mark("本地工具", "entry-verify-err", t.getClass().getSimpleName()); } catch (Throwable ignored) {}
            ok = false;
        } finally {
            unlocked = wasUnlocked;
            sessionUntil = wasUntil;
            sessionStart = wasStart;
        }
        if (ok) {
            try { new AdminBridge(c, null).audit(I18n.t("开发者入口校验通过（未建立会话）")); } catch (Throwable ignored) {}
        }
        return ok;
    }

    /**
     * 5.6.107：开发者入口用——「上次是不是崩在这条链路上」，一句话说清。
     * 以前用户只会说「输密码就闪退」，抓不到是哪一条；现在弹窗里直接写出来，截图就能定位。
     */
    public static String entryCrashHint(Context c) {
        try {
            String last = CrashLogger.last(c);
            if (last == null || last.isEmpty()) return "";
            String mark = null;
            if (last.contains("AdminBridge")) mark = "AdminBridge";
            else if (last.contains("MineScreen")) mark = "MineScreen";
            else if (last.contains("PanelLoader")) mark = "PanelLoader";
            else if (last.contains("DevGate")) mark = "DevGate";
            if (mark == null) return "";
            String time = "";
            int i = last.indexOf("time: ");
            if (i >= 0) {
                int j = last.indexOf('\n', i);
                if (j > i) time = last.substring(i + 6, j).trim();
            }
            return I18n.t("上次崩在开发者入口：") + mark + (time.isEmpty() ? "" : (" · " + time));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 会话是否还有效；过期就地锁掉。所有敏感接口都先过这一关。 */
    /** 5.5.171：会话“曾经建立过、现在已过期”——给前台巡检用，用来把还摆在屏上的数据页换掉。 */
    static boolean sessionExpired() { return sessionState() == ST_EXPIRED; }

    private boolean sessionOk() { return sessionOk(true); }

    /**
     * 5.5.176：touch=false 表示「只看不续」——纯展示类的调用（剩余时间、轮询）不能拿来给会话续命，
     * 否则页面只要挂着就能一直开着后台。
     */
    private boolean sessionOk(boolean touch) {
        if (!unlocked) return false;
        long now = nowEl();
        if (now > sessionUntil) {
            // 5.5.177：这里原来把 sessionUntil 清成 0，而前台巡检（barTick / onResume）判断“曾经有过会话、
            // 现在已经过期”靠的就是 sessionUntil>0 && 超时——一清就再也看不见，只剩页面自己下一次敲桥才发现。
            // 现在保留 until 作为“过期但未显式上锁”的痕迹，只关 unlocked；显式上锁（lockNow/invalidate）才清零。
            if (unlocked) {
                unlocked = false;
                sessionStart = 0;
                audit(I18n.t("会话超时自动上锁"));
            }
            return false;
        }
        long len = sessionLen();
        long cap = sessionStart > 0 ? sessionStart + len * ABS_MULT : 0;
        if (cap > 0 && now >= cap) {
            unlocked = false;
            sessionUntil = 0;
            sessionStart = 0;
            audit(I18n.t("会话到绝对上限（") + (len * ABS_MULT / 60000) + I18n.t(" 分钟）自动上锁"));
            return false;
        }
        if (touch) {
            long nu = now + len;
            sessionUntil = cap > 0 ? Math.min(nu, cap) : nu;
        }
        return true;
    }

    /** 5.5.184（0019）：两次登录尝试之间的最小间隔，挡连点把 PBKDF2 堆成一串。 */
    private static final long AUTH_GAP_MS = 350L;
    private static volatile long lastAuthAt = 0;

    boolean auth(String pwd) {
        // 5.5.184（0019）：登录按钮连点时，页面会连发几次 auth，每次都是一轮 60 万次迭代。
        // 真人手速敲不出 350ms 内两次，能敲出来的只有连点器和脚本。
        long t0 = nowEl();
        long prev = lastAuthAt;
        lastAuthAt = t0;
        if (prev > 0 && t0 - prev < AUTH_GAP_MS) {
            DiagLog.mark("本地工具", "auth-throttle", String.valueOf(t0 - prev));
            return false;
        }
        String p = norm(pwd);
        boolean ok = verify(p);
        if (ok) {
            audit(I18n.t("后台登录成功"));
            if (DEF_PWD.equals(p)) {
                audit(I18n.t("仍在使用默认密码，建议改掉"));
                warnDefaultPwdOnce();
            }
        }
        return ok;
    }

    /** 5.5.169：还在用出厂口令时提示一次（不阻断），并记审计。 */
    private static volatile boolean defPwdWarned = false;

    private void warnDefaultPwdOnce() {
        if (defPwdWarned) return;
        defPwdWarned = true;
        // 5.5.183（0039）：提醒过一次就落盘。以前只记在静态字段里，杀进程再开后台又弹一遍。
        try {
            android.content.SharedPreferences sp0 = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (sp0.getBoolean("def_pwd_warned", false)) return;
            sp0.edit().putBoolean("def_pwd_warned", true).apply();
        } catch (Throwable ignored) {}
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    new android.app.AlertDialog.Builder(ctx)
                            .setTitle(I18n.t("建议换掉默认口令"))
                            .setMessage(I18n.t("现在用的还是出厂默认密码，任何人拿到安装包都能猜出来。")
                                    + I18n.t("进入后台后到「安全」里改成自己的 8-16 位数字或字母，改完会自动退回登录页。"))
                            .setPositiveButton(I18n.t("知道了"), null)
                            .show();
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    /**
     * 5.5.155：密码校验只走这一个入口。
     * 以前 data(pwd) 自带一条"带对密码就临时放行"的分支，不经过失败计数、也不看 lockUntil，
     * 等于给暴力猜密码开了个不限速的后门；现在两个入口共用同一套计数与锁定。
     */
    private boolean verify(String clean) { return verify(clean, false); }

    /** 「我的」页入口专用计数键；与后台页的 pwd_h/fail/lockUntil 完全分开。 */
    private static final String PREF_ENTRY = "ik_admin_entry";

    /** 入口暂停还剩几秒（没有暂停返回 "0"）。自检与入口提示都读这一处。 */
    static String entryLockLeft(Context c) {
        if (c == null) return "0";
        try {
            long until = c.getSharedPreferences(PREF_ENTRY, Context.MODE_PRIVATE)
                    .getLong("until", 0);
            long left = until - wallNow();
            if (left > 65L * 60000L) return "0";   // 墙钟被调大，按没锁处理
            return left > 0 ? String.valueOf((left + 999) / 1000) : "0";
        } catch (Throwable t) {
            return "0";
        }
    }

    /**
     * 5.5.182（0006 + 0042）：入口与后台页各记各的失败次数。
     * 以前两边共用一套：在入口试错 5 次，后台登录跟着被锁 1 分钟；而在入口试对一次，
     * verify 成功里那句 writeLockPair(0,0) 又会把后台累计的 10 次错误一起清零。
     * 现在入口单独存 ik_admin_entry（fail/until），试对只清入口的，后台计数原样保留。
     */
    private boolean verify(String clean, boolean entry) {
        android.content.SharedPreferences sp = entry
                ? ctx.getSharedPreferences(PREF_ENTRY, Context.MODE_PRIVATE)
                : ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long[] lk = entry
                ? new long[]{sp.getInt("fail", 0), sp.getLong("until", 0)}
                : readLockPair(ctx, sp);
        // 锁定期间直接短路，连 PBKDF2（30 万次迭代）都不进，别让人拿打点方式烧 CPU
        if (lk[1] > wallNow() + 5000L) return false;
        final String v = clean == null ? "" : clean;
        boolean ok = matches(v);
        if (ok) {
            android.content.SharedPreferences.Editor e = sp.edit();
            if (entry) {
                e.putInt("fail", 0).putLong("until", 0);
            } else {
                unlocked = true;
                // 5.5.176：记登录起点，绝对上限从这一刻算
                sessionStart = nowEl();
                sessionUntil = sessionStart + sessionLen();
                writeLockPair(ctx, e, 0, 0);
                // 老格式（明文数字）登录成功后迁移成哈希；哈希迭代数偏低的顺手升到当前值
                if (!hasHash(sp.getAll()) || storedIter(sp) < PBKDF2_ITER) storePwd(e, v);
            }
            e.apply();
        } else if (entry) {
            int fail = (int) lk[0] + 1;
            // 入口只锁入口：5 次停 1 分钟、10 次停 5 分钟，绝不动后台那把锁
            long lock = fail >= 10 ? 5 * 60000L : (fail >= 5 ? 60000L : 0);
            sp.edit().putInt("fail", fail)
                    .putLong("until", lock > 0 ? wallNow() + lock : 0).apply();
            DiagLog.mark("本地工具", "entry-fail", "n=" + fail);
            auditSoft(I18n.t("入口口令错误（连续第 ") + fail + I18n.t(" 次）")
                    + (lock > 0 ? I18n.t("，入口暂停 ") + (lock / 60000) + I18n.t(" 分钟") : ""));
        } else {
            int fail = (int) lk[0] + 1;
            android.content.SharedPreferences.Editor e = sp.edit();
            // 失败锁定指数升级：5 次 1 分钟，10 次 5 分钟，15 次 15 分钟
            if (fail >= 5) {
                // 5.5.163：15 次以上原来只锁 15 分钟，够慢慢试；30 次起直接锁 1 小时
                long lock = fail >= 30 ? 60 * 60000L
                        : (fail >= 15 ? 15 * 60000L : (fail >= 10 ? 5 * 60000L : 60000L));
                // 5.5.173：这里原来传 0，把累计失败数清掉了 —— 锁满 1 分钟回来计数又从 0 开始，
                // 于是永远是“5 次锁 1 分钟”，10 次 5 分钟 / 15 次 15 分钟 / 30 次 1 小时实际走不到。
                // 改成保留 fail，让累犯继续往上升；只有登录成功、改密成功才清零。
                writeLockPair(ctx, e, fail, wallNow() + lock);
                audit(I18n.t("密码连错，锁定 ") + (lock / 60000) + I18n.t(" 分钟"));
            } else {
                writeLockPair(ctx, e, fail, 0);
                // 5.5.156：单次输错也留痕，事后能看出是不是有人在试
                audit(I18n.t("密码错误（连续第 ") + fail + I18n.t(" 次）"));
            }
            DiagLog.mark("本地工具", "auth-fail", "n=" + fail);
            e.apply();
        }
        return ok;
    }

    /**
     * 5.5.174：审计链以前只算不验——每条都带 h，却从来没人在读的时候重算过，
     * 等于链子白写。这里按“新→旧”把 h 全部重算一遍：
     * 第 i 条的 prev 就是第 i+1 条的 h（最旧一条 prev 为空串），
     * 任何中间一条被改写，它自己和它后面那条都会对不上。
     * 注意：这条链能证明“没人拿计算器逐条重写过”，证不了“没被整条替换”——
     * 重写需要 MAC 密钥，而密钥在 so 里、由签名派生，普通改包拿不到。
     */
    static String auditChainState(Context c) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("audit", "[]"));
            int n = arr.length();
            if (n == 0) return I18n.t("空（还没记过）");
            // 链条方向：新记录的 prev 取的是“更前一条（更新那条）”的 h，
            // 所以校验必须从最旧一条开始（prev=""），一路往新的方向推进。
            // 5.5.175 更正：上一版从这里写成“新→旧”且 prev 从空起，方向反了，
            // 只要超过一条记录就会逐条判不符——这里改成与 chainOk 完全一致。
            int start = -1;
            for (int i = n - 1; i >= 0; i--) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optString("h", "").length() == 64) { start = i; break; }
            }
            if (start < 0) return I18n.t("完整（") + n + I18n.t(" 条，老记录无校验值）");
            boolean anyMac = false;
            int skippedMac = 0;
            boolean nativeOn = false;
            try {
                android.content.SharedPreferences spx = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                nativeOn = !spx.getBoolean("no_native_audit", false) && spx.getBoolean("native_audit_on", false);
            } catch (Throwable ignored) {}
            String prev = "";
            for (int i = start; i >= 0; i--) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) return I18n.t("第 ") + (i + 1) + I18n.t(" 条不是合法记录");
                String h = o.optString("h", "");
                if (h.length() != 64) return I18n.t("第 ") + (i + 1) + I18n.t(" 条缺校验值");
                boolean mac = o.optInt("v", 0) >= 2;
                // 5.6.107：native 审计默认关闭后，v2 记录的 MAC 在 Java 侧根本算不出来。
                // 这时如果还拿 sha256 去比对，必然「不符」，等于自己给自己造一条「疑似被改写」的假警报——
                // 所以这一段直接跳过强校验，只把条数记上，并在结果里说明跳过了几条。
                if (mac && !nativeOn) {
                    skippedMac++;
                    prev = h;
                    continue;
                }
                String calc = mac ? PanelLoader.auditMac(prev, o.optString("t"), o.optString("w")) : "";
                if (calc == null || calc.length() != 64) {
                    calc = sha256Hex(o.optString("t") + "|" + o.optString("w") + "|" + prev);
                } else if (mac) {
                    anyMac = true;
                }
                if (!ctEq(calc, h)) return I18n.t("第 ") + (i + 1) + I18n.t(" 条不符（可能被改写）");
                prev = h;
            }
            // 与 chainOk 的旁证文件对齐：条数/链头对不上（整表被清空或回退）也要露出来
            try {
                org.json.JSONObject top = arr.optJSONObject(0);
                if (!headStampOkStatic(c, n, top == null ? "" : top.optString("h", ""))) {
                    return I18n.t("链完整但旁证不符（条数或链头被改过）");
                }
            } catch (Throwable ignored) {}
            String base = anyMac ? I18n.t("完整（") + n + I18n.t(" 条，HMAC 链）") : I18n.t("完整（") + n + I18n.t(" 条，SHA-256 链）");
            if (skippedMac > 0) base += I18n.t("；其中 ") + skippedMac + I18n.t(" 条 native 记录本版跳过强校验（native 审计已默认关闭）");
            return base;
        } catch (Throwable t) {
            return I18n.t("无法校验：") + t.getClass().getSimpleName();
        }
    }

    /** 自检是静态入口，旁证文件也按同样规则读一遍（只读，不写基线）。 */
    private static boolean headStampOkStatic(Context c, int count, String head) {
        try {
            java.io.File f = new java.io.File(c.getFilesDir(), ".ah");
            if (!f.exists() || f.length() > 256) return !f.exists() ? true : false;
            byte[] b = new byte[(int) f.length()];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int off = 0, r;
                while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
                String[] p = new String(b, 0, off, StandardCharsets.US_ASCII).trim().split("\\|");
                if (p.length != 2) return false;
                if (Integer.parseInt(p[0].trim()) != count) return false;
                String hh = p[1].trim();
                return hh.isEmpty() ? head.isEmpty() : hh.equals(head);
            }
        } catch (Throwable t) {
            return true;
        }
    }

    /** 5.5.166：开发者入口里的「环境自检」——只报状态，不含密钥，方便直接截图排查打不开的原因。 */
    /* 5.5.179：自检按钮点一次就要 PBKDF2 30 万次（约 0.2-0.4 秒，还在 UI 线程上），
     * 而结果只取决于 pwd_h 这串哈希本身。按哈希串缓存，改密后串变了自然重算。 */
    private static volatile String defCacheKey = null;
    private static volatile boolean defCacheVal = true;

    private static boolean isDefaultHash(Context c, String hash) {
        if (hash == null || hash.isEmpty()) return true;
        if (hash.equals(defCacheKey)) return defCacheVal;
        boolean v;
        try {
            v = new AdminBridge(c, null).matches(DEF_PWD);
        } catch (Throwable t) {
            v = true;
        }
        defCacheKey = hash;
        defCacheVal = v;
        return v;
    }

    public static String diag(Context c) {
        StringBuilder b = new StringBuilder();
        String ver = "?", code = "?";
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            ver = pi.versionName; code = String.valueOf(pi.versionCode);
        } catch (Throwable ignored) {}
        b.append(I18n.t("IK 开发者后台自检\n版本：")).append(ver).append("（").append(code).append("）\n");

        int err = -1;
        try { err = PanelLoader.errNow(); } catch (Throwable t) { err = -999; }
        b.append(I18n.t("原生库：")).append(err == -999 ? I18n.t("未加载") : I18n.t("已加载")).append("（nativeErr=").append(err).append("）\n");

        b.append(I18n.t("密文段数：")).append(PanelLoader.stageCount(c)).append(I18n.t("（应为 2）\n"));

        String sig = null;
        try { sig = PanelLoader.signSha1ForDiag(c); } catch (Throwable ignored) {}
        b.append(I18n.t("签名 SHA-1：")).append(sig == null || sig.isEmpty() ? I18n.t("读不到")
                : (sig.length() > 12 ? sig.substring(0, 12) + "…" : sig)).append('\n');

        int np = -1, jp = -1;
        try { np = PanelLoader.probeNative(); } catch (Throwable ignored) {}
        try { jp = PanelLoader.probeJava(); } catch (Throwable ignored) {}
        b.append(I18n.t("环境探针：native=")).append(probeWord(np)).append(" / java=").append(probeWord(jp)).append('\n');

        long nowMs = nowEl();
        boolean ok = unlocked && nowMs < sessionUntil;
        long absCap = sessionStart > 0 ? sessionStart + sessionMsAbs() : 0;
        b.append(I18n.t("会话状态：")).append(ok ? I18n.t("未锁定，剩余 ") + ((sessionUntil - nowMs) / 1000) + I18n.t(" 秒") : I18n.t("已锁定"));
        if (ok && absCap > 0) b.append(I18n.t("（本轮登录还剩 ")).append((absCap - nowMs) / 60000).append(I18n.t(" 分钟到绝对上限）"));
        b.append('\n');
        // 5.5.182（0541）：锁策略从表里念出来，自检显示的就是实际生效的数字
        b.append(I18n.t("锁策略：")).append(LockPolicy.describe()).append('\n');

        b.append(I18n.t("审计链：")).append(auditChainState(c)).append('\n');

        try {
            String cr = CrashLogger.last(c);
            if (cr == null || cr.isEmpty()) {
                b.append(I18n.t("最近崩溃：无\n"));
            } else {
                int nl = cr.indexOf('\n');
                String head = nl > 0 ? cr.substring(0, Math.min(nl, 40)) : cr.substring(0, Math.min(cr.length(), 40));
                b.append(I18n.t("最近崩溃：")).append(head.contains("time:") ? head.replace("time: ", "") : I18n.t("有记录（关于→反馈可看详情）")).append('\n');
            }
        } catch (Throwable ignored) {}

        try {
            android.content.SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            // 5.5.182（0601）：锁定状态已迁到加密文件，这里走同一个读取口，不能再直接读明文键
            long[] lk = readLockPair(c, sp);
            long left = lk[1] - wallNow();
            b.append(I18n.t("登录封禁：累计错 ")).append(lk[0]).append(I18n.t(" 次"));
            b.append(left > 0 ? I18n.t("，锁定中，还剩 ") + ((left + 59999) / 60000) + I18n.t(" 分钟\n") : I18n.t("，当前未锁定\n"));
            String el = entryLockLeft(c);
            b.append(I18n.t("入口暂停：")).append("0".equals(el) ? I18n.t("无\n") : I18n.t("还剩 ") + ((Long.parseLong(el) + 59) / 60) + I18n.t(" 秒\n"));
            b.append(I18n.t("锁定状态存储：加密文件 + 密文副本（旧明文已于本轮迁移）\n"));
        } catch (Throwable ignored) {}

        String last = PanelLoader.lastError();
        if (last == null || last.isEmpty()) last = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("last_fail", "");
        if (last == null || last.isEmpty()) last = c.getSharedPreferences("ik_panel_diag", Context.MODE_PRIVATE).getString("last_fail", "");
        b.append(I18n.t("上次失败：")).append(last == null || last.isEmpty() ? I18n.t("无记录（最近一次加载正常）") : last).append('\n');
        try {
            String tail = DiagLog.tail(1200);
            if (tail != null && !tail.trim().isEmpty()) {
                b.append(I18n.t("\n最近诊断（尾部）：\n")).append(DiagLog.scrub(tail).trim()).append('\n');
            }
        } catch (Throwable ignored) {}

        // 5.5.176：改过密码后 "pwd" 明文键就被删掉、换成 pwd_h 哈希了，
        // 原来这里读默认值 DEF_PWD 一比，永远得出“仍是出厂口令”，改过的人也被催一遍。
        boolean defPwd;
        try {
            android.content.SharedPreferences sp2 = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String h = sp2.getString("pwd_h", "");
            defPwd = !hasHash(sp2.getAll()) || isDefaultHash(c, h);
        } catch (Throwable t) { defPwd = true; }
        int auditN = 0;
        try {
            auditN = new org.json.JSONArray(
                    c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("audit", "[]")).length();
        } catch (Throwable ignored) {}
        b.append(I18n.t("审计条数：")).append(auditN).append(" / 50\n");
        b.append(I18n.t("审计写入：")).append(auditWriteFail ? I18n.t("上次写盘失败（可能磁盘满/无权限）") : I18n.t("正常")).append('\n');
        b.append(I18n.t("审计文件：")).append(auditFileState(c)).append('\n');
        b.append(I18n.t("剪贴板敏感标记：")).append(clipSensitiveOk
                ? I18n.t("支持（系统预览不显示内容）")
                : I18n.t("不支持（Android 13 以下，历史里仍看得到，请手动清空）")).append('\n');
        b.append(I18n.t("默认口令：")).append(defPwd ? I18n.t("仍是出厂口令（建议改掉）") : I18n.t("已改过")).append('\n');
        b.append(I18n.t("\n长按可全选复制，直接发给开发者。"));
        return b.toString();
    }

    /** 5.5.168：给原生自检弹窗用的复制（不需要会话，内容本来就不含密钥）。 */
    public static void copyText(Context c, String t) {
        clipDirty = true;   // 5.5.177：诊断文本也进了剪贴板，上锁时要一起清
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            android.content.ClipData cd =
                    android.content.ClipData.newPlainText("ik-diag", t == null ? "" : t);
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    android.os.PersistableBundle ex = new android.os.PersistableBundle();
                    ex.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
                    cd.getDescription().setExtras(ex);
                } catch (Throwable ignored) {}
            } else {
                clipSensitiveOk = false;
            }
            cm.setPrimaryClip(cd);
            clipDirty = true;
        } catch (Throwable ignored) {}
    }

    private static String probeWord(int f) {
        if (f == -1) return I18n.t("取不到");
        if (f == 0) return I18n.t("正常");
        StringBuilder w = new StringBuilder();
        if ((f & 1) != 0) w.append(I18n.t("调试器 "));
        if ((f & 2) != 0) w.append("frida ");
        if ((f & 4) != 0) w.append("gadget ");
        if ((f & 8) != 0) w.append("gdb ");
        if ((f & 16) != 0) w.append("xposed ");
        return I18n.t("命中 ") + w.toString().trim();
    }

    /** 5.5.165：会话还剩多少秒（页面右上角显示，快到期前能自己判断要不要先保存）。 */
    private String sessionLeft() {
        // 5.5.176：这里原来调 sessionOk() 会续期，等于页面挂着自己给自己续命；改成只看不续
        if (!sessionOk(false)) return "0";
        long l = (sessionUntil - nowEl() + 999) / 1000;
        return String.valueOf(Math.max(0, l));
    }

    /** 5.5.165：把整份审计复制到剪贴板，方便直接贴给别人看（里面没有密钥，只有事件）。 */
    private String copyAudit() {
        if (!sessionOk()) return "nosession";
        String a = auditLog();
        if (a == null || a.length() < 3 || "[]".equals(a)) return "empty";
        if (!copy(a)) return "fail";
        // 5.5.181：整份审计贴在剪贴板里没人管，一贴就是几天。90 秒后自动再清一刀
        // （Android 13 以下没有敏感标记，这一步基本是唯一的兜底）。
        scheduleClipWipe();
        return "ok";
    }

    /** 5.5.181：延时清剪贴板；期间又复制过就由新的那次重置计时。 */
    private static volatile long clipWipeAt = 0;

    private void scheduleClipWipe() {
        final long at = nowEl() + 90000L;
        final Context c0 = ctx;
        clipWipeAt = at;
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (clipWipeAt != at) return;      // 期间又复制过，交给新的计时
                if (!clipDirty) return;
                try { wipeClipNow(c0); } catch (Throwable ignored) {}
            }, 90000L);
        } catch (Throwable ignored) {}
    }

    /** 最近 50 条后台操作，JSON 数组，倒序。 */
    String auditLog() {
        // 5.5.182（0002）：看审计不续期
        if (!sessionOk(false)) return "[]";
        String raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("audit", "[]");
        JSONArray arr;
        try { arr = new JSONArray(raw); } catch (Throwable t) { return raw; }
        if (!chainOk(arr)) {
            DiagLog.mark("本地工具", "audit-chain", "broken");
            try {
                JSONObject warn = new JSONObject();
                warn.put("t", new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                        .format(new java.util.Date()));
                warn.put("w", I18n.t("审计链断裂：有记录被外部删除或修改（本次起重新计链）"));
                JSONArray out = new JSONArray();
                out.put(warn);
                for (int i = 0; i < arr.length(); i++) out.put(arr.get(i));
                return out.toString();
            } catch (Throwable ignored) {}
        }
        return raw;
    }

    /**
     * 5.5.160：从最旧一条带 h 的记录开始往后验哈希链。
     * 5.5.159 及更早的老记录没有 h 字段，作为 legacy 跳过（不算断链）。
     */
    private boolean chainOk(JSONArray arr) {
        // 5.5.175：判定逻辑收拢到 auditChainState 一处，页面与自检不会给出两种结论。
        boolean firstRun = true;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && o.optString("h", "").length() == 64) { firstRun = false; break; }
        }
        if (firstRun) {
            // 全是 5.5.160 之前的老记录（没有 h 字段）：当作可信基线，顺手把旁证补上
            JSONObject top0 = arr.optJSONObject(0);
            writeAuditStamp(arr.length(), top0 == null ? "" : top0.optString("h", ""));
            return true;
        }
        boolean ok = auditChainState(ctx).startsWith(I18n.t("完整"));
        if (ok) {
            // 旁证文件缺失时顺手补一次基线（不动已有值，避免把“被改过”洗成正常）
            try {
                if (!auditStamp().exists()) {
                    JSONObject top = arr.optJSONObject(0);
                    writeAuditStamp(arr.length(), top == null ? "" : top.optString("h", ""));
                }
            } catch (Throwable ignored) {}
        }
        return ok;
    }

    /** 审计计数/链头的旁证文件，与审计本体分开存；清一个就露馅。 */
    private java.io.File auditStamp() {
        return new java.io.File(ctx.getFilesDir(), ".ah");
    }

    private boolean headStampOk(int count, String head) {
        try {
            java.io.File f = auditStamp();
            if (!f.exists()) {          // 第一次跑（升级上来）：以当前状态为基线，不误报
                writeAuditStamp(count, head);
                return true;
            }
            if (f.length() > 256) return false;
            byte[] b = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            in.close();
            String[] p = new String(b, StandardCharsets.US_ASCII).trim().split("\\|");
            if (p.length != 2) return false;
            int c = Integer.parseInt(p[0].trim());
            String h = p[1].trim();
            return c == count && h.equals(head);
        } catch (Throwable t) {
            return true;
        }
    }

    private void writeAuditStamp(int count, String head) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(auditStamp(), false);
            out.write((count + "|" + head).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            out.close();
        } catch (Throwable ignored) {}
    }

    private static String sha256Hex(String s) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) sb.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    // ---------------- 5.6.71：审计 MAC 的 crash 自愈 ----------------
    //
    // 「开发者密码输错就闪退」这条排查到最后，Java 侧能包的都包了（verifyPassword 已经只返回对/错），
    // 唯一一种 catch 不住的情况是：audit 里的 native 调用（PanelLoader.auditMac → libikguard）
    // 直接把进程打死（SIGSEGV / abort），这时候抛的是信号，不是异常，try/catch 一行都不生效。
    // 所以给这条调用加一个「上次是不是死在这儿」的探针：
    //   调之前先落一个标记文件（同步入盘），活着回来就删；
    //   下次再进来发现标记还在 = 上一次进程就是死在这个 native 调用里，
    //   于是永久关掉 native 通道，改用纯 Java 哈希链，进程不再有机会死第二次。

    private static final String NATIVE_AUDIT_MARKER = "audit-native.pending";

    /** 给崩溃记录页看：native 审计通道是不是已经被自愈机制关掉了。 */
    public static boolean nativeAuditOff(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("no_native_audit", false);
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean nativeAuditAllowed() {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            // 5.6.107：默认不再走 native。审计链的 MAC 只是「事后能不能证明记录没被改写」，
            // 换成纯 Java 哈希链完全不影响功能；而 so 里的信号崩溃 try/catch 一行都拦不住，
            // 这就是「开发者入口输完密码直接闪退」唯一 catch 不住的那条路。
            // 想要 native 链的人在开发者后台显式打开 native_audit_on 即可；自愈关掉过的仍然优先听它。
            if (sp.getBoolean("no_native_audit", false)) return false;
            return sp.getBoolean("native_audit_on", false);
        } catch (Throwable t) {
            return false;
        }
    }

    private void disableNativeAudit(String why) {
        try {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putBoolean("no_native_audit", true).apply();
            DiagLog.mark("本地工具", "native-audit-off", why == null ? "" : why);
        } catch (Throwable ignored) {}
    }

    private java.io.File nativeMarker() {
        java.io.File dir = ctx.getFilesDir();
        return dir == null ? null : new java.io.File(dir, NATIVE_AUDIT_MARKER);
    }

    /**
     * 带自愈的审计 MAC：能走 native 就走 native（链式密钥在 so 里），
     * 一旦发现上次死在 native 里就永久降级到 Java 链，保证不再第二次闪退。
     */
    private String auditMacGuarded(String prev, String ts, String what) {
        java.io.File marker = null;
        try {
            marker = nativeMarker();
            if (marker != null && marker.exists()) {
                // 上次调用没回来 → 这条链路会把进程打死
                //noinspection ResultOfMethodCallIgnored
                marker.delete();
                disableNativeAudit("marker-left");
                return sha256Hex(ts + "|" + what + "|" + prev);
            }
        } catch (Throwable ignored) {}
        if (!nativeAuditAllowed()) return sha256Hex(ts + "|" + what + "|" + prev);
        try {
            if (marker != null) {
                java.io.FileOutputStream o = new java.io.FileOutputStream(marker, false);
                o.write(1);
                o.getFD().sync();
                o.close();
            }
            String mac = PanelLoader.auditMac(prev, ts, what);
            return mac == null ? "" : mac;
        } catch (Throwable t) {
            DiagLog.mark("本地工具", "audit-mac-err", t.getClass().getSimpleName());
            return "";
        } finally {
            try { if (marker != null && marker.exists()) marker.delete(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 「只记一条，不碰 native」的审计：入口口令失败这条路专用。
     * 失败提示要立刻回到界面上，不值得为了链式 MAC 赌一次 native 崩溃。
     */
    private void auditSoft(String what) {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray arr;
            try { arr = new JSONArray(sp.getString("audit", "[]")); } catch (Throwable t) { arr = new JSONArray(); }
            JSONObject o = new JSONObject();
            String ts = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                    .format(new java.util.Date());
            o.put("t", ts);
            o.put("w", what);
            String prev = "";
            JSONObject newest = arr.optJSONObject(0);
            if (newest != null) prev = newest.optString("h", "");
            o.put("h", sha256Hex(ts + "|" + what + "|" + prev));
            o.put("v", 1);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < arr.length() && i < 49; i++) out.put(arr.get(i));
            sp.edit().putString("audit", out.toString()).apply();
        } catch (Throwable ignored) {}
    }


    private void audit(String what) {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray arr;
            try { arr = new JSONArray(sp.getString("audit", "[]")); } catch (Throwable t) { arr = new JSONArray(); }
            JSONObject o = new JSONObject();
            String ts = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                    .format(new java.util.Date());
            o.put("t", ts);
            o.put("w", what);
            // 5.5.161：链式 MAC 改到 so 里算（5.5.160 的纯 SHA-256 链，写个脚本就能整条重算，等于白记）。
            String prev = "";
            JSONObject newest = arr.optJSONObject(0);
            if (newest != null) prev = newest.optString("h", "");
            // 5.6.71：走带自愈的通道，上次要是死在这个 native 调用里就永久改走 Java 链
            String mac = auditMacGuarded(prev, ts, what);
            if (mac.length() == 64) {
                o.put("h", mac);
                o.put("v", 2);
            } else {
                o.put("h", sha256Hex(ts + "|" + what + "|" + prev));
            }
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < arr.length() && i < 49; i++) out.put(arr.get(i));
            // 5.5.178：这里原来是 apply()（异步入盘），紧接着同步写 .ah 旁证——
            // 进程在两者之间被杀，就会出现“数组还是旧的、旁证已是新的”，下次自检误报“旁证不符”。
            // 50 条的 JSON 很小，改同步 commit 让顺序确定。
            // 5.5.181：commit 的返回值以前没人看——磁盘满/无权限时这条记录等于没写，自检还显示「正常」。
            boolean wrote = sp.edit().putString("audit", out.toString()).commit();
            if (!wrote) {
                auditWriteFail = true;
                DiagLog.mark("本地工具", "audit-write", "commit-failed");
            } else {
                auditWriteFail = false;
            }
            writeAuditStamp(out.length(), o.optString("h", ""));
            // 5.5.185（清单 0473）：prefs 里只留 50 条，出问题想倒查三天前的操作就没了。
            // 另存一份追加到私有目录 audit.log，1MB 轮转、留 3 份，不加密是因为描述里没有口令、
            // 且这目录别的应用读不到；被 root 备份出去也只有“什么时候点了什么”。
            appendAuditFile(ts, what, o.optString("h", ""));
        } catch (Throwable ignored) {}
    }

    private static final long AUDIT_FILE_MAX = 1024L * 1024L;
    private static final int AUDIT_FILE_KEEP = 3;

    private void appendAuditFile(String ts, String what, String h) {
        try {
            java.io.File dir = ctx.getFilesDir();
            if (dir == null) return;
            java.io.File f = new java.io.File(dir, "audit.log");
            if (f.exists() && f.length() >= AUDIT_FILE_MAX) rotateAuditFile(dir);
            String line = ts + "\t" + (h.length() >= 8 ? h.substring(0, 8) : h) + "\t"
                    + (what == null ? "" : what.replace('\n', ' ').replace('\r', ' ')) + "\n";
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true);
            try {
                fo.write(line.getBytes(StandardCharsets.UTF_8));
            } finally {
                try { fo.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            DiagLog.mark("本地工具", "audit-file", t.getClass().getSimpleName());
        }
    }

    /** audit.log → .1 → .2，最老的 .2 直接丢，只留 AUDIT_FILE_KEEP 份。 */
    private void rotateAuditFile(java.io.File dir) {
        try {
            java.io.File oldest = new java.io.File(dir, "audit.log." + (AUDIT_FILE_KEEP - 1));
            if (oldest.exists()) oldest.delete();
            for (int i = AUDIT_FILE_KEEP - 2; i >= 1; i--) {
                java.io.File a = new java.io.File(dir, "audit.log." + i);
                if (a.exists()) a.renameTo(new java.io.File(dir, "audit.log." + (i + 1)));
            }
            java.io.File cur = new java.io.File(dir, "audit.log");
            if (cur.exists()) cur.renameTo(new java.io.File(dir, "audit.log.1"));
            DiagLog.mark("本地工具", "audit-rotate", "ok");
        } catch (Throwable t) {
            DiagLog.mark("本地工具", "audit-rotate", t.getClass().getSimpleName());
        }
    }

    /** 自检里显示的审计落盘情况：当前文件大小 + 已轮转份数。 */
    static String auditFileState(Context c) {
        try {
            java.io.File dir = c.getFilesDir();
            if (dir == null) return I18n.t("不可用");
            java.io.File f = new java.io.File(dir, "audit.log");
            long len = f.exists() ? f.length() : 0;
            int n = 0;
            for (int i = 1; i < AUDIT_FILE_KEEP; i++) {
                if (new java.io.File(dir, "audit.log." + i).exists()) n++;
            }
            return String.format(java.util.Locale.US, I18n.t("%.1f KB / 上限 1.0 MB，已轮转 %d 份"),
                    len / 1024.0, n);
        } catch (Throwable t) {
            return I18n.t("读取失败");
        }
    }

    String changePwd(String oldP, String newP) {
        if (!sessionOk()) return I18n.t("未登录");
        String o = norm(oldP);
        String n = norm(newP);
        // 5.5.177：norm() 会把符号、空格、下划线统统剥掉，于是“P@ssw0rd!”被静默存成“Pssw0rd”，
        // 用户以为设了个带符号的强密码，实际强度掉了还不知情。改密时直接说清楚，别默默改人的密码。
        if (hasIllegal(newP)) return I18n.t("新密码只能用数字和字母（符号和空格不会被保存）");
        if (!matches(o)) return I18n.t("原密码不对");
        if (n.length() < 8 || n.length() > 16) return I18n.t("新密码需 8-16 位数字或字母");
        // 5.5.183（0112）：纯数字超过 10 位基本就是手机号/生日串，一眼能猜，直接挡掉
        if (n.length() > 10 && n.matches("[0-9]+")) return I18n.t("纯数字不要超过 10 位（别用手机号）");
        // 5.5.176：改成同一个密码等于没改，还白记一条“修改后台密码”
        if (n.equals(o)) return I18n.t("新密码不能与原密码相同");
        if (DEF_PWD.equals(n)) return I18n.t("不能设成默认密码");
        // 5.5.173：光有长度没用，"12345678"、"aaaaaaaa"、"12121212" 一样是一猜就中。
        String weak = weakReason(n);
        if (weak != null) return weak;
        android.content.SharedPreferences.Editor ce = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit();
        writeLockPair(ctx, ce, 0, 0);
        storePwd(ce, n);
        ce.apply();
        audit(I18n.t("修改后台密码"));
        sessionStart = nowEl();
        sessionUntil = sessionStart + sessionLen();
        // 5.5.169：说“立即生效”就得真生效——改完 400ms 自动作废会话并回登录页
        try {
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> lockNow(I18n.t("密码已修改，请用新密码重新登录")), 400);
        } catch (Throwable ignored) {}
        return "ok";
    }

    /**
     * 5.5.173：明显弱口令的判定。只挡“一眼能猜”的几类，不追求复杂度评分——
     * 后台是单人用的，规则太苛会让人把密码写在便签上，反而更差。
     */
    private static String weakReason(String n) {
        if (n == null || n.isEmpty()) return I18n.t("新密码不能为空");
        // 全同字符
        boolean same = true;
        for (int i = 1; i < n.length(); i++) if (n.charAt(i) != n.charAt(0)) { same = false; break; }
        if (same) return I18n.t("不能用全部相同的字符");
        // 逐位 +1 / -1（含 9→0、z→a 回绕），如 12345678、abcdefgh、87654321
        boolean up = true, down = true;
        for (int i = 1; i < n.length(); i++) {
            char a = n.charAt(i - 1), b = n.charAt(i);
            char ua = a == '9' ? '0' : (a == 'z' ? 'a' : (a == 'Z' ? 'A' : (char) (a + 1)));
            char da = a == '0' ? '9' : (a == 'a' ? 'z' : (a == 'A' ? 'Z' : (char) (a - 1)));
            if (b != ua) up = false;
            if (b != da) down = false;
        }
        if (up || down) return I18n.t("不能用连续递增或递减的字符");
        // 1-2 位循环重复，如 12121212、abababab
        for (int period = 1; period <= 2; period++) {
            boolean rep = true;
            for (int i = period; i < n.length(); i++) {
                if (n.charAt(i) != n.charAt(i - period)) { rep = false; break; }
            }
            if (rep) return I18n.t("不能用简单重复的组合");
        }
        // 同一个字符占绝大多数（8 位里 6 位相同）
        int[] cnt = new int[128];
        int max = 0;
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (ch < 128 && ++cnt[ch] > max) max = cnt[ch];
        }
        if (max >= n.length() - 1) return I18n.t("同一个字符出现太多次");
        // 5.5.176：常见口令/本项目相关词做子串拦截。以前只挡“结构弱”，
        // 像 admin123、ik2024、password1、5201314xx 这种结构上分散、实际一猜就中的反而放过。
        String low = n.toLowerCase(java.util.Locale.US);
        String[] common = {"admin", "root", "password", "passwd", "qwerty", "iloveyou",
                "letmein", "abc123", "123456", "654321", "5201314", "1314520", "ik2024", "ik2025", "iktools"};
        for (String cw : common) if (low.contains(cw)) return I18n.t("新密码里含常见口令片段（") + cw + "）";
        return null;
    }

    boolean copy(String text) {
        // 5.5.180：整份审计最多也就几十 KB，别的调用最多复制一行；再长就是在拿剪贴板当搬运工
        if (text != null && text.length() > 131072) return false;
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
            } else {
                // 5.5.181：13 以下没有这个标记，系统剪贴板历史和预览会照常显示内容。
                // 不能拦着用户复制，但要让自检能说清「这台机器清不干净」，别再让人以为已经安全了。
                clipSensitiveOk = false;
            }
            cm.setPrimaryClip(cd);
            clipDirty = true;
            return true;
        } catch (Throwable t) { return false; }
    }

    boolean saveNotice(String json) {
        if (!sessionOk()) return false;
        try {
            // 5.5.180：公告会整份进 SharedPreferences，每次启动都要读出来解码。
            // 原来不设上限，粘一篇几 MB 的东西进去，之后每次读公告都卡；这里卡住尺寸。
            if (json == null || json.length() > 32768) return false;
            JSONObject o = new JSONObject(json);
            if (o.optString("title", "").length() > 120) return false;
            if (o.optString("body", "").length() > 8192) return false;
            if (o.optString("content", "").length() > 8192) return false;
            NoticeCenter.save(ctx, json);
            audit(I18n.t("保存公告草稿"));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    String data(String pwd) {
        // 5.5.170：删掉“带密码直接取数就开新会话”的兼容分支。
        // 那条路等于让任何能执行页面脚本的人绕过登录页顺序直接取全量设备数据；
        // 现在只认已建立的会话，会话不在就回 unauthorized（页面会显示“无权限”）。
        // 5.5.182（0002）：取数是页面自动轮询，不续期
        if (!sessionOk(false)) return "{\"error\":\"unauthorized\"}";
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
