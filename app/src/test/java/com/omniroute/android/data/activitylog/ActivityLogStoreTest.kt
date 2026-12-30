package com.omniroute.android.data.activitylog

import com.omniroute.android.usage.storage.SqlExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The activity log's coalescing rule, on a fake that behaves like the table.
 *
 * The rule is the whole reason this store exists rather than a list: an event that repeats must stay one row
 * with a count, or a loop that fires the same warning fills the disk and the screen. Everything below is
 * behavioural - the fake applies the bump, the insert, the filter and the ordering.
 */
class ActivityLogStoreTest {

    private class FakeTable : SqlExecutor {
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
            val id = args[2] as String
            val row = byId[id] ?: return 0
            row[7] = (row[7] as Long) + 1            // repeatCount
            row[1] = at                              // atEpochMs moves
            if (payload != null) row[5] = payload    // COALESCE: the newest payload wins, null keeps the old
            return 1
        }

        override fun row(sql: String, args: List<Any?>): List<Any?>? {
            if (sql.contains("COUNT(*)")) return listOf(byId.size.toLong())
            if (sql.contains("MIN(atEpochMs)")) return byId.values.minOfOrNull { it[1] as Long }?.let { listOf(it) }
            return rows(sql, args).firstOrNull()
        }

        override fun rows(sql: String, args: List<Any?>): List<List<Any?>> {
            if (!sql.contains("FROM activity_log")) return emptyList()
            var index = 0
            var predicate: (MutableList<Any?>) -> Boolean = { true }
            var p: (MutableList<Any?>) -> Boolean = { true }
            if (sql.contains("kind = ?")) {
                val kind = args[index++] as String
                val prior = p
                p = { row -> prior(row) && row[2] == kind }
            }
            if (sql.contains("severity = ?")) {
                val severity = args[index++] as String
                val prior = p
                p = { row -> prior(row) && row[3] == severity }
            }
            if (sql.contains("correlationId LIKE ?")) {
                val like = (args[index++] as String).removeSuffix("%").removePrefix("%")
                val prior = p
                p = { row -> prior(row) && (row[6] as String?)?.contains(like) == true }
            }
            val from = args[index++] as Long
            val to = args[index++] as Long
            val priorWindow = p
            p = { row -> priorWindow(row) && (row[1] as Long) in from..to }
            if (sql.contains("summary LIKE ?")) {
                val needle = (args[index++] as String).removeSuffix("%").removePrefix("%")
                index++ // the same needle again for payload
                val prior = p
                p = { row ->
                    prior(row) && ((row[4] as String).contains(needle) || (row[5] as String?)?.contains(needle) == true)
                }
            }
            val limit = (args[index] as Number).toInt()
            predicate = p
            val ordered = byId.values.filter(predicate).sortedWith { a, b ->
                val cmp = (a[1] as Long).compareTo(b[1] as Long)
                if (sql.contains("DESC")) -cmp else cmp
            }
            return ordered.take(limit).map { it.toList() }
        }

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    private fun record(
        id: String = "evt-1",
        at: Long = 1_000,
        kind: String = "tool_call",
        severity: String = "info",
        summary: String = "ran a tool",
        payload: String? = null,
        correlation: String? = "turn-1"
    ) = ActivityLogRecord(
        id = id,
        atEpochMs = at,
        kind = kind,
        severity = severity,
        summary = summary,
        payload = payload,
        correlationId = correlation
    )

    @Test
    fun theFirstOccurrenceIsANewRow() {
        val table = FakeTable()
        assertTrue("the first occurrence is an insert", ActivityLogStore(table).record(record()))
        assertEquals(1, table.byId.size)
        assertEquals(1L, table.byId["evt-1"]!![7])
    }

    @Test
    fun aRepeatFoldsIntoTheSameRowInsteadOfFillingTheLog() {
        val table = FakeTable()
        val store = ActivityLogStore(table)
        store.record(record(at = 1_000))
        assertFalse("the second occurrence is a bump, not a row", store.record(record(at = 2_000)))
        assertFalse(store.record(record(at = 3_000)))

        assertEquals("two hundred repeats must stay one row", 1, table.byId.size)
        val row = table.byId["evt-1"]!!
        assertEquals(3L, row[7])
        assertEquals("the row moves to the newest occurrence", 3_000L, row[1])
        assertEquals("but the first moment is kept, so 'since when' still answers", 1_000L, row[8])
    }

    @Test
    fun aNewPayloadReplacesTheOldOneAndAnAbsentOneKeepsIt() {
        val table = FakeTable()
        val store = ActivityLogStore(table)
        store.record(record(payload = "{\"step\":1}"))
        store.record(record(at = 2_000, payload = "{\"step\":2}"))
        assertEquals("the newest payload is the one that says how it ended", "{\"step\":2}", table.byId["evt-1"]!![5])

        store.record(record(at = 3_000, payload = null))
        assertEquals("a bump with no payload keeps what was there", "{\"step\":2}", table.byId["evt-1"]!![5])
    }

    @Test
    fun theFilterSelectsByKindAndBySearch() {
        val table = FakeTable()
        val store = ActivityLogStore(table)
        store.record(record(id = "a", kind = "tool_call", summary = "ran a tool"))
        store.record(record(id = "b", kind = "approval", summary = "asked the user"))
        store.record(record(id = "c", kind = "tool_call", summary = "ran a tool", payload = "{\"name\":\"screen_tap\"}"))

        assertEquals(2, store.recent(ActivityLogFilter(kind = "tool_call")).size)
        assertEquals(1, store.recent(ActivityLogFilter(searchLike = "%screen_tap%")).size)
        assertEquals(3, store.recent(ActivityLogFilter()).size)
    }

    @Test
    fun theWindowAndTheOrderAreTheCallersChoice() {
        val table = FakeTable()
        val store = ActivityLogStore(table)
        store.record(record(id = "old", at = 1_000))
        store.record(record(id = "mid", at = 5_000))
        store.record(record(id = "new", at = 9_000))

        val window = ActivityLogFilter(fromEpochMs = 4_000, toEpochMs = 10_000)
        assertEquals(listOf("new", "mid"), store.recent(window).map { it.id })
        assertEquals("the export reads the same window the other way round", listOf("mid", "new"), store.oldestFirst(window).map { it.id })
    }

    @Test
    fun theCountAndTheOldestRowAnswerTheScreensQuestions() {
        val table = FakeTable()
        val store = ActivityLogStore(table)
        store.record(record(id = "a", at = 2_000))
        store.record(record(id = "b", at = 7_000))
        assertEquals(2, store.count())
        assertEquals(2_000L, store.oldestAtEpochMs())
    }

    @Test
    fun theSchemaCarriesEveryColumnAndEveryIndexTheQueriesUse() {
        val ddl = ActivityLogStore.CREATE_TABLE
        listOf(
            "id", "atEpochMs", "kind", "severity", "summary", "payload", "correlationId",
            "repeatCount", "firstAtEpochMs", "payloadTruncated"
        ).forEach { assertTrue("v1 must carry $it", ddl.contains(it)) }
        assertTrue(ddl.contains("PRIMARY KEY"))
        assertEquals("the DAO had four indices; the table keeps them", 4, ActivityLogStore.CREATE_INDICES.size)
    }
}
