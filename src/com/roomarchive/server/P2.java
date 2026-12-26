package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

/**
 * 第 3 步 P2 打磨公共层。
 *
 * 只做四件轻量的事：主题/系统栏跟随、字体与屏幕尺寸探测、分享与状态恢复、
 * 触控热区与无障碍描述兜底。不联网、不新增权限，也不改变各模块原有业务逻辑。
 */
public final class P2 {

    private static final String SP = "p2_state";
    private static final float LARGE_FONT = 1.3f;
    private static final int SMALL_WIDTH_DP = 360;

    private P2() {}

    /** 每个 P2 页面进入时调用：写一条本机诊断、补系统栏，不弹任何东西。 */
    public static void attach(Activity a, String module) {
        if (a == null) return;
        try {
            Tools.applyStatusBar(a);
            DiagLog.mark(module, "enter", "theme=" + (Tools.isDark(a) ? "dark" : "light")
                    + " font=" + String.format(Locale.US, "%.2f", fontScale(a))
                    + " widthDp=" + widthDp(a));
        } catch (Throwable ignored) {}
    }

    /** 系统关闭动画/开发者选项把动画设为 0 时，所有页面都不再做入场动效。 */
    public static boolean reduceMotion(Context c) {
        try {
            float v = Settings.Global.getFloat(c.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            return v <= 0.01f;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 全屏取景/色彩测试页不做整页淡入，避免闪白或影响坏点判断。 */
    public static boolean skipEnterMotion(Activity a) {
        if (a == null) return true;
        String n = a.getClass().getSimpleName();
        return n.equals("ScreenTestActivity") || n.equals("QrScanActivity")
                || n.equals("AICameraActivity") || n.equals("LensActivity")
                || n.equals("PanoramaActivity") || n.equals("ShikongActivity");
    }

    public static float fontScale(Context c) {
        try {
            return c.getResources().getConfiguration().fontScale;
        } catch (Throwable t) {
            return 1f;
        }
    }

    public static int widthDp(Context c) {
        try {
            Configuration cfg = c.getResources().getConfiguration();
            return cfg.screenWidthDp;
        } catch (Throwable t) {
            return 360;
        }
    }

    public static boolean largeFont(Context c) {
        return fontScale(c) >= LARGE_FONT;
    }

    public static boolean smallScreen(Context c) {
        return widthDp(c) < SMALL_WIDTH_DP;
    }

    /** 触控热区 + 无障碍描述兜底。可重复调用，不改已有 contentDescription。 */
    public static void polish(View root) {
        walk(root, 0);
    }

    private static void walk(View v, int depth) {
        if (v == null || depth > 80) return;
        try {
            if (v.isClickable()) {
                Tools.touch48(v);
                if (v.getContentDescription() == null) {
                    CharSequence text = null;
                    if (v instanceof TextView) {
                        text = ((TextView) v).getText();
                    } else {
                        // 图标按钮 / 卡片容器：TalkBack 之前只会读「按钮」，什么都不说
                        String agg = labelOf(v, 0);
                        if (agg != null) text = agg;
                    }
                    if (text != null && text.length() > 0) v.setContentDescription(text);
                }
                if (Build.VERSION.SDK_INT >= 16) {
                    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                }
                // 选中态（桌面分类、底部 tab、筛选 chip）要能被读出来
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        if (v.isSelected() || v.isActivated()) v.setStateDescription(I18n.t("已选中"));
                        else if (v.isSelected() == false && v.getStateDescription() != null) v.setStateDescription(null);
                    } catch (Throwable ignored) {}
                }
                // 容器自己已经有朗读文案了，就别再逐个子控件念一遍
                if (v.getContentDescription() != null && v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++) {
                        View c = g.getChildAt(i);
                        if (c == null || c.getContentDescription() != null) continue;
                        if (Build.VERSION.SDK_INT >= 16) {
                            c.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                        }
                    }
                }
            }
            if (v instanceof EditText) {
                EditText e = (EditText) v;
                if (e.getContentDescription() == null && e.getHint() != null) {
                    e.setContentDescription(e.getHint());
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), depth + 1);
            }
        } catch (Throwable ignored) {}
    }

    /** 聚合子控件里的文字，作为图标按钮 / 卡片的朗读文案。 */
    private static String labelOf(View v, int depth) {
        if (v == null || depth > 6) return null;
        StringBuilder sb = new StringBuilder();
        collectLabel(v, sb, depth);
        String out = sb.toString().trim();
        return out.isEmpty() ? null : out;
    }

    private static void collectLabel(View v, StringBuilder sb, int depth) {
        if (v == null || depth > 6 || sb.length() > 80) return;
        try {
            if (v instanceof TextView) {
                CharSequence t = ((TextView) v).getText();
                if (t != null && t.length() > 0) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(t);
                }
                return;
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) collectLabel(g.getChildAt(i), sb, depth + 1);
            }
        } catch (Throwable ignored) {}
    }

    public static void shareText(Activity a, String title, String text) {
        if (a == null || text == null || text.trim().isEmpty()) {
            toast(a, I18n.t("暂无可分享内容"));
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, title == null ? "IK工具箱" : title);
            i.putExtra(Intent.EXTRA_TEXT, text);
            a.startActivity(Intent.createChooser(i, title == null ? I18n.t("分享") : title));
            DiagLog.mark("P2", "share-text", text.length() + " chars");
        } catch (Throwable t) {
            toast(a, I18n.t("没有可用的分享应用"));
            DiagLog.e("P2", "share-text", t);
        }
    }

    public static void shareFile(Activity a, File f, String mime, String title) {
        if (a == null || f == null || !f.isFile()) {
            toast(a, I18n.t("文件不存在，无法分享"));
            return;
        }
        try {
            Uri uri = IkFileProvider.uriFor(a, f);
            if (uri == null) {
                toast(a, I18n.t("文件准备失败，请重试"));
                return;
            }
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime == null ? "application/octet-stream" : mime);
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, title == null ? I18n.t("分享文件") : title));
            DiagLog.mark("P2", "share-file", f.getName());
        } catch (Throwable t) {
            toast(a, I18n.t("分享失败，请重试"));
            DiagLog.e("P2", "share-file", t);
        }
    }

    public static void copy(Activity a, String label, String text) {
        if (a == null || text == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
            toast(a, I18n.t("已复制"));
        } catch (Throwable t) {
            toast(a, I18n.t("复制失败"));
        }
    }

    public static void toast(Activity a, String msg) {
        if (a == null) return;
        try {
            Toast.makeText(a, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    /** 统一失败弹窗：给出可执行的重试路径，而不是只 Toast 一句“失败”。 */
    public static void error(Activity a, String title, String message, Runnable retry) {
        if (a == null || a.isFinishing()) return;
        try {
            AlertDialog.Builder b = new AlertDialog.Builder(a)
                    .setTitle(title)
                    .setMessage(message)
                    .setNegativeButton(I18n.t("知道了"), null);
            if (retry != null) b.setPositiveButton(I18n.t("重试"), (d, w) -> retry.run());
            b.show();
        } catch (Throwable t) {
            toast(a, message);
        }
    }

    /** 权限说明后再跳系统设置；用户拒绝时不再循环弹本应用对话框。 */
    public static void permission(Activity a, String title, String message,
                                  String positive, Runnable go) {
        if (a == null || a.isFinishing()) return;
        try {
            new AlertDialog.Builder(a)
                    .setTitle(title)
                    .setMessage(message)
                    .setNegativeButton(I18n.t("暂不"), null)
                    .setPositiveButton(positive == null ? I18n.t("去设置") : positive,
                            (d, w) -> {
                                if (go != null) go.run();
                            })
                    .show();
        } catch (Throwable t) {
            if (go != null) go.run();
        }
    }

    public static void put(Context c, String module, String key, String value) {
        try {
            sp(c).edit().putString(module + "." + key, value).apply();
        } catch (Throwable ignored) {}
    }

    public static String get(Context c, String module, String key, String def) {
        try {
            return sp(c).getString(module + "." + key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void remove(Context c, String module, String key) {
        try {
            sp(c).edit().remove(module + "." + key).apply();
        } catch (Throwable ignored) {}
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** 统一浅色/深色下的分隔线颜色。 */
    public static int lineColor(Context c) {
        return Tools.isDark(c) ? 0x22FFFFFF : 0x14000000;
    }

    /** 统一卡片描边颜色。 */
    public static int cardStroke(Context c) {
        return Tools.isDark(c) ? 0xFF2A3040 : 0xFFE4E8EE;
    }

    /** 统一主按钮底色，避免各页写死 Color.rgb。 */
    public static int primary(Context c) {
        return Tools.accentColor(c);
    }

    /** 小屏/大字体下给文本容器留出可读行距。 */
    public static void readable(TextView t) {
        if (t == null) return;
        try {
            t.setLineSpacing(t.getLineSpacingExtra(), 1.08f);
            t.setIncludeFontPadding(true);
        } catch (Throwable ignored) {}
    }
}
