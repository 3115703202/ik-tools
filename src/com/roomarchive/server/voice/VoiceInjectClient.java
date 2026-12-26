package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import com.roomarchive.server.ShizukuManager;

import rikka.shizuku.Shizuku;

/** App 侧：通过 Shizuku 拉起 shell 进程里的 VoiceInjectService，并发送 PCM。 */
public class VoiceInjectClient {

    private static final String TAG = "IKVoiceClient";

    public interface Listener {
        void onReady();
        void onError(String message);
        void onDisconnected();
    }

    private final Context context;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile long lastBindAt;
    private volatile IBinder binder;
    private volatile boolean bound;
    private Listener listener;
    private Shizuku.UserServiceArgs args;

    public VoiceInjectClient(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isReady() {
        return binder != null && binder.pingBinder();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    private int installedVersionCode() {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return 1;
        }
    }

    private Shizuku.UserServiceArgs args() {
        if (args == null) {
            args = new Shizuku.UserServiceArgs(
                    new ComponentName(context, VoiceInjectService.class))
                    .daemon(false)
                    .version(installedVersionCode())
                    .processNameSuffix("voice")
                    .tag("ik-voice");
        }
        return args;
    }

    public void connect() {
        connect(0);
    }

    /**
     * 5.5.143：bind 改到主线程，unbind 与 bind 之间留缓冲。
     *
     * 原来是 unbind 和 bind 背靠背调用。Shizuku 服务端清理 user service 记录是异步的，
     * 紧接着的 bind 有时被当成"这个服务还在启动中"直接忽略，表现就是 bind 已经发出，
     * onServiceConnected 却永远不来（日志里只剩 bindUserService requested）。
     */
    private void connect(final long bindDelayMs) {
        if (bound && isReady()) {
            if (listener != null) listener.onReady();
            return;
        }
        final long askedAt = android.os.SystemClock.elapsedRealtime();
        main.post(() -> {
            int auth;
            try {
                auth = ShizukuManager.ensureAuthorized(context);
            } catch (Throwable t) {
                fail(I18n.t("启动注入服务失败：") + describe(t));
                return;
            }
            if (auth != ShizukuManager.AUTH_OK) {
                fail(ShizukuManager.authMessage(auth));
                return;
            }
            try { Shizuku.unbindUserService(args(), connection, true); } catch (Throwable ignored) {}
            bound = false;
            binder = null;
            Runnable doBind = () -> {
                try {
                    Shizuku.bindUserService(args(), connection);
                    bound = true;
                    lastBindAt = askedAt;
                    Log.i(TAG, "bindUserService requested, delay=" + bindDelayMs);
                } catch (Throwable t) {
                    bound = false;
                    binder = null;
                    fail(I18n.t("启动注入服务失败：") + describe(t));
                }
            };
            if (bindDelayMs > 0) main.postDelayed(doBind, bindDelayMs);
            else doBind.run();
        });
    }

    /**
     * 5.5.143：硬重置。
     *
     * 另一种卡法是上一次的 :voice 进程还挂着（音频策略那边卡住），Shizuku 认为服务还活着，
     * 就不再拉新进程，binder 自然永远不回。这里先用 shell 把旧进程杀掉，再延时重新 bind。
     */
    public void hardReset() {
        try { ShizukuManager.killVoiceUserService(context); } catch (Throwable ignored) {}
        connect(320);
    }

    public long lastBindAt() {
        return lastBindAt;
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            try {
                service.linkToDeath(() -> {
                    binder = null;
                    bound = false;
                    if (listener != null) listener.onDisconnected();
                }, 0);
            } catch (RemoteException ignored) {
            }
            Log.i(TAG, "inject service connected");
            if (listener != null) listener.onReady();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binder = null;
            bound = false;
            if (listener != null) listener.onDisconnected();
        }

        @Override
        public void onBindingDied(ComponentName name) {
            binder = null;
            bound = false;
            if (listener != null) listener.onDisconnected();
        }
    };

    public String start(int[] uids, int sampleRate, int channels) {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) return I18n.t("注入服务未连接");
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("com.roomarchive.server.voice.VoiceInjectService");
            data.writeIntArray(uids);
            data.writeInt(sampleRate);
            data.writeInt(channels);
            b.transact(VoiceInjectService.TX_START, data, reply, 0);
            reply.readException();
            int code = reply.readInt();
            String msg = reply.readString();
            return code == 0 ? null : (msg == null || msg.isEmpty() ? I18n.t("注入启动失败") : msg);
        } catch (Throwable t) {
            return I18n.t("注入启动失败：") + describe(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public String setTargets(int[] uids) {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) return I18n.t("注入服务未连接");
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("com.roomarchive.server.voice.VoiceInjectService");
            data.writeIntArray(uids);
            b.transact(VoiceInjectService.TX_TARGETS, data, reply, 0);
            reply.readException();
            int code = reply.readInt();
            String msg = reply.readString();
            return code == 0 ? null : (msg == null || msg.isEmpty() ? I18n.t("切换目标失败") : msg);
        } catch (Throwable t) {
            return I18n.t("切换目标失败：") + describe(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** 送 48k 单声道 PCM16；失败返回错误文本，成功返回 null。 */
    public String write(byte[] pcm) {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) return I18n.t("注入服务未连接");
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("com.roomarchive.server.voice.VoiceInjectService");
            data.writeByteArray(pcm);
            b.transact(VoiceInjectService.TX_WRITE, data, reply, 0);
            reply.readException();
            int code = reply.readInt();
            String msg = reply.readString();
            return code == 0 ? null : msg;
        } catch (Throwable t) {
            return describe(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public void stop() {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("com.roomarchive.server.voice.VoiceInjectService");
            b.transact(VoiceInjectService.TX_STOP, data, reply, 0);
            reply.readException();
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public void disconnect() {
        stop();
        try {
            if (bound) Shizuku.unbindUserService(args(), connection, true);
        } catch (Throwable t) {
            Log.w(TAG, "unbind failed", t);
        }
        bound = false;
        binder = null;
    }

    private void fail(String msg) {
        Log.w(TAG, msg);
        if (listener != null) listener.onError(msg);
    }

    private static String describe(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getClass().getSimpleName()
                + (root.getMessage() == null ? "" : ": " + root.getMessage());
    }
}
