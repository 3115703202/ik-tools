package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 全局广告拦截：本地 VPN + DNS 过滤。
 *
 * 不是把全部流量劫持进 VPN，而是只把 DNS 查询（10.111.0.2 / fd00:1:fd00:1::2）
 * 收进 tun，命中 AdBlock 的 4 套域名规则就回 NXDOMAIN；没命中的查询原样转发到
 * 当前物理网络的 DNS。普通上网、视频、下载都不经过这里，所以不额外耗电/降速。
 *
 * 因为只有 DNS 层，能拦掉“独立广告域名”的请求；同域广告、HTTPS 路径级广告
 * 和 App 自带的首方广告拦不了。要拦这些必须做 HTTPS MITM 证书，代价和风险都更大。
 */
public class AdBlockVpnService extends VpnService {

    private static final String TAG = "IKAdBlockVpn";

    public static final String ACTION_START = "com.roomarchive.server.ADBLOCK_VPN_START";
    public static final String ACTION_STOP = "com.roomarchive.server.ADBLOCK_VPN_STOP";

    private static final String CHANNEL = "ik_adblock_vpn";
    private static final int NOTIF_ID = 2001;
    private static final String PREF = "ik_adblock";
    private static final String KEY_ON = "vpn_on";

    private static final String DNS4 = "10.111.0.2";
    private static final String DNS6 = "fd00:1:fd00:1::2";
    private static final String ROUTE6 = "fd00:1:fd00:1::";

    private static volatile boolean sRunning = false;
    private static volatile String sLastError = "";

    private volatile boolean stopping = false;
    private ParcelFileDescriptor tun;
    private FileInputStream tunIn;
    private FileOutputStream tunOut;
    private Thread worker;
    private final AtomicInteger ipId = new AtomicInteger(1);

    private final List<InetAddress> upstreamDns = new ArrayList<>();

    private final ThreadPoolExecutor dnsPool = new ThreadPoolExecutor(
            4, 6, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(256),
            new ThreadPoolExecutor.DiscardPolicy());

    public static boolean isRunning() {
        return sRunning;
    }

    public static String lastError() {
        return sLastError;
    }

