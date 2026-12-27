package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.StatFs;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 下载中心引擎：队列（并发 2）、断点续传、暂停/取消、镜像重试、
 * 前台通知、灵动岛进度、空间/网络前置检查。
 */
public class DownloadCenter {

    public static final String PREF = "ik_download";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final List<Task> TASKS = new ArrayList<>();
    private static final AtomicInteger SEQ = new AtomicInteger(1);
    private static Listener listener;
    static volatile int limitKbps = 0;   // 0 = 不限速
    private static Context app;

    public interface Listener {
        void onChanged(Task t);
    }

    public static class Task {
        public final int id;
        public String name;
        public String[] urls;
        public File dest;
        public long done, total;
        public int pct;
        public double speed;
        public String status = I18n.t("排队中");
        public boolean paused, canceled, finished;
        public String error;
        public String md5;
        public long startAt;

        Task(String name, File dest, String[] urls) {
            this.id = SEQ.getAndIncrement();
            this.name = name;
            this.dest = dest;
            this.urls = urls;
        }

        public String display() {
            if (finished) return name + I18n.t(" · 已完成") + (md5 != null ? " · MD5 " + md5 : "");
            if (error != null) return name + I18n.t(" · 失败：") + error;
            if (paused) return name + I18n.t(" · 已暂停 ") + pct + "%";
            String size = total > 0
                    ? String.format(Locale.US, "%.1f/%.1f MB", done / 1e6, total / 1e6)
                    : String.format(Locale.US, "%.1f MB", done / 1e6);
            return name + " · " + status + " " + pct + "% · " + size
                    + (speed > 0 ? String.format(Locale.US, " · %.1f MB/s", speed) : "");
        }
    }

    public static void init(Context c) {
        if (app == null) app = c.getApplicationContext();
        if (app != null) {
            limitKbps = app.getSharedPreferences("ik_dl", Context.MODE_PRIVATE)
                    .getInt("limit_kbps", 0);
            BandwidthLimiter.setKbps(limitKbps);
        }
    }

    public static void setLimitKbps(Context c, int kbps) {
        limitKbps = Math.max(0, kbps);
        BandwidthLimiter.setKbps(limitKbps);
        c.getSharedPreferences("ik_dl", Context.MODE_PRIVATE).edit()
                .putInt("limit_kbps", limitKbps).apply();
    }

    public static void bind(Listener l) { listener = l; }

    public static List<Task> tasks() { return TASKS; }

    private static void notifyChanged(Task t) {
        if (listener != null) {
            try { listener.onChanged(t); } catch (Throwable ignored) {}
        }
        // 前台服务跟着任务状态走：有任务就保活，全部结束自动退场
        if (app != null) DownloadService.sync(app);
    }

    /** 入队；同名任务未完成时直接返回旧任务，避免重复下载 */
    public static Task enqueue(Context c, String name, File dest, String... urls) {
        init(c);
        for (Task t : TASKS) {
            if (!t.finished && t.error == null && t.dest.equals(dest)) return t;
        }
        Task t = new Task(name, dest, urls);
        TASKS.add(t);
        startNotification(c, t);
        DownloadService.start(c);
        POOL.execute(() -> run(c, t));
        return t;
    }

    public static void pause(Task t) {
        if (t.finished) return;
        t.paused = !t.paused;
        if (!t.paused) {
            POOL.execute(() -> run(app, t));
        }
        notifyChanged(t);
    }

    public static void cancel(Task t) {
        t.canceled = true;
        t.paused = false;
        t.status = I18n.t("已取消");
        notifyChanged(t);
    }

    public static void clearFinished() {
        for (int i = TASKS.size() - 1; i >= 0; i--) {
            Task t = TASKS.get(i);
            if (t.finished || t.error != null || t.canceled) TASKS.remove(i);
        }
    }

    static boolean wifiOnly(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("wifi_only", false);
    }

