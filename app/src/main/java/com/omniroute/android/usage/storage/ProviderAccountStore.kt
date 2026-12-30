package com.omniroute.android.usage.storage

/**
 * One provider account, exactly as `provider_accounts` holds it: all thirty-four columns.
 *
 * Every column is here on purpose. A trimmed row would be cheaper and would silently drop the field a later
 * screen needs, and this port's one real risk is a column that one path writes and the other loses. The
 * round-trip test fills every field, writes it, reads it back and compares, so a column added to the schema
 * and forgotten here fails a test instead of losing data.
 *
 * No credential lives in this row. The api key, access token and refresh token are in the Keystore-backed
 * vault, keyed by [id]; the table keeps [maskedCredential] - the last few characters a card can show - and
 * nothing that could authenticate anything.
 */
data class ProviderAccountRow(
    val id: String,
    val providerId: String,
    val authType: String,
    val displayName: String,
    val email: String? = null,
    val priority: Int = 0,
    val isActive: Boolean = true,
    val defaultModel: String? = null,
    val projectId: String? = null,
    val tokenExpiresAtEpochMs: Long? = null,
    val scope: String? = null,
    val oauthClientBinding: String? = null,
    val chatgptAccountId: String? = null,
    val maskedCredential: String? = null,
    val backoffLevel: Int = 0,
    val rateLimitedUntilEpochMs: Long? = null,
    val lastErrorCode: Int? = null,
    val lastErrorMessage: String? = null,
    val lastErrorAtEpochMs: Long? = null,
    val consecutiveUseCount: Int = 0,
    val totalRequests: Long = 0,
    val totalFailures: Long = 0,
    val avgLatencyMs: Long = 0,
    val consecutiveFailures: Int = 0,
    val lastUsedAtEpochMs: Long? = null,
    val providerSpecificDataJson: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val testStatus: String? = null,
    val lastErrorType: String? = null,
    val lastErrorSource: String? = null,
    val lastTestedAtEpochMs: Long? = null,
    val quotaVisible: Boolean? = null,
    val quotaWindowThresholdsJson: String? = null
)

/**
 * The provider accounts on plain SQLite, with the request path's read cost as a stated property.
 *
 * Ported from `data/db/dao/Daos.kt` (`ProviderAccountDao`) with its rules intact, and with one property made
 * explicit because Room hid it: **picking the accounts for a request is one query, not a query per account**.
 *
 * - [eligibleFor] answers the whole question in a single statement - active, not cooling down, in the order
 *   the rotation wants - so the number of statements a request costs does not grow with the number of
 *   accounts a person has configured. A per-row loop would pass every correctness test and still turn a
 *   forty-account setup into forty reads on the hot path. The test counts the statements.
 * - **The order is priority, then least-recently-used, then age.** `consecutiveUseCount` in the middle is
 *   what spreads load across equal-priority accounts: without it the first account takes every request.
 * - **Outcome writes are single UPDATE statements.** `totalRequests = totalRequests + 1` in SQL, never
 *   read-modify-write in Kotlin, because two requests finishing at once must both count; a read-modify-write
 *   loses one of them and that is the same class of bug the spend ledger's atomicity guards against.
 * - **A success clears the error and a terminal test status survives one.** `testStatus` is only moved by a
 *   test ([recordTest]); `recordSuccess` clears `lastErrorType` and leaves a `banned` or `expired` verdict
 *   alone, because a request that happened to succeed does not un-ban a credential.
 *
 * Schema v1, added to `LedgerDatabase` beside the ledger, the request log and the activity log. No migration
 * chain: no user has an older database than this one.
 */
class ProviderAccountStore(private val db: SqlExecutor) {

    /** Writes one account. Same id twice replaces the row rather than adding a second one. */
    fun upsert(row: ProviderAccountRow) {
        db.exec(INSERT, values(row))
    }

    /** Writes many accounts in one transaction: a provider import lands whole or not at all. */
    fun upsertAll(rows: List<ProviderAccountRow>) {
        db.inTransaction { rows.forEach { upsert(it) } }
    }

    fun byId(id: String): ProviderAccountRow? = db.row(SELECT_BY_ID, listOf(id))?.let(::toRow)

    /** Every account, for the list screen. One query, whatever the count. */
    fun all(): List<ProviderAccountRow> = db.rows(SELECT_ALL).map(::toRow)

