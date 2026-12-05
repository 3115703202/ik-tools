# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.80 / versionCode 323 |
| APK 直链 | https://aka.doubaocdn.com/s/NLwlRLmBNH |
| APK 大小 / MD5 | 44.48 MB / `cba54b9717665de24e8376eb5c4d3baf` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/AWYEz3UBno |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：世界大战地图路径改世界坐标缓存并在相机变换下绘制，世界视角 drawMap 16.24ms→1.8ms；覆盖层改为离屏缓存，只在相机或战局变化时重绘；地图层像素比降到 1.35。3D 枪战开始页重做为作战终端，设置收进折叠抽屉并统一深色控件；局内 HUD 重新分区，开镜/换弹/跳跃/蹲下/手雷/探身不再互相压盖。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
