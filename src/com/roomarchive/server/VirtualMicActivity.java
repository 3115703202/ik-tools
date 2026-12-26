package com.roomarchive.server;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.audiofx.Visualizer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 虚拟麦克风（音频工作站）。
 *
 * 能做的：本机内放 / 循环 / 音量增益 / 降噪 / 路由 / 波形 / 前台保流 / APP 绑定触发 /
 *        TTS 合成 / 录音库管理 / 任意音频标准化转码后替换最近一条录音。
 * 做不到的：把声音伪装成系统麦克风喂给微信、游戏 —— 需要 root 或系统签名音频 HAL，
 *          这里如实标注，不糊弄。
 * 多一项诚实：可视化要 RECORD_AUDIO（系统限制，Visualizer 也走录音权限），没授权就走呼吸动画。
 */
public class VirtualMicActivity extends BaseActivity {

    private static final int REQ_AUDIO = 0x71;
    private static final int REQ_RECORD = 0x72;
    private static final int REQ_TTS = 0x73;
    private static final int REQ_TTS_DATA = 0x74;
    private static final int REQ_MIC_PERM = 0x75;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private LinearLayout historyRow;
    private TextView sourceName, sourceMeta, status, playBtn, loopBtn, fgsChip, bindChip, noiseChip, routeChip;
    private LinearLayout capVisualRow;
    private TextView capVisual;
    private WaveView wave;
    private SeekBar volBar, gainBar, rateBar;
    private EditText bindInput, ttsInput;
    private TextView ttsState;

    private Uri selectedUri;
    private File selectedFile;
    private String selectedName = "";
    private boolean looping, noiseCut;
    private int route = AudioEngine.ROUTE_FOLLOW;
    private int targetChannels = 0;
    private float volume = 1f;
    private int gainMb;
    private boolean fgsOn;
    private boolean bindOn;

