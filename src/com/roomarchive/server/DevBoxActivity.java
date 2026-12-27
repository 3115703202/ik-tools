package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 5.6.53：开发工具箱。
 * 12 个小工具挤一页：Base64 / URL / Hex / 哈希 / JSON / 时间戳 / 进制 / 命名风格 / 正则 / 统计 / 行处理 / 转义。
 * 全部本地计算，不联网、不落盘、不留历史。
 */
public class DevBoxActivity extends BaseActivity {

    private static final String[] IDS = {
            "b64", "url", "hex", "hash", "json", "ts",
            "radix", "case", "re", "stat", "line", "esc"
    };

    private LinearLayout tabBar;
    private LinearLayout btnBar;
    private TextView hint;
    private EditText input;
    private TextView output;
    private TextView status;
    private int cur = 0;
    /** 部分工具需要额外参数（进制、大小写方向等），一格够用 */
    private LinearLayout paramRow;
    private EditText paramEdit;
    private TextView paramLabel;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(buildUi());
        select(0);
    }

    private String t(String zh) { return I18n.tr(this, zh); }
    private String tf(String tpl, Object... args) { return I18n.tf(this, tpl, args); }
    private int dp(float v) { return Tools.dp(this, v); }

    // ---------------------------------------------------------------- 界面

    private View buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));
        sv.addView(root);

        root.addView(Tools.pageTitle(this, t("开发工具箱")));
        TextView sub = new TextView(this);
        sub.setText(t("12 个本地小工具：编解码 / 哈希 / JSON / 时间戳 / 正则 / 统计。不联网、不存历史。"));
        sub.setTextSize(12.5f);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(6), 0, dp(10));
        root.addView(sub);

        // 工具胶囊
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(tabBar);
        root.addView(hs);

        hint = new TextView(this);
        hint.setTextSize(12f);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setPadding(dp(2), dp(10), dp(2), dp(6));
        root.addView(hint);

        // 输入
        input = new EditText(this);
        input.setHint(t("把文本贴进来"));
        input.setHintTextColor(0xFF6B7688);
        input.setTextSize(13f);
        input.setTextColor(Tools.textColor(this));
        input.setTypeface(Typeface.MONOSPACE);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(4);
        input.setMaxLines(9);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setBackground(Tools.liquidGlassCard(this, 16));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (status != null) status.setText("");
            }
        });

        // 参数行（部分工具用）
        paramRow = new LinearLayout(this);
        paramRow.setOrientation(LinearLayout.HORIZONTAL);
        paramRow.setGravity(Gravity.CENTER_VERTICAL);
        paramRow.setPadding(0, dp(8), 0, 0);
        paramRow.setVisibility(View.GONE);
        paramLabel = new TextView(this);
        paramLabel.setTextSize(12f);
        paramLabel.setTextColor(Tools.subTextColor(this));
        paramLabel.setPadding(0, 0, dp(8), 0);
        paramRow.addView(paramLabel);
        paramEdit = new EditText(this);
        paramEdit.setTextSize(13f);
        paramEdit.setTextColor(Tools.textColor(this));
        paramEdit.setTypeface(Typeface.MONOSPACE);
        paramEdit.setSingleLine(true);
        paramEdit.setBackground(Tools.liquidGlassCard(this, 12));
        paramEdit.setPadding(dp(10), dp(6), dp(10), dp(6));
        paramRow.addView(paramEdit, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(paramRow);

        // 操作按钮
        btnBar = new LinearLayout(this);
        btnBar.setOrientation(LinearLayout.HORIZONTAL);
        btnBar.setPadding(0, dp(10), 0, 0);
        root.addView(btnBar);

        // 输出
        output = new TextView(this);
        output.setTextSize(13f);
        output.setTextColor(Tools.textColor(this));
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setBackground(Tools.liquidGlassCard(this, 16));
        output.setPadding(dp(12), dp(10), dp(12), dp(10));
        output.setMinHeight(dp(90));
        output.setText(t("结果会显示在这里"));
        root.addView(output, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextSize(11.5f);
        status.setTextColor(0xFF7E889B);
        status.setPadding(dp(2), dp(8), dp(2), 0);
        root.addView(status);

        // 底部动作
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setPadding(0, dp(12), 0, 0);
        TextView copy = UiKit.button(this, t("复制结果"), true, this::copyOut);
        TextView toIn = UiKit.button(this, t("结果当输入"), false, this::outToInput);
        TextView clear = UiKit.button(this, t("清空"), false, () -> {
            input.setText("");
            output.setText("");
            status.setText("");
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(8);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp2.rightMargin = dp(8);
        foot.addView(copy, lp1);
        foot.addView(toIn, lp2);
        foot.addView(clear, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(foot);

        TextView note = new TextView(this);
        note.setText(t("提示：点「结果当输入」可以直接把输出接着处理，比如 Base64 解码后再格式化 JSON。"));
        note.setTextSize(11.5f);
        note.setTextColor(0xFF6B7688);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, dp(12), 0, 0);
        root.addView(note);
        return sv;
    }

    private void buildTabs() {
        tabBar.removeAllViews();
        for (int i = 0; i < IDS.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(nameOf(IDS[i]));
            chip.setTextSize(12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(13), dp(7), dp(13), dp(7));
            boolean on = idx == cur;
            chip.setTextColor(on ? 0xFF0A1020 : Tools.textColor(this));
            chip.setBackground(on ? Tools.pillButton(this, 20, true)
                    : Tools.liquidGlassCard(this, 20));
            chip.setOnClickListener(v -> select(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            tabBar.addView(chip, lp);
        }
    }

    private String nameOf(String id) {
        switch (id) {
            case "b64": return t("Base64");
            case "url": return t("URL 编码");
            case "hex": return t("十六进制");
            case "hash": return t("哈希");
            case "json": return t("JSON");
            case "ts": return t("时间戳");
            case "radix": return t("进制");
            case "case": return t("命名风格");
            case "re": return t("正则测试");
            case "stat": return t("文本统计");
            case "line": return t("行处理");
            case "esc": return t("转义");
            default: return id;
        }
    }

    private void select(int idx) {
        cur = idx;
        buildTabs();
        String id = IDS[idx];
        buildButtons(id);
        buildParam(id);
        hint.setText(hintOf(id));
        output.setText("");
        status.setText("");
    }

    private String hintOf(String id) {
        switch (id) {
            case "b64": return t("输入文本 → 编码；输入 Base64 → 解码。自动识别换行与 -_ 变体。");
            case "url": return t("整段编码会转成 %XX；解码支持 %XX 与 + 号。");
            case "hex": return t("文本 ↔ 十六进制字节。解码时允许空格、0x 前缀与大写。");
            case "hash": return t("对 UTF-8 文本算摘要，输出小写十六进制。");
            case "json": return t("格式化按 2 空格缩进；校验只报位置与原因，不改内容。");
            case "ts": return t("10 位按秒、13 位按毫秒；也能把 yyyy-MM-dd HH:mm:ss 转回时间戳。");
            case "radix": return t("支持 2 / 8 / 10 / 16 进制互转，大数也不溢出。");
            case "case": return t("把一段文字在 camelCase / PascalCase / snake_case / kebab-case / CONST 之间互转。");
            case "re": return t("输入文本，参数框填正则；输出匹配数、前 20 个匹配与分组。");
            case "stat": return t("字符、字节、行、词、中文、数字、空白各多少。");
            case "line": return t("整行去重、排序、去空行、反转顺序、去首尾空格。");
            case "esc": return t("把换行、制表、引号转成可见转义；也能把 \\n \\t \\uXXXX 还原。");
            default: return "";
        }
    }

    private void buildParam(String id) {
        paramRow.setVisibility(View.GONE);
        paramEdit.setText("");
        switch (id) {
            case "radix":
                paramRow.setVisibility(View.VISIBLE);
                paramLabel.setText(t("源进制"));
                paramEdit.setHint("10");
                paramEdit.setText("10");
                break;
            case "re":
                paramRow.setVisibility(View.VISIBLE);
                paramLabel.setText(t("正则"));
                paramEdit.setHint("\\d+");
                break;
            case "ts":
                paramRow.setVisibility(View.VISIBLE);
                paramLabel.setText(t("格式"));
                paramEdit.setHint("yyyy-MM-dd HH:mm:ss");
                paramEdit.setText("yyyy-MM-dd HH:mm:ss");
                break;
            default:
                break;
        }
    }

    private void buildButtons(String id) {
        btnBar.removeAllViews();
        btnBar.setOrientation(LinearLayout.HORIZONTAL);
        switch (id) {
            case "b64":
                addBtn(t("编码"), () -> run(() -> b64(true)));
                addBtn(t("解码"), () -> run(() -> b64(false)));
                break;
            case "url":
                addBtn(t("编码"), () -> run(() -> url(true)));
                addBtn(t("解码"), () -> run(() -> url(false)));
                break;
            case "hex":
                addBtn(t("文本→HEX"), () -> run(this::hexEnc));
                addBtn(t("HEX→文本"), () -> run(this::hexDec));
                break;
            case "hash":
                addBtn("MD5", () -> run(() -> hash("MD5")));
                addBtn("SHA-1", () -> run(() -> hash("SHA-1")));
                addBtn("SHA-256", () -> run(() -> hash("SHA-256")));
                break;
            case "json":
                addBtn(t("格式化"), () -> run(() -> json(true)));
                addBtn(t("压缩"), () -> run(() -> json(false)));
                addBtn(t("校验"), () -> run(this::jsonCheck));
                break;
            case "ts":
                addBtn(t("现在"), () -> run(this::tsNow));
                addBtn(t("→ 日期"), () -> run(this::tsToDate));
                addBtn(t("→ 时间戳"), () -> run(this::dateToTs));
                break;
            case "radix":
                addBtn(t("转 2"), () -> run(() -> radix(2)));
                addBtn(t("转 8"), () -> run(() -> radix(8)));
                addBtn(t("转 10"), () -> run(() -> radix(10)));
                addBtn(t("转 16"), () -> run(() -> radix(16)));
                break;
            case "case":
                addBtn("camel", () -> run(() -> conv("camel")));
                addBtn("Pascal", () -> run(() -> conv("pascal")));
                addBtn("snake", () -> run(() -> conv("snake")));
                addBtn("kebab", () -> run(() -> conv("kebab")));
                addBtn("CONST", () -> run(() -> conv("const")));
                break;
            case "re":
                addBtn(t("测试"), () -> run(this::regex));
                break;
            case "stat":
                addBtn(t("统计"), () -> run(this::stat));
                break;
            case "line":
                addBtn(t("去空行"), () -> run(() -> lineOp("blank")));
                addBtn(t("去重"), () -> run(() -> lineOp("uniq")));
                addBtn(t("排序"), () -> run(() -> lineOp("sort")));
                addBtn(t("反转"), () -> run(() -> lineOp("rev")));
                addBtn(t("去空格"), () -> run(() -> lineOp("trim")));
                break;
            case "esc":
                addBtn(t("转义"), () -> run(() -> esc(true)));
                addBtn(t("还原"), () -> run(() -> esc(false)));
                break;
            default:
                break;
        }
    }

    private void addBtn(String text, Runnable r) {
        TextView v = UiKit.button(this, text, false, r);
        v.setTextSize(13f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(6);
        btnBar.addView(v, lp);
    }

    // ---------------------------------------------------------------- 执行框架

    private void run(Call c) {
        String src = input.getText() == null ? "" : input.getText().toString();
        try {
            String r = c.call();
            output.setText(r == null ? "" : r);
            status.setText(tf("输入 %s 字符 · 输出 %s 字符", src.length(),
                    output.getText() == null ? 0 : output.getText().length()));
            status.setTextColor(0xFF7E889B);
        } catch (Throwable e) {
            String msg = e.getMessage();
            if (msg == null || msg.trim().isEmpty()) msg = e.getClass().getSimpleName();
            output.setText(t("出错：") + msg);
            status.setText(t("换一段输入再试；解码类工具要求输入是合法编码。"));
            status.setTextColor(0xFFDC2626);
        }
    }

    private interface Call { String call() throws Exception; }

    private void copyOut() {
        String s = output.getText() == null ? "" : output.getText().toString();
        if (s.isEmpty()) {
            Tools.snackbar(this, t("还没有结果"), null, null);
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("ik-devbox", s));
            Tools.snackbar(this, t("已复制"), null, null);
        } catch (Throwable e) {
            Tools.snackbar(this, t("复制失败：") + e, null, null);
        }
    }

    private void outToInput() {
        String s = output.getText() == null ? "" : output.getText().toString();
        if (s.isEmpty()) return;
        input.setText(s);
        status.setText(t("已把结果放回输入框"));
    }

    // ---------------------------------------------------------------- 各工具

    private String b64(boolean enc) {
        String s = input.getText().toString();
        if (enc) {
            byte[] raw = s.getBytes(StandardCharsets.UTF_8);
            return Base64.encodeToString(raw, Base64.NO_WRAP);
        }
        String clean = s.replaceAll("[\\s\\r\\n]", "").replace('-', '+').replace('_', '/');
        int pad = clean.length() % 4;
        if (pad != 0) clean = clean + "====".substring(0, 4 - pad);
        byte[] raw = Base64.decode(clean, Base64.DEFAULT);
        return new String(raw, StandardCharsets.UTF_8);
    }

    private String url(boolean enc) throws Exception {
        String s = input.getText().toString();
        if (enc) return java.net.URLEncoder.encode(s, "UTF-8");
        return java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
    }

    private String hexEnc() {
        byte[] raw = input.getText().toString().getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(raw.length * 3);
        for (int i = 0; i < raw.length; i++) {
            if (i > 0) sb.append(' ');
            int v = raw[i] & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    private String hexDec() {
        String s = input.getText().toString()
                .replace("0x", "").replace("0X", "")
                .replaceAll("[\\s,;:\\-]", "");
        if (s.isEmpty()) throw new IllegalArgumentException(t("没有十六进制内容"));
        if (s.length() % 2 != 0) throw new IllegalArgumentException(t("位数是奇数，十六进制应成对出现"));
        byte[] raw = new byte[s.length() / 2];
        for (int i = 0; i < raw.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException(t("含有非 0-9 a-f 的字符"));
            raw[i] = (byte) ((hi << 4) | lo);
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    private String hash(String alg) throws Exception {
        MessageDigest md = MessageDigest.getInstance(alg);
        byte[] d = md.digest(input.getText().toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte x : d) {
            int v = x & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    private String json(boolean pretty) throws Exception {
        String s = input.getText().toString().trim();
        if (s.isEmpty()) throw new IllegalArgumentException(t("先把 JSON 贴进来"));
        Object o;
        if (s.startsWith("[")) o = new JSONArray(s);
        else o = new JSONObject(s);
        int indent = pretty ? 2 : 0;
        return o instanceof JSONArray ? ((JSONArray) o).toString(indent)
                : ((JSONObject) o).toString(indent);
    }

    private String jsonCheck() {
        String s = input.getText().toString().trim();
        if (s.isEmpty()) throw new IllegalArgumentException(t("先把 JSON 贴进来"));
        try {
            if (s.startsWith("[")) new JSONArray(s);
            else new JSONObject(s);
            return t("JSON 合法，可以解析。") + "\n" + tf("共 %s 字符、%s 行。",
                    s.length(), s.split("\n", -1).length);
        } catch (Exception e) {
            throw new IllegalArgumentException(t("不合法：") + e.getMessage());
        }
    }

    private String tsNow() {
        long ms = System.currentTimeMillis();
        return tf("秒：%s\n毫秒：%s", ms / 1000, ms);
    }

    private String tsToDate() {
        String s = input.getText().toString().trim();
        if (s.isEmpty()) throw new IllegalArgumentException(t("输入秒或毫秒时间戳"));
        long v = Long.parseLong(s.replaceAll("[^0-9]", ""));
        long ms = v < 100000000000L ? v * 1000 : v;
        String fmt = paramEdit.getText().toString().trim();
        if (fmt.isEmpty()) fmt = "yyyy-MM-dd HH:mm:ss";
        SimpleDateFormat f = new SimpleDateFormat(fmt, Locale.getDefault());
        return f.format(new Date(ms)) + "\n"
                + tf("本地时区 %s", java.util.TimeZone.getDefault().getDisplayName(false, 0));
    }

    private String dateToTs() {
        String s = input.getText().toString().trim();
        if (s.isEmpty()) throw new IllegalArgumentException(t("输入日期，如 2026-12-27 18:30:00"));
        String fmt = paramEdit.getText().toString().trim();
        if (fmt.isEmpty()) fmt = "yyyy-MM-dd HH:mm:ss";
        SimpleDateFormat f = new SimpleDateFormat(fmt, Locale.getDefault());
        f.setLenient(false);
        try {
            Date d = f.parse(s);
            if (d == null) throw new IllegalArgumentException(t("格式对不上"));
            long ms = d.getTime();
            return tf("秒：%s\n毫秒：%s", ms / 1000, ms);
        } catch (java.text.ParseException e) {
            throw new IllegalArgumentException(tf("按「%s」解析失败", fmt));
        }
    }

    private String radix(int to) {
        String s = input.getText().toString().trim().replaceAll("[\\s_]", "");
        if (s.isEmpty()) throw new IllegalArgumentException(t("输入要转换的数"));
        int from = 10;
        try {
            String p = paramEdit.getText().toString().trim();
            if (!p.isEmpty()) from = Integer.parseInt(p);
        } catch (Throwable ignored) {}
        if (from < 2 || from > 36) throw new IllegalArgumentException(t("源进制要在 2–36 之间"));
        String body = s;
        if (body.startsWith("-")) body = body.substring(1);
        BigInteger v;
        try {
            v = new BigInteger(body, from);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(tf("这段内容不是 %s 进制", from));
        }
        if (s.startsWith("-")) v = v.negate();
        return v.toString(to).toUpperCase(Locale.US);
    }

    private String conv(String style) {
        String s = input.getText().toString().trim();
        if (s.isEmpty()) throw new IllegalArgumentException(t("输入一段文字或标识符"));
        List<String> words = splitWords(s);
        if (words.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        if ("snake".equals(style)) {
            for (int i = 0; i < words.size(); i++) {
                if (i > 0) sb.append('_');
                sb.append(words.get(i).toLowerCase(Locale.US));
            }
        } else if ("kebab".equals(style)) {
            for (int i = 0; i < words.size(); i++) {
                if (i > 0) sb.append('-');
                sb.append(words.get(i).toLowerCase(Locale.US));
            }
        } else if ("const".equals(style)) {
            for (int i = 0; i < words.size(); i++) {
                if (i > 0) sb.append('_');
                sb.append(words.get(i).toUpperCase(Locale.US));
            }
        } else if ("pascal".equals(style)) {
            for (String w : words) sb.append(cap(w));
        } else {
            for (int i = 0; i < words.size(); i++) {
                if (i == 0) sb.append(words.get(i).toLowerCase(Locale.US));
                else sb.append(cap(words.get(i)));
            }
        }
        return sb.toString();
    }

    private List<String> splitWords(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        char prev = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                if (w.length() > 0) { out.add(w.toString()); w.setLength(0); }
                prev = 0;
                continue;
            }
            boolean up = Character.isUpperCase(c);
            boolean prevLower = prev != 0 && Character.isLowerCase(prev);
            boolean prevDigit = prev != 0 && Character.isDigit(prev);
            if (w.length() > 0 && up && (prevLower || prevDigit)) {
                out.add(w.toString());
                w.setLength(0);
            }
            w.append(c);
            prev = c;
        }
        if (w.length() > 0) out.add(w.toString());
        return out;
    }

    private String cap(String w) {
        if (w.isEmpty()) return w;
        return Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(Locale.US);
    }

    private String regex() {
        String s = input.getText().toString();
        String pat = paramEdit.getText().toString();
        if (pat.isEmpty()) throw new IllegalArgumentException(t("参数框里填正则表达式"));
        Pattern p;
        try {
            p = Pattern.compile(pat);
        } catch (Exception e) {
            throw new IllegalArgumentException(t("正则写错了：") + e.getMessage());
        }
        Matcher m = p.matcher(s);
        int n = 0;
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            n++;
            if (n <= 20) {
                sb.append(tf("#%s [%s] «%s»", n, m.start(), cut(m.group(), 60))).append('\n');
                if (m.groupCount() > 0) {
                    for (int g = 1; g <= Math.min(3, m.groupCount()); g++) {
                        sb.append("   $").append(g).append(" = ").append(cut(m.group(g), 60)).append('\n');
                    }
                }
            }
        }
        if (n == 0) return t("没有匹配。");
        String head = tf("匹配 %s 处%s", n, n > 20 ? t("（只列前 20 处）") : "");
        return head + "\n\n" + sb;
    }

    private String cut(String s, int max) {
        if (s == null) return "null";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private String stat() {
        String s = input.getText().toString();
        int chars = s.length();
        int noSpace = s.replaceAll("\\s", "").length();
        int bytes = s.getBytes(StandardCharsets.UTF_8).length;
        int lines = s.isEmpty() ? 0 : s.split("\n", -1).length;
        int words = 0;
        for (String w : s.trim().split("\\s+")) if (!w.isEmpty()) words++;
        int cjk = 0, digit = 0, space = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) cjk++;
            else if (Character.isDigit(c)) digit++;
            else if (Character.isWhitespace(c)) space++;
        }
        return tf("字符数：%s（不含空白 %s）", chars, noSpace) + "\n"
                + tf("UTF-8 字节：%s", bytes) + "\n"
                + tf("行数：%s", lines) + "\n"
                + tf("词数（按空白切）：%s", words) + "\n"
                + tf("中文字：%s · 数字：%s · 空白：%s", cjk, digit, space) + "\n"
                + tf("大概阅读时间：%s 秒", Math.max(1, chars / 6));
    }

    private String lineOp(String op) {
        String s = input.getText().toString();
        String[] rows = s.split("\n", -1);
        List<String> out = new ArrayList<>();
        if ("blank".equals(op)) {
            for (String r : rows) if (!r.trim().isEmpty()) out.add(r);
        } else if ("trim".equals(op)) {
            for (String r : rows) out.add(r.trim());
        } else if ("uniq".equals(op)) {
            LinkedHashSet<String> set = new LinkedHashSet<>();
            for (String r : rows) set.add(r);
            out.addAll(set);
        } else if ("sort".equals(op)) {
            for (String r : rows) out.add(r);
            java.util.Collections.sort(out);
        } else if ("rev".equals(op)) {
            for (int i = rows.length - 1; i >= 0; i--) out.add(rows[i]);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(out.get(i));
        }
        return sb.toString();
    }

    private String esc(boolean encode) {
        String s = input.getText().toString();
        if (encode) {
            StringBuilder sb = new StringBuilder(s.length() + 16);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '\n': sb.append("\\n"); break;
                    case '\r': sb.append("\\r"); break;
                    case '\t': sb.append("\\t"); break;
                    case '\\': sb.append("\\\\"); break;
                    case '"': sb.append("\\\""); break;
                    case '\'': sb.append("\\'"); break;
                    default:
                        if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                        else sb.append(c);
                }
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { sb.append(c); continue; }
            char n = s.charAt(++i);
            switch (n) {
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case '\\': sb.append('\\'); break;
                case '"': sb.append('"'); break;
                case '\'': sb.append('\''); break;
                case '0': sb.append('\0'); break;
                case 'u':
                    if (i + 4 < s.length()) {
                        String hex = s.substring(i + 1, i + 5);
                        try {
                            sb.append((char) Integer.parseInt(hex, 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            sb.append("\\u");
                        }
                    } else {
                        sb.append("\\u");
                    }
                    break;
                default:
                    sb.append('\\').append(n);
            }
        }
        return sb.toString();
    }
}
