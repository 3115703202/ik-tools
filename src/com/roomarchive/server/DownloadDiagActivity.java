package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.roomarchive.server.netdisk.DownloadSource;

import org.json.JSONObject;

import java.util.Locale;

/**
 * 直链诊断（v5.5.136）：贴一个下不动的下载链接，一步一步告诉你卡在哪——
 * 是从第几跳开始跳歪了、被 403 拦了、还是服务器压根不支持分段。
 * 结果可以整段复制发人，不用再靠猜。
 */
public class DownloadDiagActivity extends BaseActivity {

    private EditText input;
    private TextView result;
    private Button run;
    private Button dl;
    private BrowserDownloadBridge.Info lastInfo;
    private String lastRaw = "";

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        Tools.applyStatusBar(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        root.setBackground(Tools.bgWithGlow(this));
        root.addView(Tools.pageTitle(this, I18n.t(getApplicationContext(), "直链诊断")));

        TextView hint = new TextView(this);
        hint.setText(I18n.t(getApplicationContext(), "贴一个下不动的下载链接。会按真实下载的方式走一遍：跟随跳转、带上 Referer 和 Cookie、")
                + I18n.t(getApplicationContext(), "看服务器给不给分段，然后把每一步摊开写清楚。"));
        hint.setTextSize(12);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setPadding(0, dp(6), 0, dp(12));
        root.addView(hint);

        input = new EditText(this);
        input.setHint(I18n.t(getApplicationContext(), "https://…/down.php?id=… 或 .apk 直链"));
        input.setTextSize(13);
        input.setTextColor(Tools.textColor(this));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setMinLines(2);
        input.setBackground(Tools.liquidGlassCard(this, 12));
        input.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(input, new LinearLayout.LayoutParams(-1, -2));

        run = new Button(this);
        run.setText(I18n.t(getApplicationContext(), "开始诊断"));
        run.setAllCaps(false);
        run.setTextSize(14);
        run.setTextColor(0xFFFFFFFF);
        run.setBackgroundColor(Tools.accentColor(this));
        run.setOnClickListener(v -> start());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(44));
        rlp.topMargin = dp(12);
        root.addView(run, rlp);

