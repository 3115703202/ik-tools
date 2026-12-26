package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 到账提示音：本地 TTS 合成，纯整蛊/演示。
 * 不识别真实收款、不仿造任何支付界面与通知。
 */
public class AlipaySoundActivity extends BaseActivity {

    private static final String PREF = "ik_alipay";
    private static final String[] TEMPLATES = {"支付宝到账，%s元", "微信收款%s元", "收款成功，%s元", "转账到账，%s元"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SharedPreferences sp;
    private EditText amountInput;
    private TextView displayAmount, queueHint, historyBox, diagBox, volumeText;
    private LinearLayout quickRow;
    private ToneGenerator tone;
    private Vibrator vib;
    private int pendingCount = 0, queueSeq = 0;
    private int savedVolume = -1;
    private boolean silent = false, muted = false, loop = false;
    private long lastPlay = 0;
    private Runnable loopRunnable;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences(PREF, MODE_PRIVATE);
        vib = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                applyLang();
                ttsReady = true;
                try { tts.setPitch(sp.getFloat("pitch", sp.getBoolean("male", false) ? 0.82f : 1.06f)); } catch (Throwable ignored) {}
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) { onUtterDone(); }
                    @Override public void onError(String id) { onUtterDone(); }
                });
                ui.post(AlipaySoundActivity.this::refreshDiag);
            } else {
                ui.post(() -> refreshDiag());
            }
        });
        buildUi();
    }

    private String engineLabel() {
        String e = sp.getString("tts_engine", "");
        if (e.isEmpty()) return I18n.t(getApplicationContext(), "系统默认");
        try {
            PackageManager pm = getPackageManager();
            android.content.Intent i = new android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
            for (android.content.pm.ResolveInfo ri : pm.queryIntentServices(i, 0)) {
                if (e.equals(ri.serviceInfo.packageName)) return ri.serviceInfo.loadLabel(pm).toString();
            }
        } catch (Throwable ignored) {}
        return e;
    }

    private void pickEngine() {
        try {
            PackageManager pm = getPackageManager();
            android.content.Intent i = new android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
            java.util.List<android.content.pm.ResolveInfo> list = pm.queryIntentServices(i, 0);
            final java.util.List<String> pkgs = new java.util.ArrayList<>();
            final java.util.List<String> names = new java.util.ArrayList<>();
            pkgs.add(""); names.add(I18n.t(getApplicationContext(), "系统默认"));
            for (android.content.pm.ResolveInfo ri : list) {
                String p = ri.serviceInfo.packageName;
                if (pkgs.contains(p)) continue;
                pkgs.add(p);
                names.add(ri.serviceInfo.loadLabel(pm).toString());
            }
            new AlertDialog.Builder(this).setTitle(I18n.t(getApplicationContext(), "选择 TTS 引擎"))
                    .setItems(names.toArray(new String[0]), (d, which) -> {
                        sp.edit().putString("tts_engine", pkgs.get(which)).apply();
                        reinitTts();
                    }).show();
        } catch (Throwable t) { toast(I18n.t(getApplicationContext(), "读取引擎列表失败：") + t.getMessage()); }
    }

    private void reinitTts() {
        try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Throwable ignored) {}
        ttsReady = false;
        String eng = sp.getString("tts_engine", "");
        tts = eng.isEmpty() ? new TextToSpeech(this, status -> onTtsInit(status))
                : new TextToSpeech(this, status -> onTtsInit(status), eng);
    }

    private void onTtsInit(int status) {
        if (status != TextToSpeech.SUCCESS) { toast(I18n.t(getApplicationContext(), "该引擎不可用，已回退系统默认")); sp.edit().putString("tts_engine", "").apply(); reinitTts(); return; }
        applyLang();
        ttsReady = true;
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { onUtterDone(); }
            @Override public void onError(String id) { onUtterDone(); }
        });
        toast(I18n.t(getApplicationContext(), "已切换：") + engineLabel());
    }

    private void applyLang() {
        try {
            String lang = sp.getString("lang", "zh");
            Locale loc = lang.equals("en") ? Locale.US : lang.equals("yue") ? Locale.TRADITIONAL_CHINESE : Locale.CHINA;
            tts.setLanguage(loc);
            tts.setSpeechRate(sp.getFloat("rate", 1.0f));
            tts.setPitch(sp.getBoolean("male", false) ? 0.82f : 1.06f);
        } catch (Throwable ignored) {}
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(28));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText(I18n.t(getApplicationContext(), "到账提示音"));
        title.setTextSize(24);
        title.setTextColor(Tools.textColor(this));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        Icons.attachToText(title, "alipay", Tools.textColor(this), 22, 8);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), "本地语音合成 · 纯整蛊演示 · 不涉及真实账户"));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, dp(14));
        root.addView(sub);

        // 大字金额 + 滚动数字
        displayAmount = new TextView(this);
        displayAmount.setText("0.00");
        displayAmount.setTextSize(46);
        displayAmount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        displayAmount.setTextColor(Tools.accentColor(this));
        displayAmount.setGravity(Gravity.CENTER);
        root.addView(displayAmount);

        amountInput = new EditText(this);
        amountInput.setVisibility(View.GONE);
        root.addView(amountInput);

        // 自绘数字键盘
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {".", "0", "⌫"}};
        for (String[] rowKeys : keys) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String k : rowKeys) {
                TextView key = new TextView(this);
                key.setText(k);
                key.setTextSize(20);
                key.setGravity(Gravity.CENTER);
                key.setTextColor(Tools.textColor(this));
                key.setPadding(0, dp(12), 0, dp(12));
                key.setBackground(Tools.liquidGlassCard(this, 14));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, -2, 1f);
                klp.setMargins(dp(3), dp(3), dp(3), dp(3));
                key.setOnClickListener(v -> onKey(k));
                row.addView(key, klp);
            }
            root.addView(row);
        }
        root.addView(spacer(10));

        TextView play = new TextView(this);
        play.setText(I18n.t(getApplicationContext(), "播放到账提示音"));
        play.setTextSize(16);
        play.setTypeface(Typeface.DEFAULT_BOLD);
        play.setTextColor(Color.WHITE);
        play.setGravity(Gravity.CENTER);
        play.setPadding(0, dp(15), 0, dp(15));
        play.setBackground(Tools.pillButton(this, 48, true));
        play.setOnClickListener(v -> playSound(false));
        root.addView(play);

        queueHint = new TextView(this);
        queueHint.setTextSize(11);
        queueHint.setTextColor(Tools.subTextColor(this));
        queueHint.setGravity(Gravity.CENTER);
        queueHint.setPadding(0, dp(6), 0, 0);
        root.addView(queueHint);

        TextView q = new TextView(this);
        q.setText(I18n.t(getApplicationContext(), "快捷金额（长按删除）"));
        q.setTextSize(12);
        q.setTextColor(Tools.subTextColor(this));
        q.setPadding(0, dp(16), 0, dp(6));
        root.addView(q);
        quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.VERTICAL);
        root.addView(quickRow);
        rebuildQuick();

        TextView addQ = new TextView(this);
        addQ.setText(I18n.t(getApplicationContext(), "＋ 自定义快捷金额"));
        addQ.setTextSize(13);
        addQ.setTextColor(Tools.accentColor(this));
        addQ.setPadding(0, dp(8), 0, 0);
        addQ.setOnClickListener(v -> addQuickDialog());
        root.addView(addQ);

        section(root, I18n.t(getApplicationContext(), "播报设置"));
        rowSwitch(root, I18n.t(getApplicationContext(), "静音模式（只震动）"), silent, v -> { silent = !silent; });
        rowSwitch(root, I18n.t(getApplicationContext(), "男声"), sp.getBoolean("male", false), v -> {
            sp.edit().putBoolean("male", !sp.getBoolean("male", false)).apply();
            applyLang();
        });
        rowSwitch(root, I18n.t(getApplicationContext(), "延时 5 秒播报"), false, v -> {
            ui.postDelayed(() -> playSound(false), 5000);
            toast(I18n.t(getApplicationContext(), "5 秒后播报"));
        });
        rowSwitch(root, I18n.t(getApplicationContext(), "循环播报（每 30 秒）"), loop, v -> {
            loop = !loop;
            if (loop) startLoop();
            else stopLoop();
        });

        // 语速
        addLabel(root, I18n.t(getApplicationContext(), "语速 ") + String.format(Locale.US, "%.1fx", sp.getFloat("rate", 1f)));
        SeekBar rate = new SeekBar(this);
        rate.setMax(50);
        rate.setProgress((int) ((sp.getFloat("rate", 1f) - 0.8f) * 100));
        rate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                float v = 0.8f + p / 100f;
                sp.edit().putFloat("rate", v).apply();
                if (ttsReady) tts.setSpeechRate(v);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(rate);

        // 音调
        addLabel(root, I18n.t(getApplicationContext(), "音调 ") + String.format(Locale.US, "%.2f", sp.getFloat("pitch", sp.getBoolean("male", false) ? 0.82f : 1.06f)));
        SeekBar pitchBar = new SeekBar(this);
        pitchBar.setMax(70);
        pitchBar.setProgress((int) ((sp.getFloat("pitch", 1.06f) - 0.7f) * 100));
        pitchBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                float v = 0.7f + p / 100f;
                sp.edit().putFloat("pitch", v).apply();
                if (ttsReady) try { tts.setPitch(v); } catch (Throwable ignored) {}
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(pitchBar);

        // 引擎选择：不同机型系统 TTS 音色差异很大，可手动换
        TextView engineBtn = new TextView(this);
        engineBtn.setText(I18n.t(getApplicationContext(), "TTS 引擎：") + engineLabel() + I18n.t(getApplicationContext(), " · 点击切换"));
        engineBtn.setTextSize(12);
        engineBtn.setTextColor(Tools.accentColor(this));
        engineBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        engineBtn.setOnClickListener(v -> pickEngine());
        root.addView(engineBtn);

        addLabel(root, I18n.t(getApplicationContext(), "媒体音量"));
        volumeText = new TextView(this);
        volumeText.setTextSize(12);
        volumeText.setTextColor(Tools.subTextColor(this));
        root.addView(volumeText);
        refreshVolume();

        section(root, I18n.t(getApplicationContext(), "文案模板"));
        LinearLayout tplRow = new LinearLayout(this);
        tplRow.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < TEMPLATES.length; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText((sp.getInt("tpl", 0) == i ? "● " : "○ ") + I18n.t(TEMPLATES[i]));
            t.setTextSize(13);
            t.setTextColor(Tools.textColor(this));
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            t.setOnClickListener(v -> {
                sp.edit().putInt("tpl", idx).apply();
                tplRow.removeAllViews();
                buildTemplates(tplRow);
            });
            tplRow.addView(t);
        }
        buildTemplates(tplRow);
        root.addView(tplRow);

        TextView editTpl = new TextView(this);
        editTpl.setText(I18n.t(getApplicationContext(), "自定义模板（用 %s 代表金额）"));
        editTpl.setTextSize(12);
        editTpl.setTextColor(Tools.accentColor(this));
        editTpl.setPadding(0, dp(6), 0, 0);
        editTpl.setOnClickListener(v -> editTemplateDialog());
        root.addView(editTpl);

        section(root, I18n.t(getApplicationContext(), "最近播报（点击重播）"));
        historyBox = new TextView(this);
        historyBox.setTextSize(12);
        historyBox.setTextColor(Tools.subTextColor(this));
        historyBox.setLineSpacing(dp(4), 1f);
        root.addView(historyBox);
        refreshHistory();

        LinearLayout ops = new LinearLayout(this);
        ops.setOrientation(LinearLayout.HORIZONTAL);
        TextView copy = opBtn(I18n.t(getApplicationContext(), "复制文案"));
        copy.setOnClickListener(v -> copyText());
        TextView export = opBtn(I18n.t(getApplicationContext(), "导出音频"));
        export.setOnClickListener(v -> exportAudio());
        TextView toMic = opBtn(I18n.t(getApplicationContext(), "设为虚拟麦音源"));
        toMic.setOnClickListener(v -> sendToMic());
        ops.addView(copy); ops.addView(export); ops.addView(toMic);
        root.addView(ops);

        section(root, I18n.t(getApplicationContext(), "自检"));
        diagBox = new TextView(this);
        diagBox.setTextSize(11);
        diagBox.setTextColor(Tools.subTextColor(this));
        root.addView(diagBox);
        TextView recheck = opBtn(I18n.t(getApplicationContext(), "重新检测"));
        recheck.setOnClickListener(v -> refreshDiag());
        root.addView(recheck);

        TextView tip = new TextView(this);
        tip.setText(I18n.t(getApplicationContext(), "说明：\n· 语音由系统 TTS 本地合成，不联网、不上传\n· 纯娱乐演示，不识别、不采集任何真实收款信息\n· 不会仿造支付宝通知或收款界面"));
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(18), 0, 0);
        root.addView(tip);

        setContentView(scroll);
        syncAmount("0");
    }

    private void buildTemplates(LinearLayout box) {
        for (int i = 0; i < TEMPLATES.length; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText((sp.getInt("tpl", 0) == i ? "● " : "○ ") + I18n.t(TEMPLATES[i]));
            t.setTextSize(13);
            t.setTextColor(Tools.textColor(this));
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            t.setOnClickListener(v -> {
                sp.edit().putInt("tpl", idx).apply();
                box.removeAllViews();
                buildTemplates(box);
            });
            box.addView(t);
        }
    }

    private TextView opBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Tools.textColor(this));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(10), dp(10), dp(10));
        tv.setBackground(Tools.liquidGlassCard(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(3), dp(8), dp(3), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void section(LinearLayout root, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        t.setPadding(0, dp(22), 0, dp(8));
        root.addView(t);
    }

    private void addLabel(LinearLayout root, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTextColor(Tools.subTextColor(this));
        t.setPadding(0, dp(10), 0, 0);
        root.addView(t);
    }

    private void rowSwitch(LinearLayout root, String label, boolean initial, View.OnClickListener flip) {
        TextView t = new TextView(this);
        t.setText((initial ? "☑ " : "☐ ") + label);
        t.setTextSize(14);
        t.setTextColor(Tools.textColor(this));
        t.setPadding(dp(12), dp(11), dp(12), dp(11));
        t.setBackground(Tools.glassCard(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        t.setOnClickListener(v -> {
            flip.onClick(v);
            boolean now = !t.getText().toString().startsWith("☑");
            t.setText((now ? "☑ " : "☐ ") + label);
        });
        root.addView(t, lp);
    }

    private void onKey(String k) {
        String cur = displayAmount.getText().toString();
        if (k.equals("⌫")) {
            if (cur.length() > 1) cur = cur.substring(0, cur.length() - 1);
            else cur = "0";
        } else if (k.equals(".")) {
            if (!cur.contains(".")) cur = cur + ".";
        } else {
            if (cur.equals("0")) cur = k;
            else if (cur.contains(".") && cur.substring(cur.indexOf('.')).length() > 2) return;
            else if (cur.replace(".", "").length() >= 10) return;
            else cur = cur + k;
        }
        syncAmount(cur);
    }

    private void syncAmount(String raw) {
        displayAmount.setText(raw);
        updateVolumeDims();
    }

    private void updateVolumeDims() {
        try {
            float f = Math.max(0.12f, Math.min(1f, displayAmount.getText().toString().replace(".", "").length() / 10f));
            displayAmount.setAlpha(f);
        } catch (Throwable ignored) {}
    }

    /** 金额规范化：最多两位小数，拒绝 0 与超长 */
    private String normalize(String raw) {
        try {
            BigDecimal d = new BigDecimal(raw.trim());
            if (d.signum() <= 0) return null;
            if (d.compareTo(new BigDecimal("99999999")) > 0) return null;
            d = d.setScale(2, BigDecimal.ROUND_HALF_UP);
            return d.toPlainString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 中文读法：100 → 一百，1000.5 → 一千点五，10000 → 一万 */
    private String chinese(String amount) {
        String[] parts = amount.split("\\.");
        String intPart = parts[0];
        String dec = parts.length > 1 ? parts[1] : "";
        StringBuilder sb = new StringBuilder();
        long v;
        try { v = Long.parseLong(intPart); } catch (Throwable t) { return amount; }
        if (v == 0) sb.append("零");
        else if (v >= 100000000L) {
            sb.append(group((int) (v / 100000000L))).append("亿");
            int rest = (int) (v % 100000000L);
            if (rest > 0) {
                if (rest < 10000000) sb.append("零");
                sb.append(group(rest));
            }
        } else if (v >= 10000) {
            sb.append(group((int) (v / 10000))).append("万");
            int rest = (int) (v % 10000);
            if (rest > 0) {
                if (rest < 1000) sb.append("零");
                sb.append(group(rest));
            }
        } else sb.append(group((int) v));
        if (!dec.isEmpty() && !dec.equals("00")) {
            sb.append("点");
            for (char c : dec.toCharArray()) {
                if (c == '0') { if (sb.charAt(sb.length() - 1) != '零') sb.append("零"); }
                else sb.append("零一二三四五六七八九".charAt(c - '0'));
            }
            while (sb.length() > 1 && sb.charAt(sb.length() - 1) == '零') sb.setLength(sb.length() - 1);
        }
        return sb.toString();
    }

    private String group(int n) {
        String[] digits = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        String[] units = {"", "十", "百", "千"};
        StringBuilder sb = new StringBuilder();
        String s = String.valueOf(n);
        int len = s.length();
        boolean zero = false;
        for (int i = 0; i < len; i++) {
            int d = s.charAt(i) - '0';
            int unit = len - 1 - i;
            if (d == 0) { zero = true; continue; }
            if (zero && sb.length() > 0) sb.append("零");
            zero = false;
            if (!(d == 1 && unit == 1 && sb.length() == 0)) sb.append(digits[d]);
            sb.append(units[unit]);
        }
        return sb.toString();
    }

    private String lastAmtKey = "";
    private long lastAmtAt = 0;

    private void playSound(boolean replay) {
        String amt = normalize(displayAmount.getText().toString());
        if (amt == null) {
            toast(I18n.t(getApplicationContext(), "金额不合法：需大于 0 且不超过 99999999"));
            return;
        }
        // 连点同一金额不重复排队，避免一串相同播报
        long nowMs = System.currentTimeMillis();
        if (!replay && amt.equals(lastAmtKey) && nowMs - lastAmtAt < 1200) {
            toast(I18n.t(getApplicationContext(), "相同金额刚播过，已忽略"));
            return;
        }
        lastAmtKey = amt;
        lastAmtAt = nowMs;
        String spoken = sp.getString("lang", "zh").equals("en") ? amt : chinese(amt);
        String tpl = sp.getString("custom_tpl", I18n.t(TEMPLATES[sp.getInt("tpl", 0) % TEMPLATES.length]));
        String text = tpl.replace("%s", spoken);
        String displayText = tpl.replace("%s", amt);

        pendingCount++;
        queueHint.setText(pendingCount > 1 ? I18n.t(getApplicationContext(), "第 ") + pendingCount + I18n.t(getApplicationContext(), " 条排队中…") : "");
        if (silent) {
            buzz();
            pendingCount = Math.max(0, pendingCount - 1);
            pushHistory(displayText);
            pulseEdge();
            return;
        }
        raiseVolume();
        ding();
        speak(text, displayText);
        pulseEdge();
    }

    private void speak(String text, String displayText) {
        int before = pendingCount;
        if (ttsReady && !muted) {
            String id = "ik_pay_" + (++queueSeq);
            sp.edit().putString("last_text", displayText).apply();
            long delay = Math.max(0, lastPlay + (long) sp.getInt("gap", 650) - System.currentTimeMillis());
            lastPlay = System.currentTimeMillis() + delay;
            ui.postDelayed(() -> {
                try {
                    tts.speak(text, TextToSpeech.QUEUE_ADD, null, id);
                } catch (Throwable t) { fallback(); }
            }, delay);
        } else {
            fallback();
        }
    }

    private void onUtterDone() {
        pendingCount = Math.max(0, pendingCount - 1);
        ui.post(() -> {
            queueHint.setText(pendingCount > 0 ? I18n.t(getApplicationContext(), "还剩 ") + pendingCount + I18n.t(getApplicationContext(), " 条") : "");
            buzz();
            restoreVolume();
        });
    }

    private void fallback() {
        pendingCount = Math.max(0, pendingCount - 1);
        ding();
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 160);
            ui.postDelayed(() -> tone.startTone(ToneGenerator.TONE_PROP_ACK, 160), 190);
        } catch (Throwable ignored) {}
        toast(I18n.t(getApplicationContext(), "语音引擎不可用，已用提示音兜底"));
    }

    private void ding() {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 90);
        } catch (Throwable ignored) {}
    }

    private void raiseVolume() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            if (savedVolume < 0) savedVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int want = (int) (max * 0.8f);
            if (!muted && am.getStreamVolume(AudioManager.STREAM_MUSIC) < want) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0);
                ui.postDelayed(this::restoreVolume, 6000);
            }
        } catch (Throwable ignored) {}
    }

    private void restoreVolume() {
        try {
            if (savedVolume < 0) return;
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0);
        } catch (Throwable ignored) {}
        savedVolume = -1;
    }

    private void buzz() {
        try {
            if (vib == null) return;
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createOneShot(38, VibrationEffect.DEFAULT_AMPLITUDE));
            else vib.vibrate(38);
        } catch (Throwable ignored) {}
    }

    private void pulseEdge() {
        if (displayAmount == null) return;
        displayAmount.animate().scaleX(1.08f).scaleY(1.08f).setDuration(UiMotion.PRESS).setInterpolator(UiMotion.EASE_OUT).withEndAction(() ->
                displayAmount.animate().scaleX(1f).scaleY(1f).setDuration(UiMotion.CARD).setInterpolator(UiMotion.EASE_OUT).start()).start();
    }

    private void pushHistory(String text) {
        String all = sp.getString("hist", "");
        List<String> list = new ArrayList<>();
        String line = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date()) + "  " + text;
        list.add(line);
        for (String s : all.split("\n")) {
            if (!s.trim().isEmpty() && list.size() < 10) list.add(s);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : list) sb.append(s).append('\n');
        sp.edit().putString("hist", sb.toString()).apply();
        refreshHistory();
    }

    private void refreshHistory() {
        if (historyBox == null) return;
        String all = sp.getString("hist", "");
        historyBox.setText(all.trim().isEmpty() ? I18n.t(getApplicationContext(), "还没有播报记录") : all.trim());
        historyBox.setOnClickListener(v -> {
            String first = all.split("\n")[0];
            int i = first.indexOf("  ");
            toast(I18n.t(getApplicationContext(), "最近一条：") + (i > 0 ? first.substring(i + 2) : first));
        });
    }

    private void copyText() {
        String amt = normalize(displayAmount.getText().toString());
        if (amt == null) { toast(I18n.t(getApplicationContext(), "先输入金额")); return; }
        String tpl = sp.getString("custom_tpl", I18n.t(TEMPLATES[sp.getInt("tpl", 0) % TEMPLATES.length]));
        String text = tpl.replace("%s", amt);
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("pay", text));
            toast(I18n.t(getApplicationContext(), "已复制：") + text);
        } catch (Throwable ignored) {}
    }

    private void exportAudio() {
        if (!ttsReady) { toast(I18n.t(getApplicationContext(), "语音引擎未就绪")); return; }
        String amt = normalize(displayAmount.getText().toString());
        if (amt == null) { toast(I18n.t(getApplicationContext(), "先输入金额")); return; }
        String tpl = sp.getString("custom_tpl", I18n.t(TEMPLATES[sp.getInt("tpl", 0) % TEMPLATES.length]));
        String text = tpl.replace("%s", sp.getString("lang", "zh").equals("en") ? amt : chinese(amt));
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("到账音频"));
            dir.mkdirs();
            File f = new File(dir, "pay_" + System.currentTimeMillis() + ".wav");
            tts.synthesizeToFile(text, null, f, "exp" + System.currentTimeMillis());
            toast(I18n.t(getApplicationContext(), "已合成：") + f.getAbsolutePath());
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "导出失败：") + t);
        }
    }

    private void sendToMic() {
        String last = sp.getString("last_audio", null);
        if (last == null) { toast(I18n.t(getApplicationContext(), "先点一次导出音频，再设为虚拟麦音源")); return; }
        try {
            AudioEngine.play(this, android.net.Uri.fromFile(new File(last)), new File(last).getName());
            toast(I18n.t(getApplicationContext(), "已推给虚拟麦克风"));
        } catch (Throwable t) { toast(I18n.t(getApplicationContext(), "联动失败：") + t); }
    }

    private void addQuickDialog() {
        EditText et = new EditText(this);
        et.setHint(I18n.t(getApplicationContext(), "例如 520"));
        et.setTextColor(Tools.textColor(this));
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "自定义快捷金额"))
                .setView(et)
                .setPositiveButton(I18n.t(getApplicationContext(), "保存"), (d, w) -> {
                    String v = normalize(et.getText().toString());
                    if (v == null) { toast(I18n.t(getApplicationContext(), "金额不合法")); return; }
                    String all = sp.getString("quick", "100,1000,520,1314,8888,9999");
                    List<String> list = new ArrayList<>();
                    for (String s : all.split(",")) if (!s.trim().isEmpty()) list.add(s.trim());
                    if (list.size() >= 8) list.remove(list.size() - 1);
                    list.add(v);
                    StringBuilder sb = new StringBuilder();
                    for (String s : list) sb.append(s).append(',');
                    sp.edit().putString("quick", sb.toString()).apply();
                    rebuildQuick();
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null)
                .show();
    }

    private void rebuildQuick() {
        if (quickRow == null) return;
        quickRow.removeAllViews();
        String all = sp.getString("quick", "100,1000,520,1314,8888,9999");
        LinearLayout row = null;
        int n = 0;
        for (String s : all.split(",")) {
            if (s.trim().isEmpty()) continue;
            if (n % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                quickRow.addView(row);
            }
            final String v = s.trim();
            TextView chip = new TextView(this);
            chip.setText("¥" + v);
            chip.setTextSize(13);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(Tools.textColor(this));
            chip.setPadding(0, dp(10), 0, dp(10));
            chip.setBackground(Tools.liquidGlassCard(this, 12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            clp.setMargins(dp(3), dp(3), dp(3), dp(3));
            chip.setOnClickListener(x -> { displayAmount.setText(v); updateVolumeDims(); });
            chip.setOnLongClickListener(x -> {
                String cur = sp.getString("quick", "");
                List<String> list = new ArrayList<>();
                for (String q : cur.split(",")) if (!q.trim().isEmpty() && !q.trim().equals(v)) list.add(q.trim());
                StringBuilder sb = new StringBuilder();
                for (String q : list) sb.append(q).append(',');
                sp.edit().putString("quick", sb.toString()).apply();
                rebuildQuick();
                toast(I18n.t(getApplicationContext(), "已删除 ¥") + v);
                return true;
            });
            row.addView(chip, clp);
            n++;
        }
    }

    private void editTemplateDialog() {
        EditText et = new EditText(this);
        et.setHint(I18n.t(getApplicationContext(), "例如：老板发红包啦，%s元"));
        et.setText(sp.getString("custom_tpl", ""));
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this)
                .setTitle(I18n.t(getApplicationContext(), "自定义文案（必含 %s）"))
                .setView(et)
                .setPositiveButton(I18n.t(getApplicationContext(), "保存"), (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (!t.contains("%s")) { toast(I18n.t(getApplicationContext(), "模板里要包含 %s")); return; }
                    sp.edit().putString("custom_tpl", t).apply();
                    toast(I18n.t(getApplicationContext(), "模板已保存"));
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "清除"), (d, w) -> sp.edit().remove("custom_tpl").apply())
                .show();
    }

    private void refreshVolume() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null || volumeText == null) return;
            int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int m = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int pct = m > 0 ? Math.round(v * 100f / m) : 0;
            StringBuilder bar = new StringBuilder();
            for (int i = 0; i < 20; i++) bar.append(i < pct / 5 ? '█' : '░');
            volumeText.setText(bar + "  " + pct + "%");
        } catch (Throwable ignored) {}
    }

    private void refreshDiag() {
        if (diagBox == null) return;
        String engine = ttsReady ? I18n.t(getApplicationContext(), "就绪") : I18n.t(getApplicationContext(), "未就绪");
        String lang = I18n.t(getApplicationContext(), "未知");
        try { if (ttsReady) lang = String.valueOf(tts.getLanguage()); } catch (Throwable ignored) {}
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int vol = am != null ? am.getStreamVolume(AudioManager.STREAM_MUSIC) : -1;
        diagBox.setText(I18n.t(getApplicationContext(), "语音引擎：") + engine + I18n.t(getApplicationContext(), "\n语言包：") + lang + I18n.t(getApplicationContext(), "\n媒体音量：") + vol
                + I18n.t(getApplicationContext(), "\n静音：") + silent + I18n.t(getApplicationContext(), " · 循环：") + loop);
    }

    private void startLoop() {
        stopLoop();
        loopRunnable = new Runnable() {
            @Override public void run() {
                if (!loop) return;
                playSound(false);
                ui.postDelayed(this, 30000);
            }
        };
        ui.postDelayed(loopRunnable, 200);
        toast(I18n.t(getApplicationContext(), "循环播报已开启（30 秒一次）"));
    }

    private void stopLoop() {
        if (loopRunnable != null) ui.removeCallbacks(loopRunnable);
        loopRunnable = null;
    }

    @Override protected void onResume() {
        super.onResume();
        refreshVolume();
    }

    @Override protected void onDestroy() {
        stopLoop();
        ui.removeCallbacksAndMessages(null);
        restoreVolume();
        if (tts != null) { try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {} }
        if (tone != null) { try { tone.release(); } catch (Throwable ignored) {} }
        super.onDestroy();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
