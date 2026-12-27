package com.roomarchive.server;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;

import com.roomarchive.server.netdisk.AccountTransfer;
import com.roomarchive.server.netdisk.DownloadSource;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 网盘下载器（第 1 步）：
 * - 任务落 SQLite，可暂停/继续/重启后恢复；
 * - 按平台限制连接数，2MB 分片，分片完成位图保证断点续传；
 * - 429/503 阶梯退避，401/403/410 自动重新解析直链；
 * - 前台服务 + 通知 + WakeLock 保活。
 */
public class PanDownloader {

    public interface Listener {
        void onStart(String name, long total);
        void onProgress(String name, int percent, long done, long total);
        default void onSpeed(double mbps, int conns, int target) {}
        default void onState(String state) {}
        void onDone(File file);
        void onError(String msg);
    }

    public static final class Handle implements DownloadBudget.StopCheck {
        public final long id;
        private final Context ctx;
        private final Listener listener;
        private volatile boolean paused;
        private volatile boolean canceled;
        /** 线程已经真正在跑（排队中的任务为 false） */
        volatile boolean active;
        /** 这个任务允许"切到移动数据就自动暂停"（本来是 Wi-Fi 起的任务才开） */
        volatile boolean guardMetered;
        /** 最近一次采样的瞬时速度（MB/s），给界面算剩余时间 */
        volatile double speedMbps;
        private volatile int generation;

        Handle(Context c, long id, Listener l) {
            this.ctx = c.getApplicationContext();
            this.id = id;
            this.listener = l;
        }

        public void pause() {
            paused = true;
            DownloadTaskStore.get(ctx).pause(id);
            DownloadService.syncPan(ctx, null, -1, 0);
        }

        public void resume() {
            paused = false;
            canceled = false;
            DownloadTaskStore.Task t = DownloadTaskStore.get(ctx).get(id);
            if (t == null || t.status == DownloadTaskStore.STATUS_DONE) return;
            startTask(ctx, id, listener);
        }

        public void cancel() {
            canceled = true;
            paused = true;
            synchronized (WAIT) { WAIT.remove(id); }
            DownloadTaskStore.Task t = DownloadTaskStore.get(ctx).get(id);
            DownloadTaskStore.get(ctx).cancel(id);
            if (t != null) {
                try { t.part().delete(); } catch (Throwable ignored) {}
                try { t.map().delete(); } catch (Throwable ignored) {}
            }
            RUNNING.remove(id);
            DownloadService.syncPan(ctx, null, -1, 0);
        }

        @Override public boolean stopped() { return paused || canceled; }
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/122.0.0.0 Mobile Safari/537.36";
    /** 老任务默认分片；新任务从任务表 chunk_size 取 4MB。 */
    private static final long CHUNK = 2L * 1024L * 1024L;
    private static final int START_CONN = 4;
    private static final int SEG_MIN = 1024 * 1024;
    private static final int MAX_CONN = 32;
    private static final Map<Long, Handle> RUNNING = new ConcurrentHashMap<>();

    /** 任务级排队：超并发上限的任务先在这等着，有槽位再拉起来 */
    private static final Map<Long, Listener> WAIT = new java.util.LinkedHashMap<>();

    private static final class PauseSignal extends Exception {}
    /** 下载中从 Wi-Fi 切到移动数据，自动暂停不让流量闷头烧 */
    private static final class MeteredSignal extends Exception {}
    private static final class RefreshSignal extends Exception {}
    private static final class RetrySignal extends Exception {
        final int code;
        final int retryAfter;
        RetrySignal(int code, int retryAfter) { this.code = code; this.retryAfter = retryAfter; }
    }

    /** 兼容旧调用：直链 / 网盘单文件。 */
    public static Handle start(final Context ctx, final String urlStr, final String referer,
                               final String suggestedName, final Listener l) {
        DownloadSource s = new DownloadSource();
        s.url = urlStr;
        s.referer = referer == null ? "" : referer;
        s.fileName = suggestedName == null ? "" : suggestedName;
        String p = "";
        try { p = NetDiskResolver.detect(urlStr); } catch (Throwable ignored) {}
        return start(ctx, s, p, l);
    }

    public static Handle start(final Context ctx, DownloadSource src, String platform,
                               final Listener l) {
        if (src == null || src.url == null || src.url.trim().isEmpty()) {
            if (l != null) UI.post(() -> l.onError(I18n.t("下载地址为空")));
            return null;
        }
        String name = src.fileName;
        if (name == null || name.trim().isEmpty()) name = pickName(src.url);
        if (src.kernel == null || src.kernel.length() == 0) src.kernel = DownloadKernel.get(ctx);
        if (src.connections <= 0) src.connections = DownloadTuning.getConnections(ctx);
        if (src.chunkSize <= 0) src.chunkSize = DownloadTuning.getChunkSize(ctx);
        File dest = uniqueFile(ctx, name);
        long id = DownloadTaskStore.get(ctx).create(src, platform, dest);
        Handle h = new Handle(ctx, id, l);
        RUNNING.put(id, h);
        startTask(ctx, id, l);
        return h;
    }

