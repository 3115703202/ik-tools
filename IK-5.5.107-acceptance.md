# IK 工具箱 5.5.107 验收记录（versionCode 448）

- 产物：`IK-5.5.107.apk`，40,443,258 B，MD5 `b731c208519e863abc997f3728302698`
- 签名 SHA-256：`4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598`（覆盖安装保留数据）
- CDN：APK `https://aka.doubaocdn.com/s/bDoPHdr3xJ`；完整包 `https://aka.doubaocdn.com/s/prBAKdMTrX`（210,462,942 B）

## 一、现象

系统「通话账户」页只看到「SIM1 / 游龙电话模拟」，没有 IK 工具箱。

## 二、原因

5.5.106 注册的是 `CAPABILITY_SELF_MANAGED`（自管）账号。按 Android 设计，自管账号**不会**出现在系统「通话账户」列表，列表只展示 `CAPABILITY_CALL_PROVIDER` 账号。游龙电话模拟就是 CALL_PROVIDER，所以它在列表里；IK 的账号确实注册了，只是类型决定它不显示。

## 三、改动

| 项 | 内容 |
| --- | --- |
| 主账号 | `ik_sim_call` 改为 `CAPABILITY_CALL_PROVIDER`，label「IK 模拟通话」，shortDescription「IK 工具箱 · 系统级模拟来电」，只支持 `iksimcall`，不认领 `tel:` |
| 兜底账号 | 新增 `ik_sim_call_sm`，`CAPABILITY_SELF_MANAGED`，同一个 ConnectionService，不进列表，专门保来电能响 |
| 发起来电 | 先走主账号 `addNewIncomingCall`；被拒（账号没启用 / 无 CALL_PHONE / ROM 拦截）→ 自动用兜底账号再发一次，仍失败才把两条异常一起写到 `lastError` |
| 权限 | manifest 新增 `CALL_PHONE`（CALL_PROVIDER 账号发起系统来电的前置校验） |
| 注册流程 | 点按钮一次申请「电话」+「通话状态」两个权限，通过后立即注册并 toast 结果 |
| 页面状态 | 已开启 → 绿色「★ 已注册并开启 · 系统「通话账户」里能看到「IK 模拟通话」」；已注册未开 → 橙色「● 已注册，但「通话账户」里的开关还没打开」；失败 → 红色带异常 |
| 幂等 | 账号存在且能力一致、不认领 tel 就直接复用，不撤销重建 |

## 四、真机验收点

1. 进模拟来电 → 点「注册 / 系统通话账户」→ 授予电话、通话状态权限 → toast 注册成功。
2. 打开系统设置「通话账户」→ 列表里出现「IK 模拟通话」，开关可点（与游龙并列）。
3. 把开关打开 → 回 App 状态行变绿色。
4. 发起来电 → 系统电话界面全屏响铃，显示来电人与号码，可接听 / 拒接，计时正常。
5. 把开关关掉再发起来电 → 仍应响铃（走自管兜底），状态行提示开关未开。
6. 拨普通电话 → 不应弹「用哪张卡 / 选择账号」，IK 账号不认领 tel。
7. 换 SIM 卡、开关飞行模式后再进 → 账号不被撤销，列表里仍在。

## 五、已知边界

- 部分 ROM 的「通话账户」页对第三方 CALL_PROVIDER 账号只读展示、不给开关，这时来电走自管兜底，功能不受影响。
- 未授予 CALL_PHONE 时主账号发不起来电，会自动回落兜底通道，状态行会写明原因。
- 本版只改模拟来电链路，UI/流体玻璃与 5.5.106 一致。
