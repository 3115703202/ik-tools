package com.roomarchive.server;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.util.Locale;

/**
 * 第 6 步：native 引擎槽位（能力协商，不做假下载）。
 *
 * <p>按路线：只有确实需要 HLS/BT 才上 native。当前 HLS 已由 {@link MediaDownloader.Hls}
 * 用 Java 处理，普通 HTTP/Range 由 {@link PanDownloader} 多线程处理，所以默认走 Java。
 * 如果后续放入自研 {@code libik_native_engine.so}，这里会报告“已发现”，但仍需引擎自行实现
 * 注册协议后才会被选用；不会偷偷加载来路不明的 .so。</p>
 */
public final class NativeEngineSlot {

    public static final String LIB_NAME = "libik_native_engine.so";

    private NativeEngineSlot() {}

    public static File libFile(Context c) {
        if (c == null) return null;
        try {
            return new File(c.getApplicationInfo().nativeLibraryDir, LIB_NAME);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean present(Context c) {
        File f = libFile(c);
        return f != null && f.isFile();
    }

    public static String abi() {
        if (Build.VERSION.SDK_INT >= 21) {
            String[] abis = Build.SUPPORTED_ABIS;
            if (abis != null && abis.length > 0) return abis[0];
        }
        return Build.CPU_ABI == null ? "unknown" : Build.CPU_ABI;
    }

    /** 给 UI 的一行状态：不夸大、不假装 native 已接管。 */
    public static String status(Context c) {
        if (present(c)) {
            return I18n.t("Native 槽位已发现 " + LIB_NAME + "（" + abi()
                    + I18n.t("），等待自研引擎注册；当前仍由 Java 引擎接管"));
        }
        return I18n.t("Native 未加载（" + abi() + I18n.t("）· Java 多线程 / HLS 接管"));
    }

    /**
     * 选择下载实现。现在只有 Java；保留 switch，后续 native 注册后只改这里。
     */
    public static String route(MediaParser.Result r) {
        if (r == null) return "java";
        String v = r.videoUrl == null ? "" : r.videoUrl.toLowerCase(Locale.US);
        if (v.contains(".m3u8")) return "java-hls";
        if (r.audioUrl != null && r.audioUrl.length() > 0) return "java-mux";
        return "java-range";
    }

    public static String routeLabel(String route) {
        if ("java-hls".equals(route)) return "Java HLS";
        if ("java-mux".equals(route)) return I18n.t("Java 合轨");
        if ("java-range".equals(route)) return I18n.t("Java 分片");
        return I18n.t("Java 多线程");
    }
}
