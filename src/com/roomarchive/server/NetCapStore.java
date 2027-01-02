package com.roomarchive.server;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 5.6.111：抓包记录落盘，重启 / 被系统回收后还能捞回来。
 *
 * 以前记录只在内存：抓了半天，切后台被回收、或者手滑重启，全没了。
 *
 * 设计取舍：
 * - 写盘绝不在抓包线程上做。push 只把一行 JSON 丢进队列，后台单线程负责追加 + 攒批 flush，
 *   否则每条请求都 fsync 一次，抓包会明显变慢。
 * - 一天一个文件（netcap/yyyyMMdd.jsonl），只保留最近 3 天，超出自动删。
 * - 单文件 8MB 封顶，超了直接停写这一天的（宁可少存，不把存储撑爆）。
 * - 正文按当天记录的 keepBody 设置存；关掉「保留正文」就不写 body。
 * - 目录在应用私有空间，卸载即清；用户可以在抓包页关掉「记住记录」。
 */
public final class NetCapStore {

    private NetCapStore() {}

    public static final String K_PERSIST = "persist_on";

    private static final int MAX_LINE = 8192;        // 单行封顶，防一条异常大的记录把文件撑爆
    private static final long MAX_FILE = 8L * 1024 * 1024;
    private static final int KEEP_DAYS = 3;
    private static final int LOAD_MAX = 800;

    private static final LinkedBlockingQueue<String> Q = new LinkedBlockingQueue<>(2000);
    private static volatile ExecutorService IO;
    private static volatile File curFile;
    private static volatile long curWrote;

