# 世界大战 9.7.0 验收报告

## 交付物

- 插件包：`worldwar-9.7.0.zip`
- 大小：662,231 字节
- MD5：`f5b91e7e38872027314310f381b9e9fa`
- CDN：`https://aka.doubaocdn.com/s/nWTUoHIP9Y`（GET 回读 662,231 字节，MD5 一致）
- 包内文件：`worldwar.html`、`worldwar.engine.js`、`worldwar.data.js`、`worldwar.map.js`、`worldwar.i18n.js`、`ik-orient.js`
- 本次改 `worldwar.html`（678,034 字节）和 `worldwar.engine.js`（291,756 字节）。

## 版本

- 页面版本 `VERSION = 9.7.0`，`WW_VER = 9.7.0`。
- 帮助/版本清单 63 项（9.6 为 59）。
- 控制台输出：`[WW] 9.7.0 waypoint billet & current province supply loaded · 63 items`。

## 代码检查

- 7 段 `<script>` 全部通过 `node --check`。
- `worldwar.engine.js` 通过 `node --check`。
- 390×844、844×390、1280×720 三尺寸加载，无 `pageerror`。

## 功能验收

1. 出发省断补：奥地利·中 `_cut=true`、补给 0.4；`a.tf=633`，`supplyOf` 返回「奥地利·中 · 断补 · 0.4」。
2. 抵达第 2 省：连续 6 tick 后，`a.tf=634`（奥地利·西），`rpi=2`，路线仍为 `[奥地利·中, 奥地利·西, 德国·南, 德国·西南]`。
3. 补给跟着换省：同样 6 tick 后，`supplyOf` 返回「奥地利·西 · 补给 0.994 · 本土补给」，不再报出发省断补。
4. 驻扎序列：完整 4 省回撤中，`a.tf` 依次为 奥地利·中（5 tick）→ 奥地利·西（4 tick）→ 德国·南（5 tick）→ 德国·西南。
5. 走完：15 tick 后 `retreat=false`、`tf=648`（德国·西南）、`rpath=null`、`rtr=0`、`rnew=false`，补给 0.9209。
6. 改道排除当前省：自动改道时 `a.tf` 设为新路线起点省；`safeRetreat` 的 `cur !== a.tf` 生效，不再把当前省当目标。
7. 存档：`a.tf` 仍在 `[5]`，中途存档读回最后抵达省；9.5/9.6 的 17/18 项数组不受影响。
8. 三尺寸：手机 390×844 `scrollWidth=366/clientWidth=366`；横屏 844×390 `820/820`；桌面 1280×720 `1256/1256`，无横向溢出。

## 回归

- 9.6 的断补/被围路段改道仍生效。
- 9.5 的逐省移动、路线存档仍生效。
- 9.4 的 15 项旧存档仍按无路线读回。
- 截图：`/tmp/ww97-tf.png`、`/tmp/ww97f-m.png`、`/tmp/ww97f-l.png`、`/tmp/ww97f-d.png`。

## 边界

- 移动途中仍显示上一个已抵达省，到省中心才更新。
- 补给按省值判断，不做经纬度插值。
