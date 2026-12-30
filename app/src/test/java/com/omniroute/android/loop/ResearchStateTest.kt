package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchStateTest {

    private fun candidate(url: String, host: String = url.substringAfter("//").substringBefore("/")) =
        ResearchState.Candidate(url, "title of $url", host)

    @Test
    fun aClaimIsOnlyInTheAnswerWhenItsPageWasRead() {
        val state = ResearchState("how tall is it")
        state.read("https://a.example/x", "A", listOf("It is 30 metres tall."))
        state.read("https://b.example/y", "B", listOf("It was measured in 1999."))
        val claims = state.claimsForAnswer()
        assertEquals(2, claims.size)
        assertEquals("https://a.example/x", claims[0].source)
        assertEquals("https://b.example/y", claims[1].source)
    }

    @Test
    fun aClaimFromAPageThatFailedDoesNotReachTheAnswer() {
        val state = ResearchState("q")
        state.read("https://a.example/x", "A", listOf("It is 30 metres tall."))
        state.couldNotRead("https://a.example/x", "the page did not load")
        assertTrue(state.claimsForAnswer().isEmpty())
        assertEquals(0, state.readCount())
    }

    @Test
    fun twoResultsFromOneHostCountOnce() {
        val state = ResearchState("q")
        state.found(
            listOf(
                candidate("https://a.example/1"),
                candidate("https://a.example/2"),
                candidate("https://b.example/1")
            )
        )
        val chosen = state.choose(5)
        assertEquals(listOf("https://a.example/1", "https://b.example/1"), chosen.map { it.url })
    }

    @Test
    fun aUrlFoundUnderTwoQueriesIsReadOnce() {
        val state = ResearchState("q")
        state.found(listOf(candidate("https://a.example/1")))
        state.found(listOf(candidate("https://a.example/1"), candidate("https://c.example/1")))
        val chosen = state.choose(5)
        assertEquals(listOf("https://a.example/1", "https://c.example/1"), chosen.map { it.url })
    }

    @Test
    fun choosingTwiceDoesNotHandBackTheSamePages() {
        val state = ResearchState("q")
        state.found(listOf(candidate("https://a.example/1"), candidate("https://b.example/1")))
        assertEquals(2, state.choose(2).size)
        assertTrue(state.choose(2).isEmpty())
    }

    @Test
    fun theShortfallLineSaysHowManyOfHowManyAndNothingElse() {
        val state = ResearchState("q")
        state.found(listOf(candidate("https://a.example/1"), candidate("https://b.example/1")))
        state.choose(2)
        state.read("https://a.example/1", "A", listOf("one thing"))
        state.couldNotRead("https://b.example/1", "the page did not load")
        assertEquals("Read 1 of 2 pages; the answer is written from those.", state.shortfallLine())
    }

    @Test
    fun aTurnThatReadEverythingHasNoShortfallLine() {
        val state = ResearchState("q")
        state.found(listOf(candidate("https://a.example/1")))
        state.choose(1)
        state.read("https://a.example/1", "A", listOf("one thing"))
        assertNull(state.shortfallLine())
    }

    @Test
    fun aTurnThatChoseNothingHasNoShortfallLineEither() {
        val state = ResearchState("q")
        assertNull(state.shortfallLine())
        assertEquals(0, state.readCount())
    }

    @Test
    fun theQueriesAreKeptCleanAndInOrder() {
        val state = ResearchState("q")
        state.plan(listOf("  first  ", "", "second", "first"))
        assertEquals(listOf("first", "second"), state.queries())
    }

    @Test
    fun readingTheSamePageTwiceDoesNotDuplicateItsClaims() {
        val state = ResearchState("q")
        state.read("https://a.example/1", "A", listOf("one thing"))
        state.read("https://a.example/1", "A", listOf("one thing", "another"))
        assertEquals(2, state.claimsForAnswer().size)
        assertEquals(1, state.sources().size)
    }
}
