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
    public static final String ACCOUNT_LABEL = "IK 模拟通话";
    private static final String URI_SCHEME = "iksimcall";
    private static SimConnection current;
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
                                             boolean withIcon, boolean withDesc) {
        PhoneAccount.Builder b = PhoneAccount.builder(h, ACCOUNT_LABEL)
                .setCapabilities(capabilities)
                // 不认领 tel:，否则拨真电话时系统会多问"用哪张卡"
                .setSupportedUriSchemes(Collections.singletonList(URI_SCHEME));
        if (withDesc) {
            try { b.setShortDescription("IK 工具箱 · 系统级模拟来电"); } catch (Throwable ignored) {}
        }
        if (withIcon) {
            try { b.setIcon(Icon.createWithResource(c, R.drawable.ic_launcher)); } catch (Throwable ignored) {}
        }
        return b.build();
    }

    /**
     * 注册（或修正）一个通话账号；能力不对或认领 tel: 就重建，避免抢拨号。
     * 返回 null 表示成功，否则返回系统抛出的完整异常文本（不再吞掉）。
     */
    private static String registerAccount(Context c, TelecomManager tm, PhoneAccountHandle h,
                                          int capabilities, boolean withIcon, boolean withDesc) {
        try {
            PhoneAccount existing = safeGet(tm, h);
            if (existing != null
                    && (existing.getCapabilities() & capabilities) == capabilities
                    && !claimsTel(existing)) {
                return null;
            }
            if (existing != null) {
                try { tm.unregisterPhoneAccount(h); } catch (Throwable ignored) {}
            }
            tm.registerPhoneAccount(buildAccount(c, h, capabilities, withIcon, withDesc));
            return null;
        } catch (Throwable t) {
            return describe(t);
        }
    }

    /** 列表里的可见账号（CAPABILITY_CALL_PROVIDER）是否真的注册成功 */
    public static volatile boolean listAccountOk = false;

    /**
     * 注册系统通话账号。
     *
     * 主账号用 CAPABILITY_CALL_PROVIDER：这样它会像「游龙电话模拟」一样出现在系统
     * 「通话账户」列表里，用户能看到、能开关；self-managed 账号按 Android 设计不进列表，
     * 所以单独再注册一个自管账号做兜底，保证来电无论如何能响。
     */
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
            // 1) 标准写法：CALL_PROVIDER + 图标 + 短描述（正常机型走这条，会进系统「通话账户」列表）
            String listErr = registerAccount(c, tm, handle(c),
                    PhoneAccount.CAPABILITY_CALL_PROVIDER, true, true);
            // 2) 去掉图标重试：adaptive icon 是部分 ROM 抛 IllegalArgumentException 的常见原因
            if (listErr != null) {
                listErr = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_CALL_PROVIDER, false, true);
            }
            // 3) 连短描述一起去掉，最简形态（只有 label + 能力 + 自定义 scheme）
            if (listErr != null) {
                listErr = registerAccount(c, tm, handle(c),
                        PhoneAccount.CAPABILITY_CALL_PROVIDER, false, false);
            }
            listAccountOk = listErr == null;

            // 4) 兜底自管账号：按 Android 设计不进列表，但保证不管主账号怎样都能响铃
            String smErr = registerAccount(c, tm, handleSelfManaged(c),
                    PhoneAccount.CAPABILITY_SELF_MANAGED, false, true);
            if (smErr != null) {
                smErr = registerAccount(c, tm, handleSelfManaged(c),
                        PhoneAccount.CAPABILITY_SELF_MANAGED, false, false);
            }

            if (listAccountOk) {
                lastError = "";
                return true;
            }
            lastError = "列表账号被系统拒绝（" + listErr + "）"
                    + (smErr == null ? "；已启用不进列表的兜底通道，模拟来电照样能响" : "");
            return smErr == null;
        } catch (Throwable t) {
            listAccountOk = false;
            lastError = "注册失败 · " + describe(t);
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
     * 成功后系统电话界面会直接响铃，接听/挂断由系统通话界面完成。
     */
    public static boolean startIncoming(Context c, String name, String number) {
        if (Build.VERSION.SDK_INT < 26) {
            lastError = "系统版本低于 8.0";
            return false;
        }
        if (!ensureRegistered(c)) return false;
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
        String first = "";
        try {
            // 先走「通话账户」里那个可见账号，用户开了开关就是这条路
            tm.addNewIncomingCall(handle(c), extras);
            return true;
        } catch (Throwable t) {
            first = describe(t);
        }
        // 账号没启用 / 没给 CALL_PHONE / ROM 拦截，换自管账号再试一次
        try {
            registerAccount(c, tm, handleSelfManaged(c),
                    PhoneAccount.CAPABILITY_SELF_MANAGED, false, true);
            tm.addNewIncomingCall(handleSelfManaged(c), extras);
            lastError = "";
            return true;
        } catch (Throwable t2) {
            lastError = "发起来电失败 · " + first + "；备用通道：" + describe(t2);
            return false;
        }
    }

    public static boolean answer() {
        if (current == null) return false;
        try {
            current.onAnswer();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void disconnect() {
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
        if (current != null) {
            try {
                current.setDisconnected(new DisconnectCause(DisconnectCause.CANCELED));
                current.destroy();
            } catch (Throwable ignored) {}
            current = null;
        }
        SimConnection c = new SimConnection();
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
        // 系统电话界面由 Telecom / 默认拨号应用负责，这里不再拉起 App 自己的全屏页
        uiShown = true;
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
