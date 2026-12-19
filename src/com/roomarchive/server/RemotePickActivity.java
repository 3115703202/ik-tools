package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 手机控手机 入口页：先问清楚这台手机要干什么。
 *  · 我来控制别人 → 再问对方装没装 IK、走无线还是数据线，然后进主控端
 *  · 让别人控制我 → 直接进被控端
 */
public class RemotePickActivity extends BaseActivity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, "手机控手机");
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
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageDrawable(Icons.of(this, "phonectrl", 0xFF06B6D4, 20));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(20), dp(20));
        llp.rightMargin = dp(8);
        bar.addView(logo, llp);
        TextView title = new TextView(this);
        title.setText("手机控手机");
        title.setTextSize(19);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        root.addView(bar);

        TextView sub = new TextView(this);
        sub.setText("两台手机都得点一次「允许调试」，这是系统拦的，谁都绕不过。选一边开始。");
        sub.setTextSize(11.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setLineSpacing(dp(3), 1f);
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        root.addView(card("我来控制别人的手机",
                "投屏 + 点击拖动 + 按键 + 传文件装包 + 脚本回放。对方装没装 IK 都能连，选无线还是数据线下一步再说。",
                0xFF0EA5E9, v -> pickPeer()));

        root.addView(card("把这台交给别人控制",
                "在这台打开调试通道，把 IP 和端口摊给对方；有 Root 一键开 5555，没 Root 带你走系统无线调试。",
                0xFF8B5CF6, v -> startActivity(new Intent(this, RemoteHostActivity.class))));

        TextView foot = new TextView(this);
        foot.setText("连上之后：点画面＝点对方屏幕，拖动＝滑动，长按＝长按；顶栏那颗状态点一下能断开。");
        foot.setTextSize(11);
        foot.setTextColor(Tools.subTextColor(this));
        foot.setLineSpacing(dp(3), 1f);
        foot.setPadding(0, dp(14), 0, 0);
        root.addView(foot);
        return root;
    }

    private View card(String title, String desc, int accent, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(accent);
        dot.setBackground(g);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(8);
        head.addView(dot, dlp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        head.addView(t);
        c.addView(head);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(11.5f);
        d.setTextColor(Tools.subTextColor(this));
        d.setLineSpacing(dp(3), 1f);
        d.setPadding(0, dp(7), 0, dp(10));
        c.addView(d);

        TextView go = new TextView(this);
        go.setText("开始 →");
        go.setTextSize(12.5f);
        go.setTextColor(Tools.textColor(this));
        go.setGravity(Gravity.CENTER);
        go.setPadding(dp(14), dp(7), dp(14), dp(7));
        go.setBackground(Tools.liquidGlassCard(this, 12));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.gravity = Gravity.END;
        go.setLayoutParams(glp);
        c.addView(go);

        c.setOnClickListener(click);
        go.setOnClickListener(click);
        return c;
    }

    /** 主控端第二问：对方装没装 IK、走无线还是数据线。 */
    private void pickPeer() {
        String[] items = {
                "对方装了 IK · 让他开「被控端」",
                "对方没装 IK · 同一 Wi-Fi，用系统无线调试",
                "对方没装 IK · 插数据线（先在电脑 adb forward）"
        };
        new AlertDialog.Builder(this)
                .setTitle("对方那台手机怎么连")
                .setItems(items, (d, which) -> goControl(which + 1))
                .show();
    }

    private void goControl(int mode) {
        Intent i = new Intent(this, RemoteControlActivity.class);
        i.putExtra("mode", mode);
        startActivity(i);
    }
}
