# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.82 / versionCode 325 |
| APK 直链 | https://aka.doubaocdn.com/s/iVGUUPmpHy |
| APK 大小 / MD5 | 44.46 MB / `96d776cc75a0bdaea3de5575cc4f304b` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/foBapU1NzW |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：删掉每帧解析 80KB 存档的旧逻辑，继续条只在开局/放弃时刷新；自动存档加 6 秒限频。关系记忆跳过低关系且未交战的组合，敌国列表按战争版本缓存，单日 tick 9.6ms→4.5ms（第 300 天）、10.2ms→3.8ms（第 860 天）。军团徽标压到国名时立即重排静态层。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
