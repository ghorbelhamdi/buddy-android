package com.omniroute.android.usage.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The columns, by position, for the test and for the fake it hands to the store.
 *
 * A top-level object rather than properties on the test class: a nested class in Kotlin cannot see the outer
 * class's instance members, and the fake is where every one of these is used.
 */
private object Col {
    val providerId = ProviderAccountStore.COLUMNS.indexOf("providerId")
    val priority = ProviderAccountStore.COLUMNS.indexOf("priority")
    val isActive = ProviderAccountStore.COLUMNS.indexOf("isActive")
    val backoffLevel = ProviderAccountStore.COLUMNS.indexOf("backoffLevel")
    val rateLimitedUntil = ProviderAccountStore.COLUMNS.indexOf("rateLimitedUntilEpochMs")
    val lastErrorCode = ProviderAccountStore.COLUMNS.indexOf("lastErrorCode")
    val lastErrorMessage = ProviderAccountStore.COLUMNS.indexOf("lastErrorMessage")
    val lastErrorAt = ProviderAccountStore.COLUMNS.indexOf("lastErrorAtEpochMs")
    val consecutiveUse = ProviderAccountStore.COLUMNS.indexOf("consecutiveUseCount")
    val totalRequests = ProviderAccountStore.COLUMNS.indexOf("totalRequests")
    val totalFailures = ProviderAccountStore.COLUMNS.indexOf("totalFailures")
    val avgLatency = ProviderAccountStore.COLUMNS.indexOf("avgLatencyMs")
    val consecutiveFailures = ProviderAccountStore.COLUMNS.indexOf("consecutiveFailures")
    val lastUsedAt = ProviderAccountStore.COLUMNS.indexOf("lastUsedAtEpochMs")
    val createdAt = ProviderAccountStore.COLUMNS.indexOf("createdAtEpochMs")
    val updatedAt = ProviderAccountStore.COLUMNS.indexOf("updatedAtEpochMs")
    val testStatus = ProviderAccountStore.COLUMNS.indexOf("testStatus")
    val lastErrorType = ProviderAccountStore.COLUMNS.indexOf("lastErrorType")
    val lastErrorSource = ProviderAccountStore.COLUMNS.indexOf("lastErrorSource")
    val lastTestedAt = ProviderAccountStore.COLUMNS.indexOf("lastTestedAtEpochMs")
}

/**
 * The provider accounts, on a fake that behaves like the table rather than recording strings.
 *
 * Two kinds of proof here, and the second is the one Room made impossible to state:
 *
 * - **Behaviour.** The fake applies the INSERT OR REPLACE, the WHERE and the ORDER BY, so what is asserted is
 *   what SQLite would return: an inactive account is not offered, a cooling one is skipped until its window
 *   passes, the order is priority then usage then age.
 * - **Read cost.** [FakeAccounts.statements] counts every statement the store runs. The request path's test
 *   asserts the count is one with fifty accounts configured, so a future edit that reads a row per account -
 *   correct, and slower with every account a person adds - fails here instead of on a phone.
 */
class ProviderAccountStoreTest {

    /** A table that applies what the SQL says. [statements] is the read-cost meter. */
    private class FakeAccounts : SqlExecutor {
        val table = LinkedHashMap<String, MutableList<Any?>>()
        var statements = 0

        private fun stored(value: Any?): Any? = when (value) {
            is Boolean -> if (value) 1L else 0L
            else -> value
        }

        override fun exec(sql: String, args: List<Any?>) {
            statements++
            if (sql.contains("INSERT OR REPLACE INTO provider_accounts")) {
                table[args[0] as String] = args.map(::stored).toMutableList()
            }
        }

