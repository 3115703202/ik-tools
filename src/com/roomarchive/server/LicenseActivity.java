package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * 卡密激活页。
 *
 * 三项必须让用户一眼看清：
 *  1. 现在激活了什么、还剩几天（卡密是「限时有效」，到期日要明写）；
 *  2. 一张卡只对「本体」或「某个插件」有效，给错了要当场说清楚；
 *  3. 离线能验、联网才校准 —— 断网不能变成「功能突然没了」。
 */
public class LicenseActivity extends BaseActivity {

    private LinearLayout list;
    private TextView stateTv;
    private EditText input;
    /** 启动时被拉起来的：必须先把登录框弹出来，负按钮是「稍后再说」而不是「退出」 */
    private boolean launchGate;
    /** 5.6.75：这次是盖在用户原有页面上（GateKeeper 拉起），激活后回到原页而不是重开主界面 */
    private boolean coverGate;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        launchGate = getIntent() != null && getIntent().getBooleanExtra("gate", false);
        coverGate = getIntent() != null && getIntent().getBooleanExtra("cover", false);
        // 5.6.72：这一页现在是硬闸的唯一入口，它自己要是起不来，App 就等于打不开了。
        // 所以整套渲染包一层兜底，真出错就退到「极简登录页」，至少还能把卡密贴进去。
        boolean ok = false;
        try {
            P0.attach(this, t("卡密登录"));
            setContentView(buildUi());
            refresh();
            try { LicenseRemind.schedule(this); } catch (Throwable ignored) {}
            ok = true;
        } catch (Throwable t) {
            try { DiagLog.mark("卡密", "gate-page-err", t.getClass().getSimpleName()); } catch (Throwable ignored) {}
        }
        if (!ok) {
            try { buildFallbackUi(); } catch (Throwable t) {
                android.widget.Toast.makeText(this, "卡密页渲染失败：" + t.getClass().getSimpleName(), android.widget.Toast.LENGTH_LONG).show();
                finish();
                return;
            }
        }
        // 页面真的画出来了，才算「闸门这次没把 App 弄坏」
        GateGuard.ok(this);
        // 进页面先登录：本机还没激活任何卡密时，直接把登录框弹出来，不让人对着空列表发呆
        try { input.postDelayed(this::maybeLogin, 220); } catch (Throwable ignored) {}
    }

    /** 到期色带：只剩 7 天内是黄条，已经过期的卡是红条；都没有则不出这条。 */
    private View expiryBand() {
        int today = License.dayOf(System.currentTimeMillis());
        int minLeft = Integer.MAX_VALUE, expired = 0;
        for (License.Info i : LicenseStore.all(this)) {
            if (i.permanent) continue;
            int left = i.expire - today;
            if (left < 0) { expired++; continue; }
            if (left < minLeft) minLeft = left;
        }
        String text = null;
        int bg = 0, fg = 0;
        if (expired > 0) {
            text = I18n.tf(this, "有 %s 张卡已过期，相关插件会停用", expired);
            bg = 0x33FF5A6E; fg = 0xFFFF8A9B;
        } else if (minLeft != Integer.MAX_VALUE && minLeft <= 7) {
            text = minLeft <= 0 ? I18n.t("今天到期，记得续期")
                    : I18n.tf(this, "最快 %s 天后到期，记得续期", minLeft);
            bg = 0x33FFC24B; fg = 0xFFFFD98A;
        }
        if (text == null) return null;
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setTextColor(fg);
        tv.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(12));
        tv.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        // 5.6.78：这条色带原来只是「告诉你快到期了」，点它没反应——用户第一个反应就是去点。
        // 现在点开一张续期说明：到底哪张卡过期、还剩几天、续期要给对方什么信息、粘到哪。
        final int fLeft = minLeft, fExp = expired;
        tv.setOnClickListener(v -> showRenewGuide(fLeft, fExp));
        return tv;
    }

    /** 5.6.78：续期说明。卡密是「对方签发、你粘贴」，所以这里把要提供的信息整理成一段可直接复制的话。 */
    private void showRenewGuide(int minLeft, int expired) {
        try {
            StringBuilder msg = new StringBuilder();
            int body = 0, plug = 0, perm = 0, leftMin = Integer.MAX_VALUE;
            for (License.Info i : LicenseStore.all(this)) {
                if (i.permanent) { perm++; continue; }
                if (i.kind == 0) body++; else plug++;
                int left = i.expire - License.dayOf(System.currentTimeMillis());
                if (left < leftMin) leftMin = left;
            }
            msg.append(t("续期前先看清楚这几项：")).append("\n\n");
            msg.append(t("卡数量：")).append(t("本体卡 ")).append(body)
                    .append(" / ").append(t("插件卡 ")).append(plug)
                    .append(" / ").append(t("永久卡 ")).append(perm).append("\n");
            if (expired > 0) msg.append("· ").append(t("已过期张数：")).append(expired)
                    .append("，").append(t("对应插件已经停用")).append("\n");
            if (leftMin != Integer.MAX_VALUE && leftMin >= 0) {
                msg.append(leftMin <= 0 ? t("有一张今天到期")
                        : (t("最快到期还有 ") + leftMin + t(" 天后到期")));
                msg.append("\n");
            }
            if (body == 0 && perm == 0) {
                msg.append("\n").append(t("⚠ 没有本体卡：本体卡一旦为空，App 会在启动时停在卡密页。"));
                msg.append("\n");
            }
            msg.append("\n").append(t("续期方法：让发卡方按「版本 + 类型 + 插件 id + 天数」重新签发一张，"
                    + "拿到 IK1- 开头的那串粘到下面输入框，点「登录卡密」就会叠加上去。永久卡不需要续期。"));
            new android.app.AlertDialog.Builder(this)
                    .setTitle(t("续期说明"))
                    .setMessage(msg.toString())
                    .setPositiveButton(t("复制续期信息"), (d, w) -> {
                        copyRenewText();
                    })
                    .setNegativeButton(t("知道了"), null)
                    .show();
        } catch (Throwable e) {
            try {
                Toast.makeText(this, t("打开失败：") + e, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
        }
    }

    /** 把「续期要提供的信息」复制成一段话，直接发给发卡方就行。 */
    private void copyRenewText() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("IK 工具箱 续期信息").append("\n");
            String ver = "?";
            try {
                ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Throwable ignored) {}
            sb.append("版本：").append(ver).append("\n");
            int today = License.dayOf(System.currentTimeMillis());
            for (License.Info i : LicenseStore.all(this)) {
                sb.append(i.kind == 0 ? "本体卡：" : "插件卡：");
                sb.append(i.plugin == null || i.plugin.isEmpty() ? "-" : i.plugin).append("  ");
                sb.append(i.permanent ? "永久" : (Math.max(0, i.expire - today) + " 天"));
                sb.append("  到期日 ").append(i.expire).append("\n");
            }
            sb.append("需要：按上面类型续发，粘回卡密页即可");
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(
                    android.content.ClipData.newPlainText("ik_renew", sb.toString()));
            Toast.makeText(this, t("续期信息已复制"), Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, t("复制失败"), Toast.LENGTH_SHORT).show();
        }
    }

    /** Android 13+ 没给通知权限时，说清楚「到期提醒发不出来」，点一下直接去申请。 */
    private View notifyNudge() {
        if (android.os.Build.VERSION.SDK_INT < 33) return null;
        if (!LicenseRemind.enabled(this)) return null;
        try {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) return null;
        } catch (Throwable t) {
            return null;
        }
        TextView tv = new TextView(this);
        tv.setText(I18n.t("到期提醒需要通知权限，点这里开启"));
        tv.setTextSize(12.5f);
        tv.setTextColor(0xFF66D9FF);
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        tv.setOnClickListener(v -> {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7311);
            } catch (Throwable t) {
                Toast.makeText(this, I18n.t("系统没有弹出授权框，请到系统设置里给通知权限"), Toast.LENGTH_LONG).show();
            }
        });
        return tv;
    }

    /**
     * 5.6.72：极简登录页。卡密页主界面 buildUi() 依赖主题、玻璃样式、公告条等一堆东西，
     * 只要其中一处抛异常，硬闸就变成「App 打不开」。这里只用系统原生控件拼一个能用的登录框。
     */
    private void buildFallbackUi() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(48), dp(24), dp(24));
        box.setBackgroundColor(0xFF0A0F1E);

        TextView title = new TextView(this);
        title.setText(I18n.t("登录卡密"));
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        box.addView(title);

        TextView tip = new TextView(this);
        tip.setText(I18n.t("卡密页换了简化版显示：正式界面这次没画出来，但激活照常可用。"));
        tip.setTextSize(12.5f);
        tip.setTextColor(0xFF9AA4B5);
        tip.setPadding(0, dp(8), 0, dp(14));
        box.addView(tip);

        final EditText et = new EditText(this);
        et.setHint(I18n.t("卡密"));
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(et);

        TextView btn = new TextView(this);
        btn.setText(I18n.t("激活"));
        btn.setTextSize(15);
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(0xFF04121F);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF66D9FF);
        bg.setCornerRadius(dp(12));
        btn.setBackground(bg);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        bp.topMargin = dp(16);
        box.addView(btn, bp);
        btn.setOnClickListener(v -> {
            String code = et.getText() == null ? "" : et.getText().toString().trim();
            if (code.isEmpty()) { Toast.makeText(this, I18n.t("先把卡密贴进来"), Toast.LENGTH_SHORT).show(); return; }
            try {
                LicenseStore.activate(this, code);
                if (LicenseStore.isActive(this, null)) {
                    Toast.makeText(this, I18n.t("激活成功"), Toast.LENGTH_SHORT).show();
                    leaveAfterUnlock();
                } else {
                    Toast.makeText(this, I18n.t("这张卡用不了，检查是不是抄错或已过期"), Toast.LENGTH_LONG).show();
                }
            } catch (Throwable t) {
                Toast.makeText(this, I18n.t("激活失败：") + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
        // 简化版没有列表，input 也得给个非空对象，免得后面 refresh 之类再踩空
        if (input == null) input = et;
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        setContentView(sv);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == 7311) {
            try {
                boolean ok = r != null && r.length > 0 && r[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
                Toast.makeText(this, ok ? I18n.t("已开启到期提醒") : I18n.t("没有授权，到期提醒暂时发不出来"),
                        Toast.LENGTH_SHORT).show();
                recreate();
            } catch (Throwable ignored) {}
        }
    }

    /**
     * 5.6.75：解锁后怎么走。
     * 盖在工具页上的（cover）：直接 finish，用户回到原来那一页继续用，进度不丢；
     * 启动时被拦的：拉起主界面，这是正常入口。
     */
    private void leaveAfterUnlock() {
        if (isFinishing()) return;
        if (coverGate) {
            finish();
            return;
        }
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (Throwable ignored) {}
        finish();
    }

    /**
     * 5.6.75：硬闸状态下按返回键 = 退出 App，而不是退回被盖住的页面（退回去也会被立刻再拦一次，
     * 表现就是「一直自己弹回来」，反而更像卡死）。
     */
    @Override
    public void onBackPressed() {
        if (launchGate && !LicenseStore.isActive(this, null)) {
            finishAffinity();
            return;
        }
        super.onBackPressed();
    }

    /** 一进来就要登录卡密；已经有卡的人不打扰，只是页面顶部能看到状态。 */
    private void maybeLogin() {
        if (isFinishing()) return;
        // 5.6.71：被闸门拉起来的这一次，不管本地有没有过期卡/插件卡，都直接把登录框弹出来。
        // 原来判的是「一张卡都没存过」，于是「存了张过期卡」的机器会被静默当成已登录。
        if (launchGate) { askLogin(true); return; }
        if (!LicenseStore.all(this).isEmpty()) return;
        askLogin(true);
    }

    /** 5.6.68：一进 App 就弹卡密。命中的是「本机一张有效卡都没有」这种全新机器 */
    /**
     * 5.6.74：轻量判定，给 GateKeeper 在每次页面 resume 时用。
     * 与 needsGateReason 同一套规则，但不写 GateTrace——否则每切一个页面就往 SP 里记一条。
     */
    public static String gateRequired(Context c) {
        try {
            if (GateGuard.check(c)) return "BYPASS-CRASH";
            if (LicenseStore.isActive(c, null)) return "PASS";
            if (LicenseStore.bypassUntil(c) > System.currentTimeMillis()) return "BYPASS";
            return "GATE";
        } catch (Throwable t) {
            return "GATE-ERR:" + t.getClass().getSimpleName();
        }
    }

    static boolean needsGate(Context c) {
        return needsGateReason(c).startsWith("GATE");
    }

    /**
     * 5.6.71：闸门判定改成一个能说话的函数，返回原因码，同时留一条诊断。
     *
     * 原来 needsGate 里那句 catch { return false } 是「静默放行」：只要 SharedPreferences、
     * 卡密解析、I18n 任何一处抛异常（哪怕只是一次 OOM），闸门就整套失效，用户看到的就是
     * 「还是直接进主界面」。现在反过来——判定过程出任何错都按「要拦」处理（fail-closed），
     * 把异常写进诊断，人还能通过卡密页标题连点 5 下的逃生口进来。
     *
     * GATE   = 该拦（没可用本体卡 / 判定异常）
     * PASS   = 有可用本体卡
     * BYPASS = 开发者逃生口放行中
     */
    static String needsGateReason(Context c) {
        String code;
        try {
            // 5.6.72：先看上次拉卡密页到底有没有成功画出来。连续两次没画出来就说明闸门把 App 弄坏了，
            // 这种时候宁可临时放行 30 分钟，也不能让用户对着一个打不开的 App 干瞪眼。
            if (GateGuard.check(c)) {
                code = "BYPASS-CRASH";
            } else if (LicenseStore.isActive(c, null)) {
                code = "PASS";
            } else if (LicenseStore.bypassUntil(c) > System.currentTimeMillis()) {
                code = "BYPASS";
            } else {
                code = "GATE";
            }
        } catch (Throwable t) {
            code = "GATE-ERR:" + t.getClass().getSimpleName();
            try { DiagLog.mark("卡密", "gate-err", t.getClass().getSimpleName()); } catch (Throwable ignored) {}
        }
        try { GateTrace.record(c, code); } catch (Throwable ignored) {}
        return code;
    }

    /** 闸门判定留痕：让「到底是没拦还是拦了又放」这种问题下一次能直接查，不用靠猜。 */
    public static final class GateTrace {
        private static final String PREF = "ik_gate_trace";

        static void record(Context c, String code) {
            try {
                android.content.SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                int n = sp.getInt("n", 0) + 1;
                sp.edit().putString("last", code)
                        .putLong("lastAt", System.currentTimeMillis())
                        .putInt("n", n)
                        .apply();
            } catch (Throwable ignored) {}
        }

        /** 「我的 → 崩溃记录」里展示的一行。 */
        public static String describe(Context c) {
            try {
                android.content.SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                String last = sp.getString("last", "");
                long at = sp.getLong("lastAt", 0);
                int n = sp.getInt("n", 0);
                if (last.isEmpty()) return I18n.t("还没有记录（更新后第一次冷启动会写）");
                String when = at == 0 ? "--" : new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                        .format(new java.util.Date(at));
                String meaning = last.startsWith("GATE") ? I18n.t("启动被卡密页拦住")
                        : ("BYPASS".equals(last) ? I18n.t("逃生口放行中") : I18n.t("已激活，直接进主界面"));
                return when + " · " + meaning + " · " + last + " · #" + n;
            } catch (Throwable t) {
                return "--";
            }
        }
    }

    /**
     * 5.6.72：闸门防变砖守卫。
     *
     * 硬闸把「进主界面」这条路完全交给了卡密页，于是卡密页一旦渲染失败（主题、玻璃样式、公告条任一抛异常），
     * App 就等于彻底打不开。这里用一个标记文件做存活探针：
     *   拉起卡密页之前 arm() 落标记；卡密页画完 ok() 删标记；
     *   下次判定时标记还在 = 上次卡密页没活下来。累计两次就自动放行 30 分钟并记诊断。
     */
    public static final class GateGuard {
        private static final String MARKER = "gate-page.pending";
        private static final String PREF = "ik_gate_guard";

        private static java.io.File marker(Context c) {
            java.io.File dir = c.getFilesDir();
            return dir == null ? null : new java.io.File(dir, MARKER);
        }

        public static void arm(Context c) {
            try {
                java.io.File f = marker(c);
                if (f == null) return;
                java.io.FileOutputStream o = new java.io.FileOutputStream(f, false);
                o.write(1);
                o.getFD().sync();
                o.close();
            } catch (Throwable ignored) {}
        }

        public static void ok(Context c) {
            try {
                java.io.File f = marker(c);
                if (f != null && f.exists()) f.delete();
                c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt("fail", 0).apply();
            } catch (Throwable ignored) {}
        }

        /** 返回 true 表示这次已经自动放行（调用方不用再拦）。 */
        public static boolean check(Context c) {
            try {
                java.io.File f = marker(c);
                if (f == null || !f.exists()) return false;
                f.delete();
                android.content.SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                int n = sp.getInt("fail", 0) + 1;
                sp.edit().putInt("fail", n).apply();
                DiagLog.mark("卡密", "gate-page-crash", "n=" + n);
                if (n >= 2) {
                    LicenseStore.setBypass(c, 30 * 60000L);
                    DiagLog.mark("卡密", "gate-auto-bypass", "n=" + n);
                    return true;
                }
            } catch (Throwable ignored) {}
            return false;
        }

        /** 给崩溃记录页看的一句话。 */
        public static String describe(Context c) {
            try {
                int n = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("fail", 0);
                long until = LicenseStore.bypassUntil(c);
                long left = until - System.currentTimeMillis();
                String s = n == 0 ? I18n.t("卡密页渲染正常")
                        : (I18n.t("卡密页失败 ") + n + I18n.t(" 次"));
                if (left > 0) s = s + I18n.t("，逃生放行中");
                return s;
            } catch (Throwable t) {
                return "--";
            }
        }
    }

    /** 登录卡密的弹窗。force=true 时不带「稍后」，取消即退出本页。 */
    private void askLogin(boolean force) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), 0);

        String fromClip = extractCode(clipText());
        final boolean autoFilled = fromClip.toUpperCase(java.util.Locale.US).startsWith("IK1-")
                && fromClip.length() >= 20;

        final EditText et = new EditText(this);
        et.setHint("IK1-XXXX-XXXX-…");
        et.setSingleLine(true);
        et.setTextSize(15);
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(0x668A94A6);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        if (autoFilled) {
            et.setText(fromClip);
            et.setSelection(fromClip.length());
        }
        box.addView(et);

        TextView paste = new TextView(this);
        paste.setText(t("从剪贴板粘贴"));
        paste.setTextSize(13);
        paste.setTextColor(0xFF66D9FF);
        paste.setPadding(0, dp(10), 0, dp(2));
        paste.setOnClickListener(v -> {
            String got = extractCode(clipText());
            if (got.isEmpty()) {
                Tools.snackbar(this, t("剪贴板里没有内容"), null, null);
                return;
            }
            et.setText(got);
            et.setSelection(got.length());
        });
        box.addView(paste);

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(t("登录卡密"))
                .setMessage(autoFilled
                        ? t("检测到剪贴板里的卡密，已自动填入，点「激活」即可。")
                        : (coverGate ? t("你刚才的页面被卡密闸门暂停了，激活后自动回到那一页。")
                                     : t("输入或粘贴卡密，点「激活」后即可使用。")))
                .setView(box)
                .setPositiveButton(t("激活"), null)
                .setNegativeButton(force ? t("退出") : t("取消"), null)
                .setCancelable(!force)
                .create();
        if (force) d.setCanceledOnTouchOutside(false);
        d.setOnShowListener(x -> {
            if (force) d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
                // 5.6.70：硬闸，不给「稍后再说」。不登录就退出 App，主界面根本不会渲染。
                d.dismiss();
                finishAffinity();
            });
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            et.requestFocus();
            et.setOnEditorActionListener((tv, action, ev) -> {
                d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                return true;
            });
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String code = extractCode(et.getText() == null ? "" : et.getText().toString());
                if (code.isEmpty()) {
                    et.setError(t("先把卡密贴进来"));
                    return;
                }
                try {
                    License.Info info = LicenseStore.activate(this, code);
                    d.dismiss();
                    input.setText("");
                    refresh();
                    // 5.6.70：启动闸门里激活成功就直接进主界面，不再让人多点一次「好」
                    if (launchGate && LicenseStore.isActive(this, null)) {
                        Toast.makeText(this, descOf(info).replace("\n", " · "), Toast.LENGTH_LONG).show();
                        ui.postDelayed(this::leaveAfterUnlock, 260);
                        return;
                    }
                    new AlertDialog.Builder(this)
                            .setTitle(t("激活成功"))
                            .setMessage(descOf(info))
                            .setPositiveButton(t("好"), null)
                            .show();
                } catch (License.Err e) {
                    new AlertDialog.Builder(this)
                            .setTitle(t("这张卡用不了"))
                            .setMessage(e.getMessage())
                            .setPositiveButton(t("知道了"), null)
                            .show();
                } catch (Throwable e) {
                    Tools.snackbar(this, t("激活失败：") + e, null, null);
                }
            });
        });
        d.show();
    }

    /** 只认开发者口令的逃生口：通过后放行 30 分钟，不写任何「已激活」假卡。 */
    private void devUnlock() {
        EditText et = new EditText(this);
        et.setHint(t("开发者密码"));
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(10), dp(20), 0);
        box.addView(et);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(t("开发者口令"))
                .setMessage(t("校验通过后放行 30 分钟，主界面可进。正式发版后请用卡密，不要长期挂着这个口子。"))
                .setView(box)
                .setPositiveButton(t("进入"), null)
                .setNegativeButton(t("取消"), null)
                .create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                final String pwd = et.getText() == null ? "" : et.getText().toString().trim();
                if (pwd.isEmpty()) { et.setError(t("先输口令")); return; }
                d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                new Thread(() -> {
                    boolean ok = false;
                    try { ok = AdminBridge.verifyPassword(this, pwd); } catch (Throwable ignored) {}
                    final boolean pass = ok;
                    ui.post(() -> {
                        if (isFinishing()) return;
                        if (pass) {
                            LicenseStore.setBypass(this, 30L * 60000L);
                            d.dismiss();
                            Toast.makeText(this, t("已放行 30 分钟"), Toast.LENGTH_SHORT).show();
                            leaveAfterUnlock();
                        } else {
                            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            et.setError(t("口令不正确"));
                        }
                    });
                }, "license-dev-unlock").start();
            });
        });
        d.show();
    }

    private String clipText() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            CharSequence s = cm == null || cm.getPrimaryClip() == null ? null
                    : cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (s != null && s.length() > 0) return s.toString().trim();
        } catch (Throwable ignored) {}
        return "";
    }

    /** 从一段随便的文字里（分享文案、聊天记录）把卡密抽出来。 */
    private String extractCode(String s) {
        if (s == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("IK1-[0-9A-Za-z\\-]{16,}").matcher(s);
        if (m.find()) return m.group().trim();
        return s.trim();
    }

    /** 列表里不裸露整串卡密，防截图外泄：前 8 位 + 后 4 位。 */
    private String mask(String code) {
        if (code == null) return "";
        String c = code.trim();
        if (c.length() <= 14) return c;
        return c.substring(0, 8) + "…" + c.substring(c.length() - 4);
    }

    private void copyCode(String code) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("IK license", code));
            Tools.snackbar(this, t("卡密已复制"), null, null);
        } catch (Throwable e) {
            Tools.snackbar(this, t("复制失败：") + e, null, null);
        }
    }

    private String descOf(License.Info info) {
        String what = info.kind == License.KIND_PLUGIN
                ? (t("插件 ") + (info.plugin.isEmpty() ? "?" : info.plugin))
                : t("IK 本体");
        String when = info.permanent ? t("永久有效")
                : tf("有效期至 %s（剩 %s 天）", License.dayStr(info.expire),
                     String.valueOf(Math.max(0, info.expire - License.dayOf(System.currentTimeMillis()))));
        return what + "\n" + when;
    }

    private int dp(float v) { return Tools.dp(this, v); }
    private String t(String zh) { return I18n.tr(this, zh); }
    private String tf(String tpl, Object... a) { return I18n.tf(this, tpl, a); }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(16));
        root.setBackground(Tools.bgWithGlow(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Tools.textColor(this));
        back.setPadding(dp(6), 0, dp(14), dp(2));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(t("卡密登录"));
        title.setTextSize(19);
        title.setTextColor(Tools.textColor(this));
        // 5.6.70：卡密成了硬闸，得给自己留一条只认开发者口令的暗道——
        // 标题连点 5 下弹口令框，校验通过放行 30 分钟（写进 LicenseStore.bypassUntil）。
        title.setOnClickListener(new View.OnClickListener() {
            private int hits = 0;
            private long last = 0;

            @Override
            public void onClick(View v) {
                long now = System.currentTimeMillis();
                if (now - last > 1200L) hits = 0;
                last = now;
                if (++hits < 5) return;
                hits = 0;
                devUnlock();
            }
        });
        bar.addView(title);
        root.addView(bar);

        stateTv = new TextView(this);
        stateTv.setTextSize(13);
        stateTv.setTextColor(0xFF66D9FF);
        stateTv.setPadding(dp(8), dp(6), dp(8), dp(10));
        root.addView(stateTv);

        // 5.6.76：到期状态用一条色带直接顶在页面上，不用用户自己算日期。
        // 剩 7 天内黄条、已过期红条、通知权限没开时给一句可点的提示（Android 13+ 要运行时授权）。
        try {
            View band = expiryBand();
            if (band != null) root.addView(band);
            View nudge = notifyNudge();
            if (nudge != null) root.addView(nudge);
        } catch (Throwable ignored) {}

        // 输入卡密
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14FFFFFF);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), 0x22FFFFFF);
        box.setBackground(bg);

        TextView lab = new TextView(this);
        lab.setText(t("登录卡密"));
        lab.setTextSize(13);
        lab.setTextColor(0xFFB9C4D6);
        box.addView(lab);

        input = new EditText(this);
        input.setHint("IK1-XXXX-XXXX-…");
        input.setHintTextColor(0x668A94A6);
        input.setTextColor(Color.WHITE);
        input.setTextSize(14);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        input.setOnEditorActionListener((tv, action, ev) -> {
            doActivate();
            return true;
        });
        input.setPadding(0, dp(8), 0, dp(8));
        box.addView(input);

        TextView go = new TextView(this);
        go.setText(t("激活"));
        go.setTextSize(15);
        go.setGravity(Gravity.CENTER);
        go.setTextColor(Color.WHITE);
        go.setPadding(0, dp(12), 0, dp(12));
        GradientDrawable gbg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF4A8CFF, 0xFF8B5CF6});
        gbg.setCornerRadius(dp(12));
        go.setBackground(gbg);
        go.setOnClickListener(v -> doActivate());
        box.addView(go);

        TextView paste = new TextView(this);
        paste.setText(t("从剪贴板粘贴"));
        paste.setTextSize(13);
        paste.setTextColor(0xFF66D9FF);
        paste.setGravity(Gravity.CENTER);
        paste.setPadding(0, dp(10), 0, dp(2));
        paste.setOnClickListener(v -> input.setText(clipText()));
        box.addView(paste);
        root.addView(box);

        stateTv.post(this::refreshState);

        // 已激活列表
        TextView h = new TextView(this);
        h.setText(t("已激活"));
        h.setTextSize(15);
        h.setTextColor(Tools.textColor(this));
        h.setPadding(dp(6), dp(18), dp(6), dp(8));
        root.addView(h);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        // 底部：在线兜底 + 开关
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setPadding(dp(6), dp(18), dp(6), dp(8));

        TextView sync = new TextView(this);
        sync.setText(t("联网核对一次"));
        sync.setTextSize(13);
        sync.setTextColor(0xFF66D9FF);
        sync.setPadding(0, dp(8), 0, dp(10));
        sync.setOnClickListener(v -> doSync());
        foot.addView(sync);

        TextView server = new TextView(this);
        server.setText(t("设置发卡服务器地址"));
        server.setTextSize(13);
        server.setTextColor(0xFF9AA6BA);
        server.setPadding(0, 0, 0, dp(10));
        server.setOnClickListener(v -> askServer());
        foot.addView(server);

        TextView export = new TextView(this);
        export.setText(t("导出卡密备份"));
        export.setTextSize(13);
        export.setTextColor(0xFF9AA6BA);
        export.setPadding(0, 0, 0, dp(10));
        export.setOnClickListener(v -> exportBackup());
        foot.addView(export);

        TextView note = new TextView(this);
        note.setText(t("卡密在本机离线校验：断网也能用，改了本地文件也骗不过签名。\n"
                + "联网时点「联网核对一次」会向发卡端确认是否作废；联不上不会影响已激活的功能。"));
        note.setTextSize(12);
        note.setTextColor(0xFF7E889B);
        note.setLineSpacing(dp(3), 1f);
        foot.addView(note);
        root.addView(foot);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        return sv;
    }

    private void doActivate() {
        String code = extractCode(input.getText() == null ? "" : input.getText().toString());
        if (code.isEmpty()) {
            Tools.snackbar(this, t("先把卡密贴进来"), null, null);
            return;
        }
        try {
            License.Info info = LicenseStore.activate(this, code);
            input.setText("");
            new AlertDialog.Builder(this)
                    .setTitle(t("激活成功"))
                    .setMessage(descOf(info))
                    .setPositiveButton(t("好"), null)
                    .show();
            refresh();
        } catch (License.Err e) {
            new AlertDialog.Builder(this)
                    .setTitle(t("这张卡用不了"))
                    .setMessage(e.getMessage())
                    .setPositiveButton(t("知道了"), null)
                    .show();
        } catch (Throwable e) {
            Tools.snackbar(this, t("激活失败：") + e, null, null);
        }
    }

    private void doSync() {
        Tools.snackbar(this, t("正在向服务器核对…"), null, null);
        new Thread(() -> {
            final String msg = LicenseStore.sync(this);
            ui.post(() -> {
                new AlertDialog.Builder(this)
                        .setTitle(t("核对结果"))
                        .setMessage(msg)
                        .setPositiveButton(t("知道了"), null)
                        .show();
                refresh();
            });
        }, "ik-license-sync").start();
    }

    /** 把本机所有卡密整理成一段文本，交给系统分享（换机、备份用）。 */
    private void exportBackup() {
        List<License.Info> cards = LicenseStore.all(this);
        if (cards.isEmpty()) {
            Tools.snackbar(this, t("还没有激活任何卡密"), null, null);
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(t("IK 卡密备份")).append(" · ")
          .append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                  .format(new java.util.Date())).append("\n\n");
        for (License.Info i : cards) {
            sb.append(descOf(i)).append("\n").append(i.code).append("\n\n");
        }
        sb.append(t("凭这些卡密可以在新机器上恢复授权；别发给陌生人。"));
        Intent it = new Intent(Intent.ACTION_SEND);
        it.setType("text/plain");
        it.putExtra(Intent.EXTRA_SUBJECT, t("IK 卡密备份"));
        it.putExtra(Intent.EXTRA_TEXT, sb.toString());
        try {
            startActivity(Intent.createChooser(it, t("导出卡密备份")));
        } catch (Throwable e) {
            Tools.snackbar(this, t("没有可用的分享应用"), null, null);
        }
    }

    private void askServer() {
        EditText et = new EditText(this);
        et.setText(LicenseStore.serverUrl(this));
        et.setHint("http://你的服务器:8787");
        et.setTextSize(14);
        new AlertDialog.Builder(this)
                .setTitle(t("发卡服务器地址"))
                .setView(et)
                .setPositiveButton(t("保存"), (d, w) -> {
                    LicenseStore.setServerUrl(this, et.getText() == null ? "" : et.getText().toString());
                    Tools.snackbar(this, t("已保存"), null, null);
                    refreshState();
                })
                .setNegativeButton(t("取消"), null)
                .show();
    }

    private void refresh() {
        refreshState();
        if (list == null) return;
        list.removeAllViews();
        List<License.Info> cards = LicenseStore.all(this);
        if (cards.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(this);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setPadding(dp(8), dp(10), dp(8), dp(10));
            TextView empty = new TextView(this);
            empty.setText(t("还没有激活任何卡密：本体和插件都能正常用，卡密只是授权凭证。"));
            empty.setTextSize(13);
            empty.setTextColor(0xFF7E889B);
            empty.setPadding(0, 0, 0, dp(10));
            emptyBox.addView(empty);
            TextView goLogin = new TextView(this);
            goLogin.setText(t("去登录卡密"));
            goLogin.setTextSize(14);
            goLogin.setGravity(Gravity.CENTER);
            goLogin.setTextColor(Color.WHITE);
            goLogin.setPadding(0, dp(11), 0, dp(11));
            GradientDrawable g2 = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFF4A8CFF, 0xFF8B5CF6});
            g2.setCornerRadius(dp(12));
            goLogin.setBackground(g2);
            goLogin.setOnClickListener(v -> askLogin(false));
            emptyBox.addView(goLogin);
            emptyBox.addView(remindBox());
            emptyBox.addView(deviceBox());
            list.addView(emptyBox);
            return;
        }
        java.util.Set<String> bad = LicenseStore.revoked(this);
        final int now = License.dayOf(System.currentTimeMillis());
        List<License.Info> ok = new java.util.ArrayList<>();
        List<License.Info> soon = new java.util.ArrayList<>();
        List<License.Info> dead = new java.util.ArrayList<>();
        for (License.Info info : cards) {
            boolean expired = !info.permanent && now > info.expire;
            if (bad.contains(info.code) || expired) dead.add(info);
            else if (!info.permanent && info.expire - now <= 7) soon.add(info);
            else ok.add(info);
        }
        java.util.Comparator<License.Info> byEnd = (a, b) -> Integer.compare(
                a.permanent ? Integer.MAX_VALUE : a.expire,
                b.permanent ? Integer.MAX_VALUE : b.expire);
        java.util.Collections.sort(ok, byEnd);
        java.util.Collections.sort(soon, byEnd);
        java.util.Collections.sort(dead, byEnd);

        // 顶部汇总
        LinearLayout sum = new LinearLayout(this);
        sum.setOrientation(LinearLayout.VERTICAL);
        sum.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable sbg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x334A8CFF, 0x228B5CF6});
        sbg.setCornerRadius(dp(14));
        sum.setBackground(sbg);
        TextView st = new TextView(this);
        st.setText(LicenseRemind.summary(this));
        st.setTextSize(13.5f);
        st.setTextColor(Color.WHITE);
        sum.addView(st);
        // 5.6.80：再写一行「下次检查时间」，让用户知道到期提醒确实在跑
        try {
            TextView next = new TextView(this);
            next.setText(LicenseRemind.nextAtText(this));
            next.setTextSize(11f);
            next.setTextColor(0xCCFFFFFF);
            next.setPadding(0, dp(4), 0, 0);
            sum.addView(next);
        } catch (Throwable ignored) {}
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = dp(12);
        list.addView(sum, slp);

        addGroup(t("可用"), ok, bad, now);
        addGroup(t("7 天内到期"), soon, bad, now);
        addGroup(t("已过期 / 已作废"), dead, bad, now);
        list.addView(remindBox());
        list.addView(deviceBox());
    }

    private void addGroup(String title, List<License.Info> group,
                          java.util.Set<String> bad, int now) {
        if (group.isEmpty()) return;
        TextView h = new TextView(this);
        h.setText(title + " · " + group.size());
        h.setTextSize(11.5f);
        h.setTextColor(0xFF7E889B);
        h.setPadding(dp(4), dp(2), dp(4), dp(8));
        list.addView(h);
        for (License.Info info : group) addCardRow(info, bad, now);
    }

    private void addCardRow(License.Info info, java.util.Set<String> bad, int now) {
        boolean expired = !info.permanent && now > info.expire;
        boolean revoked = bad.contains(info.code);
        int left = info.permanent ? -1 : Math.max(0, info.expire - now);
        boolean soon = !info.permanent && !expired && left <= 7;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x10FFFFFF);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), expired || revoked ? 0x33FF6B6B
                : soon ? 0x40FFB454 : 0x1AFFFFFF);
        row.setBackground(bg);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        String what = info.kind == License.KIND_PLUGIN
                ? t("插件 ") + (info.plugin.isEmpty() ? "?" : info.plugin)
                : t("IK 本体");
        name.setText(what + (revoked ? t(" · 已作废") : expired ? t(" · 已过期") : ""));
        name.setTextSize(14);
        name.setTextColor(revoked || expired ? 0xFFFF8A8A : Color.WHITE);
        top.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView tail = new TextView(this);
        tail.setText(info.permanent ? t("永久") : (tf("剩 %s 天", String.valueOf(left))));
        tail.setTextSize(12f);
        tail.setTypeface(Typeface.DEFAULT_BOLD);
        tail.setTextColor(revoked || expired ? 0xFFFF8A8A
                : info.permanent ? 0xFF3BD68A : soon ? 0xFFFFB454 : 0xFF9AA6BA);
        top.addView(tail);
        row.addView(top);

        // 到期进度条（永久卡不画）
        if (!info.permanent) {
            int total = Math.max(1, info.expire - info.issued);
            int used = Math.max(0, Math.min(total, now - info.issued));
            float ratio = Math.max(0.02f, Math.min(1f, used * 1f / total));
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            GradientDrawable track = new GradientDrawable();
            track.setColor(0x1AFFFFFF);
            track.setCornerRadius(dp(2));
            bar.setBackground(track);
            View fg = new View(this);
            GradientDrawable fgd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    revoked || expired ? new int[]{0xFF7F1D1D, 0xFFEF4444}
                            : soon ? new int[]{0xFFF59E0B, 0xFFEF4444}
                            : new int[]{0xFF22D3EE, 0xFF34D399});
            fgd.setCornerRadius(dp(2));
            fg.setBackground(fgd);
            bar.addView(fg, new LinearLayout.LayoutParams(0, dp(4), ratio));
            View rest = new View(this);
            bar.addView(rest, new LinearLayout.LayoutParams(0, dp(4), 1f - ratio));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(4));
            blp.topMargin = dp(8);
            row.addView(bar, blp);
        }

        TextView sub = new TextView(this);
        sub.setTextSize(12);
        String when = info.permanent ? t("永久有效")
                : tf("到期 %s · 剩 %s 天", License.dayStr(info.expire), String.valueOf(left));
        sub.setText(when + "\n" + mask(info.code));
        sub.setPadding(0, dp(6), 0, 0);
        sub.setTextColor(info.permanent || expired || revoked ? 0xFF9AA6BA
                : soon ? 0xFFFFB454 : 0xFF9AA6BA);
        sub.setOnClickListener(v -> {
            boolean full = sub.getText().toString().endsWith(info.code);
            sub.setText(when + "\n" + (full ? mask(info.code) : info.code));
        });
        sub.setOnLongClickListener(v -> {
            copyCode(info.code);
            return true;
        });
        row.addView(sub);

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, dp(8), 0, 0);

        TextView cp = new TextView(this);
        cp.setText(t("复制卡密"));
        cp.setTextSize(12);
        cp.setTextColor(0xFF66D9FF);
        cp.setPadding(0, 0, dp(18), 0);
        cp.setOnClickListener(v -> copyCode(info.code));
        acts.addView(cp);

        TextView renew = new TextView(this);
        renew.setText(t("复制续期信息"));
        renew.setTextSize(12);
        renew.setTextColor(0xFF66D9FF);
        renew.setPadding(0, 0, dp(18), 0);
        renew.setOnClickListener(v -> copyRenew(info));
        acts.addView(renew);

        TextView del = new TextView(this);
        del.setText(t("移除这张卡"));
        del.setTextSize(12);
        del.setTextColor(0xFF66D9FF);
        del.setPadding(0, 0, 0, 0);
        del.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(t("移除这张卡？"))
                .setMessage(t("只是从这台机器上删掉，卡本身没作废；重新贴回来还能用。"))
                .setPositiveButton(t("移除"), (d, w) -> {
                    LicenseStore.remove(this, info.code);
                    refresh();
                })
                .setNegativeButton(t("取消"), null)
                .show());
        acts.addView(del);
        row.addView(acts);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        list.addView(row, lp);
    }

    /** 续期时把「卡号 + 到期 + 设备号」一次复制给对方。 */
    private void copyRenew(License.Info info) {
        String what = info.kind == License.KIND_PLUGIN
                ? t("插件 ") + (info.plugin.isEmpty() ? "?" : info.plugin)
                : t("IK 本体");
        String txt = tf("续期申请：%s，卡号 %s，%s，设备号 %s", what, info.code,
                info.permanent ? t("永久有效") : tf("到期 %s", License.dayStr(info.expire)),
                LicenseStore.deviceId(this));
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("ik-license", txt));
            Tools.snackbar(this, t("续期信息已复制，直接发给发卡方"), null, null);
        } catch (Throwable e) {
            Tools.snackbar(this, t("复制失败：") + e, null, null);
        }
    }

    /** 到期提醒开关。 */
    private View remindBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x0DFFFFFF);
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView lab = new TextView(this);
        lab.setText(t("到期前 7 / 3 / 1 天提醒一次"));
        lab.setTextSize(13f);
        lab.setTextColor(Color.WHITE);
        col.addView(lab);
        TextView note = new TextView(this);
        note.setText(t("每天 09:00 检查一次本地卡密，不联网也能算"));
        note.setTextSize(11.5f);
        note.setTextColor(0xFF7E889B);
        note.setPadding(0, dp(4), 0, 0);
        col.addView(note);
        box.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView sw = new TextView(this);
        boolean on = LicenseRemind.enabled(this);
        sw.setText(on ? t("已开") : t("已关"));
        sw.setTextSize(12f);
        sw.setTypeface(Typeface.DEFAULT_BOLD);
        sw.setGravity(Gravity.CENTER);
        sw.setPadding(dp(12), dp(6), dp(12), dp(6));
        sw.setTextColor(on ? 0xFF0A1020 : Color.WHITE);
        sw.setBackground(on ? Tools.pillButton(this, 28, true) : Tools.liquidGlassCard(this, 14));
        sw.setOnClickListener(v -> {
            boolean now = LicenseRemind.enabled(this);
            if (!now && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                LicenseRemind.setEnabled(this, true);
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 0x91);
            } else {
                LicenseRemind.setEnabled(this, !now);
            }
            boolean after = LicenseRemind.enabled(this);
            sw.setText(after ? t("已开") : t("已关"));
            sw.setTextColor(after ? 0xFF0A1020 : Color.WHITE);
            sw.setBackground(after ? Tools.pillButton(this, 28, true)
                    : Tools.liquidGlassCard(this, 14));
        });
        box.addView(sw);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        box.setLayoutParams(lp);
        return box;
    }

    /** 本机设备号：换机或被服务器要求绑定时要报这个。 */
    private View deviceBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x0DFFFFFF);
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        TextView lab = new TextView(this);
        lab.setText(t("本机设备号（换机绑定、找发卡方核对时报这个）"));
        lab.setTextSize(12f);
        lab.setTextColor(0xFF7E889B);
        box.addView(lab);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(6), 0, 0);
        TextView id = new TextView(this);
        id.setText(LicenseStore.deviceId(this));
        id.setTextSize(13f);
        id.setTypeface(Typeface.MONOSPACE);
        id.setTextColor(Color.WHITE);
        line.addView(id, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView cp = new TextView(this);
        cp.setText(t("复制"));
        cp.setTextSize(12f);
        cp.setTextColor(0xFF66D9FF);
        cp.setOnClickListener(v -> {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("ik-device",
                        LicenseStore.deviceId(this)));
                Tools.snackbar(this, t("设备号已复制"), null, null);
            } catch (Throwable e) {
                Tools.snackbar(this, t("复制失败：") + e, null, null);
            }
        });
        line.addView(cp);
        box.addView(line);
        return box;
    }

    private void refreshState() {
        if (stateTv == null) return;
        String body = LicenseStore.word(this, "");
        StringBuilder sb = new StringBuilder();
        sb.append(t("本体：")).append(body);
        java.util.List<String> plugins = new java.util.ArrayList<>();
        for (License.Info i : LicenseStore.all(this)) {
            if (i.kind == License.KIND_PLUGIN && !i.plugin.isEmpty() && !plugins.contains(i.plugin)) {
                plugins.add(i.plugin);
            }
        }
        if (!plugins.isEmpty()) {
            sb.append("\n").append(t("插件："));
            for (int i = 0; i < plugins.size(); i++) {
                if (i > 0) sb.append(" · ");
                sb.append(plugins.get(i)).append(" ").append(LicenseStore.word(this, plugins.get(i)));
            }
        }
        int soon = 0, over = 0;
        int today = License.dayOf(System.currentTimeMillis());
        for (License.Info i : LicenseStore.all(this)) {
            if (i.permanent) continue;
            int left = i.expire - today;
            if (left <= 0) over++;
            else if (left <= 7) soon++;
        }
        if (over > 0) sb.append("\n").append(tf("有 %s 张卡已过期", String.valueOf(over)));
        if (soon > 0) sb.append("\n").append(tf("有 %s 张卡将在 7 天内到期，记得续", String.valueOf(soon)));
        String server = LicenseStore.serverUrl(this);
        sb.append("\n").append(server.isEmpty() ? t("服务器：未配置（只做离线校验）")
                : t("服务器：") + server);
        long last = LicenseStore.lastSync(this);
        if (last > 0) {
            sb.append(" · ").append(t("上次核对 ")
                    + new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                    .format(new java.util.Date(last)));
        }
        stateTv.setText(sb.toString());
    }
}
