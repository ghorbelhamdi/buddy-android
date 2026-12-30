package com.omniroute.android.usage.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request log's two rules, on a fake that behaves like the table rather than recording strings.
 *
 * The fake implements `INSERT OR REPLACE` by id, the group-by, and both prunes, so the assertions below are
 * about behaviour: a retry is not counted twice, a group sums what it should, and the hard cap keeps the
 * newest rows and their ties. That is the strongest thing that can be proved without a phone, and it is the
 * half of a budget that must not drift.
 */
class RequestLogStoreTest {

    private class FakeTable : SqlExecutor {
        val byId = LinkedHashMap<String, List<Any?>>()
        var lastPruneKeep: Int? = null

        override fun exec(sql: String, args: List<Any?>) {
            if (sql.contains("INSERT OR REPLACE INTO request_logs")) {
                byId[args[0] as String] = args
            }
        }

        override fun update(sql: String, args: List<Any?>): Int {
            return when {
                sql.contains("timestampEpochMs < ?") -> {
                    val cutoff = args[0] as Long
                    val doomed = byId.filterValues { (it[1] as Long) < cutoff }.keys.toList()
                    doomed.forEach { byId.remove(it) }
                    doomed.size
                }
                sql.contains("OFFSET MAX") -> {
                    val keep = (args[0] as Int)
                    lastPruneKeep = keep
                    val sorted = byId.values.sortedByDescending { it[1] as Long }
                    if (sorted.size <= keep) return 0
                    // ties at the cutoff timestamp are kept, as the SQL does
                    val cutoffTs = sorted[keep - 1][1] as Long
                    val doomed = byId.filterValues { (it[1] as Long) < cutoffTs }.keys.toList()
                    doomed.forEach { byId.remove(it) }
                    doomed.size
                }
                else -> 0
            }
        }

        override fun row(sql: String, args: List<Any?>): List<Any?>? =
            rows(sql, args).firstOrNull()

        override fun rows(sql: String, args: List<Any?>): List<List<Any?>> {
            if (!sql.contains("GROUP BY")) {
                val since = args[0] as Long
                return byId.values
                    .filter { (it[1] as Long) >= since }
                    .sortedByDescending { it[1] as Long }
                    .map { listOf(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it[8]) }
                    .take(1)
            }
            val since = args[0] as Long
            return byId.values
                .filter { (it[1] as Long) >= since }
                .groupBy { listOf(it[2], it[4] ?: it[3]) }
                .map { (key, rows) ->
                    listOf(
                        key[0],
                        key[1],
                        rows.size.toLong(),
                        rows.sumOf { (it[5] as Long) },
                        rows.sumOf { (it[6] as Long) },
                        rows.sumOf { ((it[7] as Long?) ?: 0L) },
                        rows.sumOf { ((it[8] as Long?) ?: 0L) },
                        rows.maxOf { it[1] as Long }
                    )
                }
        }

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    private fun entry(
        id: String = "req-1",
        at: Long = 1_000L,
        provider: String? = "openai",
        requested: String = "gpt-4o",
        resolved: String? = null,
        prompt: Long = 100,
        completion: Long = 50
    ) = RequestLogEntry(
        id = id,
        timestampEpochMs = at,
        providerId = provider,
        requestedModel = requested,
        resolvedModel = resolved,
        promptTokens = prompt,
        completionTokens = completion
    )

    @Test
    fun aRetryWithTheSameIdIsCountedOnce() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        store.record(entry(id = "req-1", prompt = 100))
        store.record(entry(id = "req-1", prompt = 100))

        assertEquals("one id is one row, however many times it is written", 1, table.byId.size)
        val groups = store.spendGroupsSince(0)
        assertEquals(1, groups.size)
        assertEquals("the cap must see one call, not two", 1L, groups.first().callCount)
        assertEquals(100L, groups.first().promptTokens)
    }

    @Test
    fun aRewrittenRowReplacesItsNumbersRatherThanAddingToThem() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        store.record(entry(id = "req-1", prompt = 100))
        // the same request, finished: the final numbers replace the partial ones
        store.record(entry(id = "req-1", prompt = 120, completion = 60))

        val group = store.spendGroupsSince(0).single()
        assertEquals(1L, group.callCount)
        assertEquals("a finished request must not be the sum of its own drafts", 120L, group.promptTokens)
    }

    @Test
    fun theSpendGroupsSumByProviderAndResolvedModel() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        store.record(entry(id = "a", provider = "openai", requested = "gpt-4o-mini", resolved = "gpt-4o", prompt = 10))
        store.record(entry(id = "b", provider = "openai", requested = "gpt-4o-mini", resolved = "gpt-4o", prompt = 20))
        store.record(entry(id = "c", provider = "anthropic", requested = "claude", prompt = 5))

        val groups = store.spendGroupsSince(0)
        assertEquals(2, groups.size)
        val openai = groups.single { it.providerId == "openai" }
        assertEquals("the resolved model is what was actually billed", "gpt-4o", openai.modelId)
        assertEquals(2L, openai.callCount)
        assertEquals(30L, openai.promptTokens)
        val anthropic = groups.single { it.providerId == "anthropic" }
        assertEquals("with no resolved model, the requested one stands in", "claude", anthropic.modelId)
    }

    @Test
    fun theWindowIsRespectedSoADayIsADay() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        store.record(entry(id = "old", at = 1_000))
        store.record(entry(id = "new", at = 5_000))
        val groups = store.spendGroupsSince(4_000)
        assertEquals(1, groups.size)
        assertEquals(1L, groups.single().callCount)
    }

    @Test
    fun theNewestRowIsTheOneTheForecastUses() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        store.record(entry(id = "a", at = 1_000))
        store.record(entry(id = "b", at = 9_000))
        assertEquals("b", store.newestSince(0)?.id)
        assertNull("nothing after the cutoff is null, not the last row ever", store.newestSince(10_000))
    }

    @Test
    fun theAgePruneRemovesOnlyWhatIsOlderThanTheCutoff() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        store.record(entry(id = "old", at = 1_000))
        store.record(entry(id = "new", at = 9_000))
        assertEquals(1, store.pruneExpired(5_000))
        assertEquals(setOf("new"), table.byId.keys)
    }

    @Test
    fun theHardCapKeepsTheNewestAndTheirTies() {
        val table = FakeTable()
        val store = RequestLogStore(table)
        (1..5).forEach { store.record(entry(id = "r$it", at = it * 1_000L)) }
        // a tie at the cutoff: r3 and r3b share 3000, so both survive a cap of 3
        store.record(entry(id = "r3b", at = 3_000L))

        store.pruneToHardCap(3)
        assertTrue("the newest rows must survive", table.byId.containsKey("r5"))
        assertTrue("a row sharing the cutoff timestamp is kept", table.byId.containsKey("r3"))
        assertTrue(table.byId.containsKey("r3b"))
        assertTrue("older rows go", !table.byId.containsKey("r1"))
    }

    @Test
    fun theSchemaCarriesEveryColumnTheQueriesName() {
        val ddl = RequestLogStore.CREATE_TABLE
        listOf(
            "id", "timestampEpochMs", "providerId", "requestedModel", "resolvedModel",
            "promptTokens", "completionTokens", "cacheReadTokens", "cacheWriteTokens"
        ).forEach { assertTrue("v1 must carry $it", ddl.contains(it)) }
        assertTrue(ddl.contains("PRIMARY KEY"))
        assertEquals(1, RequestLogStore.CREATE_INDICES.size)
    }
}
