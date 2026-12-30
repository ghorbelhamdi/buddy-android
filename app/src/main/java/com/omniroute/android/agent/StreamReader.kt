package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.array
import com.omniroute.android.loop.bool
import com.omniroute.android.loop.double
import com.omniroute.android.loop.get
import com.omniroute.android.loop.int
import com.omniroute.android.loop.str

/**
 * A stream's shape, which is the only place in this app that knows how a source writes.
 *
 * A wire format is not a transport: the same shape arrives over a socket, a pipe or a file. Naming it here lets one
 * reader serve the API agent and the CLI relay, and lets the loop above stay ignorant of both.
 */
enum class StreamShape {
    /** OpenAI-compatible server-sent events: `data: {...}`, `data: [DONE]`. */
    OPENAI_SSE,

    /** Anthropic's event stream: a `type` on every event. */
    ANTHROPIC_SSE,

    /** Claude Code's `stream-json`. */
    CLAUDE_JSON,

    /** Codex's `--json`. */
    CODEX_JSON,

    /** OpenCode's `run` output. */
    OPENCODE_JSON,

    /** A CLI that prints plain text: every line is the model's. */
    PLAIN
}

/**
 * One line of a stream, read into [StreamEvent]s. The whole of the app's stream parsing.
 *
 * Ported from two places that had grown apart - `CliStream` for the three CLIs and `StreamDeltaParser` for the provider
 * side - and merged because they were answering the same question with the same four answers. Two rules come from the
 * CLI half and are kept for every shape:
 *
 * - **a line that is not the shape we know is not a crash and not text**: it is dropped, because printing a source's
 *   internal line as if the model said it is worse than dropping it;
 * - **a line that is not JSON at all is text only for [StreamShape.PLAIN]**. For everything else it is a warning or a
 *   progress spinner, and showing it would put "Compiling…" in the middle of a reply.
 *
 * Pure: a line in, events out. Nothing here holds state, so the accumulator that joins tool fragments lives in the
 * caller and this stays a function.
 */
object StreamReader {

    /** The events one line carries, which may be none. */
    fun read(shape: StreamShape, line: String): List<StreamEvent> {
        if (line.isBlank()) return emptyList()
        if (shape == StreamShape.PLAIN) return listOf(StreamEvent.Text(line + "\n"))
        val payload = when (shape) {
            StreamShape.OPENAI_SSE, StreamShape.ANTHROPIC_SSE -> ssePayload(line) ?: return emptyList()
            else -> line.trim()
        }
        if (payload == DONE_MARKER) return listOf(StreamEvent.Done)
        val root = Json.parse(payload) ?: return emptyList()
        return when (shape) {
            StreamShape.OPENAI_SSE -> openAi(root)
            StreamShape.ANTHROPIC_SSE -> anthropic(root)
            StreamShape.CLAUDE_JSON -> claude(root)
            StreamShape.CODEX_JSON -> codex(root)
            StreamShape.OPENCODE_JSON -> openCode(root)
            StreamShape.PLAIN -> emptyList()
        }
    }

    /**
     * The payload of an SSE line, or null for the lines that carry no data.
     *
     * A comment (`:`), an `event:` name and a blank line are all part of the framing, not of the message; the frame's
     * `type` is inside the JSON for both providers that matter here, so the name is not needed.
     */
    private fun ssePayload(line: String): String? {
        val text = line.trim()
        if (text.isEmpty() || text.startsWith(":")) return null
        if (!text.startsWith("data:")) return null
        return text.removePrefix("data:").trim()
    }

    /** OpenAI's chat-completions chunks: a `delta` per choice, a trailing usage frame, `[DONE]` to finish. */
    private fun openAi(root: JsonValue): List<StreamEvent> {
        val events = ArrayList<StreamEvent>(3)
        val route = root["omni_route"]
        if (route != null) {
            events += StreamEvent.Route(
                model = root.str("model"),
                provider = route.str("provider"),
                note = route.str("note")
            )
        }
        root["usage"]?.let { usage ->
            val input = usage.int("prompt_tokens") ?: usage.int("input_tokens")
            val output = usage.int("completion_tokens") ?: usage.int("output_tokens")
            if (input != null || output != null) events += StreamEvent.Usage(input, output, null)
        }
        val choice = root.array("choices").firstOrNull()
        val delta = choice?.get("delta") ?: choice?.get("message")
        if (delta != null) {
            val content = delta.str("content").orEmpty()
            if (content.isNotEmpty()) events += StreamEvent.Text(content)
            val reasoning = delta.str("reasoning_content") ?: delta.str("reasoning")
            if (!reasoning.isNullOrEmpty()) events += StreamEvent.Reasoning(reasoning)
            delta.array("tool_calls").forEach { call ->
                events += StreamEvent.ToolCall(
                    index = call.int("index"),
                    id = call.str("id"),
                    name = call["function"].str("name"),
                    argumentsFragment = call["function"].str("arguments")
                )
            }
        }
        if (root.str("error") != null) events += StreamEvent.Failed(root.str("error")!!)
        return events
    }

