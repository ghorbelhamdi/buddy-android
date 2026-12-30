package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptGateTest {

    @Test
    fun latinTextIsAboutFourCharactersToAToken() {
        assertEquals(1, TokenEstimate.of("abcd"))
        assertEquals(25, TokenEstimate.of("a".repeat(100)))
    }

    @Test
    fun anEmptyMessageIsNoTokens() {
        assertEquals(0, TokenEstimate.of(""))
    }

    @Test
    fun arabicCountsHigherThanTheSameNumberOfLatinCharacters() {
        val arabic = "السلام عليكم ورحمة الله"
        val latin = "a".repeat(arabic.length)
        assertTrue(
            "Arabic (${TokenEstimate.of(arabic)}) must not be counted below Latin (${TokenEstimate.of(latin)})",
            TokenEstimate.of(arabic) > TokenEstimate.of(latin)
        )
    }

    @Test
    fun theEstimateNeverUnderCountsALongMessage() {
        // 10,000 Latin characters can never be fewer than 2,500 tokens; the estimate must not come in below that
        assertTrue(TokenEstimate.of("a".repeat(10_000)) >= 2_500)
    }

    @Test
    fun aPromptInsideTheWindowWithTheReservationFits() {
        val gate = PromptGate(window = 8_192, reserve = 1_024)
        assertTrue(gate.fits(7_000))
        assertFalse(gate.fits(7_500))
        assertEquals(7_168, gate.usable())
    }

    @Test
    fun theTwoFailuresAreSeparateQuestions() {
        val gate = PromptGate(window = 8_192, reserve = 1_024)
        // the newest message fits, the whole prompt does not: the chat has outgrown the window
        assertTrue(gate.newestFits(2_000))
        assertFalse(gate.fits(9_000))
        // the newest message alone does not fit: no handover helps
        assertFalse(gate.newestFits(9_000))
    }

    @Test
    fun aWindowSmallerThanTheReservationHasNoRoomRatherThanNegativeRoom() {
        val gate = PromptGate(window = 1_000, reserve = 4_096)
        assertEquals(0, gate.usable())
        assertFalse(gate.fits(1))
    }
}
