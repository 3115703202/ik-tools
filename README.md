# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.85 / versionCode 328 |
| APK 直链 | https://aka.doubaocdn.com/s/3hp3bDVvPF |
| APK 大小 / MD5 | 44.64 MB / `805c58a528e386887525188bbc466ef3` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/5g6P5FoZIt |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：入口与稳定性收尾。个人中心与「我的」页去重；房型库处理 2 条已不可见的 B 站稿件、每条外链加「搜同款」并统一五个平台口径；世界大战换成暖橙作战档案式开始页与暖橙 HUD，低端机自动压像素比、关模糊/动画/粒子、限标签、静态不重复叠层、加 9ms 帧预算，设置可切流畅/均衡；黑客系统代码雨退后台暂停、终端刷新降频；恢复起始页「先点抖音、再点 B站」的管理后台密码入口。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
