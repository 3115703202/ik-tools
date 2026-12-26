package com.roomarchive.server;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.ConnectionService;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

import java.util.Collections;
import java.util.List;

/**
 * 真正注册到系统 Telecom 的模拟通话 ConnectionService。
 * PhoneAccount 使用 CAPABILITY_CALL_PROVIDER，会出现在系统「通话账号 / 拨号应用」里；
 * 来电通过 TelecomManager.addNewIncomingCall 发起，由系统电话界面响铃和接听。
 */
public class SimCallConnectionService extends ConnectionService {


    public static final String ACCOUNT_ID = "ik_sim_call";
    /** 自管兜底账号：不出现在系统列表，用来保证来电一定能响 */
    public static final String ACCOUNT_ID_SM = "ik_sim_call_sm";
    /**
     * 通话提供方账号（CAPABILITY_CALL_PROVIDER），v5.5.147 起升为主账号。
     * 对齐「游龙工具插件」的做法：只有这个能力的账号，系统才会把它当"运营商/拨号提供方"，
     * 用各 ROM 自己的来电界面（InCallUI）画响铃页，切后台还有系统的"返回通话"图标。
     */
    public static final String ACCOUNT_ID_CP = "ik_sim_call_cp";
    public static final String ACCOUNT_LABEL = "IK 模拟通话";
    /** 主账号（CP）注册时用的展示名，跟系统「通话账户」里看到的完全一致 */
    public static String accountLabel(Context c) { return ACCOUNT_LABEL; }
    private static final String URI_SCHEME = "iksimcall";
    /** 应用 Context，给 Connection 回调里拉起 Activity 用 */
    static Context appCtx;
    private static SimConnection current;
    private static Runnable autoKill;
    private static String pendingName = "张三";
    private static String pendingNumber = "13800138000";
    private static boolean uiShown;
    private static android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    public static PhoneAccountHandle handle(Context c) {
        return new PhoneAccountHandle(new ComponentName(c, SimCallConnectionService.class), ACCOUNT_ID);
    }

    /** 自管兜底账号的 handle，系统「通话账户」列表里不会显示 */
    public static PhoneAccountHandle handleSelfManaged(Context c) {
        return new PhoneAccountHandle(new ComponentName(c, SimCallConnectionService.class), ACCOUNT_ID_SM);
    }

    /** 真·拨号账号（CALL_PROVIDER）的 handle，只有默认拨号应用才能用它让系统弹来电界面 */
    public static PhoneAccountHandle handleProvider(Context c) {
        return new PhoneAccountHandle(new ComponentName(c, SimCallConnectionService.class), ACCOUNT_ID_CP);
    }

