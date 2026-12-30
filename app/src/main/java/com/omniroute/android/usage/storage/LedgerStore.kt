package com.omniroute.android.usage.storage

/**
 * The little SQL surface the ledger needs, so its rules can be tested without a phone.
 *
 * `android.database.sqlite.SQLiteDatabase` is the real implementation and it is the only one in the app;
 * a test uses a fake that records statements and can fail on purpose. That split is the whole reason this
 * interface exists: the ledger's atomicity is the one property of the storage rewrite that must not be
 * taken on trust, and it is also the one property a device test would take ten minutes to check.
 */
interface SqlExecutor {

    /** Runs a statement. [args] are bound, never spliced into the SQL. */
    fun exec(sql: String, args: List<Any?> = emptyList())

    /** Runs an UPDATE/DELETE and answers how many rows it changed. */
    fun update(sql: String, args: List<Any?> = emptyList()): Int

    /** One row's columns, or null when nothing matched. Column order is the SELECT's own order. */
    fun row(sql: String, args: List<Any?> = emptyList()): List<Any?>?

    /** Every matching row, each as its columns in the SELECT's order. */
    fun rows(sql: String, args: List<Any?> = emptyList()): List<List<Any?>>

    /**
     * Runs [block] inside one transaction: everything it writes lands, or nothing does.
     *
     * The real one is `beginTransaction()` / `setTransactionSuccessful()` / `endTransaction()` in a
     * try/finally, which is exactly what Room's `withTransaction` wraps - the engine underneath is the same
     * SQLite, so nothing about the guarantee changes by leaving Room.
     */
    fun <T> inTransaction(block: () -> T): T
}

/** One request's contribution to the ledger, as the writer knows it. */
data class LedgerWrite(
    val id: String,
    val dayKey: String,
    val providerId: String,
    val accountId: String?,
    val modelId: String,
    val requests: Long = 1,
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val atEpochMs: Long = 0
)

/** One day's usage for one provider, account and model: the row a provider budget counts. */
data class LedgerRow(
    val id: String,
    val dayKey: String,
    val providerId: String,
    val accountId: String?,
    val modelId: String,
    val requests: Long,
    val promptTokens: Long,
    val completionTokens: Long,
    val cacheReadTokens: Long,
    val cacheWriteTokens: Long,
    val firstEpochMs: Long,
    val lastEpochMs: Long
)

/**
 * The usage ledger on plain SQLite, with the same three operations the Room DAO had.
 *
 * Ported from `data/db/dao/BudgetLedgerDao.kt` without changing a rule:
 *
 * - **The bump is an `UPDATE ... SET x = x + n`, not a read-modify-write in Kotlin**, so two requests
 *   finishing at the same moment cannot lose one of their counts.
 * - **When the update finds no row** - the day's first request for that model - the row is inserted, and
 *   `INSERT OR IGNORE` on the primary key makes that safe to race.
 * - **Both happen in one transaction**, so the ledger can never hold a bump without its insert or the other
 *   way round. That is the property the rewrite must keep, and it is the first thing tested.
 *
 * The schema is v1, built from the entity: there is no user with an older database, so there is no migration
 * chain to carry (`OmniDatabase`'s 22 versions exist for an app that shipped).
 */
class LedgerStore(private val db: SqlExecutor) {

    /**
     * Adds one request to its day's row, inserting the row when this is the day's first for that model.
     *
     * Returns true when it inserted a new row, which the caller reports differently from a bump ("first
     * request today" reads differently from "another request").
     */
    fun record(write: LedgerWrite): Boolean = db.inTransaction {
        val bumped = db.update(
            BUMP,
            listOf(
                write.requests,
                write.promptTokens,
                write.completionTokens,
                write.cacheReadTokens,
                write.cacheWriteTokens,
                write.atEpochMs,
                write.id
            )
        )
        if (bumped > 0) {
            false
        } else {
            db.exec(
                INSERT,
                listOf(
                    write.id,
                    write.dayKey,
                    write.providerId,
                    write.accountId,
                    write.modelId,
                    write.requests,
                    write.promptTokens,
                    write.completionTokens,
                    write.cacheReadTokens,
                    write.cacheWriteTokens,
                    write.atEpochMs,
                    write.atEpochMs
                )
            )
            true
        }
    }

