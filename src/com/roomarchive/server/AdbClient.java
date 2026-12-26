package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 极简 ADB 客户端：走 TCP 直连（默认 5555 端口），自己生成并保存 RSA 密钥，
 * 第一次连接时设备会弹「允许 USB 调试」，授权后即可以 shell 身份跑命令。
 *
 * 只实现终端需要的部分：CNXN / AUTH / OPEN(shell:xxx) / WRTE / OKAY / CLSE。
 */
public final class AdbClient {

    private static android.content.Context appCtx;

    private static String t(String zh) {
        android.content.Context c = appCtx;
        return c == null ? zh : I18n.tr(c, zh);
    }

    public interface Listener {
        void onText(String text);
        void onStatus(String status);
        void onClosed(String reason);
    }

    private static final int A_VERSION = 0x01000000;
    private static final int A_AUTH_TOKEN = 1;
    private static final int A_AUTH_SIGNATURE = 2;
    private static final int A_AUTH_RSAPUBLICKEY = 3;

    private static final String PREF = "ik_adb_key";
    private static final String K_PRIV = "priv_pkcs8";
    private static final String K_PUB = "pub_b64";

    private final Listener listener;
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private volatile boolean closed = false;
    private volatile boolean ready = false;
    private Thread reader;
    private final AtomicInteger nextLocalId = new AtomicInteger(1);
    private RSAPrivateKey priv;
    private String pubB64;
    private volatile String lastError;
    private int authTokens = 0;

    public AdbClient(Listener l) { this.listener = l; }

    public boolean isReady() { return ready && !closed; }
    public String lastError() { return lastError; }

    // ================= 连接 =================

