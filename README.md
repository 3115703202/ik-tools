# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.79 / versionCode 322 |
| APK 直链 | https://aka.doubaocdn.com/s/oKKx5RpgF2 |
| APK 大小 / MD5 | 44.46 MB / `99a2509430f17698e6cd90ec99869dd5` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/5wFCtyadIc |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：本地 AI 修复 read interrupted 并改逐字符流式可中止；浏览器后台改为关于页隐藏入口、密码可改、连错锁定；黑客系统恢复直接输命令并内置纯模拟文件系统；补齐 23 个功能图标；AI 拍照修 9 处；世界大战「作战指挥台」UI 3.0 与地图性能优化，新增全线进攻；恢复官网 OTA 标记，修复反复弹更新。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