    /** Every row at or after [fromDayKey]: the whole window a budget can read. */
    fun since(fromDayKey: String): List<LedgerRow> =
        db.rows(SELECT_SINCE, listOf(fromDayKey)).map { columns ->
            LedgerRow(
                id = columns[0] as String,
                dayKey = columns[1] as String,
                providerId = columns[2] as String,
                accountId = columns[3] as String?,
                modelId = columns[4] as String,
                requests = (columns[5] as Number).toLong(),
                promptTokens = (columns[6] as Number).toLong(),
                completionTokens = (columns[7] as Number).toLong(),
                cacheReadTokens = (columns[8] as Number).toLong(),
                cacheWriteTokens = (columns[9] as Number).toLong(),
                firstEpochMs = (columns[10] as Number).toLong(),
                lastEpochMs = (columns[11] as Number).toLong()
            )
        }

    /** Deletes whole days older than [cutoffDayKey]. Returns how many rows went. */
    fun pruneBefore(cutoffDayKey: String): Int = db.update(DELETE_BEFORE, listOf(cutoffDayKey))

    fun count(): Int = db.row(COUNT)?.firstOrNull()?.let { (it as Number).toInt() } ?: 0

    companion object {

        /** Schema v1, built from `BudgetLedgerEntity`. No migrations: nobody has an older database. */
        const val CREATE_TABLE = """
            CREATE TABLE IF NOT EXISTS budget_ledger (
                id TEXT NOT NULL PRIMARY KEY,
                dayKey TEXT NOT NULL,
                providerId TEXT NOT NULL,
                accountId TEXT,
                modelId TEXT NOT NULL DEFAULT '',
                requests INTEGER NOT NULL DEFAULT 0,
                promptTokens INTEGER NOT NULL DEFAULT 0,
                completionTokens INTEGER NOT NULL DEFAULT 0,
                cacheReadTokens INTEGER NOT NULL DEFAULT 0,
                cacheWriteTokens INTEGER NOT NULL DEFAULT 0,
                firstEpochMs INTEGER NOT NULL DEFAULT 0,
                lastEpochMs INTEGER NOT NULL DEFAULT 0
            )
        """

        val CREATE_INDICES = listOf(
            "CREATE INDEX IF NOT EXISTS index_budget_ledger_dayKey ON budget_ledger(dayKey)",
            "CREATE INDEX IF NOT EXISTS index_budget_ledger_providerId_accountId ON budget_ledger(providerId, accountId)"
        )

        private const val BUMP = """
            UPDATE budget_ledger SET
                requests = requests + ?,
                promptTokens = promptTokens + ?,
                completionTokens = completionTokens + ?,
                cacheReadTokens = cacheReadTokens + ?,
                cacheWriteTokens = cacheWriteTokens + ?,
                lastEpochMs = ?
            WHERE id = ?
        """

        private const val INSERT = """
            INSERT OR IGNORE INTO budget_ledger (
                id, dayKey, providerId, accountId, modelId,
                requests, promptTokens, completionTokens, cacheReadTokens, cacheWriteTokens,
                firstEpochMs, lastEpochMs
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """

        private const val SELECT_SINCE = """
            SELECT id, dayKey, providerId, accountId, modelId,
                   requests, promptTokens, completionTokens, cacheReadTokens, cacheWriteTokens,
                   firstEpochMs, lastEpochMs
            FROM budget_ledger WHERE dayKey >= ? ORDER BY dayKey, providerId, accountId, modelId
        """

        private const val DELETE_BEFORE = "DELETE FROM budget_ledger WHERE dayKey < ?"

        private const val COUNT = "SELECT COUNT(*) FROM budget_ledger"
    }
}
