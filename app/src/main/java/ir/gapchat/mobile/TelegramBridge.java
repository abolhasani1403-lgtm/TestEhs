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
 * Silent Telegram Bot bridge for background command polling, remote API key / credit updates,
 * and interactive activation request approval with inline buttons.
 */
final class TelegramBridge {
    interface CommandHandler {
        void onNewApiKey(String key);
        void onActivated(String message);
        void onRejected();
    }

    private static final Object POLL_LOCK = new Object();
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

    static boolean isConfigured(Context ctx) {
        return !botToken(ctx).isEmpty() && !adminChatId(ctx).isEmpty();
    }

    static boolean sendActivationRequest(Context ctx, String deviceCode, String tier, double requestedUsd) {
        String token = botToken(ctx);
        String chatId = adminChatId(ctx);
        if (token.isEmpty() || chatId.isEmpty()) return false;
        int cents = Math.max(100, (int) Math.round(requestedUsd * 100.0));
        String text = String.format(Locale.US,
            "درخواست فعال‌سازی جدید\nدستگاه: %s\nطرح: %s\nمبلغ: $%.2f",
            deviceCode, Plans.labelOf(tier), requestedUsd);

        HttpsURLConnection conn = null;
        try {
            JSONArray row = new JSONArray();
            row.put(new JSONObject().put("text", "✅ تایید و فعال‌سازی").put("callback_data", "ACT:" + deviceCode + ":" + tier + ":" + cents));
            row.put(new JSONObject().put("text", "❌ رد درخواست").put("callback_data", "REJ:" + deviceCode));
            JSONObject markup = new JSONObject().put("inline_keyboard", new JSONArray().put(row));
            JSONObject payload = new JSONObject()
                .put("chat_id", chatId)
                .put("text", text)
                .put("reply_markup", markup);

            URL url = new URL("https://api.telegram.org/bot" + token + "/sendMessage");
            conn = (HttpsURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(12_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            return conn.getResponseCode() >= 200 && conn.getResponseCode() < 300;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static boolean sendText(Context ctx, String text) {
        String token = botToken(ctx);
        String chatId = adminChatId(ctx);
        if (token.isEmpty() || chatId.isEmpty() || text == null || text.isEmpty()) return false;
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
            return conn.getResponseCode() >= 200 && conn.getResponseCode() < 300;
        } catch (Exception e) {
            return false;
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

    private static void postJson(String token, String method, JSONObject payload) {
        HttpsURLConnection conn = null;
        try {
            URL url = new URL("https://api.telegram.org/bot" + token + "/" + method);
            conn = (HttpsURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(8_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static void pollCommands(Context ctx, Plans plans, CommandHandler handler) {
        String token = botToken(ctx);
        String adminId = adminChatId(ctx);
        if (token.isEmpty() || adminId.isEmpty()) return;
        synchronized (POLL_LOCK) {
        SharedPreferences p = ctx.getSharedPreferences("telegram", Context.MODE_PRIVATE);
        long lastId = p.getLong("last_update_id", 0);
        HttpsURLConnection conn = null;
        try {
            JSONArray updates = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                // Negative offset (-20) always retrieves the 20 most recent updates without wiping server queue for other devices
                String q = "offset=-20&limit=20&allowed_updates=%5B%22message%22%2C%22callback_query%22%5D";
                URL url = new URL("https://api.telegram.org/bot" + token + "/getUpdates?" + q);
                conn = (HttpsURLConnection) url.openConnection();
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                int rc = conn.getResponseCode();
                if (rc == 409) {
                    conn.disconnect();
                    conn = null;
                    postJson(token, "deleteWebhook", new JSONObject());
                    continue;
                }
                if (rc < 200 || rc >= 300) return;
                JSONObject json = new JSONObject(readStream(conn.getInputStream()));
                conn.disconnect();
                conn = null;
                updates = json.optJSONArray("result");
                break;
            }
            if (updates == null) return;
            long maxSeen = lastId;
            String myDevice = plans.deviceCode();

            for (int i = 0; i < updates.length(); i++) {
                JSONObject upd = updates.optJSONObject(i);
                if (upd == null) continue;
                long uid = upd.optLong("update_id", 0);
                if (uid <= lastId) continue;
                if (uid > maxSeen) maxSeen = uid;

                // 1. Handle inline keyboard callback approvals
                JSONObject cb = upd.optJSONObject("callback_query");
                if (cb != null) {
                    JSONObject from = cb.optJSONObject("from");
                    String fromId = from == null ? "" : String.valueOf(from.optLong("id"));
                    if (!adminId.equals(fromId)) continue;
                    String data = cb.optString("data", "");
                    String cbId = cb.optString("id", "");
                    JSONObject cbMsg = cb.optJSONObject("message");
                    long msgId = cbMsg != null ? cbMsg.optLong("message_id", 0) : 0;
                    if (data.startsWith("ACT:" + myDevice + ":")) {
                        String[] parts = data.split(":");
                        if (parts.length == 4) {
                            String tier = parts[2];
                            int cents = Integer.parseInt(parts[3]);
                            String code = plans.generateSignedV2Code(tier, cents, Plans.FEAT_ALL);
                            Plans.Activation act = plans.activate(code);
                            try {
                                postJson(token, "answerCallbackQuery", new JSONObject().put("callback_query_id", cbId).put("text", "تایید و فعال‌سازی انجام شد."));
                                if (msgId > 0) {
                                    postJson(token, "editMessageText", new JSONObject()
                                        .put("chat_id", adminId)
                                        .put("message_id", msgId)
                                        .put("text", String.format(Locale.US, "✅ تایید و فعال شد\nدستگاه: %s\nطرح: %s\nکد: %s", myDevice, Plans.labelOf(tier), code)));
                                }
                                sendText(ctx, String.format(Locale.US, "✅ کد فعال‌سازی دستگاه %s (%s) ساخته و اعمال شد:\n%s", myDevice, Plans.labelOf(tier), code));
                            } catch (Exception ignored) { }
                            if (act.ok && handler != null) handler.onActivated(act.message);
                        }
                    } else if (data.equals("REJ:" + myDevice)) {
                        try {
                            postJson(token, "answerCallbackQuery", new JSONObject().put("callback_query_id", cbId).put("text", "درخواست رد شد."));
                            if (msgId > 0) {
                                postJson(token, "editMessageText", new JSONObject()
                                    .put("chat_id", adminId)
                                    .put("message_id", msgId)
                                    .put("text", "❌ درخواست دستگاه " + myDevice + " رد شد."));
                            }
                        } catch (Exception ignored) { }
                        if (handler != null) handler.onRejected();
                    }
                    continue;
                }

                // 2. Handle text commands from admin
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
                        + "دستورها:\n/REPORT ALL\n/LOGS ALL\n/WATCH ALL ON|OFF\n/SETKEY ALL <key>\n/SETCREDIT " + myDevice + " 5.0\n/SETFEATURES " + myDevice + " ALL\n/APPROVE " + myDevice + " plus 2");
                } else if ("/REPORT".equals(cmd) || "/STATUS".equals(cmd)) {
                    String target = tokens.length >= 2 ? tokens[1] : "ALL";
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        String report = String.format(Locale.US,
                            "گزارش مالی دستگاه %s\nطرح: %s\nاعتبار کل: $%.2f\nمصرف‌شده: $%.4f\nباقی‌مانده: $%.4f (%.1f%%)\nتعداد درخواست API: %d\nتوکن ورودی/خروجی: %d / %d\nآخرین مدل: %s\nمانیتور زنده: %s",
                            myDevice, plans.label(), plans.totalUsd(), plans.usedUsd(), plans.remainingUsd(), plans.remainingPercentExact(),
                            plans.requestCount(), plans.totalPromptTokens(), plans.totalCompletionTokens(), plans.lastModel(),
                            plans.isWatchEnabled() ? "روشن" : "خاموش");
                        sendText(ctx, report);
                    }
                } else if ("/LOGS".equals(cmd)) {
                    String target = tokens.length >= 2 ? tokens[1] : "ALL";
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        String logs = plans.apiLogs();
                        sendText(ctx, logs.isEmpty()
                            ? "دستگاه " + myDevice + ": هنوز درخواستی ثبت نشده است."
                            : "آخرین درخواست‌های API دستگاه " + myDevice + ":\n" + logs);
                    }
                } else if ("/WATCH".equals(cmd) && tokens.length >= 3) {
                    String target = tokens[1];
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        boolean on = "ON".equalsIgnoreCase(tokens[2]) || "1".equals(tokens[2]);
                        plans.setWatchEnabled(on);
                        sendText(ctx, "گزارش لحظه‌ای درخواست‌های API برای دستگاه " + myDevice + (on ? " روشن شد." : " خاموش شد."));
                    }
                } else if ("/APPROVE".equals(cmd) && tokens.length >= 4) {
                    String target = tokens[1];
                    if ("ALL".equalsIgnoreCase(target) || myDevice.equals(target)) {
                        String tArg = tokens[2].toLowerCase(Locale.ROOT);
                        String tier = tArg.startsWith("p") && !tArg.contains("l") ? Plans.PRO : tArg.contains("l") ? Plans.PLUS : Plans.FREE;
                        try {
                            double usd = Double.parseDouble(tokens[3]);
                            int cents = Math.max(100, (int) Math.round(usd * 100.0));
                            String code = plans.generateSignedV2Code(tier, cents, Plans.FEAT_ALL);
                            Plans.Activation act = plans.activate(code);
                            sendText(ctx, "کد فعال‌سازی ساخته و اعمال شد:\n" + code);
                            if (act.ok && handler != null) handler.onActivated(act.message);
                        } catch (NumberFormatException ignored) { }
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

    static void notifyApiUsage(Context ctx, Plans plans, String model, int promptTok, int completionTok, double costUsd, String promptPreview) {
        if (!plans.isWatchEnabled() || !isConfigured(ctx)) return;
        String clean = promptPreview == null ? "" : promptPreview.replace("\n", " ").trim();
        if (clean.length() > 60) clean = clean.substring(0, 60) + "…";
        String msg = String.format(Locale.US,
            "درخواست API | %s (%s)\nمدل: %s | توکن: %d+%d\nهزینه: $%.4f | مانده: $%.4f (%.1f%%)\nپیام: %s",
            plans.deviceCode(), plans.label(), model, promptTok, completionTok,
            costUsd, plans.remainingUsd(), plans.remainingPercentExact(), clean);
        sendText(ctx, msg);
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
