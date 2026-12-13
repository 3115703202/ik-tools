# 世界大战 9.24.0 验收记录

## 环境

- Node.js 22，直接加载 `worldwar.data.js`、`worldwar.map.js`、`worldwar.engine.js`；
- Chromium 本地页面加载检查；
- 对比基线：已发布 9.23.0；
- 本轮只发布世界大战插件，不重构 IK 本体。

## 本轮第二版改动

1. **贸易资源对齐**：签约、路线补给、库存条、推荐资源统一到粮/钢/煤/燃油体系；煤炭可作为贸易路线资源，旧字段保留兼容。
2. **盟友互助**：同盟双方每 8 天检查库存，短缺方从剩余盟友处获得小额度粮钢煤调剂，不刷决策日志。
3. **AI 预备队**：交战国前线/作战军团少于 2 支时，空闲守备队投向首个敌方目标；玩家国家不被自动调度。
4. **缺口提示与召集盟友**：低粮钢煤在国家面板红字提示；交战国面板提供 120 金召集盟友入口，余额不足置灰。
5. **生产队列闭环**：下单、取消退回和面板原料显示同步读取新库存；国策资源补充写入新粮钢煤。
6. **存档兼容**：旧档旧字段回填新库存；贸易路线允许 `grain/coal`，读档后路线保留。

## Node 四时代 186 天回归

| 时代 | 存活国家 | 军团 | 战争 | tick 平均 | 坏值 |
|---|---:|---:|---:|---:|---:|
| modern | 127 | 122 | 31 | 7.586 ms | 0 |
| ww2 | 52 | 78 | 17 | 3.255 ms | 0 |
| ww1 | 46 | 72 | 12 | 2.117 ms | 0 |
| ancient | 16 | 47 | 11 | 1.207 ms | 0 |

四时代存档往返通过；未发现 NaN / Infinity、负金库、负后备、悬空军团或 undefined 资源。

## 长局与专项回归

- 现代剧本 600 天：存活 106 国、军团 83、战争 31；tick 平均 4.483 ms，坏值 0。
- 贸易专项：6 个伙伴，钢路线签约成功；20 天后存档往返，路线仍为 1 条，粮/钢/煤库存可恢复。
- 生产专项：步兵师下单扣钢 15、粮 25；取消生产按一半退回；20 天 tick 后存档往返通过。
- Chromium 本地页面加载完成，控制台无脚本错误；当前云端浏览器主世界求值通道不可用，未在浏览器内推进长 tick。

## 包完整性

- zip：`worldwar-9.24.0.zip`，6 文件，692,246 字节；
- `worldwar.html`：733,391 字节，MD5 `bc7f61663960503e865ff7e000b1837e`；
- `worldwar.engine.js`：329,132 字节，MD5 `ea9fd2229cf6e82fd21711ea689dde4f`；
- `worldwar.i18n.js`：14,750 字节，MD5 `af129f84c6d74fa7e8cb680b1d6826e7`；
- `ik-orient.js`：3,468 字节，MD5 `ceace94f9e5df8b5808e474971997f1c`；
- `worldwar.data.js`：799,787 字节，MD5 `5a7b988312f3c9000837b52e939e00d8`；
- `worldwar.map.js`：510,247 字节，MD5 `246a893f4ebc46b7c6bfdc92c5bd08e9`；
- zip MD5：`8a1f202e07ffea5ebe8d4027f15823a2`；
- zip SHA-256：`490752fc3839a13246bcbab0130aede099cf6dba4d8dc49ca6be206ab35a6a43`。

## 清单签名

- `plugins.json` / `docs/plugins.json`：catalogVersion 65；
- ECDSA P-256 / SHA256withECDSA 应用公钥验签通过；
- worldwar 条目版本、大小、MD5、CDN URL 与本地包一致。

## 发布链路回读

- main 代码提交：`6bbbf26`（完整 SHA `6bbbf26376946b8ba3c6aff283ddbe0eb339f7da`）；
- gh-pages 元数据提交：`37ac7db`（完整 SHA `37ac7dbc7b979e28b9ea2465ad574a15878ee168`）；
- CDN 包下载回读 MD5 `8a1f202e07ffea5ebe8d4027f15823a2`，与本地包一致；
- GitHub Release `worldwar-9.24.0` 包下载回读 MD5 `8a1f202e07ffea5ebe8d4027f15823a2`，与本地包一致；
- GitHub Pages 公开 URL 回读 `latest.json`、`plugins.json`、`release-worldwar-9.24.0.txt`、`worldwar-9.24.0-notes.md`、`worldwar-9.24.0-acceptance.md`，MD5 与本地文档一致；
- 飞书 111 备份：插件包 `VmJvbL2uyotMqlxxSHYc7qyRne0`、`latest.json` `Mo7vb1js2oENTdxzmgFcrR0nnUf`、`plugins.json` `XAaVbcoByoN9tOxoxc6cywqzndg`、发布说明 `XwD7bWM8PoI5gFxGKKgccKHSnlg`、笔记 `Dkppbym4EoXQBPxcZf5clzo5nrh`、验收记录 `SRnkbTYfBoN0SlxKGxFcxhIhnAe`；下载回读 MD5 与本地一致。

## 限制

- 无 Android 真机，未测真实触屏滚动、长按和低端机长局帧率；
- 财政、人口、补给与资源公式为玩法平衡模拟，不对应真实历史经济模型；
- 坏档消毒只兜底明显异常，被刻意篡改的队列、外交、国策状态仍可能与正常局不同。
