package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 黑客系统 · 纯模拟版。
 * 不联网、不读真实设备信息、不扫描任何真实目标、不调用 Shizuku；
 * 目标、IP、系统版本、日志时间线全部由本地随机生成，仅用于沉浸式演示。
 */
public class HackerSystemActivity extends BaseActivity {

    private static final String PREF = "ik_hacker";
    private static final int[][] THEMES = {
            {0xFF00FF78, 0xFF04120A},
            {0xFF3BE8FF, 0xFF051018},
            {0xFFFFB020, 0xFF120D04},
            {0xFFFF4D5E, 0xFF140507},
    };
    private static final String[] THEME_NAMES = {"绿", "青", "琥珀", "红"};
    private static final String[] CMD_NAMES = {
            "help", "target", "status", "chapter", "hack", "trace", "scan", "decrypt",
            "exploit", "harvest", "clean", "matrix", "rain", "theme", "sound", "vib",
            "history", "export", "alias", "macro", "run", "whoami", "clear", "exit",
            "recon", "portmap", "sniff", "inject", "vault", "crack", "ghost",
            "traceback", "report", "lab", "wipe", "proxy"
    };
    private static final String[][] CHAPTERS = {
            {I18n.t("侦察"), "scan", "trace", "whoami"},
            {I18n.t("渗透"), "exploit", "hack"},
            {I18n.t("取证"), "harvest", "decrypt"},
            {I18n.t("清理"), "clean", "matrix"},
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    /** 成就：只存本地 key 集合，纯模拟进度 */
    private final java.util.Set<String> ach = new java.util.HashSet<>();
    private FrameLayout stage;
    private MatrixRainView rain;
    private TextView term, bannerView, chapterView, hintView;
    private EditText cmdInput;
    private LinearLayout root;
    private ScrollView termScroll;
    /** 只有用户本来就在底部时才自动跟随输出，避免看历史日志时被强行拉回去 */
    private boolean stickToBottom = true;
    private boolean scrollPosted = false;
    private int theme = 0;
    private final StringBuilder display = new StringBuilder();
    private final StringBuilder pending = new StringBuilder();
    private final StringBuilder historyLog = new StringBuilder();
    private final List<String> history = new ArrayList<>();
    private int historyPos = -1;
    private boolean typing = false;
    private long exitAt = 0;
    private long sessionId = (System.currentTimeMillis() % 900000) + 100000;
    private String codename = "GHOST-7";
    private String fakeIp = "10.42.7.19";
    private String fakeOs = "Linux 5.0 (aarch64)";
    private SimShell shell;
    private ToneGenerator tone;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 键盘只压缩终端区域，输入行始终贴着键盘上沿；进入页面不自动弹键盘，避免一进来就位移
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        sp = getSharedPreferences(PREF, MODE_PRIVATE);
        try { ach.addAll(sp.getStringSet("ach", java.util.Collections.emptySet())); } catch (Throwable ignored) {}
        theme = sp.getInt("theme", 0) % THEMES.length;
        goImmersive();
        makeTarget();
        buildUi();
        startBoot();
        if (!sp.getBoolean("explained", false)) explain();
    }

    /** 终端页自己逐行滚动，禁用基类整页上浮/缩放入场，避免刚进入时整页上下位移。 */
    @Override
    public void onContentChanged() {
        // 不调用 super：跳过 BaseActivity 的入场动画与全局皮肤遍历
    }

