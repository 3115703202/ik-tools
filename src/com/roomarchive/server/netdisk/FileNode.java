package com.roomarchive.server.netdisk;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 平台无关的文件节点。
 * 兼容旧 NetDiskResolver.Item，同时给后续账号、转存、断点续传留字段。
 */
public final class FileNode {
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

    /** 取直链时额外需要的请求头（UA / Origin / Authorization 等）。 */
    public final Map<String, String> headers = new LinkedHashMap<>();
    /** 直链过期时间，0 表示未知。 */
    public long expiresAt = 0;
    /** 临时转存目录 ID；下载完成/失败后清理。 */
    public String cleanupId = "";
    /** 直链过期后重新解析所需的引用信息（JSON 字符串，先占位）。 */
    public String refreshRef = "";
    /** 来源账号 ID；游客为空。 */
    public String sourceAccountId = "";

    public DownloadSource toDownloadSource() {
        DownloadSource d = new DownloadSource();
        d.url = directUrl;
        d.fileName = name == null || name.length() == 0 ? displayName : name;
        d.size = size;
        d.referer = referer;
        d.cookie = cookie;
        d.headers.putAll(headers);
        d.expiresAt = expiresAt;
        d.cleanupId = cleanupId;
        d.refreshRef = refreshRef;
        d.sourceAccountId = sourceAccountId;
        return d;
    }
}
