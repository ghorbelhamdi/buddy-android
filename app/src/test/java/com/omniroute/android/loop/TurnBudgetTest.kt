package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three budgets that stop a turn running away, and the sentence each one says when it does. */
class TurnBudgetTest {

    private var now = 1_000L

    private fun budget(
        rounds: Int = 3,
        mistakes: Int = 3,
        deadline: Long = Long.MAX_VALUE
    ) = TurnBudget(maxRounds = rounds, maxConsecutiveMistakes = mistakes, clock = { now }, deadlineAt = deadline)

    @Test
    fun aRoundIsAllowedUntilTheCapAndThenRefused() {
        val budget = budget(rounds = 2)

        assertTrue(budget.beginRound())
        assertTrue(budget.beginRound())
        assertFalse(budget.beginRound())
        assertEquals(2, budget.rounds)
    }

    @Test
    fun theRoundNoteSaysHowManyStepsAndHowToContinue() {
        val budget = budget(rounds = 2)
        repeat(2) { budget.beginRound() }
        budget.beginRound()

        val note = budget.roundLimitNote()

        assertTrue(note.contains("2 steps"))
        assertTrue(note.contains("\"continue\""))
    }

    @Test
    fun aSuccessEndsTheFailureStreak() {
        val budget = budget(mistakes = 3)

        assertNull(budget.noteMistake(MistakeReason.API_ERROR))
        assertNull(budget.noteMistake(MistakeReason.API_ERROR))
        budget.noteSuccess()
        assertNull(budget.noteMistake(MistakeReason.API_ERROR))
        assertEquals(1, budget.consecutiveMistakes)
    }

    @Test
    fun threeMistakesInARowStopTheTurnAndNameWhatFailed() {
        val budget = budget(mistakes = 3)

        assertNull(budget.noteMistake(MistakeReason.API_ERROR))
        assertNull(budget.noteMistake(MistakeReason.API_ERROR))
        val note = budget.noteMistake(MistakeReason.TOOL_EXECUTION_FAILED)

        assertTrue(note!!.contains("3 failed steps in a row"))
        assertTrue(note.contains(MistakeReason.TOOL_EXECUTION_FAILED.label))
        assertTrue(note.contains("nothing was spent"))
    }

    @Test
    fun theClockStopsTheTurnEvenWithRoundsLeft() {
        val budget = budget(rounds = 10, deadline = 5_000L)
        assertTrue(budget.beginRound())

        now = 5_000L

        assertFalse(budget.beginRound())
        assertTrue(budget.outOfTime())
        assertTrue(budget.roundLimitNote().contains("ran out of time"))
    }

    @Test
    fun theDefaultBudgetsAreClinesRatherThanFourRounds() {
        assertEquals(20, TurnBudget.DEFAULT_MAX_ROUNDS)
        assertEquals(3, TurnBudget.DEFAULT_MAX_CONSECUTIVE_MISTAKES)
    }

    @Test
    fun theBudgetKnowsNothingAboutHowTheTurnIsConnected() {
        // A guard against the loop growing a transport branch: the class's whole surface is counters and sentences.
        val methods = TurnBudget::class.java.declaredMethods.map { it.name }.toSet()
        assertFalse(methods.any { it.contains("stream", ignoreCase = true) || it.contains("provider", ignoreCase = true) })
    }
}
