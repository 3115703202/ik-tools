# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 81 个入口 / 82 项功能。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.6 / versionCode 347 |
| APK 直链 | https://aka.doubaocdn.com/s/VcbPvwDVpW |
| APK 大小 / MD5 | 72.37 MB / `f9937c2644678f184a65e8d08e76425e` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/dWuNfO7uIe |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：网盘解析补完与可切换下载内核。下载中心可在 IK 分片 / 兼容单线程之间切换；网盘分享默认应用内打开并抓动态直链；新增阿里云盘、天翼云盘、腾讯微云、沃盘、PikPak 识别；123 / 百度 / 115 / 迅雷支持文件夹递归和批量下载；媒体解析补 TikTok / YouTube / Instagram / X / Facebook / Vimeo 通用兜底。官网版本历史同步到 5.0.0–5.5.6 共 104 条。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照（5.5.5 基线；5.5.6 的下载内核、网盘递归与直链捕获改动以完整源码包为准）。
- 5.5.6 完整源码包：https://aka.doubaocdn.com/s/t3oVhJ9Uaz
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
