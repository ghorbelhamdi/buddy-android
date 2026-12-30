package com.omniroute.android.data.catalog

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CatalogStoreTest {

    private val dir = File(System.getProperty("java.io.tmpdir"), "catalog-store-" + System.nanoTime()).apply { mkdirs() }
    private val file = File(dir, CatalogStore.FILE_NAME)

    private val document = """
        {"anthropic": {"id": "anthropic", "name": "Anthropic", "models": {
          "claude-sonnet-4-20250514": {"id": "claude-sonnet-4-20250514", "name": "Claude Sonnet 4",
            "limit": {"context": 200000, "output": 64000}, "cost": {"input": 3.0, "output": 15.0}}
        }}}
    """.trimIndent()

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    private fun store(at: Long, fetch: () -> String? = { null }) = CatalogStore(file, { at }, { fetch() })

    @Test
    fun withNoCacheAndNoNetworkTheAnswerIsEmptyAndNothingThrows() {
        val store = store(1_000L)
        assertEquals(0, store.models().size)
        assertTrue(store.isStale())
        assertFalse(store.refreshIfStale())
        assertEquals(0, store.models().size)
        assertFalse(file.exists())
    }

    @Test
    fun aFetchIsKeptAndReadBackWithoutAnotherOne() {
        var calls = 0
        val store = store(1_000L) { calls++; document }
        assertTrue(store.refreshIfStale())
        assertEquals(1, calls)
        assertEquals(200000, store.models().single().contextWindow)

        // a new instance, the same file: the cache answers, and nothing is fetched
        var again = 0
        val reopened = store(1_000L + 60_000L) { again++; document }
        assertEquals(200000, reopened.models().single().contextWindow)
        assertFalse(reopened.refreshIfStale())
        assertEquals(0, again)
    }

    @Test
    fun aDayLaterItFetchesAgain() {
        var calls = 0
        val day = CatalogStore.DAY_MILLIS
        store(1_000L) { calls++; document }.refreshIfStale()
        assertEquals(1, calls)
        val later = store(1_000L + day - 1) { calls++; document }
        assertFalse(later.refreshIfStale())
        assertEquals(1, calls)
        val next = store(1_000L + day) { calls++; document }
        assertTrue(next.refreshIfStale())
        assertEquals(2, calls)
    }

    @Test
    fun aFailedFetchLeavesTheCopyThatWasThere() {
        store(1_000L) { document }.refreshIfStale()
        val before = file.readText()
        val failing = store(1_000L + CatalogStore.DAY_MILLIS) { null }
        assertFalse(failing.refreshIfStale())
        assertEquals(before, file.readText())
        assertEquals(200000, failing.models().single().contextWindow)
    }

    @Test
    fun aDocumentThatIsNotTheShapeWeKnowChangesNothing() {
        store(1_000L) { document }.refreshIfStale()
        val before = file.readText()
        val junk = store(1_000L + CatalogStore.DAY_MILLIS) { "{\"not\":\"a catalog\"}" }
        assertFalse(junk.refreshIfStale())
        assertEquals(before, file.readText())
    }

    @Test
    fun aHalfWrittenCacheStartsOverRatherThanGuessing() {
        file.parentFile?.mkdirs()
        file.writeText("not a timestamp\n[{\"provider\":\"x\"}]")
        val store = store(5_000L) { document }
        assertEquals(0, store.models().size)
        assertTrue(store.isStale())
        assertTrue(store.refreshIfStale())
        assertEquals(200000, store.models().single().contextWindow)
    }
}
