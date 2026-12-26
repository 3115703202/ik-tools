package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 应用伪装：不修改目标应用本身，只给它生成一个改了名字和图标的桌面快捷方式。
 * 这是普通 Android 应用能做到的、最接近“换其他应用图标”的方案；要连原图标一起藏，
 * 去「图标隐身」页处理。
 */
public class AppDisguiseActivity extends BaseActivity {

    private static final String[] ICON_NAMES = {
            I18n.t("原图标"), I18n.t("计算器"), I18n.t("相册"), I18n.t("文件管理"), I18n.t("相机"), I18n.t("天气"), I18n.t("设置"), I18n.t("音乐"), I18n.t("浏览器"), I18n.t("备忘录")
    };
    private static final int[] ICON_RES = {
            0, R.drawable.ic_pick_calc, R.drawable.ic_pick_photo, R.drawable.ic_pick_files,
            R.drawable.ic_pick_camera, R.drawable.ic_pick_weather, R.drawable.ic_pick_settings,
            R.drawable.ic_pick_music, R.drawable.ic_pick_browser, R.drawable.ic_pick_notes
    };

    private final List<AppItem> all = new ArrayList<>();
    private final List<AppItem> shown = new ArrayList<>();
    private AppAdapter adapter;
    private EditText search;

    static class AppItem {
        String pkg;
        String label;
        Drawable icon;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        loadApps();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(12));

