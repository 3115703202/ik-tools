# 世界大战 9.55.1（653）· 第 52 版：整套界面英文化 + 全量体检

## 一句话
英文模式下界面不再半中半英；顺手把体检里查出的 3 个真问题一起修了。

## 这一版做了什么

**1. 第 51 版那套 UI 面板全部英文化（25 条对账 #5701–#5715）**
上一版「显」面板、顶部状态条、侧栏把手、快捷环、提示 toast 全是硬编码中文，切英文还是中文。这一版全部走 `T(中文, English)`：

| 部位 | 中文 | 英文 |
|---|---|---|
| 面板头与 5 个 tab | 显 / 布局 / 手势 / 通知 / 外观 / 自检 | UI / Layout / Gestures / Notices / Look / Check |
| 顶部状态条字段 | 金 / 兵 / 战 | Gold / Troops / Wars |
| 面板头右侧 | 第 N 天 · 战 N 场 | Day N · N wars |
| 布局页 | 面板元件、密度、小屏模式、侧栏、收起左/右栏 | Panel modules, Density, Small-screen mode, Sidebars, Collapse left/right |
| 手势页 | 6 行手势表 + 长按阈值 + 误触保护 + 点省联动 | 6-row gesture table, long-press threshold, rim guard, auto-open |
| 通知页 | 最近 20 条、清空、试一下被宣战提醒 | Latest 20, Clear, Test war alert |
| 外观页 | 玻璃卡片、等宽数字、面板动画、字号放大、安全区、38vw | Dark glass cards, tabular figures, panel motion, larger type, safe area, 38vw |
| 自检页 | 25 项逐条 | 25 项逐条英文名（#5676–#5700） |
| 侧栏把手 aria / 「显」按钮 | 收起/展开左侧栏 / 显 | Collapse / expand left sidebar / UI |
| 长按快捷环 6 钮 | 宣战 调兵 驻守 侦察 和谈 详情 | Declare Mobilise Garrison Recon Treaty Details |
| toast | 左侧栏已收起、密度：紧凑、被宣战！点「通知」看战报 | Left sidebar collapsed, Density: compact, Declared on! Open Notices… |

实测（460×980，切 en 后逐页统计中文字符）：布局 0、手势 0、外观 0、自检 0。

**2. 修掉一个真 bug：收起状态根本没落盘（#5680）**
`n51_state` 只有在你点过某个开关之后才写进 localStorage，全新安装 / 清过数据时状态是空的，自检 #5680 直接红。现在启动第一帧就 `save(load())` 落一次默认值，25 项自检恢复全绿。

**3. 修掉两条会误报的自检判据**
- #5689 原来只认中文「金/兵/战」，英文模式必然红 → 改双语正则。
- #5690 原来靠「当前有没有交战」判角标，没开战就直接算过、开战又依赖 DOM class → 改成查 CSS 里 `n51warn` 与 `attr(data-w)` 机制存在，与战况无关。现在中英两种语言各跑一遍都是 25/25。

## 全量体检结果（逐项查过）

| 检查项 | 范围 | 结果 |
|---|---|---|
| 乱码 `�` | html / engine / i18n / data / map / orient 六个文件 | 0 |
| 不雅词与脏话 | 同上（中英双语词表） | 0（`presHit` 是代码里的 prestige 缩写，非脏话） |
| 重复标点 ！！？？，，。。 | 同上 | 0 |
| TODO / FIXME / XXX 残留 | 同上 | 0 |
| 英文可转换性 | 全部玩家可见 UI | 5 个页面实测 0 中文残留 |
| 自检 | 中文 / 英文各一遍 | 25/25、25/25 |

**唯一保留中文的地方**：通知中心里的历史战报正文（如「南斯拉夫 缺少可用舰船，军团无法渡海」）。这是引擎事件日志的原文语料，不是界面文案；英文模式下列表上方会有一行说明「Event text keeps the language the engine logged it in」，不做机械翻译，避免语义走样。

## 安装
- 覆盖安装，存档与设置都保留（`n51_state` 会被补上默认值，等于修了持久化）。
- 装验三条：① 设置里切英文 → 打开「显」面板，五个页面应看不到中文；② 清一次应用数据后进游戏，自检页应显示 25/25；③ 顶条打开后内容应为 `Gold / Troops / Wars`。

## 产物
- 包 `worldwar-9.55.1.zip` 1,205,226 B · md5 `fcb743238d1783581de1fcf9f1ee4358`
- catalog 198（脚本重签）
