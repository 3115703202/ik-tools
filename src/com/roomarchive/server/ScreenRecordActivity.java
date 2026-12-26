package com.roomarchive.server;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 录屏：MediaProjection + MediaRecorder */
public class ScreenRecordActivity extends BaseActivity {

    private static final int REQ_CODE = 1001;
    private MediaProjectionManager mpm;
    private TextView status;
    private Button toggleBtn;
    private boolean recording = false;
    private int quality = 1; // 0 流畅 1 均衡 2 高清

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        P0.attach(this, I18n.t("录屏"));
        mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);

        try {
            quality = Integer.parseInt(P0.stateGet(this, I18n.t("录屏"), "quality", "1"));
            if (quality < 0 || quality > 2) quality = 1;
        } catch (Throwable ignored) { quality = 1; }
        if ("1".equals(P0.stateGet(this, "录屏", "recording", "0"))) {
            android.widget.Toast.makeText(this,
                    I18n.t("上次录屏可能因进程退出中断；文件若已生成，可在「我的文件」里找到"),
                    android.widget.Toast.LENGTH_LONG).show();
            P0.statePut(this, I18n.t("录屏"), "recording", "0");
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(30), dp(20), dp(20));
        root.setBackground(Tools.bgWithGlow(this));
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("屏幕录制");
        title.setTextSize(22);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        root.addView(title);

        status = new TextView(this);
        status.setText("点击下方按钮开始录屏\n录屏文件保存在「我的文件」");
        status.setTextSize(14);
        status.setTextColor(Tools.subTextColor(this));
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(30), 0, dp(30));
        root.addView(status);

        android.widget.Spinner qs = new android.widget.Spinner(this);
        String[] qNames = {I18n.t("流畅 540p · 3Mbps"), I18n.t("均衡 720p · 5Mbps"), I18n.t("高清 1080p · 8Mbps")};
        android.widget.ArrayAdapter<String> qa = new android.widget.ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, qNames);
        qa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        qs.setAdapter(qa);
        qs.setSelection(quality);
        qs.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                quality = pos;
                P0.statePut(ScreenRecordActivity.this, I18n.t("录屏"), "quality", String.valueOf(pos));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        qlp.bottomMargin = dp(12);
        root.addView(qs, qlp);

        toggleBtn = new Button(this);
        toggleBtn.setText("开始录屏");
        toggleBtn.setAllCaps(false);
        toggleBtn.setTextSize(16);
        toggleBtn.setTextColor(Color.WHITE);
        toggleBtn.setBackground(Tools.pillButton(this, 50, true));
        toggleBtn.setOnClickListener(v -> {
            if (!recording) {
                if (mpm == null) {
                    P0.action(I18n.t("录屏"), I18n.t("开始"), I18n.t("系统不支持 MediaProjection"));
                    android.widget.Toast.makeText(this, I18n.t("这台设备没有系统录屏服务"), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                P0.action(I18n.t("录屏"), I18n.t("请求授权"), "quality=" + quality);
                startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CODE);
            } else {
                P0.action(I18n.t("录屏"), I18n.t("停止"), I18n.t("用户点击"));
                stopService(new Intent(this, RecorderService.class));
                recording = false;
                P0.statePut(this, I18n.t("录屏"), "recording", "0");
                toggleBtn.setText("开始录屏");
                status.setText("已停止，文件在「我的文件」");
            }
        });
        root.addView(toggleBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));

        setContentView(root);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CODE && res == RESULT_OK && data != null) {
            Intent svc = new Intent(this, RecorderService.class);
            svc.putExtra("result_code", res);
            svc.putExtra("result_data", data);
            svc.putExtra("quality", quality);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
            recording = true;
            P0.statePut(this, I18n.t("录屏"), "recording", "1");
            P0.action(I18n.t("录屏"), I18n.t("授权"), "通过");
            toggleBtn.setText("停止录屏");
            status.setText("● 正在录制… 点击停止结束");
        } else {
            P0.action(I18n.t("录屏"), I18n.t("授权"), I18n.t("拒绝或未返回数据"));
            new android.app.AlertDialog.Builder(this)
                    .setTitle(I18n.t("需要录屏授权"))
                    .setMessage(I18n.t("系统需要你确认一次屏幕捕获，才能开始录制。没有授权时不会后台偷录。"))
                    .setNegativeButton(I18n.t("取消"), null)
                    .setPositiveButton(I18n.t("重新授权"), (d, w) -> {
                        if (mpm != null) startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CODE);
                    })
                    .show();
        }
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }

    public static class RecorderService extends Service {
        private MediaProjection mp;
        private MediaRecorder recorder;
        private VirtualDisplay vd;
        private int resultCode;
        private Intent resultData;
        private File currentFile;

        @Override public void onCreate() {
            createChannel();
        }

        private int quality = 1;

        @Override public int onStartCommand(Intent i, int flags, int id) {
            if (i != null) quality = i.getIntExtra("quality", 1);
            // 系统重启服务时 intent 可能为 null；此时没有 MediaProjection 授权令牌，继续跑只会崩
            if (i == null) {
                P0.action(I18n.t("录屏"), I18n.t("服务重启"), I18n.t("缺少授权令牌，已安全停止"));
                stopSelf();
                return START_NOT_STICKY;
            }
            resultCode = i.getIntExtra("result_code", 0);
            resultData = i.getParcelableExtra("result_data");
            if (resultData == null) {
                P0.action(I18n.t("录屏"), I18n.t("服务启动"), I18n.t("缺少 MediaProjection 数据"));
                stopSelf();
                return START_NOT_STICKY;
            }
            startForeground(1, buildNotification());
            new Thread(this::startRecording, "screen-recorder").start();
            return START_NOT_STICKY;
        }

        private Notification buildNotification() {
            if (Build.VERSION.SDK_INT >= 26) {
                return new Notification.Builder(this, "rec")
                        .setContentTitle(I18n.t("正在录屏"))
                        .setSmallIcon(android.R.drawable.presence_video_online)
                        .build();
            }
            return new Notification.Builder(this)
                    .setContentTitle(I18n.t("正在录屏"))
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .build();
        }

        private void startRecording() {
            File out = null;
            try {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                mp = mpm.getMediaProjection(resultCode, resultData);
                if (mp == null) { stopSelf(); return; }

                DisplayMetrics dm = getResources().getDisplayMetrics();
                int w = dm.widthPixels, h = dm.heightPixels, dpi = dm.densityDpi;
                float scale = quality == 0 ? 0.5f : (quality == 1 ? 0.75f : 1f);
                w = ((int) (w * scale)) & ~1;
                h = ((int) (h * scale)) & ~1;
                int bitrate = quality == 0 ? 3 : (quality == 1 ? 5 : 8);
                int fps = quality == 2 ? 60 : 30;

                File outDir = FileStore.outDir(this);
                String name = "录屏_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()) + ".mp4";
                out = new File(outDir, name);
                currentFile = out;

                recorder = new MediaRecorder();
                recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                recorder.setOutputFile(out.getAbsolutePath());
                recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
                recorder.setVideoSize(w, h);
                recorder.setVideoFrameRate(fps);
                recorder.setVideoEncodingBitRate(bitrate * 1024 * 1024);
                recorder.prepare();

                vd = mp.createVirtualDisplay("screen", w, h, dpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        recorder.getSurface(), null, null);
                recorder.start();
                P0.action(I18n.t("录屏"), I18n.t("开始录制"), out.getAbsolutePath());
            } catch (Exception e) {
                P0.fail(I18n.t("录屏"), I18n.t("开始录制失败"), e);
                if (out != null && out.isFile()) out.delete();
                stopSelf();
            }
        }

        private void stopRecording() {
            File done = currentFile;
            if (recorder != null) {
                try { recorder.stop(); } catch (Exception ignored) {}
                try { recorder.release(); } catch (Exception ignored) {}
            }
            try { if (vd != null) vd.release(); } catch (Exception ignored) {}
            try { if (mp != null) mp.stop(); } catch (Exception ignored) {}
            recorder = null; vd = null; mp = null;
            if (done != null && done.isFile()) {
                P0.action(I18n.t("录屏"), I18n.t("停止录制"), done.getName() + " · " + done.length() + I18n.t(" 字节"));
            }
            currentFile = null;
            stopSelf();
        }

        @Override public void onDestroy() { stopRecording(); super.onDestroy(); }
        @Override public IBinder onBind(Intent i) { return null; }

        private void createChannel() {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("rec", I18n.t("录屏"), NotificationManager.IMPORTANCE_LOW);
                ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
            }
        }
    }
}
