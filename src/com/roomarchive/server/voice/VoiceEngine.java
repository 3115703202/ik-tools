package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * App 进程里的实时音频链路：
 * AudioRecord(VOICE_COMMUNICATION) → 降噪/AEC → 颗粒变调 → 机器人调制 → 增益
 *   ├─ VoiceInjectClient（送 shell 注入轨道，目标 App 录到的就是这里）
 *   ├─ AudioTrack（可选耳返/蓝牙耳机监听）
 *   └─ WavWriter（可选录音）
 */
public class VoiceEngine {

    private static final String TAG = "IKVoiceEngine";
    public static final int SR = 48000;
    private static final int CHUNK = 480; // 10 ms

    public interface Callback {
        void onError(String message);
        void onStopped();
        void onRecordingChanged(boolean recording, String path);
    }

    private final Context context;
    private final VoiceInjectClient injector;
    private final Callback callback;
    private volatile VoiceConfig config;

    private volatile AudioRecord record;
    private volatile boolean swapInFlight = false;
    private AudioTrack monitor;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private Thread thread;
    private volatile boolean running;
    private volatile boolean recording;
    private WavWriter wav;
    private long recordFrames;
    private long recordLimitFrames;

    private final PitchShifter shifter = new PitchShifter();
    private RvcBridge rvc;
    private float robotPhase;
    private long frameCount;
    private int ditherState = 0x1234567;
    /** 自动增益的平滑系数，避免逐块跳变产生“抽气”感。 */
    private float agcGain = 1f;
    /** 轻噪声门：静音时把底噪压到 35%，说话时快速恢复。 */
    private float gateGain = 1f;
    /** 普通变声是否绕过颗粒变调（原声/纯电音时省掉一整段延迟）。 */
    private boolean shifterBypassed;
    private int savedAudioMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerphone;
    private boolean savedSco;
    private boolean audioModeChanged;

    public VoiceEngine(Context context, VoiceInjectClient injector, VoiceConfig config, Callback callback) {
        this.context = context.getApplicationContext();
        this.injector = injector;
        this.config = config.clone();
        this.callback = callback;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isRecording() {
        return recording;
    }

    public VoiceConfig config() {
        return config.clone();
    }

    public synchronized void update(VoiceConfig next) {
        boolean btChanged = config.bluetooth != next.bluetooth;
        boolean monitorChanged = config.monitor != next.monitor;
        boolean rvcModeChanged = config.rvcEnabled != next.rvcEnabled;
        boolean noiseChanged = config.noiseSuppress != next.noiseSuppress;
        this.config = next.clone();
        if (running && noiseChanged) {
            applyNoiseSuppression(next.noiseSuppress);
        }
        if (!next.autoGain) { agcGain = 1f; gateGain = 1f; }
        if (rvcModeChanged && running && callback != null) {
            callback.onError(I18n.t("切换普通变声/RVC 音色需要先停止，再重新开始"));
        }
        if (rvc != null && next.rvcEnabled) {
            rvc.setParams(next.rvcPitch, next.rvcIndexRate);
        }
        if (btChanged && running) {
            // 5.6.38：以前只抛一句「请停止后重新开始」，实际用户就是要热切换耳机。
            // 现在自己把输入通道换掉：新建 AudioRecord → 启动 → 换指针 → 释放旧的，
            // 变声线程一直跑，注入轨道不断，目标 App 那边听不到中断。
            String err = restartInput();
            if (err != null && callback != null) callback.onError(err);
        }
        if (monitorChanged && running) {
            if (next.monitor && monitor == null) {
                try { createMonitor(config.bluetooth ? findBluetoothInput() : null); }
                catch (Throwable t) { if (callback != null) callback.onError(I18n.t("耳返打开失败：") + describe(t)); }
            } else if (!next.monitor && monitor != null) {
                try { monitor.stop(); monitor.release(); } catch (Throwable ignored) {}
                monitor = null;
            }
        }
    }

    public synchronized String start() {
        if (running) return null;
        VoiceConfig c = config;
        if (c.targetUids.length == 0) return I18n.t("没有选择目标应用");
        try {
            if (c.rvcEnabled) {
                if (Build.VERSION.SDK_INT < 29) return I18n.t("RVC 音色需要 Android 10 及以上");
                if (!RvcBridge.available()) return I18n.t("RVC 引擎不可用：") + RvcBridge.loadError();
                RvcModelStore.Model model = RvcModelStore.find(context, c.rvcModelId);
                if (model == null) return I18n.t("请先导入并选择一个 RVC 音色模型");
                if (!RvcAssets.ready(context)) return I18n.t("请先下载或导入 RVC 基础模型（约 232MB）");
                rvc = new RvcBridge();
                try {
                    rvc.open(context, model.dir, c.rvcPitch, c.rvcIndexRate);
                } catch (Throwable t) {
                    try { rvc.close(); } catch (Throwable ignored) {}
                    rvc = null;
                    return I18n.t("RVC 启动失败：") + describe(t);
                }
            }
            AudioDeviceInfo bt = c.bluetooth ? findBluetoothInput() : null;
            setupAudioMode(c.bluetooth && bt != null);
            if (AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT) <= 0) {
                restoreAudioMode();
                return I18n.t("这台设备的麦克风不支持 48kHz 单声道录音，实时变声无法启动（常见于部分定制 ROM 的 USB 声卡）");
            }
            record = buildRecord(bt);
            if (bt != null) record.setPreferredDevice(bt);
            if (c.noiseSuppress) applyNoiseSuppression(true);

            if (c.monitor) {
                try { createMonitor(bt); } catch (Throwable t) {
                    monitor = null;
                    if (callback != null) callback.onError(I18n.t("耳返打开失败，已继续变声：") + describe(t));
                }
            }
            if (c.recordSeconds != 0) startRecording(c.recordSeconds > 0 ? c.recordSeconds : -1);

            shifter.reset();
            shifterBypassed = false;
            agcGain = 1f;
            gateGain = 1f;
            robotPhase = 0f;
            frameCount = 0;
            record.startRecording();
            running = true;
            thread = new Thread(this::loop, "ik-voice-live");
            thread.start();
            return null;
        } catch (Throwable t) {
            release();
            return I18n.t("启动音频链路失败：") + describe(t);
        }
    }

