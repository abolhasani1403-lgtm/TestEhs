package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Encrypted storage for the API keys. The main key plus any number of extra
 * keys are kept, so every model can use its own key like on the desktop.
 */
final class KeyVault {
    private static final String ALIAS = "gapchat_api_key_v1";
    private final SharedPreferences prefs;

    KeyVault(Context context) { prefs = context.getSharedPreferences("secure_settings", Context.MODE_PRIVATE); }

    private KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    private SecretKey key() throws Exception {
        KeyStore store = store();
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            key = generator.generateKey();
        }
        return key;
    }

    private void write(String name, String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        String encoded = Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        String iv = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP);
        if (!prefs.edit().putString(name + "_e", encoded).putString(name + "_i", iv).commit()) throw new java.io.IOException("Preferences");
    }

    private String read(String name) {
        String encoded = prefs.getString(name + "_e", "");
        String iv = prefs.getString(name + "_i", "");
        if (encoded.isEmpty() || iv.isEmpty()) return "";
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(iv, Base64.DEFAULT)));
            return new String(cipher.doFinal(Base64.decode(encoded, Base64.DEFAULT)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private void clear(String name) {
        prefs.edit().remove(name + "_e").remove(name + "_i").apply();
    }

    boolean hasMain() { return !read("main").isEmpty(); }
    String main() { return read("main"); }

    void saveMain(String value) throws Exception {
        if (value == null || value.trim().isEmpty()) { clear("main"); return; }
        if (!value.trim().matches("[!-~]{1,2048}")) throw new IllegalArgumentException("Invalid token");
        write("main", value.trim());
    }

    /** The extra keys, in the order the user added them. */
    List<String> secondaries() {
        List<String> list = new ArrayList<>();
        String raw = prefs.getString("extra", "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String value = read(item.optString("slot", ""));
                if (!value.isEmpty()) list.add(value);
            }
        } catch (Exception ignored) { }
        return list;
    }

    void addSecondary(String value) throws Exception {
        if (value == null || value.trim().isEmpty()) return;
        if (!value.trim().matches("[!-~]{1,2048}")) throw new IllegalArgumentException("Invalid token");
        List<String> current = secondaries();
        if (current.contains(value.trim())) return;
        String slot = "extra_" + System.currentTimeMillis();
        write(slot, value.trim());
        JSONArray array;
        try { array = new JSONArray(prefs.getString("extra", "[]")); } catch (Exception e) { array = new JSONArray(); }
        JSONObject item = new JSONObject();
        item.put("slot", slot);
        array.put(item);
        prefs.edit().putString("extra", array.toString()).apply();
    }

    void removeSecondary(int index) {
        List<String> current = secondaries();
        if (index < 0 || index >= current.size()) return;
        String raw = prefs.getString("extra", "[]");
        try {
            JSONArray array = new JSONArray(raw);
            JSONArray kept = new JSONArray();
            int seen = 0;
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                if (seen == index) { clear(item.optString("slot", "")); }
                else kept.put(item);
                seen++;
            }
            prefs.edit().putString("extra", kept.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Human readable label of a key, matching the desktop wording. */
    String label(String value) {
        if (value == null || value.isEmpty()) return "کلید اصلی";
        List<String> extras = secondaries();
        int index = extras.indexOf(value);
        return index >= 0 ? "کلید " + (index + 2) : "کلید جداگانه";
    }

    /** Every key the user owns, main key first. */
    List<String> all() {
        List<String> list = new ArrayList<>();
        String main = main();
        if (!main.isEmpty()) list.add(main);
        list.addAll(secondaries());
        return list;
    }
}
