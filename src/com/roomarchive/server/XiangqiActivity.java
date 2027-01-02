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
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.animation.AnimatorListenerAdapter;
import android.view.animation.DecelerateInterpolator;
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
 * 5.6.119：中国象棋（人机 · 三档）。
 *
 * 照着你说的三句话改：
 *  1. 「界面一坨一坨、AI 感重」→ 拆掉玻璃卡片、徽章、大圆角堆叠：标题一行、难度三颗素色胶囊、
 *     棋盘吃掉全部空白、状态一行裸文字、棋谱一条细字，按钮只有描边和一颗朱砂实心。
 *  2. 「棋色太浅」→ 棋盘换深胡桃木（#241708 / #6B4724 带木纹），棋子改不透明暖白实心，
 *     红方朱砂 #B01206、黑方墨 #12181F，外环加粗、投深影，深底上跳出来。
 *  3. 「下棋动画全没有」→ 落子从起点滑到终点（170ms 减速）并轻微回弹，被吃的子原地缩小淡出，
 *     上一步落点画细角框，思路提示落点闪一圈。
 */
public class XiangqiActivity extends BaseActivity {

    private static final String PREF = "ik_xiangqi";
    private static final int LV_EASY = 0, LV_MID = 1, LV_HARD = 2;

    private static final int C_RED = 0xFFB01206;
    private static final int C_BLACK = 0xFF12181F;
    private static final int C_ACCENT = 0xFF8C1105;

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

    // ---------------- 界面：能省就省 ----------------

