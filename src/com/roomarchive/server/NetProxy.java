package com.roomarchive.server;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 网络抓包 · 本地代理（5.6.102 新增）
 *
 * 在 127.0.0.1:<port> 起一个 HTTP 代理，由 NetCaptureVpnService 通过 setHttpProxy 让整机流量走这里。
 *   · 明文 HTTP：完整转发 + 抓请求头/请求体/响应头/响应体（正文截 4KB 存进 NetCapture）
 *   · HTTPS：只做 CONNECT 隧道，从 ClientHello 里读 SNI，记录「哪个 App 连了哪个域名、多少字节、多久」
 *           —— 内容不解密。Android 7+ 第三方 App 默认不信任用户装的 CA，没 root 做不到，这里也不假装能做到。
 *
 * 所有出站 socket 都必须经 VpnService.protect，否则流量又转回 tun，形成回环。
 */
public class NetProxy {

    private static final String TAG = "NetProxy";

    private static final int BUF = 16 * 1024;
    private static final int MAX_HEAD = 32 * 1024;
    private static final int MAX_CAPTURE = 4096;

    private static NetProxy I;

    private ServerSocket server;
    private Thread loop;
    private volatile boolean on = false;
    private ExecutorService pool;
    private Context app;
    private int port = 18100;

    public static synchronized NetProxy get() {
        if (I == null) I = new NetProxy();
        return I;
    }

    public boolean isOn() {
        return on;
    }

    public int port() {
        return port;
    }

