package com.omniroute.android.data.activitylog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recorder's rules, on a sink that records what it was handed.
 *
 * The store's own test proves the SQL and the fold; this one proves the decisions that make the fold fire or
 * not - which id an event gets, what is clipped before the row exists, and when the log prunes. Those are the
 * parts a rewrite gets wrong quietly: a wrong id looks fine until the screen is full of duplicates.
 */
class ActivityRecorderTest {

    private class RecordingSink : ActivitySink {
        val written = ArrayList<ActivityLogRecord>()
        val prunes = ArrayList<String>()

        override fun record(record: ActivityLogRecord): Boolean {
            written += record
            return true
        }

        override fun pruneChatter(cutoffEpochMs: Long): Int {
            prunes += "chatter:$cutoffEpochMs"
            return 0
        }

        override fun pruneFailures(cutoffEpochMs: Long): Int {
            prunes += "failures:$cutoffEpochMs"
            return 0
        }

        override fun pruneToCap(keepCount: Int): Int {
            prunes += "cap:$keepCount"
            return 0
        }
    }

    private val now = 1_000_000_000_000L
    private val sink = RecordingSink()
    private var nextId = 0
    private val recorder = ActivityRecorder(
        sink = sink,
        clock = { now },
        newId = { "act-fixed-${nextId++}" }
    )

    @Test
    fun aRepeatedQuietEventCarriesTheSameIdTwice() {
        val first = recorder.chatter(
            kind = "tool_call",
            summary = "web_fetch: example.com",
            subject = "web_fetch",
            code = "ok",
            correlationId = "turn-1a2b3c4d"
        )
        val second = recorder.chatter(
            kind = "tool_call",
            summary = "web_fetch: example.com",
            subject = "web_fetch",
            code = "ok",
            correlationId = "turn-1a2b3c4d"
        )

        assertTrue(first)
        assertTrue(second)
        assertEquals(2, sink.written.size)
        assertEquals(sink.written[0].id, sink.written[1].id)
    }

    @Test
    fun twoRunsDoNotShareAnId() {
        recorder.chatter(kind = "tool_call", summary = "fetch", subject = "web_fetch", correlationId = "turn-1a2b3c4d")
        recorder.chatter(kind = "tool_call", summary = "fetch", subject = "web_fetch", correlationId = "turn-9f8e7d6c")

        assertNotEquals(sink.written[0].id, sink.written[1].id)
    }

    @Test
    fun aFailureGetsItsOwnIdEveryTime() {
        recorder.failure(kind = "error", summary = "openai: 429", subject = "openai", code = "http_429", correlationId = "turn-1a2b3c4d")
        recorder.failure(kind = "error", summary = "openai: 429", subject = "openai", code = "http_429", correlationId = "turn-1a2b3c4d")

        assertEquals(2, sink.written.size)
        assertNotEquals(sink.written[0].id, sink.written[1].id)
        assertEquals(ActivityRules.SEVERITY_ERROR, sink.written[0].severity)
        // The run is still recorded, so the turn's filter finds both even though they are separate rows.
        assertEquals("turn-1a2b3c4d", sink.written[1].correlationId)
    }

    @Test
    fun aWarningDoesNotFoldEvenWhenItArrivesThroughTheQuietPath() {
        // The rule is about severity, not about which method was called: a warning is a failure, and the number of
        // failures has to stay exact whichever door it came through.
        recorder.chatter(kind = "approval", summary = "shell: ls", severity = ActivityRules.SEVERITY_WARNING, correlationId = "turn-1")
        recorder.chatter(kind = "approval", summary = "shell: ls", severity = ActivityRules.SEVERITY_WARNING, correlationId = "turn-1")

        assertNotEquals(sink.written[0].id, sink.written[1].id)
    }

    @Test
    fun theSummaryIsOneLineAndBoundedBeforeTheRowExists() {
        val long = ("line one\nline two\r\n" + "x".repeat(400))

        recorder.chatter(kind = "tool_result", summary = long, correlationId = "turn-1")

        val stored = sink.written.single().summary
        assertFalse("a summary must not carry a newline", stored.contains('\n'))
        assertFalse(stored.contains('\r'))
        assertEquals(ActivityRules.MAX_SUMMARY_CHARS, stored.length)
        assertTrue(stored.endsWith("\u2026"))
    }

    @Test
    fun aPayloadOverTheCapIsCutAndTheRowSaysSo() {
        val big = "y".repeat(ActivityRules.MAX_PAYLOAD_CHARS + 25)

        recorder.chatter(kind = "tool_result", summary = "big", payload = big, correlationId = "turn-1")

        val row = sink.written.single()
        assertEquals(ActivityRules.MAX_PAYLOAD_CHARS, row.payload!!.length)
        assertTrue(row.payloadTruncated)
    }

    @Test
    fun aBlankPayloadIsStoredAsNoPayloadAtAll() {
        recorder.chatter(kind = "tool_result", summary = "nothing", payload = "   ", correlationId = "turn-1")

        assertEquals(null, sink.written.single().payload)
        assertFalse(sink.written.single().payloadTruncated)
    }

    @Test
    fun theAgeWindowsArePrunedOnEveryWrite() {
        recorder.chatter(kind = "tool_call", summary = "one", correlationId = "turn-1")

        assertEquals(
            listOf(
                "chatter:${ActivityRules.chatterCutoffEpochMs(now)}",
                "failures:${ActivityRules.failureCutoffEpochMs(now)}"
            ),
            sink.prunes
        )
        // A quiet row lives a week and a failure thirty days: the failure cutoff is the earlier moment.
        assertTrue(ActivityRules.failureCutoffEpochMs(now) < ActivityRules.chatterCutoffEpochMs(now))
    }

    @Test
    fun theCeilingIsPrunedOnceEveryTwoHundredAndFiftySixWrites() {
        repeat(ActivityRules.CAP_PRUNE_EVERY) { index ->
            recorder.chatter(kind = "tool_call", summary = "call $index", correlationId = "turn-1")
        }

        assertEquals(1, sink.prunes.count { it.startsWith("cap:") })
        assertEquals("cap:${ActivityRules.HARD_ROW_CAP}", sink.prunes.last())
    }

    @Test
    fun aQuietEventRecordsTheMomentItHappenedAsItsFirstAndLatest() {
        recorder.chatter(kind = "tool_call", summary = "one", correlationId = "turn-1")

        val row = sink.written.single()
        assertEquals(now, row.atEpochMs)
        assertEquals(now, row.firstAtEpochMs)
        assertEquals(1L, row.repeatCount)
    }

    @Test
    fun anAppEventWithoutARunStillHasAStableId() {
        recorder.app(summary = "log opened")
        recorder.app(summary = "log opened")

        assertEquals(sink.written[0].id, sink.written[1].id)
        assertEquals(null, sink.written[0].correlationId)
    }

    @Test
    fun anAppFailureDoesNotFold() {
        recorder.app(summary = "the log dropped events", severity = ActivityRules.SEVERITY_WARNING)
        recorder.app(summary = "the log dropped events", severity = ActivityRules.SEVERITY_WARNING)

        assertNotEquals(sink.written[0].id, sink.written[1].id)
    }
}
