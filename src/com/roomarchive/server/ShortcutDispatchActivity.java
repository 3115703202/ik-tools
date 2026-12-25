package com.roomarchive.server;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * 桌面快捷方式的统一跳板。
 *
 * 为什么不直接把 shortcuts.xml 指向各功能 Activity：那些页面是 exported=false，
 * 静态快捷方式由桌面的 launcher 进程拉起来，指向它们会被系统拦。
 * 所有快捷方式都先进这里，再由进程内 startActivity 转到真实页面，
 * 好处是以后改页面类名、加参数，只用改这一处，桌面上的旧图标不会全废。
 */
public class ShortcutDispatchActivity extends Activity {

    public static final String EXTRA_GO = "ik_go";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String go = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_GO);
        if ((go == null || go.isEmpty()) && getIntent() != null && getIntent().getData() != null) {
            go = getIntent().getData().getQueryParameter("go");
        }
        try {
            Intent i = target(go);
            if (i != null) startActivity(i);
        } catch (Throwable ignored) {
        }
        finish();
    }

    private Intent target(String go) {
        String g = go == null ? "" : go.trim().toLowerCase(java.util.Locale.US);
        switch (g) {
            case "phonectrl":
                return new Intent(this, RemotePickActivity.class);
            case "simcall": {
                Intent i = new Intent(this, SimCallActivity.class);
                i.putExtra("quick", true);
                return i;
            }
            case "ikshare":
                // 5.5.187 IK 快传
                return new Intent(this, IKShareActivity.class);
            case "inbox":
                return new Intent(this, RemoteInboxActivity.class);
            case "downloads":
                return new Intent(this, DownloadActivity.class);
            case "sandbox":
                return new Intent(this, SandboxActivity.class);
            case "voice":
                return new Intent(this, RealtimeVoiceActivity.class);
            case "shortcuts":
                return new Intent(this, ShortcutCenterActivity.class);
            default:
                return new Intent(this, SplashActivity.class);
        }
    }
}
