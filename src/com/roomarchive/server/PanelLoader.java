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
 *
 * 5.5.155 加固：
 *  1) 密文升到 IKP2，GCM 加 AAD（包名 + 签名指纹 + 固定域串）。即使有人把密钥算出来了，
 *     把这段密文塞进别的包名、或换一份签名指纹，认证同样失败——密文和宿主绑定。
 *  2) 解密前先在 native 侧探一遍调试/注入（TracerPid、frida、gadget、gdb/lldb），命中就拒绝解密；
 *     Xposed / LSPosed 只记一笔不拦——玩机用户自己就装，拦了等于把用户锁在门外。
 *  3) 明文不再永久驻留：只缓存 60 秒，页面关掉主动擦；解出来的 byte[] 用完立刻清零。
 *
 * 5.5.156 加固：
 *  4) 密文升到 IKP3：解出来的明文先 gzip 压缩再加密，APK 里那段密文既没有 HTML 结构也没法直接
 *     看出页面规模（32,583 B 明文压到 10,880 B）；dump 到明文也要多过一道解压。
 *  5) 每次交给 WebView 前注入 CSP（default-src 'none'，只放行 api.github.com / raw.githubusercontent.com /
 *     aka.doubaocdn.com 三个发布域），页面被注入了脚本也发不出去。
 *  6) 同时注入一段防取页面内容的小脚本：禁右键、禁拖拽、禁选中、拦 copy，window.open 置空。
 */
public final class PanelLoader {

    /** 页面在 WebView 里使用的虚拟源，仅用于给本地页面一个稳定 origin，不联网。 */
    public static final String BASE_URL = "https://panel.ik.local/";

    private static final String ASSET = "ik_panel.bin";
    /** 本 App 签名证书指纹（SHA-1）。换签名必须同步更新，否则后台会被判为损坏。 */
    private static final String SIG_SHA1 = "845ed970699a7edc044f5bebe09b38a6703e3ac6";

    private static String cache;
    private static long cacheAt;
    /** 明文只留 60 秒：够页面加载，不够别人慢慢 dump。 */
    private static final long CACHE_MS = 60_000L;
    private static String lastError = "";
    private static boolean nativeReady;
    /** 最近一次环境探测的位掩码，-1 表示还没探过。会话策略要用它（见 sessionMs）。 */
    private static volatile int lastProbe = -1;

    /** 只放行发布链路要用的三个域：页面被注入脚本也发不出去。 */
    private static final String CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\""
            + "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
            + "img-src data: blob: https:; font-src data:; "
            + "connect-src https://api.github.com https://raw.githubusercontent.com https://aka.doubaocdn.com; "
            + "form-action 'none'; base-uri 'none'; frame-src 'none'; object-src 'none'\">";

    /** 页面级防取内容：右键/拖拽/长按选中/复制一律关掉，window.open 置空。输入框不受影响。 */
    private static final String GUARD_JS = "<script>(function(){try{"
            + "var ok=function(t){return t&&(t.tagName==='INPUT'||t.tagName==='TEXTAREA')};"
            + "document.addEventListener('contextmenu',function(e){e.preventDefault()},true);"
            + "document.addEventListener('dragstart',function(e){e.preventDefault()},true);"
            + "document.addEventListener('selectstart',function(e){if(!ok(e.target))e.preventDefault()},true);"
            + "document.addEventListener('copy',function(e){if(ok(e.target))return;"
            + "try{e.clipboardData&&e.clipboardData.setData('text/plain','')}catch(_){}e.preventDefault()},true);"
            + "window.open=function(){return null};"
            + "}catch(_){}})();</script>";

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

    /**
     * native 侧环境探测，返回位掩码：1=TracerPid 非零（被 ptrace）、2=发现 frida/gum、
     * 4=发现 gadget、8=发现 gdb/lldb、16=发现 xposed/lsposed（只告警不拦）。
     */
    private static native int nativeProbe();

    public static String lastError() { return lastError; }

    /** 最近一次探测的位掩码（1 ptrace / 2 frida / 4 gadget / 8 gdb / 16 xposed），-1 未探测。 */
    public static int riskFlags() { return lastProbe; }

