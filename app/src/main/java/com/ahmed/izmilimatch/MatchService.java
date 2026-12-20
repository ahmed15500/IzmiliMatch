package com.ahmed.izmilimatch;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * خدمة إمكانية الوصول + محرك اللعب داخل التليفون.
 *
 * الخصوصية (صريحة):
 * - canRetrieveWindowContent=false: لا قراءة لنصوص/محتوى أي شاشة إطلاقًا.
 * - اللقطات مصغّرة، في الذاكرة فقط، تُحلَّل وتُرمى فورًا: لا حفظ ولا إرسال.
 * - أحداث النافذة تُستخدم فقط لمعرفة اسم حزمة التطبيق في المقدمة؛ وبعد التقاط
 *   حزمة اللعبة تُقيَّد الخدمة بها (packageNames) فلا تصلها أحداث غيرها.
 * - لا نقر على أي زر شراء/عرض/تأكيد: الحركة الوحيدة سحبة بين خليتين داخل
 *   مستطيل اللوحة المعايَر، وفقط عندما تُقرأ لوحة بثقة كافية. أي شاشة أخرى
 *   (قائمة/عرض/شراء/فوز/خسارة) = توقف وانتظار، بلا أي لمس.
 */
public class MatchService extends AccessibilityService {
    public static volatile MatchService instance;
    public static volatile boolean running = false;
    public static volatile String status = "واقف";
    public static volatile String lastMove = "";
    public static volatile double fps = 0;
    /** التقاط حزمة: يُفعَّل من الواجهة، أول تطبيق غريب يظهر يُحفظ كهدف. */
    public static volatile boolean captureArmed = false;
    public static volatile String foregroundPackage = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Executor mainExec = r -> handler.post(r);
    private boolean shotInFlight = false;
    private long lastShotAt = 0;
    private long lastHash = Long.MIN_VALUE;
    private int stableCount = 0;
    private long lastMoveAt = 0;
    private int noMoveStreak = 0;
    private long blacklistSeed = Long.MIN_VALUE;
    private final Set<String> blacklist = new HashSet<>();
    private String pendingMoveKey = null;
    private long pendingSeed = Long.MIN_VALUE;

    private WindowManager wm;
    private View overlay;
    private TextView overlayStatus;

    // ---------- دورة حياة الخدمة ----------
    @Override
    protected void onServiceConnected() {
        instance = this;
        applyPackageRestriction();
        status = "الخدمة مفعّلة — جاهز";
    }

    @Override
    public void onDestroy() {
        stopEngine("الخدمة اتقفلت");
        hideOverlay();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {}

    /** تقييد الخدمة بحزمة اللعبة متى عُرفت؛ قبلها فارغة (فحص في الكود). */
    public void applyPackageRestriction() {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            String target = Config.targetPackage(this);
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            info.packageNames = target.isEmpty() ? null : new String[]{target};
            info.flags &= ~AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            setServiceInfo(info);
        } catch (Exception ignored) {}
    }

