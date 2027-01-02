package com.roomarchive.server;

/**
 * 5.6.116：象棋引擎（规则 + 搜索），纯 Java 无 Android 依赖。
 *
 * 棋盘 9 列 × 10 行，索引 = r*9 + c，r=0 是黑方底线（屏幕上方），r=9 是红方底线。
 * 子在 int 里编码：红 1..7（帅仕相马车炮兵），黑 9..15（将士象马车炮卒），0 为空。
 *
 * 搜索是「伪合法 + 吃将判定」：走法生成不管自将是否被将，谁把对方将吃了就当场判胜，
 * 这样省掉每层 legality 过滤；根节点再单独用合法走法表过滤一次，保证给用户走的每步都合法。
 */
final class Xq {

    static final int EMPTY = 0;
    static final int RK = 1, RA = 2, RB = 3, RN = 4, RR = 5, RC = 6, RP = 7;
    static final int BK = 9, BA = 10, BB = 11, BN = 12, BR = 13, BC = 14, BP = 15;

    static final int INF = 1_000_000;
    private static final int MATE = 500_000;

    /** 子力价值，下标用 pc%8（红的 1..7 与黑的 9..15 取模后同号） */
    private static final int[] VAL = {0, 6000, 120, 120, 280, 600, 290, 40};

    final int[] b = new int[90];
    int side = 1;                       // 1 红走，-1 黑走

    private long nodes;
    private long deadline;
    private boolean timeUp;
    private static final int[][] POOL = new int[80][160];
    private final int[] uFrom = new int[512], uTo = new int[512], uCap = new int[512];
    private int up;

    /** 最近出现过的局面哈希，由界面层喂进来：走法把局面又转回去的，扣分，别来回晃 */
    long[] recent;

    /** 界面层告诉引擎已经走了几手：开局谱只在前几手用，后面一律自己算 */
    int moveNo;

    private final java.util.HashMap<Long, long[]> tt = new java.util.HashMap<>(4096);
    private long zh;
    private static final long[][] Z = new long[90][16];
    /** 「轮到谁走」也要进哈希：否则红黑同布局共用置换表条目，分数会被串味，直接导致漏招 */
    private static final long ZSIDE = 0x9E3779B97F4A7C15L;
    private final boolean[] extended = new boolean[80];
    /** 本步实际搜到的最深层号（吃子延伸会让「主干层数」低估真实深度，界面要报真实值） */
    private int plMax;
    /** 含吃子延伸后实际走到的最深层（界面/公告里如实标出来） */
    int lastDeep;
    /** 本步搜索还剩几次「吃子延伸」额度：防止连吃链把搜索树拉成无限深 */
    private int extLeft;

    static {
        java.util.Random r = new java.util.Random(20270102L);
        for (int i = 0; i < 90; i++) for (int j = 0; j < 16; j++) Z[i][j] = r.nextLong();
    }

    static boolean red(int pc) { return pc >= 1 && pc <= 7; }

    static int colorOf(int pc) { return pc == 0 ? 0 : (pc < 8 ? 1 : -1); }

    static int typeOf(int pc) { return pc % 8; }

    static final String[] RED_NAME = {"", "帅", "仕", "相", "马", "车", "炮", "兵"};
    static final String[] BLACK_NAME = {"", "将", "士", "象", "马", "车", "炮", "卒"};

    static String name(int pc) {
        if (pc == 0) return "";
        return red(pc) ? RED_NAME[typeOf(pc)] : BLACK_NAME[typeOf(pc)];
    }

    void reset() {
        java.util.Arrays.fill(b, 0);
        int[] back = {RR, RN, RB, RA, RK, RA, RB, RN, RR};
        for (int c = 0; c < 9; c++) {
            b[0 * 9 + c] = back[c] - 1 + 9;      // 黑：车马象士将士象马车
            b[9 * 9 + c] = back[c];               // 红
        }
        b[2 * 9 + 1] = BC; b[2 * 9 + 7] = BC;
        b[7 * 9 + 1] = RC; b[7 * 9 + 7] = RC;
        for (int c = 0; c < 9; c += 2) {
            b[3 * 9 + c] = BP;
            b[6 * 9 + c] = RP;
        }
        side = 1;
        up = 0;
        zh = 0;
        for (int i = 0; i < 90; i++) if (b[i] != 0) zh ^= Z[i][b[i]];
        tt.clear();
    }