    public static Handle resume(final Context ctx, long taskId, final Listener l) {
        DownloadTaskStore.Task t = DownloadTaskStore.get(ctx).get(taskId);
        if (t == null || t.status == DownloadTaskStore.STATUS_DONE
                || t.status == DownloadTaskStore.STATUS_CANCELED) return null;
        Handle h = new Handle(ctx, taskId, l);
        RUNNING.put(taskId, h);
        startTask(ctx, taskId, l);
        return h;
    }

    public static void pause(long taskId) {
        Handle h = RUNNING.get(taskId);
        if (h != null) { h.pause(); return; }
        Listener l;
        synchronized (WAIT) { l = WAIT.remove(taskId); }
        if (l != null) {
            Context c = AppCtx.get();
            if (c != null) {
                DownloadTaskStore.get(c).pause(taskId);
                DownloadService.syncPan(c, null, -1, 0);
            }
            UI.post(() -> l.onState(I18n.t("已暂停")));
        }
    }

    public static void cancel(long taskId) {
        Handle h = RUNNING.get(taskId);
        if (h != null) h.cancel();
        else {
            synchronized (WAIT) { WAIT.remove(taskId); }
            Context c = AppCtx.get();
            if (c != null) DownloadTaskStore.get(c).cancel(taskId);
        }
    }

    public static List<DownloadTaskStore.Task> tasks() {
        Context c = AppCtx.get();
        return c == null ? new ArrayList<>() : DownloadTaskStore.get(c).list();
    }

    public static boolean isActive(long taskId) {
        Handle h = RUNNING.get(taskId);
        return h != null && h.active && !h.paused && !h.canceled;
    }

    /** 这个任务当前的瞬时速度（MB/s），没有在跑就是 0 */
    public static double speedOf(long taskId) {
        Handle h = RUNNING.get(taskId);
        return h == null ? 0 : h.speedMbps;
    }

    /**
     * 自愈：进程被系统清掉后，任务表里还留着"下载中"，但内存里早就没有对应的线程了。
     * 这种任务以前在界面上既不动、也没有"继续"按钮，等于死在那儿。启动时统一改成"已暂停"。
     */
    public static int reconcileStale(Context ctx) {
        int n = 0;
        try {
            DownloadTaskStore store = DownloadTaskStore.get(ctx);
            for (DownloadTaskStore.Task t : store.list()) {
                if (t == null || t.status != DownloadTaskStore.STATUS_RUNNING) continue;
                if (isActive(t.id)) continue;
                store.markInterrupted(t.id);
                n++;
            }
        } catch (Throwable ignored) {}
        return n;
    }

    /** 排队中的任务数（给界面显示"还有几个在等"） */
    public static int waitingCount() {
        synchronized (WAIT) { return WAIT.size(); }
    }

    public static int activeCount() {
        int n = 0;
        for (Handle h : RUNNING.values()) if (h.active && !h.paused && !h.canceled) n++;
        return n;
    }

    public static String activeName() {
        for (Handle h : RUNNING.values()) {
            if (!h.active || h.paused || h.canceled) continue;
            DownloadTaskStore.Task t = DownloadTaskStore.get(h.ctx).get(h.id);
            if (t != null) return t.fileName;
        }
        return "";
    }

    /** 给浏览器顶部状态条用：当前活动任务的一句话摘要 */
    public static String activeSummary() {
        Handle first = null;
        DownloadTaskStore.Task firstTask = null;
        for (Handle h : RUNNING.values()) {
            if (!h.active || h.paused || h.canceled) continue;
            DownloadTaskStore.Task t = DownloadTaskStore.get(h.ctx).get(h.id);
            if (t == null) continue;
            if (firstTask == null) { first = h; firstTask = t; }
            else if (t.id < firstTask.id) { first = h; firstTask = t; }
        }
        if (firstTask == null) return "";
        int pct = firstTask.pct();
        String size = firstTask.total > 0
                ? String.format(Locale.US, "%.1f/%.1f MB", firstTask.downloaded / 1e6, firstTask.total / 1e6)
                : String.format(Locale.US, "%.1f MB", firstTask.downloaded / 1e6);
        String conn = firstTask.connections > 1 ? " · " + firstTask.connections + I18n.t(" 线程") : "";
        return firstTask.fileName + " · " + pct + "% · " + size + conn;
    }

    public static int activePct() {
        for (Handle h : RUNNING.values()) {
            if (!h.active || h.paused || h.canceled) continue;
            DownloadTaskStore.Task t = DownloadTaskStore.get(h.ctx).get(h.id);
            if (t != null) return t.pct();
        }
        return -1;
    }

    private static void startTask(Context ctx, long id, Listener l) {
        DownloadService.start(ctx);
        final Context app = ctx.getApplicationContext();
        final int cap = DownloadTuning.getConcurrentTasks(app);
        synchronized (WAIT) {
            int running = 0;
            for (Handle h : RUNNING.values()) if (h.active) running++;
            if (running >= cap) {
                WAIT.put(id, l);
                final int total = WAIT.size();
                UI.post(() -> { if (l != null) l.onState(I18n.t("排队中（前面还有 ") + (total - 1) + I18n.t(" 个）")); });
                DownloadService.syncPan(app, null, -1, 0);
                return;
            }
        }
        Handle h = RUNNING.get(id);
        if (h != null) h.active = true;
        new Thread(() -> run(app, id, l), "ik-pan-download").start();
    }

