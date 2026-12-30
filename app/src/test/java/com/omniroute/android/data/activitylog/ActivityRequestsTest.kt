package com.omniroute.android.data.activitylog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which kind of request a loop event becomes: the decision that keeps the count of failures exact. */
class ActivityRequestsTest {

    @Test
    fun anInformationalEventIsAQuietRequest() {
        val request = ActivityRequests.of(
            kind = "tool_result",
            summary = "read_file: ok",
            code = "ok",
            severity = ActivityRules.SEVERITY_INFO,
            subject = "read_file",
            correlationId = "turn-1"
        )

        assertTrue(request is ActivityEventRequest.Quiet)
        val quiet = request as ActivityEventRequest.Quiet
        assertEquals("read_file", quiet.subject)
        assertEquals("turn-1", quiet.correlationId)
    }

    @Test
    fun aWarningIsAFailureRequestSoItDoesNotFold() {
        val request = ActivityRequests.of(
            kind = "tool_result",
            summary = "read_file: failed",
            code = "tool_failed",
            severity = ActivityRules.SEVERITY_WARNING,
            correlationId = "turn-1"
        )

        assertTrue(request is ActivityEventRequest.Failure)
    }

    @Test
    fun anErrorIsAFailureRequestToo() {
        val request = ActivityRequests.of(
            kind = "model_call",
            summary = "the provider refused the key",
            code = "stream_failed",
            severity = ActivityRules.SEVERITY_ERROR
        )

        assertTrue(request is ActivityEventRequest.Failure)
    }

    @Test
    fun thePayloadAndSubjectSurviveTheMapping() {
        val request = ActivityRequests.of(
            kind = "tool_call",
            summary = "shell: ls",
            code = "ok",
            severity = ActivityRules.SEVERITY_INFO,
            subject = "shell",
            payload = """{"cmd":"ls"}"""
        ) as ActivityEventRequest.Quiet

        assertEquals("shell", request.subject)
        assertEquals("""{"cmd":"ls"}""", request.payload)
    }
}
