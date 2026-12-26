package com.roomarchive.server;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 终端。默认就是「本机」：走已激活的特权核心 / Shizuku 通道，在本机直接跑 shell，
 * 不需要连电脑、不需要配对。右侧「远程」只是附加功能，填 IP:端口 去连别的设备。
 */
public class AdbTerminalActivity extends BaseActivity {

    private String t(String zh) { return I18n.tr(this, zh); }

    private TextView outView, statusText, connectBtn, modeChip;
    private ScrollView outScroll;
    private EditText hostInput, cmdInput;
    private LinearLayout remoteRow;

    private android.text.SpannableStringBuilder buf = new android.text.SpannableStringBuilder();
    private final java.util.List<android.text.SpannableStringBuilder> sessions = new java.util.ArrayList<>();
    private int sessionIdx = 0;
    private LinearLayout sessionRow;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<String> history = new ArrayList<>();
    private int histIndex = -1;

    private AdbClient adb;
    private boolean localMode = true;
    private boolean connected = false;
    private boolean running = false;
    private volatile boolean stopFlag = false;
    private boolean expandAll = false;
    private TextView sendBtn, stopChip, foldChip;
    private LinearLayout favRow, sugRow;
    private int fontSize = 12;
    /** 输出节流：先攒批，80ms 合并渲染一次，logcat/top 这类洪流不再卡 UI */
    private final java.util.ArrayList<android.text.SpannableString> pendingOut = new java.util.ArrayList<>();
    private boolean flushScheduled = false;
    private static final int FLUSH_MS = 80;
    private static final int MAX_PENDING = 400;

    private static final String PREF = "term_pref";
    private static final String KEY_FAV = "fav";
    private static final String KEY_HOST = "host";

    private static final String[] COMMANDS = {
            "wm size", "wm density 420", "wm density reset", "settings get global policy_control",
            "settings put global policy_control immersive.navigation=*",
            "settings put global policy_control null*", "settings put system screen_off_timeout 1800000",
            "dumpsys battery", "dumpsys wifi", "dumpsys meminfo", "dumpsys activity top",
            "pm list packages -3", "pm list packages", "pm path com.roomarchive.server",
            "pm trim-caches 999G", "am kill-all", "am start -a android.intent.action.MAIN -c android.intent.category.HOME",
            "getprop ro.product.model", "getprop ro.product.brand", "getprop ro.build.version.release",
            "getprop ro.build.version.sdk", "getprop ro.product.cpu.abi", "getprop dalvik.vm.heapsize",
            "ip -f inet addr show wlan0", "ip route", "ping -c 3 8.8.8.8",
            "id", "whoami", "cat /proc/meminfo", "df -h", "ls -l /sdcard/Download",
            "logcat -d -t 80", "logcat -c", "input keyevent 3", "input keyevent 26",
            "svc power stayon true", "svc power stayon false", "cmd wifi status",
            "settings list global", "settings list system", "service list"
    };

