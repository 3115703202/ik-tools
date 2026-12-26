package com.roomarchive.server;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.TrafficStats;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 灵动岛 · 悬浮胶囊。
 * 只依赖「悬浮窗」权限；通知内容靠通知使用权、音乐控制靠媒体按键广播。
 * 显示：时间 / 电量 / 应用图标 / 通知、音乐、充电、通话、下载进度、网速、倒计时。
 */
public class IslandService extends Service {

    public static final String PREFS = "ik_island";
    public static final String KEY_ON = "on";
    public static final String KEY_ALWAYS = "always";
    public static final String KEY_HIDE_LAND = "hide_land";

    private static boolean running = false;
    private WindowManager wm;
    private View island;
    private TextView timeView, batteryView, dateView, detailView, notifyView, badgeView, musicView;
    private TextView timerView, speedView, tempView, progressView, callView;
    private ImageView appIcon;
    private LinearLayout detailBox, musicRow, quickRow;
    private FrameLayout progressBox;
    private boolean expanded = false, landscape = false, silentUntil = false;
    private int battery = -1, chargeState = 0, temp = 0;
    private boolean idleHidden = false, lowPowerStatic = false;
    private long rx = -1, lastSample = 0;
    private String lastPkg = null;
    private int notifyCount = 0;
    private long silentAt = 0;
    private long timerEnd = 0;
    private String timerLabel = "";
    private int downloadPct = -1;
    private String downloadName = "";
    private String callState = "";
    private long callAt = 0;

    private boolean pref(String k, boolean def) {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(k, def);
    }

    private int prefInt(String k, int def) {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getInt(k, def);
    }

    private void setVisible(boolean v) {
        if (island == null) return;
        island.setVisibility(v ? View.VISIBLE : View.GONE);
        idleHidden = !v;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());

    private final Runnable clock = new Runnable() {
        @Override public void run() {
            refreshTime();
            refreshSpeed();
            if (!lowPowerStatic) refreshBattery();
            ui.postDelayed(this, 2000);
        }
    };

