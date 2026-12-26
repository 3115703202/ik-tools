package com.roomarchive.server;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 本地管理页（开发者后台）的加密资源加载器。
 *
 * 磁盘上只有 assets/ik_panel.bin，里面是两段独立的 AES-256-GCM 密文：
 *   段 0 = 登录页（访问验证那一屏）
 *   段 1 = 数据页（登录成功后才解）
 * 解密、gzip 解压、SHA-256 完整性校验全部在 libikguard.so 里完成，Java 层不碰 Cipher：
 * frida 想拿明文就没法再靠 hook Cipher.doFinal 一步到位。
 *
 * 加固履历：
 *  v5.5.148 首次加密（AES-256-GCM，密钥按签名派生，内存加载，明文不落盘）
 *  v5.5.155 密文绑定宿主（IKP2 加 AAD）、解密前探调试/注入、密钥常量拆段、密码改 PBKDF2、堵无限试密码后门
 *  v5.5.156 密文再压一层 gzip（IKP3）、加载时注入 CSP 与防取内容脚本、关 WebView 远程调试、退到后台即擦
 *  v5.5.157 解密下沉 native（IKP4 分片 + native 侧 AES-GCM/gunzip/SHA-256）、登录页与数据页分段解密、
 *            JS 桥改一次性 token + 调用方校验、Trusted Types
 */
public final class PanelLoader {

    /** 页面在 WebView 里使用的虚拟源，仅用于给本地页面一个稳定 origin，不联网。 */
    public static final String BASE_URL = "https://panel.ik.local/";

    private static final String ASSET = "ik_panel.bin";
    /** 本 App 签名证书指纹（SHA-1）。换签名必须同步更新，否则后台会被判为损坏。 */
    private static final String SIG_SHA1 = "845ed970699a7edc044f5bebe09b38a6703e3ac6";

    /**
     * 5.5.159：Java 侧再算一遍两段明文的 SHA-256。
     * native 里已经校验过，但如果有人 inline hook nativeStage 直接返回一份伪造页面，
     * native 那层校验就被绕过了；这里用 java.security.MessageDigest 再算一次，对不上就不给加载。
     * 这两个值本身不是秘密（摘要不泄露内容），公开也不影响安全。
     */
    private static final String H0 = "191f216c13c372bc30388a47490b067941b2ee90832d2aae1cc1cb66a6cc41df";
    private static final String H1 = "aad5ffdb054ea654283e21ce536fb2edcfb5a9812f15820705de687fd1ccd0a2";

    /** 两段明文各自缓存 60 秒。 */
    private static final long CACHE_MS = 60_000L;
    /* 5.5.162：登录页（第 0 段）里没有任何敏感数据，只是外壳与表单，
     * 所以常驻内存 10 分钟——上锁时直接用缓存换页，不用再走一遍 native 解密和探针，
     * 切后台回来是「秒回登录页」而不是先白一下。数据页（第 1 段）照旧用完即弃。 */
    private static final long CACHE0_MS = 600_000L;

    private static final String[] cache = new String[2];
    private static final long[] cacheAt = new long[2];

    private static String lastError = "";
    private static boolean nativeReady;
    /** 最近一次环境探测的位掩码，-1 表示还没探过。 */
    private static volatile int lastProbe = -1;
    // 5.5.185（清单 0226）：探针结果 30 秒缓存，[0]=native [1]=java
    private static final long PROBE_CACHE_MS = 30_000L;
    private static volatile int[] probeCache = null;
    private static volatile long probeCacheAt = 0L;
    /** 本次打开后台的会话 token：由 Java 生成，注入页面闭包，桥方法必须带对才认。 */
    private static String token = "";
    /**
     * 5.5.181：token 绑定到具体那个 WebView（identityHashCode）。
     * 以前 token 是全局一份，只校验「串对不对」——万一另一标签/另一份文档拿到同一个串，也能调桥。
     * 现在除了串，还要「调用者就是这个 WebView」，跨标签直接 bad-token。
     * 0 表示尚未绑定（stage 兜底自建 token 的路径），只比串，不比较宿主。
     */
    private static volatile int tokenOwner = 0;

