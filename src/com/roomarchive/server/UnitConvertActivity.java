package com.roomarchive.server;

import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** 单位换算：6 大类，可选源/目标单位，双向实时 */
public class UnitConvertActivity extends BaseActivity {

    private static final String[] CATS = {"长度", "重量", "温度", "面积", "存储", "速度", "时间", "压力"};
    private static final String[][] UNITS = {
            {"米 m", "千米 km", "厘米 cm", "毫米 mm", "英尺 ft", "英寸 in", "英里 mi"},
            {"千克 kg", "克 g", "吨 t", "磅 lb", "盎司 oz", "斤"},
            {"摄氏度 °C", "华氏度 °F", "开尔文 K"},
            {"平方米 m²", "平方厘米 cm²", "平方千米 km²", "平方英尺 ft²", "亩", "公顷 ha"},
            {"MB", "KB", "GB", "TB", "字节 B"},
            {"千米/时 km/h", "米/秒 m/s", "英里/时 mph", "节 kn"},
            {"秒 s", "分钟 min", "小时 h", "天 d"},
            {"千帕 kPa", "巴 bar", "标准大气压 atm", "毫米汞柱 mmHg", "psi"}
    };
    private static final double[][] FACTORS = {
            {1, 1000, 0.01, 0.001, 0.3048, 0.0254, 1609.344},
            {1, 0.001, 1000, 0.45359237, 0.028349523125, 0.5},
            {1, 1, 1},
            {1, 0.0001, 1000000, 0.09290304, 666.6667, 10000},
            {1, 1.0 / 1024, 1024, 1048576, 1.0 / 1048576},
            {1, 3.6, 1.609344, 1.852},
            {1, 60, 3600, 86400},
            {1, 100, 101.325, 0.133322368, 6.894757}
    };

