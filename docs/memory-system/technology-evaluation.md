# Technology Evaluation: Storage & Retrieval Options on Android

This evaluation accounts for Buddy's actual constraints discovered in `app/build.gradle.kts` and `tools/editions.list`:
- **Java 8**, currently **zero external Gradle dependencies**.
- **minSdk 30** (Android 11), **compileSdk / targetSdk 36**.
- **ARM64** primary target (with `extractNativeLibs = true`).
- **F-Droid reproducibility** priority for the `fdroid` flavor.
- **100% offline-capable** requirement (especially when paired with on-phone models via `BuddyEngine` / `OnPhone`).

---

## 1. Storage & Search Options Comparison

| Criterion | **Android SQLite + FTS5 (Chosen)** | SQLite + In-Process Float32 Vectors | SQLite + `sqlite-vec` (custom `.so`) | Separate Embedded Vector DB (e.g., ObjectBox / HNSWlib JNI) |
|---|---|---|---|---|
| **Android compatibility (API 30–36)** | Native built-in (`android.database.sqlite.*`). | Native built-in. | Requires custom `libsqlite3.so` + `vec0.so` (framework SQLite disables `load_extension`). | Requires third-party AARs / native `.so` builds. |
| **Java 8 integration** | Seamless. Zero dependencies. | Seamless. Zero dependencies. | Complex custom JNI & SQLite bindings. | Adds Gradle plugin / annotation processor / generated code. |
| **APK size impact** | **0 KB** | **0 KB** | ~1.5–4 MB per ABI | ~3–10 MB per ABI |
| **RAM overhead** | **~0 MB extra** (SQLite page cache only) | ~15–60 MB for 10k vectors | Low (paged) | Moderate–High (graph + vectors) |
| **Storage overhead** | Minimal (text + FTS5 inverted index) | +15–60 MB BLOBs per 10k memories | Similar BLOB + virtual table overhead | Separate DB files + graph overhead |
| **Query latency (mid-range phone)** | **~1–5 ms**, 100% offline | ~2–8 ms local + 150–600 ms if remote query embedding | Fast at 50k+, higher binding overhead | Sub-ms at 100k+, overkill below 20k |
| **Network / API cost** | **None** for retrieval or storage | Requires embedding API or local server | Requires embedding model | Requires embedding model |
| **Model migration complexity** | **None** (no vector space drift) | Requires versioned re-indexing | Requires versioned re-indexing | Requires versioned re-indexing |
| **F-Droid & maintenance** | **Minimal** | Low | High | High |
| **Exact scope filtering** | Trivial & exact in SQL | Trivial in SQL | Trivial in SQL with version caveats | Post-filtering can hurt recall |

---

## 2. Final Decision: SQLite + FTS5 Only (No Vector Database)

**Decision**: Remove vector databases, embedding tables, and embedding API calls from the plan. Use **Android built-in SQLite (`memory.db`, WAL mode) + SQLite FTS5** with `tags` (keyword/synonym hints generated at extraction time), `memory_key`, `importance`, `pinned`, and `recency` ranking.

### Why this is the right fit for Buddy
1. **Zero bloat, maximum speed**: 0 KB added to APK, ~1–5 ms local retrieval, zero embedding latency on `ChatHub.send()`, zero extra RAM for vector arrays.
2. **100% offline & private**: Memory storage and retrieval never call any external embedding API and never leak memory text to another provider.
3. **Zero model-drift maintenance**: No embedding model versions, dimensions, or background re-indexing migrations to maintain.
4. **Matches Buddy's architecture**: Pure Java 8, zero Gradle dependencies, F-Droid reproducible builds, and single-file app-private SQLite backup.
5. **High practical recall for structured agent memory**: Combining `content` + `memory_key` + `tags` (2–5 synonyms/keywords) in FTS5 plus always injecting a couple of `pinned` / top-importance scope memories covers the vast majority of real personal, project, and agent memory lookups.

### Known Tradeoff
- Pure FTS5 performs **lexical** matching (keywords, prefixes, and extracted `tags`), not dense semantic paraphrase matching. For Buddy's personal/project/agent memories this is an acceptable, pragmatic tradeoff in exchange for simplicity, speed, privacy, and zero dependencies.
- If a real need for dense semantic search ever emerges later, an optional `memory_embeddings` table can be added via a forward-only SQLite migration without altering `memories` or `MemoryManager`.
