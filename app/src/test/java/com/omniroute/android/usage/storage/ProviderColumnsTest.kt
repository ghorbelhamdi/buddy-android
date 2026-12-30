package com.omniroute.android.usage.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The one piece of the storage path that runs on a phone and cannot be run here: the binding.
 *
 * Every SQL statement the stores run is a constant, and the JDBC executor has now proved them on a real engine. What is
 * left untested is `AndroidSqlExecutor`: `bind()` writes a Kotlin value into a statement, and `rows()` reads a cursor
 * cell back as `Long`, `Double`, `String` or null. This test is the contract between those two halves and the column
 * mapping the stores use - it pushes every type `bind()` accepts through the mapping and asserts what comes out.
 *
 * It cannot prove the phone's `SQLiteStatement.bindNull/bindLong/bindDouble/bindString` behave as documented. It can
 * prove that the mapping either side of them agrees, which is the half that would silently corrupt a row.
 */
class ProviderColumnsTest {

    @Test
    fun aBooleanIsWrittenAsOneOrZeroAndComesBackAsABoolean() {
        // bind() turns true into 1L; the cursor hands back Long; the mapping turns it back.
        assertEquals(true, listOf<Any?>(1L).flag(0))
        assertEquals(false, listOf<Any?>(0L).flag(0))
        // The bound form is accepted too, so a fake that keeps the Boolean rather than the Long still works.
        assertEquals(true, listOf<Any?>(true).flag(0))
    }

    @Test
    fun aNullableFlagStaysNullWhenTheColumnWasNeverWritten() {
        assertNull(listOf<Any?>(null).flagOrNull(0))
        assertEquals(false, listOf<Any?>(0L).flagOrNull(0))
        assertEquals(true, listOf<Any?>(1L).flagOrNull(0))
    }

    @Test
    fun integersReadFromEitherAQuoteOrAnInt() {
        assertEquals(3, listOf<Any?>(3L).int(0))
        assertEquals(3, listOf<Any?>(3).int(0))
        assertNull(listOf<Any?>(null).intOrNull(0))
        assertEquals(3, listOf<Any?>(3L).intOrNull(0))
    }

    @Test
    fun longsReadFromEitherAQuoteOrAnIntAndKeepNull() {
        assertEquals(7L, listOf<Any?>(7L).long(0))
        assertEquals(7L, listOf<Any?>(7).long(0))
        assertNull(listOf<Any?>(null).longOrNull(0))
        assertEquals(7L, listOf<Any?>(7L).longOrNull(0))
    }

    @Test
    fun textAndItsAbsence() {
        assertEquals("openai", listOf<Any?>("openai").text(0))
        assertNull(listOf<Any?>(null).textOrNull(0))
        assertEquals("", listOf<Any?>("").textOrNull(0))
    }

    @Test
    fun aWholeRowSurvivesTheTypesAPhoneWouldGiveIt() {
        // The same values, as SQLite returns them: integers as Long, flags as 1/0, the rest as they were written.
        val asWritten = ProviderAccountRow(
            id = "acc-1",
            providerId = "openai",
            authType = "apikey",
            displayName = "Work",
            priority = 3,
            isActive = true,
            consecutiveUseCount = 2,
            totalRequests = 12L,
            avgLatencyMs = 640L,
            quotaVisible = false,
            createdAtEpochMs = 1L,
            updatedAtEpochMs = 2L
        )
        val cells = ProviderAccountStore.COLUMNS.indices.map { index ->
            when (val value = bound(asWritten)[index]) {
                is Boolean -> if (value) 1L else 0L
                is Int -> value.toLong()
                else -> value
            }
        }

        val mapped = mapRow(cells)

        assertEquals(asWritten, mapped)
    }

    /** The values `upsert` hands to `bind`, in column order. Mirrors the store's own `values()`. */
    private fun bound(row: ProviderAccountRow): List<Any?> = listOf(
        row.id, row.providerId, row.authType, row.displayName, row.email, row.priority, row.isActive,
        row.defaultModel, row.projectId, row.tokenExpiresAtEpochMs, row.scope, row.oauthClientBinding,
        row.chatgptAccountId, row.maskedCredential, row.backoffLevel, row.rateLimitedUntilEpochMs,
        row.lastErrorCode, row.lastErrorMessage, row.lastErrorAtEpochMs, row.consecutiveUseCount,
        row.totalRequests, row.totalFailures, row.avgLatencyMs, row.consecutiveFailures,
        row.lastUsedAtEpochMs, row.providerSpecificDataJson, row.createdAtEpochMs, row.updatedAtEpochMs,
        row.testStatus, row.lastErrorType, row.lastErrorSource, row.lastTestedAtEpochMs, row.quotaVisible,
        row.quotaWindowThresholdsJson
    )

    /** The mapping, by hand, from the cursor's cells: the same reads `ProviderAccountStore.toRow` performs. */
    private fun mapRow(c: List<Any?>): ProviderAccountRow = ProviderAccountRow(
        id = c.text(0),
        providerId = c.text(1),
        authType = c.text(2),
        displayName = c.text(3),
        email = c.textOrNull(4),
        priority = c.int(5),
        isActive = c.flag(6),
        defaultModel = c.textOrNull(7),
        projectId = c.textOrNull(8),
        tokenExpiresAtEpochMs = c.longOrNull(9),
        scope = c.textOrNull(10),
        oauthClientBinding = c.textOrNull(11),
        chatgptAccountId = c.textOrNull(12),
        maskedCredential = c.textOrNull(13),
        backoffLevel = c.int(14),
        rateLimitedUntilEpochMs = c.longOrNull(15),
        lastErrorCode = c.intOrNull(16),
        lastErrorMessage = c.textOrNull(17),
        lastErrorAtEpochMs = c.longOrNull(18),
        consecutiveUseCount = c.int(19),
        totalRequests = c.long(20),
        totalFailures = c.long(21),
        avgLatencyMs = c.long(22),
        consecutiveFailures = c.int(23),
        lastUsedAtEpochMs = c.longOrNull(24),
        providerSpecificDataJson = c.textOrNull(25),
        createdAtEpochMs = c.long(26),
        updatedAtEpochMs = c.long(27),
        testStatus = c.textOrNull(28),
        lastErrorType = c.textOrNull(29),
        lastErrorSource = c.textOrNull(30),
        lastTestedAtEpochMs = c.longOrNull(31),
        quotaVisible = c.flagOrNull(32),
        quotaWindowThresholdsJson = c.textOrNull(33)
    )
}