    public synchronized boolean start(Context c, int port) {
        if (on) return true;
        this.app = c.getApplicationContext();
        this.port = port;
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress("127.0.0.1", port));
        } catch (Throwable t) {
            Log.i(TAG, "netcap proxy bind 失败: " + t);
            try { if (server != null) server.close(); } catch (Throwable ignored) {}
            server = null;
            return false;
        }
        pool = Executors.newFixedThreadPool(24);
        on = true;
        loop = new Thread(this::acceptLoop, "ik-netcap-proxy");
        loop.setDaemon(true);
        loop.start();
        P0.action("netcap", "proxy-start", "127.0.0.1:" + port);
        return true;
    }

    public synchronized void stop() {
        on = false;
        try { if (server != null) server.close(); } catch (Throwable ignored) {}
        server = null;
        try { if (pool != null) pool.shutdownNow(); } catch (Throwable ignored) {}
        pool = null;
        P0.action("netcap", "proxy-stop", "已停止");
    }

    private void acceptLoop() {
        while (on) {
            try {
                Socket s = server.accept();
                s.setSoTimeout(35000);
                ExecutorService p = pool;
                if (p == null) { close(s); continue; }
                p.submit(() -> handle(s));
            } catch (Throwable t) {
                if (!on) break;
                try { Thread.sleep(120); } catch (Throwable ignored) {}
            }
        }
    }

    /* ---------------- 单个连接 ---------------- */

    private void handle(Socket cli) {
        Socket up = null;
        final int uid = ownerUid(cli);
        try {
            InputStream in = new BufferedInputStream(cli.getInputStream(), BUF);
            OutputStream cout = cli.getOutputStream();

            // 1) 读请求头
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            String line = readLine(in, head, MAX_HEAD);
            if (line == null || line.isEmpty()) { close(cli); return; }
            String[] first = line.split(" ");
            if (first.length < 2) { close(cli); return; }
            String method = first[0].toUpperCase(Locale.ROOT);
            String target = first[1];
            String ver = first.length > 2 ? first[2] : "HTTP/1.1";
            Map<String, String> headers = new LinkedHashMap<>();
            String h;
            while ((h = readLine(in, head, MAX_HEAD)) != null && !h.isEmpty()) {
                int i = h.indexOf(':');
                if (i > 0) headers.put(h.substring(0, i).trim(), h.substring(i + 1).trim());
            }
            if (!headers.containsKey("Host") && headers.containsKey("host")) {
                headers.put("Host", headers.get("host"));
            }

            if ("CONNECT".equals(method)) {
                handleTunnel(cli, in, cout, target, headers, uid);
                return;
            }

            // 2) 明文 HTTP：解析目标
            String host;
            int upPort = 80;
            String path = target;
            if (target.toLowerCase(Locale.ROOT).startsWith("http://") || target.toLowerCase(Locale.ROOT).startsWith("https://")) {
                android.net.Uri u = android.net.Uri.parse(target);
                host = u.getHost();
                upPort = u.getPort() > 0 ? u.getPort() : ("https".equals(u.getScheme()) ? 443 : 80);
                path = u.getEncodedPath() == null ? "/" : u.getEncodedPath();
                if (u.getEncodedQuery() != null) path += "?" + u.getEncodedQuery();
            } else {
                host = headers.get("Host");
                if (host == null) host = "";
                int c = host.lastIndexOf(':');
                if (c > 0 && host.indexOf(']') < 0) {
                    try { upPort = Integer.parseInt(host.substring(c + 1)); } catch (Throwable ignored) {}
                    host = host.substring(0, c);
                }
            }
            if (TextUtils.isEmpty(host)) { writeErr(cout, 400, "Host 缺失"); close(cli); return; }

            long t0 = System.currentTimeMillis();
            NetCapture.Rec rec = new NetCapture.Rec();
            rec.src = NetCapture.SRC_VPN;
            rec.kind = "http";
            rec.method = method;
            rec.url = "http://" + host + (upPort == 80 ? "" : ":" + upPort) + path;
            rec.host = host;
            rec.reqHeaders.putAll(headers);
            rec.sni = "";
            rec.uid = uid;

            // 3) 请求体
            byte[] body = readBody(in, headers);
            if (body.length > 0) rec.reqBody = new String(body, StandardCharsets.UTF_8);
            rec.reqSize = body.length;

            // 4) 转发
            up = new Socket();
            protect(up);
            up.connect(new InetSocketAddress(host, upPort), 15000);
            up.setSoTimeout(30000);
            OutputStream uout = up.getOutputStream();
            StringBuilder rq = new StringBuilder();
            rq.append(method).append(' ').append(path).append(' ').append(ver).append("\r\n");
            for (Map.Entry<String, String> e : headers.entrySet()) {
                String k = e.getKey();
                String lk = k.toLowerCase(Locale.ROOT);
                if (lk.equals("proxy-connection") || lk.equals("connection")) continue;
                rq.append(k).append(": ").append(e.getValue()).append("\r\n");
            }
            rq.append("Connection: close\r\n\r\n");
            uout.write(rq.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (body.length > 0) uout.write(body);
            uout.flush();

            // 5) 读响应（原样回给客户端，同时抓一份）
            InputStream uin = new BufferedInputStream(up.getInputStream(), BUF);
            ByteArrayOutputStream rhead = new ByteArrayOutputStream();
            String st = readLine(uin, rhead, MAX_HEAD);
            if (st == null) st = "";
            int status = 0;
            String[] sp = st.split(" ");
            if (sp.length > 1) {
                try { status = Integer.parseInt(sp[1]); } catch (Throwable ignored) {}
            }
            rec.status = status;
            cout.write((st + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            String rl;
            long clen = -1;
            while ((rl = readLine(uin, rhead, MAX_HEAD)) != null && !rl.isEmpty()) {
                int i = rl.indexOf(':');
                if (i > 0) {
                    String k = rl.substring(0, i).trim();
                    String v = rl.substring(i + 1).trim();
                    rec.resHeaders.put(k, v);
                    if (k.equalsIgnoreCase("content-length")) {
                        try { clen = Long.parseLong(v); } catch (Throwable ignored) {}
                    }
                }
                cout.write((rl + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            }
            cout.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();

            ByteArrayOutputStream cap = new ByteArrayOutputStream();
            byte[] buf = new byte[BUF];
            long total = 0;
            int n;
            while ((n = uin.read(buf)) > 0) {
                cout.write(buf, 0, n);
                total += n;
                if (cap.size() < MAX_CAPTURE) cap.write(buf, 0, Math.min(n, MAX_CAPTURE - cap.size()));
            }
            cout.flush();
            rec.resSize = total > 0 ? total : (clen >= 0 ? clen : 0);
            rec.resBody = decode(cap.toByteArray(), rec.mime());
            rec.ms = System.currentTimeMillis() - t0;
            rec.note = "明文转发";
            NetCapture.push(app, rec);
        } catch (Throwable t) {
            Log.i(TAG, "netcap proxy 处理失败: " + t);
        } finally {
            close(up);
            close(cli);
        }
    }

    /** CONNECT：建隧道，读 ClientHello 里的 SNI，双向计数 */
    private void handleTunnel(Socket cli, InputStream in, OutputStream cout, String target, Map<String, String> headers, int uid) {
        String host = target;
        int port = 443;
        int c = target.lastIndexOf(':');
        if (c > 0) {
            try { port = Integer.parseInt(target.substring(c + 1)); } catch (Throwable ignored) {}
            host = target.substring(0, c);
        }
        long t0 = System.currentTimeMillis();
        Socket up = null;
        try {
            cout.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();

            // 先读一小段客户端首包，看是不是 TLS ClientHello，能读到 SNI
            byte[] firstBuf = new byte[0];
            String sni = "";
            int skipWhy = 0;   // 0=正常解密 1=在「不再解密」清单 2=解密并发到顶
            try {
                in.mark(BUF);
                firstBuf = readSome(in, 5);
                if (firstBuf.length >= 5 && (firstBuf[0] & 0xFF) == 0x16) {
                    int len = ((firstBuf[3] & 0xFF) << 8) | (firstBuf[4] & 0xFF);
                    if (len > 0 && len < 16000) {
                        byte[] rest = readSome(in, len);
                        byte[] all = new byte[5 + rest.length];
                        System.arraycopy(firstBuf, 0, all, 0, 5);
                        System.arraycopy(rest, 0, all, 5, rest.length);
                        firstBuf = all;
                        sni = sniOf(all);
                    }
                }
            } catch (Throwable ignored) {}

            // 5.6.108：开了 HTTPS 解密、首包确实是 ClientHello、CA 也还在，就走 MITM；
            // 这时候还不能连上游——解密后才知道要发什么请求，连早了等于白开一条连接。
            if (firstBuf.length > 0 && (firstBuf[0] & 0xFF) == 0x16 && NetCapture.mitmOn(app)) {
                String tlsHost = (sni != null && !sni.isEmpty()) ? sni : host;
                // 5.6.109：撞过墙的域名不再解，直接回原隧道——不然每次开 App 都在同一条路上失败一遍
                boolean busy = Mitm.activeCount() >= Mitm.MAX_ACTIVE;
                if (!busy && !NetCapture.mitmSkipHas(app, tlsHost)) {
                    Mitm.run(app, cli, in, cout, tlsHost, port, firstBuf, uid);
                    return;
                }
                // 命中清单 / 并发到顶：往下走透明转发，记录里说明原因
                skipWhy = busy ? 2 : 1;
            }

            up = new Socket();
            protect(up);
            up.connect(new InetSocketAddress(host, port), 15000);
            up.setSoTimeout(60000);
            InputStream uin = new BufferedInputStream(up.getInputStream(), BUF);
            OutputStream uout = up.getOutputStream();

            if (firstBuf.length > 0) uout.write(firstBuf);
            uout.flush();

            final AtomicLong c2u = new AtomicLong(firstBuf.length);
            final AtomicLong u2c = new AtomicLong(0);
            final Socket upF = up;
            Thread t1 = new Thread(() -> {
                byte[] b = new byte[BUF];
                int n;
                try {
                    while ((n = in.read(b)) > 0) {
                        uout.write(b, 0, n);
                        uout.flush();
                        c2u.addAndGet(n);
                    }
                } catch (Throwable ignored) {}
                try { upF.shutdownOutput(); } catch (Throwable ignored) {}
            }, "ik-netcap-up");
            t1.setDaemon(true);
            t1.start();

            byte[] b = new byte[BUF];
            int n;
            try {
                while ((n = uin.read(b)) > 0) {
                    cout.write(b, 0, n);
                    cout.flush();
                    u2c.addAndGet(n);
                }
            } catch (Throwable ignored) {}
            try { t1.join(1200); } catch (Throwable ignored) {}

            NetCapture.Rec rec = new NetCapture.Rec();
            rec.src = NetCapture.SRC_VPN;
            rec.kind = "https";
            rec.method = "CONNECT";
            rec.url = "https://" + host + (port == 443 ? "" : ":" + port) + "/";
            rec.host = host;
            rec.sni = sni;
            rec.uid = uid;
            rec.status = 200;
            rec.reqSize = c2u.get();
            rec.resSize = u2c.get();
            rec.ms = System.currentTimeMillis() - t0;
            rec.reqHeaders.putAll(headers);
            // 备注用固定串，界面按语言取词；SNI 单独放 sni 字段显示
            rec.note = skipWhy == 1
                    ? "隧道已建立 · 这个域名在「不再解密」清单里，走原隧道"
                    : skipWhy == 2
                    ? "隧道已建立 · 同时解密的连接到顶了（" + Mitm.MAX_ACTIVE + " 条），这条先走原隧道"
                    : "隧道已建立 · 内容未解密（HTTPS 需系统级 CA）";
            NetCapture.push(app, rec);
        } catch (Throwable t) {
            NetCapture.Rec rec = new NetCapture.Rec();
            rec.src = NetCapture.SRC_VPN;
            rec.kind = "https";
            rec.method = "CONNECT";
            rec.url = "https://" + host + ":" + port + "/";
            rec.host = host;
            rec.uid = uid;
            rec.err = "连接失败: " + t;
            rec.ms = System.currentTimeMillis() - t0;
            NetCapture.push(app, rec);
            try { writeErr(cout, 502, "隧道建立失败"); } catch (Throwable ignored) {}
        } finally {
            close(up);
            close(cli);
        }
    }

    /**
     * 查这条本地连接是哪个 App 发起的（Android 10 / API 29 起才有这个接口）。
     * 代理 accept 到的 socket 里，应用那一侧是「对端」，而系统记的是应用视角的连接，
     * 所以两个顺序都试一遍，谁给出非负 uid 用谁；查不到返回 -1，界面就不画图标，不假装知道。
     */
    private int ownerUid(Socket s) {
        if (Build.VERSION.SDK_INT < 29) return -1;
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return -1;
            java.net.SocketAddress la = s.getLocalSocketAddress();
            java.net.SocketAddress ra = s.getRemoteSocketAddress();
            if (!(la instanceof InetSocketAddress) || !(ra instanceof InetSocketAddress)) return -1;
            InetSocketAddress local = (InetSocketAddress) la;
            InetSocketAddress remote = (InetSocketAddress) ra;
            int u = cm.getConnectionOwnerUid(6 /* IPPROTO_TCP */, remote, local);
            if (u < 0) u = cm.getConnectionOwnerUid(6, local, remote);
            return u;
        } catch (Throwable t) {
            return -1;
        }
    }

    /* ---------------- 工具 ---------------- */

    private void protect(Socket s) {
        boolean ok = false;
        try { ok = NetCaptureVpnService.protectSocket(s); } catch (Throwable ignored) {}
        if (!ok) {
            // 没保护成，出站流量会回环；至少留个痕迹方便排查
            Log.i(TAG, "netcap: socket 未被 protect，可能回环");
        }
    }

    private static String readLine(InputStream in, ByteArrayOutputStream sink, int max) throws IOException {
        StringBuilder sb = new StringBuilder();
        int ch;
        while ((ch = in.read()) != -1) {
            if (ch == '\n') break;
            if (ch != '\r') sb.append((char) ch);
            if (sink.size() < max) sink.write(ch);
            if (sb.length() > max) break;
        }
        if (ch == -1 && sb.length() == 0) return null;
        return sb.toString();
    }

    private static byte[] readSome(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r <= 0) break;
            got += r;
        }
        if (got == n) return b;
        byte[] s = new byte[got];
        System.arraycopy(b, 0, s, 0, got);
        return s;
    }

    private static byte[] readBody(InputStream in, Map<String, String> headers) throws IOException {
        long len = -1;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase("content-length")) {
                try { len = Long.parseLong(e.getValue().trim()); } catch (Throwable ignored) {}
            }
        }
        if (len <= 0) return new byte[0];
        if (len > 1024 * 1024) len = 1024 * 1024;
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        long left = len;
        while (left > 0) {
            int r = in.read(b, 0, (int) Math.min(b.length, left));
            if (r <= 0) break;
            bo.write(b, 0, r);
            left -= r;
        }
        return bo.toByteArray();
    }

    private static String decode(byte[] b, String mime) {
        if (b == null || b.length == 0) return "";
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        boolean text = m.isEmpty() || m.contains("text") || m.contains("json") || m.contains("xml")
                || m.contains("javascript") || m.contains("x-www-form-urlencoded");
        if (!text) return "[二进制 " + b.length + " 字节 · " + (m.isEmpty() ? "未知类型" : m) + "]";
        String s = new String(b, StandardCharsets.UTF_8);
        return s.length() > MAX_CAPTURE ? s.substring(0, MAX_CAPTURE) + "…" : s;
    }

    private static void writeErr(OutputStream out, int code, String msg) {
        try {
            String body = "IK 网络抓包代理: " + msg;
            String r = "HTTP/1.1 " + code + " Error\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "
                    + body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body;
            out.write(r.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable ignored) {}
    }

    private static void close(Socket s) {
        try { if (s != null) s.close(); } catch (Throwable ignored) {}
    }

    /* ---------------- TLS ClientHello → SNI ---------------- */

    /** 从 ClientHello 里取 server_name（扩展 0x0000）。取不到返回空串，不抛异常。 */
    public static String sniOf(byte[] b) {
        try {
            if (b == null || b.length < 45) return "";
            int p = 0;
            if ((b[p] & 0xFF) != 0x16) return "";
            int recLen = ((b[3] & 0xFF) << 8) | (b[4] & 0xFF);
            p = 5;
            if (p + recLen > b.length) recLen = b.length - p;
            if ((b[p] & 0xFF) != 0x01) return "";   // ClientHello
            p += 4;                                   // type + length(3)
            p += 2;                                   // client version
            p += 32;                                  // random
            if (p >= b.length) return "";
            int sid = b[p] & 0xFF; p += 1 + sid;      // session id
            if (p + 2 > b.length) return "";
            int cs = ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF); p += 2 + cs;   // cipher suites
            if (p >= b.length) return "";
            int comp = b[p] & 0xFF; p += 1 + comp;    // compression
            if (p + 2 > b.length) return "";
            int extLen = ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF); p += 2;
            int end = Math.min(p + extLen, b.length);
            while (p + 4 <= end) {
                int et = ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF);
                int el = ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
                p += 4;
                if (p + el > end) break;
                if (et == 0x0000) {
                    int q = p;
                    int listLen = ((b[q] & 0xFF) << 8) | (b[q + 1] & 0xFF);
                    q += 2;
                    int stop = Math.min(q + listLen, p + el);
                    while (q + 3 <= stop) {
                        int nt = b[q] & 0xFF;
                        int nl = ((b[q + 1] & 0xFF) << 8) | (b[q + 2] & 0xFF);
                        q += 3;
                        if (nt == 0 && q + nl <= stop) {
                            return new String(b, q, nl, StandardCharsets.UTF_8);
                        }
                        q += nl;
                    }
                    return "";
                }
                p += el;
            }
        } catch (Throwable ignored) {}
        return "";
    }
}
