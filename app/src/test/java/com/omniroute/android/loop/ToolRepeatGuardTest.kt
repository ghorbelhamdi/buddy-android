package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A model stuck on the same call, and what the turn does about it. */
class ToolRepeatGuardTest {

    private val guard = ToolRepeatGuard()

    private fun call(name: String = "read_file", args: String = """{"path":"a.txt"}""") =
        listOf(ToolCallSignature(name, args))

    @Test
    fun aNewBatchCountsOnce() {
        assertEquals(1, guard.observe(call()))
    }

    @Test
    fun theSameBatchCountsUp() {
        assertEquals(1, guard.observe(call()))
        assertEquals(2, guard.observe(call()))
        assertEquals(3, guard.observe(call()))
    }

    @Test
    fun reorderedKeysAreTheSameCall() {
        guard.observe(call(args = """{"path":"a.txt","mode":"read"}"""))

        assertEquals(2, guard.observe(call(args = """{"mode":"read","path":"a.txt"}""")))
    }

    @Test
    fun differentArgumentsAreANewCall() {
        guard.observe(call(args = """{"path":"a.txt"}"""))

        assertEquals(1, guard.observe(call(args = """{"path":"b.txt"}""")))
    }

    @Test
    fun aDifferentToolIsANewCall() {
        guard.observe(call(name = "read_file"))

        assertEquals(1, guard.observe(call(name = "write_file")))
    }

    @Test
    fun twoCallsInOneBatchAreJudgedTogether() {
        val batch = listOf(
            ToolCallSignature("read_file", """{"path":"a.txt"}"""),
            ToolCallSignature("read_file", """{"path":"b.txt"}""")
        )

        assertEquals(1, guard.observe(batch))
        assertEquals(2, guard.observe(batch))
    }

    @Test
    fun aResetForgetsTheStreak() {
        guard.observe(call())
        guard.observe(call())

        guard.reset()

        assertEquals(1, guard.observe(call()))
    }

    @Test
    fun theThresholdsAreVerdroidsAndBothSayWhatTheyMean() {
        assertEquals(3, ToolRepeatGuard.NUDGE_AT)
        assertEquals(5, ToolRepeatGuard.PAUSE_AT)
        assertTrue(ToolRepeatGuard.nudge(3, "read_file").contains("will not change"))
        assertTrue(ToolRepeatGuard.pauseNote(5, "read_file").contains("so it was stopped"))
    }
}
