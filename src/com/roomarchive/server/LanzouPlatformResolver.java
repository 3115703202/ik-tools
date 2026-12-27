package com.roomarchive.server;

import com.roomarchive.server.netdisk.FileNode;
import com.roomarchive.server.netdisk.PlatformResolver;
import com.roomarchive.server.netdisk.ShareDoc;

/**
 * 蓝奏云经典版适配器：单文件直链，页面改版时由 UI 回退到 WebView。
 */
public final class LanzouPlatformResolver implements PlatformResolver {
    @Override public String id() { return "lanzou"; }

    @Override public String displayName() { return "蓝奏云"; }

    @Override public boolean match(String url) {
        String u = url == null ? "" : url.toLowerCase(java.util.Locale.US);
        return u.contains("lanzou") && !u.contains("ilanzou");
    }

    @Override public ShareDoc resolve(String url, String pwd) {
        ShareDoc d = new ShareDoc();
        d.platformId = id();
        d.platform = displayName();
        d.sourceUrl = url;
        d.pwd = pwd == null ? "" : pwd;
        d.shareId = firstPath(url);
        String[] err = new String[1];
        String direct = LanzouResolver.resolve(url, pwd, err);
        if (direct == null || direct.length() == 0) {
            d.error = err[0] == null ? I18n.t("蓝奏云直链解析失败") : err[0];
            return d;
        }
        String name = LanzouResolver.fileName(url);
        if (name == null || name.length() == 0) name = "蓝奏云文件";
        FileNode n = new FileNode();
        n.name = name;
        n.displayName = name + I18n.t("（直链已解析）");
        n.directUrl = direct;
        n.referer = url;
        n.cookie = NetDiskResolver.seedCookie();
        d.items.add(n);
        return d;
    }

    private String firstPath(String url) {
        try {
            String u = url == null ? "" : url;
            int q = u.indexOf('?');
            if (q >= 0) u = u.substring(0, q);
            int slash = u.lastIndexOf('/');
            return slash >= 0 ? u.substring(slash + 1) : u;
        } catch (Throwable t) {
            return "";
        }
    }
}
