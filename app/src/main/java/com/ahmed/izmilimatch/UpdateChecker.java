package com.ahmed.izmilimatch;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * فحص تحديث ذاتي من GitHub Releases — الاستخدام الوحيد للإنترنت في التطبيق.
 * عند فتح التطبيق يفحص مرة واحدة بصمت، وزر «البحث عن آخر تحديث» في الواجهة
 * يفحص فورًا عند الضغط من غير قفل/فتح ويعرض النتيجة داخل التطبيق.
 * التنزيل كله من جوه البرنامج بـDownloadManager مع نسبة تقدّم، ثم يفتح
 * المثبّت — لا متصفح خارجي إطلاقًا. بدون مكتبات خارجية.
 */
public final class UpdateChecker {
    private static final String LATEST_URL =
            "https://api.github.com/repos/ahmed15500/IzmiliMatch/releases/latest";
    private static final String ALLOWED_DOWNLOAD_PREFIX =
            "https://github.com/ahmed15500/IzmiliMatch/";
    private static boolean checkedThisProcess = false;

    private UpdateChecker() {}

    /** حالة التحديث تُعرض داخل الواجهة (فحص/تنزيل/نتيجة). */
    public interface StatusListener { void onStatus(String text); }

    private static StatusListener statusListener;
    private static boolean checking = false;
    private static boolean downloading = false;

    private static void status(Activity activity, String text) {
        StatusListener l = statusListener;
        if (l != null) activity.runOnUiThread(() -> l.onStatus(text));
    }

