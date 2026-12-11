package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The three usage plans of the app.
 *
 * <p>Free allows one model with a small daily budget, Plus allows a configured
 * list of models and Pro allows every model. Each plan has its own request
 * budget over a rolling window. Plans are unlocked with activation codes of
 * fifteen characters; the code is bound to the device it was made for and can
 * be used only once.</p>
 */
final class Plans {
    static final String FREE = "free", PLUS = "plus", PRO = "pro";
    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final String PREFIX_FREE = "FRE", PREFIX_PLUS = "PLS", PREFIX_PRO = "PRO";
    private static final int CODE_LENGTH = 15;

    private final Context context;
    private final SharedPreferences prefs;
    private final String salt;
    private final List<String> freeModels = new ArrayList<>();
    private final List<String> plusModels = new ArrayList<>();
    private final int freeLimit, freeWindowHours, plusLimit, plusWindowHours, proLimit, proWindowHours;

    Plans(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("licence", Context.MODE_PRIVATE);
        String loadedSalt = "ead-2026";
        int loadedFreeLimit = 15, loadedFreeWindow = 24;
        int loadedPlusLimit = 15, loadedPlusWindow = 6;
        int loadedProLimit = 30, loadedProWindow = 6;
        try (java.io.InputStream in = this.context.getAssets().open("plans.json")) {
            JSONObject data = new JSONObject(new String(GapApi.readLimited(in, 200000), StandardCharsets.UTF_8));
            loadedSalt = data.optString("salt", loadedSalt);
            loadedFreeLimit = data.optInt("freeDailyLimit", loadedFreeLimit);
            loadedFreeWindow = data.optInt("freeWindowHours", loadedFreeWindow);
            loadedPlusLimit = data.optInt("plusDailyLimit", loadedPlusLimit);
            loadedPlusWindow = data.optInt("plusWindowHours", loadedPlusWindow);
            loadedProLimit = data.optInt("proDailyLimit", loadedProLimit);
            loadedProWindow = data.optInt("proWindowHours", loadedProWindow);
            for (String name : data.optString("freeModels", "").split(",")) {
                if (!name.trim().isEmpty()) freeModels.add(name.trim());
            }
            for (String name : data.optString("plusModels", "").split(",")) {
                if (!name.trim().isEmpty()) plusModels.add(name.trim());
            }
        } catch (Exception ignored) { }
        salt = loadedSalt;
        freeLimit = loadedFreeLimit;
        freeWindowHours = loadedFreeWindow;
        plusLimit = loadedPlusLimit;
        plusWindowHours = loadedPlusWindow;
        proLimit = loadedProLimit;
        proWindowHours = loadedProWindow;
        if (freeModels.isEmpty()) freeModels.add(GapApi.DEFAULT_MODEL);
    }

    // ----------------------------------------------------------------- plan

    String tier() {
        String stored = prefs.getString("tier", FREE);
        return FREE.equals(stored) || PLUS.equals(stored) || PRO.equals(stored) ? stored : FREE;
    }

    void setTier(String tier) { prefs.edit().putString("tier", tier).apply(); }

    boolean isPlus() { return PLUS.equals(tier()); }
    boolean isPro() { return PRO.equals(tier()); }

    String label() {
        String value = tier();
        if (PRO.equals(value)) return "پرو";
        if (PLUS.equals(value)) return "پلاس";
        return "رایگان";
    }

    // -------------------------------------------------------------- budget

    int limit() { return isPro() ? proLimit : (isPlus() ? plusLimit : freeLimit); }
    int windowHours() { return isPro() ? proWindowHours : (isPlus() ? plusWindowHours : freeWindowHours); }

    private List<Long> stamps() {
        List<Long> list = new ArrayList<>();
        String raw = prefs.getString("stamps", "");
        for (String part : raw.split(",")) {
            if (part.isEmpty()) continue;
            try { list.add(Long.parseLong(part)); } catch (Exception ignored) { }
        }
        return list;
    }

    private void saveStamps(List<Long> list) {
        StringBuilder sb = new StringBuilder();
        for (Long value : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(value);
        }
        prefs.edit().putString("stamps", sb.toString()).apply();
    }

    /** Requests used inside the current window. */
    int usedToday() {
        long cutoff = System.currentTimeMillis() - windowHours() * 3600000L;
        int count = 0;
        for (long stamp : stamps()) if (stamp > cutoff) count++;
        return count;
    }

