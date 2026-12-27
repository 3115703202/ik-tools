package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 链接体检（5.6.69）。
 *
 * 背景：CDN 短链（aka.doubaocdn.com/s/xxxx）会被清理，插件清单、下载中心、
 * 穿透内核这些地方的地址一旦过期，用户端就是「点了没反应」或者「下载失败」。
 * 这个页面把 Links 里登记的全部对外地址并发探一遍，逐条给出状态码和耗时，
 * 一眼看出哪条已经不能用了，并可复制报告。
 *
 * 判定口径：GET + Range 取前 1KB。200/206 算通过；403/404 算失效（短链被清理的典型）；
 * 连不上或有异常算超时。私有云配置只记录状态、不判负（服务器可能有意停机）。
 */
public class LinkCheckActivity extends BaseActivity {

    private static final int TIMEOUT_MS = 12000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Row> rows = new ArrayList<>();
    private LinearLayout list;
    private TextView summary;
    /** 5.6.78：坏链明细。原来只报「有 3 条不能用了」，用户还得一条条往下翻才知道是哪三条。 */
    private TextView badDetail;
    private TextView hint;
    private boolean running = false;
    /** 5.6.73：latest.json 那五条还没回来时，先别把这一轮判结束（否则 pool 被关、后加的行探不了）。 */
    private boolean dynamicPending = false;
    private ExecutorService pool;

