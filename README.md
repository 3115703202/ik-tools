# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.87 / versionCode 330 |
| APK 直链 | https://aka.doubaocdn.com/s/VVvaTB7SNV |
| APK 大小 / MD5 | 44.71 MB / `d52a6b59c92ad84b0464b3e73131d705` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/q4a1QLoCcp |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：链接解析的抖音分支改为本机直解。粘贴分享文案或 v.douyin.com 短链后，本机展开 302、提取作品 ID、读取分享页 `window._ROUTER_DATA`，首次壳页自动带 `ttwid` Cookie 重试；视频取 `play_addr` 的 `playwm` 地址并替换为 `play`，同时把 `watermark=1` 改成 0，得到无水印 MP4；图文按 `images` 数组提取原图，支持逐张保存或打包 ZIP。解析、Cookie 与下载全部只在本机请求，已删除 `api.douyin.wtf` 与 `lz0.qaiu.top` 的调用。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
