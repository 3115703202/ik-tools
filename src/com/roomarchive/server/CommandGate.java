package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 5.5.151 命令网关。
 *
 * 本机所有 root（su）与 Shizuku 通道的 shell 指令，执行前先过这里：
 * 解析命令 → 定风险等级 → 按当前模式决定放行/拦截 → 落一条审计。
 *
 * 分级规则移植自游龙安全护盾的 OpClassifier，按 IK 工具箱的实际用途裁剪，
 * 默认策略是「不打断正常功能」：低/中风险静默执行，高风险执行但留痕，
 * 毁灭级（格机、改内核、关 SELinux、动 IK 自己）一律拒绝，除非在安全中心显式放开。
 */
public final class CommandGate {

    public enum Risk { LOW, MEDIUM, HIGH, EXTREME }

    public static final class Verdict {
        public final Risk risk;
        public final String kind;
        public final String reason;
        public final String target;
        public final String effect;
        public final String recover;
        public final boolean allowed;
        public final String denyText;

        Verdict(Risk risk, String kind, String reason, String target, String effect, String recover,
                boolean allowed, String denyText) {
            this.risk = risk;
            this.kind = kind == null ? "" : kind;
            this.reason = reason == null ? "" : reason;
            this.target = target == null ? "" : target;
            this.effect = effect == null ? "" : effect;
            this.recover = recover == null ? "" : recover;
            this.allowed = allowed;
            this.denyText = denyText == null ? "" : denyText;
        }
    }

    private static final String PREF = "ik_cmd_gate";
    private static final int MAX_LOG = 300;
    /** 审计只保留最近 7 天，超窗的行在写入时滚掉，避免 SharedPreferences 越用越大。 */
    public static final int KEEP_DAYS = 7;
    private static final Object LOCK = new Object();
    /** kind -> 放行失效时刻。只放内存：进程被杀即失效，不留长期后门。 */
    private static final java.util.Map<String, Long> ONCE = new java.util.HashMap<>();
    private static final long ONCE_TTL = 15 * 60_000L;

    private static final String[] READONLY = {
            "id", "ls", "cat", "getprop", "setprop", "getenforce", "getenforcing", "ps", "pidof",
            "pgrep", "df", "du", "stat", "wc", "head", "tail", "uptime", "uname", "echo", "free",
            "which", "pwd", "whoami", "md5sum", "sha256sum", "cmp", "diff", "sort", "uniq", "cut",
            "tr", "grep", "true", "false", "sleep", "printenv", "readlink", "realpath", "basename",
            "dirname", "hostname", "logcat", "date", "dumpsys", "top", "netstat", "ifconfig", "ip"
    };

    /** 中风险动作：会改变系统/应用状态，但都在正常工具使用范围内。 */
    private static final String[] MEDIUM_HEADS = {
            "pm", "am", "settings", "svc", "cmd", "appops", "input", "ime", "screencap", "screenrecord",
            "mount", "umount", "remount", "kill", "killall", "pkill", "dd", "curl", "wget", "chmod",
            "chown", "ln", "mv", "cp", "rm", "mkdir", "touch", "unzip", "tar", "gzip", "fastboot"
    };

    /** 危险目标路径：出现就直接升级。 */
    private static final String[] SYSTEM_PATHS = {
            "/system", "/vendor", "/product", "/odm", "/data/adb", "/dev/block", "/dev/mem",
            "/dev/kmem", "/proc/kcore", "/sys/fs/selinux", "/data/system", "/data/misc"
    };

    private CommandGate() {}

    // ---------------------------------------------------------------- 对外入口

    /**
     * 判定并落审计，返回 Verdict。真正执行与否由调用方看 allowed。
     */
    public static Verdict check(Context ctx, String cmd, String channel) {
        Verdict base;
        try {
            base = classify(cmd);
        } catch (Throwable t) {
            base = new Verdict(Risk.MEDIUM, "PARSE_FAIL", I18n.t("命令解析失败，按中风险处理"), "", "", "", true, "");
        }
        boolean allow = decide(ctx, base);
        String deny = allow ? "" : (I18n.isEn(ctx) ? denyTextEn(base) : denyText(base));
        Verdict v = new Verdict(base.risk, base.kind, base.reason, base.target, base.effect, base.recover,
                allow, deny);
        record(ctx, v, channel, allow, cmd);
        return v;
    }

