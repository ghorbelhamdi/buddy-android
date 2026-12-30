package com.omniroute.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every shape the app reads, on the lines that actually arrive.
 *
 * The two rules worth protecting are the negative ones: a line of a shape we do not know is dropped rather than printed
 * as if the model said it, and a line that is not JSON is text only for a plain stream. Both are tested here for each
 * shape, because a rule that holds for one reader and not the next is how a "Compiling…" ends up inside a reply.
 */
class StreamReaderTest {

    @Test
    fun openAiTextArrivesAsText() {
        val events = StreamReader.read(
            StreamShape.OPENAI_SSE,
            """data: {"choices":[{"delta":{"content":"Hi"}}]}"""
        )

        assertEquals(listOf(StreamEvent.Text("Hi")), events)
    }

    @Test
    fun reasoningIsKeptApartFromTheAnswer() {
        val events = StreamReader.read(
            StreamShape.OPENAI_SSE,
            """data: {"choices":[{"delta":{"reasoning_content":"thinking"}}]}"""
        )

        assertEquals(listOf(StreamEvent.Reasoning("thinking")), events)
    }

    @Test
    fun anOpenRouterReasoningFieldReadsTheSameWay() {
        assertEquals(
            listOf(StreamEvent.Reasoning("hmm")),
            StreamReader.read(StreamShape.OPENAI_SSE, """data: {"choices":[{"delta":{"reasoning":"hmm"}}]}""")
        )
    }

