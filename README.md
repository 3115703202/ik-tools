# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、3D 枪战与多个内置 Web 工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.68 / versionCode 311 |
| APK 直链 | https://aka.doubaocdn.com/s/6n0DeO9NaF |
| APK 大小 / MD5 | 44.33 MB / `3df60857b893de29d25ddd92b6adbeb6` |
| 官网 | https://aka.doubaocdn.com/s/WMlC8QujFV |
| 更新公告 | https://aka.doubaocdn.com/s/tmRITkbief |
| 版本清单 | https://aka.doubaocdn.com/s/99TCSUNnQy |
| OTA 配置 | https://aka.doubaocdn.com/s/sOORulL8Ut |

本版重点：世界大战地图底色改海洋蓝（纯黑退场），新增四套皮肤与 10 个地图图层；世界扩展面板加入季节天气、省份地形资源、补给线、民转军、三级动员、内阁部长、关税、占领治理与抵抗度、空袭/封锁/间谍/宣传/制裁、集团军群、将领晋升与竞拍、战俘交换、战争目标、排行榜、收支曲线、战报与结算图导出、剧本导入导出、1/3/7 天步长、大字号/单手/色弱模式。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
