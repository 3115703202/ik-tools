package com.roomarchive.server;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/**
 * 5.6.108：HTTPS 解密转发（MITM）。
 *
 * 做法：代理已经跟客户端回过 200 Connection Established，这里就地当 TLS 服务端，
 * 用「IK 抓包 CA」按目标域名现签的证书完成握手；同时作为 TLS 客户端连上游。
 * 两边解密后中间是普通 HTTP/1.1，读一遍请求和响应，记进列表，再原样转发。
 *
 * 刻意只走 http/1.1：HTTP/2 要做帧层拆解，投入大且这里的价值不大。
 * 握手失败就记一条错误并关掉连接——不偷偷退回隧道（首包已经消费掉了，退回去只会让对端收到一堆乱字节）。
 */
final class Mitm {

    private static final int BUF = 16384;
    private static final int MAX_CAPTURE = 4096;

    /**
     * 5.6.110：同时解密的连接上限。
     *
     * 解密是一条连接一个线程 + 两套 TLS，抓一个大 App 几十条并发就是几十套；不限的话
     * 老机器会线程爆炸/OOM。到顶之后新连接直接走透明隧道，功能不废、只是看不见正文。
     */
    static final int MAX_ACTIVE = 24;
    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE =
            new java.util.concurrent.atomic.AtomicInteger();

    public static int activeCount() { return ACTIVE.get(); }

    /** 有首包（ClientHello）被代理提前读走过。 */
    static InputStream prefixed(final InputStream in, final byte[] head) {
        return new InputStream() {
            int off;
            public int read() throws java.io.IOException {
                if (off < head.length) return head[off++] & 0xFF;
                return in.read();
            }
            public int read(byte[] b, int o, int len) throws java.io.IOException {
                if (off < head.length) {
                    int n = Math.min(len, head.length - off);
                    System.arraycopy(head, off, b, o, n);
                    off += n;
                    return n;
                }
                return in.read(b, o, len);
            }
            public int available() throws java.io.IOException {
                return (head.length - off) + in.available();
            }
            public void close() throws java.io.IOException { in.close(); }
        };
    }

