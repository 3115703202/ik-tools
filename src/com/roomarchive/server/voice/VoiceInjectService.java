package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.AttributionSource;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Binder;
import android.os.Build;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 跑在 Shizuku 拉起的 shell(uid 2000) 进程里的注入服务。
 *
 * 只做一件事：用 @SystemApi 的 AudioPolicy/AudioMix 把 App 送来的 48k 单声道 PCM
 * 变成目标 App（微信/QQ/游戏）录音时读到的麦克风数据。服务不录音、不处理音频，
 * 录音与变声都在 App 进程完成，避免 shell 进程里 AudioRecord 的兼容问题。
 */
public class VoiceInjectService extends Binder {

    private static final String TAG = "IKVoiceInject";
    public static final int MAGIC = 0x494B5631;

    public static final int TX_PING = 1;
    public static final int TX_START = 2;
    public static final int TX_WRITE = 3;
    public static final int TX_STOP = 4;
    public static final int TX_STATUS = 5;
    public static final int TX_TARGETS = 6;
    public static final int TX_DESTROY = 16777115;

    private static final int SR = 48000;

    private Context appContext;
    private AudioManager audioManager;
    private Object policy;
    private AudioTrack track;
    private int trackChannels = 1;
    private volatile boolean running;
    private volatile int[] targetUids = new int[0];
    private volatile String status = I18n.t("未启动");
    private volatile String lastError = "";

    public VoiceInjectService() {
    }