    private final BroadcastReceiver eventRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (i == null) return;
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                if (pref("lock", false)) showTemp(I18n.t("已锁定 · 通知仍会上岛"), 4000);
                return;
            }
            if (Intent.ACTION_SCREEN_ON.equals(a)) {
                if (pref("unlock", false)) showTemp(I18n.t("已解锁"), 2500);
                return;
            }
            if ("android.media.VOLUME_CHANGED_ACTION".equals(a)) {
                if (!pref("volume", false)) return;
                try {
                    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                    int v = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                    int m = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
                    showTemp(I18n.t("音量 ") + (m > 0 ? Math.round(v * 100f / m) : 0) + "%", 2500);
                } catch (Throwable ignored) {}
                return;
            }
            if ("android.media.RINGER_MODE_CHANGED".equals(a)) {
                if (!pref("ringer", false)) return;
                try {
                    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                    int mode = am.getRingerMode();
                    showTemp(mode == android.media.AudioManager.RINGER_MODE_SILENT ? I18n.t("静音模式") :
                            mode == android.media.AudioManager.RINGER_MODE_VIBRATE ? I18n.t("震动模式") : I18n.t("响铃模式"), 2500);
                } catch (Throwable ignored) {}
                return;
            }
            if ("com.roomarchive.server.ISLAND_PROGRESS".equals(a)) {
                downloadPct = i.getIntExtra("pct", -1);
                downloadName = i.getStringExtra("name");
                if (downloadPct < 0) {
                    if (progressBox != null) progressBox.setVisibility(View.GONE);
                } else {
                    setVisible(true);
                    if (progressBox != null) progressBox.setVisibility(View.VISIBLE);
                    if (progressView != null) progressView.setText((downloadName == null ? I18n.t("下载") : downloadName)
                            + " " + downloadPct + "%");
                }
                return;
            }
            if ("com.roomarchive.server.ISLAND_TIMER".equals(a)) {
                long sec = i.getLongExtra("sec", 0);
                timerLabel = i.getStringExtra("label");
                timerEnd = System.currentTimeMillis() + sec * 1000L;
                setVisible(true);
                refreshTimer();
                return;
            }
            if ("com.roomarchive.server.ISLAND_CALL".equals(a)) {
                callState = i.getStringExtra("state");
                callAt = System.currentTimeMillis();
                setVisible(true);
                refreshCall();
                return;
            }
            if ("com.roomarchive.server.ISLAND_RESIZE".equals(a)) {
                applySize();
            }
        }
    };

    private void showTemp(String text, long restoreMs) {
        if (timeView == null) return;
        setVisible(true);
        timeView.setText(text);
        ui.removeCallbacks(restoreClock);
        if (restoreMs > 0) {
            ui.postDelayed(restoreClock, restoreMs);
            if (!pref(KEY_ALWAYS, true)) ui.postDelayed(hideIfIdle, restoreMs);
        }
    }

    private final BroadcastReceiver islandRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (i == null) return;
            if ("com.roomarchive.server.ISLAND_NOTIFY".equals(i.getAction())) {
                boolean music = i.getBooleanExtra("music", false);
                if (music && !pref("music", false)) return;
                if (!music && !pref("notify", true)) return;
                String pkg = i.getStringExtra("pkg");
                if (pkg != null && !allowed(pkg) && !music) return;
                setVisible(true);
                String title = i.getStringExtra("title");
                String text = i.getStringExtra("text");
                String line = (title == null ? "" : title) + (text == null || text.isEmpty() ? "" : "：" + text);
                if (line.length() > 26) line = line.substring(0, 26) + "…";
                notifyCount++;
                if (badgeView != null) {
                    badgeView.setVisibility(notifyCount > 1 ? View.VISIBLE : View.GONE);
                    badgeView.setText("+" + (notifyCount - 1));
                }
                timeView.setText(line.isEmpty() ? I18n.t("新通知") : line);
                if (notifyView != null) notifyView.setText(line);
                if (pkg != null) {
                    lastPkg = pkg;
                    loadIcon(pkg);
                }
                if (music) {
                    musicRow.setVisibility(View.VISIBLE);
                    musicView.setText(title == null ? I18n.t("正在播放") : title);
                }
                ui.removeCallbacks(restoreClock);
                ui.postDelayed(restoreClock, 6000);
                if (!pref(KEY_ALWAYS, true)) ui.postDelayed(hideIfIdle, 6000);
            } else if ("com.roomarchive.server.ISLAND_FOREGROUND".equals(i.getAction())) {
                String pkg = i.getStringExtra("pkg");
                if (pkg != null && !pkg.isEmpty() && detailView != null) {
                    detailView.setText("前台：" + pkg + I18n.t(" · 点击胶囊收起"));
                }
            }
        }
    };

    private boolean allowed(String pkg) {
        String list = getSharedPreferences(PREFS, MODE_PRIVATE).getString("whitelist", "");
        if (list == null || list.trim().isEmpty()) return true;
        for (String p : list.split(",")) if (p.trim().equals(pkg)) return true;
        return list.contains("*");
    }

    private final Runnable restoreClock = new Runnable() {
        @Override public void run() { refreshTime(); }
    };

    private final Runnable hideIfIdle = new Runnable() {
        @Override public void run() {
            if (!pref(KEY_ALWAYS, true)) setVisible(false);
        }
    };

    private final BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, battery);
            chargeState = i.getIntExtra(BatteryManager.EXTRA_STATUS, chargeState);
            temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, temp);
            refreshBattery();
            boolean charging = chargeState == BatteryManager.BATTERY_STATUS_CHARGING
                    || chargeState == BatteryManager.BATTERY_STATUS_FULL;
            if (charging && pref("charge", true)) {
                setVisible(true);
                if (battery >= 100) showTemp(I18n.t("已充满 · 100%"), 3500);
            } else if (!pref(KEY_ALWAYS, true)) setVisible(false);
            if (battery >= 0 && battery <= 20 && !charging) {
                long lastWarn = getSharedPreferences(PREFS, MODE_PRIVATE).getLong("last_lowwarn", 0);
                if (System.currentTimeMillis() - lastWarn > 6 * 3600 * 1000L) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong("last_lowwarn", System.currentTimeMillis()).apply();
                    showTemp(I18n.t("电量低 · ") + battery + "%", 4000);
                }
            }
        }
    };

    public static boolean isRunning() { return running; }

    public static void start(Context c) {
        try { Fg.start(c, IslandService.class); } catch (Throwable ignored) {}
    }

    public static void stop(Context c) {
        try { c.stopService(new Intent(c, IslandService.class)); } catch (Throwable ignored) {}
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        Fg.go(this, "overlay", I18n.t("灵动岛运行中"), 33);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildIsland();
        ContextCompat.registerReceiver(this, batteryRx,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_EXPORTED);
        IntentFilter f = new IntentFilter();
        f.addAction("com.roomarchive.server.ISLAND_NOTIFY");
        f.addAction("com.roomarchive.server.ISLAND_FOREGROUND");
        ContextCompat.registerReceiver(this, islandRx, f, ContextCompat.RECEIVER_NOT_EXPORTED);
        IntentFilter sf = new IntentFilter();
        sf.addAction(Intent.ACTION_SCREEN_ON);
        sf.addAction(Intent.ACTION_SCREEN_OFF);
        sf.addAction("android.media.VOLUME_CHANGED_ACTION");
        sf.addAction("android.media.RINGER_MODE_CHANGED");
        sf.addAction("com.roomarchive.server.ISLAND_PROGRESS");
        sf.addAction("com.roomarchive.server.ISLAND_TIMER");
        sf.addAction("com.roomarchive.server.ISLAND_CALL");
        sf.addAction("com.roomarchive.server.ISLAND_RESIZE");
        ContextCompat.registerReceiver(this, eventRx, sf, ContextCompat.RECEIVER_EXPORTED);
        ui.post(clock);
        if (!pref(KEY_ALWAYS, true)) setVisible(false);
        running = true;
    }

    private void buildIsland() {
        island = buildView();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(prefInt("cap_w", 156)), WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | gravityForPosition();
        lp.y = dp(prefInt("offset_y", 6));
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        try {
            wm.addView(island, lp);
        } catch (Throwable t) {
            running = false;
            stopSelf();
        }
    }

    private int gravityForPosition() {
        int pos = prefInt("pos", 0);
        if (pos == 1) return Gravity.START;
        if (pos == 2) return Gravity.END;
        return Gravity.CENTER_HORIZONTAL;
    }

    private View buildView() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(8), dp(14), dp(8));
        card.setBackground(cardBg());
        card.setElevation(dp(10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        appIcon = new ImageView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(14), dp(14));
        ilp.rightMargin = dp(6);
        appIcon.setVisibility(View.GONE);
        row.addView(appIcon, ilp);

        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(skinDot());
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.rightMargin = dp(8);
        row.addView(dot, dlp);

        timeView = new TextView(this);
        timeView.setTextColor(textColor());
        timeView.setTextSize(13);
        timeView.setTypeface(Typeface.DEFAULT_BOLD);
        timeView.setMaxLines(1);
        row.addView(timeView);

        badgeView = new TextView(this);
        badgeView.setTextColor(Color.WHITE);
        badgeView.setTextSize(8);
        badgeView.setVisibility(View.GONE);
        badgeView.setPadding(dp(4), 0, dp(4), dp(1));
        GradientDrawable bb = new GradientDrawable();
        bb.setCornerRadius(dp(6));
        bb.setColor(0xFFEF4444);
        badgeView.setBackground(bb);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.leftMargin = dp(5);
        row.addView(badgeView, blp);

        View gap = new View(this);
        row.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));

        batteryView = new TextView(this);
        batteryView.setTextColor(accentColor());
        batteryView.setTextSize(11);
        row.addView(batteryView);

        card.addView(row);

        detailBox = new LinearLayout(this);
        detailBox.setOrientation(LinearLayout.VERTICAL);
        detailBox.setVisibility(View.GONE);
        detailBox.setPadding(0, dp(8), 0, dp(2));

        dateView = new TextView(this);
        dateView.setTextColor(subColor());
        dateView.setTextSize(11);
        detailBox.addView(dateView);

        notifyView = new TextView(this);
        notifyView.setTextColor(0xFFFFD166);
        notifyView.setTextSize(10);
        notifyView.setPadding(0, dp(2), 0, dp(2));
        detailBox.addView(notifyView);

        musicRow = new LinearLayout(this);
        musicRow.setOrientation(LinearLayout.HORIZONTAL);
        musicRow.setGravity(Gravity.CENTER_VERTICAL);
        musicRow.setVisibility(View.GONE);
        musicRow.setPadding(0, dp(4), 0, dp(2));
        musicView = new TextView(this);
        musicView.setTextSize(10);
        musicView.setTextColor(subColor());
        musicRow.addView(musicView, new LinearLayout.LayoutParams(0, -2, 1f));
        musicRow.addView(mediaBtn("⏮", () -> key(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)));
        musicRow.addView(mediaBtn("⏯", () -> key(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)));
        musicRow.addView(mediaBtn("⏭", () -> key(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)));
        detailBox.addView(musicRow);

        callView = new TextView(this);
        callView.setTextSize(10);
        callView.setTextColor(0xFF22C55E);
        callView.setVisibility(View.GONE);
        detailBox.addView(callView);

        progressBox = new FrameLayout(this);
        progressBox.setVisibility(View.GONE);
        progressView = new TextView(this);
        progressView.setTextSize(10);
        progressView.setTextColor(0xFF38BDF8);
        progressBox.addView(progressView);
        detailBox.addView(progressBox);

        timerView = new TextView(this);
        timerView.setTextSize(10);
        timerView.setTextColor(0xFFFFA94D);
        timerView.setVisibility(View.GONE);
        detailBox.addView(timerView);

        LinearLayout statRow = new LinearLayout(this);
        statRow.setOrientation(LinearLayout.HORIZONTAL);
        speedView = new TextView(this);
        speedView.setTextSize(9);
        speedView.setTextColor(subColor());
        speedView.setText("↓0 KB/s ↑0 KB/s");
        statRow.addView(speedView, new LinearLayout.LayoutParams(0, -2, 1f));
        tempView = new TextView(this);
        tempView.setTextSize(9);
        tempView.setTextColor(subColor());
        tempView.setGravity(Gravity.END);
        statRow.addView(tempView, new LinearLayout.LayoutParams(0, -2, 1f));
        detailBox.addView(statRow);

        quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setPadding(0, dp(6), 0, dp(2));
        quickRow.addView(quick("Wi-Fi", () -> open("android.settings.WIFI_SETTINGS")));
        quickRow.addView(quick(I18n.t("蓝牙"), () -> open("android.settings.BLUETOOTH_SETTINGS")));
        quickRow.addView(quick(I18n.t("手电"), this::toggleFlash));
        quickRow.addView(quick(I18n.t("亮度"), () -> open("android.settings.DISPLAY_SETTINGS")));
        detailBox.addView(quickRow);

        detailView = new TextView(this);
        detailView.setTextColor(subColor());
        detailView.setTextSize(10);
        detailView.setPadding(0, dp(2), 0, dp(8));
        detailBox.addView(detailView);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView open = pill(I18n.t("打开工具箱"), 0xFF2563EB);
        open.setOnClickListener(v -> {
            Intent it = new Intent(this, MainActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { startActivity(it); } catch (Throwable ignored) {}
            toggle();
        });
        TextView close = pill(I18n.t("关闭灵动岛"), 0x33FFFFFF);
        close.setOnClickListener(v -> stopSelf());
        btns.addView(open);
        btns.addView(close);
        detailBox.addView(btns);

        card.addView(detailBox);

        row.setOnClickListener(v -> toggle());
        row.setOnLongClickListener(v -> { silentFor(5 * 60 * 1000L); return true; });
        row.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            long downAt;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getX(); downY = e.getY(); downAt = System.currentTimeMillis();
                        return false;
                    case MotionEvent.ACTION_UP:
                        float dx = e.getX() - downX;
                        if (Math.abs(dx) > dp(30)) {
                            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                    .putInt("pos", dx > 0 ? 2 : 1).apply();
                            applySize();
                            return true;
                        }
                        if (System.currentTimeMillis() - downAt < 260 && e.getPointerCount() == 1) {
                            return false;
                        }
                        return false;
                }
                return false;
            }
        });

        notifyView.setOnClickListener(v -> {
            if (lastPkg != null) {
                Intent it = getPackageManager().getLaunchIntentForPackage(lastPkg);
                if (it != null) {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(it); } catch (Throwable ignored) {}
                }
            }
        });
        progressView.setOnClickListener(v -> open("android.settings.APPLICATION_SETTINGS"));

        refreshTime();
        refreshBattery();
        return card;
    }

    private GradientDrawable cardBg() {
        int skin = prefInt("skin", 0);
        GradientDrawable bg;
        if (skin == 1) {
            bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xF2FFFFFF, 0xF2EDF2F8});
            bg.setStroke(dp(1), 0x33000000);
        } else if (skin == 2) {
            bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0x991E293B, 0x990F172A});
            bg.setStroke(dp(1), 0x44FFFFFF);
        } else {
            bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xF0121620, 0xF0070A10});
            bg.setStroke(dp(1), 0x33FFFFFF);
        }
        bg.setCornerRadius(dp(22));
        return bg;
    }

    private int textColor() { return prefInt("skin", 0) == 1 ? 0xFF0F172A : Color.WHITE; }

    private int subColor() { return prefInt("skin", 0) == 1 ? 0xFF64748B : 0xFF9FB3C8; }

    private int accentColor() { return prefInt("skin", 0) == 1 ? 0xFF0284C7 : 0xFF9FE8FF; }

    private int skinDot() { return prefInt("skin", 0) == 1 ? 0xFF0284C7 : 0xFF22D3EE; }

    private TextView mediaBtn(String text, Runnable r) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(textColor());
        tv.setPadding(dp(8), dp(2), dp(8), dp(2));
        tv.setOnClickListener(v -> r.run());
        return tv;
    }

    private void key(int code) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            long now = System.currentTimeMillis();
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_DOWN, code, 0));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_UP, code, 0));
        } catch (Throwable ignored) {}
    }

    private TextView quick(String text, Runnable r) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(9);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(textColor());
        tv.setPadding(dp(6), dp(6), dp(6), dp(6));
        tv.setBackground(glassPill());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.rightMargin = dp(4);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> r.run());
        return tv;
    }

    private GradientDrawable glassPill() {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(prefInt("skin", 0) == 1 ? 0x22000000 : 0x33FFFFFF);
        return g;
    }

    private void open(String action) {
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    private android.hardware.Camera cam;
    private android.hardware.Camera.Parameters camParams;

    private void toggleFlash() {
        try {
            if (cam == null) {
                cam = android.hardware.Camera.open();
                camParams = cam.getParameters();
                if (!camParams.getFlashMode().equals(android.hardware.Camera.Parameters.FLASH_MODE_TORCH)) {
                    camParams.setFlashMode(android.hardware.Camera.Parameters.FLASH_MODE_TORCH);
                    cam.setParameters(camParams);
                    cam.startPreview();
                    showTemp(I18n.t("手电已开"), 2000);
                } else {
                    camParams.setFlashMode(android.hardware.Camera.Parameters.FLASH_MODE_OFF);
                    cam.setParameters(camParams);
                    cam.stopPreview();
                    cam.release();
                    cam = null;
                    showTemp(I18n.t("手电已关"), 2000);
                }
            } else {
                camParams.setFlashMode(android.hardware.Camera.Parameters.FLASH_MODE_OFF);
                cam.setParameters(camParams);
                cam.stopPreview();
                cam.release();
                cam = null;
                showTemp(I18n.t("手电已关"), 2000);
            }
        } catch (Throwable t) {
            showTemp(I18n.t("手电不可用"), 2000);
            try { if (cam != null) cam.release(); } catch (Throwable ignored) {}
            cam = null;
        }
    }

    private TextView pill(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(10);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(color);
        tv.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void toggle() {
        expanded = !expanded;
        detailBox.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            notifyCount = 0;
            if (badgeView != null) badgeView.setVisibility(View.GONE);
            detailBox.setScaleY(0.6f);
            detailBox.setAlpha(0f);
            detailBox.animate().scaleY(1f).alpha(1f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE_OUT)
                    .setInterpolator(new OvershootInterpolator(1.2f)).start();
        }
        applySize();
        applyVisibility();
    }

    private void applySize() {
        if (island == null) return;
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) island.getLayoutParams();
        int capW = prefInt("cap_w", 156);
        int expW = prefInt("exp_w", 272);
        lp.width = dp(expanded ? expW : capW);
        island.setAlpha(prefInt("alpha", 100) / 100f);
        if (expanded) {
            int h = prefInt("exp_h", 0);
            lp.height = h > 0 ? dp(h) : WindowManager.LayoutParams.WRAP_CONTENT;
        } else {
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        }
        lp.gravity = Gravity.TOP | gravityForPosition();
        lp.y = dp(prefInt("offset_y", 6));
        try { wm.updateViewLayout(island, lp); } catch (Throwable ignored) {}
    }

    private void silentFor(long ms) {
        silentAt = System.currentTimeMillis() + ms;
        silentUntil = true;
        showTemp(I18n.t("静默 ") + (ms / 60000) + I18n.t(" 分钟"), 2500);
    }

    private void refreshTime() {
        if (timeView == null) return;
        if (silentUntil && System.currentTimeMillis() > silentAt) silentUntil = false;
        if (silentUntil) return;
        timeView.setText(new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date()));
        if (dateView != null) {
            dateView.setText(new SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(new Date()));
        }
        refreshTimer();
    }

    private void refreshTimer() {
        if (timerView == null) return;
        if (timerEnd <= System.currentTimeMillis()) {
            if (timerView.getVisibility() == View.VISIBLE && timerEnd > 0) showTemp(I18n.t("倒计时结束"), 3000);
            timerEnd = 0;
            timerView.setVisibility(View.GONE);
            return;
        }
        long left = (timerEnd - System.currentTimeMillis()) / 1000;
        timerView.setVisibility(View.VISIBLE);
        timerView.setText("⏱ " + (timerLabel == null ? I18n.t("倒计时") : timerLabel) + " "
                + String.format(Locale.US, "%02d:%02d", left / 60, left % 60));

        refreshCall();
    }

    private void refreshCall() {
        if (callView == null || callState == null || callState.isEmpty()) return;
        long s = (System.currentTimeMillis() - callAt) / 1000;
        callView.setVisibility(View.VISIBLE);
        callView.setText("📞 " + callState + " " + String.format(Locale.US, "%02d:%02d", s / 60, s % 60));
    }

    private void refreshBattery() {
        if (batteryView == null) return;
        String s = (battery >= 0 ? battery + "%" : "--");
        if (chargeState == BatteryManager.BATTERY_STATUS_CHARGING) s += " ⚡";
        else if (chargeState == BatteryManager.BATTERY_STATUS_FULL) s += " ✔";
        batteryView.setText(s);
        if (tempView != null && pref("show_temp", true)) {
            tempView.setText(temp > 0 ? String.format(Locale.US, "%.1f℃", temp / 10f) : "");
        } else if (tempView != null) tempView.setText("");
        if (detailView != null) {
            String eta = "";
            if (chargeState == BatteryManager.BATTERY_STATUS_CHARGING && battery > 0 && battery < 100) {
                eta = I18n.t(" · 预计 ") + ((100 - battery) * 15 / 10) + I18n.t(" 分钟充满");
            }
            detailView.setText((chargeState == BatteryManager.BATTERY_STATUS_CHARGING
                    ? I18n.t("正在充电 · ") : I18n.t("电池 ")) + (battery >= 0 ? battery + "%" : I18n.t("未知")) + eta
                    + I18n.t(" · 点击胶囊收起"));
        }
        lowPowerStatic = pref("low_power_static", false) && battery >= 0 && battery <= 15;
    }

    private void refreshSpeed() {
        if (speedView == null || !pref("show_speed", true)) return;
        long now = System.currentTimeMillis();
        long total = TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes();
        if (rx < 0 || now - lastSample < 900) {
            rx = total;
            lastSample = now;
            if (rx < 0) speedView.setText("");
            return;
        }
        long delta = Math.max(0, total - rx);
        double kb = delta / 1024.0 / ((now - lastSample) / 1000.0);
        speedView.setText(String.format(Locale.US, I18n.t("网速 %.0f KB/s"), kb));
        rx = total;
        lastSample = now;
    }

    private void loadIcon(String pkg) {
        try {
            appIcon.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
            appIcon.setVisibility(View.VISIBLE);
        } catch (Throwable t) {
            appIcon.setVisibility(View.GONE);
        }
    }

    private void applyVisibility() {
        if (island == null) return;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean hide = sp.getBoolean(KEY_HIDE_LAND, true);
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (hide && land && !expanded) { island.setVisibility(View.GONE); return; }
        if (!expanded && idleHidden && !pref(KEY_ALWAYS, true)) { island.setVisibility(View.GONE); return; }
        if (inDnd()) { island.setVisibility(View.GONE); return; }
        island.setVisibility(View.VISIBLE);
    }

    private boolean inDnd() {
        if (!pref("dnd", false)) return false;
        int h = Integer.parseInt(new SimpleDateFormat("H", Locale.US).format(new Date()));
        int start = prefInt("dnd_start", 23), end = prefInt("dnd_end", 7);
        if (start <= end) return h >= start && h < end;
        return h >= start || h < end;
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        applyVisibility();
    }

    @Override public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        try { unregisterReceiver(batteryRx); } catch (Throwable ignored) {}
        try { unregisterReceiver(islandRx); } catch (Throwable ignored) {}
        try { unregisterReceiver(eventRx); } catch (Throwable ignored) {}
        try { if (cam != null) cam.release(); } catch (Throwable ignored) {}
        try { if (island != null && wm != null) wm.removeView(island); } catch (Throwable ignored) {}
        island = null;
        running = false;
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
