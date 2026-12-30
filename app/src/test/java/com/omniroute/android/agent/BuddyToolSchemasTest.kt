package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.get
import com.omniroute.android.loop.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** buddy's schema shape, rewritten for a Chat Completions request without changing what it says. */
class BuddyToolSchemasTest {

    private val buddyArray = """
        [
          {"name":"clipboard_read","description":"Read the clipboard",
           "inputSchema":{"type":"object","properties":{}}},
          {"name":"set_alarm","description":"Set an alarm",
           "inputSchema":{"type":"object","properties":{"hour":{"type":"integer"}},"required":["hour"]}}
        ]
    """.trimIndent()

    @Test
    fun eachToolIsWrappedInTheFunctionShapeAProviderExpects() {
        val tools = (Json.parse(BuddyToolSchemas.toOpenAi(buddyArray)) as JsonValue.Arr).items

        assertEquals(2, tools.size)
        assertEquals("function", tools[0].str("type"))
        val function = tools[0]["function"]!!
        assertEquals("clipboard_read", function.str("name"))
        assertEquals("Read the clipboard", function.str("description"))
    }

    @Test
    fun theSchemaItselfIsCarriedThroughUntouched() {
        val tools = (Json.parse(BuddyToolSchemas.toOpenAi(buddyArray)) as JsonValue.Arr).items

        val parameters = tools[1]["function"]!!["parameters"]!!
        assertEquals("object", parameters.str("type"))
        assertEquals("integer", parameters["properties"]!!["hour"]!!.str("type"))
        assertEquals("hour", parameters["required"]!!.let { (it as JsonValue.Arr).items.first().let { v -> (v as JsonValue.Str).value } })
    }

    @Test
    fun aToolWithNoSchemaGetsAnEmptyObjectRatherThanNone() {
        val converted = BuddyToolSchemas.toOpenAi("""[{"name":"location","description":"Where the phone is"}]""")
        val parameters = (Json.parse(converted) as JsonValue.Arr).items.single()["function"]!!["parameters"]!!

        assertEquals("object", parameters.str("type"))
        assertTrue((parameters["properties"] as JsonValue.Obj).members.isEmpty())
    }

    @Test
    fun aToolWithNoNameIsDropped() {
        val converted = BuddyToolSchemas.toOpenAi("""[{"description":"nameless"},{"name":"kept"}]""")

        assertEquals(listOf("kept"), BuddyToolSchemas.names(converted))
    }

    @Test
    fun noToolsAtAllIsAnEmptyArray() {
        assertEquals("[]", BuddyToolSchemas.toOpenAi(null))
        assertEquals("[]", BuddyToolSchemas.toOpenAi("[]"))
        assertEquals("[]", BuddyToolSchemas.toOpenAi("not json"))
        assertTrue(BuddyToolSchemas.names(null).isEmpty())
    }

    @Test
    fun theNamesAreTheOnesTheRunnerWillAccept() {
        assertEquals(listOf("clipboard_read", "set_alarm"), BuddyToolSchemas.names(buddyArray))
    }

    @Test
    fun theConvertedArrayIsWhatOurRequestBodyAccepts() {
        // The two halves of the tool path meeting: buddy's schemas go in, and the request body embeds them as they are.
        val tools = BuddyToolSchemas.toOpenAi(buddyArray)
        val body = ChatRequestBody.of(ChatRequest(model = "m", messages = emptyList(), toolsJson = tools))

        assertTrue(body.contains("\"tools\""))
        assertTrue(body.contains("clipboard_read"))
    }
}
