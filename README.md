# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.2.0 / versionCode 338 |
| APK 直链 | https://aka.doubaocdn.com/s/MosKjuIQs8 |
| APK 大小 / MD5 | 72.31 MB / `c7b38fc62c130a9d6f9faea15f27dae5` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/HmMw549q9k |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：网盘下载第 3 步，补齐百度、115、迅雷、光鸭、139 五个平台。五平台接入统一识别、目录和取链；百度支持提取码与 `filemetas` 直链，115 走 `share/snap` 与 `share/download`，迅雷使用账号 access token 调 `api-pan`，光鸭使用分享访问令牌，139 使用 AES 请求体与 `mcloud-sign` 签名。网盘账号中心扩到 8 平台，仍只做官方网页登录、不保存密码，会话用 Android Keystore AES-GCM 加密；夸克 / UC 临时转存和下载结束清理保留。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
