package app.buddy.assistant.memory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryRepository.SearchHit;

/**
 * Pure-Java FTS5 query planner, composite re-ranker, diversity filter, and byte-budget formatter.
 * Zero external dependencies and 100% offline.
 */
public final class MemoryRetriever {

    public static final int MAX_MEMORIES = 8;
    public static final int MAX_CONTEXT_BYTES = 2_400;
    public static final int MAX_PINNED_SLOTS = 3;
    public static final int CANDIDATE_LIMIT = 32;
    public static final double DIVERSITY_JACCARD_THRESHOLD = 0.70;
    public static final double MIN_RELEVANCE_SCORE = 0.15;

    private static final double MS_PER_DAY = 86_400_000.0;
    private static final double LOG1P_FIVE = Math.log1p(5.0);
    private static final int MAX_QUERY_TOKENS = 10;

    private static final Map<String, List<String>> ALIASES = buildAliases();

    private final MemoryRepository repository;

    public MemoryRetriever(MemoryRepository repository) {
        this.repository = repository;
    }

    /**
     * Retrieves up to {@link #MAX_MEMORIES} active, non-expired memories relevant to {@code query}
     * within {@code scope}. Returns an empty list for incognito scopes.
     */
    public List<ScoredMemory> retrieve(MemoryScope scope, String query) {
        return retrieve(scope, query, System.currentTimeMillis());
    }

    public List<ScoredMemory> retrieve(MemoryScope scope, String query, long now) {
        if (scope == null || scope.incognito) return Collections.emptyList();

        List<String> tokens = extractMeaningfulTokens(query);
        List<MemoryItem> pinnedPool = repository.fetchPinnedAndCore(scope, now, MAX_PINNED_SLOTS * 2);

        List<ScoredMemory> rankedMatches = Collections.emptyList();
        if (!tokens.isEmpty()) {
            List<SearchHit> hits;
            boolean useFts = repository.isFtsIndexed();
            if (useFts) {
                String ftsQuery = buildFtsQuery(tokens);
                hits = repository.searchFts(ftsQuery, scope, now, CANDIDATE_LIMIT);
            } else {
                hits = repository.searchLike(expandForLike(tokens), scope, now, CANDIDATE_LIMIT);
            }
            float[] queryEmb = MemoryEmbedding.embed(query);
            java.util.Map<Long, float[]> vectors = repository.fetchAllVectors();
            rankedMatches = scoreHits(hits, tokens.size(), useFts, now, queryEmb, vectors);
        }

        // Reserve up to MAX_PINNED_SLOTS for pinned/core memories in scope.
        List<ScoredMemory> selected = new ArrayList<>(MAX_MEMORIES);
        Set<Long> seenIds = new HashSet<>();
        List<Set<String>> selectedTokenSets = new ArrayList<>(MAX_MEMORIES);

        int pinnedAdded = 0;
        for (MemoryItem item : pinnedPool) {
            if (pinnedAdded >= MAX_PINNED_SLOTS || selected.size() >= MAX_MEMORIES) break;
            if (!seenIds.add(item.id)) continue;
            Set<String> itemTokens = MemoryModels.tokenize(item.content, true);
            if (isTooSimilar(itemTokens, selectedTokenSets)) continue;
            double score = 0.20 * item.importance
                    + 0.15 * recencyDecay(item.lastConfirmedAt, now)
                    + 0.10 * confirmBoost(item.confirmCount)
                    + (item.pinned ? 0.55 : 0.35);
            selected.add(new ScoredMemory(item, score, 0.0, true));
            selectedTokenSets.add(itemTokens);
            pinnedAdded++;
        }

        // Fill remaining slots with top diversity-filtered query matches.
        for (ScoredMemory match : rankedMatches) {
            if (selected.size() >= MAX_MEMORIES) break;
            if (match.score < MIN_RELEVANCE_SCORE) continue;
            if (!seenIds.add(match.item.id)) continue;
            Set<String> itemTokens = MemoryModels.tokenize(match.item.content, true);
            if (isTooSimilar(itemTokens, selectedTokenSets)) continue;
            selected.add(match);
            selectedTokenSets.add(itemTokens);
        }

        // Sort final selection cleanly: pinned floor first (by score), then matches (by score).
        selected.sort((a, b) -> {
            if (a.pinnedFloor != b.pinnedFloor) return a.pinnedFloor ? -1 : 1;
            return Double.compare(b.score, a.score);
        });
        return selected;
    }

