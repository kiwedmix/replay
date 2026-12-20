package io.github.kiwedmix.replay;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

final class Vault {
    private static final String ALIAS = "replay.provider.keys";
    private final SharedPreferences prefs;
    Vault(SharedPreferences prefs) { this.prefs = prefs; }
    private SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (ks.getKey(ALIAS, null) instanceof SecretKey k) return k;
        if (!create) throw new IllegalStateException("Нет ключа хранилища.");
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    void save(String provider, String token) throws Exception {
        String field = "api." + provider;
        if (token.isBlank()) return;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key(true));
        c.updateAAD(provider.getBytes(StandardCharsets.UTF_8));
        String iv = Base64.encodeToString(c.getIV(), Base64.NO_WRAP);
        String ct = Base64.encodeToString(c.doFinal(token.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!prefs.edit().putString(field, iv + ":" + ct).commit()) throw new IllegalStateException("Ключ не сохранился.");
    }
    String read(String provider) throws Exception {
        String blob = prefs.getString("api." + provider, "");
        if (blob.isBlank()) return "";
        String[] parts = blob.split(":", 2);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        c.updateAAD(provider.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
    void remove(String provider) {
        if (!prefs.edit().remove("api." + provider).commit()) throw new IllegalStateException("Ключ не удалён.");
    }
}