    private static class Row {
        String name, url, expect;
        int code = -1;
        long ms = -1;
        String err;
        TextView badge;
        TextView meta;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("链接体检"));
        buildUi();
        start();
    }

    @Override
    protected void onDestroy() {
        if (pool != null) pool.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(14), dp(18), dp(14), dp(10));

        TextView title = Tools.pageTitle(this, I18n.t("链接体检"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        hint = new TextView(this);
        hint.setText(I18n.t("逐条探测官网、清单、下载与镜像地址；403/404 就是短链被清理了，需要换新链"));
        hint.setTextSize(12f);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(4), 0, dp(8));
        root.addView(hint);

        // 5.6.77：后台每日巡检开关（默认开）。关掉以后不再自动探，只剩手动「重新检测」。
        LinearLayout watchRow = new LinearLayout(this);
        watchRow.setGravity(Gravity.CENTER_VERTICAL);
        watchRow.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable wbg = new GradientDrawable();
        wbg.setCornerRadius(dp(14));
        wbg.setColor(Tools.isDark(this) ? 0x22FFFFFF : 0x11000000);
        watchRow.setBackground(wbg);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.setMargins(0, 0, 0, dp(8));
        watchRow.setLayoutParams(wlp);
        LinearLayout wcol = new LinearLayout(this);
        wcol.setOrientation(LinearLayout.VERTICAL);
        android.widget.TextView wname = new android.widget.TextView(this);
        wname.setText(I18n.t("后台每日巡检"));
        wname.setTextSize(13.5f);
        wname.setTextColor(Tools.textColor(this));
        wcol.addView(wname);
        android.widget.TextView wsub = new android.widget.TextView(this);
        wsub.setText(I18n.t("每 24 小时自动探一遍，坏了发通知；关掉就只手动检测"));
        wsub.setTextSize(11f);
        wsub.setTextColor(Tools.subTextColor(this));
        wcol.addView(wsub);
        watchRow.addView(wcol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch wsw = new android.widget.Switch(this);
        wsw.setChecked(LinkWatch.enabled(this));
        wsw.setOnCheckedChangeListener((btn, checked) -> LinkWatch.setEnabled(this, checked));
        watchRow.addView(wsw);
        root.addView(watchRow);

        // 5.6.80：没给通知权限时，后台巡检就算发现坏链也提醒不到人——这里摆一行可点的提示，
        // 点一下直接去系统里要权限，不用用户自己翻设置。
        if (LinkWatch.enabled(this) && LinkWatch.notifyBlocked(this)) {
            TextView nw = new TextView(this);
            nw.setText(I18n.t("巡检发现坏链时想提醒你，但没给通知权限。点这里去开。"));
            nw.setTextSize(11.5f);
            nw.setTextColor(0xFFFFD98A);
            nw.setPadding(dp(10), dp(8), dp(10), dp(8));
            android.graphics.drawable.GradientDrawable ng = new android.graphics.drawable.GradientDrawable();
            ng.setColor(0x33FFC24B);
            ng.setCornerRadius(dp(10));
            nw.setBackground(ng);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
            nlp.bottomMargin = dp(8);
            nw.setLayoutParams(nlp);
            nw.setOnClickListener(v -> {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7361);
                    } else {
                        android.content.Intent i = new android.content.Intent(
                                android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                        i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                        startActivity(i);
                    }
                } catch (Throwable ignored) {}
            });
            root.addView(nw);
        }

        // 5.6.74：进页面先给出上次检测的结论（时间 + 通过数），不用等这一轮跑完才知道刚才还好不好
        TextView last = new TextView(this);
        last.setTextSize(11.5f);
        last.setTextColor(Tools.subTextColor(this));
        last.setGravity(Gravity.CENTER);
        last.setPadding(0, 0, 0, dp(6));
        last.setText(lastRoundText());
        root.addView(last);

        summary = new TextView(this);
        summary.setTextSize(13f);
        summary.setTextColor(Tools.textColor(this));
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0, dp(2), 0, dp(10));
        summary.setText(I18n.t("正在检测…"));
        root.addView(summary);

        badDetail = new TextView(this);
        badDetail.setTextSize(11.5f);
        badDetail.setTextColor(0xFFD08A2E);
        badDetail.setPadding(dp(6), 0, dp(6), dp(8));
        badDetail.setTextIsSelectable(true);
        badDetail.setVisibility(View.GONE);
        root.addView(badDetail);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, slp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(8), 0, 0);
        TextView again = pill(I18n.t("重新检测"));
        again.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                start();
            }
        });
        // 5.6.75：一次跑十几条，坏一两链时不用整轮重来——只把没通过的再探一遍，省流量省时间
        TextView retry = pill(I18n.t("只重测失败的"));
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                retryFailed();
            }
        });
        TextView copy = pill(I18n.t("复制报告"));
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyReport();
            }
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(0, 0, dp(6), 0);
        bar.addView(again, lp1);
        bar.addView(retry, lp2);
        bar.addView(copy, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(bar);

        // 5.6.81：坏链单独复制，粘到聊天框里就是一条条「名字 / 原因 / 地址」，不用手抄
        LinearLayout bar2 = new LinearLayout(this);
        bar2.setOrientation(LinearLayout.HORIZONTAL);
        bar2.setPadding(0, dp(6), 0, 0);
        TextView badCopy = pill(I18n.t("复制坏链"));
        badCopy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyBadLinks();
            }
        });
        bar2.addView(badCopy, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView site = pill(I18n.t("打开官网"));
        site.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openInBrowser("https://3115703202.github.io/ik-tools/");
            }
        });
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp2.setMargins(dp(6), 0, 0, 0);
        bar2.addView(site, slp2);
        root.addView(bar2);

        setContentView(root);
    }

    private TextView pill(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14f);
        t.setTextColor(Tools.textColor(this));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(11), 0, dp(11));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(Tools.isDark(this) ? 0x33FFFFFF : 0x22000000);
        t.setBackground(g);
        return t;
    }

    private void start() {
        if (running) return;
        running = true;
        list.removeAllViews();
        rows.clear();
        summary.setText(I18n.t("正在检测…"));
        for (String[] p : Links.PROBES) {
            Row r = new Row();
            r.name = I18n.t(p[0]);
            r.url = p[1];
            r.expect = p[2];
            rows.add(r);
            list.addView(rowView(r));
        }
        pool = Executors.newFixedThreadPool(6);
        // 5.6.73：静态 11 条之外，再去 latest.json 里把「这一版」的五条 CDN 链也捞出来一起探。
        // 原来版本一换，这五条（APK / 完整包 / 说明 / 验收 / MD5）就没人验，短链被清理了也发现不了。
        dynamicPending = true;
        loadLatestRows();
        for (final Row r : rows) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    probe(r);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            paint(r);
                            if (allDone()) finishRound();
                        }
                    });
                }
            });
        }
    }

    /** 拉 latest.json，把当前版本的五条短链追加成待探行；失败就静默跳过（静态行照常探）。 */
    private void loadLatestRows() {
        new Thread(() -> {
            String body = null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(Links.SITE + "latest.json").openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("Cache-Control", "no-cache");
                InputStream in = conn.getInputStream();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && bos.size() < 64 * 1024) bos.write(buf, 0, n);
                in.close();
                body = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (body == null) {
                ui.post(() -> { dynamicPending = false; if (allDone()) finishRound(); });
                return;
            }
            final org.json.JSONObject o;
            try {
                o = new org.json.JSONObject(body);
            } catch (Throwable t) {
                ui.post(() -> { dynamicPending = false; if (allDone()) finishRound(); });
                return;
            }
            final String ver = o.optString("version", "");
            final String[][] dyn = {
                    {"最新 APK（CDN）", o.optString("apk", ""), "206"},
                    {"最新完整包（CDN）", o.optString("full", ""), "206"},
                    {"更新说明", o.optString("notes", ""), "206"},
                    {"验收清单", o.optString("acceptance", ""), "206"},
                    {"MD5 清单", o.optString("md5", ""), "206"},
            };
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                for (String[] d : dyn) {
                    String url = d[1] == null ? "" : d[1].trim();
                    if (!url.startsWith("http")) continue;
                    Row r = new Row();
                    r.name = I18n.t(d[0]) + (ver.isEmpty() ? "" : " · " + ver);
                    r.url = url;
                    r.expect = d[2];
                    rows.add(r);
                    list.addView(rowView(r));
                }
                dynamicPending = false;
                summary.setText(I18n.t("正在检测…"));
                if (pool != null && !pool.isShutdown()) {
                    for (final Row r : rows) {
                        if (r.ms >= 0 || r.err != null) continue;
                        if (r.meta == null) continue;
                        pool.execute(() -> {
                            probe(r);
                            ui.post(() -> {
                                paint(r);
                                if (allDone()) finishRound();
                            });
                        });
                    }
                }
                if (rows.isEmpty() || allDone()) finishRound();
            });
        }, "ik-linkcheck-latest").start();
    }

    /** 只重测没通过的行：清状态 → 重新入池 → 结果照常回写。 */
    private void retryFailed() {
        try {
            int n = 0;
            for (Row r : rows) if (!pass(r)) n++;
            if (n == 0) {
                Toast.makeText(this, I18n.t("没有失败的条目"), Toast.LENGTH_SHORT).show();
                return;
            }
            if (pool == null || pool.isShutdown()) pool = Executors.newFixedThreadPool(6);
            for (final Row r : rows) {
                if (pass(r)) continue;
                r.ms = -1;
                r.err = null;
                r.code = 0;
                paint(r);
                pool.execute(() -> {
                    probe(r);
                    ui.post(() -> {
                        paint(r);
                        if (allDone()) finishRound();
                    });
                });
            }
            summary.setText(I18n.tf(this, "正在重测 %s 条…", n));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("重测失败：") + t, Toast.LENGTH_SHORT).show();
        }
    }

    /** 5.6.81：只重测一条。不启整轮、不动别的行，跑完顺手重算汇总。 */
    private void retestOne(final Row r) {
        if (running) {
            Toast.makeText(this, I18n.t("整轮还在跑，等它结束再单独测"), Toast.LENGTH_SHORT).show();
            return;
        }
        r.code = 0;
        r.ms = -1;
        r.err = null;
        paint(r);
        summary.setText(I18n.tf(this, "正在重测 %s …", r.name));
        new Thread(() -> {
            probe(r);
            ui.post(() -> {
                paint(r);
                finishRound();
                Toast.makeText(LinkCheckActivity.this,
                        pass(r) ? I18n.tf(this, "%s 通过", r.name)
                                : I18n.tf(this, "%s 仍然不通", r.name),
                        Toast.LENGTH_SHORT).show();
            });
        }, "lc-one").start();
    }

    private void openInBrowser(String url) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("这台手机没有能打开网页的应用"), Toast.LENGTH_SHORT).show();
        }
    }

    /** 5.6.81：只复制坏的那几条（名字 + 原因 + 地址），比复制整份报告更好用。 */
    private void copyBadLinks() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Row r : rows) {
            if (pass(r) || "any".equals(r.expect)) continue;
            n++;
            sb.append("· ").append(r.name).append("  ")
                    .append(r.err != null ? r.err : ("HTTP " + r.code)).append("\n")
                    .append("    ").append(r.url).append("\n");
        }
        if (n == 0) {
            Toast.makeText(this, I18n.t("这一轮没有坏链"), Toast.LENGTH_SHORT).show();
            return;
        }
        copyToClip(sb.toString().trim());
        Toast.makeText(this, I18n.tf(this, "已复制 %s 条坏链", n), Toast.LENGTH_SHORT).show();
    }

    private boolean allDone() {
        for (Row r : rows) if (r.ms < 0 && r.err == null) return false;
        return true;
    }

    private void probe(Row r) {
        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            URL u = new URL(r.url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "IKToolbox/linkcheck");
            conn.setRequestProperty("Range", "bytes=0-1023");
            conn.setRequestProperty("Cache-Control", "no-cache");
            r.code = conn.getResponseCode();
            InputStream in = null;
            try {
                in = r.code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (in != null) {
                    byte[] buf = new byte[1024];
                    int n;
                    int total = 0;
                    while (total < 1024 && (n = in.read(buf, 0, 1024 - total)) > 0) total += n;
                }
            } finally {
                if (in != null) try { in.close(); } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            r.err = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
            r.ms = System.currentTimeMillis() - t0;
        }
    }

    private boolean pass(Row r) {
        if (r.err != null) return false;
        if ("any".equals(r.expect)) return true;
        return r.code == 200 || r.code == 206;
    }

    private View rowView(final Row r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Tools.isDark(this) ? 0x22FFFFFF : 0x11000000);
        box.setBackground(bg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, 0, 0, dp(6));
        box.setLayoutParams(blp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(r.name);
        name.setTextSize(14f);
        name.setTextColor(Tools.textColor(this));
        col.addView(name);
        r.meta = new TextView(this);
        r.meta.setText(I18n.t("检测中…"));
        r.meta.setTextSize(11f);
        r.meta.setTextColor(Tools.subTextColor(this));
        col.addView(r.meta);
        box.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        r.badge = new TextView(this);
        r.badge.setText("—");
        r.badge.setTextSize(12f);
        r.badge.setTextColor(0xFFFFFFFF);
        r.badge.setGravity(Gravity.CENTER);
        r.badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        box.addView(r.badge);

        box.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                copyToClip(r.url);
                Toast.makeText(LinkCheckActivity.this, I18n.t("地址已复制"), Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        // 5.6.81：点一行不再只是「复制地址」——短按给菜单，其中「只重测这一条」最常用：
        // 十几条一起跑的时候，某条偶发超时想单独确认一次，以前只能整轮重来或只重测全部失败的。
        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String[] items = new String[]{
                        I18n.t("只重测这一条"),
                        I18n.t("复制地址"),
                        I18n.t("用浏览器打开")
                };
                new android.app.AlertDialog.Builder(LinkCheckActivity.this)
                        .setTitle(r.name)
                        .setItems(items, (d, which) -> {
                            if (which == 0) retestOne(r);
                            else if (which == 1) {
                                copyToClip(r.url);
                                Toast.makeText(LinkCheckActivity.this, I18n.t("地址已复制"), Toast.LENGTH_SHORT).show();
                            } else openInBrowser(r.url);
                        })
                        .show();
            }
        });
        return box;
    }

    private void paint(Row r) {
        if (r.badge == null) return;
        boolean ok = pass(r);
        String badge;
        int color;
        if (r.err != null) {
            badge = I18n.t("失败");
            color = 0xFFD08A2E;
        } else if (r.code == 200 || r.code == 206) {
            badge = String.valueOf(r.code);
            color = 0xFF2E9E5B;
        } else if ("any".equals(r.expect)) {
            badge = String.valueOf(r.code);
            color = 0xFF6B7A8F;
        } else {
            badge = String.valueOf(r.code);
            color = 0xFFC0392B;
        }
        r.badge.setText(badge);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(9));
        g.setColor(color);
        r.badge.setBackground(g);

        StringBuilder sb = new StringBuilder();
        sb.append(shortUrl(r.url));
        if (r.ms >= 0) sb.append(" · ").append(r.ms).append("ms");
        if (r.err != null) sb.append(" · ").append(r.err);
        else if (!ok && !"any".equals(r.expect)) sb.append(" · ").append(I18n.t("这条需要换链"));
        r.meta.setText(sb.toString());
        r.meta.setTextColor(ok ? Tools.subTextColor(this) : 0xFFD08A2E);
    }

    private String shortUrl(String u) {
        String s = u.replace("https://", "").replace("http://", "");
        if (s.length() > 46) s = s.substring(0, 44) + "…";
        return s;
    }

    private void finishRound() {
        if (dynamicPending) return;
        running = false;
        int ok = 0, bad = 0;
        for (Row r : rows) {
            if (pass(r)) ok++;
            else if (!"any".equals(r.expect)) bad++;
        }
        if (bad == 0) {
            summary.setText(I18n.tf(this, "全部通过 · %s 项", rows.size()));
            if (badDetail != null) badDetail.setVisibility(View.GONE);
        } else {
            summary.setText(I18n.tf(this, "有 %s 条不能用了 · 通过 %s/%s", bad, ok, rows.size()));
            // 5.6.78：把坏的那几条名字 + 状态 + 完整地址摊开，能直接复制去查
            if (badDetail != null) {
                StringBuilder sb = new StringBuilder();
                sb.append(I18n.t("坏链明细（可直接复制）：")).append("\n");
                for (Row r : rows) {
                    if (pass(r) || "any".equals(r.expect)) continue;
                    sb.append("· ").append(r.name).append("  ")
                            .append(r.err != null ? r.err : ("HTTP " + r.code)).append("\n");
                    sb.append("    ").append(r.url).append("\n");
                }
                badDetail.setText(sb.toString().trim());
                badDetail.setVisibility(View.VISIBLE);
            }
        }
        if (pool != null) pool.shutdown();
        try {
            getSharedPreferences("ik_linkcheck", MODE_PRIVATE).edit()
                    .putLong("at", System.currentTimeMillis())
                    .putInt("ok", ok).putInt("bad", bad).putInt("total", rows.size()).apply();
        } catch (Throwable ignored) {}
    }

    /** 「上次检测」那一行：时间 + 通过情况。没有记录时给一句引导。 */
    private String lastRoundText() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("ik_linkcheck", MODE_PRIVATE);
            long at = sp.getLong("at", 0);
            if (at <= 0) return I18n.t("还没有检测记录，点下面「重新检测」跑一遍");
            long min = Math.max(0, (System.currentTimeMillis() - at) / 60000L);
            String ago = min < 1 ? I18n.t("刚刚")
                    : (min < 60 ? (min + I18n.t(" 分钟前"))
                    : ((min / 60) + I18n.t(" 小时前")));
            int ok = sp.getInt("ok", 0), bad = sp.getInt("bad", 0), total = sp.getInt("total", 0);
            return I18n.t("上次检测：") + ago + " · "
                    + (bad == 0 ? I18n.tf(this, "全部通过 %s 项", total)
                                : I18n.tf(this, "有 %s 条不能用 · 通过 %s/%s", bad, ok, total));
        } catch (Throwable t) {
            return "";
        }
    }

    private void copyReport() {
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("链接体检报告")).append("\n");
        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        sb.append("v").append(ver).append("\n");
        for (Row r : rows) {
            sb.append(pass(r) ? "[OK] " : "[!!] ").append(r.name).append("  ")
                    .append(r.err != null ? r.err : ("HTTP " + r.code))
                    .append(r.ms >= 0 ? ("  " + r.ms + "ms") : "")
                    .append("  ").append(r.url).append("\n");
        }
        copyToClip(sb.toString());
        Toast.makeText(this, I18n.t("报告已复制"), Toast.LENGTH_SHORT).show();
    }

    private void copyToClip(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik-linkcheck", s));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == 7361) {
            // 给了权限就重建一次，把那行「没给通知权限」的提示撤掉
            try { recreate(); } catch (Throwable ignored) {}
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
