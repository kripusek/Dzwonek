package pl.dzwonek.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PersistableBundle;

import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class SchoolUpdates extends JobService {
    static final String[] KINDS = {"grades", "attendance", "events", "notices", "mail"};
    static final String[] LABELS = {"Oceny", "Frekwencja", "Zadania domowe", "Ogłoszenia", "Wiadomości"};
    private static final String CHANNEL = "school-updates";
    private final java.util.Map<Integer, Thread> workers = new java.util.HashMap<>();

    private static SharedPreferences prefs(Context context, String slot) {
        return context.getSharedPreferences("updates-" + slot, MODE_PRIVATE);
    }

    static boolean[] settings(Context context, String slot) {
        var values = prefs(context, slot);
        var selected = new boolean[KINDS.length + 1];
        for (int i = 0; i < KINDS.length; i++) selected[i] = values.getBoolean(KINDS[i], false);
        selected[KINDS.length] = values.getBoolean("quiet", true);
        return selected;
    }

    static synchronized boolean configure(Context context, String slot, boolean[] selected) {
        boolean any = false;
        var values = prefs(context, slot);
        var edit = values.edit();
        for (int i = 0; i < KINDS.length; i++) {
            any |= selected[i];
            if (!selected[i]) edit.remove("seen:" + KINDS[i]);
            edit.putBoolean(KINDS[i], selected[i]);
        }
        edit.putBoolean("quiet", selected[KINDS.length]).putLong("revision", System.nanoTime()).apply();
        var scheduler = context.getSystemService(JobScheduler.class);
        if (!any) {
            scheduler.cancel(jobId(slot));
            return true;
        }
        var options = new PersistableBundle();
        options.putString("slot", slot);
        var job = new JobInfo.Builder(jobId(slot), new ComponentName(context, SchoolUpdates.class))
                .setExtras(options).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(TimeUnit.MINUTES.toMillis(30)).setPersisted(true).build();
        return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS;
    }

    static synchronized void disable(Context context, String slot) {
        context.getSystemService(JobScheduler.class).cancel(jobId(slot));
        prefs(context, slot).edit().clear().apply();
        context.getSystemService(NotificationManager.class).cancel(slot, jobId(slot));
    }

    private static int jobId(String slot) {
        return 150 + (SchoolProfiles.extra(slot) ? slot.charAt(slot.length() - 1) - '0' : 1);
    }

    @Override public boolean onStartJob(JobParameters params) {
        String slot = params.getExtras().getString("slot", "");
        var profiles = new SchoolProfiles(this);
        if (!profiles.has(slot) || !SchoolReminder.allowed(this)) return false;
        var values = prefs(this, slot);
        int hour = ZonedDateTime.now(SynergiaClient.POLAND).getHour();
        if (values.getBoolean("quiet", true) && (hour >= 22 || hour < 7)) return false;
        long revision = values.getLong("revision", 0);
        if (!SchoolSession.storedConnection(this, slot) || revision == 0) return false;
        var client = new SynergiaClient(SchoolProfiles.cookies(slot));
        var worker = new Thread(() -> {
            check(client, slot, values, revision);
            var finished = Thread.currentThread();
            new android.os.Handler(getMainLooper()).post(() -> {
                if (workers.get(params.getJobId()) != finished) return;
                workers.remove(params.getJobId());
                jobFinished(params, false);
            });
        }, "Dzwonek updates");
        workers.put(params.getJobId(), worker);
        worker.start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        var worker = workers.remove(params.getJobId());
        if (worker != null) worker.interrupt();
        return false;
    }

    private void check(SynergiaClient client, String slot, SharedPreferences values, long revision) {
        String account;
        try { account = client.identity().getString("id"); }
        catch (SynergiaClient.SignInRequired expired) {
            var saved = new CredentialStore(this, slot).read();
            if (saved == null) return;
            try { account = client.signIn(saved.login(), saved.password()).getString("id"); }
            catch (Exception ignored) { return; }
        }
        catch (Exception ignored) { return; }
        var changed = new java.util.ArrayList<String>();
        var fingerprints = new java.util.HashMap<String, Set<String>>();
        String owner = SchoolReminder.tag(slot, account);
        boolean sameOwner = owner.equals(values.getString("owner", ""));
        for (int i = 0; i < KINDS.length; i++) {
            if (Thread.currentThread().isInterrupted()) return;
            String kind = KINDS[i];
            if (!values.getBoolean(kind, false)) continue;
            String key = "seen:" + kind;
            try {
                Set<String> seen = new HashSet<>();
                var rows = client.updates(kind);
                for (int j = 0; j < rows.length(); j++) {
                    String value = SynergiaClient.updateKey(kind, rows.optJSONObject(j));
                    if (!value.isBlank()) seen.add(SchoolReminder.tag(owner, value));
                }
                Set<String> before = sameOwner ? values.getStringSet(key, null) : null;
                if (before != null && !before.containsAll(seen)) changed.add(LABELS[i]);
                fingerprints.put(key, seen);
            } catch (Exception ignored) { /* A failed section keeps its last successful baseline. */ }
        }
        synchronized (SchoolUpdates.class) {
            if (Thread.currentThread().isInterrupted() || revision != values.getLong("revision", 0)) return;
            var edit = values.edit().putString("owner", owner);
            if (!sameOwner) for (String kind : KINDS) edit.remove("seen:" + kind);
            for (var row : fingerprints.entrySet()) edit.putStringSet(row.getKey(), row.getValue());
            edit.apply();
            if (!changed.isEmpty() && SchoolReminder.allowed(this)) notify(slot, changed);
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void notify(String slot, java.util.List<String> changed) {
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Aktualizacje dziennika", NotificationManager.IMPORTANCE_DEFAULT));
        var intent = PendingIntent.getActivity(this, jobId(slot), new Intent(this, MainActivity.class)
                .setAction(MainActivity.OPEN_UPDATES).putExtra(LoginActivity.SLOT, slot)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (!SchoolReminder.allowed(this)) return;
        manager.notify(slot, jobId(slot), new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Nowe informacje w dzienniku").setContentText(String.join(" · ", changed))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(intent).build());
    }
}
