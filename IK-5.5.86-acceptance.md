# IK工具箱 5.5.86 / 427 验收

## 构建
- 命令：`bash build.sh`（JAVA_HOME=/home/user/.jdk17/jdk17，ANDROID_HOME=/home/user/.android-sdk，gradle 9.3.1 --offline）
- 结果：BUILD SUCCESSFUL（两次，第二次为补版本时间线后重建）
- 产物：`build/outputs/apk/release/ik50-release.apk` → `IK-5.5.86.apk`
- 大小：40,049,376 字节（5.5.85 为 40,041,124 字节，增量 +8,252 字节）
- MD5：4c903335e8223aa0286f44dbf3e62d00

## 版本与签名
- `aapt2 dump badging`：versionCode=427，versionName=5.5.86，minSdk=24，targetSdk=33
- `apksigner verify --print-certs`：证书 SHA-256 `4018e1d2…9b2598`，与历版一致，**可直接覆盖安装、保留数据**

## 本轮改动自检
### 3D 枪战插件 1.6
- `node --check assets/fps3d.game.js` 通过（203,117 字节，原 198,761 字节）
- 新增 `fpsApplyPR()` / `IKDeviceInfo()` / `IKThermal()`，动态分辨率循环改双窗迟滞
- `v55ApplyGraphics` 统一调用 `fpsApplyPR()`，关闭阴影时同步清 scene 内 mesh 的 castShadow
- 设置页新增 `#v55tier` 读数（分级 · 像素比 · 温度），1.5s 刷新
- 打包 `IK插件-fps-1.6.zip`：11 个文件，487,916 字节，MD5 f1d5feba910f9c107104f14bcd069323
- CDN `https://aka.doubaocdn.com/s/CvJHTqJTIl`：GET 200，字节 487,916 与本地一致

### WebView 生命周期
- 新增 `WebViews.java`：递归收集页面内 WebView，`pause()` 停渲染 + 反射调用定时器接口（静态/实例两种 SDK 签名都兼容），`resume()` 反向恢复
- `BaseActivity.onPause/onResume` 统一挂接，覆盖全部 94 个继承 BaseActivity 的页面
- `ShikongActivity`、`AccountLoginActivity` 补 onPause/onResume/onDestroy，销毁时 `stopLoading → about:blank → destroy`

### 无障碍
- `Tools.touch48`：补 `setMinimumWidth(48dp)`（原仅高度）
- `P2.walk`：非 TextView 的图标签转执行 `labelOf()` 聚合子控件文字；容器已有朗读文案时把子控件设为 `IMPORTANT_FOR_ACCESSIBILITY_NO`，避免逐条念
- API 30+ 给选中态写 `stateDescription="已选中"`

### 英文壳层
- 新增 `I18n.java`：SP `ik/lang_en` + 约 150 条精确匹配词典 + `apply(View)` 视图树替换
- `BaseActivity` 在 `P2.polish` 后调用 `I18n.apply`（内容挂载与 onResume 两处）
- `IKApp.Tab` 改成 `labelZh/labelEn` + `label(ctx)`，导航文案随语言切换
- `MineScreen` 新增「语言 / Language」行，切换后 `recreate()` 生效

### 开发者后台
- `AdminBridge`：会话 12 分钟（`SESSION_MS`）超时自动上锁；`sessionOk()` 统一续期校验，替换所有裸 `unlocked` 判断
- 失败锁定 5/10/15 次 → 1/5/15 分钟；新增 `auditLog()` 与 `audit()`，最近 50 条
- `admin.html`：安全卡片改文案、加「查看操作记录」；版本卡片加「↩ 回滚上一版」，发布前把线上 version.txt 入 `ik_ver_hist`

### 插件独立 CI
- `tools/plugin_catalog.py`：show / set / verify / catver / rollback / dump
- `tools/release-plugin.sh`：dry-run 通过；实测发布 fps 1.6 全流程成功（catalog 68 → 69，ECDSA 重签 openssl 复验 Verified OK，git 080eefa，Release `fps-1.6`）

## 线上清单
- `plugins.json`：catalogVersion 69，`python3 tools/plugin_catalog.py verify` → payload 与签名一致 + openssl Verified OK
- fps 1.6（487,916 / f1d5feba…9323）、worldwar 9.25.0（690,785 / b25de69c…d9ad）均已写入 latest.json 与本仓库清单

## 未做（已与用户确认）
- 包体拆分维持单包（用户选定方案 3），本轮不处理
- 私有中转 Altare 容器停机待重启，双区域方案暂缓
