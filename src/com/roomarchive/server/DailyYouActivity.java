package com.roomarchive.server;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 每日一签：每天一句原创寄语 + 心情记录（本地保存）。
 */
public class DailyYouActivity extends BaseActivity {

    private static final String[] QUOTES = {
            I18n.t("今天也是元气满满的一天！"),
            I18n.t("慢慢来，比较快。"),
            I18n.t("你比你想象中更坚强。"),
            I18n.t("每一个今天，都是新的开始。"),
            I18n.t("保持热爱，奔赴山海。"),
            I18n.t("生活明朗，万物可爱。"),
            I18n.t("所有的美好都值得等待。"),
            I18n.t("今天的你，辛苦了。"),
            I18n.t("别灰心，好事正酿。"),
            I18n.t("把日子过成诗。"),
            I18n.t("你想要的，都在路上。"),
            I18n.t("平凡日子里也有小确幸。"),
            I18n.t("向前走，别回头。"),
            I18n.t("世界那么大，先照顾好自己。"),
            I18n.t("好运藏在努力里。"),
            I18n.t("做自己的光。"),
            I18n.t("温柔且坚定。"),
            I18n.t("今天也要好好吃饭。"),
            I18n.t("保持好奇心，世界就有趣。"),
            I18n.t("给自己一点掌声。"),
            I18n.t("万事胜意，未来可期。"),
            I18n.t("内心丰盈者，独行也如众。"),
            I18n.t("按自己的节奏生长。"),
            I18n.t("每一次坚持都算数。"),
            I18n.t("心之所向，素履以往。"),
            I18n.t("今天值得被记录。"),
            I18n.t("小小的进步也是进步。"),
            I18n.t("会好的，会更好的。"),
            I18n.t("别忘了夸夸自己。"),
            I18n.t("认真生活，就能找到生活藏起来的糖果。"),
    };

