package com.roomarchive.server;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;
import java.io.FileInputStream;
import java.util.Arrays;
import java.util.Random;

/**
 * IK 真实 3D 动态壁纸：
 * 场景内的星野、网格线与线框物体都有独立三维坐标；手机姿态矩阵直接驱动相机视角。
 * 不再使用两张位图反向平移来伪造视差。
 */
public class IKWallpaperService extends WallpaperService {

    /** 自定义 3D 壁纸图片放在应用私有目录，壁纸服务重启后仍可读取。 */
    public static File customImageFile(Context context) {
        File dir = new File(context.getFilesDir(), "wallpaper");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "custom3d.jpg");
    }

    @Override
    public Engine onCreateEngine() {
        return new IKEngine();
    }

    private class IKEngine extends Engine implements SensorEventListener {

        private static final int STAR_COUNT = 240;
        private static final int CUBE_COUNT = 12;

        private SensorManager sm;
        private Sensor sensor;
        private boolean visible = false;
        private int vw = 1;
        private int vh = 1;

        private final float[] rotation = new float[9];
        private final float[] smoothRotation = new float[9];
        private boolean smoothReady = false;
        private int smoothTick = 0;
        private final Random random = new Random(20261213L);

        private Shader cachedBgShader;
        private int cachedBgW = 0;
        private int cachedBgH = 0;

        private float[][] stars;
        private float[][][] cubes;

        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final float[] p1 = new float[3];
        private final float[] p2 = new float[3];

        private final int[] palette = new int[] {
                0xFF56CCF2, 0xFF7B61FF, 0xFF2F80ED, 0xFF6FCF97, 0xFFBB6BD9
        };

        private File customFile;
        private Bitmap customBitmap;
        private long customLastModified;
        private float[] customVerts;
        private float[][] customRelief;
        private final RectF backdropRect = new RectF();
        private static final int CUSTOM_COLS = 14;
        private static final int CUSTOM_ROWS = 22;

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            identityRotation();
            generateScene();
            customFile = customImageFile(getApplicationContext());
            reloadCustomBitmap();

            sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            if (sm != null) {
                sensor = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
                if (sensor == null) sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            }

            starPaint.setStyle(Paint.Style.FILL);
            starPaint.setColor(Color.WHITE);
            gridPaint.setStyle(Paint.Style.STROKE);
            boxPaint.setStyle(Paint.Style.STROKE);
            boxPaint.setStrokeWidth(Math.max(1f, vw / 360f));
        }

        private void identityRotation() {
            Arrays.fill(rotation, 0f);
            rotation[0] = 1f;
            rotation[4] = 1f;
            rotation[8] = 1f;
            System.arraycopy(rotation, 0, smoothRotation, 0, 9);
            smoothReady = true;
        }

        private void smoothSensorRotation(float[] target) {
            if (!smoothReady || ++smoothTick >= 30) {
                System.arraycopy(target, 0, smoothRotation, 0, 9);
                smoothReady = true;
                smoothTick = 0;
                return;
            }
            float k = 0.25f;
            for (int i = 0; i < 9; i++) {
                smoothRotation[i] += k * (target[i] - smoothRotation[i]);
            }
        }

        private void generateScene() {
            stars = new float[STAR_COUNT][5];
            for (int i = 0; i < STAR_COUNT; i++) {
                float z = random.nextFloat() * 2f - 1f;
                float phi = random.nextFloat() * (float) Math.PI * 2f;
                float r = 10f + random.nextFloat() * 13f;
                float ring = (float) Math.sqrt(Math.max(0f, 1f - z * z));
                stars[i][0] = r * ring * (float) Math.cos(phi);
                stars[i][1] = r * z;
                stars[i][2] = r * ring * (float) Math.sin(phi);
                stars[i][3] = 0.8f + random.nextFloat() * 1.8f;
                stars[i][4] = 0.35f + random.nextFloat() * 0.65f;
            }

            cubes = new float[CUBE_COUNT][3][3];
            for (int i = 0; i < CUBE_COUNT; i++) {
                cubes[i][0][0] = (random.nextFloat() - 0.5f) * 10f;
                cubes[i][0][1] = (random.nextFloat() - 0.5f) * 5.5f;
                cubes[i][0][2] = -3f - random.nextFloat() * 5.5f;
                cubes[i][1][0] = 0.35f + random.nextFloat() * 0.55f;
                cubes[i][1][1] = i % palette.length;
                cubes[i][2][0] = 0f;
            }
        }

        private void reloadCustomBitmap() {
            if (customFile == null) return;
            try {
                if (!customFile.exists()) {
                    recycleCustomBitmap();
                    return;
                }
                long modified = customFile.lastModified();
                if (customBitmap != null && customLastModified == modified && !customBitmap.isRecycled()) {
                    return;
                }
                recycleCustomBitmap();

                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                FileInputStream probe = new FileInputStream(customFile);
                BitmapFactory.decodeStream(probe, null, bounds);
                probe.close();

                int sample = 1;
                while (bounds.outWidth / sample > 720 || bounds.outHeight / sample > 720) sample *= 2;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                FileInputStream in = new FileInputStream(customFile);
                Bitmap decoded = BitmapFactory.decodeStream(in, null, opts);
                in.close();
                if (decoded == null) return;

                int maxSide = 720;
                if (decoded.getWidth() > maxSide || decoded.getHeight() > maxSide) {
                    float scale = maxSide / (float) Math.max(decoded.getWidth(), decoded.getHeight());
                    int nw = Math.max(1, Math.round(decoded.getWidth() * scale));
                    int nh = Math.max(1, Math.round(decoded.getHeight() * scale));
                    Bitmap scaled = Bitmap.createScaledBitmap(decoded, nw, nh, true);
                    if (scaled != decoded) decoded.recycle();
                    decoded = scaled;
                }
                customBitmap = decoded;
                customLastModified = modified;
                customVerts = null;
                computeCustomRelief();
            } catch (Exception ignored) {
                recycleCustomBitmap();
            }
        }

        private void recycleCustomBitmap() {
            if (customBitmap != null && !customBitmap.isRecycled()) customBitmap.recycle();
            customBitmap = null;
            customLastModified = 0L;
            customVerts = null;
            customRelief = null;
        }

        private void computeCustomRelief() {
            customRelief = new float[CUSTOM_ROWS + 1][CUSTOM_COLS + 1];
            if (customBitmap == null) return;
            for (int r = 0; r <= CUSTOM_ROWS; r++) {
                float v = r / (float) CUSTOM_ROWS;
                for (int c = 0; c <= CUSTOM_COLS; c++) {
                    float u = c / (float) CUSTOM_COLS;
                    customRelief[r][c] = textureBrightness(u, v);
                }
            }
        }

        private float textureBrightness(float u, float v) {
            if (customBitmap == null) return 0f;
            int x = Math.max(0, Math.min(customBitmap.getWidth() - 1, (int) (u * (customBitmap.getWidth() - 1))));
            int y = Math.max(0, Math.min(customBitmap.getHeight() - 1, (int) (v * (customBitmap.getHeight() - 1))));
            int px = customBitmap.getPixel(x, y);
            if (Color.alpha(px) < 24) return 0.15f;
            int lum = (30 * Color.red(px) + 59 * Color.green(px) + 11 * Color.blue(px)) / 100;
            return lum / 255f;
        }

        private void drawCustomWallpaper(Canvas canvas) {
            if (customBitmap == null) return;
            int cols = CUSTOM_COLS;
            int rows = CUSTOM_ROWS;
            int vertCount = (cols + 1) * (rows + 1);
            if (customVerts == null || customVerts.length != vertCount * 2) {
                customVerts = new float[vertCount * 2];
            }

            float imageAspect = (float) customBitmap.getWidth() / Math.max(1, customBitmap.getHeight());
            float viewAspect = (float) vw / Math.max(1, vh);
            float viewHalfHeight = 3.0f;
            float viewHalfWidth = viewHalfHeight * viewAspect;
            float worldW;
            float worldH;
            if (imageAspect >= viewAspect) {
                worldW = viewHalfWidth * 2f;
                worldH = worldW / Math.max(0.1f, imageAspect);
            } else {
                worldH = viewHalfHeight * 2f;
                worldW = worldH * Math.max(0.1f, imageAspect);
            }

            float imageRectW;
            float imageRectH;
            if (imageAspect >= viewAspect) {
                imageRectW = vw;
                imageRectH = vw / Math.max(0.1f, imageAspect);
            } else {
                imageRectH = vh;
                imageRectW = vh * Math.max(0.1f, imageAspect);
            }
            float left = (vw - imageRectW) / 2f;
            float top = (vh - imageRectH) / 2f;
            backdropRect.set(left, top, left + imageRectW, top + imageRectH);
            canvas.drawBitmap(customBitmap, null, backdropRect, null);

            for (int r = 0; r <= rows; r++) {
                float v = r / (float) rows;
                float wy = (v - 0.5f) * worldH;
                for (int c = 0; c <= cols; c++) {
                    float u = c / (float) cols;
                    float wx = (u - 0.5f) * worldW;
                    float relief = customRelief != null ? customRelief[r][c] : textureBrightness(u, v);
                    float z = -6.4f - relief * 0.9f;
                    float[] p = project(wx, wy, z, p1);
                    int idx = (r * (cols + 1) + c) * 2;
                    if (p == null) {
                        customVerts[idx] = vw * 0.5f;
                        customVerts[idx + 1] = vh * 0.5f;
                    } else {
                        customVerts[idx] = p[0];
                        customVerts[idx + 1] = p[1];
                    }
                }
            }

            canvas.drawBitmapMesh(customBitmap, cols, rows, customVerts, 0, null, 0, null);
            drawStars(canvas);
        }

        @Override
        public void onDestroy() {
            unregister();
            recycleCustomBitmap();
            super.onDestroy();
        }

        @Override
        public void onVisibilityChanged(boolean isVisible) {
            visible = isVisible;
            if (isVisible) {
                reloadCustomBitmap();
                register();
                draw();
            } else {
                unregister();
            }
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            vw = Math.max(1, width);
            vh = Math.max(1, height);
            boxPaint.setStrokeWidth(Math.max(1f, vw / 360f));
            reloadCustomBitmap();
            draw();
        }

        @Override
        public void onOffsetsChanged(float x, float y, float xStep, float yStep, int xPixels, int yPixels) {
            // 真实 3D 只跟随手机姿态；桌面左右滑动不主动平移场景，避免又回到假视差。
            draw();
        }

        private void register() {
            if (sm == null || sensor == null) return;
            try {
                sm.unregisterListener(this);
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
            } catch (Exception ignored) {
            }
        }

        private void unregister() {
            if (sm == null) return;
            try {
                sm.unregisterListener(this);
            } catch (Exception ignored) {
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event == null || event.values == null || sensor == null) return;
            int type = sensor.getType();
            if (type != Sensor.TYPE_ROTATION_VECTOR && type != Sensor.TYPE_GAME_ROTATION_VECTOR) return;
            if (event.values.length < 3) return;
            try {
                SensorManager.getRotationMatrixFromVector(rotation, event.values);
                smoothSensorRotation(rotation);
            } catch (Exception ignored) {
                return;
            }
            draw();
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }

        private float[] project(float x, float y, float z, float[] out) {
            // R 是设备坐标 -> 世界坐标；世界场景点进入相机/设备坐标要使用 R^T。
            // 行优先下标：R[0,3,6] 是 R^T 第一行，R[1,4,7] 是第二行，R[2,5,8] 是第三行。
            float vx = smoothRotation[0] * x + smoothRotation[3] * y + smoothRotation[6] * z;
            float vy = smoothRotation[1] * x + smoothRotation[4] * y + smoothRotation[7] * z;
            float vz = smoothRotation[2] * x + smoothRotation[5] * y + smoothRotation[8] * z;
            if (vz > -0.25f) return null;

            float dist = -vz;
            float focal = Math.min(vw, vh) * 1.35f;
            out[0] = vw * 0.5f + focal * vx / dist;
            out[1] = vh * 0.5f - focal * vy / dist;
            out[2] = dist;
            return out;
        }

        private void ensureBackground() {
            if (cachedBgShader == null || cachedBgW != vw || cachedBgH != vh) {
                cachedBgShader = new LinearGradient(0, 0, 0, vh,
                        Color.rgb(5, 8, 18), Color.rgb(14, 20, 38), Shader.TileMode.CLAMP);
                cachedBgW = vw;
                cachedBgH = vh;
            }
            bgPaint.setShader(cachedBgShader);
        }

        private void draw() {
            SurfaceHolder holder = getSurfaceHolder();
            if (holder == null) return;
            Canvas canvas = null;
            try {
                canvas = holder.lockCanvas();
                if (canvas == null) return;

                ensureBackground();
                canvas.drawRect(0, 0, vw, vh, bgPaint);

                if (customBitmap != null) {
                    drawCustomWallpaper(canvas);
                } else {
                    drawStars(canvas);
                    drawFloorGrid(canvas);
                    drawCubes(canvas);
                }
            } catch (Exception ignored) {
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas);
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        private void drawStars(Canvas canvas) {
            for (float[] star : stars) {
                float[] p = project(star[0], star[1], star[2], p1);
                if (p == null) continue;
                float depth = clamp(1.6f / p[2], 0.25f, 0.95f);
                starPaint.setAlpha((int) (255 * star[4] * depth));
                float radius = star[3] * clamp(2.4f / p[2], 0.45f, 1.15f);
                canvas.drawCircle(p[0], p[1], radius, starPaint);
            }
        }

        private void drawFloorGrid(Canvas canvas) {
            float floorY = -2.6f;
            float extent = 9f;
            float step = 1.5f;
            gridPaint.setStrokeWidth(Math.max(0.8f, vw / 520f));

            for (float x = -extent; x <= extent + 0.01f; x += step) {
                drawSegment(canvas, x, floorY, -extent, x, floorY, extent, 0x1E5B86);
            }
            for (float z = -extent; z <= extent + 0.01f; z += step) {
                drawSegment(canvas, -extent, floorY, z, extent, floorY, z, 0x1E5B86);
            }
        }

        private void drawSegment(Canvas canvas,
                                 float x1, float y1, float z1,
                                 float x2, float y2, float z2,
                                 int color) {
            if (project(x1, y1, z1, p1) == null) return;
            if (project(x2, y2, z2, p2) == null) return;
            float depth = clamp(2.2f / ((p1[2] + p2[2]) * 0.5f), 0.18f, 0.72f);
            int alpha = (int) (255 * depth);
            gridPaint.setColor((color & 0x00FFFFFF) | (alpha << 24));
            canvas.drawLine(p1[0], p1[1], p2[0], p2[1], gridPaint);
        }

        private void drawCubes(Canvas canvas) {
            Integer[] order = new Integer[CUBE_COUNT];
            final float[] centerDepth = new float[CUBE_COUNT];

            for (int i = 0; i < CUBE_COUNT; i++) {
                order[i] = i;
                float[] center = cubes[i][0];
                float[] p = project(center[0], center[1], center[2], p1);
                centerDepth[i] = p == null ? 9999f : p[2];
            }

            Arrays.sort(order, (a, b) -> Float.compare(centerDepth[a], centerDepth[b]));

            for (int i = 0; i < CUBE_COUNT; i++) {
                int idx = order[i];
                float[] center = cubes[idx][0];
                float half = cubes[idx][1][0];
                int color = palette[(int) cubes[idx][1][1] % palette.length];
                drawBox(canvas, center[0], center[1], center[2], half, color);
            }
        }

        private void drawBox(Canvas canvas, float cx, float cy, float cz, float half, int color) {
            float[][] v = new float[8][3];
            v[0][0] = cx - half; v[0][1] = cy - half; v[0][2] = cz - half;
            v[1][0] = cx + half; v[1][1] = cy - half; v[1][2] = cz - half;
            v[2][0] = cx + half; v[2][1] = cy + half; v[2][2] = cz - half;
            v[3][0] = cx - half; v[3][1] = cy + half; v[3][2] = cz - half;
            v[4][0] = cx - half; v[4][1] = cy - half; v[4][2] = cz + half;
            v[5][0] = cx + half; v[5][1] = cy - half; v[5][2] = cz + half;
            v[6][0] = cx + half; v[6][1] = cy + half; v[6][2] = cz + half;
            v[7][0] = cx - half; v[7][1] = cy + half; v[7][2] = cz + half;

            int[][] edges = new int[][] {
                    {0, 1}, {1, 2}, {2, 3}, {3, 0},
                    {4, 5}, {5, 6}, {6, 7}, {7, 4},
                    {0, 4}, {1, 5}, {2, 6}, {3, 7}
            };

            boxPaint.setColor(color);
            for (int[] edge : edges) {
                if (project(v[edge[0]][0], v[edge[0]][1], v[edge[0]][2], p1) == null) continue;
                if (project(v[edge[1]][0], v[edge[1]][1], v[edge[1]][2], p2) == null) continue;
                canvas.drawLine(p1[0], p1[1], p2[0], p2[1], boxPaint);
            }
        }

        private float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }
}
