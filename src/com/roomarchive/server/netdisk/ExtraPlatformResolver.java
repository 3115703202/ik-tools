package com.roomarchive.server.netdisk;

/** 第 3 步五平台适配器：路由走统一注册表，解析走 ExtraPlatformResolvers。 */
final class ExtraPlatformResolver implements PlatformResolver {
    private final String id;
    private final String name;

    ExtraPlatformResolver(String id, String name) {
        this.id = id;
        this.name = name;
    }

    @Override public String id() { return id; }

    @Override public String displayName() { return name; }

    @Override public boolean match(String url) {
        return id.equals(com.roomarchive.server.NetDiskResolver.detectRaw(url));
    }

    @Override public ShareDoc resolve(String url, String pwd) throws Exception {
        return ShareDoc.fromLegacy(id, ExtraPlatformResolvers.resolve(
                id, url, pwd,
                com.roomarchive.server.NetDiskResolver.seedCookie(),
                com.roomarchive.server.NetDiskResolver.seedToken()));
    }
}
