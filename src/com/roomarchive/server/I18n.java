package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 英文界面。
 *
 * 这个 App 的文案大量硬编码在 240 多个页面里，一次性抽 strings.xml 不现实。
 * 做法是「一份词典 + 两处落地」：
 *   1) Java 页面：页面挂载后遍历 View 树，把 TextView / hint 换成英文；
 *   2) Compose 页面：界面里用 tr("中文") 取当前语言文案，工具名与描述也走同一个 t()。
 *
 * 词条来自 assets/i18n_en.json（中文原文 -> 英文），加一份内置兜底，改词不用动代码。
 * 数字会先归一成 {n} 再查表，所以「共 12 项」也能命中「共 {n} 项」。
 */
public final class I18n {

    private static final String SP = "ik";
    private static final String KEY_LANG = "lang_en";
    private static final String KEY_EPOCH = "lang_epoch";

    private static Map<String, String> CACHE;
    /** 语言切换计数：页面 onResume 里比对，发现变了就重建自己 */
    private static int epochSeen = -1;

    private static final Pattern NUM = Pattern.compile("\\d+(?:\\.\\d+)?");
    /** 判断一条原文里到底有没有中文：没有中文的回落（英文串、符号、纯数字）不算漏词 */
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    private I18n() {}

    // ===== 词典 =====

