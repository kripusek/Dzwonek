package pl.dzwonek.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.Executors;

public final class LoginActivity extends Activity {
    static final String SECTION = "section";
    static final String SLOT = "slot";
    static final String LABEL = "label";
    private static final int PICK_FILE = 61;
    private static final int SAVE_FILE = 62;
    private boolean checking;
    private boolean portal;
    private boolean openedForm;
    private WebView web;
    private TextView status;
    private Button verify;
    private Button submit;
    private EditText loginField;
    private EditText passwordField;
    private FrameLayout root;
    private ValueCallback<Uri[]> fileSelection;
    private String downloadUrl;
    private String slot;
    private CookieManager cookies;
    private final java.util.concurrent.ExecutorService network = Executors.newSingleThreadExecutor();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        slot = getIntent().getStringExtra(SLOT);
        if (!SchoolProfiles.extra(slot)) slot = SchoolProfiles.DEFAULT;
        cookies = SchoolProfiles.cookies(slot);
        String section = getIntent().getStringExtra(SECTION);
        portal = section != null;
        if (state != null) downloadUrl = state.getString("download");

        root = new FrameLayout(this);
        MainActivity.setupInsets(root);
        if (portal) showPortal(section);
        else showNativeLogin();
        setContentView(root);
    }

    private void showNativeLogin() {
        var scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(247, 246, 240));
        scroll.setFillViewport(true);

        var card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22), dp(24), dp(22), dp(24));

        var back = button("Wróć", this::finish);
        var backParams = new LinearLayout.LayoutParams(-2, -2);
        backParams.bottomMargin = dp(18);
        card.addView(back, backParams);

        var title = new TextView(this);
        title.setText("Zaloguj się do dziennika");
        title.setTextSize(24);
        title.setTextColor(Color.rgb(25, 36, 28));
        card.addView(title);

        var subtitle = new TextView(this);
        subtitle.setText("Wpisz login i hasło do konta Librus Synergia. Konto zostanie bezpiecznie zapisane na urządzeniu.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(86, 98, 89));
        subtitle.setPadding(0, dp(8), 0, dp(20));
        card.addView(subtitle);

        loginField = inputField("Login", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        loginField.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        var saved = new CredentialStore(this, slot).read();
        if (saved != null) loginField.setText(saved.login());
        card.addView(loginField, fieldParams(dp(12)));

        passwordField = inputField("Hasło", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordField.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        passwordField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        passwordField.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) { signInNative(); return true; }
            return false;
        });
        card.addView(passwordField, fieldParams(dp(8)));

        var showPassword = new CheckBox(this);
        showPassword.setText("Pokaż hasło");
        showPassword.setTextColor(Color.rgb(86, 98, 89));
        showPassword.setOnCheckedChangeListener((buttonView, checked) -> {
            int cursor = passwordField.getSelectionEnd();
            passwordField.setInputType(InputType.TYPE_CLASS_TEXT | (checked
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            if (cursor >= 0) passwordField.setSelection(cursor);
        });
        card.addView(showPassword, fieldParams(dp(10)));

        status = new TextView(this);
        status.setTextColor(Color.rgb(165, 42, 42));
        status.setTextSize(14);
        status.setPadding(0, 0, 0, dp(12));
        card.addView(status);

        submit = new Button(this);
        submit.setAllCaps(false);
        submit.setText("Zaloguj się");
        submit.setTextSize(16);
        submit.setTextColor(Color.WHITE);
        var bg = new GradientDrawable();
        bg.setColor(Color.rgb(47, 111, 78));
        bg.setCornerRadius(dp(12));
        submit.setBackground(bg);
        submit.setPadding(dp(16), dp(12), dp(16), dp(12));
        submit.setOnClickListener(view -> signInNative());
        card.addView(submit, new LinearLayout.LayoutParams(-1, -2));

        var webFallback = button("Zaloguj przez stronę Librusa", () -> showPortal(null));
        var fallbackParams = new LinearLayout.LayoutParams(-2, -2);
        fallbackParams.topMargin = dp(16);
        card.addView(webFallback, fallbackParams);

        scroll.addView(card, new FrameLayout.LayoutParams(-1, -2));
        root.removeAllViews();
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    private EditText inputField(String hint, int inputType) {
        var field = new EditText(this);
        field.setHint(hint);
        field.setInputType(inputType);
        field.setSingleLine(true);
        field.setTextColor(Color.rgb(25, 36, 28));
        field.setHintTextColor(Color.rgb(122, 132, 125));
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        var box = new GradientDrawable();
        box.setColor(Color.WHITE);
        box.setStroke(dp(1), Color.rgb(206, 212, 204));
        box.setCornerRadius(dp(12));
        field.setBackground(box);
        return field;
    }

    private LinearLayout.LayoutParams fieldParams(int bottomMargin) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = bottomMargin;
        return params;
    }

    private void signInNative() {
        if (checking || isFinishing() || isDestroyed()) return;
        String login = loginField.getText().toString().trim();
        String password = passwordField.getText().toString();
        if (login.isEmpty() || password.isEmpty()) {
            status.setTextColor(Color.rgb(165, 42, 42));
            status.setText("Podaj login i hasło.");
            return;
        }
        checking = true;
        submit.setEnabled(false);
        status.setTextColor(Color.rgb(41, 58, 44));
        status.setText("Loguję do dziennika…");
        network.execute(() -> {
            org.json.JSONObject verified = null;
            String errorMessage = null;
            boolean needWeb = false;
            try {
                verified = new SynergiaClient(cookies).signIn(login, password);
                new CredentialStore(this, slot).write(login, password);
            } catch (SynergiaClient.LoginRejected rejected) {
                errorMessage = rejected.getMessage();
            } catch (SynergiaClient.WebLoginRequired webNeeded) {
                needWeb = true;
            } catch (Exception error) {
                android.util.Log.w("DzwonekLogin", "Native sign-in failed", error);
                errorMessage = "Nie udało się połączyć z Librusem. Spróbuj ponownie.";
            }
            var identity = verified;
            String error = errorMessage;
            boolean openWeb = needWeb;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                checking = false;
                submit.setEnabled(true);
                if (identity != null) {
                    setResult(RESULT_OK, new Intent().putExtra(SLOT, slot).putExtra(LABEL, identity.optString("name")));
                    finish();
                } else if (openWeb) {
                    showPortal(null);
                    if (status != null) status.setText("Librus wymaga dodatkowego potwierdzenia na stronie.");
                } else {
                    status.setTextColor(Color.rgb(165, 42, 42));
                    status.setText(error);
                }
            });
        });
    }

    private void showPortal(String section) {
        boolean isPortalSection = section != null;
        String home = section == null ? SynergiaClient.PORTAL : switch (section) {
            case "messages" -> SynergiaClient.WEB_MESSAGES;
            case "account" -> "https://konto.librus.pl/";
            case "excuses" -> "https://" + SynergiaClient.SYNERGIA + "/eusprawiedliwienia";
            case "topics" -> "https://" + SynergiaClient.SYNERGIA + "/zrealizowane_lekcje";
            default -> "https://" + SynergiaClient.SYNERGIA + (section.matches("homework-file:[0-9]{1,18}")
                    ? "/homework/downloadFile/" + section.substring("homework-file:".length()) : "/rodzic/index");
        };
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(247, 246, 240));
        root.removeAllViews();
        root.addView(layout, new FrameLayout.LayoutParams(-1, -1));

        var bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(8), 0);
        bar.addView(button("Wróć", this::finish));
        if (!isPortalSection) bar.addView(button("Formularz", this::openForm));
        verify = button(isPortalSection ? "Przeładuj" : "Sprawdź logowanie",
                () -> { if (isPortalSection) web.reload(); else confirmSession(); });
        bar.addView(verify);
        layout.addView(bar);
        status = new TextView(this);
        status.setPadding(dp(15), dp(2), dp(15), dp(10));
        status.setTextColor(Color.rgb(41, 58, 44));
        status.setText(isPortalSection ? "Oficjalny serwis Librus" : "Wpisz login i hasło do Synergii na stronie Librusa.");
        layout.addView(status);

        web = new WebView(this);
        SchoolProfiles.apply(web, slot);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame() || trusted(request.getUrl())) return false;
                Uri target = request.getUrl();
                if (isPortalSection && request.hasGesture() && "https".equals(target.getScheme())
                        && target.getHost() != null && target.getUserInfo() == null) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, target)); }
                    catch (ActivityNotFoundException ignored) { status.setText("Brak przeglądarki do otwarcia linku."); }
                }
                return true;
            }

            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                if (url != null && !trusted(Uri.parse(url))) view.stopLoading();
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (url == null || !trusted(Uri.parse(url))) return;
                Uri page = Uri.parse(url);
                if (isPortalSection) { status.setText(page.getHost()); return; }
                if ("portal.librus.pl".equals(page.getHost()) && "/rodzina".equals(page.getPath())) {
                    status.setText("Po ustawieniu preferencji prywatności wybierz „Formularz”.");
                    if (!openedForm) web.postDelayed(() -> {
                        if (!openedForm && !isFinishing() && !isDestroyed() && SynergiaClient.PORTAL.equals(web.getUrl())) {
                            openForm();
                        }
                    }, 550);
                } else {
                    status.setText("Wpisz login i hasło do Synergii na stronie Librusa.");
                }
                String auth = cookies.getCookie("https://" + SynergiaClient.SYNERGIA + "/gateway/api/2.0/Me");
                if (auth != null && auth.matches("(?s)(?:.*;\\s*)?oauth_token=[^;]+(?:;.*)?")) confirmSession();
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) status.setText("Strona Librusa jest chwilowo niedostępna.");
            }
        });
        if (isPortalSection) setupPortalFiles();
        layout.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        web.loadUrl(home);
    }

    private void setupPortalFiles() {
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (view.getUrl() == null || !trusted(Uri.parse(view.getUrl()))
                        || params.getMode() == FileChooserParams.MODE_SAVE) return false;
                if (fileSelection != null) fileSelection.onReceiveValue(null);
                fileSelection = callback;
                try { startActivityForResult(params.createIntent(), PICK_FILE); }
                catch (ActivityNotFoundException ignored) {
                    fileSelection = null;
                    callback.onReceiveValue(null);
                    status.setText("Brak aplikacji do wyboru plików.");
                }
                return true;
            }
        });
        web.setDownloadListener((url, agent, disposition, type, bytes) -> {
            if (downloadUrl != null || web.getUrl() == null || !trusted(Uri.parse(web.getUrl()))) return;
            if (!trusted(Uri.parse(url))) {
                status.setText("Otwórz zewnętrzne materiały z poziomu strony Librusa.");
                return;
            }
            String filename = android.webkit.URLUtil.guessFileName(url, disposition, type)
                    .replaceAll("[\\p{Cntrl}\\\\/]", "_");
            downloadUrl = url;
            try {
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(type == null || !type.matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+") ? "application/octet-stream" : type)
                        .putExtra(Intent.EXTRA_TITLE, filename), SAVE_FILE);
            } catch (ActivityNotFoundException ignored) {
                downloadUrl = null;
                status.setText("Brak aplikacji do zapisywania plików.");
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("download", downloadUrl);
        super.onSaveInstanceState(state);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FILE && fileSelection != null) {
            var callback = fileSelection;
            fileSelection = null;
            Uri[] selected = WebChromeClient.FileChooserParams.parseResult(result, data);
            if (selected != null) for (Uri file : selected) {
                if (file == null || !"content".equals(file.getScheme())) { selected = null; break; }
            }
            callback.onReceiveValue(selected);
        } else if (request == SAVE_FILE) {
            String url = downloadUrl;
            downloadUrl = null;
            if (result != RESULT_OK || url == null || data == null || data.getData() == null) return;
            status.setText("Pobieram załącznik…");
            network.execute(() -> {
                String message;
                try {
                    SynergiaClient.saveAttachment(cookies, url, getContentResolver(), data.getData());
                    message = "Zapisano załącznik.";
                } catch (Exception ignored) {
                    message = "Nie udało się pobrać załącznika z Librusa.";
                }
                String notice = message;
                runOnUiThread(() -> { if (!isDestroyed()) status.setText(notice); });
            });
        }
    }

    private void openForm() {
        String url = web.getUrl();
        Uri page = url == null ? null : Uri.parse(url);
        if (page == null || !trusted(page) || !"portal.librus.pl".equals(page.getHost())) {
            openedForm = false;
            web.loadUrl(SynergiaClient.PORTAL);
            return;
        }
        openedForm = true;
        status.setText("Wpisz login i hasło do Synergii na stronie Librusa.");
        web.evaluateJavascript("""
                if (location.origin === 'https://portal.librus.pl'
                    && location.pathname !== '/rodzina/synergia/loguj') {
                    location.assign('/rodzina/synergia/loguj');
                }
                """, null);
    }

    private boolean trusted(Uri uri) {
        return "https".equals(uri.getScheme()) && (uri.getPort() == -1 || uri.getPort() == 443)
                && uri.getUserInfo() == null && SynergiaClient.trustedHost(uri.getHost());
    }

    private void confirmSession() {
        if (checking || isFinishing() || isDestroyed()) return;
        checking = true;
        verify.setEnabled(false);
        status.setText("Sprawdzam sesję Synergii…");
        network.execute(() -> {
            org.json.JSONObject identity;
            try {
                identity = new SynergiaClient(cookies).identity();
                cookies.flush();
            } catch (Exception ignored) {
                identity = null;
            }
            var verified = identity;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                checking = false;
                verify.setEnabled(true);
                if (verified != null) {
                    setResult(RESULT_OK, new Intent().putExtra(SLOT, slot).putExtra(LABEL, verified.optString("name")));
                    finish();
                } else {
                    status.setText("Sesja nie jest jeszcze aktywna. Dokończ logowanie na stronie Librusa.");
                }
            });
        });
    }

    private Button button(String name, Runnable click) {
        var button = new Button(this);
        button.setAllCaps(false);
        button.setText(name);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (fileSelection != null) fileSelection.onReceiveValue(null);
        network.shutdownNow();
        if (web != null) {
            web.stopLoading();
            ((LinearLayout) web.getParent()).removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