    // ---------------- 走法生成 ----------------

    boolean inBoard(int r, int c) { return r >= 0 && r < 10 && c >= 0 && c < 9; }

    static boolean inPalace(int r, int c, int side) {
        if (c < 3 || c > 5) return false;
        return side > 0 ? (r >= 7 && r <= 9) : (r >= 0 && r <= 2);
    }

    /**
     * 生成 side 一方的走法，返回数量，走法写在 buf 里，编码 from<<7|to。
     */
    int gen(int side, int[] buf, boolean capturesOnly) {
        int n = 0;
        for (int p = 0; p < 90; p++) {
            int pc = b[p];
            if (pc == 0 || colorOf(pc) != side) continue;
            int r = p / 9, c = p % 9;
            int t = typeOf(pc);
            if (t == RR || t == RC) {
                for (int d = 0; d < 4; d++) {
                    int dr = d == 0 ? -1 : d == 1 ? 1 : 0;
                    int dc = d == 2 ? -1 : d == 3 ? 1 : 0;
                    int rr = r + dr, cc = c + dc;
                    boolean jumped = false;
                    while (inBoard(rr, cc)) {
                        int q = rr * 9 + cc;
                        int o = b[q];
                        if (t == RR) {
                            if (o == 0) { if (!capturesOnly) buf[n++] = p << 7 | q; }
                            else {
                                if (colorOf(o) != side) buf[n++] = p << 7 | q;
                                break;
                            }
                        } else {
                            if (!jumped) {
                                if (o == 0) { if (!capturesOnly) buf[n++] = p << 7 | q; }
                                else jumped = true;
                            } else {
                                if (o != 0) {
                                    if (colorOf(o) != side) buf[n++] = p << 7 | q;
                                    break;
                                }
                            }
                        }
                        rr += dr; cc += dc;
                    }
                }
            } else if (t == RN || t == BN) {
                int[][] legs = {{-2, -1, -1, 0}, {-2, 1, -1, 0}, {2, -1, 1, 0}, {2, 1, 1, 0},
                        {-1, -2, 0, -1}, {1, -2, 0, -1}, {-1, 2, 0, 1}, {1, 2, 0, 1}};
                for (int[] L : legs) {
                    int rr = r + L[0], cc = c + L[1];
                    if (!inBoard(rr, cc)) continue;
                    if (b[(r + L[2]) * 9 + (c + L[3])] != 0) continue;   // 蹩马腿
                    int q = rr * 9 + cc;
                    int o = b[q];
                    if (o != 0 && colorOf(o) == side) continue;
                    if (capturesOnly && o == 0) continue;
                    buf[n++] = p << 7 | q;
                }
            } else if (t == RB || t == BB) {
                int[][] dg = {{-2, -2}, {-2, 2}, {2, -2}, {2, 2}};
                for (int[] d : dg) {
                    int rr = r + d[0], cc = c + d[1];
                    if (!inBoard(rr, cc)) continue;
                    if (side > 0 && rr < 5) continue;      // 红相不过河
                    if (side < 0 && rr > 4) continue;      // 黑象不过河
                    if (b[(r + d[0] / 2) * 9 + (c + d[1] / 2)] != 0) continue;   // 塞象眼
                    int q = rr * 9 + cc;
                    int o = b[q];
                    if (o != 0 && colorOf(o) == side) continue;
                    if (capturesOnly && o == 0) continue;
                    buf[n++] = p << 7 | q;
                }
            } else if (t == RA || t == BA) {
                int[][] dg = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
                for (int[] d : dg) {
                    int rr = r + d[0], cc = c + d[1];
                    if (!inPalace(rr, cc, side)) continue;
                    int q = rr * 9 + cc;
                    int o = b[q];
                    if (o != 0 && colorOf(o) == side) continue;
                    if (capturesOnly && o == 0) continue;
                    buf[n++] = p << 7 | q;
                }
            } else if (t == RK || t == BK) {
                int[][] d4 = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
                for (int[] d : d4) {
                    int rr = r + d[0], cc = c + d[1];
                    if (!inPalace(rr, cc, side)) continue;
                    int q = rr * 9 + cc;
                    int o = b[q];
                    if (o != 0 && colorOf(o) == side) continue;
                    if (capturesOnly && o == 0) continue;
                    buf[n++] = p << 7 | q;
                }
                // 将帅照面：同列中间无子，等于可以直接把对面将吃了（判定胜，不许出现这种局面）
                int oppK = side > 0 ? BK : RK;
                int step = side > 0 ? -1 : 1;
                int rr = r + step;
                while (inBoard(rr, c)) {
                    int o = b[rr * 9 + c];
                    if (o != 0) {
                        if (o == oppK) buf[n++] = p << 7 | (rr * 9 + c);
                        break;
                    }
                    rr += step;
                }
            } else if (t == RP || t == BP) {
                int step = side > 0 ? -1 : 1;
                int rr = r + step;
                if (inBoard(rr, c)) {
                    int q = rr * 9 + c;
                    int o = b[q];
                    if (!(o != 0 && colorOf(o) == side) && !(capturesOnly && o == 0)) buf[n++] = p << 7 | q;
                }
                boolean crossed = side > 0 ? r <= 4 : r >= 5;
                if (crossed) {
                    for (int dc = -1; dc <= 1; dc += 2) {
                        int cc = c + dc;
                        if (!inBoard(r, cc)) continue;
                        int q = r * 9 + cc;
                        int o = b[q];
                        if (o != 0 && colorOf(o) == side) continue;
                        if (capturesOnly && o == 0) continue;
                        buf[n++] = p << 7 | q;
                    }
                }
            }
        }
        return n;
    }

