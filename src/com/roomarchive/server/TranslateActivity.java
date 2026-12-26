package com.roomarchive.server;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** 翻译：多语言、多源自动切换、长文分段 */
public class TranslateActivity extends BaseActivity {

    private static final String[][] LANGS = {
            {I18n.t("中文 → 英文"), "zh-CN", "en"},
            {I18n.t("英文 → 中文"), "en", "zh-CN"},
            {I18n.t("中文 → 日文"), "zh-CN", "ja"},
            {I18n.t("中文 → 韩文"), "zh-CN", "ko"},
            {I18n.t("中文 → 法文"), "zh-CN", "fr"},
            {I18n.t("中文 → 德文"), "zh-CN", "de"},
            {I18n.t("自动 → 中文"), "auto", "zh-CN"}
    };

    private EditText input;
    private TextView output;
    private Spinner lang;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t("翻译")));

        lang = new Spinner(this);
        ArrayAdapter<String> la = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Tools.textColor(TranslateActivity.this));
                tv.setTextSize(14);
                return tv;
            }
            @Override
            public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(0xFF111827);
                return tv;
            }
        };
        for (String[] l : LANGS) la.add(l[0]);
        lang.setAdapter(la);
        lang.setBackgroundColor(Tools.cardColor(this));
        root.addView(lang, new LinearLayout.LayoutParams(-1, dp(46)));
        root.addView(spacer(10));

        input = new EditText(this);
        input.setHint(I18n.t("输入要翻译的文本…"));
        input.setMinLines(3);
        input.setTextSize(15);
        input.setTextColor(Tools.textColor(this));
        input.setHintTextColor(Tools.subTextColor(this));
        input.setBackgroundColor(Tools.cardColor(this));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(input, new LinearLayout.LayoutParams(-1, dp(110)));
        root.addView(spacer(10));

        Button go = new Button(this);
        go.setText(I18n.t("翻译"));
        go.setAllCaps(false);
        go.setTextColor(Color.WHITE);
        go.setBackground(Tools.pillButton(this, 46, true));
        go.setOnClickListener(v -> {
            int p = lang.getSelectedItemPosition();
            if (p < 0) p = 0;
            doTranslate(LANGS[p][1], LANGS[p][2]);
        });
        root.addView(go, new LinearLayout.LayoutParams(-1, dp(46)));
        root.addView(spacer(14));

        output = new TextView(this);
        output.setText(I18n.t("结果会显示在这里，长按可复制"));
        output.setTextSize(15);
        output.setTextColor(Tools.textColor(this));
        output.setLineSpacing(dp(3), 1f);
        output.setPadding(dp(14), dp(14), dp(14), dp(14));
        android.graphics.drawable.GradientDrawable obg = new android.graphics.drawable.GradientDrawable();
        obg.setColor(Tools.cardColor(this));
        obg.setCornerRadius(dp(12));
        output.setBackground(obg);
        output.setOnLongClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("translate", output.getText()));
            Toast.makeText(this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
            return true;
        });
        root.addView(output);

        setContentView(sv);
    }

    private final java.util.HashMap<String, String> cache = new java.util.HashMap<>();

    private void doTranslate(String from, String to) {
        String text = input.getText().toString().trim();
        if (TextUtils.isEmpty(text)) {
            Toast.makeText(this, I18n.t("输入文本"), Toast.LENGTH_SHORT).show();
            return;
        }
        output.setText(I18n.t("翻译中…"));
        new Thread(() -> {
            String result;
            if (text.length() > 450) {
                StringBuilder all = new StringBuilder();
                for (int i = 0; i < text.length(); i += 450) {
                    String part = text.substring(i, Math.min(text.length(), i + 450));
                    String r = translateOnce(part, from, to);
                    if (r == null) { all = null; break; }
                    all.append(r);
                    update(I18n.t("翻译中… ") + Math.min(100, (i + 450) * 100 / text.length()) + "%");
                }
                result = all == null ? null : all.toString();
            } else {
                result = translateOnce(text, from, to);
            }
            final String r = result == null
                    ? I18n.t("翻译服务暂不可用。\n\n已尝试：MyMemory / Google / Lingva。\n请检查网络后重试，或换短一点的句子。")
                    : result;
            h.post(() -> output.setText(r));
        }).start();
    }

    private void update(String s) {
        h.post(() -> output.setText(s));
    }

    private String translateOnce(String text, String from, String to) {
        String cacheKey = from + "|" + to + "|" + text;
        String cached = cache.get(cacheKey);
        if (cached != null) return cached;

        // 1) MyMemory：国内直连最稳，优先走它
        try {
            String api = "https://api.mymemory.translated.net/get?q="
                    + URLEncoder.encode(text, "UTF-8")
                    + "&langpair=" + from + "|" + to;
            JSONObject jo = new JSONObject(get(api));
            String t = jo.getJSONObject("responseData").optString("translatedText", "");
            if (!t.isEmpty() && !t.contains("QUERY LENGTH LIMIT")
                    && !t.contains("INVALID LANGUAGE PAIR")) {
                cache.put(cacheKey, t);
                return t;
            }
        } catch (Exception ignored) {
        }
        // 2) Google
        try {
            String api = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="
                    + from + "&tl=" + to + "&dt=t&q=" + URLEncoder.encode(text, "UTF-8");
            String body = get(api);
            if (body != null && body.startsWith("[[")) {
                JSONArray arr = new JSONArray(body).getJSONArray(0);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    sb.append(arr.getJSONArray(i).optString(0, ""));
                }
                if (sb.length() > 0) {
                    cache.put(cacheKey, sb.toString());
                    return sb.toString();
                }
            }
        } catch (Exception ignored) {
        }
        // 3) Lingva
        try {
            String api = "https://lingva.ml/api/v1/" + from + "/" + to + "/"
                    + URLEncoder.encode(text, "UTF-8");
            JSONObject jo = new JSONObject(get(api));
            String t = jo.optString("translation", "");
            if (!t.isEmpty()) {
                cache.put(cacheKey, t);
                return t;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String get(String api) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
            c.setConnectTimeout(4500);
            c.setReadTimeout(5000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (c.getResponseCode() != 200) {
                c.disconnect();
                return null;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            c.disconnect();
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
