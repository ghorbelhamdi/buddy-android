package com.omniroute.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fragments in, whole calls out - and the ways a stream makes that hard. */
class ToolCallAccumulatorTest {

    private val accumulator = ToolCallAccumulator()

    @Test
    fun aCallThatArrivesInOnePieceComesBackWhole() {
        accumulator.add(
            StreamEvent.ToolCall(index = 0, id = "call_1", name = "read_file", argumentsFragment = """{"path":"a.txt"}""")
        )

        val calls = accumulator.finish()

        assertEquals(1, calls.size)
        assertEquals("read_file", calls[0].name)
        assertEquals("call_1", calls[0].id)
        assertEquals("""{"path":"a.txt"}""", calls[0].argumentsJson)
        assertTrue(calls[0].argumentsValid)
    }

    @Test
    fun argumentsSplitAcrossFragmentsAreJoined() {
        listOf("""{"pa""", """th":"a""", """.txt"}""").forEach { piece ->
            accumulator.add(StreamEvent.ToolCall(index = 0, name = "read_file", argumentsFragment = piece))
        }

        val call = accumulator.finish().single()

        assertEquals("""{"path":"a.txt"}""", call.argumentsJson)
        assertTrue(call.argumentsValid)
    }

    @Test
    fun twoCallsInterleavedStayApart() {
        accumulator.add(StreamEvent.ToolCall(index = 0, id = "a", name = "read_file", argumentsFragment = """{"path":"""))
        accumulator.add(StreamEvent.ToolCall(index = 1, id = "b", name = "write_file", argumentsFragment = """{"path":"""))
        accumulator.add(StreamEvent.ToolCall(index = 0, argumentsFragment = """"a.txt"}"""))
        accumulator.add(StreamEvent.ToolCall(index = 1, argumentsFragment = """"b.txt"}"""))

        val calls = accumulator.finish()

        assertEquals(listOf("read_file", "write_file"), calls.map { it.name })
        assertEquals("""{"path":"a.txt"}""", calls[0].argumentsJson)
        assertEquals("""{"path":"b.txt"}""", calls[1].argumentsJson)
    }

    @Test
    fun aLaterFragmentWithoutANameKeepsTheNameFromTheFirst() {
        accumulator.add(StreamEvent.ToolCall(index = 0, id = "call_1", name = "shell", argumentsFragment = "{"))
        accumulator.add(StreamEvent.ToolCall(index = 0, argumentsFragment = "}"))

        assertEquals("shell", accumulator.finish().single().name)
    }

    @Test
    fun aFragmentWithNoIndexAttachesToTheCallInProgress() {
        accumulator.add(StreamEvent.ToolCall(index = null, name = "shell", argumentsFragment = """{"cmd":"""))
        accumulator.add(StreamEvent.ToolCall(index = null, argumentsFragment = """"ls"}"""))

        val call = accumulator.finish().single()

        assertEquals("shell", call.name)
        assertEquals("""{"cmd":"ls"}""", call.argumentsJson)
    }

    @Test
    fun aCallWithNoArgumentsBecomesAnEmptyObject() {
        accumulator.add(StreamEvent.ToolCall(index = 0, name = "list_tools"))

        val call = accumulator.finish().single()

        assertEquals("{}", call.argumentsJson)
        assertTrue(call.argumentsValid)
    }

    @Test
    fun aCallWhoseArgumentsNeverBecameValidJsonIsReportedAsUnusable() {
        // The call is still reported - both the person and the model need to know it was asked for - but nothing may
        // run it on a guess.
        accumulator.add(StreamEvent.ToolCall(index = 0, name = "shell", argumentsFragment = """{"cmd":"ls"""))

        val call = accumulator.finish().single()

        assertFalse(call.argumentsValid)
    }

    @Test
    fun argumentsThatAreValidJsonButNotAnObjectAreUnusable() {
        accumulator.add(StreamEvent.ToolCall(index = 0, name = "shell", argumentsFragment = """["ls"]"""))

        assertFalse(accumulator.finish().single().argumentsValid)
    }

    @Test
    fun aCallWithNoNameIsDropped() {
        accumulator.add(StreamEvent.ToolCall(index = 0, argumentsFragment = """{"path":"a.txt"}"""))

        assertTrue(accumulator.finish().isEmpty())
    }

    @Test
    fun theAccumulatorIsEmptyAgainAfterItFinishes() {
        accumulator.add(StreamEvent.ToolCall(index = 0, name = "shell", argumentsFragment = "{}"))
        assertFalse(accumulator.isEmpty)

        accumulator.finish()

        assertTrue(accumulator.isEmpty)
        assertTrue(accumulator.finish().isEmpty())
    }

    @Test
    fun callsComeBackInTheOrderTheModelAskedForThem() {
        accumulator.add(StreamEvent.ToolCall(index = 2, name = "third", argumentsFragment = "{}"))
        accumulator.add(StreamEvent.ToolCall(index = 0, name = "first", argumentsFragment = "{}"))
        accumulator.add(StreamEvent.ToolCall(index = 1, name = "second", argumentsFragment = "{}"))

        assertEquals(listOf("first", "second", "third"), accumulator.finish().map { it.name })
    }
}
