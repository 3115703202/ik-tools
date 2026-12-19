package com.roomarchive.server;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 玻璃实验室：把 fluidglass-ui 的材质和 DawnUI 的交互统一成 IK 的样子，
 * 一个页面里同时当“组件演示”和“回归测试台”。
 */
public class GlassLabActivity extends BaseActivity {

    private int dp(float v) { return Tools.dp(this, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, "玻璃实验室");
        setContentView(build());
    }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(18));
        root.setBackground(Tools.bgWithGlow(this));

        // ===== 标题栏 =====
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(14), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(Icons.of(this, "glass", 0xFF22D3EE, 20));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(20), dp(20));
        llp.rightMargin = dp(8);
        bar.addView(logo, llp);
        TextView title = new TextView(this);
        title.setText("玻璃实验室");
        title.setTextSize(19);
        title.setTextColor(Tools.textColor(this));
        bar.addView(title);
        TextView ver = new TextView(this);
        ver.setText("5.5.94");
        ver.setTextSize(10.5f);
        ver.setTextColor(Tools.subTextColor(this));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, -2, 1f);
        ver.setGravity(Gravity.END);
        ver.setLayoutParams(vlp);
        bar.addView(ver);
        root.addView(bar);

        TextView sub = new TextView(this);
        sub.setText("材质算法来自 fluidglass-ui（Apache-2.0），交互参照 DawnUI 重写为 Android 原生绘制。卡片可按住拖动，液体会被手指推开；下面 8 件小样都能单独嵌进其他页面。");
        sub.setTextSize(11.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setLineSpacing(dp(3), 1f);
        sub.setPadding(0, dp(6), 0, dp(12));
        root.addView(sub);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        // ===== 玻璃指标卡（材质主样张） =====
        col.addView(section("材质样张 · 3 档配色"));
        col.addView(card(0xFF00E7D2, 0xFF3CC8FF, 0xFF075F68, 1.7f, 2f,
                "OPEN API", "今日调用", "1,284", "次", 12.4f));
        col.addView(card(0xFF22D3EE, 0xFF6366F1, 0xFF141B4D, 3.1f, 1.6f,
                "CDN", "本月流量", "946", "MB", 8.1f));
        col.addView(card(0xFF34D399, 0xFF0EA5E9, 0xFF064E52, 4.6f, 1.2f,
                "SANDBOX", "沙箱负载", "37", "%", -6.2f));

        // ===== 交互移植 =====
        col.addView(section("交互移植 · 8 件（点一下试试）"));
        String[][] demos = {
                {"drops", "融合水滴", "两个球靠近时表面张力拉出一座桥，用来做同步状态/后台任务"},
                {"rubber", "橡皮搜索框", "按住时整个框被拉长的回弹，替代生硬的下划线聚焦"},
                {"rocker", "翘板开关", "哪端压下去哪端亮，比滑块开关更有物理感"},
                {"bars", "柱状淡入", "三根柱相位错开的呼吸，做“正在加载/正在算”的轻提示"},
                {"snap", "吸附网格", "拖到哪格就吸哪格，做图标排序或九宫格选色"},
                {"bloom", "花开开关", "六个花瓣随状态开合，适合“启用/展开”这种一次性动作"},
                {"meter", "液体高度计", "带波浪的液面上涨，做存储/电量/进度的可视条"},
                {"goo", "粘滞按钮", "按下去横向拉伸、松手回弹，主操作按钮用它手感最明显"},
        };
        for (int i = 0; i < demos.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.topMargin = dp(10);
            row.setLayoutParams(rlp);
            row.addView(cell(demos[i][0], demos[i][1], demos[i][2]), weight(1));
            View gap = new View(this);
            gap.setLayoutParams(new LinearLayout.LayoutParams(dp(10), 1));
            row.addView(gap);
            if (i + 1 < demos.length) {
                row.addView(cell(demos[i + 1][0], demos[i + 1][1], demos[i + 1][2]), weight(1));
            } else {
                View holder = new View(this);
                holder.setLayoutParams(weight(1));
                row.addView(holder);
            }
            col.addView(row);
        }

        // ===== 许可 =====
        col.addView(section("许可与来源"));
        TextView lic = new TextView(this);
        lic.setText("玻璃材质 Fluid Glass UI © csuyincs-creator，Apache-2.0，已保留版权声明并改写为 Android 实现；"
                + "DawnUI 仅参考交互思路，未复制其源码。DawnUI 主体为 PolyForm Noncommercial 1.0.0，"
                + "若要拿它的组件做商业用途，需另行取得作者授权。");
        lic.setTextSize(11f);
        lic.setTextColor(Tools.subTextColor(this));
        lic.setLineSpacing(dp(3), 1f);
        lic.setPadding(0, dp(8), 0, dp(8));
        col.addView(lic);

        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    private LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, -2, w);
    }

    private TextView section(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(12f);
        tv.setTextColor(Tools.subTextColor(this));
        tv.setPadding(dp(2), dp(14), 0, dp(2));
        return tv;
    }

    private View card(int a, int b, int c, float seed, float speed,
                      String eyebrow, String label, String value, String unit, float change) {
        GlassCard card = new GlassCard(this);
        card.config(a, b, c, seed, speed).text(eyebrow, label, value, unit, change);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(144));  // token: 144
        lp.topMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private View cell(String key, String name, String desc) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Tools.liquidGlassCard(this, 16));
        box.setPadding(dp(8), dp(8), dp(8), dp(10));

        View demo = GlassDemos.create(this, key);
        box.addView(demo, new LinearLayout.LayoutParams(-1, dp(112)));

        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(12.5f);
        n.setTextColor(Tools.textColor(this));
        n.setPadding(dp(4), dp(6), 0, 0);
        box.addView(n);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(10f);
        d.setTextColor(Tools.subTextColor(this));
        d.setLineSpacing(dp(2), 1f);
        d.setPadding(dp(4), dp(2), 0, 0);
        box.addView(d);
        return box;
    }
}
