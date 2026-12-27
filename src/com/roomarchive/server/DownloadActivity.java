package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

/**
 * 下载中心：队列化下载（并发 2）、断点续传、暂停/继续/取消、
 * 仅 Wi-Fi、镜像重试、前台通知、灵动岛进度、文件管理与历史。
 */
public class DownloadActivity extends BaseActivity {

    static class Plugin {
        String name, desc, fileName;
        String[] urls;

        Plugin(String n, String d, String f, String... u) {
            name = n;
            desc = d;
            urls = u;
            fileName = f;
        }
    }

    private static final String PREF = "ik_download";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    private LinearLayout listRoot, taskBox, panBox, fileBox, historyBox;
    /** 5.6.95：任务多了以后，「只看失败的」比在一长串里找红字快得多。 */
    private int taskFilter = 0;
    /** 5.6.97：已下载文件按时间（0）/ 大小（1）排，文件一多「哪个占地方」要先看出来。 */
    private int fileSort = 0;
    private LinearLayout taskChipRow, fileSortRow;
    private TextView fileStat;
    private TextView spaceView, latestHint;
    private volatile boolean destroyed;

    // 5.5.142：任务列表增量刷新用的缓存。
    // 之前每次进度回调都 removeAllViews 重建整列，一秒一次，队列长了会一直闪、一直重新测量。
    private String taskSig = "";
    private final java.util.HashMap<Integer, TextView> taskInfoViews = new java.util.HashMap<>();
    private final java.util.HashSet<Integer> taskLastIds = new java.util.HashSet<>();
    private String panSig = "";
    private final java.util.HashMap<Long, TextView> panInfoViews = new java.util.HashMap<>();
    private final java.util.HashSet<Long> panLastIds = new java.util.HashSet<>();

    private final Plugin[] plugins = {
            new Plugin(I18n.t("IK工具箱最新版"), I18n.t("App 本体更新包 · 自动取线上最新版，覆盖安装保留数据"), I18n.t("IK工具箱-latest.apk"),
                    Links.APK_LATEST),
            new Plugin(I18n.t("穿透内核"), I18n.t("内网穿透必需 · cloudflared + frpc · 约 14MB"), "kernel.zip",
                    Links.TUNNEL),
    };

    static class AiModel {
        String file, title, desc, hf, mirror;

        AiModel(String f, String t, String d, String repo) {
            file = f;
            title = t;
            desc = d;
            hf = "https://huggingface.co/" + repo + "/resolve/main/" + f;
            mirror = "https://hf-mirror.com/" + repo + "/resolve/main/" + f;
        }
    }

    private static final int[] TASK_OPTS = {1, 2, 3, 4, 6};
    private static final String[] TASK_NAMES_ZH = {"1 个", "2 个", "3 个", "4 个", "6 个"};

    private static String taskName(int idx) {
        return idx >= 0 && idx < TASK_NAMES_ZH.length ? I18n.t(TASK_NAMES_ZH[idx]) : "";
    }
    private TextView tasksChip;

    /** 下载中心是不是正在屏幕上：在的话就不弹结果通知 */
    public static volatile boolean VISIBLE;

    private final AiModel[] aiModels = {
            new AiModel("qwen2.5-0.5b-instruct-q4_k_m.gguf", "Qwen2.5 0.5B", I18n.t("491 MB · 最快，短答约 1 秒"), "Qwen/Qwen2.5-0.5B-Instruct-GGUF"),
            new AiModel("qwen2.5-1.5b-instruct-q4_k_m.gguf", "Qwen2.5 1.5B", I18n.t("约 1.1 GB · 更聪明，速度稍慢"), "Qwen/Qwen2.5-1.5B-Instruct-GGUF"),
            new AiModel("tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf", "TinyLlama 1.1B", I18n.t("约 669 MB · 轻量中英文"), "TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF"),
            new AiModel("Llama-3.2-1B-Instruct-Q4_K_M.gguf", "Llama 3.2 1B", I18n.t("约 800 MB · 通用对话"), "bartowski/Llama-3.2-1B-Instruct-GGUF")
    };

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        P0.attach(this, I18n.t("下载中心"));
        sp = getSharedPreferences(PREF, MODE_PRIVATE);
        FileStore.ensurePermission(this);
        Tools.applyStatusBar(this);
        DownloadCenter.init(this);
        // 上次被系统清进程时留下的"假下载中"，先改成可续传的暂停态，避免卡在 0% 还没按钮
        try { PanDownloader.reconcileStale(this); } catch (Throwable ignored) {}
        DownloadCenter.bind(t -> ui.post(this::renderTasks));

        ScrollView sv = new ScrollView(this);
        listRoot = new LinearLayout(this);
        listRoot.setOrientation(LinearLayout.VERTICAL);
        listRoot.setPadding(dp(16), dp(20), dp(16), dp(24));
        listRoot.setBackground(Tools.bgWithGlow(this));
        listRoot.addView(Tools.pageTitle(this, I18n.t("下载与插件")));

        TextView hint = new TextView(this);
        hint.setText("队列下载 · 断点续传 · 后台不中断 · 扩展插件也在这一页");
        hint.setTextSize(12);
        hint.setTextColor(Tools.subTextColor(this));
        hint.setPadding(0, dp(4), 0, dp(6));
        listRoot.addView(hint);

        TextView diag = new TextView(this);
        diag.setText(I18n.t("下不动的链接？点这里做「直链诊断」"));
        diag.setTextSize(12);
        diag.setTextColor(Tools.accentColor(this));
        diag.setPadding(0, dp(2), 0, dp(8));
        diag.setOnClickListener(v -> {
            try { startActivity(new Intent(this, DownloadDiagActivity.class)); }
            catch (Throwable t) { Toast.makeText(this, I18n.t("打不开诊断：") + t.getMessage(), Toast.LENGTH_SHORT).show(); }
        });
        listRoot.addView(diag);

        spaceView = new TextView(this);
        spaceView.setTextSize(11);
        spaceView.setTextColor(Tools.subTextColor(this));
        spaceView.setPadding(0, 0, 0, dp(10));
        listRoot.addView(spaceView);
        refreshSpace();

        final TextView limitChip = new TextView(this);
        limitChip.setTextSize(12);
        limitChip.setTextColor(Tools.accentColor(this));
        limitChip.setPadding(0, 0, 0, dp(10));
        final int[] opts = {0, 512, 1024, 3072, 5120};
        final String[] names = {I18n.t("不限速"), "512 KB/s", "1 MB/s", "3 MB/s", "5 MB/s"};
        final int[] cur = new int[]{0};
        for (int i = 0; i < opts.length; i++) {
            if (opts[i] == DownloadCenter.limitKbps) cur[0] = i;
        }
        limitChip.setText("限速：" + names[cur[0]] + I18n.t("（点一下切换）"));
        limitChip.setOnClickListener(v -> {
            cur[0] = (cur[0] + 1) % opts.length;
            DownloadCenter.setLimitKbps(this, opts[cur[0]]);
            limitChip.setText("限速：" + names[cur[0]] + I18n.t("（点一下切换）"));
        });
        listRoot.addView(limitChip);