    /** 只放行发布链路要用的三个域：页面被注入脚本也发不出去。 */
    private static final String CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\""
            + "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
            + "img-src data: blob: https:; font-src data:; "
            + "connect-src https://api.github.com https://raw.githubusercontent.com https://aka.doubaocdn.com; "
            + "form-action 'none'; base-uri 'none'; frame-src 'none'; object-src 'none'; "
            + "frame-ancestors 'none'; "
            + "require-trusted-types-for 'script'; trusted-types 'allow-duplicates' ik-panel\">";

    static {
        try {
            System.loadLibrary("ikguard");
            nativeReady = true;
        } catch (Throwable t) {
            nativeReady = false;
        }
    }

    private PanelLoader() {}

    /** native 侧解封第 idx 段（解密 + gunzip + 完整性校验一体）。 */
    private static native byte[] nativeStage(int idx, byte[] blob, byte[] sigSha1, byte[] aad);

    private static native int nativeErr();

    /** native 侧环境探测：1=ptrace、2=frida、4=gadget、8=gdb、16=xposed（只告警不拦）。 */
    private static native int nativeProbe();

    /** 5.5.161：审计链的 MAC 由 so 算（Java 侧算不出来），伪造必须先逆 so。 */
    private static native String nativeAuditMac(String prev, String t, String w, byte[] sig);

    /** 审计链用；native 不可用时返回空串，调用方自行降级。 */
    static String auditMac(String prev, String t, String w) {
        try {
            // 用编译进包的签名指纹当盐（和 AAD 里同一份），Java 侧只需给字节，密钥在 so 里拼
            byte[] sig = new byte[20];
            for (int i = 0; i < 20; i++) {
                sig[i] = (byte) Integer.parseInt(SIG_SHA1.substring(i * 2, i * 2 + 2), 16);
            }
            return nativeAuditMac(prev == null ? "" : prev, t == null ? "" : t,
                    w == null ? "" : w, sig);
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 5.5.158：Java 侧独立探针，和 native 的 nativeProbe 互为交叉校验。
     * 只 patch 掉 nativeProbe 让它返回 0 的人，这里还会再抓一次；两边结果不一致也记一条诊断。
     * 位含义与 native 一致：1=ptrace/调试器 2=frida 4=gadget 8=gdb/lldb/ida 16=xposed。
     */
    static int javaProbe() {
        int f = 0;
        try {
            if (android.os.Debug.isDebuggerConnected()) f |= 1;
        } catch (Throwable ignored) {}
        try {
            String st = readSmall("/proc/self/status", 4096);
            if (st != null) {
                for (String line : st.split("\n")) {
                    if (line.startsWith("TracerPid:")) {
                        String v = line.substring(10).trim();
                        if (!"0".equals(v)) f |= 1;
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            String maps = readSmall("/proc/self/maps", 512 * 1024);
            if (maps != null) {
                if (maps.contains("frida") || maps.contains("gum-js-loop")) f |= 2;
                if (maps.contains("libgadget") || maps.contains("gadget.so")) f |= 4;
                if (maps.contains("libgdb") || maps.contains("lldb") || maps.contains("ida-server")) f |= 8;
                if (maps.contains("xposed") || maps.contains("lsposed") || maps.contains("zygisk")) f |= 16;
            }
        } catch (Throwable ignored) {}
        return f;
    }

    private static String readSmall(String path, int cap) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(path);
            byte[] buf = new byte[8192];
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(16384);
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() >= cap) break;
            }
            return new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    public static String lastError() { return lastError; }

    public static int riskFlags() { return lastProbe; }

    /** 会话时长：检测到 Xposed / LSPosed / Zygisk 时缩到 5 分钟（不锁门，只加密验证频率）。 */
    public static long sessionMs(long normal) {
        int p = lastProbe;
        return (p > 0 && (p & 16) != 0) ? 5 * 60 * 1000L : normal;
    }

    /** 本次打开后台的会话 token。 */
    public static synchronized String token() { return token; }

    /** 换一个新 token（每次打开后台入口调用一次）；同时清掉上一轮的解密缓存。 */
    public static synchronized String newSession() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        token = hex(b);
        tokenOwner = 0;
        clear();
        return token;
    }

    /** 5.5.181：把刚换的 token 绑到真正承载它的那个 WebView 上。 */
    public static void bindOwner(android.webkit.WebView w) {
        tokenOwner = w == null ? 0 : System.identityHashCode(w);
    }

    public static boolean tokenOk(String tk) { return tokenOk(tk, 0); }

    public static boolean tokenOk(String tk, int owner) {
        String t = token;
        if (t == null || t.isEmpty() || tk == null || tk.isEmpty()) return false;
        // 5.5.176：改常量时间比较，别用 String.equals 在第一个不同字符就返回
        byte[] x = t.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] y = tk.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        int d = x.length ^ y.length;
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            d |= (i < x.length ? x[i] : 0) ^ (i < y.length ? y[i] : 0);
        }
        if (d != 0) return false;
        // 5.5.181：串对了还得是「同一个 WebView」在调；未绑定(0)时只比串
        int o = tokenOwner;
        return o == 0 || owner == 0 || o == owner;
    }

