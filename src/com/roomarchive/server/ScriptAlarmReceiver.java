package com.roomarchive.server;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 通用定时脚本的闹钟接收器：到点把服务拉起来跑一遍。 */
public class ScriptAlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent i) {
        if (c == null) return;
        try {
            Intent s = new Intent(c, RemoteScriptService.class);
            s.setAction(RemoteScriptService.ACTION_RUN);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Throwable ignored) {
            // 系统不给起服务时，至少把下一次排上，别把定时任务弄丢
            try { ScriptScheduler.reschedule(c); } catch (Throwable ignored2) {}
        }
    }
}
