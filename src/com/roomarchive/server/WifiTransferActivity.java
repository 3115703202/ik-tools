package com.roomarchive.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.File;
import java.util.Locale;

/** 局域网传文件：PIN、二维码、mDNS、多目录、进度与客户端数 */
public class WifiTransferActivity extends BaseActivity {

    private TextView urlText, stateText, logText, actionBtn, pinText, clientText, progressText;
    private ImageView qrView;
    private LinearLayout logBox;
    private TransferServer server;
    private static final int REQ_PICK = 1001;
    private volatile boolean destroyed = false;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String pin = "";
    private boolean autoStop = true;
    private long lastActive = System.currentTimeMillis();
    private String shareDir = I18n.t(getApplicationContext(), "传文件");
    private NsdManager.RegistrationListener nsdListener;
    private WifiManager.MulticastLock multicastLock;
    private boolean timerStarted;

    @Override
    protected void onCreate(Bundle b) {
        try {
            onCreateSafe(b);
        } catch (Throwable t) {
            Log.e("IKLanTransfer", "onCreate failed", t);
            showFatalUi(I18n.t(getApplicationContext(), "页面初始化失败"), t);
        }
    }

    private void onCreateSafe(Bundle b) {
        super.onCreate(b);
        pin = getSharedPreferences("ik_lan", MODE_PRIVATE).getString("pin", "");
        if (pin == null) pin = "";
        autoStop = getSharedPreferences("ik_lan", MODE_PRIVATE).getBoolean("auto_stop", true);
        shareDir = getSharedPreferences("ik_lan", MODE_PRIVATE).getString("dir", I18n.t(getApplicationContext(), "传文件"));
        if (shareDir == null || shareDir.trim().isEmpty()) shareDir = I18n.t(getApplicationContext(), "传文件");

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(18), dp(24), dp(18), dp(26));
        sv.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t(getApplicationContext(), "局域网传文件"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(I18n.t(getApplicationContext(), "同一 Wi-Fi · 扫码即传 · 不走流量 · 支持断点续传"));
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(Tools.liquidGlassCard(this, 22));
        Tools.setElevation(card, 10);

        stateText = new TextView(this);
        stateText.setText(I18n.t(getApplicationContext(), "未启动"));
        stateText.setTextSize(12);
        stateText.setTextColor(Tools.subTextColor(this));
        card.addView(stateText);

        urlText = new TextView(this);
        urlText.setText("http://" + TransferServer.localIp() + ":8088");
        urlText.setTextSize(18);
        urlText.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        urlText.setTextColor(Tools.accentColor(this));
        urlText.setPadding(0, dp(6), 0, dp(8));
        card.addView(urlText);

        qrView = new ImageView(this);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(150), dp(150));
        qlp.gravity = Gravity.CENTER_HORIZONTAL;
        qlp.bottomMargin = dp(8);
        qrView.setLayoutParams(qlp);
        qrView.setBackgroundColor(Color.WHITE);
        qrView.setPadding(dp(8), dp(8), dp(8), dp(8));
        qrView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrView.setVisibility(android.view.View.GONE);
        card.addView(qrView);

        pinText = new TextView(this);
        pinText.setTextSize(12);
        pinText.setTextColor(Tools.textColor(this));
        pinText.setGravity(Gravity.CENTER);
        pinText.setPadding(0, 0, 0, dp(6));
        card.addView(pinText);

        clientText = new TextView(this);
        clientText.setTextSize(11);
        clientText.setTextColor(Tools.subTextColor(this));
        clientText.setGravity(Gravity.CENTER);
        clientText.setPadding(0, 0, 0, dp(6));
        card.addView(clientText);

        progressText = new TextView(this);
        progressText.setTextSize(11);
        progressText.setTextColor(Tools.accentColor(this));
        progressText.setGravity(Gravity.CENTER);
        progressText.setPadding(0, 0, 0, dp(8));
        card.addView(progressText);

