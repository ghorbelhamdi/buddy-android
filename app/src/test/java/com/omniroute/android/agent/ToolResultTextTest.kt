package com.omniroute.android.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** A tool's answer, read out of the shape its dispatcher uses. */
class ToolResultTextTest {

    @Test
    fun oneTextBlockIsTheAnswer() {
        assertEquals(
            "Contents of a.txt",
            ToolResultText.of("""{"content":[{"type":"text","text":"Contents of a.txt"}]}""")
        )
    }

    @Test
    fun twoBlocksAreBothKeptInOrder() {
        assertEquals(
            "Summary\n\n| a | b |",
            ToolResultText.of(
                """{"content":[{"type":"text","text":"Summary"},{"type":"text","text":"| a | b |"}]}"""
            )
        )
    }

    @Test
    fun anImageBlockIsNamedRatherThanDropped() {
        // An image cannot travel in a text conversation, and a model that is told nothing came back will say the tool
        // failed when it actually took a screenshot.
        assertEquals(
            "Taken.\n\n[image]",
            ToolResultText.of(
                """{"content":[{"type":"text","text":"Taken."},{"type":"image","data":"..."}]}"""
            )
        )
    }

    @Test
    fun aBareStringAnswerIsTheAnswer() {
        assertEquals("done", ToolResultText.of("\"done\""))
    }

    @Test
    fun anObjectWithATextMemberIsTheAnswer() {
        assertEquals("done", ToolResultText.of("""{"text":"done"}"""))
    }

    @Test
    fun somethingThatIsNotJsonAtAllIsKeptAsItsWords() {
        assertEquals("Compiling…", ToolResultText.of("Compiling…"))
    }

    @Test
    fun anEmptyContentArrayDoesNotBecomeAnEmptyAnswer() {
        // A dispatcher that answered with an empty list still sent something; echoing the shape is more honest than
        // reporting a blank result the model cannot act on.
        assertEquals("""{"content":[]}""", ToolResultText.of("""{"content":[]}"""))
    }
}
