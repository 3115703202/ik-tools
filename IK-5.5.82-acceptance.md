# IK工具箱 5.5.82 验收报告（第二批 · 体验第一版）

- 版本 5.5.82 / versionCode 423，40,036,140 字节，MD5 112d23ac70cbef916073a68b75d4d2a6
- 签名证书 SHA-256 4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598，与 5.5.81 一致，可直接覆盖安装
- 直链 https://aka.doubaocdn.com/s/Bqg4ZnsoGF（回验 200，字节数与 MD5 一致）

## 改动与验证

| 项 | 改动 | 验证 |
| --- | --- | --- |
| 更新下载 | 主源 → GitHub Release 备用源 → 内置直链，三段依次尝试 | 代码审查 + 编译进包 |
| 换源追踪 | 每次切换写 DiagLog，日志里能看到换了哪个源 | 同上 |
| 清单 | latest.json 新增 mirror 字段，指向 Release 资产 | release-check 第 4 项 |
| 官网 404 | 新增 404.html，深色玻璃样式，带回首页与版本列表 | 线上可访问 |
| 手机吸底下载 | ≤640px 固定底部下载条，env(safe-area) 适配 | 线上页面含 .bottom-cta |
| 无障碍 | 下载按钮补 aria-label | 线上源码检查 |

## 核查后无需改动的条目

- 世界大战存档：SAVE_TMP → 读回校验 → 替换 SAVE_KEY → 保留 SAVE_BAK，SAVE_SCHEMA=3
- 相机：Camera.open 双档回退 + 参数设置全程 try/catch
- 3D 枪战开镜灵敏度滑杆、魔方步骤中文说明、桌面搜索与最近使用：均已存在

## 自检

`bash tools/release-check.sh IK-5.5.82.apk` 全绿：版本三处一致、plugins.json 验签通过、APK MD5 与签名有效、10 个下载点 200、官网与 raw 镜像 versionCode=423。
