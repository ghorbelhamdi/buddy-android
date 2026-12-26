# Memory System Quality Upgrade Plan (Post-Phase 4)

This plan turns Buddy's working persistent memory MVP (Phases 1–4 complete) into a faster, smarter, better-tested, and fully localized memory system. Each track directly addresses a concrete gap found during implementation and API 37 emulator testing.

> **Status**: Planning  
> **Scope**: 5 independent tracks (ordered by impact and effort below)  
> **Related docs**: [memory-architecture.md](memory-architecture.md), [database-schema.md](database-schema.md), [implementation-roadmap.md](implementation-roadmap.md)

---

## Overview & Recommended Order

| Order | Track | Impact | Effort | Key Files |
|---|---|---|---|---|
| 1 | **FTS4 Fallback / Guaranteed Indexed Search** | High | Medium | `MemoryDatabase.java`, `MemoryRepository.java`, `MemoryRetriever.java` |
| 2 | **Test & Benchmark Coverage Expansion** | High | Medium | `app/src/androidTest/.../memory/*` |
| 3 | **Contradiction Resolution & Consolidation Pass** | High | Medium–High | `MemoryExtractor.java`, `MemoryManager.java`, `MemoryRepository.java` |
| 4 | **UI Grouping & Localization Polish** | Medium | Low–Medium | `MemoryActivity.java`, `app/src/main/res/values*/strings.xml` |
| 5 | **Optional Semantic / Hybrid Recall** | High (if needed) | High | New embedding/hybrid scorer module (opt-in) |

---

## Track 1: Guaranteed Indexed Full-Text Search (FTS4 Fallback / FTS5 Verification)

### Problem
During instrumented testing on `Medium_Phone_API_37.0 (AVD) - 17`, `MemoryDatabase.tryCreateFts5()` failed with `no such table: memories_fts` because Android's built-in framework SQLite build did not expose FTS5. As a result, the app silently fell back to `MemoryRepository.searchLike()`, losing BM25 relevance weighting and risking linear scan slowdowns at thousands of rows.

### Goals
- Provide fast, indexed full-text search on **every** Android device (even when framework SQLite lacks FTS5).
- Preserve zero-dependency Java 8 builds as the default option.
- Keep `LIKE` strictly as the last-resort safety net.

### Plan
1. **Add an FTS-mode enum / capability detection in `MemoryDatabase.java`**:
   - Replace boolean `fts5_enabled` with an explicit mode persisted in `memory_meta` (`fts_mode`: `fts5`, `fts4`, or `like`), keeping backward compatibility with existing `fts5_enabled` rows.
   - Startup probe order: **FTS5** (`bm25(...)` + `unicode61`) → **FTS4** (standard on Android SQLite, external-content `memories_fts4` with insert/update/delete triggers) → **LIKE** fallback.
   - Re-probe on `onUpgrade` so existing databases automatically gain FTS4 indexing without losing data.
2. **Add FTS4 query & ranking path in `MemoryRepository.java` and `MemoryRetriever.java`**:
   - Reuse existing query sanitization and stopword removal for FTS4 `MATCH`.
   - Use SQLite `matchinfo(memories_fts4, 'pcnalx')` (or Java token-match weighting across `memory_key`, `tags`, `summary`, `content`) to approximate column-weighted BM25 when running on FTS4.
3. **Evaluate bundled SQLite (optional decision gate)**:
   - Measure FTS4 accuracy and p95 latency on device first.
   - Only consider bundling a native SQLite+FTS5 library if FTS4 shows measurable ranking deficits (remember APK size and F-Droid reproducible-build constraints).

### Exit Criteria
- On `Medium_Phone_API_37.0`, `fts_mode` resolves to `fts4` (or `fts5` if bundled) instead of `like`.
- Insert, update, superseding, and hard-delete keep the FTS index row count synchronized.
- Scoped queries stay fast and never throw `SQLiteException` on arbitrary punctuation/operators.

---

## Track 2: Expanded Test & Benchmark Coverage

### Problem
The 6 current instrumented tests verify core storage, `LIKE`-fallback retrieval, malformed JSON parsing, `onUpgrade` preservation, and scope isolation, but several critical paths from `implementation-roadmap.md` remain untested.

