# 世界大战 9.5.0 验收报告

## 交付物

- 插件包：`worldwar-9.5.0.zip`
- 大小：661,596 字节
- MD5：`cdcab63b48f68dcd7f7e0909f1051b61`
- CDN：`https://aka.doubaocdn.com/s/iHJhTXFF1L`（GET 回读 661,596 字节，MD5 一致）
- 包内文件：`worldwar.html`、`worldwar.engine.js`、`worldwar.data.js`、`worldwar.map.js`、`worldwar.i18n.js`、`ik-orient.js`
- 本次改 `worldwar.html`（677,297 字节）和 `worldwar.engine.js`（290,739 字节）；数据、地图、i18n、强制横屏脚本未改。

## 版本

- 页面版本 `VERSION = 9.5.0`，`WW_VER = 9.5.0`。
- 帮助/版本清单 55 项（9.4 为 50）。
- 控制台输出：`[WW] 9.5.0 waypoint retreat & route persistence loaded · 55 items`。

## 代码检查

- 7 段 `<script>` 全部通过 `node --check`。
- `worldwar.engine.js` 通过 `node --check`。
- 390×844、844×390、1280×720 三尺寸加载，无 `pageerror`。

## 功能验收

1. 多省路线样本：奥地利·中 → 奥地利·西 → 德国·南 → 德国·西南，4 个省，`hops=3`，`path=[633,634,646,648]`。
2. 起步：军团在奥地利·中，设置 `rpath` 后第 1 tick 从 `rpi=0` 切到 `rpi=1`，目标为奥地利·西。
3. 逐省推进：连续 tick 后，军团先接近奥地利·西（距离 3.29 → 2.59 → 1.89 → 1.19 → 0.49），到 0.49 后 `rpi` 从 1 切到 2，目标变为德国·南。
4. 不会跳过中间省：`rpi=1` 时目标始终是奥地利·西，`rpi=2` 后才变德国·南。
5. 走完整条路线：15 tick 后 `retreat=false`、`rpath=null`、`rpi=0`、`tf=648`（德国·西南），补给恢复到 `0.9209`，符合“走完才停止并恢复”。
6. 一键回撤写入路线：点击「断补军团回撤」后，军团 `retreat=true`、`rto='德国·西南'`、`rt=648`、`rpi=0`、`rpath=[633,634,646,648]`，路线完整写入。
7. 路线存档：中途存成 `rtx=12.3/rty=45.6/rt=762/rto='捷克·西'/rpath=[633,762]/rpi=1`，`restore` 后这些字段原样读回，`retreat=true`。
8. 路线中断：把第 2 段省改归敌国后 tick，`rpath=null`、`rpi=0`、`rtx=null`、`rto='首都（路线中断）'`、`rt=-1`，不再朝原目标硬走；军团远离首都时保持 `retreat=true` 回都。
9. 旧存档兼容：把军团数组截到 15 项（9.4 格式）后 `restore`，读回 `rpath=null`、`rpi=0`、`rt=-1`，无异常。
10. 告急卡路段：回撤中的断补行按 `rpi` 显示「第 N/M 段」，`rpi=2`、路线 4 省时显示「第 3/4 段」。
11. 无路线：仍显示「首都（无陆上路线）」，不显示路段；路线中断显示「首都（路线中断）」。

## 回归

- 手机 390×844：军事页 `scrollWidth=366`、`clientWidth=366`，无横向溢出。
- 横屏 844×390：军事页 `scrollWidth=820`、`clientWidth=820`。
- 桌面 1280×720：军事页 `scrollWidth=1256`、`clientWidth=1256`。
- 三尺寸均无 `pageerror`。

## 边界

- 路线按省中心逐段移动，不是道路级导航。
- 出发后不实时重算新路线；途经省失守或断补时中断并回都。
- 首都安全仍由原有补给、战斗逻辑判断，本版不额外承诺首都一定安全。
