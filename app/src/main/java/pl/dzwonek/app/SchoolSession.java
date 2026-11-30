package pl.dzwonek.app;

import android.content.Context;
import android.content.ContentResolver;
import android.net.Uri;
import android.content.SharedPreferences;
import android.webkit.CookieManager;

import org.json.JSONObject;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;

final class SchoolSession {
    record Event(String tag, String title, LocalDate date, LocalTime time, String subject) {}
    private final SharedPreferences preferences;
    private final OfflineStore offline;
    private final CredentialStore credentials;
    private final SynergiaClient client;
    private JSONObject snapshot;
    private boolean connected;
    private boolean fromDisk;
    final String slot;
    final CookieManager cookies;

    SchoolSession(Context context, String slot) {
        this.slot = slot;
        cookies = SchoolProfiles.cookies(slot);
        preferences = preferences(context, slot);
        offline = new OfflineStore(context, slot);
        credentials = new CredentialStore(context, slot);
        client = new SynergiaClient(cookies);
        connected = preferences.getBoolean("connected", false);
        if (connected && offlineEnabled()) {
            snapshot = offline.read();
            fromDisk = snapshot != null;
        }
    }

    private static SharedPreferences preferences(Context context, String slot) {
        return context.getSharedPreferences(SchoolProfiles.DEFAULT.equals(slot) ? "session" : "session-" + slot, Context.MODE_PRIVATE);
    }

    static boolean storedConnection(Context context, String slot) {
        return preferences(context, slot).getBoolean("connected", false);
    }

    synchronized boolean connected() { return connected; }
    private boolean offlineEnabled() { return preferences.getBoolean("offline", false); }

    synchronized JSONObject state() throws Exception {
        return new JSONObject().put("ok", true).put("connected", connected).put("offlineEnabled", offlineEnabled()).put("slot", slot)
                .put("fromDisk", fromDisk).put("data", snapshot == null ? JSONObject.NULL : new JSONObject(snapshot.toString()));
    }

    synchronized void signedIn() {
        snapshot = null;
        fromDisk = false;
        offline.erase();
        client.reset();
        connected = true;
        preferences.edit().putBoolean("connected", true).apply();
    }

    synchronized void signedOut() {
        connected = false;
        snapshot = null;
        fromDisk = false;
        client.reset();
        offline.erase();
        credentials.erase();
        preferences.edit().clear().apply();
    }

    synchronized JSONObject refresh() throws Exception {
        requireConnected();
        snapshot = withReauth(() -> client.dashboard(snapshot));
        fromDisk = false;
        if (offlineEnabled()) writeOrDisable();
        return state();
    }

