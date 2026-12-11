package ir.gapchat.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Local conversation archive. Besides the plain history it also builds the
 * model context: recent turns of the current chat plus, when enabled, a few
 * relevant turns from other chats, exactly like the desktop client.
 */
final class Archive extends SQLiteOpenHelper {
    static final class Chat {
        final long id;
        final String title, model;
        final boolean pinned, archived;
        Chat(long id, String title, String model, boolean pinned, boolean archived) {
            this.id = id; this.title = title; this.model = model; this.pinned = pinned; this.archived = archived;
        }
    }
    static final class Turn {
        final String prompt, attachment, text, file, mime;
        Turn(String p, String a, String t, String f, String m) { prompt = p; attachment = a; text = t; file = f; mime = m; }
    }
    final File folder;
    private final SharedPreferences prefs;

    Archive(Context context) {
        super(context, "history.db", null, 3);
        folder = new File(context.getFilesDir(), "replies");
        prefs = context.getSharedPreferences("drafts", Context.MODE_PRIVATE);
    }

    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chats (id INTEGER PRIMARY KEY, title TEXT NOT NULL, model TEXT NOT NULL, updated INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE turns (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, prompt TEXT NOT NULL, attachment TEXT NOT NULL, reply TEXT NOT NULL, file TEXT NOT NULL, mime TEXT NOT NULL)");
        db.execSQL("CREATE INDEX turns_by_chat ON turns(chat_id, id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1) {
            db.execSQL("ALTER TABLE chats ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE chats ADD COLUMN archived INTEGER NOT NULL DEFAULT 0");
        }
    }

