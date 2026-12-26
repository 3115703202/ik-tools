package com.roomarchive.server;

import android.Manifest;
import java.io.File;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 模拟通话 · 悬浮来电界面。
 * 默认走「本机模拟」：铃声 / 震动 / TTS / 计时，不产生真实通话；
 * 只有系统允许时才尝试 Telecom 通道，失败会明确标注「本机模式」。
 */
public class SimCallActivity extends BaseActivity implements TextToSpeech.OnInitListener {

    private static final String PREF = "ik_simcall";
    private static final int REQ_CONTACT = 21, REQ_AVATAR = 22, REQ_RING = 23, REQ_PHONE_STATE = 24;
    private static SimCallActivity INSTANCE;
    /** 页面是否在前台：决定"模拟来电"走页面内界面，还是走全屏悬浮层 */
    static boolean VISIBLE = false;

    public static SimCallActivity current() { return INSTANCE; }

    /**
     * 从系统来电界面点了接听后把页面拉起来（v5.5.147）。
     * 走系统来电界面时 IK 自己没弹全屏页，接听后需要对白、录音、计时照旧，
     * 所以这里带 answered=true 进来，页面直接落到通话中。
     */
    public static void startAnswered(Context c, String name, String number) {
        try {
            Intent i = new Intent(c, SimCallActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra("incoming", true);
            i.putExtra("answered", true);
            i.putExtra("name", name);
            i.putExtra("number", number);
            c.startActivity(i);
        } catch (Throwable ignored) {}
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    private FrameLayout root;
    private LinearLayout setupLayer;
    private FrameLayout callLayer;
    private EditText etNumber, etName, etCarrier;
    private TextView callName, callNumber, callState, avatar, btnMute, btnSpeaker, localBadge;
    private TextView accountState, recordBtn, keypadToggle, secondText;
    private TextView popLine, swipeHint;
    private int spoken;
    private PowerManager.WakeLock proxWake;
    private String verName = "";
    private TextView sysBtn;
    private TextView systemToggle;
    private LinearLayout keypad;
    private ImageView avatarImg;
    private SignalView signal;
    private String pendingName = "张三", pendingNumber = "13800138000";
    private String script = "喂，你好，我这边信号有点不太好，你再说一遍。";
    /** 对白场景：0 自定义，其余为内置剧本（每段 3 句，第二通接下半段） */
    private int sceneIdx;
    private boolean autoTalk = true;
    private float talkRate = 1f;
    private int lineIdx;
    private String[] curLines;
    private boolean secondScene;
    private TextView subtitle;
    private TextView carrierText;
    private TextView scenePreview;
    private boolean ttsLangMissing;
    private float voicePitch = 1f;
    private int noiseLevel = 1;
    private boolean onHold;
    private boolean myVoice = true;
    private boolean manualPace = false;
    private android.media.MediaRecorder recorder;
    private String recPath;
    private long recAt;
    private String pendingRec;
    private android.media.MediaPlayer recPlayer;
    private TextView btnNextRef;
    private static final int NOTI_ONGOING = 2002;
    private TextView btnSilenceRing;
    private final java.util.List<String> saidLines = new java.util.ArrayList<>();
    private int holdTone;
    private TextView btnHold;
    private TextView statLine;
    private android.telephony.PhoneStateListener psl;
    private long statCount;
    private long statSeconds;
    private AudioManager.OnAudioFocusChangeListener afListener;

    private static final String[][] SCENES = {
            // name, 第一通三句, 第二通三句
            {"快递", "喂，你的快递到楼下了，能下来拿一下吗？", "是个文件袋，要本人签收。", "我等你五分钟，超时就放驿站了。",
                    "刚才忘了说，还有一个大件在车上。", "要搬上去吗？加十块钱。", "那我给你放门口了。"},
            {"外卖", "你好，你的外卖到了，在小区门口。", "保安不让进，你下来拿一下。", "汤有点洒了，我给你换一份？",
                    "那份已经重新做了，五分钟到。", "多送了你一个卤蛋。", "麻烦给个好评。"},
            {"领导", "小张，那个方案改完了吗？", "客户明天早上要看，今晚发我。", "顺便把数据也核一遍。",
                    "对了，明天的会你也参加。", "九点，别迟到。", "把上周的报表一起带上。"},
            {"推销", "您好，我们是某某银行的，有个低息贷款了解一下？", "只要身份证就能办，当天放款。", "不需要也没关系，先加个微信？",
                    "最后确认一下，真的不考虑吗？", "那我不打扰您了。", "祝您生活愉快。"},
            {"家人", "吃饭了没有？", "天冷了，记得加件衣服。", "周末回来一趟吧，你妈做了你爱吃的。",
                    "车票买了吗？", "到了给我说一声。", "路上注意安全。"},
            {"面试通知", "您好，这里是某某公司人事部。", "您投的岗位我们看了，想约个面试。", "周四下午两点方便吗？",
                    "地点发您短信了。", "带一份简历和身份证。", "到了前台说找我就行。"},
            {"骚扰/练拒绝", "喂，是本人吗？你有个包裹涉嫌违规。", "需要你配合核查，先转账到安全账户。", "不配合我们要报警了。",
                    "你确定要挂电话？", "后果自负。", "嘟——"}
    };
    private int delaySec = 0, skin = 0, vibrateMode = 0;
    private boolean ringing, connected, muted, speaker, recordOn, autoHangup, keepOn, fadeRing, secondCall, demoMode;
    /** v5.5.199：先静音铺界面、等探针判定再响铃 */
    private boolean silentRing = false;
    private boolean systemMode = true;
    /** v5.5.130：true = 来电交给系统通话样式通知渲染；false = IK 自己画全屏界面 */
    private boolean uiSystem = true;
    private TextView uiToggle;
    private TextView heatLine;
    private long connectAt, ringAt;
    private MediaPlayer ringPlayer;
    private ToneGenerator tone;
    private Vibrator vibrator;
    private TextToSpeech tts;
    private boolean ttsReady;
    private AudioTrack noise;
    private int savedRingVol = -1;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!connected) return;
            long s = (System.currentTimeMillis() - connectAt) / 1000;
            callState.setText(String.format(Locale.US, "通话中 %02d:%02d", s / 60, s % 60));
            if (autoHangup && s >= 300) {
                toast("已达 5 分钟，自动挂断");
                hangUp(true);
                return;
            }
            if (recordOn && recAt > 0) {
                long rs = (System.currentTimeMillis() - recAt) / 1000;
                recordBtn.setText("● " + String.format(Locale.US, "%02d:%02d", rs / 60, rs % 60));
            }
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        INSTANCE = this;
        sp = getSharedPreferences(PREF, MODE_PRIVATE);
        skin = sp.getInt("skin", 0);
        vibrateMode = sp.getInt("vib_mode", 0);
        script = sp.getString("script", script);
        sceneIdx = sp.getInt("scene", 0);
        autoTalk = sp.getBoolean("auto_talk", true);
        talkRate = sp.getFloat("talk_rate", 1f);
        voicePitch = sp.getFloat("voice_pitch", 1f);
        noiseLevel = sp.getInt("noise_level", 1);
        myVoice = sp.getBoolean("my_voice", true);
        manualPace = sp.getBoolean("manual_pace", false);
        statCount = sp.getLong("stat_count", 0);
        statSeconds = sp.getLong("stat_seconds", 0);
        autoHangup = sp.getBoolean("auto_hangup", false);
        secondCall = sp.getBoolean("second_call", false);
        fadeRing = sp.getBoolean("fade_ring", true);
        systemMode = sp.getBoolean("system_mode", true);
        // v5.5.199：默认走 IK 全屏。系统通话样式通知在 MIUI/HyperOS 上只会给横幅甚至不给，
        // 想要系统界面的人可以在开关里主动切过去（那一档另有 1.8 秒探针兜底）。
        uiSystem = !"overlay".equals(sp.getString("ui_mode", "system"));
        // 进页面先把上一版可能留下的「点不开的返回通话」清掉，并复位被它按住的音频模式
        SimCallConnectionService.abortStale(this);
        SimCallConnectionService.ensureRegistered(this);
        tts = new TextToSpeech(this, this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyLockScreenFlags();
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF061020);
        buildSetup();
        buildCallLayer();
        setContentView(root);
        createShortcut();
        if (getIntent() != null) {
            if (getIntent().getBooleanExtra("quick", false)) {
                etNumber.setText(sp.getString("last_number", "13800138000"));
                etName.setText(sp.getString("last_name", "张三"));
            }
            if (getIntent().getBooleanExtra("incoming", false)) {
                final String n = getIntent().getStringExtra("name");
                final String no = getIntent().getStringExtra("number");
                final boolean answered = getIntent().getBooleanExtra("answered", false);
                ui.post(() -> showIncomingUi(n, no));
                if (answered) {
                    // 从全屏悬浮层点了接听进来的：界面上来就直接进通话中
                    ui.postDelayed(() -> {
                        if (ringing) acceptCall();
                    }, 260);
                }
            }
        }
    }

    // ===================== 设置页 =====================

    private void buildSetup() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(Tools.bgWithGlow(this));
        setupLayer = new LinearLayout(this);
        setupLayer.setOrientation(LinearLayout.VERTICAL);
        setupLayer.setPadding(dp(18), dp(18), dp(18), dp(30));
        scroll.addView(setupLayer);

        TextView title = new TextView(this);
        title.setText("模拟通话");
        title.setTextSize(24);
        title.setTextColor(Tools.textColor(this));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        Icons.attachToText(title, "phone", Tools.textColor(this), 22, 8);
        setupLayer.addView(title);

