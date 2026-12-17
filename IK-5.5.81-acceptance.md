# IK工具箱 5.5.81 验收报告（三批次 · 第一批「止血」）

- 版本 5.5.81 / versionCode 422，40,035,784 字节，MD5 5182742f4486a9b121e79570a4e6ce29
- 签名证书 SHA-256 4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598，与 5.5.80 完全一致 → 可直接覆盖安装、保留全部数据
- 直链：https://aka.doubaocdn.com/s/YIVSkmPgle（302→CDN，回验字节数 40,035,784、MD5 一致）

## 本批改了什么

| 链路 | 改动 | 验证方式 |
| --- | --- | --- |
| 安装 | `InstallerActivity.preflight` 新增 1.5 倍空间预检，不足时给出「需要 X MB / 可用 Y MB」 | 代码审查 + 编译进包（InstallActivity 类在 classes.dex） |
| 安装 | 六类失败原因映射（签名冲突/降级/空间/older_sdk/ABI/未知来源）保留并统一出口 | 同上 |
| 更新 | `UpdateChecker` 兜底版本、versionCode、URL 三者同源到 5.5.81 | 解包 grep 常量 |
| 更新 | 多源清单并发取最高 versionCode，防 CDN 旧缓存盖住新版 | 代码审查 |
| 发布 | 新增 `tools/release-check.sh`：版本三处一致、清单验签、APK MD5+签名、全下载点探活、官网/raw 同步 | 本地实跑，输出「自检通过」 |
| 官网 | 首页/下载区/OTA/日志同步 5.5.81，日志 41 条 | release-check 第 1 项 |

## 自检结果（tools/release-check.sh）

- version.txt / latest.json / index.html OTA 三处一致：通过
- plugins.json 签名验签：通过
- APK MD5 与清单一致、apksigner 证书有效：通过
- 10 个下载点（APK + 9 个插件）全部 200 且字节数一致：通过
- 官网 latest.json 与 raw 镜像 versionCode 同步：通过

## 兼容

minSdk 24 / targetSdk 33，未改 UI 结构与业务逻辑，只加校验与提示。
