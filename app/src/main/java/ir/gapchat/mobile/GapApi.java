package ir.gapchat.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.HashSet;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

/** Android port of the GapGPT endpoints. Only these two fixed hosts receive the key. */
final class GapApi {
    private static final String[] HOSTS = {"https://api.gapgpt.ir", "https://api.gapapi.com"};
    static final int MAX_MEDIA = 20 * 1024 * 1024;
    static final String DEFAULT_MODEL = "gpt-6-luna";
    private static final Set<String> IMAGE = new HashSet<>(Arrays.asList(
        "gapgpt/qwen-image-2.1", "gemini-2.5-flash-image", "gemini-3-pro-image-preview", "gemini-3.1-flash-lite-image",
        "gpt-image-2", "gpt-image-2.5-flare", "gpt-image-2.5-sunburst", "gpt-image-2.6-flare", "gpt-image-2.6-sunburst"));
    private static final Set<String> AUDIO = new HashSet<>(Arrays.asList("gemini-3.8-flash-tts", "gpt-4o-mini-tts"));

    static String kind(String model) { return IMAGE.contains(model) ? "image" : AUDIO.contains(model) ? "audio" : "text"; }
    static boolean usesAttachments(String model) { return kind(model).equals("text"); }
    static final class Reply {
        String text = "";
        String media = "";
        byte[] data;
    }
    static final class HttpError extends IOException {
        final int status;
        final String body;
        HttpError(int status, String body) { super("HTTP " + status); this.status = status; this.body = body; }
        boolean missingModel() {
            String b = body.toLowerCase(Locale.ROOT);
            return b.contains("model_not_found") || b.contains("model_not_available") || b.contains("unsupported_model") || b.contains("model_deprecated");
        }
    }

    static final class Call {
        private volatile boolean cancelled;
        private volatile HttpsURLConnection active;
        void cancel() { cancelled = true; HttpsURLConnection c = active; if (c != null) c.disconnect(); }
        private void check() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled");
        }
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
                if (key != null) conn.setRequestProperty("Authorization", "Bearer " + key);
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
        private byte[] post(String path, String key, JSONObject p, int limit) throws Exception {
            byte[] payload = p.toString().getBytes(StandardCharsets.UTF_8);
            for (int i = 0; ; i++) {
                try { return request(HOSTS[i] + path, key, payload, limit); }
                catch (HttpError e) { if (i > 0 || e.status != 404 || e.missingModel()) throw e; }
            }
        }
        private JSONObject json(String path, String key, JSONObject p) throws Exception {
            return new JSONObject(new String(post(path, key, p, 30 * 1024 * 1024), StandardCharsets.UTF_8));
        }
        Reply send(String key, String model, String prompt, JSONArray history, String imageUrl) throws Exception {
            if ("image".equals(kind(model))) {
                JSONObject p = new JSONObject().put("model", model).put("prompt", prompt).put("size", "1024x1024");
                JSONArray data = json("/v1/images/generations", key, p).getJSONArray("data");
                Reply reply = new Reply();
                setImage(reply, source(data.optJSONObject(0)));
                if (reply.data == null) throw new IOException("No image");
                return reply;
            }
            if ("audio".equals(kind(model))) {
                JSONObject p = new JSONObject().put("model", model).put("input", prompt).put("voice", "alloy").put("response_format", "wav");
                Reply reply = new Reply();
                reply.data = post("/v1/audio/speech", key, p, MAX_MEDIA);
                if (reply.data.length < 44 || !new String(reply.data, 0, 4, StandardCharsets.US_ASCII).equals("RIFF") ||
                    !new String(reply.data, 8, 4, StandardCharsets.US_ASCII).equals("WAVE")) throw new IOException("Invalid WAV");
                reply.media = "audio/wav";
                return reply;
            }
            Object promptContent = prompt;
            if (imageUrl != null) {
                promptContent = new JSONArray().put(new JSONObject().put("type", "text").put("text", prompt))
                    .put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject().put("url", imageUrl)));
            }
            history.put(new JSONObject().put("role", "user").put("content", promptContent));
            JSONObject p = new JSONObject().put("model", model).put("messages", history);
            String[] fields = model.startsWith("gpt-") || model.equals("o3") ? new String[]{"max_completion_tokens", "max_tokens", ""} : new String[]{"max_tokens", "max_completion_tokens", ""};
            JSONObject result = null;
            for (String field : fields) {
                if (!field.isEmpty()) p.put(field, 16384);
                try { result = json("/v1/chat/completions", key, p); break; }
                catch (HttpError e) {
                    if (field.isEmpty() || (e.status != 400 && e.status != 422) || !e.body.toLowerCase(Locale.ROOT).contains(field)) throw e;
                    p.remove(field);
                }
            }
            if (result == null) throw new IOException("Empty result");
            JSONObject first = result.getJSONArray("choices").getJSONObject(0);
            JSONObject message = first.getJSONObject("message");
            Reply reply = new Reply();
            String src = "";
            Object content = message.opt("content");
            if (content instanceof String) reply.text = (String) content;
            else if (content instanceof JSONArray) {
                JSONArray parts = (JSONArray) content;
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.optJSONObject(i);
                    if (part == null) continue;
                    if (src.isEmpty()) src = source(part);
                    String t = part.optString("text", "");
                    if (!t.isEmpty()) { if (text.length() > 0) text.append('\n'); text.append(t); }
                }
                reply.text = text.toString();
            }
            JSONArray images = message.optJSONArray("images");
            if (src.isEmpty() && images != null) src = source(images.optJSONObject(0));
            if (src.isEmpty() && reply.text.startsWith("data:image/") && !reply.text.contains("\n")) { src = reply.text; reply.text = ""; }
            if (!src.isEmpty()) {
                try { setImage(reply, src); }
                catch (IOException | IllegalArgumentException e) { check(); if (reply.text.trim().isEmpty()) throw e; }
            }
            if (reply.text.trim().isEmpty() && reply.data == null) throw new IOException("Empty answer");
            if (first.optString("finish_reason").matches("length|max_tokens|max_output_tokens|max_completion_tokens"))
                reply.text += "\n\n[پاسخ به سقف خروجی مدل رسید.]";
            return reply;
        }
        private void setImage(Reply r, String src) throws IOException {
            if (src.isEmpty()) return;
            byte[] bytes;
            if (src.startsWith("data:image/")) {
                int comma = src.indexOf(',');
                if (comma < 0 || !src.substring(0, comma).endsWith(";base64") || src.length() - comma - 1 > ((MAX_MEDIA + 2) / 3) * 4) throw new IOException("Invalid image");
                // android.util.Base64 works on the minimum Android version as well.
                bytes = android.util.Base64.decode(src.substring(comma + 1), android.util.Base64.DEFAULT);
            } else {
                bytes = request(src, null, null, MAX_MEDIA);
            }
            if (bytes.length == 0 || bytes.length > MAX_MEDIA) throw new IOException("Invalid image size");
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outMimeType == null || !bounds.outMimeType.startsWith("image/")) throw new IOException("Invalid image format");
            r.media = bounds.outMimeType;
            r.data = bytes;
        }
    }
    private static String source(JSONObject object) {
        if (object == null) return "";
        JSONObject nested = object.optJSONObject("image_url");
        if (nested != null) return nested.optString("url", "");
        String direct = object.optString("image_url", object.optString("url", ""));
        if (!direct.isEmpty()) return direct;
        String b64 = object.optString("b64_json", "");
        return b64.isEmpty() ? "" : "data:image/png;base64," + b64;
    }
    static byte[] readLimited(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) != -1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (n > max - out.size()) throw new IOException("Size limit");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
