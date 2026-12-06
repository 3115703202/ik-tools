package com.roomarchive.server;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 安全护盾：本机扫描已安装应用的危险权限，不上传任何应用清单。 */
public class SecurityShieldActivity extends BaseActivity {
    private LinearLayout list;
    private TextView summary;
    private TextView highBig;
    private TextView scanBtn;
    private TextView shareBtn;
    private String lastReport = "";
    private volatile boolean scanning = false;
    private static final String[] DANGER = {
            "android.permission.READ_SMS", "android.permission.CALL_PHONE",
            "android.permission.RECORD_AUDIO", "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.READ_CONTACTS", "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.READ_CALL_LOG"};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        P2.attach(this, "安全护盾");
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(34));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));

        root.addView(UiKit.header(this, "SECURITY", "安全护盾",
                "扫描本机应用的敏感权限与安装来源；只在本机计算，应用清单不上传。"));

        LinearLayout hero = UiKit.panel(this);
        hero.addView(UiKit.chip(this, "高风险应用", 0xFFF59E0B), new LinearLayout.LayoutParams(-2, -2));
        highBig = new TextView(this);
        highBig.setText("—");
        highBig.setTextSize(46);
        highBig.setTypeface(Typeface.DEFAULT_BOLD);
        highBig.setTextColor(Tools.textColor(this));
        highBig.setPadding(0, dp(8), 0, 0);
        hero.addView(highBig);
        summary = new TextView(this);
        summary.setTextSize(13);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setText("正在扫描本机应用…");
        hero.addView(summary);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        root.addView(hero, hp);

        TextView merged = new TextView(this);
        merged.setText("与「隐私检查」共用同一套权限口径，点这里回到隐私检查 →");
        merged.setTextSize(12);
        merged.setTextColor(Tools.accentColor(this));
        merged.setPadding(0, dp(6), 0, dp(2));
        merged.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, PrivacyCheckActivity.class)));
        root.addView(merged);

        scanBtn = UiKit.button(this, "重新扫描", true, this::scan);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(50));
        slp.topMargin = dp(14);
        root.addView(scanBtn, slp);

        shareBtn = UiKit.button(this, "分享扫描报告", false, () -> {
            if (lastReport.isEmpty()) {
                P2.toast(this, "先完成一次扫描");
                return;
            }
            P2.shareText(this, "安全护盾扫描报告", lastReport);
        });
        shareBtn.setAlpha(0.5f);
        shareBtn.setEnabled(false);
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(-1, dp(48));
        shp.topMargin = dp(8);
        root.addView(shareBtn, shp);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.topMargin = dp(12);
        root.addView(list, llp);

        setContentView(sv);
        scan();
    }

    private void scan() {
        if (list == null || scanning) return;
        scanning = true;
        list.removeAllViews();
        highBig.setText("…");
        summary.setText("正在后台扫描本机应用，安装较多时约需几秒…");
        if (scanBtn != null) {
            scanBtn.setEnabled(false);
            scanBtn.setAlpha(0.55f);
            scanBtn.setText("扫描中…");
        }
        DiagLog.mark("安全护盾", "scan-start", P2.widthDp(this) + "dp");
        new Thread(() -> {
            List<String[]> risky = new ArrayList<>();
            int total = 0;
            int high = 0;
            String err = null;
            try {
                PackageManager pm = getPackageManager();
                for (PackageInfo pi : pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)) {
                    total++;
                    if (pi.requestedPermissions == null) continue;
                    int n = 0;
                    for (String p : pi.requestedPermissions) {
                        for (String d : DANGER) if (d.equals(p)) n++;
                    }
                    if (n >= 3) {
                        high++;
                        String name;
                        try {
                            name = pm.getApplicationLabel(pi.applicationInfo).toString();
                        } catch (Throwable t2) {
                            name = pi.packageName;
                        }
                        risky.add(new String[]{name, pi.packageName, String.valueOf(n)});
                    }
                }
            } catch (Throwable t) {
                err = P0.errorText(t);
            }
            final int ft = total, fh = high;
            final String fe = err;
            runOnUiThread(() -> renderScan(risky, ft, fh, fe));
        }, "security-scan").start();
    }

    private void renderScan(List<String[]> risky, int total, int high, String err) {
        scanning = false;
        if (isFinishing()) return;
        if (scanBtn != null) {
            scanBtn.setEnabled(true);
            scanBtn.setAlpha(1f);
            scanBtn.setText("重新扫描");
        }
        if (err != null) {
            highBig.setText("—");
            summary.setText("扫描没有完成：" + err);
            P2.error(this, "扫描失败", "读取应用列表被系统拒绝或超时。可重试，或在系统设置里允许本应用查询已安装应用。", this::scan);
            DiagLog.e("安全护盾", "scan", new Exception(err));
            return;
        }
        highBig.setText(String.valueOf(high));
        summary.setText("已扫描 " + total + " 个应用 · 3 项以上敏感权限 "
                + high + " 个 · 下面只列前 12 个");

        StringBuilder rep = new StringBuilder();
        rep.append("IK工具箱 · 安全护盾扫描\n")
                .append("设备：").append(P0.deviceSummary()).append('\n')
                .append("已扫描：").append(total).append(" 个应用\n")
                .append("3 项以上敏感权限：").append(high).append(" 个\n");

        for (int i = 0; i < risky.size() && i < 12; i++) {
            LinearLayout row = UiKit.panel(this);
            row.setPadding(dp(15), dp(12), dp(15), dp(12));
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText(risky.get(i)[0]);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(Tools.textColor(this));
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            top.addView(UiKit.chip(this, risky.get(i)[2] + " 项", 0xFFF59E0B));
            row.addView(top);
            TextView pkg = new TextView(this);
            pkg.setText(risky.get(i)[1]);
            pkg.setTextSize(11);
            pkg.setTextColor(Tools.subTextColor(this));
            pkg.setPadding(0, dp(4), 0, 0);
            row.addView(pkg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            list.addView(row, lp);
            rep.append(i + 1).append(". ").append(risky.get(i)[0])
                    .append(" (").append(risky.get(i)[1]).append(") · ")
                    .append(risky.get(i)[2]).append(" 项\n");
        }
        if (risky.isEmpty()) {
            LinearLayout okBox = UiKit.panel(this);
            TextView ok = new TextView(this);
            ok.setText("没有发现 3 项以上敏感权限的应用。");
            ok.setTextSize(13);
            ok.setTextColor(0xFF22C55E);
            okBox.addView(ok);
            list.addView(okBox, new LinearLayout.LayoutParams(-1, -2));
            rep.append("未发现 3 项以上敏感权限的应用。\n");
        }
        rep.append("\n说明：敏感权限多不等于恶意，地图、通讯、录音类应用本身就需要；本报告只做可见化，不自动卸载。");
        lastReport = rep.toString();
        if (shareBtn != null) {
            shareBtn.setEnabled(true);
            shareBtn.setAlpha(1f);
        }
        DiagLog.mark("安全护盾", "scan-done", total + " apps / " + high + " risky");
        TextView note = new TextView(this);
        note.setText("说明：敏感权限多不等于恶意，地图、通讯、录音类应用本身就需要；这里只做可见化，不自动卸载。");
        note.setTextSize(11);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(dp(4), dp(16), dp(4), 0);
        list.addView(note);
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
