package com.roomarchive.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 5.6.113：HPACK 解码器（RFC 7541）。
 *
 * 为什么手写：h2 的头全是 HPACK 编码的，不拆这层就只能看到流号，看不到 URL 和头。
 * 只做解码（代理不需要编码，除了断点改包那一条，那里走 HTTP/1.1），所以代码量比一个完整实现小一半。
 *
 * 三块：静态表 61 项、动态表（FIFO，索引从 62 起）、Huffman 码表 257 项（字节 0..255 + EOS 256）。
 * Huffman 表是标准常量，谁也没法手写，是从 RFC 附录 B 逐项抄进数组的。
 */
final class Hpack {

    private Hpack() {}

    /** 静态表：name / value（无 value 的填 null） */
    private static final String[] SN = {
            ":authority", ":method", ":method", ":path", ":path", ":scheme",
            ":scheme", ":status", ":status", ":status", ":status", ":status",
            ":status", ":status", "accept-charset", "accept-encoding", "accept-language", "accept-ranges",
            "accept", "access-control-allow-origin", "age", "allow", "authorization", "cache-control",
            "content-disposition", "content-encoding", "content-language", "content-length", "content-location", "content-range",
            "content-type", "cookie", "date", "etag", "expect", "expires",
            "from", "host", "if-match", "if-modified-since", "if-none-match", "if-range",
            "if-unmodified-since", "last-modified", "link", "location", "max-forwards", "proxy-authenticate",
            "proxy-authorization", "range", "referer", "refresh", "retry-after", "server",
            "set-cookie", "strict-transport-security", "transfer-encoding", "user-agent", "vary", "via",
            "www-authenticate"
    };
    private static final String[] SV = {
            null, "GET", "POST", "/", "/index.html", "http",
            "https", "200", "204", "206", "304", "400",
            "404", "500", null, "gzip, deflate", null, null,
            null, null, null, null, null, null,
            null, null, null, null, null, null,
            null, null, null, null, null, null,
            null, null, null, null, null, null,
            null, null, null, null, null, null,
            null, null, null, null, null, null,
            null, null, null, null, null, null,
            null
    };


