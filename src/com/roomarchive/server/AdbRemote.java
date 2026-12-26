package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 面向「手机控手机」的 ADB 客户端：复用 AdbClient 保存的同一把 RSA 密钥（不用重复授权），
 * 在 shell 之外补上二进制流 / SYNC 推拉文件，供投屏、触控、传文件、装包使用。
 *
 * 协议：CNXN → AUTH → OPEN(service) → WRTE → OKAY → CLSE
 * 文件：OPEN("sync:") 后在同一 stream 里跑 SEND/RECV/DATA/DONE。
 */
public final class AdbRemote {

    private static android.content.Context appCtx;

    private static String t(String zh) {
        android.content.Context c = appCtx;
        return c == null ? zh : I18n.tr(c, zh);
    }

    public interface Cb {
        void onState(String state, String msg);   // connecting / ready / closed
    }

    private static final String CNXN = "CNXN", AUTH = "AUTH", OPEN = "OPEN",
            OKAY = "OKAY", CLSE = "CLSE", WRTE = "WRTE";
    private static final int A_VERSION = 0x01000000;
    private static final int A_AUTH_TOKEN = 1;
    private static final int A_AUTH_SIGNATURE = 2;
    private static final int A_AUTH_RSAPUBLICKEY = 3;

    private static final String PREF = "ik_adb_key";
    private static final String K_PRIV = "priv_pkcs8";
    private static final String K_PUB = "pub_b64";

    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private volatile boolean closed = true;
    private volatile boolean ready = false;
    private Thread reader;
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final Map<Integer, Handler> handlers = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> remoteIds = new ConcurrentHashMap<>();
    private final Map<Integer, CountDownLatch> openLatches = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    private final Object syncLock = new Object();
    private final Object execLock = new Object();
    private RSAPrivateKey priv;
    private String pubB64;
    private Cb cb;
    private int authTokens = 0;
    private volatile String lastError = "";

    public boolean isReady() { return ready && !closed; }
    public String lastError() { return lastError; }

    // ================= 连接 =================