        TextView title = Tools.pageTitle(this, I18n.t("应用伪装"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("给已安装应用换一个名字和图标，生成独立桌面入口");
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, 0);
        root.addView(sub);

        TextView note = new TextView(this);
        note.setText("不会改原应用，原图标还在应用列表里。点新建的伪装图标会直接打开目标应用；"
                + I18n.t("想连原图标一起消失，去「图标隐身」。"));
        note.setTextSize(11);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(2), 1.0f);
        note.setPadding(dp(14), dp(12), dp(14), dp(12));
        note.setBackground(Tools.glassCard(this, 18));
        root.addView(note, topLp(12));

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("搜索应用名或包名");
        search.setTextSize(13);
        search.setTextColor(Tools.textColor(this));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setBackground(Tools.glassCard(this, 18));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filter(s.toString()); }
            @Override public void afterTextChanged(Editable s) {}
        });
        root.addView(search, topLp(10));

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setPadding(0, dp(8), 0, 0);
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.setBackgroundColor(0x00000000);
        adapter = new AppAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void loadApps() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<AppItem> tmp = new ArrayList<>();
            List<ApplicationInfo> apps;
            try {
                apps = pm.getInstalledApplications(0);
            } catch (Throwable t) {
                apps = new ArrayList<>();
            }
            for (ApplicationInfo ai : apps) {
                try {
                    if (ai.packageName.equals(getPackageName())) continue;
                    Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
                    if (launch == null) continue;
                    AppItem item = new AppItem();
                    item.pkg = ai.packageName;
                    item.label = String.valueOf(pm.getApplicationLabel(ai));
                    item.icon = pm.getApplicationIcon(ai);
                    tmp.add(item);
                } catch (Throwable ignored) {}
            }
            Collections.sort(tmp, new Comparator<AppItem>() {
                @Override public int compare(AppItem a, AppItem b) {
                    return a.label.compareToIgnoreCase(b.label);
                }
            });
            runOnUiThread(() -> {
                all.clear();
                all.addAll(tmp);
                filter(search == null ? "" : search.getText().toString());
            });
        }, "load-disguise-apps").start();
    }

    private void filter(String q) {
        String key = q == null ? "" : q.trim().toLowerCase(java.util.Locale.ROOT);
        shown.clear();
        for (AppItem a : all) {
            if (key.isEmpty() || a.label.toLowerCase(java.util.Locale.ROOT).contains(key)
                    || a.pkg.toLowerCase(java.util.Locale.ROOT).contains(key)) shown.add(a);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View convert, ViewGroup parent) {
            LinearLayout row = new LinearLayout(AppDisguiseActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackground(Tools.glassCard(AppDisguiseActivity.this, 16));

            ImageView iv = new ImageView(AppDisguiseActivity.this);
            AppItem item = shown.get(i);
            if (item.icon != null) iv.setImageDrawable(item.icon);
            row.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));

            LinearLayout texts = new LinearLayout(AppDisguiseActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            TextView name = new TextView(AppDisguiseActivity.this);
            name.setText(item.label);
            name.setTextSize(14);
            name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            name.setTextColor(Tools.textColor(AppDisguiseActivity.this));
            texts.addView(name);
            TextView pkg = new TextView(AppDisguiseActivity.this);
            pkg.setText(item.pkg);
            pkg.setTextSize(10);
            pkg.setTextColor(Tools.subTextColor(AppDisguiseActivity.this));
            pkg.setPadding(0, dp(2), 0, 0);
            texts.addView(pkg);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView arrow = new TextView(AppDisguiseActivity.this);
            arrow.setText("›");
            arrow.setTextSize(20);
            arrow.setTextColor(Tools.accentColor(AppDisguiseActivity.this));
            row.addView(arrow);

            row.setOnClickListener(v -> showDisguiseDialog(item));
            return row;
        }
    }

    private void showDisguiseDialog(AppItem item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        TextView label = new TextView(this);
        label.setText("桌面显示的名字");
        label.setTextSize(12);
        label.setTextColor(Tools.subTextColor(this));
        box.addView(label);

        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText(item.label);
        name.setSelection(name.getText().length());
        name.setTextSize(14);
        box.addView(name, topLp(6));

        TextView iconLabel = new TextView(this);
        iconLabel.setText("伪装图标");
        iconLabel.setTextSize(12);
        iconLabel.setTextColor(Tools.subTextColor(this));
        iconLabel.setPadding(0, dp(12), 0, 0);
        box.addView(iconLabel);

        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> ia = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, ICON_NAMES);
        ia.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(ia);
        box.addView(spinner, topLp(6));

        new AlertDialog.Builder(this)
                .setTitle(I18n.t("伪装 ") + item.label)
                .setView(box)
                .setPositiveButton(I18n.t("生成桌面图标"), (d, w) -> {
                    String newName = name.getText().toString().trim();
                    if (newName.isEmpty()) newName = item.label;
                    int idx = spinner.getSelectedItemPosition();
                    makeShortcut(item, newName, ICON_RES[Math.max(0, Math.min(idx, ICON_RES.length - 1))]);
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    private void makeShortcut(AppItem item, String newName, int iconRes) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, I18n.t("Android 8.0 以下不支持固定桌面快捷方式"), Toast.LENGTH_LONG).show();
            return;
        }
        // 以前 id 里拼了 System.currentTimeMillis()，同一个应用点几次就在桌面加几个图标，
        // 桌面上一排一模一样的「微信」「相册」，也是「图标重复」的来源之一。
        // 现在 id 固定到包名，并记住已经加过哪几个应用，重复点先问一句。
        String slot = "disguise_" + item.pkg;
        android.content.SharedPreferences sp = getSharedPreferences("ik_disguise", MODE_PRIVATE);
        String already = sp.getString(slot, null);
        if (already != null) {
            new AlertDialog.Builder(this)
                    .setTitle("「" + already + I18n.t("」已经加过桌面图标了"))
                    .setMessage(I18n.t("再点一次会在桌面上再加一个同样外观的图标。\n\n")
                            + I18n.t("想去掉旧的，长按桌面那个图标删掉即可；想换个名字重加，也可以直接继续。"))
                    .setPositiveButton(I18n.t("再加一个"), (d, w) -> pinShortcut(item, newName, iconRes, slot))
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
            return;
        }
        pinShortcut(item, newName, iconRes, slot);
    }

    private void pinShortcut(AppItem item, String newName, int iconRes, String slot) {
        try {
            ShortcutManager sm = (ShortcutManager) getSystemService(SHORTCUT_SERVICE);
            if (sm == null || !sm.isRequestPinShortcutSupported()) {
                Toast.makeText(this, I18n.t("当前桌面不支持固定快捷方式，换系统桌面再试"), Toast.LENGTH_LONG).show();
                return;
            }
            Intent target = getPackageManager().getLaunchIntentForPackage(item.pkg);
            if (target == null) {
                Toast.makeText(this, I18n.t("这个应用没有可启动的入口"), Toast.LENGTH_SHORT).show();
                return;
            }
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            Drawable d = iconRes == 0
                    ? getPackageManager().getApplicationIcon(item.pkg)
                    : getResources().getDrawable(iconRes, getTheme());
            Bitmap bmp = drawableToBitmap(d);

            ShortcutInfo info = new ShortcutInfo.Builder(this, slot)
                    .setShortLabel(newName)
                    .setLongLabel(newName)
                    .setIcon(Icon.createWithBitmap(bmp))
                    .setIntent(target)
                    .setActivity(new ComponentName(this, SplashActivity.class))
                    .build();
            boolean ok = sm.requestPinShortcut(info, null);
            if (ok) {
                getSharedPreferences("ik_disguise", MODE_PRIVATE)
                        .edit().putString(slot, newName).apply();
            }
            Toast.makeText(this, ok ? I18n.t("已请求添加到桌面，点桌面上的「添加」确认")
                            : I18n.t("请求失败，桌面可能不允许添加快捷方式"),
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("生成失败：") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private Bitmap drawableToBitmap(Drawable d) {
        int size = dp(108);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        if (d != null) {
            d.setBounds(0, 0, size, size);
            d.draw(canvas);
        }
        return bmp;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams topLp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }
}
