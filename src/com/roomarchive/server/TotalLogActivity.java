package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 总日志：把全 App 各模块的动作记录汇到一页。
 *
 * 数据源就是 DiagLog 那条总线——各功能都通过 P0.action / DiagLog.mark 往里写，
 * 所以这里不用再挨个模块接一遍。页面只读，支持按模块、按级别、按关键字筛，
 * 单条可看全文，当前筛选结果可复制或导出成 txt 到 Download/IK工具箱/日志/。
 */
public class TotalLogActivity extends BaseActivity {

    private static final int MAX_SHOW = 800;

    private static final class Line {
        String time = "";
        String level = "I";
        String tag = "";
        String msg = "";
        String full = "";
        long seq = 0;
    }

    private final List<Line> all = new ArrayList<>();
    private final List<Line> shown = new ArrayList<>();
    private String query = "";
    private String tagFilter = "";
    private boolean onlyError = false;
    private boolean onlyWarn = false;
    /** 0 全部 / 1 近 1 小时 / 2 今天：出了事第一件事是「刚刚那几条」，不是翻 800 行 */
    private int timeRange = 0;
    /** 5.6.99：排查「第一次出错在哪」要正序，平时看是倒序；以前只能自己往下翻。 */
    private boolean oldestFirst = false;

    private TextView summary, emptyTv;
    private EditText search;
    private LinearLayout chipBox;
    private ListView list;
    private LogAdapter adapter;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("总日志"));
        buildUi();
        reload();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(14), dp(18), dp(14), dp(10));

        TextView title = Tools.pageTitle(this, I18n.t("总日志"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        summary = new TextView(this);
        summary.setTextSize(11.5f);
        summary.setTextColor(Tools.subTextColor(this));
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0, dp(6), 0, dp(8));
        root.addView(summary);

        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.addView(btn(I18n.t("刷新"), false, v -> reload()));
        toolRow.addView(btn(I18n.t("复制"), false, v -> copyShown()));
        toolRow.addView(btn(I18n.t("导出"), false, v -> export()));
        final TextView orderBtn = btn(oldestFirst ? I18n.t("旧在前") : I18n.t("新在前"), false, null);
        orderBtn.setOnClickListener(v -> {
            oldestFirst = !oldestFirst;
            orderBtn.setText(oldestFirst ? I18n.t("旧在前") : I18n.t("新在前"));
            applyFilter();
        });
        toolRow.addView(orderBtn);
        toolRow.addView(btn(I18n.t("清空"), true, v -> confirmClear()));
        root.addView(toolRow);

        search = new EditText(this);
        search.setHint(I18n.t("搜模块、动作或结果"));
        search.setTextSize(13);
        search.setTextColor(Tools.textColor(this));
        search.setHintTextColor(Tools.subTextColor(this));
        search.setSingleLine(true);
        search.setPadding(dp(14), dp(9), dp(14), dp(9));
        search.setBackground(Tools.glassCard(this, 16));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.US);
                applyFilter();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(10);
        root.addView(search, slp);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chipBox = new LinearLayout(this);
        chipBox.setOrientation(LinearLayout.HORIZONTAL);
        chipBox.setPadding(0, dp(8), 0, dp(6));
        hs.addView(chipBox);
        root.addView(hs);

        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setBackgroundColor(Color.TRANSPARENT);
        adapter = new LogAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        emptyTv = new TextView(this);
        emptyTv.setTextSize(12);
        emptyTv.setTextColor(Tools.subTextColor(this));
        emptyTv.setGravity(Gravity.CENTER);
        emptyTv.setPadding(0, dp(10), 0, dp(6));
        root.addView(emptyTv);

        TextView foot = new TextView(this);
        foot.setText(I18n.t("这是本机日志，只留在 files/diag/ 下，不上传。密码、令牌、签名、云盘 short link 在写入前已打码；最多保留两个日志文件（各 512KB）。"));
        foot.setTextSize(10.5f);
        foot.setTextColor(Tools.subTextColor(this));
        foot.setLineSpacing(dp(2), 1.0f);
        root.addView(foot);

        setContentView(root);
    }

    // ===================== 数据 =====================

    private void reload() {
        String text = DiagLog.history(600 * 1024);
        all.clear();
        Line cur = null;
        long seq = 0;
        for (String raw : text.split("\n")) {
            if (raw.length() == 0) continue;
            Line l = parse(raw);
            if (l == null) {
                // 堆栈续行：挂到上一条的正文里，列表里仍能展开看到
                if (cur != null) {
                    cur.full = cur.full + "\n" + raw;
                }
                continue;
            }
            l.seq = ++seq;
            cur = l;
            all.add(l);
        }
        // 新的在上面
        java.util.Collections.reverse(all);
        rebuildChips();
        applyFilter();
    }

    private static final java.util.regex.Pattern LINE = java.util.regex.Pattern.compile(
            "^(\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?) \\[([A-Z])\\]\\[([^\\]]*)\\] (.*)$");

    private Line parse(String raw) {
        try {
            java.util.regex.Matcher m = LINE.matcher(raw);
            if (!m.matches()) return null;
            Line l = new Line();
            l.time = m.group(1);
            l.level = m.group(2);
            l.tag = m.group(3);
            l.msg = m.group(4);
            l.full = raw;
            return l;
        } catch (Throwable t) {
            return null;
        }
    }

    private void rebuildChips() {
        chipBox.removeAllViews();
        Map<String, Integer> count = new LinkedHashMap<>();
        for (Line l : all) {
            if (l.tag.length() == 0) continue;
            Integer c = count.get(l.tag);
            count.put(l.tag, c == null ? 1 : c + 1);
        }
        List<Map.Entry<String, Integer>> es = new ArrayList<>(count.entrySet());
        java.util.Collections.sort(es, (a, b) -> b.getValue() - a.getValue());

        // 5.6.98：模块 + 级别 + 时间 + 搜索能叠四层，叠完经常忘了自己叠了什么；只要有任何筛选就出一条「重置筛选」
        if (tagFilter.length() > 0 || onlyError || onlyWarn || timeRange != 0 || query.length() > 0) {
            chipBox.addView(chip(I18n.t("重置筛选"), false, v -> {
                tagFilter = "";
                onlyError = false;
                onlyWarn = false;
                timeRange = 0;
                query = "";
                if (search != null) search.setText("");
                rebuildChips();
                applyFilter();
            }));
        }
        chipBox.addView(chip(I18n.t("全部"), tagFilter.length() == 0 && !onlyError && !onlyWarn && timeRange == 0, v -> {
            tagFilter = "";
            onlyError = false;
            onlyWarn = false;
            timeRange = 0;
            rebuildChips();
            applyFilter();
        }));
        chipBox.addView(chip(I18n.t("只看错误"), onlyError, v -> {
            onlyError = !onlyError;
            if (onlyError) onlyWarn = false;
            rebuildChips();
            applyFilter();
        }));
        // W 档以前只能靠搜索「W」碰运气，现在独立一档：警告多是「能用但不对」的事，比错误更常先露头
        chipBox.addView(chip(I18n.t("只看警告"), onlyWarn, v -> {
            onlyWarn = !onlyWarn;
            if (onlyWarn) onlyError = false;
            rebuildChips();
            applyFilter();
        }));
        chipBox.addView(chip(I18n.t("近 1 小时"), timeRange == 1, v -> {
            timeRange = timeRange == 1 ? 0 : 1;
            rebuildChips();
            applyFilter();
        }));
        chipBox.addView(chip(I18n.t("今天"), timeRange == 2, v -> {
            timeRange = timeRange == 2 ? 0 : 2;
            rebuildChips();
            applyFilter();
        }));
        int n = Math.min(10, es.size());
        for (int i = 0; i < n; i++) {
            final String tg = es.get(i).getKey();
            chipBox.addView(chip(tg + " " + es.get(i).getValue(), tagFilter.equals(tg), v -> {
                tagFilter = tagFilter.equals(tg) ? "" : tg;
                rebuildChips();
                applyFilter();
            }));
        }
    }

    private void applyFilter() {
        shown.clear();
        for (Line l : all) {
            if (onlyError && !"E".equals(l.level)) continue;
            if (onlyWarn && !"W".equals(l.level)) continue;
            if (timeRange == 1 && lineMs(l.time) < System.currentTimeMillis() - 3600000L) continue;
            if (timeRange == 2 && lineMs(l.time) < startOfToday()) continue;
            if (tagFilter.length() > 0 && !l.tag.equals(tagFilter)) continue;
            if (query.length() > 0) {
                // 5.6.100：空格分词，全部命中才算（「下载 失败」这种组合以前得搜两遍自己心里对照）
                String hay = (l.tag + " " + l.msg).toLowerCase(Locale.US);
                boolean hit = true;
                for (String w : query.split("\\s+")) {
                    if (w.length() == 0) continue;
                    if (!hay.contains(w)) { hit = false; break; }
                }
                if (!hit) continue;
            }
            shown.add(l);
            if (shown.size() >= MAX_SHOW) break;
        }
        int errs = 0, wns = 0;
        for (Line l : all) {
            if ("E".equals(l.level)) errs++;
            else if ("W".equals(l.level)) wns++;
        }
        long size = DiagLog.fileSize();
        String range = "";
        if (!all.isEmpty()) {
            range = " · " + all.get(all.size() - 1).time + I18n.t(" 起");
        }
        String scope = timeRange == 1 ? I18n.t(" · 近 1 小时") : timeRange == 2 ? I18n.t(" · 今天") : "";
        summary.setText("共 " + all.size() + I18n.t(" 条（错误 ") + errs + I18n.t(" · 警告 ") + wns + "）" + scope + range
                + I18n.t(" · 文件 ") + (size / 1024) + " KB"
                + (shown.size() != all.size() ? I18n.t(" · 当前筛出 ") + shown.size() + I18n.t(" 条") : ""));
        // 5.6.99：正序查看时整体反转（截断仍在最新这一端之后，避免「旧在前」只看到最早那 800 条）
        if (oldestFirst && shown.size() > 1) java.util.Collections.reverse(shown);
        if (adapter != null) adapter.notifyDataSetChanged();
        if (emptyTv != null) {
            if (shown.isEmpty()) {
                emptyTv.setVisibility(View.VISIBLE);
                emptyTv.setText(all.isEmpty()
                        ? I18n.t("还没有日志。用过任意功能之后，这里会有记录。")
                        : I18n.t("当前筛选没有匹配的记录。"));
            } else {
                emptyTv.setVisibility(View.GONE);
            }
        }
    }

    /** 日志行只有「月-日 时:分:秒」，补上当年再比；解析失败当成 0（最老），不会被误筛进「近 1 小时」 */
    private static long lineMs(String t) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            String y = String.valueOf(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR));
            return f.parse(y + "-" + t.substring(0, Math.min(14, t.length()))).getTime();
        } catch (Throwable e) {
            return 0L;
        }
    }

    private static long startOfToday() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    // ===================== 交互 =====================

    private void copyShown() {
        if (shown.isEmpty()) {
            toast(I18n.t("当前没有可复制的内容"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = shown.size() - 1; i >= 0; i--) sb.append(shown.get(i).full).append('\n');
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ik_total_log", sb.toString()));
            toast(I18n.t("已复制 ") + shown.size() + I18n.t(" 条"));
            P0.action(I18n.t("总日志"), I18n.t("复制"), shown.size() + I18n.t(" 条"));
        }
    }

    private void export() {
        if (shown.isEmpty()) {
            toast(I18n.t("当前没有可导出的内容"));
            return;
        }
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("日志"));
            if (!dir.exists() && !dir.mkdirs()) {
                toast(I18n.t("目录建不出来，改存到应用私有目录"));
                dir = new File(getFilesDir(), "diag");
            }
            String stamp = new SimpleDateFormat("MMdd-HHmm", Locale.US).format(new Date());
            File f = new File(dir, "总日志-" + stamp + ".txt");
            StringBuilder sb = new StringBuilder(I18n.t("IK工具箱 总日志 · ")
                    + Brand.name(this) + I18n.t("\n导出时间：") + stamp + "\n");
            // 导出件自己说明按什么筛的，否则别人拿到一份「只有 20 条」的日志会以为是全部
            sb.append(I18n.t("筛选："))
              .append(tagFilter.isEmpty() ? I18n.t("全部模块") : tagFilter)
              .append(onlyError ? I18n.t(" · 只看错误") : onlyWarn ? I18n.t(" · 只看警告") : "")
              .append(timeRange == 1 ? I18n.t(" · 近 1 小时") : timeRange == 2 ? I18n.t(" · 今天") : "")
              .append(query.isEmpty() ? "" : I18n.t(" · 关键词 ") + query)
              .append(I18n.t(" · 共 ")).append(shown.size()).append(I18n.t(" 条\n\n"));
            for (int i = shown.size() - 1; i >= 0; i--) sb.append(shown.get(i).full).append('\n');
            FileOutputStream out = new FileOutputStream(f);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
            toast(I18n.t("已导出：") + f.getAbsolutePath());
            P0.action(I18n.t("总日志"), I18n.t("导出"), f.getAbsolutePath());
        } catch (Throwable t) {
            toast(I18n.t("导出失败：") + t.getMessage());
        }
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("清空总日志？"))
                .setMessage(I18n.t("会删掉本机 diag 目录下的两个日志文件并清空内存缓冲。")
                        + I18n.t("这个动作不可撤销，各功能自身的状态（比如隐藏记录、下载记录）不受影响。"))
                .setNegativeButton(I18n.t("取消"), null)
                .setPositiveButton(I18n.t("清空"), (d, w) -> {
                    DiagLog.clear();
                    reload();
                    toast(I18n.t("已清空"));
                })
                .show();
    }

    private void showDetail(final Line l) {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(l.full);
        tv.setTextSize(11.5f);
        tv.setTextIsSelectable(true);
        tv.setTextColor(Tools.textColor(this));
        tv.setPadding(dp(18), dp(10), dp(18), dp(10));
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(l.tag + " · " + l.time)
                .setView(sv)
                // 5.6.97：看到一条异常，下个念头就是「这个模块还报了什么」；以前得自己去找 chip
                .setPositiveButton(I18n.t("只看这个模块"), (d, w) -> {
                    tagFilter = l.tag;
                    onlyError = false;
                    onlyWarn = false;
                    query = "";
                    rebuildChips();
                    applyFilter();
                })
                .setNegativeButton(I18n.t("关闭"), null)
                .setNeutralButton(I18n.t("复制这条"), (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("ik_log_line", l.full));
                        toast(I18n.t("已复制"));
                    }
                })
                .show();
    }

    // ===================== 列表 =====================

    private final class LogAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View reuse, ViewGroup parent) {
            LinearLayout row;
            TextView time;
            TextView head;
            TextView body;
            if (reuse instanceof LinearLayout && reuse.getTag() instanceof View[]) {
                row = (LinearLayout) reuse;
                View[] vs = (View[]) reuse.getTag();
                time = (TextView) vs[0];
                head = (TextView) vs[1];
                body = (TextView) vs[2];
            } else {
                row = new LinearLayout(TotalLogActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackground(Tools.glassCard(TotalLogActivity.this, 14));
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                time = new TextView(TotalLogActivity.this);
                time.setTextSize(10);
                time.setTextColor(Tools.subTextColor(TotalLogActivity.this));
                head = new TextView(TotalLogActivity.this);
                head.setTextSize(12);
                head.setTypeface(Typeface.DEFAULT_BOLD);
                head.setPadding(0, dp(2), 0, 0);
                body = new TextView(TotalLogActivity.this);
                body.setTextSize(11.5f);
                body.setMaxLines(3);
                body.setPadding(0, dp(3), 0, 0);
                row.addView(time);
                row.addView(head);
                row.addView(body);
                row.setTag(new View[]{time, head, body});
            }
            Line l = shown.get(i);
            boolean err = "E".equals(l.level);
            boolean wns = "W".equals(l.level);
            time.setText(l.time + (err ? I18n.t("  ·  错误") : wns ? I18n.t("  ·  警告") : ""));
            time.setTextColor(err ? 0xFFFF8080 : wns ? 0xFFF5B94A : Tools.subTextColor(TotalLogActivity.this));
            head.setText(l.tag);
            head.setTextColor(err ? 0xFFFF8080 : wns ? 0xFFF5B94A : Tools.accentColor(TotalLogActivity.this));
            body.setText(l.msg);
            body.setTextColor(Tools.textColor(TotalLogActivity.this));
            final Line fl = l;
            row.setOnClickListener(v -> showDetail(fl));
            // 5.6.95：只想把某一条发给别人时，不必先打开详情再点复制
            row.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                try {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_log", fl.full));
                    toast(I18n.t("已复制这一条"));
                } catch (Throwable t) {
                    toast(I18n.t("复制失败：") + t.getClass().getSimpleName());
                }
                return true;
            });
            return row;
        }
    }

    // ===================== 小件 =====================

    private TextView chip(String text, boolean on, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        t.setTextColor(on ? Color.WHITE : Tools.subTextColor(this));
        t.setBackground(Tools.pillButton(this, 28, on));
        t.setClickable(true);
        t.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView btn(String text, boolean danger, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setTextColor(danger ? 0xFFFF8080 : Tools.accentColor(this));
        t.setBackground(Tools.glassCard(this, 14));
        t.setClickable(true);
        Tools.addPressAnimation(t);
        t.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    @Override public void onBackPressed() {
        finish();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
