package com.roomarchive.server;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;

/**
 * 给沙箱应用在桌面建图标：点图标直接免安装打开。
 * Android 8 以后走 ShortcutManager 的「添加到主屏幕」，老系统走广播。
 */
public final class Shortcuts {

    public static final String SCHEME = "iksandbox";

    public static Uri uriFor(String pkg, String cls) {
        return Uri.parse(SCHEME + "://open?pkg=" + Uri.encode(pkg) + "&cls=" + Uri.encode(cls == null ? "" : cls));
    }

    public static Intent intentFor(Context c, String pkg, String cls) {
        Intent i = new Intent(c, SandboxEntryActivity.class);
        i.setAction(Intent.ACTION_VIEW);
        i.setData(uriFor(pkg, cls));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return i;
    }

    /** 建桌面图标。返回 false 表示系统不打算配合，调用方给出提示。 */
    public static boolean install(Context c, String pkg, String label, String cls, Bitmap icon) {
        Intent target = intentFor(c, pkg, cls);
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                ShortcutManager sm = (ShortcutManager) c.getSystemService(Context.SHORTCUT_SERVICE);
                if (sm == null) return false;
                ShortcutInfo.Builder b = new ShortcutInfo.Builder(c, "sb_" + pkg)
                        .setShortLabel(label == null || label.isEmpty() ? pkg : label)
                        .setLongLabel(label == null || label.isEmpty() ? pkg : label)
                        .setIntent(target);
                if (icon != null) b.setIcon(Icon.createWithBitmap(icon));
                ShortcutInfo info = b.build();
                if (sm.isRequestPinShortcutSupported()) {
                    sm.requestPinShortcut(info, null);
                    return true;
                }
                // 桌面不支持固定，退一步放进长按应用图标的快捷方式里
                for (ShortcutInfo s : sm.getDynamicShortcuts()) {
                    if (s.getId().equals(info.getId())) { sm.removeDynamicShortcuts(java.util.Arrays.asList(info.getId())); }
                }
                sm.addDynamicShortcuts(java.util.Arrays.asList(info));
                return false;
            } catch (Throwable t) {
                return false;
            }
        }
        // Android 7.x：老式广播
        try {
            Intent add = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
            add.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target);
            add.putExtra(Intent.EXTRA_SHORTCUT_NAME, label == null || label.isEmpty() ? pkg : label);
            add.putExtra("duplicate", false);
            if (icon != null) add.putExtra(Intent.EXTRA_SHORTCUT_ICON, icon);
            c.sendBroadcast(add);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private Shortcuts() {}
}
