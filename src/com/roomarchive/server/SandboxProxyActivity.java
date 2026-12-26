package com.roomarchive.server;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 桩 Activity。正常情况下它根本不会活着——Instrumentation 会把真正实例换成目标 App 的 Activity；
 * 这里的内容只在替换失败时才会露出来。
 */
public class SandboxProxyActivity extends Activity {

    private String t(String zh) { return I18n.tr(this, zh); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(24), dp(24), dp(24), dp(24));
        box.setBackgroundColor(0xFF0B0E14);

        TextView tv = new TextView(this);
        tv.setText(t("沙箱没接上目标页面。\n回到虚拟机列表重新点一次；还不行就是这个 APK 不支持。"));
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(14);
        tv.setTextColor(0xFFE6EAF2);
        box.addView(tv);

        TextView back = new TextView(this);
        back.setText(t("返回列表"));
        back.setTextSize(13);
        back.setGravity(Gravity.CENTER);
        back.setTextColor(0xFF66D9FF);
        back.setPadding(0, dp(18), 0, dp(8));
        back.setOnClickListener(v -> finish());
        box.addView(back);
        setContentView(box);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 宿主字体/深色/语言/旋转变了：把每个沙箱环境的 Resources 按新配置重建，
        // 再把这页的 base 资源换成新的，避免沙箱页面还按旧 DPI 排版。
        SandboxRuntime.onConfigChanged(newConfig);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        SandboxRuntime.deliverPermissions(requestCode, permissions, grantResults);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        SandboxRuntime.deliverNewIntent(intent);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        SandboxRuntime.deliverResult(this, requestCode, resultCode, data);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        SandboxRuntime.deliverCancel(this);
    }
}
