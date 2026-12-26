package com.roomarchive.server.netdisk;

import com.roomarchive.server.I18n;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 夸克 / UC 的“临时转存”闭环：
 * 建临时目录 -> 转存分享文件 -> 轮询任务 -> 从自己网盘取链 -> 下载结束后删除。
 * 123 第 2 步先走账号直链，不在这里转存。
 */
public final class AccountTransfer {
    public static final String TEMP_DIR = I18n.t("IK临时转存");
    private static final String QUARK_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 "
                    + "Electron/18.3.5.12-a038f7b798 Safari/537.36 Channel/pckk_other_ch";
    private static final String UC_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) uc-cloud-drive/1.6.1 Chrome/100.0.4896.160 "
                    + "Electron/18.3.5.16-b62cf9c50d Safari/537.36 Channel/ucpan_other_ch";

    private AccountTransfer() {}

    public static boolean supports(String platform) {
        return "quark".equals(platform) || "uc".equals(platform);
    }

    public static DownloadSource transfer(Context ctx, String platform, String accountId,
                                          com.roomarchive.server.NetDiskResolver.Result r,
                                          com.roomarchive.server.NetDiskResolver.Item item) throws Exception {
        if (r == null || item == null) throw new Exception(I18n.t("没有可转存的文件"));
        AccountStore store = AccountStore.get(ctx);
        Account acc = store.primary(platform);
        if (acc == null) throw new Exception(I18n.t("请先在网盘账号里登录") + ("quark".equals(platform) ? "夸克" : "UC"));
        if (item.fid == null || item.fid.length() == 0) throw new Exception(I18n.t("文件缺少 fid，无法转存"));
        if (item.fidToken == null) item.fidToken = "";

        if ("quark".equals(platform)) return quark(store, acc, r, item);
        if ("uc".equals(platform)) return uc(store, acc, r, item);
        throw new Exception(I18n.t("这个平台暂不支持临时转存"));
    }

    private static DownloadSource quark(AccountStore store, Account acc,
                                        com.roomarchive.server.NetDiskResolver.Result r,
                                        com.roomarchive.server.NetDiskResolver.Item item) throws Exception {
        String cookie = acc.cookie == null ? "" : acc.cookie;
        String dir = ensureQuarkDir(cookie);
        JSONObject body = new JSONObject();
        body.put("pwd_id", r.shareId);
        body.put("stoken", r.stoken);
        body.put("pdir_fid", item.parentFid == null || item.parentFid.length() == 0 ? "0" : item.parentFid);
        body.put("to_pdir_fid", dir);
        JSONArray fids = new JSONArray(); fids.put(item.fid);
        JSONArray toks = new JSONArray(); toks.put(item.fidToken);
        body.put("fid_list", fids);
        body.put("fid_token_list", toks);
        body.put("scene", "link");
        JSONObject data = postJson("https://drive-pc.quark.cn/1/clouddrive/share/sharepage/save?pr=ucpro&fr=pc",
                cookie, quarkHeaders(), body).optJSONObject("data");
        String task = data == null ? "" : data.optString("task_id");
        if (task.length() == 0) throw new Exception(I18n.t("夸克转存没有返回任务 ID，可能空间不足"));
        String fid = pollQuark(cookie, task);
        if (fid.length() == 0) throw new Exception(I18n.t("夸克转存完成，但没有找到新文件"));
        String url = quarkCloudLink(cookie, fid);
        DownloadSource src = source(item, url, "https://pan.quark.cn/", cookie);
        src.cleanupId = cleanup("quark", fid, "");
        src.sourceAccountId = acc.id;
        return src;
    }

    private static DownloadSource uc(AccountStore store, Account acc,
                                     com.roomarchive.server.NetDiskResolver.Result r,
                                     com.roomarchive.server.NetDiskResolver.Item item) throws Exception {
        String cookie = acc.cookie == null ? "" : acc.cookie;
        String dir = ensureUcDir(cookie);
        JSONObject body = new JSONObject();
        body.put("pwd_id", r.shareId);
        body.put("stoken", r.stoken);
        body.put("pdir_fid", item.parentFid == null || item.parentFid.length() == 0 ? "0" : item.parentFid);
        body.put("to_pdir_fid", dir);
        JSONArray fids = new JSONArray(); fids.put(item.fid);
        JSONArray toks = new JSONArray(); toks.put(item.fidToken);
        body.put("fid_list", fids);
        body.put("fid_token_list", toks);
        body.put("scene", "link");
        JSONObject data = postJson("https://pc-api.uc.cn/1/clouddrive/share/sharepage/save?pr=UCBrowser&fr=pc",
                cookie, ucHeaders(), body).optJSONObject("data");
        String task = data == null ? "" : data.optString("task_id");
        if (task.length() == 0) throw new Exception(I18n.t("UC 转存没有返回任务 ID，可能空间不足"));
        String fid = pollUc(cookie, task);
        if (fid.length() == 0) throw new Exception(I18n.t("UC 转存完成，但没有找到新文件"));
        String url = ucCloudLink(cookie, fid);
        DownloadSource src = source(item, url, "https://drive.uc.cn/", cookie);
        src.cleanupId = cleanup("uc", fid, "");
        src.sourceAccountId = acc.id;
        return src;
    }

    private static String ensureQuarkDir(String cookie) throws Exception {
        String list = "https://drive-pc.quark.cn/1/clouddrive/file/sort?pr=ucpro&fr=pc"
                + "&pdir_fid=0&_page=1&_size=100&_fetch_total=1&_sort=file_type:asc,updated_at:desc";
        JSONObject root = getJson(list, cookie, quarkHeaders());
        JSONObject data = root.optJSONObject("data");
        JSONArray arr = data == null ? null : data.optJSONArray("list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optBoolean("dir", false) && TEMP_DIR.equals(o.optString("file_name"))) {
                    return o.optString("fid");
                }
            }
        }
        JSONObject body = new JSONObject();
        body.put("pdir_fid", "0");
        body.put("file_name", TEMP_DIR);
        body.put("dir_path", "");
        body.put("dir_init_lock", false);
        JSONObject d = postJson("https://drive-pc.quark.cn/1/clouddrive/file?pr=ucpro&fr=pc",
                cookie, quarkHeaders(), body).optJSONObject("data");
        String fid = d == null ? "" : d.optString("fid");
        if (fid.length() == 0) throw new Exception(I18n.t("夸克临时目录创建失败"));
        return fid;
    }

    private static String pollQuark(String cookie, String task) throws Exception {
        for (int i = 0; i < 40; i++) {
            Thread.sleep(1200);
            JSONObject root = getJson("https://drive-pc.quark.cn/1/clouddrive/task?pr=ucpro&fr=pc&task_id="
                    + enc(task), cookie, quarkHeaders());
            JSONObject d = root.optJSONObject("data");
            if (d == null) continue;
            int st = d.has("task_status") ? d.optInt("task_status") : d.optInt("status");
            String fid = savedFid(d);
            if (st == 2 || (st == 0 && fid.length() > 0)) {
                if (fid.length() == 0) throw new Exception(I18n.t("夸克转存成功但没有返回文件 ID"));
                return fid;
            }
            if (st < 0 || st == 3) throw new Exception(I18n.t("夸克转存失败（状态 ") + st + "）");
        }
        throw new Exception(I18n.t("夸克转存超时，请稍后重试"));
    }

    private static String quarkCloudLink(String cookie, String fid) throws Exception {
        JSONObject body = new JSONObject();
        JSONArray arr = new JSONArray(); arr.put(fid);
        body.put("fids", arr);
        JSONObject root = postJson("https://drive-pc.quark.cn/1/clouddrive/file/download?pr=ucpro&fr=pc&sys=win32&ve=3.23.2",
                cookie, quarkHeaders(), body);
        JSONArray data = root.optJSONArray("data");
        JSONObject first = data == null || data.length() == 0 ? null : data.optJSONObject(0);
        String u = first == null ? "" : first.optString("download_url");
        if (u.length() == 0) throw new Exception(I18n.t("夸克转存后取链失败：") + msg(root, I18n.t("可能空间或会员限制")));
        return u;
    }

    private static String ensureUcDir(String cookie) throws Exception {
        String list = "https://pc-api.uc.cn/1/clouddrive/file/sort?pr=UCBrowser&fr=pc"
                + "&pdir_fid=0&_page=1&_size=100&_fetch_total=1&_sort=file_type:asc,updated_at:desc";
        JSONObject root = getJson(list, cookie, ucHeaders());
        JSONObject data = root.optJSONObject("data");
        JSONArray arr = data == null ? null : data.optJSONArray("list");
        if (arr == null && data != null) {
            JSONObject info = data.optJSONObject("info");
            arr = info == null ? null : info.optJSONArray("list");
        }
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optBoolean("dir", false) && TEMP_DIR.equals(o.optString("file_name"))) {
                    return o.optString("fid");
                }
            }
        }
        JSONObject body = new JSONObject();
        body.put("pdir_fid", "0");
        body.put("file_name", TEMP_DIR);
        body.put("dir_path", "");
        body.put("dir_init_lock", false);
        JSONObject d = postJson("https://pc-api.uc.cn/1/clouddrive/file?pr=UCBrowser&fr=pc",
                cookie, ucHeaders(), body).optJSONObject("data");
        String fid = d == null ? "" : d.optString("fid");
        if (fid.length() == 0) throw new Exception(I18n.t("UC 临时目录创建失败"));
        return fid;
    }

    private static String pollUc(String cookie, String task) throws Exception {
        for (int i = 0; i < 40; i++) {
            Thread.sleep(1200);
            JSONObject root = getJson("https://pc-api.uc.cn/1/clouddrive/task?pr=UCBrowser&fr=pc&task_id="
                    + enc(task), cookie, ucHeaders());
            JSONObject d = root.optJSONObject("data");
            if (d == null) continue;
            int st = d.has("task_status") ? d.optInt("task_status") : d.optInt("status");
            String fid = savedFid(d);
            if (st == 2 || (st == 0 && fid.length() > 0)) {
                if (fid.length() == 0) throw new Exception(I18n.t("UC 转存成功但没有返回文件 ID"));
                return fid;
            }
            if (st < 0 || st == 3) throw new Exception(I18n.t("UC 转存失败（状态 ") + st + "）");
        }
        throw new Exception(I18n.t("UC 转存超时，请稍后重试"));
    }

    private static String ucCloudLink(String cookie, String fid) throws Exception {
        JSONObject body = new JSONObject();
        JSONArray arr = new JSONArray(); arr.put(fid);
        body.put("fids", arr);
        JSONObject root = postJson("https://pc-api.uc.cn/1/clouddrive/file/download?entry=ft&fr=pc&pr=UCBrowser",
                cookie, ucHeaders(), body);
        JSONArray data = root.optJSONArray("data");
        JSONObject first = data == null || data.length() == 0 ? null : data.optJSONObject(0);
        String u = first == null ? "" : first.optString("download_url");
        if (u.length() == 0) throw new Exception(I18n.t("UC 转存后取链失败：") + msg(root, I18n.t("可能空间或会员限制")));
        return u;
    }

    private static String savedFid(JSONObject d) {
        String fid = d.optString("fid");
        if (fid.length() > 0) return fid;
        JSONObject save = d.optJSONObject("save_as");
        if (save != null) {
            fid = save.optString("save_as_top_fid");
            if (fid.length() > 0) return fid;
            JSONArray arr = save.optJSONArray("save_as_top_fids");
            if (arr != null && arr.length() > 0) return arr.optString(0);
            fid = save.optString("fid");
        }
        JSONArray list = d.optJSONArray("save_as_top_fids");
        return list != null && list.length() > 0 ? list.optString(0) : "";
    }

    private static DownloadSource source(com.roomarchive.server.NetDiskResolver.Item item, String url,
                                         String referer, String cookie) {
        DownloadSource src = new DownloadSource();
        src.url = url;
        src.fileName = item.name == null || item.name.length() == 0 ? item.displayName : item.name;
        src.fileName = src.fileName == null ? I18n.t("网盘文件") : src.fileName.replace("/", "_");
        src.size = item.size;
        src.referer = referer;
        src.cookie = cookie;
        src.expiresAt = System.currentTimeMillis() + 10 * 60 * 1000L;
        return src;
    }

    private static String cleanup(String platform, String fid, String dir) {
        JSONObject o = new JSONObject();
        try {
            o.put("p", platform);
            o.put("fid", fid);
            o.put("dir", dir == null ? "" : dir);
        } catch (Throwable ignored) {}
        return o.toString();
    }

    /** 下载完成 / 失败 / 取消后清掉临时转存文件。失败静默，不影响下载结果。 */
    public static void cleanupAsync(Context ctx, String cleanupId) {
        if (ctx == null || cleanupId == null || cleanupId.length() == 0) return;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                JSONObject o = new JSONObject(cleanupId);
                String p = o.optString("p");
                String fid = o.optString("fid");
                if (fid.length() == 0) return;
                AccountStore store = AccountStore.get(app);
                Account a = store.primary(p);
                if (a == null) return;
                JSONObject body = new JSONObject();
                JSONArray arr = new JSONArray(); arr.put(fid);
                body.put("fids", arr);
                if ("quark".equals(p)) {
                    postJson("https://drive-pc.quark.cn/1/clouddrive/file/delete?pr=ucpro&fr=pc&uc_param_str=",
                            a.cookie, quarkHeaders(), body);
                } else if ("uc".equals(p)) {
                    postJson("https://pc-api.uc.cn/1/clouddrive/file/delete?pr=UCBrowser&fr=pc",
                            a.cookie, ucHeaders(), body);
                }
            } catch (Throwable ignored) {
            }
        }, "ik-transfer-cleanup").start();
    }

    private static Map<String, String> quarkHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", QUARK_UA);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://pan.quark.cn");
        h.put("Referer", "https://pan.quark.cn/");
        return h;
    }

    private static Map<String, String> ucHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UC_UA);
        h.put("Accept", "application/json, text/plain, */*");
        h.put("Content-Type", "application/json;charset=UTF-8");
        h.put("Origin", "https://drive.uc.cn");
        h.put("Referer", "https://drive.uc.cn/");
        return h;
    }

    private static JSONObject getJson(String url, String cookie, Map<String, String> headers) throws Exception {
        return request("GET", url, cookie, headers, null);
    }

    private static JSONObject postJson(String url, String cookie, Map<String, String> headers,
                                       JSONObject body) throws Exception {
        return request("POST", url, cookie, headers, body == null ? "{}" : body.toString());
    }

    private static JSONObject request(String method, String url, String cookie,
                                      Map<String, String> headers, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (cookie != null && cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
        if (body != null) {
            c.setDoOutput(true);
            byte[] bytes = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(bytes.length);
            OutputStream out = c.getOutputStream();
            out.write(bytes);
            out.close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream();
        String text = read(in);
        c.disconnect();
        if (text.length() == 0) throw new Exception(I18n.t("服务器返回空响应（HTTP ") + code + "）");
        JSONObject root = new JSONObject(text);
        int biz = root.optInt("code", 0);
        if (code == 401 || code == 403 || biz == 31001 || biz == 23018) {
            String m = root.optString("message");
            throw new Exception(m.length() == 0 ? I18n.t("账号登录已失效，请重新登录") : m);
        }
        if (biz != 0 && root.optInt("status", 200) != 200) {
            throw new Exception(msg(root, I18n.t("请求失败（") + biz + "）"));
        }
        return root;
    }

    private static String msg(JSONObject root, String fallback) {
        String m = root == null ? "" : root.optString("message");
        if (m == null || m.length() == 0) m = root == null ? "" : root.optString("msg");
        return m == null || m.length() == 0 ? fallback : m;
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        in.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }
}