    /**
     * 本应用是不是系统当前默认拨号应用。
     *
     * 这一条决定了「能不能让系统电话界面替我们响铃」：
     * Android 10 起，普通应用注册的 CALL_PROVIDER 账号会被拒；就算注册上了，
     * addNewIncomingCall 也只允许 self-managed（应用自己画界面）或默认拨号应用调用。
     * 也就是说第三方 App 想让系统弹来电，只有「被设成默认拨号应用」这一种可能。
     */
    /**
     * 这一条决定了「能不能让系统电话界面替我们响铃」。
     *
     * v5.5.147 修正：旧版这里要求「IK 是默认拨号应用」，把绝大多数机器直接排除了。
     * 拆开「游龙工具插件」看，它注册的是 CAPABILITY_CALL_PROVIDER 账号，
     * 然后 TelecomManager.addNewIncomingCall 把电话丢给系统，界面完全由系统 Telecom 画
     * （所以每台机器长得都不一样）。它同样不是默认拨号应用。
     * 现在 IK 走同一条路：只要 CP 账号注册上了，就让系统画。
     */
    public static boolean isDefaultDialer(Context c) {
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            return tm != null && c.getPackageName().equals(tm.getDefaultDialerPackage());
        } catch (Throwable t) {
            return false;
        }
    }

    /** CALL_PROVIDER 账号是否真的注册成功 */
    public static volatile boolean providerOk = false;
    public static volatile String providerError = "";
    /** CP 账号注册上但被用户在系统「通话账户」里关掉了 */
    public static volatile boolean providerDisabled = false;

    /** 能不能走「系统电话界面响铃」这条路：只看 CP 账号，不再要求默认拨号 */
    public static boolean canUseSystemCall(Context c) {
        return providerOk;
    }

    /** 最近一次注册/来电失败的原因，给页面直接显示，不再静默失败 */
    public static volatile String lastError = "";

    private static String describe(Throwable t) {
        if (t == null) return I18n.t("未知原因");
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : "：" + m);
    }

    /**
     * 读账号。部分 ROM/系统版本上 getPhoneAccount 需要 READ_PHONE_STATE，
     * 没授权时抛 SecurityException——这里吞掉，当作"读不到"而不是"没注册"。
     */
    private static PhoneAccount safeGet(TelecomManager tm, PhoneAccountHandle h) {
        try { return tm.getPhoneAccount(h); } catch (Throwable t) { return null; }
    }

    private static boolean claimsTel(PhoneAccount a) {
        try {
            List<String> schemes = a.getSupportedUriSchemes();
            return schemes != null && schemes.contains(PhoneAccount.SCHEME_TEL);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 拼一个 PhoneAccount。
     * v5.5.108：图标 / 短描述做成可选——部分 ROM（尤其 Android 15/16）在注册
     * CALL_PROVIDER 账号时会因为 adaptive icon 抛 IllegalArgumentException，
     * 注册时按「带图标 → 去图标 → 去图标和描述」逐级降级重试。
     */
    private static PhoneAccount buildAccount(Context c, PhoneAccountHandle h, int capabilities,
                                             boolean withIcon, boolean withDesc, boolean withTel) {
        PhoneAccount.Builder b = PhoneAccount.builder(h, ACCOUNT_LABEL)
                .setCapabilities(capabilities)
                // tel 必须带上：不带 tel 的账号系统「通话账户」列表里不显示，
                // 自定义 scheme 留给「IK 自己拨给自己」这类内部链路用
                .setSupportedUriSchemes(withTel
                        ? java.util.Arrays.asList(PhoneAccount.SCHEME_TEL, URI_SCHEME)
                        : Collections.singletonList(URI_SCHEME));
        if (withDesc) {
            try { b.setShortDescription(I18n.t("IK 工具箱 · 系统级模拟来电")); } catch (Throwable ignored) {}
        }
        if (withIcon) {
            try { b.setIcon(Icon.createWithResource(c, R.drawable.ic_launcher)); } catch (Throwable ignored) {}
        }
        return b.build();
    }

    /**
     * 注册（或修正）一个通话账号；能力不对就重建。
     * 返回 null 表示成功，否则返回系统抛出的完整异常文本（不再吞掉）。
     */
    private static String registerAccount(Context c, TelecomManager tm, PhoneAccountHandle h,
                                          int capabilities, boolean withIcon, boolean withDesc,
                                          boolean withTel) {
        try {
            PhoneAccount existing = safeGet(tm, h);
            if (existing != null
                    && (existing.getCapabilities() & capabilities) == capabilities
                    && (!withTel || claimsTel(existing))) {
                return null;
            }
            if (existing != null) {
                try { tm.unregisterPhoneAccount(h); } catch (Throwable ignored) {}
            }
            tm.registerPhoneAccount(buildAccount(c, h, capabilities, withIcon, withDesc, withTel));
            return null;
        } catch (Throwable t) {
            return describe(t);
        }
    }

    /**
     * 注册通话账号。
     *
     * v5.5.147 起顺序反过来，跟「游龙工具插件」保持一致：
     *   1) 先注册 CAPABILITY_CALL_PROVIDER 主账号 —— 这个能力才让系统把它当"通话提供方"，
     *      来电交给系统 Telecom 画（各 ROM 自己的 InCallUI），切后台有系统的"返回通话"图标。
     *      注册时逐级降级：带图标+描述+tel → 去图标 → 去描述 → 去 tel。
     *   2) 再把 SELF_MANAGED 账号登记上，当 CP 被系统拒绝时的兜底通道。
     * 两个账号共用同一个 ConnectionService，靠 PhoneAccountHandle 的 id 区分归属。
     */
    public static volatile boolean listAccountOk = false;

    public static boolean ensureRegistered(Context c) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = I18n.t("系统版本低于 8.0，不支持注册通话账号");
            return false;
        }
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                lastError = I18n.t("系统没有 Telecom 服务");
                return false;
            }

            // ===== 1) 主账号：通话提供方（CALL_PROVIDER）=====
            String cpErr = registerAccount(c, tm, handleProvider(c),
                    PhoneAccount.CAPABILITY_CALL_PROVIDER, true, true, true);
            if (cpErr != null) {
                cpErr = registerAccount(c, tm, handleProvider(c),
                        PhoneAccount.CAPABILITY_CALL_PROVIDER, false, true, true);
            }
            if (cpErr != null) {
                cpErr = registerAccount(c, tm, handleProvider(c),
                        PhoneAccount.CAPABILITY_CALL_PROVIDER, false, false, true);
            }
            if (cpErr != null) {
                cpErr = registerAccount(c, tm, handleProvider(c),
                        PhoneAccount.CAPABILITY_CALL_PROVIDER, false, false, false);
            }
            providerOk = cpErr == null;
            providerError = providerOk ? "" : (cpErr == null ? "" : cpErr);
            providerDisabled = false;

            // 注册上了但被用户在系统「通话账户」里关掉：自己再打开一次（账户所有者有权 enable）
            if (providerOk) {
                PhoneAccount cp = safeGet(tm, handleProvider(c));
                if (cp != null && !cp.isEnabled()) {
                    providerDisabled = true;
                    // enablePhoneAccount 是 @SystemApi，公开 SDK 里没有，只能反射；
                    // 账户所有者通常能自己打开，被拒就保持"被关掉"让页面提示用户手动开
                    try {
                        java.lang.reflect.Method m = TelecomManager.class.getMethod(
                                "enablePhoneAccount", PhoneAccountHandle.class, boolean.class);
                        Object r = m.invoke(tm, handleProvider(c), Boolean.TRUE);
                        if (r instanceof Boolean && (Boolean) r) providerDisabled = false;
                    } catch (Throwable ignored) {}
                }
            }

            // ===== 2) 兜底账号：自管（SELF_MANAGED）=====
            String err = registerAccount(c, tm, handle(c),
                    PhoneAccount.CAPABILITY_SELF_MANAGED, true, true, true);
            if (err != null) {
                err = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, true, true);
            }
            if (err != null) {
                err = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, false, true);
            }
            if (err != null) {
                err = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, false, false);
            }
            listAccountOk = err == null;

            if (providerOk || listAccountOk) {
                lastError = "";
                return true;
            }
            lastError = I18n.t("系统拒绝了通话账号（") + (err != null ? err : I18n.t("无返回")) + "）";
            return false;
        } catch (Throwable t) {
            listAccountOk = false;
            lastError = I18n.t("系统拒绝 · ") + describe(t);
            return false;
        }
    }

    public static boolean isEnabled(Context c) {
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null || Build.VERSION.SDK_INT < 26) return false;
            PhoneAccount a = tm.getPhoneAccount(handle(c));
            return a != null && a.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setPending(String name, String number) {
        pendingName = name == null || name.isEmpty() ? I18n.t("未知号码") : name;
        pendingNumber = number == null ? "" : number;
        connectionCreated = false;
    }

    /** 最近一次发起后，系统有没有真的把 Connection 建出来（Telecom 受理的标志） */
    public static volatile boolean connectionCreated = false;

    public static boolean wasUiShown() {
        return uiShown;
    }

    /**
     * 拼 addNewIncomingCall 的参数，字段跟「游龙工具插件」的 TelecomHelper 一模一样：
     * INCOMING_CALL_ADDRESS= tel:号码，同时还往顶层和 INCOMING_CALL_EXTRAS 里各塞一份
     * incoming_number / incoming_name —— 系统来电页显示「张三」靠的就是这两个键。
     */
    private static Bundle buildIncomingExtras(String name, String number) {
        String num = number == null ? "" : number;
        String nm = name == null ? "" : name;
        Bundle extras = new Bundle();
        extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                Uri.fromParts("tel", num, null));
        extras.putString("incoming_number", num);
        if (!nm.isEmpty()) extras.putString("incoming_name", nm);
        Bundle sub = new Bundle();
        sub.putString("incoming_number", num);
        if (!nm.isEmpty()) sub.putString("incoming_name", nm);
        extras.putBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, sub);
        return extras;
    }

    /** 走 CP 账号把来电交给系统 Telecom，由各 ROM 自己的来电界面响铃 */
    public static boolean startIncomingSystem(Context c, String name, String number) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = I18n.t("系统版本低于 8.0，不支持系统通话通道");
            return false;
        }
        TelecomManager tm;
        try {
            tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
        } catch (Throwable t) {
            lastError = describe(t);
            return false;
        }
        if (tm == null) {
            lastError = I18n.t("系统没有 Telecom 服务");
            return false;
        }
        if (!providerOk) {
            lastError = I18n.t("通话提供方账号没注册上") + (providerError.isEmpty() ? "" : "（" + providerError + "）");
            return false;
        }
        PhoneAccount cp = safeGet(tm, handleProvider(c));
        if (cp == null) {
            providerOk = false;
            lastError = I18n.t("系统里查不到 IK 的通话账号（可能被 ROM 拦截）");
            return false;
        }
        if (!cp.isEnabled()) {
            providerDisabled = true;
            lastError = I18n.t("IK 的通话账户被关掉了 · 去 设置→通话账户 把「") + ACCOUNT_LABEL + I18n.t("」打开");
            return false;
        }
        setPending(name, number);
        uiShown = false;
        try {
            tm.addNewIncomingCall(handleProvider(c), buildIncomingExtras(name, number));
            lastError = "";
            return true;
        } catch (Throwable t) {
            lastError = I18n.t("系统没接这通电话 · ") + describe(t);
            return false;
        }
    }

    /**
     * 兜底：把电话塞进自管账号（CAPABILITY_SELF_MANAGED）。
     * 电话会真的进系统（通话记录、勿扰、通话音量生效），但按定义界面归应用自己画，
     * 所以调用方拿到 true 之后要自己弹全屏来电页。
     */
    public static boolean startIncomingSelfManaged(Context c, String name, String number) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = I18n.t("系统版本低于 8.0，不支持系统通话通道");
            return false;
        }
        TelecomManager tm;
        try {
            tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
        } catch (Throwable t) {
            lastError = describe(t);
            return false;
        }
        if (tm == null) {
            lastError = I18n.t("系统没有 Telecom 服务");
            return false;
        }
        setPending(name, number);
        uiShown = false;
        try {
            tm.addNewIncomingCall(handle(c), buildIncomingExtras(name, number));
            lastError = "";
            return true;
        } catch (Throwable t) {
            lastError = I18n.t("系统没接这通电话 · ") + describe(t);
            return false;
        }
    }

    /**
     * 发起来电的统一入口：先按「系统来电界面」发（CP 账号），
     * 系统不收再退到自管通道。返回值 true 表示**已经进了系统**，
     * 但要不要自己再弹全屏页，看 {@link #wasUiShown()}：
     * CP 通道为 false（系统画），自管通道为 true（我们画）。
     */
    public static boolean startIncoming(Context c, String name, String number) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = I18n.t("系统版本低于 8.0");
            return false;
        }
        ensureRegistered(c);
        abortStale(c);
        String cpWhy = "";
        if (providerOk) {
            if (startIncomingSystem(c, name, number)) {
                lastError = "";
                return true;
            }
            cpWhy = lastError;
        } else {
            cpWhy = I18n.t("通话提供方账号没注册上") + (providerError.isEmpty() ? "" : "（" + providerError + "）");
        }
        if (listAccountOk && startIncomingSelfManaged(c, name, number)) {
            lastError = cpWhy;
            return true;
        }
        lastError = cpWhy.isEmpty() ? lastError : cpWhy;
        return false;
    }

    /**
     * 清掉自己上一通没收拾干净的模拟通话，并把被它按住的音频模式复位。
     * 只在我们确实还有残留 call、且系统里没有真实通话时才动音频，避免误伤真电话。
     */
    public static boolean abortStale(Context c) {
        cancelAutoKill();
        boolean had = false;
        if (current != null) {
            had = true;
            try {
                current.setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
                current.destroy();
            } catch (Throwable ignored) {}
            current = null;
        }
        SimCallForegroundService.stop(c);
        try {
            boolean real = isRealCallInProgress(c);
            if (!real) {
                // 音频模式若被我们那通残留 call 按在响铃/通话上，一起拉回来
                android.media.AudioManager am =
                        (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int mode = am.getMode();
                    if (mode == android.media.AudioManager.MODE_RINGTONE
                            || mode == android.media.AudioManager.MODE_IN_CALL) {
                        try {
                            am.setSpeakerphoneOn(false);
                            am.setMode(android.media.AudioManager.MODE_NORMAL);
                        } catch (Throwable ignored) {}
                        had = true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (had) uiShown = false;
        return had;
    }

    /**
     * 是否真有电话在打（SIM 卡真通话）。
     * 用 TelephonyManager 的通话状态判断，不再用 AudioManager.getMode()——
     * 后者会被我们自己那通残留的模拟来电污染，导致永远提示「检测到真实通话中」。
     */
    public static boolean isRealCallInProgress(Context c) {
        try {
            TelephonyManager tpm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            if (tpm != null) {
                int st = tpm.getCallState();
                if (st != TelephonyManager.CALL_STATE_IDLE) return true;
                return false;
            }
        } catch (Throwable ignored) {}
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            return tm != null && tm.isInCall() && current == null;
        } catch (Throwable ignored) {}
        return false;
    }

    public static void cancelAutoKill() {
        if (autoKill != null) {
            try { main.removeCallbacks(autoKill); } catch (Throwable ignored) {}
            autoKill = null;
        }
    }

    public static boolean answer() {
        cancelAutoKill();
        if (current == null) return false;
        try {
            current.onAnswer();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void disconnect() {
        cancelAutoKill();
        if (current != null) {
            try {
                current.setDisconnected(new DisconnectCause(DisconnectCause.LOCAL));
                current.destroy();
            } catch (Throwable ignored) {}
            current = null;
        }
        if (appCtx != null) SimCallForegroundService.stop(appCtx);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        appCtx = getApplicationContext();
    }

    @Override
    public Connection onCreateIncomingConnection(PhoneAccountHandle account, ConnectionRequest request) {
        /*
         * 两个账号走两套界面归属：
         *   ACCOUNT_ID_CP（通话提供方）→ 交给系统 Telecom，各 ROM 自己的来电界面响铃（v5.5.147）
         *   ACCOUNT_ID（自管兜底）    → 电话进系统通道，但界面按定义归应用，我们自己弹全屏页
         */
        String accId = account == null ? "" : account.getId();
        boolean systemDrawn = ACCOUNT_ID_CP.equals(accId);
        if (current != null) {
            try {
                current.setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
                current.destroy();
            } catch (Throwable ignored) {}
            current = null;
        }
        final SimConnection c = new SimConnection();
        c.setConnectionCapabilities(Connection.CAPABILITY_MUTE | Connection.CAPABILITY_SUPPORT_HOLD);
        if (!systemDrawn) {
            // 自管通话才标这个属性；CP 通话标了就变回"应用自己画"，系统界面反而不出来
            try { c.setConnectionProperties(Connection.PROPERTY_SELF_MANAGED); } catch (Throwable ignored) {}
        }
        String number = pendingNumber;
        Uri addr = request == null ? null : request.getAddress();
        if (addr != null && addr.getSchemeSpecificPart() != null && !addr.getSchemeSpecificPart().isEmpty()) {
            number = addr.getSchemeSpecificPart();
        }
        c.setAddress(Uri.fromParts("tel", number, null), TelecomManager.PRESENTATION_ALLOWED);
        c.setCallerDisplayName(pendingName, TelecomManager.PRESENTATION_ALLOWED);
        c.setRinging();
        current = c;
        connectionCreated = true;
        uiShown = !systemDrawn;
        // 系统画的那种：挂个前台服务，切后台/锁屏时系统的"返回通话"图标有据可依
        if (systemDrawn) {
            SimCallForegroundService.start(this, pendingName, number);
            return c;
        }
        // 防残留：45 秒还挂着就自己断掉，别把这通电话一直留在系统里
        if (autoKill != null) { try { main.removeCallbacks(autoKill); } catch (Throwable ignored) {} }
        autoKill = () -> {
            if (current == c) {
                try {
                    c.setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
                    c.destroy();
                } catch (Throwable ignored) {}
                current = null;
                uiShown = false;
            }
        };
        main.postDelayed(autoKill, 45000);
        return c;
    }

    @Override
    public Connection onCreateOutgoingConnection(PhoneAccountHandle account, ConnectionRequest request) {
        return null;
    }

    public static class SimConnection extends Connection {
        @Override public void onAnswer() {
            setActive();
            // v5.5.207：接通后不再是「把 IK 通话页拉起来」，而是后台念台词。
            // 界面从头到尾归系统，IK 不画任何一屏。
            main.post(() -> {
                try {
                    if (appCtx != null) SimCallTalk.start(appCtx, pendingName, pendingNumber);
                    SimCallDiag.note(I18n.t("系统接听 → 台词后台播报（无界面）"));
                } catch (Throwable ignored) {}
            });
        }

        @Override public void onReject() {
            setDisconnected(new DisconnectCause(DisconnectCause.REJECTED));
            destroy();
            current = null;
            if (appCtx != null) { SimCallForegroundService.stop(appCtx); SimCallTalk.stop(appCtx); }
            main.post(() -> {
                try {
                    SimCallActivity a = SimCallActivity.current();
                    if (a != null) a.onSystemDisconnected();
                } catch (Throwable ignored) {}
            });
        }

        @Override public void onDisconnect() {
            setDisconnected(new DisconnectCause(DisconnectCause.LOCAL));
            destroy();
            current = null;
            if (appCtx != null) { SimCallForegroundService.stop(appCtx); SimCallTalk.stop(appCtx); }
            main.post(() -> {
                try {
                    SimCallActivity a = SimCallActivity.current();
                    if (a != null) a.onSystemDisconnected();
                } catch (Throwable ignored) {}
            });
        }

        @Override public void onAbort() {
            setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
            destroy();
            current = null;
            if (appCtx != null) { SimCallForegroundService.stop(appCtx); SimCallTalk.stop(appCtx); }
        }
    }
}