    /** 有槽位了就把队列里最早的那个拉起来 */
    private static void pump() {
        long nextId;
        Listener l;
        synchronized (WAIT) {
            if (WAIT.isEmpty()) return;
            java.util.Iterator<Map.Entry<Long, Listener>> it = WAIT.entrySet().iterator();
            Map.Entry<Long, Listener> e = it.next();
            it.remove();
            nextId = e.getKey();
            l = e.getValue();
        }
        Context c = AppCtx.get();
        if (c == null) return;
        DownloadTaskStore.Task t = DownloadTaskStore.get(c).get(nextId);
        if (t == null || t.status == DownloadTaskStore.STATUS_CANCELED
                || t.status == DownloadTaskStore.STATUS_DONE
                || t.status == DownloadTaskStore.STATUS_PAUSED) {
            pump();
            return;
        }
        Handle h = new Handle(c, nextId, l);
        RUNNING.put(nextId, h);
        startTask(c, nextId, l);
    }

    private static void run(Context ctx, long id, Listener l) {
        DownloadTaskStore store = DownloadTaskStore.get(ctx);
        DownloadTaskStore.Task t = store.get(id);
        if (t == null) return;
        Handle h = RUNNING.get(id);
        if (h == null) return;
        int gen = store.beginAttempt(id);
        h.generation = gen;
        DownloadSource src = t.toSource();
        if (src.kernel == null || src.kernel.length() == 0) src.kernel = DownloadKernel.IK;
        if (src.fileName == null || src.fileName.isEmpty()) src.fileName = t.fileName;
        if (src.connections <= 0) {
            src.connections = t.connections > 0 ? t.connections : DownloadTuning.getConnections(ctx);
        }
        if (src.chunkSize <= 0) {
            src.chunkSize = t.chunkSize > 0 ? t.chunkSize : DownloadTuning.getChunkSize(ctx);
        }
        String platform = t.platform == null ? "" : t.platform;
        if (platform.isEmpty()) {
            try { platform = NetDiskResolver.detect(src.url); } catch (Throwable ignored) {}
        }
        DownloadBudget.get().configure(DownloadTuning.getGlobalLimit(ctx));
        if (l != null) UI.post(() -> l.onStart(t.fileName, t.total));
        DownloadService.syncPan(ctx, t.fileName, -1, 0);

        long tStart = System.currentTimeMillis();
        boolean startedMetered = meteredNow(ctx);
        h.guardMetered = !startedMetered && DownloadTuning.isPauseOnMetered(ctx);

        int hardErrors = 0;
        int refreshes = 0;
        int retries = 0;
        try {
            while (hardErrors < 3 && !h.stopped()) {
                try {
                    Probe p = probe(ctx, src, platform);
                    if (p.total > 0 && src.size != p.total) {
                        src.size = p.total;
                        store.updateSource(id, src);
                    }
                    if (p.ranges && p.total >= SEG_MIN
                            && maxConn(src, platform, src.kernel) > 1) {
                        segmented(ctx, h, l, store, id, gen, src, p.total, platform);
                    } else {
                        single(ctx, h, l, store, id, gen, src, p.total, platform);
                    }
                    if (h.paused) throw new PauseSignal();
                    finishFile(ctx, h, l, store, id, gen, t, src);
                    File out = store.get(id) == null ? null : store.get(id).dest();
                    long cost = Math.max(1, System.currentTimeMillis() - tStart);
                    double mbps = (out != null && out.length() > 0)
                            ? (out.length() / 1048576.0) / (cost / 1000.0) : 0;
                    DownloadNotifier.done(ctx, t.fileName, out == null ? 0 : out.length(), cost, mbps);
                    return;
                } catch (PauseSignal ps) {
                    store.pause(id);
                    final String state = I18n.t("已暂停");
                    UI.post(() -> { if (l != null) l.onState(state); });
                    return;
                } catch (MeteredSignal ms) {
                    store.pause(id);
                    final String state = I18n.t("已切到移动数据，自动暂停了；连回 Wi-Fi 或点继续可以接着下");
                    UI.post(() -> { if (l != null) l.onState(state); });
                    DownloadNotifier.meteredPaused(ctx, t.fileName);
                    return;
                } catch (RefreshSignal rs) {
                    if (++refreshes > 4) throw new Exception(I18n.t("直链失效，自动重取 4 次仍失败，请回原页面再点一次下载"));
                    DownloadSource fresh = refresh(src, t.fileName);
                    if (fresh == null) throw new Exception(I18n.t("直链已失效，请返回解析页重新获取"));
                    if (fresh.size > 0 && src.size > 0 && fresh.size != src.size) store.resetPart(id);
                    src = fresh;
                    store.updateSource(id, src);
                    retries = 0;
                    final String state = I18n.t("直链失效，已重新取链");
                    UI.post(() -> { if (l != null) l.onState(state); });
                } catch (RetrySignal rt) {
                    if (++retries > 6) throw new Exception(I18n.t("服务器持续返回 HTTP ") + rt.code);
                    waitBackoff(h, retries, rt.retryAfter);
                } catch (Throwable e) {
                    hardErrors++;
                    if (hardErrors >= 3) throw e;
                    waitBackoff(h, hardErrors, 0);
                }
            }
            if (h.canceled) {
                store.cancel(id);
                if (t != null) AccountTransfer.cleanupAsync(ctx, t.cleanupId);
                return;
            }
            if (h.paused) store.pause(id);
        } catch (Throwable e) {
            if (h.canceled) {
                store.cancel(id);
                if (t != null) AccountTransfer.cleanupAsync(ctx, t.cleanupId);
            } else if (h.paused) {
                store.pause(id);
                UI.post(() -> { if (l != null) l.onState(I18n.t("已暂停")); });
            } else {
                String msg = brief(e);
                if (!(e instanceof MeteredSignal)) DownloadNotifier.failed(ctx, t.fileName, msg);
                store.fail(id, gen, msg);
                if (t != null) AccountTransfer.cleanupAsync(ctx, t.cleanupId);
                final String m = msg;
                UI.post(() -> { if (l != null) l.onError(m); });
                DownloadService.syncPan(ctx, null, -1, 0);
            }
        } finally {
            Handle self = RUNNING.get(id);
            if (self != null) self.active = false;
            RUNNING.remove(id);
            DownloadService.syncPan(ctx, null, -1, 0);
            try { pump(); } catch (Throwable ignored) {}
        }
    }

