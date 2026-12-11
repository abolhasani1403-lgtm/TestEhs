package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The three usage plans of the app.
 *
 * <p>Free allows one model with a small daily budget, Plus allows a configured
 * list of models and Pro allows everything. The plan is unlocked with an
 * activation code of the form {@code EAD-PLUS-ABCD1234-9F}: the last two
 * characters are a checksum of the serial, so codes can be produced offline
 * with {@code tools/make_codes.py} without keeping a list inside the app.</p>
 */
final class Plans {
    static final String FREE = "free", PLUS = "plus", PRO = "pro";
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    private final SharedPreferences prefs;
    private final String salt;
    private final List<String> freeModels = new ArrayList<>();
    private final List<String> plusModels = new ArrayList<>();
    private final int freeDailyLimit;
    private final int plusDailyLimit;

    Plans(Context context) {
        prefs = context.getSharedPreferences("licence", Context.MODE_PRIVATE);
        String loadedSalt = "ead-2026";
        int loadedFreeLimit = 15, loadedPlusLimit = 100;
        try (java.io.InputStream in = context.getAssets().open("plans.json")) {
            JSONObject data = new JSONObject(new String(GapApi.readLimited(in, 8192), StandardCharsets.UTF_8));
            loadedSalt = data.optString("salt", loadedSalt);
            loadedFreeLimit = data.optInt("freeDailyLimit", loadedFreeLimit);
            loadedPlusLimit = data.optInt("plusDailyLimit", loadedPlusLimit);
            for (String name : data.optString("freeModels", "").split(",")) {
                if (!name.trim().isEmpty()) freeModels.add(name.trim());
            }
            for (String name : data.optString("plusModels", "").split(",")) {
                if (!name.trim().isEmpty()) plusModels.add(name.trim());
            }
        } catch (Exception ignored) { }
        salt = loadedSalt;
        freeDailyLimit = loadedFreeLimit;
        plusDailyLimit = loadedPlusLimit;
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

    // ----------------------------------------------------------- requests

    private String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
    }

    int usedToday() {
        if (!today().equals(prefs.getString("day", ""))) return 0;
        return prefs.getInt("count", 0);
    }

    int limit() {
        if (isPro()) return Integer.MAX_VALUE;
        return isPlus() ? plusDailyLimit : freeDailyLimit;
    }

    int remaining() {
        if (isPro()) return Integer.MAX_VALUE;
        return Math.max(0, limit() - usedToday());
    }

    /** Counts one request; returns false when the daily budget is exhausted. */
    boolean consume() {
        String day = today();
        if (!day.equals(prefs.getString("day", ""))) {
            prefs.edit().putString("day", day).putInt("count", 0).apply();
        }
        int count = prefs.getInt("count", 0);
        if (count >= limit()) return false;
        prefs.edit().putInt("count", count + 1).apply();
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

    boolean canUse(String model) { return allowedModels(java.util.Collections.emptyList()).contains(model) || isPro(); }

    // -------------------------------------------------------------- codes

    static final class Activation {
        final boolean ok;
        final String tier;
        final String message;
        Activation(boolean ok, String tier, String message) { this.ok = ok; this.tier = tier; this.message = message; }
    }

    /** Validates an activation code and unlocks the plan it carries. */
    Activation activate(String raw) {
        String code = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) return new Activation(false, null, "کد فعال‌سازی را وارد کنید.");
        String[] parts = code.split("-");
        if (parts.length != 4 || !"EAD".equals(parts[0])) return new Activation(false, null, "قالب کد درست نیست.");
        String tier = tierFor(parts[1]);
        if (tier == null) return new Activation(false, null, "سطح داخل کد شناخته نشد.");
        String serial = parts[2];
        String checksum = parts[3];
        if (serial.length() != 8 || checksum.length() != 2) return new Activation(false, null, "قالب کد درست نیست.");
        for (int i = 0; i < serial.length(); i++) if (ALPHABET.indexOf(serial.charAt(i)) < 0) return new Activation(false, null, "کد شامل نویسهٔ نامعتبر است.");
        if (!checksum(serial, tier).equals(checksum)) return new Activation(false, null, "کد معتبر نیست.");
        setTier(tier);
        return new Activation(true, tier, "سطح " + labelOf(tier) + " فعال شد.");
    }

    private static String tierFor(String part) {
        if ("FREE".equals(part)) return FREE;
        if ("PLUS".equals(part)) return PLUS;
        if ("PRO".equals(part)) return PRO;
        return null;
    }

    private static String labelOf(String tier) {
        if (PRO.equals(tier)) return "پرو";
        if (PLUS.equals(tier)) return "پلاس";
        return "رایگان";
    }

    /** Two characters of base32 over the hash of salt, tier and serial. */
    private String checksum(String serial, String tier) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((salt + "|" + tier + "|" + serial).getBytes(StandardCharsets.UTF_8));
            int first = ((hash[0] & 0xff) << 8) | (hash[1] & 0xff);
            int second = ((hash[2] & 0xff) << 8) | (hash[3] & 0xff);
            return ALPHABET.charAt(first % 32) + String.valueOf(ALPHABET.charAt(second % 32));
        } catch (Exception e) {
            return "00";
        }
    }
}