    private static final String PROMPT = "$ ";
    private static final int MAX_CHARS = 120000;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, t("终端"));
        build();
        adb = new AdbClient(new AdbClient.Listener() {
            @Override public void onText(String text) {
                append(text);
                if (text.endsWith("\n") && text.length() == 1) append(PROMPT);
            }
            @Override public void onStatus(String status) { ui.post(() -> statusText.setText(status)); }
            @Override public void onClosed(String reason) {
                ui.post(() -> {
                    connected = false;
                    statusText.setText(reason);
                    connectBtn.setText(t("连接"));
                    append(PROMPT);
                });
            }
        });
        try {
            String pre = getIntent() == null ? null : getIntent().getStringExtra("cmd");
            if (pre != null && pre.length() > 0 && cmdInput != null) cmdInput.setText(pre);
        } catch (Throwable ignored) {}
        statusText.setText(t("本机 · 直接执行"));
        restoreHistory();
        append(localHint());
    }

    private String localHint() {
        boolean ok = PrivChannel.authorized();
        String src = PrivChannel.source(this);
        return t("本机模式：") + (ok
                ? t("特权通道已激活（") + (src.length() > 0 ? src : t("任一通道")) + t("），输入命令回车即可。\n")
                : (PrivChannel.installed(this)
                        ? t("特权通道已装但没激活/没授权，命令会失败；去「内置特权」或 Shizuku 激活授权。\n")
                        : t("未检测到特权通道（核心 / Shizuku 任一即可），命令会失败。\n")))
                + PROMPT;
    }

    /** 执行失败时补一行诊断，别让用户猜是哪一侧的问题 */
    private String diagLine() {
        StringBuilder sb = new StringBuilder(t("· 诊断：通道="));
        String src = PrivChannel.source(this);
        sb.append(src.length() > 0 ? src : (PrivChannel.installed(this) ? t("已装未连接") : t("未安装")));
        sb.append(t("，核心=")).append(PrivChannel.installedCore(this) ? t("有") : t("无"));
        sb.append("，Shizuku=").append(PrivChannel.installedOfficial(this) ? t("有") : t("无"));
        if (PrivChannel.bothInstalled(this)) sb.append(t("（两侧并存，建议只留一个）"));
        return sb.toString();
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(14), dp(12), dp(14), dp(8));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(26);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setGravity(Gravity.CENTER);
        back.setTextColor(Tools.isDark(this) ? 0xFFF3F7FF : 0xFF0B1526);
        back.setBackground(Tools.liquidGlassCard(this, 20));
        back.setOnClickListener(v -> finish());
        topBar.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));

        TextView title = new TextView(this);
        title.setText(t("终端"));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1);
        tlp.leftMargin = dp(10);
        topBar.addView(title, tlp);

        statusText = new TextView(this);
        statusText.setTextSize(11);
        statusText.setTextColor(Tools.subTextColor(this));
        topBar.addView(statusText);

        modeChip = UiKit.chip(this, t("本机"), Tools.accentColor(this));
        modeChip.setOnClickListener(v -> toggleMode());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
        mlp.leftMargin = dp(8);
        topBar.addView(modeChip, mlp);
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        // 远程连接行（默认隐藏）
        remoteRow = new LinearLayout(this);
        remoteRow.setOrientation(LinearLayout.HORIZONTAL);
        remoteRow.setGravity(Gravity.CENTER_VERTICAL);
        remoteRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams rrlp = new LinearLayout.LayoutParams(-1, -2);
        rrlp.topMargin = dp(8);

        hostInput = new EditText(this);
        hostInput.setHint(t("目标 IP，如 192.168.1.50:5555"));
        hostInput.setTextSize(13);
        hostInput.setSingleLine(true);
        hostInput.setTypeface(Typeface.MONOSPACE);
        hostInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostInput.setTextColor(Tools.textColor(this));
        hostInput.setHintTextColor(Tools.subTextColor(this));
        hostInput.setPadding(dp(12), dp(9), dp(12), dp(9));
        hostInput.setBackground(Tools.liquidGlassCard(this, 16));
        remoteRow.addView(hostInput, new LinearLayout.LayoutParams(0, -2, 1));

        String lastHost = prefs().getString(KEY_HOST, "");
        if (lastHost != null) hostInput.setText(lastHost);
        connectBtn = UiKit.button(this, t("连接"), true, this::toggleConnect);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(74), dp(42));
        blp.leftMargin = dp(8);
        remoteRow.addView(connectBtn, blp);
        root.addView(remoteRow, rrlp);

        // 输出区
        LinearLayout termCard = UiKit.panel(this);
        termCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(-1, 0, 1);
        tclp.topMargin = dp(10);

        outView = new TextView(this);
        outView.setTextSize(12);
        outView.setTypeface(Typeface.MONOSPACE);
        outView.setTextColor(0xFF4ADE80);
        outView.setTextIsSelectable(true);
        outView.setLineSpacing(dp(2), 1f);

        sessionRow = new LinearLayout(this);
        sessionRow.setOrientation(LinearLayout.HORIZONTAL);
        sessionRow.setPadding(0, 0, 0, dp(6));
        termCard.addView(sessionRow, new LinearLayout.LayoutParams(-1, -2));
        sessions.add(buf);
        refreshSessionTabs();

        outScroll = new ScrollView(this);
        outScroll.setFillViewport(true);
        outScroll.addView(outView, new ScrollView.LayoutParams(-1, -2));
        termCard.addView(outScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(termCard, tclp);

        // 输入区
        LinearLayout inputCard = UiKit.panel(this);
        inputCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(-1, -2);
        iclp.topMargin = dp(8);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_VERTICAL);

        cmdInput = new EditText(this);
        cmdInput.setHint(t("输入命令，如 wm density"));
        cmdInput.setTextSize(13);
        cmdInput.setSingleLine(true);
        cmdInput.setTypeface(Typeface.MONOSPACE);
        cmdInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        cmdInput.setTextColor(Tools.textColor(this));
        cmdInput.setHintTextColor(Tools.subTextColor(this));
        cmdInput.setPadding(dp(12), dp(9), dp(12), dp(9));
        cmdInput.setBackground(Tools.liquidGlassCard(this, 16));
        cmdInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        cmdInput.setOnEditorActionListener((v, actionId, ev) -> { submit(); return true; });
        cmdInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { refreshSuggest(e == null ? "" : e.toString()); }
        });
        row3.addView(cmdInput, new LinearLayout.LayoutParams(0, -2, 1));

        TextView send = UiKit.button(this, t("运行"), true, this::submit);
        sendBtn = send;
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(68), dp(42));
        sendLp.leftMargin = dp(8);
        row3.addView(send, sendLp);
        inputCard.addView(row3);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quick.setPadding(0, dp(9), 0, 0);

        TextView q1 = UiKit.chip(this, t("上一条"), Tools.accentColor(this));
        q1.setOnClickListener(v -> recall());
        quick.addView(q1, chipLp());

        TextView q2 = UiKit.chip(this, t("设备型号"), Tools.accentColor(this));
        q2.setOnClickListener(v -> fill("getprop ro.product.model"));
        quick.addView(q2, chipLp());

        TextView q3 = UiKit.chip(this, t("已装应用"), Tools.accentColor(this));
        q3.setOnClickListener(v -> fill("pm list packages -3"));
        quick.addView(q3, chipLp());

        TextView q4 = UiKit.chip(this, t("清屏"), Tools.accentColor(this));
        q4.setOnClickListener(v -> clear());
        quick.addView(q4, chipLp());

        TextView qa = UiKit.chip(this, "A+", Tools.accentColor(this));
        qa.setOnClickListener(v -> zoom(1));
        quick.addView(qa, chipLp());

        TextView qb = UiKit.chip(this, "A−", Tools.accentColor(this));
        qb.setOnClickListener(v -> zoom(-1));
        quick.addView(qb, chipLp());
        inputCard.addView(quick);

        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout quick2 = new LinearLayout(this);
        quick2.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(quick2);
        String[][] cmds = {
                {t("改密度"), "wm density 420"},
                {t("恢复密度"), "wm density reset"},
                {t("隐藏导航"), "settings put global policy_control immersive.navigation=*"},
                {t("显示导航"), "settings put global policy_control null*"},
                {t("电池"), "dumpsys battery"},
                {t("内存"), "dumpsys meminfo | head -25"},
                {t("杀后台"), "am kill-all"},
                {t("清缓存"), "pm trim-caches 999G"},
                {t("屏幕"), "wm size; wm density"},
                {t("身份"), "id"},
                {"WLAN IP", "ip -f inet addr show wlan0 | grep inet"},
        };
        for (String[] c : cmds) {
            TextView chip = UiKit.chip(this, c[0], Tools.accentColor(this));
            chip.setOnClickListener(v -> fill(c[1]));
            quick2.addView(chip, chipLp());
        }
        TextView qStop = UiKit.chip(this, t("停止"), Tools.accentColor(this));
        qStop.setOnClickListener(v -> requestStop());
        quick2.addView(qStop, chipLp());
        stopChip = qStop;
        qStop.setAlpha(0.55f);

        TextView qFold = UiKit.chip(this, t("展开全部"), Tools.accentColor(this));
        qFold.setOnClickListener(v -> toggleFold());
        quick2.addView(qFold, chipLp());
        foldChip = qFold;

        TextView qExp = UiKit.chip(this, t("导出日志"), Tools.accentColor(this));
        qExp.setOnClickListener(v -> exportLog());
        quick2.addView(qExp, chipLp());

        TextView qFavAdd = UiKit.chip(this, t("★ 收藏"), Tools.accentColor(this));
        qFavAdd.setOnClickListener(v -> addFavorite());
        quick2.addView(qFavAdd, chipLp());

        TextView copy = UiKit.chip(this, t("复制全部"), Tools.accentColor(this));
        copy.setOnClickListener(v -> copyAll());
        quick2.addView(copy, chipLp());
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(-1, -2);
        hslp.topMargin = dp(7);
        inputCard.addView(hsv, hslp);

        // 收藏夹
        favRow = new LinearLayout(this);
        favRow.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView favHsv = new android.widget.HorizontalScrollView(this);
        favHsv.setHorizontalScrollBarEnabled(false);
        favHsv.addView(favRow);
        LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(-1, -2);
        favLp.topMargin = dp(6);
        inputCard.addView(favHsv, favLp);
        rebuildFav();

        // 补全候选
        sugRow = new LinearLayout(this);
        sugRow.setOrientation(LinearLayout.HORIZONTAL);
        sugRow.setVisibility(View.GONE);
        android.widget.HorizontalScrollView sugHsv = new android.widget.HorizontalScrollView(this);
        sugHsv.setHorizontalScrollBarEnabled(false);
        sugHsv.addView(sugRow);
        LinearLayout.LayoutParams sugLp = new LinearLayout.LayoutParams(-1, -2);
        sugLp.topMargin = dp(6);
        inputCard.addView(sugHsv, sugLp);

        root.addView(inputCard, iclp);

        setContentView(root);
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        return lp;
    }

    private void zoom(int d) {
        fontSize = Math.max(10, Math.min(18, fontSize + d));
        outView.setTextSize(fontSize);
    }

    private void fill(String cmd) {
        cmdInput.setText(cmd);
        cmdInput.setSelection(cmd.length());
    }

    private void recall() {
        if (history.isEmpty()) { append(t("（还没有历史命令）\n") + PROMPT); return; }
        histIndex = histIndex <= 0 ? history.size() - 1 : histIndex - 1;
        fill(history.get(histIndex));
    }

    // ================= 模式 =================

    private void toggleMode() {
        localMode = !localMode;
        remoteRow.setVisibility(localMode ? View.GONE : View.VISIBLE);
        if (localMode) {
            if (connected) { adb.close(); connected = false; connectBtn.setText(t("连接")); }
            statusText.setText(t("本机 · 直接执行"));
            append(localHint());
        } else {
            statusText.setText(connected ? t("已连接") : t("未连接"));
            append(t("远程模式：填目标设备的 IP:端口 再点连接。\n") + PROMPT);
        }
        modeChip.setText(localMode ? t("本机") : t("远程"));
    }

    private void toggleConnect() {
        if (connected) {
            adb.close();
            connected = false;
            connectBtn.setText(t("连接"));
            return;
        }
        String raw = hostInput.getText().toString().trim();
        if (raw.isEmpty()) { statusText.setText(t("先填目标设备 IP，例如 192.168.1.50:5555")); return; }
        raw = raw.replace('：', ':');
        String host = raw;
        int port = 5555;
        if (raw.contains(":")) {
            String[] parts = raw.split(":");
            host = parts[0];
            try { port = Integer.parseInt(parts[1]); } catch (Throwable ignored) { port = 5555; }
        }
        prefs().edit().putString(KEY_HOST, raw).apply();
        statusText.setText(t("正在连接 ") + host + ":" + port + " …");
        connectBtn.setText(t("断开"));
        connected = true;
        adb.connect(this, host, port);
        statusText.setText(t("连接中 ") + host + ":" + port);
        ui.postDelayed(() -> {
            if (adb != null && adb.isReady()) adb.shell("getprop ro.product.model; getprop ro.product.brand");
        }, 2500);
    }

    // ================= 执行 =================

    private void submit() {
        if (running) { statusText.setText(t("上一条还在执行…")); return; }
        String raw = cmdInput.getText().toString();
        if (raw == null) return;
        raw = raw.replace("\r", "");
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        for (String one : raw.split("\n")) {
            String t = one.trim();
            if (!t.isEmpty()) lines.add(t);
        }
        if (lines.isEmpty()) return;
        if (isDangerous(lines)) {
            String joined = text(lines);
            new android.app.AlertDialog.Builder(this)
                    .setTitle(t("这条命令有风险"))
                    .setMessage(joined + t("\n\n执行后可能清数据、改系统设置或重启设备，确定要跑吗？"))
                    .setPositiveButton(t("仍然执行"), (d, w) -> execLines(lines))
                    .setNegativeButton(t("取消"), null)
                    .show();
            return;
        }
        execLines(lines);
    }

    private String text(java.util.ArrayList<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String t : lines) sb.append(t).append('\n');
        return sb.toString().trim();
    }

    private boolean isDangerous(java.util.ArrayList<String> lines) {
        for (String t : lines) {
            String low = t.toLowerCase(java.util.Locale.US);
            if (low.startsWith("rm -rf") || low.startsWith("rm -r") || low.contains(" pm clear")
                    || low.startsWith("pm clear") || low.startsWith("pm uninstall")
                    || low.contains(" pm uninstall") || low.startsWith("reboot")
                    || low.startsWith("shutdown") || low.startsWith("mkfs")
                    || low.startsWith("dd if") || low.startsWith("settings put")
                    || low.contains(" settings put")) return true;
        }
        return false;
    }

    private void refreshSessionTabs() {
        if (sessionRow == null) return;
        sessionRow.removeAllViews();
        for (int i = 0; i < sessions.size(); i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(t("会话 ") + (i + 1));
            t.setTextSize(11);
            t.setPadding(dp(10), dp(5), dp(10), dp(5));
            boolean cur = i == sessionIdx;
            t.setTextColor(cur ? 0xFF0B1020 : Tools.subTextColor(this));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(10));
            bg.setColor(cur ? 0xFF6EE7FF : 0x00000000);
            bg.setStroke(dp(1), cur ? 0xFF6EE7FF : 0x33FFFFFF);
            t.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            t.setOnClickListener(v -> switchSession(idx));
            t.setOnLongClickListener(v -> {
                if (sessions.size() <= 1) return true;
                sessions.remove(idx);
                if (sessionIdx >= sessions.size()) sessionIdx = sessions.size() - 1;
                buf = sessions.get(sessionIdx);
                outView.setText(buf);
                refreshSessionTabs();
                return true;
            });
            sessionRow.addView(t, lp);
        }
        TextView add = new TextView(this);
        add.setText(t("＋ 新会话"));
        add.setTextSize(11);
        add.setTextColor(0xFF6EE7FF);
        add.setPadding(dp(8), dp(5), dp(8), dp(5));
        add.setOnClickListener(v -> {
            if (sessions.size() >= 6) { toastMsg(t("最多 6 个会话")); return; }
            sessions.add(new android.text.SpannableStringBuilder());
            sessionIdx = sessions.size() - 1;
            buf = sessions.get(sessionIdx);
            outView.setText(buf);
            refreshSessionTabs();
        });
        sessionRow.addView(add);
    }

    private void switchSession(int i) {
        if (i < 0 || i >= sessions.size()) return;
        sessionIdx = i;
        buf = sessions.get(i);
        outView.setText(buf);
        refreshSessionTabs();
    }

    private void toastMsg(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void execLines(java.util.ArrayList<String> lines) {
        cmdInput.setText("");
        for (String t : lines) {
            history.add(t);
            P0.action(t("终端"), t("提交"), t);
            append(PROMPT + t + "\n");
        }
        while (history.size() > 40) history.remove(0);
        histIndex = history.size();
        saveHistory();
        if (localMode) runLocalChain(lines);
        else if (adb.isReady()) {
            for (String t : lines) adb.shell(t);
        } else append(t("（还没连上设备，先点「连接」）\n") + PROMPT);
    }

    private void runLocalChain(java.util.ArrayList<String> cmds) {
        if (!ShizukuManager.isConnected()) {
            P0.action(t("终端"), t("执行被拒"), t("特权通道未连接"));
            append(t("特权通道未连接（核心 / Shizuku 任一即可）：先激活对应通道\n")
                    + diagLine() + "\n" + PROMPT);
            return;
        }
        if (!ShizukuManager.isAuthorized()) {
            P0.action(t("终端"), t("执行被拒"), t("特权通道未授权"));
            append(t("IK 还没被特权通道授权：去「内置特权」或 Shizuku 弹窗点允许\n")
                    + diagLine() + "\n" + PROMPT);
            return;
        }
        running = true;
        stopFlag = false;
        if (sendBtn != null) { sendBtn.setEnabled(false); sendBtn.setAlpha(0.5f); }
        if (stopChip != null) { stopChip.setAlpha(1f); }
        statusText.setText(cmds.size() > 1 ? t("执行中 0/") + cmds.size() : t("执行中…"));
        append("…\n");
        new Thread(() -> {
            StringBuilder all = new StringBuilder();
            long total = 0;
            for (int i = 0; i < cmds.size(); i++) {
                if (stopFlag) break;
                final int idx = i;
                ui.post(() -> statusText.setText(t("执行中 ") + (idx + 1) + "/" + cmds.size()));
                long t0 = android.os.SystemClock.uptimeMillis();
                String out;
                try {
                    out = ShizukuManager.execShell(this, new String[]{"sh", "-c", cmds.get(i)});
                } catch (Throwable t) {
                    out = t("执行失败：") + t;
                }
                long cost = android.os.SystemClock.uptimeMillis() - t0;
                total += cost;
                if (out != null && out.contains(t("执行超时"))) {
                    out = out + t("\n（长命令建议拆开跑，或换成带 -t 的短命令）");
                }
                String body = (out == null || out.trim().isEmpty()
                        ? t("（无输出，可能命令不存在或没有权限）") : out.trim());
                if (out == null || out.contains(t("拒绝执行")) || out.contains(t("执行异常"))
                        || out.contains(t("执行超时"))) {
                    body = body + "\n" + diagLine();
                }
                P0.action(t("终端"), t("命令 ") + cmds.get(i), body + " · " + (cost / 1000.0) + "s");
                all.append(body).append(cmds.size() > 1 ? "   · " + (cost / 1000.0) + "s\n" : "");
            }
            final String res = all.toString();
            final long totalMs = total;
            final boolean stopped = stopFlag;
            ui.post(() -> {
                running = false;
                stopFlag = false;
                if (sendBtn != null) { sendBtn.setEnabled(true); sendBtn.setAlpha(1f); }
                if (stopChip != null) stopChip.setAlpha(0.55f);
                if (buf.length() >= 2 && buf.charAt(buf.length() - 2) == '…' && buf.charAt(buf.length() - 1) == '\n') {
                    buf.delete(buf.length() - 2, buf.length());
                }
                append((stopped ? t("（已按停止，后续命令没有执行）\n") : "")
                        + res.trim() + t("\n· 用时 ") + (totalMs / 1000.0) + "s\n" + PROMPT);
                statusText.setText(ShizukuManager.isConnected() ? t("本机 · 直接执行") : t("通道未连接"));
            });
        }, "term-local").start();
    }

    private void runLocalLegacy(String cmd) {
        if (!ShizukuManager.isConnected()) {
            append(t("特权通道未连接（核心 / Shizuku 任一即可）：先激活对应通道\n")
                    + diagLine() + "\n" + PROMPT);
            return;
        }
        if (!ShizukuManager.isAuthorized()) {
            append(t("IK 还没被特权通道授权：去「内置特权」或 Shizuku 弹窗点允许\n")
                    + diagLine() + "\n" + PROMPT);
            return;
        }
        append("…\n");
        new Thread(() -> {
            long t0 = android.os.SystemClock.uptimeMillis();
            String out;
            try {
                out = ShizukuManager.execShell(this, new String[]{"sh", "-c", cmd});
            } catch (Throwable t) {
                out = t("执行失败：") + t;
            }
            long cost = android.os.SystemClock.uptimeMillis() - t0;
            if (out != null && out.contains(t("执行超时"))) {
                out = out + t("\n（长命令建议拆开跑，或换成带 -t 的短命令）");
            }
            final String r = out;
            final long c = cost;
            ui.post(() -> {
                if (buf.length() >= 2 && buf.charAt(buf.length() - 2) == '…' && buf.charAt(buf.length() - 1) == '\n') {
                    buf.delete(buf.length() - 2, buf.length());
                }
                String body = (r == null || r.trim().isEmpty()
                        ? t("（无输出，可能命令不存在或没有权限）") : r.trim());
                append(body + t("\n· 用时 ") + (c / 1000.0) + "s\n" + PROMPT);
            });
        }, "term-local").start();
    }

    // ================= 输出 =================

    /** 错误行（权限拒绝、失败、异常、找不到命令）用红色标出来，正常输出保持绿色。 */
    private static final java.util.regex.Pattern ERR = java.util.regex.Pattern.compile(
            "(?i)(permission denied|denied|not found|no such|error|exception|failed|failure"
                    + "|cannot|unable|错误|失败|异常|无权限|拒绝|不允许|未知命令|执行超时|没有找到)");

    /** 合并所有待输出片段，只重绘一次 */
    private void flushOut() {
        java.util.List<android.text.SpannableString> batch;
        synchronized (pendingOut) {
            if (pendingOut.isEmpty()) { flushScheduled = false; return; }
            batch = new java.util.ArrayList<>(pendingOut);
            pendingOut.clear();
        }
        flushScheduled = false;
        for (android.text.SpannableString sp : batch) buf.append(sp);
        if (buf.length() > MAX_CHARS) buf.delete(0, buf.length() - MAX_CHARS);
        renderOut(true);
    }

    private void append(String text) {
        if (text == null || text.isEmpty()) return;
        android.text.SpannableString sp = new android.text.SpannableString(text);
        int start = 0;
        while (start < text.length()) {
            int nl = text.indexOf('\n', start);
            int end = nl < 0 ? text.length() : nl;
            String line = text.substring(start, end);
            if (!line.trim().isEmpty() && ERR.matcher(line).find()) {
                sp.setSpan(new android.text.style.ForegroundColorSpan(0xFFFF5252),
                        start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (nl < 0) break;
            start = nl + 1;
        }
        synchronized (pendingOut) {
            pendingOut.add(sp);
            if (pendingOut.size() > MAX_PENDING) pendingOut.remove(0);
        }
        if (!flushScheduled) {
            flushScheduled = true;
            ui.postDelayed(this::flushOut, FLUSH_MS);
        }
    }

    private void renderOut(boolean scroll) {
        String full = buf.toString();
        int total = 0;
        for (int i = 0; i < full.length(); i++) if (full.charAt(i) == '\n') total++;
        int start = 0;
        boolean folded = false;
        if (!expandAll && total > 300) {
            folded = true;
            int skip = total - 300;
            int pos = 0, seen = 0;
            while (pos < full.length() && seen < skip) {
                if (full.charAt(pos) == '\n') seen++;
                pos++;
            }
            start = Math.min(pos, full.length());
            android.text.SpannableStringBuilder head = new android.text.SpannableStringBuilder(
                    t("… 上面还有 ") + skip + t(" 行已折叠，点「展开全部」查看\n"));
            head.append(buf.subSequence(start, buf.length()));
            outView.setText(head);
        } else {
            outView.setText(buf);
        }
        if (foldChip != null) foldChip.setText(folded ? t("展开全部") : (expandAll && total > 300 ? t("收起") : t("展开全部")));
        if (scroll) outScroll.post(() -> outScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void toggleFold() {
        expandAll = !expandAll;
        renderOut(false);
        if (!expandAll) outScroll.post(() -> outScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void requestStop() {
        if (!running) { statusText.setText(t("当前没有在跑的命令")); return; }
        stopFlag = true;
        statusText.setText(t("已请求停止…"));
        if (stopChip != null) stopChip.setAlpha(0.55f);
    }

    private void exportLog() {
        try {
            java.io.File dir = getExternalFilesDir("logs");
            if (dir == null) dir = getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            String name = "term-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                    java.util.Locale.US).format(new java.util.Date()) + ".txt";
            java.io.File f = new java.io.File(dir, name);
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            fos.write(buf.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            fos.close();
            statusText.setText(t("已导出 ") + name);
            android.widget.Toast.makeText(this, t("日志已存到 ") + f.getAbsolutePath(), android.widget.Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            statusText.setText(t("导出失败：") + t.getMessage());
        }
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences(PREF, MODE_PRIVATE);
    }

    private java.util.List<String> favorites() {
        String raw = prefs().getString(KEY_FAV, "");
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String one : raw.split("\n")) {
            if (!one.trim().isEmpty()) out.add(one.trim());
        }
        return out;
    }

    private void addFavorite() {
        String cmd = cmdInput.getText().toString().trim();
        if (cmd.isEmpty()) { statusText.setText(t("先输入命令再收藏")); return; }
        if (cmd.contains("\n")) { statusText.setText(t("一次只能收藏一条")); return; }
        java.util.List<String> fav = favorites();
        if (fav.contains(cmd)) { statusText.setText(t("这条已经在收藏夹里")); return; }
        if (fav.size() >= 20) { statusText.setText(t("收藏夹最多 20 条，长按先删一条")); return; }
        fav.add(cmd);
        prefs().edit().putString(KEY_FAV, join(fav)).apply();
        rebuildFav();
        statusText.setText(t("已收藏"));
    }

    private String join(java.util.List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private void removeFavorite(String cmd) {
        java.util.List<String> fav = favorites();
        fav.remove(cmd);
        prefs().edit().putString(KEY_FAV, join(fav)).apply();
        rebuildFav();
    }

    private void rebuildFav() {
        if (favRow == null) return;
        favRow.removeAllViews();
        java.util.List<String> fav = favorites();
        if (fav.isEmpty()) {
            TextView hint = new TextView(this);
            hint.setText(t("还没有收藏：输入命令后点「★ 收藏」"));
            hint.setTextSize(11);
            hint.setTextColor(Tools.subTextColor(this));
            favRow.addView(hint);
            return;
        }
        for (String cmd : fav) {
            TextView chip = UiKit.chip(this, cmd.length() > 12 ? cmd.substring(0, 12) + "…" : cmd,
                    Tools.accentColor(this));
            chip.setOnClickListener(v -> fill(cmd));
            chip.setOnLongClickListener(v -> {
                new android.app.AlertDialog.Builder(this)
                        .setTitle(t("删除收藏"))
                        .setMessage(cmd)
                        .setPositiveButton(t("删除"), (d, w) -> removeFavorite(cmd))
                        .setNegativeButton(t("取消"), null)
                        .show();
                return true;
            });
            favRow.addView(chip, chipLp());
        }
    }

    private void refreshSuggest(String input) {
        if (sugRow == null) return;
        if (input == null || !input.endsWith(" ")) { sugRow.setVisibility(View.GONE); return; }
        String head = input.substring(0, input.length() - 1).trim();
        int sp = head.lastIndexOf(' ');
        String token = sp < 0 ? head : head.substring(sp + 1);
        if (token.isEmpty()) { sugRow.setVisibility(View.GONE); return; }
        sugRow.removeAllViews();
        int shown = 0;
        for (String c : COMMANDS) {
            if (c.startsWith(token) && !c.equals(token) && shown < 8) {
                TextView chip = UiKit.chip(this, c.replace(' ', '·'), Tools.accentColor(this));
                String base = sp < 0 ? "" : head.substring(0, sp + 1);
                final String full = base + c + " ";
                chip.setOnClickListener(v -> {
                    cmdInput.setText(full);
                    cmdInput.setSelection(full.length());
                });
                sugRow.addView(chip, chipLp());
                shown++;
            }
        }
        sugRow.setVisibility(shown > 0 ? View.VISIBLE : View.GONE);
    }

    private void copyAll() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("terminal", buf.toString()));
            statusText.setText(t("已复制输出"));
        } catch (Throwable t) {
            statusText.setText(t("复制失败"));
        }
    }

    private void clear() {
        buf.clear();
        expandAll = false;
        outView.setText(PROMPT);
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private void restoreHistory() {
        try {
            String raw = P0.stateGet(this, t("终端"), "history", "");
            if (raw == null || raw.isEmpty()) return;
            for (String one : raw.split("\n")) {
                if (!one.trim().isEmpty()) history.add(one);
            }
            while (history.size() > 40) history.remove(0);
            histIndex = history.size();
            if (!history.isEmpty()) statusText.setText(t("已恢复 ") + history.size() + t(" 条历史命令"));
        } catch (Throwable t) {
            P0.fail(t("终端"), t("恢复历史"), t);
        }
    }

    private void saveHistory() {
        try {
            StringBuilder sb = new StringBuilder();
            for (String one : history) {
                if (one == null || one.trim().isEmpty()) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(one.replace('\n', ' '));
            }
            P0.statePut(this, t("终端"), "history", sb.toString());
        } catch (Throwable t) {
            P0.fail(t("终端"), t("保存历史"), t);
        }
    }

    @Override
    protected void onDestroy() {
        saveHistory();
        try { if (adb != null) adb.close(); } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
