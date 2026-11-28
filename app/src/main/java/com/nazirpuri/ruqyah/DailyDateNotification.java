package com.nazirpuri.ruqyah;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.icu.util.IslamicCalendar;
import android.icu.util.TimeZone;
import android.icu.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;

/** Daily three-calendar date reminder, scheduled for 8:00 AM Bangladesh time. */
public final class DailyDateNotification {
    private static final String CHANNEL_ID = "daily_calendar_date";
    private static final int NOTIFICATION_ID = 4408;
    private static final int ALARM_REQUEST = 4409;
    private static final String ACTION_DAILY = "com.nazirpuri.ruqyah.ACTION_DAILY_DATE";
    private static final String[] BN_DIGITS = {"০","১","২","৩","৪","৫","৬","৭","৮","৯"};
    private static final String[] BN_MONTHS = {"বৈশাখ","জ্যৈষ্ঠ","আষাঢ়","শ্রাবণ","ভাদ্র","আশ্বিন","কার্তিক","অগ্রহায়ণ","পৌষ","মাঘ","ফাল্গুন","চৈত্র"};
    private static final String[] HI_MONTHS = {"মুহাররম","সফর","রবিউল আউয়াল","রবিউস সানি","জুমাদাল উলা","জুমাদাল উখরা","রজব","শাবান","রমজান","শাওয়াল","জিলকদ","জিলহজ"};
    private static final String[] EN_MONTHS = {"জানুয়ারি","ফেব্রুয়ারি","মার্চ","এপ্রিল","মে","জুন","জুলাই","আগস্ট","সেপ্টেম্বর","অক্টোবর","নভেম্বর","ডিসেম্বর"};
    private static final String[] WEEKDAYS = {"রবিবার","সোমবার","মঙ্গলবার","বুধবার","বৃহস্পতিবার","শুক্রবার","শনিবার"};

    private DailyDateNotification() {}

    public static void initialize(Context context) {
        createChannel(context);
        scheduleNext(context);
    }

