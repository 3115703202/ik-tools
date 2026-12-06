package com.roomarchive.server.netdisk;

/**
 * 旧 NetDiskResolver 的适配基类：平台 ID 固定，协议仍走旧实现。
 */
abstract class NetDiskPlatformResolver implements PlatformResolver {
    private final String id;
    private final String name;

    NetDiskPlatformResolver(String id, String name) {
        this.id = id;
        this.name = name;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String displayName() {
        return name;
    }

    @Override
    public boolean match(String url) {
        return id.equals(com.roomarchive.server.NetDiskResolver.detectRaw(url));
    }

    @Override
    public ShareDoc resolve(String url, String pwd) throws Exception {
        com.roomarchive.server.NetDiskResolver.Result r =
                com.roomarchive.server.NetDiskResolver.resolveDirect(id, url, pwd);
        return ShareDoc.fromLegacy(id, r);
    }
}
