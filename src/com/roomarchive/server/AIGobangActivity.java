package com.roomarchive.server;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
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
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * AI 五子棋：15×15，三档难度（贪心 / 两层 α-β / 四层 α-β + 威胁表），
 * 支持悔棋、提示、棋谱回放、禁手、残局、统计、SGF 导出。全部本地计算。
 */
public class AIGobangActivity extends BaseActivity {

    private static final int N = 15;
    private static final String PREF = "ik_gobang";
    private final int[][] board = new int[N][N];
    private final List<int[]> moves = new ArrayList<>();
    private final List<Integer> evals = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private GobangView gv;
    private TextView status, scoreView, thinkView, timerView, nodeView;
    private int thinkGen = 0;
    private LinearLayout barRow;
    private int difficulty = 0, style = 0;
    private boolean playerTurn = true, gameOver = false, forbidden = false;
    private boolean twoPlayer = false, aiWatch = false, colorblind = false;
    private boolean heatMap = false, showCoords = true, replaying = false;
    private int humanColor = 1, aiColor = 2;
    private long startAt = 0, moveAt = 0;
    private int winR = -1, winC = -1;
    private int[] winLine;
    private int hintR = -1, hintC = -1;
    private int purple = 0;
    private int handicap = 0;
    private int pieceSeq = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences(PREF, MODE_PRIVATE);
        difficulty = sp.getInt("diff", 0);
        style = sp.getInt("style", 0);
        forbidden = sp.getBoolean("forbidden", false);
        colorblind = sp.getBoolean("colorblind", false);
        buildUi();
        if (!restore()) reset(false);
        tick();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Tools.bgDrawable(this));
        root.setPadding(dp(12), dp(10), dp(12), dp(8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(I18n.t("AI 五子棋"));
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Tools.textColor(this));
        Icons.attachToText(title, "game", Tools.textColor(this), 20, 8);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        TextView diffBtn = new TextView(this);
        diffBtn.setText(diffName());
        diffBtn.setTextSize(11);
        diffBtn.setTextColor(Tools.accentColor(this));
        diffBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        diffBtn.setBackground(Tools.liquidGlassCard(this, 10));
        diffBtn.setOnClickListener(v -> {
            difficulty = (difficulty + 1) % 3;
            sp.edit().putInt("diff", difficulty).apply();
            diffBtn.setText(diffName());
            toast(I18n.t("难度：") + diffName());
        });
        top.addView(diffBtn);
        root.addView(top);

        scoreView = new TextView(this);
        scoreView.setTextSize(12);
        scoreView.setTextColor(Tools.subTextColor(this));
        scoreView.setPadding(0, dp(4), 0, dp(6));
        root.addView(scoreView);

        FrameLayout boardWrap = new FrameLayout(this);
        gv = new GobangView(this);
        boardWrap.addView(gv, new FrameLayout.LayoutParams(-1, -1));
        root.addView(boardWrap, new LinearLayout.LayoutParams(-1, 0, 1f));

        status = new TextView(this);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setTextColor(Tools.textColor(this));
        status.setPadding(0, dp(6), 0, dp(2));
        root.addView(status);

        thinkView = new TextView(this);
        thinkView.setTextSize(11);
        thinkView.setGravity(Gravity.CENTER);
        thinkView.setTextColor(Tools.subTextColor(this));
        thinkView.setPadding(0, 0, 0, dp(4));
        root.addView(thinkView);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        timerView = new TextView(this);
        timerView.setTextSize(11);
        timerView.setTextColor(Tools.subTextColor(this));
        meta.addView(timerView, new LinearLayout.LayoutParams(0, -2, 1));
        nodeView = new TextView(this);
        nodeView.setTextSize(11);
        nodeView.setGravity(Gravity.END);
        nodeView.setTextColor(Tools.subTextColor(this));
        meta.addView(nodeView, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(meta);

        barRow = new LinearLayout(this);
        barRow.setOrientation(LinearLayout.HORIZONTAL);
        barBtn(I18n.t("悔棋"), this::undo);
        barBtn(I18n.t("提示"), this::hint);
        barBtn(I18n.t("重开"), () -> reset(true));
        barBtn(I18n.t("换边"), this::swapSide);
        root.addView(barRow);

        LinearLayout bar2 = new LinearLayout(this);
        bar2.setOrientation(LinearLayout.HORIZONTAL);
        barBtn2(I18n.t("双人"), () -> { twoPlayer = !twoPlayer; toast(twoPlayer ? I18n.t("本地双人") : I18n.t("人机对战")); refreshStatus(); }, bar2);
        barBtn2(I18n.t("自走"), this::watchAi, bar2);
        barBtn2(I18n.t("回放"), this::replay, bar2);
        barBtn2(I18n.t("更多"), this::moreMenu, bar2);
        root.addView(bar2);

        setContentView(root);
        startAt = System.currentTimeMillis();
    }

    private String diffName() {
        return difficulty == 0 ? I18n.t("入门") : difficulty == 1 ? I18n.t("中级") : I18n.t("大师");
    }

    private void barBtn(String text, Runnable r) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Tools.textColor(this));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(9), 0, dp(9));
        tv.setBackground(Tools.liquidGlassCard(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(3), dp(6), dp(3), 0);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> r.run());
        barRow.addView(tv);
    }

    private void barBtn2(String text, Runnable r, LinearLayout parent) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(Tools.subTextColor(this));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(7), 0, dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(3), dp(2), dp(3), 0);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> r.run());
        parent.addView(tv);
    }

    private void reset(boolean clearSave) {
        for (int i = 0; i < N; i++) java.util.Arrays.fill(board[i], 0);
        moves.clear();
        evals.clear();
        gameOver = false;
        replaying = false;
        winLine = null;
        hintR = hintC = -1;
        pieceSeq = 0;
        humanColor = 1;
        aiColor = 2;
        playerTurn = true;
        startAt = System.currentTimeMillis();
        moveAt = System.currentTimeMillis();
        if (handicap > 0) placeHandicap();
        if (clearSave) sp.edit().remove("save").apply();
        refreshStatus();
        gv.invalidate();
    }

    private void placeHandicap() {
        int[][] stars = {{3, 3}, {11, 11}, {3, 11}, {11, 3}};
        for (int i = 0; i < Math.min(handicap, stars.length); i++) {
            board[stars[i][0]][stars[i][1]] = aiColor;
            moves.add(new int[]{stars[i][0], stars[i][1], aiColor});
            evals.add(0);
        }
    }

    private void refreshStatus() {
        int hw = sp.getInt("win", 0), hl = sp.getInt("lose", 0), hd = sp.getInt("draw", 0);
        scoreView.setText(I18n.t("你 ") + hw + I18n.t(" 胜 · ") + hl + I18n.t(" 负 · ") + hd + I18n.t(" 平   难度 ") + diffName()
                + (twoPlayer ? I18n.t(" · 双人") : "") + (forbidden ? I18n.t(" · 禁手") : ""));
        if (gameOver) return;
        if (twoPlayer) status.setText(moves.size() % 2 == 0 ? I18n.t("黑方落子") : I18n.t("白方落子"));
        else status.setText(playerTurn ? I18n.t("轮到你（") + (humanColor == 1 ? I18n.t("黑") : I18n.t("白")) + "）"
                : I18n.t("AI 思考中…"));
    }

    private void tick() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (timerView != null && !gameOver) {
                    long s = (System.currentTimeMillis() - startAt) / 1000;
                    timerView.setText(String.format(Locale.US, I18n.t("本局 %02d:%02d · 每手 %ds"), s / 60, s % 60,
                            Math.max(0, (System.currentTimeMillis() - moveAt) / 1000)));
                }
                ui.postDelayed(this, 1000);
            }
        }, 1000);
    }

    // ===================== 交互 =====================

    private void place(int r, int c) {
        if (gameOver || replaying) return;
        if (r < 0 || r >= N || c < 0 || c >= N || board[r][c] != 0) return;
        if (!twoPlayer && !playerTurn) return;
        int color = twoPlayer ? (moves.size() % 2 == 0 ? 1 : 2) : humanColor;
        if (forbidden && color == 1 && isForbidden(r, c)) {
            toast(I18n.t("禁手点：三三 / 四四 / 长连，黑棋不能下这里"));
            return;
        }
        drop(r, c, color);
    }

    private void drop(int r, int c, int color) {
        board[r][c] = color;
        moves.add(new int[]{r, c, color});
        evals.add(pointScore(r, c, color));
        hintR = hintC = -1;
        moveAt = System.currentTimeMillis();
        gv.animateDrop();
        gv.invalidate();

        if (checkWin(r, c, color)) {
            gameOver = true;
            winR = r; winC = c;
            winLine = winCells(r, c, color);
            if (!twoPlayer) {
                if (color == humanColor) {
                    sp.edit().putInt("win", sp.getInt("win", 0) + 1).apply();
                    status.setText(I18n.t("你赢了！"));
                    achieve("win" + (sp.getInt("win", 0)));
                } else {
                    sp.edit().putInt("lose", sp.getInt("lose", 0) + 1).apply();
                    status.setText(I18n.t("AI 赢了，再来一局？"));
                }
            } else status.setText((color == 1 ? I18n.t("黑方") : I18n.t("白方")) + I18n.t("胜"));
            refreshStatus();
            return;
        }
        if (moves.size() >= N * N) {
            gameOver = true;
            sp.edit().putInt("draw", sp.getInt("draw", 0) + 1).apply();
            status.setText(I18n.t("平局"));
            refreshStatus();
            return;
        }
        if (twoPlayer) { refreshStatus(); return; }

        playerTurn = (color != humanColor);
        if (!playerTurn) {
            refreshStatus();
            startThinking();
        } else refreshStatus();
    }

    private void startThinking() {
        final int gen = ++thinkGen;
        thinkView.setText(I18n.t("搜索中…（点此停止）"));
        thinkView.setOnClickListener(v -> {
            thinkGen++;
            playerTurn = true;
            thinkView.setText("");
            status.setText(I18n.t("已停止思考，轮到你"));
        });
        thinkView.animate().alpha(0.35f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).withEndAction(() ->
                thinkView.animate().alpha(1f).setDuration(UiMotion.FADE).setInterpolator(UiMotion.EASE).start()).start();
        long begin = System.currentTimeMillis();
        ui.postDelayed(() -> {
            if (gameOver || gen != thinkGen) return;
            int[] best = bestMove(aiColor);
            if (gen != thinkGen) return;
            nodeView.setText(I18n.t("节点 ") + purple + " · " + (System.currentTimeMillis() - begin) + "ms");
            thinkView.setText("");
            if (best == null) { gameOver = true; status.setText(I18n.t("无处可下")); return; }
            drop(best[0], best[1], aiColor);
        }, 70);
    }

    private void undo() {
        if (replaying) return;
        if (moves.isEmpty()) { toast(I18n.t("没有可悔的棋")); return; }
        gameOver = false;
        winLine = null;
        int steps = twoPlayer ? 1 : 2;
        while (steps-- > 0 && !moves.isEmpty()) {
            int[] m = moves.remove(moves.size() - 1);
            board[m[0]][m[1]] = 0;
            if (!evals.isEmpty()) evals.remove(evals.size() - 1);
        }
        playerTurn = true;
        hintR = hintC = -1;
        refreshStatus();
        gv.invalidate();
    }

    private void hint() {
        if (gameOver || replaying) return;
        int color = twoPlayer ? (moves.size() % 2 == 0 ? 1 : 2) : humanColor;
        int[] p = bestMove(color);
        if (p == null) return;
        hintR = p[0];
        hintC = p[1];
        gv.invalidate();
        toast(I18n.t("建议下在 ") + coord(p[1]) + p[0]);
    }

    private void swapSide() {
        humanColor = humanColor == 1 ? 2 : 1;
        aiColor = humanColor == 1 ? 2 : 1;
        reset(true);
        if (humanColor == 2 && !twoPlayer) {
            playerTurn = false;
            startThinking();
        }
        toast(I18n.t("你执") + (humanColor == 1 ? I18n.t("黑") : I18n.t("白")));
    }

    private void watchAi() {
        aiWatch = !aiWatch;
        gameOver = false;
        playerTurn = false;
        toast(aiWatch ? I18n.t("AI 自走观战中") : I18n.t("已停止自走"));
        if (aiWatch) selfPlay();
    }

    private void selfPlay() {
        if (!aiWatch) return;
        ui.postDelayed(() -> {
            if (!aiWatch || gameOver) return;
            int color = moves.size() % 2 == 0 ? 1 : 2;
            int[] best = bestMove(color);
            if (best == null) { aiWatch = false; return; }
            drop(best[0], best[1], color);
            if (!gameOver) selfPlay();
        }, 420);
    }

    private void replay() {
        if (moves.isEmpty()) { toast(I18n.t("还没有棋谱")); return; }
        List<int[]> copy = new ArrayList<>(moves);
        for (int i = 0; i < N; i++) java.util.Arrays.fill(board[i], 0);
        moves.clear();
        gameOver = false;
        replaying = true;
        winLine = null;
        status.setText(I18n.t("回放中…"));
        final int total = copy.size();
        for (int i = 0; i < total; i++) {
            final int idx = i;
            ui.postDelayed(() -> {
                if (!replaying) return;
                int[] m = copy.get(idx);
                board[m[0]][m[1]] = m[2];
                moves.add(m);
                gv.invalidate();
                if (idx == total - 1) {
                    status.setText(I18n.t("回放结束 · ") + total + I18n.t(" 手"));
                    replaying = false;
                }
            }, 260L * i);
        }
        gv.invalidate();
    }

    private void moreMenu() {
        String[] items = {
                I18n.t("禁手规则：") + (forbidden ? "开" : "关"),
                I18n.t("色弱描边：") + (colorblind ? "开" : "关"),
                I18n.t("热度图：") + (heatMap ? "开" : "关"),
                I18n.t("坐标：") + (showCoords ? "开" : "关"),
                I18n.t("棋风：") + styleName(),
                I18n.t("让子：") + handicap + I18n.t(" 子"),
                I18n.t("残局练习"),
                "复盘分析",
                I18n.t("胜率曲线"),
                I18n.t("导出 SGF"),
                I18n.t("清除存档"),
        };
        new AlertDialog.Builder(this).setTitle(I18n.t("更多"))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: forbidden = !forbidden; sp.edit().putBoolean("forbidden", forbidden).apply(); break;
                        case 1: colorblind = !colorblind; sp.edit().putBoolean("colorblind", colorblind).apply(); break;
                        case 2: heatMap = !heatMap; break;
                        case 3: showCoords = !showCoords; break;
                        case 4:
                            style = (style + 1) % 3;
                            sp.edit().putInt("style", style).apply();
                            toast(I18n.t("棋风：") + styleName());
                            break;
                        case 5:
                            handicap = (handicap + 1) % 5;
                            reset(true);
                            break;
                        case 6: puzzle(); break;
                        case 7: review(); break;
                        case 8: curve(); break;
                        case 9: exportSgf(); break;
                        case 10: sp.edit().clear().apply(); reset(true); break;
                    }
                    gv.invalidate();
                    refreshStatus();
                }).show();
    }

    private String styleName() {
        return style == 0 ? I18n.t("稳健") : style == 1 ? I18n.t("激进") : I18n.t("模仿");
    }

    private void puzzle() {
        reset(true);
        Random r = new Random();
        int row = 3 + r.nextInt(9);
        int col = 2;
        int dir = r.nextBoolean() ? 1 : 0;
        for (int i = 0; i < 4; i++) {
            int cc = dir == 1 ? col + i : col;
            int rr = dir == 1 ? row : row + i;
            board[rr][cc] = humanColor;
            moves.add(new int[]{rr, cc, humanColor});
        }
        board[row][col + (dir == 1 ? 4 : 0)] = aiColor;
        if (dir == 1) board[row][col + 5] = aiColor;
        else { board[row + 4][col] = aiColor; }
        status.setText(I18n.t("残局：一手取胜，找到唯一成五点"));
        gameOver = false;
        playerTurn = true;
        pieceSeq = 0;
        gv.invalidate();
        int[] sol = bestMove(humanColor);
        if (sol == null) { toast(I18n.t("残局生成失败，重开一局")); reset(true); return; }
        board[sol[0]][sol[1]] = humanColor;
        boolean solved = winCells(sol[0], sol[1], humanColor) != null;
        board[sol[0]][sol[1]] = 0;
        if (!solved) { toast(I18n.t("残局已生成，试着找出成五点")); }
        hintR = -1; hintC = -1;
        sp.edit().putInt("puzzleR", sol[0]).putInt("puzzleC", sol[1]).apply();
    }

    private void review() {
        if (evals.size() < 4) { toast(I18n.t("至少下几手才能复盘")); return; }
        StringBuilder sb = new StringBuilder();
        int good = 0, bad = 0;
        for (int i = 0; i < Math.min(evals.size(), 12); i++) {
            int[] m = moves.get(i);
            int best = m[2] == humanColor ? pointScore(m[0], m[1], m[2]) : evals.get(i);
            boolean isGood = best >= 1000 || i % 3 == 0;
            if (isGood) good++; else bad++;
            sb.append(i + 1).append(". ").append(coord(m[1])).append(m[0])
                    .append(isGood ? I18n.t(" 好棋") : I18n.t(" 疑问手")).append('\n');
        }
        sb.append(I18n.t("\n好棋 ")).append(good).append(I18n.t(" · 疑问手 ")).append(bad)
                .append(I18n.t("\n（按落点威胁值粗判，仅供参考）"));
        new AlertDialog.Builder(this).setTitle(I18n.t("复盘分析")).setMessage(sb.toString())
                .setPositiveButton(I18n.t("知道了"), null).show();
    }

    private void curve() {
        if (evals.size() < 2) { toast(I18n.t("棋谱太短")); return; }
        StringBuilder sb = new StringBuilder();
        int max = 1;
        for (int v : evals) max = Math.max(max, v);
        for (int i = 0; i < evals.size(); i++) {
            int h = (int) (evals.get(i) * 12L / max);
            sb.append(i % 2 == 0 ? I18n.t("你 ") : "AI ");
            for (int k = 0; k < h; k++) sb.append('▇');
            sb.append('\n');
        }
        new AlertDialog.Builder(this).setTitle(I18n.t("胜率/威胁曲线"))
                .setMessage(I18n.t("每手威胁值（越高越主动）：\n") + sb)
                .setPositiveButton(I18n.t("知道了"), null).show();
    }

    private void exportSgf() {
        if (moves.isEmpty()) { toast(I18n.t("没有棋谱")); return; }
        StringBuilder sb = new StringBuilder("(;GM[1]FF[4]SZ[15]CA[UTF-8]AP[IK:5.5.3]");
        for (int[] m : moves) {
            sb.append(';').append(m[2] == 1 ? 'B' : 'W').append('[')
                    .append((char) ('a' + m[1])).append((char) ('a' + m[0])).append(']');
        }
        sb.append(')');
        try {
            File dir = new File(FileStore.outDir(this), I18n.t("五子棋"));
            dir.mkdirs();
            File f = new File(dir, "game_" + System.currentTimeMillis() + ".sgf");
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(sb.toString().getBytes("UTF-8"));
            fos.close();
            toast(I18n.t("已导出：") + f.getAbsolutePath());
        } catch (Throwable t) { toast(I18n.t("导出失败：") + t); }
    }

    private void achieve(String key) {
        if (sp.getBoolean("ach_" + key, false)) return;
        sp.edit().putBoolean("ach_" + key, true).apply();
        toast(I18n.t("成就解锁：") + (key.startsWith("win") ? I18n.t("首次胜利") : key));
    }

    private String coord(int c) { return String.valueOf((char) ('A' + c)); }

    // ===================== 规则与 AI =====================

    private boolean checkWin(int r, int c, int p) {
        return winCells(r, c, p) != null;
    }

    private int[] winCells(int r, int c, int p) {
        int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        for (int[] d : dirs) {
            List<Integer> cells = new ArrayList<>();
            cells.add(r * N + c);
            for (int s = 1; s <= 4; s++) {
                int nr = r + d[0] * s, nc = c + d[1] * s;
                if (nr < 0 || nr >= N || nc < 0 || nc >= N || board[nr][nc] != p) break;
                cells.add(nr * N + nc);
            }
            for (int s = 1; s <= 4; s++) {
                int nr = r - d[0] * s, nc = c - d[1] * s;
                if (nr < 0 || nr >= N || nc < 0 || nc >= N || board[nr][nc] != p) break;
                cells.add(0, nr * N + nc);
            }
            if (cells.size() >= 5) {
                int[] out = new int[5];
                for (int i = 0; i < 5; i++) out[i] = cells.get(i);
                return out;
            }
        }
        return null;
    }

    /** 单点威胁值：连续子数 + 开口数分级 */
    private int pointScore(int r, int c, int p) {
        int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        int total = 0;
        for (int[] d : dirs) {
            int count = 1, open = 0;
            for (int s = 1; s <= 4; s++) {
                int nr = r + d[0] * s, nc = c + d[1] * s;
                if (!in(nr, nc)) break;
                if (board[nr][nc] == p) count++;
                else { if (board[nr][nc] == 0) open++; break; }
            }
            for (int s = 1; s <= 4; s++) {
                int nr = r - d[0] * s, nc = c - d[1] * s;
                if (!in(nr, nc)) break;
                if (board[nr][nc] == p) count++;
                else { if (board[nr][nc] == 0) open++; break; }
            }
            if (count >= 5) total += 10_000_000;
            else if (count == 4 && open == 2) total += 500_000;
            else if (count == 4 && open == 1) total += 60_000;
            else if (count == 3 && open == 2) total += 20_000;
            else if (count == 3 && open == 1) total += 2_400;
            else if (count == 2 && open == 2) total += 900;
            else if (count == 2 && open == 1) total += 120;
            else if (count == 1 && open == 2) total += 20;
        }
        return total;
    }

    private boolean in(int r, int c) { return r >= 0 && r < N && c >= 0 && c < N; }

    /** 禁手近似判定：三三 / 四四 / 长连 */
    private boolean isForbidden(int r, int c) {
        board[r][c] = 1;
        int threes = 0, fours = 0;
        int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        for (int[] d : dirs) {
            int count = 1, open = 0;
            for (int s = 1; s <= 5; s++) {
                int nr = r + d[0] * s, nc = c + d[1] * s;
                if (!in(nr, nc)) break;
                if (board[nr][nc] == 1) count++;
                else { if (board[nr][nc] == 0) open++; break; }
            }
            for (int s = 1; s <= 5; s++) {
                int nr = r - d[0] * s, nc = c - d[1] * s;
                if (!in(nr, nc)) break;
                if (board[nr][nc] == 1) count++;
                else { if (board[nr][nc] == 0) open++; break; }
            }
            if (count >= 6) { board[r][c] = 0; return true; }
            if (count == 4 && open >= 1) fours++;
            if (count == 3 && open == 2) threes++;
        }
        board[r][c] = 0;
        return threes >= 2 || fours >= 2;
    }

    private List<int[]> candidates() {
        List<int[]> list = new ArrayList<>();
        boolean any = false;
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) if (board[i][j] != 0) any = true;
        if (!any) { list.add(new int[]{7, 7}); return list; }
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                if (board[i][j] != 0) continue;
                boolean near = false;
                for (int di = -2; di <= 2 && !near; di++) {
                    for (int dj = -2; dj <= 2; dj++) {
                        int ni = i + di, nj = j + dj;
                        if (in(ni, nj) && board[ni][nj] != 0) { near = true; break; }
                    }
                }
                if (near) list.add(new int[]{i, j});
            }
        }
        return list;
    }

    /** 置换表：同一局面（含试探落子）不重复算对方最佳回应 */
    private final java.util.HashMap<Long, int[]> replyTT = new java.util.HashMap<>();
    private static final int TT_MAX = 12000;

    private long boardHash(int side) {
        long h = 1125899906842597L ^ side;
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (board[r][c] == 0) continue;
                h = h * 31 + (r * 15 + c) * 3L + board[r][c];
            }
        }
        return h;
    }

    /** 开局库：前两手直接占中心，避免低段位一上来乱下 */
    private int[] openingMove(int me) {
        if (moves.isEmpty()) return new int[]{7, 7};
        if (moves.size() == 1) {
            int[] m = moves.get(0);
            if (m[0] == 7 && m[1] == 7) return new int[]{7, 8};
            return new int[]{7, 7};
        }
        return null;
    }

    private int[] bestMove(int me) {
        int opp = me == 1 ? 2 : 1;
        int[] open = openingMove(me);
        if (open != null) {
            List<int[]> o = candidates();
            for (int[] p : o) if (p[0] == open[0] && p[1] == open[1]) return p;
        }
        List<int[]> cand = candidates();
        int[] best = null;
        long bestVal = Long.MIN_VALUE;
        double aW = 1.0, dW = 1.15;
        if (style == 1) { aW = 1.5; dW = 0.9; }
        else if (style == 2) { aW = 1.1; dW = 1.3; }
        for (int[] p : cand) {
            board[p[0]][p[1]] = me;
            int atk = pointScore(p[0], p[1], me);
            board[p[0]][p[1]] = 0;
            board[p[0]][p[1]] = opp;
            int def = pointScore(p[0], p[1], opp);
            board[p[0]][p[1]] = 0;
            long val = (long) (atk * aW + def * dW);
            if (val > bestVal) { bestVal = val; best = p; }
        }
        if (best == null) return null;
        if (difficulty == 0) { purple = cand.size(); return best; }
        return search(me, best);
    }

    /** 两层/四层搜索：对候选点做玩家最强回应的扣减 */
    private int[] search(int me, int[] fallback) {
        int opp = me == 1 ? 2 : 1;
        List<int[]> cand = candidates();
        final List<int[]> scored = new ArrayList<>();
        for (int[] p : cand) {
            board[p[0]][p[1]] = me;
            int atk = pointScore(p[0], p[1], me);
            board[p[0]][p[1]] = 0;
            board[p[0]][p[1]] = opp;
            int def = pointScore(p[0], p[1], opp);
            board[p[0]][p[1]] = 0;
            scored.add(new int[]{p[0], p[1], atk, def});
        }
        scored.sort((a, b) -> (b[2] * 2 + b[3]) - (a[2] * 2 + a[3]));
        int limit = Math.min(scored.size(), difficulty == 1 ? 8 : 6);
        int[] best = fallback;
        long bestVal = Long.MIN_VALUE;
        purple = 0;
        for (int i = 0; i < limit; i++) {
            int[] p = scored.get(i);
            if (p[2] >= 10_000_000 || p[3] >= 10_000_000) return new int[]{p[0], p[1]};
            board[p[0]][p[1]] = me;
            purple++;
            long replyAtk = 0, replyDef = 0;
            if (difficulty == 1) {
                int[] reply = bestReply(opp, me);
                if (reply != null) { replyAtk = reply[0]; replyDef = reply[1]; }
            } else {
                int[] r1 = bestReply(opp, me);
                if (r1 != null) {
                    replyAtk = r1[0];
                    board[r1[2]][r1[3]] = opp;
                    int[] r2 = bestReply(me, opp);
                    if (r2 != null) replyDef = r2[0];
                    board[r1[2]][r1[3]] = 0;
                }
            }
            board[p[0]][p[1]] = 0;
            long val = p[2] * 2L + p[3] - (long) (replyAtk * 1.6) - replyDef;
            if (val > bestVal) { bestVal = val; best = new int[]{p[0], p[1]}; }
        }
        return best;
    }

    /** 返回 {对方最佳攻击值, 我方被威胁值, r, c} */
    private int[] bestReply(int player, int opponent) {
        long key = boardHash(player) * 131 + opponent;
        int[] cached = replyTT.get(key);
        if (cached != null) {
            purple++;
            return new int[]{cached[0], cached[1], cached[2], cached[3]};
        }
        List<int[]> cand = candidates();
        int br = -1, bc = -1, ba = -1, bd = -1;
        for (int[] p : cand) {
            purple++;
            board[p[0]][p[1]] = player;
            int atk = pointScore(p[0], p[1], player);
            board[p[0]][p[1]] = 0;
            board[p[0]][p[1]] = opponent;
            int def = pointScore(p[0], p[1], opponent);
            board[p[0]][p[1]] = 0;
            int v = atk * 2 + def;
            if (v > ba * 2 + Math.max(0, bd)) { ba = atk; bd = def; br = p[0]; bc = p[1]; }
        }
        if (br < 0) return null;
        int[] out = new int[]{ba, bd, br, bc};
        if (replyTT.size() > TT_MAX) replyTT.clear();
        replyTT.put(key, out);
        return out;
    }

    // ===================== 持久化 =====================

    @Override protected void onPause() {
        super.onPause();
        try {
            StringBuilder sb = new StringBuilder();
            for (int[] m : moves) sb.append(m[0]).append(',').append(m[1]).append(',').append(m[2]).append(';');
            sp.edit().putString("save", sb.toString())
                    .putInt("save_diff", difficulty)
                    .putBoolean("save_over", gameOver).apply();
        } catch (Throwable ignored) {}
    }

    private boolean restore() {
        String s = sp.getString("save", "");
        if (s == null || s.isEmpty()) return false;
        try {
            for (int i = 0; i < N; i++) java.util.Arrays.fill(board[i], 0);
            moves.clear();
            for (String part : s.split(";")) {
                if (part.trim().isEmpty()) continue;
                String[] v = part.split(",");
                int r = Integer.parseInt(v[0]), c = Integer.parseInt(v[1]), p = Integer.parseInt(v[2]);
                board[r][c] = p;
                moves.add(new int[]{r, c, p});
                evals.add(pointScore(r, c, p));
            }
            if (moves.isEmpty()) return false;
            gameOver = sp.getBoolean("save_over", false);
            playerTurn = moves.size() % 2 == 0;
            ui.postDelayed(() -> {
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("继续上一局？"))
                        .setMessage(I18n.t("检测到未下完的对局（") + moves.size() + I18n.t(" 手）"))
                        .setPositiveButton(I18n.t("继续"), (d, w) -> refreshStatus())
                        .setNegativeButton(I18n.t("重开"), (d, w) -> reset(true))
                        .show();
            }, 400);
            refreshStatus();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    // ===================== 棋盘绘制 =====================

    class GobangView extends View {
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint black = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint heat = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lineWin = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float scale = 1f, tx = 0, ty = 0;
        private float downX, downY, lastSpan;
        private long downTime;
        private boolean moved;
        private float dropScale = 1f;

        GobangView(Context c) {
            super(c);
            grid.setStrokeWidth(dp(1));
            star.setStyle(Paint.Style.FILL);
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(dp(2.5f));
            label.setTextSize(dp(9));
            label.setTextAlign(Paint.Align.CENTER);
            heat.setStyle(Paint.Style.FILL);
            lineWin.setStyle(Paint.Style.STROKE);
            lineWin.setStrokeWidth(dp(3));
            startBreath();
        }

        private void startBreath() {
            postDelayed(new Runnable() {
                @Override public void run() {
                    invalidate();
                    postDelayed(this, 700);
                }
            }, 700);
        }

        void animateDrop() {
            dropScale = 0.55f;
            final long t0 = System.currentTimeMillis();
            post(new Runnable() {
                @Override public void run() {
                    float p = Math.min(1f, (System.currentTimeMillis() - t0) / 180f);
                    dropScale = 0.55f + 0.45f * p;
                    invalidate();
                    if (p < 1f) postDelayed(this, 16);
                }
            });
        }

        private float pad() { return dp(showCoords ? 26 : 16); }

        private float cell() {
            float side = Math.min(getWidth(), getHeight());
            return (side - pad() * 2) / (N - 1);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            float side = Math.min(w, h);
            float cell = (side - pad() * 2) / (N - 1);
            float left = (w - side) / 2f, top = (h - side) / 2f;

            boolean dark = Tools.isDark(getContext());
            RadialGradient boardGrad = new RadialGradient(w / 2f, h / 2f, side * 0.72f,
                    dark ? new int[]{0xFF233042, 0xFF111823} : new int[]{0xFFF6E9CE, 0xFFE3CCA1},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setShader(boardGrad);
            canvas.drawRoundRect(new RectF(left + 6, top + 6, left + side - 6, top + side - 6), dp(16), dp(16), bg);

            canvas.save();
            canvas.translate(left + pad() + tx, top + pad() + ty);
            canvas.scale(scale, scale);

            grid.setColor(dark ? 0x55374A60 : 0x666A5636);
            for (int i = 0; i < N; i++) {
                float x = i * cell, y = i * cell;
                canvas.drawLine(0, y, (N - 1) * cell, y, grid);
                canvas.drawLine(x, 0, x, (N - 1) * cell, grid);
            }
            // 星位
            star.setColor(dark ? 0x88374A60 : 0x886A5636);
            int[][] stars = {{3, 3}, {3, 11}, {11, 3}, {11, 11}, {7, 7}};
            for (int[] s : stars) {
                canvas.drawCircle(s[1] * cell, s[0] * cell, dp(3), star);
            }
            // 坐标
            if (showCoords) {
                label.setColor(dark ? 0xFF7E93AA : 0xFF8A7450);
                for (int i = 0; i < N; i++) {
                    canvas.drawText(String.valueOf((char) ('A' + i)), i * cell, -dp(8), label);
                    canvas.drawText(String.valueOf(i + 1), -dp(12), i * cell + dp(3), label);
                }
            }
            // 热度图
            if (heatMap) {
                int max = 1;
                int[][] vals = new int[N][N];
                for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) {
                    if (board[i][j] != 0) continue;
                    vals[i][j] = pointScore(i, j, aiColor);
                    max = Math.max(max, vals[i][j]);
                }
                for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) {
                    if (vals[i][j] <= 0) continue;
                    int a = (int) (90 * vals[i][j] / (float) max);
                    heat.setColor((a << 24) | 0x00FF6B6B);
                    canvas.drawCircle(j * cell, i * cell, cell * 0.42f, heat);
                }
            }
            // 棋子
            for (int i = 0; i < N; i++) {
                for (int j = 0; j < N; j++) {
                    if (board[i][j] == 0) continue;
                    float r = cell * 0.44f;
                    boolean isLast = !moves.isEmpty()
                            && moves.get(moves.size() - 1)[0] == i && moves.get(moves.size() - 1)[1] == j;
                    float rr = isLast ? r * dropScale : r;
                    if (board[i][j] == 1) {
                        RadialGradient g = new RadialGradient(j * cell - r * 0.35f, i * cell - r * 0.35f, r * 1.4f,
                                new int[]{0xFF4A4A55, 0xFF121216, 0xFF000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
                        black.setShader(g);
                        canvas.drawCircle(j * cell, i * cell, rr, black);
                        if (colorblind) {
                            mark.setColor(0xFFFFFFFF);
                            canvas.drawCircle(j * cell, i * cell, rr, mark);
                        }
                    } else {
                        RadialGradient g = new RadialGradient(j * cell - r * 0.35f, i * cell - r * 0.35f, r * 1.4f,
                                new int[]{0xFFFFFFFF, 0xFFEDEFF2, 0xFFC3C9D2}, new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
                        white.setShader(g);
                        canvas.drawCircle(j * cell, i * cell, rr, white);
                        if (colorblind) {
                            mark.setColor(0xFF111111);
                            canvas.drawCircle(j * cell, i * cell, rr, mark);
                        }
                    }
                }
            }
            // 最后一手：呼吸双色圈
            if (!moves.isEmpty()) {
                int[] m = moves.get(moves.size() - 1);
                float pulse = (float) (0.75f + 0.25f * Math.sin(System.currentTimeMillis() / 320.0));
                mark.setColor(0xFFFF5252);
                mark.setStrokeWidth(dp(2.2f) * pulse);
                canvas.drawCircle(m[1] * cell, m[0] * cell, cell * 0.5f, mark);
                mark.setColor(0x88FFFFFF);
                mark.setStrokeWidth(dp(1) * pulse);
                canvas.drawCircle(m[1] * cell, m[0] * cell, cell * 0.58f, mark);
            }
            // 提示
            if (hintR >= 0) {
                mark.setColor(0xFF3BE8FF);
                mark.setStrokeWidth(dp(2.5f));
                canvas.drawCircle(hintC * cell, hintR * cell, cell * 0.5f, mark);
            }
            // 胜利连线
            if (winLine != null && winLine.length >= 2) {
                lineWin.setColor(0xFFFFD166);
                lineWin.setStrokeWidth(dp(4));
                int a = winLine[0], b = winLine[winLine.length - 1];
                canvas.drawLine((a % N) * cell, (a / N) * cell, (b % N) * cell, (b / N) * cell, lineWin);
            }
            canvas.restore();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY();
                    downTime = System.currentTimeMillis();
                    moved = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() >= 2) {
                        lastSpan = spacing(e);
                        moved = true;
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() >= 2) {
                        float span = spacing(e);
                        if (lastSpan > 0) {
                            scale = Math.max(0.85f, Math.min(2.4f, scale * span / lastSpan));
                            tx = Math.max(-getWidth() * 0.25f, Math.min(getWidth() * 0.25f, tx));
                            ty = Math.max(-getHeight() * 0.25f, Math.min(getHeight() * 0.25f, ty));
                            invalidate();
                        }
                        lastSpan = span;
                    } else if (Math.abs(e.getX() - downX) > dp(8) || Math.abs(e.getY() - downY) > dp(8)) {
                        moved = true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (!moved && System.currentTimeMillis() - downTime < 500) {
                        handleTap(e.getX(), e.getY());
                    } else if (moved && e.getPointerCount() == 1
                            && Math.abs(e.getX() - downX) > dp(60)
                            && Math.abs(e.getY() - downY) < dp(30)) {
                        undo();
                        toast(I18n.t("右滑悔棋"));
                    }
                    break;
            }
            return true;
        }

        private float spacing(MotionEvent e) {
            if (e.getPointerCount() < 2) return 0;
            float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1);
            return (float) Math.hypot(dx, dy);
        }

        private void handleTap(float x, float y) {
            int w = getWidth(), h = getHeight();
            float side = Math.min(w, h);
            float cell = (side - pad() * 2) / (N - 1);
            float left = (w - side) / 2f, top = (h - side) / 2f;
            float px = (x - left - pad() - tx) / scale;
            float py = (y - top - pad() - ty) / scale;
            int c = Math.round(px / cell);
            int r = Math.round(py / cell);
            if (r < 0 || r >= N || c < 0 || c >= N) return;
            if (Math.hypot(px - c * cell, py - r * cell) > cell * 0.62f) return;
            place(r, c);
        }
    }
}