    private static Map<String, String> dict(Context c) {
        Map<String, String> d = CACHE;
        if (d != null) return d;
        d = new HashMap<>(builtin());
        try {
            if (c != null) {
                String json = read(c.getAssets().open("i18n_en.json"));
                JSONObject o = new JSONObject(json);
                Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = o.optString(k, null);
                    if (k != null && v != null && !v.isEmpty()) d.put(k, v);
                }
            }
        } catch (Throwable ignored) {}
        CACHE = d;
        return d;
    }

    private static String read(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 兜底词表：assets 读失败时，导航与通用按钮也还是英文。 */
    private static Map<String, String> builtin() {
        Map<String, String> d = new HashMap<>();
        d.put("首页", "Home");
        d.put("工具", "Tools");
        d.put("收藏", "Favorites");
        d.put("游戏库", "Games");
        d.put("我的", "Mine");
        d.put("全部", "All");
        d.put("最近使用", "Recent");
        d.put("清空", "Clear");
        d.put("搜索", "Search");
        d.put("设置", "Settings");
        d.put("更多", "More");
        d.put("详情", "Details");
        d.put("返回", "Back");
        d.put("刷新", "Refresh");
        d.put("重试", "Retry");
        d.put("关闭", "Close");
        d.put("打开", "Open");
        d.put("取消", "Cancel");
        d.put("确定", "OK");
        d.put("确认", "Confirm");
        d.put("保存", "Save");
        d.put("删除", "Delete");
        d.put("编辑", "Edit");
        d.put("添加", "Add");
        d.put("复制", "Copy");
        d.put("分享", "Share");
        d.put("导出", "Export");
        d.put("导入", "Import");
        d.put("下载", "Download");
        d.put("安装", "Install");
        d.put("卸载", "Uninstall");
        d.put("更新", "Update");
        d.put("重置", "Reset");
        d.put("开始", "Start");
        d.put("停止", "Stop");
        d.put("暂停", "Pause");
        d.put("继续", "Resume");
        d.put("完成", "Done");
        d.put("历史", "History");
        d.put("记录", "Records");
        d.put("已复制", "Copied");
        d.put("加载中", "Loading");
        d.put("暂无数据", "No data");
        d.put("暂无记录", "No records");
        d.put("下载中心", "Downloads");
        d.put("下载中", "Downloading");
        d.put("已安装", "Installed");
        d.put("未安装", "Not installed");
        d.put("可更新", "Update available");
        d.put("检查更新", "Check for updates");
        d.put("插件", "Plugins");
        d.put("内核", "Kernel");
        d.put("拍照", "Photo");
        d.put("相册", "Gallery");
        d.put("视频", "Video");
        d.put("音频", "Audio");
        d.put("图片", "Image");
        d.put("录音", "Record");
        d.put("播放", "Play");
        d.put("无线调试", "Wireless debugging");
        d.put("已连接", "Connected");
        d.put("未连接", "Disconnected");
        d.put("连接中", "Connecting");
        d.put("断开", "Disconnect");
        d.put("连接", "Connect");
        d.put("扫描", "Scan");
        d.put("二维码", "QR code");
        d.put("端口", "Port");
        d.put("地址", "Address");
        d.put("状态", "Status");
        d.put("今天", "Today");
        d.put("昨天", "Yesterday");
        return d;
    }

    // ===== 开关 =====

    public static boolean isEn(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            return sp.getBoolean(KEY_LANG, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setEn(Context c, boolean en) {
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            sp.edit().putBoolean(KEY_LANG, en)
                    .putInt(KEY_EPOCH, sp.getInt(KEY_EPOCH, 0) + 1)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 语言版本号：页面 onResume 比对，不一致就重建自己，保证切换后全局同步。 */
    public static int epoch(Context c) {
        try {
            return c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt(KEY_EPOCH, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 首次调用只记基线；之后变了返回 true，调用方应重建当前页。 */
    public static boolean takeEpochChanged(Context c) {
        int now = epoch(c);
        if (epochSeen < 0 || epochSeen == now) {
            epochSeen = now;
            return false;
        }
        epochSeen = now;
        return true;
    }

    // ===== 翻译 =====

    /** 精确匹配；带数字的句子按模板匹配；都没命中原样返回（不猜、不机翻）。 */
    public static String t(Context c, String zh) {
        if (zh == null || zh.isEmpty()) return zh;
        // 5.6.68：翻译链路上任何异常都不许冒到界面。英文模式下界面大量走这里，
        // 一旦字典/正则/日志哪一步抛出来，就会变成「切英文后点首页闪退」这种偶发崩溃。
        try {
            return t0(c, zh);
        } catch (Throwable e) {
            try { android.util.Log.w("IKI18n", "tr failed: " + zh, e); } catch (Throwable ignored) {}
            return zh;
        }
    }

    /**
     * 5.6.81：记住「最后一次翻译的中文键」。
     *
     * 「英文下切回首页还是崩」追了四五个版本都停在同一个死结：拿不到崩溃前那一刻
     * 界面在翻哪一句。崩溃堆栈只会告诉我在 Compose 的测量/布局里炸了，不会说是哪串字。
     * 这里在每次翻译时把中文键与命中的英文记进两个 volatile 字段（只存引用，不拼接、
     * 不分配对象，调用开销可以忽略）。崩溃时由 Stability 写进摘要，就能看到
     * 「崩之前最后翻译的是哪一句」——如果每次都固定同一串，那就是那串英文的问题；
     * 如果每次都不一样，说明问题不在文案而在线路本身。
     */
    private static volatile String LAST_ZH = "";
    private static volatile String LAST_TR = "";
    private static volatile long LAST_AT = 0L;

    private static void noteLast(String zh, String tr) {
        LAST_ZH = zh == null ? "" : zh;
        LAST_TR = tr == null ? "" : tr;
        LAST_AT = android.os.SystemClock.elapsedRealtime();
    }

    /** 「中文键 → 英文」加上距今多久；没翻译过返回空串。 */
    public static String lastTranslate(Context c) {
        String zh = LAST_ZH;
        if (zh == null || zh.isEmpty()) return "";
        String tr = LAST_TR;
        long ago = android.os.SystemClock.elapsedRealtime() - LAST_AT;
        String sec = ago < 0 ? "?" : String.format(java.util.Locale.US, "%.1f", ago / 1000f);
        return zh + (tr == null || tr.isEmpty() ? I18n.t("（未命中，回落中文）") : " → " + tr)
                + " · " + sec + I18n.t(" 秒前");
    }

    /** 崩溃摘要用：一行原文，不带本地化后缀。 */
    public static String lastTranslateRaw() {
        String zh = LAST_ZH;
        if (zh == null || zh.isEmpty()) return "";
        long ago = android.os.SystemClock.elapsedRealtime() - LAST_AT;
        return zh + " => " + LAST_TR + " @" + (ago < 0 ? -1 : ago) + "ms";
    }

    private static String t0(Context c, String zh) {
        if (zh == null || zh.isEmpty()) return zh;
        if (!isEn(c)) return zh;
        Map<String, String> d = dict(c);
        String hit = d.get(zh);
        if (hit != null) { noteLast(zh, hit); return hit; }

        Matcher m = NUM.matcher(zh);
        if (!m.find()) { noteMiss(zh); return zh; }
        StringBuilder key = new StringBuilder();
        List<String> nums = new ArrayList<>();
        int last = 0;
        m.reset();
        while (m.find()) {
            key.append(zh, last, m.start()).append("{n}");
            nums.add(m.group());
            last = m.end();
        }
        key.append(zh.substring(last));
        String tpl = d.get(key.toString());
        if (tpl == null) { noteLast(zh, ""); noteMiss(zh); return zh; }
        String out = tpl;
        for (String n : nums) out = out.replaceFirst("\\{n}", Matcher.quoteReplacement(n));
        noteLast(zh, out);
        return out;
    }

    /*
     * 5.6.37：英文界面下的「漏词自检」。
     *
     * t() 查不到词条时，原文会原样回落到界面——这正是英文模式里冒中文的唯一来源。
     * 这里把没命中的原文按「首次出现」记一条诊断日志（去重、上限 500 条），
     * 用户切英文把页面点一圈，然后到「我的 → 总日志」里搜 i18n-miss，
     * 看到的就是这个版本真实漏掉的全部字串，不用再靠代码扫描去猜。
     * 只写本地诊断日志，不联网、不上传。
     */
    private static final java.util.LinkedHashSet<String> MISS = new java.util.LinkedHashSet<>();
    private static final int MISS_MAX = 500;
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> MISS_QUEUE =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static volatile boolean draining;

    /** 后台把未命中串一次性写进诊断日志，界面线程不碰文件 */
    private static void ensureMissDrain() {
        if (draining) return;
        draining = true;
        try {
            new Thread(() -> {
                try {
                    Thread.sleep(1500);   // 攒一会儿，把一批一起写
                    StringBuilder sb = new StringBuilder();
                    String x;
                    int n = 0;
                    while ((x = MISS_QUEUE.poll()) != null) {
                        sb.append(x).append("\n");
                        if (++n >= 60) break;
                    }
                    String batch = sb.toString().trim();
                    if (!batch.isEmpty()) DiagLog.i("i18n-miss", batch);
                } catch (Throwable ignored) {
                } finally {
                    draining = false;
                    if (!MISS_QUEUE.isEmpty()) ensureMissDrain();
                }
            }, "i18n-miss").start();
        } catch (Throwable t) {
            draining = false;
        }
    }

    private static void noteMiss(String zh) {
        try {
            if (zh == null || zh.isEmpty()) return;
            if (!CJK.matcher(zh).find()) return;
            synchronized (MISS) {
                if (MISS.size() >= MISS_MAX) return;
                if (!MISS.add(zh)) return;
            }
            // 5.6.68：以前在这里同步写日志文件。英文模式下界面一次组合会撞上几十个未收录串，
            // 每个都开一次 FileOutputStream 落盘——主线程被我自己的诊断拖住，长列表直接卡死。
            // 现在只进内存队列，由后台线程批量写，界面线程一行 IO 都不做。
            MISS_QUEUE.add(zh);
            ensureMissDrain();
        } catch (Throwable ignored) {}
    }

    /** 供诊断页取用：本进程里累积的漏词条数与原文。 */
    public static java.util.List<String> misses() {
        synchronized (MISS) {
            return new java.util.ArrayList<>(MISS);
        }
    }

    /** 漏词自检页：清空本进程累积，方便重新走查一遍页面。 */
    public static void clearMisses() {
        synchronized (MISS) {
            MISS.clear();
        }
    }

    /** 当前词条总数（内置表 + assets/i18n_en.json 合并后的真实条数）。 */
    public static int dictCount(Context c) {
        try {
            return dict(c).size();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 词典覆盖率用：内置表与 assets 文件里各自有多少条。 */
    public static int builtinCount() {
        try {
            return builtin().size();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 带参数的句子：先按中文模板查英文模板，再格式化，参数顺序不变。 */
    public static String tf(Context c, String zhTpl, Object... args) {
        if (zhTpl == null) return null;
        String tpl = isEn(c) ? t(c, zhTpl) : zhTpl;
        if (args == null || args.length == 0) return tpl;
        try {
            return String.format(tpl, args);
        } catch (Throwable t) {
            return zhTpl;
        }
    }

    /** Compose / 数据层用的入口：拿不到 Context 时退回全局 App。 */
    /** 5.6.1：给静态工具类（通知、悬浮层、诊断等拿不到 Context 的地方）用的全局入口。 */
    private static Context APP;

    public static void hold(Context c) {
        if (c != null) APP = c.getApplicationContext();
    }

    public static String t(String zh) {
        Context c = APP;
        if (c == null) c = App.get();
        return c == null ? zh : tr(c, zh);
    }

    public static String tr(Context c, String zh) {
        if (c != null && APP == null) hold(c);
        if (c == null) c = App.get();
        return c == null ? zh : t(c, zh);
    }

    // ===== View 树替换 =====

    public static void apply(View root) {
        if (root == null) return;
        Context c = root.getContext();
        if (c == null || !isEn(c)) return;
        walk(root, c, 0);
    }

    private static void walk(View v, Context c, int depth) {
        if (v == null || depth > 80) return;
        try {
            if (v instanceof TextView && !(v instanceof EditText)) {
                TextView tv = (TextView) v;
                CharSequence cur = tv.getText();
                if (cur != null && cur.length() > 0) {
                    String en = t(c, cur.toString());
                    if (!en.contentEquals(cur)) {
                        tv.setText(en);
                        tv.setContentDescription(en);
                    }
                }
            } else if (v instanceof EditText) {
                EditText e = (EditText) v;
                CharSequence hint = e.getHint();
                if (hint != null && hint.length() > 0) {
                    String en = t(c, hint.toString());
                    if (!en.contentEquals(hint)) e.setHint(en);
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), c, depth + 1);
            }
        } catch (Throwable ignored) {}
    }
}
