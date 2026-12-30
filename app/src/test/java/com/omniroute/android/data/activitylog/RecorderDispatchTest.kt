package com.omniroute.android.data.activitylog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The mapping from a queued request to a written row, on a sink that records what it was handed.
 *
 * Each case asserts the property the recorder owns: a quiet event's id is stable across occurrences, a failure's is
 * not, and an app event carries no run.
 */
class RecorderDispatchTest {

    private class RecordingSink : ActivitySink {
        val written = ArrayList<ActivityLogRecord>()
        override fun record(record: ActivityLogRecord): Boolean {
            written += record
            return true
        }
        override fun pruneChatter(cutoffEpochMs: Long): Int = 0
        override fun pruneFailures(cutoffEpochMs: Long): Int = 0
        override fun pruneToCap(keepCount: Int): Int = 0
    }

    private val sink = RecordingSink()
    private var ids = 0
    private val dispatch = RecorderDispatch(
        ActivityRecorder(sink = sink, clock = { 1_000L }, newId = { "act-${ids++}" })
    )

    @Test
    fun aQuietRequestFoldsByIdentity() {
        val request = ActivityEventRequest.Quiet(
            kind = "tool_call",
            summary = "read a.txt",
            subject = "read_file",
            code = "ok",
            correlationId = "turn-1a2b3c4d"
        )

        dispatch(request)
        dispatch(request)

        assertEquals(2, sink.written.size)
        assertEquals(sink.written[0].id, sink.written[1].id)
        assertEquals("turn-1a2b3c4d", sink.written[0].correlationId)
        assertEquals("info", sink.written[0].severity)
    }

    @Test
    fun aFailureRequestNeverFolds() {
        val request = ActivityEventRequest.Failure(
            kind = "error",
            summary = "openai: 429",
            subject = "openai",
            code = "http_429",
            correlationId = "turn-1a2b3c4d"
        )

        dispatch(request)
        dispatch(request)

        assertNotEquals(sink.written[0].id, sink.written[1].id)
        assertEquals("error", sink.written[0].severity)
        assertEquals("turn-1a2b3c4d", sink.written[1].correlationId)
    }

    @Test
    fun anAppRequestCarriesNoRunEvenWhenOneIsInTheAir() {
        dispatch(ActivityEventRequest.App(summary = "the log opened", code = "opened"))

        assertNull(sink.written.single().correlationId)
        assertEquals("app", sink.written.single().kind)
    }

    @Test
    fun theSummaryIsTheOneTheRequestCarried() {
        dispatch(ActivityEventRequest.Quiet(kind = "model_call", summary = "answered in 2 rounds", correlationId = "turn-1"))

        assertEquals("answered in 2 rounds", sink.written.single().summary)
        assertTrue(sink.written.single().atEpochMs == 1_000L)
    }
}
