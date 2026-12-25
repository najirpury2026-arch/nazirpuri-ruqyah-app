package com.nazirpuri.ruqyah;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import android.media.MediaPlayer;
import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import java.io.InputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.speech.tts.TextToSpeech;
import java.util.Locale;
import java.util.ArrayDeque;
import android.webkit.WebChromeClient;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final String HOME_URL = "https://nazirpuriruqyah.blogspot.com/";
    private static final String WHATSAPP_URL = "https://wa.me/8801614776592";
    private WebView webView;
    private Typeface banglaTypeface;
    private Typeface arabicTypeface;
    private ProgressBar progressBar;
    private LinearLayout root;
    private boolean showingWeb = false;
    private static final class ScreenEntry {
        final View view;
        final boolean web;
        final String url;
        final WebView webView;
        ScreenEntry(View view, boolean web, String url, WebView webView) {
            this.view = view; this.web = web; this.url = url; this.webView = webView;
        }
    }
    private final ArrayDeque<ScreenEntry> screenBackStack = new ArrayDeque<>();
    // System Back is handled through the legacy Activity callback because
    // this app opts out of OnBackInvoked predictive dispatch in the manifest.
    private View displayedRoot;
    // Keep the WebView belonging to the currently displayed root. The field
    // 'webView' may be replaced while constructing a different web section;
    // using it to snapshot the previous screen can then save the new page URL.
    private WebView displayedWebView;
    private boolean displayedScreenIsWeb = false;
    private String displayedWebUrl = null;
    private boolean restoringScreen = false;
    // Android 13+ routes system Back through OnBackInvokedCallback.
    private android.window.OnBackInvokedCallback systemBackCallback;
    private volatile boolean hadithReaderOpen = false;
    private boolean openQuranWhenLoaded = false;
    private MediaPlayer yasinPlayer;
    private MediaPlayer rahmanPlayer;
    private MediaPlayer mulkPlayer;
    private MediaPlayer yusufPlayer;
    private MediaPlayer adhanPreviewPlayer;
    private boolean adhanPreviewWaiting = false;
    private TextToSpeech duaTextToSpeech;
    private boolean duaTtsReady = false;
    private String pendingDuaSpeech = "";

    private android.hardware.SensorManager compassSensorManager;
    private android.hardware.Sensor compassSensor;
    private android.hardware.SensorEventListener compassListener;
    private QiblaCompassView qiblaCompassView;
    private TextView qiblaHeadingText, qiblaBearingText, qiblaLocationText;
    private double qiblaBearing = Double.NaN;
    private double userLatitude = Double.NaN, userLongitude = Double.NaN;
    private static final int QIBLA_LOCATION_REQUEST = 741;
    private static final int MOSQUE_LOCATION_REQUEST = 742;
    private boolean pendingMosqueSearch = false;
    private boolean waitingForExactAlarmSettings = false;
    private volatile boolean yasinDownloading = false;
    private volatile boolean rahmanDownloading = false;
    private volatile boolean mulkDownloading = false;
    private volatile boolean yusufDownloading = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // Limit simultaneous PDF downloads so large books do not overwhelm memory,
    // storage/network throughput, or make WebView section navigation feel frozen.
    // Extra requests remain queued and are processed as workers become free.
    private static final java.util.Set<String> ACTIVE_BOOK_DOWNLOADS =
        java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ExecutorService BOOK_DOWNLOAD_EXECUTOR =
        java.util.concurrent.Executors.newFixedThreadPool(3, runnable -> {
            Thread thread = new Thread(runnable, "kitab-pdf-download");
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        });
    private final String[] titles = {"কুরআন","কুরআন ও তাফসীর","হাদীস","নামাজের সময়সূচী","তিলাওয়াত","অডিও তেলাওয়াত","অনুবাদসহ তেলাওয়াত","রুকইয়া","কিতাব","কুরআন শিক্ষা","দু'আ","কিবলা","তাসবীহ্","মসজিদ খুঁজুন","ইসলামিক নাম","ক্যালেন্ডার","গুরুত্বপূর্ণ দিন","অন্যান্য","আমাদের সেবা","আমাদের ওয়েবসাইট"};
    private final String[] icons = {"📖","📜","📚","🕌","🎧","🔊","🎙️","🤲","📘","🌙","🤲","🧭","📿","🕌","👶","🗓️","🌙","☪️","🤝","🌐"};

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Start the lightweight update check immediately when the app process opens.
        checkForAppUpdate();
        // Android 13+ requires OnBackInvokedCallback for system Back events.
        // Keep the legacy Activity callback only for older Android versions.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            systemBackCallback = this::dispatchSystemBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                systemBackCallback
            );
        }
        getWindow().setStatusBarColor(Color.rgb(12,73,52));
        getWindow().setNavigationBarColor(Color.rgb(8,49,36));
        // Noorehuda is the default for first-time users only.
        // Preserve an explicit KFGQPC or Me Quran selection across app launches.
        android.content.SharedPreferences fontPrefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
        // Bengali is the app default on every fresh app entry, for both new
        // and existing installations. A different language may be selected
        // during the current session, but the next app launch starts in Bengali.
        fontPrefs.edit().putString("app_language", "bn").apply();
        if (!fontPrefs.contains("arabic_font")) {
            fontPrefs.edit().putString("arabic_font", "Noorehuda (Default)").apply();
        }
        // Set the requested app-wide reading-size defaults. Migrate only the
        // previous untouched defaults; preserve sizes the user customized.
        android.content.SharedPreferences.Editor sizeEditor = fontPrefs.edit();
        if (!fontPrefs.contains("arabic_text_size") || fontPrefs.getInt("arabic_text_size", 24) == 24) {
            sizeEditor.putInt("arabic_text_size", 22);
        }
        if (!fontPrefs.contains("bangla_text_size") || fontPrefs.getInt("bangla_text_size", 18) == 18) {
            sizeEditor.putInt("bangla_text_size", 15);
        }
        sizeEditor.apply();
        // Load the native font once; WebView pages reference the bundled asset directly.
        try { banglaTypeface = Typeface.createFromAsset(getAssets(), "SolaimanLipi.ttf"); }
        catch (Exception ignored) { }
        // Native Android TextViews need their own Typeface; WebView CSS alone cannot
        // change text rendered by the Android view system.
        try {
            String nativeArabicFont = fontPrefs.getString("arabic_font", "Noorehuda (Default)");
            String nativeFontAsset = "KFGQPC".equals(nativeArabicFont) ? "KFGQPCFresh.ttf"
                    : ("Me Quran".equals(nativeArabicFont) ? "MeQuran.ttf" : "Noorehuda.ttf");
            arabicTypeface = Typeface.createFromAsset(getAssets(), nativeFontAsset);
        } catch (Exception e) {
            android.util.Log.e("NazirpuriFont", "Unable to load selected Arabic font; using Noorehuda", e);
            try { arabicTypeface = Typeface.createFromAsset(getAssets(), "Noorehuda.ttf"); } catch (Exception ignored) { }
        }
        showWelcomePage();
        PrayerAlarmSystem.initialize(this);
        // Do not open the exact-alarm special-access settings automatically on app launch.
        // Android requires the user to enable this permission manually from system settings.
        DailyDateNotification.initialize(this);
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4407);
        }
    }

    // First-launch welcome screen. Existing home screen and sections remain unchanged.
    private void showWelcomePage() {
        showingWeb = false;
        root = new LinearLayout(this);
        root.setTag("NAZIRPURI_WELCOME_SCREEN");
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundResource(R.drawable.islamic_background);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(16), dp(22), dp(16), dp(24));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(18), dp(24), dp(18), dp(22));
        GradientDrawable cardBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(5,48,39), Color.rgb(10,91,64), Color.rgb(18,112,78)});
        cardBg.setCornerRadius(dp(24));
        card.setBackground(cardBg);
        card.setElevation(dp(5));

        TextView salam = text("আসসালামু আলাইকুম ওয়ারহমাতুল্লাহ্", 18, Color.rgb(255,225,151), true);
        salam.setGravity(Gravity.CENTER);
        card.addView(salam);
        TextView brand = text("নাজিরপুরী ইসলামিক লাইব্রেরী", 24, Color.WHITE, true);
        brand.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(-1, -2);
        brandLp.topMargin = dp(13);
        card.addView(brand, brandLp);
        TextView welcome = text("এর পক্ষ থেকে আপনাকে স্বাগতম", 16, Color.rgb(255,225,151), true);
        welcome.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams welcomeLp = new LinearLayout.LayoutParams(-1, -2);
        welcomeLp.topMargin = dp(7);
        card.addView(welcome, welcomeLp);
        TextView intro = text("কুরআন ও সুন্নাহভিত্তিক জ্ঞানচর্চা, কিতাব অধ্যয়ন, মাসআলা জানা এবং দৈনন্দিন আমলের সহায়তা—সব এক ঠিকানায়।", 15,
                Color.rgb(245,250,244), false);
        intro.setGravity(Gravity.CENTER);
        intro.setLineSpacing(dp(5), 1.08f);
        LinearLayout.LayoutParams introLp = new LinearLayout.LayoutParams(-1, -2);
        introLp.topMargin = dp(15);
        card.addView(intro, introLp);

        TextView tagline = text("পড়ুন  •  শিখুন  •  বুঝুন  •  আমলে এগিয়ে চলুন", 14,
                Color.rgb(255,225,151), true);
        tagline.setGravity(Gravity.CENTER);
        tagline.setLineSpacing(dp(2), 1.0f);
        LinearLayout.LayoutParams taglineLp = new LinearLayout.LayoutParams(-1, -2);
        taglineLp.topMargin = dp(10);
        card.addView(tagline, taglineLp);

        TextView sectionTitle = text("এক অ্যাপেই ইলম, আমল ও দ্বীনি জীবনের সহায়তা", 17, Color.rgb(255,225,151), true);
        sectionTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(-1, -2);
        sectionLp.topMargin = dp(20);
        sectionLp.bottomMargin = dp(12);
        card.addView(sectionTitle, sectionLp);

        String[] names = {"কুরআন","হাদীস","তাফসীর","দরসী কিতাব","ফাতাওয়া","মাসায়েল",
                "ইসলামিক কিতাব","ইলম","আমল","দ্বীনি শিক্ষা","রুকইয়া","প্রয়োজনীয় সেবা"};
        String[] symbols = {"📖","📚","📝","📘","⚖️","📋","📚","🎓","🤲","🕌","🛡️","🌿"};
        int[] colors = {0xff21865d,0xff2879a8,0xff7954a0,0xffa47732,0xff20857c,0xffb45e35,
                0xff496fa5,0xff94702b,0xffa84e78,0xff3e8059,0xff28758f,0xff8060a0};
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            if (r > 0) rowLp.topMargin = dp(8);
            card.addView(row, rowLp);
            for (int c = 0; c < 3; c++) {
                final int k = r * 3 + c;
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(3), dp(8), dp(3), dp(7));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(colors[k]);
                bg.setCornerRadius(dp(13));
                bg.setStroke(dp(1), Color.argb(90,255,255,255));
                tile.setBackground(bg);
                TextView icon = text(symbols[k], 23, Color.WHITE, true);
                icon.setGravity(Gravity.CENTER);
                tile.addView(icon);
                TextView label = text(names[k], 12, Color.WHITE, true);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(2);
                label.setMinHeight(dp(32));
                tile.addView(label);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), 1f);
                if (c > 0) lp.leftMargin = dp(6);
                row.addView(tile, lp);
            }
        }

        TextView compiler = text("সংকলন ও সম্পাদনায়", 15, Color.rgb(255,225,151), true);
        compiler.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams compilerLp = new LinearLayout.LayoutParams(-1, -2);
        compilerLp.topMargin = dp(22);
        card.addView(compiler, compilerLp);
        TextView name = text("মুফতী রুহুল আমীন নাজিরপুরী", 19, Color.WHITE, true);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(-1, -2);
        nameLp.topMargin = dp(5);
        card.addView(name, nameLp);
        TextView role = text("মুফতী, মুহাদ্দিস, লেখক এবং বিশিষ্ট রাক্বী ও মুদাব্বির", 13,
                Color.rgb(230,242,233), false);
        role.setGravity(Gravity.CENTER);
        role.setLineSpacing(dp(2), 1.04f);
        LinearLayout.LayoutParams roleLp = new LinearLayout.LayoutParams(-1, -2);
        roleLp.topMargin = dp(5);
        card.addView(role, roleLp);

        LinearLayout contacts = new LinearLayout(this);
        contacts.setOrientation(LinearLayout.HORIZONTAL);
        contacts.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams contactsLp = new LinearLayout.LayoutParams(-1, -2);
        contactsLp.topMargin = dp(16);
        card.addView(contacts, contactsLp);
        TextView imo = text("imo", 13, Color.WHITE, true);
        imo.setGravity(Gravity.CENTER);
        imo.setPadding(dp(8), dp(5), dp(8), dp(5));
        GradientDrawable imoBg = new GradientDrawable();
        imoBg.setColor(Color.rgb(45,112,220));
        imoBg.setCornerRadius(dp(20));
        imo.setBackground(imoBg);
        contacts.addView(imo);
        TextView wa = text("☎", 18, Color.WHITE, true);
        wa.setGravity(Gravity.CENTER);
        wa.setPadding(dp(7), dp(3), dp(7), dp(3));
        GradientDrawable waBg = new GradientDrawable();
        waBg.setColor(Color.rgb(37,174,91));
        waBg.setCornerRadius(dp(20));
        wa.setBackground(waBg);
        LinearLayout.LayoutParams waLp = new LinearLayout.LayoutParams(-2, -2);
        waLp.leftMargin = dp(7);
        contacts.addView(wa, waLp);
        TextView phone = text("০১৬১৪-৭৭৬৫৯২", 17, Color.rgb(255,225,151), true);
        LinearLayout.LayoutParams phoneLp = new LinearLayout.LayoutParams(-2, -2);
        phoneLp.leftMargin = dp(10);
        contacts.addView(phone, phoneLp);

        TextView note = text("বিঃদ্রঃ মানুষ মাত্রই ভুল হতে পারে। আমাদের লেখায় কোনো ভুল-ত্রুটি চোখে পড়লে অনুগ্রহ করে জানাবেন। আপনাদের পরামর্শ ও সহযোগিতা সাদরে গ্রহণ করে সংশোধনের চেষ্টা করব। ইনশাআল্লাহ।",
                13, Color.rgb(235,246,238), false);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(4), 1.05f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(20);
        card.addView(note, noteLp);

        TextView enter = text("✦   এ্যাপে প্রবেশ করুন   ➜", 18, Color.rgb(5,57,43), true);
        enter.setGravity(Gravity.CENTER);
        enter.setPadding(dp(20), dp(16), dp(20), dp(16));
        enter.setMinHeight(dp(60));
        enter.setLetterSpacing(0.015f);
        enter.setShadowLayer(dp(1), 0, dp(1), Color.argb(45,0,0,0));
        GradientDrawable enterBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(255,239,183), Color.rgb(255,211,111), Color.rgb(255,231,160)});
        enterBg.setCornerRadius(dp(30));
        enterBg.setStroke(dp(2), Color.rgb(255,248,218));
        enter.setBackground(enterBg);
        enter.setElevation(dp(7));
        enter.setClickable(true);
        enter.setFocusable(true);
        enter.setContentDescription("এ্যাপে প্রবেশ করুন");
        enter.setOnClickListener(v -> showHome());
        LinearLayout.LayoutParams enterLp = new LinearLayout.LayoutParams(-1, -2);
        enterLp.topMargin = dp(24);
        enterLp.leftMargin = dp(5);
        enterLp.rightMargin = dp(5);
        card.addView(enter, enterLp);

        page.addView(card, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setAppContentView(root, false);
    }

    private void promptExactAlarmPermission() {
        if (isFinishing() || isDestroyed() || android.os.Build.VERSION.SDK_INT < 31) return;
        android.app.AlarmManager manager = (android.app.AlarmManager)getSystemService(ALARM_SERVICE);
        if (manager == null || manager.canScheduleExactAlarms()) return;
        new android.app.AlertDialog.Builder(this)
            .setTitle("আজান অ্যালার্মের অনুমতি")
            .setMessage("পাঁচ ওয়াক্তের শুরু ওয়াক্তে যথাসময়ে পূর্ণ আজান বাজানোর জন্য নির্ভুল অ্যালার্মের অনুমতি দিন।")
            .setPositiveButton("অনুমতি দিন", (dialog, which) -> {
                openExactAlarmPermissionSettings();
            })
            .setNegativeButton("পরে", null)
            .show();
    }

    // Android treats exact-alarm access as a special app setting, not a runtime
    // permission. The app cannot switch it on itself; verify it when the user returns.
    private void openExactAlarmPermissionSettings() {
        if (android.os.Build.VERSION.SDK_INT < 31) return;
        waitingForExactAlarmSettings = true;
        try {
            Intent permissionIntent = new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.parse("package:" + getPackageName()));
            startActivity(permissionIntent);
        } catch (Exception e) {
            waitingForExactAlarmSettings = false;
            android.widget.Toast.makeText(this,
                "এই ফোনে নির্ভুল অ্যালার্মের সেটিংস খোলা যায়নি। ফোনের সেটিংস থেকে অনুমতি চালু করুন।",
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void refreshAppContent() {
        android.widget.Toast.makeText(this, "অ্যাপের তথ্য রিফ্রেশ করা হচ্ছে…", android.widget.Toast.LENGTH_SHORT).show();
        if (webView != null) {
            webView.reload();
        } else {
            showHome();
        }
        checkForAppUpdate();
    }

    private void checkForAppUpdate() {
        // Read a tiny version manifest instead of downloading the release API's
        // very large list of hundreds of historical APK assets.
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                String manifestUrl = "https://raw.githubusercontent.com/najirpury2026-arch/nazirpuri-ruqyah-app/main/update.json?ts="
                        + System.currentTimeMillis();
                connection = (HttpURLConnection) new URL(manifestUrl).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(12000);
                connection.setReadTimeout(12000);
                connection.setUseCaches(false);
                connection.setRequestProperty("Cache-Control", "no-cache");
                connection.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroidApp");
                connection.setRequestProperty("Accept", "application/json");
                int status = connection.getResponseCode();
                if (status != HttpURLConnection.HTTP_OK) {
                    android.util.Log.w("NazirpuriUpdate", "Version manifest HTTP status: " + status);
                    return;
                }
                StringBuilder body = new StringBuilder();
                try (InputStream input = connection.getInputStream();
                     java.io.InputStreamReader reader = new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8);
                     java.io.BufferedReader buffered = new java.io.BufferedReader(reader)) {
                    String line;
                    while ((line = buffered.readLine()) != null) body.append(line);
                }
                JSONObject manifest = new JSONObject(body.toString());
                long latestVersion = manifest.optLong("versionCode", -1L);
                String downloadUrl = manifest.optString("apkUrl", "");
                if (latestVersion <= 0) {
                    android.util.Log.w("NazirpuriUpdate", "Invalid versionCode in update manifest");
                    return;
                }
                if (downloadUrl == null || downloadUrl.trim().isEmpty()) {
                    downloadUrl = "https://github.com/najirpury2026-arch/nazirpuri-ruqyah-app/releases/download/latest-apk/nazirpuri-"
                            + latestVersion + ".apk";
                }
                android.content.pm.PackageInfo packageInfo =
                        getPackageManager().getPackageInfo(getPackageName(), 0);
                long installedVersion = android.os.Build.VERSION.SDK_INT >= 28
                        ? packageInfo.getLongVersionCode() : packageInfo.versionCode;
                android.util.Log.i("NazirpuriUpdate", "Installed=" + installedVersion + ", latest=" + latestVersion);
                if (latestVersion > installedVersion) {
                    final String apkDownloadUrl = downloadUrl;
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        showStyledUpdateDialog(apkDownloadUrl);
                    });
                }
            } catch (Exception error) {
                android.util.Log.e("NazirpuriUpdate", "Unable to check for app updates", error);
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "nazirpuri-update-check").start();
    }

    // Release rebuild: preserve the approved Solaiman Lipi emerald-and-gold update notice.
    // Colorful Solaiman Lipi update notice, styled to match the approved emerald-and-gold design.
    private void showStyledUpdateDialog(String apkDownloadUrl) {
        Dialog dialog = new Dialog(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable outerBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(255,205,35), Color.rgb(12,116,61), Color.rgb(255,205,35)});
        outerBg.setCornerRadius(dp(24));
        outer.setBackground(outerBg);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(17), dp(16), dp(17), dp(17));
        GradientDrawable cardBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(255,254,239), Color.rgb(255,248,222)});
        cardBg.setCornerRadius(dp(21));
        card.setBackground(cardBg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER);
        header.setPadding(dp(12), dp(13), dp(12), dp(13));
        GradientDrawable headerBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(5,76,43), Color.rgb(12,119,61), Color.rgb(5,76,43)});
        headerBg.setCornerRadius(dp(17));
        header.setBackground(headerBg);

        TextView emblem = text("📖  ۞", 27, Color.rgb(255,220,103), true);
        emblem.setTextSize(27);
        emblem.setGravity(Gravity.CENTER);
        header.addView(emblem);
        TextView heading = text("নতুন সংস্করণ পাওয়া গেছে", 23, Color.WHITE, true);
        heading.setTextSize(23);
        heading.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams headingLp = new LinearLayout.LayoutParams(-1, -2);
        headingLp.topMargin = dp(7);
        header.addView(heading, headingLp);
        card.addView(header);

        TextView message = text("নাজিরপুরী ইসলামিক লাইব্রেরী অ্যাপের নতুন সংস্করণ প্রকাশিত হয়েছে। অ্যাপের নতুন সংস্করণ ব্যবহার করতে আপডেট ডাউনলোড করুন।",
                18, Color.rgb(35, 35, 30), false);
        message.setTextSize(18);
        message.setGravity(Gravity.CENTER);
        message.setLineSpacing(dp(5), 1.05f);
        LinearLayout.LayoutParams messageLp = new LinearLayout.LayoutParams(-1, -2);
        messageLp.setMargins(dp(5), dp(20), dp(5), dp(15));
        card.addView(message, messageLp);

        TextView ornament = text("━━━━━━━━━━  ✦  ━━━━━━━━━━", 15, Color.rgb(17,126,62), true);
        ornament.setTextSize(15);
        ornament.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ornamentLp = new LinearLayout.LayoutParams(-1, -2);
        ornamentLp.bottomMargin = dp(15);
        card.addView(ornament, ornamentLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        TextView later = text("এখন নয়", 17, Color.WHITE, true);
        later.setTextSize(17);
        later.setGravity(Gravity.CENTER);
        later.setPadding(dp(8), dp(13), dp(8), dp(13));
        GradientDrawable laterBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(19,155,70), Color.rgb(0,103,47)});
        laterBg.setCornerRadius(dp(28));
        laterBg.setStroke(dp(2), Color.rgb(119,207,78));
        later.setBackground(laterBg);
        later.setOnClickListener(v -> dialog.dismiss());
        actions.addView(later, new LinearLayout.LayoutParams(0, -2, 0.82f));

        TextView download = text("⬇  আপডেট ডাউনলোড", 17, Color.WHITE, true);
        download.setTextSize(17);
        download.setGravity(Gravity.CENTER);
        download.setPadding(dp(7), dp(13), dp(7), dp(13));
        GradientDrawable downloadBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(20,116,255), Color.rgb(0,45,176)});
        downloadBg.setCornerRadius(dp(28));
        downloadBg.setStroke(dp(2), Color.rgb(255,193,25));
        download.setBackground(downloadBg);
        download.setOnClickListener(v -> {
            dialog.dismiss();
            downloadAndInstallUpdate(apkDownloadUrl);
        });
        LinearLayout.LayoutParams downloadLp = new LinearLayout.LayoutParams(0, -2, 1.18f);
        downloadLp.leftMargin = dp(9);
        actions.addView(download, downloadLp);
        card.addView(actions);
        outer.addView(card);

        dialog.setContentView(outer);
        dialog.setCancelable(true);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams();
            params.copyFrom(window.getAttributes());
            params.width = (int)(getResources().getDisplayMetrics().widthPixels * 0.92f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.dimAmount = 0.62f;
            window.setAttributes(params);
        }
    }


    // Download the APK inside this app, then hand it to Android's built-in
    // Package Installer. No browser or third-party downloader is launched.
    private void downloadAndInstallUpdate(String apkUrl) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            android.content.SharedPreferences updatePrefs =
                getSharedPreferences("app_preferences", MODE_PRIVATE);
            boolean firstPermissionNotice =
                !updatePrefs.getBoolean("update_install_permission_notice_shown_v1", false);
            String permissionMessage = firstPermissionNotice
                ? "আপনি নাজিরপুরী অ্যাপের নতুন সংস্করণ ইনস্টল করতে যাচ্ছেন। Android নিরাপত্তার কারণে সব বাইরের APK ইনস্টলের ক্ষেত্রেই একটি সাধারণ সতর্কবার্তা দেখায়—এটি অ্যাপটি নষ্ট বা ঝুঁকিপূর্ণ, এমন প্রমাণ নয়। আপডেটটি কেবল আমাদের প্রকাশিত নির্ভরযোগ্য উৎস থেকে নেওয়া হয়েছে কি না নিশ্চিত হয়ে তবেই এই অ্যাপের জন্য অনুমতি দিন। অনুমতি দিলে আবার “আপডেট ডাউনলোড” চাপুন।"
                : "অ্যাপের আপডেট ইনস্টল করতে এই অ্যাপের জন্য অনুমতি চালু করুন। অনুমতি চালু হলে আবার “আপডেট ডাউনলোড” চাপুন।";
            if (firstPermissionNotice) {
                updatePrefs.edit().putBoolean("update_install_permission_notice_shown_v1", true).apply();
            }
            new android.app.AlertDialog.Builder(this)
                .setTitle("ইনস্টল করার অনুমতি")
                .setMessage(permissionMessage)
                .setPositiveButton("সেটিংস", (d, w) -> {
                    try {
                        Intent settings = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName()));
                        startActivity(settings);
                    } catch (Exception e) {
                        android.widget.Toast.makeText(this, "অনুমতির সেটিংস খোলা যায়নি।", android.widget.Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("বাতিল", null)
                .show();
            return;
        }

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(20), dp(22), dp(18));
        TextView status = text("নতুন আপডেট ডাউনলোড হচ্ছে…", 17, Color.rgb(12,73,52), true);
        status.setGravity(Gravity.CENTER);
        panel.addView(status);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgress(0);
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, dp(10));
        progressLp.topMargin = dp(18);
        panel.addView(progress, progressLp);
        TextView percent = text("0%", 14, Color.rgb(45,75,55), true);
        percent.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams percentLp = new LinearLayout.LayoutParams(-1, -2);
        percentLp.topMargin = dp(9);
        panel.addView(percent, percentLp);
        android.app.AlertDialog downloadDialog = new android.app.AlertDialog.Builder(this)
            .setTitle("অ্যাপ আপডেট")
            .setView(panel)
            .setNegativeButton("বাতিল", (d, w) -> { })
            .create();
        downloadDialog.setOnCancelListener(d -> { });
        downloadDialog.show();

        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        downloadDialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            cancelled.set(true);
            status.setText("ডাউনলোড বাতিল করা হচ্ছে…");
        });
        new Thread(() -> {
            HttpURLConnection conn = null;
            File apkFile = new File(getCacheDir(), "nazirpuri-update.apk");
            try {
                conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroidApp");
                int response = conn.getResponseCode();
                if (response != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + response);
                int total = conn.getContentLength();
                long downloaded = 0;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apkFile, false)) {
                    byte[] buffer = new byte[16 * 1024];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (cancelled.get()) throw new IOException("Download cancelled");
                        out.write(buffer, 0, count);
                        downloaded += count;
                        final int p = total > 0 ? (int)Math.min(100, downloaded * 100 / total) : -1;
                        final String label = p >= 0 ? p + "%" : android.text.format.Formatter.formatShortFileSize(this, downloaded);
                        mainHandler.post(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                if (p >= 0) progress.setProgress(p);
                                percent.setText(label);
                            }
                        });
                    }
                    out.flush();
                }
                if (cancelled.get()) throw new IOException("Download cancelled");
                if (!apkFile.isFile() || apkFile.length() < 100000) throw new IOException("Downloaded APK is incomplete");
                android.content.pm.PackageManager pm = getPackageManager();
                android.content.pm.PackageInfo downloadedInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
                if (downloadedInfo == null || !getPackageName().equals(downloadedInfo.packageName)) {
                    throw new IOException("APK package identity mismatch");
                }
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        status.setText("ডাউনলোড সম্পন্ন। ইনস্টল প্রস্তুত করা হচ্ছে…");
                        percent.setText("100%");
                        installDownloadedApk(apkFile, downloadDialog);
                    }
                });
            } catch (Exception error) {
                apkFile.delete();
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        downloadDialog.dismiss();
                        android.widget.Toast.makeText(this,
                            cancelled.get() ? "ডাউনলোড বাতিল হয়েছে।" : "আপডেট ডাউনলোড করা যায়নি। ইন্টারনেট সংযোগ পরীক্ষা করে আবার চেষ্টা করুন।",
                            android.widget.Toast.LENGTH_LONG).show();
                    }
                });
                android.util.Log.e("NazirpuriUpdate", "In-app APK download failed", error);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "nazirpuri-apk-download").start();
    }

    private void installDownloadedApk(File apkFile, android.app.AlertDialog downloadDialog) {
        try {
            android.content.pm.PackageInstaller installer = getPackageManager().getPackageInstaller();
            android.content.pm.PackageInstaller.SessionParams params =
                new android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(getPackageName());
            int sessionId = installer.createSession(params);
            try (android.content.pm.PackageInstaller.Session session = installer.openSession(sessionId);
                 InputStream in = new java.io.FileInputStream(apkFile);
                 java.io.OutputStream out = session.openWrite("nazirpuri-update.apk", 0, apkFile.length())) {
                byte[] buffer = new byte[16 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                session.fsync(out);
            }
            Intent callback = new Intent(this, UpdateInstallReceiver.class);
            callback.setAction(getPackageName() + ".UPDATE_INSTALL_STATUS");
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 23) flags |= android.app.PendingIntent.FLAG_MUTABLE;
            android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(this, sessionId, callback, flags);
            android.content.pm.PackageInstaller.Session session = installer.openSession(sessionId);
            session.commit(pending.getIntentSender());
            session.close();
            downloadDialog.dismiss();
            android.widget.Toast.makeText(this,
                "ডাউনলোড সম্পন্ন। Android-এর ইনস্টল নিশ্চিতকরণ পর্দায় “ইনস্টল” চাপুন।",
                android.widget.Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            downloadDialog.dismiss();
            android.util.Log.e("NazirpuriUpdate", "Unable to start package installation", error);
            android.widget.Toast.makeText(this,
                "ইনস্টল শুরু করা যায়নি। অ্যাপের ইনস্টল অনুমতি পরীক্ষা করে আবার চেষ্টা করুন।",
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    public static class UpdateInstallReceiver extends android.content.BroadcastReceiver {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            int status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,
                android.content.pm.PackageInstaller.STATUS_FAILURE);
            if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmation != null) {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirmation);
                }
            } else if (status == android.content.pm.PackageInstaller.STATUS_SUCCESS) {
                android.widget.Toast.makeText(context, "অ্যাপ আপডেট সফলভাবে ইনস্টল হয়েছে।",
                    android.widget.Toast.LENGTH_LONG).show();
            } else {
                String message = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE);
                android.widget.Toast.makeText(context, "ইনস্টল সম্পন্ন হয়নি। " + (message == null ? "" : message),
                    android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showHome() {
        showingWeb = false;
        destroyAllScreenWebViews();
        root = new LinearLayout(this);
        root.setTag("NAZIRPURI_HOME_SCREEN");
        root.setLayoutDirection(isRtlLanguage() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.islamic_background); // Lightweight native drawable; no large bitmap bundled.

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        // Keep the home-page footer above Android's bottom navigation buttons.
        // Add the device's actual system-bar inset to the scrollable bottom area.
        scroll.setClipToPadding(false);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            // Keep the home header, menu and settings below the phone status bar
            // (clock, network and battery icons), and the footer above navigation.
            int topInset = insets.getSystemWindowInsetTop();
            int bottomInset = insets.getSystemWindowInsetBottom();
            view.setPadding(0, topInset, 0, bottomInset);
            return insets;
        });
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        // Premium emerald header with a warm gold accent.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER);
        header.setPadding(dp(20), dp(24), dp(20), dp(24));
        GradientDrawable headerBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(7,54,43), Color.rgb(13,91,65), Color.rgb(22,112,78)});
        headerBg.setCornerRadii(new float[]{0,0,0,0,dp(28),dp(28),dp(28),dp(28)});
        header.setBackground(headerBg);

        LinearLayout headerTop = new LinearLayout(this);
        headerTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView menuButton = text("☰", 25, Color.WHITE, true);
        menuButton.setGravity(Gravity.CENTER); menuButton.setContentDescription("অ্যাপ মেনু");
        GradientDrawable menuBg = new GradientDrawable(); menuBg.setColor(0x337FFFFF); menuBg.setCornerRadius(dp(22));
        menuButton.setBackground(menuBg); menuButton.setOnClickListener(v -> showHomeMenu());
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(dp(44),dp(42)); menuLp.setMargins(0,0,dp(7),0);
        headerTop.addView(menuButton, menuLp);
        TextView brandMark = text("۞", 27, Color.rgb(244,211,130), true);
        headerTop.addView(brandMark, new LinearLayout.LayoutParams(0,dp(42),1));
        TextView refresh = text("⟳", 27, Color.WHITE, true);
        refresh.setGravity(Gravity.CENTER);
        refresh.setContentDescription("সবকিছু রিফ্রেশ ও আপডেট পরীক্ষা");
        GradientDrawable refreshBg = new GradientDrawable();
        refreshBg.setColor(0x337FFFFF);
        refreshBg.setCornerRadius(dp(22));
        refresh.setBackground(refreshBg);
        refresh.setOnClickListener(v -> refreshAppContent());
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(dp(44),dp(42));
        refreshLp.setMargins(0,0,dp(7),0);
        headerTop.addView(refresh, refreshLp);

        TextView settings = text("⚙", 24, Color.WHITE, true);
        settings.setGravity(Gravity.CENTER);
        settings.setContentDescription("সেটিংস");
        GradientDrawable settingsBg = new GradientDrawable();
        settingsBg.setColor(0x337FFFFF);
        settingsBg.setCornerRadius(dp(22));
        settings.setBackground(settingsBg);
        settings.setOnClickListener(v -> showSettings());
        headerTop.addView(settings, new LinearLayout.LayoutParams(dp(44),dp(42)));
        header.addView(headerTop, new LinearLayout.LayoutParams(-1,dp(52)));

        TextView brand = text("নাজিরপুরী ইসলামিক লাইব্রেরী", 22, Color.WHITE, true);
        brand.setGravity(Gravity.CENTER);
        header.addView(brand);
        TextView tagline = text("কুরআন • সুন্নাহ • ইলম • আমল", 13, Color.rgb(246,224,174), false);
        tagline.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tagp = new LinearLayout.LayoutParams(-1,-2);
        tagp.topMargin = dp(7);
        header.addView(tagline, tagp);

        TextView welcome = text("আসসালামু আলাইকুম", 17, Color.WHITE, true);
        welcome.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams welp = new LinearLayout.LayoutParams(-1,-2);
        welp.topMargin = dp(17);
        header.addView(welcome, welp);
        TextView welcomeSub = text("দ্বীনি শিক্ষা, আমল ও প্রয়োজনীয় সেবা—এক জায়গায়", 12, Color.rgb(228,242,233), false);
        welcomeSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams wsp = new LinearLayout.LayoutParams(-1,-2);
        wsp.topMargin = dp(4);
        header.addView(welcomeSub, wsp);
        content.addView(header);

        // Removed the section heading/hint and its extra blank space as requested.
        GridLayout grid = new GridLayout(this);
        // Wider two-column cards keep Bengali section names readable on phones.
        grid.setColumnCount(2);
        grid.setPadding(dp(9),dp(2),dp(9),dp(14));
        int[][] tilePalette = {
            {235,246,239, 20,112,77}, {250,239,226, 190,112,35},
            {237,242,252, 57,93,170}, {250,235,241, 174,65,105},
            {232,246,249, 20,126,145}, {245,239,252, 117,75,164},
            {250,244,226, 170,126,35}, {238,247,233, 76,125,55},
            {252,238,232, 175,83,51}, {236,241,252, 64,91,159},
            {248,237,247, 151,68,132}, {231,246,246, 35,121,126}
        };
        for (int i=0; i<titles.length; i++) {
            final int index = i;
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(5),dp(9),dp(5),dp(10));
            GradientDrawable tileBg = new GradientDrawable();
            int[] palette = tilePalette[i % tilePalette.length];
            tileBg.setColor(Color.rgb(palette[0],palette[1],palette[2]));
            tileBg.setCornerRadius(dp(17));
            tileBg.setStroke(dp(1),Color.rgb(Math.max(0,palette[0]-12),Math.max(0,palette[1]-12),Math.max(0,palette[2]-12)));
            tile.setBackground(tileBg);
            tile.setElevation(dp(2));

            SectionIconView icon = new SectionIconView(i, palette);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(50),dp(50));
            tile.addView(icon, iconLp);

            TextView label = text(localizedHomeCategory(titles[i]),17,Color.rgb(35,66,49),true);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(3);
            label.setLineSpacing(dp(1),1.04f);
            label.setIncludeFontPadding(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,dp(52));
            lp.topMargin = dp(6);
            tile.addView(label,lp);

            GridLayout.LayoutParams gp = new GridLayout.LayoutParams();
            gp.width=0; gp.height=dp(132);
            gp.columnSpec=GridLayout.spec(GridLayout.UNDEFINED,1f);
            gp.setMargins(dp(4),dp(4),dp(4),dp(4));
            grid.addView(tile,gp);
            // Fatawa shortcut appears directly after Translation Recitation.
            if (i == 6) addFatawaHomeTile(grid);
            // Use exactly one navigation callback for each tap.
            // Previously ACTION_UP and performClick() both called openSection(),
            // which immediately destroyed/reloaded the destination WebView and
            // made many sections appear not to open.
            tile.setClickable(true);
            tile.setFocusable(true);
            tile.setEnabled(true);
            tile.setOnClickListener(v -> {
                tile.setAlpha(0.82f);
                tile.postDelayed(() -> tile.setAlpha(1f), 90);
                openSection(index);
            });
            // Keep icon/title taps routed through the single card click.
            icon.setClickable(true);
            icon.setOnClickListener(v -> tile.performClick());
            label.setClickable(true);
            label.setOnClickListener(v -> tile.performClick());
        }
        content.addView(grid);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(16),dp(17),dp(16),dp(18));
        GradientDrawable footerBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(7,54,43),Color.rgb(14,88,63)});
        footerBg.setCornerRadius(dp(22));
        footer.setBackground(footerBg);
        LinearLayout.LayoutParams footp = new LinearLayout.LayoutParams(-1,-2);
        footp.setMargins(dp(13),dp(3),dp(13),dp(16));
        TextView managed=text("পরিচালনায়",13,Color.rgb(246,218,151),true);
        footer.addView(managed);
        TextView name=text("মুফতী রুহুল আমীন নাজিরপুরী",18,Color.WHITE,true);
        LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(-1,-2);
        np.topMargin=dp(5); footer.addView(name,np);
        TextView role=text("মুফতী, মুহাদ্দিস, লেখক এবং বিশিষ্ট রাক্বী ও মুদাব্বির",12,Color.rgb(226,239,230),false);
        LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);
        rp.topMargin=dp(4); footer.addView(role,rp);
        TextView whatsapp=text("হোয়াটসঅ্যাপ: 01614-776592  •  যোগাযোগ করুন",13,Color.rgb(255,225,151),true);
        whatsapp.setPaintFlags(whatsapp.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        whatsapp.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(WHATSAPP_URL))); }
            catch (Exception ignored) { }
        });
        LinearLayout.LayoutParams wp=new LinearLayout.LayoutParams(-1,-2);
        wp.topMargin=dp(9); footer.addView(whatsapp,wp);
        TextView facebook=text("আমাদের ফেসবুক পেজ",14,Color.rgb(255,225,151),true);
        facebook.setGravity(Gravity.CENTER);
        facebook.setPaintFlags(facebook.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        facebook.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.facebook.com/share/1Dw8MpsVxP/"))); }
            catch (Exception ignored) { }
        });
        LinearLayout.LayoutParams fbp=new LinearLayout.LayoutParams(-1,-2);
        fbp.topMargin=dp(8); footer.addView(facebook,fbp);

        TextView website=text("আমাদের ওয়েবসাইট",14,Color.rgb(255,225,151),true);
        website.setGravity(Gravity.CENTER);
        website.setPaintFlags(website.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        website.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://nazirpuriruqyah.blogspot.com/"))); }
            catch (Exception ignored) { }
        });
        LinearLayout.LayoutParams websiteLp=new LinearLayout.LayoutParams(-1,-2);
        websiteLp.topMargin=dp(7); footer.addView(website,websiteLp);
        content.addView(footer,footp);

        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setAppContentView(root, false);
    }


    private void openExternalLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "লিংকটি খোলা যাচ্ছে না।", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // Live Qibla compass using the phone's rotation-vector sensor and current location.
    private void showQiblaCompass() {
        showingWeb = false;
        releaseWebView();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(18), dp(10), dp(18), dp(18));
        root.setBackgroundColor(Color.rgb(244,248,245));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4),dp(8),dp(4),dp(12));
        TextView back = text("‹  বিভাগসমূহ",16,Color.rgb(12,73,52),true);
        back.setOnClickListener(v -> { stopQiblaSensors(); handleAppBack(); });
        bar.addView(back);
        root.addView(bar,new LinearLayout.LayoutParams(-1,-2));

        TextView heading = text("কিবলা কম্পাস",22,Color.rgb(12,73,52),true);
        heading.setGravity(Gravity.CENTER);
        root.addView(heading);
        TextView sub = text("কাবা শরিফের দিক নির্ণয় করুন",13,Color.rgb(91,116,101),false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,-2); sp.topMargin=dp(5); root.addView(sub,sp);

        qiblaCompassView = new QiblaCompassView();
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(dp(300),dp(300));
        cp.gravity=Gravity.CENTER;
        cp.topMargin=dp(18); cp.bottomMargin=dp(14);
        root.addView(qiblaCompassView,cp);

        qiblaHeadingText = text("দিক: --°",18,Color.rgb(12,73,52),true);
        qiblaHeadingText.setGravity(Gravity.CENTER);
        root.addView(qiblaHeadingText);
        qiblaBearingText = text("কিবলার দিক নির্ণয় হচ্ছে…",15,Color.rgb(30,92,63),true);
        qiblaBearingText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,-2); bp.topMargin=dp(8); root.addView(qiblaBearingText,bp);
        qiblaLocationText = text("আপনার অবস্থান নেওয়া হচ্ছে…",12,Color.rgb(100,120,107),false);
        qiblaLocationText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(7); root.addView(qiblaLocationText,lp);

        TextView tip=text("ফোনটি সমতল রাখুন এবং ধাতব বস্তু/চুম্বক থেকে দূরে রাখুন। কম্পাস ঠিকভাবে কাজ না করলে ফোনটি ৮ আকৃতিতে কয়েকবার নাড়িয়ে ক্যালিব্রেট করুন।",12,Color.rgb(112,93,55),false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(dp(12),dp(12),dp(12),dp(12));
        GradientDrawable tipBg=new GradientDrawable(); tipBg.setColor(Color.rgb(255,248,225)); tipBg.setCornerRadius(dp(14)); tip.setBackground(tipBg);
        LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-1,-2); tp.topMargin=dp(16); root.addView(tip,tp);
        setAppContentView(root, false);
        startQiblaSensors();
        obtainQiblaLocation();
    }

    private void startQiblaSensors() {
        compassSensorManager=(android.hardware.SensorManager)getSystemService(SENSOR_SERVICE);
        compassSensor=compassSensorManager==null?null:compassSensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR);
        if(compassSensor==null) {
            if(qiblaHeadingText!=null) qiblaHeadingText.setText("এই ফোনে কম্পাস সেন্সর পাওয়া যায়নি");
            return;
        }
        compassListener=new android.hardware.SensorEventListener() {
            public void onSensorChanged(android.hardware.SensorEvent event) {
                float[] rotation=new float[9], orientation=new float[3];
                android.hardware.SensorManager.getRotationMatrixFromVector(rotation,event.values);
                android.hardware.SensorManager.getOrientation(rotation,orientation);
                float azimuth=(float)Math.toDegrees(orientation[0]);
                if(azimuth<0) azimuth+=360f;
                if(qiblaCompassView!=null) qiblaCompassView.setDirection(azimuth,(float)qiblaBearing);
                if(qiblaHeadingText!=null) qiblaHeadingText.setText("ফোনের দিক: "+Math.round(azimuth)+"°");
            }
            public void onAccuracyChanged(android.hardware.Sensor sensor,int accuracy) {}
        };
        compassSensorManager.registerListener(compassListener,compassSensor,android.hardware.SensorManager.SENSOR_DELAY_UI);
    }

    private void obtainQiblaLocation() {
        if(android.os.Build.VERSION.SDK_INT>=23 && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION},QIBLA_LOCATION_REQUEST);
            if(qiblaLocationText!=null) qiblaLocationText.setText("কিবলার দিক জানতে অবস্থানের অনুমতি দিন");
            return;
        }
        try {
            android.location.LocationManager lm=(android.location.LocationManager)getSystemService(LOCATION_SERVICE);
            android.location.Location best=null;
            for(String provider:lm.getProviders(true)) {
                try {
                    android.location.Location loc=lm.getLastKnownLocation(provider);
                    if(loc!=null && (best==null || loc.getAccuracy()<best.getAccuracy())) best=loc;
                } catch(SecurityException ignored) {}
            }
            if(best!=null) updateQiblaLocation(best);
            android.location.Criteria criteria=new android.location.Criteria();
            criteria.setAccuracy(android.location.Criteria.ACCURACY_FINE);
            String provider=lm.getBestProvider(criteria,true);
            if(provider!=null) lm.requestSingleUpdate(provider,new android.location.LocationListener() {
                public void onLocationChanged(android.location.Location location){ updateQiblaLocation(location); }
                public void onStatusChanged(String p,int status,android.os.Bundle extras){}
                public void onProviderEnabled(String p){}
                public void onProviderDisabled(String p){}
            },mainHandler.getLooper());
            else if(best==null && qiblaLocationText!=null) qiblaLocationText.setText("অবস্থান পাওয়া যায়নি—GPS চালু করে আবার চেষ্টা করুন");
        } catch(Exception e) {
            if(qiblaLocationText!=null) qiblaLocationText.setText("অবস্থান পাওয়া যায়নি—GPS চালু করুন");
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==4407) {
            if(grantResults.length>0 && grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED) DailyDateNotification.initialize(this);
        }
        if(requestCode==QIBLA_LOCATION_REQUEST) {
            if(grantResults.length>0 && grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED) obtainQiblaLocation();
            else if(qiblaLocationText!=null) qiblaLocationText.setText("অবস্থানের অনুমতি ছাড়া কিবলার দিক নির্ণয় করা যাবে না");
        }
        if(requestCode==MOSQUE_LOCATION_REQUEST) {
            if(grantResults.length>0 && grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED) locateAndOpenMosques();
            else {
                pendingMosqueSearch = false;
                new android.app.AlertDialog.Builder(this)
                    .setTitle("অবস্থানের অনুমতি প্রয়োজন")
                    .setMessage("আপনার বর্তমান অবস্থানের আশেপাশের মসজিদ দেখাতে অবস্থানের অনুমতি দিন।")
                    .setPositiveButton("আবার চেষ্টা করুন",(d,w)->findNearbyMosques())
                    .setNegativeButton("বন্ধ",null).show();
            }
        }
    }

    private void updateQiblaLocation(android.location.Location location) {
        userLatitude=location.getLatitude(); userLongitude=location.getLongitude();
        double lat1=Math.toRadians(userLatitude), lat2=Math.toRadians(21.4225);
        double dLon=Math.toRadians(39.8262-userLongitude);
        double y=Math.sin(dLon)*Math.cos(lat2);
        double x=Math.cos(lat1)*Math.sin(lat2)-Math.sin(lat1)*Math.cos(lat2)*Math.cos(dLon);
        qiblaBearing=(Math.toDegrees(Math.atan2(y,x))+360.0)%360.0;
        runOnUiThread(() -> {
            if(qiblaBearingText!=null) qiblaBearingText.setText("কাবা শরিফের দিক: "+Math.round(qiblaBearing)+"° (উত্তর থেকে)");
            if(qiblaLocationText!=null) qiblaLocationText.setText("আপনার অবস্থান পাওয়া গেছে • নির্ভুলতার জন্য GPS ব্যবহার করুন");
            if(qiblaCompassView!=null) qiblaCompassView.invalidate();
        });
    }

    private void stopQiblaSensors() {
        if(compassSensorManager!=null && compassListener!=null) compassSensorManager.unregisterListener(compassListener);
        compassListener=null; compassSensorManager=null; qiblaCompassView=null;
    }

    @Override protected void onPause() {
        super.onPause();
        if(compassSensorManager!=null && compassListener!=null) compassSensorManager.unregisterListener(compassListener);
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForExactAlarmSettings && android.os.Build.VERSION.SDK_INT >= 31) {
            waitingForExactAlarmSettings = false;
            android.app.AlarmManager alarmManager = (android.app.AlarmManager)getSystemService(ALARM_SERVICE);
            if (alarmManager != null && alarmManager.canScheduleExactAlarms()) {
                android.widget.Toast.makeText(this, "আলহামদুলিল্লাহ, নির্ভুল অ্যালার্মের অনুমতি চালু হয়েছে।", android.widget.Toast.LENGTH_SHORT).show();
            } else {
                android.widget.Toast.makeText(this, "অনুমতি এখনো চালু হয়নি। সেটিংস পেজে ‘নির্ভুল অ্যালার্ম’ সুইচটি নিজে ON করে অ্যাপে ফিরে আসুন।", android.widget.Toast.LENGTH_LONG).show();
            }
        }
        PrayerAlarmSystem.rescheduleSaved(this);
        if(compassSensorManager!=null && compassSensor!=null && compassListener!=null)
            compassSensorManager.registerListener(compassListener,compassSensor,android.hardware.SensorManager.SENSOR_DELAY_UI);
    }

    private class QiblaCompassView extends View {
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float azimuth=0, bearing=Float.NaN;
        QiblaCompassView(){ super(MainActivity.this); setLayerType(View.LAYER_TYPE_SOFTWARE,null); }
        void setDirection(float a,float b){ azimuth=a; bearing=b; invalidate(); }
        private void circle(android.graphics.Canvas canvas,float cx,float cy,float r,int color,android.graphics.Paint.Style style,float stroke) {
            paint.setColor(color); paint.setStyle(style); paint.setStrokeWidth(stroke); canvas.drawCircle(cx,cy,r,paint);
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float cx=getWidth()/2f, cy=getHeight()/2f, radius=Math.min(cx,cy)-dp(12);
            // Layered premium dial with a soft outer rim and inner guide rings.
            circle(canvas,cx,cy,radius+dp(5),Color.rgb(221,232,224),android.graphics.Paint.Style.FILL,0);
            circle(canvas,cx,cy,radius,Color.rgb(255,255,255),android.graphics.Paint.Style.FILL,0);
            circle(canvas,cx,cy,radius,Color.rgb(17,105,73),android.graphics.Paint.Style.STROKE,dp(3));
            circle(canvas,cx,cy,radius-dp(8),Color.rgb(222,235,226),android.graphics.Paint.Style.STROKE,dp(1));
            canvas.save(); canvas.rotate(-azimuth,cx,cy);
            // Fine degree marks and stronger marks at each 30-degree point.
            for(int i=0;i<72;i++){
                canvas.save(); canvas.rotate(i*5,cx,cy);
                boolean major=i%6==0, cardinal=i%18==0;
                paint.setColor(cardinal?Color.rgb(12,73,52):(major?Color.rgb(73,130,101):Color.rgb(174,193,180)));
                paint.setStrokeWidth(cardinal?dp(3):(major?dp(2):dp(1)));
                canvas.drawLine(cx,cy-radius+dp(12),cx,cy-radius+(cardinal?dp(31):(major?dp(23):dp(17))),paint);
                canvas.restore();
            }
            // Cardinal directions are written in full, not abbreviated.
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(android.graphics.Paint.Align.CENTER);
            paint.setTextSize(dp(15));
            paint.setColor(Color.rgb(12,73,52));
            canvas.drawText("উত্তর",cx,cy-radius+dp(54),paint);
            canvas.drawText("পূর্ব",cx+radius-dp(39),cy+dp(6),paint);
            canvas.drawText("দক্ষিণ",cx,cy+radius-dp(28),paint);
            canvas.drawText("পশ্চিম",cx-radius+dp(39),cy+dp(6),paint);
            // Qibla pointer: red arrow aims toward the bearing relative to phone heading.
            if(!Float.isNaN(bearing)){
                canvas.save(); canvas.rotate(bearing,cx,cy);
                paint.setColor(Color.rgb(190,55,43)); paint.setStyle(android.graphics.Paint.Style.FILL);
                android.graphics.Path arrow=new android.graphics.Path();
                arrow.moveTo(cx,cy-radius+dp(42));
                arrow.lineTo(cx-dp(14),cy+dp(18));
                arrow.lineTo(cx,cy+dp(9));
                arrow.lineTo(cx+dp(14),cy+dp(18));
                arrow.close(); canvas.drawPath(arrow,paint);
                canvas.restore();
            }
            canvas.restore();
            // Center hub and a small gold accent.
            circle(canvas,cx,cy,dp(12),Color.rgb(222,174,76),android.graphics.Paint.Style.FILL,0);
            circle(canvas,cx,cy,dp(7),Color.rgb(12,73,52),android.graphics.Paint.Style.FILL,0);
            paint.setColor(Color.rgb(12,73,52)); paint.setTextAlign(android.graphics.Paint.Align.CENTER);
            paint.setTextSize(dp(12)); paint.setTypeface(Typeface.DEFAULT_BOLD);
            canvas.drawText("কিবলা",cx,cy+radius+dp(3),paint);
        }
    }


    // Persistent digital tasbih counter for the home-page Tasbih tile.
    private void showTasbihCounter() {
        showingWeb = false;
        releaseWebView();
        final android.content.SharedPreferences prefs = getSharedPreferences("tasbih_counter", MODE_PRIVATE);
        final int[] count = {prefs.getInt("count", 0)};
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(22));
        root.setBackgroundColor(Color.rgb(244,248,245));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
        bar.setPadding(0, 0, 0, 0);
        TextView back = text("‹  হোম পেজে ফিরে যান",16,Color.rgb(12,73,52),true);
        back.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
        back.setPadding(0,dp(9),dp(12),dp(9));
        back.setOnClickListener(v -> handleAppBack());
        bar.addView(back);
        LinearLayout.LayoutParams backBarLp = new LinearLayout.LayoutParams(-1,-2);
        backBarLp.topMargin = dp(16);
        root.addView(bar,backBarLp);

        TextView title = text("ডিজিটাল তাসবীহ্",23,Color.rgb(12,73,52),true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1,-2);
        titleLp.topMargin = dp(24);
        root.addView(title,titleLp);
        TextView subtitle = text("প্রতিবার তাসবীহ্ পড়ে নিচের বাটনে চাপ দিন",13,Color.rgb(95,117,102),false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1,-2);
        subLp.topMargin = dp(8);
        root.addView(subtitle,subLp);

        TextView countView = text(String.valueOf(count[0]),48,Color.rgb(12,73,52),true);
        countView.setGravity(Gravity.CENTER);
        TextView countLabel = text("সর্বমোট পড়া হয়েছে",15,Color.rgb(72,99,81),true);
        countLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-1,-2);
        countLp.topMargin = dp(25);
        root.addView(countView,countLp);
        root.addView(countLabel,new LinearLayout.LayoutParams(-1,-2));

        TextView tap = text("📿\nতাসবীহ্ পড়েছি",22,Color.WHITE,true);
        tap.setGravity(Gravity.CENTER);
        tap.setLineSpacing(dp(8),1f);
        GradientDrawable tapBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(16,112,77),Color.rgb(7,65,47)});
        tapBg.setShape(GradientDrawable.OVAL);
        tapBg.setStroke(dp(4),Color.rgb(224,185,94));
        tap.setBackground(tapBg);
        tap.setElevation(dp(5));
        LinearLayout.LayoutParams tapLp = new LinearLayout.LayoutParams(dp(220),dp(220));
        tapLp.gravity = Gravity.CENTER;
        tapLp.topMargin = dp(28);
        tapLp.bottomMargin = dp(25);
        root.addView(tap,tapLp);

        TextView reset = text("↻  রিসেট",16,Color.rgb(155,55,45),true);
        reset.setGravity(Gravity.CENTER);
        GradientDrawable resetBg = new GradientDrawable();
        resetBg.setColor(Color.rgb(255,239,235));
        resetBg.setCornerRadius(dp(24));
        resetBg.setStroke(dp(1),Color.rgb(235,199,190));
        reset.setBackground(resetBg);
        reset.setPadding(dp(28),dp(12),dp(28),dp(12));
        root.addView(reset,new LinearLayout.LayoutParams(-2,-2));

        tap.setOnClickListener(v -> {
            if (count[0] < Integer.MAX_VALUE) count[0]++;
            countView.setText(String.valueOf(count[0]));
            prefs.edit().putInt("count",count[0]).apply();
            tap.setScaleX(0.97f); tap.setScaleY(0.97f);
            tap.postDelayed(() -> { tap.setScaleX(1f); tap.setScaleY(1f); },90);
        });
        reset.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
            .setTitle("তাসবীহ্ রিসেট")
            .setMessage("পড়ার বর্তমান সংখ্যা শূন্য করতে চান?")
            .setNegativeButton("না",null)
            .setPositiveButton("রিসেট",(dialog,which) -> {
                count[0] = 0;
                countView.setText("0");
                prefs.edit().putInt("count",0).apply();
            }).show());

        TextView note = text("আপনার গণনা অ্যাপ বন্ধ করলেও সংরক্ষিত থাকবে।",12,Color.rgb(112,130,117),false);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1,-2);
        noteLp.topMargin = dp(18);
        root.addView(note,noteLp);
        setAppContentView(root, false);
    }

    // Find mosques around the phone's current GPS position and open the map results.
    private void findNearbyMosques() {
        if(android.os.Build.VERSION.SDK_INT>=23 &&
           checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED &&
           checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingMosqueSearch = true;
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION},MOSQUE_LOCATION_REQUEST);
            return;
        }
        locateAndOpenMosques();
    }

    private void locateAndOpenMosques() {
        pendingMosqueSearch = false;
        try {
            android.location.LocationManager lm=(android.location.LocationManager)getSystemService(LOCATION_SERVICE);
            android.location.Location best=null;
            for(String provider:lm.getProviders(true)) {
                try {
                    android.location.Location loc=lm.getLastKnownLocation(provider);
                    if(loc!=null && (best==null || loc.getTime()>best.getTime() || (loc.getTime()==best.getTime() && loc.getAccuracy()<best.getAccuracy()))) best=loc;
                } catch(SecurityException ignored) {}
            }
            if(best!=null && System.currentTimeMillis()-best.getTime()<10*60*1000L) {
                openMosqueMap(best.getLatitude(),best.getLongitude());
                return;
            }
            android.location.Criteria criteria=new android.location.Criteria();
            criteria.setAccuracy(android.location.Criteria.ACCURACY_FINE);
            String provider=lm.getBestProvider(criteria,true);
            if(provider==null) {
                showMosqueLocationError("ফোনের GPS বা অবস্থান সেবা চালু করুন।");
                return;
            }
            final android.app.ProgressDialog progress= new android.app.ProgressDialog(this);
            progress.setMessage("আপনার বর্তমান অবস্থান খোঁজা হচ্ছে…");
            progress.setCancelable(false);
            progress.show();
            final boolean[] completed={false};
            final android.location.LocationListener listener=new android.location.LocationListener() {
                public void onLocationChanged(android.location.Location location) {
                    if(completed[0]) return;
                    completed[0]=true; progress.dismiss();
                    openMosqueMap(location.getLatitude(),location.getLongitude());
                    try { lm.removeUpdates(this); } catch(Exception ignored) {}
                }
                public void onStatusChanged(String p,int status,android.os.Bundle extras){}
                public void onProviderEnabled(String p){}
                public void onProviderDisabled(String p){}
            };
            lm.requestSingleUpdate(provider,listener,mainHandler.getLooper());
            mainHandler.postDelayed(() -> {
                if(!completed[0]) {
                    completed[0]=true; progress.dismiss();
                    try { lm.removeUpdates(listener); } catch(Exception ignored) {}
                    showMosqueLocationError("বর্তমান অবস্থান পাওয়া যায়নি। GPS চালু করে আবার চেষ্টা করুন।");
                }
            },15000);
        } catch(SecurityException e) {
            showMosqueLocationError("অবস্থানের অনুমতি পাওয়া যায়নি।");
        } catch(Exception e) {
            showMosqueLocationError("অবস্থান নির্ণয় করা যায়নি। GPS চালু করে আবার চেষ্টা করুন।");
        }
    }

    private void openMosqueMap(double latitude,double longitude) {
        try {
            String url="https://www.google.com/maps/search/?api=1&query="+Uri.encode("মসজিদ")+"%26center="+latitude+","+longitude;
            // Use a location-centred Maps search so nearby mosque results are shown for this GPS position.
            Uri mapUri=Uri.parse("https://www.google.com/maps/search/মসজিদ/@"+latitude+","+longitude+",15z");
            Intent intent=new Intent(Intent.ACTION_VIEW,mapUri);
            startActivity(intent);
        } catch(Exception e) {
            showMosqueLocationError("ম্যাপ খোলা যায়নি। Google Maps বা ব্রাউজার ইনস্টল আছে কি না দেখুন।");
        }
    }

    private void showMosqueLocationError(String message) {
        new android.app.AlertDialog.Builder(this).setTitle("মসজিদ খুঁজুন")
            .setMessage(message).setPositiveButton("আবার চেষ্টা করুন",(d,w)->findNearbyMosques())
            .setNegativeButton("বন্ধ",null).show();
    }

    private void addFatawaHomeTile(GridLayout grid) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(5),dp(9),dp(5),dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(250,244,226));
        bg.setCornerRadius(dp(17));
        bg.setStroke(dp(1),Color.rgb(238,232,214));
        tile.setBackground(bg);
        tile.setElevation(dp(2));
        TextView icon = text("📚",25,Color.rgb(170,126,35),true);
        icon.setGravity(Gravity.CENTER);
        tile.addView(icon,new LinearLayout.LayoutParams(dp(50),dp(50)));
        TextView label = text(localizedHomeCategory("ফাতাওয়ার কিতাব"),14,Color.rgb(35,66,49),true);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(3);
        label.setLineSpacing(dp(1),1.04f);
        label.setIncludeFontPadding(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,dp(52));
        lp.topMargin=dp(6);
        tile.addView(label,lp);
        GridLayout.LayoutParams gp=new GridLayout.LayoutParams();
        gp.width=0; gp.height=dp(132);
        gp.columnSpec=GridLayout.spec(GridLayout.UNDEFINED,1f);
        gp.setMargins(dp(4),dp(4),dp(4),dp(4));
        grid.addView(tile,gp);
        tile.setOnClickListener(v -> {
            tile.setAlpha(0.82f);
            tile.postDelayed(() -> tile.setAlpha(1f),90);
            showWeb("file:///android_asset/fatawa.html");
        });
        tile.setClickable(true);
        tile.setFocusable(true);
    }

    // External contact links are grouped under the existing "অন্যান্য" section.
    // The Facebook page and website are shown only inside the home page's Other section.
    private void showOtherLinks() {
        showingWeb = false;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(18));
        root.setBackgroundResource(R.drawable.islamic_background);

        TextView heading = text("অন্যান্য", 23, Color.rgb(12,73,52), true);
        heading.setGravity(Gravity.CENTER);
        root.addView(heading, new LinearLayout.LayoutParams(-1, dp(58)));

        TextView website = text("🌐  আমাদের ওয়েবসাইট", 18, Color.rgb(25,75,48), true);
        website.setGravity(Gravity.CENTER);
        website.setPadding(dp(12), dp(18), dp(12), dp(18));
        GradientDrawable websiteBg = new GradientDrawable();
        websiteBg.setColor(Color.rgb(235,246,239));
        websiteBg.setCornerRadius(dp(16));
        websiteBg.setStroke(dp(1), Color.rgb(20,112,77));
        website.setBackground(websiteBg);
        website.setClickable(true);
        website.setFocusable(true);
        website.setOnClickListener(v -> openExternalLink("https://nazirpuriruqyah.blogspot.com/"));
        LinearLayout.LayoutParams websiteLp = new LinearLayout.LayoutParams(-1, -2);
        websiteLp.topMargin = dp(18);
        root.addView(website, websiteLp);

        TextView facebook = text("📘  আমাদের ফেসবুক পেজ", 18, Color.rgb(25,75,48), true);
        facebook.setGravity(Gravity.CENTER);
        facebook.setPadding(dp(12), dp(18), dp(12), dp(18));
        GradientDrawable facebookBg = new GradientDrawable();
        facebookBg.setColor(Color.rgb(237,242,252));
        facebookBg.setCornerRadius(dp(16));
        facebookBg.setStroke(dp(1), Color.rgb(57,93,170));
        facebook.setBackground(facebookBg);
        facebook.setClickable(true);
        facebook.setFocusable(true);
        facebook.setOnClickListener(v -> openExternalLink("https://www.facebook.com/share/1Dw8MpsVxP/"));
        LinearLayout.LayoutParams facebookLp = new LinearLayout.LayoutParams(-1, -2);
        facebookLp.topMargin = dp(12);
        root.addView(facebook, facebookLp);

        TextView back = text("‹  হোম পেজে ফিরে যান", 16, Color.WHITE, true);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(12), dp(15), dp(12), dp(15));
        GradientDrawable backBg = new GradientDrawable();
        backBg.setColor(Color.rgb(12,104,72));
        backBg.setCornerRadius(dp(14));
        back.setBackground(backBg);
        back.setClickable(true);
        back.setOnClickListener(v -> showHome());
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(-1, -2);
        backLp.topMargin = dp(26);
        root.addView(back, backLp);

        setAppContentView(root, false);
    }

    private void openSection(int index) {
        if (index == 2) { showWeb("file:///android_asset/hadith.html"); return; }
        if (index == 1) { showWeb("file:///android_asset/tafsir.html"); return; }
        if (index == 8) { showWeb("file:///android_asset/kitab.html"); return; }
        if (index == 9) { showWeb("file:///android_asset/quran_learning.html"); return; }
        if (index == 0) {
            showLocalQuran();
            return;
        }
        if (index == 3) {
            showWeb("file:///android_asset/prayer_times.html");
            return;
        }
        if (index == 4) {
            showWeb("file:///android_asset/tilawat.html");
            return;
        }
        if (index == 5) {
            showAudioTilawat();
            return;
        }
        if (index == 6) {
            showWeb("file:///android_asset/translation_recitation.html");
            return;
        }
        if (index == 7) {
            showWeb("file:///android_asset/ruqyah.html");
            return;
        }
        if (index == 10) {
            showWeb("file:///android_asset/dua.html");
            return;
        }
        if (index == 11) {
            showQiblaCompass();
            return;
        }
        if (index == 12) {
            showTasbihCounter();
            return;
        }
        if (index == 13) {
            findNearbyMosques();
            return;
        }
        if (index == 14) {
            showWeb("file:///android_asset/islamic_names.html");
            return;
        }
        if (index == 15) {
            showWeb("file:///android_asset/calendar.html");
            return;
        }
        if (index == 16) {
            showWeb("file:///android_asset/important_days.html");
            return;
        }
        if (index == 17) {
            showOtherLinks();
            return;
        }
        if (index == 18) {
            showInstitutionAbout();
            return;
        }
        if (index == 19) {
            openExternalLink("https://nazirpuriruqyah.blogspot.com/");
            return;
        }
        String url=index==19?HOME_URL:HOME_URL+"search?q="+Uri.encode(titles[index]);
        showWeb(url);
    }


    // Dedicated home-page Audio Tilawat section; separate from the Quran reader.
    private void showAudioTilawat() {
        showingWeb = true;
        openQuranWhenLoaded = false;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(5), dp(12), dp(5));
        bar.setBackgroundColor(Color.rgb(12,73,52));
        TextView back = text("‹  বিভাগসমূহ",16,Color.WHITE,true);
        back.setPadding(dp(4),dp(8),dp(14),dp(8));
        back.setOnClickListener(v -> handleAppBack());
        bar.addView(back);

        root.addView(bar);
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        webView.addJavascriptInterface(new QuranBridge(), "AndroidQuran");
        webView.addJavascriptInterface(new AudioBridge(), "AndroidAudio");
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String pageUrl) {
                super.onPageFinished(view, pageUrl);
                applySelectedFonts(view);
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        root.addView(webView,new LinearLayout.LayoutParams(-1,0,1));
        setAppContentView(root, true);
        webView.loadUrl("file:///android_asset/audio_tilawat.html");
    }

    private void showLocalQuran() {
        showingWeb = true;
        openQuranWhenLoaded = false;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(5), dp(12), dp(5));
        bar.setBackgroundColor(Color.rgb(12,73,52));
        TextView back = text("‹  বিভাগসমূহ",16,Color.WHITE,true);
        back.setPadding(dp(4),dp(8),dp(14),dp(8));
        back.setOnClickListener(v -> handleAppBack());
        bar.addView(back);

        root.addView(bar);
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        webView.addJavascriptInterface(new QuranBridge(), "AndroidQuran");
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String pageUrl) {
                super.onPageFinished(view, pageUrl);
                // The bundled Quran page manages its own fonts and has a large,
                // layered script set. Avoid injecting the app-wide font data URIs
                // here; if that injection fails, the Quran page used to remain
                // hidden because its reveal callback never ran.
                boolean localQuranPage = pageUrl != null && pageUrl.startsWith("file:///android_asset/quran.html");
                if (!localQuranPage) {
                    try { applySelectedFonts(view); }
                    catch (Exception fontError) {
                        android.util.Log.w("NazirpuriWeb", "Page font injection failed", fontError);
                    }
                }
                if (localQuranPage) {
                    android.content.SharedPreferences qPrefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
                    String qFont = qPrefs.getString("quran_arabic_font", "Noorehuda").toLowerCase();
                    view.evaluateJavascript("(function(){try{localStorage.setItem('nqQuranScript','indopak');localStorage.setItem('nqArabicFont','" + qFont + "')}catch(e){}if(window.nqSetScript)window.nqSetScript('indopak');if(window.nqSetArabicFont)window.nqSetArabicFont('" + qFont + "');})();", null);
                    // Always reveal the reader even if a compatibility initializer
                    // or custom font operation has failed.
                    view.setVisibility(View.VISIBLE);
                    revealLocalQuranReader(view, 0);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        root.addView(webView,new LinearLayout.LayoutParams(-1,0,1));
        setAppContentView(root, true);
        webView.loadUrl("file:///android_asset/quran.html");
    }

    private void revealLocalQuranReader(WebView view, int attempt) {
        if (view == null || view != webView || !showingWeb || isFinishing() || isDestroyed()) return;
        // Quran-only recovery: reopen its own index and repair hidden DOM state
        // after the layered Quran page scripts finish initializing.
        view.evaluateJavascript(
            "(function(){"
            + "var r=document.getElementById('naz-own-quran');"
            + "if(!r)return 'missing-root';"
            + "/* Render native fallback list even if the Quran page's initializer failed. */"
            + "if(r.getAttribute('data-nq-native-ready')==='1')return 'already-ready';"
            + "r.setAttribute('data-nq-native-ready','1');"
            + "r.style.setProperty('display','block','important');"
            + "r.style.setProperty('visibility','visible','important');"
            + "r.style.setProperty('opacity','1','important');"
            + "r.style.setProperty('pointer-events','auto','important');"
            + "r.classList.add('nq-open');r.setAttribute('aria-hidden','false');"
            + "document.body.style.overflow='hidden';"
            + "var h=document.getElementById('nq-home'),rd=document.getElementById('nq-reader');"
            + "if(h){h.hidden=false;h.removeAttribute('hidden');h.style.setProperty('display','block','important');}"
            + "if(rd){rd.hidden=true;rd.setAttribute('hidden','hidden');rd.style.setProperty('display','none','important');}"
            + "try{if(typeof window.openNazQuran==='function')window.openNazQuran();}catch(e){}"
            + "if(h){h.hidden=false;h.removeAttribute('hidden');h.style.setProperty('display','block','important');}"
            + "if(rd){rd.hidden=true;rd.setAttribute('hidden','hidden');rd.style.setProperty('display','none','important');}"
            + "var list=document.getElementById('nq-home-panel');"
            + "if(list&&!list.querySelector('.nq-surah')&&typeof window.nqReloadList==='function'){try{window.nqReloadList();}catch(e){}}"
            + "if(list&&!list.querySelector('.nq-surah')){var localNames=['আল-ফাতিহা', 'আল-বাকারা', 'আলে ইমরান', 'আন-নিসা', 'আল-মায়িদাহ', 'আল-আনআম', 'আল-আরাফ', 'আল-আনফাল', 'আত-তাওবাহ', 'ইউনুস', 'হুদ', 'ইউসুফ', 'আর-রাদ', 'ইবরাহিম', 'আল-হিজর', 'আন-নাহল', 'আল-ইসরা', 'আল-কাহফ', 'মারইয়াম', 'ত্ব-হা', 'আল-আম্বিয়া', 'আল-হজ্জ', 'আল-মুমিনুন', 'আন-নূর', 'আল-ফুরকান', 'আশ-শুআরা', 'আন-নামল', 'আল-কাসাস', 'আল-আনকাবুত', 'আর-রূম', 'লুকমান', 'আস-সাজদাহ', 'আল-আহযাব', 'সাবা', 'ফাতির', 'ইয়াসিন', 'আস-সাফফাত', 'সাদ', 'আয-যুমার', 'গাফির', 'ফুসসিলাত', 'আশ-শূরা', 'আয-যুখরুফ', 'আদ-দুখান', 'আল-জাসিয়াহ', 'আল-আহকাফ', 'মুহাম্মদ', 'আল-ফাতহ', 'আল-হুজুরাত', 'কাফ', 'আয-যারিয়াত', 'আত-তূর', 'আন-নাজম', 'আল-কামার', 'আর-রহমান', 'আল-ওয়াকিয়াহ', 'আল-হাদিদ', 'আল-মুজাদালাহ', 'আল-হাশর', 'আল-মুমতাহিনাহ', 'আস-সাফ', 'আল-জুমুআহ', 'আল-মুনাফিকুন', 'আত-তাগাবুন', 'আত-তালাক', 'আত-তাহরিম', 'আল-মুলক', 'আল-কলম', 'আল-হাক্কাহ', 'আল-মাআরিজ', 'নূহ', 'আল-জিন', 'আল-মুযযাম্মিল', 'আল-মুদ্দাসসির', 'আল-কিয়ামাহ', 'আল-ইনসান', 'আল-মুরসালাত', 'আন-নাবা', 'আন-নাযিআত', 'আবাসা', 'আত-তাকভির', 'আল-ইনফিতার', 'আল-মুতাফফিফিন', 'আল-ইনশিকাক', 'আল-বুরুজ', 'আত-তারিক', 'আল-আলা', 'আল-গাশিয়াহ', 'আল-ফাজর', 'আল-বালাদ', 'আশ-শামস', 'আল-লাইল', 'আদ-দুহা', 'আশ-শারহ', 'আত-তিন', 'আল-আলাক', 'আল-কদর', 'আল-বাইয়্যিনাহ', 'আয-যিলযাল', 'আল-আদিয়াত', 'আল-কারিআহ', 'আত-তাকাসুর', 'আল-আসর', 'আল-হুমাযাহ', 'আল-ফিল', 'কুরাইশ', 'আল-মাউন', 'আল-কাউসার', 'আল-কাফিরুন', 'আন-নাসর', 'আল-মাসাদ', 'আল-ইখলাস', 'আল-ফালাক', 'আন-নাস'],localCounts=[7,286,200,176,120,165,206,75,129,109,123,111,43,52,99,128,111,110,98,135,112,78,118,64,77,227,93,88,69,60,34,30,73,54,45,83,182,88,75,85,54,53,89,59,37,35,38,29,18,45,60,49,62,55,78,96,29,22,24,13,14,11,11,18,12,12,30,52,52,44,28,28,20,56,40,31,50,40,46,42,29,19,36,25,22,17,19,26,30,20,15,21,11,8,8,19,5,8,8,11,11,8,3,9,5,4,7,3,6,3,5,4,5,6];list.innerHTML=localNames.map(function(n,i){return '<button type=\\'button\\' class=\\'nq-surah\\' data-open-surah=\\''+(i+1)+'\\' onclick=\\'window.nqOpenSurah('+(i+1)+')\\'><span class=\\'nq-num\\'>'+(i+1)+'</span><span class=\\'nq-surah-main\\'><b>'+n+'</b><small>'+localCounts[i]+' আয়াত</small></span></button>';}).join('');}"
            + "return 'quran-open';"
            + "})();",
            result -> {
                if (attempt < 8 && view == webView && showingWeb && !isFinishing() && !isDestroyed()) {
                    view.postDelayed(() -> revealLocalQuranReader(view, attempt + 1), 350);
                }
            });
    }

    private volatile boolean quranAudioDownloading = false;

    private final class QuranBridge {
        // Open a selected Surah from the native Android WebView touch/click path.
        // The reader remains in the existing Quran page; this does not navigate away.
        @JavascriptInterface
        public void openSurah(int number) {
            if (number < 1 || number > 114) return;
            mainHandler.post(() -> {
                final WebView target = webView;
                if (target == null) return;
                final int surahNumber = number;
                target.evaluateJavascript(
                    "(function(){if(typeof window.nqOpenSurah==='function'){window.nqOpenSurah(" + surahNumber + ");return 'opened';}return 'missing-handler';})();",
                    result -> android.util.Log.d("NazirpuriQuran", "Native Surah tap " + surahNumber + ": " + result)
                );
            });
        }
        private boolean isAllowedQuranJsonUrl(String address) {
            if (address == null) return false;
            try {
                Uri uri = Uri.parse(address);
                if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
                String host = uri.getHost();
                String path = uri.getPath();
                if (host == null || path == null) return false;
                host = host.toLowerCase(Locale.US);
                if (host.equals("quran.com") || host.equals("www.quran.com")) {
                    return path.startsWith("/api/proxy/content/api/qdc/");
                }
                if (host.equals("api.quran.com")) return path.startsWith("/api/v4/");
                // Pinned public Bengali Tafsir dataset (QUL Resource 267).
                if (host.equals("cdn.jsdelivr.net")) {
                    return path.startsWith("/gh/spa5k/tafsir_api@v1.2.3/tafsir/bengali-mokhtasar/");
                }
                if (host.equals("raw.githubusercontent.com")) {
                    return path.startsWith("/spa5k/tafsir_api/v1.2.3/tafsir/bengali-mokhtasar/");
                }
                return false;
            } catch (Exception ignored) { return false; }
        }

        // Quran pages are loaded from file:// URLs. Fetch Quran Foundation JSON
        // natively to avoid WebView cross-origin/CORS failures, then return it to JS.
        @JavascriptInterface
        public void fetchJsonAsync(String address, String callbackId) {
            if (callbackId == null || callbackId.trim().isEmpty()) return;
            final WebView target = webView;
            new Thread(() -> {
                HttpURLConnection connection = null;
                String payload = "";
                String failure = "";
                try {
                    if (!isAllowedQuranJsonUrl(address)) throw new IllegalArgumentException("কুরআন তথ্যের ঠিকানা অনুমোদিত নয়");
                    connection = (HttpURLConnection) new URL(address).openConnection();
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(15000);
                    connection.setReadTimeout(25000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setUseCaches(false);
                    connection.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroidApp");
                    connection.setRequestProperty("Accept", "application/json");
                    int status = connection.getResponseCode();
                    if (status != HttpURLConnection.HTTP_OK) throw new java.io.IOException("Quran API HTTP " + status);
                    try (InputStream input = connection.getInputStream();
                         ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[16384];
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                        payload = output.toString("UTF-8");
                    }
                    if (payload.trim().isEmpty()) throw new java.io.IOException("কুরআন সার্ভার খালি তথ্য পাঠিয়েছে");
                    Object parsed = new org.json.JSONTokener(payload).nextValue();
                    if (!(parsed instanceof JSONObject) && !(parsed instanceof JSONArray))
                        throw new java.io.IOException("কুরআন সার্ভারের JSON তথ্য সঠিক নয়");
                } catch (Exception e) {
                    failure = e.getMessage() == null ? "কুরআন সার্ভার থেকে তথ্য আনা যায়নি" : e.getMessage();
                } finally {
                    if (connection != null) connection.disconnect();
                }
                final String response = payload;
                final String error = failure;
                mainHandler.post(() -> {
                    if (target == null || target != webView) return;
                    String script = "window.nqJsonFetchResult && window.nqJsonFetchResult("
                        + JSONObject.quote(callbackId) + ","
                        + JSONObject.quote(response) + ","
                        + (error.isEmpty() ? "null" : JSONObject.quote(error)) + ");";
                    target.evaluateJavascript(script, null);
                });
            }, "QuranJsonFetch").start();
        }

        private File quranAudioDir() {
            File dir = new File(getFilesDir(), "quran_audio");
            if (!dir.exists()) dir.mkdirs();
            return dir;
        }
        private String safeAudioName(String name) {
            return name != null && name.matches("[A-Za-z0-9_-]{1,90}\\.mp3") ? name : null;
        }
        private volatile boolean reciterCatalogLoading = false;

        @JavascriptInterface
        public void loadReciterCatalog() {
            synchronized (this) {
                if (reciterCatalogLoading) return;
                reciterCatalogLoading = true;
            }
            new Thread(() -> {
                String payload = null;
                String[] endpoints = {
                    "https://api.mp3quran.net/v4/reciters?all=true&locale=en&include=recitations",
                    "https://www.mp3quran.net/api/v3/reciters?language=eng",
                    "https://www.mp3quran.net/api/v3/reciters?language=eng"
                };
                for (String endpoint : endpoints) {
                    HttpURLConnection connection = null;
                    try {
                        connection = (HttpURLConnection) new URL(endpoint).openConnection();
                        connection.setConnectTimeout(8000);
                        connection.setReadTimeout(30000);
                        connection.setInstanceFollowRedirects(true);
                        connection.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroid/1.0");
                        connection.setRequestProperty("Accept", "application/json");
                        if (connection.getResponseCode() != 200) continue;
                        try (InputStream input = connection.getInputStream();
                             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                            byte[] buffer = new byte[16384];
                            int count;
                            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                            String candidate = output.toString("UTF-8");
                            JSONObject parsed = new JSONObject(candidate);
                            JSONArray v4Data = parsed.optJSONArray("data");
                            boolean hasV4Recitations = false;
                            if (v4Data != null) {
                                for (int i = 0; i < v4Data.length(); i++) {
                                    JSONObject reciter = v4Data.optJSONObject(i);
                                    if (reciter != null && reciter.optJSONArray("recitations") != null) {
                                        hasV4Recitations = true;
                                        break;
                                    }
                                }
                            }
                            if (hasV4Recitations || parsed.optJSONArray("reciters") != null || parsed.optJSONArray("reads") != null) {
                                payload = candidate;
                                break;
                            }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (connection != null) connection.disconnect();
                    }
                }
                final String result = payload;
                mainHandler.post(() -> {
                    synchronized (QuranBridge.this) { reciterCatalogLoading = false; }
                    if (webView != null) {
                        webView.evaluateJavascript("window.nqReciterCatalogLoaded && window.nqReciterCatalogLoaded(" +
                            JSONObject.quote(result == null ? "" : result) + ");", null);
                    }
                });
            }).start();
        }

        @JavascriptInterface
        public String getCachedAudioPath(String name) {
            String safe = safeAudioName(name);
            if (safe == null) return "";
            File file = new File(quranAudioDir(), safe);
            return file.isFile() && file.length() > 300 ? Uri.fromFile(file).toString() : "";
        }
        @JavascriptInterface
        public void downloadAudio(String audioUrl, String name) {
            final String safe = safeAudioName(name);
            boolean trustedAudioHost = false;
            try {
                java.net.URI uri = audioUrl == null ? null : java.net.URI.create(audioUrl);
                String host = uri == null ? "" : uri.getHost();
                trustedAudioHost = uri != null && "https".equalsIgnoreCase(uri.getScheme()) &&
                    host != null && (host.equalsIgnoreCase("everyayah.com") ||
                    host.toLowerCase(java.util.Locale.US).endsWith(".everyayah.com") ||
                    host.toLowerCase(java.util.Locale.US).endsWith(".mp3quran.net"));
            } catch (Exception ignored) { }
            if (safe == null || !trustedAudioHost || audioUrl == null ||
                    audioUrl.contains("..") || audioUrl.contains("\\n")) {
                notifyQuranAudio("nqAudioDownloadError", name, "অডিও সার্ভারের ঠিকানা যাচাই করা যায়নি। ক্বারী আবার নির্বাচন করুন।");
                return;
            }
            synchronized (this) {
                if (quranAudioDownloading) {
                    notifyQuranAudio("nqAudioDownloadError", safe, "আগের অডিও ডাউনলোড শেষ হলে আবার চেষ্টা করুন");
                    return;
                }
                quranAudioDownloading = true;
            }
            new Thread(() -> {
                HttpURLConnection connection = null;
                File dir = quranAudioDir();
                File target = new File(dir, safe);
                File temp = new File(dir, safe + ".part");
                try {
                    connection = (HttpURLConnection) new URL(audioUrl).openConnection();
                    connection.setConnectTimeout(30000);
                    connection.setReadTimeout(90000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
                    connection.setRequestProperty("Referer", "https://mp3quran.net/");
                    connection.setRequestProperty("Origin", "https://mp3quran.net");
                    connection.setRequestProperty("Accept", "audio/mpeg,audio/*;q=0.9,*/*;q=0.5");
                    connection.setRequestProperty("Accept-Encoding", "identity");
                    int response = connection.getResponseCode();
                    if (response != 200 && response != 206)
                        throw new Exception("অডিও সার্ভার সাড়া দেয়নি (" + response + ")");
                    long total = connection.getContentLength();
                    String contentRange = connection.getHeaderField("Content-Range");
                    if (contentRange != null) {
                        java.util.regex.Matcher range = java.util.regex.Pattern
                            .compile("/(\\d+)\\s*$").matcher(contentRange.trim());
                        if (range.find()) {
                            try { total = Long.parseLong(range.group(1)); }
                            catch (NumberFormatException ignored) { total = -1L; }
                        }
                    }
                    long received = 0;
                    long lastProgress = 0;
                    try (InputStream input = connection.getInputStream();
                         FileOutputStream output = new FileOutputStream(temp)) {
                        byte[] buffer = new byte[32768];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            output.write(buffer, 0, count);
                            received += count;
                            if (received - lastProgress >= 262144) {
                                final String progress;
                                if (total > 0) progress = String.format(java.util.Locale.US, "%.2f MB ডাউনলোড / %.2f MB মোট · বাকি %.2f MB", received / 1048576.0, total / 1048576.0, Math.max(0L, total - received) / 1048576.0);
                                else progress = String.format(java.util.Locale.US, "%.2f MB ডাউনলোড হয়েছে", received / 1048576.0);
                                mainHandler.post(() -> notifyQuranAudio("nqAudioDownloadProgress", safe, progress));
                                lastProgress = received;
                            }
                        }
                        output.getFD().sync();
                    }
                    if (temp.length() < 300) throw new Exception("অডিও ফাইল অসম্পূর্ণ এসেছে");
                    try (InputStream check = new java.io.FileInputStream(temp)) {
                        // MP3 files may begin with large ID3 metadata or other valid leading tags.
                        // Search a bounded prefix for a structurally valid MPEG audio frame
                        // instead of requiring the first two bytes to be the frame sync.
                        byte[] prefix = new byte[262144];
                        int used = 0;
                        while (used < prefix.length) {
                            int n = check.read(prefix, used, prefix.length - used);
                            if (n < 0) break;
                            used += n;
                        }
                        boolean frame = false;
                        for (int i = 0; i + 3 < used; i++) {
                            int b0 = prefix[i] & 0xff;
                            int b1 = prefix[i + 1] & 0xff;
                            int b2 = prefix[i + 2] & 0xff;
                            int b3 = prefix[i + 3] & 0xff;
                            if (b0 == 0xff && (b1 & 0xe0) == 0xe0 &&
                                    ((b1 >> 3) & 0x03) != 0x01 &&
                                    ((b1 >> 1) & 0x03) != 0x00 &&
                                    ((b2 >> 4) & 0x0f) != 0x0f &&
                                    ((b2 >> 4) & 0x0f) != 0x00 &&
                                    ((b2 >> 2) & 0x03) != 0x03) {
                                frame = true;
                                break;
                            }
                        }
                        if (!frame) throw new Exception("সার্ভার থেকে বৈধ MP3 ফ্রেম পাওয়া যায়নি (HTTP " + response + ", Content-Type: " + connection.getContentType() + ")");
                    }
                    if (target.exists()) target.delete();
                    if (!temp.renameTo(target)) throw new Exception("ফোনে অডিও সংরক্ষণ করা যায়নি");
                    mainHandler.post(() -> notifyQuranAudio("nqAudioDownloaded", safe, ""));
                } catch (Exception error) {
                    temp.delete();
                    String message = error.getMessage() == null ? "ডাউনলোড ব্যর্থ" : error.getMessage();
                    mainHandler.post(() -> notifyQuranAudio("nqAudioDownloadError", safe, message));
                } finally {
                    if (connection != null) connection.disconnect();
                    synchronized (QuranBridge.this) { quranAudioDownloading = false; }
                }
            }, "quran-surah-audio-download").start();
        }
        @JavascriptInterface
        public boolean deleteCachedAudio(String name) {
            String safe = safeAudioName(name);
            if (safe == null) return false;
            File file = new File(quranAudioDir(), safe);
            return !file.exists() || file.delete();
        }
        @JavascriptInterface
        public long getCachedAudioBytes() {
            File[] files = quranAudioDir().listFiles();
            long total = 0;
            if (files != null) for (File file : files)
                if (file.isFile() && file.getName().endsWith(".mp3")) total += file.length();
            return total;
        }
        private void notifyQuranAudio(String callback, String name, String detail) {
            if (webView == null) return;
            String script = "window." + callback + " && window." + callback + "("
                + JSONObject.quote(name == null ? "" : name) + ","
                + JSONObject.quote(detail == null ? "" : detail) + ");";
            webView.evaluateJavascript(script, null);
        }
        @JavascriptInterface
        public void close() {
            mainHandler.post(() -> {
                releaseWebView();
                showHome();
            });
        }
    }



    private final class PrayerAlarmBridge {
        @JavascriptInterface
        public void updateSchedule(String date, double latitude, double longitude,
                                   String fajr, String dhuhr, String asr, String maghrib, String isha) {
            PrayerAlarmSystem.saveAndSchedule(MainActivity.this, date, latitude, longitude,
                fajr, dhuhr, asr, maghrib, isha);
        }

        @JavascriptInterface
        public void showPrayerSettings(String prayerKey, String prayerName) {
            runOnUiThread(() -> showIndividualPrayerAlarmDialog(prayerKey, prayerName));
        }
    }

    private final class DuaTtsBridge {
        private final java.util.Set<String> activeAudioDownloads = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        @JavascriptInterface
        public void speak(String text) {
            if (text == null || text.trim().isEmpty()) return;
            final String safeText = text.length() > 4500 ? text.substring(0, 4500) : text;
            mainHandler.post(() -> {
                pendingDuaSpeech = safeText;
                if (duaTextToSpeech == null) {
                    duaTextToSpeech = new TextToSpeech(MainActivity.this, status -> {
                        if (status != TextToSpeech.SUCCESS) {
                            duaTtsReady = false;
                            notifyDuaTts("আরবি কণ্ঠ চালু হয়নি। ফোনের Text-to-Speech সেটিংসে Arabic কণ্ঠ ইনস্টল করুন।");
                            return;
                        }
                        int languageStatus = duaTextToSpeech.setLanguage(Locale.forLanguageTag("ar"));
                        if (languageStatus == TextToSpeech.LANG_MISSING_DATA || languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                            duaTtsReady = false;
                            notifyDuaTts("ফোনে আরবি TTS কণ্ঠ নেই। Text-to-Speech সেটিংস থেকে Arabic voice data ইনস্টল করুন।");
                            return;
                        }
                        duaTtsReady = true;
                        speakPendingDua();
                    });
                } else if (duaTtsReady) {
                    speakPendingDua();
                } else {
                    notifyDuaTts("আরবি কণ্ঠ প্রস্তুত হচ্ছে…");
                }
            });
        }
        @JavascriptInterface
        public void installArabicVoice() {
            mainHandler.post(() -> {
                try {
                    if (duaTextToSpeech != null) {
                        duaTextToSpeech.stop();
                        duaTextToSpeech.shutdown();
                        duaTextToSpeech = null;
                    }
                    duaTtsReady = false;
                    pendingDuaSpeech = "";
                    Intent installIntent = new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA);
                    if (installIntent.resolveActivity(getPackageManager()) != null) {
                        startActivity(installIntent);
                        notifyDuaTts("আরবি কণ্ঠ ইনস্টল স্ক্রিন খুলেছে। Arabic নির্বাচন করে ইনস্টল করুন; ফিরে এসে উচ্চারণ শুনুন।");
                    } else {
                        notifyDuaTts("ফোনের TTS ইঞ্জিনে ভাষা ইনস্টল করার স্ক্রিন পাওয়া যায়নি।");
                    }
                } catch (Exception e) {
                    notifyDuaTts("আরবি কণ্ঠ ইনস্টল স্ক্রিন খোলা যায়নি।");
                }
            });
        }
        @JavascriptInterface
        public String getCachedAudioUrl(String audioId) {
            if (audioId == null || !audioId.matches("(?:OD-[0-9]{3}(-[0-9]+)?|IA-[0-9]{1,4})")) return "";
            File cached = new File(new File(getFilesDir(), "dua_audio"), audioId + ".mp3");
            return cached.isFile() && cached.length() > 1024 ? android.net.Uri.fromFile(cached).toString() : "";
        }

        @JavascriptInterface
        public void downloadAudio(String audioId, String audioUrl) {
            if (!activeAudioDownloads.add(audioId == null ? "" : audioId)) {
                notifyDuaAudioDownloaded(audioId, "", false, "এই অডিওটি ইতিমধ্যে ডাউনলোড হচ্ছে…");
                return;
            }
            boolean openDuaAudio = audioId != null && audioId.matches("OD-[0-9]{3}(-[0-9]+)?")
                    && audioUrl != null && audioUrl.matches("https://audio\\.opendua\\.org/hisn/v0\\.0\\.3/OD-[0-9]{3}(-[0-9]+)?\\.mp3");
            boolean islamicApiAudio = audioId != null && audioId.matches("IA-[0-9]{1,4}")
                    && audioUrl != null && audioUrl.matches("https://raw\\.githubusercontent\\.com/islamicapi/masnun-dua/main/audio/[0-9]{1,4}\\.mp3")
                    && audioId.substring(3).equals(audioUrl.replaceAll(".*/audio/([0-9]{1,4})\\.mp3", "$1"));
            if (!openDuaAudio && !islamicApiAudio) {
                notifyDuaAudioDownloaded(audioId, "", false, "অডিওর ঠিকানা যাচাই করা যায়নি.");
                return;
            }
            new Thread(() -> {
                File folder = new File(getFilesDir(), "dua_audio");
                File target = new File(folder, audioId + ".mp3");
                File temp = new File(folder, audioId + ".part");
                HttpURLConnection connection = null;
                try {
                    if (!folder.exists() && !folder.mkdirs()) throw new IOException("cache folder unavailable");
                    if (target.isFile() && target.length() > 1024) {
                        notifyDuaAudioDownloaded(audioId, android.net.Uri.fromFile(target).toString(), true, "");
                        return;
                    }
                    connection = (HttpURLConnection) new URL(audioUrl).openConnection();
                    connection.setConnectTimeout(20000);
                    connection.setReadTimeout(30000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setRequestProperty("User-Agent", "NazirpuriRuqyahApp/1.0");
                    if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("audio server response");
                    try (java.io.InputStream input = new java.io.BufferedInputStream(connection.getInputStream());
                         java.io.FileOutputStream output = new java.io.FileOutputStream(temp)) {
                        byte[] buffer = new byte[8192]; int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                        output.getFD().sync();
                    }
                    if (!temp.isFile() || temp.length() < 1024) throw new IOException("empty audio");
                    if (target.exists() && !target.delete()) throw new IOException("cannot replace audio");
                    if (!temp.renameTo(target)) throw new IOException("cannot save audio");
                    notifyDuaAudioDownloaded(audioId, android.net.Uri.fromFile(target).toString(), true, "");
                } catch (Exception error) {
                    if (temp.exists()) temp.delete();
                    notifyDuaAudioDownloaded(audioId, "", false, "অডিও ডাউনলোড হয়নি। ইন্টারনেট সংযোগ পরীক্ষা করুন।");
                    android.util.Log.w("NazirpuriDuaAudio", "Download failed: " + audioId, error);
                } finally {
                    if (connection != null) connection.disconnect();
                    activeAudioDownloads.remove(audioId);
                }
            }).start();
        }

        @JavascriptInterface
        public void stop() {
            mainHandler.post(() -> {
                if (duaTextToSpeech != null) duaTextToSpeech.stop();
            });
        }
    }

    private void notifyDuaAudioDownloaded(String audioId, String uri, boolean success, String message) {
        if (webView == null) return;
        String js = "if(window.onDuaAudioDownloaded)window.onDuaAudioDownloaded("
                + JSONObject.quote(audioId == null ? "" : audioId) + ","
                + JSONObject.quote(uri == null ? "" : uri) + ","
                + (success ? "true" : "false") + ","
                + JSONObject.quote(message == null ? "" : message) + ");";
        mainHandler.post(() -> { if (webView != null) webView.evaluateJavascript(js, null); });
    }

    private void speakPendingDua() {
        if (!duaTtsReady || duaTextToSpeech == null || pendingDuaSpeech.isEmpty()) return;
        String text = pendingDuaSpeech;
        pendingDuaSpeech = "";
        int result = duaTextToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "dua-" + System.currentTimeMillis());
        if (result == TextToSpeech.ERROR) notifyDuaTts("আরবি কণ্ঠে পড়া যাচ্ছে না। ফোনের Arabic voice data পরীক্ষা করুন।");
        else notifyDuaTts("আরবি কণ্ঠে দুআ পড়া হচ্ছে…");
    }

    private void notifyDuaTts(String message) {
        if (webView == null) return;
        webView.evaluateJavascript("if(window.duaTtsStatus)window.duaTtsStatus(" + JSONObject.quote(message) + ");", null);
    }

    private final class AudioBridge {
        @JavascriptInterface
        public void playYasin() {
            mainHandler.post(() -> {
                if (yasinPlayer != null && yasinPlayer.isPlaying()) {
                    yasinPlayer.pause();
                    audioStatus("বিরতিতে আছে।");
                    return;
                }
                File cached = new File(getFilesDir(), "surah-yasin.mp3");
                if (cached.exists() && cached.length() > 1000000) {
                    startYasinPlayback(cached);
                } else if (!yasinDownloading) {
                    yasinDownloading = true;
                    audioStatus("প্রথমবার অডিও প্রস্তুত করা হচ্ছে…");
                    new Thread(() -> downloadYasin(cached)).start();
                }
            });
        }
        @JavascriptInterface
        public void pauseYasin() {
            mainHandler.post(() -> {
                if (yasinPlayer != null && yasinPlayer.isPlaying()) yasinPlayer.pause();
                audioStatus("বিরতিতে আছে।");
            });
        }
        @JavascriptInterface
        public void seekYasin(int positionMs) {
            mainHandler.post(() -> {
                try {
                    if (yasinPlayer != null && yasinPlayer.isPlaying() || yasinPlayer != null) {
                        int safePosition = Math.max(0, Math.min(positionMs, yasinPlayer.getDuration()));
                        yasinPlayer.seekTo(safePosition);
                    }
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface
        public int getYasinPosition() {
            try { return yasinPlayer != null ? yasinPlayer.getCurrentPosition() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public int getYasinDuration() {
            try { return yasinPlayer != null ? yasinPlayer.getDuration() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public void playMulk() {
            mainHandler.post(() -> {
                if (mulkPlayer != null && mulkPlayer.isPlaying()) {
                    mulkPlayer.pause();
                    audioMulkStatus("বিরতিতে আছে।");
                    return;
                }
                File cached = new File(getFilesDir(), "surah-al-mulk.mp3");
                if (cached.exists() && cached.length() > 1000000) startMulkPlayback(cached);
                else if (!mulkDownloading) {
                    mulkDownloading = true;
                    audioMulkStatus("প্রথমবার সূরা আল-মুলকের অডিও প্রস্তুত করা হচ্ছে…");
                    new Thread(() -> downloadMulk(cached)).start();
                }
            });
        }
        @JavascriptInterface
        public void pauseMulk() {
            mainHandler.post(() -> {
                if (mulkPlayer != null && mulkPlayer.isPlaying()) mulkPlayer.pause();
                audioMulkStatus("বিরতিতে আছে।");
            });
        }
        @JavascriptInterface
        public void seekMulk(int positionMs) {
            mainHandler.post(() -> {
                try {
                    if (mulkPlayer != null) mulkPlayer.seekTo(Math.max(0, Math.min(positionMs, mulkPlayer.getDuration())));
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface
        public int getMulkPosition() {
            try { return mulkPlayer != null ? mulkPlayer.getCurrentPosition() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public int getMulkDuration() {
            try { return mulkPlayer != null ? mulkPlayer.getDuration() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public void playRahman() {
            mainHandler.post(() -> {
                if (rahmanPlayer != null && rahmanPlayer.isPlaying()) {
                    rahmanPlayer.pause();
                    audioRahmanStatus("বিরতিতে আছে।");
                    return;
                }
                File cached = new File(getFilesDir(), "surah-ar-rahman.mp3");
                if (cached.exists() && cached.length() > 1000000) startRahmanPlayback(cached);
                else if (!rahmanDownloading) {
                    rahmanDownloading = true;
                    audioRahmanStatus("প্রথমবার সূরা আর-রহমানের অডিও প্রস্তুত করা হচ্ছে…");
                    new Thread(() -> downloadRahman(cached)).start();
                }
            });
        }
        @JavascriptInterface
        public void pauseRahman() {
            mainHandler.post(() -> {
                if (rahmanPlayer != null && rahmanPlayer.isPlaying()) rahmanPlayer.pause();
                audioRahmanStatus("বিরতিতে আছে।");
            });
        }
        @JavascriptInterface
        public void seekRahman(int positionMs) {
            mainHandler.post(() -> {
                try {
                    if (rahmanPlayer != null) rahmanPlayer.seekTo(Math.max(0, Math.min(positionMs, rahmanPlayer.getDuration())));
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface
        public int getRahmanPosition() {
            try { return rahmanPlayer != null ? rahmanPlayer.getCurrentPosition() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public int getRahmanDuration() {
            try { return rahmanPlayer != null ? rahmanPlayer.getDuration() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public void playYusuf() {
            mainHandler.post(() -> {
                if (yusufPlayer != null && yusufPlayer.isPlaying()) {
                    yusufPlayer.pause();
                    audioYusufStatus("বিরতিতে আছে।");
                    return;
                }
                File cached = new File(getFilesDir(), "surah-yusuf-bangla-translation.mp3");
                if (cached.exists() && cached.length() > 50L * 1024L * 1024L) {
                    startYusufPlayback(cached);
                } else if (!yusufDownloading) {
                    yusufDownloading = true;
                    audioYusufStatus("প্রথমবার সূরা ইউসুফের অডিও ডাউনলোড প্রস্তুত হচ্ছে…");
                    new Thread(() -> downloadYusuf(cached), "surah-yusuf-download").start();
                }
            });
        }
        @JavascriptInterface
        public void pauseYusuf() {
            mainHandler.post(() -> {
                if (yusufPlayer != null && yusufPlayer.isPlaying()) yusufPlayer.pause();
                audioYusufStatus("বিরতিতে আছে।");
            });
        }
        @JavascriptInterface
        public void seekYusuf(int positionMs) {
            mainHandler.post(() -> {
                try {
                    if (yusufPlayer != null) yusufPlayer.seekTo(
                        Math.max(0, Math.min(positionMs, yusufPlayer.getDuration())));
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface
        public int getYusufPosition() {
            try { return yusufPlayer != null ? yusufPlayer.getCurrentPosition() : 0; }
            catch (Exception ignored) { return 0; }
        }
        @JavascriptInterface
        public int getYusufDuration() {
            try { return yusufPlayer != null ? yusufPlayer.getDuration() : 0; }
            catch (Exception ignored) { return 0; }
        }
    }

    private void audioStatus(String message) {
        if (webView != null) {
            String safe = JSONObject.quote(message);
            webView.evaluateJavascript("window.onYasinStatus && window.onYasinStatus(" + safe + ")", null);
        }
    }
    private void audioRahmanStatus(String message) {
        if (webView != null) {
            String safe = JSONObject.quote(message);
            webView.evaluateJavascript("window.onRahmanStatus && window.onRahmanStatus(" + safe + ")", null);
        }
    }
    private void audioMulkStatus(String message) {
        if (webView != null) {
            String safe = JSONObject.quote(message);
            webView.evaluateJavascript("window.onMulkStatus && window.onMulkStatus(" + safe + ")", null);
        }
    }
    private void audioYusufStatus(String message) {
        if (webView != null) {
            String safe = JSONObject.quote(message);
            webView.evaluateJavascript("window.onYusufStatus && window.onYusufStatus(" + safe + ")", null);
        }
    }

    private void downloadYusuf(File destination) {
        File temp = new File(getCacheDir(), "surah-yusuf-bangla-translation.download");
        HttpURLConnection connection = null;
        try {
            URL url = new URL("https://drive.usercontent.google.com/download?id=1CaWBXwPtAVfsfqAN_y2AGgm02BhWuOaV&export=download&confirm=t");
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(30000);
            connection.setReadTimeout(180000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/125.0 Mobile Safari/537.36");
            connection.setRequestProperty("Accept", "audio/mpeg,application/octet-stream,*/*");
            connection.setRequestProperty("Accept-Encoding", "identity");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("ডাউনলোড সার্ভার সাড়া দেয়নি (" + code + ")");
            String contentType = connection.getContentType();
            if (contentType != null && contentType.toLowerCase(java.util.Locale.US).contains("text/html"))
                throw new Exception("Google Drive অডিওর বদলে অনুমতি/ওয়েব পেজ পাঠিয়েছে।");
            long total = (long) connection.getContentLength(), received = 0, lastReported = 0;
            try (InputStream in = new java.io.BufferedInputStream(connection.getInputStream());
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[262144];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    received += n;
                    if (received - lastReported >= 524288) {
                        lastReported = received;
                        final String progress = total > 0
                            ? ("ডাউনলোড হচ্ছে… " + String.format(java.util.Locale.US, "%.1f", received / 1048576.0) +
                               " MB / " + String.format(java.util.Locale.US, "%.1f", total / 1048576.0) +
                               " MB (" + (int)(received * 100 / total) + "%)")
                            : ("ডাউনলোড হচ্ছে… " + String.format(java.util.Locale.US, "%.1f", received / 1048576.0) + " MB");
                        mainHandler.post(() -> audioYusufStatus(progress));
                    }
                }
                out.flush();
            }
            if (temp.length() < 50L * 1024L * 1024L)
                throw new Exception("অডিও ফাইলটি সম্পূর্ণ ডাউনলোড হয়নি। Drive লিংকের অনুমতি পরীক্ষা করুন।");
            try (InputStream check = new java.io.FileInputStream(temp)) {
                byte[] head = new byte[3];
                int count = check.read(head);
                boolean id3 = count == 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3';
                boolean frame = count >= 2 && (head[0] & 0xff) == 0xff && (head[1] & 0xe0) == 0xe0;
                if (!id3 && !frame) throw new Exception("ডাউনলোড করা ফাইলটি বৈধ MP3 নয়।");
            }
            if (total > 0 && temp.length() != total)
                throw new Exception("ডাউনলোড অসম্পূর্ণ হয়েছে; আবার চেষ্টা করুন।");
            if (destination.exists()) destination.delete();
            if (!temp.renameTo(destination)) throw new Exception("অডিও ফোনে সংরক্ষণ করা যায়নি।");
            mainHandler.post(() -> {
                yusufDownloading = false;
                audioYusufStatus("ডাউনলোড সম্পন্ন; ফোনে সংরক্ষিত। এখন অফলাইনে শোনা যাবে।");
                startYusufPlayback(destination);
            });
        } catch (Exception e) {
            temp.delete();
            mainHandler.post(() -> {
                yusufDownloading = false;
                audioYusufStatus("সূরা ইউসুফের অডিও নামানো যায়নি। ইন্টারনেট ও Drive ফাইলের ‘যার কাছে লিংক আছে’ অনুমতি পরীক্ষা করে আবার চাপুন।");
            });
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void startYusufPlayback(File audioFile) {
        try {
            if (yasinPlayer != null && yasinPlayer.isPlaying()) yasinPlayer.pause();
            if (rahmanPlayer != null && rahmanPlayer.isPlaying()) rahmanPlayer.pause();
            if (mulkPlayer != null && mulkPlayer.isPlaying()) mulkPlayer.pause();
            if (yusufPlayer != null) { yusufPlayer.release(); yusufPlayer = null; }
            yusufPlayer = new MediaPlayer();
            yusufPlayer.setDataSource(audioFile.getAbsolutePath());
            yusufPlayer.setOnPreparedListener(player -> {
                player.start();
                audioYusufStatus("সূরা ইউসুফের বাংলা অনুবাদসহ তেলাওয়াত চলছে।");
            });
            yusufPlayer.setOnCompletionListener(player ->
                audioYusufStatus("সূরা ইউসুফের তেলাওয়াত শেষ হয়েছে। আবার শুনতে চাপুন।"));
            yusufPlayer.setOnErrorListener((player, what, extra) -> {
                audioYusufStatus("অডিও চালানো যায়নি। আবার চেষ্টা করুন।");
                return true;
            });
            yusufPlayer.prepareAsync();
            audioYusufStatus("অডিও চালু হচ্ছে…");
        } catch (Exception e) {
            audioYusufStatus("অডিও চালু করা যায়নি।");
        }
    }

    private void downloadMulk(File destination) {
        File temp = new File(getCacheDir(), "surah-al-mulk.download");
        HttpURLConnection connection = null;
        try {
            URL url = new URL("https://drive.usercontent.google.com/download?id=1mtHFqw4h3oiF1M0iB7kGkAJ62d2haAhc&export=download&confirm=t");
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("ডাউনলোড সার্ভার সাড়া দেয়নি (" + code + ")");
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[262144]; int n;
                long total = connection.getContentLength(), received = 0, lastReported = 0;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n); received += n;
                    if (received - lastReported >= 524288) {
                        lastReported = received;
                        final String progress = total > 0 ? ("ডাউনলোড হচ্ছে… " + String.format(java.util.Locale.US, "%.2f", received / 1048576.0) + " MB / " + String.format(java.util.Locale.US, "%.2f", total / 1048576.0) + " MB (" + (int)(received * 100 / total) + "%)") : ("ডাউনলোড হচ্ছে… " + String.format(java.util.Locale.US, "%.2f", received / 1048576.0) + " MB");
                        mainHandler.post(() -> audioMulkStatus(progress));
                    }
                }
            }
            if (temp.length() < 1000000) throw new Exception("অডিও ফাইলটি সম্পূর্ণ ডাউনলোড হয়নি।");
            if (destination.exists()) destination.delete();
            if (!temp.renameTo(destination)) throw new Exception("অডিও সংরক্ষণ করা যায়নি।");
            mainHandler.post(() -> { mulkDownloading = false; startMulkPlayback(destination); });
        } catch (Exception e) {
            temp.delete();
            mainHandler.post(() -> { mulkDownloading = false; audioMulkStatus("সূরা আল-মুলকের অডিও নামানো যায়নি। Drive ফাইলের অনুমতি ‘যার কাছে লিংক আছে’ করে আবার চেষ্টা করুন।"); });
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void startMulkPlayback(File audioFile) {
        try {
            if (yasinPlayer != null && yasinPlayer.isPlaying()) yasinPlayer.pause();
            if (rahmanPlayer != null && rahmanPlayer.isPlaying()) rahmanPlayer.pause();
            if (mulkPlayer != null) { mulkPlayer.release(); mulkPlayer = null; }
            mulkPlayer = new MediaPlayer();
            mulkPlayer.setDataSource(audioFile.getAbsolutePath());
            mulkPlayer.setOnPreparedListener(player -> { player.start(); audioMulkStatus("সূরা আল-মুলকের তেলাওয়াত চলছে।"); });
            mulkPlayer.setOnCompletionListener(player -> audioMulkStatus("সূরা আল-মুলকের তেলাওয়াত শেষ হয়েছে। আবার শুনতে চাপুন।"));
            mulkPlayer.setOnErrorListener((player, what, extra) -> { audioMulkStatus("অডিও চালানো যায়নি। আবার চেষ্টা করুন।"); return true; });
            mulkPlayer.prepareAsync();
            audioMulkStatus("অডিও চালু হচ্ছে…");
        } catch (Exception e) {
            audioMulkStatus("অডিও চালু করা যায়নি।");
        }
    }

    private void downloadRahman(File destination) {
        File temp = new File(getCacheDir(), "surah-ar-rahman.download");
        HttpURLConnection connection = null;
        try {
            URL url = new URL("https://drive.usercontent.google.com/download?id=1Pl2z1Y7ZYXb-Yp47tpVE3rw3qPOOL_Bt&export=download&confirm=t");
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("ডাউনলোড সার্ভার সাড়া দেয়নি (" + code + ")");
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536]; int n;
                long total = connection.getContentLength(), received = 0, lastReported = 0;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n); received += n;
                    if (received - lastReported >= 524288) {
                        lastReported = received;
                        final String progress = total > 0 ? ("ডাউনলোড হচ্ছে… " + (int)(received * 100 / total) + "%") : ("ডাউনলোড হচ্ছে… " + (received / 1048576) + " MB");
                        mainHandler.post(() -> audioRahmanStatus(progress));
                    }
                }
            }
            if (temp.length() < 1000000) throw new Exception("অডিও ফাইলটি সম্পূর্ণ ডাউনলোড হয়নি।");
            if (destination.exists()) destination.delete();
            if (!temp.renameTo(destination)) throw new Exception("অডিও সংরক্ষণ করা যায়নি।");
            mainHandler.post(() -> { rahmanDownloading = false; startRahmanPlayback(destination); });
        } catch (Exception e) {
            temp.delete();
            mainHandler.post(() -> { rahmanDownloading = false; audioRahmanStatus("সূরা আর-রহমানের অডিও নামানো যায়নি। Drive ফাইলের অনুমতি ‘যার কাছে লিংক আছে’ করে আবার চেষ্টা করুন।"); });
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void startRahmanPlayback(File audioFile) {
        try {
            if (yasinPlayer != null && yasinPlayer.isPlaying()) yasinPlayer.pause();
            if (rahmanPlayer != null) { rahmanPlayer.release(); rahmanPlayer = null; }
            rahmanPlayer = new MediaPlayer();
            rahmanPlayer.setDataSource(audioFile.getAbsolutePath());
            rahmanPlayer.setOnPreparedListener(player -> { player.start(); audioRahmanStatus("সূরা আর-রহমানের তেলাওয়াত চলছে।"); });
            rahmanPlayer.setOnCompletionListener(player -> audioRahmanStatus("সূরা আর-রহমানের তেলাওয়াত শেষ হয়েছে। আবার শুনতে চাপুন।"));
            rahmanPlayer.setOnErrorListener((player, what, extra) -> { audioRahmanStatus("অডিও চালানো যায়নি। আবার চেষ্টা করুন।"); return true; });
            rahmanPlayer.prepareAsync();
            audioRahmanStatus("অডিও চালু হচ্ছে…");
        } catch (Exception e) {
            audioRahmanStatus("অডিও চালু করা যায়নি।");
        }
    }

    private void downloadYasin(File destination) {
        File temp = new File(getCacheDir(), "surah-yasin.download");
        HttpURLConnection connection = null;
        try {
            URL url = new URL("https://drive.usercontent.google.com/download?id=19VhotGH-E_Zr5b8_U5wYdXHxBgwdzfos&export=download&confirm=t");
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("ডাউনলোড সার্ভার সাড়া দেয়নি (" + code + ")");
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536]; int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            if (temp.length() < 1000000) throw new Exception("অডিও ফাইলটি সম্পূর্ণ ডাউনলোড হয়নি।");
            if (destination.exists()) destination.delete();
            if (!temp.renameTo(destination)) throw new Exception("অডিও সংরক্ষণ করা যায়নি।");
            mainHandler.post(() -> { yasinDownloading = false; startYasinPlayback(destination); });
        } catch (Exception e) {
            temp.delete();
            mainHandler.post(() -> { yasinDownloading = false; audioStatus("অডিও নামানো যায়নি। ইন্টারনেট সংযোগ ও Drive-এর লিংক অনুমতি পরীক্ষা করে আবার চাপুন।"); });
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void startYasinPlayback(File audioFile) {
        try {
            if (yasinPlayer != null) { yasinPlayer.release(); yasinPlayer = null; }
            yasinPlayer = new MediaPlayer();
            yasinPlayer.setDataSource(audioFile.getAbsolutePath());
            yasinPlayer.setOnPreparedListener(player -> { player.start(); audioStatus("সূরা ইয়াসিনের তেলাওয়াত চলছে।"); });
            yasinPlayer.setOnCompletionListener(player -> audioStatus("তেলাওয়াত শেষ হয়েছে। আবার শুনতে চাপুন।"));
            yasinPlayer.setOnErrorListener((player, what, extra) -> { audioStatus("অডিও চালানো যায়নি। আবার চেষ্টা করুন।"); return true; });
            yasinPlayer.prepareAsync();
            audioStatus("অডিও চালু হচ্ছে…");
        } catch (Exception e) {
            audioStatus("অডিও চালু করা যায়নি।");
        }
    }

       // App-native copy of the website's "প্রতিষ্ঠান সম্পর্কে জানুন" page.
    // The "আমাদের সেবা" action opens a second native page, never the website.
    private void showServicesPlaceholder() {
        showInstitutionAbout();
    }

    private void showInstitutionAbout() {
        showingWeb = false;
        releaseWebView();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(246,249,246));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(8), dp(14), dp(8));
        bar.setBackgroundColor(Color.rgb(12,73,52));
        TextView back = text("‹  বিভাগসমূহ", 16, Color.WHITE, true);
        back.setOnClickListener(v -> handleAppBack());
        bar.addView(back);
        root.addView(bar);

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(22), dp(18), dp(28));

        TextView title = text("নাজিরপুরী রুকইয়া ও দাওয়াখানা", 23, Color.rgb(12,73,52), true);
        title.setGravity(Gravity.CENTER);
        page.addView(title);
        TextView subtitle = text("কুরআন-সুন্নাহভিত্তিক শরিয়তসম্মত রুকইয়া সেবা কেন্দ্র", 14, Color.rgb(70,94,78), true);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subp = new LinearLayout.LayoutParams(-1,-2);
        subp.topMargin = dp(8);
        page.addView(subtitle, subp);

        addInfoHeading(page, "পরিচালনায়");
        addInfoText(page, "মুফতী রুহুল আমীন নাজিরপুরী\nমুফতী, মুহাদ্দিস, লেখক এবং বিশিষ্ট রাক্বী ও মুদাব্বির");
        addInfoHeading(page, "আমাদের মূলনীতি ও অঙ্গীকার");
        addInfoText(page, "• আল্লাহর উপর পূর্ণ আস্থা ও ভরসা করা\n• কুরআন-সুন্নাহর অনুসরণ করা\n• রোগীদের গোপনীয়তা রক্ষা করা\n• রোগীর কথা মনোযোগ দিয়ে শোনা এবং সমস্যার ধরন বুঝে যথাসাধ্য পরামর্শ দেওয়া\n• চিকিৎসা বা রুকইয়ার ফলাফল সম্পর্কে অবাস্তব নিশ্চয়তা না দেওয়া\n• শরিয়তসম্মত সেবা প্রদান করা।");
        addInfoHeading(page, "রোগীর প্রতি আমাদের অঙ্গীকার");
        addInfoText(page, "প্রত্যেক রোগীর সঙ্গে সম্মান, ধৈর্য ও সহানুভূতিশীল আচরণ করা, ব্যক্তিগত তথ্যের গোপনীয়তা রক্ষা করা, সহজ ভাষায় প্রয়োজনীয় দিকনির্দেশনা দেওয়া এবং প্রয়োজন অনুযায়ী যোগ্য চিকিৎসকের পরামর্শ নিতে উৎসাহিত করা।");
        addInfoHeading(page, "আমাদের সেবার নীতি");
        addInfoText(page, "রুকইয়া শরয়ী কুরআন ও সহিহ সুন্নাহভিত্তিক একটি আধ্যাত্মিক সহায়তা। শিফা একমাত্র আল্লাহ তাআলার পক্ষ থেকে আসে। আমরা সাধ্যমতো আন্তরিক সেবা ও পরামর্শ দেওয়ার চেষ্টা করি।");
        
        addInfoHeading(page, "প্রতিষ্ঠানের ঠিকানা ও যোগাযোগ");
        addInfoText(page, "নাজিরপুরী রুকইয়া ও দাওয়াখানা\nফাইভ স্টার সুপার মার্কেট, ৫ম তলা, সিপাহীপাড়া চৌরাস্তা, রামপাল, মুন্সীগঞ্জ সদর, মুন্সীগঞ্জ।\nচেম্বার: প্রতিদিন সকাল ৯টা থেকে রাত ১১টা পর্যন্ত।\nWhatsApp: 01614-776592\nসিরিয়াল: 01814-778862\nকামাল শেখ: 01410-776592");

        // Introductory video is deliberately the final section on this page.
        addInfoHeading(page, "প্রতিষ্ঠানের পরিচিতিমূলক ভিডিও");
        addInfoText(page, "প্রথমবার ভিডিওতে চাপ দিলে ইন্টারনেটের মাধ্যমে ভিডিওটি ডাউনলোড হবে। ডাউনলোড শেষ হলে চালানো যাবে এবং পরবর্তীতে ইন্টারনেট ছাড়াই দেখা যাবে।");
        int videoWidthDp = (int) (getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density) - dp(36);
        int videoHeightDp = Math.max(dp(180), videoWidthDp * 9 / 16);
        android.widget.FrameLayout videoContainer = new android.widget.FrameLayout(this);
        videoContainer.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams videoParams = new LinearLayout.LayoutParams(-1, videoHeightDp);
        videoParams.topMargin = dp(10);
        TextView videoOpenOverlay = text("▶ ভিডিওটি ওপেন করুন", 18, Color.WHITE, true);
        videoOpenOverlay.setGravity(Gravity.CENTER);
        videoOpenOverlay.setPadding(dp(18), dp(14), dp(18), dp(14));
        GradientDrawable videoOverlayBg = new GradientDrawable();
        videoOverlayBg.setColor(0xCC0C6848);
        videoOverlayBg.setCornerRadius(dp(14));
        videoOpenOverlay.setBackground(videoOverlayBg);
        android.widget.FrameLayout.LayoutParams overlayParams =
                new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        videoContainer.addView(videoOpenOverlay, overlayParams);
        page.addView(videoContainer, videoParams);
        TextView videoStatus = text("", 13, Color.rgb(65,78,68), false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1,-2);
        statusParams.topMargin = dp(8);
        page.addView(videoStatus, statusParams);
        ProgressBar videoProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        videoProgress.setMax(100);
        videoProgress.setVisibility(View.GONE);
        page.addView(videoProgress, new LinearLayout.LayoutParams(-1, dp(6)));
        TextView videoAction = text("ভিডিও চালান", 16, Color.WHITE, true);
        videoAction.setGravity(Gravity.CENTER);
        videoAction.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable videoButtonBg = new GradientDrawable();
        videoButtonBg.setColor(Color.rgb(12,104,72));
        videoButtonBg.setCornerRadius(dp(14));
        videoAction.setBackground(videoButtonBg);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1,-2);
        actionParams.topMargin = dp(12);
        page.addView(videoAction, actionParams);
        File savedIntroVideo = new File(getFilesDir(), "institution_intro.mp4");
        if (savedIntroVideo.exists() && savedIntroVideo.length() > 0) {
            videoStatus.setText("ভিডিওটি এই ডিভাইসে সংরক্ষিত আছে। অফলাইনেও চালানো যাবে।");
            videoAction.setText("ভিডিও চালান");
        }
        videoAction.setOnClickListener(v -> {
            if (savedIntroVideo.exists() && savedIntroVideo.length() > 0) {
                playInstitutionVideo(savedIntroVideo);
            } else {
                downloadInstitutionVideo(savedIntroVideo, videoProgress, videoStatus, videoAction);
            }
        });
        // The centered prompt and the bottom button trigger the same video action.
        videoOpenOverlay.setOnClickListener(v -> videoAction.performClick());

        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
        setAppContentView(root, false);
    }

    private void showInstitutionServices() {
        showingWeb = false;
        releaseWebView();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(246,249,246));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(8), dp(14), dp(8));
        bar.setBackgroundColor(Color.rgb(12,73,52));
        TextView back = text("‹  প্রতিষ্ঠান সম্পর্কে", 16, Color.WHITE, true);
        back.setOnClickListener(v -> showInstitutionAbout());
        bar.addView(back);
        root.addView(bar);

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(24), dp(18), dp(30));
        TextView title = text("আমাদের সেবাসমূহ", 24, Color.rgb(12,73,52), true);
        title.setGravity(Gravity.CENTER);
        page.addView(title);
        TextView intro = text("কুরআন ও সহিহ সুন্নাহর আলোকে শরিয়তসম্মত রুকইয়া এবং প্রয়োজনীয় দিকনির্দেশনা", 15, Color.rgb(55,79,62), true);
        intro.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1,-2);
        ip.topMargin = dp(10);
        page.addView(intro, ip);

        addInfoHeading(page, "যেসব বিষয়ে পরামর্শ ও রুকইয়ার দিকনির্দেশনা");
        addInfoText(page, "জিন-পরী বা অস্বাভাবিক ভয়ের অনুভূতি, জাদু-টোনা বা কুফরি বাণের আশঙ্কা, বদনজর, দুঃস্বপ্ন ও ঘুমের ভয়, শিশুদের অস্থিরতা, স্বামী-স্ত্রীর পারিবারিক অমিল, ব্যবসা-বাণিজ্যসংক্রান্ত দুশ্চিন্তা এবং মাথাব্যথা, মাইগ্রেন, শ্বাসকষ্ট, বুকব্যথা, বুক ধড়ফড়, শরীরব্যথা বা অন্যান্য শারীরিক সমস্যায় কুরআন-সুন্নাহভিত্তিক দোয়া, রুকইয়া ও পরামর্শের ব্যবস্থা রয়েছে।");
        addInfoHeading(page, "গুরুত্বপূর্ণ স্বাস্থ্য-সতর্কতা");
        addInfoText(page, "রুকইয়া আধ্যাত্মিক সহায়তা; এটি চিকিৎসকের পরীক্ষা, রোগ নির্ণয় বা চিকিৎসার বিকল্প নয়। শ্বাসকষ্ট, বুকব্যথা বা অন্য কোনো শারীরিক সমস্যায় যোগ্য চিকিৎসকের পরামর্শ নিন। চিকিৎসা বন্ধ বা বিলম্ব করবেন না। কোনো সমস্যাকে নিশ্চিতভাবে জিন, জাদু বা বদনজরের ফল বলা হয় না।");
        addInfoHeading(page, "পরামর্শ ও যোগাযোগ");
        addInfoText(page, "মুফতী রুহুল আমীন নাজিরপুরী\nWhatsApp: 01614-776592\nসিরিয়ালের জন্য কল: 01814-778862\nকামাল শেখ: 01410-776592\nঠিকানা: ফাইভ স্টার সুপার মার্কেট, ৫ম তলা, সিপাহীপাড়া চৌরাস্তা, রামপাল, মুন্সীগঞ্জ সদর, মুন্সীগঞ্জ।");
        TextView backButton = text("‹  প্রতিষ্ঠানের পরিচিতিতে ফিরে যান", 15, Color.WHITE, true);
        backButton.setGravity(Gravity.CENTER);
        backButton.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable backBg = new GradientDrawable();
        backBg.setColor(Color.rgb(12,104,72));
        backBg.setCornerRadius(dp(14));
        backButton.setBackground(backBg);
        LinearLayout.LayoutParams rb = new LinearLayout.LayoutParams(-1,-2);
        rb.topMargin = dp(22);
        page.addView(backButton, rb);
        backButton.setOnClickListener(v -> showInstitutionAbout());

        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
        setAppContentView(root, false);
    }

    private void downloadInstitutionVideo(File destination, ProgressBar progress, TextView status,
                                          TextView action) {
        if (!isNetworkAvailable()) {
            status.setText("ভিডিও ডাউনলোড করতে ইন্টারনেট সংযোগ চালু করুন।");
            return;
        }
        action.setEnabled(false);
        action.setText("ডাউনলোড হচ্ছে…");
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        status.setText("ভিডিও ডাউনলোড শুরু হচ্ছে…");
        new Thread(() -> {
            File temp = new File(getFilesDir(), "institution_intro.mp4.part");
            HttpURLConnection connection = null;
            try {
                URL url = new URL("https://drive.usercontent.google.com/download?id=1NF_XD0ii7FDkijDzwB75KI80z5eZY5Ai&export=download&confirm=t");
                final HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                connection = conn;
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
                conn.setRequestProperty("Accept", "video/mp4,application/octet-stream,*/*");
                int code = conn.getResponseCode();
                String type = conn.getContentType();
                if (code < 200 || code >= 300 || (type != null && (type.contains("text/html") || type.contains("application/json")))) {
                    throw new java.io.IOException("Google Drive ভিডিও ফাইল সরাসরি দেয়নি (HTTP " + code + ")। লিংকের শেয়ারিং অনুমতি পরীক্ষা করুন।");
                }
                long total = conn.getContentLength();
                mainHandler.post(() -> {
                    progress.setIndeterminate(total <= 0);
                    if (total > 0) progress.setMax(100);
                });
                long downloaded = 0;
                byte[] buffer = new byte[64 * 1024];
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(temp)) {
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        out.write(buffer, 0, count);
                        downloaded += count;
                        final long done = downloaded;
                        if (total > 0) {
                            int percent = (int) Math.min(100, (done * 100) / total);
                            String message = String.format(Locale.US, "ডাউনলোড: %.1f MB / %.1f MB (%d%%)",
                                done / 1048576.0, total / 1048576.0, percent);
                            mainHandler.post(() -> {
                                progress.setIndeterminate(false);
                                progress.setProgress(percent);
                                status.setText(message);
                            });
                        } else if (downloaded % (1024 * 1024) < buffer.length) {
                            String message = String.format(Locale.US, "ডাউনলোড হয়েছে: %.1f MB", done / 1048576.0);
                            mainHandler.post(() -> status.setText(message));
                        }
                    }
                    out.flush();
                }
                if (downloaded < 1024) throw new java.io.IOException("ডাউনলোড করা ফাইলটি ভিডিও নয় বা অসম্পূর্ণ।");
                if (destination.exists()) destination.delete();
                if (!temp.renameTo(destination)) throw new java.io.IOException("ভিডিও সংরক্ষণ করা যায়নি।");
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    status.setText("ডাউনলোড সম্পন্ন। ভিডিওটি এখন অফলাইনেও দেখা যাবে।");
                    action.setEnabled(true);
                    action.setText("▶ ভিডিও চালান");
                    playInstitutionVideo(destination);
                });
            } catch (Exception e) {
                temp.delete();
                String message = e.getMessage() == null ? "ভিডিও ডাউনলোড করা যায়নি।" : e.getMessage();
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    status.setText(message);
                    action.setEnabled(true);
                    action.setText("আবার ডাউনলোড করুন");
                });
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "institution-video-download").start();
    }

    private void playInstitutionVideo(File videoFile) {
        try {
            if (videoFile == null || !videoFile.exists() || videoFile.length() == 0) {
                android.widget.Toast.makeText(this, "ভিডিও ফাইলটি পাওয়া যায়নি।", android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            Uri videoUri = new Uri.Builder()
                .scheme("content")
                .authority(getPackageName() + ".video-stream")
                .appendPath("video")
                .appendPath(videoFile.getName())
                .build();
            intent.setDataAndType(videoUri, "video/mp4");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(Intent.createChooser(intent, "ভিডিও চালানোর অ্যাপ বেছে নিন"));
            } catch (android.content.ActivityNotFoundException e) {
                android.widget.Toast.makeText(this,
                    "ফোনে কোনো ভিডিও প্লেয়ার পাওয়া যায়নি। একটি ভিডিও প্লেয়ার ইনস্টল করুন।",
                    android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "ভিডিও চালানো যায়নি: " + e.getMessage(),
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private boolean isNetworkAvailable() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception ignored) { return false; }
    }

    private void addInfoHeading(LinearLayout page, String value) {
        TextView heading = text(value, 17, Color.rgb(12,73,52), true);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1,-2);
        hp.topMargin = dp(20);
        page.addView(heading, hp);
    }

    private void addInfoText(LinearLayout page, String value) {
        TextView body = text(value, 14, Color.rgb(55,66,58), false);
        body.setLineSpacing(dp(3), 1.0f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1,-2);
        tp.topMargin = dp(8);
        page.addView(body, tp);
    }

    private void showSettings() {
        showingWeb = false;
        releaseWebView();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(isRtlLanguage() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        root.setBackgroundColor(Color.rgb(190, 222, 219));

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(18), dp(12), dp(18), dp(12));
        toolbar.setBackgroundColor(Color.rgb(0, 77, 66));
        TextView back = text("←", 30, Color.rgb(160, 220, 205), true);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> handleAppBack());
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(48)));
        TextView heading = text("সেটিংস", 25, Color.WHITE, true);
        heading.setGravity(Gravity.CENTER);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView menu = text("☰", 29, Color.rgb(160, 220, 205), true);
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("অ্যাপ মেনু");
        menu.setOnClickListener(v -> showHomeMenu());
        toolbar.addView(menu, new LinearLayout.LayoutParams(dp(52), dp(48)));
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(20), dp(28), dp(20), dp(26));
        GradientDrawable outerBg = new GradientDrawable();
        outerBg.setColor(Color.rgb(218, 244, 240));
        outerBg.setCornerRadius(dp(34));
        outer.setBackground(outerBg);
        outer.setElevation(dp(2));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.rgb(218, 244, 240));
        cardBg.setCornerRadius(dp(30));
        cardBg.setStroke(dp(1), Color.rgb(197, 230, 225));
        card.setBackground(cardBg);
        card.setClipToOutline(true);

        android.content.SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
        String selectedArabic = prefs.getString("arabic_font", "Noorehuda (Default)");
        String selectedQuranFont = prefs.getString("quran_arabic_font", "Noorehuda");
        String selectedQuranScript = prefs.getString("quran_script", "indopak");
        String selectedBangla = prefs.getString("bangla_font", "Solaiman Lipi");
        addPrayerAlarmToggle(card);
        String selectedLanguage = getSelectedLanguageLabel();
        addSettingsRow(card, "ভাষা", selectedLanguage, () -> showLanguagePicker());
        // Keep the app-wide Arabic and Bangla font settings independent from Quran script/font.
        addSettingsRow(card, "আরবি ফন্ট", selectedArabic, () -> showFontPicker(true));
        addSettingsRow(card, "বাংলা ফন্ট", selectedBangla, () -> showFontPicker(false));
        // Quran script and Quran font are independently selectable settings.
        addSettingsRow(card, "কুরআনের লিপি", "বাংলাদেশি (ইন্দো-পাক)", () -> showQuranScriptPicker());
        addSettingsRow(card, "কুরআনের ফন্ট", selectedQuranFont, () -> showQuranFontPicker());
        addFontSizeControl(card, "আরবি লেখার সাইজ", "arabic_text_size", 22, 14, 40);
        addFontSizeControl(card, "বাংলা লেখার সাইজ", "bangla_text_size", 15, 12, 34);

        LinearLayout extra = new LinearLayout(this);
        extra.setOrientation(LinearLayout.VERTICAL);
        extra.setPadding(dp(22), dp(14), dp(22), dp(18));
        TextView website = text("ওয়েবসাইট খুলুন  ›", 16, Color.rgb(0, 92, 76), true);
        website.setPadding(0, dp(8), 0, dp(8));
        website.setOnClickListener(v -> showWeb(HOME_URL));
        extra.addView(website);
        TextView about = text("আমাদের সম্পর্কে জানুন  ›", 16, Color.rgb(0, 92, 76), true);
        about.setPadding(0, dp(8), 0, dp(8));
        about.setOnClickListener(v -> showAboutDialog());
        extra.addView(about);
        card.addView(extra);
        outer.addView(card, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(outer);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setAppContentView(root, false);
    }

    private String loadFontDataUri(String assetName) {
        try (InputStream in = getAssets().open(assetName); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return "data:font/ttf;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
        } catch (Exception e) { android.util.Log.e("NazirpuriFont", "Unable to load " + assetName, e); return ""; }
    }

    private void applySelectedFonts(WebView view) {
        if (view == null) return;
        android.content.SharedPreferences fp = getSharedPreferences("app_preferences", MODE_PRIVATE);
        String bn = fp.getString("bangla_font", "Solaiman Lipi");
        String ar = fp.getString("arabic_font", "Noorehuda (Default)");
        int bSize = fp.getInt("bangla_text_size", 15), aSize = fp.getInt("arabic_text_size", 22);
        // Do not resize the Blogger landing page; its layout and icons stay fixed.
        boolean isWebsiteHome = false;
        try {
            Uri current = Uri.parse(view.getUrl() == null ? "" : view.getUrl());
            isWebsiteHome = "nazirpuriruqyah.blogspot.com".equalsIgnoreCase(current.getHost())
                    && (current.getPath() == null || current.getPath().isEmpty() || "/".equals(current.getPath()))
                    && (current.getQuery() == null || current.getQuery().isEmpty() || current.getQuery().startsWith("m="));
        } catch (Exception ignored) { }
        String banglaFace = "Solaiman Lipi".equals(bn) ? "SolaimanLipi" : "'Noto Sans Bengali'";
        // Keep the selected Arabic typeface on hadith pages too; remove only unwanted ornament glyphs below.
        String arabicFace = "Me Quran".equals(ar) ? "MeQuran" : ("KFGQPC".equals(ar) ? "KFGQPC" : "Noorehuda");
        String noorehudaDataUri = loadFontDataUri("Noorehuda.ttf");
        String kfgqpcDataUri = loadFontDataUri("KFGQPCFresh.ttf");
        String meQuranDataUri = loadFontDataUri("MeQuran.ttf");
        String css = "@font-face{font-family:SolaimanLipi;src:url('file:///android_asset/SolaimanLipi.ttf') format('truetype');}" +
                "@font-face{font-family:Noorehuda;src:url('" + noorehudaDataUri + "') format('truetype');font-style:normal;font-weight:normal;}" +
                "@font-face{font-family:KFGQPC;src:url('" + kfgqpcDataUri + "') format('truetype');font-style:normal;font-weight:normal;}" +
                "@font-face{font-family:MeQuran;src:url('" + meQuranDataUri + "') format('truetype');font-style:normal;font-weight:normal;}" +
                "html,body{font-family:" + banglaFace + ",'Noto Sans Bengali',sans-serif !important;}" +
                "body *:not(.clock):not(.clock *){font-family:" + banglaFace + ",'Noto Sans Bengali',sans-serif !important;}" +
                (isWebsiteHome ? "" : "body *:not(.clock):not(.clock *){font-size:" + bSize + "px !important;}") +
                "body .nazirpuri-arabic-font-run,body .har,body .word-ar,body .ar,body .dar,body .nq-arabic,body .nq-bism,body .nq-arname,body [lang='ar'],body [dir='rtl']{font-family:" + arabicFace + ",'Noto Naskh Arabic',serif !important;" + (isWebsiteHome ? "" : "font-size:" + aSize + "px !important;") + "direction:rtl !important;unicode-bidi:isolate !important;}" + "body .nq-arabic{font-family:Noorehuda,serif !important;}" +
                ".clock{font-size:300px!important;font-family:sans-serif-condensed,sans-serif!important;}.clock>span{font-size:inherit!important;}";
        String js = "(function(){try{" +
                "var css=" + JSONObject.quote(css) + ";" +
                "var st=document.getElementById('nazirpuri-app-fonts');if(!st){st=document.createElement('style');st.id='nazirpuri-app-fonts';(document.head||document.documentElement).appendChild(st);}st.textContent=css;" +
                "var face=" + JSONObject.quote(arabicFace) + ",size=" + (isWebsiteHome ? "null" : JSONObject.quote(aSize + "px")) + ";" +
                "function applyArabic(){if(!document.body)return;var fam=face+', serif';document.querySelectorAll('.har,.word-ar,.ar,.dar,.nq-arabic,.nq-bism,.nq-arname,[lang=ar],[dir=rtl]').forEach(function(e){var selectedFace=e.classList.contains('nq-arabic')?'Noorehuda':fam;e.style.setProperty('font-family',selectedFace,'important');if(size)e.style.setProperty('font-size',size,'important');else e.style.removeProperty('font-size');e.style.setProperty('direction','rtl','important');});var walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null),node,nodes=[];var ar=/[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDFF\uFE70-\uFEFF]+/g;while((node=walker.nextNode()))nodes.push(node);" +
                "for(var ni=0;ni<nodes.length;ni++){node=nodes[ni];var el=node.parentElement;if(!el)continue;var val=node.nodeValue||'';val=val.replace(/[\\u06D6-\\u06ED\\uFD3E\\uFD3F]/g,'');if(face==='KFGQPC')val=val.replace(/[\\u06ED\\uFD3E\\uFD3F\\u06E9\\u06DF\\u06E0\\u25CF\\u25CB\\u25C9\\u25CE\\u25EF\\u2B24\\u2B55\\u26AB\\u26AA\\u2B58\\u25A0\\u25A1\\u25C7\\u25C6●○◉◎⬤⚫]/g,'');if(val!==node.nodeValue)node.nodeValue=val;if(el.closest('.nazirpuri-arabic-font-run,.ar,.dar,.nq-arabic,.nq-bism,.nq-arname,[lang=ar],[dir=rtl]')||/^(SCRIPT|STYLE|TEXTAREA|INPUT)$/i.test(el.tagName))continue;ar.lastIndex=0;if(!ar.test(val))continue;ar.lastIndex=0;var frag=document.createDocumentFragment(),last=0,m;while((m=ar.exec(val))){if(m.index>last)frag.appendChild(document.createTextNode(val.slice(last,m.index)));var span=document.createElement('span');span.className='nazirpuri-arabic-font-run';span.textContent=m[0];span.style.setProperty('font-family',fam,'important');if(size)span.style.setProperty('font-size',size,'important');span.style.setProperty('direction','rtl','important');frag.appendChild(span);last=ar.lastIndex;}if(last<val.length)frag.appendChild(document.createTextNode(val.slice(last)));node.parentNode.replaceChild(frag,node);}}" +
                "applyArabic();if(!window.__nazirpuriArabicFontObserver){window.__nazirpuriArabicFontObserver=true;new MutationObserver(function(){applyArabic();}).observe(document.body,{childList:true,subtree:true,characterData:true});}" +
                "}catch(e){console.log('App font update:',e);}})();";
        view.evaluateJavascript(js, null);
    }

    private void showIndividualPrayerAlarmDialog(String prayerKey, String prayerName) {
        if (isFinishing() || isDestroyed()) return;
        if (!("Fajr".equals(prayerKey) || "Dhuhr".equals(prayerKey) || "Asr".equals(prayerKey)
                || "Maghrib".equals(prayerKey) || "Isha".equals(prayerKey))) return;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(16), dp(22), dp(12));
        TextView description = text(prayerName + " ওয়াক্তের আজান কখন বাজবে তা নির্ধারণ করুন।", 14, Color.rgb(65, 82, 74), false);
        panel.addView(description);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        TextView label = text(prayerName + " এর আজান", 17, Color.rgb(28, 55, 42), true);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView state = text("", 15, Color.rgb(0, 110, 75), true);
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setTextOn("ON");
        toggle.setTextOff("OFF");
        toggle.setShowText(true);
        boolean initial = PrayerAlarmSystem.isPrayerEnabled(this, prayerKey);
        toggle.setChecked(initial);
        state.setText(initial ? "চালু" : "বন্ধ");
        state.setTextColor(initial ? Color.rgb(0, 110, 75) : Color.rgb(160, 75, 60));
        row.addView(state);
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(-2, -2);
        switchLp.leftMargin = dp(10);
        row.addView(toggle, switchLp);
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            state.setText(enabled ? "চালু" : "বন্ধ");
            state.setTextColor(enabled ? Color.rgb(0, 110, 75) : Color.rgb(160, 75, 60));
            PrayerAlarmSystem.setPrayerEnabled(MainActivity.this, prayerKey, enabled);
            if (enabled && PrayerAlarmSystem.isEnabled(MainActivity.this) && android.os.Build.VERSION.SDK_INT >= 31) {
                android.app.AlarmManager manager = (android.app.AlarmManager)getSystemService(ALARM_SERVICE);
                if (manager != null && !manager.canScheduleExactAlarms()) promptExactAlarmPermission();
            }
        });
        panel.addView(row);

        TextView timingTitle = text("আজান কখন বাজবে?", 16, Color.rgb(28, 55, 42), true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(12);
        panel.addView(timingTitle, titleLp);

        String[] timingLabels = {"ওয়াক্ত শুরু হওয়ার সঙ্গে সঙ্গে", "ওয়াক্তের কত মিনিট আগে", "ওয়াক্তের কত মিনিট পরে", "নিজে সময় নির্ধারণ করুন"};
        String savedMode = PrayerAlarmSystem.getAlarmMode(this, prayerKey);
        int selectedMode = "BEFORE".equals(savedMode) ? 1 : "AFTER".equals(savedMode) ? 2 : "CUSTOM".equals(savedMode) ? 3 : 0;
        android.widget.Spinner timingSpinner = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, timingLabels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        timingSpinner.setAdapter(adapter);
        timingSpinner.setSelection(selectedMode);
        LinearLayout.LayoutParams spinnerLp = new LinearLayout.LayoutParams(-1, dp(50));
        spinnerLp.topMargin = dp(5);
        panel.addView(timingSpinner, spinnerLp);

        LinearLayout offsetRow = new LinearLayout(this);
        offsetRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView offsetLabel = text("মিনিটের সংখ্যা", 14, Color.rgb(65, 82, 74), false);
        offsetRow.addView(offsetLabel, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.NumberPicker minutePicker = new android.widget.NumberPicker(this);
        minutePicker.setMinValue(1);
        minutePicker.setMaxValue(180);
        minutePicker.setWrapSelectorWheel(false);
        minutePicker.setValue(Math.max(1, Math.min(180, PrayerAlarmSystem.getAlarmOffsetMinutes(this, prayerKey) == 0 ? 5 : PrayerAlarmSystem.getAlarmOffsetMinutes(this, prayerKey))));
        offsetRow.addView(minutePicker, new LinearLayout.LayoutParams(dp(90), dp(48)));
        panel.addView(offsetRow);

        android.widget.TimePicker customTimePicker = new android.widget.TimePicker(this);
        customTimePicker.setIs24HourView(true);
        String savedCustom = PrayerAlarmSystem.getCustomAlarmTime(this, prayerKey);
        try {
            String[] parts = savedCustom.split(":");
            customTimePicker.setHour(Integer.parseInt(parts[0]));
            customTimePicker.setMinute(Integer.parseInt(parts[1]));
        } catch (Exception ignored) {
            customTimePicker.setHour(5);
            customTimePicker.setMinute(0);
        }
        panel.addView(customTimePicker);

        Runnable updateTimingVisibility = () -> {
            int mode = timingSpinner.getSelectedItemPosition();
            offsetRow.setVisibility((mode == 1 || mode == 2) ? View.VISIBLE : View.GONE);
            customTimePicker.setVisibility(mode == 3 ? View.VISIBLE : View.GONE);
        };
        timingSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                updateTimingVisibility.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        updateTimingVisibility.run();

        TextView previewButton = text("▶  পূর্ণ আজান শুনুন", 16, Color.WHITE, true);
        previewButton.setGravity(Gravity.CENTER);
        previewButton.setPadding(dp(14), dp(13), dp(14), dp(13));
        GradientDrawable previewBg = new GradientDrawable();
        previewBg.setColor(Color.rgb(16, 112, 78));
        previewBg.setCornerRadius(dp(14));
        previewButton.setBackground(previewBg);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, -2);
        previewLp.topMargin = dp(12);
        panel.addView(previewButton, previewLp);
        previewButton.setOnClickListener(v -> playAdhanPreview(previewButton));

        String masterNote = PrayerAlarmSystem.isEnabled(this)
                ? "এই ওয়াক্তের সেটিং অন্য ওয়াক্তের সেটিং থেকে আলাদা।"
                : "হোম পেজের সেটিংসে সামগ্রিক আজান অ্যালার্ম বন্ধ আছে। এই ওয়াক্ত চালু করতে সামগ্রিক অ্যালার্মও চালু করুন।";
        TextView note = text(masterNote, 12, Color.rgb(92, 105, 96), false);
        note.setLineSpacing(dp(2), 1.0f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(8);
        panel.addView(note, noteLp);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(prayerName + " আজান অ্যালার্ম")
                .setView(panel)
                .setPositiveButton("সেটিং সংরক্ষণ", null)
                .setNegativeButton("বন্ধ করুন", (d, which) -> d.dismiss())
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int position = timingSpinner.getSelectedItemPosition();
            String mode = position == 1 ? "BEFORE" : position == 2 ? "AFTER" : position == 3 ? "CUSTOM" : "START";
            String custom = String.format(Locale.US, "%02d:%02d", customTimePicker.getHour(), customTimePicker.getMinute());
            PrayerAlarmSystem.setAlarmTiming(MainActivity.this, prayerKey, mode, minutePicker.getValue(), custom);
            android.widget.Toast.makeText(MainActivity.this, " " + prayerName + " আজান অ্যালার্মের সময় সংরক্ষণ হয়েছে।", android.widget.Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void playAdhanPreview(TextView button) {
        if (adhanPreviewPlayer != null) {
            try {
                if (adhanPreviewPlayer.isPlaying()) {
                    adhanPreviewPlayer.stop();
                    adhanPreviewPlayer.release();
                    adhanPreviewPlayer = null;
                    button.setText("▶  পূর্ণ আজান শুনুন");
                    return;
                }
                adhanPreviewPlayer.release();
            } catch (Exception ignored) { }
            adhanPreviewPlayer = null;
        }
        File audio = PrayerAlarmSystem.audioFile(this);
        if (!audio.isFile() || audio.length() < 100000) {
            if (adhanPreviewWaiting) return;
            adhanPreviewWaiting = true;
            button.setText("অডিও ডাউনলোড হচ্ছে…");
            PrayerAlarmSystem.ensureAudioDownloaded(this);
            waitForAdhanPreview(button, 0);
            return;
        }
        startAdhanPreview(audio, button);
    }

    private void waitForAdhanPreview(TextView button, int attempt) {
        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) {
                adhanPreviewWaiting = false;
                return;
            }
            File audio = PrayerAlarmSystem.audioFile(this);
            if (audio.isFile() && audio.length() > 100000) {
                adhanPreviewWaiting = false;
                startAdhanPreview(audio, button);
            } else if (attempt < 90) {
                waitForAdhanPreview(button, attempt + 1);
            } else {
                adhanPreviewWaiting = false;
                button.setText("▶  পূর্ণ আজান শুনুন");
                android.widget.Toast.makeText(this, "আজানের অডিও ডাউনলোড হয়নি। ইন্টারনেট সংযোগ পরীক্ষা করে আবার চেষ্টা করুন।", android.widget.Toast.LENGTH_LONG).show();
            }
        }, 700);
    }

    private void startAdhanPreview(File audio, TextView button) {
        try {
            adhanPreviewPlayer = new MediaPlayer();
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                adhanPreviewPlayer.setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build());
            }
            adhanPreviewPlayer.setDataSource(audio.getAbsolutePath());
            adhanPreviewPlayer.setOnPreparedListener(player -> {
                player.start();
                button.setText("■  আজান বন্ধ করুন");
            });
            adhanPreviewPlayer.setOnCompletionListener(player -> {
                try { player.release(); } catch (Exception ignored) { }
                if (adhanPreviewPlayer == player) adhanPreviewPlayer = null;
                button.setText("▶  পূর্ণ আজান শুনুন");
            });
            adhanPreviewPlayer.setOnErrorListener((player, what, extra) -> {
                try { player.release(); } catch (Exception ignored) { }
                if (adhanPreviewPlayer == player) adhanPreviewPlayer = null;
                button.setText("▶  পূর্ণ আজান শুনুন");
                android.widget.Toast.makeText(this, "আজানের অডিও চালানো যায়নি।", android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
            adhanPreviewPlayer.prepareAsync();
        } catch (Exception error) {
            if (adhanPreviewPlayer != null) {
                try { adhanPreviewPlayer.release(); } catch (Exception ignored) { }
                adhanPreviewPlayer = null;
            }
            button.setText("▶  পূর্ণ আজান শুনুন");
            android.widget.Toast.makeText(this, "আজানের অডিও চালু করা যায়নি।", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void stopAdhanPreview() {
        if (adhanPreviewPlayer != null) {
            try { if (adhanPreviewPlayer.isPlaying()) adhanPreviewPlayer.stop(); } catch (Exception ignored) { }
            try { adhanPreviewPlayer.release(); } catch (Exception ignored) { }
            adhanPreviewPlayer = null;
        }
        adhanPreviewWaiting = false;
    }

    private void addPrayerAlarmToggle(LinearLayout card) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(Color.WHITE);
        panelBg.setCornerRadius(dp(18));
        panelBg.setStroke(dp(2), Color.rgb(25, 125, 91));
        panel.setBackground(panelBg);

        TextView heading = text("আজান অ্যালার্ম সেটিংস", 19, Color.rgb(0, 92, 67), true);
        panel.addView(heading);

        TextView description = text("পাঁচ ওয়াক্ত নামাজের শুরু ওয়াক্তে পূর্ণ আজান বাজানো চালু বা বন্ধ করুন।", 13, Color.rgb(66, 83, 76), false);
        description.setLineSpacing(dp(2), 1.0f);
        LinearLayout.LayoutParams descriptionLp = new LinearLayout.LayoutParams(-1, -2);
        descriptionLp.topMargin = dp(6);
        panel.addView(description, descriptionLp);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        TextView label = text("আজান বাজবে", 17, Color.rgb(28, 42, 39), true);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));

        TextView state = text("", 15, Color.rgb(0, 110, 75), true);
        android.widget.Switch alarmSwitch = new android.widget.Switch(this);
        alarmSwitch.setTextOn("ON");
        alarmSwitch.setTextOff("OFF");
        alarmSwitch.setShowText(true);
        android.content.SharedPreferences alarmPrefs = getSharedPreferences(PrayerAlarmSystem.PREFS, MODE_PRIVATE);
        boolean initialEnabled = alarmPrefs.getBoolean(PrayerAlarmSystem.KEY_ENABLED, true);
        alarmSwitch.setChecked(initialEnabled);
        state.setText(initialEnabled ? "চালু" : "বন্ধ");
        row.addView(state, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(-2, -2);
        switchLp.leftMargin = dp(10);
        row.addView(alarmSwitch, switchLp);
        alarmSwitch.setOnCheckedChangeListener((button, enabled) -> {
            state.setText(enabled ? "চালু" : "বন্ধ");
            state.setTextColor(enabled ? Color.rgb(0, 110, 75) : Color.rgb(160, 75, 60));
            PrayerAlarmSystem.setEnabled(MainActivity.this, enabled);
            if (enabled && android.os.Build.VERSION.SDK_INT >= 31) {
                android.app.AlarmManager manager = (android.app.AlarmManager)getSystemService(ALARM_SERVICE);
                if (manager != null && !manager.canScheduleExactAlarms()) {
                    new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("নির্ভুল অ্যালার্মের অনুমতি")
                        .setMessage("নামাজের শুরু ওয়াক্তে যথাসময়ে আজান বাজানোর জন্য অ্যালার্ম অনুমতি চালু করুন।")
                        .setPositiveButton("অনুমতি দিন", (dialog, which) -> {
                            openExactAlarmPermissionSettings();
                        })
                        .setNegativeButton("পরে", null)
                        .show();
                }
            }
        });
        panel.addView(row);

        TextView note = text("প্রথমবার ইন্টারনেট থাকলে অডিও ডাউনলোড হবে। এরপর ফোনে সংরক্ষিত অডিও অফলাইনেও বাজবে।", 12, Color.rgb(76, 105, 91), false);
        note.setLineSpacing(dp(2), 1.0f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(8);
        panel.addView(note, noteLp);

        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(-1, -2);
        panelLp.bottomMargin = dp(18);
        card.addView(panel, 0, panelLp);
    }

    private void addFontSizeControl(LinearLayout card, String label, String prefKey, int defaultSize, int min, int max) {
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20),dp(12),dp(20),dp(14));
        TextView title=text(label,17,Color.rgb(28,42,39),true);
        panel.addView(title);
        android.content.SharedPreferences prefs=getSharedPreferences("app_preferences",MODE_PRIVATE);
        int current=prefs.getInt(prefKey,defaultSize);
        TextView value=text(current+" px",15,Color.rgb(0,91,77),true);
        value.setGravity(Gravity.CENTER);
        panel.addView(value,new LinearLayout.LayoutParams(-1,-2));
        SeekBar seek=new SeekBar(this);
        seek.setMax(max-min); seek.setProgress(Math.max(0,Math.min(max-min,current-min)));
        seek.setContentDescription(label+" পরিবর্তন");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                int size=min+progress; value.setText(size+" px");
                if(fromUser){
                    prefs.edit().putInt(prefKey,size).apply();
                    if(webView!=null)applySelectedFonts(webView);
                }
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        panel.addView(seek,new LinearLayout.LayoutParams(-1,dp(38)));
        card.addView(panel,new LinearLayout.LayoutParams(-1,-2));
        View divider=new View(this); divider.setBackgroundColor(Color.rgb(192,225,220));
        card.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
    }
    private boolean isRtlLanguage() {
        String lang = getSharedPreferences("app_preferences", MODE_PRIVATE).getString("app_language", "bn");
        return "ar".equals(lang) || "ur".equals(lang);
    }

    private String getSelectedLanguageLabel() {
        android.content.SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
        String code = prefs.getString("app_language", "bn");
        if ("ar".equals(code)) return "العربية";
        if ("ur".equals(code)) return "اردو";
        if ("en".equals(code)) return "English";
        return "বাংলা (ডিফল্ট)";
    }

    private void showLanguagePicker() {
        android.content.SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
        final String[] labels = {"বাংলা (ডিফল্ট)", "العربية", "اردو", "English"};
        final String[] codes = {"bn", "ar", "ur", "en"};
        String current = prefs.getString("app_language", "bn");
        int checked = 0;
        for (int i = 0; i < codes.length; i++) {
            if (codes[i].equals(current)) { checked = i; break; }
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle(localizedText("ভাষা নির্বাচন করুন"))
            .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                prefs.edit().putString("app_language", codes[which]).apply();
                dialog.dismiss();
                android.widget.Toast.makeText(this,
                    labels[which] + " " + localizedText("নির্বাচিত হয়েছে"), android.widget.Toast.LENGTH_SHORT).show();
                screenBackStack.clear();
                showHome();
            })
            .setNegativeButton(localizedText("বন্ধ"), null)
            .show();
    }

    private void addSettingsRow(LinearLayout card, String labelText, String valueText, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(22), dp(22), dp(20), dp(22));
        TextView label = text(labelText, 20, Color.rgb(28, 42, 39), true);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = text(valueText + (action == null ? "" : "  ⌄"), 17, Color.rgb(0, 91, 77), true);
        value.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        row.addView(value, new LinearLayout.LayoutParams(-2, -2));
        if (action != null) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> { action.run(); });
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        View divider = new View(this);
        divider.setBackgroundColor(Color.rgb(192, 225, 220));
        card.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }
    private void showQuranScriptPicker() {
        android.content.SharedPreferences p = getSharedPreferences("app_preferences", MODE_PRIVATE);
        final String[] opts = {"বাংলাদেশি (ইন্দো-পাক)"};
        new android.app.AlertDialog.Builder(this)
            .setTitle("কুরআনের লিপি নির্বাচন করুন")
            .setSingleChoiceItems(opts, 0, (d, which) -> {
                p.edit().putString("quran_script", "indopak").apply();
                d.dismiss();
                if (webView != null && showingWeb) webView.evaluateJavascript("if(window.nqSetScript)window.nqSetScript('indopak');", null);
                android.widget.Toast.makeText(this, "বাংলাদেশি (ইন্দো-পাক) লিপি নির্বাচিত হয়েছে", android.widget.Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("বন্ধ", null).show();
    }

    private void showQuranFontPicker() {
        android.content.SharedPreferences p = getSharedPreferences("app_preferences", MODE_PRIVATE);
        final String[] opts = {"Noorehuda", "KFGQPC"};
        String current = p.getString("quran_arabic_font", "Noorehuda");
        int checked = "KFGQPC".equals(current) ? 1 : 0;
        new android.app.AlertDialog.Builder(this)
            .setTitle("কুরআনের লিপি: বাংলাদেশি (ইন্দো-পাক)\nফন্ট নির্বাচন করুন")
            .setSingleChoiceItems(opts, checked, (d, which) -> {
                String selected = opts[which];
                p.edit().putString("quran_arabic_font", selected)
                    .putString("quran_script", "indopak").apply();
                d.dismiss();
                android.widget.Toast.makeText(this, selected + " ফন্ট নির্বাচিত হয়েছে", android.widget.Toast.LENGTH_SHORT).show();
                if (webView != null && showingWeb) {
                    webView.evaluateJavascript("(function(){try{localStorage.setItem('nqQuranScript','indopak');localStorage.setItem('nqArabicFont','" + selected.toLowerCase() + "')}catch(e){}if(window.nqSetScript)window.nqSetScript('indopak');if(window.nqSetArabicFont)window.nqSetArabicFont('" + selected.toLowerCase() + "');})();", null);
                }
            })
            .setNegativeButton("বন্ধ", null)
            .show();
    }

    private void showFontPicker(boolean arabic) {
        final String[] opts=arabic?new String[]{"Noorehuda (Default)","KFGQPC","Me Quran"}:new String[]{"Solaiman Lipi","Siyam Rupali","Noto Sans Bengali"};
        final String key=arabic?"arabic_font":"bangla_font";
        android.content.SharedPreferences p=getSharedPreferences("app_preferences",MODE_PRIVATE);
        String cur=p.getString(key,opts[0]); int checked=0; for(int x=0;x<opts.length;x++)if(opts[x].equals(cur))checked=x;
        new android.app.AlertDialog.Builder(this).setTitle(arabic?"আরবি ফন্ট নির্বাচন":"বাংলা ফন্ট নির্বাচন")
            .setSingleChoiceItems(opts,checked,(d,w)->{
                p.edit().putString(key,opts[w]).apply();
                if(!arabic) {
                    try {
                        if ("Solaiman Lipi".equals(opts[w])) banglaTypeface=Typeface.createFromAsset(getAssets(),"SolaimanLipi.ttf");
                        else if ("Siyam Rupali".equals(opts[w])) banglaTypeface=Typeface.create("sans-serif",Typeface.NORMAL);
                        else banglaTypeface=Typeface.create("sans-serif",Typeface.NORMAL);
                    } catch(Exception e){ banglaTypeface=Typeface.create("sans-serif",Typeface.NORMAL); }
                }
                d.dismiss();
                android.widget.Toast.makeText(this,opts[w]+" ফন্ট প্রয়োগ করা হচ্ছে",android.widget.Toast.LENGTH_SHORT).show();
                if (webView != null) { webView.post(() -> applySelectedFonts(webView)); }
                // Don't reload or destroy the page after font injection; retain the selected face.
            }).setNegativeButton("বন্ধ",null).show();
    }
    private Uri getInstalledApkUri() throws Exception {
        android.content.pm.ApplicationInfo info =
            getPackageManager().getApplicationInfo(getPackageName(), 0);
        File apkFile = new File(info.sourceDir);
        if (!apkFile.isFile() || apkFile.length() == 0)
            throw new Exception("ইনস্টল করা APK ফাইল পাওয়া যায়নি");
        return new Uri.Builder()
            .scheme("content")
            .authority(getPackageName() + ".files")
            .appendPath("installed_apk")
            .appendPath("nazirpuri.apk")
            .build();
    }

    private void shareInstalledApk() {
        try {
            Uri apkUri = getInstalledApkUri();
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/vnd.android.package-archive");
            share.putExtra(Intent.EXTRA_STREAM, apkUri);
            share.putExtra(Intent.EXTRA_SUBJECT, "নাজিরপুরী ইসলামিক লাইব্রেরী অ্যাপ");
            share.putExtra(Intent.EXTRA_TEXT, "নাজিরপুরী ইসলামিক লাইব্রেরী অ্যাপের APK ফাইল");
            share.setClipData(android.content.ClipData.newUri(getContentResolver(),
                "নাজিরপুরী ইসলামিক লাইব্রেরী APK", apkUri));
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "APK ফাইল শেয়ার করুন"));
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "APK ফাইল শেয়ার করা যায়নি: " +
                (e.getMessage() == null ? "অজানা সমস্যা" : e.getMessage()),
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void copyInstalledApk() {
        try {
            Uri apkUri = getInstalledApkUri();
            android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            android.content.ClipData clip = android.content.ClipData.newUri(
                getContentResolver(), "নাজিরপুরী ইসলামিক লাইব্রেরী APK", apkUri);
            clipboard.setPrimaryClip(clip);
            android.widget.Toast.makeText(this,
                "APK ফাইলের URI কপি হয়েছে। যেসব অ্যাপ ফাইল পেস্ট সমর্থন করে সেখানে পেস্ট করুন; না হলে ‘APK ফাইল শেয়ার করুন’ ব্যবহার করুন।",
                android.widget.Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "APK কপি করা যায়নি: " +
                (e.getMessage() == null ? "অজানা সমস্যা" : e.getMessage()),
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void showHomeMenu() {
        new android.app.AlertDialog.Builder(this).setTitle("অ্যাপ মেনু")
            .setItems(new String[]{"অ্যাপটি শেয়ার করুন","আমাদের সম্পর্কে জানুন","যোগাযোগ","সেটিংস"},(d,w)->{
                if(w==0){
                    new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("অ্যাপটি শেয়ার করুন")
                        .setItems(new String[]{"আসল APK ফাইল শেয়ার করুন","APK ফাইল কপি করুন"},(dialog,choice)->{
                            if(choice==0) shareInstalledApk();
                            else copyInstalledApk();
                        }).setNegativeButton("বন্ধ",null).show();
                }
                else if(w==1) showAboutDialog();
                else if(w==2) showContactDialog();
                else if(w==3) showSettings();
            }).setNegativeButton("বন্ধ",null).show();
    }
    private void showAboutDialog() {
        new android.app.AlertDialog.Builder(this).setTitle("নাজিরপুরী ইসলামিক লাইব্রেরী")
            .setMessage("কুরআন • সুন্নাহ • ইলম • আমল\\n\\nমুফতী রুহুল আমীন নাজিরপুরীর তত্ত্বাবধানে পরিচালিত একটি দ্বীনি জ্ঞানভান্ডার।")
            .setPositiveButton("ঠিক আছে",null).show();
    }
    private void showContactDialog() {
        new android.app.AlertDialog.Builder(this).setTitle("যোগাযোগ").setMessage("WhatsApp: 01614-776592")
            .setPositiveButton("WhatsApp খুলুন",(d,w)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(WHATSAPP_URL)));}catch(Exception ignored){}})
            .setNegativeButton("বন্ধ",null).show();
    }

    // Keep inactive section WebViews alive: their JavaScript state and
    // WebView back/forward history belong to the saved screen entry.
    private void releaseWebView() {
        webView = null;
    }

    private void destroyWebViewInstance(WebView view) {
        if (view == null) return;
        try {
            if (view.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup)view.getParent()).removeView(view);
            view.stopLoading();
            view.setWebChromeClient(null);
            view.setWebViewClient(null);
            view.removeAllViews();
            view.destroy();
        } catch (Exception ignored) { }
    }

    private void destroyAllScreenWebViews() {
        java.util.Set<WebView> views = java.util.Collections.newSetFromMap(
            new java.util.IdentityHashMap<WebView, Boolean>());
        if (webView != null) views.add(webView);
        if (displayedWebView != null) views.add(displayedWebView);
        for (ScreenEntry entry : screenBackStack)
            if (entry.webView != null) views.add(entry.webView);
        screenBackStack.clear();
        webView = null;
        displayedWebView = null;
        for (WebView view : views) destroyWebViewInstance(view);
    }

    private void addReadingSettingsButton(LinearLayout bar) {
        // Keep the reading control on the far right, noticeably lower within
        // the toolbar so it sits farther below the Android status/battery row.
        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView settings = text("⚙", 27, Color.WHITE, true);
        settings.setGravity(Gravity.CENTER);
        settings.setContentDescription("আরবি ও বাংলা পড়ার সেটিংস");
        GradientDrawable gearBg = new GradientDrawable();
        gearBg.setColor(Color.rgb(20, 125, 88));
        gearBg.setCornerRadius(dp(14));
        gearBg.setStroke(dp(2), Color.rgb(244, 211, 130));
        settings.setBackground(gearBg);
        settings.setElevation(dp(6));
        settings.setOnClickListener(v -> showReadingSettings());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(50));
        lp.leftMargin = dp(8);
        lp.rightMargin = dp(2);
        lp.topMargin = dp(26);
        lp.bottomMargin = dp(3);
        bar.addView(settings, lp);
    }

    private android.graphics.drawable.Drawable makeRoundedBackground(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radius);
        return bg;
    }

    private void showReadingSettings() {
        android.content.SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(18), dp(22), dp(12));
        panel.setBackgroundColor(Color.WHITE);

        TextView title = text("পড়ার সেটিংস", 20, Color.rgb(12,73,52), true);
        title.setGravity(Gravity.CENTER);
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView arabicFont = text("আরবি ফন্ট: " + prefs.getString("arabic_font", "Noorehuda (Default)") + "  ›", 16, Color.rgb(25,75,57), true);
        arabicFont.setPadding(dp(12), dp(13), dp(12), dp(13));
        arabicFont.setOnClickListener(v -> showFontPicker(true));
        panel.addView(arabicFont, new LinearLayout.LayoutParams(-1, -2));

        TextView banglaFont = text("বাংলা ফন্ট: " + prefs.getString("bangla_font", "Solaiman Lipi") + "  ›", 16, Color.rgb(25,75,57), true);
        banglaFont.setPadding(dp(12), dp(13), dp(12), dp(13));
        banglaFont.setOnClickListener(v -> showFontPicker(false));
        panel.addView(banglaFont, new LinearLayout.LayoutParams(-1, -2));

        addReadingSizeSlider(panel, "আরবি লেখার আকার", "arabic_text_size", 22, 14, 40);
        addReadingSizeSlider(panel, "বাংলা লেখার আকার", "bangla_text_size", 15, 12, 34);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
            .setView(panel)
            .setPositiveButton("সম্পন্ন", (d, w) -> {
                if (webView != null) applySelectedFonts(webView);
            })
            .create();
        dialog.show();
    }

    private void addReadingSizeSlider(LinearLayout panel, String label, String key, int defaultSize, int min, int max) {
        android.content.SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setPadding(0, dp(8), 0, dp(8));
        TextView heading = text(label, 15, Color.rgb(45,55,50), true);
        group.addView(heading);
        TextView value = text(prefs.getInt(key, defaultSize) + " px", 14, Color.rgb(0,91,77), true);
        value.setGravity(Gravity.CENTER);
        group.addView(value, new LinearLayout.LayoutParams(-1, -2));
        SeekBar seek = new SeekBar(this);
        seek.setMax(max - min);
        seek.setProgress(Math.max(0, Math.min(max - min, prefs.getInt(key, defaultSize) - min)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int size = min + progress;
                value.setText(size + " px");
                if (fromUser) {
                    prefs.edit().putInt(key, size).apply();
                    if (webView != null) applySelectedFonts(webView);
                }
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        group.addView(seek, new LinearLayout.LayoutParams(-1, dp(38)));
        panel.addView(group, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showWeb(String url) {
        // Give each top-level section its own WebView history. Reusing one
        // WebView across unrelated sections makes canGoBack() consume stale
        // pages from an earlier visit instead of returning to the previous
        // native screen in the app's navigation stack.
        if (displayedScreenIsWeb && webView != null && webView.getUrl() != null) {
            displayedWebUrl = webView.getUrl();
        }
        releaseWebView();
        showingWeb=true; root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout bar=new LinearLayout(this); bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12),dp(5),dp(12),dp(5)); bar.setBackgroundColor(Color.rgb(12,73,52));
        TextView back=text("‹  বিভাগসমূহ",16,Color.WHITE,true);
        back.setPadding(dp(4),dp(8),dp(14),dp(8)); back.setOnClickListener(v -> handleAppBack());
        bar.addView(back); root.addView(bar);
        progressBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.rgb(190,150,55)));
        root.addView(progressBar,new LinearLayout.LayoutParams(-1,dp(3)));
        webView=new WebView(this);
        // Let Android WebView dispatch the original tap exactly once.
        // A synthetic element.click() from ACTION_UP duplicates the WebView click
        // and can race the asynchronous book -> chapter navigation.
        webView.addJavascriptInterface(new AudioBridge(), "AndroidAudio");
        webView.addJavascriptInterface(new DuaTtsBridge(), "AndroidDuaTts");
        webView.addJavascriptInterface(new KitabBridge(), "AndroidKitab");
        webView.addJavascriptInterface(new PrayerAlarmBridge(), "AndroidPrayerAlarm");
        webView.addJavascriptInterface(new HadithBridge(), "AndroidHadith");
        webView.addJavascriptInterface(new QuranBridge(), "AndroidQuran");
        // Only keep the Blogger landing page hidden when opening the in-app Quran.
        // Hadith must remain visible: waiting for document.fonts.ready can leave
        // the entire WebView permanently white if a font request never resolves.
        if (openQuranWhenLoaded) webView.setVisibility(View.INVISIBLE);
        WebSettings s=webView.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setLoadsImagesAutomatically(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100); boolean prayerClockPage=url!=null && url.endsWith("/prayer_times.html"); s.setUseWideViewPort(!prayerClockPage); s.setSupportZoom(false); s.setBuiltInZoomControls(false); s.setDisplayZoomControls(false);
        webView.setInitialScale(prayerClockPage?0:100);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        if (webView.getWebViewClient() == null) {
        webView.setWebViewClient(new WebViewClient(){
            // Let WebView perform in-app navigation itself. Calling loadUrl()
            // from shouldOverrideUrlLoading() and returning true can replace or
            // restart navigations instead of reliably adding them to WebView's
            // back/forward list. Returning false preserves each page in history.
            private boolean openInside(WebView view, String url) {
                if (url == null) return true;
                if (url.startsWith("file:///android_asset/") ||
                    url.startsWith("https://") || url.startsWith("http://")) {
                    return false;
                }
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return openInside(view, url);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return openInside(view, request.getUrl().toString());
            }
            @Override public void onPageFinished(WebView view, String pageUrl){
                super.onPageFinished(view, pageUrl);
                if ((view == webView || view == displayedWebView) && pageUrl != null) displayedWebUrl = pageUrl;
                // Install a page-load-independent capture handler for Hadith book cards.
                // This runs after the document has loaded and does not depend on the
                // page's own inline onclick/renderBooks initialization.
                if (pageUrl != null && pageUrl.startsWith("file:///android_asset/hadith.html")) {
                    view.evaluateJavascript(
                        "(function(){if(window.__nazHadithCardTapInstalled)return;window.__nazHadithCardTapInstalled=true;" +
                        "function showDiag(msg){var d=document.getElementById('nazHadithTapDiag');if(!d){d=document.createElement('div');d.id='nazHadithTapDiag';" +
                        "d.style.cssText='position:fixed;left:10px;right:10px;bottom:10px;z-index:2147483647;padding:10px 12px;border-radius:10px;background:#fff3cd;color:#573d00;font:14px sans-serif;box-shadow:0 2px 12px #0003';document.body.appendChild(d);}d.textContent=msg;}" +
                        "document.addEventListener('click',function(ev){var t=ev.target,c=t&&t.closest?t.closest('.book[data-id]'):null;if(!c)return;" +
                        "ev.preventDefault();ev.stopPropagation();if(ev.stopImmediatePropagation)ev.stopImmediatePropagation();" +
                        "var id=c.getAttribute('data-id');if(!id){showDiag('কিতাবের পরিচয় পাওয়া যায়নি');return;}" +
                        "try{if(typeof window.activateBookCard==='function'){window.activateBookCard(c);return;}" +
                        "if(typeof window.openBook==='function'){var p=window.openBook(id);if(p&&p.catch)p.catch(function(err){showDiag('কিতাব খুলতে সমস্যা: '+(err&&err.message||err));});return;}" +
                        "showDiag('হাদীস পৃষ্ঠার স্ক্রিপ্ট চালু হয়নি। অ্যাপের ত্রুটি পরীক্ষা প্রয়োজন।');" +
                        "}catch(err){showDiag('কিতাব খুলতে সমস্যা: '+(err&&err.message||err));}" +
                        "},true);})();",
                        null);
                }
                // Some book pages use target=_blank or window.open; force those links
                // to navigate the current WebView instead of creating an unhandled window.
                view.evaluateJavascript("(function(){if(window.__nazirInAppLinks)return;window.__nazirInAppLinks=true;document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a[href]'):null;if(a&&/^https?:/i.test(a.href)&&!a.hasAttribute('onclick')){e.preventDefault();e.stopPropagation();window.location.href=a.href;}},true);var oldOpen=window.open;window.open=function(u){if(u&&/^https?:/i.test(String(u))){window.location.href=String(u);return window;}return oldOpen?oldOpen.apply(window,arguments):null;};})();", null);
                applySelectedFonts(view);
                if (openQuranWhenLoaded) {
                    openQuranWhenLoaded = false;
                    // Keep the Blogger homepage hidden; reveal only after the Quran reader opens.
                    tryOpenOwnQuran(view, 0);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView v,int p){
                if (progressBar != null) {
                    progressBar.setProgress(p);
                    progressBar.setVisibility(p>=100?View.GONE:View.VISIBLE);
                }
            }
        });
        }
        // A View can have only one parent. Detach it from the previous screen
        // without destroying its navigation history, then attach to this screen.
        if (webView.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) webView.getParent()).removeView(webView);
        }
        root.addView(webView,new LinearLayout.LayoutParams(-1,0,1)); setAppContentView(root, true);
        if (url != null && !url.equals(webView.getUrl())) webView.loadUrl(url);
    }

    private void tryOpenOwnQuran(WebView view, int attempt) {
        if (view != webView || !showingWeb) return;
        view.evaluateJavascript("(function(){if(typeof window.openNazQuran==='function'){window.openNazQuran();return 'opened';}return 'waiting';})();", result -> {
            if (view != webView || !showingWeb) return;
            if ("\"opened\"".equals(result)) {
                // App-side repair: make the 30-para index open the selected juz inside this WebView.
                view.evaluateJavascript(buildAppJuzFixScript(), null);
                view.postDelayed(() -> {
                    if (view == webView && showingWeb) view.setVisibility(View.VISIBLE);
                }, 80);
            } else if (attempt < 40) {
                mainHandler.postDelayed(() -> tryOpenOwnQuran(view, attempt + 1), 500);
            } else {
                // Do not expose the homepage as a fallback; the requested destination is Quran.
            }
        });
    }

    private String buildAppJuzFixScript() {
        return "(function(){"
            + "if(window.__nqAppJuzFixInstalled)return;window.__nqAppJuzFixInstalled=true;"
            + "var root=document.getElementById('naz-own-quran'),home=document.getElementById('nq-home'),reader=document.getElementById('nq-reader'),content=document.getElementById('nq-reader-content'),status=document.getElementById('nq-reader-status');"
            + "function esc(v){return String(v==null?'':v).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
            + "function digits(n){return String(n).replace(/\\d/g,function(d){return '০১২৩৪৫৬৭৮৯'[Number(d)];});}"
            + "function getEdition(j,e){var bases=['https://api.alquran.cloud/v1','https://alquran.api.islamic.network/v1','https://alquran.api.alislam.ru/v1'];"
            + "function go(i){if(i>=bases.length)return Promise.reject(new Error('Quran API unavailable'));"
            + "return fetch(bases[i]+'/juz/'+j+'/'+e,{mode:'cors',credentials:'omit',cache:'no-store'}).then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.json();})"
            + ".then(function(x){if(!x||x.code!==200||!x.data||!x.data.ayahs)throw new Error('Invalid Quran data');return x.data;}).catch(function(){return go(i+1);});}return go(0);}"
            + "window.__nqTranslationOnly=false;window.__nqOriginalParaHtml='';"
            + "document.addEventListener('click',function(ev){var el=ev.target&&ev.target.closest?ev.target.closest('button,a,[role=tab],.nq-tab,.nq-tools button'):null;if(!el)return;"
            + "var label=(el.innerText||el.textContent||'').replace(/\\s+/g,'').trim();if(label==='সূরাসমূহ'||label==='সূরা'||label==='পারা'||label==='পারাসমূহ'){"
            + "var parent=el.parentElement;if(parent){parent.querySelectorAll('button,a,[role=tab],.nq-tab').forEach(function(x){x.classList.remove('nq-app-tab-active');x.setAttribute('aria-selected','false');x.style.backgroundColor='';x.style.color='';x.style.borderColor='';x.style.boxShadow='';});}"
            + "el.classList.add('nq-app-tab-active');el.setAttribute('aria-selected','true');el.style.backgroundColor='#0c4934';el.style.color='#ffffff';el.style.borderColor='#0c4934';el.style.boxShadow='0 2px 7px rgba(12,73,52,.25)';}},true);"
            + "document.addEventListener('click',function(ev){var el=ev.target&&ev.target.closest?ev.target.closest('[data-nq-juz]'):null;if(el){ev.preventDefault();window.nqOpenJuz(el.getAttribute('data-nq-juz'));}},true);"
            + "})();";
    }

    // Lightweight native UI localization. Quran and Hadith source text is preserved.
    // Translate only the home-screen category tiles. Book and section content stays untouched.
    private String localizedHomeCategory(String source) {
        String lang = getSharedPreferences("app_preferences", MODE_PRIVATE).getString("app_language", "bn");
        if ("bn".equals(lang) || source == null) return source;
        String[][] rows = {
            {"কুরআন","Quran","القرآن","قرآن"},
            {"কুরআন ও তাফসীর","Quran & Tafsir","القرآن والتفسير","قرآن و تفسیر"},
            {"হাদীস","Hadith","الحديث","حدیث"},
            {"নামাজের সময়সূচী","Prayer Times","مواقيت الصلاة","نماز کے اوقات"},
            {"তিলাওয়াত","Recitation","التلاوة","تلاوت"},
            {"অডিও তেলাওয়াত","Audio Recitation","التلاوة الصوتية","آڈیو تلاوت"},
            {"অনুবাদসহ তেলাওয়াত","Recitation with Translation","التلاوة مع الترجمة","ترجمے کے ساتھ تلاوت"},
            {"রুকইয়া","Ruqyah","الرقية","رقیہ"},
            {"কিতাব","Books","الكتب","کتب"},
            {"কুরআন শিক্ষা","Quran Learning","تعليم القرآن","قرآن کی تعلیم"},
            {"দু'আ","Dua","الدعاء","دعائیں"},
            {"কিবলা","Qibla","القبلة","قبلہ"},
            {"তাসবীহ্","Tasbih","التسبيح","تسبیح"},
            {"মসজিদ খুঁজুন","Find a Mosque","ابحث عن مسجد","مسجد تلاش کریں"},
            {"ইসলামিক নাম","Islamic Names","أسماء إسلامية","اسلامی نام"},
            {"ক্যালেন্ডার","Calendar","التقويم","کیلنڈر"},
            {"গুরুত্বপূর্ণ দিন","Important Days","الأيام المهمة","اہم دن"},
            {"অন্যান্য","More","المزيد","مزید"},
            {"আমাদের সেবা","Our Services","خدماتنا","ہماری خدمات"},
            {"আমাদের ওয়েবসাইট","Our Website","موقعنا الإلكتروني","ہماری ویب سائٹ"},
            {"ফাতাওয়ার কিতাব","Fatawa Books","كتب الفتاوى","فتاویٰ کی کتابیں"}
        };
        int column = "en".equals(lang) ? 1 : ("ar".equals(lang) ? 2 : 3);
        for (String[] row : rows) if (row[0].equals(source)) return row[column];
        return source;
    }

    private String localizedText(String source) {
        String lang = getSharedPreferences("app_preferences", MODE_PRIVATE).getString("app_language", "bn");
        if ("bn".equals(lang) || source == null) return source;
        String[][] rows = {
            {"সেটিংস","Settings","الإعدادات","ترتیبات"},
            {"ভাষা","Language","اللغة","زبان"},
            {"আরবি ফন্ট","Arabic Font","الخط العربي","عربی فونٹ"},
            {"বাংলা ফন্ট","Bangla Font","خط البنغالية","بنگالی فونٹ"},
            {"কুরআনের লিপি","Quran Script","رسم المصحف","قرآن کا رسم الخط"},
            {"কুরআনের ফন্ট","Quran Font","خط القرآن","قرآن فونٹ"},
            {"আরবি লেখার সাইজ","Arabic Text Size","حجم النص العربي","عربی متن کا سائز"},
            {"বাংলা লেখার সাইজ","Bangla Text Size","حجم النص البنغالي","بنگالی متن کا سائز"},
            {"ওয়েবসাইট খুলুন  ›","Open Website  ›","افتح الموقع  ›","ویب سائٹ کھولیں  ›"},
            {"আমাদের সম্পর্কে জানুন  ›","About Us  ›","معلومات عنا  ›","ہمارے بارے میں  ›"},
            {"পরিচালনায়","Managed by","بإشراف","زیرِ نگرانی"},
            {"হোয়াটসঅ্যাপ: 01614-776592  •  যোগাযোগ করুন","WhatsApp: 01614-776592  •  Contact Us","واتساب: 01614-776592  •  اتصل بنا","واٹس ایپ: 01614-776592  •  رابطہ کریں"},
            {"আমাদের ফেসবুক পেজ","Our Facebook Page","صفحتنا على فيسبوك","ہمارا فیس بک صفحہ"},
            {"আসসালামু আলাইকুম","Peace be upon you","السلام عليكم","السلام علیکم"},
            {"দ্বীনি শিক্ষা, আমল ও প্রয়োজনীয় সেবা—এক জায়গায়","Islamic learning, practice and essential services — all in one place","التعلم الإسلامي والعمل والخدمات الضرورية — في مكان واحد","دینی تعلیم، عمل اور ضروری خدمات — ایک جگہ"},
            {"অ্যাপ মেনু","App Menu","قائمة التطبيق","ایپ مینو"},
            {"এ্যাপে প্রবেশ করুন","Enter App","الدخول إلى التطبيق","ایپ میں داخل ہوں"},
            {"ভাষা নির্বাচন করুন","Choose Language","اختر اللغة","زبان منتخب کریں"},
            {"নির্বাচিত হয়েছে","Selected","تم الاختيار","منتخب ہو گیا"}
        };
        int column = "en".equals(lang) ? 1 : ("ar".equals(lang) ? 2 : 3);
        for (String[] row : rows) if (row[0].equals(source)) return row[column];
        return source;
    }

    private TextView text(String value,int size,int color,boolean bold){
        value = localizedText(value);
        TextView v=new TextView(this);
        boolean hasArabic = value.codePoints().anyMatch(c ->
                (c >= 0x0600 && c <= 0x06FF) || (c >= 0x0750 && c <= 0x077F) ||
                (c >= 0x08A0 && c <= 0x08FF) || (c >= 0xFB50 && c <= 0xFDFF) ||
                (c >= 0xFE70 && c <= 0xFEFF));
        boolean hasBangla = value.codePoints().anyMatch(c -> c >= 0x0980 && c <= 0x09FF);
        android.content.SharedPreferences prefs=getSharedPreferences("app_preferences",MODE_PRIVATE);
        int chosenSize=size;
        if (hasArabic && !hasBangla) chosenSize=prefs.getInt("arabic_text_size",22);
        else if (hasBangla) chosenSize=prefs.getInt("bangla_text_size",15);
        v.setTextSize(chosenSize); v.setTextColor(color);
        Typeface arabicFace=arabicTypeface;
        if (arabicFace != null) arabicFace=Typeface.create(arabicFace,bold?Typeface.BOLD:Typeface.NORMAL);
        if (hasBangla) {
            String f=prefs.getString("bangla_font","Solaiman Lipi");
            Typeface face=banglaTypeface;
            if("Noto Sans Bengali".equals(f))face=Typeface.create("sans-serif",Typeface.NORMAL);
            if(face!=null)v.setTypeface(Typeface.create(face,bold?Typeface.BOLD:Typeface.NORMAL));
        } else if (hasArabic && arabicFace != null) {
            v.setTypeface(arabicFace);
        } else if(bold) {
            v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        }
        if (hasArabic && hasBangla && arabicFace != null) {
            android.text.SpannableString styled=new android.text.SpannableString(value);
            java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF]+").matcher(value);
            while(matcher.find()) {
                final Typeface spanFace=arabicFace;
                styled.setSpan(new android.text.style.MetricAffectingSpan() {
                    @Override public void updateMeasureState(android.text.TextPaint paint) { paint.setTypeface(spanFace); }
                    @Override public void updateDrawState(android.text.TextPaint paint) { paint.setTypeface(spanFace); }
                },matcher.start(),matcher.end(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            v.setText(styled);
        } else {
            v.setText(value);
        }
        v.setGravity(Gravity.CENTER); return v;
    }
    // Consistent premium icon badges: soft gradient, gold halo and distinct category pictograms.
    private class SectionIconView extends View {
        private final int category;
        private final int[] colors;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        SectionIconView(int category, int[] palette) {
            super(MainActivity.this);
            this.category = category;
            this.colors = palette.clone();
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            setContentDescription(titles[category] + " আইকন");
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float w=getWidth(), h=getHeight(), cx=w/2f, cy=h/2f;
            float r=Math.min(w,h)*.47f;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setShader(new android.graphics.LinearGradient(0,0,w,h,
                Color.rgb(Math.min(255,colors[0]+18),Math.min(255,colors[1]+18),Math.min(255,colors[2]+18)),
                Color.rgb(colors[0],colors[1],colors[2]),android.graphics.Shader.TileMode.CLAMP));
            rect.set(cx-r,cy-r,cx+r,cy+r);
            paint.setShadowLayer(dp(3),0,dp(2),0x260D3528);
            canvas.drawRoundRect(rect,dp(17),dp(17),paint);
            paint.clearShadowLayer(); paint.setShader(null);
            paint.setStyle(android.graphics.Paint.Style.STROKE); paint.setStrokeWidth(dp(1)*1.4f);
            paint.setColor(Color.argb(125,255,255,255));
            rect.inset(dp(3),dp(3)); canvas.drawRoundRect(rect,dp(14),dp(14),paint);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(Color.rgb(colors[3],colors[4],colors[5]));
            paint.setTextAlign(android.graphics.Paint.Align.CENTER);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.NORMAL));
            paint.setTextSize(dp(27));
            android.graphics.Paint.FontMetrics fm=paint.getFontMetrics();
            canvas.drawText(icons[category],cx,cy-(fm.ascent+fm.descent)/2f,paint);
            paint.setColor(Color.rgb(225,181,91));
            canvas.drawCircle(cx+r*.72f,cy-r*.68f,dp(2)*1.1f,paint);
        }
    }

    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+0.5f);}
    private void setAppContentView(View nextRoot, boolean nextIsWeb) {
        if (!restoringScreen && displayedRoot != null && displayedRoot != nextRoot) {
            boolean nextIsHome = "NAZIRPURI_HOME_SCREEN".equals(nextRoot.getTag());
            if (nextIsHome) {
                destroyAllScreenWebViews();
            } else {
                String previousUrl = displayedScreenIsWeb
                    ? (displayedWebView != null && displayedWebView.getUrl() != null
                        ? displayedWebView.getUrl() : displayedWebUrl)
                    : null;
                screenBackStack.push(new ScreenEntry(displayedRoot, displayedScreenIsWeb,
                    previousUrl, displayedScreenIsWeb ? displayedWebView : null));
            }
        }
        // Keep every screen's bottom content clear of Android's navigation bar.
        // The inset is applied to the root container so WebView footers and native
        // content remain visible above the system's three-button/gesture area.
        final int originalBottomPadding = nextRoot.getPaddingBottom();
        nextRoot.setOnApplyWindowInsetsListener((view, insets) -> {
            int bottomInset = insets.getSystemWindowInsetBottom();
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(),
                view.getPaddingRight(), Math.max(originalBottomPadding, bottomInset));
            return insets;
        });
        setContentView(nextRoot);
        nextRoot.requestApplyInsets();
        displayedRoot = nextRoot;
        displayedScreenIsWeb = nextIsWeb;
        displayedWebView = nextIsWeb ? webView : null;
        if (nextIsWeb && displayedWebView != null && displayedWebView.getUrl() != null)
            displayedWebUrl = displayedWebView.getUrl();
        if (!nextIsWeb) displayedWebUrl = null;
        if (nextRoot instanceof LinearLayout) root = (LinearLayout) nextRoot;
    }

    private boolean restorePreviousScreen() {
        if (screenBackStack.isEmpty()) return false;
        ScreenEntry previous = screenBackStack.pop();
        WebView leaving = webView;
        if (leaving != null && leaving != previous.webView)
            destroyWebViewInstance(leaving);
        restoringScreen = true;
        try {
            setContentView(previous.view);
            displayedRoot = previous.view;
            displayedScreenIsWeb = previous.web;
            displayedWebView = previous.web ? previous.webView : null;
            displayedWebUrl = previous.url;
            webView = previous.web ? previous.webView : null;
            showingWeb = previous.web;
            if (previous.view instanceof LinearLayout) root = (LinearLayout) previous.view;
            return true;
        } finally {
            restoringScreen = false;
        }
    }

    // Let the WebView finish its own synchronous JavaScript back handler before
    // changing native screens. A short timeout here can race a busy Hadith/Quran
    // page and incorrectly pop the entire app section to Home.
    private void handleAppBack(){
        if (!showingWeb && displayedRoot != null &&
                ("NAZIRPURI_HOME_SCREEN".equals(displayedRoot.getTag()) ||
                 "NAZIRPURI_WELCOME_SCREEN".equals(displayedRoot.getTag()))) {
            finish();
            return;
        }
        if (!showingWeb || webView == null) {
            if (!restorePreviousScreen()) showHome();
            return;
        }
        final WebView current = webView;
        try {
            current.evaluateJavascript(
                "(function(){try{return !!(window.nazirHandleAndroidBack && window.nazirHandleAndroidBack());}catch(e){return false;}})()",
                result -> {
                    if (current != webView || !showingWeb) return;
                    if ("true".equals(result)) return;
                    if (restorePreviousScreen()) return;
                    if (current.canGoBack()) {
                        current.goBack();
                        return;
                    }
                    showHome();
                }
            );
        } catch (Exception e) {
            android.util.Log.e("NazirpuriBack", "WebView back dispatch failed", e);
            if (!restorePreviousScreen()) {
                if (current.canGoBack()) current.goBack();
                else showHome();
            }
        }
    }
    // Coalesce the same physical Back event if Android dispatches it through
    // both the key-event and predictive-back paths on a device/OS combination.
    private long lastSystemBackDispatchMs = 0L;
    private long lastAndroidBackRequestMs = 0L;
    private void dispatchSystemBack() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastSystemBackDispatchMs < 350L) return;
        lastSystemBackDispatchMs = now;
        handleAppBack();
    }

    // Route both legacy Back callbacks and key-based three-button navigation
    // into the same app navigation handler. On Android 13+, the overlay-priority
    // OnBackInvokedCallback above handles predictive/system Back; the debounce
    // prevents a device from processing the same press twice.
    @Override public void onBackPressed(){
        dispatchSystemBack();
    }
    @Override public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            dispatchSystemBack();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
    @Override protected void onDestroy(){
        if (android.os.Build.VERSION.SDK_INT >= 33 && systemBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(systemBackCallback);
            systemBackCallback = null;
        }
        stopAdhanPreview();
        if(yasinPlayer!=null){ yasinPlayer.release(); yasinPlayer=null; }
        if(rahmanPlayer!=null){ rahmanPlayer.release(); rahmanPlayer=null; }
        if(mulkPlayer!=null){ mulkPlayer.release(); mulkPlayer=null; }
        if(yusufPlayer!=null){ yusufPlayer.release(); yusufPlayer=null; }
        if(duaTextToSpeech!=null){duaTextToSpeech.stop();duaTextToSpeech.shutdown();duaTextToSpeech=null;}
        destroyAllScreenWebViews();
        super.onDestroy();
    }

    // Persistent per-URL Hadith JSON cache for full offline access.
    private final class HadithBridge {

        private void postHadithJs(String js) {
            WebView target = webView;
            if (target != null) target.post(() -> target.evaluateJavascript(js, null));
        }

        // No translation engine is bundled in the APK. Arabic-to-Bengali translation
        // is requested online only when needed; the resulting text is cached locally
        // so previously translated narrations remain available offline.
        @JavascriptInterface public void prepareArabicBanglaModel(String callbackId) {
            if (callbackId == null) return;
            postHadithJs("window.__hadithModelReady && window.__hadithModelReady(" +
                JSONObject.quote(callbackId) + ",true,\"\");");
        }

        @JavascriptInterface public void translateArabicToBangla(String arabic, String callbackId) {
            if (callbackId == null) return;
            if (arabic == null || arabic.trim().isEmpty()) {
                postHadithJs("window.__hadithTranslationResult && window.__hadithTranslationResult(" +
                    JSONObject.quote(callbackId) + ",\"\",\"আরবি পাঠ পাওয়া যায়নি\");");
                return;
            }
            new Thread(() -> {
                HttpURLConnection connection = null;
                String translated = "";
                String errorMessage = "";
                try {
                    String query = java.net.URLEncoder.encode(arabic, "UTF-8");
                    URL url = new URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=ar&tl=bn&dt=t&q=" + query);
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(20000);
                    connection.setReadTimeout(30000);
                    connection.setUseCaches(true);
                    connection.setRequestProperty("User-Agent", "Mozilla/5.0 NazirpuriRuqyah");
                    int status = connection.getResponseCode();
                    if (status != 200) throw new java.io.IOException("অনুবাদ সার্ভার উত্তর দেয়নি (HTTP " + status + ")");
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    try (InputStream input = connection.getInputStream()) {
                        byte[] buffer = new byte[4096];
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    }
                    org.json.JSONArray root = new org.json.JSONArray(output.toString("UTF-8"));
                    org.json.JSONArray segments = root.optJSONArray(0);
                    if (segments != null) {
                        StringBuilder result = new StringBuilder();
                        for (int i = 0; i < segments.length(); i++) {
                            org.json.JSONArray segment = segments.optJSONArray(i);
                            if (segment != null && !segment.isNull(0)) result.append(segment.optString(0));
                        }
                        translated = result.toString().trim();
                    }
                    if (translated.isEmpty()) throw new java.io.IOException("বাংলা অনুবাদ পাওয়া যায়নি");
                } catch (Exception error) {
                    errorMessage = error.getMessage() == null ? "অনুবাদ করা যায়নি" : error.getMessage();
                } finally {
                    if (connection != null) connection.disconnect();
                }
                postHadithJs("window.__hadithTranslationResult && window.__hadithTranslationResult(" +
                    JSONObject.quote(callbackId) + "," + JSONObject.quote(translated) + "," +
                    JSONObject.quote(errorMessage) + ");");
            }, "muwatta-online-translation").start();
        }

        private File translationFile(String cacheKey) { return new File(cacheDir(), "bn_" + key(cacheKey) + ".txt"); }
        @JavascriptInterface public String getCachedTranslation(String cacheKey) {
            if (cacheKey == null || !cacheKey.startsWith("muwatta:")) return "";
            File file = translationFile(cacheKey);
            if (!file.isFile() || file.length() == 0) return "";
            try {
                java.io.FileInputStream in = new java.io.FileInputStream(file);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096]; int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                in.close();
                return out.toString("UTF-8");
            } catch (Exception ignored) { return ""; }
        }
        @JavascriptInterface public void saveCachedTranslation(String cacheKey, String translated) {
            if (cacheKey == null || !cacheKey.startsWith("muwatta:") || translated == null || translated.trim().isEmpty()) return;
            File target = translationFile(cacheKey);
            File temp = new File(target.getParentFile(), target.getName() + ".part");
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(temp);
                out.write(translated.getBytes("UTF-8")); out.flush(); out.getFD().sync(); out.close();
                if (target.exists()) target.delete();
                temp.renameTo(target);
            } catch (Exception ignored) { temp.delete(); }
        }
        @JavascriptInterface public void openExternalBook(String address) {
            if (address == null) return;
            Uri uri = Uri.parse(address);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null ||
                    !(host.equalsIgnoreCase("hadithbd.com") || host.toLowerCase(Locale.US).endsWith(".hadithbd.com") || host.equalsIgnoreCase("projecthadith.org") || host.toLowerCase(Locale.US).endsWith(".projecthadith.org"))) return;
            mainHandler.post(() -> {
                WebView currentView = webView;
                if (currentView != null && showingWeb) currentView.loadUrl(uri.toString());
            });
        }
        @JavascriptInterface public void shareHadithText(String text) {
            if (text == null || text.trim().isEmpty()) return;
            mainHandler.post(() -> {
                try {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "হাদীস শেয়ার করুন"));
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void captureHadithScreenshot(int top, int height) {
            mainHandler.post(() -> {
                WebView view = webView;
                if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return;
                android.graphics.Bitmap full = null, crop = null;
                try {
                    int width = view.getWidth(), viewHeight = view.getHeight();
                    full = android.graphics.Bitmap.createBitmap(width, viewHeight, android.graphics.Bitmap.Config.ARGB_8888);
                    view.draw(new android.graphics.Canvas(full));
                    int y = Math.max(0, Math.min(top, viewHeight - 1));
                    int h = Math.max(1, Math.min(height, viewHeight - y));
                    crop = android.graphics.Bitmap.createBitmap(full, 0, y, width, h);
                    String saved = android.provider.MediaStore.Images.Media.insertImage(
                        getContentResolver(), crop, "Nazirpuri-Hadith", "হাদীসের স্ক্রিনশট");
                    if (saved == null) throw new Exception("ছবি সংরক্ষণ করা যায়নি");
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("image/jpeg");
                    send.putExtra(Intent.EXTRA_STREAM, Uri.parse(saved));
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(send, "হাদীসের স্ক্রিনশট শেয়ার করুন"));
                    android.widget.Toast.makeText(MainActivity.this, "স্ক্রিনশট তৈরি হয়েছে", android.widget.Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this, "স্ক্রিনশট তৈরি করা যায়নি", android.widget.Toast.LENGTH_SHORT).show();
                } finally {
                    if (crop != null && !crop.isRecycled()) crop.recycle();
                    if (full != null && !full.isRecycled()) full.recycle();
                }
            });
        }
        @JavascriptInterface public void setReaderOpen(boolean open) { hadithReaderOpen = open; }
        private File cacheDir() {
            File dir = new File(getFilesDir(), "hadith_cache");
            if (!dir.exists()) dir.mkdirs();
            return dir;
        }
        private String key(String value) {
            try {
                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                byte[] bytes = digest.digest(value.getBytes("UTF-8"));
                StringBuilder out = new StringBuilder();
                for (byte b : bytes) out.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
                return out.toString();
            } catch (Exception e) { return Integer.toHexString(value.hashCode()); }
        }
        private File jsonFile(String url) { return new File(cacheDir(), key(url) + ".json"); }
        private boolean isAllowedHadithJsonUrl(String address) {
            if (address == null) return false;
            Uri uri = Uri.parse(address);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null) return false;
            host = host.toLowerCase(Locale.US);
            return host.equals("cdn.jsdelivr.net") ||
                    host.equals("raw.githubusercontent.com") ||
                    host.equals("uthumany.github.io") ||
                    host.equals("alquranbd.com");
        }
        private String readHadithCache(String address) {
            File file = jsonFile(address);
            if (!file.isFile() || file.length() == 0) return "";
            try (InputStream in = new java.io.FileInputStream(file);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                return out.toString("UTF-8");
            } catch (Exception ignored) { return ""; }
        }
        // Android's native HTTP client is the fallback for local-file WebView
        // pages, where cross-origin fetch can fail even when the device is online.
        @JavascriptInterface public String fetchJson(String address) {
            if (!isAllowedHadithJsonUrl(address)) return "";
            String cached = readHadithCache(address);
            if (!cached.isEmpty()) return cached;
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(address).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroidApp");
                connection.setRequestProperty("Accept", "application/json");
                int status = connection.getResponseCode();
                if (status != HttpURLConnection.HTTP_OK) return "";
                try (InputStream in = connection.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192]; int count;
                    while ((count = in.read(buffer)) != -1) {
                        out.write(buffer, 0, count);
                        if (out.size() > 12 * 1024 * 1024) return "";
                    }
                    String json = out.toString("UTF-8");
                    if (json.startsWith("{") || json.startsWith("[")) {
                        saveCachedJson(address, json);
                        return json;
                    }
                }
            } catch (Exception error) {
                android.util.Log.w("NazirpuriHadith", "Native Hadith JSON request failed: " + address, error);
            } finally {
                if (connection != null) connection.disconnect();
            }
            return "";
        }
        // Fetch Hadith JSON off the WebView thread and return it through a JS callback.
        // This avoids long CORS/retry waits on file:// pages before native networking starts.
        @JavascriptInterface public void fetchJsonAsync(String address, String callbackId) {
            if (callbackId == null || callbackId.trim().isEmpty()) return;
            new Thread(() -> {
                String result = "";
                String failure = "হাদীসের সার্ভার থেকে তথ্য পাওয়া যায়নি";
                if (!isAllowedHadithJsonUrl(address)) {
                    failure = "হাদীস ডেটার ঠিকানা অনুমোদিত নয়";
                } else {
                    result = readHadithCache(address);
                    if (result.isEmpty()) {
                        java.util.ArrayList<String> endpoints = new java.util.ArrayList<>();
                        endpoints.add(address);
                        if (address.contains("cdn.jsdelivr.net/gh/kafelanetwork/hadith-api@main/")) {
                            endpoints.add(address.replace("cdn.jsdelivr.net/gh/kafelanetwork/hadith-api@main/",
                                "raw.githubusercontent.com/kafelanetwork/hadith-api/main/"));
                        } else if (address.contains("raw.githubusercontent.com/kafelanetwork/hadith-api/main/")) {
                            endpoints.add(address.replace("raw.githubusercontent.com/kafelanetwork/hadith-api/main/",
                                "cdn.jsdelivr.net/gh/kafelanetwork/hadith-api@main/"));
                        }
                        for (String endpoint : endpoints) {
                            HttpURLConnection connection = null;
                            try {
                                connection = (HttpURLConnection) new URL(endpoint).openConnection();
                                connection.setRequestMethod("GET");
                                connection.setConnectTimeout(12000);
                                connection.setReadTimeout(18000);
                                connection.setUseCaches(false);
                                connection.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroidApp");
                                connection.setRequestProperty("Accept", "application/json");
                                int status = connection.getResponseCode();
                                if (status != HttpURLConnection.HTTP_OK) {
                                    failure = "সার্ভার উত্তর: HTTP " + status;
                                    continue;
                                }
                                try (InputStream in = connection.getInputStream();
                                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                                    byte[] buffer = new byte[8192]; int count;
                                    while ((count = in.read(buffer)) != -1) {
                                        out.write(buffer, 0, count);
                                        if (out.size() > 12 * 1024 * 1024) throw new java.io.IOException("ডেটা নির্ধারিত সীমার চেয়ে বড়");
                                    }
                                    String candidate = out.toString("UTF-8").trim();
                                    if (candidate.startsWith("{") || candidate.startsWith("[")) {
                                        result = candidate;
                                        saveCachedJson(address, result);
                                        break;
                                    }
                                    failure = "সার্ভার সঠিক JSON ডেটা দেয়নি";
                                }
                            } catch (Exception error) {
                                failure = error.getMessage() == null ? "নেটওয়ার্ক সংযোগ ব্যর্থ" : error.getMessage();
                                android.util.Log.w("NazirpuriHadith", "Async Hadith request failed: " + endpoint, error);
                            } finally {
                                if (connection != null) connection.disconnect();
                            }
                        }
                    }
                }
                final String response = result;
                final String errorText = response.isEmpty() ? failure : "";
                postHadithJs("window.__hadithNativeFetchResult && window.__hadithNativeFetchResult(" +
                    JSONObject.quote(callbackId) + "," + JSONObject.quote(response) + "," +
                    JSONObject.quote(errorText) + ");");
            }, "HadithJsonFetch").start();
        }
        @JavascriptInterface public String getCachedJson(String url) {
            if (!isAllowedHadithJsonUrl(url)) return "";
            return readHadithCache(url);
        }
        @JavascriptInterface public void saveCachedJson(String url, String json) {
            if (!isAllowedHadithJsonUrl(url) || json == null || json.length() < 2) return;
            File target = jsonFile(url), temp = new File(target.getParentFile(), target.getName() + ".part");
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(temp);
                out.write(json.getBytes("UTF-8")); out.flush(); out.getFD().sync(); out.close();
                if (target.exists()) target.delete();
                temp.renameTo(target);
            } catch (Exception ignored) { temp.delete(); }
        }
        private File marker(String bookId) {
            String safe = bookId == null ? "" : bookId.replaceAll("[^a-zA-Z0-9_-]", "");
            return new File(cacheDir(), "complete_" + safe + ".flag");
        }
        @JavascriptInterface public boolean isBookComplete(String bookId) { return marker(bookId).isFile(); }
        @JavascriptInterface public void markBookComplete(String bookId, boolean complete) {
            File f = marker(bookId);
            try { if (complete) { java.io.FileOutputStream out = new java.io.FileOutputStream(f); out.write(1); out.close(); } else if (f.exists()) f.delete(); }
            catch (Exception ignored) { }
        }
    }

    // Download books once into private app storage; keep them available offline.
    private final class KitabBridge {
        // Shared app-wide executor and active set prevent separate WebView bridge
        // instances from creating competing pools or duplicate downloads.

        private File bookFile(String name) {
            String safe = name == null ? "" : name.replaceAll("[^a-zA-Z0-9_-]", "");
            return new File(new File(getFilesDir(), "kitab_books"), safe + ".pdf");
        }

        @JavascriptInterface
        public boolean isBookDownloaded(String name) {
            File f = bookFile(name);
            return isPdfFile(f);
        }

        @JavascriptInterface
        public void downloadBook(String name, String address) {
            if (name == null || name.trim().isEmpty() || address == null ||
                !address.startsWith("https://drive.google.com/")) {
                notifyBook(name, false, "কিতাবের ডাউনলোড লিংক সঠিক নয়");
                return;
            }
            File target = bookFile(name);
            if (isPdfFile(target)) {
                notifyBook(name, true, "কিতাবটি আগে থেকেই ডাউনলোড করা আছে। অফলাইনে খুলছে…");
                openOfflineBook(name);
                return;
            }
            if (!ACTIVE_BOOK_DOWNLOADS.add(name)) {
                notifyBook(name, false, "এই কিতাবটির ডাউনলোড ইতোমধ্যে চলছে।");
                return;
            }
            notifyBookQueued(name);
            try {
            BOOK_DOWNLOAD_EXECUTOR.execute(() -> {
                notifyBookStarted(name);
                File dir = target.getParentFile();
                File temp = new File(dir, target.getName() + ".part");
                try {
                    if (!dir.exists() && !dir.mkdirs()) throw new Exception("ফোল্ডার তৈরি করা যায়নি");
                    Uri source = Uri.parse(address);
                    String id = source.getQueryParameter("id");
                    // Google Drive share links commonly use /file/d/FILE_ID/view,
                    // not ?id=FILE_ID. Support both formats and validate the ID.
                    if (id == null || id.trim().isEmpty()) {
                        java.util.regex.Matcher matcher = java.util.regex.Pattern
                            .compile("/(?:file/)?d/([a-zA-Z0-9_-]+)")
                            .matcher(source.getPath() == null ? "" : source.getPath());
                        if (matcher.find()) id = matcher.group(1);
                    }
                    if (id == null || !id.matches("[a-zA-Z0-9_-]{10,}"))
                        throw new Exception("Google Drive লিংক থেকে ফাইলের ID শনাক্ত করা যায়নি");
                    downloadGoogleDrivePdf(id, temp, name);
                    if (temp.length() < 1000) throw new Exception("ফাইলটি সম্পূর্ণ ডাউনলোড হয়নি");
                    if (!isPdfFile(temp) || !hasPdfEof(temp)) {
                        throw new Exception("Drive থেকে সম্পূর্ণ ও বৈধ PDF ফাইল পাওয়া যায়নি");
                    }
                    if (target.exists()) target.delete();
                    if (!temp.renameTo(target)) throw new Exception("ফাইল সংরক্ষণ করা যায়নি");
                    notifyBookProgress(name, target.length(), target.length());
                    // Do not open the reader automatically: leave the book list visible
                    // so users can start or finish other book downloads independently.
                    notifyBook(name, true, "ডাউনলোড সম্পূর্ণ হয়েছে। কিতাব খুলছে…");
                    // Open the downloaded PDF immediately after the first tap.
                    openOfflineBook(name);
                } catch (Exception e) {
                    temp.delete();
                    notifyBook(name, false, "ডাউনলোড হয়নি: " + e.getMessage());
                } finally {
                    ACTIVE_BOOK_DOWNLOADS.remove(name);
                }
            });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                ACTIVE_BOOK_DOWNLOADS.remove(name);
                notifyBook(name, false, "ডাউনলোডের সারি পূর্ণ। কিছুক্ষণ পর আবার চেষ্টা করুন।");
            }
        }

        @JavascriptInterface
        public void openOfflineBook(String name) {
            File f = bookFile(name);
            if (!isPdfFile(f)) {
                if (f.exists()) f.delete(); // Remove an old incomplete/non-PDF cache so it can be downloaded again.
                notifyBook(name, false, "সংরক্ষিত ফাইলটি অসম্পূর্ণ বা নষ্ট। ইন্টারনেট চালু করে আবার ডাউনলোড করুন।");
                return;
            }
            mainHandler.post(() -> {
                try {
                    Intent intent = new Intent(MainActivity.this, PdfReaderActivity.class);
                    intent.putExtra("pdf_path", f.getAbsolutePath());
                    startActivity(intent);
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this,
                        "কিতাবটি খোলা যাচ্ছে না। আবার চেষ্টা করুন।", android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        private void notifyBookQueued(String name) {
            mainHandler.post(() -> {
                if (webView != null) {
                    String key = org.json.JSONObject.quote(name == null ? "" : name);
                    webView.evaluateJavascript("if(window.onBookQueued)window.onBookQueued(" + key + ")", null);
                }
            });
        }

        private void notifyBookStarted(String name) {
            mainHandler.post(() -> {
                if (webView != null) {
                    String key = org.json.JSONObject.quote(name == null ? "" : name);
                    webView.evaluateJavascript("if(window.onBookStarted)window.onBookStarted(" + key + ")", null);
                }
            });
        }

        private void notifyBookProgress(String name, long downloaded, long total) {
            mainHandler.post(() -> {
                if (webView != null) {
                    String key = org.json.JSONObject.quote(name == null ? "" : name);
                    webView.evaluateJavascript("if(window.onBookProgress)window.onBookProgress(" + key + "," + downloaded + "," + total + ")", null);
                }
            });
        }

        private void notifyBook(String name, boolean success, String message) {
            mainHandler.post(() -> {
                android.widget.Toast.makeText(MainActivity.this, message, android.widget.Toast.LENGTH_LONG).show();
                if (webView != null) {
                    String key = org.json.JSONObject.quote(name == null ? "" : name);
                    String msg = org.json.JSONObject.quote(message);
                    webView.evaluateJavascript("if(window.onBookDownload)window.onBookDownload(" + key + "," + success + "," + msg + ")", null);
                }
            });
        }

        // Handle Google Drive's confirmation form and cookies before accepting a PDF.
        // Stream PDF bytes directly to disk and report live progress to the book list.
        // If Drive returns HTML, keep it in memory only to parse its confirmation form.
        private byte[] readDriveResponse(HttpURLConnection connection, File temp, String name) throws Exception {
            long total = connection.getContentLength();
            String contentRange = connection.getHeaderField("Content-Range");
            if (contentRange != null) {
                java.util.regex.Matcher range = java.util.regex.Pattern.compile("(?i)bytes\\s+\\d+-\\d+/(\\d+)").matcher(contentRange);
                if (range.find()) {
                    try { total = Long.parseLong(range.group(1)); } catch (NumberFormatException ignored) { }
                }
            }
            try (java.io.InputStream input = new java.io.BufferedInputStream(connection.getInputStream())) {
                // PDF specifications permit the %PDF- marker within the first 1024 bytes.
                // Some Drive octet-stream responses contain a short preamble before the header.
                byte[] header = new byte[1024];
                int got = 0;
                while (got < header.length) {
                    int n = input.read(header, got, header.length - got);
                    if (n == -1) break;
                    got += n;
                    if (got >= 5 && indexOfPdfHeader(header, got) >= 0) break;
                }
                if (indexOfPdfHeader(header, got) >= 0) {
                    long done = 0;
                    try (FileOutputStream out = new FileOutputStream(temp)) {
                        out.write(header, 0, got);
                        done = got;
                        notifyBookProgress(name, done, total);
                        byte[] buffer = new byte[65536];
                        int n;
                        long lastProgressAt = android.os.SystemClock.elapsedRealtime();
                        while ((n = input.read(buffer)) != -1) {
                            out.write(buffer, 0, n);
                            done += n;
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (now - lastProgressAt >= 250L) {
                                notifyBookProgress(name, done, total);
                                lastProgressAt = now;
                            }
                        }
                        out.flush();
                    }
                    // Never report success when the server declared a file size but
                    // the stream ended early (or delivered extra bytes). This prevents
                    // a truncated PDF from being marked complete at e.g. 3%.
                    if (total > 0 && done != total) {
                        notifyBookProgress(name, done, total);
                        throw new Exception("ডাউনলোড অসম্পূর্ণ: " + done + " / " + total + " বাইট এসেছে। ইন্টারনেট স্থিতিশীল হলে আবার চেষ্টা করুন।");
                    }
                    if (!isPdfFile(temp) || !hasPdfEof(temp))
                        throw new Exception("PDF ফাইলটি সম্পূর্ণ আসেনি; শেষ অংশ যাচাই করা যায়নি। আবার ডাউনলোড করুন।");
                    // Unknown server length? Show 100% only after EOF and PDF trailer validation.
                    if (total <= 0) notifyBookProgress(name, done, done);
                    else notifyBookProgress(name, done, total);
                    return null;
                }
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                if (got > 0) out.write(header, 0, got);
                byte[] buffer = new byte[8192];
                int n;
                while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
                return out.toByteArray();
            }
        }

        private void downloadGoogleDrivePdf(String id, File temp, String name) throws Exception {
            String encoded = Uri.encode(id);
            // Google Drive's public-download endpoint has changed over time.
            // Try the current usercontent URL (both confirmation spellings), then
            // the legacy uc endpoint. Each attempt gets a fresh cookie jar.
            String[] urls = {
                "https://drive.usercontent.google.com/download?export=download&id=" + encoded + "&confirm=yes",
                "https://drive.usercontent.google.com/download?export=download&id=" + encoded + "&confirm=t",
                "https://drive.google.com/uc?export=download&id=" + encoded + "&confirm=yes",
                "https://drive.google.com/uc?export=download&id=" + encoded + "&confirm=t",
                "https://drive.google.com/uc?export=download&id=" + encoded
            };
            Exception last = null;
            for (String address : urls) {
                HttpURLConnection c = null;
                java.net.CookieManager cookieJar = new java.net.CookieManager(null, java.net.CookiePolicy.ACCEPT_ALL);
                try {
                    c = openDriveConnection(address, cookieJar, "GET", null, address);
                    int code = c.getResponseCode();
                    if (code < 200 || code >= 300) {
                        String errorType = c.getContentType();
                        String errorText = readDriveError(c);
                        throw new Exception("Drive HTTP " + code + " (" + errorType + "): " + errorText);
                    }
                    byte[] body = readDriveResponse(c, temp, name);
                    if (body == null) return;
                    String html = new String(body, java.nio.charset.StandardCharsets.UTF_8);
                    java.util.regex.Matcher form = java.util.regex.Pattern.compile("(?is)<form\\b([^>]*)>(.*?)</form>").matcher(html);
                    String action = null, method = "GET", fields = "";
                    if (form.find()) {
                        String attrs = form.group(1);
                        action = htmlAttribute(attrs, "action");
                        String m = htmlAttribute(attrs, "method");
                        if (m != null) method = m.trim().toUpperCase(java.util.Locale.US);
                        StringBuilder data = new StringBuilder();
                        java.util.regex.Matcher inputTag = java.util.regex.Pattern.compile("(?is)<input\\b[^>]*>").matcher(form.group(2));
                        while (inputTag.find()) {
                            String tag = inputTag.group();
                            String fieldName = htmlAttribute(tag, "name");
                            String fieldValue = htmlAttribute(tag, "value");
                            if (fieldName != null && fieldValue != null) {
                                if (data.length() > 0) data.append("&");
                                data.append(java.net.URLEncoder.encode(fieldName, "UTF-8"));
                                data.append("=").append(java.net.URLEncoder.encode(fieldValue, "UTF-8"));
                            }
                        }
                        fields = data.toString();
                    } else {
                        java.util.regex.Matcher link = java.util.regex.Pattern.compile("(?is)<a\\b[^>]*id=['\"]uc-download-link['\"][^>]*>").matcher(html);
                        if (link.find()) action = htmlAttribute(link.group(), "href");
                        if (action == null) {
                            java.util.regex.Matcher confirm = java.util.regex.Pattern.compile("(?i)confirm=([a-zA-Z0-9_-]+)").matcher(html);
                            if (confirm.find()) fields = "confirm=" + java.net.URLEncoder.encode(confirm.group(1), "UTF-8") + "&id=" + encoded;
                        }
                    }
                    // Some Drive responses expose the virus-scan confirmation token only
                    // as a download_warning_* cookie, not as a hidden HTML field.
                    if (action == null && fields.isEmpty()) {
                        String warningToken = null;
                        String uuidToken = null;
                        for (java.net.HttpCookie cookie : cookieJar.getCookieStore().getCookies()) {
                            if (cookie.getName() != null && cookie.getName().startsWith("download_warning")) warningToken = cookie.getValue();
                            if ("uuid".equalsIgnoreCase(cookie.getName())) uuidToken = cookie.getValue();
                        }
                        if (warningToken != null && !warningToken.isEmpty()) {
                            fields = "id=" + encoded + "&export=download&confirm=" +
                                java.net.URLEncoder.encode(warningToken, "UTF-8");
                            if (uuidToken != null && !uuidToken.isEmpty())
                                fields += "&uuid=" + java.net.URLEncoder.encode(uuidToken, "UTF-8");
                            action = "https://drive.usercontent.google.com/download";
                        }
                    }
                    if (action != null) {
                        action = action.replace("&amp;", "&");
                        if (action.startsWith("/")) action = "https://drive.google.com" + action;
                        else if (!action.startsWith("http")) action = "https://drive.google.com/" + action;
                    } else if (!fields.isEmpty()) {
                        action = "https://drive.google.com/uc?export=download";
                    }
                    if (action != null) {
                        HttpURLConnection c2 = null;
                        try {
                            if (!"POST".equals(method) && !fields.isEmpty()) {
                                String separator = action.contains("?") ? "&" : "?";
                                action = action + separator + fields;
                            }
                            c2 = openDriveConnection(action, cookieJar, method, fields, address);
                            int code2 = c2.getResponseCode();
                            if (code2 >= 200 && code2 < 300) {
                                byte[] confirmedBody = readDriveResponse(c2, temp, name);
                                if (confirmedBody == null) return;
                            }
                        } finally { if (c2 != null) c2.disconnect(); }
                    }
                    String contentType = c.getContentType();
                    String finalUrl = c.getURL() == null ? address : c.getURL().toString();
                    String detail = summarizeDriveHtml(html);
                    String disposition = c.getHeaderField("Content-Disposition");
                    String firstBytes = describeBytes(body);
                    last = new Exception("Drive PDF দেয়নি; HTTP " + code + ", " + contentType +
                        ", disposition=" + disposition + ", URL=" + finalUrl +
                        (detail.isEmpty() ? "" : ", উত্তর: " + detail) +
                        (firstBytes.isEmpty() ? "" : ", শুরু: " + firstBytes));
                } catch (Exception e) { last = e; }
                finally { if (c != null) c.disconnect(); }
            }
            throw last == null ? new Exception("Google Drive থেকে PDF পাওয়া যায়নি") : last;
        }

        // Follow redirects manually so Google Drive confirmation cookies survive
        // every hop (HttpURLConnection's automatic redirects can drop this state).
        private HttpURLConnection openDriveConnection(String address, java.net.CookieManager cookieJar,
                String requestMethod, String formFields, String referer) throws Exception {
            URL current = new URL(address);
            String method = requestMethod == null ? "GET" : requestMethod;
            String body = formFields == null ? "" : formFields;
            for (int hop = 0; hop < 10; hop++) {
                HttpURLConnection connection = (HttpURLConnection) current.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(30000);
                connection.setReadTimeout(180000);
                connection.setRequestMethod(method);
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/125.0 Mobile Safari/537.36");
                connection.setRequestProperty("Accept", "application/pdf,application/octet-stream,text/html,*/*");
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (referer != null) connection.setRequestProperty("Referer", referer);
                java.net.URI uri = current.toURI();
                java.util.Map<String, java.util.List<String>> cookieHeaders = cookieJar.get(uri, java.util.Collections.<String, java.util.List<String>>emptyMap());
                for (java.util.Map.Entry<String, java.util.List<String>> entry : cookieHeaders.entrySet()) {
                    for (String value : entry.getValue()) connection.addRequestProperty(entry.getKey(), value);
                }
                if ("POST".equals(method)) {
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    byte[] payload = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    connection.setFixedLengthStreamingMode(payload.length);
                    try (java.io.OutputStream output = connection.getOutputStream()) { output.write(payload); }
                }
                int status = connection.getResponseCode();
                cookieJar.put(uri, connection.getHeaderFields());
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    if (location == null || location.trim().isEmpty()) throw new Exception("Drive redirect-এ গন্তব্য URL দেয়নি");
                    current = new URL(current, location);
                    if (status == 303 || ((status == 301 || status == 302) && "POST".equals(method))) {
                        method = "GET";
                        body = "";
                    }
                    continue;
                }
                return connection;
            }
            throw new Exception("Google Drive অতিরিক্ত redirect পাঠিয়েছে");
        }

        private String describeBytes(byte[] bytes) {
            if (bytes == null || bytes.length == 0) return "";
            StringBuilder result = new StringBuilder();
            int limit = Math.min(bytes.length, 24);
            for (int i = 0; i < limit; i++) {
                if (i > 0) result.append(' ');
                result.append(String.format(java.util.Locale.US, "%02X", bytes[i] & 0xff));
            }
            return result.toString();
        }

        private String readDriveError(HttpURLConnection connection) {
            try {
                InputStream error = connection.getErrorStream();
                if (error == null) return "সার্ভার ত্রুটির বিবরণ দেয়নি";
                try (InputStream in = error; java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                    byte[] buffer = new byte[2048];
                    int n;
                    while ((n = in.read(buffer)) != -1 && out.size() < 8192) out.write(buffer, 0, n);
                    return summarizeDriveHtml(new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) { return "ত্রুটির বিবরণ পড়া যায়নি"; }
        }

        private String summarizeDriveHtml(String source) {
            if (source == null) return "";
            String value = source.replaceAll("(?is)<script.*?</script>|<style.*?</style>", " ")
                .replaceAll("(?is)<[^>]+>", " ").replace("&nbsp;", " ")
                .replace("&amp;", "&").replaceAll("\\s+", " ").trim();
            if (value.length() > 240) value = value.substring(0, 240);
            return value;
        }

        private String htmlAttribute(String tag, String attribute) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?is)\\b" + attribute + "\\s*=\\s*(['\"])(.*?)\\1").matcher(tag);
            return m.find() ? m.group(2).replace("&amp;", "&") : null;
        }

        private int indexOfPdfHeader(byte[] bytes, int length) {
            if (bytes == null) return -1;
            int limit = Math.min(length, bytes.length) - 5;
            for (int i = 0; i <= limit; i++) {
                if (bytes[i] == '%' && bytes[i + 1] == 'P' && bytes[i + 2] == 'D' &&
                    bytes[i + 3] == 'F' && bytes[i + 4] == '-') return i;
            }
            return -1;
        }

        private boolean isPdfBytes(byte[] bytes) {
            return bytes != null && indexOfPdfHeader(bytes, bytes.length) >= 0;
        }

        private void writePdfBytes(byte[] bytes, File temp, String name, long total) throws Exception {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                notifyBookProgress(name, 0L, total > 0 ? total : bytes.length);
                out.write(bytes);
                notifyBookProgress(name, bytes.length, total > 0 ? total : bytes.length);
            }
            if (!isPdfFile(temp)) throw new Exception("ডাউনলোড করা ফাইলটি বৈধ PDF নয়");
        }

        private boolean hasPdfEof(File file) {
            if (file == null || !file.isFile() || file.length() < 1000) return false;
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "r")) {
                int length = (int)Math.min(4096L, raf.length());
                byte[] tail = new byte[length];
                raf.seek(raf.length() - length);
                raf.readFully(tail);
                String ending = new String(tail, java.nio.charset.StandardCharsets.ISO_8859_1);
                return ending.contains("%%EOF");
            } catch (Exception ignored) { return false; }
        }

        private boolean isPdfFile(File file) {
            if (file == null || !file.isFile() || file.length() < 1000) return false;
            try (InputStream input = new java.io.FileInputStream(file)) {
                byte[] prefix = new byte[1024];
                int count = input.read(prefix);
                return count > 0 && indexOfPdfHeader(prefix, count) >= 0;
            } catch (Exception ignored) { return false; }
        }
    }

}