package app.buddy.assistant.memory;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.ExtractionState;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

/**
 * Low-level SQLite data access layer for {@code memories}, {@code memories_fts},
 * {@code extraction_state}, and {@code memory_meta}.
 */
public final class MemoryRepository {

    private static final String TAG = "MemoryRepository";

    private static final String COLUMNS =
            "m.id, m.uuid, m.category, m.project_id, m.agent_id, m.memory_key, m.tags, m.content, "
                    + "m.content_hash, m.summary, m.source_trust, m.status, m.importance, m.confidence, "
                    + "m.pinned, m.confirm_count, m.source_session_id, m.source_msg_start, m.source_msg_end, "
                    + "m.created_at, m.updated_at, m.last_confirmed_at, m.last_accessed_at, m.expires_at, "
                    + "m.superseded_by";

    /**
     * Raw candidate row returned by FTS5 or LIKE search before Java composite re-ranking.
     */
    public static final class SearchHit {
        public final MemoryItem item;
        public final double bm25;
        public final int likeHits;

        public SearchHit(MemoryItem item, double bm25, int likeHits) {
            this.item = item;
            this.bm25 = bm25;
            this.likeHits = likeHits;
        }
    }

    private final MemoryDatabase database;

    public MemoryRepository(MemoryDatabase database) {
        this.database = database;
    }

    public MemoryDatabase database() {
        return database;
    }

    public boolean isFts5Enabled() {
        return database.isFts5Enabled();
    }

    public boolean isFtsIndexed() {
        return database.isFtsIndexed();
    }

    public MemoryDatabase.FtsMode ftsMode() {
        return database.ftsMode();
    }

    public long insert(MemoryItem item) {
        SQLiteDatabase db = database.getWritableDatabase();
        long id = db.insertOrThrow("memories", null, toValues(item));
        item.id = id;
        saveVector(id, item.content + (item.summary != null ? " " + item.summary : ""));
        return id;
    }

    /**
     * Atomically inserts {@code newItem} and marks {@code oldIds} as superseded by it.
     */
    public long insertSuperseding(MemoryItem newItem, List<Long> oldIds, long now) {
        SQLiteDatabase db = database.getWritableDatabase();
        db.beginTransaction();
        try {
            long newId = db.insertOrThrow("memories", null, toValues(newItem));
            newItem.id = newId;
            saveVector(newId, newItem.content + (newItem.summary != null ? " " + newItem.summary : ""));
            if (oldIds != null && !oldIds.isEmpty()) {
                ContentValues cv = new ContentValues(3);
                cv.put("status", Status.SUPERSEDED.dbValue());
                cv.put("superseded_by", newId);
                cv.put("updated_at", now);
                for (Long oldId : oldIds) {
                    if (oldId != null && oldId != newId) {
                        db.update("memories", cv, "id = ?", new String[]{String.valueOf(oldId)});
                    }
                }
            }
            db.setTransactionSuccessful();
            return newId;
        } finally {
            db.endTransaction();
        }
    }

    public void update(MemoryItem item) {
        SQLiteDatabase db = database.getWritableDatabase();
        db.update("memories", toValues(item), "id = ?", new String[]{String.valueOf(item.id)});
        saveVector(item.id, item.content + (item.summary != null ? " " + item.summary : ""));
    }

    public void reinforce(long id, long now, double importanceBoost) {
        SQLiteDatabase db = database.getWritableDatabase();
        db.execSQL(
                "UPDATE memories SET "
                        + "confirm_count = confirm_count + 1, "
                        + "last_confirmed_at = ?, "
                        + "updated_at = ?, "
                        + "importance = MIN(1.0, importance + ?) "
                        + "WHERE id = ?",
                new Object[]{now, now, importanceBoost, id}
        );
    }

