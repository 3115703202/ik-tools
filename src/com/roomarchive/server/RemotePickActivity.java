package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 手机控手机 入口页。
 * 5.5.185：按甲壳虫 ADB 助手的骨架重排——最上面一张「连接设备」大卡，
 * 下面直接列最近连过的设备（点一下就带地址进主控端并自动连），
 * 「把这台交给别人控制」降成第二张卡，说明文字收在底部。
 */
public class RemotePickActivity extends BaseActivity {

    private String t(String zh) { return I18n.tr(this, zh); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, t("手机控手机"));
        setContentView(buildUi());
    }

    private int dp(float v) { return Tools.dp(this, v); }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(16));
        root.setBackground(Tools.bgWithGlow(this));

        // 顶栏
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(14), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageDrawable(Icons.of(this, "phonectrl", 0xFF06B6D4, 20));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(20), dp(20));
        llp.rightMargin = dp(8);
        bar.addView(logo, llp);
        TextView title = new TextView(this);
        title.setText(t("手机控手机"));
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        root.addView(bar);

        TextView sub = new TextView(this);
        sub.setText(t("两台手机都得点一次「允许调试」，这是系统拦的，谁都绕不过。"));
        sub.setTextSize(11.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setLineSpacing(dp(3), 1f);
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        // 主卡：连接一台设备
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(16), dp(16), dp(16), dp(14));
        main.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.bottomMargin = dp(12);
        main.setLayoutParams(mlp);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(0xFF22C55E);
        dot.setBackground(g);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(8);
        head.addView(dot, dlp);
        TextView t = new TextView(this);
        t.setText(t("连接一台设备"));
        t.setTextSize(17);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        head.addView(t);
        main.addView(head);

        TextView d = new TextView(this);
        d.setText(t("投屏 + 点击拖动 + 按键 + 传文件装包 + 进程/日志/命令台。对方装没装 IK 都能连：\n· 装了 → 让对方开「被控端」，照抄它的 IP:5555\n· 没装 → 同一 Wi-Fi 开系统无线调试，或插数据线走 adb forward"));
        d.setTextSize(11.5f);
        d.setTextColor(Tools.subTextColor(this));
        d.setLineSpacing(dp(3), 1f);
        d.setPadding(0, dp(8), 0, dp(12));
        main.addView(d);

        TextView go = new TextView(this);
        go.setText(t("进入主控台 →"));
        go.setTextSize(13);
        go.setGravity(Gravity.CENTER);
        go.setTextColor(0xFFFFFFFF);
        go.setPadding(dp(14), dp(10), dp(14), dp(10));
        android.graphics.drawable.GradientDrawable gg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF0EA5E9, 0xFF06B6D4});
        gg.setCornerRadius(dp(14));
        go.setBackground(gg);
        main.addView(go, new LinearLayout.LayoutParams(-1, -2));
        View.OnClickListener enter = v -> {
            Intent i = new Intent(this, RemoteControlActivity.class);
            i.putExtra("mode", 0);
            startActivity(i);
        };
        go.setOnClickListener(enter);
        main.setOnClickListener(enter);
        root.addView(main);

        // 最近设备
        List<RemoteDevices.Dev> devs = null;
        try { devs = RemoteDevices.load(this); } catch (Throwable ignored) {}
        if (devs != null && !devs.isEmpty()) {
            TextView sec = new TextView(this);
            sec.setText(t("最近连接"));
            sec.setTextSize(12);
            sec.setTextColor(Tools.subTextColor(this));
            sec.setPadding(dp(2), 0, 0, dp(6));
            root.addView(sec);
            int show = Math.min(3, devs.size());
            for (int i = 0; i < show; i++) {
                final RemoteDevices.Dev dev = devs.get(i);
                root.addView(devRow(dev));
            }
            if (devs.size() > show) {
                TextView more = new TextView(this);
                more.setText(t("还有 ") + (devs.size() - show) + t(" 台，进主控台「设置 → 我的设备」里看"));
                more.setTextSize(10.5f);
                more.setTextColor(Tools.subTextColor(this));
                more.setPadding(dp(2), dp(2), 0, dp(8));
                root.addView(more);
            }
        }

        // 第二卡：被控端
        LinearLayout slave = new LinearLayout(this);
        slave.setOrientation(LinearLayout.VERTICAL);
        slave.setPadding(dp(14), dp(14), dp(14), dp(14));
        slave.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = devs != null && !devs.isEmpty() ? dp(10) : dp(2);
        slp.bottomMargin = dp(12);
        slave.setLayoutParams(slp);

        LinearLayout head2 = new LinearLayout(this);
        head2.setGravity(Gravity.CENTER_VERTICAL);
        View dot2 = new View(this);
        android.graphics.drawable.GradientDrawable g2 = new android.graphics.drawable.GradientDrawable();
        g2.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g2.setColor(0xFF8B5CF6);
        dot2.setBackground(g2);
        LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp2.rightMargin = dp(8);
        head2.addView(dot2, dlp2);
        TextView t2 = new TextView(this);
        t2.setText(t("把这台交给别人控制"));
        t2.setTextSize(16);
        t2.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t2.setTextColor(Tools.textColor(this));
        head2.addView(t2);
        slave.addView(head2);

        TextView d2 = new TextView(this);
        d2.setText(t("在这台打开调试通道，把 IP 和端口摊给对方；有 Root 一键开 5555，没 Root 带你走系统无线调试。"));
        d2.setTextSize(11.5f);
        d2.setTextColor(Tools.subTextColor(this));
        d2.setLineSpacing(dp(3), 1f);
        d2.setPadding(0, dp(7), 0, dp(10));
        slave.addView(d2);

        TextView go2 = new TextView(this);
        go2.setText(t("打开被控端 →"));
        go2.setTextSize(12.5f);
        go2.setTextColor(Tools.textColor(this));
        go2.setGravity(Gravity.CENTER);
        go2.setPadding(dp(14), dp(7), dp(14), dp(7));
        go2.setBackground(Tools.liquidGlassCard(this, 12));
        LinearLayout.LayoutParams glp2 = new LinearLayout.LayoutParams(-2, -2);
        glp2.gravity = Gravity.END;
        go2.setLayoutParams(glp2);
        View.OnClickListener openHost = v -> startActivity(new Intent(this, RemoteHostActivity.class));
        go2.setOnClickListener(openHost);
        slave.setOnClickListener(openHost);
        slave.addView(go2);
        root.addView(slave);

        TextView foot = new TextView(this);
        foot.setText(t("连上之后：点画面＝点对方屏幕，拖动＝滑动，长按＝长按；画面右下角 ⛶ 是全屏，顶栏那颗状态点一下能断开。"));
        foot.setTextSize(11);
        foot.setTextColor(Tools.subTextColor(this));
        foot.setLineSpacing(dp(3), 1f);
        foot.setPadding(dp(2), dp(2), 0, 0);
        root.addView(foot);
        return root;
    }

    /** 最近设备一行：名称 + 地址，点一下带地址进主控并自动连。 */
    private View devRow(RemoteDevices.Dev dev) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(11), dp(14), dp(11));
        r.setBackground(Tools.liquidGlassCard(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 0, 0, dp(8));
        r.setLayoutParams(lp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(dev.name == null || dev.name.isEmpty() ? dev.host : dev.name);
        t.setTextSize(13.5f);
        t.setTextColor(Tools.textColor(this));
        col.addView(t);
        TextView s = new TextView(this);
        s.setText(dev.host + ":" + dev.port);
        s.setTextSize(10.5f);
        s.setTextColor(Tools.subTextColor(this));
        s.setPadding(0, dp(2), 0, 0);
        col.addView(s);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView conn = new TextView(this);
        conn.setText(t("连接"));
        conn.setTextSize(11.5f);
        conn.setTextColor(Tools.textColor(this));
        conn.setPadding(dp(12), dp(6), dp(12), dp(6));
        conn.setBackground(Tools.liquidGlassCard(this, 12));
        r.addView(conn);

        final String h = dev.host;
        final int p = dev.port;
        View.OnClickListener c = v -> {
            Intent i = new Intent(this, RemoteControlActivity.class);
            i.putExtra("mode", 0);
            i.putExtra("host", h);
            i.putExtra("port", String.valueOf(p));
            startActivity(i);
        };
        conn.setOnClickListener(c);
        r.setOnClickListener(c);
        return r;
    }
}
