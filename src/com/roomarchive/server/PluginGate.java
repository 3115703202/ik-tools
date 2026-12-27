package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;

/** 功能入口的扩展包检查：没装不硬崩，直接给下载入口。 */
public final class PluginGate {
    private PluginGate() {}

    /** true 表示已安装，可以继续；false 表示已弹下载提示，调用方应 return。 */
    public static boolean ensure(final Activity a, String id) {
        PluginManager.loadCatalog(a);
        PluginManager.recoverPending(a, id);
        if (PluginManager.isInstalled(a, id)) {
            PluginAutoUpdater.maybeCheck(a, id);
            return true;
        }
        final PluginManager.Plugin p = PluginManager.find(id);
        String name = p == null ? I18n.t("扩展包") : p.name;
        String size = p == null ? "" : I18n.t("（约 ") + PluginManager.formatSize(p.bytes) + "）";
        new AlertDialog.Builder(a)
                .setTitle("需要下载" + name)
                .setMessage(I18n.t("为了把安装包压小，这个功能改成按需扩展包") + size + "。\n\n"
                        + I18n.t("下载后直接解压到 IK 私有目录，不会额外安装 APK，也不会在桌面多图标。"))
                .setPositiveButton("去下载", (d, w) -> {
                    Intent it = new Intent(a, PluginCenterActivity.class);
                    if (id != null) it.putExtra(PluginManager.EXTRA_PLUGIN, id);
                    a.startActivity(it);
                    a.finish();
                })
                .setNegativeButton(I18n.t("先不装"), (d, w) -> a.finish())
                .setCancelable(false)
                .show();
        return false;
    }
}
