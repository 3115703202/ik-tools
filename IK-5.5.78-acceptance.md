# IK工具箱 5.5.78 验收报告

- 版本：5.5.78 / versionCode 419
- 构建时间：2026-12-13
- APK：`IK工具箱-5.5.78.apk` / `IK-5.5.78.apk`
- 大小：40,028,792 bytes
- MD5：`c1f07b14ecfb1ac0b7f6a5bdd02d680e`
- SHA-256：`b456d00a5a3f5f9085c01797b6077ef1e91bf639051894101855f6f73f27ca49`
- 构建命令：`JAVA_HOME=/home/user/.jdk17/jdk17 ANDROID_HOME=/home/user/.android-sdk GRADLE_USER_HOME=/tmp/ik-gradle-home /home/user/.gradle/wrapper/dists/gradle-9.3.1-all/9ot9r568e8zfvvd4mn8rbu1j0/gradle-9.3.1/bin/gradle assembleRelease`

## 一、本轮需求

支持从相册或文件导入图片，把图片生成可跟随手机陀螺仪姿态的真实 3D 动态壁纸；同时补齐公告正文字段兼容。

## 二、源码实现点

| 文件 | 实现内容 |
|---|---|
| `src/com/roomarchive/server/WallpaperActivity.java` | 新增「导入图片生成 3D 壁纸」入口；选择 `ACTION_OPEN_DOCUMENT`，失败回退 `ACTION_GET_CONTENT`；图片压缩到 720px 长边后写入私有目录；提供原图/暗化/模糊+暗化效果和清除自定义素材入口。 |
| `src/com/roomarchive/server/IKWallpaperService.java` | 读取私有目录 `wallpaper/custom3d.jpg`；按 14×22 网格把图片纹理映射到三维面片，按亮度缓存前后起伏；旋转向量姿态矩阵驱动透视投影；无素材时保留默认星野、网格和线框立方体。 |
| `src/com/roomarchive/server/NoticeCenter.java` | 公告正文兼容 `message`、`body`、`content` 三种字段。 |
| `kt/com/roomarchive/server/ProfileCenterActivity.kt` | 个人中心壁纸入口说明更新为「默认 / 自定义 / 图片 3D」。 |
| `src/com/roomarchive/server/Tools.java` | 工具列表壁纸说明同步为「默认 / 自定义 / 图片 3D」。 |
| `build.gradle.kts` | 版本升到 `5.5.78`，versionCode `419`。 |

## 三、自动回归与校验

- `assembleRelease` 退出码 0，Release APK 生成成功；仅有既有 Kotlin/Java deprecation warning。
- `aapt dump badging` 显示：`package='com.roomarchive.server' versionCode='419' versionName='5.5.78'`。
- CDN 下载回读：40,028,792 bytes，MD5 `c1f07b14ecfb1ac0b7f6a5bdd02d680e`，SHA-256 与本地一致。
- 自定义壁纸素材保存在应用私有目录；壁纸服务重启、隐藏/显示后会按文件修改时间重新加载。
- 既有插件清单签名链路未改动；世界大战 9.21.0 条目保持不变。

## 四、已知限制

1. 云端 VM 没有 Android 真机、陀螺仪/旋转向量传感器和真实壁纸会话，图片 3D 跟随、锁屏显示和低端机长局帧率仍需手机复核。
2. 图片起伏由亮度估算，不是真实深度相机建模；复杂画面只能形成视觉视差。
3. 拆分 APK（base + config split）未在安装器单包链路内自动合并；遇到 split 包请使用系统安装器或对应拆分包流程。
4. 部分 ROM 可能仍要求未知来源、工作资料安装权限或 Play Protect 确认；这些属于系统限制。

## 五、发布链接

- CDN APK：`https://aka.doubaocdn.com/s/z6qdvicJLo`
- GitHub Release：`https://github.com/3115703202/ik-tools/releases/tag/5.5.78`
- GitHub 源码：`https://github.com/3115703202/ik-tools`
- GitHub Pages：`https://3115703202.github.io/ik-tools/`
