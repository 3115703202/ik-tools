# IK工具箱 5.5.83 验收报告（第二批 · 体验第二版）

- 版本 5.5.83 / versionCode 424，40,036,572 字节，MD5 101e1bdf183a5fdea9c66a249a24c4b8
- 签名 SHA-256 4018e1d2…b2598，与 5.5.82 一致，可覆盖安装
- 直链 https://aka.doubaocdn.com/s/fgvd9NBWUi（回验 200、字节数与 MD5 一致）

## 改动与验证

| 项 | 改动 | 验证 |
| --- | --- | --- |
| 3D 枪战键位 | V59.ui{joy,btn,hudA} + v59ApplyUI()，摇杆/6 个按钮 zoom、HUD opacity | 解包 assets/fps3d.game.js 确认含 v59ApplyUI；node --check 语法通过 |
| 持久化 | ik_fps_v59 增加 ui 字段，进游戏自动套用 | 源码检查 |
| 恢复默认 | 面板「恢复默认」一键回 1.0/1.0/1.0 | 源码检查 |
| 变声器诊断 | shizukuChip / injectChip 绑定 diagnoseShizuku | 源码检查，编译进包 |
| 清单/官网 | latest.json、version.txt、index.html OTA、notice.json 同步 424 | release-check 第 1/5 项 |

## 自检

`bash tools/release-check.sh IK-5.5.83.apk`：版本三处一致、plugins.json 验签、APK MD5 与签名、10 个下载点探活、官网与 raw 镜像 424，全绿。
