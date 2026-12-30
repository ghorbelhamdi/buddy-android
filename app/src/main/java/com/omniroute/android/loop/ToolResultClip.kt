package com.omniroute.android.loop

/**
 * Keeps a tool result inside a character budget before it goes back into the running turn.
 *
 * This is the in-run half of context management, and a different job from the conversation fold: the fold replaces
 * finished messages the person can still open, while this only trims what a *running* turn carries forward. Without
 * it a twenty-step run that reads two large files sends the same bytes back to the provider on every round, and the
 * request grows until it is refused.
 *
 * The shape is buddy's clip of the same name: keep the head and the tail, drop the middle, and say in the text what
 * was dropped and what to do instead. A head-only cut loses the end of a log, which is usually the part that
 * matters; a tail-only cut loses the file's opening, which is where the signature is.
 */
object ToolResultClip {

    /** Roughly 1.5k tokens of result per call. Two of these plus the conversation still fits a small model. */
    const val DEFAULT_BUDGET = 6000

    /** The share of the room the head keeps; the tail gets the rest. */
    const val HEAD_SHARE = 0.6

    fun clip(text: String, budget: Int = DEFAULT_BUDGET): String {
        if (budget <= 0 || text.length <= budget) return text
        val marker = marker(text.length, budget)
        // The marker is part of the budget: a clip that overshoots it is not a clip.
        val room = budget - marker.length
        // A budget too small to hold the marker gets the marker alone: a silent cut is worse than a long notice.
        if (room <= 0) return marker
        val head = (room * HEAD_SHARE).toInt()
        val tail = room - head
        return text.take(head) + marker + text.takeLast(tail)
    }

    /**
     * Says what was dropped and what to do about it. The instruction is the point: a model told only that text was
     * removed asks for the same thing again, which is the repeat loop the turn already guards against, arriving by
     * another road.
     */
    fun marker(total: Int, budget: Int): String {
        val dropped = total - budget
        return "\n\n[... $dropped of $total characters omitted to fit this turn. " +
            "Ask for a narrower range, a different offset, or search inside the result instead of reading it whole.]\n\n"
    }
}
