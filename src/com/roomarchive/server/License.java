package com.roomarchive.server;

import java.nio.charset.Charset;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 卡密核心（纯 Java，不依赖 Android，便于在 PC 上和发卡端做一致性测试）。
 *
 * 格式与 tools/license-server/license_core.py 逐字节一致：
 *   IK1-XXXX-XXXX-…   Crockford Base32（去掉 I L O U）
 *   [0] ver=1  [1] kind(0 本体/1 插件)  [2] plen  插件 id  [..]days(u16) [..]serial(u32) [..]issued(u32)
 *   末尾 10 字节 = HMAC-SHA256(secret, 前面全部)[:10]
 *
 * 为什么用截断 HMAC 而不是 RSA：卡密要能手抄，RSA-2048 一段就 400+ 字符。
 * 80 bit 的校验码足够挡住「随手改一个字符」，配合在线兜底还能封卡。
 */
public final class License {

    /**
     * 发卡端 tools/license-server/secret.txt 必须和这里一模一样。
     * secret.txt / licenses.db / admin_token.txt 都不进版本库（见 .gitignore），也不进完整包 ——
     * 密钥一旦进公开仓库，谁都能自己造卡。
     */
    public static final byte[] SECRET =
            "WQ47R4MPL2IXQOGRW7YTHSFLND2D35ITZBGXHWI=".getBytes(Charset.forName("UTF-8"));

    public static final int VER = 1;
    public static final int KIND_BODY = 0;
    public static final int KIND_PLUGIN = 1;
    private static final int SIG_LEN = 10;
    private static final String PREFIX = "IK1";
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private License() {}

    /** 卡密本身有问题（抄错 / 过期 / 不是给这个插件的）。消息可以直接给用户看。 */
    public static final class Err extends Exception {
        public Err(String msg) { super(msg); }
    }

    public static final class Info {
        public int kind;
        public String plugin = "";
        public int days;
        public int serial;
        public int issued;
        public int expire;
        public boolean permanent;
        /** 还剩几天（永久为 0）。 */
        public int left;
        public String code = "";

        public boolean activeNow() {
            return permanent || dayOf(System.currentTimeMillis()) <= expire;
        }
    }

    // ---------------- Base32（Crockford） ----------------