    private Visualizer visualizer;
    private boolean visDirty;
    private float[] levels = new float[28];
    private TextToSpeech tts;
    private boolean ttsReady;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("虚拟麦克风"));
        Tools.applyStatusBar(this);
        sp = MicKeepService.Prefs.get(this);
        loadPrefs();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 18), UiKit.dp(this, 20), UiKit.dp(this, 40));
        scroll.addView(root);

        root.addView(UiKit.header(this, "AUDIO LAB", I18n.t("虚拟麦克风"),
                I18n.t("本机内放 + 任意音频标准化 → 替换录音。波形、增益、路由、保流、绑定触发都在这一页。")));

        root.addView(capsPanel(), block(12));
        root.addView(sourcePanel(), block(12));
        root.addView(playerPanel(), block(12));
        root.addView(ttsPanel(), block(12));
        root.addView(replacePanel(), block(12));
        root.addView(bindPanel(), block(12));
        root.addView(footPanel(), block(12));

        setContentView(scroll);
        refreshList();
        updateSourceText();
        initTts();
        AudioEngine.setListener((playing, msg) -> main.post(() -> {
            if (playBtn != null) playBtn.setText(playing ? I18n.t("停止内放") : I18n.t("试听"));
            if (status != null && msg != null) status.setText(msg);
            if (wave != null) wave.setActive(playing);
            syncVisualizer(playing);
            if (playing && fgsOn) MicKeepService.start(this);
        }));
        requestMicPermissionIfNeeded();
    }

    /* ---------------- 面板 ---------------- */

    private LinearLayout capsPanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("能力")));
        p.addView(UiKit.statRow(this, I18n.t("本机内放 / 循环 / 增益"), I18n.t("可用"), 0xFF5EF2B2));
        p.addView(UiKit.statRow(this, I18n.t("任意音频 → 标准 M4A 替换"), I18n.t("可用"), 0xFF5EF2B2));
        p.addView(UiKit.statRow(this, I18n.t("前台保流 / APP 绑定触发"), I18n.t("可用"), 0xFF5EF2B2));
        capVisualRow = UiKit.statRow(this, I18n.t("实时波形"), I18n.t("检查中"), 0xFFFFC46B);
        capVisual = (TextView) capVisualRow.getChildAt(1);
        p.addView(capVisualRow);
        p.addView(UiKit.statRow(this, I18n.t("微信 / 游戏麦克风注入"), I18n.t("需 root"), 0xFFFFC46B));
        return p;
    }

    private LinearLayout sourcePanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("当前音源")));

        sourceName = new TextView(this);
        sourceName.setText(I18n.t("还没有选择音频"));
        sourceName.setTextSize(15);
        sourceName.setTypeface(Typeface.DEFAULT_BOLD);
        sourceName.setTextColor(Tools.textColor(this));
        p.addView(sourceName);

        sourceMeta = new TextView(this);
        sourceMeta.setText(I18n.t("可以从录音库选、录制，或直接导入系统文件"));
        sourceMeta.setTextSize(11);
        sourceMeta.setTextColor(Tools.subTextColor(this));
        sourceMeta.setPadding(0, UiKit.dp(this, 5), 0, UiKit.dp(this, 12));
        p.addView(sourceMeta);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(btn(I18n.t("选择音频"), false, this::pickAudio), weight(1, 0));
        row1.addView(btn(I18n.t("录制"), false, () -> startActivityForResult(new Intent(this, RecorderActivity.class), REQ_RECORD)), weight(1, 8));
        row1.addView(btn(I18n.t("裁剪"), false, () -> startActivity(new Intent(this, AudioTrimActivity.class))), weight(1, 8));
        p.addView(row1, block(2));

        TextView hisTitle = new TextView(this);
        hisTitle.setText(I18n.t("最近用过的音源"));
        hisTitle.setTextSize(11);
        hisTitle.setTextColor(Tools.subTextColor(this));
        hisTitle.setPadding(0, UiKit.dp(this, 13), 0, 0);
        p.addView(hisTitle);

        historyRow = new LinearLayout(this);
        historyRow.setOrientation(LinearLayout.HORIZONTAL);
        historyRow.setPadding(0, UiKit.dp(this, 8), 0, 0);
        p.addView(historyRow);
        return p;
    }

    private LinearLayout playerPanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("试听与调音")));

        wave = new WaveView(this);
        wave.setDark(Tools.isDark(this));
        wave.setActive(false);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 64));
        wp.topMargin = UiKit.dp(this, 10);
        p.addView(wave, wp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, UiKit.dp(this, 10), 0, 0);
        playBtn = btn(I18n.t("试听"), true, this::togglePlay);
        loopBtn = btn(looping ? I18n.t("循环：开") : I18n.t("循环：关"), false, this::toggleLoop);
        row.addView(playBtn, weight(1, 0));
        row.addView(loopBtn, weight(1, 8));
        p.addView(row);

        p.addView(label(I18n.t("音量 ") + Math.round(volume * 100) + "%"));
        volBar = slider((int) Math.round((volume - 1f) / 1f * 100f), 0, 100);
        volBar.setOnSeekBarChangeListener(new Simple() {
            @Override
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                volume = 1f + v / 100f;      // 100% ~ 200%
                AudioEngine.setVolume(volume);
                updateSliderLabel(volBar, I18n.t("音量 ") + Math.round(volume * 100) + "%");
            }
        });
        p.addView(volBar);

        p.addView(label(I18n.t("响度增强 ") + gainMb / 10 + " dB"));
        gainBar = slider(gainMb / 20, 0, 100);
        gainBar.setOnSeekBarChangeListener(new Simple() {
            @Override
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                gainMb = v * 20;
                AudioEngine.setGain(gainMb);
                updateSliderLabel(gainBar, I18n.t("响度增强 ") + gainMb / 10 + " dB");
            }
        });
        p.addView(gainBar);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, UiKit.dp(this, 12), 0, 0);
        noiseChip = btn(noiseCut ? I18n.t("降噪：开") : I18n.t("降噪：关"), false, this::toggleNoise);
        routeChip = btn(routeText(), false, this::cycleRoute);
        row2.addView(noiseChip, weight(1, 0));
        row2.addView(routeChip, weight(1, 8));
        p.addView(row2);

        // 音效预设：变调 + 变速组合，播放中实时生效
        p.addView(label(I18n.t("音效预设")));
        LinearLayout fxRow = new LinearLayout(this);
        fxRow.setOrientation(LinearLayout.HORIZONTAL);
        fxRow.setPadding(0, UiKit.dp(this, 4), 0, 0);
        fxRow.addView(btn(I18n.t("原声"), false, () -> applyFx(1f, 1f, I18n.t("原声"))), weight(1, 0));
        fxRow.addView(btn(I18n.t("低沉"), false, () -> applyFx(0.85f, 0.92f, I18n.t("低沉"))), weight(1, 4));
        fxRow.addView(btn(I18n.t("尖细"), false, () -> applyFx(1.3f, 1.05f, I18n.t("尖细"))), weight(1, 4));
        fxRow.addView(btn(I18n.t("慢放"), false, () -> applyFx(1f, 0.75f, I18n.t("慢放"))), weight(1, 4));
        p.addView(fxRow);

        TextView bufferTip = new TextView(this);
        bufferTip.setText(I18n.t("缓冲策略：短音频直接起播（低延迟），超过 30 秒的会自动全局缓冲一次再放，避免开头卡顿。"));
        bufferTip.setTextSize(10);
        bufferTip.setTextColor(Tools.subTextColor(this));
        bufferTip.setLineSpacing(UiKit.dp(this, 2), 1f);
        bufferTip.setPadding(0, UiKit.dp(this, 10), 0, 0);
        p.addView(bufferTip);

        status = new TextView(this);
        status.setText(I18n.t("等待选择音频"));
        status.setTextSize(11);
        status.setTextColor(Tools.subTextColor(this));
        status.setPadding(0, UiKit.dp(this, 10), 0, 0);
        status.setLineSpacing(UiKit.dp(this, 2), 1f);
        p.addView(status);
        return p;
    }

    private LinearLayout ttsPanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("文字合成语音")));
        TextView tip = new TextView(this);
        tip.setText(I18n.t("输入文字 → 直接试听，或存成音源再走标准化转码。语速 0.5x ~ 2x。"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 8));
        p.addView(tip);

        ttsInput = new EditText(this);
        ttsInput.setHint(I18n.t("例如：这条是 IK 录的测试音频"));
        ttsInput.setTextSize(13);
        ttsInput.setTextColor(Tools.textColor(this));
        ttsInput.setHintTextColor(Tools.subTextColor(this));
        ttsInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        ttsInput.setBackground(Tools.searchBar(this));
        ttsInput.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        ttsInput.setMinLines(2);
        p.addView(ttsInput, block(6));

        p.addView(label(I18n.t("语速 1.0x")));
        rateBar = slider(100, 10, 200);
        rateBar.setOnSeekBarChangeListener(new Simple() {
            @Override
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                updateSliderLabel(rateBar, String.format(Locale.CHINA, I18n.t("语速 %.1fx"), v / 100f));
            }
        });
        p.addView(rateBar);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, UiKit.dp(this, 10), 0, 0);
        row.addView(btn(I18n.t("直接试听"), true, this::speakNow), weight(1, 0));
        row.addView(btn(I18n.t("存为音源"), false, this::speakToFile), weight(1, 8));
        p.addView(row);

        ttsState = new TextView(this);
        ttsState.setText(I18n.t("语音引擎检查中…"));
        ttsState.setTextSize(10);
        ttsState.setTextColor(Tools.subTextColor(this));
        ttsState.setPadding(0, UiKit.dp(this, 8), 0, 0);
        p.addView(ttsState);
        return p;
    }

    private LinearLayout replacePanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("替换录音")));
        TextView tip = new TextView(this);
        tip.setText(I18n.t("把当前音源标准化成 AAC 44.1kHz 后，替换录音目录里最近一条 rec_*.m4a，原文件自动备份成 .bak。"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(UiKit.dp(this, 2), 1f);
        tip.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 10));
        p.addView(tip);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] chips = new TextView[3];
        String[] names = {I18n.t("保持原声道"), I18n.t("转单声道"), I18n.t("转立体声")};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            chips[i] = UiKit.chip(this, names[i], Tools.accentColor(this));
            styleChip(chips[i], idx == targetChannels);
            chips[i].setOnClickListener(v -> {
                targetChannels = idx;
                for (int k = 0; k < 3; k++) styleChip(chips[k], k == idx);
                sp.edit().putInt("channels", idx).apply();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, UiKit.dp(this, 34));
            if (i > 0) lp.leftMargin = UiKit.dp(this, 8);
            row.addView(chips[i], lp);
        }
        p.addView(row, block(2));

        p.addView(btn(I18n.t("替换最近一条录音"), false, this::replaceLatest), block(10));
        return p;
    }

    private LinearLayout bindPanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("保流与自动触发")));

        fgsChip = btn(fgsOn ? I18n.t("前台保流：开") : I18n.t("前台保流：关"), false, this::toggleFgs);
        p.addView(fgsChip, block(8));

        bindChip = btn(bindOn ? I18n.t("进入指定 App 自动开麦：开") : I18n.t("进入指定 App 自动开麦：关"), false, this::toggleBind);
        p.addView(bindChip, block(8));

        bindInput = new EditText(this);
        bindInput.setHint(I18n.t("目标包名，例如 com.tencent.mm"));
        bindInput.setText(sp.getString(MicKeepService.Prefs.KEY_BIND_PKG, ""));
        bindInput.setTextSize(12);
        bindInput.setTextColor(Tools.textColor(this));
        bindInput.setHintTextColor(Tools.subTextColor(this));
        bindInput.setInputType(InputType.TYPE_CLASS_TEXT);
        bindInput.setBackground(Tools.searchBar(this));
        bindInput.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 9), UiKit.dp(this, 12), UiKit.dp(this, 9));
        bindInput.setSingleLine(true);
        p.addView(bindInput, block(8));
        bindInput.setOnFocusChangeListener((v, has) -> {
            if (!has) sp.edit().putString(MicKeepService.Prefs.KEY_BIND_PKG, bindInput.getText().toString().trim()).apply();
        });

        TextView tip = new TextView(this);
        tip.setText(I18n.t("绑定靠特权通道（核心 / Shizuku 任一）每 4 秒读一次前台包名，不需要「使用情况访问」权限；通道断开后自动失效。保流只在开后才有通知栏常驻。"));
        tip.setTextSize(10);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(UiKit.dp(this, 2), 1f);
        tip.setPadding(0, UiKit.dp(this, 8), 0, 0);
        p.addView(tip);
        return p;
    }

    private LinearLayout footPanel() {
        LinearLayout p = UiKit.panel(this);
        p.addView(section(I18n.t("说清楚")));
        TextView t = new TextView(this);
        t.setText(I18n.t("• 内放走扬声器 / 耳机，是真实听到的声音，不写进别的 App 的麦克风。\n")
                + I18n.t("• 想让微信、游戏收到这段声音，普通 App + 无线调试做不到，需要 root 或系统级音频注入。\n")
                + I18n.t("• 替换录音只改 IK 自己录音目录里的文件，不动系统录音、不动通话录音。\n")
                + I18n.t("• 语音/开黑平台可能检测虚拟音频，要不要用自己判断。\n")
                + I18n.t("• 波形要麦克风权限（Visualizer 也受这条限制），拒绝后只显示呼吸动画。"));
        t.setTextSize(10.5f);
        t.setTextColor(Tools.subTextColor(this));
        t.setLineSpacing(UiKit.dp(this, 3), 1f);
        t.setPadding(0, UiKit.dp(this, 7), 0, 0);
        p.addView(t);
        return p;
    }

    /* ---------------- 控件工厂 ---------------- */

    private LinearLayout.LayoutParams block(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = UiKit.dp(this, top);
        return lp;
    }

    private LinearLayout.LayoutParams weight(int w, int left) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), w);
        lp.leftMargin = UiKit.dp(this, left);
        return lp;
    }

    private TextView section(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        return t;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(Tools.subTextColor(this));
        t.setPadding(0, UiKit.dp(this, 12), 0, 0);
        return t;
    }

    private void applyFx(float pitch, float rate, String name) {
        AudioEngine.setPitch(pitch);
        AudioEngine.setRate(rate);
        toast(I18n.t("音效：") + name + (pitch == 1f && rate == 1f ? "" : I18n.t("（变调 ") + pitch + I18n.t("x · 变速 ") + rate + "x）"));
    }

    private void updateSliderLabel(SeekBar bar, String text) {
        try {
            ViewGroup parent = (ViewGroup) bar.getParent();
            int idx = parent.indexOfChild(bar);
            if (idx > 0) {
                View v = parent.getChildAt(idx - 1);
                if (v instanceof TextView) ((TextView) v).setText(text);
            }
        } catch (Throwable ignored) {
        }
    }

    private TextView btn(String text, boolean filled, Runnable run) {
        TextView b = UiKit.button(this, text, filled, run);
        b.setTextSize(13);
        b.setMinHeight(UiKit.dp(this, 44));
        return b;
    }

    private SeekBar slider(int progress, int min, int max) {
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(Math.max(0, Math.min(max - min, progress)));
        s.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 6));
        try {
            int accent = Tools.accentColor(this);
            s.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
            s.setThumbTintList(android.content.res.ColorStateList.valueOf(accent));
            s.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    Tools.isDark(this) ? 0x33FFFFFF : 0x22000000));
        } catch (Throwable ignored) {
        }
        return s;
    }

    private void styleChip(TextView chip, boolean on) {
        chip.setTextColor(on ? (Tools.isDark(this) ? 0xFF07111C : 0xFFFFFFFF) : Tools.subTextColor(this));
        chip.setBackground(on
                ? Tools.tintPill(this, Tools.accentColor(this), 12)
                : Tools.glassCard(this, 12));
    }

    /* ---------------- 音源 ---------------- */

    private void pickAudio() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            it.addCategory(Intent.CATEGORY_OPENABLE);
            it.setType("audio/*");
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(it, REQ_AUDIO);
        } catch (Throwable t) {
            toast(I18n.t("打不开音频选择器：") + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_RECORD) {
            refreshList();
            return;
        }
        if (requestCode == REQ_TTS_DATA) {
            initTts();
            return;
        }
        if (requestCode != REQ_AUDIO) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (status != null) status.setText(I18n.t("已取消选择"));
            return;
        }
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        selectedUri = uri;
        selectedFile = null;
        selectedName = uri.getLastPathSegment() == null ? I18n.t("已导入音频") : uri.getLastPathSegment();
        AudioEngine.stop();
        updateSourceText();
        remember(selectedName, uri.toString());
        if (status != null) status.setText(I18n.t("已选中导入音频，可试听或替换"));
    }

    private void selectFile(File f) {
        selectedFile = f;
        selectedUri = null;
        selectedName = f.getName();
        AudioEngine.stop();
        updateSourceText();
        remember(f.getName(), Uri.fromFile(f).toString());
        if (status != null) status.setText(I18n.t("已选中录音库音频"));
        refreshList();
    }

    private void updateSourceText() {
        if (sourceName == null) return;
        if (selectedFile != null && !selectedFile.exists()) {
            selectedFile = null;
            selectedName = "";
        }
        if (selectedUri == null && selectedFile == null) {
            sourceName.setText(I18n.t("还没有选择音频"));
            sourceMeta.setText(I18n.t("可以从录音库选、录制，或直接导入系统文件"));
            return;
        }
        sourceName.setText(selectedName.isEmpty() ? I18n.t("已选音频") : selectedName);
        if (selectedFile != null) {
            sourceMeta.setText(I18n.t("来源：录音库 · ") + humanSize(selectedFile.length()) + " · " + time(selectedFile.lastModified()));
        } else {
            sourceMeta.setText(I18n.t("来源：系统文件 · ") + selectedUri);
        }
    }

    private Uri source() {
        if (selectedUri != null) return selectedUri;
        if (selectedFile != null && selectedFile.exists()) return Uri.fromFile(selectedFile);
        return null;
    }

    private void remember(String name, String uri) {
        String old = sp.getString("recent", "");
        List<String> arr = new ArrayList<>();
        String entry = name + "\u0001" + uri;
        arr.add(entry);
        if (!old.isEmpty()) {
            for (String s : old.split("\u0002")) {
                if (s.isEmpty() || s.startsWith(name + "\u0001")) continue;
                if (arr.size() < 6) arr.add(s);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.size(); i++) {
            if (i > 0) sb.append('\u0002');
            sb.append(arr.get(i));
        }
        sp.edit().putString("recent", sb.toString()).apply();
        renderHistory();
    }

    private void renderHistory() {
        if (historyRow == null) return;
        historyRow.removeAllViews();
        String raw = sp.getString("recent", "");
        if (raw.isEmpty()) {
            TextView t = new TextView(this);
            t.setText(I18n.t("还没有历史，选一次音频就会记住"));
            t.setTextSize(10);
            t.setTextColor(Tools.subTextColor(this));
            historyRow.addView(t);
            return;
        }
        String[] items = raw.split("\u0002");
        for (String it : items) {
            String[] kv = it.split("\u0001");
            if (kv.length < 2) continue;
            String name = kv[0];
            String uriStr = kv[1];
            TextView chip = UiKit.chip(this, name.length() > 10 ? name.substring(0, 10) + "…" : name, Tools.accentColor(this));
            chip.setTextSize(10);
            chip.setOnClickListener(v -> {
                try {
                    Uri u = Uri.parse(uriStr);
                    if ("file".equals(u.getScheme())) {
                        File f = new File(u.getPath() == null ? "" : u.getPath());
                        if (f.exists()) {
                            selectFile(f);
                            return;
                        }
                    }
                    selectedUri = u;
                    selectedFile = null;
                    selectedName = name;
                    updateSourceText();
                    toast(I18n.t("已切回： ") + name);
                } catch (Throwable t) {
                    toast(I18n.t("这个音源已经不可用"));
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, UiKit.dp(this, 32));
            lp.rightMargin = UiKit.dp(this, 8);
            historyRow.addView(chip, lp);
        }
    }

    private void refreshList() {
        if (historyRow != null) renderHistory();
    }

    /* ---------------- 播放 ---------------- */

    private void togglePlay() {
        Uri u = source();
        if (u == null) {
            P0.action(I18n.t("虚拟麦克风"), I18n.t("试听被拒"), I18n.t("未选音频"));
            toast(I18n.t("先选一段音频"));
            return;
        }
        if (AudioEngine.isPlaying()) {
            AudioEngine.stop();
            P0.action(I18n.t("虚拟麦克风"), I18n.t("停止内放"), selectedName);
            if (status != null) status.setText(I18n.t("已停止内放"));
            return;
        }
        AudioEngine.setLoop(looping);
        AudioEngine.setVolume(volume);
        AudioEngine.setGain(gainMb);
        AudioEngine.setNoiseCut(noiseCut);
        AudioEngine.setRoute(this, route);
        boolean ok = AudioEngine.play(this, u, selectedName);
        P0.action(I18n.t("虚拟麦克风"), ok ? I18n.t("开始内放") : I18n.t("内放失败"), selectedName + " · " + u);
        if (ok) {
            remember(selectedName.isEmpty() ? I18n.t("音频") : selectedName, u.toString());
            if (fgsOn) MicKeepService.start(this);
        } else {
            toast(I18n.t("内放没启动：检查音频文件是否还在，或换输出通道再试"));
        }
    }

    private void toggleLoop() {
        looping = !looping;
        AudioEngine.setLoop(looping);
        if (loopBtn != null) loopBtn.setText(looping ? I18n.t("循环：开") : I18n.t("循环：关"));
        sp.edit().putBoolean("loop", looping).apply();
    }

    private void toggleNoise() {
        noiseCut = !noiseCut;
        AudioEngine.setNoiseCut(noiseCut);
        if (noiseChip != null) noiseChip.setText(noiseCut ? I18n.t("降噪：开") : I18n.t("降噪：关"));
        sp.edit().putBoolean("noise", noiseCut).apply();
    }

    private String routeText() {
        if (route == AudioEngine.ROUTE_SPEAKER) return I18n.t("输出：扬声器");
        if (route == AudioEngine.ROUTE_EARPIECE) return I18n.t("输出：听筒/耳机");
        return I18n.t("输出：跟随系统");
    }

    private void cycleRoute() {
        route = (route + 1) % 3;
        AudioEngine.setRoute(this, route);
        if (routeChip != null) routeChip.setText(routeText());
        sp.edit().putInt("route", route).apply();
    }

    /* ---------------- 可视化 ---------------- */

    private void requestMicPermissionIfNeeded() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (capVisual != null) {
                capVisual.setText(I18n.t("实时波形：可用"));
                capVisual.setTextColor(0xFF5EF2B2);
            }
            return;
        }
        if (capVisual != null) {
            capVisual.setText(I18n.t("实时波形：待授权（点这里授权）"));
            capVisual.setTextColor(0xFFFFC46B);
            capVisualRow.setOnClickListener(v -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC_PERM) {
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            P0.action(I18n.t("虚拟麦克风"), I18n.t("录音权限"), ok ? I18n.t("允许") : I18n.t("拒绝"));
            if (capVisual != null) {
                capVisual.setText(ok ? I18n.t("实时波形：可用") : I18n.t("实时波形：未授权（只显示呼吸动画）"));
                capVisual.setTextColor(ok ? 0xFF5EF2B2 : 0xFFFFC46B);
            }
            if (!ok) {
                boolean canAsk = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
                new android.app.AlertDialog.Builder(this)
                        .setTitle(I18n.t("没有录音权限"))
                        .setMessage(I18n.t("实时波形需要录音权限；不授权也能正常内放，只是没有波形。")
                                + (canAsk ? "" : I18n.t("\n\n系统已不再弹窗，需要到应用设置里手动打开。")))
                        .setNegativeButton(I18n.t("只用呼吸动画"), null)
                        .setPositiveButton(canAsk ? I18n.t("再试一次") : I18n.t("去设置"), (d, w) -> {
                            if (canAsk) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
                            else P0.openAppSettings(this);
                        })
                        .show();
            }
            requestMicPermissionIfNeeded();
        }
    }

    private void syncVisualizer(boolean playing) {
        if (!playing) {
            releaseVisualizer();
            stopIdle();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startIdle();
            return;
        }
        int sid = AudioEngine.sessionId();
        if (sid == 0) {
            startIdle();
            return;
        }
        releaseVisualizer();
        try {
            visualizer = new Visualizer(sid);
            visualizer.setCaptureSize(Visualizer.getCaptureSizeRange()[0]);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] bytes, int rate) {
                    if (bytes == null) return;
                    int n = Math.min(levels.length, bytes.length);
                    for (int i = 0; i < n; i++) {
                        levels[i] = Math.abs((bytes[i] & 0xFF) - 128) / 110f;
                    }
                    visDirty = true;
                }

                @Override
                public void onFftDataCapture(Visualizer v, byte[] bytes, int rate) {
                }
            }, Visualizer.getMaxCaptureRate() / 2, true, false);
            visualizer.setEnabled(true);
            startVisLoop();
        } catch (Throwable t) {
            startIdle();
        }
    }

    private void startVisLoop() {
        main.removeCallbacks(visLoop);
        main.post(visLoop);
    }

    private final Runnable visLoop = new Runnable() {
        @Override
        public void run() {
            if (wave == null) return;
            if (visDirty) {
                wave.setLevels(levels);
                visDirty = false;
            }
            if (AudioEngine.isPlaying() && (visualizer == null || !hasVis())) {
                wave.tickIdle();
            }
            main.postDelayed(this, 60);
        }
    };

    private boolean hasVis() {
        return visualizer != null;
    }

    private void startIdle() {
        main.removeCallbacks(visLoop);
        main.post(visLoop);
    }

    private void stopIdle() {
        main.removeCallbacks(visLoop);
    }

    private void releaseVisualizer() {
        try {
            if (visualizer != null) {
                visualizer.setEnabled(false);
                visualizer.release();
            }
        } catch (Throwable ignored) {
        }
        visualizer = null;
    }

    /* ---------------- TTS ---------------- */

    private void initTts() {
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Throwable ignored) {
            }
        }
        tts = new TextToSpeech(this, s -> main.post(() -> {
            ttsReady = s == TextToSpeech.SUCCESS;
            if (ttsState == null) return;
            if (!ttsReady) {
                ttsState.setText(I18n.t("没有可用的语音引擎，先去系统设置装一个文字转语音"));
                return;
            }
            try {
                int r = tts.setLanguage(Locale.CHINA);
                ttsState.setText(r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED
                        ? I18n.t("语音引擎缺少中文数据，试听可能没声；可在系统设置里补装")
                        : I18n.t("语音引擎就绪，可直接试听或存为音源"));
            } catch (Throwable t) {
                ttsState.setText(I18n.t("语音引擎初始化异常：") + t.getMessage());
            }
        }));
    }

    private String ttsText() {
        return ttsInput == null ? "" : ttsInput.getText().toString().trim();
    }

    private float ttsRate() {
        return rateBar == null ? 1f : Math.max(0.1f, rateBar.getProgress() / 100f);
    }

    private void speakNow() {
        String text = ttsText();
        if (text.isEmpty()) {
            toast(I18n.t("先写点文字"));
            return;
        }
        if (!ttsReady) {
            toast(I18n.t("语音引擎没就绪"));
            return;
        }
        try {
            if (AudioEngine.isPlaying()) AudioEngine.stop();
            tts.setSpeechRate(ttsRate());
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ik_tts_preview");
            if (status != null) status.setText(I18n.t("正在朗读…"));
        } catch (Throwable t) {
            toast(I18n.t("朗读失败：") + t.getMessage());
        }
    }

    private void speakToFile() {
        String text = ttsText();
        if (text.isEmpty()) {
            toast(I18n.t("先写点文字"));
            return;
        }
        if (!ttsReady) {
            toast(I18n.t("语音引擎没就绪"));
            return;
        }
        try {
            File dir = AudioReplacer.recDir(this);
            final File wav = new File(dir, "tts_" + System.currentTimeMillis() + ".wav");
            tts.setSpeechRate(ttsRate());
            int r = tts.synthesizeToFile(text, new Bundle(), wav, "ik_tts_file");
            if (r != TextToSpeech.SUCCESS) {
                toast(I18n.t("合成失败：引擎不接受写文件"));
                return;
            }
            if (status != null) status.setText(I18n.t("正在合成到 ") + wav.getName() + " …");
            main.postDelayed(() -> {
                if (!wav.exists() || wav.length() < 100) {
                    if (status != null) status.setText(I18n.t("合成没有产出文件，这条引擎可能不支持写文件"));
                    return;
                }
                selectFile(wav);
                if (status != null) status.setText(I18n.t("已存为音源：") + wav.getName() + I18n.t("（WAV，替换时会自动转码）"));
                toast(I18n.t("已存为音源"));
            }, 1800);
        } catch (Throwable t) {
            toast(I18n.t("合成失败：") + t.getMessage());
        }
    }

    /* ---------------- 替换 ---------------- */

    private void replaceLatest() {
        Uri u = source();
        if (u == null) {
            toast(I18n.t("先选一段音频"));
            return;
        }
        final float gain = volume;
        if (status != null) status.setText(I18n.t("正在转码并替换最近录音…"));
        new Thread(() -> {
            String[] note = new String[]{""};
            try {
                File f = selectedFile != null
                        ? AudioReplacer.replaceNormalized(this, selectedFile, targetChannels, gain, note)
                        : AudioReplacer.replaceNormalized(this, u, targetChannels, gain, note);
                main.post(() -> {
                    if (status != null) {
                        status.setText(I18n.t("已替换最近录音：") + f.getName() + I18n.t("（原文件已备份 .bak）")
                                + (note[0].isEmpty() ? "" : "\n" + note[0]));
                    }
                    refreshList();
                    toast(I18n.t("替换完成"));
                });
            } catch (Throwable t) {
                String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                main.post(() -> {
                    if (status != null) status.setText(I18n.t("替换失败：") + msg);
                    toast(I18n.t("替换失败"));
                });
            }
        }, "ik-vmic-replace").start();
    }

    /* ---------------- 保流 / 绑定 ---------------- */

    private void toggleFgs() {
        fgsOn = !fgsOn;
        sp.edit().putBoolean(MicKeepService.Prefs.KEY_FGS, fgsOn).apply();
        if (fgsChip != null) fgsChip.setText(fgsOn ? I18n.t("前台保流：开") : I18n.t("前台保流：关"));
        if (fgsOn) {
            MicKeepService.start(this);
            toast(I18n.t("已开：通知栏会出现保流卡片"));
        } else {
            MicKeepService.stop(this);
            toast(I18n.t("已关"));
        }
    }

    private void toggleBind() {
        bindOn = !bindOn;
        sp.edit().putBoolean(MicKeepService.Prefs.KEY_BIND_ON, bindOn).apply();
        if (bindChip != null) bindChip.setText(bindOn ? I18n.t("进入指定 App 自动开麦：开") : I18n.t("进入指定 App 自动开麦：关"));
        if (bindOn) {
            String pkg = bindInput == null ? "" : bindInput.getText().toString().trim();
            sp.edit().putString(MicKeepService.Prefs.KEY_BIND_PKG, pkg).apply();
            if (pkg.isEmpty()) toast(I18n.t("先把目标包名填上"));
            else if (!ShizukuManager.isAuthorized()) toast(I18n.t("特权通道没授权，绑定不会生效"));
            else toast(I18n.t("已开：进 ") + pkg + I18n.t(" 自动开麦"));
            if (fgsOn) MicKeepService.start(this);
        }
    }

    /* ---------------- 其他 ---------------- */

    private void loadPrefs() {
        looping = sp.getBoolean("loop", false);
        noiseCut = sp.getBoolean("noise", false);
        route = sp.getInt("route", AudioEngine.ROUTE_FOLLOW);
        targetChannels = sp.getInt("channels", 0);
        volume = sp.getFloat("volume", 1f);
        gainMb = sp.getInt("gain", 0);
        fgsOn = sp.getBoolean(MicKeepService.Prefs.KEY_FGS, false);
        bindOn = sp.getBoolean(MicKeepService.Prefs.KEY_BIND_ON, false);
    }

    private void savePrefs() {
        sp.edit()
                .putBoolean("loop", looping)
                .putBoolean("noise", noiseCut)
                .putInt("route", route)
                .putInt("channels", targetChannels)
                .putFloat("volume", volume)
                .putInt("gain", gainMb)
                .apply();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static String humanSize(long n) {
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024) return String.format(Locale.US, "%.1f KB", n / 1024f);
        return String.format(Locale.US, "%.1f MB", n / 1024f / 1024f);
    }

    private static String time(long t) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(t));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (loopBtn != null) loopBtn.setText(looping ? I18n.t("循环：开") : I18n.t("循环：关"));
        if (noiseChip != null) noiseChip.setText(noiseCut ? I18n.t("降噪：开") : I18n.t("降噪：关"));
        if (routeChip != null) routeChip.setText(routeText());
        refreshList();
    }

    @Override
    protected void onPause() {
        savePrefs();
        stopIdle();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        savePrefs();
        AudioEngine.setListener(null);
        releaseVisualizer();
        stopIdle();
        try {
            if (tts != null) {
                tts.stop();
                tts.shutdown();
            }
        } catch (Throwable ignored) {
        }
        // 只在「没开保流」时停播，开了就让它继续
        if (!fgsOn) AudioEngine.stop();
        else if (!AudioEngine.isPlaying()) MicKeepService.stop(this);
        super.onDestroy();
    }

    /** SeekBar 监听的最小实现，少写三行样板。 */
    private abstract static class Simple implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