        override fun update(sql: String, args: List<Any?>): Int {
            statements++
            val byId = (args.lastOrNull() as? String)?.let { table[it] }
            return when {
                sql.contains("totalFailures = totalFailures + 1") -> {
                    if (byId == null) return 0
                    byId[Col.totalRequests] = (byId[Col.totalRequests] as Long) + 1
                    byId[Col.totalFailures] = (byId[Col.totalFailures] as Long) + 1
                    byId[Col.consecutiveFailures] = (byId[Col.consecutiveFailures] as Int) + 1
                    byId[Col.backoffLevel] = args[0]
                    byId[Col.rateLimitedUntil] = args[1]
                    byId[Col.lastErrorCode] = args[2]
                    byId[Col.lastErrorMessage] = args[3]
                    byId[Col.lastErrorAt] = args[4]
                    byId[Col.lastErrorType] = args[5]
                    byId[Col.lastErrorSource] = args[6]
                    byId[Col.updatedAt] = args[7]
                    1
                }
                sql.contains("totalRequests = totalRequests + 1") -> {
                    if (byId == null) return 0
                    val reading = args[0] as Long
                    val previous = byId[Col.avgLatency] as Long
                    byId[Col.totalRequests] = (byId[Col.totalRequests] as Long) + 1
                    byId[Col.consecutiveUse] = (byId[Col.consecutiveUse] as Int) + 1
                    byId[Col.consecutiveFailures] = 0
                    byId[Col.backoffLevel] = 0
                    byId[Col.rateLimitedUntil] = null
                    byId[Col.lastErrorCode] = null
                    byId[Col.lastErrorMessage] = null
                    byId[Col.lastErrorType] = null
                    byId[Col.lastErrorSource] = null
                    byId[Col.avgLatency] = when {
                        reading <= 0L -> previous
                        previous <= 0L -> reading
                        else -> ((previous * 3) + reading) / 4
                    }
                    byId[Col.lastUsedAt] = args[3]
                    byId[Col.updatedAt] = args[4]
                    1
                }
                sql.contains("SET testStatus = ?") -> {
                    if (byId == null) return 0
                    val type = args[2]
                    byId[Col.testStatus] = args[0]
                    byId[Col.lastTestedAt] = args[1]
                    byId[Col.lastErrorType] = type
                    byId[Col.lastErrorSource] = args[3]
                    byId[Col.lastErrorCode] = args[4]
                    byId[Col.lastErrorMessage] = args[5]
                    if (type != null) byId[Col.lastErrorAt] = args[7]
                    byId[Col.updatedAt] = args[8]
                    1
                }
                sql.contains("SET isActive = ?") -> {
                    if (byId == null) return 0
                    byId[Col.isActive] = stored(args[0])
                    byId[Col.updatedAt] = args[1]
                    1
                }
                sql.contains("SET priority = ?") -> {
                    if (byId == null) return 0
                    byId[Col.priority] = args[0]
                    byId[Col.updatedAt] = args[1]
                    1
                }
                sql.contains("SET backoffLevel = 0") -> {
                    if (byId == null) return 0
                    byId[Col.backoffLevel] = 0
                    byId[Col.consecutiveFailures] = 0
                    byId[Col.rateLimitedUntil] = null
                    byId[Col.lastErrorCode] = null
                    byId[Col.lastErrorMessage] = null
                    byId[Col.lastErrorType] = null
                    byId[Col.lastErrorSource] = null
                    byId[Col.updatedAt] = args[0]
                    1
                }
                sql.contains("SET quotaVisible = ?") -> {
                    if (byId == null) return 0
                    byId[ProviderAccountStore.COLUMNS.indexOf("quotaVisible")] = stored(args[0])
                    1
                }
                sql.contains("SET quotaWindowThresholdsJson = ?") -> {
                    if (byId == null) return 0
                    byId[ProviderAccountStore.COLUMNS.indexOf("quotaWindowThresholdsJson")] = args[0]
                    1
                }
                sql.contains("DELETE FROM provider_accounts WHERE id = ?") -> {
                    if (byId == null) 0 else { table.remove(args.last() as String); 1 }
                }
                sql.contains("DELETE FROM provider_accounts") -> {
                    val count = table.size
                    table.clear()
                    count
                }
                else -> 0
            }
        }

        override fun row(sql: String, args: List<Any?>): List<Any?>? =
            rows(sql, args).firstOrNull()

        override fun rows(sql: String, args: List<Any?>): List<List<Any?>> {
            statements++
            if (sql.contains("COUNT(*)")) {
                return listOf(listOf(table.values.count { (it[Col.isActive] as Long) == 1L }.toLong()))
            }
            val candidates = when {
                sql.contains("rateLimitedUntilEpochMs <= ?") -> {
                    val now = args.last() as Long
                    val fromProvider = sql.contains("providerId = ?")
                    table.values.filter { row ->
                        (row[Col.isActive] as Long) == 1L &&
                            ((row[Col.rateLimitedUntil] as Long?) == null || (row[Col.rateLimitedUntil] as Long) <= now) &&
                            (!fromProvider || row[Col.providerId] == args[0])
                    }
                }
                sql.contains("WHERE id = ?") -> listOfNotNull(table[args[0] as String])
                sql.contains("WHERE providerId = ?") -> table.values.filter { it[Col.providerId] == args[0] }
                else -> table.values.toList()
            }
            val ordered = when {
                sql.contains("consecutiveUseCount ASC") -> candidates.sortedWith(
                    compareBy({ it[Col.priority] as Int }, { it[Col.consecutiveUse] as Int }, { it[Col.createdAt] as Long })
                )
                else -> candidates.sortedWith(
                    compareBy({ it[Col.priority] as Int }, { it[Col.createdAt] as Long })
                )
            }
            return ordered.map { it.toList() }
        }

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    private fun account(
        id: String = "acc-1",
        provider: String = "openai",
        priority: Int = 0,
        active: Boolean = true,
        coolingUntil: Long? = null,
        used: Int = 0,
        created: Long = 1_000L
    ) = ProviderAccountRow(
        id = id,
        providerId = provider,
        authType = "apikey",
        displayName = id,
        priority = priority,
        isActive = active,
        rateLimitedUntilEpochMs = coolingUntil,
        consecutiveUseCount = used,
        createdAtEpochMs = created,
        updatedAtEpochMs = created
    )

