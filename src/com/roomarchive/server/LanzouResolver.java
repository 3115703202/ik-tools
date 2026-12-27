package com.roomarchive.server;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 蓝奏云经典版直链解析（免登录优先，带账号 Cookie 时一并携带）。
 *
 * 链路仍是：分享页 → /fn? iframe → ajaxm.php / downprocess → dom+url。
 * 页面改版或需要人机验证时返回 null，由 NetDiskActivity 回退到应用内 WebView。
 */
class LanzouResolver {

    private static final String[] UAS = new String[]{
            "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/122.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"
    };

    private static final class Page {
        String html = "";
        String fileName = "";
        String direct = "";
    }

    /** 返回直链；失败返回 null，原因写入 err[0] */
    static String resolve(String shareUrl, String pwd, String[] err) {
        try {
            String cookie = cookie();
            Page page = get(shareUrl, shareUrl, cookie);
            if (page == null) return fail(err, I18n.t("分享页打不开"));
            if (page.direct.length() > 0) return page.direct;

            // 需要密码：提交一次
            if (page.html.contains("pwd") && page.html.contains("passwd") && pwd != null && pwd.length() > 0) {
                String body = "pwd=" + URLEncoder.encode(pwd, "UTF-8");
                page = post(shareUrl, shareUrl, body, cookie);
                if (page != null && page.direct.length() > 0) return page.direct;
            }
            if (page == null) return fail(err, I18n.t("密码提交失败"));

            // iframe 页面（/fn?xxxx）
            String iframe = match(page.html, "src=\"(//[^\"]+/fn\\?[^\"]+)\"");
            if (iframe == null) iframe = match(page.html, "src=\"(/fn\\?[^\"]+)\"");
            if (iframe == null) iframe = match(page.html, "src=\"(https?://[^\"]+/fn\\?[^\"]+)\"");
            Page iframePage = page;
            if (iframe != null) {
                String u = iframe;
                if (u.startsWith("//")) u = "https:" + u;
                else if (u.startsWith("/")) u = origin(shareUrl) + u;
                iframePage = get(u, shareUrl, cookie);
                if (iframePage == null) return fail(err, I18n.t("下载页打不开"));
                if (iframePage.direct.length() > 0) return iframePage.direct;
            }

            String html = iframePage.html;
            String ajax = match(html, "ajaxdata\\s*[=:]\\s*['\"]([^'\"]+)['\"]");
            if (ajax == null) ajax = match(html, "(/ajaxm\\.php\\?[^'\"\\s]+)");
            if (ajax == null) ajax = match(html, "(https?://[^'\"\\s]+/ajaxm\\.php[^'\"\\s]*)");
            String sign = match(html, "'sign'\\s*:\\s*'([^']+)'");
            if (sign == null) sign = match(html, "sign\\s*:\\s*'([^']+)'");
            if (sign == null) sign = match(html, "name=\"sign\"\\s+value=\"([^\"]+)\"");
            if (ajax == null || sign == null) return fail(err, I18n.t("页面结构已变化，未找到下载参数"));

            String base = origin(shareUrl);
            String ajaxUrl = ajax.startsWith("http") ? ajax : (ajax.startsWith("//") ? "https:" + ajax : base + ajax);
            String body = "action=downprocess&sign=" + URLEncoder.encode(sign, "UTF-8")
                    + "&websign=&websignkey=&ves=1&kd=1";
            Page ajaxPage = post(ajaxUrl, shareUrl, body, cookie);
            if (ajaxPage == null) return fail(err, I18n.t("下载接口无响应"));
            String json = ajaxPage.html;

            String dom = match(json, "\"dom\"\\s*:\\s*\"([^\"]+)\"");
            String path = match(json, "\"url\"\\s*:\\s*\"([^\"]+)\"");
            if (dom == null || path == null) {
                String msg = match(json, "\"inf\"\\s*:\\s*\"([^\"]+)\"");
                return fail(err, msg != null ? msg : I18n.t("未返回下载地址（可能需要密码或已被删除）"));
            }
            if (dom.startsWith("//")) dom = "https:" + dom;
            String finalUrl = dom + path;
            // 跟随一次跳转拿真实文件地址
            String real = follow(finalUrl, shareUrl, cookie);
            return real != null ? real : finalUrl;
        } catch (Throwable t) {
            return fail(err, t.getMessage());
        }
    }