    private static ExecutorService io() {
        if (IO == null) {
            synchronized (NetCapStore.class) {
                if (IO == null) {
                    ThreadPoolExecutor t = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
                            new LinkedBlockingQueue<>());
                    t.setThreadFactory(r -> {
                        Thread th = new Thread(r, "netcap-store");
                        th.setPriority(Thread.MIN_PRIORITY);
                        th.setDaemon(true);
                        return th;
                    });
                    IO = t;
                }
            }
        }
        return IO;
    }

    public static boolean persistOn(Context c) {
        try {
            return c.getApplicationContext().getSharedPreferences(NetCapture.PREF, Context.MODE_PRIVATE)
                    .getBoolean(K_PERSIST, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setPersistOn(Context c, boolean on) {
        try {
            c.getApplicationContext().getSharedPreferences(NetCapture.PREF, Context.MODE_PRIVATE)
                    .edit().putBoolean(K_PERSIST, on).apply();
        } catch (Throwable ignored) {}
    }

    private static File dir(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), "netcap");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String dayName() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    /** 抓包线程里调：只入队，不做任何 IO */
    public static void append(final Context c, final NetCapture.Rec r) {
        if (r == null) return;
        try {
            if (!persistOn(c)) return;
            String line = toLine(r);
            if (line == null || line.isEmpty()) return;
            if (!Q.offer(line)) {
                // 队列满了就是磁盘跟不上，丢新的，别阻塞抓包
                return;
            }
            io().execute(() -> drain(c));
        } catch (Throwable ignored) {}
    }

    private static String toLine(NetCapture.Rec r) {
        try {
            JSONObject o = new JSONObject();
            o.put("ts", r.ts);
            o.put("src", r.src);
            o.put("kind", r.kind);
            o.put("m", r.method);
            o.put("u", r.url);
            o.put("h", r.host);
            o.put("st", r.status);
            o.put("ms", r.ms);
            o.put("rs", r.reqSize);
            o.put("zs", r.resSize);
            o.put("err", r.err);
            o.put("sni", r.sni);
            o.put("note", r.note);
            o.put("uid", r.uid);
            o.put("pkg", r.pkg);
            o.put("lb", r.appLabel);
            o.put("se", r.session);
            if (r.reqHeaders != null && !r.reqHeaders.isEmpty()) {
                JSONObject h = new JSONObject();
                for (java.util.Map.Entry<String, String> e : r.reqHeaders.entrySet())
                    h.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
                o.put("rh", h);
            }
            if (r.resHeaders != null && !r.resHeaders.isEmpty()) {
                JSONObject h = new JSONObject();
                for (java.util.Map.Entry<String, String> e : r.resHeaders.entrySet())
                    h.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
                o.put("sh", h);
            }
            if (r.reqBody != null && !r.reqBody.isEmpty()) o.put("rq", r.reqBody);
            if (r.resBody != null && !r.resBody.isEmpty()) o.put("sb", r.resBody);
            String s = o.toString();
            return s.length() > MAX_LINE ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 后台线程：攒一批再写，减少 fsync 次数 */
    private static void drain(Context c) {
        List<String> batch = new ArrayList<>();
        Q.drainTo(batch, 40);
        if (batch.isEmpty()) return;
        try {
            File d = dir(c);
            File f = new File(d, dayName() + ".jsonl");
            if (curFile == null || !f.getAbsolutePath().equals(curFile.getAbsolutePath())) {
                curFile = f;
                curWrote = f.exists() ? f.length() : 0;
            }
            if (curWrote > MAX_FILE) return;   // 这一天写满了，不再写
            FileOutputStream out = new FileOutputStream(f, true);
            try {
                for (String line : batch) {
                    byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
                    out.write(b);
                    curWrote += b.length;
                    if (curWrote > MAX_FILE) break;
                }
                out.flush();
            } finally {
                try { out.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        }
        prune(c);
    }

    /** 只留最近 3 天 */
    private static void prune(Context c) {
        try {
            File d = dir(c);
            String[] names = d.list();
            if (names == null || names.length <= KEEP_DAYS) return;
            Calendar cal = Calendar.getInstance();
            cal.add(Calendar.DAY_OF_YEAR, -(KEEP_DAYS - 1));
            String oldest = new SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.getTime());
            for (String n : names) {
                if (!n.endsWith(".jsonl")) continue;
                String day = n.substring(0, n.length() - 6);
                if (day.compareTo(oldest) < 0) {
                    new File(d, n).delete();
                }
            }
        } catch (Throwable ignored) {}
    }

    /** 启动时把最近几天的记录捞回来（新的在后面，与运行时顺序一致） */
    public static List<NetCapture.Rec> load(Context c) {
        List<NetCapture.Rec> out = new ArrayList<>();
        try {
            if (!persistOn(c)) return out;
            File d = dir(c);
            String[] names = d.list();
            if (names == null) return out;
            java.util.Arrays.sort(names);
            // 从最新的文件往前读，凑够 LOAD_MAX 条就停
            for (int i = names.length - 1; i >= 0 && out.size() < LOAD_MAX; i--) {
                if (!names[i].endsWith(".jsonl")) continue;
                File f = new File(d, names[i]);
                List<NetCapture.Rec> day = readFile(f, LOAD_MAX - out.size());
                out.addAll(0, day);   // 更早的一天插到前面
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static List<NetCapture.Rec> readFile(File f, int max) {
        List<String> lines = new ArrayList<>();
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            try {
                long len = raf.length();
                // 只从尾部读，避免大文件整读
                long start = Math.max(0, len - 1024L * 1024);
                raf.seek(start);
                byte[] buf = new byte[(int) (len - start)];
                raf.readFully(buf);
                String text = new String(buf, StandardCharsets.UTF_8);
                String[] arr = text.split("\n");
                for (String s : arr) {
                    if (s == null || s.trim().isEmpty()) continue;
                    lines.add(s);
                }
            } finally {
                try { raf.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            return new ArrayList<>();
        }
        List<NetCapture.Rec> out = new ArrayList<>();
        int from = Math.max(0, lines.size() - max);
        for (int i = from; i < lines.size(); i++) {
            NetCapture.Rec r = fromLine(lines.get(i));
            if (r != null) out.add(r);
        }
        return out;
    }

    private static NetCapture.Rec fromLine(String line) {
        try {
            JSONObject o = new JSONObject(line);
            NetCapture.Rec r = new NetCapture.Rec();
            r.ts = o.optLong("ts");
            r.src = o.optString("src", NetCapture.SRC_VPN);
            r.kind = o.optString("kind", "");
            r.method = o.optString("m", "");
            r.url = o.optString("u", "");
            r.host = o.optString("h", "");
            r.status = o.optInt("st", 0);
            r.ms = o.optLong("ms");
            r.reqSize = o.optLong("rs", -1);
            r.resSize = o.optLong("zs", -1);
            r.err = o.optString("err", "");
            r.sni = o.optString("sni", "");
            r.note = o.optString("note", "");
            r.uid = o.optInt("uid", -1);
            r.pkg = o.optString("pkg", "");
            r.appLabel = o.optString("lb", "");
            r.session = o.optLong("se", 0);
            JSONObject rh = o.optJSONObject("rh");
            if (rh != null) {
                java.util.Iterator<String> it = rh.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    r.reqHeaders.put(k, rh.optString(k, ""));
                }
            }
            JSONObject sh = o.optJSONObject("sh");
            if (sh != null) {
                java.util.Iterator<String> it = sh.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    r.resHeaders.put(k, sh.optString(k, ""));
                }
            }
            r.reqBody = o.optString("rq", "");
            r.resBody = o.optString("sb", "");
            return r;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 清空：内存清掉时调用，把盘上的一起删 */
    public static void clearAll(Context c) {
        try {
            Q.clear();
            File d = dir(c);
            String[] names = d.list();
            if (names != null) {
                for (String n : names) {
                    if (n.endsWith(".jsonl")) new File(d, n).delete();
                }
            }
            curWrote = 0;
            curFile = null;
        } catch (Throwable ignored) {}
    }

    /** 盘上有多少条（给界面显示） */
    public static int countOnDisk(Context c) {
        try {
            File d = dir(c);
            File f = new File(d, dayName() + ".jsonl");
            if (!f.exists()) return 0;
            int lines = 0;
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = raf.read(buf)) > 0) {
                    for (int i = 0; i < n; i++) if (buf[i] == '\n') lines++;
                }
            } finally {
                try { raf.close(); } catch (Throwable ignored) {}
            }
            return lines;
        } catch (Throwable t) {
            return 0;
        }
    }
}
