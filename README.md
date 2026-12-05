# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.0 / versionCode 341 |
| APK 直链 | https://aka.doubaocdn.com/s/dV0V4fzLMq |
| APK 大小 / MD5 | 72.35 MB / `cd8de579d3712b2343fcc42ffab1011f` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/srEyDfxVkv |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：插件与引擎第 6 步。新增 ParserPlugin 协议和插件注册中心，内置七平台改为统一插件路由；新增“解析插件”页，支持本地导入 .apk / .jar，可启停、删除、重新加载，导入前明确提示同进程同权限风险；不做插件市场、不自动下载。插件只处理链接到媒体结果，不接触 Cookie、账号和下载内核。新增 NativeEngineSlot 引擎槽，只做能力探测与回退，未放置自研 .so 时继续由 Java 多线程、HLS、DASH 合轨接管，BT 未启用。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。