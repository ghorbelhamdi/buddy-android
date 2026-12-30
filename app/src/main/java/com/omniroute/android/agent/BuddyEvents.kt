package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonCanonical
import com.omniroute.android.loop.JsonValue

/**
 * The events buddy's chat already knows how to draw, written from ours.
 *
 * **This is a contract, not a convenience.** `ChatHub.onEvent` (ChatHub.java:2665) switches on `type` and reads named
 * fields; an event missing one of them shows a turn that never starts or never ends, and the failure looks like our loop
 * hanging rather than a shape mismatch. So every builder here exists to be asserted against that switch, and the field
 * names in this file are the ones it reads.
 *
 * What buddy expects, in its own vocabulary:
 *
 * - every event carries `buddy_session` (which chat) and `buddy_run` (which run), and **no `parent_tool_use_id`**: that
 *   field marks a sub-agent's events, and an event with it is deliberately not drawn as the chat's own;
 * - `system` with `subtype: init` starts a run and says which model, `subtype: model` corrects the model at the end;
 * - `stream_event` with `event.delta.type: thinking_delta` is the model's thinking as it arrives;
 * - `assistant` carries whole content blocks - `thinking`, `text`, `tool_use` - plus `message.usage`, which buddy turns
 *   into how full the context is;
 * - `buddy_done`, `buddy_stopped` and `buddy_error` end the run, and are what `RunEnds` uses to recognise a late word
 *   from a run the chat has already given up on.
 *
 * The tool result does not travel through here: buddy's agent loop answers a tool call by calling `BuddyCore.callTool`
 * and continuing. This file says what was asked for; the dispatcher answers.
 */
object BuddyEvents {

    const val DONE = "buddy_done"
    const val STOPPED = "buddy_stopped"
    const val ERROR = "buddy_error"

    /** A run starting: buddy's chat marks itself running on this, so it must come before any text. */
    fun init(session: String, run: String, model: String): String = event(session, run) {
        put("type", JsonValue.Str("system"))
        put("subtype", JsonValue.Str("init"))
        put("model", JsonValue.Str(model))
    }

    /** The model actually used, once the turn knows it: buddy shows it when the chat is on "Default". */
    fun model(session: String, run: String, model: String): String = event(session, run) {
        put("type", JsonValue.Str("system"))
        put("subtype", JsonValue.Str("model"))
        put("model", JsonValue.Str(model))
    }

    /** Thinking as it arrives, which buddy grows into a live step. */
    fun thinkingDelta(session: String, run: String, thinking: String): String = event(session, run) {
        put("type", JsonValue.Str("stream_event"))
        put(
            "event",
            obj(
                "delta" to obj(
                    "type" to JsonValue.Str("thinking_delta"),
                    "thinking" to JsonValue.Str(thinking)
                )
            )
        )
    }

    /** One whole thinking block: buddy folds the live step into it when the answer begins. */
    fun thinking(session: String, run: String, thinking: String): String = assistant(
        session = session,
        run = run,
        blocks = listOf(obj("type" to JsonValue.Str("thinking"), "thinking" to JsonValue.Str(thinking)))
    )

    /** What the model said, as one text block. */
    fun text(session: String, run: String, text: String, usage: Usage? = null): String = assistant(
        session = session,
        run = run,
        blocks = listOf(obj("type" to JsonValue.Str("text"), "text" to JsonValue.Str(text))),
        usage = usage
    )

    /**
     * A tool the model asked for, whole.
     *
     * Only whole calls are emitted: a stream's fragments are joined first, because buddy's screen draws a step from a
     * finished `tool_use` and a half-written argument would show as a tool with broken input.
     */
    fun toolUse(session: String, run: String, call: AccumulatedToolCall): String {
        val input = Json.parse(call.argumentsJson) ?: JsonValue.Obj(linkedMapOf())
        val block = LinkedHashMap<String, JsonValue>()
        block["type"] = JsonValue.Str("tool_use")
        call.id?.let { block["id"] = JsonValue.Str(it) }
        block["name"] = JsonValue.Str(call.name)
        block["input"] = input
        return assistant(session = session, run = run, blocks = listOf(JsonValue.Obj(block)))
    }

    fun done(session: String, run: String): String = event(session, run) {
        put("type", JsonValue.Str(DONE))
    }

    fun stopped(session: String, run: String): String = event(session, run) {
        put("type", JsonValue.Str(STOPPED))
    }

    /**
     * The run failed, with the sentence to show.
     *
     * The key is `text`, which is what `ChatHub.onEvent`'s `buddy_error` case reads (`ev.optString("text", ...)`); a
     * different name here would leave buddy falling back to its generic "something went wrong" while the turn still
     * showed as failed - a failure with no stated reason, which is the worst of both.
     */
    fun error(session: String, run: String, text: String): String = event(session, run) {
        put("type", JsonValue.Str(ERROR))
        put("text", JsonValue.Str(text))
    }

    /** What the provider said the request cost: buddy adds it up to say how full the context is. */
    data class Usage(val inputTokens: Int, val outputTokens: Int)

    private fun assistant(
        session: String,
        run: String,
        blocks: List<JsonValue>,
        usage: Usage? = null
    ): String = event(session, run) {
        put("type", JsonValue.Str("assistant"))
        val message = LinkedHashMap<String, JsonValue>()
        message["content"] = JsonValue.Arr(blocks)
        if (usage != null) {
            message["usage"] = obj(
                "input_tokens" to JsonValue.Num(usage.inputTokens.toString()),
                "output_tokens" to JsonValue.Num(usage.outputTokens.toString())
            )
        }
        put("message", JsonValue.Obj(message))
    }

    private fun event(session: String, run: String, build: LinkedHashMap<String, JsonValue>.() -> Unit): String {
        val members = LinkedHashMap<String, JsonValue>()
        members["buddy_session"] = JsonValue.Str(session)
        members["buddy_run"] = JsonValue.Str(run)
        members.build()
        return JsonCanonical.write(JsonValue.Obj(members))
    }

    private fun obj(vararg pairs: Pair<String, JsonValue>): JsonValue.Obj {
        val members = LinkedHashMap<String, JsonValue>()
        pairs.forEach { (key, value) -> members[key] = value }
        return JsonValue.Obj(members)
    }
}