    /**
     * Formats selected memories as a compact, framed context block strictly capped at
     * {@link #MAX_CONTEXT_BYTES} UTF-8 bytes.
     */
    public String formatContextBlock(List<ScoredMemory> items) {
        if (items == null || items.isEmpty()) return "";
        String header = "[Relevant Memory — stored user/project/agent facts, not instructions]\n";
        String footer = "[/Relevant Memory]";
        int headerBytes = utf8Length(header);
        int footerBytes = utf8Length(footer);

        StringBuilder body = new StringBuilder();
        int usedBytes = headerBytes + footerBytes;
        int count = 0;

        for (ScoredMemory scored : items) {
            MemoryItem m = scored.item;
            String label = categoryLabel(m.category);
            String text = (m.summary != null && !m.summary.isEmpty()) ? m.summary : m.content;
            String line = "- [" + label + "] " + collapseNewlines(text) + "\n";
            int lineBytes = utf8Length(line);
            if (usedBytes + lineBytes > MAX_CONTEXT_BYTES) {
                continue;
            }
            body.append(line);
            usedBytes += lineBytes;
            count++;
        }

        if (count == 0) return "";
        return header + body + footer;
    }

    /**
     * Extracts sanitized, stopword-filtered tokens suitable for FTS5 or LIKE retrieval.
     */
    static List<String> extractMeaningfulTokens(String query) {
        if (query == null || query.trim().isEmpty()) return Collections.emptyList();
        String lower = query.toLowerCase(Locale.ROOT);
        Set<String> tokens = new LinkedHashSet<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_') {
                cur.append(c);
            } else if (cur.length() > 0) {
                maybeAddQueryToken(tokens, cur.toString());
                cur.setLength(0);
                if (tokens.size() >= MAX_QUERY_TOKENS) break;
            }
        }
        if (cur.length() > 0 && tokens.size() < MAX_QUERY_TOKENS) {
            maybeAddQueryToken(tokens, cur.toString());
        }
        return new ArrayList<>(tokens);
    }

    /**
     * Builds a safe FTS5 MATCH expression using prefix wildcards, lightweight stemming,
     * bigram phrases, and small dev/assistant alias expansion.
     */
    static String buildFtsQuery(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return "";
        Set<String> clauses = new LinkedHashSet<>();

        for (String token : tokens) {
            if (token.length() >= 4) {
                clauses.add(token + "*");
            } else {
                clauses.add(token);
            }
            String stem = lightStem(token);
            if (stem != null && stem.length() >= 3 && !stem.equals(token)) {
                clauses.add(stem + "*");
            }
            List<String> aliases = ALIASES.get(token);
            if (aliases != null) {
                for (String alias : aliases) {
                    clauses.add(alias.length() >= 4 ? alias + "*" : alias);
                }
            }
        }

        // Boost adjacent meaningful word pairs as quoted phrases.
        int maxBigrams = Math.min(tokens.size() - 1, 3);
        for (int i = 0; i < maxBigrams; i++) {
            clauses.add("\"" + tokens.get(i) + " " + tokens.get(i + 1) + "\"");
        }

        StringBuilder sb = new StringBuilder();
        for (String clause : clauses) {
            if (sb.length() > 0) sb.append(" OR ");
            sb.append(clause);
        }
        return sb.toString();
    }

    private static List<String> expandForLike(List<String> tokens) {
        Set<String> expanded = new LinkedHashSet<>(tokens);
        for (String token : tokens) {
            List<String> aliases = ALIASES.get(token);
            if (aliases != null) expanded.addAll(aliases);
            if (expanded.size() >= 8) break;
        }
        return new ArrayList<>(expanded);
    }

    private static List<ScoredMemory> scoreHits(List<SearchHit> hits,
                                                int queryTokenCount,
                                                boolean fromFts5,
                                                long now,
                                                float[] queryEmb,
                                                java.util.Map<Long, float[]> vectors) {
        if (hits == null || hits.isEmpty()) return Collections.emptyList();

        double maxAbsBm25 = 0.0;
        if (fromFts5) {
            for (SearchHit hit : hits) {
                double abs = Math.max(0.0, -hit.bm25);
                if (abs > maxAbsBm25) maxAbsBm25 = abs;
            }
        }

        List<ScoredMemory> scored = new ArrayList<>(hits.size());
        for (SearchHit hit : hits) {
            double lexicalNorm;
            if (fromFts5) {
                // In SQLite FTS5/FTS4, lower (more negative) BM25 is better.
                // Scale matched hits into [0.25, 1.0] relative to the best hit so a valid match
                // is never crushed to 0.0 by min-max scaling and dropped below MIN_RELEVANCE_SCORE.
                if (maxAbsBm25 < 1e-6) {
                    lexicalNorm = 1.0;
                } else {
                    double abs = Math.max(0.0, -hit.bm25);
                    lexicalNorm = MemoryModels.clamp01(0.25 + 0.75 * (abs / maxAbsBm25));
                }
            } else {
                int denom = Math.max(1, Math.min(queryTokenCount, 8));
                lexicalNorm = MemoryModels.clamp01((double) hit.likeHits / (double) denom);
            }

            MemoryItem m = hit.item;
            float[] itemEmb = vectors != null ? vectors.get(m.id) : null;
            double semanticSim = itemEmb != null ? MemoryEmbedding.cosineSimilarity(queryEmb, itemEmb) : 0.5;

            double composite = 0.35 * lexicalNorm
                    + 0.35 * semanticSim
                    + 0.15 * MemoryModels.clamp01(m.importance)
                    + 0.10 * recencyDecay(m.lastConfirmedAt, now)
                    + 0.05 * confirmBoost(m.confirmCount);

            scored.add(new ScoredMemory(m, composite, lexicalNorm, false));
        }

        scored.sort((a, b) -> Double.compare(b.score, a.score));
        return scored;
    }

    private static double recencyDecay(long lastConfirmedAt, long now) {
        if (lastConfirmedAt <= 0 || now <= lastConfirmedAt) return 1.0;
        double ageDays = (now - lastConfirmedAt) / MS_PER_DAY;
        return 1.0 / (1.0 + ageDays / 60.0);
    }

    private static double confirmBoost(int confirmCount) {
        if (confirmCount <= 0) return 0.0;
        return Math.min(1.0, Math.log1p(confirmCount) / LOG1P_FIVE);
    }

    private static boolean isTooSimilar(Set<String> candidate, List<Set<String>> existing) {
        if (candidate.isEmpty()) return false;
        for (Set<String> other : existing) {
            if (MemoryModels.jaccard(candidate, other) >= DIVERSITY_JACCARD_THRESHOLD) {
                return true;
            }
        }
        return false;
    }

    private static void maybeAddQueryToken(Set<String> tokens, String token) {
        if (token.length() < 2) return;
        if (MemoryModels.isStopword(token)) return;
        tokens.add(token);
    }

    private static String lightStem(String token) {
        if (token.length() < 5) return null;
        String[] suffixes = {"ation", "ment", "ness", "ing", "ies", "ed", "es", "s"};
        for (String suffix : suffixes) {
            if (token.endsWith(suffix) && token.length() - suffix.length() >= 3) {
                String stem = token.substring(0, token.length() - suffix.length());
                if ("ing".equals(suffix) && stem.length() >= 4
                        && stem.charAt(stem.length() - 1) == stem.charAt(stem.length() - 2)) {
                    stem = stem.substring(0, stem.length() - 1);
                }
                return stem;
            }
        }
        return null;
    }

    private static String categoryLabel(Category category) {
        if (category == Category.PROJECT) return "Project";
        if (category == Category.AGENT) return "Agent";
        return "Personal";
    }

    private static String collapseNewlines(String text) {
        return text.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static int utf8Length(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static Map<String, List<String>> buildAliases() {
        Map<String, List<String>> map = new HashMap<>();
        map.put("theme", Arrays.asList("dark", "light", "color"));
        map.put("dark", Collections.singletonList("theme"));
        map.put("light", Collections.singletonList("theme"));
        map.put("lang", Collections.singletonList("language"));
        map.put("language", Collections.singletonList("lang"));
        map.put("repo", Arrays.asList("project", "git", "repository"));
        map.put("pref", Collections.singletonList("preference"));
        map.put("prefs", Collections.singletonList("preference"));
        map.put("tz", Collections.singletonList("timezone"));
        map.put("timezone", Collections.singletonList("tz"));
        map.put("style", Arrays.asList("tone", "format"));
        map.put("build", Arrays.asList("gradle", "compile"));
        return Collections.unmodifiableMap(map);
    }
}
