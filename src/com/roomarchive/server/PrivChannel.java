package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;

/**
 * 统一特权通道：官方 Shizuku 与 IK 内置核心（Stellar 服务端）任一可用即视为就绪。
 * 之前各页面直接判断 moe.shizuku.privileged.api 是否安装，只用核心的用户会被误判“未安装”。
 */
public final class PrivChannel {

    public static final String OFFICIAL = ShizukuManager.SHIZUKU_PACKAGE;
    public static final String CORE = "roro.stellar.manager";

    private PrivChannel() {}

    public static boolean installed(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean installedOfficial(Context ctx) { return installed(ctx, OFFICIAL); }

    public static boolean installedCore(Context ctx) { return installed(ctx, CORE); }

    /** 任意一侧已安装 */
    public static boolean installed(Context ctx) {
        return installedOfficial(ctx) || installedCore(ctx);
    }

    public static boolean running() {
        return ShizukuManager.isConnected();
    }

    public static boolean authorized() {
        return running() && ShizukuManager.isAuthorized();
    }

    /** 当前 binder 来自哪一侧：内置核心 / 官方 Shizuku / 空 */
    public static String source(Context ctx) {
        return ShizukuManager.sourceLabel(ctx);
    }

    /** 一句话状态，页面标题、状态条都用它 */
    public static String statusText(Context ctx) {
        if (authorized()) {
            String s = source(ctx);
            return I18n.t("已就绪") + (s.length() > 0 ? " · " + s : "");
        }
        if (running()) return I18n.t("通道在线 · 待授权");
        if (installed(ctx)) return I18n.t("未启动");
        return I18n.t("未安装任何通道");
    }

    /** 打开指定通道：官方启动 App，核心跳「内置特权」页 */
    public static void openChannel(Context ctx, String pkg) {
        if (CORE.equals(pkg)) {
            try {
                Intent it = new Intent(ctx, PrivilegeCoreActivity.class);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Intent it = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                return;
            }
        } catch (Throwable ignored) {}
        if (OFFICIAL.equals(pkg)) {
            try {
                Intent it = new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse(ShizukuManager.SHIZUKU_DOWNLOAD_URL));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
            } catch (Throwable ignored) {}
        }
    }

    /**
     * 通道选择弹层：装了哪个点哪个，没装给出安装入口。
     * 取代原来「没装官方 Shizuku 就跳 GitHub」的单一分支。
     */
    public static void openPicker(final Activity a) {
        if (a == null || a.isFinishing()) return;
        final boolean off = installedOfficial(a);
        final boolean core = installedCore(a);
        String line1 = I18n.t("官方 Shizuku") + (off ? I18n.t("（已安装）") : I18n.t("（未安装）"));
        String line2 = I18n.t("内置核心 roro.stellar.manager") + (core ? I18n.t("（已安装）") : I18n.t("（未安装）"));
        String msg = I18n.t("两条通道任选其一即可，功能完全通用：\n\n")
                + "· " + line1 + "\n"
                + "· " + line2 + "\n\n"
                + (authorized() ? I18n.t("当前已就绪：") + statusText(a) + "\n\n" : "")
                + I18n.t("没装的话：官方点「打开 Shizuku」会去下载页；内置核心点「内置特权」页可一键安装。");
        new AlertDialog.Builder(a)
                .setTitle(I18n.t("特权通道"))
                .setMessage(msg)
                .setPositiveButton(off ? I18n.t("打开 Shizuku") : I18n.t("安装 Shizuku"),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                openChannel(a, OFFICIAL);
                            }
                        })
                .setNeutralButton(core ? I18n.t("打开内置核心") : I18n.t("安装内置核心"),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                openChannel(a, CORE);
                            }
                        })
                .setNegativeButton(I18n.t("关闭"), null)
                .show();
    }

    /** 双通道并存提示：两个都在跑时给出一次性提醒，避免用户以为互相冲突 */
    public static boolean bothInstalled(Context ctx) {
        return installedOfficial(ctx) && installedCore(ctx);
    }
}
