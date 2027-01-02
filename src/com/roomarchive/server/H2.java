package com.roomarchive.server;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 5.6.113：HTTP/2 帧解析（只在旁边看，不动字节）。
 *
 * 思路：两个方向都协商成 h2 之后，代理只做字节搬运——把解出来的明文原样写给对端。
 * 因为客户端和上游本来就是同一对端，SETTINGS / 流控 / 优先级都是逐跳语义，原样透传等于直连，
 * 不会像重组那样把自己绕死。同时另开一份解析，喂给 sink 记账（URL、头、正文、状态）。
 *
 * 所以这个类是纯旁路：解析失败绝不抛给调用方，最多这一条记录不全。
 */
final class H2 {

    private H2() {}

    interface Sink {
        /** 请求头（:method / :path / :authority） */
        void onReqHeaders(int streamId, String method, String path, String authority, Map<String, String> headers);

        void onReqData(int streamId, byte[] b, int off, int len);

        /** 响应头（:status） */
        void onResHeaders(int streamId, int status, Map<String, String> headers);

        void onResData(int streamId, byte[] b, int off, int len);

        /** 某方向 END_STREAM */
        void onEnd(int streamId, boolean requestSide);

        void onReset(int streamId, int code);
    }

    static final int T_DATA = 0x0, T_HEADERS = 0x1, T_PRIORITY = 0x2, T_RST = 0x3, T_SETTINGS = 0x4,
            T_PUSH = 0x5, T_PING = 0x6, T_GOAWAY = 0x7, T_WINDOW = 0x8, T_CONT = 0x9;

    /** 一个方向的解析器；两个方向各一个，动态表也是各自独立 */
    static final class Parser {
        private final boolean requestSide;
        private final Sink sink;
        private final Hpack.Table table = new Hpack.Table();
        private byte[] buf = new byte[0];
        private int len = 0;
        /** 客户端连接的第一段是 "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"，不先跳过的话整条流都会错位 */
        private boolean prefaceDone;
        private static final byte[] PREFACE = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        /** 正在拼 CONTINUATION 的流号和已攒的 HPACK 片段 */
        private int contStream = -1;
        private boolean contEnd = false;
        private ByteArrayOutputStream cont = null;

        Parser(boolean requestSide, Sink sink) {
            this.requestSide = requestSide;
            this.sink = sink;
        }

        void feed(byte[] b, int off, int n) {
            try {
                if (n <= 0) return;
                if (len + n > buf.length) {
                    byte[] nb = new byte[Math.max(len + n, buf.length * 2 + 1024)];
                    System.arraycopy(buf, 0, nb, 0, len);
                    buf = nb;
                }
                System.arraycopy(b, off, buf, len, n);
                len += n;
                if (!prefaceDone && !skipPreface()) return;
                parse();
            } catch (Throwable ignored) {}
        }

        private boolean skipPreface() {
            int m = Math.min(len, PREFACE.length);
            for (int i = 0; i < m; i++) {
                if (buf[i] != PREFACE[i]) {           // 不是 preface（响应方向本来就没有），直接开解析
                    prefaceDone = true;
                    return true;
                }
            }
            if (len < PREFACE.length) return false;    // 还没收全，等
            System.arraycopy(buf, PREFACE.length, buf, 0, len - PREFACE.length);
            len -= PREFACE.length;
            prefaceDone = true;
            return true;
        }

        private void parse() {
            int p = 0;
            while (len - p >= 9) {
                int l = ((buf[p] & 0xFF) << 16) | ((buf[p + 1] & 0xFF) << 8) | (buf[p + 2] & 0xFF);
                int type = buf[p + 3] & 0xFF;
                int flags = buf[p + 4] & 0xFF;
                int sid = ((buf[p + 5] & 0x7F) << 24) | ((buf[p + 6] & 0xFF) << 16)
                        | ((buf[p + 7] & 0xFF) << 8) | (buf[p + 8] & 0xFF);
                if (len - p - 9 < l) break;         // 帧还没收全
                int body = p + 9;
                try {
                    onFrame(type, flags, sid, body, l);
                } catch (Throwable ignored) {}
                p = body + l;
            }
            if (p > 0) {
                if (p >= len) {
                    len = 0;
                } else {
                    System.arraycopy(buf, p, buf, 0, len - p);
                    len -= p;
                }
            }
        }

        private void onFrame(int type, int flags, int sid, int off, int l) {
            boolean endStream = (flags & 0x1) != 0;
            switch (type) {
                case T_HEADERS: {
                    int p = off, end = off + l;
                    if ((flags & 0x8) != 0 && p < end) {          // PADDED
                        int pad = buf[p] & 0xFF;
                        p++;
                        end -= pad;
                    }
                    if ((flags & 0x20) != 0) p += 5;               // PRIORITY
                    if (p > end) p = end;
                    if ((flags & 0x4) != 0) {
                        headers(sid, p, end, endStream);
                    } else {
                        contStream = sid;
                        contEnd = endStream;      // END_STREAM 只出现在 HEADERS 帧，分片时得记住
                        cont = new ByteArrayOutputStream();
                        cont.write(buf, p, end - p);
                    }
                    break;
                }
                case T_CONT: {
                    if (cont == null || sid != contStream) break;
                    cont.write(buf, off, l);
                    if ((flags & 0x4) != 0) {
                        byte[] all = cont.toByteArray();
                        int s = contStream;
                        boolean es = contEnd;
                        cont = null;
                        contStream = -1;
                        contEnd = false;
                        headers(s, all, 0, all.length, es);
                    }
                    break;
                }
                case T_DATA: {
                    int p = off, end = off + l;
                    if ((flags & 0x8) != 0 && p < end) {           // PADDED
                        int pad = buf[p] & 0xFF;
                        p++;
                        end -= pad;
                    }
                    if (p < end) {
                        if (requestSide) sink.onReqData(sid, buf, p, end - p);
                        else sink.onResData(sid, buf, p, end - p);
                    }
                    if (endStream) sink.onEnd(sid, requestSide);
                    break;
                }
                case T_RST: {
                    int code = 0;
                    if (l >= 4) code = ((buf[off] & 0xFF) << 24) | ((buf[off + 1] & 0xFF) << 16)
                            | ((buf[off + 2] & 0xFF) << 8) | (buf[off + 3] & 0xFF);
                    sink.onReset(sid, code);
                    break;
                }
                default:
                    break;
            }
        }

