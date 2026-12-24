package app.buddy.assistant.memory;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import java.io.File;

/**
 * App-private SQLite database ({@code memory.db}) with WAL mode, foreign keys, and FTS5 index.
 * Stored outside Buddy's proot Linux filesystem.
 */
public final class MemoryDatabase extends SQLiteOpenHelper {

    public static final String DB_NAME = "memory.db";
    public static final int DB_VERSION = 1;

    static final String META_SCHEMA_VERSION = "schema_version";
    static final String META_FTS5_ENABLED = "fts5_enabled";
    static final String META_LAST_RETENTION_SWEEP = "last_retention_sweep_at";

    private static final String TAG = "MemoryDatabase";

    private volatile boolean fts5Enabled = false;

    public MemoryDatabase(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    public MemoryDatabase(Context context, String dbName) {
        super(context.getApplicationContext(), dbName, null, DB_VERSION);
    }

    public static File dbFile(Context context) {
        return context.getApplicationContext().getDatabasePath(DB_NAME);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
        db.enableWriteAheadLogging();
        try {
            db.execSQL("PRAGMA synchronous = NORMAL");
            db.execSQL("PRAGMA temp_store = MEMORY");
        } catch (SQLiteException e) {
            Log.w(TAG, "Failed to apply optional PRAGMAs", e);
        }
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE memories ("
                        + "id                INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "uuid              TEXT    NOT NULL UNIQUE,"
                        + "category          TEXT    NOT NULL CHECK (category IN ('personal', 'project', 'agent')),"
                        + "project_id        TEXT,"
                        + "agent_id          TEXT,"
                        + "memory_key        TEXT,"
                        + "tags              TEXT,"
                        + "content           TEXT    NOT NULL,"
                        + "content_hash      TEXT    NOT NULL,"
                        + "summary           TEXT,"
                        + "source_trust      TEXT    NOT NULL DEFAULT 'conversation_inferred' "
                        + "                          CHECK (source_trust IN ('manual', 'user_direct', 'conversation_inferred', 'tool_derived')),"
                        + "status            TEXT    NOT NULL DEFAULT 'active' "
                        + "                          CHECK (status IN ('active', 'pending_review', 'superseded', 'expired', 'deleted')),"
                        + "importance        REAL    NOT NULL DEFAULT 0.5 CHECK (importance >= 0.0 AND importance <= 1.0),"
                        + "confidence        REAL    NOT NULL DEFAULT 0.7 CHECK (confidence >= 0.0 AND confidence <= 1.0),"
                        + "pinned            INTEGER NOT NULL DEFAULT 0 CHECK (pinned IN (0, 1)),"
                        + "confirm_count     INTEGER NOT NULL DEFAULT 1,"
                        + "source_session_id TEXT,"
                        + "source_msg_start  INTEGER,"
                        + "source_msg_end    INTEGER,"
                        + "created_at        INTEGER NOT NULL,"
                        + "updated_at        INTEGER NOT NULL,"
                        + "last_confirmed_at INTEGER NOT NULL,"
                        + "last_accessed_at  INTEGER,"
                        + "expires_at        INTEGER,"
                        + "superseded_by     INTEGER REFERENCES memories(id) ON DELETE SET NULL"
                        + ")"
        );

        db.execSQL(
                "CREATE TABLE extraction_state ("
                        + "session_id         TEXT    PRIMARY KEY,"
                        + "last_msg_index     INTEGER NOT NULL DEFAULT 0,"
                        + "last_msg_hash      TEXT,"
                        + "last_run_at        INTEGER NOT NULL DEFAULT 0,"
                        + "last_compaction_at INTEGER NOT NULL DEFAULT 0,"
                        + "failure_count      INTEGER NOT NULL DEFAULT 0,"
                        + "last_error         TEXT"
                        + ")"
        );

        db.execSQL(
                "CREATE TABLE memory_meta ("
                        + "key        TEXT    PRIMARY KEY,"
                        + "value      TEXT    NOT NULL,"
                        + "updated_at INTEGER NOT NULL"
                        + ")"
        );

        createIndexes(db);

        boolean ftsOk = tryCreateFts5(db);
        this.fts5Enabled = ftsOk;

        long now = System.currentTimeMillis();
        putMetaInternal(db, META_SCHEMA_VERSION, String.valueOf(DB_VERSION), now);
        putMetaInternal(db, META_FTS5_ENABLED, ftsOk ? "1" : "0", now);
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        String flag = getMetaInternal(db, META_FTS5_ENABLED);
        if (flag != null) {
            this.fts5Enabled = "1".equals(flag);
        } else if (!db.isReadOnly()) {
            boolean ftsOk = tryCreateFts5(db);
            this.fts5Enabled = ftsOk;
            putMetaInternal(db, META_FTS5_ENABLED, ftsOk ? "1" : "0", System.currentTimeMillis());
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.beginTransaction();
        try {
            // Forward-only migrations preserve user data (never DROP TABLE).
            // Future versions add `if (oldVersion < N) { ... }` blocks here.
            putMetaInternal(db, META_SCHEMA_VERSION, String.valueOf(newVersion), System.currentTimeMillis());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void createIndexes(SQLiteDatabase db) {
        db.execSQL(
                "CREATE INDEX idx_memories_scope_active "
                        + "ON memories (status, category, project_id, agent_id, updated_at DESC)"
        );
        db.execSQL(
                "CREATE INDEX idx_memories_dedup "
                        + "ON memories (category, project_id, agent_id, content_hash, status)"
        );
        db.execSQL(
                "CREATE INDEX idx_memories_key_active "
                        + "ON memories (category, project_id, agent_id, memory_key, status) "
                        + "WHERE memory_key IS NOT NULL"
        );
        db.execSQL(
                "CREATE INDEX idx_memories_expiry "
                        + "ON memories (status, expires_at) "
                        + "WHERE expires_at IS NOT NULL"
        );
        db.execSQL(
                "CREATE INDEX idx_memories_source_session "
                        + "ON memories (source_session_id) "
                        + "WHERE source_session_id IS NOT NULL"
        );
    }

    private boolean tryCreateFts5(SQLiteDatabase db) {
        try {
            db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts USING fts5("
                            + "content, memory_key, tags, summary, "
                            + "content='memories', content_rowid='id', "
                            + "tokenize='unicode61 remove_diacritics 2'"
                            + ")"
            );
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_ai AFTER INSERT ON memories BEGIN "
                            + "INSERT INTO memories_fts(rowid, content, memory_key, tags, summary) "
                            + "VALUES (new.id, new.content, new.memory_key, new.tags, new.summary); "
                            + "END"
            );
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_ad AFTER DELETE ON memories BEGIN "
                            + "INSERT INTO memories_fts(memories_fts, rowid, content, memory_key, tags, summary) "
                            + "VALUES ('delete', old.id, old.content, old.memory_key, old.tags, old.summary); "
                            + "END"
            );
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_au AFTER UPDATE OF content, memory_key, tags, summary ON memories BEGIN "
                            + "INSERT INTO memories_fts(memories_fts, rowid, content, memory_key, tags, summary) "
                            + "VALUES ('delete', old.id, old.content, old.memory_key, old.tags, old.summary); "
                            + "INSERT INTO memories_fts(rowid, content, memory_key, tags, summary) "
                            + "VALUES (new.id, new.content, new.memory_key, new.tags, new.summary); "
                            + "END"
            );
            return true;
        } catch (SQLiteException e) {
            Log.w(TAG, "FTS5 unavailable; falling back to LIKE search", e);
            return false;
        }
    }

    public boolean isFts5Enabled() {
        return fts5Enabled;
    }

    /**
     * Runs {@code PRAGMA wal_checkpoint(FULL)} so {@code memory.db} is consistent before backup.
     */
    public boolean checkpointFull() {
        Cursor c = null;
        try {
            SQLiteDatabase db = getWritableDatabase();
            c = db.rawQuery("PRAGMA wal_checkpoint(FULL)", null);
            return c.moveToFirst() && c.getInt(0) == 0;
        } catch (SQLiteException e) {
            Log.w(TAG, "WAL checkpoint failed", e);
            return false;
        } finally {
            if (c != null) c.close();
        }
    }

    public String getMeta(String key, String fallback) {
        String v = getMetaInternal(getReadableDatabase(), key);
        return v != null ? v : fallback;
    }

    public void setMeta(String key, String value) {
        putMetaInternal(getWritableDatabase(), key, value, System.currentTimeMillis());
    }

    static String getMetaInternal(SQLiteDatabase db, String key) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT value FROM memory_meta WHERE key = ?", new String[]{key});
            if (c.moveToFirst()) return c.getString(0);
            return null;
        } catch (SQLiteException e) {
            return null;
        } finally {
            if (c != null) c.close();
        }
    }

    static void putMetaInternal(SQLiteDatabase db, String key, String value, long now) {
        ContentValues cv = new ContentValues(3);
        cv.put("key", key);
        cv.put("value", value);
        cv.put("updated_at", now);
        db.insertWithOnConflict("memory_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * Renames a corrupt database file (plus WAL/SHM sidecars) rather than crashing Buddy startup.
     */
    public static void quarantineCorrupt(Context context, String dbName) {
        File db = context.getApplicationContext().getDatabasePath(dbName);
        long ts = System.currentTimeMillis();
        String[] suffixes = {"", "-wal", "-shm", "-journal"};
        for (String suffix : suffixes) {
            File f = new File(db.getPath() + suffix);
            if (f.exists()) {
                File dest = new File(db.getPath() + ".corrupt." + ts + suffix);
                //noinspection ResultOfMethodCallIgnored
                f.renameTo(dest);
            }
        }
    }
}