    int doMove(int mv) {
        int from = mv >> 7, to = mv & 127;
        int cap = b[to];
        uFrom[up] = from; uTo[up] = to; uCap[up] = cap; up++;
        if (b[from] != 0) zh ^= Z[from][b[from]];
        if (cap != 0) zh ^= Z[to][cap];
        b[to] = b[from];
        b[from] = 0;
        zh ^= Z[to][b[to]];
        side = -side;
        zh ^= ZSIDE;
        return cap;
    }

    void undoMove() {
        up--;
        int from = uFrom[up], to = uTo[up], cap = uCap[up];
        int pc = b[to];
        zh ^= Z[to][pc];
        b[from] = pc;
        b[to] = cap;
        if (cap != 0) zh ^= Z[to][cap];
        zh ^= Z[from][pc];
        side = -side;
        zh ^= ZSIDE;
    }

    /** 快速撤销到指定深度（搜索提前返回时用） */
    void undoTo(int mark) {
        while (up > mark) undoMove();
    }

    int mark() { return up; }

    /** 从棋盘重算局面哈希：外部直接改过 b 之后必须调 */
    void rehash() {
        zh = 0;
        for (int p = 0; p < 90; p++) if (b[p] != 0) zh ^= Z[p][b[p]];
        if (side < 0) zh ^= ZSIDE;
    }


    /** 当前局面哈希（界面层拿它做「别来回走同一步」的判重） */
    long hash() { return zh; }

    /** 复制一份给后台线程算，主线程那份棋盘不动，画出来不会抖 */
    Xq copy() {
        Xq y = new Xq();
        System.arraycopy(b, 0, y.b, 0, 90);
        y.side = side;
        y.zh = zh;
        y.recent = recent;
        y.moveNo = moveNo;
        return y;
    }

    // ---------------- 判断 ----------------

    int kingPos(int side) {
        int k = side > 0 ? RK : BK;
        for (int i = 0; i < 90; i++) if (b[i] == k) return i;
        return -1;
    }