    /** 分享页标题或文件名，仅用于 UI 展示；失败返回空串。 */
    static String fileName(String shareUrl) {
        try {
            Page p = get(shareUrl, shareUrl, cookie());
            if (p == null) return "";
            if (p.fileName.length() > 0) return p.fileName;
            String t = match(p.html, "<title>([^<]+)</title>");
            if (t != null) return t.replace(I18n.t("- 蓝奏云"), "").replace("蓝奏云", "").trim();
        } catch (Throwable ignored) {}
        return "";
    }

    private static String cookie() {
        try { return NetDiskResolver.seedCookie(); } catch (Throwable t) { return ""; }
    }

    private static String fail(String[] err, String msg) {
        if (err != null && err.length > 0) err[0] = msg;
        return null;
    }

    private static String origin(String u) {
        try {
            URL url = new URL(u);
            return url.getProtocol() + "://" + url.getHost();
        } catch (Exception e) {
            return u;
        }
    }

    private static String match(String src, String regex) {
        if (src == null) return null;
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(src);
        return m.find() ? m.group(1) : null;
    }

    private static Page get(String u, String referer, String cookie) {
        for (int attempt = 0; attempt < UAS.length; attempt++) {
            try {
                HttpURLConnection c = open(u, referer, cookie, attempt);
                c.setInstanceFollowRedirects(true);
                int code = c.getResponseCode();
                String body = code == 200 ? read(c.getInputStream()) : "";
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (code >= 300 && code < 400 && loc != null && loc.length() > 0
                        && loc.matches("(?i).+\\.(apk|zip|rar|7z|exe|txt|pdf|docx?|xlsx?|mp4|mp3|jpg|png)(\\?.*)?")) {
                    Page p = new Page();
                    p.direct = loc.startsWith("//") ? "https:" + loc : loc;
                    return p;
                }
                if (code == 403 || code == 409 || code == 429) {
                    Thread.sleep(220L * (attempt + 1));
                    continue;
                }
                if (code != 200) return null;
                Page p = new Page();
                p.html = body;
                p.fileName = extractName(body);
                return p;
            } catch (Throwable t) {
                if (attempt == UAS.length - 1) return null;
            }
        }
        return null;
    }

    private static Page post(String u, String referer, String body, String cookie) {
        for (int attempt = 0; attempt < UAS.length; attempt++) {
            try {
                HttpURLConnection c = open(u, referer, cookie, attempt);
                c.setRequestMethod("POST");
                c.setInstanceFollowRedirects(true);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                byte[] bs = body.getBytes("UTF-8");
                c.setRequestProperty("Content-Length", String.valueOf(bs.length));
                c.setFixedLengthStreamingMode(bs.length);
                OutputStream os = c.getOutputStream();
                os.write(bs);
                os.flush();
                os.close();
                int code = c.getResponseCode();
                String text = code == 200 ? read(c.getInputStream()) : "";
                c.disconnect();
                if (code == 403 || code == 409 || code == 429) {
                    Thread.sleep(220L * (attempt + 1));
                    continue;
                }
                if (code != 200) return null;
                Page p = new Page();
                p.html = text;
                return p;
            } catch (Throwable t) {
                if (attempt == UAS.length - 1) return null;
            }
        }
        return null;
    }

    /** 跟随 302 拿最终地址（不发正文） */
    private static String follow(String u, String referer, String cookie) {
        try {
            HttpURLConnection c = open(u, referer, cookie, 0);
            c.setInstanceFollowRedirects(false);
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            c.disconnect();
            if (loc != null && loc.startsWith("http")) return loc;
            if (loc != null && loc.startsWith("//")) return "https:" + loc;
            return code == 200 ? u : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String extractName(String html) {
        if (html == null) return "";
        String n = match(html, "name=\"filename\"\\s+value=\"([^\"]+)\"");
        if (n == null) n = match(html, "\"filename\"\\s*:\\s*\"([^\"]+)\"");
        if (n == null) n = match(html, "id=\"filenametxt\"[^>]*>([^<]+)<");
        return n == null ? "" : n.trim();
    }

    private static HttpURLConnection open(String u, String referer, String cookie, int attempt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", UAS[Math.max(0, attempt) % UAS.length]);
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        if (referer != null) c.setRequestProperty("Referer", referer);
        if (cookie != null && cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
        return c;
    }

    private static String read(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = is.read(buf)) > 0) bos.write(buf, 0, r);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }
}
