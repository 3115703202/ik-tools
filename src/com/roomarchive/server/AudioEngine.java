package com.roomarchive.server;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Build;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.net.Uri;

/**
 * 虚拟麦克风的播放引擎（单例）。
 *
 * 为什么独立出来：页面被切到后台或销毁时，MediaPlayer 不能跟着死，
 * 否则前台保流、锁屏继续放、APP 绑定触发都会失效。
 * 引擎只管「本机内放」这一件事，不冒充系统麦克风。
 */
public class AudioEngine {

    public static final int ROUTE_FOLLOW = 0;
    public static final int ROUTE_SPEAKER = 1;
    public static final int ROUTE_EARPIECE = 2;

    private static MediaPlayer player;
    private static LoudnessEnhancer enhancer;
    private static Equalizer equalizer;
    private static Uri lastUri;
    private static String lastName = "";
    private static boolean looping;
    private static boolean noiseCut;
    private static float volume = 1f;
    private static int gainMb = 0;
    private static int route = ROUTE_FOLLOW;
    private static float rate = 1f, pitch = 1f;
    private static OnStateListener listener;

    public interface OnStateListener {
        void onState(boolean playing, String message);
    }

    public static void setListener(OnStateListener l) {
        listener = l;
    }

    public static boolean isPlaying() {
        try {
            return player != null && player.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    public static int sessionId() {
        try {
            return player == null ? 0 : player.getAudioSessionId();
        } catch (Throwable t) {
            return 0;
        }
    }

    public static Uri lastUri() {
        return lastUri;
    }

    public static String lastName() {
        return lastName == null ? "" : lastName;
    }

    public static boolean isLooping() {
        return looping;
    }

    public static void setLoop(boolean on) {
        looping = on;
        try {
            if (player != null) player.setLooping(on);
        } catch (Throwable ignored) {
        }
    }

    public static void setVolume(float v) {
        volume = Math.max(0f, Math.min(2f, v));
        applyVolume();
    }

    public static void setGain(int mb) {
        gainMb = Math.max(0, Math.min(2000, mb));
        applyGain();
    }

    /** 变速（0.5–2.0），走 MediaPlayer 的 PlaybackParams，不改变音高之外的重采样质量 */
    public static void setRate(float v) {
        rate = Math.max(0.5f, Math.min(2.0f, v));
        applyParams();
    }

    /** 变调（0.5–2.0），配合 rate 可做低沉/尖细等预设 */
    public static void setPitch(float v) {
        pitch = Math.max(0.5f, Math.min(2.0f, v));
        applyParams();
    }

    private static void applyParams() {
        if (player == null || Build.VERSION.SDK_INT < 23) return;
        try {
            PlaybackParams pp = new PlaybackParams().setSpeed(rate).setPitch(pitch);
            player.setPlaybackParams(pp);
        } catch (Throwable ignored) {}
    }

    public static void setNoiseCut(boolean on) {
        noiseCut = on;
        applyNoise();
    }

    public static void setRoute(Context c, int r) {
        route = r;
        applyRoute(c, r);
    }

    /** 只走耳机/听筒时把媒体音量路由过去；跟随系统就恢复普通播放。 */
    public static void applyRoute(Context c, int r) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (r == ROUTE_FOLLOW) {
                am.setMode(AudioManager.MODE_NORMAL);
                am.setSpeakerphoneOn(false);
            } else {
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                am.setSpeakerphoneOn(r == ROUTE_SPEAKER);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void applyVolume() {
        try {
            if (player == null) return;
            // 100% 以内直接调播放器音量；超过部分交给响度增强，避免破音
            player.setVolume(Math.min(1f, volume), Math.min(1f, volume));
        } catch (Throwable ignored) {
        }
        applyGain();
    }

    private static void applyGain() {
        if (enhancer == null) return;
        try {
            int extra = volume > 1f ? (int) ((volume - 1f) * 1000f) : 0;
            enhancer.setTargetGain(Math.min(2000, Math.max(0, gainMb + extra)));
            enhancer.setEnabled(volume > 1f || gainMb > 0);
        } catch (Throwable ignored) {
        }
    }

    private static void applyNoise() {
        if (equalizer == null) return;
        try {
            equalizer.setEnabled(noiseCut);
            if (noiseCut) {
                // 只压最低两段，削掉嗡嗡声和桌面震动，不动人声
                equalizer.setBandLevel((short) 0, (short) -1200);
                equalizer.setBandLevel((short) 1, (short) -600);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean play(Context c, Uri uri, String name) {
        stop();
        if (uri == null) {
            notifyState(false, I18n.t("没有可播放的音频"));
            return false;
        }
        try {
            MediaPlayer p = new MediaPlayer();
            p.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            p.setDataSource(c, uri);
            p.setLooping(looping);
            p.setOnCompletionListener(mp -> {
                if (!looping) notifyState(false, I18n.t("播放结束"));
            });
            p.setOnErrorListener((mp, what, extra) -> {
                notifyState(false, "播放失败：" + what + "/" + extra);
                stop();
                return true;
            });
            p.prepare();
            player = p;
            lastUri = uri;
            lastName = name == null ? "" : name;
            buildEffects();
            applyVolume();
            applyNoise();
            applyRoute(c, route);
            p.start();
            player = p;
            applyParams();
            notifyState(true, looping ? I18n.t("循环内放中…") : I18n.t("内放中…"));
            return true;
        } catch (Throwable t) {
            stop();
            notifyState(false, "播放失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
            return false;
        }
    }

    public static boolean toggle(Context c, Uri uri, String name) {
        if (isPlaying()) {
            stop();
            return false;
        }
        return play(c, uri, name);
    }

    private static void buildEffects() {
        try {
            enhancer = new LoudnessEnhancer(player.getAudioSessionId());
        } catch (Throwable ignored) {
        }
        try {
            equalizer = new Equalizer(0, player.getAudioSessionId());
        } catch (Throwable ignored) {
        }
    }

    private static void releaseEffects() {
        try {
            if (enhancer != null) {
                enhancer.setEnabled(false);
                enhancer.release();
            }
        } catch (Throwable ignored) {
        }
        enhancer = null;
        try {
            if (equalizer != null) {
                equalizer.setEnabled(false);
                equalizer.release();
            }
        } catch (Throwable ignored) {
        }
        equalizer = null;
    }

    public static void stop() {
        MediaPlayer p = player;
        player = null;
        if (p != null) {
            try {
                if (p.isPlaying()) p.stop();
            } catch (Throwable ignored) {
            }
            try {
                p.release();
            } catch (Throwable ignored) {
            }
        }
        releaseEffects();
        notifyState(false, "已停止");
    }

    private static void notifyState(boolean playing, String msg) {
        OnStateListener l = listener;
        if (l != null) {
            try {
                l.onState(playing, msg);
            } catch (Throwable ignored) {
            }
        }
    }
}
