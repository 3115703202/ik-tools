package com.roomarchive.server;

import android.graphics.Bitmap;

/**
 * 手机控手机 · 找图。
 *
 * 只做一件事：在大图里找一个模板小图，返回中心点坐标。
 * 做法是最朴素的灰度平均绝对差，配合降采样：先把两张图缩到同一比例，
 * 粗搜时步长放大，命中区域再局部精修。手机上跑一次几十毫秒到几百毫秒，
 * 够用来点按钮，不适合做像素级比对。
 */
public final class ImageMatch {

    private ImageMatch() {}

    /**
     * 预先算好的模板。
     *
     * 原来每帧都把模板重新 getPixels + 转灰度，找图循环里这一项纯属白烧。
     * 现在模板只算一次，按降采样倍率缓存灰度数组，复用整轮找图。
     */
    public static final class Tpl {
        final Bitmap src;
        final int w, h;
        private final java.util.HashMap<Integer, Gray> cache = new java.util.HashMap<>();

        Tpl(Bitmap b) { src = b; w = b.getWidth(); h = b.getHeight(); }

        Gray gray(int step) {
            Gray g = cache.get(step);
            if (g == null) {
                g = Gray.of(src, step);
                cache.put(step, g);
            }
            return g;
        }
    }

    /** 传进来一次，之后反复用 */
    public static Tpl compile(Bitmap tpl) {
        if (tpl == null) return null;
        return new Tpl(tpl);
    }

    /**
     * @return 命中的中心坐标 {x, y}（基于 big 的像素坐标），没命中返回 null
     */
    public static int[] find(Bitmap big, Bitmap tpl, float minScore) {
        return find(big, compile(tpl), minScore);
    }

    public static int[] find(Bitmap big, Tpl tpl, float minScore) {
        if (big == null || tpl == null) return null;
        if (big.getWidth() < 8 || big.getHeight() < 8) return null;
        if (tpl.w < 4 || tpl.h < 4) return null;
        if (tpl.w > big.getWidth() || tpl.h > big.getHeight()) return null;

        // 超大图先整体缩一半再来，坐标最后乘回去；找按钮不需要原分辨率
        int shrink = 1;
        Bitmap work = big;
        if (big.getWidth() > 1400) {
            shrink = 2;
            try {
                work = Bitmap.createScaledBitmap(big, big.getWidth() / 2, big.getHeight() / 2, false);
            } catch (Throwable t) {
                shrink = 1;
                work = big;
            }
        }
        try {
            int step = Math.max(1, Math.min(work.getWidth() / 230 + 1, work.getHeight() / 420 + 1));
            Gray gb = Gray.of(work, step);
            Gray gt = tpl.gray(step);
            if (gt.w < 3 || gt.h < 3) return null;
            if (gt.w > gb.w || gt.h > gb.h) return null;

            float best = -1f;
            int bx = -1, by = -1;
            int stride = Math.max(1, Math.min(gt.w, gt.h) / 5);
            for (int y = 0; y + gt.h <= gb.h; y += stride) {
                for (int x = 0; x + gt.w <= gb.w; x += stride) {
                    float s = score(gb, gt, x, y);
                    if (s > best) { best = s; bx = x; by = y; }
                }
            }
            if (best < 0) return null;

            int x0 = Math.max(0, bx - stride), y0 = Math.max(0, by - stride);
            int x1 = Math.min(gb.w - gt.w, bx + stride), y1 = Math.min(gb.h - gt.h, by + stride);
            float fine = best;
            int fx = bx, fy = by;
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    float s = score(gb, gt, x, y);
                    if (s > fine) { fine = s; fx = x; fy = y; }
                }
            }
            if (fine < minScore) return null;
            int cx = (int) ((fx + gt.w / 2f) * step) * shrink;
            int cy = (int) ((fy + gt.h / 2f) * step) * shrink;
            if (cx < 0 || cy < 0 || cx >= big.getWidth() || cy >= big.getHeight()) return null;
            return new int[]{cx, cy};
        } finally {
            if (work != big) {
                try { work.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /** 1 - 平均绝对差/255，越大越像 */
    private static float score(Gray big, Gray tpl, int ox, int oy) {
        long sum = 0;
        int n = 0;
        for (int y = 0; y < tpl.h; y++) {
            int bi = (oy + y) * big.w + ox;
            int ti = y * tpl.w;
            for (int x = 0; x < tpl.w; x++) {
                int d = big.px[bi + x] - tpl.px[ti + x];
                sum += d < 0 ? -d : d;
                n++;
            }
        }
        if (n == 0) return 0;
        return 1f - (sum / (float) n) / 255f;
    }

    private static final class Gray {
        int w, h;
        int[] px;

        static Gray of(Bitmap b, int step) {
            int w = Math.max(1, (b.getWidth() + step - 1) / step);
            int h = Math.max(1, (b.getHeight() + step - 1) / step);
            Gray g = new Gray();
            g.w = w;
            g.h = h;
            g.px = new int[w * h];
            int[] line = new int[b.getWidth()];
            for (int y = 0; y < h; y++) {
                int sy = Math.min(b.getHeight() - 1, y * step);
                // 一次性取整行，比 getPixel 快很多
                b.getPixels(line, 0, b.getWidth(), 0, sy, b.getWidth(), 1);
                for (int x = 0; x < w; x++) {
                    int sx = Math.min(b.getWidth() - 1, x * step);
                    int c = line[sx];
                    int r = (c >> 16) & 0xFF, gg = (c >> 8) & 0xFF, bb = c & 0xFF;
                    g.px[y * w + x] = (r * 299 + gg * 587 + bb * 114) / 1000;
                }
            }
            return g;
        }
    }
}
