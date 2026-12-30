package com.omniroute.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Chunks in, whole lines out - including the split in the middle of a word. */
class LineSplitterTest {

    @Test
    fun aWholeLineComesBackAtOnce() {
        assertEquals(listOf("data: {\"a\":1}"), LineSplitter().feed("data: {\"a\":1}\n"))
    }

    @Test
    fun aLineSplitAcrossChunksIsJoined() {
        val splitter = LineSplitter()

        assertEquals(emptyList<String>(), splitter.feed("data: {\"a\""))
        assertEquals(emptyList<String>(), splitter.feed(":1}"))
        assertEquals(listOf("data: {\"a\":1}"), splitter.feed("\n"))
    }

    @Test
    fun severalLinesInOneChunkAllComeBack() {
        assertEquals(
            listOf("one", "two", "three"),
            LineSplitter().feed("one\ntwo\nthree\n")
        )
    }

    @Test
    fun aCarriageReturnBeforeTheNewlineIsNotPartOfTheLine() {
        assertEquals(listOf("data: x"), LineSplitter().feed("data: x\r\n"))
    }

    @Test
    fun aBlankLineIsALineBecauseTheFramingSaysSo() {
        // SSE frames are separated by a blank line; the reader above drops it, but the splitter must not swallow the
        // boundary or two frames become one.
        assertEquals(listOf("a", "", "b"), LineSplitter().feed("a\n\nb\n"))
    }

    @Test
    fun theTailIsFlushedWhenTheStreamEndedWithoutANewline() {
        val splitter = LineSplitter()
        splitter.feed("data: {\"a\":1}\ndata: {\"b\"")

        assertEquals("data: {\"b\"", splitter.flush())
        assertNull(splitter.flush())
    }

    @Test
    fun aStreamCutOffRightAfterANewlineHasNoTail() {
        val splitter = LineSplitter()
        splitter.feed("done\n")

        assertNull(splitter.flush())
    }

    @Test
    fun everySplitPointGivesTheSameLines() {
        // The bug this class exists to prevent only shows up on a slow connection, so every split is tried here.
        val text = "data: {\"a\":1}\ndata: {\"b\":2}\r\ndata: [DONE]\n"
        val expected = listOf("data: {\"a\":1}", "data: {\"b\":2}", "data: [DONE]")

        for (split in 0..text.length) {
            val splitter = LineSplitter()
            val lines = ArrayList<String>()
            lines += splitter.feed(text.substring(0, split))
            lines += splitter.feed(text.substring(split))
            splitter.flush()?.let { lines += it }
            assertEquals("split at $split", expected, lines)
        }
    }
}