    /**
     * 主动清掉内存里的明文（关标签、切后台时调）。
     * 5.5.162：只清数据页；登录页没有敏感内容，留着让上锁换页不用重新解密。
     */
    public static synchronized void clear() {
        cache[1] = null; cacheAt[1] = 0;
        /* 登录页缓存太长时顺手丢掉，别让它一直占着 */
        if (cache[0] != null && System.currentTimeMillis() - cacheAt[0] > CACHE0_MS) {
            cache[0] = null; cacheAt[0] = 0;
        }
    }

    /** 连登录页缓存一起丢（换密钥、判到异常时才用）。 */
    public static synchronized void clearAll() {
        for (int i = 0; i < cache.length; i++) { cache[i] = null; cacheAt[i] = 0; }
    }

    /** 5.5.166：自检用，把两个探针的数值暴露出来（不改变原有拦截逻辑）。 */
    /** 5.5.166：自检读这两项，包内可见即可。 */
    static String signSha1ForDiag(Context c) { try { return hex(signSha1(c)); } catch (Throwable t) { return null; } }

    static int errNow() { try { return nativeErr(); } catch (Throwable t) { return -1; } }

    public static int probeNative() { try { return nativeProbe(); } catch (Throwable t) { return -1; } }
    public static int probeJava() { try { return javaProbe(); } catch (Throwable t) { return -1; } }

    /** 5.5.166：给自检用的段数（0/2），不解密、不泄露内容。 */
    public static int stageCount(Context c) {
        try {
            byte[] b = readAsset(c, ASSET);
            if (b == null || b.length < 12) return 0;
            int n = 0;
            for (int i = 0; i + 4 <= b.length; i++) {
                if (b[i] == 'I' && b[i + 1] == 'K' && b[i + 2] == 'P' && b[i + 3] == '4') n++;
            }
            return n;
        } catch (Throwable t) { return 0; }
    }

    /** 登录页源码；失败返回 null，原因见 lastError()。 */
    public static String stage0(Context ctx) { return stage(ctx, 0); }

    /** 数据页源码；只有会话建立后才由 AdminBridge 触发加载。 */
    public static String stage1(Context ctx) { return stage(ctx, 1); }

