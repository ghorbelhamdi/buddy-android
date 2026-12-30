package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a tool result becomes on its way back into the running turn. */
class ToolResultClipTest {

    @Test
    fun aResultInsideTheBudgetIsUntouched() {
        val text = "short result"

        assertEquals(text, ToolResultClip.clip(text, budget = 100))
    }

    @Test
    fun aZeroBudgetMeansNoClipping() {
        val text = "x".repeat(50)

        assertEquals(text, ToolResultClip.clip(text, budget = 0))
    }

    @Test
    fun aLongResultKeepsTheHeadAndTheTailAndSaysWhatItDropped() {
        val text = "HEAD" + "m".repeat(2_000) + "TAIL"

        val clipped = ToolResultClip.clip(text, budget = 500)

        assertTrue(clipped.startsWith("HEAD"))
        assertTrue(clipped.endsWith("TAIL"))
        assertTrue(clipped.contains("characters omitted to fit this turn"))
        assertTrue(clipped.contains("of ${text.length} characters"))
    }

    @Test
    fun theClippedResultFitsTheBudgetIncludingItsOwnMarker() {
        val text = "y".repeat(10_000)

        val clipped = ToolResultClip.clip(text, budget = 500)

        assertTrue("clipped length was ${clipped.length}", clipped.length <= 500)
    }

    @Test
    fun theHeadGetsSixtyPercentOfTheRoom() {
        val text = "a".repeat(1_000) + "b".repeat(1_000)
        val budget = 400
        val marker = ToolResultClip.marker(text.length, budget)
        val room = budget - marker.length

        val clipped = ToolResultClip.clip(text, budget = budget)

        assertEquals((room * ToolResultClip.HEAD_SHARE).toInt(), clipped.indexOf(marker))
    }

    @Test
    fun theMarkerTellsTheModelWhatToDoInsteadOfReadingItWhole() {
        val marker = ToolResultClip.marker(total = 9_000, budget = 6_000)

        assertTrue(marker.contains("3,000".replace(",", "")) || marker.contains("3000"))
        assertTrue(marker.contains("narrower range"))
        assertTrue(marker.contains("search inside the result"))
    }

    @Test
    fun aBudgetTooSmallToHoldTheMarkerGetsTheMarkerAlone() {
        // A silent cut is worse than a long notice: the model has to know the result was trimmed.
        val text = "z".repeat(100)

        val clipped = ToolResultClip.clip(text, budget = 10)

        assertEquals(ToolResultClip.marker(text.length, 10), clipped)
    }
}