    private static final int[] HC = {
        8184,8388568,268435426,268435427,268435428,268435429,268435430,268435431,268435432,16777194,
        1073741820,268435433,268435434,1073741821,268435435,268435436,268435437,268435438,268435439,268435440,
        268435441,268435442,1073741822,268435443,268435444,268435445,268435446,268435447,268435448,268435449,
        268435450,268435451,20,1016,1017,4090,8185,21,248,2042,
        1018,1019,249,2043,250,22,23,24,0,1,
        2,25,26,27,28,29,30,31,92,251,
        32764,32,4091,1020,8186,33,93,94,95,96,
        97,98,99,100,101,102,103,104,105,106,
        107,108,109,110,111,112,113,114,252,115,
        253,8187,524272,8188,16380,34,32765,3,35,4,
        36,5,37,38,39,6,116,117,40,41,
        42,7,43,118,44,8,9,45,119,120,
        121,122,123,32766,2044,16381,8189,268435452,1048550,4194258,
        1048551,1048552,4194259,4194260,4194261,8388569,4194262,8388570,8388571,8388572,
        8388573,8388574,16777195,8388575,16777196,16777197,4194263,8388576,16777198,8388577,
        8388578,8388579,8388580,2097116,4194264,8388581,4194265,8388582,8388583,16777199,
        4194266,2097117,1048553,4194267,4194268,8388584,8388585,2097118,8388586,4194269,
        4194270,16777200,2097119,4194271,8388587,8388588,2097120,2097121,4194272,2097122,
        8388589,4194273,8388590,8388591,1048554,4194274,4194275,4194276,8388592,4194277,
        4194278,8388593,67108832,67108833,1048555,524273,4194279,8388594,4194280,33554412,
        67108834,67108835,67108836,134217694,134217695,67108837,16777201,33554413,524274,2097123,
        67108838,134217696,134217697,67108839,134217698,16777202,2097124,2097125,67108840,67108841,
        268435453,134217699,134217700,134217701,1048556,16777203,1048557,2097126,4194281,2097127,
        2097128,8388595,4194282,4194283,33554414,33554415,16777204,16777205,67108842,8388596,
        67108843,134217702,67108844,67108845,134217703,134217704,134217705,134217706,134217707,268435454,
        134217708,134217709,134217710,134217711,134217712,67108846,1073741823
    };
    private static final byte[] HL = {
        13,23,28,28,28,28,28,28,28,24,30,28,28,30,28,28,28,28,28,28,
        28,28,30,28,28,28,28,28,28,28,28,28,6,10,10,12,13,6,8,11,
        10,10,8,11,8,6,6,6,5,5,5,6,6,6,6,6,6,6,7,8,
        15,6,12,10,13,6,7,7,7,7,7,7,7,7,7,7,7,7,7,7,
        7,7,7,7,7,7,7,7,8,7,8,13,19,13,14,6,15,5,6,5,
        6,5,6,6,6,5,7,7,6,6,6,5,6,7,6,5,5,6,7,7,
        7,7,7,15,11,14,13,28,20,22,20,20,22,22,22,23,22,23,23,23,
        23,23,24,23,24,24,22,23,24,23,23,23,23,21,22,23,22,23,23,24,
        22,21,20,22,22,23,23,21,23,22,22,24,21,22,23,23,21,21,22,21,
        23,22,23,23,20,22,22,22,23,22,22,23,26,26,20,19,22,23,22,25,
        26,26,26,27,27,26,24,25,19,21,26,27,27,26,27,24,21,21,26,26,
        28,27,27,27,20,24,20,21,22,21,21,23,22,22,25,25,24,24,26,23,
        26,27,26,26,27,27,27,27,27,28,27,27,27,27,27,26,30
    };

    private static final HashMap<Integer, Integer> HT = new HashMap<>(512);

    static {
        for (int i = 0; i < HC.length; i++) {
            HT.put((HL[i] << 24) | HC[i], i);
        }
    }

    /** 动态表：索引 62 起，最新的在前 */
    static final class Table {
        private final ArrayList<String[]> dyn = new ArrayList<>();
        private int maxSize = 4096;
        private int size = 0;

        void setMax(int m) {
            maxSize = Math.max(0, Math.min(65536, m));
            shrink();
        }

        private static int entrySize(String n, String v) {
            return 32 + (n == null ? 0 : n.length()) + (v == null ? 0 : v.length());
        }

        void add(String n, String v) {
            int es = entrySize(n, v);
            if (es > maxSize) {
                dyn.clear();
                size = 0;
                return;
            }
            dyn.add(0, new String[]{n, v});
            size += es;
            shrink();
        }

        private void shrink() {
            while (!dyn.isEmpty() && size > maxSize) {
                String[] e = dyn.remove(dyn.size() - 1);
                size -= entrySize(e[0], e[1]);
            }
        }

        String[] get(int idx) {
            int i = idx - 62;
            if (i < 0 || i >= dyn.size()) return null;
            return dyn.get(i);
        }
    }

