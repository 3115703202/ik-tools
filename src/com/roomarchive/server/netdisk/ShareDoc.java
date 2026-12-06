package com.roomarchive.server.netdisk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次分享解析的结果，平台无关。
 */
public final class ShareDoc {
    public String platformId = "";
    public String platform = "";
    public String title = "";
    public String note = "";
    public String error = "";
    public String shareId = "";
    public String stoken = "";
    public String pwd = "";
    public String sourceUrl = "";
    public boolean needsLogin = false;

    public final List<FileNode> items = new ArrayList<>();

    /** 兼容旧 UI：转成 NetDiskResolver.Result。 */
    public com.roomarchive.server.NetDiskResolver.Result toLegacy() {
        com.roomarchive.server.NetDiskResolver.Result r = new com.roomarchive.server.NetDiskResolver.Result();
        r.platform = platform;
        r.title = title;
        r.note = note;
        r.error = error;
        r.shareId = shareId;
        r.stoken = stoken;
        r.pwd = pwd;
        r.sourceUrl = sourceUrl;
        r.needsLogin = needsLogin;
        for (FileNode n : items) {
            com.roomarchive.server.NetDiskResolver.Item it = new com.roomarchive.server.NetDiskResolver.Item();
            it.name = n.name;
            it.displayName = n.displayName;
            it.directUrl = n.directUrl;
            it.referer = n.referer;
            it.cookie = n.cookie;
            it.fid = n.fid;
            it.fidToken = n.fidToken;
            it.parentFid = n.parentFid;
            it.error = n.error;
            it.size = n.size;
            it.dir = n.dir;
            it.cleanupId = n.cleanupId;
            it.refreshRef = n.refreshRef;
            it.sourceAccountId = n.sourceAccountId;
            r.items.add(it);
        }
        return r;
    }

    /** 兼容旧解析器：把老 Result 包成新模型。 */    public static ShareDoc fromLegacy(String platformId, com.roomarchive.server.NetDiskResolver.Result r) {
        ShareDoc d = new ShareDoc();
        d.platformId = platformId == null ? "" : platformId;
        if (r == null) {
            d.error = "解析失败";
            return d;
        }
        d.platform = r.platform;
        d.title = r.title;
        d.note = r.note;
        d.error = r.error;
        d.shareId = r.shareId;
        d.stoken = r.stoken;
        d.pwd = r.pwd;
        d.sourceUrl = r.sourceUrl;
        d.needsLogin = r.needsLogin;
        for (com.roomarchive.server.NetDiskResolver.Item it : r.items) {
            FileNode n = new FileNode();
            n.name = it.name;
            n.displayName = it.displayName;
            n.directUrl = it.directUrl;
            n.referer = it.referer;
            n.cookie = it.cookie;
            n.fid = it.fid;
            n.fidToken = it.fidToken;
            n.parentFid = it.parentFid;
            n.error = it.error;
            n.size = it.size;
            n.dir = it.dir;
            n.cleanupId = it.cleanupId;
            n.refreshRef = it.refreshRef;
            n.sourceAccountId = it.sourceAccountId;
            d.items.add(n);
        }
        return d;
    }
}
