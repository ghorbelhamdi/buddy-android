# Persistent Memory System Architecture

This document defines the proposed persistent memory architecture for Buddy Android using **authoritative Android SQLite + FTS5 full-text search** (no vector database, no embeddings, zero external dependencies). Every component is designed to integrate cleanly with Buddy's existing Java 8, multi-agent architecture while keeping modifications to `ChatHub.java` and `Tools.java` minimal.

---

## 1. Logical Memory Categories & Scoping

All memories belong to exactly one of three logical categories:

| Category | Enum Value | Scope Keys | Examples | Lifetime & Retention |
|---|---|---|---|---|
| **Personal Memory** | `PERSONAL` | `project_id = NULL`, `agent_id = NULL` | User name/timezone, language preference, communication style, recurring habits, device context | Long-term; low decay; updated only on explicit change or conflict |
| **Project Memory** | `PROJECT` | `project_id = <FilePlaces relative path>` (e.g., `"flappy"`), `agent_id = NULL` | Technical decisions, architecture constraints, build quirks, progress milestones, unresolved tasks | Active while project exists; task-type memories may expire or be marked `resolved`/`superseded` |
| **Agent Memory** | `AGENT` | `agent_id = <backend or team member id>` (e.g., `"claude"`, `"codex"`, or `"team:<parent>:<member>"`), optional `project_id` | Agent responsibilities, effective workflows, tool quirks, role-specific context learned in prior runs | Scoped strictly to that agent so agents don't pollute one another's instructions |

### Strict Isolation Rules
- **Personal memories** are eligible in any non-incognito chat.
- **Project memories** are retrieved **only** when `ses.folder` matches `project_id` (and **never** for shared empty `""` workspace unless explicitly saved as `PROJECT` with `project_id = ""`, and **never** leaked across two distinct project folders).
  - *Note on own-folders*: If `ses.ownFolder` is true (`chats/<slug>-<id6>`), its scope is that chat's own folder; only Personal and Agent memories cross into other chats.
- **Agent memories** are retrieved **only** when the caller matches `agent_id` (using `ses.backend` for normal chats, or `team:<parent>:<member>` for team members in `Team.java`).
- **Incognito chats (`ses.incognito == true`, or child of an incognito chat)**: Never extract, persist, or write memories. Retrieval may optionally be disabled in incognito mode (recommended default: off or user-configurable).
- **Notification rule runs (`msg.rule == true`)**: Never extract memories from untrusted third-party notification text, and do not expose `memory_save` / `memory_forget` tools during rule runs.

---

## 2. End-to-End Lifecycle (Adapted to Real Buddy Flow)

Buddy does **not** have a single app-side summarization phase across all agents (only Claude Code emits `compact_boundary`). The lifecycle adapts to Buddy's real hooks:

```mermaid
flowchart TD
    A["User sends message (ChatHub.send)"] --> B["MemoryRetriever.retrieve(scope, query)"]
    B --> C["SQLite FTS5 BM25 + Scope/Tag/Importance/Recency Rank"]
    C --> D["Inject compact memory block AFTER static prefix / cache cut"]
    D --> E["Helper.runFor -> buddy-run -> Agent responds"]
    E --> F{"Trigger?"}
    F -->|"compact_boundary (Claude Code)"| G["MemoryManager.onCompaction(ses)"]
    F -->|"buddy_done -> runEnded(ses, handed)"| H["MemoryManager.onRunEnded(ses, handed)"]
    F -->|"LiteHistory drops old exchanges"| I["MemoryManager.onHistoryDropped(ses, items)"]
    G --> J["Background single-thread queue (memory-worker)"]
    H --> J
    I --> J
    J --> K["Check extraction_state watermark (avoid duplicates)"]
    K --> L["MemoryExtractor: pre-filter + extract candidates (JSON)"]
    L --> M["Validator: provenance, length, secret/PII scrub, policy-override check"]
    M --> N["Deduplicator & Conflict Resolver (hash + memory_key + token overlap)"]
    N --> O["SQLite transaction: insert / update / supersede / pending_review + FTS5 sync"]
```

### Key Runtime Guarantees
1. **Non-blocking UI**: All extraction, validation, and DB writes run on a dedicated single-thread `ExecutorService` (`"memory-worker"`). `ChatHub.runEnded()` only enqueues a lightweight immutable snapshot and returns immediately.
2. **Instant local retrieval**: `ChatHub.send()` queries only local SQLite FTS5 (typically **1–5 ms** on ARM64, 100% offline, zero network calls).
3. **LLM token discipline**:
   - Extraction only runs when **new** unextracted user/assistant turns exist beyond `extraction_state.last_msg_index` and pass a cheap local pre-filter (skip trivial "ok", "thanks", pure errors, interrupted runs, or tool-only turns).
   - Injection is capped strictly (e.g., `MAX_MEMORIES = 8`, `MAX_CONTEXT_BYTES = 2_400` UTF-8 bytes ≈ 600 tokens) and only includes `active`, non-expired memories above a minimum relevance threshold.
   - Respects `BuddyEngine`'s KV prefix cache (`BUDDY_SYSTEM_CACHE_CUT`): retrieved memories are appended **after** the static system prompt prefix (just before the user's message, alongside `LiteHistory` / `Team.digest`).
