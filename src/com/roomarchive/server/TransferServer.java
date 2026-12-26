package com.roomarchive.server;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 局域网传文件服务（HTTP/1.1）：
 * 目录浏览与搜索、Range 断点下载、多选打包 zip、拖拽/多文件上传（无 80MB 限制）、
 * 新建文件夹、重命名、删除、4 位 PIN 保护、连接设备数、实时速度回调。
 */
public class TransferServer {

    /** 单文件上限按磁盘余量判断，这里只做一个 8GB 的兜底。 */
    private static final long MAX_UPLOAD = 8L * 1024 * 1024 * 1024;

    public interface Listener {
        void onLog(String line);
        default void onProgress(String name, long done, long total) {}
        default void onClients(int count) {}
    }

    private ServerSocket server;
    private Thread thread;
    private volatile boolean running;
    private final File dir;
    private final int port;
    private volatile int boundPort;
    private final Listener listener;
    private final String pin;
    private final Set<String> clients = Collections.synchronizedSet(new LinkedHashSet<String>());

    public TransferServer(File dir, int port, Listener l) {
        this(dir, port, "", l);
    }

    public TransferServer(File dir, int port, String pin, Listener l) {
        this.dir = dir;
        this.port = port;
        this.pin = pin == null ? "" : pin.trim();
        this.listener = l;
    }

    public boolean isRunning() { return running; }

    public int getPort() { return boundPort > 0 ? boundPort : port; }

    public int clientCount() { return clients.size(); }

