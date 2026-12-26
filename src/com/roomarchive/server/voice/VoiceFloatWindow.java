package com.roomarchive.server.voice;

import com.roomarchive.server.I18n;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import com.roomarchive.server.Tools;

import java.util.Locale;

/** 可拖动悬浮窗：切音色、调音高、看状态、控制录音和开始/停止。 */
public class VoiceFloatWindow {

    private final Context context;
    private final WindowManager wm;
    private final WindowManager.LayoutParams params;
    private LinearLayout root;
    private TextView title, status, presetName, monitorBtn, recordBtn, startBtn, pitchLabel;
    private SeekBar pitchBar;
    private ProgressBar levelBar;
    private VoiceConfig config;
    private int presetIndex;
    private float downX, downY;
    private int startX, startY;

    private final VoiceState.Listener stateListener = this::updateTexts;

    public VoiceFloatWindow(Context context) {
        this.context = context;
        this.wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                Tools.dp(context, 272), WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Tools.dp(context, 14);
        params.y = Tools.dp(context, 110);
    }

    public void show(VoiceConfig cfg) {
        config = cfg.clone();
        presetIndex = VoicePreset.indexOf(config.presetId);
        boolean fresh = root == null || root.getParent() == null;
        if (root == null) build();
        updateTexts();
        try {
            if (root.getParent() == null) wm.addView(root, params);
        } catch (Throwable ignored) {
        }
        if (fresh) VoiceState.addListener(stateListener);
    }

    /** 页面/服务改了音色或参数时同步到悬浮窗，避免悬浮窗显示旧值。 */
    public void sync(VoiceConfig cfg) {
        if (cfg == null) return;
        config = cfg.clone();
        presetIndex = VoicePreset.indexOf(config.presetId);
        updateTexts();
    }

    public void hide() {
        VoiceState.removeListener(stateListener);
        if (root != null && root.getParent() != null) {
            try { wm.removeView(root); } catch (Throwable ignored) {}
        }
        root = null;
    }

