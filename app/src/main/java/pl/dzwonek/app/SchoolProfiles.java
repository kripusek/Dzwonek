package pl.dzwonek.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class SchoolProfiles {
    static final String DEFAULT = "default";
    private static final int SLOTS = 5;
    private final SharedPreferences preferences;
    final boolean supported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);

    SchoolProfiles(Context context) {
        preferences = context.getSharedPreferences("school-profiles", Context.MODE_PRIVATE);
    }

    String active() { return supported ? preferences.getString("active", DEFAULT) : DEFAULT; }

    String free() {
        if (!supported) return null;
        for (int i = 2; i <= SLOTS; i++) if (!has("konto" + i)) return "konto" + i;
        return null;
    }

    boolean has(String slot) {
        return DEFAULT.equals(slot) || supported && extra(slot) && preferences.contains("profile:" + slot);
    }

    void activate(String slot, String label) {
        if (!DEFAULT.equals(slot) && (!supported || !extra(slot))) throw new IllegalArgumentException("Invalid profile");
        var edit = preferences.edit().putString("active", slot);
        if (label != null) edit.putString("profile:" + slot, label);
        edit.apply();
    }

    void forget(String slot) {
        var edit = preferences.edit().remove("profile:" + slot);
        if (slot.equals(active())) edit.putString("active", DEFAULT);
        edit.apply();
    }

    JSONObject state() throws JSONException {
        var entries = new JSONArray();
        entries.put(new JSONObject().put("id", DEFAULT).put("label", label(DEFAULT, "Konto 1")));
        if (supported) for (int i = 2; i <= SLOTS; i++) {
            String slot = "konto" + i;
            if (has(slot)) entries.put(new JSONObject().put("id", slot).put("label", label(slot, "Konto " + i)));
        }
        return new JSONObject().put("active", active()).put("items", entries).put("canAdd", free() != null);
    }

    private String label(String slot, String fallback) {
        String label = preferences.getString("profile:" + slot, "");
        return label.isBlank() ? fallback : label;
    }

    static CookieManager cookies(String slot) {
        return DEFAULT.equals(slot) ? CookieManager.getInstance()
                : ProfileStore.getInstance().getOrCreateProfile(slot).getCookieManager();
    }

    static void apply(WebView view, String slot) {
        if (extra(slot)) WebViewCompat.setProfile(view, slot);
    }

    static void clearPortalStorage(String slot) {
        var storage = DEFAULT.equals(slot) ? WebStorage.getInstance()
                : ProfileStore.getInstance().getOrCreateProfile(slot).getWebStorage();
        for (String host : new String[]{SynergiaClient.SYNERGIA, SynergiaClient.MESSAGES, "api.librus.pl",
                "portal.librus.pl", "konto.librus.pl", "rodzina.librus.pl", SynergiaClient.SANDBOX}) {
            storage.deleteOrigin("https://" + host);
        }
    }

    static boolean extra(String slot) { return slot != null && slot.matches("konto[2-5]"); }
}
