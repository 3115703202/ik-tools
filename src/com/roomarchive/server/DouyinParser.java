package com.roomarchive.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 抖音分享链接本地解析：短链展开 → 作品 ID → 分享页 RouterData → 无水印直链 / 图文原图。
 * 不经过任何第三方解析接口，链接、Cookie 与作品数据都只在本机请求。
 */
public final class DouyinParser {

    public static final String UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1";
    private static final String REFERER = "https://www.douyin.com/";

    private static final Pattern URL_RE = Pattern.compile("https?://[^\\s\"'<>]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_ID_RE = Pattern.compile("/(?:share/)?video/(\\d+)");
    private static final Pattern NOTE_ID_RE = Pattern.compile("/(?:share/)?note/(\\d+)");
    private static final Pattern ITEM_ID_RE = Pattern.compile("(?:item_ids|modal_id|aweme_id)=(\\d+)");
    private static final Pattern ANY_ID_RE = Pattern.compile("(?:video|note)/(\\d+)");
    private static final Pattern VIDEO_PLAYWm_RE =
            Pattern.compile("\"(https?://[^\"]*playwm[^\"]*)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMAGE_URL_RE =
            Pattern.compile("\"url_list\"\\s*:\\s*\\[\\s*\"((?:\\\\.|[^\"\\\\])+)\"");
    private static final Pattern IMAGE_ARRAY_KEY_RE =
            Pattern.compile("\"images\"\\s*:\\s*\\[");
    private static final Pattern MP3_RE =
            Pattern.compile("\"uri\"\\s*:\\s*\"(https?://[^\"]*\\.mp3[^\"]*)\"", Pattern.CASE_INSENSITIVE);

    private DouyinParser() {}

    public static final class Result {
        public String id = "";
        public String type = "video";
        public String title = "";
        public String author = "";
        public String cover = "";
        public String videoUrl = "";
        public String musicUrl = "";
        public String pageUrl = "";
        public int durationMs = 0;
        public final List<String> images = new ArrayList<>();
        /** 与 images 一一对应的动图视频地址；静态图留空。 */
        public final List<String> motionUrls = new ArrayList<>();

        public boolean isNote() {
            return "note".equals(type) || (!images.isEmpty() && (videoUrl == null || videoUrl.isEmpty()));
        }

        public String displayTitle() {
            if (title != null && title.trim().length() > 0) return title.trim();
            return isNote() ? I18n.t("抖音图文") : I18n.t("抖音视频");
        }

        public String safeBaseName() {
            String t = displayTitle();
            t = t.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
            t = t.replaceAll("\\s+", " ").trim();
            if (t.length() > 46) t = t.substring(0, 46);
            if (t.length() == 0) t = isNote() ? I18n.t("抖音图文") : I18n.t("抖音视频");
            return t + "_" + id;
        }
    }

    /** 从分享文案里抠出链接并完成解析。 */
    public static Result parse(String shareText) throws Exception {
        String url = extractUrl(shareText);
        if (url == null || url.length() == 0) throw new Exception(I18n.t("没有识别到链接"));
        String host = hostOf(url);
        if (host == null || (!host.contains("douyin.com") && !host.contains("iesdouyin.com"))) {
            throw new Exception(I18n.t("这不是抖音链接"));
        }

        // v.douyin.com 短链先展开；部分分享文案里的链接也带跳转参数。
        String expanded = url;
        if (host.contains("v.douyin.com")) {
            expanded = resolveShort(url);
        }
        String id = null;
        String type = null;

        Matcher mv = VIDEO_ID_RE.matcher(expanded);
        if (mv.find()) {
            id = mv.group(1);
            type = "video";
        }
        if (id == null) {
            Matcher mn = NOTE_ID_RE.matcher(expanded);
            if (mn.find()) {
                id = mn.group(1);
                type = "note";
            }
        }
        if (id == null) {
            Matcher mi = ITEM_ID_RE.matcher(expanded);
            if (mi.find()) id = mi.group(1);
        }
        if (id == null) {
            Matcher ma = ANY_ID_RE.matcher(expanded);
            if (ma.find()) id = ma.group(1);
        }
        if (id == null) throw new Exception(I18n.t("无法从链接中提取作品 ID"));

        String pageUrl;
        if ("note".equals(type)) {
            pageUrl = "https://www.iesdouyin.com/share/note/" + id + "/";
        } else {
            pageUrl = "https://www.iesdouyin.com/share/video/" + id + "/";
        }

        Fetch first = fetch(pageUrl, null, true, 0);
        String html = first.body;
        if (!hasWorkData(html)) {
            // 冷启动偶发拿到未登录壳页，带一次 Cookie 重试。
            Fetch second = fetch(pageUrl, first.cookie, true, 0);
            if (hasWorkData(second.body)) html = second.body;
        }
        if (!hasWorkData(html)) {
            throw new Exception(I18n.t("抖音没有返回作品数据，链接可能失效或需要登录"));
        }

        Result r = parseHtml(html, pageUrl, id, type);
        if (r == null) throw new Exception(I18n.t("页面数据解析失败"));
        return r;
    }

    /** 单元测试 / 复用入口：只解析已经拿到的 HTML。 */
    public static Result parseHtml(String html, String pageUrl, String id, String type) throws Exception {
        String router = extractRouterData(html);
        if (router == null || router.length() == 0) throw new Exception(I18n.t("无法解析页面数据"));
        return parseRouterData(router, pageUrl, id, type);
    }

    /** 直接解析 _ROUTER_DATA / RENDER_DATA / 详情接口 JSON。 */
    public static Result parseRouterData(String router, String pageUrl, String id, String type) throws Exception {
        if (router == null || router.trim().length() == 0) throw new Exception(I18n.t("没有作品数据"));
        // 详情接口外层是 aweme_detail，分享页则是作品对象本身。
        String detail = objectValue(router, "\"aweme_detail\"");
        if (detail.length() > 0) router = detail;
        else {
            String item = objectValue(router, "\"aweme\"");
            if (item.length() > 0) router = item;
        }

        String title = field(router, "desc");
        String author = field(router, "nickname");
        String video = extractVideoUrl(router);
        List<String> images = new ArrayList<>();
        List<String> motions = new ArrayList<>();
        extractImagesAndMotion(router, images, motions);
        String cover = extractCover(router);
        if ((cover == null || cover.length() == 0) && !images.isEmpty()) cover = images.get(0);
        if ((video == null || video.length() == 0) && images.isEmpty()) {
            throw new Exception(I18n.t("页面里没有找到视频或图片，链接可能失效或需要登录"));
        }

        String kind = type;
        if (kind == null || kind.length() == 0) {
            // 图文页也可能带背景音乐的 play_addr，不能因此当成视频。
            kind = !images.isEmpty() ? "note" : "video";
        }
        if ("video".equals(kind) && (video == null || video.length() == 0) && !images.isEmpty()) {
            kind = "note";
        }

        Result r = new Result();
        r.id = id == null ? "" : id;
        r.type = kind;
        r.title = title;
        r.author = author;
        r.cover = cover == null ? "" : cover;
        // 图文作品里的 play_addr 只是背景音乐，不能当视频直链暴露。
        r.videoUrl = "note".equals(kind) ? "" : (video == null ? "" : video);
        r.musicUrl = extractMusic(router);
        r.pageUrl = pageUrl == null ? "" : pageUrl;
        Matcher dm = Pattern.compile("\"duration\"\\s*:\\s*(\\d+)").matcher(router);
        if (dm.find()) {
            try { r.durationMs = Integer.parseInt(dm.group(1)); } catch (Throwable ignored) {}
        }
        r.images.addAll(images);
        r.motionUrls.addAll(motions);
        while (r.motionUrls.size() < r.images.size()) r.motionUrls.add("");
        return r;
    }

    /** 从一段分享文案里取出第一个 http(s) 链接。 */
    public static String extractUrl(String text) {
        if (text == null) return null;
        String s = text.trim();
        Matcher m = URL_RE.matcher(s);
        if (m.find()) return trimUrl(m.group());
        // 少数分享只留了不带协议的短链
        Matcher bare = Pattern.compile("(?:v\\.douyin\\.com|www\\.douyin\\.com|www\\.iesdouyin\\.com)/[^\\s]+")
                .matcher(s);
        if (bare.find()) return "https://" + trimUrl(bare.group());
        return null;
    }

    private static String trimUrl(String u) {
        if (u == null) return null;
        int end = u.length();
        while (end > 0) {
            char c = u.charAt(end - 1);
            if (c == '，' || c == '。' || c == '、' || c == '；' || c == '：' || c == '！' || c == '？'
                    || c == '）' || c == '】' || c == '》' || c == '」' || c == '』' || c == ',' || c == '.') {
                end--;
            } else break;
        }
        return u.substring(0, end);
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost().toLowerCase(Locale.US); }
        catch (Throwable t) { return null; }
    }

    /** 展开 v.douyin.com 短链，返回最终长链。 */
    private static String resolveShort(String shortUrl) {
        try {
            Fetch f = fetch(shortUrl, null, true, 64 * 1024);
            String finalUrl = f.finalUrl == null ? shortUrl : f.finalUrl;
            if (extractAnyId(finalUrl) != null) return finalUrl;
            String fromBody = extractUrl(f.body == null ? "" : f.body);
            if (fromBody != null && extractAnyId(fromBody) != null) return fromBody;
            return finalUrl;
        } catch (Throwable t) {
            return shortUrl;
        }
    }

    private static String extractAnyId(String u) {
        if (u == null) return null;
        Matcher m = ANY_ID_RE.matcher(u);
        return m.find() ? m.group(1) : null;
    }

    private static boolean hasWorkData(String html) {
        if (html == null) return false;
        return html.contains("\"play_addr\"") || IMAGE_ARRAY_KEY_RE.matcher(html).find()
                || html.contains("\"image_post_info\"") || html.contains("\"motionUrl\"");
    }

    // ---------------------------------------------------------------------
    // HTTP
    // ---------------------------------------------------------------------

    private static final class Fetch {
        int code;
        String body = "";
        String cookie = "";
        String finalUrl = "";
    }

    /**
     * 手动处理 302 与 Set-Cookie；HttpURLConnection 默认跳转不会替我们保留 Cookie。
     */
    private static Fetch fetch(String url, String cookie, boolean follow, int maxBytes) throws IOException {
        String cur = url;
        String jar = cookie == null ? "" : cookie;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(cur.replace(" ", "%20")).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Referer", REFERER);
                c.setRequestProperty("Cache-Control", "no-cache");
                c.setRequestProperty("Pragma", "no-cache");
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
                c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
                c.setRequestProperty("Accept-Encoding", "gzip");
                if (jar.length() > 0) c.setRequestProperty("Cookie", jar);
                if (maxBytes > 0) c.setRequestProperty("Range", "bytes=0-" + (maxBytes - 1));

                int code = c.getResponseCode();
                String setCookie = c.getHeaderField("Set-Cookie");
                if (setCookie != null && setCookie.length() > 0) {
                    String pair = setCookie.split(";", 2)[0].trim();
                    if (pair.contains("=")) {
                        String name = pair.substring(0, pair.indexOf('='));
                        jar = mergeCookie(jar, name, pair);
                    }
                }
                String loc = c.getHeaderField("Location");
                if (follow && code >= 300 && code < 400 && loc != null && loc.length() > 0) {
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }

                Fetch f = new Fetch();
                f.code = code;
                f.cookie = jar;
                f.finalUrl = cur;
                if (code >= 200 && code < 300) {
                    f.body = readBody(c, maxBytes);
                } else if (code == 403 || code == 404) {
                    f.body = "";
                } else {
                    try { f.body = readBody(c, maxBytes); } catch (Throwable ignored) {}
                }
                return f;
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
            }
        }
        throw new IOException(I18n.t("跳转次数过多"));
    }

    private static String mergeCookie(String jar, String name, String pair) {
        if (jar == null || jar.length() == 0) return pair;
        StringBuilder sb = new StringBuilder();
        boolean replaced = false;
        for (String item : jar.split(";")) {
            String s = item.trim();
            if (s.length() == 0) continue;
            int eq = s.indexOf('=');
            String n = eq > 0 ? s.substring(0, eq) : s;
            if (n.equals(name)) {
                sb.append(pair);
                replaced = true;
            } else {
                sb.append(s);
            }
            sb.append("; ");
        }
        if (!replaced) sb.append(pair);
        return sb.toString().trim();
    }

    private static String readBody(HttpURLConnection c, int maxBytes) throws IOException {
        InputStream is = c.getInputStream();
        String enc = c.getContentEncoding();
        if (enc != null && enc.toLowerCase(Locale.US).contains("gzip")) {
            is = new GZIPInputStream(is);
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            int total = 0;
            while ((n = is.read(buf)) > 0) {
                int keep = n;
                if (maxBytes > 0 && total + n > maxBytes) keep = maxBytes - total;
                if (keep > 0) bos.write(buf, 0, keep);
                total += keep;
                if (maxBytes > 0 && total >= maxBytes) break;
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { is.close(); } catch (Throwable ignored) {}
        }
    }

    // ---------------------------------------------------------------------
    // RouterData / 字段
    // ---------------------------------------------------------------------

    public static String extractRouterData(String html) {
        if (html == null) return null;
        int marker = html.indexOf("window._ROUTER_DATA");
        if (marker < 0) {
            // 老页面兜底：<script id="RENDER_DATA" type="application/json">...</script>
            Matcher rm = Pattern.compile("<script[^>]+id=[\"']RENDER_DATA[\"'][^>]*>(.*?)</script>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
            if (rm.find()) {
                try {
                    return java.net.URLDecoder.decode(rm.group(1), "UTF-8");
                } catch (Throwable ignored) {
                    return rm.group(1);
                }
            }
            return null;
        }
        int eq = html.indexOf('=', marker);
        if (eq < 0) return null;
        int start = html.indexOf('{', eq + 1);
        if (start < 0) return null;
        int end = matchPair(html, start, '{', '}');
        if (end <= start) return null;
        // 分享页 JSON 里常见 https:\/\/ 写法，先还原斜杠再走正则。
        return decodeUnicode(html.substring(start, end + 1)).replace("\\/", "/");
    }

    private static int matchPair(String s, int start, char open, char close) {
        int depth = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escape) escape = false;
                else if (c == '\\') escape = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static String decodeUnicode(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 5 < s.length() && s.charAt(i + 1) == 'u') {
                String hex = s.substring(i + 2, i + 6);
                try {
                    sb.append((char) Integer.parseInt(hex, 16));
                    i += 5;
                    continue;
                } catch (Throwable ignored) {
                    // 不是合法转义就原样保留
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String field(String raw, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .matcher(raw);
        return m.find() ? decodeText(m.group(1)) : "";
    }

    private static String decodeText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 'u' && i + 5 < s.length()) {
                    try {
                        sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                        i += 5;
                        continue;
                    } catch (Throwable ignored) {}
                }
                if (n == 'n') { sb.append('\n'); i++; continue; }
                if (n == 'r') { sb.append('\r'); i++; continue; }
                if (n == 't') { sb.append('\t'); i++; continue; }
                if (n == '"' || n == '\\' || n == '/') { sb.append(n); i++; continue; }
            }
            sb.append(c);
        }
        return sb.toString().replace("&amp;", "&").replace("&#38;", "&");
    }

    private static String extractVideoUrl(String raw) {
        // 只在 play_addr 对象内部找地址，避免把封面、头像或音乐地址误当视频。
        String addr = objectValue(raw, "\"play_addr\"");
        String u = pickPlayUrl(addr);
        if (u.length() == 0) u = pickPlayUrl(objectValue(raw, "\"play_addr_h264\""));
        if (u.length() == 0) u = pickPlayUrl(objectValue(raw, "\"download_addr\""));
        if (u.length() > 0) return cleanVideoUrl(u);
        // 兜底：整段数据里找 playwm 地址（仍保持无水印替换）。
        Matcher m = VIDEO_PLAYWm_RE.matcher(raw);
        if (m.find()) return cleanVideoUrl(decodeText(m.group(1)));
        return "";
    }

    /** 找到 key 后的对象 {...}，值为 null 或不是对象时返回空串。 */
    private static String objectValue(String raw, String quotedKey) {
        int from = 0;
        while (true) {
            int key = raw.indexOf(quotedKey, from);
            if (key < 0) return "";
            int start = valueStart(raw, key + quotedKey.length());
            if (start >= 0 && start < raw.length() && raw.charAt(start) == '{') {
                int end = matchPair(raw, start, '{', '}');
                if (end > start) return raw.substring(start, end + 1);
            }
            from = key + quotedKey.length();
        }
    }

    private static int valueStart(String raw, int keyEnd) {
        int colon = raw.indexOf(':', keyEnd);
        if (colon < 0) return -1;
        int i = colon + 1;
        while (i < raw.length() && Character.isWhitespace(raw.charAt(i))) i++;
        return i;
    }

    private static String pickPlayUrl(String addr) {
        if (addr == null || addr.length() == 0) return "";
        // playwm 是带水印播放地址，优先取它再做 playwm -> play。
        Matcher wm = VIDEO_PLAYWm_RE.matcher(addr);
        if (wm.find()) return decodeText(wm.group(1));
        Matcher m = Pattern.compile("\"(https?://[^\"]+)\"").matcher(addr);
        return m.find() ? decodeText(m.group(1)) : "";
    }

    private static String cleanVideoUrl(String u) {
        if (u == null) return "";
        String s = u.replace("\\/", "/").replace("&amp;", "&");
        s = s.replace("playwm", "play");
        s = s.replace("watermark=1", "watermark=0");
        s = s.replace("&watermark=1", "&watermark=0");
        return s;
    }

    private static void extractImagesAndMotion(String raw, List<String> images, List<String> motions) {
        Set<String> out = new LinkedHashSet<>();
        int from = 0;
        while (true) {
            int key = raw.indexOf("\"images\"", from);
            if (key < 0) break;
            int lb = valueStart(raw, key + "\"images\"".length());
            if (lb >= 0 && lb < raw.length() && raw.charAt(lb) == '[') {
                int rb = matchPair(raw, lb, '[', ']');
                if (rb > lb) {
                    String arr = raw.substring(lb, rb + 1);
                    collectImageObjects(arr, out);
                    if (!out.isEmpty()) {
                        for (String img : out) {
                            images.add(img);
                            motions.add("");
                        }
                        // 第二遍按对象顺序补动图地址，保持与 images 对齐。
                        collectMotionObjects(arr, motions);
                        break;
                    }
                }
            }
            from = key + "\"images\"".length();
        }
        if (images.isEmpty()) {
            // 老页面兜底：整段里只有 url_list。
            Matcher m = IMAGE_URL_RE.matcher(raw);
            while (m.find()) {
                String u = decodeText(m.group(1)).replace("\\/", "/").replace("&amp;", "&");
                if (u.startsWith("http")) images.add(u);
            }
            while (motions.size() < images.size()) motions.add("");
        }
    }

    /** 只取 images 数组里每个对象的第一个 url_list 地址，避免把头像/封面算进来。 */
    private static void collectImageObjects(String arr, Set<String> out) {
        int i = 0;
        while (i < arr.length()) {
            int obj = arr.indexOf('{', i);
            if (obj < 0) break;
            int end = matchPair(arr, obj, '{', '}');
            if (end <= obj) break;
            String one = arr.substring(obj, end + 1);
            Matcher m = IMAGE_URL_RE.matcher(one);
            if (m.find()) {
                String u = decodeText(m.group(1)).replace("\\/", "/").replace("&amp;", "&");
                if (u.startsWith("http")) out.add(u);
            }
            i = end + 1;
        }
    }

    /** 与 collectImageObjects 同序；静态图留空，动图写 video.play_addr 地址。 */
    private static void collectMotionObjects(String arr, List<String> motions) {
        int i = 0;
        int index = 0;
        while (i < arr.length() && index < motions.size()) {
            int obj = arr.indexOf('{', i);
            if (obj < 0) break;
            int end = matchPair(arr, obj, '{', '}');
            if (end <= obj) break;
            String one = arr.substring(obj, end + 1);
            Matcher direct = Pattern.compile("\"motionUrl\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"",
                    Pattern.CASE_INSENSITIVE).matcher(one);
            String motion = "";
            if (direct.find()) {
                motion = cleanVideoUrl(decodeText(direct.group(1)));
            } else {
                String videoObj = objectValue(one, "\"video\"");
                if (videoObj.length() > 0) motion = extractVideoUrl(videoObj);
            }
            if (motion != null && motion.length() > 0) motions.set(index, motion);
            index++;
            i = end + 1;
        }
    }

    private static String extractCover(String raw) {
        int from = 0;
        while (true) {
            int key = raw.indexOf("\"cover\"", from);
            if (key < 0) return "";
            int start = valueStart(raw, key + "\"cover\"".length());
            if (start >= 0 && start < raw.length() && raw.charAt(start) == '{') {
                int end = matchPair(raw, start, '{', '}');
                if (end > start) {
                    Matcher m = IMAGE_URL_RE.matcher(raw.substring(start, end + 1));
                    if (m.find()) {
                        return decodeText(m.group(1)).replace("\\/", "/").replace("&amp;", "&");
                    }
                }
            }
            from = key + "\"cover\"".length();
        }
    }

    private static String extractMusic(String raw) {
        Matcher m = MP3_RE.matcher(raw);
        return m.find() ? decodeText(m.group(1)).replace("\\/", "/").replace("&amp;", "&") : "";
    }
}