    private void loop() {
        short[] in = new short[CHUNK];
        short[] monoOut = new short[CHUNK];
        float[] fin = new float[CHUNK];
        float[] fout = new float[CHUNK];
        byte[] bytes = new byte[CHUNK * 2];
        long lastLevelAt = 0;
        while (running) {
            VoiceConfig cfg = config;
            int read;
            AudioRecord src = record;
            if (src == null) { try { Thread.sleep(5); } catch (InterruptedException ignored) {} continue; }
            try {
                read = src.read(in, 0, CHUNK);
            } catch (Throwable t) {
                // 热切换音频设备时旧轨道会被停掉，这一次 read 报错属于预期，不能当成致命错误
                if (swapInFlight) { try { Thread.sleep(5); } catch (InterruptedException ignored) {} continue; }
                fail(I18n.t("麦克风读取失败：") + describe(t));
                break;
            }
            if (read < 0) {
                if (swapInFlight) { try { Thread.sleep(5); } catch (InterruptedException ignored) {} continue; }
                fail(I18n.t("麦克风读取错误码 ") + read);
                break;
            }
            if (read == 0) {
                // 某些 ROM 的 AudioRecord 会返回 0 而不是阻塞，空转会把一个核心打满
                try { Thread.sleep(2); } catch (InterruptedException ignored) {}
            }
            if (read < CHUNK) {
                for (int i = Math.max(0, read); i < CHUNK; i++) in[i] = 0;
            }
            for (int i = 0; i < CHUNK; i++) {
                fin[i] = in[i] / 32768f;
            }
            RvcBridge activeRvc = rvc;
            if (activeRvc != null) {
                // RVC 自己维护模型/分块/交叉淡化；这里只负责把 48k mono 送进去、取出来。
                try {
                    activeRvc.feed(in, CHUNK);
                    activeRvc.read(fout, CHUNK);
                } catch (Throwable t) {
                    fail(I18n.t("RVC 音频管道断开：") + describe(t));
                    break;
                }
            } else {
                float ratio = cfg.effectivePitch();
                boolean unity = Math.abs(ratio - 1f) < 0.005f;
                if (unity) {
                    // 原声/纯电音不需要颗粒变调：直接直通，省掉约 40ms 的固定延迟
                    if (!shifterBypassed) {
                        shifter.reset();
                        shifterBypassed = true;
                    }
                    System.arraycopy(fin, 0, fout, 0, CHUNK);
                } else {
                    if (shifterBypassed) {
                        shifter.reset();
                        shifterBypassed = false;
                    }
                    shifter.push(fin, CHUNK);
                    int n = shifter.process(fout, CHUNK, ratio);
                    if (n < CHUNK) {
                        for (int i = Math.max(0, n); i < CHUNK; i++) fout[i] = 0f;
                    }
                }
            }
            boolean robot = activeRvc == null && cfg.effectiveRobot();
            float gain = cfg.effectiveGain();

            // 自动增益：先测这一块的 RMS，再平滑推增益；静音时缓慢回到 1x，避免把底噪放大。
            if (cfg.autoGain) {
                float rawRms = 0f;
                for (int i = 0; i < CHUNK; i++) rawRms += fout[i] * fout[i];
                rawRms = (float) Math.sqrt(rawRms / CHUNK);
                float target = 1f;
                if (rawRms > 0.004f) {
                    target = 0.11f / rawRms;
                    target = Math.max(0.55f, Math.min(3.0f, target));
                }
                float atk = target > agcGain ? 0.10f : 0.025f;
                agcGain += (target - agcGain) * atk;
                agcGain = Math.max(0.55f, Math.min(3.0f, agcGain));

                // 轻噪声门：不硬切，只把持续底噪压到 35%，避免“微信一直开着麦克风”的沙沙声。
                float gateTarget;
                if (rawRms >= 0.004f) gateTarget = 1f;
                else if (rawRms <= 0.0012f) gateTarget = 0.35f;
                else gateTarget = 0.35f + 0.65f * (rawRms - 0.0012f) / 0.0028f;
                float gateAtk = gateTarget > gateGain ? 0.30f : 0.06f;
                gateGain += (gateTarget - gateGain) * gateAtk;
                gateGain = Math.max(0.35f, Math.min(1f, gateGain));
            } else {
                agcGain = 1f;
                gateGain = 1f;
            }
            float rms = 0f;
            for (int i = 0; i < CHUNK; i++) {
                float v = fout[i];
                if (robot) {
                    robotPhase += (float) (2.0 * Math.PI * 48.0 / SR);
                    if (robotPhase > Math.PI * 2) robotPhase -= (float) (Math.PI * 2);
                    v *= 0.55f + 0.45f * (float) Math.sin(robotPhase);
                }
                float outGain = Math.min(4f, gain * agcGain * gateGain);
                v *= outGain;
                // 软限幅，避免角色音叠加增益后爆音
                if (v > 0.95f) v = 0.95f + (v - 0.95f) / (1f + (v - 0.95f) * 18f);
                if (v < -0.95f) v = -0.95f + (v + 0.95f) / (1f - (v + 0.95f) * 18f);
                fout[i] = v;
                rms += v * v;
                int s = (int) (v * 32767f);
                if (s > 32767) s = 32767;
                if (s < -32768) s = -32768;
                if (s == 0) {
                    // 微信/QQ 会把连续全零 PCM 当成“麦克风被禁用”直接中断录音，
                    // 这里补 ±1 LSB 的极低噪底，听感上没有区别。
                    ditherState = ditherState * 1103515245 + 12345;
                    s = ((ditherState >> 16) & 1) == 0 ? 1 : -1;
                }
                monoOut[i] = (short) s;
                bytes[i * 2] = (byte) (s & 0xFF);
                bytes[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
            }
            String err = injector.write(bytes);
            if (err != null) {
                fail(err);
                break;
            }
            if (monitor != null) {
                try { monitor.write(monoOut, 0, CHUNK, AudioTrack.WRITE_NON_BLOCKING); } catch (Throwable ignored) {}
            }
            writeRecordChunk(bytes);
            frameCount += CHUNK;
            long now = System.currentTimeMillis();
            if (now - lastLevelAt > 100) {
                lastLevelAt = now;
                float level = (float) Math.sqrt(rms / CHUNK);
                VoiceState.level = Math.min(1f, level * 3.2f);
                VoiceState.notifyAllListeners();
            }
        }
        stopRecording();
        if (running) {
            running = false;
            if (callback != null) callback.onStopped();
        }
    }

    private synchronized void writeRecordChunk(byte[] bytes) {
        if (!recording || wav == null) return;
        try {
            wav.write(bytes, bytes.length);
            recordFrames += CHUNK;
            if (recordLimitFrames > 0 && recordFrames >= recordLimitFrames) {
                stopRecording();
            }
        } catch (Throwable t) {
            stopRecording();
        }
    }

    private void fail(String msg) {
        running = false;
        if (callback != null) callback.onError(msg);
    }

    private void applyNoiseSuppression(boolean enable) {
        try {
            if (!enable) {
                if (aec != null) { try { aec.setEnabled(false); } catch (Throwable ignored) {} aec.release(); aec = null; }
                if (ns != null) { try { ns.setEnabled(false); } catch (Throwable ignored) {} ns.release(); ns = null; }
                return;
            }
            if (record == null) return;
            int session = record.getAudioSessionId();
            if (aec == null && AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(session);
                if (aec != null) aec.setEnabled(true);
            }
            if (ns == null && NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(session);
                if (ns != null) ns.setEnabled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 建一条 48kHz 单声道录音轨道；所有启动/热切换都走这里，避免两套参数漂移。 */
    private AudioRecord buildRecord(AudioDeviceInfo bt) throws Exception {
        int minIn = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minIn <= 0) throw new IllegalStateException(I18n.t("麦克风不支持 48kHz 单声道录音"));
        int inBuf = Math.max(minIn, CHUNK * 2 * 4); // 约 40 ms，低延迟与抗抖动折中
        AudioRecord.Builder rb = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(SR)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(inBuf);
        if (Build.VERSION.SDK_INT >= 31) {
            try { rb.setContext(context); } catch (Throwable ignored) {}
        }
        if (Build.VERSION.SDK_INT >= 30) {
            // 与目标 App 同时录音时必须声明非隐私敏感，否则系统只允许一路，目标 App 会听不到
            try { rb.setPrivacySensitive(false); } catch (Throwable ignored) {}
        }
        AudioRecord r = rb.build();
        if (r.getState() != AudioRecord.STATE_INITIALIZED) {
            try { r.release(); } catch (Throwable ignored) {}
            throw new IllegalStateException(I18n.t("麦克风初始化失败"));
        }
        if (bt != null) {
            try { r.setPreferredDevice(bt); } catch (Throwable ignored) {}
        }
        return r;
    }

    /*
     * 5.6.38 热切换输入设备：插拔耳机、开关蓝牙时不再让用户「停止再开始」。
     * 顺序很关键——先建新轨道并开始采集，再换指针，最后停旧的，
     * 中间不会出现没有任何轨道在录的窗口，注入侧也就不会断流。
     */
    private synchronized String restartInput() {
        VoiceConfig c = config;
        AudioRecord old = record;
        AudioDeviceInfo bt = c.bluetooth ? findBluetoothInput() : null;
        if (bt == null && c.bluetooth) {
            // 蓝牙刚关/耳机刚拔：先回到手机本机麦克风，通话模式也要退回去
            restoreAudioMode();
        } else if (bt != null) {
            setupAudioMode(true);
        }
        AudioRecord fresh;
        swapInFlight = true;
        try {
            try {
                fresh = buildRecord(bt);
            } catch (Throwable t) {
                return I18n.t("切换麦克风失败：") + describe(t);
            }
            try {
                fresh.startRecording();
            } catch (Throwable t) {
                try { fresh.release(); } catch (Throwable ignored) {}
                return I18n.t("切换麦克风失败：") + describe(t);
            }
            record = fresh;
        } finally {
            swapInFlight = false;
        }
        if (old != null) {
            try { old.stop(); } catch (Throwable ignored) {}
            // 音频线程可能还压在旧轨道的 read 上；等它退出这一次读取再释放，避免 native 崩
            final AudioRecord dead = old;
            Thread dr = new Thread(() -> {
                try { Thread.sleep(320); } catch (InterruptedException ignored) {}
                try { dead.release(); } catch (Throwable ignored) {}
            }, "ik-voice-swap-release");
            dr.setDaemon(true);
            dr.start();
        }
        // AEC / 降噪绑在旧 session 上，必须按新 session 重建
        if (aec != null) { try { aec.setEnabled(false); } catch (Throwable ignored) {} try { aec.release(); } catch (Throwable ignored) {} aec = null; }
        if (ns != null) { try { ns.setEnabled(false); } catch (Throwable ignored) {} try { ns.release(); } catch (Throwable ignored) {} ns = null; }
        if (c.noiseSuppress) applyNoiseSuppression(true);
        // 耳返跟着换设备
        if (monitor != null) {
            try { monitor.stop(); monitor.release(); } catch (Throwable ignored) {}
            monitor = null;
        }
        if (c.monitor) {
            try { createMonitor(bt); } catch (Throwable t) {
                monitor = null;
                return I18n.t("麦克风已切换，但耳返没打开：") + describe(t);
            }
        }
        return null;
    }

    private void createMonitor(AudioDeviceInfo bt) throws Exception {
        int minOut = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        int outBuf = Math.max(minOut, CHUNK * 2 * 8);
        int usage = bt != null ? AudioAttributes.USAGE_VOICE_COMMUNICATION : AudioAttributes.USAGE_MEDIA;
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        AudioTrack.Builder tb = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(SR)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(outBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
        monitor = tb.build();
        if (monitor.getState() != AudioTrack.STATE_INITIALIZED) {
            monitor.release();
            monitor = null;
            throw new IllegalStateException(I18n.t("耳返轨道初始化失败"));
        }
        if (bt != null) monitor.setPreferredDevice(bt);
        try { monitor.setVolume(0.72f); } catch (Throwable ignored) {}
        monitor.play();
    }

    private void setupAudioMode(boolean bluetooth) {
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            // 只有蓝牙 SCO 才需要改通话模式。普通变声不再强制 MODE_IN_COMMUNICATION，
            // 否则游戏/微信的外放会被系统切到听筒，用户会以为“变声器把声音弄没了”。
            if (!bluetooth) return;
            savedAudioMode = am.getMode();
            savedSpeakerphone = am.isSpeakerphoneOn();
            savedSco = am.isBluetoothScoOn();
            audioModeChanged = true;
            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            am.setSpeakerphoneOn(false);
            try { am.startBluetoothSco(); } catch (Throwable ignored) {}
            try { am.setBluetoothScoOn(true); } catch (Throwable ignored) {}
            try { Thread.sleep(350); } catch (InterruptedException ignored) {}
        } catch (Throwable ignored) {
        }
    }

    private void restoreAudioMode() {
        if (!audioModeChanged) return;
        audioModeChanged = false;
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            try { am.stopBluetoothSco(); } catch (Throwable ignored) {}
            try { am.setBluetoothScoOn(savedSco); } catch (Throwable ignored) {}
            am.setMode(savedAudioMode);
            am.setSpeakerphoneOn(savedSpeakerphone);
        } catch (Throwable ignored) {
        }
    }

    private AudioDeviceInfo findBluetoothInput() {
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                int type = d.getType();
                if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                    return d;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public synchronized void startRecording(int seconds) {
        if (!running && record == null) {
            if (callback != null) callback.onError(I18n.t("请先开始变声再录音"));
            return;
        }
        if (recording) return;
        try {
            File dir = context.getExternalFilesDir(null);
            if (dir == null) dir = context.getFilesDir();
            File voiceDir = new File(dir, "voice");
            if (!voiceDir.exists()) voiceDir.mkdirs();
            String name = "voice-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                    .format(new Date()) + ".wav";
            File f = new File(voiceDir, name);
            wav = new WavWriter(f, SR, 1);
            recordFrames = 0;
            recordLimitFrames = seconds > 0 ? (long) seconds * SR : 0;
            recording = true;
            VoiceState.lastRecordPath = f.getAbsolutePath();
            if (callback != null) callback.onRecordingChanged(true, f.getAbsolutePath());
        } catch (Throwable t) {
            if (callback != null) callback.onError(I18n.t("创建录音文件失败：") + describe(t));
        }
    }

    public synchronized void stopRecording() {
        if (!recording && wav == null) return;
        recording = false;
        WavWriter w = wav;
        wav = null;
        String path = VoiceState.lastRecordPath;
        try {
            if (w != null) w.close();
        } catch (Throwable ignored) {
        }
        if (callback != null) callback.onRecordingChanged(false, path);
    }

    public synchronized void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (record != null) {
            try { record.stop(); } catch (Throwable ignored) {}
        }
        RvcBridge bridge = rvc;
        if (bridge != null) {
            try { bridge.close(); } catch (Throwable ignored) {}
        }
        if (t != null) {
            try { t.join(200); } catch (InterruptedException ignored) {}
            if (t.isAlive()) {
                // 音频线程可能正卡在某次 read / write 上，这里再等一会儿；
                // 仍然没退就把释放交给它自己，避免在别的线程里 release 造成 native 崩溃。
                try { t.join(700); } catch (InterruptedException ignored) {}
                if (t.isAlive()) {
                    stopRecording();
                    final Thread fin = t;
                    Thread reaper = new Thread(() -> {
                        try { fin.join(4000); } catch (InterruptedException ignored) {}
                        release();
                    }, "ik-voice-release");
                    reaper.setDaemon(true);
                    reaper.start();
                    return;
                }
            }
        }
        stopRecording();
        release();
    }

    private void release() {
        RvcBridge bridge = rvc;
        rvc = null;
        if (bridge != null) {
            try { bridge.close(); } catch (Throwable ignored) {}
        }
        try { if (record != null) record.release(); } catch (Throwable ignored) {}
        record = null;
        try { if (monitor != null) { monitor.stop(); monitor.release(); } } catch (Throwable ignored) {}
        monitor = null;
        try { if (aec != null) aec.release(); } catch (Throwable ignored) {}
        aec = null;
        try { if (ns != null) ns.release(); } catch (Throwable ignored) {}
        ns = null;
        restoreAudioMode();
        VoiceState.level = 0f;
    }

    private static String describe(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getClass().getSimpleName()
                + (root.getMessage() == null ? "" : ": " + root.getMessage());
    }

    private static class WavWriter {
        private final RandomAccessFile raf;
        private final int sampleRate;
        private final int channels;
        private long dataBytes;

        WavWriter(File f, int sampleRate, int channels) throws Exception {
            this.sampleRate = sampleRate;
            this.channels = channels;
            raf = new RandomAccessFile(f, "rw");
            raf.setLength(0);
            byte[] header = new byte[44];
            raf.write(header);
        }

        void write(byte[] b, int len) throws Exception {
            raf.write(b, 0, len);
            dataBytes += len;
        }

        void close() throws Exception {
            try {
                long riff = 36 + dataBytes;
                raf.seek(0);
                writeAscii("RIFF");
                writeInt((int) riff);
                writeAscii("WAVE");
                writeAscii("fmt ");
                writeInt(16);
                writeShort(1);
                writeShort(channels);
                writeInt(sampleRate);
                writeInt(sampleRate * channels * 2);
                writeShort(channels * 2);
                writeShort(16);
                writeAscii("data");
                writeInt((int) dataBytes);
            } finally {
                raf.close();
            }
        }

        private void writeAscii(String s) throws Exception {
            raf.write(s.getBytes("US-ASCII"));
        }

        private void writeInt(int v) throws Exception {
            raf.write(v & 0xFF);
            raf.write((v >> 8) & 0xFF);
            raf.write((v >> 16) & 0xFF);
            raf.write((v >> 24) & 0xFF);
        }

        private void writeShort(int v) throws Exception {
            raf.write(v & 0xFF);
            raf.write((v >> 8) & 0xFF);
        }
    }
}
