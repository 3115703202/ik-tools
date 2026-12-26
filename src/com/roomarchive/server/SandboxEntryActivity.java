package com.roomarchive.server;

import android.app.Activity;
import android.content.Context;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** 沙箱启动的第一步：把环境装好、换掉 Instrumentation，再拉起桩 Activity。 */
public class SandboxEntryActivity extends Activity {

    private String t(String zh) { return I18n.tr(this, zh); }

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
            Toast.makeText(this, t("① 准备沙箱：挂资源、解原生库、建加载器…"), Toast.LENGTH_SHORT).show();
            SandboxRuntime.SandboxEnv env = SandboxRuntime.create(this, pkg);
            String target = (cls == null || cls.isEmpty()) ? env.launch : cls;
            if (target == null || target.isEmpty()) throw new Exception(t("这个 APK 没找到启动页"));
            SandboxRuntime.install(env, target);
            Toast.makeText(this, t("② 拉起页面…"), Toast.LENGTH_SHORT).show();
            Intent i = new Intent(this, SandboxProxyActivity.class);
            i.putExtra("pkg", pkg);
            i.putExtra("cls", target);
            startActivity(i);
            if (!env.degraded.isEmpty()) {
                SandboxStore.setLastError(this, pkg, env.degraded);
                Toast.makeText(this, t("已降级启动：") + env.degraded, Toast.LENGTH_LONG).show();
            }
            finish();
        } catch (Throwable t) {
            String msg = SandboxRuntime.deepReason(t);
            if (msg.isEmpty()) msg = t.toString();
            SandboxStore.setLastError(this, pkg, msg);
            new AlertDialog.Builder(this)
                    .setTitle(t("这个 APK 起不来"))
                    .setMessage(t("真实原因：\n") + msg + "\n\n"
                            + t("已经自动做过的事：\n")
                            + t("· 解出并预装原生库（libc++_shared 等基础库）\n")
                            + t("· 资源与类加载挂到沙箱自己的目录\n")
                            + t("· Application 起不来时降级继续拉页面\n\n")
                            + t("还是起不来，通常是这三种：\n")
                            + t("· 它自己的 so 只能在系统安装目录里加载（native 重定向，本版没做）\n")
                            + t("· Application 里做了加固/签名校验，发现不在原安装目录就退出\n")
                            + t("· 需要多进程或 Google 服务\n\n")
                            + t("原因已经记到这个包名下，回到列表能看到。"))
                    .setPositiveButton(t("知道了"), (d, w) -> finish())
                    .show();
        }
    }
}
