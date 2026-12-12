package ir.gapchat.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;

/** Android port of the GapGPT endpoints, with token usage tracking for cost calculation. */
final class GapApi {
    private static final String[] HOSTS = {"https://api.gapgpt.ir", "https://api.gapapi.com"};
    static final int MAX_MEDIA = 20 * 1024 * 1024;
    static final String DEFAULT_MODEL = "gpt-6-luna";
    static final java.util.Map<String,String> RETIRED = new java.util.LinkedHashMap<>();
    static {
        RETIRED.put("gpt-image-1-mini", "gpt-image-2.6-sunburst");
    }
    private static final Set<String> IMAGE = new HashSet<>(Arrays.asList(
        "gapgpt/qwen-image-2.1", "gemini-2.5-flash-image", "gemini-3-pro-image-preview",
        "gemini-3.1-flash-lite-image", "gpt-image-2", "gpt-image-2.5-flare",
        "gpt-image-2.5-sunburst", "gpt-image-2.6-flare", "gpt-image-2.6-sunburst"));
    private static final Set<String> AUDIO = new HashSet<>(Arrays.asList("gemini-3.8-flash-tts", "gpt-4o-mini-tts"));
    private static final Set<String> LENGTH_REASONS = new HashSet<>(Arrays.asList(
        "length", "max_tokens", "max_output_tokens", "max_completion_tokens"));

    static final String MATH_INSTRUCTION =
        "Write mathematical symbols and equations in LaTeX when needed. "
        + "Use \\(...\\) for inline math and \\[...\\] for display math, outside code fences. "
        + "For display math with multiple lines, prefer separate equations or a simple aligned environment. "
        + "Keep equations outside Markdown headings and code fences. "
        + "Keep explanatory prose in the user's language. If an attached document is marked truncated, "
        + "make clear that only the supplied excerpt was analyzed. "
        + "Use short Markdown headings (## or ###) and **bold** only where these help navigation; "
        + "do not add headings to simple answers. "
        + "Whenever comparing numbers, showing trends, statistics, or when the user asks for a chart or bar graph, "
        + "include a fenced gap-chart block with a single JSON object. "
        + "For bar or discrete line charts use: "
        + "```gap-chart\n{\"type\":\"bar\",\"title\":\"Example\",\"labels\":[\"A\",\"B\"],\"values\":[1,2]}\n```\n"
        + "For mathematical curves/functions (e.g. parabolas, sin, cos, exp), use type \"curve\" with expr, xmin, xmax so it plots smoothly: "
        + "```gap-chart\n{\"type\":\"curve\",\"title\":\"y = x^2 - 4x + 3\",\"expr\":\"x^2 - 4*x + 3\",\"xmin\":-1,\"xmax\":5}\n```\n"
        + "Allowed types: bar, line, or curve. Use the user's language for labels and title. "
        + "Use supplied or sourced values; explicitly label any illustrative data. Never invent image URLs.";

    static final String CONTINUE_ANSWER =
        "Continue your previous answer from exactly where it was cut off. Use the same language "
        + "and formatting. Return only the missing continuation, without repeating earlier text.";

    static final String RETRY_EMPTY_ANSWER =
        "No visible answer was returned. Start the answer again, giving the visible answer directly "
        + "in the language of my original request. Prioritize covering the requested points.";

    static String kind(String model) { return IMAGE.contains(model) ? "image" : AUDIO.contains(model) ? "audio" : "text"; }
    static boolean usesAttachments(String model) { return kind(model).equals("text"); }
    static boolean isRetired(String model) { return RETIRED.containsKey(model); }

