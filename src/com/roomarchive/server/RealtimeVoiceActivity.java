package com.roomarchive.server;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.roomarchive.server.voice.RvcAssets;
import com.roomarchive.server.voice.RvcBridge;
import com.roomarchive.server.voice.RvcModelStore;
import com.roomarchive.server.voice.VoiceAppPicker;
import com.roomarchive.server.voice.VoiceChangerService;
import com.roomarchive.server.voice.VoiceConfig;
import com.roomarchive.server.voice.VoicePreset;
import com.roomarchive.server.voice.VoiceState;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 实时变声器第一版：Shizuku 免 root 把变声后的 PCM 注入目标 App 的麦克风。
 * 页面只负责配置和启停；真正的录音/变声/注入在 VoiceChangerService 里跑，退出页面也能继续。
 */
public class RealtimeVoiceActivity extends BaseActivity {

    private static final int REQ_MIC = 2201;
    private static final int REQ_BT = 2202;
    private static final int REQ_NOTIF = 2203;
    private static final int REQ_RVC_PTH = 2210;
    private static final int REQ_RVC_INDEX = 2211;
    private static final int REQ_RVC_BASE = 2212;
    private static final String SP = "ik_voice_changer";
    private static final String KEY_TARGETS = "targets";
    private static final String KEY_PRESET = "preset";
    private static final String KEY_PITCH = "pitch";
    private static final String KEY_ROBOT = "robot";
    private static final String KEY_AUTO_GAIN = "auto_gain";
    private static final String KEY_NOISE = "noise_suppress";
    private static final String KEY_MONITOR = "monitor";
    private static final String KEY_BLUETOOTH = "bluetooth";
    private static final String KEY_FLOAT = "floating";
    private static final String KEY_RVC = "rvc_enabled";
    private static final String KEY_RVC_MODEL = "rvc_model";
    private static final String KEY_RVC_MODEL_NAME = "rvc_model_name";
    private static final String KEY_RVC_PITCH = "rvc_pitch";
    private static final String KEY_RVC_INDEX = "rvc_index";

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private String presetId = "original";
    private float pitch = 1.0f;
    private boolean robot, autoGain = true, noiseSuppress = true;
    private boolean monitor, bluetooth, floating, rvcEnabled;
    private String rvcModelId = "", rvcModelName = "";
    private float rvcPitch = 0f, rvcIndexRate = 0.3f;
    private boolean pendingStart;
    private boolean preflighting;
    private MediaPlayer player;
    private final Set<String> targetPackages = new HashSet<>();

    private TextView shizukuChip, injectChip, statusText, targetText, pitchLabel, authDetail;
    private TextView rvcStatus, rvcModelText, rvcToggle, rvcPitchLabel, rvcDownload, rvcDelete;
    private ProgressBar levelBar;
    private LinearLayout presetBody;
    private SeekBar pitchBar, rvcPitchBar, rvcIndexBar;
    private TextView startBtn, robotToggle, monitorToggle, agcToggle, noiseToggle, btToggle, floatToggle, recordBtn;
    private final List<TextView> presetButtons = new ArrayList<>();
    private final List<TextView> quickChips = new ArrayList<>();
    private final List<String> quickPackages = VoiceAppPicker.QUICK_PACKAGES;
    private final List<String> quickLabels = VoiceAppPicker.QUICK_LABELS;

