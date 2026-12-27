package com.mohamed.radio;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Calendar;

/** منبّه الراديو: يستخدم setAlarmClock فلا يحتاج صلاحية منبّه دقيق إضافية. */
public class AlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_ALARM = "com.mohamed.radio.ALARM_FIRE";

    @Override public void onReceive(Context context, Intent intent) {
        try { onReceiveInternal(context, intent); } catch (Throwable ignored) {}
    }

    private void onReceiveInternal(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            schedule(context); // إعادة جدولة بعد إعادة تشغيل الهاتف
            return;
        }
        SharedPreferences p = StationStore.prefs(context);
        if (!StationStore.safeGetBoolean(context, "alarm_enabled", false)) return;
        Stations.Station s = StationStore.deserialize(StationStore.safeGetString(context, "alarm_station"));
        if (s == null) s = StationStore.lastStation(context);
        if (s != null) {
            Intent play = new Intent(context, RadioService.class)
                    .setAction(RadioService.ACTION_PLAY)
                    .putExtra(RadioService.EXTRA_STATION, s.id)
                    .putExtra(RadioService.EXTRA_NAME, s.name)
                    .putExtra(RadioService.EXTRA_INFO, s.info)
                    .putExtra(RadioService.EXTRA_URL, s.url)
                    .putExtra(RadioService.EXTRA_CATEGORY, s.category);
            context.startForegroundService(play);
        }
        schedule(context); // جدولة اليوم التالي
    }

    public static void schedule(Context context) {
        try { scheduleInternal(context); } catch (Throwable ignored) {}
    }

    private static void scheduleInternal(Context context) {
        SharedPreferences p = StationStore.prefs(context);
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = pending(context);
        if (!StationStore.safeGetBoolean(context, "alarm_enabled", false)) {
            am.cancel(pi);
            return;
        }
        int hour = StationStore.safeGetInt(context, "alarm_hour", 7);
        int minute = StationStore.safeGetInt(context, "alarm_minute", 0);
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        Intent show = new Intent(context, MainActivity.class);
        PendingIntent showPi = PendingIntent.getActivity(context, 21, show,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(cal.getTimeInMillis(), showPi), pi);
    }

    public static void cancel(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        am.cancel(pending(context));
    }

    private static PendingIntent pending(Context context) {
        Intent i = new Intent(context, AlarmReceiver.class).setAction(ACTION_ALARM);
        return PendingIntent.getBroadcast(context, 20, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
