package com.roomarchive.server;

import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * IK 快传 5.5.188 · 下拉磁贴（系统快速设置面板里的一格）
 *
 * 这是四个入口之外补的第五个系统级入口：状态栏下拉 → 点一下直接落到接收页，
 * 手上正拿着文件的时候不用先翻应用列表。
 * 磁贴状态跟着接收开关走：接收开着显示「接收已开」，关着显示「点开接收」。
 */
public class IKShareTile extends TileService {

    @Override public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override public void onTileAdded() {
        super.onTileAdded();
        refresh();
    }

    @Override public void onClick() {
        super.onClick();
        Intent i = new Intent(this, IKShareActivity.class)
                .putExtra("tab", 1)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivityAndCollapse(i);
        } catch (Throwable t) {
            try { startActivity(i); } catch (Throwable ignored) {}
        }
    }

    private void refresh() {
        try {
            Tile t = getQsTile();
            if (t == null) return;
            IKShare e = IKShare.get(this);
            boolean on = e.isRunning() && e.allowReceive;
            t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.setLabel("IK 快传");
            try { t.setSubtitle(on ? I18n.t("接收已开") : I18n.t("点开接收")); } catch (Throwable ignored) {}
            t.updateTile();
        } catch (Throwable ignored) {}
    }
}