    public void mergeInto(long id,
                          String content,
                          String contentHash,
                          String tags,
                          String summary,
                          double importance,
                          double confidence,
                          long now) {
        SQLiteDatabase db = database.getWritableDatabase();
        ContentValues cv = new ContentValues(8);
        cv.put("content", content);
        cv.put("content_hash", contentHash);
        putNullable(cv, "tags", tags);
        putNullable(cv, "summary", summary);
        cv.put("importance", MemoryModels.clamp01(importance));
        cv.put("confidence", MemoryModels.clamp01(confidence));
        cv.put("updated_at", now);
        cv.put("last_confirmed_at", now);
        db.beginTransaction();
        try {
            db.update("memories", cv, "id = ?", new String[]{String.valueOf(id)});
            db.execSQL("UPDATE memories SET confirm_count = confirm_count + 1 WHERE id = ?",
                    new Object[]{id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        saveVector(id, content + (summary != null ? " " + summary : ""));
    }

    public void saveVector(long memoryId, String content) {
        try {
            float[] vec = MemoryEmbedding.embed(content);
            SQLiteDatabase db = database.getWritableDatabase();
            ContentValues cv = new ContentValues(2);
            cv.put("memory_id", memoryId);
            cv.put("embedding", MemoryEmbedding.serialize(vec));
            db.insertWithOnConflict("memory_vectors", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public java.util.Map<Long, float[]> fetchAllVectors() {
        SQLiteDatabase db = database.getReadableDatabase();
        java.util.Map<Long, float[]> map = new java.util.HashMap<>();
        try (Cursor c = db.rawQuery("SELECT memory_id, embedding FROM memory_vectors", null)) {
            while (c.moveToNext()) {
                long id = c.getLong(0);
                float[] vec = MemoryEmbedding.deserialize(c.getString(1));
                map.put(id, vec);
            }
        } catch (Exception ignored) {}
        return map;
    }

    public void setStatus(long id, Status status, long now) {
        SQLiteDatabase db = database.getWritableDatabase();
        ContentValues cv = new ContentValues(2);
        cv.put("status", status.dbValue());
        cv.put("updated_at", now);
        db.update("memories", cv, "id = ?", new String[]{String.valueOf(id)});
    }

    public void setPinned(long id, boolean pinned, long now) {
        SQLiteDatabase db = database.getWritableDatabase();
        ContentValues cv = new ContentValues(2);
        cv.put("pinned", pinned ? 1 : 0);
        cv.put("updated_at", now);
        db.update("memories", cv, "id = ?", new String[]{String.valueOf(id)});
    }

    public void touchAccessed(List<Long> ids, long now) {
        if (ids == null || ids.isEmpty()) return;
        SQLiteDatabase db = database.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues(1);
            cv.put("last_accessed_at", now);
            for (Long id : ids) {
                if (id != null) {
                    db.update("memories", cv, "id = ?", new String[]{String.valueOf(id)});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public MemoryItem getById(long id) {
        SQLiteDatabase db = database.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT " + COLUMNS + " FROM memories m WHERE m.id = ?",
                new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) return readItem(c);
            return null;
        }
    }

    public MemoryItem findByContentHash(Category category,
                                        String projectId,
                                        String agentId,
                                        String contentHash) {
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        where.append("m.category = ? AND m.content_hash = ? AND m.status IN ('active', 'pending_review')");
        args.add(category.dbValue());
        args.add(contentHash);
        appendExactScopeColumn(where, args, "m.project_id", projectId);
        appendExactScopeColumn(where, args, "m.agent_id", agentId);

        String sql = "SELECT " + COLUMNS + " FROM memories m WHERE " + where
                + " ORDER BY CASE m.status WHEN 'active' THEN 0 ELSE 1 END, m.updated_at DESC LIMIT 1";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            if (c.moveToFirst()) return readItem(c);
            return null;
        }
    }

    public List<MemoryItem> findActiveByKey(Category category,
                                            String projectId,
                                            String agentId,
                                            String memoryKey) {
        if (memoryKey == null) return Collections.emptyList();
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        where.append("m.category = ? AND m.memory_key = ? AND m.status = 'active'");
        args.add(category.dbValue());
        args.add(memoryKey);
        appendExactScopeColumn(where, args, "m.project_id", projectId);
        appendExactScopeColumn(where, args, "m.agent_id", agentId);

        String sql = "SELECT " + COLUMNS + " FROM memories m WHERE " + where + " ORDER BY m.updated_at DESC";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            return readAll(c);
        }
    }

    public List<MemoryItem> findActiveInScope(Category category,
                                              String projectId,
                                              String agentId,
                                              int limit) {
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        where.append("m.category = ? AND m.status = 'active'");
        args.add(category.dbValue());
        appendExactScopeColumn(where, args, "m.project_id", projectId);
        appendExactScopeColumn(where, args, "m.agent_id", agentId);
        args.add(String.valueOf(Math.max(1, limit)));

        String sql = "SELECT " + COLUMNS + " FROM memories m WHERE " + where
                + " ORDER BY m.updated_at DESC LIMIT ?";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            return readAll(c);
        }
    }

    /**
     * Scoped column-weighted FTS5 BM25 query.
     * Weights match FTS5 column order: {@code content=1.0, memory_key=2.5, tags=1.8, summary=1.4}.
     */
    public List<SearchHit> searchFts(String ftsQuery, MemoryScope scope, long now, int limit) {
        if (ftsQuery == null || ftsQuery.isEmpty() || scope == null || scope.incognito) {
            return Collections.emptyList();
        }
        MemoryDatabase.FtsMode mode = database.ftsMode();
        if (mode == MemoryDatabase.FtsMode.FTS4) {
            return searchFts4(ftsQuery, scope, now, limit);
        }
        if (mode != MemoryDatabase.FtsMode.FTS5) return Collections.emptyList();

        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        args.add(ftsQuery);
        args.add(String.valueOf(now));

        StringBuilder where = new StringBuilder();
        where.append("memories_fts MATCH ? AND m.status = 'active' ")
                .append("AND (m.expires_at IS NULL OR m.expires_at > ?) ");
        appendRetrievalScopeFilter(where, args, scope);
        args.add(String.valueOf(Math.max(1, limit)));

        String sql = "SELECT " + COLUMNS + ", bm25(memories_fts, 1.0, 2.5, 1.8, 1.4) AS bm25_score "
                + "FROM memories_fts "
                + "JOIN memories m ON m.id = memories_fts.rowid "
                + "WHERE " + where
                + " ORDER BY bm25_score LIMIT ?";

        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            List<SearchHit> hits = new ArrayList<>(c.getCount());
            int bm25Idx = c.getColumnIndex("bm25_score");
            while (c.moveToNext()) {
                double bm25 = bm25Idx >= 0 ? c.getDouble(bm25Idx) : 0.0;
                hits.add(new SearchHit(readItem(c), bm25, 0));
            }
            return hits;
        } catch (SQLiteException e) {
            Log.w(TAG, "FTS5 query failed for: " + ftsQuery, e);
            return Collections.emptyList();
        }
    }

    /**
     * Indexed FTS4 search using {@code matchinfo(memories_fts4, 'pcx')} to approximate
     * column-weighted BM25 (lower/more negative score is better, matching FTS5 convention).
     */
    public List<SearchHit> searchFts4(String ftsQuery, MemoryScope scope, long now, int limit) {
        if (ftsQuery == null || ftsQuery.isEmpty() || scope == null || scope.incognito) {
            return Collections.emptyList();
        }
        int safeLimit = Math.max(1, limit);
        int candidateLimit = Math.max(safeLimit * 4, 96);
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        args.add(ftsQuery);
        args.add(String.valueOf(now));

        StringBuilder where = new StringBuilder();
        where.append("memories_fts4 MATCH ? AND m.status = 'active' ")
                .append("AND (m.expires_at IS NULL OR m.expires_at > ?) ");
        appendRetrievalScopeFilter(where, args, scope);
        args.add(String.valueOf(candidateLimit));

        String sql = "SELECT " + COLUMNS + ", matchinfo(memories_fts4, 'pcx') AS mi "
                + "FROM memories_fts4 "
                + "JOIN memories m ON m.id = memories_fts4.docid "
                + "WHERE " + where
                + " LIMIT ?";

        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            List<SearchHit> hits = new ArrayList<>(c.getCount());
            int miIdx = c.getColumnIndex("mi");
            while (c.moveToNext()) {
                byte[] mi = miIdx >= 0 && !c.isNull(miIdx) ? c.getBlob(miIdx) : null;
                double negBm25 = computeFts4NegativeBm25(mi);
                hits.add(new SearchHit(readItem(c), negBm25, 0));
            }
            hits.sort(java.util.Comparator.comparingDouble(h -> h.bm25));
            if (hits.size() > safeLimit) {
                return new ArrayList<>(hits.subList(0, safeLimit));
            }
            return hits;
        } catch (SQLiteException e) {
            Log.w(TAG, "FTS4 query failed for: " + ftsQuery, e);
            return Collections.emptyList();
        }
    }

    /**
     * Computes a negative column-weighted score (lower is better) from SQLite FTS4
     * {@code matchinfo(table, 'pcx')} binary output. Avoids the expensive {@code 'a'}/{@code 'l'}
     * full-corpus stats scan of {@code 'pcnalx'} so scoped queries stay fast on mobile SQLite.
     * Column weights match FTS5: content=1.0, memory_key=2.5, tags=1.8, summary=1.4.
     */
    private static double computeFts4NegativeBm25(byte[] blob) {
        if (blob == null || blob.length < 8 || (blob.length & 3) != 0) return 0.0;
        final double[] weights = {1.0, 2.5, 1.8, 1.4};
        final double k1 = 1.2;

        int numInts = blob.length / 4;
        int phrases = readLeInt(blob, 0);
        int cols = readLeInt(blob, 4);
        if (phrases <= 0 || cols <= 0) return 0.0;
        int xOffset = 2;
        int expectedInts = xOffset + 3 * phrases * cols;
        if (numInts < expectedInts) return 0.0;

        double score = 0.0;
        for (int p = 0; p < phrases; p++) {
            for (int col = 0; col < cols; col++) {
                int base = (xOffset + (p * cols + col) * 3) * 4;
                int hitsThisRow = readLeInt(blob, base);
                if (hitsThisRow <= 0) continue;
                int docsWithHit = Math.max(1, readLeInt(blob, base + 8));
                double tf = (hitsThisRow * (k1 + 1.0)) / (hitsThisRow + k1);
                double idf = 1.0 / Math.log(1.0 + docsWithHit + Math.E);
                double w = col < weights.length ? weights[col] : 1.0;
                score += w * idf * tf;
            }
        }
        return -score;
    }

    private static int readLeInt(byte[] buf, int offset) {
        return (buf[offset] & 0xFF)
                | ((buf[offset + 1] & 0xFF) << 8)
                | ((buf[offset + 2] & 0xFF) << 16)
                | ((buf[offset + 3] & 0xFF) << 24);
    }

    /**
     * Fallback normalized token {@code LIKE} search when FTS5 is unavailable on a device.
     */
    public List<SearchHit> searchLike(List<String> tokens, MemoryScope scope, long now, int limit) {
        if (tokens == null || tokens.isEmpty() || scope == null || scope.incognito) {
            return Collections.emptyList();
        }
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(now));

        StringBuilder where = new StringBuilder();
        where.append("m.status = 'active' AND (m.expires_at IS NULL OR m.expires_at > ?) ");
        appendRetrievalScopeFilter(where, args, scope);
        where.append(" AND (");
        int maxTokens = Math.min(tokens.size(), 8);
        for (int i = 0; i < maxTokens; i++) {
            if (i > 0) where.append(" OR ");
            String pattern = "%" + escapeLike(tokens.get(i)) + "%";
            where.append("(LOWER(m.content) LIKE ? ESCAPE '\\' ")
                    .append("OR LOWER(COALESCE(m.tags, '')) LIKE ? ESCAPE '\\' ")
                    .append("OR LOWER(COALESCE(m.memory_key, '')) LIKE ? ESCAPE '\\' ")
                    .append("OR LOWER(COALESCE(m.summary, '')) LIKE ? ESCAPE '\\')");
            args.add(pattern);
            args.add(pattern);
            args.add(pattern);
            args.add(pattern);
        }
        where.append(")");
        args.add(String.valueOf(Math.max(1, limit)));

        String sql = "SELECT " + COLUMNS + " FROM memories m WHERE " + where
                + " ORDER BY m.pinned DESC, m.importance DESC, m.last_confirmed_at DESC LIMIT ?";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            List<SearchHit> hits = new ArrayList<>(c.getCount());
            while (c.moveToNext()) {
                MemoryItem item = readItem(c);
                String haystack = (item.content + " " + nonNull(item.memoryKey) + " "
                        + nonNull(item.tags) + " " + nonNull(item.summary)).toLowerCase(java.util.Locale.ROOT);
                int matchCount = 0;
                for (int i = 0; i < maxTokens; i++) {
                    if (haystack.contains(tokens.get(i))) matchCount++;
                }
                hits.add(new SearchHit(item, 0.0, matchCount));
            }
            return hits;
        }
    }

