package com.roomarchive.server;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 5.6.108：极简 X.509 证书生成器（纯 DER 手工拼装，不引 BouncyCastle）。
 *
 * 为什么自己拼：工程是 --offline 构建，加不了新依赖；而抓包要用的就两件事——
 * 一张自签 CA（装进系统信任区）和按域名现签的叶子证书（SAN 里写域名）。
 * 这里只实现这两条路径需要的最小结构，其它字段一概不写，输出用 openssl 能验。
 */
public final class DerCert {

    private DerCert() {}

    /* ---------------- DER 基础 ---------------- */

    /** 长度编码：短式 / 长式。 */
    private static byte[] len(int n) {
        if (n < 0x80) return new byte[]{(byte) n};
        if (n < 0x100) return new byte[]{(byte) 0x81, (byte) n};
        if (n < 0x10000) return new byte[]{(byte) 0x82, (byte) (n >> 8), (byte) n};
        return new byte[]{(byte) 0x83, (byte) (n >> 16), (byte) (n >> 8), (byte) n};
    }

    private static byte[] tlv(int tag, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        byte[] l = len(body.length);
        o.write(l, 0, l.length);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    public static byte[] seq(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) if (p != null) o.write(p, 0, p.length);
        return tlv(0x30, o.toByteArray());
    }

