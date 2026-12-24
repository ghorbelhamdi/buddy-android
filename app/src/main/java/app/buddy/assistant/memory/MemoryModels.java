package app.buddy.assistant.memory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Data models, enums, and pure-Java text helpers for the SQLite + FTS5 persistent memory system.
 * Java 8 compatible with zero external dependencies.
 */
public final class MemoryModels {

    private static final Set<String> STOPWORDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "a", "an", "and", "are", "as", "at", "be", "but", "by", "can", "could", "did", "do", "does",
            "for", "from", "had", "has", "have", "he", "her", "here", "him", "his", "how", "i", "if", "in",
            "into", "is", "it", "its", "just", "me", "more", "my", "no", "not", "of", "on", "or", "our",
            "out", "she", "should", "so", "some", "that", "the", "their", "them", "then", "there", "these",
            "they", "this", "to", "too", "up", "us", "was", "we", "were", "what", "when", "where", "which",
            "who", "will", "with", "would", "you", "your"
    )));

    private MemoryModels() {
    }

    public enum Category {
        PERSONAL("personal"),
        PROJECT("project"),
        AGENT("agent");

        private final String dbValue;

        Category(String dbValue) {
            this.dbValue = dbValue;
        }

        public String dbValue() {
            return dbValue;
        }

        public static Category fromDb(String value) {
            if (value == null) return PERSONAL;
            for (Category c : values()) {
                if (c.dbValue.equals(value)) return c;
            }
            throw new IllegalArgumentException("Unknown memory category: " + value);
        }
    }

    public enum SourceTrust {
        MANUAL("manual", 4),
        USER_DIRECT("user_direct", 3),
        CONVERSATION_INFERRED("conversation_inferred", 2),
        TOOL_DERIVED("tool_derived", 1);

        private final String dbValue;
        private final int rank;

        SourceTrust(String dbValue, int rank) {
            this.dbValue = dbValue;
            this.rank = rank;
        }

        public String dbValue() {
            return dbValue;
        }

        public int rank() {
            return rank;
        }

        public static SourceTrust fromDb(String value) {
            if (value == null) return CONVERSATION_INFERRED;
            for (SourceTrust t : values()) {
                if (t.dbValue.equals(value)) return t;
            }
            throw new IllegalArgumentException("Unknown source_trust: " + value);
        }
    }

    public enum Status {
        ACTIVE("active"),
        PENDING_REVIEW("pending_review"),
        SUPERSEDED("superseded"),
        EXPIRED("expired"),
        DELETED("deleted");

        private final String dbValue;

        Status(String dbValue) {
            this.dbValue = dbValue;
        }

        public String dbValue() {
            return dbValue;
        }

        public static Status fromDb(String value) {
            if (value == null) return ACTIVE;
            for (Status s : values()) {
                if (s.dbValue.equals(value)) return s;
            }
            throw new IllegalArgumentException("Unknown status: " + value);
        }
    }

    public enum SaveOutcome {
        INSERTED,
        CONFIRMED,
        MERGED,
        SUPERSEDED,
        QUARANTINED,
        REJECTED
    }

    /**
     * Retrieval scope matching the active chat context.
     * - {@code projectId == null}: no project memories matched.
     * - {@code agentId == null}: no agent memories matched.
     * - {@code incognito == true}: disables retrieval/writes for strict privacy.
     */
    public static final class MemoryScope {
        public final String projectId;
        public final String agentId;
        public final boolean incognito;

        public MemoryScope(String projectId, String agentId, boolean incognito) {
            this.projectId = normalizeNullable(projectId);
            this.agentId = normalizeNullable(agentId);
            this.incognito = incognito;
        }

        public static MemoryScope personal() {
            return new MemoryScope(null, null, false);
        }

        public static MemoryScope of(String projectId, String agentId) {
            return new MemoryScope(projectId, agentId, false);
        }

        public static MemoryScope forIncognito() {
            return new MemoryScope(null, null, true);
        }
    }

    /**
     * Authoritative record mirroring a row in the {@code memories} table.
     */
    public static final class MemoryItem {
        public long id;
        public String uuid;
        public Category category;
        public String projectId;
        public String agentId;
        public String memoryKey;
        public String tags;
        public String content;
        public String contentHash;
        public String summary;
        public SourceTrust sourceTrust;
        public Status status;
        public double importance;
        public double confidence;
        public boolean pinned;
        public int confirmCount;
        public String sourceSessionId;
        public Integer sourceMsgStart;
        public Integer sourceMsgEnd;
        public long createdAt;
        public long updatedAt;
        public long lastConfirmedAt;
        public Long lastAccessedAt;
        public Long expiresAt;
        public Long supersededBy;

        public MemoryItem() {
        }

        public MemoryItem copy() {
            MemoryItem c = new MemoryItem();
            c.id = this.id;
            c.uuid = this.uuid;
            c.category = this.category;
            c.projectId = this.projectId;
            c.agentId = this.agentId;
            c.memoryKey = this.memoryKey;
            c.tags = this.tags;
            c.content = this.content;
            c.contentHash = this.contentHash;
            c.summary = this.summary;
            c.sourceTrust = this.sourceTrust;
            c.status = this.status;
            c.importance = this.importance;
            c.confidence = this.confidence;
            c.pinned = this.pinned;
            c.confirmCount = this.confirmCount;
            c.sourceSessionId = this.sourceSessionId;
            c.sourceMsgStart = this.sourceMsgStart;
            c.sourceMsgEnd = this.sourceMsgEnd;
            c.createdAt = this.createdAt;
            c.updatedAt = this.updatedAt;
            c.lastConfirmedAt = this.lastConfirmedAt;
            c.lastAccessedAt = this.lastAccessedAt;
            c.expiresAt = this.expiresAt;
            c.supersededBy = this.supersededBy;
            return c;
        }
    }

    /**
     * Candidate memory input passed into {@link MemoryManager#save(MemoryDraft)}.
     */
    public static final class MemoryDraft {
        public Category category = Category.PERSONAL;
        public String projectId;
        public String agentId;
        public String memoryKey;
        public String tags;
        public String content;
        public String summary;
        public SourceTrust sourceTrust = SourceTrust.CONVERSATION_INFERRED;
        public double importance = 0.5;
        public double confidence = 0.7;
        public boolean pinned;
        public String sourceSessionId;
        public Integer sourceMsgStart;
        public Integer sourceMsgEnd;
        public Long expiresAt;

        public static MemoryDraft personal(String content) {
            MemoryDraft d = new MemoryDraft();
            d.category = Category.PERSONAL;
            d.content = content;
            return d;
        }

        public static MemoryDraft project(String projectId, String content) {
            MemoryDraft d = new MemoryDraft();
            d.category = Category.PROJECT;
            d.projectId = projectId;
            d.content = content;
            return d;
        }

        public static MemoryDraft agent(String agentId, String projectId, String content) {
            MemoryDraft d = new MemoryDraft();
            d.category = Category.AGENT;
            d.agentId = agentId;
            d.projectId = projectId;
            d.content = content;
            return d;
        }
    }

    /**
     * Outcome returned by {@link MemoryManager#save(MemoryDraft)}.
     */
    public static final class SaveResult {
        public final SaveOutcome outcome;
        public final MemoryItem item;
        public final Long supersededId;
        public final String reason;

        public SaveResult(SaveOutcome outcome, MemoryItem item, Long supersededId, String reason) {
            this.outcome = outcome;
            this.item = item;
            this.supersededId = supersededId;
            this.reason = reason;
        }
    }

    /**
     * Memory paired with its composite retrieval rank.
     */
    public static final class ScoredMemory {
        public final MemoryItem item;
        public final double score;
        public final double bm25Norm;
        public final boolean pinnedFloor;

        public ScoredMemory(MemoryItem item, double score, double bm25Norm, boolean pinnedFloor) {
            this.item = item;
            this.score = score;
            this.bm25Norm = bm25Norm;
            this.pinnedFloor = pinnedFloor;
        }
    }

    /**
     * Row mirroring {@code extraction_state} to keep extraction idempotent across restarts.
     */
    public static final class ExtractionState {
        public final String sessionId;
        public final int lastMsgIndex;
        public final String lastMsgHash;
        public final long lastRunAt;
        public final long lastCompactionAt;
        public final int failureCount;
        public final String lastError;

        public ExtractionState(String sessionId,
                               int lastMsgIndex,
                               String lastMsgHash,
                               long lastRunAt,
                               long lastCompactionAt,
                               int failureCount,
                               String lastError) {
            this.sessionId = sessionId;
            this.lastMsgIndex = lastMsgIndex;
            this.lastMsgHash = lastMsgHash;
            this.lastRunAt = lastRunAt;
            this.lastCompactionAt = lastCompactionAt;
            this.failureCount = failureCount;
            this.lastError = lastError;
        }
    }

    /**
     * Trims and converts blank strings to {@code null}.
     */
    public static String normalizeNullable(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Normalizes memory text for exact SHA-256 deduplication.
     */
    public static String normalizeContent(String value) {
        if (value == null) return "";
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean prevSpace = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
        }
        return sb.toString();
    }

    /**
     * Computes lowercase SHA-256 hex digest of UTF-8 bytes.
     */
    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            char[] hex = new char[digest.length * 2];
            final char[] digits = "0123456789abcdef".toCharArray();
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                hex[i * 2] = digits[v >>> 4];
                hex[i * 2 + 1] = digits[v & 0x0F];
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static boolean isStopword(String token) {
        return token != null && STOPWORDS.contains(token);
    }

    /**
     * Tokenizes text into lowercase Unicode letter/digit tokens preserving identifiers and numbers.
     */
    public static Set<String> tokenize(String text, boolean dropStopwords) {
        if (text == null || text.isEmpty()) return Collections.emptySet();
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> tokens = new LinkedHashSet<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_') {
                cur.append(c);
            } else if (cur.length() > 0) {
                addToken(tokens, cur.toString(), dropStopwords);
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) {
            addToken(tokens, cur.toString(), dropStopwords);
        }
        return tokens;
    }

    private static void addToken(Set<String> tokens, String token, boolean dropStopwords) {
        if (token.isEmpty()) return;
        if (dropStopwords && (token.length() < 2 || STOPWORDS.contains(token))) return;
        tokens.add(token);
    }

    /**
     * Computes token Jaccard similarity in {@code [0.0, 1.0]}.
     */
    public static double jaccard(Set<String> a, Set<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0.0;
        int intersection = 0;
        Set<String> smaller = a.size() <= b.size() ? a : b;
        Set<String> larger = a.size() <= b.size() ? b : a;
        for (String token : smaller) {
            if (larger.contains(token)) intersection++;
        }
        int union = a.size() + b.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / (double) union;
    }

    public static double clamp01(double value) {
        if (Double.isNaN(value) || value < 0.0) return 0.0;
        return Math.min(value, 1.0);
    }
}
