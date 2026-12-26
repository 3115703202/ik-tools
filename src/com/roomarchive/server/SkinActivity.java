package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 应用外观：切换桌面显示的图标和名称。
 * 23 套 activity-alias，切换即生效，免 root；页面采用液态玻璃卡片 + 桌面预览。
 */
public class SkinActivity extends BaseActivity {

    static final Object[][] PRESETS = new Object[][]{
            {"Default", I18n.t("IK工具箱（原版图标）"), "ic_launcher", 0xFF0F766E},
            {"Calc", I18n.t("计算器"), "ic_pick_calc", 0xFF334155},
            {"Photo", I18n.t("相册"), "ic_pick_photo", 0xFF7C3AED},
            {"Files", I18n.t("文件管理"), "ic_pick_files", 0xFF1E40AF},
            {"Weather", I18n.t("天气"), "ic_pick_weather", 0xFF0EA5E9},
            {"Calendar", I18n.t("日历"), "ic_pick_calendar", 0xFFDC2626},
            {"Recorder", I18n.t("录音机"), "ic_pick_rec", 0xFFDB2777},
            {"Notes", I18n.t("备忘录"), "ic_pick_notes", 0xFFB45309},
            {"Browser", I18n.t("浏览器"), "ic_pick_browser", 0xFF2563EB},
            {"Camera", I18n.t("相机"), "ic_pick_camera", 0xFF0891B2},
            {"Settings", I18n.t("设置"), "ic_pick_settings", 0xFF475569},
            {"Clock", I18n.t("时钟"), "ic_pick_clock", 0xFFEA580C},
            {"Music", I18n.t("音乐"), "ic_pick_music", 0xFF9333EA},
            {"Video", I18n.t("视频"), "ic_pick_video", 0xFFBE123C},
            {"Store", I18n.t("应用商店"), "ic_pick_store", 0xFF0369A1},
            {"Theme", I18n.t("主题"), "ic_pick_theme", 0xFF7C3AED},
            {"Cloud", I18n.t("云盘"), "ic_pick_cloud", 0xFF2563EB},
            {"Shop", I18n.t("购物"), "ic_pick_shop", 0xFFEA580C},
            {"Chat", I18n.t("聊天"), "ic_pick_chat", 0xFF0EA5E9},
            {"Map", I18n.t("地图"), "ic_pick_map", 0xFF16A34A},
            {"Mail", I18n.t("邮箱"), "ic_pick_mail", 0xFFDC2626},
            {"Translate", I18n.t("翻译"), "ic_pick_translate", 0xFF0891B2},
            {"Health", I18n.t("健康"), "ic_pick_health", 0xFFDC2626},
    };
    private static final String PREF = "ik_skin";

    private LinearLayout grid;
    private FrameLayout previewIcon;
    private TextView previewName, previewMeta, countText;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("应用外观"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t("换掉桌面上的名字和图标 · 免 root · 立即生效"));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        root.addView(previewCard());
        root.addView(spacer(18));

        TextView sec = Tools.sectionTitle(this, I18n.t("选择样式"));
        root.addView(sec);
        countText = new TextView(this);
        countText.setTextSize(11);
        countText.setTextColor(Tools.subTextColor(this));
        countText.setPadding(dp(2), dp(2), 0, dp(8));
        root.addView(countText);

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        root.addView(grid);

        root.addView(spacer(16));
        root.addView(refreshRow());
        root.addView(spacer(16));
        root.addView(customCard());
        root.addView(spacer(16));
        root.addView(tipCard());

