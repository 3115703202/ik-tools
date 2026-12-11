package com.roomarchive.server.voice;

/** 一次变声会话的可变配置。UI、悬浮窗、前台服务共用。 */
public class VoiceConfig implements Cloneable {

    public String presetId = "original";
    public float pitch = 1.0f;
    public boolean robot;
    public float gain = 1.0f;
    public boolean monitor;
    public boolean bluetooth;
    public int[] targetUids = new int[0];
    public boolean floating;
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
