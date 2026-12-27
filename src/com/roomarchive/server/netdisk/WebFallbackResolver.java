package com.roomarchive.server.netdisk;

import com.roomarchive.server.I18n;
import java.util.Locale;

/**
 * 未接原生 API 的网盘：至少识别平台，交给应用内 WebView 登录/下载，
 * 不再直接回“暂不支持”。WebView 里的动态直链会被 NetDiskWebActivity 捕获。
 */
final class WebFallbackResolver implements PlatformResolver {
    private final String id;
    private final String name;
    private final String[] hosts;

    WebFallbackResolver(String id, String name, String... hosts) {
        this.id = id;
        this.name = name;
        this.hosts = hosts;
    }

    @Override public String id() { return id; }

    @Override public String displayName() { return name; }

    @Override public boolean match(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        for (String h : hosts) if (u.contains(h)) return true;
        return false;
    }

    @Override public ShareDoc resolve(String url, String pwd) {
        ShareDoc d = new ShareDoc();
        d.platformId = id;
        d.platform = name;
        d.sourceUrl = url == null ? "" : url;
        d.pwd = pwd == null ? "" : pwd;
        d.needsLogin = true;
        d.note = name + I18n.t(" 暂未接入原生直链协议，已切到应用内网页。登录后点页面下载，")
                + I18n.t("或在右上角“直链”里选择抓到的地址。");
        return d;
    }
}