    public static void start(Context c) {
        sLastError = "";
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, true).apply();
            Intent i = new Intent(c, AdBlockVpnService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable t) {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, false).apply();
            sLastError = I18n.t("启动失败：") + t.getMessage();
        }
    }

    public static void stop(Context c) {
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, false).apply();
            c.startService(new Intent(c, AdBlockVpnService.class).setAction(ACTION_STOP));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopping = true;
            sRunning = false;
            setWanted(false);
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(NOTIF_ID, buildNotification(I18n.t("全局 DNS 拦截正在启动…")));
        if (worker == null) {
            stopping = false;
            worker = new Thread(this::runTunnel, "ik-adblock-vpn");
            worker.setDaemon(true);
            worker.start();
        }
        return START_STICKY;
    }

    private void setWanted(boolean v) {
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY_ON, v).apply();
    }

    @Override
    public void onRevoke() {
        setWanted(false);
        stopping = true;
        sRunning = false;
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopping = true;
        sRunning = false;
        setWanted(false);
        closeQuietly();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        try { dnsPool.shutdownNow(); } catch (Throwable ignored) {}
        try { AdBlock.flush(this); } catch (Throwable ignored) {}
        try { stopForeground(true); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------
    // VPN 建立
    // ------------------------------------------------------------------

    private void runTunnel() {
        try {
            collectUpstreamDns();
            ParcelFileDescriptor pfd = establishTunnel(true);
            if (pfd == null) pfd = establishTunnel(false);
            if (pfd == null) throw new Exception(I18n.t("系统未授权或 VPN 建立失败"));
            tun = pfd;
            tunIn = new FileInputStream(pfd.getFileDescriptor());
            tunOut = new FileOutputStream(pfd.getFileDescriptor());
            sRunning = true;
            sLastError = "";
            notify(I18n.t("全局 DNS 拦截运行中"));
            AdBlock.ensure(this);
            Log.i(TAG, "tunnel up, dns=" + upstreamDns);

            byte[] buf = new byte[32768];
            int packets = 0;
            while (!stopping) {
                int n = tunIn.read(buf);
                if (stopping) break;
                if (n <= 0) continue;
                final byte[] pkt = Arrays.copyOfRange(buf, 0, n);
                dispatch(pkt);
                if (++packets % 64 == 0) {
                    AdBlock.flush(this);
                    if (packets > 1000000) packets = 0;
                }
            }
        } catch (Throwable t) {
            sLastError = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            Log.w(TAG, "tunnel failed", t);
            notify(I18n.t("启动失败：") + sLastError);
            try { Thread.sleep(1200); } catch (Throwable ignored) {}
        } finally {
            sRunning = false;
            setWanted(false);
            closeQuietly();
            try { AdBlock.flush(this); } catch (Throwable ignored) {}
            try { stopSelf(); } catch (Throwable ignored) {}
        }
    }

    private ParcelFileDescriptor establishTunnel(boolean withIpv6) throws Exception {
        Builder b = new Builder();
        b.setSession(I18n.t("IK 全局广告拦截"))
                .setMtu(1500)
                .addAddress(DNS4, 24)
                .addDnsServer(DNS4)
                .addRoute("10.111.0.0", 24);
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false);

        if (withIpv6) {
            try {
                b.addAddress(DNS6, 64);
                b.addDnsServer(DNS6);
                b.addRoute(ROUTE6, 64);
            } catch (Throwable t) {
                Log.w(TAG, "ipv6 dns unsupported: " + t.getMessage());
            }
        }
        ParcelFileDescriptor pfd = b.establish();
        if (pfd == null) throw new Exception(I18n.t("establish() 返回 null"));
        return pfd;
    }

    private void collectUpstreamDns() {
        upstreamDns.clear();
        Set<String> seen = new HashSet<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null) {
                for (Network n : cm.getAllNetworks()) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                    if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                    LinkProperties lp = cm.getLinkProperties(n);
                    if (lp == null) continue;
                    for (InetAddress a : lp.getDnsServers()) {
                        if (a == null || a.isLoopbackAddress()) continue;
                        String k = a.getHostAddress();
                        if (k != null && seen.add(k)) upstreamDns.add(a);
                    }
                }
            }
        } catch (Throwable ignored) {}
        // 系统 DNS 之外再挂两个公共 DNS 兜底；切网/运营商 DNS 失效时仍能解析。
        for (String s : new String[]{"223.5.5.5", "119.29.29.29", "1.1.1.1"}) {
            try {
                if (!seen.add(s)) continue;
                upstreamDns.add(InetAddress.getByName(s));
            } catch (Throwable ignored) {}
        }
        Log.i(TAG, "upstream dns=" + upstreamDns);
    }

    // ------------------------------------------------------------------
    // 收包 / 转发
    // ------------------------------------------------------------------

    private void dispatch(byte[] p) {
        if (p == null || p.length < 28) return;
        int ver = (p[0] & 0xff) >>> 4;
        if (ver == 4) {
            int ihl = (p[0] & 0x0f) * 4;
            if (ihl < 20 || p.length < ihl + 8) return;
            if ((p[9] & 0xff) != 17) return;
            int dstPort = u16(p, ihl + 2);
            if (dstPort != 53) return;
            int udpLen = u16(p, ihl + 4);
            if (udpLen < 8 || ihl + udpLen > p.length) return;
            int clientPort = u16(p, ihl);
            byte[] src = Arrays.copyOfRange(p, 12, 16);
            byte[] dst = Arrays.copyOfRange(p, 16, 20);
            byte[] dns = Arrays.copyOfRange(p, ihl + 8, ihl + udpLen);
            submitDns(dns, false, src, dst, clientPort);
        } else if (ver == 6) {
            if (p.length < 48 || (p[6] & 0xff) != 17) return;
            int payload = u16(p, 4);
            if (payload < 8 || 40 + payload > p.length) return;
            int dstPort = u16(p, 42);
            if (dstPort != 53) return;
            int clientPort = u16(p, 40);
            byte[] src = Arrays.copyOfRange(p, 8, 24);
            byte[] dst = Arrays.copyOfRange(p, 24, 40);
            byte[] dns = Arrays.copyOfRange(p, 48, 40 + payload);
            submitDns(dns, true, src, dst, clientPort);
        }
    }

    private void submitDns(final byte[] dns, final boolean ipv6,
                           final byte[] src, final byte[] dst, final int clientPort) {
        if (dns.length < 12) return;
        dnsPool.execute(new Runnable() {
            @Override public void run() {
                try {
                    handleDns(dns, ipv6, src, dst, clientPort);
                } catch (Throwable ignored) {}
            }
        });
    }

    private void handleDns(byte[] dns, boolean ipv6, byte[] src, byte[] dst, int clientPort) {
        if ((dns[2] & 0x80) != 0) return;              // 只处理查询
        int opcode = (dns[2] >>> 3) & 0x0f;
        if (opcode != 0) return;                        // 标准查询
        if (u16(dns, 4) < 1) return;
        String host = readQName(dns, 12);
        if (host == null || host.isEmpty()) return;

        boolean block = false;
        try {
            block = AdBlock.on(this) && AdBlock.blockedHost(host);
        } catch (Throwable ignored) {}

        if (block) {
            try { AdBlock.hit(this, host, null, null); } catch (Throwable ignored) {}
            byte[] resp = nxDomain(dns);
            sendDns(resp, ipv6, src, dst, clientPort);
            return;
        }

        byte[] up = forward(dns);
        if (up != null && up.length >= 12) sendDns(up, ipv6, src, dst, clientPort);
    }

    private byte[] forward(byte[] dns) {
        for (InetAddress server : upstreamDns) {
            DatagramSocket sock = null;
            try {
                sock = new DatagramSocket();
                if (!protect(sock)) throw new Exception("protect failed");
                sock.setSoTimeout(1200);
                DatagramPacket out = new DatagramPacket(dns, dns.length, server, 53);
                sock.send(out);
                byte[] rb = new byte[4096];
                DatagramPacket in = new DatagramPacket(rb, rb.length);
                sock.receive(in);
                if (in.getLength() >= 12 && (rb[2] & 0x80) != 0) {
                    return Arrays.copyOf(rb, in.getLength());
                }
            } catch (Throwable ignored) {
            } finally {
                if (sock != null) try { sock.close(); } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private void sendDns(byte[] dns, boolean ipv6, byte[] src, byte[] dst, int clientPort) {
        if (tunOut == null || dns == null || dns.length == 0) return;
        byte[] packet = ipv6
                ? buildIpv6(src, dst, clientPort, dns)
                : buildIpv4(src, dst, clientPort, dns);
        try {
            synchronized (tunOut) {
                tunOut.write(packet);
                tunOut.flush();
            }
        } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------
    // DNS 报文
    // ------------------------------------------------------------------

    private static String readQName(byte[] dns, int off) {
        StringBuilder sb = new StringBuilder();
        int p = off;
        int guard = 0;
        while (p < dns.length && guard++ < 128) {
            int len = dns[p++] & 0xff;
            if (len == 0) break;
            if ((len & 0xc0) != 0) return null;          // 问题段不应出现压缩指针
            if (len > 63 || p + len > dns.length) return null;
            if (sb.length() > 0) sb.append('.');
            sb.append(new String(dns, p, len, StandardCharsets.US_ASCII));
            p += len;
        }
        if (sb.length() == 0) return null;
        String s = sb.toString().toLowerCase(Locale.US);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static int questionEnd(byte[] dns) {
        int p = 12;
        int guard = 0;
        while (p < dns.length && guard++ < 128) {
            int len = dns[p++] & 0xff;
            if (len == 0) {
                if (p + 4 <= dns.length) return p + 4;
                return -1;
            }
            if ((len & 0xc0) != 0 || len > 63 || p + len > dns.length) return -1;
            p += len;
        }
        return -1;
    }

    private static byte[] nxDomain(byte[] query) {
        int end = questionEnd(query);
        if (end < 12) return null;
        byte[] r = new byte[end];
        System.arraycopy(query, 0, r, 0, end);
        // QR=1，保留 RD；RA=1；RCODE=3 NXDOMAIN
        r[2] = (byte) (0x80 | (query[2] & 0x01));
        r[3] = (byte) 0x83;
        r[4] = 0; r[5] = 1;     // QDCOUNT
        r[6] = 0; r[7] = 0;     // ANCOUNT
        r[8] = 0; r[9] = 0;     // NSCOUNT
        r[10] = 0; r[11] = 0;   // ARCOUNT
        return r;
    }

    // ------------------------------------------------------------------
    // IP / UDP 封装
    // ------------------------------------------------------------------

    private byte[] buildIpv4(byte[] src, byte[] dst, int clientPort, byte[] dns) {
        int total = 20 + 8 + dns.length;
        byte[] p = new byte[total];
        p[0] = 0x45;
        p[1] = 0;
        p[2] = (byte) (total >>> 8);
        p[3] = (byte) total;
        int id = ipId.incrementAndGet() & 0xffff;
        p[4] = (byte) (id >>> 8);
        p[5] = (byte) id;
        p[6] = 0x40;            // DF
        p[7] = 0;
        p[8] = 64;              // TTL
        p[9] = 17;              // UDP
        System.arraycopy(dst, 0, p, 12, 4);   // 源 = 原目的（VPN DNS）
        System.arraycopy(src, 0, p, 16, 4);   // 目的 = 原源（App）
        p[10] = 0; p[11] = 0;
        int sum = checksum(p, 0, 20);
        p[10] = (byte) (sum >>> 8);
        p[11] = (byte) sum;

        int u = 20;
        p[u] = 0; p[u + 1] = 53;
        p[u + 2] = (byte) (clientPort >>> 8);
        p[u + 3] = (byte) clientPort;
        int ulen = 8 + dns.length;
        p[u + 4] = (byte) (ulen >>> 8);
        p[u + 5] = (byte) ulen;
        p[u + 6] = 0; p[u + 7] = 0;  // IPv4 UDP 校验和可置 0
        System.arraycopy(dns, 0, p, u + 8, dns.length);
        return p;
    }

    private byte[] buildIpv6(byte[] src, byte[] dst, int clientPort, byte[] dns) {
        int payload = 8 + dns.length;
        byte[] p = new byte[40 + payload];
        p[0] = 0x60;
        p[4] = (byte) (payload >>> 8);
        p[5] = (byte) payload;
        p[6] = 17;
        p[7] = 64;
        System.arraycopy(dst, 0, p, 8, 16);
        System.arraycopy(src, 0, p, 24, 16);

        int u = 40;
        p[u] = 0; p[u + 1] = 53;
        p[u + 2] = (byte) (clientPort >>> 8);
        p[u + 3] = (byte) clientPort;
        p[u + 4] = (byte) (payload >>> 8);
        p[u + 5] = (byte) payload;
        p[u + 6] = 0; p[u + 7] = 0;
        System.arraycopy(dns, 0, p, u + 8, dns.length);

        int sum = udp6Checksum(p, payload);
        p[u + 6] = (byte) (sum >>> 8);
        p[u + 7] = (byte) sum;
        return p;
    }

    private static int checksum(byte[] b, int off, int len) {
        int sum = 0;
        for (int i = off; i < off + len; i += 2) {
            sum += ((b[i] & 0xff) << 8) | (b[i + 1] & 0xff);
        }
        while ((sum >>> 16) != 0) sum = (sum & 0xffff) + (sum >>> 16);
        return (~sum) & 0xffff;
    }

    private static int udp6Checksum(byte[] p, int payload) {
        int sum = 0;
        for (int i = 8; i < 40; i += 2) sum += u16(p, i);       // src + dst
        sum += payload;                                          // UDP 长度
        sum += 17;                                               // next header
        int end = 40 + payload;
        for (int i = 40; i < end; i += 2) {
            int hi = (p[i] & 0xff) << 8;
            int lo = (i + 1 < end) ? (p[i + 1] & 0xff) : 0;
            sum += hi | lo;
        }
        while ((sum >>> 16) != 0) sum = (sum & 0xffff) + (sum >>> 16);
        int r = (~sum) & 0xffff;
        return r == 0 ? 0xffff : r;
    }

    private static int u16(byte[] b, int o) {
        return ((b[o] & 0xff) << 8) | (b[o + 1] & 0xff);
    }

    // ------------------------------------------------------------------
    // 通知 / 清理
    // ------------------------------------------------------------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("IK 全局广告拦截"),
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(I18n.t("本地 VPN，只过滤 DNS 广告域名"));
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, AdBlockActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, AdBlockVpnService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle(I18n.t("IK 全局广告拦截"))
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .addAction(android.R.drawable.ic_delete, I18n.t("停止"), ps);
        return b.build();
    }

    private void notify(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
        } catch (Throwable ignored) {}
    }

    private void closeQuietly() {
        try { if (tunIn != null) tunIn.close(); } catch (Throwable ignored) {}
        try { if (tunOut != null) tunOut.close(); } catch (Throwable ignored) {}
        try { if (tun != null) tun.close(); } catch (Throwable ignored) {}
        tunIn = null;
        tunOut = null;
        tun = null;
    }
}
