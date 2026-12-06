package com.roomarchive.server;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/** 开机后按用户设置自动召唤桌面宠物。 */
public class PetBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null || !Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        if (!c.getSharedPreferences("ik_pet", Context.MODE_PRIVATE)
                .getBoolean("pet_autostart", false)) return;
        if (!Settings.canDrawOverlays(c)) return;
        Fg.start(c, PetService.class);
    }
}
