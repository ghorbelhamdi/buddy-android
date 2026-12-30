package com.omniroute.android.usage.storage

/**
 * One request, as the log keeps it: the columns the spend path actually reads.
 *
 * Trimmed from `RequestLogEntity` on purpose. The entity carries twenty-odd columns for the activity
 * screens; a spending cap reads six numbers and two identities, and a store that carries only those cannot
 * silently start depending on a column the ledger never needed.
 */
data class RequestLogEntry(
    val id: String,
    val timestampEpochMs: Long,
    val providerId: String?,
    val requestedModel: String,
    val resolvedModel: String?,
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val cacheReadTokens: Long? = null,
    val cacheWriteTokens: Long? = null
)

/** What one model on one provider cost since a moment: the shape a spending cap sums. */
data class SpendGroup(
    val providerId: String?,
    val modelId: String?,
    val callCount: Long,
    val promptTokens: Long,
    val completionTokens: Long,
    val cacheReadTokens: Long,
    val cacheWriteTokens: Long,
    val newestEpochMs: Long
)

/**
 * The request log on plain SQLite: the other half of a budget that must not under-count.
 *
 * The ledger ([LedgerStore]) answers "how many requests today"; this answers "what did they cost", and the
 * two have to agree. Ported from `data/db/dao/Daos.kt` (`RequestLogDao`) with its rules intact:
 *
 * - **A request is written once, by id, with `INSERT OR REPLACE`.** A retry that re-reports the same id
 *   replaces its row rather than adding a second one, which is the difference between a cap that counts and a
 *   cap that drifts. That is the property this store's test proves.
 * - **The spend query groups in SQL**, by provider and by `resolvedModel` falling back to `requestedModel`,
 *   with `COALESCE(SUM(...), 0)` so a NULL column sums as zero rather than as NULL.
 * - **Retention is two prunes, exactly as they were**: by age, and then a hard cap that deletes by timestamp
 *   rather than by id, so the row count stays bounded without SQLite building a list of ids. Ties at the
 *   cutoff are kept, which errs toward keeping a row the cap might need.
 *
 * Schema v1, added to `LedgerDatabase` beside the ledger table. No migration chain: no user has an older
 * database.
 */
class RequestLogStore(private val db: SqlExecutor) {

    /** Writes one request. Same id twice leaves one row: a retry must not be counted twice. */
    fun record(entry: RequestLogEntry) {
        db.exec(
            INSERT,
            listOf(
                entry.id,
                entry.timestampEpochMs,
                entry.providerId,
                entry.requestedModel,
                entry.resolvedModel,
                entry.promptTokens,
                entry.completionTokens,
                entry.cacheReadTokens,
                entry.cacheWriteTokens
            )
        )
    }

    /** What every model on every provider cost since [sinceEpochMs]. */
    fun spendGroupsSince(sinceEpochMs: Long): List<SpendGroup> =
        db.rows(SPEND_GROUPS, listOf(sinceEpochMs)).map { columns ->
            SpendGroup(
                providerId = columns[0] as String?,
                modelId = columns[1] as String?,
                callCount = (columns[2] as Number).toLong(),
                promptTokens = (columns[3] as Number).toLong(),
                completionTokens = (columns[4] as Number).toLong(),
                cacheReadTokens = (columns[5] as Number).toLong(),
                cacheWriteTokens = (columns[6] as Number).toLong(),
                newestEpochMs = (columns[7] as Number).toLong()
            )
        }

    /** The newest row at or after [sinceEpochMs], which is the one call the forecast is made from. */
    fun newestSince(sinceEpochMs: Long): RequestLogEntry? =
        db.row(NEWEST_SINCE, listOf(sinceEpochMs))?.let { columns ->
            RequestLogEntry(
                id = columns[0] as String,
                timestampEpochMs = (columns[1] as Number).toLong(),
                providerId = columns[2] as String?,
                requestedModel = columns[3] as String,
                resolvedModel = columns[4] as String?,
                promptTokens = (columns[5] as Number).toLong(),
                completionTokens = (columns[6] as Number).toLong(),
                cacheReadTokens = (columns[7] as Number?)?.toLong(),
                cacheWriteTokens = (columns[8] as Number?)?.toLong()
            )
        }

    /** Age-based retention: rows older than [cutoffEpochMs] go. */
    fun pruneExpired(cutoffEpochMs: Long): Int = db.update(DELETE_EXPIRED, listOf(cutoffEpochMs))

    /**
     * Storage backstop: keeps the [keepCount] newest rows and deletes by timestamp rather than by id.
     *
     * The subquery names the oldest row that survives - the nth newest - and everything strictly older goes.
     * Rows sharing that exact timestamp are kept, which errs toward keeping one the cap might need.
     */
    fun pruneToHardCap(keepCount: Int): Int = db.update(DELETE_TO_CAP, listOf(keepCount))

    companion object {

        const val CREATE_TABLE = """
            CREATE TABLE IF NOT EXISTS request_logs (
                id TEXT NOT NULL PRIMARY KEY,
                timestampEpochMs INTEGER NOT NULL,
                providerId TEXT,
                requestedModel TEXT NOT NULL,
                resolvedModel TEXT,
                promptTokens INTEGER NOT NULL DEFAULT 0,
                completionTokens INTEGER NOT NULL DEFAULT 0,
                cacheReadTokens INTEGER,
                cacheWriteTokens INTEGER
            )
        """

        val CREATE_INDICES = listOf(
            "CREATE INDEX IF NOT EXISTS index_request_logs_timestampEpochMs ON request_logs(timestampEpochMs)"
        )

        private const val INSERT = """
            INSERT OR REPLACE INTO request_logs (
                id, timestampEpochMs, providerId, requestedModel, resolvedModel,
                promptTokens, completionTokens, cacheReadTokens, cacheWriteTokens
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """

        private const val SPEND_GROUPS = """
            SELECT providerId AS providerId,
                   COALESCE(resolvedModel, requestedModel) AS modelId,
                   COUNT(*) AS callCount,
                   COALESCE(SUM(promptTokens), 0) AS promptTokens,
                   COALESCE(SUM(completionTokens), 0) AS completionTokens,
                   COALESCE(SUM(cacheReadTokens), 0) AS cacheReadTokens,
                   COALESCE(SUM(cacheWriteTokens), 0) AS cacheWriteTokens,
                   MAX(timestampEpochMs) AS newestEpochMs
            FROM request_logs
            WHERE timestampEpochMs >= ?
            GROUP BY providerId, COALESCE(resolvedModel, requestedModel)
        """

        private const val NEWEST_SINCE = """
            SELECT id, timestampEpochMs, providerId, requestedModel, resolvedModel,
                   promptTokens, completionTokens, cacheReadTokens, cacheWriteTokens
            FROM request_logs WHERE timestampEpochMs >= ?
            ORDER BY timestampEpochMs DESC LIMIT 1
        """

        private const val DELETE_EXPIRED = "DELETE FROM request_logs WHERE timestampEpochMs < ?"

        private const val DELETE_TO_CAP = """
            DELETE FROM request_logs WHERE timestampEpochMs < (
                SELECT timestampEpochMs FROM request_logs ORDER BY timestampEpochMs DESC
                LIMIT 1 OFFSET MAX(? - 1, 0)
            )
        """
    }
}
