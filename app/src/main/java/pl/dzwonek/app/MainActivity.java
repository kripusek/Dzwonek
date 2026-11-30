package pl.dzwonek.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.view.WindowInsets;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOME = "https://" + HOST + "/index.html";
    private static final int LOGIN = 41;
    private static final int REMIND_PERMISSION = 42;
    private static final int SAVE_CALENDAR = 43;
    private static final int SAVE_ATTACHMENT = 45;
    private static final int UPDATE_PERMISSION = 44;
    static final String OPEN_UPDATES = "pl.dzwonek.app.OPEN_UPDATES";
    private final java.util.concurrent.ExecutorService actions = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService files = Executors.newSingleThreadExecutor();
    private WebView browser;
    private volatile SchoolSession session;
    private SchoolProfiles profiles;
    private String pendingReminder;
    private long pendingTime;
    private boolean jumpToEvents;
    private byte[] pendingCalendar;
    private String[] attachment;
    private boolean[] pendingUpdates;
    private boolean signingOut;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        profiles = new SchoolProfiles(this);
        session = new SchoolSession(this, profiles.active());
        jumpToEvents = "pl.dzwonek.app.OPEN_EVENTS".equals(getIntent().getAction());
        if (state != null) {
            pendingCalendar = state.getByteArray("pending-calendar");
            attachment = state.getStringArray("pending-attachment");
        }
        WebView.setWebContentsDebuggingEnabled(false);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(247, 246, 240));
        setupInsets(root);
        browser = new WebView(this);
        browser.setBackgroundColor(Color.rgb(247, 246, 240));
        browser.getSettings().setJavaScriptEnabled(true);
        browser.getSettings().setDomStorageEnabled(true);
        browser.getSettings().setAllowFileAccess(false);
        browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        browser.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (!local(url) || !"GET".equals(request.getMethod())) return missing();
                String path = url.getPath();
                if (path == null) return missing();
                if (path.startsWith("/api/") && !request.isForMainFrame()) return api(url);
                return asset(path);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (!request.isForMainFrame() || !local(url)) return true;
                switch (String.valueOf(url.getPath())) {
                    case "/action/login" -> login(session.slot);
                    case "/action/add-profile" -> {
                        String slot = profiles.free();
                        if (slot != null) login(slot);
                    }
                    case "/action/profile" -> switchProfile(url.getQueryParameter("id"));
                    case "/action/messages" -> openPortal("messages");
                    case "/action/compose" -> compose(null, "", "");
                    case "/action/reply" -> compose(url.getQueryParameter("id"), url.getQueryParameter("title"), url.getQueryParameter("sender"));
                    case "/action/file" -> chooseAttachment(url);
                    case "/action/homework-file" -> {
                        String id = url.getQueryParameter("id");
                        if (id != null && id.matches("[0-9]{1,18}")) openPortal("homework-file:" + id);
                    }
                    case "/action/portal" -> openPortal(url.getQueryParameter("part"));
                    case "/action/external" -> openExternal(url.getQueryParameter("url"));
                    case "/action/logout" -> signOut();
                    case "/action/updates" -> updateSettings();
                    case "/action/reminder" -> withEvent(url, MainActivity.this::reminder);
                    case "/action/content-reminder" -> remindAboutContent(url);
                    case "/action/calendar" -> withEvent(url, MainActivity.this::calendar);
                    case "/action/ics" -> withEvent(url, MainActivity.this::chooseCalendarFile);
                    case "/index.html" -> { return false; }
                }
                return true;
            }

            @Override public void onPageFinished(WebView view, String url) {
                updateSystemTheme();
                openEventsIfNeeded();
            }
        });
        root.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        browser.loadUrl(HOME);
    }

    private WebResourceResponse api(Uri url) {
        var session = this.session;
        try {
            return payload(switch (String.valueOf(url.getPath())) {
                case "/api/state" -> session.state().put("profiles", profiles.state());
                case "/api/refresh" -> session.refresh();
                case "/api/week" -> session.week(url.getQueryParameter("start"));
                case "/api/message" -> session.message(url.getQueryParameter("folder"), url.getQueryParameter("id"));
                case "/api/mailbox" -> session.mailbox(url.getQueryParameter("folder"), Integer.parseInt(url.getQueryParameter("page")));
                case "/api/module" -> session.module(url.getQueryParameter("kind"));
                case "/api/offline" -> session.setOffline("1".equals(url.getQueryParameter("enabled")));
                case "/api/cancel-personal" -> {
                    SchoolReminder.cancel(this, personalTag(url));
                    yield new JSONObject().put("ok", true);
                }
                default -> error("missing");
            });
        } catch (SynergiaClient.SignInRequired error) {
            return payload(error("login"));
        } catch (SynergiaClient.SectionUnavailable error) {
            return payload(error("unavailable"));
        } catch (Exception error) {
            return payload(error("network"));
        }
    }

    static void setupInsets(FrameLayout root) {
        if (Build.VERSION.SDK_INT < 35) return;
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            var ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsets.CONSUMED;
        });
    }

    private void openExternal(String raw) {
        if (raw == null || raw.isBlank()) return;
        Uri target = Uri.parse(raw);
        String scheme = target.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return;
        if (target.getHost() == null || target.getUserInfo() != null) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, target)); }
        catch (ActivityNotFoundException ignored) { toast("Brak przeglądarki do otwarcia linku."); }
    }

    private void openPortal(String section) {
        if (!session.connected()) return;
        String part = section == null ? "" : section;
        if ("go".equals(part) || "official".equals(part)) {
            boolean official = "official".equals(part);
            Uri address = Uri.parse(official ? "https://play.google.com/store/apps/details?id=pl.librus.synergiaDru2"
                    : "https://librusgo.pl/login");
            try {
                if (official) {
                    var launch = getPackageManager().getLaunchIntentForPackage("pl.librus.synergiaDru2");
                    if (launch != null) { startActivity(launch); return; }
                }
                startActivity(new Intent(Intent.ACTION_VIEW, address));
            } catch (ActivityNotFoundException ignored) { toast("Brak aplikacji do otwarcia tego modułu."); }
            return;
        }
        startActivity(new Intent(this, LoginActivity.class).putExtra(LoginActivity.SECTION, part).putExtra(LoginActivity.SLOT, session.slot));
    }

    private void compose(String id, String title, String sender) {
        var current = session;
        if (signingOut || !current.connected() || id != null && !id.matches("[0-9]{1,15}")) return;
        new MailComposer(this, current, actions, () -> !isDestroyed() && session == current && !signingOut,
                () -> browser.evaluateJavascript("window.onMessageSent && window.onMessageSent()", null))
                .open(id, title == null ? "" : title.substring(0, Math.min(title.length(), 210)),
                        sender == null ? "Nadawca wiadomości" : sender.substring(0, Math.min(sender.length(), 180)));
    }

    private void chooseAttachment(Uri url) {
        if (signingOut || !session.connected() || attachment != null) return;
        String name = url.getQueryParameter("name");
        if (name == null || name.isBlank()) name = "Załącznik";
        name = name.substring(0, Math.min(name.length(), 140)).replaceAll("[\\p{Cntrl}\\\\/]", "_");
        attachment = new String[]{session.slot, url.getQueryParameter("kind"), url.getQueryParameter("folder"),
                url.getQueryParameter("id"), url.getQueryParameter("file")};
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name), SAVE_ATTACHMENT);
        } catch (ActivityNotFoundException error) {
            attachment = null;
            toast("Brak aplikacji do zapisywania plików.");
        }
    }

    private void saveAttachment(Uri target) {
        String[] saving = attachment;
        attachment = null;
        var current = session;
        if (target == null || saving == null || saving.length != 5 || !current.slot.equals(saving[0]) || signingOut) return;
        toast("Pobieram załącznik…");
        files.execute(() -> {
            String result;
            try {
                current.download(saving[1], saving[2], saving[3], saving[4], getContentResolver(), target);
                result = "Zapisano załącznik.";
            } catch (Exception ignored) {
                result = "Załącznik jest niedostępny. Spróbuj otworzyć go w Librusie.";
            }
            String message = result;
            runOnUiThread(() -> { if (!isDestroyed()) toast(message); });
        });
    }

    private void login(String slot) {
        startActivityForResult(new Intent(this, LoginActivity.class).putExtra(LoginActivity.SLOT, slot), LOGIN);
    }

    private void switchProfile(String slot) {
        if (signingOut || !profiles.has(slot) || session.slot.equals(slot)) return;
        var next = new SchoolSession(this, slot);
        profiles.activate(slot, null);
        session = next;
        browser.evaluateJavascript("window.onSchoolSignIn()", null);
    }

    private void signOut() {
        new AlertDialog.Builder(this).setTitle("Odłączyć konto?")
                .setMessage("Usunie to sesję Librusa i dane offline z Dzwonka.")
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Odłącz", (dialog, choice) -> {
                    if (signingOut) return;
                    signingOut = true;
                    var old = session;
                    SchoolUpdates.disable(this, old.slot);
                    actions.execute(() -> {
                        old.signedOut();
                        SchoolReminder.cancelProfile(this, old.slot);
                        runOnUiThread(() -> old.cookies.removeAllCookies(removed -> {
                            old.cookies.flush();
                            SchoolProfiles.clearPortalStorage(old.slot);
                            profiles.forget(old.slot);
                            signingOut = false;
                            if (isDestroyed()) return;
                            if (session == old && SchoolProfiles.extra(old.slot)) session = new SchoolSession(this, SchoolProfiles.DEFAULT);
                            browser.evaluateJavascript("window.onSchoolSignOut(" + JSONObject.quote(old.slot) + ")", null);
                        }));
                    });
                }).show();
    }

    @Override protected void onResume() {
        super.onResume();
        updateSystemTheme();
        if (browser != null) browser.evaluateJavascript("window.onDiaryResume && window.onDiaryResume()", null);
    }

    private void updateSystemTheme() {
        int mode = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        if (browser != null) browser.evaluateJavascript("window.onSystemTheme && window.onSystemTheme("
                + (mode == android.content.res.Configuration.UI_MODE_NIGHT_YES) + ")", null);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (OPEN_UPDATES.equals(intent.getAction())) {
            // Always preserve the profile currently visible unless the user switches in Konto.
            browser.evaluateJavascript("window.onDiaryResume && window.onDiaryResume()", null);
        }
        if ("pl.dzwonek.app.OPEN_EVENTS".equals(intent.getAction())) {
            jumpToEvents = true;
            openEventsIfNeeded();
        }
    }

    private void openEventsIfNeeded() {
        if (!jumpToEvents || browser == null) return;
        browser.evaluateJavascript("Boolean(window.openSchoolEvents && window.openSchoolEvents())",
                opened -> { if ("true".equals(opened)) jumpToEvents = false; });
    }

    private String personalTag(Uri uri) throws IOException {
        String id = uri.getQueryParameter("id");
        String profile = uri.getQueryParameter("profile");
        if (id == null || !id.matches("p-[a-f0-9]{24}") || profile == null || profile.length() > 100) {
            throw new IOException("Invalid personal event");
        }
        return SchoolReminder.tag("personal:" + profile, id);
    }

    private SchoolSession.Event personalEvent(Uri uri) throws IOException {
        String date = uri.getQueryParameter("date");
        String time = uri.getQueryParameter("time");
        String title = uri.getQueryParameter("title");
        if (title == null || title.isBlank() || title.length() > 140 || date == null
                || !date.matches("(19|20|21)\\d{2}-\\d{2}-\\d{2}") || time == null
                || !(time.isEmpty() || time.matches("\\d{2}:\\d{2}"))) throw new IOException("Invalid personal event details");
        return new SchoolSession.Event(personalTag(uri), title, java.time.LocalDate.parse(date),
                time.isEmpty() ? null : java.time.LocalTime.parse(time), "");
    }

    private void withEvent(Uri uri, java.util.function.Consumer<SchoolSession.Event> action) {
        var current = session;
        actions.execute(() -> {
            try {
                String id = uri.getQueryParameter("id");
                var event = id != null && id.startsWith("p-") ? personalEvent(uri) : current.event(id);
                runOnUiThread(() -> { if (!isDestroyed() && session == current) action.accept(event); });
            } catch (Exception ignored) {
                runOnUiThread(() -> { if (!isDestroyed()) toast("Ten termin jest niedostępny."); });
            }
        });
    }

    private void remindAboutContent(Uri uri) {
        if (!session.connected()) return;
        String kind = uri.getQueryParameter("kind");
        String id = uri.getQueryParameter("id");
        if (!("mail".equals(kind) || "notice".equals(kind)) || id == null || !id.matches("[a-zA-Z0-9_-]{1,120}")) return;
        var event = new SchoolSession.Event(SchoolReminder.tag(session.slot + ":" + kind, id),
                "Informacja szkolna", java.time.LocalDate.now(SynergiaClient.POLAND), null, "");
        if (!SchoolReminder.active(this, event.tag())) { customReminder(event); return; }
        new AlertDialog.Builder(this).setTitle("Przypomnienie")
                .setItems(new String[]{"Zmień datę i godzinę", "Usuń przypomnienie"}, (dialog, index) -> {
                    if (index == 0) customReminder(event);
                    else { SchoolReminder.cancel(this, event.tag()); toast("Usunięto przypomnienie."); }
                }).setNegativeButton("Anuluj", null).show();
    }

    private void calendar(SchoolSession.Event event) {
        boolean allDay = event.time() == null;
        long begin = allDay ? event.date().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                : event.date().atTime(event.time()).atZone(SynergiaClient.POLAND).toInstant().toEpochMilli();
        long end = begin + (allDay ? 86_400_000 : 45 * 60_000);
        var add = new Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, event.title())
                .putExtra(CalendarContract.Events.DESCRIPTION, event.subject())
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end);
        try { startActivity(add); }
        catch (ActivityNotFoundException ignored) { chooseCalendarFile(event); }
    }

    private void chooseCalendarFile(SchoolSession.Event event) {
        pendingCalendar = CalendarFile.create(event);
        var create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/calendar").putExtra(Intent.EXTRA_TITLE, "Dzwonek-" + event.date() + ".ics");
        try { startActivityForResult(create, SAVE_CALENDAR); }
        catch (ActivityNotFoundException ignored) {
            pendingCalendar = null;
            toast("Android nie udostępnił zapisu pliku.");
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (pendingCalendar != null) state.putByteArray("pending-calendar", pendingCalendar);
        if (attachment != null) state.putStringArray("pending-attachment", attachment);
        super.onSaveInstanceState(state);
    }

    private void reminder(SchoolSession.Event event) {
        var labels = new java.util.ArrayList<String>();
        var times = new java.util.ArrayList<Long>();
        long now = System.currentTimeMillis();
        addReminderTime(labels, times, "Dzień wcześniej o 18:00", SchoolReminder.when(event.date(), event.time(), true), now);
        addReminderTime(labels, times, event.time() == null ? "W dniu terminu o 07:00" : "Godzinę wcześniej",
                SchoolReminder.when(event.date(), event.time(), false), now);
        if (SchoolReminder.active(this, event.tag())) { labels.add("Usuń przypomnienie"); times.add(0L); }
        labels.add("Wybierz datę i godzinę");
        times.add(-1L);
        new AlertDialog.Builder(this).setTitle("Przypomnienie")
                .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                    long at = times.get(index);
                    if (at == -1) {
                        customReminder(event);
                    } else if (at == 0) {
                        SchoolReminder.cancel(this, event.tag());
                        toast("Usunięto przypomnienie.");
                    } else requestReminder(event.tag(), at);
                }).setNegativeButton("Anuluj", null).show();
    }

    private void customReminder(SchoolSession.Event event) {
        var now = java.time.ZonedDateTime.now(SynergiaClient.POLAND);
        new android.app.DatePickerDialog(this, (picker, year, month, date) ->
                new android.app.TimePickerDialog(this, (clock, hour, minute) -> {
                    long at = java.time.LocalDate.of(year, month + 1, date).atTime(hour, minute)
                            .atZone(SynergiaClient.POLAND).toInstant().toEpochMilli();
                    if (at <= System.currentTimeMillis()) toast("Wybierz przyszłą datę i godzinę.");
                    else requestReminder(event.tag(), at);
                }, now.getHour(), now.getMinute(), true).show(), now.getYear(), now.getMonthValue() - 1, now.getDayOfMonth()).show();
    }

    private void requestReminder(String tag, long at) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(SchoolReminder.PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            pendingReminder = tag;
            pendingTime = at;
            requestPermissions(new String[]{SchoolReminder.PERMISSION}, REMIND_PERMISSION);
        } else schedule(tag, at);
    }

    private void updateSettings() {
        if (!session.connected()) return;
        String slot = session.slot;
        boolean[] selected = SchoolUpdates.settings(this, slot);
        var labels = java.util.Arrays.copyOf(SchoolUpdates.LABELS, selected.length);
        labels[labels.length - 1] = "Cisza dla aktualizacji od 22:00 do 07:00";
        new AlertDialog.Builder(this).setTitle("Aktualizacje dziennika")
                .setMultiChoiceItems(labels, selected, (dialog, index, checked) -> selected[index] = checked)
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Zapisz", (dialog, which) -> {
                    if (!session.slot.equals(slot)) return;
                    boolean any = false;
                    for (int i = 0; i < SchoolUpdates.KINDS.length; i++) any |= selected[i];
                    if (any && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(SchoolReminder.PERMISSION) != PackageManager.PERMISSION_GRANTED) {
                        pendingUpdates = selected;
                        requestPermissions(new String[]{SchoolReminder.PERMISSION}, UPDATE_PERMISSION);
                    } else configureUpdates(selected, any);
                }).show();
    }

    private void configureUpdates(boolean[] selected, boolean active) {
        if (active && !SchoolReminder.allowed(this)) { toast("Włącz powiadomienia Dzwonka w ustawieniach Androida."); return; }
        if (!SchoolUpdates.configure(this, session.slot, selected)) { toast("Nie udało się zaplanować aktualizacji."); return; }
        toast(active ? "Włączono okresowe sprawdzanie dziennika." : "Wyłączono okresowe sprawdzanie dziennika.");
    }

    private void addReminderTime(java.util.List<String> labels, java.util.List<Long> times, String label, long at, long now) {
        if (at <= now) return;
        labels.add(label);
        times.add(at);
    }

    private void schedule(String tag, long at) {
        if (!SchoolReminder.allowed(this)) { toast("Włącz powiadomienia Dzwonka w ustawieniach Androida."); return; }
        try {
            SchoolReminder.schedule(this, tag, at, session.slot);
            toast("Ustawiono przypomnienie.");
        } catch (RuntimeException error) {
            toast("Nie udało się ustawić przypomnienia.");
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == UPDATE_PERMISSION && pendingUpdates != null) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) configureUpdates(pendingUpdates, true);
            else toast("Powiadomienia Dzwonka są wyłączone.");
            pendingUpdates = null;
            return;
        }
        if (request != REMIND_PERMISSION || pendingReminder == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) schedule(pendingReminder, pendingTime);
        else toast("Powiadomienia Dzwonka są wyłączone.");
        pendingReminder = null;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SAVE_ATTACHMENT) {
            saveAttachment(result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        if (request == SAVE_CALENDAR) {
            byte[] content = pendingCalendar;
            pendingCalendar = null;
            if (result == RESULT_OK && data != null && data.getData() != null && content != null) {
                Uri uri = data.getData();
                actions.execute(() -> {
                    String message;
                    try (var output = getContentResolver().openOutputStream(uri)) {
                        if (output == null) throw new IOException("No document stream");
                        output.write(content);
                        message = "Zapisano plik kalendarza.";
                    } catch (IOException | RuntimeException error) {
                        message = "Nie udało się zapisać pliku kalendarza.";
                    }
                    String resultMessage = message;
                    runOnUiThread(() -> { if (!isDestroyed()) toast(resultMessage); });
                });
            }
            return;
        }
        if (request != LOGIN || result != RESULT_OK || data == null) return;
        String slot = data.getStringExtra(LoginActivity.SLOT);
        if (!profiles.has(slot) && (!SchoolProfiles.extra(slot) || !slot.equals(profiles.free()))) return;
        var next = session.slot.equals(slot) ? session : new SchoolSession(this, slot);
        actions.execute(() -> {
            next.signedIn();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                profiles.activate(slot, data.getStringExtra(LoginActivity.LABEL));
                session = next;
                browser.evaluateJavascript("window.onSchoolSignIn()", null);
            });
        });
    }

    private boolean local(Uri uri) {
        return "https".equals(uri.getScheme()) && HOST.equals(uri.getHost()) && uri.getPort() == -1
                && uri.getUserInfo() == null;
    }

    private WebResourceResponse asset(String path) {
        String type = switch (path) {
            case "/index.html" -> "text/html";
            case "/style.css" -> "text/css";
            case "/app.js", "/demo.js" -> "text/javascript";
            default -> "";
        };
        if (type.isEmpty()) return missing();
        try {
            return new WebResourceResponse(type, "UTF-8", getAssets().open(path.substring(1)));
        } catch (IOException error) {
            return missing();
        }
    }

    private static WebResourceResponse payload(JSONObject state) {
        return new WebResourceResponse("application/json", "UTF-8", 200, "OK", Collections.singletonMap("Cache-Control", "no-store"),
                new ByteArrayInputStream(state.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static WebResourceResponse missing() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", Collections.emptyMap(),
                new ByteArrayInputStream(new byte[0]));
    }

    private static JSONObject error(String code) {
        try { return new JSONObject().put("ok", false).put("error", code); }
        catch (JSONException ignored) { return new JSONObject(); }
    }

    @Override public void onBackPressed() {
        browser.evaluateJavascript("window.handleAppBack && window.handleAppBack()", handled -> {
            if (!"true".equals(handled) && !isDestroyed()) super.onBackPressed();
        });
    }

    @Override protected void onDestroy() {
        files.shutdownNow();
        actions.shutdownNow();
        if (browser != null) {
            ((FrameLayout) browser.getParent()).removeView(browser);
            browser.destroy();
        }
        super.onDestroy();
    }
}
