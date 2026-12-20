# IK 工具箱 5.5.111 验收报告

- 版本：versionCode 452 / versionName 5.5.111
- 包名：com.roomarchive.server，minSdk 24，targetSdk 33，compileSdk 36
- APK：40,527,666 字节，MD5 `e944ab250a57ad40f612739f0d20d089`
- 签名：SHA-256 `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`（与 5.5.101 起一致，可覆盖安装，存档不动）
- 本轮范围：只修「切中文/英文后回首页闪退」，并加启动安全模式；上一版 12 项功能不再改动

---

## 一、这轮到底改了什么

### 1. 撤掉 RenderEffect 模糊收拢（Motion.kt）
`Reveal` 原来在内容外层套 `Modifier.blur()`（5.5.105 引入）。这块内容里面就有 `GlassCard(hazeState)`，Haze 自己也是 RenderEffect。两层硬件层嵌套，在部分机型上一崩就是渲染线程的 native crash —— 这种崩溃 Java 的 UncaughtExceptionHandler 抓不到，所以「崩溃记录」里看不到东西，用户只看到秒退。

现场吻合点：切完语言回首页时，首页会重新组合，`Reveal` 从 0 重新走动画，模糊层重新套上，正好是崩溃那一瞬间。

现在：模糊整段删除，只保留淡入 + 上浮（16dp）+ 2% 轻微缩放。视觉差异很小，但不再有任何嵌套硬件层。

### 2. 切语言后不重播入场动画（Motion.kt）
`Reveal` 读到 `LangTick.version > 0` 时直接按完成态渲染、动画时长 0。切过一次语言后，页面重排不再和动画抢同一帧。

### 3. 语言切换改为整棵页面子树重建（IKApp.kt）
`HorizontalPager` 的内容包了 `key(langTick)`。以前是 bump 版本号让每个 `tr()` 自己重组，大量 `remember` 原地失效、新旧语言混在同一棵树里；现在整棵子树丢掉重建，状态干净。
`rememberPagerState` 在 key 外，页码不会跳。

### 4. 触发点挪出事件栈（MineScreen.kt / MainActivity.kt）
- 「我的 → 语言」点击回调里不再同步 bump，改为 `Handler.post { LangTick.bump() }`，让手势事件先出栈。
- `MainActivity.onResume` 的语言刷新同样改成 post，不在生命周期回调里直接写 Compose 状态。

### 5. 页码兜底（IKApp.kt）
`Tab.entries[pager.currentPage]` / `Tab.entries[page]` 全部换成 `getOrElse { Tab.Home }`，翻页动画被打断时不再抛 IndexOutOfBounds。

### 6. 流体时钟副作用化（IKApp.kt）
`FluidClock.enabled = !lowRam` 从组合体挪进 `LaunchedEffect(lowRam)`，避免组合期写全局状态再触发一轮重组。

---

## 二、启动安全模式（新增 SafeMode.java）

为什么加：如果这条路上还有没想到的崩点、而且是渲染线程 native 崩溃，Java 抓不到堆栈，用户就会卡在「打开 → 秒退」的循环里，连「我的 → 崩溃记录」都进不去。所以这层不看原因，只看结果。

判定逻辑（`SafeMode.onAppStart`，在 `Application.onCreate` 里调）：
1. 每次启动写 `boot_at`；主界面第一帧出来 1.2 秒后写 `ui_ready_at`（`MainActivity` 里调 `SafeMode.onUiReady`）。
2. 下次启动时，若 `boot_at > 0` 且 `ui_ready_at < boot_at`（上次没活到界面出来），或 `crash/last.txt` 的修改时间 ≥ 上次 `boot_at`，判定上次异常退出。
3. 判定异常退出且当前是英文时：把 `crash/last.txt` 另存为 `crash/last_en.txt`，`I18n.setEn(false)` 回落中文，标记 `fell_back`。
4. 主界面 `onResume` 里 `SafeMode.consumeFallback` 消费一次，弹提示：「上次英文界面异常退出，已自动切回中文。堆栈在「我的 → 崩溃记录」」。

效果：即使还崩，也只崩一次，下次一定能进 App，并且证据留在 `last_en.txt`。

## 三、崩溃记录页加了两个按钮（CrashLogActivity.java）

- **切回中文并重启**：`I18n.setEn(false)` + 回 `MainActivity`，卡在英文闪退时的自助出口。
- **复制英文留档**：只在存在 `crash/last_en.txt` 时显示，把安全模式存下的那份英文崩溃原文复制出来。

---

## 四、真机验证步骤（按顺序走）

1. **安装覆盖**：直接装 5.5.111，确认版本号显示 5.5.111 (452)，存档/收藏/品牌名都在。
2. **A 路径（本次主修）**：首页 → 我的 → 点「语言」切英文 → 立刻点底部「Home」回首页 → 观察是否闪退。重复 5 次。
3. **B 路径（相邻页）**：英文下在 Home / Tools / Favorites / Games / Mine 之间来回切 10 次，每页滚动到底再回。
4. **C 路径（进出前后台）**：英文下按 Home 键回桌面 → 再切回来，重复 3 次。
5. **D 路径（重启进程）**：英文下「最近任务」上滑杀掉 → 重新打开，确认语言还是英文、界面正常。
6. **E 路径（安全模式自测）**：装好后进「我的 → 崩溃记录」，点一次「切回中文并重启」，确认能回到中文主界面。
7. **F 路径（崩溃记录）**：若任何一步崩了，重开 App 看是否出现「已自动切回中文」的提示，然后进「我的 → 崩溃记录」，点「复制英文留档」，把内容发出来。

> 如果 2 路径仍然闪退，请务必走第 7 步把 `last_en.txt` 的内容发出来 —— 那是渲染线程崩溃的唯一线索，有了它就能精确到具体图层。

---

## 五、英文词条

`assets/i18n_en.json` 1805 → 1816 条，补的是本轮新增界面文案（安全模式提示、崩溃记录两个新按钮、语言行副标题等）。Kotlin 侧 `tr()` 用到的 key 已覆盖；Java 侧仍走 View 树替换 + 内置兜底，缺词时保留中文、不会崩。

## 六、已知边界

1. 分词化拆分 2800 行的 `RemoteControlActivity` 依旧不做（风险大于收益，与本轮无关）。
2. 本轮没有改模拟来电、手机控手机、插件；插件不用跟着更新。
3. 安全模式的判定依赖「界面就绪」标记，冷启动特别慢的机型（>1.2 秒才出首帧）理论上可能被误判一次，后果只是回落到中文并提示，不影响数据。
4. 如果崩溃发生在渲染线程且是驱动级 SIGSEGV，任何 Java 侧兜底都无法在崩溃当场拦住，只能靠下次启动回中文（就是本轮做的事）。
