package pl.dzwonek.app;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.Executors;

public final class LoginActivity extends Activity {
    static final String MESSAGES_ONLY = "messages-only";
    private boolean checking;
    private boolean messagesOnly;
    private boolean openedForm;
    private WebView web;
    private TextView status;
    private Button verify;
    private final java.util.concurrent.ExecutorService network = Executors.newSingleThreadExecutor();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        messagesOnly = getIntent().getBooleanExtra(MESSAGES_ONLY, false);
        var root = new FrameLayout(this);
        MainActivity.setupInsets(root);
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(247, 246, 240));
        root.addView(layout, new FrameLayout.LayoutParams(-1, -1));
        var bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(8), 0);
        bar.addView(button("Wróć", this::finish));
        if (!messagesOnly) bar.addView(button("Formularz", this::openForm));
        verify = button(messagesOnly ? "Przeładuj" : "Sprawdź logowanie",
                () -> { if (messagesOnly) web.reload(); else confirmSession(); });
        bar.addView(verify);
        layout.addView(bar);
        status = new TextView(this);
        status.setPadding(dp(15), dp(2), dp(15), dp(10));
        status.setTextColor(Color.rgb(41, 58, 44));
        status.setText(messagesOnly ? "Wiadomości w serwisie Librus" : "Wpisz login i hasło do Synergii na stronie Librusa.");
        layout.addView(status);

        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !request.isForMainFrame() ? false : !trusted(request.getUrl());
            }

            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                if (url != null && !trusted(Uri.parse(url))) view.stopLoading();
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (messagesOnly || url == null || !trusted(Uri.parse(url))) return;
                Uri page = Uri.parse(url);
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
                String cookies = CookieManager.getInstance().getCookie("https://" + SynergiaClient.SYNERGIA + "/gateway/api/2.0/Me");
                if (cookies != null && cookies.matches("(?s)(?:.*;\\s*)?oauth_token=[^;]+(?:;.*)?")) confirmSession();
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) status.setText("Strona Librusa jest chwilowo niedostępna.");
            }
        });
        layout.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        web.loadUrl(messagesOnly ? SynergiaClient.WEB_MESSAGES : SynergiaClient.PORTAL);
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
            boolean valid;
            try {
                new SynergiaClient().identity();
                CookieManager.getInstance().flush();
                valid = true;
            } catch (Exception ignored) {
                valid = false;
            }
            boolean authenticated = valid;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                checking = false;
                verify.setEnabled(true);
                if (authenticated) {
                    setResult(RESULT_OK);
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
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        network.shutdownNow();
        if (web != null) {
            web.stopLoading();
            ((LinearLayout) web.getParent()).removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
