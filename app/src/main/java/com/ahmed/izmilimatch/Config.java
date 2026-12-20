package com.ahmed.izmilimatch;

import android.content.Context;
import android.content.SharedPreferences;

/** إعدادات المعايرة — كلها محلية على الجهاز (SharedPreferences). */
public final class Config {
    private Config() {}

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("izmilimatch", Context.MODE_PRIVATE);
    }

    // مستطيل اللوحة كنسب من الشاشة. الافتراضي من لقطة board18.jpg (720x324):
    // اللوحة تقريبًا x من 242 إلى 478، y من 13 إلى 311، شبكة 8 أعمدة × 9 صفوف.
    public static float left(Context c)   { return prefs(c).getFloat("left", 0.336f); }
    public static float top(Context c)    { return prefs(c).getFloat("top", 0.040f); }
    public static float right(Context c)  { return prefs(c).getFloat("right", 0.664f); }
    public static float bottom(Context c) { return prefs(c).getFloat("bottom", 0.960f); }
    public static int rows(Context c)     { return prefs(c).getInt("rows", 9); }
    public static int cols(Context c)     { return prefs(c).getInt("cols", 8); }

    /** سرعة 1..10 (أعلى = أسرع). */
    public static int speed(Context c) { return prefs(c).getInt("speed", 5); }
    public static int moveDelayMs(Context c) { return 2600 - speed(c) * 220; } // 2380..400
    public static int simulations(Context c) { return prefs(c).getInt("sims", 40); }

    /** حزمة اللعبة المستهدفة — فارغة حتى يلتقطها المستخدم أو يكتبها. */
    public static String targetPackage(Context c) {
        return prefs(c).getString("target_package", "");
    }
    public static void setTargetPackage(Context c, String pkg) {
        prefs(c).edit().putString("target_package", pkg == null ? "" : pkg.trim()).apply();
    }

    /**
     * ألوان مرجعية للقطع (ARGB). الافتراضي تقريبي من لقطات Matching Story،
     * وقابل لإعادة المعايرة من اللوحة الحالية بزر في الواجهة.
     */
    public static final int[] DEFAULT_COLORS = {
            0xFFD81F26, // أحمر (تفاح)
            0xFFF5C518, // أصفر
            0xFF2EB050, // أخضر
            0xFF2980DC, // أزرق
            0xFF934AC8, // بنفسجي
            0xFFF0821E, // برتقالي
            0xFF1EBEC8, // سماوي
            0xFFEB5AA0, // وردي
    };
    public static final String[] COLOR_NAMES = {
            "أحمر", "أصفر", "أخضر", "أزرق", "بنفسجي", "برتقالي", "سماوي", "وردي"
    };

    public static int[] colors(Context c) {
        String s = prefs(c).getString("colors", "");
        if (s == null || s.isEmpty()) return DEFAULT_COLORS.clone();
        String[] parts = s.split(",");
        int[] out = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) out[i] = (int) Long.parseLong(parts[i], 16);
            return out;
        } catch (NumberFormatException e) {
            return DEFAULT_COLORS.clone();
        }
    }

    public static void setColors(Context c, int[] colors) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < colors.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(Integer.toHexString(colors[i]));
        }
        prefs(c).edit().putString("colors", sb.toString()).apply();
    }

    public static void saveCalibration(Context c, float l, float t, float r, float b,
                                       int rows, int cols, int speed, int sims) {
        prefs(c).edit()
                .putFloat("left", clamp01(l)).putFloat("top", clamp01(t))
                .putFloat("right", clamp01(r)).putFloat("bottom", clamp01(b))
                .putInt("rows", Math.max(3, Math.min(16, rows)))
                .putInt("cols", Math.max(3, Math.min(16, cols)))
                .putInt("speed", Math.max(1, Math.min(10, speed)))
                .putInt("sims", Math.max(5, Math.min(200, sims)))
                .apply();
    }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
}
