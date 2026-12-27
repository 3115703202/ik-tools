package com.roomarchive.server;

/** 内置七平台媒体解析器，以 ParserPlugin 形式挂进同一套路由，方便外部插件覆盖。 */
public final class BuiltinMediaParserPlugin implements ParserPlugin {

    @Override public String id() { return "builtin.media"; }
    @Override public String name() { return I18n.t("内置媒体解析"); }
    @Override public String version() { return "5.5"; }
    @Override public int priority() { return 0; }

    @Override public boolean match(String url) {
        return MediaParser.isBuiltinMediaUrl(url);
    }

    @Override public MediaParser.Result parse(String url) throws Exception {
        return MediaParser.parseBuiltin(url);
    }
}
