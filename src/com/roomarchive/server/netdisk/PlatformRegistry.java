package com.roomarchive.server.netdisk;

import com.roomarchive.server.LanzouPlatformResolver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 平台注册表：统一 detect / resolve / 名称查询。
 * 第 0 步只做路由，不改任何平台协议。
 */
public final class PlatformRegistry {
    private PlatformRegistry() {}

    private static final List<PlatformResolver> ALL = Collections.unmodifiableList(Arrays.asList(
            new QuarkResolver(),
            new UcResolver(),
            new Pan123Resolver(),
            new ExtraPlatformResolver("baidu", "百度网盘"),
            new ExtraPlatformResolver("pan115", "115 网盘"),
            new ExtraPlatformResolver("xunlei", "迅雷云盘"),
            new ExtraPlatformResolver("guangya", "光鸭云盘"),
            new ExtraPlatformResolver("c139", "139 云盘"),
            new WebFallbackResolver("aliyun", "阿里云盘", "alipan.com", "aliyundrive.com"),
            new WebFallbackResolver("tianyi", "天翼云盘", "cloud.189.cn", "h5.cloud.189.cn"),
            new WebFallbackResolver("weiyun", "腾讯微云", "weiyun.com"),
            new WebFallbackResolver("wopan", "沃盘", "wopan.com", "wo.cn"),
            new WebFallbackResolver("pikpak", "PikPak", "mypikpak.com", "pikpak.com"),
            new FeijipanResolver(),
            new CtfileResolver(),
            new GitHubResolver(),
            new ILanzouPlatformResolver(),
            new LanzouPlatformResolver()
    ));

    public static List<PlatformResolver> all() {
        return new ArrayList<>(ALL);
    }

    public static PlatformResolver byId(String id) {
        if (id == null) return null;
        for (PlatformResolver p : ALL) if (id.equals(p.id())) return p;
        return null;
    }

    public static String detect(String url) {
        for (PlatformResolver p : ALL) {
            try {
                if (p.match(url)) return p.id();
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    public static ShareDoc resolve(String url, String pwd) {
        for (PlatformResolver p : ALL) {
            try {
                if (!p.match(url)) continue;
                ShareDoc d = p.resolve(url, pwd);
                if (d == null) d = new ShareDoc();
                if (d.platformId == null || d.platformId.length() == 0) d.platformId = p.id();
                if (d.platform == null || d.platform.length() == 0) d.platform = p.displayName();
                d.sourceUrl = url == null ? "" : url;
                d.pwd = pwd == null ? "" : pwd;
                return d;
            } catch (Throwable t) {
                ShareDoc d = new ShareDoc();
                d.platformId = p.id();
                d.platform = p.displayName();
                d.sourceUrl = url == null ? "" : url;
                d.pwd = pwd == null ? "" : pwd;
                d.error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                return d;
            }
        }
        ShareDoc d = new ShareDoc();
        d.platform = "未知";
        d.error = "暂不支持这个链接";
        d.sourceUrl = url == null ? "" : url;
        d.pwd = pwd == null ? "" : pwd;
        return d;
    }

    public static com.roomarchive.server.NetDiskResolver.Result resolveLegacy(String url, String pwd) {
        return resolve(url, pwd).toLegacy();
    }

    public static String name(String id) {
        PlatformResolver p = byId(id);
        return p == null ? "网盘" : p.displayName();
    }
}
