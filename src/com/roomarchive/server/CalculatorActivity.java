package com.roomarchive.server;
import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import android.graphics.Color;

public class CalculatorActivity extends BaseActivity {
    String expr = "";
    TextView display;
    boolean justEvaluated = false;
    TextView history;
    final java.util.ArrayList<String> hist = new java.util.ArrayList<>();
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P2.attach(this, "计算器");
        String savedHist = P2.get(this, "计算器", "hist", "");
        if (!savedHist.isEmpty()) {
            for (String line : savedHist.split("\u0001")) {
                if (!line.isEmpty() && hist.size() < 6) hist.add(line);
            }
        }
        expr = P2.get(this, "计算器", "expr", "");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(16));
        root.addView(Tools.pageTitle(this, "计算器"));
        history = new TextView(this);
        history.setTextSize(12);
        history.setTextColor(Tools.subTextColor(this));
        history.setGravity(Gravity.END);
        history.setMaxLines(3);
        history.setPadding(0, dp(6), 0, 0);
        history.setText(String.join("\n", hist));
        history.setOnLongClickListener(v -> {
            P2.copy(this, I18n.t("计算器历史"), history.getText().toString());
            return true;
        });
        root.addView(history);
        display = new TextView(this);
        display.setTextSize(32);
        display.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        display.setTextColor(Tools.textColor(this));
        display.setPadding(0, dp(20), 0, dp(20));
        display.setText(expr.isEmpty() ? "0" : expr);
        display.setContentDescription("当前算式 " + display.getText());
        root.addView(display);
        String[][] btns = {
            {"7","8","9","/"},
            {"4","5","6","*"},
            {"1","2","3","-"},
            {"0",".","=","+"},
            {"C","(","%","^","⌫"}
        };
        for (String[] row : btns) {
            LinearLayout lr = new LinearLayout(this);
            lr.setOrientation(LinearLayout.HORIZONTAL);
            lr.setWeightSum(row.length);
            for (String b : row) {
                Button btn = new Button(this);
                btn.setText(b);
                btn.setTextSize(18);
                btn.setAllCaps(false);
                boolean op = "+-*/^%=".contains(b);
                int height = dp(56);
                btn.setBackground(Tools.pillButton(this, 56, op));
                btn.setTextColor(op ? Color.WHITE : Tools.textColor(this));
                btn.setOnClickListener(v -> onBtn(b));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, height, 1f);
                p.setMargins(dp(3), dp(4), dp(3), dp(4));
                lr.addView(btn, p);
            }
            root.addView(lr);
        }
        Button share = new Button(this);
        share.setText("分享当前计算");
        share.setAllCaps(false);
        share.setTextColor(Tools.textColor(this));
        share.setBackground(Tools.pillButton(this, 48, false));
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(-1, dp(48));
        shp.topMargin = dp(8);
        root.addView(share, shp);
        share.setOnClickListener(v -> {
            String text = display.getText().toString();
            if (!hist.isEmpty()) text = hist.get(0) + I18n.t("\n\n当前：") + text;
            P2.shareText(this, "计算器", text);
        });
        setContentView(root);
    }
    void onBtn(String b) {
        if (b.equals("C")) {
            expr = ""; justEvaluated = false; display.setText("0");
            saveState();
            return;
        }
        if (b.equals("⌫")) {
            if (!expr.isEmpty()) expr = expr.substring(0, expr.length() - 1);
            justEvaluated = false;
            display.setText(expr.isEmpty() ? "0" : expr);
            saveState();
            return;
        }
        if (b.equals("=")) {
            if (expr.trim().isEmpty()) return;
            try {
                String before = expr;
                double v = eval(expr);
                if (Double.isNaN(v) || Double.isInfinite(v)) throw new RuntimeException();
                expr = fmt(v);
                display.setText(expr);
                hist.add(0, before + " = " + expr);
                while (hist.size() > 6) hist.remove(hist.size() - 1);
                history.setText(String.join("\n", hist));
                justEvaluated = true;
                saveState();
            } catch (Exception e) {
                display.setText("错误");
                justEvaluated = false;
                P2.toast(this, I18n.t("算式不完整或除零，检查括号和运算符"));
            }
            return;
        }
        boolean startsValue = b.matches("[0-9.]") || b.equals("(");
        if (justEvaluated && startsValue) expr = "";
        if (b.equals("(") && !expr.isEmpty()
                && (Character.isDigit(expr.charAt(expr.length() - 1)) || expr.endsWith(")"))) {
            expr += "*";
        }
        if (!b.equals(".") && expr.endsWith(".") && b.matches("[+\\-*/%^)]")) {
            expr += "0";
        }
        expr += b;
        justEvaluated = false;
        display.setText(expr);
        saveState();
    }

    String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < 1e15) {
            return String.valueOf((long) Math.rint(v));
        }
        String s = String.format(java.util.Locale.US, "%.10f", v);
        s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    private void saveState() {
        P2.put(this, "计算器", "expr", expr);
        P2.put(this, "计算器", "hist", String.join("\u0001", hist));
    }

    @Override
    protected void onPause() {
        saveState();
        super.onPause();
    }

    /** 自写表达式解析：Android 没有可用的 ScriptEngine，避免老版本按 0 返回。 */
    double eval(String src) throws Exception {
        Parser p = new Parser(src);
        double v = p.parse();
        if (p.pos != src.length()) throw new RuntimeException("多余字符");
        return v;
    }

    static class Parser {
        final String s;
        int pos;
        Parser(String s) { this.s = s; }
        double parse() { double v = expr(); skip(); return v; }
        double expr() {
            double v = term();
            while (true) {
                skip();
                if (eat('+')) v += term();
                else if (eat('-')) v -= term();
                else return v;
            }
        }
        double term() {
            double v = power();
            while (true) {
                skip();
                if (eat('*')) v *= power();
                else if (eat('/')) {
                    double d = power();
                    if (Math.abs(d) < 1e-15) throw new RuntimeException("除零");
                    v /= d;
                } else if (eat('%')) {
                    double d = power();
                    if (Math.abs(d) < 1e-15) throw new RuntimeException("除零");
                    v %= d;
                } else return v;
            }
        }
        double power() {
            double v = unary();
            skip();
            if (eat('^')) return Math.pow(v, power());
            return v;
        }
        double unary() {
            skip();
            if (eat('-')) return -unary();
            if (eat('+')) return unary();
            return atom();
        }
        double atom() {
            skip();
            if (eat('(')) {
                double v = expr();
                skip();
                if (!eat(')')) throw new RuntimeException("缺右括号");
                return v;
            }
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '.') pos++;
                else break;
            }
            if (start == pos) throw new RuntimeException("缺数字");
            return Double.parseDouble(s.substring(start, pos));
        }
        void skip() { while (pos < s.length() && s.charAt(pos) == ' ') pos++; }
        boolean eat(char c) {
            skip();
            if (pos < s.length() && s.charAt(pos) == c) { pos++; return true; }
            return false;
        }
    }
    int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
}