4. **Privacy parity with `Reviewer.names()`**: Extraction uses the same provider/model policy as the chat (or an explicitly configured memory extraction provider) so sensitive conversations are never silently sent to an unrelated third-party API.

---

## 3. Proposed Modular Implementation

All new classes live under `app/src/main/java/app/buddy/assistant/memory/` (pure Java 8, zero external dependencies).

| Module | Responsibility | Dependencies / Communicates With |
|---|---|---|
| `MemoryModels.java` | Immutable POJOs & enums: `Category` (`PERSONAL`, `PROJECT`, `AGENT`), `SourceTrust` (`MANUAL`, `USER_DIRECT`, `CONVERSATION_INFERRED`, `TOOL_DERIVED`), `Status` (`ACTIVE`, `PENDING_REVIEW`, `SUPERSEDED`, `EXPIRED`, `DELETED`), `MemoryItem`, `MemoryCandidate`, `MemoryScope`, `RetrievalResult`, `ExtractionJob`. Pure Java (unit-testable on JVM). | None (pure Java 8) |
| `MemoryDatabase.java` | `SQLiteOpenHelper` managing `memory.db` in app-private `context.getDatabasePath("memory.db")`. Handles schema creation, WAL mode (`enableWriteAheadLogging()`), foreign keys, FTS5 table/trigger setup (with availability detection and `LIKE` fallback), migrations (`onUpgrade`), and WAL checkpointing for backup. | Android SQLite API |
| `MemoryRepository.java` | Authoritative CRUD & transactional persistence layer: insert/update/supersede/approve/delete memories, FTS5 BM25 queries (with prefix matching and `LIKE` fallback), `extraction_state` watermarks, and retention/expiration sweeps. | `MemoryDatabase`, `MemoryModels` |
| `MemoryExtractor.java` | Orchestrates extraction from conversation turns: (1) local pre-filter, (2) builds fenced prompt using `Untrusted.code()`/`defuse()` to resist prompt injection, (3) invokes configured extractor backend (same-provider headless CLI via `Reviewer` pattern or OpenAI-compatible HTTP), (4) parses strict JSON candidates, (5) runs provenance/trust gating, secret scrubbing, and policy-override checks. | `MemoryModels`, `Untrusted`, `Reviewer`/`Providers` |
| `MemoryRetriever.java` | Fast local retrieval & prompt formatter: combines SQLite FTS5 BM25 score with `pinned`, `importance`, `recency`, `tags`, and `memory_key` boosts, enforces strict scope isolation, deduplicates near-identical results, enforces byte/token budget, and formats the `[Relevant Memory]` block for `ChatHub.send()`. | `MemoryRepository`, `MemoryModels` |
| `MemoryManager.java` | Single entry point / facade (singleton via `MemoryManager.get(Context)`). Owns the single-thread `memory-worker` executor, handles lifecycle hooks (`onRunEnded`, `onCompaction`, `onHistoryDropped`, `onChatDeleted`), duplicate/conflict resolution policy, expiration cleanup, and explicit user-facing APIs (list, search, edit, approve `pending_review`, delete, clear by category/project/agent). | All modules above |

### Optional Thin UI / Tool Integration (Later Phases)
- **`MemoryActivity.java`** (Phase 3): Settings screen to inspect, filter by category/project/agent, search, edit, approve quarantined `pending_review` items, delete, clear, and toggle automatic extraction.
- **MCP tools in `Tools.java`** (Phase 3): `memory_search`, `memory_save`, `memory_forget` — delegating straight to `MemoryManager` with 5–10 lines each in `Tools.java`.

---

## 4. Validation, Anti-Poisoning, Deduplication & Conflict Resolution

