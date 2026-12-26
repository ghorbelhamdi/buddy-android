package app.buddy.assistant.memory;

import android.content.Context;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import app.buddy.assistant.memory.MemoryExtractor.Action;
import app.buddy.assistant.memory.MemoryExtractor.Candidate;
import app.buddy.assistant.memory.MemoryExtractor.ExtractionRequest;
import app.buddy.assistant.memory.MemoryExtractor.Fencer;
import app.buddy.assistant.memory.MemoryExtractor.LlmClient;
import app.buddy.assistant.memory.MemoryExtractor.Turn;
import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.ExtractionState;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

/**
 * Thread-safe entry point for Buddy's persistent SQLite + FTS5 memory system.
 * Owns validation, deduplication, conflict resolution, retention sweeps, and background writes.
 */
public final class MemoryManager {

    public static final int MIN_CONTENT_LEN = 8;
    public static final int MAX_CONTENT_LEN = 600;
    public static final double JACCARD_MERGE_THRESHOLD = 0.85;
    public static final double JACCARD_CONFLICT_THRESHOLD = 0.55;
    public static final double QUARANTINE_MIN_CONFIDENCE = 0.55;
    public static final double ACTIVE_MIN_CONFIDENCE = 0.65;

    private static final long ONE_DAY_MS = 24L * 60L * 60L * 1000L;
    private static final long PURGE_GRACE_MS = 30L * ONE_DAY_MS;
    private static final int DEDUP_SCAN_LIMIT = 100;
    private static final int CONSOLIDATE_SCAN_LIMIT = 500;
    private static final String TAG = "MemoryManager";

    private static final Pattern CHANGE_CUE_PATTERN = Pattern.compile(
            "(?i)\\b(moved\\s+(?:from\\b.*\\bto|to)|switched\\s+(?:from\\b.*\\bto|to)|"
                    + "changed\\s+(?:from\\b.*\\bto|to)|updated\\s+to|no\\s+longer|"
                    + "now\\s+(?:uses?|prefers?|lives?|works?)|replaced\\s+(?:with|by)|"
                    + "stopped\\s+using|instead\\s+of)\\b"
    );

    private static final Pattern LOCATION_CUE_PATTERN = Pattern.compile(
            "(?i)\\b(lives?\\s+in|living\\s+in|based\\s+in|located\\s+in|moved\\s+(?:from\\b.*\\bto|to)|home\\s+city\\s+is)\\b"
    );
    private static final Pattern TIMEZONE_CUE_PATTERN = Pattern.compile(
            "(?i)\\b(time\\s*zone|utc[+-]\\d+|gmt[+-]\\d+)\\b"
    );
    private static final Pattern THEME_CUE_PATTERN = Pattern.compile(
            "(?i)\\b(dark\\s+(?:mode|theme)|light\\s+(?:mode|theme)|ui\\s+theme|color\\s+theme)\\b"
    );
    private static final Pattern LANGUAGE_CUE_PATTERN = Pattern.compile(
            "(?i)\\b(preferred\\s+language|prefers?\\s+to\\s+speak|reply\\s+in\\s+[a-z]+|respond\\s+in\\s+[a-z]+)\\b"
    );

    private static volatile MemoryManager instance;

    private final MemoryDatabase database;
    private final MemoryRepository repository;
    private final MemoryRetriever retriever;
    private final ExecutorService worker;
    private final Object writeLock = new Object();

