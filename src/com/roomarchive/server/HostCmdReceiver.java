package com.roomarchive.server;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.util.Base64;

/**
 * 被控端辅助命令接收器。
 * 手机控手机在刷抖音、要发中文评论时，主控端没法直接往那台机里打中文
 * （adb input text 只吃 ASCII），所以发一条广播让这台的 IK 把文案写进剪贴板，
 * 主控端再按一次粘贴键。只有被控端也装了 IK 才会生效，没装时自动退化成英文/数字。
 */
public class HostCmdReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent i) {
        if (c == null || i == null) return;
        try {
            String b64 = i.getStringExtra("b64");
            if (b64 == null || b64.isEmpty()) return;
            String text = new String(Base64.decode(b64, Base64.NO_WRAP), "UTF-8");
            if (text.isEmpty()) return;
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik", text));
        } catch (Throwable ignored) {}
    }
}
