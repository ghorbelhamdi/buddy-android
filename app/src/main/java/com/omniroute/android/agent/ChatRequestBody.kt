package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonCanonical
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.TurnMessage

/**
 * What one round asks for, as data.
 *
 * The tool definitions arrive already rendered by the tool layer - it is the only part that knows what a tool is and
 * what its parameters look like - so this type carries them as JSON text and never invents a shape for them.
 */
data class ChatRequest(
    val model: String,
    val messages: List<TurnMessage>,
    val stream: Boolean = true,
    /** The tools array, as the tool layer rendered it. Null means a round with no tools. */
    val toolsJson: String? = null,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null
)

/**
 * The request body an OpenAI-compatible endpoint expects, built from [ChatRequest].
 *
 * Written through the app's own JSON rather than string concatenation, because a message containing a quote, a newline
 * or a brace is the normal case and not the exotic one: a hand-built body breaks on the first code block a person
 * pastes, and it breaks by sending something different from what they said.
 *
 * **A tools array that does not parse is an error, not something to skip.** Sending the request without its tools would
 * get an answer with no tools from a turn that was asked to use them, and the person would see a plausible reply that
 * ignored their instruction. Failing here says so at the moment the request is built.
 */
object ChatRequestBody {

    fun of(request: ChatRequest): String {
        val members = LinkedHashMap<String, JsonValue>()
        members["model"] = JsonValue.Str(request.model)
        members["stream"] = JsonValue.Bool(request.stream)
        members["messages"] = JsonValue.Arr(
            request.messages.map { message ->
                JsonValue.Obj(
                    linkedMapOf(
                        "role" to JsonValue.Str(message.role),
                        "content" to JsonValue.Str(message.text)
                    )
                )
            }
        )
        request.toolsJson?.let { tools ->
            members["tools"] = Json.parse(tools)
                ?: throw IllegalArgumentException("the tools array is not JSON")
        }
        request.temperature?.let { members["temperature"] = JsonValue.Num(it.toString()) }
        request.maxOutputTokens?.let { members["max_tokens"] = JsonValue.Num(it.toString()) }
        return JsonCanonical.write(JsonValue.Obj(members))
    }
}