        setContentView(sv);
        buildGrid();
        refreshCurrent();
    }

    /** 顶部桌面预览：一眼看到换完是什么样 */
    private View previewCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 10);

        LinearLayout home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        home.setGravity(Gravity.CENTER);
        // 桌面图标尺寸，带一点底部阴影模拟放在桌面上的样子
        FrameLayout tile = new FrameLayout(this);
        tile.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(72)));
        previewIcon = new FrameLayout(this);
        previewIcon.setLayoutParams(new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        Tools.setElevation(previewIcon, 6);
        tile.addView(previewIcon);
        home.addView(tile);
        card.addView(home);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(16);
        texts.setLayoutParams(tp);

        TextView caption = new TextView(this);
        caption.setText(I18n.t("桌面显示效果"));
        caption.setTextSize(11);
        caption.setTextColor(Tools.subTextColor(this));
        texts.addView(caption);

        previewName = new TextView(this);
        previewName.setTextSize(19);
        previewName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        previewName.setTextColor(Tools.textColor(this));
        previewName.setPadding(0, dp(4), 0, dp(4));
        texts.addView(previewName);

        previewMeta = new TextView(this);
        previewMeta.setTextSize(11);
        previewMeta.setTextColor(Tools.subTextColor(this));
        previewMeta.setText(I18n.t("点下面的样式即可换成这个"));
        texts.addView(previewMeta);
        card.addView(texts);
        return card;
    }

    private static final int REQ_CUSTOM_ICON = 7001;
    private ImageView customPreview;
    private EditText customName;

    private View customCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 10);

        TextView t = new TextView(this);
        t.setText(I18n.t("自己起名 · 自己选图"));
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        card.addView(t);

        TextView d = new TextView(this);
        d.setText(I18n.t("名字用在开屏、主界面、关于页；图片用在开屏和桌面快捷方式"));
        d.setTextSize(11);
        d.setTextColor(Tools.subTextColor(this));
        d.setPadding(0, dp(4), 0, dp(10));
        card.addView(d);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);

        customPreview = new ImageView(this);
        customPreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0x22FFFFFF);
        customPreview.setBackground(bg);
        customPreview.setClipToOutline(true);
        customPreview.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(16));
            }
        });
        row.addView(customPreview, new LinearLayout.LayoutParams(dp(64), dp(64)));
        Bitmap bm = Brand.icon(this, 256);
        if (bm != null) customPreview.setImageBitmap(bm);

        customName = new EditText(this);
        customName.setText(Brand.name(this));
        customName.setTextSize(14);
        customName.setSingleLine(true);
        customName.setHint(I18n.t("输入想显示的名字"));
        customName.setTextColor(Tools.textColor(this));
        customName.setHintTextColor(Tools.subTextColor(this));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        np.leftMargin = dp(12);
        row.addView(customName, np);

        LinearLayout act = new LinearLayout(this);
        act.setOrientation(LinearLayout.HORIZONTAL);
        act.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        al.topMargin = dp(12);
        card.addView(act, al);

        TextView pick = new TextView(this);
        pick.setText(I18n.t("选图片"));
        pick.setGravity(Gravity.CENTER);
        pick.setTextSize(13);
        pick.setTextColor(Tools.accentColor(this));
        pick.setBackground(Tools.pillButton(this, 40, false));
        act.addView(pick, new LinearLayout.LayoutParams(0, dp(40), 1));
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_CUSTOM_ICON);
        });

        TextView save = new TextView(this);
        save.setText(I18n.t("保存并应用"));
        save.setGravity(Gravity.CENTER);
        save.setTextSize(13);
        save.setTextColor(0xFFFFFFFF);
        save.setBackground(Tools.pillButton(this, 40, true));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, dp(40), 1);
        sl.leftMargin = dp(10);
        act.addView(save, sl);
        save.setOnClickListener(v -> saveBrand());

        TextView shortcut = new TextView(this);
        shortcut.setText(I18n.t("生成桌面快捷方式（带你的名字和图片）"));
        shortcut.setGravity(Gravity.CENTER);
        shortcut.setTextSize(12);
        shortcut.setTextColor(Tools.accentColor(this));
        shortcut.setBackground(Tools.pillButton(this, 40, false));
        LinearLayout.LayoutParams shl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        shl.topMargin = dp(10);
        card.addView(shortcut, shl);
        shortcut.setOnClickListener(v -> makeShortcut());

        TextView reset = new TextView(this);
        reset.setText(I18n.t("恢复默认外观（名字、图标、入口全还原）"));
        reset.setGravity(Gravity.CENTER);
        reset.setTextSize(12);
        reset.setTextColor(Tools.subTextColor(this));
        reset.setBackground(Tools.pillButton(this, 40, false));
        LinearLayout.LayoutParams rl2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        rl2.topMargin = dp(10);
        card.addView(reset, rl2);
        reset.setOnClickListener(v -> {
            Brand.save(this, I18n.t("IK工具箱"), "");
            customName.setText("IK工具箱");
            customPreview.setImageDrawable(null);
            apply("Default", I18n.t("IK工具箱"));
            Toast.makeText(this, I18n.t("已恢复默认外观"), Toast.LENGTH_SHORT).show();
        });

        TextView note = new TextView(this);
        note.setText(I18n.t("说明：Android 不允许运行时改系统桌面图标，系统图标只能选下面预置样式；你的图片会用于开屏、App 内标识，并生成一个独立桌面快捷方式。"));
        note.setTextSize(10);
        note.setTextColor(Tools.subTextColor(this));
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(0, dp(8), 0, 0);
        card.addView(note);

        return card;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CUSTOM_ICON || res != RESULT_OK || data == null || data.getData() == null) return;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (java.io.InputStream in = getContentResolver().openInputStream(data.getData())) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int sample = 1;
            while (o.outWidth / sample > 1024 || o.outHeight / sample > 1024) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap bm;
            try (java.io.InputStream in = getContentResolver().openInputStream(data.getData())) {
                bm = BitmapFactory.decodeStream(in, null, o);
            }
            if (bm == null) throw new Exception(I18n.t("图片解码失败"));
            File f = new File(getFilesDir(), "custom_icon.png");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            bm.compress(Bitmap.CompressFormat.PNG, 95, fos);
            fos.close();
            Brand.save(this, customName.getText().toString(), f.getAbsolutePath());
            customPreview.setImageBitmap(bm);
            Toast.makeText(this, I18n.t("图片已保存"), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("选图失败：") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveBrand() {
        String name = customName.getText().toString().trim();
        if (name.isEmpty()) { Toast.makeText(this, I18n.t("名字不能为空"), Toast.LENGTH_SHORT).show(); return; }
        File f = Brand.iconFile(this);
        Brand.save(this, name, f == null ? "" : f.getAbsolutePath());
        previewName.setText(name);
        Toast.makeText(this, I18n.t("已保存，开屏和主界面会显示新名字"), Toast.LENGTH_SHORT).show();
    }

    private void makeShortcut() {
        String name = customName.getText().toString().trim();
        if (name.isEmpty()) name = I18n.t("IK工具箱");
        Bitmap bm = Brand.icon(this, 288);
        if (bm == null) { Toast.makeText(this, I18n.t("先选一张图片"), Toast.LENGTH_SHORT).show(); return; }
        // 同一个固定 id 反复 pin，桌面只会越加越多，这就是「桌面上好几个 IK 图标」的另一条来源。
        // 已经加过一次就先问清楚，避免误点变成一堆重复图标。
        String pinned = getSharedPreferences(PREF, MODE_PRIVATE).getString("pinned_custom", null);
        final String fname = name;
        final Bitmap fbm = bm;
        if (pinned != null) {
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("桌面上已经有一个自定义 IK 图标了"))
                    .setMessage(I18n.t("上次加的是「") + pinned + I18n.t("」。再点一次会在桌面上再加一个同样的图标。\n\n")
                            + I18n.t("想换名字的话，先长按桌面那个旧图标删掉，再加新的；或者直接点下面「换成这套样式」，")
                            + I18n.t("样式切换不会往桌面多塞图标。"))
                    .setPositiveButton(I18n.t("再加一个"), (d, w) -> pinCustomShortcut(fname, fbm))
                    .setNeutralButton(I18n.t("先刷新桌面"), (d, w) -> refreshLauncherNow())
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
            return;
        }
        pinCustomShortcut(fname, fbm);
    }

    private void pinCustomShortcut(String name, Bitmap bm) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.content.pm.ShortcutManager sm =
                        (android.content.pm.ShortcutManager) getSystemService(SHORTCUT_SERVICE);
                android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(this, "ik_custom")
                        .setShortLabel(name)
                        .setLongLabel(name)
                        .setIcon(android.graphics.drawable.Icon.createWithBitmap(bm))
                        .setIntent(new Intent(this, SplashActivity.class).setAction(Intent.ACTION_MAIN))
                        .build();
                if (sm != null) {
                    sm.requestPinShortcut(info, null);
                    getSharedPreferences(PREF, MODE_PRIVATE).edit().putString("pinned_custom", name).apply();
                    Toast.makeText(this, I18n.t("已请求固定到桌面，按桌面提示确认"), Toast.LENGTH_LONG).show();
                }
            } else {
                Intent i = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
                i.putExtra(Intent.EXTRA_SHORTCUT_NAME, name);
                i.putExtra(Intent.EXTRA_SHORTCUT_ICON, bm);
                i.putExtra(Intent.EXTRA_SHORTCUT_INTENT, new Intent(this, SplashActivity.class));
                i.putExtra("duplicate", false);
                sendBroadcast(i);
                getSharedPreferences(PREF, MODE_PRIVATE).edit().putString("pinned_custom", name).apply();
                Toast.makeText(this, I18n.t("已添加桌面快捷方式"), Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("生成快捷方式失败：") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private View tipCard() {
        TextView tip = new TextView(this);
        tip.setText(I18n.t("· 名字只改桌面入口，App 内部和系统设置里仍是 IK工具箱\n")
                + I18n.t("· 换完回桌面即可看到；桌面有缓存就下拉刷新一下\n")
                + I18n.t("· 想加别的名字或图标，跟我说一声就行"));
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(4), 1f);
        tip.setPadding(dp(16), dp(14), dp(16), dp(14));
        tip.setBackground(Tools.liquidGlassCard(this, 18));
        return tip;
    }

    private void buildGrid() {
        grid.removeAllViews();
        String cur = currentKey();
        LinearLayout row = null;
        for (int i = 0; i < PRESETS.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.topMargin = dp(8);
                row.setLayoutParams(rp);
                grid.addView(row);
            }
            row.addView(cell(PRESETS[i], cur.equals(PRESETS[i][0])));
        }
    }

    private View cell(final Object[] preset, boolean selected) {
        int color = (int) preset[3];

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(8), dp(14), dp(8), dp(12));
        android.graphics.drawable.Drawable glass = Tools.liquidGlassCard(this, 18);
        if (selected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(dp(18));
            ring.setColor(0x00000000);
            ring.setStroke(dp(2), Tools.accentColor(this));
            box.setBackground(new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{glass, ring}));
        } else {
            box.setBackground(glass);
        }
        if (selected) Tools.setElevation(box, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        box.setLayoutParams(lp);

        // 图标 + 光晕 + 选中角标
        FrameLayout stack = new FrameLayout(this);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(64), dp(64));
        stack.setLayoutParams(sp);

        View glow = new View(this);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColors(new int[]{withAlpha(color, 96), withAlpha(color, 0)});
        gd.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        gd.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        gd.setGradientRadius(dp(32));
        glow.setBackground(gd);
        glow.setLayoutParams(new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        stack.addView(glow);

        ImageView icon = new ImageView(this);
        icon.setImageResource(getResources().getIdentifier((String) preset[2], "drawable", getPackageName()));
        icon.setLayoutParams(new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER));
        stack.addView(icon);

        if (selected) {
            TextView badge = new TextView(this);
            badge.setText("✓");
            badge.setTextSize(10);
            badge.setTextColor(Color.WHITE);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable bd = new GradientDrawable();
            bd.setShape(GradientDrawable.OVAL);
            bd.setColors(Tools.accentGradient(this));
            badge.setBackground(bd);
            badge.setLayoutParams(new FrameLayout.LayoutParams(dp(18), dp(18),
                    Gravity.TOP | Gravity.END));
            stack.addView(badge);
        }
        box.addView(stack);

        TextView name = new TextView(this);
        name.setText(I18n.t((String) preset[1]));
        name.setTextSize(13);
        name.setTextColor(selected ? Tools.accentColor(this) : Tools.textColor(this));
        if (selected) name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(6), 0, 0);
        name.setSingleLine(true);
        box.addView(name);

        TextView state = new TextView(this);
        state.setText(selected ? I18n.t("使用中") : I18n.t("点一下换上"));
        state.setTextSize(10);
        state.setTextColor(Tools.subTextColor(this));
        state.setGravity(Gravity.CENTER);
        state.setPadding(0, dp(3), 0, 0);
        box.addView(state);

        Tools.addPressAnimation(box);
        box.setOnClickListener(v -> apply((String) preset[0], (String) preset[1]));
        return box;
    }

    /** 桌面残留旧图标时的收拾入口：先重启桌面进程，华为拦了就重拉 HOME，最后才提示手动。 */
    private View refreshRow() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        box.setBackground(Tools.liquidGlassCard(this, 18));

        TextView btn = new TextView(this);
        btn.setText(I18n.t("桌面上还挂着旧图标？点这里刷新"));
        btn.setTextSize(13);
        btn.setTextColor(Tools.accentColor(this));
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(6), 0, dp(6));
        btn.setOnClickListener(v -> refreshLauncherNow());
        box.addView(btn);

        TextView hint = new TextView(this);
        hint.setText(I18n.t("切换样式后桌面上同时出现两个 IK，是桌面没删旧图标。这里会重读组件状态；")
                + I18n.t("没开无线调试/Shizuku 时只能长按旧图标拖走，或重启一次手机。"));
        hint.setTextSize(11);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setLineSpacing(dp(2), 1.0f);
        hint.setPadding(0, dp(6), 0, 0);
        box.addView(hint);
        return box;
    }

    private int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    private void apply(String key, String label) {
        // 图标隐身状态下换外观，视为主动恢复桌面图标，顺手清掉恢复通知
        if (IconHideActivity.isSelfHidden(this)) IconHideActivity.restoreSelf(this);
        final String lbl = I18n.t(label);
        Toast.makeText(this, I18n.t("正在换成「") + lbl + I18n.t("」…"), Toast.LENGTH_SHORT).show();
        // 两阶段切换：先全关、等桌面把旧图标摘掉、再开目标。
        // 旧实现是同一个批次里「关旧开新」，华为/荣耀桌面只加新图标不删旧的，
        // 结果桌面上同时挂着原版 IK 和伪装图标，也就是老用户反复遇到的「图标重复」。
        LauncherAlias.switchTo(this, key, (ok, k, detail) -> {
            if (!ok) {
                Toast.makeText(this, I18n.t("切换失败：") + detail, Toast.LENGTH_LONG).show();
                buildGrid();
                refreshCurrent();
                return;
            }
            buildGrid();
            refreshCurrent();
            Toast.makeText(this, I18n.t("已换成「") + lbl + I18n.t("」，回桌面看"), Toast.LENGTH_SHORT).show();
        });
    }

    /** 桌面上还挂着旧图标时的手动收拾入口。 */
    private void refreshLauncherNow() {
        Toast.makeText(this, I18n.t("正在刷新桌面…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int mode = LauncherAlias.refreshLauncher(this);
            runOnUiThread(() -> Toast.makeText(this, LauncherAlias.refreshHint(mode),
                    mode == 1 ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show());
        }, "skin-launcher-refresh").start();
    }

    private String currentKey() {
        try {
            String saved = getSharedPreferences(PREF, MODE_PRIVATE).getString("alias", null);
            if (saved != null) return saved;
            PackageManager pm = getPackageManager();
            String pkg = getPackageName();
            for (Object[] p : PRESETS) {
                int st = pm.getComponentEnabledSetting(new ComponentName(pkg, pkg + ".alias." + p[0]));
                if (st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return (String) p[0];
            }
        } catch (Throwable ignored) {
        }
        return "Default";
    }

    private void refreshCurrent() {
        String key = currentKey();
        Object[] cur = PRESETS[0];
        for (Object[] p : PRESETS) if (((String) p[0]).equals(key)) cur = p;
        previewIcon.removeAllViews();
        ImageView icon = new ImageView(this);
        icon.setImageResource(getResources().getIdentifier((String) cur[2], "drawable", getPackageName()));
        icon.setLayoutParams(new FrameLayout.LayoutParams(dp(64), dp(64)));
        previewIcon.addView(icon);
        previewName.setText(I18n.t((String) cur[1]));
        previewMeta.setText(I18n.t("当前使用 · 第 ") + (indexOf(key) + 1) + " / " + PRESETS.length + I18n.t(" 套"));
        if (countText != null) countText.setText(I18n.t("共 ") + PRESETS.length + I18n.t(" 套，点亮哪个就用哪个"));
    }

    private int indexOf(String key) {
        for (int i = 0; i < PRESETS.length; i++) if (((String) PRESETS[i][0]).equals(key)) return i;
        return 0;
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
