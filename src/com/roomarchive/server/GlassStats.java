package com.roomarchive.server;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.List;

/**
 * 玻璃面要显示的本地真实数字。抽出来一份，全应用玻璃面共用，避免每个页面各算一遍、
 * 也算出不一样的值（首页说 12 个插件、插件页说 13 个这种）。
 */
public final class GlassStats {

    /** 给 JS 桥的 JSON：apps / mb / plugins / rules / cache / ver */
    public static String json(Context c) {
        JSONObject o = new JSONObject();
        try {
            List<SandboxStore.App> apps = SandboxStore.list(c);
            long bytes = 0;
            for (SandboxStore.App a : apps) {
                bytes += SandboxStore.dataSize(c, a.pkg);
            }
            o.put("apps", apps.size());
            o.put("mb", Math.round(bytes / 1048576.0 * 10) / 10.0);
            o.put("plugins", pluginCount(c));
            o.put("rules", blockRules(c));
            o.put("cache", Math.round(dirSize(c.getCacheDir()) / 1048576.0 * 10) / 10.0);
            o.put("ver", versionName(c));
        } catch (Throwable t) {
            try {
                o.put("apps", 0);
                o.put("mb", 0);
                o.put("plugins", 0);
                o.put("rules", 0);
                o.put("cache", 0);
                o.put("ver", "?");
            } catch (Throwable ignored) {}
        }
        return o.toString();
    }

    /** 广告拦截规则条数：hosts + paths 两段之和 */
    static int blockRules(Context c) {
        try (InputStream in = c.getAssets().open("adblock_rules.json")) {
            byte[] buf = new byte[in.available()];
            int n = in.read(buf);
            JSONObject o = new JSONObject(new String(buf, 0, Math.max(0, n), "UTF-8"));
            int hosts = o.optJSONArray("hosts") == null ? 0 : o.optJSONArray("hosts").length();
            int paths = o.optJSONArray("paths") == null ? 0 : o.optJSONArray("paths").length();
            return hosts + paths;
        } catch (Throwable t) {
            return 0;
        }
    }

    static long dirSize(java.io.File dir) {
        if (dir == null || !dir.exists()) return 0;
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return dir.length();
        long sum = 0;
        for (java.io.File f : kids) sum += f.isDirectory() ? dirSize(f) : f.length();
        return sum;
    }

    static String versionName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    static int pluginCount(Context c) {
        try (InputStream in = c.getAssets().open("plugins.json")) {
            byte[] buf = new byte[in.available()];
            int n = in.read(buf);
            String txt = new String(buf, 0, Math.max(0, n), "UTF-8").trim();
            if (txt.startsWith("[")) return new JSONArray(txt).length();
            JSONObject o = new JSONObject(txt);
            JSONArray arr = o.optJSONArray("plugins");
            return arr == null ? 0 : arr.length();
        } catch (Throwable t) {
            return 0;
        }
    }

    private GlassStats() {}
}
