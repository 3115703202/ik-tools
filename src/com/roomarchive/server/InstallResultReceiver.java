package com.roomarchive.server;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** 接收 PackageInstaller 会话结果，给备份恢复一个明确的成功/失败反馈。 */
public class InstallResultReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String text;
        if (status == PackageInstaller.STATUS_SUCCESS) {
            text = I18n.t("恢复安装成功");
        } else if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // 系统安装器需要用户确认时，把它转成 Activity 打开
            Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { context.startActivity(confirm); } catch (Throwable ignored) {}
            }
            return;
        } else {
            text = "恢复失败：" + (msg == null ? I18n.t("系统拒绝安装") : msg);
        }
        Toast.makeText(context, text, Toast.LENGTH_LONG).show();
    }
}