    private void goImmersive() {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.flags |= WindowManager.LayoutParams.FLAG_FULLSCREEN;
            getWindow().setAttributes(lp);
            getWindow().setStatusBarColor(bg());
            getWindow().setNavigationBarColor(bg());
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                getWindow().setNavigationBarContrastEnforced(false);
                getWindow().setNavigationBarDividerColor(0x00000000);
            }
            // 只隐藏状态栏，保留导航栏。之前用 IMMERSIVE_STICKY 反复隐藏/恢复系统栏，
            // 键盘一弹系统栏重新布局，整页就会上下跳。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_FULLSCREEN);
        } catch (Throwable ignored) {}
    }

    /** 每次进入随机一个虚拟目标：不来自任何真实设备 */
    private void makeTarget() {
        String[] names = {"GHOST-7", "BLACKBOX", "NULLSET", "OSPREY", "MIDNIGHT", "ARBOR", "VANTA", "KITE-9"};
        String[] oses = {"Linux 5.10 (aarch64)", "FreeBSD 13.2", "Windows Server 2019", "OpenWrt 23.05", "Debian 12"};
        Random r = new Random(System.nanoTime());
        codename = names[r.nextInt(names.length)];
        fakeIp = "10." + (1 + r.nextInt(250)) + "." + (1 + r.nextInt(250)) + "." + (1 + r.nextInt(250));
        fakeOs = oses[r.nextInt(oses.length)];
        shell = new SimShell(codename, fakeIp);
    }

    private int fg() { return THEMES[theme][0]; }
    private int bg() { return THEMES[theme][1]; }

    private void buildUi() {
        stage = new FrameLayout(this);
        stage.setBackgroundColor(bg());

        rain = new MatrixRainView(this);
        rain.setRainColor(fg());
        rain.setDensity(sp.getFloat("rain_density", 0.55f));
        rain.setAlpha(sp.getInt("bright", 55) / 100f);
        rain.setRunning(sp.getBoolean("rain", true));
        stage.addView(rain, new FrameLayout.LayoutParams(-1, -1));

        boolean land = isLandscape();
        root = new LinearLayout(this);
        root.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(0x33000000);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        bannerView = new TextView(this);
        bannerView.setText(I18n.t("● 纯本地模拟 · 不联网 · 不接触真实设备"));
        bannerView.setTextSize(10);
        bannerView.setTextColor(fg());
        bannerView.setGravity(Gravity.CENTER);
        bannerView.setPadding(dp(8), dp(6), dp(8), dp(6));
        column.addView(bannerView);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(4), dp(12), dp(2));
        TextView title = new TextView(this);
        title.setText("HACKER SYSTEM 3.2");
        title.setTextSize(14);
        title.setTextColor(fg());
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        TextView themeBtn = new TextView(this);
        themeBtn.setText(I18n.t("主题"));
        themeBtn.setTextSize(11);
        themeBtn.setTextColor(fg());
        themeBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        themeBtn.setBackground(glass(0x22FFFFFF, 40));
        themeBtn.setOnClickListener(v -> cycleTheme());
        top.addView(themeBtn);
        column.addView(top);

        chapterView = new TextView(this);
        chapterView.setTextSize(10);
        chapterView.setTextColor(fg());
        chapterView.setPadding(dp(12), 0, dp(12), dp(4));
        chapterView.setTypeface(Typeface.MONOSPACE);
        column.addView(chapterView);

        ScrollView scroll = new ScrollView(this);
        termScroll = scroll;
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        term = new TextView(this);
        term.setTextColor(fg());
        term.setTextSize(12);
        term.setTypeface(Typeface.MONOSPACE);
        term.setPadding(dp(12), dp(4), dp(12), dp(10));
        term.setTextIsSelectable(true);
        term.setOnLongClickListener(v -> { copyAll(); return true; });
        // 点击终端不再抢焦点弹键盘：看日志/拖动时键盘突然弹出会把整页顶上去
        scroll.addView(term);
        column.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        scroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            View child = scroll.getChildAt(0);
            if (child == null) return;
            int max = Math.max(0, child.getHeight() - scroll.getHeight());
            stickToBottom = (max - scroll.getScrollY()) <= dp(16);
        });

        hintView = new TextView(this);
        hintView.setTextSize(10);
        hintView.setTextColor(fg());
        hintView.setAlpha(0.7f);
        hintView.setTypeface(Typeface.MONOSPACE);
        hintView.setPadding(dp(12), 0, dp(12), dp(2));
        hintView.setText(I18n.t("help 命令 · ↑↓ 历史 · Tab 补全 · 长按复制"));
        column.addView(hintView);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(10), dp(4), dp(10), dp(8));
        TextView prompt = new TextView(this);
        prompt.setText("root@ik:~# ");
        prompt.setTextColor(fg());
        prompt.setTextSize(12);
        prompt.setTypeface(Typeface.MONOSPACE);
        inputRow.addView(prompt);
        cmdInput = new EditText(this);
        cmdInput.setTextColor(fg());
        cmdInput.setTextSize(12);
        cmdInput.setTypeface(Typeface.MONOSPACE);
        cmdInput.setHint(I18n.t("输入命令，help 查看全部"));
        cmdInput.setHintTextColor(withAlpha(fg(), 0x66));
        cmdInput.setBackgroundColor(Color.TRANSPARENT);
        cmdInput.setSingleLine(true);
        // 用普通回车而不是 IME_ACTION_DONE：DONE 会让输入法每条命令后自动收起，
        // 再点输入框又弹出来，页面跟着一上一下。
        cmdInput.setImeOptions(EditorInfo.IME_ACTION_NONE);
        cmdInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        cmdInput.setFocusable(true);
        cmdInput.setFocusableInTouchMode(true);
        cmdInput.setCursorVisible(true);
        cmdInput.setOnClickListener(v -> showIme());
        cmdInput.setOnEditorActionListener((v, actionId, e) -> { runCmd(); return true; });
        cmdInput.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                runCmd();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) { recall(-1); return true; }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { recall(1); return true; }
            if (keyCode == KeyEvent.KEYCODE_TAB) { complete(); return true; }
            return false;
        });
        inputRow.addView(cmdInput, new LinearLayout.LayoutParams(0, dp(40), 1f));
        TextView typeBtn = new TextView(this);
        typeBtn.setText(I18n.t("输入"));
        typeBtn.setTextSize(12);
        typeBtn.setTextColor(fg());
        typeBtn.setGravity(Gravity.CENTER);
        typeBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        typeBtn.setBackground(glass(0x22000000, 60));
        typeBtn.setOnClickListener(v -> showCmdDialog());
        inputRow.addView(typeBtn);
        TextView enter = new TextView(this);
        enter.setText(I18n.t("执行"));
        enter.setTextSize(12);
        enter.setTextColor(bg());
        enter.setGravity(Gravity.CENTER);
        enter.setPadding(dp(14), dp(7), dp(14), dp(7));
        GradientDrawable eb = new GradientDrawable();
        eb.setColor(fg());
        eb.setCornerRadius(dp(8));
        enter.setBackground(eb);
        enter.setOnClickListener(v -> runCmd());
        inputRow.addView(enter);
        column.addView(inputRow);

        if (land) {
            // 横屏：左侧终端占剩余宽度，右侧命令面板固定宽
            root.addView(column, new LinearLayout.LayoutParams(0, -1, 1f));
        } else {
            // 竖屏：父容器是 VERTICAL，宽必须 MATCH_PARENT；0 宽会把整列压没，只剩底层代码雨
            root.addView(column, new LinearLayout.LayoutParams(-1, 0, 1f));
        }

        if (land) {
            ScrollView sideScroll = new ScrollView(this);
            LinearLayout sidePanel = new LinearLayout(this);
            sidePanel.setOrientation(LinearLayout.VERTICAL);
            sidePanel.setPadding(dp(8), dp(8), dp(8), dp(8));
            TextView sh = new TextView(this);
            sh.setText(I18n.t("命令面板"));
            sh.setTextSize(11);
            sh.setTextColor(fg());
            sh.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            sidePanel.addView(sh);
            for (String c : CMD_NAMES) {
                TextView tv = new TextView(this);
                tv.setText("› " + c);
                tv.setTextSize(11);
                tv.setTextColor(fg());
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setPadding(dp(6), dp(5), dp(6), dp(5));
                tv.setOnClickListener(v -> { cmdInput.setText(c); runCmd(); });
                sidePanel.addView(tv);
            }
            sideScroll.addView(sidePanel);
            root.addView(sideScroll, new LinearLayout.LayoutParams(dp(112), -1));
        }

        stage.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(stage);
        chapterHint();
        render();
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private GradientDrawable glass(int color, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(12));
        if (stroke != 0) g.setStroke(dp(1), withAlpha(fg(), stroke));
        return g;
    }

    private static int withAlpha(int c, int a) {
        return (c & 0x00FFFFFF) | (a << 24);
    }

    private void cycleTheme() {
        theme = (theme + 1) % THEMES.length;
        sp.edit().putInt("theme", theme).apply();
        applyTheme();
        toast(I18n.t("主题：") + I18n.t(THEME_NAMES[theme]));
    }

    private void applyTheme() {
        stage.setBackgroundColor(bg());
        rain.setRainColor(fg());
        term.setTextColor(fg());
        bannerView.setTextColor(fg());
        chapterView.setTextColor(fg());
        hintView.setTextColor(fg());
        cmdInput.setTextColor(fg());
        cmdInput.setHintTextColor(withAlpha(fg(), 0x66));
        render();
    }

    private void startBoot() {
        clearScreen();
        appendLine(I18n.t("IK SECURE TERMINAL · 本地模拟环境"));
        appendLine("session " + sessionId + I18n.t(" · 目标代号 ") + codename);
        appendLine("");
        final String[] checks = {
                I18n.t("加载内核模块 … OK"),
                I18n.t("初始化虚拟文件系统 … OK"),
                I18n.t("挂载演示数据卷 … OK"),
                I18n.t("生成会话密钥 0x") + Long.toHexString(sessionId * 7919L).toUpperCase(Locale.US) + " … OK",
                I18n.t("锁定虚拟目标 ") + codename + " (" + fakeIp + ") … OK",
                I18n.t("欺骗层就绪，任何操作都只发生在本机内存里"),
        };
        for (int i = 0; i < checks.length; i++) {
            final String line = checks[i];
            final int idx = i;
            ui.postDelayed(() -> {
                if (isFinishing()) return;
                appendLine("[ " + bar(idx + 1, checks.length) + " ] " + line);
                if (idx == checks.length - 1) {
                    appendLine("");
                    chapterHint();
                }
            }, 150L + i * 210L);
        }
    }

    private String bar(int a, int b) {
        int p = a * 100 / b;
        StringBuilder s = new StringBuilder();
        int filled = p / 10;
        for (int i = 0; i < 10; i++) s.append(i < filled ? '█' : '░');
        return s + " " + String.format(Locale.US, "%3d%%", p);
    }

    private void unlock(String key, String title) {
        if (!ach.add(key)) return;
        sp.edit().putStringSet("ach", new java.util.HashSet<>(ach)).apply();
        appendLine("");
        appendLine(I18n.t("🏆 成就解锁：") + title);
    }

    private void listAch() {
        String[][] all = {
                {"ch0", I18n.t("第一章 · 侦察")}, {"ch1", I18n.t("第二章 · 渗透")}, {"ch2", I18n.t("第三章 · 提权")},
                {"ch3", I18n.t("第四章 · 取证")}, {"finish", I18n.t("四章通关")}, {"first_hack", I18n.t("首次渗透")}
        };
        appendLine(I18n.t("成就 ") + ach.size() + "/" + all.length + I18n.t("（纯模拟，不上传）"));
        for (String[] a : all) {
            appendLine((ach.contains(a[0]) ? "  [x] " : "  [ ] ") + a[1]);
        }
    }

    private int curCh() {
        int ch = sp.getInt("chapter", 0);
        return ch < 0 ? 0 : (ch > 3 ? 3 : ch);
    }

    private void chapterHint() {
        int ch = curCh();
        chapterView.setText(I18n.t("剧情 ") + (ch + 1) + "/4 · " + CHAPTERS[ch][0]
                + I18n.t(" · 任务 ") + doneCount(ch) + "/" + (CHAPTERS[ch].length - 1)
                + I18n.t(" · 成就 ") + ach.size() + "/6");
    }

    private int doneCount(int ch) {
        int n = 0;
        for (int i = 1; i < CHAPTERS[ch].length; i++) {
            if (sp.getBoolean("task_" + ch + "_" + CHAPTERS[ch][i], false)) n++;
        }
        return n;
    }

    private void markTask(String cmd) {
        int ch = curCh();
        String[] tasks = CHAPTERS[ch];
        for (int i = 1; i < tasks.length; i++) {
            if (tasks[i].equals(cmd)) sp.edit().putBoolean("task_" + ch + "_" + cmd, true).apply();
        }
        chapterHint();
        if (doneCount(ch) >= tasks.length - 1) {
            if (ch < CHAPTERS.length - 1) {
                sp.edit().putInt("chapter", ch + 1).apply();
                appendLine("");
                appendLine(I18n.t("★ 本章完成 · 评级 ") + rating(ch) + I18n.t(" · 已解锁「") + CHAPTERS[ch + 1][0] + "」");
                unlock("ch" + ch, CHAPTERS[ch][0] + I18n.t(" 完成"));
                chapterHint();
            } else {
                appendLine("");
                appendLine(I18n.t("★ 四章全部完成 · 总评级 ") + rating(ch) + I18n.t(" · 纯模拟演示到此结束"));
                unlock("ch3", I18n.t("第四章 · 取证"));
                unlock("finish", I18n.t("四章通关"));
            }
        }
    }

    private String rating(int ch) {
        int total = CHAPTERS[ch].length - 1;
        int d = Math.max(1, doneCount(ch));
        if (d >= total) return "S";
        if (d * 2 >= total) return "A";
        return "B";
    }

    private void showIme() {
        try {
            cmdInput.requestFocus();
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            im.showSoftInput(cmdInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        } catch (Throwable ignored) {}
    }

    /** 输入框被系统输入法/手势挡住时的兜底：弹窗输入。 */
    private void showCmdDialog() {
        final EditText et = new EditText(this);
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setHint("help / target / scan / hack …");
        et.setTextColor(fg());
        et.setHintTextColor(withAlpha(fg(), 0x66));
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("输入命令"))
                .setView(et)
                .setPositiveButton(I18n.t("执行"), (d, w) -> {
                    String c = et.getText().toString().trim();
                    if (!c.isEmpty()) {
                        cmdInput.setText(c);
                        runCmd();
                    }
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
        et.postDelayed(() -> {
            et.requestFocus();
            try {
                android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                im.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            } catch (Throwable ignored) {}
        }, 200);
    }

    private void runCmd() {
        String raw = cmdInput.getText().toString().trim();
        cmdInput.setText("");
        if (raw.isEmpty()) return;
        // 主动执行命令时才允许跟随到底；普通输出不会把正在翻看的日志拉回去
        stickToBottom = true;
        beep();
        history.add(raw);
        if (history.size() > 60) history.remove(0);
        historyPos = history.size();
        appendLine("root@ik:~# " + raw);
        String lower = raw.toLowerCase(Locale.US);
        depth = 0;
        String alias = sp.getString("alias_" + lower, null);
        if (alias != null && depth < 5) { depth++; lower = alias.toLowerCase(Locale.US); }
        handle(lower);
    }

    private int depth = 0;
    private void handle(String cmd) {
        if (depth > 5) { appendLine(I18n.t("嵌套过深：宏/别名最多 5 层")); return; }
        String[] p = cmd.split("\\s+");
        String c = p[0];
        if (shell != null && SimShell.owns(c)) {
            String out = shell.run(cmd);
            if (out != null) {
                if (!out.isEmpty()) {
                    for (String line : out.split("\\n", -1)) appendLine(line);
                }
                markTask(c);
                return;
            }
        }
        switch (c) {
            case "help":
                appendLine(I18n.t("可用命令（全部为本地模拟）："));
                appendLine(I18n.t("  target     当前虚拟目标信息"));
                appendLine(I18n.t("  status     本章任务与进度"));
                appendLine(I18n.t("  chapter    查看四章剧情"));
                appendLine(I18n.t("  scan       扫描虚拟目标端口"));
                appendLine(I18n.t("  trace      显示一条假路由"));
                appendLine(I18n.t("  exploit    执行一段渗透剧本"));
                appendLine(I18n.t("  hack       分阶段渗透演示"));
                appendLine(I18n.t("  harvest    抓取虚拟凭证样本"));
                appendLine(I18n.t("  decrypt    解密演示数据块"));
                appendLine(I18n.t("  clean      清理演练痕迹"));
                appendLine(I18n.t("  matrix     切换代码雨"));
                appendLine(I18n.t("  rain on/off/密度(0.2-1.2)"));
                appendLine(I18n.t("  theme      切换四色主题"));
                appendLine(I18n.t("  sound/vib  on/off 音效与震动"));
                appendLine(I18n.t("  history    最近命令；export 导出 txt"));
                appendLine(I18n.t("  alias 名=命令 / macro 名=命令;命令 / run 名"));
                appendLine(I18n.t("  ach        查看成就"));
                appendLine(I18n.t("  ping 名  模拟回显；whoami / clear / exit"));
                appendLine("  ls/cd/cat/ps/uname/ifconfig/nmap/ssh/sudo/echo/find/grep…");
                appendLine(I18n.t("           常见 Linux 命令也可直接输，全部走内存假文件系统"));
                appendLine(I18n.t("  —— 5.5.47 新增剧本 ——"));
                appendLine(I18n.t("  recon     被动侦察：域名、指纹、技术栈"));
                appendLine(I18n.t("  portmap   端口测绘：服务与版本"));
                appendLine(I18n.t("  sniff     抓包演示：伪造数据包"));
                appendLine(I18n.t("  inject    进程注入演示：仅内存剧本"));
                appendLine(I18n.t("  vault     凭据库浏览：假账号与假令牌"));
                appendLine(I18n.t("  crack     哈希爆破演示：假哈希"));
                appendLine(I18n.t("  ghost     身份伪装：假 MAC 与假身份"));
                appendLine(I18n.t("  traceback 反溯源：假攻击链"));
                appendLine(I18n.t("  report    生成演练报告：本地汇总"));
                appendLine(I18n.t("  lab       查看演示靶场清单"));
                appendLine(I18n.t("  wipe      清理演练环境：清内存"));
                appendLine(I18n.t("  proxy     代理链演示：假跳板"));
                appendLine(I18n.t("  —— 新增 Linux 仿真（全部本地假回显）——"));
                appendLine("  arch nproc lscpu lsblk lsusb lspci stat file du tree");
                appendLine("  md5sum sha1sum cksum xxd hexdump strings sort uniq cut sed awk diff");
                appendLine("  tar gzip gunzip zip unzip readlink realpath basename dirname");
                appendLine("  route arp traceroute dig nslookup host whois nc iptables ufw");
                appendLine("  w who users last lastlog groups top kill pkill systemctl service");
                appendLine("  journalctl dmesg crontab openssl gpg hashcat john hydra sqlmap");
                appendLine("  nikto msfconsole searchsploit getcap findmnt mount chattr lsattr ssh-keygen");
                break;
            case "ach":
                listAch();
                break;
            case "target":
                appendLine(I18n.t("虚拟目标（本地随机生成，不指向任何真实地址）"));
                appendLine(I18n.t("  代号   ") + codename);
                appendLine(I18n.t("  地址   ") + fakeIp + I18n.t("（文档保留段）"));
                appendLine(I18n.t("  系统   ") + fakeOs);
                appendLine(I18n.t("  会话   ") + sessionId);
                break;
            case "status": {
                int ch = curCh();
                appendLine(I18n.t("章节 ") + (ch + 1) + "/4 · " + CHAPTERS[ch][0]);
                for (int i = 1; i < CHAPTERS[ch].length; i++) {
                    boolean ok = sp.getBoolean("task_" + ch + "_" + CHAPTERS[ch][i], false);
                    appendLine("  [" + (ok ? "✓" : " ") + "] " + CHAPTERS[ch][i]);
                }
                break;
            }
            case "chapter":
                for (int i = 0; i < CHAPTERS.length; i++) {
                    int ch = curCh();
                    String state = i < ch ? I18n.t("已完成") : i == ch ? I18n.t("进行中") : I18n.t("未解锁");
                    appendLine(I18n.t("  第") + (i + 1) + I18n.t("章 ") + CHAPTERS[i][0] + " · " + state);
                }
                break;
            case "scan":
                markTask("scan");
                anim(new String[]{
                        I18n.t("扫描 ") + fakeIp + I18n.t(" · 1000 个常用端口（模拟）"),
                        I18n.t("  22/tcp   开放   伪造 ssh 横幅 OpenSSH_9.3"),
                        I18n.t("  80/tcp   开放   返回 200 · Server: nginx"),
                        I18n.t("  443/tcp  开放   自签证书 · 过期 41 天"),
                        I18n.t("  3306/tcp 过滤   无响应"),
                        I18n.t("  8080/tcp 开放   管理台 /admin 需口令"),
                        I18n.t("扫描完成：4 开放 · 1 过滤（结果由本地脚本生成）"),
                }, 320);
                break;
            case "trace":
                markTask("trace");
                anim(new String[]{
                        "traceroute " + fakeIp + I18n.t("（模拟路径）"),
                        "  1  192.168.1.1      1 ms",
                        "  2  10.0.0.1         4 ms",
                        "  3  172.16.31.9      9 ms",
                        "  4  * * *",
                        "  5  " + fakeIp + "       23 ms",
                        I18n.t("路径结束：5 跳（地址均为演示数据）"),
                }, 260);
                break;
            case "exploit":
                markTask("exploit");
                anim(new String[]{
                        I18n.t("选择载荷 exploit/ik_demo_01 …"),
                        I18n.t("检查目标指纹 … ") + fakeOs,
                        I18n.t("发送探测包 … 200 OK"),
                        I18n.t("利用演示漏洞 CVE-DEMO-0001（虚构编号）"),
                        I18n.t("获得低权限 shell … 成功"),
                        I18n.t("提权脚本运行 … uid=0（仅存在于模拟层）"),
                }, 340);
                break;
            case "hack":
                unlock("first_hack", I18n.t("首次渗透"));
                markTask("hack");
                anim(new String[]{
                        I18n.t("阶段 1/4 侦察 … [██░░░░░░░░] 20%"),
                        I18n.t("阶段 2/4 渗透 … [█████░░░░░] 50%"),
                        I18n.t("阶段 3/4 取证 … [████████░░] 80%"),
                        I18n.t("阶段 4/4 清理 … [██████████] 100%"),
                        I18n.t("演示完成 · 目标是虚构主机 ") + codename + I18n.t(" · 未接触任何真实系统"),
                }, 520);
                break;
            case "harvest":
                markTask("harvest");
                anim(new String[]{
                        I18n.t("遍历虚拟文件系统 /home/demo …"),
                        I18n.t("发现 3 个演示凭据文件"),
                        I18n.t("  demo_token.txt   （假数据）"),
                        I18n.t("  backup.cfg       （假数据）"),
                        I18n.t("  notes.md         （假数据）"),
                        I18n.t("打包到内存会话，不落盘、不外发"),
                }, 320);
                break;
            case "decrypt":
                markTask("decrypt");
                anim(new String[]{
                        I18n.t("读取演示密文块 4096 bytes"),
                        I18n.t("密钥池匹配 … 0xE71A（虚构）"),
                        I18n.t("解密 [███████░░░] 70%"),
                        I18n.t("明文预览：'this is a demo payload, nothing real here'"),
                }, 360);
                break;
            case "clean":
                markTask("clean");
                anim(new String[]{
                        I18n.t("清除会话缓存 …"),
                        I18n.t("重写伪造时间线 …"),
                        I18n.t("撤销演示令牌 …"),
                        I18n.t("痕迹清理完成（仅清理本地内存与日志）"),
                }, 300);
                break;
            case "recon":
                anim(new String[]{
                        I18n.t("被动侦察 ") + codename + I18n.t(" · 不发送任何真实请求"),
                        "  whois  " + codename.toLowerCase(Locale.US) + I18n.t(".demo · 注册商 DEMO REGISTRY"),
                        "  DNS    " + fakeIp + I18n.t(" · A 记录 1 条 · CNAME 0 条"),
                        I18n.t("  指纹   nginx/1.24 · PHP/8.1 · OpenSSH_9.3（假）"),
                        I18n.t("  证书   CN=demo.local · 自签 · 剩余 41 天"),
                        I18n.t("  邮箱   ops@demo.local（虚构）"),
                        I18n.t("侦察完成：全部信息由本地假数据生成"),
                }, 300);
                break;
            case "portmap":
                markTask("scan");
                anim(new String[]{
                        I18n.t("端口测绘 ") + fakeIp + I18n.t(" · 模拟扫描"),
                        I18n.t("  21/tcp   ftp      vsftpd 3.0.3（假）"),
                        I18n.t("  22/tcp   ssh      OpenSSH_9.3（假）"),
                        I18n.t("  80/tcp   http     nginx 1.24（假）"),
                        I18n.t("  443/tcp  https    nginx 1.24 · 自签证书"),
                        I18n.t("  3306/tcp mysql    过滤 · 无响应"),
                        I18n.t("  6379/tcp redis    开放 · 未授权（剧本）"),
                        I18n.t("  8080/tcp http-alt 管理台 /admin（剧本）"),
                        I18n.t("测绘完成：6 开放 · 2 过滤 · 未连接真实主机"),
                }, 310);
                break;
            case "sniff":
                markTask("trace");
                anim(new String[]{
                        I18n.t("抓包演示 · 只展示伪造报文，不监听真实网卡"),
                        "  10.0.0.5:53122 → 10.0.0.8:22   SSHv2  banner",
                        "  10.0.0.5:53122 → 10.0.0.8:22   KEX_ECDH_REPLY",
                        "  10.0.0.8:22   → 10.0.0.5:53122  SSH2_MSG_USERAUTH_REQUEST",
                        "  10.0.0.9:443  → 10.0.0.5:53122  TLS ClientHello",
                        "  10.0.0.5:53122 → 10.0.0.9:443   TLS ServerHello",
                        I18n.t("抓包结束：5 个演示报文 · 未读取任何真实流量"),
                }, 280);
                break;
            case "inject":
                markTask("exploit");
                anim(new String[]{
                        I18n.t("进程注入演示 · 目标为本机虚构进程 demo-lab"),
                        I18n.t("  PID 1201 · 架构 aarch64 · 权限 root（剧本）"),
                        I18n.t("  分配远程内存 0x7f00d000 … 成功"),
                        I18n.t("  写入演示载荷 4096 bytes … 成功"),
                        I18n.t("  创建远程线程 … 返回 0"),
                        I18n.t("  回连 10.0.0.5:4444（模拟地址）"),
                        I18n.t("注入完成：仅动画与假回显，未操作真实进程"),
                }, 340);
                break;
            case "vault":
                markTask("harvest");
                anim(new String[]{
                        I18n.t("凭据库 /opt/lab/vault（本地虚构数据）"),
                        I18n.t("  svc_backup  : ********（假）"),
                        I18n.t("  deploy_user : ********（假）"),
                        I18n.t("  api_token   : demo_9f2c…（假）"),
                        I18n.t("  ssh_key     : id_demo（假指纹）"),
                        I18n.t("共 4 条 · 全部为占位数据，未读取系统钥匙串"),
                }, 300);
                break;
            case "crack":
                markTask("decrypt");
                anim(new String[]{
                        I18n.t("哈希爆破演示 · 字典 /opt/lab/demo-wordlist.txt"),
                        I18n.t("  加载假哈希 2 条 · 算法 SHA-256（演示）"),
                        I18n.t("  字典 4 条 · 规则 0 条"),
                        I18n.t("  尝试 [██░░░░░░░░] 25%"),
                        I18n.t("  尝试 [██████░░░░] 60%"),
                        I18n.t("  命中 demo123 → 假哈希 1"),
                        I18n.t("  命中 root123 → 假哈希 2"),
                        I18n.t("完成：2/2（假哈希、假字典，未读取真实密码）"),
                }, 330);
                break;
            case "ghost":
                anim(new String[]{
                        I18n.t("身份伪装演示 · 仅修改显示层"),
                        I18n.t("  主机名  ") + codename.toLowerCase(Locale.US) + "-ghost",
                        I18n.t("  MAC     02:00:00:00:00:01（本地管理地址）"),
                        I18n.t("  用户名  svc_guest"),
                        I18n.t("  时区    UTC"),
                        I18n.t("提示：不会修改手机真实网络身份或系统设置"),
                }, 290);
                break;
            case "traceback":
                markTask("clean");
                anim(new String[]{
                        I18n.t("反溯源演示 · 构造一条假攻击链"),
                        I18n.t("  入口  10.0.0.9:443  → 反向代理"),
                        I18n.t("  跳板  172.16.31.9   → 假 VPN 出口"),
                        I18n.t("  落地  10.0.0.5      → 演示网关"),
                        I18n.t("  归属  DEMO-ASN-0001（虚构）"),
                        I18n.t("  结论  攻击源为本地剧本，不对应真实 IP"),
                }, 300);
                break;
            case "report":
                anim(new String[]{
                        I18n.t("演练报告 · 本地生成"),
                        I18n.t("  目标    ") + codename + " / " + fakeIp,
                        I18n.t("  系统    ") + fakeOs,
                        I18n.t("  章节    ") + (curCh() + 1) + "/4 · " + CHAPTERS[curCh()][0],
                        I18n.t("  已完成  ") + doneCount(curCh()) + "/" + (CHAPTERS[curCh()].length - 1),
                        I18n.t("  结论    演示环境，未接触真实设备、账号或网络"),
                        I18n.t("  导出    输入 export 可保存本次终端日志"),
                }, 320);
                break;
            case "lab":
                anim(new String[]{
                        I18n.t("演示靶场清单 /opt/lab/targets.json（虚构）"),
                        "  HQ-DEMO     10.0.0.5   gateway",
                        "  VAULT-DEMO  10.0.0.8   storage",
                        "  EDGE-DEMO   10.0.0.9   proxy",
                        "  LAB-DEMO    10.0.0.12  ci-runner",
                        "  HONEY-DEMO  10.0.0.77  honeypot",
                        I18n.t("提示：这些地址不会响应任何真实请求"),
                }, 300);
                break;
            case "wipe":
                markTask("clean");
                anim(new String[]{
                        I18n.t("清理演练环境 · 只清内存与本地日志"),
                        I18n.t("  清除会话变量 12 个"),
                        I18n.t("  重置假文件系统 3 个目录"),
                        I18n.t("  覆盖演示令牌 4 条"),
                        I18n.t("  刷新时间线 … 完成"),
                        I18n.t("清理完成：未删除手机真实文件，未改系统设置"),
                }, 280);
                break;
            case "proxy":
                markTask("trace");
                anim(new String[]{
                        I18n.t("代理链演示 · 不建立真实连接"),
                        I18n.t("  local  →  127.0.0.1:1080   （假）"),
                        I18n.t("  hop1   →  10.0.0.9:8080    （假）"),
                        I18n.t("  hop2   →  172.16.31.9:3128 （假）"),
                        I18n.t("  exit   →  10.0.0.5:443     （假）"),
                        I18n.t("  延迟   12 ms / 23 ms / 41 ms（生成值）"),
                        I18n.t("代理链就绪：仅展示跳点，不转发任何流量"),
                }, 300);
                break;
            case "matrix":
                toggleRain();
                break;
            case "rain":
                if (p.length > 1) {
                    if (p[1].equals("on")) setRain(true);
                    else if (p[1].equals("off")) setRain(false);
                    else {
                        try {
                            float d = Math.max(0.2f, Math.min(1.2f, Float.parseFloat(p[1])));
                            sp.edit().putFloat("rain_density", d).apply();
                            rain.setDensity(d);
                            toast(I18n.t("代码雨密度 ") + d);
                        } catch (Throwable t) { appendLine(I18n.t("用法：rain on | off | 0.2-1.2")); }
                    }
                } else appendLine(I18n.t("代码雨：") + (sp.getBoolean("rain", true) ? I18n.t("开") : I18n.t("关"))
                        + I18n.t(" · 密度 ") + sp.getFloat("rain_density", 0.55f));
                break;
            case "theme":
                cycleTheme();
                break;
            case "sound": {
                boolean s = !sp.getBoolean("sound", true);
                sp.edit().putBoolean("sound", s).apply();
                appendLine(I18n.t("键盘音效：") + (s ? "开" : "关"));
                break;
            }
            case "vib": {
                boolean v = !sp.getBoolean("vib", true);
                sp.edit().putBoolean("vib", v).apply();
                appendLine(I18n.t("按键震动：") + (v ? "开" : "关"));
                break;
            }
            case "history":
                for (int i = Math.max(0, history.size() - 20); i < history.size(); i++) {
                    appendLine("  " + (i + 1) + "  " + history.get(i));
                }
                break;
            case "export":
                exportLog();
                break;
            case "alias":
                if (cmd.contains("=")) {
                    String body = cmd.substring(cmd.indexOf(' ') + 1);
                    String[] kv = body.split("=", 2);
                    sp.edit().putString("alias_" + kv[0].trim(), kv[1].trim()).apply();
                    appendLine(I18n.t("别名已保存：") + kv[0].trim() + " → " + kv[1].trim());
                } else appendLine(I18n.t("用法：alias ll=scan"));
                break;
            case "macro":
                if (cmd.contains("=")) {
                    String body = cmd.substring(cmd.indexOf(' ') + 1);
                    String[] kv = body.split("=", 2);
                    sp.edit().putString("macro_" + kv[0].trim(), kv[1].trim()).apply();
                    appendLine(I18n.t("宏已保存：") + kv[0].trim() + " → " + kv[1].trim());
                } else appendLine(I18n.t("用法：macro demo=scan;decrypt;whoami"));
                break;
            case "run": {
                if (p.length < 2) { appendLine(I18n.t("用法：run demo")); break; }
                String macro = sp.getString("macro_" + p[1], null);
                if (macro == null) { appendLine(I18n.t("没有这个宏：") + p[1]); break; }
                appendLine(I18n.t("回放宏 ") + p[1] + " …");
                for (String one : macro.split(";")) {
                    if (depth > 5) { appendLine(I18n.t("宏嵌套过深，已停止")); break; }
                    appendLine("root@ik:~# " + one);
                    depth++;
                    handle(one.trim().toLowerCase(Locale.US));
                }
                break;
            }
            case "whoami":
                markTask("whoami");
                appendLine(I18n.t("uid=0(root) gid=0(root) 组=root"));
                appendLine(I18n.t("主机 ") + codename + I18n.t(" · 会话 ") + sessionId);
                appendLine(I18n.t("说明：这是模拟身份，来自演示模板，和你手机的真实权限无关。"));
                break;
            case "ping":
                markTask("trace");
                appendLine("PING " + (p.length > 1 ? p[1] : codename)
                        + I18n.t(" · 64 bytes · time=8ms（模拟回显，不发包）"));
                break;
            case "clear":
                clearScreen();
                break;
            case "exit":
                if (System.currentTimeMillis() - exitAt < 2200) finish();
                else {
                    exitAt = System.currentTimeMillis();
                    appendLine(I18n.t("会话日志会保留，再输入一次 exit 确认退出。"));
                }
                break;
            default:
                appendLine("command not found: " + c + I18n.t("（输入 help 查看全部）"));
        }
    }

    private void toggleRain() { setRain(!sp.getBoolean("rain", true)); }

    private void setRain(boolean on) {
        sp.edit().putBoolean("rain", on).apply();
        rain.setRunning(on);
        appendLine(I18n.t("代码雨：") + (on ? "开启" : "关闭"));
    }

    /** 逐行打字：形成终端刷屏感 */
    private void anim(final String[] lines, final int delay) {
        for (int i = 0; i < lines.length; i++) {
            final String line = lines[i];
            ui.postDelayed(() -> { if (!isFinishing()) appendLine(line); }, delay * (long) i);
        }
    }

    private void appendLine(final String text) {
        pending.append(text).append('\n');
        historyLog.append(ts()).append(text).append('\n');
        pump();
    }

    private String ts() {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        return "[" + f.format(new Date()) + "][" + sessionId + "] ";
    }

    private void pump() {
        if (typing) return;
        typing = true;
        ui.post(new Runnable() {
            @Override public void run() {
                if (pending.length() == 0 || isFinishing()) {
                    typing = false;
                    render();
                    return;
                }
                int n = Math.min(40, pending.length());
                display.append(pending, 0, n);
                pending.delete(0, n);
                render();
                ui.postDelayed(this, 60);
            }
        });
    }

    private void render() {
        if (term == null) return;
        // 不再每 520ms 重设整段文本做光标闪烁：整段 setText 会重新排版，
        // 日志一长就会周期性把滚动位置顶来顶去。光标固定显示，只在有新输出时刷新。
        term.setText(display.toString() + "▊");
        if (stickToBottom) scheduleScrollToBottom();
    }

    /** 合并同一帧内的多次滚动请求，避免 60ms 一次的输出把 ScrollView 反复拉到底。 */
    private void scheduleScrollToBottom() {
        if (scrollPosted || termScroll == null) return;
        scrollPosted = true;
        termScroll.post(() -> {
            scrollPosted = false;
            if (stickToBottom && termScroll != null) {
                termScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void clearScreen() {
        display.setLength(0);
        pending.setLength(0);
        typing = false;
        render();
    }

    private void recall(int dir) {
        if (history.isEmpty()) return;
        historyPos = Math.max(0, Math.min(history.size(), historyPos + dir));
        cmdInput.setText(historyPos >= history.size() ? "" : history.get(historyPos));
        cmdInput.setSelection(cmdInput.getText().length());
    }

    private void complete() {
        String cur = cmdInput.getText().toString().trim().toLowerCase(Locale.US);
        if (cur.isEmpty()) return;
        for (String c : CMD_NAMES) {
            if (c.startsWith(cur)) {
                cmdInput.setText(c + " ");
                cmdInput.setSelection(cmdInput.getText().length());
                return;
            }
        }
        String shellCmd = SimShell.matchShell(cur);
        if (shellCmd != null) {
            cmdInput.setText(shellCmd + " ");
            cmdInput.setSelection(cmdInput.getText().length());
            return;
        }
        toast(I18n.t("没有匹配的命令"));
    }

    private void beep() {
        if (sp.getBoolean("sound", true)) {
            try {
                if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 22);
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 28);
            } catch (Throwable ignored) {}
        }
        if (sp.getBoolean("vib", true)) {
            try {
                Vibrator vb = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (vb != null) vb.vibrate(8);
            } catch (Throwable ignored) {}
        }
    }

    private void copyAll() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("hacker-log", display.toString()));
            toast(I18n.t("已复制全部输出"));
        } catch (Throwable ignored) {}
    }

    private void exportLog() {
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("黑客系统"));
            dir.mkdirs();
            File f = new File(dir, "session_" + sessionId + ".txt");
            try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(historyLog.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            appendLine(I18n.t("已导出：") + f.getAbsolutePath());
            toast(I18n.t("日志已导出"));
        } catch (Throwable t) {
            appendLine(I18n.t("导出失败：") + t);
        }
    }

    private void explain() {
        try {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("这是纯模拟终端"))
                    .setMessage(I18n.t("· 不联网、不读取你的真实设备信息\n")
                            + I18n.t("· 不扫描任何真实地址、不调用 Shizuku 或 root\n")
                            + I18n.t("· 目标、IP、日志时间线全部本地随机生成\n")
                            + I18n.t("· 所有“入侵”输出都是预设剧本，用于整蛊和演示"))
                    .setPositiveButton(I18n.t("知道了"), (d, w) -> sp.edit().putBoolean("explained", true).apply())
                    .show();
        } catch (Throwable ignored) {}
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override protected void onPause() {
        super.onPause();
        if (rain != null) rain.setRunning(false);
        sp.edit().putString("last_log", historyLog.toString()).apply();
    }

    @Override protected void onResume() {
        super.onResume();
        if (rain != null) rain.setRunning(sp.getBoolean("rain", true));
        // 不再在 onResume 抢焦点：从弹窗/后台回来时自动聚焦会连带弹键盘，把整页顶一下
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (rain != null) rain.release();
        if (tone != null) { try { tone.release(); } catch (Throwable ignored) {} }
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
