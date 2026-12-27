package com.roomarchive.server;

/**
 * 对外链接统一登记表（5.6.69）。
 *
 * 以前各页把下载地址硬编码在自己文件里，CDN 短链一过期就得 grep 全工程改；
 * 现在所有对外地址集中在这一处，改地址只改这里，并由「链接体检」页统一体检。
 *
 * 两条通道：
 *  - CDN（aka.doubaocdn.com 短链）：国内快，但短链会被清理，属于「会过期」的临时通道；
 *  - GitHub Release 资产：地址永久，速度慢，作为兜底通道。
 * 凡是长期要有东西可下的，都必须同时登记一条 GitHub 永久地址。
 */
public final class Links {

    private Links() {
    }

    /** 官网（gh-pages） */
    public static final String SITE = "https://3115703202.github.io/ik-tools/";
    /** 仓库与发布页 */
    public static final String REPO = "https://github.com/3115703202/ik-tools";
    public static final String RELEASES = "https://github.com/3115703202/ik-tools/releases";

    /**
     * 最新版本体：GitHub 的 latest 标签每版覆盖上传同名资产，
     * 所以这个 URL 永远指向最新包，不随版本号变化。
     */
    public static final String APK_LATEST =
            "https://github.com/3115703202/ik-tools/releases/download/latest/IK-latest.apk";
    public static final String FULL_LATEST =
            "https://github.com/3115703202/ik-tools/releases/download/latest/IK-latest-full.zip";

    /** 签名插件清单：首选官网，备选 raw 仓库 */
    public static final String CATALOG = "https://3115703202.github.io/ik-tools/plugins.json";
    public static final String CATALOG_RAW =
            "https://raw.githubusercontent.com/3115703202/ik-tools/main/plugins.json";
    /** 官网私有云配置（服务器停摆时页内会标离线） */
    public static final String CLOUD_CONF = "https://3115703202.github.io/ik-tools/cloud.json";

    /** 插件包永久镜像目录（Release tag: plugins-20261227，资产用 ASCII 名） */
    public static final String PLUGIN_MIRROR =
            "https://github.com/3115703202/ik-tools/releases/download/plugins-20261227/";

    /** 穿透内核：CDN 临时通道 + GitHub 永久镜像 */
    public static final String TUNNEL = "https://aka.doubaocdn.com/s/iVqtNjT8WS";
    public static final String TUNNEL_MIRROR = PLUGIN_MIRROR + "tunnel-core-5.0.29.zip";

    /** 内置特权核心插件包 */
    public static final String CORE_PLUGIN = "https://aka.doubaocdn.com/s/3fikxlk8NT";
    public static final String CORE_PLUGIN_MIRROR = PLUGIN_MIRROR + "core-1.0.zip";

    /** RVC 基础模型（243MB）与示例音色：都用 GitHub / HF 永久地址 */
    public static final String RVC_BASE =
            "https://github.com/3115703202/ik-tools/releases/download/5.5.53/rvc-base.zip";
    public static final String RVC_SAMPLE =
            "https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p231/Fp231.pth?download=true";

    /** 测速样本：一个 GitHub 永久包 + 一个 CDN 短链，用来对比两条通道 */
    public static final String SPEED_GITHUB = APK_LATEST;
    public static final String SPEED_CDN = "https://aka.doubaocdn.com/s/GpiXtUSXmv";

    /**
     * 体检表：{显示名, 地址, 期望}。
     * 期望 "200/206" 表示必须能取到内容；"any" 只记录状态不判负（例如私有云可能停摆）。
     */
    public static final String[][] PROBES = {
            {"官网首页", SITE, "200"},
            {"插件清单", CATALOG, "200"},
            {"插件清单备份", CATALOG_RAW, "200"},
            {"最新 APK（永久）", APK_LATEST, "200"},
            {"最新完整包（永久）", FULL_LATEST, "200"},
            {"穿透内核（CDN）", TUNNEL, "206"},
            {"穿透内核（镜像）", TUNNEL_MIRROR, "206"},
            {"内置特权核心（CDN）", CORE_PLUGIN, "206"},
            {"内置特权核心（镜像）", CORE_PLUGIN_MIRROR, "206"},
            {"RVC 基础模型", RVC_BASE, "206"},
            {"私有云配置", CLOUD_CONF, "200"},
    };
}
