# IK 工具箱 5.5.105 验收记录

- versionCode：446
- versionName：5.5.105
- APK：IK-5.5.105.apk，40,441,926 B
- MD5：6a9123969403c544b73306508c7b9649
- 签名 SHA-256：4018e1d24e6b5b126f41150d1cf40451d04f48e84dc8ba6ead1cfce3699b2598
- CDN：https://aka.doubaocdn.com/s/NpaLnBgHx4

## 一、来源

ReactBits × GSAP 演示包（已部署到 https://3115703202.github.io/ik-tools/rb-demo/），从中挑 4 个能原生实现、不伤性能的动效落到本体。

## 二、改动

| 参考组件 | 本体实现 | 位置 |
| --- | --- | --- |
| SpotlightCard | 按下处 240dp 冷白光团（白 26% + 淡蓝 12%），110ms 淡入、松手 240ms 淡出；位置由 `pointerInput` 观察，不消费事件 | `Fluid.kt` SpotlightLayer + `Glass.kt` |
| SplashCursor | 松手两圈描边水波（1.6dp、680ms、错开 16%） | `Fluid.kt` RippleLayer |
| BlurText | Reveal 加 9dp→0 模糊收拢，460ms；仅 motion && SDK≥31 生效 | `Motion.kt` |
| CountUp | hero 卡「N 项工具」0→真实值，900ms 延迟 140ms，文案仍走 trf | `HomeScreen.kt` |

## 三、刻意没做

- LightRays / Aurora / DotGrid / PixelCard：WebGL2 着色器，Compose 里要 GLSurfaceView 或 WebView，列表滚动场景性能不可控。
- MagicBento / GlareHover：与现有流体玻璃、hero 扫光视觉重复。
- ScrollReveal：逐项可见性计算在中低端机不划算。
- StarBorder / LogoLoop / TextType / ScrambledText / DecryptedText：与工具类 App 的信息密度不匹配。

## 四、真机验收点

1. 按住任意工具卡：触点处出现一团冷白光；松手后光团淡出，同时从触点扩散两圈细水波。
2. 点击仍能正常打开工具（高光层不吞点击）。
3. 冷启动进首页：整块内容有一次轻微模糊→清晰的收拢，随后稳定。
4. 首页 hero 卡数字从 0 滚到 86。
5. 关掉系统动效（reduced motion）：以上动画全部跳过，直接终态。
6. 低内存机 / API 30 及以下：模糊跳过，其余不受影响。
7. 流体玻璃、浅色材质、桌面名（IK工具箱 / IK Toolbox）保持 5.5.104 状态。

## 五、已知边界

- 触点高光与水波只在 Compose 侧（GlassCard）生效；Java 页面（浏览器、安装器、网盘等）仍是原生按压态，没有光斑。
- 模糊收拢用 RenderEffect，仅入场一次；不影响滚动。
