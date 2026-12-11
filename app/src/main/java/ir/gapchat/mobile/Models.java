package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Model catalogue and active model profiles, mirroring the desktop app:
 * every active model may carry its own API key, and the catalogue can be
 * filtered by kind and provider and sorted by kind, provider or name.
 */
final class Models {
    private static final String PREFS = "models";
    private final SharedPreferences prefs;
    private final Context context;
    private final List<String> catalog = new ArrayList<>();
    private final Map<String,String> profiles = new LinkedHashMap<>();

    Models(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadCatalog();
        loadProfiles();
    }

    private void loadCatalog() {
        catalog.clear();
        try (java.io.InputStream in = context.getAssets().open("gapgpt_models.json")) {
            byte[] raw = GapApi.readLimited(in, 400000);
            JSONArray list = new JSONArray(new String(raw, java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < list.length(); i++) {
                String name = list.optString(i).trim();
                if (!name.isEmpty() && !catalog.contains(name)) catalog.add(name);
            }
        } catch (Exception ignored) { }
    }

    private void loadProfiles() {
        profiles.clear();
        try {
            JSONObject saved = new JSONObject(prefs.getString("desktop_models", "{}"));
            for (java.util.Iterator<String> it = saved.keys(); it.hasNext(); ) {
                String model = it.next();
                if (!catalog.contains(model)) continue;
                profiles.put(model, saved.optString(model, ""));
            }
        } catch (Exception ignored) { }
        if (profiles.isEmpty() && catalog.contains(GapApi.DEFAULT_MODEL)) profiles.put(GapApi.DEFAULT_MODEL, "");
    }

    /** Adds the models the API reports for the current key to the catalogue. */
    void mergeCatalog(List<String> names) {
        if (names == null) return;
        int added = 0;
        for (String name : names) {
            if (name == null || name.trim().isEmpty()) continue;
            String model = name.trim();
            if (!catalog.contains(model)) { catalog.add(model); added++; }
        }
        save();
    }

    void save() {
        try {
            JSONObject saved = new JSONObject();
            for (Map.Entry<String,String> entry : profiles.entrySet()) saved.put(entry.getKey(), entry.getValue());
            prefs.edit().putString("desktop_models", saved.toString()).apply();
        } catch (Exception ignored) { }
    }

    List<String> catalog() { return new ArrayList<>(catalog); }
    List<String> active() { return new ArrayList<>(profiles.keySet()); }
    boolean isActive(String model) { return profiles.containsKey(model); }
    String keyOf(String model) { return profiles.containsKey(model) ? profiles.get(model) : null; }
    int count() { return profiles.size(); }

    void add(String model, String key) {
        if (model == null || model.isEmpty() || profiles.containsKey(model)) return;
        profiles.put(model, key == null ? "" : key);
        save();
    }

    void remove(String model) { profiles.remove(model); save(); }

    void bindKey(String model, String key) {
        if (!profiles.containsKey(model)) return;
        profiles.put(model, key == null ? "" : key);
        save();
    }

    List<String> activeSorted() {
        List<String> list = active();
        list.sort((a, b) -> a.compareToIgnoreCase(b));
        return list;
    }

    List<String> filtered(String kind, String provider, String sortMode) {
        List<String> list = new ArrayList<>();
        for (String model : catalog) {
            if (profiles.containsKey(model)) continue;
            if (kind != null && !kind.isEmpty() && !kind.equals(GapApi.kind(model))) continue;
            if (provider != null && !provider.isEmpty() && !provider.equals(providerOf(model))) continue;
            list.add(model);
        }
        list.sort((a, b) -> {
            if ("provider".equals(sortMode)) {
                int cmp = providerOf(a).compareToIgnoreCase(providerOf(b));
                if (cmp != 0) return cmp;
                int kindCmp = Integer.compare(kindRank(a), kindRank(b));
                return kindCmp != 0 ? kindCmp : a.compareToIgnoreCase(b);
            }
            if ("name".equals(sortMode)) return a.compareToIgnoreCase(b);
            int kindCmp = Integer.compare(kindRank(a), kindRank(b));
            if (kindCmp != 0) return kindCmp;
            int providerCmp = providerOf(a).compareToIgnoreCase(providerOf(b));
            return providerCmp != 0 ? providerCmp : a.compareToIgnoreCase(b);
        });
        return list;
    }

    List<String> providers() {
        TreeSet<String> unique = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String model : catalog) unique.add(providerOf(model));
        return new ArrayList<>(unique);
    }

    private static int kindRank(String model) {
        String kind = GapApi.kind(model);
        if ("image".equals(kind)) return 1;
        if ("audio".equals(kind)) return 2;
        return 0;
    }

    /** Provider label, matching the desktop mapping. */
    static String providerOf(String model) {
        if (model == null) return "";
        if (model.startsWith("gpt-") || model.startsWith("o3")) return "OpenAI";
        if (model.startsWith("claude-")) return "Anthropic (Claude)";
        if (model.startsWith("gemini-") || model.startsWith("gemma-")) return "Google (Gemini)";
        if (model.startsWith("qwen") || model.startsWith("gapgpt-qwen-")) return "Alibaba (Qwen)";
        if (model.startsWith("gapgpt-") || model.startsWith("gapgpt/")) return "GapGPT";
        if (model.startsWith("deepseek-")) return "DeepSeek";
        if (model.startsWith("grok-")) return "xAI";
        if (model.startsWith("kimi-")) return "Moonshot AI (Kimi)";
        if (model.startsWith("glm-")) return "Zhipu AI (GLM)";
        if (model.startsWith("mimo-")) return "Xiaomi (MiMo)";
        if (model.startsWith("minimax-")) return "MiniMax";
        if (model.startsWith("typesafe/jev-")) return "Jev";
        return "سایر";
    }
}
