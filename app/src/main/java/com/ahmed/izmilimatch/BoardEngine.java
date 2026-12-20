package com.ahmed.izmilimatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * محرك اللوحة النقي (بدون أندرويد — قابل للاختبار على الكمبيوتر).
 *
 * العشوائية: اللعبة نفسها عشوائية في القطع النازلة بعد كل انفجار، فلا توجد
 * حركة "مضمونة النتيجة". لذلك لا نقيّم الحركة بمحاكاة واحدة متفائلة، بل
 * بـMonte Carlo خفيف: نجرّب نفس الحركة عشرات المرات بقطع نازلة مختلفة،
 * ونفضّل الحركة ذات المتوسط العالي والحد الأدنى الجيد (p10) والتذبذب القليل،
 * والتي تترك فرص حركات تالية متعددة — أي لا تعتمد على حظ قطعة واحدة قادمة.
 * بذرة العشوائية مشتقة من اللوحة نفسها (حتمية): نفس اللوحة = نفس القرار دائمًا،
 * فلا نضيف عشوائية تخطيط من عندنا فوق عشوائية اللعبة.
 */
public final class BoardEngine {
    public static final int UNKNOWN = -1;
    public static final int EMPTY = -2;
    public static final int OBSTACLE = 90; // صندوق/عائق — هدف يُضرب بالمجاورة
    public static final int DOOR = 91;     // باب/هدف كبير — يُضرب بالمجاورة

    private BoardEngine() {}

    public static boolean isPiece(int v) { return v >= 0 && v < 90; }
    public static boolean isTarget(int v) { return v == OBSTACLE || v == DOOR; }

    public static final class Move {
        public int r1, c1, r2, c2;
        public double score;
        public int immediateCleared;   // انفجار أول مؤكد (قبل أي عشوائية)
        public int maxRun;             // أطول صف/عمود (4/5 = قنبلة غالبًا)
        public int targetsHit;         // أهداف مجاورة للانفجار الأول
        public double meanTotal;       // متوسط إجمالي المنفجر عبر المحاكاة
        public double p10Total;        // حد أدنى عملي (10% أسوأ السيناريوهات)
        public double stdDev;          // تذبذب النتيجة = الاعتماد على الحظ
        public double meanNextMoves;   // متوسط عدد الحركات المتاحة بعدها
        public double cascadeChance;   // احتمال انفجار متسلسل إضافي
        public String reason = "";

        public String key() { return r1 + "," + c1 + ">" + r2 + "," + c2; }
    }

    /** بذرة حتمية من محتوى اللوحة. */
    public static long boardSeed(int[][] g) {
        long h = 1469598103934665603L;
        for (int[] row : g) for (int v : row) { h ^= (v + 100); h *= 1099511628211L; }
        return h;
    }

    /** خلايا داخلة في أي تطابق 3+ أفقي/رأسي. */
    public static boolean[][] findMatches(int[][] g) {
        int R = g.length, C = g[0].length;
        boolean[][] m = new boolean[R][C];
        for (int r = 0; r < R; r++) {
            int run = 1;
            for (int c = 1; c <= C; c++) {
                if (c < C && isPiece(g[r][c]) && g[r][c] == g[r][c - 1]) run++;
                else {
                    if (run >= 3 && isPiece(g[r][c - 1]))
                        for (int k = c - run; k < c; k++) m[r][k] = true;
                    run = 1;
                }
            }
        }
        for (int c = 0; c < C; c++) {
            int run = 1;
            for (int r = 1; r <= R; r++) {
                if (r < R && isPiece(g[r][c]) && g[r][c] == g[r - 1][c]) run++;
                else {
                    if (run >= 3 && isPiece(g[r - 1][c]))
                        for (int k = r - run; k < r; k++) m[k][c] = true;
                    run = 1;
                }
            }
        }
        return m;
    }

    static int maxRunLength(int[][] g) {
        int R = g.length, C = g[0].length, best = 0;
        for (int r = 0; r < R; r++) {
            int run = 1;
            for (int c = 1; c <= C; c++) {
                if (c < C && isPiece(g[r][c]) && g[r][c] == g[r][c - 1]) run++;
                else { if (isPiece(g[r][c - 1])) best = Math.max(best, run); run = 1; }
            }
        }
        for (int c = 0; c < C; c++) {
            int run = 1;
            for (int r = 1; r <= R; r++) {
                if (r < R && isPiece(g[r][c]) && g[r][c] == g[r - 1][c]) run++;
                else { if (isPiece(g[r - 1][c])) best = Math.max(best, run); run = 1; }
            }
        }
        return best;
    }

