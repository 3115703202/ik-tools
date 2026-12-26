package com.roomarchive.server;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

/**
 * 桩 Activity。正常情况下它根本不会活着——Instrumentation 会把真正实例换成目标 App 的 Activity；
 * 这里的内容只在替换失败时才会露出来。
 */
public class SandboxProxyActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setText("沙箱没接上目标页面。\n回到虚拟机列表重新点一次；还不行就是这个 APK 不支持。");
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(14);
        setContentView(tv);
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
