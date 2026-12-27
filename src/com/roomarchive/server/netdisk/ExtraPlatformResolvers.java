package com.roomarchive.server.netdisk;

import com.roomarchive.server.I18n;
import com.roomarchive.server.NetDiskResolver;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 第 3 步新增平台：百度 / 115 / 迅雷 / 光鸭 / 139。
 *
 * 这里只做分享解析和取链，不接管账号密码。账号会话由 AccountStore 注入。
 * 平台接口可能随网页改版变化，失败时 UI 会回退到浏览器。
 */
public final class ExtraPlatformResolvers {
    private ExtraPlatformResolvers() {}

    private static final String UA_PC = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String UA_MOBILE = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    public static NetDiskResolver.Result resolve(String platform, String url, String pwd,
                                         String seedCookie, String seedToken) throws Exception {
        if ("baidu".equals(platform)) return baidu(url, pwd, seedCookie);
        if ("pan115".equals(platform)) return pan115(url, pwd, seedCookie);
        if ("xunlei".equals(platform)) return xunlei(url, pwd, seedCookie, seedToken);
        if ("guangya".equals(platform)) return guangya(url, pwd, seedCookie, seedToken);
        if ("c139".equals(platform)) return c139(url, pwd, seedCookie, seedToken);
        NetDiskResolver.Result r = new NetDiskResolver.Result();
        r.error = I18n.t("暂不支持这个平台");
        return r;
    }

    // ---------------- 百度 ----------------

    private static NetDiskResolver.Result baidu(String url, String pwd, String cookie) throws Exception {
        NetDiskResolver.Result r = new NetDiskResolver.Result();
        r.platform = I18n.t("百度网盘");
        String shareId = first(url, "pan\\.baidu\\.com/s/([A-Za-z0-9_-]+)");
        if (shareId == null) throw new Exception(I18n.t("没识别到百度分享 ID"));
        String surl = shareId.startsWith("1") && shareId.length() > 5 ? shareId.substring(1) : shareId;
        Session s = new Session(cookie);
        s.headers.put("User-Agent", UA_PC);
        s.headers.put("Referer", "https://pan.baidu.com/");

        String pageUrl = "https://pan.baidu.com/s/" + shareId;
        if (pwd != null && pwd.length() > 0) pageUrl += "?pwd=" + enc(pwd);
        Resp page = s.get(pageUrl);
        String html = page.body == null ? "" : page.body;
        JSONObject yun = jsonAfter(html, "yunData");
        if (yun == null) yun = jsonAfter(html, "locals.mset");
        String sid = yun == null ? "" : pick(yun, "shareid", "share_id");
        String uk = yun == null ? "" : pick(yun, "share_uk", "uk");
        String bdstoken = yun == null ? "" : pick(yun, "bdstoken", "bdstoken");
        if (sid.length() == 0 || uk.length() == 0) {
            if (html.contains("请输入提取码") || html.contains("提取码")) {
                throw new Exception(I18n.t("百度分享需要提取码，或提取码不正确"));
            }
            if (html.contains("验证") || html.contains("安全验证")) throw new Exception(I18n.t("百度触发安全验证，请先登录账号"));
            throw new Exception(I18n.t("百度页面没有返回分享数据，可能需要登录或链接已失效"));
        }
        r.shareId = sid;
        r.stoken = bdstoken;
        baiduCollect(r, s, uk, sid, bdstoken, "/", 0);
        if (r.items.isEmpty()) throw new Exception(I18n.t("百度目录为空"));
        r.note = I18n.t("百度直链取自网页端接口，下载时请保持账号会话有效。");
        return r;
    }

