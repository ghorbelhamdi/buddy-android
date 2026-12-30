package com.omniroute.android.loop

/**
 * JSON text, rewritten so that two equal documents are the same string.
 *
 * The repeat guard needs this and nothing else does: a model that sends `{"path": "a.txt", "mode": "read"}` and then
 * `{"mode":"read","path":"a.txt"}` has made the same call twice, and a guard that compared the raw text would miss it
 * and let the turn loop forever.
 *
 * **Why a reader lives here instead of using the platform's.** buddy parses JSON with `org.json`, which is part of the
 * Android framework and needs no dependency - but it does not exist in a JVM unit test, so a guard written on top of it
 * could not be tested at all, and the one thing a repeat guard must not be is untested. This reader is stdlib Kotlin,
 * about a hundred lines, and its whole job is to be small enough to prove: it does not build a tree, it writes the
 * canonical text as it goes.
 *
 * The rules it fixes, so a comparison is a comparison:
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
        val reader = Reader(text)
        val value = runCatching {
            val parsed = reader.readValue()
            reader.requireEnd()
            parsed
        }.getOrNull()
        return value ?: text
    }

    private class Reader(private val text: String) {

        private var index = 0

        fun readValue(): String {
            skipSpace()
            require(index < text.length) { "unexpected end" }
            return when (val c = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f', 'n' -> readLiteral()
                else -> if (c == '-' || c.isDigit()) readNumber() else throw IllegalArgumentException("bad value")
            }
        }

        fun requireEnd() {
            skipSpace()
            require(index == text.length) { "trailing text" }
        }

        private fun readObject(): String {
            index++ // {
            skipSpace()
            val members = LinkedHashMap<String, String>()
            if (peek() == '}') {
                index++
                return "{}"
            }
            while (true) {
                skipSpace()
                val key = readString()
                skipSpace()
                require(peek() == ':') { "expected a colon" }
                index++
                val value = readValue()
                members[key] = value
                skipSpace()
                when (peek()) {
                    ',' -> index++
                    '}' -> { index++; break }
                    else -> throw IllegalArgumentException("expected , or }")
                }
            }
            val sorted = members.keys.sorted()
            val out = StringBuilder("{")
            sorted.forEachIndexed { position, key ->
                if (position > 0) out.append(',')
                out.append(quote(key)).append(':').append(members[key])
            }
            return out.append('}').toString()
        }

        private fun readArray(): String {
            index++ // [
            skipSpace()
            if (peek() == ']') {
                index++
                return "[]"
            }
            val out = StringBuilder("[")
            var position = 0
            while (true) {
                if (position > 0) out.append(',')
                out.append(readValue())
                position++
                skipSpace()
                when (peek()) {
                    ',' -> index++
                    ']' -> { index++; break }
                    else -> throw IllegalArgumentException("expected , or ]")
                }
            }
            return out.append(']').toString()
        }

        /** A JSON string, decoded and then written back in one fixed escaping. */
        private fun readString(): String {
            require(peek() == '"') { "expected a string" }
            index++
            val decoded = StringBuilder()
            while (true) {
                require(index < text.length) { "unterminated string" }
                when (val c = text[index++]) {
                    '"' -> return decoded.toString()
                    '\\' -> {
                        require(index < text.length) { "unterminated escape" }
                        when (val escape = text[index++]) {
                            '"' -> decoded.append('"')
                            '\\' -> decoded.append('\\')
                            '/' -> decoded.append('/')
                            'b' -> decoded.append('\b')
                            'f' -> decoded.append('\u000C')
                            'n' -> decoded.append('\n')
                            'r' -> decoded.append('\r')
                            't' -> decoded.append('\t')
                            'u' -> {
                                require(index + 4 <= text.length) { "short unicode escape" }
                                val hex = text.substring(index, index + 4)
                                index += 4
                                decoded.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("bad escape")
                        }
                    }
                    else -> decoded.append(c)
                }
            }
        }

        private fun readLiteral(): String {
            for (word in LITERALS) {
                if (text.startsWith(word, index)) {
                    index += word.length
                    return word
                }
            }
            throw IllegalArgumentException("bad literal")
        }

        private fun readNumber(): String {
            val start = index
            if (peek() == '-') index++
            while (index < text.length && (text[index].isDigit() || text[index] in ".eE+-")) index++
            require(index > start) { "bad number" }
            return text.substring(start, index)
        }

        private fun peek(): Char = if (index < text.length) text[index] else '\u0000'

        private fun skipSpace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }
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

    private val LITERALS = listOf("true", "false", "null")
}
