# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 81 个入口 / 82 项功能。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.8 / versionCode 349 |
| APK 直链 | https://aka.doubaocdn.com/s/7JFFGBXMQc |
| APK 大小 / MD5 | 72.38 MB / `52f2c31c0a6e1be3169e9a8bb522f4b8` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/8VPanQjzmx |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |
| 动态最新清单 | https://fastly.jsdelivr.net/gh/3115703202/ik-tools@main/latest.json |

本版重点：targetSdk 从 29 升到 33，去掉过期 SDK 的 lint 阻断；更新兜底优先读 jsDelivr 动态清单，拿不到才回 5.5.7 稳定包；115 分享命令链可直接识别。上一版下载连接调度重做。默认 16 条连接，可选 8 / 16 / 32；夸克 / 123 / 小飞机 / 蓝奏单任务上限 24，其余平台 16；百度、115、迅雷不再写死 8 条。4 条起步按真实速度爬升，连续几个周期不涨就停；新增全局连接预算默认 64，批量任务不会各自堆满；429/503 全局降速并冷却恢复，单分片退避不占名额。新任务默认 4MB 分片，老任务保留 2MB 分片续传；速度改为真实 MB/s，直链结果页新增 8/16/32 三档连接测速。官网版本历史同步到 5.0.0–5.5.8 共 106 条。

## 仓库内容

- `index.html` / `notice.json` / `version.txt` / `latest.json`：官网静态入口、版本公告与动态兜底清单。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照（5.5.5 基线；5.5.6 / 5.5.7 / 5.5.8 的下载内核、网盘递归、连接调度与动态兜底改动以完整源码包为准）。
- 5.5.8 完整源码包：https://aka.doubaocdn.com/s/yLmFSqUAkv
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
