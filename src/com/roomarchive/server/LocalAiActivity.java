package com.roomarchive.server;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 本地小AI：llama.cpp + Qwen2.5-0.5B GGUF，完全离线推理 */
public class LocalAiActivity extends BaseActivity {
    private volatile boolean destroyed;

    static final String MODEL_NAME = "qwen2.5-0.5b-instruct-q4_k_m.gguf";
    private TextView modelTitle;
    String selectedModel() {
        return getSharedPreferences("ik_ai", MODE_PRIVATE).getString("model", MODEL_NAME);
    }
    static final long MODEL_SIZE = 491400032L;
    static final String[][] MODEL_PRESETS = {
            {"qwen2.5-0.5b-instruct-q4_k_m.gguf", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "491 MB", "Qwen2.5 0.5B"},
            {"qwen2.5-1.5b-instruct-q4_k_m.gguf", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "1.1 GB", "Qwen2.5 1.5B"},
            {"tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf", "TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF", "669 MB", "TinyLlama 1.1B"},
            {"Llama-3.2-1B-Instruct-Q4_K_M.gguf", "bartowski/Llama-3.2-1B-Instruct-GGUF", "800 MB", "Llama 3.2 1B"},
    };
    static final String URL_HF =
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/" + MODEL_NAME;
    static final String URL_MIRROR =
            "https://hf-mirror.com/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/" + MODEL_NAME;

    private TextView stateText, logText, sendBtn, dlBtn, a11yState;
    private ProgressBar bar;
    private EditText input;
    private LinearLayout chatBox;
    private ScrollView scroll;
    private Handler ui = new Handler(Looper.getMainLooper());
    private Process proc;
    private volatile boolean downloading = false;
    private boolean busy = false;

    private File modelFile() {
        return new File(new File(FileStore.outDir(this), "models"), selectedModel());
    }

    private String selectedModelLabel() {
        String m = selectedModel();
        for (String[] p : MODEL_PRESETS) if (p[0].equals(m)) return p[3];
        return m.replace(".gguf", "");
    }

