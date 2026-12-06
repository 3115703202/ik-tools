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

    /** 注册系统通话账号。重复调用是幂等的，不会弹出多余的授权框。 */
    public static boolean ensureRegistered(Context c) {
        if (Build.VERSION.SDK_INT < 26) return false;
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) return false;
            PhoneAccountHandle h = handle(c);
            PhoneAccount existing = tm.getPhoneAccount(h);
            if (existing != null) {
                boolean selfManaged = (existing.getCapabilities() & PhoneAccount.CAPABILITY_SELF_MANAGED) != 0;
                boolean customScheme = true;
                try {
                    List<String> schemes = existing.getSupportedUriSchemes();
                    customScheme = schemes != null && !schemes.contains(PhoneAccount.SCHEME_TEL);
                } catch (Throwable ignored) {}
                if (selfManaged && customScheme && accountLabel(c).equals(existing.getLabel())) return true;
                // 旧版可能注册成了 self-managed 或把 tel 当成可拨号账号，先撤掉再重注册
                try { tm.unregisterPhoneAccount(h); } catch (Throwable ignored) {}
            }
            PhoneAccount account = PhoneAccount.builder(h, accountLabel(c))
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .setShortDescription("系统级模拟来电")
                    // 不认领 tel:，否则拨真实电话时系统会多问“用哪张卡”
                    .setSupportedUriSchemes(Collections.singletonList(URI_SCHEME))
                    .setIcon(Icon.createWithResource(c, R.drawable.ic_launcher))
                    .build();
            tm.registerPhoneAccount(account);
            return tm.getPhoneAccount(h) != null;
        } catch (Throwable ignored) {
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
        } catch (Throwable ignored) {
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
