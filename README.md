# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.88 / versionCode 331 |
| APK 直链 | https://aka.doubaocdn.com/s/Y440NxiTyD |
| APK 大小 / MD5 | 45.73 MB / `f0eac85b0c570e91c6f8e91abed7a140` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/lflrfgYtJs |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：修复审计发现的确定性问题。下载中心改读官网 OTA / version.txt 最新直链，移除 403 旧地址并替换穿透内核旧链；网络测速换可用 CDN 并校验 HTTP 200/206，失败不再显示 0.0 Mbps 完成；补 `READ_CONTACTS`，模拟通话可从通讯录选人；翻译改 MyMemory 优先、Google/Lingva 兜底并缓存；物流改本地号段识别，删掉缺 key 的自动识别；更新兜底同步到 v5.0.88 / 331。抖音本机直解链路保持不变。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
