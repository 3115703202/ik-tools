# IK工具箱 5.5.76 验收报告

- 版本：5.5.76 / versionCode 417
- 构建时间：2026-12-13
- APK：`IK工具箱-5.5.76.apk` / `IK-5.5.76.apk`
- 大小：40,024,908 bytes
- MD5：`82a12af3f8799cd73e03fa7863290396`
- SHA-256：`54ca062eaa09daccd36009037dce61018aa0d402a0eb65cf5397384aca0fa3eb`
- 构建命令：`JAVA_HOME=/home/user/.jdk17/jdk17 ANDROID_HOME=/home/user/.android-sdk GRADLE_USER_HOME=/tmp/ik-gradle-home /home/user/.gradle/wrapper/dists/gradle-9.3.1-all/9ot9r568e8zfvvd4mn8rbu1j0/gradle-9.3.1/bin/gradle assembleRelease`

## 一、本轮需求

1. 修复 3D 壁纸陀螺仪上下、左右跟随反向的问题。
2. 开发者入口接入既有本地管理后台、云端运营后台和本机服务器/传输入口，不再放游戏网页。

## 二、源码实现点

| 文件 | 实现内容 |
|---|---|
| `src/com/roomarchive/server/IKWallpaperService.java` | 修正世界坐标到相机坐标的 R^T 行索引：`[0,3,6]`、`[1,4,7]`、`[2,5,8]`，避免姿态矩阵转置写错造成左右/俯仰反向。 |
| `src/com/roomarchive/server/IKWallpaperService.java` | 保留星野、网格、线框立方体的独立三维坐标与透视投影；传感器不可用时停留在默认视角。 |
| `kt/com/roomarchive/server/ui/MineScreen.kt` | 开发者面板改为本地管理后台、云端运营后台、本地服务器、局域网传文件；本地后台通过既有 `BrowserActivity` 后台模式打开。 |
| `kt/com/roomarchive/server/ui/MineScreen.kt` | 云端后台读取当前私有云地址并打开 `/admin`；地址未同步时提示联网。 |
| `build.gradle.kts` | 版本升到 `5.5.76`，versionCode `417`。 |

## 三、自动回归与校验

- `assembleRelease` 退出码 0，Release APK 生成成功；仅有既有 Kotlin/Java deprecation warning。
- `aapt dump badging` 显示：`package='com.roomarchive.server' versionCode='417' versionName='5.5.76'`。
- APK 内已检索到 `本地管理后台`、`云端运营后台`、`开发者 · 后台与服务器` 字符串。
- CDN 下载回读：40,024,908 bytes，MD5 `82a12af3f8799cd73e03fa7863290396`，SHA-256 与本地一致。
- 既有插件清单签名链路未改动；世界大战 9.21.0 条目保持 `catalogVersion 63`。

## 四、已知限制

1. 云端 VM 没有 Android 真机、陀螺仪和旋转向量传感器，锁屏壁纸实际姿态方向、低端机功耗与帧率需在真机复核。
2. 不同 ROM 的动态壁纸回调、锁屏传感器可用性和横竖屏自然方向可能存在差异；若真机仍有轴系反向，需要按设备自然方向补充 remap。
3. 云端运营后台密码由服务端配置；本地开发者密码与线上后台密码相互独立。
4. 实时变声器音频路由、魔方齿轮/三角模式等历史支线未在本版本内打包修复。

## 五、发布链接

- CDN APK：`https://aka.doubaocdn.com/s/HUUdQ2GXyN`
- GitHub Release：`https://github.com/3115703202/ik-tools/releases/tag/5.5.76`
- GitHub 源码：`https://github.com/3115703202/ik-tools`
- GitHub Pages：`https://3115703202.github.io/ik-tools/`
