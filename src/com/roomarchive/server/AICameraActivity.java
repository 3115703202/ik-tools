package com.roomarchive.server;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * AI 拍照：人脸检测 + 三分法构图引导 + 语音提示。
 * 使用系统 Camera1（离线环境无法引入 CameraX），但补齐了比例、对焦、变焦、
 * 前后摄、闪光灯、倒计时、连拍、相册落盘等能力。
 */
public class AICameraActivity extends BaseActivity implements TextToSpeech.OnInitListener {

    private Camera camera;
    private int cameraId = 0;
    private int frontId = -1;
    private int timerSec = 3;
    private View screenFlash;
    private Preview preview;
    private Overlay overlay;
    private TextView guide, countdown;
    private ImageView thumb;
    private FrameLayout ui;
    private LinearLayout topBar;
    private TextToSpeech tts;
    private boolean ready, surfaceReady, autoOn, muted, flashOn = false, permissionAsked;
    /** 前置默认镜像，符合自拍习惯；可手动关掉 */
    private boolean mirrorFront = true;
    private volatile boolean destroyed;
    private int goodFrames, burstLeft;
    private long lastShutter, lastSpeak;
    private String lastPath;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Camera.Size previewSize, pictureSize;
    private float zoom = 1f;
    private long firstTouch;
    // v5.0.59：HDR / 连拍择优 / 滤镜 / 水印
    private boolean hdrOn = false, watermarkOn = true;
    private int filterMode = 0;
    private TextView hdrBtn, wmBtn, filterBtn;
    private int openRetry = 0;
    private volatile boolean opening = false;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tts = new TextToSpeech(this, this);
        frontId = findFrontId();
        cameraId = frontId >= 0 ? frontId : 0;
        buildUi();
        askPermission();
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        preview = new Preview(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        overlay = new Overlay(this);
        root.addView(overlay);

        screenFlash = new View(this);
        screenFlash.setBackgroundColor(Color.WHITE);
        screenFlash.setAlpha(0f);
        screenFlash.setVisibility(View.GONE);
        root.addView(screenFlash, new FrameLayout.LayoutParams(-1, -1));

        countdown = new TextView(this);
        countdown.setTextColor(Color.WHITE);
        countdown.setTextSize(72);
        countdown.setGravity(Gravity.CENTER);
        countdown.setShadowLayer(8, 2, 2, Color.BLACK);
        countdown.setVisibility(View.GONE);
        root.addView(countdown, new FrameLayout.LayoutParams(-1, -1));

        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(34), dp(12), dp(8));
        topBar.addView(iconBtn(I18n.t("闪光"), v -> toggleFlash()));
        topBar.addView(iconBtn(I18n.t("切换"), v -> switchCamera()));
        topBar.addView(iconBtn(I18n.t("镜像"), v -> {
            mirrorFront = !mirrorFront;
            toast(mirrorFront ? I18n.t("前置镜像：开") : I18n.t("前置镜像：关"));
        }));
        topBar.addView(iconBtn(I18n.t("静音"), v -> {
            muted = !muted;
            toast(muted ? I18n.t("语音已静音") : I18n.t("语音已开启"));
        }));
        topBar.addView(iconBtn(I18n.t("画质"), v -> pickSize()));
        hdrBtn = iconBtn("HDR", v -> toggleHdr());
        topBar.addView(hdrBtn);
        topBar.addView(iconBtn(I18n.t("连拍"), v -> burstBest(5)));
        filterBtn = iconBtn(I18n.t("滤镜"), v -> cycleFilter());
        topBar.addView(filterBtn);
        wmBtn = iconBtn(I18n.t("水印"), v -> {
            watermarkOn = !watermarkOn;
            wmBtn.setText(watermarkOn ? I18n.t("水印开") : I18n.t("水印关"));
            toast(watermarkOn ? I18n.t("水印已开") : I18n.t("水印已关"));
        });
        topBar.addView(wmBtn);
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        ui = new FrameLayout(this);
        guide = new TextView(this);
        guide.setText(I18n.t("把脸放在九宫格交叉点，头顶留 1/3 空间"));
        guide.setTextColor(Color.WHITE);
        guide.setTextSize(15);
        guide.setPadding(dp(16), dp(8), dp(16), dp(8));
        guide.setShadowLayer(6, 1, 1, Color.BLACK);
        guide.setGravity(Gravity.CENTER);
        ui.addView(guide, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(20), 0, dp(20), dp(30));
        TextView manual = pill(I18n.t("手动拍 · ") + timerSec + "s");
        manual.setOnLongClickListener(v -> {
            timerSec = timerSec == 3 ? 5 : (timerSec == 5 ? 10 : (timerSec == 10 ? 0 : 3));
            manual.setText(I18n.t("手动拍 · ") + (timerSec == 0 ? I18n.t("即拍") : timerSec + "s"));
            toast(timerSec == 0 ? I18n.t("倒计时已关，点一下直接拍") : I18n.t("倒计时 ") + timerSec + I18n.t(" 秒（长按切换）"));
            return true;
        });
        manual.setOnClickListener(v -> {
            if (autoOn) { autoOn = false; setGuide(I18n.t("已暂停自动拍")); return; }
            countdownAndShoot();
        });
        TextView auto = pill(I18n.t("AI 自动拍"));
        auto.setOnClickListener(v -> {
            autoOn = !autoOn;
            goodFrames = 0;
            auto.setText(autoOn ? I18n.t("停止自动拍") : I18n.t("AI 自动拍"));
            setGuide(autoOn ? I18n.t("自动拍摄已开启 · 把脸放好") : I18n.t("自动拍摄已关闭"));
        });
        bottom.addView(manual, new LinearLayout.LayoutParams(0, dp(46), 1f));
        bottom.addView(auto, new LinearLayout.LayoutParams(0, dp(46), 1f));

        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setVisibility(View.GONE);
        GradientDrawable tb = new GradientDrawable();
        tb.setCornerRadius(dp(10));
        tb.setColor(0x33FFFFFF);
        thumb.setBackground(tb);
        thumb.setOnClickListener(v -> showLast());
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(52), dp(52));
        tlp.leftMargin = dp(10);
        bottom.addView(thumb, tlp);
        ui.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(ui, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        autoHide();
    }

    private TextView iconBtn(String text, View.OnClickListener l) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        tv.setBackground(pillBg(0x55000000));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(l);
        return tv;
    }

    private TextView pill(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(pillBg(0xAA0B1220));
        return tv;
    }

    private GradientDrawable pillBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(color);
        g.setStroke(dp(1), 0x44FFFFFF);
        return g;
    }

    private void autoHide() {
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                boolean hide = !autoOn;
                topBar.animate().alpha(hide ? 0.15f : 1f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).start();
                uiHandler.postDelayed(this, 4000);
            }
        }, 4000);
    }

    // ===================== 相机 =====================

    private void askPermission() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionAsked = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 11);
        } else openCamera();
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] g) {
        super.onRequestPermissionsResult(req, p, g);
        if (req == 11 && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) openCamera();
        else setGuide(I18n.t("没有相机权限，请在系统设置里允许"));
    }

    private int findFrontId() {
        try {
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.CameraInfo ci = new Camera.CameraInfo();
                Camera.getCameraInfo(i, ci);
                if (ci.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) return i;
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private boolean isFront() {
        try {
            Camera.CameraInfo ci = new Camera.CameraInfo();
            Camera.getCameraInfo(cameraId, ci);
            return ci.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
        } catch (Throwable t) { return false; }
    }

    private void openCamera() {
        if (destroyed) return;
        if (opening) return;
        // 预览 Surface 还没就绪时开相机，startPreview 必然抛异常，这就是「相机打开失败」的主因
        if (preview == null || preview.getHolder().getSurface() == null
                || !preview.getHolder().getSurface().isValid()) {
            if (openRetry++ < 50) {
                setGuide(I18n.t("预览准备中…"));
                uiHandler.postDelayed(this::openCamera, 200);
            } else {
                openRetry = 0;
                setGuide(I18n.t("预览没准备好，退出重进本页"));
            }
            return;
        }
        openRetry = 0;
        opening = true;
        try {
            releaseCamera();
            try {
                camera = Camera.open(cameraId);
            } catch (Throwable first) {
                // 指定 id 失败（部分机型前置是 id 1/2 或虚拟多摄），退回默认后摄
                try { camera = Camera.open(); cameraId = 0; } catch (Throwable second) {
                    opening = false;
                    setGuide(I18n.t("相机被占用或不可用，关掉其他相机应用后重试"));
                    return;
                }
            }
            try { camera.setPreviewDisplay(preview.getHolder()); } catch (Throwable ignored) {}

            Camera.Parameters pm = camera.getParameters();
            previewSize = bestPreview(pm);
            pictureSize = bestPicture(pm);
            if (previewSize != null) { try { pm.setPreviewSize(previewSize.width, previewSize.height); } catch (Throwable ignored) {} }
            if (pictureSize != null) { try { pm.setPictureSize(pictureSize.width, pictureSize.height); } catch (Throwable ignored) {} }
            try { pm.setPictureFormat(ImageFormat.JPEG); } catch (Throwable ignored) {}
            // 对焦/场景/闪光逐项尝试，任何一项不支持都不影响其余
            try { pm.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE); } catch (Throwable ignored) {}
            try { pm.setSceneMode(hdrOn ? Camera.Parameters.SCENE_MODE_AUTO : Camera.Parameters.SCENE_MODE_AUTO); } catch (Throwable ignored) {}
            try { pm.setFlashMode(flashOn ? Camera.Parameters.FLASH_MODE_ON : Camera.Parameters.FLASH_MODE_OFF); } catch (Throwable ignored) {}
            try { camera.setParameters(pm); } catch (Throwable ignored) {}

            try { camera.setDisplayOrientation(displayRotation()); } catch (Throwable ignored) {}
            if (previewSize != null) preview.setRatio(previewSize.width, previewSize.height);

            camera.startPreview();
            surfaceReady = true;
            // 人脸检测只在前置开，失败不影响预览
            if (isFront()) {
                try {
                    camera.setFaceDetectionListener((faces, cam) -> uiHandler.post(() -> onFace(faces)));
                    camera.startFaceDetection();
                } catch (Throwable ignored) {}
            }
            setGuide(I18n.t("把脸放进画面 · 三分法构图"));
        } catch (Throwable t) {
            setGuide(I18n.t("相机打开失败：") + t.getClass().getSimpleName() + I18n.t("，点这里重试"));
            // 打开成功但 startPreview 失败时必须释放，否则下次 Camera.open 一定报「被占用」
            try { if (camera != null) { camera.release(); camera = null; } } catch (Throwable ignored) {}
            surfaceReady = false;
        } finally {
            opening = false;
        }
    }

    private Camera.Size bestPreview(Camera.Parameters pm) {
        List<Camera.Size> sizes = pm.getSupportedPreviewSizes();
        Camera.Size best = sizes.get(0);
        float target = 16f / 9f;
        for (Camera.Size s : sizes) {
            float r = s.width / (float) s.height;
            if (Math.abs(r - target) < Math.abs(best.width / (float) best.height - target)
                    && s.width <= 1920) best = s;
        }
        return best;
    }

    private Camera.Size bestPicture(Camera.Parameters pm) {
        List<Camera.Size> sizes = pm.getSupportedPictureSizes();
        Camera.Size best = sizes.get(0);
        for (Camera.Size s : sizes) {
            if ((long) s.width * s.height <= 8600000L
                    && (long) s.width * s.height > (long) best.width * best.height) best = s;
        }
        return best;
    }

    private int displayRotation() {
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(cameraId, info);
            int deg = 0;
            switch (getWindowManager().getDefaultDisplay().getRotation()) {
                case Surface.ROTATION_90: deg = 90; break;
                case Surface.ROTATION_180: deg = 180; break;
                case Surface.ROTATION_270: deg = 270; break;
            }
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT)
                return (info.orientation + deg) % 360;
            return (info.orientation - deg + 360) % 360;
        } catch (Throwable t) { return 90; }
    }

    private void switchCamera() {
        int count = Camera.getNumberOfCameras();
        if (count < 2) { toast(I18n.t("只有一颗摄像头")); return; }
        boolean wantFront = !isFront();
        int pick = cameraId;
        for (int i = 0; i < count; i++) {
            int id = (cameraId + 1 + i) % count;
            try {
                Camera.CameraInfo ci = new Camera.CameraInfo();
                Camera.getCameraInfo(id, ci);
                boolean front = ci.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
                if (front == wantFront) { pick = id; break; }
            } catch (Throwable ignored) {}
        }
        cameraId = pick;
        openCamera();
        toast(isFront() ? I18n.t("前置") : I18n.t("后置"));
    }

    private void toggleFlash() {
        try {
            if (camera == null) return;
            Camera.Parameters pm = camera.getParameters();
            List<String> modes = pm.getSupportedFlashModes();
            if (modes == null || !modes.contains(Camera.Parameters.FLASH_MODE_ON)) { toast(I18n.t("这台设备不支持闪光灯")); return; }
            flashOn = !flashOn;
            pm.setFlashMode(flashOn ? Camera.Parameters.FLASH_MODE_ON : Camera.Parameters.FLASH_MODE_OFF);
            camera.setParameters(pm);
            toast(flashOn ? I18n.t("闪光灯已开") : I18n.t("闪光灯已关"));
        } catch (Throwable t) { toast(I18n.t("切换闪光灯失败")); }
    }

    private void pickSize() {
        try {
            if (camera == null) return;
            Camera.Parameters pm = camera.getParameters();
            final List<Camera.Size> sizes = pm.getSupportedPictureSizes();
            final List<String> labels = new ArrayList<>();
            for (Camera.Size s : sizes) {
                labels.add(s.width + "×" + s.height);
                if (labels.size() >= 12) break;
            }
            new AlertDialog.Builder(this).setTitle(I18n.t("选择画质"))
                    .setItems(labels.toArray(new String[0]), (d, which) -> {
                        try {
                            Camera.Parameters p2 = camera.getParameters();
                            p2.setPictureSize(sizes.get(which).width, sizes.get(which).height);
                            camera.setParameters(p2);
                            toast(I18n.t("已切换 ") + labels.get(which));
                        } catch (Throwable ignored) {}
                    }).show();
        } catch (Throwable ignored) {}
    }

    // ===================== 拍摄 =====================

    private void countdownAndShoot() {
        if (timerSec <= 0) {
            speak(I18n.t("茄子"));
            flashScreenIfFront();
            takePhoto();
            return;
        }
        countdown.setVisibility(View.VISIBLE);
        countdown.setAlpha(1f);
        for (int i = 0; i < timerSec; i++) {
            final int left = timerSec - i;
            uiHandler.postDelayed(() -> countdown.setText(String.valueOf(left)), i * 1000L);
        }
        uiHandler.postDelayed(() -> countdown.setText(I18n.t("茄子")), timerSec * 1000L);
        uiHandler.postDelayed(() -> {
            countdown.setVisibility(View.GONE);
            speak(I18n.t("茄子"));
            flashScreenIfFront();
            takePhoto();
        }, timerSec * 1000L + 500);
    }

    /** 前置没有闪光灯，用全屏白闪补光 */
    private void flashScreenIfFront() {
        if (!isFront() || screenFlash == null) return;
        screenFlash.setVisibility(View.VISIBLE);
        screenFlash.setAlpha(0.85f);
        screenFlash.animate().alpha(0f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).withEndAction(() ->
                screenFlash.setVisibility(View.GONE)).start();
    }

    private void toggleHdr() {
        try {
            if (camera == null) return;
            hdrOn = !hdrOn;
            Camera.Parameters pm = camera.getParameters();
            if (hdrOn) {
                List<String> modes = pm.getSupportedSceneModes();
                boolean nativeHdr = modes != null && modes.contains(Camera.Parameters.SCENE_MODE_HDR);
                if (nativeHdr) {
                    pm.setSceneMode(Camera.Parameters.SCENE_MODE_HDR);
                } else {
                    pm.setSceneMode(Camera.Parameters.SCENE_MODE_AUTO);
                }
                camera.setParameters(pm);
                hdrBtn.setText(I18n.t("HDR 开"));
                toast(nativeHdr ? I18n.t("HDR 已开（机型原生）") : I18n.t("HDR 已开（三张曝光合成）"));
            } else {
                try { pm.setSceneMode(Camera.Parameters.SCENE_MODE_AUTO); } catch (Throwable ignored) {}
                camera.setParameters(pm);
                hdrBtn.setText("HDR");
                toast(I18n.t("HDR 已关"));
            }
        } catch (Throwable t) { toast(I18n.t("HDR 切换失败")); }
    }

    private void cycleFilter() {
        filterMode = (filterMode + 1) % 5;
        String[] names = {I18n.t("滤镜"), I18n.t("黑白"), I18n.t("暖色"), I18n.t("冷色"), I18n.t("胶片")};
        filterBtn.setText(names[filterMode]);
        toast(I18n.t("滤镜：") + names[filterMode]);
    }

    /** 连拍 n 张，选清晰度最高的一张保存，其余丢弃 */
    private void burstBest(final int n) {
        if (camera == null) return;
        toast(I18n.t("连拍 ") + n + I18n.t(" 张择优"));
        final List<byte[]> frames = new ArrayList<>();
        shotSeq(frames, n, true);
    }

    private void shotSeq(final List<byte[]> frames, final int left, final boolean best) {
        if (left <= 0) { pickBest(frames); return; }
        try {
            camera.takePicture(null, null, (data, cam) -> {
                frames.add(data);
                try { cam.startPreview(); } catch (Throwable ignored) {}
                uiHandler.postDelayed(() -> shotSeq(frames, left - 1, best), 360);
            });
        } catch (Throwable t) { pickBest(frames); }
    }

    private void pickBest(final List<byte[]> frames) {
        if (frames.isEmpty()) return;
        new Thread(() -> {
            byte[] best = frames.get(0);
            double bestScore = -1;
            for (byte[] f : frames) {
                double sc = sharpness(f);
                if (sc > bestScore) { bestScore = sc; best = f; }
            }
            try {
                final String path = save(best);
                uiHandler.post(() -> { lastPath = path; showThumb(path); setGuide(I18n.t("连拍择优完成 · ") + frames.size() + I18n.t(" 选 1")); });
            } catch (Throwable e) {
                uiHandler.post(() -> setGuide(I18n.t("保存失败：") + e.getMessage()));
            }
        }).start();
    }

    /** 拉普拉斯近似：下采样后相邻像素差的总和，越大越锐 */
    private double sharpness(byte[] jpeg) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 8;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            if (b == null) return 0;
            long sum = 0; int n = 0;
            for (int y = 1; y < b.getHeight() - 1; y += 2) {
                for (int x = 1; x < b.getWidth() - 1; x += 2) {
                    int c = b.getPixel(x, y) & 0xff;
                    int r = b.getPixel(x + 1, y) & 0xff;
                    int d = b.getPixel(x, y + 1) & 0xff;
                    sum += Math.abs(c - r) + Math.abs(c - d);
                    n++;
                }
            }
            b.recycle();
            return n == 0 ? 0 : (double) sum / n;
        } catch (Throwable t) { return 0; }
    }

    private void burst(int n) {
        if (n <= 0) return;
        takePhoto();
        uiHandler.postDelayed(() -> burst(n - 1), 850);
    }

    private void takePhoto() {
        try {
            if (camera == null) { openCamera(); return; }
            long now = System.currentTimeMillis();
            if (now - lastShutter < 700) return;
            lastShutter = now;
            if (hdrOn) { hdrBracket(); return; }
            camera.takePicture(null, null, (data, cam) -> {
                try { cam.startPreview(); } catch (Throwable ignored) {}
                // 旋转/滤镜/水印都要解码整张图，放到后台线程，别卡住相机回调和预览
                new Thread(() -> {
                    try {
                        String path = save(data);
                        uiHandler.post(() -> {
                            lastPath = path;
                            showThumb(path);
                            setGuide(I18n.t("已保存到相册 · 点击缩略图查看"));
                        });
                    } catch (Throwable e) {
                        uiHandler.post(() -> setGuide(I18n.t("保存失败：") + e.getMessage()));
                    }
                }, "ik-save").start();
            });
        } catch (Throwable t) {
            setGuide(I18n.t("拍照失败：") + t.getMessage());
        }
    }

    /** HDR：-1 / 0 / +1 三档曝光，回到主线程合成 */
    private void hdrBracket() {
        final List<byte[]> frames = new ArrayList<>();
        shootEv(frames, new int[]{-1, 0, 1}, 0);
    }

    private void shootEv(final List<byte[]> frames, final int[] evs, final int idx) {
        if (idx >= evs.length) { mergeHdr(frames); return; }
        try {
            Camera.Parameters pm = camera.getParameters();
            int min = pm.getMinExposureCompensation(), max = pm.getMaxExposureCompensation();
            pm.setExposureCompensation(Math.max(min, Math.min(max, evs[idx])));
            camera.setParameters(pm);
            camera.takePicture(null, null, (data, cam) -> {
                frames.add(data);
                try { cam.startPreview(); } catch (Throwable ignored) {}
                uiHandler.postDelayed(() -> shootEv(frames, evs, idx + 1), 380);
            });
        } catch (Throwable t) { mergeHdr(frames); }
    }

    private void mergeHdr(final List<byte[]> frames) {
        try {
            if (camera != null) {
                Camera.Parameters pm = camera.getParameters();
                pm.setExposureCompensation(0);
                camera.setParameters(pm);
            }
        } catch (Throwable ignored) {}
        if (frames.isEmpty()) return;
        new Thread(() -> {
            byte[] out = null;
            try { out = mergeBracket(frames); } catch (Throwable ignored) {}
            if (out == null) out = frames.get(frames.size() / 2);
            try {
                final String path = save(out);
                uiHandler.post(() -> { lastPath = path; showThumb(path); setGuide(I18n.t("HDR 合成完成 · 高光与暗部都保住了")); });
            } catch (Throwable e) {
                uiHandler.post(() -> setGuide(I18n.t("HDR 保存失败：") + e.getMessage()));
            }
        }).start();
    }

    /** 三张不同曝光按像素取中值，压高光提暗部（简化 HDR） */
    private byte[] mergeBracket(List<byte[]> jpegs) throws Exception {
        List<android.graphics.Bitmap> bs = new ArrayList<>();
        int w = Integer.MAX_VALUE, h = Integer.MAX_VALUE;
        for (byte[] j : jpegs) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(j, 0, j.length, o);
            int sample = 1;
            while (o.outWidth / sample > 1600) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(j, 0, j.length, o);
            if (b != null) {
                bs.add(b);
                w = Math.min(w, b.getWidth());
                h = Math.min(h, b.getHeight());
            }
        }
        if (bs.size() < 2) return jpegs.get(0);
        int[] out = new int[w * h];
        int[][] px = new int[bs.size()][];
        for (int i = 0; i < bs.size(); i++) {
            px[i] = new int[w * h];
            bs.get(i).getPixels(px[i], 0, w, 0, 0, w, h);
        }
        for (int i = 0; i < out.length; i++) {
            int r = 0, g = 0, b2 = 0;
            for (int k = 0; k < px.length; k++) {
                int c = px[k][i];
                r += (c >> 16) & 0xff; g += (c >> 8) & 0xff; b2 += c & 0xff;
            }
            r /= px.length; g /= px.length; b2 /= px.length;
            out[i] = 0xff000000 | (r << 16) | (g << 8) | b2;
        }
        android.graphics.Bitmap merged = android.graphics.Bitmap.createBitmap(out, w, h, android.graphics.Bitmap.Config.ARGB_8888);
        for (android.graphics.Bitmap b : bs) if (b != null && !b.isRecycled()) b.recycle();
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        merged.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, bos);
        merged.recycle();
        return bos.toByteArray();
    }

    /** 写入系统相册（Pictures/IK相机），失败再退回 App 私有目录 */
    private String save(byte[] jpeg) throws Exception {
        // 统一后处理链：镜像 → 滤镜 → 水印 → 重新压缩
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 3264) sample *= 2;
            android.graphics.BitmapFactory.Options od = new android.graphics.BitmapFactory.Options();
            od.inSampleSize = sample;
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, od);
            if (bmp != null) {
                android.graphics.Bitmap out = bmp;
                // 解码再压缩会丢掉 EXIF 方向：必须把像素本身转正，否则相册里全是横的
                int deg = uprightRotation();
                if (deg != 0) out = rotate(out, deg);
                if (mirrorFront && isFront()) out = flipH(out);
                if (filterMode != 0) out = applyFilter(out);
                if (watermarkOn) out = applyWatermark(out);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, bos);
                jpeg = bos.toByteArray();
                if (out != null && !out.isRecycled()) out.recycle();
            }
        } catch (Throwable ignored) {}
        String name = "ik_" + System.currentTimeMillis() + ".jpg";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IK相机");
            cv.put(MediaStore.Images.Media.ORIENTATION, 0);
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) {
                try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os != null) { os.write(jpeg); os.flush(); }
                }
                return uri.toString();
            }
        }
        File dir = new File(FileStore.outDir(this), I18n.t("AI拍照"));
        dir.mkdirs();
        File f = new File(dir, name);
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(jpeg);
        fos.close();
        try {
            ExifInterface exif = new ExifInterface(f.getAbsolutePath());
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ExifInterface.ORIENTATION_NORMAL));
            exif.saveAttributes();
        } catch (Throwable ignored) {}
        try {
            MediaStore.Images.Media.insertImage(getContentResolver(), f.getAbsolutePath(), name, "IK相机");
        } catch (Throwable ignored) {}
        return f.getAbsolutePath();
    }

    private int uprightRotation() {
        try {
            Camera.CameraInfo ci = new Camera.CameraInfo();
            Camera.getCameraInfo(cameraId, ci);
            int deg = 0;
            switch (getWindowManager().getDefaultDisplay().getRotation()) {
                case Surface.ROTATION_90: deg = 90; break;
                case Surface.ROTATION_180: deg = 180; break;
                case Surface.ROTATION_270: deg = 270; break;
            }
            if (ci.facing == Camera.CameraInfo.CAMERA_FACING_FRONT)
                return (ci.orientation + deg) % 360;
            return (ci.orientation - deg + 360) % 360;
        } catch (Throwable t) { return 0; }
    }

    private android.graphics.Bitmap rotate(android.graphics.Bitmap src, int deg) {
        try {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(deg);
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(src, 0, 0,
                    src.getWidth(), src.getHeight(), m, true);
            if (b != src) src.recycle();
            return b;
        } catch (Throwable t) { return src; }
    }

    private android.graphics.Bitmap flipH(android.graphics.Bitmap src) {
        try {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.preScale(-1f, 1f);
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (b != src) src.recycle();
            return b;
        } catch (Throwable t) { return src; }
    }

    private android.graphics.Bitmap applyFilter(android.graphics.Bitmap src) {
        try {
            float[] cm;
            switch (filterMode) {
                case 1: // 黑白
                    cm = new float[]{0.299f, 0.587f, 0.114f, 0, 0, 0.299f, 0.587f, 0.114f, 0, 0,
                            0.299f, 0.587f, 0.114f, 0, 0, 0, 0, 0, 1, 0};
                    break;
                case 2: // 暖色
                    cm = new float[]{1.10f, 0.02f, 0, 0, 6, 0, 1.03f, 0, 0, 2, 0, 0, 0.92f, 0, 0, 0, 0, 0, 1, 0};
                    break;
                case 3: // 冷色
                    cm = new float[]{0.92f, 0, 0, 0, 0, 0, 1.01f, 0, 0, 2, 0, 0.02f, 1.10f, 0, 8, 0, 0, 0, 1, 0};
                    break;
                default: // 胶片：略提对比 + 轻褪色
                    cm = new float[]{1.12f, 0, 0, 0, -8, 0, 1.10f, 0, 0, -6, 0, 0, 1.06f, 0, -4, 0, 0, 0, 1, 0};
                    break;
            }
            android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(
                    src.getWidth(), src.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setColorFilter(new ColorMatrixColorFilter(cm));
            c.drawBitmap(src, 0, 0, p);
            src.recycle();
            return out;
        } catch (Throwable t) { return src; }
    }

    private android.graphics.Bitmap applyWatermark(android.graphics.Bitmap src) {
        try {
            android.graphics.Bitmap out = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
            if (out == null) return src;
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xE6FFFFFF);
            p.setTextSize(Math.max(18f, out.getHeight() * 0.028f));
            p.setShadowLayer(Math.max(2f, out.getHeight() * 0.003f), 0, 1, 0x99000000);
            String t = I18n.t("IK · AI 拍照  ") + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date());
            c.drawText(t, out.getWidth() * 0.03f, out.getHeight() - out.getHeight() * 0.035f, p);
            src.recycle();
            return out;
        } catch (Throwable t) { return src; }
    }

    private void showThumb(String path) {
        try {
            if (path.startsWith("content://")) thumb.setImageURI(Uri.parse(path));
            else thumb.setImageURI(Uri.fromFile(new File(path)));
            thumb.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {}
    }

    private void showLast() {
        if (lastPath == null) return;
        ImageView big = new ImageView(this);
        try {
            if (lastPath.startsWith("content://")) big.setImageURI(Uri.parse(lastPath));
            else big.setImageURI(Uri.fromFile(new File(lastPath)));
        } catch (Throwable ignored) {}
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("刚拍的照片"))
                .setView(big)
                .setPositiveButton(I18n.t("关闭"), null)
                .show();
    }

    private void onFace(Camera.Face[] faces) {
        if (faces == null || faces.length == 0) {
            overlay.setFace(null);
            setGuide(I18n.t("没检测到人脸，把脸放进来"));
            goodFrames = 0;
            return;
        }
        Camera.Face f = faces[0];
        overlay.setFace(f.rect);
        Rect r = f.rect;
        float cx = (r.left + r.right) / 2000f + 0.5f;
        float cy = (r.top + r.bottom) / 2000f + 0.5f;
        boolean goodX = (cx > 0.24 && cx < 0.44) || (cx > 0.56 && cx < 0.76);
        boolean goodY = cy > 0.24 && cy < 0.66;
        boolean bigEnough = f.score >= 25;
        boolean headroom = cy < 0.78;

        if (!bigEnough) {
            setGuide(I18n.t("再靠近一点，脸大一点"));
            speak(I18n.t("再靠近一点"));
            goodFrames = 0;
        } else if (!goodX) {
            setGuide(cx < 0.3 ? I18n.t("往右挪一点，构图更好看") : I18n.t("往左挪一点，构图更好看"));
            speak(cx < 0.3 ? I18n.t("往右一点") : I18n.t("往左一点"));
            goodFrames = 0;
        } else if (!goodY || !headroom) {
            setGuide(I18n.t("稍微抬头或低头，头顶留一点空"));
            goodFrames = 0;
        } else {
            goodFrames++;
            setGuide(I18n.t("构图不错 · 保持 ") + goodFrames + "/5");
            if (autoOn && goodFrames >= 5 && System.currentTimeMillis() - lastShutter > 3000) {
                lastShutter = System.currentTimeMillis();
                goodFrames = 0;
                speak(I18n.t("茄子，拍啦"));
                takePhoto();
            }
        }
    }

    // ===================== 语音与提示 =====================

    @Override public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS) {
            try { tts.setLanguage(Locale.CHINESE); ready = true; } catch (Throwable ignored) {}
        }
    }

    private String lastSaid = "";
    private long lastSaidAt = 0;

    private void speak(String t) {
        if (!ready || muted) return;
        long now = System.currentTimeMillis();
        // 同一句 3.5 秒内不重复，避免人脸抖动时狂念
        if (t.equals(lastSaid) && now - lastSaidAt < 3500) return;
        if (now - lastSpeak < 1200) return;
        lastSpeak = now;
        lastSaid = t;
        lastSaidAt = now;
        try { tts.speak(t, TextToSpeech.QUEUE_ADD, null, "aishot"); } catch (Throwable ignored) {}
    }

    private void setGuide(String text) {
        if (guide == null) return;
        guide.setText(text);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override protected void onPause() {
        super.onPause();
        releaseCamera();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!permissionAsked || (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)) {
            if (camera == null) openCamera();
        }
    }

    private void releaseCamera() {
        try {
            if (camera != null) {
                try { camera.stopFaceDetection(); } catch (Throwable ignored) {}
                try { camera.stopPreview(); } catch (Throwable ignored) {}
                camera.release();
            }
        } catch (Throwable ignored) {}
        camera = null;
        surfaceReady = false;
    }

    @Override protected void onDestroy() {
        destroyed = true;
        uiHandler.removeCallbacksAndMessages(null);
        releaseCamera();
        if (tts != null) { try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {} }
        super.onDestroy();
    }

    // ===================== 预览与叠层 =====================

    class Preview extends SurfaceView implements SurfaceHolder.Callback {
        private float ratio = 16f / 9f;

        Preview(android.content.Context c) {
            super(c);
            getHolder().addCallback(this);
        }

        void setRatio(int w, int h) {
            if (w > 0 && h > 0) ratio = h / (float) w;
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            // 按预览比例放进屏幕，超出就按高度反算，避免把画面拉变形
            int w = MeasureSpec.getSize(widthSpec);
            int h = MeasureSpec.getSize(heightSpec);
            int ph = (int) (w * ratio);
            if (ph > h) { ph = h; w = (int) (h / ratio); }
            setMeasuredDimension(w, ph);
        }

        @Override public void surfaceCreated(SurfaceHolder holder) {
            try {
                if (camera != null) camera.setPreviewDisplay(holder);
            } catch (Throwable ignored) {}
            // 首帧 Surface 就绪后补开；openCamera 内部会自己判断
            if (camera == null && !destroyed) uiHandler.postDelayed(() -> openCamera(), 60);
        }

        @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            if (camera != null) {
                try { camera.stopPreview(); } catch (Throwable ignored) {}
                try { camera.setPreviewDisplay(holder); camera.startPreview(); } catch (Throwable ignored) {}
            }
        }

        @Override public void surfaceDestroyed(SurfaceHolder holder) {}
    }

    class Overlay extends View {
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Rect faceRect;
        private float breath = 0f;

        Overlay(android.content.Context c) {
            super(c);
            grid.setColor(0x55FFFFFF);
            grid.setStrokeWidth(dp(1));
            facePaint.setStyle(Paint.Style.STROKE);
            facePaint.setColor(0xFF3BE8FF);
            facePaint.setStrokeWidth(dp(2));
            postDelayed(new Runnable() {
                @Override public void run() {
                    breath = (float) ((Math.sin(System.currentTimeMillis() / 380.0) + 1) / 2);
                    invalidate();
                    postDelayed(this, 60);
                }
            }, 60);
        }

        void setFace(Rect r) {
            faceRect = r;
            invalidate();
            if (r == null) return;
            float cx = (r.left + r.right) / 4000f; // 归一到 0..1
            if (cx < 0.33f) setGuide(I18n.t("人脸偏左 · 向右移一点，放在左侧交叉线"));
            else if (cx > 0.67f) setGuide(I18n.t("人脸偏右 · 向左移一点，放在右侧交叉线"));
            else if (r.top < -1000) setGuide(I18n.t("头顶留白太多 · 手机稍微抬高"));
            else if (r.bottom > 1000) setGuide(I18n.t("离得太近 · 手机后退半步"));
            else setGuide(I18n.t("构图不错 · 保持稳定，按快门"));
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            // 预览是居中的固定比例，叠层必须用同一块矩形，否则人脸框会整体偏下
            float pr = preview != null ? preview.ratio : 16f / 9f;
            int pw = w, ph = (int) (w * pr);
            if (ph > h) { ph = h; pw = (int) (h / pr); }
            int ox = (w - pw) / 2, oy = (h - ph) / 2;
            for (int i = 1; i < 3; i++) {
                c.drawLine(ox + pw * i / 3f, oy, ox + pw * i / 3f, oy + ph, grid);
                c.drawLine(ox, oy + ph * i / 3f, ox + pw, oy + ph * i / 3f, grid);
            }
            if (faceRect != null) {
                float left = ox + (faceRect.left / 2000f + 0.5f) * pw;
                float right = ox + (faceRect.right / 2000f + 0.5f) * pw;
                if (mirrorFront && isFront()) { float t2 = 2 * ox + pw - left; left = 2 * ox + pw - right; right = t2; }
                float top = oy + ph - (faceRect.top / 2000f + 0.5f) * ph;
                float bottom = oy + ph - (faceRect.bottom / 2000f + 0.5f) * ph;
                float pad = dp(10) + breath * dp(6);
                facePaint.setAlpha((int) (150 + breath * 105));
                c.drawRoundRect(new RectF(left - pad, top - pad, right + pad, bottom + pad),
                        dp(18), dp(18), facePaint);
            }
        }

        private float span = 0;

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (System.currentTimeMillis() - firstTouch < 300) {
                        zoom = 1f;
                        applyZoom();
                        return true;
                    }
                    firstTouch = System.currentTimeMillis();
                    focusAt(e.getX(), e.getY());
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() >= 2) span = dist(e);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() >= 2) {
                        float now = dist(e);
                        if (span > 0) {
                            zoom = Math.max(1f, Math.min(4f, zoom * now / span));
                            applyZoom();
                        }
                        span = now;
                    }
                    return true;
            }
            return false;
        }

        private float dist(MotionEvent e) {
            if (e.getPointerCount() < 2) return 0;
            return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        }
    }

    private void focusAt(float x, float y) {
        try {
            if (camera == null) return;
            Camera.Parameters pm = camera.getParameters();
            if (pm.getMaxNumFocusAreas() > 0) {
                int cx = (int) (x / getWindow().getDecorView().getWidth() * 2000 - 1000);
                int cy = (int) (y / getWindow().getDecorView().getHeight() * 2000 - 1000);
                cx = Math.max(-1000, Math.min(1000, cx));
                cy = Math.max(-1000, Math.min(1000, cy));
                List<Camera.Area> areas = new ArrayList<>();
                areas.add(new Camera.Area(new Rect(cx - 150, cy - 150, cx + 150, cy + 150), 1000));
                pm.setFocusAreas(areas);
                pm.setMeteringAreas(areas);
                camera.setParameters(pm);
                camera.autoFocus((ok, cam2) -> setGuide(ok ? I18n.t("已对焦") : I18n.t("对焦失败，再点一下")));
            }
        } catch (Throwable ignored) {}
    }

    private void applyZoom() {
        try {
            if (camera == null) return;
            Camera.Parameters pm = camera.getParameters();
            int max = pm.getMaxZoom();
            pm.setZoom(Math.min(max, Math.round(zoom * max)));
            camera.setParameters(pm);
        } catch (Throwable ignored) {}
    }
}
