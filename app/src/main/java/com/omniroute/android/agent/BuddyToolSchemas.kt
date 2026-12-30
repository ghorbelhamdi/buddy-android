package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonCanonical
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.array
import com.omniroute.android.loop.get
import com.omniroute.android.loop.str

/**
 * buddy's tool schemas, written the way a provider expects them.
 *
 * buddy describes a tool the way the MCP agents do - `{"name", "description", "inputSchema"}` - and a Chat Completions
 * request wants `{"type":"function","function":{"name","description","parameters"}}`. The two carry the same facts under
 * different names, so this is a rename and a wrap, and it exists as its own tested thing because it is the one place a
 * tool could arrive at the model with its arguments described wrongly.
 *
 * Three rules, each a way this goes wrong otherwise:
 *
 * - **A tool with no name is dropped.** It cannot be called, and a nameless entry makes the whole array suspect.
 * - **A tool with no `inputSchema` gets an empty object schema** rather than none: a provider that is told nothing about a
 *   tool's arguments will either refuse the request or let the model invent them, and an empty object says "no
 *   arguments" which is what a tool that declares none means.
 * - **Nothing is rewritten inside the schema.** `properties`, `required` and the types are buddy's, and re-deriving them
 *   here would be a second opinion about what a tool takes.
 */
object BuddyToolSchemas {

    /** The tools array for a Chat Completions request, from buddy's own array. `[]` when there are none. */
    fun toOpenAi(buddyArrayJson: String?): String {
        val tools = buddyArrayJson?.let { Json.parse(it) as? JsonValue.Arr }?.items.orEmpty()
        val converted = tools.mapNotNull { tool ->
            val name = tool.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val description = tool.str("description").orEmpty()
            val parameters = tool["inputSchema"] as? JsonValue.Obj ?: emptySchema()
            JsonValue.Obj(
                linkedMapOf(
                    "type" to JsonValue.Str("function"),
                    "function" to JsonValue.Obj(
                        linkedMapOf(
                            "name" to JsonValue.Str(name),
                            "description" to JsonValue.Str(description),
                            "parameters" to parameters
                        )
                    )
                )
            )
        }
        return JsonCanonical.write(JsonValue.Arr(converted))
    }

    /** The names buddy's array lists, for the runner that refuses a call to anything else. */
    fun names(buddyArrayJson: String?): List<String> {
        val tools = buddyArrayJson?.let { Json.parse(it) as? JsonValue.Arr }?.items.orEmpty()
        return tools.mapNotNull { it.str("name")?.takeIf { name -> name.isNotBlank() } }
    }

    private fun emptySchema(): JsonValue.Obj = JsonValue.Obj(
        linkedMapOf(
            "type" to JsonValue.Str("object"),
            "properties" to JsonValue.Obj(linkedMapOf())
        )
    )
}