    /** 便捷判断：允许返回 null；拒绝返回中文提示（调用方直接展示/返回）。 */
    public static String blockReason(Context ctx, String cmd, String channel) {
        try {
            Verdict v = check(ctx, cmd, channel);
            if (v.allowed) return null;
            noteBlocked(ctx, v, cmd);
            return v.denyText;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 受信操作的一次性放行令牌：调用方=用户已经在页面上点过确认。 */
    /** 放行一次：15 分钟内有效，用掉即失效。 */
    public static void grantOnce(String kind) {
        if (kind == null) return;
        synchronized (LOCK) { ONCE.put(kind, System.currentTimeMillis() + ONCE_TTL); }
    }

    static boolean consumeOnce(String kind) {
        if (kind == null) return false;
        synchronized (LOCK) {
            Long until = ONCE.remove(kind);
            return until != null && System.currentTimeMillis() <= until;
        }
    }

    // ---------------------------------------------------------------- 分级

    public static Verdict classify(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return new Verdict(Risk.LOW, "EMPTY", I18n.t("空命令"), "", "", "", true, "");
        }
        String cmd = raw.trim();
        // 剥掉 su -c 外壳，按内层判
        String inner = stripSuWrapper(cmd);
        if (inner != null && !inner.equals(cmd)) {
            Verdict v = classifyDepth(inner, 1);
            return v;
        }
        return classifyDepth(cmd, 0);
    }

    private static Verdict classifyDepth(String cmd, int depth) {
        if (depth > 3) {
            return new Verdict(Risk.HIGH, "NESTED_DEEP", I18n.t("嵌套层级过深，视为高风险"), cmd, I18n.t("无法静态确认实际执行内容"), I18n.t("视内容而定"), true, "");
        }
        String trimmed = cmd.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);

        // 1) 毁灭级关键字，优先级最高
        Verdict extreme = extremeByKeyword(trimmed, lower);
        if (extreme != null) return extreme;

        // 2) 分段（; && || |），逐段判，取最高
        List<String> segs = splitSegments(trimmed);
        Verdict worst = null;
        for (String seg : segs) {
            Verdict v = judgeSegment(seg.trim(), depth);
            if (worst == null || v.risk.ordinal() > worst.risk.ordinal()) worst = v;
        }
        return worst != null ? worst
                : new Verdict(Risk.MEDIUM, "UNKNOWN", I18n.t("未知命令"), "", I18n.t("可能产生副作用"), I18n.t("不可确定"), true, "");
    }

