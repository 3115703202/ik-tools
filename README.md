# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.1.3 / versionCode 336 |
| APK 直链 | https://aka.doubaocdn.com/s/FCGTS42qbF |
| APK 大小 / MD5 | 72.29 MB / `8e24752ce0877aaebd6c6b01e70a23de` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/q53XNEThPX |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：网盘下载第 1 步。新增 `download_task` SQLite 持久化，任务、进度、平台、`attemptGeneration`、`refreshRef` 全部落库；`PanDownloader` 支持暂停/继续，2MB 分片 + `.part.map` 位图断点续传，重启后可从下载中心恢复。连接数按平台限制：夸克/123/小飞机/蓝奏 32，UC 16，城通/GitHub 8；429/503 按 15/45/120/240 秒退避，401/403/410 自动重新解析直链。下载期间前台服务 + 通知 + `PARTIAL_WAKE_LOCK` 保活。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态入口与版本公告，实际页面从 CDN 镜像加载。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。源码包：https://aka.doubaocdn.com/s/18bKnKtXOb
