package com.roomarchive.server;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 5.6.54：每天 09:00 检查卡密到期；开机后重新排上。 */
public class LicenseRemindReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try { LicenseRemind.check(c); } catch (Throwable ignored) {}
        try { LicenseRemind.schedule(c); } catch (Throwable ignored) {}
    }
}
