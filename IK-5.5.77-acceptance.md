# IK工具箱 5.5.77 验收报告

- 版本：5.5.77 / versionCode 418
- 构建时间：2026-12-13
- APK：`IK工具箱-5.5.77.apk` / `IK-5.5.77.apk`
- 大小：40,025,320 bytes
- MD5：`fd361cde91bdfbfe1a2609c4ef9ac8ff`
- SHA-256：`f2d04dc9fd1bb98bb514020617f22587db7354e206616646edbc5b6788a232be`
- 构建命令：`JAVA_HOME=/home/user/.jdk17/jdk17 ANDROID_HOME=/home/user/.android-sdk GRADLE_USER_HOME=/tmp/ik-gradle-home /home/user/.gradle/wrapper/dists/gradle-9.3.1-all/9ot9r568e8zfvvd4mn8rbu1j0/gradle-9.3.1/bin/gradle assembleRelease`

## 一、本轮需求

修复安装器安装其他第三方应用时静默安装报错的问题；保留免 root、不刷模块，失败时提供系统安装器兜底。

## 二、源码实现点

| 文件 | 实现内容 |
|---|---|
| `src/com/roomarchive/server/ShizukuManager.java` | 移除 `-i` 安装者归属参数；目标用户改为 `currentUser()`；APK 先流传到 `/data/local/tmp` 再 `pm install`；安装结束清理临时文件。 |
| `src/com/roomarchive/server/ShizukuManager.java` | 新增 `pushFileToShellTemp`，把应用私有目录中的 APK 流到特权 shell 可读写临时目录，避免私有目录/SELinux 读取失败。 |
| `src/com/roomarchive/server/InstallerActivity.java` | Root 静默安装补充 `-t`；Shizuku 静默失败后弹框，可改用系统安装器。 |
| `src/com/roomarchive/server/InstallerActivity.java` | 错误翻译补充低版本系统、ABIS 不匹配、用户限制、空间不足等场景。 |
| `build.gradle.kts` | 版本升到 `5.5.77`，versionCode `418`。 |

## 三、自动回归与校验

- `assembleRelease` 退出码 0，Release APK 生成成功；仅有既有 Kotlin/Java deprecation warning。
- `aapt dump badging` 显示：`package='com.roomarchive.server' versionCode='418' versionName='5.5.77'`。
- CDN 下载回读：40,025,320 bytes，MD5 `fd361cde91bdfbfe1a2609c4ef9ac8ff`，SHA-256 与本地一致。
- 源码检索确认安装命令不再写死 `--user 0`，也不再向 Shizuku 安装命令传入 `-i` 安装者包名。
- 既有插件清单签名链路未改动；世界大战 9.21.0 条目保持 `catalogVersion 63`。

## 四、已知限制

1. 云端 VM 没有 Android 真机、Shizuku shell 和真实安装会话，第三方 APK 真机静默安装结果仍需手机复核。
2. 拆分 APK（base + config split）未在单包链路内自动合并；遇到 split 包请使用系统安装器或对应拆分包流程。
3. 部分 ROM 可能仍要求允许未知来源、工作资料安装权限或 Play Protect 确认；这些属于系统限制，不是 IK 包名拦截。

## 五、发布链接

- CDN APK：`https://aka.doubaocdn.com/s/OnWTwMDgUd`
- GitHub Release：`https://github.com/3115703202/ik-tools/releases/tag/5.5.77`
- GitHub 源码：`https://github.com/3115703202/ik-tools`
- GitHub Pages：`https://3115703202.github.io/ik-tools/`
