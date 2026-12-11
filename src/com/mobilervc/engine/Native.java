package com.mobilervc.engine;

/**
 * mobile-rvc 原生引擎的 JNI 入口（MIT，https://github.com/nasuiyile/mobile-rvc）。
 * 只使用离线/实时推理需要的接口；所有返回 JSON 字符串，失败时带 error。
 */
public final class Native {
    private static volatile boolean loaded;
    private static volatile String loadError = "";

    public static synchronized boolean ensureLoaded() {
        if (loaded) return true;
        try {
            System.loadLibrary("c++_shared");
            System.loadLibrary("onnxruntime");
            System.loadLibrary("rvc");
            loaded = true;
            loadError = "";
        } catch (Throwable t) {
            loadError = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
        }
        return loaded;
    }

    public static String loadError() { return loadError; }

    public static native long create(String assetsDir);
    public static native void destroy(long handle);
    public static native String importModel(String assetsDir, String pth, String index, String outDir, String name);
    public static native String inspectModel(String assetsDir, String pth);
    public static native String attachIndex(String modelDir, String index);
    public static native String load(long handle, String modelDir, String configJson);
    public static native String start(long handle, String optionsJson, int captureFd, int playbackFd);
    public static native void stop(long handle);
    public static native void setParams(long handle, float pitch, float formant, float indexRate,
                                        float rmsMix, float threshold,
                                        boolean inputNoiseReduce, boolean outputNoiseReduce);
    public static native String status(long handle);
    public static native String deviceInfo();
    public static native int[] createPipe();
}