    fun byProvider(providerId: String): List<ProviderAccountRow> =
        db.rows(SELECT_BY_PROVIDER, listOf(providerId)).map(::toRow)

    /**
     * The accounts a request may use right now, in the order it should try them.
     *
     * One statement. Active, not inside a cooldown window that has not passed, ordered by priority, then by
     * how often this account has been used in a row, then by age so the oldest account wins a tie.
     */
    fun eligibleFor(providerId: String, nowEpochMs: Long): List<ProviderAccountRow> =
        db.rows(SELECT_ELIGIBLE_FOR_PROVIDER, listOf(providerId, nowEpochMs)).map(::toRow)

    /** The same question across every provider: what a router picks from when the model decides. */
    fun allEligible(nowEpochMs: Long): List<ProviderAccountRow> =
        db.rows(SELECT_ALL_ELIGIBLE, listOf(nowEpochMs)).map(::toRow)

    /** How many connections are switched on: the number a Limits screen shows. */
    fun countActive(): Long = (db.row(COUNT_ACTIVE)?.firstOrNull() as? Number)?.toLong() ?: 0L

    fun setActive(id: String, isActive: Boolean, nowEpochMs: Long) {
        db.update(UPDATE_ACTIVE, listOf(isActive, nowEpochMs, id))
    }

    fun setPriority(id: String, priority: Int, nowEpochMs: Long) {
        db.update(UPDATE_PRIORITY, listOf(priority, nowEpochMs, id))
    }

    /**
     * Records a request that worked: it counts, it ends the cooldown, it clears the last error, and it moves
     * the latency average one quarter of the way toward this reading.
     */
    fun recordSuccess(id: String, latencyMs: Long, nowEpochMs: Long) {
        db.update(UPDATE_SUCCESS, listOf(latencyMs, latencyMs, latencyMs, nowEpochMs, nowEpochMs, id))
    }

    /** Records a failure that puts the account to sleep until [rateLimitedUntilEpochMs]. */
    fun recordCooldownFailure(
        id: String,
        backoffLevel: Int,
        rateLimitedUntilEpochMs: Long?,
        errorCode: Int?,
        errorMessage: String?,
        errorType: String?,
        errorSource: String?,
        nowEpochMs: Long
    ) {
        db.update(
            UPDATE_COOLDOWN_FAILURE,
            listOf(
                backoffLevel,
                rateLimitedUntilEpochMs,
                errorCode,
                errorMessage,
                nowEpochMs,
                errorType,
                errorSource,
                nowEpochMs,
                id
            )
        )
    }

    /** Ends a cooldown without claiming the credential works: only a test or a request can say that. */
    fun clearCooldown(id: String, nowEpochMs: Long) {
        db.update(UPDATE_CLEAR_COOLDOWN, listOf(nowEpochMs, id))
    }

    /**
     * Records what a test found, whatever it found.
     *
     * `lastTestedAtEpochMs` moves on a pass and on a fail - it says when the credential was last asked, which
     * is what lets a card say "untested" about a row nobody has checked. A pass clears the error fields but
     * does not touch the terminal status; only a later test can move that.
     */
    fun recordTest(
        id: String,
        testStatus: String,
        errorType: String?,
        errorSource: String?,
        errorCode: Int?,
        errorMessage: String?,
        nowEpochMs: Long
    ) {
        db.update(
            UPDATE_TEST,
            listOf(testStatus, nowEpochMs, errorType, errorSource, errorCode, errorMessage, errorType, nowEpochMs, nowEpochMs, id)
        )
    }

    /** Whether this connection's quota is shown. Null means "never set", which reads as visible. */
    fun setQuotaVisible(id: String, visible: Boolean?, nowEpochMs: Long) {
        db.update(UPDATE_QUOTA_VISIBLE, listOf(visible, nowEpochMs, id))
    }

    /** The per-window cutoffs as JSON text; null clears them. */
    fun setQuotaThresholds(id: String, json: String?, nowEpochMs: Long) {
        db.update(UPDATE_QUOTA_THRESHOLDS, listOf(json, nowEpochMs, id))
    }

    fun delete(id: String) {
        db.update(DELETE_BY_ID, listOf(id))
    }

    fun deleteAll() {
        db.update(DELETE_ALL)
    }