    /** side 一方现在是否被将（含将帅照面） */
    boolean inCheck(int side) {
        int kp = kingPos(side);
        if (kp < 0) return true;
        int kr = kp / 9, kc = kp % 9;
        int opp = -side;
        int oppK = opp > 0 ? RK : BK;
        int oppR = opp > 0 ? RR : BR;
        int oppC = opp > 0 ? RC : BC;
        int oppN = opp > 0 ? RN : BN;
        int oppP = opp > 0 ? RP : BP;

        // 直线：车 / 炮 / 对面将
        for (int d = 0; d < 4; d++) {
            int dr = d == 0 ? -1 : d == 1 ? 1 : 0;
            int dc = d == 2 ? -1 : d == 3 ? 1 : 0;
            int rr = kr + dr, cc = kc + dc;
            int seen = 0;
            while (inBoard(rr, cc)) {
                int o = b[rr * 9 + cc];
                if (o != 0) {
                    if (seen == 0) {
                        if (o == oppR) return true;
                        if (o == oppK && dc == 0) return true;   // 照面
                        seen = 1;
                    } else {
                        if (o == oppC) return true;
                        break;
                    }
                }
                rr += dr; cc += dc;
            }
        }
        // 马
        int[][] legs = {{-2, -1, -1, 0}, {-2, 1, -1, 0}, {2, -1, 1, 0}, {2, 1, 1, 0},
                {-1, -2, 0, -1}, {1, -2, 0, -1}, {-1, 2, 0, 1}, {1, 2, 0, 1}};
        for (int[] L : legs) {
            // 反查：对方的马在 (kr - L0, kc - L1)，马腿在它自己那一侧
            int nr = kr - L[0], nc = kc - L[1];
            if (!inBoard(nr, nc)) continue;
            if (b[nr * 9 + nc] != oppN) continue;
            int lr = nr + L[2], lc = nc + L[3];
            if (inBoard(lr, lc) && b[lr * 9 + lc] == 0) return true;
        }
        // 兵/卒
        // 对方的兵在哪儿能一步吃到 kr：红兵向上走，所以它在 kr+1；黑卒向下走，在 kr-1
        int ps = opp > 0 ? 1 : -1;
        int pr = kr + ps;
        if (inBoard(pr, kc) && b[pr * 9 + kc] == oppP) return true;
        if (inBoard(kr, kc - 1) && b[kr * 9 + kc - 1] == oppP) return true;
        if (inBoard(kr, kc + 1) && b[kr * 9 + kc + 1] == oppP) return true;
        return false;
    }

    /** 生成合法走法（过滤掉走完自己被将的） */
    int legal(int side, int[] buf) {
        int[] tmp = new int[160];
        int n = gen(side, tmp, false);
        int out = 0;
        int m = mark();
        for (int i = 0; i < n; i++) {
            doMove(tmp[i]);
            boolean bad = inCheck(side);
            undoMove();
            if (!bad) buf[out++] = tmp[i];
        }
        return out;
    }


    // ---------------- 位置价值表 ----------------
    /**
     * PST：每类可动子的位置分，索引按「rr*9+c」，rr 是从自己底线数（9=自己底线，0=对方底线），
     * 红黑共用一张表。只有子力分的话，同分值走法太多，引擎会来回晃；有了位置分才看得出「会下棋」。
     */
    private static final int[][] PST = new int[8][90];
    static {
        for (int rr = 0; rr < 10; rr++) {
            for (int c = 0; c < 9; c++) {
                int cen = 4 - Math.abs(c - 4);          // 0..4，中线最大
                int idx = rr * 9 + c;
                // 兵/卒：过河后越来越值钱，靠近九宫最狠
                PST[RP][idx] = rr <= 4 ? 78 + (4 - rr) * 11 + cen * 4
                        : -6 + (9 - rr) * 3 + cen * 2;
                // 马：中段与中路最好，底线与边线贬值
                int nv = cen * 9;
                if (rr >= 2 && rr <= 7) nv += 14;
                if (rr == 9 || rr == 0) nv -= 14;
                if (c == 0 || c == 8) nv -= 16;
                PST[RN][idx] = nv;
                // 车：过河加分、蹲底线扣分、中线加分
                int rv = cen * 8;
                if (rr <= 4) rv += 24;
                if (rr >= 8) rv -= 14;
                if (c == 0 || c == 8) rv -= 6;
                PST[RR][idx] = rv;
                // 炮：中线最值钱，蹲底线贬值
                int cv = cen * 10;
                if (rr <= 4) cv += 10;
                if (rr >= 8) cv -= 12;
                PST[RC][idx] = cv;
            }
        }
    }

    // ---------------- 评估 ----------------

