package com.omniroute.android.loop

/**
 * JSON, read into a value, in stdlib Kotlin.
 *
 * **Why this exists at all, when the platform ships `org.json`.** buddy parses JSON with `org.json`, which is part of
 * the Android framework and costs nothing to use - on a device. It does not exist in a JVM unit test, so every parser
 * written on top of it is code no test can reach, and the parsers that matter here are exactly the ones that must be
 * right: a CLI's stream lines, a provider's delta frames, and the arguments a model asks a tool to run. The other
 * option, kotlinx-serialization, needs its own compiler plugin, which this project does not have and should not grow
 * for this.
 *
 * So the reader is ours, it is small, and it is tested. It is strict about structure and lenient about nothing: a
 * document that does not parse is `null`, and the caller decides whether that is a dropped line or a failure. It does
 * not pretend to be a full JSON library - it has no writer for arbitrary values, no streaming, no schema - because
 * nothing in the loop needs those.
 *
 * Numbers keep their source text in [JsonValue.Num.raw]: the loop compares arguments for identity, and `1.50` and `1.5`
 * are the same number but rewriting one is a chance to change a value a model meant.
 */
sealed interface JsonValue {

    data class Obj(val members: Map<String, JsonValue>) : JsonValue

    data class Arr(val items: List<JsonValue>) : JsonValue

    data class Str(val value: String) : JsonValue

    /** A number, kept as the text it arrived as. */
    data class Num(val raw: String) : JsonValue {
        val asDouble: Double? get() = raw.toDoubleOrNull()
        val asInt: Int? get() = raw.toDoubleOrNull()?.toInt()
    }

    data class Bool(val value: Boolean) : JsonValue

    data object Null : JsonValue
}

/** The member [key] of an object, or null when this is not an object or has no such member. */
operator fun JsonValue?.get(key: String): JsonValue? = (this as? JsonValue.Obj)?.members?.get(key)

/** The text of a string member, or null. A number or a boolean is not quietly turned into text. */
fun JsonValue?.str(key: String): String? = (this[key] as? JsonValue.Str)?.value

fun JsonValue?.int(key: String): Int? = (this[key] as? JsonValue.Num)?.asInt

fun JsonValue?.double(key: String): Double? = (this[key] as? JsonValue.Num)?.asDouble

fun JsonValue?.bool(key: String): Boolean? = (this[key] as? JsonValue.Bool)?.value

fun JsonValue?.array(key: String): List<JsonValue> = (this[key] as? JsonValue.Arr)?.items.orEmpty()

/** The text of a string, or null: the shape of a stream line that turned out to be a bare string. */
val JsonValue?.text: String? get() = (this as? JsonValue.Str)?.value

/**
 * The reader.
 *
 * Recursive descent over the text, one pass, no allocation beyond the value it builds. Every method that can fail
 * throws [IllegalArgumentException], and [parse] is the only place that catches: callers get a value or null.
 */
object Json {

    /** The value [text] holds, or null when it is not one well-formed JSON document. */
    fun parse(text: String): JsonValue? = runCatching { Parser(text).readDocument() }.getOrNull()

    private class Parser(private val text: String) {

        private var index = 0

        fun readDocument(): JsonValue {
            val value = readValue()
            skipSpace()
            require(index == text.length) { "trailing text at $index" }
            return value
        }

        private fun readValue(): JsonValue {
            skipSpace()
            require(index < text.length) { "unexpected end" }
            return when (val c = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> JsonValue.Str(readString())
                't' -> literal("true", JsonValue.Bool(true))
                'f' -> literal("false", JsonValue.Bool(false))
                'n' -> literal("null", JsonValue.Null)
                else -> if (c == '-' || c.isDigit()) readNumber() else fail("a value")
            }
        }

        private fun readObject(): JsonValue {
            index++ // {
            skipSpace()
            val members = LinkedHashMap<String, JsonValue>()
            if (peek() == '}') {
                index++
                return JsonValue.Obj(members)
            }
            while (true) {
                skipSpace()
                val key = readString()
                skipSpace()
                require(peek() == ':') { "expected a colon at $index" }
                index++
                members[key] = readValue()
                skipSpace()
                when (peek()) {
                    ',' -> index++
                    '}' -> { index++; return JsonValue.Obj(members) }
                    else -> fail("a comma or a closing brace")
                }
            }
        }

        private fun readArray(): JsonValue {
            index++ // [
            skipSpace()
            val items = ArrayList<JsonValue>()
            if (peek() == ']') {
                index++
                return JsonValue.Arr(items)
            }
            while (true) {
                items.add(readValue())
                skipSpace()
                when (peek()) {
                    ',' -> index++
                    ']' -> { index++; return JsonValue.Arr(items) }
                    else -> fail("a comma or a closing bracket")
                }
            }
        }

        private fun readString(): String {
            require(peek() == '"') { "expected a string at $index" }
            index++
            val out = StringBuilder()
            while (true) {
                require(index < text.length) { "unterminated string" }
                when (val c = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(index < text.length) { "unterminated escape" }
                        when (val escape = text[index++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                require(index + 4 <= text.length) { "short unicode escape" }
                                out.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> fail("a valid escape")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun readNumber(): JsonValue {
            val start = index
            if (peek() == '-') index++
            while (index < text.length && (text[index].isDigit() || text[index] in ".eE+-")) index++
            require(index > start) { "a number at $start" }
            return JsonValue.Num(text.substring(start, index))
        }

        private fun literal(word: String, value: JsonValue): JsonValue {
            require(text.startsWith(word, index)) { "expected $word at $index" }
            index += word.length
            return value
        }

        private fun peek(): Char = if (index < text.length) text[index] else '\u0000'

        private fun skipSpace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun fail(what: String): Nothing = throw IllegalArgumentException("expected $what at $index")
    }
}
