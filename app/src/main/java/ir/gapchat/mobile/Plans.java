package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Manages user tiers (پایه / پلاس / پرو), real effective credit with tier charge factors
 * (0.80 / 0.85 / 0.90), output-price model classification with inheritance,
 * feature flags, and HMAC-SHA256 activation codes.
 */
final class Plans {
    static final String FREE = "free", PLUS = "plus", PRO = "pro";
    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final String PREFIX_FREE = "FRE", PREFIX_PLUS = "PLS", PREFIX_PRO = "PRO";
    private static final int CODE_LENGTH = 15;

    static final int FEAT_WEB = 1;
    static final int FEAT_PDF = 2;
    static final int FEAT_IMG = 4;
    static final int FEAT_TTS = 8;
    static final int FEAT_TG  = 16;
    static final int FEAT_ALL = FEAT_WEB | FEAT_PDF | FEAT_IMG | FEAT_TTS | FEAT_TG;

    private final Context context;
    private final SharedPreferences prefs;
    private final String salt;
    private final List<String> freeModels = new ArrayList<>();
    private final List<String> plusModels = new ArrayList<>();

    static final class Activation {
        final boolean ok;
        final String tier;
        final String message;
        Activation(boolean ok, String tier, String message) {
            this.ok = ok; this.tier = tier; this.message = message;
        }
    }

