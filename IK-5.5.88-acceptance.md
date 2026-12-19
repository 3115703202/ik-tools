# IK 5.5.88 验收记录

## 版本
- versionName 5.5.88 / versionCode 429
- APK 40,310,821 字节，MD5 479582254045feb9529f0920068447e2
- 签名：release keystore（apksigner verify 通过）

## 本轮改动
| 文件 | 内容 |
|---|---|
| `src/com/roomarchive/server/AdbRemote.java`（新增） | ADB 客户端：复用 `ik_adb_key` 同一把 RSA 密钥；补 OPEN/WRTE/OKAY/CLSE 二进制流与 `sync:` 推拉文件；修正常见实现里本端/对端 id 次序（收 remote,local；发 local,remote） |
| `src/com/roomarchive/server/RemoteControlActivity.java`（新增） | 主控端页面：连接/扫描/投屏/触摸注入/按键/输入/文件/装包/卸载/脚本录制回放/画质档位 |
| `src/com/roomarchive/server/RemoteHostActivity.java`（新增） | 被控端页面：地址与端口展示、Root 一键开 5555、无线调试引导 |
| `Tools.java` | 玩机与调试组新增 `phonectrl`「手机控手机」、`phonehost`「被控端」，含拼音检索 |
| `AndroidManifest.xml` | 注册两个 Activity |
| `build.gradle.kts` | 5.5.87/428 → 5.5.88/429 |

## 功能核对
- 连接：IP+端口手填、局域网 5555 扫描、断线提示分类（超时/拒绝/不可达）、首次授权引导弹窗
- 投屏：exec:screencap 优先，失败回退「落盘 + sync 拉回」，PNG 魔数校验
- 触摸：按 FIT_CENTER 比例换算到设备像素，含横竖屏交换；点/滑/长按三态
- 文件：`sync:` SEND/RECV 实现上传下载；APK 走 /data/local/tmp + pm install -r；卸载走 pm list packages -3
- 脚本：JSON 存 SharedPreferences，含时间戳，回放按相对时间调度，可中断
- 被控端：每 2 秒刷新端口状态；Root 检测复用 WirelessDebugHelper

## 未能自动化验证
- 无真机：协议层与触摸映射只做静态核对，需在真机对连一次；若首次连接就卡在「连接中」，优先看是否被控机未弹授权或端口不是 5555
