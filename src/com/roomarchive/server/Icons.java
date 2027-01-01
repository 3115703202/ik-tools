package com.roomarchive.server;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

import java.util.HashMap;

/**
 * 代码绘制矢量图标系统（无 emoji、无图片资源、无 androidx）。
 * 所有 Path 在 100x100 归一化坐标系内定义，按 key 静态缓存，
 * onDraw 时 canvas.scale(宽/100, 高/100) 后单色填充。
 * 列表滚动零卡顿：禁止每帧重建 Path，onDraw 内不 new 对象。
 */
public class Icons {

    private static final HashMap<String, Path> CACHE = new HashMap<>();

    // ================= 内部 Drawable =================

    static class IconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String key;
        private int color;

        IconDrawable(String key, int color) {
            this.key = key;
            this.color = color;
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas canvas) {
            Path p = Icons.path(key);
            if (p == null) return;
            float w = getBounds().width();
            float h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            paint.setColor(color);
            canvas.save();
            canvas.scale(w / 100f, h / 100f);
            canvas.drawPath(p, paint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }

        @Override
        public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); invalidateSelf(); }

        @Override
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ================= 公开 API =================

    /** 按 key 取任意图标，sizeDp 为边长（正方形） */
    public static Drawable of(Context c, String key, int color, int sizeDp) {
        IconDrawable d = new IconDrawable(key, color);
        int s = (int) (sizeDp * c.getResources().getDisplayMetrics().density + 0.5f);
        d.setBounds(0, 0, s, s);
        return d;
    }

    /** 按工具取图标（t.icon / t.color） */
    public static Drawable tool(Context c, Tools.Tool t, int sizeDp) {
        return of(c, t.icon, t.color, sizeDp);
    }

    /** 底部导航图标（home/fav/user），语义上与 of 分开 */
    public static Drawable nav(Context c, String key, int color, int sizeDp) {
        return of(c, key, color, sizeDp);
    }

    /** 把图标设为 TextView 的 compound drawable（按钮/列表行加图标） */
    public static void attachToText(TextView tv, String key, int color, int sizeDp, int gapDp) {
        Drawable d = of(tv.getContext(), key, color, sizeDp);
        tv.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
        float dens = tv.getResources().getDisplayMetrics().density;
        tv.setCompoundDrawablePadding((int) (gapDp * dens + 0.5f));
    }

    // ================= Path 缓存与构建 =================

    static Path path(String key) {
        Path cached = CACHE.get(key);
        if (cached != null) return cached;
        Path p = build(key);
        if (p != null) CACHE.put(key, p);
        return p;
    }

    // ---------- 几何助手 ----------
    private static Path P() { return new Path(); }
    private static void c(Path p, float cx, float cy, float r) { p.addCircle(cx, cy, r, Path.Direction.CW); }
    private static void r(Path p, float l, float t, float rr_, float b) { p.addRect(l, t, rr_, b, Path.Direction.CW); }
    private static void rr(Path p, float l, float t, float rr_, float b, float rad) {
        p.addRoundRect(new RectF(l, t, rr_, b), rad, rad, Path.Direction.CW);
    }
    /** 用 hole 路径从 p 上挖洞（差集） */
    private static void hole(Path p, Path h) { p.op(h, Path.Op.DIFFERENCE); }
    private static void poly(Path p, float... pts) {
        p.moveTo(pts[0], pts[1]);
        for (int i = 2; i < pts.length; i += 2) p.lineTo(pts[i], pts[i + 1]);
        p.close();
    }
    /** 标准五角星 */
    private static Path starPath(float cx, float cy, float ro, float ri) {
        Path p = new Path();
        double[] ang = {-90, -18, 54, 126, 198};
        for (int i = 0; i < 5; i++) {
            double a1 = Math.toRadians(ang[i]);
            double a2 = Math.toRadians(ang[i] + 36);
            float ox = cx + (float) Math.cos(a1) * ro;
            float oy = cy + (float) Math.sin(a1) * ro;
            float ix = cx + (float) Math.cos(a2) * ri;
            float iy = cy + (float) Math.sin(a2) * ri;
            if (i == 0) p.moveTo(ox, oy); else p.lineTo(ox, oy);
            p.lineTo(ix, iy);
        }
        p.close();
        return p;
    }

    // ---------- 图形库 ----------
    private static Path build(String key) {
        Path p = P();
        switch (key) {
            // ===== 工具类（key = Tool.id）=====
            case "gobang": c(p, 50, 50, 38); break;
            case "arcade":
                rr(p, 14, 34, 86, 78, 20);
                r(p, 28, 48, 38, 66); r(p, 30, 50, 36, 64); // 十字键
                c(p, 66, 48, 5); c(p, 76, 58, 5);
                break;
            case "jump": // 像素小人
                r(p, 40, 14, 60, 34);
                r(p, 42, 38, 58, 64);
                r(p, 42, 66, 49, 88); r(p, 51, 66, 58, 88);
                r(p, 28, 40, 38, 48); r(p, 62, 40, 72, 48);
                break;
            case "naWa":
                c(p, 50, 56, 34); c(p, 30, 24, 12); c(p, 70, 24, 12);
                break;
            case "hacker": // 终端 >_
                rr(p, 12, 14, 88, 72, 6);
                {
                    Path inner = P(); rr(inner, 18, 22, 82, 64, 3); hole(p, inner);
                    poly(p, 28, 30, 44, 42, 28, 54); // >
                    r(p, 52, 46, 72, 52);            // _
                }
                break;
            case "alipay": // 硬币 ¥
                c(p, 50, 50, 38);
                { Path ring = P(); c(ring, 50, 50, 28); hole(p, ring); }
                poly(p, 34, 26, 50, 42, 66, 26, 60, 22, 50, 33, 40, 22); // 简化 Y 上半
                r(p, 47, 40, 53, 60);
                r(p, 38, 58, 62, 64);
                break;
            case "worldwar": // 地球仪
                c(p, 50, 50, 34);
                { Path inner = P(); c(inner, 50, 50, 28); hole(p, inner); }
                r(p, 47, 16, 53, 84); r(p, 16, 47, 84, 53);
                break;
            case "fps": // 准星
                c(p, 50, 50, 13);
                { Path core = P(); c(core, 50, 50, 5); hole(p, core); }
                r(p, 46, 8, 54, 28); r(p, 46, 72, 54, 92);
                r(p, 8, 46, 28, 54); r(p, 72, 46, 92, 54);
                break;
            case "objdetect": // 放大镜
                c(p, 42, 42, 26);
                { Path lens = P(); c(lens, 42, 42, 16); hole(p, lens); }
                rr(p, 56, 56, 90, 68, 6);
                break;
            case "download": // 下箭头入托盘
                r(p, 44, 14, 56, 52);
                poly(p, 30, 44, 70, 44, 50, 70);
                rr(p, 24, 76, 76, 86, 3);
                break;
            case "netdisk": // 云盘+下载箭头
                rr(p, 14, 18, 86, 66, 12);
                r(p, 46, 56, 54, 78);
                poly(p, 38, 72, 62, 72, 50, 88);
                break;
            case "snake": // 贪吃蛇
                r(p, 15, 40, 35, 50); r(p, 35, 40, 55, 30); r(p, 55, 30, 70, 40);
                c(p, 78, 55, 5);
                break;
            case "g2048": // 2048
                rr(p, 15, 15, 85, 85, 8);
                r(p, 48, 15, 52, 85); r(p, 15, 48, 85, 52);
                break;
            case "cube": // 3D 魔方
                poly(p, 50, 8, 86, 28, 50, 48, 14, 28);
                poly(p, 12, 34, 46, 54, 46, 88, 12, 68);
                poly(p, 54, 54, 88, 34, 88, 68, 54, 88);
                break;
            case "tetris": // 俄罗斯方块
                r(p, 25, 50, 45, 70); r(p, 45, 30, 65, 50); r(p, 65, 50, 85, 70);
                break;
            case "sysinfo": // 仪表盘
                c(p, 50, 50, 30);
                r(p, 48, 30, 52, 50);
                c(p, 50, 50, 5);
                break;
            case "history": // 日历
                rr(p, 16, 14, 84, 86, 8);
                { Path inner = P(); rr(inner, 23, 21, 77, 79, 4); hole(p, inner); }
                r(p, 28, 6, 36, 22); r(p, 64, 6, 72, 22);
                r(p, 30, 38, 70, 44); r(p, 30, 50, 58, 56); r(p, 30, 62, 66, 68);
                break;
            case "timecalc": // 沙漏
                poly(p, 30, 12, 70, 12, 55, 44, 45, 44);
                poly(p, 45, 56, 55, 56, 70, 88, 30, 88);
                r(p, 46, 44, 54, 56);
                break;
            case "danmu": // 弹幕屏幕
                rr(p, 8, 22, 92, 78, 6);
                { Path scr = P(); rr(scr, 15, 29, 85, 71, 3); hole(p, scr); }
                r(p, 22, 38, 58, 44); r(p, 32, 52, 72, 58);
                break;
            case "image": // 相框 山+太阳
                rr(p, 10, 14, 90, 86, 8);
                { Path inner = P(); rr(inner, 17, 21, 83, 79, 4); hole(p, inner); }
                c(p, 68, 36, 7);
                poly(p, 17, 79, 38, 50, 54, 66, 68, 52, 83, 79);
                break;
            case "zip": // 压缩盒+拉链
                rr(p, 20, 24, 80, 82, 6);
                { Path body = P(); rr(body, 27, 31, 73, 75, 3); hole(p, body); }
                r(p, 46, 30, 54, 72);
                rr(p, 41, 38, 59, 48, 3);
                break;
            case "duo": // 双球拍+球
                c(p, 32, 38, 16); c(p, 68, 62, 16);
                { Path l1 = P(); c(l1, 32, 38, 9); Path l2 = P(); c(l2, 68, 62, 9);
                  hole(p, l1); hole(p, l2); }
                rr(p, 28, 52, 36, 82, 3); rr(p, 64, 72, 72, 92, 3);
                c(p, 50, 24, 6);
                break;
            case "video": // 摄像机
                rr(p, 10, 30, 64, 70, 6);
                poly(p, 64, 38, 92, 24, 92, 76, 64, 62);
                break;
            case "db": // 声波波形
                r(p, 14, 40, 24, 60);
                r(p, 31, 28, 41, 72);
                r(p, 48, 18, 58, 82);
                r(p, 65, 28, 75, 72);
                r(p, 82, 40, 92, 60);
                break;
            case "qr": // 二维码角格
                rr(p, 10, 10, 38, 38, 3); rr(p, 62, 10, 90, 38, 3); rr(p, 10, 62, 38, 90, 3);
                c(p, 50, 50, 5); c(p, 50, 68, 4); c(p, 68, 50, 4); c(p, 68, 68, 4);
                break;
            case "daily": // 翻开的书
                poly(p, 50, 24, 20, 14, 20, 80, 50, 70);
                poly(p, 50, 24, 80, 14, 80, 80, 50, 70);
                r(p, 47, 22, 53, 72);
                break;
            case "bench": // 闪电
                poly(p, 58, 8, 30, 54, 46, 54, 42, 92, 72, 42, 54, 42);
                break;
            case "server": // 服务器机柜
                rr(p, 18, 10, 82, 90, 6);
                {
                    Path slits = P();
                    r(slits, 28, 22, 72, 30); r(slits, 28, 40, 72, 48); r(slits, 28, 58, 60, 66);
                    hole(p, slits);
                }
                break;
            case "browser": // 地球环
                c(p, 50, 50, 36);
                { Path mid = P(); c(mid, 50, 50, 27); hole(p, mid); }
                r(p, 14, 46, 86, 54); r(p, 46, 14, 54, 86);
                break;
            case "webapp": // 窗口+链接
                rr(p, 12, 18, 88, 74, 6);
                { Path scr = P(); rr(scr, 19, 28, 81, 64, 3); hole(p, scr); }
                c(p, 34, 88, 7); c(p, 66, 88, 7);
                { Path h1 = P(); c(h1, 34, 88, 3.5f); Path h2 = P(); c(h2, 66, 88, 3.5f);
                  hole(p, h1); hole(p, h2); }
                rr(p, 40, 84, 60, 92, 3);
                break;
            case "ai": // 芯片
                rr(p, 26, 26, 74, 74, 8);
                r(p, 38, 10, 45, 26); r(p, 55, 10, 62, 26);
                r(p, 38, 74, 45, 90); r(p, 55, 74, 62, 90);
                r(p, 10, 38, 26, 45); r(p, 10, 55, 26, 62);
                r(p, 74, 38, 90, 45); r(p, 74, 55, 90, 62);
                { Path core = P(); c(core, 50, 50, 12); hole(p, core); }
                break;
            case "databk": // 数据备份：盒盖 + 盒身 + 镂空向下箭头
                rr(p, 16, 24, 84, 38, 4);
                rr(p, 22, 42, 78, 84, 8);
                {
                    Path arrow = P();
                    poly(arrow, 50,50, 62,62, 55,62, 55,74, 45,74, 45,62, 38,62);
                    hole(p, arrow);
                }
                break;
            case "devbox": // 开发工具箱：</> 一对尖括号 + 斜杠
                poly(p, 34,20, 26,28, 12,50, 26,72, 34,80, 40,74, 28,60, 19,50, 28,40, 40,26);
                poly(p, 66,20, 74,28, 88,50, 74,72, 66,80, 60,74, 72,60, 81,50, 72,40, 60,26);
                poly(p, 56,22, 48,22, 42,78, 50,78);
                break;
            case "text": // 文档+笔
                rr(p, 18, 10, 66, 90, 4);
                { Path lines = P();
                    r(lines, 26, 28, 58, 34); r(lines, 26, 42, 58, 48); r(lines, 26, 56, 48, 62);
                    hole(p, lines); }
                poly(p, 62, 60, 88, 34, 95, 41, 69, 67, 62, 60);
                poly(p, 69, 67, 55, 72, 62, 60);
                break;
            case "files": // 文件夹
                poly(p, 12, 36, 40, 36, 48, 26, 88, 26, 88, 86, 12, 86);
                break;
            case "apps": // 九宫格
                for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++)
                    rr(p, 18 + i * 28, 18 + j * 28, 34 + i * 28, 34 + j * 28, 3);
                break;
            case "wall": // 风景画 山+太阳+树
                rr(p, 8, 16, 92, 84, 6);
                { Path inner = P(); rr(inner, 15, 23, 85, 77, 3); hole(p, inner); }
                c(p, 70, 34, 7);
                poly(p, 15, 77, 36, 46, 50, 62, 62, 50, 85, 77);
                break;
            case "device": // 手机
                rr(p, 32, 8, 68, 92, 10);
                { Path scr = P(); rr(scr, 38, 17, 62, 76, 5); hole(p, scr); }
                r(p, 44, 84, 56, 87);
                break;
            case "update": // 环形箭头
                c(p, 50, 50, 34);
                { Path mid = P(); c(mid, 50, 50, 25); hole(p, mid); }
                poly(p, 62, 12, 90, 30, 58, 34);
                break;
            case "about": // 圆环+信息点
                c(p, 50, 50, 38);
                { Path mid = P(); c(mid, 50, 50, 29); hole(p, mid); }
                c(p, 50, 37, 5);
                rr(p, 46, 52, 54, 72, 4);
                break;
            case "sensor": // 指南针表盘
                c(p, 50, 50, 38);
                { Path mid = P(); c(mid, 50, 50, 29); hole(p, mid); }
                poly(p, 50, 10, 60, 42, 50, 38, 40, 42);
                break;
            case "wldbg": // 无线信号 + 闪电
                c(p, 50, 26, 10);
                c(p, 50, 54, 16);
                poly(p, 44, 68, 58, 84, 50, 80, 44, 92);
                break;

            case "phonectrl": // 两台手机 + 双向箭头
                rr(p, 6, 20, 34, 80, 5);
                { Path s1 = P(); rr(s1, 11, 27, 29, 71, 3); hole(p, s1); }
                rr(p, 66, 20, 94, 80, 5);
                { Path s2 = P(); rr(s2, 71, 27, 89, 71, 3); hole(p, s2); }
                poly(p, 38, 40, 50, 48, 38, 56);
                poly(p, 62, 40, 50, 48, 62, 56);
                break;
            case "phonehost": // 手机 + 向外信号弧
                rr(p, 8, 10, 52, 90, 7);
                { Path sc = P(); rr(sc, 14, 18, 46, 80, 4); hole(p, sc); }
                rr(p, 22, 82, 38, 86, 2);
                {
                    Path a1 = P(); a1.addArc(new RectF(46, 26, 92, 72), -58, 116);
                    Path b1 = P(); b1.addArc(new RectF(56, 36, 82, 62), -58, 116);
                    a1.op(b1, Path.Op.DIFFERENCE); p.addPath(a1);
                    Path a2 = P(); a2.addArc(new RectF(58, 38, 80, 60), -58, 116);
                    Path b2 = P(); b2.addArc(new RectF(64, 44, 74, 54), -58, 116);
                    a2.op(b2, Path.Op.DIFFERENCE); p.addPath(a2);
                    c(p, 62, 49, 4);
                }
                break;
            case "sandbox": // 沙箱：带盖的箱子 + 里面一个方块
                rr(p, 12, 36, 88, 88, 8);
                { Path inner = P(); rr(inner, 21, 45, 79, 79, 4); hole(p, inner); }
                r(p, 8, 26, 92, 36);
                poly(p, 50, 47, 71, 57, 50, 67, 29, 57);
                break;

            case "glass": // 玻璃卡片 + 里面一道流体波
                rr(p, 8, 22, 92, 78, 12);
                { Path inner = P(); rr(inner, 15, 29, 85, 71, 8); hole(p, inner); }
                {
                    Path wave = P();
                    wave.moveTo(17, 58);
                    wave.cubicTo(33, 44, 45, 70, 60, 56);
                    wave.cubicTo(72, 45, 80, 62, 84, 55);
                    wave.lineTo(84, 69);
                    wave.cubicTo(70, 76, 40, 74, 17, 69);
                    wave.close();
                    p.addPath(wave);
                }
                break;

            // ===== 导航类 =====
            case "home":
                poly(p, 50, 10, 88, 44, 78, 44, 78, 90, 22, 90, 22, 44, 12, 44);
                break;
            case "fav": case "star":
                return starPath(50, 52, 38, 16);
            case "user": case "person":
                c(p, 50, 30, 17);
                poly(p, 20, 92, 20, 72, 30, 60, 50, 54, 70, 60, 80, 72, 80, 92);
                break;
            case "game": // 游戏手柄
                rr(p, 10, 30, 90, 70, 18);
                { Path mid = P(); rr(mid, 22, 46, 34, 58, 4); hole(p, mid);
                  Path mid2 = P(); rr(mid2, 66, 46, 78, 58, 4); hole(p, mid2); }
                c(p, 34, 36, 3); c(p, 66, 36, 3);
                break;

            // ===== 常用类 =====
            case "settings": { // 齿轮：外圈+齿+中心洞
                c(p, 50, 50, 30);
                r(p, 45, 6, 55, 22); r(p, 45, 78, 55, 94);
                r(p, 6, 45, 22, 55); r(p, 78, 45, 94, 55);
                r(p, 19, 19, 31, 31); r(p, 69, 19, 81, 31);
                r(p, 19, 69, 31, 81); r(p, 69, 69, 81, 81);
                Path mid = P(); c(mid, 50, 50, 14); hole(p, mid);
                break;
            }
            case "heart":
                c(p, 34, 36, 18); c(p, 66, 36, 18);
                poly(p, 16, 40, 50, 88, 84, 40);
                break;
            case "feedback": case "chat":
                rr(p, 14, 14, 86, 66, 14);
                poly(p, 34, 66, 28, 90, 54, 66);
                break;
            case "plugin":
                rr(p, 22, 22, 78, 78, 8);
                c(p, 50, 12, 9); c(p, 50, 88, 9); c(p, 12, 50, 9); c(p, 88, 50, 9);
                break;
            case "theme": // 半亮半暗：圆+偏位挖洞成月牙
                c(p, 50, 50, 38);
                { Path cut = P(); c(cut, 64, 38, 28); hole(p, cut); }
                break;
            case "copy":
                rr(p, 28, 18, 82, 72, 4);
                rr(p, 18, 30, 72, 84, 4);
                break;
            case "link":
                c(p, 30, 50, 15); c(p, 70, 50, 15);
                { Path h1 = P(); c(h1, 30, 50, 8); Path h2 = P(); c(h2, 70, 50, 8);
                  hole(p, h1); hole(p, h2); }
                rr(p, 38, 44, 62, 56, 6);
                break;
            case "share":
                c(p, 50, 20, 9); c(p, 20, 74, 9); c(p, 80, 74, 9);
                rr(p, 28, 48, 40, 55, 3); rr(p, 60, 48, 72, 55, 3);
                rr(p, 46, 30, 54, 52, 3);
                break;
            case "refresh":
                c(p, 50, 50, 32);
                { Path mid = P(); c(mid, 50, 50, 24); hole(p, mid); }
                poly(p, 60, 10, 90, 28, 58, 36);
                break;
            case "lock":
                rr(p, 22, 42, 78, 88, 8);
                c(p, 50, 34, 18);
                { Path cut = P(); c(cut, 50, 34, 11); hole(p, cut); }
                { Path kh = P(); c(kh, 50, 58, 5); r(kh, 47, 62, 53, 74); hole(p, kh); }
                break;
            case "unlock":
                rr(p, 22, 42, 78, 88, 8);
                r(p, 26, 18, 34, 44); r(p, 66, 18, 74, 44); r(p, 38, 18, 62, 26);
                break;
            case "check":
                poly(p, 14, 54, 38, 78, 88, 26, 78, 17, 38, 60, 25, 47);
                break;
            case "close":
                rr(p, 16, 45, 84, 55, 4); rr(p, 45, 16, 55, 84, 4);
                break;
            case "arrowRight": case "chevronRight":
                if (key.equals("chevronRight")) {
                    poly(p, 36, 20, 68, 50, 36, 80, 26, 70, 50, 50, 26, 30);
                } else {
                    rr(p, 12, 45, 70, 55, 4);
                    poly(p, 52, 24, 90, 50, 52, 76, 60, 56, 72, 50, 60, 44);
                }
                break;
            case "folder": return build("files");
            case "file":
                rr(p, 25, 10, 75, 90, 4);
                { Path lines = P();
                    r(lines, 33, 32, 67, 38); r(lines, 33, 46, 67, 52); r(lines, 33, 60, 55, 66);
                    hole(p, lines); }
                break;
            case "music":
                rr(p, 56, 14, 64, 68, 3);
                c(p, 44, 72, 13);
                rr(p, 64, 14, 86, 22, 4);
                break;
            case "film":
                rr(p, 10, 18, 90, 82, 6);
                { Path inner = P(); rr(inner, 19, 28, 81, 72, 3); hole(p, inner); }
                { Path sp = P();
                    c(sp, 19, 37, 4); c(sp, 19, 50, 4); c(sp, 19, 63, 4);
                    c(sp, 81, 37, 4); c(sp, 81, 50, 4); c(sp, 81, 63, 4);
                    hole(p, sp); }
                break;
            case "camera":
                rr(p, 14, 30, 86, 82, 10);
                rr(p, 36, 18, 64, 32, 6);
                c(p, 50, 56, 15);
                { Path lens = P(); c(lens, 50, 56, 7); hole(p, lens); }
                c(p, 74, 40, 4);
                break;
            case "wifi":
                c(p, 50, 82, 26);
                { Path a1 = P(); c(a1, 50, 82, 17); hole(p, a1); }
                c(p, 50, 82, 40);
                { Path a2 = P(); c(a2, 50, 82, 31); hole(p, a2); }
                c(p, 50, 82, 6);
                break;
            case "globe":
                c(p, 50, 50, 38);
                r(p, 12, 45, 88, 55); r(p, 45, 12, 55, 88);
                { Path eq = P(); c(eq, 50, 50, 29); hole(p, eq); }
                break;
            case "code":
                poly(p, 38, 28, 14, 50, 38, 72, 47, 63, 31, 50, 47, 37);
                poly(p, 62, 28, 86, 50, 62, 72, 53, 63, 69, 50, 53, 37);
                break;
            case "send":
                poly(p, 8, 45, 92, 12, 62, 88, 50, 62, 28, 72);
                break;
            case "clock":
                c(p, 50, 50, 38);
                { Path mid = P(); c(mid, 50, 50, 30); hole(p, mid); }
                rr(p, 47, 20, 53, 50, 3); rr(p, 50, 47, 72, 53, 3);
                break;
            case "cal": return build("history");
            case "flame":
                poly(p, 50, 8, 66, 30, 74, 48, 68, 62, 80, 68, 62, 90, 38, 90, 20, 68, 34, 60, 30, 42, 40, 30);
                break;
            case "gamepad": return build("arcade");
            case "robot":
                rr(p, 24, 26, 76, 66, 10);
                r(p, 47, 10, 53, 26); c(p, 50, 9, 5);
                { Path eyes = P(); c(eyes, 38, 46, 5); c(eyes, 62, 46, 5); hole(p, eyes); }
                rr(p, 36, 74, 64, 88, 4);
                break;
            case "cat":
                c(p, 50, 56, 32);
                poly(p, 24, 34, 20, 8, 44, 24);
                poly(p, 76, 34, 80, 8, 56, 24);
                { Path eyes = P(); c(eyes, 38, 52, 4); c(eyes, 62, 52, 4); hole(p, eyes); }
                break;
            case "dog":
                c(p, 50, 56, 30);
                c(p, 24, 44, 13); c(p, 76, 44, 13);
                { Path nose = P(); c(nose, 50, 64, 5); hole(p, nose); }
                break;
            case "frog": return build("naWa");
            case "smile":
                c(p, 50, 50, 36);
                { Path eyes = P(); c(eyes, 38, 40, 4); c(eyes, 62, 40, 4); hole(p, eyes); }
                c(p, 50, 62, 14);
                { Path mouth = P(); c(mouth, 50, 62, 8); hole(p, mouth); }
                break;
            case "cool":
                c(p, 50, 50, 36);
                rr(p, 24, 36, 76, 52, 5);
                r(p, 45, 38, 55, 50);
                rr(p, 36, 68, 64, 74, 3);
                break;
            case "muscle":
                rr(p, 18, 50, 52, 72, 10);
                rr(p, 48, 28, 72, 56, 10);
                c(p, 74, 38, 13);
                break;
            case "moon":
                c(p, 50, 50, 38);
                { Path cut = P(); c(cut, 64, 36, 30); hole(p, cut); }
                break;
            case "sun":
                c(p, 50, 50, 18);
                r(p, 45, 8, 55, 24); r(p, 45, 76, 55, 92);
                r(p, 8, 45, 24, 55); r(p, 76, 45, 92, 55);
                r(p, 20, 20, 32, 32); r(p, 68, 20, 80, 32);
                r(p, 20, 68, 32, 80); r(p, 68, 68, 80, 80);
                break;
            case "warning":
                poly(p, 50, 10, 92, 86, 8, 86);
                { Path ex = P(); rr(ex, 46, 36, 54, 62, 3); c(ex, 50, 74, 4); hole(p, ex); }
                break;
            case "info":
                c(p, 50, 50, 38);
                { Path mid = P(); c(mid, 50, 50, 29); hole(p, mid); }
                c(p, 50, 37, 5);
                rr(p, 46, 52, 54, 72, 4);
                break;
            case "scan":
                rr(p, 8, 8, 28, 16, 2); rr(p, 8, 8, 16, 28, 2);
                rr(p, 72, 8, 92, 16, 2); rr(p, 84, 8, 92, 28, 2);
                rr(p, 8, 84, 28, 92, 2); rr(p, 8, 72, 16, 92, 2);
                rr(p, 72, 84, 92, 92, 2); rr(p, 84, 72, 92, 92, 2);
                break;
            case "swap":
                rr(p, 46, 16, 54, 84, 4);
                poly(p, 28, 28, 50, 8, 72, 28);
                poly(p, 28, 72, 50, 92, 72, 72);
                break;
            case "play":
                poly(p, 34, 20, 34, 80, 82, 50);
                break;
            case "pause":
                rr(p, 33, 20, 47, 80, 4); rr(p, 53, 20, 67, 80, 4);
                break;
            case "stop":
                rr(p, 28, 28, 72, 72, 6);
                break;
            case "record":
                c(p, 50, 50, 28);
                break;
            case "trash":
                rr(p, 24, 32, 76, 88, 6);
                rr(p, 16, 22, 84, 32, 4);
                rr(p, 40, 12, 60, 20, 3);
                { Path slits = P();
                    r(slits, 36, 44, 41, 78); r(slits, 48, 44, 53, 78); r(slits, 60, 44, 65, 78);
                    hole(p, slits); }
                break;
            case "clean":
                // 斜扫帚 + 两个星点：比垃圾桶更能表达「把空间扫出来」
                poly(p, 60, 10, 72, 17, 66, 32, 54, 25);
                poly(p, 26, 56, 54, 40, 70, 66, 42, 82);
                c(p, 86, 24, 4);
                c(p, 78, 40, 2.5f);
                break;
            case "usage":
                // 三根递增柱：看看自己到底在用哪几个
                rr(p, 16, 58, 28, 86, 3);
                rr(p, 38, 40, 50, 86, 3);
                rr(p, 60, 22, 72, 86, 3);
                break;
            case "edit": case "pen":
                poly(p, 62, 12, 88, 38, 42, 84, 20, 92, 28, 70);
                break;
            case "plus":
                rr(p, 44, 16, 56, 84, 4); rr(p, 16, 44, 84, 56, 4);
                break;
            case "minus":
                rr(p, 16, 44, 84, 56, 4);
                break;

            // ===== 额外面向批次代理的补充 key =====
            case "power":
                c(p, 50, 52, 34);
                { Path mid = P(); c(mid, 50, 52, 25); hole(p, mid); }
                rr(p, 46, 10, 54, 40, 4);
                break;
            case "volume":
                poly(p, 14, 38, 32, 38, 52, 18, 52, 82, 32, 62, 14, 62);
                c(p, 64, 50, 10);
                { Path mid = P(); c(mid, 64, 50, 4); hole(p, mid); }
                break;
            case "shield":
                poly(p, 50, 8, 84, 20, 84, 52, 50, 92, 16, 52, 16, 20);
                poly(p, 36, 50, 46, 62, 66, 36, 59, 30, 46, 48, 42, 44);
                break;
            case "dots": case "dotsVertical":
                if (key.equals("dots")) {
                    c(p, 24, 50, 6); c(p, 50, 50, 6); c(p, 76, 50, 6);
                } else {
                    c(p, 50, 24, 6); c(p, 50, 50, 6); c(p, 50, 76, 6);
                }
                break;
            case "mail":
                rr(p, 10, 26, 90, 74, 6);
                poly(p, 10, 30, 50, 58, 90, 30);
                break;
            case "logout":
                rr(p, 38, 14, 66, 86, 8);
                { Path cut = P(); rr(cut, 45, 21, 59, 79, 4); hole(p, cut); }
                rr(p, 20, 44, 64, 56, 4);
                poly(p, 52, 30, 80, 50, 52, 70, 60, 60, 70, 50, 60, 40);
                break;
            case "shikong":
                // 房型库：房子轮廓 + 内部隔间
                rr(p, 18, 40, 82, 86, 6);
                poly(p, 12, 44, 50, 16, 88, 44);
                rr(p, 40, 62, 52, 86, 3);
                { Path cut = P(); rr(cut, 60, 62, 74, 76, 3); hole(p, cut); }
                break;
            // ===== v5.0.79 补齐缺失图标 =====
            case "phone":
            case "simcall": // 手机
                rr(p, 30, 8, 70, 92, 12);
                { Path s = P(); rr(s, 36, 20, 64, 70, 6); hole(p, s); }
                c(p, 50, 81, 5);
                break;
            case "screen": // 显示器
                rr(p, 8, 16, 92, 68, 6);
                { Path s = P(); rr(s, 15, 23, 85, 61, 3); hole(p, s); }
                r(p, 44, 68, 56, 82); r(p, 28, 82, 72, 89);
                break;
            case "speed": // 仪表盘
                c(p, 50, 56, 36);
                { Path s = P(); c(s, 50, 56, 29); hole(p, s); }
                poly(p, 50, 54, 50, 28, 59, 52);
                c(p, 50, 56, 5);
                r(p, 16, 60, 23, 66); r(p, 77, 60, 84, 66); r(p, 46, 86, 54, 92);
                break;
            case "metal": // 磁铁
                rr(p, 22, 18, 40, 74, 8);
                rr(p, 60, 18, 78, 74, 8);
                r(p, 22, 64, 78, 84);
                { Path s = P(); r(s, 30, 26, 38, 64); hole(p, s); r(s, 62, 26, 70, 64); hole(p, s); }
                break;
            case "translate": // A + 文
                poly(p, 44, 12, 68, 76, 56, 76, 44, 32, 32, 76, 20, 76);
                r(p, 28, 54, 60, 61);
                r(p, 76, 24, 82, 48); r(p, 70, 34, 88, 40); r(p, 72, 48, 86, 54);
                break;
            case "weather": // 太阳 + 云
                c(p, 34, 32, 13);
                r(p, 32, 8, 36, 14); r(p, 32, 50, 36, 56); r(p, 8, 30, 14, 34); r(p, 54, 30, 60, 34);
                rr(p, 22, 54, 78, 84, 15);
                c(p, 42, 56, 15); c(p, 62, 56, 17);
                break;
            case "express": // 包裹
                rr(p, 14, 34, 86, 84, 6);
                r(p, 14, 34, 86, 44);
                r(p, 46, 34, 54, 84);
                r(p, 14, 54, 86, 60);
                break;
            case "screenrec": // 摄像机
                rr(p, 10, 26, 68, 78, 10);
                c(p, 39, 52, 12);
                { Path s = P(); c(s, 39, 52, 5); hole(p, s); }
                poly(p, 70, 42, 88, 32, 88, 72, 70, 62);
                break;
            case "autoclick": // 光标
                poly(p, 30, 12, 30, 76, 46, 61, 58, 88, 70, 84, 58, 57, 76, 57);
                break;
            case "backup": // 备份箭头
                poly(p, 50, 12, 70, 38, 58, 38, 58, 62, 42, 62, 42, 38, 30, 38);
                r(p, 18, 60, 30, 84); r(p, 70, 60, 82, 84); r(p, 18, 80, 82, 87);
                break;
            case "privacy": // 盾 + 钥匙孔
                poly(p, 50, 6, 86, 22, 80, 62, 50, 94, 20, 62, 14, 22);
                { Path s = P(); c(s, 50, 44, 10); r(s, 46, 50, 54, 68); hole(p, s); }
                break;
            case "battery": // 电池
                rr(p, 12, 30, 80, 74, 8);
                r(p, 80, 44, 88, 60);
                { Path s = P(); r(s, 18, 36, 70, 68); hole(p, s); }
                r(p, 18, 36, 42, 68);
                break;
            case "installer": // 安装
                rr(p, 14, 28, 86, 84, 8);
                r(p, 14, 42, 86, 47);
                poly(p, 50, 50, 66, 66, 56, 66, 56, 78, 44, 78, 44, 66, 34, 66);
                break;
            case "skin": // 调色盘
                c(p, 50, 52, 36);
                { Path s = P(); c(s, 50, 52, 29); hole(p, s); }
                c(p, 40, 32, 5); c(p, 62, 34, 5); c(p, 30, 56, 5); c(p, 50, 68, 5);
                break;
            case "convert": // 双向箭头
                r(p, 12, 30, 72, 38);
                poly(p, 72, 20, 90, 34, 72, 48);
                r(p, 28, 62, 88, 70);
                poly(p, 28, 52, 10, 66, 28, 80);
                break;
            case "calc": // 计算器
                rr(p, 26, 8, 74, 92, 8);
                { Path s = P(); r(s, 32, 16, 68, 34); hole(p, s); }
                c(p, 40, 48, 5); c(p, 60, 48, 5);
                c(p, 40, 64, 5); c(p, 60, 64, 5);
                c(p, 40, 80, 5); c(p, 60, 80, 5);
                break;
            case "stopwatch": // 秒表
                c(p, 50, 58, 30);
                { Path s = P(); c(s, 50, 58, 24); hole(p, s); }
                r(p, 46, 12, 54, 26); r(p, 28, 12, 42, 18);
                r(p, 48, 32, 52, 58);
                break;
            case "recorder": // 麦克风
                rr(p, 38, 10, 62, 60, 12);
                { Path s = P(); rr(s, 43, 18, 57, 52, 9); hole(p, s); }
                r(p, 46, 58, 54, 74); r(p, 30, 74, 70, 80); r(p, 30, 88, 70, 93);
                break;
            case "phonelookup": // 手机 + 定位
                rr(p, 22, 8, 62, 84, 10);
                { Path s = P(); rr(s, 28, 18, 56, 68, 5); hole(p, s); }
                c(p, 42, 77, 4);
                c(p, 72, 62, 13); poly(p, 72, 92, 59, 68, 85, 68);
                break;
            case "aicamera": // 相机 + 闪光
                rr(p, 10, 30, 76, 84, 10);
                c(p, 40, 57, 14);
                c(p, 40, 57, 7);
                r(p, 56, 32, 76, 38);
                poly(p, 76, 22, 80, 33, 91, 37, 80, 41, 76, 52, 72, 41, 61, 37, 72, 33);
                break;
            case "panorama": // 全景
                rr(p, 6, 30, 94, 76, 6);
                { Path s = P(); rr(s, 12, 36, 88, 70, 4); hole(p, s); }
                poly(p, 12, 70, 34, 45, 48, 62, 62, 43, 88, 70);
                c(p, 70, 44, 5);
                break;
            case "voicechanger": // 麦克风 + 波形
                rr(p, 40, 12, 60, 54, 10);
                r(p, 48, 54, 52, 70); r(p, 36, 70, 64, 76);
                r(p, 10, 42, 15, 64); r(p, 20, 34, 25, 72); r(p, 30, 46, 35, 60);
                r(p, 66, 46, 71, 60); r(p, 76, 34, 81, 72); r(p, 86, 42, 91, 64);
                break;
            case "shortcuts": // 5.5.186：上方两条短线 + 下方一个方块，表示「长按弹出的入口」
                rr(p, 12, 16, 46, 36, 5);
                rr(p, 54, 16, 88, 36, 5);
                rr(p, 30, 54, 70, 88, 8);
                r(p, 46, 36, 54, 56);
                break;
            case "inbox": // 5.5.186：托盘 + 向下箭头（接收箱）
                r(p, 46, 12, 54, 48);
                poly(p, 34, 40, 66, 40, 50, 58);
                rr(p, 10, 62, 90, 88, 7);
                break;
            case "ikshare": // 5.5.187：一个点向外发三条弧，表示「发给附近」
                rr(p, 40, 52, 60, 72, 7);
                poly(p, 54, 30, 54, 50, 70, 40);
                rr(p, 24, 26, 32, 34, 3);
                rr(p, 20, 46, 28, 54, 3);
                rr(p, 24, 66, 32, 74, 3);
                break;
            // ===== 5.5.204：15 个工具以前共用别人的图标，这里各自画一个 =====
            case "lens": // 看见：一只眼睛（AI 看图）
                poly(p, 6, 50, 24, 32, 50, 26, 76, 32, 94, 50, 76, 68, 50, 74, 24, 68);
                { Path iris = P(); c(iris, 50, 50, 14); hole(p, iris); }
                c(p, 50, 50, 8);
                break;
            case "island": // 灵动岛：一条药丸，左边摄像头点，右边提示条
                rr(p, 8, 36, 92, 64, 13);
                { Path in2 = P(); rr(in2, 17, 43, 83, 57, 6); hole(p, in2); }
                c(p, 29, 50, 5);
                r(p, 58, 47, 75, 53);
                break;
            case "desktop": // 手机变电脑：显示器 + 手机
                rr(p, 6, 22, 62, 62, 6);
                { Path sc = P(); rr(sc, 14, 30, 54, 54, 3); hole(p, sc); }
                r(p, 30, 62, 38, 72); r(p, 18, 72, 50, 78);
                rr(p, 66, 36, 94, 88, 5);
                { Path ph = P(); rr(ph, 72, 42, 88, 80, 3); hole(p, ph); }
                break;
            case "rotate": // 强制竖横屏：转圈箭头 + 中间的手机
                c(p, 50, 50, 36);
                { Path ring = P(); c(ring, 50, 50, 27); hole(p, ring); }
                poly(p, 56, 6, 74, 20, 52, 28);
                rr(p, 40, 30, 60, 70, 4);
                break;
            case "fpsmon": // 帧率监测：坐标轴 + 高低柱
                r(p, 10, 12, 16, 86); r(p, 10, 80, 90, 86);
                r(p, 24, 56, 34, 78); r(p, 40, 42, 50, 78);
                r(p, 56, 60, 66, 78); r(p, 72, 28, 82, 78);
                break;
            case "pet": // 桌面宠物：猫脸 + 耳朵 + 胡须
                c(p, 50, 60, 25);
                poly(p, 25, 42, 18, 6, 46, 32);
                poly(p, 75, 42, 82, 6, 54, 32);
                { Path eye = P(); c(eye, 40, 54, 6); c(eye, 60, 54, 6); hole(p, eye); }
                poly(p, 46, 64, 54, 64, 50, 70);
                r(p, 8, 62, 24, 66); r(p, 8, 70, 24, 74);
                r(p, 76, 62, 92, 66); r(p, 76, 70, 92, 74);
                break;
            case "almanac": // 黄历：摊开的两页册子
                rr(p, 8, 10, 92, 88, 7);
                { Path in3 = P(); rr(in3, 15, 17, 85, 81, 3); hole(p, in3); }
                r(p, 46, 10, 54, 88);
                r(p, 21, 28, 41, 33); r(p, 21, 40, 41, 45); r(p, 21, 52, 41, 57);
                r(p, 59, 28, 79, 33); r(p, 59, 40, 79, 45); r(p, 59, 52, 79, 57);
                break;
            case "longshot": // 长截图：一段很长的页 + 底部向下箭头
                rr(p, 26, 6, 74, 62, 6);
                { Path pg = P(); rr(pg, 33, 13, 67, 55, 3); hole(p, pg); }
                r(p, 21, 66, 79, 72);
                r(p, 46, 60, 54, 82);
                poly(p, 34, 78, 66, 78, 50, 94);
                break;
            case "adblock": // 广告拦截：禁止符
                c(p, 50, 50, 36);
                { Path rg = P(); c(rg, 50, 50, 27); hole(p, rg); }
                poly(p, 28, 32, 38, 23, 72, 68, 62, 77);
                break;
            case "netcap": // 网络抓包：捕获环 + 落下的数据包
                { Path ring = P(); c(ring, 46, 44, 27); hole(p, ring); }
                c(p, 46, 44, 8);
                r(p, 62, 56, 76, 62);
                c(p, 82, 72, 11);
                { Path dot = P(); c(dot, 82, 72, 5); hole(p, dot); }
                break;
            case "aiperm": // AI 权限：一把钥匙
                c(p, 30, 50, 17);
                { Path ky = P(); c(ky, 30, 50, 7); hole(p, ky); }
                r(p, 44, 46, 86, 54);
                r(p, 62, 54, 68, 66); r(p, 76, 54, 82, 62);
                break;
            case "privcore": // 内置特权：皇冠
                poly(p, 14, 74, 14, 38, 32, 52, 50, 26, 68, 52, 86, 38, 86, 74);
                rr(p, 14, 78, 86, 88, 3);
                break;
            case "localai": // 本地 AI：芯片 + 往下装的箭头
                rr(p, 24, 6, 76, 54, 7);
                { Path ck = P(); rr(ck, 32, 14, 68, 46, 4); hole(p, ck); }
                r(p, 11, 16, 24, 22); r(p, 11, 30, 24, 36);
                r(p, 76, 16, 89, 22); r(p, 76, 30, 89, 36);
                r(p, 46, 60, 54, 78);
                poly(p, 32, 74, 68, 74, 50, 92);
                break;
            case "iconhide": // 图标隐身：眼睛被划掉
                poly(p, 8, 48, 26, 31, 50, 25, 74, 31, 92, 48, 74, 65, 50, 71, 26, 65);
                { Path ir = P(); c(ir, 50, 48, 13); hole(p, ir); }
                c(p, 50, 48, 7);
                poly(p, 24, 76, 32, 80, 78, 22, 70, 16);
                break;
            case "playcmd": // 玩机指令：终端里一个播放键
                rr(p, 8, 12, 92, 78, 7);
                { Path tw = P(); rr(tw, 15, 19, 85, 71, 3); hole(p, tw); }
                poly(p, 32, 32, 58, 45, 32, 58);
                r(p, 62, 52, 78, 58);
                break;
            case "realtimevoice": // 实时变声器：一条声波
                r(p, 8, 42, 14, 58); r(p, 19, 30, 25, 70); r(p, 30, 16, 36, 84);
                r(p, 41, 34, 47, 66); r(p, 52, 22, 58, 78); r(p, 63, 38, 69, 62);
                r(p, 74, 26, 80, 74); r(p, 85, 44, 91, 56);
                break;
            default:
                return null;
        }
        return p;
    }
}
