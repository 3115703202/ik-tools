package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 5.6.57：本地使用台账。
 *
 * 只记三件事：每个工具开过几次、最后一次是什么时候、本月开过几次。
 * 存在自己的 SP（ik_usage）里，和「匿名统计」开关无关 —— 那个开关管的是上报，
 * 不是本地记录；就算把上报关掉，首页的「常用」也照样按你的真实习惯排。
 *
 * 不收集内容，只认工具 id。
 */
public final class Usage {

    private static final String PREF = "ik_usage";
    private static final int RECENT_MAX = 12;

    private Usage() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 记一次打开。计数、时间、本月计数、本周按天计数、最近列表一次写完。 */
    public static void open(Context c, String id) {
        if (c == null || id == null || id.isEmpty()) return;
        try {
            SharedPreferences p = sp(c);
            long now = System.currentTimeMillis();
            String mk = monthKey();
            String mkey = "m:" + mk + ":" + id;
            String dk = "d:" + dayKey() + ":" + id;
            List<String> rec = rawRecent(p);
            rec.remove(id);
            rec.add(0, id);
            while (rec.size() > RECENT_MAX) rec.remove(rec.size() - 1);
            JSONArray arr = new JSONArray();
            for (String s : rec) arr.put(s);
            SharedPreferences.Editor ed = p.edit()
                    .putLong("c:" + id, p.getLong("c:" + id, 0) + 1)
                    .putLong("t:" + id, now)
                    .putInt(mkey, p.getInt(mkey, 0) + 1)
                    .putInt(dk, p.getInt(dk, 0) + 1)
                    .putString("recent", arr.toString());
            // 5.6.63：按天记录会一直长，每天第一次打开时顺手把 30 天前的清掉
            if (!dayKey().equals(p.getString("purgeDay", ""))) {
                ed.putString("purgeDay", dayKey());
                for (String k : oldDayKeys(p, 30)) ed.remove(k);
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    public static long count(Context c, String id) {
        try {
            return sp(c).getLong("c:" + id, 0);
        } catch (Throwable e) {
            return 0;
        }
    }

    public static long lastTs(Context c, String id) {
        try {
            return sp(c).getLong("t:" + id, 0);
        } catch (Throwable e) {
            return 0;
        }
    }

    public static int monthCount(Context c, String id) {
        try {
            return sp(c).getInt("m:" + monthKey() + ":" + id, 0);
        } catch (Throwable e) {
            return 0;
        }
    }

    // ------------------------------------------------------------ 5.6.63 周视图

    /** 最近 7 天（含今天）这个工具开了几次。 */
    public static int weekCount(Context c, String id) {
        int n = 0;
        try {
            SharedPreferences p = sp(c);
            for (String d : lastDays(7)) n += p.getInt("d:" + d + ":" + id, 0);
        } catch (Throwable ignored) {
        }
        return n;
    }

    /** 最近 7 天一共开了几次（所有工具合计）。 */
    public static int weekTotal(Context c) {
        int n = 0;
        try {
            SharedPreferences p = sp(c);
            for (String d : lastDays(7)) {
                String prefix = "d:" + d + ":";
                for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
                    if (!e.getKey().startsWith(prefix)) continue;
                    Object v = e.getValue();
                    if (v instanceof Integer) n += (Integer) v;
                }
            }
        } catch (Throwable ignored) {
        }
        return n;
    }

    /** 最近 7 天用过多少个不同工具。 */
    public static int distinctWeek(Context c) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        try {
            SharedPreferences p = sp(c);
            for (String d : lastDays(7)) {
                String prefix = "d:" + d + ":";
                for (String k : p.getAll().keySet()) {
                    if (k.startsWith(prefix)) ids.add(k.substring(prefix.length()));
                }
            }
        } catch (Throwable ignored) {
        }
        return ids.size();
    }

    /** 最近 7 天打开次数榜，最多 n 个。 */
    public static List<String> topWeek(Context c, int n) {
        java.util.Map<String, Integer> acc = new java.util.HashMap<>();
        try {
            SharedPreferences p = sp(c);
            for (String d : lastDays(7)) {
                String prefix = "d:" + d + ":";
                for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
                    if (!e.getKey().startsWith(prefix)) continue;
                    Object v = e.getValue();
                    if (!(v instanceof Integer)) continue;
                    int cnt = (Integer) v;
                    if (cnt <= 0) continue;
                    String id = e.getKey().substring(prefix.length());
                    Integer old = acc.get(id);
                    acc.put(id, (old == null ? 0 : old) + cnt);
                }
            }
        } catch (Throwable ignored) {
        }
        List<String[]> rows = new ArrayList<>();
        for (Map.Entry<String, Integer> e : acc.entrySet()) {
            rows.add(new String[]{e.getKey(), String.valueOf(e.getValue())});
        }
        return rank(rows, n);
    }

