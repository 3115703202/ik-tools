package com.roomarchive.server;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 手机控手机 · 被控端设备簿：保存多台机器，一键切换或批量下发。 */
public final class RemoteDevices {

    private static final String PREF = "ik_remote_devices";
    private static final String KEY = "list";

    public static final class Dev {
        public String name = "";
        public String host = "";
        public int port = 5555;

        public Dev() {}

        public Dev(String name, String host, int port) {
            this.name = name == null ? "" : name;
            this.host = host == null ? "" : host;
            this.port = port;
        }

        public String label() {
            String n = name == null || name.isEmpty() ? host : name;
            return n + " · " + host + ":" + port;
        }
    }

    private RemoteDevices() {}

    public static List<Dev> load(Context c) {
        List<Dev> out = new ArrayList<>();
        if (c == null) return out;
        try {
            String s = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]");
            JSONArray a = new JSONArray(s == null ? "[]" : s);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Dev d = new Dev(o.optString("name"), o.optString("host"), o.optInt("port", 5555));
                if (!d.host.isEmpty()) out.add(d);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static void save(Context c, List<Dev> list) {
        if (c == null) return;
        JSONArray a = new JSONArray();
        try {
            for (Dev d : list) {
                JSONObject o = new JSONObject();
                o.put("name", d.name == null ? "" : d.name);
                o.put("host", d.host == null ? "" : d.host);
                o.put("port", d.port);
                a.put(o);
            }
        } catch (Throwable ignored) {}
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** 同 host:port 视为同一台，只更新名字 */
    public static void upsert(Context c, String name, String host, int port) {
        if (host == null || host.trim().isEmpty()) return;
        List<Dev> list = load(c);
        for (Dev d : list) {
            if (d.host.equals(host) && d.port == port) {
                if (name != null && !name.isEmpty()) d.name = name;
                save(c, list);
                return;
            }
        }
        list.add(new Dev(name, host, port));
        save(c, list);
    }

    public static void remove(Context c, Dev d) {
        List<Dev> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).host.equals(d.host) && list.get(i).port == d.port) list.remove(i);
        }
        save(c, list);
    }
}
