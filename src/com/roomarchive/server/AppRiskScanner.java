package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 5.5.151 应用风险评分：只看"能看见的组合"，不做云端查杀、不声称是杀毒引擎。
 *
 * 评分逻辑参考游龙安全护盾的思路（权限组合 + 隐蔽性 + 提权面），但落点不同：
 * 它那边是自动卸载，这边只给分数和理由，卸载永远由用户自己点。
 */
public final class AppRiskScanner {

    public static final int HIGH = 12;
    public static final int MID = 8;

    public static final class Item {
        public String name = "";
        public String pkg = "";
        /** 签名证书 SHA-256，只对入选候选集计算（全设备逐个读签名太贵）。 */
        public String sig = "";
        public int score;
        public boolean system;
        public final List<String> reasons = new ArrayList<>();

        public String level() {
            return score >= HIGH ? I18n.t("高") : score >= MID ? I18n.t("中") : I18n.t("低");
        }

        public int color() {
            return score >= HIGH ? 0xFFEF4444 : score >= MID ? 0xFFF59E0B : 0xFF22C55E;
        }

        public String reasonText() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < reasons.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(reasons.get(i));
            }
            return sb.toString();
        }

        public String reasonText(Context c) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < reasons.size(); i++) {
                if (i > 0) sb.append(I18n.isEn(c) ? ", " : "、");
                sb.append(I18n.t(c, reasons.get(i)));
            }
            return sb.toString();
        }

        public String levelText(Context c) {
            return I18n.t(c, level());
        }
    }

    private static final String PREF = "ik_risk";

    private AppRiskScanner() {}

    // ---------------------------------------------------------------- 已安装应用

    public static List<Item> scanInstalled(Context ctx, int minScore) {
        List<Item> out = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        List<PackageInfo> all;
        try {
            all = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS
                    | PackageManager.GET_SERVICES | PackageManager.GET_ACTIVITIES);
        } catch (Throwable t) {
            all = new ArrayList<>();
        }
        for (PackageInfo pi : all) {
            try {
                Item it = score(ctx, pm, pi);
                if (it.score >= minScore) out.add(it);
            } catch (Throwable ignored) {
            }
        }
        crossCheck(pm, out);
        Collections.sort(out, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return b.score - a.score; }
        });
        return out;
    }

    /**
     * 交叉校验（5.5.153）：同名不同包、同签名多包。
     * 只在已经入选候选集的应用之间比对，避免为了全设备签名把扫描拖到十几秒。
     */
    private static void crossCheck(PackageManager pm, List<Item> items) {
        if (items == null || items.size() < 2) return;
        for (Item a : items) a.sig = sigOf(pm, a.pkg);
        for (int i = 0; i < items.size(); i++) {
            for (int j = i + 1; j < items.size(); j++) {
                Item a = items.get(i), b = items.get(j);
                if (a.pkg.equals(b.pkg)) continue;
                String na = norm(a.name), nb = norm(b.name);
                if (!na.isEmpty() && na.equals(nb)) {
                    add(a, 3, I18n.t("与另一个已装应用同名"));
                    add(b, 3, I18n.t("与另一个已装应用同名"));
                }
                if (!a.sig.isEmpty() && a.sig.equals(b.sig)) {
                    add(a, 1, I18n.t("与另一个已装应用同一签名"));
                    add(b, 1, I18n.t("与另一个已装应用同一签名"));
                }
            }
        }
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.replace(" ", "").replace("\u3000", "").trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** 取签名证书 SHA-256；取不到返回空串（不参与比对，也不误报）。 */
    private static String sigOf(PackageManager pm, String pkg) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo == null) return "";
                android.content.pm.Signature[] arr = pi.signingInfo.hasMultipleSigners()
                        ? pi.signingInfo.getApkContentsSigners()
                        : pi.signingInfo.getSigningCertificateHistory();
                return sha256(arr);
            }
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            return sha256(pi.signatures);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String sha256(android.content.pm.Signature[] arr) {
        if (arr == null || arr.length == 0) return "";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(arr[0].toByteArray());
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                String h = Integer.toHexString(b & 0xFF);
                if (h.length() == 1) sb.append('0');
                sb.append(h);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static Item score(Context ctx, PackageManager pm, PackageInfo pi) {
        Item it = new Item();
        it.pkg = pi.packageName;
        try {
            it.name = pm.getApplicationLabel(pi.applicationInfo).toString();
        } catch (Throwable t) {
            it.name = pi.packageName;
        }
        it.system = pi.applicationInfo != null
                && (pi.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;

        if (pi.requestedPermissions != null) {
            for (String p : pi.requestedPermissions) {
                switch (p) {
                    case "android.permission.READ_SMS":
                    case "android.permission.RECEIVE_SMS":
                    case "android.permission.SEND_SMS":
                        add(it, 3, I18n.t("可读写短信"));
                        break;
                    case "android.permission.CALL_PHONE":
                    case "android.permission.READ_CALL_LOG":
                        add(it, 2, I18n.t("可打电话/读通话记录"));
                        break;
                    case "android.permission.RECORD_AUDIO":
                        add(it, 2, I18n.t("可录音"));
                        break;
                    case "android.permission.ACCESS_FINE_LOCATION":
                        add(it, 2, I18n.t("精确定位"));
                        break;
                    case "android.permission.ACCESS_BACKGROUND_LOCATION":
                        add(it, 1, I18n.t("后台定位"));
                        break;
                    case "android.permission.READ_CONTACTS":
                        add(it, 2, I18n.t("可读通讯录"));
                        break;
                    case "android.permission.SYSTEM_ALERT_WINDOW":
                        add(it, 3, I18n.t("悬浮窗（可覆盖界面）"));
                        break;
                    case "android.permission.REQUEST_INSTALL_PACKAGES":
                        add(it, 3, I18n.t("可自行安装应用"));
                        break;
                    case "android.permission.QUERY_ALL_PACKAGES":
                        add(it, 1, I18n.t("可枚举全部应用"));
                        break;
                    case "android.permission.RECEIVE_BOOT_COMPLETED":
                        add(it, 1, I18n.t("开机自启"));
                        break;
                    case "android.permission.BIND_DEVICE_ADMIN":
                    case "android.permission.DEVICE_POWER":
                        add(it, 3, I18n.t("设备管理相关"));
                        break;
                    default:
                        break;
                }
            }
        }

        // 无障碍服务：被用来做自动点击/读屏，是恶意软件最常见的手法
        if (pi.services != null) {
            for (ServiceInfo si : pi.services) {
                if (si.permission != null && si.permission.contains("BIND_ACCESSIBILITY_SERVICE")) {
                    add(it, 4, I18n.t("注册了无障碍服务"));
                    break;
                }
            }
        }

        // 没有任何桌面入口 = 图标被隐藏
        boolean hasLauncher = false;
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_MAIN);
            i.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            i.setPackage(pi.packageName);
            hasLauncher = !pm.queryIntentActivities(i, 0).isEmpty();
        } catch (Throwable ignored) {
        }
        if (!hasLauncher && !it.system) add(it, 3, I18n.t("没有桌面图标"));

        // 安装来源
        try {
            String installer = pm.getInstallerPackageName(pi.packageName);
            if (installer == null && !it.system) add(it, 1, I18n.t("安装来源不明"));
        } catch (Throwable ignored) {
        }

        // 老的 targetSdk 往往意味着权限模型宽松
        if (pi.applicationInfo != null && pi.applicationInfo.targetSdkVersion > 0
                && pi.applicationInfo.targetSdkVersion < 23) {
            add(it, 2, "targetSdk " + pi.applicationInfo.targetSdkVersion);
        }
        return it;
    }

    // ---------------------------------------------------------------- 单个 APK

    public static Item scanApk(Context ctx, File apk) {
        Item it = new Item();
        if (apk == null || !apk.exists()) {
            it.name = I18n.t("文件不存在");
            return it;
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(),
                    PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES);
            if (pi == null) {
                it.name = apk.getName();
                it.pkg = I18n.t("解析失败");
                it.reasons.add(I18n.t("不是有效的 APK 或已损坏"));
                it.score = 5;
                return it;
            }
            if (pi.applicationInfo != null) {
                pi.applicationInfo.sourceDir = apk.getAbsolutePath();
                pi.applicationInfo.publicSourceDir = apk.getAbsolutePath();
            }
            it = score(ctx, pm, pi);
            it.system = false;
            it.name = it.name + (I18n.isEn(ctx) ? " (APK)" : I18n.t("（安装包）"));
            // 再补一条：安装包是否声明了未知来源安装
            if (pi.requestedPermissions != null) {
                for (String p : pi.requestedPermissions) {
                    if ("android.permission.REQUEST_INSTALL_PACKAGES".equals(p)) {
                        it.reasons.add(I18n.t("装完还能再装别的应用"));
                        it.score += 1;
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            it.name = apk.getName();
            it.reasons.add(I18n.t("扫描异常：") + P0.errorText(t));
        }
        return it;
    }

    // ---------------------------------------------------------------- 记录

    public static void saveLast(Context ctx, String summary) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().putString("last", summary)
                    .putLong("last_at", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static String last(Context ctx) {
        if (ctx == null) return "";
        try {
            return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("last", "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static String report(Item it) {
        StringBuilder sb = new StringBuilder();
        sb.append(it.name).append("（").append(it.pkg).append("）\n");
        sb.append(I18n.t("评分：")).append(it.score).append(" · ").append(it.level()).append(I18n.t("风险\n"));
        sb.append(I18n.t("理由：")).append(it.reasonText().isEmpty() ? I18n.t("无") : it.reasonText());
        return sb.toString();
    }

    public static String report(Item it, Context c) {
        boolean en = I18n.isEn(c);
        String sep = en ? " (" : "（";
        String end = en ? ")" : "）";
        StringBuilder sb = new StringBuilder();
        sb.append(it.name).append(sep).append(it.pkg).append(end).append('\n');
        if (en) {
            sb.append("Score: ").append(it.score).append(" · ").append(it.levelText(c)).append(" risk\n");
            sb.append("Reasons: ").append(it.reasons.isEmpty() ? "none" : it.reasonText(c));
        } else {
            sb.append(I18n.t("评分：")).append(it.score).append(" · ").append(it.level()).append(I18n.t("风险\n"));
            sb.append(I18n.t("理由：")).append(it.reasonText().isEmpty() ? I18n.t("无") : it.reasonText());
        }
        return sb.toString();
    }

    private static void add(Item it, int s, String why) {
        it.score += s;
        if (!it.reasons.contains(why)) it.reasons.add(why);
    }
}