### Goals
- Verify every memory subsystem feature with repeatable automated tests.
- Measure real latency and memory footprint on an Android device/emulator.

### Plan
1. **FTS engine matrix tests (`MemoryFtsTest.java`)**:
   - Explicitly assert `fts_mode` behavior: FTS5 path (if supported on runtime), FTS4 path, and forced `LIKE` fallback parity.
   - Verify triggers stay in sync on insert, `updateContent()`, supersede, expire, and hard-delete.
2. **Export / Import tests (`MemoryPortTest.java`)**:
   - JSON round-trip (categories, scopes, `memory_key`, `tags`, `summary`, `pinned`, `expires_at`).
   - Markdown round-trip (headings, `[pinned]`, `scope:`, `summary:`, `meta:`).
   - Reject malformed input, oversized payloads, secrets, and policy-override attempts during `importMemories()`.
3. **Backup & restore round-trip test (`MemoryBackupTest.java`)**:
   - Seed memories + `extraction_state` → `checkpointForBackup()` → close instance → copy `memory.db` → wipe & restore → reopen and verify zero data loss and intact FTS index.
4. **MemoryActivity UI tests (Espresso, optional lightweight suite)**:
   - Filter switching (`All` / `Personal` / `Project` / `Agent` / `Review`).
   - Add, edit, pin, delete, and approve/reject `pending_review` items.
5. **Scale & latency benchmark (`MemoryBenchmarkTest.java`)**:
   - Seed **1,000**, **5,000**, and **10,000** scoped memories.
   - Record cold open time, query p50/p95 latency (target: **< 10 ms** for scoped indexed search), insert throughput, and approximate DB size on disk.

### Exit Criteria
- All new instrumented tests pass on `Medium_Phone_API_37.0` (and on a physical ARM64 phone if available).
- Benchmark report records exact p50/p95 timings for `fts4`/`fts5` vs. `like` fallback.

---

## Track 3: Stronger Contradiction Resolution & Background Consolidation

### Problem
Conflict resolution currently relies on exact `memory_key` matches and Jaccard token overlap (`0.55–0.85`). If the extraction LLM forgets to emit the same `memory_key` or misses an `UPDATE`, contradictory facts (e.g., *"User lives in Istanbul"* and *"User moved to Berlin"*) can remain active simultaneously. Small/lite models can also emit noisier JSON or duplicate fragments.

### Goals
- Catch common single-value contradictions reliably even when the LLM omits `memory_key`.
- Keep the memory store crisp and non-redundant over months of use.

### Plan
1. **Canonical `memory_key` dictionary & prompt guidance (`MemoryExtractor.java`)**:
   - Add a small list of canonical single-value personal keys in `SYSTEM_PROMPT` (e.g., `user_name`, `location`, `timezone`, `preferred_language`, `response_style`, `ui_theme`) and project keys (`build_tool`, `primary_language`, `test_runner`, `repo_branch`).
   - Normalize synonyms (e.g., `lang` / `language` → `preferred_language`, `city` / `home_city` → `location`) deterministically in Java before saving.
2. **Pre-save candidate matching (`MemoryManager.java`)**:
   - Before inserting an `ADD` without a `memory_key`, check top scoped FTS hits in the same category and inspect simple temporal/change cues (e.g., `"moved to"`, `"switched to"`, `"no longer"`, `"now uses"`).
   - If a high-overlap single-value conflict is found without an explicit `UPDATE`, either supersede (when trust/confidence is high) or route to `pending_review` with a conflict note instead of silently storing both.
3. **Periodic background consolidation pass (`MemoryManager.java`)**:
   - Piggyback on the daily retention sweep (gated by `memory_meta` timestamp, never blocking UI).
   - Automatically merge near-duplicate active memories (Jaccard ≥ 0.85 across the same scope), archive expired entries, and optionally surface suspicious conflicting pairs for user review in `MemoryActivity`.
4. **Extractor reliability improvements for small models**:
   - Add a lightweight post-parse salvage step for common single-item JSON slips (trailing commas, bare array instead of `{"memories":[...]}`) while keeping all secret/policy-override guards strict.

