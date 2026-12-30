package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonCanonical
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.ToolOutcome
import com.omniroute.android.loop.ToolRunner
import com.omniroute.android.agent.AccumulatedToolCall

/** One tool, described the way a provider needs it: a name, a sentence, and a JSON Schema for its arguments. */
data class ToolSpec(
    val name: String,
    val description: String,
    val parametersJson: String
)

/** What a tool does. The catalog holds these; the app decides what they are. */
interface ToolHandler {
    suspend fun call(arguments: JsonValue.Obj): ToolOutcome
}

/**
 * The tools a turn may use, and the runner that dispatches to them.
 *
 * Two jobs, both of which the loop needs and neither of which the loop should own:
 *
 * - **It renders the tools array** that goes into the request body, so the model is told exactly what it may call.
 * - **It answers a call by name**, and answers it *always* - with a failure when the name is unknown, when the
 *   arguments are not an object, or when the tool itself throws. A tool that threw its way out of the round would end a
 *   turn over a bug in one tool; a tool that answers "that failed, here is why" lets the model try something else, which
 *   is what a person would want it to do.
 *
 * Names are unique by construction: two tools with one name would make the model's call ambiguous and the dispatch
 * would pick one silently.
 */
class ToolCatalog(entries: List<Entry>) : ToolRunner {

    data class Entry(val spec: ToolSpec, val handler: ToolHandler)

    private val byName: Map<String, Entry>

    init {
        val seen = HashMap<String, Entry>(entries.size)
        entries.forEach { entry ->
            require(entry.spec.name.isNotBlank()) { "a tool needs a name" }
            require(!seen.containsKey(entry.spec.name)) { "two tools are called ${entry.spec.name}" }
            seen[entry.spec.name] = entry
        }
        byName = seen
    }

    val names: List<String> get() = byName.keys.sorted()

    /** The tools array for a request body, or null when this turn has no tools at all. */
    fun toolsJson(): String? {
        if (byName.isEmpty()) return null
        val tools = names.map { name ->
            val entry = byName.getValue(name)
            val parameters = Json.parse(entry.spec.parametersJson)
                ?: throw IllegalArgumentException("the parameters of $name are not JSON")
            JsonValue.Obj(
                linkedMapOf(
                    "type" to JsonValue.Str("function"),
                    "function" to JsonValue.Obj(
                        linkedMapOf(
                            "name" to JsonValue.Str(entry.spec.name),
                            "description" to JsonValue.Str(entry.spec.description),
                            "parameters" to parameters
                        )
                    )
                )
            )
        }
        return JsonCanonical.write(JsonValue.Arr(tools))
    }

    override suspend fun run(call: AccumulatedToolCall): ToolOutcome {
        val entry = byName[call.name]
            ?: return ToolOutcome(false, "there is no tool called ${call.name}")
        val arguments = Json.parse(call.argumentsJson) as? JsonValue.Obj
            ?: return ToolOutcome(false, "the arguments for ${call.name} are not an object")
        return try {
            entry.handler.call(arguments)
        } catch (failure: Throwable) {
            // A tool that throws is a tool that failed, not a turn that failed.
            ToolOutcome(false, "${call.name} failed: " + (failure.message ?: failure::class.java.simpleName))
        }
    }
}
