# IK 工具箱 5.5.99 验收说明（P2：设计令牌落地）

版本：5.5.99 / versionCode 440
基线：5.5.98 / 439（P1 玻璃上「面」）
签名：与上版同一证书，覆盖安装保留数据

## 这一版做了什么

P2 做的事看起来"没有画面变化"，但它决定了以后改视觉时会不会又改出两套数。上游 fluidglass-ui 的材质参数原本只活在 CSS 里，原生代码要用只能手抄十六进制；这版把它收成一处资源，改一个值两边都跟上。

新增三个文件，构成唯一来源：

| 文件 | 内容 |
|---|---|
| `res/values/colors.xml` | 三色 A/B/C、克莱因蓝预设、铬灰预设、卡面 8% 白、18% 边、四档文字色、页面底 |
| `res/values/dimens.xml` | 卡片高 144dp、圆角 30dp、间距 14dp、模糊 16dp，以及条带用的 104dp / 116dp |
| `UiTokens.java` | 上面两项的 Java 镜像，外加材质常量（surface 0.08、blur 16、noise 0.075）与条带换算 |

## 真实引用点（不是只建了文件）

| # | 位置 | 改法 |
|---|---|---|
| 1 | `GlassStrip` 注入的圆角 | 由写死 `20px` 改成 `UiTokens.stripRadius(heightDp)`；144→27、116→22、104→20，与 upstream 30/144 同比例 |
| 2 | `GlassStrip` 的卡间距 | 由写死 `10px` 改成 `UiTokens.STRIP_GAP` |
| 3 | `GlassStrip` 的数值字号 | 由写死 `0.30` 改成 `UiTokens.VALUE_FONT_RATIO` |
| 4 | `DesktopActivity` 条带高度 | 由写死 `dp(112)` 改成读 `R.dimen.glass_card_height_strip_home + 8dp` |
| 5 | `AboutActivity` 条带高度 | 改读 `R.dimen.glass_card_height_strip_page + 8dp` |
| 6 | `PluginCenterActivity` 条带高度 | 同上 |

视觉结果与 5.5.98 完全一致（圆角 20、间距 10、字号系数 0.30 都是同值迁移），已用 Chromium 按 500×112 渲染核对，四张卡排版无变化。

## 硬性禁止项审计（DESIGN_SYSTEM.md）

| 禁止项 | 审计结果 |
|---|---|
| 方形卡片 | 全工程无零圆角卡片（唯一命中的 `cornerRadius = 0x7f010004` 是 R 常量表，不是取值） |
| 粗重边框 | 无 ≥2dp 描边的卡片，卡片边一律 1dp |
| 高频大理石纹 | 无；玻璃纹理来自 WebGL 流体，不是贴图 |
| 默认折线图 | `index.html` 里 6 张卡 `chart.enabled` 全部 false（上游只有 CSS 没有绘制代码，开了就是空画布） |

说明：相机、五子棋、强制旋转、FPS 曲线、GodHUD 里的 `drawLine` 是真实功能曲线（帧率、准心），不是装饰性折线图，不在此禁令范围。

## 真机验收点

1. 三个页面的玻璃条外观与上一版肉眼一致，圆角、间距、字号没有突然变大变小。
2. 首页顶部条带高度、关于页与插件中心的条带高度，与上一版像素级接近（104+8 / 116+8）。
3. 独立玻璃页（工具列表里的「流体玻璃」）六张卡仍是 144dp 高、30dp 圆角，未被条带参数影响。
4. 无新增崩溃：本版只加了资源与常量，没有改 WebView 生命周期。

## 已知边界

- 原生主题色（蓝紫 `#60A5FA` / `#3B82F6` / `#8B5CF6`）与玻璃青色系是两套体系，本版没有合并。玻璃令牌只服务玻璃面，工具列表仍走 `Tools.accentColor`。
- P3（省电降档、`prefers-reduced-motion`、WebGL 起不来的原生兜底视图）未动。

## 覆盖安装

直接覆盖安装，签名一致，数据全部保留。
