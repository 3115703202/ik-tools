# IK 工具箱第三方组件与许可

## mobile-rvc
- 项目：https://github.com/nasuiyile/mobile-rvc
- 许可：MIT License
- 用途：RVC 实时推理原生引擎（`librvc.so`）、模型导入与音频管道。
- 本应用只做了 JNI 封装、与 IK 的 AudioRecord/Shizuku 注入链路对接，未修改其算法主体。

## ONNX Runtime
- 项目：https://github.com/microsoft/onnxruntime
- 许可：MIT License
- 用途：RVC 各 ONNX 会话的本地推理。

## RVC / ContentVec / FCPE
- RVC：https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI （MIT）
- ContentVec：https://github.com/auspicious3000/contentvec （MIT）
- FCPE：https://github.com/CNChTu/FCPE （MIT）
- 用途：基础模型包中的内容编码、音高提取与合成器模板。

## VCTK 示例音色
- 模型：https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample
- 许可：Apache-2.0
- 数据集：CSTR Edinburgh VCTK（CC BY 4.0）
- 用途：可选的“示例女声 VCTK p231”，用户也可导入自己有权使用的 `.pth`。

RVC 音色涉及真人声音时，请确认你拥有该声音的使用授权；本应用不内置任何未经授权的角色音色。

## 广告拦截规则
- AdGuard DNS filter：https://github.com/AdguardTeam/AdGuardSDNSFilter （GPLv3）
- AdGuard Mobile Ads filter：https://github.com/AdguardTeam/AdguardFilters （GPLv3）
- anti-AD：https://github.com/privacy-protection-tools/anti-AD （MIT）
- EasyList China：https://github.com/easylist/easylistchina （GPLv3 / CC BY-SA 3.0）
- 用途：编译为 64 位哈希后随 APK 内置，仅在 IK 内置浏览器内做请求级拦截；不建 VPN、不修改系统。
