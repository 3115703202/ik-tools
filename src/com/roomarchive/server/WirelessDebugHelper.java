package com.roomarchive.server;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 无线调试能力探测：网络、本机 IP、ADB 端口、root / Sui / 应用冻结状态。
 * 只做读取与判断，不执行会改系统状态的命令。
 */
public final class WirelessDebugHelper {

    public static final String SUI_PACKAGE = "io.github.vvb2060.sui";

    private WirelessDebugHelper() {
    }

    /** 本机局域网信息；取不到的字段为 null / -1。 */
    public static final class NetInfo {
        public String ip;
        public int prefixLength = -1;
        public String gateway;
        public String interfaceName;
        public String networkLabel = I18n.t("网络状态未知");
        public boolean wifi;
        public boolean ethernet;
        public boolean cellular;

        public boolean hasLan() {
            return ip != null && (wifi || ethernet);
        }

        public String cidr() {
            if (ip == null) return "";
            if (prefixLength < 0 || prefixLength > 32) return ip;
            return ip + "/" + prefixLength;
        }

        public String summary() {
            if (ip == null) return networkLabel;
            StringBuilder sb = new StringBuilder();
            sb.append(networkLabel).append(" · ").append(cidr());
            if (gateway != null) sb.append(I18n.t(" · 网关 ")).append(gateway);
            return sb.toString();
        }
    }

