package com.roomarchive.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * 网盘分享解析：夸克 / UC / 123 / 百度 / 115 / 迅雷 / 光鸭 / 139 / 城通 / 小飞机 / GitHub。
 * 蓝奏云仍由 {@link LanzouResolver} 处理。
 *
 * 解析层参考 YunGet 2.7.37（AGPL-3.0）的公开接口行为，使用 Java 重写；
 * 不包含 YunGet 的 UI、下载引擎、账号体系或插件运行时。
 */
public final class NetDiskResolver {

    private NetDiskResolver() {}

    public static final class Item {
        public String name = "";
        public String displayName = "";
        public String directUrl = "";
        public String referer = "";
        public String cookie = "";
        public String fid = "";
        public String fidToken = "";
        public String parentFid = "0";
        public String error = "";
        public long size = 0;
        public boolean dir = false;
        /** UI 批量选择：只影响当前解析结果，不参与下载协议。 */
        public boolean selected = false;
        /** 第 2 步：临时转存清理句柄与账号来源。 */
        public String cleanupId = "";
        public String refreshRef = "";
        public String sourceAccountId = "";
    }

    public static final class Result {
        public String platform = "";
        public String title = "";
        public String note = "";
        public String error = "";
        public String shareId = "";
        public String stoken = "";
        public String pwd = "";
        public String sourceUrl = "";
        public boolean needsLogin = false;
        public final List<Item> items = new ArrayList<>();
    }

    private static final class Resp {
        int code;
        String body = "";
        String location = "";
        final Map<String, String> cookies = new LinkedHashMap<>();
    }

    private static volatile String SEED_COOKIE = "";
    private static volatile String SEED_TOKEN = "";

    /** 把应用内 WebView 登录后的 Cookie 带进解析器；空字符串表示游客。 */
    public static void setSeedCookie(String cookie) {
        SEED_COOKIE = cookie == null ? "" : cookie;
    }

    /** 123 云盘用 Authorization: Bearer <authorToken>，与 Cookie 分开注入。 */
    public static void setSeedToken(String token) {
        SEED_TOKEN = token == null ? "" : token;
    }

    private static final class Jar {
        final Map<String, String> cookies = new LinkedHashMap<>();

        Jar() {
            String raw = SEED_COOKIE;
            if (raw == null || raw.length() == 0) return;
            for (String part : raw.split(";")) {
                int eq = part.indexOf('=');
                if (eq > 0) cookies.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            }
        }

        void absorb(Resp r) {
            if (r == null) return;
            for (Map.Entry<String, String> e : r.cookies.entrySet()) {
                if (e.getValue() != null && e.getValue().length() > 0) cookies.put(e.getKey(), e.getValue());
            }
        }

