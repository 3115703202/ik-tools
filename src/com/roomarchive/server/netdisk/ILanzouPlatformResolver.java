package com.roomarchive.server.netdisk;

import com.roomarchive.server.NetDiskResolver;

/** 蓝奏优享适配器：独立 apix 接口，不复用经典蓝奏页面解析。 */
public final class ILanzouPlatformResolver implements PlatformResolver {
    @Override public String id() { return "ilanzou"; }

    @Override public String displayName() { return "蓝奏优享"; }

    @Override public boolean match(String url) {
        String u = url == null ? "" : url.toLowerCase(java.util.Locale.US);
        return u.contains("ilanzou.com");
    }

    @Override public ShareDoc resolve(String url, String pwd) {
        return ILanzouResolver.resolve(url, pwd, NetDiskResolver.seedCookie());
    }
}
