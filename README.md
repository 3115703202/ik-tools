# IK工具箱 5.5.35 轻量插件版源码

- versionCode 376 / versionName 5.5.35 / targetSdk 33 / minSdk 24
- 本体只保留主壳与小资源，大资源在 `files/plugins/<id>/` 按需下载
- 构建：`./build.sh`，或 `gradle assembleRelease --no-daemon`
- 5.5.35：更新中心修复：检查更新页「IK工具箱」标题单行不折行、版本号独立成标签；OTA 改为国内加速清单 → 官网 JSON → 官网 HTML → 内置快照四源顺序取值，不再先报「官网暂不可达」；官网首页补 IK-OTA 标记，内置快照同步到 v5.5.34
- 5.5.34：魔方求解结果与播放控制移到 3D 魔方下方；上一步/下一步按当前速度单步动画，步骤条横向滑动并自动居中，手机端播放控制改为三列大按钮
- 5.5.33：魔方还原器支持手动转层、撤销/重做、复制公式与暂停状态，修复 360px 横向溢出并优化移动端结果可见性
- 5.5.32：世界大战观战、叛军 NaN、叛军读档与选国防护修复；五个浮动入口收进单一菜单
- APK：`build/outputs/apk/release/ik50-release.apk`
- 插件说明见 `PLUGINS.md`

## 目录

- `src/`、`kt/`：Java / Kotlin 源码
- `res/`、`assets/`：本体资源（assets 只留白名单）
- `libs/`：液态玻璃、TFLite、Kotlin、jsch 等依赖
- `keystore/`：签名材料，发布包与历史版本同签名
- `PLUGINS.md`：8 个扩展包的 id、大小、MD5、CDN

## 注意

- 扩展包下载/解压逻辑在 `src/com/roomarchive/server/PluginManager.java`，入口在 `PluginCenterActivity.java`
- `llama-cli` 仍在 `lib/arm64-v8a/libllama-cli.so`，不要改成 zip 插件
- 旧 `build.sh` 已替换为 Gradle 构建，旧手工脚本不再维护
