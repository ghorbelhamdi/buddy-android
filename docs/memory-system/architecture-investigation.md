# Buddy Android Architecture Investigation

This document records findings from direct inspection of the Buddy Android repository (`C:/Projects/buddy-android`). It distinguishes **existing functionality** from **future integration points** for the proposed persistent memory system. No source files or Gradle configurations were modified during this investigation.

---

## 1. Build System & Platform Constraints

- **Build files**: `build.gradle.kts`, `app/build.gradle.kts`, `settings.gradle.kts`, `tools/editions.list`
- **Language & Java level**: Pure Java 8 (`sourceCompatibility = JavaVersion.VERSION_1_8`, `targetCompatibility = JavaVersion.VERSION_1_8` in `app/build.gradle.kts`).
- **Gradle dependencies**: **Zero external dependencies.** `app/build.gradle.kts` has no `dependencies {}` block. All code uses the Android SDK, `org.json`, standard `java.*` APIs, and bundled sources (e.g., `third_party/jlatexmath`).
- **SDK levels** (from `tools/editions.list` and `app/build.gradle.kts`):
  - `compileSdk = 36`, `targetSdk = 36`
  - `minSdk = 30` (Android 11) for `github`, `fdroid`, and `play` flavors
  - `minSdk = 33` (Android 13) for the companion `mcp` module
- **Packaging & reproducibility**:
  - `packaging { jniLibs { useLegacyPackaging = true } }` and `android:extractNativeLibs="true"` in `app/src/main/AndroidManifest.xml` (required for bundled native binaries such as `proot`).
  - `dependenciesInfo { includeInApk = false; includeInBundle = false }` and `vcsInfo.include = false` to support reproducible F-Droid builds.
  - `android:allowBackup="false"` in `app/src/main/AndroidManifest.xml`; backups are handled explicitly by `Backup.java`.
- **Implication for memory system**: Any added third-party library or native `.so` must be evaluated against the repository's zero-dependency Java 8 architecture and F-Droid build constraints.

---

## 2. Core Components Inspected

### 2.1 Application Initialization — `BuddyApp.java`
- **Path**: `app/src/main/java/app/buddy/assistant/BuddyApp.java`
- **Class / methods**:
  - `BuddyApp.onCreate()`: Stores the static `Context ctx` and delegates process-start initialization to `Edition.onAppCreate(this)`.
  - `BuddyApp.context()`, `str(int, Object...)`, `plural(int, int, Object...)`: Static helpers used by non-UI classes.
- **Note**: `BuddyCore.java` holds the background service/core singleton (`BuddyCore.get()`), running startup tasks such as `Attachments.cleanup(this)` and provider migration on background threads.

