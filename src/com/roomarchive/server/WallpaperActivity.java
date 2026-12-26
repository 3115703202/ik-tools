package com.roomarchive.server;

import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;

import java.io.File;
import java.io.FileOutputStream;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 壁纸工具：系统默认壁纸 / 自定义壁纸 / 真实 3D 陀螺仪动态壁纸 */
public class WallpaperActivity extends BaseActivity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_PICK_CUSTOM_3D = 1002;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgWithGlow(this));
        root.setPadding(dp(16), dp(20), dp(16), dp(18));
        scroll.addView(root);

        TextView title = Tools.pageTitle(this, I18n.t("壁纸"));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView tip = new TextView(this);
        tip.setText("四种方式：\n① 系统默认壁纸：直接打开手机系统壁纸库\n② 自定义壁纸：从相册选图，设为桌面/锁屏静态壁纸\n③ 真实 3D 壁纸：三维星野、网格与线框物体，手机转哪里，相机视角同步转动\n④ 图片 3D 壁纸：从相册或文件导入图片，按亮度生成三维起伏纹理并跟随陀螺仪转动");
        tip.setTextSize(12);
        tip.setTextColor(Tools.subTextColor(this));
        root.addView(tip);
        root.addView(spacer(16));

        LinearLayout btnDefault = bigButton(I18n.t("系统默认壁纸"), I18n.t("打开手机自带的壁纸库选择"));
        btnDefault.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSystemWallpaperPicker();
            }
        });
        root.addView(btnDefault);
        root.addView(spacer(12));

        LinearLayout btnCustom = bigButton(I18n.t("自定义壁纸"), I18n.t("从相册选图，设为壁纸（可选主屏/锁屏）"));
        btnCustom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickImage();
            }
        });
        root.addView(btnCustom);
        root.addView(spacer(12));

        LinearLayout btn3d = bigButton(I18n.t("真实 3D 陀螺仪壁纸"), I18n.t("进入系统动态壁纸列表，启用 IK 3D 壁纸"));
        btn3d.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                enable3dWallpaper();
            }
        });
        root.addView(btn3d);
        root.addView(spacer(12));

        LinearLayout btnCustom3d = bigButton(I18n.t("导入图片生成 3D 壁纸"), I18n.t("从相册/文件选图，生成跟随陀螺仪的自定义动态壁纸"));
        btnCustom3d.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickCustom3DImage();
            }
        });
        root.addView(btnCustom3d);
        root.addView(spacer(12));

        TextView note = new TextView(this);
        note.setText("3D 壁纸说明：\n· 默认场景里的星点、地面网格和线框立方体都有独立三维坐标\n· 导入图片后，画面按亮度生成三维起伏纹理，手机姿态矩阵直接驱动投影\n· 使用旋转向量传感器计算抬头、低头、左右转、横倾；无传感器的设备会停留在默认视角\n· 图片只保存在应用私有目录，卸载或清除壁纸自定义图片后才会移除");
        note.setTextSize(12);
        note.setTextColor(Tools.subTextColor(this));
        root.addView(note);
        root.addView(spacer(12));

        Button clearCustom3d = new Button(this);
        clearCustom3d.setText("清除已导入的 3D 图片");
        clearCustom3d.setOnClickListener(v -> confirmClearCustom3D());
        root.addView(clearCustom3d);

        setContentView(scroll);
    }

    /** 打开系统默认壁纸库 */
    private void openSystemWallpaperPicker() {
        try {
            Intent it = new Intent("android.intent.action.SET_WALLPAPER");
            startActivity(it);
        } catch (Exception e) {
            try {
                Intent it = new Intent(android.provider.Settings.ACTION_SETTINGS);
                startActivity(it);
                Toast.makeText(this, I18n.t("已打开系统设置，请在「显示与壁纸」中选择"), Toast.LENGTH_LONG).show();
            } catch (Exception ex) {
                Toast.makeText(this, I18n.t("无法打开壁纸选择器，可在桌面长按空白处 → 壁纸 手动更换"),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void pickImage() {
        try {
            Intent it = new Intent(Intent.ACTION_GET_CONTENT);
            it.setType("image/*");
            it.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(it, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("无法打开相册：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void pickCustom3DImage() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            it.setType("image/*");
            it.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(it, REQ_PICK_CUSTOM_3D);
        } catch (Exception e) {
            try {
                Intent it = new Intent(Intent.ACTION_GET_CONTENT);
                it.setType("image/*");
                it.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(it, REQ_PICK_CUSTOM_3D);
            } catch (Exception ex) {
                Toast.makeText(this, I18n.t("无法打开相册：") + ex.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQ_PICK) {
            setupCustomWallpaper(data.getData());
        } else if (requestCode == REQ_PICK_CUSTOM_3D) {
            prepareCustom3D(data.getData());
        }
    }

    /** 导入图片作为 3D 动态壁纸素材：解码 → 选择画面效果 → 存入私有目录 */
    private void prepareCustom3D(final Uri uri) {
        try {
            final Bitmap source = decodeLimited(uri);
            if (source == null) {
                Toast.makeText(this, I18n.t("无法解码该图片"), Toast.LENGTH_LONG).show();
                return;
            }
            final Bitmap bm = downscale(source, 720);
            if (bm == null) {
                if (!source.isRecycled()) source.recycle();
                Toast.makeText(this, I18n.t("无法处理该图片"), Toast.LENGTH_LONG).show();
                return;
            }
            if (source != bm && !source.isRecycled()) source.recycle();
            String[] fx = {I18n.t("原图"), I18n.t("暗化 25%"), I18n.t("模糊 + 暗化")};
            new AlertDialog.Builder(this)
                    .setTitle(I18n.t("图片 3D 效果"))
                    .setItems(fx, (d, i) -> {
                        Bitmap out = bm;
                        try {
                            if (i == 1) out = dim(out, 0.25f);
                            if (i == 2) out = dim(blur(out), 0.22f);
                            saveCustom3DWallpaper(out);
                        } catch (Throwable ignored) {
                            saveCustom3DWallpaper(bm);
                        } finally {
                            if (out != bm && !out.isRecycled()) out.recycle();
                            if (!bm.isRecycled()) bm.recycle();
                        }
                        promptEnableCustom3D();
                    })
                    .setNegativeButton(I18n.t("取消"), null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("读取图片失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveCustom3DWallpaper(Bitmap bm) {
        try (FileOutputStream fos = new FileOutputStream(IKWallpaperService.customImageFile(this))) {
            bm.compress(Bitmap.CompressFormat.JPEG, 84, fos);
            fos.flush();
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("保存素材失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void promptEnableCustom3D() {
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("图片已保存为 3D 壁纸素材"))
                .setMessage(I18n.t("现在启用 IK 动态壁纸，导入图片会替换默认星野场景；之后可在系统动态壁纸列表中切换。"))
                .setPositiveButton(I18n.t("启用动态壁纸"), (d, w) -> enable3dWallpaper())
                .setNegativeButton(I18n.t("稍后"), null)
                .show();
    }

    private void confirmClearCustom3D() {
        File file = IKWallpaperService.customImageFile(this);
        if (!file.exists()) {
            Toast.makeText(this, I18n.t("当前没有已导入的 3D 图片"), Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("清除 3D 图片"))
                .setMessage(I18n.t("清除后动态壁纸将恢复默认星野场景；该操作不会删除相册原图。"))
                .setPositiveButton(I18n.t("清除"), (d, w) -> {
                    try {
                        if (file.delete()) Toast.makeText(this, I18n.t("已清除 3D 图片"), Toast.LENGTH_LONG).show();
                        else Toast.makeText(this, I18n.t("清除失败，请重试"), Toast.LENGTH_LONG).show();
                    } catch (Exception e) {
                        Toast.makeText(this, I18n.t("清除失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    /** 自定义壁纸：解码 → 选择主屏/锁屏/两者 → 设为壁纸 */
    private void setupCustomWallpaper(final Uri uri) {
        try {
            final Bitmap bm = decodeLimited(uri);
            if (bm == null) {
                Toast.makeText(this, I18n.t("无法解码该图片"), Toast.LENGTH_LONG).show();
                return;
            }
            String[] choices = {I18n.t("设为主屏壁纸"), I18n.t("设为锁屏壁纸"), I18n.t("主屏 + 锁屏都设")};
            AlertDialog.Builder b = new AlertDialog.Builder(this);
            b.setTitle(I18n.t("设为壁纸"));
            b.setItems(choices, new android.content.DialogInterface.OnClickListener() {
                @Override
                public void onClick(android.content.DialogInterface d, int which) {
                    int flag;
                    switch (which) {
                        case 0: flag = WallpaperManager.FLAG_SYSTEM; break;
                        case 1: flag = WallpaperManager.FLAG_LOCK; break;
                        default: flag = WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK; break;
                    }
                    chooseEffect(bm, flag);
                }
            });
            b.show();
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("读取图片失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 设壁纸前可选：原图 / 模糊 / 暗化 / 模糊+暗化 */
    private void chooseEffect(final Bitmap bm, final int flag) {
        final String[] fx = {I18n.t("原图"), I18n.t("模糊"), I18n.t("暗化 25%"), I18n.t("模糊 + 暗化")};
        new AlertDialog.Builder(this)
                .setTitle(I18n.t("画面效果"))
                .setItems(fx, (d, i) -> {
                    Bitmap out = bm;
                    try {
                        if (i == 1 || i == 3) out = blur(out);
                        if (i == 2 || i == 3) out = dim(out, 0.25f);
                    } catch (Throwable ignored) { out = bm; }
                    applyWallpaper(out, flag);
                    if (out != bm && !out.isRecycled() && !bm.isRecycled()) bm.recycle();
                })
                .setNegativeButton(I18n.t("取消"), null)
                .show();
    }

    /** 3D 壁纸素材只保留 720px 长边，避免私有目录过大和壁纸服务卡顿。 */
    private Bitmap downscale(Bitmap src, int maxSide) {
        if (src.getWidth() <= maxSide && src.getHeight() <= maxSide) return src;
        float scale = maxSide / (float) Math.max(src.getWidth(), src.getHeight());
        int nw = Math.max(1, Math.round(src.getWidth() * scale));
        int nh = Math.max(1, Math.round(src.getHeight() * scale));
        Bitmap out = Bitmap.createScaledBitmap(src, nw, nh, true);
        if (out != src) src.recycle();
        return out;
    }

    /** 缩放到 1/10 再放大，得到廉价但可用的模糊 */
    private Bitmap blur(Bitmap src) {
        int w = Math.max(1, src.getWidth() / 10), h = Math.max(1, src.getHeight() / 10);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        Bitmap back = Bitmap.createScaledBitmap(small, src.getWidth(), src.getHeight(), true);
        if (small != back) small.recycle();
        return back;
    }

    private Bitmap dim(Bitmap src, float ratio) {
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        c.drawColor(android.graphics.Color.argb((int) (255 * ratio), 0, 0, 0));
        return out;
    }

    private void applyWallpaper(Bitmap bm, int which) {
        try {
            WallpaperManager wm = WallpaperManager.getInstance(this);
            wm.setBitmap(bm, null, true, which);
            if (!bm.isRecycled()) bm.recycle();
            Toast.makeText(this, I18n.t("壁纸已设置"), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("设置失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 打开系统动态壁纸选择器并指向 IK 3D 壁纸 */
    private void enable3dWallpaper() {
        try {
            ComponentName comp = new ComponentName(this, IKWallpaperService.class);
            Intent it = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            it.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, comp);
            startActivity(it);
        } catch (Exception e) {
            Toast.makeText(this, I18n.t("无法直接打开动态壁纸列表，请到 桌面长按 → 壁纸 → 动态壁纸 里选「IK 3D 壁纸」"),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 采样解码，限制最大边 2880，防大图 OOM */
    private Bitmap decodeLimited(Uri uri) throws Exception {
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inJustDecodeBounds = true;
        java.io.InputStream is0 = getContentResolver().openInputStream(uri);
        BitmapFactory.decodeStream(is0, null, opt);
        if (is0 != null) is0.close();
        int sample = 1;
        while (opt.outWidth / sample > 2880 || opt.outHeight / sample > 2880) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        java.io.InputStream is = getContentResolver().openInputStream(uri);
        Bitmap bm = BitmapFactory.decodeStream(is, null, o2);
        if (is != null) is.close();
        return bm;
    }

    private LinearLayout bigButton(String text, String sub) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Tools.cardColor(this));
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), Tools.isDark(this) ? 0xFF2A3040 : 0xFFE4E8EE);
        box.setBackground(bg);
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(17);
        t.setTextColor(Tools.textColor(this));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(t);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(12);
        s.setTextColor(Tools.subTextColor(this));
        box.addView(s);
        Button btn = new Button(this);
        btn.setVisibility(View.GONE);
        box.addView(btn);
        box.setClickable(true);
        return box;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }
}