        actionBtn = new TextView(this);
        actionBtn.setText(I18n.t(getApplicationContext(), "启动服务"));
        actionBtn.setGravity(Gravity.CENTER);
        actionBtn.setTextSize(15);
        actionBtn.setTextColor(0xFFFFFFFF);
        actionBtn.setBackground(Tools.pillButton(this, 48, true));
        actionBtn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        actionBtn.setOnClickListener(v -> toggle());
        card.addView(actionBtn);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1 = new LinearLayout.LayoutParams(-1, -2);
        r1.topMargin = dp(10);
        card.addView(row1, r1);
        row1.addView(smallBtn(I18n.t(getApplicationContext(), "选文件"), () -> pickFiles()), weight());
        row1.addView(smallBtn(I18n.t(getApplicationContext(), "复制地址"), () -> copyUrl()), weight());
        row1.addView(smallBtn(I18n.t(getApplicationContext(), "分享链接"), () -> shareUrl()), weight());

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(-1, -2);
        r2.topMargin = dp(8);
        card.addView(row2, r2);
        row2.addView(smallBtn(I18n.t(getApplicationContext(), "设置 PIN"), () -> editPin()), weight());
        row2.addView(smallBtn(I18n.t(getApplicationContext(), "共享目录"), () -> chooseDir()), weight());
        row2.addView(smallBtn(autoStop ? I18n.t(getApplicationContext(), "自动关闭 开") : I18n.t(getApplicationContext(), "自动关闭 关"), () -> toggleAutoStop()), weight());

        root.addView(card);

        TextView tip = new TextView(this);
        tip.setText(I18n.t(getApplicationContext(), "· 电脑/平板连同一 Wi-Fi，浏览器打开地址或直接扫码\n")
                + I18n.t(getApplicationContext(), "· 网页支持拖拽上传、多选打包下载、新建目录、重命名、删除\n")
                + I18n.t(getApplicationContext(), "· 下载支持断点续传，手机端能看到实时进度与连接设备数\n")
                + I18n.t(getApplicationContext(), "· 共享目录：") + new File(FileStore.outDir(this), shareDir).getAbsolutePath());
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setLineSpacing(dp(5), 1f);
        tip.setPadding(dp(14), dp(12), dp(14), dp(12));
        tip.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(14);
        root.addView(tip, tp);

        logBox = new LinearLayout(this);
        logBox.setOrientation(LinearLayout.VERTICAL);
        logBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        logBox.setBackground(Tools.liquidGlassCard(this, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        root.addView(logBox, lp);

        logText = new TextView(this);
        logText.setTextSize(11);
        logText.setTextColor(Tools.subTextColor(this));
        logBox.addView(logText);

        setContentView(sv);
        refreshPin();
        refreshQr();
    }

    /**
     * 极简兜底页：即使本机 ROM 在液态玻璃/二维码/大图这些可选 UI 上抛异常，
     * 也先把页面留在前台并显示原因，而不是直接闪退。
     */
    private void showFatalUi(String where, Throwable t) {
        try {
            String msg = where + "\n\n" + messageOf(t)
                    + I18n.t(getApplicationContext(), "\n\n可先返回重进；若仍闪退，请到「我的 → 关于 → 分享诊断」把最近日志发来。");
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(24), dp(48), dp(24), dp(24));
            box.setBackgroundColor(0xFF101826);
            TextView title = new TextView(this);
            title.setText(I18n.t(getApplicationContext(), "局域网传文件"));
            title.setTextSize(22);
            title.setTextColor(0xFFFFFFFF);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            box.addView(title);
            TextView body = new TextView(this);
            body.setText(msg);
            body.setTextSize(13);
            body.setTextColor(0xFFB7C4D8);
            body.setLineSpacing(dp(4), 1f);
            body.setPadding(0, dp(16), 0, dp(20));
            box.addView(body);
            TextView back = new TextView(this);
            back.setText(I18n.t(getApplicationContext(), "返回"));
            back.setGravity(Gravity.CENTER);
            back.setTextSize(15);
            back.setTextColor(0xFFFFFFFF);
            back.setBackgroundColor(0xFF2563EB);
            back.setOnClickListener(v -> finish());
            box.addView(back, new LinearLayout.LayoutParams(-1, dp(46)));
            setContentView(box);
        } catch (Throwable ignored) {
            // 兜底页本身都失败时只能结束页面，至少不让进程崩。
            finish();
        }
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        return lp;
    }

