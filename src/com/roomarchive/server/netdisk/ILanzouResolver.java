package com.roomarchive.server.netdisk;

import com.roomarchive.server.I18n;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * 蓝奏优享（www.ilanzou.com / apix.ilanzou.com）分享解析。
 *
 * 与经典蓝奏是两套协议：优享走 apix 的 share/list 与 file/redirect，
 * 参数用 AES-ECB + hex 签名，uuid 由 /unproved/getUuid 下发。
 * 只做公开分享的目录读取和取链，不碰登录后的个人盘写操作。
 */
public final class ILanzouResolver {
    private static final String API = "https://apix.ilanzou.com";
    private static final String UUID_API = "https://apis.ilanzou.com/unproved/getUuid";
    private static final String KEY = "lanZouY-disk-app";
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String[] UAS = new String[]{
            UA,
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/18.1 Safari/605.1.15"
    };

    private ILanzouResolver() {}

    /** 返回统一分享文档；失败时 d.error 带原因，由 UI 回退到应用内页面。 */
    public static ShareDoc resolve(String shareUrl, String pwd, String cookie) {
        ShareDoc d = new ShareDoc();
        d.platformId = "ilanzou";
        d.platform = "蓝奏优享";
        d.sourceUrl = shareUrl == null ? "" : shareUrl;
        d.pwd = pwd == null ? "" : pwd;
        try {
            String shareId = shareId(shareUrl);
            if (shareId.length() == 0) throw new Exception(I18n.t("没识别到蓝奏优享分享 ID"));
            d.shareId = shareId;
            String uuid = uuid(cookie);
            String userId = userId(cookie);
            collect(d, shareId, uuid, userId, "0", "", cookie, 0);
            if (d.items.isEmpty()) d.note = I18n.t("蓝奏优享分享是空的，或链接已失效");
        } catch (Throwable t) {
            d.error = clean(t.getMessage());
        }
        return d;
    }

