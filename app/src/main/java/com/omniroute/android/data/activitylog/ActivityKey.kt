package com.omniroute.android.data.activitylog

import java.security.MessageDigest

/**
 * The id of an activity-log event: derived from **what happened and where**, never from when it happened.
 *
 * This class exists because of a hole in the fold. [ActivityLogStore] coalesces a repeated event into one row,
 * and it does that by id: two writes with the same id are one row with a count, two ids are two rows. So the
 * whole property - a warning that fires two hundred times stays one line - depends on the writer minting the
 * same id for the same event. A writer that used `UUID.randomUUID()` or the timestamp would pass the store's
 * test and fill the screen with duplicates in the app, which is the sort of green test that proves nothing.
 *
 * The identity is four parts, and every one is a fact about the event rather than about the moment:
 *
 * - **kind** - the event's name in the log's vocabulary: `request.failed`, `provider.cooled`, `tool.refused`.
 * - **subject** - what it happened to: a provider id, an account id, a model id, a tool name. Empty when the
 *   event is about the app itself.
 * - **code** - a stable word for the specific outcome: `http_429`, `timeout`, `missing_key`. This is the part
 *   that makes the naive shortcut wrong. Stripping the digits out of the message would fold a 401 and a 429
 *   into one row, and those are two different things a person needs to see separately.
 * - **scope** - the run the event belongs to: the turn's correlation id, or the run id for a scheduled pass.
 *   **This part is not optional in practice, and leaving it out is a defect rather than a simplification.** The
 *   store's bump keeps the row's original `correlationId`, so an id that ignored the scope would fold the same
 *   event from a later turn into an earlier turn's row, and the later turn's own filter would then show nothing
 *   while its event sat under someone else's id. Two runs are two places; the log has to keep them apart.
 *
 * Deliberately **not** in the identity: the timestamp, the message text, the payload, and the severity. Those
 * are what differ between two occurrences of one event. The consequence is worth stating: a folded event keeps
 * the summary and severity of its **first** occurrence and the payload of its **newest**, which is the honest
 * reading of "this first appeared as a warning and has happened forty times".
 *
 * **What must not use this class at all.** A failure is written with a fresh id per occurrence, because the
 * number of failures has to stay exact - folding two of them into "twice" is the one count a reader cannot
 * afford to lose. [ActivityKey] is for events that may fold; [com.omniroute.android.data.activitylog.ActivityIds]
 * mints the row ids that must not.
 *
 * The digest is SHA-256 over the four parts joined by NUL characters, in hex. A NUL cannot appear in any part as
 * a caller supplies them, so no two distinct quadruples produce the same seed; hex keeps the column readable and
 * comparable in a query.
 */
object ActivityKey {

    /** The id for one event. Same four parts, same id - across runs, restarts and app versions. */
    fun of(kind: String, subject: String = "", code: String = "", scope: String = ""): String {
        require(kind.isNotBlank()) {
            "an event needs a kind: without one every event would fold into a single row"
        }
        return hex(listOf(kind, subject, code, scope).joinToString("\u0000"))
    }

    private fun hex(seed: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            out.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
        }
        return out.toString()
    }

    private const val HEX = "0123456789abcdef"
}
