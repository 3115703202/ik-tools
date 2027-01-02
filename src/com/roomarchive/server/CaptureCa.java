package com.roomarchive.server;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * 5.6.108：抓包用的这套证书。
 *
 * 一张自签 CA 落盘在 filesDir/ca，用户导出后装进系统信任区；
 * 抓 HTTPS 时按访问的域名现签一张叶子证书（SAN 写域名），由这张 CA 签，客户端才不会抱怨域名不符。
 * 只做抓包这一个用途，私钥不出应用私有目录，也不进 git/完整包。
 */
public final class CaptureCa {

    private static final String CN = "IK Tools Capture CA";
    private static final String ORG = "IK Tools";
    private static final Object LOCK = new Object();

    private static byte[] caDer;
    private static byte[] caSubject;
    private static PrivateKey caKey;
    private static PublicKey caPub;
    private static PrivateKey leafKey;
    private static PublicKey leafPub;
    private static final Map<String, byte[]> leafCache = new HashMap<>();

    private CaptureCa() {}

    /* ---------------- 落盘 ---------------- */

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "ca");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static byte[] read(File f) {
        try {
            if (!f.exists() || f.length() <= 0 || f.length() > 64 * 1024) return null;
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n <= 0) break;
                off += n;
            }
            in.close();
            return off == b.length ? b : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void write(File f, byte[] b) {
        try {
            FileOutputStream o = new FileOutputStream(f);
            o.write(b);
            o.getFD().sync();
            o.close();
        } catch (Throwable ignored) {}
    }

    /* ---------------- 生成 / 加载 ---------------- */

    /** 确保 CA 与叶子密钥就位。返回是否可用。 */
    public static boolean ensure(Context c) {
        synchronized (LOCK) {
            if (caDer != null && caKey != null && leafKey != null) return true;
            try {
                File d = dir(c);
                File fCa = new File(d, "ca.der");
                File fKey = new File(d, "ca.key");
                File fLeaf = new File(d, "leaf.key");
                File fLeafPub = new File(d, "leaf.pub");
                byte[] der = read(fCa);
                byte[] keyBytes = read(fKey);
                if (der != null && keyBytes != null) {
                    caDer = der;
                    caKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
                    caPub = KeyFactory.getInstance("RSA").generatePublic(
                            new X509EncodedKeySpec(CertificateFactory.getInstance("X.509")
                                    .generateCertificate(new java.io.ByteArrayInputStream(der)).getPublicKey().getEncoded()));
                    caSubject = DerCert.subjectOf(CN, ORG);
                } else {
                    KeyPair kp = DerCert.rsa(2048);
                    if (kp == null) return false;
                    Date nb = new Date(System.currentTimeMillis() - 86400000L);
                    Date na = new Date(System.currentTimeMillis() + 3650L * 86400000L);
                    caDer = DerCert.selfSignedCa(CN, ORG, kp, nb, na,
                            BigInteger.valueOf(System.currentTimeMillis() / 1000L));
                    caKey = kp.getPrivate();
                    caPub = kp.getPublic();
                    caSubject = DerCert.subjectOf(CN, ORG);
                    write(fCa, caDer);
                    write(fKey, caKey.getEncoded());
                }
                byte[] lk = read(fLeaf);
                byte[] lp = read(fLeafPub);
                if (lk != null && lp != null) {
                    leafKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(lk));
                    leafPub = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(lp));
                } else {
                    KeyPair kp = DerCert.rsa(2048);
                    if (kp == null) return false;
                    leafKey = kp.getPrivate();
                    leafPub = kp.getPublic();
                    write(fLeaf, leafKey.getEncoded());
                    write(fLeafPub, leafPub.getEncoded());
                }
                return caDer != null && caKey != null;
            } catch (Throwable t) {
                DiagLog.mark("本地工具", "ca-ensure-err", t.getClass().getSimpleName());
                return false;
            }
        }
    }

    /** 重新生成一套（旧证书作废，装过的要重新装）。 */
    public static void reset(Context c) {
        synchronized (LOCK) {
            caDer = null; caKey = null; caPub = null; caSubject = null;
            leafKey = null; leafPub = null;
            leafCache.clear();
            File d = dir(c);
            for (String n : new String[]{"ca.der", "ca.key", "leaf.key", "leaf.pub"}) {
                try { new File(d, n).delete(); } catch (Throwable ignored) {}
            }
        }
    }

    public static byte[] caDer(Context c) {
        ensure(c);
        return caDer;
    }

    /** 导出的 PEM 文件（系统安装器要 .crt/.pem 都认）。 */
    public static File exportPem(Context c) {
        if (!ensure(c)) return null;
        try {
            byte[] der = caDer;
            String b64 = encode(der);
            StringBuilder sb = new StringBuilder("-----BEGIN CERTIFICATE-----\n");
            for (int i = 0; i < b64.length(); i += 64) sb.append(b64, i, Math.min(b64.length(), i + 64)).append('\n');
            sb.append("-----END CERTIFICATE-----\n");
            File out = FileStore.outDir(c);
            if (out == null) return null;
            File f = new File(out, "IK抓包CA.crt");
            FileOutputStream o = new FileOutputStream(f);
            o.write(sb.toString().getBytes("UTF-8"));
            o.getFD().sync();
            o.close();
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String encode(byte[] b) {
        try {
            return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    /* ---------------- 状态 ---------------- */

    public static String fpSha256(Context c) {
        if (!ensure(c)) return "";
        return hex(sha256(caDer));
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte v : b) sb.append(String.format(Locale.US, "%02X", v));
        return sb.toString();
    }

    private static byte[] sha256(byte[] b) {
        try { return MessageDigest.getInstance("SHA-256").digest(b); } catch (Throwable t) { return new byte[32]; }
    }

    /** 到期时间（毫秒）；0 表示读不出来。 */
    public static long expireAt(Context c) {
        try {
            if (!ensure(c)) return 0;
            java.security.cert.X509Certificate x = (java.security.cert.X509Certificate)
                    CertificateFactory.getInstance("X.509")
                            .generateCertificate(new java.io.ByteArrayInputStream(caDer));
            return x.getNotAfter().getTime();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 5.6.113：装完系统证书后让下一次检查重新读一遍（AndroidCAStore 会缓存）。 */
    public static void resetInstalledCache() {
        // AndroidCAStore 每次 load 都重新读目录，这里不需要动内存里的 CA
    }

    /** 系统信任区里有没有这张 CA（用户装过就是 true）。 */
    public static boolean installed(Context c) {
        try {
            if (!ensure(c)) return false;
            String mine = hex(sha256(caDer));
            KeyStore ks = KeyStore.getInstance("AndroidCAStore");
            ks.load(null, null);
            java.util.Enumeration<String> en = ks.aliases();
            while (en.hasMoreElements()) {
                String a = en.nextElement();
                java.security.cert.Certificate cert = ks.getCertificate(a);
                if (cert == null) continue;
                if (mine.equals(hex(sha256(cert.getEncoded())))) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /* ---------------- TLS ---------------- */

    /** 抓包侧当服务端：返回绑定了该域名叶子证书的 SSLContext。 */
    public static SSLContext serverContext(Context c, String host) {
        try {
            if (!ensure(c)) return null;
            byte[] leaf = leafFor(host);
            if (leaf == null) return null;
            final X509Certificate[] chain = new X509Certificate[]{
                    (X509Certificate) CertificateFactory.getInstance("X.509")
                            .generateCertificate(new java.io.ByteArrayInputStream(leaf))
            };
            final PrivateKey key = leafKey;
            X509ExtendedKeyManager km = new X509ExtendedKeyManager() {
                public String[] getClientAliases(String s, java.security.Principal[] p) { return null; }
                public String chooseClientAlias(String[] s, java.security.Principal[] p, java.net.Socket k) { return null; }
                public String[] getServerAliases(String s, java.security.Principal[] p) { return new String[]{"ik"}; }
                public String chooseServerAlias(String s, java.security.Principal[] p, java.net.Socket k) { return "ik"; }
                public String chooseEngineServerAlias(String s, java.security.Principal[] p, SSLEngine e) { return "ik"; }
                public String chooseEngineClientAlias(String[] s, java.security.Principal[] p, SSLEngine e) { return null; }
                public X509Certificate[] getCertificateChain(String a) { return chain; }
                public PrivateKey getPrivateKey(String a) { return key; }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(new KeyManager[]{km}, new TrustManager[]{trustAll()}, new SecureRandom());
            return ctx;
        } catch (Throwable t) {
            DiagLog.mark("本地工具", "ca-server-ctx", t.getClass().getSimpleName());
            return null;
        }
    }

    /** 上游侧当客户端：抓包要的是内容，不校验对端证书（否则自签站点全失败）。 */
    public static SSLContext clientContext() {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{trustAll()}, new SecureRandom());
            return ctx;
        } catch (Throwable t) {
            return null;
        }
    }

    private static X509TrustManager trustAll() {
        return new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a) {}
            public void checkServerTrusted(X509Certificate[] c, String a) {}
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
    }

    /** 域名 → 叶子证书（缓存，同一域名只签一次）。 */
    private static byte[] leafFor(String host) {
        if (host == null || host.isEmpty()) host = "localhost";
        synchronized (LOCK) {
            byte[] got = leafCache.get(host);
            if (got != null) return got;
            try {
                if (leafCache.size() > 400) leafCache.clear();
                Date nb = new Date(System.currentTimeMillis() - 86400000L * 2);
                Date na = new Date(System.currentTimeMillis() + 825L * 86400000L);
                long seed = (host.hashCode() & 0x7FFFFFFFL) * 1000L + (System.currentTimeMillis() % 1000L);
                byte[] der = DerCert.leafCert(host, leafPub, caSubject, CN, caKey, caPub, nb, na, BigInteger.valueOf(seed));
                leafCache.put(host, der);
                return der;
            } catch (Throwable t) {
                DiagLog.mark("本地工具", "ca-leaf-err", t.getClass().getSimpleName());
                return null;
            }
        }
    }
}
