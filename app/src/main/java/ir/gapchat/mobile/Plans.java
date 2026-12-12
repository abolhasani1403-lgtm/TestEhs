package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Manages user tiers, dollar credits ($1, $2, $5, ...), per-feature flags
 * (Web Search, PDF, Image, TTS, Telegram), and HMAC-SHA256 activation codes.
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
    private final int freeLimit, freeWindowHours, plusLimit, plusWindowHours, proLimit, proWindowHours;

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
        int fLim = 15, fWin = 24, pLim = 15, pWin = 6, rLim = 30, rWin = 6;
        try (InputStream in = this.context.getAssets().open("plans.json")) {
            String raw = new String(GapApi.readLimited(in, 65536), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            loadedSalt = obj.optString("salt", loadedSalt);
            JSONObject tiers = obj.optJSONObject("tiers");
            if (tiers != null) {
                JSONObject f = tiers.optJSONObject("free");
                if (f != null) {
                    fLim = f.optInt("limit", fLim);
                    fWin = f.optInt("windowHours", fWin);
                    fillList(f.optJSONArray("models"), freeModels);
                }
                JSONObject p = tiers.optJSONObject("plus");
                if (p != null) {
                    pLim = p.optInt("limit", pLim);
                    pWin = p.optInt("windowHours", pWin);
                    fillList(p.optJSONArray("models"), plusModels);
                }
                JSONObject r = tiers.optJSONObject("pro");
                if (r != null) {
                    rLim = r.optInt("limit", rLim);
                    rWin = r.optInt("windowHours", rWin);
                }
            }
        } catch (Exception ignored) { }
        this.salt = loadedSalt;
        this.freeLimit = fLim; this.freeWindowHours = fWin;
        this.plusLimit = pLim; this.plusWindowHours = pWin;
        this.proLimit = rLim; this.proWindowHours = rWin;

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

    String tier() { return prefs.getString("tier", FREE); }
    void setTier(String tier) { prefs.edit().putString("tier", tier).apply(); }

    String label() { return labelOf(tier()); }
    static String labelOf(String tier) {
        if (PRO.equals(tier)) return "پرو";
        if (PLUS.equals(tier)) return "پلاس";
        return "رایگان";
    }

    double totalUsd() { return Math.max(0.0, prefs.getFloat("credit_total", 1.00f)); }
    double usedUsd() { return Math.max(0.0, prefs.getFloat("credit_used", 0f)); }
    double remainingUsd() { return Math.max(0.0, totalUsd() - usedUsd()); }

    int featuresMask() { return prefs.getInt("features", FEAT_ALL); }
    boolean hasFeature(int flag) { return (featuresMask() & flag) != 0; }

    void setRemoteCredit(double totalUsd) {
        prefs.edit().putFloat("credit_total", (float) Math.max(0.0, totalUsd)).putFloat("credit_used", 0f).apply();
    }

    void addRemoteCredit(double addUsd) {
        double next = totalUsd() + Math.max(0.0, addUsd);
        prefs.edit().putFloat("credit_total", (float) next).apply();
    }

    void setRemoteFeatures(int mask) {
        prefs.edit().putInt("features", mask).apply();
    }

    double recordUsage(String model, int promptTokens, int completionTokens) {
        String kind = GapApi.kind(model);
        double cost = AdminConfig.estimateCostUsd(model, promptTokens, completionTokens, kind);
        float nextUsed = (float) (usedUsd() + cost);
        prefs.edit().putFloat("credit_used", nextUsed).apply();
        return cost;
    }

    int limit() {
        String t = tier();
        return PRO.equals(t) ? proLimit : PLUS.equals(t) ? plusLimit : freeLimit;
    }

    int windowHours() {
        String t = tier();
        return PRO.equals(t) ? proWindowHours : PLUS.equals(t) ? plusWindowHours : freeWindowHours;
    }

    int remaining() {
        cleanWindow();
        String raw = prefs.getString("stamps", "");
        int count = raw.isEmpty() ? 0 : raw.split(",").length;
        return Math.max(0, limit() - count);
    }

    boolean consume() {
        if (remainingUsd() <= 0.0001) return false;
        if (remaining() <= 0) return false;
        long now = System.currentTimeMillis();
        String raw = prefs.getString("stamps", "");
        String next = raw.isEmpty() ? String.valueOf(now) : raw + "," + now;
        prefs.edit().putString("stamps", next).apply();
        return true;
    }

    private void cleanWindow() {
        long cutoff = System.currentTimeMillis() - windowHours() * 3600_000L;
        String raw = prefs.getString("stamps", "");
        if (raw.isEmpty()) return;
        StringBuilder kept = new StringBuilder();
        for (String part : raw.split(",")) {
            try {
                long ts = Long.parseLong(part);
                if (ts >= cutoff) {
                    if (kept.length() > 0) kept.append(',');
                    kept.append(ts);
                }
            } catch (NumberFormatException ignored) { }
        }
        prefs.edit().putString("stamps", kept.toString()).apply();
    }

    boolean canUse(String model) {
        if (model == null || model.isEmpty()) return false;
        String kind = GapApi.kind(model);
        if ("image".equals(kind) && !hasFeature(FEAT_IMG)) return false;
        if ("audio".equals(kind) && !hasFeature(FEAT_TTS)) return false;
        String t = tier();
        if (PRO.equals(t)) return true;
        if (PLUS.equals(t)) return plusModels.isEmpty() || plusModels.contains(model) || freeModels.contains(model);
        return freeModels.isEmpty() || freeModels.contains(model);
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

    /**
     * Supports:
     * 1) Legacy 15-char codes: PROxxxxxxSSSSSS / PLS... / FRE...
     * 2) Credit+Feature codes: EAD2-<P|L|F>-<CENTS>-<MASK_HEX>-<SERIAL6>-<SIG6>
     */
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
        double defaultCredit = PRO.equals(tier) ? 5.0 : PLUS.equals(tier) ? 2.0 : 1.0;
        prefs.edit().putFloat("credit_total", (float) defaultCredit).putFloat("credit_used", 0f).putInt("features", FEAT_ALL).apply();
        return new Activation(true, tier, "سطح " + labelOf(tier) + " با اعتبار $" + String.format(Locale.US, "%.2f", defaultCredit) + " فعال شد.");
    }

    private Activation activateV2(String code) {
        String[] parts = code.split("-");
        if (parts.length != 6) return new Activation(false, null, "فرمت کد EAD2 نامعتبر است.");
        String tCode = parts[1].toUpperCase(Locale.ROOT);
        String tier = "P".equals(tCode) ? PRO : "L".equals(tCode) ? PLUS : "F".equals(tCode) ? FREE : null;
        if (tier == null) return new Activation(false, null, "سطح داخل کد شناخته نشد.");
        int cents;
        int mask;
        try {
            cents = Integer.parseInt(parts[2]);
            mask = Integer.parseInt(parts[3], 16);
        } catch (NumberFormatException e) {
            return new Activation(false, null, "مقدار اعتبار یا دسترسی نامعتبر است.");
        }
        String serial = parts[4];
        String sig = parts[5];
        String payload = tier + "|" + deviceCode() + "|" + cents + "|" + mask + "|" + serial;
        if (!sig.equals(signRaw(payload))) {
            return new Activation(false, null, "این کد برای این گوشی ساخته نشده یا نامعتبر است.");
        }
        if (usedCodes().contains(code)) return new Activation(false, null, "این کد قبلاً استفاده شده است.");
        markUsed(code);
        double creditUsd = Math.max(0.10, cents / 100.0);
        prefs.edit()
            .putString("tier", tier)
            .putFloat("credit_total", (float) creditUsd)
            .putFloat("credit_used", 0f)
            .putInt("features", mask)
            .apply();
        return new Activation(true, tier,
            "سطح " + labelOf(tier) + " با اعتبار $" + String.format(Locale.US, "%.2f", creditUsd) + " فعال شد.");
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
