# IK工具箱 5.5.38 轻量插件版源码

- versionCode 379 / versionName 5.5.38 / targetSdk 33 / minSdk 24
- 5.5.38：无线调试第一版「手机内 ADB 直连」，不装 Shizuku、不用电脑、不需要 root；系统 6 位配对码完成 TLS 配对，手机内直接执行 adbd shell
- 5.5.37：更新中心「一键检查插件版本」，只比对已安装扩展并支持批量更新；新增「自愿匿名在线统计」开关，默认关闭
- 5.5.36：世界大战第一轮止血（跨海、宣战、叛军、时代、铁人、工兵资源、回放分步）
- 构建：`./build.sh`，或 `gradle assembleRelease --no-daemon`
- APK：`build/outputs/apk/release/ik50-release.apk`
- 插件说明见 `PLUGINS.md`

## 目录

- `src/`、`kt/`：Java / Kotlin 源码
- `res/`、`assets/`：本体资源（assets 只留白名单）
- `libs/`：液态玻璃、TFLite、Kotlin、Conscrypt、ADB 配对原生库等依赖
- `keystore/`：签名材料，发布包与历史版本同签名
- `PLUGINS.md`：扩展包 id、大小、MD5、CDN

## 5.5.38 新增代码

- `src/com/roomarchive/server/AdbPairingContext.java`：SPAKE2 / AES-GCM JNI 包装
- `src/com/roomarchive/server/AdbPairingClient.java`：TLS 1.3 配对协议
- `src/com/roomarchive/server/AdbTlsClient.java`：ADB over TLS 与 shell
- `src/com/roomarchive/server/AdbKey.java`：ADB 密钥、自签名证书、TLS 上下文
- `src/com/roomarchive/server/LocalAdbActivity.java`：手机内 ADB 工作台
- `libs/adb-pair/`：`libadb.so`（arm64-v8a / armeabi-v7a）
- `libs/ext/conscrypt/`：`classes.jar` 与 `libconscrypt_jni.so`（arm64-v8a / armeabi-v7a）

## 注意

- 无线调试只支持 Android 11+；拿到的是 adbd `shell` 用户，不是 root
- 扩展包下载/解压逻辑在 `src/com/roomarchive/server/PluginManager.java`
- 在线统计开关在 `src/com/roomarchive/server/Presence.java`
- `llama-cli` 仍在 `lib/arm64-v8a/libllama-cli.so`，不要改成 zip 插件
