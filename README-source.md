# IK工具箱 5.5.21 轻量插件版源码

- versionCode 362 / versionName 5.5.21 / targetSdk 33 / minSdk 24
- 本体只保留主壳与小资源，大资源在 `files/plugins/<id>/` 按需下载
- 构建：`./build.sh`，或 `gradle assembleRelease --no-daemon`
- 5.5.21：默认访问密码回退；起始页 11 个站点入口保持正常可点，内部入口改为静默长按序列
- APK：`build/outputs/apk/release/ik50-release.apk`
- 插件说明见 `PLUGINS.md`

## 目录

- `src/`、`kt/`：Java / Kotlin 源码
- `res/`、`assets/`：本体资源（assets 只留白名单）
- `libs/`：液态玻璃、TFLite、Kotlin、jsch 等依赖
- `keystore/`：签名材料，发布包与历史版本同签名
- `PLUGINS.md`：8 个扩展包的 id、大小、MD5、CDN

## 注意

- 扩展包下载/解压逻辑在 `src/com/roomarchive/server/PluginManager.java`，入口在 `PluginCenterActivity.java`
- `llama-cli` 仍在 `lib/arm64-v8a/libllama-cli.so`，不要改成 zip 插件
- 旧 `build.sh` 已替换为 Gradle 构建，旧手工脚本不再维护