    /**
     * 解一整段 HEADERS / CONTINUATION 的 payload。
     * 所有异常都咽掉并返回已解出的部分——抓包宁可头缺几条，也不能让解析异常把连接搞挂。
     */
    static List<String[]> decode(byte[] b, int off, int end, Table t) {
        List<String[]> out = new ArrayList<>();
        int p = off;
        try {
            while (p < end) {
                int c = b[p] & 0xFF;
                if ((c & 0x80) != 0) {
                    // 索引头字段
                    long[] r = readInt(b, p, end, 7);
                    if (r == null) break;
                    String[] e = lookup(t, (int) r[0]);
                    if (e != null) out.add(new String[]{e[0], e[1] == null ? "" : e[1]});
                    p = (int) r[1];
                } else if ((c & 0x40) != 0) {
                    long[] r = readInt(b, p, end, 6);
                    if (r == null) break;
                    String[] e = addLiteral(b, (int) r[0], (int) r[1], end, t, true);
                    if (e == null) break;
                    out.add(e);
                    p = lastPos;
                } else if ((c & 0x20) != 0) {
                    long[] r = readInt(b, p, end, 5);
                    if (r == null) break;
                    t.setMax((int) r[0]);
                    p = (int) r[1];
                } else {
                    // 0000 无索引 / 0001 永不索引
                    long[] r = readInt(b, p, end, 4);
                    if (r == null) break;
                    String[] e = addLiteral(b, (int) r[0], (int) r[1], end, t, false);
                    if (e == null) break;
                    out.add(e);
                    p = lastPos;
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** addLiteral 解完后的位置（省得为了多返回值再造一个类） */
    private static int lastPos = 0;

    private static String[] addLiteral(byte[] b, int nameIdx, int p, int end, Table t, boolean index) {
        String name;
        if (nameIdx > 0) {
            String[] e = lookup(t, nameIdx);
            name = e == null ? "" : e[0];
        } else {
            Object[] s = readStr(b, p, end);
            if (s == null) return null;
            name = (String) s[0];
            p = (Integer) s[1];
        }
        Object[] s2 = readStr(b, p, end);
        if (s2 == null) return null;
        String value = (String) s2[0];
        lastPos = (Integer) s2[1];
        if (index && !name.isEmpty()) t.add(name, value);
        return new String[]{name, value};
    }

    private static String[] lookup(Table t, int idx) {
        if (idx <= 0) return null;
        if (idx <= 61) return new String[]{SN[idx - 1], SV[idx - 1] == null ? "" : SV[idx - 1]};
        return t.get(idx);
    }

    /** 返回 {值, 新位置} */
    private static Object[] readStr(byte[] b, int p, int end) {
        try {
            if (p >= end) return null;
            boolean huff = (b[p] & 0x80) != 0;
            long[] r = readInt(b, p, end, 7);
            if (r == null) return null;
            int len = (int) r[0];
            int q = (int) r[1];
            if (len < 0 || q + len > end) return null;
            String s = huff ? huffDecode(b, q, len) : new String(b, q, len, java.nio.charset.StandardCharsets.ISO_8859_1);
            return new Object[]{s, q + len};
        } catch (Throwable t) {
            return null;
        }
    }

    /** 前缀整数（RFC 7541 §5.1），返回 {值, 新位置} */
    private static long[] readInt(byte[] b, int p, int end, int prefix) {
        if (p >= end) return null;
        int mask = (1 << prefix) - 1;
        long v = b[p] & mask;
        p++;
        if (v < mask) return new long[]{v, p};
        int shift = 0;
        while (p < end) {
            int c = b[p++] & 0xFF;
            v += (long) (c & 0x7F) << shift;
            shift += 7;
            if ((c & 0x80) == 0) break;
            if (shift > 42) return null;
        }
        return new long[]{v, p};
    }

    /** Huffman 解码（逐位走码表） */
    static String huffDecode(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        int code = 0, bits = 0;
        for (int i = 0; i < len; i++) {
            int cur = b[off + i] & 0xFF;
            for (int bit = 7; bit >= 0; bit--) {
                code = (code << 1) | ((cur >> bit) & 1);
                bits++;
                Integer sym = HT.get((bits << 24) | code);
                if (sym != null) {
                    if (sym == 256) return sb.toString();   // EOS
                    sb.append((char) (int) sym);
                    code = 0;
                    bits = 0;
                } else if (bits >= 30) {
                    return sb.toString();
                }
            }
        }
        return sb.toString();
    }
}
