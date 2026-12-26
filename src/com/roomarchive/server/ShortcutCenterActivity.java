package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.Toast;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * 快捷方式管理。
 * 5.5.186 新增：以前只能靠长按图标看有什么，看不到也删不掉；这里把动态、固定两类
 * 全列出来，能单删、能全清，还能一键把常用功能发到桌面。
 */
public class ShortcutCenterActivity extends BaseActivity {

    private LinearLayout box;
    private TextView summary;

    private int dp(float v) { return Tools.dp(this, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("快捷方式"));
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), 0);
        root.setBackground(Tools.bgWithGlow(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(12), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("快捷方式");
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        root.addView(bar);

        summary = new TextView(this);
        summary.setTextSize(11.5f);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setLineSpacing(dp(3), 1f);
        summary.setPadding(dp(2), dp(6), 0, dp(10));
        root.addView(summary);

        ScrollView sv = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, dp(24));
        sv.addView(box);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    private void refresh() {
        box.removeAllViews();
        List<ShortcutInfo> dyn = ShortcutHub.dynamics(this);
        List<ShortcutInfo> pin = ShortcutHub.pinned(this);
        summary.setText("长按桌面上的 IK 图标，看到的是「动态快捷方式」（系统最多 "
                + ShortcutHub.maxCount(this) + I18n.t(" 条，现在 ") + dyn.size() + I18n.t(" 条）；")
                + I18n.t("「固定」的是已经摆到桌面的独立图标，现在 ") + pin.size() + I18n.t(" 个。"));

        // 一键发到桌面
        section(I18n.t("发到桌面"));
        box.addView(action(I18n.t("手机控手机"), I18n.t("连另一台手机：投屏 / 触控 / 传文件"), "phonectrl"));
        box.addView(action(I18n.t("IK 快传"), I18n.t("发给附近的人：Wi-Fi Direct / 热点 / 同 WiFi"), "ikshare"));
        box.addView(action(I18n.t("模拟来电"), I18n.t("点开直接进一键来电"), "simcall"));
        box.addView(action(I18n.t("接收箱"), I18n.t("从对方拉回来的文件与安装包"), "inbox"));
        box.addView(action(I18n.t("下载中心"), I18n.t("正在下载与已完成"), "downloads"));
        box.addView(action(I18n.t("虚拟机"), I18n.t("选 APK 进沙箱跑"), "sandbox"));
        box.addView(action(I18n.t("实时变声"), I18n.t("接 Shizuku 后直接变声"), "voice"));

        section(I18n.t("动态（长按图标可见）"));
        if (dyn.isEmpty()) {
            box.addView(hint("还是一条都没有。点上面任意一项，选「长按可见」就会出现在这里。"));
        } else {
            for (final ShortcutInfo s : dyn) {
                box.addView(item(labelOf(s), "id " + s.getId(), I18n.t("删除"), v -> {
                    ShortcutHub.remove(this, s.getId());
                    toast("已删 " + labelOf(s));
                    refresh();
                }));
            }
            box.addView(item(I18n.t("全部清空"), dyn.size() + I18n.t(" 条动态快捷方式"), I18n.t("清空"), v -> confirmClear()));
        }

        section(I18n.t("固定（桌面独立图标）"));
        if (pin.isEmpty()) {
            box.addView(hint("没有固定到桌面的图标。固定的图标只能长按桌面自己删，系统不给应用代删权限。"));
        } else {
            for (ShortcutInfo s : pin) {
                box.addView(item(labelOf(s), "id " + s.getId() + I18n.t(" · 长按桌面图标可移除"), "", null));
            }
        }
    }

    private String labelOf(ShortcutInfo s) {
        CharSequence c = s.getShortLabel();
        if (c == null || c.length() == 0) c = s.getLongLabel();
        return c == null ? s.getId() : c.toString();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("清空全部动态快捷方式？"))
                .setMessage(I18n.t("长按 IK 图标里的那些条目会全部消失，桌面已经固定出去的独立图标不受影响。"))
                .setPositiveButton(I18n.t("清空"), (d, w) -> {
                    ShortcutHub.clearDynamic(this);
                    toast("已清空");
                    refresh();
                })
                .setNegativeButton(I18n.t("算了"), null).show();
    }

    private void section(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(12);
        v.setTextColor(Tools.subTextColor(this));
        v.setPadding(dp(2), dp(12), 0, dp(6));
        box.addView(v);
    }

    private View hint(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(11.5f);
        v.setTextColor(Tools.subTextColor(this));
        v.setLineSpacing(dp(3), 1f);
        v.setPadding(dp(14), dp(12), dp(14), dp(12));
        v.setBackground(Tools.liquidGlassCard(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    /** 已有则「取消」、没有则「长按可见 / 发到桌面」。 */
    private View action(final String label, String desc, final String go) {
        final String id = "ik_go_" + go;
        boolean exists = false;
        for (ShortcutInfo s : ShortcutHub.dynamics(this)) if (id.equals(s.getId())) exists = true;
        return item(label, desc, exists ? I18n.t("已加") : I18n.t("添加"), v -> {
            android.graphics.drawable.Icon icon = android.graphics.drawable.Icon.createWithResource(
                    this, R.drawable.ic_launcher);
            android.content.pm.ShortcutInfo info = ShortcutHub.build(this, id, label, go, icon);
            int n = ShortcutHub.merge(this, java.util.Collections.singletonList(info));
            toast(n > 0 ? I18n.t("已加：") + label + I18n.t("（长按 IK 图标可见）") : I18n.t("写不进去，可能已达上限"));
            refresh();
        });
    }

    private View item(String title, String sub, String btn, View.OnClickListener cb) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(11), dp(14), dp(11));
        card.setBackground(Tools.liquidGlassCard(this, 15));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13.5f);
        t.setTextColor(Tools.textColor(this));
        col.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(10.5f);
            s.setTextColor(Tools.subTextColor(this));
            s.setPadding(0, dp(2), 0, 0);
            col.addView(s);
        }
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        if (btn != null && !btn.isEmpty() && cb != null) {
            TextView b = new TextView(this);
            b.setText(btn);
            b.setTextSize(11.5f);
            b.setTextColor(0xFFFFFFFF);
            b.setPadding(dp(12), dp(6), dp(12), dp(6));
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFF0EA5E9, 0xFF06B6D4});
            g.setCornerRadius(dp(12));
            b.setBackground(g);
            b.setOnClickListener(cb);
            card.addView(b);
        }
        return card;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
