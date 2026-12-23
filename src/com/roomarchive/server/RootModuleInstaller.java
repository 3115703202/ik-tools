package com.roomarchive.server;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 5.5.151 安全模块安装器：把 Magisk / KernelSU / APatch 三条安装路径都试一遍，
 * 全失败再退回到直接写 /data/adb/modules（通用兜底）。
 *
 * 模块本体只有四个脚本，做三件事：建 /data/adb/ik_shield 目录、记安装时间与机型、
 * 开机后写一份 status.txt。不改 system、不 hook、不动 sepolicy —— 装错了最多是多一个目录，
 * 不会把设备搞成开不了机。
 */
public final class RootModuleInstaller {

    public static final String MOD_ID = "ik_toolbox_shield";
    public static final String MOD_DIR = "/data/adb/modules/" + MOD_ID;
    public static final String DATA_DIR = "/data/adb/ik_shield";
    public static final String MOD_VERSION = "v1.0";
    public static final String MOD_ZIP = "/data/local/tmp/ik_shield_module.zip";

    public static final class State {
        public boolean installed;
        public String version = "";
        public String status = "";
        public String raw = "";

        public String summary() {
            if (!installed) return "未安装";
            StringBuilder sb = new StringBuilder("已安装");
            if (!version.isEmpty()) sb.append(" · ").append(version);
            if (!status.isEmpty()) sb.append('\n').append(status);
            return sb.toString();
        }

        public String summary(Context c) {
            if (!installed) return I18n.t(c, "未安装");
            StringBuilder sb = new StringBuilder(I18n.t(c, "已安装"));
            if (!version.isEmpty()) sb.append(" · ").append(version);
            return sb.toString();
        }
    }

    private RootModuleInstaller() {}

    // ---------------------------------------------------------------- 构建

    private static final String PROP =
            "id=" + MOD_ID + "\n" +
            "name=IK 工具箱 · 安全模块\n" +
            "version=" + MOD_VERSION + " (5.5.151)\n" +
            "versionCode=151\n" +
            "author=IK\n" +
            "description=为 IK 工具箱记录提权通道与开机状态；不修改系统分区、不注入任何进程。\n";

    private static final String CUSTOMIZE =
            "#!/system/bin/sh\n" +
            "ui_print \"- IK 工具箱 · 安全模块\"\n" +
            "ui_print \"- 只写 /data/adb/ik_shield，不动系统分区\"\n" +
            "set_perm_recursive $MODPATH 0 0 0755 0644\n" +
            "sh $MODPATH/post-fs-data.sh 2>/dev/null\n" +
            "ui_print \"- 安装完成\"\n";

    private static final String POST_FS =
            "#!/system/bin/sh\n" +
            "MODDIR=${0%/*}\n" +
            "mkdir -p " + DATA_DIR + " 2>/dev/null\n" +
            "date '+%Y-%m-%d %H:%M:%S' > " + DATA_DIR + "/installed_at 2>/dev/null\n" +
            "getprop ro.product.model > " + DATA_DIR + "/device 2>/dev/null\n" +
            "getprop ro.build.version.release > " + DATA_DIR + "/android 2>/dev/null\n" +
            "echo \"" + MOD_VERSION + "\" > " + DATA_DIR + "/module_version 2>/dev/null\n" +
            "chmod 0755 " + DATA_DIR + " 2>/dev/null\n" +
            "chmod 0644 " + DATA_DIR + "/* 2>/dev/null\n";

    private static final String SERVICE =
            "#!/system/bin/sh\n" +
            "MODDIR=${0%/*}\n" +
            "(\n" +
            "  sleep 20\n" +
            "  mkdir -p " + DATA_DIR + " 2>/dev/null\n" +
            "  {\n" +
            "    echo \"boot=$(date '+%Y-%m-%d %H:%M:%S')\"\n" +
            "    echo \"model=$(getprop ro.product.model)\"\n" +
            "    echo \"android=$(getprop ro.build.version.release)\"\n" +
            "    echo \"kernel=$(uname -r)\"\n" +
            "    echo \"module=" + MOD_VERSION + "\"\n" +
            "  } > " + DATA_DIR + "/status.txt 2>/dev/null\n" +
            "  chmod 0644 " + DATA_DIR + "/status.txt 2>/dev/null\n" +
            ") &\n";

