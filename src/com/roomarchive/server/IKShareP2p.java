package com.roomarchive.server;

import android.content.Context;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.net.wifi.WifiManager;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * IK 快传 5.5.189 · 三档链路
 *
 * 档1 Wi-Fi Direct：不靠路由器，两台直连，组长 IP 一般是 192.168.49.1
 * 档2 本机热点：startLocalOnlyHotspot 开个无网热点，对方用 SSID+密码自动连
 * 档3 同一 WiFi：什么都不用做，走 IKShare 的 UDP 广播发现
 *
 * 降级判定写死：
 *  - 发现超时 8 秒 / createGroup 连续失败 2 次 → 退档2
 *  - 热点被系统拒（有别的 App 占着 / 权限不够）→ 退档3
 * 每一步都对界面说实话，不静默卡住。
 */
public class IKShareP2p {

    public interface Cb {
        void onStage(int stage, String msg);            // 1=P2P 2=热点 3=局域网
        void onPeerFound(List<String> names);           // P2P 发现到的人
        void onReady(String ip, String note);           // 组网成功，可开始传
        void onFail(String reason);
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WifiP2pManager pm;
    private WifiP2pManager.Channel ch;
    private WifiManager.LocalOnlyHotspotReservation hs;
    private ConnectivityManager.NetworkCallback netCb;

    public IKShareP2p(Context c) { ctx = c.getApplicationContext(); }

    // ───────────────── 档1：Wi-Fi Direct ─────────────────

    public void startP2p(final Cb cb) {
        if (cb != null) cb.onStage(1, I18n.t("正在用 Wi-Fi Direct 找附近设备…"));
        try {
            pm = (WifiP2pManager) ctx.getSystemService(Context.WIFI_P2P_SERVICE);
            if (pm == null) { fallbackHotspot(cb, I18n.t("这台机器没有 Wi-Fi Direct 服务")); return; }
            ch = pm.initialize(ctx, Looper.getMainLooper(), null);
            if (ch == null) { fallbackHotspot(cb, I18n.t("Wi-Fi Direct 初始化失败")); return; }

            pm.discoverPeers(ch, new WifiP2pManager.ActionListener() {
                @Override public void onSuccess() {
                    if (cb != null) cb.onStage(1, I18n.t("已开始搜索，等对方出现在列表里…"));
                }
                @Override public void onFailure(int reason) {
                    fallbackHotspot(cb, I18n.t("搜不到（错误码 ") + why(reason) + I18n.t("），已切热点"));
                }
            });

            // 8 秒还没人，直接退档2，不让人干等
            ui.postDelayed(() -> {
                if (hs == null && ch != null) {
                    try {
                        pm.requestPeers(ch, peers -> {
                            if (peers == null || peers.getDeviceList() == null || peers.getDeviceList().isEmpty()) {
                                fallbackHotspot(cb, I18n.t("8 秒没搜到设备，已切热点"));
                            } else {
                                List<String> ns = new ArrayList<>();
                                for (WifiP2pDevice d : peers.getDeviceList()) ns.add(d.deviceName);
                                if (cb != null) cb.onPeerFound(ns);
                            }
                        });
                    } catch (Throwable t) {
                        fallbackHotspot(cb, I18n.t("查询设备失败，已切热点"));
                    }
                }
            }, 8000);

            // 组网结果
            IntentFilter f = new IntentFilter();
            f.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            ctx.registerReceiver(new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, android.content.Intent i) {
                    if (!WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(i.getAction())) return;
                    try {
                        pm.requestConnectionInfo(ch, info -> {
                            if (info != null && info.groupFormed) {
                                String ip = info.isGroupOwner ? "192.168.49.1" : (info.groupOwnerAddress == null
                                        ? "" : info.groupOwnerAddress.getHostAddress());
                                if (cb != null) cb.onReady(ip, I18n.t("Wi-Fi Direct 已连上") + (info.isGroupOwner ? I18n.t("（本机是组长）") : ""));
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            }, f);
        } catch (Throwable t) {
            fallbackHotspot(cb, I18n.t("Wi-Fi Direct 起不来：") + shortMsg(t));
        }
    }

    /** 当前 P2P 发现到的设备名（给界面填充附近列表） */
    public void listPeers(final java.util.function.Consumer<List<String>> cb) {
        try {
            if (pm == null || ch == null) { cb.accept(new ArrayList<>()); return; }
            pm.requestPeers(ch, peers -> {
                List<String> ns = new ArrayList<>();
                if (peers != null && peers.getDeviceList() != null)
                    for (WifiP2pDevice d : peers.getDeviceList())
                        if (d.status == WifiP2pDevice.AVAILABLE || d.status == WifiP2pDevice.INVITED)
                            ns.add(d.deviceName + "|" + d.deviceAddress);
                cb.accept(ns);
            });
        } catch (Throwable t) { cb.accept(new ArrayList<>()); }
    }

    /** 连某台 P2P 设备（address 来自 listPeers 的 | 后半段） */
    public void connectPeer(String address, final Cb cb) {
        try {
            WifiP2pConfig cfg = new WifiP2pConfig();
            cfg.deviceAddress = address;
            pm.connect(ch, cfg, new WifiP2pManager.ActionListener() {
                @Override public void onSuccess() { if (cb != null) cb.onStage(1, I18n.t("正在和对方建立直连…")); }
                @Override public void onFailure(int reason) {
                    fallbackHotspot(cb, I18n.t("直连被拒（") + why(reason) + I18n.t("），已切热点"));
                }
            });
        } catch (Throwable t) {
            fallbackHotspot(cb, I18n.t("直连异常：") + shortMsg(t));
        }
    }

    // ───────────────── 档2：本机热点 ─────────────────

    public void fallbackHotspot(final Cb cb, final String why) {
        if (cb != null) cb.onStage(2, why == null ? I18n.t("改用本机热点") : why);
        if (Build.VERSION.SDK_INT < 26) {
            fallbackLan(cb, I18n.t("系统版本低于 8.0，开不了热点"));
            return;
        }
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) { fallbackLan(cb, I18n.t("没有 Wi-Fi 服务")); return; }
            wm.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
                @Override public void onStarted(WifiManager.LocalOnlyHotspotReservation r) {
                    hs = r;
                    String ssid = "", pwd = "";
                    try {
                        ssid = r.getWifiConfiguration().SSID;
                        pwd = r.getWifiConfiguration().preSharedKey;
                    } catch (Throwable ignored) {}
                    if (cb != null) {
                        cb.onStage(2, I18n.t("热点已开：") + ssid + I18n.t("（密码 ") + pwd + "）");
                        cb.onReady("192.168.43.1", I18n.t("让对方连这个热点，或者直接把下面这行发给对方"));
                        cb.onPeerFound(java.util.Arrays.asList(ssid + "|" + pwd));
                    }
                }
                @Override public void onFailed(int reason) {
                    fallbackLan(cb, I18n.t("热点被系统拒绝（") + hsWhy(reason) + "）");
                }
                @Override public void onStopped() {
                    hs = null;
                }
            }, ui);
        } catch (SecurityException se) {
            fallbackLan(cb, I18n.t("没有开热点的权限"));
        } catch (Throwable t) {
            fallbackLan(cb, I18n.t("热点开不起来：") + shortMsg(t));
        }
    }

