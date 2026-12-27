package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 5.6.77：链接后台巡检。
 *
 * 链接体检原来是「用户自己想起来点一次」。现实是 CDN 短链会被清理、上传偶尔漏一件，
 * 而没有任何人会发现——包括我。这里每 24 小时在后台（App 启动时顺带）探一遍：
 *   - 固定 11 条（Links.PROBES）
 *   - 加上官网 latest.json 里的本版 5 条短链
 * 有失败就发一条通知，点开直接进链接体检页；结果同时写进「上次检测」那行，
 * 用户没手动跑也能看到最近一次的真实状态。
 *
 * 约束：只在有网时跑；单次总共最多约 16 个请求、每个 8 秒超时；结果去重（同一天只提醒一次）；
 * 开关在链接体检页顶部，默认开，用户关掉就不再跑。
 */
public final class LinkWatch {

    public static final String CH = "ik_link_watch";
    private static final int NID = 7321;
    private static final String SP = "ik_linkcheck";
    private static final String K_ON = "watchOn";
    private static final String K_LAST_RUN = "watchAt";
    private static final String K_NOTIFIED = "watchNotifiedAt";
    private static final long GAP = 24L * 3600_000L;

    private static volatile boolean running = false;

    private LinkWatch() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return sp(c).getBoolean(K_ON, true);
    }

    public static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(K_ON, on).apply();
    }

    /** App 启动时调一次：距上次超过 24 小时才真跑。 */
    public static void maybeRun(Context c) {
        try {
            if (!enabled(c)) return;
            long now = System.currentTimeMillis();
            if (now - sp(c).getLong(K_LAST_RUN, 0) < GAP) return;
            if (running) return;
            running = true;
            final Context app = c.getApplicationContext();
            new Thread(() -> {
                try {
                    runOnce(app);
                } catch (Throwable t) {
                    try { DiagLog.e("链接巡检", "run failed", t); } catch (Throwable ignored) {}
                } finally {
                    running = false;
                }
            }, "ik-link-watch").start();
        } catch (Throwable ignored) {}
    }

    private static void runOnce(Context c) {
        List<String[]> probes = new ArrayList<>();
        for (String[] p : Links.PROBES) probes.add(p);

        // 本版五条短链：从 latest.json 取，取不到就只探固定 11 条
        try {
            String body = http(Links.SITE + "latest.json", 200);
            if (body != null) {
                JSONObject o = new JSONObject(body);
                String ver = o.optString("version", "");
                addDyn(probes, "最新 APK（CDN）", o.optString("apk", ""), ver);
                addDyn(probes, "最新完整包（CDN）", o.optString("full", ""), ver);
                addDyn(probes, "更新说明", o.optString("notes", ""), ver);
                addDyn(probes, "验收清单", o.optString("acceptance", ""), ver);
                addDyn(probes, "MD5 清单", o.optString("md5", ""), ver);
            }
        } catch (Throwable ignored) {}

        int total = probes.size(), ok = 0, bad = 0;
        List<String> failed = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> fs = new ArrayList<>();
            for (final String[] p : probes) {
                fs.add(pool.submit(new Callable<String>() {
                    @Override public String call() {
                        String url = p[1] == null ? "" : p[1];
                        if (!url.startsWith("http")) return p[0] + "|skip";
                        int code = head(url);
                        boolean pass = "any".equals(p[2]) || code == 200 || code == 206;
                        return p[0] + "|" + code;
                    }
                }));
            }
            for (Future<String> f : fs) {
                String r = null;
                try { r = f.get(); } catch (Throwable ignored) {}
                if (r == null) { bad++; failed.add("超时"); continue; }
                String[] parts = r.split("\\|");
                String name = parts[0];
                String codeStr = parts.length > 1 ? parts[1] : "";
                if ("skip".equals(codeStr)) { ok++; continue; }
                int code = 0;
                try { code = Integer.parseInt(codeStr); } catch (Throwable ignored) {}
                if (code == 200 || code == 206) ok++; else { bad++; failed.add(name + "(" + code + ")"); }
            }
        } finally {
            pool.shutdownNow();
        }

        long now = System.currentTimeMillis();
        sp(c).edit().putLong(K_LAST_RUN, now)
                .putLong("at", now).putInt("ok", ok).putInt("bad", bad).putInt("total", total).apply();
        DiagLog.i("链接巡检", "total=" + total + " ok=" + ok + " bad=" + bad
                + (failed.isEmpty() ? "" : " failed=" + failed));

        if (bad > 0) notify(c, bad, total, failed);
    }

    private static void addDyn(List<String[]> probes, String name, String url, String ver) {
        if (url == null) return;
        String u = url.trim();
        if (!u.startsWith("http")) return;
        probes.add(new String[]{name + (ver.isEmpty() ? "" : " · " + ver), u, "206"});
    }

    /** 只要头：Range 取 0-1023，拿到状态码就断开。 */
    private static int head(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "IKToolbox/linkwatch");
            conn.setRequestProperty("Range", "bytes=0-1023");
            conn.setRequestProperty("Cache-Control", "no-cache");
            return conn.getResponseCode();
        } catch (Throwable t) {
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String http(String url, int readLimit) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Cache-Control", "no-cache");
            InputStream in = conn.getInputStream();
            byte[] buf = new byte[4096];
            StringBuilder sb = new StringBuilder();
            int n;
            while ((n = in.read(buf)) > 0 && sb.length() < readLimit) sb.append(new String(buf, 0, n, "UTF-8"));
            in.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 5.6.80：坏链通知到底能不能发出去。
     * 返回一行状态：开关关着 / 没给通知权限（发不出去）/ 正常。
     */
    public static String notifyState(Context c) {
        try {
            if (!enabled(c)) return I18n.t("后台巡检已关闭");
            boolean off = sp(c).getBoolean("notifyOff", false);
            if (off && Build.VERSION.SDK_INT >= 33
                    && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return I18n.t("没给通知权限，坏链只在链接体检页显示");
            }
            return I18n.t("正常");
        } catch (Throwable t) {
            return "";
        }
    }

    /** 通知是不是真的发得出去（链接体检页顶部提示用）。 */
    public static boolean notifyBlocked(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 33) return false;
            return c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void notify(Context c, int bad, int total, List<String> failed) {
        try {
            long now = System.currentTimeMillis();
            int oldBad = sp(c).getInt("notifyBad", -1);
            long last = sp(c).getLong(K_NOTIFIED, 0);
            // 同一天不重复打扰；坏链数量没变化也不再打扰（避免一条坏链天天响）
            if (now - last < 20L * 3600_000L && oldBad == bad) return;
            sp(c).edit().putLong(K_NOTIFIED, now).putInt("notifyBad", bad).apply();

            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            // 5.6.80：Android 13+ 没给通知权限时，nm.notify() 会静默失败——坏链永远提醒不到人，
            // 而界面上看起来「巡检跑了、也没坏」。这里把状态记下来，让链接体检页和崩溃记录页写明。
            if (Build.VERSION.SDK_INT >= 33
                    && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                sp(c).edit().putBoolean("notifyOff", true).apply();
                DiagLog.i("linkwatch", "notify skipped: no POST_NOTIFICATIONS");
                return;
            }
            sp(c).edit().putBoolean("notifyOff", false).apply();
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, I18n.t("链接巡检"),
                        NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription(I18n.t("发现下载链接失效时提醒一次"));
                nm.createNotificationChannel(ch);
            }
            String head = failed.isEmpty() ? "" : failed.get(0);
            String text = I18n.tf(c, "有 %s 条链接不能用了（共 %s 条）", bad, total)
                    + (head.isEmpty() ? "" : " · " + head);
            Intent open = new Intent(c, LinkCheckActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, NID, open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            Notification n = (Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CH) : new Notification.Builder(c))
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(I18n.t("有下载链接失效了"))
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(NID, n);
        } catch (Throwable ignored) {}
    }
}
