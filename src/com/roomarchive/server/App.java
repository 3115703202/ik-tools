package com.roomarchive.server;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import androidx.core.content.ContextCompat;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArrayList;

import com.roomarchive.server.netdisk.AccountStore;

import moe.shizuku.api.BinderContainer;
import rikka.shizuku.Shizuku;

/**
 * 全局 Application：Shizuku 主动授权。
 * 关键：注册 sticky broadcast receiver，即使 App 在 Shizuku 启动后才打开，
 * 系统也会立即回传最后一次 BINDER_RECEIVED 广播（sticky 机制），拿到 binder。
 */
public class App extends Application {

    private static final String TAG = "IKApp";
    private static App instance;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** 任意页面在前台时每 60 秒补一次匿名心跳，游戏页/工具页也算在线。 */
    private final Handler heartbeatHandler = new Handler(Looper.getMainLooper());
    private int resumedActivities = 0;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            Presence.ping(App.this);
            heartbeatHandler.postDelayed(this, 60_000L);
        }
    };

    /** 包内取 Application Context（插件注册表等无 Activity 场景使用）。 */
    static Context get() {
        return instance == null ? null : instance.getApplicationContext();
    }

    private static final String ACTION_BINDER_RECEIVED = "moe.shizuku.api.action.BINDER_RECEIVED";
    private static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";

    public interface ShizukuStateListener {
        void onShizukuBinderChanged(boolean connected);
    }
    private static final CopyOnWriteArrayList<ShizukuStateListener> listeners = new CopyOnWriteArrayList<>();

    public static void addShizukuListener(ShizukuStateListener l) { listeners.addIfAbsent(l); }
    public static void removeShizukuListener(ShizukuStateListener l) { listeners.remove(l); }
    public static void notifyShizukuChanged() {
        boolean conn = ShizukuManager.isConnected();
        for (ShizukuStateListener l : listeners) l.onShizukuBinderChanged(conn);
    }

    private BroadcastReceiver stickyReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        PanDownloader.AppCtx.set(this);
        DownloadCenter.init(this);
        AccountStore.init(this);
        ParserPluginRegistry.init(this);
        DiagLog.init(this);
        P0.install(this);
        CrashLogger.install(this);
        // 5.5.111：启动安全模式。上次没活到界面出来（含渲染线程 native 崩溃）且当前是英文时，
        // 自动回落中文，避免「一开就退」的死循环；崩溃原文另存 crash/last_en.txt。
        SafeMode.onAppStart(this);
        registerPresenceHeartbeat();
        // 5.x Compose 主壳是深色蓝调；首次安装若用户从未设置过主题，直接落到深色，
        // 避免旧 Java 页面、状态栏仍是浅色导致一打开就割裂。
        try {
            android.content.SharedPreferences sp =
                    getSharedPreferences("ik_tools", MODE_PRIVATE);
            if (!sp.contains("theme")) {
                sp.edit().putInt("theme", 1).apply();
            }
            // v5.0.60：用户反馈浅色页太白，升级后一次性切回深色（之后仍可手动改浅色）
            if (!sp.getBoolean("theme_v60_dark", false)) {
                sp.edit().putInt("theme", 1).putBoolean("theme_v60_dark", true)
                        .putInt("theme_epoch", sp.getInt("theme_epoch", 0) + 1).apply();
            }
        } catch (Throwable ignored) {
        }
        ensureLauncherAlias();
        registerBackButtons();
        try {
            Shizuku.addBinderReceivedListener(new Shizuku.OnBinderReceivedListener() {
                @Override
                public void onBinderReceived() {
                    Log.d(TAG, "Shizuku binder received (listener)");
                    // binder 可能从内置核心切到官方 Shizuku，旧的“已授权”缓存不能继续沿用。
                    ShizukuManager.invalidateAuthCache();
                    notifyShizukuChanged();
                    autoRequestPermission();
                }
            });
            Shizuku.addBinderDeadListener(new Shizuku.OnBinderDeadListener() {
                @Override
                public void onBinderDead() {
                    Log.d(TAG, "Shizuku binder dead");
                    notifyShizukuChanged();
                }
            });
            // 注册授权结果监听：请求授权后接收结果
            Shizuku.addRequestPermissionResultListener(new Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    Log.d(TAG, "Shizuku permission result: " + grantResult);
                    ShizukuManager.invalidateAuthCache();
                    notifyShizukuChanged();
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku listener register failed", t);
        }

        // 注册 sticky receiver：App 后启动时，系统立即回传最后一次广播
        try {
            stickyReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    try {
                        if (!ACTION_BINDER_RECEIVED.equals(intent.getAction())) return;
                        Parcelable p = intent.getParcelableExtra(EXTRA_BINDER);
                        if (p instanceof BinderContainer) {
                            BinderContainer c = (BinderContainer) p;
                            if (c.binder != null) {
                                Log.d(TAG, "sticky broadcast: binder received");
                                Shizuku.onBinderReceived(c.binder, getPackageName());
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "sticky receiver error", t);
                    }
                }
            };
            IntentFilter f = new IntentFilter(ACTION_BINDER_RECEIVED);
            ContextCompat.registerReceiver(this, stickyReceiver, f, ContextCompat.RECEIVER_EXPORTED);
            Log.d(TAG, "sticky receiver registered");
        } catch (Throwable t) {
            Log.w(TAG, "register sticky receiver failed", t);
        }

        // 外部 Shizuku 与内置核心可能同时送 binder；启动后比较一次权限，别让核心 binder
        // 盖住用户在外部 Shizuku 里的授权。
        new Thread(() -> {
            try {
                ShizukuManager.reconcileBinder(getApplicationContext());
                main.post(() -> {
                    ShizukuManager.invalidateAuthCache();
                    notifyShizukuChanged();
                    autoRequestPermission();
                });
            } catch (Throwable ignored) {}
        }, "ik-shizuku-reconcile-start").start();
    }

    /**
     * 启动时校正桌面 alias：只保留用户当前选中的那一套。
     * 旧实现只检查前 15 套 alias，用户选到 Theme/Cloud/Shop/Chat/Map/Mail/Translate/Health
     * 时会被误判成「一套都没开」，于是又把 Default 打开，桌面上就多出一个原版 IK 图标。
     * 这里改成遍历全部 PRESETS，并且 IK 自身处于图标隐身状态时直接跳过，避免把隐身图标顶回来。
     */
    private void ensureLauncherAlias() {
        try {
            if (IconHideActivity.isSelfHidden(this)) return;
            String pkg = getPackageName();
            android.content.pm.PackageManager pm = getPackageManager();
            android.content.SharedPreferences sp =
                    getSharedPreferences("ik_skin", MODE_PRIVATE);
            String selected = sp.getString("alias", "Default");
            boolean valid = false;
            for (Object[] p : SkinActivity.PRESETS) {
                if (((String) p[0]).equals(selected)) { valid = true; break; }
            }
            if (!valid) selected = "Default";
            for (Object[] p : SkinActivity.PRESETS) {
                String key = (String) p[0];
                pm.setComponentEnabledSetting(
                        new android.content.ComponentName(pkg, pkg + ".alias." + key),
                        key.equals(selected)
                                ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        android.content.pm.PackageManager.DONT_KILL_APP);
            }
        } catch (Throwable t) {
            Log.w(TAG, "ensureLauncherAlias failed", t);
        }
    }

    /** 任意 Activity 在前台就保持心跳；退出全部页面立即停，不后台偷跑。 */
    private void registerPresenceHeartbeat() {
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityStarted(android.app.Activity a) {}
            @Override public void onActivityResumed(android.app.Activity a) {
                resumedActivities++;
                heartbeatHandler.removeCallbacks(heartbeat);
                heartbeatHandler.post(heartbeat);
            }
            @Override public void onActivityPaused(android.app.Activity a) {
                resumedActivities--;
                if (resumedActivities <= 0) {
                    resumedActivities = 0;
                    heartbeatHandler.removeCallbacks(heartbeat);
                }
            }
            @Override public void onActivityStopped(android.app.Activity a) {}
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
    }

    /** 所有二级页面自动挂一个左上角返回箭头 */
    private void registerBackButtons() {
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
                if (a instanceof MainActivity) return;
                if (a instanceof SplashActivity) return;
                attachBack(a);
            }
            @Override public void onActivityStarted(android.app.Activity a) {}
            @Override public void onActivityResumed(android.app.Activity a) {}
            @Override public void onActivityPaused(android.app.Activity a) {}
            @Override public void onActivityStopped(android.app.Activity a) {}
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
    }

    private void attachBack(final android.app.Activity a) {
        try {
            final android.view.View decor = a.getWindow().getDecorView();
            decor.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.view.ViewGroup vg = (android.view.ViewGroup) decor;
                        if (vg.findViewWithTag("ik_back") != null) return;
                        float d = a.getResources().getDisplayMetrics().density;
                        int size = (int) (38 * d + 0.5f);
                        int margin = (int) (8 * d + 0.5f);
                        int status = statusBarHeight(a);

                        android.widget.TextView btn = new android.widget.TextView(a);
                        btn.setTag("ik_back");
                        btn.setText("←");
                        btn.setTextSize(17);
                        btn.setGravity(android.view.Gravity.CENTER);
                        btn.setTextColor(Tools.isDark(a) ? 0xFFFFFFFF : 0xFF111827);
                        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                        bg.setColor(Tools.isDark(a) ? 0x99202A37 : 0xCCFFFFFF);
                        bg.setStroke((int) (1 * d), Tools.isDark(a) ? 0x55FFFFFF : 0x22000000);
                        btn.setBackground(bg);
                        btn.setElevation(6 * d);
                        btn.setOnClickListener(new android.view.View.OnClickListener() {
                            @Override
                            public void onClick(android.view.View v) {
                                a.finish();
                            }
                        });

                        android.widget.FrameLayout.LayoutParams lp =
                                new android.widget.FrameLayout.LayoutParams(size, size);
                        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                        lp.leftMargin = margin;
                        lp.topMargin = status + margin;
                        vg.addView(btn, lp);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private int statusBarHeight(android.content.Context c) {
        try {
            int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return c.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        return (int) (24 * c.getResources().getDisplayMetrics().density);
    }

    public static void autoRequestPermission() {
        if (instance == null) return;
        instance.main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!ShizukuManager.isAuthorized()) {
                        Log.d(TAG, "auto requesting Shizuku permission");
                        ShizukuManager.requestPermission(instance);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "auto request failed", t);
                }
            }
        });
    }

    public static void resumeCheck() {
        // 用户可能刚从 Shizuku App 手动打开开关回来，必须清缓存再查，否则一直显示待授权。
        ShizukuManager.invalidateAuthCache();
        if (instance == null) return;
        // 回前台时在后台比较“外部 Shizuku / 内置核心”两边的授权，避免查错服务。
        new Thread(() -> {
            try {
                ShizukuManager.reconcileBinder(instance);
            } catch (Throwable ignored) {}
            if (instance != null) {
                instance.main.post(() -> {
                    ShizukuManager.invalidateAuthCache();
                    autoRequestPermission();
                });
            }
        }, "ik-shizuku-reconcile-resume").start();
    }
}
