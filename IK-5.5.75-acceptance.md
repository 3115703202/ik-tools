# IK工具箱 5.5.75 验收报告

- 版本：5.5.75 / versionCode 416
- 构建时间：2026-12-13
- APK：`IK工具箱-5.5.75.apk`
- 大小：40,023,632 bytes
- MD5：`544c46e2ec34875bfbc50e514de05306`
- SHA-256：`7697f9a11591a75401bc9de651f85aebca89e1fbb0a625c45eff9c63faed8b0f`
- 构建命令：`JAVA_HOME=/home/user/.jdk17/jdk17 ANDROID_HOME=/home/user/.android-sdk GRADLE_USER_HOME=/tmp/ik-gradle-home /home/user/.gradle/wrapper/dists/gradle-9.3.1-all/9ot9r568e8zfvvd4mn8rbu1j0/gradle-9.3.1/bin/gradle assembleRelease --offline --no-daemon --exclude-task lintVitalAnalyzeRelease --exclude-task lintVitalReportRelease`

## 一、本轮需求

1. 将动态壁纸改成手机姿态与真实三维场景同步转动的版本。
2. 保留免 root、不刷模块；不依赖第三方壁纸引擎。
3. 修复旧版位图反向平移造成的假 3D 问题。

## 二、源码实现点

| 文件 | 实现内容 |
|---|---|
| `src/com/roomarchive/server/IKWallpaperService.java` | 星野点、地面网格、线框立方体使用独立三维坐标；旋转向量经姿态矩阵转置后做透视投影。 |
| `src/com/roomarchive/server/IKWallpaperService.java` | 优先使用 `TYPE_GAME_ROTATION_VECTOR`，其次 `TYPE_ROTATION_VECTOR`；传感器不可用时保持默认视角，不再把纯陀螺仪作为绝对姿态来源。 |
| `src/com/roomarchive/server/IKWallpaperService.java` | 修正星点绘制颜色；相机坐标按屏幕方向投影，桌面滑动不再主动平移场景。 |
| `src/com/roomarchive/server/WallpaperActivity.java` | 3D 壁纸入口拉起系统动态壁纸选择器，选择「IK 3D 壁纸」启用。 |
| `build.gradle.kts` | 版本升到 `5.5.75`，versionCode `416`。 |

## 三、自动回归与校验

- `assembleRelease` 退出码 0，Release APK 生成成功。
- `aapt dump badging` 显示：`package='com.roomarchive.server' versionCode='416' versionName='5.5.75'`。
- APK 内已检索到 `IKWallpaperService` 服务类与内部 `IKEngine`。
- CDN 下载回读：40,023,632 bytes，MD5 `544c46e2ec34875bfbc50e514de05306`，SHA-256 与本地一致。
- 既有插件清单签名链路未改动；世界大战 9.21.0 条目保持 `catalogVersion 63`。

## 四、已知限制

1. 云端 VM 没有 Android 真机、陀螺仪和旋转向量传感器，无法完成锁屏壁纸实际姿态同步、低端机功耗与帧率回归。
2. 不同 ROM 的动态壁纸回调、锁屏传感器可用性和横竖屏自然方向可能存在差异；真机若视角方向相反，需要按设备方向补充轴系修正。
3. 本轮只改造壁纸链路；实时变声器音频路由、魔方齿轮/三角模式等历史支线未在本版本内打包修复。

## 五、发布链接

- CDN APK：`https://aka.doubaocdn.com/s/lTdTgWjzqN`
- GitHub Release：`https://github.com/3115703202/ik-tools/releases/tag/5.5.75`
- GitHub 源码：`https://github.com/3115703202/ik-tools`
- GitHub Pages：`https://3115703202.github.io/ik-tools/`