### 2.2 Conversation Orchestration — `ChatHub.java`
- **Path**: `app/src/main/java/app/buddy/assistant/ChatHub.java` (4,013 lines)
- **Key methods**:
  - `send(Session, String, List<String>, String, boolean, boolean)` (lines 856–1041):
    1. Rejects sending if the session is running (queues as a note via `addNote()`), if required screen access is missing, or if the selected agent/provider is updating or disabled.
    2. Handles Auto routing (`Auto.applies`, `AutoPlan.start`).
    3. Builds `forAgent` by prepending:
       - `handover(ses)` or `reseedText(ses)` when `fresh` (`ses.handover != null || ses.reseed`).
       - `liteHistory(ses, ses.messages.size(), null)` when `lite` mode is active (`liteBefore(ses)`).
       - `Team.brief(team, ses)` and `Team.digest(ses, heardNow)` when `ses.team != null`.
    4. Calls `settleOwn(ses, text, files)` to assign a chat's own workspace folder if needed.
    5. Launches the agent via `Helper.runFor(app, ses.id, ..., "ask", ses.id, ses.backend, devArg, forAgent, model, files, effort, fresh, lite, ses.folder, incognito)`.
    6. Appends `Kind.USER` (or `Kind.NOTE`), schedules chat titling via `nameLater(ses, text)`, increments `ses.said`, and calls `startRun(ses)`.
  - `onEvent(JSONObject ev)` (lines 2482–2742): Receives streaming JSON events from `buddy-run` over `McpServer` (`POST /event`).
    - `system` / `subtype = "status"` (`"compacting"`): Updates `ses.status` to `hub_compacting` (Claude Code only).
    - `system` / `subtype = "compact_boundary"`: Reads `compact_metadata.pre_tokens` and `post_tokens`, updates `ses.ctxUsed`, and appends a `Kind.STEP` message (`hub_compacted`).
    - `buddy_context`: Updates `ses.ctxUsed` and `ses.ctxWindow` (Codex) and saves the session.
    - `assistant`: Appends `Kind.BUDDY` text (`ses.lastReply`), tracks `tool_use`, updates `ses.ctxUsed` from `usage`.
    - `buddy_done`: Sets `ses.running = false`, calls `autoEnd(ses)`, `runEnded(ses, handed)`, `Team.reported()`, `flash()`, and `settleNotes()`.
  - `runEnded(Session, boolean handed)` (lines 3254–3321): Cleans up run state, logs steps (`StepLog.runEnded`), releases team apps, schedules `Team.carryOnSoon()`, calls `switchSoon(ses)`, and invokes **`nameNow(ses)`** (a clean existing precedent for post-run background LLM work).
  - `nameLater(Session, String)` & `nameNow(Session)` (lines 153–183): Spawns a background thread (`"chat-title"`) calling `Reviewer.title(app, harness, from)` only when `ses.outcome == null`, `!ses.incognito`, and `Reviewer.names(app, ses)` allows it.
  - `deleteOne(Session, boolean withFolder, boolean forget)` (lines 416–501): Handles deletion of a chat, its incognito leftovers (`PrivateLeft`), `StepLog.deleteChat()`, `Events.forget()`, `McpServer.forget()`, and cascading deletion of helpers and team members.
  - `transcript(Session, int)` (lines 1768–1783): Formats conversation text up to `HANDOVER_MAX` (60,000 UTF-8 bytes) for agent handover/reseed.
  - `liteHistory(Session, int, Set<Msg>)` (lines 1785–1836): Converts `ses.messages` into `LiteHistory.Item`s and delegates to `LiteHistory.of()`.

### 2.3 On-Phone Engine — `BuddyEngine.java`
- **Path**: `app/src/main/java/app/buddy/assistant/BuddyEngine.java` (124 lines)
- **Role**: Launches the bundled native Qwen4 inference binary (`libbuddyengine.so`, model id `qwen4-35b-a3b`, context `32768`).
- **Key methods**: `available()`, `hasOverlay()`, `hasDsp()`, `targets()`, `launch()`.
- **Important finding**: `BuddyEngine` exposes an HTTP completion/chat server (`serve <port> qwen4-35b-a3b`) with KV prefix caching (`BUDDY_SYSTEM_CACHE_DIR`, `BUDDY_SYSTEM_CACHE_CUT = "\nToday's date: \n/root/.buddy/work/chats/"`). It does **not** expose an embedding endpoint.
- **Prefix cache implication**: Because `BUDDY_SYSTEM_CACHE_CUT` caches the static prefix of an agent's system prompt, **dynamic retrieved memories should be injected after the static prefix** (e.g., in the per-turn prompt context or after the cache cut line) rather than mutating the top of the system prompt on every turn.

### 2.4 Sessions & Persistence — `Sessions.java`
- **Path**: `app/src/main/java/app/buddy/assistant/Sessions.java` (995 lines)
- **Data structures**:
  - `Sessions.Session` (lines 131–411):
    - `id` (12-char hex UUID prefix)
    - `backend` (agent id: `claude`, `codex`, `opencode`, `agy`, `grok`, `copilot`, `pi`, `vibe`, `muse`, `hermes`)
    - `model`, `effort`, `actualModel`, `ctxUsed`, `ctxWindow`
    - `folder` (project path relative to `/root/.buddy/work`, e.g., `"flappy"` or `"chats/<slug>-<id6>"` or `""` for shared workspace), `ownFolder`, `wantsOwn`, `madeFolder`
    - `incognito` (must never persist memories or leave traces on restart/backup)
    - `parent` (empty for top-level chats; parent chat id for helpers and team members), `member` (team member id), `slot`, `works`
    - `team`, `lastTeam`, `teamAt`, `said`, `briefed`, `schedule`, `later`
    - `messages` (`List<Msg>`, capped at `MAX_MESSAGES = 2000`)
  - `Sessions.Msg` (lines 28–129): `kind` (`Kind.USER`, `Kind.BUDDY`, `Kind.STEP`, `Kind.NOTE`, `Kind.ERROR`, etc.), `text`, `files`, `linux`, `scheduled`, `rule`, `cut`, `edited`, `to`, `from`, `fromName`, `thought`, `ranMs`.
