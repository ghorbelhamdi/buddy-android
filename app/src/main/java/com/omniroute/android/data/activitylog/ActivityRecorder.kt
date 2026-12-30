package com.omniroute.android.data.activitylog

import java.security.SecureRandom

/**
 * Everything the recorder needs from the log, so the writer can be tested without a database.
 *
 * [ActivityLogStore] is the production implementation. The interface exists for the same reason the old writer
 * had one: the recorder's rules - which id, which clip, which prune and when - are the things worth testing, and
 * they can be tested on a list.
 */
interface ActivitySink {
    fun record(record: ActivityLogRecord): Boolean
    fun pruneChatter(cutoffEpochMs: Long): Int
    fun pruneFailures(cutoffEpochMs: Long): Int
    fun pruneToCap(keepCount: Int): Int
}

/**
 * The activity log, written.
 *
 * The recorder is the piece that decides **which id** a row gets, and that decision is the whole fold:
 *
 * - **A quiet event folds by identity.** Its id comes from [ActivityKey] - kind, subject, code and the run it
 *   belongs to - so the second occurrence of the same thing in the same run bumps the row instead of adding
 *   one. The old writer compared against the newest row for the run and folded only inside a five-second
 *   window; with a stable id the window is unnecessary, and folding across the whole run is the truer
 *   statement: this turn hit the same 429 thirty-seven times.
 * - **A failure never folds.** It gets a fresh id per occurrence, because the number of failures has to stay
 *   exact. Folding two into "twice" is the one count a reader cannot afford to lose.
 *
 * Three rules are applied before the row exists, which is the order he set: the summary is flattened and
 * clipped, the payload is clipped and its cut is recorded on the row, and only then is it written. Then the
 * log prunes: the age windows on every write, the ceiling every [ActivityRules.CAP_PRUNE_EVERY] appends.
 *
 * **No queue yet, and that is a deliberate gap rather than an oversight.** The old writer put events on a
 * bounded channel so a chat turn never waited on the log. The merged app's dispatcher story belongs to the loop
 * slice, so this recorder is synchronous: one small INSERT on the caller's thread. It is written so that adding
 * the queue later changes nothing above it - every public method already returns what the write did.
 */
class ActivityRecorder(
    private val sink: ActivitySink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = ::randomRowId
) {

    private var appendsSinceCapPrune = 0

    /**
     * Writes one event.
     *
     * The id is the only decision here: a quiet event takes its identity from [ActivityKey] and folds, and
     * anything at warning or error takes a fresh id and does not. Deciding it in one place means the two entry
     * points below cannot disagree about it - a warning written through [chatter] is still a failure.
     *
     * Returns true when a new row was written, false when an existing row was bumped.
     */
    fun chatter(
        kind: String,
        summary: String,
        subject: String = "",
        code: String = "",
        severity: String = ActivityRules.SEVERITY_INFO,
        payload: String? = null,
        correlationId: String? = null
    ): Boolean {
        val id = if (ActivityRules.isFailure(severity)) {
            newId()
        } else {
            ActivityKey.of(kind, subject, code, correlationId.orEmpty())
        }
        return write(id, kind, severity, summary, payload, correlationId)
    }

    /**
     * Writes a failure: its own row, every time.
     *
     * The id is fresh because the count is the point. A failure with a run still carries its correlation id, so
     * the run's filter finds it; what it does not do is merge with the failure before it.
     */
    fun failure(
        kind: String,
        summary: String,
        subject: String = "",
        code: String = "",
        payload: String? = null,
        correlationId: String? = null
    ): Boolean = chatter(
        kind = kind,
        summary = summary,
        subject = subject,
        code = code,
        severity = ActivityRules.SEVERITY_ERROR,
        payload = payload,
        correlationId = correlationId
    )

    /** Writes an event about the app itself: no run, no subject, and the same fold rule as everything else. */
    fun app(
        summary: String,
        code: String = "",
        severity: String = ActivityRules.SEVERITY_INFO,
        payload: String? = null
    ): Boolean = chatter(
        kind = "app",
        summary = summary,
        code = code,
        severity = severity,
        payload = payload,
        correlationId = null
    )

    private fun write(
        id: String,
        kind: String,
        severity: String,
        summary: String,
        payload: String?,
        correlationId: String?
    ): Boolean {
        val at = clock()
        val (clippedPayload, truncated) = ActivityRules.clipPayload(payload)
        val written = sink.record(
            ActivityLogRecord(
                id = id,
                atEpochMs = at,
                kind = kind,
                severity = severity,
                summary = ActivityRules.clipSummary(summary),
                payload = clippedPayload,
                correlationId = correlationId,
                repeatCount = 1,
                firstAtEpochMs = at,
                payloadTruncated = truncated
            )
        )
        prune(at)
        return written
    }

    /** The age windows on every write; the ceiling every so many. Cheap statements, and both are indexed. */
    private fun prune(nowEpochMs: Long) {
        sink.pruneChatter(ActivityRules.chatterCutoffEpochMs(nowEpochMs))
        sink.pruneFailures(ActivityRules.failureCutoffEpochMs(nowEpochMs))
        appendsSinceCapPrune++
        if (ActivityRules.shouldPruneToCap(appendsSinceCapPrune)) {
            appendsSinceCapPrune = 0
            sink.pruneToCap(ActivityRules.HARD_ROW_CAP)
        }
    }

    companion object {
        private const val HEX = "0123456789abcdef"
        private val random = SecureRandom()

        /** A row id for an event that must not fold: `act-` and sixteen hex characters. */
        fun randomRowId(): String {
            val buffer = ByteArray(8)
            random.nextBytes(buffer)
            val out = StringBuilder("act-")
            for (byte in buffer) {
                val value = byte.toInt() and 0xFF
                out.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
            }
            return out.toString()
        }
    }
}
