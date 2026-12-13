package ir.gapchat.mobile;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Central configuration for embedded XOR-obfuscated API key and Telegram admin settings,
 * per-model token pricing (USD per 1M tokens) with 3.5x usage multiplier,
 * output-price tier classification, and smart web-search detection.
 */
final class AdminConfig {
    private AdminConfig() { }

    static final double COST_MARKUP = 3.5;

    private static final int XOR_MASK = 0x5A;
    private static final int[] DEFAULT_KEY_XOR = {
        41, 49, 119, 13, 25, 99, 0, 55, 52, 35, 48, 20, 52, 53, 55, 13, 57, 55, 61, 3,
        55, 17, 2, 47, 28, 46, 30, 2, 34, 27, 29, 45, 59, 30, 22, 47, 10, 63, 48, 24,
        51, 40, 105, 34, 98, 20, 16, 8, 21, 110, 45
    };
    private static final int[] TELEGRAM_TOKEN_XOR = {
        99, 104, 108, 98, 98, 109, 105, 110, 106, 104, 96, 27, 27, 18, 35, 119, 107, 41,
        11, 15, 2, 53, 57, 104, 41, 45, 53, 28, 47, 15, 52, 23, 9, 16, 16, 32, 119, 47,
        30, 57, 14, 56, 18, 45, 20, 98
    };
    private static final int[] TELEGRAM_CHAT_ID_XOR = {
        107, 111, 110, 109, 107, 106, 109, 105, 110, 109
    };

    private static String decodeXor(int[] data) {
        if (data == null || data.length == 0) return "";
        byte[] out = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            out[i] = (byte) (data[i] ^ XOR_MASK);
        }
        return new String(out, StandardCharsets.UTF_8);
    }

    static String defaultApiKey() { return decodeXor(DEFAULT_KEY_XOR); }
    static String defaultTelegramToken() { return decodeXor(TELEGRAM_TOKEN_XOR); }
    static String defaultTelegramChatId() { return decodeXor(TELEGRAM_CHAT_ID_XOR); }

    private static final Map<String, double[]> PRICING_PER_1M = new HashMap<>();
    static {
        // { inputUSDPer1M, outputUSDPer1M }
        // Base tier models (output < $1.00 / 1M)
        PRICING_PER_1M.put("gpt-4o-mini", new double[]{0.15, 0.60});
        PRICING_PER_1M.put("gpt-4.1-nano", new double[]{0.10, 0.40});
        PRICING_PER_1M.put("gpt-5-nano", new double[]{0.05, 0.40});
        PRICING_PER_1M.put("gemini-2.0-flash", new double[]{0.10, 0.40});
        PRICING_PER_1M.put("gemini-2.5-flash-lite", new double[]{0.10, 0.40});
        PRICING_PER_1M.put("gemini-2.5-flash", new double[]{0.15, 0.60});
        PRICING_PER_1M.put("gemini-3.1-flash-lite", new double[]{0.10, 0.40});
        PRICING_PER_1M.put("gemini-3-flash", new double[]{0.15, 0.60});
        PRICING_PER_1M.put("deepseek-chat", new double[]{0.27, 0.90});
        PRICING_PER_1M.put("deepseek-v3", new double[]{0.27, 0.90});
        PRICING_PER_1M.put("qwen-2.5", new double[]{0.20, 0.60});
        PRICING_PER_1M.put("qwen-3", new double[]{0.20, 0.60});
        PRICING_PER_1M.put("llama-3", new double[]{0.15, 0.40});
        PRICING_PER_1M.put("llama-4", new double[]{0.15, 0.60});
        PRICING_PER_1M.put("mistral-small", new double[]{0.10, 0.30});
        PRICING_PER_1M.put("gemma", new double[]{0.10, 0.30});

        // Plus tier models (output $1.00 .. $6.00 / 1M)
        PRICING_PER_1M.put("gpt-4.1-mini", new double[]{0.40, 1.60});
        PRICING_PER_1M.put("gpt-5-mini", new double[]{0.25, 2.00});
        PRICING_PER_1M.put("gpt-6-luna", new double[]{1.25, 5.00});
        PRICING_PER_1M.put("o3-mini", new double[]{1.10, 4.40});
        PRICING_PER_1M.put("o4-mini", new double[]{1.10, 4.40});
        PRICING_PER_1M.put("deepseek-reasoner", new double[]{0.55, 2.19});
        PRICING_PER_1M.put("deepseek-r1", new double[]{0.55, 2.19});
        PRICING_PER_1M.put("claude-3-5-haiku", new double[]{0.80, 4.00});
        PRICING_PER_1M.put("claude-haiku", new double[]{0.80, 4.00});
        PRICING_PER_1M.put("grok-3-mini", new double[]{0.30, 1.50});

        // Pro tier models (output > $6.00 / 1M)
        PRICING_PER_1M.put("gpt-4o", new double[]{2.50, 10.00});
        PRICING_PER_1M.put("gpt-4.1", new double[]{2.00, 8.00});
        PRICING_PER_1M.put("gpt-5", new double[]{1.25, 10.00});
        PRICING_PER_1M.put("o1", new double[]{15.00, 60.00});
        PRICING_PER_1M.put("o3", new double[]{2.00, 8.00});
        PRICING_PER_1M.put("gemini-2.5-pro", new double[]{1.25, 10.00});
        PRICING_PER_1M.put("gemini-3-pro", new double[]{1.25, 10.00});
        PRICING_PER_1M.put("claude-3-7-sonnet", new double[]{3.00, 15.00});
        PRICING_PER_1M.put("claude-sonnet-4", new double[]{3.00, 15.00});
        PRICING_PER_1M.put("claude-4-sonnet", new double[]{3.00, 15.00});
        PRICING_PER_1M.put("claude-opus", new double[]{15.00, 75.00});
        PRICING_PER_1M.put("grok-3", new double[]{3.00, 15.00});
        PRICING_PER_1M.put("grok-4", new double[]{3.00, 15.00});
    }

    private static double[] lookupRate(String model) {
        String key = model == null ? "" : model.toLowerCase(Locale.ROOT);
        double[] exact = PRICING_PER_1M.get(key);
        if (exact != null) return exact;
        String bestKey = "";
        double[] bestRate = null;
        for (Map.Entry<String, double[]> entry : PRICING_PER_1M.entrySet()) {
            String k = entry.getKey();
            if (key.contains(k) && k.length() > bestKey.length()) {
                bestKey = k;
                bestRate = entry.getValue();
            }
        }
        if (bestRate != null) return bestRate;
        if (key.contains("nano") || key.contains("lite") || key.contains("flash") || key.contains("mini") || key.contains("small")) {
            return new double[]{0.15, 0.60};
        }
        if (key.contains("opus") || key.contains("sonnet") || key.contains("pro") || key.contains("hydrogen")
                || key.contains("gpt-5") || key.contains("gpt-4.5") || key.contains("claude-4")) {
            return new double[]{2.50, 10.00};
        }
        return new double[]{0.80, 3.20};
    }

    static double outputPricePer1M(String model) {
        return lookupRate(model)[1];
    }

    static double estimateCostUsd(String model, int promptTokens, int completionTokens, String kind) {
        double base;
        if ("image".equals(kind)) {
            base = 0.04;
        } else if ("audio".equals(kind)) {
            base = 0.015;
        } else {
            double[] rate = lookupRate(model);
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
