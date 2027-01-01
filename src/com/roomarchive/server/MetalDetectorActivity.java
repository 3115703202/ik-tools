package com.roomarchive.server;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 金属探测：三轴磁力计 + 基线偏差，声/震动/曲线反馈。 */
public class MetalDetectorActivity extends BaseActivity implements SensorEventListener {
    private SensorManager sm;
    private Sensor mag;
    private TextView valueText, deltaText, statePill, bText, b0Text, xyzText, peakText, sensText, statusPill, peakBox;
    private CheckBox pctBox;
    private GaugeView gauge;
    private TrendView trend;
    private TextView runBtn;
    private SeekBar sensBar;
    private CheckBox soundBox, vibrateBox, trackBox;

    private ToneGenerator tone;
    private Vibrator vibrator;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private float baseline = 0f, smooth = 0f, peak = 0f;
    private boolean calibrated = false;
    private boolean running = true;
    private int stable = 0, hits = 0;
    private long lastBeep = 0, lastHit = 0, lastUi = 0;
    private boolean highPrev = false;
    private float x, y, z;
    private int threshold = 10;
    // 相对阈值：不同机型基线差很多，按 |Δ|/B₀ 百分比判断更通用
    private boolean pctMode = false;
    private int pctThreshold = 3;
    private final float[] med = new float[3];
    private int medN = 0;
    private boolean rearm = true;
    private float lastDelta = 0f;
    private float spikeHold = 0f;
    // v5.0.59：静止判定 / 曲线降频 / CSV / 深色 / 横屏
    private Sensor accel;
    private boolean stillOk = true;
    private float accLP = 9.8f;
    private TextView stillPill;
    private long lastTrend = 0, startedAt = 0;
    private final ArrayList<String> samples = new ArrayList<>();
    private boolean dark;
    private int cBg, cCard, cInk, cSub, cChip, cChipText, cLine;
    private static boolean DARK = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Tools.applyStatusBar(this);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        dark = getSharedPreferences("ik_metal", MODE_PRIVATE).getBoolean("dark", false);
        DARK = dark;
        if (dark) {
            cBg = 0xFF0B0F14; cCard = 0xFF151C24; cInk = 0xFFE8EEF5; cSub = 0xFF98A6B6;
            cChip = 0xFF1C242E; cChipText = 0xFFE8EEF5; cLine = 0xFF2A3441;
        } else {
            cBg = 0xFFF5F5F8; cCard = 0xFFFFFFFF; cInk = 0xFF111114; cSub = 0xFF5E5E68;
            cChip = 0xFFF5F6F8; cChipText = 0xFF1E1E24; cLine = 0xFFE5E6EA;
        }
        setContentView(build());
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        loadPrefs();

        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sm != null) {
            mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        startedAt = System.currentTimeMillis();
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        try { tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 65); } catch (Throwable ignored) {}
        if (mag == null) {
            statusPill.setText(I18n.t("磁力计不可用"));
            statusPill.setTextColor(0xFFB45309);
            statusPill.setBackground(round(0xFFFFF3E0, 999));
            valueText.setText("—");
            runBtn.setEnabled(false);
        }
    }

    private View build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(cBg);
        final boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), 0, dp(18), dp(28));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        UiKit.skirtBars(this, scroll, dp(16), 0);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(cInk);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(I18n.t("金属探测仪"));
        title.setTextSize(27);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(cInk);
        ht.addView(title);
        TextView sub = new TextView(this);
        sub.setText(I18n.t("磁力计法 · 地磁畸变检测"));
        sub.setTextSize(12);
        sub.setTextColor(cSub);
        sub.setPadding(0, dp(3), 0, 0);
        ht.addView(sub);
        LinearLayout.LayoutParams htl = new LinearLayout.LayoutParams(0, -2, 1);
        htl.leftMargin = dp(4);
        head.addView(ht, htl);
        statusPill = new TextView(this);
        statusPill.setText(I18n.t("磁力计在线"));
        statusPill.setTextSize(12);
        statusPill.setTextColor(0xFF0E9F6E);
        statusPill.setBackground(round(0xFFE7F6EF, 999));
        statusPill.setPadding(dp(12), dp(7), dp(12), dp(7));
        head.addView(statusPill);
        root.addView(head);

        LinearLayout purpose = card();
        root.addView(purpose, lpTop(dp(14)));
        TextView ph = new TextView(this);
        ph.setText(I18n.t("用途 · 适用边界"));
        ph.setTextSize(18);
        ph.setTypeface(Typeface.DEFAULT_BOLD);
        ph.setTextColor(cInk);
        purpose.addView(ph);
        TextView pb = new TextView(this);
        pb.setText(I18n.t("在墙面、地面、木板里找钢筋、铁钉、螺丝、剪刀、铁皮等铁磁金属；金、银、铜、铝等非铁磁金属几乎不改变静态地磁，测不到，不能替代专业探金/探宝设备。"));
        pb.setTextSize(13);
        pb.setTextColor(cSub);
        pb.setLineSpacing(dp(3), 1f);
        pb.setPadding(0, dp(8), 0, 0);
        purpose.addView(pb);

        LinearLayout main = card();
        root.addView(main, lpTop(dp(10)));

        FrameLayout gaugeBox = new FrameLayout(this);
        gauge = new GaugeView(this);
        gaugeBox.addView(gauge, new FrameLayout.LayoutParams(-1, dp(land ? 186 : 286)));
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        cl.topMargin = dp(12);
        gaugeBox.addView(center, cl);
        valueText = new TextView(this);
        valueText.setText("0.0");
        valueText.setTextSize(48);
        Tools.tabular(valueText);
        valueText.setTypeface(Typeface.DEFAULT_BOLD);
        valueText.setTextColor(cInk);
        valueText.setGravity(Gravity.CENTER);
        center.addView(valueText);
        deltaText = new TextView(this);
        deltaText.setText(I18n.t("Δ 磁场偏差  (μT)"));
        deltaText.setTextSize(12);
        deltaText.setTextColor(cSub);
        deltaText.setGravity(Gravity.CENTER);
        center.addView(deltaText);
        statePill = new TextView(this);
        statePill.setText(I18n.t("未发现金属"));
        statePill.setTextSize(13);
        statePill.setTextColor(cInk);
        statePill.setGravity(Gravity.CENTER);
        statePill.setBackground(round(dark ? 0xFF1E2833 : 0xFFF0F1F4, 999));
        statePill.setPadding(dp(14), dp(6), dp(14), dp(6));
        LinearLayout.LayoutParams spl = new LinearLayout.LayoutParams(-2, -2);
        spl.topMargin = dp(10);
        center.addView(statePill, spl);
        main.addView(gaugeBox);

        GridLayout stats = new GridLayout(this);
        stats.setColumnCount(land ? 4 : 2);
        bText = stat(stats, 0, I18n.t("当前磁场 B"), "—");
        b0Text = stat(stats, 1, I18n.t("基线 B₀"), "—");
        xyzText = stat(stats, 2, I18n.t("三轴 X / Y / Z"), "—");
        peakBox = stat(stats, 3, I18n.t("峰值 Δ · 命中次数"), "0.0 · 0");
        peakText = peakBox;
        main.addView(stats);

        trend = new TrendView(this);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, dp(104));
        tl.topMargin = dp(14);
        tl.height = dp(land ? 72 : 104);
        main.addView(trend, tl);

        LinearLayout ctrl = card();
        root.addView(ctrl, lpTop(dp(14)));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        runBtn = button(I18n.t("停止探测"), 0xFFEF4444, Color.WHITE);
        runBtn.setOnClickListener(v -> setRunning(!running));
        TextView cal = button(I18n.t("校准归零"), 0xFFF1F2F5, 0xFF2A2A31);
        cal.setOnClickListener(v -> calibrate());
        LinearLayout.LayoutParams bl1 = new LinearLayout.LayoutParams(0, dp(50), 1);
        bl1.rightMargin = dp(7);
        btns.addView(runBtn, bl1);
        LinearLayout.LayoutParams bl2 = new LinearLayout.LayoutParams(0, dp(50), 1);
        bl2.leftMargin = dp(7);
        btns.addView(cal, bl2);
        ctrl.addView(btns);

        LinearLayout sensHead = new LinearLayout(this);
        sensHead.setGravity(Gravity.CENTER_VERTICAL);
        sensHead.setPadding(0, dp(16), 0, dp(2));
        TextView sl = new TextView(this);
        sl.setText(I18n.t("灵敏度阈值（Δ 超过它就报警）"));
        sl.setTextSize(13);
        sl.setTextColor(0xFF2A2A31);
        sensHead.addView(sl, new LinearLayout.LayoutParams(0, -2, 1));
        sensText = new TextView(this);
        sensText.setText("10 μT");
        sensText.setTextSize(14);
        sensText.setTypeface(Typeface.DEFAULT_BOLD);
        sensText.setTextColor(0xFF1688D8);
        sensHead.addView(sensText);
        ctrl.addView(sensHead);

        sensBar = new SeekBar(this);
        sensBar.setMax(55);
        sensBar.setProgress(5);
        sensBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (pctMode) {
                    pctThreshold = Math.max(1, (5 + p) / 5);
                    updateThresholdLabel();
                } else {
                    threshold = 5 + p;
                    sensText.setText(threshold + " μT");
                    trend.setThreshold(threshold);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { savePrefs(); }
        });
        ctrl.addView(sensBar);

        LinearLayout chips = new LinearLayout(this);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(0, dp(2), 0, dp(8));
        chips.addView(chip(I18n.t("高灵敏 5"), 5), chipLp());
        chips.addView(chip(I18n.t("标准 10"), 10), chipLp());
        chips.addView(chip(I18n.t("抗干扰 25"), 25), chipLp());
        ctrl.addView(chips);

        LinearLayout checks = new LinearLayout(this);
        checks.setGravity(Gravity.CENTER_VERTICAL);
        soundBox = check(I18n.t("嘀声"));
        vibrateBox = check(I18n.t("震动"));
        trackBox = check(I18n.t("基线自动跟踪"));
        trackBox.setChecked(true);
        checks.addView(soundBox);
        checks.addView(vibrateBox);
        checks.addView(trackBox);
        ctrl.addView(checks);

        stillPill = new TextView(this);
        stillPill.setText(I18n.t("静止检测 · 待采样"));
        stillPill.setTextSize(12);
        stillPill.setTextColor(cSub);
        stillPill.setPadding(0, dp(4), 0, dp(2));
        ctrl.addView(stillPill);

        LinearLayout more = new LinearLayout(this);
        more.setGravity(Gravity.CENTER_VERTICAL);
        pctBox = check(I18n.t("相对阈值（%）"));
        pctBox.setOnCheckedChangeListener((v, ok) -> {
            pctMode = ok;
            updateThresholdLabel();
            savePrefs();
        });
        more.addView(pctBox);
        TextView resetPeak = new TextView(this);
        resetPeak.setText(I18n.t("重置峰值"));
        resetPeak.setTextSize(12);
        resetPeak.setTextColor(0xFF1688D8);
        resetPeak.setGravity(Gravity.CENTER);
        resetPeak.setPadding(dp(12), dp(8), dp(12), dp(8));
        resetPeak.setBackground(round(0xFFEAF4FD, 10));
        resetPeak.setOnClickListener(v -> {
            peak = 0;
            hits = 0;
            rearm = true;
            peakText.setText("0.0 · 0");
            Toast.makeText(this, I18n.t("峰值与次数已清零"), Toast.LENGTH_SHORT).show();
        });
        more.addView(resetPeak, new LinearLayout.LayoutParams(-2, -2));
        TextView csv = new TextView(this);
        csv.setText(I18n.t("导出 CSV"));
        csv.setTextSize(12);
        csv.setTextColor(0xFF1688D8);
        csv.setGravity(Gravity.CENTER);
        csv.setPadding(dp(12), dp(8), dp(12), dp(8));
        csv.setBackground(round(dark ? 0xFF16222E : 0xFFEAF4FD, 10));
        csv.setOnClickListener(v -> exportCsv());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = dp(6);
        more.addView(csv, clp);
        CheckBox darkBox = check(I18n.t("深色主题"));
        darkBox.setChecked(dark);
        darkBox.setOnCheckedChangeListener((v, ok) -> {
            getSharedPreferences("ik_metal", MODE_PRIVATE).edit().putBoolean("dark", ok).apply();
            recreate();
        });
        more.addView(darkBox);
        ctrl.addView(more);

        LinearLayout info = card();
        root.addView(info, lpTop(dp(14)));
        TextView ih = new TextView(this);
        ih.setText(I18n.t("怎么用 · 原理"));
        ih.setTextSize(19);
        ih.setTypeface(Typeface.DEFAULT_BOLD);
        ih.setTextColor(cInk);
        info.addView(ih);
        TextView body = new TextView(this);
        body.setText(I18n.t("手机三轴磁力计测的是环境磁场（含地磁，通常 25–65 μT）。铁磁金属靠近时会扭曲地磁场，总强度随之变化：\n\n")
                + "B = √(x² + y² + z²)      Δ = |B − B₀|\n\n"
                + I18n.t("B₀ 是校准后的基线磁场；Δ 超过阈值即判定「检测到金属」，同时触发嘀声、震动与进度条。\n\n")
                + I18n.t("· 校准：进入页面会自动校准约 2 秒；换了位置或基线被拉偏时，点「校准归零」重新校准。\n")
                + I18n.t("· 扫查：手机贴着被查物体表面，沿表面缓慢平移（约 5 cm/s），Δ 一旦跳升并伴随嘀声就是命中点。\n")
                + I18n.t("· 灵敏：铁 / 钢 / 镍等铁磁金属最灵敏（硬币、螺丝、剪刀、钢筋都能测到）；金、银、铜、铝等非铁磁金属几乎不改变静态地磁，本方法对其不灵敏。"));
        body.setTextSize(13);
        body.setTextColor(cSub);
        body.setLineSpacing(dp(4), 1f);
        body.setPadding(0, dp(10), 0, 0);
        info.addView(body);
        return scroll;
    }

    private LinearLayout.LayoutParams lpTop(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = top;
        return lp;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(round(cCard, 24));
        c.setElevation(dp(1));
        return c;
    }

    private TextView stat(GridLayout grid, int idx, String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        box.setBackground(round(cChip, 14));
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11);
        l.setTextColor(cSub);
        box.addView(l);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(16);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(cChipText);
        v.setPadding(0, dp(3), 0, 0);
        box.addView(v);
        GridLayout.LayoutParams gp = new GridLayout.LayoutParams();
        gp.width = 0; gp.height = dp(64);
        gp.columnSpec = GridLayout.spec(idx % 2, 1f);
        gp.rowSpec = GridLayout.spec(idx / 2);
        gp.setMargins(dp(3), dp(3), dp(3), dp(3));
        grid.addView(box, gp);
        return v;
    }

    private TextView button(String text, int bg, int fg) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(16);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(fg);
        v.setGravity(Gravity.CENTER);
        v.setBackground(round(bg, 14));
        return v;
    }

    private TextView chip(String text, int val) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(12);
        v.setTextColor(cSub);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(10), dp(8), dp(10), dp(8));
        v.setBackground(round(cChip, 10, cLine, 1));
        v.setOnClickListener(x -> {
            sensBar.setProgress(val - 5);
            threshold = val;
            sensText.setText(val + " μT");
            trend.setThreshold(val);
        });
        return v;
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.rightMargin = dp(6);
        return lp;
    }

    private CheckBox check(String text) {
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setTextSize(12);
        c.setTextColor(cSub);
        c.setPadding(0, 0, dp(8), 0);
        return c;
    }

    private void loadPrefs() {
        android.content.SharedPreferences sp = getSharedPreferences("ik_metal", MODE_PRIVATE);
        threshold = sp.getInt("th", 10);
        pctMode = sp.getBoolean("pct", false);
        pctThreshold = sp.getInt("pctv", 3);
        if (sensBar != null) sensBar.setProgress(Math.max(0, threshold - 5));
        if (sensText != null) sensText.setText(threshold + " μT");
        if (trend != null) trend.setThreshold(threshold);
        if (pctBox != null) pctBox.setChecked(pctMode);
        if (soundBox != null) soundBox.setChecked(sp.getBoolean("sound", true));
        if (vibrateBox != null) vibrateBox.setChecked(sp.getBoolean("vib", true));
        if (trackBox != null) trackBox.setChecked(sp.getBoolean("track", true));
        updateThresholdLabel();
    }

    private void savePrefs() {
        getSharedPreferences("ik_metal", MODE_PRIVATE).edit()
                .putInt("th", threshold)
                .putBoolean("pct", pctMode)
                .putInt("pctv", pctThreshold)
                .putBoolean("sound", soundBox != null && soundBox.isChecked())
                .putBoolean("vib", vibrateBox != null && vibrateBox.isChecked())
                .putBoolean("track", trackBox == null || trackBox.isChecked())
                .apply();
    }

    /** 当前生效阈值（μT） */
    private float effThreshold() {
        return pctMode ? Math.max(1.5f, baseline * pctThreshold / 100f) : threshold;
    }

    private void calibrate() {
        baseline = smooth;
        calibrated = true;
        peak = 0; hits = 0;
        trend.clear();
        b0Text.setText(String.format(Locale.US, "%.1f μT", baseline));
        peakText.setText("0.0 · 0");
        Toast.makeText(this, I18n.t("已把当前场强设为基线"), Toast.LENGTH_SHORT).show();
    }

    private void updateThresholdLabel() {
        if (sensText == null) return;
        if (pctMode) {
            sensText.setText("Δ " + pctThreshold + I18n.t("% · 约 ")
                    + String.format(Locale.US, "%.1f", effThreshold()) + " μT");
        } else {
            sensText.setText(threshold + " μT");
        }
    }

    private void setRunning(boolean on) {
        running = on;
        runBtn.setText(on ? I18n.t("停止探测") : I18n.t("开始探测"));
        runBtn.setBackground(round(on ? 0xFFEF4444 : 0xFF1688D8, 14));
        if (on) {
            if (sm != null && mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
            if (sm != null && accel != null) sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME);
            statusPill.setText(I18n.t("磁力计在线"));
        } else {
            if (sm != null) sm.unregisterListener(this);
            valueText.setText("0.0");
            statePill.setText(I18n.t("已暂停"));
            gauge.setRatio(0);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (running && sm != null && mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
        if (running && sm != null && accel != null) sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override protected void onPause() {
        super.onPause();
        if (sm != null) sm.unregisterListener(this);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (tone != null) tone.release();
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (!running) return;
        if (e.sensor != null && e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float ax = e.values[0], ay = e.values[1], az = e.values[2];
            float am = (float) Math.sqrt(ax * ax + ay * ay + az * az);
            accLP = accLP * 0.9f + am * 0.1f;
            float dev = Math.abs(am - accLP);
            // 手抖 / 走路时加速度方差大，读数会被拉扯，不参与命中判定
            stillOk = dev < 1.1f;
            final boolean ok = stillOk;
            long now2 = System.currentTimeMillis();
            if (stillPill != null && now2 - lastUi > 150) {
                ui.post(() -> {
                    stillPill.setText(ok ? I18n.t("静止检测 · 已稳定") : I18n.t("静止检测 · 移动中，读数不稳"));
                    stillPill.setTextColor(ok ? 0xFF0E9F6E : 0xFFB45309);
                });
            }
            return;
        }
        x = e.values[0]; y = e.values[1]; z = e.values[2];
        float raw = (float) Math.sqrt(x * x + y * y + z * z);
        // 3 点中值：滤掉喇叭/电机造成的一帧尖峰，又不像均值那样糊掉真实跳变
        med[medN % 3] = raw;
        medN++;
        float m = raw;
        if (medN >= 3) {
            float a = med[0], b = med[1], c = med[2];
            m = Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
        }
        smooth = smooth == 0f ? m : smooth * 0.86f + m * 0.14f;
        if (!calibrated) {
            stable++;
            baseline = smooth;
            if (stable > 40) calibrated = true;
        }
        float delta = smooth - baseline;
        float eff = effThreshold();
        if (trackBox != null && trackBox.isChecked() && Math.abs(delta) < eff * 0.3f) {
            baseline = baseline * 0.99f + smooth * 0.01f;
        }
        float abs = Math.abs(delta);
        // 单帧超大跳变先压 120ms，避免靠近铁门/音箱时误报
        if (abs > eff * 4f && lastDelta < eff) {
            spikeHold = System.currentTimeMillis();
        }
        lastDelta = abs;
        if (System.currentTimeMillis() - spikeHold < 120) abs = 0;
        if (abs > peak && stillOk) peak = abs;
        long now = System.currentTimeMillis();
        // 只在“从阈值下穿到阈值上”时计数，持续超阈值不再重复加
        if (abs > eff && stillOk) {
            if (rearm) {
                hits++;
                rearm = false;
                lastHit = now;
            }
        } else if (abs < eff * 0.7f) {
            rearm = true;
        }

        final float v = smooth, d = abs, effV = eff;
        if (now - lastUi > 70) {
            lastUi = now;
            ui.post(() -> {
                if (samples.size() < 20000) {
                    samples.add(String.format(Locale.US, "%d,%.2f,%.2f,%d",
                            (now - startedAt) / 1000, v, d, d > effV ? 1 : 0));
                }
                valueText.setText(String.format(Locale.US, "%.1f", d));
                deltaText.setText(I18n.t("Δ 磁场偏差  (μT)"));
                bText.setText(String.format(Locale.US, "%.1f μT", v));
                b0Text.setText(String.format(Locale.US, "%.1f μT", baseline));
                xyzText.setText(String.format(Locale.US, "%.1f / %.1f / %.1f", x, y, z));
                peakText.setText(String.format(Locale.US, "%.1f · %d", peak, hits));
                gauge.setRatio(Math.min(1f, d / Math.max(60f, effV * 2.5f)));
                if (now - lastTrend > 140) { lastTrend = now; trend.add(d); }
                trend.setThreshold((int) Math.max(1, effV));
                boolean hit = d > effV && stillOk;
                statePill.setText(hit ? I18n.t("检测到金属") : I18n.t("未发现金属"));
                statePill.setTextColor(hit ? 0xFFB91C1C : 0xFF2A2A31);
                statePill.setBackground(round(hit ? 0xFFFEE2E2 : 0xFFF0F1F4, 999));
            });
        }
        beep(d, effV);
    }

    private void exportCsv() {
        if (samples.isEmpty()) { Toast.makeText(this, I18n.t("还没有采样数据"), Toast.LENGTH_SHORT).show(); return; }
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("金属探测"));
            dir.mkdirs();
            String name = "金属扫描_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".csv";
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            StringBuilder sb = new StringBuilder("time_s,B_uT,delta_uT,hit\n");
            for (int i = 0; i < samples.size(); i++) sb.append(samples.get(i)).append('\n');
            fos.write(sb.toString().getBytes("UTF-8"));
            fos.close();
            Toast.makeText(this, I18n.t("已导出 ") + samples.size() + I18n.t(" 行\n") + f.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("导出失败：") + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void beep(float d, float eff) {
        long now = System.currentTimeMillis();
        boolean high = d > eff;
        if (high && !highPrev && vibrateBox != null && vibrateBox.isChecked() && vibrator != null) {
            int ms = (int) (30 + 45 * Math.min(1f, d / Math.max(1f, eff * 2f)));
            try { vibrator.vibrate(ms); } catch (Throwable ignored) {}
        }
        highPrev = high;
        if (!high || soundBox == null || !soundBox.isChecked()) return;
        long gap = (long) Math.max(90, 620 - Math.min(1f, d / Math.max(1f, eff * 1.6f)) * 520);
        if (now - lastBeep < gap) return;
        lastBeep = now;
        try { if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 70); } catch (Throwable ignored) {}
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private GradientDrawable round(int fill, int radius) { return round(fill, radius, 0, 0); }

    private GradientDrawable round(int fill, int radius, int stroke, int sw) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (sw > 0) g.setStroke(dp(sw), stroke);
        return g;
    }

    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    static class GaugeView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float ratio = 0f;

        GaugeView(Context c) { super(c); }

        void setRatio(float r) { ratio = Math.max(0, Math.min(1, r)); invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float rad = Math.min(w, h) / 2f - dp(26);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(22));
            ring.setColor(DARK ? 0xFF202A35 : 0xFFEEF0F4);
            canvas.drawCircle(cx, cy, rad, ring);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(dp(22));
            arc.setColor(0xFF1E88E5);
            RectF oval = new RectF(cx - rad, cy - rad, cx + rad, cy + rad);
            canvas.drawArc(oval, -90, ratio * 360, false, arc);
            float ang = (float) Math.toRadians(-90 + ratio * 360);
            dot.setStyle(Paint.Style.FILL);
            dot.setColor(0xFF1E88E5);
            canvas.drawCircle(cx + (float) Math.cos(ang) * rad, cy + (float) Math.sin(ang) * rad, dp(7), dot);
        }

        int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    }

    static class TrendView extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint warn = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ArrayList<Float> data = new ArrayList<>();
        private int threshold = 10;

        TrendView(Context c) { super(c); }

        void add(float v) {
            data.add(v);
            while (data.size() > 70) data.remove(0);
            invalidate();
        }

        void clear() { data.clear(); invalidate(); }

        void setThreshold(int t) { threshold = t; invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            grid.setStyle(Paint.Style.STROKE);
            grid.setStrokeWidth(dp(1));
            grid.setColor(DARK ? 0xFF202A35 : 0xFFEDEEF2);
            for (int i = 0; i <= 3; i++) {
                float y = h * i / 3f;
                canvas.drawLine(0, y, w, y, grid);
            }
            warn.setStyle(Paint.Style.STROKE);
            warn.setStrokeWidth(dp(1));
            warn.setColor(0xFFE57373);
            warn.setPathEffect(new DashPathEffect(new float[]{dp(7), dp(5)}, 0));
            float ty = h - Math.min(1f, threshold / 60f) * h * 0.86f - h * 0.06f;
            canvas.drawLine(0, ty, w, ty, warn);
            if (data.isEmpty()) return;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(2));
            line.setColor(0xFF1E88E5);
            Path p = new Path();
            for (int i = 0; i < data.size(); i++) {
                float x = data.size() == 1 ? w : w * i / (data.size() - 1f);
                float y = h - Math.min(1f, data.get(i) / 60f) * h * 0.86f - h * 0.06f;
                if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
            }
            canvas.drawPath(p, line);
        }

        int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    }
}