    @Test
    fun everyColumnSurvivesARoundTrip() {
        val store = ProviderAccountStore(FakeAccounts())
        val full = ProviderAccountRow(
            id = "acc-1",
            providerId = "openai",
            authType = "oauth",
            displayName = "Work",
            email = "me@example.com",
            priority = 3,
            isActive = false,
            defaultModel = "gpt-4o",
            projectId = "proj_1",
            tokenExpiresAtEpochMs = 111L,
            scope = "openid profile",
            oauthClientBinding = "client_1",
            chatgptAccountId = "chatgpt_1",
            maskedCredential = "sk-...4f2a",
            backoffLevel = 2,
            rateLimitedUntilEpochMs = 222L,
            lastErrorCode = 429,
            lastErrorMessage = "too many requests",
            lastErrorAtEpochMs = 333L,
            consecutiveUseCount = 4,
            totalRequests = 90L,
            totalFailures = 7L,
            avgLatencyMs = 640L,
            consecutiveFailures = 1,
            lastUsedAtEpochMs = 444L,
            providerSpecificDataJson = "{\"tier\":\"pro\"}",
            createdAtEpochMs = 555L,
            updatedAtEpochMs = 666L,
            testStatus = "expired",
            lastErrorType = "quota_exhausted",
            lastErrorSource = "request",
            lastTestedAtEpochMs = 777L,
            quotaVisible = true,
            quotaWindowThresholdsJson = "{\"session\":10}"
        )
        store.upsert(full)

        assertEquals(full, store.byId("acc-1"))
    }

    @Test
    fun aSecondWriteWithTheSameIdReplacesInsteadOfDuplicating() {
        val fake = FakeAccounts()
        val store = ProviderAccountStore(fake)
        store.upsert(account(id = "acc-1", priority = 0))
        store.upsert(account(id = "acc-1", priority = 9))

        assertEquals(1, store.all().size)
        assertEquals(9, store.byId("acc-1")!!.priority)
    }

    @Test
    fun choosingAccountsForARequestIsOneStatementWhateverTheCount() {
        val fake = FakeAccounts()
        val store = ProviderAccountStore(fake)
        (1..50).forEach { store.upsert(account(id = "acc-$it", priority = it % 5)) }

        fake.statements = 0
        val eligible = store.eligibleFor("openai", nowEpochMs = 10_000L)

        assertEquals(50, eligible.size)
        assertEquals("a request reads the accounts in one statement, not one per account", 1, fake.statements)
    }

    @Test
    fun theListScreenReadsEveryAccountInOneQuery() {
        val fake = FakeAccounts()
        val store = ProviderAccountStore(fake)
        (1..50).forEach { store.upsert(account(id = "acc-$it")) }

        fake.statements = 0
        assertEquals(50, store.all().size)
        assertEquals(1, fake.statements)
    }