    private static final class Probe {
        boolean ranges;
        long total;
    }

    private static Probe probe(Context ctx, DownloadSource src, String platform) throws Exception {
        HttpURLConnection c = open(ctx, src, 0, 0);
        try {
            c.connect();
            int code = c.getResponseCode();
            if (code == 401 || code == 403 || code == 410) throw new RefreshSignal();
            if (code == 429 || code == 503) {
                int wait = retryAfter(c);
                DownloadBudget.get().throttle(platform, wait);
                throw new RetrySignal(code, wait);
            }
            if (code == 416) {
                Probe p = new Probe();
                p.total = src.size;
                p.ranges = true;
                return p;
            }
            if (code != 200 && code != 206) throw new Exception(I18n.t("服务器返回 HTTP ") + code);
            Probe p = new Probe();
            if (code == 206) {
                p.ranges = true;
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try { p.total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }
                    catch (Throwable ignored) {}
                }
            } else {
                p.total = c.getContentLengthLong();
            }
            if (p.total <= 0) p.total = src.size;
            String ct = c.getContentType();
            if (ct != null && ct.toLowerCase(Locale.US).contains("text/html")
                    && p.total < 512 * 1024) {
                throw new RefreshSignal();
            }
            return p;
        } finally {
            try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    /** 单连接断点续传。 */
    private static void single(Context ctx, Handle h, Listener l, DownloadTaskStore store,
                               long id, int gen, DownloadSource src, long total,
                               String platform) throws Exception {
        File part = store.get(id).part();
        File dir = part.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        long have = part.exists() ? part.length() : 0;
        if (total > 0 && have > total) { part.delete(); have = 0; }
        DownloadBudget.TaskWindow window = DownloadBudget.get().newWindow(1, 1);
        DownloadBudget.Lease lease = DownloadBudget.get().acquire(platform, window, h);
        if (lease == null) throw new PauseSignal();
        HttpURLConnection c = null;
        try {
            c = open(ctx, src, have, -1);
            c.connect();
            int code = c.getResponseCode();
            if (code == 401 || code == 403 || code == 410) throw new RefreshSignal();
            if (code == 429 || code == 503) {
                int wait = retryAfter(c);
                DownloadBudget.get().throttle(platform, wait);
                window.throttle(wait);
                throw new RetrySignal(code, wait);
            }
            if (code == 416 && total > 0 && have >= total) return;
            if (code == 200 && have > 0) {
                c.disconnect();
                part.delete();
                lease.close();
                lease = null;
                single(ctx, h, l, store, id, gen, src, total, platform);
                return;
            }
            if (code != 200 && code != 206) throw new Exception(I18n.t("服务器返回 HTTP ") + code);
            long len = c.getContentLengthLong();
            if (len > 0 && code == 206) total = have + len;
            else if (len > 0) total = len;
            if (total <= 0) total = src.size;
            store.progress(id, gen, have, total);
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(part, code == 206 && have > 0);
            byte[] buf = new byte[128 * 1024];
            long done = have, lastUi = 0, lastStore = 0;
            long lastBytes = have, lastTime = System.currentTimeMillis();
            long lastNet = System.currentTimeMillis();
            try {
                int r;
                while ((r = in.read(buf)) > 0) {
                    if (h.stopped()) throw new PauseSignal();
                    BandwidthLimiter.acquire(r, h);
                    out.write(buf, 0, r);
                    done += r;
                    long now = System.currentTimeMillis();
                    if (h.guardMetered && total > 5 * 1048576L && now - lastNet > 1500) {
                        lastNet = now;
                        if (meteredNow(ctx)) throw new MeteredSignal();
                    }
                    if (now - lastUi > 250) {
                        lastUi = now;
                        double mbps = (done - lastBytes) / 1048576.0
                                / Math.max(0.001, (now - lastTime) / 1000.0);
                        lastBytes = done; lastTime = now;
                        final long d = done, t = total;
                        final int pv = total > 0 ? (int) (done * 100 / total) : -1;
                        h.speedMbps = mbps;
                        UI.post(() -> { if (l != null) { l.onProgress(src.fileName, pv, d, t); l.onSpeed(mbps, 1, 1); } });
                    }
                    if (now - lastStore > 1000) {
                        lastStore = now;
                        store.progress(id, gen, done, total);
                        DownloadService.syncPan(ctx, src.fileName,
                                total > 0 ? (int) (done * 100 / total) : -1, done);
                    }
                }
                out.flush();
            } finally {
                try { out.close(); } catch (Throwable ignored) {}
                try { in.close(); } catch (Throwable ignored) {}
            }
            if (total > 0 && part.length() < total * 0.99)
                throw new Exception(I18n.t("传输中断，已保留 ") + part.length() + I18n.t(" 字节"));
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }
            if (lease != null) lease.close();
        }
    }

