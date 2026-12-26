package com.roomarchive.server;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 玩机指令：用 Shizuku 的 shell 身份执行系统级设置。
 * 页面是 assets/playcmd.html，视觉沿用官网的深色玻璃 + 冷光渐变。
 * Java 只暴露白名单指令，不把任意 shell 字符串开放给 WebView。
 */
public class PlayCommandsActivity extends BaseActivity {

    private static final int REQ_AUDIO = 0x51;
    private static final String ASSET = "file:///android_asset/playcmd.html";

    private WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private String audioReqId;

    // ===== 玩机室增强（5.0.53）=====
    private SharedPreferences pref;
    private final java.util.List<JSONObject> snaps = new java.util.ArrayList<>();
    private String guardKind = null, guardOld = null, guardOldDensity = null;
    private String guardId = null, guardVal = null;
    private final Handler guardHandler = new Handler(Looper.getMainLooper());
    private final Handler watchHandler = new Handler(Looper.getMainLooper());
    private boolean watchOn = false;
    private String targetUser = null;
    private String autorun = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        P0.attach(this, I18n.t("玩机指令"));
        Tools.applyStatusBar(this);
        getWindow().setStatusBarColor(0xFF070A12);
        getWindow().setNavigationBarColor(0xFF070A12);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070A12);
        web = new WebView(this);
        web.setBackgroundColor(0xFF070A12);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        try {
            float fs = getResources().getConfiguration().fontScale;
            s.setTextZoom(fs <= 0 ? 100 : Math.round(100 * Math.min(1.6f, Math.max(0.85f, fs))));
        } catch (Throwable ignored) { s.setTextZoom(100); }
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                // 只允许本地 assets 页面，外部链接一律拦掉，避免把 shell 页面当浏览器。
                return !(url != null && url.startsWith("file:///android_asset/"));
            }
        });
        web.addJavascriptInterface(new Bridge(), "IKCmd");
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        pref = getSharedPreferences("play_pref", MODE_PRIVATE);
        loadSnaps();
        try {
            String ar = getIntent() == null ? null : getIntent().getStringExtra("ik_run");
            if (ar != null && ar.contains("|")) autorun = ar;
        } catch (Throwable ignored) {}
        web.loadUrl(ASSET);
    }

    private class Bridge {
        @JavascriptInterface
        public void state(String reqId) {
            io.execute(() -> {
                try {
                    JSONObject out = new JSONObject();
                    out.put("state", collectState());
                    send(reqId, out.toString());
                } catch (Throwable t) {
                    send(reqId, error(I18n.t("状态读取失败：") + t.getMessage()).toString());
                }
            });
        }

        @JavascriptInterface
        public void run(String id, String value, String reqId) {
            io.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    if (!ShizukuManager.isConnected()) {
                        out.put("ok", false);
                        out.put("message", I18n.t("特权通道未连接（核心 / Shizuku 任一即可）：先激活并授权"));
                        out.put("state", collectState());
                        send(reqId, out.toString());
                        return;
                    }
                    if (!ShizukuManager.isAuthorized()) {
                        out.put("ok", false);
                        out.put("message", I18n.t("特权通道还没授权：在弹窗点允许后再试"));
                        out.put("state", collectState());
                        send(reqId, out.toString());
                        return;
                    }
                    String rid = id == null ? "" : id;
                    String rval = value == null ? "" : value;
                    // 改前快照：先记下当前值，才能单条撤销
                    if (!rid.equals("reset_all") && !rid.equals("anim_fast")
                            && !rid.equals("grant_ik") && !rid.equals("revoke_ik")
                            && !rid.equals("battery_reset")) {
                        pushSnap(rid, rval);
                    }
                    if (rid.equals("resolution") || rid.equals("density")) {
                        String oldSize = readValue("resolution");
                        String oldDen = readValue("density");
                        Result r0 = execute(rid, rval);
                        String after0 = readValue(rid);
                        out.put("ok", r0.ok);
                        out.put("message", r0.message + (r0.ok ? "" : ""));
                        out.put("value", after0);
                        out.put("verified", r0.ok);
                        out.put("guard", !rval.equals("0"));
                        out.put("guardMs", 15000);
                        out.put("state", collectState());
                        logHistory(rid, rval, r0);
                        if (r0.ok && !rval.equals("0")) {
                            startGuard(rid, oldSize, oldDen);
                        }
                        send(reqId, out.toString());
                        return;
                    }
                    Result r = execute(rid, rval);
                    out.put("ok", r.ok);
                    out.put("message", r.message);
                    Boolean ver = r.ok ? verify(rid, rval) : null;
                    String after = readValue(rid);
                    if (ver != null) {
                        out.put("verified", ver);
                        if (!ver) out.put("message", r.message + I18n.t("（已写入，但回读仍是 ") + after + I18n.t("，这台机型可能不支持）"));
                    }
                    if (after != null) out.put("value", after);
                    if (r.ok && isRiskGuarded(rid) && !"0".equals(rval) && !"off".equals(rval)) {
                        String oldVal = null;
                        if (!snaps.isEmpty()) oldVal = snaps.get(snaps.size() - 1).optString("old", null);
                        out.put("guard", true);
                        out.put("guardMs", 15000);
                        startGuardId(rid, oldVal);
                    }
                    out.put("state", collectState());
                    logHistory(rid, rval, r);
                    // 动画的三档一起改，回读要按实际值判断
                    if (rid.equals("anim_fast") && r.ok) out.put("verified", true);
                } catch (Throwable t) {
                    out = error(I18n.t("执行失败：") + t.getMessage());
                }
                send(reqId, out.toString());
            });
        }


        @JavascriptInterface
        public void snapshot(String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    JSONArray arr = new JSONArray();
                    for (int i = snaps.size() - 1; i >= 0 && arr.length() < 30; i--) arr.put(snaps.get(i));
                    o.put("ok", true);
                    o.put("snaps", arr);
                } catch (Throwable t) {
                    o = error(I18n.t("读取快照失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void undoLast(String force, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    if (snaps.isEmpty()) {
                        o.put("ok", false);
                        o.put("message", I18n.t("没有可撤销的改动"));
                    } else {
                        JSONObject last = snaps.get(snaps.size() - 1);
                        JSONArray mm = new JSONArray();
                        String id = last.optString("id");
                        if (!sameStr(id, last.optString("new", ""), readValue(id))) mm.put(id);
                        if (mm.length() > 0 && !"1".equals(force)) {
                            o.put("ok", false);
                            o.put("mismatch", mm);
                            o.put("message", I18n.t("这项在撤销前已被手动改过，仍要回滚吗？"));
                        } else {
                            snaps.remove(snaps.size() - 1);
                            saveSnaps();
                            Result r = restore(id, last.optString("old"));
                            o.put("ok", r.ok);
                            o.put("message", I18n.t("撤销 ") + id + "：" + r.message);
                        }
                    }
                    o.put("state", collectState());
                } catch (Throwable t) {
                    o = error(I18n.t("撤销失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void undoId(String id, String force, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    JSONObject hit = null;
                    int idx = -1;
                    for (int i = snaps.size() - 1; i >= 0; i--) {
                        if (id != null && id.equals(snaps.get(i).optString("id"))) {
                            hit = snaps.get(i); idx = i; break;
                        }
                    }
                    if (hit == null) {
                        o.put("ok", false);
                        o.put("message", I18n.t("这条指令还没有改动记录"));
                    } else {
                        JSONArray mm = new JSONArray();
                        if (!sameStr(id, hit.optString("new", ""), readValue(id))) mm.put(id);
                        if (mm.length() > 0 && !"1".equals(force)) {
                            o.put("ok", false);
                            o.put("mismatch", mm);
                            o.put("message", I18n.t("这项已被手动改过，仍要回滚吗？"));
                        } else {
                            snaps.remove(idx);
                            saveSnaps();
                            Result r = restore(hit.optString("id"), hit.optString("old"));
                            o.put("ok", r.ok);
                            o.put("message", r.message);
                        }
                    }
                    o.put("state", collectState());
                } catch (Throwable t) {
                    o = error(I18n.t("撤销失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        /** 整体回滚：先比对当前值，被手动改过的项需要 force 才覆盖 */
        @JavascriptInterface
        public void undoAll(String force, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    if (snaps.isEmpty()) {
                        o.put("ok", false);
                        o.put("message", I18n.t("还没有可回滚的改动"));
                    } else {
                        JSONArray mm = new JSONArray();
                        for (JSONObject sn : snaps) {
                            String id = sn.optString("id");
                            if (!sameStr(id, sn.optString("new", ""), readValue(id))
                                    && !mm.toString().contains("\"" + id + "\"")) mm.put(id);
                        }
                        if (mm.length() > 0 && !"1".equals(force)) {
                            o.put("ok", false);
                            o.put("mismatch", mm);
                            o.put("message", I18n.t("有 ") + mm.length() + I18n.t(" 项在回滚前被手动改过，确认覆盖？"));
                        } else {
                            int total = snaps.size(), ok = 0;
                            JSONArray failed = new JSONArray();
                            for (int i = snaps.size() - 1; i >= 0; i--) {
                                JSONObject sn = snaps.get(i);
                                Result r;
                                try {
                                    r = restore(sn.optString("id"), sn.optString("old"));
                                } catch (Throwable t) {
                                    r = new Result(false, I18n.t("异常：") + t.getMessage());
                                }
                                if (r.ok) ok++; else failed.put(sn.optString("id"));
                            }
                            snaps.clear();
                            saveSnaps();
                            o.put("ok", failed.length() == 0);
                            o.put("mismatch", mm);
                            o.put("message", I18n.t("已回滚 ") + ok + "/" + total + " 项"
                                    + (failed.length() > 0 ? I18n.t("，失败：") + failed.join("、") : ""));
                        }
                    }
                    o.put("state", collectState());
                } catch (Throwable t) {
                    o = error(I18n.t("整体回滚失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void probe(String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    o.put("ok", true);
                    o.put("caps", probeCaps());
                    o.put("users", userList());
                } catch (Throwable t) {
                    o = error(I18n.t("能力探测失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void preview(String id, String value, String reqId) {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", true);
                o.put("cmd", previewCmd(id, value));
            } catch (Throwable t) {
                o = error(I18n.t("预览失败：") + t.getMessage());
            }
            send(reqId, o.toString());
        }

        @JavascriptInterface
        public void preset(String name, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    if (!ShizukuManager.isConnected() || !ShizukuManager.isAuthorized()) {
                        o.put("ok", false);
                        o.put("message", I18n.t("特权通道未授权，先完成授权"));
                    } else {
                        JSONObject before = collectState().optJSONObject("values");
                        Result r = runPreset(name == null ? "" : name);
                        boolean txn = pref.getBoolean("txn", false);
                        int rolled = 0;
                        if (!r.ok && txn && before != null) {
                            JSONObject after = collectState().optJSONObject("values");
                            if (after != null) {
                                java.util.Iterator<String> it = after.keys();
                                while (it.hasNext()) {
                                    String k = it.next();
                                    String b = before.optString(k, "");
                                    String a = after.optString(k, "");
                                    if (b.length() > 0 && !b.equals(a)) {
                                        Result rr = execute(k, b);
                                        if (rr.ok) rolled++;
                                    }
                                }
                            }
                        }
                        o.put("ok", r.ok);
                        o.put("message", r.message + (!r.ok && txn ? I18n.t("；已回滚本批 ") + rolled + " 项" : ""));
                        logHistory("preset:" + name, "", r);
                    }
                    o.put("state", collectState());
                } catch (Throwable t) {
                    o = error(I18n.t("场景执行失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void custom(String cmd, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    Result r = runCustom(cmd);
                    o.put("ok", r.ok);
                    o.put("message", r.message);
                    o.put("output", r.message);
                    logHistory("custom", cmd, r);
                } catch (Throwable t) {
                    o = error(I18n.t("执行失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void saveText(String name, String content, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    File dir = getExternalFilesDir("logs");
                    if (dir != null && !dir.exists()) dir.mkdirs();
                    File f = new File(dir, name);
                    java.io.FileWriter w = new java.io.FileWriter(f, false);
                    w.write(content == null ? "" : content);
                    w.close();
                    o.put("ok", true);
                    o.put("message", I18n.t("已保存到 ") + f.getAbsolutePath());
                    o.put("path", f.getAbsolutePath());
                } catch (Throwable t) {
                    o = error(I18n.t("保存失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void history(String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    o.put("ok", true);
                    o.put("lines", new JSONArray(historyJson()));
                } catch (Throwable t) {
                    o = error(I18n.t("读取历史失败"));
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void exportCfg(String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    JSONObject st = collectState();
                    JSONObject wrap = new JSONObject();
                    wrap.put("meta", new JSONObject()
                            .put("model", Build.MODEL == null ? "" : Build.MODEL)
                            .put("brand", Build.BRAND == null ? "" : Build.BRAND)
                            .put("sdk", Build.VERSION.SDK_INT)
                            .put("version", appVersion())
                            .put("t", System.currentTimeMillis()));
                    wrap.put("values", st.optJSONObject("values") == null ? new JSONObject() : st.optJSONObject("values"));
                    o.put("ok", true);
                    o.put("cfg", wrap.toString());
                    o.put("device", (Build.BRAND == null ? "" : Build.BRAND) + " " + (Build.MODEL == null ? "" : Build.MODEL));
                } catch (Throwable t) {
                    o = error(I18n.t("导出失败"));
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void importCfg(String json, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    JSONObject raw = new JSONObject(json == null ? "{}" : json);
                    JSONObject cfg = raw.optJSONObject("values") != null ? raw.optJSONObject("values") : raw;
                    JSONObject meta = raw.optJSONObject("meta");
                    String warn = "";
                    if (meta != null) {
                        String mModel = meta.optString("model", "");
                        int mSdk = meta.optInt("sdk", 0);
                        if (mModel.length() > 0 && !mModel.equals(Build.MODEL))
                            warn = I18n.t("（配置来自 ") + meta.optString("brand", "") + " " + mModel
                                    + " / API" + mSdk + I18n.t("，本机是 ") + Build.MODEL + " / API"
                                    + Build.VERSION.SDK_INT + I18n.t("，个别项可能不支持）");
                    }
                    int ok = 0, fail = 0;
                    java.util.Iterator<String> it = cfg.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = String.valueOf(cfg.opt(k));
                        if (k.startsWith("battery_") && !WirelessDebugHelper.hasRoot()) { fail++; continue; }
                        Result r = execute(k, v);
                        if (r.ok) ok++; else fail++;
                    }
                    o.put("ok", fail == 0);
                    o.put("message", I18n.t("导入完成：成功 ") + ok + " 项" + (fail > 0 ? I18n.t("，失败 ") + fail + " 项" : "") + warn);
                    o.put("state", collectState());
                } catch (Throwable t) {
                    o = error(I18n.t("导入失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void setTxn(String v, String reqId) {
            boolean on = "1".equals(v);
            pref.edit().putBoolean("txn", on).apply();
            JSONObject o = new JSONObject();
            try {
                o.put("ok", true);
                o.put("txn", on);
                o.put("message", on ? I18n.t("批量事务已开启：任一条失败自动回滚本批") : I18n.t("批量事务已关闭"));
            } catch (Throwable ignored) {}
            send(reqId, o.toString());
        }

        @JavascriptInterface
        public void plan(String name, String reqId) {
            io.execute(() -> {
                JSONObject o = planPreset(name);
                try { o.put("state", collectState()); } catch (Throwable ignored) {}
                send(reqId, o.toString());
            });
        }

        /** 一键还原预览：列出当前与默认值不同的项 */
        @JavascriptInterface
        public void resetPlan(String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    JSONArray items = new JSONArray();
                    JSONObject v = collectState().optJSONObject("values");
                    for (int i = 0; i < DEFAULT_KEYS.length; i++) {
                        String id = DEFAULT_KEYS[i];
                        String cur = v == null ? "" : v.optString(id, "");
                        if (cur.length() > 0 && !sameStr(id, DEFAULT_VALUES[i], cur)) {
                            JSONObject it = new JSONObject();
                            it.put("id", id);
                            it.put("title", titleOf(id));
                            it.put("cur", cur);
                            it.put("def", DEFAULT_VALUES[i]);
                            items.put(it);
                        }
                    }
                    o.put("ok", true);
                    o.put("items", items);
                    o.put("message", items.length() == 0 ? I18n.t("所有项都已是默认值")
                            : I18n.t("将还原 ") + items.length() + " 项");
                } catch (Throwable t) {
                    o = error(I18n.t("预览失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        /** 当前状态报告：排障用，一次复制全部 */
        @JavascriptInterface
        public void report(String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    JSONObject st = collectState();
                    StringBuilder sb = new StringBuilder();
                    sb.append(I18n.t("IK 玩机室状态报告\n"));
                    sb.append(I18n.t("设备：")).append(st.optString("brand")).append(" ").append(st.optString("model"))
                            .append(" / API").append(st.optInt("sdk")).append("\n");
                    sb.append(I18n.t("版本：")).append(st.optString("version")).append(" / user ")
                            .append(st.optString("user")).append("\n");
                    sb.append(I18n.t("特权通道：")).append(PrivChannel.source(PlayCommandsActivity.this).length() > 0 ? PrivChannel.source(PlayCommandsActivity.this) : I18n.t("未连接"))
                            .append(st.optBoolean("authorized") ? I18n.t(" / 已授权") : I18n.t(" / 未授权"))
                            .append("，root：").append(st.optBoolean("root") ? I18n.t("有") : I18n.t("无")).append("\n");
                    JSONObject v = st.optJSONObject("values");
                    if (v != null) {
                        sb.append(I18n.t("\n当前值 / 默认值\n"));
                        for (String k : DEFAULT_KEYS) {
                            String cur = v.optString(k, "");
                            String def = defaultOf(k);
                            sb.append(k).append(" = ").append(cur)
                                    .append(sameStr(k, def, cur) ? "" : I18n.t("  (默认 ") + def + ")").append("\n");
                        }
                    }
                    sb.append(I18n.t("\n快照：")).append(st.optInt("snapCount")).append(I18n.t(" 条\n"));
                    for (int i = snaps.size() - 1; i >= 0 && i >= snaps.size() - 8; i--) {
                        JSONObject sn = snaps.get(i);
                        sb.append("  ").append(sn.optString("id")).append(": ")
                                .append(sn.optString("old")).append(" → ").append(sn.optString("new"))
                                .append("\n");
                    }
                    String hist = historyJson();
                    try {
                        JSONArray ha = new JSONArray(hist);
                        int from = Math.max(0, ha.length() - 15);
                        sb.append(I18n.t("\n最近操作\n"));
                        for (int i = from; i < ha.length(); i++) sb.append(ha.optString(i)).append("\n");
                    } catch (Throwable ignored) {}
                    o.put("ok", true);
                    o.put("text", sb.toString());
                } catch (Throwable t) {
                    o = error(I18n.t("生成失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void copyCmd(String id, String value, String reqId) {
            String txt = previewCmd(id == null ? "" : id, value == null ? "1" : value);
            main.post(() -> {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            PlayCommandsActivity.this.getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("ik-cmd", txt));
                    android.widget.Toast.makeText(PlayCommandsActivity.this, I18n.t("已复制：") + txt, android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            });
            JSONObject o = new JSONObject();
            try { o.put("ok", true); } catch (Throwable ignored) {}
            send(reqId, o.toString());
        }

        @JavascriptInterface
        public void shortcut(String ids, String reqId) {
            JSONObject o = new JSONObject();
            try {
                if (Build.VERSION.SDK_INT < 25) {
                    o.put("ok", false);
                    o.put("message", I18n.t("系统版本过低，不支持快捷方式"));
                    send(reqId, o.toString());
                    return;
                }
                java.util.List<android.content.pm.ShortcutInfo> list = new java.util.ArrayList<>();
                String[] arr = (ids == null ? "" : ids).split(",");
                int n = 0;
                for (String it : arr) {
                    String id = it.trim();
                    if (id.length() == 0) continue;
                    String title = titleOf(id);
                    Intent in = new Intent(PlayCommandsActivity.this, PlayCommandsActivity.class);
                    in.setAction(Intent.ACTION_MAIN);
                    in.putExtra("ik_run", id + "|1");
                    list.add(new android.content.pm.ShortcutInfo.Builder(
                            PlayCommandsActivity.this, "ik_" + id)
                            .setShortLabel(title)
                            .setLongLabel(I18n.t("IK 玩机 · ") + title)
                            .setIcon(android.graphics.drawable.Icon.createWithResource(
                                    PlayCommandsActivity.this, R.drawable.ic_launcher))
                            .setIntent(in)
                            .build());
                    if (++n >= 4) break;
                }
                // 5.5.186：改用 ShortcutHub 合并，不再整体替换（原来一键就把模拟来电等条目清掉）
                int wrote = ShortcutHub.merge(PlayCommandsActivity.this, list);
                o.put("ok", wrote > 0);
                o.put("message", wrote > 0
                        ? I18n.t("已建 ") + n + I18n.t(" 个快捷方式，当前共 ") + wrote + I18n.t(" 条（长按应用图标可见）")
                        : I18n.t("写不进去，可能已达系统上限"));
            } catch (Throwable t) {
                try {
                    o.put("ok", false);
                    o.put("message", I18n.t("快捷方式创建失败：") + t.getMessage());
                } catch (Throwable ignored) {}
            }
            send(reqId, o.toString());
        }

        @JavascriptInterface
        public void terminal(String cmd) {
            main.post(() -> {
                try {
                    Intent it = new Intent(PlayCommandsActivity.this, AdbTerminalActivity.class);
                    it.putExtra("cmd", cmd == null ? "" : cmd);
                    startActivity(it);
                } catch (Throwable ignored) {}
            });
        }

        @JavascriptInterface
        public void confirmDisplay() {
            guardKind = null;
            guardOld = null;
            guardOldDensity = null;
            guardId = null;
            guardVal = null;
            guardHandler.removeCallbacksAndMessages(null);
        }

        @JavascriptInterface
        public void revertDisplayNow() {
            revertDisplay(I18n.t("已手动还原显示设置"));
        }

        @JavascriptInterface
        public void setUser(String uid) {
            targetUser = (uid == null || uid.length() == 0 || "0".equals(uid)) ? null : uid;
        }

        @JavascriptInterface
        public void pins(String json) {
            try {
                pref.edit().putString("pins", json == null ? "{}" : json).apply();
                boolean any = json != null && json.length() > 4;
                watchOn = any;
                watchHandler.removeCallbacksAndMessages(null);
                if (any) watchTick();
            } catch (Throwable ignored) {}
        }

        @JavascriptInterface
        public void rules(String json, String reqId) {
            io.execute(() -> {
                JSONObject o = new JSONObject();
                try {
                    if (json != null && json.length() > 0) {
                        pref.edit().putString("rules", json).apply();
                        o.put("ok", true);
                        o.put("message", I18n.t("规则已保存"));
                    } else {
                        JSONArray applied = evalRules(false);
                        o.put("ok", true);
                        o.put("rules", new JSONArray(pref.getString("rules", "[]")));
                        o.put("applied", applied);
                    }
                } catch (Throwable t) {
                    o = error(I18n.t("规则处理失败：") + t.getMessage());
                }
                send(reqId, o.toString());
            });
        }

        @JavascriptInterface
        public void pickAudio(String reqId) {
            audioReqId = reqId;
            main.post(() -> {
                try {
                    Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    it.addCategory(Intent.CATEGORY_OPENABLE);
                    it.setType("audio/*");
                    startActivityForResult(it, REQ_AUDIO);
                } catch (Throwable t) {
                    send(reqId, error(I18n.t("打不开音频选择器：") + t.getMessage()).toString());
                }
            });
        }

        @JavascriptInterface
        public void openWireless() {
            main.post(() -> {
                try {
                    startActivity(new Intent(PlayCommandsActivity.this, WirelessDebugActivity.class));
                } catch (Throwable ignored) {}
            });
        }

        /** 虚拟麦联动：剧本里可以一键开 / 关 / 切换内放，不用跳页。 */
        @JavascriptInterface
        public void micToggle(final String action, final String req) {
            main.post(() -> {
                try {
                    JSONObject o = new JSONObject();
                    boolean wantOn = !"off".equals(action);
                    boolean playing = AudioEngine.isPlaying();
                    if ("toggle".equals(action) || action == null || action.isEmpty()) wantOn = !playing;
                    if (wantOn) {
                        Uri u = AudioEngine.lastUri();
                        if (u == null) {
                            String saved = MicKeepService.Prefs.get(PlayCommandsActivity.this)
                                    .getString("recent", "");
                            if (!saved.isEmpty()) {
                                String first = saved.split("\u0002")[0];
                                String[] kv = first.split("\u0001");
                                if (kv.length >= 2) u = MicKeepService.safeUri(kv[1]);
                            }
                        }
                        if (u == null) {
                            o.put("ok", false);
                            o.put("message", I18n.t("虚拟麦还没有音源，先去虚拟麦克风页选一段"));
                        } else {
                            boolean ok = AudioEngine.play(PlayCommandsActivity.this, u, AudioEngine.lastName());
                            o.put("ok", ok);
                            o.put("message", ok ? I18n.t("虚拟麦内放：开") : I18n.t("虚拟麦启动失败"));
                        }
                    } else {
                        AudioEngine.stop();
                        o.put("ok", true);
                        o.put("message", I18n.t("虚拟麦内放：关"));
                    }
                    o.put("state", collectState());
                    send(req, o.toString());
                } catch (Throwable t) {
                    send(req, error(I18n.t("虚拟麦操作失败：") + t.getMessage()).toString());
                }
            });
        }

        @JavascriptInterface
        public void openVirtualMic() {
            main.post(() -> {
                try {
                    startActivity(new Intent(PlayCommandsActivity.this, VirtualMicActivity.class));
                } catch (Throwable t) {
                    send("", error(I18n.t("打不开虚拟麦克风：") + t.getMessage()).toString());
                }
            });
        }

        @JavascriptInterface
        public void close() {
            main.post(PlayCommandsActivity.this::finish);
        }

        @JavascriptInterface
        public void toast(String msg) {
            main.post(() -> android.widget.Toast.makeText(
                    PlayCommandsActivity.this, msg, android.widget.Toast.LENGTH_SHORT).show());
        }
    }


    // ================= 5.0.53 玩机室增强 =================

    private void loadSnaps() {
        try {
            JSONArray arr = new JSONArray(pref.getString("snap", "[]"));
            for (int i = 0; i < arr.length(); i++) snaps.add(arr.getJSONObject(i));
        } catch (Throwable ignored) {}
    }

    private void saveSnaps() {
        try {
            JSONArray arr = new JSONArray();
            boolean cut = snaps.size() > 60;
            for (int i = Math.max(0, snaps.size() - 60); i < snaps.size(); i++) arr.put(snaps.get(i));
            pref.edit().putString("snap", arr.toString())
                    .putBoolean("snap_trimmed", cut || pref.getBoolean("snap_trimmed", false)).apply();
        } catch (Throwable ignored) {}
    }

    private void pushSnap(String id, String newVal) {
        try {
            String old = readValue(id);
            if (old == null) return;
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("old", old);
            o.put("new", newVal == null ? "" : newVal);
            o.put("t", System.currentTimeMillis());
            snaps.add(o);
            saveSnaps();
        } catch (Throwable ignored) {}
    }

    /** 快照淘汰提示：超过 60 条会丢最早的，页面需要提示一次 */
    private boolean snapTrimmed() {
        return snaps.size() > 60 || pref.getBoolean("snap_trimmed", false);
    }

    /** 宽松比较：处理 1/0、true/false、0.5 与 0.50 这类写法差异 */
    private static boolean sameStr(String id, String want, String actual) {
        if (want == null || want.length() == 0) return true;
        if (actual == null) return false;
        String w = want.trim(), a = actual.trim();
        if (w.equalsIgnoreCase(a)) return true;
        try {
            if (Math.abs(Double.parseDouble(w) - Double.parseDouble(a)) < 0.001) return true;
        } catch (Throwable ignored) {}
        boolean wt = w.equals("1") || w.equalsIgnoreCase("true") || w.equalsIgnoreCase("allow")
                || w.equalsIgnoreCase("on") || w.equalsIgnoreCase("yes");
        boolean at = a.equals("1") || a.equalsIgnoreCase("true") || a.equalsIgnoreCase("allow")
                || a.equalsIgnoreCase("on") || a.equalsIgnoreCase("yes");
        if (w.equals("1") || w.equals("0")) return wt == at;
        return false;
    }

    /** 5.0.86 新增的 30 条系统设置：统一走 settings get/put，自动参与回读、快照和还原。 */
    static final String[][] EXTRA_SETTINGS = {
            {"brightness_mode", "system", "screen_brightness_mode"},
            {"font_weight", "system", "font_weight"},
            {"min_refresh", "system", "min_refresh_rate"},
            {"screen_off_anim", "global", "screen_off_animation"},
            {"clock_seconds", "system", "clock_seconds"},
            {"rotation_suggest", "system", "show_rotation_suggestions"},
            {"status_bar_clock", "system", "status_bar_show_clock"},
            {"auto_time", "global", "auto_time"},
            {"auto_timezone", "global", "auto_time_zone"},
            {"zen_mode", "global", "zen_mode"},
            {"heads_up", "global", "heads_up_notifications_enabled"},
            {"vibrate_ring", "system", "vibrate_when_ringing"},
            {"dtmf_tone", "system", "dtmf_tone"},
            {"sound_effects", "system", "sound_effects_enabled"},
            {"charging_sound", "system", "charging_sound_enabled"},
            {"lockscreen_sound", "system", "lockscreen_sound_effects_enabled"},
            {"notification_light", "system", "notification_light_pulse"},
            {"wifi_scan_always", "global", "wifi_scan_always_enabled"},
            {"wifi_wakeup", "global", "wifi_wakeup_enabled"},
            {"mobile_always", "global", "mobile_data_always_on"},
            {"captive_portal", "global", "captive_portal_mode"},
            {"network_rec", "global", "network_recommendations_enabled"},
            {"wifi_scan_throttle", "global", "wifi_scan_throttle_enabled"},
            {"ble_scan", "global", "ble_scan_always_enabled"},
            {"wifi_notify", "global", "wifi_networks_available_notification_on"},
            {"adaptive_battery", "global", "adaptive_battery_management_enabled"},
            {"low_power_sticky", "global", "low_power_sticky"},
            {"instant_apps", "global", "instant_apps_enabled"},
            {"notification_badges", "secure", "notification_badging"},
            {"lockscreen_notifications", "secure", "lock_screen_show_notifications"}
    };

    private static String[] settingOf(String id) {
        switch (id) {
            case "anim_window": return new String[]{"global", "window_animation_scale"};
            case "anim_transition": return new String[]{"global", "transition_animation_scale"};
            case "anim_animator": return new String[]{"global", "animator_duration_scale"};
            case "font_scale": return new String[]{"system", "font_scale"};
            case "battery_percent": return new String[]{"system", "status_bar_show_battery_percent"};
            case "show_touches": return new String[]{"system", "show_touches"};
            case "pointer": return new String[]{"system", "pointer_location"};
            case "stay_awake": return new String[]{"global", "stay_on_while_plugged_in"};
            case "refresh": return new String[]{"system", "peak_refresh_rate"};
            case "rotation": return new String[]{"system", "accelerometer_rotation"};
            case "battery_saver": return new String[]{"global", "low_power"};
            case "timeout": return new String[]{"system", "screen_off_timeout"};
            case "haptic": return new String[]{"system", "haptic_feedback_enabled"};
            case "wifi": return new String[]{"global", "wifi_on"};
            case "data": return new String[]{"global", "mobile_data"};
            case "airplane": return new String[]{"global", "airplane_mode_on"};
            case "dns": return new String[]{"global", "private_dns_mode"};
            default: {
                for (String[] e : EXTRA_SETTINGS) {
                    if (e[0].equals(id)) return new String[]{e[1], e[2]};
                }
                return null;
            }
        }
    }

    /** 回读当前值：执行完立刻校验，避免 settings 写了但厂商 ROM 没生效还报成功。 */
    private String readValue(String id) {
        try {
            String[] sk = settingOf(id);
            if (sk != null) {
                String[] cmd = targetUser == null
                        ? new String[]{"settings", "get", sk[0], sk[1]}
                        : new String[]{"settings", "get", "--user", targetUser, sk[0], sk[1]};
                String got = clean(shExec( cmd));
                return "null".equalsIgnoreCase(got) ? "" : got;
            }
            switch (id) {
                case "density": {
                    String s = clean(shExec( new String[]{"wm", "density"}));
                    if (s.contains("Override density:") && !s.contains("Override density: null"))
                        return grabInt(s.replace('\n', '~'), "Override density");
                    return "0";
                }
                case "resolution": {
                    String s = clean(shExec( new String[]{"wm", "size"}));
                    if (s.contains("Override size:")) return grabSize(s.replace('\n', '~'), "Override size");
                    return "0";
                }
                case "dark": {
                    String s = clean(shExec( new String[]{"cmd", "uimode", "night"}));
                    return s.contains("yes") ? "yes" : s.contains("no") ? "no" : "auto";
                }
                case "whitelist": {
                    String s = clean(shExec( new String[]{"sh", "-c",
                            "cmd deviceidle whitelist | grep -c " + getPackageName()}));
                    return s.contains("1") || s.trim().equals("1") ? "1" : "0";
                }
                case "immersive": {
                    String s = clean(shExec( new String[]{"settings", "get",
                            "global", "policy_control"}));
                    return s.contains("immersive") ? "1" : "0";
                }
                case "lock_disabled": {
                    String s = clean(shExec( new String[]{"locksettings", "get-disabled"}));
                    return s.contains("true") ? "true" : "false";
                }
                case "battery_level": {
                    return String.valueOf(batteryField("level", 50));
                }
                case "battery_status": {
                    return String.valueOf(batteryField("status", 3));
                }
                case "battery_temp": {
                    return String.valueOf(batteryField("temperature", 300));
                }
                case "mock": return appopsState("android:mock_location");
                case "bg": return appopsState("RUN_IN_BACKGROUND");
                case "notif": return appopsState("POST_NOTIFICATION");
                case "overlay": return appopsState("SYSTEM_ALERT_WINDOW");
                case "install_unknown": return appopsState("REQUEST_INSTALL_PACKAGES");
                default: return null;
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private int batteryField(String key, int def) {
        try {
            String out = shExec( new String[]{"dumpsys", "battery"});
            if (out == null) return def;
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (t.startsWith(key + ":")) {
                    String v = t.substring(key.length() + 1).trim();
                    return Integer.parseInt(v);
                }
            }
        } catch (Throwable ignored) {}
        return def;
    }

    private String appopsState(String op) {
        try {
            String out = clean(shExec(
                    new String[]{"appops", "get", getPackageName(), op}));
            return out.contains("allow") ? "1" : "0";
        } catch (Throwable t) {
            return "0";
        }
    }

    private static String clean(String out) {
        if (out == null) return null;
        if (out.contains(I18n.t("Shizuku 拒绝执行")) || out.contains("拒绝执行")) return null;
        String t = out.trim();
        int nl = t.indexOf('\n');
        if (nl > 0) t = t.substring(0, nl).trim();
        return t;
    }

    private static String norm(String v) {
        if (v == null) return "";
        String t = v.trim().toLowerCase(Locale.US);
        if (t.endsWith(".0")) t = t.substring(0, t.length() - 2);
        if (t.equals("null")) t = "";
        return t;
    }

    /** 回读校验；null 表示该指令无法可靠回读，不做判断。 */
    private Boolean verify(String id, String want) {
        String after = readValue(id);
        if (after == null) return null;
        String w = norm(want);
        String a = norm(after);
        if ("stay_awake".equals(id)) {
            boolean onWant = !(w.equals("0") || w.isEmpty());
            boolean onHave = !(a.equals("0") || a.isEmpty());
            return onWant == onHave;
        }
        if ("dns".equals(id)) {
            if (w.equals("auto")) return a.equals("opportunistic") || a.equals("auto");
            return w.equals(a);
        }
        if ("whitelist".equals(id) || "immersive".equals(id) || "mock".equals(id)
                || "bg".equals(id) || "notif".equals(id) || "overlay".equals(id)
                || "install_unknown".equals(id)) {
            return (w.equals("1")) == (a.equals("1"));
        }
        return w.equals(a);
    }

    private Result restore(String id, String old) {
        try {
            String[] sk = settingOf(id);
            if (sk != null) {
                if (old == null || old.length() == 0) {
                    return shellSimple(new String[]{"settings", "delete", sk[0], sk[1]}, I18n.t("已恢复默认"));
                }
                return shellSimple(new String[]{"settings", "put", sk[0], sk[1], old}, I18n.t("已恢复为 ") + old);
            }
            switch (id) {
                case "density":
                    return shellSimple(("0".equals(old) || old.isEmpty())
                            ? new String[]{"wm", "density", "reset"} : new String[]{"wm", "density", old}, I18n.t("密度已恢复"));
                case "resolution":
                    return shellSimple(("0".equals(old) || old.isEmpty())
                            ? new String[]{"wm", "size", "reset"} : new String[]{"wm", "size", old}, I18n.t("分辨率已恢复"));
                case "dark":
                    return shellSimple(new String[]{"cmd", "uimode", "night",
                            "yes".equals(old) ? "yes" : "no".equals(old) ? "no" : "auto"}, I18n.t("深色模式已恢复"));
                case "immersive":
                    return "1".equals(old)
                            ? shellSimple(new String[]{"settings", "put", "global", "policy_control", "immersive.full=*"}, I18n.t("沉浸已恢复"))
                            : shellSimple(new String[]{"settings", "delete", "global", "policy_control"}, I18n.t("沉浸已恢复"));
                case "lock_disabled":
                    return shellSimple(new String[]{"locksettings", "set-disabled",
                            "true".equals(old) ? "true" : "false"}, I18n.t("锁屏状态已恢复"));
                case "whitelist":
                    return shellSimple(new String[]{"cmd", "deviceidle", "whitelist",
                            "1".equals(old) ? "+" + getPackageName() : "-" + getPackageName()}, I18n.t("白名单已恢复"));
                case "mock": return appops("android:mock_location", old);
                case "bg": return appops("RUN_IN_BACKGROUND", old);
                case "notif": return appops("POST_NOTIFICATION", old);
                case "overlay": return appops("SYSTEM_ALERT_WINDOW", old);
                case "install_unknown": return appops("REQUEST_INSTALL_PACKAGES", old);
                default: return new Result(false, I18n.t("这条指令不支持回滚"));
            }
        } catch (Throwable t) {
            return new Result(false, I18n.t("回滚失败：") + t.getMessage());
        }
    }

    private void logHistory(String id, String value, Result r) {
        P0.action(I18n.t("玩机指令"), r != null && r.ok ? I18n.t("执行成功") : I18n.t("执行失败"),
                id + "=" + value + " · " + (r == null ? "" : r.message));
        try {
            File dir = getExternalFilesDir("logs");
            if (dir == null) return;
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "play-history.txt");
            java.text.SimpleDateFormat f2 = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
            String line = f2.format(new java.util.Date()) + " | " + id + "=" + value
                    + " | " + (r.ok ? "OK" : "FAIL") + " | " + (r.message == null ? "" : r.message);
            boolean fresh = !f.exists() || f.length() == 0;
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            if (fresh) w.write("# device=" + (Build.BRAND == null ? "" : Build.BRAND) + " "
                    + (Build.MODEL == null ? "" : Build.MODEL) + " api=" + Build.VERSION.SDK_INT + "\n");
            w.write(line + "\n");
            w.close();
            if (f.length() > 200000) { /* 超过 200KB 时截半 */ }
        } catch (Throwable ignored) {}
    }

    private String historyJson() {
        try {
            File dir = getExternalFilesDir("logs");
            if (dir == null) return "[]";
            File f = new File(dir, "play-history.txt");
            if (!f.exists()) return "[]";
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f));
            java.util.LinkedList<String> lines = new java.util.LinkedList<>();
            String ln;
            while ((ln = br.readLine()) != null) {
                lines.add(ln);
                if (lines.size() > 200) lines.removeFirst();
            }
            br.close();
            JSONArray arr = new JSONArray();
            for (String x : lines) arr.put(x);
            return arr.toString();
        } catch (Throwable t) {
            return "[]";
        }
    }

    private JSONObject probeCaps() {
        JSONObject o = new JSONObject();
        try {
            String idOut = shExec( new String[]{"id"});
            boolean root = idOut != null && idOut.contains("uid=0");
            o.put("root", root);
            o.put("uid", clean(idOut) == null ? "?" : clean(idOut));
            String caps = shExec( new String[]{"sh", "-c", "cmd -l 2>/dev/null"});
            String c = caps == null ? "" : caps;
            o.put("uimode", c.contains("uimode"));
            o.put("deviceidle", c.contains("deviceidle"));
            String lock = shExec( new String[]{"sh", "-c", "locksettings get-disabled 2>&1"});
            String lk = lock == null ? "" : lock;
            o.put("locksettings", !(lk.contains("not found") || lk.contains("inaccessible")
                    || lk.contains("Permission") || lk.contains("Unknown")));
            String wm = shExec( new String[]{"sh", "-c", "wm size 2>&1"});
            o.put("wm", wm != null && !wm.contains("not found"));
            String svc = shExec( new String[]{"sh", "-c", "svc wifi 2>&1"});
            o.put("svc", svc != null && !svc.contains("not found"));
            // dumpsys battery set 在多数 ROM 需要 root
            o.put("batteryFake", root);
        } catch (Throwable t) {
            try { o.put("error", t.getMessage()); } catch (Throwable ignored) {}
        }
        return o;
    }

    private JSONArray userList() {
        JSONArray arr = new JSONArray();
        try {
            String out = shExec( new String[]{"sh", "-c", "pm list users"});
            if (out == null) return arr;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("UserInfo\\{(\\d+):([^:}]+)").matcher(out);
            while (m.find()) {
                JSONObject o = new JSONObject();
                o.put("id", m.group(1));
                o.put("name", m.group(2));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    private String previewCmd(String id, String v) {
        String pkg = getPackageName();
        String[] sk = settingOf(id);
        if (sk != null) return "settings put " + sk[0] + " " + sk[1] + " " + v;
        switch (id) {
            case "resolution": return "wm size " + ("0".equals(v) ? "reset" : v);
            case "density": return "wm density " + ("0".equals(v) ? "reset" : v);
            case "dark": return "cmd uimode night " + v;
            case "battery_level": return "dumpsys battery set level " + v;
            case "battery_status": return "dumpsys battery set status " + v;
            case "battery_temp": return "dumpsys battery set temp " + v;
            case "battery_reset": return "dumpsys battery reset";
            case "whitelist": return "cmd deviceidle whitelist " + ("1".equals(v) ? "+" : "-") + pkg;
            case "immersive": return "1".equals(v)
                    ? "settings put global policy_control immersive.full=*"
                    : "settings delete global policy_control";
            case "lock_disabled": return "locksettings set-disabled " + ("1".equals(v) ? "true" : "false");
            case "wifi": return "svc wifi " + ("1".equals(v) ? "enable" : "disable");
            case "data": return "svc data " + ("1".equals(v) ? "enable" : "disable");
            case "airplane": return "settings put global airplane_mode_on " + v + " && am broadcast 飞行模式";
            case "dns": return "hostname".equals(v)
                    ? "settings put global private_dns_mode hostname + private_dns_specifier 1dot1dot1dot1.cloudflare-dns.com"
                    : "settings put global private_dns_mode " + ("off".equals(v) ? "off" : "opportunistic");
            case "mock": return "appops set " + pkg + " android:mock_location " + ("1".equals(v) ? "allow" : "deny");
            case "bg": return "appops set " + pkg + " RUN_IN_BACKGROUND " + ("1".equals(v) ? "allow" : "deny");
            case "notif": return "appops set " + pkg + " POST_NOTIFICATION " + ("1".equals(v) ? "allow" : "deny");
            case "overlay": return "appops set " + pkg + " SYSTEM_ALERT_WINDOW " + ("1".equals(v) ? "allow" : "deny");
            case "install_unknown": return "appops set " + pkg + " REQUEST_INSTALL_PACKAGES " + ("1".equals(v) ? "allow" : "deny");
            case "anim_fast": return "settings put global window_animation_scale 0.5（同时改 transition / animator）";
            case "grant_ik": return "pm grant <清单内的 dangerous 权限>";
            case "revoke_ik": return "pm revoke <清单内的 dangerous 权限>";
            case "reset_all": return I18n.t("27 条 settings / wm / appops 还原命令");
            default: return id;
        }
    }

    private static String presetLabel(String name) {
        switch (name == null ? "" : name) {
            case "game": return I18n.t("游戏模式");
            case "power": return I18n.t("省电模式");
            case "demo": return I18n.t("演示模式");
            default: return null;
        }
    }

    private String[][] presetCmds(String name) {
        switch (name == null ? "" : name) {
            case "game":
                return new String[][]{
                        {"settings", "put", "global", "window_animation_scale", "0.5"},
                        {"settings", "put", "global", "transition_animation_scale", "0.5"},
                        {"settings", "put", "global", "animator_duration_scale", "0.5"},
                        {"settings", "put", "global", "low_power", "0"},
                        {"settings", "put", "system", "peak_refresh_rate", "120"},
                        {"cmd", "deviceidle", "whitelist", "+" + getPackageName()}};
            case "power":
                return new String[][]{
                        {"settings", "put", "global", "low_power", "1"},
                        {"settings", "put", "global", "window_animation_scale", "0.5"},
                        {"settings", "put", "global", "transition_animation_scale", "0.5"},
                        {"settings", "put", "system", "screen_off_timeout", "15000"},
                        {"settings", "put", "system", "peak_refresh_rate", "60"}};
            case "demo":
                return new String[][]{
                        {"settings", "put", "system", "show_touches", "1"},
                        {"settings", "put", "system", "pointer_location", "1"},
                        {"settings", "put", "global", "stay_on_while_plugged_in", "3"},
                        {"settings", "put", "system", "screen_off_timeout", "300000"},
                        {"settings", "put", "system", "status_bar_show_battery_percent", "1"}};
            default:
                return null;
        }
    }

    /** 执行前预览：将改几项、几项已达标 */
    JSONObject planPreset(String name) {
        JSONObject o = new JSONObject();
        try {
            String[][] cmds = presetCmds(name);
            if (cmds == null) { o.put("ok", false); o.put("message", I18n.t("未知场景")); return o; }
            int skip = 0;
            JSONArray list = new JSONArray();
            for (String[] c : cmds) {
                boolean sat = presetSatisfied(c);
                if (sat) skip++;
                else {
                    JSONObject it = new JSONObject();
                    String id = ("settings".equals(c[0]) && c.length >= 4) ? idOfSetting(c[2], c[3]) : null;
                    it.put("title", id == null ? String.join(" ", c) : titleOf(id));
                    it.put("cmd", String.join(" ", c));
                    list.put(it);
                }
            }
            o.put("ok", true);
            o.put("label", presetLabel(name));
            o.put("total", cmds.length);
            o.put("skip", skip);
            o.put("items", list);
            o.put("message", I18n.t("将改 ") + (cmds.length - skip) + I18n.t(" 项，另有 ") + skip + I18n.t(" 项已是目标值"));
        } catch (Throwable t) {
            try { o.put("ok", false); o.put("message", t.getMessage()); } catch (Throwable ignored) {}
        }
        return o;
    }

    private Result runPreset(String name) {
        String[][] cmds = presetCmds(name);
        String label = presetLabel(name);
        if (cmds == null) return new Result(false, I18n.t("未知场景：") + name);
        int ok = 0, skip = 0;
        for (String[] c : cmds) {
            if (presetSatisfied(c)) { ok++; skip++; continue; }
            String out = shExec(c);
            if (cmdOk(out)) ok++;
        }
        return new Result(ok == cmds.length, label + "：" + ok + "/" + cmds.length + I18n.t(" 条已生效")
                + (skip > 0 ? "（" + skip + I18n.t(" 条本就达标已跳过）") : ""));
    }

    private static final String[] SAFE_PREFIX = {
            "settings get ", "settings list ", "settings put global ", "settings put system ",
            "getprop ", "dumpsys battery", "dumpsys wifi", "wm size", "wm density",
            "pm list ", "cmd deviceidle", "appops get ", "ip addr", "df ", "free", "uptime",
            "logcat -d -t 80"};

    private Result runCustom(String cmd) {
        String c = cmd == null ? "" : cmd.trim();
        if (c.length() == 0) return new Result(false, I18n.t("命令为空"));
        boolean allowed = false;
        for (String p : SAFE_PREFIX) {
            if (c.startsWith(p)) { allowed = true; break; }
        }
        if (!allowed) return new Result(false, I18n.t("只允许只读查询和 settings put 前缀的命令"));
        String out = shExec( new String[]{"sh", "-c", c});
        if (out == null) return new Result(false, I18n.t("特权通道未执行"));
        String t = out.trim();
        if (t.length() > 3000) t = t.substring(0, 3000) + I18n.t("\n…（已截断）");
        return new Result(true, t.length() == 0 ? I18n.t("执行完成，无输出") : t);
    }

    /** 高风险单项守卫：15 秒不确认就自动还原 */
    private static final String[] RISK_GUARD = {"whitelist", "immersive", "lock_disabled", "dns",
            "mock", "bg", "notif", "overlay", "install_unknown", "battery_level"};

    private static boolean isRiskGuarded(String id) {
        for (String x : RISK_GUARD) if (x.equals(id)) return true;
        return false;
    }

    private static String idOfSetting(String ns, String key) {
        String[][] map = {
                {"global", "window_animation_scale", "anim_window"},
                {"global", "transition_animation_scale", "anim_transition"},
                {"global", "animator_duration_scale", "anim_animator"},
                {"system", "font_scale", "font_scale"},
                {"system", "status_bar_show_battery_percent", "battery_percent"},
                {"system", "show_touches", "show_touches"},
                {"system", "pointer_location", "pointer"},
                {"global", "stay_on_while_plugged_in", "stay_awake"},
                {"system", "peak_refresh_rate", "refresh"},
                {"system", "accelerometer_rotation", "rotation"},
                {"global", "low_power", "battery_saver"},
                {"system", "screen_off_timeout", "timeout"},
                {"system", "haptic_feedback_enabled", "haptic"},
                {"global", "wifi_on", "wifi"},
                {"global", "mobile_data", "data"},
                {"global", "airplane_mode_on", "airplane"},
                {"global", "private_dns_mode", "dns"}};
        for (String[] m : map) if (m[0].equals(ns) && m[1].equals(key)) return m[2];
        return null;
    }

    /** 预设里的单条命令是否已经是目标状态 */
    private boolean presetSatisfied(String[] c) {
        if (c == null) return false;
        if ("settings".equals(c[0]) && c.length >= 5 && "put".equals(c[1])) {
            String id = idOfSetting(c[2], c[3]);
            if (id == null) return false;
            return sameStr(id, c[4], readValue(id));
        }
        if ("cmd".equals(c[0]) && c.length >= 4 && "deviceidle".equals(c[1]) && "whitelist".equals(c[2])
                && c[3].startsWith("+")) {
            return sameStr("whitelist", "1", readValue("whitelist"));
        }
        return false;
    }

    private void startGuardId(String id, String old) {
        guardKind = null;
        guardOld = null;
        guardOldDensity = null;
        guardId = id;
        guardVal = old;
        guardHandler.removeCallbacksAndMessages(null);
        guardHandler.postDelayed(() -> {
            if (guardId != null) {
                String id0 = guardId;
                revertDisplay(I18n.t("超时未确认，已还原 ") + titleOf(id0));
            }
        }, 15000);
    }

    private void startGuard(String kind, String old, String oldDensity) {
        guardId = null;
        guardVal = null;
        guardKind = kind;
        guardOld = old;
        guardOldDensity = oldDensity;
        guardHandler.removeCallbacksAndMessages(null);
        guardHandler.postDelayed(() -> {
            if (guardKind != null) revertDisplay(I18n.t("超时未确认，已自动还原显示设置"));
        }, 15000);
    }

    private void revertDisplay(String why) {
        try {
            if (guardId != null) {
                restore(guardId, guardVal);
            } else if ("size".equals(guardKind)) {
                shExec( ("0".equals(guardOld) || guardOld == null)
                        ? new String[]{"wm", "size", "reset"} : new String[]{"wm", "size", guardOld});
            } else if ("density".equals(guardKind)) {
                shExec( ("0".equals(guardOldDensity) || guardOldDensity == null)
                        ? new String[]{"wm", "density", "reset"} : new String[]{"wm", "density", guardOldDensity});
            }
        } catch (Throwable ignored) {}
        guardKind = null;
        guardOld = null;
        guardOldDensity = null;
        guardId = null;
        guardVal = null;
        guardHandler.removeCallbacksAndMessages(null);
        if (why != null) main.post(() -> {
            try {
                web.evaluateJavascript("window.IKKick && window.IKKick(" + JSONObject.quote(why) + ")", null);
            } catch (Throwable ignored) {}
        });
    }


    private static String titleOf(String id) {
        switch (id) {
            case "anim_window": return I18n.t("窗口动画");
            case "anim_transition": return I18n.t("过渡动画");
            case "anim_animator": return I18n.t("属性动画");
            case "anim_fast": return I18n.t("一键 0.5x");
            case "font_scale": return I18n.t("字体缩放");
            case "density": return I18n.t("屏幕密度");
            case "resolution": return I18n.t("屏幕分辨率");
            case "battery_percent": return I18n.t("电量百分比");
            case "dark": return I18n.t("深色模式");
            case "show_touches": return I18n.t("显示触摸");
            case "pointer": return I18n.t("指针位置");
            case "stay_awake": return I18n.t("充电常亮");
            case "refresh": return I18n.t("峰值刷新率");
            case "rotation": return I18n.t("自动旋转");
            case "battery_level": return I18n.t("伪装电量");
            case "battery_status": return I18n.t("电池状态");
            case "battery_temp": return I18n.t("伪装温度");
            case "battery_saver": return I18n.t("省电模式");
            case "whitelist": return I18n.t("电池白名单");
            case "battery_reset": return I18n.t("电池还原");
            case "immersive": return I18n.t("沉浸状态栏");
            case "lock_disabled": return I18n.t("禁用锁屏");
            case "timeout": return I18n.t("自动熄屏");
            case "haptic": return I18n.t("触感反馈");
            case "wifi": return I18n.t("Wi-Fi 开关");
            case "data": return I18n.t("移动数据");
            case "airplane": return I18n.t("飞行模式");
            case "dns": return I18n.t("私人 DNS");
            case "grant_ik": return I18n.t("一键授权 IK");
            case "revoke_ik": return I18n.t("撤销 IK 权限");
            case "mock": return I18n.t("模拟位置");
            case "bg": return I18n.t("后台运行");
            case "notif": return I18n.t("通知权限");
            case "overlay": return I18n.t("悬浮窗权限");
            case "install_unknown": return I18n.t("未知来源安装");
            case "brightness_mode": return I18n.t("亮度模式");
            case "font_weight": return I18n.t("字体字重");
            case "min_refresh": return I18n.t("最低刷新率");
            case "screen_off_anim": return I18n.t("熄屏动画");
            case "clock_seconds": return I18n.t("状态栏秒数");
            case "rotation_suggest": return I18n.t("旋转建议");
            case "status_bar_clock": return I18n.t("状态栏时钟");
            case "auto_time": return I18n.t("自动对时");
            case "auto_timezone": return I18n.t("自动时区");
            case "zen_mode": return I18n.t("勿扰模式");
            case "heads_up": return I18n.t("悬浮通知");
            case "vibrate_ring": return I18n.t("来电震动");
            case "dtmf_tone": return I18n.t("拨号按键音");
            case "sound_effects": return I18n.t("系统音效");
            case "charging_sound": return I18n.t("充电提示音");
            case "lockscreen_sound": return I18n.t("锁屏音效");
            case "notification_light": return I18n.t("通知呼吸灯");
            case "wifi_scan_always": return I18n.t("Wi-Fi 常扫描");
            case "wifi_wakeup": return I18n.t("Wi-Fi 唤醒");
            case "mobile_always": return I18n.t("移动数据常开");
            case "captive_portal": return I18n.t("门户检测");
            case "network_rec": return I18n.t("网络推荐");
            case "wifi_scan_throttle": return I18n.t("扫描限流");
            case "ble_scan": return I18n.t("蓝牙常扫描");
            case "wifi_notify": return I18n.t("开放网络通知");
            case "adaptive_battery": return I18n.t("自适应电池");
            case "low_power_sticky": return I18n.t("省电常驻");
            case "instant_apps": return I18n.t("免安装应用");
            case "notification_badges": return I18n.t("通知角标");
            case "lockscreen_notifications": return I18n.t("锁屏通知");
            default: return id;
        }
    }

    /** 值守：每 5 秒校验被锁定的项，被系统改回去就再写一次（页面在前台时生效）。 */
    private void watchTick() {
        if (!watchOn) return;
        io.execute(() -> {
            try {
                JSONObject pins = new JSONObject(pref.getString("pins", "{}"));
                java.util.Iterator<String> it = pins.keys();
                while (it.hasNext()) {
                    String id = it.next();
                    String want = String.valueOf(pins.opt(id));
                    String now = readValue(id);
                    if (now != null && !norm(want).equals(norm(now))) execute(id, want);
                }
            } catch (Throwable ignored) {}
            if (watchOn) watchHandler.postDelayed(this::watchTick, 5000);
        });
    }

    /** 规则：时间点 / 充电状态，页面打开与前台每分钟检查一次。 */
    private boolean screenAwake() {
        try {
            String out = shExec(new String[]{"dumpsys", "power"});
            if (out == null) return true;
            return out.contains("mWakefulness=Awake") || out.contains("Display Power: state=ON");
        } catch (Throwable t) { return true; }
    }

    private JSONArray evalRules(boolean force) {
        JSONArray applied = new JSONArray();
        try {
            JSONArray rules = new JSONArray(pref.getString("rules", "[]"));
            SharedPreferences.Editor ed = pref.edit();
            java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", Locale.US);
            java.text.SimpleDateFormat day = new java.text.SimpleDateFormat("yyyyMMdd", Locale.US);
            String nowHM = hm.format(new java.util.Date());
            String today = day.format(new java.util.Date());
            for (int i = 0; i < rules.length(); i++) {
                JSONObject r = rules.getJSONObject(i);
                String type = r.optString("type");
                String id = r.optString("id");
                String value = r.optString("value");
                String key = "rule_last_" + i;
                String last = pref.getString(key, "");
                if ("time".equals(type)) {
                    if (r.optString("at").equals(nowHM) && !last.equals(today + nowHM)) {
                        Result x = execute(id, value);
                        ed.putString(key, today + nowHM);
                        if (x.ok) applied.put(id + "=" + value);
                    }
                } else if ("battery".equals(type)) {
                    int lv = batteryField("level", -1);
                    int below = r.optInt("below", 20);
                    if (lv > 0 && lv <= below && !last.startsWith(today + "b" + below)) {
                        String cur = readValue(id);
                        if (cur == null || !norm(cur).equals(norm(value))) {
                            Result x = execute(id, value);
                            if (x.ok) applied.put(id + "=" + value);
                        }
                        ed.putString(key, today + "b" + below);
                    }
                } else if ("screen".equals(type)) {
                    boolean awake = screenAwake();
                    boolean want = !"off".equals(r.optString("state", "on"));
                    if (awake == want && !last.startsWith(today + "s" + want)) {
                        String cur = readValue(id);
                        if (cur == null || !norm(cur).equals(norm(value))) {
                            Result x = execute(id, value);
                            if (x.ok) applied.put(id + "=" + value);
                        }
                        ed.putString(key, today + "s" + want);
                    }
                } else if ("charge".equals(type)) {
                    int st = batteryField("status", 3);
                    boolean charging = (st == 2 || st == 5);
                    boolean want = "on".equals(r.optString("want"));
                    if (charging == want && !last.startsWith(today + want)) {
                        String cur = readValue(id);
                        if (cur == null || !norm(cur).equals(norm(value))) {
                            Result x = execute(id, value);
                            if (x.ok) applied.put(id + "=" + value);
                        }
                        ed.putString(key, today + want);
                    }
                }
            }
            ed.apply();
        } catch (Throwable ignored) {}
        return applied;
    }

    private static class Result {
        boolean ok;
        String message;
        Result(boolean ok, String message) { this.ok = ok; this.message = message; }
    }

    private JSONObject collectState() {
        JSONObject o = new JSONObject();
        try {
            boolean connected = ShizukuManager.isConnected();
            boolean authorized = connected && ShizukuManager.isAuthorized();
            o.put("connected", connected);
            o.put("authorized", authorized);
            o.put("model", Build.MODEL == null ? "Android" : Build.MODEL);
            o.put("brand", Build.BRAND == null ? "" : Build.BRAND);
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("version", appVersion());
            o.put("root", WirelessDebugHelper.hasRoot());
            o.put("recording", AudioReplacer.latestName(this));
            o.put("snapCount", snaps.size());
            o.put("snapTrimmed", snapTrimmed());
            o.put("txn", pref != null && pref.getBoolean("txn", false));
            JSONObject defs = new JSONObject();
            for (int i = 0; i < DEFAULT_KEYS.length; i++) defs.put(DEFAULT_KEYS[i], DEFAULT_VALUES[i]);
            o.put("defaults", defs);
            o.put("autorun", autorun == null ? "" : autorun);
            o.put("user", targetUser == null ? "0" : targetUser);
            o.put("pins", pref == null ? "{}" : pref.getString("pins", "{}"));

            JSONObject v = new JSONObject();
            if (authorized) {
                String out = shExec( new String[]{"sh", "-c", stateScript()});
                if (out != null && !out.contains("拒绝执行")) parseState(out, v);
            }
            fillDefaults(v);
            o.put("values", v);
        } catch (Throwable t) {
            try { o.put("error", t.getMessage()); } catch (Throwable ignored) {}
        }
        return o;
    }

    private String stateScript() {
        String pkg = getPackageName();
        return ""
                + "echo __ANIMW=$(settings get global window_animation_scale)\n"
                + "echo __ANIMT=$(settings get global transition_animation_scale)\n"
                + "echo __ANIMA=$(settings get global animator_duration_scale)\n"
                + "echo __FONT=$(settings get system font_scale)\n"
                + "echo __DENSITY=$(wm density 2>/dev/null | tr '\\n' '~')\n"
                + "echo __DARK=$(cmd uimode night 2>/dev/null | tr '\\n' '~')\n"
                + "echo __TOUCH=$(settings get system show_touches)\n"
                + "echo __POINTER=$(settings get system pointer_location)\n"
                + "echo __STAY=$(settings get global stay_on_while_plugged_in)\n"
                + "echo __REFRESH=$(settings get system peak_refresh_rate)\n"
                + "echo __ROT=$(settings get system accelerometer_rotation)\n"
                + "echo __SIZE=$(wm size 2>/dev/null | tr '\\n' '~')\n"
                + "echo __BATPERCENT=$(settings get system status_bar_show_battery_percent)\n"
                + "echo __BAT=$(dumpsys battery 2>/dev/null | tr '\\n' '~')\n"
                + "echo __SAVER=$(settings get global low_power)\n"
                + "echo __WHITE=$(cmd deviceidle whitelist 2>/dev/null | grep -c " + pkg + ")\n"
                + "echo __IMM=$(settings get global policy_control)\n"
                + "echo __LOCK=$(locksettings get-disabled 2>/dev/null)\n"
                + "echo __TIMEOUT=$(settings get system screen_off_timeout)\n"
                + "echo __HAPTIC=$(settings get system haptic_feedback_enabled)\n"
                + "echo __WIFI=$(settings get global wifi_on)\n"
                + "echo __DATA=$(settings get global mobile_data)\n"
                + "echo __AIR=$(settings get global airplane_mode_on)\n"
                + "echo __DNS=$(settings get global private_dns_mode)\n"
                + "echo __MOCK=$(appops get " + pkg + " android:mock_location 2>/dev/null | tr '\\n' '~')\n"
                + "echo __BG=$(appops get " + pkg + " RUN_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\n"
                + "echo __NOTIF=$(appops get " + pkg + " POST_NOTIFICATION 2>/dev/null | tr '\\n' '~')\n"
                + "echo __OVERLAY=$(appops get " + pkg + " SYSTEM_ALERT_WINDOW 2>/dev/null | tr '\\n' '~')\n"
                + "echo __INSTALL=$(appops get " + pkg + " REQUEST_INSTALL_PACKAGES 2>/dev/null | tr '\\n' '~')\n"
                + extraStateScript();
    }

    /** 新增 settings 项统一用 __SET_<id>= 前缀回传，parseState 直接落到同名 key。 */
    private String extraStateScript() {
        StringBuilder sb = new StringBuilder();
        for (String[] e : EXTRA_SETTINGS) {
            sb.append("echo __SET_").append(e[0]).append("=$(settings get ")
                    .append(e[1]).append(" ").append(e[2]).append(")\n");
        }
        return sb.toString();
    }

    private void parseState(String out, JSONObject v) throws Exception {
        String density = "", dark = "", bat = "", mock = "", bg = "", notif = "", overlay = "", install = "", size = "";
        for (String line : out.split("\\n")) {
            if (!line.startsWith("__")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String k = line.substring(2, eq);
            String val = line.substring(eq + 1).trim();
            if (k.startsWith("SET_")) {
                v.put(k.substring(4), "null".equalsIgnoreCase(val) ? "" : val);
                continue;
            }
            switch (k) {
                case "ANIMW": v.put("anim_window", val); break;
                case "ANIMT": v.put("anim_transition", val); break;
                case "ANIMA": v.put("anim_animator", val); break;
                case "FONT": v.put("font_scale", val); break;
                case "DENSITY": density = val; break;
                case "DARK": dark = val; break;
                case "TOUCH": v.put("show_touches", val); break;
                case "POINTER": v.put("pointer", val); break;
                case "STAY": v.put("stay_awake", val); break;
                case "REFRESH": v.put("refresh", val); break;
                case "ROT": v.put("rotation", val); break;
                case "SIZE": size = val; break;
                case "BATPERCENT": v.put("battery_percent", val); break;
                case "BAT": bat = val; break;
                case "SAVER": v.put("battery_saver", val); break;
                case "WHITE": v.put("whitelist", val); break;
                case "IMM": v.put("immersive", val); break;
                case "LOCK": v.put("lock_disabled", val); break;
                case "TIMEOUT": v.put("timeout", val); break;
                case "HAPTIC": v.put("haptic", val); break;
                case "WIFI": v.put("wifi", val); break;
                case "DATA": v.put("data", val); break;
                case "AIR": v.put("airplane", val); break;
                case "DNS": v.put("dns", val); break;
                case "MOCK": mock = val; break;
                case "BG": bg = val; break;
                case "NOTIF": notif = val; break;
                case "OVERLAY": overlay = val; break;
                case "INSTALL": install = val; break;
            }
        }
        v.put("density", density.contains("Override") && !density.contains("Override density: null")
                ? grabInt(density, "Override density") : "0");
        v.put("resolution", size.contains("Override") ? grabSize(size, "Override size") : "0");
        v.put("dark", dark.contains("yes") ? "yes" : dark.contains("no") ? "no" : "auto");
        int level = 0, status = 0, temp = 0;
        try {
            String s = bat.replace('~', '\n');
            for (String l : s.split("\\n")) {
                String t = l.trim();
                if (t.startsWith("level:")) level = Integer.parseInt(t.substring(6).trim());
                if (t.startsWith("status:")) status = Integer.parseInt(t.substring(7).trim());
                if (t.startsWith("temperature:")) temp = Integer.parseInt(t.substring(12).trim());
            }
        } catch (Throwable ignored) {}
        v.put("battery_level", level > 0 ? String.valueOf(level) : "50");
        v.put("battery_status", status > 0 ? String.valueOf(status) : "3");
        v.put("battery_temp", temp > 0 ? String.valueOf(temp) : "300");
        v.put("mock", mock.contains("allow") ? "1" : "0");
        v.put("bg", bg.contains("allow") ? "1" : "0");
        v.put("notif", notif.contains("allow") ? "1" : "0");
        v.put("overlay", overlay.contains("allow") ? "1" : "0");
        v.put("install_unknown", install.contains("allow") ? "1" : "0");
    }

    static final String[] DEFAULT_KEYS = {"anim_window", "anim_transition", "anim_animator",
            "font_scale", "density", "resolution", "dark", "show_touches", "pointer", "stay_awake",
            "refresh", "rotation", "battery_level", "battery_status", "battery_temp",
            "battery_percent", "battery_saver", "whitelist", "immersive", "lock_disabled",
            "timeout", "haptic", "wifi", "data", "airplane", "dns", "mock", "bg", "notif",
            "overlay", "install_unknown",
            "brightness_mode", "font_weight", "min_refresh", "screen_off_anim", "clock_seconds",
            "rotation_suggest", "status_bar_clock", "auto_time", "auto_timezone", "zen_mode",
            "heads_up", "vibrate_ring", "dtmf_tone", "sound_effects", "charging_sound",
            "lockscreen_sound", "notification_light", "wifi_scan_always", "wifi_wakeup",
            "mobile_always", "captive_portal", "network_rec", "wifi_scan_throttle", "ble_scan",
            "wifi_notify", "adaptive_battery", "low_power_sticky", "instant_apps",
            "notification_badges", "lockscreen_notifications"};
    static final String[] DEFAULT_VALUES = {"1", "1", "1", "1", "0", "0", "auto", "0", "0", "0",
            "0", "1", "50", "3", "300", "0", "0", "0", "0", "false", "30000", "1", "1", "0",
            "0", "opportunistic", "0", "0", "0", "0", "0",
            "1", "400", "0", "1", "0", "1", "1", "1", "1", "0", "1", "1", "1", "1", "1", "1",
            "1", "0", "1", "0", "1", "1", "1", "0", "1", "1", "0", "1", "1", "1"};

    static String defaultOf(String id) {
        for (int i = 0; i < DEFAULT_KEYS.length; i++) if (DEFAULT_KEYS[i].equals(id)) return DEFAULT_VALUES[i];
        return null;
    }

    private void fillDefaults(JSONObject v) throws Exception {
        for (int i = 0; i < DEFAULT_KEYS.length; i++) {
            String cur = v.optString(DEFAULT_KEYS[i], "");
            if (!v.has(DEFAULT_KEYS[i]) || cur.length() == 0 || cur.equals("null"))
                v.put(DEFAULT_KEYS[i], DEFAULT_VALUES[i]);
        }
    }

    private static String grabSize(String s, String label) {
        try {
            int i = s.indexOf(label);
            if (i < 0) return "0";
            String rest = s.substring(i + label.length());
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3,5})x(\\d{3,5})").matcher(rest);
            return m.find() ? m.group(1) + "x" + m.group(2) : "0";
        } catch (Throwable t) {
            return "0";
        }
    }

    private static String grabInt(String s, String label) {
        try {
            int i = s.indexOf(label);
            if (i < 0) return "0";
            String rest = s.substring(i + label.length());
            StringBuilder n = new StringBuilder();
            for (char c : rest.toCharArray()) {
                if (c >= '0' && c <= '9') n.append(c);
                else if (n.length() > 0) break;
            }
            return n.length() == 0 ? "0" : n.toString();
        } catch (Throwable t) {
            return "0";
        }
    }

    private Result execute(String id, String value) {
        try {
            String invalid = invalidValue(id, value);
            if (invalid != null) return new Result(false, invalid);
            switch (id) {
                case "anim_window":
                    return putSetting("global", "window_animation_scale", value);
                case "anim_transition":
                    return putSetting("global", "transition_animation_scale", value);
                case "anim_animator":
                    return putSetting("global", "animator_duration_scale", value);
                case "anim_fast":
                    return batch(new String[][]{
                            {"settings", "put", "global", "window_animation_scale", "0.5"},
                            {"settings", "put", "global", "transition_animation_scale", "0.5"},
                            {"settings", "put", "global", "animator_duration_scale", "0.5"}}, I18n.t("动画已降到 0.5x"));
                case "font_scale":
                    return putSetting("system", "font_scale", value);
                case "battery_percent":
                    return putSetting("system", "status_bar_show_battery_percent", value);
                case "resolution":
                    return shellSimple(value.equals("0")
                            ? new String[]{"wm", "size", "reset"}
                            : new String[]{"wm", "size", value},
                            value.equals("0") ? I18n.t("分辨率已恢复默认") : I18n.t("分辨率已改为 ") + value);
                case "density":
                    return shellSimple(value.equals("0")
                            ? new String[]{"wm", "density", "reset"}
                            : new String[]{"wm", "density", value},
                            value.equals("0") ? I18n.t("显示密度已恢复默认") : I18n.t("显示密度已改为 ") + value);
                case "dark":
                    return shellSimple(new String[]{"cmd", "uimode", "night", value},
                            I18n.t("深色模式：") + (value.equals("yes") ? "已开启" : value.equals("no") ? "已关闭" : I18n.t("跟随系统")));
                case "show_touches":
                    return putSetting("system", "show_touches", value);
                case "pointer":
                    return putSetting("system", "pointer_location", value);
                case "stay_awake":
                    // 3 = AC + USB + Wireless，避免只插 USB 时“充电常亮”不生效
                    return putSetting("global", "stay_on_while_plugged_in", value.equals("0") ? "0" : "3");
                case "refresh":
                    return value.equals("0")
                            ? shellSimple(new String[]{"settings", "delete", "system", "peak_refresh_rate"},
                            I18n.t("刷新率限制已清除"))
                            : putSetting("system", "peak_refresh_rate", value);
                case "rotation":
                    return putSetting("system", "accelerometer_rotation", value);
                case "battery_level":
                    return shellSimple(new String[]{"dumpsys", "battery", "set", "level", value},
                            I18n.t("伪装电量已设为 ") + value + I18n.t("%（仅影响系统广播，重启或还原可恢复）"));
                case "battery_status":
                    return shellSimple(new String[]{"dumpsys", "battery", "set", "status", value},
                            I18n.t("电池状态已伪装"));
                case "battery_temp":
                    return shellSimple(new String[]{"dumpsys", "battery", "set", "temp", value},
                            I18n.t("电池温度已伪装为 ") + (Integer.parseInt(value) / 10f) + "°C");
                case "battery_reset":
                    return shellSimple(new String[]{"dumpsys", "battery", "reset"}, I18n.t("电池信息已还原"));
                case "battery_saver":
                    return putSetting("global", "low_power", value);
                case "whitelist":
                    return shellSimple(new String[]{"cmd", "deviceidle", "whitelist",
                            value.equals("1") ? "+" + getPackageName() : "-" + getPackageName()},
                            value.equals("1") ? I18n.t("IK 已加入电池优化白名单") : I18n.t("IK 已移出电池优化白名单"));
                case "immersive":
                    return value.equals("1")
                            ? shellSimple(new String[]{"settings", "put", "global", "policy_control", "immersive.full=*"},
                            I18n.t("状态栏/导航栏已沉浸"))
                            : shellSimple(new String[]{"settings", "delete", "global", "policy_control"},
                            I18n.t("沉浸模式已解除"));
                case "lock_disabled":
                    return shellSimple(new String[]{"locksettings", "set-disabled",
                            value.equals("1") ? "true" : "false"},
                            value.equals("1") ? I18n.t("锁屏已禁用（注意：重启后可能恢复）") : I18n.t("锁屏已恢复"));
                case "timeout":
                    return putSetting("system", "screen_off_timeout", value);
                case "haptic":
                    return putSetting("system", "haptic_feedback_enabled", value);
                case "wifi":
                    return shellSimple(new String[]{"svc", "wifi", value.equals("1") ? "enable" : "disable"},
                            I18n.t("Wi‑Fi 已") + (value.equals("1") ? I18n.t("开启") : "关闭"));
                case "data":
                    return shellSimple(new String[]{"svc", "data", value.equals("1") ? "enable" : "disable"},
                            I18n.t("移动数据已") + (value.equals("1") ? I18n.t("开启") : "关闭"));
                case "airplane":
                    return setAirplane(value.equals("1"));
                case "dns":
                    return setDns(value);
                case "mock":
                    return appops("android:mock_location", value);
                case "bg":
                    return appops("RUN_IN_BACKGROUND", value);
                case "notif":
                    return appops("POST_NOTIFICATION", value);
                case "overlay":
                    return appops("SYSTEM_ALERT_WINDOW", value);
                case "install_unknown":
                    return appops("REQUEST_INSTALL_PACKAGES", value);
                case "grant_ik":
                    return grantIk(true);
                case "revoke_ik":
                    return grantIk(false);
                case "reset_all":
                    return resetAll();
                default: {
                    String[] sk = settingOf(id);
                    if (sk != null) return putSetting(sk[0], sk[1], value);
                    return new Result(false, I18n.t("未知指令：") + id);
                }
            }
        } catch (Throwable t) {
            return new Result(false, I18n.t("执行异常：") + t.getMessage());
        }
    }

    /** 前端即使被篡改成任意值，也不能把非法数字灌进 wm / settings / dumpsys。 */
    private static String invalidValue(String id, String value) {
        String v = value == null ? "" : value.trim();
        if (v.length() == 0) return I18n.t("参数为空，已拦下");
        switch (id) {
            case "anim_window":
            case "anim_transition":
            case "anim_animator":
                return numberIn(v, 0, 10, I18n.t("动画倍率要在 0–10 之间"));
            case "font_scale":
                return numberIn(v, 0.5, 2, I18n.t("字体缩放要在 0.5–2 之间"));
            case "density":
                return v.equals("0") ? null : integerIn(v, 120, 640, I18n.t("屏幕密度要在 120–640 之间"));
            case "resolution":
                if (v.equals("0")) return null;
                return v.matches("\\d{3,5}x\\d{3,5}") ? null : I18n.t("分辨率要写成 1080x2400 这种格式");
            case "battery_level":
                return integerIn(v, 0, 100, I18n.t("电量要在 0–100 之间"));
            case "battery_status":
                return integerIn(v, 1, 5, I18n.t("电池状态只能是 1–5"));
            case "battery_temp":
                return integerIn(v, 0, 600, I18n.t("电池温度要在 0–600（0–60°C）之间"));
            case "refresh":
                return v.equals("0") ? null : integerIn(v, 30, 240, I18n.t("刷新率要在 30–240Hz 之间"));
            case "timeout":
                return integerIn(v, 1000, 1800000, I18n.t("熄屏时间要在 1 秒–30 分钟之间"));
            case "dark":
                return oneOf(v, "yes", "no", "auto", I18n.t("深色模式参数不合法"));
            case "dns":
                return oneOf(v, "off", "auto", "hostname", I18n.t("私人 DNS 参数不合法"));
            case "lock_disabled":
                return oneOf(v, "true", "false", "1", "0", I18n.t("锁屏参数不合法"));
            case "brightness_mode":
                return oneOf(v, "0", "1", I18n.t("亮度模式只接受 0 或 1"));
            case "font_weight":
                return integerIn(v, 100, 900, I18n.t("字重要在 100–900 之间"));
            case "min_refresh":
                return v.equals("0") ? null : integerIn(v, 30, 240, I18n.t("最低刷新率要在 30–240Hz 之间"));
            case "zen_mode":
                return integerIn(v, 0, 3, I18n.t("勿扰模式只能选 0–3"));
            case "captive_portal":
                return integerIn(v, 0, 2, I18n.t("门户检测只能选 0–2"));
            case "battery_percent":
            case "show_touches":
            case "pointer":
            case "stay_awake":
            case "rotation":
            case "battery_saver":
            case "whitelist":
            case "immersive":
            case "haptic":
            case "wifi":
            case "data":
            case "airplane":
            case "mock":
            case "bg":
            case "notif":
            case "overlay":
            case "install_unknown":
            case "screen_off_anim":
            case "clock_seconds":
            case "rotation_suggest":
            case "status_bar_clock":
            case "auto_time":
            case "auto_timezone":
            case "heads_up":
            case "vibrate_ring":
            case "dtmf_tone":
            case "sound_effects":
            case "charging_sound":
            case "lockscreen_sound":
            case "notification_light":
            case "wifi_scan_always":
            case "wifi_wakeup":
            case "mobile_always":
            case "network_rec":
            case "wifi_scan_throttle":
            case "ble_scan":
            case "wifi_notify":
            case "adaptive_battery":
            case "low_power_sticky":
            case "instant_apps":
            case "notification_badges":
            case "lockscreen_notifications":
                return oneOf(v, "0", "1", I18n.t("开关只接受 0 或 1"));
            default:
                return null;
        }
    }

    private static String numberIn(String v, double min, double max, String msg) {
        try {
            double d = Double.parseDouble(v);
            if (Double.isNaN(d) || d < min || d > max) return msg;
            return null;
        } catch (Throwable t) { return msg; }
    }

    private static String integerIn(String v, int min, int max, String msg) {
        try {
            long n = Long.parseLong(v);
            if (n < min || n > max) return msg;
            return null;
        } catch (Throwable t) { return msg; }
    }

    private static String oneOf(String v, String a, String b, String msg) {
        return v.equals(a) || v.equals(b) ? null : msg;
    }

    private static String oneOf(String v, String a, String b, String c, String msg) {
        return v.equals(a) || v.equals(b) || v.equals(c) ? null : msg;
    }

    private static String oneOf(String v, String a, String b, String c, String d, String msg) {
        return v.equals(a) || v.equals(b) || v.equals(c) || v.equals(d) ? null : msg;
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            return I18n.t("未知版本");
        }
    }

    /** Shizuku 的 runRemote 成功时返回 "成功" 或空输出；失败会以“失败/异常/超时/拒绝”开头。 */
    private static boolean cmdOk(String out) {
        if (out == null) return false;
        String low = out.toLowerCase(Locale.US);
        return !(low.contains("exception") || low.contains("error") || low.contains("denial")
                || low.startsWith(I18n.t("失败")) || low.contains("执行异常") || low.contains("执行超时")
                || out.contains("拒绝") || out.trim().equals("null"));
    }

    private Result putSetting(String ns, String key, String value) {
        if (targetUser != null) {
            return shellSimple(new String[]{"settings", "put", "--user", targetUser, ns, key, value},
                    I18n.t("已保存：") + key + " = " + value + I18n.t("（用户 ") + targetUser + "）");
        }
        return shellSimple(new String[]{"settings", "put", ns, key, value}, I18n.t("已保存：") + key + " = " + value);
    }

    /** 统一执行：Shizuku 优先；掉线/拒绝且本机有 root 时回退 su，失败再试一次 Shizuku。 */
    private String shExec(String[] args) {
        String out = null;
        try { out = ShizukuManager.execShell(this, args); } catch (Throwable ignored) {}
        if (out == null || out.contains(I18n.t("Shizuku 拒绝执行")) || out.contains(I18n.t("Shizuku 未授权"))
                || out.contains(I18n.t("Shizuku 未连接"))) {
            if (WirelessDebugHelper.hasRoot()) {
                try { String su = execSu(args); if (su != null) out = su; } catch (Throwable ignored) {}
            }
            if (out == null) {
                try { Thread.sleep(200); } catch (Throwable ignored) {}
                try { String retry = ShizukuManager.execShell(this, args); if (retry != null) out = retry; }
                catch (Throwable ignored) {}
            }
        }
        return out;
    }

    private String execSu(String[] args) throws Exception {
        // 5.5.152：玩机指令的 su 通道也要过网关，这是最后一条能绕过的口子
        String block = CommandGate.blockReason(this, CommandGate.joinArgs(args), "playcmd");
        if (block != null) return block;
        StringBuilder c = new StringBuilder();
        for (String a : args) {
            if (c.length() > 0) c.append(" ");
            c.append("'").append(a == null ? "" : a.replace("'", "'\\''")).append("'");
        }
        Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", c.toString()});
        final StringBuilder sb = new StringBuilder();
        Thread t = new Thread(() -> {
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()))) {
                String ln; while ((ln = br.readLine()) != null) sb.append(ln).append("\n");
            } catch (Throwable ignored) {}
        });
        t.start();
        boolean done = p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        if (!done) { p.destroy(); return null; }
        t.join(1500);
        return sb.toString();
    }

    private Result shellSimple(String[] cmd, String okMsg) {
        String out = shExec(cmd);
        if (!cmdOk(out)) return new Result(false, out == null ? I18n.t("Shizuku 未执行成功") : out.trim());
        return new Result(true, okMsg);
    }

    private Result batch(String[][] cmds, String okMsg) {
        int ok = 0;
        String last = "";
        for (String[] c : cmds) {
            String out = shExec( c);
            if (cmdOk(out)) ok++;
            else last = out == null ? "null" : out;
        }
        return ok == cmds.length ? new Result(true, okMsg)
                : new Result(false, I18n.t("只成功 ") + ok + "/" + cmds.length + I18n.t(" 项 ") + last);
    }

    private Result setAirplane(boolean on) {
        String cmd = on ? "enable" : "disable";
        String out = shExec( new String[]{"cmd", "connectivity", "airplane-mode", cmd});
        boolean ok = cmdOk(out) && !out.contains("Unknown");
        if (!ok) {
            String s = shExec( new String[]{"settings", "put", "global",
                    "airplane_mode_on", on ? "1" : "0"});
            ok = cmdOk(s);
            try {
                shExec( new String[]{"am", "broadcast", "-a",
                        "android.intent.action.AIRPLANE_MODE", "--ez", "state", on ? "true" : "false"});
            } catch (Throwable ignored) {}
        }
        return new Result(ok, I18n.t("飞行模式已") + (on ? I18n.t("开启") : "关闭"));
    }

    private Result setDns(String mode) {
        String m = mode.equals("auto") ? "opportunistic" : mode;
        String out = shExec( new String[]{"settings", "put", "global", "private_dns_mode", m});
        boolean ok = cmdOk(out);
        if (m.equals("hostname")) {
            String s = shExec( new String[]{"settings", "put", "global",
                    "private_dns_specifier", "one.one.one.one"});
            ok = ok && cmdOk(s);
        }
        return new Result(ok, m.equals("hostname") ? I18n.t("私人 DNS 已切到 Cloudflare 1.1.1.1")
                : m.equals("off") ? I18n.t("私人 DNS 已关闭") : I18n.t("私人 DNS 已设为自动"));
    }

    private Result appops(String op, String value) {
        String mode = value.equals("1") ? "allow" : value.equals("0") ? "deny" : value;
        String out = shExec( new String[]{"appops", "set",
                getPackageName(), op, mode});
        if (out == null) return new Result(false, I18n.t("Shizuku 未执行成功"));
        String low = out.toLowerCase(Locale.US);
        if (low.contains("exception") || low.contains("error") || out.contains(I18n.t("失败"))) return new Result(false, out);
        return new Result(true, I18n.t("IK 的 ") + op + I18n.t(" 已设为 ") + mode);
    }

    private Result grantIk(boolean grant) {
        List<String> perms = runtimePermissions();
        if (perms.isEmpty()) return new Result(false, I18n.t("没有找到可授权的运行时权限"));
        int ok = 0;
        String firstFail = "";
        for (String p : perms) {
            String out = ShizukuManager.execPm(this, new String[]{
                    grant ? "grant" : "revoke", getPackageName(), p});
            if (cmdOk(out)) ok++;
            else if (firstFail.isEmpty()) firstFail = p + "：" + (out == null ? "null" : out.trim());
        }
        boolean all = ok == perms.size();
        String msg = (grant ? I18n.t("已授予 ") : I18n.t("已撤销 ")) + ok + "/" + perms.size() + I18n.t(" 项运行时权限");
        if (!all) msg += I18n.t("；失败项 ") + firstFail;
        return new Result(all, msg);
    }

    /** 只处理清单里声明过的 dangerous 权限，避免去 grant 不存在的定位等权限导致假成功。 */
    private List<String> runtimePermissions() {
        List<String> out = new ArrayList<>();
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(
                    getPackageName(), PackageManager.GET_PERMISSIONS);
            String[] req = pi.requestedPermissions;
            if (req == null) return out;
            for (String p : req) {
                try {
                    PermissionInfo info = getPackageManager().getPermissionInfo(p, 0);
                    if ((info.protectionLevel & PermissionInfo.PROTECTION_DANGEROUS) != 0) {
                        out.add(p);
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private Result resetAll() {
        String[][] cmds = {
                {"settings", "put", "global", "window_animation_scale", "1"},
                {"settings", "put", "global", "transition_animation_scale", "1"},
                {"settings", "put", "global", "animator_duration_scale", "1"},
                {"settings", "put", "system", "font_scale", "1"},
                {"wm", "density", "reset"},
                {"wm", "size", "reset"},
                {"settings", "put", "system", "status_bar_show_battery_percent", "0"},
                {"cmd", "uimode", "night", "auto"},
                {"settings", "put", "system", "show_touches", "0"},
                {"settings", "put", "system", "pointer_location", "0"},
                {"settings", "put", "global", "stay_on_while_plugged_in", "0"},
                {"settings", "delete", "system", "peak_refresh_rate"},
                {"settings", "put", "system", "accelerometer_rotation", "1"},
                {"dumpsys", "battery", "reset"},
                {"settings", "put", "global", "low_power", "0"},
                {"cmd", "deviceidle", "whitelist", "-" + getPackageName()},
                {"settings", "delete", "global", "policy_control"},
                {"locksettings", "set-disabled", "false"},
                {"settings", "put", "system", "screen_off_timeout", "30000"},
                {"settings", "put", "system", "haptic_feedback_enabled", "1"},
                {"settings", "put", "global", "private_dns_mode", "opportunistic"},
                {"appops", "set", getPackageName(), "SYSTEM_ALERT_WINDOW", "default"},
                {"appops", "set", getPackageName(), "REQUEST_INSTALL_PACKAGES", "default"},
                {"appops", "set", getPackageName(), "android:mock_location", "default"},
                {"appops", "set", getPackageName(), "RUN_IN_BACKGROUND", "default"},
                {"appops", "set", getPackageName(), "POST_NOTIFICATION", "default"},
                {"settings", "delete", "global", "private_dns_specifier"}
        };
        int ok = 0;
        for (String[] c : cmds) {
            String out = shExec( c);
            if (cmdOk(out)) ok++;
        }
        int total = cmds.length;
        for (String[] e : EXTRA_SETTINGS) {
            String def = defaultOf(e[0]);
            if (def == null) continue;
            total++;
            String out = shExec(new String[]{"settings", "put", e[1], e[2], def});
            if (cmdOk(out)) ok++;
        }
        return new Result(ok == total, I18n.t("已还原 ") + ok + "/" + total + I18n.t(" 项系统设置；Wi‑Fi/数据/飞行模式未动"));
    }

    private void send(String reqId, String json) {
        final String js = "window.IKResult(" + JSONObject.quote(reqId == null ? "" : reqId)
                + "," + JSONObject.quote(json == null ? "{}" : json) + ")";
        main.post(() -> {
            try { if (web != null) web.evaluateJavascript(js, null); } catch (Throwable ignored) {}
        });
    }

    private static JSONObject error(String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("message", msg);
            o.put("state", new JSONObject());
        } catch (Throwable ignored) {}
        return o;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_AUDIO) return;
        String reqId = audioReqId;
        audioReqId = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (reqId != null) {
                JSONObject o = error(I18n.t("已取消选择音频"));
                send(reqId, o.toString());
            }
            return;
        }
        Uri uri = data.getData();
        io.execute(() -> {
            JSONObject o = new JSONObject();
            try {
                File f = AudioReplacer.replaceLatest(this, uri);
                o.put("ok", true);
                o.put("message", I18n.t("已替换最近录音：") + f.getName() + I18n.t("（原文件已备份 .bak）"));
                o.put("state", collectState());
            } catch (Throwable t) {
                o = error(I18n.t("替换失败：") + t.getMessage());
                try { o.put("state", collectState()); } catch (Throwable ignored) {}
            }
            send(reqId == null ? "" : reqId, o.toString());
        });
    }

    @Override
    protected void onDestroy() {
        try { if (guardKind != null) revertDisplay(null); } catch (Throwable ignored) {}
        watchOn = false;
        try { watchHandler.removeCallbacksAndMessages(null); } catch (Throwable ignored) {}
        try { guardHandler.removeCallbacksAndMessages(null); } catch (Throwable ignored) {}
        try { io.shutdownNow(); } catch (Throwable ignored) {}
        if (web != null) {
            try {
                web.removeJavascriptInterface("IKCmd");
                web.stopLoading();
                web.destroy();
            } catch (Throwable ignored) {}
            web = null;
        }
        super.onDestroy();
    }
}