    @Test
    fun inactiveAndCoolingAccountsAreNotOffered() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "active"))
        store.upsert(account(id = "switched-off", active = false))
        store.upsert(account(id = "cooling", coolingUntil = 20_000L))
        store.upsert(account(id = "cooled", coolingUntil = 5_000L))

        val eligible = store.eligibleFor("openai", nowEpochMs = 10_000L).map { it.id }

        assertEquals(listOf("active", "cooled"), eligible)
    }

    @Test
    fun theOrderIsPriorityThenUsageThenAge() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "second-priority", priority = 1, created = 1L))
        store.upsert(account(id = "used-more", priority = 0, used = 5, created = 2L))
        store.upsert(account(id = "used-less", priority = 0, used = 1, created = 9L))
        store.upsert(account(id = "tie-older", priority = 0, used = 1, created = 3L))

        val order = store.eligibleFor("openai", nowEpochMs = 10_000L).map { it.id }

        // Priority first, then whoever has been used least in a row, then the oldest of those: this is what
        // spreads load instead of letting the first account take every request.
        assertEquals(listOf("tie-older", "used-less", "used-more", "second-priority"), order)
    }

    @Test
    fun aSuccessEndsTheCooldownAndMovesTheAverageOneQuarter() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(
            account(id = "acc-1", coolingUntil = 5_000L).copy(
                backoffLevel = 3,
                consecutiveFailures = 2,
                lastErrorType = "quota_exhausted",
                lastErrorMessage = "slow down",
                lastErrorCode = 429
            )
        )

        store.recordSuccess("acc-1", latencyMs = 200L, nowEpochMs = 10_000L)
        var row = store.byId("acc-1")!!
        assertEquals(200L, row.avgLatencyMs)
        assertEquals(0, row.backoffLevel)
        assertEquals(0, row.consecutiveFailures)
        assertNull(row.rateLimitedUntilEpochMs)
        assertNull(row.lastErrorType)
        assertNull(row.lastErrorMessage)
        assertNull(row.lastErrorCode)
        assertEquals(1, row.consecutiveUseCount)
        assertEquals(1L, row.totalRequests)
        assertEquals(10_000L, row.lastUsedAtEpochMs)

        store.recordSuccess("acc-1", latencyMs = 400L, nowEpochMs = 11_000L)
        row = store.byId("acc-1")!!
        assertEquals(((200L * 3) + 400L) / 4, row.avgLatencyMs)
        assertEquals(2L, row.totalRequests)
    }

    @Test
    fun aZeroReadingDoesNotDragTheAverageDown() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "acc-1").copy(avgLatencyMs = 800L))

        store.recordSuccess("acc-1", latencyMs = 0L, nowEpochMs = 10_000L)

        assertEquals(800L, store.byId("acc-1")!!.avgLatencyMs)
    }

    @Test
    fun aFailureCountsOnceAndRecordsWhereItCameFrom() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "acc-1"))

        store.recordCooldownFailure(
            id = "acc-1",
            backoffLevel = 2,
            rateLimitedUntilEpochMs = 30_000L,
            errorCode = 429,
            errorMessage = "rate limited",
            errorType = "quota_exhausted",
            errorSource = "request",
            nowEpochMs = 10_000L
        )

        val row = store.byId("acc-1")!!
        assertEquals(1L, row.totalRequests)
        assertEquals(1L, row.totalFailures)
        assertEquals(1, row.consecutiveFailures)
        assertEquals(2, row.backoffLevel)
        assertEquals(30_000L, row.rateLimitedUntilEpochMs)
        assertEquals("quota_exhausted", row.lastErrorType)
        assertEquals("request", row.lastErrorSource)
        assertEquals(429, row.lastErrorCode)
        assertEquals(10_000L, row.lastErrorAtEpochMs)
        assertTrue(store.eligibleFor("openai", nowEpochMs = 10_000L).isEmpty())
    }

    @Test
    fun aTerminalVerdictSurvivesALaterSuccess() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "acc-1"))

        store.recordTest(
            id = "acc-1",
            testStatus = "banned",
            errorType = "forbidden",
            errorSource = "request",
            errorCode = 403,
            errorMessage = "account banned",
            nowEpochMs = 10_000L
        )
        store.recordSuccess("acc-1", latencyMs = 120L, nowEpochMs = 11_000L)

        val row = store.byId("acc-1")!!
        assertEquals("banned", row.testStatus)
        assertEquals(10_000L, row.lastTestedAtEpochMs)
        assertNull(row.lastErrorType)
    }

    @Test
    fun aTestWithoutAnErrorKeepsTheLastErrorTime() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "acc-1").copy(lastErrorAtEpochMs = 5_000L, lastErrorType = "server_error"))

        store.recordTest(
            id = "acc-1",
            testStatus = "active",
            errorType = null,
            errorSource = null,
            errorCode = null,
            errorMessage = null,
            nowEpochMs = 10_000L
        )

        val row = store.byId("acc-1")!!
        assertEquals("active", row.testStatus)
        assertEquals(10_000L, row.lastTestedAtEpochMs)
        assertEquals(5_000L, row.lastErrorAtEpochMs)
        assertNull(row.lastErrorType)
    }

    @Test
    fun switchingAnAccountOffTakesItOutOfTheRotationWithoutDeletingIt() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "acc-1"))

        store.setActive("acc-1", false, nowEpochMs = 10_000L)

        assertFalse(store.byId("acc-1")!!.isActive)
        assertEquals(1, store.all().size)
        assertTrue(store.eligibleFor("openai", nowEpochMs = 10_000L).isEmpty())
        assertEquals(0L, store.countActive())
    }

    @Test
    fun quotaVisibilityStaysUnsetWhenNobodyAsked() {
        val store = ProviderAccountStore(FakeAccounts())
        store.upsert(account(id = "never-asked"))
        store.upsert(account(id = "shown").copy(quotaVisible = true))
        store.upsert(account(id = "hidden").copy(quotaVisible = false))

        assertNull(store.byId("never-asked")!!.quotaVisible)
        assertEquals(true, store.byId("shown")!!.quotaVisible)
        assertEquals(false, store.byId("hidden")!!.quotaVisible)

        store.setQuotaVisible("never-asked", null, nowEpochMs = 10_000L)
        assertNull(store.byId("never-asked")!!.quotaVisible)
    }
}
