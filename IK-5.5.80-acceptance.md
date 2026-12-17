# IK工具箱 5.5.80 验收报告

- 版本 5.5.80 / versionCode 421，包大小 40,035,496 字节，MD5 c529d3f3374c27aa7780fe0422e351fe
- 签名证书 SHA-256 4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598，与 5.5.79 一致，可覆盖安装并保留存档
- 修复项：穿透内核（TunnelService / ServerActivity 自动下载）、下载中心两个条目、网络测速两条测试地址、更新兜底直链，全部换为 2026-12-17 重新上传的有效短链
- 内置插件兜底清单同步新链接，世界大战兜底 9.13.0 → 9.24.0，3D 枪战兜底 1.3 → 1.4
- 编译期校验：classes2.dex 内已包含 UJHdONTjaZ / Oeg0Yn6mk6 / VrQfifMofQ / crLB29vsPd / pYuZ8ncrt4 / ZaxewKMz0A 六个新短链
- 线上清单：plugins.json catalogVersion 66 签名校验通过；latest.json 与本包 MD5 一致
- 兼容：targetSdk 33、minSdk 24，未改动任何业务逻辑与 UI
