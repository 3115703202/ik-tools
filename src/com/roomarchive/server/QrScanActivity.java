package com.roomarchive.server;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.io.InputStream;
import java.util.Hashtable;

/** 二维码扫码器：相机实时识别，识别结果可复制 / 打开链接 / 分享；支持相册图片兜底。 */
public class QrScanActivity extends BaseActivity implements SurfaceHolder.Callback, Camera.PreviewCallback {

    private Camera camera;
    private SurfaceView preview;
    private boolean scanning = true;
    private Handler handler = new Handler();

    private TextView resultView, tipView;
    private Button btnCopy, btnOpen, btnShare;

    private String lastResult = "";
    private int cameraId = -1;
    private int sensorOrientation = 90;
    private int displayDegrees;
    private long lastDecodeAt;
    private volatile boolean decoding;

    private static final int REQ_CAMERA = 88;
    private static final int REQ_ALBUM = 4102;

    /** 5.5.189：带上这个 extra 启动时，识别到就立刻回传结果并关闭（给 IK 快传扫码连热点用） */
    public static final String EXTRA_PICK = "pick_result";
    public static final String EXTRA_TEXT = "pick_text";
    private boolean pickMode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pickMode = getIntent() != null && getIntent().getBooleanExtra(EXTRA_PICK, false);
        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA);
        }
        buildUi();
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0F1E);

        preview = new SurfaceView(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.TOP));
        SurfaceHolder sh = preview.getHolder();
        sh.addCallback(this);
        sh.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));
        panel.setBackground(Tools.liquidGlassCard(this, 28));
        Tools.setElevation(panel, 16);

        tipView = new TextView(this);
        tipView.setText(I18n.t("将二维码放入取景框内，自动识别"));
        tipView.setTextSize(14);
        tipView.setTextColor(Color.WHITE);
        tipView.setGravity(Gravity.CENTER);
        panel.addView(tipView);

        resultView = new TextView(this);
        resultView.setTextSize(13);
        resultView.setTextColor(Color.rgb(200, 210, 228));
        resultView.setGravity(Gravity.CENTER);
        resultView.setMaxLines(3);
        resultView.setPadding(0, dp(8), 0, dp(4));
        panel.addView(resultView);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnCopy = smallBtn(I18n.t("复制"));
        btnOpen = smallBtn(I18n.t("打开链接"));
        btnShare = smallBtn(I18n.t("分享"));
        Button btnAlbum = smallBtn(I18n.t("相册"));
        btnRow.addView(btnCopy, rowLp());
        btnRow.addView(btnOpen, rowLp());
        btnRow.addView(btnShare, rowLp());
        btnRow.addView(btnAlbum, rowLp());
        panel.addView(btnRow);

        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(150), Gravity.BOTTOM);
        root.addView(panel, pp);

        View line = new View(this);
        line.setBackgroundColor(0xCC4FC3F7);
        root.addView(line, new FrameLayout.LayoutParams(dp(240), dp(2), Gravity.CENTER));

        setContentView(root);

        btnAlbum.setOnClickListener(v -> openAlbum());

        btnCopy.setOnClickListener(v -> {
            if (lastResult.isEmpty()) return;
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("扫码结果", lastResult));
                Toast.makeText(QrScanActivity.this, I18n.t("已复制"), Toast.LENGTH_SHORT).show();
            }
        });

        btnOpen.setOnClickListener(v -> {
            if (lastResult.isEmpty()) return;
            String url = lastResult.trim();
            if (url.startsWith("http://") || url.startsWith("https://")) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Throwable t) {
                    Toast.makeText(QrScanActivity.this, I18n.t("没有可用浏览器打开该链接"), Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(QrScanActivity.this, I18n.t("不是链接，可点“复制”"), Toast.LENGTH_SHORT).show();
            }
        });

        btnShare.setOnClickListener(v -> {
            if (lastResult.isEmpty()) return;
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType("text/plain");
            it.putExtra(Intent.EXTRA_TEXT, lastResult);
            startActivity(Intent.createChooser(it, I18n.t("分享扫码结果")));
        });
    }

    private Button smallBtn(String t) {
        Button b = new Button(this);
        b.setText(t);
        b.setTextSize(12);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setBackground(Tools.pillButton(this, 20, true));
        return b;
    }

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp.setMarginStart(dp(3));
        lp.setMarginEnd(dp(3));
        return lp;
    }

    private void openAlbum() {
        try {
            Intent it = new Intent(Intent.ACTION_GET_CONTENT);
            it.setType("image/*");
            it.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(it, REQ_ALBUM);
        } catch (Throwable t) {
            Toast.makeText(this, I18n.t("打不开相册：") + message(t), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            if (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                tipView.setText(I18n.t("未授权相机，可点“相册”识别已截图的二维码"));
                Toast.makeText(this, I18n.t("需要相机权限才能实时扫码，也可以用相册识别"), Toast.LENGTH_LONG).show();
            } else {
                startCamera();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        }
    }

    private int currentDisplayDegrees() {
        int r = getWindowManager().getDefaultDisplay().getRotation();
        if (r == android.view.Surface.ROTATION_90) return 90;
        if (r == android.view.Surface.ROTATION_180) return 180;
        if (r == android.view.Surface.ROTATION_270) return 270;
        return 0;
    }

    /** 权限通过后才开相机；打开失败会释放，避免回到扫码页时相机被占用。 */
    private void startCamera() {
        if (camera != null) return;
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            cameraId = -1;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                    cameraId = i;
                    break;
                }
            }
            if (cameraId < 0) {
                cameraId = 0;
                Camera.getCameraInfo(cameraId, info);
            }
            sensorOrientation = info.orientation;
            displayDegrees = currentDisplayDegrees();

            camera = Camera.open(cameraId);
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = choosePreviewSize(p);
            if (best != null) p.setPreviewSize(best.width, best.height);
            try {
                java.util.List<String> modes = p.getSupportedFocusModes();
                if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                    p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                } else if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                    p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
                }
            } catch (Throwable ignored) {
            }
            camera.setParameters(p);
            int display = cameraId == 0 ? (sensorOrientation - displayDegrees + 360) % 360
                    : (sensorOrientation + displayDegrees) % 360;
            camera.setDisplayOrientation(display);

            SurfaceHolder sh = preview.getHolder();
            if (sh.getSurface().isValid()) {
                camera.setPreviewDisplay(sh);
                camera.startPreview();
                camera.setPreviewCallback(this);
            }
            scanning = true;
            tipView.setText(I18n.t("对准二维码，保持 20~40 厘米距离"));
        } catch (Throwable e) {
            releaseCamera();
            tipView.setText(I18n.t("相机打开失败：") + message(e) + I18n.t("，可点“相册”识别"));
        }
    }

    private Camera.Size choosePreviewSize(Camera.Parameters p) {
        Camera.Size best = null;
        try {
            for (Camera.Size s : p.getSupportedPreviewSizes()) {
                if (s.width > 1600 || s.height > 1200) continue;
                if (best == null) {
                    best = s;
                } else {
                    long area = (long) s.width * s.height;
                    long bestArea = (long) best.width * best.height;
                    if (area > bestArea) best = s;
                }
            }
        } catch (Throwable ignored) {
        }
        return best;
    }

    private void releaseCamera() {
        if (camera != null) {
            try { camera.setPreviewCallback(null); } catch (Throwable ignored) {}
            try { camera.stopPreview(); } catch (Throwable ignored) {}
            try { camera.release(); } catch (Throwable ignored) {}
            camera = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        scanning = false;
        releaseCamera();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (camera == null) return;
        try {
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            camera.setPreviewCallback(this);
        } catch (Throwable e) {
            tipView.setText(I18n.t("预览启动失败：") + message(e));
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
    }

    private final MultiFormatReader reader = new MultiFormatReader();

    @Override
    public void onPreviewFrame(final byte[] data, Camera cam) {
        if (!scanning || decoding) return;
        long now = System.currentTimeMillis();
        if (now - lastDecodeAt < 180) return;
        lastDecodeAt = now;
        try {
            Camera.Size sz = cam.getParameters().getPreviewSize();
            int rotation = cameraId == 0 ? (sensorOrientation - displayDegrees + 360) % 360
                    : (sensorOrientation + displayDegrees) % 360;
            byte[] upright = rotateLuma(data, sz.width, sz.height, rotation);
            int w = (rotation == 90 || rotation == 270) ? sz.height : sz.width;
            int h = (rotation == 90 || rotation == 270) ? sz.width : sz.height;
            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
                    upright, w, h, 0, 0, w, h, false);
            BinaryBitmap bmp = new BinaryBitmap(new HybridBinarizer(src));
            Result r = reader.decodeWithState(bmp);
            if (r != null && r.getText() != null && !r.getText().isEmpty()) {
                onDecoded(r.getText());
            }
        } catch (Throwable ignored) {
        } finally {
            reader.reset();
        }
    }

    /** 只旋转亮度平面，够 ZXing 解码用；避免整帧 YUV 拷贝。 */
    private byte[] rotateLuma(byte[] data, int w, int h, int rotation) {
        if (rotation == 0) return data;
        int nw = (rotation == 90 || rotation == 270) ? h : w;
        int nh = (rotation == 90 || rotation == 270) ? w : h;
        byte[] out = new byte[nw * nh * 3 / 2];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int v = data[row + x] & 0xFF;
                int nx, ny;
                if (rotation == 90) {
                    nx = h - 1 - y;
                    ny = x;
                } else if (rotation == 180) {
                    nx = w - 1 - x;
                    ny = h - 1 - y;
                } else {
                    nx = y;
                    ny = w - 1 - x;
                }
                out[ny * nw + nx] = (byte) v;
            }
        }
        return out;
    }

    private void onDecoded(String text) {
        if (text == null || text.isEmpty()) return;
        lastResult = text;
        scanning = false;
        if (pickMode) {
            // 只取一个结果就回去，不在这里弹复制/打开面板
            try {
                android.content.Intent back = new android.content.Intent();
                back.putExtra(EXTRA_TEXT, text);
                setResult(RESULT_OK, back);
            } catch (Throwable ignored) {}
            runOnUiThread(() -> {
                try { finish(); } catch (Throwable ignored) {}
            });
            return;
        }
        runOnUiThread(() -> {
            resultView.setText(I18n.t("识别结果：\n") + text);
            tipView.setText(I18n.t("已识别 · 可复制 / 打开 / 分享"));
            handler.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    scanning = true;
                    tipView.setText(I18n.t("继续扫描（自动识别下一张）"));
                }
            }, 2500);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_ALBUM || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        new Thread(() -> {
            String text = null;
            try {
                text = decodeImage(uri);
            } catch (Throwable ignored) {
            }
            final String out = text;
            runOnUiThread(() -> {
                if (out != null && !out.isEmpty()) {
                    lastResult = out;
                    resultView.setText(I18n.t("识别结果：\n") + out);
                    tipView.setText(I18n.t("已从相册识别 · 可复制 / 打开 / 分享"));
                } else {
                    Toast.makeText(this, I18n.t("这张图片里没有识别到二维码，换清晰一点的截图试试"), Toast.LENGTH_LONG).show();
                }
            });
        }, "ik-qr-album").start();
    }

    private String decodeImage(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        int max = Math.max(bounds.outWidth, bounds.outHeight);
        while (max / sample > 1600) sample *= 2;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Math.max(1, sample);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bmp;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            bmp = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bmp == null) return null;
        try {
            for (int angle = 0; angle < 360; angle += 90) {
                Bitmap test = angle == 0 ? bmp : rotateBitmap(bmp, angle);
                try {
                    int w = test.getWidth(), h = test.getHeight();
                    int[] px = new int[w * h];
                    test.getPixels(px, 0, w, 0, 0, w, h);
                    Hashtable<DecodeHintType, Object> hints = new Hashtable<>();
                    hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
                    MultiFormatReader mr = new MultiFormatReader();
                    mr.setHints(hints);
                    BinaryBitmap bb = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, px)));
                    Result r = mr.decodeWithState(bb);
                    if (r != null && r.getText() != null && !r.getText().isEmpty()) return r.getText();
                } catch (Throwable ignored) {
                } finally {
                    if (test != bmp) test.recycle();
                }
            }
        } finally {
            bmp.recycle();
        }
        return null;
    }

    private Bitmap rotateBitmap(Bitmap src, int degrees) {
        Matrix m = new Matrix();
        m.postRotate(degrees);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    private String message(Throwable t) {
        if (t == null) return I18n.t("未知错误");
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
