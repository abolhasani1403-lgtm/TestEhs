package ir.gapchat.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/**
 * Telegram Bot integration with automatic fallback to assets/telegram.json
 * (baked at build time via GitHub Secrets so settings survive uninstall/reinstall).
 */
final class TelegramBridge {
    interface CommandHandler {
        void onNewApiKey(String key);
    }

    private TelegramBridge() { }

    private static JSONObject bundledAsset(Context ctx) {
        try (InputStream in = ctx.getAssets().open("telegram.json")) {
            String raw = new String(GapApi.readLimited(in, 4096), StandardCharsets.UTF_8);
            return new JSONObject(raw);
        } catch (Exception e) {
            return null;
        }
    }

    static String botToken(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("telegram", Context.MODE_PRIVATE);
        String saved = p.getString("bot_token", "").trim();
        if (!saved.isEmpty()) return saved;
        JSONObject asset = bundledAsset(ctx);
        if (asset != null) {
            String tok = asset.optString("bot_token", "").trim();
            if (!tok.isEmpty()) return tok;
        }
        return AdminConfig.defaultTelegramToken();
    }

    static String adminChatId(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("telegram", Context.MODE_PRIVATE);
        String saved = p.getString("chat_id", "").trim();
        if (!saved.isEmpty()) return saved;
        JSONObject asset = bundledAsset(ctx);
        if (asset != null) {
            String id = asset.optString("chat_id", "").trim();
            if (!id.isEmpty()) return id;
        }
        return AdminConfig.defaultTelegramChatId();
    }

    static void saveSettings(Context ctx, String token, String chatId) {
        ctx.getSharedPreferences("telegram", Context.MODE_PRIVATE).edit()
            .putString("bot_token", token == null ? "" : token.trim())
            .putString("chat_id", chatId == null ? "" : chatId.trim())
            .apply();
    }

    static boolean isConfigured(Context ctx) {
        return !botToken(ctx).isEmpty() && !adminChatId(ctx).isEmpty();
    }