    static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int read;
        while ((read = in.read(chunk)) != -1) {
            if (out.size() + read > limit) {
                out.write(chunk, 0, Math.max(0, limit - out.size()));
                break;
            }
            out.write(chunk, 0, read);
        }
        return out.toByteArray();
    }

    static final class Part {
        final boolean image;
        final String text;
        final String imageUrl;
        Part(boolean image, String text, String imageUrl) { this.image = image; this.text = text; this.imageUrl = imageUrl; }
        static Part text(String value) { return new Part(false, value, null); }
        static Part image(String url) { return new Part(true, null, url); }
    }

    static final class Reply {
        String text = "";
        String media = "";
        byte[] data;
        boolean truncated;
        int promptTokens;
        int completionTokens;
        final List<String> sources = new ArrayList<>();
    }

    static final class HttpError extends IOException {
        final int status;
        final String body;
        HttpError(int status, String body) { super("HTTP " + status); this.status = status; this.body = body == null ? "" : body; }
        boolean missingModel() {
            String b = body.toLowerCase(Locale.ROOT);
            return b.contains("model_not_found") || b.contains("model_not_available")
                || b.contains("unsupported_model") || b.contains("model_deprecated");
        }
    }

    static final class Call {
        private volatile boolean cancelled;
        private volatile HttpsURLConnection active;
        void cancel() { cancelled = true; HttpsURLConnection c = active; if (c != null) c.disconnect(); }
        private void check() throws InterruptedIOException { if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled"); }

        private byte[] request(String address, String key, byte[] payload, int max) throws IOException {
            check();
            URL url = new URL(address);
            if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null || url.getHost().isEmpty()) throw new IOException("Invalid HTTPS URL");
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            active = conn;
            try {
                check();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(20_000);
                conn.setReadTimeout(90_000);
                if (key != null && !key.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key);
                if (payload != null) {
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    conn.setDoOutput(true);
                    conn.setFixedLengthStreamingMode(payload.length);
                    try (OutputStream out = conn.getOutputStream()) { out.write(payload); }
                }
                int status = conn.getResponseCode();
                if (status < 200 || status >= 300) {
                    String body = "";
                    try (InputStream in = conn.getErrorStream()) { if (in != null) body = new String(readLimited(in, 32768), StandardCharsets.UTF_8); }
                    catch (IOException ignored) { }
                    throw new HttpError(status, body);
                }
                try (InputStream in = conn.getInputStream()) {
                    byte[] result = readLimited(in, max);
                    check();
                    return result;
                }
            } finally { active = null; conn.disconnect(); }
        }

        private byte[] post(String path, String key, JSONObject payload, int limit) throws Exception {
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < HOSTS.length; i++) {
                try { return request(HOSTS[i] + path, key, body, limit); }
                catch (HttpError e) { if (i > 0 || (e.status != 404 && e.status != 503) || e.missingModel()) throw e; }
            }
            throw new IOException("no host");
        }

        private JSONObject json(String path, String key, JSONObject payload) throws Exception {
            return new JSONObject(new String(post(path, key, payload, 30 * 1024 * 1024), StandardCharsets.UTF_8));
        }

        private JSONObject get(String path, String key) throws Exception {
            for (int i = 0; i < HOSTS.length; i++) {
                try { return new JSONObject(new String(request(HOSTS[i] + path, key, null, 4 * 1024 * 1024), StandardCharsets.UTF_8)); }
                catch (HttpError e) { if (i > 0 || e.status != 404) throw e; }
            }
            throw new IOException("no host");
        }

        List<String> models(String key) throws Exception {
            JSONObject result = get("/v1/models", key);
            JSONArray data = result.optJSONArray("data");
            List<String> names = new ArrayList<>();
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("id", "");
                    if (!id.isEmpty()) names.add(id);
                }
            }
            return names;
        }

        Reply send(String model, String prompt, List<JSONObject> history, List<Part> parts, String key) throws Exception {
            if (model == null || model.trim().isEmpty()) throw new IOException("model");
            model = model.trim();
            currentModel = model;
            if (isRetired(model)) throw new IOException("retired:" + RETIRED.get(model));
            if (IMAGE.contains(model)) return image(model, prompt, key);
            if (AUDIO.contains(model)) return speech(model, prompt, key);
            List<JSONObject> messages = new ArrayList<>();
            if (history != null) messages.addAll(history);
            messages.add(0, message("system", MATH_INSTRUCTION));
            JSONObject user = new JSONObject();
            user.put("role", "user");
            boolean hasImage = false;
            if (parts != null) for (Part part : parts) if (part.image) hasImage = true;
            if (parts == null || parts.isEmpty()) {
                user.put("content", prompt == null ? "" : prompt);
            } else if (hasImage) {
                JSONArray content = new JSONArray();
                if (prompt != null && !prompt.isEmpty()) content.put(message("text", prompt));
                for (Part part : parts) {
                    if (part.image) {
                        JSONObject wrapper = new JSONObject();
                        wrapper.put("type", "image_url");
                        JSONObject imageUrl = new JSONObject();
                        imageUrl.put("url", part.imageUrl);
                        wrapper.put("image_url", imageUrl);
                        content.put(wrapper);
                    } else {
                        JSONObject wrapper = new JSONObject();
                        wrapper.put("type", "text");
                        wrapper.put("text", part.text);
                        content.put(wrapper);
                    }
                }
                user.put("content", content);
            } else {
                StringBuilder joined = new StringBuilder();
                if (prompt != null && !prompt.isEmpty()) joined.append(prompt);
                for (Part part : parts) {
                    if (joined.length() > 0) joined.append("\n\n");
                    joined.append(part.text);
                }
                user.put("content", joined.toString());
            }
            messages.add(user);
            String[] outputFields = "OpenAI".equals(Models.providerOf(model))
                ? new String[]{"max_completion_tokens", "max_tokens", null}
                : new String[]{"max_tokens", "max_completion_tokens", null};
            String text = "";
            List<String> sources = new ArrayList<>();
            boolean hitLimit = false;
            boolean retriedEmpty = false;
            int totalPromptTokens = 0;
            int totalCompletionTokens = 0;
            for (int attempt = 0; attempt <= 3; attempt++) {
                List<JSONObject> request = new ArrayList<>(messages);
                if (!text.trim().isEmpty()) {
                    request.add(message("assistant", text));
                    request.add(message("user", CONTINUE_ANSWER));
                } else if (attempt > 0) {
                    request.add(message("user", RETRY_EMPTY_ANSWER));
                    retriedEmpty = true;
                }
                JSONObject result;
                try {
                    result = completion(request, key, outputFields);
                } catch (Exception e) {
                    if (!text.trim().isEmpty() || !sources.isEmpty()) break;
                    if (retriedEmpty) throw e;
                    throw e;
                }
                String[] partsResult = completionParts(result);
                String chunk = partsResult[0];
                List<String> newSources = new ArrayList<>();
                for (String source : partsResult[1].split("\\n")) if (!source.isEmpty()) newSources.add(source);
                boolean chunkLimit = "1".equals(partsResult[2]);
                try { totalPromptTokens += Integer.parseInt(partsResult[3]); } catch (Exception ignored) { }
                try { totalCompletionTokens += Integer.parseInt(partsResult[4]); } catch (Exception ignored) { }
                String combined = joinContinuation(text, chunk);
                if (attempt > 0 && combined.trim().equals(text.trim()) && newSources.isEmpty()) break;
                text = combined;
                sources.addAll(newSources);
                hitLimit = chunkLimit;
                if (!chunkLimit) break;
            }
            Reply reply = new Reply();
            reply.text = text;
            reply.sources.addAll(sources);
            reply.truncated = hitLimit;
            reply.promptTokens = totalPromptTokens > 0 ? totalPromptTokens : Math.max(10, (prompt == null ? 0 : prompt.length()) / 3);
            reply.completionTokens = totalCompletionTokens > 0 ? totalCompletionTokens : Math.max(10, text.length() / 3);
            if (text.trim().isEmpty() && sources.isEmpty()) throw new IOException("empty");
            return reply;
        }

        private JSONObject completion(List<JSONObject> messages, String key, String[] outputFields) throws Exception {
            String field = outputFields[0];
            while (true) {
                JSONObject payload = new JSONObject();
                payload.put("model", currentModel);
                payload.put("messages", new JSONArray(messages));
                if (field != null) payload.put(field, 16384);
                try {
                    return json("/v1/chat/completions", key, payload);
                } catch (HttpError e) {
                    if (field == null || (e.status != 400 && e.status != 422)) throw e;
                    String body = e.body.toLowerCase(Locale.ROOT);
                    if (!body.contains(field)) throw e;
                    int index = 0;
                    while (index < outputFields.length && !outputFields[index].equals(field)) index++;
                    index++;
                    if (index >= outputFields.length) throw e;
                    field = outputFields[index];
                    outputFields[0] = field;
                }
            }
        }

        private String currentModel;

        Reply image(String model, String prompt, String key) throws Exception {
            currentModel = model;
            JSONObject payload = new JSONObject();
            payload.put("model", model);
            payload.put("prompt", prompt == null ? "" : prompt);
            payload.put("size", "1024x1024");
            JSONObject result = json("/v1/images/generations", key, payload);
            JSONArray data = result.optJSONArray("data");
            Reply reply = new Reply();
            if (data == null) return reply;
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String source = imageSource(item);
                if (source == null) continue;
                byte[] bytes = fetchImage(source);
                if (bytes != null) {
                    reply.data = bytes;
                    reply.media = "image/png";
                    return reply;
                }
            }
            return reply;
        }

        Reply speech(String model, String prompt, String key) throws Exception {
            JSONObject payload = new JSONObject();
            payload.put("model", model);
            payload.put("input", prompt == null ? "" : prompt);
            payload.put("voice", "alloy");
            payload.put("response_format", "wav");
            byte[] audio = request(HOSTS[0] + "/v1/audio/speech", key, payload.toString().getBytes(StandardCharsets.UTF_8), MAX_MEDIA);
            Reply reply = new Reply();
            reply.data = audio;
            reply.media = "audio/wav";
            return reply;
        }

        private byte[] fetchImage(String source) throws IOException {
            if (source.startsWith("data:image/")) {
                int comma = source.indexOf(',');
                if (comma < 0) return null;
                try { return android.util.Base64.decode(source.substring(comma + 1), android.util.Base64.DEFAULT); }
                catch (IllegalArgumentException e) { return null; }
            }
            try {
                URL url = new URL(source);
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(45_000);
                try (InputStream in = conn.getInputStream()) { return readLimited(in, MAX_MEDIA); }
            } catch (IOException e) { return null; }
        }
    }

    private static JSONObject message(String role, String content) {
        JSONObject object = new JSONObject();
        try {
            object.put("role", role);
            object.put("content", content);
        } catch (Exception ignored) { }
        return object;
    }

    private static String[] completionParts(JSONObject result) throws IOException {
        JSONArray choices = result.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IOException("no choice");
        JSONObject choice = choices.optJSONObject(0);
        if (choice == null) throw new IOException("no choice");
        JSONObject message = choice.optJSONObject("message");
        if (message == null) throw new IOException("no message");
        Object content = message.opt("content");
        String text = "";
        List<String> sources = new ArrayList<>();
        JSONArray images = message.optJSONArray("images");
        if (images != null) {
            for (int i = 0; i < images.length(); i++) {
                JSONObject item = images.optJSONObject(i);
                String source = item == null ? null : imageSource(item);
                if (source != null) sources.add(source);
            }
        }
        if (content instanceof String) {
            text = (String) content;
        } else if (content instanceof JSONArray) {
            JSONArray parts = (JSONArray) content;
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                String value = part.optString("text", "");
                if (!value.isEmpty()) {
                    if (joined.length() > 0) joined.append("\n");
                    joined.append(value);
                }
                String source = imageSource(part);
                if (source != null) sources.add(source);
            }
            text = joined.toString();
        }
        String reason = choice.optString("finish_reason", "").toLowerCase(Locale.ROOT);
        String nativeReason = choice.optString("native_finish_reason", "").toLowerCase(Locale.ROOT);
        boolean hitLimit = LENGTH_REASONS.contains(reason) || LENGTH_REASONS.contains(nativeReason);
        JSONObject usage = result.optJSONObject("usage");
        int promptTok = 0;
        int completionTok = 0;
        if (usage != null) {
            promptTok = usage.optInt("prompt_tokens", 0);
            completionTok = usage.optInt("completion_tokens", 0);
            if (completionTok == 2048) {
                hitLimit = hitLimit || reason.isEmpty() || (reason.equals("stop") && text.trim().isEmpty() && sources.isEmpty());
            }
        }
        return new String[]{text, String.join("\n", sources), hitLimit ? "1" : "0", String.valueOf(promptTok), String.valueOf(completionTok)};
    }

    private static String imageSource(JSONObject part) {
        if (part == null) return null;
        Object source = part.opt("image_url");
        if (source instanceof JSONObject) source = ((JSONObject) source).opt("url");
        if (source == null) source = part.opt("url");
        if (source instanceof String && !((String) source).isEmpty()) return (String) source;
        String encoded = part.optString("b64_json", "");
        if (!encoded.isEmpty()) return "data:image/png;base64," + encoded;
        return null;
    }

    static String joinContinuation(String answer, String continuation) {
        if (answer == null || answer.trim().isEmpty()) return continuation == null ? "" : continuation;
        if (continuation == null || continuation.trim().isEmpty()) return answer;
        String left = answer.replaceAll("\\s+$", "");
        String right = continuation.replaceAll("^\\s+", "");
        if (left.endsWith(right)) return answer;
        for (int size = Math.min(256, Math.min(left.length(), right.length())); size > 23; size--) {
            if (left.endsWith(right.substring(0, size))) return left + right.substring(size);
        }
        String separator = (answer.endsWith(" ") || continuation.startsWith(" ")) ? "" : "\n";
        return answer + separator + continuation;
    }
}