    /** 百度分享目录递归：dir 是网页端路径，最多 4 层 / 500 项。 */
    private static void baiduCollect(NetDiskResolver.Result r, Session s, String uk, String sid,
                                     String bdstoken, String dir, int depth) throws Exception {
        if (depth > 4 || r.items.size() >= 500) return;
        String api = "https://pan.baidu.com/share/list?uk=" + enc(uk) + "&shareid=" + enc(sid)
                + "&order=other&desc=1&showempty=0&web=1&page=1&num=100&dir=" + enc(dir)
                + "&t=" + System.currentTimeMillis() + "&channel=chunlei&app_id=250528"
                + (bdstoken.length() > 0 ? "&bdstoken=" + enc(bdstoken) : "");
        Resp lr = s.get(api);
        JSONObject lo = json(lr.body);
        if (lo == null) throw new Exception(I18n.t("百度目录接口没有返回 JSON"));
        if (lo.optInt("errno", 0) != 0) throw new Exception(I18n.t("百度目录读取失败：errno ") + lo.optInt("errno"));
        JSONArray list = lo.optJSONArray("list");
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            NetDiskResolver.Item it = new NetDiskResolver.Item();
            it.name = pick(o, "server_filename", "filename", "name");
            it.displayName = it.name;
            it.fid = pick(o, "fs_id", "fsid");
            it.size = o.optLong("size", 0);
            it.dir = o.optInt("isdir", 0) == 1 || "1".equals(o.optString("isdir"));
            it.referer = "https://pan.baidu.com/";
            it.cookie = s.cookieHeader();
            if (it.dir) {
                r.items.add(it);
                if (depth < 4) {
                    String child = "/".equals(dir) ? "/" + it.name : dir + "/" + it.name;
                    try { baiduCollect(r, s, uk, sid, bdstoken, child, depth + 1); }
                    catch (Exception e) { it.error = shortMsg(e); }
                }
            } else {
                if (it.fid.length() > 0) {
                    try {
                        String d = baiduDlink(s, it.fid, bdstoken);
                        if (d.length() > 0) it.directUrl = d;
                    } catch (Throwable t) {
                        it.error = shortMsg(t);
                    }
                }
                r.items.add(it);
            }
        }
    }

    private static String baiduDlink(Session s, String fsid, String bdstoken) throws Exception {
        String api = "https://pan.baidu.com/api/filemetas?target=%5B%22dlink%22%5D&dlink=1&fsids=%5B"
                + enc(fsid) + "%5D&channel=chunlei&web=1&app_id=250528"
                + (bdstoken.length() > 0 ? "&bdstoken=" + enc(bdstoken) : "");
        Resp rr = s.get(api);
        JSONObject o = json(rr.body);
        if (o == null) return "";
        JSONArray info = o.optJSONArray("info");
        if (info == null || info.length() == 0) return "";
        JSONObject f = info.optJSONObject(0);
        if (f == null) return "";
        String d = pick(f, "dlink", "downloadlink");
        if (d.startsWith("/")) d = "https://pan.baidu.com" + d;
        return d;
    }

    // ---------------- 115 ----------------

    private static NetDiskResolver.Result pan115(String url, String pwd, String cookie) throws Exception {
        NetDiskResolver.Result r = new NetDiskResolver.Result();
        r.platform = I18n.t("115 网盘");
        String code = first(url, "(?:115(?:cdn)?\\.com|anxia\\.com)/s/([A-Za-z0-9_-]+)");
        String linkPwd = "";
        if (code == null) {
            try {
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(?:115(?:cdn)?\\.com|anxia\\.com)/(sw[A-Za-z0-9]{8,})-([A-Za-z0-9]{4,8})",
                                java.util.regex.Pattern.CASE_INSENSITIVE)
                        .matcher(url == null ? "" : url);
                if (m.find()) {
                    code = m.group(1);
                    linkPwd = m.group(2);
                }
            } catch (Throwable ignored) {}
        }
        if (code == null) throw new Exception(I18n.t("没识别到 115 分享码"));
        if (pwd == null || pwd.length() == 0) pwd = linkPwd;
        r.shareId = code;
        r.pwd = pwd == null ? "" : pwd;
        Session s = new Session(cookie);
        s.headers.put("User-Agent", UA_PC);
        s.headers.put("Referer", "https://115cdn.com/s/" + code + (pwd == null || pwd.length() == 0 ? "" : "?password=" + enc(pwd)));
        s.headers.put("X-Requested-With", "XMLHttpRequest");
        String[] userId = {""};
        pan115Collect(r, s, code, pwd, userId, "0", 0);
        if (r.items.isEmpty()) throw new Exception(I18n.t("115 目录为空"));
        r.note = I18n.t("115 下载接口需要账号 Cookie；未登录时只能取公开小文件。");
        return r;
    }

    /** 115 分享目录递归：cid=0 根目录，子目录用 cid；最多 4 层 / 500 项。 */
    private static void pan115Collect(NetDiskResolver.Result r, Session s, String code, String pwd,
                                      String[] userId, String cid, int depth) throws Exception {
        if (depth > 4 || r.items.size() >= 500) return;
        String api = "https://webapi.115.com/share/snap?share_code=" + enc(code)
                + "&offset=0&limit=100&receive_code=" + enc(pwd == null ? "" : pwd)
                + (cid == null || cid.isEmpty() ? "" : "&cid=" + enc(cid));
        Resp rr = s.get(api);
        JSONObject o = json(rr.body);
        if (o == null) throw new Exception(I18n.t("115 目录接口没有返回 JSON"));
        if (o.optInt("errno", 0) != 0) {
            String msg = pick(o, "error", "message");
            if (msg.length() == 0) msg = "errno " + o.optInt("errno");
            throw new Exception(I18n.t("115 目录读取失败：") + msg);
        }
        JSONObject data = o.optJSONObject("data");
        if (data == null) throw new Exception(I18n.t("115 分享数据为空"));
        if (r.title.length() == 0) r.title = pick(data, "share_title", "title", "name");
        if (userId[0].length() == 0) userId[0] = pick(data, "user_id", "userId");
        JSONArray list = data.optJSONArray("list");
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.optJSONObject(i);
            if (f == null) continue;
            NetDiskResolver.Item it = new NetDiskResolver.Item();
            it.name = pick(f, "n", "name", "file_name");
            it.displayName = it.name;
            int fc = f.optInt("fc", f.optString("fid").length() > 0 ? 1 : 0);
            it.dir = fc == 0;
            it.fid = it.dir ? pick(f, "cid", "category_id", "fid") : pick(f, "fid", "file_id");
            it.size = f.optLong("s", f.optLong("size", 0));
            it.referer = "https://115.com/";
            it.cookie = s.cookieHeader();
            if (it.dir) {
                if (!hasFid(r, it.fid)) {
                    r.items.add(it);
                    if (depth < 4) {
                        try { pan115Collect(r, s, code, pwd, userId, it.fid, depth + 1); }
                        catch (Exception e) { it.error = shortMsg(e); }
                    }
                }
            } else {
                if (!hasFid(r, it.fid)) {
                    if (it.fid.length() > 0) {
                        try {
                            String d = pan115Dlink(s, code, pwd == null ? "" : pwd, userId[0], it.fid);
                            if (d.length() > 0) it.directUrl = d;
                        } catch (Throwable t) {
                            it.error = shortMsg(t);
                        }
                    }
                    r.items.add(it);
                }
            }
        }
    }

    private static boolean hasFid(NetDiskResolver.Result r, String fid) {
        if (fid == null || fid.isEmpty()) return false;
        for (NetDiskResolver.Item x : r.items) if (fid.equals(x.fid)) return true;
        return false;
    }

    private static String pan115Dlink(Session s, String code, String pwd, String userId, String fileId) throws Exception {
        String api = "https://webapi.115.com/share/download";
        String form = "share_code=" + enc(code) + "&receive_code=" + enc(pwd)
                + "&file_id=" + enc(fileId) + "&user_id=" + enc(userId);
        s.headers.put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        Resp rr = s.post(api, form);
        JSONObject o = json(rr.body);
        if (o == null) return "";
        if (o.optInt("errno", 0) != 0) throw new Exception(I18n.t("115 取链失败：") + pick(o, "error", "message"));
        JSONObject data = o.optJSONObject("data");
        if (data == null) return "";
        String d = findUrl(data);
        return d;
    }

    // ---------------- 迅雷 ----------------

    private static NetDiskResolver.Result xunlei(String url, String pwd, String cookie, String token) throws Exception {
        NetDiskResolver.Result r = new NetDiskResolver.Result();
        r.platform = I18n.t("迅雷云盘");
        String sid = first(url, "pan\\.xunlei\\.com/s/([A-Za-z0-9_-]+)");
        if (sid == null) throw new Exception(I18n.t("没识别到迅雷分享 ID"));
        r.shareId = sid;
        if (token == null || token.length() == 0) {
            r.needsLogin = true;
            r.note = I18n.t("迅雷需要先在网盘账号中心登录，保存 access token 后再解析。");
            r.error = I18n.t("未登录迅雷账号");
            return r;
        }
        Session s = new Session(cookie);
        s.headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        s.headers.put("X-Device-Id", randomHex(32));
        s.headers.put("X-Client-Version", "8.31.0.9726");
        s.headers.put("Authorization", "Bearer " + token);
        s.headers.put("Origin", "https://pan.xunlei.com");
        s.headers.put("Referer", "https://pan.xunlei.com/");
        xunleiCollect(r, s, sid, pwd, "", 0);
        if (r.items.isEmpty()) throw new Exception(I18n.t("迅雷目录为空"));
        return r;
    }

    /** 迅雷分享目录递归：parent_id 为空是根；最多 4 层 / 500 项。 */
    private static void xunleiCollect(NetDiskResolver.Result r, Session s, String sid, String pwd,
                                      String parentId, int depth) throws Exception {
        if (depth > 4 || r.items.size() >= 500) return;
        String api = "https://api-pan.xunlei.com/drive/v1/share?share_id=" + enc(sid)
                + "&pass_code=" + enc(pwd == null ? "" : pwd)
                + (parentId == null || parentId.isEmpty() ? "" : "&parent_id=" + enc(parentId))
                + "&limit=100&thumbnail_size=SIZE_SMALL";
        Resp rr = s.get(api);
        JSONObject o = json(rr.body);
        if (o == null) throw new Exception(I18n.t("迅雷目录接口没有返回 JSON"));
        if (rr.code == 401 || rr.code == 403 || o.optInt("error_code", 0) > 0) {
            r.needsLogin = true;
            throw new Exception(I18n.t("迅雷登录态失效：") + pick(o, "error_description", "message", "error"));
        }
        if (r.title.length() == 0) r.title = pick(o, "title", "share_name");
        JSONArray list = o.optJSONArray("file_list");
        if (list == null) {
            JSONObject share = o.optJSONObject("share");
            if (share != null) list = share.optJSONArray("file_list");
        }
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.optJSONObject(i);
            if (f == null) continue;
            NetDiskResolver.Item it = new NetDiskResolver.Item();
            it.name = pick(f, "name", "file_name");
            it.displayName = it.name;
            it.fid = pick(f, "id", "file_id");
            it.size = f.optLong("size", 0);
            it.dir = "drive#folder".equals(f.optString("kind")) || f.optBoolean("is_dir", false);
            it.referer = "https://pan.xunlei.com/";
            it.cookie = s.cookieHeader();
            if (it.dir) {
                if (!hasFid(r, it.fid)) {
                    r.items.add(it);
                    if (depth < 4) {
                        try { xunleiCollect(r, s, sid, pwd, it.fid, depth + 1); }
                        catch (Exception e) { it.error = shortMsg(e); }
                    }
                }
            } else {
                if (!hasFid(r, it.fid)) {
                    if (it.fid.length() > 0) {
                        try {
                            String d = xunleiDlink(s, it.fid);
                            if (d.length() > 0) it.directUrl = d;
                        } catch (Throwable t) {
                            it.error = shortMsg(t);
                        }
                    }
                    r.items.add(it);
                }
            }
        }
    }

    private static String xunleiDlink(Session s, String fileId) throws Exception {
        String api = "https://api-pan.xunlei.com/drive/v1/files/" + enc(fileId)
                + "?_magic=2021&usage=PLAY&thumbnail_size=SIZE_LARGE&with=hdr10&with=subtitle_files&with=task";
        Resp rr = s.get(api);
        JSONObject o = json(rr.body);
        if (o == null) return "";
        String d = pick(o, "web_content_link");
        if (d.length() == 0) {
            JSONObject links = o.optJSONObject("links");
            if (links != null) {
                JSONObject oct = links.optJSONObject("application/octet-stream");
                if (oct != null) d = pick(oct, "url", "link");
            }
        }
        return d;
    }

    // ---------------- 光鸭 ----------------

    private static NetDiskResolver.Result guangya(String url, String pwd, String cookie, String token) throws Exception {
        NetDiskResolver.Result r = new NetDiskResolver.Result();
        r.platform = I18n.t("光鸭云盘");
        String sid = first(url, "guangyapan\\.com/s/([A-Za-z0-9_-]+)");
        if (sid == null) throw new Exception(I18n.t("没识别到光鸭分享 ID"));
        r.shareId = sid;
        Session s = new Session(cookie);
        s.headers.put("User-Agent", UA_PC);
        s.headers.put("Origin", "https://www.guangyapan.com");
        s.headers.put("Referer", "https://www.guangyapan.com/");
        s.headers.put("dt", "4");
        s.headers.put("did", randomHex(32));
        if (token != null && token.length() > 0) s.headers.put("Authorization", "Bearer " + token);

        JSONObject sumReq = new JSONObject().put("shareId", sid);
        Resp sr = s.postJson("https://api.guangyapan.com/userres/v1/get_share_summary", sumReq.toString());
        JSONObject so = json(sr.body);
        if (so != null) {
            JSONObject sd = so.optJSONObject("data");
            if (sd != null) r.title = pick(sd, "title", "shareName", "name");
        }

        JSONObject tkReq = new JSONObject().put("shareId", sid).put("code", pwd == null ? "" : pwd);
        Resp tr = s.postJson("https://api.guangyapan.com/userres/v1/get_share_access_token", tkReq.toString());
        JSONObject to = json(tr.body);
        if (to == null) throw new Exception(I18n.t("光鸭访问令牌接口没有返回 JSON"));
        JSONObject td = to.optJSONObject("data");
        String access = td == null ? "" : pick(td, "accessToken", "access_token", "token");
        if (access.length() == 0) throw new Exception(I18n.t("光鸭分享链接无效或提取码不正确"));

        JSONObject listReq = new JSONObject()
                .put("shareId", sid)
                .put("accessToken", access)
                .put("parentId", "")
                .put("cursor", "")
                .put("limit", 100);
        Resp lr = s.postJson("https://api.guangyapan.com/userres/v1/get_share_page_files_list", listReq.toString());
        JSONObject lo = json(lr.body);
        if (lo == null) throw new Exception(I18n.t("光鸭目录接口没有返回 JSON"));
        JSONObject ld = lo.optJSONObject("data");
        if (ld == null) ld = lo;
        JSONArray list = firstArray(ld, "list", "items", "files", "records", "content");
        if (list == null) throw new Exception(I18n.t("光鸭目录为空"));
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.optJSONObject(i);
            if (f == null) continue;
            NetDiskResolver.Item it = new NetDiskResolver.Item();
            it.name = pick(f, "fileName", "file_name", "name", "fname");
            it.displayName = it.name;
            it.fid = pick(f, "fileId", "file_id", "fid", "id");
            it.size = f.optLong("fileSize", f.optLong("file_size", f.optLong("size", 0)));
            it.dir = f.optBoolean("isDir", f.optBoolean("is_dir", f.optInt("fileType", 0) == 2
                    || f.optInt("type", 0) == 2));
            it.referer = "https://www.guangyapan.com/";
            if (!it.dir && it.fid.length() > 0) {
                try {
                    JSONObject dlReq = new JSONObject().put("fileId", it.fid).put("accessToken", access);
                    Resp dr = s.postJson("https://api.guangyapan.com/userres/v1/get_share_download_url", dlReq.toString());
                    JSONObject dobj = json(dr.body);
                    JSONObject dd = dobj == null ? null : dobj.optJSONObject("data");
                    if (dd != null) it.directUrl = findUrl(dd);
                } catch (Throwable t) {
                    it.error = shortMsg(t);
                }
            }
            r.items.add(it);
        }
        if (r.items.isEmpty()) throw new Exception(I18n.t("光鸭目录为空"));
        return r;
    }

    // ---------------- 139 ----------------

    private static final String C139_KEY = "PVGDwmcvfs1uV3d1";
    private static final String C139_LIST = "https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/getOutLinkInfoV6";
    private static final String C139_DL = "https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/dlFromOutLinkV3";

    private static NetDiskResolver.Result c139(String url, String pwd, String cookie, String token) throws Exception {
        NetDiskResolver.Result r = new NetDiskResolver.Result();
        r.platform = I18n.t("139 云盘");
        String linkId = first(url, "w/i/([A-Za-z0-9]+)");
        if (linkId == null) linkId = first(url, "shareweb[^#]*#?/w/i/([A-Za-z0-9]+)");
        if (linkId == null) throw new Exception(I18n.t("没识别到 139 分享 ID"));
        r.shareId = linkId;
        Session s = new Session(cookie);
        s.headers.put("User-Agent", UA_MOBILE);
        s.headers.put("Origin", "https://yun.139.com");
        s.headers.put("Referer", "https://yun.139.com/");
        s.headers.put("hcy-cool-flag", "1");
        s.headers.put("x-deviceinfo", "||3|12.27.0|||||chrome 131.0.0.0|360X444|zh-cn|||");
        s.headers.put("x-huawei-channelsrc", "10245500");
        s.headers.put("x-mm-source", "0002");

        JSONObject req = new JSONObject();
        JSONObject inner = new JSONObject()
                .put("account", "")
                .put("linkID", linkId)
                .put("passwd", pwd == null ? "" : pwd)
                .put("caSrt", 1).put("coSrt", 1).put("srtDr", 0)
                .put("bNum", 1).put("pCaID", "root").put("eNum", 100);
        req.put("getOutLinkInfoReq", inner);
        String plain = req.toString();
        Resp lr = s.postRaw(C139_LIST, c139Encrypt(plain), "application/json;charset=UTF-8");
        JSONObject lo = c139Json(lr.body);
        if (lo == null) throw new Exception(I18n.t("139 目录接口没有返回 JSON"));
        JSONObject ld = lo.optJSONObject("data");
        if (ld == null) ld = lo;
        JSONArray dirs = ld.optJSONArray("caLst");
        JSONArray files = ld.optJSONArray("coLst");
        if (dirs != null) {
            for (int i = 0; i < dirs.length(); i++) {
                JSONObject f = dirs.optJSONObject(i);
                if (f == null) continue;
                NetDiskResolver.Item it = new NetDiskResolver.Item();
                it.name = pick(f, "caName", "name");
                it.displayName = it.name;
                it.fid = pick(f, "caID", "id");
                it.dir = true;
                r.items.add(it);
            }
        }
        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null) continue;
                NetDiskResolver.Item it = new NetDiskResolver.Item();
                it.name = pick(f, "coName", "name");
                it.displayName = it.name;
                it.fid = pick(f, "coID", "id");
                it.size = f.optLong("coSize", f.optLong("size", 0));
                it.dir = f.optBoolean("isdir", false) || f.optInt("coType", 0) == 2;
                it.referer = "https://yun.139.com/";
                if (!it.dir && it.fid.length() > 0) {
                    try {
                        it.directUrl = c139Dlink(s, linkId, it.fid, lo, token);
                    } catch (Throwable t) {
                        it.error = shortMsg(t);
                    }
                }
                r.items.add(it);
            }
        }
        if (r.items.isEmpty()) throw new Exception(I18n.t("139 目录为空，可能需要提取码或登录"));
        return r;
    }

    private static String c139Dlink(Session s, String linkId, String coId, JSONObject listRoot, String token) throws Exception {
        JSONObject req = new JSONObject();
        JSONObject inner = new JSONObject()
                .put("account", "")
                .put("linkID", linkId)
                .put("coIDLst", new JSONObject().put("item", new JSONArray().put(coId)))
                .put("commonAccountInfo", new JSONObject().put("account", "").put("accountType", 1));
        req.put("dlFromOutLinkReqV3", inner);
        String plain = req.toString();
        if (token != null && token.length() > 0) {
            String auth = token.startsWith("Basic ") || token.startsWith("Bearer ") ? token : "Basic " + token;
            s.headers.put("Authorization", auth);
        }
        s.headers.put("mcloud-sign", c139Sign(plain));
        Resp dr = s.postRaw(C139_DL, c139Encrypt(plain), "application/json;charset=UTF-8");
        JSONObject dobj = c139Json(dr.body);
        if (dobj == null) return "";
        JSONObject dd = dobj.optJSONObject("data");
        if (dd == null) return "";
        String d = pick(dd, "redrUrl", "redr_url", "url", "downloadUrl");
        return d;
    }

    private static String c139Encrypt(String plain) throws Exception {
        byte[] iv = new byte[16];
        new Random().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(C139_KEY.getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec(iv));
        byte[] enc = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + enc.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(enc, 0, out, iv.length, enc.length);
        return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP);
    }

    private static JSONObject c139Json(String body) {
        if (body == null) return null;
        try {
            byte[] raw = android.util.Base64.decode(body.trim(), android.util.Base64.NO_WRAP);
            if (raw.length > 16) {
                byte[] iv = Arrays.copyOfRange(raw, 0, 16);
                byte[] data = Arrays.copyOfRange(raw, 16, raw.length);
                Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(C139_KEY.getBytes(StandardCharsets.UTF_8), "AES"),
                        new IvParameterSpec(iv));
                byte[] dec = c.doFinal(data);
                if (dec.length > 2 && (dec[0] & 0xff) == 0x1f && (dec[1] & 0xff) == 0x8b) {
                    dec = readAll(new GZIPInputStream(new ByteArrayInputStream(dec)));
                }
                return new JSONObject(new String(dec, StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
        try { return new JSONObject(body); } catch (Throwable ignored) { }
        return null;
    }

    private static String c139Sign(String body) throws Exception {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date());
        String rand = randomText(16);
        String encoded = enc(body).replace("+", "%20").replace("%21", "!")
                .replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%2A", "*");
        char[] chars = encoded.toCharArray();
        Arrays.sort(chars);
        String b64 = android.util.Base64.encodeToString(new String(chars).getBytes(StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP);
        String sign = md5(md5(b64) + md5(ts + ":" + rand)).toUpperCase(Locale.ROOT);
        return ts + "," + rand + "," + sign;
    }

    // ---------------- 通用 ----------------

    static final class Resp {
        int code;
        String body = "";
        String location = "";
        final Map<String, String> cookies = new LinkedHashMap<>();
    }

    static final class Session {
        final Map<String, String> cookies = new LinkedHashMap<>();
        final Map<String, String> headers = new LinkedHashMap<>();

        Session(String cookie) {
            if (cookie != null) {
                for (String part : cookie.split(";")) {
                    int eq = part.indexOf('=');
                    if (eq > 0) cookies.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
                }
            }
        }

        String cookieHeader() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : cookies.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.toString();
        }

        Resp get(String url) throws Exception { return request("GET", url, null, null); }
        Resp post(String url, String body) throws Exception { return request("POST", url, body, "application/x-www-form-urlencoded; charset=UTF-8"); }
        Resp postJson(String url, String body) throws Exception { return request("POST", url, body, "application/json;charset=UTF-8"); }
        Resp postRaw(String url, String body, String ct) throws Exception { return request("POST", url, body, ct); }

        Resp request(String method, String url, String body, String contentType) throws Exception {
            String cur = url;
            for (int redirect = 0; redirect < 6; redirect++) {
                HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(12000);
                c.setReadTimeout(25000);
                c.setRequestMethod(method);
                c.setRequestProperty("Accept", "application/json, text/plain, */*");
                c.setRequestProperty("Accept-Encoding", "identity");
                String ck = cookieHeader();
                if (ck.length() > 0) c.setRequestProperty("Cookie", ck);
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getValue() != null) c.setRequestProperty(e.getKey(), e.getValue());
                }
                if (contentType != null) c.setRequestProperty("Content-Type", contentType);
                if (body != null && !"GET".equals(method)) {
                    c.setDoOutput(true);
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(body.getBytes(StandardCharsets.UTF_8));
                    }
                }
                int code = c.getResponseCode();
                for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                    String k = e.getKey();
                    if (k == null || !"set-cookie".equalsIgnoreCase(k)) continue;
                    for (String v : e.getValue()) {
                        int semi = v.indexOf(';');
                        String pair = semi >= 0 ? v.substring(0, semi) : v;
                        int eq = pair.indexOf('=');
                        if (eq > 0) cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                    }
                }
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) break;
                    cur = new URL(new URL(cur), loc).toString();
                    if (code == 303) method = "GET";
                    continue;
                }
                InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
                String text = is == null ? "" : new String(readAll(is), StandardCharsets.UTF_8);
                Resp r = new Resp();
                r.code = code;
                r.body = text;
                r.location = c.getHeaderField("Location");
                r.cookies.putAll(cookies);
                c.disconnect();
                return r;
            }
            Resp r = new Resp();
            r.code = -1;
            r.body = "";
            return r;
        }
    }

    private static byte[] readAll(InputStream is) throws Exception {
        try (InputStream in = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static JSONObject json(String s) {
        try { return s == null ? null : new JSONObject(s); } catch (Throwable t) { return null; }
    }

    private static JSONArray firstArray(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            JSONArray a = o.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    private static String pick(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            String v = o.optString(k, "");
            if (v != null && v.length() > 0 && !"null".equals(v)) return v;
        }
        return "";
    }

    private static String findUrl(JSONObject o) {
        if (o == null) return "";
        String direct = pick(o, "download_url", "downloadUrl", "signedURL", "signedUrl", "cdnUrl", "url", "link");
        if (direct.length() > 0 && (direct.startsWith("http://") || direct.startsWith("https://"))) return direct;
        for (String k : new String[]{"data", "download", "file", "url"}) {
            JSONObject sub = o.optJSONObject(k);
            if (sub != null) {
                String x = findUrl(sub);
                if (x.length() > 0) return x;
            }
        }
        return "";
    }

    private static JSONObject jsonAfter(String text, String key) {
        if (text == null) return null;
        int at = text.indexOf(key);
        if (at < 0) return null;
        int brace = text.indexOf('{', at);
        if (brace < 0) return null;
        int depth = 0;
        boolean inStr = false, esc = false;
        for (int i = brace; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') inStr = false;
            } else {
                if (ch == '"') inStr = true;
                else if (ch == '{') depth++;
                else if (ch == '}') {
                    depth--;
                    if (depth == 0) {
                        try { return new JSONObject(text.substring(brace, i + 1)); } catch (Throwable ignored) { return null; }
                    }
                }
            }
        }
        return null;
    }

    private static String first(String text, String regex) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(text == null ? "" : text);
            return m.find() ? m.group(1) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Throwable t) { return s == null ? "" : s; }
    }

    private static String md5(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String randomHex(int n) {
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append("0123456789abcdef".charAt(r.nextInt(16)));
        return sb.toString();
    }

    private static String randomText(int n) {
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        String s = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        for (int i = 0; i < n; i++) sb.append(s.charAt(r.nextInt(s.length())));
        return sb.toString();
    }

    private static String shortMsg(Throwable t) {
        String m = t == null ? "" : (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
        return m.length() > 90 ? m.substring(0, 90) : m;
    }
}
