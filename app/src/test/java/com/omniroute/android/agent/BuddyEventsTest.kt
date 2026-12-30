package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.array
import com.omniroute.android.loop.get
import com.omniroute.android.loop.int
import com.omniroute.android.loop.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contract with `ChatHub.onEvent`, asserted field by field.
 *
 * Each case names the field the switch reads rather than the JSON as a whole, so a rename here fails with the sentence
 * that says what buddy would have stopped drawing.
 */
class BuddyEventsTest {

    private val session = "chat-1"
    private val run = "run-1"

    @Test
    fun everyEventSaysWhichChatAndWhichRun() {
        val events = listOf(
            BuddyEvents.init(session, run, "gpt-4o"),
            BuddyEvents.thinkingDelta(session, run, "hmm"),
            BuddyEvents.text(session, run, "hi"),
            BuddyEvents.done(session, run),
            BuddyEvents.stopped(session, run),
            BuddyEvents.error(session, run, "boom")
        )

        events.forEach { json ->
            val parsed = Json.parse(json)!!
            assertEquals(session, parsed.str("buddy_session"))
            assertEquals(run, parsed.str("buddy_run"))
        }
    }

    @Test
    fun anEventIsNeverMarkedAsASubAgents() {
        // buddy draws the chat's own agent and deliberately skips anything carrying a parent tool use id.
        val parsed = Json.parse(BuddyEvents.text(session, run, "hi"))!!
        assertNull(parsed["parent_tool_use_id"])
    }

    @Test
    fun initStartsTheRunAndNamesTheModel() {
        val parsed = Json.parse(BuddyEvents.init(session, run, "gpt-4o"))!!

        assertEquals("system", parsed.str("type"))
        assertEquals("init", parsed.str("subtype"))
        assertEquals("gpt-4o", parsed.str("model"))
    }

    @Test
    fun theModelsCorrectionIsItsOwnSystemEvent() {
        val parsed = Json.parse(BuddyEvents.model(session, run, "gpt-4o-mini"))!!

        assertEquals("system", parsed.str("type"))
        assertEquals("model", parsed.str("subtype"))
        assertEquals("gpt-4o-mini", parsed.str("model"))
    }

    @Test
    fun thinkingDeltaIsTheShapeTheLiveStepReads() {
        val parsed = Json.parse(BuddyEvents.thinkingDelta(session, run, "weighing it"))!!

        assertEquals("stream_event", parsed.str("type"))
        val delta = parsed["event"]!!["delta"]!!
        assertEquals("thinking_delta", delta.str("type"))
        assertEquals("weighing it", delta.str("thinking"))
    }

    @Test
    fun textArrivesAsAnAssistantContentBlock() {
        val parsed = Json.parse(BuddyEvents.text(session, run, "the answer"))!!

        assertEquals("assistant", parsed.str("type"))
        val block = parsed["message"].array("content").single()
        assertEquals("text", block.str("type"))
        assertEquals("the answer", block.str("text"))
    }

    @Test
    fun usageIsCarriedWhereBuddyReadsTheContextSize() {
        val parsed = Json.parse(
            BuddyEvents.text(session, run, "the answer", BuddyEvents.Usage(inputTokens = 120, outputTokens = 30))
        )!!

        val usage = parsed["message"]!!["usage"]!!
        assertEquals(120, usage.int("input_tokens"))
        assertEquals(30, usage.int("output_tokens"))
    }

    @Test
    fun aWholeThinkingBlockIsItsOwnAssistantEvent() {
        val parsed = Json.parse(BuddyEvents.thinking(session, run, "all of it"))!!

        val block = parsed["message"].array("content").single()
        assertEquals("thinking", block.str("type"))
        assertEquals("all of it", block.str("thinking"))
    }

    @Test
    fun aToolCallArrivesAsAFinishedToolUseWithAnObjectForItsInput() {
        val call = AccumulatedToolCall(
            index = 0,
            id = "call_1",
            name = "read_file",
            argumentsJson = """{"path":"a.txt"}""",
            argumentsValid = true
        )

        val parsed = Json.parse(BuddyEvents.toolUse(session, run, call))!!
        val block = parsed["message"].array("content").single()

        assertEquals("tool_use", block.str("type"))
        assertEquals("call_1", block.str("id"))
        assertEquals("read_file", block.str("name"))
        assertTrue(block["input"] is JsonValue.Obj)
        assertEquals("a.txt", block["input"].str("path"))
    }

    @Test
    fun aToolCallWithUnreadableArgumentsStillSendsAnObject() {
        // buddy draws a step from the call; an input that is not an object would break the screen, not the call.
        val call = AccumulatedToolCall(0, "c1", "read_file", "not json", argumentsValid = false)

        val parsed = Json.parse(BuddyEvents.toolUse(session, run, call))!!

        assertTrue(parsed["message"].array("content").single()["input"] is JsonValue.Obj)
    }

    @Test
    fun theThreeEndingsAreTheOnesRunEndsRecognises() {
        assertEquals("buddy_done", Json.parse(BuddyEvents.done(session, run))!!.str("type"))
        assertEquals("buddy_stopped", Json.parse(BuddyEvents.stopped(session, run))!!.str("type"))
        assertEquals("buddy_error", Json.parse(BuddyEvents.error(session, run, "boom"))!!.str("type"))
        // buddy_error reads `text`: the screen's sentence comes from that key and nowhere else.
        assertEquals("boom", Json.parse(BuddyEvents.error(session, run, "boom"))!!.str("text"))
    }
}
