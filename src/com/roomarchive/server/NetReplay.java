package com.roomarchive.server;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.cert.X509Certificate;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 5.6.112：请求重发。
 *
 * 抓包最实用的一步不是「看」，是「改一下再试一次」：换个参数、换个 body 看接口怎么回。
 * 断点（暂停等人工编辑）要改 MITM 主链路，回归面太大，所以先做重发——
 * 一个独立动作，改坏了也不影响正常抓包。
 *
 * 说明：重发走的是本 App 自己的网络栈，目标站点是自签证书时会顺手放宽信任（仅为这次重发），
 * 失败会把真实原因写进记录，不吞。
 */
public final class NetReplay {

    private NetReplay() {}

    public interface Done {
        void run(boolean ok, String note);
    }

    public static void send(final Context c, final NetCapture.Rec base, final String url,
                            final String method, final String body, final Done done) {
        new Thread(() -> {
            long t0 = System.currentTimeMillis();
            HttpURLConnection conn = null;
            String note;
            boolean ok = false;
            try {
                URL u = new URL(url);
                conn = (HttpURLConnection) u.openConnection();
                if (conn instanceof HttpsURLConnection) {
                    // 目标可能是自签/自建证书，这次重发放宽信任，否则一半站点直接连不上
                    HttpsURLConnection hc = (HttpsURLConnection) conn;
                    SSLContext sc = SSLContext.getInstance("TLS");
                    sc.init(null, new TrustManager[]{new X509TrustManager() {
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                        public void checkServerTrusted(X509Certificate[] chain, String authType) {}
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    }}, new java.security.SecureRandom());
                    hc.setSSLSocketFactory(sc.getSocketFactory());
                    hc.setHostnameVerifier(new HostnameVerifier() {
                        public boolean verify(String host, javax.net.ssl.SSLSession s) { return true; }
                    });
                }
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestMethod(method == null || method.isEmpty() ? "GET" : method.toUpperCase());
                // 原请求头照抄，但去掉几个会坏事的
                if (base != null) {
                    for (Map.Entry<String, String> e : base.reqHeaders.entrySet()) {
                        String k = e.getKey();
                        if (k == null) continue;
                        String lk = k.toLowerCase();
                        if (lk.equals("host") || lk.equals("content-length") || lk.equals("connection")
                                || lk.equals("accept-encoding") || lk.equals("transfer-encoding")) continue;
                        try { conn.setRequestProperty(k, e.getValue()); } catch (Throwable ignored) {}
                    }
                }
                boolean hasBody = body != null && !body.isEmpty()
                        && !"GET".equalsIgnoreCase(conn.getRequestMethod())
                        && !"HEAD".equalsIgnoreCase(conn.getRequestMethod());
                if (hasBody) {
                    conn.setDoOutput(true);
                    byte[] b = body.getBytes("UTF-8");
                    conn.setFixedLengthStreamingMode(b.length);
                    OutputStream o = conn.getOutputStream();
                    o.write(b);
                    o.close();
                }
                int st = conn.getResponseCode();
                InputStream in = st >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String text = "";
                long size = 0;
                if (in != null) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    int cap = NetCapture.BODY_MAX * 2;
                    while ((n = in.read(buf)) > 0) {
                        size += n;
                        if (bo.size() < cap) bo.write(buf, 0, n);
                    }
                    in.close();
                    try {
                        text = new String(bo.toByteArray(), charsetOf(conn.getContentType()));
                    } catch (Throwable t) {
                        text = new String(bo.toByteArray(), "UTF-8");
                    }
                }

                NetCapture.Rec r = new NetCapture.Rec();
                r.src = NetCapture.SRC_VPN;
                r.kind = "replay";
                r.method = conn.getRequestMethod();
                r.url = url;
                r.host = u.getHost();
                r.status = st;
                r.ms = System.currentTimeMillis() - t0;
                r.reqSize = hasBody ? body.getBytes("UTF-8").length : 0;
                r.resSize = size;
                r.reqBody = hasBody ? body : "";
                r.resBody = text;
                r.uid = base == null ? -1 : base.uid;
                r.pkg = base == null ? "" : base.pkg;
                r.appLabel = base == null ? "" : base.appLabel;
                r.session = NetCapture.sessionId(c);
                try {
                    for (Map.Entry<String, java.util.List<String>> e : conn.getRequestProperties().entrySet()) {
                        if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                        r.reqHeaders.put(e.getKey(), e.getValue().get(0));
                    }
                } catch (Throwable ignored) {}
                try {
                    Map<String, java.util.List<String>> hs = conn.getHeaderFields();
                    for (Map.Entry<String, java.util.List<String>> e : hs.entrySet()) {
                        if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                        r.resHeaders.put(e.getKey(), e.getValue().get(0));
                    }
                } catch (Throwable ignored) {}
                r.note = "重发 · " + (base == null ? "" : ("源自 #" + base.id));
                NetCapture.push(c, r);
                ok = true;
                note = "重发完成：" + st + " · " + r.ms + "ms";
            } catch (Throwable t) {
                note = "重发失败：" + t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : "（" + t.getMessage() + "）");
                // 失败也记一条，不然用户不知道这次到底发了没
                try {
                    NetCapture.Rec r = new NetCapture.Rec();
                    r.src = NetCapture.SRC_VPN;
                    r.kind = "replay";
                    r.method = method == null ? "GET" : method;
                    r.url = url;
                    r.err = note;
                    r.note = note;
                    r.ms = System.currentTimeMillis() - t0;
                    r.session = NetCapture.sessionId(c);
                    NetCapture.push(c, r);
                } catch (Throwable ignored) {}
            } finally {
                try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
            }
            final String fn = note;
            final boolean fok = ok;
            try {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    if (done != null) done.run(fok, fn);
                });
            } catch (Throwable ignored) {}
        }, "netcap-replay").start();
    }

    private static String charsetOf(String ct) {
        if (ct == null) return "UTF-8";
        String l = ct.toLowerCase();
        int i = l.indexOf("charset=");
        if (i < 0) return "UTF-8";
        String s = ct.substring(i + 8).trim();
        int sc = s.indexOf(';');
        if (sc > 0) s = s.substring(0, sc);
        s = s.replace("\"", "").trim();
        return s.isEmpty() ? "UTF-8" : s;
    }
}