    public static String b32encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int bits = 0, value = 0;
        for (byte b : data) {
            value = (value << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                sb.append(ALPHABET.charAt((value >> bits) & 0x1F));
            }
        }
        if (bits > 0) sb.append(ALPHABET.charAt((value << (5 - bits)) & 0x1F));
        return sb.toString();
    }

    public static byte[] b32decode(String text) throws Err {
        if (text == null) throw new Err("卡密是空的");
        StringBuilder clean = new StringBuilder();
        for (char raw : text.toUpperCase(Locale.US).toCharArray()) {
            char c = raw;
            if (c == 'I' || c == 'L') c = '1';
            else if (c == 'O') c = '0';
            else if (c == 'U') c = 'V';
            if (c == '-' || Character.isWhitespace(c)) continue;
            clean.append(c);
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int bits = 0, value = 0;
        for (int i = 0; i < clean.length(); i++) {
            int idx = ALPHABET.indexOf(clean.charAt(i));
            if (idx < 0) throw new Err("卡密里有不认识的字符：" + clean.charAt(i));
            value = (value << 5) | idx;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                out.write((value >> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }

    // ---------------- HMAC ----------------

    private static byte[] mac(byte[] payload) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(SECRET, "HmacSHA256"));
            byte[] full = m.doFinal(payload);
            byte[] cut = new byte[SIG_LEN];
            System.arraycopy(full, 0, cut, 0, SIG_LEN);
            return cut;
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    // ---------------- 生成 / 校验 ----------------

    private static byte[] payload(int kind, String plugin, int days, int serial, int issued)
            throws Err {
        byte[] raw = (plugin == null ? "" : plugin).getBytes(UTF8);
        if (raw.length > 40) throw new Err("插件 id 太长（最多 40 字节）");
        if (days < 0 || days > 65535) throw new Err("天数超出范围（0–65535，0 表示永久）");
        byte[] p = new byte[3 + raw.length + 10];
        p[0] = (byte) VER;
        p[1] = (byte) kind;
        p[2] = (byte) raw.length;
        System.arraycopy(raw, 0, p, 3, raw.length);
        int pos = 3 + raw.length;
        p[pos] = (byte) ((days >> 8) & 0xFF);
        p[pos + 1] = (byte) (days & 0xFF);
        p[pos + 2] = (byte) ((serial >>> 24) & 0xFF);
        p[pos + 3] = (byte) ((serial >>> 16) & 0xFF);
        p[pos + 4] = (byte) ((serial >>> 8) & 0xFF);
        p[pos + 5] = (byte) (serial & 0xFF);
        p[pos + 6] = (byte) ((issued >>> 24) & 0xFF);
        p[pos + 7] = (byte) ((issued >>> 16) & 0xFF);
        p[pos + 8] = (byte) ((issued >>> 8) & 0xFF);
        p[pos + 9] = (byte) (issued & 0xFF);
        return p;
    }

    /** 生成卡密（正常只有发卡端用；离线自测也能用）。 */
    public static String makeCode(int kind, String plugin, int days, int serial, int issued)
            throws Err {
        byte[] pay = payload(kind, plugin, days, serial, issued);
        byte[] sig = mac(pay);
        byte[] all = new byte[pay.length + sig.length];
        System.arraycopy(pay, 0, all, 0, pay.length);
        System.arraycopy(sig, 0, all, pay.length, sig.length);
        String text = b32encode(all);
        StringBuilder sb = new StringBuilder(PREFIX).append('-');
        for (int i = 0; i < text.length(); i += 4) {
            if (i > 0) sb.append('-');
            sb.append(text, i, Math.min(text.length(), i + 4));
        }
        return sb.toString();
    }

    /** 验签 + 解析（不判断是否过期）。 */
    public static Info parse(String code) throws Err {
        String text = code == null ? "" : code.trim();
        if (text.isEmpty()) throw new Err("卡密是空的");
        if (text.toUpperCase(Locale.US).startsWith(PREFIX)) text = text.substring(PREFIX.length());
        byte[] raw = b32decode(text);
        if (raw.length < 3 + 2 + 4 + 4 + SIG_LEN) throw new Err("卡密长度不对，可能少抄了一段");

        byte[] pay = new byte[raw.length - SIG_LEN];
        System.arraycopy(raw, 0, pay, 0, pay.length);
        byte[] sig = new byte[SIG_LEN];
        System.arraycopy(raw, pay.length, sig, 0, SIG_LEN);

        byte[] want = mac(pay);
        int diff = want.length ^ sig.length;
        for (int i = 0; i < Math.min(want.length, sig.length); i++) diff |= (want[i] ^ sig[i]);
        if (diff != 0) throw new Err("卡密校验不通过：请检查有没有抄错字符，或这张卡不是 IK 发的");

        Info info = new Info();
        info.code = text;
        if (pay[0] != (byte) VER) throw new Err("卡密版本不认识：" + pay[0]);
        info.kind = pay[1] & 0xFF;
        int plen = pay[2] & 0xFF;
        int pos = 3;
        if (pos + plen + 10 > pay.length) throw new Err("卡密内容不完整");
        info.plugin = new String(pay, pos, plen, UTF8);
        pos += plen;
        info.days = ((pay[pos] & 0xFF) << 8) | (pay[pos + 1] & 0xFF);
        info.serial = ((pay[pos + 2] & 0xFF) << 24) | ((pay[pos + 3] & 0xFF) << 16)
                | ((pay[pos + 4] & 0xFF) << 8) | (pay[pos + 5] & 0xFF);
        int issued = ((pay[pos + 6] & 0xFF) << 24) | ((pay[pos + 7] & 0xFF) << 16)
                | ((pay[pos + 8] & 0xFF) << 8) | (pay[pos + 9] & 0xFF);
        info.issued = issued;
        info.permanent = info.days == 0;
        info.expire = info.permanent ? 0 : issued + info.days;
        return info;
    }

    /** 验签 + 判断此刻能不能用；plugin 非空时还要求卡是给这个插件的（本体卡也能开插件）。 */
    public static Info verify(String code, String plugin) throws Err {
        Info info = parse(code);
        if (info.kind == KIND_PLUGIN && plugin != null && !plugin.isEmpty()
                && !info.plugin.isEmpty() && !info.plugin.equals(plugin)) {
            throw new Err("这张卡是给插件 " + info.plugin + " 的，不是 " + plugin);
        }
        int now = dayOf(System.currentTimeMillis());
        if (!info.permanent && now > info.expire) {
            throw new Err("这张卡 " + dayStr(info.expire) + " 就已经到期了");
        }
        info.left = info.permanent ? 0 : Math.max(0, info.expire - now);
        return info;
    }

    // ---------------- 日期 ----------------

    public static int dayOf(long millis) {
        return (int) (millis / 86400000L);
    }

    public static String dayStr(int epochDay) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(epochDay * 86400000L));
    }
}
