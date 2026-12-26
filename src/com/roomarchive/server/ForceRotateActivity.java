package com.roomarchive.server;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 强制旋转：四个方向写系统旋转锁，附悬浮球与诊断日志。 */
public class ForceRotateActivity extends BaseActivity {
    private static final String PREF = "ik_force_rotate";
    private TextView statusPill, nowText, logView;
    private final List<LinearLayout> optionCards = new ArrayList<>();
    private final List<TextView> optionLabels = new ArrayList<>();
    private final ArrayDeque<String> logs = new ArrayDeque<>();
    private int selected = 0;
    private Switch ballSwitch;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Tools.applyStatusBar(this);
        setContentView(build());
        log("init surface=" + currentSurface());
        refreshState();
    }

    private View build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(34));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Tools.pageTitle(this, I18n.t("强制旋转"));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView refresh = circleText("↻", 42);
        refresh.setOnClickListener(v -> { log("manual refresh"); refreshState(); });
        head.addView(refresh);
        root.addView(head);

        LinearLayout subRow = new LinearLayout(this);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, dp(6), 0, dp(16));
        nowText = new TextView(this);
        nowText.setTextSize(14);
        nowText.setTextColor(Tools.subTextColor(this));
        subRow.addView(nowText, new LinearLayout.LayoutParams(0, -2, 1));
        statusPill = new TextView(this);
        statusPill.setTextSize(12);
        statusPill.setGravity(Gravity.CENTER);
        statusPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        subRow.addView(statusPill);
        root.addView(subRow);

        /* 强制方向 */
        LinearLayout card = card();
        root.addView(card);
        LinearLayout cardHead = new LinearLayout(this);
        cardHead.setGravity(Gravity.CENTER_VERTICAL);
        LockIcon lock = new LockIcon(this);
        cardHead.addView(lock, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView h = new TextView(this);
        h.setText(I18n.t("强制方向"));
        h.setTextSize(21);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(Tools.textColor(this));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
        hl.leftMargin = dp(8);
        cardHead.addView(h, hl);
        card.addView(cardHead);
        TextView desc = new TextView(this);
        desc.setText(I18n.t("选一个方向，桌面、设置和所有 App 都会跟着转；退出本应用也有效。"));
        desc.setTextSize(13);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setLineSpacing(dp(2), 1f);
        desc.setPadding(0, dp(8), 0, dp(14));
        card.addView(desc);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        grid.setRowCount(2);
        String[] labels = {I18n.t("竖屏"), I18n.t("横屏"), I18n.t("反向竖屏"), I18n.t("反向横屏")};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout opt = new LinearLayout(this);
            opt.setOrientation(LinearLayout.VERTICAL);
            opt.setGravity(Gravity.CENTER);
            opt.setPadding(dp(8), dp(10), dp(8), dp(8));
            PhoneIcon icon = new PhoneIcon(this, i);
            opt.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(62)));
            TextView lab = new TextView(this);
            lab.setText(labels[i]);
            lab.setTextSize(15);
            lab.setTextColor(Tools.textColor(this));
            lab.setGravity(Gravity.CENTER);
            lab.setPadding(0, dp(4), 0, 0);
            opt.addView(lab);
            opt.setOnClickListener(v -> applyDirection(idx));
            GridLayout.LayoutParams gp = new GridLayout.LayoutParams();
            gp.width = 0; gp.height = dp(112);
            gp.columnSpec = GridLayout.spec(i % 2, 1f);
            gp.rowSpec = GridLayout.spec(i / 2);
            gp.setMargins(dp(4), dp(4), dp(4), dp(4));
            grid.addView(opt, gp);
            optionCards.add(opt);
            optionLabels.add(lab);
        }
        card.addView(grid);

        View divider = new View(this);
        divider.setBackgroundColor(Tools.isDark(this) ? 0x22FFFFFF : 0x11000000);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, dp(1));
        dl.topMargin = dp(12); dl.bottomMargin = dp(12);
        card.addView(divider, dl);

        TextView release = new TextView(this);
        release.setText(I18n.t("解除强制"));
        release.setTextSize(15);
        release.setGravity(Gravity.CENTER);
        release.setTextColor(Tools.subTextColor(this));
        release.setBackground(Tools.glassCard(this, 22));
        release.setOnClickListener(v -> autoRotate());
        card.addView(release, new LinearLayout.LayoutParams(-1, dp(46)));
        TextView relTip = new TextView(this);
        relTip.setText(I18n.t("取消方向锁定，恢复系统自然旋转。"));
        relTip.setTextSize(12);
        relTip.setTextColor(Tools.subTextColor(this));
        relTip.setGravity(Gravity.CENTER);
        relTip.setPadding(0, dp(8), 0, 0);
        card.addView(relTip);

        section(root, I18n.t("权限"), I18n.t("改系统旋转，和悬浮球需要的两个权限。"));
        LinearLayout pm = card();
        pm.setPadding(dp(16), dp(4), dp(16), dp(4));
        root.addView(pm);
        pm.addView(permRow(I18n.t("显示在其他应用上层"), I18n.t("用于左侧悬浮球，任何界面点一下就能换方向。"), Settings.canDrawOverlays(this), () -> overlaySettings()));
        pm.addView(line());
        pm.addView(permRow(I18n.t("修改系统设置"), I18n.t("真正改全局方向；没有它只能改本应用。"), canWrite(), () -> writeSettings()));

        section(root, I18n.t("设置"), null);
        LinearLayout sc = card();
        root.addView(sc);
        LinearLayout ballRow = new LinearLayout(this);
        ballRow.setGravity(Gravity.CENTER_VERTICAL);
        ballRow.setPadding(0, dp(2), 0, dp(2));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView bt = new TextView(this);
        bt.setText(I18n.t("悬浮球"));
        bt.setTextSize(17); bt.setTextColor(Tools.textColor(this)); bt.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(bt);
        TextView bs = new TextView(this);
        bs.setText(I18n.t("常驻一个悬浮球，任何界面点一下就能换方向。"));
        bs.setTextSize(12); bs.setTextColor(Tools.subTextColor(this));
        bs.setPadding(0, dp(4), 0, 0);
        texts.addView(bs);
        ballRow.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        ballSwitch = new Switch(this);
        boolean on = getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("ball", false);
        ballSwitch.setChecked(on);
        ballSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> toggleBall(isChecked));
        ballRow.addView(ballSwitch);
        sc.addView(ballRow);

        section(root, I18n.t("诊断信息"), null);
        LinearLayout diag = card();
        root.addView(diag);
        LinearLayout dh = new LinearLayout(this);
        dh.setGravity(Gravity.CENTER_VERTICAL);
        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(18);
        dh.addView(gear);
        TextView dt = new TextView(this);
        dt.setText(I18n.t("诊断信息"));
        dt.setTextSize(19); dt.setTypeface(Typeface.DEFAULT_BOLD); dt.setTextColor(Tools.textColor(this));
        LinearLayout.LayoutParams dtl = new LinearLayout.LayoutParams(0, -2, 1); dtl.leftMargin = dp(8);
        dh.addView(dt, dtl);
        TextView collapse = new TextView(this);
        collapse.setText(I18n.t("收起 ⌃"));
        collapse.setTextSize(12); collapse.setTextColor(Tools.subTextColor(this));
        dh.addView(collapse);
        TextView refresh2 = circleText("↻", 38);
        refresh2.setOnClickListener(v -> refreshState());
        LinearLayout.LayoutParams r2l = new LinearLayout.LayoutParams(dp(38), dp(38)); r2l.leftMargin = dp(10);
        dh.addView(refresh2, r2l);
        diag.addView(dh);

        diag.addView(kv("rotation", currentSurfaceName()));
        diag.addView(kv("enforced", selectedName()));
        diag.addView(kv(I18n.t("最近错误"), I18n.t("无")));

        TextView cap = new TextView(this);
        cap.setText("Capabilities");
        cap.setTextSize(16); cap.setTypeface(Typeface.DEFAULT_BOLD); cap.setTextColor(Tools.textColor(this));
        cap.setPadding(0, dp(16), 0, dp(6));
        diag.addView(cap);
        diag.addView(kv(I18n.t("显示在其他应用上层"), Settings.canDrawOverlays(this) ? I18n.t("是") : I18n.t("否")));
        diag.addView(kv(I18n.t("悬浮窗方式可用"), Settings.canDrawOverlays(this) ? I18n.t("是") : I18n.t("否")));
        diag.addView(kv(I18n.t("就绪（可强制）"), canWrite() ? I18n.t("是") : I18n.t("否")));
        diag.addView(kv(I18n.t("大屏设备"), isTablet() ? I18n.t("是") : I18n.t("否")));
        diag.addView(kv(I18n.t("SDK 版本"), String.valueOf(Build.VERSION.SDK_INT)));

        LinearLayout logHead = new LinearLayout(this);
        logHead.setGravity(Gravity.CENTER_VERTICAL);
        logHead.setPadding(0, dp(16), 0, dp(6));
        TextView lt = new TextView(this);
        lt.setText(I18n.t("日志"));
        lt.setTextSize(17); lt.setTypeface(Typeface.DEFAULT_BOLD); lt.setTextColor(Tools.textColor(this));
        logHead.addView(lt, new LinearLayout.LayoutParams(0, -2, 1));
        TextView copy = new TextView(this);
        copy.setText(I18n.t("复制")); copy.setTextSize(12); copy.setTextColor(0xFF1688D8); copy.setPadding(dp(10), dp(4), dp(10), dp(4));
        copy.setOnClickListener(v -> copyLog());
        logHead.addView(copy);
        TextView clear = new TextView(this);
        clear.setText(I18n.t("清空")); clear.setTextSize(12); clear.setTextColor(0xFF1688D8); clear.setPadding(dp(10), dp(4), dp(10), dp(4));
        clear.setOnClickListener(v -> { logs.clear(); logView.setText(""); });
        logHead.addView(clear);
        diag.addView(logHead);

        logView = new TextView(this);
        logView.setTextSize(10);
        logView.setTextColor(0xFF3E3E46);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setPadding(dp(12), dp(10), dp(12), dp(10));
        logView.setLineSpacing(dp(2), 1f);
        logView.setBackground(round(0xFFF3F5F7, 12, 0, 0));
        diag.addView(logView, new LinearLayout.LayoutParams(-1, dp(180)));
        return scroll;
    }

    @Override protected void onResume() {
        super.onResume();
        if (ballSwitch != null && ballSwitch.isChecked() && Settings.canDrawOverlays(this) && !RotateBallService.RUNNING) {
            Fg.start(this, RotateBallService.class);
        }
        refreshState();
    }

    private void section(LinearLayout root, String title, String sub) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(18); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(Tools.textColor(this));
        t.setPadding(0, dp(20), 0, dp(6));
        root.addView(t);
        if (sub != null) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(12); s.setTextColor(Tools.subTextColor(this));
            s.setPadding(0, 0, 0, dp(10));
            root.addView(s);
        }
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        c.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(c, 7);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(2);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout permRow(String title, String desc, boolean granted, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        TextView tick = new TextView(this);
        tick.setText(granted ? "✓" : "!");
        tick.setTextSize(15);
        tick.setGravity(Gravity.CENTER);
        tick.setTextColor(Color.WHITE);
        tick.setBackground(round(granted ? 0xFF0EA5C6 : 0xFFF59E0B, 22, 0, 0));
        row.addView(tick, new LinearLayout.LayoutParams(dp(28), dp(28)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
        cl.leftMargin = dp(12); cl.rightMargin = dp(8);
        TextView t = new TextView(this);
        t.setText(title); t.setTextSize(16); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(Tools.textColor(this));
        col.addView(t);
        TextView d = new TextView(this);
        d.setText(desc); d.setTextSize(12); d.setTextColor(Tools.subTextColor(this));
        d.setPadding(0, dp(3), 0, 0);
        col.addView(d);
        row.addView(col, cl);
        TextView state = new TextView(this);
        state.setText(granted ? I18n.t("✓ 已开启") : I18n.t("去开启"));
        state.setTextSize(12);
        state.setTextColor(granted ? 0xFF0E9F6E : 0xFF1688D8);
        state.setPadding(dp(8), dp(6), 0, dp(6));
        row.addView(state);
        row.setOnClickListener(v -> { if (!granted) action.run(); });
        return row;
    }

    private View line() {
        View v = new View(this);
        v.setBackgroundColor(0xFFEDEDF1);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return v;
    }

    private LinearLayout kv(String k, String v) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));
        TextView key = new TextView(this);
        key.setText(k); key.setTextSize(12); key.setTextColor(Tools.subTextColor(this));
        row.addView(key, new LinearLayout.LayoutParams(0, -2, 1));
        TextView val = new TextView(this);
        val.setText(v); val.setTextSize(12); val.setTextColor(0xFF2E2E36);
        row.addView(val);
        return row;
    }

    private TextView circleText(String s, int size) {
        TextView tv = new TextView(this);
        tv.setText(s); tv.setTextSize(20); tv.setGravity(Gravity.CENTER); tv.setTextColor(0xFF5E5E68);
        tv.setBackground(round(0xFFF0F1F4, 999, 0, 0));
        tv.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return tv;
    }

    private GradientDrawable round(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private int currentSurface() {
        try { return Settings.System.getInt(getContentResolver(), Settings.System.USER_ROTATION); }
        catch (Throwable t) { return 0; }
    }

    private String currentSurfaceName() {
        int r = currentSurface();
        if (r == 1) return I18n.t("横屏 (90°)");
        if (r == 2) return I18n.t("反向竖屏 (180°)");
        if (r == 3) return I18n.t("反向横屏 (270°)");
        return I18n.t("竖屏 (0°)");
    }

    private String selectedName() {
        return selected == 0 ? I18n.t("无") : (I18n.t("已锁定 · ") + new String[]{I18n.t("竖屏"), I18n.t("横屏"), I18n.t("反向竖屏"), I18n.t("反向横屏")}[selected - 1]);
    }

    private void refreshState() {
        nowText.setText(I18n.t("当前屏幕：") + (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? I18n.t("横屏") : I18n.t("竖屏"))
                + " · " + (currentSurface() * 90 % 360) + "°");
        int s = currentSurface();
        int auto = 1;
        try { auto = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION); } catch (Throwable ignored) {}
        selected = auto == 1 ? 0 : s + 1;
        if (statusPill != null) {
            statusPill.setText(selected == 0 ? I18n.t("未强制") : I18n.t("已强制 · ") + new String[]{I18n.t("竖屏"), I18n.t("横屏"), I18n.t("反向竖屏"), I18n.t("反向横屏")}[selected - 1]);
            statusPill.setTextColor(selected == 0 ? Tools.subTextColor(this) : 0xFF22C55E);
            statusPill.setBackground(Tools.tintPill(this, selected == 0 ? Tools.accentColor(this) : 0xFF22C55E, 999));
        }
        for (int i = 0; i < optionCards.size(); i++) {
            boolean sel = selected == i + 1;
            optionCards.get(i).setBackground(sel ? Tools.tintPill(this, Tools.accentColor(this), 16) : Tools.glassCard(this, 16));
            optionLabels.get(i).setTextColor(sel ? Tools.accentColor(this) : Tools.textColor(this));
        }
    }

    private void applyDirection(int idx) {
        if (!canWrite()) return;
        int surface, orient;
        switch (idx) {
            case 0: surface = 0; orient = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; break;
            case 1: surface = 1; orient = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE; break;
            case 2: surface = 2; orient = ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT; break;
            default: surface = 3; orient = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE; break;
        }
        try {
            Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
            Settings.System.putInt(getContentResolver(), Settings.System.USER_ROTATION, surface);
            setRequestedOrientation(orient);
            selected = idx + 1;
            log("apply surface=" + surface + " orient=" + orient);
            refreshState();
            Toast.makeText(this, I18n.t("已强制") + new String[]{I18n.t("竖屏"), I18n.t("横屏"), I18n.t("反向竖屏"), I18n.t("反向横屏")}[idx], Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            log("error " + t);
            Toast.makeText(this, I18n.t("写入失败：") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void autoRotate() {
        if (!canWrite()) return;
        try {
            Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 1);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            selected = 0;
            log("release -> auto rotation");
            refreshState();
            Toast.makeText(this, I18n.t("已恢复自动旋转"), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("写入失败：") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void toggleBall(boolean on) {
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean("ball", on).apply();
        if (on) {
            if (!Settings.canDrawOverlays(this)) { overlaySettings(); return; }
            Fg.start(this, RotateBallService.class);
            log("overlay start");
        } else {
            stopService(new Intent(this, RotateBallService.class));
            log("overlay stop");
        }
    }

    private boolean canWrite() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(this)) {
            Toast.makeText(this, I18n.t("请先允许修改系统设置"), Toast.LENGTH_LONG).show();
            writeSettings();
            return false;
        }
        return true;
    }

    private void writeSettings() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName()))); }
        catch (Throwable t) { startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)); }
    }

    private void overlaySettings() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (Throwable t) { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)); }
    }

    private boolean isTablet() {
        return (getResources().getConfiguration().screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK) >= Configuration.SCREENLAYOUT_SIZE_LARGE;
    }

    private void copyLog() {
        StringBuilder sb = new StringBuilder();
        for (String s : logs) sb.append(s).append('\n');
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik-log", sb.toString()));
        Toast.makeText(this, I18n.t("日志已复制"), Toast.LENGTH_SHORT).show();
    }

    private void log(String msg) {
        String line = new SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA).format(new Date()) + " [hub] " + msg;
        logs.addLast(line);
        while (logs.size() > 80) logs.removeFirst();
        if (logView != null) {
            StringBuilder sb = new StringBuilder();
            for (String s : logs) sb.append(s).append('\n');
            logView.setText(sb.toString());
        }
    }

    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    static class PhoneIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int idx;
        PhoneIcon(Context c) { this(c, 0); }
        PhoneIcon(Context c, android.util.AttributeSet a) { this(c, 0); }
        PhoneIcon(Context c, android.util.AttributeSet a, int d) { this(c, 0); }
        PhoneIcon(Context c, int idx) { super(c); this.idx = idx; }
        @Override protected void onDraw(Canvas canvas) {
            p.setColor(0xFF3F3F47);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(3));
            float w = getWidth(), h = getHeight();
            canvas.save();
            if (idx == 1 || idx == 3) canvas.rotate(90, w / 2, h / 2);
            if (idx == 2) canvas.rotate(180, w / 2, h / 2);
            RectF r = new RectF(w * .24f, h * .06f, w * .76f, h * .94f);
            p.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(r, dp(9), dp(9), p);
            p.setStrokeWidth(dp(2));
            canvas.drawLine(w * .42f, h * .84f, w * .58f, h * .84f, p);
            canvas.restore();
        }
        int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    }

    static class LockIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        LockIcon(Context c) { super(c); }
        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            p.setColor(Tools.textColor(getContext()));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2.2f));
            RectF body = new RectF(w * .18f, h * .42f, w * .82f, h * .92f);
            canvas.drawRoundRect(body, dp(4), dp(4), p);
            RectF shackle = new RectF(w * .30f, h * .10f, w * .70f, h * .52f);
            canvas.drawArc(shackle, 180, 180, false, p);
            p.setStyle(Paint.Style.FILL);
            canvas.drawCircle(w * .5f, h * .68f, dp(2.2f), p);
        }
        int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    }
}
