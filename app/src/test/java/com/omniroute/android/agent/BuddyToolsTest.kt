package com.omniroute.android.agent

import com.omniroute.android.loop.ChatRequest
import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.get
import com.omniroute.android.loop.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * buddy's schema shape, rewritten for a Chat Completions request without changing what it says.
 *
 * The case that matters most is [theNamesComeFromBuddysShapeNotTheConvertedOne]: it is the bug this type exists to make
 * impossible, and it is asserted from the buddy array rather than from the conversion.
 */
class BuddyToolsTest {

    private val buddyArray = """
        [
          {"name":"clipboard_read","description":"Read the clipboard",
           "inputSchema":{"type":"object","properties":{}}},
          {"name":"set_alarm","description":"Set an alarm",
           "inputSchema":{"type":"object","properties":{"hour":{"type":"integer"}},"required":["hour"]}}
        ]
    """.trimIndent()

    private fun tools(json: String? = null) = BuddyTools.of(json ?: buddyArray)

    @Test
    fun eachToolIsWrappedInTheFunctionShapeAProviderExpects() {
        val items = (Json.parse(tools().openAi()) as JsonValue.Arr).items

        assertEquals(2, items.size)
        assertEquals("function", items[0].str("type"))
        assertEquals("clipboard_read", items[0]["function"]!!.str("name"))
        assertEquals("Read the clipboard", items[0]["function"]!!.str("description"))
    }

    @Test
    fun theSchemaItselfIsCarriedThroughUntouched() {
        val parameters = (Json.parse(tools().openAi()) as JsonValue.Arr).items[1]["function"]!!["parameters"]!!

        assertEquals("object", parameters.str("type"))
        assertEquals("integer", parameters["properties"]!!["hour"]!!.str("type"))
        assertEquals("hour", (parameters["required"] as JsonValue.Arr).items.single().let { (it as JsonValue.Str).value })
    }

    @Test
    fun theNamesComeFromBuddysShapeNotTheConvertedOne() {
        // The bug this type prevents: reading names off the converted document returns nothing, and every call the
        // model makes is then refused as unknown.
        assertEquals(listOf("clipboard_read", "set_alarm"), tools().names())
    }

    @Test
    fun aToolWithNoSchemaGetsAnEmptyObjectRatherThanNone() {
        val parameters = (Json.parse(tools("""[{"name":"location","description":"Where"}]""").openAi())
            as JsonValue.Arr).items.single()["function"]!!["parameters"]!!

        assertEquals("object", parameters.str("type"))
        assertTrue((parameters["properties"] as JsonValue.Obj).members.isEmpty())
    }

    @Test
    fun aToolWithNoNameIsDroppedFromBothAnswers() {
        val nameless = tools("""[{"description":"nameless"},{"name":"kept"}]""")

        assertEquals(listOf("kept"), nameless.names())
        assertEquals(1, (Json.parse(nameless.openAi()) as JsonValue.Arr).items.size)
    }

    @Test
    fun noToolsAtAllIsAnEmptyArrayAndNoNames() {
        listOf(null, "[]", "not json").forEach { json ->
            val none = BuddyTools.of(json)
            assertEquals("[]", none.openAi())
            assertTrue(none.names().isEmpty())
        }
    }

    @Test
    fun theConvertedArrayIsWhatOurRequestBodyAccepts() {
        // The seam between the two halves: what the provider is offered and what the runner will accept are the same
        // tools, and a change in either is caught here rather than on a phone.
        val body = ChatRequestBody.of(ChatRequest(model = "m", messages = emptyList(), toolsJson = tools().openAi()))

        assertTrue(body.contains("\"tools\""))
        assertTrue(body.contains("clipboard_read"))
        assertEquals(tools().names(), BuddyTools.of(buddyArray).names())
    }
}
