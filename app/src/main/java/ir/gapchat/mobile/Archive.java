package ir.gapchat.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

final class Archive extends SQLiteOpenHelper {
    static final class Chat {
        final long id;
        final String title, model;
        final boolean pinned, archived;
        Chat(long id, String title, String model, boolean pinned, boolean archived) {
            this.id=id; this.title=title; this.model=model; this.pinned=pinned; this.archived=archived;
        }
    }
    static final class Turn {
        final String prompt, attachment, text, file, mime;
        Turn(String p, String a, String t, String f, String m) { prompt=p; attachment=a; text=t; file=f; mime=m; }
    }
    final File folder;
    Archive(Context context) {
        super(context, "history.db", null, 2);
        folder = new File(context.getFilesDir(), "replies");
    }
    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chats (id INTEGER PRIMARY KEY, title TEXT NOT NULL, model TEXT NOT NULL, updated INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE turns (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, prompt TEXT NOT NULL, attachment TEXT NOT NULL, reply TEXT NOT NULL, file TEXT NOT NULL, mime TEXT NOT NULL)");
        db.execSQL("CREATE INDEX turns_by_chat ON turns(chat_id, id)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion != 1 || newVersion != 2) throw new IllegalStateException("Unknown history version");
        db.execSQL("ALTER TABLE chats ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE chats ADD COLUMN archived INTEGER NOT NULL DEFAULT 0");
    }
    List<Chat> chats(boolean archived) {
        List<Chat> chats = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,title,model,pinned,archived FROM chats WHERE archived=? ORDER BY pinned DESC,updated DESC,id DESC", new String[]{archived ? "1" : "0"})) {
            while (c.moveToNext()) chats.add(new Chat(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3)!=0, c.getInt(4)!=0));
        }
        return chats;
    }
    void setPinned(long id, boolean pinned) { setFlag(id, "pinned", pinned); }
    void setArchived(long id, boolean archived) { setFlag(id, "archived", archived); }
    private void setFlag(long id, String column, boolean enabled) {
        ContentValues values = new ContentValues(); values.put(column, enabled ? 1 : 0);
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
            values.put("chat_id", id); values.put("prompt", turn.prompt); values.put("attachment", turn.attachment);
            values.put("reply", turn.text); values.put("file", turn.file); values.put("mime", turn.mime);
            db.insertOrThrow("turns", null, values);
            db.setTransactionSuccessful();
            return id;
        } finally { db.endTransaction(); }
    }
    void rename(long id, String title) {
        ContentValues v = new ContentValues(); v.put("title", title);
        getWritableDatabase().update("chats", v, "id=?", new String[]{Long.toString(id)});
    }
    void delete(long id) {
        List<String> files = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT file FROM turns WHERE chat_id=? AND file<>''", new String[]{Long.toString(id)})) {
            while (c.moveToNext()) files.add(c.getString(0));
        }
        getWritableDatabase().delete("chats", "id=?", new String[]{Long.toString(id)});
        for (String file : files) new File(folder, file).delete();
    }
}
