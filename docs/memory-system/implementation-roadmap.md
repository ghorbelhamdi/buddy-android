# Persistent Memory Implementation Roadmap & Testing Strategy

This roadmap breaks the **SQLite + FTS5** persistent memory system (no vector database, zero external dependencies) into small, independently verifiable phases that preserve Buddy's existing behavior and Java 8 build.

---

## Phase 1: Core SQLite Storage, FTS5 Retrieval & Ranking
**Goal**: Persistent, scoped, restart-safe memory database with fast local FTS5 retrieval, duplicate/conflict handling, and explicit CRUD/deletion APIs — completely standalone and testable with zero edits to existing Buddy classes.

- **New files**:
  - `app/src/main/java/app/buddy/assistant/memory/MemoryModels.java`
  - `app/src/main/java/app/buddy/assistant/memory/MemoryDatabase.java`
  - `app/src/main/java/app/buddy/assistant/memory/MemoryRepository.java`
  - `app/src/main/java/app/buddy/assistant/memory/MemoryRetriever.java` (FTS5 BM25 + `tags` + `pinned`/`importance`/`recency` ranking & byte-budget formatter)
  - `app/src/main/java/app/buddy/assistant/memory/MemoryManager.java` (CRUD, dedup/conflict policy, retention sweep, single-thread worker)
- **Existing files modified**: None.
- **Dependencies**: None (Android built-in SQLite + FTS5).
- **Exit criteria**:
  - Unit/instrumented tests pass for CRUD, scope isolation (`PERSONAL`, `PROJECT`, `AGENT`), FTS5 search + `LIKE` fallback, exact SHA-256 dedup, `memory_key` superseding, Jaccard merge, retention sweeps, and app restart persistence.
  - Database WAL mode verified and `PRAGMA wal_checkpoint(FULL)` works cleanly.

## Phase 2: Automatic Extraction, Anti-Poisoning & `ChatHub` Hooks
**Goal**: Automatically extract useful memories (including `tags` for strong FTS5 recall) from completed conversations and compaction boundaries without blocking UI or leaking sensitive data.

- **New files**:
  - `app/src/main/java/app/buddy/assistant/memory/MemoryExtractor.java` (pre-filter, fenced prompt using `Untrusted`, strict JSON parser, provenance/trust gating, secret scrubbing, policy-override check, `pending_review` quarantine)
- **Existing files modified** (minimal, surgical hooks):
  - `app/src/main/java/app/buddy/assistant/Prefs.java` (memory enable/disable toggle and retention prefs)
  - `app/src/main/java/app/buddy/assistant/ChatHub.java`:
    - `send()`: append bounded `[Relevant Memory]` block after static prompt prefix / `BUDDY_SYSTEM_CACHE_CUT` region.
    - `onEvent()` (`compact_boundary`): call `MemoryManager.get(app).onCompaction(ses)`.
    - `runEnded()`: call `MemoryManager.get(app).onRunEnded(ses, handed)`.
    - `deleteOne()`: call `MemoryManager.get(app).onChatDeleted(s.id)`.
- **Exit criteria**:
  - Extraction never blocks `ChatHub.send()` or the UI thread.
  - Never runs for `incognito` chats, `rule` runs, or failed/stopped runs.
  - `extraction_state` prevents duplicate extraction on repeated triggers or restarts.
  - Secrets/API keys/passwords and policy-override attempts are rejected or quarantined as `pending_review`.
  - Retrieval latency on a mid-range device stays **< 10 ms** (100% local, zero network calls).

## Phase 3: User Control UI, Optional MCP Tools, Backup & Storage
**Goal**: Full user visibility, explicit deletion/editing, review of quarantined items, backup/restore parity, and optional agent-callable memory tools.

- **New files**:
  - `app/src/main/java/app/buddy/assistant/MemoryActivity.java` (list/search/filter by Personal/Project/Agent, approve/reject `pending_review`, edit, pin, delete, clear, toggle automatic extraction)
- **Existing files modified**:
  - `app/src/main/java/app/buddy/assistant/Tools.java`: optional `memory_search`, `memory_save`, `memory_forget` tools (gated by `ToolSwitch`, blocked in `ruleRun()` and `HELPER_NO` for mutations).
  - `app/src/main/java/app/buddy/assistant/Backup.java`: checkpoint and include/restore `memory.db` (respecting user toggle).
  - `app/src/main/java/app/buddy/assistant/Storage.java`: report `memory.db` disk usage.
  - `app/src/main/AndroidManifest.xml`: register `MemoryActivity`.
