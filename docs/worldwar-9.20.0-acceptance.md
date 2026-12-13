# 世界大战 9.20.0 验收记录

## 环境

- Node.js 22，直接加载 `worldwar.data.js`、`worldwar.map.js`、`worldwar.engine.js`；
- Chromium（`/usr/local/bin/chromium`）+ Playwright，无头模式，SwiftShader；
- 启动地址 `worldwar.html?era=modern&auto=1&spd=0`；
- 对比基线：已发布 9.19.0。

## 四尺寸布局

| 尺寸 | 版本 | body 宽度 | 横向溢出 | pageerror |
|---|---:|---:|---|---|
| 390×844 | 9.20.0 | 390 / 390 | 无 | 无 |
| 844×390 | 9.20.0 | 844 / 844 | 无 | 无 |
| 1280×720 | 9.20.0 | 1280 / 1280 | 无 | 无 |
| 360×640 | 9.20.0 | 360 / 360 | 无 | 无 |

四尺寸 `WW_VER` 均为 9.20.0；浏览器控制台未出现脚本错误。

## Node 四时代 30 天 tick 基准

| 时代 | 国家 | 军团 | 省份 | 战争 | tick 平均 |
|---|---:|---:|---:|---:|---:|
| modern | 166 | 149 | 1791 | 64 | 13.038ms |
| ww2 | 62 | 96 | 1791 | 13 | 6.040ms |
| ww1 | 53 | 104 | 1791 | 15 | 6.173ms |
| ancient | 16 | 67 | 1791 | 7 | 2.445ms |

## Node 四时代短局与存档回归

| 时代 | 开局国家/军团/战争 | 读档后状态 | 30 天后国家/军团/战争 | 坏值 |
|---|---:|---:|---:|---:|
| modern | 166 / 149 / 64 | 读档成功 | 166 / 149 / 64 | 0 |
| ww2 | 62 / 96 / 13 | 读档成功 | 62 / 96 / 13 | 0 |
| ww1 | 53 / 104 / 15 | 读档成功 | 53 / 104 / 15 | 0 |
| ancient | 16 / 67 / 7 | 读档成功 | 16 / 67 / 7 | 0 |

## Chromium 四时代短局回归

| 时代 | 国家/军团/战争 | 读档 | 坏值 |
|---|---:|---:|---:|
| modern | 166 / 146 / 56 | 成功 | 0 |
| ww2 | 62 / 90 / 24 | 成功 | 0 |
| ww1 | 53 / 100 / 14 | 成功 | 0 |
| ancient | 16 / 72 / 9 | 成功 | 0 |

## 186 天长局模拟

| 时代 | 结束天数 | 存活国家 | 军团 | 战争 | 坏值 | 负金库 |
|---|---:|---:|---:|---:|---:|---:|
| modern | 186 | 122 | 128 | 43 | 0 | 0 |
| ww2 | 186 | 52 | 86 | 15 | 0 | 0 |
| ww1 | 186 | 47 | 82 | 22 | 0 | 0 |
| ancient | 186 | 22 | 67 | 12 | 0 | 0 |

长局无 NaN / Infinity、无负金库、无幽灵外交与悬空军团；引擎未捕获页面错误。

## 包完整性

- zip：`worldwar-9.20.0.zip`，6 文件，685,756 字节；
- `worldwar.html`：728,637 字节，MD5 `6458c9e330c612d71a5a44f9b5e8800c`；
- `worldwar.engine.js`：310,972 字节，MD5 `046c9b5a6ab6d1251a950244a779f723`；
- `worldwar.i18n.js`：14,750 字节，MD5 `af129f84c6d74fa7e8cb680b1d6826e7`；
- `ik-orient.js`：3,468 字节，MD5 `ceace94f9e5df8b5808e474971997f1c`；
- `worldwar.data.js`：799,787 字节，MD5 `5a7b988312f3c9000837b52e939e00d8`；
- `worldwar.map.js`：510,247 字节，MD5 `246a893f4ebc46b7c6bfdc92c5bd08e9`；
- zip MD5 `1cdd5ba554593785cbdc1fc3ae996b7e`；
- zip SHA-256 `a8e1bcf84372eb1c09fb901cb2b14255c1b2ccdd84fff5bed8ff3c21dc575bc0`；
- CDN 回读文件需与本地 zip 二进制一致。

## 清单签名

- `plugins.json` / `docs/plugins.json`：catalogVersion 61；
- ECDSA P-256 / SHA256withECDSA 验签通过；
- worldwar 条目版本、大小、MD5、CDN URL 与本地包一致。

## 发布链路回读

- main：`1f58a12020854570d9a610f5cd0d1b24e80c9ec8`，已推送到远端；
- gh-pages：`e77f8006d30cb78ffe20cf78b8f5f690434c9b10`，已推送到远端；
- CDN 包下载回读 MD5 `1cdd5ba554593785cbdc1fc3ae996b7e`，与本地包二进制一致；
- GitHub Release `worldwar-9.20.0` 内 zip 下载回读 MD5 `1cdd5ba554593785cbdc1fc3ae996b7e`，与本地包一致；
- GitHub Pages 回读 `latest.json`、`plugins.json`、`release-worldwar-9.20.0.txt`、验收记录与笔记，与本地文件二进制一致；
- 飞书 111 备份回读 zip、`latest.json`、`plugins.json`、发布说明、验收记录与笔记，均与本地文件二进制一致。

## 限制

- 无 Android 真机，未测真实触屏滚动、长按和低端机长局帧率；
- 财政、人口与补给公式为玩法平衡模拟，不对应真实历史经济模型；
- 坏档消毒只兜底明显异常，被刻意篡改的队列、外交、国策状态仍可能与正常局不同。
