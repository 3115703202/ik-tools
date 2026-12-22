package com.roomarchive.server;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 本地管理页（开发者后台）的加密资源加载器。
 *
 * 页面源码不再以明文 HTML 的形式放在 assets 里：assets 中只有 ik_panel.bin（AES-256-GCM 密文），
 * 密钥由 libikguard.so 用「本机 APK 签名证书 SHA-1」派生，解出来的明文只存在于内存，
 * 通过 loadDataWithBaseURL 交给 WebView，磁盘上任何时候都不会落地一份可读的 HTML。
 *
 * 因此：解包 APK 只能拿到一段密文；把密文拷到别的 App、重新签名打包，派生出的密钥都不对，
 * GCM 认证失败，页面打不开。
 */
public final class PanelLoader {

    /** 页面在 WebView 里使用的虚拟源，仅用于给本地页面一个稳定 origin，不联网。 */
    public static final String BASE_URL = "https://panel.ik.local/";

    private static final String ASSET = "ik_panel.bin";
    /** 本 App 签名证书指纹（SHA-1）。换签名必须同步更新，否则后台会被判为损坏。 */
    private static final String SIG_SHA1 = "845ed970699a7edc044f5bebe09b38a6703e3ac6";

    private static String cache;
    private static String lastError = "";
    private static boolean nativeReady;

    static {
        try {
            System.loadLibrary("ikguard");
            nativeReady = true;
        } catch (Throwable t) {
            nativeReady = false;
        }
    }

    private PanelLoader() {}

    /** libikguard 用签名指纹派生 32 字节资源密钥，写入 out。 */
    private static native void nativeKey(byte[] sigSha1, byte[] out);

    public static String lastError() { return lastError; }

    /** 解密后的页面源码；失败返回 null，原因见 lastError()。 */
    public static synchronized String html(Context ctx) {
        if (cache != null) return cache;
        lastError = "";
        if (ctx == null) { lastError = "上下文为空"; return null; }
        if (!nativeReady) { lastError = "资源模块未加载"; return null; }

        byte[] sigSha1;
        try {
            sigSha1 = signSha1(ctx);
        } catch (Throwable t) {
            lastError = "读取签名失败";
            return null;
        }
        if (sigSha1 == null || !SIG_SHA1.equals(hex(sigSha1))) {
            lastError = "签名校验不通过";
            return null;
        }

        byte[] blob;
        try {
            blob = readAsset(ctx, ASSET);
        } catch (Throwable t) {
            lastError = "资源缺失";
            return null;
        }
        if (blob == null || blob.length < 24
                || blob[0] != 'I' || blob[1] != 'K' || blob[2] != 'P' || blob[3] != '1'
                || blob[4] != 1) {
            lastError = "资源格式损坏";
            return null;
        }

        int ivLen = blob[5] & 0xff;
        if (ivLen != 12 || blob.length < 8 + ivLen + 16) {
            lastError = "资源格式损坏";
            return null;
        }
        byte[] iv = new byte[ivLen];
        System.arraycopy(blob, 8, iv, 0, ivLen);
        int ctLen = blob.length - 8 - ivLen;
        byte[] ct = new byte[ctLen];
        System.arraycopy(blob, 8 + ivLen, ct, 0, ctLen);

        byte[] key = new byte[32];
        try {
            nativeKey(sigSha1, key);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] plain = c.doFinal(ct);
            cache = new String(plain, StandardCharsets.UTF_8);
            return cache;
        } catch (Throwable t) {
            // 密钥不对（签名不符/资源被替换）时 GCM 认证失败会走到这里
            lastError = "解密失败";
            return null;
        } finally {
            java.util.Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] signSha1(Context ctx) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        Signature[] sigs;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.content.pm.SigningInfo si = pm.getPackageInfo(ctx.getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
            sigs = si == null ? null : (si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory());
        } else {
            sigs = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
        }
        if (sigs == null || sigs.length == 0) return null;
        return MessageDigest.getInstance("SHA-1").digest(sigs[0].toByteArray());
    }

    private static byte[] readAsset(Context ctx, String name) throws Exception {
        InputStream in = null;
        try {
            in = ctx.getAssets().open(name);
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
        return sb.toString();
    }
}