### Exit Criteria
- Unit/instrumented tests cover synonym key normalization (`city` → `location`), `"moved from X to Y"` conflict detection, and near-duplicate consolidation.
- Contradictory canonical facts never silently coexist in the active scope.

---

## Track 4: UI Grouping, Per-Scope Clearing & Localization Polish

### Problem
- The 8 Phase 4 export/import strings added to `app/src/main/res/values/strings.xml` are currently English-only and missing in the other 19 locales.
- `MemoryActivity` displays flat filtered lists across all projects and agents, which gets crowded once multiple projects/agents accumulate memories.

### Goals
- Complete localization parity across all supported languages.
- Make inspecting and clearing memories per project or agent effortless.

### Plan
1. **Translate missing memory strings across all 19 locales**:
   - `memory_export_import`, `memory_export_json`, `memory_export_markdown`, `memory_import`, `memory_export_done`, `memory_export_failed`, `memory_import_done`, `memory_import_failed`.
   - Also audit any other `memory_*` / `storage_memory*` / `tool_memory_*` keys missing in `values-*`.
   - Verify with `tools/strings_check.py`.
2. **Group & filter by project/agent in `MemoryActivity.java`**:
   - When `Project` or `Agent` chip is active, display compact section headers per `project_id` / `agent_id` (or secondary filter chips).
   - Add a **"Clear this project"** / **"Clear this agent"** action in a confirmation sheet.
3. **Surface diagnostics clearly**:
   - Show the active search engine badge (`FTS5`, `FTS4`, or `LIKE`) and memory count in `MemoryActivity`'s summary line (helpful for power users and debugging).

### Exit Criteria
- `tools/strings_check.py` reports zero missing memory strings across all locales.
- Users can filter and clear memories for a single project or agent in two taps.

---

## Track 5: Optional Semantic / Hybrid Recall (Decision-Gated)

### Problem
Even with strong FTS4/FTS5 ranking and extracted `tags`, pure lexical matching cannot reliably connect paraphrases (*"keep answers short"* vs. *"prefers concise bullet points"*) or cross-language queries (e.g., asking in Turkish for a memory stored in English).

### Decision Gate (Do Not Build Blindly)
Only start this track if real-world testing **after Tracks 1–3** shows meaningful recall misses that FTS4/FTS5 + `tags` + `pinned` cannot solve.

### Plan (If Triggered)
1. **Benchmark candidate on-device embedding options**:
   - Evaluate model size (target < 25–40 MB quantized), RAM overhead, cold load time, and APK/F-Droid compatibility.
   - Keep it an **optional downloaded model** (off by default, never bloating base APK).
2. **Hybrid database extension (`DB_VERSION` forward migration)**:
   - Add an optional `memory_embeddings (memory_id PK FK, model_id, dim, vector BLOB, updated_at)` table in `onUpgrade` without touching existing `memories` rows.
3. **Hybrid RRF (Reciprocal Rank Fusion) retriever**:
   - Retrieve top candidates from **FTS4/FTS5** + top cosine-similarity matches from **embeddings** (within the exact same strict `PERSONAL`/`PROJECT`/`AGENT` scope filter).
   - Fuse with Reciprocal Rank Fusion + existing `importance` / `recency` / `confirm_count` weights and hard `2,400`-byte cap.
4. **Offline & fallback guarantee**:
   - If no embedding model is downloaded or loading fails, fall back instantly and transparently to Track 1's FTS4/FTS5 retrieval.

### Exit Criteria
- Measurable recall improvement on a curated paraphrase + cross-language eval set (at least 30 test queries) over FTS-only baseline.
- Retrieval p95 stays fast on a mid-range ARM64 phone with zero network calls and zero scope leaks.

---

## Suggested Milestones

1. **Milestone A (Core Speed & Confidence)**: Complete **Track 1** (FTS4 fallback) + **Track 2** (expanded tests & benchmark).
2. **Milestone B (Intelligence & Polish)**: Complete **Track 3** (canonical keys, conflict cues, consolidation) + **Track 4** (translations & UI grouping).
3. **Milestone C (Real-World Evaluation)**: Use Buddy daily for 1–2 weeks, collect recall misses, then decide whether to trigger **Track 5** (optional hybrid embeddings).
