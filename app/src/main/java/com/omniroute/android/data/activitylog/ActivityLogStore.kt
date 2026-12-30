package com.omniroute.android.data.activitylog

import com.omniroute.android.usage.storage.SqlExecutor

/** One row of the activity log, as the store reads and writes it. */
data class ActivityLogRecord(
    val id: String,
    val atEpochMs: Long,
    val kind: String,
    val severity: String,
    val summary: String,
    val payload: String? = null,
    val correlationId: String? = null,
    val repeatCount: Long = 1,
    val firstAtEpochMs: Long = atEpochMs,
    val payloadTruncated: Boolean = false
)

/** The filter the screen and the export both use. */
data class ActivityLogFilter(
    val kind: String? = null,
    val severity: String? = null,
    val correlationIdLike: String? = null,
    val fromEpochMs: Long = Long.MIN_VALUE,
    val toEpochMs: Long = Long.MAX_VALUE,
    val searchLike: String? = null,
    val limit: Int = 200
)

/**
 * The activity log on plain SQLite.
 *
 * Ported from `data/activitylog/ActivityLogDao.kt` with the one rule that is easy to lose in a rewrite:
 * **an event that repeats is coalesced, not appended.** The store tries to bump the existing row first -
 * `repeatCount + 1`, the newer timestamp, and the newest payload when there is one - and inserts only when
 * nothing matched. A loop that fires the same warning two hundred times stays one row with a count of two
 * hundred, instead of the log becoming the thing that fills the disk and the screen becoming a wall of the
 * same line.
 *
 * The filter is built from the parts that are present rather than from `(? IS NULL OR column = ?)`: same
 * results, half the placeholders, and no chance of an argument list drifting out of step with the SQL.
 *
 * Schema v1 in `LedgerDatabase`. No migration chain.
 */
class ActivityLogStore(private val db: SqlExecutor) : ActivitySink {

    /**
     * Writes an event, or folds it into the row it repeats.
     *
     * Returns true when a new row was written, false when an existing one was bumped - the writer reports
     * those differently ("first occurrence" reads differently from "and again").
     */
    override fun record(record: ActivityLogRecord): Boolean {
        val bumped = db.update(BUMP, listOf(record.atEpochMs, record.payload, record.id))
        if (bumped > 0) return false
        db.exec(
            INSERT,
            listOf(
                record.id,
                record.atEpochMs,
                record.kind,
                record.severity,
                record.summary,
                record.payload,
                record.correlationId,
                record.repeatCount,
                record.firstAtEpochMs,
                if (record.payloadTruncated) 1 else 0
            )
        )
        return true
    }

    /** The screen's query: filtered, newest first. */
    fun recent(filter: ActivityLogFilter = ActivityLogFilter()): List<ActivityLogRecord> =
        select(filter, newestFirst = true)

    /** The export's query: the same filter, oldest first. */
    fun oldestFirst(filter: ActivityLogFilter = ActivityLogFilter()): List<ActivityLogRecord> =
        select(filter, newestFirst = false)

    fun count(): Int = db.row(COUNT)?.firstOrNull()?.let { (it as Number).toInt() } ?: 0

    /**
     * Deletes quiet rows older than [cutoffEpochMs]. The failure window is a separate call because a failure
     * outlives a quiet row: deleting both on one clock would delete the evidence first.
     */
    override fun pruneChatter(cutoffEpochMs: Long): Int = db.update(PRUNE_CHATTER, listOf(cutoffEpochMs))

    /** Deletes warning and error rows older than [cutoffEpochMs]. */
    override fun pruneFailures(cutoffEpochMs: Long): Int = db.update(PRUNE_FAILURES, listOf(cutoffEpochMs))

    /**
     * Enforces the ceiling, keeping the newest [keepCount] rows.
     *
     * By timestamp rather than by id, so SQLite never builds a list of ids to delete, and **ties at the cutoff
     * are kept**: deleting strictly older rows errs toward keeping one the cap might need, and a log that
     * occasionally holds a few rows too many is a better failure than one that drops a row it was asked to keep.
     */
    override fun pruneToCap(keepCount: Int): Int = db.update(PRUNE_TO_CAP, listOf(keepCount))

    fun oldestAtEpochMs(): Long? = db.row(OLDEST)?.firstOrNull()?.let { (it as Number).toLong() }

