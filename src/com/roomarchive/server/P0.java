package com.roomarchive.server;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 第 2 步 P0 公共运行时。
 *
 * <p>把 5.5.18 的诊断底座自动接到所有 P0 页面：记录进入/离开/低内存，
 * 保存“上次模块”和每个模块自己的轻量状态；同时提供统一的危险动作确认、
 * 权限拒绝后的设置入口，以及脱敏后的设备摘要。</p>
 */
public final class P0 {

    private static final String PREFS = "ik_p0";
    private static final String KEY_LAST = "last_module";
    private static final String KEY_LAST_AT = "last_at";
    private static final String KEY_LAST_CLASS = "last_class";

    private static String currentModule = "";
    private static long currentAt = 0L;
    private static boolean installed = false;

    private P0() {}

    public static void install(Application app) {
        if (app == null || installed) return;
        installed = true;
        try {
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) {
                    if (a != null && isP0(a.getClass().getSimpleName())) {
                        DiagLog.mark(label(a.getClass().getSimpleName()), "页面创建",
                                b == null ? "新会话" : "恢复会话");
                    }
                }

                @Override public void onActivityStarted(Activity a) {}

                @Override public void onActivityResumed(Activity a) {
                    if (a == null || !isP0(a.getClass().getSimpleName())) return;
                    currentModule = label(a.getClass().getSimpleName());
                    currentAt = System.currentTimeMillis();
                    try {
                        prefs(a).edit()
                                .putString(KEY_LAST, currentModule)
                                .putString(KEY_LAST_CLASS, a.getClass().getSimpleName())
                                .putLong(KEY_LAST_AT, currentAt)
                                .apply();
                    } catch (Throwable ignored) {}
                    DiagLog.mark(currentModule, "前台", deviceSummary());
                }

                @Override public void onActivityPaused(Activity a) {
                    if (a == null || !isP0(a.getClass().getSimpleName())) return;
                    DiagLog.mark(label(a.getClass().getSimpleName()), "后台", "已暂停");
                }

                @Override public void onActivityStopped(Activity a) {}

                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}

