# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.86 / versionCode 329 |
| APK 直链 | https://aka.doubaocdn.com/s/jUXr2oSjP1 |
| APK 大小 / MD5 | 44.69 MB / `14e6a841d1178b0bbe4d0afdf755ecd5` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/cBm7i41AIH |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：模拟通话用 PhoneAccount + TelecomManager 真注册系统通话账号，来电交给系统电话界面；检查更新与下载重做为整页 Compose 液态玻璃更新中心；3D 枪战与世界大战解除强制横竖屏，改 FULL_SENSOR 并补转屏淡入与 IKResize 重排；玩机指令从 36 条扩到 66 条，新增显示/系统/网络/电池/应用共 30 条 settings 白名单指令，全部支持回读、快照、撤销与一键还原。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