    companion object {
        /**
         * The columns, in the order [ProviderAccountRow] declares them and every statement lists them.
         *
         * One list for the insert, the selects and the row mapper: three lists that must agree are three
         * chances to disagree, and the disagreement would be a column silently shifted by one.
         */
        val COLUMNS = listOf(
            "id", "providerId", "authType", "displayName", "email", "priority", "isActive",
            "defaultModel", "projectId", "tokenExpiresAtEpochMs", "scope", "oauthClientBinding",
            "chatgptAccountId", "maskedCredential", "backoffLevel", "rateLimitedUntilEpochMs",
            "lastErrorCode", "lastErrorMessage", "lastErrorAtEpochMs", "consecutiveUseCount",
            "totalRequests", "totalFailures", "avgLatencyMs", "consecutiveFailures", "lastUsedAtEpochMs",
            "providerSpecificDataJson", "createdAtEpochMs", "updatedAtEpochMs", "testStatus",
            "lastErrorType", "lastErrorSource", "lastTestedAtEpochMs", "quotaVisible",
            "quotaWindowThresholdsJson"
        )

        private val LIST = COLUMNS.joinToString(", ")
        private val PLACEHOLDERS = COLUMNS.joinToString(", ") { "?" }
        private val SELECT_LIST = "SELECT $LIST FROM provider_accounts"

        val CREATE_TABLE = """
            CREATE TABLE provider_accounts (
                id TEXT NOT NULL PRIMARY KEY,
                providerId TEXT NOT NULL,
                authType TEXT NOT NULL,
                displayName TEXT NOT NULL,
                email TEXT,
                priority INTEGER NOT NULL DEFAULT 0,
                isActive INTEGER NOT NULL DEFAULT 1,
                defaultModel TEXT,
                projectId TEXT,
                tokenExpiresAtEpochMs INTEGER,
                scope TEXT,
                oauthClientBinding TEXT,
                chatgptAccountId TEXT,
                maskedCredential TEXT,
                backoffLevel INTEGER NOT NULL DEFAULT 0,
                rateLimitedUntilEpochMs INTEGER,
                lastErrorCode INTEGER,
                lastErrorMessage TEXT,
                lastErrorAtEpochMs INTEGER,
                consecutiveUseCount INTEGER NOT NULL DEFAULT 0,
                totalRequests INTEGER NOT NULL DEFAULT 0,
                totalFailures INTEGER NOT NULL DEFAULT 0,
                avgLatencyMs INTEGER NOT NULL DEFAULT 0,
                consecutiveFailures INTEGER NOT NULL DEFAULT 0,
                lastUsedAtEpochMs INTEGER,
                providerSpecificDataJson TEXT,
                createdAtEpochMs INTEGER NOT NULL,
                updatedAtEpochMs INTEGER NOT NULL,
                testStatus TEXT,
                lastErrorType TEXT,
                lastErrorSource TEXT,
                lastTestedAtEpochMs INTEGER,
                quotaVisible INTEGER,
                quotaWindowThresholdsJson TEXT
            )
        """.trimIndent()

        /**
         * Two indices, and both are shaped by a query rather than copied from the old schema.
         *
         * `(providerId, isActive, priority)` is the request path's own filter and order, so choosing an
         * account does not scan every account of every provider. `(isActive, priority)` serves the
         * cross-provider question. Room's old index on `providerId` alone is the prefix of the first, so
         * keeping it as well would be a second copy of the same index.
         */
        val CREATE_INDICES = listOf(
            "CREATE INDEX idx_provider_accounts_eligible ON provider_accounts (providerId, isActive, priority)",
            "CREATE INDEX idx_provider_accounts_active ON provider_accounts (isActive, priority)"
        )

        private val INSERT =
            "INSERT OR REPLACE INTO provider_accounts ($LIST) VALUES ($PLACEHOLDERS)"

        private val SELECT_BY_ID = "$SELECT_LIST WHERE id = ? LIMIT 1"

        private val SELECT_ALL = "$SELECT_LIST ORDER BY priority ASC, createdAtEpochMs ASC"

        private val SELECT_BY_PROVIDER =
            "$SELECT_LIST WHERE providerId = ? ORDER BY priority ASC, createdAtEpochMs ASC"

        private val SELECT_ELIGIBLE_FOR_PROVIDER =
            "$SELECT_LIST WHERE providerId = ? AND isActive = 1 " +
                "AND (rateLimitedUntilEpochMs IS NULL OR rateLimitedUntilEpochMs <= ?) " +
                "ORDER BY priority ASC, consecutiveUseCount ASC, createdAtEpochMs ASC"

        private val SELECT_ALL_ELIGIBLE =
            "$SELECT_LIST WHERE isActive = 1 " +
                "AND (rateLimitedUntilEpochMs IS NULL OR rateLimitedUntilEpochMs <= ?) " +
                "ORDER BY priority ASC, createdAtEpochMs ASC"

        private val COUNT_ACTIVE = "SELECT COUNT(*) FROM provider_accounts WHERE isActive = 1"

        private val UPDATE_ACTIVE =
            "UPDATE provider_accounts SET isActive = ?, updatedAtEpochMs = ? WHERE id = ?"

        private val UPDATE_PRIORITY =
            "UPDATE provider_accounts SET priority = ?, updatedAtEpochMs = ? WHERE id = ?"

        /**
         * The average moves a quarter of the way toward the new reading, and a reading of zero is ignored:
         * a cached answer that took no time must not drag the estimate down.
         */
        private val UPDATE_SUCCESS = """
            UPDATE provider_accounts
            SET totalRequests = totalRequests + 1,
                consecutiveUseCount = consecutiveUseCount + 1,
                consecutiveFailures = 0,
                backoffLevel = 0,
                rateLimitedUntilEpochMs = NULL,
                lastErrorCode = NULL,
                lastErrorMessage = NULL,
                lastErrorType = NULL,
                lastErrorSource = NULL,
                avgLatencyMs = CASE
                    WHEN ? <= 0 THEN avgLatencyMs
                    WHEN avgLatencyMs <= 0 THEN ?
                    ELSE ((avgLatencyMs * 3) + ?) / 4
                END,
                lastUsedAtEpochMs = ?,
                updatedAtEpochMs = ?
            WHERE id = ?
        """.trimIndent()

        private val UPDATE_COOLDOWN_FAILURE = """
            UPDATE provider_accounts
            SET totalRequests = totalRequests + 1,
                totalFailures = totalFailures + 1,
                consecutiveFailures = consecutiveFailures + 1,
                backoffLevel = ?,
                rateLimitedUntilEpochMs = ?,
                lastErrorCode = ?,
                lastErrorMessage = ?,
                lastErrorAtEpochMs = ?,
                lastErrorType = ?,
                lastErrorSource = ?,
                updatedAtEpochMs = ?
            WHERE id = ?
        """.trimIndent()

        private val UPDATE_CLEAR_COOLDOWN = """
            UPDATE provider_accounts
            SET backoffLevel = 0,
                consecutiveFailures = 0,
                rateLimitedUntilEpochMs = NULL,
                lastErrorCode = NULL,
                lastErrorMessage = NULL,
                lastErrorType = NULL,
                lastErrorSource = NULL,
                updatedAtEpochMs = ?
            WHERE id = ?
        """.trimIndent()

        /**
         * `lastErrorAtEpochMs` moves only when there is a new error to time. The CASE is why the error type
         * is bound twice: the first binding is the test, the second is the value to write.
         */
        private val UPDATE_TEST = """
            UPDATE provider_accounts
            SET testStatus = ?,
                lastTestedAtEpochMs = ?,
                lastErrorType = ?,
                lastErrorSource = ?,
                lastErrorCode = ?,
                lastErrorMessage = ?,
                lastErrorAtEpochMs = CASE WHEN ? IS NULL THEN lastErrorAtEpochMs ELSE ? END,
                updatedAtEpochMs = ?
            WHERE id = ?
        """.trimIndent()

        private val UPDATE_QUOTA_VISIBLE =
            "UPDATE provider_accounts SET quotaVisible = ?, updatedAtEpochMs = ? WHERE id = ?"

        private val UPDATE_QUOTA_THRESHOLDS =
            "UPDATE provider_accounts SET quotaWindowThresholdsJson = ?, updatedAtEpochMs = ? WHERE id = ?"

        private val DELETE_BY_ID = "DELETE FROM provider_accounts WHERE id = ?"

        private val DELETE_ALL = "DELETE FROM provider_accounts"

        private fun values(row: ProviderAccountRow): List<Any?> = listOf(
            row.id, row.providerId, row.authType, row.displayName, row.email, row.priority, row.isActive,
            row.defaultModel, row.projectId, row.tokenExpiresAtEpochMs, row.scope, row.oauthClientBinding,
            row.chatgptAccountId, row.maskedCredential, row.backoffLevel, row.rateLimitedUntilEpochMs,
            row.lastErrorCode, row.lastErrorMessage, row.lastErrorAtEpochMs, row.consecutiveUseCount,
            row.totalRequests, row.totalFailures, row.avgLatencyMs, row.consecutiveFailures,
            row.lastUsedAtEpochMs, row.providerSpecificDataJson, row.createdAtEpochMs, row.updatedAtEpochMs,
            row.testStatus, row.lastErrorType, row.lastErrorSource, row.lastTestedAtEpochMs, row.quotaVisible,
            row.quotaWindowThresholdsJson
        )

        /** The inverse of [values], position for position. */
        private fun toRow(cells: List<Any?>): ProviderAccountRow = ProviderAccountRow(
            id = cells.text(0),
            providerId = cells.text(1),
            authType = cells.text(2),
            displayName = cells.text(3),
            email = cells.textOrNull(4),
            priority = cells.int(5),
            isActive = cells.flag(6),
            defaultModel = cells.textOrNull(7),
            projectId = cells.textOrNull(8),
            tokenExpiresAtEpochMs = cells.longOrNull(9),
            scope = cells.textOrNull(10),
            oauthClientBinding = cells.textOrNull(11),
            chatgptAccountId = cells.textOrNull(12),
            maskedCredential = cells.textOrNull(13),
            backoffLevel = cells.int(14),
            rateLimitedUntilEpochMs = cells.longOrNull(15),
            lastErrorCode = cells.intOrNull(16),
            lastErrorMessage = cells.textOrNull(17),
            lastErrorAtEpochMs = cells.longOrNull(18),
            consecutiveUseCount = cells.int(19),
            totalRequests = cells.long(20),
            totalFailures = cells.long(21),
            avgLatencyMs = cells.long(22),
            consecutiveFailures = cells.int(23),
            lastUsedAtEpochMs = cells.longOrNull(24),
            providerSpecificDataJson = cells.textOrNull(25),
            createdAtEpochMs = cells.long(26),
            updatedAtEpochMs = cells.long(27),
            testStatus = cells.textOrNull(28),
            lastErrorType = cells.textOrNull(29),
            lastErrorSource = cells.textOrNull(30),
            lastTestedAtEpochMs = cells.longOrNull(31),
            quotaVisible = cells.flagOrNull(32),
            quotaWindowThresholdsJson = cells.textOrNull(33)
        )
    }
}

