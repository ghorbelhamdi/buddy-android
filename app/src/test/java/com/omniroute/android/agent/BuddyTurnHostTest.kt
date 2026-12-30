package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.StreamEnd
import com.omniroute.android.loop.ToolOutcome
import com.omniroute.android.loop.ToolRunner
import com.omniroute.android.loop.TurnBudget
import com.omniroute.android.loop.TurnLog
import com.omniroute.android.loop.TurnMessage
import com.omniroute.android.loop.TurnPort
import com.omniroute.android.loop.TurnRequest
import com.omniroute.android.loop.array
import com.omniroute.android.loop.get
import com.omniroute.android.loop.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What buddy's chat is told, in the order it is told it.
 *
 * The sequence matters as much as the fields: buddy marks a run running on `init`, grows a step from each thinking
 * delta, draws text and tools when they arrive, and needs exactly one of the three endings. A case per ending, and one
 * that checks a tool round emits its call after the text of the round it came with.
 */
class BuddyTurnHostTest {

    private val emitted = ArrayList<String>()

    private class ScriptedPort(private val rounds: MutableList<suspend (suspend (com.omniroute.android.agent.StreamEvent) -> Unit) -> StreamEnd> = ArrayList()) : TurnPort {
        fun round(block: suspend (suspend (StreamEvent) -> Unit) -> StreamEnd) {
            rounds += block
        }
        override suspend fun stream(
            request: TurnRequest,
            conversation: List<TurnMessage>,
            onEvent: suspend (StreamEvent) -> Unit
        ): StreamEnd = rounds.removeFirstOrNull()?.invoke(onEvent) ?: StreamEnd.Done
    }

    private val silentTools = object : ToolRunner {
        override suspend fun run(call: AccumulatedToolCall): ToolOutcome = ToolOutcome(true, "ok")
    }

    private val quietLog = object : TurnLog {
        override fun event(
            kind: String,
            summary: String,
            code: String,
            severity: String,
            subject: String,
            payload: String?,
            correlationId: String?
        ) = Unit
    }

    private fun host(port: TurnPort, tools: ToolRunner = silentTools) = BuddyTurnHost(
        session = "chat-1",
        run = "run-1",
        emit = { emitted += it },
        port = port,
        tools = tools,
        budget = TurnBudget(maxRounds = 5),
        log = quietLog
    )

    private fun types(): List<String?> = emitted.map { Json.parse(it)!!.str("type") }

    private val request = TurnRequest("chat-1", "message-1", "run-1", "hello")

    @Test
    fun anAnsweredTurnEndsWithBuddyDone() = runBlocking {
        val port = ScriptedPort().apply {
            round { emit ->
                emit(StreamEvent.Text("Hi"))
                StreamEnd.Done
            }
        }

        host(port).start(this, request).join()

        assertEquals(listOf("assistant", "buddy_done"), types())
        assertEquals("Hi", Json.parse(emitted.first())!!["message"].array("content").single().str("text"))
    }

    @Test
    fun thinkingArrivesBeforeTheTextItLedTo() = runBlocking {
        val port = ScriptedPort().apply {
            round { emit ->
                emit(StreamEvent.Reasoning("weighing"))
                emit(StreamEvent.Text("answer"))
                StreamEnd.Done
            }
        }

        host(port).start(this, request).join()

        assertEquals(listOf("stream_event", "assistant", "buddy_done"), types())
        assertEquals("weighing", Json.parse(emitted.first())!!["event"]!!["delta"]!!.str("thinking"))
    }

    @Test
    fun aRoundsTextIsOneBlockRatherThanOnePerDelta() = runBlocking {
        val port = ScriptedPort().apply {
            round { emit ->
                listOf("a", "b", "c").forEach { emit(StreamEvent.Text(it)) }
                StreamEnd.Done
            }
        }

        host(port).start(this, request).join()

        assertEquals(1, types().count { it == "assistant" })
        assertEquals("abc", Json.parse(emitted.first())!!["message"].array("content").single().str("text"))
    }

    @Test
    fun aToolRoundEmitsTheFinishedCallAfterItsText() = runBlocking {
        val port = ScriptedPort().apply {
            round { emit ->
                emit(StreamEvent.Text("looking"))
                emit(StreamEvent.ToolCall(index = 0, id = "c1", name = "read_file", argumentsFragment = """{"pa"""))
                emit(StreamEvent.ToolCall(index = 0, argumentsFragment = """th":"a.txt"}"""))
                StreamEnd.Done
            }
            round { emit ->
                emit(StreamEvent.Text("done"))
                StreamEnd.Done
            }
        }

        host(port).start(this, request).join()

        assertEquals(listOf("assistant", "assistant", "assistant", "buddy_done"), types())
        val call = Json.parse(emitted[1])!!["message"].array("content").single()
        assertEquals("tool_use", call.str("type"))
        assertEquals("read_file", call.str("name"))
        assertEquals("a.txt", call["input"].str("path"))
    }

    @Test
    fun aStoppedTurnEndsWithBuddyStopped() = runBlocking {
        val port = ScriptedPort().apply {
            repeat(5) {
                round { emit ->
                    emit(StreamEvent.ToolCall(index = 0, name = "read_file", argumentsFragment = """{"path":"$it"}"""))
                    StreamEnd.Done
                }
            }
        }

        BuddyTurnHost(
            session = "chat-1",
            run = "run-1",
            emit = { emitted += it },
            port = port,
            tools = silentTools,
            budget = TurnBudget(maxRounds = 2),
            log = quietLog
        ).start(this, request).join()

        assertEquals("buddy_stopped", types().last())
    }

    @Test
    fun aFailedTurnEndsWithBuddyErrorAndItsSentence() = runBlocking {
        val port = object : TurnPort {
            override suspend fun stream(
                request: TurnRequest,
                conversation: List<TurnMessage>,
                onEvent: suspend (StreamEvent) -> Unit
            ): StreamEnd = throw IllegalStateException("the socket closed")
        }

        host(port).start(this, request).join()

        assertEquals("buddy_error", types().last())
        assertEquals("the socket closed", Json.parse(emitted.last())!!.str("text"))
    }

    @Test
    fun theHostDoesNotEmitTheRunStartingEvent() {
        // The entry point emits `init` first; a second one here would reset the run buddy has already begun, so the host
        // is asserted to stay out of it rather than trusted to.
        runBlocking {
            val port = ScriptedPort().apply {
                round { emit ->
                    emit(StreamEvent.Text("hi"))
                    StreamEnd.Done
                }
            }
            host(port).start(this, request).join()
        }

        assertTrue(emitted.none { Json.parse(it)!!.str("subtype") == "init" })
    }

    @Test
    fun everyEventCarriesTheChatAndTheRun() = runBlocking {
        val port = ScriptedPort().apply {
            round { emit ->
                emit(StreamEvent.Text("hi"))
                StreamEnd.Done
            }
        }

        host(port).start(this, request).join()

        emitted.forEach { json ->
            val parsed = Json.parse(json)!!
            assertEquals("chat-1", parsed.str("buddy_session"))
            assertEquals("run-1", parsed.str("buddy_run"))
        }
        assertTrue(emitted.isNotEmpty())
    }
}
