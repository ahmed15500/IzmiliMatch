package com.ahmed.izmilimatch;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** واجهة عربية RTL: حالة حية، معايرة، تشغيل/إيقاف، وشرح خصوصية صريح. */
public class MainActivity extends Activity {
    private TextView statusView;
    private TextView updateStatusView;
    private final Handler handler = new Handler();
    private EditText etLeft, etTop, etRight, etBottom, etRows, etCols,
            etSpeed, etSims, etPackage;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(36, 36, 36, 36);

        root.addView(title("🧩 IzmiliMatch"));
        root.addView(body("محرك Matching Story داخل التليفون: بيقرأ اللوحة بلقطات مصغّرة "
                + "في الذاكرة فقط (لا حفظ ولا إرسال)، بيحاكي الحركات وبيختار الأثبت، "
                + "وبينفّذ بسحبة بين خليتين. لا يقرأ محتوى أي شاشة، ومش بينقر أي زر "
                + "شراء أو عرض — لو الشاشة مش لوحة بيقف وينتظر."));

        statusView = body("");
        statusView.setBackgroundColor(0xFFE8EEF7);
        statusView.setPadding(24, 18, 24, 18);
        root.addView(statusView);

        root.addView(section("١) التفعيل"));
        root.addView(button("تفعيل خدمة إمكانية الوصول", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        root.addView(button("سماح الظهور فوق التطبيقات (زر الإيقاف العائم)", v -> {
            if (Build.VERSION.SDK_INT >= 23) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            }
        }));

        root.addView(section("٢) حزمة اللعبة"));
        root.addView(body("اضغط «التقاط» وبعدين افتح اللعبة: هيلتقط اسم حزمتها بس، "
                + "وبعدها الخدمة تتقيّد بيها ومش هيشتغل على أي تطبيق تاني."));
        etPackage = field("اسم الحزمة (يتملى بالالتقاط)", Config.targetPackage(this), false);
        root.addView(etPackage);
        root.addView(button("🎯 التقاط حزمة اللعبة", v -> {
            MatchService svc = MatchService.instance;
            if (svc == null) { toast("فعّل خدمة إمكانية الوصول الأول"); return; }
            svc.armCapture();
            toast("افتح اللعبة دلوقتي");
        }));
        root.addView(button("حفظ اسم الحزمة يدويًا", v -> {
            Config.setTargetPackage(this, etPackage.getText().toString());
            MatchService svc = MatchService.instance;
            if (svc != null) svc.applyPackageRestriction();
            toast("اتحفظت");
        }));

        root.addView(section("٣) معايرة اللوحة"));
        root.addView(body("مستطيل اللوحة كنسب مئوية من الشاشة. الافتراضي من لقطة "
                + "board18 (لوحة ٨×٩). عدّل لو اللوحة عندك مختلفة، واحفظ."));
        etLeft = field("يسار %", pct(Config.left(this)), true); root.addView(etLeft);
        etTop = field("أعلى %", pct(Config.top(this)), true); root.addView(etTop);
        etRight = field("يمين %", pct(Config.right(this)), true); root.addView(etRight);
        etBottom = field("أسفل %", pct(Config.bottom(this)), true); root.addView(etBottom);
        etRows = field("صفوف", String.valueOf(Config.rows(this)), true); root.addView(etRows);
        etCols = field("أعمدة", String.valueOf(Config.cols(this)), true); root.addView(etCols);
        etSpeed = field("سرعة ١-١٠", String.valueOf(Config.speed(this)), true); root.addView(etSpeed);
        etSims = field("محاكاة لكل حركة (Monte Carlo)",
                String.valueOf(Config.simulations(this)), true); root.addView(etSims);
        root.addView(button("حفظ المعايرة", v -> saveCalibration()));
        root.addView(button("🎨 معايرة الألوان من اللوحة الحالية", v -> {
            saveCalibration();
            MatchService svc = MatchService.instance;
            if (svc == null) { toast("فعّل خدمة إمكانية الوصول الأول"); return; }
            toast("ارجع للعبة وخلي اللوحة ظاهرة — هتتلقط لقطة واحدة للمعايرة");
            handler.postDelayed(() -> svc.takeShot(true), 2500);
        }));
        root.addView(button("إرجاع الألوان الافتراضية", v -> {
            Config.setColors(this, Config.DEFAULT_COLORS);
            toast("رجعت الألوان الافتراضية");
        }));

        root.addView(section("٤) اللعب"));
        root.addView(body("عن العشوائية: القطع النازلة بعد كل انفجار عشوائية من اللعبة، "
                + "فمفيش حركة مضمونة. المحرك بيجرّب كل حركة عشرات المرات بقطع نازلة "
                + "مختلفة (Monte Carlo) وبيفضّل اللي متوسطها عالي وحدّها الأدنى كويس "
                + "وتذبذبها قليل وبتفتح فرص تالية — مش اللي تعتمد على حظ قطعة واحدة. "
                + "ونفس اللوحة بتدي نفس القرار دايمًا (مفيش عشوائية من عندنا)."));
        root.addView(button("▶ تشغيل", v -> {
            saveCalibration();
            MatchService svc = MatchService.instance;
            if (svc == null) { toast("فعّل خدمة إمكانية الوصول الأول"); return; }
            svc.startEngine();
            toast("شغّال — افتح اللعبة والعب، وزر الإيقاف العائم فوق");
        }));
        root.addView(button("⏹ إيقاف فوري", v -> {
            MatchService svc = MatchService.instance;
            if (svc != null) svc.stopEngine("اتوقف من الواجهة");
        }));

        root.addView(section("٥) التحديثات"));
        root.addView(body("اضغط الزر في أي وقت للبحث عن آخر تحديث فورًا — "
                + "مش لازم تقفل وتفتح. ولو في نسخة أحدث هتتنزّل من جوه البرنامج "
                + "نفسه ويفتح المثبّت، من غير متصفح."));
        updateStatusView = body("لسه ما اتعملش بحث يدوي عن تحديث.");
        updateStatusView.setBackgroundColor(0xFFE8EEF7);
        updateStatusView.setPadding(24, 18, 24, 18);
        root.addView(updateStatusView);
        root.addView(button("🔄 البحث عن آخر تحديث", v ->
                UpdateChecker.checkManually(this,
                        text -> updateStatusView.setText(text))));

        root.addView(section("الخصوصية والحدود"));
        root.addView(body("• لقطات مصغّرة في الذاكرة فقط، تُحلَّل وتُرمى: لا حفظ ولا إرسال.\n"
                + "• canRetrieveWindowContent=false: لا قراءة لنصوص أو محتوى أي شاشة.\n"
                + "• الإنترنت فقط لفحص/تنزيل تحديثات التطبيق من GitHub Releases (عند الفتح أو بزر البحث)، والتنزيل من جوه البرنامج.\n"
                + "• ممنوع الشراء: لا نقر على أي زر شراء/عرض/تأكيد؛ أي شاشة غير اللوحة = وقوف وانتظار.\n"
                + "• القراءة بالألوان تقريبية: لو المعايرة غلط هتقف الحركات أو تخطئ — عايِر على تليفونك.\n"
                + "• استخدام أتمتة في لعبة قد يخالف شروطها وقد يعرض الحساب لعقوبة — القرار والمسؤولية عليك."));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        UpdateChecker.check(this);
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(ticker);
        etPackage.setText(Config.targetPackage(this));
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    private void refreshStatus() {
        String svc = MatchService.instance == null
                ? "⚠ خدمة إمكانية الوصول مش مفعّلة" : "✓ الخدمة مفعّلة";
        String pkg = Config.targetPackage(this);
        statusView.setText(svc
                + "\nالحزمة المستهدفة: " + (pkg.isEmpty() ? "(لسه ما اتلقطتش)" : pkg)
                + "\n" + MatchService.statusLine());
    }

    private void saveCalibration() {
        try {
            Config.saveCalibration(this,
                    parsePct(etLeft), parsePct(etTop),
                    parsePct(etRight), parsePct(etBottom),
                    Integer.parseInt(etRows.getText().toString().trim()),
                    Integer.parseInt(etCols.getText().toString().trim()),
                    Integer.parseInt(etSpeed.getText().toString().trim()),
                    Integer.parseInt(etSims.getText().toString().trim()));
            toast("اتحفظت المعايرة");
        } catch (Exception e) {
            toast("في قيمة مش مظبوطة — راجع الأرقام");
        }
    }

    private static String pct(float v) {
        return String.format(Locale.US, "%.1f", v * 100);
    }

    private static float parsePct(EditText et) {
        return Float.parseFloat(et.getText().toString().trim()) / 100f;
    }

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(26); t.setPadding(0, 0, 0, 12);
        return t;
    }

    private TextView section(String s) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(19); t.setPadding(0, 28, 0, 8);
        return t;
    }

    private TextView body(String s) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(15); t.setPadding(0, 4, 0, 10);
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    private Button button(String s, View.OnClickListener cb) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(16);
        b.setOnClickListener(cb);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 6, 0, 6);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText field(String hint, String value, boolean numeric) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setTextSize(16);
        if (numeric)
            et.setInputType(InputType.TYPE_CLASS_NUMBER
                    | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 4, 0, 4);
        et.setLayoutParams(lp);
        return et;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
