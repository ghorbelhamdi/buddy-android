package com.omniroute.android.loop

/**
 * Notices a model that keeps asking for the same thing.
 *
 * A loop that repeats a call is not a loop the person can see: the cards stack up, each one looks like progress, and
 * the answer never comes. The fix has two halves and both are needed. At [NUDGE_AT] the model is told, in the
 * transcript, that the result will not change, which is often enough on its own. At [PAUSE_AT] the turn stops and says
 * so, because a model that ignored the warning will ignore it again and every further round is the person's quota
 * spent on nothing.
 *
 * Verdroid's `agent/RepeatCallGuard.kt` is the same rule (nudge at 3, pause at 5) over one signature per step. Ours is
 * over a batch of calls, and the signature canonicalises each call's arguments through [JsonCanonical], so a call whose
 * keys arrived in a different order still counts as the same call: a model that reorders its JSON is exactly as stuck
 * as one that does not.
 */
class ToolRepeatGuard {

    private var last: String? = null
    private var count = 0

    /** How many rounds in a row have asked for exactly this batch. 1 means it is new. */
    fun observe(calls: List<ToolCallSignature>): Int {
        val signature = signature(calls)
        count = if (signature == last) count + 1 else 1
        last = signature
        return count
    }

    /** Forgets the streak: a new turn is not a continuation of the last one. */
    fun reset() {
        last = null
        count = 0
    }

    companion object {

        const val NUDGE_AT = 3
        const val PAUSE_AT = 5

        /** The batch's identity: each call's name and its arguments with the keys in a fixed order. */
        fun signature(calls: List<ToolCallSignature>): String =
            calls.joinToString("|") { call -> call.name + ":" + JsonCanonical.of(call.argumentsJson) }

        /** What the model is told when it is repeating itself. */
        fun nudge(times: Int, names: String): String =
            "You have called $names with identical arguments $times times in a row; the result will not change. " +
                "Use the result you already have, try a different approach, or give your answer."

        /** What the person is told when the turn is stopped for it. */
        fun pauseNote(times: Int, names: String): String =
            "The model called $names with identical arguments $times times in a row, so it was stopped. " +
                "Continue to let it try again."
    }
}

/**
 * The two things a repeat is decided on: the tool's name, and its arguments as text.
 *
 * Deliberately narrower than the tool layer's own call type. The guard needs a name and a string, and taking a whole
 * tool call here would tie this file to the tool package for two fields - and would make the guard untestable until
 * that package compiles.
 */
data class ToolCallSignature(val name: String, val argumentsJson: String)