    /** Anthropic's events: `content_block_delta` carries the text, `message_stop` ends it. */
    private fun anthropic(root: JsonValue): List<StreamEvent> {
        return when (root.str("type")) {
            "content_block_delta" -> {
                val delta = root["delta"]
                val text = delta.str("text")
                when {
                    !text.isNullOrEmpty() -> listOf(StreamEvent.Text(text))
                    !delta.str("partial_json").isNullOrEmpty() ->
                        listOf(StreamEvent.ToolCall(index = root.int("index"), argumentsFragment = delta.str("partial_json")))
                    else -> emptyList()
                }
            }
            "content_block_start" -> {
                val block = root["content_block"]
                if (block.str("type") == "tool_use") {
                    listOf(
                        StreamEvent.ToolCall(
                            index = root.int("index"),
                            id = block.str("id"),
                            name = block.str("name")
                        )
                    )
                } else {
                    emptyList()
                }
            }
            "message_delta" -> {
                val usage = root["usage"]
                val output = usage.int("output_tokens")
                if (output == null) emptyList() else listOf(StreamEvent.Usage(outputTokens = output))
            }
            "message_start" -> {
                val usage = root["message"]?.get("usage")
                val input = usage.int("input_tokens")
                if (input == null) emptyList() else listOf(StreamEvent.Usage(inputTokens = input))
            }
            "message_stop" -> listOf(StreamEvent.Done)
            "error" -> listOf(StreamEvent.Failed(root["error"].str("message") ?: "the provider reported an error"))
            else -> emptyList()
        }
    }

    /** Claude Code's `stream-json`: an assistant message with content blocks, then a `result` with the cost. */
    private fun claude(root: JsonValue): List<StreamEvent> {
        return when (root.str("type")) {
            "assistant" -> root["message"].array("content").mapNotNull { block ->
                val text = block.str("text").orEmpty()
                if (text.isEmpty()) null else StreamEvent.Text(text)
            }
            "result" -> buildList {
                root["usage"]?.let { usage ->
                    add(
                        StreamEvent.Usage(
                            inputTokens = usage.int("input_tokens"),
                            outputTokens = usage.int("output_tokens"),
                            costUsd = root.double("total_cost_usd")
                        )
                    )
                }
                if (root.bool("is_error") == true || root.str("is_error") == "true") {
                    add(StreamEvent.Failed(root.str("result") ?: "the CLI reported an error"))
                } else {
                    add(StreamEvent.Done)
                }
            }
            else -> emptyList()
        }
    }

    /** Codex's `--json`: an `item` per event, then `turn.completed`. */
    private fun codex(root: JsonValue): List<StreamEvent> {
        return when (root.str("type")) {
            "item.completed", "item.updated" -> {
                val item = root["item"] ?: return emptyList()
                val kind = item.str("type").orEmpty()
                when {
                    kind.contains("message") || kind.contains("agent") -> {
                        val text = item.str("text").orEmpty()
                        if (text.isEmpty()) emptyList() else listOf(StreamEvent.Text(text))
                    }
                    kind.contains("tool") || kind.contains("command") -> listOf(StreamEvent.ToolStarted(kind))
                    else -> emptyList()
                }
            }
            "turn.completed" -> listOf(StreamEvent.Done)
            "error", "turn.failed" -> listOf(StreamEvent.Failed(root.str("message") ?: "the CLI reported an error"))
            else -> emptyList()
        }
    }

    /** OpenCode's `run`: `text`, `tool`, `step_finish`, `error`. */
    private fun openCode(root: JsonValue): List<StreamEvent> {
        return when (root.str("type")) {
            "text" -> root.str("text")?.takeIf { it.isNotEmpty() }?.let { listOf(StreamEvent.Text(it)) }
                ?: emptyList()
            "tool" -> listOf(StreamEvent.ToolStarted(root.str("tool") ?: root.str("name") ?: "tool"))
            "step_finish", "done" -> listOf(StreamEvent.Done)
            "error" -> listOf(StreamEvent.Failed(root.str("message") ?: "the CLI reported an error"))
            else -> emptyList()
        }
    }

    private const val DONE_MARKER = "[DONE]"
}
