package com.roomarchive.server;

import android.app.Activity;
import android.content.Context;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** 沙箱启动的第一步：把环境装好、换掉 Instrumentation，再拉起桩 Activity。 */
public class SandboxEntryActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String pkg = getIntent().getStringExtra("pkg");
        String cls = getIntent().getStringExtra("cls");
        // 桌面图标进来的：iksandbox://open?pkg=xxx&cls=yyy
        if ((pkg == null || pkg.isEmpty()) && getIntent().getData() != null) {
            pkg = getIntent().getData().getQueryParameter("pkg");
            if (cls == null) cls = getIntent().getData().getQueryParameter("cls");
        }
        if (pkg == null || pkg.isEmpty()) { finish(); return; }
        try {
            SandboxRuntime.SandboxEnv env = SandboxRuntime.create(this, pkg);
            String target = (cls == null || cls.isEmpty()) ? env.launch : cls;
            if (target == null || target.isEmpty()) throw new Exception("这个 APK 没找到启动页");
            SandboxRuntime.install(env, target);
            Intent i = new Intent(this, SandboxProxyActivity.class);
            i.putExtra("pkg", pkg);
            i.putExtra("cls", target);
            startActivity(i);
            finish();
        } catch (Throwable t) {
            String msg = t.getMessage() == null ? t.toString() : t.getMessage();
            new AlertDialog.Builder(this)
                    .setTitle("这个 APK 起不来")
                    .setMessage("原因：" + msg + "\n\n"
                            + "常见情况：\n"
                            + "· 带 .so 原生库，需要 native 重定向（第一版没做）\n"
                            + "· Application 里做了加固/校验，拒绝在沙箱里跑\n"
                            + "· 需要多进程或 Google 服务\n\n"
                            + "这不是装错了，是这类包暂时跑不了。")
                    .setPositiveButton("知道了", (d, w) -> finish())
                    .show();
        }
    }
}
