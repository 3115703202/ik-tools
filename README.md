# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、世界大战 / 3D 枪战与 82 项工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.78 / versionCode 321 |
| APK 直链 | https://aka.doubaocdn.com/s/5sg7lCOVXz |
| APK 大小 / MD5 | 45.38 MB / `9f7622361a7159cd32405e7d232c9114` |
| 签名 SHA-256 | `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598` |
| 官网 | https://3115703202.github.io/ik-tools/ |
| 官网镜像（CDN） | https://aka.doubaocdn.com/s/fxxJjRucN9 |
| 更新公告 | https://raw.githubusercontent.com/3115703202/ik-tools/main/notice.json |
| 版本清单 | https://raw.githubusercontent.com/3115703202/ik-tools/main/version.txt |

本版重点：安装器 Failure [null] 修复（预校验/降级提示/可读错误），本地 AI 改流式逐字输出与线程自适应并支持双模型，五子棋可停止思考，房型库搜索收藏，奶蛙提醒，世界大战加载进度，模拟通话圆头像与导出，帧率曲线与 1% Low，应用排序，壁纸模糊暗化，服务器密码，长截图续拼，全景重试，视频选帧与裁剪滑块，自动点击百分比，终端多会话。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
