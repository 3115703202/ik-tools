# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.4.0 / versionCode 340 |
| APK 直链 | https://aka.doubaocdn.com/s/38soBNgRlR |
| APK 大小 / MD5 | 72.34 MB / `bd0e5565a7992ab484645fe83a671310` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/9gJRV9V6Gp |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：媒体解析第 5 步，补齐小红书、B站、快手、微博、AcFun、Pixiv。小红书读取笔记 SSR 图集和视频并保留 xsec_token；B站走 view + playurl，DASH 音视频下载后自动合轨；快手兼容掌上页 INIT_STATE 的 mainMvUrls / coverUrls；微博走 statuses/show，图片取 pics.large，视频优先 720P；AcFun 读取 pageInfo 的 ksPlayJson，支持明文 HLS；Pixiv 读取插画原图和页数。抖音补隐藏 WebView 兜底和 motionUrl 动图，HTTP 失败时钩住详情 XHR/fetch。统一媒体下载器支持图片逐张保存、图文 ZIP、Referer/UA 和 DASH 合轨。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