    private static void collect(ShareDoc d, String shareId, String uuid, String userId,
                                String folderId, String prefix, String cookie, int depth) throws Exception {
        if (depth > 4 || d.items.size() > 500) return;
        int page = 1;
        int totalPage = 1;
        while (page <= totalPage && page <= 30) {
            Map<String, String> extra = new LinkedHashMap<>();
            if (folderId != null && folderId.length() > 0 && !"0".equals(folderId)) {
                extra.put("folderId", folderId);
            }
            extra.put("offset", String.valueOf(page));
            extra.put("limit", "60");
            String url = shareUrl("/unproved/share/list", uuid, shareId, extra);
            JSONObject root = getJson(url, cookie);
            int code = root.optInt("code", -1);
            if (code != 200) {
                throw new Exception(firstText(root.optString("message"), I18n.t("蓝奏优享列表读取失败（") + code + "）"));
            }
            JSONArray list = root.optJSONArray("list");
            if (list == null || list.length() == 0) break;
            totalPage = Math.max(1, root.optInt("totalPage", 1));
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                boolean dir = o.optInt("fileType", 0) == 2;
                String fid = o.optString(dir ? "folderId" : "fileId");
                if (fid.length() == 0 || "0".equals(fid)) fid = String.valueOf(o.optLong(dir ? "folderId" : "fileId", 0));
                String name = o.optString(dir ? "folderName" : "fileName");
                if (fid.length() == 0 || "0".equals(fid) || name.length() == 0) continue;

                if (dir) {
                    collect(d, shareId, uuid, userId, fid, prefix + name + "/", cookie, depth + 1);
                } else {
                    FileNode n = new FileNode();
                    n.fid = "f:" + fid;
                    n.name = name;
                    n.displayName = prefix + name;
                    n.size = o.optLong("fileSize", 0L) * 1024L;
                    n.referer = "https://www.ilanzou.com/";
                    n.cookie = cookie == null ? "" : cookie;
                    try {
                        n.directUrl = download(shareId, uuid, userId, fid, cookie);
                    } catch (Throwable t) {
                        n.error = clean(t.getMessage());
                    }
                    d.items.add(n);
                }
            }
            if (totalPage <= 1 && list.length() < 60) break;
            page++;
        }
    }

    private static String download(String shareId, String uuid, String userId, String fileId,
                                   String cookie) throws Exception {
        long now = System.currentTimeMillis();
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("downloadId", aesHex(fileId + "|" + (userId.length() == 0 ? "null" : userId)));
        extra.put("enable", "1");
        extra.put("devType", "6");
        extra.put("uuid", uuid);
        extra.put("timestamp", aesHex(String.valueOf(now)));
        extra.put("auth", aesHex(fileId + "|" + now));
        extra.put("shareId", shareId);
        String url = API + "/unproved/file/redirect?" + query(extra, false);

        HttpURLConnection c = open(url, cookie, 0);
        c.setInstanceFollowRedirects(false);
        int code = c.getResponseCode();
        String location = c.getHeaderField("Location");
        String body = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        c.disconnect();
        if (code >= 300 && code < 400 && location != null && location.length() > 0) {
            if (location.startsWith("//")) return "https:" + location;
            if (location.startsWith("http")) return location;
            return new URL(new URL(API), location).toString();
        }
        JSONObject root = json(body);
        String direct = root.optString("url");
        if (direct.length() == 0) {
            JSONObject data = root.optJSONObject("data");
            if (data != null) direct = data.optString("url");
        }
        if (direct.length() == 0) throw new Exception(firstText(root.optString("message"), I18n.t("蓝奏优享没有返回下载地址")));
        if (!direct.startsWith("http")) direct = maybeDecrypt(direct);
        if (!direct.startsWith("http")) throw new Exception(I18n.t("蓝奏优享下载地址无效"));
        return direct;
    }

    private static String uuid(String cookie) {
        try {
            JSONObject root = getJson(UUID_API, cookie);
            String uuid = root.optString("uuid");
            if (uuid != null && uuid.matches("[A-Za-z0-9_-]{8,128}")) return uuid;
        } catch (Throwable ignored) {}
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        Random r = new Random();
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 16; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    private static String userId(String cookie) {
        if (cookie == null) return "";
        for (String key : new String[]{"userId", "user_id", "uid", "userid"}) {
            String v = cookieValue(cookie, key);
            if (v.length() > 0 && !"null".equals(v)) return v;
        }
        return "";
    }

    private static String shareId(String url) {
        if (url == null) return "";
        String u = url.split("\\?")[0].split("#")[0];
        int i = u.indexOf("/s/");
        if (i < 0) return "";
        String s = u.substring(i + 3);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        return s.replaceAll("[^A-Za-z0-9_-]", "");
    }

    private static String shareUrl(String path, String uuid, String shareId, Map<String, String> extra) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("uuid", uuid);
        p.put("devType", "6");
        p.put("devCode", uuid);
        p.put("devModel", "Chrome");
        p.put("devVersion", "125");
        p.put("appVersion", "");
        p.put("timestamp", aesHex(String.valueOf(System.currentTimeMillis())));
        p.put("extra", "2");
        p.put("shareId", shareId);
        p.putAll(extra);
        return API + path + "?" + query(p, true);
    }

    private static String query(Map<String, String> params, boolean colon) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            String v = enc(e.getValue());
            if (colon) v = v.replace("%3A", ":");
            sb.append(e.getKey()).append('=').append(v);
        }
        return sb.toString();
    }

    private static JSONObject getJson(String url, String cookie) throws Exception {
        HttpURLConnection c = open(url, cookie, 0);
        int code = c.getResponseCode();
        String body = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        c.disconnect();
        JSONObject root = json(body);
        if (root.length() == 0) throw new Exception(I18n.t("蓝奏优享返回空响应（HTTP ") + code + "）");
        return root;
    }

    private static HttpURLConnection open(String url, String cookie, int attempt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UAS[Math.max(0, attempt) % UAS.length]);
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        c.setRequestProperty("Origin", "https://www.ilanzou.com");
        c.setRequestProperty("Referer", "https://www.ilanzou.com/");
        if (cookie != null && cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
        return c;
    }

    private static String aesHex(String plain) {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/PKCS5Padding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "AES"));
            byte[] out = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte b : out) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return plain;
        }
    }

    private static String maybeDecrypt(String value) {
        try {
            if ((value.length() & 1) != 0 || !value.matches("[0-9a-fA-F]+")) return value;
            byte[] data = new byte[value.length() / 2];
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
            }
            Cipher c = Cipher.getInstance("AES/ECB/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "AES"));
            return new String(c.doFinal(data), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return value;
        }
    }

    private static JSONObject json(String body) {
        try {
            return new JSONObject(body == null ? "{}" : body);
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static String read(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = is.read(buf)) > 0) bos.write(buf, 0, r);
        is.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String cookieValue(String cookie, String key) {
        if (cookie == null) return "";
        for (String part : cookie.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).trim().equalsIgnoreCase(key)) {
                return part.substring(eq + 1).trim();
            }
        }
        return "";
    }

    private static String firstText(String a, String b) {
        return a != null && a.length() > 0 ? a : (b == null ? "" : b);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String clean(String s) {
        if (s == null || s.length() == 0) return I18n.t("蓝奏优享解析失败");
        return s.replace("\n", " ").trim();
    }
}