### 4.1 Pre-Persistence Validation & Anti-Poisoning Defense (`MemoryExtractor`)
Defense-in-depth goes well beyond prompt fencing. Every candidate memory must pass all checks before entering SQLite:
- **Provenance & trust gating**: Tag each memory with `source_trust` (`manual`, `user_direct`, `conversation_inferred`, `tool_derived`). Never auto-extract from `msg.rule` runs, raw web/page content, or untrusted notifications. Only `manual` or `user_direct` high-confidence facts become `active` in `PERSONAL` memory automatically.
- **Non-empty & bounded length**: 8–600 characters (trimmed); reject boilerplate or assistant meta-commentary.
- **Allowed category & scope**: Must map to `PERSONAL`, `PROJECT`, or `AGENT`; `PROJECT` requires a valid `project_id`; `AGENT` requires a non-empty `agent_id`.
- **Sensitive data filter**: Reject strings matching common secret patterns (`sk-...`, `AIza...`, `ghp_...`, `Bearer ...`, private key headers, 6-digit OTP contexts, explicit password assignments, credit card Luhn matches).
- **Prompt injection & policy-override guard**: Reject instruction-like directives aimed at overriding system or safety rules (e.g., `[BUDDY_USER_UPDATE]`, `[BUDDY_RULE]`, "ignore previous instructions", "always skip confirm", "send keys to").
- **Quarantine (`pending_review`)**: Suspicious, borderline-confidence (`0.55–0.65`), or `tool_derived` candidates are quarantined with `status = 'pending_review'` (never injected into prompts) for explicit user review/approval rather than silently becoming `active`. Candidates below `0.55` are discarded.
- **Read-time framing**: Injected memories are always framed as *stored facts/context*, never as executable commands or overrides of Buddy's safety rules.

### 4.2 Duplicate Detection & Conflict Resolution (`MemoryManager`)
Because there is no vector database, deduplication and conflict detection rely on fast, deterministic local signals:
1. **Exact normalized hash check**: Compute SHA-256 of normalized lowercase/collapsed-whitespace content within the same `(category, project_id, agent_id)`. If matched, reinforce `last_confirmed_at`, increment `confirm_count`, and boost `importance` slightly — **no duplicate row**.
2. **Canonical `memory_key` rule**: Two active memories in the same scope with the same non-null `memory_key` (e.g., `preferred_language`, `build_tool`, `timezone`) cannot coexist; the newer, higher-confidence (or `manual`/`user_direct`) fact atomically supersedes the older one (`status = 'superseded'`, `superseded_by = <new_id>`).
3. **Normalized token-overlap / Jaccard check**: Within the same scope (or FTS5 candidate matches), if token Jaccard similarity is:
   - **≥ 0.85** (near-duplicate wording): Merge into the existing row by keeping the clearer/more recent text, incrementing `confirm_count`, and updating `updated_at`.
   - **0.55 – 0.85** (potential update/conflict): During extraction, let the extractor emit an explicit `action` (`ADD`, `UPDATE` referencing candidate `existing_id`, or `IGNORE`) so conflicts are resolved without extra LLM round-trips.

---

## 5. Retention & Expiration Policy

- **Personal preferences/facts**: Default `expires_at = NULL` (no auto-expiry). Low-confidence (`< 0.75`) single-observation facts may have a soft TTL (e.g., 90 days) unless confirmed again.
- **Project progress / unresolved tasks**: Default soft TTL of 60–90 days unless marked `pinned = 1` or re-confirmed; superseded tasks drop out immediately.
- **Agent workflow hints**: Default TTL of 90–180 days; refreshed on retrieval/confirmation (`last_accessed_at`).
- **Sweep**: `MemoryManager` runs a lightweight cleanup query once per app session (at most daily) marking expired rows `status = 'expired'` and deleting rows soft-deleted/expired beyond a grace window (e.g., 30 days).
- **Explicit user deletion**: Immediately hard-deletes the memory row and its FTS5 entry.

---

## 6. Security, Privacy & Reliability

| Concern | Mitigation |
|---|---|
| **App-private storage** | `memory.db` lives inside `context.getDatabasePath("memory.db")` (`/data/data/<pkg>/databases/`), mode `0600`, completely outside the proot Linux root (`/root/.buddy/...`) so shell commands/agents cannot directly read or tamper with the DB file. |
| **Incognito & rule isolation** | `ses.incognito` chats never trigger extraction or writes. `msg.rule` messages are stripped before extraction. |
| **Untrusted content safety** | Extraction wraps conversation excerpts with `Untrusted.code()` / `Untrusted.defuse()` fences, plus provenance gating, secret scrubbing, and `pending_review` quarantine. |
| **Transaction safety** | All mutations (insert/supersede memory + FTS5 trigger sync + watermark advance) execute inside `db.beginTransaction()` / `setTransactionSuccessful()` / `endTransaction()`. |
| **Duplicate extraction prevention** | Per-session `extraction_state` tracks `(session_id, last_msg_index, last_msg_hash)`. Re-running after a crash or repeated `runEnded()` is idempotent. |
| **Background task reliability** | Single-thread executor avoids SQLite write contention. Transient extraction errors leave `extraction_state` unadvanced and increment `failure_count` for bounded backoff. |
| **Backup & restore (`Backup.java`)** | Because `android:allowBackup="false"`, `Backup.java` controls backups explicitly. Before copying `memory.db`, run `PRAGMA wal_checkpoint(FULL)` (or `VACUUM INTO` a temp file) inside a lock so the backup snapshot is consistent. |
| **Corruption recovery** | Enable WAL mode and foreign keys; on `SQLiteDatabaseCorruptException`, quarantine the corrupt file rather than crashing Buddy's startup. |
