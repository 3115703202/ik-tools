package com.roomarchive.server.voice;

/** 一次变声会话的可变配置。UI、悬浮窗、前台服务共用。 */
public class VoiceConfig implements Cloneable {

    public String presetId = "original";
    public float pitch = 1.0f;
    public boolean robot;
    public float gain = 1.0f;
    /** 自动增益：把忽大忽小的麦克风拉到稳定音量，默认开启。 */
    public boolean autoGain = true;
    /** 系统降噪/AEC；通话必须开，录干声或音乐会关。 */
    public boolean noiseSuppress = true;
    public boolean monitor;
    public boolean bluetooth;
    public int[] targetUids = new int[0];
    public boolean floating;
    /** RVC 音色：需要先下载基础模型并导入 .pth 音色。 */
    public boolean rvcEnabled;
    public String rvcModelId = "";
    public String rvcModelName = "";
    /** RVC 音高，单位半音；0 保持原音高。 */
    public float rvcPitch = 0f;
    /** 检索索引混合比例 0..1；没有 .index 时设 0 最稳。 */
    public float rvcIndexRate = 0.3f;
    /** 0 不录音；>0 录固定秒数；-1 一直录到手动停止 */
    public int recordSeconds = 0;

    public VoicePreset preset() {
        return VoicePreset.byId(presetId);
    }

    public float effectivePitch() {
        VoicePreset p = preset();
        if ("custom".equals(p.id)) return Math.max(0.5f, Math.min(2.0f, pitch));
        return p.pitch;
    }

    public boolean effectiveRobot() {
        return robot;
    }

    public float effectiveGain() {
        VoicePreset p = preset();
        return Math.max(0.2f, Math.min(2.0f, p.gain * gain));
    }

    @Override
    public VoiceConfig clone() {
        try {
            VoiceConfig c = (VoiceConfig) super.clone();
            c.targetUids = targetUids == null ? new int[0] : targetUids.clone();
            return c;
        } catch (CloneNotSupportedException e) {
            return this;
        }
    }
}
