package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 关于：版本 / 下载链接 / 更新日志（时间轴卡片）/ 功能清单 / 隐私。
 *  v3.0 重设计：主题自适应 + 更新日志卡片化时间轴（竖线 + 圆点 + 版本胶囊徽标）。 */
public class AboutActivity extends BaseActivity {

    /** P1-2：页头下方的横滑玻璃（本页唯一一个 WebView 实例） */
    private GlassStrip.Host glassStrip;

    /** 本软件下载链接（GitHub Pages 官网下载页：他人点开即可下载最新安装包） */
    private static final String DL_URL = "https://3115703202.github.io/ik-tools/";

    /** 5.5.13：版本记录只渲染最近 40 条，避免 177 条时间轴一次性建上千个 View 触发崩溃/ANR。 */
    private int timelineCount = 0;
    private static final int TIMELINE_MAX = 40;
    private java.io.File lastDiagFile;

    @Override
    protected void onDestroy() {
        try { if (glassStrip != null) { glassStrip.destroy(); glassStrip = null; } } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(24));
        scroll.addView(root);

        // ===== 页头 =====
        TextView title = new TextView(this);
        Brand.apply(title);
        title.setTextSize(24);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        Tools.gradientText(title, Tools.accentGradient(this));

        TextView ver = new TextView(this);
        String curVer = "?";
        try { curVer = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        ver.setText(I18n.t("版本 v") + curVer + I18n.t(" · 点此检查更新"));
        ver.setTextSize(13);
        ver.setTextColor(Tools.accentColor(this));
        ver.setGravity(Gravity.CENTER);
        ver.setPadding(0, dp(4), 0, 0);
        ver.setClickable(true);
        ver.setOnClickListener(v -> checkUpdate());
        final int[] taps = {0};
        ver.setOnLongClickListener(v -> {
            if (++taps[0] >= 7) {
                taps[0] = 0;
                startActivity(new android.content.Intent(this, BrowserActivity.class)
                        .putExtra("admin", true));
            }
            return true;
        });
        root.addView(ver);

        // P1-2：页头下方一条横滑玻璃，显示本机的真实运行数字
        int stripH = Math.round(getResources().getDimension(R.dimen.glass_card_height_strip_page)
                / getResources().getDisplayMetrics().density);
        glassStrip = GlassStrip.createHost(this, stripH, 46);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1,
                getResources().getDimensionPixelSize(R.dimen.glass_card_height_strip_page) + dp(8));
        glp.topMargin = dp(10);
        root.addView(glassStrip, glp);

        root.addView(spacer(12));

        // ===== 下载链接区块 =====
        root.addView(Tools.sectionTitle(this, I18n.t("下载本软件")));
        TextView dlTip = new TextView(this);
        dlTip.setText(I18n.t("复制下面的链接发给朋友，对方粘贴到浏览器即可直接下载安装本软件。"));
        dlTip.setTextSize(13);
        dlTip.setTextColor(Tools.subTextColor(this));
        dlTip.setLineSpacing(dp(2), 1.0f);
        dlTip.setPadding(0, dp(8), 0, dp(8));
        root.addView(dlTip);

        TextView linkView = new TextView(this);
        linkView.setText(DL_URL);
        linkView.setTextSize(13);
        linkView.setTextColor(Tools.accentColor(this));
        linkView.setTextIsSelectable(true);
        linkView.setPadding(dp(12), dp(12), dp(12), dp(12));
        linkView.setBackground(Tools.glassCard(this, 12));
        root.addView(linkView);

        root.addView(spacer(8));

        TextView btnDiag = new TextView(this);
        btnDiag.setText(I18n.t("导出诊断信息（含日志）"));
        btnDiag.setTextSize(14);
        btnDiag.setTextColor(Tools.accentColor(this));
        btnDiag.setGravity(Gravity.CENTER);
        btnDiag.setPadding(0, dp(12), 0, dp(12));
        btnDiag.setBackground(Tools.glassCard(this, 12));
        btnDiag.setClickable(true);
        btnDiag.setOnClickListener(v -> exportDiagnostics());
        root.addView(btnDiag);

        TextView btnShareDiag = new TextView(this);
        btnShareDiag.setText(I18n.t("分享诊断文件"));
        btnShareDiag.setTextSize(14);
        btnShareDiag.setTextColor(Tools.accentColor(this));
        btnShareDiag.setGravity(Gravity.CENTER);
        btnShareDiag.setPadding(0, dp(12), 0, dp(12));
        btnShareDiag.setBackground(Tools.glassCard(this, 12));
        btnShareDiag.setClickable(true);
        btnShareDiag.setOnClickListener(v -> {
            exportDiagnostics();
            shareDiagnostics();
        });
        root.addView(btnShareDiag);

        root.addView(spacer(8));

