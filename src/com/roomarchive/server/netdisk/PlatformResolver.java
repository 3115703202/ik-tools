package com.roomarchive.server.netdisk;

/**
 * 网盘平台解析器统一接口。
 * 第 0 步只做适配，不改任何平台协议。
 */
public interface PlatformResolver {
    String id();

    String displayName();

    boolean match(String url);

    ShareDoc resolve(String url, String pwd) throws Exception;

    default DownloadSource toDownloadSource(FileNode node) {
        return node == null ? null : node.toDownloadSource();
    }
}
