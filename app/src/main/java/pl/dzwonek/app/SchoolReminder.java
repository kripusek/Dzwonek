package pl.dzwonek.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public final class SchoolReminder extends BroadcastReceiver {
    private static final String ACTION = "pl.dzwonek.app.REMIND";
    private static final String CHANNEL = "school-terms";
    static final String PERMISSION = Manifest.permission.POST_NOTIFICATIONS;

    static boolean allowed(Context context) {
        return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED)
                && context.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static long when(LocalDate date, LocalTime time, boolean eveningBefore) {
        if (eveningBefore) return date.minusDays(1).atTime(18, 0).atZone(SynergiaClient.POLAND).toInstant().toEpochMilli();
        return date.atTime(time == null ? LocalTime.of(8, 0) : time).atZone(SynergiaClient.POLAND)
                .minusHours(1).toInstant().toEpochMilli();
    }

    static String tag(String student, String event) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest((student + ":" + event).getBytes(StandardCharsets.UTF_8));
            var hex = new StringBuilder(64);
            for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return hex.toString();
        } catch (Exception error) {
            throw new IllegalStateException("Reminder ID unavailable", error);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("reminders", Context.MODE_PRIVATE);
    }

    private static Intent alarmIntent(Context context, String tag) {
        return new Intent(context, SchoolReminder.class).setAction(ACTION)
                .setData(Uri.parse("dzwonek://reminder/" + tag));
    }

    static boolean active(Context context, String tag) {
        return prefs(context).getLong(tag, 0) > System.currentTimeMillis();
    }

    static void schedule(Context context, String tag, long at, String slot) {
        if (at <= System.currentTimeMillis()) throw new IllegalArgumentException("Reminder time has passed");
        if (!owners(context).edit().putString(tag, slot).commit()) throw new IllegalStateException("Could not save reminder owner");
        if (!prefs(context).edit().putLong(tag, at).commit()) throw new IllegalStateException("Could not save reminder");
        arm(context, tag, at);
    }

    static void cancel(Context context, String tag) {
        prefs(context).edit().remove(tag).apply();
        owners(context).edit().remove(tag).apply();
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, alarmIntent(context, tag),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending != null) {
            context.getSystemService(AlarmManager.class).cancel(pending);
            pending.cancel();
        }
        context.getSystemService(NotificationManager.class).cancel(tag, 1);
    }

    private static SharedPreferences owners(Context context) {
        return context.getSharedPreferences("reminder-owners", Context.MODE_PRIVATE);
    }

    static void cancelProfile(Context context, String slot) {
        for (String key : prefs(context).getAll().keySet()) {
            if (slot.equals(owners(context).getString(key, SchoolProfiles.DEFAULT))) cancel(context, key);
        }
    }

    private static void arm(Context context, String tag, long at) {
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, alarmIntent(context, tag),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
    }

    @Override public void onReceive(Context context, Intent intent) {
        long now = System.currentTimeMillis();
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            for (var entry : prefs(context).getAll().entrySet()) {
                if (entry.getValue() instanceof Long at && at > now) arm(context, entry.getKey(), at);
                else cancel(context, entry.getKey());
            }
            return;
        }
        if (!ACTION.equals(intent.getAction()) || intent.getData() == null) return;
        String tag = intent.getData().getLastPathSegment();
        if (tag == null || !tag.matches("[a-f0-9]{64}")) return;
        long at = prefs(context).getLong(tag, 0);
        if (at > now) { arm(context, tag, at); return; }
        cancel(context, tag);
        if (at <= 0 || now - at > TimeUnit.HOURS.toMillis(6) || !allowed(context)) return;
        var notifications = context.getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Terminy szkolne", NotificationManager.IMPORTANCE_DEFAULT));
        var open = PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class).setAction("pl.dzwonek.app.OPEN_EVENTS")
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        var notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Przypomnienie z Dzwonka")
                .setContentText("Sprawdź w Dzwonku przypomnienie o informacji szkolnej.")
                .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build();
        if (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            notifications.notify(tag, 1, notification);
        }
    }
}
