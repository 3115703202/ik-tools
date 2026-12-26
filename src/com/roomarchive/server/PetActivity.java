package com.roomarchive.server;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 桌面宠物开关。 */
public class PetActivity extends BaseActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        P2.attach(this, I18n.t("桌面宠物"));
        Tools.applyStatusBar(this); getWindow().setStatusBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(22), dp(34), dp(22), dp(30)); root.setBackground(Tools.bgWithGlow(this));
        TextView t = new TextView(this); t.setText("桌面宠物"); t.setTextSize(30); t.setTextColor(Tools.textColor(this)); t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); root.addView(t);
        TextView s = new TextView(this); s.setText("一只液态小龙，悬浮在桌面，可拖动；长按拖到任意位置。"); s.setTextSize(13); s.setTextColor(Tools.subTextColor(this)); s.setPadding(0, dp(6), 0, dp(24)); root.addView(s);
        root.addView(btn(I18n.t("召唤宠物"), Tools.accentColor(this), () -> {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                P2.permission(this, I18n.t("需要悬浮窗权限"),
                        I18n.t("桌面宠物要显示在其他应用上层，必须开启「显示在其他应用上层」。宠物只做本地动画，不联网、不读取屏幕内容。"),
                        I18n.t("去开启"), () -> {
                            try {
                                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                            } catch (Throwable e) {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                            }
                        });
                return;
            }
            Fg.start(this, PetService.class);
            P2.put(this, I18n.t("桌面宠物"), "running", "1");
            DiagLog.mark(I18n.t("桌面宠物"), "summon", "size=" + getSharedPreferences("ik_pet", MODE_PRIVATE).getInt("pet_size", 120));
            Toast.makeText(this, I18n.t("已召唤"), Toast.LENGTH_SHORT).show();
        }));
        root.addView(btn(I18n.t("收回宠物"), Tools.isDark(this) ? 0xFF3A4050 : 0xFF44444C, () -> {
            stopService(new Intent(this, PetService.class));
            P2.put(this, I18n.t("桌面宠物"), "running", "0");
            DiagLog.mark(I18n.t("桌面宠物"), "dismiss", "user");
            Toast.makeText(this, I18n.t("已收回"), Toast.LENGTH_SHORT).show();
        }));

        TextView sizeTip = new TextView(this); sizeTip.setText("宠物大小"); sizeTip.setTextSize(13); sizeTip.setTextColor(Tools.subTextColor(this)); root.addView(sizeTip);
        LinearLayout sizeRow = new LinearLayout(this); sizeRow.setOrientation(LinearLayout.HORIZONTAL); sizeRow.setPadding(0, dp(8), 0, dp(16)); root.addView(sizeRow);
        String[] names = {I18n.t("小"), I18n.t("中"), I18n.t("大")}; int[] vals = {90, 120, 160};
        int cur = getSharedPreferences("ik_pet", MODE_PRIVATE).getInt("pet_size", 120);
        for (int i = 0; i < names.length; i++) {
            final int v = vals[i];
            TextView c = new TextView(this); c.setText(names[i]); c.setTextSize(14); c.setGravity(Gravity.CENTER);
            c.setTextColor(0xFFFFFFFF); android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(cur == v ? Tools.accentColor(this) : (Tools.isDark(this) ? 0xFF3A4150 : 0xFF9CA3AF));
            g.setCornerRadius(dp(24)); c.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f); lp.rightMargin = dp(8); c.setLayoutParams(lp);
            c.setContentDescription(I18n.t("宠物大小") + names[i] + (cur == v ? I18n.t("，当前选择") : ""));
            c.setOnClickListener(x -> {
                getSharedPreferences("ik_pet", MODE_PRIVATE).edit().putInt("pet_size", v).apply();
                P2.put(this, I18n.t("桌面宠物"), "size", String.valueOf(v));
                Toast.makeText(this, I18n.t("已设 ") + (v == 90 ? I18n.t("小") : v == 120 ? I18n.t("中") : I18n.t("大")) + I18n.t("，重新召唤生效"), Toast.LENGTH_SHORT).show();
                recreate();
            });
            sizeRow.addView(c);
        }
        android.widget.Switch auto = new android.widget.Switch(this);
        auto.setText("开机自动召唤"); auto.setTextSize(14); auto.setTextColor(Tools.textColor(this));
        auto.setChecked(getSharedPreferences("ik_pet", MODE_PRIVATE).getBoolean("pet_autostart", false));
        auto.setOnCheckedChangeListener((btnAuto, checked) -> {
            getSharedPreferences("ik_pet", MODE_PRIVATE).edit().putBoolean("pet_autostart", checked).apply();
            Toast.makeText(this, checked ? I18n.t("已开启，重启后自动出现") : I18n.t("已关闭"), Toast.LENGTH_SHORT).show();
        });
        root.addView(auto);
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));
        setContentView(sv);
    }
    private TextView btn(String text, int color, Runnable r) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(16); v.setGravity(Gravity.CENTER); v.setTextColor(Color.WHITE); v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(14)); v.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54)); lp.bottomMargin = dp(12); v.setLayoutParams(lp);
        v.setOnClickListener(x -> r.run()); return v;
    }
    int dp(int v){ return Math.round(v*getResources().getDisplayMetrics().density); }
}