        // 同时下载几个任务：连点一堆下载时，多的排队，避免每个都掉速
        tasksChip = new TextView(this);
        tasksChip.setTextSize(12);
        tasksChip.setTextColor(Tools.accentColor(this));
        tasksChip.setPadding(0, 0, 0, dp(10));
        final int[] taskOpts = {1, 2, 3, 4, 6};
        final int[] taskCur = {DownloadTuning.getConcurrentTasks(this)};
        final String[] taskNames = {I18n.t("1 个"), I18n.t("2 个"), I18n.t("3 个"), I18n.t("4 个"), I18n.t("6 个")};
        final Runnable paintTasks = () -> {
            int idx = 0;
            for (int i = 0; i < taskOpts.length; i++) if (taskOpts[i] == taskCur[0]) idx = i;
            String extra = PanDownloader.waitingCount() > 0 ? I18n.t(" · 排队 ") + PanDownloader.waitingCount() + I18n.t(" 个") : "";
            tasksChip.setText(I18n.t("同时下载：") + taskNames[idx] + extra + I18n.t("（点一下切换，多的排队）"));
        };
        paintTasks.run();
        tasksChip.setOnClickListener(v -> {
            int idx = 0;
            for (int i = 0; i < taskOpts.length; i++) if (taskOpts[i] == taskCur[0]) idx = i;
            idx = (idx + 1) % taskOpts.length;
            taskCur[0] = taskOpts[idx];
            DownloadTuning.setConcurrentTasks(this, taskCur[0]);
            paintTasks.run();
            renderTasks();
        });
        listRoot.addView(tasksChip);

