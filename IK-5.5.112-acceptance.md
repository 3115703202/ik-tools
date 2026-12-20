# IK 工具箱 5.5.112 验收报告

- 版本：versionCode 453 / versionName 5.5.112
- 包名：com.roomarchive.server，minSdk 24，targetSdk 33，compileSdk 36
- APK：40,527,758 字节，MD5 `63abe34194e660073cfc7e7a33dbbcc9`
- 签名：SHA-256 `4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`（与 5.5.101 起一致，可覆盖安装）
- 本轮范围：按用户回传的崩溃堆栈，推翻上一版的渲染层判断，重做「切语言」这条路的实现；新增稳定模式

---

## 一、堆栈读出来的事实

用户回传的堆栈（下半截）：

```
at kotlinx.coroutines.DispatchedTask.run(DispatchedTask.kt:104)
at androidx.compose.ui.platform.AndroidUiDispatcher.performTrampolineDispatch(AndroidUiDispatcher.android.kt:79)
at androidx.compose.ui.platform.AndroidUiDispatcher.access$performTrampolineDispatch(AndroidUiDispatcher.android.kt:41)
at androidx.compose.ui.platform.AndroidUiDispatcher$dispatchCallback$1.run(AndroidUiDispatcher.android.kt:57)
at android.os.Handler.handleCallback(Handler.java:966)
at android.os.Handler.dispatchMessage(Handler.java:110)
...
Suppressed: kotlinx.coroutines.internal.DiagnosticCoroutineContextException:
[androidx.compose.ui.platform.MotionDurationScaleImpl@c04121c,
 androidx.compose.runtime.BroadcastFrameClock@8e86e25,
 StandaloneCoroutine{Cancelling}@2245bfa,
 AndroidUiDispatcher@add85ab]
```

结论三条：

1. **不是 native 崩溃**。异常从 `DispatchedTask.run` 抛到主线程 `Handler.dispatchMessage`，是普通 Java/Kotlin 异常，`CrashLogger` 能落盘 —— 这解释了为什么这次「崩溃记录」里有内容，而前几次是空的。
2. **发生在 Compose 的 UI 调度器上**，也就是跑在 `AndroidUiDispatcher` 里的协程任务：重组、`LaunchedEffect`、`rememberCoroutineScope().launch` 都在这个队列里。
3. 上下文是 `StandaloneCoroutine{Cancelling}` —— 异常抛出时这个协程正处于取消过程，`DiagnosticCoroutineContextException` 是作为 suppressed 挂上去的，真正的异常在堆栈最顶部（本次截图没拍到）。

据此 5.5.111 的「RenderEffect 嵌套模糊导致渲染线程崩溃」判断不成立。那一版的改动不再作为主修，但保留（少一层硬件层本身没有副作用）。

## 二、这版的改法：不再在 Compose 里切语言

三代实现的问题：

| 版本 | 做法 | 结果 |
|---|---|---|
| 5.5.109 | 点击回调里同步 `recreate()` | 宿主当场销毁，下一帧访问已拆的 composition → 崩 |
| 5.5.110 / 5.5.111 | `LangTick.bump()` + `tr()` 重组（111 还加了 `key(langTick)` 整树重建） | 语言状态和组合快照不一致，组合期抛异常 → 崩（本次堆栈） |
| 5.5.112 | 事件出栈后**下一帧**重建整个 Activity，Compose 里不碰任何语言状态 | 整棵树从零构建，不存在半新半旧 |

实现位置：

- `MineScreen.kt` 语言行：`I18n.setEn` → `SafeMode.clearCalm`（用户主动重试即退出稳定模式）→ `Handler.post { activity.recreate() }`；`recreate` 抛异常时回落 `LangTick.bump()`。
- `MainActivity.kt` onResume：语言 epoch 变了 → `Handler.post { recreate() }`，并用 `recreating` 一次性闸门防止重复排队。
- `IKApp.kt`：两处翻页 `scope.launch` 全部包 `try/catch`，失败退化为 `scrollToPage`。这个协程本来就跑在 `AndroidUiDispatcher` 上，没有异常处理的话，抛出来就是这次这种崩法。

## 三、稳定模式

`SafeMode` 新增 `calm` 开关：

- 触发：安全模式判定上次异常退出且当前是英文，回落中文时一并打开。
- 效果：`rememberMotionEnabled()` 直接返回 false（全部入场动画停），`IKApp` 的 `lowRam` 强制为 true（背景模糊走半透明磨砂兜底）。
- 意义：动画与模糊这两类「每帧都在跑图层」的路径整条不走，组合期异常的概率被压到最低，保证界面能开、能操作。
- 退出：用户在「我的 → 语言」再切一次即自动 `clearCalm`，重新给一次机会。

## 四、真机验证步骤

1. 覆盖安装 5.5.112，确认版本号 5.5.112 (453)，存档/收藏/品牌名都在。
2. 我的 → 语言 → 切英文：应整页重建一次（闪一下属正常），停在「我的」页，文案变英文。
3. 立刻点底部 Home 回首页，重复 5 次。
4. 英文下五页来回切 10 次，每页滚到底再回。
5. 英文下按 Home 键回桌面再切回来，重复 3 次。
6. 英文下最近任务上滑杀掉，重开，确认语言仍是英文且界面正常。
7. 若仍崩：重开 App 会自动回落中文 + 稳定模式；进「我的 → 崩溃记录」，**往上滑到最顶部**，取 `time / thread / version` 与第一行异常类型（例如 `java.lang.IllegalStateException: ...`）。顶部那几行是唯一还缺的信息。

## 五、英文词条

沿用 5.5.111 的 1816 条，本轮新增文案无新增 key。

## 六、已知边界

1. 语言切换现在是重建 Activity：切换瞬间页面会闪一下、滚动位置回到顶部，这是标准做法的代价。
2. 稳定模式会关掉全部入场动效与背景模糊，视觉朴素但稳定；主动切一次语言即恢复。
3. 如果顶部异常是「英文文案相关」（比如某条英文词条触发某处数组/格式化越界），重建也挡不住，必须拿到顶部才能精确修。这种情况下稳定模式至少保证中文下完全可用。
4. 本轮未改模拟来电、手机控手机、插件。
