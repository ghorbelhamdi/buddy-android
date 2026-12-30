package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The transition rules, including the races they exist for.
 *
 * Every case here is one a screen can actually produce: a stop tap that lands after the stream already finished, a
 * second send while a turn is open, a tool result that arrives after the turn was failed. Each one has to be refused
 * rather than overwrite the truth.
 */
class TurnMachineTest {

    private val machine = TurnMachine()
    private val seen = ArrayList<TurnState>()

    private fun watching(): TurnMachine {
        machine.onChange = { seen += it }
        return machine
    }

    @Test
    fun aTurnOpensOnceAndASecondSendIsRefused() {
        val machine = watching()

        assertTrue(machine.begin("session-1", "message-1"))
        assertFalse(machine.begin("session-1", "message-2"))
        assertEquals(1, seen.size)
        assertEquals(TurnState.Preparing("session-1", "message-1"), machine.current)
    }

    @Test
    fun theFirstTokenPromotesPreparingToStreaming() {
        val machine = watching()
        machine.begin("session-1", "message-1")

        assertTrue(machine.progress(12))

        assertEquals(TurnState.Streaming("session-1", "message-1", 12), machine.current)
        assertTrue(machine.progress(40))
        assertEquals(40, (machine.current as TurnState.Streaming).characters)
    }

    @Test
    fun progressAfterTheTurnEndedIsRefused() {
        val machine = watching()
        machine.begin("session-1", "message-1")
        machine.finish("complete")

        assertFalse(machine.progress(99))
        assertEquals(TurnState.Finished("session-1", "message-1", "complete"), machine.current)
    }

    @Test
    fun anApprovalIsOnlyMeaningfulWhileATurnIsOpen() {
        val machine = watching()
        assertFalse(machine.awaitApproval("shell"))

        machine.begin("session-1", "message-1")
        assertTrue(machine.awaitApproval("shell"))
        assertEquals(TurnState.AwaitingApproval("session-1", "message-1", "shell"), machine.current)
    }

    @Test
    fun aToolResultArrivingAfterTheTurnFailedIsRefused() {
        val machine = watching()
        machine.begin("session-1", "message-1")
        machine.fail("the provider refused the request")

        assertFalse(machine.executing("shell"))
        assertTrue(machine.current is TurnState.Failed)
    }

    @Test
    fun aToolThatRunsAndThenStreamsAgainGoesBackToStreaming() {
        val machine = watching()
        machine.begin("session-1", "message-1")
        machine.executing("shell")

        assertTrue(machine.progress(7))

        assertEquals(TurnState.Streaming("session-1", "message-1", 7), machine.current)
    }

    @Test
    fun nothingFinishesATurnThatNeverStarted() {
        val machine = watching()

        assertFalse(machine.finish("complete"))
        assertFalse(machine.fail("nope"))
        assertFalse(machine.executing("shell"))
        assertEquals(TurnState.Idle, machine.current)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun aFailureKeepsTheMessageIdOnlyWhenThereWasOne() {
        val machine = watching()
        machine.begin("session-1", "message-1")
        machine.fail("boom")
        assertEquals("message-1", (machine.current as TurnState.Failed).messageId)

        val early = TurnMachine()
        early.fail("boom") // refused: no turn open
        assertNull(early.current.messageIdOrNull)
    }

    @Test
    fun aFinishedTurnIsNotBusyAndAcceptsTheNextOne() {
        val machine = watching()
        machine.begin("session-1", "message-1")
        machine.finish("complete")

        assertFalse(machine.current.isBusy)
        assertTrue(machine.begin("session-2", "message-2"))
    }

    @Test
    fun everyAcceptedTransitionIsAnnouncedOnce() {
        val machine = watching()
        machine.begin("session-1", "message-1")
        machine.progress(3)
        machine.executing("shell")
        machine.finish("complete")

        assertEquals(4, seen.size)
        assertEquals(TurnState.Idle, TurnMachine().current)
    }
}