    private GradientDrawable box(int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radius));
        if (fill != 0) g.setColor(fill);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgDrawable(this));
        root.setPadding(dp(14), dp(8), dp(14), dp(8));

        // 一行标题：返回 + 名字 +（右侧）战绩
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹ " + I18n.t("返回"));
        back.setTextSize(14);
        back.setTextColor(0xFFB9C2CE);
        back.setPadding(0, dp(8), dp(10), dp(8));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(I18n.t("中国象棋"));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        sub = new TextView(this);
        sub.setTextSize(11);
        sub.setTextColor(0xFF8A94A2);
        sub.setGravity(Gravity.RIGHT);
        sub.setPadding(dp(8), dp(8), 0, dp(8));
        sub.setOnClickListener(v -> toast(scoreText()));
        bar.addView(sub);
        root.addView(bar);

        // 难度：素胶囊，选中朱砂实心
        LinearLayout lvRow = new LinearLayout(this);
        lvRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(lvRow);
        String[] names = {"初等", "中等", "高等"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(I18n.t(names[i]));
            t.setTextSize(12);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(4), dp(7), dp(4), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.rightMargin = i < 2 ? dp(6) : 0;
            lvRow.addView(t, lp);
            t.setOnClickListener(v -> setLevel(idx));
            lvBtns[i] = t;
        }

        // 棋盘
        FrameLayout wrap = new FrameLayout(this);
        view = new BoardView();
        wrap.addView(view, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, 0, 1);
        wlp.topMargin = dp(8);
        root.addView(wrap, wlp);

        status = new TextView(this);
        status.setTextSize(13.5f);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setTextColor(Tools.textColor(this));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, -2);
        stLp.topMargin = dp(6);
        root.addView(status, stLp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(-1, -2);
        fLp.topMargin = dp(8);
        root.addView(foot, fLp);
        TextView b1 = plain(I18n.t("新局"), true, () -> newGame(true));
        TextView b2 = plain(I18n.t("悔棋"), false, this::undo);
        TextView b3 = plain(I18n.t("提示"), false, this::hint);
        TextView b4 = plain(I18n.t("认输"), false, this::resign);
        LinearLayout.LayoutParams q1 = new LinearLayout.LayoutParams(0, -2, 1);
        q1.rightMargin = dp(6);
        foot.addView(b1, q1);
        LinearLayout.LayoutParams q2 = new LinearLayout.LayoutParams(0, -2, 1);
        q2.rightMargin = dp(6);
        foot.addView(b2, q2);
        LinearLayout.LayoutParams q3 = new LinearLayout.LayoutParams(0, -2, 1);
        q3.rightMargin = dp(6);
        foot.addView(b3, q3);
        foot.addView(b4, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout logBox = new LinearLayout(this);
        logBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-1, -2);
        lLp.topMargin = dp(6);
        root.addView(logBox, lLp);

        logHead = new TextView(this);
        logHead.setTextSize(11.5f);
        logHead.setTextColor(0xFF8A94A2);
        logHead.setPadding(0, dp(6), 0, dp(2));
        logHead.setOnClickListener(v -> toggleLog());
        logBox.addView(logHead);

        ScrollView sv = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextSize(11.5f);
        logView.setTextColor(0xFF9AA4B2);
        logView.setOnLongClickListener(v -> {
            copy(logText());
            return true;
        });
        sv.addView(logView);
        logBox.addView(sv, new LinearLayout.LayoutParams(-1, dp(86)));
        sv.setVisibility(View.GONE);
        logView.setTag(sv);

        setContentView(root);
        paintLevels();
    }

    private TextView plain(String text, boolean main, Runnable run) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(9), 0, dp(9));
        t.setBackground(main ? box(C_ACCENT, 0, 8) : box(0x14FFFFFF, 0x33FFFFFF, 8));
        t.setTextColor(main ? 0xFFFFFFFF : 0xFFD5DCE6);
        t.setOnClickListener(v -> run.run());
        return t;
    }

    private void paintLevels() {
        for (int i = 0; i < 3 && lvBtns[i] != null; i++) {
            boolean on = i == level;
            lvBtns[i].setBackground(on ? box(C_ACCENT, 0, 8) : box(0x10FFFFFF, 0x28FFFFFF, 8));
            lvBtns[i].setTextColor(on ? 0xFFFFFFFF : 0xFFB9C2CE);
            lvBtns[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private String lvName(int l) {
        return l == LV_EASY ? I18n.t("初等") : l == LV_MID ? I18n.t("中等") : I18n.t("高等");
    }

    private void setLevel(int l) {
        level = l;
        sp.edit().putInt("level", l).apply();
        paintLevels();
        toast(I18n.t("难度：") + lvName(l));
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
        String st = sp.getInt("wins", 0) + I18n.t(" 胜 ") + sp.getInt("losses", 0)
                + I18n.t(" 负 ") + sp.getInt("draws", 0) + I18n.t(" 和");
        if (!lastAiStat.isEmpty()) st = st + " · " + lastAiStat;
        sub.setText(st);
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
                + " · " + log.size() + I18n.t(" 手 · 最后：") + lm);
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
        sb.append('\n').append(I18n.t("难度 ")).append(lvName(level)).append(" · ").append(scoreText());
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
        view.clearAnim();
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
            buzz(false);
            view.invalidate();
        } else {
            sel = -1;
            targets = new int[0];
            view.invalidate();
        }
    }

    private void play(int mv) {
        int from = mv >> 7, to = mv & 127;
        int capPc = game.b[to];
        String txt = game.moveText(mv);
        game.doMove(mv);
        history.add(mv);
        log.add(txt);
        if (capPc != 0) eatenByRed.add(Xq.name(capPc));
        halfMove = capPc != 0 ? 0 : halfMove + 1;
        lastFrom = from;
        lastTo = to;
        sel = -1;
        targets = new int[0];
        pushHash();
        paintLog();
        view.animateMove(from, to, capPc);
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
            setStatus(win ? I18n.t("将死！你赢了") : I18n.t("你被将死了，这局输了"));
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
                if (gen != thinkGen) return;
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
                int from = best >> 7, to = best & 127;
                int capPc = game.b[to];
                String txt = game.moveText(best);
                game.doMove(best);
                history.add(best);
                log.add("●" + txt);
                if (capPc != 0) eatenByBlack.add(Xq.name(capPc));
                halfMove = capPc != 0 ? 0 : halfMove + 1;
                lastFrom = from;
                lastTo = to;
                pushHash();
                lastAiStat = (depth > 0 ? depth + I18n.t(" 层") : I18n.t("开局谱"))
                        + " · " + (nodes / 1000) + "k · " + ms + "ms";
                paintLog();
                paintStatus();
                view.animateMove(from, to, capPc);
                buzz(false);
                afterMove();
            });
        }, "xq-ai").start();
    }

    private void undo() {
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
        view.clearAnim();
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
                view.setHint(mv);
                view.invalidate();
                setStatus(I18n.t("提示：") + game.moveText(mv));
                paintStatus();
            });
        }, "xq-hint").start();
    }

    // ---------------- 棋盘 ----------------

    private class BoardView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Map<String, Bitmap> cache = new HashMap<>();
        private final Map<String, Bitmap> boardCache = new HashMap<>();
        private float cell, ox, oy;
        private int cachedCell = 0;

        private int aFrom = -1, aTo = -1, aCap = 0;
        private float aT = 1f, aCapA = 0f;
        private int hintTo = -1;
        private android.animation.ValueAnimator anim;

        BoardView() {
            super(XiangqiActivity.this);
            setBackgroundColor(Color.TRANSPARENT);
        }

        void clearAnim() {
            if (anim != null) anim.cancel();
            anim = null;
            aFrom = aTo = -1;
            aCap = 0;
            aT = 1f;
            aCapA = 0f;
            hintTo = -1;
        }

        void setHint(int mv) { hintTo = mv & 127; }

        /** 棋子从 from 滑到 to；如果这一格原本有子（capPc），让它原地缩小淡出 */
        void animateMove(int from, int to, int capPc) {
            if (anim != null) anim.cancel();
            aFrom = from;
            aTo = to;
            aCap = capPc;
            aT = 0f;
            aCapA = capPc != 0 ? 1f : 0f;
            anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(170);
            anim.setInterpolator(new DecelerateInterpolator(1.7f));
            anim.addUpdateListener(a -> {
                aT = (float) a.getAnimatedValue();
                if (aCap != 0) aCapA = Math.max(0f, 1f - aT * 1.7f);
                invalidate();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator a) {
                    aFrom = aTo = -1;
                    aCap = 0;
                    aT = 1f;
                    aCapA = 0f;
                    invalidate();
                }
            });
            anim.start();
            invalidate();
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = MeasureSpec.getSize(hSpec);
            float c = (w - dp(16)) / 9f;
            if (h > 0) c = Math.min(c, (h - dp(6)) / 10f);
            setMeasuredDimension(w, (int) (c * 10) + dp(6));
        }

        /** 棋子：暖白实心 + 深环 + 朱砂/墨字，深木上跳得出来 */
        private Bitmap piece(int cellPx, int pc) {
            String key = pc + "@" + cellPx;
            Bitmap bm = cache.get(key);
            if (bm != null) return bm;
            int size = Math.max(10, (int) (cellPx * 0.92f));
            bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bm);
            boolean isRed = Xq.red(pc);
            float cx = size / 2f, cy = size / 2f, rad = size / 2f - size * 0.06f;
            Paint a = new Paint(Paint.ANTI_ALIAS_FLAG);
            a.setColor(0x77000000);
            cv.drawCircle(cx + size * 0.035f, cy + size * 0.055f, rad, a);
            a.setShader(new RadialGradient(cx - rad * 0.35f, cy - rad * 0.4f, rad * 1.55f,
                    0xFFFFF7E8, 0xFFE6CB9E, Shader.TileMode.CLAMP));
            cv.drawCircle(cx, cy, rad, a);
            a.setShader(null);
            a.setStyle(Paint.Style.STROKE);
            a.setStrokeWidth(size * 0.075f);
            a.setColor(isRed ? C_RED : C_BLACK);
            cv.drawCircle(cx, cy, rad - size * 0.025f, a);
            a.setStrokeWidth(size * 0.018f);
            a.setColor(isRed ? 0x66B01206 : 0x5512181F);
            cv.drawCircle(cx, cy, rad * 0.80f, a);
            a.setStyle(Paint.Style.FILL);
            a.setTextAlign(Paint.Align.CENTER);
            a.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
            a.setTextSize(size * 0.55f);
            a.setColor(isRed ? C_RED : C_BLACK);
            Paint.FontMetrics fm = a.getFontMetrics();
            cv.drawText(Xq.name(pc), cx, cy - (fm.ascent + fm.descent) / 2f, a);
            cache.put(key, bm);
            return bm;
        }

        private Bitmap boardBmp(int w, int h, int cellPx) {
            String key = w + "x" + h + "@" + cellPx;
            Bitmap bm = boardCache.get(key);
            if (bm != null) return bm;
            bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            drawBoard(new Canvas(bm));
            boardCache.put(key, bm);
            return bm;
        }

        private void drawBoard(Canvas cv) {
            float c = cell;
            RectF bg = new RectF(ox - c * 0.62f, oy - c * 0.62f,
                    ox + c * 8 + c * 0.62f, oy + c * 9 + c * 0.62f);
            p.setShader(new LinearGradient(bg.left, bg.top, bg.right, bg.bottom,
                    0xFF1E1206, 0xFF3B2715, Shader.TileMode.CLAMP));
            cv.drawRoundRect(bg, c * 0.22f, c * 0.22f, p);
            p.setShader(null);

            RectF in = new RectF(bg.left + c * 0.18f, bg.top + c * 0.18f,
                    bg.right - c * 0.18f, bg.bottom - c * 0.18f);
            p.setShader(new LinearGradient(in.left, in.top, in.right, in.bottom,
                    0xFF74501F, 0xFF5A3A18, Shader.TileMode.CLAMP));
            cv.drawRoundRect(in, c * 0.12f, c * 0.12f, p);
            p.setShader(null);

            // 木纹
            p.setStrokeWidth(1f);
            p.setColor(0x10000000);
            for (float y = in.top + 5; y < in.bottom; y += 7) {
                cv.drawLine(in.left, y, in.right, y + 2.5f, p);
            }

            // 格线
            p.setStrokeWidth(Math.max(1f, dp(1.0f)));
            p.setColor(0xB3E8D0A4);
            for (int r = 0; r < 10; r++) {
                float y = oy + r * c;
                cv.drawLine(ox, y, ox + 8 * c, y, p);
            }
            for (int col = 0; col < 9; col++) {
                float x = ox + col * c;
                if (col == 0 || col == 8) cv.drawLine(x, oy, x, oy + 9 * c, p);
                else {
                    cv.drawLine(x, oy, x, oy + 4 * c, p);
                    cv.drawLine(x, oy + 5 * c, x, oy + 9 * c, p);
                }
            }
            // 外框双线
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2f));
            p.setColor(0xCCD9BF92);
            cv.drawRect(new RectF(ox - c * 0.3f, oy - c * 0.3f,
                    ox + c * 8 + c * 0.3f, oy + c * 9 + c * 0.3f), p);
            p.setStyle(Paint.Style.FILL);

            // 九宫
            p.setStrokeWidth(Math.max(1f, dp(1.0f)));
            cv.drawLine(ox + 3 * c, oy, ox + 5 * c, oy + 2 * c, p);
            cv.drawLine(ox + 5 * c, oy, ox + 3 * c, oy + 2 * c, p);
            cv.drawLine(ox + 3 * c, oy + 7 * c, ox + 5 * c, oy + 9 * c, p);
            cv.drawLine(ox + 5 * c, oy + 7 * c, ox + 3 * c, oy + 9 * c, p);

            mark(cv, 2, 1);
            mark(cv, 2, 7);
            mark(cv, 7, 1);
            mark(cv, 7, 7);
            for (int col = 0; col <= 8; col += 2) {
                mark(cv, 3, col);
                mark(cv, 6, col);
            }

            // 楚河汉界
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
            p.setTextSize(c * 0.48f);
            p.setColor(0xB3E8D0A4);
            float my = oy + 4.5f * c + c * 0.18f;
            cv.drawText("楚河", ox + 1.9f * c, my, p);
            cv.drawText("汉界", ox + 6.1f * c, my, p);
            p.setTypeface(Typeface.DEFAULT);
        }

        private void mark(Canvas cv, int r, int col) {
            float x = ox + col * cell, y = oy + r * cell;
            float g = cell * 0.11f, L = cell * 0.12f;
            for (int sx = -1; sx <= 1; sx += 2) {
                if (col == 0 && sx < 0) continue;
                if (col == 8 && sx > 0) continue;
                for (int sy = -1; sy <= 1; sy += 2) {
                    float bx = x + sx * g, by = y + sy * g;
                    cv.drawLine(bx, by, bx + sx * L, by, p);
                    cv.drawLine(bx, by, bx, by + sy * L, p);
                }
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            int W = getWidth(), H = getHeight();
            if (W <= 0 || H <= 0) return;
            cell = Math.min((W - dp(16)) / 9f, (H - dp(6)) / 10f);
            ox = (W - cell * 8) / 2f;
            oy = (H - cell * 9) / 2f;
            int cellPx = Math.round(cell);
            if (cellPx != cachedCell) {
                cachedCell = cellPx;
                cache.clear();
                boardCache.clear();
            }
            cv.drawBitmap(boardBmp(W, H, cellPx), 0, 0, null);

            // 上一步：细角框
            if (lastFrom >= 0 && lastFrom < 90) corner(cv, lastFrom % 9, lastFrom / 9, 0x55F0D9A8);
            if (lastTo >= 0 && lastTo < 90) corner(cv, lastTo % 9, lastTo / 9, 0xAAF0D9A8);

            // 提示落点
            if (hintTo >= 0 && hintTo < 90) {
                float x = ox + (hintTo % 9) * cell, y = oy + (hintTo / 9) * cell;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2.4f));
                p.setColor(0xE6FFD25E);
                cv.drawCircle(x, y, cell * 0.46f, p);
                p.setStyle(Paint.Style.FILL);
            }

            // 棋子（正在滑的那颗跳过）
            for (int r = 0; r < 10; r++) {
                for (int col = 0; col < 9; col++) {
                    int idx = r * 9 + col;
                    if (aFrom >= 0 && idx == aTo) continue;
                    int pc = game.b[idx];
                    if (pc == 0) continue;
                    drawPiece(cv, pc, ox + col * cell, oy + r * cell, 1f, 1f, cellPx);
                }
            }

            // 被吃的子：原地缩小 + 淡出
            if (aCap != 0 && aCapA > 0f && aTo >= 0) {
                drawPiece(cv, aCap, ox + (aTo % 9) * cell, oy + (aTo / 9) * cell,
                        0.6f + 0.4f * aCapA, aCapA, cellPx);
            }

            // 落子滑动 + 到位回弹
            if (aFrom >= 0 && aTo >= 0) {
                int pcTo = game.b[aTo];
                float fx = ox + (aFrom % 9) * cell, fy = oy + (aFrom / 9) * cell;
                float tx = ox + (aTo % 9) * cell, ty = oy + (aTo / 9) * cell;
                float x = fx + (tx - fx) * aT;
                float y = fy + (ty - fy) * aT;
                float s = aT > 0.75f ? 1f + 0.09f * (float) Math.sin(Math.PI * (1f - aT) / 0.25f) : 1f;
                if (pcTo != 0) drawPiece(cv, pcTo, x, y, s, 1f, cellPx);
            }

            // 选中：朱砂圈
            if (sel >= 0 && sel < 90) {
                float x = ox + (sel % 9) * cell, y = oy + (sel / 9) * cell;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(3f));
                p.setColor(0xFFE2452F);
                cv.drawCircle(x, y, cell * 0.47f, p);
                p.setStyle(Paint.Style.FILL);
            }

            // 可走点
            for (int mv : targets) {
                int to = mv & 127;
                if (to < 0 || to >= 90) continue;
                float x = ox + (to % 9) * cell, y = oy + (to / 9) * cell;
                if (game.b[to] != 0) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2.2f));
                    p.setColor(0xCCE2452F);
                    cv.drawCircle(x, y, cell * 0.47f, p);
                    p.setStyle(Paint.Style.FILL);
                } else {
                    p.setColor(0xFFE2452F);
                    cv.drawCircle(x, y, cell * 0.085f, p);
                }
            }
        }

        private void drawPiece(Canvas cv, int pc, float x, float y, float scale, float alpha, int cellPx) {
            Bitmap bm = piece(cellPx, pc);
            if (scale == 1f && alpha == 1f) {
                cv.drawBitmap(bm, x - bm.getWidth() / 2f, y - bm.getHeight() / 2f, p);
                return;
            }
            int w = (int) (bm.getWidth() * scale), h = (int) (bm.getHeight() * scale);
            int old = p.getAlpha();
            p.setAlpha((int) (255 * alpha));
            cv.drawBitmap(bm, null, new RectF(x - w / 2f, y - h / 2f, x + w / 2f, y + h / 2f), p);
            p.setAlpha(old);
        }

        private void corner(Canvas cv, int col, int r, int color) {
            float x = ox + col * cell, y = oy + r * cell;
            float g = cell * 0.44f, L = cell * 0.12f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.6f));
            p.setColor(color);
            Path pa = new Path();
            for (int sx = -1; sx <= 1; sx += 2) {
                for (int sy = -1; sy <= 1; sy += 2) {
                    float cx = x + sx * g, cy = y + sy * g;
                    pa.moveTo(cx, cy - sy * L);
                    pa.lineTo(cx, cy);
                    pa.lineTo(cx - sx * L, cy);
                }
            }
            cv.drawPath(pa, p);
            p.setStyle(Paint.Style.FILL);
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
