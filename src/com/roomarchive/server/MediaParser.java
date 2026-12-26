package com.roomarchive.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * 媒体分享链接本机解析：抖音 / 小红书 / B站 / 快手 / 微博 / AcFun / Pixiv。
 * 只请求平台官方页面和公开接口，不经过第三方解析站；Cookie 只在本次请求内使用。
 */
public final class MediaParser {

    public static final String MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";
    public static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern URL_RE = Pattern.compile("https?://[^\\s\"'<>]+", Pattern.CASE_INSENSITIVE);

    private MediaParser() {}

    // =====================================================================
    // 结果模型
    // =====================================================================

    public static final class Result {
        public String platform = "";
        public String id = "";
        public String type = "video";
        public String title = "";
        public String author = "";
        public String cover = "";
        public String videoUrl = "";
        public String audioUrl = "";
        public String musicUrl = "";
        public String pageUrl = "";
        public String referer = "";
        public String userAgent = DESKTOP_UA;
        public String desc = "";
        public long durationMs = 0;
        public boolean hasMotion = false;
        public final List<String> images = new ArrayList<>();
        public final List<String> motionUrls = new ArrayList<>();

        public boolean isNote() {
            return "note".equals(type) || (!images.isEmpty() && isEmpty(videoUrl));
        }

        public String displayTitle() {
            if (!isEmpty(title)) return title.trim();
            return isEmpty(platform) ? I18n.t("媒体作品") : platform + (isNote() ? I18n.t("图文") : I18n.t("视频"));
        }

        public String safeBaseName() {
            String t = displayTitle();
            t = t.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
            t = t.replaceAll("\\s+", " ").trim();
            if (t.length() > 46) t = t.substring(0, 46);
            if (t.length() == 0) t = isEmpty(platform) ? I18n.t("媒体作品") : platform;
            return t + (isEmpty(id) ? "" : "_" + id);
        }
    }

    // =====================================================================
    // 入口
    // =====================================================================

    public static boolean isMediaUrl(String url) {
        if (isBuiltinMediaUrl(url)) return true;
        return ParserPluginRegistry.get().externalCanParse(url);
    }

    /** 只认内置七平台，插件层判断不能反过来调它，避免递归。 */
    public static boolean isBuiltinMediaUrl(String url) {
        return builtinPlatformOf(url).length() > 0;
    }

    /** 内置平台名；插件链接返回空。 */
    public static String builtinPlatformOf(String url) {
        String host = hostOf(url);
        if (host == null) return "";
        if (host.contains("douyin.com") || host.contains("iesdouyin.com")) return "抖音";
        if (host.contains("xiaohongshu.com") || host.contains("xhslink.com")) return "小红书";
        if (host.contains("bilibili.com") || host.equals("b23.tv")) return "B站";
        if (host.contains("kuaishou.com") || host.contains("chenzhongtech.com")
                || host.contains("gifshow.com")) return "快手";
        if (host.contains("weibo.com") || host.contains("weibo.cn") || host.equals("t.cn")) return "微博";
        if (host.contains("acfun.cn")) return "AcFun";
        if (host.contains("pixiv.net")) return "Pixiv";
        if (host.contains("tiktok.com")) return "TikTok";
        if (host.contains("youtube.com") || host.equals("youtu.be")) return "YouTube";
        if (host.contains("instagram.com")) return "Instagram";
        if (host.contains("x.com") || host.contains("twitter.com")) return "X";
        if (host.contains("facebook.com") || host.contains("fb.watch")) return "Facebook";
        if (host.contains("vimeo.com")) return "Vimeo";
        return "";
    }

    /** 平台显示名，内置优先，其次外部插件。 */
    public static String platformOf(String url) {
        String p = builtinPlatformOf(url);
        if (p.length() > 0) return p;
        return ParserPluginRegistry.get().labelFor(url);
    }

    public static Result parse(String shareText) throws Exception {
        String url = extractUrl(shareText);
        if (url == null || url.length() == 0) throw new Exception(I18n.t("没有识别到链接"));
        Result r = ParserPluginRegistry.get().parse(url);
        if (r != null) return r;
        String err = ParserPluginRegistry.get().lastError();
        if (err != null && err.length() > 0) throw new Exception(err);
        throw new Exception(I18n.t("暂不支持这个媒体平台"));
    }

    /** 内置七平台原始实现；插件内置适配器调这里，不能再调 parse()。 */
    static Result parseBuiltin(String url) throws Exception {
        String platform = builtinPlatformOf(url);
        switch (platform) {
            case "抖音": return parseDouyin(url);
            case "小红书": return parseXiaohongshu(url);
            case "B站": return parseBilibili(url);
            case "快手": return parseKuaishou(url);
            case "微博": return parseWeibo(url);
            case "AcFun": return parseAcfun(url);
            case "Pixiv": return parsePixiv(url);
            case "TikTok":
            case "YouTube":
            case "Instagram":
            case "X":
            case "Facebook":
            case "Vimeo": return parseGeneric(platform, url);
            default: throw new Exception(I18n.t("暂不支持这个媒体平台"));
        }
    }

    // =====================================================================
    // 抖音
    // =====================================================================