        TextView sub = new TextView(this);
        sub.setText("本机全屏来电 · 铃声 / 接听通话 / 通话计时 · 支持系统拨号（仅默认拨号应用）");
        sub.setTextSize(12);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(4), 0, dp(10));
        setupLayer.addView(sub);

        accountState = new TextView(this);
        accountState.setTextSize(11);
        accountState.setTextColor(Tools.subTextColor(this));
        accountState.setPadding(0, dp(2), 0, dp(2));
        accountState.setOnClickListener(v -> openSystemPhoneAccounts());
        // v5.5.194：长按直接出「一键诊断」，不用再进菜单找
        accountState.setOnLongClickListener(v -> {
            runSelfCheck();
            return true;
        });
        setupLayer.addView(accountState);

        try {
            verName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {}
        popLine = new TextView(this);
        popLine.setTextSize(11);
        popLine.setTextColor(Tools.subTextColor(this));
        popLine.setPadding(0, dp(2), 0, dp(2));
        popLine.setOnClickListener(v -> showPopupDiag());
        setupLayer.addView(popLine);
        refreshPopLine();

        LinearLayout accRow = new LinearLayout(this);
        accRow.setOrientation(LinearLayout.HORIZONTAL);
        accRow.setGravity(Gravity.CENTER_VERTICAL);
        sysBtn = chip("通话账号 · 自检 · 清理");
        sysBtn.setOnClickListener(v -> showAccountMenu());
        accRow.addView(sysBtn, new LinearLayout.LayoutParams(-2, -2));
        TextView diagBtn = chip("自检");
        diagBtn.setOnClickListener(v -> runSelfCheck());
        LinearLayout.LayoutParams diagLp = new LinearLayout.LayoutParams(-2, -2);
        diagLp.leftMargin = dp(8);
        accRow.addView(diagBtn, diagLp);
        LinearLayout.LayoutParams sysLp = new LinearLayout.LayoutParams(-2, -2);
        sysLp.topMargin = dp(4);
        setupLayer.addView(accRow, sysLp);
        refreshAccountState();

        // 头像 + 联系人
        LinearLayout idRow = new LinearLayout(this);
        idRow.setOrientation(LinearLayout.HORIZONTAL);
        idRow.setGravity(Gravity.CENTER_VERTICAL);
        idRow.setPadding(0, dp(12), 0, dp(4));

        FrameLayout avWrap = new FrameLayout(this);
        avatar = new TextView(this);
        avatar.setText("张");
        avatar.setTextColor(Color.WHITE);
        avatar.setTextSize(26);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        GradientDrawable avBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF38BDF8, 0xFF2563EB, 0xFF7C3AED});
        avBg.setShape(GradientDrawable.OVAL);
        avatar.setBackground(avBg);
        avWrap.addView(avatar, new FrameLayout.LayoutParams(dp(62), dp(62)));
        avatarImg = new ImageView(this);
        GradientDrawable clip = new GradientDrawable();
        clip.setShape(GradientDrawable.OVAL);
        clip.setColor(Color.WHITE);
        avatarImg.setBackground(clip);
        avatarImg.setClipToOutline(true);
        avatarImg.setVisibility(View.GONE);
        avatarImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avWrap.addView(avatarImg, new FrameLayout.LayoutParams(dp(62), dp(62)));
        idRow.addView(avWrap);

        LinearLayout idCol = new LinearLayout(this);
        idCol.setOrientation(LinearLayout.VERTICAL);
        idCol.setPadding(dp(12), 0, 0, 0);
        TextView pickContact = chip("从通讯录选人");
        pickContact.setOnClickListener(v -> pickContact());
        idCol.addView(pickContact);
        TextView pickAvatar = chip("选头像图片");
        pickAvatar.setOnClickListener(v -> pickAvatar());
        idCol.addView(pickAvatar);
        idRow.addView(idCol);
        setupLayer.addView(idRow);

        setupLayer.addView(label("来电号码"));
        etNumber = input("13800138000", InputType.TYPE_CLASS_PHONE);
        setupLayer.addView(etNumber);

        recentBox = new LinearLayout(this);
        recentBox.setOrientation(LinearLayout.HORIZONTAL);
        recentBox.setPadding(0, dp(6), 0, 0);
        // 「最近」最多 4 个胶囊，窄屏直接排会顶出屏幕右边，套一层横滑
        android.widget.HorizontalScrollView recentScroll = new android.widget.HorizontalScrollView(this);
        recentScroll.setHorizontalScrollBarEnabled(false);
        recentScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        recentScroll.addView(recentBox);
        setupLayer.addView(recentScroll);
        refreshRecent();

        setupLayer.addView(label("来电名称"));
        etName = input("张三", InputType.TYPE_CLASS_TEXT);
        setupLayer.addView(etName);

        setupLayer.addView(label("运营商 / 归属地标签（可留空）"));
        etCarrier = input("中国移动 · 广东茂名", InputType.TYPE_CLASS_TEXT);
        setupLayer.addView(etCarrier);

        setupLayer.addView(label("来电皮肤"));
        LinearLayout skins = new LinearLayout(this);
        skins.setOrientation(LinearLayout.HORIZONTAL);
        String[] skinNames = {"iOS 全屏", "安卓悬浮卡", "MIUI 风"};
        for (int i = 0; i < skinNames.length; i++) {
            final int idx = i;
            TextView c = chip(skinNames[i]);
            c.setBackground(Tools.tintPill(this, skin == i ? Tools.accentColor(this) : 0x33FFFFFF, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                skin = idx;
                sp.edit().putInt("skin", skin).apply();
                for (int k = 0; k < skins.getChildCount(); k++) {
                    skins.getChildAt(k).setBackground(Tools.tintPill(this,
                            k == skin ? Tools.accentColor(this) : 0x33FFFFFF, 12));
                }
                applySkin();
            });
            skins.addView(c);
        }
        setupLayer.addView(skins);

        setupLayer.addView(label("来电时间"));
        // 五个选项五等分在 360dp 屏上每个只剩 64dp，扣掉内边距只剩 44dp 放字，
        // 「自定义」「15秒」在系统字体放大后必被截断——改成横滑、各按内容宽
        android.widget.HorizontalScrollView delayScroll = new android.widget.HorizontalScrollView(this);
        delayScroll.setHorizontalScrollBarEnabled(false);
        delayScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout delays = new LinearLayout(this);
        delays.setOrientation(LinearLayout.HORIZONTAL);
        String[] ds = {"立即", "5秒", "15秒", "30秒", "自定义"};
        int[] dv = {0, 5, 15, 30, -1};
        final LinearLayout delayRow = delays;
        for (int i = 0; i < ds.length; i++) {
            final int idx = i;
            TextView c = chip(ds[i]);
            c.setBackground(Tools.tintPill(this, delaySec == dv[i] ? Tools.accentColor(this) : 0x33FFFFFF, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                if (dv[idx] < 0) {
                    askDelay();
                    return;
                }
                delaySec = dv[idx];
                for (int k = 0; k < delayRow.getChildCount(); k++) {
                    delayRow.getChildAt(k).setBackground(Tools.tintPill(this,
                            k == idx ? Tools.accentColor(this) : 0x33FFFFFF, 12));
                }
            });
            delays.addView(c, lp);
        }
        delayScroll.addView(delays);
        setupLayer.addView(delayScroll);

        setupLayer.addView(label("对话场景（接听后自动往下说）"));
        android.widget.HorizontalScrollView sceneScroll = new android.widget.HorizontalScrollView(this);
        sceneScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sceneRow = new LinearLayout(this);
        sceneRow.setOrientation(LinearLayout.HORIZONTAL);
        final java.util.List<TextView> sceneChips = new java.util.ArrayList<>();
        final int MY_SCENE = SCENES.length + 1;
        String[] names = new String[SCENES.length + 2];
        names[0] = "自定义";
        for (int i = 0; i < SCENES.length; i++) names[i + 1] = SCENES[i][0];
        names[MY_SCENE] = "我的剧本";
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView c = chip(names[i]);
            c.setOnClickListener(v -> {
                if (idx == MY_SCENE) { editCustomScript(); return; }
                sceneIdx = idx;
                sp.edit().putInt("scene", sceneIdx).apply();
                for (int k = 0; k < sceneChips.size(); k++) {
                    sceneChips.get(k).setBackground(Tools.tintPill(this,
                            k == idx ? Tools.accentColor(this) : 0x33FFFFFF, 12));
                }
                updateScenePreview();
                toast(idx == 0 ? "自定义：用下面那行台词" : "场景已切换：" + names[idx]);
            });
            c.setBackground(Tools.tintPill(this, i == sceneIdx ? Tools.accentColor(this) : 0x33FFFFFF, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            sceneRow.addView(c, lp);
            sceneChips.add(c);
        }
        sceneScroll.addView(sceneRow);
        setupLayer.addView(sceneScroll);

        scenePreview = new TextView(this);
        scenePreview.setTextSize(11);
        scenePreview.setTextColor(0xFF9FB3C8);
        scenePreview.setLineSpacing(dp(2), 1f);
        scenePreview.setPadding(dp(12), dp(8), dp(12), dp(8));
        scenePreview.setBackground(Tools.glassCard(this, 12));
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(-1, -2);
        prevLp.topMargin = dp(6);
        setupLayer.addView(scenePreview, prevLp);
        updateScenePreview();

        android.widget.HorizontalScrollView talkScroll = new android.widget.HorizontalScrollView(this);
        talkScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout talkRow = new LinearLayout(this);
        talkRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView autoChip = chip(autoTalk ? "自动对白：开" : "自动对白：关");
        autoChip.setOnClickListener(v -> {
            autoTalk = !autoTalk;
            sp.edit().putBoolean("auto_talk", autoTalk).apply();
            autoChip.setText(autoTalk ? "自动对白：开" : "自动对白：关");
        });
        TextView rateChip = chip("语速：" + rateLabel(talkRate));
        rateChip.setOnClickListener(v -> {
            talkRate = talkRate >= 1.2f ? 0.85f : (talkRate < 0.95f ? 1f : 1.2f);
            sp.edit().putFloat("talk_rate", talkRate).apply();
            rateChip.setText("语速：" + rateLabel(talkRate));
            applyRate();
        });
        TextView pitchChip = chip("音色：" + pitchLabel(voicePitch));
        pitchChip.setOnClickListener(v -> {
            if (voicePitch > 1.1f) voicePitch = 1f;
            else if (voicePitch >= 0.95f) voicePitch = 0.82f;
            else if (voicePitch >= 0.75f) voicePitch = 1.22f;
            else voicePitch = 0.6f;
            sp.edit().putFloat("voice_pitch", voicePitch).apply();
            pitchChip.setText("音色：" + pitchLabel(voicePitch));
            applyRate();
            toast("音色：" + pitchLabel(voicePitch));
        });
        talkRow.addView(autoChip);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.leftMargin = dp(6);
        talkRow.addView(rateChip, rlp);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = dp(6);
        talkRow.addView(pitchChip, plp);

        TextView myChip = chip(myVoice ? "我也说话：开" : "我也说话：关");
        myChip.setOnClickListener(v -> {
            myVoice = !myVoice;
            sp.edit().putBoolean("my_voice", myVoice).apply();
            myChip.setText(myVoice ? "我也说话：开" : "我也说话：关");
            toast(myVoice ? "对白之间会插「嗯，你说」" : "只播对方的话");
        });
        LinearLayout.LayoutParams mvp = new LinearLayout.LayoutParams(-2, -2);
        mvp.leftMargin = dp(6);
        talkRow.addView(myChip, mvp);

        TextView paceChip = chip(manualPace ? "节奏：手动（练）" : "节奏：自动");
        paceChip.setOnClickListener(v -> {
            manualPace = !manualPace;
            sp.edit().putBoolean("manual_pace", manualPace).apply();
            paceChip.setText(manualPace ? "节奏：手动（练）" : "节奏：自动");
            toast(manualPace ? "对方说一句就停，等你接话后点「下一句」" : "对白自动连续播放");
        });
        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(-2, -2);
        pcp.leftMargin = dp(6);
        talkRow.addView(paceChip, pcp);
        talkScroll.addView(talkRow);
        setupLayer.addView(talkScroll);

        setupLayer.addView(label("接听后朗读的台词（自定义时用这行）"));
        etCarrier.setHint("运营商标签");
        EditText etScript = input(script, InputType.TYPE_CLASS_TEXT);
        etScript.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                script = e.toString().trim();
                if (sceneIdx == 0) updateScenePreview();
            }
        });
        etScript.setOnFocusChangeListener((v, has) -> {
            if (!has) {
                script = etScript.getText().toString().trim();
                if (script.isEmpty()) script = "喂，你好。";
                sp.edit().putString("script", script).apply();
            }
        });
        setupLayer.addView(etScript);

        setupLayer.addView(label("铃声"));
        LinearLayout rings = new LinearLayout(this);
        rings.setOrientation(LinearLayout.HORIZONTAL);
        String[] ringNames = {"系统铃声", "仅震动", "自定义音频"};
        for (int i = 0; i < ringNames.length; i++) {
            final int idx = i;
            TextView c = chip(ringNames[i]);
            c.setBackground(Tools.tintPill(this, sp.getInt("ring", 0) == i ? Tools.accentColor(this) : 0x33FFFFFF, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                if (idx == 2) { pickRing(); return; }
                sp.edit().putInt("ring", idx).apply();
                for (int k = 0; k < rings.getChildCount(); k++) {
                    rings.getChildAt(k).setBackground(Tools.tintPill(this,
                            k == idx ? Tools.accentColor(this) : 0x33FFFFFF, 12));
                }
            });
            rings.addView(c);
        }
        setupLayer.addView(rings);

        setupLayer.addView(label("震动节奏"));
        LinearLayout vibs = new LinearLayout(this);
        vibs.setOrientation(LinearLayout.HORIZONTAL);
        String[] vibNames = {"长震", "短震", "不震动"};
        for (int i = 0; i < vibNames.length; i++) {
            final int idx = i;
            TextView c = chip(vibNames[i]);
            c.setBackground(Tools.tintPill(this, vibrateMode == i ? Tools.accentColor(this) : 0x33FFFFFF, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                vibrateMode = idx;
                sp.edit().putInt("vib_mode", idx).apply();
                for (int k = 0; k < vibs.getChildCount(); k++) {
                    vibs.getChildAt(k).setBackground(Tools.tintPill(this,
                            k == idx ? Tools.accentColor(this) : 0x33FFFFFF, 12));
                }
            });
            vibs.addView(c);
        }
        setupLayer.addView(vibs);

        setupLayer.addView(label("其他"));

        // 全屏悬浮层通道：真正决定"点了模拟来电会不会看到画面"的就是这一项
        heatLine = new TextView(this);
        heatLine.setTextSize(12.5f);
        heatLine.setPadding(dp(12), dp(11), dp(12), dp(11));
        heatLine.setBackground(Tools.glassCard(this, 12));
        LinearLayout.LayoutParams hlp2 = new LinearLayout.LayoutParams(-1, -2);
        hlp2.topMargin = dp(4);
        heatLine.setLayoutParams(hlp2);
        heatLine.setOnClickListener(v -> {
            if (!SimCallOverlay.supported(this)) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + getPackageName())));
                    toast("把「显示在其他应用上层」打开，全屏来电就能铺满屏幕");
                } catch (Throwable t) {
                    toast("打不开悬浮窗设置，去系统设置里搜「悬浮窗」");
                }
            } else {
                showPopupDiag();
            }
        });
        setupLayer.addView(heatLine);
        refreshHeatLine();

        // v5.5.199：体检卡。小米那台弹不出来不是权限没给一遍就行，
        // 是「悬浮窗 / 后台弹出界面 / 全屏通知 / 电池白名单」四件事各管一段，
        // 所以这里逐项列出可查到的状态，并且每行点一下就跳到对应的系统页。
        devBox = new LinearLayout(this);
        devBox.setOrientation(LinearLayout.VERTICAL);
        devBox.setPadding(dp(12), dp(10), dp(12), dp(8));
        devBox.setBackground(Tools.liquidGlassCard(this, 14));
        LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(-1, -2);
        devLp.topMargin = dp(8);
        setupLayer.addView(devBox, devLp);
        refreshDevRows();

        systemToggle = swManual(systemLabel(systemMode), systemMode, v -> {
            systemMode = !systemMode;
            sp.edit().putBoolean("system_mode", systemMode).apply();
            if (systemToggle != null) systemToggle.setText(systemLabel(systemMode));
            if (systemMode) {
                boolean ok = SimCallConnectionService.ensureRegistered(this);
                toast(ok ? "已开：电话真的进系统通话通道，界面仍由 IK 全屏显示（跟同类 App 一样）"
                        : "账号没登记上（原因看自检），先按本机全屏来电走");
            } else {
                toast("已关：只在本机模拟，不进系统通话记录");
            }
            refreshAccountState();
        });
        setupLayer.addView(systemToggle);

        // v5.5.130：来电界面二选一 —— 系统通话样式通知（系统画） / IK 全屏界面（自己画）
        uiToggle = new TextView(this);
        uiToggle.setTextSize(13);
        uiToggle.setTextColor(Tools.textColor(this));
        uiToggle.setPadding(dp(12), dp(10), dp(12), dp(10));
        uiToggle.setBackground(Tools.glassCard(this, 12));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-1, -2);
        ulp.topMargin = dp(4);
        uiToggle.setLayoutParams(ulp);
        uiToggle.setOnClickListener(v -> {
            uiSystem = !uiSystem;
            sp.edit().putString("ui_mode", uiSystem ? "system" : "overlay").apply();
            refreshUiToggle();
            if (uiSystem) {
                toast("改成「先交给系统」：华为/荣耀用它自己的来电页；1.8 秒没画面自动切回 IK 全屏");
            } else {
                toast("来电改回 IK 全屏：每台机器都能弹出来");
            }
        });
        setupLayer.addView(uiToggle);
        refreshUiToggle();

        setupLayer.addView(sw("二次来电（挂断 8 秒后再响）", secondCall, v -> {
            secondCall = !secondCall;
            sp.edit().putBoolean("second_call", secondCall).apply();
        }));
        setupLayer.addView(sw("5 分钟自动挂断", autoHangup, v -> {
            autoHangup = !autoHangup;
            sp.edit().putBoolean("auto_hangup", autoHangup).apply();
        }));
        setupLayer.addView(sw("铃声渐强", fadeRing, v -> {
            fadeRing = !fadeRing;
            sp.edit().putBoolean("fade_ring", fadeRing).apply();
        }));
        setupLayer.addView(sw("一键演练（接听→说三句→挂断）", demoMode, v -> {
            demoMode = !demoMode;
        }));

        statLine = new TextView(this);
        statLine.setTextSize(11);
        statLine.setTextColor(Tools.subTextColor(this));
        statLine.setPadding(0, dp(14), 0, 0);
        setupLayer.addView(statLine);
        refreshStatLine();

        LinearLayout noiseRow = new LinearLayout(this);
        noiseRow.setOrientation(LinearLayout.HORIZONTAL);
        noiseRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView noiseLabel = label("背景噪声");
        noiseLabel.setPadding(0, dp(10), dp(8), 0);
        noiseRow.addView(noiseLabel);
        final TextView[] noiseChips = new TextView[3];
        String[] nl = {"关", "轻", "重"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView c = chip(nl[i]);
            c.setBackground(Tools.tintPill(this, i == noiseLevel ? Tools.accentColor(this) : 0x33FFFFFF, 12));
            c.setOnClickListener(v -> {
                noiseLevel = idx;
                sp.edit().putInt("noise_level", noiseLevel).apply();
                for (int k = 0; k < 3; k++) {
                    noiseChips[k].setBackground(Tools.tintPill(this,
                            k == idx ? Tools.accentColor(this) : 0x33FFFFFF, 12));
                }
                if (connected) startNoise();
                toast(idx == 0 ? "已关闭背景噪声" : ("背景噪声：" + nl[idx]));
            });
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
            nlp.rightMargin = dp(6);
            nlp.topMargin = dp(10);
            noiseRow.addView(c, nlp);
            noiseChips[i] = c;
        }
        setupLayer.addView(noiseRow);

        LinearLayout histTitleRow = new LinearLayout(this);
        histTitleRow.setOrientation(LinearLayout.HORIZONTAL);
        histTitleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView histTitle = new TextView(this);
        histTitle.setText("最近模拟记录（点击回放）");
        histTitle.setTextSize(13);
        histTitle.setTextColor(Tools.subTextColor(this));
        histTitle.setPadding(0, dp(18), 0, dp(4));
        histTitleRow.addView(histTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView export = chip("导出");
        export.setOnClickListener(v -> exportRecords());
        histTitleRow.addView(export);
        TextView clear = chip("清空");
        clear.setOnClickListener(v -> { sp.edit().remove("records").apply(); refreshRecords(); });
        histTitleRow.addView(clear);
        setupLayer.addView(histTitleRow);
        recordsBox = new LinearLayout(this);
        recordsBox.setOrientation(LinearLayout.VERTICAL);
        setupLayer.addView(recordsBox);
        refreshRecords();

        TextView note = new TextView(this);
        note.setText("说明：\n· 会在系统「通话账号」里注册一个「IK 模拟通话」账号，不是网页假界面\n"
                + "· 优先让系统 Telecom 发起来电，系统不接管时自动切回本机全屏来电\n"
                + "· 模拟通话不产生真实话费、不发送短信、不读取你的真实通话记录");
        note.setTextColor(Tools.subTextColor(this));
        note.setTextSize(11);
        note.setPadding(0, dp(16), 0, dp(10));
        setupLayer.addView(note);

        TextView start = new TextView(this);
        start.setText("开始模拟来电");
        start.setTextColor(Color.WHITE);
        start.setTextSize(16);
        start.setTypeface(Typeface.DEFAULT_BOLD);
        start.setGravity(Gravity.CENTER);
        start.setPadding(0, dp(15), 0, dp(15));
        start.setBackground(Tools.pillButton(this, 48, true));
        start.setOnClickListener(v -> startCall());
        setupLayer.addView(start);

        TextView back = new TextView(this);
        back.setText("返回工具箱");
        back.setTextColor(Tools.subTextColor(this));
        back.setTextSize(13);
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, dp(12), 0, dp(12));
        back.setOnClickListener(v -> finish());
        setupLayer.addView(back);

        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    private LinearLayout recordsBox, recentBox, devBox;

    /** 最近联系人：从记录里去重取前 4 个，点一下直接填好姓名和号码 */
    private void refreshRecent() {
        if (recentBox == null) return;
        recentBox.removeAllViews();
        java.util.LinkedHashMap<String, String> seen = new java.util.LinkedHashMap<>();
        String all = sp.getString("records", "");
        for (String line : all.split("\n")) {
            String[] p = line.split("\\|");
            if (p.length < 2 || p[1].trim().isEmpty()) continue;
            if (!seen.containsKey(p[1])) seen.put(p[1], p[0]);
            if (seen.size() >= 4) break;
        }
        if (seen.isEmpty()) return;
        TextView tip = new TextView(this);
        tip.setText("最近");
        tip.setTextSize(11);
        tip.setTextColor(Tools.subTextColor(this));
        tip.setPadding(0, 0, dp(8), 0);
        recentBox.addView(tip);
        for (java.util.Map.Entry<String, String> e : seen.entrySet()) {
            TextView chipV = chip(e.getValue() == null || e.getValue().isEmpty() ? e.getKey() : e.getValue());
            chipV.setOnClickListener(v -> {
                etName.setText(e.getValue());
                etNumber.setText(e.getKey());
                toast("已填入 " + e.getValue());
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            recentBox.addView(chipV, lp);
        }
    }

    private void exportRecords() {
        String all = sp.getString("records", "");
        if (all.trim().isEmpty()) { Toast.makeText(this, "还没有记录可导出", Toast.LENGTH_SHORT).show(); return; }
        new Thread(() -> {
            String msg;
            try {
                java.io.File dir = new java.io.File(FileStore.outDir(this), "模拟通话");
                dir.mkdirs();
                java.io.File f = new java.io.File(dir, "simcall_" + System.currentTimeMillis() + ".csv");
                // 表头以前写「时间,号码,时长,方向」，实际写的是 时间,姓名,号码,类型——列名对不上
                StringBuilder sb = new StringBuilder("\uFEFF时间,姓名,号码,类型\n");
                for (String line : all.split("\n")) {
                    if (line.trim().isEmpty()) continue;
                    String[] p = line.split("\\|");
                    if (p.length < 2) continue;
                    sb.append(csv(p.length > 3 ? p[3] : "")).append(',')
                      .append(csv(p[0])).append(',')
                      .append(csv(p[1])).append(',')
                      .append(csv(p.length > 2 ? p[2] : "")).append('\n');
                }
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                fo.write(sb.toString().getBytes("UTF-8"));
                fo.close();
                msg = "已导出：" + f.getName();
                final java.io.File ff = f;
                runOnUiThread(() -> {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                    try {
                        android.net.Uri u = IkFileProvider.uriFor(this, ff);
                        Intent sh = new Intent(Intent.ACTION_SEND);
                        sh.setType("text/csv");
                        sh.putExtra(Intent.EXTRA_STREAM, u);
                        sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(sh, "导出通话记录"));
                    } catch (Throwable ignored) {}
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "导出失败：" + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /** CSV 字段转义：含逗号/引号/换行就包引号 */
    private String csv(String v) {
        String x = v == null ? "" : v;
        if (x.indexOf(',') >= 0 || x.indexOf('"') >= 0 || x.indexOf('\n') >= 0) {
            return "\"" + x.replace("\"", "\"\"") + "\"";
        }
        return x;
    }

    private void refreshStatLine() {
        if (statLine == null) return;
        if (statCount <= 0) {
            statLine.setText("还没模拟过。接通一次就会开始统计。");
            return;
        }
        long m = statSeconds / 60;
        long sec = statSeconds % 60;
        statLine.setText("累计模拟 " + statCount + " 次 · 通话共 "
                + (m > 0 ? (m + " 分 " + sec + " 秒") : (sec + " 秒")));
    }

    private void refreshRecords() {
        if (recordsBox == null) return;
        recordsBox.removeAllViews();
        String all = sp.getString("records", "");
        if (all.trim().isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有记录");
            empty.setTextSize(12);
            empty.setTextColor(Tools.subTextColor(this));
            recordsBox.addView(empty);
            return;
        }
        String[] lines = all.split("\n");
        for (int i = 0; i < Math.min(9, lines.length); i++) {
            String line = lines[i];
            String[] p = line.split("\\|");
            TextView row = new TextView(this);
            String kind = p.length > 2 ? p[2] : "";
            String iconMark = "未接".equals(kind) ? "✆ " : ("已接".equals(kind) ? "☎ " : "↘ ");
            row.setText(iconMark + (p.length > 3 ? p[3] : "") + "  " + (p.length > 0 ? p[0] : "") + " " + (p.length > 1 ? p[1] : ""));
            row.setTextSize(12);
            row.setTextColor(Tools.textColor(this));
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            row.setBackground(Tools.glassCard(this, 12));
            final String rn = p.length > 0 ? p[0] : "";
            final String rnum = p.length > 1 ? p[1] : "";
            final String rkind = p.length > 2 ? p[2] : "";
            final String rtime = p.length > 3 ? p[3] : "";
            row.setOnClickListener(v -> {
                final String rrec = p.length > 4 ? p[4] : "";
                final boolean hasRec = !rrec.isEmpty() && new File(rrec).exists();
                String head = "对方：" + rn + "\n号码：" + rnum + "\n类型：" + rkind + "\n时间：" + rtime
                        + (hasRec ? "\n录音：有" : "");
                String[] acts = hasRec
                        ? new String[]{"重演一次", "只填进去", "回放录音", "删除这条"}
                        : new String[]{"重演一次", "只填进去", "删除这条"};
                new AlertDialog.Builder(this)
                        .setTitle("这条模拟记录")
                        .setMessage(head)
                        .setItems(acts, (d, w) -> {
                            String a = acts[w];
                            if ("重演一次".equals(a)) {
                                etName.setText(rn);
                                etNumber.setText(rnum);
                                pendingName = rn;
                                pendingNumber = rnum;
                                launchIncoming(rn, rnum);
                            } else if ("只填进去".equals(a)) {
                                etName.setText(rn);
                                etNumber.setText(rnum);
                                toast("已填到输入框");
                            } else if ("回放录音".equals(a)) {
                                playRec(rrec);
                            } else {
                                removeRecord(line);
                            }
                        })
                        .show();
            });
            final String raw = line;
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle("删掉这条记录？")
                        .setMessage(raw.replace("|", "  "))
                        .setPositiveButton("删除", (d, w) -> removeRecord(raw))
                        .setNegativeButton("取消", null).show();
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(4);
            recordsBox.addView(row, lp);
        }
    }

    private void removeRecord(String raw) {
        StringBuilder sb = new StringBuilder();
        for (String line : sp.getString("records", "").split("\n")) {
            if (line.trim().isEmpty() || line.equals(raw)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        sp.edit().putString("records", sb.toString()).apply();
        refreshRecords();
        refreshRecent();
        refreshRecent();
        toast("已删除");
    }

    private void saveRecord(String type) {
        String line = pendingName + "|" + pendingNumber + "|" + type + "|"
                + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date())
                + "|" + (pendingRec == null ? "" : pendingRec);
        pendingRec = null;
        String all = sp.getString("records", "");
        StringBuilder sb = new StringBuilder(line);
        int n = 0;
        for (String s : all.split("\n")) {
            if (s.trim().isEmpty()) continue;
            if (++n > 8) break;
            sb.append('\n').append(s);
        }
        sp.edit().putString("records", sb.toString()).apply();
        refreshRecords();
    }

    private void pickContact() {
        try {
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACT + 100);
                return;
            }
            Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI);
            startActivityForResult(i, REQ_CONTACT);
        } catch (Throwable t) { toast("打不开通讯录：" + t); }
    }

    private void pickAvatar() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            startActivityForResult(i, REQ_AVATAR);
        } catch (Throwable t) { toast("打不开图片选择器"); }
    }

    private void pickRing() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("audio/*");
            startActivityForResult(i, REQ_RING);
        } catch (Throwable t) { toast("打不开音频选择器"); }
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] g) {
        super.onRequestPermissionsResult(req, p, g);
        if (req == REQ_CONTACT + 100 && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) pickContact();
        else if (req == REQ_CONTACT + 100) toast("没有通讯录权限，可手动输入号码");
        else if (req == REQ_PHONE_STATE) {
            if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) {
                registerNow();
            } else {
                // 拒绝也能注册，只是状态回读可能拿不到，直接尝试并给结果
                boolean ok = SimCallConnectionService.ensureRegistered(this);
                if (ok && SimCallConnectionService.listAccountOk) {
                    toast("通话账号已注册（未授予电话权限，来电会走备用通道）");
                } else {
                    showRegError("注册失败", text2(SimCallConnectionService.lastError));
                }
                refreshAccountState();
            }
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (req == REQ_CONTACT && uri != null) {
            try (android.database.Cursor c = getContentResolver().query(uri,
                    new String[]{ContactsContract.Contacts.DISPLAY_NAME, ContactsContract.Contacts._ID}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    String id = c.getString(1);
                    etName.setText(name);
                    try (android.database.Cursor pc = getContentResolver().query(
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER},
                            ContactsContract.CommonDataKinds.Phone.CONTACT_ID + "=?", new String[]{id}, null)) {
                        if (pc != null && pc.moveToFirst()) etNumber.setText(pc.getString(0));
                    }
                    avatar.setText(name == null || name.isEmpty() ? "?" : name.substring(0, 1));
                }
            } catch (Throwable t) { toast("读取联系人失败：" + t); }
        } else if (req == REQ_AVATAR && uri != null) {
            try {
                avatarImg.setImageURI(uri);
                avatarImg.setVisibility(View.VISIBLE);
                avatar.setVisibility(View.GONE);
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            sp.edit().putString("avatar", uri.toString()).apply();
        } else if (req == REQ_RING && uri != null) {
            sp.edit().putString("ring_uri", uri.toString()).putInt("ring", 2).apply();
            toast("已选用自定义铃声");
        }
    }

    private void askDelay() {
        EditText et = new EditText(this);
        et.setHint("秒数，例如 60");
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setTextColor(Tools.textColor(this));
        new AlertDialog.Builder(this).setTitle("自定义延迟")
                .setView(et)
                .setPositiveButton("确定", (d, w) -> {
                    try { delaySec = Math.min(600, Math.max(0, Integer.parseInt(et.getText().toString().trim()))); }
                    catch (Throwable ignored) { delaySec = 0; }
                    toast(delaySec + " 秒后来电");
                }).show();
    }

    // ===================== 来电页 =====================

    /** 来电时上滑接听、下滑挂断；不抢子控件的点击，只旁听手势 */
    private class CallFrame extends FrameLayout {
        private float y0;
        private long t0;
        private int sy0;

        CallFrame(Context c) { super(c); }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            if (ringing) {
                try {
                    if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                        y0 = e.getY();
                        t0 = System.currentTimeMillis();
                        sy0 = callScroll == null ? 0 : callScroll.getScrollY();
                    } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                        float dy = e.getY() - y0;
                        // 内容本身能滚时，这一下是"翻页"不是"上滑接听"，别抢手势
                        boolean scrolled = callScroll != null
                                && Math.abs(callScroll.getScrollY() - sy0) > dp(6);
                        // v5.5.199：阈值 90dp→110dp、时限 1400→900ms，
                        // 以前点一下按钮时手指滑出 90dp 就被判成上滑接听/下滑挂断
                        if (!scrolled && Math.abs(dy) > dp(110)
                                && System.currentTimeMillis() - t0 < 900) {
                            if (dy < 0) acceptCall(); else rejectOrHang();
                        }
                    }
                } catch (Throwable ignored) {}
            }
            return super.dispatchTouchEvent(e);
        }
    }

    private View avRing;
    private android.widget.ScrollView callScroll;
    private boolean pulseOn;

    /** 头像光晕呼吸：来电与通话中缓慢扩散，挂断/销毁立刻停。 */
    private void startAvatarPulse() {
        if (avRing == null || pulseOn) return;
        pulseOn = true;
        pulseStep();
    }

    private void pulseStep() {
        if (!pulseOn || avRing == null) return;
        avRing.setScaleX(1f); avRing.setScaleY(1f); avRing.setAlpha(1f);
        avRing.animate().scaleX(1.22f).scaleY(1.22f).alpha(0.15f)
                .setDuration(1500).setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> { if (pulseOn) pulseStep(); }).start();
    }

    private void stopAvatarPulse() {
        pulseOn = false;
        if (avRing != null) {
            avRing.animate().cancel();
            avRing.setScaleX(1f); avRing.setScaleY(1f); avRing.setAlpha(1f);
        }
    }

    private void buildCallLayer() {
        callLayer = new CallFrame(this);
        callLayer.setVisibility(View.GONE);

        // 整页分两段：上面可滚（头像/名字/台词/键盘），下面固定动作条（工具行 + 接/挂 + 提示）。
        // 以前全塞一个不可滚的 LinearLayout 里，键盘一展开或台词一长，
        // 「接听/挂断」就被挤出屏幕——小屏和系统字体放大的机器上必现。
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        callScroll = scroll;

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        // 顶部按真实状态栏高度让位，不再写死 72dp（挖孔/大状态栏机型会把头像压住）
        content.setPadding(dp(24), insetTop() + dp(20), dp(24), dp(10));
        scroll.addView(content, new android.widget.FrameLayout.LayoutParams(-1, -2));

        FrameLayout avWrap = new FrameLayout(this);
        // 5.5.144：头像外圈加一层呼吸光晕，来电/接通时缓慢扩散，一眼能看出"正在响"
        TextView ring = new TextView(this);
        android.graphics.drawable.GradientDrawable ringBg = new android.graphics.drawable.GradientDrawable();
        ringBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        ringBg.setColor(0x3338BDF8);
        ringBg.setStroke(dp(1), 0x66FFFFFF);
        ring.setBackground(ringBg);
        avWrap.addView(ring, new FrameLayout.LayoutParams(dp(110), dp(110)));
        avRing = ring;
        TextView av2 = new TextView(this);
        av2.setText("张");
        av2.setTextColor(Color.WHITE);
        av2.setTextSize(40);
        av2.setTypeface(Typeface.DEFAULT_BOLD);
        av2.setGravity(Gravity.CENTER);
        GradientDrawable av = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF38BDF8, 0xFF2563EB, 0xFF7C3AED});
        av.setShape(GradientDrawable.OVAL);
        av2.setBackground(av);
        avWrap.addView(av2, new FrameLayout.LayoutParams(dp(110), dp(110)));
        avatar = av2;
        content.addView(avWrap, new LinearLayout.LayoutParams(dp(110), dp(110)));

        callName = new TextView(this);
        callName.setText("张三");
        callName.setTextColor(Color.WHITE);
        callName.setTextSize(30);
        callName.setTypeface(Typeface.DEFAULT_BOLD);
        callName.setGravity(Gravity.CENTER);
        // 长名字（"中国移动客服中心"这种）以前会直接撑成三行把按钮顶下去
        callName.setSingleLine(true);
        callName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        callName.setPadding(0, dp(14), 0, 0);
        content.addView(callName, new LinearLayout.LayoutParams(-1, -2));

        callNumber = new TextView(this);
        callNumber.setText("138 0013 8000");
        callNumber.setTextColor(0xFFB9C7D6);
        callNumber.setTextSize(15);
        callNumber.setGravity(Gravity.CENTER);
        callNumber.setSingleLine(true);
        callNumber.setEllipsize(android.text.TextUtils.TruncateAt.END);
        callNumber.setPadding(0, dp(4), 0, 0);
        content.addView(callNumber, new LinearLayout.LayoutParams(-1, -2));

        carrierText = new TextView(this);
        carrierText.setText("中国移动 · 广东 茂名");
        carrierText.setTextColor(0xFF7E93AA);
        carrierText.setTextSize(11);
        carrierText.setGravity(Gravity.CENTER);
        carrierText.setSingleLine(true);
        carrierText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        carrierText.setPadding(0, dp(2), 0, dp(8));
        content.addView(carrierText, new LinearLayout.LayoutParams(-1, -2));

        localBadge = new TextView(this);
        localBadge.setText("本机模式");
        localBadge.setTextColor(0xFFFFD166);
        localBadge.setTextSize(10);
        localBadge.setGravity(Gravity.CENTER);
        localBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        localBadge.setBackground(Tools.tintPill(this, 0xFFFFD166, 9));
        localBadge.setVisibility(View.GONE);
        content.addView(localBadge);

        signal = new SignalView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(56), dp(22));
        slp.topMargin = dp(8);
        content.addView(signal, slp);

        callState = new TextView(this);
        callState.setText("来电中…");
        callState.setTextColor(0xFF7DD3FC);
        callState.setTextSize(13);
        callState.setTypeface(Typeface.DEFAULT_BOLD);
        callState.setGravity(Gravity.CENTER);
        callState.setPadding(dp(14), dp(6), dp(14), dp(6));
        callState.setBackground(Tools.tintPill(this, 0xFF7DD3FC, 12));
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(-2, -2);
        csLp.topMargin = dp(8);
        content.addView(callState, csLp);

        subtitle = new TextView(this);
        subtitle.setTextSize(15);
        subtitle.setTextColor(0xFFE5F2FF);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(dp(14), dp(10), dp(14), dp(10));
        subtitle.setBackground(Tools.glassCard(this, 14));
        subtitle.setVisibility(View.GONE);
        // 一句台词最多三行，超了省略，不许把底部撑走
        subtitle.setMaxLines(3);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(10);
        content.addView(subtitle, subLp);

        btnSilenceRing = smallBtn("静音铃声");
        btnSilenceRing.setVisibility(View.GONE);
        btnSilenceRing.setOnClickListener(v -> {
            stopRing();
            vibrate(false);
            btnSilenceRing.setText("铃声已静音");
            btnSilenceRing.setEnabled(false);
            toast("铃声静音，来电还在（可继续接听或挂断）");
        });
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(-2, -2);
        srp.topMargin = dp(8);
        content.addView(btnSilenceRing, srp);

        secondText = new TextView(this);
        secondText.setText("");
        secondText.setTextColor(0xFF9FB3C8);
        secondText.setTextSize(11);
        secondText.setGravity(Gravity.CENTER);
        content.addView(secondText);

        keypad = new LinearLayout(this);
        keypad.setOrientation(LinearLayout.VERTICAL);
        keypad.setVisibility(View.GONE);
        String[][] dtmf = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}};
        for (String[] rowKeys : dtmf) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String k : rowKeys) {
                TextView key = new TextView(this);
                key.setText(k);
                key.setTextSize(18);
                key.setTextColor(Color.WHITE);
                key.setGravity(Gravity.CENTER);
                key.setPadding(0, dp(10), 0, dp(10));
                key.setBackground(Tools.glassCard(this, 30));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, dp(50), 1f);
                klp.setMargins(dp(10), dp(4), dp(10), dp(4));
                final String kk = k;
                key.setOnTouchListener((vv, ev) -> {
                    if (ev.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                        dtmfHold(kk, true);
                        return true;
                    }
                    if (ev.getAction() == android.view.MotionEvent.ACTION_UP
                            || ev.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                        dtmfHold(kk, false);
                        return true;
                    }
                    return false;
                });
                row.addView(key, klp);
            }
            keypad.addView(row);
        }
        content.addView(keypad);

        // 动作条：工具行 + 接/挂 + 提示，永远贴在屏幕底部
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(8), dp(8), dp(8), insetBottom() + dp(12));

        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        toolsRow.setGravity(Gravity.CENTER);
        btnMute = smallBtn("静音");
        btnMute.setOnClickListener(v -> {
            muted = !muted;
            btnMute.setText(muted ? "已静音" : "静音");
            if (muted) {
                try { if (tts != null) tts.stop(); } catch (Throwable ignored) {}
                stopNoise();
                toast("已静音：只走字幕，不出声");
            } else {
                if (connected) startNoise();
                toast("已恢复声音");
            }
        });
        btnSpeaker = smallBtn("免提");
        btnSpeaker.setOnClickListener(v -> {
            speaker = !speaker;
            btnSpeaker.setText(speaker ? "免提开" : "免提");
            try {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                if (am != null) {
                    am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                    am.setSpeakerphoneOn(speaker);
                }
            } catch (Throwable ignored) {}
            toast(speaker ? "已开免提（声音走外放）" : "已切回听筒");
        });
        recordBtn = smallBtn("录音");
        recordBtn.setOnClickListener(v -> {
            if (!connected) { toast("接通后才能录音"); return; }
            if (recorder != null) stopRec(true);
            else startRec();
        });
        keypadToggle = smallBtn("键盘");
        keypadToggle.setOnClickListener(v -> {
            boolean show = keypad.getVisibility() != View.VISIBLE;
            keypad.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show && callScroll != null) callScroll.fullScroll(View.FOCUS_DOWN);
        });
        btnHold = smallBtn("保留");
        btnHold.setOnClickListener(v -> {
            if (!connected) { toast("接通后才能保留"); return; }
            onHold = !onHold;
            btnHold.setText(onHold ? "恢复" : "保留");
            if (onHold) {
                try { if (tts != null) tts.stop(); } catch (Throwable ignored) {}
                stopNoise();
                if (subtitle != null) subtitle.setText("通话保留中…");
                toast("已保留，对方听不到你说话");
            } else {
                startNoise();
                if (curLines != null) {
                    int nxt = Math.min(lineIdx + 1, curLines.length - 1);
                    playLine(nxt);
                }
                toast("已恢复通话");
            }
        });
        TextView btnNext = smallBtn("下一句");
        btnNext.setOnClickListener(v -> nextLine());
        btnNext.setOnLongClickListener(v -> {
            replayPrev();
            return true;
        });
        toolsRow.addView(btnNext);
        btnNextRef = btnNext;
        toolsRow.addView(btnHold);
        toolsRow.addView(btnMute);
        toolsRow.addView(btnSpeaker);
        toolsRow.addView(recordBtn);
        toolsRow.addView(keypadToggle);
        TextView btnRemoteEnd = smallBtn("对方挂断");
        btnRemoteEnd.setOnClickListener(v -> remoteHangup());
        toolsRow.addView(btnRemoteEnd);
        android.widget.HorizontalScrollView toolsScroll = new android.widget.HorizontalScrollView(this);
        toolsScroll.setHorizontalScrollBarEnabled(false);
        toolsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        toolsScroll.addView(toolsRow);
        bottom.addView(toolsScroll, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout callBtns = new LinearLayout(this);
        callBtns.setOrientation(LinearLayout.HORIZONTAL);
        callBtns.setGravity(Gravity.CENTER);
        callBtns.setPadding(0, dp(10), 0, 0);

        LinearLayout decline = roundBtn("挂断", 0xFFDC2626, "✕");
        decline.setOnClickListener(v -> rejectOrHang());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(86), dp(86));
        dlp.rightMargin = dp(40);
        callBtns.addView(decline, dlp);

        LinearLayout accept = roundBtn("接听", 0xFF16A34A, "✓");
        accept.setOnClickListener(v -> acceptCall());
        callBtns.addView(accept, new LinearLayout.LayoutParams(dp(86), dp(86)));
        bottom.addView(callBtns, new LinearLayout.LayoutParams(-1, -2));

        swipeHint = new TextView(this);
        swipeHint.setText("上滑接听 · 下滑挂断");
        swipeHint.setTextSize(11);
        swipeHint.setTextColor(0x99FFFFFF);
        swipeHint.setGravity(Gravity.CENTER);
        swipeHint.setPadding(0, dp(8), 0, 0);
        bottom.addView(swipeHint, new LinearLayout.LayoutParams(-1, -2));

        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        page.addView(bottom, new LinearLayout.LayoutParams(-1, -2));
        callLayer.addView(page, new FrameLayout.LayoutParams(-1, -1));
        root.addView(callLayer, new FrameLayout.LayoutParams(-1, -1));
        applySkin();
    }

    /**
     * 真正被系统压住的高度（只在这扇窗确实铺到状态栏/导航栏底下时才非 0）。
     * 不能直接拿 status_bar_height，那个值是不管窗口有没有让位都会给的，
     * 普通窗口再补一次就会出现「上面空出一大截」。
     */
    private int insetTop() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                android.view.WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
                if (wi != null) return Math.max(0, wi.getSystemWindowInsetTop());
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private int insetBottom() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                android.view.WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
                if (wi != null) return Math.min(Math.max(0, wi.getSystemWindowInsetBottom()), dp(30));
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private void applySkin() {
        if (callLayer == null) return;
        int[] colors;
        if (skin == 0) colors = new int[]{0xFF071426, 0xFF0B2038, 0xFF040B14};
        else if (skin == 1) colors = new int[]{0xFF16233A, 0xFF0E1726, 0xFF0A1018};
        else colors = new int[]{0xFF0A2540, 0xFF123B57, 0xFF061826};
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        callLayer.setBackground(bg);
    }

    private void dtmf(String k) {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60);
            int t;
            switch (k) {
                case "1": t = ToneGenerator.TONE_DTMF_1; break;
                case "2": t = ToneGenerator.TONE_DTMF_2; break;
                case "3": t = ToneGenerator.TONE_DTMF_3; break;
                case "4": t = ToneGenerator.TONE_DTMF_4; break;
                case "5": t = ToneGenerator.TONE_DTMF_5; break;
                case "6": t = ToneGenerator.TONE_DTMF_6; break;
                case "7": t = ToneGenerator.TONE_DTMF_7; break;
                case "8": t = ToneGenerator.TONE_DTMF_8; break;
                case "9": t = ToneGenerator.TONE_DTMF_9; break;
                case "*": t = ToneGenerator.TONE_DTMF_S; break;
                default: t = ToneGenerator.TONE_DTMF_0; break;
            }
            holdTone = t;
            tone.startTone(t, 100);
        } catch (Throwable ignored) {}
    }

    /** 按下持续响、松手即停，跟真拨号盘一样 */
    private void dtmfHold(String k, boolean down) {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60);
            if (down) {
                int t;
                switch (k) {
                    case "1": t = ToneGenerator.TONE_DTMF_1; break;
                    case "2": t = ToneGenerator.TONE_DTMF_2; break;
                    case "3": t = ToneGenerator.TONE_DTMF_3; break;
                    case "4": t = ToneGenerator.TONE_DTMF_4; break;
                    case "5": t = ToneGenerator.TONE_DTMF_5; break;
                    case "6": t = ToneGenerator.TONE_DTMF_6; break;
                    case "7": t = ToneGenerator.TONE_DTMF_7; break;
                    case "8": t = ToneGenerator.TONE_DTMF_8; break;
                    case "9": t = ToneGenerator.TONE_DTMF_9; break;
                    case "*": t = ToneGenerator.TONE_DTMF_S; break;
                    default: t = ToneGenerator.TONE_DTMF_0; break;
                }
                holdTone = t;
                tone.startTone(t);
            } else {
                tone.stopTone();
            }
        } catch (Throwable ignored) {}
    }

    // ===================== 流程 =====================

    private void startCall() {
        // 先用 TelephonyManager 判断有没有真电话在打；AudioManager 的模式会被我们自己的
        // 残留模拟通话污染（RINGTONE/IN_CALL），以前就是靠它判断，导致点一次之后永远进不去
        // v5.5.117：这里以前会直接 return，结果上一版留下的残留通话把
        // TelephonyManager.getCallState() 按在 RINGING 上，之后就再也弹不出来。
        // 模拟来电本来就不占用系统的通话通道，所以先清残留，再复查，最多提示，不拦。
        if (SimCallConnectionService.abortStale(this)) {
            toast("已清掉上一次残留的模拟通话，继续");
        }
        if (SimCallConnectionService.isRealCallInProgress(this)) {
            toast("系统报告有通话正在进行，模拟来电仍照常弹出");
        }

        String num = etNumber.getText().toString().trim();
        String name = etName.getText().toString().trim();
        // 归属地/运营商：没填或还是占位示例时，用内置 phone.dat 自动补上
        try {
            String carrier = etCarrier.getText().toString().trim();
            if ((carrier.isEmpty() || carrier.equals("中国移动 · 广东茂名")) && num.length() >= 7) {
                PhoneLocator.Result r = PhoneLocator.find(this, num);
                if (r != null) etCarrier.setText((r.carrier == null ? "" : r.carrier) + " · " + r.province + " " + r.city);
            }
        } catch (Throwable ignored) {}
        if (num.isEmpty()) num = "未知号码";
        if (name.isEmpty()) name = num;
        pendingName = name;
        pendingNumber = num;
        sp.edit().putString("last_name", name).putString("last_number", num).apply();
        script = sp.getString("script", script);
        final String fn = name, fnum = num;
        if (delaySec > 0) {
            // 交给系统闹钟：以前用 Handler 计时，红米清后台/息屏后到点就不响了
            scheduleAlarm(fn, fnum, System.currentTimeMillis() + delaySec * 1000L);
            accountState.setText(delaySec + " 秒后来电 · 已交给系统闹钟，锁屏或切后台也会响（点这里取消）");
            accountState.setOnClickListener(v -> {
                ui.removeCallbacksAndMessages(null);
                cancelAlarm();
                accountState.setText("已取消");
                accountState.setOnClickListener(null);
                refreshAccountState();
            });
            ui.postDelayed(() -> launchIncoming(fn, fnum), delaySec * 1000L);
        } else {
            launchIncoming(fn, fnum);
        }
    }

    /**
     * v5.5.118：跟同类 App 一样走「自管账号真呼叫 + 自己画界面」。
     *
     * 系统电话通道能收下这通电话（通话记录、勿扰、音频焦点、蓝牙都在），
     * 但界面按 Android 的定义归应用自己画，所以这边照旧弹全屏来电。
     * 系统收不收都不影响界面显示——不会再有"点了没反应"。
     */
    /**
     * v5.5.199：来电通道重写。
     *
     * 旧逻辑是「先问系统，系统 5 秒没画就只发个通知」，在小米/红米上必然空屏：
     * MIUI 的拨号器不给第三方通话账号画来电页，而且它不返回任何失败信号，
     * 于是这边干等 5 秒，最后只落一条通知——用户看到的就是「点了没反应」。
     * 华为/荣耀的拨号器会替第三方账号画，所以同一版在这两台机器看着完全正常。
     *
     * 现在的规矩：
     * ① 先把 IK 自己的全屏界面铺上去（前台铺本页、后台铺悬浮层），任何 ROM 都看得见；
     * ② 系统通话通道只负责把电话塞进系统（通话记录 / 勿扰 / 通话音量）；
     * ③ 只有用户主动选了「交给系统来电界面」这一档，才让系统有机会自己画：
     *    IK 界面先静音铺上，1.8 秒内确认系统真在响（Connection 建出来 + 音频模式进
     *    RINGTONE/IN_CALL）才把画面交回去，确认不了就由 IK 继续显示并开始响铃。
     */
    private void launchIncoming(String name, String number) {
        final String nm = (name == null || name.trim().isEmpty())
                ? (number == null || number.trim().isEmpty() ? "未知号码" : number.trim())
                : name.trim();
        final String no = number == null ? "" : number.trim();
        pendingName = nm;
        pendingNumber = no;

        boolean screenOn = true, locked = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) screenOn = pm.isInteractive();
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (km != null) locked = km.isKeyguardLocked();
        } catch (Throwable ignored) {}
        final String state = "屏" + (screenOn ? "亮" : "灭") + (locked ? "·已锁" : "·未锁");

        // 只有「系统来电界面」这一档才让系统有机会自己画
        final boolean handToSystem = systemMode && !demoMode && uiSystem;

        // ① 系统通话通道
        boolean sysAccepted = false;
        String sysWhy = "";
        if (systemMode && !demoMode) {
            try {
                if (SimCallConnectionService.ensureRegistered(this)) {
                    if (handToSystem) {
                        // 系统档：只走「通话提供方账号」，由 ROM 自己的来电页画。
                        // 不收就退自管账号——电话照样进系统（通话记录 / 勿扰 / 音量），界面由 IK 画。
                        sysAccepted = SimCallConnectionService.startIncomingSystem(this, nm, no);
                        if (!sysAccepted) {
                            sysWhy = SimCallConnectionService.lastError;
                            SimCallConnectionService.startIncomingSelfManaged(this, nm, no);
                        }
                    } else {
                        sysAccepted = SimCallConnectionService.startIncomingSelfManaged(this, nm, no);
                        if (!sysAccepted) sysWhy = SimCallConnectionService.lastError;
                    }
                } else {
                    sysWhy = SimCallConnectionService.lastError;
                }
            } catch (Throwable t) {
                sysWhy = t.getClass().getSimpleName();
            }
        }
        if (sysWhy != null && !sysWhy.isEmpty()) SimCallDiag.note("系统通话通道 [E-CH1] " + sysWhy);
        final String sysWhyF = sysWhy == null ? "" : sysWhy;

        // ② 系统档：先把画面让给系统，别用自己的页面把它挡住
        if (handToSystem && sysAccepted) {
            SimCallDiag.set("等系统来电界面", "OK", "已把来电交给系统（" + state + "），等它自家来电页");
            reportPop("已交给系统来电界面 · 1.8 秒没画面会自动切回 IK");
            if (!VISIBLE) {
                String err = SimCallOverlay.supported(this)
                        ? SimCallOverlay.show(this, nm, no, false) : "没有悬浮窗权限";
                if (!err.isEmpty()) SimCallDiag.note("悬浮层 [E-CH5] 静音预铺失败：" + err);
            } else {
                accountState.setText("● 已交给系统来电界面，正在等它画出来…"
                        + "（没画面会在 1.8 秒后自动切回 IK）");
            }
            probeSystemUi(VISIBLE, nm, no, true);
            return;
        }

        // 系统档没交出去：如果原因是「系统把 IK 的通话账户关了」，直接在页面上给入口
        if (handToSystem && !sysAccepted && SimCallConnectionService.providerDisabled) {
            accountState.setText("● 系统把 IK 的通话账户关掉了 · 点这里去开通"
                    + "（设置→电话→通话账户 里的「" + SimCallConnectionService.ACCOUNT_LABEL + "」）");
            accountState.setOnClickListener(v -> openSystemPhoneAccounts());
        }

        // ③ 立刻铺 IK 自己的界面
        if (!VISIBLE) {
            if (SimCallOverlay.supported(this)) {
                String err = SimCallOverlay.show(this, nm, no, true);
                if (err.isEmpty()) {
                    SimCallDiag.set("IK 全屏（悬浮层）", sysAccepted ? "OK" : "E-CH6",
                            "页面不在前台，改用悬浮层铺满（" + state + "）"
                                    + (sysWhyF.isEmpty() ? "" : " · 系统通道：" + sysWhyF));
                    reportPop("全屏悬浮层已铺上 · 不受后台启动限制");
                    return;
                }
                SimCallDiag.note("悬浮层 [E-CH5] " + err);
                String ne = notifyFullScreen(this, nm, no);
                if (ne.isEmpty()) {
                    SimCallDiag.set("系统通知", "E-CH5", err + " · 已发全屏通知兜底");
                    reportPop(err + " · 已发全屏通知兜底（去开悬浮窗就能直接铺满）");
                } else {
                    SimCallDiag.set("没弹出来", "E-CH5", err + " · 通知也发不出：" + ne);
                    reportPop(err + " · 通知也发不出：" + ne + " · 点上面「去开权限」");
                }
                return;
            }
            String ne = notifyFullScreen(this, nm, no);
            if (ne.isEmpty()) {
                SimCallDiag.set("系统通知", "OK", "没有悬浮窗权限，已发全屏通知（" + state + "）");
                reportPop("没有悬浮窗权限 · 已发全屏通知兜底，去开悬浮窗可让 IK 界面直接铺满");
            } else {
                SimCallDiag.set("没弹出来", "E-CH5", "没有悬浮窗权限且通知发不出：" + ne);
                reportPop("弹不出来：没有悬浮窗权限，通知也发不出（" + ne + "）");
            }
            return;
        }

        // 前台：本页就是全屏来电
        silentRing = false;
        placeLocalIncoming(nm, no, true);
        if (sysAccepted) {
            accountState.setText("● 这通已进系统通话（通话记录 / 勿扰 / 音量生效）· 界面由 IK 显示");
        }
        SimCallDiag.set("IK 全屏（本页）", sysAccepted ? "OK" : "E-CH6",
                "前台直接铺满（" + state + "）" + (sysWhyF.isEmpty() ? "" : " · 系统通道：" + sysWhyF));
        reportPop(sysAccepted
                ? "已进系统通话 · 界面由 IK 全屏显示"
                : "系统通道没收（" + (sysWhyF.isEmpty() ? "无原因" : sysWhyF) + "）· 界面由 IK 全屏显示");
    }

    /**
     * v5.5.206：系统档探针。
     *
     * 旧写法两个硬伤：
     * ① 开头 `if (!ringing && !connected) return;`——系统档下 Activity 的 ringing 恒为 false
     *    （画面要么在系统、要么在静音预铺的悬浮层里），探针直接早退，静音层永远不响。
     * ② 判成「系统接管」后不复查。有的 ROM 会回调 onShowIncomingCallUi 却因为后台限制
     *    没真画出来，结果两边都不显示。
     *
     * 现在：1.8 秒判一次；判成接管再等 1.8 秒用「系统确实回调了显示」复查，仍未接管就铺 IK 并响铃。
     */
    private void probeSystemUi(final boolean onLocalPage, final String nm, final String no,
                              final boolean secondLook) {
        ui.postDelayed(() -> {
            if (connected) return;
            boolean sysDrawing;
            String why;
            boolean uiShown = false;
            try {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                int mode = am == null ? -1 : am.getMode();
                boolean ringer = mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL;
                uiShown = SimCallConnectionService.wasUiShown();
                sysDrawing = uiShown || (SimCallConnectionService.connectionCreated && ringer);
                why = "ui=" + uiShown + " connection=" + SimCallConnectionService.connectionCreated
                        + " mode=" + mode;
            } catch (Throwable t) {
                sysDrawing = false;
                why = t.getClass().getSimpleName();
            }
            if (sysDrawing) {
                SimCallDiag.set("系统来电界面", "OK", "系统接管了这通并自己画界面（" + why + "）");
                reportPop("已交给系统来电界面");
                if (secondLook) {
                    // 只靠音频模式判成接管的，再等 1.8 秒确认它真的回调了「已显示」
                    probeSystemUi(onLocalPage, nm, no, false);
                    return;
                }
                if (uiShown) return;
            }
            // 系统没画：铺 IK 并响铃
            silentRing = false;
            if (onLocalPage) {
                if (callLayer == null || callLayer.getVisibility() != View.VISIBLE) {
                    placeLocalIncoming(nm, no, true);
                } else {
                    startRingVibrate();
                }
                accountState.setText("● 这台 ROM 没画系统来电页 · 已切回 IK 全屏（" + SimCallDevices.brand() + "）");
                SimCallDiag.set("IK 全屏（本页）", "E-CH3", "系统没画（" + why + "）· 已由 IK 显示");
                reportPop("这台机的拨号器没画系统来电页 · 已由 IK 全屏显示（" + SimCallDevices.brand() + "）");
            } else {
                if (SimCallOverlay.isShowing()) {
                    SimCallOverlay.startRingNow(this);
                } else {
                    String oe = SimCallOverlay.show(this, nm, no, true);
                    if (!oe.isEmpty()) {
                        String ne = notifyFullScreen(this, nm, no);
                        SimCallDiag.set("没弹出来", "E-CH5", oe + " · 通知：" + (ne.isEmpty() ? "已发" : ne));
                        reportPop(oe + " · 已发全屏通知兜底");
                        return;
                    }
                }
                SimCallDiag.set("IK 全屏（悬浮层）", "E-CH3", "系统没画（" + why + "）· 已由悬浮层显示");
                reportPop("系统没画来电页 · 已用 IK 悬浮层铺满");
            }
            try {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                if (am != null && am.getMode() != AudioManager.MODE_IN_CALL) {
                    am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                    am.setSpeakerphoneOn(true);
                }
            } catch (Throwable ignored) {}
        }, 1800);
    }

    private void placeLocalIncoming(String name, String number) {
        placeLocalIncoming(name, number, true);
    }

    /**
     * @param claimAudio false 时先不抢音频模式（用户选了「系统来电界面」时，
     *                   要让探针看到系统真实音频模式，抢了就会把系统误判成没响）
     */
    private void placeLocalIncoming(String name, String number, boolean claimAudio) {
        if (claimAudio) {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            try {
                if (am != null && am.getMode() != AudioManager.MODE_IN_CALL) {
                    am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                    am.setSpeakerphoneOn(true);
                }
            } catch (Throwable ignored) {}
        }
        placeIncoming(name, number);
    }

    private void placeIncoming(String name, String number) {
        callName.setText(name);
        callNumber.setText(groupNumber(number));
        avatar.setText(name.substring(0, 1));
        updateChannelBadge();
        String savedAvatar = sp.getString("avatar", null);
        showIncoming();
        if (demoMode) {
            ui.postDelayed(this::acceptCall, 1500);
            ui.postDelayed(() -> speak("我在路上了，大概十分钟到。"), 4000);
            ui.postDelayed(() -> speak("好，那就这样，先挂了。"), 7500);
            ui.postDelayed(() -> hangUp(true), 10000);
        }
    }

    // ===================== 锁屏 / 全屏弹出（v5.5.116） =====================

    /**
     * 让来电界面能盖在锁屏上、并把屏幕点亮。
     * 别的电话模拟 App 能在锁屏上"正常显示"，靠的就是这三件：showWhenLocked、turnScreenOn、
     * 以及一条带 fullScreenIntent 的高优先级通知。以前 IK 只有 KEEP_SCREEN_ON，
     * 锁屏或息屏时界面被挡在后面，用户看到的就是"点了没反应"。
     */
    private void scheduleAlarm(String name, String number, long at) {
        try {
            sp.edit().putBoolean("alarm_pending", true)
                    .putString("alarm_name", name)
                    .putString("alarm_number", number)
                    .putLong("alarm_at", at).apply();
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmIntent();
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {}
    }

    private void cancelAlarm() {
        try {
            sp.edit().putBoolean("alarm_pending", false).apply();
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            PendingIntent pi = alarmIntent();
            if (am != null) am.cancel(pi);
            pi.cancel();
        } catch (Throwable ignored) {}
    }

    private PendingIntent alarmIntent() {
        Intent i = new Intent(this, SimCallAlarmReceiver.class).setAction(SimCallAlarmReceiver.ACTION_FIRE);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(this, 3001, i, fl);
    }

    private void applyLockScreenFlags() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            } else {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
            }
        } catch (Throwable ignored) {}
    }

    private PowerManager.WakeLock screenWake;

    /** 把屏幕点亮（锁屏/息屏状态下来电必须先亮屏，否则界面出来用户也看不见） */
    private void wakeScreen() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            if (screenWake == null) {
                screenWake = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                        | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "IK:simcall-screen");
                screenWake.setReferenceCounted(false);
            }
            if (!screenWake.isHeld()) screenWake.acquire(20000);
        } catch (Throwable ignored) {}
    }

    private void releaseWakeScreen() {
        try {
            if (screenWake != null && screenWake.isHeld()) screenWake.release();
        } catch (Throwable ignored) {}
    }

    private static final int NOTI_CALL = 2001;
    private static final String CH_FULLSCREEN = "ik_simcall_full";

    /**
     * 发一条"来电"高优先级通知并带 fullScreenIntent。
     * Android 10 之后，应用在后台/锁屏想拉起全屏界面，官方只认这条通道；
     * 系统看到 CATEGORY_CALL + fullScreenIntent 会直接全屏展示，跟真实来电一个待遇。
     */
    private void showFullScreenCall(String name, String number) {
        notifyFullScreen(this, name, number);
    }

    static final String CH_FULLSCREEN_V2 = "ik_simcall_full_v2";

    /**
     * 发一条"来电"高优先级通知并带 fullScreenIntent。
     * 返回空串表示发出去了，否则返回发不出去的原因（不再静默吞掉，页面上能直接看到）。
     */
    static String notifyFullScreen(Context ctx, String name, String number) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return "系统没有通知服务";
            String title = name == null || name.isEmpty() ? "模拟来电" : name;
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    if (ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        return "没有通知权限（设置里给 IK 开通知）";
                    }
                } catch (Throwable ignored) {}
            }
            if (Build.VERSION.SDK_INT >= 26) {
                // 用新渠道 id：老渠道一旦被系统或用户降过等级，改 importance 是不生效的
                NotificationChannel ch = nm.getNotificationChannel(CH_FULLSCREEN_V2);
                if (ch == null) {
                    ch = new NotificationChannel(CH_FULLSCREEN_V2, "模拟来电（全屏）",
                            NotificationManager.IMPORTANCE_HIGH);
                    ch.setDescription("锁屏或用其他应用时，以全屏来电样式弹出");
                    ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                    ch.enableVibration(false);
                    ch.setSound(null, null);
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
            }
            Intent full = new Intent(ctx, SimCallActivity.class)
                    .putExtra("incoming", true)
                    .putExtra("name", name)
                    .putExtra("number", number)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(ctx, NOTI_CALL, full, piFlags);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CH_FULLSCREEN_V2)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_simcall)
                    .setContentTitle(title)
                    .setContentText("模拟来电 · 点击接听")
                    .setCategory(Notification.CATEGORY_CALL)
                    .setPriority(Notification.PRIORITY_MAX)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true);
            try {
                Intent hang = new Intent(ctx, SimCallAlarmReceiver.class)
                        .setAction(SimCallAlarmReceiver.ACTION_HANGUP)
                        .putExtra("noti", NOTI_CALL);
                PendingIntent hpi = PendingIntent.getBroadcast(ctx, 3002, hang, piFlags);
                b.addAction(new Notification.Action.Builder(
                        Icon.createWithResource(ctx, R.drawable.ic_simcall), "挂断", hpi).build());
            } catch (Throwable ignored) {}
            if (Build.VERSION.SDK_INT >= 21) {
                try { b.setColor(0xFF2563EB); } catch (Throwable ignored) {}
            }
            nm.notify(NOTI_CALL, b.build());
            return "";
        } catch (Throwable t) {
            String m = t.getMessage();
            return "通知没发出去 · " + t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : "：" + m);
        }
    }

    /**
     * 从后台把界面拉起来（红米/小米等 ROM 默认禁止后台启动 Activity）。
     *
     * 手法：先给自己挂一个 1×1 的不可见悬浮窗，让进程拿到"有可见窗口"的豁免身份，
     * 再 startActivity，最后把这块悬浮窗摘掉。这是模拟来电类 App 常用的绕行方式，
     * 前提是「显示在其他应用上层」已经允许——用户那边这项已经给了。
     */
    static boolean startFromBackground(Context ctx, Intent intent) {
        WindowManager wm = null;
        android.view.View shim = null;
        try {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                shim = new android.view.View(ctx);
                int type = Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1, type,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                wm.addView(shim, lp);
            }
        } catch (Throwable ignored) {}
        try {
            ctx.startActivity(intent);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (wm != null && shim != null) wm.removeView(shim); } catch (Throwable ignored) {}
        }
    }

    static String systemLabel(boolean on) {
        return on ? "☑ 系统通话接管（真呼叫进系统 · 界面 IK 全屏显示）"
                : "☐ 系统通话接管（关：只在本机模拟）";
    }

    /** 上一次弹出通道的结果，进页面就能看到，不用再猜 */
    void reportPop(String what) {
        try {
            sp.edit().putString("pop_result", what == null ? "" : what)
                    .putLong("pop_at", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
        refreshPopLine();
    }

    private String popResult() {
        try { return sp.getString("pop_result", ""); } catch (Throwable t) { return ""; }
    }

    private boolean hasOverlay() {
        try { return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this); } catch (Throwable t) { return false; }
    }

    private void refreshPopLine() {
        if (popLine == null) return;
        String v = verName == null || verName.isEmpty() ? "" : "v" + verName + " · ";
        String r = popResult();
        String head = v + "本机全屏来电";
        if (r.isEmpty() || "全屏通知已发 · 锁屏/后台可弹".equals(r)) {
            popLine.setTextColor(Tools.subTextColor(this));
            popLine.setText(head + " · 通道就绪（点这里看诊断）");
        } else {
            popLine.setTextColor(0xFFF59E0B);
            popLine.setText(head + " · 上次：" + r + "（点这里看诊断）");
        }
    }

    /** 弹出通道诊断：哪一环卡住，一眼看出来 */
    private void showPopupDiag() {
        StringBuilder sb = new StringBuilder();
        sb.append("版本：").append(verName == null || verName.isEmpty() ? "未知" : verName).append('\n');
        sb.append("悬浮窗（显示在其他应用上层）：").append(hasOverlay() ? "已开" : "未开").append('\n');
        boolean noti = true;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            noti = nm != null && nm.areNotificationsEnabled();
        } catch (Throwable ignored) {}
        sb.append("通知总开关：").append(noti ? "已开" : "被关掉（系统设置里打开）").append('\n');
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                NotificationChannel ch = nm.getNotificationChannel(CH_FULLSCREEN_V2);
                if (ch == null) {
                    sb.append("来电通知渠道：还没建（点一次模拟来电就会自动建）\n");
                } else {
                    int im = ch.getImportance();
                    sb.append("来电通知渠道：").append(im >= NotificationManager.IMPORTANCE_HIGH ? "高（能全屏）"
                            : "被降到 " + im + "（去通知设置里把「模拟来电（全屏）」调回「紧急/允许打扰」）").append('\n');
                }
            }
        } catch (Throwable ignored) {}
        if (Build.VERSION.SDK_INT >= 34) {
            boolean fs = true;
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                fs = nm == null || nm.canUseFullScreenIntent();
            } catch (Throwable ignored) {}
            sb.append("全屏通知权限：").append(fs ? "已允许" : "未允许（去系统设置 → 通知 → 全屏通知 打开）").append('\n');
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            boolean ign = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            sb.append("电池优化：").append(ign ? "已忽略（后台不被限）" : "未忽略（红米会清后台，建议加到「无限制」）").append('\n');
        } catch (Throwable ignored) {}
        sb.append("系统来电界面：").append(SimCallConnectionService.canUseSystemCall(this)
                ? "已接管（来电由系统电话界面响铃）" : "系统不接受第三方来电，用 IK 全屏界面").append('\n');
        String r = popResult();
        sb.append("上次弹出结果：").append(r.isEmpty() ? "还没有记录" : r).append('\n');
        sb.append("\n同一台机器上另一个电话模拟 App 能弹，说明系统这道门是开着的；\n");
        sb.append("IK 这边只要能拿到通知或悬浮窗其中一项，就一样能弹。");
        final String text = sb.toString();
        new AlertDialog.Builder(this)
                .setTitle("来电弹出诊断")
                .setMessage(text)
                .setPositiveButton("知道了", null)
                .setNeutralButton("去开悬浮窗", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Throwable t) { toast("这个机型没有悬浮窗设置页"); }
                })
                .show();
    }

    /** 接通后靠近耳朵自动熄屏（省电，也像真手机），挂断立刻恢复 */
    private void holdProximity(boolean on) {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            if (on) {
                if (proxWake == null) {
                    proxWake = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "IK:simcall-prox");
                    proxWake.setReferenceCounted(false);
                }
                if (!proxWake.isHeld()) proxWake.acquire();
            } else if (proxWake != null && proxWake.isHeld()) {
                proxWake.release();
            }
        } catch (Throwable ignored) {}
    }

    /** 挂断后的复盘卡：时长、对白句数，可一键再来一次 */
    private void showSummary(long dur, int said) {
        StringBuilder msg = new StringBuilder();
        msg.append("场景：").append(sceneLabel())
                .append("\n对方：").append(pendingName).append("\n号码：").append(pendingNumber)
                .append("\n通话时长：").append(String.format(Locale.US, "%02d:%02d", dur / 60, dur % 60))
                .append("\n本次对白：").append(said).append(" 句");
        if (!saidLines.isEmpty()) {
            msg.append("\n\n这次说的：");
            int n = 0;
            for (String line : saidLines) {
                if (++n > 6) { msg.append("\n…"); break; }
                msg.append("\n").append(n).append(". ").append(line);
            }
        }
        final String full = msg.toString();
        new AlertDialog.Builder(this)
                .setTitle("通话结束")
                .setMessage(full)
                .setPositiveButton("再来一次", (d, w) -> {
                    callLayer.setVisibility(View.GONE);
                    setupLayer.setVisibility(View.VISIBLE);
                    delaySec = 0;
                    startCall();
                })
                .setNeutralButton("复制台词", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(
                                android.content.ClipData.newPlainText("模拟通话", full));
                        toast("台词已复制");
                    } catch (Throwable ignored) {}
                    finish();
                })
                .setNegativeButton("关闭", (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .show();
    }

    private String rateLabel(float r) {
        if (r < 0.95f) return "慢";
        if (r > 1.1f) return "快";
        return "正常";
    }

    private void applyRate() {
        try {
            if (tts != null) {
                tts.setSpeechRate(talkRate);
                tts.setPitch(voicePitch);
            }
        } catch (Throwable ignored) {}
    }

    private String pitchLabel(float v) {
        if (v < 0.7f) return "低沉";
        if (v < 0.95f) return "偏低";
        if (v > 1.15f) return "尖细";
        return "正常";
    }

    /** 当前该说哪几句：自定义场景用输入框那句；内置场景第一通取前 3 句，第二通接后 3 句 */
    /** 我的剧本：每行一句，最多 12 句 */
    private String[] customLines() {
        String raw = sp.getString("custom_script", "");
        if (raw == null || raw.trim().isEmpty()) return new String[0];
        java.util.List<String> list = new java.util.ArrayList<>();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty() && list.size() < 12) list.add(t);
        }
        return list.toArray(new String[0]);
    }

    private void editCustomScript() {
        final EditText ed = new EditText(this);
        ed.setText(sp.getString("custom_script", ""));
        ed.setHint("每行一句，最多 12 句\n第一通说前 3 句，第二通接后 3 句");
        ed.setMinLines(6);
        ed.setMaxLines(12);
        ed.setGravity(Gravity.TOP | Gravity.START);
        ed.setTextSize(14);
        ed.setTextColor(0xFFFFFFFF);
        ed.setHintTextColor(0xFF7E93AA);
        ed.setBackground(Tools.glassCard(this, 12));
        ed.setPadding(dp(12), dp(12), dp(12), dp(12));
        new AlertDialog.Builder(this)
                .setTitle("我的剧本")
                .setView(ed)
                .setPositiveButton("保存并使用", (d, w) -> {
                    sp.edit().putString("custom_script", ed.getText().toString().trim()).apply();
                    sceneIdx = SCENES.length + 1;
                    sp.edit().putInt("scene", sceneIdx).apply();
                    updateScenePreview();
                    int n = customLines().length;
                    toast(n == 0 ? "剧本是空的，先写几句" : "已保存 " + n + " 句，接通后按这个说");
                })
                .setNegativeButton("取消", null)
                .setNeutralButton("从剪贴板导入", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        CharSequence cs = (cm == null || cm.getPrimaryClip() == null
                                || cm.getPrimaryClip().getItemCount() == 0) ? null
                                : cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                        String txt = cs == null ? "" : cs.toString().trim();
                        if (txt.isEmpty()) { toast("剪贴板是空的"); return; }
                        String[] parts = txt.split("[\r\n。！？!?]+");
                        StringBuilder sb = new StringBuilder();
                        int n = 0;
                        for (String one : parts) {
                            String t = one.trim();
                            if (t.isEmpty()) continue;
                            if (++n > 12) break;
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(t);
                        }
                        sp.edit().putString("custom_script", sb.toString()).apply();
                        sceneIdx = SCENES.length + 1;
                        sp.edit().putInt("scene", sceneIdx).apply();
                        updateScenePreview();
                        toast("导入 " + n + " 句，已切到我的剧本");
                    } catch (Throwable t) {
                        toast("导入失败：" + t.getMessage());
                    }
                })
                .show();
    }

    private void updateScenePreview() {
        if (scenePreview == null) return;
        int my = SCENES.length + 1;
        StringBuilder sb = new StringBuilder();
        if (sceneIdx == 0) {
            sb.append("自定义单句：").append(script);
        } else if (sceneIdx == my) {
            String[] ls = customLines();
            if (ls.length == 0) {
                sb.append("我的剧本还是空的，点「我的剧本」写几句，每行一句");
            } else {
                sb.append("我的剧本（").append(ls.length).append(" 句）\n");
                for (int i = 0; i < ls.length; i++) {
                    sb.append(i + 1).append(". ").append(ls[i]);
                    if (i < ls.length - 1) sb.append('\n');
                }
            }
        } else if (sceneIdx > 0 && sceneIdx <= SCENES.length) {
            String[] sc = SCENES[sceneIdx - 1];
            sb.append("场景：").append(sc[0]).append("（第一通 1-3 句，第二通 4-6 句）\n");
            for (int i = 1; i < sc.length; i++) {
                sb.append(i).append(". ").append(sc[i]);
                if (i < sc.length - 1) sb.append('\n');
            }
        }
        scenePreview.setText(sb.toString());
    }

    /** 当前演练场景名，用于来电界面的小标签和复盘 */
    private String sceneLabel() {
        int my = SCENES.length + 1;
        if (sceneIdx == my) return "我的剧本";
        if (sceneIdx >= 1 && sceneIdx <= SCENES.length) return SCENES[sceneIdx - 1][0];
        return "随机对白";
    }

    private String[] buildLines() {
        int my = SCENES.length + 1;
        if (sceneIdx == my) {
            String[] ls = customLines();
            if (ls.length == 0) return new String[]{script};
            int from = secondScene ? Math.min(3, ls.length) : 0;
            int n = Math.min(3, ls.length - from);
            if (n <= 0) return new String[]{ls[ls.length - 1]};
            String[] out = new String[n];
            System.arraycopy(ls, from, out, 0, n);
            return out;
        }
        if (sceneIdx <= 0 || SCENES.length < sceneIdx) {
            return new String[]{script};
        }
        String[] sc = SCENES[sceneIdx - 1];
        int from = secondScene ? 4 : 1;
        int n = Math.min(3, sc.length - from);
        if (n <= 0) return new String[]{script};
        String[] out = new String[n];
        System.arraycopy(sc, from, out, 0, n);
        return out;
    }

    private void showLine(int i) {
        if (subtitle == null || curLines == null || i >= curLines.length) return;
        subtitle.setText("「" + curLines[i] + "」");
        if (!saidLines.contains(curLines[i])) saidLines.add(curLines[i]);
    }

    private void playLine(final int i) {
        if (curLines == null || i >= curLines.length) return;
        lineIdx = i;
        showLine(i);
        speak(curLines[i]);
        // 按句子长度估个间隔：短句 3 秒起，长句按 0.22 秒/字往上加
        int gap = 2200 + curLines[i].length() * 220;
        ui.postDelayed(() -> {
            if (!connected || !autoTalk || onHold) return;
            if (manualPace) {
                if (subtitle != null && i + 1 < curLines.length) {
                    subtitle.setText("「" + curLines[i] + "」\n（轮到你说，说完点「下一句」）");
                }
                if (btnNextRef != null) {
                    btnNextRef.setTextColor(0xFF7FE7DA);
                }
                // 停太久对面会追问，跟真人一样
                final int at = i;
                ui.postDelayed(() -> {
                    if (!connected || !manualPace || onHold || lineIdx != at) return;
                    if (subtitle != null && at + 1 < curLines.length) {
                        subtitle.setText("「" + curLines[at] + "」\n（喂？还在吗？）");
                    }
                    speak("喂？还在吗？");
                }, 9000);
                return;
            }
            if (i + 1 < curLines.length) {
                boolean insertMe = myVoice && (i == 0 || i == 2);
                if (insertMe) {
                    if (subtitle != null) subtitle.setText("（你）嗯，你说");
                    speak("嗯，你说");
                    ui.postDelayed(() -> {
                        if (connected && !onHold) playLine(i + 1);
                    }, 1100);
                } else {
                    playLine(i + 1);
                }
            } else if (subtitle != null) {
                subtitle.setText("（对方沉默…）");
            }
        }, gap);
    }

    /** 真录音：录你这一侧的麦克风，练完能回听自己怎么说的 */
    private void startRec() {
        try {
            if (Build.VERSION.SDK_INT >= 23
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                SimCallDiag.note("录音 [E-R1] 没有麦克风权限");
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 77);
                toast("录音失败 E-R1：没给麦克风权限。给一下再点录音");
                return;
            }
            File dir = new File(getFilesDir(), "simcall");
            if (!dir.exists() && !dir.mkdirs()) {
                SimCallDiag.note("录音 [E-R3] 存储目录建不出来");
                toast("录音失败 E-R3：App 私有目录写不了，清一下空间再试");
                return;
            }
            recPath = new File(dir, "rec-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + ".m4a").getAbsolutePath();
            recorder = new android.media.MediaRecorder();
            recorder.setAudioSource(android.media.MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(1);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(64000);
            recorder.setOutputFile(recPath);
            recorder.prepare();
            recorder.start();
            recordOn = true;
            recAt = System.currentTimeMillis();
            recordBtn.setText("● 00:00");
            toast("开始录音（只录你这边）");
        } catch (Throwable t) {
            try { if (recorder != null) recorder.release(); } catch (Throwable ignored) {}
            recorder = null;
            recordOn = false;
            recAt = 0;
            recordBtn.setText("录音");
            String c = recErrCode(t);
            SimCallDiag.note("录音 [" + c + "] " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : "：" + t.getMessage()));
            toast("录音失败 " + c + "：" + recErrText(c));
        }
    }

    /** 录音失败分码：权限 / 被占用 / 存储 / 其它，一句 toast 分不清是哪层 */
    private static String recErrCode(Throwable t) {
        String cls = t.getClass().getSimpleName();
        String msg = t.getMessage() == null ? "" : t.getMessage().toLowerCase(Locale.US);
        if (t instanceof SecurityException || msg.contains("permission")) return "E-R1";
        if (msg.contains("start failed") || msg.contains("stop failed")
                || msg.contains("already in use") || msg.contains("in use")
                || cls.equals("IllegalStateException")) return "E-R2";
        if (msg.contains("no such file") || msg.contains("not writable")
                || msg.contains("read-only") || msg.contains("enospc")
                || msg.contains("prepare failed")) return "E-R3";
        return "E-R4";
    }

    private static String recErrText(String c) {
        if ("E-R1".equals(c)) return "没有麦克风权限，去系统设置给 IK 开「麦克风」";
        if ("E-R2".equals(c)) return "麦克风被别的应用占着（通话/录音/语音助手），关掉它再试";
        if ("E-R3".equals(c)) return "存储写不了，清一点空间再试";
        return "系统拒绝了录音设备，部分 ROM 通话中不允许第三方录音";
    }

    private void stopRec(boolean tip) {
        if (recorder == null) { recordOn = false; return; }
        try { recorder.stop(); } catch (Throwable ignored) {}
        try { recorder.release(); } catch (Throwable ignored) {}
        recorder = null;
        recordOn = false;
        long sec = recAt > 0 ? (System.currentTimeMillis() - recAt) / 1000 : 0;
        recAt = 0;
        recordBtn.setText("录音");
        if (recPath != null) {
            sp.edit().putString("last_rec", recPath).apply();
            pendingRec = recPath;
            if (tip) toast("录音已存（" + sec + " 秒），记录里点开可回放");
        }
    }

    private void playRec(String path) {
        try {
            File f = new File(path);
            if (!f.exists()) { toast("录音文件不见了"); return; }
            if (recPlayer != null) { try { recPlayer.release(); } catch (Throwable ignored) {} recPlayer = null; }
            recPlayer = new android.media.MediaPlayer();
            recPlayer.setDataSource(path);
            recPlayer.setOnCompletionListener(mp -> {
                try { mp.release(); } catch (Throwable ignored) {}
                if (recPlayer == mp) recPlayer = null;
            });
            recPlayer.prepare();
            recPlayer.start();
            toast("回放中…");
        } catch (Throwable t) {
            toast("回放失败：" + t.getMessage());
        }
    }

    /** 对方先挂：演练被拒绝/被挂断的场面 */
    private void remoteHangup() {
        if (!connected) { toast("接通后才能用"); return; }
        ui.removeCallbacksAndMessages(null);
        try {
            if (tts != null) tts.stop();
        } catch (Throwable ignored) {}
        stopNoise();
        if (subtitle != null) subtitle.setText("（对方已挂断）");
        callState.setText("对方已挂断");
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70);
            tone.startTone(ToneGenerator.TONE_SUP_BUSY, 1200);
        } catch (Throwable ignored) {}
        ui.postDelayed(() -> hangUp(true, false), 1600);
    }

    /** 长按「下一句」重听上一句，练的时候卡住了用得上 */
    private void replayPrev() {
        if (!connected) { toast("接通后才能重听"); return; }
        if (curLines == null) curLines = buildLines();
        int pv = Math.max(0, lineIdx - 1);
        if (pv == lineIdx && lineIdx == 0) { toast("已经是第一句了"); }
        if (btnNextRef != null) btnNextRef.setTextColor(0xFFE8F0FF);
        playLine(pv);
    }

    /** 手动「下一句」：不想等就点一下 */
    private void nextLine() {
        if (!connected) { toast("接通后才能翻台词"); return; }
        if (curLines == null) curLines = buildLines();
        if (btnNextRef != null) btnNextRef.setTextColor(0xFFE8F0FF);
        int nxt = lineIdx + 1;
        if (nxt >= curLines.length) {
            toast("这段说完了，可以挂断了");
            return;
        }
        playLine(nxt);
    }

    /** 通话中的常驻通知：切出去也能挂断、点回来 */
    private void notifyOngoing() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            String chId = "ik_simcall_ongoing";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = nm.getNotificationChannel(chId);
                if (ch == null) {
                    ch = new NotificationChannel(chId, "模拟通话中", NotificationManager.IMPORTANCE_LOW);
                    ch.setDescription("通话进行中的状态条，可挂断或回到通话界面");
                    ch.setShowBadge(false);
                    ch.setSound(null, null);
                    nm.createNotificationChannel(ch);
                }
            }
            Intent back = new Intent(this, SimCallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(this, NOTI_ONGOING, back, piFlags);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, chId)
                    : new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_simcall)
                    .setContentTitle("模拟通话中 · " + pendingName)
                    .setContentText(pendingNumber + " · 点回来继续")
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(pi);
            try {
                Intent hang = new Intent(this, SimCallAlarmReceiver.class)
                        .setAction(SimCallAlarmReceiver.ACTION_HANGUP)
                        .putExtra("noti", NOTI_ONGOING);
                PendingIntent hpi = PendingIntent.getBroadcast(this, 3003, hang, piFlags);
                b.addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_simcall), "挂断", hpi).build());
            } catch (Throwable ignored) {}
            nm.notify(NOTI_ONGOING, b.build());
        } catch (Throwable ignored) {}
    }

    private void cancelOngoing() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_ONGOING);
        } catch (Throwable ignored) {}
    }

    private void cancelFullScreenCall() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_CALL);
        } catch (Throwable ignored) {}
    }

    /** 当前能不能画出"盖在别的应用/锁屏上面"的界面（红米叫「后台弹出界面」） */
    private boolean canPopOnTop() {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        } catch (Throwable t) {
            return true;
        }
    }

    /** 手动开权限：全屏通知 + 悬浮窗，两个入口都给 */
    private void openPopupPermissionHelp() {
        String[] items = {
                "允许「显示在其他应用上层」（锁屏/前台也能盖上来）",
                "允许通知 / 全屏通知（Android 14 起需要单独开）",
                "后台弹出界面 / 自启动（" + SimCallDevices.brand() + " 专有，默认是关的）",
                "电池优化白名单（久一点不被清后台）",
                "锁屏来电测试（5 秒后响，先锁屏）"
        };
        new AlertDialog.Builder(this)
                .setTitle("让来电必弹出来")
                .setItems(items, (d, w) -> {
                    if (w == 0) {
                        SimCallDevices.openOverlay(this);
                    } else if (w == 1) {
                        SimCallDevices.openNoti(this);
                    } else if (w == 2) {
                        SimCallDevices.openAppPerm(this);
                        toast("找到 IK，把「后台弹出界面」「锁屏显示」「自启动」都打开");
                    } else if (w == 3) {
                        SimCallDevices.openBattery(this);
                    } else {
                        delaySec = 5;
                        toast("5 秒后响铃，现在按电源键锁屏试试");
                        startCall();
                    }
                }).show();
    }

    private void showIncoming() {
        setupLayer.setVisibility(View.GONE);
        callLayer.setVisibility(View.VISIBLE);
        startAvatarPulse();
        callState.setText("来电中…");
        try {
            if (carrierText != null) {
                String extra = "";
                try {
                    PhoneLocator.Result r = PhoneLocator.find(SimCallActivity.this, pendingNumber);
                    if (r != null) {
                        String c = r.carrier == null ? "" : r.carrier;
                        String loc = ((r.province == null ? "" : r.province) + " " + (r.city == null ? "" : r.city)).trim();
                        extra = (" · " + c + " " + loc).trim();
                    }
                } catch (Throwable ignored2) {}
                carrierText.setText("模拟来电" + (extra.isEmpty() ? "" : extra));
            }
        } catch (Throwable ignored) {}
        ringing = true;
        ringAt = System.currentTimeMillis();
        wakeScreen();
        String popErr = notifyFullScreen(this,
                pendingName == null || pendingName.isEmpty() ? "未知号码" : pendingName,
                pendingNumber == null ? "" : pendingNumber);
        reportPop(popErr.isEmpty() ? "全屏通知已发 · 锁屏/后台可弹" : popErr);
        if (btnSilenceRing != null) {
            btnSilenceRing.setText("静音铃声");
            btnSilenceRing.setEnabled(true);
            btnSilenceRing.setVisibility(View.VISIBLE);
        }
        if (!silentRing) {
            playRing();
            vibrate(true);
        }
        saveRecord("来电");
        ui.postDelayed(() -> {
            if (ringing) callState.setText("未接来电 · 仍在响铃");
        }, 18000);
        // 60 秒没人接就按未接处理，跟真电话一致，也免得一直响下去
        ui.postDelayed(() -> {
            if (!ringing) return;
            ringing = false;
            stopRing();
            vibrate(false);
            if (btnSilenceRing != null) btnSilenceRing.setVisibility(View.GONE);
            cancelFullScreenCall();
            saveRecord("未接");
            notifyMissed();
            toast("响铃 60 秒无人接听，已记为未接来电");
            finish();
        }, 60000);
    }

    /** 静音铺上之后补响（探针判定系统没画界面时才调） */
    private void startRingVibrate() {
        if (!ringing) return;
        playRing();
        vibrate(true);
        if (callState != null) callState.setText("来电中…");
        if (btnSilenceRing != null) {
            btnSilenceRing.setText("静音铃声");
            btnSilenceRing.setEnabled(true);
            btnSilenceRing.setVisibility(View.VISIBLE);
        }
    }

    private void acceptCall() { acceptCall(false); }

    private void acceptCall(boolean fromSystem) {
        if (!ringing && connected) return;
        ringing = false;
        stopRing();
        vibrate(false);
        if (btnSilenceRing != null) btnSilenceRing.setVisibility(View.GONE);
        cancelFullScreenCall();
        cancelOngoing();
        connected = true;
        connectAt = System.currentTimeMillis();
        spoken = 0;
        holdProximity(true);
        takeAudioFocus();
        startCallWatch();
        if (ttsLangMissing) toast("本机没有中文语音包，只有字幕没声音，去设置里装一个");
        if (!fromSystem) {
            try { SimCallConnectionService.answer(); } catch (Throwable ignored) {}
        }
        // 接通了就撤掉 45 秒防残留保险，否则练长一点会被系统半路掐断
        try { SimCallConnectionService.cancelAutoKill(); } catch (Throwable ignored) {}
        notifyOngoing();
        connectAt = System.currentTimeMillis();
        callNumber.setVisibility(View.GONE);
        startAvatarPulse();
        callState.setText("通话中 00:00");
        ui.removeCallbacks(tick);
        ui.post(tick);
        lineIdx = 0;
        curLines = buildLines();
        subtitle.setVisibility(View.VISIBLE);
        saidLines.clear();
        if (autoTalk) {
            subtitle.setText("（你）喂？");
            speak("喂？");
            ui.postDelayed(() -> {
                if (connected && !onHold) playLine(0);
            }, 1200);
        } else {
            showLine(0);
        }
        startNoise();
        saveRecord("已接");
        toast(fromSystem ? "系统已接听" : "已接听（模拟）");
    }

    public void onSystemAnswered() { acceptCall(true); }

    public void onSystemDisconnected() {
        if (!ringing && !connected) return;
        toast("系统已挂断");
        hangUp(true, true);
    }

    private void rejectOrHang() {
        if (ringing) {
            saveRecord("未接");
            notifyMissed();
            showRejectDialog();
        } else {
            hangUp(true);
        }
    }

    private void showRejectDialog() {
        String[] items = {"直接挂断", "回复「开会中，稍后联系你」", "回复「不方便接，稍后回」", "回复「在路上了」"};
        new AlertDialog.Builder(this)
                .setTitle("拒接")
                .setItems(items, (d, w) -> {
                    if (w > 0) toast("已选择快捷回复（仅演示，不发送短信）");
                    hangUp(true);
                }).show();
    }

    private void hangUp(boolean finishPage) { hangUp(finishPage, false); }

    private void hangUp(boolean finishPage, boolean fromSystem) {
        stopAvatarPulse();
        boolean wasConnected = connected;
        long dur = wasConnected && connectAt > 0 ? (System.currentTimeMillis() - connectAt) / 1000 : 0;
        final int said = spoken;
        ringing = false;
        connected = false;
        connectAt = 0;
        holdProximity(false);
        dropAudioFocus();
        stopRec(false);
        stopRing();
        if (subtitle != null) subtitle.setVisibility(View.GONE);
        ui.removeCallbacksAndMessages(null);
        secondScene = false;
        onHold = false;
        if (btnHold != null) btnHold.setText("保留");
        stopCallWatch();
        vibrate(false);
        stopNoise();
        cancelFullScreenCall();
        releaseWakeScreen();
        ui.removeCallbacks(tick);
        if (!fromSystem) {
            try { SimCallConnectionService.disconnect(); } catch (Throwable ignored) {}
        }
        try {
            AudioManager am2 = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am2 != null && !SimCallConnectionService.isRealCallInProgress(this)) {
                int md = am2.getMode();
                if (md == AudioManager.MODE_IN_COMMUNICATION
                        || md == AudioManager.MODE_RINGTONE
                        || md == AudioManager.MODE_IN_CALL) {
                    am2.setSpeakerphoneOn(false);
                    am2.setMode(AudioManager.MODE_NORMAL);
                }
            }
        } catch (Throwable ignored) {}
        if (wasConnected) {
            statCount++;
            statSeconds += dur;
            sp.edit().putLong("stat_count", statCount).putLong("stat_seconds", statSeconds).apply();
            refreshStatLine();
        }
        saveRecord("已挂");
        toast("已挂断（模拟）");
        if (secondCall && finishPage) {
            ui.postDelayed(() -> {
                secondText.setText("再次来电…");
                secondScene = true;   // 第二通接同一场景的后半段，剧情连得上
                showIncoming();
            }, 8000);
            // 第二通一旦接起来就续命，别在通话中被 40 秒定时器强关
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!finishPage) return;
                    if (connected) { ui.postDelayed(this, 20000); return; }
                    finish();
                }
            }, 40000);
        } else if (finishPage) {
            if (wasConnected) showSummary(dur, said);
            else finish();
        }
    }

    private void notifyMissed() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("ik_simcall", "模拟来电", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(this, SimCallActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            Notification n = (Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, "ik_simcall")
                    : new Notification.Builder(this))
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle("未接来电 · " + pendingName)
                    .setContentText(groupNumber(pendingNumber) + "（模拟记录）")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(0x5C11, n);
        } catch (Throwable ignored) {}
    }

    private void playRing() {
        int mode = sp.getInt("ring", 0);
        if (mode == 1) return;
        try {
            Uri uri;
            if (mode == 2 && sp.getString("ring_uri", null) != null) {
                uri = Uri.parse(sp.getString("ring_uri", null));
            } else {
                uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE);
            }
            ringPlayer = new MediaPlayer();
            ringPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            ringPlayer.setDataSource(this, uri);
            ringPlayer.setLooping(true);
            ringPlayer.prepare();
            ringPlayer.start();
            if (fadeRing) {
                ringPlayer.setVolume(0.3f, 0.3f);
                fadeVolume(0.3f);
            }
        } catch (Throwable t) {
            // 自定义音频失效时退回系统铃声
            try {
                ringPlayer = MediaPlayer.create(this,
                        android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE));
                if (ringPlayer != null) { ringPlayer.setLooping(true); ringPlayer.start(); }
            } catch (Throwable ignored) {}
        }
    }

    private void fadeVolume(final float from) {
        final long t0 = System.currentTimeMillis();
        ui.post(new Runnable() {
            @Override public void run() {
                if (ringPlayer == null || !ringing) return;
                float p = Math.min(1f, (System.currentTimeMillis() - t0) / 3000f);
                float v = from + (1f - from) * p;
                try { ringPlayer.setVolume(v, v); } catch (Throwable ignored) {}
                if (p < 1f) ui.postDelayed(this, 120);
            }
        });
    }

    private void stopRing() {
        try { if (ringPlayer != null) { ringPlayer.stop(); ringPlayer.release(); } } catch (Throwable ignored) {}
        ringPlayer = null;
    }

    private void vibrate(boolean on) {
        try {
            if (vibrator == null) vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (!on) { vibrator.cancel(); return; }
            int mode = sp.getInt("vib_mode", 0);
            if (mode == 2) return;
            long[] pattern = mode == 0 ? new long[]{0, 800, 600, 800, 600} : new long[]{0, 220, 240, 220, 240};
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
            } else vibrator.vibrate(pattern, 0);
        } catch (Throwable ignored) {}
    }

    /** 接通期间盯一下系统通话状态：真有电话打进来就让路，别占着通道 */
    @SuppressWarnings("deprecation")
    private void startCallWatch() {
        stopCallWatch();
        try {
            android.telephony.TelephonyManager tm =
                    (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (tm == null) return;
            psl = new android.telephony.PhoneStateListener() {
                @Override public void onCallStateChanged(int state, String incoming) {
                    if (state == android.telephony.TelephonyManager.CALL_STATE_RINGING
                            && connected && !ringing) {
                        toast("检测到真实来电，模拟通话已结束");
                        hangUp(true, true);
                    }
                }
            };
            tm.listen(psl, android.telephony.PhoneStateListener.LISTEN_CALL_STATE);
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void stopCallWatch() {
        try {
            if (psl == null) return;
            android.telephony.TelephonyManager tm =
                    (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (tm != null) tm.listen(psl, android.telephony.PhoneStateListener.LISTEN_NONE);
        } catch (Throwable ignored) {}
        psl = null;
    }

    /** 接通时抢一下通话音频焦点，别让后台音乐盖着走；挂断归还 */
    private void takeAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            if (afListener == null) afListener = focusChange -> {};
            am.requestAudioFocus(afListener, AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        } catch (Throwable ignored) {}
    }

    private void dropAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null && afListener != null) am.abandonAudioFocus(afListener);
        } catch (Throwable ignored) {}
    }

    private void speak(String text) {
        spoken++;
        if (muted) return;
        if (ttsReady) {
            try { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "simcall"); } catch (Throwable ignored) {}
        }
    }

    /** 通话底噪：程序生成的极低音量白噪，让通话更像真的 */
    private void startNoise() {
        stopNoise();
        if (noiseLevel <= 0) return;
        try {
            final int rate = 22050;
            final int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            noise = new AudioTrack(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    new AudioFormat.Builder().setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    Math.max(min, 4096), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            noise.setVolume(noiseLevel >= 2 ? 0.11f : 0.04f);
            noise.play();
            new Thread(() -> {
                Random r = new Random();
                short[] buf = new short[1024];
                while (noise != null && noise.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                    for (int i = 0; i < buf.length; i++) buf[i] = (short) (r.nextInt(1600) - 800);
                    try { noise.write(buf, 0, buf.length); } catch (Throwable t) { break; }
                }
            }, "ik-call-noise").start();
        } catch (Throwable ignored) {}
    }

    private void stopNoise() {
        try {
            if (noise != null) { noise.stop(); noise.release(); }
        } catch (Throwable ignored) {}
        noise = null;
    }

    private String groupNumber(String num) {
        String digits = num.replaceAll("[^0-9+]", "");
        if (digits.length() == 11) return digits.substring(0, 3) + " " + digits.substring(3, 7) + " " + digits.substring(7);
        if (digits.length() > 7) return digits.substring(0, 3) + " " + digits.substring(3);
        return num;
    }

    private void refreshAccountState() {
        if (accountState == null) return;
        try {
            SimCallConnectionService.ensureRegistered(this);
            boolean listOk = SimCallConnectionService.listAccountOk;
            boolean providerOk = SimCallConnectionService.providerOk;
            boolean dialer = SimCallConnectionService.isDefaultDialer(this);
            android.util.Log.i("IK-SimCall", "listOk=" + listOk + " providerOk=" + providerOk
                    + " providerDisabled=" + SimCallConnectionService.providerDisabled
                    + " defaultDialer=" + dialer + " err=" + SimCallConnectionService.lastError);
            // v5.5.147：主路径变成「通话提供方账号 + 系统来电界面」，不再要求默认拨号应用
            if (providerOk && !SimCallConnectionService.providerDisabled) {
                accountState.setTextColor(0xFF16A34A);
                accountState.setOnClickListener(null);
                accountState.setText("★ 系统来电界面已接管 · 来电由系统电话界面响铃"
                        + "（各机型样式不同，切后台有系统「返回通话」）");
                if (sysBtn != null) sysBtn.setText("管理通话账号");
                return;
            }
            if (providerOk) {
                accountState.setTextColor(0xFFF59E0B);
                accountState.setText("⚠ IK 的通话账户被关掉了 · 点这里去系统「通话账户」把「"
                        + SimCallConnectionService.ACCOUNT_LABEL + "」打开");
                accountState.setOnClickListener(v -> openSystemPhoneAccounts());
                if (sysBtn != null) sysBtn.setText("通话账号与自检");
                return;
            }
            // CP 账号没注册上：走自管账号，电话能进系统通道，界面由 IK 自己画
            accountState.setTextColor(0xFF38BDF8);
            accountState.setOnClickListener(null);
            accountState.setText(systemMode && listOk
                    ? "● 已进系统通话通道 · 本机不允许系统画第三方来电，界面由 IK 全屏显示"
                    : "● 本机全屏来电 · 锁屏 / 后台 / 息屏都能弹（铃声、接听、计时、对白齐全）");
            if (sysBtn != null) sysBtn.setText("通话账号与自检");
            if (systemToggle != null) systemToggle.setText(systemLabel(systemMode));
        } catch (Throwable t) {
            accountState.setTextColor(0xFF7E93AA);
            accountState.setText("● 全屏来电已就绪");
        }
    }

    /** 完整错误文本弹窗：系统 toast 会截断异常，这里给全量 + 一键复制，方便回传定位 */
    private void showRegError(String title, String detail) {
        try {
            final String text = detail == null || detail.isEmpty() ? "系统未返回原因" : detail;
            AlertDialog d = new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(text)
                    .setPositiveButton("知道了", null)
                    .setNeutralButton("复制", (dd, w) -> {
                        try {
                            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_reg_error", text));
                            toast("已复制完整错误");
                        } catch (Throwable ignored) {}
                    })
                    .create();
            d.show();
            if (d.getWindow() != null) {
                // 让长文本可滚动
                android.widget.TextView tv = d.findViewById(android.R.id.message);
                if (tv != null) tv.setTextIsSelectable(true);
            }
        } catch (Throwable t) {
            toast(title + "：" + text2(detail));
        }
    }

    private static String text2(String s) {
        return s == null || s.isEmpty() ? "系统未返回原因" : s;
    }

    /**
     * v5.5.106：点按钮先真正注册一次，并当场告诉结果；
     * 失败会带上具体原因（SecurityException / 被拦截 / 版本不支持），不再静默回落到本机模式。
     */
    private void registerNow() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                java.util.ArrayList<String> need = new java.util.ArrayList<>();
                if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
                    need.add(Manifest.permission.READ_PHONE_STATE);
                if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED)
                    need.add(Manifest.permission.CALL_PHONE);
                // Android 15/16：读自己注册的通话账号要 READ_PHONE_NUMBERS，不给会读不到状态
                if (Build.VERSION.SDK_INT >= 26
                        && checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) != PackageManager.PERMISSION_GRANTED)
                    need.add(Manifest.permission.READ_PHONE_NUMBERS);
                if (!need.isEmpty()) {
                    requestPermissions(need.toArray(new String[0]), REQ_PHONE_STATE);
                    return;
                }
            }
        } catch (Throwable ignored) {}
        boolean ok = SimCallConnectionService.ensureRegistered(this);
        String err = SimCallConnectionService.lastError;
        if (SimCallConnectionService.providerOk) {
            toast("已注册通话提供方账号 · 来电能由系统电话界面响铃");
        } else if (ok) {
            toast("账号已登记，但本机不让系统画第三方来电，来电由 IK 全屏显示（效果一样）"
                    + (SimCallConnectionService.providerError.isEmpty()
                        ? "" : " · 系统原话：" + text2(SimCallConnectionService.providerError)));
        } else {
            showRegError("注册失败", text2(err));
        }
        refreshAccountState();
    }

    /** 账号 / 自检 / 清理残留，全收在一个入口，别让用户到处找 */
    private void showAccountMenu() {
        String[] items = {"来电弹出权限（锁屏 / 后台必弹）", "弹出诊断（为什么没弹）",
                "3 秒后弹一次（回桌面看效果）", "一键诊断（整段可复制）", "清理残留的模拟通话",
                "注册 / 修正通话账号", "打开系统「通话账号」页"};
        new AlertDialog.Builder(this)
                .setTitle("模拟通话")
                .setItems(items, (d, w) -> {
                    if (w == 0) openPopupPermissionHelp();
                    else if (w == 1) showPopupDiag();
                    else if (w == 2) {
                        delaySec = 3;
                        toast("3 秒后弹出 · 现在按 Home 回桌面等它");
                        startCall();
                    } else if (w == 3) runSelfCheck();
                    else if (w == 4) {
                        boolean had = SimCallConnectionService.abortStale(this);
                        SimCallConnectionService.listAccountOk = false;
                        refreshAccountState();
                        toast(had ? "已清理残留通话，音频模式已复位" : "没有残留通话");
                    } else if (w == 5) registerNow();
                    else openSystemPhoneAccounts();
                }).show();
    }

    /**
     * 模拟来电自检。
     *
     * 注册这一环涉及权限、账号能力、系统默认拨号应用、ROM 拦截四层，
     * 出问题时只看一句 toast 根本判断不了是哪层。这里逐项体检，一条条列出来，
     * 有问题的直接给原因和下一步，最后可以一键复制发给开发者。
     */
    private void runSelfCheck() {
        final StringBuilder sb = new StringBuilder();
        sb.append("【1 系统版本】SDK ").append(Build.VERSION.SDK_INT)
                .append(Build.VERSION.SDK_INT >= 26 ? " · 支持通话账号" : " · 低于 8.0，不支持").append('\n');

        String p1 = permLine(Manifest.permission.MANAGE_OWN_CALLS);
        String p2 = permLine(Manifest.permission.READ_PHONE_STATE);
        String p3 = permLine(Manifest.permission.CALL_PHONE);
        String p4 = permLine(Manifest.permission.READ_PHONE_NUMBERS);
        sb.append("【2 权限】\n").append(p1).append('\n').append(p2).append('\n')
                .append(p3).append('\n').append(p4).append('\n');

        TelecomManager tm = null;
        try { tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE); } catch (Throwable ignored) {}
        sb.append("【3 Telecom】").append(tm == null ? "拿不到 TelecomManager（系统异常）" : "正常").append('\n');
        sb.append("【3.5 来电界面】").append(uiSystem
                ? "先交给系统（1.8 秒没画面自动切回 IK 全屏）"
                : "IK 全屏界面（默认 · 自己画，每台机器都能弹）").append('\n');

        boolean ok = SimCallConnectionService.ensureRegistered(this);
        boolean listOk = SimCallConnectionService.listAccountOk;
        boolean cpOk = SimCallConnectionService.providerOk;
        sb.append("【4 账号注册】").append(ok ? "成功" : "失败：").append(ok ? "" : text2(SimCallConnectionService.lastError)).append('\n');
        sb.append("　自管兜底账号：").append(listOk ? "已注册" : "没注册上").append('\n');
        sb.append("　通话提供方账号（系统来电界面）：")
                .append(cpOk ? "已注册" : "未注册（" + text2(SimCallConnectionService.providerError) + "）").append('\n');
        if (cpOk && tm != null) {
            PhoneAccount cp = null;
            try { cp = tm.getPhoneAccount(SimCallConnectionService.handleProvider(this)); } catch (Throwable ignored) {}
            sb.append("　　CP 账号状态：").append(cp == null ? "查不到（ROM 拦截）"
                    : (cp.isEnabled() ? "已启用 · 能力 " + cp.getCapabilities() : "被关掉（去系统「通话账户」打开）"))
                    .append('\n');
        }
        sb.append("　系统通话通道：")
                .append(SimCallConnectionService.canUseSystemCall(this)
                        ? "走通话提供方账号，系统电话界面亲自响铃"
                        : (systemMode ? "走自管账号（系统侧是否记通话记录由 ROM 决定，界面按下面的设置）" : "已关闭，只在本机模拟"))
                .append('\n');
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            sb.append("　音频模式：").append(am == null ? "读不到" : String.valueOf(am.getMode()))
                    .append("　真通话中：").append(SimCallConnectionService.isRealCallInProgress(this) ? "是" : "否")
                    .append('\n');
        } catch (Throwable ignored) {}

        PhoneAccount acc = null;
        try { acc = tm == null ? null : tm.getPhoneAccount(SimCallConnectionService.handle(this)); } catch (Throwable ignored) {}
        sb.append("【5 账号状态】");
        if (acc == null) {
            sb.append("系统里查不到这个账号（多半是权限没给或注册被拦）\n");
        } else {
            sb.append(acc.isEnabled() ? "已启用" : "已注册但被关掉（去系统「通话账户」打开）").append('\n');
            try {
                sb.append("　能力：").append(acc.getCapabilities() == 0 ? "0（异常）" : String.valueOf(acc.getCapabilities())).append('\n');
                sb.append("　支持 scheme：").append(acc.getSupportedUriSchemes()).append('\n');
            } catch (Throwable ignored) {}
        }

        try {
            String dialer = tm == null ? null : tm.getDefaultDialerPackage();
            sb.append("【6 默认拨号应用】").append(dialer == null ? "读不到" : dialer).append('\n');
        } catch (Throwable t) {
            sb.append("【6 默认拨号应用】读不到（缺权限）\n");
        }

        try {
            android.content.pm.PackageManager pm = getPackageManager();
            Intent probe = new Intent("android.telecom.action.CHANGE_PHONE_ACCOUNTS");
            boolean canOpen = !pm.queryIntentActivities(probe, 0).isEmpty();
            sb.append("【7 系统「通话账户」页】").append(canOpen ? "可打开" : "这个 ROM 没有该页面，只能靠自检确认").append('\n');
        } catch (Throwable ignored) {}

        try {
            boolean mm = SimCallConnectionService.accountLabel(this) != null;
            sb.append("【8 账号显示名】").append(mm ? SimCallConnectionService.accountLabel(this) : "空").append('\n');
        } catch (Throwable ignored) {}

        sb.append("【9 弹出通道】\n");
        sb.append("　悬浮窗：").append(hasOverlay() ? "已开" : "未开").append('\n');
        try {
            NotificationManager nm2 = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            sb.append("　通知：").append(nm2 != null && nm2.areNotificationsEnabled() ? "已开" : "被关").append('\n');
            if (Build.VERSION.SDK_INT >= 26 && nm2 != null) {
                NotificationChannel c2 = nm2.getNotificationChannel(CH_FULLSCREEN_V2);
                sb.append("　渠道：").append(c2 == null ? "未建" : ("importance=" + c2.getImportance())).append('\n');
            }
        } catch (Throwable ignored) {}
        String lastPop = popResult();
        sb.append("　上次弹出：").append(lastPop.isEmpty() ? "无记录" : lastPop).append('\n');

        // v5.5.199：厂商适配项（小米的「后台弹出界面」、电池白名单这些以前一句没提）
        sb.append("【9.5 机型适配】\n");
        for (String line : SimCallDevices.dump(this).split("\n")) {
            if (!line.trim().isEmpty()) sb.append("　").append(line).append('\n');
        }

        // v5.5.194：把「这通到底走了哪一档」摆进来，配合角标和通道历史
        sb.append(SimCallDiag.dump());
        sb.append("【12 录音】");
        sb.append(permLineText(Manifest.permission.RECORD_AUDIO));
        try {
            File last = sp.getString("last_rec", null) == null ? null : new File(sp.getString("last_rec", ""));
            sb.append("　上一段录音：").append(last == null || !last.exists()
                    ? "没有" : RemoteFiles.human(last.length())).append('\n');
        } catch (Throwable ignored) {
            sb.append("　上一段录音：读不到\n");
        }

        sb.append("\n建议：");
        if (Build.VERSION.SDK_INT < 26) sb.append("系统太老，模拟来电只能用应用内自绘界面。");
        else if (SimCallConnectionService.canUseSystemCall(this))
            sb.append("IK 的通话提供方账号已注册，来电会交给系统电话界面响铃；如果系统界面被你在「通话账户」里关掉，记得打开。");
        else
            sb.append("来电由 IK 全屏界面弹出：铃声、接听、通话计时、对白全都有，锁屏/后台/息屏也会弹；若点了没反应，先开「来电弹出权限」里的悬浮窗与全屏通知，再试菜单里的锁屏来电测试。");

        final String report = sb.toString();
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("模拟来电 · 一键诊断")
                .setMessage(report)
                .setPositiveButton("知道了", null)
                .setNeutralButton("复制整段", (dd, w) -> {
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ik_simcall_check", report));
                        toast("已复制 " + report.length() + " 字，直接发我");
                    } catch (Throwable ignored) {}
                })
                .create();
        d.show();
        try {
            android.widget.TextView tv = d.findViewById(android.R.id.message);
            if (tv != null) { tv.setTextIsSelectable(true); tv.setTextSize(11.5f); }
        } catch (Throwable ignored) {}
        refreshAccountState();
    }

    private String permLine(String perm) {
        try {
            if (Build.VERSION.SDK_INT < 23) return "　" + perm.substring(perm.lastIndexOf('.') + 1) + "：安装即授予";
            boolean g = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
            return "　" + perm.substring(perm.lastIndexOf('.') + 1) + "：" + (g ? "已给" : "未给");
        } catch (Throwable t) {
            return "　" + perm + "：读取失败";
        }
    }

    /** 同一行里用的短版：麦克风：已给 */
    private String permLineText(String perm) {
        try {
            if (Build.VERSION.SDK_INT < 23) return "麦克风：安装即授予";
            boolean g = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
            return "麦克风：" + (g ? "已给" : "未给（录音会报 E-R1）");
        } catch (Throwable t) {
            return "麦克风：读取失败";
        }
    }

    private void openSystemPhoneAccounts() {
        SimCallConnectionService.ensureRegistered(this);
        try {
            Intent i = new Intent("android.telecom.action.CHANGE_PHONE_ACCOUNTS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {}
        }
    }

    private void createShortcut() {
        try {
            if (Build.VERSION.SDK_INT < 25) return;
            ShortcutManager sm = (ShortcutManager) getSystemService(SHORTCUT_SERVICE);
            if (sm == null) return;
            Intent i = new Intent(this, SimCallActivity.class);
            i.setAction(Intent.ACTION_VIEW);
            i.putExtra("quick", true);
            ShortcutInfo si = new ShortcutInfo.Builder(this, "ik_simcall_quick")
                    .setShortLabel("模拟来电")
                    .setLongLabel("一键模拟来电")
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_launcher))
                    .setIntent(i)
                    .build();
            List<ShortcutInfo> list = new ArrayList<>();
            list.add(si);
            // 5.5.186：以前是 setDynamicShortcuts（整体替换），点一次模拟来电就把
            // 玩机指令那 4 条顶掉了。改走 ShortcutHub 合并写入，谁都不顶谁。
            ShortcutHub.merge(this, list);
        } catch (Throwable ignored) {}
    }

    @Override public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS) {
            try {
                int avail = tts.setLanguage(Locale.CHINESE);
                if (avail == TextToSpeech.LANG_MISSING_DATA || avail == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsLangMissing = true;
                }
                applyRate();
                ttsReady = true;
            } catch (Throwable ignored) {}
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (callLayer != null && callLayer.getVisibility() == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP && ringing) { acceptCall(); return true; }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && ringing) { hangUp(true); return true; }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // 从全屏通知 / 闹钟点进来（实例还在）时复用当前页面，不新开一个
        if (intent != null && intent.getBooleanExtra("incoming", false)) {
            setIntent(intent);
            final String n = intent.getStringExtra("name");
            final String no = intent.getStringExtra("number");
            final boolean answered = intent.getBooleanExtra("answered", false);
            ui.post(() -> showIncomingUi(n, no));
            if (answered) {
                ui.postDelayed(() -> { if (ringing) acceptCall(); }, 260);
            }
        }
    }

    public void showIncomingUi(String name, String number) {
        SimCallNotifier.dismiss(this);
        if (name == null || name.isEmpty()) name = number != null ? number : "未知号码";
        pendingName = name;
        pendingNumber = number == null ? "" : number;
        callName.setText(name);
        callNumber.setText(groupNumber(pendingNumber));
        avatar.setText(name.substring(0, 1));
        callNumber.setVisibility(View.VISIBLE);
        if (localBadge != null) {
            updateChannelBadge();
        }
        connected = false;
        showIncoming();
    }

    /** 来电页左上那枚角标：先说走的哪一档，再说场景 */
    private void updateChannelBadge() {
        if (localBadge == null) return;
        String ch = SimCallDiag.channel;
        String head = (ch == null || ch.isEmpty()) ? "通道未记录" : ch;
        String tail = secondScene ? " · 第二次来电"
                : (demoMode ? " · 一键演练" : " · " + (ringing ? "来电" : "通话"));
        localBadge.setText(head + " · " + sceneLabel() + tail);
        boolean inSys = SimCallDiag.inSystem();
        localBadge.setTextColor(inSys ? 0xFF34D399 : 0xFFFFD166);
        localBadge.setBackground(Tools.tintPill(this, inSys ? 0xFF34D399 : 0xFFFFD166, 9));
        localBadge.setVisibility(View.VISIBLE);
    }

    /** 来电界面那一行的文案与可用状态 */
    private void refreshUiToggle() {
        if (uiToggle == null) return;
        if (uiSystem) {
            uiToggle.setText("☑ 来电界面：系统来电界面（默认 · 华为/荣耀原样 · 1.8 秒没画面自动切回 IK）");
        } else {
            uiToggle.setText("☐ 来电界面：IK 全屏（每台机器都弹得出来 · 想看系统原生的点一下切过去）");
        }
    }

    /**
     * 体检卡：把「能不能弹出来」拆成可查的几项，每行可点直达系统页。
     * 查不到的（比如厂商的「后台弹出界面」没有读取接口）就写「需手动确认」，
     * 不编一个假的「已开启」。
     */
    private void refreshDevRows() {
        if (devBox == null) return;
        devBox.removeAllViews();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText("这台机能不能弹出来 · " + SimCallDevices.brand());
        t.setTextSize(12.5f);
        t.setTextColor(Tools.textColor(this));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView cp = chip("复制诊断");
        cp.setTextSize(11);
        cp.setPadding(dp(9), dp(5), dp(9), dp(5));
        cp.setOnClickListener(v -> {
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "IK 模拟通话诊断", SimCallDevices.dump(this) + SimCallDiag.dump()));
                toast("诊断已复制");
            } catch (Throwable ignored) {}
        });
        head.addView(cp);
        devBox.addView(head);

        devRow("显示在其他应用上层（悬浮窗）", SimCallDevices.line(this, "overlay"),
                SimCallDevices.overlayOk(this), () -> SimCallDevices.openOverlay(this));
        devRow("通知 / 全屏通知", SimCallDevices.line(this, "noti"),
                SimCallDevices.notiOk(this), () -> SimCallDevices.openNoti(this));
        if (SimCallDevices.hasBgStartGate()) {
            devRow("后台弹出界面（厂商限制）", SimCallDevices.line(this, "bg"),
                    false, () -> SimCallDevices.openAppPerm(this));
            devRow("自启动 / 关联启动", "被系统清后台后定时来电就不响", false,
                    () -> SimCallDevices.openAutoStart(this));
        }
        devRow("精确闹钟", SimCallDevices.line(this, "alarm"),
                SimCallDevices.exactAlarmOk(this), () -> SimCallDevices.openExactAlarm(this));
        devRow("电池优化白名单", SimCallDevices.line(this, "battery"),
                SimCallDevices.batteryOk(this), () -> SimCallDevices.openBattery(this));

        TextView foot = new TextView(this);
        foot.setText("小米/红米这两项默认是关的，华为/荣耀默认放行——所以同一版在华为正常、在小米没画面。");
        foot.setTextSize(10.5f);
        foot.setTextColor(0xFF8AA0B4);
        foot.setPadding(0, dp(6), 0, dp(2));
        devBox.addView(foot);
    }

    /** 一行：状态点 + 名称 + 状态 + 去开 */
    private void devRow(String name, String state, boolean ok, Runnable jump) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView tv = new TextView(this);
        tv.setText((ok ? "● " : "▲ ") + name + "\n" + state);
        tv.setTextSize(11.5f);
        tv.setTextColor(ok ? 0xFF3DDC97 : 0xFFF5A524);
        tv.setLineSpacing(dp(1), 1f);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView go = chip(ok ? "已好" : "去开");
        go.setTextSize(11);
        go.setPadding(dp(10), dp(5), dp(10), dp(5));
        go.setOnClickListener(v -> {
            jump.run();
            ui.postDelayed(this::refreshDevRows, 600);
        });
        row.addView(go);
        devBox.addView(row);
    }

    /** 全屏通道状态行：有权限就是绿的，没有就明显提示去开 */
    private void refreshHeatLine() {
        if (heatLine == null) return;
        if (uiSystem) {
            heatLine.setTextColor(0xFFF5A524);
            heatLine.setText("▲ 当前选的是「先交给系统」：华为/荣耀正常，小米/红米这类拨号器不画第三方来电，1.8 秒后自动切回 IK 全屏 · 点这里看诊断");
            return;
        }
        if (SimCallOverlay.supported(this)) {
            heatLine.setTextColor(0xFF3DDC97);
            heatLine.setText("● 全屏来电通道就绪（悬浮层）· 锁屏/切后台都能盖满屏幕 · 点这里看诊断");
        } else {
            heatLine.setTextColor(0xFFF5A524);
            heatLine.setText("▲ 全屏来电通道没开 · 点这里去打开「显示在其他应用上层」，点开就立刻生效");
        }
    }

    @Override protected void onResume() {
        super.onResume();
        VISIBLE = true;
        refreshHeatLine();
        refreshDevRows();
        // 只有当前没在响铃、也没接通时才清残留；否则会把正在进行的这通（真进系统的那通）误杀
        if (!ringing && !connected) {
            SimCallConnectionService.abortStale(this);
        }
        refreshAccountState();
    }

    @Override protected void onPause() {
        super.onPause();
        VISIBLE = false;
    }

    @Override protected void onDestroy() {
        if (INSTANCE == this) INSTANCE = null;
        VISIBLE = false;
        try { if (SimCallOverlay.isShowing()) SimCallOverlay.dismiss(); } catch (Throwable ignored) {}
        releaseWakeScreen();
        holdProximity(false);
        cancelFullScreenCall();
        cancelOngoing();
        ui.removeCallbacksAndMessages(null);
        stopAvatarPulse();
        stopRing();
        stopNoise();
        vibrate(false);
        if (tts != null) { try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {} }
        if (tone != null) { try { tone.release(); } catch (Throwable ignored) {} }
        super.onDestroy();
    }

    // ===================== 小部件 =====================

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Tools.subTextColor(this));
        tv.setTextSize(12);
        tv.setPadding(0, dp(12), 0, dp(6));
        return tv;
    }

    private EditText input(String value, int type) {
        EditText et = new EditText(this);
        et.setText(value);
        et.setTextColor(Tools.textColor(this));
        et.setTextSize(15);
        et.setSingleLine(true);
        et.setInputType(type);
        et.setBackground(Tools.liquidGlassCard(this, 14));
        et.setPadding(dp(14), dp(11), dp(14), dp(11));
        return et;
    }

    private TextView chip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Tools.textColor(this));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        tv.setBackground(Tools.liquidGlassCard(this, 12));
        return tv;
    }

    /**
     * 手动版开关：文案由调用方自己维护（比如 systemLabel 自带 ☑/☐），
     * 这里不再二次加勾选前缀。之前 systemToggle 走 sw()，点一次会变成
     * 「☑ ☑ 系统通话接管…」并且文案回退到旧值，就是因为两个都在改文案。
     */
    private TextView swManual(String text, boolean initial, View.OnClickListener flip) {
        final TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(Tools.textColor(this));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(Tools.glassCard(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(4);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(flip);
        return tv;
    }

    private TextView sw(String text, boolean initial, View.OnClickListener flip) {
        final TextView tv = new TextView(this);
        tv.setText((initial ? "☑ " : "☐ ") + text);
        tv.setTextSize(13);
        tv.setTextColor(Tools.textColor(this));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(Tools.glassCard(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(4);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            flip.onClick(v);
            boolean now = !tv.getText().toString().startsWith("☑");
            tv.setText((now ? "☑ " : "☐ ") + text);
        });
        return tv;
    }

    /**
     * 圆形接/挂按钮。以前是「✓\n接听」塞进一个 TextView，
     * 系统字体一放大就顶出圆外、两行还容易被行距吃掉。
     * 现在拆成上下两个 TextView，各自固定字号与行高，圆是容器背景。
     */
    private LinearLayout roundBtn(String label, int color, String glyph) {
        LinearLayout ret = new LinearLayout(this);
        ret.setOrientation(LinearLayout.VERTICAL);
        ret.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        ret.setBackground(g);

        TextView ic = new TextView(this);
        ic.setText(glyph);
        ic.setTextColor(Color.WHITE);
        ic.setTextSize(20);
        ic.setIncludeFontPadding(false);
        ic.setGravity(Gravity.CENTER);
        ic.setSingleLine(true);
        ret.addView(ic, new LinearLayout.LayoutParams(-2, -2));

        TextView tx = new TextView(this);
        tx.setText(label);
        tx.setTextColor(Color.WHITE);
        tx.setTextSize(12);
        tx.setIncludeFontPadding(false);
        tx.setGravity(Gravity.CENTER);
        tx.setSingleLine(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.topMargin = dp(2);
        ret.addView(tx, tlp);
        return ret;
    }

    private TextView smallBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(9), dp(12), dp(9));
        tv.setBackground(Tools.glassCard(this, 16));
        // 这一排放在 HorizontalScrollView 里。横滑容器给子项的是"无界宽"，
        // LinearLayout 的 weight 分不到空间，width=0 会被量成 0 像素——
        // 以前通话页底下那一排（下一句/保留/静音/免提/录音/键盘）就是这么"看不见"的。
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(4), 0, dp(4), 0);
        tv.setLayoutParams(lp);
        tv.setSingleLine(true);
        return tv;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 信号格：纯装饰动画 */
    class SignalView extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private long t0 = System.currentTimeMillis();

        SignalView(Context c) { super(c); p.setColor(0xFF7DD3FC); }

        @Override protected void onDraw(Canvas canvas) {
            // 页面 GONE / 挂断之后别再 500ms 一次排队重绘
            if (!isShown() || getVisibility() != View.VISIBLE) return;
            int bars = 4;
            float w = getWidth() / (bars * 2f);
            int active = 1 + (int) ((System.currentTimeMillis() - t0) / 900 % bars);
            for (int i = 0; i < bars; i++) {
                float h = getHeight() * (0.3f + i * 0.2f);
                p.setAlpha(i < active ? 255 : 70);
                canvas.drawRoundRect(new RectF(i * w * 2 + w / 2, getHeight() - h,
                        i * w * 2 + w * 1.5f, getHeight()), w / 3, w / 3, p);
            }
            postInvalidateDelayed(500);
        }
    }
}
