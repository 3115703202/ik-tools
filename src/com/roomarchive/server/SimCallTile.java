package com.roomarchive.server;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 快捷设置磁贴（v5.5.119）：下拉通知栏点一下就模拟来电，不用先进 App。
 * 拿的是上一次用过的姓名和号码，锁屏、看视频、开会时都能一键触发。
 */
public class SimCallTile extends TileService {

    @Override public void onStartListening() {
        super.onStartListening();
        try {
            Tile t = getQsTile();
            if (t != null) {
                t.setState(Tile.STATE_INACTIVE);
                t.setLabel(I18n.t("模拟来电"));
                try { t.setIcon(Icon.createWithResource(this, R.drawable.ic_simcall)); } catch (Throwable ignored) {}
                t.updateTile();
            }
        } catch (Throwable ignored) {}
    }

    @Override public void onClick() {
        super.onClick();
        try {
            SharedPreferences sp = getSharedPreferences("ik_simcall", MODE_PRIVATE);
            String name = sp.getString("last_name", I18n.t("张三"));
            String number = sp.getString("last_number", "13800138000");
            Intent i = new Intent(this, SimCallActivity.class)
                    .putExtra("incoming", true)
                    .putExtra("name", name)
                    .putExtra("number", number)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 3010, i,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(i);
            }
        } catch (Throwable t) {
            try { startActivity(new Intent(this, SimCallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
        }
    }
}