    private void build() {
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Tools.dp(context, 14), Tools.dp(context, 12),
                Tools.dp(context, 14), Tools.dp(context, 12));
        root.setBackground(Tools.liquidGlassCard(context, 20));
        Tools.setElevation(root, 12);

        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        title = new TextView(context);
        title.setText(I18n.t("IK 实时变声"));
        title.setTextSize(14);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(context));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        TextView close = new TextView(context);
        close.setText(I18n.t("收起"));
        close.setTextSize(11);
        close.setTextColor(Tools.subTextColor(context));
        close.setPadding(Tools.dp(context, 8), Tools.dp(context, 4),
                Tools.dp(context, 2), Tools.dp(context, 4));
        close.setOnClickListener(v -> VoiceChangerService.toggleFloat(context, false));
        head.addView(close);

        head.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = params.x;
                    startY = params.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    params.x = startX + (int) (e.getRawX() - downX);
                    params.y = startY + (int) (e.getRawY() - downY);
                    try { wm.updateViewLayout(root, params); } catch (Throwable ignored) {}
                    return true;
            }
            return false;
        });
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(context);
        status.setTextSize(10);
        status.setTextColor(Tools.subTextColor(context));
        status.setPadding(0, Tools.dp(context, 6), 0, 0);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        levelBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        levelBar.setMax(100);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, Tools.dp(context, 4));
        llp.topMargin = Tools.dp(context, 6);
        root.addView(levelBar, llp);

        LinearLayout presetRow = new LinearLayout(context);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setGravity(Gravity.CENTER_VERTICAL);
        presetRow.setPadding(0, Tools.dp(context, 10), 0, 0);
        presetRow.addView(btn("‹", v -> stepPreset(-1)), new LinearLayout.LayoutParams(
                Tools.dp(context, 38), Tools.dp(context, 34)));
        presetName = new TextView(context);
        presetName.setTextSize(13);
        presetName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        presetName.setTextColor(Tools.textColor(context));
        presetName.setGravity(Gravity.CENTER);
        presetRow.addView(presetName, new LinearLayout.LayoutParams(0, -2, 1));
        presetRow.addView(btn("›", v -> stepPreset(1)), new LinearLayout.LayoutParams(
                Tools.dp(context, 38), Tools.dp(context, 34)));
        root.addView(presetRow, new LinearLayout.LayoutParams(-1, -2));

        pitchLabel = new TextView(context);
        pitchLabel.setTextSize(10);
        pitchLabel.setTextColor(Tools.subTextColor(context));
        pitchLabel.setPadding(0, Tools.dp(context, 8), 0, 0);
        root.addView(pitchLabel, new LinearLayout.LayoutParams(-1, -2));

        pitchBar = new SeekBar(context);
        pitchBar.setMax(150);
        pitchBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                config.presetId = "custom";
                config.pitch = 0.5f + progress / 100f;
                pitchLabel.setText(String.format(Locale.US, I18n.t("音高 %.2fx（自定义）"), config.pitch));
                VoiceChangerService.update(context, config);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        root.addView(pitchBar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout toggles = new LinearLayout(context);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setPadding(0, Tools.dp(context, 8), 0, 0);
        monitorBtn = btn(I18n.t("耳返 关"), v -> {
            config.monitor = !config.monitor;
            updateTexts();
            VoiceChangerService.update(context, config);
        });
        recordBtn = btn(I18n.t("录音"), v -> {
            android.content.Intent i = new android.content.Intent(context, VoiceChangerService.class)
                    .setAction(VoiceChangerService.ACTION_RECORD)
                    .putExtra(VoiceChangerService.EXTRA_SECONDS, 0);
            try { context.startService(i); } catch (Throwable ignored) {}
        });
        toggles.addView(monitorBtn, new LinearLayout.LayoutParams(0, Tools.dp(context, 34), 1));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, Tools.dp(context, 34), 1);
        rlp.leftMargin = Tools.dp(context, 6);
        toggles.addView(recordBtn, rlp);
        root.addView(toggles, new LinearLayout.LayoutParams(-1, -2));

        startBtn = btn(I18n.t("停止变声"), v -> {
            if (VoiceState.running || VoiceState.starting) VoiceChangerService.stop(context);
            else VoiceChangerService.start(context, config);
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, Tools.dp(context, 40));
        slp.topMargin = Tools.dp(context, 10);
        root.addView(startBtn, slp);
    }

    private TextView btn(String text, View.OnClickListener l) {
        TextView t = new TextView(context);
        t.setText(text);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(Tools.textColor(context));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setBackground(Tools.pillButton(context, 34, false));
        t.setOnClickListener(l);
        Tools.addPressAnimation(t);
        return t;
    }

    private void stepPreset(int dir) {
        int n = VoicePreset.ALL.length;
        presetIndex = (presetIndex + dir + n) % n;
        VoicePreset p = VoicePreset.ALL[presetIndex];
        config.presetId = p.id;
        if ("custom".equals(p.id)) config.pitch = 1.0f;
        config.robot = p.robot;
        updateTexts();
        VoiceChangerService.update(context, config);
    }

    private void updateTexts() {
        if (root == null) return;
        VoicePreset p = VoicePreset.byId(config.presetId);
        presetName.setText(I18n.t(p.name));
        pitchBar.setProgress((int) ((config.effectivePitch() - 0.5f) * 100));
        pitchLabel.setText(String.format(Locale.US, I18n.t("音高 %.2fx · %s"), config.effectivePitch(), I18n.t(p.hint)));
        monitorBtn.setText(config.monitor ? I18n.t("耳返 开") : I18n.t("耳返 关"));
        recordBtn.setText(VoiceState.lastRecordPath != null && !VoiceState.lastRecordPath.isEmpty()
                ? I18n.t("录音/试听") : I18n.t("录音"));
        startBtn.setText(VoiceState.running || VoiceState.starting ? I18n.t("停止变声") : I18n.t("开始变声"));
        status.setText(I18n.t(VoiceState.message));
        levelBar.setProgress((int) (VoiceState.level * 100));
        VoiceState.presetId = config.presetId;
        VoiceState.monitor = config.monitor;
        VoiceState.bluetooth = config.bluetooth;
        startBtn.setText(VoiceState.running || VoiceState.starting ? I18n.t("停止变声") : I18n.t("开始变声"));
    }
}
