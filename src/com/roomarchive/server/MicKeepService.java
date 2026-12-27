package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 前台保流 + APP 绑定触发。
 *
 * 两件事：
 * - 前台服务：播放时不掉队，切后台、锁屏都不被系统回收；
 * - 绑定触发：用 Shizuku 的 shell 读当前前台包名，进指定 App 自动开麦、退出自动关。
 *   没有用「使用情况访问」权限，因为它要用户单独去设置里点，体验更差。
 */
public class MicKeepService extends Service {

    public static final String ACTION_START = "com.roomarchive.server.MIC_KEEP_START";
    public static final String ACTION_STOP = "com.roomarchive.server.MIC_KEEP_STOP";
    public static final String ACTION_TOGGLE = "com.roomarchive.server.MIC_TOGGLE";
    private static final String CHANNEL = "ik_mic_keep";
    private static final int NOTI_ID = 0x4D31;

    private Handler handler;
    private Runnable poller;
    private boolean autoStarted;
    private String lastPkg = "";

    public static void start(Context c) {
        try {
            Intent it = new Intent(c, MicKeepService.class);
            it.setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(it);
            else c.startService(it);
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, MicKeepService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        ensureChannel();
        startForeground(NOTI_ID, build());
        schedulePoll();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(a)) {
            AudioEngine.stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(a)) {
            if (AudioEngine.isPlaying()) AudioEngine.stop();
            else if (AudioEngine.lastUri() != null) AudioEngine.play(this, AudioEngine.lastUri(), AudioEngine.lastName());
            notifyChange();
        }
        return START_STICKY;
    }

    private void schedulePoll() {
        poller = new Runnable() {
            @Override
            public void run() {
                try {
                    pollOnce();
                } catch (Throwable ignored) {
                }
                handler.postDelayed(this, 4000);
            }
        };
        handler.postDelayed(poller, 3000);
    }

    private void pollOnce() {
        boolean enabled = Prefs.get(this).getBoolean(Prefs.KEY_BIND_ON, false);
        String pkg = Prefs.get(this).getString(Prefs.KEY_BIND_PKG, "");
        if (!enabled || pkg == null || pkg.trim().isEmpty()) {
            autoStarted = false;
            return;
        }
        if (!ShizukuManager.isAuthorized()) return;
        String out = ShizukuManager.execShell(this, new String[]{"sh", "-c",
                "dumpsys window 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -3"});
        if (out == null || out.isEmpty()) return;
        String cur = lastPkg;
        int u = out.indexOf("u0 ");
        if (u >= 0) {
            String rest = out.substring(u + 3).trim();
            int space = rest.indexOf(' ');
            String token = space > 0 ? rest.substring(0, space) : rest;
            int slash = token.indexOf('/');
            cur = slash > 0 ? token.substring(0, slash) : token;
        }
        lastPkg = cur;
        boolean match = cur.equals(pkg.trim());
        if (match && !autoStarted) {
            autoStarted = true;
            if (!AudioEngine.isPlaying() && AudioEngine.lastUri() != null) {
                AudioEngine.play(this, AudioEngine.lastUri(), AudioEngine.lastName());
                notifyChange();
            }
        } else if (!match && autoStarted) {
            autoStarted = false;
            if (AudioEngine.isPlaying()) {
                AudioEngine.stop();
                notifyChange();
            }
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, I18n.t("虚拟麦克风保流"), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification build() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        Intent open = new Intent(this, VirtualMicActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        Intent toggle = new Intent(this, MicKeepService.class).setAction(ACTION_TOGGLE);
        PendingIntent pt = PendingIntent.getService(this, 2, toggle,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        Intent stop = new Intent(this, MicKeepService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 3, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        String name = AudioEngine.lastName();
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(I18n.t("虚拟麦克风保流中"))
                .setContentText(AudioEngine.isPlaying() ? (I18n.t("正在内放：") + (name.isEmpty() ? I18n.t("音频") : name)) : I18n.t("已就绪，等待内放"))
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_play, AudioEngine.isPlaying() ? I18n.t("停止") : I18n.t("播放"), pt).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, I18n.t("关闭保流"), ps).build());
        if (Build.VERSION.SDK_INT >= 21) b.setVisibility(Notification.VISIBILITY_PUBLIC);
        return b.build();
    }

    private void notifyChange() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTI_ID, build());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        if (handler != null && poller != null) handler.removeCallbacks(poller);
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /* ---------------- 配置 ---------------- */

    public static final class Prefs {
        public static final String KEY_BIND_ON = "mic_bind_on";
        public static final String KEY_BIND_PKG = "mic_bind_pkg";
        public static final String KEY_FGS = "mic_fg_service";
        private static final String NAME = "ik_virtual_mic";

        public static android.content.SharedPreferences get(Context c) {
            return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
        }
    }

    static Uri safeUri(String s) {
        try {
            return s == null || s.isEmpty() ? null : Uri.parse(s);
        } catch (Throwable t) {
            return null;
        }
    }
}
