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

    /** 系统电话界面会显示“via 账号名”；用 SIM 运营商名，避免暴露“IK 模拟通话”。 */
    public static String accountLabel(Context c) {
        try {
            TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            String name = tm == null ? "" : tm.getSimOperatorName();
            if (name != null && !name.trim().isEmpty()) return name.trim();
        } catch (Throwable ignored) {}
        return "手机";
    }

    /** 最近一次注册失败的原因，给页面直接显示，不再静默失败 */
    public static volatile String lastError = "";

    /**
     * 读账号。部分 ROM/系统版本上 getPhoneAccount 需要 READ_PHONE_STATE，
     * 没授权时抛 SecurityException——这里吞掉，当作"读不到"而不是"没注册"。
     */
    private static PhoneAccount safeGet(TelecomManager tm, PhoneAccountHandle h) {
        try { return tm.getPhoneAccount(h); } catch (Throwable t) { return null; }
    }

    /**
     * 注册系统通话账号。重复调用是幂等的。
     *
     * v5.5.106 修：以前注册成功后还要跟系统回读的 label 逐字比对，
     * 只要系统返回的 label 不是同一个 String 实现（或换了 SIM 导致运营商名变了），
     * 就会判定"旧账号不对"→撤销→重注册。而 onResume / 每次进来都调这个方法，
     * 结果就是账号被反复撤销注册，来电直接起不来，页面看着像"注册不上"。
     * 现在自管账号只要存在且带自定义 scheme 就直接认，不再比对 label。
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
            PhoneAccountHandle h = handle(c);
            PhoneAccount existing = safeGet(tm, h);
            if (existing != null) {
                boolean selfManaged = (existing.getCapabilities() & PhoneAccount.CAPABILITY_SELF_MANAGED) != 0;
                boolean customScheme = true;
                try {
                    List<String> schemes = existing.getSupportedUriSchemes();
                    customScheme = schemes != null && !schemes.contains(PhoneAccount.SCHEME_TEL);
                } catch (Throwable ignored) {}
                if (selfManaged && customScheme) {
                    lastError = "";
                    return true;
                }
                // 旧版注册成了非自管账号（会出现在系统通话账号里、认领 tel:），撤掉重建
                try { tm.unregisterPhoneAccount(h); } catch (Throwable ignored) {}
            }
            PhoneAccount account = PhoneAccount.builder(h, accountLabel(c))
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .setShortDescription("系统级模拟来电")
                    // 不认领 tel:，否则拨真实电话时系统会多问"用哪张卡"
                    .setSupportedUriSchemes(Collections.singletonList(URI_SCHEME))
                    .setIcon(Icon.createWithResource(c, R.drawable.ic_launcher))
                    .build();
            tm.registerPhoneAccount(account);
            lastError = "";
            // 回读只做参考：读不到（缺 READ_PHONE_STATE / ROM 限制）不等于注册失败
            try {
                if (tm.getPhoneAccount(h) == null) {
                    lastError = "系统没有保存这个通话账号，可能被系统或安全软件拦截";
                    return false;
                }
            } catch (SecurityException se) {
                return true;
            }
            return true;
        } catch (Throwable t) {
            String m = t.getMessage();
            lastError = t.getClass().getSimpleName() + (m == null ? "" : "：" + m);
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
        if (Build.VERSION.SDK_INT < 26) return false;
        if (!ensureRegistered(c)) return false;
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) return false;
            PhoneAccount a = tm.getPhoneAccount(handle(c));
            if (a == null) return false;
            setPending(name, number);
            uiShown = false;
            Bundle extras = new Bundle();
            extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                    Uri.fromParts("tel", number == null ? "" : number, null));
            tm.addNewIncomingCall(handle(c), extras);
            return true;
        } catch (Throwable t) {
            String m = t.getMessage();
            lastError = "发起来电失败 · " + t.getClass().getSimpleName() + (m == null ? "" : "：" + m);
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
