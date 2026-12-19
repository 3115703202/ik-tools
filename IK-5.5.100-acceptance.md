# IK 工具箱 5.5.100（versionCode 441）验收 — P3 降级与无障碍

阶段：P0 动效统一（5.5.97）→ P1 玻璃三个面（5.5.98）→ P2 设计令牌（5.5.99）→ **P3 降级与无障碍（本版）**

## 一、本版做了什么

| # | 改动 | 落在哪 |
|---|---|---|
| 1 | 设备档位判定 `GlassQuality`：低内存机 / totalMem ≤ 3GB → `fallback`，省电模式 → `eco`，其余 `auto` | 新增 `src/com/roomarchive/server/GlassQuality.java` |
| 2 | 三条玻璃条按档位注入：非 auto 时调 `FluidGlassMaterial.setQuality(...)`，只调一次 | `GlassStrip.inject()` |
| 3 | 独立玻璃页同样按档位初始化，只跑一次；用户手动改质量后本页不再覆盖 | `FluidGlassActivity.applyQualityOnce()` |
| 4 | 系统关动画（`ANIMATOR_DURATION_SCALE ≤ 0.01`）→ 加 `ik-reduce` class，卡片 `transition:none`、漂移层 `animation:none` | `GlassStrip.inject()` 的 CSS + `FluidGlassActivity` 注入样式 |
| 5 | 每条玻璃条内置原生兜底：渲染完成 1.6 秒还没有 `.fg-card` → 隐藏 WebView，换成原生玻璃风格文字条 | `GlassStrip.Host` / `buildFallback()` |
| 6 | 渲染进程被杀（`onRenderProcessGone`）不再连带宿主闪退，直接切兜底条 | `GlassStrip.create(...)` 的 WebViewClient |
| 7 | 独立玻璃页渲染进程退出时换成「点此重新加载」静态页，可 `recreate()` 恢复 | `FluidGlassActivity.showDeadTip()` |
| 8 | 三个宿主页（首页 / 关于 / 插件中心）改用 `GlassStrip.Host`，刷新与销毁走 Host | DesktopActivity / AboutActivity / PluginCenterActivity |

档位判定阈值：

- `isLowRamDevice()` 为真 → `fallback`
- `MemoryInfo.totalMem ≤ 3 GB` → `fallback`（不建 GL 上下文，走上游 `.fg-card.is-fallback` 的 CSS 漂移底）
- `PowerManager.isPowerSaveMode()` → `eco`（降帧降粒子，玻璃仍在流动）
- 以上都不命中 → `auto`（引擎自判，有 WebGL 就 high/balanced）

顺序上先判低内存再判省电，因为低内存机即使不开省电也扛不住 GL。

## 二、兜底条长什么样

不是白屏，也不是一块灰。左侧 `静态玻璃 · 已降档`（9sp 字号、字距 0.08），中间一行真实数据 `沙箱 N 个 · 占用 X MB · 插件 N 个 · v5.5.100`，右下 `点此打开完整玻璃` 蓝色可点，整块背景是 8% 白 + 18% 青色描边 + 圆角跟随 `UiTokens.stripRadius`。点一下直接进独立玻璃页。

## 三、视觉核对

本地 Chromium 强制 `setQuality('fallback')` + `ik-reduce` 截图（500×340）：卡片渐变底完整、标题与数值可读、无空白区块，说明无 WebGL 时上游 CSS 漂移版能独立撑住版面。`eco` 档位依赖真实 GL，只能在真机看。

## 四、真机验收 5 条

1. 正常机：首页/关于/插件中心三条玻璃外观与 5.5.99 一致，独立页六卡仍流动
2. 打开系统省电模式 → 重进这三个页面，玻璃降为 `eco`，独立页设置面板里质量显示 eco（退出省电后可在面板手动调回）
3. 系统「开发者选项 → 动画时长」设为关闭 → 玻璃卡片无过渡、无漂移，页面切换也不做过渡
4. 内存极小的机器（或开发者选项限制后台）→ 玻璃条显示静态兜底条而不是空白，点它能进独立玻璃页
5. 强制停止 WebView 渲染进程（开发者选项「不保留活动」或低内存压力下）→ 宿主 App 不闪退，玻璃位置出现兜底条

## 五、已知边界

- 条带的档位会写进玻璃页同用的 `ik_fluid_glass_v1` 偏好（上游 `setQuality` 自带 `saveSettings`）。所以在省电/低内存状态下开一次玻璃页，面板质量会显示 eco/fallback；退出该状态后需在面板手动调回。这是「宁可省电也不偷偷跑 GL」的取舍。
- `eco` 与 `fallback` 的具体帧率由上游 profile 决定，本版没有改引擎参数。
- 独立玻璃页的兜底是整页替换，不保留卡片骨架；这是有意的，避免半死状态。
- 系统 `AlertDialog` 窗口动画依旧跟随系统，不参与本套降级。

## 六、覆盖安装

签名证书 SHA-256 `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`，与 5.5.99 一致，直接覆盖安装，沙箱应用、插件、存档、设置全部保留。

- 包体 40,373,285 B（38.50 MB）
- MD5 `f23a70ea53d1fceefeb067077f6637a1`