    private fun select(filter: ActivityLogFilter, newestFirst: Boolean): List<ActivityLogRecord> {
        val (where, args) = where(filter)
        val order = if (newestFirst) "ORDER BY atEpochMs DESC, id DESC" else "ORDER BY atEpochMs ASC, id ASC"
        return db.rows("$SELECT $where $order LIMIT ?", args + filter.limit).map(::row)
    }

    private fun where(filter: ActivityLogFilter): Pair<String, List<Any?>> {
        val clauses = ArrayList<String>()
        val args = ArrayList<Any?>()
        filter.kind?.let { clauses.add("kind = ?"); args.add(it) }
        filter.severity?.let { clauses.add("severity = ?"); args.add(it) }
        filter.correlationIdLike?.let { clauses.add("correlationId LIKE ?"); args.add(it) }
        clauses.add("atEpochMs >= ?"); args.add(filter.fromEpochMs)
        clauses.add("atEpochMs <= ?"); args.add(filter.toEpochMs)
        filter.searchLike?.let {
            clauses.add("(summary LIKE ? OR payload LIKE ?)"); args.add(it); args.add(it)
        }
        return "WHERE " + clauses.joinToString(" AND ") to args
    }

    private fun row(columns: List<Any?>): ActivityLogRecord = ActivityLogRecord(
        id = columns[0] as String,
        atEpochMs = (columns[1] as Number).toLong(),
        kind = columns[2] as String,
        severity = columns[3] as String,
        summary = columns[4] as String,
        payload = columns[5] as String?,
        correlationId = columns[6] as String?,
        repeatCount = (columns[7] as Number).toLong(),
        firstAtEpochMs = (columns[8] as Number).toLong(),
        payloadTruncated = (columns[9] as Number).toLong() != 0L
    )

    companion object {

        const val CREATE_TABLE = """
            CREATE TABLE IF NOT EXISTS activity_log (
                id TEXT NOT NULL PRIMARY KEY,
                atEpochMs INTEGER NOT NULL,
                kind TEXT NOT NULL,
                severity TEXT NOT NULL,
                summary TEXT NOT NULL,
                payload TEXT,
                correlationId TEXT,
                repeatCount INTEGER NOT NULL DEFAULT 1,
                firstAtEpochMs INTEGER NOT NULL,
                payloadTruncated INTEGER NOT NULL DEFAULT 0
            )
        """

        val CREATE_INDICES = listOf(
            "CREATE INDEX IF NOT EXISTS index_activity_log_atEpochMs ON activity_log(atEpochMs)",
            "CREATE INDEX IF NOT EXISTS index_activity_log_correlationId_atEpochMs ON activity_log(correlationId, atEpochMs)",
            "CREATE INDEX IF NOT EXISTS index_activity_log_kind_atEpochMs ON activity_log(kind, atEpochMs)",
            "CREATE INDEX IF NOT EXISTS index_activity_log_severity_atEpochMs ON activity_log(severity, atEpochMs)"
        )

        /** The coalescing rule, verbatim from the DAO: count up, move the time, take the newest payload. */
        private const val BUMP =
            "UPDATE activity_log SET repeatCount = repeatCount + 1, atEpochMs = ?, " +
                "payload = COALESCE(?, payload) WHERE id = ?"

        private const val INSERT = """
            INSERT OR IGNORE INTO activity_log (
                id, atEpochMs, kind, severity, summary, payload, correlationId,
                repeatCount, firstAtEpochMs, payloadTruncated
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """

        private const val SELECT = """
            SELECT id, atEpochMs, kind, severity, summary, payload, correlationId,
                   repeatCount, firstAtEpochMs, payloadTruncated
            FROM activity_log
        """

        /**
         * The two age windows, split by severity. `severity NOT IN (...)` rather than a list of quiet
         * severities: a severity this build does not know is treated as a failure and kept, which is the safe
         * direction for a row nobody has read yet.
         */
        private const val PRUNE_CHATTER =
            "DELETE FROM activity_log WHERE atEpochMs < ? AND severity NOT IN ('warning', 'error')"

        private const val PRUNE_FAILURES =
            "DELETE FROM activity_log WHERE atEpochMs < ? AND severity IN ('warning', 'error')"

        private const val PRUNE_TO_CAP =
            "DELETE FROM activity_log WHERE atEpochMs < " +
                "(SELECT atEpochMs FROM activity_log ORDER BY atEpochMs DESC LIMIT 1 OFFSET ?)"

        private const val COUNT = "SELECT COUNT(*) FROM activity_log"
        private const val OLDEST = "SELECT MIN(atEpochMs) FROM activity_log"
    }
}
