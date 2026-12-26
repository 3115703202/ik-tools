package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * 被控端（这台手机交给别人远程操作）
 * 作用：把调试通道一键准备好，并把主控端要填的地址 / 配对信息直接摊出来。
 *  · 有 Root / Shizuku：一键把 5555 网络调试开起来
 *  · 没 Root：引导打开系统「无线调试」，把 IP:端口 和配对码给主控端
 */
public class RemoteHostActivity extends BaseActivity {

    private String t(String zh) { return I18n.tr(this, zh); }

    private TextView ipTv, portTv, stateTv, tipTv;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            ui.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, t("被控端"));
        setContentView(buildUi());
    }

    private int dp(float v) { return Tools.dp(this, v); }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(16));
        root.setBackground(Tools.bgWithGlow(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(14), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(t("被控端 · 让别人操控这台"));
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(bar);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 18));

        TextView l1 = new TextView(this);
        l1.setText(t("主控端要填的地址"));
        l1.setTextSize(11.5f);
        l1.setTextColor(Tools.subTextColor(this));
        card.addView(l1);

        ipTv = new TextView(this);
        ipTv.setTextSize(26);
        ipTv.setTextColor(Tools.textColor(this));
        ipTv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ipTv.setPadding(0, dp(6), 0, 0);
        card.addView(ipTv);

        portTv = new TextView(this);
        portTv.setTextSize(13);
        portTv.setTextColor(Tools.subTextColor(this));
        portTv.setPadding(0, dp(4), 0, dp(8));
        card.addView(portTv);

        stateTv = new TextView(this);
        stateTv.setTextSize(12);
        stateTv.setTextColor(0xFFF59E0B);
        card.addView(stateTv);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        TextView copy = pill(t("复制地址"), 0xFF0EA5E9);
        copy.setOnClickListener(v -> {
            String s = ipTv.getText().toString() + ":" + currentPort();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("adb", s));
            Toast.makeText(this, t("已复制 ") + s, Toast.LENGTH_SHORT).show();
        });
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView openWl = pill(t("打开无线调试"), 0xFF22D3EE);
        openWl.setOnClickListener(v -> openWirelessDebug());
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, -2, 1f);
        p2.setMargins(dp(8), 0, 0, 0);
        row.addView(openWl, p2);
        card.addView(row);

        root.addView(card, lp(0, 10));

        LinearLayout card2 = new LinearLayout(this);
        card2.setOrientation(LinearLayout.VERTICAL);
        card2.setPadding(dp(16), dp(14), dp(16), dp(14));
        card2.setBackground(Tools.liquidGlassCard(this, 18));

        TextView h2 = new TextView(this);
        h2.setText(t("一键把通道开好"));
        h2.setTextSize(14);
        h2.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        h2.setTextColor(Tools.textColor(this));
        card2.addView(h2);

        tipTv = new TextView(this);
        tipTv.setTextSize(11.5f);
        tipTv.setTextColor(Tools.subTextColor(this));
        tipTv.setPadding(0, dp(8), 0, dp(10));
        card2.addView(tipTv);

        LinearLayout row2 = new LinearLayout(this);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        TextView open5555 = pill(t("开启 5555（Root）"), 0x9910B981);
        open5555.setOnClickListener(v -> openTcpip());
        row2.addView(open5555, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView devOpt = pill(t("开发者选项"), 0x33FFFFFF);
        devOpt.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Throwable t) {
                Toast.makeText(this, t("打不开，请到系统设置里找"), Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(0, -2, 1f);
        p3.setMargins(dp(8), 0, 0, 0);
        row2.addView(devOpt, p3);
        card2.addView(row2);

        root.addView(card2, lp(0, 10));

        TextView help = new TextView(this);
        help.setTextSize(12);
        help.setTextColor(Tools.subTextColor(this));
        help.setLineSpacing(dp(4), 1f);
        help.setPadding(dp(6), dp(8), dp(6), 0);
        help.setText(t("对方不用装 IK，填上面这个地址就能连。\n\n怎么被控：\n")
                + t("① 这台打开「无线调试」（Android 11+），点「使用配对码配对设备」，把配对码和 IP:配对端口给主控端；\n")
                + t("② 配对成功后，主控端填上面这个 IP:5555 连接，这台会弹「允许 USB 调试吗」，勾「始终允许」再点允许；\n")
                + t("③ 之后主控端就能投屏、点屏幕、传文件、装包。\n\n")
                + t("有 Root 的话直接点「开启 5555」，主控端填 IP:5555 就能连，省掉配对那一步。\n")
                + t("没有 Root 也正常，就是用系统自带的无线调试授权一次。"));
        root.addView(help, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    private LinearLayout.LayoutParams lp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(top), 0, dp(bottom));
        return p;
    }

    private android.graphics.drawable.GradientDrawable pillBg(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), 0x22FFFFFF);
        return g;
    }

    private TextView pill(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(10), dp(10), dp(10));
        t.setBackground(pillBg(color));
        return t;
    }

    private int currentPort() {
        int tcp = WirelessDebugHelper.getTcpPort();
        if (tcp > 0) return tcp;
        int tls = WirelessDebugHelper.getTlsPort();
        if (tls > 0) return tls;
        return 5555;
    }

    private void refresh() {
        String ip = WirelessDebugHelper.getWifiIp(this);
        if (ip == null || ip.isEmpty()) {
            ipTv.setText(t("未连 Wi-Fi"));
            portTv.setText(t("连上和主控同一个 Wi-Fi 再看"));
            stateTv.setText(t("也可以插 USB，由电脑转发 127.0.0.1:5555"));
            return;
        }
        ipTv.setText(ip);
        int tcp = WirelessDebugHelper.getTcpPort();
        int tls = WirelessDebugHelper.getTlsPort();
        StringBuilder sb = new StringBuilder();
        if (tcp > 0) sb.append(t("网络调试端口 ")).append(tcp).append(t("（可直接连）"));
        if (tls > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(t("系统无线调试端口 ")).append(tls);
        }
        if (sb.length() == 0) sb.append(t("端口未开，点下面「打开无线调试」"));
        portTv.setText(sb);
        boolean root = WirelessDebugHelper.hasRoot();
        tipTv.setText(root
                ? t("检测到 Root（") + (WirelessDebugHelper.rootManagerLabel(this) == null ? t("已授权") : WirelessDebugHelper.rootManagerLabel(this))
                  + t("）：点「开启 5555」直接开网络调试，不用配对。")
                : t("没检测到 Root：走系统「无线调试 + 配对码」，授权一次就行，之后一直有效。"));
        if (tcp > 0) {
            stateTv.setTextColor(0xFF10B981);
            stateTv.setText(t("● 通道已开：主控端填 ") + ip + ":" + tcp);
        } else {
            stateTv.setTextColor(0xFFF59E0B);
            stateTv.setText(t("○ 通道未开"));
        }
    }

    private void openWirelessDebug() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"));
                return;
            } catch (Throwable ignored) {}
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, t("打不开，请手动进系统设置 → 开发者选项"), Toast.LENGTH_SHORT).show();
        }
    }

    private void openTcpip() {
        if (!WirelessDebugHelper.hasRoot()) {
            Toast.makeText(this, t("没有 Root，用「打开无线调试」走配对码就行"), Toast.LENGTH_LONG).show();
            return;
        }
        stateTv.setTextColor(0xFFF59E0B);
        stateTv.setText(t("正在开 5555…（可能会弹 Root 授权）"));
        new Thread(() -> {
            String out = runSu("setprop service.adb.tcp.port 5555; stop adbd; start adbd; sleep 1; getprop service.adb.tcp.port");
            WirelessDebugHelper.invalidatePortCache();
            ui.post(() -> {
                refresh();
                Toast.makeText(this, out.contains("5555") ? t("已开：端口 5555") : t("执行完了，看上面端口状态"), Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private String runSu(String cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            boolean ok = Proc.waitFor(p, 8000);
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            if (!ok) sb.append(t("(超时)"));
            return sb.toString();
        } catch (Throwable t) {
            return t("失败：") + t.getMessage();
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }
}