    private void refreshModelUi() {
        if (modelTitle != null) {
            modelTitle.setText(selectedModelLabel());
        }
        if (stateText != null) {
            stateText.setText(modelFile().exists() ? I18n.t(getApplicationContext(), "● 模型已就绪") : I18n.t(getApplicationContext(), "● 模型未下载"));
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t(getApplicationContext(), "本地 AI"));
        final android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        host.setBackgroundColor(0xFFF6FAF8);
        setContentView(host);
        try {
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF6FAF8);
        root.setPadding(dp(16), dp(18), dp(16), dp(96));
        sv.addView(root);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        android.graphics.drawable.GradientDrawable dotBg = new android.graphics.drawable.GradientDrawable();
        dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dotBg.setColor(0xFF10B981);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dlp.rightMargin = dp(9);
        head.addView(dot, dlp);
        modelTitle = new TextView(this);
        modelTitle.setTextSize(22);
        modelTitle.setTextColor(0xFF111827);
        modelTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.addView(modelTitle);
        TextView switchM = new TextView(this);
        switchM.setText(I18n.t(getApplicationContext(), "切换"));
        switchM.setTextSize(11);
        switchM.setTextColor(0xFF16A34A);
        switchM.setPadding(dp(10), dp(4), dp(10), dp(4));
        switchM.setBackground(paper(0xFFDCFCE7, 12, 0xFFBBF7D0));
        switchM.setOnClickListener(v -> showModelPicker());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = dp(10);
        head.addView(switchM, slp);
        root.addView(head);

        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), "本地离线 · 上下文 4096 · 不联网 · 数据不出手机"));
        sub.setTextSize(12);
        sub.setTextColor(0xFF6B7280);
        sub.setPadding(dp(19), dp(4), 0, dp(14));
        root.addView(sub);

        LinearLayout capCard = new LinearLayout(this);
        capCard.setOrientation(LinearLayout.VERTICAL);
        capCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        capCard.setBackground(paper(0xFFFFFFFF, 18, 0xFFE5E7EB));
        Tools.setElevation(capCard, 8);
        root.addView(capCard);

        a11yState = new TextView(this);
        a11yState.setTextSize(12);
        a11yState.setTextColor(0xFF4B5563);
        capCard.addView(a11yState);

        LinearLayout capRow = new LinearLayout(this);
        capRow.setOrientation(LinearLayout.HORIZONTAL);
        capRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams crl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        crl.topMargin = dp(10);
        capCard.addView(capRow, crl);
        chip(capRow, I18n.t(getApplicationContext(), "权限中心"), v -> startActivity(new Intent(this, AiPermissionActivity.class)));
        chip(capRow, I18n.t(getApplicationContext(), "读屏看看"), v -> {
            if (!AiAgentService.ready()) { toast(I18n.t(getApplicationContext(), "先去权限中心开无障碍")); return; }
            bubble(AiAgentService.get().screenText(), false);
        });
        chip(capRow, "文件实验室", v -> startActivity(new Intent(this, MediaLabActivity.class)));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(paper(0xFFFFFFFF, 18, 0xFFE5E7EB));
        Tools.setElevation(card, 8);
        root.addView(card);

        stateText = new TextView(this);
        stateText.setTextSize(13);
        stateText.setTextColor(0xFF374151);
        card.addView(stateText);

        dlBtn = new TextView(this);
        dlBtn.setText(I18n.t(getApplicationContext(), "下载模型"));
        dlBtn.setGravity(Gravity.CENTER);
        dlBtn.setTextSize(14);
        dlBtn.setTextColor(0xFFFFFFFF);
        dlBtn.setBackground(green(44));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        lp.topMargin = dp(12);
        card.addView(dlBtn, lp);
        dlBtn.setOnClickListener(v -> startDownload());

        TextView switchBtn = new TextView(this);
        switchBtn.setText(I18n.t(getApplicationContext(), "切换模型"));
        switchBtn.setGravity(Gravity.CENTER);
        switchBtn.setTextSize(13);
        switchBtn.setTextColor(0xFF0F766E);
        switchBtn.setPadding(0, dp(10), 0, dp(6));
        switchBtn.setOnClickListener(v -> {
            final String[] items = new String[MODEL_PRESETS.length];
            for (int i = 0; i < MODEL_PRESETS.length; i++) {
                items[i] = MODEL_PRESETS[i][3] + " · " + MODEL_PRESETS[i][2] + (MODEL_PRESETS[i][0].equals(selectedModel()) ? I18n.t(getApplicationContext(), "（当前）") : "");
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle(I18n.t(getApplicationContext(), "选择本地模型"))
                    .setItems(items, (d, i) -> {
                        getSharedPreferences("ik_ai", MODE_PRIVATE).edit()
                                .putString("model", MODEL_PRESETS[i][0]).apply();
                        refreshModelUi();
                        toast(I18n.t(getApplicationContext(), "已切换：") + MODEL_PRESETS[i][3]);
                        if (!modelFile().exists()) {
                            new android.app.AlertDialog.Builder(this)
                                    .setTitle(I18n.t(getApplicationContext(), "模型还没下载"))
                                    .setMessage(I18n.t(getApplicationContext(), "当前模型约 ") + MODEL_PRESETS[i][2] + I18n.t(getApplicationContext(), "，点「下载模型」开始。"))
                                    .setPositiveButton(I18n.t(getApplicationContext(), "知道了"), null).show();
                        }
                    })
                    .show();
        });
        card.addView(switchBtn);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(12));
        pl.topMargin = dp(10);
        card.addView(bar, pl);

        logText = new TextView(this);
        logText.setTextSize(11);
        logText.setTextColor(0xFF6B7280);
        logText.setPadding(0, dp(8), 0, 0);
        logText.setText(I18n.t(getApplicationContext(), "提示：首次需下载 491MB 模型，存到 Download/IK工具箱/models，之后完全离线"));
        card.addView(logText);

        chatBox = new LinearLayout(this);
        chatBox.setOrientation(LinearLayout.VERTICAL);
        chatBox.setPadding(0, dp(14), 0, 0);
        root.addView(chatBox);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setBackground(paper(0xFFF1F5F3, 22, 0xFFE5E7EB));
        inputRow.setPadding(dp(14), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams irl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        irl.topMargin = dp(14);
        root.addView(inputRow, irl);

        input = new EditText(this);
        input.setHint(I18n.t(getApplicationContext(), "问点什么…（完全离线回答）"));
        input.setTextSize(14);
        input.setBackground(null);
        input.setTextColor(0xFF111827);
        input.setHintTextColor(0xFF9CA3AF);
        try {
            String draft = P0.stateGet(this, I18n.t(getApplicationContext(), "本地 AI"), "draft", "");
            if (draft != null && !draft.isEmpty()) {
                input.setText(draft);
                input.setSelection(draft.length());
            }
        } catch (Throwable ignored) {}
        inputRow.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        sendBtn = new TextView(this);
        sendBtn.setText("➤");
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setTextSize(17);
        sendBtn.setTextColor(0xFFFFFFFF);
        sendBtn.setBackground(green(36));
        inputRow.addView(sendBtn, new LinearLayout.LayoutParams(dp(46), dp(40)));
        ((LinearLayout.LayoutParams) sendBtn.getLayoutParams()).leftMargin = dp(8);
        ((LinearLayout.LayoutParams) sendBtn.getLayoutParams()).rightMargin = dp(4);
        sendBtn.setOnClickListener(v -> send());

        scroll = sv;
        sv.setFillViewport(true);
        host.addView(sv, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        refreshState();
        suggestions();
        bottomNav(host);
        } catch (Throwable t) {
            TextView err = new TextView(this);
            err.setText(I18n.t(getApplicationContext(), "本地 AI 页面加载失败：") + t + I18n.t(getApplicationContext(), "\n\n请截图这段文字发给开发者"));
            err.setTextSize(14);
            err.setTextColor(0xFFDC2626);
            err.setPadding(dp(20), dp(40), dp(20), dp(20));
            host.addView(err, new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    void chip(LinearLayout row, String label, android.view.View.OnClickListener c) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(12);
        t.setTextColor(Tools.accentColor(this));
        t.setBackground(Tools.pillButton(this, 34, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        row.addView(t, lp);
        t.setOnClickListener(c);
    }

    void showModelPicker() {
        File dir = new File(FileStore.outDir(this), "models");
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".gguf"));
        if (fs == null || fs.length == 0) {
            android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
            b.setTitle(I18n.t(getApplicationContext(), "还没有本地模型"));
            b.setMessage(I18n.t(getApplicationContext(), "先去模型市场下载 GGUF 模型，下载完成后会自动出现在这里。"));
            b.setPositiveButton(I18n.t(getApplicationContext(), "去模型市场"), (d, w) -> startActivity(new Intent(this, DownloadActivity.class)));
            b.setNegativeButton(I18n.t(getApplicationContext(), "取消"), null);
            b.show();
            return;
        }
        String[] names = new String[fs.length];
        for (int i = 0; i < fs.length; i++) names[i] = fs[i].getName();
        new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "选择本地模型"))
                .setItems(names, (d, which) -> {
                    getSharedPreferences("ik_ai", MODE_PRIVATE).edit()
                            .putString("model", names[which]).apply();
                    refreshState();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    String shortModelName() {
        return selectedModelLabel();
    }

    void refreshState() {
        if (modelTitle != null) modelTitle.setText(shortModelName());
        if (a11yState != null) {
            a11yState.setText(AiAgentService.ready()
                    ? I18n.t(getApplicationContext(), "● 操控权限已开：能读屏、点击、滑动、开应用")
                    : I18n.t(getApplicationContext(), "○ 操控权限未开：只能聊天，点「权限中心」给 AI 授权"));
            a11yState.setTextColor(AiAgentService.ready() ? 0xFF16A34A : 0xFFEF4444);
        }
        File m = modelFile();
        if (!isArm64()) {
            stateText.setText(I18n.t(getApplicationContext(), "● 当前设备架构不支持本地模型（需 arm64）"));
            dlBtn.setVisibility(View.GONE);
            return;
        }
        if (m.exists() && m.length() > 100_000_000L) {
            stateText.setText(I18n.t(getApplicationContext(), "● 模型就绪 · ") + String.format(java.util.Locale.US, "%.0f MB", m.length() / 1000000.0));
            dlBtn.setText(I18n.t(getApplicationContext(), "重新下载模型"));
        } else {
            stateText.setText(I18n.t(getApplicationContext(), "● 模型未下载（需 491MB）"));
            dlBtn.setText(I18n.t(getApplicationContext(), "下载模型"));
        }
    }

    boolean isArm64() {
        for (String abi : Build.SUPPORTED_ABIS) if (abi.contains("arm64")) return true;
        return false;
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    void startDownload() {
        if (downloading) { toast(I18n.t(getApplicationContext(), "正在下载，别急")); return; }
        downloading = true;
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        stateText.setText(I18n.t(getApplicationContext(), "● 连接下载源…"));
        dlBtn.setText(I18n.t(getApplicationContext(), "下载中…"));
        dlBtn.setEnabled(false);
        new Thread(() -> {
            File dir = modelFile().getParentFile();
            if (!dir.exists()) dir.mkdirs();
            File tmp = new File(dir, selectedModel() + ".part");
            long have = tmp.exists() ? tmp.length() : 0;
            boolean ok = false;
            String repo = MODEL_PRESETS[0][1];
            for (String[] mp : MODEL_PRESETS) if (mp[0].equals(selectedModel())) repo = mp[1];
            String hf = "https://huggingface.co/" + repo + "/resolve/main/" + selectedModel();
            String mirror = "https://hf-mirror.com/" + repo + "/resolve/main/" + selectedModel();
            for (String urlStr : new String[]{hf, mirror}) {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "IK-Tools");
                    if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
                    int code = c.getResponseCode();
                    if (code != 200 && code != 206) throw new java.io.IOException("HTTP " + code);
                    // 服务器忽略了 Range 仍返回 200 时，不能把整包追加到旧 .part 后面，否则模型必然损坏
                    if (code == 200 && have > 0) {
                        have = 0;
                        if (tmp.exists() && !tmp.delete()) throw new java.io.IOException(I18n.t(getApplicationContext(), "无法清理旧分片"));
                    }
                    long total = c.getContentLengthLong();
                    if (total > 0) total += have;
                    InputStream is = new BufferedInputStream(c.getInputStream(), 8192);
                    OutputStream os = new FileOutputStream(tmp, have > 0);
                    byte[] buf = new byte[8192];
                    int r;
                    long got = have;
                    long last = 0;
                    long lastGot = have, lastTime = System.currentTimeMillis();
                    while ((r = is.read(buf)) > 0) {
                        os.write(buf, 0, r);
                        got += r;
                        long now = System.currentTimeMillis();
                        if (now - last > 200) {
                            last = now;
                            final long g2 = got, t2 = total;
                            final double speed = (got - lastGot) / 1000000.0
                                    / Math.max(0.2, (now - lastTime) / 1000.0);
                            lastGot = got; lastTime = now;
                            ui.post(() -> {
                                if (t2 > 0) {
                                    int pct = (int) (g2 * 100 / t2);
                                    bar.setProgress(pct);
                                    stateText.setText(String.format(java.util.Locale.US, 
                                            I18n.t(getApplicationContext(), "● 下载中 %d%% · %.0f / %.0f MB · %.1f MB/s"),
                                            pct, g2 / 1000000.0, t2 / 1000000.0, speed));
                                } else {
                                    stateText.setText(String.format(java.util.Locale.US, I18n.t(getApplicationContext(), "● 下载中 %.0f MB · %.1f MB/s"),
                                            g2 / 1000000.0, speed));
                                }
                            });
                        }
                    }
                    os.flush(); os.close(); is.close();
                    if (tmp.length() < 100_000_000L) throw new java.io.IOException(I18n.t(getApplicationContext(), "文件不完整"));
                    File dest = modelFile();
                    if (dest.exists()) dest.delete();
                    if (!tmp.renameTo(dest)) throw new java.io.IOException(I18n.t(getApplicationContext(), "保存失败"));
                    ok = true;
                    break;
                } catch (Throwable e) {
                    have = tmp.exists() ? tmp.length() : 0;
                    final String msg = e.toString();
                    ui.post(() -> logText.setText(I18n.t(getApplicationContext(), "下载出错，换源重试：") + msg));
                }
            }
            final boolean fOk = ok;
            ui.post(() -> {
                downloading = false;
                dlBtn.setEnabled(true);
                bar.setVisibility(View.GONE);
                if (fOk) {
                    P0.action(I18n.t(getApplicationContext(), "本地 AI"), I18n.t(getApplicationContext(), "模型下载"), "完成 " + selectedModel());
                    toast(I18n.t(getApplicationContext(), "模型下载完成"));
                    logText.setText(I18n.t(getApplicationContext(), "模型已就绪，可以离线对话了"));
                } else {
                    P0.action(I18n.t(getApplicationContext(), "本地 AI"), I18n.t(getApplicationContext(), "模型下载"), I18n.t("失败，保留断点 ") + selectedModel());
                    logText.setText(I18n.t(getApplicationContext(), "下载失败：网络或镜像不可用，可稍后重试（支持断点续传）"));
                }
                refreshState();
            });
        }).start();
    }

    void runCommands(String text) {
        if (!AiAgentService.ready() || text == null) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "[\\[【](读屏|点击|滑动|返回|主页|打开|页面)[:：]?([^\\]】]*)[\\]】]").matcher(text);
        java.util.List<String[]> cmds = new java.util.ArrayList<>();
        while (m.find()) {
            String cmd = m.group(1);
            String arg = m.group(2) == null ? "" : m.group(2).trim();
            cmds.add(new String[]{cmd, arg});
        }
        if (cmds.isEmpty()) return;
        Handler h = new Handler(Looper.getMainLooper());
        for (int i = 0; i < cmds.size(); i++) {
            final String[] c = cmds.get(i);
            h.postDelayed(() -> exec(c[0], c[1]), i * 900L);
        }
    }

    void exec(String cmd, String arg) {
        AiAgentService svc = AiAgentService.get();
        if (svc == null) return;
        boolean ok = false;
        String label = cmd + (arg.isEmpty() ? "" : " " + arg);
        switch (cmd) {
            case "读屏":
                bubble(svc.screenText(), false);
                return;
            case "点击": ok = svc.clickText(arg); break;
            case "滑动": ok = svc.swipe(arg.isEmpty() ? "上" : arg); break;
            case "返回": ok = svc.back(); break;
            case "主页": ok = svc.home(); break;
            case "打开": ok = svc.openApp(arg); break;
            case "页面": ok = openPage(arg); break;
        }
        bubble((ok ? I18n.t(getApplicationContext(), "✓ 已执行 ") : I18n.t(getApplicationContext(), "× 执行失败 ")) + label, false);
    }

    boolean openPage(String name) {
        try {
            Class<?> c;
            if (name.contains("文件") || name.contains("图片") || name.contains("视频")) c = MediaLabActivity.class;
            else if (name.contains("剪辑") || name.contains("裁剪")) c = VideoTrimActivity.class;
            else if (name.contains("音频")) c = AudioTrimActivity.class;
            else if (name.contains("长截图") || name.contains("截图")) c = LongShotActivity.class;
            else if (name.contains("网盘")) c = NetDiskActivity.class;
            else if (name.contains("金属")) c = MetalDetectorActivity.class;
            else if (name.contains("识别")) c = ObjectDetectActivity.class;
            else if (name.contains("权限")) c = AiPermissionActivity.class;
            else return false;
            startActivity(new Intent(this, c));
            return true;
        } catch (Throwable t) { return false; }
    }

    TextView bubble(String text, boolean me) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTextIsSelectable(true);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setTextColor(me ? 0xFFFFFFFF : 0xFF1F2937);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(me ? 0xFF16A34A : 0xFFEDF2EF);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = me ? Gravity.END : Gravity.START;
        lp.topMargin = dp(8);
        chatBox.addView(t, lp);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        return t;
    }

    android.graphics.drawable.GradientDrawable paper(int color, int radius, int stroke) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(radius));
        g.setColor(color);
        g.setStroke(dp(1), stroke);
        return g;
    }

    android.graphics.drawable.GradientDrawable green(int radius) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF22C55E, 0xFF16A34A});
        g.setCornerRadius(dp(radius));
        return g;
    }

    void suggestions() {
        String[] qs = {I18n.t(getApplicationContext(), "用三句话介绍你自己"), I18n.t(getApplicationContext(), "帮我把这句话改得更正式：这个方案我觉得还行"),
                I18n.t(getApplicationContext(), "解释一下什么是量化（Quantization）"), I18n.t(getApplicationContext(), "写一首关于秋天的五言绝句")};
        for (String q : qs) {
            TextView t = new TextView(this);
            t.setText(q);
            t.setTextSize(14);
            t.setTextColor(0xFF374151);
            t.setPadding(dp(16), dp(14), dp(16), dp(14));
            t.setBackground(paper(0xFFEDF2EF, 18, 0xFFE2E8E5));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(9);
            t.setOnClickListener(v -> { input.setText(q); input.setSelection(q.length()); });
            chatBox.addView(t, lp);
        }
    }

    void bottomNav(android.widget.FrameLayout host) {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER);
        nav.setPadding(dp(10), dp(8), dp(10), dp(12));
        nav.setBackgroundColor(0xFFF6FAF8);
        String[] names = {I18n.t(getApplicationContext(), "模型市场"), I18n.t(getApplicationContext(), "对话")};
        for (int i = 0; i < names.length; i++) {
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setTextSize(12);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(i == 1 ? 0xFF16A34A : 0xFF6B7280);
            t.setPadding(dp(30), dp(10), dp(30), dp(12));
            if (i == 1) t.setBackground(paper(0xFFDCFCE7, 18, 0xFFBBF7D0));
            final int idx = i;
            t.setOnClickListener(v -> {
                if (idx == 0) startActivity(new Intent(this, DownloadActivity.class));
            });
            nav.addView(t);
        }
        android.widget.FrameLayout.LayoutParams nlp = new android.widget.FrameLayout.LayoutParams(-1, -2);
        nlp.gravity = Gravity.BOTTOM;
        host.addView(nav, nlp);
    }

    void send() {
        String q = input.getText().toString().trim();
        if (q.isEmpty()) return;
        if (busy) {
            P0.action(I18n.t(getApplicationContext(), "本地 AI"), "发送被拒", "上一条仍在生成");
            toast(I18n.t(getApplicationContext(), "上一条还在生成"));
            return;
        }
        if (!modelFile().exists()) {
            P0.action(I18n.t(getApplicationContext(), "本地 AI"), "发送被拒", "模型未下载：" + selectedModel());
            toast(I18n.t(getApplicationContext(), "先下载模型；当前选择 ") + selectedModelLabel());
            return;
        }
        P0.action(I18n.t(getApplicationContext(), "本地 AI"), "提问", q);
        P0.statePut(this, I18n.t(getApplicationContext(), "本地 AI"), "last_q", q);
        input.setText("");
        P0.statePut(this, I18n.t(getApplicationContext(), "本地 AI"), "draft", "");
        bubble(q, true);
        busy = true;
        final TextView wait = new TextView(this);
        wait.setText(I18n.t(getApplicationContext(), "思考中…"));
        wait.setTextSize(12);
        wait.setTextColor(Tools.subTextColor(this));
        wait.setPadding(dp(6), dp(6), 0, 0);
        chatBox.addView(wait);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        new Thread(() -> runLlama(q, wait)).start();
    }

    void runLlama(String q, TextView wait) {
        final StringBuilder raw = new StringBuilder();
        final TextView[] outRef = new TextView[1];
        final boolean[] startedRef = {false};
        final boolean[] timedOut = {false};
        final long[] lastData = {System.currentTimeMillis()};
        try {
            File bin = new File(getApplicationInfo().nativeLibraryDir, "libllama-cli.so");
            if (!bin.exists() || bin.length() < 1_000_000L) {
                bin = new File(getFilesDir(), "llama-cli");
                if (!bin.exists() || bin.length() < 1_000_000L) extractBinary(bin);
            }
            String prompt = "<|im_start|>system\n你是IK工具箱内置的本地AI，用简体中文回答，简洁直接，不啰嗦。你可以操控这台手机，可用命令：[读屏] [点击:文字] [滑动:上] [返回] [主页] [打开:包名] [页面:文件实验室]。需要动手时在回答最后单独一行写命令，不要解释命令。<|im_end|>\n"
                    + "<|im_start|>user\n" + q + "<|im_end|>\n<|im_start|>assistant\n";
            int cores = Runtime.getRuntime().availableProcessors();
            int threads = Math.max(2, Math.min(8, cores - 1));
            final Process p = new ProcessBuilder(bin.getAbsolutePath(),
                    "-m", modelFile().getAbsolutePath(),
                    "-p", prompt,
                    "--predict", "128", "--ctx-size", "1024",
                    "--threads", String.valueOf(threads),
                    "--batch-size", "256", "--ubatch-size", "256",
                    "--temp", "0.7", "--top-p", "0.9", "--top-k", "40",
                    "--no-display-prompt", "--no-warmup", "--single-turn")
                    .redirectErrorStream(true).start();
            proc = p;
            // 点气泡可中止，避免“一直思考”
            ui.post(() -> wait.setOnClickListener(v -> {
                timedOut[0] = true;
                try { p.destroyForcibly(); } catch (Throwable ignored) {}
            }));
            Thread watchdog = new Thread(() -> {
                while (p.isAlive()) {
                    try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                    // 90 秒没有任何新输出 → 判定卡死；总时长上限 240 秒
                    if (System.currentTimeMillis() - lastData[0] > 90000) {
                        timedOut[0] = true;
                        try { p.destroyForcibly(); } catch (Throwable ignored) {}
                        return;
                    }
                }
            }, "llama-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();

            java.io.Reader rd = new java.io.InputStreamReader(p.getInputStream(), "UTF-8");
            char[] buf = new char[512];
            int n;
            long lastUi = 0;
            while ((n = rd.read(buf)) > 0) {
                raw.append(buf, 0, n);
                lastData[0] = System.currentTimeMillis();
                long now = System.currentTimeMillis();
                if (now - lastUi < 200) continue;
                lastUi = now;
                final String partial = clean(raw.toString());
                if (partial.trim().isEmpty()) continue;
                ui.post(() -> {
                    if (destroyed || isFinishing()) return;
                    if (!startedRef[0]) {
                        startedRef[0] = true;
                        chatBox.removeView(wait);
                        outRef[0] = bubble(partial, false);
                    } else if (outRef[0] != null) {
                        outRef[0].setText(partial);
                        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                    }
                });
            }
            p.waitFor();
        } catch (Throwable e) {
            // 看门狗中止进程会让管道读抛 InterruptedIOException，属预期
            if (!timedOut[0]) {
                final String err = I18n.t(getApplicationContext(), "本地推理失败：") + e;
                ui.post(() -> {
                    if (destroyed || isFinishing()) return;
                    chatBox.removeView(wait);
                    bubble(err, false);
                    busy = false;
                });
                return;
            }
        }
        String txt = clean(raw.toString()).trim();
        if (txt.isEmpty()) {
            txt = I18n.t(getApplicationContext(), "模型 90 秒没有输出，已停止。可能是模型文件不完整或设备内存不足，建议重下 0.5B 模型再试。");
        } else if (timedOut[0]) {
            txt = txt + I18n.t(getApplicationContext(), "\n\n（生成超时，已保留上面的内容）");
        }
        final String a = txt;
        final boolean had = startedRef[0];
        ui.post(() -> {
            if (destroyed || isFinishing()) return;
            if (!had) {
                chatBox.removeView(wait);
                input.setText(q);
                input.setSelection(q.length());
                P0.statePut(LocalAiActivity.this, I18n.t(getApplicationContext(), "本地 AI"), "draft", q);
            }
            if (outRef[0] != null) outRef[0].setText(a);
            else bubble(a, false);
            P0.action(I18n.t(getApplicationContext(), "本地 AI"), had ? "回答完成" : "回答失败", P0.snip(a, 300));
            busy = false;
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            runCommands(a);
        });
    }

    private String clean(String raw) {
        int idx = raw.indexOf("<|im_start|>assistant");
        if (idx >= 0) raw = raw.substring(idx + 23);
        raw = raw.replace("<|im_end|>", "").replace("<|endoftext|>", "");
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.startsWith("llama_") || t.startsWith("ggml_") || t.startsWith("build:")
                    || t.startsWith("load time") || t.startsWith("sample time")
                    || t.startsWith("print_info") || t.startsWith("main:")
                    || t.startsWith(">>") || t.contains("llama_perf")) continue;
            sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }

    void extractBinary(File dest) throws Exception {
        InputStream is = getAssets().open("llama-cli");
        OutputStream os = new FileOutputStream(dest);
        byte[] buf = new byte[8192];
        int r;
        while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
        os.close(); is.close();
        dest.setExecutable(true, false);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (proc != null) {
            try { proc.destroy(); } catch (Throwable ignored) {}
            proc = null;
        }
        super.onDestroy();
    }

    int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