    static int countTrue(boolean[][] m) {
        int n = 0; for (boolean[] row : m) for (boolean b : row) if (b) n++;
        return n;
    }

    /** أهداف (صناديق/أبواب) مجاورة لخلايا منفجرة — تُحسب مرة واحدة لكل هدف. */
    static int targetsAdjacent(int[][] g, boolean[][] m) {
        int R = g.length, C = g[0].length, n = 0;
        boolean[][] seen = new boolean[R][C];
        int[][] d = {{1,0},{-1,0},{0,1},{0,-1}};
        for (int r = 0; r < R; r++) for (int c = 0; c < C; c++) if (m[r][c]) {
            for (int[] dd : d) {
                int rr = r + dd[0], cc = c + dd[1];
                if (rr >= 0 && cc >= 0 && rr < R && cc < C
                        && isTarget(g[rr][cc]) && !seen[rr][cc]) {
                    seen[rr][cc] = true; n++;
                }
            }
        }
        return n;
    }

    /** جاذبية: القطع تسقط داخل مقاطع العمود بين العوائق/الأبواب الثابتة. */
    static void applyGravity(int[][] g) {
        int R = g.length, C = g[0].length;
        for (int c = 0; c < C; c++) {
            int write = R - 1;
            for (int r = R - 1; r >= 0; r--) {
                if (isTarget(g[r][c]) || g[r][c] == UNKNOWN) { write = r - 1; continue; }
                if (isPiece(g[r][c])) {
                    int v = g[r][c];
                    if (write != r) { g[write][c] = v; g[r][c] = EMPTY; }
                    write--;
                }
            }
        }
    }

    static int[][] copy(int[][] g) {
        int[][] o = new int[g.length][];
        for (int i = 0; i < g.length; i++) o[i] = g[i].clone();
        return o;
    }

    /**
     * محاكاة كاملة بعد تبديل: انفجار أول حتمي، ثم cascades بقطع نازلة عشوائية
     * من مولّد بذرة معطاة. ترجع [إجمالي المنفجر، عدد الـcascades الإضافية،
     * عدد الحركات المتاحة في اللوحة النهائية].
     */
    static double[] simulate(int[][] start, int palette, Random rnd) {
        int[][] g = copy(start);
        int total = 0, cascades = 0;
        for (int step = 0; step < 12; step++) {
            boolean[][] m = findMatches(g);
            int n = countTrue(m);
            if (n == 0) break;
            if (step > 0) cascades++;
            total += n;
            for (int r = 0; r < g.length; r++)
                for (int c = 0; c < g[0].length; c++)
                    if (m[r][c]) g[r][c] = EMPTY;
            applyGravity(g);
            // قطع نازلة جديدة (عشوائية اللعبة) — من نفس لوحة الألوان
            for (int r = 0; r < g.length; r++)
                for (int c = 0; c < g[0].length; c++)
                    if (g[r][c] == EMPTY) g[r][c] = rnd.nextInt(Math.max(2, palette));
        }
        return new double[]{total, cascades, countPotentialMoves(g)};
    }

    /** هل الخلية جزء من تطابق 3+؟ (فحص محلي سريع حول الخلية فقط) */
    static boolean matchAt(int[][] g, int r, int c) {
        int v = g[r][c];
        if (!isPiece(v)) return false;
        int R = g.length, C = g[0].length, run = 1;
        for (int cc = c - 1; cc >= 0 && g[r][cc] == v; cc--) run++;
        for (int cc = c + 1; cc < C && g[r][cc] == v; cc++) run++;
        if (run >= 3) return true;
        run = 1;
        for (int rr = r - 1; rr >= 0 && g[rr][c] == v; rr--) run++;
        for (int rr = r + 1; rr < R && g[rr][c] == v; rr++) run++;
        return run >= 3;
    }

    /** عدد التبديلات التي تصنع تطابقًا — مقياس "الفرص المفتوحة". */
    public static int countPotentialMoves(int[][] g) {
        int R = g.length, C = g[0].length, n = 0;
        int[][] d = {{0,1},{1,0}};
        for (int r = 0; r < R; r++) for (int c = 0; c < C; c++) {
            if (!isPiece(g[r][c])) continue;
            for (int[] dd : d) {
                int rr = r + dd[0], cc = c + dd[1];
                if (rr >= R || cc >= C || !isPiece(g[rr][cc])) continue;
                if (g[r][c] == g[rr][cc]) continue;
                swap(g, r, c, rr, cc);
                if (matchAt(g, r, c) || matchAt(g, rr, cc)) n++;
                swap(g, r, c, rr, cc);
            }
        }
        return n;
    }

