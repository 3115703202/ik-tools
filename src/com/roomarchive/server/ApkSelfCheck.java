package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 5.5.151 APK 自检：确认"跑起来的这份 IK"没被动过手脚。
 *
 * 只做三件事，都是本地、零网络的确定性检查：
 *   1. classes*.dex 还在不在、CRC/大小是否正常、开头是不是 dex\n
 *   2. META-INF 里签名文件（.RSA/.SF）是否存在
 *   3. 签名证书 SHA-256 与首次运行记下的基线是否一致
 *
 * 刻意不做"检测到就杀进程"：IK 是拿来干活的工具，误杀比被改更伤。
 * 结果只用于安全中心里的红条提示 + 审计，用户可以选择重建基线。
 */
public final class ApkSelfCheck {

    private static final String PREF = "ik_selfcheck";
    private static final String KEY_SIG = "sig_sha256";
    private static final String KEY_TIME = "checked_at";

    public static final class Result {
        public boolean dexOk;
        public boolean metaOk;
        public boolean slotOk;
        public boolean sigOk;
        public boolean baselineExists;
        public String detail = "";
        public String sig = "";
        public String baseline = "";
        public long checkedAt;

        public boolean tampered() { return !dexOk || !metaOk || !sigOk; }

        public String headline() {
            if (!dexOk) return I18n.t("dex 校验未通过");
            if (!metaOk) return I18n.t("缺少签名文件");
            if (!sigOk) return I18n.t("签名与基线不一致");
            return I18n.t("完整性正常");
        }

        public String report() {
            StringBuilder sb = new StringBuilder();
            sb.append(I18n.t("dex 完整性：")).append(dexOk ? I18n.t("通过") : I18n.t("异常")).append('\n');
            sb.append(I18n.t("META-INF 签名：")).append(metaOk ? I18n.t("存在") : I18n.t("缺失")).append('\n');
            sb.append(I18n.t("签名指纹：")).append(sig.isEmpty() ? I18n.t("读取失败") : sig);
            sb.append('\n');
            sb.append(I18n.t("基线：")).append(baselineExists ? (baseline.isEmpty() ? I18n.t("空") : baseline) : I18n.t("未建立"));
            sb.append('\n');
            sb.append(I18n.t("结论：")).append(headline());
            if (!detail.isEmpty()) sb.append('\n').append(detail);
            return sb.toString();
        }
    }

    private ApkSelfCheck() {}

    public static Result run(Context ctx) {
        Result r = new Result();
        boolean v1 = false;
        try {
            String path = ctx.getPackageCodePath();
            ZipFile zip = new ZipFile(path);
            try {
                int i = 1;
                boolean anyDex = false;
                StringBuilder bad = new StringBuilder();
                while (true) {
                    String name = i == 1 ? "classes.dex" : "classes" + i + ".dex";
                    ZipEntry e = zip.getEntry(name);
                    if (e == null) break;
                    anyDex = true;
                    if (e.getCrc() == 0 || e.getSize() <= 0) {
                        bad.append(name).append(I18n.t(" 损坏；"));
                    } else {
                        InputStream in = null;
                        try {
                            in = zip.getInputStream(e);
                            byte[] b = new byte[4];
                            if (in.read(b) < 4 || b[0] != 'd' || b[1] != 'e' || b[2] != 'x' || b[3] != '\n') {
                                bad.append(name).append(I18n.t(" 魔数异常；"));
                            }
                        } finally {
                            if (in != null) try { in.close(); } catch (Throwable ignored) {}
                        }
                    }
                    i++;
                }
                r.dexOk = anyDex && bad.length() == 0;
                if (!r.dexOk) r.detail = bad.toString();

                boolean rsa = false, sf = false;
                Enumeration<? extends ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.startsWith("META-INF/")) {
                        String up = n.toUpperCase();
                        if (up.endsWith(".RSA") || up.endsWith(".DSA") || up.endsWith(".EC")) rsa = true;
                        if (up.endsWith(".SF")) sf = true;
                    }
                }
                v1 = rsa && sf;
            } finally {
                try { zip.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            r.dexOk = false;
            r.detail = I18n.t("读取安装包失败：") + P0.errorText(t);
        }

        r.sig = signatureSha256(ctx);
        // v2/v3 签名方案不会在 META-INF 里留 .RSA/.SF，所以两条满足一条就算签名在位
        r.metaOk = v1 || !r.sig.isEmpty();
        if (!r.metaOk) r.detail += (r.detail.isEmpty() ? "" : " ") + I18n.t("META-INF 无签名文件且读不到签名证书");
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        r.baseline = sp.getString(KEY_SIG, "");
        r.baselineExists = !r.baseline.isEmpty();
        if (!r.baselineExists && !r.sig.isEmpty()) {
            sp.edit().putString(KEY_SIG, r.sig).apply();
            r.baseline = r.sig;
            r.baselineExists = true;
        }
        r.sigOk = r.baseline.isEmpty() || r.sig.isEmpty() || r.baseline.equalsIgnoreCase(r.sig);
        r.checkedAt = System.currentTimeMillis();
        sp.edit().putLong(KEY_TIME, r.checkedAt).apply();
        return r;
    }

    public static String signatureSha256(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo pi;
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                pi = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo == null) return "";
                sigs = pi.signingInfo.hasMultipleSigners()
                        ? pi.signingInfo.getApkContentsSigners()
                        : pi.signingInfo.getSigningCertificateHistory();
            } else {
                pi = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            if (sigs == null || sigs.length == 0) return "";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public static void resetBaseline(Context ctx) {
        String sig = signatureSha256(ctx);
        if (sig.isEmpty()) return;
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_SIG, sig).apply();
    }

    /** 应用启动时后台跑一次：只记审计，不打断。 */
    public static void ensureAsync(Context ctx) {
        if (ctx == null) return;
        new Thread(() -> {
            try {
                Result r = run(ctx);
                if (r.tampered()) {
                    DiagLog.mark(I18n.t("自检"), "tampered", r.headline() + " · " + r.detail);
                } else {
                    DiagLog.mark(I18n.t("自检"), "ok", r.sig.isEmpty() ? "sig-empty" : "sig-ok");
                }
            } catch (Throwable ignored) {
            }
        }, "ik-selfcheck").start();
    }
}
