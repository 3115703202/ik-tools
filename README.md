# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.1.4 / versionCode 337 |
| APK 直链 | https://aka.doubaocdn.com/s/1Sfx4UJzYp |
| APK 大小 / MD5 | 72.30 MB / `e391f736b1624a875bba6cacb91a0737` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/IfFKXu9dTO |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：网盘下载第 2 步。新增「网盘账号」页，支持夸克、UC、123 云盘，多账号、主号切换、单独删除；走官方网页登录，不收集账号密码，会话用 Android Keystore AES-GCM 加密后存本机。解析和下载优先使用主号 Cookie，大文件不再被游客限制卡住；123 用 `localStorage.authorToken` 走 `Authorization: Bearer` 头。夸克 / UC 支持临时转存：在我的网盘建「IK临时转存」目录，转存分享文件、轮询任务、从自己网盘取直链；下载完成 / 失败 / 取消后自动删除临时文件。123 本版接账号直链，临时转存留到下一步。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。源码包：https://aka.doubaocdn.com/s/o6962YNwIf