- **Exit criteria**:
  - User can inspect, approve/reject quarantined memories, delete individual memories, or clear an entire category/project/agent.
  - Backup + restore preserves `memory.db` cleanly.

## Phase 4: Optional Enhancements (Post-MVP)
- Lite-mode drop-off hook (`LiteHistory.of()` triggers extraction before dropping older exchanges).
- Optional export/import of memories as readable JSON/Markdown.
- Revisit dense semantic search only if real-world testing shows FTS5 + `tags` + `pinned` memories missing important recalls.

---

## Testing Strategy

| Test Area | Type | What to Verify |
|---|---|---|
| **Memory extraction** | JVM unit + integration | Pre-filter skips trivial turns; JSON parser handles malformed/fenced output; `tags` extracted cleanly; secret/PII regex blocks keys/passwords; `incognito` & `rule` runs are skipped. |
| **SQLite & FTS5 persistence** | Android instrumented (`minSdk 30`) | Schema creation, WAL mode, triggers keep `memories_fts` in sync on insert/update/delete, `LIKE` fallback works when FTS5 disabled, transaction rollback leaves no partial state, forward-only `onUpgrade` migration preserves data. |
| **Retrieval & ranking** | JVM unit + instrumented | BM25 + `tags` + `pinned`/`importance`/`recency` ranks relevant facts first; byte budget (`2,400` bytes) and `MAX_MEMORIES = 8` are never exceeded; `pending_review` rows are never injected. |
| **Duplicate detection** | JVM unit | Exact normalized SHA-256 increments `confirm_count` without creating a second row; Jaccard ≥ 0.85 merges cleanly. |
| **Conflict resolution** | JVM unit + instrumented | Same `memory_key` or explicit `UPDATE` atomically marks old row `superseded` (`superseded_by = new_id`) and excludes old row from active retrieval. |
| **Anti-poisoning** | JVM unit | Instruction-override phrases and `tool_derived` / borderline candidates are blocked or quarantined as `pending_review`. |
| **Project isolation** | Instrumented | Memory stored for `project_id = "flappy"` is never returned in `"maze"` or `""` workspace chats; `ownFolder` memories don't leak across chats. |
| **Agent-specific isolation** | Instrumented | Memory stored for `agent_id = "codex"` is never returned to `"claude"`, and team member `team:A:m1` never sees `team:A:m2`'s agent memory. |
| **Offline behavior** | Instrumented | Storage, retrieval, dedup, conflict resolution, and deletion all work 100% offline with zero network calls. |
| **App restart persistence** | Instrumented | Force-stop/reopen `MemoryDatabase`: all active memories and `extraction_state` watermarks persist; `superseded`/`deleted` stay excluded. |
| **Mid-range phone performance** | Benchmark on ARM64 device | Seed 5,000 and 10,000 memories: measure cold open time, scoped FTS5 query p50/p95 (< 10 ms), insert throughput, and heap footprint (< 5 MB overhead). |

---

## Major Risks & Mitigations

1. **Privacy / unintended API calls**: Sending chat content to an extraction API the user didn't approve. *Mitigation*: Mirror `Reviewer.names()` — default to the chat's own configured service (or disabled until opted in).
2. **Token bloat / context pollution**: Injecting too many or irrelevant memories hurts agent accuracy and increases cost. *Mitigation*: Hard byte cap (~2,400 bytes), minimum relevance threshold, strict `MAX_MEMORIES = 8`, and framing header.
3. **Breaking KV prefix cache (`BuddyEngine`)**: Modifying the top of the system prompt destroys Qwen4's cached prefix (`BUDDY_SYSTEM_CACHE_CUT`). *Mitigation*: Inject memories after the static system prefix (per-turn context block).
4. **Silent FTS5 absence on exotic OEM SQLite builds**: *Mitigation*: Runtime probe with `LIKE`/token-overlap fallback.
5. **Lexical recall misses**: Users phrasing a question with completely different words than a stored memory. *Mitigation*: Extract 2–5 short synonym/keyword `tags` per memory for FTS5 indexing, and always include top `pinned`/high-importance scope memories.
6. **Memory poisoning / prompt injection**: Malicious web pages or notifications trying to plant persistent instructions. *Mitigation*: Never extract from `rule` runs or raw tool outputs; fence excerpts with `Untrusted`; enforce provenance/trust gating, secret scrubbing, policy-override rejection, and `pending_review` quarantine.
