# ParserPlugin 插件说明（5.5.0）

第 6 步只做解析插件协议，不做插件市场。插件负责把分享链接转换成 `MediaParser.Result`，不接触 Cookie、账号、下载内核，也不能绕过宿主直接写文件。

## 接口

```java
package com.roomarchive.server;

public interface ParserPlugin {
    String id();                 // 稳定标识，如 com.example.parser
    String name();
    String version();
    default int priority() { return 10; } // 越大越先尝试，内置固定 0
    boolean match(String url);   // 只做 host / 前缀判断，别发网络请求
    MediaParser.Result parse(String url) throws Exception;
}
```

`parse` 返回 `null` 表示交给下一个解析器；抛异常表示认领但失败，注册中心会记录错误并继续尝试内置解析器。

## 编译

插件是普通 Android library / Java 库，需要把宿主 APK 作为 `compileOnly` 依赖，或者只引用 `ParserPlugin`、`MediaParser.Result` 这两个类的签名。最终产物可以是 `.jar`（含 `classes.dex`）或 `.apk`。

```bash
# 示例：javac + d8
javac -source 17 -target 17 -cp ik50-release.apk -d out ExamplePlugin.java
d8 --lib $ANDROID_HOME/platforms/android-34/android.jar --output plugin.jar $(find out -name '*.class')
```

## 导入与边界

- 入口：网盘解析 → 解析插件 → 导入 `.apk / .jar`。
- 插件复制到应用私有 `files/parser_plugins`，并置为只读后再交给 `DexClassLoader`。
- 外部插件与主程序同进程、同权限运行；只导入可信文件。导入页会明确提示这一点。
- 启停、删除、重新加载都在插件页完成；不做在线市场，不自动下载。
- 本版不提供 native 下载引擎；HLS 由 Java `MediaDownloader.Hls` 处理，普通 HTTP/Range 由 `PanDownloader` 多线程处理。`NativeEngineSlot` 只做能力探测和回退。