    /**
     * Fetches pinned or high-importance ({@code >= 0.8}) active memories in the active scope.
     */
    public List<MemoryItem> fetchPinnedAndCore(MemoryScope scope, long now, int limit) {
        if (scope == null || scope.incognito || limit <= 0) return Collections.emptyList();
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(now));

        StringBuilder where = new StringBuilder();
        where.append("m.status = 'active' AND (m.expires_at IS NULL OR m.expires_at > ?) ")
                .append("AND (m.pinned = 1 OR m.importance >= 0.8) ");
        appendRetrievalScopeFilter(where, args, scope);
        args.add(String.valueOf(limit));

        String sql = "SELECT " + COLUMNS + " FROM memories m WHERE " + where
                + " ORDER BY m.pinned DESC, m.importance DESC, m.last_confirmed_at DESC LIMIT ?";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            return readAll(c);
        }
    }

    /**
     * General filtered listing for UI, review queues, and tests.
     */
    public List<MemoryItem> list(Category category,
                                 String projectId,
                                 String agentId,
                                 Status status,
                                 int limit) {
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder("1=1");
        if (category != null) {
            where.append(" AND m.category = ?");
            args.add(category.dbValue());
        }
        if (projectId != null) {
            where.append(" AND m.project_id = ?");
            args.add(projectId);
        }
        if (agentId != null) {
            where.append(" AND m.agent_id = ?");
            args.add(agentId);
        }
        if (status != null) {
            where.append(" AND m.status = ?");
            args.add(status.dbValue());
        }
        args.add(String.valueOf(Math.max(1, limit)));

        String sql = "SELECT " + COLUMNS + " FROM memories m WHERE " + where
                + " ORDER BY m.pinned DESC, m.updated_at DESC LIMIT ?";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
            return readAll(c);
        }
    }

    public int deleteById(long id) {
        SQLiteDatabase db = database.getWritableDatabase();
        return db.delete("memories", "id = ?", new String[]{String.valueOf(id)});
    }

    public int deleteByScope(Category category, String projectId, String agentId) {
        SQLiteDatabase db = database.getWritableDatabase();
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder("category = ?");
        args.add(category.dbValue());
        appendExactScopeColumn(where, args, "project_id", projectId);
        appendExactScopeColumn(where, args, "agent_id", agentId);
        return db.delete("memories", where.toString(), args.toArray(new String[0]));
    }

    public int deleteBySourceSession(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) return 0;
        SQLiteDatabase db = database.getWritableDatabase();
        return db.delete("memories", "source_session_id = ?", new String[]{sessionId});
    }

    /**
     * Marks overdue active memories as {@code expired} and purges old expired/deleted rows.
     *
     * @return total rows affected (expired + purged).
     */
    public int sweepExpired(long now, long purgeBeforeMs) {
        SQLiteDatabase db = database.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues(2);
            cv.put("status", Status.EXPIRED.dbValue());
            cv.put("updated_at", now);
            int expired = db.update(
                    "memories",
                    cv,
                    "status = 'active' AND expires_at IS NOT NULL AND expires_at <= ?",
                    new String[]{String.valueOf(now)}
            );
            int purged = db.delete(
                    "memories",
                    "status IN ('expired', 'deleted') AND updated_at < ?",
                    new String[]{String.valueOf(purgeBeforeMs)}
            );
            db.setTransactionSuccessful();
            return expired + purged;
        } finally {
            db.endTransaction();
        }
    }

    public int countByStatus(Status status, Category category) {
        SQLiteDatabase db = database.getReadableDatabase();
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder("status = ?");
        args.add(status.dbValue());
        if (category != null) {
            where.append(" AND category = ?");
            args.add(category.dbValue());
        }
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM memories WHERE " + where,
                args.toArray(new String[0]))) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public ExtractionState getExtractionState(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) return null;
        SQLiteDatabase db = database.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT session_id, last_msg_index, last_msg_hash, last_run_at, "
                        + "last_compaction_at, failure_count, last_error "
                        + "FROM extraction_state WHERE session_id = ?",
                new String[]{sessionId})) {
            if (!c.moveToFirst()) return null;
            return new ExtractionState(
                    c.getString(0),
                    c.getInt(1),
                    c.isNull(2) ? null : c.getString(2),
                    c.getLong(3),
                    c.getLong(4),
                    c.getInt(5),
                    c.isNull(6) ? null : c.getString(6)
            );
        }
    }

    public void saveExtractionState(ExtractionState state) {
        if (state == null || state.sessionId == null || state.sessionId.isEmpty()) return;
        SQLiteDatabase db = database.getWritableDatabase();
        ContentValues cv = new ContentValues(7);
        cv.put("session_id", state.sessionId);
        cv.put("last_msg_index", state.lastMsgIndex);
        putNullable(cv, "last_msg_hash", state.lastMsgHash);
        cv.put("last_run_at", state.lastRunAt);
        cv.put("last_compaction_at", state.lastCompactionAt);
        cv.put("failure_count", state.failureCount);
        putNullable(cv, "last_error", state.lastError);
        db.insertWithOnConflict("extraction_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void deleteExtractionState(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) return;
        SQLiteDatabase db = database.getWritableDatabase();
        db.delete("extraction_state", "session_id = ?", new String[]{sessionId});
    }

    public String getMeta(String key, String fallback) {
        return database.getMeta(key, fallback);
    }

    public void setMeta(String key, String value) {
        database.setMeta(key, value);
    }

    private static void appendExactScopeColumn(StringBuilder where, List<String> args, String col, String val) {
        if (val == null) {
            where.append(" AND ").append(col).append(" IS NULL");
        } else {
            where.append(" AND ").append(col).append(" = ?");
            args.add(val);
        }
    }

    /**
     * Strict isolation filter:
     * - {@code personal}: always eligible (project_id IS NULL, agent_id IS NULL).
     * - {@code project}: eligible only when {@code scope.projectId} matches {@code m.project_id}.
     * - {@code agent}: eligible only when {@code scope.agentId} matches {@code m.agent_id}
     *   and {@code m.project_id} is either NULL or matches {@code scope.projectId}.
     */
    private static void appendRetrievalScopeFilter(StringBuilder where, List<String> args, MemoryScope scope) {
        where.append("AND ((m.category = 'personal' AND m.project_id IS NULL AND m.agent_id IS NULL)");
        if (scope.projectId != null) {
            where.append(" OR (m.category = 'project' AND m.project_id = ? AND m.agent_id IS NULL)");
            args.add(scope.projectId);
        }
        if (scope.agentId != null) {
            where.append(" OR (m.category = 'agent' AND m.agent_id = ?");
            args.add(scope.agentId);
            if (scope.projectId != null) {
                where.append(" AND (m.project_id IS NULL OR m.project_id = ?)");
                args.add(scope.projectId);
            } else {
                where.append(" AND m.project_id IS NULL");
            }
            where.append(")");
        }
        where.append(")");
    }

    private static ContentValues toValues(MemoryItem item) {
        ContentValues cv = new ContentValues(25);
        cv.put("uuid", item.uuid);
        cv.put("category", item.category.dbValue());
        putNullable(cv, "project_id", item.projectId);
        putNullable(cv, "agent_id", item.agentId);
        putNullable(cv, "memory_key", item.memoryKey);
        putNullable(cv, "tags", item.tags);
        cv.put("content", item.content);
        cv.put("content_hash", item.contentHash);
        putNullable(cv, "summary", item.summary);
        cv.put("source_trust", item.sourceTrust.dbValue());
        cv.put("status", item.status.dbValue());
        cv.put("importance", MemoryModels.clamp01(item.importance));
        cv.put("confidence", MemoryModels.clamp01(item.confidence));
        cv.put("pinned", item.pinned ? 1 : 0);
        cv.put("confirm_count", Math.max(1, item.confirmCount));
        putNullable(cv, "source_session_id", item.sourceSessionId);
        if (item.sourceMsgStart == null) cv.putNull("source_msg_start");
        else cv.put("source_msg_start", item.sourceMsgStart);
        if (item.sourceMsgEnd == null) cv.putNull("source_msg_end");
        else cv.put("source_msg_end", item.sourceMsgEnd);
        cv.put("created_at", item.createdAt);
        cv.put("updated_at", item.updatedAt);
        cv.put("last_confirmed_at", item.lastConfirmedAt);
        if (item.lastAccessedAt == null) cv.putNull("last_accessed_at");
        else cv.put("last_accessed_at", item.lastAccessedAt);
        if (item.expiresAt == null) cv.putNull("expires_at");
        else cv.put("expires_at", item.expiresAt);
        if (item.supersededBy == null) cv.putNull("superseded_by");
        else cv.put("superseded_by", item.supersededBy);
        return cv;
    }

    private static List<MemoryItem> readAll(Cursor c) {
        List<MemoryItem> list = new ArrayList<>(c.getCount());
        while (c.moveToNext()) {
            list.add(readItem(c));
        }
        return list;
    }

    private static MemoryItem readItem(Cursor c) {
        MemoryItem item = new MemoryItem();
        item.id = c.getLong(0);
        item.uuid = c.getString(1);
        item.category = Category.fromDb(c.getString(2));
        item.projectId = c.isNull(3) ? null : c.getString(3);
        item.agentId = c.isNull(4) ? null : c.getString(4);
        item.memoryKey = c.isNull(5) ? null : c.getString(5);
        item.tags = c.isNull(6) ? null : c.getString(6);
        item.content = c.getString(7);
        item.contentHash = c.getString(8);
        item.summary = c.isNull(9) ? null : c.getString(9);
        item.sourceTrust = SourceTrust.fromDb(c.getString(10));
        item.status = Status.fromDb(c.getString(11));
        item.importance = c.getDouble(12);
        item.confidence = c.getDouble(13);
        item.pinned = c.getInt(14) != 0;
        item.confirmCount = c.getInt(15);
        item.sourceSessionId = c.isNull(16) ? null : c.getString(16);
        item.sourceMsgStart = c.isNull(17) ? null : c.getInt(17);
        item.sourceMsgEnd = c.isNull(18) ? null : c.getInt(18);
        item.createdAt = c.getLong(19);
        item.updatedAt = c.getLong(20);
        item.lastConfirmedAt = c.getLong(21);
        item.lastAccessedAt = c.isNull(22) ? null : c.getLong(22);
        item.expiresAt = c.isNull(23) ? null : c.getLong(23);
        item.supersededBy = c.isNull(24) ? null : c.getLong(24);
        return item;
    }

    private static void putNullable(ContentValues cv, String key, String value) {
        if (value == null) cv.putNull(key);
        else cv.put(key, value);
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static String escapeLike(String token) {
        return token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
