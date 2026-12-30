package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue

/**
 * One tool call, whole: what the model asked for, once the fragments have been joined.
 *
 * [argumentsValid] is the honest half of the pair. A stream hands over arguments in pieces whose text is not valid
 * JSON until the last piece arrives, and a model can simply stop halfway. The call is still reported - the person and
 * the model both need to know it was asked for - but it is reported as unusable, and the turn counts it as an invalid
 * call rather than running a tool on a guess.
 */
data class AccumulatedToolCall(
    val index: Int,
    val id: String?,
    val name: String,
    val argumentsJson: String,
    val argumentsValid: Boolean
)

/**
 * Joins a stream's tool-call fragments into the calls the turn will run.
 *
 * The accumulator is the reason [StreamEvent.ToolCall] carries an index: a stream can interleave two calls, sending a
 * piece of the first, a piece of the second, then more of the first, and joining by arrival order would splice one
 * call's arguments into another's. Pieces are joined by index, and the finished calls come back in index order, which
 * is the order the model asked for them in.
 *
 * Three rules, each of them a way this goes wrong otherwise:
 *
 * - **A later fragment that omits the name or the id keeps the earlier one.** Only the first fragment of a call carries
 *   them, and a naive "last write wins" loses the name and leaves a call nothing can run.
 * - **A fragment with no index attaches to the call in progress**, because a source that does not number its calls is
 *   still sending one at a time.
 * - **Blank arguments become `{}` and count as valid.** A tool with no parameters is asked for with no arguments at
 *   all, and refusing it would fail every such call.
 */
class ToolCallAccumulator {

    private val byIndex = LinkedHashMap<Int, Partial>()
    private var lastIndex: Int? = null

    /** True when nothing has been added: the stream produced no tool call at all. */
    val isEmpty: Boolean get() = byIndex.isEmpty()

    fun add(event: StreamEvent.ToolCall) {
        val index = event.index ?: lastIndex ?: 0
        lastIndex = index
        val partial = byIndex.getOrPut(index) { Partial(index) }
        if (event.id != null) partial.id = event.id
        if (event.name != null) partial.name = event.name
        if (event.argumentsFragment != null) partial.arguments.append(event.argumentsFragment)
    }

    /**
     * The finished calls, in index order, and then the accumulator is empty again.
     *
     * A call with no name is dropped: there is nothing to run, and a card saying "a tool" would be a card the person
     * cannot act on.
     */
    fun finish(): List<AccumulatedToolCall> {
        val calls = byIndex.values
            .sortedBy { it.index }
            .filter { it.name.isNotBlank() }
            .map { partial ->
                val raw = partial.arguments.toString().trim()
                val arguments = if (raw.isEmpty()) "{}" else raw
                AccumulatedToolCall(
                    index = partial.index,
                    id = partial.id,
                    name = partial.name,
                    argumentsJson = arguments,
                    argumentsValid = isObject(arguments)
                )
            }
        byIndex.clear()
        lastIndex = null
        return calls
    }

    private fun isObject(text: String): Boolean = Json.parse(text) is JsonValue.Obj

    private class Partial(val index: Int) {
        var id: String? = null
        var name: String = ""
        val arguments = StringBuilder()
    }
}
