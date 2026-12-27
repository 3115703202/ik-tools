package com.roomarchive.server;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 纯逻辑自检。
 *
 * 只测不依赖网络、不依赖权限、不依赖真机的纯函数：格式换算、名字去重、
 * 二维码编解码往返、脚本 JSON 解析。跑一遍是毫秒级，能在「本机自检」里
 * 当场给出通过/失败，用来兜住重构时改坏的底层函数。
 */
public final class LogicSelfTest {

    private LogicSelfTest() {}

    public static final class Case {
        public final String name;
        public boolean ok;
        public String detail = "";
        public Case(String name) { this.name = name; }
    }

    public interface OnCase { void onCase(Case c, int done, int total); }

    public static List<Case> run(OnCase cb) {
        List<Case> list = new ArrayList<>();

        list.add(test(I18n.t("容量格式化"), () -> {
            String a = RemoteFiles.human(512);
            String b = RemoteFiles.human(5L * 1024 * 1024);
            boolean good = a != null && !a.isEmpty() && b != null && b.contains("M");
            return good ? null : ("512→" + a + "，5MB→" + b);
        }));

        list.add(test(I18n.t("进度文案"), () -> {
            String s = RemoteTransfer.label(1L << 20, 2L << 20);
            boolean ok = s.contains("50") || s.contains("1.0");
            return ok ? null : (I18n.t("返回 ") + s);
        }));

        list.add(test(I18n.t("同名文件去重"), () -> {
            try {
                File dir = new File(System.getProperty("java.io.tmpdir", "/tmp"), "ik_selftest_" + System.nanoTime());
                dir.mkdirs();
                File a = RemoteTransfer.uniqueFile(dir, "a.txt");
                a.createNewFile();
                File b = RemoteTransfer.uniqueFile(dir, "a.txt");
                boolean ok = !a.getAbsolutePath().equals(b.getAbsolutePath()) && b.getName().contains("(1)");
                a.delete();
                dir.delete();
                return ok ? null : (I18n.t("两次都返回 ") + b.getName());
            } catch (Throwable t) {
                return t.toString();
            }
        }));

        list.add(test(I18n.t("路径拼接与上一级"), () -> {
            String joined = RemoteFiles.join("/sdcard", "DCIM");
            String parent = RemoteFiles.parentOf("/sdcard/DCIM/Camera");
            boolean ok = "/sdcard/DCIM".equals(joined) && "/sdcard/DCIM".equals(parent);
            return ok ? null : ("join=" + joined + " parent=" + parent);
        }));

        list.add(test(I18n.t("shell 引号转义"), () -> {
            String q = RemoteFiles.quote("/sdcard/My Files/a.txt");
            boolean ok = q != null && q.contains("'");
            return ok ? null : (I18n.t("返回 ") + q);
        }));

        list.add(test(I18n.t("去扩展名"), () -> {
            String a = RemoteTransfer.baseName("IMG_001.jpg");
            String b = RemoteTransfer.baseName("noext");
            boolean ok = "IMG_001".equals(a) && "noext".equals(b);
            return ok ? null : ("a=" + a + " b=" + b);
        }));

        list.add(test(I18n.t("脚本 JSON 往返"), () -> {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("k", "tap").put("x", 100).put("y", 200).put("d", 120);
                String s = o.toString();
                org.json.JSONObject back = new org.json.JSONObject(s);
                boolean ok = "tap".equals(back.getString("k")) && back.getInt("x") == 100;
                return ok ? null : (I18n.t("回读 ") + back);
            } catch (Throwable t) {
                return t.toString();
            }
        }));

        list.add(test(I18n.t("二维码编码"), () -> {
            try {
                com.google.zxing.qrcode.QRCodeWriter w = new com.google.zxing.qrcode.QRCodeWriter();
                com.google.zxing.common.BitMatrix m = w.encode("ik://selftest", com.google.zxing.BarcodeFormat.QR_CODE, 120, 120);
                boolean ok = m != null && m.getWidth() == 120 && m.getHeight() == 120;
                return ok ? null : I18n.t("尺寸不对");
            } catch (Throwable t) {
                return t.toString();
            }
        }));

        list.add(test(I18n.t("二维码解码往返"), () -> {
            try {
                com.google.zxing.qrcode.QRCodeWriter w = new com.google.zxing.qrcode.QRCodeWriter();
                com.google.zxing.common.BitMatrix m = w.encode("ik://roundtrip", com.google.zxing.BarcodeFormat.QR_CODE, 200, 200);
                int w2 = m.getWidth(), h2 = m.getHeight();
                int[] px = new int[w2 * h2];
                for (int y = 0; y < h2; y++) {
                    for (int x = 0; x < w2; x++) {
                        px[y * w2 + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
                    }
                }
                android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(px, w2, h2, android.graphics.Bitmap.Config.ARGB_8888);
                int bw = bmp.getWidth(), bh = bmp.getHeight();
                int[] again = new int[bw * bh];
                bmp.getPixels(again, 0, bw, 0, 0, bw, bh);
                com.google.zxing.RGBLuminanceSource src = new com.google.zxing.RGBLuminanceSource(bw, bh, again);
                com.google.zxing.BinaryBitmap bb = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(src));
                String text = new com.google.zxing.qrcode.QRCodeReader().decode(bb).getText();
                boolean ok = "ik://roundtrip".equals(text);
                return ok ? null : (I18n.t("解出 ") + text);
            } catch (Throwable t) {
                return t.toString();
            }
        }));

        list.add(test(I18n.t("平台注册表"), () -> {
            PlatformRemote.Platform d = PlatformRemote.byKey("douyin");
            PlatformRemote.Platform k = PlatformRemote.byKey("kuaishou");
            boolean ok = d != null && k != null && !d.key.equals(k.key);
            return ok ? null : ("douyin=" + d + " kuaishou=" + k);
        }));

        list.add(test(I18n.t("设备标签兜底"), () -> {
            RemoteDevices.Dev d = new RemoteDevices.Dev();
            d.host = "10.0.0.9";
            d.port = 5555;
            String label = d.label();
            boolean ok = label != null && label.contains("10.0.0.9");
            return ok ? null : (I18n.t("标签 ") + label);
        }));

        list.add(test(I18n.t("灰度转换一致性"), () -> {
            try {
                int[] px = new int[64 * 64];
                for (int i = 0; i < px.length; i++) px[i] = 0xFF336699;
                android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(px, 64, 64, android.graphics.Bitmap.Config.ARGB_8888);
                ImageMatch.Tpl tpl = ImageMatch.compile(bmp);
                int[] hit = ImageMatch.find(bmp, tpl, 0.9f);
                return hit != null ? null : I18n.t("同图自匹配失败");
            } catch (Throwable t) {
                return t.toString();
            }
        }));

        int i = 0;
        for (Case c : list) {
            i++;
            if (cb != null) cb.onCase(c, i, list.size());
        }
        return list;
    }

    private interface Body { String run(); }

    private static Case test(String name, Body body) {
        Case c = new Case(name);
        try {
            String err = body.run();
            c.ok = err == null;
            c.detail = err == null ? I18n.t("通过") : err;
        } catch (Throwable t) {
            c.ok = false;
            c.detail = t.getClass().getSimpleName() + "：" + t.getMessage();
        }
        return c;
    }
}
