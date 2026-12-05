# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.1.2 / versionCode 335 |
| APK 直链 | https://aka.doubaocdn.com/s/JFEbOAubZW |
| APK 大小 / MD5 | 72.28 MB / `92f0732be12d269cf18ebea7fb1be40b` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/wP3TR7Vynn |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：安装器「从外部导入」不再把第三方 APK 误判为 IK 本体，同包名/签名冲突会明确提示并可跳系统卸载；Shizuku / Root / 普通安装的失败原因统一翻成中文可执行提示。网盘解析完成第 0 步重构：`PlatformResolver` + 统一模型 + 7 个平台适配器，旧 `Result` / `Item` 与现有调用面保留，解析行为不变。更新兜底同步 v5.1.2 / 335，修复官网 OTA 停在 v5.0.88 / 331 导致旧版检查更新误报「已是最新」。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。源码包：https://aka.doubaocdn.com/s/6U4cVehbfV