    private TextView quoteView, dateView, historyBox, streakView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P2.attach(this, I18n.t(getApplicationContext(), "每日一签"));
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(18));
        scroll.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t(getApplicationContext(), "每日一签"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        root.addView(spacer(10));

        dateView = new TextView(this);
        dateView.setTextSize(14);
        dateView.setTextColor(Tools.subTextColor(this));
        dateView.setGravity(Gravity.CENTER);
        root.addView(dateView);

        streakView = new TextView(this);
        streakView.setTextSize(13);
        streakView.setTextColor(Tools.accentColor(this));
        streakView.setGravity(Gravity.CENTER);
        streakView.setPadding(0, dp(6), 0, 0);
        root.addView(streakView);

        root.addView(spacer(10));

        quoteView = new TextView(this);
        quoteView.setTextSize(18);
        quoteView.setTextColor(Tools.textColor(this));
        quoteView.setGravity(Gravity.CENTER);
        quoteView.setLineSpacing(dp(6), 1.0f);
        quoteView.setPadding(dp(18), dp(22), dp(18), dp(22));
        android.graphics.drawable.Drawable qb = Tools.liquidGlassCard(this, 16);
        quoteView.setBackground(qb);
        root.addView(quoteView);

        root.addView(spacer(12));

        final EditText mood = new EditText(this);
        mood.setHint(I18n.t(getApplicationContext(), "写下今天的心情（本地保存）…"));
        mood.setTextSize(14);
        mood.setTextColor(Tools.textColor(this));
        android.graphics.drawable.Drawable inBg = Tools.liquidGlassCard(this, 12);
        mood.setBackground(inBg);
        mood.setPadding(dp(12), dp(10), dp(12), dp(10));
        mood.setMinLines(3);
        root.addView(mood);
        mood.setText(P2.get(this, I18n.t(getApplicationContext(), "每日一签"), "draft." + todayKey(), ""));
        mood.setSelection(mood.getText().length());
        mood.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                P2.put(DailyYouActivity.this, I18n.t(getApplicationContext(), "每日一签"), "draft." + todayKey(), e.toString());
            }
        });

        root.addView(spacer(8));

        Button save = new Button(this);
        save.setText(I18n.t(getApplicationContext(), "保存今天的心情"));
        save.setAllCaps(false);
        save.setTextColor(Color.WHITE);
        save.setBackground(Tools.pillButton(this, 48, true));
        root.addView(save);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String txt = mood.getText().toString().trim();
                if (txt.isEmpty()) {
                    Toast.makeText(DailyYouActivity.this, I18n.t(getApplicationContext(), "先写点什么吧"), Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    File dir = new File(FileStore.outDir(DailyYouActivity.this), I18n.t(getApplicationContext(), "每日一签"));
                    dir.mkdirs();
                    String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
                    File f = new File(dir, today + ".txt");
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                    fos.write(txt.getBytes("UTF-8"));
                    fos.close();
                    Toast.makeText(DailyYouActivity.this,
                            I18n.t(getApplicationContext(), "已保存：") + f.getAbsolutePath(), Toast.LENGTH_LONG).show();
                    refreshHistory();
                    updateStreak();
                } catch (Exception e) {
                    Toast.makeText(DailyYouActivity.this, I18n.t(getApplicationContext(), "保存失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });

        Button share = new Button(this);
        share.setText(I18n.t(getApplicationContext(), "分享今日一签"));
        share.setAllCaps(false);
        share.setTextColor(Color.WHITE);
        share.setBackground(Tools.pillButton(this, 48, true));
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        shp.topMargin = dp(8);
        root.addView(share, shp);
        share.setOnClickListener(v -> {
            String text = dateView.getText() + "\n" + quoteView.getText()
                    + (mood.getText().toString().trim().isEmpty() ? ""
                    : "\n\n" + mood.getText().toString().trim());
            P2.shareText(this, I18n.t(getApplicationContext(), "每日一签"), text);
        });

        root.addView(spacer(14));

        historyBox = new TextView(this);
        historyBox.setTextSize(12);
        historyBox.setTextColor(Tools.subTextColor(this));
        historyBox.setLineSpacing(dp(3), 1.0f);
        historyBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        android.graphics.drawable.Drawable hb = Tools.liquidGlassCard(this, 12);
        historyBox.setBackground(hb);
        root.addView(historyBox);
        refreshHistory();
        updateStreak();

        Calendar c = Calendar.getInstance();
        boolean en = I18n.isEn(this);
        String today = en
                ? (c.get(Calendar.MONTH) + 1) + "/" + c.get(Calendar.DAY_OF_MONTH) + "/"
                        + new SimpleDateFormat("yyyy", Locale.CHINA).format(new Date())
                : (c.get(Calendar.MONTH) + 1) + I18n.t("月") + c.get(Calendar.DAY_OF_MONTH) + I18n.t("日 ")
                        + new SimpleDateFormat("yyyy", Locale.CHINA).format(new Date());
        dateView.setText(en ? today : "「" + today + "」");
        int dayOfYear = c.get(Calendar.DAY_OF_YEAR);
        String quote = QUOTES[dayOfYear % QUOTES.length];
        quoteView.setText(en ? "“" + I18n.t(this, quote) + "”" : "「" + quote + "」");

        root.setBackground(Tools.bgWithGlow(this));
        setContentView(scroll);
    }

    private void updateStreak() {
        try {
            File dir = new File(FileStore.outDir(this), I18n.t(getApplicationContext(), "每日一签"));
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
            Calendar c = Calendar.getInstance();
            int streak = 0;
            // 今天没写也算昨天起的连续天数，只要不断档
            for (int i = 0; i < 3650; i++) {
                String key = f.format(c.getTime());
                if (new File(dir, key + ".txt").exists()) {
                    streak++;
                } else if (i > 0) {
                    break;
                }
                c.add(Calendar.DAY_OF_YEAR, -1);
            }
            streakView.setText(streak > 0 ? I18n.t(getApplicationContext(), "已连续记录 ") + streak + I18n.t(getApplicationContext(), " 天") : I18n.t(getApplicationContext(), "今天还没记录，写下第一句吧"));
        } catch (Exception e) {
            streakView.setText("");
        }
    }

    private void refreshHistory() {
        try {
            File dir = new File(FileStore.outDir(this), I18n.t(getApplicationContext(), "每日一签"));
            File[] fs = dir.listFiles();
            if (fs == null || fs.length == 0) {
                historyBox.setText(I18n.t(getApplicationContext(), "暂无心情记录"));
                return;
            }
            StringBuilder sb = new StringBuilder(I18n.t(getApplicationContext(), "历史心情记录：\n"));
            java.util.Arrays.sort(fs, new java.util.Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return b.getName().compareTo(a.getName());
                }
            });
            for (File f : fs) {
                if (f.getName().endsWith(".txt")) {
                    java.io.FileInputStream fis = new java.io.FileInputStream(f);
                    byte[] bts = new byte[(int) f.length()];
                    fis.read(bts);
                    fis.close();
                    String content = new String(bts, "UTF-8");
                    sb.append("· ").append(f.getName().replace(".txt", "")).append("：")
                            .append(content.length() > 30 ? content.substring(0, 30) + "…" : content).append("\n");
                }
            }
            historyBox.setText(sb.toString());
        } catch (Exception e) {
            historyBox.setText(I18n.t(getApplicationContext(), "暂无心情记录"));
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