    /**
     * 评估：子力为主，位置为辅。
     * 位置分不能省——上一版只有「兵过河 +40」这一条，开局所有走法分数几乎一样，
     * 引擎就总是挑生成顺序里的第一条（炮直着往前顶），看着像不会下棋。
     */
    int eval() {
        int sc = 0;
        for (int p = 0; p < 90; p++) {
            int pc = b[p];
            if (pc == 0) continue;
            int t = typeOf(pc);
            int rr = red(pc) ? p / 9 : 9 - p / 9;
            int v = VAL[t] + PST[t][rr * 9 + p % 9];
            sc += red(pc) ? v : -v;
        }
        // 结构项实测（250 局对照）：仕相、将门、马车位置的加权都会让引擎输得更多，
        // 结论是这台引擎的瓶颈不在评估项堆叠，而在搜索深度；这里保持「子力 + 位置」的干净评估。
        return side > 0 ? sc : -sc;
    }

    /** 快速评估：子力 + 位置 + 仕相，不算将门扫描。静态搜索（叶子）里用，省时间换深度 */
    /** 将门安全：同行/同列先撞上敌车扣得多，隔一个子再遇敌炮扣得少 */
    private int kingSafety(int kp, boolean redSide) {
        int row = kp / 9, col = kp % 9;
        int d = 0;
        for (int dir = -1; dir <= 1; dir += 2) {
            int seen = 0;
            for (int x = col + dir; x >= 0 && x < 9; x += dir) {
                int pc = b[row * 9 + x];
                if (pc == 0) continue;
                seen++;
                if (seen == 1) {
                    if (enemyOf(pc, redSide) && typeOf(pc) == RR) d -= 66;
                } else {
                    if (enemyOf(pc, redSide) && typeOf(pc) == RC) d -= 42;
                    break;
                }
            }
        }
        for (int dir = -9; dir <= 9; dir += 18) {
            int seen = 0;
            for (int p = kp + dir; p >= 0 && p < 90; p += dir) {
                int pc = b[p];
                if (pc == 0) continue;
                seen++;
                if (seen == 1) {
                    if (enemyOf(pc, redSide) && typeOf(pc) == RR) d -= 66;
                } else {
                    if (enemyOf(pc, redSide) && typeOf(pc) == RC) d -= 42;
                    break;
                }
            }
        }
        return d;
    }

    private static boolean enemyOf(int pc, boolean redSide) {
        return pc != 0 && red(pc) != redSide;
    }

    // ---------------- 搜索 ----------------

    // 杀手着法：同一层里刚刚造成剪枝的非吃子走法，下次先试
    private final int[][] killer = new int[80][2];
    // 历史启发：按「走到哪个格」累计剪枝次数，越常剪的值越高
    private final int[][] hist = new int[2][90];

    private void pickMove(int[] buf, int n, int i, int ply) {
        int best = i;
        int bestScore = -INF;
        int[] kl = ply >= 0 && ply < 80 ? killer[ply] : null;
        int[] hh = hist[side > 0 ? 0 : 1];
        for (int j = i; j < n; j++) {
            int mv = buf[j];
            int to = mv & 127;
            int cap = b[to];
            int sc;
            if (cap != 0) {
                // MVV-LVA：吃大子优先，用大子去吃降权
                sc = 10000 + VAL[typeOf(cap)] * 8 - VAL[typeOf(b[mv >> 7])] / 10;
            } else if (kl != null && mv == kl[0]) {
                sc = 9000;
            } else if (kl != null && mv == kl[1]) {
                sc = 8000;
            } else {
                sc = Math.min(7000, hh[to]);
            }
            if (sc > bestScore) { bestScore = sc; best = j; }
        }
        if (best != i) {
            int t = buf[i]; buf[i] = buf[best]; buf[best] = t;
        }
    }

    private boolean isRecent(long h) {
        long[] rs = recent;
        if (rs == null) return false;
        for (long x : rs) if (x == h) return true;
        return false;
    }

    private boolean capturedKing(int cap) {
        int t = typeOf(cap);
        return cap != 0 && (t == RK || t == BK);
    }

