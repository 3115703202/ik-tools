package com.roomarchive.server;

import android.Manifest;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

public class RecorderActivity extends BaseActivity {
    private MediaRecorder mr;
    private boolean recording = false;
    private boolean paused = false;
    private Button recBtn, pauseBtn;
    private TextView status, timerText;
    private ProgressBar wave;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long startAt = 0;
    private long pausedTotal = 0;
    private long pauseAt = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!recording) return;
            long ms = System.currentTimeMillis() - startAt - pausedTotal
                    - (paused ? System.currentTimeMillis() - pauseAt : 0);
            timerText.setText(String.format(Locale.US, "%02d:%02d.%d",
                    ms / 60000, (ms / 1000) % 60, (ms % 1000) / 100));
            if (!paused && mr != null) {
                try {
                    int amp = mr.getMaxAmplitude();          // 0..32767
                    int level = (int) (Math.min(1.0, amp / 20000.0) * 100);
                    wave.setProgress(level);
                } catch (Throwable ignored) {
                }
            }
            ui.postDelayed(this, 100);
        }
    };

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(16));
        root.addView(Tools.pageTitle(this, I18n.t("录音机")));

        timerText = new TextView(this);
        timerText.setText("00:00.0");
        timerText.setTextSize(40);
        timerText.setGravity(Gravity.CENTER);
        timerText.setTextColor(Tools.accentColor(this));
        timerText.setPadding(0, dp(20), 0, dp(8));
        root.addView(timerText);

        wave = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        wave.setMax(100);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(12));
        wp.leftMargin = dp(20);
        wp.rightMargin = dp(20);
        wp.bottomMargin = dp(14);
        root.addView(wave, wp);

        status = new TextView(this);
        status.setText(I18n.t("点击按钮开始录音"));
        status.setTextSize(13);
        status.setGravity(Gravity.CENTER);
        status.setTextColor(Tools.subTextColor(this));
        status.setPadding(0, 0, 0, dp(20));
        root.addView(status);

        recBtn = new Button(this);
        recBtn.setText(I18n.t("开始录音"));
        recBtn.setTextSize(18);
        recBtn.setAllCaps(false);
        recBtn.setOnClickListener(v -> {
            if (recording) stopRec(); else startRec();
        });
        root.addView(recBtn);

        pauseBtn = new Button(this);
        pauseBtn.setText(I18n.t("暂停"));
        pauseBtn.setTextSize(15);
        pauseBtn.setAllCaps(false);
        pauseBtn.setEnabled(false);
        pauseBtn.setOnClickListener(v -> togglePause());
        root.addView(pauseBtn);

        setContentView(root);
    }

    private void startRec() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7001);
            status.setText(I18n.t("等待麦克风授权…"));
            return;
        }
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("录音"));
            dir.mkdirs();
            File f = new File(dir, "rec_" + System.currentTimeMillis() + ".m4a");
            mr = new MediaRecorder();
            mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioChannels(1);
            mr.setAudioSamplingRate(44100);
            mr.setAudioEncodingBitRate(96000);
            mr.setOutputFile(f.getAbsolutePath());
            mr.prepare();
            mr.start();
            recording = true;
            paused = false;
            startAt = System.currentTimeMillis();
            pausedTotal = 0;
            recBtn.setText(I18n.t("停止录音"));
            pauseBtn.setEnabled(true);
            pauseBtn.setText(I18n.t("暂停"));
            status.setText(I18n.t("正在录音 · 保存到 ") + f.getName());
            ui.post(tick);
        } catch (Exception e) {
            if (mr != null) {
                try { mr.reset(); } catch (Exception ignored) {}
                try { mr.release(); } catch (Exception ignored) {}
                mr = null;
            }
            Toast.makeText(this, I18n.t("录音失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void togglePause() {
        if (!recording || mr == null) return;
        try {
            if (!paused) {
                mr.pause();
                paused = true;
                pauseAt = System.currentTimeMillis();
                pauseBtn.setText(I18n.t("继续"));
                status.setText(I18n.t("已暂停 · 点继续接着录"));
                wave.setProgress(0);
            } else {
                mr.resume();
                pausedTotal += System.currentTimeMillis() - pauseAt;
                paused = false;
                pauseBtn.setText(I18n.t("暂停"));
                status.setText(I18n.t("正在录音…"));
            }
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("当前机型不支持暂停：") + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void stopRec() {
        if (mr != null) {
            try {
                if (paused) mr.resume();
                mr.stop();
            } catch (Exception ignored) {
            }
            try { mr.release(); } catch (Exception ignored) {}
        }
        mr = null;
        recording = false;
        paused = false;
        recBtn.setText(I18n.t("开始录音"));
        pauseBtn.setEnabled(false);
        pauseBtn.setText(I18n.t("暂停"));
        wave.setProgress(0);
        status.setText(I18n.t("录音已保存到「我的文件/录音」"));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 7001) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startRec();
            else {
                status.setText(I18n.t("未授权麦克风，无法录音"));
                Toast.makeText(this, I18n.t("请在系统设置里允许麦克风权限"), Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
        if (recording && !paused && mr != null) {
            try {
                mr.pause();
                paused = true;
                pauseAt = System.currentTimeMillis();
                pauseBtn.setText(I18n.t("继续"));
                status.setText(I18n.t("切到后台已自动暂停"));
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (recording) ui.post(tick);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (recording) stopRec();
        super.onDestroy();
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