    private static final String UNINSTALL =
            "#!/system/bin/sh\n" +
            "rm -rf " + DATA_DIR + " 2>/dev/null\n";

    public static File buildZip(Context ctx) throws Exception {
        File out = new File(ctx.getCacheDir(), "ik_shield_module.zip");
        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out));
        try {
            put(zos, "module.prop", PROP);
            put(zos, "customize.sh", CUSTOMIZE);
            put(zos, "post-fs-data.sh", POST_FS);
            put(zos, "service.sh", SERVICE);
            put(zos, "uninstall.sh", UNINSTALL);
        } finally {
            try { zos.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    private static void put(ZipOutputStream zos, String name, String body) throws Exception {
        ZipEntry e = new ZipEntry(name);
        e.setTime(System.currentTimeMillis());
        zos.putNextEntry(e);
        zos.write(body.getBytes("UTF-8"));
        zos.closeEntry();
    }

    // ---------------------------------------------------------------- 安装

    /**
     * 同步执行，调用方放后台线程。返回给人看的中文结果。
     */
    public static String install(Context ctx) {
        if (!WirelessDebugHelper.hasRoot()) return I18n.t(ctx, "没有 root，装不了模块。可以先用 Shizuku 通道（只能到 S1）。");
        try {
            File zip = buildZip(ctx);
            CommandGate.auditTrusted(ctx, "install-module " + zip.getName(), "用户点击安装安全模块");
            String push = WirelessDebugHelper.execSuTrusted("cp '" + zip.getAbsolutePath() + "' " + MOD_ZIP
                    + " && chmod 0644 " + MOD_ZIP + " && echo PUSHED");
            if (push == null || !push.contains("PUSHED")) {
                return I18n.t(ctx, "推送模块包失败") + "：" + oneLine(push);
            }

            String magisk = "M=$(command -v magisk 2>/dev/null); [ -n \"$M\" ] || for p in /data/adb/magisk/magisk "
                    + "/system/bin/magisk /system_ext/bin/magisk /debug_ramdisk/magisk; do [ -x \"$p\" ] && M=\"$p\" && break; done; "
                    + "if [ -n \"$M\" ]; then \"$M\" --install-module " + MOD_ZIP + " 2>&1; echo YL_MAGISK_RC=$?; else echo YL_NO_MAGISK; fi";
            String r1 = WirelessDebugHelper.execSuTrusted(magisk);
            if (r1 != null && r1.contains("YL_MAGISK_RC=0")) {
                return I18n.t(ctx, "已通过 Magisk 安装，重启后生效。") + "\n" + readState(ctx).summary(ctx);
            }

            String ksu = "K=$(command -v ksud 2>/dev/null); [ -n \"$K\" ] || for p in /data/adb/ksud "
                    + "/data/adb/ksu/bin/ksud /system/bin/ksud /debug_ramdisk/ksud; do [ -x \"$p\" ] && K=\"$p\" && break; done; "
                    + "if [ -n \"$K\" ]; then \"$K\" module install " + MOD_ZIP + " 2>&1; echo YL_KSU_RC=$?; else echo YL_NO_KSU; fi";
            String r2 = WirelessDebugHelper.execSuTrusted(ksu);
            if (r2 != null && (r2.contains("YL_KSU_RC=0") || r2.contains("success"))) {
                return I18n.t(ctx, "已通过 KernelSU 安装，重启后生效。") + "\n" + readState(ctx).summary(ctx);
            }

            String apd = "A=$(command -v apd 2>/dev/null); [ -n \"$A\" ] || for p in /data/adb/ap/bin/apd "
                    + "/data/adb/apd /system/bin/apd; do [ -x \"$p\" ] && A=\"$p\" && break; done; "
                    + "if [ -n \"$A\" ]; then \"$A\" module install " + MOD_ZIP + " 2>&1; echo YL_APD_RC=$?; else echo YL_NO_APD; fi";
            String r3 = WirelessDebugHelper.execSuTrusted(apd);
            if (r3 != null && r3.contains("YL_APD_RC=0")) {
                return I18n.t(ctx, "已通过 APatch 安装，重启后生效。") + "\n" + readState(ctx).summary(ctx);
            }

            // 兜底：直接解包到模块目录，Magic Mount 类管理器重启后会认
            String fallback = "rm -rf " + MOD_DIR + " && mkdir -p " + MOD_DIR + " && "
                    + "cd /data/local/tmp && (unzip -o ik_shield_module.zip -d " + MOD_DIR + " >/dev/null 2>&1 || "
                    + "busybox unzip -o ik_shield_module.zip -d " + MOD_DIR + " >/dev/null 2>&1) && "
                    + "chmod 0755 " + MOD_DIR + "/*.sh 2>/dev/null; chmod 0644 " + MOD_DIR + "/module.prop 2>/dev/null; "
                    + "MODPATH=" + MOD_DIR + " sh " + MOD_DIR + "/customize.sh 2>&1; echo YL_FALLBACK_RC=$?";
            String r4 = WirelessDebugHelper.execSuTrusted(fallback);
            if (r4 != null && r4.contains("YL_FALLBACK_RC=0")) {
                return I18n.t(ctx, "已写入通用模块目录，重启后生效。") + "\n" + readState(ctx).summary(ctx);
            }
            return I18n.t(ctx, "三条安装路径都没成功") + "\nMagisk：" + oneLine(r1) + "\nKernelSU：" + oneLine(r2)
                    + "\nAPatch：" + oneLine(r3) + "\n兜底：" + oneLine(r4);
        } catch (Throwable t) {
            return I18n.t(ctx, "安装异常") + "：" + P0.errorText(t);
        }
    }

    public static String uninstall(Context ctx) {
        try {
            CommandGate.auditTrusted(ctx, "uninstall-module " + MOD_ID, "用户点击卸载安全模块");
            String out = WirelessDebugHelper.execSuTrusted(
                    "rm -rf " + MOD_DIR + " " + DATA_DIR + " && rm -f " + MOD_ZIP + " && echo REMOVED");
            return out != null && out.contains("REMOVED") ? I18n.t(ctx, "已移除安全模块，重启后彻底生效。")
                    : I18n.t(ctx, "移除失败") + "：" + oneLine(out);
        } catch (Throwable t) {
            return I18n.t(ctx, "移除异常") + "：" + P0.errorText(t);
        }
    }

    // ---------------------------------------------------------------- 状态

    public static State readState(Context ctx) {
        State st = new State();
        try {
            String prop = WirelessDebugHelper.execSu("cat " + MOD_DIR + "/module.prop 2>/dev/null");
            if (prop != null && prop.contains("id=" + MOD_ID)) {
                st.installed = true;
                for (String line : prop.split("\n")) {
                    if (line.startsWith("version=")) st.version = line.substring(8).trim();
                }
            }
            String status = WirelessDebugHelper.execSu("cat " + DATA_DIR + "/status.txt 2>/dev/null");
            if (status != null && !status.contains("No such file")) {
                StringBuilder sb = new StringBuilder();
                for (String line : status.split("\n")) {
                    String s = line.trim();
                    if (s.isEmpty()) continue;
                    if (s.startsWith("boot=")) sb.append("上次开机：").append(s.substring(5));
                    else if (s.startsWith("model=")) sb.append("　机型：").append(s.substring(6));
                    else if (s.startsWith("module=")) sb.append("　模块：").append(s.substring(7));
                }
                st.status = sb.toString();
            }
            st.raw = (prop == null ? "" : prop) + "\n" + (status == null ? "" : status);
        } catch (Throwable t) {
            st.raw = P0.errorText(t);
        }
        return st;
    }

    public static State state(Context ctx) {
        // 只在确实有 root 时才去读，避免无 root 设备上白白卡 8 秒
        if (!WirelessDebugHelper.hasRoot()) return new State();
        return readState(ctx);
    }

    private static String oneLine(String s) {
        if (s == null) return "无输出";
        String t = s.replace('\n', ' ').trim();
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }
}