    int quiesce(int alpha, int beta, int ply, int qd) {
        nodes++;
        if ((nodes & 1023) == 0 && System.currentTimeMillis() > deadline) { timeUp = true; return 0; }
        // 被将的时候不能「站着不动」直接给分：必须先把将应掉，否则战术判断会漏
        boolean check = inCheck(side);
        int stand = eval();
        if (!check) {
            if (stand >= beta) return beta;
            if (stand > alpha) alpha = stand;
            if (qd >= 4 || ply >= 44) return alpha;
        } else {
            if (ply >= 44) return stand;
            if (qd >= 6) return alpha;
        }
        int[] buf = POOL[ply];
        int n = gen(side, buf, !check);      // 被将时搜全部应将，否则只搜吃子
        for (int i = 0; i < n; i++) {
            pickMove(buf, n, i, ply);
            int mv = buf[i];
            int cap = b[mv & 127];
            if (cap == 0) break;
            doMove(mv);
            if (capturedKing(cap)) { undoMove(); return MATE - ply; }
            int sc = -quiesce(-beta, -alpha, ply + 1, qd + 1);
            undoMove();
            if (timeUp) return alpha;
            if (sc >= beta) return beta;
            if (sc > alpha) alpha = sc;
        }
        return alpha;
    }

    int alphaBeta(int depth, int alpha, int beta, int ply) {
        if (ply > plMax) plMax = ply;
        nodes++;
        if ((nodes & 1023) == 0 && System.currentTimeMillis() > deadline) { timeUp = true; return 0; }
        if (ply >= 44) return eval();

        // 置换表
        long[] e = tt.get(zh);
        int ttMove = 0;
        if (e != null) {
            ttMove = (int) e[3];
            if ((int) e[0] >= depth) {
                int flag = (int) e[2];
                int sc = (int) e[1];
                if (flag == 0) return sc;
                if (flag == 1 && sc <= alpha) return alpha;
                if (flag == 2 && sc >= beta) return beta;
            }
        }
        boolean checked = inCheck(side);
        if (checked && depth >= 2 && extLeft > 0) { depth++; extLeft--; }   // 将军延伸同样吃预算
        if (depth <= 0) return quiesce(alpha, beta, ply, 0);


        int[] buf = POOL[ply];
        int n = gen(side, buf, false);
        // 置换表里的走法先试
        if (ttMove != 0) {
            for (int i = 0; i < n; i++) if (buf[i] == ttMove) { int t = buf[0]; buf[0] = buf[i]; buf[i] = t; break; }
        }
        int best = -INF, bestMv = 0;
        int alpha0 = alpha;
        int se = 0;
        boolean seDone = false;
        for (int i = 0; i < n; i++) {
            if (i > 0) pickMove(buf, n, i, ply);
            int mv = buf[i];
            int cap = b[mv & 127];
            // 后期着法削减：排到很后面的安静着法在浅层直接放弃（已经有一手保底）
            if (!checked && cap == 0 && bestMv != 0) {
                int lmp = depth <= 3 ? 10 + depth * 5 : 999;
                if (i >= lmp) continue;
                // 无效着法裁剪：站稳分差着 alpha 太远，剩下的安静着法不可能翻盘
                if (depth <= 2) {
                    if (!seDone) { se = eval(); seDone = true; }
                    if (se + 280 * (depth + 1) <= alpha) continue;
                }
            }
            // 吃子延伸：吃子后局面剧变，这一层不减深度（每 ply 最多延一次，防分支炸开）
            int ext = (cap != 0 && depth >= 4 && !extended[ply] && extLeft > 0) ? 1 : 0;
            boolean marked = false;
            if (ext > 0) { extended[ply] = true; marked = true; extLeft--; }
            doMove(mv);
            int sc;
            if (capturedKing(cap)) {
                sc = MATE - ply;
            } else if (i == 0) {
                sc = -alphaBeta(depth - 1 + ext, -beta, -alpha, ply + 1);
            } else {
                // PVS：后面的走法先用窄窗口验证「够不够好」，够好才全窗口重搜；
                // 再叠 LMR：排到第 4 位之后的安静着法先减一层
                int redu = (i >= 6 && depth >= 4 && cap == 0 && !checked) ? 1 : 0;
                sc = -alphaBeta(depth - 1 + ext - redu, -alpha - 1, -alpha, ply + 1);
                if (sc > alpha && !timeUp) {
                    if (redu > 0) sc = -alphaBeta(depth - 1 + ext, -alpha - 1, -alpha, ply + 1);
                    if (sc > alpha && !timeUp) sc = -alphaBeta(depth - 1 + ext, -beta, -alpha, ply + 1);
                }
            }
            undoMove();
            if (marked) { extended[ply] = false; extLeft++; }
            if (timeUp) return alpha;
            if (sc > best) { best = sc; bestMv = mv; }
            if (sc > alpha) alpha = sc;
            if (alpha >= beta) {
                if (cap == 0) {
                    // 这一手让别人剪掉了，记成杀手着法 + 累计历史分
                    if (ply >= 0 && ply < 80 && killer[ply][0] != mv) {
                        killer[ply][1] = killer[ply][0];
                        killer[ply][0] = mv;
                    }
                    int[] hh = hist[side > 0 ? 0 : 1];     // undoMove 已还原 side，此时就是走子方
                    hh[mv & 127] = Math.min(8000, hh[mv & 127] + depth * depth);
                }
                break;
            }
        }
        if (best == -INF) return -MATE + ply;     // 无子可动：困毙
        int flag = best <= alpha0 ? 1 : (best >= beta ? 2 : 0);
        if (tt.size() < 400000) tt.put(zh, new long[]{depth, best, flag, bestMv});
        return best;
    }

