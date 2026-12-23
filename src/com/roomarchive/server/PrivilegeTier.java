package com.roomarchive.server;

import android.content.Context;

/**
 * 5.5.151 能力档位：把「现在到底能管到什么程度」讲清楚，不做模糊的"已开启/未开启"。
 *
 * S0 仅审计      —— 既没有 root 也没有 Shizuku 通道，网关只能记录，拦不住真正的提权
 * S1 路径接管    —— 有 root 或 Shizuku，IK 自己发起的命令全过网关；外部应用直接调 su 仍可能绕过
 * S2 完全接管    —— root + 安全模块 + 网关，IK 的提权入口全覆盖，并且能读到模块侧状态
 */
public final class PrivilegeTier {

    public enum Tier {
        S0("S0", "仅审计", "只记录 root/Shizuku 请求，不能真正接管别的应用"),
        S1("S1", "路径接管", "经 IK 发起的命令全部过网关；外部应用直接调 su 仍可能绕过"),
        S2("S2", "完全接管", "提权入口全覆盖 + 安全模块在位，网关策略与审计同时生效");

        public final String code;
        public final String label;
        public final String promise;

        Tier(String code, String label, String promise) {
            this.code = code;
            this.label = label;
            this.promise = promise;
        }

        public String text() { return code + " " + label; }
    }

    public static final class Info {
        public final Tier tier;
        public final boolean root;
        public final boolean shizuku;
        public final boolean module;
        public final String rootManager;
        public final String moduleVersion;
        /** 已按当前语言出好的三行文案 */
        public final String tierText;
        public final String promiseText;
        public final String note;

        Info(Tier tier, boolean root, boolean shizuku, boolean module,
             String rootManager, String moduleVersion, String tierText,
             String promiseText, String note) {
            this.tier = tier;
            this.root = root;
            this.shizuku = shizuku;
            this.module = module;
            this.rootManager = rootManager == null ? "" : rootManager;
            this.moduleVersion = moduleVersion == null ? "" : moduleVersion;
            this.tierText = tierText == null ? tier.text() : tierText;
            this.promiseText = promiseText == null ? tier.promise : promiseText;
            this.note = note == null ? "" : note;
        }

        public String headline() { return tierText; }

        public String promise() { return promiseText; }

        public String detail(Context c) {
            boolean en = c != null && I18n.isEn(c);
            StringBuilder sb = new StringBuilder();
            if (en) {
                sb.append("root: ").append(root
                        ? ("yes · " + (rootManager.isEmpty() ? "unknown manager" : rootManager)) : "no");
                sb.append("   Shizuku: ").append(shizuku ? "connected" : "not connected");
                sb.append('\n').append("Security module: ").append(module
                        ? ("installed" + (moduleVersion.isEmpty() ? "" : " · " + moduleVersion))
                        : "not installed");
            } else {
                sb.append("root：").append(root
                        ? ("有 · " + (rootManager.isEmpty() ? "未识别管理器" : rootManager)) : "无");
                sb.append("　Shizuku：").append(shizuku ? "已连接" : "未连接");
                sb.append('\n').append("安全模块：").append(module
                        ? ("已安装" + (moduleVersion.isEmpty() ? "" : " · " + moduleVersion))
                        : "未安装");
            }
            if (!note.isEmpty()) sb.append('\n').append(note);
            return sb.toString();
        }
    }

    /** 30 秒缓存：进页面不必每次都跑 su 探测；语言切换会让缓存失效。 */
    private static Info CACHE;
    private static long CACHE_AT;
    private static boolean CACHE_EN;
    private static final long TTL = 30_000L;

    private PrivilegeTier() {}

    /** 主线程也能调：命中缓存直接返回，未命中才真正探测。 */
    public static Info detect(Context ctx) {
        boolean en = ctx != null && I18n.isEn(ctx);
        synchronized (PrivilegeTier.class) {
            if (CACHE != null && CACHE_EN == en && System.currentTimeMillis() - CACHE_AT < TTL) {
                return CACHE;
            }
        }
        Info info = detectFresh(ctx);
        synchronized (PrivilegeTier.class) {
            CACHE = info;
            CACHE_AT = System.currentTimeMillis();
            CACHE_EN = en;
        }
        return info;
    }

    public static void invalidate() {
        synchronized (PrivilegeTier.class) {
            CACHE = null;
            CACHE_AT = 0L;
        }
    }

    public static Info detectFresh(Context ctx) {
        boolean root = false;
        String mgr = "";
        try {
            root = WirelessDebugHelper.hasRoot();
            mgr = WirelessDebugHelper.rootManagerLabel(ctx);
        } catch (Throwable ignored) {
        }
        boolean shizuku = false;
        try {
            shizuku = ShizukuManager.isReady() || ShizukuManager.isConnected();
        } catch (Throwable ignored) {
        }
        boolean module = false;
        String modVer = "";
        try {
            RootModuleInstaller.State st = RootModuleInstaller.state(ctx);
            module = st.installed;
            modVer = st.version;
        } catch (Throwable ignored) {
        }

        boolean en = ctx != null && I18n.isEn(ctx);
        Tier tier;
        String note = "";
        if (root && module) {
            tier = Tier.S2;
        } else if (root || shizuku) {
            tier = Tier.S1;
            if (root && !module) {
                note = en ? "Install the security module to reach S2 (button in Security Center)."
                        : "装一个安全模块就能升到 S2（安全中心里有安装按钮）。";
            }
            if (!root && shizuku) {
                note = en ? "Only the Shizuku channel is available; the gateway covers commands IK itself starts."
                        : "当前只有 Shizuku 通道，网关覆盖 IK 自己发起的命令。";
            }
        } else {
            tier = Tier.S0;
            note = en ? "No privilege channel at all — the gateway can only log after the fact."
                    : "没有任何提权通道，网关只做事后记录。";
        }
        String tierText;
        String promiseText;
        if (en) {
            switch (tier) {
                case S2:
                    tierText = "S2 Full takeover";
                    promiseText = "Every privilege entry is covered and the security module is in place; "
                            + "gateway policy and audit both apply.";
                    break;
                case S1:
                    tierText = "S1 Path takeover";
                    promiseText = "Commands IK itself starts all pass the gateway; other apps calling su "
                            + "directly may still bypass it.";
                    break;
                default:
                    tierText = "S0 Audit only";
                    promiseText = "Only logs root / Shizuku requests; cannot truly take over other apps.";
                    break;
            }
        } else {
            tierText = tier.text();
            promiseText = tier.promise;
        }
        return new Info(tier, root, shizuku, module, mgr, modVer, tierText, promiseText, note);
    }

    /** 后台探测一次，避免首次进页面时 su 探测卡住 UI。force=true 跳过缓存。 */
    public static void detectAsync(Context ctx, final boolean force, Callback cb) {
        new Thread(() -> {
            Info info;
            try {
                if (force) invalidate();
                info = detect(ctx);
            } catch (Throwable t) {
                info = new Info(Tier.S0, false, false, false, "", "", null, null,
                        "探测失败：" + P0.errorText(t));
            }
            final Info f = info;
            if (cb != null) cb.onResult(f);
        }, "ik-tier").start();
    }

    public static void detectAsync(Context ctx, Callback cb) {
        detectAsync(ctx, false, cb);
    }

    public interface Callback { void onResult(Info info); }
}