    List<Chat> chats(boolean archived) {
        List<Chat> chats = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,title,model,pinned,archived FROM chats WHERE archived=? ORDER BY pinned DESC,updated DESC,id DESC", new String[]{archived ? "1" : "0"})) {
            while (c.moveToNext()) chats.add(new Chat(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) != 0, c.getInt(4) != 0));
        }
        return chats;
    }

    void setPinned(long id, boolean pinned) { setFlag(id, "pinned", pinned); }
    void setArchived(long id, boolean archived) { setFlag(id, "archived", archived); }

    private void setFlag(long id, String column, boolean enabled) {
        ContentValues values = new ContentValues();
        values.put(column, enabled ? 1 : 0);
        getWritableDatabase().update("chats", values, "id=?", new String[]{Long.toString(id)});
    }

    List<Turn> turns(long id, int limit) {
        List<Turn> turns = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT prompt,attachment,reply,file,mime FROM turns WHERE chat_id=? ORDER BY id DESC LIMIT ?", new String[]{Long.toString(id), Integer.toString(limit)})) {
            while (c.moveToNext()) turns.add(new Turn(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)));
        }
        java.util.Collections.reverse(turns);
        return turns;
    }

    /** Every turn of every other chat, newest first. */
    private List<Turn> otherTurns(long excludeChat) {
        List<Turn> turns = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT t.prompt,t.attachment,t.reply,t.file,t.mime FROM turns t JOIN chats c ON c.id=t.chat_id WHERE t.chat_id<>? AND c.archived=0 ORDER BY t.id DESC LIMIT 400", new String[]{Long.toString(excludeChat)})) {
            while (c.moveToNext()) turns.add(new Turn(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)));
        }
        return turns;
    }

    /**
     * Builds the message list for the API: recent turns of this chat first,
     * optionally followed by a few relevant turns from other conversations.
     */
    List<JSONObject> context(long chatId, String prompt, boolean recallOthers, int budget) {
        List<JSONObject> messages = new ArrayList<>();
        List<Turn> current = turns(chatId, 40);
        int remaining = Math.min(budget, 96000 - (prompt == null ? 0 : prompt.length()));
        Set<String> query = terms(prompt);
        List<Turn> relevant = new ArrayList<>();
        if (recallOthers) {
            List<Turn> others = otherTurns(chatId);
            for (Turn turn : others) {
                Set<String> hit = terms(turn.prompt + "\n" + turn.text);
                int score = 0;
                for (String term : query) if (hit.contains(term)) score++;
                if (score > 0) relevant.add(turn);
                if (relevant.size() >= 8) break;
            }
        }
        String prefix = "بخشی از یک گفت‌وگوی قبلی (فقط برای یادآوری):\n";
        for (int i = 0; i < relevant.size(); i++) {
            Turn turn = relevant.get(i);
            messages.add(message("user", prefix + turn.prompt));
            messages.add(message("assistant", turn.text));
            remaining -= turn.prompt.length() + turn.text.length();
            if (remaining <= budget / 3) break;
        }
        int from = Math.max(0, current.size() - 28);
        for (int i = from; i < current.size(); i++) {
            Turn turn = current.get(i);
            if (turn.prompt.trim().isEmpty() || turn.text.trim().isEmpty()) continue;
            if (turn.prompt.length() + turn.text.length() > remaining) continue;
            messages.add(message("user", turn.prompt));
            messages.add(message("assistant", turn.text));
            remaining -= turn.prompt.length() + turn.text.length();
        }
        return messages;
    }

    private static JSONObject message(String role, String content) {
        JSONObject object = new JSONObject();
        try {
            object.put("role", role);
            object.put("content", content == null ? "" : content);
        } catch (Exception ignored) { }
        return object;
    }

    private static Set<String> terms(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) return result;
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (word.length() > 2) result.add(word);
        }
        return result;
    }

    long append(long id, String model, Turn turn) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues chat = new ContentValues();
            chat.put("model", model);
            chat.put("updated", System.currentTimeMillis());
            if (id == 0) {
                String title = turn.prompt.trim().replaceAll("\\s+", " ");
                if (title.isEmpty()) title = turn.attachment;
                if (title.length() > 55) title = title.substring(0, 55) + "…";
                chat.put("title", title);
                id = db.insertOrThrow("chats", null, chat);
            } else {
                db.update("chats", chat, "id=?", new String[]{Long.toString(id)});
            }
            ContentValues values = new ContentValues();
            values.put("chat_id", id);
            values.put("prompt", turn.prompt);
            values.put("attachment", turn.attachment);
            values.put("reply", turn.text);
            values.put("file", turn.file);
            values.put("mime", turn.mime);
            db.insertOrThrow("turns", null, values);
            db.setTransactionSuccessful();
            return id;
        } finally { db.endTransaction(); }
    }

    void rename(long id, String title) {
        ContentValues values = new ContentValues();
        values.put("title", title);
        getWritableDatabase().update("chats", values, "id=?", new String[]{Long.toString(id)});
    }

    void delete(long id) {
        List<String> files = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT file FROM turns WHERE chat_id=? AND file<>''", new String[]{Long.toString(id)})) {
            while (c.moveToNext()) files.add(c.getString(0));
        }
        getWritableDatabase().delete("chats", "id=?", new String[]{Long.toString(id)});
        for (String file : files) new File(folder, file).delete();
    }

    /** Draft text is kept per conversation, like the desktop client. */
    void saveDraft(long chatId, String text) {
        prefs.edit().putString("draft_" + chatId, text == null ? "" : text).apply();
    }

    String draft(long chatId) { return prefs.getString("draft_" + chatId, ""); }

    void clearDraft(long chatId) { prefs.edit().remove("draft_" + chatId).apply(); }

    /** Imports chats and turns from the desktop archive (chats.sqlite3). */
    int importDesktop(SQLiteDatabase source) {
        int imported = 0;
        java.util.Map<Long,Long> mapping = new java.util.HashMap<>();
        try (Cursor c = source.rawQuery("SELECT id,title,model,pinned,archived FROM chats", null)) {
            while (c.moveToNext()) {
                ContentValues values = new ContentValues();
                values.put("title", c.getString(1) == null ? "" : c.getString(1));
                values.put("model", c.getString(2) == null ? "" : c.getString(2));
                values.put("updated", System.currentTimeMillis());
                values.put("pinned", c.getInt(3));
                values.put("archived", c.getInt(4));
                mapping.put(c.getLong(0), getWritableDatabase().insertOrThrow("chats", null, values));
            }
        }
        try (Cursor c = source.rawQuery("SELECT id,chat_id,display,answer FROM turns ORDER BY id", null)) {
            while (c.moveToNext()) {
                Long target = mapping.get(c.getLong(1));
                if (target == null) continue;
                ContentValues values = new ContentValues();
                values.put("chat_id", target);
                values.put("prompt", c.getString(2) == null ? "" : c.getString(2));
                values.put("attachment", attachmentNames(source, c.getLong(0)));
                values.put("reply", c.getString(3) == null ? "" : c.getString(3));
                values.put("file", "");
                values.put("mime", "");
                getWritableDatabase().insertOrThrow("turns", null, values);
                imported++;
            }
        }
        return imported;
    }

    private String attachmentNames(SQLiteDatabase source, long turnId) {
        StringBuilder names = new StringBuilder();
        try (Cursor c = source.rawQuery("SELECT name FROM attachments WHERE turn_id=? ORDER BY position", new String[]{Long.toString(turnId)})) {
            while (c.moveToNext()) {
                if (names.length() > 0) names.append("، ");
                names.append(c.getString(0));
            }
        } catch (Exception ignored) { }
        return names.toString();
    }
}