    /** 抓一条 HTTPS 连接。返回 false 表示握手就失败了。 */
    static boolean run(Context app, Socket cli, InputStream rawIn, OutputStream rawOut,
                       String host, int port, byte[] firstHello, int uid) {
        long t0 = System.currentTimeMillis();
        SSLSocket up = null;
        ACTIVE.incrementAndGet();
        try {
            SSLContext sctx = CaptureCa.serverContext(app, host);
            if (sctx == null) return false;

            // 5.6.113：HTTP/2。双端协议必须一致才能「解密后原样对拷」，
            // 所以先探一次这个域名支不支持 h2，再决定给客户端开哪个 ALPN。
            boolean wantsH2 = false;
            try {
                if (firstHello != null && firstHello.length > 0) {
                    wantsH2 = new String(firstHello, StandardCharsets.ISO_8859_1).contains("h2");
                }
            } catch (Throwable ignored) {}
            boolean hostH2 = wantsH2 && probeH2(host, port);
            SSLEngine eng = sctx.createSSLEngine();
            eng.setUseClientMode(false);
            eng.setNeedClientAuth(false);
            final boolean wantH2 = hostH2;
            boolean sel = false;
            try {
                java.lang.reflect.Method m = SSLEngine.class.getMethod(
                        "setHandshakeApplicationProtocolSelector", java.util.function.BiFunction.class);
                java.util.function.BiFunction<SSLEngine, java.util.List<String>, String> f =
                        (e2, list) -> (wantH2 && list != null && list.contains("h2")) ? "h2" : "http/1.1";
                m.invoke(eng, f);
                sel = true;
            } catch (Throwable ignored) {}
            if (!sel) {
                try {
                    SSLParameters p = eng.getSSLParameters();
                    p.setApplicationProtocols(new String[]{"http/1.1"});
                    eng.setSSLParameters(p);
                } catch (Throwable ignored) {}
            }

            TlsIO tio = new TlsIO(eng, prefixed(rawIn, firstHello), rawOut);
            if (!tio.handshake()) {
                // 第一道墙：客户端不认这张 CA。记下来，下次同域名直接走隧道，别反复撞
                NetCapture.addMitmSkip(app, host);
                boolean ca = false;
                try { ca = CaptureCa.installed(app); } catch (Throwable ignored) {}
                rec(app, host, port, t0, null, null, uid,
                        ca ? "HTTPS 握手失败：客户端不信任 IK 抓包 CA，已把这个域名记进「不再解密」，下次直接走隧道"
                           : "HTTPS 握手失败：CA 还没装进系统信任区，已把这个域名记进「不再解密」；装完证书后在抓包页点「清空跳过」重试",
                        true);
                return false;
            }

            String proto = "http/1.1";
            try { String pr = tio.proto(); if (pr != null && !pr.isEmpty()) proto = pr; } catch (Throwable ignored) {}

            SSLContext cctx = CaptureCa.clientContext();
            if (cctx == null) return false;
            // VPN 里出站必须先 protect，否则流量回到自己身上；包成 SSLSocket 时顺手把 host 交给它当 SNI
            Socket plain = new Socket();
            try { NetCaptureVpnService.protectSocket(plain); } catch (Throwable ignored) {}
            plain.connect(new InetSocketAddress(host, port), 15000);
            plain.setSoTimeout(30000);
            up = (SSLSocket) cctx.getSocketFactory().createSocket(plain, host, port, true);
            try {
                SSLParameters p = up.getSSLParameters();
                p.setApplicationProtocols("h2".equals(proto) ? new String[]{"h2"} : new String[]{"http/1.1"});
                up.setSSLParameters(p);
            } catch (Throwable ignored) {}
            up.startHandshake();

            InputStream uin = new java.io.BufferedInputStream(up.getInputStream(), BUF);
            OutputStream uout = up.getOutputStream();

            String upProto = null;
            try { upProto = up.getApplicationProtocol(); } catch (Throwable ignored) {}

            if ("h2".equals(proto) && "h2".equals(upProto)) {
                return runH2(app, tio, uin, uout, host, port, uid, t0);
            }
            if ("h2".equals(proto)) {
                // 探测说支持、真连却不是（极少见，比如中间有设备改写 ALPN）。
                // 首包已经消费，退不回透明隧道，只能记一条断开，并把域名降级成 http/1.1。
                h2Remember(host, false);
                rec(app, host, port, t0, null, null, uid,
                        "客户端要用 h2，上游只给 " + (upProto == null || upProto.isEmpty() ? "http/1.1" : upProto)
                                + "，这条对接不上已断开；该域名后续按 http/1.1 抓", true);
                return false;
            }

            int loops = 0;
            while (loops++ < 60) {
                byte[] head = readHead(tio.in(), 64 * 1024);
                if (head == null || head.length == 0) break;
                Req q = parseReq(head);
                if (q == null) break;

                // 请求体
                byte[] reqBody = readBody(tio.in(), q.headers, q.method);
                String fullUrl = "https://" + host + (port == 443 ? "" : ":" + port) + q.uri;
                String extra = "";

                // 断点：挂起等指令。超时/没人管就放行，绝不把连接永久卡住
                if (NetBreak.want(app, fullUrl)) {
                    if (reqBody == null) reqBody = new byte[0];
                    NetBreak.Hit h = NetBreak.hold(host, q.method, fullUrl, q.headers, reqBody, 60000);
                    if (h.action == 3) {
                        rec(app, host, port, t0, q.method, q.uri, uid, "断点拦截：这条被丢弃，没发往上游", true);
                        return true;
                    }
                    if (h.action == 2) {
                        String nu = h.newUrl != null && !h.newUrl.isEmpty() ? h.newUrl : fullUrl;
                        int ix = nu.indexOf('/', nu.indexOf("//") + 2);
                        q.uri = ix > 0 ? nu.substring(ix) : "/";
                        if (h.newHeaders != null && !h.newHeaders.trim().isEmpty()) {
                            q.headers = NetBreak.parseHeaders(h.newHeaders);
                        }
                        if (h.newBody != null) {
                            reqBody = h.newBody.getBytes(StandardCharsets.UTF_8);
                            q.headers.remove("transfer-encoding");
                            q.headers.put("content-length", String.valueOf(reqBody.length));
                        }
                        head = buildHead(q.method, q.uri, q.headers);
                        fullUrl = "https://" + host + (port == 443 ? "" : ":" + port) + q.uri;
                        extra = " · 断点改过";
                    } else if (h.action == 9) {
                        extra = " · 断点超时自动放行";
                    }
                }

                uout.write(head);
                if (reqBody != null && reqBody.length > 0) uout.write(reqBody);
                uout.flush();

                long t1 = System.currentTimeMillis();
                byte[] rHead = readHead(uin, 64 * 1024);
                if (rHead == null) break;
                Resp r = parseResp(rHead);
                if (r == null) break;
                byte[] resBody = readBody(uin, r.headers, q.method, r.status);

                tio.out().write(rHead);
                if (resBody != null && resBody.length > 0) tio.out().write(resBody);
                tio.out().flush();

                NetCapture.Rec rec = new NetCapture.Rec();
                rec.src = NetCapture.SRC_VPN;
                rec.kind = "https";
                rec.method = q.method;
                rec.url = fullUrl;
                rec.host = host;
                rec.sni = host;
                rec.uid = uid;
                rec.status = r.status;
                rec.reqHeaders.putAll(q.headers);
                rec.resHeaders.putAll(r.headers);
                rec.reqSize = head.length + (reqBody == null ? 0 : reqBody.length);
                rec.resSize = rHead.length + (resBody == null ? 0 : resBody.length);
                rec.ms = System.currentTimeMillis() - t1;
                if (NetCapture.keepBody(app)) {
                    rec.reqBody = decode(reqBody, q.headers.get("content-type"));
                    rec.resBody = decode(resBody, rec.mime());
                }
                rec.note = "HTTPS 已解密" + extra;
                NetCapture.push(app, rec);

                // 101 = 协议升级（WebSocket），后面跑的不是 HTTP 了，交给帧解析
                if (r.status == 101) return runWs(app, tio, uin, uout, host, uid, fullUrl);

                // 谁说要关就关
                if ("close".equalsIgnoreCase(q.headers.get("connection"))
                        || "close".equalsIgnoreCase(r.headers.get("connection"))) break;
            }
            return true;
        } catch (Throwable t) {
            DiagLog.mark("本地工具", "mitm-err", t.getClass().getSimpleName());
            NetCapture.addMitmSkip(app, host);
            rec(app, host, port, t0, null, null, uid,
                    "解密失败：" + t.getClass().getSimpleName() + "（已记进「不再解密」，下次走隧道）", true);
            return false;
        } finally {
            ACTIVE.decrementAndGet();
            try { if (up != null) up.close(); } catch (Throwable ignored) {}
        }
    }

