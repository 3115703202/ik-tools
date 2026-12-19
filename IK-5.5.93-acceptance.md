# IK工具箱 5.5.93 验收报告（versionCode 434）

生成日期：2026-12-20

## 一、本版改了什么

### 1. 手机控手机：投屏从「抓图」换成「视频流」
| 项 | 5.5.92 | 5.5.93 |
|---|---|---|
| 取画面方式 | 每帧 `screencap -p` → PNG 整张回传 | 对方 `screenrecord` 吐 H.264，本机 MediaCodec 硬解到 Surface |
| 帧率 | 3~5 fps（受 PNG 编码 + 回传限制） | 20 fps 上下（受网络与解码影响） |
| 拖动跟手 | 松手才发一次 swipe | 同前，但画面回得快，视觉上跟手 |
| 失败兜底 | 连续 8 次取帧失败重连 3 轮 | 视频流 5 秒无首帧或断流 → 自动回退逐帧；逐帧再走原来的重连逻辑 |

实现要点：
- `AdbRemote.openBinaryStream()`：新增长连接二进制流通道，ack 照发，数据回调不落内存整段缓存。
- `RemoteStream`：Annex-B 起始码切 NAL；SPS/PPS 到齐才 configure；只喂 IDR/非 IDR 图像帧；解码满 180 秒（screenrecord 时限）自动重开一条继续播。
- 编码尺寸 `encodeSize()`：长边 ≤1280、按 16 对齐，1080×2400 手机会编成 576×1280。
- 触摸坐标：视频流模式按 SurfaceView 实际显示矩形换算，缩放三档同时生效。

### 2. 虚拟机：桌面图标（免安装直达）
- 新增 `Shortcuts.install()`：Android 8+ 用 `ShortcutManager.requestPinShortcut`，7.x 用 `INSTALL_SHORTCUT` 广播。
- 图标 Intent 用 `iksandbox://open?pkg=…&cls=…`，`SandboxEntryActivity` 同时支持 extra 和 data 两种入口。
- 导入 APK / 从已装应用导入后主动询问是否建图标；列表每行加「建桌面图标」按钮。

### 3. 官网一致性
- 首页 OTA 注释、`.ver`、DOWNLOAD 标题、包体大小、MD5、版本日志条数、Release 链接全部对齐 5.5.93 / 434。
- 清掉上一版遗留的 5.5.85 的 MD5 与大小、5.5.88 的直链说明。

## 二、产物
- APK：IK-5.5.93.apk，40,339,605 字节，MD5 `94921aefe5a41e2ee8c060729400ab98`
- 签名：`CN=Android Debug`，SHA-256 `4018e1d2…b2598`（与 5.5.92 同一证书，覆盖安装保留数据）
- CDN：https://aka.doubaocdn.com/s/oENHYTARtj
- 版本：434 / 5.5.93，minSdk 24 / targetSdk 33

## 三、还没解决的
- 云端中转：Altare（altare.app）已停服，`us-dal02.altare.global:25223` 仍 503，属平台侧维护，未改 `cloud.json`。
- 视频流需要对方系统 `screenrecord` 可用（Android 4.4+ 自带），个别魔改 ROM 删了该命令会自动回退逐帧。
- 沙箱仍不支持多进程与 native 重定向，带 .so 的包多数起不来（会在弹窗里写明原因）。