    private static Verdict extremeByKeyword(String cmd, String lower) {
        // IK 自身：任何卸载/停用/清数据/删文件都算绝不允许
        if (lower.contains("com.roomarchive.server")) {
            String[] danger = {"uninstall", "disable", "clear", "force-stop", "kill", "chmod", "chown",
                    "rm ", "mv ", "cp ", "pm hide", "truncate"};
            for (String d : danger) {
                if (lower.contains(d)) {
                    return new Verdict(Risk.EXTREME, "SHIELD_SELF", I18n.t("改动 IK 工具箱自身"),
                            "com.roomarchive.server", I18n.t("IK 会被停用或删坏"), I18n.t("需要重新安装"), false, "");
                }
            }
        }
        String[][] rules = {
                {"mkfs", "FORMAT_DISK", I18n.t("格式化分区")},
                {"fdisk", "FORMAT_DISK", I18n.t("改写分区表")},
                {"parted", "FORMAT_DISK", I18n.t("改写分区")},
                {"wipe", "WIPE", I18n.t("擦除数据")},
                {"flash ", "FLASH", I18n.t("刷写分区")},
                {"fastboot flash", "FLASH", I18n.t("刷写分区")},
                {"insmod", "KERNEL_MODULE", I18n.t("加载内核模块")},
                {"rmmod", "KERNEL_MODULE", I18n.t("卸载内核模块")},
                {"kexec", "KERNEL_MODULE", I18n.t("切换内核")},
                {"setenforce", "SELINUX", I18n.t("改 SELinux 强制状态")},
                {"/sys/fs/selinux", "SELINUX", I18n.t("写 SELinux 策略节点")},
                {"/dev/block", "BLOCK_DEVICE", I18n.t("直接写块设备")},
                {"/dev/mem", "DEVICE_MEM", I18n.t("写物理内存")},
                {"/dev/kmem", "DEVICE_MEM", I18n.t("写内核内存")},
                {"/proc/kcore", "DEVICE_MEM", I18n.t("读写内核内存")},
                {"rm -rf /data ", "WIPE_DATA", I18n.t("递归删整个数据区")},
                {"rm -rf /data/", "WIPE_DATA", I18n.t("递归删数据区路径")},
                {"rm -rf /system", "WIPE_DATA", I18n.t("递归删系统分区")}
        };
        for (String[] r : rules) {
            if (lower.contains(r[0])) {
                // rm -rf /data/local/tmp 这种临时目录放行到中风险，别一刀切
                if ("WIPE_DATA".equals(r[1]) && lower.contains("/data/local/tmp")) continue;
                if ("WIPE_DATA".equals(r[1]) && lower.contains("/data/data/com.roomarchive.server")) continue;
                return new Verdict(Risk.EXTREME, r[1], r[2], "", I18n.t("可能造成不可恢复的系统损坏"), I18n.t("不可恢复"), false, "");
            }
        }
        return null;
    }

