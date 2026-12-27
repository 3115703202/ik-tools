package com.roomarchive.server;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * IK 快传 5.5.190
 *
 * 一码双通道：
 *  - 装了 IK 的对方：在 App 里搜到本机（UDP 广播发现）→ 直接走 POST /u 原生通道
 *  - 没装 IK 的对方：扫二维码 → 浏览器打开 http://ip:47821/s/<token> → 同一套上传接口
 *
 * 三档链路（判定写死，不靠猜）：
 *  1. Wi-Fi Direct（见 IKShareP2p）组长 IP 192.168.49.1
 *  2. 本机热点 startLocalOnlyHotspot，对方自动连
 *  3. 同一 WiFi + UDP 广播
 * 传输层只有一套 HTTP，两个接收端复用，不写第二份协议。
 */
public class IKShare {

    public static final int PORT = 47821;
    public static final int UDP_PORT = 47822;

    private static final String PROBE = "IKPROBE/1";
    private static final String HERE  = "IKHERE/1";

    private static IKShare INST;

    public static synchronized IKShare get(Context c) {
        if (INST == null) INST = new IKShare(c.getApplicationContext());
        return INST;
    }

    /** 进度与结果回调，全部回到主线程 */
    public interface L {
        void log(String s);
        void progress(String name, long done, long total, double speedMB);
        void done(String name, File f, boolean ok, String msg);
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    /** 5.5.188：接收端要同时扛 4 路分片 + 网页端 + 文本，线程池放大到 16 */
    private final ExecutorService pool = Executors.newFixedThreadPool(16);

    /** 5.5.190：发送取消闸门。UI 点「停止」置位，worker 下一片就收手，已收分片留在对端可续 */
    private final java.util.concurrent.atomic.AtomicBoolean sendCancel =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 当前生效的并发档位（给界面显示） */
    private volatile int lastLanes = 4;

    /** 5.5.201：暂停不是取消。暂停时各线程不再抢片，但已收 offset 全留着，点继续就接着补 */
    private final java.util.concurrent.atomic.AtomicBoolean sendPaused =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 发送限速：KB/s，0 = 不限 */
    public volatile long sendLimitKB = 0;
    /** 最近一次请求携带的对端设备名（接收端用来显示「来自 xxx」） */
    public volatile String lastFrom = "";

    public void pauseSend() { sendPaused.set(true); }
    public void resumeSend() { sendPaused.set(false); }
    public boolean isPaused() { return sendPaused.get(); }

    public void cancelSend() { sendCancel.set(true); }
    /** v5.5.197：停止一次后这个标志以前没人清，下一次发送会立刻被判「已停止」，
     *  表现就是点了发送什么都不动、只能杀进程。每批开始前必须复位。 */
    public void resetCancel() { sendCancel.set(false); sendPaused.set(false); }
    public boolean cancelRequested() { return sendCancel.get(); }
    public int lastLanes() { return lastLanes; }

    private ServerSocket server;
    private DatagramSocket udp;
    private final AtomicBoolean running = new AtomicBoolean(false);

    /** 6 位配对码，每次开接收重新生成 */
    public volatile String code = "000000";
    /** 网页会话 token */
    public volatile String token = "";

    public volatile boolean allowReceive = false;
    public volatile String myName = "";
    private volatile String peerIp = "";

    private IKShare(Context c) {
        this.ctx = c;
        myName = (Build.MODEL == null ? "Android" : Build.MODEL);
        newCode();
    }

    public void newCode() {
        int n = (int) (Math.random() * 1000000);
        code = String.format(Locale.US, "%06d", n);
        String t = Long.toHexString(System.currentTimeMillis());
        token = t.substring(Math.max(0, t.length() - 8)) + code.substring(2);
    }

    // ───────────────────────── 本机地址 ─────────────────────────