    /** فحص يدوي فوري عند ضغط الزر — النتيجة دائمًا ظاهرة داخل التطبيق. */
    public static void checkManually(Activity activity, StatusListener listener) {
        statusListener = listener;
        if (downloading) { status(activity, "⏳ التحديث بيتنزّل دلوقتي… استنى لما يخلص."); return; }
        if (checking) { status(activity, "⏳ جارٍ البحث عن آخر تحديث…"); return; }
        checking = true;
        status(activity, "⏳ جارٍ البحث عن آخر تحديث على GitHub…");
        new Thread(() -> {
            try {
                JSONObject release = fetchLatestRelease();
                checking = false;
                if (release == null) {
                    status(activity, "⚠ ما قدرتش أوصل لGitHub — اتأكد من النت وجرّب تاني.");
                    return;
                }
                String tag = release.optString("tag_name", "");
                long remoteCode = parseVersionCode(tag);
                long currentCode = currentVersionCode(activity);
                if (remoteCode <= currentCode) {
                    status(activity, "✅ أنت على آخر نسخة (v" + currentCode + ").");
                    return;
                }
                String apkUrl = findApkUrl(release);
                if (apkUrl == null) {
                    status(activity, "⚠ في تحديث " + tag + " بس مفيش ملف APK مرفق في الإصدار.");
                    return;
                }
                status(activity, "🆕 يوجد تحديث " + tag + " (نسختك v" + currentCode
                        + ") — اضغط «تنزيل» وهيتنزّل من جوه البرنامج.");
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    showUpdateDialog(activity, tag, apkUrl);
                });
            } catch (Exception e) {
                checking = false;
                status(activity, "⚠ البحث عن التحديث فشل — اتأكد من النت وجرّب تاني.");
            }
        }, "izmilimatch-update-manual").start();
    }

    public static void check(Activity activity) {
        if (checkedThisProcess) return;
        checkedThisProcess = true;
        new Thread(() -> {
            try {
                JSONObject release = fetchLatestRelease();
                if (release == null) return;
                String tag = release.optString("tag_name", "");
                long remoteCode = parseVersionCode(tag);
                long currentCode = currentVersionCode(activity);
                if (remoteCode <= currentCode) return;
                String apkUrl = findApkUrl(release);
                if (apkUrl == null) return;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    showUpdateDialog(activity, tag, apkUrl);
                });
            } catch (Exception ignored) {
                // صامت: لا شبكة أو لا إصدارات بعد — التطبيق يكمل عادي
            }
        }, "izmilimatch-update-check").start();
    }

    private static JSONObject fetchLatestRelease() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(LATEST_URL).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("User-Agent", "IzmiliMatch");
        try {
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } finally {
            conn.disconnect();
        }
    }

    /** tag مثل v7 أو v7.0 ← الرقم الأول بعد v يقارن بـversionCode */
    static long parseVersionCode(String tag) {
        if (tag == null) return -1;
        String t = tag.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        String first = t.split("\\.")[0].trim();
        try {
            return Long.parseLong(first);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long currentVersionCode(Context ctx) throws Exception {
        if (Build.VERSION.SDK_INT >= 28) {
            return ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).getLongVersionCode();
        }
        return ctx.getPackageManager()
                .getPackageInfo(ctx.getPackageName(), 0).versionCode;
    }

    private static String findApkUrl(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            String url = asset.optString("browser_download_url", "");
            if (name.toLowerCase().endsWith(".apk")
                    && url.startsWith(ALLOWED_DOWNLOAD_PREFIX)) {
                return url;
            }
        }
        return null;
    }

    private static void showUpdateDialog(Activity activity, String tag, String apkUrl) {
        new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("تحديث جديد متاح 🧩")
                .setMessage("في نسخة أحدث من IzmiliMatch (" + tag + "). "
                        + "اضغط «تنزيل» وهتتنزّل من جوه البرنامج وتتثبت فوق النسخة الحالية — "
                        + "إعداداتك وبروفايلاتك هتفضل زي ما هي.")
                .setPositiveButton("تنزيل من جوه البرنامج", (d, which) -> startDownload(activity, tag, apkUrl))
                .setNegativeButton("لاحقًا", null)
                .show();
    }

    private static void startDownload(Activity activity, String tag, String apkUrl) {
        // التثبيت من خارج المتجر يحتاج سماحًا مرة واحدة من إعدادات النظام
        if (Build.VERSION.SDK_INT >= 26
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            status(activity, "⚠ اسمح لـIzmiliMatch بتثبيت التطبيقات من الإعدادات، "
                    + "وبعدين ارجع واضغط «البحث عن آخر تحديث» تاني.");
            Toast.makeText(activity,
                    "اسمح لـIzmiliMatch بتثبيت التطبيقات، وبعدين ارجع واضغط الزر تاني",
                    Toast.LENGTH_LONG).show();
            activity.startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
            return;
        }

        String fileName = "IzmiliMatch-" + tag.replaceAll("[^A-Za-z0-9._-]", "") + ".apk";
        File dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir != null) {
            File old = new File(dir, fileName);
            if (old.exists()) old.delete();
        }

        DownloadManager dm = (DownloadManager)
                activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            status(activity, "⚠ خدمة التنزيل مش متاحة على الجهاز.");
            return;
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apkUrl));
        request.setTitle("IzmiliMatch " + tag);
        request.setDescription("تنزيل تحديث IzmiliMatch");
        request.setMimeType("application/vnd.android.package-archive");
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalFilesDir(
                activity, Environment.DIRECTORY_DOWNLOADS, fileName);
        long downloadId;
        try {
            downloadId = dm.enqueue(request);
        } catch (Exception e) {
            status(activity, "⚠ بدء التنزيل فشل — جرّب تاني.");
            return;
        }
        downloading = true;
        status(activity, "⏳ بيتنزّل التحديث " + tag + " من جوه البرنامج… 0%");
        Toast.makeText(activity, "بيتنزّل التحديث… هيفتح المثبّت لما يخلص",
                Toast.LENGTH_LONG).show();
        registerInstallReceiver(activity, dm, downloadId);
        pollDownloadProgress(activity, dm, downloadId, tag);
    }

    private static void registerInstallReceiver(Activity activity,
                                                DownloadManager dm, long downloadId) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id != downloadId) return;
                try {
                    context.unregisterReceiver(this);
                } catch (Exception ignored) {}
                downloading = false;
                if (!downloadSucceeded(dm, downloadId)) {
                    if (context instanceof Activity)
                        status((Activity) context,
                                "⚠ تنزيل التحديث فشل — اتأكد من النت واضغط الزر تاني.");
                    Toast.makeText(context, "تنزيل التحديث فشل — جرّب تاني",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (context instanceof Activity)
                    status((Activity) context, "✅ خلص التنزيل — بيفتح المثبّت دلوقتي.");
                // URI من DownloadManager نفسه: لا حاجة لـFileProvider
                Uri apkUri = dm.getUriForDownloadedFile(downloadId);
                if (apkUri == null) return;
                Intent install = new Intent(Intent.ACTION_VIEW);
                install.setDataAndType(apkUri,
                        "application/vnd.android.package-archive");
                install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(install);
            }
        };
        IntentFilter filter =
                new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(receiver, filter);
        }
    }

    /** نسبة تنزيل حية داخل الواجهة لحد ما يخلص أو يفشل. */
    private static void pollDownloadProgress(Activity activity, DownloadManager dm,
                                             long downloadId, String tag) {
        new Thread(() -> {
            while (downloading) {
                try (Cursor c = dm.query(
                        new DownloadManager.Query().setFilterById(downloadId))) {
                    if (c == null || !c.moveToFirst()) break;
                    int st = c.getInt(c.getColumnIndexOrThrow(
                            DownloadManager.COLUMN_STATUS));
                    if (st == DownloadManager.STATUS_SUCCESSFUL
                            || st == DownloadManager.STATUS_FAILED) break;
                    long done = c.getLong(c.getColumnIndexOrThrow(
                            DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                    long total = c.getLong(c.getColumnIndexOrThrow(
                            DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                    if (total > 0)
                        status(activity, "⏳ بيتنزّل التحديث " + tag
                                + " من جوه البرنامج… " + (done * 100 / total) + "%");
                } catch (Exception e) {
                    break;
                }
                try { Thread.sleep(600); } catch (InterruptedException e) { break; }
            }
        }, "izmilimatch-download-progress").start();
    }

    private static boolean downloadSucceeded(DownloadManager dm, long downloadId) {
        try (Cursor c = dm.query(
                new DownloadManager.Query().setFilterById(downloadId))) {
            if (c != null && c.moveToFirst()) {
                int status = c.getInt(
                        c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                return status == DownloadManager.STATUS_SUCCESSFUL;
            }
        } catch (Exception ignored) {}
        return false;
    }
}
