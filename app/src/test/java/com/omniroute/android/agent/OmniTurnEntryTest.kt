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
import com.omniroute.android.loop.str
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one ordering rule that decides whether a run starts at all.
 *
 * buddy's chat begins a run on `system` with a subtype other than `model`, or on `assistant`. A thinking delta first
 * would leave the run unstarted and the delta dropped - a turn that looks like it hung. This holds the rule around a
 * fake port, which is the reason the entry point was split: the assertion is worth more than the shorter call.
 */
class OmniTurnEntryTest {

    private val emitted = ArrayList<String>()

    private class OneRoundPort : TurnPort {
        override suspend fun stream(
            request: TurnRequest,
            conversation: List<TurnMessage>,
            onEvent: suspend (StreamEvent) -> Unit
        ): StreamEnd {
            onEvent(StreamEvent.Reasoning("thinking first"))
            onEvent(StreamEvent.Text("then the answer"))
            return StreamEnd.Done
        }
    }

    private val tools = object : ToolRunner {
        override suspend fun run(call: AccumulatedToolCall): ToolOutcome = ToolOutcome(true, "ok")
    }

    private val log = object : TurnLog {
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

    @Test
    fun initGoesOutBeforeTheTurnRuns() = runBlocking {
        val host = BuddyTurnHost(
            session = "chat-1",
            run = "run-1",
            emit = { emitted += it },
            port = OneRoundPort(),
            tools = tools,
            budget = TurnBudget(),
            log = log
        )

        OmniTurnEntry.startWith(
            host = host,
            session = "chat-1",
            run = "run-1",
            model = "gpt-4o",
            emit = { emitted += it },
            request = TurnRequest("chat-1", "message-1", "run-1", "hello"),
            scope = this
        ).join()

        val first = Json.parse(emitted.first())!!
        assertEquals("system", first.str("type"))
        assertEquals("init", first.str("subtype"))
        assertEquals("gpt-4o", first.str("model"))
        // and it is emitted exactly once, before anything the turn says
        assertEquals(1, emitted.count { Json.parse(it)!!.str("subtype") == "init" })
        assertEquals("stream_event", Json.parse(emitted[1])!!.str("type"))
    }

    @Test
    fun theRunStartsWithBuddyOwnTag() = runBlocking {
        val host = BuddyTurnHost(
            session = "chat-1",
            run = "run-1",
            emit = { emitted += it },
            port = OneRoundPort(),
            tools = tools,
            budget = TurnBudget(),
            log = log
        )

        OmniTurnEntry.startWith(
            host = host,
            session = "chat-1",
            run = "run-1",
            model = "gpt-4o",
            emit = { emitted += it },
            request = TurnRequest("chat-1", "message-1", "run-1", "hello"),
            scope = this
        ).join()

        emitted.forEach { assertEquals("run-1", Json.parse(it)!!.str("buddy_run")) }
    }
}