    private static void rec(Context app, String host, int port, long t0, String m, String uri, int uid, String note, boolean err) {
        try {
            NetCapture.Rec r = new NetCapture.Rec();
            r.src = NetCapture.SRC_VPN;
            r.kind = "https";
            r.method = "CONNECT";
            r.url = "https://" + host + (port == 443 ? "" : ":" + port) + "/";
            r.host = host;
            r.uid = uid;
            r.note = note;
            if (err) r.err = note;
            r.ms = System.currentTimeMillis() - t0;
            NetCapture.push(app, r);
        } catch (Throwable ignored) {}
    }

    private static byte[] buildHead(String method, String uri, Map<String, String> h) {
        StringBuilder sb = new StringBuilder();
        sb.append(method).append(' ').append(uri).append(" HTTP/1.1\r\n");
        for (Map.Entry<String, String> e : h.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        sb.append("\r\n");
        return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /* ---------------- WebSocket ---------------- */

    /**
     * 101 之后就是帧流了：两个方向都对拷，顺手把文本帧拼起来。
     * 连接通常长挂，所以给一个 30 分钟上限，避免一条僵尸连接一直占着线程。
     */
    private static boolean runWs(Context app, TlsIO tio, InputStream uin, OutputStream uout,
                                 String host, int uid, String url) {
        final boolean keep = NetCapture.keepBody(app);
        final int cap = NetCapture.bodyMax(app);
        final Ws.Side c2s = new Ws.Side();
        final Ws.Side s2c = new Ws.Side();
        Thread a = new Thread(() -> pumpWs(tio.in(), uout, c2s, cap), "ikcap-ws-c2s");
        Thread b = new Thread(() -> pumpWs(uin, tio.out(), s2c, cap), "ikcap-ws-s2c");
        a.setDaemon(true);
        b.setDaemon(true);
        a.start();
        b.start();
        try {
            a.join(30 * 60 * 1000L);
            b.join(30 * 60 * 1000L);
        } catch (InterruptedException ignored) {}
        try {
            NetCapture.Rec r = new NetCapture.Rec();
            r.src = NetCapture.SRC_VPN;
            r.kind = "ws";
            r.method = "WS";
            r.host = host;
            r.sni = host;
            r.uid = uid;
            r.url = url;
            r.status = 101;
            r.reqSize = c2s.bytes;
            r.resSize = s2c.bytes;
            if (keep) {
                r.reqBody = cutText(c2s.summary(), cap);
                r.resBody = cutText(s2c.summary(), cap);
            }
            r.note = "WebSocket 已解密 · 上行 " + c2s.frames + " 帧 / 下行 " + s2c.frames + " 帧";
            NetCapture.push(app, r);
        } catch (Throwable ignored) {}
        return true;
    }

    private static void pumpWs(InputStream in, OutputStream out, Ws.Side side, int cap) {
        byte[] buf = new byte[BUF];
        try {
            int n;
            while ((n = in.read(buf, 0, buf.length)) > 0) {
                try {
                    out.write(buf, 0, n);
                    out.flush();
                } catch (Throwable e) {
                    break;
                }
                try { side.feed(buf, n, cap); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static String cutText(String s, int cap) {
        if (s == null) return "";
        return s.length() <= cap ? s : s.substring(0, cap);
    }

    /* ---------------- HTTP/2 ---------------- */

    /** host -> [是否支持 h2, 探测时间]；10 分钟内复用，别每条连接都去探。 */
    private static final Map<String, Object[]> H2C = new java.util.HashMap<>();

    private static boolean probeH2(String host, int port) {
        long now = System.currentTimeMillis();
        synchronized (H2C) {
            Object[] v = H2C.get(host);
            if (v != null && now - ((Long) v[1]) < 10 * 60 * 1000L) return (Boolean) v[0];
        }
        boolean ok = false;
        SSLSocket s = null;
        try {
            SSLContext c = CaptureCa.clientContext();
            if (c != null) {
                Socket plain = new Socket();
                try { NetCaptureVpnService.protectSocket(plain); } catch (Throwable ignored) {}
                plain.connect(new InetSocketAddress(host, port), 3000);
                plain.setSoTimeout(3000);
                s = (SSLSocket) c.getSocketFactory().createSocket(plain, host, port, true);
                try {
                    SSLParameters p = s.getSSLParameters();
                    p.setApplicationProtocols(new String[]{"h2"});
                    s.setSSLParameters(p);
                } catch (Throwable ignored) {}
                s.startHandshake();
                String pr = null;
                try { pr = s.getApplicationProtocol(); } catch (Throwable ignored) {}
                ok = "h2".equals(pr);
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
        synchronized (H2C) { H2C.put(host, new Object[]{ok, now}); }
        return ok;
    }

    private static void h2Remember(String host, boolean ok) {
        synchronized (H2C) { H2C.put(host, new Object[]{ok, System.currentTimeMillis()}); }
    }

    /**
     * h2 透传：两端都挑到 h2 时，把解密后的明文帧原样对拷。
     * 客户端与上游本来就是同一对端，SETTINGS/流控/优先级都是逐跳语义，
     * 所以原样转发等价于直连，不用重算窗口；另开一份解析器旁路记账。
     */
    private static boolean runH2(Context app, TlsIO tio, InputStream uin, OutputStream uout,
                                 String host, int port, int uid, long t0) {
        final boolean keep = NetCapture.keepBody(app);
        final int cap = NetCapture.bodyMax(app);
        H2.Streams st = new H2.Streams(sd -> pushH2(app, host, port, uid, keep, cap, sd), Math.max(4096, cap * 2));
        final H2.Parser preq = new H2.Parser(true, st);
        final H2.Parser pres = new H2.Parser(false, st);
        Thread a = new Thread(() -> pump(tio.in(), uout, preq), "ikcap-h2-c2s");
        Thread b = new Thread(() -> pump(uin, tio.out(), pres), "ikcap-h2-s2c");
        a.setDaemon(true);
        b.setDaemon(true);
        a.start();
        b.start();
        try { a.join(180000); b.join(180000); } catch (InterruptedException ignored) {}
        for (H2.Streams.S left : st.drain()) pushH2(app, host, port, uid, keep, cap, left);
        return true;
    }

    private static void pushH2(Context app, String host, int port, int uid, boolean keep, int cap, H2.Streams.S sd) {
        try {
            NetCapture.Rec r = new NetCapture.Rec();
            r.src = NetCapture.SRC_VPN;
            r.kind = "h2";
            r.method = (sd.method == null || sd.method.isEmpty()) ? "GET" : sd.method;
            r.host = host;
            r.sni = host;
            r.uid = uid;
            String path = (sd.path == null || sd.path.isEmpty()) ? "/" : sd.path;
            r.url = "https://" + host + (port == 443 ? "" : ":" + port) + path;
            r.status = sd.status;
            try { r.reqHeaders.putAll(sd.reqH); } catch (Throwable ignored) {}
            try { r.resHeaders.putAll(sd.resH); } catch (Throwable ignored) {}
            r.reqSize = sd.reqB.size();
            r.resSize = sd.resB.size();
            r.ms = Math.max(0, sd.t1 - sd.t0);
            if (keep) {
                r.reqBody = decode(sd.reqB.toByteArray(), sd.reqH == null ? null : sd.reqH.get("content-type"), cap);
                r.resBody = decode(sd.resB.toByteArray(), r.mime(), cap);
            }
            r.note = (sd.err == null || sd.err.isEmpty()) ? "HTTPS 已解密 · h2" : sd.err;
            if (sd.err != null && !sd.err.isEmpty()) r.err = sd.err;
            NetCapture.push(app, r);
        } catch (Throwable ignored) {}
    }

    /** 一个方向的对拷线程：转发优先，解析只做旁路，出错不打断转发。 */
    private static void pump(InputStream in, OutputStream out, H2.Parser p) {
        byte[] buf = new byte[BUF];
        try {
            int n;
            while ((n = in.read(buf, 0, buf.length)) > 0) {
                try {
                    out.write(buf, 0, n);
                    out.flush();
                } catch (Throwable e) {
                    break;
                }
                if (p != null) {
                    try { p.feed(buf, 0, n); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    /* ---------------- HTTP/1.1 ---------------- */

    private static final class Req {
        String method = "", uri = "/";
        Map<String, String> headers = new LinkedHashMap<>();
    }

    private static final class Resp {
        int status;
        Map<String, String> headers = new LinkedHashMap<>();
    }

    private static byte[] readHead(InputStream in, int max) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int a = -1, b = -1, c = -1, d = -1;
        while (true) {
            int ch = in.read();
            if (ch < 0) return o.size() == 0 ? null : o.toByteArray();
            o.write(ch);
            a = b; b = c; c = d; d = ch;
            if (o.size() > max) return o.toByteArray();
            if (a == '\r' && b == '\n' && c == '\r' && d == '\n') break;
            // 容忍只发 \n\n 的实现
            if (b == '\n' && c == '\n') break;
        }
        return o.toByteArray();
    }

    private static Req parseReq(byte[] head) {
        try {
            String[] lines = new String(head, StandardCharsets.ISO_8859_1).split("\r?\n");
            if (lines.length == 0) return null;
            String[] p = lines[0].split(" ");
            if (p.length < 2) return null;
            Req q = new Req();
            q.method = p[0];
            q.uri = p[1];
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) q.headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US), lines[i].substring(c + 1).trim());
            }
            return q;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Resp parseResp(byte[] head) {
        try {
            String[] lines = new String(head, StandardCharsets.ISO_8859_1).split("\r?\n");
            if (lines.length == 0) return null;
            String[] p = lines[0].split(" ");
            if (p.length < 2) return null;
            Resp r = new Resp();
            r.status = Integer.parseInt(p[1].trim());
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) r.headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US), lines[i].substring(c + 1).trim());
            }
            return r;
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readBody(InputStream in, Map<String, String> h, String method) throws Exception {
        if ("HEAD".equalsIgnoreCase(method)) return new byte[0];
        String te = h.get("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.US).contains("chunked")) return readChunked(in);
        String cl = h.get("content-length");
        if (cl != null) {
            long n;
            try { n = Long.parseLong(cl.trim()); } catch (Throwable t) { return new byte[0]; }
            if (n <= 0) return new byte[0];
            if (n > 32L * 1024 * 1024) return new byte[0];
            byte[] b = new byte[(int) n];
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r <= 0) break;
                off += r;
            }
            return b;
        }
        return new byte[0];
    }

    private static byte[] readBody(InputStream in, Map<String, String> h, String method, int status) throws Exception {
        if (status == 204 || status == 304 || (status >= 100 && status < 200)) return new byte[0];
        return readBody(in, h, method);
    }

    private static byte[] readChunked(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String line = readLine(in);
            if (line == null) break;
            int semi = line.indexOf(';');
            String hex = (semi > 0 ? line.substring(0, semi) : line).trim();
            int n;
            try { n = Integer.parseInt(hex, 16); } catch (Throwable t) { break; }
            if (n == 0) {
                readLine(in); // 尾部 CRLF
                break;
            }
            byte[] b = new byte[n];
            int off = 0;
            while (off < n) {
                int r = in.read(b, off, n - off);
                if (r <= 0) break;
                off += r;
            }
            out.write(b, 0, off);
            readLine(in);
            if (out.size() > 32 * 1024 * 1024) break;
        }
        return out.toByteArray();
    }

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int ch = in.read();
            if (ch < 0) return null;
            if (ch == '\n') break;
            if (ch != '\r') sb.append((char) ch);
            if (sb.length() > 8192) break;
        }
        return sb.toString();
    }

    private static String decode(byte[] b, String mime) {
        return decode(b, mime, MAX_CAPTURE);
    }

    private static String decode(byte[] b, String mime, int cap) {
        if (b == null || b.length == 0) return "";
        try {
            String s = new String(b, 0, Math.min(b.length, cap), StandardCharsets.UTF_8);
            int bad = 0;
            for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\uFFFD') bad++;
            if (bad * 8 > s.length()) return "[二进制 " + b.length + " B]";
            return s;
        } catch (Throwable t) {
            return "";
        }
    }

    /* ---------------- SSLEngine 读写 ---------------- */

    private static final class TlsIO {
        final SSLEngine eng;
        final InputStream netIn;
        final OutputStream netOut;
        ByteBuffer netRead;
        ByteBuffer netWrite;
        ByteBuffer appRead;
        final ByteBuffer empty = ByteBuffer.allocate(0);
        /** 5.6.113：h2/WebSocket 是双向同时收发，eng 不是线程安全的，两把方向共享同一把锁。 */
        final java.util.concurrent.locks.ReentrantLock L = new java.util.concurrent.locks.ReentrantLock();
        final byte[] tmp = new byte[BUF];
        TlsIn in;
        TlsOut out;

        TlsIO(SSLEngine e, InputStream ni, OutputStream no) {
            eng = e;
            netIn = ni;
            netOut = no;
            netRead = ByteBuffer.allocate(eng.getSession().getPacketBufferSize());
            netWrite = ByteBuffer.allocate(eng.getSession().getPacketBufferSize());
            appRead = ByteBuffer.allocate(eng.getSession().getApplicationBufferSize());
            // netRead 全程当「写模式」用：position 就是已收到但还没解掉的字节数。
            // 别把它切到读模式再 compact，那样第一次 unwrap 会读到 0 字节。
            in = new TlsIn();
            out = new TlsOut();
        }

        InputStream in() { return in; }
        OutputStream out() { return out; }

        boolean handshake() {
            try {
                eng.beginHandshake();
                int guard = 0;
                while (guard++ < 80) {
                    SSLEngineResult.HandshakeStatus hs = eng.getHandshakeStatus();
                    if (hs == SSLEngineResult.HandshakeStatus.FINISHED
                            || hs == SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) return true;
                    switch (hs) {
                        case NEED_WRAP: {
                            netWrite.clear();
                            SSLEngineResult r = eng.wrap(empty, netWrite);
                            if (r.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                                netWrite = ByteBuffer.allocate(netWrite.capacity() * 2);
                                continue;
                            }
                            netWrite.flip();
                            if (netWrite.hasRemaining()) {
                                byte[] b = new byte[netWrite.remaining()];
                                netWrite.get(b);
                                netOut.write(b);
                                netOut.flush();
                            }
                            break;
                        }
                        case NEED_UNWRAP: {
                            // 先把缓冲里剩下的密文解掉；只有真的不够一个完整记录（UNDERFLOW）才去读网络。
                            // 原来每轮都先读网络再解，残留数据会让握手卡在「明明有数据却在等数据」上。
                            if (netRead.position() == 0 && !fillNet()) return false;
                            netRead.flip();
                            SSLEngineResult r = eng.unwrap(netRead, appRead);
                            netRead.compact();
                            if (r.getStatus() == SSLEngineResult.Status.CLOSED) return false;
                            if (r.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                                ByteBuffer bigger = ByteBuffer.allocate(appRead.capacity() * 2);
                                appRead.flip();
                                bigger.put(appRead);
                                appRead = bigger;
                            } else if (r.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
                                // 少半个记录，补点字节再解
                                if (!fillNet()) return false;
                            }
                            break;
                        }
                        case NEED_TASK: {
                            Runnable task;
                            while ((task = eng.getDelegatedTask()) != null) task.run();
                            break;
                        }
                        default:
                            return false;
                    }
                }
                return false;
            } catch (Throwable t) {
                DiagLog.mark("本地工具", "mitm-hs-err", t.getClass().getSimpleName());
                return false;
            }
        }

        /** 把网络数据追加到 netRead（写模式，position 为已有字节数）。返回 false 表示对端关了。 */
        boolean fillNet() {
            try {
                int n = netIn.read(tmp, 0, tmp.length);   // 阻塞读放在锁外，否则双向 pump 会跟 wrap 死锁
                if (n < 0) return false;
                L.lock();
                try { appendNet(tmp, n); } finally { L.unlock(); }
                return true;
            } catch (Throwable t) {
                return false;
            }
        }

        /** 必须在持锁状态下调用。 */
        void appendNet(byte[] b, int n) {
            if (netRead.position() + n > netRead.capacity()) {
                int cap = netRead.capacity();
                while (cap < netRead.position() + n) cap *= 2;
                ByteBuffer bigger = ByteBuffer.allocate(cap);
                bigger.put(netRead.array(), 0, netRead.position());  // 保留已收但未解的字节
                netRead = bigger;
            }
            System.arraycopy(b, 0, netRead.array(), netRead.position(), n);
            netRead.position(netRead.position() + n);
        }

        void growApp() {
            ByteBuffer bigger = ByteBuffer.allocate(appRead.capacity() * 2);
            appRead.flip();
            bigger.put(appRead);
            appRead = bigger;
        }

        String proto() {
            try { return eng.getApplicationProtocol(); } catch (Throwable t) { return null; }
        }

        final class TlsIn extends InputStream {
            public int read() {
                byte[] one = new byte[1];
                int n = read(one, 0, 1);
                return n <= 0 ? -1 : (one[0] & 0xFF);
            }

            public int read(byte[] b, int off, int len) {
                try {
                    while (true) {
                        boolean need = false;
                        L.lock();
                        try {
                            // 1) 已解出的明文优先交出去
                            if (appRead.position() > 0) {
                                appRead.flip();
                                int n = Math.min(len, appRead.remaining());
                                appRead.get(b, off, n);
                                appRead.compact();
                                return n;
                            }
                            // 2) 缓冲里还有密文就接着解，别先去等网络
                            if (netRead.position() > 0) {
                                netRead.flip();
                                SSLEngineResult r = eng.unwrap(netRead, appRead);
                                netRead.compact();
                                if (r.getStatus() == SSLEngineResult.Status.CLOSED) return -1;
                                if (r.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                                    growApp();
                                    continue;
                                }
                                if (appRead.position() > 0) continue;
                                if (r.getStatus() != SSLEngineResult.Status.BUFFER_UNDERFLOW) continue;
                            }
                            // 3) 真缺字节，记下来，到锁外去读
                            need = true;
                        } finally {
                            L.unlock();
                        }
                        if (need && !fillNet()) return -1;
                    }
                } catch (Throwable t) {
                    return -1;
                }
            }
        }

        final class TlsOut extends OutputStream {
            public void write(int b) { write(new byte[]{(byte) b}, 0, 1); }

            public void write(byte[] b, int off, int len) {
                L.lock();
                try {
                    ByteBuffer src = ByteBuffer.wrap(b, off, len);
                    while (src.hasRemaining()) {
                        netWrite.clear();
                        SSLEngineResult r = eng.wrap(src, netWrite);
                        if (r.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                            netWrite = ByteBuffer.allocate(netWrite.capacity() * 2);
                            continue;
                        }
                        netWrite.flip();
                        if (netWrite.hasRemaining()) {
                            byte[] o = new byte[netWrite.remaining()];
                            netWrite.get(o);
                            netOut.write(o);
                        }
                        if (r.getStatus() == SSLEngineResult.Status.CLOSED) break;
                    }
                } catch (Throwable ignored) {
                } finally {
                    L.unlock();
                }
            }

            public void flush() {
                try { netOut.flush(); } catch (Throwable ignored) {}
            }
        }
    }
}