    private final VoiceState.Listener stateListener = () -> main.post(this::refreshState);

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshState();
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("实时变声器"));
        Tools.applyStatusBar(this);
        sp = getSharedPreferences(SP, MODE_PRIVATE);
        loadPrefs();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 18),
                UiKit.dp(this, 20), UiKit.dp(this, 40));
        scroll.addView(root);

        root.addView(UiKit.header(this, "VOICE INJECT", I18n.t("实时变声器"),
                I18n.t("按顺序：授权 Shizuku → 选注入目标 → 调音色/模式 → 开始变声。把处理后的声音写进微信、QQ 或游戏的麦克风。")));

        // 顺序按真实操作链路排：状态与开始 → 授权 → 目标 → 音色/模式 → RVC 进阶 → 运行选项 → 说明
        root.addView(statusPanel(), block(12));
        root.addView(shizukuPanel(), block(12));
        root.addView(targetPanel(), block(12));
        root.addView(presetPanel(), block(12));
        root.addView(rvcPanel(), block(12));
        root.addView(controlPanel(), block(12));
        root.addView(notePanel(), block(12));

        setContentView(scroll);
        refreshAll();
        refreshState();
        if (!hasMic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
    }

    private LinearLayout.LayoutParams block(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = UiKit.dp(this, top);
        return lp;
    }

    private LinearLayout statusPanel() {
        LinearLayout p = UiKit.panel(this);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        shizukuChip = UiKit.chip(this, I18n.t("Shizuku 检查中"), Tools.accentColor(this));
        injectChip = UiKit.chip(this, I18n.t("注入未启动"), Tools.subTextColor(this));
        row.addView(shizukuChip);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = UiKit.dp(this, 6);
        row.addView(injectChip, lp);
        // 状态条直接进诊断：以前要先往下翻到按钮，出问题的人往往就在这一屏
        shizukuChip.setOnClickListener(v -> diagnoseShizuku());
        injectChip.setOnClickListener(v -> diagnoseShizuku());
        p.addView(row);

        statusText = new TextView(this);
        statusText.setText(I18n.t("点开始，按提示授权 Shizuku 和麦克风"));
        statusText.setTextSize(13);
        statusText.setTextColor(Tools.textColor(this));
        statusText.setLineSpacing(UiKit.dp(this, 2), 1f);
        statusText.setPadding(0, UiKit.dp(this, 10), 0, 0);
        p.addView(statusText);

        levelBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        levelBar.setMax(100);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 5));
        llp.topMargin = UiKit.dp(this, 10);
        p.addView(levelBar, llp);

        startBtn = UiKit.button(this, I18n.t("开始变声"), true, this::toggleSession);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 50));
        slp.topMargin = UiKit.dp(this, 12);
        p.addView(startBtn, slp);
        return p;
    }

    private LinearLayout rvcPanel() {
        LinearLayout p = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText(I18n.t("进阶 · RVC 音色（AI 变声）"));
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        p.addView(title);

        rvcStatus = new TextView(this);
        rvcStatus.setTextSize(11);
        rvcStatus.setTextColor(Tools.subTextColor(this));
        rvcStatus.setLineSpacing(UiKit.dp(this, 2), 1f);
        rvcStatus.setPadding(0, UiKit.dp(this, 6), 0, 0);
        p.addView(rvcStatus);

        rvcModelText = new TextView(this);
        rvcModelText.setTextSize(12);
        rvcModelText.setTextColor(Tools.textColor(this));
        rvcModelText.setPadding(0, UiKit.dp(this, 8), 0, 0);
        p.addView(rvcModelText);

        p.addView(sectionLabel(I18n.t("1. 基础模型")));
        LinearLayout baseRow = new LinearLayout(this);
        baseRow.setOrientation(LinearLayout.HORIZONTAL);
        baseRow.setPadding(0, UiKit.dp(this, 6), 0, 0);
        rvcDownload = UiKit.button(this, I18n.t("下载基础模型 232MB"), false, this::downloadRvcBase);
        TextView importBase = UiKit.button(this, I18n.t("导入基础包"), false, () -> openRvcFile(REQ_RVC_BASE, I18n.t("选择 rvc-base.zip")));
        baseRow.addView(rvcDownload, new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1);
        blp.leftMargin = UiKit.dp(this, 6);
        baseRow.addView(importBase, blp);
        p.addView(baseRow);

        TextView sample = UiKit.button(this, I18n.t("下载示例女声 VCTK（53MB，Apache-2.0）"), false,
                this::downloadRvcSample);
        LinearLayout.LayoutParams smp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 40));
        smp.topMargin = UiKit.dp(this, 6);
        p.addView(sample, smp);

        p.addView(sectionLabel(I18n.t("2. 音色模型")));
        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        modelRow.setPadding(0, UiKit.dp(this, 6), 0, 0);
        TextView choose = UiKit.button(this, I18n.t("选择音色"), false, this::chooseRvcModel);
        rvcDelete = UiKit.button(this, I18n.t("删除当前"), false, this::deleteCurrentRvcModel);
        modelRow.addView(choose, new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1);
        dlp.leftMargin = UiKit.dp(this, 6);
        modelRow.addView(rvcDelete, dlp);
        p.addView(modelRow);

        LinearLayout importRow = new LinearLayout(this);
        importRow.setOrientation(LinearLayout.HORIZONTAL);
        importRow.setPadding(0, UiKit.dp(this, 6), 0, 0);
        TextView addPth = UiKit.button(this, I18n.t("导入 .pth 音色"), false, () -> openRvcFile(REQ_RVC_PTH, I18n.t("选择 RVC .pth 模型")));
        TextView addIndex = UiKit.button(this, I18n.t("给当前加 .index"), false, () -> openRvcFile(REQ_RVC_INDEX, I18n.t("选择 .index 索引")));
        importRow.addView(addPth, new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1);
        ilp.leftMargin = UiKit.dp(this, 6);
        importRow.addView(addIndex, ilp);
        p.addView(importRow);

        p.addView(sectionLabel(I18n.t("3. RVC 参数")));
        rvcPitchLabel = new TextView(this);
        rvcPitchLabel.setTextSize(11);
        rvcPitchLabel.setTextColor(Tools.subTextColor(this));
        rvcPitchLabel.setPadding(0, UiKit.dp(this, 6), 0, 0);
        p.addView(rvcPitchLabel);

        rvcPitchBar = new SeekBar(this);
        rvcPitchBar.setMax(24);
        rvcPitchBar.setProgress(12);
        rvcPitchBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                rvcPitch = progress - 12;
                updateRvcLabels();
                if (fromUser) { savePrefs(); pushUpdate(); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        p.addView(rvcPitchBar, new LinearLayout.LayoutParams(-1, -2));

        rvcIndexBar = new SeekBar(this);
        rvcIndexBar.setMax(100);
        rvcIndexBar.setProgress(30);
        rvcIndexBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                rvcIndexRate = progress / 100f;
                updateRvcLabels();
                if (fromUser) { savePrefs(); pushUpdate(); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        p.addView(rvcIndexBar, new LinearLayout.LayoutParams(-1, -2));
        return p;
    }

    private TextView sectionLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.accentColor(this));
        t.setPadding(0, UiKit.dp(this, 14), 0, 0);
        return t;
    }

    private void toggleRvc() {
        if (VoiceState.running || VoiceState.starting) {
            toast(I18n.t("切换普通变声/RVC 需要先停止，再重新开始"));
            return;
        }
        if (!rvcEnabled) {
            if (Build.VERSION.SDK_INT < 29) { toast(I18n.t("RVC 音色需要 Android 10 及以上")); return; }
            if (!RvcBridge.available()) { toast(I18n.t("RVC 引擎不可用：") + RvcBridge.loadError()); return; }
            if (!RvcAssets.ready(this)) { toast(I18n.t("请先下载基础模型，或从本地导入 rvc-base.zip")); return; }
            if (currentRvcModel() == null) { toast(I18n.t("请先导入并选择一个 .pth 音色")); return; }
        }
        rvcEnabled = !rvcEnabled;
        updateRvcUi();
        savePrefs();
        pushUpdate();
    }

    private RvcModelStore.Model currentRvcModel() {
        return RvcModelStore.find(this, rvcModelId);
    }

    private void chooseRvcModel() {
        List<RvcModelStore.Model> models = RvcModelStore.list(this);
        if (models.isEmpty()) {
            toast(I18n.t("还没有音色：点“导入 .pth 音色”导入一个你有权使用的模型"));
            return;
        }
        String[] names = new String[models.size()];
        for (int i = 0; i < models.size(); i++) names[i] = models.get(i).summary();
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("选择 RVC 音色"))
                .setItems(names, (d, which) -> {
                    RvcModelStore.Model m = models.get(which);
                    rvcModelId = m.id;
                    rvcModelName = m.name;
                    rvcEnabled = true;
                    updateRvcUi();
                    savePrefs();
                    pushUpdate();
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private void deleteCurrentRvcModel() {
        RvcModelStore.Model m = currentRvcModel();
        if (m == null) { toast(I18n.t("当前没有选中音色")); return; }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("删除音色"))
                .setMessage(I18n.t("删除 “") + m.name + I18n.t("” 及其索引？原 .pth 文件不会被删除。"))
                .setPositiveButton(I18n.t("删除"), (d, w) -> {
                    if (VoiceState.running || VoiceState.starting) {
                        toast(I18n.t("请先停止变声再删除模型"));
                        return;
                    }
                    RvcModelStore.delete(m);
                    rvcModelId = "";
                    rvcModelName = "";
                    rvcEnabled = false;
                    updateRvcUi();
                    savePrefs();
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private void openRvcFile(int code, String title) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_TITLE, title);
            startActivityForResult(i, code);
        } catch (Throwable t) {
            toast(I18n.t("无法打开文件选择器：") + t.getMessage());
        }
    }

    private void downloadRvcBase() {
        if (RvcAssets.ready(this)) { toast(I18n.t("基础模型已经就绪")); return; }
        if (VoiceState.running || VoiceState.starting) { toast(I18n.t("请先停止变声，再下载基础模型")); return; }
        rvcDownload.setEnabled(false);
        rvcDownload.setText(I18n.t("下载中 0%"));
        new Thread(() -> {
            try {
                RvcAssets.download(this, (done, total, stage) -> runOnUiThread(() ->
                        rvcDownload.setText(stage + " " + Math.min(99, (int) (done * 100 / Math.max(1, total))) + "%")));
                runOnUiThread(() -> {
                    rvcDownload.setEnabled(true);
                    updateRvcUi();
                    toast(I18n.t("RVC 基础模型已就绪"));
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    rvcDownload.setEnabled(true);
                    rvcDownload.setText(I18n.t("下载基础模型 232MB"));
                    updateRvcUi();
                    toast(I18n.t("基础模型下载失败：") + rootMessage(t));
                });
            }
        }, "ik-rvc-base-download").start();
    }

    private void importRvcBase(Uri uri) {
        if (VoiceState.running || VoiceState.starting) { toast(I18n.t("请先停止变声，再导入基础模型")); return; }
        new Thread(() -> {
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new java.io.IOException(I18n.t("无法读取所选文件"));
                RvcAssets.installZip(this, in, (done, total, stage) -> runOnUiThread(() ->
                        rvcDownload.setText(stage + " " + Math.min(99, (int) (done * 100 / Math.max(1, total))) + "%")));
                runOnUiThread(() -> {
                    rvcDownload.setText(I18n.t("下载基础模型 232MB"));
                    updateRvcUi();
                    toast(I18n.t("RVC 基础包已导入"));
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    rvcDownload.setText(I18n.t("下载基础模型 232MB"));
                    updateRvcUi();
                    toast(I18n.t("导入基础包失败：") + rootMessage(t));
                });
            }
        }, "ik-rvc-base-import").start();
    }

    private void downloadRvcSample() {
        if (!RvcAssets.ready(this)) { toast(I18n.t("先下载基础模型，再下载示例音色")); return; }
        if (VoiceState.running || VoiceState.starting) { toast(I18n.t("请先停止变声，再下载示例音色")); return; }
        rvcStatus.setText(I18n.t("正在下载示例音色 0%…"));
        new Thread(() -> {
            try {
                java.io.File f = RvcAssets.downloadSample(this, (done, total, stage) ->
                        runOnUiThread(() -> rvcStatus.setText(stage + " " +
                                Math.min(99, (int) (done * 100 / Math.max(1, total))) + "%")));
                runOnUiThread(() -> rvcStatus.setText(I18n.t("正在转换示例音色…")));
                RvcModelStore.Model m = RvcModelStore.importModelFiles(this, f, null, I18n.t("示例女声 VCTK p231"));
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                runOnUiThread(() -> {
                    rvcModelId = m.id;
                    rvcModelName = m.name;
                    rvcEnabled = true;
                    updateRvcUi();
                    savePrefs();
                    toast(I18n.t("示例音色已就绪：") + m.summary());
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    updateRvcUi();
                    toast(I18n.t("示例音色失败：") + rootMessage(t));
                });
            }
        }, "ik-rvc-sample").start();
    }

    private void importRvcModel(Uri uri) {
        if (VoiceState.running || VoiceState.starting) { toast(I18n.t("请先停止变声，再导入音色")); return; }
        rvcStatus.setText(I18n.t("正在转换 .pth（首次可能需要几十秒）…"));
        new Thread(() -> {
            try {
                RvcModelStore.Model m = RvcModelStore.importModel(this, uri, null, null);
                runOnUiThread(() -> {
                    rvcModelId = m.id;
                    rvcModelName = m.name;
                    rvcEnabled = true;
                    updateRvcUi();
                    savePrefs();
                    toast(I18n.t("已导入：") + m.summary());
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    updateRvcUi();
                    toast(I18n.t("导入音色失败：") + rootMessage(t));
                });
            }
        }, "ik-rvc-import").start();
    }

    private void importRvcIndex(Uri uri) {
        RvcModelStore.Model m = currentRvcModel();
        if (m == null) { toast(I18n.t("先选择要加索引的音色")); return; }
        if (VoiceState.running || VoiceState.starting) { toast(I18n.t("请先停止变声，再加索引")); return; }
        rvcStatus.setText(I18n.t("正在写入索引…"));
        new Thread(() -> {
            try {
                RvcModelStore.attachIndex(this, m, uri);
                runOnUiThread(() -> {
                    updateRvcUi();
                    toast(I18n.t("索引已写入 ") + m.name);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    updateRvcUi();
                    toast(I18n.t("索引导入失败：") + rootMessage(t));
                });
            }
        }, "ik-rvc-index").start();
    }

    private void updateRvcUi() {
        if (rvcStatus == null) return;
        if (Build.VERSION.SDK_INT < 29) {
            rvcStatus.setText(I18n.t("当前系统低于 Android 10，RVC 音色不可用；普通变声仍可使用。"));
        } else if (!RvcBridge.available()) {
            rvcStatus.setText(I18n.t("RVC 引擎加载失败（多为 32 位系统或不支持 arm64）：") + RvcBridge.loadError());
        } else {
            rvcStatus.setText(RvcAssets.status(this) + (VoiceState.running ? I18n.t(" · 运行中") : ""));
        }
        RvcModelStore.Model m = currentRvcModel();
        if (m == null && !rvcModelId.isEmpty()) {
            rvcModelId = "";
            rvcModelName = "";
        }
        rvcModelText.setText(m == null ? I18n.t("当前音色：未选择")
                : I18n.t("当前音色：") + m.summary() + (m.hasIndex ? "" : I18n.t("（无索引）")));
        if (rvcToggle != null) {
            rvcToggle.setText(rvcEnabled ? I18n.t("RVC 音色 开") : I18n.t("RVC 音色 关"));
            rvcToggle.setBackground(rvcEnabled ? Tools.pillButton(this, 36, true) : Tools.pillButton(this, 36, false));
            rvcToggle.setTextColor(rvcEnabled ? 0xFFFFFFFF : Tools.textColor(this));
        }
        if (rvcDelete != null) rvcDelete.setEnabled(m != null);
        if (presetBody != null) {
            // RVC 模式只保留上方模式开关，普通音色/音高滑杆收起，避免同一页两套音色参数互相干扰。
            presetBody.setVisibility(rvcEnabled ? android.view.View.GONE : android.view.View.VISIBLE);
        }
        updateRvcLabels();
    }

    private void updateRvcLabels() {
        if (rvcPitchLabel == null) return;
        rvcPitchLabel.setText(String.format(Locale.US, I18n.t("RVC 音高 %+.0f 半音 · 索引混合 %.0f%% · 延迟会比普通变声高"),
                rvcPitch, rvcIndexRate * 100));
    }

    private static String rootMessage(Throwable t) {
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) r = r.getCause();
        return r.getClass().getSimpleName() + (r.getMessage() == null ? "" : ": " + r.getMessage());
    }

    private LinearLayout presetPanel() {
        LinearLayout p = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText(I18n.t("第三步 · 音色与模式"));
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        p.addView(title);

        TextView modeHint = new TextView(this);
        modeHint.setText(I18n.t("普通变声延迟低，适合游戏/语音；RVC 音色更自然，但延迟约 0.4–0.8 秒。"));
        modeHint.setTextSize(11);
        modeHint.setTextColor(Tools.subTextColor(this));
        modeHint.setLineSpacing(UiKit.dp(this, 2), 1f);
        modeHint.setPadding(0, UiKit.dp(this, 6), 0, 0);
        p.addView(modeHint);

        rvcToggle = makeToggle(I18n.t("RVC 音色 关"), v -> toggleRvc());
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 38));
        tlp.topMargin = UiKit.dp(this, 10);
        p.addView(rvcToggle, tlp);

        presetBody = new LinearLayout(this);
        presetBody.setOrientation(LinearLayout.VERTICAL);
        p.addView(presetBody, new LinearLayout.LayoutParams(-1, -2));

        for (int row = 0; row < 2; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            for (int col = 0; col < 4; col++) {
                int idx = row * 4 + col;
                if (idx >= VoicePreset.ALL.length) break;
                VoicePreset vp = VoicePreset.ALL[idx];
                TextView btn = UiKit.chip(this, I18n.t(vp.name), Tools.textColor(this));
                btn.setTextSize(12);
                btn.setPadding(0, UiKit.dp(this, 9), 0, UiKit.dp(this, 9));
                btn.setOnClickListener(v -> selectPreset(vp.id));
                presetButtons.add(btn);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                if (col > 0) lp.leftMargin = UiKit.dp(this, 6);
                line.addView(btn, lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = UiKit.dp(this, row == 0 ? 10 : 6);
            presetBody.addView(line, lp);
        }

        pitchLabel = new TextView(this);
        pitchLabel.setTextSize(11);
        pitchLabel.setTextColor(Tools.subTextColor(this));
        pitchLabel.setPadding(0, UiKit.dp(this, 12), 0, 0);
        presetBody.addView(pitchLabel);

        pitchBar = new SeekBar(this);
        pitchBar.setMax(150);
        pitchBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                pitch = 0.5f + progress / 100f;
                if (fromUser) presetId = "custom";
                updatePitchLabel();
                if (fromUser) {
                    refreshPresetButtons();
                    savePrefs();
                    pushUpdate();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        presetBody.addView(pitchBar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout toggles = new LinearLayout(this);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setPadding(0, UiKit.dp(this, 6), 0, 0);
        robotToggle = makeToggle(I18n.t("电音 关"), v -> {
            robot = !robot;
            updateToggles();
            savePrefs();
            pushUpdate();
        });
        monitorToggle = makeToggle(I18n.t("耳返 关"), v -> {
            monitor = !monitor;
            updateToggles();
            savePrefs();
            pushUpdate();
        });
        toggles.addView(robotToggle, new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1);
        mlp.leftMargin = UiKit.dp(this, 6);
        toggles.addView(monitorToggle, mlp);
        presetBody.addView(toggles);

        LinearLayout toggles2 = new LinearLayout(this);
        toggles2.setOrientation(LinearLayout.HORIZONTAL);
        toggles2.setPadding(0, UiKit.dp(this, 6), 0, 0);
        agcToggle = makeToggle(I18n.t("自动增益 开"), v -> {
            autoGain = !autoGain;
            updateToggles();
            savePrefs();
            pushUpdate();
        });
        noiseToggle = makeToggle(I18n.t("降噪 开"), v -> {
            noiseSuppress = !noiseSuppress;
            updateToggles();
            savePrefs();
            pushUpdate();
        });
        toggles2.addView(agcToggle, new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1);
        nlp.leftMargin = UiKit.dp(this, 6);
        toggles2.addView(noiseToggle, nlp);
        presetBody.addView(toggles2);
        return p;
    }

    private LinearLayout targetPanel() {
        LinearLayout p = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText(I18n.t("第二步 · 注入目标"));
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        p.addView(title);

        targetText = new TextView(this);
        targetText.setTextSize(11);
        targetText.setTextColor(Tools.subTextColor(this));
        targetText.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 10));
        p.addView(targetText);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < quickPackages.size(); i++) {
            final String pkg = quickPackages.get(i);
            TextView chip = UiKit.chip(this, quickLabels.get(i), Tools.textColor(this));
            chip.setOnClickListener(v -> togglePackage(pkg));
            quickChips.add(chip);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = UiKit.dp(this, 5);
            quick.addView(chip, lp);
        }
        p.addView(quick);

        TextView more = UiKit.button(this, I18n.t("选择更多应用（支持搜索）"), false, this::showPicker);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 42));
        mlp.topMargin = UiKit.dp(this, 10);
        p.addView(more, mlp);
        return p;
    }

    private LinearLayout controlPanel() {
        LinearLayout p = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText(I18n.t("运行选项 · 录音 / 悬浮窗"));
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        p.addView(title);

        LinearLayout toggles = new LinearLayout(this);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setPadding(0, UiKit.dp(this, 10), 0, 0);
        btToggle = makeToggle(I18n.t("蓝牙收放 关"), v -> {
            bluetooth = !bluetooth;
            updateToggles();
            savePrefs();
            pushUpdate();
        });
        floatToggle = makeToggle(I18n.t("悬浮窗 关"), v -> {
            floating = !floating;
            updateToggles();
            savePrefs();
            VoiceChangerService.toggleFloat(this, floating);
        });
        toggles.addView(btToggle, new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1);
        flp.leftMargin = UiKit.dp(this, 6);
        toggles.addView(floatToggle, flp);
        p.addView(toggles);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, UiKit.dp(this, 10), 0, 0);
        recordBtn = UiKit.button(this, I18n.t("录 10 秒试听"), false, this::recordTenSeconds);
        TextView playBtn = UiKit.button(this, I18n.t("播放最近录音"), false, this::playLast);
        actions.addView(recordBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1);
        plp.leftMargin = UiKit.dp(this, 6);
        actions.addView(playBtn, plp);
        p.addView(actions);

        TextView vm = UiKit.button(this, I18n.t("打开虚拟麦克风（录音库/内放）"), false, () ->
                startActivity(new Intent(this, VirtualMicActivity.class)));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 42));
        vlp.topMargin = UiKit.dp(this, 8);
        p.addView(vm, vlp);
        return p;
    }

    private LinearLayout shizukuPanel() {
        LinearLayout p = UiKit.panel(this);
        TextView title = new TextView(this);
        title.setText(I18n.t("第一步 · Shizuku 授权"));
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        p.addView(title);

        TextView desc = new TextView(this);
        desc.setText(I18n.t("需要 Android 10+、arm64 手机，用 Shizuku（无线调试启动）授权。")
                + I18n.t("不是 root，也不刷模块；部分 ROM 的 shell 没有音频路由权限，会在这里直接提示。"));
        desc.setTextSize(11);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(UiKit.dp(this, 2), 1f);
        desc.setPadding(0, UiKit.dp(this, 6), 0, 0);
        p.addView(desc);

        authDetail = new TextView(this);
        authDetail.setText(I18n.t("通道：检测中…"));
        authDetail.setTextSize(11);
        authDetail.setTextColor(Tools.subTextColor(this));
        authDetail.setPadding(0, UiKit.dp(this, 8), 0, 0);
        p.addView(authDetail);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 42));
        rp.topMargin = UiKit.dp(this, 10);
        TextView auth = UiKit.button(this, I18n.t("授权 / 打开 Shizuku"), false, this::authShizuku);
        TextView diag = UiKit.button(this, I18n.t("一键检测 / 重新绑定"), false, this::diagnoseShizuku);
        row.addView(auth, new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1);
        dlp.leftMargin = UiKit.dp(this, 6);
        row.addView(diag, dlp);
        p.addView(row, rp);
        return p;
    }

    private LinearLayout notePanel() {
        LinearLayout p = UiKit.panel(this);
        TextView t = new TextView(this);
        t.setText(I18n.t("使用顺序：先在第一步完成 Shizuku 授权 → 第二步勾选目标 App → 第三步调普通音色或打开 RVC → 回到顶部点开始变声 → 打开微信/QQ 的语音或通话页面说话。")
                + I18n.t("目标 App 如果已经在通话中，先挂断重开，让它重新拿麦克风。\n\n")
                + I18n.t("第二版加入 RVC 本地推理：需先下载约 232MB 基础模型，再导入你有权使用的 .pth 音色。")
                + I18n.t("普通变声已做低延迟直通与 40ms 采集缓冲，原声/电音几乎无额外延迟；变调约 40–50ms。")
                + I18n.t("普通变声不再强制切通话模式，不会把游戏/微信外放切到听筒；只有蓝牙收放才切 SCO。")
                + I18n.t("RVC 延迟比普通变声高（约 0.4–0.8 秒），微信语音/游戏建议先用普通变声试链路。")
                + I18n.t("戴耳机可减少外放被麦克风二次收录。"));
        t.setTextSize(11);
        t.setTextColor(Tools.subTextColor(this));
        t.setLineSpacing(UiKit.dp(this, 2.5f), 1f);
        p.addView(t);
        return p;
    }

    private TextView makeToggle(String text, android.view.View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        t.setBackground(Tools.pillButton(this, 34, false));
        t.setOnClickListener(l);
        Tools.addPressAnimation(t);
        return t;
    }

    private void selectPreset(String id) {
        presetId = id;
        VoicePreset p = VoicePreset.byId(id);
        if (!"custom".equals(id)) pitch = p.pitch;
        robot = p.robot;
        pitchBar.setProgress((int) ((pitch - 0.5f) * 100));
        updatePitchLabel();
        updateToggles();
        refreshPresetButtons();
        savePrefs();
        pushUpdate();
    }

    private void updatePitchLabel() {
        if (pitchLabel == null) return;
        VoicePreset p = VoicePreset.byId(presetId);
        pitchLabel.setText(String.format(Locale.US, I18n.t("音高 %.2fx · %s%s"),
                pitch, I18n.t(p.name), "custom".equals(presetId) ? I18n.t("（拖动滑杆即自定义）") : ""));
    }

    private void refreshPresetButtons() {
        for (int i = 0; i < presetButtons.size() && i < VoicePreset.ALL.length; i++) {
            VoicePreset p = VoicePreset.ALL[i];
            boolean on = p.id.equals(presetId);
            TextView b = presetButtons.get(i);
            b.setBackground(on ? Tools.pillButton(this, 40, true) : Tools.pillButton(this, 40, false));
            b.setTextColor(on ? 0xFFFFFFFF : Tools.textColor(this));
        }
    }

    private void updateToggles() {
        if (robotToggle == null) return;
        robotToggle.setText(robot ? I18n.t("电音 开") : I18n.t("电音 关"));
        monitorToggle.setText(monitor ? I18n.t("耳返 开") : I18n.t("耳返 关"));
        if (agcToggle != null) agcToggle.setText(autoGain ? I18n.t("自动增益 开") : I18n.t("自动增益 关"));
        if (noiseToggle != null) noiseToggle.setText(noiseSuppress ? I18n.t("降噪 开") : I18n.t("降噪 关"));
        btToggle.setText(bluetooth ? I18n.t("蓝牙收放 开") : I18n.t("蓝牙收放 关"));
        floatToggle.setText(floating ? I18n.t("悬浮窗 开") : I18n.t("悬浮窗 关"));
        robotToggle.setBackground(robot ? Tools.pillButton(this, 34, true) : Tools.pillButton(this, 34, false));
        monitorToggle.setBackground(monitor ? Tools.pillButton(this, 34, true) : Tools.pillButton(this, 34, false));
        if (agcToggle != null) agcToggle.setBackground(autoGain ? Tools.pillButton(this, 34, true) : Tools.pillButton(this, 34, false));
        if (noiseToggle != null) noiseToggle.setBackground(noiseSuppress ? Tools.pillButton(this, 34, true) : Tools.pillButton(this, 34, false));
        btToggle.setBackground(bluetooth ? Tools.pillButton(this, 34, true) : Tools.pillButton(this, 34, false));
        floatToggle.setBackground(floating ? Tools.pillButton(this, 34, true) : Tools.pillButton(this, 34, false));
    }

    private void refreshAll() {
        updatePitchLabel();
        updateToggles();
        refreshPresetButtons();
        refreshTargets();
        if (rvcPitchBar != null) rvcPitchBar.setProgress((int) (rvcPitch + 12));
        if (rvcIndexBar != null) rvcIndexBar.setProgress((int) (rvcIndexRate * 100));
        updateRvcUi();
    }

    private void refreshTargets() {
        if (targetText == null) return;
        List<String> names = new ArrayList<>();
        for (String pkg : targetPackages) names.add(labelOf(pkg));
        targetText.setText(targetPackages.isEmpty() ? I18n.t("还没有选择目标，默认会尝试微信和 QQ")
                : I18n.t("已选 ") + targetPackages.size() + I18n.t(" 个：") + join(names));
        for (int i = 0; i < quickChips.size(); i++) {
            boolean on = targetPackages.contains(quickPackages.get(i));
            TextView c = quickChips.get(i);
            c.setText(quickLabels.get(i) + (on ? " ✓" : ""));
            c.setBackground(Tools.tintPill(this, on ? Tools.accentColor(this) : Tools.subTextColor(this), 12));
            c.setTextColor(on ? 0xFFFFFFFF : Tools.textColor(this));
        }
    }

    private void togglePackage(String pkg) {
        if (targetPackages.contains(pkg)) targetPackages.remove(pkg);
        else targetPackages.add(pkg);
        refreshTargets();
        savePrefs();
        pushUpdate();
    }

    private void showPicker() {
        VoiceAppPicker.show(this, targetPackages, pkgs -> {
            targetPackages.clear();
            targetPackages.addAll(pkgs);
            refreshTargets();
            savePrefs();
            pushUpdate();
        });
    }

    private void toggleSession() {
        if (VoiceState.running || VoiceState.starting) {
            VoiceChangerService.stop(this);
            return;
        }
        if (rvcEnabled) {
            if (Build.VERSION.SDK_INT < 29) { toast(I18n.t("RVC 音色需要 Android 10 及以上")); return; }
            if (!RvcAssets.ready(this)) { toast(I18n.t("请先下载或导入 RVC 基础模型")); return; }
            if (currentRvcModel() == null) { toast(I18n.t("请先选择 RVC 音色模型")); return; }
        }
        if (targetPackages.isEmpty()) {
            toast(I18n.t("请先选择要注入的目标应用"));
            return;
        }
        if (resolveUids().length == 0) {
            toast(I18n.t("系统读不到已选目标，请在“选择更多应用”里重新勾选"));
            return;
        }
        if (!hasMic()) {
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && bluetooth
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
            return;
        }
        if (floating && !Settings.canDrawOverlays(this)) {
            pendingStart = true;
            toast(I18n.t("请先允许 IK 显示在其他应用上层，再回来开始"));
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        // 不在这里用 isConnected 直接拦死：App 后启动时可能错过 Shizuku 的 binder 广播，
        // 后台 preflight 会主动从 provider 拉一次，再决定是未运行还是未授权。
        preflightThenStart();
    }

    private void preflightThenStart() {
        if (preflighting) return;
        preflighting = true;
        if (startBtn != null) {
            startBtn.setEnabled(false);
            startBtn.setText(I18n.t("正在校验授权…"));
        }
        if (statusText != null) {
            statusText.setTextColor(Tools.textColor(this));
            statusText.setText(I18n.t("正在校验 Shizuku 授权与注入通道，请稍候…"));
        }
        new Thread(() -> {
            int auth = ShizukuManager.AUTH_NOT_ATTACHED;
            String error = "";
            try {
                auth = ShizukuManager.ensureAuthorized(this);
            } catch (Throwable t) {
                error = t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : "：" + t.getMessage());
            }
            final int result = auth;
            final String err = error;
            main.post(() -> {
                preflighting = false;
                if (isFinishing() || isDestroyed()) return;
                if (startBtn != null) {
                    startBtn.setEnabled(true);
                    startBtn.setText(VoiceState.running || VoiceState.starting ? I18n.t("停止变声") : I18n.t("开始变声"));
                }
                if (result == ShizukuManager.AUTH_OK) {
                    VoiceState.error = "";
                    VoiceState.message = I18n.t("授权通过，正在启动注入通道…");
                    VoiceChangerService.start(this, buildConfig());
                    return;
                }
                if (result == ShizukuManager.AUTH_DENIED) {
                    try { ShizukuManager.requestPermission(this); } catch (Throwable ignored) {}
                }
                String msg = ShizukuManager.authMessage(result);
                if (!err.isEmpty()) msg += I18n.t("\n\n底层错误：") + err;
                VoiceState.error = msg;
                VoiceState.message = msg;
                VoiceState.notifyAllListeners();
                showAuthFixDialog(msg, result);
            });
        }, "ik-voice-preflight").start();
    }

    private void showAuthFixDialog(String msg, int auth) {
        if (isFinishing() || isDestroyed()) return;
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(I18n.t("Shizuku 注入通道没准备好"))
                .setMessage(msg)
                .setPositiveButton(I18n.t("重新绑定"), (d, w) -> {
                    ShizukuManager.invalidateAuthCache();
                    ShizukuManager.invalidateSourceCache();
                    preflightThenStart();
                })
                .setNegativeButton(I18n.t("打开 Shizuku"), (d, w) -> authShizuku());
        if (auth == ShizukuManager.AUTH_DENIED) {
            b.setNeutralButton(I18n.t("申请授权"), (d, w) -> ShizukuManager.requestPermission(this));
        }
        b.show();
    }

    /** 一键诊断：把安装、权限声明、binder、attach、授权、通道来源逐项列出来。 */
    private void diagnoseShizuku() {
        toast(I18n.t("正在检测 Shizuku 通道…"));
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            try {
                boolean installed = ShizukuManager.isShizukuInstalled(this);
                sb.append(installed ? I18n.t("✓ 已安装 Shizuku") : I18n.t("✗ 没有安装 Shizuku")).append('\n');
                sb.append(ShizukuManager.isClientPermissionDeclared(this)
                        ? I18n.t("✓ 已声明 API_V23 权限") : I18n.t("✗ Manifest 缺少 API_V23 权限")).append('\n');
                boolean connected = ShizukuManager.isConnected();
                sb.append(connected ? I18n.t("✓ binder 已连通") : I18n.t("✗ binder 未连通")).append('\n');
                sb.append(ShizukuManager.isReady()
                        ? I18n.t("✓ 已建立 client record") : I18n.t("· client record 未确认，准备重绑")).append('\n');
                boolean authorized = ShizukuManager.isAuthorized();
                sb.append(authorized ? I18n.t("✓ 服务端已授权") : I18n.t("· 服务端未授权")).append('\n');
                int auth = ShizukuManager.ensureAuthorized(this);
                sb.append(I18n.t("\n修复结果：")).append(auth == ShizukuManager.AUTH_OK
                        ? I18n.t("通道可用") : ShizukuManager.authMessage(auth)).append('\n');
                // 5.5.143：注入进程现状直接列出来，省得用户猜是"没拉起"还是"起了没回执"
                try {
                    sb.append(I18n.t("注入进程：")).append(ShizukuManager.voiceUserServiceAlive(this) ? I18n.t("在") : I18n.t("不在")).append('\n');
                } catch (Throwable ignored) {}
                if (auth == ShizukuManager.AUTH_OK) {
                    boolean reset = com.roomarchive.server.voice.VoiceChangerService.resetInject(this);
                    sb.append(I18n.t("注入通道：")).append(reset ? I18n.t("已要求重置（杀掉旧进程重新绑定）") : I18n.t("当前没有在跑的注入通道")).append('\n');
                }
                String source = ShizukuManager.sourceLabel(this);
                int ver = ShizukuManager.getServiceVersion();
                sb.append(I18n.t("通道来源：")).append(source.isEmpty() ? I18n.t("未识别") : source).append('\n');
                sb.append(I18n.t("服务端版本：")).append(ver < 0 ? I18n.t("未知") : String.valueOf(ver)).append('\n');
                sb.append("binder ready：").append(ShizukuManager.isReady() ? I18n.t("是") : I18n.t("否")).append('\n');
                sb.append(I18n.t("当前授权：")).append(ShizukuManager.isAuthorized() ? I18n.t("已授权") : I18n.t("未授权"));
            } catch (Throwable t) {
                sb.append(I18n.t("\n检测异常：")).append(t.getClass().getSimpleName())
                        .append(t.getMessage() == null ? "" : "：" + t.getMessage());
            }
            final String text = sb.toString();
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                TextView tv = new TextView(this);
                tv.setText(text);
                tv.setTextSize(13);
                tv.setTextColor(Tools.textColor(this));
                tv.setLineSpacing(UiKit.dp(this, 3), 1f);
                tv.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 12),
                        UiKit.dp(this, 18), UiKit.dp(this, 12));
                ScrollView sv = new ScrollView(this);
                sv.addView(tv);
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                        .setTitle(I18n.t("Shizuku 通道诊断"))
                        .setView(sv)
                        .setPositiveButton(I18n.t("重新绑定"), (d, w) -> {
                            ShizukuManager.invalidateAuthCache();
                            ShizukuManager.invalidateSourceCache();
                            preflightThenStart();
                        })
                        .setNegativeButton(I18n.t("关闭"), null);
                if (text.contains("✗")) {
                    b.setNeutralButton(I18n.t("打开 Shizuku"), (d, w) -> authShizuku());
                }
                b.show();
                refreshState();
            });
        }, "ik-voice-diagnose").start();
    }

    private VoiceConfig buildConfig() {
        VoiceConfig c = new VoiceConfig();
        c.presetId = presetId;
        c.pitch = pitch;
        c.robot = robot;
        c.autoGain = autoGain;
        c.noiseSuppress = noiseSuppress;
        c.monitor = monitor;
        c.bluetooth = bluetooth;
        c.floating = floating;
        c.rvcEnabled = rvcEnabled;
        c.rvcModelId = rvcModelId;
        c.rvcModelName = rvcModelName;
        c.rvcPitch = rvcPitch;
        c.rvcIndexRate = rvcIndexRate;
        c.targetUids = resolveUids();
        return c;
    }

    private int[] resolveUids() {
        return VoiceAppPicker.resolveUids(this, targetPackages);
    }

    private void pushUpdate() {
        if (VoiceState.running || VoiceState.starting) {
            VoiceChangerService.update(this, buildConfig());
        }
    }

    private void authShizuku() {
        if (!ShizukuManager.isShizukuInstalled(this)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(ShizukuManager.SHIZUKU_DOWNLOAD_URL)));
            } catch (Throwable ignored) {}
            toast(I18n.t("没有安装 Shizuku，请先安装并无线调试启动"));
            return;
        }
        if (ShizukuManager.isConnected() && ShizukuManager.isAuthorized() && ShizukuManager.isReady()) {
            toast(I18n.t("Shizuku 已连接且已授权，注入通道可用"));
            return;
        }
        if (ShizukuManager.isConnected()) {
            if (ShizukuManager.isAuthorized()) {
                diagnoseShizuku();
            } else {
                ShizukuManager.requestPermission(this);
                toast(I18n.t("已发起授权，请在 Shizuku 弹窗点允许"));
            }
        } else {
            ShizukuManager.openShizuku(this);
            toast(I18n.t("请先在 Shizuku 里用无线调试启动服务"));
        }
    }

    private void recordTenSeconds() {
        if (!VoiceState.running) {
            toast(I18n.t("请先开始变声，再录试听"));
            return;
        }
        Intent i = new Intent(this, VoiceChangerService.class)
                .setAction(VoiceChangerService.ACTION_RECORD)
                .putExtra(VoiceChangerService.EXTRA_SECONDS, 10);
        startService(i);
        toast(I18n.t("正在录 10 秒变声后的声音"));
    }

    private void playLast() {
        String path = VoiceState.lastRecordPath;
        if (path == null || path.isEmpty() || !new File(path).isFile()) {
            toast(I18n.t("还没有录音，先开始变声并录 10 秒"));
            return;
        }
        try {
            releasePlayer();
            MediaPlayer mp = new MediaPlayer();
            player = mp;
            mp.setDataSource(path);
            mp.setOnCompletionListener(m -> {
                if (player == m) player = null;
                try { m.release(); } catch (Throwable ignored) {}
            });
            mp.prepare();
            mp.start();
            toast(I18n.t("播放最近录音"));
        } catch (Throwable t) {
            releasePlayer();
            toast(I18n.t("播放失败：") + t.getMessage());
        }
    }

    private void refreshState() {
        boolean connected = false, authorized = false, ready = false;
        try {
            connected = ShizukuManager.isConnected();
            ready = connected && ShizukuManager.isReady();
            authorized = connected && ShizukuManager.isAuthorized();
        } catch (Throwable ignored) {}
        if (shizukuChip != null) {
            String chip = !connected ? I18n.t("Shizuku 未运行")
                    : (authorized && ready ? I18n.t("Shizuku 已授权")
                    : (authorized ? I18n.t("授权待绑定") : I18n.t("Shizuku 待授权")));
            shizukuChip.setText(chip);
            shizukuChip.setBackground(Tools.tintPill(this,
                    authorized && ready ? 0xFF16A34A
                            : (connected ? 0xFFF59E0B : 0xFFEF4444), 12));
        }
        if (authDetail != null) {
            String source = "";
            try { source = ShizukuManager.sourceLabel(this); } catch (Throwable ignored) {}
            int ver = -1;
            try { ver = ShizukuManager.getServiceVersion(); } catch (Throwable ignored) {}
            String text;
            if (!connected) text = I18n.t("通道：Shizuku 未运行");
            else if (!authorized) text = I18n.t("通道：已连接，等待授权") + (source.isEmpty() ? "" : " · " + source);
            else if (!ready) text = I18n.t("通道：授权已记录，client record 未绑定，点右侧一键检测");
            else text = I18n.t("通道：") + (source.isEmpty() ? "Shizuku" : source)
                    + (ver > 0 ? I18n.t(" · 服务端 v") + ver : "") + I18n.t(" · 注入可用");
            authDetail.setText(text);
            authDetail.setTextColor(ready ? 0xFF16A34A : Tools.subTextColor(this));
        }
        if (injectChip != null) {
            injectChip.setText(VoiceState.running ? I18n.t("注入运行中") : (VoiceState.starting ? I18n.t("注入启动中") : I18n.t("注入未启动")));
            injectChip.setBackground(Tools.tintPill(this,
                    VoiceState.running ? 0xFF16A34A : Tools.subTextColor(this), 12));
        }
        if (statusText != null) {
            String msg = VoiceState.message == null ? "" : I18n.t(VoiceState.message);
            if (VoiceState.error != null && !VoiceState.error.isEmpty()) msg = VoiceState.error;
            statusText.setText(msg);
            statusText.setTextColor(VoiceState.error != null && !VoiceState.error.isEmpty()
                    ? 0xFFFF6B6B : Tools.textColor(this));
        }
        if (levelBar != null) levelBar.setProgress((int) (VoiceState.level * 100));
        if (startBtn != null) startBtn.setText(VoiceState.running || VoiceState.starting ? I18n.t("停止变声") : I18n.t("开始变声"));
        if (recordBtn != null) {
            recordBtn.setText(VoiceState.lastRecordPath != null && !VoiceState.lastRecordPath.isEmpty()
                    ? I18n.t("再录 10 秒") : I18n.t("录 10 秒试听"));
        }
        updateRvcUi();
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_RVC_PTH) importRvcModel(uri);
        else if (req == REQ_RVC_INDEX) importRvcIndex(uri);
        else if (req == REQ_RVC_BASE) importRvcBase(uri);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_BT && r != null && r.length > 0
                && r[0] != PackageManager.PERMISSION_GRANTED) {
            bluetooth = false;
            updateToggles();
            savePrefs();
        }
        if (code == REQ_MIC || code == REQ_BT || code == REQ_NOTIF) {
            if (pendingStart && hasMic()) {
                pendingStart = false;
                main.postDelayed(this::toggleSession, 200);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        VoiceState.addListener(stateListener);
        main.removeCallbacks(ticker);
        main.post(ticker);
        refreshState();
    }

    @Override
    protected void onPause() {
        VoiceState.removeListener(stateListener);
        main.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(ticker);
        releasePlayer();
        super.onDestroy();
    }

    private void releasePlayer() {
        MediaPlayer mp = player;
        player = null;
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignored) {}
            try { mp.release(); } catch (Throwable ignored) {}
        }
    }

    private void loadPrefs() {
        presetId = sp.getString(KEY_PRESET, "original");
        pitch = sp.getFloat(KEY_PITCH, VoicePreset.byId(presetId).pitch);
        robot = sp.getBoolean(KEY_ROBOT, VoicePreset.byId(presetId).robot);
        autoGain = sp.getBoolean(KEY_AUTO_GAIN, true);
        noiseSuppress = sp.getBoolean(KEY_NOISE, true);
        monitor = sp.getBoolean(KEY_MONITOR, false);
        bluetooth = sp.getBoolean(KEY_BLUETOOTH, false);
        floating = sp.getBoolean(KEY_FLOAT, false);
        rvcEnabled = sp.getBoolean(KEY_RVC, false);
        rvcModelId = sp.getString(KEY_RVC_MODEL, "");
        rvcModelName = sp.getString(KEY_RVC_MODEL_NAME, "");
        rvcPitch = sp.getFloat(KEY_RVC_PITCH, 0f);
        rvcIndexRate = sp.getFloat(KEY_RVC_INDEX, 0.3f);
        String saved = sp.getString(KEY_TARGETS, "");
        targetPackages.clear();
        if (saved != null && !saved.isEmpty()) {
            for (String s : saved.split(",")) if (!s.trim().isEmpty()) targetPackages.add(s.trim());
        } else {
            for (String pkg : quickPackages) {
                if (installed(pkg)) targetPackages.add(pkg);
            }
        }
    }

    private void savePrefs() {
        sp.edit()
                .putString(KEY_PRESET, presetId)
                .putFloat(KEY_PITCH, pitch)
                .putBoolean(KEY_ROBOT, robot)
                .putBoolean(KEY_AUTO_GAIN, autoGain)
                .putBoolean(KEY_NOISE, noiseSuppress)
                .putBoolean(KEY_MONITOR, monitor)
                .putBoolean(KEY_BLUETOOTH, bluetooth)
                .putBoolean(KEY_FLOAT, floating)
                .putBoolean(KEY_RVC, rvcEnabled)
                .putString(KEY_RVC_MODEL, rvcModelId)
                .putString(KEY_RVC_MODEL_NAME, rvcModelName)
                .putFloat(KEY_RVC_PITCH, rvcPitch)
                .putFloat(KEY_RVC_INDEX, rvcIndexRate)
                .putString(KEY_TARGETS, TextUtils.join(",", targetPackages))
                .apply();
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private String labelOf(String pkg) {
        try {
            return getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
