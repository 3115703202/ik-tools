# IK 工具箱 5.0.0 · Compose 主壳基线（冻结）

> 本文件是全项目 UI 的硬约束。任何子任务改动前先读它，不要自行换色板、换圆角、换导航结构。

## 1. 工程位置

- 工作副本（唯一权威树）：`/home/user/Doubao/chats/21887200059138/IK工具箱-5.0.0/ik50`
- Java 源码：`ik50/src`（121 个 .java）、`ik50/src_extra`
- Kotlin/Compose 源码：`ik50/kt`（包名 `com.roomarchive.server` / `com.roomarchive.server.ui`）
- 旧 Java 主界面已移到 `ik50/legacy_ref/MainActivity.java`（**只作参考，不参与编译**），新的 Kotlin `MainActivity.kt` 已接管入口。
- 资源 `ik50/res`、assets `ik50/assets`、第三方 jar `ik50/libs`、签名 `ik50/keystore/debug.keystore`、清单 `ik50/AndroidManifest.xml`。

## 2. 文件地图（谁负责哪个文件，互不重叠）

| 文件 | 内容 | 归属 |
|---|---|---|
| `kt/.../ui/Theme.kt` | 设计令牌 `Tok` + `IKTheme` | 冻结，禁止改色值 |
| `kt/.../ui/ToolRepo.kt` | 76 项注册表桥、收藏、搜索、启动 | 冻结，只允许加只读方法 |
| `kt/.../ui/Glass.kt` | `GlassCard` / `TopSheen` 液态玻璃组件 | 可增强，签名不变 |
| `kt/.../ui/IKApp.kt` | 根容器 + 五页签底部导航 | 冻结结构 |
| `kt/.../ui/HomeScreen.kt` | 首页（顶栏、搜索、188dp 主视觉、2×2 常用卡、CTA） | UI-A |
| `kt/.../ui/MineScreen.kt` | 我的（版本、公告、检查更新、设置、关于、Shizuku 状态） | UI-A |
| `kt/.../MainActivity.kt` | Compose 宿主 + 旧逻辑移植（公告/更新/Shizuku/剪贴板） | UI-A |
| `kt/.../ui/ToolsScreen.kt` | 全部工具（娱乐/工具/系统三 Tab、76 项、搜索） | UI-B |
| `kt/.../ui/LibraryScreen.kt` | 收藏页 + 游戏库页 | UI-B |

页面签名（已冻结，改动会导致根容器编译失败）：

```kotlin
HomeScreen(onOpenTool: (ToolItem) -> Unit, onAllTools: () -> Unit, onSearch: () -> Unit)
ToolsScreen(onOpenTool: (ToolItem) -> Unit)
FavoritesScreen(onOpenTool: (ToolItem) -> Unit, onAllTools: () -> Unit)
GamesScreen(onOpenTool: (ToolItem) -> Unit)
MineScreen(onOpenTool: (ToolItem) -> Unit)
```

## 3. 视觉基线（以 `IK工具箱-UI设计稿/01-首页.png`、`02-全部工具.png` 为准）

- 背景：`Tok.bgTop #0B1222 → bgMid #070B14 → bgBottom #04050A` 竖向渐变 + 右上蓝色径向环境光（已在 IKApp 里画好，页面不要重复画背景）。
- 卡片：深色半透明玻璃 + 1px 半透明描边 + 按压缩放 0.968；圆角 `Tok.rCard 18dp`，主视觉 `Tok.rHero 20dp`，胶囊 `26dp`。
- 主色只有蓝 `#2F6BFF`，蓝紫 `#7C5CFF` 仅用于小块渐变高光；**禁止大面积紫底、禁止纯色方卡**。
- 文字：主 `#F3F7FF`、次 `#9AA8C0`、暗 `#66748C`；状态栏/导航栏深底浅图标。
- 顶栏：左侧标题 21sp 粗体，右侧 1~2 个图标按钮；页面自身滚动区内边距 16dp，底部给导航栏留 8dp。
- 列表项高度 ≥ 64dp，图标块 40dp 圆角 12dp，点击反馈必须有（缩放或高光变化）。
- 字号只用 `Tok.fsTitle / fsH / fsBody / fsSub / fsNav`，间距只用 `Tok.pad / Tok.gap`。

## 4. 数据与行为

- 76 项唯一来源 `ToolRepo.all`（来自 `Tools.ALL`），**一个都不能少**；板块顺序 `ToolRepo.sections`。
- 收藏必须读写 `Tools.isFav / setFav`（与旧收藏页同一份 SharedPreferences），刷新要即时。
- 点击工具统一走 `ToolRepo.launch(context, tool)`，失败返回 false 时用 Snackbar/Toast 提示，禁止崩。
- 工具图标：`Icons.of(context, tool.icon, 0xFFFFFFFF.toInt(), 22)` 返回 Drawable，用 `remember(tool.id) { d.toBitmap(64,64).asImageBitmap() }` 转 `Image(bitmap=…)` 显示（依赖 `androidx.core:core-ktx` 的 `toBitmap`）。不要新增图片资源、不要引 accompanist。
- 产品名 `Brand.name(context)`，不要写死 "IK工具箱"。

## 5. 禁止项

- 禁止删改任何 `src/` 下的 Java Activity，禁止改 3D 枪战 / 看见 的页面与 assets。
- 禁止在页面里自造色值、自造圆角、自造导航。
- 禁止用 WebView 冒充主界面。
