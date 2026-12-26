package com.roomarchive.server;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 接收箱 + 安装包实时识别。
 *
 * 5.5.186：手机控手机把对方文件拉回本机后，以前只弹一句「已存到 xxx」，用户还得自己
 * 去文件管理器里找、再点安装。现在文件一落盘就先判它是不是 APK：
 *   · 后缀 .apk / .apks 里挑最大的 base.apk 不算，只认真正的单包；
 *   · 光看后缀不够（有人把 zip 改名成 apk），再验 ZIP 魔数 PK\3\4 和包内 AndroidManifest；
 *   · 确认是安装包就读出应用名/包名/版本，直接给「装到本机」。
 *
 * 这里是「落盘即判 + 打开接收箱时再扫一遍」，不挂后台常驻监听：
 * 常驻 FileObserver 在部分 ROM 上会被冻结，而且用户没在用时弹安装框很烦。
 */
public final class ApkWatch {

    /** 手机控手机拉回文件都落这个目录。 */
    public static final String INBOX = "remote";

    private ApkWatch() {}

    public static File inbox(Context c) {
        File d = c.getExternalFilesDir(INBOX);
        if (d == null) d = new File(c.getFilesDir(), INBOX);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 真 APK 判定：后缀 + 大小下限 + ZIP 魔数 + 能读出包信息。 */
    public static boolean isApk(File f) {
        if (f == null || !f.isFile()) return false;
        String n = f.getName().toLowerCase(java.util.Locale.US);
        if (!n.endsWith(".apk")) return false;
        if (f.length() < 1024) return false;
        byte[] head = new byte[4];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            if (in.read(head) != 4) return false;
        } catch (Throwable t) {
            return false;
        }
        // 本地文件头 PK\x03\x04；空包/损坏包 PK\x05\x06
        boolean zip = head[0] == 'P' && head[1] == 'K'
                && ((head[2] == 3 && head[3] == 4) || (head[2] == 5 && head[3] == 6));
        if (!zip) return false;
        return archiveInfo(f) != null;
    }

    /** 读包信息；不是合法 APK 时返回 null。 */
    public static PackageInfo archiveInfo(File f) {
        try {
            PackageManager pm = App.get().getPackageManager();
            return pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String appLabel(File f) {
        try {
            PackageManager pm = App.get().getPackageManager();
            PackageInfo pi = archiveInfo(f);
            if (pi == null) return f.getName();
            pi.applicationInfo.sourceDir = f.getAbsolutePath();
            pi.applicationInfo.publicSourceDir = f.getAbsolutePath();
            CharSequence cs = pi.applicationInfo.loadLabel(pm);
            String label = cs == null ? "" : cs.toString().trim();
            return label.isEmpty() ? f.getName() : label;
        } catch (Throwable t) {
            return f.getName();
        }
    }

    public static Drawable icon(File f) {
        try {
            PackageManager pm = App.get().getPackageManager();
            PackageInfo pi = archiveInfo(f);
            if (pi == null) return null;
            pi.applicationInfo.sourceDir = f.getAbsolutePath();
            pi.applicationInfo.publicSourceDir = f.getAbsolutePath();
            return pi.applicationInfo.loadIcon(pm);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 「抖音 30.5.0 · 132.4 MB · 未安装 / 已装 29.1.0」这样一行。 */
    public static String describe(File f) {
        PackageInfo pi = archiveInfo(f);
        StringBuilder sb = new StringBuilder();
        sb.append(appLabel(f));
        if (pi != null) {
            sb.append(' ').append(pi.versionName == null ? "?" : pi.versionName);
            sb.append(" · ").append(RemoteFiles.human(f.length()));
            try {
                PackageInfo cur = App.get().getPackageManager().getPackageInfo(pi.packageName, 0);
                sb.append(cur.versionCode >= pi.versionCode ? I18n.t(" · 已装 ") : I18n.t(" · 已装 "));
                sb.append(cur.versionName == null ? I18n.t("旧版") : cur.versionName);
                if (cur.versionCode < pi.versionCode) sb.append(I18n.t("（可升级）"));
            } catch (Throwable notInstalled) {
                sb.append(I18n.t(" · 未安装"));
            }
            sb.append('\n').append(pi.packageName);
        }
        return sb.toString();
    }

    /** 装到本机：走系统安装器；没给「安装未知应用」权限就先带用户去开。 */
    public static void install(Context c, File f) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(c, I18n.t("先给 IK 工具箱开「安装未知应用」权限，开完再点一次安装"), Toast.LENGTH_LONG).show();
                Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + c.getPackageName()));
                s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(s);
                return;
            }
        } catch (Throwable ignored) {}
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(IkFileProvider.uriFor(c, f), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(c, I18n.t("拉不起系统安装器：") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 文件刚落盘时调一次：是安装包就问一句装不装，不是就什么都不做。
     * 由调用方保证在主线程调用（或自己 post 回来）。
     */
    public static void offer(final Activity a, final File f) {
        if (a == null || a.isFinishing()) return;
        if (!isApk(f)) return;
        String title = I18n.t("发现安装包：") + appLabel(f);
        String msg = describe(f) + I18n.t("\n\n路径：") + f.getAbsolutePath()
                + I18n.t("\n\n要现在装到本机吗？装完这个文件仍留在接收箱里。");
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(I18n.t("装到本机"), (d, w) -> install(a, f))
                .setNeutralButton(I18n.t("打开接收箱"), (d, w) -> {
                    Intent it = new Intent(a, RemoteInboxActivity.class);
                    a.startActivity(it);
                })
                .setNegativeButton(I18n.t("先放着"), null)
                .show();
    }

    /** 接收箱里的安装包，新的在前。 */
    public static List<File> listApks(Context c) {
        List<File> out = new ArrayList<>();
        try {
            File[] fs = inbox(c).listFiles();
            if (fs == null) return out;
            for (File f : fs) if (isApk(f)) out.add(f);
            out.sort(new Comparator<File>() {
                @Override public int compare(File x, File y) {
                    return Long.compare(y.lastModified(), x.lastModified());
                }
            });
        } catch (Throwable ignored) {}
        return out;
    }

    /** 接收箱全部文件（不限 apk），新的在前。 */
    public static List<File> listAll(Context c) {
        List<File> out = new ArrayList<>();
        try {
            File[] fs = inbox(c).listFiles();
            if (fs == null) return out;
            out.addAll(Arrays.asList(fs));
            out.sort(new Comparator<File>() {
                @Override public int compare(File x, File y) {
                    return Long.compare(y.lastModified(), x.lastModified());
                }
            });
        } catch (Throwable ignored) {}
        return out;
    }

    /** 给工具页/设备页用的小徽标文案；没有安装包时返回空串。 */
    public static String badge(Context c) {
        int n = listApks(c).size();
        return n <= 0 ? "" : I18n.t("接收箱里 ") + n + I18n.t(" 个安装包");
    }
}
