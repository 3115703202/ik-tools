# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.3.0 / versionCode 339 |
| APK 直链 | https://aka.doubaocdn.com/s/Pc1KHn1S3D |
| APK 大小 / MD5 | 72.31 MB / `e4b8b82a50857d39b610ec0eaa18988b` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/I4vmtQ8sjW |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：网盘下载第 4 步，补齐蓝奏、蓝奏优享、小飞机、城通。蓝奏优享接入独立 apix 协议，支持目录递归、AES 签名与 302 取链；蓝奏经典版补 WebView 兜底和文件名识别；小飞机保存真实 userId，下载签名不再写死 null，并加 3 组 UA 轮换和 403/409 重试；城通只做 `/f/` 单文件，`/d/` 目录明确拒绝。网盘账号中心扩到 12 平台，仍只做官方网页登录、不保存密码，会话用 Android Keystore AES-GCM 加密。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
