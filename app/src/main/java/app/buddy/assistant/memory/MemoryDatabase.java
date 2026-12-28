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

    /** Active full-text search backend persisted in {@code memory_meta}. */
    public enum FtsMode {
        FTS5("fts5", "FTS5"),
        FTS4("fts4", "FTS4"),
        LIKE("like", "LIKE");

        private final String dbValue;
        private final String displayLabel;

        FtsMode(String dbValue, String displayLabel) {
            this.dbValue = dbValue;
            this.displayLabel = displayLabel;
        }

        public String dbValue() {
            return dbValue;
        }

        public String displayLabel() {
            return displayLabel;
        }

        public static FtsMode fromDb(String value) {
            if (value == null) return LIKE;
            switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "fts5":
                    return FTS5;
                case "fts4":
                    return FTS4;
                default:
                    return LIKE;
            }
        }
    }

    static final String META_SCHEMA_VERSION = "schema_version";
    static final String META_FTS5_ENABLED = "fts5_enabled";
    static final String META_FTS_MODE = "fts_mode";
    static final String META_LAST_RETENTION_SWEEP = "last_retention_sweep_at";

    private static final String TAG = "MemoryDatabase";

    private volatile FtsMode ftsMode = FtsMode.LIKE;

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

        db.execSQL(
                "CREATE TABLE memory_vectors ("
                        + "memory_id INTEGER PRIMARY KEY REFERENCES memories(id) ON DELETE CASCADE,"
                        + "embedding TEXT NOT NULL"
                        + ")"
        );

        createIndexes(db);

        FtsMode mode = probeAndCreateFts(db, false);
        this.ftsMode = mode;

        long now = System.currentTimeMillis();
        putMetaInternal(db, META_SCHEMA_VERSION, String.valueOf(DB_VERSION), now);
        putMetaInternal(db, META_FTS_MODE, mode.dbValue(), now);
        putMetaInternal(db, META_FTS5_ENABLED, mode == FtsMode.FTS5 ? "1" : "0", now);
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        String modeStr = getMetaInternal(db, META_FTS_MODE);
        if (modeStr != null) {
            FtsMode stored = FtsMode.fromDb(modeStr);
            if (stored == FtsMode.LIKE && !db.isReadOnly()) {
                // Re-probe on writable open only if previously downgraded to LIKE so devices with FTS4 upgrade cleanly.
                FtsMode probed = probeAndCreateFts(db, true);
                this.ftsMode = probed;
                if (probed != FtsMode.LIKE) {
                    long now = System.currentTimeMillis();
                    putMetaInternal(db, META_FTS_MODE, probed.dbValue(), now);
                    putMetaInternal(db, META_FTS5_ENABLED, probed == FtsMode.FTS5 ? "1" : "0", now);
                }
            } else {
                this.ftsMode = stored;
            }
        } else if (!db.isReadOnly()) {
            // Upgrade path from databases created before META_FTS_MODE existed.
            FtsMode probed = probeAndCreateFts(db, true);
            this.ftsMode = probed;
            long now = System.currentTimeMillis();
            putMetaInternal(db, META_FTS_MODE, probed.dbValue(), now);
            putMetaInternal(db, META_FTS5_ENABLED, probed == FtsMode.FTS5 ? "1" : "0", now);
        } else {
            String flag = getMetaInternal(db, META_FTS5_ENABLED);
            this.ftsMode = "1".equals(flag) ? FtsMode.FTS5 : FtsMode.LIKE;
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.beginTransaction();
        try {
            // Forward-only migrations preserve user data (never DROP TABLE).
            // Future versions add `if (oldVersion < N) { ... }` blocks here.
            FtsMode mode = probeAndCreateFts(db, true);
            this.ftsMode = mode;
            long now = System.currentTimeMillis();
            putMetaInternal(db, META_FTS_MODE, mode.dbValue(), now);
            putMetaInternal(db, META_FTS5_ENABLED, mode == FtsMode.FTS5 ? "1" : "0", now);
            putMetaInternal(db, META_SCHEMA_VERSION, String.valueOf(newVersion), now);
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

    private FtsMode probeAndCreateFts(SQLiteDatabase db, boolean rebuildIfCreated) {
        if (tryCreateFts5(db, rebuildIfCreated)) {
            return FtsMode.FTS5;
        }
        if (tryCreateFts4(db, rebuildIfCreated)) {
            return FtsMode.FTS4;
        }
        Log.w(TAG, "Neither FTS5 nor FTS4 available; falling back to LIKE search");
        return FtsMode.LIKE;
    }

    private boolean tryCreateFts5(SQLiteDatabase db, boolean rebuild) {
        try {
            db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts USING fts5("
                            + "content, memory_key, tags, summary, "
                            + "content='memories', content_rowid='id', "
                            + "tokenize='unicode61 remove_diacritics 2'"
                            + ")"
            );
            // Probe bm25() availability on this SQLite runtime before trusting FTS5.
            try (Cursor c = db.rawQuery(
                    "SELECT rowid, bm25(memories_fts) FROM memories_fts LIMIT 0", null)) {
                c.moveToFirst();
            }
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
            if (rebuild) {
                db.execSQL("INSERT INTO memories_fts(memories_fts) VALUES('rebuild')");
            }
            return true;
        } catch (SQLiteException e) {
            Log.w(TAG, "FTS5 unavailable; trying FTS4 fallback", e);
            return false;
        }
    }

    private boolean tryCreateFts4(SQLiteDatabase db, boolean rebuild) {
        try {
            try {
                db.execSQL(
                        "CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts4 USING fts4("
                                + "content='memories', "
                                + "content, memory_key, tags, summary, "
                                + "tokenize=unicode61"
                                + ")"
                );
            } catch (SQLiteException tokEx) {
                // Older SQLite builds may lack unicode61 tokenizer on FTS4; retry with default simple tokenizer.
                Log.w(TAG, "FTS4 unicode61 unavailable; retrying default tokenizer", tokEx);
                db.execSQL(
                        "CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts4 USING fts4("
                                + "content='memories', "
                                + "content, memory_key, tags, summary"
                                + ")"
                );
            }
            // Verify external-content FTS4 table and matchinfo() work on this device.
            try (Cursor c = db.rawQuery(
                    "SELECT docid, matchinfo(memories_fts4, 'pcx') FROM memories_fts4 LIMIT 0", null)) {
                c.moveToFirst();
            }
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_fts4_bu "
                            + "BEFORE UPDATE OF content, memory_key, tags, summary ON memories BEGIN "
                            + "DELETE FROM memories_fts4 WHERE docid = old.id; "
                            + "END"
            );
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_fts4_bd "
                            + "BEFORE DELETE ON memories BEGIN "
                            + "DELETE FROM memories_fts4 WHERE docid = old.id; "
                            + "END"
            );
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_fts4_au "
                            + "AFTER UPDATE OF content, memory_key, tags, summary ON memories BEGIN "
                            + "INSERT INTO memories_fts4(docid, content, memory_key, tags, summary) "
                            + "VALUES (new.id, new.content, new.memory_key, new.tags, new.summary); "
                            + "END"
            );
            db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS memories_fts4_ai "
                            + "AFTER INSERT ON memories BEGIN "
                            + "INSERT INTO memories_fts4(docid, content, memory_key, tags, summary) "
                            + "VALUES (new.id, new.content, new.memory_key, new.tags, new.summary); "
                            + "END"
            );
            if (rebuild) {
                db.execSQL("INSERT INTO memories_fts4(memories_fts4) VALUES('rebuild')");
            }
            return true;
        } catch (SQLiteException e) {
            Log.w(TAG, "FTS4 unavailable; falling back to LIKE search", e);
            return false;
        }
    }

    public FtsMode ftsMode() {
        return ftsMode;
    }

    public boolean isFts5Enabled() {
        return ftsMode == FtsMode.FTS5;
    }

    public boolean isFtsIndexed() {
        return ftsMode == FtsMode.FTS5 || ftsMode == FtsMode.FTS4;
    }

    /** Package-private hook for testing FTS fallback modes deterministically. */
    void setFtsModeForTest(FtsMode mode) {
        this.ftsMode = mode != null ? mode : FtsMode.LIKE;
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
