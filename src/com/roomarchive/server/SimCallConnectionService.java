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
    /** 真·拨号账号（CAPABILITY_CALL_PROVIDER），只有默认拨号应用才有资格让系统弹来电界面 */
    public static final String ACCOUNT_ID_CP = "ik_sim_call_cp";
    public static final String ACCOUNT_LABEL = "IK 模拟通话";
    private static final String URI_SCHEME = "iksimcall";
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
    public static boolean isDefaultDialer(Context c) {
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            return tm != null && c.getPackageName().equals(tm.getDefaultDialerPackage());
        } catch (Throwable t) {
            return false;
        }
    }

    /** CALL_PROVIDER 账号是否真的注册成功（默认拨号应用才可能为 true） */
    public static volatile boolean providerOk = false;
    public static volatile String providerError = "";

    /** 能不能走「系统电话界面响铃」这条路 */
    public static boolean canUseSystemCall(Context c) {
        return providerOk && isDefaultDialer(c);
    }

    /** 列表里显示的名字，跟「游龙电话模拟」占同一个展示位 */
    public static String accountLabel(Context c) {
        return ACCOUNT_LABEL;
    }

    /** 最近一次注册/来电失败的原因，给页面直接显示，不再静默失败 */
    public static volatile String lastError = "";

    private static String describe(Throwable t) {
        if (t == null) return "未知原因";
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
            try { b.setShortDescription("IK 工具箱 · 系统级模拟来电"); } catch (Throwable ignored) {}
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
     * 「系统通话账户」里能不能看到 IK。
     *
     * 从 Android 10 起，非默认拨号应用注册的 CAPABILITY_CALL_PROVIDER 账号会被系统拒掉
     * （抛 IllegalArgumentException，就是用户看到的那个报错），只有 SELF_MANAGED
     * 账号才会正经出现在「设置 → 通话账户」里——「游龙电话模拟」能出现在那里，走的也是自管账号。
     * 所以这里把主账号改成 SELF_MANAGED + tel，CAPABILITY_CALL_PROVIDER 只当附加尝试。
     */
    public static volatile boolean listAccountOk = false;

    public static boolean ensureRegistered(Context c) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = "系统版本低于 8.0，不支持注册通话账号";
            return false;
        }
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                lastError = "系统没有 Telecom 服务";
                return false;
            }
            // 1) 主账号：自管 + tel + 图标 + 描述 —— 这条才会出现在系统「通话账户」里
            String err = registerAccount(c, tm, handle(c),
                    PhoneAccount.CAPABILITY_SELF_MANAGED, true, true, true);
            // 2) 图标可能是自适应图标导致 IllegalArgumentException，去掉重试
            if (err != null) {
                err = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, true, true);
            }
            // 3) 再退一步：连短描述都不要
            if (err != null) {
                err = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, false, true);
            }
            // 4) 最后保底：不带 tel，只保留自定义 scheme（列表里不显示，但来电照样能响）
            if (err != null) {
                err = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, false, false);
            }
            listAccountOk = err == null;

            // 5) CALL_PROVIDER 账号：只有默认拨号应用才注册得上；注册成功系统才会替我们弹来电界面
            String cpErr = registerAccount(c, tm, handleProvider(c),
                    PhoneAccount.CAPABILITY_CALL_PROVIDER, true, true, true);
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

            if (listAccountOk) {
                lastError = "";
                return true;
            }
            lastError = "系统拒绝了通话账号（" + err + "）";
            return false;
        } catch (Throwable t) {
            listAccountOk = false;
            lastError = "系统拒绝 · " + describe(t);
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
        pendingName = name == null || name.isEmpty() ? "未知号码" : name;
        pendingNumber = number == null ? "" : number;
    }

    public static boolean wasUiShown() {
        return uiShown;
    }

    /**
     * 让系统 Telecom 发起一通「来电」。
     *
     * v5.5.115：只在「IK 是默认拨号应用 且 CALL_PROVIDER 账号注册成功」时才走系统。
     * 之前用 self-managed 账号硬调 addNewIncomingCall，系统会收下这通电话但**不会画任何界面**
     * （self-managed 通话的界面归应用自己），结果就是：屏幕没反应、系统电话里多一条「返回通话」、
     * 点它也没用，而且这通卡住的 call 会把音频模式按在 RINGTONE/IN_CALL，下次再点就报「检测到真实通话中」。
     * 所以这条路彻底关掉：非默认拨号应用一律走本机全屏来电。
     */
    /**
     * 真的把这通电话交给系统通话通道（v5.5.118）。
     *
     * 用的是自管账号（CAPABILITY_SELF_MANAGED）—— 就是「游龙电话模拟」在系统
     * 「通话帐户」里占掉的那个位置。这类账号允许普通应用调 addNewIncomingCall：
     * 电话会真的进系统，通话记录、勿扰、通话音量、蓝牙耳机切换都正常；
     * 唯一区别是界面归应用自己画（这就是自管通话的定义），所以我们照样弹全屏界面。
     *
     * 想让「系统电话界面」亲自来画，只有设为默认拨号应用这一条路，那条会把系统电话顶掉。
     */
    public static boolean startIncomingSelfManaged(Context c, String name, String number) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = "系统版本低于 8.0，不支持系统通话通道";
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
            lastError = "系统没有 Telecom 服务";
            return false;
        }
        setPending(name, number);
        uiShown = false;
        Bundle extras = new Bundle();
        extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                Uri.fromParts("tel", number == null ? "" : number, null));
        try {
            tm.addNewIncomingCall(handle(c), extras);
            lastError = "";
            return true;
        } catch (Throwable t) {
            lastError = "系统没接这通电话 · " + describe(t);
            return false;
        }
    }

    public static boolean startIncoming(Context c, String name, String number) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = "系统版本低于 8.0";
            return false;
        }
        ensureRegistered(c);
        abortStale(c);
        if (!canUseSystemCall(c)) {
            if (!isDefaultDialer(c)) {
                lastError = "IK 不是默认拨号应用，系统不会接管第三方来电（本机全屏来电不受影响）";
            } else {
                lastError = "系统不允许注册拨号账号：" + (providerError == null || providerError.isEmpty() ? "被系统拒绝" : providerError);
            }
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
            lastError = "系统没有 Telecom 服务";
            return false;
        }
        setPending(name, number);
        uiShown = false;
        Bundle extras = new Bundle();
        extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                Uri.fromParts("tel", number == null ? "" : number, null));
        try {
            tm.addNewIncomingCall(handleProvider(c), extras);
            lastError = "";
            return true;
        } catch (Throwable t) {
            lastError = "发起来电失败 · " + describe(t);
            return false;
        }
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
    }

    @Override
    public Connection onCreateIncomingConnection(PhoneAccountHandle account, ConnectionRequest request) {
        /*
         * v5.5.118：自管账号（ACCOUNT_ID）放行——电话真的进系统通话通道，界面由我们的
         * 全屏 Activity 画（自管通话的界面本来就归应用）。挂断/接听都会 destroy，
         * 不会像 5.5.107 那样留下点不开的「返回通话」。
         * 只有默认拨号应用专属的 CALL_PROVIDER 账号、且本机不是默认拨号应用时才直接取消。
         */
        String accId = account == null ? "" : account.getId();
        boolean selfManaged = ACCOUNT_ID.equals(accId);
        if (!selfManaged && !isDefaultDialer(this)) {
            lastError = "系统电话界面未接管（IK 不是默认拨号应用）· 已自动改用本机全屏来电";
            uiShown = false;
            try {
                return Connection.createCanceledConnection();
            } catch (Throwable t) {
                SimConnection dead = new SimConnection();
                try {
                    dead.setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
                    dead.destroy();
                } catch (Throwable ignored) {}
                return dead;
            }
        }
        if (current != null) {
            try {
                current.setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
                current.destroy();
            } catch (Throwable ignored) {}
            current = null;
        }
        final SimConnection c = new SimConnection();
        c.setConnectionCapabilities(Connection.CAPABILITY_MUTE | Connection.CAPABILITY_SUPPORT_HOLD);
        try { c.setConnectionProperties(Connection.PROPERTY_SELF_MANAGED); } catch (Throwable ignored) {}
        String number = pendingNumber;
        Uri addr = request == null ? null : request.getAddress();
        if (addr != null && addr.getSchemeSpecificPart() != null && !addr.getSchemeSpecificPart().isEmpty()) {
            number = addr.getSchemeSpecificPart();
        }
        c.setAddress(Uri.fromParts("tel", number, null), TelecomManager.PRESENTATION_ALLOWED);
        c.setCallerDisplayName(pendingName, TelecomManager.PRESENTATION_ALLOWED);
        c.setRinging();
        current = c;
        // 自管通话：系统收下了这通电话，界面由 IK 自己画
        uiShown = true;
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
            main.post(() -> {
                try {
                    SimCallActivity a = SimCallActivity.current();
                    if (a != null) a.onSystemAnswered();
                } catch (Throwable ignored) {}
            });
        }

        @Override public void onReject() {
            setDisconnected(new DisconnectCause(DisconnectCause.REJECTED));
            destroy();
            current = null;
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
        }
    }
}