    private static Result parseDouyin(String url) throws Exception {
        DouyinParser.Result d = DouyinParser.parse(url);
        Result r = base(I18n.t("抖音"), d.id, d.type, d.pageUrl, "https://www.douyin.com/", DouyinParser.UA);
        r.title = d.title;
        r.author = d.author;
        r.cover = d.cover;
        r.videoUrl = d.videoUrl;
        r.musicUrl = d.musicUrl;
        r.durationMs = d.durationMs;
        r.images.addAll(d.images);
        r.motionUrls.addAll(d.motionUrls);
        while (r.motionUrls.size() < r.images.size()) r.motionUrls.add("");
        r.hasMotion = hasAny(r.motionUrls);
        if (d.isNote()) r.type = "note";
        return r;
    }

    // =====================================================================
    // 小红书
    // =====================================================================

    private static Result parseXiaohongshu(String url) throws Exception {
        String expanded = url;
        String host = hostOf(url);
        if (host != null && host.contains("xhslink.com")) {
            expanded = resolveShort(url, MOBILE_UA, "https://www.xiaohongshu.com/");
        }
        String id = first(expanded, "/(?:explore|discovery/item)/([0-9a-fA-F]{16,32})",
                "[?&](?:noteId|note_id)=([0-9a-fA-F]{16,32})");
        if (id == null) throw new Exception(I18n.t("无法从小红书链接里提取笔记 ID"));

        String pageUrl = expanded.contains("/explore/") || expanded.contains("/discovery/item/")
                ? expanded : "https://www.xiaohongshu.com/explore/" + id;
        Map<String, String> h = headers(DESKTOP_UA, "https://www.xiaohongshu.com/");
        h.put("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
        Fetch f = fetch(pageUrl, h, true, 4 * 1024 * 1024);
        String state = extractAfter(f.body, "window.__INITIAL_STATE__");
        if (state == null) {
            // 移动端页面偶尔保留旧版 noteData。
            Fetch m = fetch("https://www.xiaohongshu.com/discovery/item/" + id,
                    headers(MOBILE_UA, "https://www.xiaohongshu.com/"), true, 3 * 1024 * 1024);
            state = extractAfter(m.body, "window.__INITIAL_STATE__");
            if (state == null) f = m;
        }
        if (state == null) {
            // 没有 SSR 数据时退回 og 元信息；至少能保存封面和视频。
            Result meta = ogResult("小红书", id, pageUrl, f.body);
            if (meta != null) return meta;
            throw new Exception(I18n.t("小红书没有返回笔记数据，可能需要登录、xsec_token 已过期或链接已失效"));
        }

        JSONObject root = new JSONObject(cleanJson(state));
        JSONObject note = findNote(root, id);
        if (note == null) throw new Exception(I18n.t("小红书笔记数据解析失败"));

        Result r = base(I18n.t("小红书"), id, "note", pageUrl, "https://www.xiaohongshu.com/", DESKTOP_UA);
        r.title = note.optString("title", "");
        r.desc = note.optString("desc", "");
        JSONObject user = note.optJSONObject("user");
        if (user != null) r.author = user.optString("nickname", user.optString("nickName", ""));

        JSONArray imageList = note.optJSONArray("imageList");
        if (imageList == null) imageList = note.optJSONArray("images");
        if (imageList != null) {
            for (int i = 0; i < imageList.length(); i++) {
                JSONObject im = imageList.optJSONObject(i);
                if (im == null) continue;
                String u = firstNonEmpty(im.optString("urlDefault", ""), im.optString("urlPre", ""),
                        im.optString("url", ""), im.optString("masterUrl", ""));
                if (isEmpty(u)) {
                    JSONArray info = im.optJSONArray("infoList");
                    if (info != null) {
                        for (int k = 0; k < info.length(); k++) {
                            JSONObject o = info.optJSONObject(k);
                            if (o != null) {
                                u = firstNonEmpty(o.optString("url", ""), o.optString("urlDefault", ""));
                                if (!isEmpty(u)) break;
                            }
                        }
                    }
                }
                if (!isEmpty(u)) r.images.add(unescape(u));
            }
        }

        JSONObject video = note.optJSONObject("video");
        if (video != null) {
            String v = xhsVideoUrl(video);
            if (!isEmpty(v)) {
                r.videoUrl = v;
                r.type = "video";
            }
        }
        if (isEmpty(r.cover) && !r.images.isEmpty()) r.cover = r.images.get(0);
        if (isEmpty(r.videoUrl) && r.images.isEmpty()) throw new Exception(I18n.t("小红书笔记没有图片或视频"));
        if (isEmpty(r.title)) r.title = r.desc;
        return r;
    }

    private static String xhsVideoUrl(JSONObject video) {
        JSONObject media = video.optJSONObject("media");
        if (media != null) {
            JSONObject stream = media.optJSONObject("stream");
            if (stream != null) {
                String[] keys = {"h264", "h265", "av1"};
                for (String key : keys) {
                    JSONArray arr = stream.optJSONArray(key);
                    if (arr != null && arr.length() > 0) {
                        JSONObject o = arr.optJSONObject(0);
                        if (o != null) {
                            String u = firstNonEmpty(o.optString("masterUrl", ""), o.optString("url", ""));
                            if (!isEmpty(u)) return unescape(u);
                        }
                    }
                }
            }
        }
        JSONObject consumer = video.optJSONObject("consumer");
        if (consumer != null) {
            String key = consumer.optString("originVideoKey", "");
            if (!isEmpty(key)) {
                if (key.startsWith("http")) return unescape(key);
                return "https://sns-video-bd.xhscdn.com/" + key;
            }
        }
        return "";
    }

    /** 通用页兜底：读 og:video / video 标签 / 页面里的 playAddr，覆盖参考应用的通用解析类。 */
    private static Result parseGeneric(String platform, String url) throws Exception {
        String ua = "TikTok".equals(platform) ? MOBILE_UA : DESKTOP_UA;
        Fetch f = fetch(url, headers(ua, url), true, 3 * 1024 * 1024);
        if (f.code < 200 || f.code >= 300) throw new Exception(platform + I18n.t(" 页面 HTTP ") + f.code);
        String id = Integer.toHexString(url == null ? 0 : url.hashCode());
        Result r = ogResult(platform, id, url, f.body);
        if (r == null) r = base(platform, id, "video", url, url, ua);
        r.platform = platform;
        r.pageUrl = url;
        try { r.referer = "https://" + new URL(url).getHost() + "/"; } catch (Throwable ignored) {}
        r.userAgent = ua;
        if (isEmpty(r.videoUrl)) r.videoUrl = firstNonEmpty(attr(f.body, "video", "src"),
                jsonString(f.body, "playAddr"), jsonString(f.body, "downloadAddr"),
                jsonString(f.body, "video_url"));
        if (isEmpty(r.videoUrl) && r.images.isEmpty()) {
            throw new Exception(platform + I18n.t(" 页面没有公开视频地址，可能需要登录或已改版"));
        }
        return r;
    }

    private static String attr(String html, String tag, String name) {
        if (html == null) return "";
        Matcher m = Pattern.compile("<" + tag + "[^>]+" + name + "=[\"']([^\"']+)[\"']",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        return m.find() ? unescape(m.group(1)) : "";
    }

    private static String jsonString(String text, String key) {
        if (text == null) return "";
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(text);
        if (!m.find()) return "";
        String v = m.group(1);
        try { return v.replace("\\/", "/").replace("\\u002F", "/").replace("\\u0026", "&"); }
        catch (Throwable t) { return v; }
    }

    private static Result ogResult(String platform, String id, String pageUrl, String html) {
        if (html == null || html.length() == 0) return null;
        String title = meta(html, "og:title");
        String desc = meta(html, "og:description");
        String image = meta(html, "og:image");
        String video = firstNonEmpty(meta(html, "og:video"), meta(html, "og:video:url"),
                meta(html, "og:video:secure_url"));
        if (isEmpty(title) && isEmpty(image) && isEmpty(video)) return null;
        Result r = base(platform, id, isEmpty(video) ? "note" : "video", pageUrl,
                "https://www.xiaohongshu.com/", DESKTOP_UA);
        r.title = stripHtml(title);
        r.desc = stripHtml(desc);
        r.cover = image;
        r.videoUrl = video;
        if (!isEmpty(image)) r.images.add(image);
        return r;
    }

    private static String meta(String html, String key) {
        Matcher m = Pattern.compile("<meta[^>]+(?:property|name)=[\"']" + Pattern.quote(key)
                        + "[\"'][^>]+content=[\"']([^\"']*)[\"']",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (m.find()) return m.group(1);
        Matcher r = Pattern.compile("<meta[^>]+content=[\"']([^\"']*)[\"'][^>]+(?:property|name)=[\"']"
                        + Pattern.quote(key) + "[\"']",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        return r.find() ? r.group(1) : "";
    }

    private static JSONObject findNote(JSONObject root, String id) {        JSONObject note = root.optJSONObject("note");
        if (note != null) {
            JSONObject map = note.optJSONObject("noteDetailMap");
            if (map != null) {
                JSONObject entry = map.optJSONObject(id);
                if (entry != null) {
                    JSONObject n = entry.optJSONObject("note");
                    if (n != null) return n;
                }
                JSONArray names = map.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        JSONObject entry2 = map.optJSONObject(names.optString(i));
                        if (entry2 != null) {
                            JSONObject n = entry2.optJSONObject("note");
                            if (n != null) return n;
                        }
                    }
                }
            }
        }
        return findObjectWithKey(root, "imageList", id, 0);
    }

    // =====================================================================
    // B站
    // =====================================================================

    private static Result parseBilibili(String url) throws Exception {
        String expanded = url;
        String host = hostOf(url);
        if (host != null && host.equals("b23.tv")) {
            expanded = resolveShort(url, DESKTOP_UA, "https://www.bilibili.com/");
        }
        String bvid = first(expanded, "(BV[0-9A-Za-z]{10})");
        String aid = first(expanded, "(?:^|[/?&])av(\\d+)");
        if (bvid == null && aid == null) throw new Exception(I18n.t("无法从 B站链接里提取视频号"));

        Map<String, String> h = headers(DESKTOP_UA, "https://www.bilibili.com/");
        h.put("Accept", "application/json, text/plain, */*");
        String viewApi = "https://api.bilibili.com/x/web-interface/view?"
                + (bvid != null ? "bvid=" + bvid : "aid=" + aid);
        JSONObject view = jsonGet(viewApi, h);
        if (view.optInt("code", -1) != 0) {
            throw new Exception(I18n.t("B站接口返回：") + view.optString("message", I18n.t("未知错误")));
        }
        JSONObject data = view.optJSONObject("data");
        if (data == null) throw new Exception(I18n.t("B站没有返回视频信息"));
        String realBvid = data.optString("bvid", bvid == null ? "" : bvid);
        long cid = data.optLong("cid", 0);
        JSONArray pages = data.optJSONArray("pages");
        if (pages != null && pages.length() > 0 && cid <= 0) {
            JSONObject p0 = pages.optJSONObject(0);
            if (p0 != null) cid = p0.optLong("cid", 0);
        }
        String pageUrl = "https://www.bilibili.com/video/" + realBvid;
        Result r = base(I18n.t("B站"), realBvid, "video", pageUrl, "https://www.bilibili.com/", DESKTOP_UA);
        r.title = data.optString("title", "");
        r.durationMs = data.optLong("duration", 0) * 1000L;
        r.cover = data.optString("pic", "");
        JSONObject owner = data.optJSONObject("owner");
        if (owner != null) r.author = owner.optString("name", "");
        r.desc = data.optString("desc", "");

        String[] play = biliPlayUrl(realBvid, cid, h);
        if (play != null) {
            r.videoUrl = play[0] == null ? "" : play[0];
            r.audioUrl = play[1] == null ? "" : play[1];
        }
        if (isEmpty(r.videoUrl)) throw new Exception(I18n.t("B站没有返回播放地址，可能需要登录或视频已失效"));
        return r;
    }

    private static String[] biliPlayUrl(String bvid, long cid, Map<String, String> baseHeaders) {
        String[][] tries = {
                {"https://api.bilibili.com/x/player/playurl?bvid=" + bvid + "&cid=" + cid
                        + "&qn=120&fnval=4048&fnver=0&fourk=1", "dash"},
                {"https://api.bilibili.com/x/player/playurl?bvid=" + bvid + "&cid=" + cid
                        + "&qn=80&fnval=16&fnver=0&fourk=1", "dash"},
                {"https://api.bilibili.com/x/player/playurl?bvid=" + bvid + "&cid=" + cid
                        + "&qn=80&fnval=0&fnver=0&platform=html5&high_quality=1", "durl"},
                {"https://api.bilibili.com/x/player/playurl?bvid=" + bvid + "&cid=" + cid
                        + "&qn=64&fnval=0&platform=html5", "durl"}
        };
        for (String[] t : tries) {
            try {
                JSONObject j = jsonGet(t[0], baseHeaders);
                if (j.optInt("code", -1) != 0) continue;
                JSONObject d = j.optJSONObject("data");
                if (d == null) continue;
                if ("dash".equals(t[1])) {
                    JSONObject dash = d.optJSONObject("dash");
                    if (dash == null) continue;
                    JSONObject v = bestDash(dash.optJSONArray("video"));
                    JSONObject a = bestDash(dash.optJSONArray("audio"));
                    if (v != null) {
                        String video = firstNonEmpty(v.optString("baseUrl", ""), v.optString("base_url", ""));
                        String audio = a == null ? "" : firstNonEmpty(a.optString("baseUrl", ""), a.optString("base_url", ""));
                        if (!isEmpty(video)) return new String[]{video, audio};
                    }
                } else {
                    JSONArray durl = d.optJSONArray("durl");
                    if (durl != null && durl.length() > 0) {
                        JSONObject o = durl.optJSONObject(0);
                        if (o != null) return new String[]{o.optString("url", ""), ""};
                    }
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static JSONObject bestDash(JSONArray arr) {
        if (arr == null || arr.length() == 0) return null;
        JSONObject best = null;
        long bestScore = -1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long score = o.optLong("id", 0) * 1000000L + o.optLong("bandwidth", 0);
            if (score > bestScore) {
                bestScore = score;
                best = o;
            }
        }
        return best;
    }

    // =====================================================================
    // 快手
    // =====================================================================

    private static Result parseKuaishou(String url) throws Exception {
        String expanded = url;
        String host = hostOf(url);
        if (host != null && (host.startsWith("v.kuaishou.com") || host.contains("gifshow.com"))) {
            expanded = resolveShort(url, MOBILE_UA, "https://www.kuaishou.com/");
        }
        String id = first(expanded, "/(?:short-video|photo|fw/photo)/([A-Za-z0-9_-]+)");
        if (id == null) throw new Exception(I18n.t("无法从快手链接里提取作品 ID"));
        String pageUrl = "https://www.kuaishou.com/short-video/" + id;

        Map<String, String> h = headers(MOBILE_UA, "https://www.kuaishou.com/");
        Fetch f = fetch(pageUrl, h, true, 4 * 1024 * 1024);
        String state = extractAfter(f.body, "window.__APOLLO_STATE__");
        JSONObject root = null;
        if (state != null) {
            try { root = new JSONObject(cleanJson(state)); } catch (Throwable ignored) {}
        }
        JSONObject photo = root == null ? null : findObjectWithKey(root, "photoUrl", id, 0);
        if (photo == null && root != null) photo = findObjectWithKey(root, "srcNoMark", id, 0);

        Result r = base(I18n.t("快手"), id, "video", pageUrl, "https://www.kuaishou.com/", MOBILE_UA);
        if (photo != null) {
            r.title = firstNonEmpty(photo.optString("caption", ""), photo.optString("title", ""));
            r.author = firstNonEmpty(photo.optString("userName", ""), photo.optString("name", ""));
            r.cover = firstNonEmpty(photo.optString("poster", ""), photo.optString("coverUrl", ""));
            r.videoUrl = firstNonEmpty(photo.optString("srcNoMark", ""), photo.optString("photoUrl", ""),
                    photo.optString("playUrl", ""));
            JSONArray imgs = photo.optJSONArray("images");
            if (imgs != null) {
                for (int i = 0; i < imgs.length(); i++) {
                    JSONObject o = imgs.optJSONObject(i);
                    if (o != null) {
                        String u = firstNonEmpty(o.optString("url", ""), o.optString("cdnUrl", ""));
                        if (!isEmpty(u)) r.images.add(unescape(u));
                    }
                }
            }
        }
        if (isEmpty(r.videoUrl)) r.videoUrl = first(f.body, "\"srcNoMark\"\\s*:\\s*\"([^\"]+)\"",
                "\"mainMvUrls\"\\s*:\\s*\\[\\s*\\{[^}]*\"url\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"",
                "\"photoUrl\"\\s*:\\s*\"([^\"]+)\"");
        if (isEmpty(r.title)) r.title = first(f.body, "\"caption\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"");
        if (isEmpty(r.author)) r.author = first(f.body, "\"userName\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"");
        if (isEmpty(r.cover)) r.cover = first(f.body,
                "\"coverUrls\"\\s*:\\s*\\[\\s*\\{\\s*\"cdn\"\\s*:\\s*\"[^\"]*\"\\s*,\\s*\"url\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"",
                "\"poster\"\\s*:\\s*\"([^\"]+)\"");
        String realId = first(f.body, "\"photoId\"\\s*:\\s*\"([^\"]+)\"");
        if (!isEmpty(realId)) r.id = realId;        r.videoUrl = unescape(r.videoUrl);
        r.cover = unescape(r.cover);
        if (!r.images.isEmpty() && isEmpty(r.videoUrl)) r.type = "note";
        if (isEmpty(r.videoUrl) && r.images.isEmpty()) {
            throw new Exception(I18n.t("快手没有返回作品数据，可能需要登录或链接已失效"));
        }
        return r;
    }

    // =====================================================================
    // 微博
    // =====================================================================

    private static Result parseWeibo(String url) throws Exception {
        String expanded = url;
        String host = hostOf(url);
        if (host != null && host.equals("t.cn")) {
            expanded = resolveShort(url, MOBILE_UA, "https://m.weibo.cn/");
        }
        String id = first(expanded, "/status/([A-Za-z0-9]+)", "/detail/([A-Za-z0-9]+)",
                "weibo\\.com/\\d+/([A-Za-z0-9]+)");
        if (id == null) throw new Exception(I18n.t("无法从微博链接里提取微博 ID"));
        String pageUrl = "https://m.weibo.cn/detail/" + id;

        Map<String, String> h = headers(MOBILE_UA, "https://m.weibo.cn/");
        h.put("Accept", "application/json, text/plain, */*");
        h.put("X-Requested-With", "XMLHttpRequest");
        h.put("MWeibo-Pwa", "1");
        JSONObject j = jsonGet("https://m.weibo.cn/statuses/show?id=" + id, h);
        JSONObject data = j.optJSONObject("data");
        if (data == null) {
            Fetch f = fetch(pageUrl, headers(MOBILE_UA, "https://m.weibo.cn/"), true, 3 * 1024 * 1024);
            data = new JSONObject(cleanJson(extractAfter(f.body, "var $render_data ="))).optJSONObject("status");
        }
        if (data == null) throw new Exception(I18n.t("微博没有返回正文，链接可能失效或需要登录"));

        Result r = base(I18n.t("微博"), id, "note", pageUrl, "https://m.weibo.cn/", MOBILE_UA);
        r.title = stripHtml(data.optString("text", ""));
        if (r.title.length() > 60) r.title = r.title.substring(0, 60);
        JSONObject user = data.optJSONObject("user");
        if (user != null) r.author = user.optString("screen_name", "");

        JSONArray pics = data.optJSONArray("pic_urls");
        if (pics == null) pics = data.optJSONArray("pics");
        if (pics != null) {
            for (int i = 0; i < pics.length(); i++) {
                JSONObject o = pics.optJSONObject(i);
                if (o == null) continue;
                JSONObject large = o.optJSONObject("large");
                String u = large == null ? "" : large.optString("url", "");
                if (isEmpty(u)) u = firstNonEmpty(o.optString("large", ""), o.optString("bmiddle_pic", ""),
                        o.optString("thumbnail_pic", ""));
                if (!isEmpty(u)) r.images.add(u.replace("/thumbnail/", "/large/").replace("/orj360/", "/large/"));
            }
        }
        JSONObject pageInfo = data.optJSONObject("page_info");
        if (pageInfo != null) {
            JSONObject media = pageInfo.optJSONObject("media_info");
            if (media != null) {
                JSONObject urls = media.optJSONObject("urls");
                String best = urls == null ? "" : firstNonEmpty(urls.optString("mp4_720p_mp4", ""),
                        urls.optString("mp4_hd_mp4", ""), urls.optString("mp4_ld_mp4", ""));
                String v = firstNonEmpty(best, media.optString("stream_url", ""), media.optString("stream_url_hd", ""));
                if (!isEmpty(v)) r.videoUrl = v;
                JSONArray playback = media.optJSONArray("playback_list");
                if (isEmpty(r.videoUrl) && playback != null) {
                    for (int i = 0; i < playback.length(); i++) {
                        JSONObject p = playback.optJSONObject(i);
                        JSONObject info = p == null ? null : p.optJSONObject("play_info");
                        if (info != null) {
                            String u = info.optString("url", "");
                            if (!isEmpty(u)) { r.videoUrl = u; break; }
                        }
                    }
                }
            }
            JSONObject pagePic = pageInfo.optJSONObject("page_pic");
            if (pagePic != null && isEmpty(r.cover)) r.cover = pagePic.optString("url", "");
            if (isEmpty(r.title)) r.title = pageInfo.optString("title", "");
        }
        if (isEmpty(r.cover) && !r.images.isEmpty()) r.cover = r.images.get(0);
        if (!isEmpty(r.videoUrl)) r.type = "video";
        if (isEmpty(r.videoUrl) && r.images.isEmpty()) throw new Exception(I18n.t("这条微博没有可下载的图片或视频"));
        return r;
    }

    // =====================================================================
    // AcFun
    // =====================================================================

    private static Result parseAcfun(String url) throws Exception {
        String id = first(url, "/v/ac(\\d+)");
        if (id == null) throw new Exception(I18n.t("无法从 AcFun 链接里提取稿件号"));
        String pageUrl = "https://www.acfun.cn/v/ac" + id;
        Map<String, String> h = headers(DESKTOP_UA, "https://www.acfun.cn/");
        Fetch f = fetch(pageUrl, h, true, 4 * 1024 * 1024);

        Result r = base("AcFun", id, "video", pageUrl, "https://www.acfun.cn/", DESKTOP_UA);
        r.title = first(f.body, "\"title\"\\s*:\\s*\"([^\"]+)\"");
        if (isEmpty(r.title)) r.title = first(f.body, "<title>([^<]*)</title>");
        r.title = stripHtml(r.title).replace(I18n.t("- AcFun弹幕视频网"), "").replace(" - AcFun", "").trim();
        r.author = first(f.body, "\"userName\"\\s*:\\s*\"([^\"]+)\"", "\"name\"\\s*:\\s*\"([^\"]+)\"");
        r.cover = first(f.body, "\"coverUrl\"\\s*:\\s*\"([^\"]+)\"");

        String ks = first(f.body, "\"ksPlayJson\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"");
        if (isEmpty(ks)) {
            JSONObject pageInfo = findObjectWithKey(extractJsonObject(f.body, "window.pageInfo"), "ksPlayJson", "", 0);
            if (pageInfo != null) ks = pageInfo.optString("ksPlayJson", "");
        }
        if (!isEmpty(ks)) {
            String decoded = unescape(ks).replace("\\\"", "\"");
            try {
                JSONObject root = new JSONObject(decoded);
                String v = acfunPlayUrl(root);
                if (!isEmpty(v)) r.videoUrl = v;
            } catch (Throwable ignored) {}
        }
        if (isEmpty(r.videoUrl)) {
            String v = first(f.body, "\"playUrl\"\\s*:\\s*\"([^\"]+)\"");
            if (!isEmpty(v)) r.videoUrl = unescape(v);
        }
        if (isEmpty(r.videoUrl)) {
            try {
                Map<String, String> ah = headers(DESKTOP_UA, pageUrl);
                JSONObject j = jsonGet("https://www.acfun.cn/rest/pc-direct/play/playInfo?videoId=" + id, ah);
                JSONObject info = j.optJSONObject("playInfo");
                if (info != null) {
                    JSONArray streams = info.optJSONArray("streamList");
                    if (streams != null && streams.length() > 0) {
                        JSONObject s = streams.optJSONObject(0);
                        JSONArray urls = s == null ? null : s.optJSONArray("playUrls");
                        if (urls != null && urls.length() > 0) {
                            JSONObject u = urls.optJSONObject(0);
                            if (u != null) r.videoUrl = u.optString("url", "");
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        r.videoUrl = unescape(r.videoUrl);
        r.cover = unescape(r.cover);
        if (isEmpty(r.videoUrl)) throw new Exception(I18n.t("AcFun 没有返回播放地址，可能需要登录或稿件已失效"));
        return r;
    }

    private static String acfunPlayUrl(JSONObject root) {
        JSONArray sets = root.optJSONArray("adaptationSet");
        if (sets == null) return "";
        JSONObject best = null;
        long bestScore = -1;
        for (int i = 0; i < sets.length(); i++) {
            JSONObject set = sets.optJSONObject(i);
            JSONArray reps = set == null ? null : set.optJSONArray("representation");
            if (reps == null) continue;
            for (int k = 0; k < reps.length(); k++) {
                JSONObject o = reps.optJSONObject(k);
                if (o == null) continue;
                long score = o.optLong("qualityType", 0) * 1000000L + o.optLong("size", 0);
                String u = firstNonEmpty(o.optString("url", ""), o.optString("backupUrl", ""));
                if (!isEmpty(u) && score > bestScore) {
                    bestScore = score;
                    best = o;
                }
            }
        }
        if (best == null) return "";
        return firstNonEmpty(best.optString("url", ""), best.optString("backupUrl", ""));
    }

    // =====================================================================
    // Pixiv
    // =====================================================================

    private static Result parsePixiv(String url) throws Exception {
        String id = first(url, "/artworks/(\\d+)", "[?&]illust_id=(\\d+)");
        if (id == null) throw new Exception(I18n.t("无法从 Pixiv 链接里提取作品 ID"));
        String pageUrl = "https://www.pixiv.net/artworks/" + id;
        Map<String, String> h = headers(DESKTOP_UA, "https://www.pixiv.net/");
        h.put("Accept", "application/json, text/plain, */*");

        JSONObject j = jsonGet("https://www.pixiv.net/ajax/illust/" + id, h);
        if (j.optBoolean("error", false)) throw new Exception(I18n.t("Pixiv 返回：") + j.optString("message", I18n.t("作品不可见")));
        JSONObject body = j.optJSONObject("body");
        if (body == null) throw new Exception(I18n.t("Pixiv 没有返回作品数据"));

        Result r = base("Pixiv", id, "note", pageUrl, "https://www.pixiv.net/", DESKTOP_UA);
        r.title = body.optString("illustTitle", body.optString("title", ""));
        r.author = body.optString("userName", "");
        JSONObject urls = body.optJSONObject("urls");
        if (urls != null) {
            r.cover = urls.optString("original", urls.optString("regular", ""));
        }
        int count = body.optInt("pageCount", 1);
        try {
            JSONObject pages = jsonGet("https://www.pixiv.net/ajax/illust/" + id + "/pages", h);
            JSONArray arr = pages.optJSONArray("body");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject p = arr.optJSONObject(i);
                    JSONObject pu = p == null ? null : p.optJSONObject("urls");
                    if (pu != null) {
                        String u = pu.optString("original", "");
                        if (!isEmpty(u)) r.images.add(u);
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (r.images.isEmpty() && !isEmpty(r.cover)) r.images.add(r.cover);
        if (r.images.size() > 1) r.type = "note";
        if (r.images.isEmpty()) throw new Exception(I18n.t("Pixiv 作品没有可下载的图片"));
        r.desc = body.optString("description", "");
        return r;
    }

    // =====================================================================
    // JSON / 页面工具
    // =====================================================================

    private static Result base(String platform, String id, String type, String pageUrl,
                               String referer, String ua) {
        Result r = new Result();
        r.platform = platform;
        r.id = id == null ? "" : id;
        r.type = type == null || type.length() == 0 ? "video" : type;
        r.pageUrl = pageUrl == null ? "" : pageUrl;
        r.referer = referer == null ? "" : referer;
        r.userAgent = ua == null ? DESKTOP_UA : ua;
        return r;
    }

    private static JSONObject findObjectWithKey(JSONObject root, String key, String preferId, int depth) {
        if (root == null || depth > 8) return null;
        if (root.has(key)) {
            if (isEmpty(preferId)) return root;
            String id = firstNonEmpty(root.optString("noteId", ""), root.optString("id", ""),
                    root.optString("photoId", ""));
            if (isEmpty(id) || id.equals(preferId) || id.contains(preferId)) return root;
        }
        JSONArray names = root.names();
        if (names == null) return null;
        for (int i = 0; i < names.length(); i++) {
            Object v = root.opt(names.optString(i));
            if (v instanceof JSONObject) {
                JSONObject hit = findObjectWithKey((JSONObject) v, key, preferId, depth + 1);
                if (hit != null) return hit;
            } else if (v instanceof JSONArray) {
                JSONArray arr = (JSONArray) v;
                for (int k = 0; k < arr.length(); k++) {
                    Object x = arr.opt(k);
                    if (x instanceof JSONObject) {
                        JSONObject hit = findObjectWithKey((JSONObject) x, key, preferId, depth + 1);
                        if (hit != null) return hit;
                    }
                }
            }
        }
        return null;
    }

    private static JSONObject extractJsonObject(String html, String marker) {
        if (html == null) return null;
        int at = html.indexOf(marker);
        if (at < 0) return null;
        String s = extractAfter(html, marker);
        if (s == null) return null;
        try { return new JSONObject(cleanJson(s)); } catch (Throwable ignored) { return null; }
    }

    /** 取 marker 后的第一个 JSON 对象；兼容 `=`、`:` 和空格。 */
    public static String extractAfter(String html, String marker) {
        if (html == null || marker == null) return null;
        int at = html.indexOf(marker);
        if (at < 0) return null;
        int start = html.indexOf('{', at + marker.length());
        if (start < 0) return null;
        int end = matchPair(html, start, '{', '}');
        if (end <= start) return null;
        return html.substring(start, end + 1).replace("undefined", "null");
    }

    private static String cleanJson(String s) {
        if (s == null) return "{}";
        String out = s.replace("undefined", "null").replace("NaN", "0");
        out = out.replace("\\/", "/");
        return out;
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
            if (c == '"') inString = true;
            else if (c == open) depth++;
            else if (c == close) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static String stripHtml(String s) {
        if (s == null) return "";
        return s.replaceAll("<br\\s*/?>", "\n").replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").trim();
    }

    public static String unescape(String s) {
        if (s == null) return "";
        String out = s.replace("\\/", "/").replace("\\u002F", "/").replace("\\u0026", "&")
                .replace("&amp;", "&");
        try { out = URLDecoder.decode(out.replace("+", "%2B"), "UTF-8"); }
        catch (Throwable ignored) {}
        return out;
    }

    private static boolean hasAny(List<String> list) {
        for (String s : list) if (!isEmpty(s)) return true;
        return false;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) if (!isEmpty(v)) return v;
        return "";
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().length() == 0;
    }

    private static String first(String text, String... regexes) {
        if (text == null) return null;
        for (String re : regexes) {
            Matcher m = Pattern.compile(re, Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(text);
            if (m.find()) return unescape(m.group(1));
        }
        return null;
    }

    public static String extractUrl(String text) {
        if (text == null) return null;
        String s = text.trim();
        Matcher m = URL_RE.matcher(s);
        if (m.find()) return trimUrl(m.group());
        Matcher bare = Pattern.compile(
                "(?:v\\.douyin\\.com|www\\.douyin\\.com|www\\.iesdouyin\\.com|v\\.kuaishou\\.com|"
                        + "www\\.kuaishou\\.com|b23\\.tv|xhslink\\.com|www\\.xiaohongshu\\.com|"
                        + "m\\.weibo\\.cn|weibo\\.com|t\\.cn|www\\.acfun\\.cn|www\\.pixiv\\.net)/[^\\s]+")
                .matcher(s);
        if (bare.find()) return "https://" + trimUrl(bare.group());
        return null;
    }

    private static String trimUrl(String u) {
        if (u == null) return null;
        int end = u.length();
        while (end > 0) {
            char c = u.charAt(end - 1);
            if (c == '，' || c == '。' || c == '、' || c == '；' || c == '：' || c == '！'
                    || c == '？' || c == '）' || c == '】' || c == '》' || c == '」' || c == '』'
                    || c == ',' || c == '.') end--;
            else break;
        }
        return u.substring(0, end);
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost().toLowerCase(Locale.US); }
        catch (Throwable t) { return null; }
    }

    private static Map<String, String> headers(String ua, String referer) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", ua);
        h.put("Referer", referer);
        h.put("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
        h.put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
        h.put("Cache-Control", "no-cache");
        h.put("Pragma", "no-cache");
        h.put("Accept-Encoding", "gzip");
        return h;
    }

    // =====================================================================
    // HTTP
    // =====================================================================

    public static final class Fetch {
        public int code;
        public String body = "";
        public String cookie = "";
        public String finalUrl = "";
    }

    public static Fetch fetch(String url, Map<String, String> h, boolean follow, int maxBytes)
            throws IOException {
        String cur = url;
        String jar = "";
        for (int hop = 0; hop < 10; hop++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(cur.replace(" ", "%20")).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                if (h != null) for (Map.Entry<String, String> e : h.entrySet()) {
                    if (e.getValue() != null) c.setRequestProperty(e.getKey(), e.getValue());
                }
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
                if (code >= 200 && code < 300) f.body = readBody(c, maxBytes);
                else if (code == 403 || code == 404) f.body = "";
                else {
                    try { f.body = readBody(c, maxBytes); } catch (Throwable ignored) {}
                }
                return f;
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
            }
        }
        throw new IOException(I18n.t("跳转次数过多"));
    }

    private static JSONObject jsonGet(String url, Map<String, String> h) throws Exception {
        Fetch f = fetch(url, h, true, 8 * 1024 * 1024);
        if (f.code < 200 || f.code >= 300) throw new Exception(I18n.t("接口返回 HTTP ") + f.code);
        String body = f.body == null ? "" : f.body.trim();
        if (body.startsWith("\ufeff")) body = body.substring(1);
        return new JSONObject(body);
    }

    private static String resolveShort(String shortUrl, String ua, String referer) {
        try {
            Map<String, String> h = headers(ua, referer);
            Fetch f = fetch(shortUrl, h, true, 256 * 1024);
            return f.finalUrl == null || f.finalUrl.length() == 0 ? shortUrl : f.finalUrl;
        } catch (Throwable t) {
            return shortUrl;
        }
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
            if (n.equals(name)) { sb.append(pair); replaced = true; }
            else sb.append(s);
            sb.append("; ");
        }
        if (!replaced) sb.append(pair);
        return sb.toString().trim();
    }

    private static String readBody(HttpURLConnection c, int maxBytes) throws IOException {
        InputStream is = c.getInputStream();
        String enc = c.getContentEncoding();
        if (enc != null && enc.toLowerCase(Locale.US).contains("gzip")) is = new GZIPInputStream(is);
        else if (enc != null && enc.toLowerCase(Locale.US).contains("deflate")) is = new InflaterInputStream(is);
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
}
