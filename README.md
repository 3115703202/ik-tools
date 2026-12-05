# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.83 / versionCode 326 |
| APK 直链 | https://aka.doubaocdn.com/s/o5nJKxV4kz |
| APK 大小 / MD5 | 44.49 MB / `105c3f485f1e65714e1e44e44c0e3596` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/L9KzQpW1S7 |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：3D 枪战 UI 4.0。开始页改为战术终端视觉，模式改成 2 列编号矩阵、60 秒挑战通栏，设置收进全屏抽屉并独立滚动；底部补四格操作说明，透视网格加深；局内 HUD 重排为分段血条、中央暂停、右上弹药与紧凑比分，开镜/跳跃/换弹/蹲下改为 2×2 方阵；适配 360/390 窄屏与左手模式。只动 3D 枪战界面，世界大战逻辑未改。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
