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
            if (l != null) ui.post(() -> l.log("服务已在运行：" + localIp() + ":" + PORT));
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
                ui.post(() -> { if (l != null) l.log("接收服务已开 · " + localIp() + ":" + PORT); });
                while (running.get()) {
                    final Socket s = server.accept();
                    pool.execute(() -> handle(s, l));
                }
            } catch (Throwable t) {
                running.set(false);
                ui.post(() -> { if (l != null) l.log("服务启动失败：" + t.getMessage()); });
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
            if (l != null) ui.post(() -> l.done(f == null ? "?" : f.getName(), f, false, "文件不存在"));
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
            if (l != null) ui.post(() -> l.done(f.getName(), f, ok, ok ? "已送达" : "对方返回：" + firstLine(resp)));
            return ok;
        } catch (Throwable t) {
            final String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (l != null) ui.post(() -> l.done(f.getName(), f, false, "发送失败：" + m));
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
        if (s == null) return "无响应";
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
            for (int hi = 1; hi < headLines.length; hi++) {
                String lh = headLines[hi];
                if (lh.toLowerCase(Locale.US).startsWith("x-ik-from:")) {
                    try { lastFrom = URLDecoder.decode(lh.substring(10).trim(), "UTF-8"); } catch (Throwable ignored) {}
                }
            }
            String pathOnly = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            String query = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";

            if (pathOnly.startsWith("/s/")) {
                // 网页端正式入口：/s/<token> 校验 token
                String tk = pathOnly.substring(3);
                if (!tk.equals(token)) {
                    send(out, 403, "text/html; charset=utf-8", pageErr("会话已失效，让对方重新出码").getBytes("UTF-8"));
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
                if (!codeOK(query)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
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
                if (!codeOK(query)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
                StringBuilder sb = new StringBuilder("[");
                List<File> fs = received();
                for (int i = 0; i < fs.size(); i++) {
                    if (i > 0) sb.append(',');
                    File f = fs.get(i);
                    sb.append("{\"n\":\"").append(esc(f.getName())).append("\",\"s\":").append(f.length())
                      .append(",\"u\":\"/d?f=").append(URLEncoder.encode(f.getName(), "UTF-8"))
                      .append("&code=").append(code).append("\"}");
                }
                sb.append(']');
                send(out, 200, "application/json; charset=utf-8", sb.toString().getBytes("UTF-8"));
                return;
            }
            if (pathOnly.equals("/d")) {
                if (!codeOK(query)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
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
                if (!code.equals(c)) { send(out, 403, "text/plain; charset=utf-8", "bad code".getBytes("UTF-8")); return; }
                String act = param(query, "act");
                String id = param(query, "id");
                if (id == null || !id.matches("[0-9a-fA-F]{4,40}")) {
                    send(out, 400, "text/plain; charset=utf-8", "bad id".getBytes("UTF-8")); return;
                }
                File part = new File(partsDir(), id + ".part");
                File meta = new File(partsDir(), id + ".meta");

                if ("stat".equals(act)) {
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
                        }
                    }
                    List<String> offs = metaOffsets(meta);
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
                    boolean dup = metaOffsets(meta).contains(String.valueOf(off));
                    if (!dup) metaAppend(meta, String.valueOf(off));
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
                    String got = sha256(part);
                    if (!wantSha.isEmpty() && !wantSha.equalsIgnoreCase(got)) {
                        // 指纹不符：这份脏数据直接作废，不用半截文件糊弄人
                        part.delete(); meta.delete();
                        send(out, 409, "text/plain; charset=utf-8", ("sha:" + got).getBytes("UTF-8"));
                        return;
                    }
                    recvBytes.remove(id);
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
                    if (l != null) ui.post(() -> l.done(fn, ff, fok,
                            fok ? "已收到 " + RemoteFiles.human(sz) + "（指纹校验通过）" : "落盘失败"));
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
                File f = new File(inbox(), "文本_" + System.currentTimeMillis() + ".txt");
                FileOutputStream fo = new FileOutputStream(f);
                fo.write(body); fo.close();
                final String t2 = text;
                if (l != null) ui.post(() -> l.done(f.getName(), f, true, "收到文本 " + t2.length() + " 字"));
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
                if (l != null) ui.post(() -> l.done(fn, ff, ok, ok ? "已收到 " + RemoteFiles.human(size) : "落盘失败"));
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
                + "<h2 style='color:#22d3ee'>IK 快传</h2><p>" + escHtml(msg) + "</p></body>";
    }

    /** v5.5.200：根路径只给这张「输配对码」的空页，页面里不带任何码、不带 token */
    private String pageAsk() {
        String nm = escHtml(myName);
        return "<!doctype html><html><head><meta charset=utf-8>"
                + "<meta name=viewport content='width=device-width,initial-scale=1,viewport-fit=cover'>"
                + "<title>IK 快传</title><style>"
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
                + "<h1>" + nm + " 的接收箱</h1>"
                + "<div class=s>输入手机「接收」页上那 6 位配对码</div>"
                + "<input id=c inputmode=numeric maxlength=6 autocomplete=off placeholder='······'>"
                + "<button onclick=g()>进入</button><div class=e id=e></div>"
                + "<div class=s style='margin:14px 0 0'>码不对打不开，本页不含任何会话信息。</div></div>"
                + "<script>function g(){var v=document.getElementById('c').value.trim();"
                + "fetch('/g?code='+encodeURIComponent(v)).then(function(r){"
                + "if(r.ok)return r.text();throw 0}).then(function(t){"
                + "if(t.indexOf('/s/')===0)location.href=t;else document.getElementById('e').textContent='码不对';"
                + "}).catch(function(){document.getElementById('e').textContent='码不对，或对方已停止接收'})}"
                + "document.getElementById('c').addEventListener('keydown',function(e){if(e.key==='Enter')g()})"
                + "</script></body></html>";
    }

    /** HTML 转义（网页端拼字符串用；esc() 是 JSON 转义，不能顶替这个） */
    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private String pageMain() {
        String nm = escHtml(myName);
        return "<!doctype html><html><head><meta charset=utf-8>"
 + "<meta name=viewport content='width=device-width,initial-scale=1,viewport-fit=cover'>"
 + "<title>IK 快传 · " + nm + "</title><style>"
 + "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}"
 + "body{margin:0;background:radial-gradient(120% 80% at 50% 0%,#14233c 0%,#070b14 60%);color:#e8f1ff;"
 + "font:15px/1.6 -apple-system,BlinkMacSystemFont,'PingFang SC','Microsoft YaHei',sans-serif;padding:22px 18px 40px}"
 + "h1{font-size:19px;margin:6px 0 2px;letter-spacing:.5px}"
 + ".sub{color:#8aa4c4;font-size:12.5px;margin-bottom:18px}"
 + ".card{background:rgba(255,255,255,.055);border:1px solid rgba(120,200,255,.18);border-radius:18px;padding:16px;margin-bottom:14px;"
 + "backdrop-filter:blur(14px)}"
 + ".drop{border:1.5px dashed rgba(34,211,238,.45);border-radius:16px;padding:26px 14px;text-align:center;color:#9fc4e6}"
 + ".drop.on{border-color:#22d3ee;background:rgba(34,211,238,.08)}"
 + "b.t{color:#fff}"
 + "button{appearance:none;border:0;border-radius:13px;padding:13px 18px;font-size:15px;font-weight:600;color:#04121c;"
 + "background:linear-gradient(135deg,#67e8f9,#22d3ee);width:100%;margin-top:12px}"
 + "button:disabled{opacity:.45}"
 + "textarea{width:100%;min-height:86px;border-radius:13px;border:1px solid rgba(120,200,255,.22);"
 + "background:rgba(0,0,0,.28);color:#e8f1ff;padding:11px;font:14px/1.55 inherit;resize:vertical}"
 + ".row{display:flex;align-items:center;gap:10px;padding:9px 0;border-bottom:1px solid rgba(255,255,255,.06);font-size:13.5px}"
 + ".row:last-child{border:0}"
 + ".nm{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}"
 + ".sz{color:#7d97b7;font-size:12px}"
 + ".bar{height:6px;border-radius:6px;background:rgba(255,255,255,.1);overflow:hidden;margin-top:8px}"
 + ".bar>i{display:block;height:100%;width:0;background:linear-gradient(90deg,#22d3ee,#67e8f9);transition:width .2s}"
 + ".st{font-size:12px;color:#8aa4c4;margin-top:6px;min-height:16px}"
 + "a{color:#67e8f9;text-decoration:none}"
 + "</style></head><body>"
 + "<h1>IK 快传</h1><div class=sub>来自 " + nm + " · 不用装任何 App，传完即走</div>"
 + "<div class=card><div class=drop id=drop>点这里选文件<br><span style='font-size:12.5px;color:#6f8cab'>支持多选、照片、视频、安装包</span>"
 + "<input id=f type=file multiple style='display:none'></div>"
 + "<div id=q></div><button id=up disabled>开始上传</button><div class=st id=ust></div></div>"
 + "<div class=card><b class=t>发一段文字</b><textarea id=txt placeholder='链接、验证码、地址，发过去对方一点就复制'></textarea>"
 + "<button id=sendt>发送文字</button><div class=st id=tst></div></div>"
 + "<div class=card><b class=t>对方收到的文件</b><div id=list style='margin-top:8px'><div class=st>加载中…</div></div></div>"
 + "<script>"
 + "var $=function(i){return document.getElementById(i)};var files=[];"
 + "$('drop').onclick=function(){$('f').click()};"
 + "$('f').onchange=function(){add(this.files)};"
 + "var d=$('drop');['dragenter','dragover'].forEach(function(e){d.addEventListener(e,function(ev){ev.preventDefault();d.classList.add('on')})});"
 + "['dragleave','drop'].forEach(function(e){d.addEventListener(e,function(ev){ev.preventDefault();d.classList.remove('on')})});"
 + "d.addEventListener('drop',function(ev){add(ev.dataTransfer.files)});"
 + "function human(n){if(n<1024)return n+' B';if(n<1048576)return (n/1024).toFixed(1)+' KB';"
 + "function h(s){return String(s).replace(/[&<>\"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','\"':'&quot;',\"'\":'&#39;'}[c]})}"
 + "function etaTxt(sec){if(!(sec>0)||!isFinite(sec))return '';sec=Math.round(sec);"
 + "if(sec<60)return sec+' 秒';var m=Math.floor(sec/60),s2=sec%60;if(m<60)return m+' 分'+(s2?' '+s2+' 秒':'');"
 + "var hh=Math.floor(m/60);return hh+' 小时 '+(m%60)+' 分'}"
 + "if(n<1073741824)return (n/1048576).toFixed(1)+' MB';return (n/1073741824).toFixed(2)+' GB'}"
 + "function add(fl){for(var i=0;i<fl.length;i++)files.push(fl[i]);render()}"
 + "function render(){var h='';for(var i=0;i<files.length;i++){h+='<div class=row><span class=nm>'+files[i].name+'</span><span class=sz>'+human(files[i].size)+'</span></div>'}"
 + "$('q').innerHTML=h;$('up').disabled=files.length==0}"
 + "var CODE='" + code + "';"
 + "$('up').onclick=function(){if(!files.length)return;var f=files.slice();files=[];render();$('up').disabled=true;"
 + "$('ust').textContent='准备上传 '+f.length+' 个文件…';next(0);"
 + "function next(i){if(i>=f.length){$('ust').textContent='全部完成，去看看对方那边的接收箱';load();return}"
 + "upFile(f[i],function(){next(i+1)})}"
 + "};"
 // 5.5.189：浏览器端也走分片 + 断点续传（刷新页面 / 断网后重传同一个文件会接着传）
 + "var CH=2*1024*1024;"
 + "function hid(s){var h=5381;for(var i=0;i<s.length;i++){h=((h*33)^s.charCodeAt(i))>>>0}"
 + "return ('00000000'+h.toString(16)).slice(-8)}"
 + "function getT(u,cb){var x=new XMLHttpRequest();x.open('GET',u);x.onload=function(){cb(x.status==200?x.responseText:null)};"
 + "x.onerror=function(){cb(null)};x.send()}"
 + "function upFile(file,onDone){"
 + "var id=hid(file.name+'|'+file.size+'|'+(file.lastModified||0));var total=file.size;var finished=false;"
 + "$('ust').textContent='检查对方已经收了哪些片：'+file.name;"
 + "getT('/c?act=stat&id='+id+'&size='+total+'&code='+encodeURIComponent(CODE),function(st){"
 + "var have={};if(st&&st.indexOf('OK')===0){var p=st.split('\\n');if(p[1]){p[1].split(',').forEach(function(o){if(o)have[+o]=1})}}"
 + "var q=[],i;for(i=0;i*CH<total;i++){if(!have[i*CH])q.push(i*CH)}"
 + "var sent=0;for(var k in have){sent+=Math.min(CH,total-(+k))}"
 + "var LN=total<8*1048576?2:4,lastAdj=Date.now();"
 + "var resume=sent,running=0,qi=0,bad=false,t0=Date.now();"
 + "function paint(){var pct=total?Math.min(100,Math.round(sent*100/total)):0;"
 + "var sp=(sent-resume)/1048576/Math.max(0.3,(Date.now()-t0)/1000);"
 + "var nw=Date.now();if(sp>0&&nw-lastAdj>1500){"
 + "if(sp<0.8)LN=1;else if(sp<1.6&&LN>2)LN=2;else if(sp>9&&LN<6)LN=6;else if(sp>5&&LN<4)LN=4;"
 + "lastAdj=nw}"
 + "var eta=sp>0.05?'  剩'+etaTxt((total-sent)/1048576/sp):'';"
 + "$('ust').textContent=file.name+'  '+pct+'%  '+human(sent)+'/'+human(total)+'  '+sp.toFixed(1)+' MB/s  '+LN+' 路'+eta}"
 + "function fin(){if(finished)return;finished=true;"
 + "getT('/c?act=finish&id='+id+'&code='+encodeURIComponent(CODE),function(r){"
 + "if(r&&r.indexOf('ok')===0){$('ust').textContent='已送达：'+file.name;onDone(true)}"
 + "else{$('ust').textContent='对方没确认：'+file.name+' '+(r||'无响应');onDone(false)}})}"
 + "function pump(){while(running<LN&&qi<q.length&&!bad){"
 + "var off=q[qi++],len=Math.min(CH,total-off);running++;"
 + "(function(off,len){var tries=(window.__rt&&window.__rt[off])||0;var x=new XMLHttpRequest();"
 + "x.open('POST','/c?act=chunk&id='+id+'&code='+encodeURIComponent(CODE)+'&name='+encodeURIComponent(file.name)"
 + "+'&size='+total+'&off='+off);"
 + "x.onload=function(){running--;if(x.status==200){sent+=len;paint()}"
 + "else{window.__rt=window.__rt||{};if(tries<2){window.__rt[off]=tries+1;q.unshift(off)}else{bad=true}}pump()};"
 + "x.onerror=function(){running--;window.__rt=window.__rt||{};"
 + "if(tries<2){window.__rt[off]=tries+1;q.unshift(off)}else{bad=true}pump()};"
 + "x.send(file.slice(off,off+len))})(off,len)}"
 + "if(running===0&&(qi>=q.length||bad)){if(bad){finished=true;"
 + "$('ust').textContent='断了：'+file.name+'（进度已保留，再点开始上传会接着传）';onDone(false)}else fin()}}"
 + "paint();pump()})}"
 + "$('sendt').onclick=function(){var t=$('txt').value;if(!t.trim())return;"
 + "$('tst').textContent='发送中…';var x=new XMLHttpRequest();x.open('POST','/t?code='+encodeURIComponent(CODE));"
 + "x.setRequestHeader('Content-Type','text/plain;charset=utf-8');"
 + "x.onload=function(){$('tst').textContent=x.status==200?'已送达':'失败('+x.status+')'};"
 + "x.onerror=function(){$('tst').textContent='网络断了'};x.send(t)};"
 + "function load(){var x=new XMLHttpRequest();x.open('GET','/list?code='+encodeURIComponent(CODE));x.onload=function(){"
 + "try{var a=JSON.parse(x.responseText);if(!a.length){$('list').innerHTML='<div class=st>还没有文件</div>';return}"
 + "var t='';for(var i=0;i<a.length;i++){t+='<div class=row><a class=nm href=\"'+h(a[i].u)+'\">'+h(a[i].n)+'</a><span class=sz>'+human(a[i].s)+'</span></div>'}"
 + "$('list').innerHTML=t}catch(e){}};x.send()}"
 + "load();setInterval(load,4000);"
 + "</script></body></html>";
    }

    // ───────────────────────── 记录 ─────────────────────────

    /** 带文件路径的记录：记录页点一行就能打开当时那个文件（v5.5.200） */
    public void saveRecordFile(String line, File f) {
        if (f == null) { saveRecord(line); return; }
        try {
            saveRecord(line + "\t" + f.getAbsolutePath());
        } catch (Throwable t) {
            saveRecord(line);
        }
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
                    if (a instanceof java.net.Inet4Address) return "同 WiFi · " + a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {}
        String ip = localIp();
        if (ip.startsWith("192.168.49.")) return "Wi-Fi Direct · " + ip;
        if (ip.isEmpty()) return "没有可用网络";
        return "局域网 · " + ip;
    }

    // ═════════════════════ 5.5.188：分片 + 指纹 + 续传 ═════════════════════

    /** v5.5.196：分片通道的已收字节，按 id 记；以前只有整文件路径才回调进度，
     *  对方用分片发 1GB 时接收端进度条一直不动，看着像卡死。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>
            recvBytes = new java.util.concurrent.ConcurrentHashMap<>();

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
            if (l != null) ui.post(() -> l.done(f == null ? "?" : f.getName(), f, false, "文件不存在"));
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
                if (l != null) ui.post(() -> l.log("跳过指纹（快传模式）：" + nm));
            } else {
                if (l != null) ui.post(() -> l.log("正在算校验指纹：" + nm));
                final long[] posted = {-1};
                sha = sha256(f, (d, t) -> {
                    if (sendCancel.get()) return;
                    int pc = t > 0 ? (int) (d * 100 / t) : 0;
                    // 每 5% 或每隔 64MB 报一次，别把主线程刷满
                    if (pc >= posted[0] + 5 || d == t) {
                        posted[0] = pc;
                        if (l != null) ui.post(() -> l.log("正在算校验指纹 " + pc + "%：" + nm));
                    }
                }, sendCancel);
                if (sha == null) {
                    if (sendCancel.get()) {
                        if (l != null) ui.post(() -> l.done(nm, f, false, "已停止（指纹计算阶段）"));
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
                ui.post(() -> l.log("接着上次传：已有 " + (already * 100 / Math.max(1, total)) + "%，只补剩下的"));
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
                ui.post(() -> l.log("并发 " + l0 + " 路（按实测速度自动升降，最慢降到 1 路）"));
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
                                    "并发调到 %d 路（实测 %.1f MB/s）", w2, fmb)));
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

            if (!sendCancel.get() && !failed.isEmpty()) {
                final int nfail = failed.size();
                if (l != null) ui.post(() -> l.log(nfail + " 片没传上，正在单路补传"));
                java.util.List<Long> again = new java.util.ArrayList<>(failed);
                failed.clear();
                for (Long o : again) {
                    if (sendCancel.get()) break;
                    int here2 = (int) Math.min(CH, total - o);
                    boolean okc2 = false;
                    for (int a = 0; a < 3 && !okc2 && !sendCancel.get(); a++) {
                        try { Thread.sleep(300); } catch (Throwable ignored) {}
                        okc2 = postChunk(fip, fport, f, o, here2, total, id, nm, shaOut, fcode);
                    }
                    if (okc2) sent.addAndGet(here2); else failed.add(o);
                }
            }
            if (!failed.isEmpty() && !sendCancel.get()) bad.set(true);
            stopRep.set(true);

            if (sendCancel.get()) {
                if (l != null) ui.post(() -> l.log("已停止：" + nm + "（已传的分片留在对方那边，重发同一个文件能接着传）"));
                if (l != null) ui.post(() -> l.done(nm, f, false, "已停止 · 已传分片保留，重发可续"));
                return false;
            }
            if (bad.get()) {
                if (l != null) ui.post(() -> l.done(nm, f, false, "中途断了，进度已保留，重发同一个文件会自动接着传"));
                return false;
            }
            String fin = httpGet(fip, fport, "/c?act=finish&id=" + id + "&code=" + fcode);
            boolean ok = fin != null && fin.startsWith("ok");
            final String msg = ok ? "已送达 · 指纹校验通过"
                    : (fin == null ? "对方没回应" : "对方没确认：" + firstLine(fin));
            if (l != null) ui.post(() -> l.progress(nm, total, total, 0));
            if (l != null) ui.post(() -> l.done(nm, f, ok, msg));
            return ok;
        } catch (Throwable t) {
            final String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (l != null) ui.post(() -> l.done(nm, f, false, "发送失败：" + m));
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
            if (!head.startsWith("HTTP/1.1 200")) return firstLine(head);
            StringBuilder sb = new StringBuilder();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) sb.append(new String(b, 0, n, "UTF-8"));
            return sb.toString().trim();
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }
}