- **Storage mechanism**:
  - **One JSON file per chat** at `context.getFilesDir()/chats/<id>.json`.
  - Written asynchronously via a single-thread executor: `private final ExecutorService writer = Executors.newSingleThreadExecutor()`.
  - Atomic replacement via `.json.tmp` staging; skips unchanged chats using a `written` fingerprint map.
  - Chat ordering and `current` chat id live in `SharedPreferences("buddy_sessions", MODE_PRIVATE)`.
  - Legacy pre-2.2.26 migration (`all` key in `SharedPreferences`) is handled in `load()`.

### 2.5 Tools & MCP Integration — `Tools.java`, `McpServer.java`, `McpServers.java`
- **`Tools.java`** (`app/src/main/java/app/buddy/assistant/Tools.java`, 1,190 lines):
  - `list()` builds the JSON array of MCP tool definitions and orders them via `ORDER`.
  - `call(String, JSONObject)` / `call0(String, JSONObject)` dispatch tool calls, enforcing `ToolSwitch`, `Helpers` restrictions (`WORKER_NO`, `HELPER_NO`), and `ScreenLayer` routing.
  - Agents invoke phone tools with prefix `mcp__phone__<tool>` (`ChatHub.TOOL_PREFIX`).
- **`McpServer.java`** (`app/src/main/java/app/buddy/assistant/McpServer.java`, 891 lines):
  - Embedded HTTP server on `127.0.0.1:<Edition.PORT>` backed by `Executors.newCachedThreadPool()`.
  - Issues per-run tokens via `grant(chat)` and revokes them via `revoke(token)`.
  - Exposes `ThreadLocal` caller context during tool execution: `CALLER_CHAT`, `CALLER_RUN`, `CALLER_KEY`, `CALLER_REMOTE`.
  - Routes `/event` back to `ChatHub.onEvent()`, `/llm/...` to `Relay`, and `/mcpx/...` to `McpServers`.
- **`McpServers.java`** (`app/src/main/java/app/buddy/assistant/McpServers.java`, 461 lines):
  - Manages user-configured external HTTP MCP servers stored in `Prefs.mcpServers`.
  - Proxies requests through `/mcpx/<id>` so API keys stay in `Secrets.java` and never enter Buddy's Linux environment.
  - Provides a precedent for **not** modifying external agent configs directly when Buddy can expose a unified local endpoint or tool.

### 2.6 Skills — `Skills.java`
- **Path**: `app/src/main/java/app/buddy/assistant/Skills.java` (277 lines)
- **Storage**: Markdown `SKILL.md` directories in `/root/.agents/skills` (shared) and `/root/.claude/skills` (Claude-only).
- **Injection**: `Skills.prompt(Context, String backend, String text)` injects skill markdown directly into the user message for non-Claude agents when prefixed with `/<skill>`.