        TextView btnOpen = new TextView(this);
        btnOpen.setText(I18n.t("开源声明与源码获取"));
        btnOpen.setTextSize(14);
        btnOpen.setTextColor(Tools.accentColor(this));
        btnOpen.setGravity(Gravity.CENTER);
        btnOpen.setPadding(0, dp(12), 0, dp(12));
        btnOpen.setBackground(Tools.glassCard(this, 12));
        btnOpen.setClickable(true);
        btnOpen.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, OpenSourceActivity.class)));
        root.addView(btnOpen);

        root.addView(spacer(20));

        // ===== 更新日志（时间轴卡片）=====
        root.addView(Tools.sectionTitle(this, I18n.t("版本更新记录")));
        root.addView(spacer(4));
        try {
            root.addView(buildTimeline());
        } catch (Throwable t) {
            TextView err = new TextView(this);
            err.setText(I18n.t("版本记录加载失败，请点下方按钮查看官网完整记录。"));
            err.setTextSize(13);
            err.setTextColor(Tools.subTextColor(this));
            err.setPadding(0, dp(10), 0, dp(10));
            root.addView(err);
        }
        TextView more = new TextView(this);
        more.setText(I18n.t("查看完整版本记录（官网）"));
        more.setTextSize(13);
        more.setTextColor(Tools.accentColor(this));
        more.setGravity(Gravity.CENTER);
        more.setPadding(0, dp(10), 0, dp(4));
        more.setClickable(true);
        more.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(DL_URL))); }
            catch (Throwable ignored) { }
        });
        root.addView(more);

        root.addView(spacer(20));

        // ===== 功能清单 =====
        root.addView(textSection(I18n.t("功能清单"), new String[]{
                "系统与权限：无线调试、内置特权核心、终端、玩机指令、图标隐身、应用备份",
                "工具：ZIP、图片、视频、音频、文件实验室、长截图、二维码、单位换算、计算器、秒表",
                "设备：设备检测、系统信息、传感器、屏幕检测、性能跑分、电池健康、帧率监测、强制竖横屏",
                "网络：浏览器、局域网传文件、网盘解析、网络测速、服务器、穿透内核、广告拦截",
                "AI 与影像：内置小 AI、本地 AI、看见 LENS、物体识别、AI 拍照、全景拍照、录屏、录音机、虚拟麦克风",
                "生活：黄历、历史上的今天、天气、物流查询、手机归属地、每日一签、手持弹幕",
                "游戏：世界大战、3D 枪战、AI 五子棋、怀旧街机、像素跳跃、奶蛙、贪吃蛇、2048、俄罗斯方块、Duo 双人弹球",
                "其他：模拟通话、灵动岛、下载中心、桌面宠物、网页转应用、应用外观、隐私检查"
        }));

        root.addView(spacer(14));

        // ===== 隐私声明 =====
        root.addView(textSection(I18n.t("隐私声明"), new String[]{
                I18n.t("本体功能免费使用、无广告；卡密只用于解锁本体与插件授权"),
                I18n.t("卡密请只在本软件内激活或官方渠道获取；任何要你私人转账、代安装、另装App的「收费」都是冒充"),
                "核心功能完全离线运行；联网仅用于检查更新、公告与插件清单，不上传文件内容",
                "匿名使用统计默认开启，可在「我的」页关闭；只上报匿名安装哈希、版本、工具 ID、机型和时间，不上传文件、账号、位置或已安装应用列表；关闭后立即停止上报",
                I18n.t("文件仅在本地处理，加密密码由你保管")
        }));

        setContentView(scroll);
    }

    private void shareDiagnostics() {
        java.io.File f = lastDiagFile;
        if (f == null || !f.isFile()) {
            android.widget.Toast.makeText(this, I18n.t("没有可分享的诊断文件"), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        android.net.Uri uri = IkFileProvider.uriFor(this, f);
        if (uri == null) {
            android.widget.Toast.makeText(this, I18n.t("诊断文件准备失败"), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND);
            send.setType("application/json");
            send.putExtra(android.content.Intent.EXTRA_STREAM, uri);
            send.putExtra(android.content.Intent.EXTRA_SUBJECT, I18n.t("IK工具箱诊断信息"));
            send.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(android.content.Intent.createChooser(send, I18n.t("分享诊断文件")));
        } catch (Throwable t) {
            DiagLog.e(I18n.t("关于"), I18n.t("分享诊断失败"), t);
            android.widget.Toast.makeText(this, I18n.t("分享失败：") + t.getMessage(), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void exportDiagnostics() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            o.put("app", I18n.t("IK工具箱"));
            o.put("package", getPackageName());
            o.put("versionName", pi.versionName);
            o.put("versionCode", pi.versionCode);
            o.put("android", android.os.Build.VERSION.RELEASE);
            o.put("sdk", android.os.Build.VERSION.SDK_INT);
            o.put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            o.put("abis", android.text.TextUtils.join(",", android.os.Build.SUPPORTED_ABIS));
            o.put("time", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.CHINA).format(new java.util.Date()));
            o.put("lastCrash", CrashLogger.last(this));
            o.put("recentLog", DiagLog.tail(24000));
            o.put("p0Device", P0.deviceSummary());
            o.put("p0Permissions", P0.permissionSummary(this));
            o.put("p0LastScreen", P0.lastModule(this));
            o.put("p0LastScreenAt", P0.lastAt(this));
            // 5.6.73：把卡密闸门与口令审计通道的状态也放进诊断文件。
            // 之前每次报「卡密还是不弹」「输错密码还是闪退」都只能靠来回问，现在这一份 JSON 自带答案。
            try { o.put("gate", LicenseActivity.GateTrace.describe(this)); } catch (Throwable ignored) {}
            try { o.put("gatePage", LicenseActivity.GateGuard.describe(this)); } catch (Throwable ignored) {}
            try { o.put("auditChannel", AdminBridge.nativeAuditOff(this) ? "java-fallback" : "native"); } catch (Throwable ignored) {}
            try { o.put("license", LicenseStore.word(this, null)); } catch (Throwable ignored) { }
            try { o.put("coldStartMs", Boot.lastMs(this)); } catch (Throwable ignored) {}
            String json = o.toString(2);
            java.io.File dir = getExternalFilesDir("diag");
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir,
                        "diag-" + System.currentTimeMillis() + ".json");
                java.io.FileWriter w = new java.io.FileWriter(f);
                w.write(json);
                w.close();
                lastDiagFile = f;
                DiagLog.mark(I18n.t("关于"), I18n.t("导出诊断"), "OK " + f.getName());
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("diag", json));
                android.widget.Toast.makeText(this, I18n.t("已保存并复制：") + f.getName(),
                        android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            android.widget.Toast.makeText(this, I18n.t("导出失败：") + e.getMessage(),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 更新日志时间轴：竖线贯通 + 圆点节点 + 版本胶囊徽标（DesignSpec §5.9） */
    private View buildTimeline() {
        int accent = Tools.accentColor(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Tools.liquidGlassCard(this, 18));
        Tools.setElevation(card, 4);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        card.addView(groupTitle(I18n.t("最新")));
        card.addView(timelineRow(accent, "v5.5.153", "安全中心第二版：审计能用了、评分能抓仿冒了、巡检自己会跑。审计这块原来只是一个只读列表，现在按级别筛（全部/HIGH/EXTREME/MEDIUM 四个 chip）、保留窗口明确为 7 天（写入时把超窗的行滚掉，SharedPreferences 不会越用越大）、带表头一键导出——可以复制发给别人，也可以存成 txt 落在应用私有目录，不联网、不进相册。应用评分补两条交叉规则：与另一个已装应用同名但包名不同（仿冒最常见的手法）＋3 分，与另一个已装应用共用同一张签名证书 ＋1 分；只在已经入选候选集的应用之间比对签名，不为全设备逐个读证书把扫描拖到十几秒。英文拦截文案从一句摘要补成详版：等级、种类、影响、恢复方式、下一步该点哪里，毁灭级和被 IK 自我保护拦下的分开写。能力档位卡的 root 管理器改成实测（magisk -v / ksud -V / apd -V 各问一遍，缓存 10 分钟），S2 不再是「我觉得你有 root」而是「你是 Magisk v27.0」。新增每周静默巡检：启动时看上次扫描时间，超过 7 天才在后台跑一遍，只有出现 ≥12 分的高风险应用才发一条通知，点开直达安全中心；默认开，网关卡里可关，也能手动「立即巡检」。版本 5.5.153 / 494。\n"));
        card.addView(timelineRow(accent, "v5.5.152", "安全中心三处补硬：一、玩机指令的 su 通道接进命令网关——这是此前唯一还能绕过网关的私有通道，现在它发的每条命令一样分级、一样留审计，拦截文本直接回显在指令输出里，不再静默失败。二、拦截闭环打通：被拦下的命令会进安全中心的「等你决定的拦截」箱（最多保留 8 条，含级别、时间、原命令），点「这一类操作放行一次」二次确认后，同一类操作下次执行放行一次，执行完自动失效、照样写审计，动 IK 自身的命令永远没有这个选项；「一次性放行」从死代码变成真能用的出口，用户不必再为了跑一条命令去全局开毁灭级。三、能力档位与模块状态改 30 秒内存缓存，进页面不再每次跑 2–3 次 su 探测，「重新检测」按钮强制刷新并让缓存失效；切中英文也会让缓存失效，避免文案错语种。版本 5.5.152 / 493。\n"));
        card.addView(timelineRow(accent, "v5.5.151", "安全中心上线（原「安全护盾」升级）：新增命令网关，IK 自己发的每条 root / Shizuku 命令先分级——只读直接放行、改包状态记审计、HIGH 标准模式放行并记录、严格模式直接拦、格式化分区/写 boot/刷 recovery/加载内核模块这类毁灭级一律拒绝（要放行只能自己在安全中心打开开关、且每条单独确认，动 IK 自身永远拒）；sh -c 会先把内层脚本拆出来分级，避免下载器、脚本宿主被一刀切。新增能力档位 S0 仅审计 / S1 路径接管 / S2 完全接管，页面直接写清楚「现在能管到什么程度、哪些还管不了」，不再用一句「已开启」糊过去。新增安装包自检：核对 classes*.dex 的 CRC 与 dex 文件头、签名证书 SHA-256 与首次运行的基线，异常只红条告警不杀进程（工具软件误杀比被改更伤），可一键重建基线。新增安全模块安装器：Magisk / KernelSU / APatch 三条路径依次尝试，全失败退回直接写模块目录；模块本体只建 /data/adb/ik_shield 并记安装时间、机型与开机状态，不改系统分区、不 hook 进程、不动 SELinux，卸掉即净。应用扫描从「数敏感权限条数」升级为组合评分（短信/通话/录音/定位/无障碍服务/悬浮窗/自装应用/隐藏图标/安装来源/老 targetSdk），≥8 分进列表、≥12 分算高风险，点条目直接跳系统应用信息；下载中心落地 APK 时当场扫一遍，可疑才提示，不拦不删。版本 5.5.151 / 492。\n"));
        card.addView(timelineRow(accent, "v5.5.150", "桌面图标重复根治：23 套伪装图标改成两阶段切换（先全关 → 停 0.9 秒让桌面摘掉旧图标 → 再开目标），切完回读校验只允许一个入口启用，多开就自动再校正一轮，最后重启桌面进程让图标列表重建；华为/鸿蒙不让第三方停桌面时，退一步重拉 HOME 重读。启动校正也从「无条件全量写一遍」改成「先回读真实启用集合，只有不是恰好一个且等于目标才动手」，冷启动不再抖桌面。新增「桌面上还挂着旧图标？点这里刷新」；自定义图标、伪装其他应用、沙箱应用三处桌面快捷方式加了去重提示，同一个目标重复点不会静默堆出多个图标。版本 5.5.150 / 491。\n"));
        card.addView(timelineRow(accent, "v5.5.87", "3D 建家模拟器进本体：功能列表「游戏大厅」新增「3D 建家模拟器」入口（房屋图标），插件 house3d 优先、没装插件时用内置页直接玩；扩展插件清单加入 house3d 1.7.1，下载/更新走同一套校验。修自动检查插件更新：冷启动拿不到窗口焦点时不再直接放弃（最多重试 5 次）、回前台 10 分钟内不重复拉清单，插件中心顶部显示「N 个可更新 / 已是最新」并新增「检查插件更新」按钮，检查到更新直接弹统一更新框。版本 5.5.87 / 428。\n"));
        card.addView(timelineRow(accent, "v5.5.100", "第四批·降级与无障碍（P3）：玻璃新增设备档位判定，低内存机与 3GB 以下机型自动降到 fallback（不建 GL 上下文，只跑 CSS 漂移底），省电模式降到 eco（降帧降粒子仍流动），其余交给引擎自判；系统把动画关掉时玻璃取消卡片过渡与漂移动画；三条玻璃条与独立玻璃页全部内置原生兜底，渲染进程被杀、1.6 秒没出卡片就换成「静态玻璃·已降档」文字条，点一下进完整玻璃页，绝不留白屏；渲染进程退出不再连带 App 闪退。版本 5.5.100 / 441。\n"));
        card.addView(timelineRow(accent, "v5.5.86", "第三批·长线与性能收尾：3D 枪战接设备分级（安卓把真实 RAM/核数推给页面定档）、每 20 秒温度轮询按 0–3 级降分辨率与阴影、动态分辨率改双窗迟滞不再来回抖，设置页实时显示档位/像素比/温度；浏览器、网盘网页、网页应用、快件查询、失空、登录等页面统一接管 WebView 生命周期，切后台停渲染与定时器、销毁时释放，后台不再空转；无障碍补 48dp 最小触控宽、图标按钮与卡片的朗读文案、选中态朗读；新增英文壳层与「我的 → 语言」切换；开发者后台加 12 分钟会话超时、失败锁定指数升级、操作记录与一键回滚上一版；新增 tools/release-plugin.sh 一条命令发插件。版本 5.5.86 / 427。\n"));
        card.addView(timelineRow(accent, "v5.5.85", "第二批收尾·桌面检索层：功能桌面加分类 tab（按注册顺序生成，含全部）、拼音全拼与首字母搜索、结果计数、空态三态，最近使用上限 8 条可置顶可清空。版本 5.5.85 / 426。\n"));
        card.addView(timelineRow(accent, "v5.5.84", "文件管理长按 APK 选「IK工具箱」即可直达静默安装：注册 ACTION_VIEW / ACTION_SEND / octet-stream 四条入口，Shizuku 或核心 → Root → 系统安装器逐级回落，装完自动清理外部导入临时包；压缩包提示先解压。版本 5.5.84 / 425。\n"));
        card.addView(timelineRow(accent, "v5.5.79", "3D 壁纸姿态低通平滑并定期回正原始矩阵，减少传感器抖动造成的画面跳变；自定义图片按屏幕比例对齐，背景与三维面片错位修复；背景渐变着色器缓存复用，导入图片临时位图及时释放；安装器启动清理旧外部导入临时 APK。保留 5.5.78 图片 3D 壁纸、公告字段兼容和第三方 APK 静默安装修复。版本 5.5.79 / 420。\n"));
        card.addView(timelineRow(accent, "v5.5.74", "「我的」页新增开发者入口：口令校验通过后集中打开世界大战、3D 枪战、魔方还原器、失控进化房型库、浏览器和网页转应用；复用既有功能注册表启动链路，不申请 root、不刷模块。版本 5.5.74 / 415。\n"));
        card.addView(timelineRow(accent, "v5.5.47", "黑客系统 3.2：新增 12 条剧本命令（recon、portmap、sniff、inject、vault、crack、ghost、traceback、report、lab、wipe、proxy），并把模拟 Shell 扩到 70 余条 Linux 仿真指令，覆盖系统信息、假文件系统检查、哈希/十六进制、文本处理、归档、DNS/路由/抓包、会话与进程、服务/日志、密码工具、挂载与密钥等；全部只返回本地假回显，不联网、不读真实设备、不执行系统命令。新增 /opt/lab 靶场假文件与 /etc/hosts、resolv.conf、sshd_config、crontab、syslog、bash_history 等演示数据；横屏命令面板与 Tab 补全同步收录新命令。版本 5.5.47 / 388。\n"));
        card.addView(timelineRow(accent, "v5.5.46", "修「内置核心」点进去就闪退：内置特权页不再因为 core 扩展包未安装被 PluginGate 直接 finish，页面构造异常也会留在本页给出重试/插件中心入口；核心启动页被 alias 隐藏时改为显式拉起 MainActivity，仍失败则退到系统应用详情，不再只弹一句 Toast。功能列表按高频与场景重排为 16 个分组：网盘、下载、魔方、图片、视频等排在最前；「解析插件」并入网盘解析页，「扩展插件」并入下载与插件页，「视频裁剪」并入视频工具箱，删掉 3 个重复入口；首页 2×2 常用卡改为网盘 / 世界大战 / 3D 枪战 / 魔方。版本 5.5.46 / 387。\n"));
        card.addView(timelineRow(accent, "v5.5.44", "世界大战 7.5.2：左侧指挥栏与右侧作战序列支持一键收起/展开，收起后只留竖排标签；状态分别记忆，小屏默认收起、横屏默认展开，[ / ] 可快捷切换，窄屏两边互斥展开；小屏底栏改为两行并上移地图条，修掉按钮被裁切；同时修掉 HOI 模式提示条同时继承 top 与 bottom 被拉成整屏暗色圆角层的问题。魔方改为插件优先加载，已安装 cube 插件时读取插件页面，未安装才回退内置；扩展清单收录魔方 1.0 与世界大战 7.5.2，以后独立更新插件。版本 5.5.44 / 385。\n"));
        card.addView(timelineRow(accent, "v5.5.43", "魔方模拟器扩到 2×2、3×3、4×4、5×5：顶部阶数按钮直接切换，各阶独立保存面片与操作记录；2×2 用嵌入 3×3 的角块求解，3×3 继续用 Kociemba 求完整解，4×4 / 5×5 先随机打乱或手动转层，再按操作记录逆序原路还原。新增转动层下拉，外层与所有内层都能转 90°、180°，内层记号改为无歧义的 R_1 / R_1' / R_1.2。修掉交互转层后逻辑面片不更新、内层 180 被误读成第 12 层、4×4 / 5×5 按记录还原失败，以及撤销重做只回滚画面不回滚操作记录的问题；偶数阶隐藏中心块与配色工具，拍照录入仍只支持 3×3。版本 5.5.43 / 384。\n"));
        card.addView(timelineRow(accent, "v5.5.42", "3D 壁纸重做：把原来的「平面照片左右平移」换成真正的透视网格——照片切成 40×24 个顶点，按明暗和中心隆起估算前后深度，再用虚拟相机做透视投影；手机倾斜时近处位移大于远处，画面会真实转向，不再是整张图平移。方向改用旋转矢量传感器（陀螺仪+加速度计融合），首次启用按当前握姿自动校准零点，修掉竖握时俯仰角一开始就顶满、怎么晃都不动的问题；新增横竖屏轴重映射、低通防手抖、景深强度与灵敏度实时滑杆，以及没选照片时的内置 3D 山海演示场景。版本 5.5.42 / 383。\n"));
        card.addView(timelineRow(accent, "v5.5.41", "全功能文本审计：按 83 个工具入口逐项核对标题、说明、按钮、权限提示、空状态、错误提示与版本文案，修正五子棋战绩缺分隔、网络诊断省略号写法、特权核心体积两套数字、AI 拍照水印尾随空格等文本问题；检查更新兜底与关于页版本号同步到 5.5.41 / 382。官网、OTA、公告与插件清单统一到 83 项口径，插件全部改为单独打包，不再随本体重构。版本 5.5.41 / 382。\n"));
        card.addView(timelineRow(accent, "v5.5.40", "变声器音频链路专项修复：实时变声改为跨缓冲区连续线性重采样，修掉变调时的周期性爆音/断帧，并在离开页面时立即停录；补齐音频焦点、回声消除/降噪、耳机路由保护。虚拟麦克风音量可真正降到 0%–200%，响度增强按 dB 正确显示并参与录音替换；TTS 改为引擎完成回调，不再固定等 1.8 秒截半截文件；播放改为异步准备，修复退出后音频模式残留、播放完成不释放效果器、替换录音时抢占文件和临时文件泄漏。版本 5.5.40 / 381。\n"));
        card.addView(timelineRow(accent, "v5.5.39", "无线调试第二版「免 root 应用与权限管理」：在手机内 ADB 通道上直接选择应用，执行停用/启用、强制停止、清数据、当前用户卸载与恢复安装；新增危险权限逐项授予/撤销、悬浮窗/后台/安装未知应用/修改系统设置/使用统计/所有文件/精确闹钟等 AppOps 开关，以及电池白名单、待机分组和系统动画速度。仍然是 adbd shell 用户，不是 root，不动系统分区。版本 5.5.39 / 380。\n"));
        card.addView(timelineRow(accent, "v5.5.38", "无线调试第一版「手机内 ADB 直连」：不用电脑、不装 Shizuku、不需要 root，直接用系统无线调试的 6 位配对码，在手机内完成 TLS 配对和 shell 通道；无线调试页新增入口，支持自动发现配对/连接端口、配对后测试 id/型号/应用数。只走 adbd 的 shell 用户，不是 root。版本 5.5.38 / 379。\n"));
        card.addView(timelineRow(accent, "v5.5.37", "更新中心新增「一键检查插件版本」：读取签名插件清单，只比对已安装扩展，发现旧版直接列出并支持「更新最新版」批量入队，未安装的不会被强行下载。新增「自愿匿名在线统计」总开关，默认关闭；开启后前台每 60 秒发匿名心跳，浏览器后台页显示当前在线总人数；关闭立即停止上报并隐藏人数。版本 5.5.37 / 378。\n"));
        card.addView(timelineRow(accent, "v5.5.36", "世界大战第一轮「止血」：陆军不再能直接踩海，越海要军舰、航速打折；宣战要政治点数+开战借口，全世界紧张度会累积；叛军不再无限裂变、二级叛军自动收编；时代跃迁改为按新纪元真重建世界；铁人模式真正锁死读档/导入；工兵与铁/油/粮资源开始计入战力与产出；回放改成「上一步 / 播放 / 下一步」分步条，压在模拟器下方，每帧一屏。版本 5.5.36 / 377。\n"));
        card.addView(timelineRow(accent, "v5.5.35", "更新中心修复：检查更新页标题不再被版本号挤成两行，版本号独立成标签；OTA 改为「国内加速清单 → 官网 JSON → 官网 HTML → 内置快照」顺序取值，国内网络一次就能拿到最新版本，不再先报「官网暂不可达」；新版本卡片标注加速通道/内置镜像来源，兜底快照同步到 v5.5.34。版本 5.5.35 / 376。\n"));
        card.addView(timelineRow(accent, "v5.5.34", "魔方手机端播放区重构：把求解结果与播放控制移到 3D 魔方正下方，手机端不用再滑到侧栏底部找控制；上一步/下一步按当前速度单步动画，步骤条横向滑动并自动居中当前步；播放键与播放/暂停状态联动，进度显示第 N / 共 M 步，求解后自动回到魔方位置。版本 5.5.34 / 375。\n"));
        card.addView(timelineRow(accent, "v5.5.33", "魔方还原器交互增强：新增 U/R/F/D/L/B 手动转层（顺、逆、180°，桌面支持键盘与 Shift 反转）、撤销/重做、复制求解公式和暂停状态提示；修复 360px 窄屏横向溢出，求解结果在手机上自动滚入视野；手动转一层后优先返回 1–2 步直接解，不再给出绕路公式；拍照结果应用可撤销，撤销/重做会清空旧解。版本 5.5.33 / 374。\n"));
        card.addView(timelineRow(accent, "v5.5.32", "世界大战稳定性与入口整理：修复观战模式每帧空玩家崩溃、叛军国家人口/金库 NaN、无效国家 ID 选国崩溃，并让叛军政权随存档完整恢复；五个浮动扩展入口收进单一「⋯」菜单，扩展面板改实底并压缩底部剧本栏，释放小屏正文高度；占领统计改为每帧一次预计算，长局模拟更快。版本 5.5.32 / 373。\n"));
        card.addView(timelineRow(accent, "v5.5.31", "世界大战小屏与点选收尾：开始页在 640/720 横屏完整显示四个时代与底部提示，低高度隐藏页脚；系统面板、关闭键、页签与主要操作统一提升到 40–44px 触控尺寸；地图点选增加 26px 小国吸附、放宽手指抖动判定、金色/红色点击脉冲与更明显的选国描边；字体缩放改为真实 CSS 变量与 Canvas 限幅，设置、国家面板、战报和地图标签同步放大；结算页拓宽到 520px/94vw，新增 1:1 拖动查看、四列战局摘要与关闭重置；640/720 扩展面板改单列，国家面板改为全宽并加关闭键，战报提示不再遮挡面板。版本 5.5.31 / 372。\n"));
        card.addView(timelineRow(accent, "v5.5.30", "世界大战设置真实化：语言切换接入核心界面双语（开始页、HUD、系统面板、战争纵深设置与成就列表），中英切换可逆并写入存档；音效开关统一为同一状态，主设置与扩展设置双向同步，读档后恢复；成就口径统一为 20 项（基础 10 + 扩展 10），系统战报与扩展面板显示同一计数与同一列表，并补齐和会、空降、殖民地独立、密码破译、政变、分享码、时代跃迁等解锁条件；音效/触觉/色盲/字体/小地图/NATO/战线箭头全部进入存档序列化。版本 5.5.30 / 371。\n"));
        card.addView(timelineRow(accent, "v5.5.29", "世界大战存档闭环：快速存档与本机备份改为完整局势快照，可读回国家、军队、经济、外交、科技、成就与时间轴；扩展面板新增快速读档、备份读档，开始页可继续快速存档；云存档更名为本机备份，避免虚假云端承诺；旧版仅天数存档会明确提示无法恢复。版本 5.5.29 / 370。\n"));
        card.addView(timelineRow(accent, "v5.5.28", "世界大战小屏适配：600–699px 宽度开始页改为双列，短屏压缩时代卡与标题，640×360 下四个时代全部可见；开始页保留纵向滚动兜底，极窄屏也能看到全部时代。结算弹窗改为限高并让战绩图区域独立滚动，亡国/胜利后顶部不再越界，底部“再来一局/继续观战”完整可见。版本 5.5.28 / 369。\n"));
        card.addView(timelineRow(accent, "v5.5.27", "世界大战布局修复：修正左侧工具轨在横屏下被拉成整屏宽、按钮压扁且透明区域拦截地图点击的问题；扩展快捷键移到底部工具行，移动端顶栏不再拥挤；结算页改为只生成一次，避免亡国/胜利后逐帧重绘造成卡顿。版本 5.5.27 / 368。\n"));
        card.addView(timelineRow(accent, "v5.5.26", "魔方细节修复：播放/跳步时套用配色不再出现“已套用”的误提示；返回键兜底增加请求令牌，避免极晚回调导致重复退出；备份校验补全源码包、完整包与官网包哈希；版本 5.5.26 / 367。\n"));
        card.addView(timelineRow(accent, "v5.5.25", "魔方稳定性增强：播放/跳步时锁定编辑，避免随机打乱、撤销、套用配色等操作打断动画；摄像头支持设备手电筒开关；内置页返回键增加 600ms 兜底，极端情况下不会卡在页面里；版本 5.5.25 / 366。\n"));
        card.addView(timelineRow(accent, "v5.5.24", "魔方还原器增强：新增随机打乱、步骤点击跳转、上一步/下一步和播放中锁定；内置页增加加载进度、返回键先关摄像头/色板、页面暂停自动释放相机；版本 5.5.24 / 365。\n"));
        card.addView(timelineRow(accent, "v5.5.23", "新增「魔方还原器」：内置单文件 3D 魔方，支持点选上色、长按六色板、自定义中心并保存配色方案、六面拍照识别与实时摄像头 3×3 自动抓取、合法性校验、自动求解和 3D 动画步骤；版本 5.5.23 / 364。\n"));
        card.addView(timelineRow(accent, "v5.5.22", "浏览器底部工具栏常显：新增 UA 按钮，历史/更多按钮在深色模式也能看清；UA 选择会记住，并新增随机电脑/手机/平板模式；版本 5.5.22 / 363。\n"));
        card.addView(timelineRow(accent, "v5.5.21", "默认访问密码调整；版本 5.5.21 / 362。\n"));
        card.addView(timelineRow(accent, "v5.5.20", "第 3 步 P2 打磨：14 个轻量工具页统一补主题、48dp 触控热区、无障碍描述、统一分享与状态恢复；修复二维码分享路径，天气增加离线缓存，安全护盾改后台扫描，单位换算统一 1024 进制，计算器/秒表持久化；系统关闭动画时自动降级入场动效。版本 5.5.20 / 361。\n"));
        card.addView(timelineRow(accent, "v5.5.19", "第 2 步 P0 批量接入：18 个 P0 页面统一接入 P0 运行时，自动记录进入/离开/低内存、设备摘要和上次模块；诊断 JSON 新增权限快照与上次页面。补录屏授权拒绝重试、自动点击开始确认、图标隐藏二次确认、应用备份批量确认与中断恢复、终端历史持久化、浏览器渲染崩溃恢复与「继续上次」、网盘解析异常兜底、下载失败分类、本地 AI 失败保留问题、服务器启停状态、虚拟麦克风权限替代路径、隐私报告分享等。首页新增「继续上次」卡片。版本 5.5.19 / 360。\n"));
        card.addView(timelineRow(accent, "v5.5.18", "第 1 步稳定底座：新增统一诊断日志（内存 400 行 + 512KB 文件轮转，不联网），崩溃堆栈接入日志；关于页导出的诊断 JSON 现在包含最近崩溃和最近日志，并新增「分享诊断文件」，可直接把 JSON 发给维护者。安装器补 Android 8+ 未知来源权限引导，权限被拒时给「去开启」而不是只报失败；卸载旧版增加二次确认和结果日志。版本 5.5.18 / 359。\n"));
        card.addView(timelineRow(accent, "v5.5.9", "轻量插件版：本体从 75.9MB 压到约 20MB，看见 LENS、物体识别模型、失控进化房型库、内置特权核心、黄历 1900–2100、世界大战、3D 枪战、手机归属地库改成「扩展插件」按需下载。扩展包是 zip，不装 APK、不加桌面图标，解压到应用私有目录；没装时入口会直接给下载提示。版本 5.5.9 / 350。\n"));
        card.addView(timelineRow(accent, "v5.5.8", "兼容修复：targetSdk 从 29 升到 33，去掉过期 SDK 的 lint 阻断；补上 Android 13 通知权限与分区存储的现有权限页兜底，公共下载目录不可写时自动落应用目录。更新兜底优先读 jsDelivr 上的 latest.json 动态清单，拿不到才回 v5.5.7 稳定版快照，不再只能指向同版本中间构建。115 分享命令链（115cdn.com/swxxxx-提取码）可直接识别。版本 5.5.8 / 349。\n"));
        card.addView(timelineRow(accent, "v5.5.7", "下载连接调度：新增全局连接预算、单平台/单任务三层配额，默认 16 条、可选 8/16/32，百度 / 115 / 迅雷不再写死 8 条；慢启动 4 条起步、按速度爬升，遇到 429/503 全局降速并冷却恢复，不再一次限流判死任务；新任务默认 4MB 分片，老任务保留 2MB 分片继续续传；修正连接数到 16 就显示“已满速”的文案，速度改为真实 MB/s；直链结果页新增 8/16/32 三档连接测速。版本 5.5.7 / 348。\n"));
        card.addView(timelineRow(accent, "v5.5.6", "网盘解析补完：下载内核改为用户自行切换（IK 分片 / 兼容单线程），任务表升级并保留老任务；网盘分享默认在应用内网页打开，WebView 注入 fetch / XHR / window.open / 资源时序钩子捕获动态直链，顶部“直链”可查看并直接下载；新增阿里云盘、天翼云盘、腾讯微云、沃盘、PikPak 识别与应用内兜底；123 / 百度 / 115 / 迅雷支持文件夹递归，网盘结果可勾选批量下载；媒体解析新增 TikTok / YouTube / Instagram / X / Facebook / Vimeo 通用 og:video 兜底。版本 5.5.6 / 347。\n"));
        card.addView(timelineRow(accent, "v5.5.5", "全功能入口冲突审计：合并个人中心与收藏的旧版重复页，个人中心改为新版玻璃页，去掉旧四栏底部导航；81 个入口逐一核对 ID / 名称 / Activity，确认无重复注册、无缺失页面；关于与更新、深色主题、本机自检只保留在「我的」页，资料、反馈、壁纸、插件、缓存、赞赏只保留在个人中心，减少重复入口。版本 5.5.5 / 346。\n"));
        card.addView(timelineRow(accent, "v5.5.4", "网盘登录页改为电脑版：账号中心的内置登录 WebView 和网盘分享页统一使用桌面 Chrome UA。手机 UA 下夸克 / UC 等站点会直接跳「下载 App」精简页，不渲染官方登录框；切到桌面 UA 后才显示扫码 / 账号登录。电脑版页面保留缩放和 Cookie / localStorage 读取，保存会话逻辑不变。版本 5.5.4 / 345。\n"));
        card.addView(timelineRow(accent, "v5.5.3", "黑客系统竖屏修复：竖屏时终端列被错误设成 0 宽 + 横向权重，实际只剩底层代码雨，启动日志和命令框全透明。改为竖屏 MATCH_PARENT 宽 + 高度权重 1，横屏仍保持 0 宽 + 横向权重；进入黑客系统即可看到启动日志、章节提示和命令输入框。版本 5.5.3 / 344。\n"));
        card.addView(timelineRow(accent, "v5.5.2", "全量文本校对：修正 AI 拍照页残留的“小艺”品牌、物体识别“退出上帝”和尺寸重复、指南针“8 字”校准、视频与 ZIP 结果里重复的“失败/成功”、壁纸“IK 3D壁纸”空格；统一 81 个入口 / 82 项功能口径、Wi-Fi 写法与工具描述中的中英文空格；本地 AI 补齐下载中心四个 GGUF 模型并显示可读名称；后台示例版本、开源申请模板和更新兜底同步当前版本。版本 5.5.2 / 343。"));
        card.addView(timelineRow(accent, "v5.5.1", "入口合并：上帝模式不再是独立工具，直接并进「物体识别」；识别页底部新增「上帝模式」开关，打开后在同一路相机上显示全屏 HUD（准星/网格/地平线/刻度）并临时隐藏状态栏与导航栏，关闭开关后恢复原系统 UI。Tools 注册表移除重复的 godmode 条目，Manifest 移除独立 Activity，旧页面类删除；本机模型、识别框和相机生命周期不变。版本 5.5.1 / 342。"));
        card.addView(timelineRow(accent, "v5.5.0", "插件与引擎第 6 步：新增 ParserPlugin 协议、插件注册表和插件管理页，内置七平台改为同一套插件路由；支持从本地导入 .apk/.jar 插件，可启停、删除、重新加载，导入前明确提示同进程同权限风险；不做插件市场，不自动下载。插件只处理链接到媒体结果，不接触 Cookie、账号和下载内核。新增 Native 引擎槽位做能力协商，未放自研 .so 时继续由 Java 多线程 / HLS / 合轨接管，BT 未启用。"));
        card.addView(timelineRow(accent, "v5.4.0", "媒体解析第 5 步：新增小红书、B站、快手、微博、AcFun、Pixiv 六个平台的本机解析；B站接 DASH 音视频并自动合轨，AcFun 支持明文 HLS，快手兼容掌上页 INIT_STATE；抖音补 WebView 兜底和动图 motionUrl，HTTP 取不到数据时用隐藏 WebView 钩住详情 XHR。图片可逐张保存或打包 ZIP，视频按平台要求带 Referer/UA 下载。"));
        card.addView(timelineRow(accent, "v5.3.0", "网盘下载第 4 步：蓝奏 / 蓝奏优享 / 小飞机 / 城通。新增蓝奏优享独立 apix 接口，目录递归、AES 签名和 302 取链；蓝奏经典版加 WebView 兜底和文件名识别；小飞机接入账号 userId，签名不再写死 null，并加 3 组 UA 轮换和 403/409 重试；城通只做 /f/ 单文件，/d/ 目录明确拒绝。账号中心扩到 12 平台。"));
        card.addView(timelineRow(accent, "v5.2.0", "网盘下载第 3 步：补齐百度 / 115 / 迅雷 / 光鸭 / 139。五平台加入统一识别和账号中心，登录只保存官方会话；百度、115、光鸭、139 接分享目录和取链，迅雷接 access token 取链。解析失败仍可回退浏览器，账号失效会提示重新登录。"));
        card.addView(timelineRow(accent, "v5.1.4", "网盘下载第 2 步：夸克 / UC / 123 账号中心。新增网盘账号库，网页登录后只保存 Keystore AES-GCM 加密的会话，不保存密码；支持多账号与主号切换。解析和下载优先用主号 Cookie，大文件不再被游客限制卡住。夸克 / UC 支持临时转存：建「IK临时转存」目录、转存分享文件、轮询任务、从自己网盘取链，下载完成 / 失败 / 取消后自动删除临时文件。123 本版先走账号直链。"));
        card.addView(timelineRow(accent, "v5.1.3", "网盘下载第 1 步：新增 download_task SQLite 持久化，任务、进度、平台、刷新引用、attemptGeneration 全部落库；PanDownloader 支持暂停/继续，2MB 分片 + 分片位图断点续传，重启后可从下载中心恢复。连接数按平台限制：夸克/123/小飞机/蓝奏 32，UC 16，城通/GitHub 8；429/503 按 15/45/120/240 秒退避，401/403/410 自动重新解析直链。下载期间启动前台服务、通知与 PARTIAL_WAKE_LOCK，切后台/锁屏继续跑。"));
        card.addView(timelineRow(accent, "v5.1.2", "安装器解除“只能装 IK 本体”的包名限制：外部导入的第三方 APK 会按第三方应用进入安装流程；遇到同包名但签名不同，不再只说“包名不一致”，而是明确提示“签名冲突”，可直接继续尝试或卸载旧版再装；pm 安装失败会把 update_incompatible / signature / 降级 / 空间不足翻译成可执行原因。网盘解析完成第 0 步重构：新增 PlatformResolver、ShareDoc、FileNode、DownloadSource、Account 与 PlatformRegistry，夸克/UC/123/小飞机/城通/GitHub/蓝奏 7 个平台改为统一适配器，旧 NetDiskResolver.Result/Item 保留兼容，解析行为不变。"));
        card.addView(timelineRow(accent, "v5.1.1", "小飞机网盘补完：改用官方设备标识 + 小写 chrome 设备参数 + devCode/devVersion 131，列表接口恢复返回真实文件；下载改 GET，按 YunGet 规则生成 downloadId/auth 双 AES 参数并解密 downloadUrl，公开分享可直接取直链下载；根目录与子目录递归最多 3 层。夸克/UC/123 需要登录或会员、城通需要验证码时，完整版下载统一跳系统浏览器，不再困在应用内 WebView。新增独立「开源声明与源码获取」页与 OPEN_SOURCE.md，源码索取邮箱 1693694791@qq.com；关于页重复的“进入更新中心”入口合并到版本行。"));
        card.addView(timelineRow(accent, "v5.1.0", "接入统一网盘解析：蓝奏、夸克、UC、123、小飞机、城通、GitHub 七平台；夸克/UC 分享会话与目录递归、123 列表与取链、小飞机登录提示、城通 altcha 识别、GitHub blob 转 raw/默认分支源码 zip；解析结果与下载进度全部改为液态玻璃卡片；工程加入 AGPL-3.0 LICENSE 与 NOTICE。"));
        card.addView(timelineRow(accent, "v5.0.88", "修复审计发现的确定性问题：下载中心首项改为读取官网 OTA / version.txt 的最新直链，不再硬编码失效地址；网络测速换用可用 CDN 节点并校验 HTTP 状态，403/断流不再显示 0.0 Mbps 完成；模拟通话补上 READ_CONTACTS 权限，通讯录选人可用；翻译改为 MyMemory 优先、Google/Lingva 兜底，超时缩短到 4.5 秒并缓存结果；物流查询改本地号段识别，不再空等缺 key 的快递100 接口；更新兜底同步到 v5.0.88 / 331。同步修正网盘、ZIP、虚拟麦克风、上帝模式文案与内置网页版本标签。"));
        card.addView(timelineRow(accent, "v5.0.87", "「链接解析」抖音分支改为本机直解：粘贴分享文案或短链后，自动展开 v.douyin.com、提取作品 ID、读取分享页 RouterData，把 playwm 换成 play 得到无水印 MP4；图文作品提取 images 原图，支持逐张保存或打包 ZIP。解析、Cookie 与下载全部走本机，不再请求 api.douyin.wtf 等第三方解析站；结果卡显示标题、作者、封面与实时进度，支持复制直链、复制作品链接和收藏。"));
        card.addView(timelineRow(accent, "v5.0.86", "模拟通话改成真注册：在系统「通话账号 / 拨号应用」里注册通话账号，账号名取 SIM 运营商名，用 TelecomManager.addNewIncomingCall 直接发起来电，由系统电话界面响铃、接听、挂断，不再只是 App 内假页面；上方新增账号状态与「打开系统通话账号设置」，首次需在系统里启用一次；系统不接管时仍回退本机全屏来电，不扣话费。检查更新整体换成新版液态玻璃 UI，检查、版本卡、更新说明、下载百分比统一，不再弹旧 AlertDialog 和白色进度条。3D 枪战与世界大战解除横竖屏锁定，补齐竖屏 HUD、短屏横屏武器条和横屏双栏布局；转屏时先压暗再淡入，WebView 重排不再卡在旧方向。玩机指令新增 30 条到 66 条，覆盖显示、系统、网络、电池、应用，全部支持回读、快照、撤销与一键还原。"));
        card.addView(timelineRow(accent, "v5.0.85", "入口与稳定性收尾：个人中心与「我的」页去重——检查更新/关于合并为「关于与更新」，个人中心只保留资料、反馈、壁纸、插件与显示缓存；房型库修正 2 条已不可见的 B 站稿件、统一五个平台口径、去掉占位邮箱并给每条外链加「搜同款」兜底；浏览器起始页恢复完整站点入口，后台入口改为仅本机可用的隐藏方式；黑客系统代码雨退到后台自动暂停，终端打字改为批量刷新，低端机不再卡在启动日志；世界大战换成作战档案式开始页与暖橙指挥 HUD，低配机自动降像素比、限特效、隐藏省名与模糊层，设置里可手动切「流畅/均衡」。"));
        card.addView(timelineRow(accent, "v5.0.84", "3D 枪战 UI 5.0：开始页改成暗区式行动准备大厅——全屏写实特遣队员、废弃仓库体积光、深灰褐与暖橙配色；左侧纵向「行动/装备/记录/设置」，顶部 IK 状态与设置，左下行动简报随模式实时改写，底部横向模式条与橙色「开始行动」，右下五人小队槽。新增装备/记录信息弹层，设置仍收在全屏抽屉；局域网面板、暂停、结算和局内 HUD 同步暖橙化。修复切回 5V5/局域网后仍沿用上一模式的问题。"));
        card.addView(timelineRow(accent, "v5.0.82", "世界大战运行期开销：删掉每帧把 80KB 存档读出来 JSON.parse 的旧逻辑（原来每秒约 18 次），改为只在开局/放弃时刷新继续条；自动存档加 6 秒墙钟限频，高倍速不再每 0.6 秒写一次 localStorage。引擎侧关系记忆跳过 25 以下且非交战的组合，敌国列表按战争版本缓存，单日 tick 9.6ms→4.5ms（第 300 天）、10.2ms→3.8ms（第 860 天）。军团徽标压到国名时立即重排静态层，平时每 6 天刷新。"));
        card.addView(timelineRow(accent, "v5.0.81", "世界大战覆盖层再拆层：箭头/国名/围城与军团徽标分到两张离屏画布，静态层只在相机、战局或每 12 天变化时重排，军团徽标每 tick 轻量更新；3200 档每日覆盖层重绘约 4.9ms→0.6ms，6000 档约 5.4ms→1.1ms。拖拽/缩放仍只做贴图，松手补清晰帧。"));
        card.addView(timelineRow(accent, "v5.0.80", "世界大战性能深度优化：地图路径改世界坐标缓存 + 相机变换绘制，世界视角 drawMap 16.2ms→1.8ms、1500 档 6.6ms→0.8ms；地图层像素比降到 1.35；战争关系按天缓存；兵牌去掉模糊阴影；国名宽度缓存。3D 枪战 UI 3.0：开始页重做为作战终端，标题/模式/四项数据/开始按钮首屏可见，全部设置收进“对局设置”折叠抽屉，统一深色下拉与滑杆，修复加载后停在设置中段；局内 HUD 重新分区——左上状态与小队指令、右上弹药与雷达、右下战斗簇，开镜/换弹/跳跃/蹲下/手雷/探身不再互相压盖，武器切换独立贴右。"));
        card.addView(timelineRow(accent, "v5.0.79", "本地 AI 修复 read interrupted：改字符级实时流式读取，90 秒无输出自动停止并保留已生成内容，思考气泡可点按中止，加 --single-turn 不再等交互输入。本地工具：入口改为本机隐藏方式，密码存本机可改、掩码输入、错 5 次锁 60 秒；一键发版联动 version.txt/首页 OTA/README/公告并回拉自检；公告支持草稿与历史；搜索命中数并自动跳转；设备区支持复制/导出诊断、长按复制字段；去掉外部统计连接。黑客系统恢复直接输命令：新增内存假文件系统，支持 ls/cd/cat/ps/uname/ifconfig/nmap/ssh/sudo/echo/find/grep 等常见命令，进页面自动聚焦并弹键盘，全部为本地模拟回显。"));

        card.addView(timelineRow(accent, "v5.0.78", "安装器修复 Failure [null]：装前解析包名/版本、降级明确提示、失败给出可执行原因；五子棋可停止思考；房型库内置搜索与收藏；奶蛙饿/闷本地提醒；世界大战加载进度与失败重试；模拟通话圆形头像+记录导出；帧率 60 秒曲线与 1% Low；应用列表按体积/安装时间排序；壁纸模糊/暗化；服务器访问密码与 8 连接上限；长截图中断可续拼；全景失败可重拼；视频封面时间轴选帧；自动点击坐标按百分比存储；核心心跳检测；本地 AI 双模型切换；终端多会话；视频裁剪双滑块。"));


        card.addView(timelineRow(accent, "v5.0.77", "第二轮复查收尾：下载中心限速（512KB–5MB/s）；浏览器满标签自动回收、书签可单条删除；广告拦截规则支持网址热更并即时生效；我的文件接入回收站（可还原/清空）；设备检测新增温度/内存实时走势；应用备份加体积校验与 MD5；历史今天关键词搜索；时光计算器工作日统计；扫码支持相册识码；看见失败重试与自定义地址。"));

        card.addView(timelineRow(accent, "v5.0.76", "82 项复查落地：天气城市搜索/记忆/空气质量；翻译 7 语言三源长文；物流自动识别+内置查询+历史；单位换算双向 8 大类；手机变电脑自适应+搜索+最近；小游戏/网页游戏后台暂停；跑分可取消；小AI 流式；录屏清晰度/码率；外观恢复默认；护盾与隐私打通；秒表计次差值；计算器历史；文本编辑器草稿+字数；设备信息复制；网页应用可编辑；弹幕镜像；屏幕检测灰阶+多点；每日一签连续天数；电池续航估算；分贝校准；录音波形+暂停；测速历史；ZIP 进度；无线调试长按粘贴；关于页诊断导出；图标隐身清单导出；归属地批量；安装器包名+签名校验；宠物尺寸+开机自启；指南针精度提示。"));

        card.addView(timelineRow(accent, "v5.0.75", "全站文案与版本核对：官网 79→82 项、APK 体积/MD5/更新说明指向修正，关于页补 5.0.66–5.0.75 记录，内置兜底更新信息同步到 5.0.75，世界大战战报页脚不再写死旧版本。"));
        card.addView(timelineRow(accent, "v5.0.74", "世界大战「战争纵深」100 项全部落地：兵种细分、编成模板、经验与弹药粮秣、炮火准备、空袭工业、夜战、渡河架桥、轮换与野战医院；工厂/运输队/港口/债券/石油储备/粮食配给/劳动力/工厂后撤、四系科技/实验室/生产许可/全军维修/轨距改造；使馆/保障独立/志愿军/情报网/破译；治安/掠夺/民族政策/重建/教育/紧急状态；事件 DSL/数值偏差/种子/战报；成就/统计/多语言/色盲/字体缩放/横竖屏/小地图/NATO 图标/战线箭头/音效分级/触感/快捷存档/云存档/新手引导/难度滑杆。"));
        card.addView(timelineRow(accent, "v5.0.73", "横屏简洁版：横屏下顶栏单行、国家卡改右侧窄面板、缩放按钮竖排居中、底部四页签压缩到 32px，战局中枢自动两栏；竖屏不变。"));
        card.addView(timelineRow(accent, "v5.0.72", "仿《世界征服者》版式：顶部常驻资源与兵种条、左上国旗国名、地图单位小方旗 + 兵力数字、底部「概况/经济/外交/军事」四页签，数值全部取真实国家状态。"));
        card.addView(timelineRow(accent, "v5.0.71", "世界大战补齐 19 项：两栖登陆、持续制空、幽灵兵力、和约条款正文、五维战力雷达、通知中心、财政 30 天预测、贸易流向、历史/架空/末世剧本、铁人、挑战目标、每日种子、双人热座、战术学院、内阁部长事件、双击缩放、一键补兵/升科技、时代配乐、崩溃日志导出。"));
        card.addView(timelineRow(accent, "v5.0.70", "世界播报改每 5 年并可回看，复盘/工程/情报 24 项：信誉分、占领成本、战损交换、失败复盘、铁路运河要塞、锋面与雨季、兵员人口联动、间谍网点、制裁黑市、事件后果预告、AI 照会语气、接力码、整局 CSV、30 秒战线回放、军团改名、国家百科、护眼与节日主题。"));
        card.addView(timelineRow(accent, "v5.0.69", "深水区 70 项收尾：盟约三型、盟友求兵索地、最后通牒、多边和会、国际裁决、裁军、租借、雇佣兵、非军事区、附庸上贡、流亡政府、殖民地独立、民族公投、内战和谈、联合制裁、重建赔款配给黑市罢工政变大选联姻、空降港口要塞战备联合指挥野战医院老兵密码破译假情报通信干扰雷达、人物登场历史条约架空分支多结局时代跃迁、AI 记忆筹码分兵主攻信任、成就与统计档案。"));
        card.addView(timelineRow(accent, "v5.0.68", "蓝色海洋地图 + 世界扩展面板：深海/羊皮纸/雷达/极夜四套皮肤，回归线/时区/晨昏线/积雪/冰盖/城市灯光/兵力密度/伤亡热力/战线箭头/战争迷雾图层，季节天气与省份资源、补给线、民转军与三级动员、部长与关税、占领治理与抵抗度、空袭封锁间谍宣传制裁、集团军群与将领、排行榜与战报导出。"));
        card.addView(timelineRow(accent, "v5.0.67", "世界大战 28 项：四大时代历史事件链、新手引导、三档难度、历史准确模式、四系科技树、农田工坊要塞、将领系统、战报时间轴、每周简报、成就与结局评级、三槽存档与 JSON 导入导出、谈判赔款割地、国家详情、战争分数、前线虚线、三种着色、叛军分裂、条约背叛、兵种克制、旗帜图鉴、亡国档案、国家搜索、区域聚焦、时间轴回放。"));
        card.addView(timelineRow(accent, "v5.0.66", "世界大战 7 项：每 5 天自动存档与续玩、现代战争疲劳与冷却、古典部落拆分、金库税收征兵与科技升级、同盟同色描边与阵营面板、白和平/赔款/割地、进军箭头与围城进度、目标条与结算卡。"));

        card.addView(timelineRow(accent, "v5.0.62", "玩机指令底栏按参考改成白磨砂玻璃：白色低透明度 + 34px 背景模糊 + 190% 饱和 + 顶部高光，内容区底部留白从 150px 收到 104px，卡片滑动时从玻璃下面穿过、模糊透出；浅色白玻璃配深字，深色淡白玻璃配亮字。"));
        card.addView(timelineRow(accent, "v5.0.61", "玩机指令底栏改为真透明玻璃：低透明度分层 + 30px 背景模糊 + 顶部高光边，浅色下透出白玻璃、深色下透出暗玻璃，不再是一块实心黑；一键还原/撤销/回滚三键同步玻璃化。"));
        card.addView(timelineRow(accent, "v5.0.60", "修复 AI 拍照相机打开失败（预览就绪后再开、失败回退默认摄头、每次拍照恢复预览、连拍节流）；浏览器加加载进度、安全锁标、地址联想、页内查找、阅读模式、无痕、左缘右滑返回、长按链接菜单、下载接管、本站放行、书签、缓存清理、新起始页；全局加设计令牌、页面转场、数字等宽、48dp 热区、关闭可撤销；本地工具加搜索、区块折叠、发布检查清单。"));
        card.addView(timelineRow(accent, "v5.0.59", "收尾 32 项全部落地：3D 加武器配件、生存波次曲线、击杀回放、左右手触控分区、延迟补偿、观战换人、画质预设、伤害合并、敌人网格降复杂度、训练场无限弹与靶子复位；金属探测加静止判定、CSV 导出、深色主题、横屏布局、曲线降频；全景改逐帧落盘、按 FOV 精确重叠、360°/竖幅双模式、取景栅格；AI 拍照加 HDR 包围曝光合成、连拍择优、滤镜与水印；广告拦截加 CNAME 伪装探测、外观过滤、按站点 Top、省流估算、Worker 覆盖、规则自测。"));
        card.addView(timelineRow(accent, "v5.0.57", "玩机室 25 项：撤销前校验当前值（被手动改过先问再覆盖）、快照显示时间与过期、批量事务失败自动回滚、执行前预览将改项并跳过已达标、拼音首字母搜索、历史失败筛选与一键重跑、电量/亮屏条件规则、导入配置带机型校验、高风险项 15 秒自动还原、跟随系统浅色与字号、当前状态报告一键复制、单项恢复默认、命令原文复制、root 兜底与掉线重试、快照上限提示、规则前台 15 秒检查。"));
        card.addView(timelineRow(accent, "v5.0.56", "全项优化：下载中心改前台服务，切后台/锁屏不再被系统杀；终端输出合并 80ms 节流，logcat 不再卡 UI；图标隐身原地切换 alias 不重建任务；3D 拆成 fps3d.game.js + 启动骨架屏；局域网改 WebSocket 推送（不再轮询）；玩机室加整体回滚；黄历扩到 1900–2100 共 201 年、按年懒加载；AI 拍照前置镜像；模拟通话自动补归属地并走通话音轨；灵动岛过滤常驻通知与重复；黑客系统加成就；到账提示音加音调/引擎选择与同额去重；五子棋置换表与开局库；虚拟麦音效预设；更新包断点续传；新增崩溃本地采集。"));
        card.addView(timelineRow(accent, "v5.0.55", "新增黄历（2024–2036 共 4749 天：农历干支、建除十二神、宜忌、冲煞、吉时、财喜福方位、彭祖百忌、值神、星宿、纳音、节气，可切日/跳日期/分享/复制）；3D 枪战 100 项：三把枪与换枪、刀/手雷（破片·闪光·烟雾）、护甲头盔、开镜/命中反馈、占点/爆破/生存/靶场/60秒挑战五种模式、AI 听觉包抄手雷狙击与 Boss 波、记分板（Tab）、成就与每日任务、击杀播报与连杀、战绩统计与分享卡、房间码联机/延迟显示/断线重连/快捷报点、3D 方位音效与脚步心跳、画质/帧率/阴影/雾/准星/灵敏度/音量设置、配置导出导入、首次引导与退出确认、高温低电自动降画质。"));
        card.addView(timelineRow(accent, "v5.0.54", "八个内置功能共 200 项优化：黑客系统改为纯模拟（矩阵雨、四章剧情、伪造时间线、命令历史/补全/宏、导出）、到账提示音（自绘键盘、中文读法、模板、排队播报、音量还原、导出音频、联动虚拟麦）、AI 五子棋（三档强弱、α-β 四层、威胁评分、棋风、悔棋提示换边、双人/回放/禁手/让子/复盘/SGF）、模拟通话（通讯录头像、铃声震动、DTMF、记录回放、来电场景、锁屏、二次来电、降噪底噪）、灵动岛（App 图标、角标、音乐、通话、充电、下载、倒计时、网速、温度、快捷开关、皮肤/位置/透明度）、AI 拍照（比例预览、前后摄、闪光、对焦、变焦、倒计时连拍、网格人脸框、相册落盘）、下载中心（队列并发、断点续传、暂停取消、仅 Wi-Fi、镜像重试、通知与灵动岛进度、直链、文件管理、历史）、局域网传文件（PIN、二维码、mDNS、Range 断点、多选打包 zip、拖拽上传、新建/重命名/删除、连接数、实时进度、自动关闭）。"));
        card.addView(timelineRow(accent, "v5.0.53", "玩机室整页重做并补齐 29 项：改前快照与单条撤销、改完回读校验、分辨率/密度 15 秒保护条、游戏/省电/演示场景、重启恢复标注、常用置顶、执行历史、能力探测、授权前置、值守模式、只看已改动、风险分级、冲突提示、自定义命令白名单、剧本回放、执行预演、定时与充电触发规则、多用户、配置导入导出、自然语言输入、拼音搜索、状态点、防连点、长按看原理、跳转终端、桌面快捷方式。"));
        card.addView(timelineRow(accent, "v5.0.52", "检查更新等旧页面统一换玻璃 UI；3D 枪战加输入低延迟、抛壳弹孔、死亡血雾、光照预设、色弱高亮、探身、冲刺滑铲、队友指令、战术轮盘、LAN 房间设置、后台暂停、上下文恢复、配置导出导入。"));
        card.addView(timelineRow(accent, "v5.0.51", "刷新桌面不再报 Permission denied：华为拦截 am force-stop 后，自动改成把 HOME 重新拉到前台让桌面重读图标，两种都无效才提示手动处理。"));
        card.addView(timelineRow(accent, "v5.0.50", "底部导航改成真正的玻璃条：底色透明度 32%（亮色 55%），顶部三道高光、底沿内阴影、贴内沿冷光边，滚动时能看到后面的模糊背景，图标文字仍清晰。"));
        card.addView(timelineRow(accent, "v5.0.49", "玻璃再升级：卡片底色透明度降到 27%（亮色 47%），顶部高光加强、加一条贴内沿的冷光折射边，玻璃有厚度而不只是磨砂；3D 新增开镜与命中伤害飘字（爆头单独配色），开镜时 FOV/灵敏度/后坐力联动。"));
        card.addView(timelineRow(accent, "v5.0.48", "全量审查修复：相机预览尺寸空指针、全景拼接空列表崩溃、搜索大小写本地化、ADB 密钥空值；3D 枪战新增开镜（FOV 收窄 + 灵敏度/后坐力下降），并修好设置页复选框压字、滑杆过细的问题；内置网页修掉移动端横向溢出。"));
        card.addView(timelineRow(accent, "v5.0.47", "终端体验优化：新增常用命令面板（改密度/恢复密度/隐藏导航/显示导航/电池/内存/杀后台/清缓存）一键填命令，本机命令显示耗时，输出可一键复制，超时给出拆分建议。"));
        card.addView(timelineRow(accent, "v5.0.46", "终端补齐收尾：远程 ADB 每条命令执行完回到提示符，不再出现「命令敲完没反应」的错觉；本机模式提示更明确。"));
        card.addView(timelineRow(accent, "v5.0.45", "终端改为默认本机执行：走已激活的特权核心在本机直接跑 shell，不用连电脑、不用配对；「内置特权」页新增「打开终端」入口，历史命令可回填，远程 ADB 连接保留为可选开关。"));
        card.addView(timelineRow(accent, "v5.0.44", "新增「终端」：甲壳虫式 ADB 终端，直接输入 IP:端口 就能连目标设备跑 shell（自建 RSA 密钥，首次连接在对方设备上点「允许 USB 调试」即记住），也能切「本机模式」用 Shizuku 在本机执行命令；带快捷命令（设备型号/第三方应用/电池）和清屏。"));
        card.addView(timelineRow(accent, "v5.0.43", "修无线调试授权状态来回跳：授权一旦确认就锁住，不再因为 Shizuku 服务端同步延迟退回「待授权」；进入页面发现待授权时只自动复查一次（0.9 秒后），不再反复刷新。状态说明里补上「关掉 IK 后核心变未激活」的处理路径：应用启动管理里把核心设为手动管理、允许自启动和后台活动。"));
        card.addView(timelineRow(accent, "v5.0.42", "UI 特效 + 3D 手感一版：所有页面换成淡入上浮转场，页内卡片改成错峰浮入（带轻微 3D 翻角），切换不再硬切。3D 枪战摇杆加 9% 死区与推力曲线（轻推不抖、推到边缘才提速），移动输入做 10 帧平滑；连发后坐力改第一发最抬、逐发递减并左右交替，蹲下时后坐力降 22%；命中标记带弹跳、跳跃落地加镜头下沉，灵敏度按 1.25 次幂曲线（低敏更精细）。"));
        card.addView(timelineRow(accent, "v5.0.41", "核心伪装加「隐身」：7 个 alias 全关，桌面不留任何图标，需要时回 IK 里一键恢复；伪装面板排成 8 格（原图标/隐身/计算器/相册/文件管理/相机/天气/设置），状态栏会直接显示「已隐身（桌面无图标）」。"));
        card.addView(timelineRow(accent, "v5.0.40", "修核心伪装图标在华为上变两个图标：真机复现是「提示切换成功，桌面上原图标和伪装图标同时在」。原因是 7 个 alias 在一次刷新里同时「关旧开新」，华为桌面只加新图标、不删旧图标。改成两阶段切换（先全关 → 等 0.9 秒让桌面移除旧图标 → 再开目标别名），并新增「桌面留了旧图标？点这里刷新」，有 Shizuku 时直接重启桌面进程重建图标列表，没权限则提示长按拖走或重启一次手机。"));
        card.addView(timelineRow(accent, "v5.0.39", "全量液态玻璃 + 3D 枪战跳跃/蹲下/局域网单挑：主界面卡片与底部导航统一改成更透的三层高光玻璃，外投影加深、边缘亮线加粗，背景补蓝紫环境光和底部暗角，不再是一层实心深色卡。3D 新增跳跃与蹲下（视高、移速、镜头同步），键盘 V/C 与触屏玻璃按钮都能用；新增真局域网 1v1，同一 Wi-Fi 一台开房、一台输入 IP 连接，TCP 直连同步位置/朝向/血量/击倒，先到 10 杀，真人对手显示在雷达上。"));
        card.addView(timelineRow(accent, "v5.0.38", "3D 枪战 2.0 + 全量 UI 体验优化：修复难度波次从不推进的旧 Bug，现在每 4 个击杀提升一档，突击兵/重装兵按波次出场；枪口新增真实后坐力与回正曲线，不再只有枪模动画；AI 子弹复用几何与材质，连续交火不再反复创建销毁；新增击杀信息流、换弹进度条、命中反馈和 5V5 难度显示。开始页重做为玻璃战术面板：击杀目标/队友/敌人/爆头倍率一屏可见，灵敏度、陀螺仪、反转、校准收进同一张设置卡；HUD、摇杆、射击键、雷达全部适配安全区，横屏小屏不再压边。同步修纯陀螺仪机型的 X/Y 轴映射，避免只有旋转矢量机型才不飘；WebView 固定 100% 字号，系统大字体不再撑歪 HUD。"));
        card.addView(timelineRow(accent, "v5.0.37", "华为真机核心图标仍切换失败：v1.3.1 只走显式广播，华为 ROM 把跨应用广播拦掉，核心根本没收到。核心升到 v1.3.2，新增透明 IkAliasActivity 前台兜底：广播 1.4 秒没反应就显式拉起核心自己的 Activity，由核心用自己的包身份改 7 个 alias，全程不走 Shizuku / pm；同时把核心页的错误提示改成可操作的「允许核心自启动」，并动态显示当前核心是否具备前台兜底。玩机指令补上参数校验（密度/分辨率/电量/温度/熄屏/刷新率/开关只收合法值），一键授权改为只 grant 清单里真实声明的 dangerous 权限，不再把不存在的定位权限算进去、也不再部分成功还报成功。虚拟麦克风文案收紧为只用录音库提前录好的音频。"));
        card.addView(timelineRow(accent, "v5.0.36", "修华为/部分 ROM 核心伪装图标切换失败：旧方案让 Shizuku 用 pm 改别的应用组件，华为直接抛 SecurityException，pm / cmd package 又没有 set-component-enabled，所以必失败。核心升级到 v1.3.1，新增 IkAliasReceiver，由核心用自己的包身份改自己的 activity-alias，完全不走 Shizuku；IK 发广播后校验 7 个 alias 的真实启用状态，成功才提示。顺带修录音重封装的 sample flags，避免 MediaMuxer 把加密/部分帧标志当成 BUFFER_FLAG 写入导致封装失败。"));
        card.addView(timelineRow(accent, "v5.0.34", "新增「玩机指令」：用 Shizuku 的 shell 身份，把动画速度、字体/密度、深色模式、触摸点、充电常亮、峰值刷新率、伪装电量、电池状态、省电白名单、沉浸状态栏、锁屏、熄屏时间、触感、Wi‑Fi/数据/飞行模式、私人 DNS、IK 权限、后台运行、模拟位置、通知权限做成 36 条免 root 指令。页面换成深色玻璃 + 冷光渐变，支持搜索、分类、状态回显、危险操作二次确认和一键还原；录音替换支持选音频重封装 M4A 覆盖最近录音，原文件自动 .bak。所有 shell 指令走 Java 白名单，页面不能执行任意命令。"));
        card.addView(timelineRow(accent, "v5.0.35", "修玩机指令：状态读取延长到 15 秒，Shizuku 未连接/未授权先明确提示，不再让指令假装执行；执行结果判断统一拦掉 exit 255、异常和超时；充电常亮改为 AC+USB+无线都生效；一键还原补齐模拟位置、后台运行、通知、悬浮窗、未知来源和私人 DNS 指定服务器。新增「虚拟麦克风」：录音库可录制/导入/选择任意音频，支持循环内放试听和替换最近录音，原文件 .bak；明确标注第三方 App 麦克风注入需 root，不再把录音替换伪装成系统麦克风。实时变声器重做玻璃 UI，修缓冲区溢出、停止时 AudioTrack 崩溃和权限拒绝后的死状态。"));
        card.addView(timelineRow(accent, "v5.0.34", "UI 2.0 全量统一：主界面工具数改为实时 82 项，底部导航选中态重做，工具分类改成玻璃分段控件，首页新增工具 / 指令 / 游戏数量条。早期 40+ 个 Java 功能页统一继承 BaseActivity，并加了一层兼容皮肤：浅色旧页面自动换冷光渐变背景、白卡换液态玻璃、深色主题下自动纠正深色字；广告拦截、帧率监测、安全护盾、强制旋转、灵动岛按新设计重画，补齐返回胶囊与大标题。功能逻辑不动，只改外观与交互动效。"));
        card.addView(timelineRow(accent, "v5.0.32", "核心伪装图标换成真正能落地的方案：把内置核心升级到 1.3 并标记为可调试，Shizuku 的 shell 才有权限改它的 activity-alias；同时把核心 MainActivity 改回 exported，伪装图标点击能正常拉起。修复失控进化房型库把 file:///android_asset/index.html 拼成 https://file///... 导致 ERR_NAME_NOT_RESOLVED；Shizuku 状态不再把 attach 未完成误判成未运行，关/开授权后回来自动重新 attach 并比较外部 Shizuku 与内置核心两边的权限。"));
        card.addView(timelineRow(accent, "v5.0.31", "3D 枪战专项优化：陀螺仪加 0.00015rad 死区，抑制手抖和零漂；玩家与 AI 不再互相穿透，AI 分离后会重新推墙；敌人中距离交火会横向拉枪线，队友会侧移而不是站桩；换弹改为游戏内计时，暂停/倒地不再偷偷完成；斜向移动不再加速；WebGL 被系统回收时给明确提示；动态分辨率会在帧率恢复后自动升回；补开始页横屏滚动、失焦清空按键、复活重置陀螺仪累计。"));
        card.addView(timelineRow(accent, "v5.0.30", "核心伪装图标切换失败：之前先试 set-component-enabled，Android 12 的 pm 不支持这个子命令，返回后又被 fallback 误判。现在优先用 pm enable/disable 的 package/class 形式；先打开目标 alias，再关旧 alias，避免中途失败桌面没图标；失败弹完整命令返回，方便按 ROM 定位。"));
        card.addView(timelineRow(accent, "v5.0.29", "修外部 Shizuku 已授权、IK 仍显示未授权：外部 Shizuku 和内置核心都会向 IK 送 binder，后到的会覆盖前面的。IK 之前只要 pingBinder 通了就不再向外部 Shizuku 要 binder；如果当前拿的是核心 binder，却去 Shizuku App 里授权，checkSelfPermission 查的仍是核心，所以永远未授权。现在回前台和无线调试页会同时比较两边权限：核心已授权就保留，外部已授权就切到外部，两边都授权优先外部；启动也做一次校正。"));
        card.addView(timelineRow(accent, "v5.0.28", "内置特权页新增「核心版本与更新」：显示内置核心和已装核心版本，发现新版可直接覆盖安装，数据保留；核心升级到 1.2。新增核心伪装图标，可把桌面上的「IK 特权核心」换成计算器、相册、文件管理、相机、天气、设置；另加「应用伪装」，可给任意已安装应用生成自定义名字和图标的桌面入口，不改原应用。"));
        card.addView(timelineRow(accent, "v5.0.27", "修 Shizuku 授权反复失败：attachApplication 事务码之前被改成 17，实际 AIDL 是 18，17 是 shouldShowRequestPermissionRationale，服务端根本没完成 attach，所以 Shizuku 里开关打开、IK 仍显示待授权，反复重启偶尔才成功。现在改回 18；连接必须等 bindApplication 回调；授权状态改成 1.5 秒缓存，id 探测移到后台，不再在 UI 线程卡 10 秒。"));
        card.addView(timelineRow(accent, "v5.0.26", "修复切换桌面图标后，过一会儿旁边又多出一个原版 IK 图标：启动时校正 alias 的旧代码只遍历了前 15 套，选中 Theme/Cloud/Shop/Chat/Map/Mail/Translate/Health 时会被误判为「一套都没开」，又把 Default 打开。现在遍历全部 23 套，只保留当前选中的 alias；图标隐身时跳过校正。"));
        card.addView(timelineRow(accent, "v5.0.25", "修复失控进化房型库 404：房型库是内置 assets 单文件页面，但 WebView 之前只在 type=html 时允许 file 访问，type=url 打开 file:///android_asset/index.html 被直接拦截成 404。现在只对 android_asset 地址放行，外部 file:// 仍拦截。"));
        card.addView(timelineRow(accent, "v5.0.24", "图标隐身重做：第三方优先 pm hide 整包隐藏，桌面、设置应用列表、最近任务一起消失；pm hide 被 ROM 拦截时退回整包停用/组件停用。隐藏失败改为完整错误弹窗，不再只弹被截断的 Toast。隐藏 IK 自己会先广播删除桌面旧快捷方式，避免旧图标点开跳应用详情；隐藏后回桌面属正常，恢复走通知栏或拨号 *#*#9527#*#*。IK 自身设置列表仍会留一条，这是 Android 普通权限限制。"));
        card.addView(timelineRow(accent, "v5.0.23", "安装/更新优先走无线调试：Shizuku 已连接且授权时，内置核心、IK 更新、安装器、备份恢复、下载 APK 全部用 pm install -S 静默装，不再要求未知来源、不再弹系统安装页；失败带原始错误回退系统安装器。"));
        card.addView(timelineRow(accent, "v5.0.22", "图标隐身 pm disable 被 shell 拒绝（state 2 / exit 255），三处全部改为 pm disable-user（state 3）；隐藏 IK 自己先切到非 alias 的 SplashActivity 再停 alias，不再被踢回桌面、最近任务不再落到应用详情。"));
        card.addView(timelineRow(accent, "v5.0.21", "Shizuku v13 的 attachApplication 官方事务码是 17，旧代码写成 18，事务静默失败导致 IK 从未注册成客户端；已改 17 并用 dexdump 核对编译产物。"));
        card.addView(timelineRow(accent, "v4.5.60", "3D 枪战 88×88 竞技场重做对称地形：中心 5V5 出生广场，内圈四向矮墙、中圈四座集装箱、外圈残墙与补给箱，取消随机掩体，双方路线更公平；雷达直接绘出全部场内掩体，AI 增加绕障航点，不再卡墙、不再退到边界角落；队友近身不再后撤，交火节奏更紧凑"));
        card.addView(timelineRow(accent, "v4.5.59", "3D 枪战地图改为 88×88 封闭竞技场：四周新增 2.25 米实体边界墙，玩家、AI、子弹和视线都过不去；边界墙带琥珀色顶灯与灯柱，雷达新增黄色虚线地图边界；地面加硬化地坪与网格，出生点、补给点和复活点都限制在场内"));
        card.addView(timelineRow(accent, "v4.5.58", "3D 枪战陀螺仪左右方向修正，默认右转即右看；新增左右/上下独立灵敏度滑杆（左右 0.5–3.0、上下 0.5–2.5），开始页和战斗中都加了「校准归零」，校准不再把准星强行拉平"));
        card.addView(timelineRow(accent, "v4.5.57", "3D 枪战改为 5V5 团队战：你 + 4 名 AI 队友对 5 名 AI 敌人；队友会找最近敌人、拉枪线、隔墙不开火并自动补位，敌方会转火队友；先到 20 杀，玩家倒地 2.6 秒后带 1.4 秒保护复活，雷达新增队友蓝点"));
        card.addView(timelineRow(accent, "v4.5.56", "3D 枪战跑帧优化：移动、敌人、子弹、视线检测复用向量与射线，雷达降到 30fps 绘制；高 DPR 手机关闭 MSAA 省填充率，保留动态分辨率"));
        card.addView(timelineRow(accent, "v4.5.55", "首页搜索改为 160ms 防抖，连续输入不再每一帧重绘全部结果；底部说明改为「核心能力本地运行 · 网页功能需联网」，看见网页版与其他功能保持不动"));
        card.addView(timelineRow(accent, "v4.5.54", "按你的要求把「看见」改回以前的 youlongtool.com/shangdi.html 网页版，保留摄像头权限与页面交互；其他功能不动"));
        card.addView(timelineRow(accent, "v4.5.53", "3D 枪战陀螺仪默认上下方向改为「抬头抬枪口」，保留「上下反转」与「校准」作机型兜底；应用备份补真实恢复：单 APK 走系统安装器，拆分包 ZIP 写入 PackageInstaller 会话；首页滚动视差、工具卡 3D 倾斜按压；保留本机视觉与权限修复"));
        card.addView(timelineRow(accent, "v4.5.52", "应用备份从「只能导出」补成真正可恢复：单 APK 走系统安装器，拆分包 ZIP 解出 base + split 写入 PackageInstaller 会话；首页加滚动视差、工具卡 3D 倾斜按压；保留 4.5.51 的本机视觉、权限修复与陀螺仪反转/校准"));
        card.addView(timelineRow(accent, "v4.5.51", "看见改为本机视觉，断网也能识别；全景拍照与实时变声补运行时相机/麦克风授权；本机自检新增「修复权限 / 打开系统设置」；3D 枪战新增陀螺仪上下反转开关与校准；首页新增斜向高光扫过、折叠面板淡入、底部导航渐变选中动画，并修正口号文案"));
        card.addView(timelineRow(accent, "v4.5.50", "3D 枪战陀螺仪上下方向反转修正；计算器改为真实表达式解析，不再永远显示 0；录音机补运行时麦克风授权；局域网大文件上传改为流式落盘，避免 80MB 整包 OOM；应用备份补存储权限、批量进度与拆分包 ZIP；检查更新统一走内置兜底，上传新增第三个备用服务；新增「本机自检」与全站入场/卡片/按压缩放动画"));
        card.addView(timelineRow(accent, "v4.5.49", "3D 枪战新增原生陀螺仪瞄准，开始页可开关并记住设置；我的页补回「关于 / 检查更新」入口并显示当前版本；金属探测仪补全用途与适用边界说明；APK 上传改为固定长度流式 multipart，带进度，不再整包进内存"));
        card.addView(timelineRow(accent, "v4.5.48", "AI 构图相机修复人脸回调在相机线程直接改 TextView 导致的 CalledFromWrongThread 崩溃；补相机权限申请、后台释放与回前台自动重开；拍照回调和快门失败提示统一回主线程"));
        card.addView(timelineRow(accent, "v4.5.47", "修复扫码页 SurfaceView 高度为 0 导致只有底部面板、看不到取景画面；权限授予后自动重开相机，打开失败立即释放。更新兜底版本码从 217 修正到 227，官网不可达时不再误判已是最新"));
        card.addView(timelineRow(accent, "v4.5.46", "本机视觉相机改为仅前台占用：切后台立即释放、回前台自动重开；未授权时不再先弹 Permission Denial；相机参数异常会完整释放。修复本地模型断点续传遇到服务器忽略 Range 时把整包追加到旧分片、导致模型损坏的问题"));
        card.addView(timelineRow(accent, "v4.5.45", "3D 枪战第三轮：键鼠/触控双操控、得分与连杀、弹药/医疗掉落、雷达、波次进度、掩体近战判定；修复重开后计时器串场与近身伤害穿墙；上帝模式改本机 AI 视觉，不再跳官网；文案统一 76 项/IK工具箱"));
        card.addView(timelineRow(accent, "v4.5.44", "修复 3D枪战/帧率监测重复 id、视频剪辑重名、游戏库 tab 无响应、强制竖横屏命名；广告拦截新增本次运行拦截计数；本地工具支持免 Token 导出公告"));
        card.addView(timelineRow(accent, "v4.5.36", "新增上帝模式（本机视觉入口）、强制横屏、帧率悬浮监测、安全护盾本机权限扫描、桌面宠物；灵动岛补外观尺寸滑杆与音量/响铃/解锁/锁屏事件上岛"));
        card.addView(timelineRow(accent, "v4.5.35", "官网全面重做：深色系统级视觉，真实能力优先，补齐本地 AI 模型表与更新记录；代码保持真实 Telecom 来电、灵动岛 5/5 权限、4 模型切换"));
        card.addView(timelineRow(accent, "v4.5.34", "模拟通话改为真实注册 PhoneAccount（self-managed），通过 TelecomManager 发起来电并回调接听/挂断；灵动岛补齐 5/5 权限门禁与通知监听、无障碍、电池白名单；本地 AI 增加模型切换与 4 个 GGUF 模型下载，推理降到 160 tokens、1024 上下文、6 线程以压缩首响应时间"));
        card.addView(timelineRow(accent, "v4.5.33", "新增「看见」本机视觉入口、悬浮窗版「模拟通话」、免无障碍的「灵动岛」；本地 AI 换成白底绿色对话界面：模型状态栏、四张推荐问题卡、左右气泡、底部模型市场/对话导航"));
        card.addView(timelineRow(accent, "v4.5.32", "3D 枪战第二轮：突击兵/疾行者/重装兵三种敌人（血量、速度、伤害、射速不同），敌人双腿摆动与走路起伏；受击方向红色弧提示、低血量红屏脉冲、最高纪录本地保存、结算显示爆头数；换弹时枪身下沉侧转；敌人射击加散布，避免六人同时百发百中"));
        card.addView(timelineRow(accent, "v4.5.31", "3D 枪战手感升级：按住连发、爆头 2.5 倍伤害、轻微辅助瞄准、击杀爆点与倒地下沉、连杀提示、波次横幅；修复敌人子弹穿墙与重开后定时刷怪；敌人会侧移分散；新增暂停与灵敏度滑杆；连续掉帧自动降分辨率"));
        card.addView(timelineRow(accent, "v4.5.30", "全量文本排查：修正主界面残留 v4.5.3、内置说明「7 个工具」、官网/说明「51 项」（实际 66 项）；模型容量统一 491MB；隐私文案改为不上传文件内容"));
        card.addView(timelineRow(accent, "v4.5.29", "本地 AI 模型下载显示百分比/MB/实时速度；修复 llama-cli 不认 --no-conversation 导致的 invalid argument；下载中心新增模型下载入口并自动取线上最新 APK；后台公告 Token 输入改正常输入法、发布前校验 Token"));
        card.addView(timelineRow(accent, "v4.5.28", "恢复原始 IK 图标；官网 OTA 锁版本修复；llama.cpp 内核改为随 APK 打进原生库目录执行，修复 error=13"));
        card.addView(timelineRow(accent, "v4.5.27", "本地 AI 白屏修复；后台二次密码去掉长度截断、兼容全角数字；局域网传文件 Broken pipe 静默"));
        card.addView(timelineRow(accent, "v4.5.3", "网盘 window.open 触发的下载被丢弃问题修复；下载到 HTML 错误页被当文件保存的问题修复；蓝奏表单被 chunked 拒绝修复；Shizuku 重启改用精确闹钟定时拉起 + 启动后二次拉取 binder"));
        card.addView(timelineRow(accent, "v4.5.2", "无线调试修复；网盘支持应用内直接下载"));
        card.addView(timelineRow(accent, "v4.5.1", "3D枪战完全重写：本地引擎、弹道命中、墙体碰撞、波次与结算；手机归属地改离线号段库；物体识别模型换源 + 下载校验；下载中心 / 穿透内核 / 官网链接全部修复"));
        card.addView(timelineRow(accent, "v4.5.0", "物体识别阈值提至 0.6；检查更新联网对比；APK 提取上传分享；全量 bug 修复"));
        card.addView(timelineRow(accent, "v4.0.8", "检查更新真正联网对比版本；APK提取后上传生成分享链接"));
        card.addView(timelineRow(accent, "v4.0.3", "检查更新合并到关于页；无线调试加ADB有线启动指引；底部导航三页统一"));
        card.addView(timelineRow(accent, "v4.0.0", "物体识别阈值提升减少误报；网盘解析接NFD直链；视频解析无水印下载"));
        card.addView(timelineRow(accent, "v3.9.0", "Shizuku主动检测引导；录屏；自动点击器；系统信息/翻译/天气/物流"));
        card.addView(timelineRow(accent, "v3.1.5", "公告改居中弹窗样式；底部导航四格；传感器加固；无线调试页升级"));
        card.addView(timelineRow(accent, "v3.1.4", "新增传感器工具箱（指南针/水平仪/手电筒）；二维码支持扫码识别；新增无线调试专项引导页（三态检测+分步引导+自动轮询）；开屏公告重做液态玻璃设计"));
        card.addView(timelineRow(accent, "v3.1.3", "3D枪战引擎升级：俯仰角视角+后坐力上抬+距离雾化+右半屏滑动瞄准；Shizuku API 升级至 13.1.5；底部导航收窄紧凑化"));
        card.addView(timelineRow(accent, "v3.1.2", "修复 Shizuku 无线调试授权：补充 API_V23 权限声明，激活后即可正常静默停用/卸载、读取深度设备信息"));
        card.addView(timelineRow(accent, "v3.1.1", "新增《失控进化》房型库入口（内置浏览器直达官网网页）；官网下载改国内直连；全文版本信息统一"));
        card.addView(timelineRow(accent, "v3.1.0", "物体识别引擎大升级：EfficientDet-Lite0 检测 + MobileNetV2 分类，误报率大幅下降；检查更新支持官网不可达时自动降级内置信息"));
        card.addView(timelineRow(accent, "v3.0.9", "官网迁移至 GitHub Pages：无水印、下载走 GitHub 发布页"));
        card.addView(timelineRow(accent, "v3.0.8", "玻璃透明感 UI：彩色光斑背景、悬浮玻璃顶栏与底部导航、首页搜索栏"));
        card.addView(timelineRow(accent, "v3.0", "全界面统一设计语言：色板 / 圆角 / 间距 / 字体层级全面归一"));
        card.addView(timelineRow(accent, "v3.0", "全新代码绘制图标系统，全面告别 emoji"));
        card.addView(timelineRow(accent, "v3.0", "更新日志重设计为时间轴卡片"));
        card.addView(timelineRow(accent, "v3.0", "列表滚动与页面切换流畅度优化"));

        card.addView(groupTitle(I18n.t("正式版")));
        card.addView(timelineRow(accent, "v1.9.1", "修复主界面布局挤压问题"));
        card.addView(timelineRow(accent, "v1.9.4", "整蛊版发布"));
        card.addView(timelineRow(accent, "v1.9.8", "新增下载链接一键复制"));
        card.addView(timelineRow(accent, "v2.0", "全新界面：娱乐/工具栏/系统三大板块 + 16 个新功能 + 收藏 + 深浅主题"));
        card.addView(timelineRow(accent, "v2.0.1", "修复 8 处 bug + 界面玻璃立体化"));
        card.addView(timelineRow(accent, "v2.0.2", "浏览器支持自定义协议跳转（bytedance:// 等）"));
        card.addView(timelineRow(accent, "v2.0.3", "立体玻璃卡片 + 阴影修复 + 卡片间距修复 + 版本更新记录"));
        card.addView(timelineRow(accent, "v2.0.4", "卡片对照效果图重做：名称旁「火爆」红橙胶囊标签 + 卡片加高 + 阴影加强"));
        card.addView(timelineRow(accent, "v2.0.5", "引入液态玻璃质感（参照开源 AndroidLiquidGlass 自实现）：半透明磨砂底 + 顶部高光 + 底部内阴影 + 白色边缘亮边"));
        card.addView(timelineRow(accent, "v2.0.6", "真正集成开源项目 Liquid-Glass-Android（MIT）：主界面功能卡改用官方 LiquidGlassView 原生渲染——真实背景模糊 / 折射色散 / 边缘高光 / 触摸弹性"));
        card.addView(timelineRow(accent, "v2.0.7", "修复液态玻璃深色渲染问题（关闭自适应色调）；底部导航图标升级为渐变圆底样式；下载链接改为 IK工具箱官方网站，官网可一键下载最新安装包"));
        card.addView(timelineRow(accent, "v2.0.8", "强制玻璃渲染模式（FORCE_FULL），系统高对比度 / 移除动画 / 省电时不再回退深色卡"));
        card.addView(timelineRow(accent, "v2.0.9", "适配华为 HarmonyOS / 荣耀系：HarmonyOS 改用内置液态玻璃渲染，标准安卓继续用开源库"));
        card.addView(timelineRow(accent, "v2.0.10", "液态玻璃质感升级：卡片更通透 + 中部玻璃反光带 + 顶部高光增强 + 白边加宽加亮"));
        card.addView(timelineRow(accent, "v2.1.0", "官网独立部署（GitHub Pages，无平台水印）"));
        card.addView(timelineRow(accent, "v2.1.1", "底部导航栏升级液态玻璃质感"));
        card.addView(timelineRow(accent, "v2.1.2", "修复：点击底部导航改为无动画瞬间切换（底部导航固定不动、只有内容切换）；导航项图标文字紧凑对齐不再分层"));
        card.addView(timelineRow(accent, "v2.2.0", "新增【物体识别】：内置本地 AI 模型（TensorFlow Lite），实时识别画面中的人物/车辆/动物/日常物品，叠加识别框+类别+置信度+估算距离尺寸，完全离线不联网"));
        card.addView(timelineRow(accent, "v2.2.1", "清理界面表情图标（功能卡/板块标题去 emoji，更简洁专业）；手持弹幕改为横屏显示"));
        card.addView(timelineRow(accent, "v2.2.2", "修复物体识别不工作：相机尺寸时序/模型读取/输入重定位/NV21色序/推理容错全面修复，识别更稳更准"));
        card.addView(timelineRow(accent, "v2.3.0", "物体识别大升级：修复推理报错（输出按模型真实形状分配）；新增 ImageNet 1000 类整图识别——几乎任何东西都能大致识别出是什么（人物/动物/食物/家电/乐器/工具等），面板顶部显示整体识别结果"));
        card.addView(timelineRow(accent, "v2.3.1", "彻底修复识别报错：识别结果统一改一维数组传递，根治 DataType error（此前的报错根因）"));
        card.addView(timelineRow(accent, "v2.3.2", "新增下载中心：内置断点续传下载器，下载 APK 不再卡 0%，完成后一键安装"));
        card.addView(timelineRow(accent, "v2.3.3", "安装包瘦身：穿透内核改为首次使用时下载（约14MB，断点续传+自动安装），下载更新不再卡顿"));
        card.addView(timelineRow(accent, "v2.3.4", "修复穿透内核执行被拒（Permission denied）：兼容模式调整，按需下载的穿透内核可正常运行"));
        card.addView(timelineRow(accent, "v2.3.5", "修复物体识别推理错误：真正根因是多输出调用方式错误（引擎把输出数组误判为单输出），改为多输出 API"));
        card.addView(timelineRow(accent, "v2.3.6", "修复识别输出维度：输出数组改为与引擎 shape 完全一致的多维结构，识别框/标签/距离与 1000 类识别全部正常；穿透内核执行权限进一步加固"));
        card.addView(timelineRow(accent, "v2.3.7", "浏览器新增标识(UA)切换：安卓/电脑Windows/Mac/iPhone/iPad/微信/百度/谷歌蜘蛛，一键模拟任意设备访问"));
        card.addView(timelineRow(accent, "v2.3.8", "图片工具升级为完整图片工具箱：压缩/格式转换/调整大小/旋转翻转/裁剪/滤镜/画面调整/水印/圆角/边框/EXIF清除/图片信息 共12项"));
        card.addView(timelineRow(accent, "v2.3.9", "穿透内核改存外部存储并多路径查找，彻底绕开 /data/user/0 私有目录执行锁定（华为等加固系统也能开启公网）"));
        card.addView(timelineRow(accent, "v2.3.10", "物体识别过滤背景误检框：不再显示 ??? 未知类别，只显示真实物体"));
        card.addView(timelineRow(accent, "v2.3.11", "物体识别全部中文化：检测框 80 类标签与整体识别常见类别均显示中文"));
        card.addView(timelineRow(accent, "v2.3.12", "物体识别防误检：置信度阈值 0.32→0.45，并去重同类重叠框，不再把风扇/柜子识别成笔记本电脑"));
        card.addView(timelineRow(accent, "v2.3.13", "支持安卓系统分屏：可与任意应用分屏同屏使用"));
        card.addView(timelineRow(accent, "v2.3.14", "修复 Shizuku 连接：改为主动直连 Shizuku 服务，不再依赖服务端推送，授权弹窗可正常弹出"));
        card.addView(timelineRow(accent, "v2.3.15", "Shizuku 连接再加强：Provider 对齐官方声明，直连双通道（getService/checkService）"));
        card.addView(timelineRow(accent, "v2.3.16", "Shizuku 自动重连：去 Shizuku 重启服务后，本页自动检测连接并弹授权框"));
        card.addView(timelineRow(accent, "v2.3.17", "穿透 error=13 根治：内核改为内部目录优先执行+实测验证，鸿蒙外部存储不可执行的问题已绕过"));
        card.addView(timelineRow(accent, "v2.3.18", "穿透双通道：系统 shell 方式启动内核，绕开鸿蒙 exec 限制；新增网页转应用（网页/HTML 封装成应用）"));
        card.addView(timelineRow(accent, "v2.3.19", "穿透 linker 通道：改用系统动态链接器加载内核，绕开鸿蒙对下载二进制的 exec 拦截"));
        card.addView(timelineRow(accent, "v2.3.20", "穿透内核 PIE 版：内核重编译为系统 linker 可加载格式，配合 linker 通道在鸿蒙上跑通"));
        card.addView(timelineRow(accent, "v2.3.21", "新增 3D枪战：第一人称射击，单人打AI / 局域网双人对战"));
        card.addView(timelineRow(accent, "v2.3.26", "3D枪战核心升级：第一人称3D真枪(体素建模+真实枪械贴图+后坐摆动)/弹药系统(30发弹夹+换弹音效+换弹按钮)/准星动态扩散/联机音效同步/波次击杀提示"));

        card.addView(groupTitle(I18n.t("内测版")));
        card.addView(timelineRow(accent, "v1.0", "首发六大工具：局域网服务器 / ZIP / 图片 / AI / 浏览器 / 文本"));
        card.addView(timelineRow(accent, "v1.4", "新增视频工具：提取封面、提取音频、视频信息"));
        card.addView(timelineRow(accent, "v1.6", "沉浸式界面：去除顶部黑边"));
        card.addView(timelineRow(accent, "v1.7", "内置小AI：离线问答 + 联网问答"));
        card.addView(timelineRow(accent, "v1.8", "改名「IK工具箱」+ 赛博霓虹新图标"));
        card.addView(timelineRow(accent, "v1.9.0", "主界面重构"));

        return card;
    }

    /** 分组标题（时间轴内） */
    private TextView groupTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Tools.accentColor(this));
        t.setPadding(0, dp(12), 0, dp(4));
        return t;
    }

    /** 单条时间轴记录：左竖线 + 圆点节点 + 版本胶囊 + 内容 */
    private View timelineRow(int accent, String version, String detail) {
        if (timelineCount++ >= TIMELINE_MAX) {
            View skip = new View(this);
            skip.setVisibility(View.GONE);
            return skip;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);

        // 左列：贯通竖线 + 节点圆点
        FrameLayout left = new FrameLayout(this);
        left.setLayoutParams(new LinearLayout.LayoutParams(dp(26),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        View line = new View(this);
        GradientDrawable lineBg = new GradientDrawable();
        lineBg.setColor((0x4D << 24) | (accent & 0x00FFFFFF));   // 强调色 30% 透明
        line.setBackground(lineBg);
        left.addView(line, new FrameLayout.LayoutParams(dp(2),
                FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accent);
        dot.setBackground(dotBg);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(12), dp(12),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        dotLp.topMargin = dp(7);
        left.addView(dot, dotLp);
        row.addView(left);

        // 右列：版本胶囊 + 内容
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        content.setPadding(dp(8), 0, 0, dp(10));

        TextView pill = new TextView(this);
        pill.setText(version);
        pill.setTextSize(12);
        pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pill.setTextColor(accent);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor((0x1F << 24) | (accent & 0x00FFFFFF));   // 强调色 12% 透明底
        pillBg.setCornerRadius(dp(9));
        pill.setPadding(dp(8), dp(2), dp(8), dp(2));
        content.addView(pill);

        TextView det = new TextView(this);
        det.setText(I18n.t(detail));
        det.setTextSize(13);
        det.setTextColor(Tools.textColor(this));
        det.setLineSpacing(dp(3), 1.0f);
        det.setPadding(0, dp(5), 0, 0);
        content.addView(det);

        row.addView(content);
        return row;
    }

    /** 文本板块：标题 + 条目列表（主题自适应） */
    private View textSection(String title, String[] lines) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Tools.sectionTitle(this, title));
        for (String l : lines) {
            TextView line = new TextView(this);
            line.setText("· " + I18n.t(l));
            line.setTextSize(13);
            line.setTextColor(Tools.subTextColor(this));
            line.setLineSpacing(dp(3), 1.0f);
            line.setPadding(0, dp(5), 0, 0);
            box.addView(line);
        }
        return box;
    }

    /** 一键复制下载链接 */
    private void copyLink() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(I18n.t("IK工具箱下载链接"), DL_URL));
            Toast.makeText(this, I18n.t("下载链接已复制，可粘贴发送给朋友"), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("复制失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void checkUpdate() {
        // 统一走新版「更新中心」，不再弹旧版 AlertDialog / 白色 ProgressDialog
        startActivity(new android.content.Intent(this, UpdateActivity.class));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
