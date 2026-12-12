IK 广告拦截内置规则
===================
这些规则只用于 IK 内置浏览器的请求级拦截，不建 VPN、不修改系统。

四套列表及许可：
- AdGuard DNS 过滤（adguard_dns）：202568 个域名，184 个例外
  许可：GPLv3
  来源：https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
  主页：https://github.com/AdguardTeam/AdGuardSDNSFilter
- AdGuard 移动广告过滤（adguard_mobile）：933 个域名，2 个例外
  许可：GPLv3
  来源：https://filters.adtidy.org/android/filters/11.txt
  主页：https://github.com/AdguardTeam/AdguardFilters
- anti-AD 中国规则（anti_ad）：97213 个域名，107 个例外
  许可：MIT
  来源：https://anti-ad.net/easylist.txt
  主页：https://github.com/privacy-protection-tools/anti-AD
- EasyList China（easylist_cn）：6097 个域名，68 个例外
  许可：GPLv3 / CC BY-SA 3.0
  来源：https://easylist-downloads.adblockplus.org/easylistchina.txt
  主页：https://github.com/easylist/easylistchina

编译后只保存 64 位哈希，不保存原始域名明文；列表可按开关独立启停。
广告拦截不是万能的：它只覆盖 IK 浏览器，其他 App 内的广告不在范围内。