### 2.7 Lite History — `LiteHistory.java`
- **Path**: `app/src/main/java/app/buddy/assistant/LiteHistory.java` (160 lines)
- **Design**: Pure-Java, unit-testable helper (`tools/lite-history-test.sh`).
- **Behavior**: For small/on-phone models (`Lite.on(ses)`), each message starts a fresh OpenCode conversation. `LiteHistory.of(List<Item>, boolean screen)` formats up to `MAX_EXCHANGES = 10` recent exchanges within `MAX_BYTES = 20_000` UTF-8 bytes (`MAX_MESSAGE = 3_000` chars per message).
- **Filtering precedent**: `Kind.RULE` (notification rule runs containing someone else's message) leaves out the untrusted input; `Kind.STEP` omits tool results so small models don't re-act on stale screen IDs.

---

## 3. Existing Database, Secrets, Backup & Threading

| Concern | Existing Implementation | Source Location |
|---|---|---|
| Android-side SQLite | **None.** No `android.database.sqlite.*` usage in `app/src`. | Verified via repo-wide grep |
| Linux-side SQLite | OpenCode 2's `root/.local/share/opencode/opencode.db` (cleaned via Node's `node:sqlite` during backup/restore). | `linux/opencode-db.js`, `Backup.java` |
| Secrets storage | Android Keystore `AES/GCM/NoPadding` encrypted values in `SharedPreferences("secrets")`. | `Secrets.java` |
| LLM Provider HTTP | `java.net.HttpURLConnection` directly (zero HTTP deps); keys injected by `Relay`. | `Providers.java`, `Relay.java` |
| Small-job LLM calls | One-off headless Claude Code (`claude -p --model haiku --tools '' --no-session-persistence`) or Codex (`CodexDictation.review`). Respects privacy check `Reviewer.names()`. | `Reviewer.java` |
| Project folders | Relative paths under `/root/.buddy/work`, validated by `FilePlaces.validProject()`. Own folders live in `chats/<slug>-<id6>`. | `FilePlaces.java` |
| Agent teams | Child `Session`s with `parent = leaderId`, `member = memberId`, `goal`, `agent`, `model`. | `Team.java` |
| Backup & restore | `android:allowBackup="false"`. Explicit ZIP export/import to `Downloads/Buddy`. Strictly excludes incognito chats (`privateNow()`, `PrivateLeft`) and safety-sensitive prefs (`SAFETY`). | `AndroidManifest.xml`, `Backup.java` |
| Storage reporting | Measures app data by known folders and `StorageStatsManager`. | `Storage.java` |
| Background work | Standard `Executors.newSingleThreadExecutor()`, `newCachedThreadPool()`, `ScheduledExecutorService`, raw `new Thread(...)`, and main-thread `Handler`. No WorkManager or Room. | `Sessions.java`, `StepLog.java`, `Browser.java`, `Helper.java`, `ChatHub.java` |
| Embedding / vector libs | **None.** Only speaker-embedding C headers exist inside vendored `sherpa-onnx/c-api.h` (unrelated to text embeddings). | Verified via repo-wide grep |

---

## 4. Conversation Cleaning & Summarization Reality

Buddy does **not** currently implement a unified, app-side conversation cleaning or summarization pipeline across all 10 agents:
1. **Claude Code compaction**: Emits `system` / `compact_boundary` events received in `ChatHub.onEvent()`. This is the only agent that currently notifies Buddy when compaction happens.
2. **Codex context reporting**: Emits `buddy_context` events with token counts (`used`, `window`), but no compaction event.
3. **Lite mode**: Does not summarize; `LiteHistory.of()` drops older exchanges beyond `MAX_EXCHANGES = 10` or `MAX_BYTES = 20_000`.
4. **Handover / reseed**: `ChatHub.transcript()` truncates from the start to fit `HANDOVER_MAX = 60_000` UTF-8 bytes without summarizing.

Therefore, the persistent memory system **cannot rely solely on compaction events**. It should hook into:
- **Primary trigger**: `ChatHub.runEnded(ses, handed)` (after a completed, non-error, non-incognito, non-rule run — similar to `nameNow(ses)`), debounced/watermarked per session so each message range is processed once.
- **Secondary trigger**: `compact_boundary` in `ChatHub.onEvent()` (flushes any unextracted messages before context is compacted).
- **Drop-off trigger (Lite mode)**: When `LiteHistory` is about to exclude older exchanges, extract memories from them before they fall out of the window.

---

## 5. Natural Integration Points (Minimal Footprint)

To keep `ChatHub.java` and `Tools.java` changes minimal:
1. **`BuddyApp.java` / `BuddyCore.java`**: Optional lazy initialization of `MemoryManager.get(app)` (no heavy work on app startup).
2. **`ChatHub.send()`**: One hook call to `MemoryManager.get(app).buildContextBlock(ses, forAgent)` (bounded timeout/budget, cached/fast local lookup) appended after static prompt/handover prefixes.
3. **`ChatHub.onEvent()` (`compact_boundary`)**: One call to `MemoryManager.get(app).onCompaction(ses)`.
4. **`ChatHub.runEnded()`**: One non-blocking call to `MemoryManager.get(app).onRunEnded(ses, handed)`.
5. **`ChatHub.deleteOne()`**: One call to `MemoryManager.get(app).onChatDeleted(s.id)` for privacy cleanup (optional: user keeps or removes memories derived from a deleted chat; incognito never writes any).
6. **`Tools.java`**: Optional read/write/delete MCP tools (`memory_search`, `memory_save`, `memory_forget`) added in a later phase, gated by `ToolSwitch` and restricted for `ruleRun()`.
7. **`Backup.java`**: Include/exclude policy for the `memory.db` file (SQLite WAL checkpoint before copying, optional user toggle).
8. **`Storage.java`**: Report `memory.db` size under Storage settings.