        dl = new Button(this);
        dl.setText(I18n.t(getApplicationContext(), "用这条直链加速下载"));
        dl.setAllCaps(false);
        dl.setTextSize(14);
        dl.setTextColor(0xFF10141C);
        dl.setBackgroundColor(Tools.accentColor(this));
        dl.setVisibility(View.GONE);
        dl.setOnClickListener(v -> download());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, dp(44));
        dlp.topMargin = dp(8);
        root.addView(dl, dlp);

        Button copy = new Button(this);
        copy.setText(I18n.t(getApplicationContext(), "复制诊断结果"));
        copy.setAllCaps(false);
        copy.setTextSize(13);
        copy.setTextColor(Tools.accentColor(this));
        copy.setBackground(Tools.liquidGlassCard(this, 12));
        copy.setOnClickListener(v -> copy());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(40));
        clp.topMargin = dp(8);
        root.addView(copy, clp);

        result = new TextView(this);
        result.setTextSize(12);
        result.setTextColor(Tools.textColor(this));
        result.setTextIsSelectable(true);
        result.setLineSpacing(dp(3), 1f);
        result.setPadding(dp(12), dp(12), dp(12), dp(12));
        result.setBackground(Tools.liquidGlassCard(this, 12));
        result.setText(I18n.t(getApplicationContext(), "结果会显示在这里。"));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(14);
        root.addView(result, tlp);

        sv.addView(root);
        setContentView(sv);

        String pre = getIntent() == null ? null : getIntent().getStringExtra("url");
        if (pre != null && !pre.isEmpty()) {
            input.setText(pre);
            start();
        }
    }

    private void start() {
        final String raw = input.getText() == null ? "" : input.getText().toString().trim();
        if (raw.isEmpty()) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "先贴一个链接"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "只支持 http/https 链接"), Toast.LENGTH_SHORT).show();
            return;
        }
        run.setEnabled(false);
        result.setText(I18n.t(getApplicationContext(), "正在走一遍真实下载流程…\n") + raw);
        new Thread(() -> {
            final StringBuilder sb = new StringBuilder();
            sb.append(I18n.t(getApplicationContext(), "诊断对象：")).append(raw).append("\n");
            long t0 = System.currentTimeMillis();
            String cookie = BrowserDownloadBridge.safeCookie(raw);
            sb.append("Cookie：").append(cookie == null || cookie.isEmpty() ? I18n.t(getApplicationContext(), "无（这个域名没有登录态）") : I18n.t(getApplicationContext(), "有，已带上"))
                    .append("\n\n");

            BrowserDownloadBridge.Info info =
                    BrowserDownloadBridge.resolveFresh(raw, null, null, cookie);
            long cost = System.currentTimeMillis() - t0;

            sb.append(I18n.t(getApplicationContext(), "— 跳转过程 —\n"));
            if (info != null && !info.chain.isEmpty()) {
                for (String line : info.chain) sb.append(line).append("\n");
            } else {
                sb.append(I18n.t(getApplicationContext(), "没有任何响应（连接就被掐了）\n"));
            }
            sb.append(I18n.t(getApplicationContext(), "\n— 结论 —\n"));
            if (info == null || info.url == null) {
                String why = info == null ? I18n.t(getApplicationContext(), "未知错误") : info.error;
                sb.append(I18n.t(getApplicationContext(), "抓不到：")).append(why == null ? I18n.t(getApplicationContext(), "未知") : why).append("\n");
                sb.append(suggest(why));
            } else {
                sb.append(I18n.t(getApplicationContext(), "能抓，真直链已拿到\n"));
                sb.append(I18n.t(getApplicationContext(), "文件名：")).append(info.name == null ? I18n.t(getApplicationContext(), "（服务器没给）") : info.name).append("\n");
                sb.append(I18n.t(getApplicationContext(), "大小：")).append(info.size > 0
                        ? String.format(Locale.US, "%.2f MB", info.size / 1048576.0) : I18n.t(getApplicationContext(), "未知")).append("\n");
                sb.append(I18n.t(getApplicationContext(), "能否多线程：")).append(info.ranged ? I18n.t(getApplicationContext(), "能，会分段并发拉") : I18n.t(getApplicationContext(), "不能，只能单连接")).append("\n");
                sb.append(I18n.t(getApplicationContext(), "跳转次数：")).append(info.hops).append(I18n.t(getApplicationContext(), "，耗时 ")).append(cost).append(" ms\n");
                if (!info.ranged) {
                    sb.append(I18n.t(getApplicationContext(), "\n说明：服务器没给 Accept-Ranges，或者长度不明。强开多线程只会反复失败，")
                            + I18n.t(getApplicationContext(), "所以 IK 会老实单连接，这不是没提速，是对方不让。\n"));
                } else {
                    sb.append(I18n.t(getApplicationContext(), "\n下面那个按钮可以直接拿这条真直链开始加速下载，不用再回原页面点一次。\n"));
                }
            }
            final BrowserDownloadBridge.Info ok = info;
            final String text = sb.toString();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                run.setEnabled(true);
                result.setText(text);
                if (ok != null && ok.url != null) {
                    lastInfo = ok;
                    lastRaw = raw;
                    dl.setVisibility(View.VISIBLE);
                } else {
                    lastInfo = null;
                    dl.setVisibility(View.GONE);
                }
            });
        }, "ik-diag").start();
    }

    /** 诊断已经拿到真直链，就别让人再回原页面折腾一遍，直接丢给分片内核。 */
    private void download() {
        BrowserDownloadBridge.Info info = lastInfo;
        if (info == null || info.url == null) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "还没有抓到可用的直链"), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            DownloadSource src = new DownloadSource();
            src.url = info.url;
            String name = info.name;
            if (name == null || name.trim().isEmpty()) {
                name = "下载文件_" + System.currentTimeMillis();
            }
            src.fileName = name;
            src.size = info.size;
            src.referer = lastRaw;
            src.cookie = BrowserDownloadBridge.safeCookie(info.url);
            src.kernel = info.ranged ? DownloadKernel.IK : DownloadKernel.COMPAT;
            src.connections = info.ranged ? DownloadTuning.getConnections(this) : 1;
            JSONObject ref = new JSONObject();
            ref.put("platform", "browser");
            ref.put("url", lastRaw);
            ref.put("page", lastRaw);
            src.refreshRef = ref.toString();

            PanDownloader.start(this, src, "browser", new PanDownloader.Listener() {
                @Override public void onStart(String n, long total) {
                    Toast.makeText(DownloadDiagActivity.this, I18n.t(getApplicationContext(), "开始下载：") + n, Toast.LENGTH_SHORT).show();
                }
                @Override public void onProgress(String n, int percent, long done, long total) {}
                @Override public void onDone(java.io.File f) {
                    Toast.makeText(DownloadDiagActivity.this, I18n.t(getApplicationContext(), "下载完成：") + f.getName(), Toast.LENGTH_LONG).show();
                }
                @Override public void onError(String msg) {
                    Toast.makeText(DownloadDiagActivity.this, I18n.t(getApplicationContext(), "下载失败：") + msg, Toast.LENGTH_LONG).show();
                }
            });
            startActivity(new Intent(this, DownloadActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t(getApplicationContext(), "起不来下载任务：") + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private String suggest(String why) {
        String w = why == null ? "" : why;
        if (w.contains("403") || w.contains("401")) {
            return I18n.t(getApplicationContext(), "建议：这条链按 Referer 和 UA 判了防盗链（IK 已经试过不带 Referer、只带站点根、换 UA）。\n")
                    + I18n.t(getApplicationContext(), "要么先在浏览器里把下载页打开、等页面里的倒计时走完再点；要么这个站要求登录，")
                    + I18n.t(getApplicationContext(), "在内置浏览器里登录后再诊断一次（登录态是按域名带过去的）。\n");
        }
        if (w.contains("404")) {
            return I18n.t(getApplicationContext(), "建议：链接本身已经失效（服务器说没这个文件）。回原页面重新取一次地址。\n");
        }
        if (w.contains(I18n.t(getApplicationContext(), "超时")) || w.contains(I18n.t(getApplicationContext(), "解析失败"))) {
            return I18n.t(getApplicationContext(), "建议：网络到不了这个域名。换个网络（Wi-Fi/流量）再试，或者确认域名没被拦。\n");
        }
        if (w.contains(I18n.t(getApplicationContext(), "跳转太多"))) {
            return I18n.t(getApplicationContext(), "建议：这个站用无限跳转做防护，正常浏览器也进不去。\n");
        }
        if (w.contains(I18n.t(getApplicationContext(), "明文"))) {
            return I18n.t(getApplicationContext(), "建议：这是 http 站点被系统拦了，换成 https 地址再试。\n");
        }
        return I18n.t(getApplicationContext(), "建议：把这段结果发给开发者，按跳转过程和状态码定位。\n");
    }

    private void copy() {
        CharSequence t = result.getText();
        if (t == null || t.length() == 0) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("diag", t.toString()));
        Toast.makeText(this, I18n.t(getApplicationContext(), "已复制，可以直接发出去"), Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) { return Math.round(getResources().getDisplayMetrics().density * v); }
}
