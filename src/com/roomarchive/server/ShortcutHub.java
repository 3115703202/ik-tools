package com.roomarchive.server;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 动态快捷方式的唯一出口。
 *
 * 5.5.186 之前有三处各写各的：沙箱用 addDynamicShortcuts、玩机指令和模拟来电用
 * setDynamicShortcuts。set 是整体替换，先建 4 条玩机指令，再点一次模拟来电，
 * 前面 4 条就被顶掉了；反过来也一样。再加上每应用 dynamic 名额有限（多数 ROM 是 5 个），
 * 一超就静默丢。
 *
 * 现在统一走这里：读现有 → 按 id 合并去重 → 按上限截断 → 写回 → 回读校验。
 */
public final class ShortcutHub {

    private ShortcutHub() {}

    public static int maxCount(Context c) {
        try {
            ShortcutManager sm = sm(c);
            if (sm == null) return 5;
            int n = sm.getMaxShortcutCountPerActivity();
            return n <= 0 ? 5 : n;
        } catch (Throwable t) {
            return 5;
        }
    }

    private static ShortcutManager sm(Context c) {
        if (Build.VERSION.SDK_INT < 25) return null;
        try {
            return (ShortcutManager) c.getSystemService(Context.SHORTCUT_SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    public static List<ShortcutInfo> dynamics(Context c) {
        List<ShortcutInfo> out = new ArrayList<>();
        ShortcutManager sm = sm(c);
        if (sm == null) return out;
        try {
            out.addAll(sm.getDynamicShortcuts());
        } catch (Throwable ignored) {}
        return out;
    }

    public static List<ShortcutInfo> pinned(Context c) {
        List<ShortcutInfo> out = new ArrayList<>();
        ShortcutManager sm = sm(c);
        if (sm == null) return out;
        try {
            out.addAll(sm.getPinnedShortcuts());
        } catch (Throwable ignored) {}
        return out;
    }

    /** 合并写入。返回真正写进去的条数（被上限截断时会小于入参）。 */
    public static int merge(Context c, List<ShortcutInfo> add) {
        ShortcutManager sm = sm(c);
        if (sm == null || add == null || add.isEmpty()) return 0;
        try {
            Map<String, ShortcutInfo> all = new LinkedHashMap<>();
            for (ShortcutInfo s : sm.getDynamicShortcuts()) all.put(s.getId(), s);
            for (ShortcutInfo s : add) all.put(s.getId(), s); // 同 id 覆盖，不重复占位
            int max = maxCount(c);
            List<ShortcutInfo> out = new ArrayList<>();
            // 新加的在前面，旧的往后，超上限截掉最旧的
            List<String> order = new ArrayList<>();
            for (ShortcutInfo s : add) if (!order.contains(s.getId())) order.add(s.getId());
            for (ShortcutInfo s : sm.getDynamicShortcuts()) if (!order.contains(s.getId())) order.add(s.getId());
            for (String id : order) {
                if (out.size() >= max) break;
                ShortcutInfo s = all.get(id);
                if (s != null) out.add(s);
            }
            sm.setDynamicShortcuts(out);
            // 回读：有些 ROM 会静默砍掉超限的，写进去多少以读回来为准
            int n = sm.getDynamicShortcuts().size();
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 单个加入（不顶掉别人）。 */
    public static boolean add(Context c, ShortcutInfo s) {
        if (s == null) return false;
        List<ShortcutInfo> one = new ArrayList<>();
        one.add(s);
        return merge(c, one) > 0;
    }

    public static void remove(Context c, String id) {
        ShortcutManager sm = sm(c);
        if (sm == null || id == null) return;
        try {
            sm.removeDynamicShortcuts(java.util.Collections.singletonList(id));
        } catch (Throwable ignored) {}
    }

    public static void clearDynamic(Context c) {
        ShortcutManager sm = sm(c);
        if (sm == null) return;
        try {
            sm.removeAllDynamicShortcuts();
        } catch (Throwable ignored) {}
    }

    /** 固定到桌面（能固定就固定，固定不了退动态）。 */
    public static boolean pin(Context c, ShortcutInfo info) {
        ShortcutManager sm = sm(c);
        if (sm == null || info == null) return false;
        try {
            if (sm.isRequestPinShortcutSupported()) return sm.requestPinShortcut(info, null);
        } catch (Throwable ignored) {}
        return add(c, info);
    }

    /** 造一条指向 ShortcutDispatchActivity 的快捷方式，页面导出问题都在这层被绕开。 */
    public static ShortcutInfo build(Context c, String id, String label, String go, Icon icon) {
        Intent i = new Intent(c, ShortcutDispatchActivity.class);
        i.setAction(Intent.ACTION_VIEW);
        i.putExtra(ShortcutDispatchActivity.EXTRA_GO, go);
        ShortcutInfo.Builder b = new ShortcutInfo.Builder(c, id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIntent(i);
        try {
            b.setActivity(new ComponentName(c, ShortcutDispatchActivity.class));
        } catch (Throwable ignored) {}
        if (icon != null) b.setIcon(icon);
        else {
            try {
                b.setIcon(Icon.createWithResource(c, R.drawable.ic_launcher));
            } catch (Throwable ignored) {}
        }
        return b.build();
    }
}