    public void start() throws IOException {
        if (running) return;
        if (!dir.exists()) dir.mkdirs();
        ServerSocket ss = null;
        IOException last = null;
        for (int p = port; p < port + 20; p++) {
            try {
                ss = new ServerSocket(p);
                boundPort = p;
                break;
            } catch (java.net.BindException be) {
                last = be;
            }
        }
        if (ss == null) throw last != null ? last : new IOException(I18n.t("端口被占用"));
        server = ss;
        running = true;
        thread = new Thread(() -> {
            log(I18n.t("服务已启动，端口 ") + boundPort + (pin.isEmpty() ? "" : I18n.t("（已开启 PIN 保护）")));
            while (running) {
                try {
                    Socket s = server.accept();
                    clients.add(s.getInetAddress().getHostAddress());
                    listener.onClients(clients.size());
                    new Thread(() -> handle(s)).start();
                } catch (Throwable t) {
                    if (running) log(I18n.t("accept 异常：") + t.getMessage());
                }
            }
        }, "ik-transfer");
        thread.start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Throwable ignored) {}
        server = null;
        clients.clear();
        log(I18n.t("服务已停止"));
    }

    private void handle(Socket s) {
        String ip = s.getInetAddress().getHostAddress();
        try {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String reqLine = readLine(in);
            if (reqLine == null) { s.close(); return; }
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String path = parts.length > 1 ? parts[1] : "/";
            long len = 0;
            String contentType = "";
            String range = null;
            Map<String, String> headers = new HashMap<>();
            while (true) {
                String h = readLine(in);
                if (h == null || h.isEmpty()) break;
                int i = h.indexOf(':');
                if (i > 0) {
                    String k = h.substring(0, i).trim().toLowerCase(Locale.US);
                    String v = h.substring(i + 1).trim();
                    headers.put(k, v);
                    if (k.equals("content-length")) {
                        try { len = Long.parseLong(v); } catch (Throwable ignored) {}
                    } else if (k.equals("content-type")) {
                        contentType = v;
                    } else if (k.equals("range")) {
                        range = v;
                    }
                }
            }
            String query = "";
            int q = path.indexOf('?');
            if (q >= 0) { query = path.substring(q + 1); path = path.substring(0, q); }
            Map<String, String> params = parseQuery(query);

            if (!pin.isEmpty() && !pin.equals(params.get("pin"))) {
                if (path.equals("/login") && "POST".equals(method)) {
                    handleLogin(in, s.getOutputStream(), len, params);
                } else if (path.equals("/")) {
                    respond(s.getOutputStream(), 200, "text/html; charset=utf-8", loginPage(), false);
                } else {
                    respond(s.getOutputStream(), 403, "text/plain; charset=utf-8", I18n.t("需要 PIN"), false);
                }
                return;
            }

            OutputStream raw = new BufferedOutputStream(s.getOutputStream(), 65536);
            if ("GET".equals(method) || "HEAD".equals(method)) {
                if (path.equals("/favicon.ico")) {
                    respond(raw, 204, "image/x-icon", "", false);
                } else if (path.startsWith("/f")) {
                    serveFile(raw, params.get("name"), range, "HEAD".equals(method));
                } else if (path.equals("/zip")) {
                    serveZip(s, raw, params.get("names"));
                } else if (path.equals("/api/stats")) {
                    respond(raw, 200, "application/json", "{\"clients\":" + clients.size()
                            + ",\"port\":" + getPort() + "}", false);
                } else {
                    serveIndex(raw, params);
                }
            } else if ("POST".equals(method)) {
                if (path.startsWith("/upload")) {
                    handleUpload(in, raw, len, contentType);
                } else if (path.equals("/mkdir")) {
                    String name = sanitize(params.get("name"));
                    if (name.isEmpty()) { redirect(raw, "/?pin=" + enc(pin)); return; }
                    File f = new File(dir, name);
                    boolean ok = f.mkdirs();
                    log(ok ? I18n.t("新建文件夹 ") + name : I18n.t("新建失败 ") + name);
                    redirect(raw, "/?pin=" + enc(pin));
                } else if (path.equals("/rename")) {
                    String from = sanitize(params.get("from"));
                    String to = sanitize(params.get("to"));
                    boolean ok = false;
                    if (!from.isEmpty() && !to.isEmpty()) {
                        File src = safeFile(from);
                        if (src != null && src.exists()) {
                            File dst = new File(dir, to);
                            ok = !dst.exists() && src.renameTo(dst);
                        }
                    }
                    log(ok ? I18n.t("重命名 ") + from + " → " + to : I18n.t("重命名失败 ") + from);
                    redirect(raw, "/?pin=" + enc(pin));
                } else if (path.equals("/del")) {
                    String names = params.get("names");
                    if (names == null) names = params.get("name");
                    int n = 0;
                    if (names != null) {
                        for (String s1 : names.split(",")) {
                            File f = safeFile(s1);
                            if (f != null && f.exists() && f.delete()) n++;
                        }
                    }
                    log(I18n.t("删除 ") + n + I18n.t(" 个文件"));
                    redirect(raw, "/?pin=" + enc(pin));
                } else {
                    respond(raw, 404, "text/plain; charset=utf-8", "404", false);
                }
            } else {
                respond(raw, 405, "text/plain; charset=utf-8", "405", false);
            }
            raw.flush();
        } catch (Throwable t) {
            String m = t.getMessage() == null ? "" : t.getMessage();
            if (!(m.contains("Broken pipe") || m.contains("Connection reset")
                    || m.contains("Socket closed") || m.contains("EPIPE") || m.contains("Connection closed"))) {
                log(I18n.t("请求失败：") + m);
            }
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
            clients.remove(ip);
            listener.onClients(clients.size());
        }
    }

    private Map<String, String> parseQuery(String q) {
        Map<String, String> m = new HashMap<>();
        if (q == null || q.isEmpty()) return m;
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            try {
                if (i > 0) m.put(URLDecoder.decode(kv.substring(0, i), "UTF-8"),
                        URLDecoder.decode(kv.substring(i + 1), "UTF-8"));
                else if (!kv.isEmpty()) m.put(URLDecoder.decode(kv, "UTF-8"), "");
            } catch (Throwable ignored) {}
        }
        return m;
    }

    private void handleLogin(InputStream in, OutputStream out, long len, Map<String, String> params) throws IOException {
        byte[] body = new byte[(int) Math.min(len, 4096)];
        int read = 0;
        while (read < body.length) {
            int r = in.read(body, read, body.length - read);
            if (r < 0) break;
            read += r;
        }
        String form = new String(body, 0, read, "UTF-8");
        Map<String, String> f = parseQuery(form);
        if (pin.equals(f.get("pin"))) {
            redirect(out, "/?pin=" + enc(pin));
        } else {
            respond(out, 200, "text/html; charset=utf-8",
                    "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                            + "<body style='background:#0b1220;color:#e8f0ff;font-family:system-ui;text-align:center;padding-top:60px'>"
                            + I18n.t("<h3>PIN 不正确</h3><a style='color:#60a5fa' href='/'>重试</a>"), false);
        }
    }

    private void redirect(OutputStream out, String to) throws IOException {
        String head = "HTTP/1.1 303 See Other\r\nLocation: " + to + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
    }

    private String loginPage() {
        return "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                + I18n.t("<title>IK工具箱 · 访问验证</title><body style='margin:0;background:#0b1220;color:#e8f0ff;")
                + "font-family:system-ui;text-align:center;padding-top:70px'>"
                + I18n.t("<div style='font-size:18px;font-weight:700'>需要输入 PIN</div>")
                + I18n.t("<div style='color:#8aa0b8;font-size:12px;margin:8px 0 20px'>PIN 显示在手机端局域网传输页</div>")
                + "<form method=post action=/login>"
                + I18n.t("<input name=pin inputmode=numeric maxlength=4 placeholder='4 位数字' style='padding:12px 16px;border-radius:12px;")
                + "border:1px solid #24344d;background:#111c2d;color:#fff;font-size:18px;letter-spacing:8px;width:160px;text-align:center'>"
                + "<div><button style='margin-top:16px;padding:10px 26px;border:0;border-radius:12px;"
                + I18n.t("background:#2563eb;color:#fff;font-size:14px'>进入</button></div></form>");
    }

    private String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
        }
        return sb.length() == 0 && c == -1 ? null : sb.toString();
    }

    private void respond(OutputStream out, int code, String type, String body, boolean head) throws IOException {
        byte[] b = body.getBytes("UTF-8");
        String head0 = "HTTP/1.1 " + code + " " + reason(code) + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + b.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head0.getBytes("UTF-8"));
        if (!head) out.write(b);
    }

    private String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 206: return "Partial Content";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 413: return "Payload Too Large";
            case 500: return "Internal Server Error";
            default: return "OK";
        }
    }

    private void serveIndex(OutputStream out, Map<String, String> params) throws IOException {
        String keyword = params.get("q");
        List<File> files = new ArrayList<>();
        List<File> folders = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (keyword != null && !keyword.isEmpty()
                        && !f.getName().toLowerCase(Locale.US).contains(keyword.toLowerCase(Locale.US))) continue;
                if (f.isDirectory()) folders.add(f); else files.add(f);
            }
        }
        if ("name".equals(params.get("sort"))) {
            Collections.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        } else if ("size".equals(params.get("sort"))) {
            Collections.sort(files, (a, b) -> Long.compare(b.length(), a.length()));
        } else {
            Collections.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        }
        long total = 0;
        for (File f : files) total += f.length();
        String p = enc(pin);
        StringBuilder rows = new StringBuilder();
        for (File f : folders) {
            rows.append("<div class=row><span class=ck></span><b>📁 ").append(esc(f.getName()))
                    .append(I18n.t("</b><span class=meta>文件夹</span></div>"));
        }
        for (File f : files) {
            rows.append("<label class=row><input type=checkbox class=pick value='").append(enc(f.getName()))
                    .append("'><a class=main href='/f?pin=").append(p).append("&name=").append(enc(f.getName()))
                    .append("'><b>").append(esc(f.getName())).append("</b><span class=meta>")
                    .append(size(f.length())).append(" · ")
                    .append(new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(f.lastModified())))
                    .append("</span></a><span class=ops>"
                            + "<a href='#' onclick=\"ren('" + escJs(f.getName()) + I18n.t("');return false\">改</a>")
                            + "<a href='#' onclick=\"del1('" + escJs(f.getName()) + I18n.t("');return false\">删</a>")
                            + "</span></label>");
        }
        if (files.isEmpty() && folders.isEmpty()) rows.append(I18n.t("<p class=empty>这里还没有文件</p>"));
        String html = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                + I18n.t("<title>IK工具箱 · 局域网传输</title><style>")
                + "*{box-sizing:border-box}body{margin:0;background:#0b1220;color:#e8f0ff;font-family:system-ui,-apple-system,sans-serif}"
                + ".top{padding:20px 16px 6px}.h1{font-size:20px;font-weight:700}"
                + ".sub{color:#8aa0b8;font-size:12px;margin-top:6px}"
                + ".up{margin:12px 14px 6px;padding:20px;border:1.5px dashed #2f7f5f;border-radius:16px;background:#0f1a2a;text-align:center;transition:.2s}"
                + ".up.drag{background:#13263f;border-color:#4ade80}"
                + "input[type=file]{display:none}"
                + ".btn{display:inline-block;margin-top:6px;padding:10px 22px;border:0;border-radius:12px;background:#2563eb;color:#fff;font-size:14px}"
                + ".ghost{background:#1b2b42;color:#cfe3ff;margin-left:6px}"
                + ".bar{height:4px;background:#1b2b42;border-radius:4px;overflow:hidden;margin:10px 14px 0;display:none}"
                + ".bar i{display:block;height:100%;width:0;background:linear-gradient(90deg,#22d3ee,#4ade80);transition:width .2s}"
                + ".tools{display:flex;gap:8px;padding:8px 14px}.tools input{flex:1;padding:9px 12px;border-radius:10px;border:1px solid #24344d;background:#111c2d;color:#fff;font-size:13px}"
                + ".tools button{padding:9px 12px;border:0;border-radius:10px;background:#1b2b42;color:#cfe3ff;font-size:12px}"
                + ".list{padding:4px 14px 40px}.row{display:flex;align-items:center;background:#141f31;border:1px solid #22324a;"
                + "border-radius:14px;padding:11px 12px;margin:8px 0;gap:10px}"
                + ".row .main{flex:1;text-decoration:none;color:#e8f0ff;min-width:0}"
                + ".row b{font-size:14px;font-weight:600;word-break:break-all;display:block}"
                + ".meta{color:#7f95ad;font-size:11px}"
                + ".ops a{color:#60a5fa;font-size:12px;margin-left:10px;text-decoration:none}"
                + ".empty{color:#7f95ad;text-align:center;padding:30px}"
                + ".foot{color:#5c7089;font-size:11px;text-align:center;padding:0 14px 30px}"
                + "</style>"
                + I18n.t("<div class=top><div class=h1>IK工具箱 · 局域网传输</div>")
                + I18n.t("<div class=sub>同一 Wi-Fi · ") + files.size() + I18n.t(" 个文件 · 共 ") + size(total)
                + (pin.isEmpty() ? "" : I18n.t(" · PIN 已开启")) + "</div></div>"
                + I18n.t("<div class=up id=drop><div style='font-size:13px;color:#9fb6cf'>把文件拖到这里，或</div>")
                + I18n.t("<label class=btn for=file>选择文件上传</label>")
                + "<input id=file type=file multiple>"
                + I18n.t("<div style='margin-top:8px'><button class=btn ghost onclick=\"mkdir()\">新建文件夹</button>")
                + I18n.t("<button class=btn ghost onclick=\"zipSel()\">打包下载</button>")
                + I18n.t("<button class=btn ghost onclick=\"delSel()\">删除所选</button></div></div>")
                + "<div class=bar id=bar><i id=barIn></i></div>"
                + I18n.t("<form class=tools onsubmit='return false'><input id=q placeholder='搜索文件名' value='")
                + esc(keyword == null ? "" : keyword) + "'>"
                + "<button onclick=\"location='/?pin=" + p + I18n.t("&q='+encodeURIComponent(document.getElementById('q').value)\">查找</button>")
                + "<button onclick=\"location='/?pin=" + p + I18n.t("&sort=size'\">按大小</button></form>")
                + "<div class=list id=list>" + rows + "</div>"
                + I18n.t("<div class=foot>传输走本地直连，不经过云端；离开此页面即断开</div>")
                + "<script>var PIN='" + escJs(pin) + "';"
                + "function q(n){return '/?pin='+encodeURIComponent(PIN)+'&name='+encodeURIComponent(n)}"
                + "function up(fs){if(!fs.length)return;var fd=new FormData();for(var i=0;i<fs.length;i++)fd.append('files',fs[i]);"
                + "var x=new XMLHttpRequest();x.open('POST','/upload?pin='+encodeURIComponent(PIN));"
                + "var bar=document.getElementById('bar'),bi=document.getElementById('barIn');bar.style.display='block';"
                + "x.upload.onprogress=function(e){if(e.lengthComputable)bi.style.width=(e.loaded/e.total*100)+'%'};"
                + I18n.t("x.onload=function(){location.reload()};x.onerror=function(){alert('上传失败，请重试');bar.style.display='none'};x.send(fd)}")
                + "document.getElementById('file').onchange=function(){up(this.files)};"
                + "var d=document.getElementById('drop');['dragenter','dragover'].forEach(function(t){d.addEventListener(t,function(e){e.preventDefault();d.classList.add('drag')})});"
                + "['dragleave','drop'].forEach(function(t){d.addEventListener(t,function(e){e.preventDefault();d.classList.remove('drag')})});"
                + "d.addEventListener('drop',function(e){up(e.dataTransfer.files)});"
                + "function sel(){var a=document.querySelectorAll('.pick:checked'),r=[];for(var i=0;i<a.length;i++)r.push(a[i].value);return r}"
                + I18n.t("function zipSel(){var r=sel();if(!r.length){alert('先勾选文件');return}location='/zip?pin='+encodeURIComponent(PIN)+'&names='+encodeURIComponent(r.join(','))}")
                + I18n.t("function delSel(){var r=sel();if(!r.length){alert('先勾选文件');return}if(!confirm('删除 '+r.length+' 个文件？'))return;")
                + "post('/del?pin='+encodeURIComponent(PIN),'names='+encodeURIComponent(r.join(',')))}"
                + I18n.t("function del1(n){if(!confirm('删除 '+n+'？'))return;post('/del?pin='+encodeURIComponent(PIN),'name='+encodeURIComponent(n))}")
                + I18n.t("function ren(n){var t=prompt('新文件名',n);if(!t||t===n)return;post('/rename?pin='+encodeURIComponent(PIN),'from='+encodeURIComponent(n)+'&to='+encodeURIComponent(t))}")
                + I18n.t("function mkdir(){var t=prompt('文件夹名');if(!t)return;post('/mkdir?pin='+encodeURIComponent(PIN),'name='+encodeURIComponent(t))}")
                + "function post(u,b){var x=new XMLHttpRequest();x.open('POST',u);x.setRequestHeader('Content-Type','application/x-www-form-urlencoded');"
                + "x.onload=function(){location.reload()};x.send(b)}"
                + "</script>";
        respond(out, 200, "text/html; charset=utf-8", html, false);
    }

    private void serveFile(OutputStream out, String name, String range, boolean head) throws IOException {
        File f = safeFile(name);
        if (f == null || !f.isFile()) { respond(out, 404, "text/plain", "not found", head); return; }
        long total = f.length();
        long start = 0, end = total - 1;
        boolean partial = false;
        if (range != null && range.startsWith("bytes=")) {
            try {
                String r = range.substring(6).trim();
                int dash = r.indexOf('-');
                if (dash > 0) {
                    start = Long.parseLong(r.substring(0, dash));
                    String tail = r.substring(dash + 1);
                    if (!tail.isEmpty()) end = Long.parseLong(tail);
                } else if (dash == 0) {
                    long last = Long.parseLong(r.substring(1));
                    start = Math.max(0, total - last);
                }
                if (start >= total) {
                    respond(out, 416, "text/plain", "range not satisfiable", head);
                    return;
                }
                if (end >= total) end = total - 1;
                partial = true;
            } catch (Throwable ignored) { partial = false; }
        }
        long len = end - start + 1;
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(partial ? "206 Partial Content" : "200 OK").append("\r\n");
        h.append("Content-Type: application/octet-stream\r\n");
        h.append("Accept-Ranges: bytes\r\n");
        h.append("Content-Length: ").append(len).append("\r\n");
        if (partial) h.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n");
        h.append("Content-Disposition: attachment; filename=\"").append(asciiName(f.getName()))
                .append("\"; filename*=UTF-8''").append(enc(f.getName())).append("\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes("UTF-8"));
        if (head) return;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            raf.seek(start);
            byte[] buf = new byte[32768];
            long left = len;
            while (left > 0) {
                int n = raf.read(buf, 0, (int) Math.min(buf.length, left));
                if (n <= 0) break;
                try {
                    out.write(buf, 0, n);
                } catch (IOException e) {
                    break; // 浏览器取消/断点，正常
                }
                left -= n;
            }
        }
    }

    private void serveZip(Socket s, OutputStream out, String names) throws IOException {
        if (names == null || names.isEmpty()) { respond(out, 400, "text/plain", "no names", false); return; }
        File tmp = new File(dir.getParentFile() == null ? dir : dir.getParentFile(),
                ".ikzip_" + System.currentTimeMillis() + ".zip");
        int count = 0;
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
            for (String n : names.split(",")) {
                File f = safeFile(n);
                if (f == null || !f.isFile()) continue;
                zos.putNextEntry(new ZipEntry(f.getName()));
                try (FileInputStream fin = new FileInputStream(f)) {
                    byte[] buf = new byte[32768];
                    int r;
                    while ((r = fin.read(buf)) > 0) zos.write(buf, 0, r);
                }
                zos.closeEntry();
                count++;
            }
        }
        if (count == 0) { tmp.delete(); respond(out, 404, "text/plain", I18n.t("文件不存在"), false); return; }
        String head = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nAccept-Ranges: none\r\n"
                + "Content-Length: " + tmp.length() + "\r\nContent-Disposition: attachment; filename=\"IKfiles_"
                + new SimpleDateFormat("MMddHHmm", Locale.US).format(new Date()) + ".zip\"\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        try (FileInputStream fin = new FileInputStream(tmp)) {
            byte[] buf = new byte[32768];
            int r;
            while ((r = fin.read(buf)) > 0) {
                try { out.write(buf, 0, r); } catch (IOException e) { break; }
            }
        } finally {
            tmp.delete();
        }
        log(I18n.t("打包下载 ") + count + I18n.t(" 个文件"));
    }

    private void handleUpload(InputStream in, OutputStream out, long len, String contentType) throws IOException {
        if (len <= 0) {
            respond(out, 400, "text/plain; charset=utf-8", I18n.t("空请求"), false);
            return;
        }
        long free = dir.getUsableSpace();
        if (len > free - 50L * 1024 * 1024) {
            respond(out, 413, "text/plain; charset=utf-8", I18n.t("手机剩余空间不足"), false);
            return;
        }
        String boundary = null;
        for (String seg : contentType.split(";")) {
            seg = seg.trim();
            if (seg.startsWith("boundary=")) boundary = seg.substring(9).replace("\"", "");
        }
        if (boundary == null || boundary.isEmpty()) {
            respond(out, 400, "text/plain; charset=utf-8", I18n.t("缺少 boundary"), false);
            return;
        }
        java.io.BufferedInputStream bin = new java.io.BufferedInputStream(in, 65536);
        String first = readAsciiLine(bin);
        while (first != null && !first.equals("--" + boundary)) first = readAsciiLine(bin);
        if (first == null) {
            respond(out, 400, "text/plain; charset=utf-8", I18n.t("multipart 格式错误"), false);
            return;
        }
        int saved = 0;
        while (true) {
            String fileName = null;
            String line;
            while ((line = readAsciiLine(bin)) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("content-disposition")) {
                    int i = line.indexOf("filename=");
                    if (i >= 0) {
                        fileName = line.substring(i + 9).replace("\"", "").trim();
                        int semi = fileName.indexOf(';');
                        if (semi > 0) fileName = fileName.substring(0, semi).trim();
                    }
                }
            }
            if (line == null) break;
            File target = null;
            FileOutputStream fos = null;
            if (fileName != null && !fileName.isEmpty()) {
                fileName = fixEncoding(sanitize(fileName));
                if (fileName.isEmpty()) fileName = "upload_" + System.currentTimeMillis();
                target = uniqueTarget(fileName);
                fos = new FileOutputStream(target);
            }
            long[] written = new long[]{0};
            final File ft = target;
            boolean found = copyUntilBoundary(bin, fos, ("\r\n--" + boundary).getBytes("ISO-8859-1"), written, ft);
            if (fos != null) {
                fos.flush();
                fos.close();
            }
            if (written[0] > MAX_UPLOAD) {
                if (target != null) target.delete();
                respond(out, 413, "text/plain; charset=utf-8", I18n.t("单文件超过 8GB"), false);
                return;
            }
            if (target != null) {
                saved++;
                String note = target.getName().equals(fixEncoding(sanitize(fileName))) ? "" : I18n.t("（重名已自动改名）");
                log(I18n.t("收到 ") + target.getName() + "（" + size(target.length()) + "）" + note);
            }
            if (!found) break;
            int c1 = bin.read();
            int c2 = bin.read();
            if (c1 == '-' && c2 == '-') break;
            if (c1 == '\r' && c2 == '\n') continue;
            break;
        }
        String back = "<!doctype html><meta http-equiv=refresh content='1;url=/?pin=" + enc(pin) + "'>"
                + "<body style='background:#0b1220;color:#e8f0ff;font-family:system-ui;padding:40px;text-align:center'>"
                + I18n.t("<h3>上传成功 ") + saved + I18n.t(" 个文件</h3><p style='color:#8aa0b8'>正在返回列表…</p>");
        respond(out, 200, "text/html; charset=utf-8", back, false);
    }

    private boolean copyUntilBoundary(InputStream in, OutputStream out, byte[] needle,
                                      long[] written, File target) throws IOException {
        int matched = 0;
        int b;
        long lastTick = 0;
        long total = -1;
        while ((b = in.read()) != -1) {
            if (b == needle[matched]) {
                matched++;
                if (matched == needle.length) {
                    listener.onProgress(target == null ? "" : target.getName(), written[0], written[0]);
                    return true;
                }
                continue;
            }
            if (matched > 0) {
                if (out != null) out.write(needle, 0, matched);
                written[0] += matched;
                if (b == needle[0]) {
                    matched = 1;
                } else {
                    if (out != null) out.write(b);
                    written[0]++;
                    matched = 0;
                }
            } else {
                if (out != null) out.write(b);
                written[0]++;
            }
            long now = System.currentTimeMillis();
            if (now - lastTick > 500) {
                lastTick = now;
                listener.onProgress(target == null ? "" : target.getName(), written[0], total);
            }
            if (written[0] > MAX_UPLOAD) return false;
        }
        return false;
    }

    private String readAsciiLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) break;
        }
        return sb.length() == 0 && c == -1 ? null : sb.toString();
    }

    /** 有些浏览器/系统用 Latin-1 传中文名，这里补一次还原。 */
    private String fixEncoding(String name) {
        try {
            boolean hasCjk = false;
            for (char ch : name.toCharArray()) if (ch >= 0x4E00 && ch <= 0x9FFF) hasCjk = true;
            if (hasCjk) return name;
            byte[] raw = name.getBytes("ISO-8859-1");
            String utf = new String(raw, "UTF-8");
            if (utf.contains("\uFFFD")) return name;
            for (char ch : utf.toCharArray()) if (ch >= 0x4E00 && ch <= 0x9FFF) return utf;
            return name;
        } catch (Throwable t) {
            return name;
        }
    }

    private String sanitize(String name) {
        if (name == null) return "";
        name = name.replace("\\", "/");
        if (name.contains("/")) name = name.substring(name.lastIndexOf('/') + 1);
        name = name.replaceAll("[\\r\\n\\t\\x00]", "").trim();
        if (name.startsWith(".") && !name.equals(".")) name = name.substring(1);
        return name;
    }

    private File safeFile(String name) {
        if (name == null) return null;
        String safe = sanitize(name);
        if (safe.isEmpty()) return null;
        File f = new File(dir, safe);
        try {
            String root = dir.getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(root)) return null;
        } catch (IOException e) {
            return null;
        }
        return f;
    }

    private File uniqueTarget(String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) { base = name.substring(0, dot); ext = name.substring(dot); }
        for (int i = 1; i < 999; i++) {
            File n = new File(dir, base + "_" + i + ext);
            if (!n.exists()) return n;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    public static String localIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address) return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {}
        return "0.0.0.0";
    }

    private String asciiName(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) sb.append(c < 128 ? c : '_');
        if (sb.length() == 0) sb.append("file");
        return sb.toString();
    }

    private String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private String escJs(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"")
                .replace("<", "\\u003c").replace("\n", " ").replace("\r", " ");
    }

    private String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Throwable t) { return s; }
    }

    private String size(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / 1024.0 / 1024.0);
        return String.format(Locale.US, "%.2f GB", b / 1024.0 / 1024.0 / 1024.0);
    }

    private void log(String s) {
        if (listener != null) listener.onLog(s);
    }
}
