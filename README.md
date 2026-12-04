# IK工具箱

安卓系统级工具箱：Shizuku 无线调试、内置特权核心、图标伪装、本机 GGUF 模型、3D 枪战与多个内置 Web 工具。

## 当前版本

| 项 | 值 |
| --- | --- |
| 版本 | v5.0.70 / versionCode 313 |
| APK 直链 | https://aka.doubaocdn.com/s/Dz7WuV9NKK |
| APK 大小 / MD5 | 44.35 MB / `098b40753337be7629dd54b094420ba6` |
| 官网 | https://aka.doubaocdn.com/s/n27ZljnJNw |
| 更新公告 | https://aka.doubaocdn.com/s/FGifTnoMVn |
| 版本清单 | https://aka.doubaocdn.com/s/KpU9a4VvRH |
| OTA 配置 | https://aka.doubaocdn.com/s/I2OUjUnR03 |

本版重点：世界大战播报改为每 5 年一次（1800 天）并保留 40 期可回看，按亡国/宣战/和会 > 政变/独立 > 占领 > 其他排序，支持立即生成、开局摘要与语音播报；同时落地外交信誉、占领成本递增、战损交换、失败复盘、铁路/运河/要塞、锋面与雨季、兵员人口联动、间谍网点、制裁黑市、事件后果预告、AI 照会、接力码、整局 CSV、30 秒回放、军团改名、国家百科、护眼与节日主题。黑客系统修复章节越界崩溃、宏递归栈溢出、输出无限增长、导出编码与 help 缺项。

## 仓库内容

- `index.html` / `notice.json` / `version.txt`：官网静态页与版本公告，与线上 CDN 页同源。
- `assets/worldwar.*`：世界大战模拟（页面 + 引擎 + 国界数据），对应 APK 内 `assets/` 同名文件。
- `src/`、`res/`、`AndroidManifest.xml`：安卓源码快照。
- APK 体积超过 GitHub 单文件 25 MB 限制，因此不作仓库内分发，统一走上面的 CDN 直链。

## 说明

核心功能离线运行；游玩/使用数据不上传。完整源码与安装包同时备份在豆包云盘 `111` 目录。
