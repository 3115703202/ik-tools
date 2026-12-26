package com.roomarchive.server;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 图标隐身的历史记录。
 *
 * 两条线：
 * 1) 本机历史：每次隐藏 / 恢复 / 打开 / 失败都记一条，存在 SharedPreferences 里，
 *    页面上的「隐藏记录」卡片读的就是它，最多留 200 条。
 * 2) 跨重装备份：同一份清单再写一份到公共目录 Download/IK工具箱/图标隐身备份.json。
 *    卸载应用会清掉私有目录，但公共目录不会，重装后能靠这份文件把名字和模式找回来。
 *    就算用户把备份删了，页面还会拿系统实况（pm / dumpsys 的 hidden=true）对账，
 *    因为 pm hide 的状态记在目标应用自己身上，卸载 IK 并不会把它解开。
 */
public class IconHideHistory {

    private static final String PREF = "ik_icon_hide";
    private static final String KEY = "history";
    private static final int MAX = 200;
    private static final String BACKUP_NAME = "图标隐身备份.json";

    public static final String ACT_HIDE = "hide";
    public static final String ACT_RESTORE = "restore";
    public static final String ACT_OPEN = "open";
    public static final String ACT_CLEAR = "clear";
    public static final String ACT_BLOCKED = "blocked";
    public static final String ACT_FIND = "find";

    public static class Item {
        public String pkg = "";
        public String label = "";
        public String action = ACT_HIDE;
        public String mode = "";
        public boolean ok = true;
        public String extra = "";
        public long time = System.currentTimeMillis();

        public String actionWord() {
            switch (action) {
                case ACT_RESTORE: return I18n.t("已恢复");
                case ACT_OPEN: return I18n.t("从 IK 打开");
                case ACT_CLEAR: return I18n.t("清除记录");
                case ACT_BLOCKED: return I18n.t("恢复被拒");
                case ACT_FIND: return I18n.t("重装找回");
                case "fav_add": return I18n.t("加入常用");
                case "fav_del": return I18n.t("移出常用");
                default: return ok ? I18n.t("已隐藏") : I18n.t("隐藏失败");
            }
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, 0);
    }