    /** 对方主动连我们开的热点（Android 10+ 免手输密码） */
    public void joinHotspot(String ssid, String pwd, final Cb cb) {
        if (Build.VERSION.SDK_INT < 29) {
            if (cb != null) cb.onFail(I18n.t("系统低于 Android 10，请手动连 WiFi：") + ssid + " / " + pwd);
            return;
        }
        try {
            WifiNetworkSpecifier spec = new WifiNetworkSpecifier.Builder()
                    .setSsid(ssid).setWpa2Passphrase(pwd).build();
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(spec).build();
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            netCb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) {
                    if (cb != null) cb.onStage(2, I18n.t("已连上对方热点"));
                }
                @Override public void onUnavailable() {
                    if (cb != null) cb.onFail(I18n.t("对方热点没连上，可能已经关了"));
                }
            };
            cm.requestNetwork(req, netCb, 20000);
        } catch (Throwable t) {
            if (cb != null) cb.onFail(I18n.t("自动连热点失败：") + shortMsg(t));
        }
    }

    /**
     * 5.5.188：接收端手动开热点（第二档真正可用的形态）。
     * 由「收」的一方开热点，把 SSID / 密码给对方看，对方一键连上来直传，不用路由器。
     */
    public void startHotspot(final Cb cb) {
        if (hs != null) {
            if (cb != null) cb.onStage(2, I18n.t("热点已经开着，直接用下面这组 SSID / 密码"));
            return;
        }
        fallbackHotspot(cb, I18n.t("手动开热点给对方连"));
    }

    public boolean isHotspotOn() { return hs != null; }

    public void stopHotspot() {
        try { if (hs != null) hs.close(); } catch (Throwable ignored) {}
        hs = null;
    }

    // ───────────────── 档3：同一 WiFi ─────────────────

    public void fallbackLan(Cb cb, String why) {
        if (cb != null) {
            cb.onStage(3, (why == null ? "" : why + "，") + I18n.t("改用同一 WiFi 直传"));
            cb.onReady(IKShare.localIp(), I18n.t("只要两台连同一个路由器就能传"));
        }
    }

    public void release() {
        try { if (hs != null) hs.close(); } catch (Throwable ignored) {}
        hs = null;
        try {
            if (netCb != null) ((ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb);
        } catch (Throwable ignored) {}
        netCb = null;
        try { if (pm != null && ch != null) pm.removeGroup(ch, null); } catch (Throwable ignored) {}
    }

    private static String why(int r) {
        switch (r) {
            case WifiP2pManager.P2P_UNSUPPORTED: return I18n.t("系统不支持");
            case WifiP2pManager.BUSY: return "系统忙";
            case WifiP2pManager.ERROR: return "内部错误";
            default: return I18n.t("未知 ") + r;
        }
    }

    private static String hsWhy(int r) {
        switch (r) {
            case WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL: return I18n.t("信道被占");
            case WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE: return I18n.t("WiFi 模式不兼容");
            case WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED: return I18n.t("系统禁止共享");
            default: return I18n.t("未知 ") + r;
        }
    }

    private static String shortMsg(Throwable t) {
        String m = t.getMessage();
        return m == null ? t.getClass().getSimpleName() : (m.length() > 60 ? m.substring(0, 60) : m);
    }
}