    /** 取当前可用的 IPv4（优先 wlan / p2p 网段） */
    public static String localIp() {
        try {
            List<String> cand = new ArrayList<>();
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName() == null ? "" : ni.getName();
                for (java.net.InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a.isLoopbackAddress() || a instanceof java.net.Inet6Address) continue;
                    String ip = a.getHostAddress();
                    if (ip == null || ip.isEmpty()) continue;
                    boolean pref = nm.startsWith("p2p") || nm.startsWith("wlan") || nm.startsWith("ap");
                    cand.add((pref ? "1" : "0") + ip);
                }
            }
            if (cand.isEmpty()) return "";
            Collections.sort(cand);
            return cand.get(cand.size() - 1).substring(1);
        } catch (Throwable t) {
            return "";
        }
    }

    public String webUrl() {
        String ip = localIp();
        if (ip.isEmpty()) return "";
        return "http://" + ip + ":" + PORT + "/s/" + token;
    }

    // ───────────────────────── 启停 ─────────────────────────

    public void start(final L l) {
        if (running.get()) {
            if (l != null) ui.post(() -> l.log(I18n.t("服务已在运行：") + localIp() + ":" + PORT));
            return;
        }
        running.set(true);
        purgeParts();
        // v5.5.200：recvBytes 以前只在落盘成功时 remove，中断/失败的 id 永远留着。
        // 起一个 5 分钟一轮的清道夫，按「还有没有 .part」把死条目扫掉，别让内存慢慢涨。
        pool.execute(() -> {
            while (running.get()) {
                try { Thread.sleep(5 * 60 * 1000L); } catch (Throwable ignored) {}
                if (!running.get()) break;
                try {
                    if (recvBytes.size() > 256) { recvBytes.clear(); continue; }
                    File d = partsDir();
                    for (String k : new ArrayList<>(recvBytes.keySet())) {
                        if (!new File(d, k + ".part").isFile()) recvBytes.remove(k);
                    }
                } catch (Throwable ignored) {}
            }
        });
        pool.execute(() -> {
            try {
                server = new ServerSocket(PORT);
                ui.post(() -> { if (l != null) l.log(I18n.t("接收服务已开 · ") + localIp() + ":" + PORT); });
                while (running.get()) {
                    final Socket s = server.accept();
                    pool.execute(() -> handle(s, l));
                }
            } catch (Throwable t) {
                running.set(false);
                ui.post(() -> { if (l != null) l.log(I18n.t("服务启动失败：") + t.getMessage()); });
            }
        });
        pool.execute(() -> {
            try {
                udp = new DatagramSocket(null);
                udp.setReuseAddress(true);
                udp.bind(new InetSocketAddress(UDP_PORT));
                byte[] buf = new byte[512];
                while (running.get()) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    udp.receive(p);
                    String got = new String(p.getData(), 0, p.getLength(), "UTF-8").trim();
                    if (got.startsWith(PROBE)) {
                        String reply = HERE + "\t" + safe(myName) + "\t" + Build.VERSION.SDK_INT
                                + "\t" + PORT + "\t" + (allowReceive ? code : "-");
                        byte[] out = reply.getBytes("UTF-8");
                        udp.send(new DatagramPacket(out, out.length, p.getAddress(), p.getPort()));
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    public void stop() {
        running.set(false);
        try { if (server != null) server.close(); } catch (Throwable ignored) {}
        try { if (udp != null) udp.close(); } catch (Throwable ignored) {}
        server = null; udp = null;
    }

    public boolean isRunning() { return running.get(); }

    private static String safe(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' '); }

    // ───────────────────────── 发现（第三档：同 WiFi 广播） ─────────────────────────

    public static class Peer {
        public String name;   // 设备名
        public int sdk;
        public String ip;
        public int port;
        public String code;   // "-" 表示对方没开接收
        public String desc() { return name + " · Android " + sdk; }
    }

    /** 广播探测 2.5 秒，收集回应的设备 */
    public void discover(final List<Peer> out, final Runnable onUpdate) {
        pool.execute(() -> {
            DatagramSocket ds = null;
            try {
                ds = new DatagramSocket();
                ds.setBroadcast(true);
                ds.setSoTimeout(400);
                byte[] probe = (PROBE + "\t" + safe(myName)).getBytes("UTF-8");
                InetAddress bc = InetAddress.getByName("255.255.255.255");
                ds.send(new DatagramPacket(probe, probe.length, bc, UDP_PORT));
                String mine = localIp();
                long end = System.currentTimeMillis() + 2500;
                byte[] buf = new byte[512];
                while (System.currentTimeMillis() < end) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        ds.receive(p);
                        String s = new String(p.getData(), 0, p.getLength(), "UTF-8");
                        if (!s.startsWith(HERE)) continue;
                        String[] a = s.split("\t");
                        if (a.length < 5) continue;
                        String ip = p.getAddress().getHostAddress();
                        if (ip.equals(mine)) continue;
                        Peer pe = new Peer();
                        pe.name = a[1];
                        pe.sdk = parseInt(a[2], 0);
                        pe.port = parseInt(a[3], PORT);
                        pe.code = a[4];
                        pe.ip = ip;
                        synchronized (out) {
                            boolean dup = false;
                            for (Peer x : out) if (x.ip.equals(pe.ip)) { dup = true; break; }
                            if (!dup) out.add(pe);
                        }
                        if (onUpdate != null) ui.post(onUpdate);
                    } catch (java.net.SocketTimeoutException te) {
                        // 继续等剩余时间
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                try { if (ds != null) ds.close(); } catch (Throwable ignored) {}
                if (onUpdate != null) ui.post(onUpdate);
            }
        });
    }

    // ───────────────────────── 发送 ─────────────────────────

    /** 直接 HTTP 上传一个文件；返回 true 表示对方确认收下 */
    public boolean sendFile(String ip, int port, File f, String peerCode, final L l) {
        if (f == null || !f.isFile()) {
            if (l != null) ui.post(() -> l.done(f == null ? "?" : f.getName(), f, false, I18n.t("文件不存在")));
            return false;
        }
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, port), 6000);
            s.setSoTimeout(30000);
            String name = URLEncoder.encode(f.getName(), "UTF-8");
            long total = f.length();
            String head = "POST /u?name=" + name + "&code=" + peerCode + "&size=" + total + " HTTP/1.1\r\n"
                    + "Host: " + ip + "\r\nX-IK-From: " + URLEncoder.encode(safe(myName), "UTF-8") + "\r\n"
                    + "Content-Type: application/octet-stream\r\n"
                    + "Content-Length: " + total + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream os = s.getOutputStream();
            os.write(head.getBytes("UTF-8"));
            InputStream in = new FileInputStream(f);
            byte[] buf = new byte[64 * 1024];
            long done = 0, t0 = System.currentTimeMillis(), lastT = t0;
            long lastDone = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastT >= 250) {
                    double mb = (done - lastDone) / 1048576.0 / ((now - lastT) / 1000.0);
                    lastT = now; lastDone = done;
                    final long fd = done;
                    final double fm = mb;
                    if (l != null) ui.post(() -> l.progress(f.getName(), fd, total, fm));
                }
            }
            in.close();
            os.flush();
            String resp = readHead(s.getInputStream());
            boolean ok = resp != null && resp.contains(" 200");
            final long ft = total;
            if (l != null) ui.post(() -> l.progress(f.getName(), ft, ft, 0));
            if (l != null) ui.post(() -> l.done(f.getName(), f, ok, ok ? I18n.t("已送达") : I18n.t("对方返回：") + firstLine(resp)));
            return ok;
        } catch (Throwable t) {
            final String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (l != null) ui.post(() -> l.done(f.getName(), f, false, I18n.t("发送失败：") + m));
            return false;
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }

    /** 发一段文字给对方 */
    public boolean sendText(String ip, int port, String text, String peerCode) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, port), 6000);
            s.setSoTimeout(15000);
            byte[] body = (text == null ? "" : text).getBytes("UTF-8");
            String head = "POST /t?code=" + peerCode + " HTTP/1.1\r\nHost: " + ip
                    + "\r\nX-IK-From: " + URLEncoder.encode(safe(myName), "UTF-8")
                    + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + body.length
                    + "\r\nConnection: close\r\n\r\n";
            OutputStream os = s.getOutputStream();
            os.write(head.getBytes("UTF-8"));
            os.write(body);
            os.flush();
            String resp = readHead(s.getInputStream());
            return resp != null && resp.contains(" 200");
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }

    private static String firstLine(String s) {
        if (s == null) return I18n.t("无响应");
        int i = s.indexOf("\r\n");
        return i > 0 ? s.substring(0, i) : s;
    }

    private static String readHead(InputStream in) {
        try {
            StringBuilder sb = new StringBuilder();
            int c, n = 0;
            while ((c = in.read()) >= 0) {
                sb.append((char) c);
                n++;
                if (sb.length() >= 4 && sb.substring(sb.length() - 4).equals("\r\n\r\n")) break;
                if (n > 8192) break;
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    // ───────────────────────── 接收目录 ─────────────────────────

    public File inbox() {
        File d = new File(ctx.getExternalFilesDir("ikshare"), "in");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public List<File> received() {
        List<File> out = new ArrayList<>();
        File[] fs = inbox().listFiles();
        if (fs != null) for (File f : fs) if (f.isFile() && !f.getName().endsWith(".part")) out.add(f);
        Collections.sort(out, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    // ───────────────────────── 5.5.189 未完成的传输 ─────────────────────────

    public static class Pending {
        public String id, name;
        public long got, size;
    }

    /** 列还没传完的分片（.meta 里记着原始文件名和总大小），给界面显示「未完成」 */
    public List<Pending> pending() {
        List<Pending> out = new ArrayList<>();
        try {
            File d = partsDir();
            File[] fs = d.listFiles();
            if (fs == null) return out;
            for (File m : fs) {
                if (!m.getName().endsWith(".meta")) continue;
                String[] a = metaRead(m);
                if (a == null || a.length < 2) continue;
                Pending p = new Pending();
                p.id = m.getName().substring(0, m.getName().length() - 5);
                p.name = a[0].trim();
                p.size = parseLong(a[1], 0);
                File part = new File(d, p.id + ".part");
                List<String> offs = metaOffsets(m);
                java.util.Set<Long> uniq = new java.util.HashSet<>();
                for (String o : offs) {
                    long off = parseLong(o, -1);
                    if (off >= 0) uniq.add(off);
                }
                long got = 0;
                for (Long off : uniq) got += Math.min(2L * 1024 * 1024, Math.max(0, p.size - off));
                p.got = Math.min(got, p.size > 0 ? p.size : got);
                if (part.length() == 0 && got == 0) continue;
                out.add(p);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 清掉所有未完成分片（连 .part 一起删） */
    public void clearPending() {
        try {
            File[] fs = partsDir().listFiles();
            if (fs != null) for (File f : fs) f.delete();
        } catch (Throwable ignored) {}
    }


    // ───────────────────────── HTTP 处理 ─────────────────────────

    private void handle(Socket s, L l) {
        try {
            s.setSoTimeout(15000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            // 读请求行 + 头：按字节读到 \r\n\r\n。5.5.188 改成字节级读取——原来的 BufferedReader
            // 会预读 8KB，把紧跟在头后面的 body 开头几个 KB 吞进它自己的缓冲里，分片精确长度就读不满。
            String headBlock = readHeadBlock(in);
            if (headBlock == null || headBlock.isEmpty()) { s.close(); return; }
            String[] headLines = headBlock.split("\r\n");
            String[] parts = headLines[0].split(" ");
            if (parts.length < 2) { s.close(); return; }
            String method = parts[0];
            String path = parts[1];
            // v5.5.196：Content-Length 必须用 long。以前是 int，超过 2GB 的整文件上传
            // 会溢出成负数，接收端进度显示负数、结束条件也永远不成立。
            long lenL = 0;
            for (int hi = 1; hi < headLines.length; hi++) {
                String lh = headLines[hi];
                if (lh.toLowerCase(Locale.US).startsWith("content-length:")) {
                    lenL = parseLong(lh.substring(15).trim(), 0);
                }
            }
            if (lenL < 0) lenL = 0;
            final int len = (int) Math.min(lenL, Integer.MAX_VALUE);
            // 5.5.201：把发送方设备名记下来，接收端能显示「来自 xxx」，不用猜是谁推的
            // 5.5.202：网页端（浏览器上传）没有这个头，以前空白一片；现在至少写清是浏览器来的
            boolean hasFrom = false, hasUA = false;
            for (int hi = 1; hi < headLines.length; hi++) {
                String lh = headLines[hi];
                String low = lh.toLowerCase(Locale.US);
                if (low.startsWith("x-ik-from:")) {
                    try { lastFrom = URLDecoder.decode(lh.substring(10).trim(), "UTF-8"); hasFrom = true; } catch (Throwable ignored) {}
                } else if (low.startsWith("user-agent:")) {
                    hasUA = true;
                }
            }
            if (!hasFrom && hasUA && (lastFrom == null || lastFrom.isEmpty())) lastFrom = I18n.t("浏览器");
            String peerIp = "?";
            try {
                java.net.InetAddress ad = s.getInetAddress();
                if (ad != null && ad.getAddress() != null) peerIp = ad.getHostAddress();
            } catch (Throwable ignored) {}
            String pathOnly = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            String query = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";

            if (pathOnly.startsWith("/s/")) {
                // 网页端正式入口：/s/<token> 校验 token
                String tk = pathOnly.substring(3);
                if (!tk.equals(token)) {
                    send(out, 403, "text/html; charset=utf-8", pageErr(I18n.t("会话已失效，让对方重新出码")).getBytes("UTF-8"));
                    return;
                }
                send(out, 200, "text/html; charset=utf-8", pageMain().getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/")) {
                // v5.5.200：以前根路径直接把带配对码的页面发出去，同一 WiFi 谁打开
                // http://ip:端口/ 都能拿到码，再调 /list /d 把接收箱拖走——197 加的配对码校验等于白加。
                // 现在根路径只给一个「输配对码」的空页，码对不上什么都不返回。
                String q = param(query, "code");
                if (q != null && q.equals(code)) {
                    send(out, 200, "text/html; charset=utf-8", pageMain().getBytes("UTF-8"));
                    return;
                }
                send(out, 200, "text/html; charset=utf-8", pageAsk().getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/g")) {
                // 输码换正式链接（只回一个本机相对路径，不回 token 以外的任何东西）
                if (gateBlocked(peerIp)) { send(out, 429, "text/plain; charset=utf-8", "too many tries".getBytes("UTF-8")); return; }
                if (!codeOKFor(peerIp, query)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
                send(out, 200, "text/plain; charset=utf-8", ("/s/" + token).getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/i")) {
                String json = "{\"name\":\"" + esc(myName) + "\",\"model\":\"" + esc(Build.MODEL == null ? "" : Build.MODEL)
                        + "\",\"sdk\":" + Build.VERSION.SDK_INT + ",\"port\":" + PORT + "}";
                send(out, 200, "application/json; charset=utf-8", json.getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/list")) {
                // v5.5.197：以前同一 WiFi 谁都能列出并下载接收箱里的文件，现在要配对码
                if (gateBlocked(peerIp)) { send(out, 429, "text/plain; charset=utf-8", "too many tries".getBytes("UTF-8")); return; }
                if (!codeOKFor(peerIp, query)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
                StringBuilder sb = new StringBuilder("[");
                List<File> fs = received();
                for (int i = 0; i < fs.size(); i++) {
                    if (i > 0) sb.append(',');
                    File f = fs.get(i);
                    sb.append("{\"n\":\"").append(esc(f.getName())).append("\",\"s\":").append(f.length())
                      .append(",\"t\":").append(f.lastModified())
                      .append(",\"u\":\"/d?f=").append(URLEncoder.encode(f.getName(), "UTF-8"))
                      .append("&code=").append(code).append("\"}");
                }
                sb.append(']');
                send(out, 200, "application/json; charset=utf-8", sb.toString().getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/d")) {
                if (gateBlocked(peerIp)) { send(out, 429, "text/plain; charset=utf-8", "too many tries".getBytes("UTF-8")); return; }
                if (!codeOKFor(peerIp, query)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
                String name = param(query, "f");
                // v5.5.196：以前 new File(inbox(), "../../databases/xx") 能读到 App 私有目录里的任意文件，
                // 同一 WiFi 谁扫到端口都能拖。现在只允许 inbox 里的直接文件。
                File f = safeInboxFile(name);
                if (f == null || !f.isFile()) { send(out, 404, "text/plain; charset=utf-8", "no such file".getBytes("UTF-8")); return; }
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: "
                        + f.length() + "\r\nContent-Disposition: attachment; filename=\"" + asciiName(f.getName())
                        + "\"; filename*=UTF-8''" + URLEncoder.encode(f.getName(), "UTF-8").replace("+", "%20")
                        + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
                FileInputStream fi = new FileInputStream(f);
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = fi.read(b)) > 0) out.write(b, 0, n);
                fi.close();
                out.flush();
                return;
            }
            // ── 5.5.188 分片通道：/c?act=stat | chunk | finish ──
            if (pathOnly.equals("/c")) {
                String c = param(query, "code");
                if (!allowReceive) { send(out, 403, "text/plain; charset=utf-8", "not receiving".getBytes("UTF-8")); return; }
                if (gateBlocked(peerIp)) { send(out, 429, "text/plain; charset=utf-8", "too many tries".getBytes("UTF-8")); return; }
                if (code == null || !code.equals(c)) {
                    gateFail(peerIp);
                    send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return;
                }
                gatePass(peerIp);
                String act = param(query, "act");
                String id = param(query, "id");
                if (id == null || !id.matches("[0-9a-fA-F]{4,40}")) {
                    send(out, 400, "text/plain; charset=utf-8", "bad id".getBytes("UTF-8")); return;
                }
                File part = new File(partsDir(), id + ".part");
                File meta = new File(partsDir(), id + ".meta");

                if ("stat".equals(act)) {
                    // 5.5.203：先看空间，收不下就直接回绝，别等传到 99% 再写失败
                    String refuse = spaceRefuse(parseLong(param(query, "size"), -1));
                    if (refuse != null) {
                        send(out, 507, "text/plain; charset=utf-8", refuse.getBytes("UTF-8"));
                        return;
                    }
                    // v5.5.200：只回 offset 不算数。同名不同内容（改过的文件、换过的照片）
                    // 会被当成「这片已经收了」直接跳过，等 finish 校验不符才报 409，整份白传。
                    // 现在先比 size + 指纹，对不上就把旧分片清掉，让对方从头传。
                    long qSize = parseLong(param(query, "size"), -1);
                    String qSha = param(query, "sha");
                    if (meta.isFile()) {
                        String[] mm = metaRead(meta);
                        long mSize = (mm == null || mm.length < 2) ? -1 : parseLong(mm[1], -1);
                        String mSha = (mm == null || mm.length < 3) ? "" : mm[2].trim();
                        boolean sameSize = qSize <= 0 || mSize <= 0 || qSize == mSize;
                        boolean sameSha = qSha == null || qSha.isEmpty() || mSha.isEmpty()
                                || qSha.equalsIgnoreCase(mSha);
                        if (!sameSize || !sameSha) {
                            part.delete();
                            meta.delete();
                            recvBytes.remove(id);
                            recvOffs.remove(id);
                        }
                    }
                    // 5.6.82：.meta 还在但 .part 已经不在了（被清理 / 被删 / 上次落盘失败），
                    // 以前照样把 .meta 里的 offset 全回给对方——对方以为「这片已收」直接跳过，
                    // 最后 finish 报 size/404，整份白传一遍。现在这种情况按「一片都没收」处理。
                    if (meta.isFile() && !part.isFile()) {
                        meta.delete();
                        recvBytes.remove(id);
                        recvOffs.remove(id);
                    }
                    java.util.Set<Long> have = recvSet(id, meta);
                    List<Long> offs = new ArrayList<>(have);
                    java.util.Collections.sort(offs);
                    StringBuilder sb = new StringBuilder("OK ").append(offs.size());
                    if (!offs.isEmpty()) {
                        sb.append('\n');
                        for (int i = 0; i < offs.size(); i++) {
                            if (i > 0) sb.append(',');
                            sb.append(offs.get(i));
                        }
                    }
                    send(out, 200, "text/plain; charset=utf-8", sb.toString().getBytes("UTF-8"));
                    return;
                }
                if ("chunk".equals(act) && method.equals("POST")) {
                    String nm = param(query, "name");
                    if (nm == null || nm.isEmpty()) nm = "file_" + System.currentTimeMillis();
                    nm = new File(nm).getName();                     // 防目录穿越
                    long size = parseLong(param(query, "size"), 0);
                    String sha = param(query, "sha");
                    long off = parseLong(param(query, "off"), -1);
                    if (off < 0 || len <= 0) {
                        send(out, 400, "text/plain; charset=utf-8", "bad range".getBytes("UTF-8")); return;
                    }
                    // 5.6.82：以前不校验 off/len 和声明的大小。对端（或写错的客户端）报一个
                    // 巨大的 offset 就能让 raf.seek 把 .part 撑成稀疏大文件，占满存储；
                    // 声明 10MB 却推 4GB 也照收。现在越界直接 400。
                    if (size > 0 && (off >= size || len > size - off)) {
                        send(out, 400, "text/plain; charset=utf-8", "bad range".getBytes("UTF-8")); return;
                    }
                    if (len > 64 * 1024 * 1024) {
                        send(out, 413, "text/plain; charset=utf-8", "chunk too large".getBytes("UTF-8")); return;
                    }
                    if (!meta.isFile()) metaWrite(meta, nm + "\t" + size + "\t" + (sha == null ? "" : sha));
                    java.io.RandomAccessFile raf = new java.io.RandomAccessFile(part, "rw");
                    long written = 0;
                    long paceT0 = System.currentTimeMillis();
                    long limitHere = recvLimitKB;
                    try {
                        raf.seek(off);
                        byte[] buf = new byte[64 * 1024];
                        long left = len;
                        while (left > 0) {
                            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n <= 0) break;
                            raf.write(buf, 0, n);
                            left -= n;
                            written += n;
                            pace(written, paceT0, limitHere);
                        }
                    } finally {
                        try { raf.close(); } catch (Throwable ignored) {}
                    }
                    if (written != len) {
                        // 这片没收满（对方断线 / 超时），不能记成已完成，否则续传会留一个洞
                        send(out, 500, "text/plain; charset=utf-8", ("short:" + written).getBytes("UTF-8"));
                        return;
                    }
                    java.util.Set<Long> haveSet = recvSet(id, meta);
                    boolean dup = haveSet.contains(off);
                    if (!dup) {
                        haveSet.add(off);
                        metaAppend(meta, String.valueOf(off));
                    }
                    final String pn = nm;
                    final long psz = size;
                    final java.util.concurrent.atomic.AtomicLong cnt = recvCounter(id);
                    if (!dup) cnt.addAndGet(written);
                    final long cd = cnt.get();
                    if (l != null) {
                        // 每 ~512KB 回一次，末片一定回一次，接收端进度条才会动
                        boolean tick = (cd / (512 * 1024)) != ((cd - written) / (512 * 1024));
                        if (tick || (psz > 0 && cd >= psz)) {
                            ui.post(() -> l.progress(pn, psz > 0 ? Math.min(cd, psz) : cd, psz, 0));
                        }
                    }
                    send(out, 200, "text/plain; charset=utf-8", "ok".getBytes("UTF-8"));
                    return;
                }
                if ("finish".equals(act)) {
                    String[] m = metaRead(meta);
                    String wantSha = (m == null || m.length < 3) ? "" : m[2].trim();
                    String nm = (m == null || m[0].trim().isEmpty()) ? ("file_" + System.currentTimeMillis()) : m[0].trim();
                    long wantSize = (m == null) ? -1 : parseLong(m[1], -1);
                    if (!part.isFile()) { send(out, 404, "text/plain; charset=utf-8", "no part".getBytes("UTF-8")); return; }
                    if (wantSize > 0 && part.length() != wantSize) {
                        // 大小不够说明还有片没到，保留 .part 让对方续传
                        send(out, 409, "text/plain; charset=utf-8", ("size:" + part.length()).getBytes("UTF-8"));
                        return;
                    }
                    // 5.6.85：只有 64 位十六进制（真 sha256）才做整份内容校验。
                    // 网页端传的是「采样指纹」（几 KB 头中尾算出来的 8 位），只用于
                    // 区分同名不同内容、决定分片目录，跟整份 sha256 永远不相等——
                    // 以前拿它去比，网页端传完必被当成脏数据删掉。
                    // 顺带省掉一次整份读盘：网页端大文件不用再为了校验重读一遍。
                    boolean fullSha = wantSha != null && wantSha.matches("[0-9a-fA-F]{64}");
                    String got = fullSha ? sha256(part) : "";
                    if (fullSha && !wantSha.equalsIgnoreCase(got)) {
                        // 指纹不符：这份脏数据直接作废，不用半截文件糊弄人
                        part.delete(); meta.delete();
                        send(out, 409, "text/plain; charset=utf-8", ("sha:" + got).getBytes("UTF-8"));
                        return;
                    }
                    recvBytes.remove(id);
                    recvOffs.remove(id);
                    File dst = new File(inbox(), nm);
                    int seq = 1;
                    while (dst.exists()) {
                        int dot = nm.lastIndexOf('.');
                        String base = dot > 0 ? nm.substring(0, dot) : nm;
                        String ext = dot > 0 ? nm.substring(dot) : "";
                        dst = new File(inbox(), base + "(" + (seq++) + ")" + ext);
                    }
                    boolean ok = part.renameTo(dst);
                    meta.delete();
                    final String fn = dst.getName();
                    final File ff = dst;
                    final long sz = dst.length();
                    final boolean fok = ok;
                    final boolean fpOk = fullSha;
                    if (l != null) ui.post(() -> l.done(fn, ff, fok,
                            fok ? I18n.t("已收到 ") + RemoteFiles.human(sz)
                                    + I18n.t(fpOk ? "（指纹校验通过）" : "（网页上传）")
                                : I18n.t("落盘失败")));
                    send(out, 200, "text/plain; charset=utf-8", (ok ? "ok" : "rename fail").getBytes("UTF-8"));
                    return;
                }
                send(out, 404, "text/plain; charset=utf-8", "bad act".getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/t") && method.equals("POST")) {
                String c = param(query, "code");
                // v5.5.197：以前只校验配对码，不校验「是否在接收」——点了停止接收，
                // 别人照样能把文字塞进接收箱。
                if (!allowReceive) { send(out, 403, "text/plain", "not receiving".getBytes("UTF-8")); return; }
                if (!code.equals(c)) { send(out, 403, "text/plain", "bad code".getBytes("UTF-8")); return; }
                if (len > 1024 * 1024) { send(out, 413, "text/plain", "too large".getBytes("UTF-8")); return; }
                byte[] body = readBody(in, len);
                String text = new String(body, "UTF-8");
                File f = new File(inbox(), I18n.t("文本_") + System.currentTimeMillis() + ".txt");
                FileOutputStream fo = new FileOutputStream(f);
                fo.write(body); fo.close();
                final String t2 = text;
                if (l != null) ui.post(() -> l.done(f.getName(), f, true, I18n.t("收到文本 ") + t2.length() + I18n.t(" 字")));
                send(out, 200, "text/plain; charset=utf-8", "ok".getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/u") && method.equals("POST")) {
                String c = param(query, "code");
                if (!allowReceive) { send(out, 403, "text/plain", "not receiving".getBytes("UTF-8")); return; }
                if (!code.equals(c)) { send(out, 403, "text/plain", "bad code".getBytes("UTF-8")); return; }
                String name = param(query, "name");
                if (name == null || name.isEmpty()) name = "file_" + System.currentTimeMillis();
                name = new File(name).getName();  // 防目录穿越
                name = clipName(name);            // 5.6.58 超长名截断，否则落盘直接抛异常
                File part = new File(inbox(), name + ".part");
                File dst = new File(inbox(), name);
                int seq = 1;
                while (dst.exists()) {
                    int dot = name.lastIndexOf('.');
                    String base = dot > 0 ? name.substring(0, dot) : name;
                    String ext = dot > 0 ? name.substring(dot) : "";
                    dst = new File(inbox(), base + "(" + (seq++) + ")" + ext);
                    part = new File(inbox(), dst.getName() + ".part");
                }
                FileOutputStream fo = new FileOutputStream(part);
                byte[] buf = new byte[64 * 1024];
                final int flen = len;
                long done = 0;
                long paceT0 = System.currentTimeMillis();
                long limitHere = recvLimitKB;
                int n;
                while ((n = in.read(buf)) > 0) {
                    fo.write(buf, 0, n);
                    done += n;
                    pace(done, paceT0, limitHere);
                    if (l != null && done % (256 * 1024) < buf.length) {
                        final long fd = done;
                        final String fn = dst.getName();
                        ui.post(() -> l.progress(fn, fd, flen, 0));
                    }
                    if (len > 0 && done >= len) break;
                }
                fo.flush(); fo.close();
                boolean ok = part.renameTo(dst);
                final String fn = dst.getName();
                final File ff = dst;
                final long size = dst.length();
                if (l != null) ui.post(() -> l.done(fn, ff, ok, ok ? I18n.t("已收到 ") + RemoteFiles.human(size) : I18n.t("落盘失败")));
                send(out, 200, "text/plain; charset=utf-8", (ok ? "ok" : "rename fail").getBytes("UTF-8"));
                return;
            }
            send(out, 404, "text/plain; charset=utf-8", "not found".getBytes("UTF-8"));
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] readBody(InputStream in, int len) throws IOException {
        if (len <= 0) return new byte[0];
        byte[] b = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n <= 0) break;
            off += n;
        }
        return b;
    }

    private static void send(OutputStream out, int code, String type, byte[] body) throws IOException {
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "ERR") + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return def; }
    }

    private static String param(String query, String key) {
        if (query == null || query.isEmpty()) return null;
        for (String kv : query.split("&")) {
            int i = kv.indexOf('=');
            if (i <= 0) continue;
            if (kv.substring(0, i).equals(key)) {
                try { return URLDecoder.decode(kv.substring(i + 1), "UTF-8"); } catch (Throwable t) { return kv.substring(i + 1); }
            }
        }
        return null;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }

    // ───────────────────────── 网页端（免装接收） ─────────────────────────

    private String pageErr(String msg) {
        return "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<body style='background:#0b1220;color:#e5eefb;font:16px/1.6 -apple-system,sans-serif;padding:40px'>"
                + I18n.t("<h2 style='color:#22d3ee'>IK 快传</h2><p>") + escHtml(msg) + "</p></body>";
    }

    /** v5.5.200：根路径只给这张「输配对码」的空页，页面里不带任何码、不带 token */
    private String pageAsk() {
        String nm = escHtml(myName);
        return "<!doctype html><html><head><meta charset=utf-8>"
                + "<meta name=viewport content='width=device-width,initial-scale=1,viewport-fit=cover'>"
                + I18n.t("<title>IK 快传</title><style>")
                + "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;"
                + "background:radial-gradient(120% 80% at 50% 0%,#14233c 0%,#070b14 60%);color:#e8f1ff;"
                + "font:15px/1.6 -apple-system,BlinkMacSystemFont,'PingFang SC','Microsoft YaHei',sans-serif;padding:24px}"
                + ".box{width:100%;max-width:340px;background:rgba(255,255,255,.055);border:1px solid rgba(120,200,255,.18);"
                + "border-radius:20px;padding:22px;backdrop-filter:blur(14px)}"
                + "h1{font-size:18px;margin:0 0 4px}"
                + ".s{color:#8aa4c4;font-size:12.5px;margin-bottom:16px}"
                + "input{width:100%;box-sizing:border-box;background:rgba(0,0,0,.35);border:1px solid rgba(120,200,255,.22);"
                + "border-radius:13px;padding:13px 14px;color:#fff;font-size:20px;letter-spacing:6px;text-align:center}"
                + "button{width:100%;margin-top:12px;appearance:none;border:0;border-radius:13px;padding:13px;"
                + "font-size:15px;font-weight:600;color:#04121c;background:linear-gradient(135deg,#67e8f9,#22d3ee)}"
                + ".e{color:#fca5a5;font-size:12.5px;margin-top:10px;min-height:18px}"
                + "</style></head><body><div class=box>"
                + "<h1>" + nm + I18n.t(" 的接收箱</h1>")
                + I18n.t("<div class=s>输入手机「接收」页上那 6 位配对码</div>")
                + "<input id=c inputmode=numeric maxlength=6 autocomplete=off placeholder='······'>"
                + I18n.t("<button onclick=g()>进入</button><div class=e id=e></div>")
                + I18n.t("<div class=s style='margin:14px 0 0'>码不对打不开，本页不含任何会话信息。</div></div>")
                + "<script>function g(){var v=document.getElementById('c').value.trim();"
                + "fetch('/g?code='+encodeURIComponent(v)).then(function(r){"
                + "if(r.ok)return r.text();throw 0}).then(function(t){"
                + I18n.t("if(t.indexOf('/s/')===0)location.href=t;else document.getElementById('e').textContent='码不对';")
                + I18n.t("}).catch(function(){document.getElementById('e').textContent='码不对，或对方已停止接收'})}")
                + "document.getElementById('c').addEventListener('keydown',function(e){if(e.key==='Enter')g()})"
                + "</script></body></html>";
    }

    /** HTML 转义（网页端拼字符串用；esc() 是 JSON 转义，不能顶替这个） */
    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /**
     * 5.5.202：网页端整页重做。
     *
     * 上一版是多段 Java 字符串拼出来的 JS，5.5.200 往里加 escHtml/etaTxt 时把两个函数
     * 拼进了 human() 的函数体里 —— 结果 etaTxt / h 在外层全是未定义，
     * 一点上传 paint() 就抛 ReferenceError，收到的文件列表也渲染不出来，网页端等于不能用。
     * 现在页面整体搬到 assets/ikshare_web.html，只用两个占位符替换，语法可读、可单独校验。
     */
    private String pageMain() {
        String html = assetText("ikshare_web.html");
        if (html == null || html.isEmpty()) {
            // 资源缺失时的兜底，至少别白屏
            return pageErr(I18n.t("网页端资源缺失，请在 App 内重新发送或直接用 IK 互传"));
        }
        return html.replace("{{CODE}}", jsStr(code))
                   .replace("{{NAME}}", escHtml(myName));
    }

    private String assetText(String name) {
        android.content.res.AssetManager am = ctx.getAssets();
        java.io.InputStream in = null;
        try {
            in = am.open(name);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 塞进 JS 单引号字符串里的转义：引号、反斜杠、换行，以及 </script> 的尖括号 */
    private static String jsStr(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') b.append("\\\\");
            else if (c == '\'') b.append("\\'");
            else if (c == '"') b.append("\\\"");
            else if (c == '<') b.append("\\x3C");
            else if (c == '>') b.append("\\x3E");
            else if (c == '\n') b.append("\\n");
            else if (c == '\r') { /* 丢掉 */ }
            else b.append(c);
        }
        return b.toString();
    }

    // ───────────────────────── 记录 ─────────────────────────

    /**
     * 5.6.84：给记录行打一个和语言无关的方向标记。
     *
     * 以前「发出 / 收到」是靠记录正文里有没有「发送给」「发了」这种中文词判断的，
     * 而正文本身是写入当时按界面语言翻译过的——切到英文之后再回来看记录，
     * 老的中文行还在、新写的是 "Sent to"，于是「共 N 条 · 发出 X · 收到 Y」
     * 和「只发出 / 只收到」两个筛选全乱：中文行被算成收到，英文行被算成发出。
     *
     * 现在把标记插在时间后面（"MM-dd HH:mm [S] …"），位置固定、和语言无关，
     * 时间前缀仍然是前 11 个字符，显示时把标记剥掉。老记录没有标记，按原来的办法兜底。
     */
    static final String TAG_OUT = "[S] ";
    static final String TAG_IN = "[R] ";

    private static String tagDir(String line, boolean out) {
        if (line == null) return null;
        String tag = out ? TAG_OUT : TAG_IN;
        // 前 12 个字符是 "MM-dd HH:mm "，标记插在这之后；不认识的格式就把标记放最前面
        if (line.length() > 12 && line.charAt(2) == '-' && line.charAt(5) == '-') {
            return line.substring(0, 12) + tag + line.substring(12);
        }
        return tag + line;
    }

    /** 发出/收到的记录（方向写死在行里，不随界面语言变） */
    public void saveRecord(String line, boolean out) {
        saveRecord(tagDir(line, out));
    }

    public void saveRecordFile(String line, File f, boolean out) {
        saveRecordFile(tagDir(line, out), f);
    }

    /** 带文件路径的记录：记录页点一行就能打开当时那个文件（v5.5.200） */
    public void saveRecordFile(String line, File f) {
        if (f == null) { saveRecord(line); return; }
        try {
            saveRecord(line + "\t" + f.getAbsolutePath());
        } catch (Throwable t) {
            saveRecord(line);
        }
    }

    /** 5.5.203：记录页能一键清空 */
    public void clearRecords() {
        try {
            File f = new File(ctx.getExternalFilesDir("ikshare"), "history.txt");
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    public void saveRecord(String line) {
        try {
            File f = new File(ctx.getExternalFilesDir("ikshare"), "history.txt");
            String old = "";
            if (f.isFile() && f.length() < 64 * 1024) {
                byte[] b = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                in.read(b); in.close();
                old = new String(b, "UTF-8");
            }
            String[] lines = old.split("\n");
            StringBuilder sb = new StringBuilder(line).append('\n');
            int keep = 0;
            for (int i = lines.length - 1; i >= 0 && keep < 49; i--) {
                if (lines[i].trim().isEmpty()) continue;
                sb.append(lines[i]).append('\n');
                keep++;
            }
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    public List<String> records() {
        List<String> out = new ArrayList<>();
        try {
            File f = new File(ctx.getExternalFilesDir("ikshare"), "history.txt");
            if (!f.isFile()) return out;
            byte[] b = new byte[(int) Math.min(f.length(), 64 * 1024)];
            FileInputStream in = new FileInputStream(f);
            in.read(b); in.close();
            for (String s : new String(b, "UTF-8").split("\n")) if (!s.trim().isEmpty()) out.add(s);
        } catch (Throwable ignored) {}
        return out;
    }

    /** 供 UI 显示本机在哪个网段（判断三档链路走到哪一档） */
    public String linkState() {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 23) {
                Network an = cm.getActiveNetwork();
                LinkProperties lp = an == null ? null : cm.getLinkProperties(an);
                if (lp != null) for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof java.net.Inet4Address) return I18n.t("同 WiFi · ") + a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {}
        String ip = localIp();
        if (ip.startsWith("192.168.49.")) return "Wi-Fi Direct · " + ip;
        if (ip.isEmpty()) return I18n.t("没有可用网络");
        return I18n.t("局域网 · ") + ip;
    }

    // ═════════════════════ 5.5.188：分片 + 指纹 + 续传 ═════════════════════

    /** v5.5.196：分片通道的已收字节，按 id 记；以前只有整文件路径才回调进度，
     *  对方用分片发 1GB 时接收端进度条一直不动，看着像卡死。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>
            recvBytes = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 5.6.82：接收端分片集合放内存。
     *
     * 「这一片收过没有」以前每来一片就把整个 .meta 读一遍再线性 contains：
     * 4GB 的文件按 2MB 切片是 2048 条，6 路并发下等于每秒几百次小文件读 + O(n) 比较，
     * 而且 metaAppend 是 synchronized 的，读写互相排队。现在内存里存一份 Set，
     * 命中就是 O(1)，.meta 仍然照写（进程被杀还能续传），只在必要时才回读。
     */
    private final java.util.Map<String, java.util.Set<Long>> recvOffs =
            new java.util.concurrent.ConcurrentHashMap<>();

    private java.util.Set<Long> recvSet(String id, File meta) {
        java.util.Set<Long> s = recvOffs.get(id);
        if (s != null) return s;
        s = java.util.concurrent.ConcurrentHashMap.newKeySet();
        for (String x : metaOffsets(meta)) {
            long v = parseLong(x, -1);
            if (v >= 0) s.add(v);
        }
        java.util.Set<Long> old = recvOffs.putIfAbsent(id, s);
        return old != null ? old : s;
    }

    private static java.util.concurrent.atomic.AtomicLong recvCounter(String id) {
        java.util.concurrent.atomic.AtomicLong a = recvBytes.get(id);
        if (a == null) {
            a = new java.util.concurrent.atomic.AtomicLong(0);
            java.util.concurrent.atomic.AtomicLong oldA = recvBytes.putIfAbsent(id, a);
            if (oldA != null) a = oldA;
        }
        return a;
    }

    /** v5.5.197：只读接口（列表 / 下载）也要配对码，码不对一律 403 */
    private boolean codeOK(String query) {
        String c = param(query, "code");
        return allowReceive && c != null && code != null && code.equals(c);
    }

    // ───────── 5.5.203：配对码防爆破 ─────────
    // 6 位码只有百万种组合，同一 WiFi 里用脚本每秒试几百次，几分钟就能撞开，
    // 撞开之后 /list /d 能拖走整个接收箱、/c 能往里塞文件。以前这里没有任何限速。
    // 现在按来源 IP 记失败次数：6 次失败锁 1 分钟，再失败翻倍，最多锁 10 分钟；
    // 成功一次立刻清零；10 分钟没再出错也自然清零。
    private final java.util.Map<String, long[]> gate = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean gateBlocked(String ip) {
        long[] st = gate.get(ip);
        if (st == null) return false;
        long now = System.currentTimeMillis();
        if (st[3] > 0 && now - st[3] > 10 * 60 * 1000L) {   // 太久没动，忘掉
            gate.remove(ip);
            return false;
        }
        return st[2] > now;
    }

    private void gateFail(String ip) {
        long now = System.currentTimeMillis();
        long[] st = gate.get(ip);
        if (st == null) { st = new long[]{0, 0, 0, now}; gate.put(ip, st); }
        st[0]++;
        st[3] = now;
        if (st[0] % 6 == 0) {
            st[1] = Math.min(10, Math.max(1, st[1] * (st[1] == 0 ? 1 : 2)));
            if (st[1] == 0) st[1] = 1;
            st[2] = now + st[1] * 60 * 1000L;
        } else if (st[0] == 1) {
            st[1] = 1;
        }
        if (gate.size() > 64) gate.clear();
    }

    private void gatePass(String ip) { gate.remove(ip); }

    /** 带频控的码校验：失败会记一次并拖 220ms，让爆破变得毫无意义 */
    private boolean codeOKFor(String ip, String query) {
        if (gateBlocked(ip)) return false;
        if (codeOK(query)) { gatePass(ip); return true; }
        gateFail(ip);
        try { Thread.sleep(220); } catch (Throwable ignored) {}
        return false;
    }

    // ───────── 5.5.203：接收容量保护 ─────────
    // 以前只要码对上了，对方想把手机塞满就塞满：没有总量上限、不看剩余空间，
    // 传满之后 App 自己写日志、存数据库都会失败。现在先看空间再收。

    private long receiveCapBytes() {
        try {
            int gb = ctx.getSharedPreferences("ikshare_pref", 0).getInt("recv_cap_gb", 0);
            return gb <= 0 ? 0 : gb * 1024L * 1024L * 1024L;
        } catch (Throwable t) { return 0; }
    }

    public long inboxUsed() {
        long n = 0;
        try {
            java.io.File[] fs = inbox().listFiles();
            if (fs != null) for (java.io.File f : fs) if (f.isFile()) n += f.length();
        } catch (Throwable ignored) {}
        return n;
    }

    public long freeSpace() {
        try { return inbox().getUsableSpace(); } catch (Throwable t) { return -1; }
    }

    /** 收这一份之前先判空间；返回 null = 可以收，否则返回给对方的拒绝码 */
    private String spaceRefuse(long size) {
        if (size <= 0) return null;
        long cap = receiveCapBytes();
        if (cap > 0 && inboxUsed() + size > cap) return "FULL " + cap;
        long free = freeSpace();
        if (free > 0 && free < size + size / 8 + 100L * 1024 * 1024) return "NOSPACE " + free;
        return null;
    }

    /** 5.6.58：有些机型/浏览器会把整个路径或超长中文名当文件名发过来，落盘会直接抛异常 */
    private static String clipName(String n) {
        if (n == null || n.isEmpty()) return "file";
        try {
            if (n.getBytes("UTF-8").length <= 180) return n;
        } catch (Throwable ignored) {
            return n.length() <= 60 ? n : n.substring(0, 60);
        }
        int dot = n.lastIndexOf('.');
        String ext = (dot > 0 && n.length() - dot <= 12) ? n.substring(dot) : "";
        String base = dot > 0 ? n.substring(0, dot) : n;
        StringBuilder sb = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < base.length(); ) {
            int cp = base.codePointAt(i);
            int w = new String(Character.toChars(cp)).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (bytes + w > 160) break;
            sb.appendCodePoint(cp);
            bytes += w;
            i += Character.charCount(cp);
        }
        if (sb.length() == 0) sb.append("file");
        return sb + ext;
    }

    /** 只允许 inbox 里的直接子文件，挡掉 ../ 之类的路径 */
    private File safeInboxFile(String name) {
        try {
            if (name == null) return null;
            File in = inbox();
            File f = new File(in, name);
            String base = in.getCanonicalPath() + File.separator;
            String p = f.getCanonicalPath();
            if (!p.startsWith(base)) return null;
            if (p.substring(base.length()).contains(File.separator)) return null;
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 给 Content-Disposition 用的 ASCII 兜底名（中文去掉，主要靠 filename*） */
    private static String asciiName(String n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            sb.append(c < 128 && c != '"' && c != '\\' ? c : '_');
        }
        return sb.toString();
    }

    private File partsDir() {
        File d = new File(ctx.getExternalFilesDir("ikshare"), "parts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 接收限速：KB/s，0 = 不限（设置页可切 2/5/10/20 MB/s） */
    public volatile long recvLimitKB = 0;

    /** 分片缓存总占用上限（5.5.200：以前只按 3 天清，一个 4GB 断点能白占三天） */
    private static final long PARTS_CAP = 2L * 1024 * 1024 * 1024;

    /** 三天没动过的分片缓存清掉，再按总体积从最老的开始删到上限以内 */
    private void purgeParts() {
        try {
            File d = partsDir();
            long now = System.currentTimeMillis();
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) {
                if (now - f.lastModified() > 3L * 24 * 3600 * 1000) f.delete();
            }
            fs = d.listFiles();
            if (fs == null || fs.length == 0) return;
            long sum = 0;
            for (File f : fs) sum += Math.max(0, f.length());
            if (sum <= PARTS_CAP) return;
            java.util.Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (File f : fs) {
                if (sum <= PARTS_CAP) break;
                long len = Math.max(0, f.length());
                if (f.delete()) sum -= len;
            }
        } catch (Throwable ignored) {}
    }

    /** 按限速睡够应睡的时间；limitKB<=0 直接返回 */
    private static void pace(long doneTotal, long startAt, long limitKB) {
        if (limitKB <= 0) return;
        long wantMs = doneTotal * 1000L / (limitKB * 1024L);
        long realMs = System.currentTimeMillis() - startAt;
        long sleep = wantMs - realMs;
        if (sleep > 3 && sleep < 3000) {
            try { Thread.sleep(sleep); } catch (Throwable ignored) {}
        }
    }

    /** 指纹计算进度回调（发送端用来显示「正在算校验指纹 45%」） */
    public interface HP { void onProgress(long done, long total); }

    /** 文件 SHA-256（十六进制小写）；算不出来返回 null，调用方退回整文件通道 */
    public static String sha256(File f) { return sha256(f, null, null); }

    /** v5.5.200：带进度与取消的版本。cancel 一旦置位立刻返回 null，调用方按「已停止」收尾。 */
    public static String sha256(File f, HP hp, java.util.concurrent.atomic.AtomicBoolean cancel) {
        FileInputStream in = null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long total = Math.max(1, f.length());
            in = new FileInputStream(f);
            byte[] b = new byte[128 * 1024];
            long done = 0;
            int n;
            while ((n = in.read(b)) > 0) {
                if (cancel != null && cancel.get()) return null;
                md.update(b, 0, n);
                done += n;
                if (hp != null) hp.onProgress(done, total);
            }
            byte[] dg = md.digest();
            StringBuilder sb = new StringBuilder(64);
            for (byte x : dg) sb.append(String.format(Locale.US, "%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 短 id 用：字符串的 MD5（十六进制小写，32 位，满足 /c 的 id 校验） */
    public static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] dg = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(32);
            for (byte x : dg) sb.append(String.format(Locale.US, "%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return Long.toHexString(System.currentTimeMillis());
        }
    }

    private static void metaWrite(File m, String first) {
        try { FileOutputStream fo = new FileOutputStream(m); fo.write((first + "\n").getBytes("UTF-8")); fo.close(); } catch (Throwable ignored) {}
    }

    private static synchronized void metaAppend(File m, String line) {
        try { FileOutputStream fo = new FileOutputStream(m, true); fo.write((line + "\n").getBytes("UTF-8")); fo.close(); } catch (Throwable ignored) {}
    }

    private static List<String> metaOffsets(File m) {
        List<String> out = new ArrayList<>();
        try {
            if (!m.isFile()) return out;
            byte[] b = new byte[(int) Math.min(m.length(), 1 << 20)];
            FileInputStream in = new FileInputStream(m);
            in.read(b); in.close();
            String[] ls = new String(b, "UTF-8").split("\n");
            for (int i = 1; i < ls.length; i++) {
                String s = ls[i].trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static String[] metaRead(File m) {
        try {
            byte[] b = new byte[(int) Math.min(m.length(), 8192)];
            FileInputStream in = new FileInputStream(m);
            in.read(b); in.close();
            String[] ls = new String(b, "UTF-8").split("\n");
            if (ls.length == 0) return null;
            return ls[0].split("\t");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 按字节读 HTTP 头（读到 \r\n\r\n 为止），不预读 body */
    private static String readHeadBlock(InputStream in) {
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            int c, n = 0;
            while ((c = in.read()) >= 0) {
                bo.write(c);
                n++;
                if (n >= 4) {
                    byte[] a = bo.toByteArray();
                    if (a[n - 4] == '\r' && a[n - 3] == '\n' && a[n - 2] == '\r' && a[n - 1] == '\n') break;
                }
                if (n > 16384) break;
            }
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Throwable t) { return def; }
    }

    /**
     * 5.5.188 发送：先算 SHA-256 当传输指纹，问对方哪些片已经收了（断点续传），
     * 再 4 路并行推分片，最后让对方校验指纹后落盘。
     * 对方是 5.5.187 及更早（没有 /c）→ 自动退回整文件 POST，不会因为版本不一致传不了。
     */
    public boolean sendFileFast(String ip, int port, final File f, String peerCode, final L l) {
        sendCancel.set(false);
        if (f == null || !f.isFile()) {
            if (l != null) ui.post(() -> l.done(f == null ? "?" : f.getName(), f, false, I18n.t("文件不存在")));
            return false;
        }
        final String nm = f.getName();
        final long total = f.length();
        try {
            // v5.5.200：算指纹会给大文件拖十几秒且没法中断。现在分块回进度、随时能停；
            // 设置里勾了「跳过指纹」就直接用 文件名+大小+修改时间 的 MD5 当 id，省掉整份读盘。
            final boolean skipSha = ctx.getSharedPreferences("ikshare_pref", android.content.Context.MODE_PRIVATE)
                    .getBoolean("skip_sha", false);
            String sha;
            if (skipSha) {
                sha = "";
                if (l != null) ui.post(() -> l.log(I18n.t("跳过指纹（快传模式）：") + nm));
            } else {
                if (l != null) ui.post(() -> l.log(I18n.t("正在算校验指纹：") + nm));
                final long[] posted = {-1};
                sha = sha256(f, (d, t) -> {
                    if (sendCancel.get()) return;
                    int pc = t > 0 ? (int) (d * 100 / t) : 0;
                    // 每 5% 或每隔 64MB 报一次，别把主线程刷满
                    if (pc >= posted[0] + 5 || d == t) {
                        posted[0] = pc;
                        if (l != null) ui.post(() -> l.log(I18n.t("正在算校验指纹 ") + pc + "%：" + nm));
                    }
                }, sendCancel);
                if (sha == null) {
                    if (sendCancel.get()) {
                        if (l != null) ui.post(() -> l.done(nm, f, false, I18n.t("已停止（指纹计算阶段）")));
                        return false;
                    }
                    return sendFile(ip, port, f, peerCode, l);
                }
            }
            final String id = sha.isEmpty()
                    ? md5Hex(nm + "|" + total + "|" + f.lastModified())      // 无指纹模式：内容可变但 id 稳定
                    : sha.substring(0, 16);
            final String shaOut = sha;

            String st = httpGet(ip, port, "/c?act=stat&id=" + id + "&code=" + peerCode + "&size=" + total
                    + "&sha=" + shaOut);
            if (st == null || !st.startsWith("OK")) {
                // 5.5.203：对方明确回「空间不够 / 已满」时，别退回整文件通道硬灌
                if (st != null && st.startsWith("NOSPACE")) {
                    long free = parseLong(st.substring(7).trim(), -1);
                    final String m = I18n.t("对方空间不够（剩 ") + (free < 0 ? "?" : RemoteFiles.human(free)) + I18n.t("），先清一下接收箱");
                    if (l != null) ui.post(() -> l.done(nm, f, false, m));
                    return false;
                }
                if (st != null && st.startsWith("FULL")) {
                    long cap = parseLong(st.substring(4).trim(), -1);
                    final String m = I18n.t("对方接收箱已到上限（") + (cap < 0 ? "?" : RemoteFiles.human(cap)) + I18n.t("），先清一下");
                    if (l != null) ui.post(() -> l.done(nm, f, false, m));
                    return false;
                }
                // 旧版对端，退回整文件通道
                return sendFile(ip, port, f, peerCode, l);
            }
            final java.util.Set<Long> doneSet = new java.util.HashSet<>();
            if (st.contains("\n")) {
                for (String x : st.substring(st.indexOf('\n') + 1).split(",")) {
                    String s2 = x.trim();
                    if (s2.isEmpty()) continue;
                    long off = parseLong(s2, -1);
                    if (off >= 0) doneSet.add(off);
                }
            }
            final long CH = 2 * 1024 * 1024;
            final int count = (int) ((total + CH - 1) / CH);
            final java.util.concurrent.atomic.AtomicInteger cur = new java.util.concurrent.atomic.AtomicInteger(0);
            final java.util.concurrent.atomic.AtomicLong sent = new java.util.concurrent.atomic.AtomicLong(0);
            final java.util.concurrent.atomic.AtomicBoolean bad = new java.util.concurrent.atomic.AtomicBoolean(false);
            // v5.5.196：失败的分片先记下来，全部线程跑完后单路补传，不再一片失败就整批判死
            final java.util.concurrent.ConcurrentLinkedQueue<Long> failed =
                    new java.util.concurrent.ConcurrentLinkedQueue<>();
            for (Long off : doneSet) sent.addAndGet(Math.min(CH, total - off));
            final long already = sent.get();
            if (already > 0 && l != null) {
                ui.post(() -> l.log(I18n.t("接着上次传：已有 ") + (already * 100 / Math.max(1, total)) + I18n.t("%，只补剩下的")));
            }

            // 5.5.190：起始档按文件大小给（小文件 2 路足够，大文件 4 路），之后按实测速度自动升降
            final int lanes0 = total < 8L * 1024 * 1024 ? 2 : 4;
            final int MAXL = 6;
            final java.util.concurrent.Semaphore lanes =
                    new java.util.concurrent.Semaphore(lanes0, true);
            final java.util.concurrent.atomic.AtomicInteger laneNow =
                    new java.util.concurrent.atomic.AtomicInteger(lanes0);
            final java.util.concurrent.atomic.AtomicInteger ctrlHeld =
                    new java.util.concurrent.atomic.AtomicInteger(0);
            lastLanes = lanes0;
            if (l != null) {
                final int l0 = lanes0;
                ui.post(() -> l.log(I18n.t("并发 ") + l0 + I18n.t(" 路（按实测速度自动升降，最慢降到 1 路）")));
            }

            final AtomicBoolean stopRep = new AtomicBoolean(false);
            Thread rep = new Thread(() -> {
                long last = already, lastT = System.currentTimeMillis();
                final long t0 = lastT;
                long lastAdj = 0;
                while (!stopRep.get()) {
                    try { Thread.sleep(300); } catch (Throwable ignored) {}
                    long now = System.currentTimeMillis();
                    long d = sent.get();
                    double mb = (d - last) / 1048576.0 / Math.max(0.001, (now - lastT) / 1000.0);
                    last = d; lastT = now;
                    final long fd = d;
                    final double fm = mb;
                    if (l != null) ui.post(() -> l.progress(nm, Math.min(fd, total), total, fm));
                    // 自适应：1.2 秒后才开始判断，之后每 1.5 秒最多调一档，避免来回抖
                    if (now - t0 > 1200 && now - lastAdj > 1500 && !sendCancel.get()) {
                        int tn = laneNow.get();
                        int want = tn;
                        if (mb < 0.8) want = 1;
                        else if (mb < 1.6) want = Math.min(tn, 2);
                        else if (mb > 9.0) want = MAXL;
                        else if (mb > 5.0) want = Math.max(tn, 4);
                        if (want != tn && rebalance(lanes, ctrlHeld, tn, want)) {
                            laneNow.set(want);
                            lastLanes = want;
                            lastAdj = now;
                            final int w2 = want;
                            final double fmb = mb;
                            if (l != null) ui.post(() -> l.log(String.format(Locale.US,
                                    I18n.t("并发调到 %d 路（实测 %.1f MB/s）"), w2, fmb)));
                        } else if (want != tn) {
                            lastAdj = now;   // 这次没调成，等下一轮再说
                        }
                    }
                }
            });
            rep.setDaemon(true);
            rep.start();

            final int fport = port;
            final String fcode = peerCode;
            final String fip = ip;
            Thread[] ts = new Thread[MAXL];
            for (int i = 0; i < MAXL; i++) {
                ts[i] = new Thread(() -> {
                    while (!bad.get() && !sendCancel.get()) {
                        while (sendPaused.get() && !sendCancel.get() && !bad.get()) {
                            try { Thread.sleep(200); } catch (Throwable ignored) {}
                        }
                        if (sendCancel.get() || bad.get()) return;
                        boolean got = false;
                        try {
                            got = lanes.tryAcquire(400, java.util.concurrent.TimeUnit.MILLISECONDS);
                        } catch (Throwable ignored) {}
                        if (!got) continue;                      // 降档了，先等着别抢片
                        try {
                            if (bad.get() || sendCancel.get()) return;
                            int idx = cur.getAndIncrement();
                            if (idx >= count) return;
                            long off = (long) idx * CH;
                            int here = (int) Math.min(CH, total - off);
                            if (here <= 0 || doneSet.contains(off)) continue;
                            boolean okc = false;
                            for (int attempt = 0; attempt < 3 && !okc && !sendCancel.get(); attempt++) {
                                if (attempt > 0) {
                                    try { Thread.sleep(attempt == 1 ? 400 : 1200); } catch (Throwable ignored) {}
                                }
                                okc = postChunk(fip, fport, f, off, here, total, id, nm, shaOut, fcode);
                            }
                            if (!okc) {
                                failed.add(off);
                                return;
                            }
                            sent.addAndGet(here);
                        } finally {
                            lanes.release();
                        }
                    }
                });
                ts[i].setDaemon(true);
                ts[i].start();
            }
            for (Thread t : ts) t.join();

            // 5.6.82：真 bug。工作线程只要有一片三次都失败就 return 退出循环，
            // 六路全退出时 cur 还没走到头——剩下的分片既没传、也不在 failed 里，
            // 收尾补传自然补不到，最后 finish 拿大小/指纹一对就报「对方没确认」，
            // 用户看到的就是「传到 100% 却说失败，重发还得重来」。
            // 现在把「没被任何线程取到的分片」全部算进待补清单。
            if (!sendCancel.get() && cur.get() < count) {
                for (int idx = Math.max(0, cur.get()); idx < count; idx++) {
                    long off = (long) idx * CH;
                    if (!doneSet.contains(off)) failed.add(off);
                }
                if (l != null) {
                    final int left = count - Math.max(0, cur.get());
                    ui.post(() -> l.log(I18n.t("线程提前退出，还有 ") + left + I18n.t(" 片没发，已并入补传清单")));
                }
            }
            if (!sendCancel.get() && !failed.isEmpty()) {
                final int nfail = failed.size();
                if (l != null) ui.post(() -> l.log(nfail + I18n.t(" 片没传上，正在单路补传")));
                java.util.List<Long> again = new java.util.ArrayList<>(failed);
                failed.clear();
                for (Long o : again) {
                    if (sendCancel.get()) break;
                    int here2 = (int) Math.min(CH, total - o);
                    boolean okc2 = false;
                    for (int a = 0; a < 3 && !okc2 && !sendCancel.get(); a++) {
                        // 5.6.82：只有重试才退避，第一次直接发——原来补传每条都先睡 300ms，
                        // 几十片要白等十几秒，看起来像「卡在 99%」。
                        if (a > 0) {
                            try { Thread.sleep(a == 1 ? 300 : 1200); } catch (Throwable ignored) {}
                        }
                        okc2 = postChunk(fip, fport, f, o, here2, total, id, nm, shaOut, fcode);
                    }
                    if (okc2) sent.addAndGet(here2); else failed.add(o);
                }
            }
            if (!failed.isEmpty() && !sendCancel.get()) bad.set(true);
            stopRep.set(true);

            if (sendCancel.get()) {
                if (l != null) ui.post(() -> l.log(I18n.t("已停止：") + nm + I18n.t("（已传的分片留在对方那边，重发同一个文件能接着传）")));
                if (l != null) ui.post(() -> l.done(nm, f, false, I18n.t("已停止 · 已传分片保留，重发可续")));
                return false;
            }
            if (bad.get()) {
                if (l != null) ui.post(() -> l.done(nm, f, false, I18n.t("中途断了，进度已保留，重发同一个文件会自动接着传")));
                return false;
            }
            String fin = httpGet(fip, fport, "/c?act=finish&id=" + id + "&code=" + fcode);
            boolean ok = fin != null && fin.startsWith("ok");
            final String msg = ok ? I18n.t("已送达 · 指纹校验通过")
                    : (fin == null ? I18n.t("对方没回应") : I18n.t("对方没确认：") + firstLine(fin));
            if (l != null) ui.post(() -> l.progress(nm, total, total, 0));
            if (l != null) ui.post(() -> l.done(nm, f, ok, msg));
            return ok;
        } catch (Throwable t) {
            final String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (l != null) ui.post(() -> l.done(nm, f, false, I18n.t("发送失败：") + m));
            return false;
        }
    }

    /**
     * 5.5.190：调并发档位。
     * 降档 = 控制器先把多出来的许可扣在自己手上（持有数记在 held 里），升档 = 先把手上的还回去，
     * 不够再补新的许可（所以 MAXL 可以大于起始档）。扣不齐就放弃并原样退回，不改显示值。
     */
    private static boolean rebalance(java.util.concurrent.Semaphore s,
                                     java.util.concurrent.atomic.AtomicInteger held,
                                     int cur, int target) {
        if (target > cur) {
            int need = target - cur;
            int fromHeld = Math.min(held.get(), need);
            if (fromHeld > 0) {
                held.addAndGet(-fromHeld);
                s.release(fromHeld);
                need -= fromHeld;
            }
            if (need > 0) s.release(need);
            return true;
        }
        int need = cur - target, got = 0;
        long deadline = System.currentTimeMillis() + 4000;
        while (got < need && System.currentTimeMillis() < deadline) {
            try {
                if (s.tryAcquire(200, java.util.concurrent.TimeUnit.MILLISECONDS)) got++;
            } catch (Throwable ignored) { break; }
        }
        if (got < need) {
            if (got > 0) s.release(got);
            return false;
        }
        held.addAndGet(got);
        return true;
    }

    private boolean postChunk(String ip, int port, File f, long off, int len, long total,
                              String id, String name, String sha, String code0) {
        Socket s = null;
        java.io.RandomAccessFile raf = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, port), 6000);
            s.setSoTimeout(45000);
            String q = "/c?act=chunk&id=" + id + "&code=" + code0
                    + "&name=" + URLEncoder.encode(name, "UTF-8")
                    + "&size=" + total + "&sha=" + sha + "&off=" + off;
            String head = "POST " + q + " HTTP/1.1\r\nHost: " + ip
                    + "\r\nX-IK-From: " + URLEncoder.encode(safe(myName), "UTF-8")
                    + "\r\nContent-Type: application/octet-stream\r\nContent-Length: " + len
                    + "\r\nConnection: close\r\n\r\n";
            OutputStream os = s.getOutputStream();
            os.write(head.getBytes("UTF-8"));
            raf = new java.io.RandomAccessFile(f, "r");
            raf.seek(off);
            byte[] buf = new byte[64 * 1024];
            int left = len;
            long paceT0 = System.currentTimeMillis();
            long sentHere = 0;
            long limitHere = sendLimitKB;
            while (left > 0) {
                int n = raf.read(buf, 0, Math.min(buf.length, left));
                if (n <= 0) break;
                os.write(buf, 0, n);
                left -= n;
                sentHere += n;
                pace(sentHere, paceT0, limitHere);   // 发送侧限速（5.5.201）
            }
            os.flush();
            String resp = readHeadBlock(s.getInputStream());
            return resp != null && resp.startsWith("HTTP/1.1 200");
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignored) {}
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }

    private String httpGet(String ip, int port, String path) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, port), 6000);
            s.setSoTimeout(60000);
            OutputStream os = s.getOutputStream();
            os.write(("GET " + path + " HTTP/1.1\r\nHost: " + ip + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
            os.flush();
            InputStream in = s.getInputStream();
            String head = readHeadBlock(in);
            if (head == null) return null;
            StringBuilder sb = new StringBuilder();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) sb.append(new String(b, 0, n, "UTF-8"));
            String body = sb.toString().trim();
            if (!head.startsWith("HTTP/1.1 200")) {
                // 5.5.203：507（空间不够/满了）与 429（试太多次）要把正文带回去，调用方才能说出人话
                if (!body.isEmpty() && (head.contains(" 507") || head.contains(" 429"))) return body;
                return firstLine(head);
            }
            return body;
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }
}
