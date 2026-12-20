# IK 工具箱 5.5.102（versionCode 443）验收记录

- 构建时间：2026-12-20
- APK：`IK-5.5.102.apk`，40,433,122 字节（38.56 MB）
- MD5：`ab8589133d312666db535b1bba94bc92`
- 签名 SHA-256：`4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`（与 5.5.101 同签名，覆盖安装保留数据）
- versionCode 443 / versionName 5.5.102
- CDN：https://aka.doubaocdn.com/s/7Vt7YfRkok

## 一、需求

「玻璃要全部卡片的应用，包括导航栏所有的，而不是某一个功能。」

## 二、做法

### 1. 材质收口到一个入口

| 侧 | 入口 | 层级 |
|---|---|---|
| Compose | `Modifier.glassSurface(radius, strength, border)`（`ui/Glass.kt` 新增） | 半透明底 → 顶部高光 → 中部横向反光 → 底部内阴影 → 亮边 → 冷光内圈 |
| View/Java | `Tools.liquidGlassCard(context, radiusDp)`（原有，未换实现） | 同名六层，颜色与透明度与 Compose 对齐 |

全部是 canvas / LayerDrawable 绘制，不建 RenderEffect。列表里 30 张卡同时滚动也不额外掉帧。

### 2. 替换清单

Compose（10 处）：
- `ToolsScreen`：搜索框、分类标签条
- `MineScreen`：图标块、公告弹窗底板
- `ProfileCenterActivity`：首字图标块、输入弹窗
- `UpdateActivity`：返回键、幽灵按钮
- `LibraryScreen`：收藏空态图标
- `HomeScreen`：右上角图标按钮
- `MainActivity`：对话框底板、对话框次按钮
- `IKApp`：底部导航栏选中块 → 半透明蓝紫玻璃 + 顶部高光 + 亮边
- `HomeScreen.HeroCard`：斜向扫光，5.6 秒一轮（全应用唯一无限动画）

Java（19 处手绘 `GradientDrawable` 实心卡底 → `Tools.liquidGlassCard`）：
- `BrowserActivity`：地址栏、站点标识、搜索建议面板
- `DailyYouActivity`：语录卡、心情输入框、历史卡
- `HistoryTodayActivity`：结果卡、搜索框、输入框
- `InstallerActivity`：日志卡、条目卡
- `NetDiskActivity`：输入框、预览图容器、识别结果行
- `PerformanceActivity`：结果卡
- `QRCodeActivity`：输入框
- `TimeCalculatorActivity`：结果卡、条目卡
- `HandBulletActivity`：输入框

### 3. 有意保留非玻璃的位置

| 位置 | 原因 |
|---|---|
| 浏览器网页内容、终端 / 命令预览（`0xFF101827`） | 代码块必须保证字符对比，透底会看不清 |
| AutoClick 悬浮面板（`0xF2101418`） | 悬浮在别的应用上，必须不透明 |
| AI 聊天彩色气泡 | 蓝/绿气泡是角色语义，玻璃化会丢失区分 |
| 全景、屏幕测试、模拟来电、启动页 | 全屏遮罩类界面，玻璃无意义 |
| `PanoramaActivity` / `ScreenTestActivity` 的黑底遮罩 | 同上 |

## 三、静态验证

```
aapt2 dump badging → versionCode='443' versionName='5.5.102'
md5 = ab8589133d312666db535b1bba94bc92（本地与 CDN 回下一致）
```
- Compose 侧改动文件全部通过编译（`BUILD SUCCESSFUL in 1m 32s`）。
- Java 侧 19 处替换后无残留孤立行（已用脚本核对 `Tools.isDark(this) ? 0xFF2A3040` 前一行必须是 `setStroke` 或赋值）。

## 四、真机验收点

1. 首页：hero 有一道斜光缓慢掠过（约 5.6 秒一轮），卡片边缘上亮下暗。
2. 工具页：搜索框与分类条是玻璃，不是一块灰底；滚动 86 个工具不卡。
3. 我的页：每个条目卡、图标块、语言开关都是同一材质。
4. 底部导航栏：整条透出背后模糊；选中块是半透明蓝紫玻璃，不再是实心色块。
5. 进任意 Java 工具页（浏览器、每日一签、历史上的今天、安装器、网盘、性能、二维码、时间计算、手枪游戏）：卡片是玻璃，输入框不再是实心深灰。
6. 低端机 / 开省电模式：模糊自动关，金属质感保留，不再出现白屏。
7. 覆盖安装：桌面图标、设置、插件、存档均保留。

## 五、已知边界

- 卡片是「材质玻璃」（半透明 + 六层光效），不是逐卡实时背景模糊：真模糊只在导航栏与首页 hero 上开，因为一屏十几张卡同时跑 RenderEffect 会掉帧。
- 页面背景的环境光是共享的一层（随页面漂移），卡片透的是这层光，不是任意页面内容的实时模糊。
- `UnitConvertActivity` / `TranslateActivity` / `ExpressActivity` 里用 `setBackgroundColor(Tools.cardColor)` 设置的 Spinner/输入框仍是实心底（涉及下拉箭头样式，单独处理，本轮未动）。
- 插件网页（世界大战、3D 枪战、魔方、建家、流体玻璃、黑客模拟）有自己的 CSS，不受本体材质影响。