    Plans(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences("licence", Context.MODE_PRIVATE);
        String loadedSalt = "ead-2026";
        try (InputStream in = this.context.getAssets().open("plans.json")) {
            String raw = new String(GapApi.readLimited(in, 65536), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            loadedSalt = obj.optString("salt", loadedSalt);
            JSONObject tiers = obj.optJSONObject("tiers");
            if (tiers != null) {
                JSONObject f = tiers.optJSONObject("free");
                if (f != null) fillList(f.optJSONArray("models"), freeModels);
                JSONObject p = tiers.optJSONObject("plus");
                if (p != null) fillList(p.optJSONArray("models"), plusModels);
            }
        } catch (Exception ignored) { }
        this.salt = loadedSalt;

        if (!prefs.contains("credit_total")) {
            prefs.edit().putFloat("credit_total", 1.00f).putFloat("credit_used", 0f).putInt("features", FEAT_ALL).apply();
        }
    }

    private static void fillList(JSONArray arr, List<String> dest) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            String v = arr.optString(i, "");
            if (!v.isEmpty()) dest.add(v);
        }
    }

    boolean isActivated() { return prefs.getBoolean("activated", false); }

    String tier() { return prefs.getString("tier", FREE); }
    void setTier(String tier) { prefs.edit().putString("tier", tier).apply(); }

    String label() { return labelOf(tier()); }
    static String labelOf(String tier) {
        if (PRO.equals(tier)) return "پرو";
        if (PLUS.equals(tier)) return "پلاس";
        return "پایه";
    }

    static double chargeFactorFor(String tier) {
        if (PRO.equals(tier)) return 0.90;
        if (PLUS.equals(tier)) return 0.85;
        return 0.80;
    }

    static double minUsdFor(String tier) {
        if (PRO.equals(tier)) return 4.0;
        if (PLUS.equals(tier)) return 2.0;
        return 1.0;
    }

    double totalUsd() { return Math.max(0.0, prefs.getFloat("credit_total", 1.00f)); }
    double usedUsd() { return Math.max(0.0, prefs.getFloat("credit_used", 0f)); }
    double remainingUsd() { return Math.max(0.0, totalUsd() - usedUsd()); }

    /** Returns exact remaining credit percentage (0.0..100.0). */
    double remainingPercentExact() {
        double total = totalUsd();
        if (total <= 0.0001) return 0.0;
        double pct = (remainingUsd() / total) * 100.0;
        return Math.max(0.0, Math.min(100.0, pct));
    }

    /** Returns remaining credit as 0..100 integer percentage. */
    int remainingPercent() {
        double exact = remainingPercentExact();
        if (usedUsd() > 0.0 && exact > 99.0 && exact < 100.0) return 99;
        return Math.max(0, Math.min(100, (int) Math.round(exact)));
    }

    int featuresMask() { return prefs.getInt("features", FEAT_ALL); }
    boolean hasFeature(int flag) { return (featuresMask() & flag) != 0; }

    void setRemoteCredit(double requestedUsd) {
        prefs.edit().putBoolean("activated", true).putFloat("credit_total", (float) Math.max(0.0, requestedUsd)).putFloat("credit_used", 0f).apply();
    }

    void setRemoteFeatures(int mask) {
        prefs.edit().putInt("features", mask).apply();
    }

    double recordUsage(String model, int promptTokens, int completionTokens, String promptPreview) {
        String kind = GapApi.kind(model);
        double baseCost = AdminConfig.estimateCostUsd(model, promptTokens, completionTokens, kind);
        double billedCost = baseCost / chargeFactorFor(tier());
        float nextUsed = (float) (usedUsd() + billedCost);
        int reqCount = prefs.getInt("req_count", 0) + 1;
        long totalIn = prefs.getLong("tok_in", 0) + Math.max(0, promptTokens);
        long totalOut = prefs.getLong("tok_out", 0) + Math.max(0, completionTokens);
        String stamp = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.US).format(new java.util.Date());
        String cleanPrompt = promptPreview == null ? "" : promptPreview.replace("\n", " ").trim();
        if (cleanPrompt.length() > 45) cleanPrompt = cleanPrompt.substring(0, 45) + "…";
        String entry = String.format(Locale.US, "%s | %s | %d+%d tok | $%.4f | %s",
            stamp, model, promptTokens, completionTokens, billedCost, cleanPrompt);
        String prevLogs = prefs.getString("api_logs", "");
        String[] lines = prevLogs.isEmpty() ? new String[0] : prevLogs.split("\n");
        StringBuilder nextLogs = new StringBuilder(entry);
        for (int i = 0; i < Math.min(9, lines.length); i++) {
            nextLogs.append("\n").append(lines[i]);
        }
        prefs.edit()
            .putFloat("credit_used", nextUsed)
            .putInt("req_count", reqCount)
            .putLong("tok_in", totalIn)
            .putLong("tok_out", totalOut)
            .putString("last_model", model == null ? "" : model)
            .putString("api_logs", nextLogs.toString())
            .apply();
        return billedCost;
    }

    int requestCount() { return prefs.getInt("req_count", 0); }
    long totalPromptTokens() { return prefs.getLong("tok_in", 0); }
    long totalCompletionTokens() { return prefs.getLong("tok_out", 0); }
    String lastModel() { return prefs.getString("last_model", "-"); }
    String apiLogs() { return prefs.getString("api_logs", ""); }
    boolean isWatchEnabled() { return prefs.getBoolean("tg_watch", false); }
    void setWatchEnabled(boolean on) { prefs.edit().putBoolean("tg_watch", on).apply(); }

    boolean consume() {
        return remainingUsd() > 0.0001;
    }

    static String requiredTierFor(String model) {
        double out = AdminConfig.outputPricePer1M(model);
        if (out < 1.0) return FREE;
        if (out <= 6.0) return PLUS;
        return PRO;
    }

    boolean canUse(String model) {
        if (model == null || model.isEmpty()) return false;
        String kind = GapApi.kind(model);
        if ("image".equals(kind) && !hasFeature(FEAT_IMG)) return false;
        if ("audio".equals(kind) && !hasFeature(FEAT_TTS)) return false;
        String req = requiredTierFor(model);
        String t = tier();
        if (PRO.equals(t)) return true;
        if (PLUS.equals(t)) return !PRO.equals(req);
        return FREE.equals(req);
    }

    List<String> allowedModels(List<String> all) {
        List<String> out = new ArrayList<>();
        for (String m : all) if (canUse(m)) out.add(m);
        return out;
    }

    String deviceCode() {
        try {
            String androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (androidId == null) androidId = "unknown";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest((salt + "|device|" + androidId).getBytes(StandardCharsets.UTF_8));
            return base62(hash, 8);
        } catch (Exception e) {
            return "EAD00000";
        }
    }

    /** Generates a signed EAD2 activation code for this device (used after Telegram admin approval). */
    String generateSignedV2Code(String tier, int cents, int mask) {
        String tCode = PRO.equals(tier) ? "P" : PLUS.equals(tier) ? "L" : "F";
        SecureRandom rng = new SecureRandom();
        StringBuilder serial = new StringBuilder();
        for (int i = 0; i < 4; i++) serial.append(ALPHABET.charAt(rng.nextInt(ALPHABET.length())));
        String payload = tier + "|" + deviceCode() + "|" + cents + "|" + mask + "|" + serial;
        return "EAD2-" + tCode + "-" + cents + "-" + Integer.toHexString(mask).toUpperCase(Locale.ROOT) + "-" + serial + "-" + signRaw(payload);
    }

    Activation activate(String raw) {
        String code = raw == null ? "" : raw.trim();
        if (code.startsWith("EAD2-")) {
            return activateV2(code);
        }
        if (code.length() != CODE_LENGTH) return new Activation(false, null, "کد باید ۱۵ نویسه یا با پیشوند EAD2- باشد.");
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
        markUsed(code);
        setTier(tier);
        double defaultRequested = PRO.equals(tier) ? 4.0 : PLUS.equals(tier) ? 2.0 : 1.0;
        prefs.edit().putBoolean("activated", true).putFloat("credit_total", (float) defaultRequested).putFloat("credit_used", 0f).putInt("features", FEAT_ALL).apply();
        return new Activation(true, tier, "طرح " + labelOf(tier) + " فعال شد.");
    }

    private Activation activateV2(String code) {
        String[] parts = code.split("-");
        if (parts.length != 6) return new Activation(false, null, "فرمت کد نامعتبر است.");
        String tCode = parts[1].toUpperCase(Locale.ROOT);
        String tier = "P".equals(tCode) ? PRO : "L".equals(tCode) ? PLUS : "F".equals(tCode) ? FREE : null;
        if (tier == null) return new Activation(false, null, "سطح داخل کد شناخته نشد.");
        int cents;
        int mask;
        try {
            cents = Integer.parseInt(parts[2]);
            mask = Integer.parseInt(parts[3], 16);
        } catch (NumberFormatException e) {
            return new Activation(false, null, "کد نامعتبر است.");
        }
        String serial = parts[4];
        String sig = parts[5];
        String payload = tier + "|" + deviceCode() + "|" + cents + "|" + mask + "|" + serial;
        if (!sig.equals(signRaw(payload))) {
            return new Activation(false, null, "این کد برای این گوشی ساخته نشده یا نامعتبر است.");
        }
        if (usedCodes().contains(code)) return new Activation(false, null, "این کد قبلاً استفاده شده است.");
        markUsed(code);
        double requestedUsd = Math.max(0.10, cents / 100.0);
        prefs.edit()
            .putBoolean("activated", true)
            .putString("tier", tier)
            .putFloat("credit_total", (float) requestedUsd)
            .putFloat("credit_used", 0f)
            .putInt("features", mask)
            .apply();
        return new Activation(true, tier, "طرح " + labelOf(tier) + " فعال شد.");
    }

    private void markUsed(String code) {
        Set<String> used = usedCodes();
        used.add(code);
        prefs.edit().putString("used", String.join(",", used)).apply();
    }

    private Set<String> usedCodes() {
        String raw = prefs.getString("used", "");
        if (raw.isEmpty()) return new HashSet<>();
        return new HashSet<>(Arrays.asList(raw.split(",")));
    }

    private static String tierFor(String prefix) {
        if (PREFIX_PRO.equals(prefix)) return PRO;
        if (PREFIX_PLUS.equals(prefix)) return PLUS;
        if (PREFIX_FREE.equals(prefix)) return FREE;
        return null;
    }

    private String sign(String serial, String tier) {
        return signRaw(tier + "|" + deviceCode() + "|" + serial);
    }

    private String signRaw(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return base62(hash, 6);
        } catch (Exception e) {
            return "000000";
        }
    }

    private static String base62(byte[] data, int length) {
        StringBuilder out = new StringBuilder();
        for (byte b : data) {
            out.append(ALPHABET.charAt((b & 0xff) % 62));
            if (out.length() >= length) break;
        }
        while (out.length() < length) out.append('0');
        return out.toString();
    }
}
