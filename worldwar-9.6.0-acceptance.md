# 世界大战 9.6.0 验收报告

## 交付物

- 插件包：`worldwar-9.6.0.zip`
- 大小：662,074 字节
- MD5：`f14912ad5e38d027ad445c571e20847e`
- CDN：`https://aka.doubaocdn.com/s/3ilT4leqVE`（GET 回读 662,074 字节，MD5 一致）
- 包内文件：`worldwar.html`、`worldwar.engine.js`、`worldwar.data.js`、`worldwar.map.js`、`worldwar.i18n.js`、`ik-orient.js`
- 本次改 `worldwar.html`（677,713 字节）和 `worldwar.engine.js`（291,613 字节）。

## 版本

- 页面版本 `VERSION = 9.6.0`，`WW_VER = 9.6.0`。
- 帮助/版本清单 59 项（9.5 为 55）。
- 控制台输出：`[WW] 9.6.0 dynamic reroute & cut waypoint check loaded · 59 items`。

## 代码检查

- 7 段 `<script>` 全部通过 `node --check`。
- `worldwar.engine.js` 通过 `node --check`。
- 390×844、844×390、1280×720 三尺寸加载，无 `pageerror`。

## 功能验收

1. 断补路段改道：原路线 奥地利·中 → 奥地利·西 → 德国·南 → 德国·西南，把第 2 段奥地利·西设 `_cut=true` 后 tick。
2. 结果：`rnew=true`、`rtr=1`、新路线 `[奥地利·西, 德国·南, 德国·西南]`；军团原本就在奥地利·西，到点后同 tick 推进到 `rpi=1`，目标德国·南。
3. 新路线没有回到奥地利·中，而是从当前位置继续向目标走，符合“从当前位置改道”。
4. 敌省路段改道：把奥地利·西改归敌国后 tick，新路线 `[德国·南, 德国·西南]`，`rpi=0`，路线内无任何非本国省。
5. 无安全路线：全部本国省补给 0.1、第 2 段断补后 tick，`rto='首都（路线中断）'`、`rt=-1`、`rpath=null`、`rtx=null`，保持 `retreat=true` 回都。
6. 改道上限：手动把 `rtr=2`、第 2 段设敌省后 tick，不再调用改道，直接清空路线回都，`rto='首都（路线中断）'`。
7. 走完整条改道路线：9 tick 后 `retreat=false`、`rpath=null`、`rpi=0`、`rtr=0`、`rnew=false`、`tf=648`（德国·西南），补给 `0.25`。
8. 存档：`rtr=1/rnew=true/rpath=[633,634]/rpi=1` 序列化后 `restore` 原样读回。
9. 旧 9.5 存档：把军团数组截到 17 项后 `restore`，读回 `rtr=0`、`rnew=false`、`rpath=[633,634]`、`rpi=1`，不报错。
10. 告急卡：断补军团显示「断补 · 自动改道 → 德国·西南 · 2 省 · 第 2/3 段 · 与首都断开」。
11. 三尺寸：手机 390×844 `scrollWidth=366/clientWidth=366`；横屏 844×390 `820/820`；桌面 1280×720 `1256/1256`，无横向溢出。

## 回归

- 9.5 的逐省移动、路线存档、无路线回都仍可用。
- 9.4 的 15 项旧存档仍按无路线读回。
- 改道场景截图 `/tmp/ww96-card.png`；三尺寸截图 `/tmp/ww96f-m.png`、`/tmp/ww96f-l.png`、`/tmp/ww96f-d.png`。

## 边界

- 改道按省中心走，不是道路级导航。
- 最多改道 2 次，两次失败回首都。
- 不新增手动指定回撤省入口。
