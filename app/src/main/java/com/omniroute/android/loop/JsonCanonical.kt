package com.omniroute.android.loop

/**
 * JSON text, rewritten so that two equal documents are the same string.
 *
 * The repeat guard needs this and nothing else does: a model that sends `{"path": "a.txt", "mode": "read"}` and then
 * `{"mode":"read","path":"a.txt"}` has made the same call twice, and a guard that compared the raw text would miss it
 * and let the turn loop forever.
 *
 * The reader itself is [Json] - stdlib Kotlin, and the reason it is ours rather than the platform's is written there.
 * This file is only the writing half, and it fixes the rules that make a comparison a comparison:
 *
 * - **object keys are sorted**, and duplicates collapse to the last value, which is what every JSON reader does anyway;
 * - **arrays keep their order**, because `[1, 2]` and `[2, 1]` are different arguments;
 * - **whitespace between tokens disappears**;
 * - **strings are re-escaped the same way every time**: the two-character escapes for quote, backslash, newline,
 *   carriage return, tab and the other controls, and `\uXXXX` for anything below a space. A `\u0041` in the input and
 *   a literal `A` produce the same output, because they are the same string;
 * - **numbers are kept as written**, so `1.50` stays `1.50`: the point is stability across two calls, not numeric
 *   equality, and rewriting a number is a chance to change a value the model meant.
 *
 * **Invalid input comes back trimmed and otherwise untouched.** A guard that threw on a model's malformed arguments
 * would fail the round for a reason nobody can act on; two identical malformed strings are still identical, so the
 * guard works on them as well as on valid ones.
 */
object JsonCanonical {

    fun of(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val value = Json.parse(text) ?: return text
        return write(value)
    }

    /** The canonical text of a parsed value: object keys sorted, arrays in order, numbers as written. */
    fun write(value: JsonValue): String = when (value) {
        is JsonValue.Obj -> value.members.keys.sorted().joinToString(",", "{", "}") { key ->
            quote(key) + ":" + write(value.members.getValue(key))
        }
        is JsonValue.Arr -> value.items.joinToString(",", "[", "]") { write(it) }
        is JsonValue.Str -> quote(value.value)
        is JsonValue.Num -> value.raw
        is JsonValue.Bool -> if (value.value) "true" else "false"
        JsonValue.Null -> "null"
    }

    /** One fixed escaping, so the same string always writes the same way. */
    private fun quote(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (c in value) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c == '\b' -> out.append("\\b")
                c == '\u000C' -> out.append("\\f")
                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }
}
