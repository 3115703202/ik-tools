package com.roomarchive.server;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 拨号盘恢复入口：*#*#9527#*#*
 * 只做一件事：把被隐藏的桌面 alias 打开，然后进 IK。
 */
public class IconRecoverActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean restored = IconHideActivity.restoreSelf(this);
        Toast.makeText(this,
                restored ? I18n.t("IK 桌面图标已恢复") : I18n.t("恢复失败，请到应用设置里检查"),
                Toast.LENGTH_LONG).show();
        Intent open = new Intent(this, SplashActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try { startActivity(open); } catch (Throwable ignored) {}
        finish();
    }
}
