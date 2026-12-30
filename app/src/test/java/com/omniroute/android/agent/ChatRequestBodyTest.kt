package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.TurnMessage
import com.omniroute.android.loop.get
import com.omniroute.android.loop.array
import com.omniroute.android.loop.bool
import com.omniroute.android.loop.int
import com.omniroute.android.loop.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The request body, built rather than concatenated. */
class ChatRequestBodyTest {

    private val messages = listOf(
        TurnMessage("user", "hello"),
        TurnMessage("assistant", "hi"),
        TurnMessage("tool", """read_file: {"path":"a.txt"}""")
    )

    @Test
    fun theBodyCarriesTheModelAndTheConversationInOrder() {
        val body = ChatRequestBody.of(ChatRequest(model = "gpt-4o", messages = messages))
        val parsed = Json.parse(body)!!

        assertEquals("gpt-4o", parsed.str("model"))
        assertEquals(true, parsed.bool("stream"))
        assertEquals(
            listOf("user", "assistant", "tool"),
            parsed.array("messages").map { it.str("role") }
        )
        assertEquals("hello", parsed.array("messages").first().str("content"))
    }

    @Test
    fun aMessageWithQuotesAndNewlinesSurvives() {
        val text = "here: \"quoted\"\nand a new line\nand {a brace}"

        val body = ChatRequestBody.of(ChatRequest(model = "m", messages = listOf(TurnMessage("user", text))))

        assertEquals(text, Json.parse(body)!!.array("messages").first().str("content"))
    }

    @Test
    fun toolsArePassedThroughAsTheToolLayerRenderedThem() {
        val tools = """[{"type":"function","function":{"name":"read_file"}}]"""

        val body = ChatRequestBody.of(ChatRequest(model = "m", messages = messages, toolsJson = tools))

        assertEquals("read_file", Json.parse(body)!!.array("tools").first()["function"].str("name"))
    }

    @Test
    fun aRoundWithNoToolsSendsNoToolsField() {
        val body = ChatRequestBody.of(ChatRequest(model = "m", messages = messages))

        assertNull(Json.parse(body)!!["tools"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun aToolsArrayThatDoesNotParseFailsInsteadOfBeingSkipped() {
        // Sending the request without its tools would get a plausible answer that ignored the instruction.
        ChatRequestBody.of(ChatRequest(model = "m", messages = messages, toolsJson = "[not json"))
    }

    @Test
    fun samplingSettingsAppearOnlyWhenTheyAreSet() {
        val plain = Json.parse(ChatRequestBody.of(ChatRequest(model = "m", messages = messages)))!!
        assertNull(plain["temperature"])
        assertNull(plain["max_tokens"])

        val tuned = Json.parse(
            ChatRequestBody.of(ChatRequest(model = "m", messages = messages, temperature = 0.2, maxOutputTokens = 512))
        )!!
        assertEquals(0.2, tuned["temperature"]!!.let { (it as com.omniroute.android.loop.JsonValue.Num).asDouble }!!, 0.0001)
        assertEquals(512, tuned.int("max_tokens"))
    }

    @Test
    fun aNonStreamingRequestSaysSo() {
        val body = ChatRequestBody.of(ChatRequest(model = "m", messages = messages, stream = false))

        assertEquals(false, Json.parse(body)!!.bool("stream"))
        assertTrue(body.startsWith("{"))
    }
}