    /**
     * 想一步棋。
     *
     * @param maxDepth  最大深度
     * @param timeMs    思考时间上限（到点就用在手的上一层结果）
     * @param randBias  0 = 纯最强；>0 时在分数接近的走法里随机挑（初等档用来制造失误）
     */
    int think(int maxDepth, long timeMs, int randBias) {
        nodes = 0;
        plMax = 0;
        extLeft = 8;
        timeUp = false;
        deadline = System.currentTimeMillis() + timeMs;
        tt.clear();
        for (int[] k : killer) { k[0] = 0; k[1] = 0; }
        for (int[] h : hist) java.util.Arrays.fill(h, 0);
        java.util.Arrays.fill(extended, false);
        int[] roots = new int[160];
        int n = legal(side, roots);
        if (n == 0) return 0;

        int bm = bookMove(roots, n);
        if (bm != 0 && randBias >= 0) {
            lastDepth = 0;
            lastDeep = 0;
            lastNodes = 0;
            return bm;
        }

        int bestMv = roots[0];
        int bestScore = -INF;
        int depthDone = 0;
        int[] scores = new int[n];              // 上轮每步得分，用来给下一层排序（迭代加深的根排序）
        java.util.Random rnd = new java.util.Random(System.nanoTime());
        for (int d = 1; d <= maxDepth; d++) {
            // 上一轮分数高的先搜，同样时间里能多搜一两层
            if (d > 1) {
                for (int i = 1; i < n; i++) {
                    int mv = roots[i], sc = scores[i], j = i - 1;
                    while (j >= 0 && scores[j] < sc) { roots[j + 1] = roots[j]; scores[j + 1] = scores[j]; j--; }
                    roots[j + 1] = mv; scores[j + 1] = sc;
                }
            }
            int curBest = 0, curScore = -INF;
            int alpha = -INF;
            int[] now = new int[n];
            boolean cut = false;
            for (int i = 0; i < n; i++) {
                int mv = roots[i];
                int cap = b[mv & 127];
                doMove(mv);
                int sc;
                if (capturedKing(cap)) {
                    sc = MATE;
                } else if (i == 0) {
                    sc = -alphaBeta(d - 1, -INF, -alpha, 1);
                } else {
                    // 根节点排序已经很好了：后面先用窄窗口过一遍，能超过当前最优才全窗口
                    sc = -alphaBeta(d - 1, -alpha - 1, -alpha, 1);
                    if (sc > alpha && !timeUp) sc = -alphaBeta(d - 1, -INF, -alpha, 1);
                }
                if (isRecent(zh)) sc -= 45;      // 回到刚才的局面：不值当
                undoMove();
                if (timeUp) { cut = true; break; }
                now[i] = sc;
                if (sc > curScore) { curScore = sc; curBest = mv; }
                if (sc > alpha) alpha = sc;
            }
            if (curBest != 0) {
                bestMv = curBest; bestScore = curScore;
                depthDone = d;
                lastDeep = Math.max(1, plMax - 1);
            }
            if (cut) break;
            if (bestScore > MATE - 100) break;      // 已经算到杀，不用再深
            System.arraycopy(now, 0, scores, 0, n);
        }
        lastDepth = depthDone;
        if (lastDeep < lastDepth) lastDeep = lastDepth;
        lastNodes = nodes;
        if (randBias > 0) {
            // 初等/中等档：从「离最佳不远」的几步里随机，能赢也会漏招
            int[] cand = new int[8];
            int cn = 0;
            for (int i = 0; i < n && cn < 8; i++) {
                int mv = roots[i];
                int cap = b[mv & 127];
                doMove(mv);
                int sc = capturedKing(cap) ? MATE : -alphaBeta(0, -INF, INF, 1);
                undoMove();
                if (sc >= bestScore - randBias) cand[cn++] = mv;
            }
            if (cn > 0) bestMv = cand[rnd.nextInt(cn)];
        }
        return bestMv;
    }

