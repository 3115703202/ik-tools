# IK工具箱 5.5.37 轻量插件版源码

- versionCode 378 / versionName 5.5.37 / targetSdk 33 / minSdk 24
- 5.5.37：更新中心新增「一键检查插件版本」，只比对已安装扩展并支持批量更新；新增「自愿匿名在线统计」开关，默认关闭，开启才上报并显示在线总人数，关闭即停且隐藏人数
- 5.5.36：世界大战第一轮止血（跨海、宣战、叛军、时代、铁人、工兵资源、回放分步）
- 5.5.35：更新中心标题折行修复，OTA 多源顺序与内置兜底
- 构建：`./build.sh`，或 `gradle assembleRelease --no-daemon`
- APK：`build/outputs/apk/release/ik50-release.apk`
- 插件说明见 `PLUGINS.md`

## 目录

- `src/`、`kt/`：Java / Kotlin 源码
- `res/`、`assets/`：本体资源（assets 只留白名单）
- `libs/`：液态玻璃、TFLite、Kotlin、jsch 等依赖
- `keystore/`：签名材料，发布包与历史版本同签名
- `PLUGINS.md`：扩展包 id、大小、MD5、CDN

## 注意

- 扩展包下载/解压逻辑在 `src/com/roomarchive/server/PluginManager.java`，入口在 `PluginCenterActivity.java`
- 在线统计开关在 `src/com/roomarchive/server/Presence.java`，入口在 `PrivacyCheckActivity`
- `llama-cli` 仍在 `lib/arm64-v8a/libllama-cli.so`，不要改成 zip 插件
- 旧手工构建脚本不再维护，统一走 Gradle
