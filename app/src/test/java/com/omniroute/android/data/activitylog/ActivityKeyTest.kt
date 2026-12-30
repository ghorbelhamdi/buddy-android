package com.omniroute.android.data.activitylog

import com.omniroute.android.usage.storage.SqlExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The writer's half of the fold: that the same event gets the same id, and different events do not.
 *
 * The store's own test proves the store folds by id. This one proves the ids a writer mints make that fold
 * fire, and - the case worth having - that two different failures do not collapse into one another. The last
 * test drives the real store with these ids, which is the end-to-end property: two occurrences, one row.
 */
class ActivityKeyTest {

    /** A table that applies the store's own bump, so the fold is exercised rather than described. */
    private class FakeActivityTable : SqlExecutor {
        val byId = LinkedHashMap<String, MutableList<Any?>>()

        override fun exec(sql: String, args: List<Any?>) {
            if (!sql.contains("INSERT OR IGNORE INTO activity_log")) return
            val id = args[0] as String
            if (!byId.containsKey(id)) byId[id] = args.toMutableList()
        }

        override fun update(sql: String, args: List<Any?>): Int {
            if (!sql.contains("repeatCount = repeatCount + 1")) return 0
            val at = args[0] as Long
            val payload = args[1] as String?
            val row = byId[args[2] as String] ?: return 0
            row[7] = (row[7] as Long) + 1
            row[1] = at
            if (payload != null) row[5] = payload
            return 1
        }

        override fun row(sql: String, args: List<Any?>): List<Any?>? = when {
            sql.contains("COUNT(*)") -> listOf(byId.size.toLong())
            sql.contains("MIN(atEpochMs)") -> byId.values.minOfOrNull { it[1] as Long }?.let { listOf(it) }
            else -> rows(sql, args).firstOrNull()
        }

        override fun rows(sql: String, args: List<Any?>): List<List<Any?>> =
            byId.values.sortedByDescending { it[1] as Long }.map { it.toList() }

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    @Test
    fun theSameEventAtTwoDifferentMomentsHasOneId() {
        val first = ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d")
        val second = ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d")

        assertEquals(first, second)
    }

    @Test
    fun twoRunsDoNotShareAnId() {
        // The store's bump keeps the row's original correlation id, so an id that ignored the run would hide the
        // later turn's event under the earlier turn's id - and the later turn's filter would show nothing.
        assertNotEquals(
            ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d"),
            ActivityKey.of("request.failed", "openai", "http_429", "turn-9f8e7d6c")
        )
    }

    @Test
    fun aDifferentCodeIsADifferentEvent() {
        val tooMany = ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d")
        val forbidden = ActivityKey.of("request.failed", "openai", "http_401", "turn-1a2b3c4d")

        assertNotEquals(tooMany, forbidden)
    }

    @Test
    fun aDifferentSubjectIsADifferentEvent() {
        assertNotEquals(
            ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d"),
            ActivityKey.of("request.failed", "anthropic", "http_429", "turn-1a2b3c4d")
        )
    }

    @Test
    fun aDifferentKindIsADifferentEvent() {
        assertNotEquals(
            ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d"),
            ActivityKey.of("request.retried", "openai", "http_429", "turn-1a2b3c4d")
        )
    }

    @Test
    fun thePartsAreTakenExactlyAsGiven() {
        // A code is a literal, not a formatted string: "429" and "429 " are two events. Trimming here would
        // quietly merge them, and the fix belongs at the caller that built the string, not in the key.
        assertNotEquals(
            ActivityKey.of("request.failed", "openai", "429", "turn-1a2b3c4d"),
            ActivityKey.of("request.failed", "openai", "429 ", "turn-1a2b3c4d")
        )
        assertNotEquals(
            ActivityKey.of("request.failed", "openai", "429", "turn-1a2b3c4d"),
            ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d")
        )
    }

    @Test
    fun anEventWithoutASubjectOrCodeStillHasAnId() {
        assertTrue(ActivityKey.of("app.started").isNotEmpty())
        assertNotEquals(ActivityKey.of("app.started"), ActivityKey.of("app.stopped"))
    }

    @Test
    fun theDerivationIsStableAcrossVersions() {
        // A literal: ids already written to a database must still fold after an update, so a change to the
        // derivation has to be a deliberate change with this test edited, not an accident.
        assertEquals(
            "825763ac8f329b2d9848bc32406e87a955dfa97cc11691138a705ba1781f2fe9",
            ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun anEventWithoutAKindIsRefused() {
        ActivityKey.of("   ", "openai", "http_429", "turn-1a2b3c4d")
    }

    @Test
    fun twoOccurrencesOfOneEventAreOneRowWithACount() {
        val table = FakeActivityTable()
        val store = ActivityLogStore(table)
        val key = ActivityKey.of("request.failed", "openai", "http_429", "turn-1a2b3c4d")

        val firstWasNew = store.record(
            ActivityLogRecord(
                id = key,
                atEpochMs = 1_000L,
                kind = "request.failed",
                severity = "warning",
                summary = "openai: 429 too many requests",
                payload = "attempt 1"
            )
        )
        val secondWasNew = store.record(
            ActivityLogRecord(
                id = key,
                atEpochMs = 9_000L,
                kind = "request.failed",
                summary = "openai: 429 too many requests",
                severity = "error",
                correlationId = "req-2",
                payload = "attempt 2"
            )
        )

        assertEquals(1, store.count())
        val row = store.recent().single()
        assertEquals(2L, row.repeatCount)
        assertEquals(1_000L, row.firstAtEpochMs)
        assertEquals(9_000L, row.atEpochMs)
        assertEquals("attempt 2", row.payload)
        // Severity and correlation id are not identity: the first severity and summary survive the fold.
        assertEquals("warning", row.severity)
        assertEquals("openai: 429 too many requests", row.summary)
        assertTrue(firstWasNew)
        assertEquals(false, secondWasNew)

        // The same event in another run is another row: two turns are two places.
        store.record(
            ActivityLogRecord(
                id = ActivityKey.of("request.failed", "openai", "http_429", "turn-9f8e7d6c"),
                atEpochMs = 10_000L,
                kind = "request.failed",
                severity = "warning",
                summary = "openai: 429 too many requests",
                correlationId = "turn-9f8e7d6c"
            )
        )
        assertEquals(2, store.count())
    }
}
