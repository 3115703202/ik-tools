# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 81 个入口 / 82 项功能。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.4 / versionCode 345 |
| APK 直链 | https://aka.doubaocdn.com/s/H13SCUZXHV |
| APK 大小 / MD5 | 72.35 MB / `1db4646aea7d4ee9ebb7b5bfa38f08e3` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/FZVqmhjluz |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：网盘登录页改为电脑版。账号中心内置登录 WebView 与网盘分享页统一使用桌面 Chrome UA，手机 UA 下夸克 / UC / 百度等站点会跳「下载 App」精简页而不渲染官方登录框，切到桌面 UA 后才显示扫码 / 账号登录。官网版本历史同步到 5.0.0–5.5.4 共 102 条。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
