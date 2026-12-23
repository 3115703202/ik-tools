package com.roomarchive.server;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面 alias 切换与校正。
 *
 * <p>背景：IK 的 23 套伪装图标是 23 个 activity-alias，同一时刻只该有一个 enabled。
 * 但国产桌面（尤其华为/鸿蒙、荣耀）在一次 PackageManager 刷新里同时收到「旧 alias 关 + 新 alias 开」时，
 * 往往只把新图标加进桌面、不把旧图标删掉，用户看到的就是「桌面两个 IK 图标」。
 * 5.0.40 在核心伪装上验证过的做法是分两步：先全关 → 停 0.9 秒让桌面自己移除旧图标 → 再开目标。
 *
 * <p>本类把这套做法收成公共实现，本体伪装（SkinActivity）和启动校正（App）共用一份，
 * 并额外做三件事：切换后回读校验唯一性、清掉历史遗留的多开状态、切换完主动刷新桌面进程。
 */
public final class LauncherAlias {

    /** IK 本体自己的伪装套数来自 SkinActivity.PRESETS，这里只做唯一性约束。 */
    public static final String PKG_SUFFIX = ".alias.";

    /** 常见桌面包名，按国内市占排序；命中第一个能重启的就够。 */
    private static final String[] LAUNCHER_PKGS = {
            "com.huawei.android.launcher", "com.hihonor.android.launcher",
            "com.miui.home", "com.oppo.launcher", "com.bbk.launcher2",
            "com.sec.android.app.launcher", "com.android.launcher3",
            "com.google.android.apps.nexuslauncher", "com.teslacoilsw.launcher"
    };

    private static final String PREF = "ik_skin";

    public interface Callback {
        /** ok=true 时 enabled 就是当前唯一启用的 alias key。 */
        void done(boolean ok, String key, String detail);
    }

    /**
     * 两阶段切换：全关 → 0.9s → 开目标 → 回读校验 → 刷新桌面。
     * 全程在后台线程执行，回调回主线程。
     */
    public static void switchTo(Context ctx, String key) {
        switchTo(ctx, key, null);
    }

    public static void switchTo(Context ctx, String key, Callback cb) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            boolean ok;
            String detail;
            try {
                // 第一阶段：把全部 alias 关掉。桌面在这一步只会收到「移除」，不会同时看到新增。
                setAll(app, false, null);
                sleep(900);
                // 第二阶段：只开目标。
                ok = setOne(app, key, true);
                // 回读校验：必须「目标开、其余全关」，否则再补一轮。
                if (ok) {
                    List<String> on = enabledKeys(app);
                    if (on.size() != 1 || !key.equals(on.get(0))) {
                        setAll(app, false, key);
                        sleep(400);
                        ok = setOne(app, key, true);
                        on = enabledKeys(app);
                        ok = on.size() == 1 && key.equals(on.get(0));
                        detail = ok ? "已校正为单图标" : "仍有 " + on.size() + " 个入口开启：" + on;
                    } else {
                        detail = "单图标";
                    }
                } else {
                    detail = "组件状态写入被系统拒绝";
                }
                if (ok) {
                    app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                            .edit().putString("alias", key).apply();
                    refreshLauncher(app);
                }
            } catch (Throwable t) {
                ok = false;
                detail = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final boolean fok = ok;
            final String fdetail = detail;
            post(() -> {
                if (cb != null) cb.done(fok, key, fdetail);
            });
        }, "alias-switch").start();
    }

    /**
     * 启动时的静默校正：只有在「启用数量和目标不一致」时才动手，正常情况零副作用，
     * 避免每次冷启动都抖一次桌面。返回是否做过修正。
     */
    public static boolean reconcileIfNeeded(Context ctx) {
        try {
            String selected = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString("alias", "Default");
            if (!isKnown(selected)) selected = "Default";
            List<String> on = enabledKeys(ctx);
            if (on.size() == 1 && selected.equals(on.get(0))) return false;
            if (on.isEmpty() && "Default".equals(selected)) {
                // 一套都没开（可能刚被清过组件状态），补开默认那套，但不走两阶段延迟。
                setOne(ctx, selected, true);
                return true;
            }
            switchTo(ctx, selected, null);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 当前真正处于 enabled 的 alias key 列表，顺序按 PRESETS。 */
    public static List<String> enabledKeys(Context ctx) {
        List<String> out = new ArrayList<>();
        try {
            PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            for (Object[] p : SkinActivity.PRESETS) {
                int st = pm.getComponentEnabledSetting(
                        new ComponentName(pkg, pkg + PKG_SUFFIX + p[0]));
                // DEFAULT 表示跟随 manifest；manifest 里只有 Default 是 true。
                if (st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        || (st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                        && "Default".equals(p[0]))) {
                    out.add((String) p[0]);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static boolean isKnown(String key) {
        for (Object[] p : SkinActivity.PRESETS) if (((String) p[0]).equals(key)) return true;
        return false;
    }

    private static boolean setOne(Context ctx, String key, boolean enable) {
        try {
            PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            pm.setComponentEnabledSetting(new ComponentName(pkg, pkg + PKG_SUFFIX + key),
                    enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 关掉全部 alias；except 不为空时保留这一个。 */
    private static void setAll(Context ctx, boolean enable, String except) {
        try {
            PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            for (Object[] p : SkinActivity.PRESETS) {
                String key = (String) p[0];
                if (except != null && except.equals(key)) continue;
                pm.setComponentEnabledSetting(new ComponentName(pkg, pkg + PKG_SUFFIX + key),
                        enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 让桌面重建图标列表。华为/鸿蒙对第三方 am force-stop 桌面会返回 Permission denied，
     * 这时退一步把 HOME 重新拉一次，多数机型会重读组件状态。
     * 失败不抛错，交给调用方决定要不要提示用户手动清理。
     */
    public static int refreshLauncher(Context ctx) {
        try {
            if (!ShizukuManager.isConnected()) return 0;
            for (String pkg : LAUNCHER_PKGS) {
                String out = ShizukuManager.execShell(ctx, new String[]{"am", "force-stop", pkg});
                if (!shellFailed(out)) return 1;
            }
            String home = ShizukuManager.execShell(ctx, new String[]{
                    "am", "start", "-a", "android.intent.action.MAIN",
                    "-c", "android.intent.category.HOME", "-f", "0x10200000"});
            if (!shellFailed(home)) return 2;
        } catch (Throwable ignored) {
        }
        return 0;
    }

    public static String refreshHint(int mode) {
        if (mode == 1) return "桌面已重启，旧图标应该没了";
        if (mode == 2) return "已让桌面重新加载；旧图标还在就长按拖走，或重启一次手机";
        return "没权限重启桌面。长按旧图标拖走，或重启一次手机";
    }

    private static boolean shellFailed(String out) {
        if (out == null) return true;
        String s = out.toLowerCase();
        return s.contains("permission denied") || s.contains("exception")
                || s.contains("error") || s.contains("failure") || s.contains("not allowed")
                || s.contains("denied");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void post(Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }

    private LauncherAlias() {
    }
}
