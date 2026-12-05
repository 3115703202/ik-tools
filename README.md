# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 81 个入口 / 82 项功能。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.2 / versionCode 343 |
| APK 直链 | https://aka.doubaocdn.com/s/s4Vg2zR6s7 |
| APK 大小 / MD5 | 72.35 MB / `b35472750056cdfcd1f641621323e9f2` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/hZPgRxU6ve |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：全量文本校对与版本口径统一。修正 AI 拍照页“小艺”、物体识别“退出上帝”和尺寸重复、指南针“8 字”、视频/ZIP 重复提示、壁纸服务名空格等文案；工具描述统一中英文空格与 Wi-Fi 写法；本地 AI 补齐四个 GGUF 模型；官网版本历史补齐到 5.0.0–5.5.2 共 100 条，修正 7 个误标条目并补回 48 个缺失版本号。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