    private TextView smallBtn(String text, Runnable r) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(12);
        t.setTextColor(Tools.accentColor(this));
        t.setBackground(Tools.pillButton(this, 38, false));
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private void toggle() {
        try {
            if (server != null && server.isRunning()) {
                stopAll();
                return;
            }
            lastActive = System.currentTimeMillis();
            actionBtn.setEnabled(false);
            actionBtn.setText(I18n.t(getApplicationContext(), "正在启动…"));
            stateText.setText(I18n.t(getApplicationContext(), "正在申请端口并启动 HTTP 服务…"));
            new Thread(() -> {
                TransferServer s = null;
                try {
                    // 目录准备也可能扫描/迁移文件，放后台，避免主线程被拖死或抛异常闪退
                    File dir = new File(FileStore.outDir(this), shareDir);
                    if (!dir.exists()) dir.mkdirs();
                    s = new TransferServer(dir, 8088, pin, new TransferServer.Listener() {
                        @Override public void onLog(String line) {
                            lastActive = System.currentTimeMillis();
                            ui.post(() -> { if (!destroyed) appendLog(line); });
                        }

                        @Override public void onProgress(String name, long done, long total) {
                            lastActive = System.currentTimeMillis();
                            ui.post(() -> { if (!destroyed) progressText.setText(String.format(Locale.US,
                                    I18n.t(getApplicationContext(), "正在接收 %s · %.1f MB"), name, done / 1e6)); });
                        }

                        @Override public void onClients(int count) {
                            lastActive = System.currentTimeMillis();
                            ui.post(() -> { if (!destroyed) clientText.setText(count > 0
                                    ? I18n.t(getApplicationContext(), "在线设备 ") + count + I18n.t(getApplicationContext(), " 台") : I18n.t(getApplicationContext(), "暂无设备连接")); });
                        }
                    });
                    s.start();
                    String ip = TransferServer.localIp();
                    if (ip == null || ip.isEmpty() || ip.startsWith("0.0.0.0") || ip.startsWith("127.")) {
                        throw new java.io.IOException(I18n.t(getApplicationContext(), "没有检测到局域网 IP，请先连接同一 Wi-Fi"));
                    }
                    final int realPort = s.getPort();
                    final String finalIp = ip;
                    final TransferServer started = s;
                    ui.post(() -> {
                        try {
                            if (destroyed) {
                                started.stop();
                                return;
                            }
                            server = started;
                            urlText.setText("http://" + finalIp + ":" + realPort);
                            urlText.setTextColor(Tools.accentColor(this));
                            qrView.setVisibility(android.view.View.VISIBLE);
                            refreshQr();
                            stateText.setText(I18n.t(getApplicationContext(), "运行中 · 端口 ") + realPort + " · " + shareDir);
                            actionBtn.setEnabled(true);
                            actionBtn.setText(I18n.t(getApplicationContext(), "停止服务"));
                            actionBtn.setBackground(Tools.pillButton(this, 48, false));
                            // 部分 ROM 的 NSD / 通知接口会在启动瞬间把进程带崩；
                            // 这两项都不是传文件的必需能力，默认关闭，先保证启动稳定。
                            // 需要局域网发现时再单独打开。
                            startTimer();
                            logText.setText("");
                            appendLog(I18n.t(getApplicationContext(), "已启动 http://") + finalIp + ":" + realPort);
                            toast(I18n.t(getApplicationContext(), "已启动，浏览器打开 ") + urlText.getText());
                        } catch (Throwable t) {
                            try { started.stop(); } catch (Throwable ignored) {}
                            failStart(I18n.t(getApplicationContext(), "启动后刷新界面失败：") + messageOf(t));
                        }
                    });
                } catch (Throwable t) {
                    try { if (s != null) s.stop(); } catch (Throwable ignored) {}
                    String msg = messageOf(t);
                    ui.post(() -> { if (!destroyed) failStart(msg); });
                }
            }, "ik-transfer-start").start();
        } catch (Throwable t) {
            failStart(I18n.t(getApplicationContext(), "启动服务失败：") + messageOf(t));
        }
    }

    private void failStart(String msg) {
        server = null;
        actionBtn.setEnabled(true);
        actionBtn.setText(I18n.t(getApplicationContext(), "启动服务"));
        actionBtn.setBackground(Tools.pillButton(this, 48, true));
        stateText.setText(I18n.t(getApplicationContext(), "启动失败"));
        urlText.setTextColor(Tools.subTextColor(this));
        qrView.setVisibility(android.view.View.GONE);
        appendLog(I18n.t(getApplicationContext(), "启动失败：") + msg);
        toast(I18n.t(getApplicationContext(), "启动失败：") + msg);
    }

