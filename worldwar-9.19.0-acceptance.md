# 世界大战 9.19.0 验收记录

## 环境

- Node.js 22，直接加载 `worldwar.data.js`、`worldwar.map.js`、`worldwar.engine.js`；
- Chromium（`/usr/local/bin/chromium`）+ Playwright，无头模式，SwiftShader；
- 启动地址 `worldwar.html?era=modern&auto=1&spd=0`；
- 对比基线：已发布 9.18.0。

## 四尺寸布局

| 尺寸 | 版本 | body 宽度 | 横向溢出 | pageerror |
|---|---:|---:|---|---|
| 390×844 | 9.19.0 | 390 / 390 | 无 | 无 |
| 844×390 | 9.19.0 | 844 / 844 | 无 | 无 |
| 1280×720 | 9.19.0 | 1280 / 1280 | 无 | 无 |
| 360×640 | 9.19.0 | 360 / 640 | 无 | 无 |

四尺寸 `WW_VER` 均为 9.19.0；浏览器控制台未出现脚本错误。

## Node 四时代 30 天 tick 基准

| 时代 | 国家 | 军团 | 省份 | 战争 | tick 平均 |
|---|---:|---:|---:|---:|---:|
| modern | 166 | 133 | 1791 | 64 | 9.733ms |
| ww2 | 62 | 89 | 1791 | 22 | 4.417ms |
| ww1 | 53 | 96 | 1791 | 22 | 3.667ms |
| ancient | 16 | 64 | 1791 | 9 | 1.433ms |

## Chromium 四时代短局与存档回归

| 时代 | 开局国家/军团/战争 | 读档后国家/军团 | 30 天后国家/军团/战争 | tick 平均 | 坏值 |
|---|---:|---:|---:|---:|---:|
| modern | 166 / 150 / 56 | 166 / 149 | 166 / 150 / 56 | 10.240ms | 0 |
| ww2 | 62 / 99 / 19 | 62 / 96 | 62 / 99 / 19 | 4.640ms | 0 |
| ww1 | 53 / 102 / 17 | 53 / 96 | 53 / 102 / 17 | 4.530ms | 0 |
| ancient | 16 / 69 / 7 | 16 / 60 | 16 / 69 / 7 | 2.893ms | 0 |

四时代均执行序列化 → 反序列化；rAF 采样 62 帧，未捕获页面错误。

## 186 天长局模拟

| 时代 | 结束天数 | 国家总数 | 存活国家 | 军团 | 战争 | 坏值 | 负金库 |
|---|---:|---:|---:|---:|---:|---:|---:|
| ww2 | 186 | 70 | 58 | 90 | 6 | 0 | 0 |
| ww1 | 186 | 57 | 50 | 93 | 17 | 0 | 0 |
| modern | 186 | 171 | 126 | 126 | 39 | 0 | 0 |
| ancient | 186 | 21 | 21 | 76 | 9 | 0 | 0 |

长局无 NaN / Infinity、无负金库、无幽灵外交与悬空军团；引擎未捕获页面错误。

## 包完整性

- zip：`worldwar-9.19.0.zip`，6 文件，681,646 字节；
- `worldwar.html`：727,224 字节，MD5 `533ae00251e05dde1dc89f486572d0fa`；
- `worldwar.engine.js`：309,902 字节，MD5 `6e043bcec306c43514cc5b09d9b0f767`；
- `worldwar.i18n.js`：14,750 字节，MD5 `af129f84c6d74fa7e8cb680b1d6826e7`；
- `ik-orient.js`：3,468 字节，MD5 `ceace94f9e5df8b5808e474971997f1c`；
- `worldwar.data.js`：799,787 字节，MD5 `5a7b988312f3c9000837b52e939e00d8`；
- `worldwar.map.js`：510,247 字节，MD5 `246a893f4ebc46b7c6bfdc92c5bd08e9`；
- zip MD5 `fd83022b7af17e21a87393dcb1a73312`；
- zip SHA-256 `8b205ab5847423b08474d65889df0a9df347c2758a16f265ab147f488d540cbf`；
- CDN 回读文件需与本地 zip 二进制一致。

## 清单签名

- `plugins.json` / `docs/plugins.json`：catalogVersion 60；
- ECDSA P-256 / SHA256withECDSA 验签通过；
- worldwar 条目版本、大小、MD5、CDN URL 与本地包一致。

## 发布链路回读

- main：`1ff1fa6d2f900de8cdc00dbf529bee854ab9dd53`，已推送到远端；
- gh-pages：`f270b2d9443ec60ae7eab3f5e7a4ab7cc83156cf`，已推送到远端；
- CDN 包下载回读 MD5 `fd83022b7af17e21a87393dcb1a73312`，与本地包二进制一致；
- GitHub Release `worldwar-9.19.0` 内 zip 下载回读 MD5 与本地包一致；
- GitHub Pages 回读 `latest.json`、`plugins.json`、`release-worldwar-9.19.0.txt`，与本地文件二进制一致；
- 飞书 111 备份回读 zip、`latest.json`、`plugins.json`、发布说明、验收记录与笔记，均与本地文件二进制一致。

## 限制

- 无 Android 真机，未测真实触屏滚动、长按和低端机长局帧率；
- 财政、人口与补给公式为玩法平衡模拟，不对应真实历史经济模型；
- 坏档消毒只兜底明显异常，被刻意篡改的队列、外交、国策状态仍可能与正常局不同。
