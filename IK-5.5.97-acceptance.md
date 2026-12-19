# IK 工具箱 5.5.97 验收（P0 动效统一）

版本：5.5.97 / versionCode 438
APK：40,366,813 字节（38.50 MB）
MD5：`64a5f5c025196c4170eac19c8bc924e2`
完整包：https://aka.doubaocdn.com/s/A2debSDt4A

## 一、这版改了什么（逐项）

| 位置 | 改动前 | 改动后 |
|---|---|---|
| 相机顶栏显隐 | 300ms 默认插值 | FADE 240ms + EASE |
| 相机快门闪光 | 260ms | FADE 240ms |
| 五子棋思考态 | 300ms 两次 | FADE 240ms ×2 |
| 支付宝金额回弹 | 140ms 放大 / 420ms 收回 | PRESS 200ms / CARD 280ms + EASE_OUT |
| 3D 枪战网页淡入 | 300ms + Decelerate | FADE 240ms + EASE_OUT |
| 世界大战遮罩 / 网页 | 220ms / 300ms + Decelerate | FADE 240ms + EASE(OUT) |
| 通知岛详情展开 | 240ms | FADE 240ms + EASE_OUT |
| 远程控制心跳点 | 180ms | PRESS 200ms + EASE_OUT |
| 自检逐行进入 | 260ms + Decelerate | CARD 280ms + EASE_OUT |
| 吐司进入 / 退出 | 200ms / 160、180ms | FADE 240ms + EASE |
| 工具卡按压 | 0.95 / 80ms 硬跳 | 0.98 / PRESS 200ms / CARD 280ms + EASE_OUT |
| 工具卡 3D 倾斜回弹 | 300ms Overshoot(1.25) | CARD 280ms + EASE_OUT（不再过冲） |
| 首页分类选中 | 背景硬切 | 背景切换 + 轻微放大回位 + 自动滚到可见 |
| 首页栅格 | 直接出现 | 34ms 错峰上浮，超出 12 个不延迟 |
| 搜索输入 | 每次全量重排 | 不触发动画（`render(false)`） |
| 页面切换 | 300–340ms Decelerate/Accelerate | 入场 340ms / 退场 280ms，同一条 fast_out_slow_in |
| 启动页文字 | 420/380ms Decelerate | PANEL 340ms + EASE_OUT |

`UiMotion` 现在有 11 个成员：`CARD/PANEL/FADE/PRESS/STAGGER`、`EASE_OUT/EASE`、`pressIn/pressOut/staggerIn/select`。

## 二、验收点（真机逐条看）

1. **按压手感**：点工具卡，缩到 0.98 后回位，不晃第二下；松手即开始回弹，不等跳页。
2. **页面切换**：进任意功能页，340ms 滑入；返回 280ms 退出；快速连点不撕裂。
3. **首页分类条**：点不同分类，选中的 chip 有一次轻微放大回位，长列表自动把它滚进视野。
4. **栅格入场**：切分类后卡片依次上浮，间隔很轻（34ms），12 个之后不再延迟，长列表不拖尾。
5. **搜索**：连续输入不闪、不重播动画。
6. **吐司**：底部提示 240ms 淡入、240ms 淡出，不再忽快忽慢。
7. **系统关动画**：设置里把动画缩放调成 0，页面切换与按压自动跳过，不卡顿。

## 三、已知边界

- 系统 `AlertDialog` 走的是系统窗口动画，未替换（各机型表现不同，替换会失去系统一致性）。
- 启动页 900ms 的品牌光晕与 560ms 图标入场保留原节奏，这是开屏节奏不是交互动效。
- 流体玻璃页的动效仍由原版 CSS 控制，与原生侧现在同一条曲线，观感一致。

## 四、覆盖安装

签名未变，直接覆盖，存档与设置保留。