        String header() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : cookies.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.toString();
        }
    }

    private static final String UA_PC =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 小飞机反爬：三类桌面 UA 轮换，403/409 时换 UA 重试。 */
    private static final String[] FEIJIPAN_UAS = new String[]{
            UA_PC,
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/18.1 Safari/605.1.15"
    };

    // ---------------- 对外入口 ----------------

    public static String detect(String url) {
        return com.roomarchive.server.netdisk.PlatformRegistry.detect(url);
    }

    /** 旧识别逻辑，保留给 PlatformRegistry 的适配器调用，避免递归。 */
    public static String detectRaw(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        if (u.contains("pan.quark.cn") || u.contains("quark.cn")) return "quark";
        if (u.contains("drive.uc.cn") || u.contains("fast.uc.cn")) return "uc";
        if (u.contains("123pan.com") || u.contains("123pan.cn") || u.contains("123865.com")
                || u.contains("123684.com") || u.contains("123912.com")) return "pan123";
        if (u.contains("pan.baidu.com") || u.contains("baidu.com/s/")) return "baidu";
        if (u.contains("115.com/") || u.contains("115cdn.com/") || u.contains("anxia.com/")) return "pan115";
        if (u.contains("pan.xunlei.com") || u.contains("xunlei.com/s/")) return "xunlei";
        if (u.contains("guangyapan.com")) return "guangya";
        if (u.contains("yun.139.com") || u.contains("caiyun.139.com") || u.contains("139.com/w/i/")) return "c139";
        if (u.contains("alipan.com") || u.contains("aliyundrive.com")) return "aliyun";
        if (u.contains("cloud.189.cn")) return "tianyi";
        if (u.contains("weiyun.com")) return "weiyun";
        if (u.contains("wopan.com") || u.contains("wo.cn")) return "wopan";
        if (u.contains("mypikpak.com") || u.contains("pikpak.com")) return "pikpak";
        if (u.contains("ilanzou.com")) return "ilanzou";
        if (u.contains("feijipan.com") || u.contains("feijix.com")) return "feijipan";
        if (u.contains("ctfile.com") || u.contains("545c.com")) return "ctfile";
        if (u.contains("github.com") || u.contains("githubusercontent.com") || u.contains("github.io")) return "github";
        return "";
    }

    public static Result resolve(String url, String pwd) {
        return com.roomarchive.server.netdisk.PlatformRegistry.resolveLegacy(url, pwd);
    }

    /** 单平台解析入口，供 PlatformResolver 适配器复用；保持旧 switch 的全部行为。 */
    public static Result resolveDirect(String platform, String url, String pwd) {
        String p = platform == null ? "" : platform;
        Result r;
        try {
            if ("quark".equals(p)) r = quark(url, pwd);
            else if ("uc".equals(p)) r = uc(url, pwd);
            else if ("pan123".equals(p)) r = pan123(url, pwd);
            else if ("baidu".equals(p) || "pan115".equals(p) || "xunlei".equals(p)
                    || "guangya".equals(p) || "c139".equals(p)) {
                r = com.roomarchive.server.netdisk.ExtraPlatformResolvers.resolve(
                        p, url, pwd, SEED_COOKIE, SEED_TOKEN);
            }
            else if ("feijipan".equals(p)) r = feijipan(url, pwd);
            else if ("ctfile".equals(p)) r = ctfile(url, pwd);
            else if ("lanzou".equals(p) || "ilanzou".equals(p)) {
                com.roomarchive.server.netdisk.PlatformResolver pr =
                        com.roomarchive.server.netdisk.PlatformRegistry.byId(p);
                if (pr == null) throw new Exception(I18n.t("平台未注册"));
                r = pr.resolve(url, pwd).toLegacy();
            }
            else if ("github".equals(p)) r = github(url);
            else {
                r = new Result();
                r.platform = I18n.t("未知");
                r.error = I18n.t("暂不支持这个链接");
            }
        } catch (Throwable t) {
            r = new Result();
            r.platform = platformName(p);
            r.error = clean(t.getMessage());
        }
        r.sourceUrl = url;
        if (r.pwd == null || r.pwd.length() == 0) r.pwd = pwd == null ? "" : pwd;
        return r;
    }

    public static String seedCookie() { return SEED_COOKIE; }

    public static String seedToken() { return SEED_TOKEN; }

    public static String platformName(String p) {
        return com.roomarchive.server.netdisk.PlatformRegistry.name(p);
    }

    // ---------------- 夸克 ----------------

    private static Result quark(String url, String pwd) throws Exception {
        Result r = new Result();
        r.platform = I18n.t("夸克网盘");
        r.pwd = pwd == null ? "" : pwd;
        r.shareId = first(url, "pan\\.quark\\.cn/s/([A-Za-z0-9]+)");
        if (r.shareId == null) throw new Exception(I18n.t("没识别到夸克分享 ID"));
        String passcode = pwd == null ? "" : pwd;
        Jar jar = new Jar();
        String apiUa = "quark-cloud-drive/2.5.20 (Windows; 10.0.19045) Android/0";
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", apiUa);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://pan.quark.cn");
        h.put("Referer", "https://pan.quark.cn/");

        JSONObject body = new JSONObject();
        body.put("pwd_id", r.shareId);
        body.put("passcode", passcode);
        body.put("support_visit_limit_private_share", true);
        Resp tr = request("POST", "https://drive-pc.quark.cn/1/clouddrive/share/sharepage/token?pr=ucpro&fr=pc",
                h, body.toString(), jar);
        jar.absorb(tr);
        JSONObject troot = json(tr.body);
        int tcode = troot.optInt("code");
        if (tcode != 0) throw new Exception(apiError(troot, I18n.t("分享打开失败"), tcode));
        JSONObject td = troot.optJSONObject("data");
        if (td == null) throw new Exception(I18n.t("夸克没有返回分享会话"));
        r.stoken = td.optString("stoken");
        r.title = td.optString("title");
        if (r.stoken.length() == 0) throw new Exception(I18n.t("夸克分享会话为空，可能需要提取码"));

        quarkCollect(r, "0", "", 0, jar, apiUa);
        if (r.items.isEmpty()) r.note = I18n.t("分享目录是空的，或链接已失效");
        return r;
    }

    private static JSONArray quarkDetail(Result r, String pdirFid, Jar jar, String apiUa) throws Exception {
        String detail = "https://drive-pc.quark.cn/1/clouddrive/share/sharepage/detail?pr=ucpro&fr=pc"
                + "&pwd_id=" + enc(r.shareId) + "&stoken=" + enc(r.stoken)
                + "&pdir_fid=" + enc(pdirFid) + "&ver=2&force=0&_page=1&_size=100"
                + "&_fetch_banner=1&_fetch_share=1&_fetch_total=1"
                + "&_sort=file_type:asc,updated_at:desc";
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", apiUa);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Origin", "https://pan.quark.cn");
        h.put("Referer", "https://pan.quark.cn/");
        h.put("Cookie", jar.header());
        Resp dr = request("GET", detail, h, null, jar);
        jar.absorb(dr);
        JSONObject droot = json(dr.body);
        if (droot.optInt("code") != 0) throw new Exception(apiError(droot, I18n.t("读取夸克目录失败"), droot.optInt("code")));
        JSONObject dd = droot.optJSONObject("data");
        JSONArray list = dd == null ? null : dd.optJSONArray("list");
        return list == null ? new JSONArray() : list;
    }

    private static void quarkCollect(Result r, String pdirFid, String prefix, int depth,
                                     Jar jar, String apiUa) throws Exception {
        if (depth > 3 || r.items.size() > 300) return;
        JSONArray list = quarkDetail(r, pdirFid, jar, apiUa);
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            boolean dir = o.optBoolean("dir", false);
            String name = o.optString("file_name");
            if (dir) {
                if (depth < 3) {
                    try { quarkCollect(r, o.optString("fid"), prefix + name + "/", depth + 1, jar, apiUa); }
                    catch (Exception e) {
                        Item d = new Item();
                        d.name = name; d.displayName = prefix + name + I18n.t("/（目录读取失败）");
                        d.dir = true; d.error = clean(e.getMessage()); d.referer = "https://pan.quark.cn/";
                        r.items.add(d);
                    }
                }
                continue;
            }
            Item it = new Item();
            it.fid = o.optString("fid");
            it.fidToken = o.optString("share_fid_token");
            it.name = name;
            it.displayName = prefix + name;
            it.size = o.optLong("size");
            it.dir = false;
            it.parentFid = pdirFid;
            it.referer = "https://pan.quark.cn/";
            try {
                it.directUrl = quarkGuestLink(r, it, jar, apiUa);
                it.cookie = jar.header();
            } catch (Exception e) {
                it.error = clean(e.getMessage());
            }
            r.items.add(it);
        }
    }

    private static String quarkGuestLink(Result r, Item it, Jar jar, String apiUa) throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", apiUa);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://pan.quark.cn");
        h.put("Referer", "https://pan.quark.cn/");
        h.put("Cookie", jar.header());
        JSONObject b = new JSONObject();
        JSONArray fids = new JSONArray(); fids.put(it.fid);
        JSONArray toks = new JSONArray(); toks.put(it.fidToken);
        b.put("fids", fids);
        b.put("fids_token", toks);
        b.put("pwd_id", r.shareId);
        b.put("stoken", r.stoken);
        b.put("speedup_session", "");
        b.put("token", "");
        Resp resp = request("POST",
                "https://drive-pc.quark.cn/1/clouddrive/file/download?pr=ucpro&fr=pc&sys=win32&ve=3.23.2",
                h, b.toString(), jar);
        jar.absorb(resp);
        if (resp.code == 401 || resp.body == null || resp.body.trim().length() == 0) {
            throw new Exception(I18n.t("夸克该文件需要登录后下载"));
        }
        JSONObject root = json(resp.body);
        int code = root.optInt("code");
        if (code != 0) throw new Exception(apiError(root, I18n.t("夸克取链失败"), code));
        JSONArray data = root.optJSONArray("data");
        if (data == null || data.length() == 0) throw new Exception(I18n.t("夸克没有返回下载地址"));
        JSONObject first = data.optJSONObject(0);
        String u = first == null ? "" : first.optString("download_url");
        if (u.length() == 0) throw new Exception(I18n.t("夸克下载地址为空"));
        return u;
    }

    // ---------------- UC ----------------

    private static Result uc(String url, String pwd) throws Exception {
        Result r = new Result();
        r.platform = I18n.t("UC 网盘");
        r.pwd = pwd == null ? "" : pwd;
        r.shareId = first(url, "drive\\.uc\\.cn/s/([A-Za-z0-9]+)");
        if (r.shareId == null) throw new Exception(I18n.t("没识别到 UC 分享 ID"));
        String passcode = pwd == null ? "" : pwd;
        Jar jar = new Jar();
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA_PC);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://drive.uc.cn");
        h.put("Referer", "https://drive.uc.cn/");

        JSONObject b = new JSONObject();
        b.put("pwd_id", r.shareId);
        b.put("passcode", passcode);
        b.put("share_for_transfer", true);
        Resp tr = request("POST", "https://pc-api.uc.cn/1/clouddrive/share/sharepage/token?pr=UCBrowser&fr=pc",
                h, b.toString(), jar);
        jar.absorb(tr);
        JSONObject troot = json(tr.body);
        if (troot.optInt("code") != 0) throw new Exception(apiError(troot, I18n.t("UC 分享打开失败"), troot.optInt("code")));
        JSONObject td = troot.optJSONObject("data");
        if (td == null) throw new Exception(I18n.t("UC 没有返回分享会话"));
        r.stoken = td.optString("stoken");
        r.title = td.optString("title");
        if (r.stoken.length() == 0) throw new Exception(I18n.t("UC 分享会话为空，可能需要提取码"));

        ucCollect(r, "0", "", 0, jar);
        if (r.items.isEmpty()) r.note = I18n.t("分享目录是空的，或链接已失效");
        return r;
    }

    private static JSONArray ucDetail(Result r, String pdirFid, Jar jar) throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA_PC);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://drive.uc.cn");
        h.put("Referer", "https://drive.uc.cn/");
        h.put("Cookie", jar.header());
        JSONObject db = new JSONObject();
        db.put("pwd_id", r.shareId);
        db.put("passcode", r.pwd == null ? "" : r.pwd);
        db.put("force", 0);
        db.put("page", 1);
        db.put("size", 100);
        db.put("fetch_banner", 1);
        db.put("fetch_share", 1);
        db.put("fetch_total", 1);
        db.put("sort", "file_type:asc,file_name:asc");
        db.put("banner_platform", "other");
        db.put("web_platform", "windows");
        db.put("fetch_error_background", 1);
        if (pdirFid != null && pdirFid.length() > 0 && !"0".equals(pdirFid)) db.put("pdir_fid", pdirFid);
        Resp dr = request("POST",
                "https://pc-api.uc.cn/1/clouddrive/share/sharepage/v2/detail?pr=UCBrowser&fr=pc&ve=2.5.20",
                h, db.toString(), jar);
        jar.absorb(dr);
        JSONObject droot = json(dr.body);
        if (droot.optInt("code") != 0) throw new Exception(apiError(droot, I18n.t("读取 UC 目录失败"), droot.optInt("code")));
        JSONObject dd = droot.optJSONObject("data");
        JSONObject info = dd == null ? null : dd.optJSONObject("detail_info");
        JSONArray list = info == null ? null : info.optJSONArray("list");
        return list == null ? new JSONArray() : list;
    }

    private static void ucCollect(Result r, String pdirFid, String prefix, int depth, Jar jar) throws Exception {
        if (depth > 3 || r.items.size() > 300) return;
        JSONArray list = ucDetail(r, pdirFid, jar);
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            boolean dir = o.optBoolean("dir", false);
            String name = o.optString("file_name");
            if (dir) {
                if (depth < 3) {
                    try { ucCollect(r, o.optString("fid"), prefix + name + "/", depth + 1, jar); }
                    catch (Exception e) {
                        Item d = new Item();
                        d.name = name; d.displayName = prefix + name + I18n.t("/（目录读取失败）");
                        d.dir = true; d.error = clean(e.getMessage()); d.referer = "https://drive.uc.cn/";
                        r.items.add(d);
                    }
                }
                continue;
            }
            Item it = new Item();
            it.fid = o.optString("fid");
            it.fidToken = o.optString("share_fid_token");
            it.name = name;
            it.displayName = prefix + name;
            it.size = o.optLong("size");
            it.dir = false;
            it.parentFid = pdirFid;
            it.referer = "https://drive.uc.cn/";
            try {
                it.directUrl = ucGuestLink(r, it, jar);
                it.cookie = jar.header();
            } catch (Exception e) {
                it.error = clean(e.getMessage());
            }
            r.items.add(it);
        }
    }

    private static String ucGuestLink(Result r, Item it, Jar jar) throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA_PC);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://drive.uc.cn");
        h.put("Referer", "https://drive.uc.cn/");
        h.put("Cookie", jar.header());
        JSONObject b = new JSONObject();
        JSONArray fids = new JSONArray(); fids.put(it.fid);
        b.put("fids", fids);
        b.put("pwd_id", r.shareId);
        b.put("stoken", r.stoken);
        if (it.fidToken != null && it.fidToken.length() > 0) {
            JSONArray toks = new JSONArray(); toks.put(it.fidToken);
            b.put("fids_token", toks);
        }
        Resp resp = request("POST",
                "https://pc-api.uc.cn/1/clouddrive/file/download?entry=ft&fr=pc&pr=UCBrowser",
                h, b.toString(), jar);
        jar.absorb(resp);
        if (resp.code == 401 || resp.body == null || resp.body.trim().length() == 0) {
            throw new Exception(I18n.t("UC 该文件需要登录后下载"));
        }
        JSONObject root = json(resp.body);
        int code = root.optInt("code");
        if (root.optInt("status") != 200 && code != 0) throw new Exception(apiError(root, I18n.t("UC 取链失败"), code));
        JSONArray data = root.optJSONArray("data");
        if (data == null || data.length() == 0) throw new Exception(I18n.t("UC 没有返回下载地址"));
        JSONObject first = data.optJSONObject(0);
        String u = first == null ? "" : first.optString("download_url");
        if (u.length() == 0) throw new Exception(I18n.t("UC 下载地址为空"));
        return u;
    }

    // ---------------- 123 云盘 ----------------

    private static Result pan123(String url, String pwd) throws Exception {
        Result r = new Result();
        r.platform = I18n.t("123 云盘");
        r.pwd = pwd == null ? "" : pwd;
        String key = first(url, "123(?:865|pan)\\.(?:com|cn)/s/([A-Za-z0-9]+-[A-Za-z0-9]+)");
        if (key == null) key = first(url, "share\\.123pan\\.cn/123pan/([A-Za-z0-9-]+)");
        if (key == null) key = first(url, "api/srr\\?sk=([A-Za-z0-9-]+)");
        if (key == null) throw new Exception(I18n.t("没识别到 123 分享 ID"));
        r.shareId = key;
        String passcode = pwd == null ? "" : pwd;
        if (passcode.length() == 0) passcode = queryParam(url, "pwd");
        Jar jar = new Jar();
        pan123Collect(r, key, passcode, "0", jar, 0);
        if (r.items.isEmpty()) r.note = I18n.t("分享目录是空的，或链接已失效");
        return r;
    }

    /** 123 分享目录递归：ParentFileId=0 是根，子目录用自己的 FileId。最多 4 层 / 600 项。 */
    private static void pan123Collect(Result r, String key, String passcode, String parent,
                                      Jar jar, int depth) throws Exception {
        if (depth > 4 || r.items.size() >= 600) return;
        String listUrl = "https://yun.123pan.cn/b/api/share/get?limit=100&next=0"
                + "&orderBy=file_name&orderDirection=asc"
                + "&shareKey=" + enc(key) + "&ParentFileId=" + enc(parent)
                + "&Page=1&SharePwd=" + enc(passcode);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", "Dart/3.12 (dart:io)");
        h.put("Accept", "application/json");
        h.put("Referer", "https://yun.123pan.cn/");
        if (SEED_TOKEN.length() > 0) {
            h.put("Authorization", "Bearer " + SEED_TOKEN);
            h.put("platform", "android");
            h.put("app-version", "132");
        }
        Resp lr = request("GET", listUrl, h, null, jar);
        JSONObject root = json(lr.body);
        if (root.optInt("code") != 0) throw new Exception(apiError(root, I18n.t("123 分享读取失败"), root.optInt("code")));
        JSONObject data = root.optJSONObject("data");
        if (data != null && data.optBoolean("Expired")) throw new Exception(I18n.t("123 分享已失效"));
        JSONArray list = data == null ? null : data.optJSONArray("InfoList");
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            Item it = new Item();
            it.fid = String.valueOf(o.optLong("FileId"));
            it.name = o.optString("FileName");
            it.displayName = it.name;
            it.size = o.optLong("Size");
            it.dir = o.optInt("Type") == 1;
            it.referer = "https://yun.123pan.cn/";
            if (it.dir) {
                r.items.add(it);
                if (depth < 4) {
                    try { pan123Collect(r, key, passcode, it.fid, jar, depth + 1); }
                    catch (Exception e) { it.error = clean(e.getMessage()); }
                }
            } else {
                try {
                    it.directUrl = pan123Link(key, passcode, o, jar);
                    it.cookie = jar.header();
                } catch (Exception e) {
                    it.error = clean(e.getMessage());
                }
                r.items.add(it);
            }
        }
    }

    private static String pan123Link(String shareKey, String pwd, JSONObject o, Jar jar) throws Exception {
        JSONObject b = new JSONObject();
        b.put("ShareKey", shareKey);
        b.put("FileID", o.optLong("FileId"));
        b.put("S3KeyFlag", o.optString("S3KeyFlag"));
        b.put("Size", o.optLong("Size"));
        b.put("Etag", o.optString("Etag"));
        if (pwd != null && pwd.length() > 0) b.put("SharePwd", pwd);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA_PC);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://yun.123pan.cn");
        h.put("Referer", "https://yun.123pan.cn/");
        h.put("platform", "web");
        h.put("app-version", "3");
        if (SEED_TOKEN.length() > 0) {
            h.put("Authorization", "Bearer " + SEED_TOKEN);
            h.put("platform", "android");
            h.put("app-version", "132");
        }
        Resp resp = request("POST", "https://www.123865.com/b/api/share/download/info",
                h, b.toString(), jar);
        jar.absorb(resp);
        JSONObject root = json(resp.body);
        int code = root.optInt("code");
        if (code != 0) {
            String m = root.optString("message");
            if (code == 5112) throw new Exception(I18n.t("该文件需要登录 123 云盘或开通会员才能取链"));
            throw new Exception(m.length() == 0 ? (I18n.t("123 取链失败（") + code + "）") : m);
        }
        JSONObject d = root.optJSONObject("data");
        String u = d == null ? "" : d.optString("DownloadUrl");
        if (u.length() == 0 && d != null) u = d.optString("downloadUrl");
        if (u.length() == 0 && d != null) u = d.optString("DownloadURL");
        if (u.length() == 0) throw new Exception(I18n.t("123 没有返回下载地址"));
        return u;
    }

    // ---------------- 小飞机 ----------------

    private static Result feijipan(String url, String pwd) throws Exception {
        Result r = new Result();
        r.platform = I18n.t("小飞机网盘");
        r.pwd = pwd == null ? "" : pwd;
        String sid = first(url, "feiji(?:pan|x)\\.com/s/([A-Za-z0-9]{4,64})");
        if (sid == null) throw new Exception(I18n.t("没识别到小飞机分享 ID"));
        r.shareId = sid;
        String code = pwd == null ? "" : pwd;
        if (code.length() == 0) code = queryParam(url, "code");
        if (code.length() == 0) code = queryParam(url, "pwd");

        Jar jar = new Jar();
        String uuid = feijipanUuid(jar);
        String userId = feijipanUserId(jar);
        Map<String, String> h = feijipanHeaders(0);

        feijipanCollect(uuid, userId, sid, code, "root", h, jar, r, 0);
        if (r.items.isEmpty()) r.note = I18n.t("小飞机分享没有可下载文件");
        return r;
    }

    private static Map<String, String> feijipanHeaders(int attempt) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", FEIJIPAN_UAS[Math.max(0, attempt) % FEIJIPAN_UAS.length]);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://www.feijipan.com");
        h.put("Referer", "https://www.feijipan.com/");
        h.put("Accept-Language", "zh-CN");
        return h;
    }

    /** 小飞机 403/409 反爬：换 UA + 短退避，共 3 次。 */
    private static Resp feijipanRequest(String method, String url, String body, Jar jar) throws Exception {
        Resp last = null;
        for (int attempt = 0; attempt < FEIJIPAN_UAS.length; attempt++) {
            Resp resp = request(method, url, feijipanHeaders(attempt), body, jar);
            last = resp;
            jar.absorb(resp);
            boolean blocked = resp.code == 403 || resp.code == 409 || resp.code == 429
                    || (resp.body != null && (resp.body.contains("\"code\":403") || resp.body.contains("\"code\":409")));
            if (!blocked) return resp;
            try { Thread.sleep(260L * (attempt + 1)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        return last == null ? new Resp() : last;
    }

    /**
     * 小飞机列表：根目录走 /ws/recommend/list，子目录走 /ws/share/list。
     * 返回结构是 list[].fileList[]，文件夹再递归，最多 3 层。
     */
    private static void feijipanCollect(String uuid, String userId, String sid, String code, String parent,
                                        Map<String, String> h, Jar jar, Result r, int depth) throws Exception {
        if (depth > 3) return;
        boolean root = "root".equals(parent) || parent.length() == 0;
        String path = root ? "/ws/recommend/list" : "/ws/share/list";
        int page = 1;
        int totalPage = 1;
        while (page <= totalPage && page <= 10) {
            Map<String, String> extra = map(
                    "shareId", sid, "code", code == null ? "" : code,
                    "offset", String.valueOf(page), "limit", "60");
            if (root) {
                extra.put("type", "0");
            } else {
                extra.put("folderId", parent.startsWith("d:") ? parent.substring(2) : parent);
            }
            String listUrl = feijipanUrl(path, uuid, "", extra);
            Resp lr = feijipanRequest("POST", listUrl, "{}", jar);
            JSONObject rootJson = json(lr.body);
            if (rootJson.optInt("code") != 200) {
                throw new Exception(apiError(rootJson, I18n.t("小飞机列表读取失败"), rootJson.optInt("code")));
            }
            int status = rootJson.optInt("status", 0);
            if (status == 1 || status == 2) throw new Exception(I18n.t("小飞机分享需要正确的提取码"));
            if (status == -1) throw new Exception(I18n.t("小飞机分享已失效或暂不可用"));
            totalPage = Math.max(1, rootJson.optInt("totalPage", 1));
            JSONArray shares = rootJson.optJSONArray("list");
            if (shares == null) break;
            for (int si = 0; si < shares.length(); si++) {
                JSONObject share = shares.optJSONObject(si);
                if (share == null) continue;
                if (r.title.length() == 0) {
                    String desc = share.optString("shareDesc");
                    if (desc.length() > 0) r.title = desc;
                    JSONObject mp = share.optJSONObject("map");
                    if (r.title.length() == 0 && mp != null) {
                        String who = mp.optString("userName");
                        if (who.length() > 0) r.title = who + I18n.t(" 的小飞机分享");
                    }
                }
                JSONArray files = share.optJSONArray("fileList");
                if (files == null) {
                    files = new JSONArray();
                    files.put(share);
                }
                for (int i = 0; i < files.length(); i++) {
                    JSONObject o = files.optJSONObject(i);
                    if (o == null) continue;
                    int type = o.optInt("fileType", 1);
                    boolean dir = type == 2;
                    String fid = o.optString(dir ? "folderId" : "fileId");
                    String name = o.optString(dir ? "folderName" : "fileName");
                    if (fid.length() == 0 || name.length() == 0) continue;
                    Item it = new Item();
                    it.fid = fid;
                    it.name = name;
                    it.displayName = name;
                    it.dir = dir;
                    String sz = o.optString("fileSize");
                    try { it.size = (long) (Double.parseDouble(sz) * 1024); } catch (Throwable ignored) {}
                    it.referer = "https://www.feijipan.com/";
                    if (dir) {
                        r.items.add(it);
                        feijipanCollect(uuid, userId, sid, code, "d:" + fid, h, jar, r, depth + 1);
                    } else {
                        try {
                            it.directUrl = feijipanLink(uuid, userId, sid, code, fid, jar);
                            it.cookie = jar.header();
                        } catch (Exception e) {
                            it.error = clean(e.getMessage());
                        }
                        r.items.add(it);
                    }
                }
            }
            page++;
        }
    }

    private static String feijipanUuid(Jar jar) throws Exception {
        String url = feijipanUrl("/ws/getUuid", "", "", null);
        Resp resp = feijipanRequest("GET", url, null, jar);
        JSONObject root = json(resp.body);
        String uuid = root.optString("uuid");
        if (uuid.length() < 8 || !uuid.matches("[A-Za-z0-9_-]{8,128}")) {
            throw new Exception(I18n.t("小飞机未返回有效设备标识"));
        }
        return uuid;
    }

    private static String feijipanUserId(Jar jar) {
        String token = SEED_TOKEN == null ? "" : SEED_TOKEN.trim();
        if (token.length() > 0) {
            try {
                JSONObject o = new JSONObject(token);
                for (String k : new String[]{"userId", "user_id", "uid", "id"}) {
                    String v = o.optString(k);
                    if (v.length() > 0 && !"null".equals(v)) return v;
                }
            } catch (Throwable ignored) {}
            if (token.matches("[A-Za-z0-9_-]{1,64}")) return token;
        }
        String cookie = jar == null ? "" : jar.header();
        for (String k : new String[]{"userId", "user_id", "uid", "userid"}) {
            String v = cookieValue(cookie, k);
            if (v.length() > 0 && !"null".equals(v)) return v;
        }
        return "null";
    }

    private static String feijipanLink(String uuid, String userId, String shareId, String code,
                                       String fileId, Jar jar) throws Exception {
        String fid = fileId.startsWith("f:") ? fileId.substring(2) : fileId;
        long now = System.currentTimeMillis();
        String downloadId = feijipanSign(fid + "|" + (userId == null || userId.length() == 0 ? "null" : userId));
        String auth = feijipanSign(fid + "|" + now);
        String url = feijipanUrl("/ws/file/download", uuid, "", map(
                "shareId", shareId,
                "code", code == null ? "" : code,
                "enable", "1",
                "downloadId", downloadId,
                "auth", auth,
                "timestamp", feijipanSign(String.valueOf(now))));
        Resp resp = feijipanRequest("GET", url, null, jar);
        JSONObject root = json(resp.body);
        if (root.optInt("code") != 200) throw new Exception(apiError(root, I18n.t("小飞机取链失败"), root.optInt("code")));
        String enc = root.optString("downloadUrl");
        if (enc.length() == 0) enc = root.optString("url");
        if (enc.length() == 0) throw new Exception(I18n.t("小飞机没有返回下载地址"));
        if (enc.startsWith("http://") || enc.startsWith("https://")) return enc;
        return feijipanDecrypt(enc);
    }

    private static String feijipanUrl(String path, String uuid, String token, Map<String, String> extra) {
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder("https://api.feijipan.com").append(path).append('?');
        Map<String, String> p = new LinkedHashMap<>();
        p.put("uuid", uuid == null ? "" : uuid);
        p.put("devType", "6");
        p.put("devCode", uuid == null ? "" : uuid);
        p.put("devModel", "chrome");
        p.put("devVersion", "131");
        p.put("appVersion", "");
        p.put("timestamp", feijipanSign(String.valueOf(now)));
        p.put("extra", "2");
        if (token != null && token.length() > 0) p.put("appToken", token);
        if (extra != null) p.putAll(extra);
        boolean first = true;
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(e.getKey()).append('=').append(enc(e.getValue()).replace("%3A", ":"));
        }
        return sb.toString();
    }

    private static String feijipanSign(String value) {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/PKCS5Padding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec("dingHao-disk-app".getBytes(StandardCharsets.UTF_8), "AES"));
            return hex(c.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable t) {
            return value;
        }
    }

    private static String feijipanDecrypt(String value) throws Exception {
        int n = value.length();
        byte[] data = new byte[n / 2];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        Cipher c = Cipher.getInstance("AES/ECB/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec("dingHao-disk-app".getBytes(StandardCharsets.UTF_8), "AES"));
        String u = new String(c.doFinal(data), StandardCharsets.UTF_8);
        if (!u.startsWith("http")) throw new Exception(I18n.t("小飞机下载地址无效"));
        return u;
    }

    // ---------------- 城通 ----------------

    private static Result ctfile(String url, String pwd) throws Exception {
        Result r = new Result();
        r.platform = I18n.t("城通网盘");
        r.pwd = pwd == null ? "" : pwd;
        String lower = url == null ? "" : url.toLowerCase(Locale.US);
        if (lower.contains("/d/")) throw new Exception(I18n.t("城通目录分享（/d/）暂不支持，请改用 /f/ 单文件分享链接"));
        String id = first(url, "(?:ctfile\\.(?:com|net|cc|cn)|545c\\.com)/(?:f|file)/([A-Za-z0-9]+(?:[-_][A-Za-z0-9]+)*)");
        if (id == null) throw new Exception(I18n.t("没识别到城通分享 ID（仅支持 /f/ 单文件）"));
        r.shareId = id;
        String code = pwd == null ? "" : pwd;
        if (code.length() == 0) code = queryParam(url, "p");
        if (code.length() == 0) code = queryParam(url, "pwd");
        Jar jar = new Jar();
        String api = "https://webapi.ctfile.com/getfile.php?path=f&f=" + enc(id)
                + "&passcode=" + enc(code) + "&url=" + enc(url);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36");
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Referer", "https://www.ctfile.com/");
        Resp resp = request("GET", api, h, null, jar);
        jar.absorb(resp);
        JSONObject root = json(resp.body);
        int codei = root.optInt("code", -1);
        JSONObject f = root.optJSONObject("file");
        if (f != null && f.optString("error_type").startsWith("captcha_")) {
            throw new Exception(I18n.t("城通要求网页安全验证，暂时无法在应用内直解"));
        }
        if (codei != 200 && codei != 0) throw new Exception(apiError(root, I18n.t("城通读取失败"), codei));
        if (f == null) throw new Exception(I18n.t("城通响应不完整"));
        Item it = new Item();
        it.fid = f.optString("file_id");
        it.name = f.optString("file_name");
        it.displayName = it.name;
        it.size = f.optLong("file_size_bytes", f.optLong("file_size", f.optLong("size")));
        it.referer = "https://www.ctfile.com/";
        String u = f.optString("download_url");
        if (u.length() == 0) u = f.optString("downurl");
        if (u.length() == 0) u = f.optString("url");
        if (u.length() > 0 && !u.startsWith("http")) u = "https:" + u;
        if (u.length() == 0) {
            it.error = I18n.t("城通没有直接返回下载地址，请在应用内页面下载");
        } else {
            it.directUrl = u;
            it.cookie = jar.header();
        }
        r.items.add(it);
        r.title = it.name;
        return r;
    }

    // ---------------- GitHub ----------------

    private static Result github(String url) throws Exception {
        Result r = new Result();
        r.platform = "GitHub";
        String clean = url.split("#")[0];
        String u = clean.replace(" ", "");
        if (u.contains("raw.githubusercontent.com")) {
            Item it = new Item();
            it.name = lastPath(u);
            it.displayName = it.name;
            it.directUrl = u;
            it.referer = "https://github.com/";
            r.items.add(it);
            return r;
        }
        if (u.contains("github.com") && u.contains("/blob/")) {
            String raw = u.replace("https://github.com/", "https://raw.githubusercontent.com/")
                    .replace("http://github.com/", "https://raw.githubusercontent.com/");
            int blob = raw.indexOf("/blob/");
            if (blob > 0) raw = raw.substring(0, blob) + "/" + raw.substring(blob + 6);
            Item it = new Item();
            it.name = lastPath(raw);
            it.displayName = it.name;
            it.directUrl = raw;
            it.referer = "https://github.com/";
            r.items.add(it);
            return r;
        }
        if (u.contains("github.com") && u.contains("/releases/download/")) {
            Item it = new Item();
            it.name = lastPath(u);
            it.displayName = it.name;
            it.directUrl = u;
            it.referer = "https://github.com/";
            r.items.add(it);
            return r;
        }
        String owner = first(u, "github\\.com/([^/]+)/([^/?#]+)");
        String repo = second(u, "github\\.com/([^/]+)/([^/?#]+)");
        if (owner == null || repo == null) throw new Exception(I18n.t("没识别到 GitHub 仓库"));
        repo = repo.replace(".git", "");
        String api = "https://api.github.com/repos/" + owner + "/" + repo;
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA_PC);
        h.put("Accept", "application/vnd.github+json");
        String branch = "main";
        String fullName = owner + "/" + repo;
        String htmlUrl = "https://github.com/" + owner + "/" + repo;
        boolean ok = false;
        Resp resp = request("GET", api, h, null, null);
        if (resp.code == 200) {
            JSONObject root = json(resp.body);
            fullName = root.optString("full_name", fullName);
            branch = root.optString("default_branch", "main");
            htmlUrl = root.optString("html_url", htmlUrl);
            ok = true;
        } else {
            // 未登录 API 容易触发限流，改读仓库页面的 defaultBranch
            Map<String, String> ph = new LinkedHashMap<>();
            ph.put("User-Agent", UA_PC);
            ph.put("Accept", "text/html,application/xhtml+xml");
            Resp pageResp = request("GET", htmlUrl, ph, null, null);
            if (pageResp.code == 200 && pageResp.body != null) {
                java.util.regex.Matcher bm = java.util.regex.Pattern
                        .compile("defaultBranch\\\":\\\"([^\\\"]+)\\\"")
                        .matcher(pageResp.body);
                if (bm.find()) { branch = bm.group(1); ok = true; }
            }
            if (!ok) throw new Exception(I18n.t("GitHub 仓库读取失败（HTTP ") + resp.code + "）");
        }
        r.title = fullName;
        Item it = new Item();
        it.name = repo + "-" + branch + ".zip";
        it.displayName = I18n.t("仓库源码 ") + branch;
        it.directUrl = "https://github.com/" + owner + "/" + repo + "/archive/refs/heads/" + branch + ".zip";
        it.referer = "https://github.com/";
        r.items.add(it);
        Item page = new Item();
        page.name = I18n.t("打开仓库页面");
        page.displayName = I18n.t("打开仓库页面");
        page.directUrl = htmlUrl;
        page.referer = "https://github.com/";
        r.items.add(page);
        r.note = I18n.t("默认分支：") + branch;
        return r;
    }

    // ---------------- HTTP / JSON ----------------

    private static Resp request(String method, String url, Map<String, String> headers, String body, Jar jar)
            throws Exception {
        Resp last = new Resp();
        String current = url;
        for (int redirect = 0; redirect < 6; redirect++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getValue() != null && e.getValue().length() > 0) conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if (jar != null && jar.header().length() > 0 && (headers == null || !headers.containsKey("Cookie"))) {
                conn.setRequestProperty("Cookie", jar.header());
            }
            if (body != null && ("POST".equals(method) || "PUT".equals(method))) {
                conn.setDoOutput(true);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int code = conn.getResponseCode();
            last.code = code;
            last.location = conn.getHeaderField("Location");
            last.body = read(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
                if (e.getKey() == null || !"Set-Cookie".equalsIgnoreCase(e.getKey())) continue;
                for (String c : e.getValue()) {
                    int semi = c.indexOf(';');
                    String pair = semi >= 0 ? c.substring(0, semi) : c;
                    int eq = pair.indexOf('=');
                    if (eq > 0) last.cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
            conn.disconnect();
            if (code >= 300 && code < 400 && last.location != null && last.location.length() > 0) {
                current = new URL(new URL(current), last.location).toString();
                if (code == 303) method = "GET";
                continue;
            }
            return last;
        }
        return last;
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        try { in.close(); } catch (Throwable ignored) {}
        return out.toString("UTF-8");
    }

    private static JSONObject json(String s) throws Exception {
        if (s == null || s.trim().length() == 0) throw new Exception(I18n.t("服务器返回空响应"));
        return new JSONObject(s);
    }

    private static String apiError(JSONObject root, String prefix, int code) {
        String m = root == null ? "" : root.optString("message");
        if (m == null) m = "";
        if (m.length() == 0 && root != null) m = root.optString("msg");
        if (m == null) m = "";
        if (m.length() == 0) m = prefix + (code != 0 ? ("（" + code + "）") : "");
        return m;
    }

    private static String clean(String s) {
        if (s == null || s.length() == 0) return I18n.t("解析失败，请改用应用内页面");
        return s.replace("\n", " ").trim();
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Throwable t) { return s == null ? "" : s; }
    }

    private static String first(String s, String regex) {
        if (s == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static String second(String s, String regex) {
        if (s == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
        return m.find() ? m.group(2) : null;
    }

    private static String queryParam(String url, String key) {
        if (url == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[?&]" + java.util.regex.Pattern.quote(key) + "=([^&#]+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(url);
        return m.find() ? m.group(1) : "";
    }

    private static String cookieValue(String cookie, String key) {
        if (cookie == null || key == null) return "";
        for (String part : cookie.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).trim().equalsIgnoreCase(key)) {
                return part.substring(eq + 1).trim();
            }
        }
        return "";
    }

    private static String lastPath(String u) {
        try {
            String p = u.split("\\?")[0];
            int i = p.lastIndexOf('/');
            return i >= 0 ? p.substring(i + 1) : p;
        } catch (Throwable t) { return I18n.t("文件"); }
    }

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
        return sb.toString();
    }

    public static String formatSize(long n) {
        if (n <= 0) return "";
        if (n < 1024) return n + " B";
        if (n < 1024L * 1024) return String.format(Locale.US, "%.1f KB", n / 1024.0);
        if (n < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", n / 1024.0 / 1024);
        return String.format(Locale.US, "%.2f GB", n / 1024.0 / 1024 / 1024);
    }

    // 避免未使用告警
    static String sha256(String s) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            return hex(d.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable t) { return ""; }
    }
}