        private void headers(int sid, int off, int end, boolean endStream) {
            headers(sid, buf, off, end - off, endStream);
        }

        private void headers(int sid, byte[] src, int off, int n, boolean endStream) {
            List<String[]> hs = Hpack.decode(src, off, off + n, table);
            if (hs.isEmpty()) return;
            if (requestSide) {
                String method = "", path = "", auth = "";
                Map<String, String> rest = new LinkedHashMap<>();
                for (String[] e : hs) {
                    String k = e[0] == null ? "" : e[0];
                    String v = e[1] == null ? "" : e[1];
                    if (k.equals(":method")) method = v;
                    else if (k.equals(":path")) path = v;
                    else if (k.equals(":authority") || k.equals("host")) auth = auth.isEmpty() ? v : auth;
                    else if (!k.startsWith(":")) rest.put(k, v);
                }
                sink.onReqHeaders(sid, method, path, auth, rest);
                if (endStream) sink.onEnd(sid, true);
            } else {
                int status = 0;
                Map<String, String> rest = new LinkedHashMap<>();
                for (String[] e : hs) {
                    String k = e[0] == null ? "" : e[0];
                    String v = e[1] == null ? "" : e[1];
                    if (k.equals(":status")) {
                        try { status = Integer.parseInt(v.trim()); } catch (Throwable ignored) {}
                    } else if (!k.startsWith(":")) rest.put(k, v);
                }
                sink.onResHeaders(sid, status, rest);
                if (endStream) sink.onEnd(sid, false);
            }
        }
    }

    /** 把双向的流攒成一条条记录（Mitm 那边用，测试里也用） */
    static final class Streams implements Sink {
        static final class S {
            String method = "", path = "", authority = "";
            Map<String, String> reqH = new LinkedHashMap<>();
            Map<String, String> resH = new LinkedHashMap<>();
            int status;
            final ByteArrayOutputStream reqB = new ByteArrayOutputStream();
            final ByteArrayOutputStream resB = new ByteArrayOutputStream();
            long t0 = System.currentTimeMillis();
            long t1;
            boolean reqDone, resDone, pushed;
            String err = "";
        }

        interface Out {
            void emit(S s);
        }

        private final Map<Integer, S> map = new LinkedHashMap<>();
        private final Out out;
        private final int cap;

        Streams(Out out, int bodyCap) {
            this.out = out;
            this.cap = Math.max(256, bodyCap);
        }

        private synchronized S get(int sid) {
            S s = map.get(sid);
            if (s == null) {
                s = new S();
                map.put(sid, s);
            }
            return s;
        }

        public synchronized void onReqHeaders(int sid, String method, String path, String authority, Map<String, String> h) {
            S s = get(sid);
            if (method != null && !method.isEmpty()) s.method = method;
            if (path != null && !path.isEmpty()) s.path = path;
            if (authority != null && !authority.isEmpty()) s.authority = authority;
            s.reqH.putAll(h);
        }

        public synchronized void onReqData(int sid, byte[] b, int off, int len) {
            S s = get(sid);
            if (s.reqB.size() < cap) s.reqB.write(b, off, Math.min(len, cap - s.reqB.size()));
        }

        public synchronized void onResHeaders(int sid, int status, Map<String, String> h) {
            S s = get(sid);
            if (status > 0) s.status = status;
            s.resH.putAll(h);
            if (s.t1 == 0) s.t1 = System.currentTimeMillis();
        }

        public synchronized void onResData(int sid, byte[] b, int off, int len) {
            S s = get(sid);
            if (s.resB.size() < cap) s.resB.write(b, off, Math.min(len, cap - s.resB.size()));
        }

        public synchronized void onEnd(int sid, boolean requestSide) {
            S s = map.get(sid);
            if (s == null) return;
            if (requestSide) s.reqDone = true;
            else s.resDone = true;
            maybePush(s);
        }

        public synchronized void onReset(int sid, int code) {
            S s = map.get(sid);
            if (s == null) return;
            s.err = "流被重置（code " + code + "）";
            s.resDone = true;
            maybePush(s);
        }

        private void maybePush(S s) {
            if (s.pushed) return;
            if (s.resDone) {
                s.pushed = true;
                if (s.t1 == 0) s.t1 = System.currentTimeMillis();
                try { out.emit(s); } catch (Throwable ignored) {}
            }
        }

        /** 连接要关了：把还没等到 END_STREAM 的也吐出来，别丢 */
        synchronized List<S> drain() {
            List<S> rest = new ArrayList<>();
            for (S s : map.values()) {
                if (!s.pushed) {
                    s.pushed = true;
                    rest.add(s);
                }
            }
            map.clear();
            return rest;
        }

        synchronized void clear() {
            map.clear();
        }
    }
}
