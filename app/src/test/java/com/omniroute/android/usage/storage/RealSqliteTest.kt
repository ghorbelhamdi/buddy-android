package com.omniroute.android.usage.storage

import com.omniroute.android.data.activitylog.ActivityLogRecord
import com.omniroute.android.data.activitylog.ActivityLogStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * The stores against a real SQLite engine, on the JVM.
 *
 * Every other store test runs on a fake that dispatches on SQL text. Those prove the stores' rules; they
 * cannot prove the SQL. Here the DDL and the statements the stores build are handed to SQLite itself, so a
 * misspelled column, a wrong placeholder count or a syntax error fails here rather than on a phone.
 *
 * `org.xerial:sqlite-jdbc` is testImplementation: none of this ships.
 */
class RealSqliteTest {

    private lateinit var conn: Connection
    private lateinit var db: SqlExecutor

    @Before
    fun open() {
        conn = DriverManager.getConnection("jdbc:sqlite::memory:")
        db = JdbcSqlExecutor(conn)
    }

    @After
    fun close() {
        conn.close()
    }

    /** Creates every table the merged storage has, using each store's own DDL and its own indices. */
    private fun createAll() {
        db.exec(LedgerStore.CREATE_TABLE)
        LedgerStore.CREATE_INDICES.forEach { db.exec(it) }
        db.exec(RequestLogStore.CREATE_TABLE)
        RequestLogStore.CREATE_INDICES.forEach { db.exec(it) }
        db.exec(ActivityLogStore.CREATE_TABLE)
        ActivityLogStore.CREATE_INDICES.forEach { db.exec(it) }
        db.exec(ProviderAccountStore.CREATE_TABLE)
        ProviderAccountStore.CREATE_INDICES.forEach { db.exec(it) }
        db.exec(ProviderNodeStore.CREATE_TABLE)
        ProviderNodeStore.CREATE_INDICES.forEach { db.exec(it) }
    }

    private fun tables(): List<String> =
        db.rows("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name")
            .map { it[0] as String }

    private fun indices(): List<String> =
        db.rows("SELECT name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%' ORDER BY name")
            .map { it[0] as String }

    @Test
    fun everyStoreDdlIsAcceptedByRealSqlite() {
        createAll()
        val created = tables()
        assertEquals(
            "every table the stores build must exist in a real database",
            listOf("activity_log", "budget_ledger", "custom_provider_nodes", "provider_accounts", "request_logs"),
            created
        )
        val expectedIndices = LedgerStore.CREATE_INDICES.size +
            RequestLogStore.CREATE_INDICES.size +
            ActivityLogStore.CREATE_INDICES.size +
            ProviderAccountStore.CREATE_INDICES.size +
            ProviderNodeStore.CREATE_INDICES.size
        assertEquals(
            "every index the stores build must exist too",
            expectedIndices,
            indices().size
        )
    }

    @Test
    fun theLedgerBumpAndItsInsertRunOnRealSqlite() {
        db.exec(LedgerStore.CREATE_TABLE)
        LedgerStore.CREATE_INDICES.forEach { db.exec(it) }
        val store = LedgerStore(db)
        val write = LedgerWrite(
            id = "openai:2026-12-30:gpt-4o",
            dayKey = "2026-12-30",
            providerId = "openai",
            accountId = null,
            modelId = "gpt-4o",
            promptTokens = 100,
            completionTokens = 50,
            atEpochMs = 1_000
        )

        assertTrue("the day's first request inserts", store.record(write))
        assertFalse("the second bumps the row it just made", store.record(write.copy(atEpochMs = 2_000)))

        val rows = store.since("2026-12-01")
        assertEquals("two requests must stay one row", 1, rows.size)
        val row = rows.single()
        assertEquals(2L, row.requests)
        assertEquals("the bump adds, it does not replace", 200L, row.promptTokens)
        assertEquals(100L, row.completionTokens)
        assertEquals("the first moment is kept", 1_000L, row.firstEpochMs)
        assertEquals("the row moves to the newest", 2_000L, row.lastEpochMs)
        assertEquals(null, row.accountId)
    }

    @Test
    fun aFailedTransactionLeavesNothingBehind() {
        db.exec(LedgerStore.CREATE_TABLE)
        val store = LedgerStore(db)
        val write = LedgerWrite(
            id = "openai:2026-12-30:gpt-4o",
            dayKey = "2026-12-30",
            providerId = "openai",
            accountId = null,
            modelId = "gpt-4o",
            atEpochMs = 1_000
        )

        try {
            db.inTransaction {
                store.record(write)          // nested: joins the outer transaction
                throw IllegalStateException("disk full")
            }
            fail("the transaction was meant to fail")
        } catch (expected: IllegalStateException) {
            // the point of the test
        }

        assertEquals("a rolled-back write must leave no row", 0, store.count())
    }

    @Test
    fun aCommittedTransactionKeepsItsWrite() {
        db.exec(LedgerStore.CREATE_TABLE)
        val store = LedgerStore(db)
        db.inTransaction {
            store.record(
                LedgerWrite(
                    id = "openai:2026-12-30:gpt-4o",
                    dayKey = "2026-12-30",
                    providerId = "openai",
                    accountId = null,
                    modelId = "gpt-4o",
                    atEpochMs = 1_000
                )
            )
        }
        assertEquals(1, store.count())
    }

    @Test
    fun theAccountColumnListIsTheRealTablesColumnOrder() {
        createAll()
        val actual = db.rows("PRAGMA table_info(provider_accounts)").map { it[1] as String }
        assertEquals(
            "ProviderAccountStore.COLUMNS must be the table's own column order, or a row mapper reads the wrong column",
            ProviderAccountStore.COLUMNS,
            actual
        )
        assertEquals(34, actual.size)
    }

    @Test
    fun theActivityLogFoldsOnTheRealEngine() {
        db.exec(ActivityLogStore.CREATE_TABLE)
        ActivityLogStore.CREATE_INDICES.forEach { db.exec(it) }
        val store = ActivityLogStore(db)
        fun event(at: Long) = ActivityLogRecord(
            id = "evt-1",
            atEpochMs = at,
            kind = "tool_call",
            severity = "info",
            summary = "ran a tool",
            correlationId = "turn-1"
        )

        assertTrue(store.record(event(1_000)))
        assertFalse(store.record(event(2_000)))
        assertFalse(store.record(event(3_000)))

        assertEquals("repeats must stay one row in a real database", 1, store.count())
        val row = store.recent().single()
        assertEquals(3L, row.repeatCount)
        assertEquals(3_000L, row.atEpochMs)
        assertEquals(1_000L, row.firstAtEpochMs)
    }
}