    /** 最近 days 天的日期键，今天在前。 */
    private static List<String> lastDays(int days) {
        List<String> out = new ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.US);
        long now = System.currentTimeMillis();
        for (int i = 0; i < days; i++) {
            out.add(f.format(new Date(now - i * 86400000L)));
        }
        return out;
    }

    /** 早于 keepDays 天的按天键，用于清理。 */
    private static List<String> oldDayKeys(SharedPreferences p, int keepDays) {
        List<String> out = new ArrayList<>();
        try {
            java.util.Set<String> alive = new java.util.HashSet<>(lastDays(keepDays));
            for (String k : p.getAll().keySet()) {
                if (!k.startsWith("d:")) continue;
                int i = k.indexOf(':', 2);
                if (i < 0) continue;
                String day = k.substring(2, i);
                if (!alive.contains(day)) out.add(k);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static String dayKey() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    /** 最近打开过的 id，最新在前。 */
    public static List<String> recent(Context c) {
        try {
            return rawRecent(sp(c));
        } catch (Throwable e) {
            return new ArrayList<>();
        }
    }

    /** 本月打开次数榜，最多 n 个。 */
    public static List<String> topMonth(Context c, int n) {
        String prefix = "m:" + monthKey() + ":";
        List<String[]> rows = new ArrayList<>();
        try {
            for (Map.Entry<String, ?> e : sp(c).getAll().entrySet()) {
                String k = e.getKey();
                if (!k.startsWith(prefix)) continue;
                Object v = e.getValue();
                if (!(v instanceof Integer)) continue;
                int cnt = (Integer) v;
                if (cnt <= 0) continue;
                rows.add(new String[]{k.substring(prefix.length()), String.valueOf(cnt)});
            }
        } catch (Throwable ignored) {
        }
        return rank(rows, n);
    }

    /** 累计打开次数榜，最多 n 个。 */
    public static List<String> topAll(Context c, int n) {
        List<String[]> rows = new ArrayList<>();
        try {
            for (Map.Entry<String, ?> e : sp(c).getAll().entrySet()) {
                String k = e.getKey();
                if (!k.startsWith("c:")) continue;
                Object v = e.getValue();
                if (!(v instanceof Long)) continue;
                long cnt = (Long) v;
                if (cnt <= 0) continue;
                rows.add(new String[]{k.substring(2), String.valueOf(cnt)});
            }
        } catch (Throwable ignored) {
        }
        return rank(rows, n);
    }

    private static List<String> rank(List<String[]> rows, int n) {
        Collections.sort(rows, new Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return Long.compare(Long.parseLong(b[1]), Long.parseLong(a[1]));
            }
        });
        List<String> out = new ArrayList<>();
        for (String[] r : rows) {
            if (out.size() >= n) break;
            out.add(r[0]);
        }
        return out;
    }

    /** 用过多少个不同工具。 */
    public static int distinct(Context c) {
        int n = 0;
        try {
            for (String k : sp(c).getAll().keySet()) if (k.startsWith("c:")) n++;
        } catch (Throwable ignored) {
        }
        return n;
    }

    public static long total(Context c) {
        long s = 0;
        try {
            for (Map.Entry<String, ?> e : sp(c).getAll().entrySet()) {
                if (!e.getKey().startsWith("c:")) continue;
                Object v = e.getValue();
                if (v instanceof Long) s += (Long) v;
            }
        } catch (Throwable ignored) {
        }
        return s;
    }

    /** 忘掉单个工具。 */
    public static void forget(Context c, String id) {
        if (c == null || id == null) return;
        try {
            SharedPreferences p = sp(c);
            List<String> rec = rawRecent(p);
            boolean changed = rec.remove(id);
            SharedPreferences.Editor ed = p.edit().remove("c:" + id).remove("t:" + id);
            // 5.6.63：本月/本周的计数也一起忘掉，否则台账里还会剩一条零散记录
            for (String k : p.getAll().keySet()) {
                if ((k.startsWith("m:") || k.startsWith("d:")) && k.endsWith(":" + id)) ed.remove(k);
            }
            if (changed) {
                JSONArray arr = new JSONArray();
                for (String s : rec) arr.put(s);
                ed.putString("recent", arr.toString());
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    public static void clear(Context c) {
        try {
            sp(c).edit().clear().apply();
        } catch (Throwable ignored) {
        }
    }

    /** 搜索历史：记下用户真的搜过的词，最多 8 个 */
    public static void noteSearch(Context c, String q) {
        if (c == null || q == null) return;
        String k = q.trim();
        if (k.isEmpty() || k.length() > 32) return;
        try {
            SharedPreferences p = sp(c);
            List<String> list = searches(c);
            list.remove(k);
            list.add(0, k);
            while (list.size() > 8) list.remove(list.size() - 1);
            JSONArray arr = new JSONArray();
            for (String s : list) arr.put(s);
            p.edit().putString("searches", arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static List<String> searches(Context c) {
        List<String> out = new ArrayList<>();
        try {
            String s = sp(c).getString("searches", "");
            if (s == null || s.isEmpty()) return out;
            JSONArray arr = new JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "");
                if (!v.isEmpty() && !out.contains(v)) out.add(v);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 5.6.60：长按胶囊单独删一个词 */
    public static void removeSearch(Context c, String q) {
        if (c == null || q == null) return;
        try {
            SharedPreferences p = sp(c);
            List<String> list = searches(c);
            list.remove(q);
            JSONArray arr = new JSONArray();
            for (String s : list) arr.put(s);
            p.edit().putString("searches", arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void clearSearches(Context c) {
        try {
            sp(c).edit().remove("searches").apply();
        } catch (Throwable ignored) {
        }
    }

    public static String monthKey() {
        return new SimpleDateFormat("yyyyMM", Locale.US).format(new Date());
    }

    private static List<String> rawRecent(SharedPreferences p) {
        List<String> out = new ArrayList<>();
        try {
            String s = p.getString("recent", "");
            if (s == null || s.isEmpty()) return out;
            JSONArray arr = new JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.optString(i, "");
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }
}