    static boolean isWifi(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable t) { return true; }
    }

    private static void run(Context c, Task t) {
        if (t.finished || t.canceled) return;
        if (t.paused) return;
        Context ctx = c.getApplicationContext();
        t.status = I18n.t("连接中");
        t.error = null;
        notifyChanged(t);
        t.startAt = System.currentTimeMillis();
        if (wifiOnly(ctx) && !isWifi(ctx)) {
            fail(ctx, t, I18n.t("已开启仅 Wi-Fi 下载"));
            return;
        }
        File dir = t.dest.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        File part = new File(t.dest.getAbsolutePath() + ".part");

        for (int attempt = 0; attempt < 3 && t.error == null && !t.canceled; attempt++) {
            for (String u : t.urls) {
                if (t.canceled) return;
                try {
                    download(ctx, t, u, part);
                    if (t.canceled) return;
                    if (part.length() < 1024) throw new Exception(I18n.t("文件内容为空"));
                    if (!looksValid(part, t.dest.getName())) throw new Exception(I18n.t("文件校验失败"));
                    if (t.dest.exists()) t.dest.delete();
                    if (!part.renameTo(t.dest)) throw new Exception(I18n.t("文件写入失败"));
                    finish(ctx, t);
                    return;
                } catch (PauseRequest e) {
                    t.status = I18n.t("已暂停");
                    notifyChanged(t);
                    return;
                } catch (Throwable e) {
                    t.error = brief(e);
                    t.status = I18n.t("换源重试");
                    notifyChanged(t);
                }
            }
        }
        if (!t.canceled && t.error != null) fail(ctx, t, t.error);
    }

    private static void download(Context c, Task t, String urlStr, File part) throws Exception {
        long have = part.exists() ? part.length() : 0;
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "IKToolbox/5.5.3");
        if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-");
        int code = conn.getResponseCode();
        if (code != 200 && code != 206) throw new Exception("HTTP " + code);
        if (code == 200 && have > 0) {
            have = 0;
            if (part.exists() && !part.delete()) throw new Exception(I18n.t("无法清理旧分片"));
        }
        long len = conn.getContentLengthLong();
        t.total = len > 0 ? len + have : 0;
        t.done = have;
        t.status = I18n.t("下载中");
        long lastPost = 0, lastGot = have, lastTime = System.currentTimeMillis();
        try (InputStream in = conn.getInputStream();
             RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
            raf.seek(have);
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) {
                if (t.canceled) return;
                if (t.paused) throw new PauseRequest();
                raf.write(buf, 0, r);
                int lim = limitKbps;
                if (lim > 0) {
                    long need = (long) (r * 1000L / (lim * 1024.0));
                    if (need > 0) {
                        try { Thread.sleep(need); } catch (InterruptedException ignored) {}
                    }
                }
                t.done += r;
                long now = System.currentTimeMillis();
                if (now - lastPost > 300) {
                    t.pct = t.total > 0 ? (int) (t.done * 100 / t.total) : 0;
                    t.speed = (t.done - lastGot) / 1e6 / Math.max(0.3, (now - lastTime) / 1000.0);
                    lastGot = t.done; lastTime = now; lastPost = now;
                    notifyChanged(t);
                    postNotification(c, t);
                    island(c, t.pct, t.name);
                }
            }
        } finally {
            conn.disconnect();
        }
        if (t.total > 0 && part.length() < t.total * 0.99) throw new Exception(I18n.t("传输中断"));
    }

    static class PauseRequest extends Exception {}

    private static String brief(Throwable e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        if (m.contains("Unable to resolve host") || m.contains("UnknownHost")) return I18n.t("无法解析下载域名");
        if (e instanceof java.net.SocketTimeoutException) return I18n.t("网络超时");
        if (m.contains("ENOSPC") || m.contains("No space")) return "存储空间不足";
        return m.length() > 60 ? m.substring(0, 60) : m;
    }

    private static boolean looksValid(File f, String name) {
        try {
            if (f.length() < 1024) return false;
            if (name.endsWith(".apk") || name.endsWith(".zip")) {
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    return in.read() == 'P' && in.read() == 'K';
                }
            }
            if (name.endsWith(".gguf")) return f.length() > 50_000_000L;
            return true;
        } catch (Throwable t) { return true; }
    }

    private static void finish(Context c, Task t) {
        t.finished = true;
        final File ff = t.dest;
        new Thread(() -> {
            try (java.io.FileInputStream in = new java.io.FileInputStream(ff)) {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                StringBuilder hex = new StringBuilder();
                for (byte b : md.digest()) hex.append(String.format("%02x", b));
                t.md5 = hex.toString();
                notifyChanged(t);
            } catch (Throwable ignored) {
            }
        }, "md5").start();
        t.pct = 100;
        t.status = I18n.t("已完成");
        notifyChanged(t);
        // 5.5.151 下载即查：落地的是 APK 就当场按权限组合打分，可疑才提示（不拦、不删）
        try {
            String lower = t.name == null ? "" : t.name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".apk") && ff != null && ff.exists()) {
                final Context app = c.getApplicationContext();
                final File apk = ff;
                new Thread(() -> {
                    try {
                        AppRiskScanner.Item it = AppRiskScanner.scanApk(app, apk);
                        DiagLog.mark(I18n.t("下载即查"), it.level(), apk.getName() + " score=" + it.score);
                        if (it.score >= AppRiskScanner.MID) {
                            AppRiskScanner.saveLast(app, AppRiskScanner.report(it));
                            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                                try {
                                    Toast.makeText(app, I18n.t("这个 APK 权限组合有点可疑：") + it.score
                                                    + I18n.t(" 分（") + it.level() + I18n.t("风险），装之前先去安全中心看理由"),
                                            Toast.LENGTH_LONG).show();
                                } catch (Throwable ignored) {
                                }
                            });
                        }
                    } catch (Throwable ignored) {
                    }
                }, "apk-risk").start();
            }
        } catch (Throwable ignored) {
        }
        cancelNotification(c);
        island(c, -1, null);
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String line = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date())
                + "  " + t.name + "  " + (t.dest.length() / 1024 / 1024) + "MB";
        String all = sp.getString("history", "");
        StringBuilder sb = new StringBuilder(line);
        int n = 0;
        for (String s : all.split("\n")) {
            if (s.trim().isEmpty()) continue;
            if (++n > 20) break;
            sb.append('\n').append(s);
        }
        sp.edit().putString("history", sb.toString()).apply();
        try {
        } catch (Throwable ignored) {}
    }

    private static void fail(Context c, Task t, String msg) {
        t.error = msg;
        t.status = I18n.t("失败");
        notifyChanged(t);
        cancelNotification(c);
        island(c, -1, null);
        try { Toast.makeText(c, I18n.t("下载失败：") + msg, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
    }

    // ===================== 通知 =====================

    private static void startNotification(Context c, Task t) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("ik_download", I18n.t("下载"), NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, "ik_download") : new Notification.Builder(c);
            Intent i = new Intent(c, DownloadActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, 1, i,
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(I18n.t("IK 下载中心"))
                    .setContentText(t.name)
                    .setProgress(100, 0, true)
                    .setContentIntent(pi)
                    .setOngoing(true);
            nm.notify(0xDD01, b.build());
        } catch (Throwable ignored) {}
    }

    private static void postNotification(Context c, Task t) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, "ik_download") : new Notification.Builder(c);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(t.name)
                    .setContentText(t.pct + "%" + (t.speed > 0 ? String.format(Locale.US, " · %.1f MB/s", t.speed) : ""))
                    .setProgress(100, t.pct, false)
                    .setOngoing(true);
            nm.notify(0xDD01, b.build());
        } catch (Throwable ignored) {}
    }

    private static void cancelNotification(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(0xDD01);
        } catch (Throwable ignored) {}
    }

    private static void island(Context c, int pct, String name) {
        try {
            Intent i = new Intent("com.roomarchive.server.ISLAND_PROGRESS").setPackage(c.getPackageName());
            i.putExtra("pct", pct);
            i.putExtra("name", name);
            c.sendBroadcast(i);
        } catch (Throwable ignored) {}
    }
}
