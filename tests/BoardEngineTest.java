import com.ahmed.izmilimatch.BoardEngine;

import java.util.HashSet;
import java.util.List;

/** اختبار منطق بسيط بدون مكتبات: javac + java، يفشل بصوت عالٍ لو انكسر شيء. */
public class BoardEngineTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("فشل: " + name);
        System.out.println("✓ " + name);
    }

    public static void main(String[] args) {
        // لوحة: تبديل (0,2)<->(1,2) يصنع صفًا من 3 أحمر، وبديل آخر أضعف
        int[][] g = {
                {0, 0, 1, 2, 3},
                {1, 2, 0, 3, 1},
                {2, 3, 1, 0, 2},
                {3, 1, 2, 1, 3},
                {1, 3, 3, 2, 0},
        };
        List<BoardEngine.Move> moves = BoardEngine.evaluate(g, 4, 40, null);
        check(!moves.isEmpty(), "يوجد حركات");
        BoardEngine.Move best = moves.get(0);
        check(best.immediateCleared >= 3, "أفضل حركة تنفجر 3+ فورًا");
        check(best.meanTotal >= best.immediateCleared, "متوسط المحاكاة >= الانفجار المؤكد");
        check(best.p10Total <= best.meanTotal + 0.001, "p10 لا يتجاوز المتوسط");
        check(best.stdDev >= 0, "التذبذب محسوب");
        check(best.reason.contains("متوسط المحاكاة"), "السبب يشرح المحاكاة");

        // حتمية التخطيط: نفس اللوحة = نفس الحركة ونفس الدرجة تمامًا
        List<BoardEngine.Move> again = BoardEngine.evaluate(g, 4, 40, null);
        check(again.get(0).key().equals(best.key()), "نفس اللوحة = نفس الحركة (لا عشوائية تخطيط)");
        check(Math.abs(again.get(0).score - best.score) < 1e-9, "نفس اللوحة = نفس الدرجة");

        // حظر حركة فاشلة يختار بديلًا
        HashSet<String> bl = new HashSet<>();
        bl.add(best.key());
        List<BoardEngine.Move> alt = BoardEngine.evaluate(g, 4, 40, bl);
        check(alt.isEmpty() || !alt.get(0).key().equals(best.key()), "الحظر يستبعد الحركة الفاشلة");

        // صف 4 (قنبلة) + ضرب صندوق مجاور يتفوق على انفجار 3 عادي
        int[][] g2 = {
                {0, 0, 1, 0, 2, 3},
                {2, 90, 0, 4, 1, 2},
                {3, 4, 2, 3, 4, 0},
                {4, 1, 3, 0, 2, 4},
                {1, 3, 4, 2, 0, 1},
                {2, 0, 1, 4, 3, 2},
        };
        List<BoardEngine.Move> m2 = BoardEngine.evaluate(g2, 5, 40, null);
        check(!m2.isEmpty() && m2.get(0).maxRun >= 4, "حركة الصف-4 تُختار أولًا");
        check(m2.get(0).targetsHit >= 1, "ضرب الصندوق المجاور محسوب");

        // لوحة بلا حركات
        int[][] dead = {
                {0, 1, 2},
                {1, 2, 0},
                {2, 0, 1},
        };
        check(BoardEngine.evaluate(dead, 3, 10, null).isEmpty(), "لوحة ميتة = لا حركات");

        // أداء: لوحة 9x8 كاملة، 40 محاكاة/حركة — لازم تكون سريعة على التليفون
        int[][] big = new int[9][8];
        java.util.Random rnd = new java.util.Random(42);
        for (int r = 0; r < 9; r++)
            for (int c = 0; c < 8; c++) big[r][c] = rnd.nextInt(6);
        long t0 = System.nanoTime();
        List<BoardEngine.Move> bm = BoardEngine.evaluate(big, 6, 40, null);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("لوحة 9x8: " + bm.size() + " حركة قُيّمت في " + ms + "ms");
        check(ms < 3000, "الأداء مقبول (<3ث على الكمبيوتر، عادة أجزاء ثانية)");

        System.out.println("كل الاختبارات عدّت (" + checks + ")");
    }
}
