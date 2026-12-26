package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 下载结果通知（v5.5.138）：切到后台也能知道"下完了没有、多快、多大"。
 *
 * <p>只在下完/下挂/被自动暂停时发一条，不刷屏；下载中心正显示时不发，避免自己看自己。</p>
 */
public final class DownloadNotifier {

    private static final String CH = "dl_result";
    private static final int ID_DONE = 8801;
    private static final int ID_FAIL = 8802;
    private static final int ID_PAUSE = 8803;

    private DownloadNotifier() {}

    public static void done(Context c, String name, long size, long costMs, double mbps) {
        if (!shouldPost(c)) return;
        StringBuilder sb = new StringBuilder();
        if (size > 0) sb.append(fmt(size));
        if (costMs > 0) sb.append(" · ").append(Math.max(1, costMs / 1000)).append(I18n.t(" 秒"));
        if (mbps > 0) sb.append(I18n.t(" · 平均 ")).append(String.format(java.util.Locale.US, "%.1f", mbps)).append(" MB/s");
        post(c, ID_DONE, I18n.t("下载完成 · ") + brief(name), sb.length() == 0 ? I18n.t("点开下载中心看看") : sb.toString());
    }

    public static void failed(Context c, String name, String reason) {
        if (!shouldPost(c)) return;
        post(c, ID_FAIL, I18n.t("下载失败 · ") + brief(name),
                (reason == null || reason.isEmpty() ? I18n.t("原因没取到") : reason) + I18n.t("（点开看详情）"));
    }

    public static void meteredPaused(Context c, String name) {
        if (!shouldPost(c)) return;
        post(c, ID_PAUSE, I18n.t("已自动暂停 · ") + brief(name),
                I18n.t("Wi-Fi 断了切到移动数据，先停住不烧流量；连回 Wi-Fi 或点继续可以接着下"));
    }

    private static boolean shouldPost(Context c) {
        if (c == null) return false;
        if (DownloadActivity.VISIBLE) return false;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void post(Context c, int id, String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, I18n.t("下载结果"), NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription(I18n.t("下载完成、失败或因为切到移动数据被自动暂停时提醒"));
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(c, DownloadActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(c, id, i, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CH) : new Notification.Builder(c);
            b.setSmallIcon(icon(c))
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(id, b.build());
        } catch (Throwable ignored) {}
    }

    private static int icon(Context c) {
        try {
            int i = c.getApplicationInfo().icon;
            if (i != 0) return i;
        } catch (Throwable ignored) {}
        return android.R.drawable.stat_sys_download_done;
    }

    private static String brief(String name) {
        if (name == null || name.isEmpty()) return I18n.t("文件");
        return name.length() > 24 ? name.substring(0, 21) + "…" : name;
    }

    private static String fmt(long size) {
        if (size >= 1024L * 1024L * 1024L)
            return String.format(java.util.Locale.US, "%.2f GB", size / 1073741824.0);
        return String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0);
    }
}