    /**
     * 会话时长：检测到 Xposed / LSPosed / Zygisk 时缩到 5 分钟。
     * 不锁门（玩机用户自己就装），只是让敏感操作更频繁地重新验证。
     */
    public static long sessionMs(long normal) {
        int p = lastProbe;
        return (p > 0 && (p & 16) != 0) ? 5 * 60 * 1000L : normal;
    }

    /** 把 CSP 与防取内容脚本插到 <head> 后面；页面里本来就没有 CSP，注入不会顶掉别的头。 */
    private static String inject(String html) {
        if (html == null) return null;
        int i = html.indexOf("<head>");
        if (i < 0) i = html.indexOf("<HEAD>");
        if (i < 0) return CSP + GUARD_JS + html;
        int at = i + 6;
        return html.substring(0, at) + CSP + GUARD_JS + html.substring(at);
    }

    /** 主动清掉内存里的明文（页面关掉、切走时调）。 */
    public static synchronized void clear() {
        cache = null;
        cacheAt = 0;
    }

    /** 解密后的页面源码；失败返回 null，原因见 lastError()。 */
    public static synchronized String html(Context ctx) {
        if (cache != null) {
            if (System.currentTimeMillis() - cacheAt < CACHE_MS) return cache;
            cache = null; // 过期就不再留着
        }
        lastError = "";
        if (ctx == null) { lastError = "上下文为空"; return null; }
        if (!nativeReady) { lastError = "资源模块未加载"; return null; }

        int probe;
        try {
            probe = nativeProbe();
        } catch (Throwable t) {
            probe = -1; // 探针本身坏了不能反过来把用户锁在外面
        }
        lastProbe = probe;
        if (probe >= 0 && (probe & 0x0F) != 0) {
            lastError = "检测到调试或注入环境（frida / gadget / 调试器），本地工具已锁定";
            DiagLog.mark("本地工具", "guard-block", "probe=" + probe);
            return null;
        }
        if (probe > 0) {
            // xposed / lsposed：记录但不拦
            DiagLog.mark("本地工具", "guard-warn", "probe=" + probe);
        }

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
                || blob[0] != 'I' || blob[1] != 'K' || blob[2] != 'P'
                || blob[4] <= 0 || blob[4] > 9) {
            lastError = "资源格式损坏";
            return null;
        }
        final int ver = blob[4] & 0xff;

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

        // v2 起把密文与宿主绑定：包名 + 签名指纹 + 版本域串做 AAD
        final byte[] aad = ver >= 2 ? aad(ctx, ver) : null;

        byte[] key = new byte[32];
        byte[] plain = null;
        try {
            nativeKey(sigSha1, key);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            if (aad != null) c.updateAAD(aad);
            plain = c.doFinal(ct);
            byte[] body = ver >= 3 ? gunzip(plain) : plain;
            if (body == null) { lastError = "资源解压失败"; return null; }
            String text = inject(new String(body, StandardCharsets.UTF_8));
            if (body != plain) java.util.Arrays.fill(body, (byte) 0);
            cache = text;
            cacheAt = System.currentTimeMillis();
            return text;
        } catch (Throwable t) {
            // 密钥不对（签名不符/资源被替换/密文被搬到别的包）时 GCM 认证失败会走到这里
            lastError = "解密失败";
            DiagLog.mark("本地工具", "decrypt-fail", String.valueOf(t.getClass().getSimpleName()));
            return null;
        } finally {
            java.util.Arrays.fill(key, (byte) 0);
            if (plain != null) java.util.Arrays.fill(plain, (byte) 0);
        }
    }

    /** AAD = "IKP<版本>|包名|签名SHA1小写十六进制"，与加密端脚本完全一致（v2/v3 各一份）。 */
    private static byte[] aad(Context ctx, int ver) {
        return ("IKP" + ver + "|" + ctx.getPackageName() + "|" + SIG_SHA1)
                .getBytes(StandardCharsets.UTF_8);
    }

    /** IKP3 的载荷是 gzip，解压失败按资源损坏处理，不抛到上层。 */
    private static byte[] gunzip(byte[] in) {
        java.util.zip.GZIPInputStream gz = null;
        try {
            gz = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(in), 16 * 1024);
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = gz.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (gz != null) try { gz.close(); } catch (Throwable ignored) {}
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