    /** فك التقييد مؤقتًا لالتقاط حزمة جديدة. */
    public void armCapture() {
        captureArmed = true;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) { info.packageNames = null; setServiceInfo(info); }
        } catch (Exception ignored) {}
        status = "افتح اللعبة دلوقتي — هالتقط اسم حزمتها بس";
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        // اسم الحزمة فقط — لا محتوى، ولا يُحفظ إلا عند الالتقاط الصريح
        if (captureArmed
                && !pkg.equals(getPackageName())
                && !pkg.equals("com.android.systemui")
                && !pkg.startsWith("com.google.android.inputmethod")) {
            captureArmed = false;
            Config.setTargetPackage(this, pkg);
            foregroundPackage = pkg;
            applyPackageRestriction();
            status = "اتلقطت حزمة اللعبة: " + pkg + " — الخدمة اتقيّدت بيها";
            return;
        }
        foregroundPackage = pkg;
    }

    // ---------- تشغيل/إيقاف ----------
    public synchronized void startEngine() {
        if (running) return;
        if (Config.targetPackage(this).isEmpty()) {
            status = "لازم تلتقط حزمة اللعبة الأول (زر الالتقاط) — مش هشتغل على أي تطبيق";
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            status = "محتاج أندرويد 11 أو أحدث (لقطات إمكانية الوصول)";
            return;
        }
        running = true;
        noMoveStreak = 0;
        stableCount = 0;
        lastHash = Long.MIN_VALUE;
        status = "شغّال — بقرأ اللوحة";
        showOverlay();
        handler.post(this::loop);
    }

    public synchronized void stopEngine(String why) {
        running = false;
        status = why;
        handler.removeCallbacksAndMessages(null);
        updateOverlay();
    }

    private void loop() {
        if (!running) return;
        String target = Config.targetPackage(this);
        String fg = foregroundPackage;
        // لو تطبيق تاني معروف في المقدمة: لا لقطة ولا لمس
        if (!fg.isEmpty() && !target.isEmpty()
                && !fg.equals(target) && !fg.equals(getPackageName())) {
            status = "اللعبة مش في المقدمة — واقف ومش بلمس حاجة";
            updateOverlay();
            handler.postDelayed(this::loop, 800);
            return;
        }
        if (shotInFlight) { handler.postDelayed(this::loop, 80); return; }
        takeShot(false);
    }

    /** لقطة واحدة: للعب (calibrateOnly=false) أو لمعايرة الألوان. */
    public void takeShot(boolean calibrateOnly) {
        if (shotInFlight) return;
        shotInFlight = true;
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExec, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult result) {
                    shotInFlight = false;
                    try {
                        HardwareBuffer hb = result.getHardwareBuffer();
                        Bitmap hw = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                        Bitmap bmp = null;
                        if (hw != null) {
                            bmp = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle();
                        }
                        hb.close();
                        if (bmp != null) {
                            int fullW = bmp.getWidth(), fullH = bmp.getHeight();
                            // تصغير فوري: التحليل على نسخة صغيرة في الذاكرة فقط
                            int w = Math.min(720, fullW);
                            int h = Math.max(1, fullH * w / Math.max(1, fullW));
                            Bitmap small = Bitmap.createScaledBitmap(bmp, w, h, true);
                            bmp.recycle();
                            if (calibrateOnly) calibrateColors(small);
                            else analyzeAndAct(small, fullW, fullH);
                            small.recycle(); // تُرمى — لا حفظ ولا إرسال
                        }
                    } catch (Exception e) {
                        status = "تحليل اللقطة فشل — هحاول تاني";
                    }
                    long now = System.currentTimeMillis();
                    if (lastShotAt > 0) fps = 1000.0 / Math.max(1, now - lastShotAt);
                    lastShotAt = now;
                    updateOverlay();
                    if (running && !calibrateOnly)
                        handler.postDelayed(MatchService.this::loop, 160);
                }

                @Override
                public void onFailure(int errorCode) {
                    shotInFlight = false;
                    status = "اللقطة اترفضت (كود " + errorCode + ") — واقف مكاني";
                    updateOverlay();
                    if (running && !calibrateOnly)
                        handler.postDelayed(MatchService.this::loop, 900);
                }
            });
        } catch (Exception e) {
            shotInFlight = false;
            status = "اللقطة فشلت — واقف مكاني";
            if (running && !calibrateOnly) handler.postDelayed(this::loop, 900);
        }
    }

    // ---------- قراءة اللوحة ----------
    static final class Reading {
        int[][] grid;
        double confidence; // نسبة خلايا صُنّفت بثقة
        double pieceRatio; // نسبة خلايا قطع عادية
    }

    Reading readBoard(Bitmap small) {
        Context ctx = this;
        int rows = Config.rows(ctx), cols = Config.cols(ctx);
        int[] refs = Config.colors(ctx);
        float l = Config.left(ctx) * small.getWidth();
        float t = Config.top(ctx) * small.getHeight();
        float r = Config.right(ctx) * small.getWidth();
        float b = Config.bottom(ctx) * small.getHeight();
        float cw = (r - l) / cols, ch = (b - t) / rows;
        int[][] grid = new int[rows][cols];
        int confident = 0, pieces = 0;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                float cx = l + (col + 0.5f) * cw;
                float cy = t + (row + 0.5f) * ch;
                int[] cell = classifyCell(small, cx, cy, cw, ch, refs);
                grid[row][col] = cell[0];
                if (cell[1] == 1) confident++;
                if (BoardEngine.isPiece(cell[0])) pieces++;
            }
        }
        Reading rd = new Reading();
        rd.grid = grid;
        rd.confidence = (double) confident / (rows * cols);
        rd.pieceRatio = (double) pieces / (rows * cols);
        return rd;
    }

    /**
     * تصنيف خلية من عيّنات داخلها: أبيض غالب = باب، برتقالي-بني موحّد = صندوق،
     * غير ذلك أقرب لون مرجعي لمتوسط البكسلات المشبعة. يرجع [القيمة، واثق؟].
     */
    static int[] classifyCell(Bitmap bmp, float cx, float cy, float cw, float ch, int[] refs) {
        int white = 0, crate = 0, n = 0;
        long sr = 0, sg = 0, sb = 0, sat = 0;
        for (int iy = -3; iy <= 3; iy++) {
            for (int ix = -3; ix <= 3; ix++) {
                int x = Math.round(cx + ix * cw * 0.11f);
                int y = Math.round(cy + iy * ch * 0.11f);
                if (x < 0 || y < 0 || x >= bmp.getWidth() || y >= bmp.getHeight()) continue;
                int p = bmp.getPixel(x, y);
                int R = Color.red(p), G = Color.green(p), B = Color.blue(p);
                n++;
                int mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B));
                if (mn > 205 && mx - mn < 45) white++;
                if (R > 140 && R < 240 && G > 70 && G < 165 && B < 100 && R > G + 35) crate++;
                if (mx - mn > 45 && mx > 70) { sr += R; sg += G; sb += B; sat++; }
            }
        }
        if (n == 0) return new int[]{BoardEngine.UNKNOWN, 0};
        if (white >= n * 0.45) return new int[]{BoardEngine.DOOR, 1};
        if (crate >= n * 0.55) return new int[]{BoardEngine.OBSTACLE, 1};
        if (sat < n * 0.15) return new int[]{BoardEngine.UNKNOWN, 0};
        int ar = (int) (sr / sat), ag = (int) (sg / sat), ab = (int) (sb / sat);
        int best = -1; double bestD = 1e18;
        for (int i = 0; i < refs.length; i++) {
            double d = colorDist(ar, ag, ab,
                    Color.red(refs[i]), Color.green(refs[i]), Color.blue(refs[i]));
            if (d < bestD) { bestD = d; best = i; }
        }
        // مسافة لونية مرجحة (الأخضر أهم بصريًا)
        return new int[]{best, bestD < 110 ? 1 : 0};
    }

    static double colorDist(int r1, int g1, int b1, int r2, int g2, int b2) {
        double dr = r1 - r2, dg = g1 - g2, db = b1 - b2;
        return Math.sqrt(0.30 * dr * dr + 0.59 * dg * dg + 0.11 * db * db);
    }

    /** hash مصغّر لمنطقة اللوحة فقط — لكشف استقرار الشاشة. */
    long boardHash(Bitmap small) {
        float l = Config.left(this) * small.getWidth();
        float t = Config.top(this) * small.getHeight();
        float r = Config.right(this) * small.getWidth();
        float b = Config.bottom(this) * small.getHeight();
        long h = 1469598103934665603L;
        for (int iy = 0; iy < 18; iy++) {
            for (int ix = 0; ix < 32; ix++) {
                int x = Math.min(small.getWidth() - 1,
                        Math.round(l + (r - l) * ix / 31f));
                int y = Math.min(small.getHeight() - 1,
                        Math.round(t + (b - t) * iy / 17f));
                int p = small.getPixel(x, y);
                int gray = (Color.red(p) * 30 + Color.green(p) * 59 + Color.blue(p) * 11) / 100;
                h ^= (gray >> 3); // تكميم خشن: تجاهل وميض بسيط
                h *= 1099511628211L;
            }
        }
        return h;
    }

    // ---------- القرار والتنفيذ ----------
    private void analyzeAndAct(Bitmap small, int fullW, int fullH) {
        if (!running) return;
        long hash = boardHash(small);
        if (hash == lastHash) stableCount++; else { stableCount = 0; lastHash = hash; }

        Reading rd = readBoard(small);
        // بوابة الأمان: ليست لوحة بثقة كافية = شاشة قائمة/عرض/شراء/نهاية.
        // لا لمس إطلاقًا — ننتظر فقط حتى ترجع اللوحة (المستخدم يغلق أي عرض بنفسه).
        if (rd.confidence < 0.72 || rd.pieceRatio < 0.35) {
            status = String.format(java.util.Locale.US,
                    "دي مش لوحة لعب (ثقة القراءة %.0f%%) — واقف، مش هنقر أي زر",
                    rd.confidence * 100);
            return;
        }
        // انتظار استقرار الشاشة (انتهاء الأنيميشن) قبل أي حركة
        if (stableCount < 1) { status = "اللوحة بتتحرك — مستني تستقر"; return; }
        long now = System.currentTimeMillis();
        if (now - lastMoveAt < Config.moveDelayMs(this)) {
            status = "مستني إيقاع السرعة…";
            return;
        }

        long seed = BoardEngine.boardSeed(rd.grid);
        if (seed != blacklistSeed) { blacklist.clear(); blacklistSeed = seed; }
        // نفس اللوحة بعد حركة = الحركة فشلت (قراءة خاطئة غالبًا): احظرها وجرّب غيرها
        if (pendingMoveKey != null && seed == pendingSeed) {
            blacklist.add(pendingMoveKey);
            status = "الحركة اللي فاتت ما نفّذتش — هجرّب بديل";
        }
        pendingMoveKey = null;

        List<BoardEngine.Move> moves = BoardEngine.evaluate(
                rd.grid, Config.colors(this).length,
                Config.simulations(this), blacklist);
        if (moves.isEmpty()) {
            noMoveStreak++;
            status = "مفيش حركة متاحة في القراءة الحالية (" + noMoveStreak + ")";
            if (noMoveStreak >= 6) {
                stopEngine("وقفت: مفيش حركات — يمكن اللوحة محتاجة معايرة أو خلط من اللعبة");
            }
            return;
        }
        noMoveStreak = 0;
        BoardEngine.Move mv = moves.get(0);
        lastMove = "حركة: (" + (mv.r1 + 1) + "," + (mv.c1 + 1) + ") ↔ ("
                + (mv.r2 + 1) + "," + (mv.c2 + 1) + ") — " + mv.reason;
        status = "بنفّذ أفضل حركة ثابتة (مش معتمدة على الحظ)";

        // إحداثيات الشاشة الكاملة من نسب المعايرة
        float l = Config.left(this), t = Config.top(this);
        float cw = (Config.right(this) - l) / Config.cols(this);
        float ch = (Config.bottom(this) - t) / Config.rows(this);
        float x1 = (l + (mv.c1 + 0.5f) * cw) * fullW;
        float y1 = (t + (mv.r1 + 0.5f) * ch) * fullH;
        float x2 = (l + (mv.c2 + 0.5f) * cw) * fullW;
        float y2 = (t + (mv.r2 + 0.5f) * ch) * fullH;
        pendingMoveKey = mv.key();
        pendingSeed = seed;
        lastMoveAt = now;
        stableCount = 0;
        lastHash = Long.MIN_VALUE;
        swipe(x1, y1, x2, y2);
    }

    private void swipe(float x1, float y1, float x2, float y2) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 180))
                .build();
        dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) {
                status = "اتنفّذت السحبة — مستني اللوحة تستقر";
                updateOverlay();
            }
            @Override public void onCancelled(GestureDescription g) {
                status = "السحبة اتلغت من النظام";
                updateOverlay();
            }
        }, handler);
    }

    /** معايرة ألوان: تجميع ألوان مراكز الخلايا الحالية في مراجع جديدة. */
    private void calibrateColors(Bitmap small) {
        int rows = Config.rows(this), cols = Config.cols(this);
        float l = Config.left(this) * small.getWidth();
        float t = Config.top(this) * small.getHeight();
        float cw = (Config.right(this) - Config.left(this)) * small.getWidth() / cols;
        float ch = (Config.bottom(this) - Config.top(this)) * small.getHeight() / rows;
        List<int[]> samples = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int x = Math.round(l + (col + 0.5f) * cw);
                int y = Math.round(t + (row + 0.5f) * ch);
                if (x < 0 || y < 0 || x >= small.getWidth() || y >= small.getHeight()) continue;
                int p = small.getPixel(x, y);
                int R = Color.red(p), G = Color.green(p), B = Color.blue(p);
                int mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B));
                if (mx - mn < 60 || mx < 80) continue; // تجاهل خلفية/باب/صندوق باهت
                samples.add(new int[]{R, G, B});
            }
        }
        // تجميع بسيط: مركز جديد لو بعيد عن كل المراكز الحالية
        List<double[]> centers = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (int[] s : samples) {
            int best = -1; double bestD = 1e18;
            for (int i = 0; i < centers.size(); i++) {
                double[] c = centers.get(i);
                double d = colorDist(s[0], s[1], s[2], (int) c[0], (int) c[1], (int) c[2]);
                if (d < bestD) { bestD = d; best = i; }
            }
            if (best >= 0 && bestD < 55) {
                double[] c = centers.get(best);
                int n = counts.get(best);
                c[0] = (c[0] * n + s[0]) / (n + 1);
                c[1] = (c[1] * n + s[1]) / (n + 1);
                c[2] = (c[2] * n + s[2]) / (n + 1);
                counts.set(best, n + 1);
            } else if (centers.size() < 8) {
                centers.add(new double[]{s[0], s[1], s[2]});
                counts.add(1);
            }
        }
        // إبقاء المراكز ذات عيّنتين على الأقل (ضوضاء أقل)
        List<Integer> kept = new ArrayList<>();
        for (int i = 0; i < centers.size(); i++) {
            if (counts.get(i) >= 2) {
                double[] c = centers.get(i);
                kept.add(Color.rgb((int) c[0], (int) c[1], (int) c[2]));
            }
        }
        if (kept.size() >= 3) {
            int[] arr = new int[kept.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = kept.get(i);
            Config.setColors(this, arr);
            status = "اتعايرت الألوان: " + arr.length + " لون مرجعي من اللوحة الحالية";
        } else {
            status = "المعايرة ما لقيتش ألوان كفاية — اتأكد إن اللوحة ظاهرة والمستطيل مظبوط";
        }
        updateOverlay();
    }

    // ---------- زر إيقاف عائم + حالة حية ----------
    private void showOverlay() {
        if (overlay != null) { updateOverlay(); return; }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            status += " (من غير زر عائم: سماح الظهور فوق التطبيقات مش مفعّل)";
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xCC14243E);
        box.setPadding(18, 12, 18, 12);
        overlayStatus = new TextView(this);
        overlayStatus.setTextColor(0xFFFFFFFF);
        overlayStatus.setTextSize(13);
        Button stop = new Button(this);
        stop.setText("⏹ إيقاف فوري");
        stop.setTextColor(0xFFFFFFFF);
        stop.setBackgroundColor(0xFFC62828);
        stop.setOnClickListener(v -> {
            stopEngine("اتوقف بزر الإيقاف العائم");
            hideOverlay();
        });
        box.addView(overlayStatus);
        box.addView(stop);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 16; lp.y = 16;
        try {
            wm.addView(box, lp);
            overlay = box;
            updateOverlay();
        } catch (Exception e) {
            overlay = null;
        }
    }

    private void updateOverlay() {
        if (overlayStatus == null) return;
        handler.post(() -> {
            if (overlayStatus != null)
                overlayStatus.setText(statusLine());
        });
    }

    private void hideOverlay() {
        if (overlay != null && wm != null) {
            try { wm.removeView(overlay); } catch (Exception ignored) {}
        }
        overlay = null;
        overlayStatus = null;
    }

    public static String statusLine() {
        StringBuilder s = new StringBuilder(status);
        if (!lastMove.isEmpty()) s.append("\n").append(lastMove);
        if (running)
            s.append(String.format(java.util.Locale.US, "\n%.1f لقطة/ث", fps));
        return s.toString();
    }
}