    public static List<Item> list(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            String raw = prefs(c).getString(KEY, "");
            if (raw == null || raw.length() == 0) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.pkg = o.optString("pkg", "");
                it.label = o.optString("label", "");
                it.action = o.optString("action", ACT_HIDE);
                it.mode = o.optString("mode", "");
                it.ok = o.optBoolean("ok", true);
                it.extra = o.optString("extra", "");
                it.time = o.optLong("time", 0L);
                if (it.pkg.length() > 0) out.add(it);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 记一条；同一个包同一个动作在 20 秒内只留最新一条，免得连点刷屏。 */
    public static void record(Context c, String pkg, String label, String action,
                              String mode, boolean ok, String extra) {
        if (pkg == null || pkg.length() == 0) return;
        try {
            List<Item> items = list(c);
            long now = System.currentTimeMillis();
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                if (it.pkg.equals(pkg) && it.action.equals(action) && now - it.time < 20000L) {
                    items.remove(i);
                    break;
                }
            }
            Item it = new Item();
            it.pkg = pkg;
            it.label = label == null ? "" : label;
            it.action = action;
            it.mode = mode == null ? "" : mode;
            it.ok = ok;
            it.extra = extra == null ? "" : extra;
            it.time = now;
            items.add(0, it);
            if (items.size() > MAX) items = new ArrayList<>(items.subList(0, MAX));
            JSONArray arr = new JSONArray();
            for (Item e : items) {
                JSONObject o = new JSONObject();
                o.put("pkg", e.pkg);
                o.put("label", e.label);
                o.put("action", e.action);
                o.put("mode", e.mode);
                o.put("ok", e.ok);
                o.put("extra", e.extra);
                o.put("time", e.time);
                arr.put(o);
            }
            prefs(c).edit().putString(KEY, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static void clear(Context c) {
        try {
            prefs(c).edit().remove(KEY).apply();
        } catch (Throwable ignored) {}
    }

    /** 这个包最近一次隐藏时用的模式（重装后靠它判断该用 pm unhide 还是 enable）。 */
    public static Map<String, Item> lastHideByPkg(Context c) {
        Map<String, Item> map = new LinkedHashMap<>();
        for (Item it : list(c)) {
            if (!ACT_HIDE.equals(it.action) || !it.ok) continue;
            if (!map.containsKey(it.pkg)) map.put(it.pkg, it);
        }
        return map;
    }

    public static String modeWord(String mode) {
        if ("pkg_hidden".equals(mode)) return I18n.t("整包隐藏");
        if ("pkg_disabled".equals(mode)) return I18n.t("整包停用");
        if ("comp".equals(mode)) return I18n.t("桌面入口停用");
        return "";
    }

    /** 11:20 / 昨天 21:05 / 12-22 09:31 */
    public static String ago(long time) {
        if (time <= 0) return "";
        long d = System.currentTimeMillis() - time;
        if (d < 0) d = 0;
        if (d < 60_000L) return I18n.t("刚刚");
        if (d < 3_600_000L) return (d / 60_000L) + I18n.t(" 分钟前");
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        SimpleDateFormat md = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        long startOfToday = System.currentTimeMillis()
                - (System.currentTimeMillis() + 8 * 3600_000L) % 86_400_000L - 8 * 3600_000L;
        if (time >= startOfToday) return I18n.t("今天 ") + hm.format(new Date(time));
        if (time >= startOfToday - 86_400_000L) return I18n.t("昨天 ") + hm.format(new Date(time));
        return md.format(new Date(time));
    }

    // ===================== 公共目录备份（跨重装） =====================

    public static File backupFile(Context c) {
        File dir = FileStore.publicDir(c);
        if (dir == null) return null;
        return new File(dir, BACKUP_NAME);
    }

    /** 把当前隐藏清单写进公共目录；公共目录不可写就安静跳过（还有系统实况对账兜底）。 */
    public static void writeBackup(Context c, Set<String> hidden, Set<String> pkgHidden,
                                   Set<String> pkgDisabled, Map<String, String> labels) {
        try {
            File f = backupFile(c);
            if (f == null) return;
            File dir = f.getParentFile();
            if (!FileStore.writable(dir)) return;
            JSONObject root = new JSONObject();
            root.put("savedAt", System.currentTimeMillis());
            JSONArray hs = new JSONArray();
            for (String p : hidden) {
                JSONObject o = new JSONObject();
                o.put("pkg", p);
                o.put("label", labels != null && labels.containsKey(p) ? labels.get(p) : "");
                o.put("mode", pkgHidden.contains(p) ? "pkg_hidden"
                        : (pkgDisabled.contains(p) ? "pkg_disabled" : "comp"));
                hs.put(o);
            }
            root.put("hidden", hs);
            File tmp = new File(dir, BACKUP_NAME + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            fos.write(root.toString().getBytes("UTF-8"));
            fos.close();
            if (!tmp.renameTo(f)) {
                tmp.delete();
                FileOutputStream f2 = new FileOutputStream(f);
                f2.write(root.toString().getBytes("UTF-8"));
                f2.close();
            }
        } catch (Throwable ignored) {}
    }

    /** 读备份；文件不存在或坏了就返回空表。 */
    public static List<Item> readBackup(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            File f = backupFile(c);
            if (f == null || !f.exists() || f.length() == 0) return out;
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            JSONArray hs = root.optJSONArray("hidden");
            if (hs == null) return out;
            long saved = root.optLong("savedAt", 0L);
            for (int i = 0; i < hs.length(); i++) {
                JSONObject o = hs.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.pkg = o.optString("pkg", "");
                it.label = o.optString("label", "");
                it.mode = o.optString("mode", "pkg_hidden");
                it.action = ACT_HIDE;
                it.time = saved;
                if (it.pkg.length() > 0) out.add(it);
            }
        } catch (Throwable ignored) {}
        return out;
    }
}
