package com.roomarchive.server;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 5.6.116：中国象棋（人机 / 三档）。
 *
 * 初等就是会漏子的水平，中等能算四层，高等每步想 4 秒左右（实测能到 6 层以上，
 * 带吃子延伸与重复局面惩罚），业余水平基本打不过——这是按「要有个打不过的」做的。
 * 引擎在 Xq 里，这里只负责棋盘、交互与线程。
 */
public class XiangqiActivity extends BaseActivity {

    private static final String PREF = "ik_xiangqi";
    private static final int LV_EASY = 0, LV_MID = 1, LV_HARD = 2;

    private final Xq game = new Xq();
    private final List<Integer> history = new ArrayList<>();      // 走过的着法，悔棋用重放
    private final List<String> log = new ArrayList<>();
    private long[] recentHashes = new long[0];

    private BoardView view;
    private TextView status, info, logView;
    private TextView[] lvBtns = new TextView[3];
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int level = LV_MID;
    private boolean thinking = false;
    private boolean over = false;
    private int sel = -1;
    private int[] targets = new int[0];
    private int lastFrom = -1, lastTo = -1;
    private int thinkGen = 0;
    private SharedPreferences sp;

    private int dp(float v) { return UiKit.dp(this, v); }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences(PREF, MODE_PRIVATE);
        level = sp.getInt("level", LV_MID);
        buildUi();
        newGame();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgDrawable(this));
        root.setPadding(dp(12), dp(10), dp(12), dp(8));

        root.addView(UiKit.header(this, "AI 象棋", "中国象棋 · 人机对弈", "你执红先行 · 引擎全在本机算 · 不联网"));

        // 难度
        LinearLayout lvRow = new LinearLayout(this);
        lvRow.setOrientation(LinearLayout.HORIZONTAL);
        lvRow.setPadding(0, dp(6), 0, dp(6));
        String[] names = {"初等", "中等", "高等（打不过）"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(I18n.t(names[i]));
            t.setTextSize(12);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(6), dp(8), dp(6), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.rightMargin = i < 2 ? dp(6) : 0;
            lvRow.addView(t, lp);
            t.setOnClickListener(v -> setLevel(idx));
            lvBtns[i] = t;
        }
        root.addView(lvRow);

        status = new TextView(this);
        status.setTextSize(13);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setTextColor(Tools.textColor(this));
        status.setPadding(0, dp(6), 0, dp(4));
        root.addView(status);

        FrameLayout wrap = new FrameLayout(this);
        view = new BoardView();
        wrap.addView(view, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, 0, 1);
        root.addView(wrap, wlp);

        info = new TextView(this);
        info.setTextSize(11);
        info.setTextColor(Tools.subTextColor(this));
        info.setPadding(0, dp(6), 0, dp(6));
        root.addView(info);

        // 按钮
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, 0, 0, dp(6));
        TextView b1 = UiKit.button(this, I18n.t("新局"), true, this::newGame);
        TextView b2 = UiKit.button(this, I18n.t("悔棋"), false, this::undo);
        TextView b3 = UiKit.button(this, I18n.t("提示"), false, this::hint);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, -2, 1);
        bl.rightMargin = dp(6);
        btns.addView(b1, bl);
        LinearLayout.LayoutParams bl2 = new LinearLayout.LayoutParams(0, -2, 1);
        bl2.rightMargin = dp(6);
        btns.addView(b2, bl2);
        btns.addView(b3, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(btns);

        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTextColor(Tools.subTextColor(this));
        logView.setPadding(dp(2), dp(2), dp(2), dp(2));
        ScrollView sv = new ScrollView(this);
        sv.addView(logView);
        root.addView(sv, new LinearLayout.LayoutParams(-1, dp(64)));

        setContentView(root);
        paintLevels();
    }

    private void setLevel(int l) {
        level = l;
        sp.edit().putInt("level", l).apply();
        paintLevels();
        toast(I18n.t("难度：") + lvName(l));
    }

    private String lvName(int l) {
        return l == LV_EASY ? I18n.t("初等") : l == LV_MID ? I18n.t("中等") : I18n.t("高等（打不过）");
    }

    private void paintLevels() {
        for (int i = 0; i < 3 && lvBtns[i] != null; i++) {
            boolean on = i == level;
            lvBtns[i].setBackground(on ? Tools.liquidGlassCard(this, 12) : Tools.liquidGlassCard(this, 12));
            lvBtns[i].setTextColor(on ? Tools.accentColor(this) : Tools.subTextColor(this));
            lvBtns[i].setAlpha(on ? 1f : 0.72f);
        }
    }

    private void newGame() {
        thinkGen++;
        thinking = false;
        over = false;
        sel = -1;
        targets = new int[0];
        lastFrom = lastTo = -1;
        history.clear();
        log.clear();
        recentHashes = new long[0];
        game.reset();
        status.setText(I18n.t("红方先行 · 你先走"));
        info.setText(I18n.t("点棋子选中，再点目标点落子。"));
        paintLog();
        view.invalidate();
    }

    private void paintLog() {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (String s : log) {
            if (i > 1) sb.append("   ");
            sb.append(i).append(". ").append(s);
            if (i % 2 == 0) sb.append('\n');
            i++;
        }
        logView.setText(sb.toString());
        if (logView.getParent() instanceof ScrollView) {
            final ScrollView sv = (ScrollView) logView.getParent();
            sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
        }
    }

    // ---------------- 走棋 ----------------

    private void onBoardTap(int r, int c) {
        if (over || thinking) return;
        if (game.side < 0) return;              // 电脑的回合
        int p = r * 9 + c;
        int pc = game.b[p];
        // 点到可走目标
        if (sel >= 0) {
            int mv = sel << 7 | p;
            for (int t : targets) {
                if (t == mv) {
                    play(mv);
                    return;
                }
            }
        }
        if (pc != 0 && Xq.red(pc)) {
            sel = p;
            int[] buf = new int[200];
            int n = game.legal(1, buf);
            List<Integer> ts = new ArrayList<>();
            for (int i = 0; i < n; i++) if ((buf[i] >> 7) == p) ts.add(buf[i]);
            targets = new int[ts.size()];
            for (int i = 0; i < ts.size(); i++) targets[i] = ts.get(i);
            view.invalidate();
        } else {
            sel = -1;
            targets = new int[0];
            view.invalidate();
        }
    }

    private void play(int mv) {
        String txt = game.moveText(mv);
        game.doMove(mv);
        history.add(mv);
        log.add(txt);
        lastFrom = mv >> 7;
        lastTo = mv & 127;
        sel = -1;
        targets = new int[0];
        pushHash();
        paintLog();
        view.invalidate();
        afterMove();
    }

    private void pushHash() {
        long h = game.hash();
        long[] n = new long[Math.min(8, recentHashes.length + 1)];
        n[0] = h;
        for (int i = 1; i < n.length; i++) n[i] = recentHashes[i - 1];
        recentHashes = n;
    }

    private void afterMove() {
        int[] buf = new int[200];
        int n = game.legal(game.side, buf);
        boolean check = game.inCheck(game.side);
        if (n == 0) {
            over = true;
            boolean win = game.side < 0;      // 轮到黑方无棋 = 你赢了
            status.setText(win ? I18n.t("将死！你赢了 🎉") : I18n.t("你被将死了，这局输了"));
            info.setText(I18n.t("点「新局」再来一盘。"));
            return;
        }
        if (game.side < 0) {
            status.setText(check ? I18n.t("将军！电脑在想办法") : I18n.t("电脑思考中…"));
            think();
        } else {
            status.setText(check ? I18n.t("电脑将军了，快应一手") : I18n.t("轮到你走"));
        }
    }

    private void think() {
        thinking = true;
        final int gen = ++thinkGen;
        final Xq snap = game.copy();
        snap.recent = recentHashes;
        final int lv = level;
        view.invalidate();
        new Thread(() -> {
            int mv;
            int depth;
            long nodes;
            long t0 = System.currentTimeMillis();
            if (lv == LV_EASY) { mv = snap.think(2, 300, 110); }
            else if (lv == LV_MID) { mv = snap.think(4, 900, 25); }
            else { mv = snap.think(18, 4200, 6); }
            depth = snap.lastDepth;
            nodes = snap.lastNodes;
            final long ms = System.currentTimeMillis() - t0;
            ui.post(() -> {
                if (gen != thinkGen) return;         // 期间点了新局
                thinking = false;
                if (mv == 0) { over = true; status.setText(I18n.t("电脑没棋可走了，你赢了")); return; }
                int[] buf = new int[200];
                int n = game.legal(game.side, buf);
                boolean ok = false;
                for (int i = 0; i < n; i++) if (buf[i] == mv) ok = true;
                if (!ok) { status.setText(I18n.t("电脑算错了，这步不算，你来走")); view.invalidate(); return; }
                String txt = game.moveText(mv);
                game.doMove(mv);
                history.add(mv);
                log.add("●" + txt);
                lastFrom = mv >> 7;
                lastTo = mv & 127;
                pushHash();
                paintLog();
                view.invalidate();
                info.setText(I18n.t("电脑这步：算了 ") + (depth > 0 ? depth + I18n.t(" 层") : I18n.t("开局谱"))
                        + " · " + (nodes / 1000) + "k 节点 · " + ms + "ms");
                afterMove();
            });
        }, "xq-ai").start();
        info.setText(I18n.t("电脑在想…（高等档每步 4 秒左右）"));
    }

    private void undo() {
        if (thinking) { toast(I18n.t("等电脑想完")); return; }
        if (history.size() < 2) { toast(I18n.t("还没走过两步")); return; }
        List<Integer> keep = new ArrayList<>(history);
        keep.remove(keep.size() - 1);
        keep.remove(keep.size() - 1);
        replay(keep);
        toast(I18n.t("退了两步"));
    }

    private void replay(List<Integer> keep) {
        game.reset();
        history.clear();
        log.clear();
        recentHashes = new long[0];
        over = false;
        sel = -1;
        targets = new int[0];
        lastFrom = lastTo = -1;
        for (int mv : keep) {
            log.add((game.side > 0 ? "" : "●") + game.moveText(mv));
            game.doMove(mv);
            history.add(mv);
            lastFrom = mv >> 7;
            lastTo = mv & 127;
            pushHash();
        }
        paintLog();
        view.invalidate();
        status.setText(game.side > 0 ? I18n.t("轮到你走") : I18n.t("电脑思考中…"));
        if (game.side < 0) think();
    }

    private void hint() {
        if (thinking || over || game.side < 0) { toast(I18n.t("现在不能提示")); return; }
        final Xq snap = game.copy();
        toast(I18n.t("正在想…"));
        new Thread(() -> {
            int mv = snap.hint();
            ui.post(() -> {
                if (mv == 0) { toast(I18n.t("没有可走的棋")); return; }
                sel = mv >> 7;
                targets = new int[]{mv};
                view.invalidate();
                status.setText(I18n.t("提示：") + game.moveText(mv) + I18n.t("（点那个黄圈落子）"));
            });
        }, "xq-hint").start();
    }

    // ---------------- 棋盘 ----------------

    private class BoardView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float cell, ox, oy;

        BoardView() {
            super(XiangqiActivity.this);
            setBackgroundColor(Color.TRANSPARENT);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = MeasureSpec.getSize(hSpec);
            float cell = (w - dp(16)) / 9f;
            if (h > 0) cell = Math.min(cell, (h - dp(10)) / 10f);
            setMeasuredDimension(w, (int) (cell * 10) + dp(10));
        }

        @Override
        protected void onDraw(Canvas cv) {
            int W = getWidth(), H = getHeight();
            if (W <= 0) return;
            cell = Math.min((W - dp(16)) / 9f, (H - dp(10)) / 10f);
            ox = (W - cell * 8) / 2f;
            oy = (H - cell * 9) / 2f;

            // 底
            RectF bg = new RectF(ox - cell * 0.62f, oy - cell * 0.62f, ox + cell * 8 + cell * 0.62f, oy + cell * 9 + cell * 0.62f);
            p.setShader(new LinearGradient(bg.left, bg.top, bg.right, bg.bottom,
                    0xFF2A2018, 0xFF3B2C1D, Shader.TileMode.CLAMP));
            cv.drawRoundRect(bg, cell * 0.3f, cell * 0.3f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.2f));
            p.setColor(0x55F3E4C6);
            cv.drawRoundRect(bg, cell * 0.3f, cell * 0.3f, p);
            p.setStyle(Paint.Style.FILL);

            // 格线
            p.setStrokeWidth(dp(0.9f));
            p.setColor(0x66E8D6B4);
            for (int r = 0; r < 10; r++) {
                float y = oy + r * cell;
                if (r == 0 || r == 9) cv.drawLine(ox, y, ox + 8 * cell, y, p);
                else {
                    // 中间几行在河界处断开
                    cv.drawLine(ox, y, ox + 8 * cell, y, p);
                }
            }
            for (int c = 0; c < 9; c++) {
                float x = ox + c * cell;
                if (c == 0 || c == 8) cv.drawLine(x, oy, x, oy + 9 * cell, p);
                else {
                    cv.drawLine(x, oy, x, oy + 4 * cell, p);
                    cv.drawLine(x, oy + 5 * cell, x, oy + 9 * cell, p);
                }
            }
            // 九宫斜线
            p.setColor(0x55E8D6B4);
            cv.drawLine(ox + 3 * cell, oy, ox + 5 * cell, oy + 2 * cell, p);
            cv.drawLine(ox + 5 * cell, oy, ox + 3 * cell, oy + 2 * cell, p);
            cv.drawLine(ox + 3 * cell, oy + 7 * cell, ox + 5 * cell, oy + 9 * cell, p);
            cv.drawLine(ox + 5 * cell, oy + 7 * cell, ox + 3 * cell, oy + 9 * cell, p);

            // 楚河汉界
            p.setColor(0x77E8D6B4);
            p.setTextSize(cell * 0.52f);
            p.setTypeface(Typeface.create("serif", Typeface.NORMAL));
            p.setTextAlign(Paint.Align.CENTER);
            float my = oy + 4.5f * cell + cell * 0.18f;
            cv.drawText("楚  河", ox + 1.7f * cell, my, p);
            cv.drawText("汉  界", ox + 6.3f * cell, my, p);

            // 上一步
            if (lastFrom >= 0) {
                ring(cv, lastFrom % 9, lastFrom / 9, 0x99F5C451, dp(2.2f));
                ring(cv, lastTo % 9, lastTo / 9, 0xCCF5C451, dp(2.2f));
            }

            // 棋子
            for (int r = 0; r < 10; r++) {
                for (int c = 0; c < 9; c++) {
                    int pc = game.b[r * 9 + c];
                    if (pc == 0) continue;
                    drawPiece(cv, r, c, pc, r * 9 + c == sel);
                }
            }

            // 可走点
            for (int mv : targets) {
                int to = mv & 127;
                int tr = to / 9, tc = to % 9;
                float x = ox + tc * cell, y = oy + tr * cell;
                if (game.b[to] != 0) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2.4f));
                    p.setColor(0xDDF5C451);
                    cv.drawCircle(x, y, cell * 0.46f, p);
                    p.setStyle(Paint.Style.FILL);
                } else {
                    p.setColor(0xCCF5C451);
                    cv.drawCircle(x, y, cell * 0.13f, p);
                }
            }
        }

        private void ring(Canvas cv, int c, int r, int color, float w) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
            p.setColor(color);
            cv.drawCircle(ox + c * cell, oy + r * cell, cell * 0.45f, p);
            p.setStyle(Paint.Style.FILL);
        }

        private void drawPiece(Canvas cv, int r, int c, int pc, boolean selected) {
            float x = ox + c * cell, y = oy + r * cell;
            float rad = cell * 0.42f;
            // 阴影
            p.setColor(0x44000000);
            cv.drawCircle(x + dp(1.2f), y + dp(1.6f), rad, p);
            // 盘面
            boolean isRed = Xq.red(pc);
            p.setShader(new RadialGradient(x - rad * 0.3f, y - rad * 0.35f, rad * 1.5f,
                    isRed ? 0xFFFBF1DD : 0xFFF7F2E6, isRed ? 0xFFEAD6B4 : 0xFFE7DDC8, Shader.TileMode.CLAMP));
            cv.drawCircle(x, y, rad, p);
            p.setShader(null);
            // 外环
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.6f));
            p.setColor(isRed ? 0xFFB3261E : 0xFF26303F);
            cv.drawCircle(x, y, rad, p);
            p.setStrokeWidth(dp(0.9f));
            p.setColor(isRed ? 0x66B3261E : 0x5526303F);
            cv.drawCircle(x, y, rad * 0.84f, p);
            p.setStyle(Paint.Style.FILL);
            // 字
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create("serif", Typeface.BOLD));
            p.setTextSize(cell * 0.5f);
            p.setColor(isRed ? 0xFFA31E17 : 0xFF1C2530);
            String t = Xq.name(pc);
            cv.drawText(t, x, y + p.getTextSize() * 0.35f, p);
            if (selected) ring(cv, c, r, 0xFFF5C451, dp(3f));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() != MotionEvent.ACTION_DOWN) return true;
            if (cell <= 0) return true;
            int c = Math.round((e.getX() - ox) / cell);
            int r = Math.round((e.getY() - oy) / cell);
            if (r < 0 || r > 9 || c < 0 || c > 8) return true;
            float dx = e.getX() - (ox + c * cell), dy = e.getY() - (oy + r * cell);
            if (Math.hypot(dx, dy) > cell * 0.55f && game.b[r * 9 + c] == 0) return true;
            onBoardTap(r, c);
            return true;
        }
    }
}
