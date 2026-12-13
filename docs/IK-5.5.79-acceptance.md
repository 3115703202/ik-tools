# IK工具箱 5.5.79 验收报告

## 一、构建结果

- 版本：5.5.79
- versionCode：420
- 构建命令：`assembleRelease`
- 构建状态：BUILD SUCCESSFUL
- APK 路径：`build/outputs/apk/release/ik50-release.apk`
- 分发副本：`IK-5.5.79.apk`、`IK工具箱-5.5.79.apk`
- 大小：40,029,696 bytes
- MD5：`64f2722b320f3fe2d1069436db16db26`
- SHA-256：`233b7ff18a521b077bf4d92146336acb3db565e1d58a4c93e1f4e6ee2a6f1b7f`
- ABI：`arm64-v8a`、`armeabi-v7a`
- minSdk：24，compileSdk：36

## 二、本轮代码改动

### 1. 3D 壁纸服务（`IKWallpaperService.java`）

- 新增陀螺仪姿态低通平滑字段：`smoothRotation`、`smoothReady`、`smoothTick`。
- `smoothSensorRotation()` 先以 0.25 权重融合原始姿态矩阵；每 30 帧回正一次原始矩阵，防止长期平滑累积漂移。
- 三维投影统一使用平滑后的矩阵。
- 背景渐变 `Shader` 按画布宽高缓存复用，避免每帧重复创建 `LinearGradient`。
- 自定义图片改为按屏幕比例 contain 对齐，背景矩形与三维面片使用同一画面比例，修复横/竖图背景和网格边缘错位。

### 2. 壁纸图片导入（`WallpaperActivity.java`）

- 修复图片解码后临时位图未释放的问题：缩放返回新位图时回收原解码位图；处理失败时也回收原图。
- 保留原图、暗化 25%、模糊 + 暗化三种素材效果。

### 3. 安装器（`InstallerActivity.java`）

- 启动时清理缓存目录中历史残留的 `外部导入_*.apk`。
- 保留第三方 APK 同包名提示、签名冲突翻译、降级提示、空间不足、架构不匹配和未知来源权限兜底。

## 三、链路核验

- 本地 Release APK 已通过 aapt 校验：包名 `com.roomarchive.server`，versionCode `420`，versionName `5.5.79`。
- CDN APK 已下载回读：大小 `40,029,696` bytes，MD5 `64f2722b320f3fe2d1069436db16db26`，与本地一致。
- `latest.json`、`notice.json` 已同步根目录与 `docs/` 镜像，JSON 解析通过。

## 四、尚未在云端闭环的事项

1. 云端 VM 无 Android 真机、陀螺仪/旋转向量传感器和真实壁纸会话，图片跟随方向、锁屏显示、低端机长局帧率与功耗仍需手机复核。
2. 图片起伏由亮度估算，不是真实深度相机建模；复杂人物/建筑画面只能形成视觉视差。
3. 拆分 APK（base + config split）仍需系统安装器或对应拆分包流程。
4. 实时变声器在缺少 `MODIFY_AUDIO_ROUTING` 的 ROM 上仍受免 root 边界限制。