    /** 全子开局的常规着法：炮平五、马二进三、兵七进一、相三进五之类。
     *  纯搜索在 6 层时容易挑「炮打底马」这种吃一个换一个的棋，看着不像会下——开局先按谱走。 */
    private static final int[][] BOOK_RED = {
            {7 * 9 + 1, 7 * 9 + 4}, {7 * 9 + 7, 7 * 9 + 4},          // 炮二平五 / 炮八平五
            {9 * 9 + 1, 7 * 9 + 2}, {9 * 9 + 7, 7 * 9 + 6},          // 马二进三 / 马八进七
            {6 * 9 + 2, 5 * 9 + 2}, {6 * 9 + 6, 5 * 9 + 6},          // 兵七进一 / 兵三进一
            {9 * 9 + 2, 7 * 9 + 4}, {9 * 9 + 6, 7 * 9 + 4},          // 相三进五 / 相七进五
            {9 * 9 + 3, 8 * 9 + 4}, {9 * 9 + 5, 8 * 9 + 4},          // 仕四进五 / 仕六进五
    };

    /** 黑方应手（黑方底线在第 0 行）：屏风马、顺手炮、仙人指路对应的常规应法 */
    private static final int[][] BOOK_BLACK = {
            {0 * 9 + 7, 2 * 9 + 6},      // 马8进7
            {0 * 9 + 1, 2 * 9 + 2},      // 马2进3
            {3 * 9 + 6, 4 * 9 + 6},      // 卒7进1
            {3 * 9 + 2, 4 * 9 + 2},      // 卒3进1
            {2 * 9 + 7, 2 * 9 + 4},      // 炮8平5
            {0 * 9 + 8, 0 * 9 + 7},      // 车9平8
            {2 * 9 + 1, 2 * 9 + 4},      // 炮2平5
    };

    private int countPieces() {
        int n = 0;
        for (int i = 0; i < 90; i++) if (b[i] != 0) n++;
        return n;
    }

    /** 开局按谱走一手（返回 0 表示这手不用库），合法性由调用方再核一遍 */
    private int bookMove(int[] roots, int n) {
        if (moveNo >= 6 || countPieces() < 30) return 0;
        int[][] src = side > 0 ? BOOK_RED : BOOK_BLACK;   // 两套谱都直接写真实坐标，不做镜像
        int[] cand = new int[src.length];
        int cn = 0;
        for (int[] m : src) {
            int mv = m[0] << 7 | m[1];
            for (int i = 0; i < n; i++) if (roots[i] == mv) { cand[cn++] = mv; break; }
        }
        if (cn == 0) return 0;
        java.util.Random r = new java.util.Random(System.nanoTime());
        return cand[r.nextInt(cn)];
    }

    /** 最近一次思考实际搜到几层、算了多少节点（界面上写出来，用户才知道电脑到底多认真） */
    int lastDepth;
    long lastNodes;

    /** 给「提示」用：算一步最强，不改棋盘 */
    int hint() {
        return think(10, 2000, 0);
    }

    String moveText(int mv) {
        if (mv == 0) return "";
        int from = mv >> 7, to = mv & 127;
        String pc = name(b[from]);
        return pc + " " + fileChar(from % 9) + (10 - from / 9) + "→" + fileChar(to % 9) + (10 - to / 9);
    }

    static String fileChar(int c) {
        return String.valueOf((char) ('a' + c));
    }
}