    private static String messageOf(Throwable t) {
        if (t == null) return I18n.t("未知错误");
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private void stopAll() {
        if (server != null) {
            server.stop();
            server = null;
        }
        stopNotification();
        unregisterNsd();
        stateText.setText(I18n.t(getApplicationContext(), "已停止"));
        actionBtn.setText(I18n.t(getApplicationContext(), "启动服务"));
        actionBtn.setBackground(Tools.pillButton(this, 48, true));
        urlText.setTextColor(Tools.subTextColor(this));
        qrView.setVisibility(android.view.View.GONE);
        progressText.setText("");
        clientText.setText("");
    }

    private void startTimer() {
        if (timerStarted) return;
        timerStarted = true;
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                if (server != null && server.isRunning() && autoStop
                        && server.clientCount() == 0
                        && System.currentTimeMillis() - lastActive > 10 * 60 * 1000L) {
                    appendLog(I18n.t(getApplicationContext(), "10 分钟无传输，已自动关闭服务"));
                    stopAll();
                }
                if (!destroyed) ui.postDelayed(this, 30000);
            }
        }, 30000);
    }

    // ---------- PIN / 二维码 ----------

    private void refreshPin() {
        pinText.setText(pin.isEmpty() ? I18n.t(getApplicationContext(), "PIN 未开启 · 点击“设置 PIN”可加锁") : I18n.t(getApplicationContext(), "访问 PIN：") + pin);
    }

    private void refreshQr() {
        if (server == null || !server.isRunning()) return;
        String url = urlText.getText().toString() + (pin.isEmpty() ? "" : "/?pin=" + pin);
        if (url.contains("0.0.0.0") || url.contains("127.")) return;
        Bitmap bm = qr(url, 600);
        if (bm != null) qrView.setImageBitmap(bm);
    }

    private Bitmap qr(String text, int size) {
        try {
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    px[y * size + x] = m.get(x, y) ? Color.rgb(8, 14, 24) : Color.WHITE;
                }
            }
            Bitmap bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bm.setPixels(px, 0, size, 0, 0, size, size);
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    private void editPin() {
        final EditText et = new EditText(this);
        et.setText(pin);
        et.setHint(I18n.t(getApplicationContext(), "4 位数字，留空关闭 PIN"));
        et.setTextColor(Tools.textColor(this));
        new android.app.AlertDialog.Builder(this).setTitle(I18n.t(getApplicationContext(), "访问 PIN"))
                .setMessage(I18n.t(getApplicationContext(), "开启后，电脑浏览器需要输入 PIN 才能看文件"))
                .setView(et)
                .setPositiveButton(I18n.t(getApplicationContext(), "保存"), (d, w) -> {
                    String v = et.getText().toString().trim();
                    if (!v.isEmpty() && !v.matches("\\d{4}")) { toast(I18n.t(getApplicationContext(), "请输入 4 位数字")); return; }
                    pin = v;
                    getSharedPreferences("ik_lan", MODE_PRIVATE).edit().putString("pin", pin).apply();
                    refreshPin();
                    refreshQr();
                    if (server != null && server.isRunning()) {
                        appendLog(I18n.t(getApplicationContext(), "PIN 已更新，重启后生效"));
                        toast(I18n.t(getApplicationContext(), "重启服务后生效"));
                    }
                })
                .setNegativeButton(I18n.t(getApplicationContext(), "取消"), null).show();
    }

    private void chooseDir() {
        final String[] dirs = {I18n.t(getApplicationContext(), "传文件"), I18n.t(getApplicationContext(), "下载"), "models", I18n.t(getApplicationContext(), "相机")};
        int checked = 0;
        for (int i = 0; i < dirs.length; i++) if (dirs[i].equals(shareDir)) checked = i;
        new android.app.AlertDialog.Builder(this).setTitle(I18n.t(getApplicationContext(), "共享目录"))
                .setSingleChoiceItems(dirs, checked, (d, w) -> {
                    shareDir = dirs[w];
                    getSharedPreferences("ik_lan", MODE_PRIVATE).edit().putString("dir", shareDir).apply();
                    d.dismiss();
                    if (server != null && server.isRunning()) {
                        toast(I18n.t(getApplicationContext(), "重启服务后生效"));
                    }
                }).show();
    }

    private void toggleAutoStop() {
        autoStop = !autoStop;
        getSharedPreferences("ik_lan", MODE_PRIVATE).edit().putBoolean("auto_stop", autoStop).apply();
        recreate();
    }

    // ---------- 通知 / mDNS ----------

    private void startNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("ik_lan", I18n.t(getApplicationContext(), "局域网传输"),
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, "ik_lan") : new Notification.Builder(this);
            Intent i = new Intent(this, WifiTransferActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 2, i,
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(I18n.t(getApplicationContext(), "局域网传文件运行中"))
                    .setContentText(urlText.getText())
                    .setContentIntent(pi)
                    .setOngoing(true);
            nm.notify(0xAA02, b.build());
        } catch (Throwable ignored) {}
    }

    private void stopNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(0xAA02);
        } catch (Throwable ignored) {}
    }

    private void registerNsd(int port) {
        try {
            unregisterNsd();
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(I18n.t(getApplicationContext(), "IK工具箱"));
            info.setServiceType("_http._tcp.");
            info.setPort(port);
            NsdManager mgr = (NsdManager) getSystemService(Context.NSD_SERVICE);
            if (mgr == null) return;
            nsdListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo i) {
                    // mDNS 回调可能是系统线程，不能直接碰 View
                    ui.post(() -> { if (!destroyed) appendLog(I18n.t(getApplicationContext(), "已在局域网广播：") + i.getServiceName()); });
                }
                @Override public void onRegistrationFailed(NsdServiceInfo i, int e) {}
                @Override public void onServiceUnregistered(NsdServiceInfo i) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo i, int e) {}
            };
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, nsdListener);
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("ik_lan");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private void unregisterNsd() {
        try {
            NsdManager mgr = (NsdManager) getSystemService(Context.NSD_SERVICE);
            if (mgr != null && nsdListener != null) mgr.unregisterService(nsdListener);
        } catch (Throwable ignored) {}
        nsdListener = null;
        try {
            if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        } catch (Throwable ignored) {}
        multicastLock = null;
    }

    // ---------- 选文件 / 分享 ----------

    private void pickFiles() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "打不开文件选择器：") + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        java.util.List<Uri> uris = new java.util.ArrayList<>();
        if (data.getClipData() != null) {
            ClipData cd = data.getClipData();
            for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        final File dir = new File(FileStore.outDir(this), shareDir);
        dir.mkdirs();
        new Thread(() -> {
            int ok = 0;
            for (Uri u : uris) {
                try {
                    String name = null;
                    try (Cursor cur = getContentResolver().query(u,
                            new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cur != null && cur.moveToFirst()) name = cur.getString(0);
                    }
                    name = safeName(name);
                    File out = new File(dir, name);
                    if (out.exists()) {
                        String base = name, ext = "";
                        int dot = name.lastIndexOf('.');
                        if (dot > 0) { base = name.substring(0, dot); ext = name.substring(dot); }
                        out = new File(dir, base + "_" + System.currentTimeMillis() + ext);
                    }
                    try (java.io.InputStream in = getContentResolver().openInputStream(u);
                         java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                        if (in == null) throw new java.io.IOException(I18n.t(getApplicationContext(), "无法读取所选文件"));
                        byte[] buf = new byte[32768];
                        int r;
                        while ((r = in.read(buf)) > 0) fos.write(buf, 0, r);
                    }
                    ok++;
                } catch (Throwable ignored) {
                }
            }
            final int okk = ok;
            ui.post(() -> {
                if (destroyed) return;
                appendLog(I18n.t(getApplicationContext(), "已放入共享 ") + okk + "/" + uris.size() + I18n.t(getApplicationContext(), " 个文件"));
                toast(I18n.t(getApplicationContext(), "已放入 ") + okk + I18n.t(getApplicationContext(), " 个文件，浏览器刷新就能看到"));
            });
        }, "wifi-transfer-import").start();
    }

    private void copyUrl() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            String u = urlText.getText().toString();
            if (!pin.isEmpty()) u += "/?pin=" + pin;
            cm.setPrimaryClip(ClipData.newPlainText("url", u));
            toast(I18n.t(getApplicationContext(), "地址已复制"));
        } catch (Throwable ignored) {}
    }

    private void shareUrl() {
        try {
            String u = urlText.getText().toString();
            if (!pin.isEmpty()) u += "/?pin=" + pin;
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, I18n.t(getApplicationContext(), "IK工具箱 局域网传文件：") + u);
            startActivity(Intent.createChooser(i, I18n.t(getApplicationContext(), "分享地址")));
        } catch (Throwable t) {
            toast(I18n.t(getApplicationContext(), "分享失败"));
        }
    }

    private static String safeName(String raw) {
        String n = raw == null ? "" : raw.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        n = n.replace("\r", "").replace("\n", "").trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            n = "文件_" + System.currentTimeMillis();
        }
        return n;
    }

    private void appendLog(String s) {
        String cur = logText.getText().toString();
        String all = s + "\n" + cur;
        if (all.length() > 1500) all = all.substring(0, 1500);
        logText.setText(all);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        ui.removeCallbacksAndMessages(null);
        if (server != null) server.stop();
        server = null;
        stopNotification();
        unregisterNsd();
        super.onDestroy();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
