package ir.gapchat.mobile;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Central configuration for default API key (XOR-obfuscated), Telegram admin bot,
 * per-model token pricing (USD per 1M tokens), and smart web-search detection.
 */
final class AdminConfig {
    private AdminConfig() { }

    // Optional: put your Telegram Bot Token and Admin Chat ID here (or leave empty to configure later).
    static final String TELEGRAM_BOT_TOKEN = "";
    static final String TELEGRAM_ADMIN_CHAT_ID = "";

    // XOR-obfuscated fallback API key (if you want a default key baked in, encode it with XOR_MASK).
    private static final int XOR_MASK = 0x5A;
    private static final int[] DEFAULT_KEY_XOR = {};

    static String defaultApiKey() {
        if (DEFAULT_KEY_XOR.length == 0) return "";
        byte[] out = new byte[DEFAULT_KEY_XOR.length];
        for (int i = 0; i < DEFAULT_KEY_XOR.length; i++) {
            out[i] = (byte) (DEFAULT_KEY_XOR[i] ^ XOR_MASK);
        }
        return new String(out, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static final Map<String, double[]> PRICING_PER_1M = new HashMap<>();
    static {
        // { inputUSDPer1M, outputUSDPer1M }
        PRICING_PER_1M.put("gpt-6-luna", new double[]{1.25, 5.00});
        PRICING_PER_1M.put("gpt-4o", new double[]{2.50, 10.00});
        PRICING_PER_1M.put("gpt-4o-mini", new double[]{0.15, 0.60});
        PRICING_PER_1M.put("gemini-2.5-pro", new double[]{1.25, 10.00});
        PRICING_PER_1M.put("gemini-2.5-flash", new double[]{0.15, 0.60});
        PRICING_PER_1M.put("deepseek-chat", new double[]{0.27, 1.10});
        PRICING_PER_1M.put("deepseek-reasoner", new double[]{0.55, 2.19});
        PRICING_PER_1M.put("claude-3-7-sonnet", new double[]{3.00, 15.00});
    }

    static final double COST_MARKUP = 2.5; // 2.5x billed usage over base token estimate

    static double estimateCostUsd(String model, int promptTokens, int completionTokens, String kind) {
        double base;
        if ("image".equals(kind)) {
            base = 0.04;
        } else if ("audio".equals(kind)) {
            base = 0.015;
        } else {
            String key = model == null ? "" : model.toLowerCase(Locale.ROOT);
            double[] rate = PRICING_PER_1M.get(key);
            if (rate == null) {
                for (Map.Entry<String, double[]> entry : PRICING_PER_1M.entrySet()) {
                    if (key.contains(entry.getKey())) { rate = entry.getValue(); break; }
                }
            }
            if (rate == null) rate = new double[]{0.80, 3.20};
            base = (promptTokens * rate[0] + completionTokens * rate[1]) / 1_000_000.0;
        }
        return Math.max(0.0001, base * COST_MARKUP);
    }

    private static final String[] LIVE_KEYWORDS = {
        "امروز", "الان", "هم‌اکنون", "هم اکنون", "اخبار", "خبر", "جدیدترین", "آخرین",
        "قیمت", "نرخ", "دلار", "یورو", "طلا", "سکه", "تتر", "بیت‌کوین", "بیت کوین", "ارز", "بورس",
        "آب و هوا", "هواشناسی", "بارش", "دما", "نتیجه بازی", "جدول لیگ", "فوتبال",
        "ساعت چند", "تاریخ امروز", "چندم", "۲۰۲۵", "۲۰۲۶", "2025", "2026",
        "latest", "today", "current", "news", "price", "weather", "exchange rate", "score"
    };

    /** Returns true when a prompt likely needs live internet information. */
    static boolean needsWebSearch(String prompt) {
        if (prompt == null || prompt.trim().length() < 4) return false;
        String lower = prompt.toLowerCase(Locale.ROOT);
        for (String kw : LIVE_KEYWORDS) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }
}