    /** Verifies bot token via getMe and sends a test message to adminChatId. Returns "OK:@username" or error text. */
    static String testConnection(Context ctx) {
        String token = botToken(ctx);
        String chatId = adminChatId(ctx);
        if (token.isEmpty()) return "توکن ربات وارد نشده است.";
        if (chatId.isEmpty()) return "شناسه چت (Chat ID) وارد نشده است.";
        HttpsURLConnection conn = null;
        try {
            URL meUrl = new URL("https://api.telegram.org/bot" + token + "/getMe");
            conn = (HttpsURLConnection) meUrl.openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            conn.disconnect();
            conn = null;
            if (code < 200 || code >= 300) {
                return "خطا در توکن ربات (" + code + "): " + extractDescription(body);
            }
            JSONObject me = new JSONObject(body).optJSONObject("result");
            String botUser = me != null ? ("@" + me.optString("username", "bot")) : "bot";

            String device = new Plans(ctx).deviceCode();
            String[] sendRes = sendTextDetailed(token, chatId,
                "اتصال دستگاه " + device + " به ربات " + botUser + " برقرار شد.\n"
                + "دستورهای قابل استفاده:\n"
                + "/REPORT ALL\n"
                + "/SETKEY ALL <key>\n"
                + "/SETCREDIT " + device + " 5.0\n"
                + "/SETFEATURES " + device + " ALL");
            if (!"OK".equals(sendRes[0])) {
                return "ربات (" + botUser + ") معتبر است، اما ارسال به چت ناموفق بود (" + sendRes[0] + "): " + sendRes[1];
            }
            return "OK:" + botUser;
        } catch (Exception e) {
            return "عدم دسترسی به api.telegram.org (فیلترشکن یا اینترنت را بررسی کنید): " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static boolean sendText(Context ctx, String text) {
        String token = botToken(ctx);
        String chatId = adminChatId(ctx);
        if (token.isEmpty() || chatId.isEmpty() || text == null || text.isEmpty()) return false;
        return "OK".equals(sendTextDetailed(token, chatId, text)[0]);
    }

    private static String[] sendTextDetailed(String token, String chatId, String text) {
        HttpsURLConnection conn = null;
        try {
            String trimmed = text.length() > 3900 ? text.substring(0, 3900) + "\n…" : text;
            String body = "chat_id=" + URLEncoder.encode(chatId, "UTF-8")
                + "&text=" + URLEncoder.encode(trimmed, "UTF-8");
            URL url = new URL("https://api.telegram.org/bot" + token + "/sendMessage");
            conn = (HttpsURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(12_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            String resp = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code >= 200 && code < 300) return new String[]{"OK", ""};
            return new String[]{String.valueOf(code), extractDescription(resp)};
        } catch (Exception e) {
            return new String[]{"ERR", String.valueOf(e.getMessage())};
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static boolean sendDocument(Context ctx, File file, String caption) {
        String token = botToken(ctx);
        String chatId = adminChatId(ctx);
        if (token.isEmpty() || chatId.isEmpty() || file == null || !file.exists()) return false;
        String boundary = "----EADBoundary" + System.currentTimeMillis();
        HttpsURLConnection conn = null;
        try {
            URL url = new URL("https://api.telegram.org/bot" + token + "/sendDocument");
            conn = (HttpsURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(25_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            try (OutputStream out = conn.getOutputStream()) {
                writeField(out, boundary, "chat_id", chatId);
                if (caption != null && !caption.isEmpty()) writeField(out, boundary, "caption", caption);
                out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(("Content-Disposition: form-data; name=\"document\"; filename=\"" + file.getName() + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                try (FileInputStream in = new FileInputStream(file)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            return conn.getResponseCode() >= 200 && conn.getResponseCode() < 300;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void writeField(OutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write((value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    static void pollCommands(Context ctx, Plans plans, CommandHandler handler) {
        String token = botToken(ctx);
        String adminId = adminChatId(ctx);
        if (token.isEmpty() || adminId.isEmpty()) return;
        SharedPreferences p = ctx.getSharedPreferences("telegram", Context.MODE_PRIVATE);
        long lastId = p.getLong("last_update_id", 0);
        HttpsURLConnection conn = null;
        try {
            String query = "limit=25" + (lastId > 0 ? "&offset=" + (lastId + 1) : "");
            URL url = new URL("https://api.telegram.org/bot" + token + "/getUpdates?" + query);
            conn = (HttpsURLConnection) url.openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return;
            JSONObject json = new JSONObject(readStream(conn.getInputStream()));
            JSONArray updates = json.optJSONArray("result");
            if (updates == null) return;
            long maxSeen = lastId;
            String myDevice = plans.deviceCode();

            for (int i = 0; i < updates.length(); i++) {
                JSONObject upd = updates.optJSONObject(i);
                if (upd == null) continue;
                long uid = upd.optLong("update_id", 0);
                if (uid <= lastId) continue;
                if (uid > maxSeen) maxSeen = uid;
                JSONObject msg = upd.optJSONObject("message");
                if (msg == null) continue;
                JSONObject chat = msg.optJSONObject("chat");
                JSONObject from = msg.optJSONObject("from");
                String chatStr = chat == null ? "" : String.valueOf(chat.optLong("id"));
                String fromStr = from == null ? "" : String.valueOf(from.optLong("id"));
                if (!adminId.equals(chatStr) && !adminId.equals(fromStr)) continue;
                String text = msg.optString("text", "").trim();
                if (text.isEmpty()) continue;

                String[] tokens = text.split("\\s+");
                String cmd = tokens[0].toUpperCase(Locale.ROOT);
                int at = cmd.indexOf('@');
                if (at > 0) cmd = cmd.substring(0, at);

                if ("/START".equals(cmd) || "/HELP".equals(cmd)) {
                    sendText(ctx, "دستگاه متصل: " + myDevice + " (" + plans.label() + ")\n"
                        + "دستورها:\n/REPORT ALL\n/SETKEY ALL <key>\n/SETCREDIT " + myDevice + " 5.0\n/SETFEATURES " + myDevice + " ALL");
                } else if ("/REPORT".equals(cmd) || "/STATUS".equals(cmd)) {
                    String target = tokens.length >= 2 ? tokens[1] : "ALL";
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        String report = String.format(Locale.US,
                            "گزارش دستگاه %s\nسطح: %s\nاعتبار کل: $%.2f\nمصرف‌شده: $%.4f\nباقی‌مانده: $%.4f (%.1f%%)\nدسترسی‌ها: 0x%X",
                            myDevice, plans.label(), plans.totalUsd(), plans.usedUsd(), plans.remainingUsd(), plans.remainingPercentExact(), plans.featuresMask());
                        sendText(ctx, report);
                    }
                } else if ("/SETKEY".equals(cmd) && tokens.length >= 3) {
                    String target = tokens[1];
                    String newKey = tokens[2];
                    if (("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) && !newKey.isEmpty()) {
                        if (handler != null) handler.onNewApiKey(newKey);
                        sendText(ctx, "کلید API روی دستگاه " + myDevice + " به‌روزرسانی شد.");
                    }
                } else if ("/SETCREDIT".equals(cmd) && tokens.length >= 3) {
                    String target = tokens[1];
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        try {
                            double usd = Double.parseDouble(tokens[2]);
                            plans.setRemoteCredit(usd);
                            sendText(ctx, String.format(Locale.US, "اعتبار دستگاه %s روی $%.2f تنظیم شد.", myDevice, usd));
                        } catch (NumberFormatException ignored) { }
                    }
                } else if ("/SETFEATURES".equals(cmd) && tokens.length >= 3) {
                    String target = tokens[1];
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        int mask = parseFeatureMask(tokens[2]);
                        plans.setRemoteFeatures(mask);
                        sendText(ctx, "دسترسی‌های دستگاه " + myDevice + " روی 0x" + Integer.toHexString(mask) + " تنظیم شد.");
                    }
                }
            }
            if (maxSeen > lastId) p.edit().putLong("last_update_id", maxSeen).apply();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStream(InputStream in) {
        if (in == null) return "";
        try (InputStream s = in; ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = s.read(chunk)) != -1) buf.write(chunk, 0, n);
            return buf.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String extractDescription(String jsonBody) {
        try {
            return new JSONObject(jsonBody).optString("description", jsonBody);
        } catch (Exception e) {
            return jsonBody == null ? "" : jsonBody;
        }
    }

    private static int parseFeatureMask(String spec) {
        if ("ALL".equalsIgnoreCase(spec)) return Plans.FEAT_ALL;
        try { return Integer.parseInt(spec, 16); } catch (NumberFormatException ignored) { }
        String u = spec.toUpperCase(Locale.ROOT);
        int mask = 0;
        if (u.contains("WEB")) mask |= Plans.FEAT_WEB;
        if (u.contains("PDF")) mask |= Plans.FEAT_PDF;
        if (u.contains("IMG")) mask |= Plans.FEAT_IMG;
        if (u.contains("TTS")) mask |= Plans.FEAT_TTS;
        if (u.contains("TG"))  mask |= Plans.FEAT_TG;
        return mask;
    }
}