    private int cat = 0;
    private EditText input;
    private Spinner from, to;
    private TextView result;
    private boolean updating = false;

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P2.attach(this, I18n.t(getApplicationContext(), "单位换算"));
        final int savedCat = clampInt(P2.get(this, I18n.t(getApplicationContext(), "单位换算"), "cat", "0"), 0, CATS.length - 1);
        final int savedFrom = clampInt(P2.get(this, I18n.t(getApplicationContext(), "单位换算"), "from", "0"), 0, 20);
        final int savedTo = clampInt(P2.get(this, I18n.t(getApplicationContext(), "单位换算"), "to", "1"), 0, 20);
        final String savedInput = P2.get(this, I18n.t(getApplicationContext(), "单位换算"), "input", "");
        ScrollView sv = new ScrollView(this);
        sv.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, I18n.t(getApplicationContext(), "单位换算")));

        Spinner catSp = new Spinner(this);
        catSp.setAdapter(adapter(enArr(CATS)));
        catSp.setBackgroundColor(Tools.cardColor(this));
        root.addView(catSp, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        root.addView(label(I18n.t(getApplicationContext(), "数值")));
        input = new EditText(this);
        input.setHint(I18n.t(getApplicationContext(), "输入要换算的数值"));
        input.setSingleLine(true);
        input.setTextSize(18);
        input.setTextColor(Tools.textColor(this));
        input.setHintTextColor(Tools.subTextColor(this));
        input.setBackgroundColor(Tools.cardColor(this));
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        root.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        from = new Spinner(this);
        to = new Spinner(this);
        from.setBackgroundColor(Tools.cardColor(this));
        to.setBackgroundColor(Tools.cardColor(this));
        row.addView(from, new LinearLayout.LayoutParams(0, dp(46), 1f));

        Button swap = new Button(this);
        swap.setText("⇄");
        swap.setTextSize(18);
        swap.setAllCaps(false);
        swap.setTextColor(Color.WHITE);
        swap.setBackground(Tools.pillButton(this, 48, true));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(56), dp(48));
        slp.leftMargin = dp(8);
        slp.rightMargin = dp(8);
        row.addView(swap, slp);
        row.addView(to, new LinearLayout.LayoutParams(0, dp(46), 1f));
        root.addView(row);

        root.addView(label(I18n.t(getApplicationContext(), "结果")));
        result = new TextView(this);
        result.setText("—");
        result.setTextSize(22);
        result.setTextColor(Tools.accentColor(this));
        result.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        result.setPadding(dp(16), dp(16), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Tools.cardColor(this));
        bg.setCornerRadius(dp(14));
        result.setBackground(bg);
        root.addView(result);
        result.setOnLongClickListener(v -> {
            P2.copy(this, I18n.t(getApplicationContext(), "换算结果"), result.getText().toString());
            return true;
        });

        Button share = new Button(this);
        share.setText(I18n.t(getApplicationContext(), "分享换算结果"));
        share.setAllCaps(false);
        share.setTextColor(Tools.textColor(this));
        share.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(-1, dp(48));
        shp.topMargin = dp(8);
        root.addView(share, shp);
        share.setOnClickListener(v -> {
            if ("—".contentEquals(result.getText())) {
                P2.toast(this, I18n.t(getApplicationContext(), "先输入数值"));
                return;
            }
            P2.shareText(this, I18n.t(getApplicationContext(), "单位换算"), input.getText() + " "
                    + (from.getSelectedItem() == null ? "" : from.getSelectedItem())
                    + " = " + result.getText());
        });

        catSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                cat = pos;
                bindUnits();
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        swap.setOnClickListener(v -> {
            int a = from.getSelectedItemPosition();
            int b = to.getSelectedItemPosition();
            from.setSelection(b);
            to.setSelection(a);
            calc();
        });

        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { calc(); }
        });
        from.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { calc(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        to.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { calc(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        bindUnits();
        cat = savedCat;
        catSp.setSelection(savedCat);
        if (savedFrom < UNITS[cat].length) from.setSelection(savedFrom);
        if (savedTo < UNITS[cat].length) to.setSelection(savedTo);
        if (!savedInput.isEmpty()) {
            input.setText(savedInput);
            input.setSelection(input.getText().length());
        }
        setContentView(sv);
    }

    private void bindUnits() {
        updating = true;
        from.setAdapter(adapter(enArr(UNITS[cat])));
        to.setAdapter(adapter(enArr(UNITS[cat])));
        if (UNITS[cat].length > 1) to.setSelection(1);
        updating = false;
        calc();
    }

    private void calc() {
        if (updating) return;
        String text = input.getText().toString().trim();
        P2.put(this, I18n.t(getApplicationContext(), "单位换算"), "cat", String.valueOf(cat));
        P2.put(this, I18n.t(getApplicationContext(), "单位换算"), "from", String.valueOf(Math.max(0, from.getSelectedItemPosition())));
        P2.put(this, I18n.t(getApplicationContext(), "单位换算"), "to", String.valueOf(Math.max(0, to.getSelectedItemPosition())));
        P2.put(this, I18n.t(getApplicationContext(), "单位换算"), "input", text);
        if (TextUtils.isEmpty(text)) { result.setText("—"); return; }
        double v;
        try { v = Double.parseDouble(text); }
        catch (Exception e) { result.setText(I18n.t(getApplicationContext(), "请输入数字")); return; }
        int a = from.getSelectedItemPosition();
        int b = to.getSelectedItemPosition();
        if (a < 0 || b < 0) return;
        double out;
        if (cat == 2) out = convertTemp(v, a, b);
        else out = v * FACTORS[cat][a] / FACTORS[cat][b];
        String s = format(out);
        String lbl = I18n.t(this, UNITS[cat][b]);
        result.setText(s + " " + lbl.split(" ")[0]);
    }

    private double convertTemp(double v, int a, int b) {
        double c;
        if (a == 0) c = v;
        else if (a == 1) c = (v - 32) * 5 / 9;
        else c = v - 273.15;
        if (b == 0) return c;
        if (b == 1) return c * 9 / 5 + 32;
        return c + 273.15;
    }

    private String format(double v) {
        if (Math.abs(v) >= 1e9 || (Math.abs(v) < 1e-6 && v != 0)) {
            return String.format(Locale.US, "%.4e", v);
        }
        return String.format(Locale.US, "%.6f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private String[] enArr(String[] a) {
        String[] o = new String[a.length];
        for (int i = 0; i < a.length; i++) o[i] = I18n.t(this, a[i]);
        return o;
    }

    private ArrayAdapter<String> adapter(String[] items) {
        return new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Tools.textColor(UnitConvertActivity.this));
                tv.setTextSize(15);
                tv.setPadding(dp(10), 0, dp(6), 0);
                return tv;
            }
            @Override
            public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(0xFF111827);
                tv.setPadding(dp(12), dp(10), dp(12), dp(10));
                return tv;
            }
        };
    }

    private TextView label(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(12);
        tv.setTextColor(Tools.subTextColor(this));
        tv.setPadding(0, dp(16), 0, dp(6));
        return tv;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private int clampInt(String s, int min, int max) {
        try {
            int v = Integer.parseInt(s);
            return Math.max(min, Math.min(max, v));
        } catch (Throwable t) {
            return min;
        }
    }
}
