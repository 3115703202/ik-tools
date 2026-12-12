# IK工具箱 5.5.74 验收报告

- 版本：5.5.74 / versionCode 415
- 构建时间：2026-12-13
- APK：`IK工具箱-5.5.74.apk`
- 大小：40,019,572 bytes
- MD5：`e7ed68befec1648172a21152b64a6cf2`
- SHA-256：`6e5fdcec6e687a8a17263fa90a5d57809452df6fede20eee0bf548b355739446`
- 构建命令：`gradle assembleRelease --offline --no-daemon --exclude-task lintVitalAnalyzeRelease --exclude-task lintVitalReportRelease`

## 一、本轮需求

1. 在 IK 工具箱「我的」页面新增开发者入口。
2. 入口需要输入开发者口令才能进入。
3. 进入后集中打开之前已内置的网页与网页壳工具。

## 二、源码实现点

| 文件 | 实现内容 |
|---|---|
| `kt/com/roomarchive/server/ui/MineScreen.kt` | 「我的」页新增“开发者入口”行；未通过口令校验前只显示入口，不直接展开网页列表。 |
| `kt/com/roomarchive/server/ui/MineScreen.kt` | 新增口令弹窗：复用现有后台口令存储与失败锁定规则，口令只做数字输入，不在界面展示。 |
| `kt/com/roomarchive/server/ui/MineScreen.kt` | 新增开发者网页弹窗：按注册表 ID 启动 `worldwar`、`fps`、`cube`、`shikong`、`browser`、`webapp`。 |
| `kt/com/roomarchive/server/ui/ToolRepo.kt` | 未改启动逻辑；开发者列表仍走既有 `ToolRepo.launch()` 链路，避免另造一套 Activity 跳转。 |
| `build.gradle.kts` | 版本升到 `5.5.74`，versionCode `415`。 |

## 三、自动回归与校验

- `compileReleaseKotlin` 退出码 0，无编译错误。
- `assembleRelease` 退出码 0，成功生成 Release APK。
- `aapt dump badging` 显示：`package='com.roomarchive.server' versionCode='415' versionName='5.5.74'`。
- DEX 内已检索到开发者入口文案：`开发者入口`、`开发者网页`、`内置网页 / 测试页`、`密码进入`。
- 开发者列表使用的注册表 ID：`worldwar`、`fps`、`cube`、`shikong`、`browser`、`webapp`。
- `latest.json`、`plugins.json` 本地解析通过；既有插件清单签名与公钥验签链路未被本轮改动。

## 四、已知限制

1. 云端 VM 没有 Android 真机 / Shizuku 环境，无法完成口令弹窗、网页壳点击和真机跳转回归。
2. 开发者入口口令复用本机后台访问口令；若本机此前修改过后台口令，开发者入口同样使用修改后的口令。
3. 内置网页首次加载仍按原逻辑读取 APK 内置资源；插件缺失时由对应网页壳回退到插件目录或在线资源。

## 五、发布链接

- CDN APK：`https://aka.doubaocdn.com/s/5aI9VT2MJH`
- GitHub Release：`https://github.com/3115703202/ik-tools/releases/tag/5.5.74`
- GitHub 源码：`https://github.com/3115703202/ik-tools`
- GitHub Pages：`https://3115703202.github.io/ik-tools/`