    public static void scheduleNext(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_DAILY);
        PendingIntent pending = PendingIntent.getBroadcast(context, ALARM_REQUEST, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        GregorianCalendar next = new GregorianCalendar(java.util.TimeZone.getTimeZone("Asia/Dhaka"), new Locale("bn", "BD"));
        next.setTimeInMillis(System.currentTimeMillis());
        next.set(GregorianCalendar.HOUR_OF_DAY, 8);
        next.set(GregorianCalendar.MINUTE, 0);
        next.set(GregorianCalendar.SECOND, 0);
        next.set(GregorianCalendar.MILLISECOND, 0);
        if (next.getTimeInMillis() <= System.currentTimeMillis()) next.add(GregorianCalendar.DAY_OF_MONTH, 1);
        if (Build.VERSION.SDK_INT >= 23) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pending);
        else manager.set(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pending);
    }

    private static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "প্রতিদিনের তারিখ", NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("আজকের হিজরি, বাংলা ও ইংরেজি তারিখের দৈনিক স্মরণিকা");
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private static String digits(String value) {
        StringBuilder out = new StringBuilder();
        for (int i=0; i<value.length(); i++) {
            char c=value.charAt(i);
            if (c>='0' && c<='9') out.append(BN_DIGITS[c-'0']); else out.append(c);
        }
        return out.toString();
    }

    private static String todayText() {
        java.util.TimeZone zone = java.util.TimeZone.getTimeZone("Asia/Dhaka");
        GregorianCalendar today = new GregorianCalendar(zone, new Locale("bn", "BD"));
        today.setTimeInMillis(System.currentTimeMillis());
        int y=today.get(GregorianCalendar.YEAR), m=today.get(GregorianCalendar.MONTH), d=today.get(GregorianCalendar.DAY_OF_MONTH);
        String weekday=WEEKDAYS[today.get(GregorianCalendar.DAY_OF_WEEK)-1];
        String english=digits(d+" "+EN_MONTHS[m]+" "+y+" ইংরেজি");

        // Same Bengali calendar conversion and day offset used by the calendar page.
        GregorianCalendar base = new GregorianCalendar(zone);
        base.clear();
        base.set(y, 3, 14, 0, 0, 0);
        int banglaYear, dayOffset;
        if (today.getTimeInMillis() >= base.getTimeInMillis()) {
            banglaYear=y-593;
        } else {
            banglaYear=y-594;
            base.set(y-1, 3, 14, 0, 0, 0);
        }
        GregorianCalendar dateOnly = new GregorianCalendar(zone);
        dateOnly.clear(); dateOnly.set(y,m,d,0,0,0);
        dayOffset=(int)((dateOnly.getTimeInMillis()-base.getTimeInMillis())/86400000L);
        boolean leap=((banglaYear+594)%4)==0;
        int[] lengths={31,31,31,31,31,30,30,30,30,30,leap?31:30,30};
        int month=0;
        while(month<11 && dayOffset>=lengths[month]) { dayOffset-=lengths[month]; month++; }
        int banglaDay=Math.max(1,dayOffset); // aligns with the calendar's current displayed live-date conversion
        String bangla=digits(banglaDay+" "+BN_MONTHS[month]+" "+banglaYear+" বঙ্গাব্দ");

        String hijri;
        if (Build.VERSION.SDK_INT >= 24) {
            IslamicCalendar islamic = new IslamicCalendar(TimeZone.getTimeZone("Asia/Dhaka"), new Locale("bn", "BD"));
            islamic.setCalculationType(IslamicCalendar.CalculationType.ISLAMIC_UMALQURA);
            islamic.setTime(new Date(System.currentTimeMillis()));
            int hd=islamic.get(Calendar.DAY_OF_MONTH), hm=islamic.get(Calendar.MONTH), hy=islamic.get(Calendar.YEAR);
            hijri=digits(hd+" "+HI_MONTHS[Math.max(0,Math.min(11,hm))]+" "+hy+" হিজরি");
        } else {
            // Android 6 fallback: ICU is unavailable, use the system Islamic calendar locale.
            java.util.Calendar islamic=java.util.Calendar.getInstance(new Locale("ar", "SA"));
            islamic.setTimeZone(zone); islamic.setTimeInMillis(System.currentTimeMillis());
            int hm=islamic.get(java.util.Calendar.MONTH), hd=islamic.get(java.util.Calendar.DAY_OF_MONTH), hy=islamic.get(java.util.Calendar.YEAR);
            hijri=digits(hd+" "+HI_MONTHS[Math.max(0,Math.min(11,hm))]+" "+hy+" হিজরি");
        }
        return "আজ রোজ "+weekday+" বাংলাদেশ\n"+english+"\n"+hijri+"\n"+bangla;
    }

    public static class AlarmReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            createChannel(context);
            try {
                Intent launch=new Intent(context, MainActivity.class);
                PendingIntent open=PendingIntent.getActivity(context, 4410, launch,
                        PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT>=23?PendingIntent.FLAG_IMMUTABLE:0));
                Notification.Builder builder=Build.VERSION.SDK_INT>=26
                        ? new Notification.Builder(context, CHANNEL_ID)
                        : new Notification.Builder(context);
                builder.setSmallIcon(android.R.drawable.ic_menu_today)
                        .setContentTitle("আজকের আরবি • বাংলা • ইংরেজি তারিখ")
                        .setContentText("তারিখ দেখতে নোটিফিকেশনটি খুলুন")
                        .setStyle(new Notification.BigTextStyle().bigText(todayText()))
                        .setContentIntent(open)
                        .setAutoCancel(false)
                        .setOnlyAlertOnce(true);
                NotificationManager manager=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
                if(manager!=null) manager.notify(NOTIFICATION_ID,builder.build());
            } catch (SecurityException ignored) {
                // Notification permission may be denied; the next daily alarm is still scheduled.
            } catch (Exception ignored) { }
            scheduleNext(context);
        }
    }

    public static class BootReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                    || Intent.ACTION_TIME_CHANGED.equals(intent.getAction())
                    || Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())
                    || Intent.ACTION_DATE_CHANGED.equals(intent.getAction())) {
                scheduleNext(context);
            }
        }
    }
}