        final TextView kernelChip = new TextView(this);
        kernelChip.setTextSize(12);
        kernelChip.setTextColor(Tools.accentColor(this));
        kernelChip.setPadding(0, 0, 0, dp(10));
        final String[] kernel = {DownloadKernel.get(this)};
        kernelChip.setText("下载内核：" + DownloadKernel.label(kernel[0]) + I18n.t("（点一下切换，仅影响新任务）"));
        kernelChip.setOnClickListener(v -> {
            final String[] labels = {I18n.t("IK 分片（推荐）"), I18n.t("兼容单线程")};
            final String[] values = {DownloadKernel.IK, DownloadKernel.COMPAT};
            int checked = DownloadKernel.COMPAT.equals(kernel[0]) ? 1 : 0;
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("选择下载内核"))
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        kernel[0] = values[which];
                        DownloadKernel.set(this, kernel[0]);
                        kernelChip.setText("下载内核：" + DownloadKernel.label(kernel[0]) + I18n.t("（点一下切换，仅影响新任务）"));
                        d.dismiss();
                    })
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
        });
        listRoot.addView(kernelChip);

        // 智能分片：按文件大小自动定分片粒度，小包也能切够片把并发喂满
        final TextView smartChip = new TextView(this);
        smartChip.setTextSize(12);
        smartChip.setTextColor(Tools.accentColor(this));
        smartChip.setPadding(0, 0, 0, dp(10));
        final Runnable paintSmart = () -> smartChip.setText(
                I18n.t("智能分片：") + (DownloadTuning.isSmart(this) ? I18n.t("开（按大小自动定分片）") : I18n.t("关（固定 4MB）"))
                        + I18n.t("（点一下切换，仅影响新任务）"));
        paintSmart.run();
        smartChip.setOnClickListener(v -> {
            DownloadTuning.setSmart(this, !DownloadTuning.isSmart(this));
            paintSmart.run();
            Toast.makeText(this, DownloadTuning.isSmart(this)
                    ? I18n.t("已开智能分片：8MB 以下切 1MB、64MB 以下切 2MB，片数够才能喂满线程")
                    : I18n.t("已关智能分片：所有文件固定 4MB 一片"), Toast.LENGTH_SHORT).show();
        });
        listRoot.addView(smartChip);

        final TextView meteredChip = new TextView(this);
        meteredChip.setTextSize(12);
        meteredChip.setTextColor(Tools.accentColor(this));
        meteredChip.setPadding(0, 0, 0, dp(10));
        final Runnable paintMetered = () -> meteredChip.setText(
                I18n.t("切到移动数据：") + (DownloadTuning.isPauseOnMetered(this) ? I18n.t("自动暂停") : I18n.t("继续下"))
                        + I18n.t("（点一下切换，只对大文件生效）"));
        paintMetered.run();
        meteredChip.setOnClickListener(v -> {
            DownloadTuning.setPauseOnMetered(this, !DownloadTuning.isPauseOnMetered(this));
            paintMetered.run();
            toast(DownloadTuning.isPauseOnMetered(this)
                    ? I18n.t("已开：下载中 Wi-Fi 断了，超过 5MB 的任务先停住，不烧流量")
                    : I18n.t("已关：切到移动数据也照下，注意流量"));
        });
        listRoot.addView(meteredChip);

        LinearLayout bulkRow = new LinearLayout(this);
        bulkRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView pauseAll = new TextView(this);
        pauseAll.setText(I18n.t("全部暂停"));
        pauseAll.setTextSize(12);
        pauseAll.setTextColor(Tools.accentColor(this));
        pauseAll.setPadding(0, 0, dp(18), dp(10));
        pauseAll.setOnClickListener(v -> {
            int n = 0;
            for (DownloadTaskStore.Task t : DownloadTaskStore.get(this).list()) {
                if (t.status == DownloadTaskStore.STATUS_RUNNING
                        || t.status == DownloadTaskStore.STATUS_QUEUED) {
                    PanDownloader.pause(t.id);
                    n++;
                }
            }
            toast(n > 0 ? I18n.t("已暂停 ") + n + I18n.t(" 个任务，点继续能接着下") : I18n.t("现在没有在下的任务"));
            ui.postDelayed(this::renderPanTasks, 250);
        });
        bulkRow.addView(pauseAll);

        TextView resumeAll = new TextView(this);
        resumeAll.setText(I18n.t("全部继续"));
        resumeAll.setTextSize(12);
        resumeAll.setTextColor(Tools.accentColor(this));
        resumeAll.setPadding(0, 0, dp(18), dp(10));
        resumeAll.setOnClickListener(v -> {
            int n = 0;
            for (DownloadTaskStore.Task t : DownloadTaskStore.get(this).list()) {
                if (t.status == DownloadTaskStore.STATUS_PAUSED
                        || t.status == DownloadTaskStore.STATUS_FAILED) {
                    PanDownloader.resume(this, t.id, panListener);
                    n++;
                }
            }
            toast(n > 0 ? I18n.t("已让 ") + n + I18n.t(" 个任务接着下，多的会排队") : I18n.t("没有需要继续的任务"));
            ui.postDelayed(this::renderPanTasks, 350);
        });
        bulkRow.addView(resumeAll);
        listRoot.addView(bulkRow);

        section(I18n.t("插件与更新"));
        listRoot.addView(smallAction(I18n.t("打开插件中心 · 管理全部扩展包"), () -> {
            try { startActivity(new Intent(this, PluginCenterActivity.class)); }
            catch (Throwable t) { Toast.makeText(this, I18n.t("打不开插件中心：") + t.getMessage(), Toast.LENGTH_SHORT).show(); }
        }));
        for (Plugin p : plugins) addPluginCard(p);

        section(I18n.t("本地 AI 模型"));
        for (AiModel m : aiModels) addAiModelCard(m);

        section(I18n.t("下载队列"));
        taskChipRow = new LinearLayout(this);
        taskChipRow.setOrientation(LinearLayout.HORIZONTAL);
        taskChipRow.setPadding(0, 0, 0, dp(6));
        listRoot.addView(taskChipRow);
        buildTaskChips();
        taskBox = new LinearLayout(this);
        taskBox.setOrientation(LinearLayout.VERTICAL);
        listRoot.addView(taskBox);
        TextView clear = smallAction(I18n.t("清空已完成 / 失败任务"), () -> {
            DownloadCenter.clearFinished();
            DownloadTaskStore.get(this).clearFinished();
            renderTasks();
        });
        listRoot.addView(clear);
        renderTasks();

        section(I18n.t("网盘下载任务"));
        panBox = new LinearLayout(this);
        panBox.setOrientation(LinearLayout.VERTICAL);
        listRoot.addView(panBox);
        renderPanTasks();

        section(I18n.t("下载设置"));
        TextView wifi = sw(I18n.t("仅在 Wi-Fi 下下载"), sp.getBoolean("wifi_only", false), v ->
                sp.edit().putBoolean("wifi_only", !sp.getBoolean("wifi_only", false)).apply());
        listRoot.addView(wifi);

        EditText urlInput = new EditText(this);
        urlInput.setHint("粘贴直链 https://…");
        urlInput.setTextSize(13);
        urlInput.setTextColor(Tools.textColor(this));
        urlInput.setHintTextColor(Tools.subTextColor(this));
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setBackground(Tools.liquidGlassCard(this, 12));
        urlInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-1, -2);
        ulp.topMargin = dp(8);
        listRoot.addView(urlInput, ulp);
        listRoot.addView(smallAction(I18n.t("下载这个直链"), () -> {
            String u = urlInput.getText().toString().trim();
            if (!u.startsWith("http")) { toast(I18n.t("请输入 http(s) 链接")); return; }
            String name = u.substring(u.lastIndexOf('/') + 1);
            if (name.isEmpty() || !name.contains(".")) name = "file_" + System.currentTimeMillis();
            File dir = new File(FileStore.outDir(this), I18n.t("下载"));
            dir.mkdirs();
            if (dir.getUsableSpace() > 0 && dir.getUsableSpace() < 50L * 1024 * 1024) {
                P0.action(I18n.t("下载中心"), I18n.t("加入失败"), I18n.t("剩余空间不足"));
                toast(I18n.t("剩余空间不足 50MB，先清理再下载"));
                return;
            }
            DownloadCenter.enqueue(this, name, new File(dir, name), u);
            P0.action(I18n.t("下载中心"), I18n.t("加入直链"), name + " · " + u);
            urlInput.setText("");
            renderTasks();
        }));

        section(I18n.t("已下载文件"));
        fileStat = new TextView(this);
        fileStat.setTextSize(11.5f);
        fileStat.setTextColor(Tools.subTextColor(this));
        fileStat.setPadding(0, 0, 0, dp(6));
        listRoot.addView(fileStat);
        fileSortRow = new LinearLayout(this);
        fileSortRow.setOrientation(LinearLayout.HORIZONTAL);
        fileSortRow.setPadding(0, 0, 0, dp(4));
        listRoot.addView(fileSortRow);
        buildFileSortChips();
        fileBox = new LinearLayout(this);
        fileBox.setOrientation(LinearLayout.VERTICAL);
        listRoot.addView(fileBox);
        refreshFiles();

        section(I18n.t("下载历史"));
        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        listRoot.addView(historyBox);
        refreshHistory();

        sv.addView(listRoot);
        setContentView(sv);
        refreshLatestApkUrl();
    }

    private void buildTaskChips() {
        if (taskChipRow == null) return;
        taskChipRow.removeAllViews();
        String[] names = {I18n.t("全部"), I18n.t("进行中"), I18n.t("失败"), I18n.t("已完成")};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(names[i]);
            c.setTextSize(11);
            c.setSingleLine(true);
            c.setGravity(Gravity.CENTER);
            c.setPadding(dp(12), dp(6), dp(12), dp(6));
            c.setTextColor(idx == taskFilter ? 0xFFFFFFFF : Tools.subTextColor(this));
            c.setBackground(Tools.pillButton(this, 28, idx == taskFilter));
            c.setClickable(true);
            c.setOnClickListener(v -> {
                taskFilter = idx;
                taskSig = null;
                buildTaskChips();
                renderTasks();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            c.setLayoutParams(lp);
            taskChipRow.addView(c);
        }
    }

    /** 失败的多是自己能恢复的（网络抖、链接过期没变）；原样重排一遍比让用户重贴链接省事。 */
    private void retryFailed() {
        java.util.List<DownloadCenter.Task> bad = new java.util.ArrayList<>();
        for (DownloadCenter.Task t : DownloadCenter.tasks()) if (t.error != null) bad.add(t);
        if (bad.isEmpty()) {
            toast(I18n.t("没有失败的任务"));
            return;
        }
        int n = 0;
        for (DownloadCenter.Task t : bad) {
            try {
                if (t.urls == null || t.urls.length == 0 || t.dest == null) continue;
                DownloadCenter.enqueue(this, t.name, t.dest, t.urls);
                DownloadCenter.cancel(t);
                n++;
            } catch (Throwable ignored) {}
        }
        P0.action(I18n.t("下载中心"), I18n.t("重试失败"), n + I18n.t(" 个"));
        toast(n > 0 ? I18n.t("已重新排队 ") + n + I18n.t(" 个") : I18n.t("这些任务缺少原始链接，没法自动重试"));
        taskSig = null;
        renderTasks();
    }

    private void section(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.textColor(this));
        t.setPadding(0, dp(22), 0, dp(8));
        listRoot.addView(t);
    }

    private TextView smallAction(String text, Runnable r) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Tools.accentColor(this));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(10), dp(10), dp(10));
        tv.setBackground(Tools.liquidGlassCard(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> r.run());
        return tv;
    }

    private TextView sw(String text, boolean init, View.OnClickListener flip) {
        TextView tv = new TextView(this);
        tv.setText((init ? "☑ " : "☐ ") + text);
        tv.setTextSize(13);
        tv.setTextColor(Tools.textColor(this));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(Tools.glassCard(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(4);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            flip.onClick(v);
            boolean now = !tv.getText().toString().startsWith("☑");
            tv.setText((now ? "☑ " : "☐ ") + text);
        });
        return tv;
    }

    private void refreshSpace() {
        try {
            StatFs fs = new StatFs(FileStore.outDir(this).getAbsolutePath());
            long free = fs.getAvailableBytes();
            spaceView.setText(String.format(Locale.US, I18n.t("剩余空间 %.1f GB · 下载前会自动检查"), free / 1e9));
        } catch (Throwable ignored) {}
    }

    private void refreshLatestApkUrl() {
        new Thread(() -> {
            try {
                String url = null;
                // 优先读官网首页的 IK-OTA 标记，再退回 version.txt；两者任一可用即可。
                for (String source : new String[]{
                        "https://3115703202.github.io/ik-tools/",
                        "https://3115703202.github.io/ik-tools/version.txt"}) {
                    try {
                        java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                                new java.net.URL(source).openConnection();
                        c.setConnectTimeout(6000);
                        c.setReadTimeout(6000);
                        c.setRequestProperty("User-Agent", "IKToolbox/5.5.3");
                        if (c.getResponseCode() != 200) continue;
                        StringBuilder body = new StringBuilder();
                        String line;
                        try (java.io.BufferedReader br = new java.io.BufferedReader(
                                new java.io.InputStreamReader(c.getInputStream(), "UTF-8"))) {
                            while ((line = br.readLine()) != null) body.append(line).append('\n');
                        }
                        String text = body.toString();
                        int ota = text.indexOf("IK-OTA:");
                        int at = ota >= 0 ? text.indexOf("URL=", ota) : text.indexOf("URL=");
                        if (at >= 0) {
                            int end = at + 4;
                            while (end < text.length()
                                    && "| \n\r\"'".indexOf(text.charAt(end)) < 0) end++;
                            String u = text.substring(at + 4, end).trim();
                            if (u.startsWith("https://")) {
                                url = u;
                                break;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (url != null) plugins[0].urls = new String[]{url};
            } catch (Throwable ignored) {
            }
        }).start();
    }

    private void addPluginCard(Plugin p) {
        LinearLayout card = card();
        TextView name = new TextView(this);
        name.setText(p.name);
        name.setTextSize(15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Tools.textColor(this));
        card.addView(name);

        TextView desc = new TextView(this);
        desc.setText(p.desc);
        desc.setTextSize(12);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setPadding(0, dp(3), 0, dp(8));
        card.addView(desc);

        final TextView status = new TextView(this);
        status.setTextSize(11);
        status.setTextColor(Tools.accentColor(this));
        card.addView(status);

        final TextView btn = new TextView(this);
        btn.setTextSize(13);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(10), 0, dp(10));
        btn.setTextColor(android.graphics.Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        btn.setLayoutParams(lp);

        File dest = new File(new File(FileStore.outDir(this), I18n.t("下载")), p.fileName);
        final DownloadCenter.Task[] taskRef = new DownloadCenter.Task[1];

        Runnable refreshBtn = () -> {
            DownloadCenter.Task t = taskRef[0];
            if (dest.exists() && dest.length() > 1024 && (t == null || !t.finished)) {
                btn.setText(p.fileName.endsWith(".zip") ? I18n.t("已下载 · 点击安装内核") : I18n.t("已下载 · 点击打开"));
                btn.setBackground(Tools.pillButton(this, 44, false));
                btn.setOnClickListener(v -> {
                    if (p.fileName.endsWith(".zip")) installKernel(dest);
                    else openFile(dest);
                });
                status.setText("本地已有安装包");
                return;
            }
            if (t == null) {
                btn.setText("下载");
                btn.setBackground(Tools.pillButton(this, 44, true));
                btn.setOnClickListener(v -> {
                    taskRef[0] = DownloadCenter.enqueue(this, p.fileName, dest, p.urls);
                    status.setText("已加入队列");
                    ui.postDelayed(this::renderTasks, 200);
                });
                status.setText("");
            } else if (t.finished) {
                btn.setText(p.fileName.endsWith(".zip") ? I18n.t("已下载 · 点击安装内核") : I18n.t("已下载 · 点击打开"));
                btn.setBackground(Tools.pillButton(this, 44, false));
                btn.setOnClickListener(v -> {
                    if (p.fileName.endsWith(".zip")) installKernel(dest);
                    else openFile(dest);
                });
                status.setText("下载完成");
            } else if (t.error != null) {
                btn.setText("重试");
                btn.setBackground(Tools.pillButton(this, 44, true));
                btn.setOnClickListener(v -> {
                    t.error = null;
                    taskRef[0] = DownloadCenter.enqueue(this, p.fileName, dest, p.urls);
                });
                status.setText("失败：" + friendlyError(t.error));
            } else {
                btn.setText(t.paused ? I18n.t("继续下载") : I18n.t("暂停"));
                btn.setBackground(Tools.pillButton(this, 44, false));
                btn.setOnClickListener(v -> {
                    DownloadCenter.pause(t);
                    ui.postDelayed(this::renderTasks, 100);
                });
                status.setText(t.display());
            }
        };

        taskBox = taskBox == null ? new LinearLayout(this) : taskBox;
        card.addView(btn);
        listRoot.addView(card);

        // 把按钮状态和队列变化绑在一起：用一个标记对象在 renderTasks 里刷新
        btn.setTag(refreshBtn);
        btnRows.add(new Runnable[]{refreshBtn, () -> {
            for (DownloadCenter.Task t : DownloadCenter.tasks()) {
                if (t.dest.equals(dest)) taskRef[0] = t;
            }
            refreshBtn.run();
        }});
        refreshBtn.run();
    }

    private final java.util.List<Runnable[]> btnRows = new java.util.ArrayList<>();

    private void addAiModelCard(AiModel m) {
        LinearLayout card = card();
        TextView name = new TextView(this);
        name.setText("本地 AI · " + m.title);
        name.setTextSize(15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Tools.textColor(this));
        card.addView(name);

        TextView desc = new TextView(this);
        desc.setText(m.desc + I18n.t(" · 断点续传 / 双镜像"));
        desc.setTextSize(12);
        desc.setTextColor(Tools.subTextColor(this));
        desc.setPadding(0, dp(3), 0, dp(8));
        card.addView(desc);

        final TextView status = new TextView(this);
        status.setTextSize(11);
        status.setTextColor(Tools.accentColor(this));
        card.addView(status);

        final TextView btn = new TextView(this);
        btn.setTextSize(13);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(10), 0, dp(10));
        btn.setTextColor(android.graphics.Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        btn.setLayoutParams(lp);

        File dir = new File(FileStore.outDir(this), "models");
        dir.mkdirs();
        File dest = new File(dir, m.file);
        final DownloadCenter.Task[] taskRef = new DownloadCenter.Task[1];

        Runnable refreshBtn = () -> {
            DownloadCenter.Task t = taskRef[0];
            if (dest.exists() && dest.length() > 100_000_000L) {
                btn.setText("已下载 · 打开本地 AI");
                btn.setBackground(Tools.pillButton(this, 44, false));
                btn.setOnClickListener(v -> startActivity(new Intent(this, LocalAiActivity.class)));
                status.setText(String.format(Locale.US, "%.0f MB", dest.length() / 1e6));
                return;
            }
            if (t == null) {
                btn.setText("下载模型 · " + m.desc.split(" · ")[0]);
                btn.setBackground(Tools.pillButton(this, 44, true));
                btn.setOnClickListener(v -> {
                    taskRef[0] = DownloadCenter.enqueue(this, m.file, dest, m.hf, m.mirror);
                    ui.postDelayed(this::renderTasks, 200);
                });
                status.setText("");
            } else if (t.finished) {
                btn.setText("已下载 · 打开本地 AI");
                btn.setBackground(Tools.pillButton(this, 44, false));
                btn.setOnClickListener(v -> startActivity(new Intent(this, LocalAiActivity.class)));
                status.setText("模型就绪，可离线对话");
            } else if (t.error != null) {
                btn.setText("重试（已换镜像）");
                btn.setBackground(Tools.pillButton(this, 44, true));
                btn.setOnClickListener(v -> {
                    t.error = null;
                    taskRef[0] = DownloadCenter.enqueue(this, m.file, dest, m.hf, m.mirror);
                });
                status.setText("失败：" + friendlyError(t.error));
            } else {
                btn.setText(t.paused ? I18n.t("继续下载") : I18n.t("暂停"));
                btn.setBackground(Tools.pillButton(this, 44, false));
                btn.setOnClickListener(v -> {
                    DownloadCenter.pause(t);
                    ui.postDelayed(this::renderTasks, 100);
                });
                status.setText(t.display());
            }
        };

        card.addView(btn);
        listRoot.addView(card);
        btnRows.add(new Runnable[]{refreshBtn, () -> {
            for (DownloadCenter.Task t : DownloadCenter.tasks()) {
                if (t.dest.equals(dest)) taskRef[0] = t;
            }
            refreshBtn.run();
        }});
        refreshBtn.run();
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    /** 队列与卡片按钮统一刷新；只重建队列块，不整页重建 */
    private void renderTasks() {
        if (destroyed) return;
        try {
            if (tasksChip != null) {
                int idx = 0;
                for (int i = 0; i < TASK_OPTS.length; i++) if (TASK_OPTS[i] == DownloadTuning.getConcurrentTasks(this)) idx = i;
                int wait = PanDownloader.waitingCount();
                tasksChip.setText(I18n.t("同时下载：") + taskName(idx) + (wait > 0 ? I18n.t(" · 排队 ") + wait + " 个" : "")
                        + I18n.t("（点一下切换，多的排队）"));
            }
        } catch (Throwable ignored) {}
        renderPanTasks();
        if (taskBox == null) return;
        for (Runnable[] r : btnRows) {
            try { r[1].run(); } catch (Throwable ignored) {}
        }
        // 5.5.142：只有"任务集合或状态变了"才重建整列。
        // 纯进度回调（一秒好几次）只刷新对应行的文字，避免整列反复 remove/add 造成闪烁与重排。
        StringBuilder sigb = new StringBuilder();
        for (DownloadCenter.Task t : DownloadCenter.tasks()) {
            sigb.append(t.id).append(':').append(t.status)
                    .append(t.paused ? 'p' : '-')
                    .append(t.finished ? 'f' : '-')
                    .append(t.error != null ? 'e' : '-')
                    .append('|');
        }
        String sig = sigb.toString();
        if (sig.equals(taskSig) && !taskInfoViews.isEmpty()) {
            for (DownloadCenter.Task t : DownloadCenter.tasks()) {
                TextView v = taskInfoViews.get(t.id);
                if (v != null) v.setText(t.display());
            }
            return;
        }
        // 5.6.95：先按状态筛一遍再画；筛选切换时不改集合，因此要手动清签名强制重建
        java.util.List<DownloadCenter.Task> vis = new java.util.ArrayList<>();
        int failN = 0;
        for (DownloadCenter.Task t : DownloadCenter.tasks()) {
            if (t.error != null) failN++;
            boolean keep = taskFilter == 0
                    || (taskFilter == 1 && !t.finished && t.error == null)
                    || (taskFilter == 2 && t.error != null)
                    || (taskFilter == 3 && t.finished);
            if (keep) vis.add(t);
        }
        taskSig = sig;
        taskBox.removeAllViews();
        java.util.HashSet<Integer> aliveIds = new java.util.HashSet<>();
        if (failN > 0 && taskFilter != 3) {
            TextView retry = new TextView(this);
            retry.setText(I18n.t("重试失败的 ") + failN + I18n.t(" 个任务"));
            retry.setTextSize(12);
            retry.setTextColor(Tools.accentColor(this));
            retry.setGravity(Gravity.CENTER);
            retry.setPadding(dp(10), dp(9), dp(10), dp(9));
            retry.setBackground(Tools.liquidGlassCard(this, 12));
            retry.setOnClickListener(v -> retryFailed());
            LinearLayout.LayoutParams rlp95 = new LinearLayout.LayoutParams(-1, -2);
            rlp95.topMargin = dp(4);
            retry.setLayoutParams(rlp95);
            taskBox.addView(retry);
        }
        if (vis.isEmpty()) {
            TextView none = new TextView(this);
            none.setText(taskFilter == 0 ? I18n.t("队列为空") : I18n.t("这一档没有任务"));
            none.setTextSize(11.5f);
            none.setTextColor(Tools.subTextColor(this));
            none.setPadding(dp(4), dp(12), dp(4), dp(12));
            taskBox.addView(none);
            taskInfoViews.clear();
            taskLastIds.clear();
            return;
        }
        if (DownloadCenter.tasks().isEmpty()) {
            taskInfoViews.clear();
            taskLastIds.clear();
            taskBox.addView(Skeleton.empty(this, I18n.t("队列为空"), I18n.t("浏览器抓到的直链、网盘解析的下载都会出现在这里")));
            return;
        }
        for (final DownloadCenter.Task t : vis) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(9), dp(8), dp(9));
            row.setBackground(Tools.glassCard(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(5);
            row.setLayoutParams(lp);

            TextView info = new TextView(this);
            info.setText(t.display());
            info.setTextSize(11);
            info.setTextColor(t.error != null ? 0xFFEF4444 : Tools.textColor(this));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView pause = new TextView(this);
            pause.setText(t.finished || t.error != null ? I18n.t("清") : (t.paused ? I18n.t("继续") : I18n.t("暂停")));
            pause.setTextSize(11);
            pause.setTextColor(Tools.accentColor(this));
            pause.setPadding(dp(8), dp(4), dp(8), dp(4));
            pause.setOnClickListener(v -> {
                if (t.finished || t.error != null) {
                    DownloadCenter.cancel(t);
                } else {
                    DownloadCenter.pause(t);
                }
                renderTasks();
            });
            row.addView(pause);
            // 5.6.98：任务行以前只有「暂停/清」一个动作；想把这个直链发给别人、或者任务名被截断时抄全名，没地方下手
            row.setOnLongClickListener(v -> {
                taskMenu(t);
                return true;
            });
            taskBox.addView(row);
            taskInfoViews.put(t.id, info);
            aliveIds.add(t.id);
            if (!taskLastIds.contains(t.id)) {
                // 新任务进场：淡入 + 上浮 10dp
                row.setAlpha(0f);
                row.setTranslationY(dp(10));
                row.animate().alpha(1f).translationY(0f)
                        .setDuration(UiMotion.CARD)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .start();
            }
        }
        taskLastIds.clear();
        taskLastIds.addAll(aliveIds);
    }

    private final PanDownloader.Listener panListener = new PanDownloader.Listener() {
        @Override public void onStart(String name, long total) { ui.post(DownloadActivity.this::renderPanTasks); }
        @Override public void onProgress(String name, int percent, long done, long total) { ui.post(DownloadActivity.this::renderPanTasks); }
        @Override public void onState(String state) { ui.post(DownloadActivity.this::renderPanTasks); }
        @Override public void onDone(File file) {
            ui.post(() -> { renderPanTasks(); refreshFiles(); toast("下载完成：" + file.getName()); });
        }
        @Override public void onError(String msg) {
            ui.post(() -> { renderPanTasks(); toast("下载失败：" + msg); });
        }
    };

    private final Runnable panTick = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            renderPanTasks();
            ui.postDelayed(this, 1000);
        }
    };

    private void renderPanTasks() {
        if (destroyed || panBox == null) return;
        java.util.List<DownloadTaskStore.Task> list = PanDownloader.tasks();
        // 5.5.142：这条列表以前每秒 removeAllViews 重建一次，进度条会闪、长队列会一直重排。
        // 现在只有任务集合/状态变化才重建，纯进度变化只改那一行的文字。
        StringBuilder sigb = new StringBuilder();
        for (DownloadTaskStore.Task t : list) {
            sigb.append(t.id).append(':').append(t.status).append('|');
        }
        String sig = sigb.toString();
        if (sig.equals(panSig) && !panInfoViews.isEmpty()) {
            for (DownloadTaskStore.Task t : list) {
                TextView v = panInfoViews.get(t.id);
                if (v != null) v.setText(withEta(t));
            }
            return;
        }
        panSig = sig;
        panBox.removeAllViews();
        java.util.HashSet<Long> panAlive = new java.util.HashSet<>();
        if (list.isEmpty()) {
            panInfoViews.clear();
            panLastIds.clear();
            panBox.addView(Skeleton.empty(this, I18n.t("还没有下载任务"), I18n.t("内置浏览器抓到直链、或在网盘页点解析后，任务会出现在这里")));
            return;
        }
        int shown = 0;
        for (final DownloadTaskStore.Task t : list) {
            if (shown++ >= 20) break;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(9), dp(8), dp(9));
            row.setBackground(Tools.glassCard(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(5);
            row.setLayoutParams(lp);

            TextView info = new TextView(this);
            info.setText(withEta(t));
            info.setTextSize(11);
            info.setTextColor(t.status == DownloadTaskStore.STATUS_FAILED ? 0xFFEF4444 : Tools.textColor(this));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView act = new TextView(this);
            if (t.status == DownloadTaskStore.STATUS_DONE) {
                act.setText("打开");
                act.setOnClickListener(v -> openFile(t.dest()));
            } else if ((t.status == DownloadTaskStore.STATUS_RUNNING && PanDownloader.isActive(t.id))
                    || t.status == DownloadTaskStore.STATUS_QUEUED) {
                act.setText("暂停");
                act.setOnClickListener(v -> { PanDownloader.pause(t.id); ui.postDelayed(this::renderPanTasks, 200); });
            } else if (t.status == DownloadTaskStore.STATUS_PAUSED || t.status == DownloadTaskStore.STATUS_FAILED) {
                act.setText("继续");
                act.setOnClickListener(v -> {
                    PanDownloader.resume(this, t.id, panListener);
                    ui.postDelayed(this::renderPanTasks, 300);
                });
            } else {
                // 状态对不上（典型是进程被杀留下的僵尸"下载中"）：给个继续，点了先自愈再续传
                act.setText("继续");
                act.setOnClickListener(v -> {
                    PanDownloader.reconcileStale(this);
                    PanDownloader.resume(this, t.id, panListener);
                    ui.postDelayed(this::renderPanTasks, 300);
                });
            }
            act.setTextSize(11);
            act.setTextColor(Tools.accentColor(this));
            act.setPadding(dp(8), dp(4), dp(8), dp(4));
            row.addView(act);

            if (t.status != DownloadTaskStore.STATUS_DONE) {
                TextView cancel = new TextView(this);
                cancel.setText("删");
                cancel.setTextSize(11);
                cancel.setTextColor(0xFFEF4444);
                cancel.setPadding(dp(4), dp(4), dp(4), dp(4));
                cancel.setOnClickListener(v -> {
                    PanDownloader.cancel(t.id);
                    ui.postDelayed(this::renderPanTasks, 200);
                });
                row.addView(cancel);
            }
            // 5.6.99：网盘任务行同样只能「暂停/删」；长按给复制文件名、复制保存路径、重试
            row.setOnLongClickListener(v -> {
                panTaskMenu(t);
                return true;
            });
            panBox.addView(row);
            panInfoViews.put(t.id, info);
            panAlive.add(t.id);
            if (!panLastIds.contains(t.id)) {
                row.setAlpha(0f);
                row.setTranslationY(dp(10));
                row.animate().alpha(1f).translationY(0f)
                        .setDuration(UiMotion.CARD)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .start();
            }
        }
        panLastIds.clear();
        panLastIds.addAll(panAlive);
    }

    /** 5.6.99：网盘 / 解析任务行长按菜单。 */
    private void panTaskMenu(final DownloadTaskStore.Task t) {
        final int iName = 0, iPath = 1, iUrl = 2, iRetry = 3, iCancel = 4;
        String[] items = {I18n.t("复制文件名"), I18n.t("复制保存路径"), I18n.t("复制下载地址"),
                I18n.t("重试"), I18n.t("删掉这条记录")};
        new AlertDialog.Builder(this).setTitle(t.display())
                .setItems(items, (d, w) -> {
                    if (w == iName) {
                        copyText(t.fileName == null || t.fileName.isEmpty() ? t.display() : t.fileName,
                                I18n.t("已复制文件名"));
                    } else if (w == iPath) {
                        String pth = t.destPath == null ? "" : t.destPath;
                        if (pth.isEmpty()) { toast(I18n.t("这条还没有保存路径")); return; }
                        copyText(pth, I18n.t("已复制文件路径"));
                    } else if (w == iUrl) {
                        if (t.url == null || t.url.isEmpty()) { toast(I18n.t("这条没有保留原始地址")); return; }
                        copyText(t.url, I18n.t("已复制下载地址"));
                    } else if (w == iRetry) {
                        if (t.status == DownloadTaskStore.STATUS_DONE) { toast(I18n.t("已经下完了")); return; }
                        PanDownloader.resume(this, t.id, panListener);
                        ui.postDelayed(this::renderPanTasks, 300);
                    } else {
                        PanDownloader.cancel(t.id);
                        ui.postDelayed(this::renderPanTasks, 200);
                    }
                }).show();
    }

    /** 行文案 + 剩余时间（只在真在跑、且速度有意义时加） */
    private String withEta(DownloadTaskStore.Task t) {
        String line = t.display();
        try {
            if (t.status == DownloadTaskStore.STATUS_RUNNING && PanDownloader.isActive(t.id)
                    && t.total > t.downloaded) {
                double sp = PanDownloader.speedOf(t.id);
                if (sp > 0.02) {
                    long sec = (long) ((t.total - t.downloaded) / (sp * 1048576.0));
                    if (sec > 0) line += I18n.t(" · 剩 ") + humanSec(sec);
                }
            }
        } catch (Throwable ignored) {}
        return line;
    }

    private String humanSec(long sec) {
        if (sec < 60) return sec + I18n.t(" 秒");
        if (sec < 3600) return (sec / 60) + I18n.t(" 分 ") + (sec % 60) + I18n.t(" 秒");
        return (sec / 3600) + I18n.t(" 小时 ") + ((sec % 3600) / 60) + I18n.t(" 分");
    }

    private void buildFileSortChips() {
        if (fileSortRow == null) return;
        fileSortRow.removeAllViews();
        String[] names = {I18n.t("按时间（新在前）"), I18n.t("按大小（大的在前）")};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(names[i]);
            c.setTextSize(11);
            c.setSingleLine(true);
            c.setGravity(Gravity.CENTER);
            c.setPadding(dp(12), dp(6), dp(12), dp(6));
            c.setTextColor(idx == fileSort ? 0xFFFFFFFF : Tools.subTextColor(this));
            c.setBackground(Tools.pillButton(this, 28, idx == fileSort));
            c.setClickable(true);
            c.setOnClickListener(v -> {
                fileSort = idx;
                buildFileSortChips();
                refreshFiles();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            c.setLayoutParams(lp);
            fileSortRow.addView(c);
        }
        // 5.6.100：下载目录越攒越多，清理以前只能一个个长按删
        TextView clean = new TextView(this);
        clean.setText(I18n.t("清理…"));
        clean.setTextSize(11);
        clean.setSingleLine(true);
        clean.setGravity(Gravity.CENTER);
        clean.setPadding(dp(12), dp(6), dp(12), dp(6));
        clean.setTextColor(0xFFF5B94A);
        clean.setBackground(Tools.pillButton(this, 28, false));
        clean.setClickable(true);
        clean.setOnClickListener(v -> cleanMenu());
        fileSortRow.addView(clean);
    }

    /** 5.6.100：三种清理都先报数量与体积，再让你点头。 */
    private void cleanMenu() {
        final File dir = new File(FileStore.outDir(this), I18n.t("下载"));
        String[] items = {I18n.t("清理 .part 残留（1 小时前的）"), I18n.t("清理 30 天前的文件"), I18n.t("删除全部已下载")};
        new AlertDialog.Builder(this).setTitle(I18n.t("清理下载目录"))
                .setItems(items, (d, w) -> {
                    long now = System.currentTimeMillis();
                    long cut = w == 0 ? now - 3600000L : (w == 1 ? now - 30L * 86400000L : Long.MAX_VALUE);
                    File[] all = dir.listFiles();
                    if (all == null || all.length == 0) { toast(I18n.t("下载目录是空的")); return; }
                    final java.util.List<File> pick = new java.util.ArrayList<>();
                    long bytes = 0;
                    for (File f : all) {
                        if (w == 0 && !f.getName().endsWith(".part")) continue;
                        if (w != 0 && f.getName().endsWith(".part")) continue; // 正在下的分片不动
                        if (f.lastModified() > cut) continue;
                        pick.add(f);
                        bytes += f.length();
                    }
                    if (pick.isEmpty()) { toast(I18n.t("没有符合条件的文件")); return; }
                    final long fb = bytes;
                    new AlertDialog.Builder(DownloadActivity.this)
                            .setTitle(I18n.t("删除 ") + pick.size() + I18n.t(" 个文件？"))
                            .setMessage(I18n.t("合计 ") + String.format(Locale.US, "%.1f MB", fb / 1048576f)
                                    + "\n" + I18n.t("删除不能撤销；正在下载的分片不会被动。"))
                            .setNegativeButton(I18n.t("取消"), null)
                            .setPositiveButton(I18n.t("删除"), (d2, w2) -> {
                                int ok = 0;
                                for (File f : pick) if (f.delete()) ok++;
                                refreshFiles();
                                toast(I18n.t("已删除 ") + ok + I18n.t(" 个，腾出 ")
                                        + String.format(Locale.US, "%.1f MB", fb / 1048576f));
                            }).show();
                }).show();
    }

    private void refreshFiles() {
        if (fileBox == null) return;
        fileBox.removeAllViews();
        final File dir = new File(FileStore.outDir(this), I18n.t("下载"));
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            TextView empty = new TextView(this);
            empty.setText("暂无下载文件");
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            fileBox.addView(empty);
            return;
        }
        long totalFile = 0;
        int cntFile = 0;
        for (File f : files) {
            if (f.getName().endsWith(".part")) continue;
            totalFile += f.length();
            cntFile++;
        }
        if (fileStat != null) {
            fileStat.setText(I18n.t("共 ") + cntFile + I18n.t(" 个 · 合计 ")
                    + String.format(Locale.US, "%.1f MB", totalFile / 1048576f));
        }
        if (fileSort == 1) {
            java.util.Arrays.sort(files, (a, b) -> Long.compare(b.length(), a.length()));
        } else {
            java.util.Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        }
        for (final File f : files) {
            if (f.getName().endsWith(".part")) continue;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            row.setBackground(Tools.glassCard(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(4);
            row.setLayoutParams(lp);

            TextView icon = new TextView(this);
            icon.setText(iconFor(f.getName()));
            icon.setTextSize(15);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(26), -2);
            row.addView(icon, ilp);

            TextView name = new TextView(this);
            long kb = f.length() / 1024;
            String size = kb >= 1024 ? String.format(Locale.US, "%.1f MB", kb / 1024f) : kb + " KB";
            name.setText(f.getName() + "\n" + size);
            name.setTextSize(12);
            name.setTextColor(Tools.textColor(this));
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

            row.setOnClickListener(v -> openFile(f));
            row.setOnLongClickListener(v -> {
                fileMenu(f);
                return true;
            });
            fileBox.addView(row);
        }
    }

    private String iconFor(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".apk")) return "📱";
        if (n.endsWith(".zip")) return "📦";
        if (n.endsWith(".gguf")) return "🧠";
        if (n.matches(".*\\.(jpg|png|webp)$")) return "🖼";
        return "📄";
    }

    /** 5.6.98：任务行长按 → 复制直链 / 复制文件名 / 重试 / 清掉。 */
    private void taskMenu(final DownloadCenter.Task t) {
        java.util.List<String> items = new java.util.ArrayList<>();
        final int iUrl = items.size(); items.add(I18n.t("复制下载地址"));
        final int iName = items.size(); items.add(I18n.t("复制文件名"));
        final int iRetry = items.size(); items.add(I18n.t("重试"));
        final int iClear = items.size(); items.add(I18n.t("清掉这条"));
        new AlertDialog.Builder(this).setTitle(t.display())
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    if (w == iUrl) {
                        if (t.urls == null || t.urls.length == 0) { toast(I18n.t("这条没有保留原始地址")); return; }
                        // 多源镜像只抄第一条：发出去的那条能用就够，全抄一坨反而没法直接用
                        copyText(t.urls[0], I18n.t("已复制下载地址"));
                    } else if (w == iName) {
                        copyText(t.name == null ? "" : t.name, I18n.t("已复制文件名"));
                    } else if (w == iRetry) {
                        if (t.error == null) { toast(I18n.t("这条没失败，不用重试")); return; }
                        retryFailed();
                    } else {
                        DownloadCenter.cancel(t);
                        renderTasks();
                    }
                }).show();
    }

    private void copyText(String v, String tip) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) { toast(I18n.t("复制失败")); return; }
        cm.setPrimaryClip(android.content.ClipData.newPlainText("ik_dl", v));
        toast(tip);
    }

    private void fileMenu(final File f) {
        String[] items = {I18n.t("打开"), I18n.t("分享"), I18n.t("复制文件路径"), I18n.t("重命名"), I18n.t("删除")};
        new AlertDialog.Builder(this).setTitle(f.getName())
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: openFile(f); break;
                        case 1:
                            try {
                                Intent i = new Intent(Intent.ACTION_SEND);
                                i.setType("*/*");
                                i.putExtra(Intent.EXTRA_STREAM, IkFileProvider.uriFor(this, f));
                                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                startActivity(Intent.createChooser(i, I18n.t("分享文件")));
                            } catch (Throwable t) { toast("分享失败：" + t); }
                            break;
                        case 2: copyText(f.getAbsolutePath(), I18n.t("已复制文件路径")); break;
                        case 3: rename(f); break;
                        case 4:
                            new AlertDialog.Builder(this).setTitle(I18n.t("删除 ") + f.getName() + "？")
                                    .setPositiveButton(I18n.t("删除"), (d2, w2) -> {
                                        f.delete();
                                        refreshFiles();
                                    }).setNegativeButton(I18n.t("取消"), null).show();
                            break;
                    }
                }).show();
    }

    private void rename(final File f) {
        EditText et = new EditText(this);
        et.setText(f.getName());
        et.setSelection(et.getText().length());
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this).setTitle(I18n.t("重命名"))
                .setView(et)
                .setPositiveButton(I18n.t("确定"), (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty() || n.contains("/")) { toast(I18n.t("名称不合法")); return; }
                    File t = new File(f.getParentFile(), n);
                    if (t.exists()) { toast(I18n.t("同名文件已存在")); return; }
                    if (f.renameTo(t)) refreshFiles();
                    else toast(I18n.t("重命名失败"));
                })
                .setNegativeButton(I18n.t("取消"), null).show();
    }

    private void refreshHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        String all = sp.getString("history", "");
        if (all.trim().isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有下载记录");
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            historyBox.addView(empty);
            return;
        }
        for (String line : all.split("\n")) {
            if (line.trim().isEmpty()) continue;
            TextView t = new TextView(this);
            t.setText(line);
            t.setTextSize(11);
            t.setTextColor(Tools.subTextColor(this));
            t.setPadding(0, dp(3), 0, dp(3));
            historyBox.addView(t);
        }
    }

    private void installKernel(File zip) {
        toast(I18n.t("正在安装穿透内核…"));
        new Thread(() -> {
            boolean ok = KernelInstaller.installFromZip(this, zip, null);
            ui.post(() -> toast(ok ? I18n.t("穿透内核安装完成，可返回开启隧道") : I18n.t("安装失败，请重新下载内核包")));
        }).start();
    }

    private void openFile(File f) {
        if (f.getName().toLowerCase(Locale.US).endsWith(".apk") && ShizukuManager.canSilentInstall()) {
            toast(I18n.t("无线调试已授权，正在静默安装…"));
            new Thread(() -> {
                String r = ShizukuManager.installApk(this, f);
                ui.post(() -> toast(r != null && r.startsWith("成功") ? I18n.t("已静默安装：") + f.getName() : I18n.t("静默安装失败：") + r));
            }, "ik-download-install").start();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            String type = f.getName().endsWith(".apk") ? "application/vnd.android.package-archive" : "*/*";
            i.setDataAndType(IkFileProvider.uriFor(this, f), type);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            if (f.getName().endsWith(".apk")) {
                new AlertDialog.Builder(this).setTitle(I18n.t("安装提示"))
                        .setMessage(I18n.t("如果系统提示“未知来源”，允许 IK工具箱 安装应用即可。"))
                        .setPositiveButton(I18n.t("知道了"), null).show();
            }
        } catch (Exception e) {
            toast(I18n.t("无法打开：") + e.getMessage());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        VISIBLE = true;
        DownloadCenter.bind(t -> ui.post(this::renderTasks));
        renderTasks();
        ui.removeCallbacks(panTick);
        ui.post(panTick);
        if (historyBox != null) refreshHistory();
        if (fileBox != null) refreshFiles();
        refreshSpace();
    }

    @Override protected void onPause() {
        VISIBLE = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        VISIBLE = false;
        ui.removeCallbacks(panTick);
        DownloadCenter.bind(null);
        super.onDestroy();
    }

    private void toast(String s) {
        // 5.5.142：页面内提示改用玻璃条，和整体 UI 一致（后台/跨页提示仍用系统 Toast）
        GlassToast.show(this, s);
    }

    private String friendlyError(String e) {
        if (e == null || e.trim().isEmpty()) return I18n.t("未知错误，点重试");
        String s = e.toLowerCase(Locale.US);
        if (s.contains("enospc") || s.contains("no space")) return I18n.t("存储空间不足");
        if (s.contains("403")) return I18n.t("服务器拒绝访问（403）");
        if (s.contains("404")) return I18n.t("文件不存在（404）");
        if (s.contains("timeout") || s.contains("timed out")) return I18n.t("连接超时，可重试");
        if (s.contains("unknownhost") || s.contains("dns")) return I18n.t("域名解析失败，检查网络");
        if (s.contains("ssl") || s.contains("cert")) return I18n.t("证书校验失败");
        return P0.snip(e, 80);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
