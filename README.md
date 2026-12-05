# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.5.1 / versionCode 342 |
| APK 直链 | https://aka.doubaocdn.com/s/A5zy2QJg2D |
| APK 大小 / MD5 | 72.35 MB / `bb2d51340c2e7108bd7181df2ff2bc71` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/edgAoGFQw1 |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：入口合并。上帝模式不再单独占工具入口，直接并进「物体识别」；识别页底部新增「上帝模式」开关，打开后在同一路相机和同一套本机 TFLite 模型上显示全屏 HUD（准星/网格/地平线/刻度），临时隐藏状态栏与导航栏，关闭恢复原系统 UI。移除重复的 godmode Tool、Manifest Activity 和旧页面类，相机、模型、识别框、暂停/翻转/关闭逻辑不变。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。