    /** 5.5.167：把失败原因落到磁盘，重启后自检还能看到（以前只在内存里，杀进程就没了）。 */
    private static void rememberFail(Context ctx, String why) {
        try {
            ctx.getSharedPreferences("ik_panel_diag", Context.MODE_PRIVATE)
               .edit().putString("last_fail", why == null ? "" : why).apply();
        } catch (Throwable ignored) {}
    }

    private static synchronized String stage(Context ctx, int idx) {
        String r = stageImpl(ctx, idx);
        if (ctx != null) rememberFail(ctx, r == null ? lastError : null);
        return r;
    }

    private static synchronized String stageImpl(Context ctx, int idx) {
        if (cache[idx] != null) {
            long ttl = idx == 0 ? CACHE0_MS : CACHE_MS;
            if (System.currentTimeMillis() - cacheAt[idx] < ttl) return cache[idx];
            cache[idx] = null;
        }
        lastError = "";
        if (ctx == null) { lastError = I18n.t("E01 上下文为空"); return null; }
        if (!nativeReady) { lastError = I18n.t("E02 资源模块未加载（请重装完整包，不要只覆盖 dex）"); return null; }
        if (idx != 0 && idx != 1) { lastError = I18n.t("E03 段号错误"); return null; }
        if (token == null || token.isEmpty()) newSession();

        // 5.5.185（清单 0226）：探针每个进程只跑一次、结果缓存 30 秒。
        // 原来每进一次页面都要遍历一遍 /proc 和 maps，PBKDF2 已经占了 0.3 秒，再叠这个更卡。
        long now = System.currentTimeMillis();
        int probeN, probeJ;
        int[] cached = probeCache;
        boolean cacheHit = cached != null && now - probeCacheAt < PROBE_CACHE_MS;
        if (cacheHit) {
            probeN = cached[0];
            probeJ = cached[1];
        } else {
            try {
                probeN = nativeProbe();
            } catch (Throwable t) {
                probeN = -1; // 探针本身坏了不能反过来把用户锁在外面
            }
            try {
                probeJ = javaProbe();
            } catch (Throwable t) {
                probeJ = -1;
            }
            probeCache = new int[]{probeN, probeJ};
            probeCacheAt = now;
        }
        // 5.5.158：两边交叉。native 挂了就用 Java 的；两边都在但不一致，说明有一边被人动过
        int probe = probeN < 0 ? (probeJ < 0 ? -1 : probeJ)
                : (probeJ < 0 ? probeN : (probeN | probeJ));
        if (probeN >= 0 && probeJ >= 0 && probeN != probeJ) {
            DiagLog.mark(I18n.t("本地工具"), "probe-mismatch", "n=" + probeN + " j=" + probeJ);
        }
        lastProbe = probe;
        if (probe >= 0 && (probe & 0x0F) != 0) {
            lastError = I18n.t("E04 检测到调试或注入环境（frida / gadget / 调试器），本地工具已锁定");
            DiagLog.mark(I18n.t("本地工具"), "guard-block", "probe=" + probe);
            return null;
        }
        if (probe > 0) {
            DiagLog.mark(I18n.t("本地工具"), "guard-warn", "probe=" + probe);
        }

        byte[] sigSha1;
        try {
            sigSha1 = signSha1(ctx);
        } catch (Throwable t) {
            lastError = I18n.t("E05 读取签名失败");
            return null;
        }
        // 5.5.184（0213）：native 只按前 20 字节取签名。以前这里只比 hex 串是否相等，
        // 万一哪天 signSha1 返回空数组或错长度（改包者把签名接口打成桩），
        // 在别处凑出一条同长串就能糊过去。先把长度钉死。
        if (sigSha1 == null || sigSha1.length != 20) {
            lastError = I18n.t("E06 签名长度异常");
            DiagLog.mark(I18n.t("本地工具"), "sig-len", sigSha1 == null ? "null" : String.valueOf(sigSha1.length));
            return null;
        }
        if (!SIG_SHA1.equals(hex(sigSha1))) {
            lastError = I18n.t("E07 签名校验不通过");
            return null;
        }

        byte[] blob;
        try {
            blob = readAsset(ctx, ASSET);
        } catch (Throwable t) {
            lastError = I18n.t("E08 资源缺失");
            return null;
        }
        if (blob == null || blob.length < 16) {
            lastError = I18n.t("E09 资源格式损坏");
            return null;
        }
        // 5.5.183（0156）：IKP4 头出现几次就是几段。设计固定 2 段（登录页 + 数据页），
        // 3 段以上说明资源被塞了额外内容，直接拒；少于 2 段交给 native 报格式错误。
        {
            int segs = 0;
            for (int i = 0; i + 4 <= blob.length; i++) {
                if (blob[i] == 'I' && blob[i + 1] == 'K' && blob[i + 2] == 'P' && blob[i + 3] == '4') segs++;
            }
            if (segs > 2) {
                lastError = I18n.t("E10 密文段数异常（") + segs + I18n.t(" 段，应为 2）");
                DiagLog.mark(I18n.t("本地工具"), "stage-segs", String.valueOf(segs));
                return null;
            }
        }

        byte[] aadBytes = ("IKP4|" + idx + "|" + ctx.getPackageName() + "|" + SIG_SHA1)
                .getBytes(StandardCharsets.UTF_8);

        byte[] body;
        try {
            body = nativeStage(idx, blob, sigSha1, aadBytes);
        } catch (Throwable t) {
            lastError = I18n.t("E11 解密异常");
            DiagLog.mark(I18n.t("本地工具"), "stage-fail", String.valueOf(t.getClass().getSimpleName()));
            return null;
        }
        if (body == null) {
            int err = 1;
            try { err = nativeErr(); } catch (Throwable ignored) {}
            switch (err) {
                case 3: lastError = I18n.t("E12 解密失败（密钥或宿主不匹配）"); break;
                case 4: lastError = I18n.t("E13 页面完整性校验失败（源码被改动或加载被劫持）"); break;
                case 5: lastError = I18n.t("E14 资源解压失败"); break;
                default: lastError = I18n.t("E15 资源格式损坏"); break;
            }
            DiagLog.mark(I18n.t("本地工具"), "stage-fail", "idx=" + idx + " err=" + err);
            return null;
        }

        String want = idx == 0 ? H0 : H1;
        String got;
        try {
            got = hex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (Throwable t) {
            lastError = I18n.t("E16 完整性校验无法执行");
            java.util.Arrays.fill(body, (byte) 0);
            return null;
        }
        if (!want.equalsIgnoreCase(got)) {
            lastError = I18n.t("E17 页面完整性校验失败（二次校验）");
            DiagLog.mark(I18n.t("本地工具"), "stage-hash", "idx=" + idx + " got=" + got.substring(0, 12));
            java.util.Arrays.fill(body, (byte) 0);
            return null;
        }

        String text;
        try {
            text = inject(ctx, new String(body, StandardCharsets.UTF_8), idx);
        } finally {
            java.util.Arrays.fill(body, (byte) 0);
        }
        // 5.5.163：数据页不在缓存里多留一份——它只加载一次，留在 static 里等于多一份可被 dump 的明文副本。
        if (idx == 0) {
            cache[0] = text;
            cacheAt[0] = System.currentTimeMillis();
        }
        return text;
    }

    /** 把 CSP 与桥包装插到 <head> 后面；数据页额外打一个"已解锁"标记。 */
    private static String inject(Context ctx, String html, int idx) {
        if (html == null) return null;
        String head = CSP + guardJs(ctx, token, idx == 1);
        int i = html.indexOf("<head>");
        if (i < 0) i = html.indexOf("<HEAD>");
        if (i < 0) return head + html;
        int at = i + 6;
        return html.substring(0, at) + head + html.substring(at);
    }

    /**
     * 注入的页面级保护脚本：
     * 1) Trusted Types 的 default 策略（页面原本大量用 innerHTML，给它一条放行的默认策略；
     *    字符串形式的 eval / new Function / document.write 依旧被拦）。
     * 2) 把真正的 Java 桥关进闭包，页面只看到 Proxy，每次调用必须带本次会话 token。
     * 3) 禁右键 / 拖拽 / 长按选中（输入框除外）、拦 copy、window.open 置空。
     */
    private static String guardJs(Context ctx, String tk, boolean enter) {
        return "<script>(function(){try{"
                + "if(window.trustedTypes&&trustedTypes.createPolicy){"
                + "trustedTypes.createPolicy('default',{createHTML:function(s){return s},"
                + "createScript:function(s){return s},createScriptURL:function(s){return s},"
                + "createURL:function(s){return s}});}}catch(e){}"
                + "var T=\"" + tk + "\";"
                + (enter ? "window.__IK_ENTER__=1;" : "")
                /* 5.6.4：页面自己做双语。语言在打开面板这一刻定下来，切成英文后页面内所有
                 * 静态文案、JS 拼接文案、placeholder 与 confirm/alert 都走 __XL 字典替换。 */
                + "window.__IK_EN=" + (I18n.isEn(ctx) ? "1" : "0") + ";"
                + "var RAW=window.AdminBridge;"
                + "var OK={lockState:1,auth:1,data:1,changePwd:1,copy:1,saveNotice:1,auditLog:1,wipeClip:1,stage2:1,lockNow:1,sessionLeft:1,copyAudit:1};"
                + "if(RAW){var AP=new Proxy({},{get:function(_,k){"
                + "if(!OK[k])return undefined;"   // 只暴露白名单，未知方法名直接不存在
                + "return function(){"
                + "var a=[];for(var i=0;i<arguments.length;i++)a.push(arguments[i]);"
                + "var r;try{r=RAW.call(T,k,JSON.stringify(a))}catch(e){return null}"
                + "try{var o=JSON.parse(r);return o.t==='b'?!!o.v:String(o.v)}catch(e){return r}"
                + "}}},set:function(){return true},has:function(_,k){return !!OK[k]},"
                + "deleteProperty:function(){return true}});"
                + "try{Object.freeze(AP)}catch(e){}"
                + "window.AdminBridge=AP;}"
                + "document.addEventListener('contextmenu',function(e){e.preventDefault()},true);"
                + "document.addEventListener('dragstart',function(e){e.preventDefault()},true);"
                + "var ok=function(t){return t&&(t.tagName==='INPUT'||t.tagName==='TEXTAREA')};"
                + "document.addEventListener('selectstart',function(e){if(!ok(e.target))e.preventDefault()},true);"
                + "document.addEventListener('copy',function(e){if(ok(e.target))return;"
                + "try{e.clipboardData&&e.clipboardData.setData('text/plain','')}catch(_){}e.preventDefault()},true);"
                + "window.open=function(){return null};"
                + "var hp=function(){try{document.querySelectorAll('input').forEach(function(i){"
                + "i.setAttribute('autocomplete','off');i.setAttribute('spellcheck','false');"
                + "i.setAttribute('autocapitalize','off');if(i.type==='password')i.setAttribute('autocomplete','new-password')"
                + "})}catch(e){}};hp();setTimeout(hp,400);document.addEventListener('focusin',hp,true);"
                + (enter ? "var IDLE=90000,tid=0;var arm=function(){try{clearTimeout(tid)}catch(e){};"
                    + "tid=setTimeout(function(){try{window.AdminBridge&&AdminBridge.lockNow&&AdminBridge.lockNow()}catch(e){}},IDLE)};"
                    + "['touchstart','touchmove','keydown','input','click','scroll'].forEach(function(n){"
                    + "document.addEventListener(n,arm,true)});arm();" : "")
                + "}catch(_){}})();</script>";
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