    private static Verdict judgeSegment(String seg, int depth) {
        if (seg.isEmpty()) return new Verdict(Risk.LOW, "EMPTY", I18n.t("空段"), "", "", "", true, "");
        String lower = seg.toLowerCase(Locale.ROOT);
        String[] tokens = seg.split("\\s+");
        if (tokens.length == 0) return new Verdict(Risk.LOW, "EMPTY", I18n.t("空段"), "", "", "", true, "");
        int i = 0;
        // 跳过环境变量前缀与包装命令
        while (i < tokens.length && (tokens[i].contains("=") || tokens[i].equals("nohup")
                || tokens[i].equals("setsid") || tokens[i].equals("time") || tokens[i].equals("env"))) i++;
        if (i >= tokens.length) return new Verdict(Risk.LOW, "PREFIX", I18n.t("仅前缀"), "", "", "", true, "");
        String head = baseName(tokens[i]);

        // sh -c "..." 递归
        if (isShell(head)) {
            String script = afterFlag(seg, "-c");
            if (script == null) script = afterFlag(seg, "--command");
            if (script != null && !script.trim().isEmpty()) {
                Verdict v = classifyDepth(unquote(script), depth + 1);
                if (v.risk.ordinal() >= Risk.MEDIUM.ordinal()) {
                    return new Verdict(v.risk, "SCRIPT_" + v.kind, I18n.t("以 shell 执行业务命令：") + v.reason,
                            v.target, v.effect, v.recover, true, "");
                }
                return v;
            }
            return new Verdict(Risk.HIGH, "SCRIPT_RUN", I18n.t("以 shell 执行脚本"), "", I18n.t("脚本里的命令都会生效"), I18n.t("不可自动撤销"), true, "");
        }
        if (head.equals("su") || head.equals("sudo")) {
            if (seg.startsWith("su ") || seg.equals("su") || seg.contains(" su ")) {
                return new Verdict(Risk.HIGH, "SU_NESTED", I18n.t("命令里再次提权"), "", I18n.t("绕过上层审批直接拿 root"), I18n.t("不可确定"), true, "");
            }
        }
        if (head.equals("reboot") || head.equals("shutdown") || head.equals("poweroff")) {
            return new Verdict(Risk.HIGH, "POWER", I18n.t("重启/关机"), "", I18n.t("正在进行的操作会中断"), I18n.t("可恢复（重新开机）"), true, "");
        }
        // 系统路径写操作升到高
        boolean touchesSystem = false;
        for (String p : SYSTEM_PATHS) {
            if (lower.contains(p)) { touchesSystem = true; break; }
        }
        if (touchesSystem && (head.equals("rm") || head.equals("mv") || head.equals("cp")
                || head.equals("chmod") || head.equals("chown") || head.equals("ln") || head.equals("dd"))) {
            return new Verdict(Risk.HIGH, "SYSTEM_WRITE", I18n.t("写入系统/防篡改路径"), firstPath(seg),
                    I18n.t("系统文件被改动可能导致设备异常"), I18n.t("需要备份或重刷恢复"), true, "");
        }
        // dd 特殊
        if (head.equals("dd")) {
            return new Verdict(Risk.MEDIUM, "DD_COPY", I18n.t("dd 复制/写数据"), firstPath(seg), I18n.t("可能大量读写"), I18n.t("不可确定"), true, "");
        }
        // 只读
        for (String r : READONLY) {
            if (head.equals(r)) return new Verdict(Risk.LOW, "READ", I18n.t("只读查询"), "", "", "", true, "");
        }
        // 中风险动作细化
        if (head.equals("pm")) {
            String sub = tokenAt(tokens, i + 1);
            if (sub == null || sub.equals("list") || sub.equals("path") || sub.equals("dump")
                    || sub.equals("query-activities") || sub.startsWith("get-") || sub.equals("help")
                    || sub.equals("resolve-activity")) {
                return new Verdict(Risk.LOW, "PM_QUERY", I18n.t("查询应用信息"), "", "", "", true, "");
            }
            if (sub.equals("install") || sub.equals("uninstall") || sub.equals("disable-user")
                    || sub.equals("disable") || sub.equals("enable") || sub.equals("clear")
                    || sub.equals("hide") || sub.equals("unhide") || sub.equals("set-user-restriction")) {
                return new Verdict(Risk.MEDIUM, "PM_WRITE", I18n.t("改动应用安装/启用状态：") + sub, "", I18n.t("应用可能被停用或卸载"), I18n.t("可恢复（重新启用/重装）"), true, "");
            }
            return new Verdict(Risk.MEDIUM, "PM_OTHER", "pm " + (sub == null ? "" : sub), "", I18n.t("可能改动应用状态"), I18n.t("视子命令而定"), true, "");
        }
        if (head.equals("am")) {
            String sub = tokenAt(tokens, i + 1);
            if (sub != null && (sub.equals("force-stop") || sub.equals("start") || sub.equals("broadcast")
                    || sub.equals("kill") || sub.equals("startservice"))) {
                return new Verdict(Risk.MEDIUM, "AM_WRITE", I18n.t("活动管理器：") + sub, "", I18n.t("应用进程会被启动或杀掉"), I18n.t("可恢复"), true, "");
            }
            return new Verdict(Risk.MEDIUM, "AM", I18n.t("调用 am"), "", I18n.t("可能改动前台状态"), I18n.t("视参数而定"), true, "");
        }
        for (String m : MEDIUM_HEADS) {
            if (head.equals(m)) {
                return new Verdict(Risk.MEDIUM, "ACTION_" + head.toUpperCase(Locale.ROOT),
                        I18n.t("执行 ") + head, firstPath(seg), I18n.t("会改变文件或系统状态"), I18n.t("视目标而定"), true, "");
            }
        }
        // 未知命令按中风险，不误杀但留痕
        return new Verdict(Risk.MEDIUM, "UNKNOWN", I18n.t("未分类命令：") + head, "", I18n.t("可能产生副作用"), I18n.t("不可确定"), true, "");
    }

    // ---------------------------------------------------------------- 策略

    private static boolean decide(Context ctx, Verdict v) {
        boolean base;
        switch (v.risk) {
            case EXTREME:
                // 动 IK 自己：没有例外，一次性令牌也不认
                if ("SHIELD_SELF".equals(v.kind)) return false;
                base = allowExtreme(ctx);
                break;
            case HIGH:
                base = !strict(ctx);
                break;
            default:
                return true;
        }
        if (!base && consumeOnce(v.kind)) return true; // 用户刚在安全中心点过「放行一次」
        return base;
    }

