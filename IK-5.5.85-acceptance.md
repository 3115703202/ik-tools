# IK工具箱 5.5.85 验收报告（第二批收尾 · 桌面检索层）

- 版本 5.5.85 / versionCode 426，40,041,124 字节，MD5 f17b96e6822de03f96ac121813c67947
- 签名 SHA-256 4018e1d2…b2598，与 5.5.84 相同，可覆盖安装
- 直链 https://aka.doubaocdn.com/s/y0btx3MTO9（回验 200、字节数/MD5 一致）

## 改动与验证

| 项 | 改动 | 验证 |
| --- | --- | --- |
| 分类 tab | 由 Tools.ALL 首现顺序生成，含「全部」，选中写 SP key `category` | 源码检查；分组来源 = Tools.groupOf，与主界面同源 |
| 拼音索引 | Tools.PINYIN 表，79 个功能 id 全量登记（全拼 + 首字母） | 编译通过；抽查 bianse→realtimevoice、mf→cube、qz→fps、jsq→calc、tq→weather、xzycj→download |
| 匹配逻辑 | 名称/描述/id/拼音四路归一化匹配（小写、去空格、去连字符） | 源码检查 |
| 结果计数 | 有筛选条件且命中>0 时显示「找到 N 个功能」 | 源码检查 |
| 空态三态 | 搜索无结果（带清空按钮）/ 分组为空（回到全部）/ 最近为空（提示） | 源码检查 |
| 最近使用 | 上限 8 条、去重置顶、长按置顶、一键清空 | 源码检查 |

## 自检

`bash tools/release-check.sh IK-5.5.85.apk`：版本三处一致、plugins.json 验签、APK MD5/签名、下载点探活、官网与 raw 镜像，全绿。

## 已知边界

- 拼音表是手写维护的，新增工具若忘记登记，只能按中文/描述/id 搜到，不会报错。
- 拼音只做包含匹配，没做多音字与模糊纠错（如 chuang/chang）。