    public void connect(Context ctx, String host, int port, Cb callback) {
        appCtx = ctx.getApplicationContext();
        close();
        this.cb = callback;
        closed = false; ready = false; lastError = "";
        ensureKey(ctx);
        if (priv == null) {
            lastError = t("本机密钥不可用");
            if (cb != null) cb.onState("closed", lastError);
            return;
        }
        if (cb != null) cb.onState("connecting", t("连接 ") + host + ":" + port);
        reader = new Thread(() -> {
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(host, port), 6000);
                socket.setTcpNoDelay(true);
                // 握手阶段给 12 秒：对方端口开着但不是 adb（或 adbd 无响应）时要能失败退出，
                // 否则界面会永远停在"连接中"。收到 CNXN / AUTH 后改回无限等待。
                socket.setSoTimeout(12000);
                in = socket.getInputStream();
                out = socket.getOutputStream();
                send(CNXN, A_VERSION, 262144,
                        "host::features=cmd,shell_v2,stat_v2,ls_v2\u0000".getBytes("UTF-8"));
                readLoop();
            } catch (Throwable e) {
                if (!closed) {
                    lastError = describe(e, host, port);
                    if (cb != null) cb.onState("closed", lastError);
                }
            } finally {
                shutdown();
            }
        }, "adbremote");
        reader.start();
    }

    private String describe(Throwable e, String host, int port) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (m.contains("timeout") || m.contains("timed out")) return t("连接超时：确认同一 Wi-Fi，而且那台手机已开网络调试（端口 ") + port + "）";
        if (m.contains("refused")) return t("被拒绝：那台手机没开网络调试，或端口 ") + port + t(" 不对");
        if (m.contains("unreachable") || m.contains("ENETUNREACH")) return t("网络不可达：不在同一网段");
        return t("连接失败：") + m;
    }

    public void close() {
        closed = true;
        lastError = "";
        shutdown();
    }

    private void shutdown() {
        ready = false;
        try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
        socket = null; in = null; out = null;
        for (CountDownLatch l : openLatches.values()) l.countDown();
        for (Handler h : handlers.values()) h.onClose();
        handlers.clear(); remoteIds.clear(); openLatches.clear();
        // 有失败原因就报原因，别用"已断开"把超时/拒绝覆盖掉
        if (cb != null) cb.onState("closed", lastError == null || lastError.isEmpty() ? t("已断开") : lastError);
    }

    // ================= 收包 =================

    private abstract static class Handler {
        abstract void onData(byte[] b, int len);
        abstract void onClose();
    }

    private void readLoop() throws Exception {
        byte[] hdr = new byte[24];
        while (!closed) {
            if (!readFully(hdr)) break;
            String cmd = new String(hdr, 0, 4, "UTF-8");
            int arg0 = (int) le32(hdr, 4);
            int arg1 = (int) le32(hdr, 8);
            int len = (int) le32(hdr, 12);
            byte[] data = new byte[Math.max(0, Math.min(len, 1 << 20))];
            if (len > 0 && !readFully(data)) break;

            if (cmd.equals(CNXN)) {
                ready = true;
                try { socket.setSoTimeout(0); } catch (Throwable ignored) {}
                if (cb != null) cb.onState("ready", t("已连接"));
            } else if (cmd.equals(AUTH)) {
                // 已进入授权流程：等用户点「允许」可能很久，取消握手超时
                try { socket.setSoTimeout(0); } catch (Throwable ignored) {}
                if (arg0 == A_AUTH_TOKEN) {
                    authTokens++;
                    if (authTokens == 1) {
                        send(AUTH, A_AUTH_SIGNATURE, 0, sign(data));
                    } else if (pubB64 != null) {
                        send(AUTH, A_AUTH_RSAPUBLICKEY, 0,
                                (pubB64 + " ik@android" + "\u0000").getBytes("UTF-8"));
                        if (cb != null) cb.onState("auth", t("请在那台手机上点「允许 USB 调试」"));
                    }
                } else {
                    lastError = t("那台手机拒绝了本机密钥，需在开发者选项里撤销授权后重连");
                    if (cb != null) cb.onState("closed", lastError);
                }
            } else if (cmd.equals(OKAY)) {
                int local = handlers.containsKey(arg1) ? arg1 : (handlers.containsKey(arg0) ? arg0 : -1);
                if (local >= 0) {
                    int remote = (local == arg1) ? arg0 : arg1;
                    remoteIds.put(local, remote);
                    CountDownLatch l = openLatches.get(local);
                    if (l != null) l.countDown();
                }
            } else if (cmd.equals(WRTE)) {
                int local = handlers.containsKey(arg1) ? arg1 : (handlers.containsKey(arg0) ? arg0 : -1);
                if (local >= 0) {
                    Handler h = handlers.get(local);
                    if (h != null) h.onData(data, len);
                    Integer remote = remoteIds.get(local);
                    send(OKAY, local, remote == null ? 0 : remote, new byte[0]);
                }
            } else if (cmd.equals(CLSE)) {
                int local = handlers.containsKey(arg1) ? arg1 : (handlers.containsKey(arg0) ? arg0 : -1);
                if (local >= 0) {
                    Handler h = handlers.remove(local);
                    if (h != null) h.onClose();
                    remoteIds.remove(local);
                }
            }
        }
        if (!closed) {
            lastError = t("连接已断开");
            if (cb != null) cb.onState("closed", lastError);
        }
        closed = true;
    }

    private boolean readFully(byte[] buf) throws Exception {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n <= 0) return false;
            off += n;
        }
        return true;
    }

    // ================= 发包 =================

    private void send(String cmd, int arg0, int arg1, byte[] data) throws IOException {
        OutputStream o = out;
        if (o == null) throw new IOException(t("未连接"));
        int len = data == null ? 0 : data.length;
        byte[] pkt = new byte[24 + len];
        putAscii(pkt, 0, cmd);
        put32(pkt, 4, arg0);
        put32(pkt, 8, arg1);
        put32(pkt, 12, len);
        put32(pkt, 16, checksum(data));
        put32(pkt, 20, cmd.hashCode() == 0 ? 0 : (magicOf(cmd) ^ 0xFFFFFFFF));
        if (len > 0) System.arraycopy(data, 0, pkt, 24, len);
        synchronized (writeLock) { o.write(pkt); o.flush(); }
    }

    private static int magicOf(String cmd) {
        if (cmd.equals(CNXN)) return 0x4e584e43;
        if (cmd.equals(AUTH)) return 0x48545541;
        if (cmd.equals(OPEN)) return 0x4e45504f;
        if (cmd.equals(OKAY)) return 0x59414b4f;
        if (cmd.equals(CLSE)) return 0x45534c43;
        return 0x45545257;
    }

    private static int checksum(byte[] d) {
        if (d == null) return 0;
        int s = 0;
        for (byte b : d) s += (b & 0xFF);
        return s;
    }

    private static void putAscii(byte[] b, int off, String s) {
        for (int i = 0; i < 4; i++) b[off + i] = (byte) s.charAt(i);
    }

    private static void put32(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
        b[off + 2] = (byte) ((v >> 16) & 0xFF);
        b[off + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static long le32(byte[] b, int off) {
        return (b[off] & 0xFFL) | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16) | ((b[off + 3] & 0xFFL) << 24);
    }

    // ================= 流 =================

    private int openStream(String service, Handler h, int timeoutMs) throws IOException {
        int local = nextId.getAndAdd(2);
        CountDownLatch latch = new CountDownLatch(1);
        openLatches.put(local, latch);
        handlers.put(local, h);
        try {
            send(OPEN, local, 0, (service + "\u0000").getBytes("UTF-8"));
        } catch (IOException e) {
            handlers.remove(local);
            openLatches.remove(local);
            throw e;
        }
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                handlers.remove(local);
                openLatches.remove(local);
                throw new IOException(t("打开流超时：") + service);
            }
        } catch (InterruptedException e) {
            throw new IOException(t("中断"));
        }
        openLatches.remove(local);
        return local;
    }

    private void writeStream(int local, byte[] data) throws IOException {
        Integer remote = remoteIds.get(local);
        if (remote == null) throw new IOException(t("流未就绪"));
        int off = 0;
        int max = 64 * 1024;
        while (off < data.length) {
            int n = Math.min(max, data.length - off);
            byte[] part = new byte[n];
            System.arraycopy(data, off, part, 0, n);
            send(WRTE, local, remote, part);
            off += n;
        }
    }

    private void closeStream(int local) {
        handlers.remove(local);
        Integer remote = remoteIds.remove(local);
        try { send(CLSE, local, remote == null ? 0 : remote, new byte[0]); } catch (Throwable ignored) {}
    }

    /** 流式回调：screenrecord 这种一直吐数据、不知道什么时候结束的命令用。 */
    public interface StreamListener {
        void onData(byte[] data, int len);
        void onClose();
    }

    /** 一条长连接流，close() 关掉对应 ADB 通道。 */
    public final class Stream {
        private final int local;
        Stream(int local) { this.local = local; }
        public void close() { closeStream(local); }
    }

    /** 打开一条持续输出的流（exec: 语义，二进制原样回调）。 */
    public Stream openBinaryStream(String service, final StreamListener l) throws IOException {
        Handler h = new Handler() {
            @Override void onData(byte[] b, int len) {
                try { l.onData(b, len); } catch (Throwable ignored) {}
            }
            @Override void onClose() {
                try { l.onClose(); } catch (Throwable ignored) {}
            }
        };
        return new Stream(openStream(service, h, 10000));
    }

    /** 跑一条 service 命令，把二进制输出整段收回来（exec-out 语义）。 */
    public byte[] execBytes(String service, int timeoutMs) throws IOException {
        synchronized (execLock) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            final CountDownLatch done = new CountDownLatch(1);
            Handler h = new Handler() {
                @Override void onData(byte[] b, int len) { bo.write(b, 0, len); }
                @Override void onClose() { done.countDown(); }
            };
            int local = openStream(service, h, 8000);
            try {
                if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    closeStream(local);
                    return bo.toByteArray();
                }
            } catch (InterruptedException ignored) {
            } finally {
                handlers.remove(local);
                remoteIds.remove(local);
            }
            return bo.toByteArray();
        }
    }

    /** 文本输出（合并 stderr），失败返回空串。 */
    public String exec(String cmd) {
        return exec(cmd, 12000);
    }

    public String exec(String cmd, int timeoutMs) {
        if (!isReady()) return "";
        try {
            byte[] b = execBytes("exec:" + cmd, timeoutMs);
            String s = new String(b, "UTF-8");
            if (s.isEmpty() || s.indexOf('\uFFFD') >= 0) {
                byte[] b2 = execBytes("shell:" + cmd, timeoutMs);
                if (b2.length > 0) s = new String(b2, "UTF-8");
            }
            return s;
        } catch (Throwable t) {
            return "";
        }
    }

    // ================= 截屏 =================

    private static final String TMP_SHOT = "/data/local/tmp/.ik_shot.png";

    /** 一帧 PNG；先走 exec:（快），不成再落盘 + sync 拉回（稳）。 */
    public byte[] screencap() {
        try {
            byte[] b = execBytes("exec:screencap -p", 9000);
            if (isPng(b)) return b;
        } catch (Throwable ignored) {}
        try {
            exec("screencap -p " + TMP_SHOT, 9000);
            byte[] b = pull(TMP_SHOT);
            exec("rm -f " + TMP_SHOT, 4000);
            if (isPng(b)) return b;
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean isPng(byte[] b) {
        return b != null && b.length > 20 && (b[0] & 0xFF) == 0x89
                && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    // ================= SYNC 文件 =================

    private static final class Msg {
        final String id;
        final byte[] data;
        Msg(String id, byte[] data) { this.id = id; this.data = data; }
    }

    private static final class SyncHandler extends Handler {
        final LinkedBlockingQueue<Msg> queue = new LinkedBlockingQueue<>();
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        @Override void onData(byte[] b, int len) {
            buf.write(b, 0, len);
            parse();
        }

        private void parse() {
            while (true) {
                byte[] all = buf.toByteArray();
                if (all.length < 8) return;
                String id = new String(all, 0, 4);
                int n = (int) le32(all, 4);
                if (n < 0 || n > (64 << 20)) { buf.reset(); return; }
                if (all.length < 8 + n) return;
                byte[] payload = new byte[n];
                System.arraycopy(all, 8, payload, 0, n);
                byte[] rest = new byte[all.length - 8 - n];
                System.arraycopy(all, 8 + n, rest, 0, rest.length);
                buf.reset();
                buf.write(rest, 0, rest.length);
                queue.offer(new Msg(id, payload));
            }
        }

        @Override void onClose() { queue.offer(new Msg("CLSE", new byte[0])); }

        Msg next(long timeoutMs) throws IOException {
            try {
                Msg m = queue.poll(timeoutMs, TimeUnit.MILLISECONDS);
                if (m == null) throw new IOException(t("sync 超时"));
                return m;
            } catch (InterruptedException e) {
                throw new IOException(t("中断"));
            }
        }
    }

    private static byte[] syncHeader(String id, int len) {
        byte[] b = new byte[8];
        putAscii(b, 0, id);
        put32(b, 4, len);
        return b;
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] r = new byte[total];
        int off = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, off, p.length); off += p.length; }
        return r;
    }

    /** 从远端拉整个文件到内存。 */
    public byte[] pull(String path) throws IOException {
        if (!isReady()) throw new IOException(t("未连接"));
        synchronized (syncLock) {
            SyncHandler h = new SyncHandler();
            int local = openStream("sync:", h, 8000);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try {
                byte[] p = path.getBytes("UTF-8");
                writeStream(local, concat(syncHeader("RECV", p.length), p));
                while (true) {
                    Msg m = h.next(15000);
                    if (m.id.equals("DATA")) bo.write(m.data);
                    else if (m.id.equals("DONE")) break;
                    else if (m.id.equals("FAIL")) throw new IOException(t("远端读取失败：") + new String(m.data, "UTF-8"));
                    else if (m.id.equals("CLSE")) throw new IOException(t("连接断开"));
                }
                return bo.toByteArray();
            } finally {
                closeStream(local);
            }
        }
    }

    /** 把内存数据推到远端路径。 */
    public void push(byte[] data, String path) throws IOException {
        push(data, path, 0644);
    }

    /** 边收边写的目标：每块数据到了就交出去，绝不整文件堆内存。 */
    public interface ChunkSink {
        void onChunk(byte[] data, int len) throws IOException;
    }

    /** 边读边发的来源。返回 -1 表示读完。 */
    public interface ChunkSource {
        int read(byte[] buf, int off, int len) throws IOException;
    }

    /** 流式拉文件：几百 MB 的录屏也不会把内存撑爆，返回实际字节数。 */
    public long pullStream(String path, ChunkSink sink) throws IOException {
        if (!isReady()) throw new IOException(t("未连接"));
        synchronized (syncLock) {
            SyncHandler h = new SyncHandler();
            int local = openStream("sync:", h, 8000);
            long total = 0;
            try {
                byte[] p = path.getBytes("UTF-8");
                writeStream(local, concat(syncHeader("RECV", p.length), p));
                while (true) {
                    Msg m = h.next(30000);
                    if ("DATA".equals(m.id)) {
                        sink.onChunk(m.data, m.data.length);
                        total += m.data.length;
                    } else if ("DONE".equals(m.id)) {
                        break;
                    } else if ("FAIL".equals(m.id)) {
                        throw new IOException(t("远端读取失败：") + new String(m.data, "UTF-8"));
                    } else if ("CLSE".equals(m.id)) {
                        throw new IOException(t("连接断开"));
                    }
                }
                return total;
            } finally {
                closeStream(local);
            }
        }
    }

    /** 流式推文件：total 是文件长度，来源按块喂，返回实际发送字节数。 */
    public long pushStream(String path, int mode, long total, ChunkSource src) throws IOException {
        if (!isReady()) throw new IOException(t("未连接"));
        synchronized (syncLock) {
            SyncHandler h = new SyncHandler();
            int local = openStream("sync:", h, 8000);
            long sent = 0;
            try {
                byte[] p = path.getBytes("UTF-8");
                writeStream(local, concat(syncHeader("SEND", p.length + 4), p, intBytes(mode)));
                byte[] buf = new byte[32 * 1024];
                while (true) {
                    int n = src.read(buf, 0, buf.length);
                    if (n < 0) break;
                    if (n == 0) continue;
                    byte[] part = new byte[n];
                    System.arraycopy(buf, 0, part, 0, n);
                    writeStream(local, concat(syncHeader("DATA", n), part));
                    sent += n;
                }
                writeStream(local, syncHeader("DONE", 0));
                while (true) {
                    Msg m = h.next(30000);
                    if ("OKAY".equals(m.id)) return sent;
                    if ("FAIL".equals(m.id)) throw new IOException(t("写入失败：") + new String(m.data, "UTF-8"));
                    if ("CLSE".equals(m.id)) throw new IOException(t("连接断开"));
                }
            } finally {
                closeStream(local);
            }
        }
    }

    public void push(byte[] data, String path, int mode) throws IOException {
        if (!isReady()) throw new IOException(t("未连接"));
        synchronized (syncLock) {
            SyncHandler h = new SyncHandler();
            int local = openStream("sync:", h, 8000);
            try {
                byte[] p = path.getBytes("UTF-8");
                writeStream(local, concat(syncHeader("SEND", p.length + 4), p, intBytes(mode)));
                int off = 0;
                int chunk = 32 * 1024;
                while (off < data.length) {
                    int n = Math.min(chunk, data.length - off);
                    byte[] part = new byte[n];
                    System.arraycopy(data, off, part, 0, n);
                    writeStream(local, concat(syncHeader("DATA", n), part));
                    off += n;
                }
                writeStream(local, syncHeader("DONE", 0));
                while (true) {
                    Msg m = h.next(15000);
                    if (m.id.equals("OKAY")) return;
                    if (m.id.equals("FAIL")) throw new IOException(t("写入失败：") + new String(m.data, "UTF-8"));
                    if (m.id.equals("CLSE")) throw new IOException(t("连接断开"));
                }
            } finally {
                closeStream(local);
            }
        }
    }

    private static byte[] intBytes(int v) {
        byte[] b = new byte[4];
        put32(b, 0, v);
        return b;
    }

    // ================= 长驻命令通道（省 fork 开销） =================

    private volatile int feederLocal = -1;

    /** 开一条常驻 sh，之后所有 input 命令按行喂进去，延迟从 ~150ms 降到 ~25ms。 */
    public synchronized boolean startFeeder() {
        if (feederLocal > 0) return true;
        if (!isReady()) return false;
        try {
            Handler h = new Handler() {
                @Override void onData(byte[] b, int len) { }
                @Override void onClose() { feederLocal = -1; }
            };
            feederLocal = openStream("exec:sh", h, 8000);
            writeStream(feederLocal, "export PATH=/sbin:/system/sbin:/system/bin:/system/xbin\n".getBytes("UTF-8"));
            return true;
        } catch (Throwable t) {
            feederLocal = -1;
            return false;
        }
    }

    public boolean hasFeeder() { return feederLocal > 0 && isReady(); }

    public void feed(String cmd) {
        int local = feederLocal;
        if (local <= 0) return;
        try {
            writeStream(local, (cmd + "\n").getBytes("UTF-8"));
        } catch (Throwable t) {
            feederLocal = -1;
        }
    }

    // ================= 输入注入 =================

    public void tap(int x, int y) {
        exec("input tap " + x + " " + y, 6000);
    }

    public void swipe(int x1, int y1, int x2, int y2, int ms) {
        exec("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms, 8000);
    }

    public void key(int code) {
        exec("input keyevent " + code, 6000);
    }

    public void text(String s) {
        if (s == null || s.isEmpty()) return;
        String esc = s.replace("\\", "\\\\").replace("'", "'\\''")
                .replace(" ", "%s").replace("\n", "");
        exec("input text '" + esc + "'", 8000);
    }

    // ================= 密钥（与 AdbClient 共用） =================

    private void ensureKey(Context ctx) {
        if (priv != null && pubB64 != null) return;
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String pk8 = sp.getString(K_PRIV, null);
            String pub = sp.getString(K_PUB, null);
            KeyFactory kf = KeyFactory.getInstance("RSA");
            if (pk8 != null && pub != null) {
                priv = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.decode(pk8, Base64.NO_WRAP)));
                pubB64 = pub;
                return;
            }
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair kp = g.generateKeyPair();
            priv = (RSAPrivateKey) kp.getPrivate();
            pubB64 = encodePub((RSAPublicKey) kp.getPublic());
            sp.edit().putString(K_PRIV, Base64.encodeToString(priv.getEncoded(), Base64.NO_WRAP))
                    .putString(K_PUB, pubB64).apply();
        } catch (Throwable ignored) {
        }
    }

    private static String encodePub(RSAPublicKey pub) {
        BigInteger n = pub.getModulus();
        int words = (n.bitLength() + 31) / 32;
        BigInteger mask = BigInteger.valueOf(0xFFFFFFFFL);
        BigInteger mod32 = n.mod(BigInteger.ONE.shiftLeft(32));
        BigInteger two32 = BigInteger.ONE.shiftLeft(32);
        long inv;
        try { inv = mod32.modInverse(two32).longValue(); } catch (Throwable t) { inv = 1; }
        long n0inv = (0x100000000L - inv) & 0xFFFFFFFFL;
        BigInteger rr = BigInteger.ONE.shiftLeft(64 * words).mod(n);
        int e = pub.getPublicExponent().intValue();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        writeWord(bo, words);
        writeWord(bo, (int) n0inv);
        for (int i = 0; i < words; i++) writeWord(bo, n.shiftRight(32 * i).and(mask).intValue());
        for (int i = 0; i < words; i++) writeWord(bo, rr.shiftRight(32 * i).and(mask).intValue());
        writeWord(bo, e);
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
    }

    private static void writeWord(ByteArrayOutputStream bo, int v) {
        bo.write(v & 0xFF); bo.write((v >> 8) & 0xFF);
        bo.write((v >> 16) & 0xFF); bo.write((v >> 24) & 0xFF);
    }

    private byte[] sign(byte[] token) throws Exception {
        Signature s = Signature.getInstance("SHA1withRSA");
        s.initSign(priv);
        s.update(token);
        return s.sign();
    }
}