    int remaining() { return Math.max(0, limit() - usedToday()); }

    /** Counts one request; returns false when the budget of the window is used up. */
    boolean consume() {
        long now = System.currentTimeMillis();
        long cutoff = now - windowHours() * 3600000L;
        List<Long> list = new ArrayList<>();
        for (long stamp : stamps()) if (stamp > cutoff) list.add(stamp);
        if (list.size() >= limit()) return false;
        list.add(now);
        while (list.size() > 200) list.remove(0);
        saveStamps(list);
        return true;
    }

    // -------------------------------------------------------------- models

    /** The models the current plan may use, in catalogue order. */
    List<String> allowedModels(List<String> catalog) {
        if (isPro()) return new ArrayList<>(catalog);
        Set<String> allowed = new LinkedHashSet<>(isPlus() ? plusModels : freeModels);
        List<String> result = new ArrayList<>();
        for (String model : catalog) if (allowed.contains(model)) result.add(model);
        for (String model : allowed) if (!result.contains(model)) result.add(model);
        return result;
    }

    boolean canUse(String model) { return isPro() || allowedModels(java.util.Collections.emptyList()).contains(model); }

    // -------------------------------------------------------------- device

    /** A short code that identifies this device, shown to the user before activation. */
    String deviceCode() {
        String androidId = "";
        try {
            androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (Exception ignored) { }
        if (androidId == null) androidId = "";
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((salt + "|device|" + androidId).getBytes(StandardCharsets.UTF_8));
            return base62(hash, 8);
        } catch (Exception e) {
            return "EAD00000";
        }
    }

    // --------------------------------------------------------------- codes

    static final class Activation {
        final boolean ok;
        final String tier;
        final String message;
        Activation(boolean ok, String tier, String message) { this.ok = ok; this.tier = tier; this.message = message; }
    }

    /** Validates an activation code and unlocks the plan it carries. */
    Activation activate(String raw) {
        String code = raw == null ? "" : raw.trim();
        if (code.length() != CODE_LENGTH) return new Activation(false, null, "کد باید ۱۵ نویسه باشد.");
        for (int i = 0; i < code.length(); i++) {
            if (ALPHABET.indexOf(code.charAt(i)) < 0) return new Activation(false, null, "کد شامل نویسهٔ نامعتبر است.");
        }
        String tier = tierFor(code.substring(0, 3).toUpperCase(Locale.ROOT));
        if (tier == null) return new Activation(false, null, "سطح داخل کد شناخته نشد.");
        String serial = code.substring(3, 9);
        String signature = code.substring(9, 15);
        if (!signature.equals(sign(serial, tier))) {
            return new Activation(false, null, "این کد برای این گوشی ساخته نشده یا نامعتبر است.");
        }
        if (usedCodes().contains(code)) return new Activation(false, null, "این کد قبلاً استفاده شده است.");
        Set<String> used = usedCodes();
        used.add(code);
        prefs.edit().putString("used", String.join(",", used)).apply();
        setTier(tier);
        return new Activation(true, tier, "سطح " + labelOf(tier) + " فعال شد.");
    }

    private Set<String> usedCodes() {
        Set<String> set = new LinkedHashSet<>();
        String raw = prefs.getString("used", "");
        for (String part : raw.split(",")) if (!part.isEmpty()) set.add(part);
        return set;
    }

    private static String tierFor(String part) {
        if (PREFIX_FREE.equals(part)) return FREE;
        if (PREFIX_PLUS.equals(part)) return PLUS;
        if (PREFIX_PRO.equals(part)) return PRO;
        return null;
    }

    private static String labelOf(String tier) {
        if (PRO.equals(tier)) return "پرو";
        if (PLUS.equals(tier)) return "پلاس";
        return "رایگان";
    }

    /** Six characters of the signature over tier, device code and serial. */
    private String sign(String serial, String tier) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal((tier + "|" + deviceCode() + "|" + serial).getBytes(StandardCharsets.UTF_8));
            return base62(hash, 6);
        } catch (Exception e) {
            return "000000";
        }
    }

    private static String base62(byte[] hash, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; sb.length() < length && i < hash.length; i++) {
            sb.append(ALPHABET.charAt((hash[i] & 0xff) % ALPHABET.length()));
        }
        while (sb.length() < length) sb.append('0');
        return sb.toString();
    }
}
