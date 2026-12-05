# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.81 / versionCode 324 |
| APK 直链 | https://aka.doubaocdn.com/s/kGmyVdCkq1 |
| APK 大小 / MD5 | 44.46 MB / `d5c53102a27593e8ac7d428b1bd670c6` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/LBG29Vpp4w |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：世界大战覆盖层拆层——箭头/国名/围城与军团徽标分到两张离屏画布，静态层只在相机、战局或每 12 天变化时重排，军团徽标每 tick 轻量更新；3200 档每日覆盖层重绘约 4.9ms→0.6ms，6000 档约 5.4ms→1.1ms；拖拽/缩放仍只做贴图。3D 枪战开始页作战终端化、设置折叠抽屉、HUD 重新分区。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