    synchronized JSONObject week(String value) throws Exception {
        requireConnected();
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IOException("Invalid week");
        LocalDate start = LocalDate.parse(value);
        LocalDate today = LocalDate.now(SynergiaClient.POLAND);
        if (start.getDayOfWeek() != DayOfWeek.MONDAY || start.isBefore(today.minusYears(1))
                || start.isAfter(today.plusYears(1))) throw new IOException("Invalid week");
        if (snapshot == null) throw new SynergiaClient.SignInRequired();
        var response = withReauth(() -> client.week(start));
        if (!studentId().equals(response.getString("studentId"))) throw new SynergiaClient.SignInRequired();
        var days = response.getJSONObject("days");
        JSONObject saved = snapshot.optJSONObject("lessons");
        if (saved == null) {
            saved = new JSONObject();
            snapshot.put("lessons", saved);
        }
        var keys = days.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            saved.put(key, days.get(key));
        }
        if (offlineEnabled()) writeOrDisable();
        return new JSONObject().put("ok", true).put("days", days).put("offlineEnabled", offlineEnabled());
    }

    synchronized JSONObject mailbox(String folder, int page) throws Exception {
        requireConnected();
        return withReauth(() -> {
            client.verifyStudent(verifiedId());
            return client.mailbox(folder, page).put("ok", true);
        });
    }

    synchronized JSONObject message(String folder, String id) throws Exception {
        String student = verifiedId();
        JSONObject message = withReauth(() -> client.message(folder, id, student));
        var rows = snapshot.optJSONArray("mail");
        if ("inbox".equals(folder) && rows != null) for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (id.equals(SynergiaClient.value(row, "id"))) { row.put("unread", false); break; }
        }
        return message.put("ok", true);
    }

    synchronized java.util.List<SynergiaClient.Recipients> recipientGroups() throws Exception {
        return withReauth(() -> {
            client.verifyStudent(verifiedId());
            return client.recipientGroups();
        });
    }

    synchronized java.util.List<SynergiaClient.Recipient> recipients(String group) throws Exception {
        return withReauth(() -> {
            client.verifyStudent(verifiedId());
            return client.recipients(group);
        });
    }

    synchronized SynergiaClient.Recipient replyRecipient(String id, String name) throws Exception {
        return withReauth(() -> {
            client.verifyStudent(verifiedId());
            return client.replyRecipient(id, name);
        });
    }

    synchronized void send(String reply, java.util.List<SynergiaClient.Recipient> recipients, String title, String message)
            throws Exception {
        withReauth(() -> {
            client.send(verifiedId(), reply, recipients, title, message);
            return null;
        });
    }

    synchronized JSONObject module(String kind) throws Exception {
        return withReauth(() -> {
            client.verifyStudent(verifiedId());
            return new JSONObject().put("ok", true).put("items", client.schoolModule(kind));
        });
    }

    void download(String kind, String folder, String id, String file, ContentResolver resolver, Uri target) throws Exception {
        String link = null;
        synchronized (this) {
            client.verifyStudent(verifiedId());
            if ("mail".equals(kind)) {
                link = client.attachmentLink(folder, id, file);
            } else if (!"school".equals(kind) || id == null || !id.matches("[0-9]{1,18}")) {
                throw new SynergiaClient.SectionUnavailable();
            }
        }
        if ("mail".equals(kind)) SynergiaClient.downloadSandbox(cookies, link, resolver, target);
        else client.schoolFile(id, resolver, target);
    }

    private String verifiedId() throws SynergiaClient.SignInRequired {
        requireConnected();
        if (snapshot == null || studentId().isBlank()) throw new SynergiaClient.SignInRequired();
        return studentId();
    }

    synchronized Event event(String id) throws Exception {
        requireConnected();
        if (snapshot == null || id == null || id.length() > 150 || id.length() < 3) throw new SynergiaClient.SectionUnavailable();
        String owner = SchoolProfiles.DEFAULT.equals(slot) ? studentId() : slot + ":" + studentId();
        if (id.matches("l-\\d{4}-\\d{2}-\\d{2}-[0-9]{1,2}")) {
            String date = id.substring(2, 12);
            int index = Integer.parseInt(id.substring(13));
            var days = snapshot.optJSONObject("lessons");
            var lessons = days == null ? null : days.optJSONArray(date);
            JSONObject row = lessons == null ? null : lessons.optJSONObject(index);
            if (row == null) throw new SynergiaClient.SectionUnavailable();
            String time = SynergiaClient.value(row, "from");
            return new Event(SchoolReminder.tag(owner, id), SynergiaClient.value(row, "name"), LocalDate.parse(date),
                    time.isEmpty() ? null : LocalTime.parse(time), "");
        }
        var items = snapshot.optJSONArray(id.startsWith("h-") ? "homework" : "events");
        if (items != null) for (int i = 0; i < items.length(); i++) {
            JSONObject row = items.optJSONObject(i);
            if (!id.equals(SynergiaClient.value(row, "id"))) continue;
            String time = SynergiaClient.value(row, "time");
            String title = SynergiaClient.value(row, "title");
            return new Event(SchoolReminder.tag(owner, id), title.isEmpty() ? "Termin szkolny" : title,
                    LocalDate.parse(SynergiaClient.value(row, "date")), time.isEmpty() ? null : LocalTime.parse(time),
                    SynergiaClient.value(row, "subject"));
        }
        throw new SynergiaClient.SectionUnavailable();
    }

    private String studentId() {
        return SynergiaClient.value(snapshot.optJSONObject("student"), "id");
    }

    synchronized JSONObject setOffline(boolean enabled) throws Exception {
        requireConnected();
        if (enabled && snapshot != null) offline.write(snapshot);
        if (!enabled) offline.erase();
        preferences.edit().putBoolean("offline", enabled).apply();
        return state();
    }

    private void writeOrDisable() {
        try {
            offline.write(snapshot);
        } catch (Exception ignored) {
            offline.erase();
            preferences.edit().putBoolean("offline", false).apply();
        }
    }

    @FunctionalInterface private interface CheckedCall<T> { T run() throws Exception; }

    private <T> T withReauth(CheckedCall<T> action) throws Exception {
        try {
            return action.run();
        } catch (SynergiaClient.SignInRequired expired) {
            var saved = credentials.read();
            if (saved == null) throw expired;
            try {
                client.signIn(saved.login(), saved.password());
            } catch (SynergiaClient.LoginRejected | SynergiaClient.WebLoginRequired rejected) {
                throw expired;
            }
            return action.run();
        }
    }

    private void requireConnected() throws SynergiaClient.SignInRequired {
        if (!connected) throw new SynergiaClient.SignInRequired();
    }
}