    public static MemoryManager get(Context context) {
        MemoryManager local = instance;
        if (local == null) {
            synchronized (MemoryManager.class) {
                local = instance;
                if (local == null) {
                    local = new MemoryManager(context.getApplicationContext(), MemoryDatabase.DB_NAME);
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * Closes and clears the singleton instance (used before restoring {@code memory.db} from backup).
     */
    public static void closeInstance() {
        synchronized (MemoryManager.class) {
            if (instance != null) {
                try {
                    instance.close();
                } catch (Exception ignored) {
                }
                instance = null;
            }
        }
    }

    /**
     * Creates an isolated manager instance (useful for tests or custom database names).
     */
    public MemoryManager(Context context, String dbName) {
        MemoryDatabase db = new MemoryDatabase(context.getApplicationContext(), dbName);
        try {
            // Ensure schema is ready and recover cleanly from corruption without crashing startup.
            db.getWritableDatabase();
        } catch (SQLiteDatabaseCorruptException e) {
            Log.e(TAG, "Corrupt memory DB detected; quarantining and recreating", e);
            try {
                db.close();
            } catch (Exception ignored) {
            }
            MemoryDatabase.quarantineCorrupt(context, dbName);
            db = new MemoryDatabase(context.getApplicationContext(), dbName);
            db.getWritableDatabase();
        }
        this.database = db;
        this.repository = new MemoryRepository(db);
        this.retriever = new MemoryRetriever(repository);
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "memory-worker");
            t.setDaemon(true);
            return t;
        });
    }

    public MemoryDatabase database() {
        return database;
    }

    public MemoryDatabase.FtsMode ftsMode() {
        return database.ftsMode();
    }

    public MemoryRepository repository() {
        return repository;
    }

    public MemoryRetriever retriever() {
        return retriever;
    }

    /**
     * Validates, deduplicates, resolves conflicts, and persists a memory candidate.
     */
    public SaveResult save(MemoryDraft draft) {
        return save(draft, System.currentTimeMillis());
    }

    public SaveResult save(MemoryDraft draft, long now) {
        if (draft == null) {
            return new SaveResult(SaveOutcome.REJECTED, null, null, "null draft");
        }
        Category category = draft.category != null ? draft.category : Category.PERSONAL;
        String projectId = normalizeScopeProject(category, draft.projectId);
        String agentId = normalizeScopeAgent(category, draft.agentId);

        if (category == Category.PROJECT && projectId == null) {
            return new SaveResult(SaveOutcome.REJECTED, null, null, "project memory requires project_id");
        }
        if (category == Category.AGENT && agentId == null) {
            return new SaveResult(SaveOutcome.REJECTED, null, null, "agent memory requires agent_id");
        }

        String content = draft.content == null ? "" : draft.content.trim();
        if (content.length() < MIN_CONTENT_LEN || content.length() > MAX_CONTENT_LEN) {
            return new SaveResult(SaveOutcome.REJECTED, null, null,
                    "content length must be " + MIN_CONTENT_LEN + ".." + MAX_CONTENT_LEN);
        }

        SourceTrust trust = draft.sourceTrust != null ? draft.sourceTrust : SourceTrust.CONVERSATION_INFERRED;
        double confidence = MemoryModels.clamp01(draft.confidence);
        double importance = MemoryModels.clamp01(draft.importance);

        Status targetStatus;
        if (trust == SourceTrust.MANUAL) {
            targetStatus = Status.ACTIVE;
        } else if (trust == SourceTrust.TOOL_DERIVED) {
            targetStatus = Status.PENDING_REVIEW;
        } else if (confidence < QUARANTINE_MIN_CONFIDENCE) {
            return new SaveResult(SaveOutcome.REJECTED, null, null, "confidence below threshold");
        } else if (confidence < ACTIVE_MIN_CONFIDENCE) {
            targetStatus = Status.PENDING_REVIEW;
        } else {
            targetStatus = Status.ACTIVE;
        }

        String memoryKey = MemoryExtractor.normalizeCanonicalKey(draft.memoryKey);
        if (memoryKey == null) {
            memoryKey = inferCanonicalKey(category, content);
        }
        String tags = MemoryModels.normalizeNullable(draft.tags);
        String summary = MemoryModels.normalizeNullable(draft.summary);
        String normalized = MemoryModels.normalizeContent(content);
        String contentHash = MemoryModels.sha256Hex(normalized);

        synchronized (writeLock) {
            // 1. Exact normalized SHA-256 dedup within the same scope.
            MemoryItem exact = repository.findByContentHash(category, projectId, agentId, contentHash);
            if (exact != null) {
                repository.reinforce(exact.id, now, 0.03);
                MemoryItem refreshed = repository.getById(exact.id);
                return new SaveResult(SaveOutcome.CONFIRMED, refreshed, null, "exact hash match");
            }

            // 2. Canonical memory_key conflict resolution (only for active writes).
            if (targetStatus == Status.ACTIVE && memoryKey != null) {
                List<MemoryItem> existingByKey = repository.findActiveByKey(category, projectId, agentId, memoryKey);
                if (!existingByKey.isEmpty()) {
                    MemoryItem incumbent = existingByKey.get(0);
                    boolean incomingWins = trust.rank() > incumbent.sourceTrust.rank()
                            || (trust.rank() == incumbent.sourceTrust.rank()
                            && confidence >= incumbent.confidence);
                    if (incomingWins) {
                        MemoryItem next = buildItem(draft, category, projectId, agentId, memoryKey,
                                tags, content, contentHash, summary, trust, Status.ACTIVE,
                                importance, confidence, now);
                        List<Long> oldIds = new ArrayList<>(existingByKey.size());
                        for (MemoryItem old : existingByKey) oldIds.add(old.id);
                        repository.insertSuperseding(next, oldIds, now);
                        return new SaveResult(SaveOutcome.SUPERSEDED, next, incumbent.id, "memory_key conflict");
                    } else {
                        return new SaveResult(SaveOutcome.REJECTED, incumbent, null,
                                "lower trust/confidence than incumbent memory_key");
                    }
                }
            }

            // 3. Near-duplicate token Jaccard check (>= 0.85) & change-cue conflict check.
            if (targetStatus == Status.ACTIVE) {
                Set<String> newTokens = MemoryModels.tokenize(content, true);
                if (!newTokens.isEmpty()) {
                    List<MemoryItem> candidates = repository.findActiveInScope(
                            category, projectId, agentId, DEDUP_SCAN_LIMIT);
                    MemoryItem bestMatch = null;
                    double bestSim = 0.0;
                    for (MemoryItem c : candidates) {
                        double sim = MemoryModels.jaccard(newTokens, MemoryModels.tokenize(c.content, true));
                        if (sim >= JACCARD_MERGE_THRESHOLD && sim > bestSim) {
                            bestSim = sim;
                            bestMatch = c;
                        }
                    }
                    if (bestMatch != null) {
                        String mergedTags = mergeTags(bestMatch.tags, tags);
                        double mergedImp = Math.max(bestMatch.importance, importance);
                        double mergedConf = Math.max(bestMatch.confidence, confidence);
                        String mergedSummary = summary != null ? summary : bestMatch.summary;
                        repository.mergeInto(bestMatch.id, content, contentHash, mergedTags,
                                mergedSummary, mergedImp, mergedConf, now);
                        MemoryItem refreshed = repository.getById(bestMatch.id);
                        return new SaveResult(SaveOutcome.MERGED, refreshed, null,
                                "jaccard similarity " + bestSim);
                    }

                    // 3b. Pre-save change-cue conflict detection when no canonical key matched.
                    if (memoryKey == null && hasChangeCue(content)) {
                        MemoryItem conflict = null;
                        double bestConflictSim = 0.0;
                        for (MemoryItem c : candidates) {
                            double sim = MemoryModels.jaccard(newTokens, MemoryModels.tokenize(c.content, true));
                            if (sim >= JACCARD_CONFLICT_THRESHOLD && sim > bestConflictSim) {
                                bestConflictSim = sim;
                                conflict = c;
                            }
                        }
                        if (conflict != null) {
                            boolean highConfidenceReplace = trust == SourceTrust.MANUAL
                                    || (trust == SourceTrust.USER_DIRECT && confidence >= 0.85)
                                    || trust.rank() > conflict.sourceTrust.rank();
                            if (highConfidenceReplace) {
                                MemoryItem next = buildItem(draft, category, projectId, agentId, null,
                                        tags, content, contentHash, summary, trust, Status.ACTIVE,
                                        importance, confidence, now);
                                repository.insertSuperseding(next, Collections.singletonList(conflict.id), now);
                                return new SaveResult(SaveOutcome.SUPERSEDED, next, conflict.id,
                                        "change-cue conflict (jaccard " + bestConflictSim + ")");
                            } else {
                                targetStatus = Status.PENDING_REVIEW;
                                String note = "[Conflict with #" + conflict.id + "]";
                                summary = summary != null ? note + " " + summary : note;
                            }
                        }
                    }
                }
            }

            // 4. Insert new row (active or quarantined as pending_review).
            MemoryItem item = buildItem(draft, category, projectId, agentId, memoryKey,
                    tags, content, contentHash, summary, trust, targetStatus,
                    importance, confidence, now);
            repository.insert(item);
            SaveOutcome outcome = targetStatus == Status.PENDING_REVIEW
                    ? SaveOutcome.QUARANTINED
                    : SaveOutcome.INSERTED;
            return new SaveResult(outcome, item, null, null);
        }
    }

    /**
     * Local, offline retrieval with asynchronous {@code last_accessed_at} updates.
     */
    public List<ScoredMemory> retrieve(MemoryScope scope, String query) {
        long now = System.currentTimeMillis();
        List<ScoredMemory> results = retriever.retrieve(scope, query, now);
        if (!results.isEmpty()) {
            final List<Long> ids = new ArrayList<>(results.size());
            for (ScoredMemory s : results) ids.add(s.item.id);
            final long accessTime = now;
            worker.execute(() -> {
                try {
                    repository.touchAccessed(ids, accessTime);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to update last_accessed_at", e);
                }
            });
        }
        return results;
    }

    public String buildContextBlock(MemoryScope scope, String query) {
        return retriever.formatContextBlock(retrieve(scope, query));
    }

    public MemoryItem getById(long id) {
        return repository.getById(id);
    }

    public List<MemoryItem> list(Category category, String projectId, String agentId, Status status, int limit) {
        return repository.list(category, projectId, agentId, status, limit);
    }

    public int countByStatus(Status status, Category category) {
        return repository.countByStatus(status, category);
    }

    public void approvePending(long id) {
        synchronized (writeLock) {
            MemoryItem item = repository.getById(id);
            if (item == null || item.status != Status.PENDING_REVIEW) return;
            long now = System.currentTimeMillis();
            if (item.memoryKey != null) {
                List<MemoryItem> activeByKey = repository.findActiveByKey(
                        item.category, item.projectId, item.agentId, item.memoryKey);
                if (!activeByKey.isEmpty()) {
                    MemoryItem updated = item.copy();
                    updated.status = Status.ACTIVE;
                    updated.updatedAt = now;
                    updated.lastConfirmedAt = now;
                    // Activate pending item and supersede existing active rows with the same key.
                    List<Long> oldIds = new ArrayList<>(activeByKey.size());
                    for (MemoryItem old : activeByKey) oldIds.add(old.id);
                    repository.setStatus(id, Status.ACTIVE, now);
                    for (Long oldId : oldIds) {
                        if (oldId != id) {
                            MemoryItem old = repository.getById(oldId);
                            if (old != null) {
                                old.status = Status.SUPERSEDED;
                                old.supersededBy = id;
                                old.updatedAt = now;
                                repository.update(old);
                            }
                        }
                    }
                    return;
                }
            }
            repository.setStatus(id, Status.ACTIVE, now);
        }
    }

    public void rejectPending(long id) {
        synchronized (writeLock) {
            repository.deleteById(id);
        }
    }

    public void pin(long id, boolean pinned) {
        synchronized (writeLock) {
            repository.setPinned(id, pinned, System.currentTimeMillis());
        }
    }

    public boolean updateContent(long id, String newContent, String newTags, String newSummary) {
        String content = newContent == null ? "" : newContent.trim();
        if (content.length() < MIN_CONTENT_LEN || content.length() > MAX_CONTENT_LEN) return false;
        synchronized (writeLock) {
            MemoryItem item = repository.getById(id);
            if (item == null) return false;
            item.content = content;
            item.contentHash = MemoryModels.sha256Hex(MemoryModels.normalizeContent(content));
            item.tags = MemoryModels.normalizeNullable(newTags);
            item.summary = MemoryModels.normalizeNullable(newSummary);
            item.updatedAt = System.currentTimeMillis();
            repository.update(item);
            return true;
        }
    }

    public int forget(long id) {
        synchronized (writeLock) {
            return repository.deleteById(id);
        }
    }

    public int clearScope(Category category, String projectId, String agentId) {
        if (category == null) return 0;
        String pId = normalizeScopeProject(category, projectId);
        String aId = normalizeScopeAgent(category, agentId);
        synchronized (writeLock) {
            return repository.deleteByScope(category, pId, aId);
        }
    }

    public int onChatDeleted(String sessionId) {
        synchronized (writeLock) {
            repository.deleteExtractionState(sessionId);
            return repository.deleteBySourceSession(sessionId);
        }
    }

    /**
     * Non-blocking hook called when a conversation run completes cleanly.
     */
    public void onRunEnded(ExtractionRequest request, LlmClient client, Fencer fencer) {
        enqueueExtraction(request, client, fencer);
    }

    /**
     * Non-blocking hook called at a compaction boundary before older context is discarded.
     */
    public void onCompaction(ExtractionRequest request, LlmClient client, Fencer fencer) {
        enqueueExtraction(request, client, fencer);
    }

    /**
     * Non-blocking hook called when Lite mode drops older exchanges from the prompt window.
     */
    public void onHistoryDropped(ExtractionRequest request, LlmClient client, Fencer fencer) {
        enqueueExtraction(request, client, fencer);
    }

    /**
     * Enqueues an immutable extraction snapshot on the single-thread {@code memory-worker} executor.
     * Always returns immediately without blocking the UI or {@code ChatHub.send()}.
     */
    public void enqueueExtraction(final ExtractionRequest request,
                                  final LlmClient client,
                                  final Fencer fencer) {
        if (request == null || request.sessionId == null || request.sessionId.isEmpty()
                || request.scope == null || request.scope.incognito || client == null) {
            return;
        }
        worker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    runRetentionSweepIfDue();
                    runExtractionSync(request, client, fencer, System.currentTimeMillis());
                } catch (Throwable t) {
                    Log.w(TAG, "Background memory extraction failed for " + request.sessionId, t);
                }
            }
        });
    }

    /**
     * Runs one idempotent extraction pass synchronously (called on {@code memory-worker} or in tests).
     */
    public int runExtractionSync(ExtractionRequest request,
                                 LlmClient client,
                                 Fencer fencer,
                                 long now) {
        if (request == null || request.sessionId == null || request.sessionId.isEmpty()
                || request.scope == null || request.scope.incognito || client == null) {
            return 0;
        }

        ExtractionState state = repository.getExtractionState(request.sessionId);
        if (state != null) {
            // Bounded backoff on repeated failures for the same session.
            if (state.failureCount > 0) {
                long backoffMs = Math.min(60L * 60L * 1000L, 60_000L << Math.min(state.failureCount - 1, 6));
                if (now - state.lastRunAt < backoffMs) return 0;
                if (state.failureCount >= 5 && request.endIndex <= state.lastMsgIndex) return 0;
            }
            if (!request.compaction
                    && request.endIndex <= state.lastMsgIndex
                    && Objects.equals(request.lastMsgHash, state.lastMsgHash)) {
                return 0;
            }
            if (request.compaction
                    && request.endIndex <= state.lastMsgIndex
                    && now - state.lastCompactionAt < 10_000L) {
                return 0;
            }
        }

        int fromIndex = 0;
        if (state != null && request.endIndex >= state.lastMsgIndex) {
            fromIndex = state.lastMsgIndex;
        }
        List<Turn> newTurns = new ArrayList<>();
        for (Turn t : request.turns) {
            if (t != null && t.index >= fromIndex) {
                newTurns.add(t);
            }
        }

        // No new signal: advance watermark without calling the LLM.
        if (!MemoryExtractor.hasSignal(newTurns)) {
            long compactionAt = request.compaction ? now : (state != null ? state.lastCompactionAt : 0L);
            saveExtractionState(new ExtractionState(
                    request.sessionId, request.endIndex, request.lastMsgHash,
                    now, compactionAt, 0, null));
            return 0;
        }

        ExtractionRequest sliced = new ExtractionRequest(
                request.sessionId,
                request.scope,
                request.ownFolder,
                newTurns,
                fromIndex,
                request.endIndex,
                request.lastMsgHash,
                request.compaction,
                request.ttlPersonalDays,
                request.ttlProjectDays,
                request.ttlAgentDays
        );

        List<MemoryItem> existing = collectExistingForScope(sliced.scope, sliced.ownFolder);
        try {
            List<Candidate> candidates = MemoryExtractor.extract(sliced, existing, client, fencer, now);
            int applied = 0;
            for (Candidate c : candidates) {
                if (c.action == Action.IGNORE || c.draft == null) continue;
                SaveResult result;
                if (c.action == Action.UPDATE && c.existingId != null) {
                    result = applyUpdate(c.existingId, c.draft, c.forceQuarantine, now);
                } else {
                    result = save(c.draft, now);
                }
                if (result.outcome != SaveOutcome.REJECTED) {
                    applied++;
                }
            }
            long compactionAt = request.compaction ? now : (state != null ? state.lastCompactionAt : 0L);
            saveExtractionState(new ExtractionState(
                    request.sessionId, request.endIndex, request.lastMsgHash,
                    now, compactionAt, 0, null));
            return applied;
        } catch (Exception e) {
            int failures = state != null ? state.failureCount + 1 : 1;
            int keepIndex = state != null ? state.lastMsgIndex : 0;
            String keepHash = state != null ? state.lastMsgHash : null;
            long keepCompaction = state != null ? state.lastCompactionAt : 0L;
            String err = e.getMessage();
            if (err != null && err.length() > 200) err = err.substring(0, 200);
            saveExtractionState(new ExtractionState(
                    request.sessionId, keepIndex, keepHash,
                    now, keepCompaction, failures, err));
            return 0;
        }
    }

    private List<MemoryItem> collectExistingForScope(MemoryScope scope, boolean ownFolder) {
        List<MemoryItem> combined = new ArrayList<>();
        combined.addAll(repository.findActiveInScope(Category.PERSONAL, null, null, 8));
        if (!ownFolder && scope.projectId != null) {
            combined.addAll(repository.findActiveInScope(Category.PROJECT, scope.projectId, null, 8));
        }
        if (scope.agentId != null) {
            String agentProject = ownFolder ? null : scope.projectId;
            combined.addAll(repository.findActiveInScope(Category.AGENT, agentProject, scope.agentId, 6));
        }
        return combined;
    }

    private SaveResult applyUpdate(long existingId, MemoryDraft draft, boolean forceQuarantine, long now) {
        if (forceQuarantine) {
            return save(draft, now);
        }
        synchronized (writeLock) {
            MemoryItem incumbent = repository.getById(existingId);
            if (incumbent == null || incumbent.status != Status.ACTIVE) {
                return save(draft, now);
            }
            Category category = draft.category != null ? draft.category : Category.PERSONAL;
            String projectId = normalizeScopeProject(category, draft.projectId);
            String agentId = normalizeScopeAgent(category, draft.agentId);
            boolean sameScope = incumbent.category == category
                    && Objects.equals(incumbent.projectId, projectId)
                    && Objects.equals(incumbent.agentId, agentId);
            if (!sameScope) {
                return save(draft, now);
            }
            String content = draft.content == null ? "" : draft.content.trim();
            if (content.length() < MIN_CONTENT_LEN || content.length() > MAX_CONTENT_LEN) {
                return new SaveResult(SaveOutcome.REJECTED, null, null, "content length out of bounds");
            }
            String contentHash = MemoryModels.sha256Hex(MemoryModels.normalizeContent(content));
            if (contentHash.equals(incumbent.contentHash)) {
                repository.reinforce(incumbent.id, now, 0.03);
                return new SaveResult(SaveOutcome.CONFIRMED, repository.getById(incumbent.id), null, "exact hash match");
            }
            SourceTrust trust = draft.sourceTrust != null ? draft.sourceTrust : SourceTrust.CONVERSATION_INFERRED;
            if (trust.rank() < incumbent.sourceTrust.rank()) {
                return new SaveResult(SaveOutcome.REJECTED, incumbent, null, "lower trust than incumbent");
            }
            MemoryItem next = buildItem(
                    draft,
                    category,
                    projectId,
                    agentId,
                    MemoryExtractor.normalizeCanonicalKey(draft.memoryKey),
                    MemoryModels.normalizeNullable(draft.tags),
                    content,
                    contentHash,
                    MemoryModels.normalizeNullable(draft.summary),
                    trust,
                    Status.ACTIVE,
                    MemoryModels.clamp01(draft.importance),
                    MemoryModels.clamp01(draft.confidence),
                    now
            );
            repository.insertSuperseding(next, Collections.singletonList(incumbent.id), now);
            return new SaveResult(SaveOutcome.SUPERSEDED, next, incumbent.id, "explicit extractor UPDATE");
        }
    }

    public int runRetentionSweepIfDue() {
        long now = System.currentTimeMillis();
        String lastStr = repository.getMeta(MemoryDatabase.META_LAST_RETENTION_SWEEP, "0");
        long last = 0L;
        try {
            last = Long.parseLong(lastStr);
        } catch (NumberFormatException ignored) {
        }
        if (now - last < ONE_DAY_MS) return 0;
        return runRetentionSweepNow(now);
    }

    public int runRetentionSweepNow(long now) {
        synchronized (writeLock) {
            int affected = repository.sweepExpired(now, now - PURGE_GRACE_MS);
            affected += consolidateDuplicates(now);
            repository.setMeta(MemoryDatabase.META_LAST_RETENTION_SWEEP, String.valueOf(now));
            return affected;
        }
    }

    /**
     * Merges near-duplicate active memories (Jaccard &gt;= {@link #JACCARD_MERGE_THRESHOLD}) within
     * each exact scope, keeping the stronger survivor and marking duplicates {@code superseded}.
     */
    public int consolidateDuplicates(long now) {
        synchronized (writeLock) {
            List<MemoryItem> active = repository.list(null, null, null, Status.ACTIVE, CONSOLIDATE_SCAN_LIMIT);
            if (active.size() < 2) return 0;

            Map<String, List<MemoryItem>> byScope = new HashMap<>();
            for (MemoryItem item : active) {
                String scopeKey = item.category.dbValue()
                        + "\u0000" + (item.projectId != null ? item.projectId : "")
                        + "\u0000" + (item.agentId != null ? item.agentId : "");
                List<MemoryItem> group = byScope.get(scopeKey);
                if (group == null) {
                    group = new ArrayList<>();
                    byScope.put(scopeKey, group);
                }
                group.add(item);
            }

            int mergedCount = 0;
            for (List<MemoryItem> group : byScope.values()) {
                if (group.size() < 2) continue;
                List<Set<String>> tokenSets = new ArrayList<>(group.size());
                for (MemoryItem item : group) {
                    tokenSets.add(MemoryModels.tokenize(item.content, true));
                }
                boolean[] consumed = new boolean[group.size()];
                for (int i = 0; i < group.size(); i++) {
                    if (consumed[i]) continue;
                    Set<String> tA = tokenSets.get(i);
                    if (tA.isEmpty()) continue;
                    MemoryItem survivor = group.get(i);
                    for (int j = i + 1; j < group.size(); j++) {
                        if (consumed[j]) continue;
                        Set<String> tB = tokenSets.get(j);
                        if (tB.isEmpty()) continue;
                        if (MemoryModels.jaccard(tA, tB) < JACCARD_MERGE_THRESHOLD) continue;

                        MemoryItem other = group.get(j);
                        boolean otherWins = isStrongerSurvivor(other, survivor);
                        MemoryItem keep = otherWins ? other : survivor;
                        MemoryItem drop = otherWins ? survivor : other;

                        String mergedTags = mergeTags(keep.tags, drop.tags);
                        String mergedSummary = keep.summary != null ? keep.summary : drop.summary;
                        double mergedImp = Math.max(keep.importance, drop.importance);
                        double mergedConf = Math.max(keep.confidence, drop.confidence);
                        repository.mergeInto(keep.id, keep.content, keep.contentHash,
                                mergedTags, mergedSummary, mergedImp, mergedConf, now);
                        keep.tags = mergedTags;
                        keep.summary = mergedSummary;
                        keep.importance = mergedImp;
                        keep.confidence = mergedConf;
                        keep.updatedAt = now;

                        drop.status = Status.SUPERSEDED;
                        drop.supersededBy = keep.id;
                        drop.updatedAt = now;
                        repository.update(drop);

                        consumed[j] = true;
                        survivor = keep;
                        if (otherWins) {
                            tA = tB;
                        }
                        mergedCount++;
                    }
                }
            }
            return mergedCount;
        }
    }

    private static boolean isStrongerSurvivor(MemoryItem a, MemoryItem b) {
        if (a.pinned != b.pinned) return a.pinned;
        if (a.sourceTrust.rank() != b.sourceTrust.rank()) {
            return a.sourceTrust.rank() > b.sourceTrust.rank();
        }
        if (a.confirmCount != b.confirmCount) return a.confirmCount > b.confirmCount;
        return a.lastConfirmedAt > b.lastConfirmedAt;
    }

    private static boolean hasChangeCue(String content) {
        return content != null && CHANGE_CUE_PATTERN.matcher(content).find();
    }

    /**
     * Infers a canonical single-value {@code memory_key} for high-signal personal facts when the
     * caller/LLM omits one (e.g. "User lives in Istanbul" / "User moved to Berlin" -&gt; "location").
     */
    static String inferCanonicalKey(Category category, String content) {
        if (category != Category.PERSONAL || content == null || content.isEmpty()) return null;
        if (LOCATION_CUE_PATTERN.matcher(content).find()) return "location";
        if (TIMEZONE_CUE_PATTERN.matcher(content).find()) return "timezone";
        if (THEME_CUE_PATTERN.matcher(content).find()) return "ui_theme";
        if (LANGUAGE_CUE_PATTERN.matcher(content).find()) return "preferred_language";
        return null;
    }

    public boolean checkpointForBackup() {
        synchronized (writeLock) {
            return database.checkpointFull();
        }
    }

    public ExtractionState getExtractionState(String sessionId) {
        return repository.getExtractionState(sessionId);
    }

    public void saveExtractionState(ExtractionState state) {
        synchronized (writeLock) {
            repository.saveExtractionState(state);
        }
    }

    public void close() {
        worker.shutdown();
        database.close();
    }

    private static MemoryItem buildItem(MemoryDraft draft,
                                        Category category,
                                        String projectId,
                                        String agentId,
                                        String memoryKey,
                                        String tags,
                                        String content,
                                        String contentHash,
                                        String summary,
                                        SourceTrust trust,
                                        Status status,
                                        double importance,
                                        double confidence,
                                        long now) {
        MemoryItem item = new MemoryItem();
        item.uuid = UUID.randomUUID().toString();
        item.category = category;
        item.projectId = projectId;
        item.agentId = agentId;
        item.memoryKey = memoryKey;
        item.tags = tags;
        item.content = content;
        item.contentHash = contentHash;
        item.summary = summary;
        item.sourceTrust = trust;
        item.status = status;
        item.importance = importance;
        item.confidence = confidence;
        item.pinned = draft.pinned;
        item.confirmCount = 1;
        item.sourceSessionId = MemoryModels.normalizeNullable(draft.sourceSessionId);
        item.sourceMsgStart = draft.sourceMsgStart;
        item.sourceMsgEnd = draft.sourceMsgEnd;
        item.createdAt = now;
        item.updatedAt = now;
        item.lastConfirmedAt = now;
        item.expiresAt = draft.expiresAt;
        return item;
    }

    private static String normalizeScopeProject(Category category, String projectId) {
        if (category == Category.PERSONAL) return null;
        return MemoryModels.normalizeNullable(projectId);
    }

    private static String normalizeScopeAgent(Category category, String agentId) {
        if (category != Category.AGENT) return null;
        return MemoryModels.normalizeNullable(agentId);
    }

    private static String mergeTags(String existingTags, String newTags) {
        if (existingTags == null || existingTags.isEmpty()) return newTags;
        if (newTags == null || newTags.isEmpty()) return existingTags;
        Set<String> merged = new java.util.LinkedHashSet<>();
        for (String t : existingTags.split("[,\\s]+")) {
            if (!t.isEmpty()) merged.add(t);
        }
        for (String t : newTags.split("[,\\s]+")) {
            if (!t.isEmpty()) merged.add(t);
        }
        StringBuilder sb = new StringBuilder();
        for (String t : merged) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(t);
        }
        return sb.toString();
    }

    /** Summary of an import operation. */
    public static final class ImportResult {
        public final int imported;
        public final int confirmed;
        public final int rejected;
        public final int totalParsed;

        public ImportResult(int imported, int confirmed, int rejected, int totalParsed) {
            this.imported = imported;
            this.confirmed = confirmed;
            this.rejected = rejected;
            this.totalParsed = totalParsed;
        }
    }

    /** Exports all active memories as a human-readable JSON document. */
    public String exportJson() throws org.json.JSONException {
        List<MemoryItem> items = repository.list(null, null, null, Status.ACTIVE, 10_000);
        return MemoryPort.exportJson(items, System.currentTimeMillis());
    }

    /** Exports all active memories as a human-readable Markdown document. */
    public String exportMarkdown() {
        List<MemoryItem> items = repository.list(null, null, null, Status.ACTIVE, 10_000);
        return MemoryPort.exportMarkdown(items, System.currentTimeMillis());
    }

    /** Imports memories from JSON or Markdown, applying secret/policy-override and length validation. */
    public ImportResult importMemories(String raw) throws org.json.JSONException {
        List<MemoryDraft> drafts = MemoryPort.parseImport(raw);
        int imported = 0;
        int confirmed = 0;
        int rejected = 0;
        long now = System.currentTimeMillis();
        for (MemoryDraft d : drafts) {
            if (d == null || d.content == null) {
                rejected++;
                continue;
            }
            if (MemoryExtractor.containsSecret(d.content)
                    || MemoryExtractor.containsSecret(d.summary)
                    || MemoryExtractor.containsSecret(d.tags)
                    || MemoryExtractor.containsPolicyOverride(d.content)
                    || MemoryExtractor.containsPolicyOverride(d.summary)
                    || MemoryExtractor.containsPolicyOverride(d.tags)) {
                rejected++;
                continue;
            }
            SaveResult res = save(d, now);
            if (res.outcome == SaveOutcome.INSERTED) {
                imported++;
            } else if (res.outcome == SaveOutcome.CONFIRMED
                    || res.outcome == SaveOutcome.MERGED
                    || res.outcome == SaveOutcome.SUPERSEDED) {
                confirmed++;
            } else {
                rejected++;
            }
        }
        return new ImportResult(imported, confirmed, rejected, drafts.size());
    }
}
