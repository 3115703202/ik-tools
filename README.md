# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.84 / versionCode 327 |
| APK 直链 | https://aka.doubaocdn.com/s/ptkUk9H32k |
| APK 大小 / MD5 | 44.63 MB / `44d5c3f8a626c3dbdb54ef68f7280eff` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/ut7fmgthNo |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：3D 枪战 UI 5.0。开始页换成全屏战术大厅，写实特遣队员、废弃仓库体积光与暖橙配色；左侧行动 / 装备 / 记录 / 设置，左下行动简报随模式改写，底部七模式横向条与橙色「开始行动」，右下五人小队槽。新增装备 / 记录弹层，局域网面板重排，暂停、结算与局内 HUD 同步暖橙；修复切回 5V5 / 局域网仍沿用上一模式。人物与场景为原创生成，未使用游戏素材。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
