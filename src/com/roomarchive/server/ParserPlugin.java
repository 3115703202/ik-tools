package com.roomarchive.server;

/**
 * 第 6 步：解析插件协议。
 *
 * <p>插件只负责“链接 → 媒体结果”，不能碰账号 Cookie、下载内核和文件系统。
 * 外部插件与主程序同进程、同权限运行，必须在导入前明确提示风险。</p>
 */
public interface ParserPlugin {

    /** 稳定标识，建议反向域名，例如 com.example.parser。 */
    String id();

    String name();

    String version();

    /** 数值越大越先尝试。内置解析器固定 0。 */
    default int priority() {
        return 10;
    }

    /** 只做轻量 host / 前缀判断，不要在这里发网络请求。 */
    boolean match(String url);

    /**
     * 返回 null 表示“这个链接我不处理”，交给下一个插件或内置解析器。
     * 抛异常表示“我认领但解析失败”，管理器会记录并继续尝试后面的解析器。
     */
    MediaParser.Result parse(String url) throws Exception;
}
