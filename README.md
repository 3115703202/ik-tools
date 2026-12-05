# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 81 个入口 / 82 项功能。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.5 / versionCode 346 |
| APK 直链 | https://aka.doubaocdn.com/s/2mmIYQ7IUj |
| APK 大小 / MD5 | 72.36 MB / `8ae66c32d894eb124963b5cd451858d4` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/WXC8aod1Wc |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：全功能入口冲突审计与合并。个人中心改成新版玻璃页，移除旧版四栏底部导航与重复收藏页；关于与更新、深色主题、本机自检只留在「我的」页。81 个功能入口核对 ID、名称与 Activity，无重复、无缺失注册。官网版本历史同步到 5.0.0–5.5.5 共 103 条。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
