package com.roomarchive.server.voice;

/** 普通变声音色：第一版只做音高/调制，不加载 RVC 模型。 */
public class VoicePreset {

    public final String id;
    public final String name;
    public final String hint;
    public final float pitch;
    /** 机器人音：在变调后叠加低频环形调制 */
    public final boolean robot;
    /** 角色音的默认增益，避免萝莉/大叔过轻或过响 */
    public final float gain;

    private VoicePreset(String id, String name, String hint, float pitch, boolean robot, float gain) {
        this.id = id;
        this.name = name;
        this.hint = hint;
        this.pitch = pitch;
        this.robot = robot;
        this.gain = gain;
    }

    public static final VoicePreset[] ALL = {
            new VoicePreset("original", "原声", "只做降噪，不改音色", 1.00f, false, 1.00f),
            new VoicePreset("female", "男变女", "音高抬高，适合男声", 1.30f, false, 0.95f),
            new VoicePreset("male", "女变男", "音高压低，适合女声", 0.78f, false, 1.05f),
            new VoicePreset("loli", "萝莉", "高音 + 轻快", 1.48f, false, 0.90f),
            new VoicePreset("shota", "正太", "少年音，略高于原声", 1.20f, false, 0.95f),
            new VoicePreset("uncle", "大叔", "低沉厚实", 0.70f, false, 1.10f),
            new VoicePreset("robot", "机器人", "金属电音", 1.00f, true, 1.00f),
            new VoicePreset("custom", "自定义", "自己调音高和电音", 1.00f, false, 1.00f)
    };

    public static VoicePreset byId(String id) {
        for (VoicePreset p : ALL) if (p.id.equals(id)) return p;
        return ALL[0];
    }

    public static int indexOf(String id) {
        for (int i = 0; i < ALL.length; i++) if (ALL[i].id.equals(id)) return i;
        return 0;
    }
}