    public void connect(final Context ctx, final String host, final int port) {
        appCtx = ctx.getApplicationContext();
        closeQuietly();
        closed = false; ready = false; lastError = null;
        ensureKey(ctx);
        listener.onStatus(t("正在连接 ") + host + ":" + port + " …");
        reader = new Thread(() -> {
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(host, port), 6000);
                socket.setTcpNoDelay(true);
                in = socket.getInputStream();
                out = socket.getOutputStream();
                send(CNXN, A_VERSION, 4096, ("host::features=cmd,shell_v2,stat_v2,ls_v2\u0000").getBytes("UTF-8"));
                readLoop();
            } catch (Exception e) {
                if (!closed) {
                    lastError = describe(e, host, port);
                    listener.onStatus(lastError);
                    listener.onClosed(lastError);
                }
            } finally {
                closeQuietly();
            }
        }, "adb-conn");
        reader.start();
    }

    private String describe(Exception e, String host, int port) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (m.contains("timeout") || m.contains("timed out")) {
            return t("连接超时：检查设备和手机在同一 Wi-Fi，端口 ") + port + t(" 是否已开网络调试");
        }
        if (m.contains("refused")) return t("端口 ") + port + t(" 拒绝连接：设备没开网络调试，或端口不是 ADB 端口");
        if (m.contains("unreachable") || m.contains("ENETUNREACH")) return t("网络不可达：不在同一网段");
        return t("连接失败：") + m;
    }

    public void close() {
        if (closed) { closeQuietly(); return; }
        closed = true;
        closeQuietly();
        listener.onStatus(t("已断开"));
        listener.onClosed(t("已断开"));
    }

    private void closeQuietly() {
        try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
        socket = null; in = null; out = null; ready = false;
    }

    // ================= 命令 =================

    public void shell(final String command) {
        if (!isReady()) {
            listener.onText(t("（未连接，先连接设备）\n"));
            return;
        }
        final int local = nextLocalId.getAndAdd(2);
        new Thread(() -> {
            try {
                send(OPEN, local, 0, ("shell:" + command + "\u0000").getBytes("UTF-8"));
            } catch (Exception e) {
                listener.onText(t("发送失败：") + e.getMessage() + "\n");
            }
        }, "adb-open").start();
    }

    // ================= 收包 =================

    private void readLoop() throws Exception {
        byte[] hdr = new byte[24];
        while (!closed) {
            if (!readFully(hdr)) break;
            String cmd = new String(hdr, 0, 4, "UTF-8");
            long magic = le32(hdr, 20);
            long expect = (cmd.equals(CNXN) ? 0x4e584e43L : cmd.equals(AUTH) ? 0x48545541L
                    : cmd.equals(OPEN) ? 0x4e45504fL : cmd.equals(OKAY) ? 0x59414b4fL
                    : cmd.equals(CLSE) ? 0x45534c43L : cmd.equals(WRTE) ? 0x45545257L : -1) ^ 0xFFFFFFFFL;
            if (magic != expect) { listener.onText(t("协议校验失败，断开\n")); break; }
            int arg0 = (int) le32(hdr, 4);
            int arg1 = (int) le32(hdr, 8);
            int len = (int) le32(hdr, 12);
            byte[] data = new byte[Math.max(0, Math.min(len, 1 << 20))];
            if (len > 0 && !readFully(data)) break;

            if (cmd.equals(CNXN)) {
                ready = true;
                String banner = new String(data, "UTF-8").trim();
                listener.onStatus(t("已连接"));
                listener.onText(t("已连接 ") + (banner.isEmpty() ? "device" : banner) + "\n");
            } else if (cmd.equals(AUTH)) {
                if (arg0 == A_AUTH_TOKEN) {
                    authTokens++;
                    if (authTokens == 1) {
                        send(AUTH, A_AUTH_SIGNATURE, 0, sign(data));
                        listener.onStatus(t("正在用已保存的密钥验证…"));
                    } else if (pubB64 != null) {
                        send(AUTH, A_AUTH_RSAPUBLICKEY, 0,
                                (pubB64 + " ik@android" + "\u0000").getBytes("UTF-8"));
                        listener.onStatus(t("已发送本机公钥"));
                        listener.onText(t("【请在那台设备屏幕上点「允许 USB 调试」】\n"));
                    } else {
                        listener.onText(t("本机密钥生成失败，无法完成 ADB 授权\n"));
                    }
                } else {
                    listener.onText(t("设备拒绝了密钥，请在设备上撤销旧授权后重连\n"));
                }
            } else if (cmd.equals(WRTE)) {
                listener.onText(new String(data, "UTF-8"));
                send(OKAY, arg0, arg1, new byte[0]);
            } else if (cmd.equals(CLSE)) {
                listener.onText("\n");   // 一条命令结束，回到提示符
            } else if (cmd.equals(OKAY)) {
                // stream 就绪/对端确认，忽略
            }
        }
        if (!closed) {
            listener.onText(t("\n（连接已断开）\n"));
            listener.onClosed(t("连接已断开"));
        }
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

    private void send(String cmd, int arg0, int arg1, byte[] data) throws Exception {
        OutputStream o = out;
        if (o == null) throw new IOException(t("未连接"));
        int len = data == null ? 0 : data.length;
        byte[] pkt = new byte[24 + len];
        putAscii(pkt, 0, cmd);
        put32(pkt, 4, arg0);
        put32(pkt, 8, arg1);
        put32(pkt, 12, len);
        put32(pkt, 16, checksum(data));
        put32(pkt, 20, (cmd.equals(CNXN) ? 0x4e584e43 : cmd.equals(AUTH) ? 0x48545541
                : cmd.equals(OPEN) ? 0x4e45504f : cmd.equals(OKAY) ? 0x59414b4f
                : cmd.equals(CLSE) ? 0x45534c43 : 0x45545257) ^ 0xFFFFFFFF);
        if (len > 0) System.arraycopy(data, 0, pkt, 24, len);
        synchronized (this) { o.write(pkt); o.flush(); }
    }

    private static final String CNXN = "CNXN", AUTH = "AUTH", OPEN = "OPEN",
            OKAY = "OKAY", CLSE = "CLSE", WRTE = "WRTE";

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

    // ================= 密钥 =================

    private void ensureKey(Context ctx) {
        if (priv != null && pubB64 != null) return;
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String pk8 = sp.getString(K_PRIV, null);
            String pub = sp.getString(K_PUB, null);
            if (pk8 != null && pub != null) {
                KeyFactory kf = KeyFactory.getInstance("RSA");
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
        } catch (Throwable t) {
            listener.onText(t("生成密钥失败：") + t + "\n");
        }
    }

    /** adb 要求的公钥结构：len / n0inv / modulus(小端 32 位字) / rr / exponent */
    private static String encodePub(RSAPublicKey pub) {
        BigInteger n = pub.getModulus();
        int words = (n.bitLength() + 31) / 32;
        BigInteger mask = BigInteger.valueOf(0xFFFFFFFFL);
        BigInteger mod32 = n.mod(BigInteger.ONE.shiftLeft(32));
        BigInteger two32 = BigInteger.ONE.shiftLeft(32);
        long inv;
        try { inv = mod32.modInverse(two32).longValue(); }
        catch (Throwable t) { inv = 1; }
        long n0inv = (0x100000000L - inv) & 0xFFFFFFFFL;
        BigInteger rr = BigInteger.ONE.shiftLeft(64 * words).mod(n); // 2^(2*32*words) mod n
        int e = pub.getPublicExponent().intValue();

        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        writeWord(bo, words);
        writeWord(bo, (int) n0inv);
        for (int i = 0; i < words; i++) {
            writeWord(bo, n.shiftRight(32 * i).and(mask).intValue());
        }
        for (int i = 0; i < words; i++) {
            writeWord(bo, rr.shiftRight(32 * i).and(mask).intValue());
        }
        writeWord(bo, e);
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
    }

    private static void writeWord(ByteArrayOutputStream bo, int v) {
        bo.write(v & 0xFF);
        bo.write((v >> 8) & 0xFF);
        bo.write((v >> 16) & 0xFF);
        bo.write((v >> 24) & 0xFF);
    }

    private byte[] sign(byte[] token) throws Exception {
        Signature s = Signature.getInstance("SHA1withRSA");
        s.initSign(priv);
        s.update(token);
        return s.sign();
    }
}
