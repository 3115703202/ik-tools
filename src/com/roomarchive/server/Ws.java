package com.roomarchive.server;

import java.nio.charset.StandardCharsets;

/**
 * 5.6.113：WebSocket 帧解析（只读不改）。
 *
 * 解密后的 h2 / http1.1 连接里，握手成功（101）之后跑的就是这些帧。
 * 这里只把文本帧拼成一段可读内容、数一下帧数，二进制帧只记大小，不动转发。
 */
final class Ws {

    /** 一个方向的帧累积器 */
    static final class Side {
        private byte[] buf = new byte[8192];
        private int len;
        final StringBuilder text = new StringBuilder();
        int frames;
        long bytes;
        long pings;
        boolean closed;
        int code = -1;

        void feed(byte[] d, int n, int cap) {
            if (d == null || n <= 0) return;
            if (len + n > buf.length) {
                byte[] b2 = new byte[Math.max(buf.length * 2, len + n)];
                System.arraycopy(buf, 0, b2, 0, len);
                buf = b2;
            }
            System.arraycopy(d, 0, buf, len, n);
            len += n;
            try { parse(cap); } catch (Throwable ignored) {}
        }

        private void parse(int cap) {
            while (true) {
                if (len < 2) return;
                int op = buf[0] & 0x0F;
                boolean masked = (buf[1] & 0x80) != 0;
                long plen = buf[1] & 0x7F;
                int p = 2;
                if (plen == 126) {
                    if (len < 4) return;
                    plen = ((buf[2] & 0xFF) << 8) | (buf[3] & 0xFF);
                    p = 4;
                } else if (plen == 127) {
                    if (len < 10) return;
                    plen = 0;
                    for (int i = 0; i < 8; i++) plen = (plen << 8) | (buf[2 + i] & 0xFF);
                    p = 10;
                }
                if (plen < 0 || plen > 16L * 1024 * 1024) { len = 0; return; }   // 脏数据，丢掉
                int mk = masked ? 4 : 0;
                if (len < p + mk + (int) plen) return;
                byte[] pay = new byte[(int) plen];
                System.arraycopy(buf, p + mk, pay, 0, pay.length);
                if (masked) {
                    for (int i = 0; i < pay.length; i++) pay[i] ^= buf[p + (i & 3)];
                }
                frames++;
                bytes += plen;
                if (op == 0x1 && text.length() < cap) {
                    String s = new String(pay, StandardCharsets.UTF_8);
                    int room = cap - text.length();
                    text.append(room >= s.length() ? s : s.substring(0, room));
                } else if (op == 0x8) {
                    closed = true;
                    if (pay.length >= 2) code = ((pay[0] & 0xFF) << 8) | (pay[1] & 0xFF);
                } else if (op == 0x9 || op == 0xA) {
                    pings++;
                }
                int used = p + mk + (int) plen;
                System.arraycopy(buf, used, buf, 0, len - used);
                len -= used;
            }
        }

        void clear() {
            text.setLength(0);
            frames = 0;
            bytes = 0;
            pings = 0;
            closed = false;
            code = -1;
        }

        String summary() {
            if (frames == 0) return "";
            StringBuilder sb = new StringBuilder();
            sb.append(frames).append(" 帧 · ").append(bytes).append(" B");
            if (pings > 0) sb.append(" · ping/pong ").append(pings);
            if (closed) sb.append(" · 已关闭").append(code > 0 ? "（" + code + "）" : "");
            if (text.length() > 0) sb.append("\n").append(text);
            return sb.toString();
        }
    }
}
