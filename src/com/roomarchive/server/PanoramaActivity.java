package com.roomarchive.server;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.graphics.Bitmap;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 360 全景：跟着箭头转，到刻度自动拍；可随时手动补拍/提前完成。
 * 关键点：Camera 回调在相机线程，所有 UI 更新必须回主线程（旧版这里会直接卡死）。
 */
public class PanoramaActivity extends BaseActivity implements SensorEventListener {

    private static final int STEPS = 8;
    private static final float STEP_DEG = 360f / STEPS;
    private static final float TOLERANCE = 10f;
    private static final long SHOT_COOLDOWN = 900;   // 两次自动拍最短间隔
    private static final int REQ_CAMERA = 2001;

    private Camera camera;
    private SurfaceView preview;
    private TextView guide, angleText, countText, arrow;
    private ProgressBar progress;
    private ImageView thumb;
    private TextView shootBtn, snapBtn, finishBtn;

    private final List<Bitmap> shots = new ArrayList<>();      // 480px 预览（省内存）
    private final List<String> frameFiles = new ArrayList<>(); // 原始帧落盘路径
    private int steps = STEPS;
    private boolean vertical = false, full360 = false;
    private float stepDeg = STEP_DEG;
    private float fovH = 62f, fovV = 48f;
    private float pitchDeg = 0f, basePitch = Float.NaN;
    private TextView modeBtn;
    private volatile boolean stitching;
    private volatile boolean destroyed;
    private SensorManager sm;
    private final float[] rv = new float[3];
    private final float[] rm = new float[9];
    private float baseYaw = Float.NaN;
    private float yaw = 0f;
    private boolean capturing = false;
    private boolean running = false;
    private long lastShotAt = 0;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int pictureRot = 90;
    private boolean pictureMirror = false;
    private Sensor gyro;
    private float gyroSpeed = 0f;
    private long stillSince = 0;
    private float rollDeg = 0f;
    private boolean exposureLocked = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        preview = new SurfaceView(this);
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { openCamera(h); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}
            @Override public void surfaceDestroyed(SurfaceHolder h) { releaseCamera(); }
        });
        root.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 顶部引导卡
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        top.setPadding(dp(16), dp(48), dp(16), dp(12));
        GradientDrawable tg = new GradientDrawable();
        tg.setColor(0x99000000);
        tg.setCornerRadius(dp(22));
        top.setBackground(tg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(dp(12), 0, dp(12), 0);
        root.addView(top, tlp);

        arrow = new TextView(this);
        arrow.setText("➜");
        arrow.setTextSize(50);
        arrow.setTextColor(0xFF5FE3B4);
        arrow.setShadowLayer(8, 0, 0, 0xFF0A4A3C);
        top.addView(arrow);

        guide = new TextView(this);
        guide.setText(I18n.t("横屏拿稳手机，点「开始全景」后跟着箭头慢慢转"));
        guide.setTextColor(Color.WHITE);
        guide.setTextSize(15);
        guide.setTypeface(Typeface.DEFAULT_BOLD);
        guide.setGravity(Gravity.CENTER);
        guide.setShadowLayer(6, 0, 0, Color.BLACK);
        top.addView(guide);

        angleText = new TextView(this);
        angleText.setText(I18n.t("角度 --"));
        angleText.setTextColor(0xFFB9E9D8);
        angleText.setTextSize(12);
        angleText.setGravity(Gravity.CENTER);
        angleText.setPadding(0, dp(2), 0, 0);
        top.addView(angleText);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(STEPS);
        progress.setProgress(0);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        pp.topMargin = dp(8);
        progress.setLayoutParams(pp);
        top.addView(progress);

        countText = new TextView(this);
        countText.setText(I18n.t("已拍 0 / ") + STEPS + I18n.t(" 张"));
        countText.setTextColor(Color.WHITE);
        countText.setTextSize(11);
        countText.setGravity(Gravity.CENTER);
        countText.setPadding(0, dp(4), 0, 0);
        top.addView(countText);

        // 底部操作条
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER);
        bottom.setPadding(dp(12), dp(10), dp(12), dp(26));
        GradientDrawable bgb = new GradientDrawable();
        bgb.setColor(0x99000000);
        bgb.setCornerRadius(dp(22));
        bottom.setBackground(bgb);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMargins(dp(12), 0, dp(12), dp(12));
        root.addView(bottom, blp);

        shootBtn = action(I18n.t("开始全景"), 0xFF2E9E5B);
        shootBtn.setOnClickListener(v -> { if (running) stopSweep(); else startSweep(); });
        bottom.addView(shootBtn);

        snapBtn = action(I18n.t("拍一张"), 0xFF39424E);
        snapBtn.setOnClickListener(v -> capture());
        bottom.addView(snapBtn);

        modeBtn = action(I18n.t("环拍 8 张"), 0xFF2B3642);
        modeBtn.setOnClickListener(v -> cycleMode());
        bottom.addView(modeBtn);

        finishBtn = action(I18n.t("完成"), 0xFF1F5F8B);
        finishBtn.setEnabled(false);
        finishBtn.setOnClickListener(v -> finishAndStitch());
        bottom.addView(finishBtn);

        thumb = new ImageView(this);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(46), dp(46));
        tp.leftMargin = dp(8);
        thumb.setLayoutParams(tp);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setOnLongClickListener(v -> {
            if (shots.isEmpty()) { toast(I18n.t("还没有可删除的帧")); return true; }
            Bitmap last = shots.remove(shots.size() - 1);
            if (last != null && !last.isRecycled()) last.recycle();
            if (!frameFiles.isEmpty()) {
                String fp = frameFiles.remove(frameFiles.size() - 1);
                try { if (fp != null && fp.length() > 0) new File(fp).delete(); } catch (Throwable ignored) {}
            }
            progress.setProgress(shots.size());
            countText.setText(I18n.t("已拍 ") + shots.size() + " / " + STEPS + I18n.t(" 张"));
            finishBtn.setEnabled(shots.size() >= 2);
            finishBtn.setAlpha(shots.size() >= 2 ? 1f : 0.5f);
            if (!shots.isEmpty()) thumb.setImageBitmap(shots.get(shots.size() - 1));
            else thumb.setImageDrawable(null);
            toast(I18n.t("已删除上一张（长按照片可删）"));
            return true;
        });
        bottom.addView(thumb);

        root.addView(new GridOverlay(this), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);

        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sm != null) gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (sm == null || sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) == null) {
            guide.setText(I18n.t("没有方向传感器，用「拍一张」手动拍 8 个角度"));
        }
    }

    private TextView action(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        g.setColor(color);
        t.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(84), dp(40));
        p.leftMargin = dp(6);
        t.setLayoutParams(p);
        return t;
    }

    private void openCamera(SurfaceHolder h) {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            guide.setText(I18n.t("需要相机权限才能拍全景，正在请求…"));
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        try {
            releaseCamera();
            camera = Camera.open();
            camera.setPreviewDisplay(h);
            Camera.CameraInfo ci = new Camera.CameraInfo();
            Camera.getCameraInfo(0, ci);
            int rotDeg = 0;
            switch (getWindowManager().getDefaultDisplay().getRotation()) {
                case android.view.Surface.ROTATION_90: rotDeg = 90; break;
                case android.view.Surface.ROTATION_180: rotDeg = 180; break;
                case android.view.Surface.ROTATION_270: rotDeg = 270; break;
            }
            int displayOri = (ci.orientation - rotDeg + 360) % 360;
            camera.setDisplayOrientation(displayOri);
            pictureRot = displayOri;
            pictureMirror = ci.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            exposureLocked = false;
            Camera.Parameters p = camera.getParameters();
            int[] sz = pickSize(p.getSupportedPictureSizes());
            p.setPictureSize(sz[0], sz[1]);
            try {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                p.setAutoExposureLock(false);
            } catch (Throwable ignored) {}
            camera.setParameters(p);
            try {
                fovH = p.getHorizontalViewAngle();
                fovV = p.getVerticalViewAngle();
            } catch (Throwable ignored) {}
            if (fovH < 10 || fovH > 150) fovH = 62f;
            if (fovV < 10 || fovV > 150) fovV = 48f;
            camera.startPreview();
        } catch (Throwable t) {
            guide.setText(I18n.t("相机打不开：") + t.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_CAMERA) {
            if (r != null && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) {
                if (preview != null) openCamera(preview.getHolder());
            } else {
                guide.setText(I18n.t("未授权相机，无法拍全景；可到系统设置开启后再进本页"));
            }
        }
    }

    private int[] pickSize(List<Camera.Size> list) {
        int[] s = {1280, 720};
        if (list == null || list.isEmpty()) return s;
        for (Camera.Size c : list) if (c.width >= 1280 && c.width <= 1920)
            return new int[]{c.width, c.height};
        Camera.Size best = list.get(0);
        for (Camera.Size c : list) if (c.width > best.width && c.width <= 1920) best = c;
        return new int[]{best.width, best.height};
    }

    private void releaseCamera() {
        try {
            if (camera != null) {
                camera.stopPreview();
                camera.release();
            }
        } catch (Throwable ignored) {}
        camera = null;
    }

    private void clearShots() {
        for (Bitmap b : shots) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        shots.clear();
        for (String fp : frameFiles) {
            try { if (fp != null && fp.length() > 0) new File(fp).delete(); } catch (Throwable ignored) {}
        }
        frameFiles.clear();
        thumb.setImageDrawable(null);
    }

    private void startSweep() {
        if (camera == null) { toast(I18n.t("相机还没准备好")); return; }
        if (stitching) { toast(I18n.t("正在拼接，请稍候")); return; }
        clearShots();
        progress.setMax(steps);
        progress.setProgress(0);
        countText.setText(I18n.t("已拍 0 / ") + steps + I18n.t(" 张"));
        finishBtn.setEnabled(false);
        finishBtn.setAlpha(0.5f);
        thumb.setImageDrawable(null);
        running = true;
        baseYaw = Float.NaN;
        basePitch = Float.NaN;
        shootBtn.setText(I18n.t("停止"));
        guide.setText(I18n.t("跟着箭头慢慢转，到刻度会自动拍"));
    }

    private void cycleMode() {
        if (running) { toast(I18n.t("先停止当前拍摄再切换模式")); return; }
        if (!vertical && !full360) { full360 = true; steps = 12; stepDeg = 360f / steps; modeBtn.setText(I18n.t("全景 12 张")); }
        else if (full360) { full360 = false; vertical = true; steps = 4; stepDeg = 90f; modeBtn.setText(I18n.t("竖幅 4 张")); }
        else { vertical = false; full360 = false; steps = 8; stepDeg = 45f; modeBtn.setText(I18n.t("环拍 8 张")); }
        progress.setMax(steps);
        progress.setProgress(0);
        countText.setText(I18n.t("已拍 0 / ") + steps + I18n.t(" 张"));
        guide.setText(vertical ? I18n.t("竖幅模式：从上往下慢慢平移") : I18n.t("横屏拿稳，跟着箭头转"));
        clearShots();
    }

    private void stopSweep() {
        running = false;
        shootBtn.setText(I18n.t("继续"));
        guide.setText(shots.isEmpty() ? I18n.t("点「拍一张」开始") : I18n.t("已拍 ") + shots.size() + I18n.t(" 张，可继续或完成"));
        finishBtn.setEnabled(shots.size() >= 2);
        finishBtn.setAlpha(shots.size() >= 2 ? 1f : 0.5f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (camera == null && preview != null && preview.getHolder() != null
                && preview.getHolder().getSurface() != null
                && preview.getHolder().getSurface().isValid()) {
            openCamera(preview.getHolder());
        }
        if (sm != null) {
            Sensor s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (s != null) sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
            if (gyro != null) sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (!stitching) clearShots();
        releaseCamera();
        super.onDestroy();
    }

    protected void onPause() {
        super.onPause();
        running = false;
        if (sm != null) sm.unregisterListener(this);
        releaseCamera();
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            float sp = (float) Math.sqrt(e.values[0]*e.values[0] + e.values[1]*e.values[1] + e.values[2]*e.values[2]);
            gyroSpeed = gyroSpeed * 0.6f + sp * 0.4f;
            if (gyroSpeed < 0.32f) {
                if (stillSince == 0) stillSince = SystemClock.elapsedRealtime();
            } else {
                stillSince = 0;
            }
            return;
        }
        if (e.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) return;
        SensorManager.getRotationMatrixFromVector(rm, e.values);
        SensorManager.getOrientation(rm, rv);
        rollDeg = (float) Math.toDegrees(rv[2]);
        float az = (float) Math.toDegrees(rv[0]);
        pitchDeg = (float) Math.toDegrees(rv[1]);
        if (Float.isNaN(baseYaw)) baseYaw = az;
        float d = az - baseYaw;
        while (d > 180) d -= 360;
        while (d < -180) d += 360;
        yaw = d;
        updateGuide();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void updateGuide() {
        int next = shots.size();
        float cur = vertical ? (Float.isNaN(basePitch) ? 0f : pitchDeg - basePitch) : yaw;
        if (!running) {
            angleText.setText(String.format(Locale.US, I18n.t("当前 %.0f° · 已拍 %d 张"), cur, next));
            return;
        }
        float target = next * stepDeg;
        float diff = target - cur;
        if (diff > 180) diff -= 360;
        if (diff < -180) diff += 360;
        boolean right = diff > 0;
        float need = Math.abs(diff);

        arrow.setRotation(right ? 0 : 180);
        float tilt = Math.min(1f, need / 45f);
        arrow.setAlpha(0.45f + 0.55f * tilt);
        guide.setText((vertical ? (right ? I18n.t("向下移 ") : I18n.t("向上移 ")) : (right ? I18n.t("向右转 ") : I18n.t("向左转 ")))
                + String.format(Locale.US, "%.0f°", need)
                + I18n.t(" 到第 ") + Math.min(steps, next + 1) + I18n.t(" 个刻度"));
        angleText.setText(String.format(Locale.US, I18n.t("当前 %.0f° · 目标 %.0f° · 已拍 %d 张"), cur, target, next));

        boolean level = vertical || Math.abs(rollDeg) < 7f;
        boolean still = stillSince > 0 && SystemClock.elapsedRealtime() - stillSince > 160;
        if (!level) guide.setText(I18n.t("手机拿平一点再转（") + String.format(Locale.US, "%.0f°", rollDeg) + "）");
        if (need <= TOLERANCE && level && still && !capturing
                && SystemClock.elapsedRealtime() - lastShotAt > SHOT_COOLDOWN) {
            capture();
        }
    }

    private void capture() {
        if (camera == null) { toast(I18n.t("相机未就绪")); return; }
        if (capturing) return;
        if (shots.size() >= steps) { toast(I18n.t("已经拍满了")); return; }
        capturing = true;
        preview.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        try {
            camera.takePicture(null, null, (data, c) -> {
                final Bitmap bmp;
                int total;
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    int sample = 1;
                    while (o.outWidth / sample > 1440) sample *= 2;
                    o.inJustDecodeBounds = false;
                    o.inSampleSize = sample;
                    bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    total = shots.size() + 1;
                } catch (Throwable t) {
                    capturing = false;
                    ui.post(() -> guide.setText(I18n.t("这张没存上，再转回刻度拍一次")));
                    return;
                }
                capturing = false;
                lastShotAt = SystemClock.elapsedRealtime();
                if (bmp == null) {
                    ui.post(() -> guide.setText(I18n.t("这张没存上，再试一次")));
                    return;
                }
                // 第一张成功后锁 AE/AWB，避免逐张明暗不同拼出条带
                if (!exposureLocked) {
                    exposureLocked = true;
                    try {
                        Camera.Parameters lp = camera.getParameters();
                        lp.setAutoExposureLock(true);
                        lp.setAutoWhiteBalanceLock(true);
                        camera.setParameters(lp);
                    } catch (Throwable ignored) {}
                }
                final Bitmap rot = rotateBy(bmp, pictureRot, pictureMirror);
                // 逐帧落盘：全尺寸写缓存，内存只留 480px 预览，长图不再 OOM
                String fpath = null;
                Bitmap preview = rot;
                try {
                    File dir = new File(getCacheDir(), "pano");
                    dir.mkdirs();
                    File f = new File(dir, "f" + System.currentTimeMillis() + ".jpg");
                    try (FileOutputStream fos = new FileOutputStream(f)) {
                        rot.compress(Bitmap.CompressFormat.JPEG, 92, fos);
                    }
                    fpath = f.getAbsolutePath();
                    int pw = 480;
                    preview = Bitmap.createScaledBitmap(rot, pw,
                            Math.max(1, rot.getHeight() * pw / Math.max(1, rot.getWidth())), true);
                } catch (Throwable ignored) {}
                final String fp = fpath;
                final Bitmap pv = preview;
                final Bitmap full = rot;
                // 相机线程不能碰 UI，一切回主线程
                ui.post(() -> {
                    if (destroyed) {
                        if (pv != null && !pv.isRecycled()) pv.recycle();
                        if (full != null && full != pv && !full.isRecycled()) full.recycle();
                        return;
                    }
                    if (fp != null) {
                        frameFiles.add(fp);
                        if (full != null && full != pv && !full.isRecycled()) full.recycle();
                    } else {
                        frameFiles.add("");
                    }
                    shots.add(pv == null ? full : pv);
                    progress.setProgress(shots.size());
                    countText.setText(I18n.t("已拍 ") + shots.size() + " / " + steps + I18n.t(" 张"));
                    thumb.setImageBitmap(pv == null ? full : pv);
                    finishBtn.setEnabled(shots.size() >= 2);
                    finishBtn.setAlpha(shots.size() >= 2 ? 1f : 0.5f);
                    if (shots.size() >= steps) {
                        running = false;
                        shootBtn.setText(I18n.t("继续"));
                        guide.setText(I18n.t("一圈拍完了，正在拼接…"));
                        finishAndStitch();
                    }
                });
            });
        } catch (Throwable t) {
            capturing = false;
            toast(I18n.t("拍照失败：") + t.getMessage());
            // 相机可能已失效，重开预览
            try { camera.startPreview(); } catch (Throwable ignored) {}
        }
    }

    private Bitmap rotateBy(Bitmap src, int deg, boolean mirror) {
        try {
            Matrix m = new Matrix();
            m.postRotate(deg);
            if (mirror) m.postScale(-1f, 1f);
            Bitmap out = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (out != src) src.recycle();
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    private void finishAndStitch() {
        if (shots.size() < 2) { toast(I18n.t("至少拍 2 张才能拼")); return; }
        running = false;
        shootBtn.setText(I18n.t("继续"));
        finishBtn.setEnabled(false);
        guide.setText(I18n.t("正在拼接…"));
        final List<String> paths = new ArrayList<>(frameFiles);
        final List<Bitmap> previews = new ArrayList<>(shots);
        final boolean vert = vertical;
        stitching = true;
        new Thread(() -> {
            Bitmap out = null;
            String err = null;
            List<Bitmap> loaded = new ArrayList<>();
            try {
                // 从落盘文件按需解码，拼完即回收；文件缺失的帧退回预览图
                for (int i = 0; i < paths.size(); i++) {
                    String fp = paths.get(i);
                    Bitmap b = null;
                    if (fp != null && fp.length() > 0) {
                        try {
                            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                            o.inJustDecodeBounds = true;
                            android.graphics.BitmapFactory.decodeFile(fp, o);
                            int sample = 1;
                            while (o.outWidth / sample > 1440) sample *= 2;
                            o.inJustDecodeBounds = false;
                            o.inSampleSize = sample;
                            b = android.graphics.BitmapFactory.decodeFile(fp, o);
                        } catch (Throwable ignored) {}
                    }
                    if (b == null && i < previews.size()) b = previews.get(i);
                    if (b != null) loaded.add(b);
                }
                out = vert ? stitchVertical(loaded) : stitch(loaded);
            } catch (Throwable t) {
                err = t.getMessage();
            }
            final Bitmap r = out;
            final String e = err;
            ui.post(() -> {
                if (destroyed) {
                    stitching = false;
                    if (r != null && !r.isRecycled()) r.recycle();
                    clearShots();
                    return;
                }
                stitching = false;
                if (r == null) {
                    guide.setText(I18n.t("拼接失败：") + e + I18n.t("，已保留 ") + paths.size() + I18n.t(" 张原帧"));
                    finishBtn.setEnabled(true);
                    new android.app.AlertDialog.Builder(PanoramaActivity.this)
                            .setTitle(I18n.t("拼接失败"))
                            .setMessage(I18n.t("原帧都保留着，可以直接重试；反复失败多是画面重叠太少，重拍时每张多留 30% 重叠。"))
                            .setPositiveButton(I18n.t("重试拼接"), (d, w) -> finishAndStitch())
                            .setNegativeButton(I18n.t("知道了"), null)
                            .show();
                    return;
                }
                String path = save(r);
                guide.setText(I18n.t("拼好了：") + path);
                showResult(r, path);
            });
        }).start();
    }

    /** 统一高度 → 逐张亮度归一 → 18% 重叠渐变融合 → 进度回报 */
    private Bitmap stitch(List<Bitmap> frames) {
        int h = Integer.MAX_VALUE;
        for (Bitmap b : frames) h = Math.min(h, b.getHeight());
        List<Bitmap> scaled = new ArrayList<>();
        List<Bitmap> temp = new ArrayList<>();
        for (Bitmap b : frames) {
            if (b.getHeight() == h) {
                scaled.add(b);
            } else {
                float sc = h / (float) b.getHeight();
                int w = Math.max(1, (int) (b.getWidth() * sc));
                Bitmap sb = Bitmap.createScaledBitmap(b, w, h, true);
                scaled.add(sb);
                temp.add(sb);
            }
        }
        if (scaled.isEmpty()) return null;

        double baseLuma = meanLuma(scaled.get(0));
        float ov = overlapFrac();
        int cropW = (int) (scaled.get(0).getWidth() * 0.58f);
        int overlap = Math.max(1, (int) (cropW * ov));
        int total = cropW + (scaled.size() - 1) * (cropW - overlap);
        Bitmap out = Bitmap.createBitmap(Math.max(1, total), h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawColor(Color.BLACK);

        int x = 0;
        for (int i = 0; i < scaled.size(); i++) {
            Bitmap f = scaled.get(i);
            int sx = Math.max(0, (f.getWidth() - cropW) / 2);
            Rect src = new Rect(sx, 0, sx + cropW, h);
            Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG);
            if (i > 0) {
                // 逐张亮度归一到第一张，削掉明暗条带
                double m = meanLuma(f);
                float k = (float) Math.max(0.8, Math.min(1.25, baseLuma / Math.max(1, m)));
                if (Math.abs(k - 1f) > 0.02f) {
                    float[] cm = {k, 0, 0, 0, 0,  0, k, 0, 0, 0,  0, 0, k, 0, 0,  0, 0, 0, 1, 0};
                    pt.setColorFilter(new ColorMatrixColorFilter(cm));
                }
            }
            if (i == 0) {
                cv.drawBitmap(f, src, new RectF(0, 0, cropW, h), pt);
                x = cropW;
            } else {
                int left = x - overlap;
                int save = cv.saveLayer(left, 0, left + cropW, h, null);
                cv.drawBitmap(f, src, new RectF(left, 0, left + cropW, h), pt);
                Paint mask = new Paint();
                mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                mask.setShader(new LinearGradient(left, 0, left + overlap, 0,
                        0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
                cv.drawRect(left, 0, left + cropW, h, mask);
                cv.restoreToCount(save);
                x = left + cropW;
            }
            final int done = i + 1;
            ui.post(() -> {
                if (!destroyed) countText.setText(I18n.t("拼接中 ") + done + "/" + frames.size());
            });
        }
        for (Bitmap t : temp) {
            if (t != null && !t.isRecycled()) t.recycle();
        }
        return out;
    }

    /** 按镜头 FOV 与单步角度算真实重叠比例，代替固定 18% */
    private float overlapFrac() {
        float fov = vertical ? fovV : fovH;
        float r = 1f - stepDeg / Math.max(10f, fov);
        return Math.max(0.06f, Math.min(0.5f, r));
    }

    /** 竖幅：帧从上到下堆叠，纵向渐变融合 */
    private Bitmap stitchVertical(List<Bitmap> frames) {
        if (frames == null || frames.isEmpty()) return null;
        int w = Integer.MAX_VALUE;
        for (Bitmap b : frames) w = Math.min(w, b.getWidth());
        int cropH = (int) (frames.get(0).getHeight() * 0.72f);
        int overlap = Math.max(1, (int) (cropH * overlapFrac()));
        int total = cropH + (frames.size() - 1) * (cropH - overlap);
        Bitmap out = Bitmap.createBitmap(Math.max(1, w), Math.max(1, total), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawColor(Color.BLACK);
        double base = meanLuma(frames.get(0));
        int y = 0;
        for (int i = 0; i < frames.size(); i++) {
            Bitmap f = frames.get(i);
            int sh = Math.min(cropH, f.getHeight());
            int sx = Math.max(0, (f.getWidth() - w) / 2);
            Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG);
            if (i > 0) {
                double m = meanLuma(f);
                float k = (float) Math.max(0.8, Math.min(1.25, base / Math.max(1, m)));
                if (Math.abs(k - 1f) > 0.02f) {
                    float[] cm = {k, 0, 0, 0, 0, 0, k, 0, 0, 0, 0, 0, k, 0, 0, 0, 0, 0, 1, 0};
                    pt.setColorFilter(new ColorMatrixColorFilter(cm));
                }
            }
            if (i == 0) {
                cv.drawBitmap(f, new Rect(sx, 0, sx + w, sh), new RectF(0, 0, w, sh), pt);
                y = sh;
            } else {
                int top = y - overlap;
                int save = cv.saveLayer(0, top, w, top + sh, null);
                cv.drawBitmap(f, new Rect(sx, 0, sx + w, sh), new RectF(0, top, w, top + sh), pt);
                Paint mask = new Paint();
                mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                mask.setShader(new LinearGradient(0, top, 0, top + overlap,
                        0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
                cv.drawRect(0, top, w, top + sh, mask);
                cv.restoreToCount(save);
                y = top + sh;
            }
            final int done = i + 1;
            ui.post(() -> {
                if (!destroyed) countText.setText(I18n.t("拼接中 ") + done + "/" + frames.size());
            });
        }
        return out;
    }

    /** 深色取景栅格 + 水平仪 */
    static class GridOverlay extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        GridOverlay(Context c) { super(c); setWillNotDraw(false); }
        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, dp(0.6f)));
            p.setColor(0x55FFFFFF);
            canvas.drawLine(w / 3f, 0, w / 3f, h, p);
            canvas.drawLine(w * 2 / 3f, 0, w * 2 / 3f, h, p);
            canvas.drawLine(0, h / 3f, w, h / 3f, p);
            canvas.drawLine(0, h * 2 / 3f, w, h * 2 / 3f, p);
            p.setColor(0x885FE3B4);
            canvas.drawLine(w * 0.42f, h / 2f, w * 0.58f, h / 2f, p);
            canvas.drawCircle(w / 2f, h / 2f, dp(3), p);
        }
        int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    }

    /** 每 9 个像素采样一次，够用来估平均亮度 */
    private double meanLuma(Bitmap b) {
        long sum = 0, n = 0;
        try {
            int step = Math.max(1, b.getWidth() / 90);
            for (int y = 0; y < b.getHeight(); y += step * 3) {
                for (int x = 0; x < b.getWidth(); x += step) {
                    int c = b.getPixel(x, y);
                    sum += (int) (0.299 * ((c >> 16) & 0xff) + 0.587 * ((c >> 8) & 0xff) + 0.114 * (c & 0xff));
                    n++;
                }
            }
        } catch (Throwable ignored) {}
        return n == 0 ? 128 : (double) sum / n;
    }

    private String save(Bitmap b) {
        try {
            String name = "全景_" + System.currentTimeMillis() + ".jpg";
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IK全景");
                android.net.Uri uri = getContentResolver()
                        .insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                        if (os != null) {
                            b.compress(Bitmap.CompressFormat.JPEG, 92, os);
                            os.flush();
                        }
                    }
                    return I18n.t("已存入相册 Pictures/IK全景");
                }
            }
            File dir = new File(FileStore.outDir(this), "全景");
            dir.mkdirs();
            File f = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                b.compress(Bitmap.CompressFormat.JPEG, 92, fos);
            }
            try {
                android.provider.MediaStore.Images.Media.insertImage(
                        getContentResolver(), f.getAbsolutePath(), name, "IK全景");
            } catch (Throwable ignored) {}
            return f.getAbsolutePath();
        } catch (Throwable t) {
            return I18n.t("保存失败：") + t.getMessage();
        }
    }

    private void showResult(Bitmap b, String path) {
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(b);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("全景已保存"))
                .setMessage(path)
                .setView(iv)
                .setPositiveButton(I18n.t("好"), null)
                .setNegativeButton(I18n.t("继续拍"), (d, w) -> {
                    running = false;
                    shootBtn.setText(I18n.t("开始全景"));
                    guide.setText(I18n.t("点「开始全景」重新拍一圈"));
                })
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
