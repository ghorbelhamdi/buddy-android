package com.omniroute.android.usage.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The ledger's write path on a fake database.
 *
 * This is the first thing tested in the storage rewrite because it is the only part of it whose failure is
 * silent: a lost bump is a budget that under-counts, and an under-counted budget is money the app says the
 * person has not spent. Everything here runs on the JVM - no phone, no SQLite, no Room.
 */
class LedgerStoreTest {

    /** Records what ran, in order, and can fail on demand. */
    private class FakeDb(
        private val bumpReturns: Int = 0,
        private val failOnInsert: Boolean = false
    ) : SqlExecutor {
        val log = mutableListOf<String>()
        var transactions = 0
        var committed = 0
        var rolledBack = 0

        override fun exec(sql: String, args: List<Any?>) {
            if (failOnInsert && sql.contains("INSERT")) error("disk full")
            log.add("exec")
        }

        override fun update(sql: String, args: List<Any?>): Int {
            log.add(if (sql.contains("UPDATE budget_ledger")) "bump" else "prune")
            return if (sql.contains("UPDATE budget_ledger")) bumpReturns else 1
        }

        override fun row(sql: String, args: List<Any?>): List<Any?>? = listOf(7L)

        override fun rows(sql: String, args: List<Any?>): List<List<Any?>> = listOf(
            listOf("id-1", "2026-12-30", "openai", null, "gpt-4o", 3L, 100L, 50L, 0L, 0L, 1000L, 2000L)
        )

        override fun <T> inTransaction(block: () -> T): T {
            transactions++
            return try {
                val result = block()
                committed++
                result
            } catch (t: Throwable) {
                rolledBack++
                throw t
            }
        }
    }

    private fun write(id: String = "openai:2026-12-30:gpt-4o") = LedgerWrite(
        id = id,
        dayKey = "2026-12-30",
        providerId = "openai",
        accountId = null,
        modelId = "gpt-4o",
        promptTokens = 100,
        completionTokens = 50,
        atEpochMs = 2000
    )

    @Test
    fun aFirstRequestInsertsAndSaysItWasTheFirst() {
        val db = FakeDb(bumpReturns = 0)
        val inserted = LedgerStore(db).record(write())
        assertTrue("the day's first request must report an insert", inserted)
        assertEquals(listOf("bump", "exec"), db.log)
        assertEquals(1, db.committed)
    }

    @Test
    fun aSecondRequestBumpsAndDoesNotInsert() {
        val db = FakeDb(bumpReturns = 1)
        val inserted = LedgerStore(db).record(write())
        assertFalse("an existing row must not be re-inserted", inserted)
        assertEquals(listOf("bump"), db.log)
    }

    @Test
    fun theBumpAndTheInsertAreOneTransaction() {
        val db = FakeDb(bumpReturns = 0)
        LedgerStore(db).record(write())
        assertEquals("the write path must open exactly one transaction", 1, db.transactions)
        assertEquals(1, db.committed)
        assertEquals(0, db.rolledBack)
    }

    @Test
    fun aFailureInsideTheTransactionRollsItBackRatherThanHalfWriting() {
        val db = FakeDb(bumpReturns = 0, failOnInsert = true)
        try {
            LedgerStore(db).record(write())
            fail("the insert was meant to fail")
        } catch (expected: IllegalStateException) {
            // the fake's own failure, propagated: that is the point
        }
        assertEquals(1, db.transactions)
        assertEquals(0, db.committed)
        assertEquals("a half-written ledger row must be rolled back", 1, db.rolledBack)
    }

    @Test
    fun aRowReadsBackWithItsNullAccountAndItsCounts() {
        val rows = LedgerStore(FakeDb()).since("2026-12-01")
        assertEquals(1, rows.size)
        val row = rows.first()
        assertEquals("openai", row.providerId)
        assertEquals(null, row.accountId)
        assertEquals(3L, row.requests)
        assertEquals(2000L, row.lastEpochMs)
    }

    @Test
    fun thePruneAndTheCountAreTheSameOperationsRoomHad() {
        val db = FakeDb()
        assertEquals(1, LedgerStore(db).pruneBefore("2026-11-01"))
        assertEquals(7, LedgerStore(db).count())
    }

    @Test
    fun theSchemaIsVersionOneWithTheSameColumnsAsTheEntity() {
        val ddl = LedgerStore.CREATE_TABLE
        listOf(
            "id", "dayKey", "providerId", "accountId", "modelId", "requests", "promptTokens",
            "completionTokens", "cacheReadTokens", "cacheWriteTokens", "firstEpochMs", "lastEpochMs"
        ).forEach { column ->
            assertTrue("the v1 table must carry $column, as the entity does", ddl.contains(column))
        }
        assertTrue("the primary key is what makes the insert safe to race", ddl.contains("PRIMARY KEY"))
        assertEquals(2, LedgerStore.CREATE_INDICES.size)
    }
}