/**
 * The columns of a plain-SQLite row as Kotlin, in one place for every store in this package.
 *
 * SQLite hands back integers as `Long` and nothing as a typed null, so each of these is a cast with a rule
 * rather than a cast with a surprise: a flag is stored as 1 or 0, and a nullable flag stays null when the
 * column was never written - which is how "never set" survives a round trip.
 */
internal fun List<Any?>.text(index: Int): String = this[index] as String
internal fun List<Any?>.textOrNull(index: Int): String? = this[index] as String?
internal fun List<Any?>.long(index: Int): Long = (this[index] as Number).toLong()
internal fun List<Any?>.longOrNull(index: Int): Long? = (this[index] as? Number)?.toLong()
internal fun List<Any?>.int(index: Int): Int = (this[index] as Number).toInt()
internal fun List<Any?>.intOrNull(index: Int): Int? = (this[index] as? Number)?.toInt()
/**
 * A flag, from either form the value can arrive in.
 *
 * `bind()` writes a Kotlin Boolean as 1 or 0, and a cursor hands back a Long - but a fake, a JDBC driver or a future
 * binding can hand back the Boolean itself, and a cast to Number throws on it. Both are the same fact, so both are
 * accepted rather than one being declared the only real one.
 */
internal fun List<Any?>.flag(index: Int): Boolean = when (val value = this[index]) {
    is Boolean -> value
    is Number -> value.toLong() != 0L
    else -> throw IllegalArgumentException("not a flag: $value")
}

/** The same, and null stays null: a column nobody wrote is not false, it is unset. */
internal fun List<Any?>.flagOrNull(index: Int): Boolean? = when (val value = this[index]) {
    null -> null
    is Boolean -> value
    is Number -> value.toLong() != 0L
    else -> null
}
