package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reader the loop parses with, on the shapes a provider, a CLI and a model actually send. */
class JsonTest {

    @Test
    fun anObjectReadsBackWithItsMembers() {
        val value = Json.parse("""{"type":"text","count":3,"ok":true}""")

        assertEquals("text", value.str("type"))
        assertEquals(3, value.int("count"))
        assertEquals(true, value.bool("ok"))
    }

    @Test
    fun aNumberKeepsTheTextItArrivedAs() {
        val value = Json.parse("""{"n":1.50}""")

        assertEquals("1.50", (value["n"] as JsonValue.Num).raw)
        assertEquals(1.5, value.double("n")!!, 0.0001)
    }

    @Test
    fun nestingReadsAllTheWayDown() {
        val value = Json.parse("""{"message":{"content":[{"type":"text","text":"hi"}]}}""")

        val blocks = value.array("message").ifEmpty { value["message"].array("content") }
        assertEquals(1, blocks.size)
        assertEquals("hi", blocks.first().str("text"))
    }

    @Test
    fun escapesAndUnicodeAreDecoded() {
        val value = Json.parse("""{"a":"x\"y\nz\u0041","b":"\u00e9"}""")

        assertEquals("x\"y\nzA", value.str("a"))
        assertEquals("\u00e9", value.str("b"))
    }

    @Test
    fun aBareStringIsReadableAsText() {
        assertEquals("plain", Json.parse("\"plain\"").text)
        assertNull(Json.parse("{}").text)
    }

    @Test
    fun nullAndBooleansAreTheirOwnValues() {
        val value = Json.parse("""{"a":null,"b":false}""")

        assertEquals(JsonValue.Null, value["a"])
        assertEquals(false, value.bool("b"))
    }

    @Test
    fun aDuplicateKeyCollapsesToTheLastValue() {
        assertEquals(2, Json.parse("""{"a":1,"a":2}""").int("a"))
    }

    @Test
    fun emptyContainersParse() {
        assertEquals(0, Json.parse("{}")!!.let { (it as JsonValue.Obj).members.size })
        assertEquals(0, Json.parse("[]")!!.let { (it as JsonValue.Arr).items.size })
    }

    @Test
    fun aDocumentThatIsNotJsonIsNullRatherThanAnException() {
        // Every caller in the loop drops a line it cannot read: a CLI's progress spinner, a provider's keep-alive.
        assertNull(Json.parse("Compiling…"))
        assertNull(Json.parse("""{"a":1} trailing"""))
        assertNull(Json.parse("""{"a":}"""))
        assertNull(Json.parse("""{"a":"unterminated}"""))
        assertNull(Json.parse(""))
        assertNull(Json.parse("{'a':1}"))
    }

    @Test
    fun aMissingMemberIsNullRatherThanAWrongShape() {
        val value = Json.parse("""{"a":"text","n":1}""")

        assertNull(value.str("n"))     // a number is not quietly turned into text
        assertNull(value.int("a"))
        assertNull(value.str("absent"))
        assertTrue(value.array("absent").isEmpty())
    }

    @Test
    fun anArrayOfObjectsKeepsItsOrder() {
        val items = Json.parse("""[{"i":1},{"i":2},{"i":3}]""")

        assertEquals(listOf(1, 2, 3), (items as JsonValue.Arr).items.map { it.int("i") })
    }
}