    public VoiceInjectService(Context context) {
        this.appContext = context;
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        long identity = Binder.clearCallingIdentity();
        try {
            switch (code) {
                case TX_PING:
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(MAGIC);
                        reply.writeString("ik-voice-inject 1");
                    }
                    return true;
                case TX_START: {
                    int[] uids = data.createIntArray();
                    int sampleRate = data.readInt();
                    int channels = data.readInt();
                    String err = start(uids == null ? new int[0] : uids, sampleRate, channels);
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(err == null ? 0 : -1);
                        reply.writeString(err == null ? "" : err);
                    }
                    return true;
                }
                case TX_WRITE: {
                    byte[] pcm = data.createByteArray();
                    Exception err = write(pcm);
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(err == null ? 0 : -1);
                        reply.writeString(err == null ? "" : err.getMessage());
                    }
                    return true;
                }
                case TX_STOP:
                    stop();
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(0);
                    }
                    return true;
                case TX_STATUS:
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeString(status + (lastError.isEmpty() ? "" : " | " + lastError));
                    }
                    return true;
                case TX_TARGETS: {
                    int[] uids = data.createIntArray();
                    String err = updateTargets(uids == null ? new int[0] : uids);
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(err == null ? 0 : -1);
                        reply.writeString(err == null ? "" : err);
                    }
                    return true;
                }
                case TX_DESTROY:
                    stop();
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(0);
                    }
                    System.exit(0);
                    return true;
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        } catch (Throwable t) {
            Log.w(TAG, "transact " + code + " failed", t);
            lastError = describe(t);
            if (reply != null) {
                try {
                    reply.writeNoException();
                    reply.writeInt(-1);
                    reply.writeString(lastError);
                } catch (Throwable ignored) {
                }
            }
            return true;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private Context shellContext() {
        Context base = appContext;
        if (base == null) {
            base = currentAppContext();
        }
        if (base == null) throw new IllegalStateException(I18n.t("注入服务没有拿到 Context"));
        return new ShellContext(base);
    }

    private Context currentAppContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method currentApplication = at.getMethod("currentApplication");
            Object app = currentApplication.invoke(null);
            if (app instanceof Context) return (Context) app;
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                Object sys = at.getMethod("getSystemContext").invoke(thread);
                if (sys instanceof Context) return (Context) sys;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private AudioManager audioManager(Context context) throws Exception {
        if (audioManager != null) return audioManager;
        try {
            audioManager = (AudioManager) AudioManager.class
                    .getConstructor(Context.class).newInstance(context);
        } catch (Throwable t) {
            audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        }
        if (audioManager == null) throw new IllegalStateException(I18n.t("AudioManager 不可用"));
        return audioManager;
    }

    private boolean hasRoutingPermission(Context context) {
        try {
            return context.checkPermission("android.permission.MODIFY_AUDIO_ROUTING",
                    Process.myPid(), Process.myUid()) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private synchronized String start(int[] uids, int sampleRate, int channels) {
        stop();
        if (Build.VERSION.SDK_INT < 29) return I18n.t("需要 Android 10 及以上才支持麦克风注入");
        if (uids.length == 0) return I18n.t("没有选择目标应用");
        lastError = "";
        try {
            Context ctx = shellContext();
            if (!hasRoutingPermission(ctx)) {
                return I18n.t("这台手机的 shell 没有 MODIFY_AUDIO_ROUTING 权限，不能注入；请换用可用的 Shizuku/ROM");
            }
            AudioManager am = audioManager(ctx);

            Object rule = buildRule(uids);
            Object mix = buildMix(rule, sampleRate > 0 ? sampleRate : SR,
                    channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO);
            Object pol = buildPolicy(ctx, mix);
            int rc = (Integer) AudioManager.class.getMethod("registerAudioPolicy",
                    Class.forName("android.media.audiopolicy.AudioPolicy")).invoke(am, pol);
            if (rc != 0) {
                return I18n.t("registerAudioPolicy 返回 ") + rc + I18n.t("（通常表示 ROM 拒绝了 shell 的音频路由权限）");
            }
            policy = pol;
            track = createTrack(pol, mix);
            trackChannels = channels == 1 ? 1 : 2;
            if (track == null || track.getState() != AudioTrack.STATE_INITIALIZED) {
                try { if (track != null) track.release(); } catch (Throwable ignored) {}
                track = null;
                unregister();
                return I18n.t("注入通道初始化失败（createAudioTrackSource 没有返回可用轨道）");
            }
            track.play();
            targetUids = uids;
            running = true;
            status = I18n.t("注入中 · 目标 uid ") + join(uids);
            Log.i(TAG, "inject started uids=" + join(uids) + " sr=" + sampleRate + " ch=" + channels);
            return null;
        } catch (Throwable t) {
            unregister();
            lastError = describe(t);
            Log.e(TAG, "start failed", t);
            return lastError;
        }
    }

    private Object buildRule(int[] uids) throws Exception {
        Class<?> ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Class<?> mixCls = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> I = Integer.TYPE;

        Object rb = ruleBuilderCls.getConstructor().newInstance();
        boolean roleOk = false;
        try {
            ruleBuilderCls.getMethod("setTargetMixRole", I).invoke(rb,
                    ruleCls.getField("MIX_ROLE_INJECTOR").getInt(null));
            roleOk = true;
        } catch (Throwable ignored) {
        }
        if (!roleOk) {
            ruleBuilderCls.getMethod("setTargetMixType", I).invoke(rb,
                    mixCls.getField("MIX_TYPE_RECORDERS").getInt(null));
        }
        int ruleUid = ruleCls.getField("RULE_MATCH_UID").getInt(null);
        for (int uid : uids) {
            ruleBuilderCls.getMethod("addMixRule", I, Object.class)
                    .invoke(rb, ruleUid, Integer.valueOf(uid));
        }
        return ruleBuilderCls.getMethod("build").invoke(rb);
    }

    private Object buildMix(Object rule, int sampleRate, int channelMask) throws Exception {
        Class<?> ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> mixCls = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Class<?> I = Integer.TYPE;

        AudioFormat format = new AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(channelMask)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build();
        Object mb = mixBuilderCls.getConstructor(ruleCls).newInstance(rule);
        mixBuilderCls.getMethod("setRouteFlags", I)
                .invoke(mb, mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null));
        mixBuilderCls.getMethod("setFormat", AudioFormat.class).invoke(mb, format);
        return mixBuilderCls.getMethod("build").invoke(mb);
    }

    private Object buildPolicy(Context context, Object mix) throws Exception {
        Class<?> mixCls = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> policyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object pb = policyBuilderCls.getConstructor(Context.class).newInstance(context);
        policyBuilderCls.getMethod("addMix", mixCls).invoke(pb, mix);
        return policyBuilderCls.getMethod("build").invoke(pb);
    }

    private AudioTrack createTrack(Object pol, Object mix) throws Exception {
        Class<?> policyCls = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> mixCls = Class.forName("android.media.audiopolicy.AudioMix");
        Object t = policyCls.getMethod("createAudioTrackSource", mixCls).invoke(pol, mix);
        if (t instanceof AudioTrack) return (AudioTrack) t;
        return null;
    }

    private synchronized Exception write(byte[] pcm) {
        if (!running || track == null || pcm == null || pcm.length < 2) return null;
        try {
            int frames = pcm.length / 2;
            short[] mono = new short[frames];
            for (int i = 0; i < frames; i++) {
                int lo = pcm[i * 2] & 0xFF;
                int hi = pcm[i * 2 + 1];
                mono[i] = (short) ((hi << 8) | lo);
            }
            short[] data;
            if (trackChannels == 1) {
                data = mono;
            } else {
                data = new short[frames * 2];
                for (int i = 0; i < frames; i++) {
                    data[i * 2] = mono[i];
                    data[i * 2 + 1] = mono[i];
                }
            }
            int written = track.write(data, 0, data.length, AudioTrack.WRITE_NON_BLOCKING);
            if (written == AudioTrack.ERROR_DEAD_OBJECT) {
                return new IllegalStateException(I18n.t("注入轨道已断开，请重新开始"));
            }
            if (written < 0) {
                return new IllegalStateException(I18n.t("AudioTrack write 返回 ") + written);
            }
            return null;
        } catch (Throwable t) {
            return t instanceof Exception ? (Exception) t : new Exception(t);
        }
    }

    private synchronized String updateTargets(int[] uids) {
        if (!running) {
            targetUids = uids;
            return null;
        }
        // 目标变化最稳的是重建策略；先停再起，避免旧 mix 残留
        int sr = SR;
        int ch = trackChannels;
        stop();
        return start(uids, sr, ch);
    }

    private synchronized void stop() {
        running = false;
        if (track != null) {
            try { track.pause(); } catch (Throwable ignored) {}
            try { track.flush(); } catch (Throwable ignored) {}
            try { track.release(); } catch (Throwable ignored) {}
            track = null;
        }
        unregister();
        status = I18n.t("已停止");
    }

    private void unregister() {
        Object p = policy;
        policy = null;
        if (p == null) return;
        try {
            Class<?> policyCls = Class.forName("android.media.audiopolicy.AudioPolicy");
            AudioManager am = audioManager;
            if (am == null) return;
            AudioManager.class.getMethod("unregisterAudioPolicy", policyCls).invoke(am, p);
            Log.i(TAG, "policy unregistered");
        } catch (Throwable t) {
            Log.w(TAG, "unregister failed", t);
        }
    }

    private static String join(int[] a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(a[i]);
        }
        return sb.toString();
    }

    private static String describe(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String m = root.getMessage();
        return root.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    /** 用 shell 包名构造 AudioManager，避免权限检查按 IK 的 uid 查。 */
    private static class ShellContext extends ContextWrapper {
        private final boolean shell = Process.myUid() == 2000;

        ShellContext(Context base) { super(base); }

        @Override public String getPackageName() {
            return shell ? "com.android.shell" : super.getPackageName();
        }

        @Override public String getOpPackageName() {
            return shell ? "com.android.shell" : super.getOpPackageName();
        }

        @Override public Context getApplicationContext() { return this; }

        @Override public AttributionSource getAttributionSource() {
            if (!shell || Build.VERSION.SDK_INT < 31) return super.getAttributionSource();
            return new AttributionSource.Builder(Process.myUid())
                    .setPackageName("com.android.shell").build();
        }
    }
}