    static void swap(int[][] g, int r1, int c1, int r2, int c2) {
        int t = g[r1][c1]; g[r1][c1] = g[r2][c2]; g[r2][c2] = t;
    }

    /**
     * تقييم كل الحركات الممكنة وترتيبها تنازليًا.
     * simulations: عدد سيناريوهات Monte Carlo لكل حركة (مثلًا 40).
     * blacklist: مفاتيح حركات فشلت على نفس اللوحة (قراءة خاطئة غالبًا).
     */
    public static List<Move> evaluate(int[][] grid, int palette, int simulations,
                                      java.util.Set<String> blacklist) {
        int R = grid.length, C = grid[0].length;
        long seed = boardSeed(grid);
        List<Move> out = new ArrayList<>();
        int[][] dirs = {{0,1},{1,0}};
        for (int r = 0; r < R; r++) for (int c = 0; c < C; c++) {
            if (!isPiece(grid[r][c])) continue;
            for (int[] d : dirs) {
                int rr = r + d[0], cc = c + d[1];
                if (rr >= R || cc >= C || !isPiece(grid[rr][cc])) continue;
                if (grid[r][c] == grid[rr][cc]) continue;
                Move mv = new Move();
                mv.r1 = r; mv.c1 = c; mv.r2 = rr; mv.c2 = cc;
                if (blacklist != null && blacklist.contains(mv.key())) continue;
                int[][] g = copy(grid);
                swap(g, r, c, rr, cc);
                boolean[][] m = findMatches(g);
                mv.immediateCleared = countTrue(m);
                if (mv.immediateCleared == 0) continue;
                mv.maxRun = maxRunLength(g);
                mv.targetsHit = targetsAdjacent(g, m);

                // Monte Carlo: نفس الحركة، قطع نازلة مختلفة كل مرة.
                // بذرة كل سيناريو مشتقة من اللوحة+الحركة+رقم السيناريو: حتمية تمامًا.
                int sims = Math.max(1, simulations);
                double[] totals = new double[sims];
                double sumNext = 0, sumCascade = 0;
                for (int s = 0; s < sims; s++) {
                    Random rnd = new Random(seed ^ (mv.key().hashCode() * 1000003L) ^ (s * 2654435761L));
                    double[] res = simulate(g, palette, rnd);
                    totals[s] = res[0];
                    if (res[1] > 0) sumCascade++;
                    sumNext += res[2];
                }
                Arrays.sort(totals);
                double mean = 0; for (double t : totals) mean += t;
                mean /= sims;
                double var = 0; for (double t : totals) var += (t - mean) * (t - mean);
                mv.meanTotal = mean;
                mv.stdDev = Math.sqrt(var / sims);
                mv.p10Total = totals[Math.max(0, (int) Math.floor(sims * 0.10))];
                mv.meanNextMoves = sumNext / sims;
                mv.cascadeChance = sumCascade / sims;

                // الدرجة: مؤكد أولًا، ثم متوسط/حد أدنى، وخصم على التذبذب (الحظ)،
                // ومكافأة فتح فرص متعددة وضرب الأهداف وصنع قنابل.
                double score = mv.immediateCleared * 10.0
                        + mv.targetsHit * 22.0
                        + (mv.maxRun >= 5 ? 90 : mv.maxRun == 4 ? 40 : 0)
                        + mv.meanTotal * 6.0
                        + mv.p10Total * 7.0
                        - mv.stdDev * 4.0
                        + mv.meanNextMoves * 2.5
                        + mv.cascadeChance * 6.0;
                mv.score = score;
                mv.reason = buildReason(mv);
                out.add(mv);
            }
        }
        out.sort((a, b) -> Double.compare(b.score, a.score));
        return out;
    }

    private static String buildReason(Move mv) {
        StringBuilder s = new StringBuilder();
        s.append("انفجار مؤكد ").append(mv.immediateCleared);
        if (mv.maxRun >= 4) s.append(" + صف ").append(mv.maxRun).append(" (قنبلة)");
        if (mv.targetsHit > 0) s.append(" + يضرب ").append(mv.targetsHit).append(" هدف");
        s.append(String.format(java.util.Locale.US,
                " • متوسط المحاكاة %.1f (حد أدنى %.0f، تذبذب %.1f) • فرص تالية %.1f",
                mv.meanTotal, mv.p10Total, mv.stdDev, mv.meanNextMoves));
        return s.toString();
    }
}