                @Override public void onActivityDestroyed(Activity a) {
                    if (a != null && isP0(a.getClass().getSimpleName())) {
                        DiagLog.mark(label(a.getClass().getSimpleName()), "页面关闭", "已销毁");
                    }
                }
            });
        } catch (Throwable t) {
            DiagLog.e("P0", "install lifecycle failed", t);
        }
        try {
            app.registerComponentCallbacks(new android.content.ComponentCallbacks2() {
                @Override public void onConfigurationChanged(android.content.res.Configuration c) {}
                @Override public void onLowMemory() { DiagLog.mark("P0", "低内存", "系统回调"); }
                @Override public void onTrimMemory(int level) {
                    if (level >= TRIM_MEMORY_RUNNING_LOW) {
                        DiagLog.mark("P0", "内存回收", "level=" + level);
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    /** 每个 P0 页面 onCreate 调一次，确保设备摘要和上次入口落到诊断日志。 */
    public static void attach(Activity a, String module) {
        if (a == null || module == null) return;
        currentModule = module;
        currentAt = System.currentTimeMillis();
        try {
            prefs(a).edit()
                    .putString(KEY_LAST, module)
                    .putString(KEY_LAST_CLASS, a.getClass().getSimpleName())
                    .putLong(KEY_LAST_AT, currentAt)
                    .apply();
        } catch (Throwable ignored) {}
        DiagLog.mark(module, "进入", deviceSummary());
    }

    public static void action(String module, String action, String result) {
        DiagLog.mark(safe(module), safe(action), redact(result));
    }

    public static void fail(String module, String action, Throwable t) {
        DiagLog.e(safe(module), safe(action), t);
        DiagLog.mark(safe(module), safe(action), "失败：" + errorText(t));
    }

    public static void statePut(Context c, String module, String key, String value) {
        try {
            prefs(c).edit().putString(stateKey(module, key), value == null ? "" : value).apply();
        } catch (Throwable ignored) {}
    }

    public static String stateGet(Context c, String module, String key, String def) {
        try {
            return prefs(c).getString(stateKey(module, key), def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void stateRemove(Context c, String module, String key) {
        try {
            prefs(c).edit().remove(stateKey(module, key)).apply();
        } catch (Throwable ignored) {}
    }

    public static String lastModule(Context c) {
        try {
            return prefs(c).getString(KEY_LAST, "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static String lastClass(Context c) {
        try {
            return prefs(c).getString(KEY_LAST_CLASS, "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static String lastAt(Context c) {
        try {
            long v = prefs(c).getLong(KEY_LAST_AT, 0L);
            if (v <= 0) return "";
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(v));
        } catch (Throwable t) {
            return "";
        }
    }

    public static String currentModule() {
        return currentModule == null ? "" : currentModule;
    }

    public static boolean isP0(String simpleName) {
        if (simpleName == null) return false;
        switch (simpleName) {
            case "WirelessDebugActivity":
            case "InstallerActivity":
            case "PrivilegeCoreActivity":
            case "AdbTerminalActivity":
            case "PlayCommandsActivity":
            case "IconHideActivity":
            case "NetDiskActivity":
            case "BrowserActivity":
            case "DownloadActivity":
            case "LocalAiActivity":
            case "ScreenRecordActivity":
            case "AutoClickActivity":
            case "VirtualMicActivity":
            case "RealtimeVoiceActivity":
            case "ServerActivity":
            case "AppBackupActivity":
            case "PrivacyCheckActivity":
            case "WorldWarActivity":
            case "FPS3DActivity":
                return true;
            default:
                return false;
        }
    }

    public static String label(String simpleName) {
        if (simpleName == null) return "";
        switch (simpleName) {
            case "WirelessDebugActivity": return "无线调试";
            case "InstallerActivity": return "安装器";
            case "PrivilegeCoreActivity": return "内置特权";
            case "AdbTerminalActivity": return "终端";
            case "PlayCommandsActivity": return "玩机指令";
            case "IconHideActivity": return "图标隐身";
            case "NetDiskActivity": return "网盘解析";
            case "BrowserActivity": return "浏览器";
            case "DownloadActivity": return "下载中心";
            case "LocalAiActivity": return "本地 AI";
            case "ScreenRecordActivity": return "录屏";
            case "AutoClickActivity": return "自动点击";
            case "VirtualMicActivity": return "虚拟麦克风";
            case "RealtimeVoiceActivity": return "实时变声器";
            case "ServerActivity": return "服务器";
            case "AppBackupActivity": return "应用备份";
            case "PrivacyCheckActivity": return "隐私检查";
            case "WorldWarActivity": return "世界大战";
            case "FPS3DActivity": return "3D 枪战";
            default: return simpleName;
        }
    }

    public static String deviceSummary() {
        String abi = "";
        try {
            if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
                abi = Build.SUPPORTED_ABIS[0];
            }
        } catch (Throwable ignored) {}
        return safe(Build.MANUFACTURER) + " " + safe(Build.MODEL)
                + " · Android " + safe(Build.VERSION.RELEASE)
                + " (SDK " + Build.VERSION.SDK_INT + ")"
                + (abi.isEmpty() ? "" : " · " + abi)
                + " · " + safe(Build.DISPLAY);
    }

    public static String permissionSummary(Context c) {
        if (c == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("通知=").append(hasNotification(c) ? "有" : "无");
        sb.append("，悬浮窗=").append(canDrawOverlays(c) ? "有" : "无");
        sb.append("，无障碍=").append(hasAccessibility(c) ? "有" : "无");
        sb.append("，安装未知应用=").append(canInstall(c) ? "有" : "无");
        return sb.toString();
    }

    public static boolean hasNotification(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    public static boolean canDrawOverlays(Context c) {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasAccessibility(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.contains(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean canInstall(Context c) {
        try {
            return Build.VERSION.SDK_INT < 26
                    || c.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return true;
        }
    }

    public static void openAppSettings(Activity a) {
        if (a == null) return;
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
        } catch (Throwable t) {
            toast(a, "打不开应用设置，请到系统设置手动查找 IK工具箱");
        }
    }

    public static void openAccessibility(Activity a) {
        if (a == null) return;
        try {
            a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            toast(a, "打不开无障碍设置，请到系统设置手动开启");
        }
    }

    public static void openOverlay(Activity a) {
        if (a == null) return;
        try {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + a.getPackageName())));
        } catch (Throwable t) {
            openAppSettings(a);
        }
    }

    public static void confirm(Activity a, String title, String message, Runnable ok) {
        Safety.confirm(a, title, message, ok);
    }

    public static void toast(Activity a, String msg) {
        if (a == null) return;
        try {
            Toast.makeText(a, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    public static void toastLong(Activity a, String msg) {
        if (a == null) return;
        try {
            Toast.makeText(a, msg, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {}
    }

    public static String redact(String s) {
        if (s == null) return "";
        String out = s;
        try {
            out = out.replaceAll("(?i)(token|password|passwd|cookie|authorization|sign|pwd|code)=([^&\\s]+)", "$1=***");
            out = out.replaceAll("(?i)(--token\\s+)(\\S+)", "$1***");
            out = out.replaceAll("(?i)(Bearer\\s+)(\\S+)", "$1***");
        } catch (Throwable ignored) {}
        return snip(out, 800);
    }

    public static String errorText(Throwable t) {
        if (t == null) return I18n.t("未知错误");
        String m = t.getMessage();
        return m == null || m.trim().isEmpty() ? t.getClass().getSimpleName() : m;
    }

    public static String snip(String s, int max) {
        if (s == null) return "";
        String one = s.replace('\n', ' ').replace('\r', ' ');
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String stateKey(String module, String key) {
        return "s_" + (module == null ? "" : module) + "_" + (key == null ? "" : key);
    }

    private static String safe(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('\r', ' ');
    }
}