    private static String denyText(Verdict v) {
        StringBuilder sb = new StringBuilder("IK 安全网关已拦截：");
        sb.append(v.reason.isEmpty() ? I18n.t("高风险命令") : v.reason);
        if (!v.effect.isEmpty()) sb.append(I18n.t("\n影响：")).append(v.effect);
        if (!v.recover.isEmpty()) sb.append(I18n.t("\n恢复：")).append(v.recover);
        if (v.risk == Risk.EXTREME) {
            sb.append(I18n.t("\n如确实需要，到「安全中心 → 命令网关」可对这一类操作放行一次（仍会留审计）。"));
        } else {
            sb.append(I18n.t("\n如需执行，可关「严格模式」，或在安全中心对这一类操作放行一次。"));
        }
        return sb.toString();
    }

    /** 英文拦截说明：effect / recover 在分类表里是中文，这里按等级给等价的英文后果描述。 */
    private static String denyTextEn(Verdict v) {
        StringBuilder sb = new StringBuilder("IK command gateway blocked this: ")
                .append(v.risk).append(" · ").append(v.kind).append('.');
        if (v.risk == Risk.EXTREME) {
            sb.append("\nImpact: destructive — can brick the device or break its boot.");
            sb.append("\nRecovery: usually needs a factory image or a full reflash.");
            if ("SHIELD_SELF".equals(v.kind)) {
                sb.append("\nThis one touches IK itself, so it stays refused — no once-only permit exists for it.");
            } else {
                sb.append("\nNext: enable \"Allow destructive\" in Security Center → Command gateway, "
                        + "or allow this kind once (15 min) from the blocked box.");
            }
        } else {
            sb.append("\nImpact: changes system or app state; usually reversible.");
            sb.append("\nNext: turn off Strict mode, or allow this kind once (15 min) "
                    + "from the blocked box in Security Center.");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 审计

    private static void record(Context ctx, Verdict v, String channel, boolean ok, String cmd) {
        if (ctx == null) return;
        if (v.risk == Risk.LOW) return; // 只读不记，避免把日志刷满
        append(ctx, new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date())
                + " | " + v.risk + " | " + (channel == null ? "-" : channel)
                + " | " + (ok ? I18n.t("放行") : "拦截")
                + " | " + clip(cmd, 110)
                + (v.reason.isEmpty() ? "" : " | " + v.reason));
    }

    // ---------------------------------------------------------------- 阻断箱

    private static final String KEY_BLOCKED = "blocked";

    private static void noteBlocked(Context ctx, Verdict v, String cmd) {
        if (ctx == null) return;
        try {
            synchronized (LOCK) {
                SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                String old = sp.getString(KEY_BLOCKED, "");
                String line = v.kind + "\u0001" + v.risk + "\u0001" + clip(cmd, 120) + "\u0001"
                        + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
                StringBuilder sb = new StringBuilder(line).append('\n');
                int n = 0;
                for (String s2 : old.split("\n")) {
                    if (s2.trim().isEmpty()) continue;
                    if (++n > 8) break;
                    sb.append(s2).append('\n');
                }
                sp.edit().putString(KEY_BLOCKED, sb.toString()).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 最近被拦的命令：每项 {kind, risk, cmd, time}。 */
    public static List<String[]> blocked(Context ctx) {
        List<String[]> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            String all = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_BLOCKED, "");
            for (String line : all.split("\n")) {
                if (line.trim().isEmpty()) continue;
                String[] f = line.split("\u0001");
                if (f.length >= 4) out.add(new String[]{f[0], f[1], f[2], f[3]});
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 放行一次后把这一条从阻断箱撤掉，避免用户重复点。 */
    public static void dropBlocked(Context ctx, String kind, String cmd) {
        if (ctx == null) return;
        try {
            synchronized (LOCK) {
                SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                String all = sp.getString(KEY_BLOCKED, "");
                StringBuilder sb = new StringBuilder();
                boolean removed = false;
                for (String line : all.split("\n")) {
                    if (line.trim().isEmpty()) continue;
                    String[] f = line.split("\u0001");
                    if (!removed && f.length >= 3
                            && f[0].equals(kind == null ? "" : kind)
                            && f[2].equals(cmd == null ? "" : cmd)) {
                        removed = true;
                        continue;
                    }
                    sb.append(line).append('\n');
                }
                sp.edit().putString(KEY_BLOCKED, sb.toString()).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void clearBlocked(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .remove(KEY_BLOCKED).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 把 String[] 命令拼回一条，sh -c 只取脚本本体，供网关判级。 */
    public static String joinArgs(String[] args) {
        if (args == null || args.length == 0) return "";
        if (args.length >= 3 && ("sh".equals(args[0]) || "bash".equals(args[0])) && "-c".equals(args[1])) {
            return args[2];
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(args[i]);
        }
        return sb.toString();
    }

    /** 受信操作（模块安装、模块卸载）：跳过判定但照样留一条，别让审计出现黑洞。 */
    public static void auditTrusted(Context ctx, String cmd, String note) {
        if (ctx == null) return;
        append(ctx, new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date())
                + I18n.t(" | TRUSTED | ui | 放行 | ") + clip(cmd, 110)
                + (note == null || note.isEmpty() ? "" : " | " + note));
    }

    private static void append(Context ctx, String line) {
        try {
            synchronized (LOCK) {
                SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                String old = sp.getString("log", "");
                String[] arr = old.isEmpty() ? new String[0] : old.split("\n");
                StringBuilder sb = new StringBuilder(line).append('\n');
                long cutoff = System.currentTimeMillis() - KEEP_DAYS * 86400000L;
                int keep = Math.min(arr.length, MAX_LOG - 1);
                for (int i = 0; i < keep; i++) {
                    if (arr[i].isEmpty()) continue;
                    long ts = parseMillis(arr[i]);
                    if (ts > 0 && ts < cutoff) continue; // 超出保留窗口，滚掉
                    sb.append(arr[i]).append('\n');
                }
                sp.edit().putString("log", sb.toString()).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    public static List<String> recent(Context ctx, int n) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String log = sp.getString("log", "");
            if (log.isEmpty()) return out;
            for (String s : log.split("\n")) {
                if (s.trim().isEmpty()) continue;
                out.add(s);
                if (out.size() >= n) break;
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 解析审计行开头的 “MM-dd HH:mm:ss”；跨年按「比现在晚一天以上就是去年」处理。 */
    private static long parseMillis(String line) {
        try {
            String head = line.length() > 14 ? line.substring(0, 14) : line;
            SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);
            f.setLenient(true);
            Date dt = f.parse(head);
            if (dt == null) return 0L;
            java.util.Calendar now = java.util.Calendar.getInstance();
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(dt);
            c.set(java.util.Calendar.YEAR, now.get(java.util.Calendar.YEAR));
            if (c.getTimeInMillis() > now.getTimeInMillis() + 86400000L) {
                c.add(java.util.Calendar.YEAR, -1);
            }
            return c.getTimeInMillis();
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 按级别取：risk 为空或 null 表示不过滤。 */
    public static List<String> recentFiltered(Context ctx, String risk, int n) {
        return recentFiltered(ctx, risk, "", n);
    }

    /**
     * 按级别 + 关键词取（5.5.154）：risk 空 = 全部级别；query 空 = 不过滤文本。
     * 关键词按整行小写包含匹配，包名、命令、通道都能搜到。
     */
    public static List<String> recentFiltered(Context ctx, String risk, String query, int n) {
        List<String> out = new ArrayList<>();
        boolean all = risk == null || risk.isEmpty();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (String s : recent(ctx, MAX_LOG)) {
            if (!all && !s.contains("| " + risk + " |")) continue;
            if (!q.isEmpty() && !s.toLowerCase(Locale.ROOT).contains(q)) continue;
            out.add(s);
            if (out.size() >= n) break;
        }
        return out;
    }

    /** 供页面显示「共 N 条」用，不受展示条数限制，最多数到上限。 */
    public static int countFiltered(Context ctx, String risk, String query) {
        return recentFiltered(ctx, risk, query, MAX_LOG).size();
    }

    /** 导出全部审计：带表头，方便直接贴给客服或自己存档。 */
    public static String exportText(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("IK 工具箱 · 命令网关审计\n"));
        sb.append(I18n.t("导出时间：")).append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date())).append('\n');
        sb.append(I18n.t("保留窗口：最近 ")).append(KEEP_DAYS).append(I18n.t(" 天 · 上限 ")).append(MAX_LOG).append(" 条\n");
        sb.append(I18n.t("严格模式：")).append(strict(ctx) ? "开" : "关")
                .append(I18n.t(" · 毁灭级：")).append(allowExtreme(ctx) ? "允许" : "禁止").append('\n');
        sb.append(I18n.t("计数：HIGH ")).append(count(ctx, "HIGH"))
                .append(" · EXTREME ").append(count(ctx, "EXTREME"))
                .append(" · MEDIUM ").append(count(ctx, "MEDIUM")).append('\n');
        sb.append("----\n");
        for (String s : recent(ctx, MAX_LOG)) sb.append(s).append('\n');
        if (count(ctx, "HIGH") + count(ctx, "EXTREME") + count(ctx, "MEDIUM") == 0) {
            sb.append(I18n.t("（暂无记录）\n"));
        }
        return sb.toString();
    }

    public static int count(Context ctx, String risk) {
        int n = 0;
        for (String s : recent(ctx, MAX_LOG)) {
            if (s.contains("| " + risk + " |")) n++;
        }
        return n;
    }

    public static void clearLog(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("log", "").apply();
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 模式

    public static boolean strict(Context ctx) {
        return ctx != null && ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("strict", false);
    }

    public static void setStrict(Context ctx, boolean on) {
        if (ctx != null) ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("strict", on).apply();
    }

    public static boolean allowExtreme(Context ctx) {
        return ctx != null && ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("allow_extreme", false);
    }

    public static void setAllowExtreme(Context ctx, boolean on) {
        if (ctx != null) ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("allow_extreme", on).apply();
    }

    // ---------------------------------------------------------------- 工具

    private static boolean isShell(String head) {
        return head.equals("sh") || head.equals("bash") || head.equals("ash") || head.equals("dash")
                || head.equals("mksh") || head.equals("busybox");
    }

    private static String stripSuWrapper(String cmd) {
        String s = cmd.trim();
        if (s.startsWith("su ") && s.contains(" -c ")) {
            int idx = s.indexOf(" -c ");
            String rest = s.substring(idx + 4).trim();
            return unquote(rest);
        }
        return null;
    }

    private static String afterFlag(String seg, String flag) {
        int idx = seg.indexOf(" " + flag + " ");
        if (idx < 0) {
            if (seg.endsWith(" " + flag)) return "";
            return null;
        }
        return seg.substring(idx + flag.length() + 2).trim();
    }

    private static String unquote(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() >= 2) {
            char a = t.charAt(0), b = t.charAt(t.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) {
                t = t.substring(1, t.length() - 1);
            }
        }
        return t;
    }

    private static List<String> splitSegments(String cmd) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < cmd.length(); i++) {
            char c = cmd.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') { quote = c; cur.append(c); continue; }
            if (c == ';' || c == '|' || c == '&') {
                if (cur.toString().trim().length() > 0) out.add(cur.toString());
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        if (cur.toString().trim().length() > 0) out.add(cur.toString());
        return out;
    }

    private static String baseName(String token) {
        if (token == null) return "";
        int slash = token.lastIndexOf('/');
        String s = slash >= 0 ? token.substring(slash + 1) : token;
        return s.toLowerCase(Locale.ROOT);
    }

    private static String tokenAt(String[] tokens, int i) {
        return i < tokens.length ? tokens[i] : null;
    }

    private static String firstPath(String seg) {
        for (String t : seg.split("\\s+")) {
            if (t.startsWith("/")) return t;
        }
        return "";
    }

    private static String clip(String s, int n) {
        if (s == null) return "";
        String t = s.replace('\n', ' ');
        return t.length() <= n ? t : t.substring(0, n) + "…";
    }
}