    public static boolean isWifiConnected(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable t) {
            return false;
        }
    }

    public static String networkLabel(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return I18n.t("无法读取网络状态");
            Network n = cm.getActiveNetwork();
            if (n == null) return I18n.t("无网络连接");
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) return I18n.t("无网络连接");
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return I18n.t("移动数据");
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return I18n.t("有线网络");
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
            return I18n.t("其他网络");
        } catch (Throwable t) {
            return I18n.t("网络状态未知");
        }
    }

    /**
     * 一次性读取当前活动网络的 IPv4、前缀长度、网关和网络类型。
     * LinkProperties 在 Wi-Fi / 以太网 / 蜂窝下都可用；比 WifiManager 的 int IP 更可靠。
     */
    public static NetInfo getLocalNetwork(Context ctx) {
        NetInfo out = new NetInfo();
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return out;
            Network n = cm.getActiveNetwork();
            if (n == null) {
                out.networkLabel = I18n.t("无网络连接");
                return out;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps != null) {
                out.wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                out.ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                out.cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
                if (out.wifi) out.networkLabel = "Wi-Fi";
                else if (out.cellular) out.networkLabel = I18n.t("移动数据");
                else if (out.ethernet) out.networkLabel = I18n.t("有线网络");
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) out.networkLabel = "VPN";
                else out.networkLabel = I18n.t("其他网络");
            }
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null) {
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String host = a.getHostAddress();
                        if (host != null && !host.startsWith("169.254.")) {
                            out.ip = host;
                            out.prefixLength = la.getPrefixLength();
                            break;
                        }
                    }
                }
                for (RouteInfo r : lp.getRoutes()) {
                    if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) {
                        out.gateway = r.getGateway().getHostAddress();
                        break;
                    }
                }
                if (lp.getInterfaceName() != null) out.interfaceName = lp.getInterfaceName();
            }
        } catch (Throwable ignored) {
        }
        if (out.ip == null) out.ip = getWifiIp(ctx);
        if (out.ip != null && !out.wifi && !out.ethernet && !out.cellular) {
            out.wifi = isWifiConnected(ctx);
            if (out.wifi) out.networkLabel = "Wi-Fi";
        }
        return out;
    }

    /** mDNS 解析出的 host 是否真的是本机地址（IPv4/IPv6 都查，防把别的设备的 IPv6 当成本机） */
    public static boolean isLocalHost(String host) {
        if (host == null || host.trim().isEmpty()) return true;
        try {
            String h = host.trim();
            int pct = h.indexOf('%');
            if (pct >= 0) h = h.substring(0, pct);
            // 只接受 IP 字面量，避免 getByName 触发 DNS
            if (h.indexOf(':') < 0 && !h.matches("[0-9.]+")) return false;
            InetAddress target = InetAddress.getByName(h);
            if (target.isLoopbackAddress() || target.isAnyLocalAddress()) return true;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (ni == null) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr.equals(target)) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 取本机局域网 IPv4：优先 wlan0，再遍历其他网卡。 */
    public static String getWifiIp(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                int ip = wm.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    String s = (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "."
                            + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
                    if (!"0.0.0.0".equals(s)) return s;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            List<NetworkInterface> list = Collections.list(NetworkInterface.getNetworkInterfaces());
            String fallback = null;
            for (NetworkInterface ni : list) {
                if (ni == null || !ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    String host = addr.getHostAddress();
                    if (host == null || host.startsWith("169.254.")) continue;
                    if (ni.getName() != null && ni.getName().startsWith("wlan")) return host;
                    if (fallback == null) fallback = host;
                }
            }
            return fallback;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String getProp(String key) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"/system/bin/getprop", key});
            boolean done = Proc.waitFor(p, 2000);
            if (!done) return "";
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = br.readLine();
            try { br.close(); } catch (Throwable ignored) {}
            return line == null ? "" : line.trim();
        } catch (Throwable t) {
            return "";
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static long lastTlsReadAt = 0L;
    private static int tlsPortCache = -2;
    private static long lastTcpReadAt = 0L;
    private static int tcpPortCache = -2;

    public static void invalidatePortCache() {
        lastTlsReadAt = 0L;
        tlsPortCache = -2;
        lastTcpReadAt = 0L;
        tcpPortCache = -2;
    }

    /** Android 11+ 的系统无线调试 adbd TLS 端口；取不到返回 -1。 */
    public static int getTlsPort() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (tlsPortCache != -2 && now - lastTlsReadAt < 15000L) return tlsPortCache;
        tlsPortCache = parsePort(getProp("service.adb.tls.port"));
        lastTlsReadAt = now;
        return tlsPortCache;
    }

    /** Android 10 及以下 adb tcpip 的端口；取不到返回 -1。 */
    public static int getTcpPort() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (tcpPortCache != -2 && now - lastTcpReadAt < 15000L) return tcpPortCache;
        tcpPortCache = parsePort(getProp("service.adb.tcp.port"));
        lastTcpReadAt = now;
        return tcpPortCache;
    }

    private static int parsePort(String s) {
        if (TextUtils.isEmpty(s)) return -1;
        try {
            int p = Integer.parseInt(s.trim());
            return p > 0 && p < 65536 ? p : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 系统无线调试开关；读不到返回 -1（未知）。 */
    public static int getWirelessDebugEnabled(Context ctx) {
        if (Build.VERSION.SDK_INT < 30) return 0;
        try {
            int v = Settings.Global.getInt(ctx.getContentResolver(), "adb_wifi_enabled", -1);
            if (v == 0 || v == 1) return v;
        } catch (Throwable ignored) {
        }
        // 部分 ROM 不开放读取该设置，用 TLS 端口是否存在做旁证
        if (getTlsPort() > 0) return 1;
        return -1;
    }

    private static Boolean rootCache = null;

    public static void invalidateRootCache() {
        rootCache = null;
    }

    /**
     * root 检测：先跑 su -c id，结果缓存。
     * 只把 uid=0 当成功；2.5 秒没有返回就销毁，避免 root 授权弹窗把线程挂死。
     */
    public static boolean hasRoot() {
        if (rootCache != null) return rootCache;
        rootCache = probeRoot();
        return rootCache;
    }

    private static boolean probeRoot() {
        Process p = null;
        BufferedReader br = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            if (!Proc.waitFor(p, 2500)) return false;
            br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = br.readLine();
            return line != null && line.contains("uid=0");
        } catch (Throwable t) {
            return false;
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) {}
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 以 root 执行一条 shell 命令，返回 stdout+stderr 合并文本。
     * 只在确实是 uid 0 时使用；没有 root、超时或异常都返回带错误字样的字符串，调用方按失败处理。
     * 5.5.151：执行前先过 CommandGate，毁灭级命令直接返回中文拦截说明。
     */
    public static String execSu(String shellCmd) {
        if (!hasRoot()) return "no root";
        try {
            String block = CommandGate.blockReason(App.get(), shellCmd, "su");
            if (block != null) return block;
        } catch (Throwable ignored) {
        }
        return execSuRaw(shellCmd);
    }

    /**
     * 受信执行：跳过网关判定，但仍然由调用方写审计。
     * 只给"用户已经在页面上点过确认"的操作使用（安全模块安装/卸载、自检）。
     */
    public static String execSuTrusted(String shellCmd) {
        if (!hasRoot()) return "no root";
        return execSuRaw(shellCmd);
    }

    private static String execSuRaw(String shellCmd) {
        Process p = null;
        BufferedReader br = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", shellCmd});
            if (!Proc.waitFor(p, 8000)) return "root timeout";
            StringBuilder sb = new StringBuilder();
            br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            // pm 的拒绝原因有时只写到 stderr
            try {
                BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
                String el;
                while ((el = er.readLine()) != null) sb.append(el).append('\n');
                er.close();
            } catch (Throwable ignored) {}
            return sb.toString();
        } catch (Throwable t) {
            return "root error: " + t;
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) {}
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    /** 已安装的 root 管理器名称，用于诊断 root 分支；没装返回 null。 */    public static String rootManagerLabel(Context ctx) {
        if (isPackageInstalled(ctx, "me.weishu.kernelsu")) return "KernelSU";
        if (isPackageInstalled(ctx, "me.balthasar.apatch")) return "APatch";
        if (isPackageInstalled(ctx, "com.topjohnwu.magisk")) return "Magisk";
        if (isPackageInstalled(ctx, "io.github.vvb2060.magisk")) return "Magisk Alpha";
        return null;
    }

    public static boolean isPackageInstalled(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isPackageEnabled(Context ctx, String pkg) {
        try {
            int st = ctx.getPackageManager().getApplicationEnabledSetting(pkg);
            return st != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    && st != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    && st != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String packageVersion(Context ctx, String pkg) {
        try {
            return ctx.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (Throwable t) {
            return I18n.t("未知");
        }
    }

    public static boolean isSuiInstalled(Context ctx) {
        try {
            return rikka.sui.Sui.isSui();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 是否被用户/系统停用、冻结。 */
    public static boolean isFrozen(Context ctx, String pkg) {
        try {
            int st = ctx.getPackageManager().getApplicationEnabledSetting(pkg);
            if (st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                return true;
            }
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return !ai.enabled;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isIgnoringBatteryOptimizations(Context ctx, String pkg) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(pkg);
        } catch (Throwable t) {
            return false;
        }
    }

    public static int currentUserId() {
        try {
            return android.os.Process.myUid() / 100000;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static boolean isValidIpv4(String ip) {
        if (TextUtils.isEmpty(ip)) return false;
        String[] parts = ip.split("\\.");
        if (parts.length != 4) return false;
        for (String part : parts) {
            try {
                int v = Integer.parseInt(part);
                if (v < 0 || v > 255) return false;
            } catch (Throwable t) {
                return false;
            }
        }
        return true;
    }

    public static boolean isValidPort(int port) {
        return port > 0 && port < 65536;
    }

    public static boolean isValidPairCode(String code) {
        return code != null && code.matches("\\d{6}");
    }

    /** 本机私网地址判断，用于提示电脑是否在同一局域网。 */
    public static boolean isPrivateIpv4(String ip) {
        if (!isValidIpv4(ip)) return false;
        if (ip.startsWith("10.") || ip.startsWith("192.168.")) return true;
        if (ip.startsWith("172.")) {
            try {
                int second = Integer.parseInt(ip.split("\\.")[1]);
                return second >= 16 && second <= 31;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static String sdkLabel() {
        return "Android " + Build.VERSION.RELEASE + "（API " + Build.VERSION.SDK_INT + "）";
    }
}
