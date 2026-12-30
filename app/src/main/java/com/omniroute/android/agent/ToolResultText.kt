package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.array
import com.omniroute.android.loop.str

/**
 * Reads a tool's answer, which arrives as content blocks rather than as a string.
 *
 * buddy's tools answer in the shape every MCP-style dispatcher uses -
 * `{"content":[{"type":"text","text":"..."}]}` - because that is what its own engine consumes. The loop wants the text
 * of that answer and nothing else, so the reading happens here, once, instead of at every call site.
 *
 * Three rules, each of them a way this goes wrong otherwise:
 *
 * - **Every text block is kept, in order**, joined by a blank line: a tool that answers in two parts (a summary and a
 *   table) said both, and taking the first would drop half the answer.
 * - **A block that is not text is named rather than dropped.** A screenshot comes back as an image block, and an image
 *   cannot travel in a text conversation; saying "[image]" tells the model something came back and tells the person why
 *   the model cannot describe it, where silently dropping it would leave the model believing the tool said nothing.
 * - **Anything that is not that shape is the raw text.** A tool that answers with a bare string, or a dispatcher that
 *   changed shape, still reaches the model with its words intact instead of being reported as an empty result.
 */
object ToolResultText {

    fun of(answerJson: String): String {
        val root = Json.parse(answerJson) ?: return answerJson.trim()
        val blocks = root.array("content")
        if (blocks.isEmpty()) {
            // A plain string answer, or an object with a single "text" member: both are the answer itself.
            root.str("text")?.let { return it }
            val raw = (root as? JsonValue.Str)?.value
            return raw ?: answerJson.trim()
        }
        val parts = blocks.mapNotNull { block ->
            when (block.str("type")) {
                "text" -> block.str("text")?.takeIf { it.isNotEmpty() }
                "image" -> "[image]"
                else -> block.str("text")?.takeIf { it.isNotEmpty() }
            }
        }
        return if (parts.isEmpty()) answerJson.trim() else parts.joinToString("\n\n")
    }
}
