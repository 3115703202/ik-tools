package com.roomarchive.server;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * IK 唯一无障碍服务：AI 读屏/点击、自动点击手势、安装确认、灵动岛共用。
 * 系统无障碍列表里只保留这一个开关，功能入口仍在各页面独立。
 */
public class IkAccessibilityService extends AiAgentService {

    private static final String[] INSTALL_TEXTS = {
            "继续安装", "安装", "仍然安装", "仍要安装", "继续", "下一步", "确定", "完成"
    };
    private static final String[] INSTALL_PKGS = {
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.vivo.packageinstaller",
            "com.huawei.packageinstaller",
            "com.oppo.packageinstaller",
            "com.android.packageinstaller.oplus"
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private long lastInstallClick = 0;

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                    | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            info.notificationTimeout = 80;
            setServiceInfo(info);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = e.getPackageName();
            Intent i = new Intent("com.roomarchive.server.ISLAND_FOREGROUND");
            i.setPackage(getPackageName());
            i.putExtra("pkg", pkg == null ? "" : pkg.toString());
            sendBroadcast(i);
        }
        CharSequence pkg = e.getPackageName();
        if (pkg == null) return;
        boolean installer = false;
        for (String p : INSTALL_PKGS) if (p.contentEquals(pkg)) installer = true;
        if (!installer) return;
        long now = System.currentTimeMillis();
        if (now - lastInstallClick < 350) return;
        lastInstallClick = now;
        ui.postDelayed(this::clickInstallConfirm, 220);
    }

    private void clickInstallConfirm() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            for (String t : INSTALL_TEXTS) {
                List<AccessibilityNodeInfo> list = root.findAccessibilityNodeInfosByText(t);
                if (list == null) continue;
                for (AccessibilityNodeInfo n : list) {
                    if (n == null) continue;
                    AccessibilityNodeInfo clickable = n;
                    int depth = 0;
                    while (clickable != null && !clickable.isClickable() && depth < 4) {
                        clickable = clickable.getParent();
                        depth++;
                    }
                    if (clickable != null && clickable.isClickable()
                            && clickable.isEnabled() && clickable.isVisibleToUser()) {
                        clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
