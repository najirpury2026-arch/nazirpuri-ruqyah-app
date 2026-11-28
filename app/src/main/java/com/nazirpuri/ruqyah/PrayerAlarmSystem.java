package com.nazirpuri.ruqyah;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PrayerAlarmSystem {
    private PrayerAlarmSystem() {}

    static final String PREFS = "prayer_adhan_preferences";
    static final String KEY_ENABLED = "enabled";
    private static final String KEY_PRAYER_ENABLED_PREFIX = "prayer_enabled_";
    static final String KEY_LAT = "latitude";
    static final String KEY_LON = "longitude";
    static final String ACTION_ALARM = "com.nazirpuri.ruqyah.PRAYER_ADHAN";
    static final String ACTION_REFRESH = "com.nazirpuri.ruqyah.PRAYER_REFRESH";
    static final String ACTION_STOP = "com.nazirpuri.ruqyah.STOP_ADHAN";
    static final String EXTRA_PRAYER = "prayer_name";
    static final String EXTRA_PRAYER_KEY = "prayer_key";
    static final String CHANNEL_ID = "prayer_adhan_channel";
    static final int NOTIFICATION_ID = 8521;
    private static final String[] KEYS = {"Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"};
    private static final String[] NAMES = {"ফজর", "যোহর", "আসর", "মাগরিব", "ইশা"};
    private static final TimeZone DHAKA = TimeZone.getTimeZone("Asia/Dhaka");
    private static final AtomicBoolean downloading = new AtomicBoolean(false);
    private static final String DRIVE_FILE_ID = "1yn-1tuO-L0Ebyf1B1f8Yvh_0Yz-FhwLu";

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true);
    }

    public static boolean isPrayerEnabled(Context context, String prayerKey) {
        if (!isValidPrayerKey(prayerKey)) return false;
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PRAYER_ENABLED_PREFIX + prayerKey, true);
    }

    private static boolean isValidPrayerKey(String prayerKey) {
        if (prayerKey == null) return false;
        for (String key : KEYS) if (key.equals(prayerKey)) return true;
        return false;
    }

    public static String getAlarmMode(Context context, String prayerKey) {
        if (!isValidPrayerKey(prayerKey)) return "START";
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("alarm_mode_" + prayerKey, "START");
    }

    public static int getAlarmOffsetMinutes(Context context, String prayerKey) {
        if (!isValidPrayerKey(prayerKey)) return 0;
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt("alarm_offset_" + prayerKey, 0);
    }

    public static String getCustomAlarmTime(Context context, String prayerKey) {
        if (!isValidPrayerKey(prayerKey)) return "05:00";
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("alarm_custom_" + prayerKey, "05:00");
    }

    public static void setAlarmTiming(Context context, String prayerKey, String mode,
                                      int offsetMinutes, String customTime) {
        if (!isValidPrayerKey(prayerKey)) return;
        if (!("START".equals(mode) || "BEFORE".equals(mode) ||
                "AFTER".equals(mode) || "CUSTOM".equals(mode))) return;
        if (offsetMinutes < 0 || offsetMinutes > 180) return;
        if (customTime == null || !customTime.matches("(?:[01]?[0-9]|2[0-3]):[0-5][0-9]")) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("alarm_mode_" + prayerKey, mode)
                .putInt("alarm_offset_" + prayerKey, offsetMinutes)
                .putString("alarm_custom_" + prayerKey, customTime).apply();
        if (isEnabled(context)) rescheduleSaved(context);
    }

    public static void setPrayerEnabled(Context context, String prayerKey, boolean enabled) {
        if (!isValidPrayerKey(prayerKey)) return;
        Context app = context.getApplicationContext();
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_PRAYER_ENABLED_PREFIX + prayerKey, enabled).apply();
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (isEnabled(app)) {
            rescheduleSaved(app);
            if (enabled) ensureAudioDownloaded(app);
        } else {
            for (String item : prefs.getAll().keySet()) {
                if (item.startsWith("schedule_")) {
                    String date = item.substring("schedule_".length());
                    cancelPrayerAlarm(app, date, prayerKey);
                }
            }
        }
    }

    public static File audioFile(Context context) {
        File folder = new File(context.getFilesDir(), "adhan");
        if (!folder.exists()) folder.mkdirs();
        return new File(folder, "medina_adhan.mp3");
    }

    public static void initialize(Context context) {
        Context app = context.getApplicationContext();
        if (isEnabled(app)) {
            ensureAudioDownloaded(app);
            rescheduleSaved(app);
            scheduleNextRefresh(app);
        }
    }

    public static void setEnabled(Context context, boolean enabled) {
        Context app = context.getApplicationContext();
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply();
        if (enabled) {
            ensureAudioDownloaded(app);
            rescheduleSaved(app);
            scheduleNextRefresh(app);
        } else {
            cancelAll(app);
            app.stopService(new Intent(app, PlayerService.class));
        }
    }

    public static void saveAndSchedule(Context context, String date, double latitude, double longitude,
                                       String fajr, String dhuhr, String asr, String maghrib, String isha) {
        if (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}")) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_LAT, String.valueOf(latitude))
                .putString(KEY_LON, String.valueOf(longitude)).apply();
        try {
            JSONObject schedule = new JSONObject();
            schedule.put("Fajr", fajr);
            schedule.put("Dhuhr", dhuhr);
            schedule.put("Asr", asr);
            schedule.put("Maghrib", maghrib);
            schedule.put("Isha", isha);
            prefs.edit().putString("schedule_" + date, schedule.toString()).apply();
            if (isEnabled(context)) {
                scheduleForDate(context, date, schedule);
                scheduleNextRefresh(context);
            }
        } catch (Exception ignored) { }
    }

    private static Calendar dateCalendar(String isoDate) throws Exception {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setTimeZone(DHAKA);
        Date date = format.parse(isoDate);
        Calendar cal = Calendar.getInstance(DHAKA);
        cal.setTime(date);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal;
    }

    private static String todayIso() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US) {{ setTimeZone(DHAKA); }}.format(new Date());
    }

    private static String tomorrowIso() {
        Calendar c = Calendar.getInstance(DHAKA);
        c.add(Calendar.DAY_OF_YEAR, 1);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
    }

    private static void scheduleForDate(Context context, String date, JSONObject schedule) {
        if (!isEnabled(context)) return;
        try {
            Calendar day = dateCalendar(date);
            for (int i = 0; i < KEYS.length; i++) {
                if (!isPrayerEnabled(context, KEYS[i])) {
                    cancelPrayerAlarm(context, date, KEYS[i]);
                    continue;
                }
                String time = schedule.optString(KEYS[i], "");
                Matcher matcher = Pattern.compile("(\\d{1,2}):(\\d{2})").matcher(time);
                if (!matcher.find()) continue;
                Calendar alarm = (Calendar) day.clone();
                String mode = getAlarmMode(context, KEYS[i]);
                if ("CUSTOM".equals(mode)) {
                    Matcher custom = Pattern.compile("(\\d{1,2}):(\\d{2})").matcher(getCustomAlarmTime(context, KEYS[i]));
                    if (!custom.matches()) continue;
                    alarm.set(Calendar.HOUR_OF_DAY, Integer.parseInt(custom.group(1)));
                    alarm.set(Calendar.MINUTE, Integer.parseInt(custom.group(2)));
                } else {
                    alarm.set(Calendar.HOUR_OF_DAY, Integer.parseInt(matcher.group(1)));
                    alarm.set(Calendar.MINUTE, Integer.parseInt(matcher.group(2)));
                    int offset = getAlarmOffsetMinutes(context, KEYS[i]);
                    if ("BEFORE".equals(mode)) alarm.add(Calendar.MINUTE, -offset);
                    else if ("AFTER".equals(mode)) alarm.add(Calendar.MINUTE, offset);
                }
                long when = alarm.getTimeInMillis();
                if (when > System.currentTimeMillis() + 1000) scheduleAlarm(context, date, KEYS[i], NAMES[i], when);
                else cancelPrayerAlarm(context, date, KEYS[i]);
            }
        } catch (Exception ignored) { }
    }

    private static PendingIntent prayerPendingIntent(Context context, String date, String key, String name) {
        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_ALARM);
        intent.setData(Uri.parse("nazirpuri://adhan/" + date + "/" + key));
        intent.putExtra(EXTRA_PRAYER, name);
        intent.putExtra(EXTRA_PRAYER_KEY, key);
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void scheduleAlarm(Context context, String date, String key, String name, long when) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        PendingIntent pending = prayerPendingIntent(context, date, key, name);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending);
            } else {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending);
            }
        } catch (SecurityException ex) {
            try { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending); } catch (Exception ignored) { }
        }
    }

    private static void cancelPrayerAlarm(Context context, String date, String key) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_ALARM);
        intent.setData(Uri.parse("nazirpuri://adhan/" + date + "/" + key));
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending != null) {
            manager.cancel(pending);
            pending.cancel();
        }
    }

    public static void rescheduleSaved(Context context) {
        if (!isEnabled(context)) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String today = todayIso();
        String tomorrow = tomorrowIso();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("schedule_") && entry.getValue() instanceof String) {
                String date = key.substring("schedule_".length());
                if (date.compareTo(today) >= 0 && date.compareTo(tomorrow) <= 0) {
                    try { scheduleForDate(context, date, new JSONObject((String) entry.getValue())); }
                    catch (Exception ignored) { }
                }
            }
        }
    }

    private static PendingIntent refreshPendingIntent(Context context) {
        Intent intent = new Intent(context, RefreshReceiver.class);
        intent.setAction(ACTION_REFRESH);
        intent.setData(Uri.parse("nazirpuri://adhan/daily-refresh"));
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void scheduleNextRefresh(Context context) {
        if (!isEnabled(context)) return;
        Calendar next = Calendar.getInstance(DHAKA);
        next.set(Calendar.HOUR_OF_DAY, 0);
        next.set(Calendar.MINUTE, 8);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (next.getTimeInMillis() <= System.currentTimeMillis()) next.add(Calendar.DAY_OF_YEAR, 1);
        scheduleRefreshAt(context, next.getTimeInMillis());
    }

    private static void scheduleRefreshAt(Context context, long when) {
        if (!isEnabled(context)) return;
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        PendingIntent pending = refreshPendingIntent(context);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms())
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending);
            else manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending);
        } catch (SecurityException ex) {
            try { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending); } catch (Exception ignored) { }
        }
    }

    private static void cancelAll(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith("schedule_")) continue;
            String date = key.substring("schedule_".length());
            for (String prayer : KEYS) cancelPrayerAlarm(context, date, prayer);
        }
        PendingIntent refresh = refreshPendingIntent(context);
        manager.cancel(refresh);
        refresh.cancel();
    }

    public static void ensureAudioDownloaded(Context context) {
        Context app = context.getApplicationContext();
        File target = audioFile(app);
        if (target.isFile() && target.length() > 100000) return;
        if (!downloading.compareAndSet(false, true)) return;
        new Thread(() -> {
            File temp = new File(target.getParentFile(), target.getName() + ".part");
            HttpURLConnection connection = null;
            try {
                String address = "https://drive.google.com/uc?export=download&id=" + DRIVE_FILE_ID;
                connection = openDrive(address, null);
                String type = connection.getContentType();
                if (type != null && type.toLowerCase(Locale.US).contains("text/html")) {
                    String html = readText(connection.getInputStream());
                    String cookie = connection.getHeaderField("Set-Cookie");
                    Matcher token = Pattern.compile("confirm=([0-9A-Za-z_]+)").matcher(html);
                    if (!token.find()) throw new Exception("Google Drive ফাইলটি সবার জন্য উন্মুক্ত নয়");
                    connection.disconnect();
                    connection = openDrive("https://drive.google.com/uc?export=download&confirm=" + token.group(1) + "&id=" + DRIVE_FILE_ID, cookie);
                }
                int code = connection.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) throw new Exception("অডিও সার্ভার সাড়া দেয়নি (" + code + ")");
                try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    output.getFD().sync();
                }
                if (temp.length() < 100000) throw new Exception("ডাউনলোড করা অডিও ফাইলটি অসম্পূর্ণ");
                try (InputStream check = new java.io.FileInputStream(temp)) {
                    int a = check.read(), b = check.read(), c = check.read();
                    boolean mp3 = (a == 'I' && b == 'D' && c == '3') || (a == 0xFF && (b & 0xE0) == 0xE0);
                    if (!mp3) throw new Exception("Drive থেকে MP3 অডিও পাওয়া যায়নি");
                }
                if (target.exists()) target.delete();
                if (!temp.renameTo(target)) throw new Exception("অডিও ফোনে সংরক্ষণ করা যায়নি");
            } catch (Exception error) {
                temp.delete();
                android.util.Log.e("PrayerAdhan", "Adhan download failed", error);
            } finally {
                if (connection != null) connection.disconnect();
                downloading.set(false);
            }
        }, "adhan-audio-download").start();
    }

    private static HttpURLConnection openDrive(String address, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(45000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
        if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie.split(";", 2)[0]);
        return c;
    }

    private static String readText(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1 && output.size() < 300000) output.write(buffer, 0, count);
        return output.toString("UTF-8");
    }

    private static JSONObject fetchTimings(double lat, double lon, String dateIso) throws Exception {
        Calendar day = dateCalendar(dateIso);
        String date = new SimpleDateFormat("dd-MM-yyyy", Locale.US).format(day.getTime());
        String address = "https://api.aladhan.com/v1/timings/" + date + "?latitude=" + lat + "&longitude=" + lon + "&method=1&school=1";
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("User-Agent", "NazirpuriRuqyahAndroid/1.0");
        try {
            if (connection.getResponseCode() != 200) throw new Exception("Prayer API unavailable");
            JSONObject response = new JSONObject(readText(connection.getInputStream()));
            if (response.optInt("code") != 200) throw new Exception("Prayer timings unavailable");
            return response.getJSONObject("data").getJSONObject("timings");
        } finally {
            connection.disconnect();
        }
    }

    private static void refreshFromNetwork(Context context) {
        if (!isEnabled(context)) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            double lat = Double.parseDouble(prefs.getString(KEY_LAT, ""));
            double lon = Double.parseDouble(prefs.getString(KEY_LON, ""));
            String today = todayIso();
            String tomorrow = tomorrowIso();
            JSONObject todayTimes = fetchTimings(lat, lon, today);
            saveFetchedSchedule(context, today, lat, lon, todayTimes);
            JSONObject tomorrowTimes = fetchTimings(lat, lon, tomorrow);
            saveFetchedSchedule(context, tomorrow, lat, lon, tomorrowTimes);
            scheduleNextRefresh(context);
        } catch (Exception error) {
            rescheduleSaved(context);
            scheduleRefreshAt(context, System.currentTimeMillis() + 30L * 60L * 1000L);
        }
    }

    private static void saveFetchedSchedule(Context context, String date, double lat, double lon, JSONObject times) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_LAT, String.valueOf(lat)).putString(KEY_LON, String.valueOf(lon))
                .putString("schedule_" + date, times.toString()).apply();
        scheduleForDate(context, date, times);
    }

    public static class AlarmReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (!isEnabled(context)) return;
            String prayerKey = intent == null ? null : intent.getStringExtra(EXTRA_PRAYER_KEY);
            if (!isPrayerEnabled(context, prayerKey)) return;
            String name = intent == null ? "নামাজ" : intent.getStringExtra(EXTRA_PRAYER);
            if (!audioFile(context).isFile()) {
                ensureAudioDownloaded(context);
                return;
            }
            Intent service = new Intent(context, PlayerService.class);
            service.putExtra(EXTRA_PRAYER, name == null ? "নামাজ" : name);
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service);
                else context.startService(service);
            } catch (Exception error) {
                android.util.Log.e("PrayerAdhan", "Unable to start adhan player", error);
            }
        }
    }

    public static class RefreshReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (!isEnabled(context)) return;
            android.content.BroadcastReceiver.PendingResult pending = goAsync();
            new Thread(() -> {
                try { refreshFromNetwork(context.getApplicationContext()); }
                finally { pending.finish(); }
            }, "prayer-times-refresh").start();
        }
    }

    public static class BootReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            initialize(context);
        }
    }

    public static class PlayerService extends Service {
        private MediaPlayer player;

        @Override public int onStartCommand(Intent intent, int flags, int startId) {
            if (intent != null && ACTION_STOP.equals(intent.getAction())) {
                stopPlayback();
                stopSelf();
                return START_NOT_STICKY;
            }
            String prayer = intent == null ? "নামাজ" : intent.getStringExtra(EXTRA_PRAYER);
            createChannel();
            PendingIntent stopIntent = PendingIntent.getService(this, 1,
                    new Intent(this, PlayerService.class).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            builder.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("আজানের সময় হয়েছে")
                    .setContentText((prayer == null ? "নামাজ" : prayer) + " — পূর্ণ আজান চলছে")
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setOngoing(true)
                    .addAction(android.R.drawable.ic_media_pause, "আজান বন্ধ করুন", stopIntent);
            startForeground(NOTIFICATION_ID, builder.build());

            stopPlayback();
            File audio = audioFile(this);
            if (!audio.isFile()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            try {
                player = new MediaPlayer();
                player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
                player.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                player.setDataSource(audio.getAbsolutePath());
                player.setOnPreparedListener(MediaPlayer::start);
                player.setOnCompletionListener(mp -> stopSelf());
                player.setOnErrorListener((mp, what, extra) -> { stopSelf(); return true; });
                player.prepareAsync();
            } catch (Exception error) {
                android.util.Log.e("PrayerAdhan", "Adhan playback failed", error);
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        private void createChannel() {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager manager = getSystemService(NotificationManager.class);
                if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
                    NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "আজান অ্যালার্ম", NotificationManager.IMPORTANCE_LOW);
                    channel.setSound(null, null);
                    channel.enableVibration(false);
                    manager.createNotificationChannel(channel);
                }
            }
        }

        private void stopPlayback() {
            if (player != null) {
                try { if (player.isPlaying()) player.stop(); } catch (Exception ignored) { }
                try { player.release(); } catch (Exception ignored) { }
                player = null;
            }
        }

        @Override public void onDestroy() {
            stopPlayback();
            stopForeground(true);
            super.onDestroy();
        }

        @Override public IBinder onBind(Intent intent) { return null; }
    }
}
