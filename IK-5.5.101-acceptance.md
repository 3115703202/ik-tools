# IK 工具箱 5.5.101（versionCode 442）验收记录

- 构建时间：2026-12-20
- APK：`IK-5.5.101.apk`，40,430,706 字节（38.56 MB）
- MD5：`23b1fb65fb1449d05634098461933f33`
- 签名 SHA-256：`4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`（与 5.5.100 同一签名，覆盖安装保留数据与设置）
- 包名：`com.roomarchive.server`，minSdk 24，compileSdk 36
- CDN：https://aka.doubaocdn.com/s/GXT7rYsl1X

## 一、问题与根因

用户反馈：切到英文后，界面大部分仍是中文。

三个独立原因叠在一起：

| # | 原因 | 影响范围 |
|---|------|----------|
| 1 | 翻译层是遍历 Android View 树替换 TextView，Compose 不在 View 树里 | 首页、工具、收藏、游戏库、我的、更新、个人中心整页不翻译 |
| 2 | 词典只有 79 条内置兜底 | 86 个工具名与描述、页面标题、说明长句、Toast 全部缺失 |
| 3 | 切语言只 `recreate()` 当前 Activity | 其他已打开页面必须退出重进才生效 |

## 二、改动清单

| 文件 | 改动 |
|------|------|
| `src/com/roomarchive/server/I18n.java` | 重写。`dict(Context)` 先内置兜底再读 `assets/i18n_en.json` 覆盖；`t()` 精确命中 → 数字归一 `{n}` 模板命中 → 原样返回；`setEn` 递增 `lang_epoch`；新增 `epoch()` / `takeEpochChanged()`；保留 `apply(View)` |
| `kt/com/roomarchive/server/ui/Tr.kt` | 新增。`@Composable tr(zh)`、`tr(ctx, zh)`、`trf(zh, vararg)`、`trf(ctx, zh, vararg)`；`ToolItem.enName()/enDesc()/enSection()` |
| `kt/.../ui/HomeScreen.kt` | 全部中文字面量包 `tr()`，首页板块、卡片标题、按钮、提示 |
| `kt/.../ui/ToolsScreen.kt` | 工具卡、搜索框、空态、分组标题 `GroupHeader(tr(group), size)`，`groupBy` 用原始中文 key |
| `kt/.../ui/MineScreen.kt` | 我的页全部条目、语言开关、开发者入口、状态文案 |
| `kt/.../ui/LibraryScreen.kt` | 游戏库页标题、分类、空态 |
| `kt/.../ui/IKApp.kt` | 底部导航四项、返回处理提示 |
| `kt/.../MainActivity.kt` | 首页启动态、公告、更新提示（非 Composable 上下文改用 `tr(ctx,…)`） |
| `kt/.../ProfileCenterActivity.kt` | 个人中心全部标签、首字图标、按钮、Toast |
| `kt/.../UpdateActivity.kt` | 检查更新状态、下载进度、错误文案 |
| `src/com/roomarchive/server/BaseActivity.java` | 新增 `langEpoch`，`onCreate` 记录、`onResume` 比对变化后 `recreate()` |
| `assets/i18n_en.json` | 新增，1803 条中英词条，约 95 KB |
| `build.gradle.kts` | 白名单加入 `i18n_en.json`；versionCode 442 / versionName 5.5.101 |

## 三、静态验证

```
aapt2 dump badging → versionCode='442' versionName='5.5.101'
unzip -p IK-5.5.101.apk assets/i18n_en.json → entries 1803
  "无线调试" → "Wireless ADB"
  "工具" → "Tools"
```
- 词条生成链路：源码提取 key（Compose `tr()` 162 条、工具名与描述 172 条、分组 22 条、Java 短串 1056 条、Java 长句 417 条），译文按索引回填，`bad=0` 全部命中，无手抄键。
- 词典 JSON 合法，`\n` 以真实换行存储；含 Kotlin 插值的键（如 `昵称：$nick`）在值中同位置保留 `$nick`。

## 四、真机验收点（需在手机上逐项确认）

1. 我的 → 语言，切到 English：底部四项、首页板块与卡片、工具栏标题、搜索框占位、收藏空态、游戏库分类、我的页全部条目立即变英文，无需退出。
2. 切语言后按返回键回到首页、再进工具页：全部英文（语言 epoch 全局重建生效）。
3. 工具列表逐页滑动：86 个工具名与描述均为英文，无残留中文。
4. 随机点开 5 个工具页（无线调试、沙箱、变声器、网盘解析、广告拦截）：标题、按钮、状态、Toast、说明长句为英文。
5. 切回中文：所有页面恢复中文，文案与 5.5.100 一致，无错位、无截断。
6. 覆盖安装：桌面图标、设置、已装插件、存档均保留。
7. 插件页（世界大战、3D 枪战、魔方、建家、流体玻璃、黑客模拟）保持原语言，属预期范围。

## 五、已知边界

- 插件网页是各自 WebView 的界面，语言开关不接管，本轮未动。
- Java 页面仅覆盖 `setText/setTitle/Toast/setHint/setContentDescription/new Button/new TextView` 与字符串数组字面量；工程内尚有约 1300 条更冷门中文（代码内拼接、日志、极少路径的提示），未全部入表。
- 桌面应用名（`android:label`）不随语言切换，仍显示「IK工具箱」。
- `us-dal02.altare.global:25223` 仍 503，需服务器凭据，与本版无关。
