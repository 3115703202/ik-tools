# IK工具箱 5.5.84 验收报告（打开方式直达静默安装）

- 版本 5.5.84 / versionCode 425，40,037,720 字节，MD5 0da19e002959a2593b4e5290ac28dfde
- 签名 SHA-256 4018e1d2…b2598，与 5.5.83 相同，可覆盖安装
- 直链 https://aka.doubaocdn.com/s/uW8CRKYiOU（回验 200、字节数/MD5 一致）

## 改动与验证

| 项 | 改动 | 验证 |
| --- | --- | --- |
| 打开方式 | InstallerActivity exported + VIEW/SEND（content/file、apk MIME、.apk pathPattern） | `aapt dump xmltree` 确认 exported=true、VIEW/SEND 过滤器共 4 条入包 |
| 导入 | handleIncoming → importUri(uri, autoSilent=true) | 源码检查，复用原有 ZIP 头/大小校验 |
| 静默优先级 | Shizuku/核心 → Root → 系统安装器 | 源码检查（canSilentInstall / hasRoot） |
| 临时包清理 | 静默安装成功后 cleanupImported() | 源码检查 |
| 非 APK 提示 | .7z/.zip 直接提示先解压 | 源码检查 |
| 清单 | latest/version/index OTA/notice 同步 425 | release-check 第 1、5 项 |

## 自检

`bash tools/release-check.sh IK-5.5.84.apk`：版本三处一致、plugins.json 验签、APK MD5 与签名、下载点探活、官网与 raw 镜像 425，全绿。

## 已知边界

- MIUI / ColorOS 等定制系统会把第三方「打开方式」收进「更多」菜单，需要多点一次。
- 若系统给的 URI 无法读（部分网盘 App 私有内容 URI），会提示导入失败并回退到「选文件」。
