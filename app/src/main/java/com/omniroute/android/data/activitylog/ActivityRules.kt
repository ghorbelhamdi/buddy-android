package com.omniroute.android.data.activitylog

/**
 * The rules that keep the log from becoming a problem of its own: how long a row lives, how big a row may be,
 * and what counts as a failure.
 *
 * Ported from `ActivityLogPolicy`, with the enum dropped: the merged log stores the kind and the severity as the
 * words the screen filters on, so the rules only need the words. The numbers are unchanged, and each one is a
 * decision rather than a default:
 *
 * - **A quiet row lives a week; a warning or an error lives thirty days.** The failure is the reason anyone opens
 *   this screen, and deleting it on the same clock as "tool call started" would delete the evidence first. A
 *   count-only rule would delete by volume instead, so a chatty afternoon would push out yesterday's crash.
 * - **The ceiling is a backstop**, not the main rule: it exists so a pathological install cannot fill the device.
 *   When it bites, the log says so with its own row rather than losing rows quietly.
 * - **A summary is one line and a payload is bounded.** A list row is one line; a paragraph in it is unreadable,
 *   and a page of HTML that came back as an error is cut here with the row saying it was cut.
 */
object ActivityRules {

    /** Days a quiet entry is kept. A week is long enough to report "yesterday it did this". */
    const val CHATTER_RETENTION_DAYS = 7L

    /** Days a warning or an error is kept. Four times the quiet window, because it is the evidence. */
    const val FAILURE_RETENTION_DAYS = 30L

    /** The ceiling. 20,000 rows of small JSON is a few megabytes, affordable on a phone. */
    const val HARD_ROW_CAP = 20_000

    /** How many appends may pass between ceiling prunes. The age prune runs on every write; this one does not. */
    const val CAP_PRUNE_EVERY = 256

    /** The most a single summary keeps. */
    const val MAX_SUMMARY_CHARS = 240

    /** The most a single payload keeps: a tool's arguments, a route, two streams and an exit code, with room. */
    const val MAX_PAYLOAD_CHARS = 4_000

    const val SEVERITY_INFO = "info"
    const val SEVERITY_WARNING = "warning"
    const val SEVERITY_ERROR = "error"

    /** Whether this severity is one a person opens the screen for. Failures are never folded. */
    fun isFailure(severity: String): Boolean =
        severity == SEVERITY_WARNING || severity == SEVERITY_ERROR

    /** The oldest moment a quiet row may have, at [nowMs]. */
    fun chatterCutoffEpochMs(nowMs: Long): Long = nowMs - CHATTER_RETENTION_DAYS * DAY_MS

    /** The oldest moment a failure row may have, at [nowMs]. */
    fun failureCutoffEpochMs(nowMs: Long): Long = nowMs - FAILURE_RETENTION_DAYS * DAY_MS

    /** Whether the ceiling prune is due, given how many appends happened since it last ran. */
    fun shouldPruneToCap(appendsSinceLastCapPrune: Int): Boolean =
        appendsSinceLastCapPrune >= CAP_PRUNE_EVERY

    /** A summary, flattened to one line and cut at [MAX_SUMMARY_CHARS] with a marker that says so. */
    fun clipSummary(summary: String): String {
        val flat = summary.replace('\n', ' ').replace('\r', ' ').trim()
        if (flat.length <= MAX_SUMMARY_CHARS) return flat
        return flat.take(MAX_SUMMARY_CHARS - 1).trimEnd() + "\u2026"
    }

    /**
     * A payload, cut at [MAX_PAYLOAD_CHARS], with whether it was cut.
     *
     * The flag is a column rather than a marker inside the text: a truncated JSON document is not valid JSON, and
     * a reader that tries to parse it deserves to be told by the row instead of by an exception.
     */
    fun clipPayload(payload: String?): Pair<String?, Boolean> {
        val text = payload?.takeIf { it.isNotBlank() } ?: return null to false
        if (text.length <= MAX_PAYLOAD_CHARS) return text to false
        return text.take(MAX_PAYLOAD_CHARS) to true
    }

    /** The row the log writes about itself when it lost events. Null when nothing was lost. */
    fun dropNote(dropped: Int): String? =
        if (dropped <= 0) null else "$dropped activity events were dropped: the log's buffer was full"

    private const val DAY_MS = 24L * 60L * 60L * 1000L
}
