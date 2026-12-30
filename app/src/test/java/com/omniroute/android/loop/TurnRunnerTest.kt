package com.omniroute.android.loop

import com.omniroute.android.agent.AccumulatedToolCall
import com.omniroute.android.agent.StreamEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The turn, on a port and a tool runner that are pure fakes.
 *
 * Every case asserts an ending and its sentence, because the endings are what a person experiences: an answer, a stop
 * that says why, or a failure that says what broke. The two properties the parent asked for specifically - a turn that
 * suspends and can be stopped, and a round that never waits on its diagnostics - have their own cases.
 */
class TurnRunnerTest {

    private class FakePort(private val script: MutableList<(suspend (suspend (StreamEvent) -> Unit) -> StreamEnd)> = ArrayList()) : TurnPort {
        var rounds = 0
        val conversations = ArrayList<List<TurnMessage>>()

        fun onRound(block: suspend (suspend (StreamEvent) -> Unit) -> StreamEnd) {
            script += block
        }

        override suspend fun stream(
            request: TurnRequest,
            conversation: List<TurnMessage>,
            onEvent: suspend (StreamEvent) -> Unit
        ): StreamEnd {
            conversations += conversation
            val round = script.removeFirstOrNull() ?: return StreamEnd.Done
            rounds++
            return round(onEvent)
        }
    }

    private class FakeTools(private val outcome: ToolOutcome = ToolOutcome(true, "result")) : ToolRunner {
        val ran = ArrayList<AccumulatedToolCall>()

        override suspend fun run(call: AccumulatedToolCall): ToolOutcome {
            ran += call
            return outcome
        }
    }

    private class RecordingLog : TurnLog {
        val events = ArrayList<String>()

        override fun event(
            kind: String,
            summary: String,
            code: String,
            severity: String,
            subject: String,
            payload: String?,
            correlationId: String?
        ) {
            events += "$kind/$code"
        }
    }

    private val request = TurnRequest("session-1", "message-1", "turn-1a2b3c4d", "hello")

    private fun runner(
        port: TurnPort,
        tools: ToolRunner = FakeTools(),
        budget: TurnBudget = TurnBudget(maxRounds = 5, maxConsecutiveMistakes = 3),
        machine: TurnMachine = TurnMachine(),
        log: TurnLog = RecordingLog()
    ) = TurnRunner(port = port, tools = tools, budget = budget, machine = machine, log = log)

