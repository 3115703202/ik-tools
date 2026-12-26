package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 单独的开源声明页：AGPL-3.0、源码获取方式、第三方归属。
 * 完整源码按 AGPL 要求可通过邮箱索取。
 */
public class OpenSourceActivity extends BaseActivity {

    /** 源码索取邮箱：用户明确提供，公开写在开源声明里 */
    public static final String SOURCE_EMAIL = "1693694791@qq.com";
    public static final String SOURCE_REPO = "https://github.com/3115703202/ik-tools";
    public static final String AGPL_URL = "https://www.gnu.org/licenses/agpl-3.0.html";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(24));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("开源声明");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        Tools.gradientText(title, Tools.accentGradient(this));

        TextView sub = new TextView(this);
        sub.setText("IK工具箱整体以 AGPL-3.0 发布");
        sub.setTextSize(12);
        sub.setTextColor(Tools.accentColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(18));
        root.addView(sub);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 20));
        Tools.setElevation(card, 8);

        card.addView(section(I18n.t("完整源码获取")));
        card.addView(body(I18n.t("按 AGPL-3.0 要求，分发本软件时应向接收者提供对应版本的完整源码。\n\n")
                + I18n.t("发邮件到 ") + SOURCE_EMAIL + "\n"
                + I18n.t("主题写“IK工具箱源码申请”，说明你拿到的是哪个版本（当前 ") + appVersionLabel() + I18n.t("）和用途，作者会回复对应源码包。")));

        card.addView(section(I18n.t("公开仓库")));
        card.addView(body(SOURCE_REPO + I18n.t("\n也可以直接从仓库获取公开源码。")));

        card.addView(section(I18n.t("第三方归属")));
        card.addView(body(I18n.t("网盘解析层参考 YunGet 2.7.37 的公开接口行为，使用 Java 重写；")
                + I18n.t("未整体嵌入 YunGet 的 APK、UI、下载引擎、账号体系或插件运行时。\n")
                + "YunGet：https://github.com/jiayuxuan123/YunGet"));

        card.addView(section(I18n.t("AGPL 要点")));
        card.addView(body(I18n.t("• 可以运行、研究、修改和再分发本软件。\n")
                + I18n.t("• 修改后分发，或以网络服务方式提供修改版，必须按 AGPL-3.0 公开对应源码。\n")
                + I18n.t("• 分发时必须保留 LICENSE、NOTICE 和本开源声明。\n")
                + I18n.t("• 本软件不提供担保，使用风险由使用者自行承担。")));

        root.addView(card);
        root.addView(spacer(16));

        Button mail = pill(I18n.t("发邮件索取源码"), true);
        mail.setOnClickListener(v -> sendMail());
        root.addView(mail, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));

        root.addView(spacer(10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button copy = pill(I18n.t("复制邮箱"), false);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("email", SOURCE_EMAIL));
            Toast.makeText(this, I18n.t("邮箱已复制"), Toast.LENGTH_SHORT).show();
        });
        row.addView(copy, new LinearLayout.LayoutParams(0, dp(42), 1f));

        Button gh = pill(I18n.t("GitHub 仓库"), false);
        gh.setOnClickListener(v -> openUrl(SOURCE_REPO));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        gp.setMarginStart(dp(8));
        row.addView(gh, gp);

        Button agpl = pill(I18n.t("AGPL 全文"), false);
        agpl.setOnClickListener(v -> openUrl(AGPL_URL));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, dp(42), 1f);
        ap.setMarginStart(dp(8));
        row.addView(agpl, ap);

        root.addView(row);

        root.addView(spacer(18));
        TextView foot = new TextView(this);
        foot.setText("本页与工程根目录的 LICENSE、NOTICE、开源声明.md 以及 assets/OPEN_SOURCE.md 保持一致。");
        foot.setTextSize(10);
        foot.setTextColor(Tools.subTextColor(this));
        foot.setGravity(Gravity.CENTER);
        root.addView(foot);

        setContentView(scroll);
    }

    private TextView section(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.accentColor(this));
        t.setPadding(0, dp(14), 0, dp(6));
        return t;
    }

    private TextView body(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTextColor(Tools.subTextColor(this));
        t.setLineSpacing(dp(3), 1.0f);
        t.setTextIsSelectable(true);
        return t;
    }

    private Button pill(String text, boolean filled) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(filled ? Color.WHITE : Tools.textColor(this));
        b.setBackground(Tools.pillButton(this, 42, filled));
        return b;
    }

    private String appVersionLabel() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            long code = android.os.Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode;
            return pi.versionName + " / " + code;
        } catch (Throwable ignored) {
            return I18n.t("未知版本");
        }
    }

    private void sendMail() {
        try {
            String subject = Uri.encode(I18n.t("IK工具箱源码申请"));
            String body = Uri.encode(I18n.t("版本：") + appVersionLabel() + I18n.t("\n用途：\n"));
            Intent it = new Intent(Intent.ACTION_SENDTO,
                    Uri.parse("mailto:" + SOURCE_EMAIL + "?subject=" + subject + "&body=" + body));
            startActivity(it);
        } catch (Throwable t) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("email", SOURCE_EMAIL));
            Toast.makeText(this, I18n.t("没有邮件应用，邮箱已复制"), Toast.LENGTH_LONG).show();
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("没有可用浏览器"), Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private android.view.View spacer(int h) {
        android.view.View v = new android.view.View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