    @Test
    fun toolArgumentsArriveAsFragmentsWithTheirIndex() {
        val events = StreamReader.read(
            StreamShape.OPENAI_SSE,
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"read_file","arguments":"{\"pa"}}]}}]}"""
        )

        assertEquals(
            listOf(StreamEvent.ToolCall(index = 0, id = "call_1", name = "read_file", argumentsFragment = "{\"pa")),
            events
        )
    }

    @Test
    fun aUsageFrameIsNotDroppedBecauseItHasNoText() {
        val events = StreamReader.read(
            StreamShape.OPENAI_SSE,
            """data: {"usage":{"prompt_tokens":10,"completion_tokens":4}}"""
        )

        assertEquals(listOf(StreamEvent.Usage(inputTokens = 10, outputTokens = 4)), events)
    }

    @Test
    fun theGatewaysRouteStampBecomesARouteEvent() {
        val events = StreamReader.read(
            StreamShape.OPENAI_SSE,
            """data: {"model":"gpt-4o","omni_route":{"provider":"openai","note":"budget spent on anthropic"}}"""
        )

        assertEquals(
            listOf(StreamEvent.Route(model = "gpt-4o", provider = "openai", note = "budget spent on anthropic")),
            events
        )
    }

    @Test
    fun theDoneMarkerEndsTheStream() {
        assertEquals(listOf(StreamEvent.Done), StreamReader.read(StreamShape.OPENAI_SSE, "data: [DONE]"))
    }

    @Test
    fun aSseCommentAndAnEventNameAreFramingRatherThanContent() {
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.OPENAI_SSE, ": keep-alive"))
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.OPENAI_SSE, "event: message"))
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.OPENAI_SSE, ""))
    }

    @Test
    fun anthropicTextAndStop() {
        assertEquals(
            listOf(StreamEvent.Text("Hi")),
            StreamReader.read(
                StreamShape.ANTHROPIC_SSE,
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi"}}"""
            )
        )
        assertEquals(
            listOf(StreamEvent.Done),
            StreamReader.read(StreamShape.ANTHROPIC_SSE, """data: {"type":"message_stop"}""")
        )
    }

    @Test
    fun anthropicToolUseArrivesWithItsNameAndId() {
        val events = StreamReader.read(
            StreamShape.ANTHROPIC_SSE,
            """data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"shell"}}"""
        )

        assertEquals(listOf(StreamEvent.ToolCall(index = 1, id = "toolu_1", name = "shell")), events)
    }

    @Test
    fun anthropicUsageArrivesOnItsOwnEvents() {
        assertEquals(
            listOf(StreamEvent.Usage(inputTokens = 12)),
            StreamReader.read(
                StreamShape.ANTHROPIC_SSE,
                """data: {"type":"message_start","message":{"usage":{"input_tokens":12}}}"""
            )
        )
        assertEquals(
            listOf(StreamEvent.Usage(outputTokens = 7)),
            StreamReader.read(
                StreamShape.ANTHROPIC_SSE,
                """data: {"type":"message_delta","usage":{"output_tokens":7}}"""
            )
        )
    }

    @Test
    fun claudeCliAssistantBlocksAndItsResult() {
        assertEquals(
            listOf(StreamEvent.Text("hello")),
            StreamReader.read(
                StreamShape.CLAUDE_JSON,
                """{"type":"assistant","message":{"content":[{"type":"text","text":"hello"}]}}"""
            )
        )
        assertEquals(
            listOf(StreamEvent.Usage(inputTokens = 5, outputTokens = 2, costUsd = 0.003), StreamEvent.Done),
            StreamReader.read(
                StreamShape.CLAUDE_JSON,
                """{"type":"result","usage":{"input_tokens":5,"output_tokens":2},"total_cost_usd":0.003}"""
            )
        )
    }

    @Test
    fun claudeCliReportsItsOwnFailure() {
        val events = StreamReader.read(
            StreamShape.CLAUDE_JSON,
            """{"type":"result","is_error":true,"result":"rate limited"}"""
        )

        assertTrue(events.any { it is StreamEvent.Failed && it.message == "rate limited" })
    }

    @Test
    fun codexItemsAndTheEndOfATurn() {
        assertEquals(
            listOf(StreamEvent.Text("done")),
            StreamReader.read(
                StreamShape.CODEX_JSON,
                """{"type":"item.completed","item":{"type":"agent_message","text":"done"}}"""
            )
        )
        assertEquals(
            listOf(StreamEvent.ToolStarted("tool_call")),
            StreamReader.read(
                StreamShape.CODEX_JSON,
                """{"type":"item.completed","item":{"type":"tool_call"}}"""
            )
        )
        assertEquals(
            listOf(StreamEvent.Done),
            StreamReader.read(StreamShape.CODEX_JSON, """{"type":"turn.completed"}""")
        )
    }

    @Test
    fun openCodeTextToolAndFinish() {
        assertEquals(
            listOf(StreamEvent.Text("hi")),
            StreamReader.read(StreamShape.OPENCODE_JSON, """{"type":"text","text":"hi"}""")
        )
        assertEquals(
            listOf(StreamEvent.ToolStarted("bash")),
            StreamReader.read(StreamShape.OPENCODE_JSON, """{"type":"tool","tool":"bash"}""")
        )
        assertEquals(
            listOf(StreamEvent.Done),
            StreamReader.read(StreamShape.OPENCODE_JSON, """{"type":"step_finish"}""")
        )
    }

    @Test
    fun aPlainStreamIsEveryLine() {
        assertEquals(
            listOf(StreamEvent.Text("just text\n")),
            StreamReader.read(StreamShape.PLAIN, "just text")
        )
    }

    @Test
    fun aLineOfAnUnknownShapeIsDroppedRatherThanPrinted() {
        // Printing a source's internal line as if the model said it is worse than dropping it.
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.OPENAI_SSE, "Compiling…"))
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.CLAUDE_JSON, "Compiling…"))
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.CODEX_JSON, "Compiling…"))
        assertEquals(emptyList<StreamEvent>(), StreamReader.read(StreamShape.OPENCODE_JSON, "Compiling…"))
        assertEquals(
            emptyList<StreamEvent>(),
            StreamReader.read(StreamShape.OPENAI_SSE, """data: {"choices":[]}""")
        )
    }

    @Test
    fun everyShapeHandlesAnEmptyLineTheSameWay() {
        StreamShape.entries.forEach { shape ->
            assertEquals(emptyList<StreamEvent>(), StreamReader.read(shape, "   "))
        }
    }
}
