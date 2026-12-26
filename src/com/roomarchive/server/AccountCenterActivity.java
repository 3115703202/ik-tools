package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.roomarchive.server.netdisk.Account;
import com.roomarchive.server.netdisk.AccountStore;

import java.util.List;

/** 网盘账号中心：夸克 / UC / 123 / 百度 / 115 / 迅雷 / 光鸭 / 139 / 蓝奏 / 蓝奏优享 / 小飞机 / 城通。 */
public class AccountCenterActivity extends BaseActivity {
    private LinearLayout listBox;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(24));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("网盘账号"));
        root.addView(title);

        TextView tip = new TextView(this);
        tip.setText("登录后大文件走你自己的账号取链；夸克 / UC 支持临时转存并在下载结束后清理。全部 12 个平台只保存官方登录会话，不保存密码。");
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, dp(6), 0, dp(14));
        root.addView(tip);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);
        setContentView(sv);
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (listBox != null) render();
    }

    private void render() {
        listBox.removeAllViews();
        addPlatform("quark", I18n.t("夸克网盘"), "https://pan.quark.cn/favicon.ico");
        addPlatform("uc", I18n.t("UC 网盘"), "https://drive.uc.cn/favicon.ico");
        addPlatform("pan123", I18n.t("123 云盘"), "https://www.123pan.com/favicon.ico");
        addPlatform("baidu", I18n.t("百度网盘"), "https://pan.baidu.com/favicon.ico");
        addPlatform("pan115", I18n.t("115 网盘"), "https://115.com/favicon.ico");
        addPlatform("xunlei", I18n.t("迅雷云盘"), "https://pan.xunlei.com/favicon.ico");
        addPlatform("guangya", I18n.t("光鸭云盘"), "https://www.guangyapan.com/favicon.ico");
        addPlatform("c139", I18n.t("139 云盘"), "https://yun.139.com/favicon.ico");
        addPlatform("lanzou", I18n.t("蓝奏云"), "https://www.lanzou.com/favicon.ico");
        addPlatform("ilanzou", I18n.t("蓝奏优享"), "https://www.ilanzou.com/favicon.ico");
        addPlatform("feijipan", I18n.t("小飞机网盘"), "https://www.feijipan.com/favicon.ico");
        addPlatform("ctfile", I18n.t("城通网盘"), "https://www.ctfile.com/favicon.ico");
    }

    private void addPlatform(final String id, final String name, String icon) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(Tools.liquidGlassCard(this, 18));
        Tools.setElevation(card, 6);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(15);
        n.setTextColor(Tools.textColor(this));
        n.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(n, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button add = pillButton(I18n.t("添加账号"), true);
        add.setOnClickListener(v -> {
            Intent it = new Intent(this, AccountLoginActivity.class);
            it.putExtra(AccountLoginActivity.EXTRA_PLATFORM, id);
            startActivity(it);
        });
        head.addView(add, new LinearLayout.LayoutParams(dp(96), dp(36)));
        card.addView(head);

        List<Account> accounts = AccountStore.get(this).list(id);
        if (accounts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("未登录。游客只能取小文件；大文件或登录限制会失败。");
            empty.setTextSize(11);
            empty.setTextColor(Tools.subTextColor(this));
            empty.setPadding(0, dp(8), 0, 0);
            card.addView(empty);
        } else {
            for (final Account a : accounts) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(10), 0, 0);

                TextView who = new TextView(this);
                who.setText((a.primary ? "● " : "○ ") + (a.displayName == null || a.displayName.length() == 0 ? name : a.displayName)
                        + (a.primary ? I18n.t("  主号") : ""));
                who.setTextSize(12);
                who.setTextColor(a.primary ? Tools.accentColor(this) : Tools.textColor(this));
                row.addView(who, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                if (!a.primary) {
                    Button use = pillButton(I18n.t("设为主号"), false);
                    use.setOnClickListener(v -> {
                        AccountStore.get(this).setPrimary(a.id, id);
                        Toast.makeText(this, I18n.t("已切换主号"), Toast.LENGTH_SHORT).show();
                        render();
                    });
                    row.addView(use, new LinearLayout.LayoutParams(dp(82), dp(34)));
                }
                Button del = pillButton(I18n.t("删除"), false);
                del.setOnClickListener(v -> confirmDelete(a, id, name));
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(dp(62), dp(34));
                dp.setMarginStart(dp(6));
                row.addView(del, dp);
                card.addView(row);
            }
        }
        listBox.addView(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
    }

    private void confirmDelete(final Account a, final String platform, String name) {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("删除账号"))
                .setMessage(I18n.t("从本机删除这个") + name + I18n.t("登录会话？"))
                .setNegativeButton(I18n.t("取消"), null)
                .setPositiveButton(I18n.t("删除"), (d, w) -> {
                    AccountStore.get(this).delete(a.id);
                    Toast.makeText(this, I18n.t("已删除"), Toast.LENGTH_SHORT).show();
                    render();
                })
                .show();
    }

    private Button pillButton(String text, boolean filled) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(filled ? Color.WHITE : Tools.textColor(this));
        b.setBackground(Tools.pillButton(this, 42, filled));
        return b;
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
}