    /** 动态分片 + 平台连接上限 + 断点位图。 */
    private static void segmented(Context ctx, Handle h, Listener l, DownloadTaskStore store,
                                  long id, int gen, DownloadSource src, long total,
                                  String platform) throws Exception {
        File part = store.get(id).part();
        File mapFile = store.get(id).map();
        File dir = part.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        boolean smart = DownloadTuning.isSmart(ctx);
        long chunkTmp = src.chunkSize > 0 ? src.chunkSize : DownloadTuning.DEF_CHUNK;
        // 只在分片还没定过的任务上自动挑粒度；续传必须沿用原来那套分片，否则位图对不上会白下
        if (smart && total > 0 && src.chunkSize <= 0) chunkTmp = DownloadTuning.smartChunk(total);
        if (chunkTmp < 1024L * 1024L) chunkTmp = 1024L * 1024L;
        final long chunk = chunkTmp;
        int maxTry = maxConn(src, platform, src.kernel);
        if (smart && total > 0) maxTry = DownloadTuning.smartConn(total, chunk, maxTry);
        final int max = maxTry;
        if (max <= 1) {
            single(ctx, h, l, store, id, gen, src, total, platform);
            return;
        }
        // 把真正生效的分片/线程数写回任务，列表里显示的就是实话
        src.chunkSize = chunk;
        src.connections = max;
        try { store.updateSource(id, src); } catch (Throwable ignored) {}
        if (!part.exists() || part.length() != total) {
            RandomAccessFile rf = new RandomAccessFile(part, "rw");
            try { rf.setLength(total); } finally { rf.close(); }
            mapFile.delete();
        }
        int chunks = (int) ((total + chunk - 1) / chunk);
        byte[] map = new byte[chunks];
        if (mapFile.exists() && mapFile.length() == chunks) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(mapFile)) {
                int off = 0, r;
                while (off < chunks && (r = in.read(map, off, chunks - off)) > 0) off += r;
            }
        } else {
            mapFile.delete();
        }
        AtomicLong done = new AtomicLong(0);
        for (int i = 0; i < chunks; i++) {
            if (map[i] == 1) done.addAndGet(chunkLen(i, total, chunks, chunk));
        }
        final long already = done.get();
        store.progress(id, gen, already, total);
        DownloadService.syncPan(ctx, src.fileName,
                total > 0 ? (int) (already * 100 / total) : -1, already);

        ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < chunks; i++) if (map[i] != 1) queue.add(i);
        // Wi-Fi 下开局就上 8 条，别让爬坡白等十几秒；流量下老实 4 条起
        int startConn = meteredNow(ctx) ? START_CONN : 8;
        int start = Math.min(max, Math.max(1, Math.min(startConn, queue.size())));
        DownloadBudget.TaskWindow window = DownloadBudget.get().newWindow(start, max);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(0, max, 30L, TimeUnit.SECONDS,
                new SynchronousQueue<Runnable>(), new ThreadFactory() {
            private final AtomicInteger n = new AtomicInteger();
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "ik-dl-" + id + "-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        AtomicBoolean stop = new AtomicBoolean(false);
        AtomicReference<Throwable> fatal = new AtomicReference<>();
        AtomicInteger workers = new AtomicInteger();
        AtomicInteger noGain = new AtomicInteger();
        AtomicBoolean growStopped = new AtomicBoolean(false);
        final AtomicInteger chunkFails = new AtomicInteger();
        final int failCap = Math.max(8, chunks / 4);
        final double[] bestMbps = {0};
        final long[] lastBytes = {already};
        final int[] rampTicks = {0};
        final int[] lastTarget = {start};
        Object mapLock = new Object();
        RandomAccessFile mapRaf = new RandomAccessFile(mapFile, "rw");
        if (mapRaf.length() != chunks) mapRaf.setLength(chunks);

        Runnable worker = () -> {
            try {
                while (!stop.get() && !h.stopped()) {
                    if (workers.get() > window.target()) break;
                    if (window.active() >= window.target()) break;
                    Integer idx = queue.poll();
                    if (idx == null) break;
                    long from = (long) idx * chunk;
                    long to = Math.min(total - 1, from + chunk - 1);
                    DownloadBudget.Lease lease = DownloadBudget.get().acquire(platform, window, h);
                    if (lease == null) throw new PauseSignal();
                    try {
                        downloadChunk(ctx, src, part, h, window, platform, from, to);
                    } catch (RefreshSignal | PauseSignal | RetrySignal e) {
                        throw e;
                    } catch (Exception e) {
                        // 一片卡死不连累整个任务：放回队列让别的线程再试，失败太多次才认账
                        if (chunkFails.incrementAndGet() > failCap) throw e;
                        queue.add(idx);
                        sleep(h, 2);
                        continue;
                    } finally {
                        lease.close();
                    }
                    synchronized (mapLock) {
                        if (map[idx] == 1) continue;
                        map[idx] = 1;
                        mapRaf.seek(idx);
                        mapRaf.write(1);
                    }
                    done.addAndGet(chunkLen(idx, total, chunks, chunk));
                }
            } catch (Throwable e) {
                if (!h.stopped() && !(e instanceof PauseSignal)) fatal.compareAndSet(null, e);
                stop.set(true);
            } finally {
                workers.decrementAndGet();
            }
        };

        for (int i = 0; i < start; i++) spawn(pool, worker, workers, max);

        ScheduledExecutorService tick = Executors.newSingleThreadScheduledExecutor();
        final AtomicBoolean meteredHit = new AtomicBoolean(false);
        tick.scheduleWithFixedDelay(() -> {
            long now = System.currentTimeMillis();
            long d = done.get();
            double mbps = (d - lastBytes[0]) / 2.0 / 1048576.0;
            lastBytes[0] = d;
            int pv = total > 0 ? (int) (d * 100 / total) : -1;
            int target = window.target();
            int active = window.active();
            if (target < lastTarget[0]) {
                growStopped.set(false);
                noGain.set(0);
                bestMbps[0] = 0;
                rampTicks[0] = 6;
            }
            lastTarget[0] = target;
            h.speedMbps = mbps;
            UI.post(() -> {
                if (l != null) {
                    l.onProgress(src.fileName, pv, d, total);
                    l.onSpeed(mbps, Math.max(1, active), target);
                }
            });
            store.progress(id, gen, d, total);
            DownloadService.syncPan(ctx, src.fileName, pv, d);
            if (h.stopped()) {
                stop.set(true);
                tick.shutdown();
                pool.shutdownNow();
                return;
            }
            if (h.guardMetered && total > 5 * 1048576L && meteredNow(ctx)) {
                meteredHit.set(true);
                stop.set(true);
                tick.shutdown();
                pool.shutdownNow();
                return;
            }
            if (d >= total || (queue.isEmpty() && workers.get() == 0)) {
                stop.set(true);
                tick.shutdown();
                pool.shutdown();
                return;
            }

            boolean adaptive = DownloadTuning.isAdaptive(ctx);
            if (adaptive) {
                if (rampTicks[0] < 6 && target < max) {
                    rampTicks[0]++;
                    window.setTarget(Math.min(max, target + 2));
                } else {
                    if (mbps > bestMbps[0] * 1.05) {
                        bestMbps[0] = mbps;
                        noGain.set(0);
                        if (target < max) window.setTarget(Math.min(max, target + 2));
                    } else {
                        noGain.incrementAndGet();
                    }
                    if (mbps < bestMbps[0] * 0.8 && target > START_CONN) {
                        window.setTarget(Math.max(START_CONN, target - 4));
                    }
                    if (noGain.get() >= 3) growStopped.set(true);
                }
                window.recover(now);
            } else {
                window.setTarget(max);
            }

            if (!growStopped.get() || !adaptive) {
                while (workers.get() < window.target() && !queue.isEmpty()) {
                    spawn(pool, worker, workers, max);
                }
            }
        }, 0, 2, TimeUnit.SECONDS);

        try {
            while (!pool.awaitTermination(500, TimeUnit.MILLISECONDS)) {
                if (h.stopped()) { pool.shutdownNow(); break; }
                if (fatal.get() != null) { pool.shutdownNow(); break; }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            tick.shutdownNow();
            pool.shutdownNow();
            try { mapRaf.close(); } catch (Throwable ignored) {}
        }
        if (meteredHit.get() && !h.canceled) throw new MeteredSignal();
        if (h.stopped()) throw new PauseSignal();
        Throwable err = fatal.get();
        if (err != null) {
            if (err instanceof RefreshSignal) throw (RefreshSignal) err;
            if (err instanceof RetrySignal) throw (RetrySignal) err;
            if (err instanceof PauseSignal) throw (PauseSignal) err;
            throw new Exception(brief(err));
        }
        if (done.get() < total) throw new Exception(I18n.t("部分分片下载失败，已保留断点"));
        if (part.length() < total * 0.99) throw new Exception(I18n.t("分片文件不完整"));
    }

    private static void spawn(ThreadPoolExecutor pool, Runnable worker,
                              AtomicInteger workers, int max) {
        if (workers.get() >= max) return;
        workers.incrementAndGet();
        try {
            pool.execute(worker);
        } catch (Throwable t) {
            workers.decrementAndGet();
        }
    }

    private static void downloadChunk(Context ctx, DownloadSource src, File part, Handle h,
                                      DownloadBudget.TaskWindow window, String platform,
                                      long start, long end) throws Exception {
        Exception last = null;
        RetrySignal rateLimited = null;
        // 断点接在分片内部：中途断了就从断的地方接着要，而不是把整片重拉一遍
        long pos = start;
        for (int attempt = 0; attempt < 4; attempt++) {
            if (h.stopped()) throw new PauseSignal();
            DownloadBudget.Lease lease = DownloadBudget.get().acquire(platform, window, h);
            if (lease == null) throw new PauseSignal();
            HttpURLConnection c = null;
            try {
                c = open(ctx, src, pos, end);
                c.connect();
                int code = c.getResponseCode();
                if (code == 401 || code == 403 || code == 410) throw new RefreshSignal();
                if (code == 429 || code == 503) {
                    int wait = retryAfter(c);
                    rateLimited = new RetrySignal(code, wait);
                    DownloadBudget.get().throttle(platform, wait);
                    window.throttle(wait);
                    c.disconnect();
                    lease.close();
                    lease = null;
                    sleep(h, wait > 0 ? Math.min(30, wait) : backoffSeconds(attempt + 1));
                    continue;
                }
                if (code != 206 && !(code == 200 && pos == 0))
                    throw new Exception(I18n.t("分片 HTTP ") + code);
                InputStream in = c.getInputStream();
                RandomAccessFile f = new RandomAccessFile(part, "rw");
                FileChannel ch = f.getChannel();
                byte[] buf = new byte[64 * 1024];
                int r;
                try {
                    while ((r = in.read(buf)) > 0) {
                        if (h.stopped()) throw new PauseSignal();
                        BandwidthLimiter.acquire(r, h);
                        ByteBuffer bb = ByteBuffer.wrap(buf, 0, r);
                        while (bb.hasRemaining()) pos += ch.write(bb, pos);
                    }
                } finally {
                    try { ch.close(); } catch (Throwable ignored) {}
                    try { f.close(); } catch (Throwable ignored) {}
                    try { in.close(); } catch (Throwable ignored) {}
                }
                if (pos >= end + 1) return;
                throw new Exception(I18n.t("分片长度不足"));
            } catch (RefreshSignal | PauseSignal e) {
                throw e;
            } catch (Exception e) {
                last = e;
                // 卡住/超时：已经落盘的部分保留，退避一下从 pos 接着要
                if (attempt < 3) sleep(h, backoffSeconds(attempt + 1));
            } finally {
                if (c != null) {
                    try { c.disconnect(); } catch (Throwable ignored) {}
                }
                if (lease != null) lease.close();
            }
        }
        if (rateLimited != null) throw rateLimited;
        throw last == null ? new Exception(I18n.t("分片下载失败")) : last;
    }

    private static void finishFile(Context ctx, Handle h, Listener l, DownloadTaskStore store,
                                   long id, int gen, DownloadTaskStore.Task t, DownloadSource src) throws Exception {
        File part = store.get(id).part();
        File dest = store.get(id).dest();
        if (part.length() < 1024) throw new Exception(I18n.t("文件内容为空"));
        long expect = src.size > 0 ? src.size : t.total;
        if (expect > 0) {
            long real = part.length();
            long diff = Math.abs(real - expect);
            if (diff > Math.max(65536L, expect / 100)) {
                throw new Exception(I18n.t("大小对不上：服务器说 ") + mb(expect) + I18n.t("，实际 ") + mb(real)
                        + I18n.t("，文件可能被截断，断点已保留"));
            }
        }
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) throw new Exception(I18n.t("文件写入失败"));
        File map = store.get(id).map();
        if (map.exists()) map.delete();
        String md5 = md5(dest);
        store.done(id, gen, md5);
        AccountTransfer.cleanupAsync(ctx, t.cleanupId);
        final File f = dest;
        UI.post(() -> { if (l != null) l.onDone(f); });
        DownloadService.syncPan(ctx, null, -1, 0);
    }

    private static HttpURLConnection open(Context ctx, DownloadSource src, long start, long end) throws Exception {
        String url = src.url.replace(" ", "%20");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        // 分段请求自带断点，卡住就早点重连把这段接上；单连接整条流不能随便掐，给足 45 秒
        c.setReadTimeout(end >= 0 ? 18000 : 45000);
        c.setRequestMethod("GET");
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Encoding", "identity");
        if (start >= 0) c.setRequestProperty("Range", end >= 0 ? ("bytes=" + start + "-" + end) : ("bytes=" + start + "-"));
        if (src.referer != null && src.referer.length() > 0) {
            c.setRequestProperty("Referer", src.referer);
            try {
                URL u = new URL(src.referer);
                c.setRequestProperty("Origin", u.getProtocol() + "://" + u.getHost());
            } catch (Throwable ignored) {}
        }
        if (src.cookie != null && src.cookie.length() > 0) c.setRequestProperty("Cookie", src.cookie);
        for (Map.Entry<String, String> e : src.headers.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) c.setRequestProperty(e.getKey(), e.getValue());
        }
        if (c.getRequestProperty("Cookie") == null) {
            try {
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null && cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
            } catch (Throwable ignored) {}
        }
        return c;
    }

    private static DownloadSource refresh(DownloadSource old, String fileName) {
        try {
            JSONObject ref = new JSONObject(old.refreshRef == null ? "{}" : old.refreshRef);
            String platform = ref.optString("platform", "");
            String share = ref.optString("url", "");
            String pwd = ref.optString("pwd", "");
            // 浏览器下载：直链多半带过期时间戳，过期就回原入口地址重新抓一次，接着断点续传
            if ("browser".equals(platform)) {
                String entry = ref.optString("url", "");
                String page = ref.optString("page", "");
                if (entry.isEmpty()) entry = old.url;
                if (entry.isEmpty()) return null;
                BrowserDownloadBridge.Info info = BrowserDownloadBridge.resolveFresh(
                        entry, page.isEmpty() ? old.referer : page, null, old.cookie);
                if (info == null || info.url == null || info.error != null) return null;
                DownloadSource s = new DownloadSource();
                s.url = info.url;
                s.fileName = old.fileName;
                s.size = info.size > 0 ? info.size : old.size;
                s.referer = page.isEmpty() ? old.referer : page;
                s.cookie = old.cookie;
                if (old.headers != null) s.headers.putAll(old.headers);
                s.connections = old.connections;
                s.chunkSize = old.chunkSize;
                s.kernel = old.kernel;
                s.refreshRef = old.refreshRef;
                return s;
            }
            if (platform.isEmpty() || share.isEmpty()) return null;
            NetDiskResolver.Result r = NetDiskResolver.resolveDirect(platform, share, pwd);
            if (r == null || (r.error != null && r.error.length() > 0)) return null;
            NetDiskResolver.Item pick = null;
            for (NetDiskResolver.Item it : r.items) {
                if (it.dir || it.directUrl == null || it.directUrl.isEmpty()) continue;
                if (it.name.equals(fileName) || it.displayName.equals(fileName)) { pick = it; break; }
                if (pick == null) pick = it;
            }
            if (pick == null) return null;
            DownloadSource s = new DownloadSource();
            s.url = pick.directUrl;
            s.fileName = fileName;
            s.size = pick.size;
            s.referer = pick.referer == null ? old.referer : pick.referer;
            s.cookie = pick.cookie == null ? old.cookie : pick.cookie;
            s.refreshRef = old.refreshRef;
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void waitBackoff(Handle h, int count, int retryAfter) {
        int sec = retryAfter > 0 ? Math.min(30, retryAfter) : backoffSeconds(count);
        sleep(h, sec);
    }

    private static int backoffSeconds(int count) {
        if (count <= 1) return 5;
        if (count == 2) return 10;
        if (count == 3) return 20;
        return 30;
    }

    private static void sleep(Handle h, int sec) {
        long end = System.currentTimeMillis() + sec * 1000L;
        while (System.currentTimeMillis() < end && !h.stopped()) {
            try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    private static int retryAfter(HttpURLConnection c) {
        try {
            String v = c.getHeaderField("Retry-After");
            if (v == null) return 0;
            return Math.max(0, Math.min(300, Integer.parseInt(v.trim())));
        } catch (Throwable t) { return 0; }
    }

    /** 当前是不是计费网络（移动数据/热点计费）。拿不到就当成不是，宁可不误暂停。 */
    static boolean meteredNow(Context ctx) {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities cap = cm.getNetworkCapabilities(n);
            if (cap == null) return false;
            return !cap.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Throwable t) {
            return false;
        }
    }

    private static int maxConn(DownloadSource src, String platform, String kernel) {
        if (DownloadKernel.COMPAT.equals(kernel)) return 1;
        String p = platform == null ? "" : platform;
        if (p.isEmpty()) {
            try { p = NetDiskResolver.detect(src.url); } catch (Throwable ignored) {}
        }
        int user = src.connections > 0 ? src.connections : DownloadTuning.DEF_CONNECTIONS;
        int cap = DownloadTuning.platformMax(p);
        return Math.max(1, Math.min(MAX_CONN, Math.min(user, cap)));
    }

    private static long chunkLen(int idx, long total, int chunks, long chunk) {
        long start = (long) idx * chunk;
        return Math.min(chunk, total - start);
    }

    private static String mb(long bytes) {
        return String.format(java.util.Locale.US, "%.2f MB", bytes / 1048576.0);
    }

    private static String md5(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Throwable t) { return ""; }
    }

    private static String brief(Throwable e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        if (m.contains("Unable to resolve host") || m.contains("UnknownHost")) return I18n.t("无法解析下载域名");
        if (e instanceof java.net.SocketTimeoutException) return I18n.t("网络超时");
        if (m.contains("ENOSPC") || m.contains("No space")) return "存储空间不足";
        return m.length() > 80 ? m.substring(0, 80) : m;
    }

    private static String pickName(String url) {
        try {
            String path = new URL(url).getPath();
            String n = path.substring(path.lastIndexOf('/') + 1);
            if (n.length() > 0) return URLDecoder.decode(n, "UTF-8");
        } catch (Throwable ignored) {}
        return I18n.t("网盘文件_") + System.currentTimeMillis();
    }

    private static File uniqueFile(Context ctx, String name) {
        File dir = FileStore.outDir(ctx);
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) { base = name.substring(0, dot); ext = name.substring(dot); }
        for (int i = 1; i < 999; i++) {
            File n = new File(dir, base + "_" + i + ext);
            if (!n.exists()) return n;
        }
        return f;
    }

    /** 给 DownloadService / 其他非 Activity 场景取 Application Context。 */
    static final class AppCtx {
        private static Context c;
        static void set(Context ctx) { c = ctx.getApplicationContext(); }
        static Context get() { return c; }
    }
}
