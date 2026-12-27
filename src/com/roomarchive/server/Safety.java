package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/** 第 1 步公共安全件：危险动作二次确认、安装未知来源权限跳转。 */
public final class Safety {

    private Safety() {}

    public static void confirm(Activity a, String title, String message, Runnable onOk) {
        if (a == null || a.isFinishing()) return;
        try {
            new AlertDialog.Builder(a)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton("继续", (d, w) -> {
                        if (onOk != null) onOk.run();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Throwable t) {
            DiagLog.e("Safety", "confirm failed", t);
        }
    }

    public static boolean canInstallPackages(Activity a) {
        if (a == null || Build.VERSION.SDK_INT < 26) return true;
        try {
            return a.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            DiagLog.e("Safety", "canRequestPackageInstalls failed", t);
            return true;
        }
    }

    /** 跳到本应用的「安装未知应用」授权页；厂商 ROM 失败时退回安全设置。 */
    public static void openInstallPermission(Activity a) {
        if (a == null) return;
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
            DiagLog.mark("安装器", I18n.t("安装权限"), I18n.t("打开系统授权页"));
        } catch (Throwable t) {
            try {
                a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                DiagLog.mark("安装器", I18n.t("安装权限"), I18n.t("退回安全设置"));
            } catch (Throwable t2) {
                DiagLog.e("Safety", "open install permission failed", t2);
            }
        }
    }
}
