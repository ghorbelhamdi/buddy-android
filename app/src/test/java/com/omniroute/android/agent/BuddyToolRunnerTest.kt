package com.omniroute.android.agent

import com.omniroute.android.loop.ToolOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules the adapter owns, with buddy's dispatcher standing in as two lambdas. */
class BuddyToolRunnerTest {

    private val seen = ArrayList<Pair<String, String>>()

    private fun runner(
        names: Set<String> = setOf("clipboard_read", "browser_open"),
        toolsJson: String? = """[{"name":"clipboard_read"}]""",
        answer: String = """{"content":[{"type":"text","text":"copied text"}]}"""
    ) = BuddyToolRunner(toolsJson = toolsJson, names = names) { name, arguments ->
        seen += name to arguments
        answer
    }

    private fun call(name: String = "clipboard_read", arguments: String = "{}") =
        AccumulatedToolCall(index = 0, id = "c1", name = name, argumentsJson = arguments, argumentsValid = true)

    @Test
    fun aListedToolIsDispatchedWithItsArguments() = runBlocking {
        val outcome = runner().run(call(name = "browser_open", arguments = """{"url":"https://example.com"}"""))

        assertEquals(listOf("browser_open" to """{"url":"https://example.com"}"""), seen)
        assertTrue(outcome.ok)
        assertEquals("copied text", outcome.text)
    }

    @Test
    fun aToolBuddyDidNotListIsRefusedBeforeTheDispatcherSeesIt() = runBlocking {
        val outcome = runner().run(call(name = "rm_rf"))

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("no tool called rm_rf"))
        assertTrue(seen.isEmpty())
    }

    @Test
    fun aToolThatThrowsFailsTheToolAndNotTheTurn() = runBlocking {
        val exploding = BuddyToolRunner(toolsJson = null, names = setOf("clipboard_read")) { _, _ ->
            throw IllegalStateException("the clipboard is busy")
        }

        val outcome = exploding.run(call())

        assertFalse(outcome.ok)
        assertEquals("clipboard_read failed: the clipboard is busy", outcome.text)
    }

    @Test
    fun aRefusalIsAnAnswerRatherThanAFailure() = runBlocking {
        // buddy answers a policy refusal as text and the model reads it. Counting it as a failed tool would spend the
        // mistake budget on a decision that was made on purpose.
        val refusing = BuddyToolRunner(
            toolsJson = null,
            names = setOf("browser_open")
        ) { _, _ -> """{"content":[{"type":"text","text":"Not available in a notification rule's run."}]}""" }

        val outcome = refusing.run(call(name = "browser_open"))

        assertTrue(outcome.ok)
        assertTrue(outcome.text.contains("Not available"))
    }

    @Test
    fun aScreenshotComesBackNamedRatherThanBlank() = runBlocking {
        val outcome = runner(answer = """{"content":[{"type":"text","text":"Taken."},{"type":"image"}]}""").run(call())

        assertEquals("Taken.\n\n[image]", outcome.text)
    }

    @Test
    fun buddysOwnToolsArrayIsPassedThroughUntouched() {
        val tools = """[{"name":"clipboard_read","description":"Read the clipboard"}]"""

        assertEquals(tools, runner(toolsJson = tools).toolsJson())
    }

    @Test
    fun anEmptyArrayIsNoToolsRatherThanAnEmptyField() {
        assertNull(runner(toolsJson = "[]").toolsJson())
        assertNull(runner(toolsJson = "   ").toolsJson())
        assertNull(runner(toolsJson = null).toolsJson())
    }

    @Test
    fun theOutcomeNeverCarriesBuddysRawJson() = runBlocking {
        // The conversation must receive text, not a content-block document.
        val outcome = runner().run(call())

        assertEquals(ToolOutcome(true, "copied text"), outcome)
    }
}
