package com.roomarchive.server;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import moe.shizuku.server.IShizukuService;
import moe.shizuku.server.IRemoteProcess;
import rikka.shizuku.Shizuku;

/** Shizuku 集成：以 shell 身份静默执行 停用/启用/卸载 应用（配合无线调试激活，免 root） */
public class ShizukuManager {

    private static final String TAG = "ShizukuMgr";
    /** Shizuku App 包名 */
    public static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    /** IK 内置特权核心（Stellar 服务端）包名 */
    public static final String CORE_PACKAGE = "roro.stellar.manager";
    /** Shizuku 官方下载地址（GitHub Releases，真实存在） */
    public static final String SHIZUKU_DOWNLOAD_URL = "https://github.com/RikkaApps/Shizuku/releases";
    public static final int REQ_PERMISSION = 10086;
    private static final int CMD_TIMEOUT_SEC = 10;
    private static final int MAX_OUTPUT = 8192;
    private static final ExecutorService CMD_EXEC = Executors.newCachedThreadPool();

    /** Shizuku App 是否已安装 */
    public static boolean isShizukuInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * 本 APK 的 Manifest 是否声明了 Shizuku 客户端权限。
     * 权限名必须是 moe.shizuku.manager.permission.API_V23；写错时 Shizuku 服务端不会枚举本应用，
     * 表现为“Shizuku 在运行但没有授权项、binder 永远不来”。这里直接读自身 requestedPermissions 自检。
     */
    public static boolean isClientPermissionDeclared(Context ctx) {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), PackageManager.GET_PERMISSIONS);
            String[] perms = pi.requestedPermissions;
            if (perms == null) return false;
            for (String p : perms) {
                if ("moe.shizuku.manager.permission.API_V23".equals(p)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * 服务端 binder 是否还活着。
     * 不再要求 isBinderReady：Shizuku 在“撤销授权 / 重新打开开关”时会沿用同一个 binder，
     * 但 attach 回调可能还没回来。旧判断会先报“未运行”，授权恢复后又卡在“未授权”。
     * 这里以 pingBinder 为准，权限交给 isAuthorized() 单独查。
     */
    public static boolean isConnected() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    /** binder 已连通且服务端已建立本应用 client record。 */
    public static boolean isReady() {
        try {
            return Shizuku.isBinderReady();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 保证当前 binder 已完成 attachApplication。
     * 从 Shizuku App 开关授权后回来，binder 可能还在、但 attach 状态丢了；
     * 先对现有 binder 重新 attach，不行再向 Shizuku App 主动拉一次。
     */
    public static void ensureAttached(Context ctx) {
        try {
            if (!Shizuku.pingBinder()) {
                requestBinderFromManager(ctx);
                Shizuku.waitBinderReady(120);
                return;
            }
            if (!Shizuku.isBinderReady()) {
                IBinder current = Shizuku.getBinder();
                if (current != null) {
                    Shizuku.onBinderReceived(current, ctx.getPackageName());
                    if (!Shizuku.isBinderReady()) {
                        Shizuku.attachCurrent(ctx.getPackageName());
                    }
                }
                Shizuku.waitBinderReady(120);
                if (!Shizuku.isBinderReady()) {
                    requestBinderFromManager(ctx);
                    Shizuku.waitBinderReady(160);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "ensureAttached failed", t);
        }
    }

    public static final int AUTH_OK = 0;
    public static final int AUTH_NO_BINDER = 1;
    public static final int AUTH_DENIED = 2;
    public static final int AUTH_NOT_ATTACHED = 3;

    /**
     * 给“开始变声 / 注入”这类关键动作用的强校验：
     * 不信任 isAuthorized 的 sticky 缓存，直接向服务端查权限；
     * 遇到 Not an attached client 时强制重 attach、再尝试拉外部 Shizuku binder 重试。
     * 返回 AUTH_*，调用方按原因给用户可操作提示，绝不把 IllegalStateException 直接抛到 UI。
     */
    public static int ensureAuthorized(Context ctx) {
        // 双通道兜底：只要官方 Shizuku 在、且本应用在官方那边已授权，优先切到官方 binder。
        // 避免当前拿的是内置核心 binder、用户却在官方 Shizuku 里开了开关，最后报“未完成注册”。
        if (isShizukuInstalled(ctx)) {
            try {
                IBinder official = fetchBinderFromManager(ctx);
                if (official != null && official.pingBinder()
                        && Shizuku.checkSelfPermissionOn(official, ctx.getPackageName())) {
                    invalidateAuthCache();
                    Shizuku.onBinderReceived(official, ctx.getPackageName());
                    Shizuku.attachCurrent(ctx.getPackageName());
                    Shizuku.waitBinderReady(400);
                    lastSourcePkg = SHIZUKU_PACKAGE;
                    lastSourceAt = SystemClock.elapsedRealtime();
                }
            } catch (Throwable t) {
                Log.w(TAG, "prefer official shizuku failed", t);
            }
        }
        ensureAttached(ctx);
        if (!isConnected()) return AUTH_NO_BINDER;

        int first = probePermission();
        if (first == AUTH_OK) { stickyAuthorized = true; return AUTH_OK; }

        // 服务端没有本应用的 client record：强 attach 当前 binder 再查一次
        try {
            Shizuku.attachCurrent(ctx.getPackageName());
            Shizuku.waitBinderReady(500);
        } catch (Throwable t) {
            Log.w(TAG, "attachCurrent failed", t);
        }
        int second = probePermission();
        if (second == AUTH_OK) { stickyAuthorized = true; return AUTH_OK; }
        if (second == AUTH_DENIED) return AUTH_DENIED;

        // 当前 binder 可能是内置核心/旧通道，换外部 Shizuku 的 binder 再 attach 重试
        try {
            IBinder external = fetchBinderFromManager(ctx);
            if (external != null && external.pingBinder()) {
                invalidateAuthCache();
                Shizuku.onBinderReceived(external, ctx.getPackageName());
                Shizuku.attachCurrent(ctx.getPackageName());
                Shizuku.waitBinderReady(600);
                int third = probePermission();
                if (third == AUTH_OK) {
                    stickyAuthorized = true;
                    lastSourcePkg = SHIZUKU_PACKAGE;
                    lastSourceAt = SystemClock.elapsedRealtime();
                    return AUTH_OK;
                }
                if (third == AUTH_DENIED) return AUTH_DENIED;
            }
        } catch (Throwable t) {
            Log.w(TAG, "ensureAuthorized external retry failed", t);
        }
        return AUTH_NOT_ATTACHED;
    }

    /** 直接查服务端权限，保留异常类型用于区分“未授权”和“未 attach”。 */
    private static int probePermission() {
        try {
            int result = Shizuku.checkSelfPermission();
            // checkSelfPermission 没有抛 “Not an attached client”，说明 client record 已建立。
            Shizuku.markBinderReady();
            return result == PackageManager.PERMISSION_GRANTED
                    ? AUTH_OK : AUTH_DENIED;
        } catch (Throwable t) {
            String m = t.getMessage();
            if (m != null && (m.contains("attached") || m.contains("client"))) {
                Log.w(TAG, "permission probe not attached", t);
                return AUTH_NOT_ATTACHED;
            }
            Log.w(TAG, "permission probe failed", t);
            return AUTH_NOT_ATTACHED;
        }
    }

    /** 给 UI 的可操作提示，避免直接展示英文异常。 */
    public static String authMessage(int auth) {
        switch (auth) {
            case AUTH_NO_BINDER:
                return "Shizuku 没有运行。请先打开 Shizuku（无线调试启动）再回来";
            case AUTH_DENIED:
                return "IK 还没有 Shizuku 授权，请在弹窗里点允许后再开始";
            case AUTH_NOT_ATTACHED:
                return "Shizuku 已授权，但注入通道没有完成绑定。点下方“一键检测”重新绑定；仍失败就在 Shizuku 里关闭再打开 IK 的授权开关，或重启 Shizuku 服务。";
            default:
                return "";
        }
    }

    /**
     * 主动向 Shizuku App 请求 binder。
     * Shizuku 启动时只发一次广播；App 后启动会错过，导致"Shizuku 在跑但 App 检测不到"。
     * 这里直接 ContentResolver.call Shizuku App 的 provider 拿当前 binder。
     */
    public static void requestBinderFromManager(Context ctx) {
        IBinder b = fetchBinderFromManager(ctx);
        if (b != null) {
            Shizuku.onBinderReceived(b, ctx.getPackageName());
            Log.d(TAG, "binder received from manager actively");
        }
    }

    /**
     * 同时装了外部 Shizuku 和内置核心时，两者都可能往 IK 送 binder，后到的会覆盖前者。
     * 如果当前拿的是内置核心、但用户在外部 Shizuku 里授权了 IK，checkSelfPermission 查的
     * 还是核心服务，就会一直显示“未授权”。这里比较两边权限，优先选已授权的那一边；
     * 两边都没授权或两边都授权时优先外部 Shizuku，因为用户刚点的就是外部开关。
     */
    public static void reconcileBinder(Context ctx) {
        try {
            if (!isShizukuInstalled(ctx)) return;
            // 先把当前 binder 的 attach 状态补齐：用户在 Shizuku 里关/开授权后，
            // binder 往往没死，但 attachApplication 没重放，单看 isBinderReady 会误判未授权。
            ensureAttached(ctx);
            IBinder external = fetchBinderFromManager(ctx);
            if (external == null) return;

            IBinder current = Shizuku.getBinder();
            if (current == external) {
                if (!Shizuku.isBinderReady()) {
                    Shizuku.onBinderReceived(external, ctx.getPackageName());
                }
                return;
            }

            boolean currentGranted = false;
            if (current != null && current.pingBinder()) {
                invalidateAuthCache();
                currentGranted = isAuthorized();
            }
            boolean externalGranted = Shizuku.checkSelfPermissionOn(external, ctx.getPackageName());
            // 只用核心且已授权的用户，不能被“外部优先”抢回去显示未授权。
            // 规则：已授权优先；两边状态相同就保留当前 binder（等于最近使用优先）。
            boolean keepCurrent = currentGranted || !externalGranted;
            if (!keepCurrent) {
                Log.d(TAG, "switch binder to external Shizuku: current=" + currentGranted
                        + " external=" + externalGranted);
                invalidateAuthCache();
                Shizuku.onBinderReceived(external, ctx.getPackageName());
            }
        } catch (Throwable t) {
            Log.w(TAG, "reconcileBinder failed", t);
        }
    }

    /**
     * 从指定包名的 provider 拉 binder。官方 Shizuku 与 Stellar 系核心都用
     * content://<pkg>.shizuku 暴露 getBinder，这里统一处理。
     */
    public static IBinder fetchBinderFrom(Context ctx, String pkg) {
        try {
            if (pkg == null || pkg.length() == 0) return null;
            android.net.Uri uri = android.net.Uri.parse("content://" + pkg + ".shizuku");
            // ShizukuManagerProvider 的 call() 在 extras 为 null 时直接返回 null；
            // getBinder 返回的 Binder 也使用 EXTRA_BINDER 这个固定键，不是 "container"。
            android.os.Bundle request = new android.os.Bundle();
            android.os.Bundle result = ctx.getContentResolver()
                    .call(uri, "getBinder", null, request);
            if (result == null) return null;
            result.setClassLoader(moe.shizuku.api.BinderContainer.class.getClassLoader());
            moe.shizuku.api.BinderContainer container;
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                container = result.getParcelable(
                        "moe.shizuku.privileged.api.intent.extra.BINDER",
                        moe.shizuku.api.BinderContainer.class);
            } else {
                container = result.getParcelable(
                        "moe.shizuku.privileged.api.intent.extra.BINDER");
            }
            return container == null ? null : container.binder;
        } catch (Throwable t) {
            Log.w(TAG, "fetchBinderFrom " + pkg + " failed", t);
            return null;
        }
    }

    public static IBinder fetchBinderFromManager(Context ctx) {
        if (!isShizukuInstalled(ctx)) return null;
        return fetchBinderFrom(ctx, SHIZUKU_PACKAGE);
    }

    private static String lastSourcePkg = "";
    private static long lastSourceAt = 0;

    /** 当前 binder 来自哪一侧的包名；空表示拿不到 */
    public static String currentSourcePackage(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        if (lastSourcePkg.length() > 0 && now - lastSourceAt < 4000L) return lastSourcePkg;
        String pkg = "";
        try {
            IBinder cur = Shizuku.getBinder();
            if (cur != null && cur.pingBinder()) {
                IBinder off = fetchBinderFromManager(ctx);
                if (off != null && off == cur) {
                    pkg = SHIZUKU_PACKAGE;
                } else if (isInstalled(ctx, CORE_PACKAGE)) {
                    pkg = CORE_PACKAGE;
                } else if (off != null) {
                    pkg = SHIZUKU_PACKAGE;
                }
            }
        } catch (Throwable ignored) {}
        lastSourcePkg = pkg;
        lastSourceAt = now;
        return pkg;
    }

    /** 给界面看的来源名 */
    public static String sourceLabel(Context ctx) {
        String pkg = currentSourcePackage(ctx);
        if (CORE_PACKAGE.equals(pkg)) return "内置核心";
        if (SHIZUKU_PACKAGE.equals(pkg)) return "官方 Shizuku";
        return "";
    }

    public static void invalidateSourceCache() { lastSourceAt = 0; lastSourcePkg = ""; }

    private static boolean isInstalled(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 切到另一侧：先确认对方 binder 活着且本应用已在那侧授权，才 attach。
     * 避免切过去发现没授权，把本来能用的通道也弄丢。
     */
    public static boolean switchTo(Context ctx, String pkg) {
        if (pkg == null || !isInstalled(ctx, pkg)) return false;
        try {
            IBinder b = fetchBinderFrom(ctx, pkg);
            if (b == null || !b.pingBinder()) return false;
            if (!Shizuku.checkSelfPermissionOn(b, ctx.getPackageName())) return false;
            invalidateAuthCache();
            Shizuku.onBinderReceived(b, ctx.getPackageName());
            invalidateSourceCache();
            lastSourcePkg = pkg;
            lastSourceAt = SystemClock.elapsedRealtime();
            Log.d(TAG, "switch binder to " + pkg);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "switchTo " + pkg + " failed", t);
            return false;
        }
    }

    /** 已获得授权（可在 Shizuku App 里确认授权状态） */
    private static long lastProbeAt = 0;
    private static boolean lastProbeOk = false;
    private static long lastAuthCheckAt = 0;
    private static boolean lastAuthResult = false;
    private static final AtomicBoolean authProbeRunning = new AtomicBoolean(false);
    /** 一旦本次进程里确认过授权，就锁住不再往“待授权”回退：Shizuku 的 checkSelfPermission
     *  在授权刚下发、服务端还在同步时会短暂返回 denied，UI 就会来回跳。 */
    private static volatile boolean stickyAuthorized = false;
    private static long lastPermissionRequestAt = 0;

    /** 清缓存：从 Shizuku 返回 IK、授权结果回调、服务重连时调用，不要每次状态刷新都清。 */
    public static void invalidateAuthCache() {
        lastAuthCheckAt = 0;
        lastAuthResult = false;
        lastProbeAt = 0;
        lastProbeOk = false;
        stickyAuthorized = false;
        try { Shizuku.invalidatePermissionCache(); } catch (Throwable ignored) {}
    }

    /**
     * 轻量判断：只读 binder 的 checkSelfPermission，1.5 秒内复用，绝不在这里跑远程进程。
     * 之前的实现每次状态刷新都 invalidate + 在 UI 线程跑 id 探测，未授权时会卡住 10 秒。
     */
    public static boolean isAuthorized() {
        if (!isConnected()) return false;
        if (stickyAuthorized) return true;   // 授权过就认，避免服务端同步期间来回跳
        long now = SystemClock.uptimeMillis();
        if (now - lastAuthCheckAt < 1500) return lastAuthResult;
        lastAuthCheckAt = now;
        try {
            lastAuthResult = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            if (lastAuthResult) stickyAuthorized = true;
        } catch (Throwable t) {
            lastAuthResult = false;
        }
        if (lastAuthResult) return true;

        // checkSelfPermission 仍 denied 时，后台用 id 探一次；不阻塞 UI，成功后再刷新状态。
        if (authProbeRunning.compareAndSet(false, true)) {
            CMD_EXEC.submit(() -> {
                try {
                    String out = runRemote(new String[]{"id"}, "probeAuth");
                    boolean ok = out != null && out.contains("uid=");
                    lastProbeAt = SystemClock.uptimeMillis();
                    lastProbeOk = ok;
                    if (ok) {
                        lastAuthResult = true;
                        stickyAuthorized = true;
                        lastAuthCheckAt = SystemClock.uptimeMillis();
                        try { App.notifyShizukuChanged(); } catch (Throwable ignored) {}
                    }
                } finally {
                    authProbeRunning.set(false);
                }
            });
        }
        return false;
    }

    /** ADB shell 是否具备 GRANT_RUNTIME_PERMISSIONS；没有就无法给 IK 授予 API_V23 */
    public static boolean canGrantRuntimePermissions() {
        try {
            return Shizuku.checkRemotePermission("android.permission.GRANT_RUNTIME_PERMISSIONS")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shizuku App 版本名；未安装返回 null。 */
    public static String getAppVersion(Context ctx) {
        return getAppVersion(ctx, SHIZUKU_PACKAGE);
    }

    /** 指定通道 App 的版本名（官方或内置核心） */
    public static String getAppVersion(Context ctx, String pkg) {
        try {
            return ctx.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Shizuku 服务端版本；未连接返回 -1。 */
    public static int getServiceVersion() {
        try {
            return Shizuku.getVersion();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 简易版本比较：a < b 返回 true。 */
    public static boolean versionLessThan(String a, String b) {
        if (a == null || b == null) return false;
        String[] x = a.split("[^0-9]+");
        String[] y = b.split("[^0-9]+");
        int len = Math.max(x.length, y.length);
        for (int i = 0; i < len; i++) {
            int xv = 0, yv = 0;
            try { if (i < x.length) xv = Integer.parseInt(x[i]); } catch (Throwable ignored) {}
            try { if (i < y.length) yv = Integer.parseInt(y[i]); } catch (Throwable ignored) {}
            if (xv != yv) return xv < yv;
        }
        return false;
    }

    /** 打开 Shizuku App（未安装时跳下载页）；打不开返回 false，调用方可提示。 */
    /** 官方未装、但装了内置核心时，直接去核心页，不要一律跳 GitHub */
    public static boolean openShizuku(Context ctx) {
        if (!isShizukuInstalled(ctx) && isInstalled(ctx, CORE_PACKAGE)) {
            try {
                Intent it = new Intent(ctx, PrivilegeCoreActivity.class);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                return true;
            } catch (Throwable ignored) {}
        }
        if (!isShizukuInstalled(ctx)) {
            Intent it = new Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse(SHIZUKU_DOWNLOAD_URL));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                ctx.startActivity(it);
                return true;
            } catch (Exception e) {
                Log.w(TAG, "open download failed", e);
                return false;
            }
        }
        try {
            Intent it = ctx.getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                return true;
            }
        } catch (Exception e) {
            Log.w(TAG, "open shizuku failed", e);
        }
        // 被冻结/停用或 ROM 隐藏了启动入口时，退回应用详情，至少能启用
        try {
            Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + SHIZUKU_PACKAGE));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(it);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "open shizuku details failed", t);
            return false;
        }
    }

    /** 发起授权请求（弹出 Shizuku 授权界面）。binder 拉取由调用方异步完成，避免阻塞 UI。 */
    public static void requestPermission(Context ctx) {
        try {
            if (!isConnected()) requestBinderFromManager(ctx);
            if (!isConnected()) {
                Log.w(TAG, "binder not ready; skip requestPermission");
                return;
            }
            if (isAuthorized()) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastPermissionRequestAt < 3000) return;
            lastPermissionRequestAt = now;
            Log.d(TAG, "request Shizuku permission");
            Shizuku.requestPermission(REQ_PERMISSION);
        } catch (Throwable t) {
            Log.w(TAG, "requestPermission failed", t);
        }
    }

    /** 执行 pm 命令（走 Shizuku shell 身份），返回 stdout 摘要；失败返回 null */
    public static String execPm(Context ctx, String[] args) {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "pm";
        System.arraycopy(args, 0, cmd, 1, args.length);
        try {
            String block = CommandGate.blockReason(ctx, joinCmd(cmd), "shizuku:pm");
            if (block != null) return block;
        } catch (Throwable ignored) {
        }
        String out = isConnected() ? runRemote(cmd, "execPm") : null;
        if (badOutput(out) && failover(ctx)) {
            Log.d(TAG, "execPm retry on " + currentSourcePackage(ctx));
            out = runRemote(cmd, "execPm@alt");
        }
        return out;
    }

    /** 5.5.151：把命令行拼回一条字符串，交给 CommandGate 判风险；sh -c 只取脚本本体。 */
    private static String joinCmd(String[] args) {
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

    /** 通用 shell 命令执行（Shizuku shell 身份），返回 stdout 摘要；失败返回 null */
    /**
     * 5.5.143：注入子进程（:voice）现在还在不在。
     * 用来区分两种失败：进程根本没起（Shizuku 没能拉起）和进程起了但没交出 binder（类初始化/权限问题）。
     */
    public static boolean voiceUserServiceAlive(Context ctx) {
        try {
            String out = execShell(ctx, new String[]{"sh", "-c",
                    "ps -A -o NAME 2>/dev/null | grep -c 'com.roomarchive.server:voice'"});
            if (out == null) return false;
            for (String line : out.split("\n")) {
                String s = line.trim();
                if (s.matches("\\d+")) return Integer.parseInt(s) > 0;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 5.5.143：杀掉卡死的注入子进程，只针对 IK 自己的 :voice 进程，给下一次 bind 腾干净状态。 */
    public static boolean killVoiceUserService(Context ctx) {
        try {
            String out = execShell(ctx, new String[]{"sh", "-c",
                    "pkill -9 -f 'com.roomarchive.server:voice' 2>/dev/null; echo ok"});
            return out != null && out.contains("ok");
        } catch (Throwable t) {
            return false;
        }
    }

    public static String execShell(Context ctx, String[] args) {
        try {
            String block = CommandGate.blockReason(ctx, joinCmd(args), "shizuku");
            if (block != null) return block;
        } catch (Throwable ignored) {
        }
        String out = isConnected() ? runRemote(args, "execShell") : null;
        if (badOutput(out) && failover(ctx)) {
            Log.d(TAG, "execShell retry on " + currentSourcePackage(ctx));
            out = runRemote(args, "execShell@alt");
        }
        return out;
    }

    /** 输出是不是“这条通道明显没跑起来”，只有这种才值得换边重试 */
    private static boolean badOutput(String out) {
        if (out == null) return true;
        return out.contains("拒绝执行") || out.contains("执行异常") || out.contains("执行超时")
                || out.contains("binder") || out.contains("DeadObject");
    }

    /** 当前通道失败时，切到另一侧已授权通道 */
    private static boolean failover(Context ctx) {
        try {
            String cur = currentSourcePackage(ctx);
            String[] order;
            if (CORE_PACKAGE.equals(cur)) {
                order = new String[]{SHIZUKU_PACKAGE};
            } else if (SHIZUKU_PACKAGE.equals(cur)) {
                order = new String[]{CORE_PACKAGE};
            } else {
                order = new String[]{SHIZUKU_PACKAGE, CORE_PACKAGE};
            }
            for (String pkg : order) {
                if (pkg.equals(cur)) continue;
                if (switchTo(ctx, pkg)) return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 所有 Shizuku 命令统一走这里：10 秒超时、输出截断、超时 destroy 远程进程。
     * 避免 pm install / getprop 卡死时把调用线程（尤其 UI 线程）一直拖住。
     */
    private static String runRemote(String[] cmd, String tag) {
        final IRemoteProcess[] procRef = new IRemoteProcess[1];
        Future<String> future = CMD_EXEC.submit(() -> {
            Thread errThread = null;
            try {
                IBinder binder = Shizuku.getBinder();
                IShizukuService svc = IShizukuService.Stub.asInterface(binder);
                IRemoteProcess proc = svc.newProcess(cmd, null, null);
                procRef[0] = proc;
                if (proc == null) return "（Shizuku 拒绝执行）";
                // stderr 必须和 stdout 同时消费，否则输出多时管道写满，进程会卡到超时。
                final String[] errRef = new String[]{""};
                errThread = new Thread(() -> {
                    try {
                        errRef[0] = readAll(proc.getErrorStream(), MAX_OUTPUT);
                    } catch (Throwable ignored) {
                    }
                }, "ik-shizuku-err");
                errThread.setDaemon(true);
                errThread.start();
                String out = readAll(proc.getInputStream(), MAX_OUTPUT);
                try { errThread.join(3000); } catch (Throwable ignored) {}
                String err = errRef[0];
                int code = proc.waitFor();
                if (code != 0) {
                    return "失败(exit " + code + ") "
                            + (err != null && err.length() > 0 ? err : out);
                }
                return out != null && out.trim().length() > 0 ? out.trim() : "成功";
            } catch (Throwable t) {
                Log.e(TAG, tag + " failed", t);
                return "执行异常：" + t.getMessage();
            } finally {
                if (errThread != null) errThread.interrupt();
            }
        });
        try {
            return future.get(CMD_TIMEOUT_SEC, TimeUnit.SECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            IRemoteProcess p = procRef[0];
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
            Log.w(TAG, tag + " timeout after " + CMD_TIMEOUT_SEC + "s");
            return "执行超时（" + CMD_TIMEOUT_SEC + " 秒），已终止远程进程";
        } catch (Throwable t) {
            future.cancel(true);
            Log.e(TAG, tag + " wait failed", t);
            return "执行异常：" + t.getMessage();
        }
    }

    /** 读取系统属性（Shizuku shell 身份）：getprop <key> */
    public static String getProp(Context ctx, String key) {
        return execShell(ctx, new String[]{"getprop", key});
    }

    private static String readAll(android.os.ParcelFileDescriptor pfd, int maxChars) {
        if (pfd == null) return "";
        InputStream is = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd);
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(is));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[512];
            int n;
            while ((n = r.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() >= maxChars) {
                    return sb.substring(0, maxChars) + "\n…（输出已截断）";
                }
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            try { is.close(); } catch (Exception ignored) {}
        }
    }

    private static String currentUser() {
        try {
            return String.valueOf(android.os.Process.myUid() / 100000);
        } catch (Throwable t) {
            return "0";
        }
    }

    /** 强制停用（保留数据，可恢复）：pm disable-user --user <当前用户> <pkg> */
    public static String disableApp(Context ctx, String pkg) {
        return execPm(ctx, new String[]{"disable-user", "--user", currentUser(), pkg});
    }

    /** 恢复启用：pm enable --user <当前用户> <pkg> */
    public static String enableApp(Context ctx, String pkg) {
        return execPm(ctx, new String[]{"enable", "--user", currentUser(), pkg});
    }

    /** 强制卸载（含数据）：pm uninstall <pkg> */
    public static String uninstallApp(Context ctx, String pkg) {
        return execPm(ctx, new String[]{"uninstall", pkg});
    }

    /** 静默卸载当前用户（保留系统已缓存数据）：pm uninstall --user <当前用户> <pkg> */
    public static String uninstallUserApp(Context ctx, String pkg) {
        return execPm(ctx, new String[]{"uninstall", "--user", currentUser(), pkg});
    }

    /**
     * 通过 Shizuku 的 shell 身份静默安装/更新 APK。
     * 先把应用私有目录里的 APK 流传到 shell 可读写的 /data/local/tmp，再执行 pm install；
     * 不再指定 -i 安装者归属，也不写死 user 0，避免新安装第三方应用时被 ROM 拒绝。
     * 返回 null 表示 Shizuku 没连上；返回以「失败」开头表示安装失败。
     */
    public static String installApk(Context ctx, File apk) {
        if (apk == null || !apk.isFile()) return "失败：APK 不存在";
        if (!isConnected() || !isAuthorized()) return null;
        final IRemoteProcess[] procRef = new IRemoteProcess[1];
        Future<String> future = CMD_EXEC.submit(() -> {
            Thread errThread = null;
            String temp = "/data/local/tmp/ik_install_" + System.currentTimeMillis() + ".apk";
            try {
                IBinder binder = Shizuku.getBinder();
                IShizukuService svc = IShizukuService.Stub.asInterface(binder);
                if (!pushFileToShellTemp(svc, apk, temp)) {
                    return "失败：特权通道无法写入临时安装目录，可改用系统安装器";
                }

                IRemoteProcess proc = svc.newProcess(new String[]{
                        "pm", "install", "-r", "-d", "-t",
                        "--user", currentUser(), temp
                }, null, null);
                procRef[0] = proc;
                if (proc == null) return "失败：Shizuku 拒绝执行安装";

                final String[] errRef = new String[]{""};
                errThread = new Thread(() -> {
                    try { errRef[0] = readAll(proc.getErrorStream(), MAX_OUTPUT); }
                    catch (Throwable ignored) {}
                }, "ik-shizuku-install-err");
                errThread.setDaemon(true);
                errThread.start();

                String out = readAll(proc.getInputStream(), MAX_OUTPUT);
                try { errThread.join(3000); } catch (Throwable ignored) {}
                int code = proc.waitFor();
                String err = errRef[0] == null ? "" : errRef[0].trim();
                String all = (out + "\n" + err).trim();
                boolean bad = all.contains("Failure") || all.contains("INSTALL_FAILED")
                        || all.contains("Error") || all.contains("Exception")
                        || all.contains("失败");
                if (code == 0 && !bad) {
                    return "成功";
                }
                if (all.contains("Failure [null]")) {
                    return "失败：系统没有返回原因（Failure [null]）。常见于：安装包下载不完整、与已装版本签名不一致、或降级安装。请重新下载完整 APK；降级需先卸载。";
                }
                return "失败(exit " + code + ") " + (all.length() > 0 ? all : "没有输出");
            } catch (Throwable t) {
                Log.e(TAG, "installApk failed", t);
                return "失败：" + t.getMessage();
            } finally {
                if (errThread != null) errThread.interrupt();
                try {
                    IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
                    if (svc != null) runRemote(new String[]{"rm", "-f", temp}, "install-cleanup");
                } catch (Throwable ignored) {}
            }
        });
        try {
            // 安装比普通 pm 命令慢，单独给 90 秒
            return future.get(90, TimeUnit.SECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            IRemoteProcess p = procRef[0];
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
            return "失败：安装超时（90 秒）";
        } catch (Throwable t) {
            future.cancel(true);
            return "失败：" + t.getMessage();
        }
    }

    /**
     * 拆分包（App Bundle）多文件安装：base.apk + 各 split 一起 pm install-multiple。
     * 商店装的微信/抖音这类应用只有一个 base.apk 是装不起来的，必须成套提交。
     * 返回 null 表示 Shizuku 没连上；返回以「失败」开头表示安装失败。
     */
    public static String installSplitApks(Context ctx, java.util.List<File> apks) {
        if (apks == null || apks.isEmpty()) return "失败：没有安装包";
        if (!isConnected() || !isAuthorized()) return null;
        final IRemoteProcess[] procRef = new IRemoteProcess[1];
        Future<String> future = CMD_EXEC.submit(() -> {
            Thread errThread = null;
            final java.util.List<String> temps = new java.util.ArrayList<>();
            try {
                IBinder binder = Shizuku.getBinder();
                IShizukuService svc = IShizukuService.Stub.asInterface(binder);
                long ts = System.currentTimeMillis();
                for (int i = 0; i < apks.size(); i++) {
                    File f = apks.get(i);
                    String temp = "/data/local/tmp/ik_split_" + ts + "_" + i + ".apk";
                    if (!pushFileToShellTemp(svc, f, temp)) {
                        return "失败：特权通道无法写入临时安装目录（" + f.getName() + "）";
                    }
                    temps.add(temp);
                }
                java.util.List<String> cmd = new java.util.ArrayList<>();
                cmd.add("pm");
                cmd.add("install-multiple");
                cmd.add("-r");
                cmd.add("-d");
                cmd.add("-t");
                cmd.add("--user");
                cmd.add(currentUser());
                cmd.addAll(temps);
                IRemoteProcess proc = svc.newProcess(cmd.toArray(new String[0]), null, null);
                procRef[0] = proc;
                if (proc == null) return "失败：Shizuku 拒绝执行安装";

                final String[] errRef = new String[]{""};
                errThread = new Thread(() -> {
                    try { errRef[0] = readAll(proc.getErrorStream(), MAX_OUTPUT); }
                    catch (Throwable ignored) {}
                }, "ik-shizuku-split-err");
                errThread.setDaemon(true);
                errThread.start();

                String out = readAll(proc.getInputStream(), MAX_OUTPUT);
                try { errThread.join(3000); } catch (Throwable ignored) {}
                int code = proc.waitFor();
                String err = errRef[0] == null ? "" : errRef[0].trim();
                String all = (out + "\n" + err).trim();
                boolean bad = all.contains("Failure") || all.contains("INSTALL_FAILED")
                        || all.contains("Error") || all.contains("Exception")
                        || all.contains("失败");
                if (code == 0 && !bad) return "成功";
                if (all.contains("Failure [null]")) {
                    return "失败：系统没返回原因。常见于分片不齐（缺 base 或某个 split）、与已装版本签名不一致。";
                }
                return "失败(exit " + code + ") " + (all.length() > 0 ? all : "没有输出");
            } catch (Throwable t) {
                Log.e(TAG, "installSplitApks failed", t);
                return "失败：" + t.getMessage();
            } finally {
                if (errThread != null) errThread.interrupt();
                try {
                    IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
                    if (svc != null && !temps.isEmpty()) {
                        StringBuilder rm = new StringBuilder("rm -f");
                        for (String t : temps) rm.append(" '").append(t).append("'");
                        runRemote(new String[]{"sh", "-c", rm.toString()}, "split-install-cleanup");
                    }
                } catch (Throwable ignored) {}
            }
        });
        try {
            return future.get(120, TimeUnit.SECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            IRemoteProcess p = procRef[0];
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
            return "失败：安装超时（120 秒）";
        } catch (Throwable t) {
            future.cancel(true);
            return "失败：" + t.getMessage();
        }
    }

    /** 把 APK 流传到 Shizuku shell 可读写的临时目录，避免直接读应用私有目录被 SELinux/权限拦截。 */
    private static boolean pushFileToShellTemp(IShizukuService svc, File apk, String temp) {
        IRemoteProcess proc = null;
        try {
            proc = svc.newProcess(new String[]{"sh", "-c", "cat > '" + temp + "'"}, null, null);
            if (proc == null) return false;
            OutputStream os = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(
                    proc.getOutputStream());
            FileInputStream in = new FileInputStream(apk);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                os.flush();
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
                try { os.close(); } catch (Throwable ignored) {}
            }
            int code = proc.waitFor();
            String err = readAll(proc.getErrorStream(), MAX_OUTPUT);
            if (code != 0) {
                Log.w(TAG, "push apk temp failed: " + err);
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "push apk temp failed", t);
            return false;
        } finally {
            if (proc != null) try { proc.destroy(); } catch (Throwable ignored) {}
        }
    }

    /** 是否可以直接走 Shizuku 静默安装（无线调试已授权或内置核心已接管 shell） */
    public static boolean canSilentInstall() {
        return isConnected() && isAuthorized();
    }
}
