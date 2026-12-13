# 世界大战 9.22.0 验收记录

## 环境

- Node.js 22，直接加载 `worldwar.data.js`、`worldwar.map.js`、`worldwar.engine.js`；
- Chromium（`/usr/local/bin/chromium-browser`）+ Playwright，无头模式；
- 对比基线：已发布 9.21.0；
- 本轮只发布世界大战插件，不重构 IK 本体。

## 本轮 P0 改动

1. **胜负与结算**：结算面板汇总领土/后备、击杀/损失、人口/金库、科技/士气、灭国/残余势力和评级。
2. **战斗可读**：军团详情展示双方兵力、战力估计、补给、士气、弹药燃油和交战原因；断补、被围、低士气、高经验进入胜负判断。
3. **AI 战略分层**：弱国守势并寻找邻近盟友，强国才主动扩张；已有敌人、高疲劳或对方有强援时不开第二战场；现代大国之间保留克制。
4. **经济—征兵—补给闭环**：征兵和补员扣除金库、弹药与燃油；断补/低补给军团缓慢减员并拉低士气；材料不足时补员效率减半。
5. **性能**：复用已有省份归属缓存，不新增跨国 O(n²) 扫描；现代 600 天 tick 平均耗时保持毫秒级。

## Node 四时代 186 天回归

| 时代 | 存活国家 | 军团 | 战争 | tick 平均 | 坏值 |
|---|---:|---:|---:|---:|---:|
| modern | 134 | 130 | 32 | 7.847 ms | 0 |
| ww2 | 52 | 76 | 11 | 3.488 ms | 0 |
| ww1 | 45 | 68 | 17 | 2.606 ms | 0 |
| ancient | 16 | 48 | 14 | 1.513 ms | 0 |

四时代存档往返通过；未发现 NaN / Infinity、负金库、负后备或悬空军团。

## 长局与浏览器回归

- 现代剧本 600 天：存活 104 国、军团 69、战争 46；tick 平均 5.179 ms，坏值 0。
- Chromium 现代剧本开局后手动推进 120 tick：到第 131 天，存活 137 国、军团 132、战争 28；页面错误 0。
- 浏览器测试玩家为 IT，回读金库 545.46、后备 262.27；未出现白屏、脚本异常或面板崩溃。

## 包完整性

- zip：`worldwar-9.22.0.zip`，6 文件，688,984 字节；
- `worldwar.html`：730,119 字节，MD5 `c43bbac20f6d00fab2bb698786bfd498`；
- `worldwar.engine.js`：319,636 字节，MD5 `c5cc64b598881d53f80cc7373171db71`；
- `worldwar.i18n.js`：14,750 字节，MD5 `af129f84c6d74fa7e8cb680b1d6826e7`；
- `ik-orient.js`：3,468 字节，MD5 `ceace94f9e5df8b5808e474971997f1c`；
- `worldwar.data.js`：799,787 字节，MD5 `5a7b988312f3c9000837b52e939e00d8`；
- `worldwar.map.js`：510,247 字节，MD5 `246a893f4ebc46b7c6bfdc92c5bd08e9`；
- zip MD5：`27de949a54378a1208a7264625f784e3`；
- zip SHA-256：`a4e0e7c8a1f35e3dbcab865cd655ce4c398d07cd5eb4e805a72f08c95e563760`。

## 清单签名

- `plugins.json` / `docs/plugins.json`：catalogVersion 64；
- ECDSA P-256 / SHA256withECDSA 验签通过；
- worldwar 条目版本、大小、MD5、CDN URL 与本地包一致。

## 发布链路回读

- main：`64b1898d62bbc2aac4fc2bbab58fee04d6c0a659`，已推送到远端；
- gh-pages：`98f59c0dcc3bb4c8c6fd2f8c81c34820ff7041c3`，已推送到远端；
- CDN 包下载回读 MD5 `27de949a54378a1208a7264625f784e3`，与本地包一致；
- GitHub Release `worldwar-9.22.0` 内 zip 下载回读 MD5 `27de949a54378a1208a7264625f784e3`，与本地包一致；
- GitHub Pages 回读 `latest.json`、`plugins.json`、`release-worldwar-9.22.0.txt`、笔记，与本地文件二进制一致；
- 飞书 111 备份回读 zip、`latest.json`、`plugins.json`、发布说明、验收记录与笔记，均与本地文件二进制一致。

## 限制

- 无 Android 真机，未测真实触屏滚动、长按和低端机长局帧率；
- 财政、人口与补给公式为玩法平衡模拟，不对应真实历史经济模型；
- 坏档消毒只兜底明显异常，被刻意篡改的队列、外交、国策状态仍可能与正常局不同。
