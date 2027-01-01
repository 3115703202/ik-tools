package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.ProxyInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.net.Socket;

/**
 * 网络抓包 · 整机流量（5.6.102 新增）
 *
 * 做法：起一个 VpnService，但**不劫持数据包**——只把系统 HTTP 代理指到本地 NetProxy
 * （{@code setHttpProxy}），路由只加一条不用的 /32 私有网段，保证 VPN 处于已建立状态而真实流量照走原网卡。
 * 于是：所有遵循系统代理的 App 的 HTTP 请求都会进入 NetProxy；HTTPS 走 CONNECT，能拿到 SNI/域名/字节数。
 *
 * 和「广告拦截」的 VPN 互斥（同一时刻系统只允许一个 VPN），开关一处会自动停另一处。
 * Android 7+ 第三方 App 默认不信任用户 CA，所以 HTTPS 正文解不了——这里直说，不做假功能。
 */
public class NetCaptureVpnService extends VpnService {

    private static final String TAG = "NetCapVpn";

    public static final String ACTION_START = "com.roomarchive.server.NETCAP_VPN_START";
    public static final String ACTION_STOP = "com.roomarchive.server.NETCAP_VPN_STOP";

    private static final String CHANNEL = "ik_netcap_vpn";
    private static final int NOTIF_ID = 2002;

    /** 本地代理端口（避开 HttpProxy 的 18081） */
    public static final int PORT = 18100;

    private static NetCaptureVpnService INST;
    private static volatile boolean running = false;
    private ParcelFileDescriptor tun;

    public static boolean isRunning() {
        return running;
    }

    /** 出站 socket 必须保护，否则又被 VPN 抓回来形成回环 */
    public static boolean protectSocket(Socket s) {
        NetCaptureVpnService svc = INST;
        if (svc == null || s == null) return false;
        try {
            return svc.protect(s);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 打开整机抓包（调用前必须已经拿到 VpnService.prepare 的授权） */
    public static void start(Context c) {
        try {
            c.getSharedPreferences(NetCapture.PREF, Context.MODE_PRIVATE).edit()
                    .putBoolean(NetCapture.K_VPN, true).apply();
            c.startService(new Intent(c, NetCaptureVpnService.class).setAction(ACTION_START));
        } catch (Throwable t) {
            Log.w(TAG, "start 失败: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.getSharedPreferences(NetCapture.PREF, Context.MODE_PRIVATE).edit()
                    .putBoolean(NetCapture.K_VPN, false).apply();
            c.startService(new Intent(c, NetCaptureVpnService.class).setAction(ACTION_STOP));
        } catch (Throwable t) {
            Log.w(TAG, "stop 失败: " + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            shutdown();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) {
            pushNotif(I18n.t("整机抓包运行中 · 端口 ") + PORT);
            return START_STICKY;
        }
        try {
            startForeground(NOTIF_ID, buildNotification(I18n.t("整机抓包正在启动…")));
        } catch (Throwable t) {
            Log.w(TAG, "startForeground 失败: " + t);
        }
        try {
            INST = this;
            // 先停掉广告拦截的 VPN（系统同时只允许一个）
            // 广告拦截那边的开关状态存自己的 prefs，直接置 false，界面下次进来不会误显示"开着"
            try {
                getSharedPreferences("ik_adblock", Context.MODE_PRIVATE).edit().putBoolean("vpn_on", false).apply();
            } catch (Throwable ignored) {}
            try { startService(new Intent(this, AdBlockVpnService.class).setAction(AdBlockVpnService.ACTION_STOP)); } catch (Throwable ignored) {}

            if (!NetProxy.get().start(this, PORT)) {
                pushNotif(I18n.t("本地代理启动失败（端口 ") + PORT + I18n.t(" 被占用）"));
                shutdown();
                stopSelf();
                return START_NOT_STICKY;
            }
            tun = establish();
            running = true;
            pushNotif(I18n.t("整机抓包运行中 · 端口 ") + PORT);
            P0.action("netcap", "vpn-start", "port=" + PORT);
        } catch (Throwable t) {
            Log.w(TAG, "启动失败: " + t);
            P0.fail("netcap", "vpn-start", t);
            pushNotif(I18n.t("整机抓包启动失败：") + P0.errorText(t));
            shutdown();
            stopSelf();
        }
        return START_STICKY;
    }

    private ParcelFileDescriptor establish() throws Exception {
        Builder b = new Builder();
        b.setSession(I18n.t("IK 网络抓包"))
                .setMtu(1500)
                // 一个不用的私有 /32：只为让 VPN 处于"已建立"，不接管任何真实流量
                .addAddress("10.126.126.1", 32)
                .addRoute("10.126.126.1", 32);
        if (Build.VERSION.SDK_INT >= 29) {
            b.setMetered(false);
        }
        // 关键：把系统的 HTTP 代理指到本地代理
        try {
            b.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", PORT));
        } catch (Throwable t) {
            Log.w(TAG, "setHttpProxy 不可用: " + t);
        }
        // 不让本 App 自己走 VPN，避免代理请求被自己抓一遍
        try { b.addDisallowedApplication(getPackageName()); } catch (Throwable ignored) {}
        ParcelFileDescriptor pfd = b.establish();
        if (pfd == null) throw new Exception(I18n.t("establish() 返回 null"));
        return pfd;
    }

    private void shutdown() {
        running = false;
        try { NetProxy.get().stop(); } catch (Throwable ignored) {}
        try { if (tun != null) tun.close(); } catch (Throwable ignored) {}
        tun = null;
        try { getSharedPreferences(NetCapture.PREF, Context.MODE_PRIVATE).edit()
                .putBoolean(NetCapture.K_VPN, false).apply(); } catch (Throwable ignored) {}
        try { stopForeground(true); } catch (Throwable ignored) {}
        P0.action("netcap", "vpn-stop", "已停止");
    }

    @Override
    public void onDestroy() {
        shutdown();
        if (INST == this) INST = null;
        super.onDestroy();
    }

    @Override
    public void onRevoke() {
        shutdown();
        stopSelf();
        super.onRevoke();
    }

    private void pushNotif(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("IK 网络抓包"), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            try { nm.createNotificationChannel(ch); } catch (Throwable ignored) {}
        }
        Intent open = new Intent(this, NetCaptureActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        Intent stop = new Intent(this, NetCaptureVpnService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 1, stop,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(I18n.t("IK 网络抓包"))
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(null, I18n.t("停止"), ps).build());
        return b.build();
    }
}
