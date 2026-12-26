package com.roomarchive.server;
import android.app.Activity;
import android.os.*;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

public class StopwatchActivity extends BaseActivity {
    Chronometer chrono;
    Button startBtn;
    LinearLayout lapBox;
    long accumulated = 0;
    long lastLap = 0;
    boolean running = false;
    private static final String MODULE = "秒表";

    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P2.attach(this, MODULE);
        accumulated = parseLong(P2.get(this, MODULE, "acc", "0"));
        lastLap = parseLong(P2.get(this, MODULE, "lastLap", "0"));
        running = "1".equals(P2.get(this, MODULE, "running", "0"));
        long savedBase = parseLong(P2.get(this, MODULE, "base", "0"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(16));
        root.addView(Tools.pageTitle(this, I18n.t("秒表")));
        chrono = new Chronometer(this);
        chrono.setTextSize(48);
        chrono.setGravity(Gravity.CENTER);
        chrono.setTextColor(Tools.textColor(this));
        chrono.setPadding(0, dp(30), 0, dp(30));
        chrono.setBase(SystemClock.elapsedRealtime() - accumulated);
        root.addView(chrono);
        startBtn = new Button(this);
        startBtn.setText(I18n.t("开始"));
        startBtn.setTextSize(16);
        startBtn.setAllCaps(false);
        startBtn.setTextColor(android.graphics.Color.WHITE);
        startBtn.setBackground(Tools.pillButton(this, 52, true));
        startBtn.setOnClickListener(v -> toggle());
        root.addView(startBtn, new LinearLayout.LayoutParams(-1, dp(52)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button lap = new Button(this);
        lap.setText(I18n.t("计次"));
        lap.setAllCaps(false);
        lap.setTextColor(Tools.textColor(this));
        lap.setBackground(Tools.pillButton(this, 48, false));
        lap.setOnClickListener(v -> addLap());
        row.addView(lap, new LinearLayout.LayoutParams(0, dp(48), 1f));
        Button reset = new Button(this);
        reset.setText(I18n.t("重置"));
        reset.setAllCaps(false);
        reset.setTextColor(Tools.textColor(this));
        reset.setBackground(Tools.pillButton(this, 48, false));
        reset.setOnClickListener(v -> reset());
        row.addView(reset, new LinearLayout.LayoutParams(0, dp(48), 1f));
        root.addView(row);
        lapBox = new LinearLayout(this);
        lapBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(lapBox);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        if (running && savedBase > 0) {
            accumulated = Math.max(0, SystemClock.elapsedRealtime() - savedBase);
            chrono.setBase(savedBase);
            chrono.start();
            startBtn.setText(I18n.t("暂停"));
        } else {
            running = false;
            chrono.setBase(SystemClock.elapsedRealtime() - accumulated);
            chrono.start();
            chrono.stop();
            startBtn.setText(accumulated > 0 ? I18n.t("继续") : I18n.t("开始"));
        }
        String laps = P2.get(this, MODULE, "laps", "");
        if (!laps.isEmpty()) {
            for (String line : laps.split("\u0001")) {
                if (line.isEmpty()) continue;
                TextView t = new TextView(this);
                t.setText(line);
                t.setTextSize(15);
                t.setTextColor(Tools.textColor(this));
                t.setPadding(dp(12), dp(10), dp(12), dp(10));
                if (lapBox.getChildCount() > 0) {
                    View divider = new View(this);
                    divider.setBackgroundColor(P2.lineColor(this));
                    lapBox.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                }
                lapBox.addView(t);
            }
        }
        setContentView(root);
    }

    void toggle() {
        if (running) {
            accumulated += Math.max(0, SystemClock.elapsedRealtime() - chrono.getBase());
            chrono.stop();
            startBtn.setText(I18n.t("继续"));
            running = false;
        } else {
            chrono.setBase(SystemClock.elapsedRealtime() - accumulated);
            chrono.start();
            startBtn.setText(I18n.t("暂停"));
            running = true;
        }
        saveState();
    }

    void reset() {
        running = false;
        accumulated = 0;
        chrono.stop();
        chrono.setBase(SystemClock.elapsedRealtime());
        startBtn.setText(I18n.t("开始"));
        lapBox.removeAllViews();
        lastLap = 0;
        saveState();
    }

    void addLap() {
        long ms = running ? Math.max(0, SystemClock.elapsedRealtime() - chrono.getBase()) : accumulated;
        int no = 0;
        for (int i = 0; i < lapBox.getChildCount(); i++) if (lapBox.getChildAt(i) instanceof TextView) no++;
        String diff = no > 0 ? "   +" + fmt(Math.max(0, ms - lastLap)) : "";
        TextView t = new TextView(this);
        t.setText(I18n.t("第 ") + (no + 1) + I18n.t(" 次   ") + fmt(ms) + diff);
        t.setTextSize(15);
        t.setTextColor(Tools.textColor(this));
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (lapBox.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(P2.lineColor(this));
            lapBox.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        lapBox.addView(t);
        lastLap = ms;
        saveState();
    }

    private void saveState() {
        long base = running ? chrono.getBase() : SystemClock.elapsedRealtime() - accumulated;
        P2.put(this, MODULE, "acc", String.valueOf(accumulated));
        P2.put(this, MODULE, "running", running ? "1" : "0");
        P2.put(this, MODULE, "base", String.valueOf(base));
        P2.put(this, MODULE, "lastLap", String.valueOf(lastLap));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lapBox.getChildCount(); i++) {
            View v = lapBox.getChildAt(i);
            if (v instanceof TextView) {
                if (sb.length() > 0) sb.append('\u0001');
                sb.append(((TextView) v).getText());
            }
        }
        P2.put(this, MODULE, "laps", sb.toString());
    }

    @Override
    protected void onPause() {
        saveState();
        super.onPause();
    }

    private long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    String fmt(long ms) {
        long m = ms / 60000, sec = (ms % 60000) / 1000, cs = (ms % 1000) / 10;
        return String.format(java.util.Locale.US, "%02d:%02d.%02d", m, sec, cs);
    }

    int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
}