    @Test
    fun aRoundThatAnswersEndsTheTurn() = runBlocking {
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.Text("Hel"))
                emit(StreamEvent.Text("lo"))
                StreamEnd.Done
            }
        }

        val outcome = runner(port).run(request)

        assertTrue(outcome is TurnOutcome.Answered)
        assertEquals("Hello", (outcome as TurnOutcome.Answered).text)
        assertEquals(1, outcome.rounds)
    }

    @Test
    fun theMachineIsBusyWhileItRunsAndFinishedAfterwards() = runBlocking {
        val machine = TurnMachine()
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.Text("hi"))
                StreamEnd.Done
            }
        }

        val outcome = runner(port, machine = machine).run(request)

        assertTrue(outcome is TurnOutcome.Answered)
        assertEquals(TurnRunner.STATUS_COMPLETE, (machine.current as TurnState.Finished).status)
    }

    @Test
    fun aToolCallIsRunAndItsResultGoesIntoTheNextRound() = runBlocking {
        val tools = FakeTools(ToolOutcome(true, "file contents"))
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.ToolCall(index = 0, id = "c1", name = "read_file", argumentsFragment = """{"path":"a.txt"}"""))
                StreamEnd.Done
            }
            onRound { emit ->
                emit(StreamEvent.Text("done"))
                StreamEnd.Done
            }
        }

        val outcome = runner(port, tools = tools).run(request)

        assertEquals(1, tools.ran.size)
        assertEquals("read_file", tools.ran.single().name)
        assertTrue(port.conversations[1].any { it.role == "tool" && it.text.contains("file contents") })
        assertEquals("done", (outcome as TurnOutcome.Answered).text)
    }

    @Test
    fun aCallWhoseArgumentsNeverParsedIsReportedAndNeverRun() = runBlocking {
        val tools = FakeTools()
        val log = RecordingLog()
        val port = FakePort().apply {
            repeat(3) {
                onRound { emit ->
                    emit(StreamEvent.ToolCall(index = 0, name = "shell", argumentsFragment = """{"cmd":"""))
                    StreamEnd.Done
                }
            }
        }

        val outcome = runner(port, tools = tools, log = log).run(request)

        assertTrue(tools.ran.isEmpty())
        assertTrue(outcome is TurnOutcome.Failed)
        assertTrue((outcome as TurnOutcome.Failed).note.contains(MistakeReason.INVALID_TOOL_CALL.label))
        assertTrue(log.events.contains("tool_call/invalid_arguments"))
    }

    @Test
    fun aProviderFailureCountsAsAMistakeAndStopsAfterThree() = runBlocking {
        val log = RecordingLog()
        val port = FakePort().apply {
            repeat(3) { onRound { StreamEnd.Failed("the provider refused the request") } }
        }

        val outcome = runner(port, log = log).run(request)

        assertTrue(outcome is TurnOutcome.Failed)
        assertEquals(3, log.events.count { it == "model_call/stream_failed" })
    }

    @Test
    fun aProviderFailureFollowedByASuccessKeepsGoing() = runBlocking {
        val port = FakePort().apply {
            onRound { StreamEnd.Failed("a blip") }
            onRound { emit ->
                emit(StreamEvent.Text("recovered"))
                StreamEnd.Done
            }
        }

        val outcome = runner(port).run(request)

        assertEquals("recovered", (outcome as TurnOutcome.Answered).text)
    }

    @Test
    fun theBudgetEndsTheTurnAndSaysSo() = runBlocking {
        val port = FakePort().apply {
            repeat(10) {
                onRound { emit ->
                    emit(StreamEvent.ToolCall(index = 0, name = "read_file", argumentsFragment = """{"path":"$it"}"""))
                    StreamEnd.Done
                }
            }
        }

        val outcome = runner(port, budget = TurnBudget(maxRounds = 2)).run(request)

        assertTrue(outcome is TurnOutcome.Stopped)
        assertTrue((outcome as TurnOutcome.Stopped).note.contains("2 steps"))
    }

    @Test
    fun aRepeatingModelIsToldAndThenStopped() = runBlocking {
        val log = RecordingLog()
        val port = FakePort().apply {
            repeat(10) {
                onRound { emit ->
                    emit(StreamEvent.ToolCall(index = 0, name = "read_file", argumentsFragment = """{"path":"a.txt"}"""))
                    StreamEnd.Done
                }
            }
        }

        val outcome = runner(port, log = log, budget = TurnBudget(maxRounds = 20)).run(request)

        assertTrue(outcome is TurnOutcome.Stopped)
        assertTrue(log.events.contains("tool_call/repeat_nudge"))
        assertTrue(log.events.contains("tool_call/repeat_pause"))
    }

    @Test
    fun aStoppedTurnEndsRatherThanLeavingTheScreenBusy() = runBlocking {
        val machine = TurnMachine()
        val started = CompletableDeferred<Unit>()
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.Text("partial"))
                started.complete(Unit)
                delay(10_000) // a round that would run for ten seconds
                StreamEnd.Done
            }
        }
        val runner = runner(port, machine = machine)

        val job = launch(Dispatchers.Default) { runner.run(request) }
        started.await()
        job.cancel()
        job.join()

        assertEquals(TurnRunner.STATUS_STOPPED, (machine.current as TurnState.Finished).status)
        assertFalse(machine.current.isBusy)
    }

    @Test
    fun aSecondTurnCannotOpenWhileOneIsRunning() = runBlocking {
        val machine = TurnMachine()
        machine.begin("session-1", "message-0")

        val outcome = runner(FakePort(), machine = machine).run(request)

        assertTrue(outcome is TurnOutcome.Failed)
        assertTrue((outcome as TurnOutcome.Failed).note.contains("already open"))
    }

    @Test
    fun theRoundNeverWaitsOnItsOwnDiagnostics() = runBlocking {
        // The log is a plain call by contract: if it ever became suspending, this would have to be a coroutine and the
        // round would be able to block on a full queue. It is not, and that is the property.
        val log = RecordingLog()
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.Text("ok"))
                StreamEnd.Done
            }
        }

        withTimeout(2_000) { runner(port, log = log).run(request) }

        assertTrue(log.events.isNotEmpty())
    }

    @Test
    fun aTurnWhoseLastRoundIsSilentKeepsTheAnswerItAlreadyGave() = runBlocking {
        // Round one says something and asks for a tool; round two ends the turn without saying anything. The answer is
        // round one's, not an empty string.
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.Text("here is what I found"))
                emit(StreamEvent.ToolCall(index = 0, name = "read_file", argumentsFragment = """{"path":"a.txt"}"""))
                StreamEnd.Done
            }
            onRound { StreamEnd.Done }
        }

        val outcome = runner(port).run(request) as TurnOutcome.Answered

        assertEquals("here is what I found", outcome.text)
        assertEquals(2, outcome.rounds)
    }

    @Test
    fun aTurnThatThrowsFailsWithItsOwnWords() = runBlocking {
        val port = object : TurnPort {
            override suspend fun stream(
                request: TurnRequest,
                conversation: List<TurnMessage>,
                onEvent: suspend (StreamEvent) -> Unit
            ): StreamEnd = throw IllegalStateException("the socket closed")
        }

        val outcome = runner(port).run(request)

        assertEquals("the socket closed", (outcome as TurnOutcome.Failed).note)
    }

    @Test
    fun usageFromEveryRoundIsAddedUp() = runBlocking {
        val port = FakePort().apply {
            onRound { emit ->
                emit(StreamEvent.Usage(inputTokens = 10, outputTokens = 4))
                emit(StreamEvent.ToolCall(index = 0, name = "read_file", argumentsFragment = "{}"))
                StreamEnd.Done
            }
            onRound { emit ->
                emit(StreamEvent.Usage(inputTokens = 6, outputTokens = 2))
                emit(StreamEvent.Text("done"))
                StreamEnd.Done
            }
        }

        val outcome = runner(port).run(request) as TurnOutcome.Answered

        assertEquals(16, outcome.inputTokens)
        assertEquals(6, outcome.outputTokens)
    }
}