    public static byte[] set(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) if (p != null) o.write(p, 0, p.length);
        return tlv(0x31, o.toByteArray());
    }

    public static byte[] integer(BigInteger v) {
        return tlv(0x02, v.toByteArray());
    }

    public static byte[] integer(long v) {
        return integer(BigInteger.valueOf(v));
    }

    /** OID 点分串 → DER。 */
    public static byte[] oid(String s) {
        String[] a = s.split("\\.");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(Integer.parseInt(a[0]) * 40 + Integer.parseInt(a[1]));
        for (int i = 2; i < a.length; i++) {
            long v = Long.parseLong(a[i]);
            byte[] tmp = new byte[10];
            int n = 0;
            do {
                tmp[n++] = (byte) (v & 0x7F);
                v >>= 7;
            } while (v != 0);
            for (int j = n - 1; j >= 0; j--) {
                int b = tmp[j];
                o.write(j == 0 ? b : (b | 0x80));
            }
        }
        return tlv(0x06, o.toByteArray());
    }

    public static byte[] nul() { return new byte[]{0x05, 0x00}; }

    public static byte[] utf8(String s) {
        try { return tlv(0x0C, s.getBytes("UTF-8")); } catch (Throwable t) { return tlv(0x0C, s.getBytes()); }
    }

    public static byte[] ia5(String s) {
        try { return tlv(0x16, s.getBytes("US-ASCII")); } catch (Throwable t) { return tlv(0x16, s.getBytes()); }
    }

    public static byte[] octet(byte[] b) { return tlv(0x04, b); }

    public static byte[] bits(byte[] b, int unused) {
        byte[] body = new byte[b.length + 1];
        body[0] = (byte) unused;
        System.arraycopy(b, 0, body, 1, b.length);
        return tlv(0x03, body);
    }

    public static byte[] bool(boolean v) { return new byte[]{0x01, 0x01, (byte) (v ? 0xFF : 0x00)}; }

    /** UTCTime（1950–2049 之间用这个，超出必须 GeneralizedTime）。 */
    public static byte[] utc(Date d) {
        SimpleDateFormat f = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String s = f.format(d);
        byte[] b = s.getBytes();
        return tlv(0x17, b);
    }

    public static byte[] genTime(Date d) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tlv(0x18, f.format(d).getBytes());
    }

    private static byte[] timeOf(Date d) {
        // 2037 之后必须换 GeneralizedTime，否则有些系统直接判非法
        return d.getTime() > 2177452800000L ? genTime(d) : utc(d);
    }

    /** [n] EXPLICIT 包裹。 */
    public static byte[] explicit(int n, byte[] inner) { return tlv(0xA0 | n, inner); }

    /** [n] 隐式原始（如 SAN 里的 dNSName [2]）。 */
    public static byte[] ctx(int n, byte[] inner) { return tlv(0x80 | n, inner); }

    /* ---------------- 证书结构 ---------------- */

    private static final String OID_SHA256_RSA = "1.2.840.113549.1.1.11";
    private static final String OID_CN = "2.5.4.3";
    private static final String OID_O = "2.5.4.10";
    private static final String OID_BASIC = "2.5.29.19";
    private static final String OID_KEYUSE = "2.5.29.15";
    private static final String OID_SKI = "2.5.29.14";
    private static final String OID_AKI = "2.5.29.35";
    private static final String OID_SAN = "2.5.29.17";
    private static final String OID_EKU = "2.5.29.37";

    private static byte[] algId() { return seq(oid(OID_SHA256_RSA), nul()); }

    private static byte[] name(String cn) {
        byte[] rdn = set(seq(oid(OID_CN), utf8(cn)));
        return seq(rdn);
    }

    private static byte[] nameCnO(String cn, String o) {
        byte[] a = set(seq(oid(OID_CN), utf8(cn)));
        byte[] b = set(seq(oid(OID_O), utf8(o)));
        return seq(a, b);
    }

    private static byte[] ext(String oidStr, boolean critical, byte[] valueDer) {
        return seq(oid(oidStr), critical ? bool(true) : null, octet(valueDer));
    }

    private static byte[] sha1(byte[] b) {
        try { return MessageDigest.getInstance("SHA-1").digest(b); } catch (Throwable t) { return new byte[20]; }
    }

    private static byte[] sign(byte[] tbs, PrivateKey key) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(key);
        s.update(tbs);
        return s.sign();
    }

    /** 新建 RSA 密钥对。 */
    public static KeyPair rsa(int bits) {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(bits);
            return g.generateKeyPair();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 签发一张自签 CA。 */
    public static byte[] selfSignedCa(String cn, String org, KeyPair kp, Date nb, Date na, BigInteger serial) throws Exception {
        byte[] issuer = nameCnO(cn, org);
        byte[] pub = kp.getPublic().getEncoded();
        byte[] keyId = sha1(pub);
        byte[] exts = seq(
                ext(OID_BASIC, true, seq(bool(true))),
                ext(OID_KEYUSE, true, bits(new byte[]{0x06}, 1)),   // keyCertSign(5) + cRLSign(6)
                ext(OID_SKI, false, octet(keyId))
        );
        byte[] tbs = seq(
                explicit(0, integer(2)),
                integer(serial),
                algId(),
                issuer,
                seq(timeOf(nb), timeOf(na)),
                issuer,
                pub,
                explicit(3, exts)
        );
        return seq(tbs, algId(), bits(sign(tbs, kp.getPrivate()), 0));
    }

    /**
     * 按域名签一张叶子证书。caSubject 必须与 CA 证书里的 subject 逐字节一致，
     * 这里用序列化后的 Name 直接传，避免「字符串看起来一样、字节不一样」导致链校验失败。
     */
    public static byte[] leafCert(String dns, PublicKey leafPub, byte[] caSubjectDer, String caSubjectText,
                                  PrivateKey caKey, PublicKey caPub,
                                  Date nb, Date na, BigInteger serial) throws Exception {
        byte[] pub = leafPub.getEncoded();
        byte[] caKeyId = sha1(caPub.getEncoded());
        byte[] san = seq(ctx(2, dns.getBytes("US-ASCII")));
        byte[] exts = seq(
                ext(OID_BASIC, true, seq(bool(false))),
                ext(OID_KEYUSE, true, bits(new byte[]{(byte) 0x80}, 7)),  // digitalSignature
                ext(OID_EKU, false, seq(oid("1.3.6.1.5.5.7.3.1"))), // serverAuth
                ext(OID_SAN, false, san),
                ext(OID_SKI, false, octet(sha1(pub))),
                ext(OID_AKI, false, seq(ctx(0, caKeyId)))
        );
        byte[] tbs = seq(
                explicit(0, integer(2)),
                integer(serial),
                algId(),
                caSubjectDer,
                seq(timeOf(nb), timeOf(na)),
                name(dns),
                pub,
                explicit(3, exts)
        );
        return seq(tbs, algId(), bits(sign(tbs, caKey), 0));
    }

    /** CA 证书里可以复用的 subject DER（重新拼一次，保证与自签时完全一致）。 */
    public static byte[] subjectOf(String cn, String org) { return nameCnO(cn, org); }

    public static String pem(byte[] der) {
        try {
            String b64 = android.util.Base64.encodeToString(der, android.util.Base64.NO_WRAP);
            StringBuilder sb = new StringBuilder();
            sb.append("-----BEGIN CERTIFICATE-----\n");
            for (int i = 0; i < b64.length(); i += 64) {
                sb.append(b64, i, Math.min(b64.length(), i + 64)).append('\n');
            }
            sb.append("-----END CERTIFICATE-----\n");
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
