package com.roomarchive.server;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * 5.6.112：PC 局域网看板。
 *
 * 手机上翻几千条抓包记录很痛苦，所以这里起一个极小的 HTTP 服务：电脑浏览器打开就能实时看列表、
 * 看详情、复制 cURL、下载 HAR。
 *
 * 三条安全底线，缺一条都不做：
 * 1. 只接受同网段（site-local）与回环的连接——公网 IP、运营商地址直接掐断。
 * 2. 每次启动随机 6 位数字口令，所有接口（含页面本身）都要带 k= 才响应，防止同 WiFi 的旁人蹭看。
 * 3. 只读为主：唯一能改状态的接口是「清空」，也要口令；不提供下载任意文件的能力。
 */
public final class NetCapServer {

    private NetCapServer() {}

    public static final int PORT = 8788;

    private static ServerSocket ss;
    private static Thread loop;
    private static volatile boolean running;
    private static volatile String token = "";

    public static boolean isRunning() {
        return running;
    }

    public static String token() {
        return token;
    }

    public static String url() {
        String ip = wifiIp();
        if (ip == null || ip.isEmpty()) return "";
        return "http://" + ip + ":" + PORT + "/?k=" + token;
    }

    public static synchronized String start(Context c) throws Exception {
        if (running) return token;
        final Context app = c.getApplicationContext();
        token = String.valueOf(100000 + (int) (Math.random() * 900000));
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(PORT), 16);
        ss = s;
        running = true;
        loop = new Thread(() -> {
            while (running) {
                try {
                    final Socket cli = ss.accept();
                    Thread t = new Thread(() -> handle(app, cli), "netcap-http");
                    t.setDaemon(true);
                    t.start();
                } catch (Throwable t) {
                    if (!running) return;
                    try { Thread.sleep(200); } catch (Throwable ignored) {}
                }
            }
        }, "netcap-http-accept");
        loop.setDaemon(true);
        loop.start();
        return token;
    }

    public static synchronized void stop() {
        running = false;
        try { if (ss != null) ss.close(); } catch (Throwable ignored) {}
        ss = null;
        token = "";
    }

    /** 本机 WiFi 的 IPv4，拿不到返回空串 */
    public static String wifiIp() {
        String best = "";
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.ROOT);
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress a = as.nextElement();
                    if (!(a instanceof Inet4Address)) continue;
                    if (!a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    // wlan 优先，其次是其它；tun（VPN 虚拟网卡）要跳过，否则给出去的是代理网段地址
                    if (nm.startsWith("wlan") || nm.startsWith("ap")) return ip;
                    if (nm.startsWith("tun") || nm.startsWith("ppp")) continue;
                    if (best.isEmpty()) best = ip;
                }
            }
        } catch (Throwable ignored) {}
        return best;
    }

    private static boolean allow(InetAddress a) {
        if (a == null) return false;
        return a.isLoopbackAddress() || a.isSiteLocalAddress();
    }

    private static void handle(Context c, Socket cli) {
        try {
            cli.setSoTimeout(15000);
            if (!allow(cli.getInetAddress())) {
                cli.close();
                return;
            }
            // 5.6.116：原来只读请求头、正文直接丢掉；断点改包要能收 POST 的 JSON，改成按 Content-Length 读字节
            java.io.InputStream raw = cli.getInputStream();
            String line = readLine(raw);
            if (line == null || line.isEmpty()) { cli.close(); return; }
            String[] parts = line.split(" ");
            if (parts.length < 2) { cli.close(); return; }
            String method = parts[0];
            String target = parts[1];
            int clen = 0;
            String h;
            int guard = 0;
            while ((h = readLine(raw)) != null && !h.isEmpty() && guard++ < 100) {
                int idx = h.indexOf(':');
                if (idx > 0 && h.substring(0, idx).trim().equalsIgnoreCase("content-length")) {
                    try { clen = Integer.parseInt(h.substring(idx + 1).trim()); } catch (Throwable ignored) {}
                }
            }
            String reqBody = "";
            if (clen > 0) {
                int cap = Math.min(clen, 512 * 1024);
                byte[] bb = new byte[cap];
                int off = 0;
                while (off < cap) {
                    int n = raw.read(bb, off, cap - off);
                    if (n <= 0) break;
                    off += n;
                }
                reqBody = new String(bb, 0, off, StandardCharsets.UTF_8);
            }

            String path = target;
            String qs = "";
            int qi = target.indexOf('?');
            if (qi >= 0) {
                path = target.substring(0, qi);
                qs = target.substring(qi + 1);
            }
            String k = param(qs, "k");
            OutputStream out = cli.getOutputStream();

            if (!token.isEmpty() && !token.equals(k)) {
                send(out, 403, "text/plain; charset=utf-8", "口令不对。地址栏里要带 ?k=手机页面上显示的那 6 位数字。");
                return;
            }

            if (path.equals("/") || path.equals("/index.html")) {
                send(out, 200, "text/html; charset=utf-8", page(c));
                return;
            }
            if (path.equals("/api/list")) {
                long after = 0;
                try { after = Long.parseLong(param(qs, "after")); } catch (Throwable ignored) {}
                send(out, 200, "application/json; charset=utf-8", listJson(after));
                return;
            }
            if (path.equals("/api/rec")) {
                long id = -1;
                try { id = Long.parseLong(param(qs, "id")); } catch (Throwable ignored) {}
                String json = recJson(id);
                if (json == null) send(out, 404, "application/json; charset=utf-8", "{\"error\":\"not found\"}");
                else send(out, 200, "application/json; charset=utf-8", json);
                return;
            }
            if (path.equals("/api/har")) {
                List<NetCapture.Rec> all = NetCapture.snapshot();
                String body = NetCapture.harJson(c, all);
                send(out, 200, "application/json; charset=utf-8", body);
                return;
            }
            if (path.equals("/api/pending")) {
                send(out, 200, "application/json; charset=utf-8", pendingJson());
                return;
            }
            if (path.equals("/api/release")) {
                String rr = release(reqBody, qs);
                send(out, 200, "application/json; charset=utf-8", rr);
                return;
            }
            if (path.equals("/api/clear")) {
                NetCapture.clearAll(c);
                send(out, 200, "application/json; charset=utf-8", "{\"ok\":true}");
                return;
            }
            if (path.equals("/api/state")) {
                JSONObject o = new JSONObject();
                o.put("running", running);
                o.put("count", NetCapture.snapshot().size());
                o.put("vpn", NetCaptureVpnService.isRunning());
                send(out, 200, "application/json; charset=utf-8", o.toString());
                return;
            }
            send(out, 404, "text/plain; charset=utf-8", "not found");
        } catch (Throwable ignored) {
        } finally {
            try { cli.close(); } catch (Throwable ignored) {}
        }
    }

    /** 按 \n 读一行（去掉行尾 \r），非 InputStream 的字符集问题在这儿一次解决 */
    private static String readLine(java.io.InputStream in) {
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            int b;
            while ((b = in.read()) >= 0) {
                if (b == '\n') break;
                if (b != '\r') bo.write(b);
                if (bo.size() > 8192) break;
            }
            if (b < 0 && bo.size() == 0) return null;
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 断点待处理清单：电脑上能看见等着处理的那几条，才谈得上在电脑上处理 */
    private static String pendingJson() {
        JSONObject o = new JSONObject();
        org.json.JSONArray arr = new org.json.JSONArray();
        java.util.List<NetBreak.Hit> list = NetBreak.pending();
        long now = System.currentTimeMillis();
        for (NetBreak.Hit h : list) {
            try {
                JSONObject it = new JSONObject();
                it.put("id", h.id);
                it.put("ts", h.ts);
                it.put("age", (now - h.ts) / 1000);
                it.put("host", h.host == null ? "" : h.host);
                it.put("method", h.method == null ? "" : h.method);
                it.put("url", h.url == null ? "" : h.url);
                StringBuilder hb = new StringBuilder();
                if (h.headers != null) {
                    for (java.util.Map.Entry<String, String> e : h.headers.entrySet()) {
                        hb.append(e.getKey()).append(": ").append(String.valueOf(e.getValue())).append('\n');
                    }
                }
                it.put("headers", hb.toString());
                String body = "";
                if (h.body != null && h.body.length > 0) {
                    body = new String(h.body, StandardCharsets.UTF_8);
                    if (body.length() > 20000) body = body.substring(0, 20000) + "\n…(已截断)";
                }
                it.put("body", body);
                arr.put(it);
            } catch (Throwable ignored) {}
        }
        try {
            o.put("ok", true);
            o.put("n", arr.length());
            o.put("items", arr);
        } catch (Throwable ignored) {}
        return o.toString();
    }

    /** 电脑端点「放行 / 改后放行 / 丢弃」后落到这里，直接喂给挂在手机上等着的连接 */
    private static String release(String reqBody, String qs) {
        JSONObject res = new JSONObject();
        try {
            JSONObject in;
            if (reqBody != null && reqBody.trim().startsWith("{")) in = new JSONObject(reqBody);
            else {
                in = new JSONObject();
                in.put("id", Long.parseLong(param(qs, "id")));
                in.put("action", Integer.parseInt(param(qs, "action")));
                String u = param(qs, "url"), hh = param(qs, "headers"), bd = param(qs, "body");
                if (!u.isEmpty()) in.put("url", u);
                if (!hh.isEmpty()) in.put("headers", hh);
                if (!bd.isEmpty()) in.put("body", bd);
            }
            long id = in.optLong("id", -1);
            int act = in.optInt("action", 1);
            if (id <= 0 || (act != 1 && act != 2 && act != 3)) {
                res.put("ok", false);
                res.put("error", "id/action 不对");
                return res.toString();
            }
            NetBreak.Hit hit = null;
            for (NetBreak.Hit h : NetBreak.pending()) {
                if (h.id == id) { hit = h; break; }
            }
            if (hit == null) {
                res.put("ok", false);
                res.put("error", "这条已经超时或已被处理");
                return res.toString();
            }
            String url = in.has("url") ? in.optString("url", null) : null;
            String hs = in.has("headers") ? in.optString("headers", null) : null;
            String bd = in.has("body") ? in.optString("body", null) : null;
            NetBreak.answer(hit, act, url, hs, bd);
            res.put("ok", true);
            res.put("id", id);
            res.put("action", act);
            return res.toString();
        } catch (Throwable t) {
            try { res.put("ok", false); res.put("error", String.valueOf(t)); } catch (Throwable ignored) {}
            return res.toString();
        }
    }

    private static String param(String qs, String name) {
        if (qs == null || qs.isEmpty()) return "";
        for (String kv : qs.split("&")) {
            int eq = kv.indexOf('=');
            String k = eq < 0 ? kv : kv.substring(0, eq);
            if (!k.equals(name)) continue;
            String v = eq < 0 ? "" : kv.substring(eq + 1);
            try { return java.net.URLDecoder.decode(v, "UTF-8"); }
            catch (Throwable t) { return v; }
        }
        return "";
    }

    private static void send(OutputStream out, int code, String mime, String body) {
        try {
            byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            PrintWriter w = new PrintWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), false);
            w.print("HTTP/1.1 " + code + " " + reason(code) + "\r\n");
            w.print("Content-Type: " + mime + "\r\n");
            w.print("Content-Length: " + b.length + "\r\n");
            w.print("Cache-Control: no-store\r\n");
            w.print("Connection: close\r\n\r\n");
            w.flush();
            out.write(b);
            out.flush();
        } catch (Throwable ignored) {}
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 500: return "Internal Server Error";
            default: return "OK";
        }
    }

    private static String page(Context c) {
        InputStream in = null;
        try {
            in = c.getAssets().open("netcap_board.html");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "<!doctype html><meta charset=utf-8><p>页面文件缺失：assets/netcap_board.html 没打进包。";
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 增量列表：id > after，最多 300 条 */
    private static String listJson(long after) {
        JSONArray arr = new JSONArray();
        List<NetCapture.Rec> all = NetCapture.snapshot();
        int n = 0;
        for (int i = all.size() - 1; i >= 0 && n < 300; i--) {
            NetCapture.Rec r = all.get(i);
            if (r.id <= after) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("ts", r.ts);
                o.put("src", r.src);
                o.put("kind", r.kind);
                o.put("m", r.method);
                o.put("url", r.url);
                o.put("h", r.host);
                o.put("st", r.status);
                o.put("ms", r.ms);
                o.put("zs", r.resSize);
                o.put("app", r.appLabel);
                o.put("note", r.note);
                o.put("err", r.err);
                arr.put(o);
                n++;
            } catch (Throwable ignored) {}
        }
        JSONObject root = new JSONObject();
        try {
            root.put("rows", arr);
            root.put("total", all.size());
            root.put("token", token);
        } catch (Throwable ignored) {}
        return root.toString();
    }

    private static String recJson(long id) {
        for (NetCapture.Rec r : NetCapture.snapshot()) {
            if (r.id != id) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("url", r.url);
                o.put("host", r.host);
                o.put("method", r.method);
                o.put("st", r.status);
                o.put("ms", r.ms);
                o.put("app", r.appLabel == null ? "" : r.appLabel);
                o.put("note", r.note);
                o.put("err", r.err);
                o.put("sni", r.sni);
                JSONObject rh = new JSONObject();
                for (java.util.Map.Entry<String, String> e : r.reqHeaders.entrySet())
                    rh.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
                o.put("rh", rh);
                JSONObject sh = new JSONObject();
                for (java.util.Map.Entry<String, String> e : r.resHeaders.entrySet())
                    sh.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
                o.put("sh", sh);
                o.put("rq", r.reqBody == null ? "" : r.reqBody);
                o.put("sb", r.resBody == null ? "" : r.resBody);
                o.put("curl", NetCapture.curl(r));
                return o.toString();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }
}
