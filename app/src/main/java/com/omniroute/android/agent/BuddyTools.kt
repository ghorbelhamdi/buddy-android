package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonCanonical
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.get
import com.omniroute.android.loop.str

/**
 * buddy's tools, in the one shape they arrive in, with both answers read from it.
 *
 * This type exists because of a bug that got through: the bridge converted buddy's array to the provider's shape and
 * then asked the *converted* array for its names, where a name lives at `function.name` rather than at the top level.
 * The list came back empty, so the model was offered the tools and every call it made was refused as unknown - worse
 * than offering nothing, because the person sees a card and then a refusal.
 *
 * So the two readings are methods on one value that holds the raw array. A caller cannot pass the converted document
 * where the buddy one is wanted, because there is no converted document to pass: [openAi] is produced on demand and
 * never handed back in.
 *
 * buddy describes a tool the way the MCP agents do - `{"name", "description", "inputSchema"}` - and a Chat Completions
 * request wants `{"type":"function","function":{"name","description","parameters"}}`. Same facts, different names.
 *
 * Three rules in the conversion, each a way this goes wrong otherwise:
 *
 * - **A tool with no name is dropped.** It cannot be called, and a nameless entry makes the whole array suspect.
 * - **A tool with no `inputSchema` gets an empty object schema** rather than none: a provider told nothing about a tool's
 *   arguments either refuses the request or lets the model invent them, and an empty object says "no arguments", which is
 *   what a tool that declares none means.
 * - **Nothing inside the schema is rewritten.** `properties`, `required` and the types are buddy's, and re-deriving them
 *   here would be a second opinion about what a tool takes.
 */
class BuddyTools private constructor(private val buddyArrayJson: String?) {

    private val entries: List<JsonValue>
        get() = buddyArrayJson?.let { Json.parse(it) as? JsonValue.Arr }?.items.orEmpty()

    /** The names buddy listed, read from buddy's own shape. What the runner will accept a call for. */
    fun names(): List<String> =
        entries.mapNotNull { it.str("name")?.takeIf { name -> name.isNotBlank() } }

    /** The array a Chat Completions request carries. `[]` when there are no tools. */
    fun openAi(): String {
        val converted = entries.mapNotNull { tool ->
            val name = tool.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            JsonValue.Obj(
                linkedMapOf(
                    "type" to JsonValue.Str("function"),
                    "function" to JsonValue.Obj(
                        linkedMapOf(
                            "name" to JsonValue.Str(name),
                            "description" to JsonValue.Str(tool.str("description").orEmpty()),
                            "parameters" to (tool["inputSchema"] as? JsonValue.Obj ?: emptySchema())
                        )
                    )
                )
            )
        }
        return JsonCanonical.write(JsonValue.Arr(converted))
    }

    companion object {
        /**
         * Reads buddy's own array - what `BuddyCore.listTools()` returns, as text.
         *
         * `@JvmStatic` because the bridge that calls this is Java: without it the compiler generates `Companion.of(...)`
         * and the Java call site reads `BuddyTools.of(...)` and fails to resolve. Every entry point Java touches is
         * static-forwarded on purpose, so the Java half reads like Java.
         */
        @JvmStatic
        fun of(buddyArrayJson: String?): BuddyTools = BuddyTools(buddyArrayJson)

        private fun emptySchema(): JsonValue.Obj = JsonValue.Obj(
            linkedMapOf(
                "type" to JsonValue.Str("object"),
                "properties" to JsonValue.Obj(linkedMapOf())
            )
        )
    }
}
