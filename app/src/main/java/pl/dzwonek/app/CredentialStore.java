package pl.dzwonek.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class CredentialStore {
    private static final String ALIAS = "pl.dzwonek.app.creds.v1";
    private final AtomicFile file;

    record Credentials(String login, String password) {}

    CredentialStore(Context context, String slot) {
        String filename = SchoolProfiles.DEFAULT.equals(slot) ? "school-creds.bin" : "school-creds-" + slot + ".bin";
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), filename));
    }

    Credentials read() {
        try {
            if (!file.getBaseFile().isFile()) return null;
            byte[] all = file.readFully();
            int length = all[0];
            if (length != 12 || all.length < 1 + length + 16) return null;
            byte[] iv = Arrays.copyOfRange(all, 1, 1 + length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] text = cipher.doFinal(all, 1 + length, all.length - 1 - length);
            var json = new JSONObject(new String(text, StandardCharsets.UTF_8));
            String login = json.optString("login");
            String password = json.optString("password");
            if (login.isBlank() || password.isEmpty()) return null;
            return new Credentials(login, password);
        } catch (Exception ignored) {
            return null;
        }
    }

    void write(String login, String password) throws Exception {
        var json = new JSONObject().put("login", login).put("password", password)
                .toString().getBytes(StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] encrypted = cipher.doFinal(json);
        byte[] iv = cipher.getIV();
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(iv.length);
            stream.write(iv);
            stream.write(encrypted);
            file.finishWrite(stream);
        } catch (Exception failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    void erase() { file.delete(); }

    private SecretKey key() throws Exception {
        KeyStore keystore = KeyStore.getInstance("AndroidKeyStore");
        keystore.load(null);
        var current = keystore.getKey(ALIAS, null);
        if (current instanceof SecretKey secret) return secret;
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
