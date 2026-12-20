# IK 工具箱 5.5.106 验收记录（versionCode 447）

- 产物：`IK-5.5.106.apk`，40,442,858 B，MD5 `03e08ba8760765f560def6885076c1e7`
- 签名 SHA-256：`4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`（与 5.5.101 起一致，可覆盖安装）
- CDN：APK `https://aka.doubaocdn.com/s/MnoVEovSim`；完整包 `https://aka.doubaocdn.com/s/ZTZfgo7K1x`（210,459,968 B）
- 完整包：`/tmp/IK-5.5.106-full.zip`

## 一、问题现象

模拟来电页点「注册 / 管理系统通话账号」后，仍停留在「当前为本机模式 · 点此注册系统通话账号」，
来电不走系统电话界面。用户反馈"又不能正常注册了"。

## 二、根因（两条叠加）

### 1. 注册成功后又被自己撤销（主因）

`SimCallConnectionService.ensureRegistered` 原逻辑：

1. `getPhoneAccount` 读到已存在账号；
2. 要求 `CAPABILITY_SELF_MANAGED` + 只认 `iksimcall` + **`accountLabel(c).equals(existing.getLabel())`**；
3. 任一条件不满足 → `unregisterPhoneAccount` 再重注册。

`accountLabel()` 取的是 `TelephonyManager.getSimOperatorName()`（为了让系统来电界面显示运营商名而不是「IK 模拟通话」）。
这个值会变：换卡、双卡切换、飞行模式、无卡启动（回落「手机」）。一变，第 2 步就判"旧账号不对"，
账号被撤销再注册；而 `SimCallActivity` 每次 `onResume`、每次进页面、点按钮都调一次 `ensureRegistered`，
形成"注册好 → 立刻被撤 → 再注册"的循环。注册状态在系统侧始终不稳定，`addNewIncomingCall` 随之失败，
页面表现为注册不上。

另外 `String.equals(CharSequence)`：系统返回的 label 若不是同一个 `String` 实现（Spanned 等），比较恒为 false，
同样触发撤销。

### 2. 回读失败被当成注册失败（次因）

`TelecomManager.getPhoneAccount` 在部分系统版本上需要 `READ_PHONE_STATE`。本应用此前**未声明**该权限，
调用会抛 `SecurityException`，被最外层 `catch (Throwable ignored) { return false; }` 吞掉。
于是即使 `registerPhoneAccount` 已经成功，方法仍返回 false，UI 回落本机模式。
所有异常都静默吞掉，页面上看不出任何原因。

## 三、改动

| 文件 | 改动 |
| --- | --- |
| `SimCallConnectionService.java` | 新增 `lastError`；新增 `safeGet` 单独兜住 `getPhoneAccount` 的安全异常；`ensureRegistered` 改为「自管账号存在且只认自定义 scheme 就直接认」，不再比对 label、不再反复撤销；回读拿不到账号时区分"缺权限"（视为成功）和"系统未保存"（记原因）；所有异常记录类名 + message |
| `SimCallConnectionService.java` | `startIncoming` 的 `addNewIncomingCall` 异常写入 `lastError`（发起来电失败原因） |
| `SimCallActivity.java` | 新增 `registerNow()`：点按钮先申请 `READ_PHONE_STATE`，随后当场注册并 toast 结果（成功 / 失败原因），再打开系统通话账号页 |
| `SimCallActivity.java` | `refreshAccountState` 失败分支改红色并直接显示 `lastError`，不再只写"当前为本机模式" |
| `SimCallActivity.java` | `onRequestPermissionsResult` 处理 `REQ_PHONE_STATE`：授予后自动重试注册；拒绝也照样注册，只是状态回读可能拿不到 |
| `AndroidManifest.xml` | 新增 `android.permission.READ_PHONE_STATE` |
| `build.gradle.kts` | 447 / 5.5.106 |

## 四、真机验收点

1. 首次进模拟来电页 → 状态行为「当前为本机模式 · 点此注册系统通话账号」。
2. 点「注册 / 管理系统通话账号」→ 弹电话状态权限 → 授予后 toast「系统通话账号已注册，来电会走系统电话界面」。
3. 返回再进页面（触发 onResume）→ 状态仍为「★ 系统通话账号已注册并启用」，不再回落到本机模式。
4. 关机重开、切飞行模式再关掉、换 SIM 卡后再进页面 → 状态仍保持已注册，不被撤销。
5. 发起模拟来电 → 系统电话界面全屏响铃，显示运营商名 + 来电人，可接听 / 拒接，计时正常。
6. 故意拒绝电话状态权限 → 仍能注册，状态行可能显示"注册失败：…"或已注册，但来电仍应响铃（self-managed 不走系统账号启用）。
7. 若真失败 → 状态行与 toast 带具体异常（如 `SecurityException：…`），可据此定位是否被 ROM 拦截。

## 五、已知边界

- 自管账号（`CAPABILITY_SELF_MANAGED`）按 Android 设计**不会**出现在系统「通话账号」列表里，
  这是正常的，不代表没注册上；判断标准是系统电话界面能不能响铃。
- 部分 ROM（小米/华为等）对第三方自管通话账号有额外开关，若仍失败，页面会给出异常类型，需要按提示去系统里放开。
- 5.5.106 只改模拟来电链路，UI/玻璃/动效与 5.5.105 一致，没有回退。
