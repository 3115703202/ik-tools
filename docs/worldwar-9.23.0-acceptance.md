# 世界大战 9.23.0 验收记录

## 环境

- Node.js 22，直接加载 `worldwar.data.js`、`worldwar.map.js`、`worldwar.engine.js`；
- Chromium 无头页面回归；
- 对比基线：已发布 9.22.0；
- 本轮只发布世界大战插件，不重构 IK 本体。

## 本轮第一版改动

1. **粮钢煤库存**：国家新增粮食、钢铁、煤炭库存；征兵和补员校验材料，低库存压低士气并降低补员效率。
2. **军团疲劳与经验**：交战后疲劳上升、经验累积；疲劳折损战力，经验提供加成，面板直接显示两项进度。
3. **AI 决策记录**：结盟、宣战、停战写入最近 30 条日志；战况日报展示行动、原因和目标。
4. **信息可读**：省份卡片显示人口与归属国库存；国家面板补充库存行；战况日报附存活国家、军团、战争、日志与 AI 决策数量。
5. **长局兜底**：叛军、独立国默认补齐资源；旧档缺字段给安全默认值；存档恢复保留 0 值，避免 undefined、NaN、Infinity 和负库存进入推演。

## Node 四时代 186 天回归

| 时代 | 存活国家 | 军团 | 战争 | tick 平均 | 坏值 |
|---|---:|---:|---:|---:|---:|
| modern | 129 | 127 | 24 | 7.227 ms | 0 |
| ww2 | 54 | 81 | 20 | 2.998 ms | 0 |
| ww1 | 45 | 58 | 14 | 1.973 ms | 0 |
| ancient | 16 | 46 | 13 | 1.421 ms | 0 |

四时代存档往返通过；未发现 NaN / Infinity、负金库、负后备、悬空军团或 undefined 资源。

## 长局与浏览器回归

- 现代剧本 600 天：存活 108 国、军团 75、战争 58；tick 平均 5.017 ms，坏值 0。
- Chromium 现代剧本开局并推进 120 tick：第 120 天，存活 142 国、军团 120、战争 43，AI 决策记录 30 条，页面错误 0。

## 包完整性

- zip：`worldwar-9.23.0.zip`，6 文件，691,217 字节；
- `worldwar.html`：732,360 字节，MD5 `2a2b8fbb048aa3520e26356c41288fd3`；
- `worldwar.engine.js`：325,481 字节，MD5 `0ec1f9c47aee5488f0649fd8207bc06a`；
- `worldwar.i18n.js`：14,750 字节，MD5 `af129f84c6d74fa7e8cb680b1d6826e7`；
- `ik-orient.js`：3,468 字节，MD5 `ceace94f9e5df8b5808e474971997f1c`；
- `worldwar.data.js`：799,787 字节，MD5 `5a7b988312f3c9000837b52e939e00d8`；
- `worldwar.map.js`：510,247 字节，MD5 `246a893f4ebc46b7c6bfdc92c5bd08e9`；
- zip MD5：`ae4e989968a709e31d2b7d8056e9f616`；
- zip SHA-256：`2591cf5ada90214c49c50e3220677a7f62ee7d9e682d8b18f78230e47f8d17d4`。

## 清单签名

- `plugins.json` / `docs/plugins.json`：catalogVersion 65；
- ECDSA P-256 / SHA256withECDSA 应用公钥验签通过；
- worldwar 条目版本、大小、MD5、CDN URL 与本地包一致。

## 发布链路回读

- main 代码提交：`4770f19`（完整 SHA `4770f192092137bf0318adfb9377e62eff1fdf7d`）；
- gh-pages 元数据提交：`a4f3d09`（完整 SHA `a4f3d094343a40da2fa1402e8c6cc29cfb9fa338`）；
- CDN 包下载回读 MD5 `ae4e989968a709e31d2b7d8056e9f616`，与本地包一致；
- GitHub Release `worldwar-9.23.0` 内 zip 下载回读 MD5 `ae4e989968a709e31d2b7d8056e9f616`，与本地包一致；
- GitHub Pages 远端 `gh-pages` 分支回读 `latest.json`、`plugins.json`、`release-worldwar-9.23.0.txt`、笔记与验收记录，MD5 与本地一致；公开 Pages 页面可能受 GitHub 传播缓存影响短时延迟；
- 飞书 111 备份回读 zip、`latest.json`、`plugins.json`、发布说明、验收记录与笔记，除验收记录随最终版重新覆盖外，其余文件与本地二进制一致。

## 限制

- 无 Android 真机，未测真实触屏滚动、长按和低端机长局帧率；
- 财政、人口、补给与资源公式为玩法平衡模拟，不对应真实历史经济模型；
- 坏档消毒只兜底明显异常，被刻意篡改的队列、外交、国策状态仍可能与正常局不同。
