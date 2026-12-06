package com.roomarchive.server;

import android.Manifest;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/** 实时变声：麦克风输入 → 变调 → 扬声器内放。不能注入其他 App 的麦克风。 */
public class RealtimeVoiceActivity extends BaseActivity {

    private static final int REQ_MIC = 1001;
    private static final int SAMPLE_RATE = 44100;

    private AudioRecord recorder;
    private AudioTrack player;
    private Thread thread;
    private volatile boolean running;
    private volatile float speed = 1.0f;
    private int bufferSize;

    private TextView startBtn;
    private TextView status;
    private TextView pitchLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Tools.applyStatusBar(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 18),
                UiKit.dp(this, 20), UiKit.dp(this, 34));
        scroll.addView(root);

        root.addView(UiKit.header(this, "VOICE LAB", "实时变声",
                "麦克风输入，变调后从扬声器内放。戴耳机避免啸叫；这不是系统麦克风注入。"));

        LinearLayout panel = UiKit.panel(this);
        pitchLabel = new TextView(this);
        pitchLabel.setText("变调 " + String.format(Locale.US, "%.2fx", speed));
        pitchLabel.setTextSize(16);
        pitchLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pitchLabel.setTextColor(Tools.textColor(this));
        panel.addView(pitchLabel);

        SeekBar bar = new SeekBar(this);
        bar.setMax(150);
        bar.setProgress(50);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                speed = 0.5f + v / 100f;
                pitchLabel.setText("变调 " + String.format(Locale.US, "%.2fx", speed));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        panel.addView(bar);

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setGravity(Gravity.CENTER_VERTICAL);
        String[] names = {"原声", "萝莉", "大叔", "机器人"};
        float[] speeds = {1.0f, 1.5f, 0.7f, 1.18f};
        for (int i = 0; i < names.length; i++) {
            final float sp = speeds[i];
            TextView chip = UiKit.chip(this, names[i], Tools.accentColor(this));
            chip.setOnClickListener(v -> {
                speed = sp;
                bar.setProgress((int) ((sp - 0.5f) * 100));
                pitchLabel.setText("变调 " + String.format(Locale.US, "%.2fx", speed));
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = UiKit.dp(this, 6);
            presets.addView(chip, lp);
        }
        panel.addView(presets, topParams(10));
        root.addView(panel, topParams(12));

        LinearLayout run = UiKit.panel(this);
        status = new TextView(this);
        status.setText("点开始，对着手机说话");
        status.setTextSize(12);
        status.setTextColor(Tools.subTextColor(this));
        status.setLineSpacing(UiKit.dp(this, 2), 1f);
        run.addView(status);

        startBtn = UiKit.button(this, "开始实时变声", true, this::toggle);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 48));
        blp.topMargin = UiKit.dp(this, 12);
        run.addView(startBtn, blp);

        TextView note = new TextView(this);
        note.setText("说明：Android 普通应用无法把内放声音写进微信/游戏的麦克风；要系统级虚拟麦克风，必须 root + 音频底层模块。");
        note.setTextSize(10);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(UiKit.dp(this, 2), 1f);
        note.setPadding(0, UiKit.dp(this, 11), 0, 0);
        run.addView(note);
        root.addView(run, topParams(12));

        setContentView(scroll);
    }

    private LinearLayout.LayoutParams topParams(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = UiKit.dp(this, top);
        return lp;
    }

    private void toggle() {
        if (running) {
            stop();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.setText("需要麦克风权限才能实时变声");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        start();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_MIC) {
            if (r != null && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) {
                start();
            } else {
                status.setText("未授权麦克风，无法变声；可在系统设置中开启");
            }
        }
    }

    private void start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.setText("未授权麦克风，无法变声；可在系统设置中开启");
            return;
        }
        try {
            int minIn = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int minOut = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minIn <= 0 || minOut <= 0) throw new IllegalStateException("设备不支持 44.1kHz 单声道");
            bufferSize = Math.max(minIn, minOut) * 2;

            recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
            player = new AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize, AudioTrack.MODE_STREAM);
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED
                    || player.getState() != AudioTrack.STATE_INITIALIZED) {
                throw new IllegalStateException("麦克风或扬声器初始化失败");
            }

            recorder.startRecording();
            player.play();
            running = true;
            startBtn.setText("停止");
            status.setText("实时变声中… 建议戴耳机，避免外放被麦克风再次收进去");
            thread = new Thread(() -> {
                short[] in = new short[Math.max(1, bufferSize / 2)];
                short[] out = new short[in.length * 2 + 2];
                while (running) {
                    int read;
                    try {
                        read = recorder.read(in, 0, in.length);
                    } catch (Throwable t) {
                        break;
                    }
                    if (read <= 0) {
                        try { Thread.sleep(8); } catch (InterruptedException ignored) { break; }
                        continue;
                    }
                    int outLen = Math.max(1, (int) (read / speed));
                    if (outLen > out.length) out = new short[outLen];
                    for (int i = 0; i < outLen; i++) {
                        int idx = Math.min((int) (i * speed), read - 1);
                        out[i] = in[idx];
                    }
                    try {
                        player.write(out, 0, outLen);
                    } catch (Throwable t) {
                        break;
                    }
                }
            }, "ik-realtime-voice");
            thread.start();
        } catch (Throwable e) {
            running = false;
            release();
            startBtn.setText("开始实时变声");
            status.setText("启动失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (player != null) {
            try { player.pause(); } catch (Throwable ignored) {}
            try { player.flush(); } catch (Throwable ignored) {}
        }
        if (t != null) {
            try { t.join(900); } catch (InterruptedException ignored) {}
        }
        release();
        if (startBtn != null) startBtn.setText("开始实时变声");
        if (status != null) status.setText("已停止");
    }

    private void release() {
        try {
            if (recorder != null) {
                try { recorder.stop(); } catch (Throwable ignored) {}
                recorder.release();
            }
        } catch (Throwable ignored) {}
        recorder = null;
        try {
            if (player != null) {
                try { player.stop(); } catch (Throwable ignored) {}
                player.release();
            }
        } catch (Throwable ignored) {}
        player = null;
    }

    @Override
    protected void onDestroy() {
        stop();
        super.onDestroy();
    }
}
