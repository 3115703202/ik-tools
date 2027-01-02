package com.roomarchive.server;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 5.6.117：中国象棋（人机 · 三档）。
 *
 * 这一版收拾的是界面与手感：
 *  - 三段式布局：难度 → 状态卡（状态 + 战绩 / 手数 / 引擎统计）→ 棋盘 → 四颗操作 → 棋谱折叠
 *  - 棋子底纹连字一起预渲染成 Bitmap 缓存，每帧只 drawBitmap，不再每帧新建渐变色
 *  - 悔棋不等电脑算完，直接打断当前思考退回你该走的那一步；加认输、50 回合无吃子判和
 *  - 走子/将军/终局震动反馈，长按棋谱可复制整局
 * 引擎在 Xq 里，这里只负责棋盘、交互与线程。
 */
public class XiangqiActivity extends BaseActivity {

    private static final String PREF = "ik_xiangqi";
    private static final int LV_EASY = 0, LV_MID = 1, LV_HARD = 2;

    private final Xq game = new Xq();
    private final List<Integer> history = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private final List<String> eatenByRed = new ArrayList<>();
    private final List<String> eatenByBlack = new ArrayList<>();
    private long[] recentHashes = new long[0];
    private int halfMove = 0;

    private BoardView view;
    private TextView status, sub, lvBtns[] = new TextView[3];
    private TextView logHead, logView;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int level = LV_MID;
    private volatile boolean thinking = false;
    private boolean over = false;
    private int sel = -1;
    private int[] targets = new int[0];
    private int lastFrom = -1, lastTo = -1;
    private int thinkGen = 0;
    private long thinkStart = 0;
    private boolean logOpen = false;
    private String lastAiStat = "";
    private String statusText = "";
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
        if (level < 0 || level > 2) level = LV_MID;
        buildUi();
        newGame(false);
    }

    // ---------------- 界面 ----------------

    private Drawable chip(boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        if (on) {
            g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            g.setColors(new int[]{0xFFF7CD63, 0xFFDDA23A});
            g.setStroke(dp(1), 0x66FFFFFF);
        } else {
            g.setColor(0x1AFFFFFF);
            g.setStroke(dp(1), 0x26FFFFFF);
        }
        return g;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgDrawable(this));
        root.setPadding(dp(12), dp(8), dp(12), dp(8));

        root.addView(UiKit.header(this, "AI 象棋", "中国象棋 · 人机对弈", I18n.t("你执红先行 · 引擎全在本机算 · 不联网")));

        // 难度三档：选中实心金
        LinearLayout lvRow = new LinearLayout(this);
        lvRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.topMargin = dp(8);
        root.addView(lvRow, rowLp);
        String[] names = {"初等", "中等", "高等（打不过）"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(I18n.t(names[i]));
            t.setTextSize(12);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(4), dp(8), dp(4), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.rightMargin = i < 2 ? dp(7) : 0;
            lvRow.addView(t, lp);
            t.setOnClickListener(v -> setLevel(idx));
            lvBtns[i] = t;
        }

        // 状态卡
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Tools.liquidGlassCard(this, 14));
        card.setPadding(dp(13), dp(9), dp(13), dp(9));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(8);
        root.addView(card, cLp);

        status = new TextView(this);
        status.setTextSize(14);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setTextColor(Tools.textColor(this));
        card.addView(status);

        sub = new TextView(this);
        sub.setTextSize(11);
        sub.setTextColor(Tools.subTextColor(this));
        sub.setPadding(0, dp(3), 0, 0);
        card.addView(sub);

        // 棋盘
        FrameLayout wrap = new FrameLayout(this);
        view = new BoardView();
        wrap.addView(view, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, 0, 1);
        wlp.topMargin = dp(8);
        root.addView(wrap, wlp);

        // 操作四颗
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
        bLp.topMargin = dp(8);
        root.addView(btns, bLp);
        TextView b1 = UiKit.button(this, I18n.t("新局"), true, () -> newGame(true));
        TextView b2 = UiKit.button(this, I18n.t("悔棋"), false, this::undo);
        TextView b3 = UiKit.button(this, I18n.t("提示"), false, this::hint);
        TextView b4 = UiKit.button(this, I18n.t("认输"), false, this::resign);
        LinearLayout.LayoutParams q1 = new LinearLayout.LayoutParams(0, -2, 1);
        q1.rightMargin = dp(6);
        btns.addView(b1, q1);
        LinearLayout.LayoutParams q2 = new LinearLayout.LayoutParams(0, -2, 1);
        q2.rightMargin = dp(6);
        btns.addView(b2, q2);
        LinearLayout.LayoutParams q3 = new LinearLayout.LayoutParams(0, -2, 1);
        q3.rightMargin = dp(6);
        btns.addView(b3, q3);
        btns.addView(b4, new LinearLayout.LayoutParams(0, -2, 1));

        // 棋谱：默认一行，点开再铺
        LinearLayout logBox = new LinearLayout(this);
        logBox.setOrientation(LinearLayout.VERTICAL);
        logBox.setBackground(Tools.liquidGlassCard(this, 12));
        logBox.setPadding(dp(12), dp(7), dp(12), dp(7));
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-1, -2);
        lLp.topMargin = dp(8);
        root.addView(logBox, lLp);

        logHead = new TextView(this);
        logHead.setTextSize(12);
        logHead.setTextColor(Tools.subTextColor(this));
        logHead.setOnClickListener(v -> toggleLog());
        logBox.addView(logHead);

        ScrollView sv = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextSize(11.5f);
        logView.setTextColor(Tools.subTextColor(this));
        logView.setPadding(dp(1), dp(4), dp(1), dp(1));
        logView.setOnLongClickListener(v -> {
            copy(logText());
            return true;
        });
        sv.addView(logView);
        logBox.addView(sv, new LinearLayout.LayoutParams(-1, dp(96)));
        sv.setVisibility(View.GONE);
        logView.setTag(sv);

        setContentView(root);
        paintLevels();
    }

    private void paintLevels() {
        for (int i = 0; i < 3 && lvBtns[i] != null; i++) {
            boolean on = i == level;
            lvBtns[i].setBackground(chip(on));
            lvBtns[i].setTextColor(on ? 0xFF22190F : Tools.subTextColor(this));
            lvBtns[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            lvBtns[i].setAlpha(on ? 1f : 0.86f);
        }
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

    private String scoreText() {
        return I18n.t("战绩 ") + sp.getInt("wins", 0) + I18n.t(" 胜 ")
                + sp.getInt("losses", 0) + I18n.t(" 负 ")
                + sp.getInt("draws", 0) + I18n.t(" 和");
    }

    private void setStatus(String s) {
        statusText = s;
        if (status != null) status.setText(s);
    }

    private void paintStatus() {
        if (status != null) status.setText(statusText);
        if (sub == null) return;
        StringBuilder sb = new StringBuilder(scoreText());
        sb.append(" · ").append(I18n.t("第 ")).append((history.size() + 1) / 2).append(I18n.t(" 手"));
        if (!eatenByRed.isEmpty() || !eatenByBlack.isEmpty()) {
            sb.append(" · ").append(I18n.t("吃子 ")).append(eatenByRed.size())
                    .append(':').append(eatenByBlack.size());
        }
        if (!lastAiStat.isEmpty()) sb.append(" · ").append(lastAiStat);
        sub.setText(sb.toString());
    }

    private void toggleLog() {
        logOpen = !logOpen;
        Object sv = logView == null ? null : logView.getTag();
        if (sv instanceof View) ((View) sv).setVisibility(logOpen ? View.VISIBLE : View.GONE);
        paintLog();
    }

    private void paintLog() {
        if (logHead == null) return;
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (String s : log) {
            sb.append(i).append('.').append(s);
            sb.append(i % 2 == 0 ? '\n' : "    ");
            i++;
        }
        logView.setText(sb.toString());
        String lm = log.isEmpty() ? I18n.t("还没走") : log.get(log.size() - 1);
        logHead.setText((logOpen ? I18n.t("收起棋谱") : I18n.t("棋谱"))
                + " · " + log.size() + I18n.t(" 手 · 最后：") + lm
                + (logOpen ? "" : I18n.t("  ▾")));
        if (logOpen && logView.getParent() instanceof ScrollView) {
            final ScrollView s = (ScrollView) logView.getParent();
            s.post(() -> s.fullScroll(View.FOCUS_DOWN));
        }
    }

    private String logText() {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (String s : log) {
            sb.append(i).append('.').append(s);
            sb.append(i % 2 == 0 ? '\n' : "  ");
            i++;
        }
        sb.append('\n').append(I18n.t("难度 ")).append(lvName(level))
                .append(" · ").append(scoreText());
        return sb.toString();
    }

    private void copy(String t) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("xiangqi", t));
            toast(I18n.t("棋谱已复制"));
        } catch (Throwable e) {
            toast(I18n.t("复制失败"));
        }
    }

    // ---------------- 对局 ----------------

    private void newGame(boolean ask) {
        thinkGen++;
        thinking = false;
        ui.removeCallbacks(ticker);
        over = false;
        sel = -1;
        targets = new int[0];
        lastFrom = lastTo = -1;
        history.clear();
        log.clear();
        eatenByRed.clear();
        eatenByBlack.clear();
        recentHashes = new long[0];
        halfMove = 0;
        lastAiStat = "";
        game.reset();
        setStatus(I18n.t("红方先行 · 你先走"));
        paintStatus();
        paintLog();
        view.invalidate();
        if (ask) toast(I18n.t("新局开始"));
    }

    private void onBoardTap(int r, int c) {
        if (over) return;
        if (thinking) {
            toast(I18n.t("电脑正在算，点「悔棋」可以打断"));
            return;
        }
        if (game.side < 0) return;
        int p = r * 9 + c;
        if (sel >= 0) {
            if (p == sel) {
                sel = -1;
                targets = new int[0];
                view.invalidate();
                return;
            }
            int mv = sel << 7 | p;
            for (int t : targets) if (t == mv) { play(mv); return; }
        }
        int pc = game.b[p];
        if (pc != 0 && Xq.red(pc)) {
            sel = p;
            int[] buf = new int[200];
            int n = game.legal(1, buf);
            List<Integer> ts = new ArrayList<>();
            for (int i = 0; i < n; i++) if ((buf[i] >> 7) == p) ts.add(buf[i]);
            targets = new int[ts.size()];
            for (int i = 0; i < ts.size(); i++) targets[i] = ts.get(i);
            if (ts.isEmpty()) toast(I18n.t("这个子现在没处走"));
            view.invalidate();
        } else {
            sel = -1;
            targets = new int[0];
            view.invalidate();
        }
    }

    private void play(int mv) {
        int cap = game.b[mv & 127];
        String txt = game.moveText(mv);
        game.doMove(mv);
        history.add(mv);
        log.add(txt);
        if (cap != 0) eatenByRed.add(Xq.name(cap));
        halfMove = cap != 0 ? 0 : halfMove + 1;
        lastFrom = mv >> 7;
        lastTo = mv & 127;
        sel = -1;
        targets = new int[0];
        pushHash();
        paintLog();
        view.invalidate();
        buzz(false);
        afterMove();
    }

    private void pushHash() {
        long h = game.hash();
        long[] n = new long[Math.min(10, recentHashes.length + 1)];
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
            ui.removeCallbacks(ticker);
            thinking = false;
            boolean win = game.side < 0;
            bump(win ? "wins" : "losses");
            setStatus(win ? I18n.t("将死！你赢了 🎉") : I18n.t("你被将死了，这局输了"));
            paintStatus();
            buzz(true);
            toast(win ? I18n.t("赢了这局") : I18n.t("这局输了，点「新局」再来"));
            return;
        }
        if (halfMove >= 100) {
            over = true;
            thinking = false;
            bump("draws");
            setStatus(I18n.t("和棋（50 回合没吃子）"));
            paintStatus();
            return;
        }
        if (game.side < 0) {
            setStatus(check ? I18n.t("将军！电脑在想办法") : I18n.t("电脑思考中…"));
            paintStatus();
            think();
        } else {
            setStatus(check ? I18n.t("电脑将军了，快应一手") : I18n.t("轮到你走"));
            if (check) buzz(false);
            paintStatus();
        }
    }

    private void bump(String key) {
        sp.edit().putInt(key, sp.getInt(key, 0) + 1).apply();
    }

    private void buzz(boolean strong) {
        try {
            if (view != null) {
                view.performHapticFeedback(strong
                        ? HapticFeedbackConstants.LONG_PRESS
                        : HapticFeedbackConstants.VIRTUAL_KEY);
            }
        } catch (Throwable ignored) {}
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!thinking) return;
            long ms = System.currentTimeMillis() - thinkStart;
            setStatus(I18n.t("电脑思考中 ") + String.format(Locale.US, "%.1f", ms / 1000f) + "s");
            ui.postDelayed(this, 200);
        }
    };

    private void think() {
        thinking = true;
        final int gen = ++thinkGen;
        final Xq snap = game.copy();
        snap.recent = recentHashes;
        snap.moveNo = history.size();
        final int lv = level;
        thinkStart = System.currentTimeMillis();
        ui.post(ticker);
        new Thread(() -> {
            int mv;
            long t0 = System.currentTimeMillis();
            if (lv == LV_EASY) mv = snap.think(2, 300, 110);
            else if (lv == LV_MID) mv = snap.think(4, 900, 25);
            else mv = snap.think(18, 4200, 6);
            final int depth = snap.lastDepth;
            final long nodes = snap.lastNodes;
            final long ms = System.currentTimeMillis() - t0;
            final int best = mv;
            ui.post(() -> {
                if (gen != thinkGen) return;            // 期间点了新局/悔棋/认输
                thinking = false;
                ui.removeCallbacks(ticker);
                if (best == 0) {
                    over = true;
                    bump("wins");
                    setStatus(I18n.t("电脑没棋可走了，你赢了"));
                    paintStatus();
                    return;
                }
                int[] buf = new int[200];
                int n = game.legal(game.side, buf);
                boolean ok = false;
                for (int i = 0; i < n; i++) if (buf[i] == best) ok = true;
                if (!ok) {
                    setStatus(I18n.t("电脑这步算岔了，你来走"));
                    paintStatus();
                    view.invalidate();
                    return;
                }
                int cap = game.b[best & 127];
                String txt = game.moveText(best);
                game.doMove(best);
                history.add(best);
                log.add("●" + txt);
                if (cap != 0) eatenByBlack.add(Xq.name(cap));
                halfMove = cap != 0 ? 0 : halfMove + 1;
                lastFrom = best >> 7;
                lastTo = best & 127;
                pushHash();
                lastAiStat = (depth > 0 ? depth + I18n.t(" 层") : I18n.t("开局谱"))
                        + " · " + (nodes / 1000) + "k · " + ms + "ms";
                paintLog();
                paintStatus();
                view.invalidate();
                buzz(false);
                afterMove();
            });
        }, "xq-ai").start();
    }

    private void undo() {
        // 电脑正在算就打断，不用干等 4 秒
        if (thinking) {
            thinkGen++;
            thinking = false;
            ui.removeCallbacks(ticker);
        }
        if (history.size() < 1) {
            toast(I18n.t("还没走过棋"));
            return;
        }
        List<Integer> keep = new ArrayList<>(history);
        keep.remove(keep.size() - 1);
        // 退到「该自己走」的位置：若剩最后一步是电脑的，再退一步
        if (!keep.isEmpty() && keep.size() % 2 == 0) keep.remove(keep.size() - 1);
        int removed = history.size() - keep.size();
        replay(keep);
        toast(removed == 1 ? I18n.t("退了一步") : I18n.t("退了两步"));
    }

    private void resign() {
        if (over) {
            toast(I18n.t("这局已经结束了"));
            return;
        }
        thinkGen++;
        thinking = false;
        ui.removeCallbacks(ticker);
        over = true;
        bump("losses");
        setStatus(I18n.t("你认输了，这局算输"));
        paintStatus();
        toast(I18n.t("点「新局」再来"));
    }

    private void replay(List<Integer> keep) {
        game.reset();
        history.clear();
        log.clear();
        eatenByRed.clear();
        eatenByBlack.clear();
        recentHashes = new long[0];
        over = false;
        sel = -1;
        targets = new int[0];
        lastFrom = lastTo = -1;
        halfMove = 0;
        for (int mv : keep) {
            int cap = game.b[mv & 127];
            boolean redMover = game.side > 0;
            String txt = game.moveText(mv);
            game.doMove(mv);
            history.add(mv);
            log.add((redMover ? "" : "●") + txt);
            if (cap != 0) {
                if (redMover) eatenByRed.add(Xq.name(cap));
                else eatenByBlack.add(Xq.name(cap));
            }
            halfMove = cap != 0 ? 0 : halfMove + 1;
            lastFrom = mv >> 7;
            lastTo = mv & 127;
            pushHash();
        }
        paintLog();
        if (game.side < 0) {
            setStatus(I18n.t("电脑思考中…"));
            paintStatus();
            view.invalidate();
            think();
        } else {
            setStatus(I18n.t("轮到你走"));
            paintStatus();
            view.invalidate();
        }
    }

    private void hint() {
        if (thinking || over) {
            toast(I18n.t("现在不能提示"));
            return;
        }
        if (game.side < 0) {
            toast(I18n.t("等电脑走完"));
            return;
        }
        final Xq snap = game.copy();
        snap.moveNo = history.size();
        setStatus(I18n.t("正在想一步…"));
        paintStatus();
        new Thread(() -> {
            final int mv = snap.hint();
            ui.post(() -> {
                if (mv == 0) {
                    toast(I18n.t("没有可走的棋"));
                    setStatus(I18n.t("轮到你走"));
                    paintStatus();
                    return;
                }
                sel = mv >> 7;
                targets = new int[]{mv};
                view.invalidate();
                setStatus(I18n.t("提示：") + game.moveText(mv) + I18n.t("（点黄圈落子）"));
                paintStatus();
            });
        }, "xq-hint").start();
    }

    // ---------------- 棋盘 ----------------

    private class BoardView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Map<String, Bitmap> pieceCache = new HashMap<>();
        private float cell, ox, oy;
        private int cachedCell = 0;

        BoardView() {
            super(XiangqiActivity.this);
            setBackgroundColor(Color.TRANSPARENT);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = MeasureSpec.getSize(hSpec);
            float c = (w - dp(18)) / 9f;
            if (h > 0) c = Math.min(c, (h - dp(8)) / 10f);
            setMeasuredDimension(w, (int) (c * 10) + dp(8));
        }

        /** 一颗棋子的圆盘 + 双环 + 字，全部画进位图缓存，每帧只贴图 */
        private Bitmap pieceBmp(int cellPx, int pc) {
            String key = pc + "@" + cellPx;
            Bitmap bm = pieceCache.get(key);
            if (bm != null) return bm;
            int size = Math.max(8, (int) (cellPx * 0.94f));
            bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bm);
            float rad = size / 2f - 1.5f;
            float cx = size / 2f, cy = size / 2f;
            boolean isRed = Xq.red(pc);
            Paint a = new Paint(Paint.ANTI_ALIAS_FLAG);
            a.setColor(0x55000000);
            cv.drawCircle(cx + size * 0.03f, cy + size * 0.05f, rad, a);
            a.setShader(new RadialGradient(cx - rad * 0.32f, cy - rad * 0.36f, rad * 1.6f,
                    isRed ? 0xFFFDF5E4 : 0xFFF8F4EA,
                    isRed ? 0xFFE8D2AE : 0xFFE4D9C4, Shader.TileMode.CLAMP));
            cv.drawCircle(cx, cy, rad, a);
            a.setShader(null);
            a.setStyle(Paint.Style.STROKE);
            a.setStrokeWidth(size * 0.055f);
            a.setColor(isRed ? 0xFFB3261E : 0xFF24303F);
            cv.drawCircle(cx, cy, rad - size * 0.02f, a);
            a.setStrokeWidth(size * 0.022f);
            a.setColor(isRed ? 0x55B3261E : 0x4424303F);
            cv.drawCircle(cx, cy, rad * 0.82f, a);
            a.setStyle(Paint.Style.FILL);
            a.setTextAlign(Paint.Align.CENTER);
            a.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
            a.setTextSize(size * 0.52f);
            a.setColor(isRed ? 0xFFA31E17 : 0xFF1B2530);
            Paint.FontMetrics fm = a.getFontMetrics();
            cv.drawText(Xq.name(pc), cx, cy - (fm.ascent + fm.descent) / 2f, a);
            pieceCache.put(key, bm);
            return bm;
        }

        @Override
        protected void onDraw(Canvas cv) {
            int W = getWidth(), H = getHeight();
            if (W <= 0 || H <= 0) return;
            cell = Math.min((W - dp(18)) / 9f, (H - dp(8)) / 10f);
            ox = (W - cell * 8) / 2f;
            oy = (H - cell * 9) / 2f;
            int cellPx = Math.round(cell);
            if (cellPx != cachedCell) { cachedCell = cellPx; pieceCache.clear(); }

            // 盘面
            RectF bg = new RectF(ox - cell * 0.6f, oy - cell * 0.6f,
                    ox + cell * 8 + cell * 0.6f, oy + cell * 9 + cell * 0.6f);
            p.setShader(new LinearGradient(bg.left, bg.top, bg.right, bg.bottom,
                    0xFF241B14, 0xFF3D2E1E, Shader.TileMode.CLAMP));
            cv.drawRoundRect(bg, cell * 0.26f, cell * 0.26f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.3f));
            p.setColor(0x66F6E9CE);
            cv.drawRoundRect(bg, cell * 0.26f, cell * 0.26f, p);
            p.setStyle(Paint.Style.FILL);

            // 格线
            p.setStrokeWidth(Math.max(1f, dp(0.85f)));
            p.setColor(0x77EAD9BA);
            for (int r = 0; r < 10; r++) {
                float y = oy + r * cell;
                cv.drawLine(ox, y, ox + 8 * cell, y, p);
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
            p.setColor(0x55EAD9BA);
            cv.drawLine(ox + 3 * cell, oy, ox + 5 * cell, oy + 2 * cell, p);
            cv.drawLine(ox + 5 * cell, oy, ox + 3 * cell, oy + 2 * cell, p);
            cv.drawLine(ox + 3 * cell, oy + 7 * cell, ox + 5 * cell, oy + 9 * cell, p);
            cv.drawLine(ox + 5 * cell, oy + 7 * cell, ox + 3 * cell, oy + 9 * cell, p);

            // 炮位兵位的小折角
            p.setColor(0x66EAD9BA);
            p.setStrokeWidth(Math.max(1f, dp(0.9f)));
            mark(cv, 2, 1);
            mark(cv, 2, 7);
            mark(cv, 7, 1);
            mark(cv, 7, 7);
            for (int c = 0; c <= 8; c += 2) {
                mark(cv, 3, c);
                mark(cv, 6, c);
            }

            // 楚河汉界
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(cell * 0.46f);
            p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));
            p.setColor(0x88EAD9BA);
            float my = oy + 4.5f * cell + cell * 0.17f;
            cv.drawText("楚河", ox + 1.9f * cell, my, p);
            cv.drawText("汉界", ox + 6.1f * cell, my, p);
            p.setTypeface(Typeface.DEFAULT);

            // 上一步的两端
            if (lastFrom >= 0 && lastFrom < 90) soft(cv, lastFrom % 9, lastFrom / 9, 0x33F5C451);
            if (lastTo >= 0 && lastTo < 90) soft(cv, lastTo % 9, lastTo / 9, 0x55F5C451);

            // 棋子
            for (int r = 0; r < 10; r++) {
                for (int c = 0; c < 9; c++) {
                    int pc = game.b[r * 9 + c];
                    if (pc == 0) continue;
                    Bitmap bm = pieceBmp(cellPx, pc);
                    cv.drawBitmap(bm, ox + c * cell - bm.getWidth() / 2f,
                            oy + r * cell - bm.getHeight() / 2f, p);
                }
            }

            // 选中光晕
            if (sel >= 0 && sel < 90) {
                float x = ox + (sel % 9) * cell, y = oy + (sel / 9) * cell;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(3.2f));
                p.setColor(0xFFF5C451);
                cv.drawCircle(x, y, cell * 0.46f, p);
                p.setStrokeWidth(dp(0.9f));
                p.setColor(0x55F5C451);
                cv.drawCircle(x, y, cell * 0.53f, p);
                p.setStyle(Paint.Style.FILL);
            }

            // 可走点
            for (int mv : targets) {
                int to = mv & 127;
                if (to < 0 || to >= 90) continue;
                float x = ox + (to % 9) * cell, y = oy + (to / 9) * cell;
                if (game.b[to] != 0) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2.6f));
                    p.setColor(0xEEF5C451);
                    cv.drawCircle(x, y, cell * 0.47f, p);
                    p.setStyle(Paint.Style.FILL);
                } else {
                    p.setColor(0xCCF5C451);
                    cv.drawCircle(x, y, cell * 0.12f, p);
                }
            }
        }

        private void soft(Canvas cv, int c, int r, int color) {
            RectF f = new RectF(ox + c * cell - cell * 0.42f, oy + r * cell - cell * 0.42f,
                    ox + c * cell + cell * 0.42f, oy + r * cell + cell * 0.42f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            cv.drawRoundRect(f, cell * 0.2f, cell * 0.2f, p);
        }

        private void mark(Canvas cv, int r, int c) {
            float x = ox + c * cell, y = oy + r * cell;
            float g = cell * 0.12f, L = cell * 0.11f;
            for (int sx = -1; sx <= 1; sx += 2) {
                if (c == 0 && sx < 0) continue;
                if (c == 8 && sx > 0) continue;
                for (int sy = -1; sy <= 1; sy += 2) {
                    float bx = x + sx * g, by = y + sy * g;
                    cv.drawLine(bx, by, bx + sx * L, by, p);
                    cv.drawLine(bx, by, bx, by + sy * L, p);
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() != MotionEvent.ACTION_DOWN) return true;
            if (cell <= 0) return true;
            int c = Math.round((e.getX() - ox) / cell);
            int r = Math.round((e.getY() - oy) / cell);
            if (r < 0 || r > 9 || c < 0 || c > 8) return true;
            float dx = e.getX() - (ox + c * cell), dy = e.getY() - (oy + r * cell);
            if (game.b[r * 9 + c] == 0 && Math.hypot(dx, dy) > cell * 0.5f) return true;
            onBoardTap(r, c);
            return true;
        }
    }
}
