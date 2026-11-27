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
import android.view.WindowManager;
import android.webkit.CookieManager;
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
    private final java.util.concurrent.ExecutorService actions = Executors.newSingleThreadExecutor();
    private WebView browser;
    private SchoolSession session;
    private String pendingReminder;
    private long pendingTime;
    private boolean jumpToEvents;
    private byte[] pendingCalendar;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        session = new SchoolSession(this);
        jumpToEvents = "pl.dzwonek.app.OPEN_EVENTS".equals(getIntent().getAction());
        if (state != null) pendingCalendar = state.getByteArray("pending-calendar");
        protectSchoolView();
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
                    case "/action/login" -> startActivityForResult(new Intent(MainActivity.this, LoginActivity.class), LOGIN);
                    case "/action/messages" -> startActivity(new Intent(MainActivity.this, LoginActivity.class)
                            .putExtra(LoginActivity.MESSAGES_ONLY, true));
                    case "/action/logout" -> signOut();
                    case "/action/reminder" -> withEvent(url.getQueryParameter("id"), MainActivity.this::reminder);
                    case "/action/calendar" -> withEvent(url.getQueryParameter("id"), MainActivity.this::calendar);
                    case "/action/ics" -> withEvent(url.getQueryParameter("id"), MainActivity.this::chooseCalendarFile);
                    case "/index.html" -> { return false; }
                }
                return true;
            }

            @Override public void onPageFinished(WebView view, String url) { openEventsIfNeeded(); }
        });
        root.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        browser.loadUrl(HOME);
    }

    private WebResourceResponse api(Uri url) {
        try {
            return payload(switch (String.valueOf(url.getPath())) {
                case "/api/state" -> session.state();
                case "/api/refresh" -> session.refresh();
                case "/api/week" -> session.week(url.getQueryParameter("start"));
                case "/api/message" -> session.message(url.getQueryParameter("id"));
                case "/api/offline" -> session.setOffline("1".equals(url.getQueryParameter("enabled")));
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

    private void protectSchoolView() {
        if (session.connected()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void signOut() {
        new AlertDialog.Builder(this).setTitle("Odłączyć konto?")
                .setMessage("Usunie to sesję Librusa i dane offline z Dzwonka.")
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Odłącz", (dialog, choice) -> actions.execute(() -> {
                    session.signedOut();
                    SchoolReminder.cancelAll(this);
                    runOnUiThread(() -> CookieManager.getInstance().removeAllCookies(removed -> {
                        CookieManager.getInstance().flush();
                        if (isDestroyed()) return;
                        protectSchoolView();
                        browser.evaluateJavascript("window.onSchoolSignOut()", null);
                    }));
                })).show();
    }

    @Override protected void onResume() {
        super.onResume();
        if (browser != null) browser.evaluateJavascript("window.onDiaryResume && window.onDiaryResume()", null);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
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

    private void withEvent(String id, java.util.function.Consumer<SchoolSession.Event> action) {
        actions.execute(() -> {
            try {
                var event = session.event(id);
                runOnUiThread(() -> { if (!isDestroyed()) action.accept(event); });
            } catch (Exception ignored) {
                runOnUiThread(() -> { if (!isDestroyed()) toast("Ten termin jest niedostępny."); });
            }
        });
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
        if (times.isEmpty()) { toast("Nie ma już przyszłego terminu przypomnienia."); return; }
        new AlertDialog.Builder(this).setTitle("Przypomnienie")
                .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                    long at = times.get(index);
                    if (at == 0) {
                        SchoolReminder.cancel(this, event.tag());
                        toast("Usunięto przypomnienie.");
                    } else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(SchoolReminder.PERMISSION) != PackageManager.PERMISSION_GRANTED) {
                        pendingReminder = event.tag();
                        pendingTime = at;
                        requestPermissions(new String[]{SchoolReminder.PERMISSION}, REMIND_PERMISSION);
                    } else {
                        schedule(event.tag(), at);
                    }
                }).setNegativeButton("Anuluj", null).show();
    }

    private void addReminderTime(java.util.List<String> labels, java.util.List<Long> times, String label, long at, long now) {
        if (at <= now) return;
        labels.add(label);
        times.add(at);
    }

    private void schedule(String tag, long at) {
        if (!SchoolReminder.allowed(this)) { toast("Włącz powiadomienia Dzwonka w ustawieniach Androida."); return; }
        try {
            SchoolReminder.schedule(this, tag, at);
            toast("Ustawiono przypomnienie.");
        } catch (RuntimeException error) {
            toast("Nie udało się ustawić przypomnienia.");
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REMIND_PERMISSION || pendingReminder == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) schedule(pendingReminder, pendingTime);
        else toast("Powiadomienia Dzwonka są wyłączone.");
        pendingReminder = null;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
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
        if (request != LOGIN || result != RESULT_OK) return;
        actions.execute(() -> {
            session.signedIn();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                protectSchoolView();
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
        actions.shutdownNow();
        if (browser != null) {
            ((FrameLayout) browser.getParent()).removeView(browser);
            browser.destroy();
        }
        super.onDestroy();
    }
}
