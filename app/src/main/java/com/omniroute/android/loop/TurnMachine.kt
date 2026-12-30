package com.omniroute.android.loop

/**
 * The transition rules for [TurnState].
 *
 * Every method answers whether it changed anything, so a caller racing another one - a stop tap landing while the
 * stream is finishing - can tell its event was too late instead of overwriting a terminal state with a stale one. The
 * rules are deliberately strict: no turn opens while one is open, and nothing finishes a turn that never started.
 *
 * **No `StateFlow`, and that is the merge's shape rather than a simplification.** The original held the state in a
 * `MutableStateFlow` because our Compose screen collected it; the merged app's screens are buddy's, built in Java
 * from `Ui.java`, and they redraw when they are told to. So the state is a plain value with one optional listener -
 * the same information, in the shape the app that owns the screen can actually use, and testable without coroutines.
 */
class TurnMachine(initial: TurnState = TurnState.Idle) {

    var current: TurnState = initial
        private set

    /** Called after every accepted transition. Set by whoever redraws; the machine never waits on it. */
    var onChange: (TurnState) -> Unit = {}

    /** Opens a turn. Refused while any turn is open, so two sends cannot share one. */
    fun begin(sessionId: String, messageId: String): Boolean {
        if (current.isBusy) return false
        move(TurnState.Preparing(sessionId, messageId))
        return true
    }

    /** The first token, or any later one: promotes Preparing to Streaming and records progress. */
    fun progress(characters: Int): Boolean {
        val next = when (val state = current) {
            is TurnState.Preparing -> TurnState.Streaming(state.sessionId, state.messageId, characters)
            is TurnState.Streaming -> state.copy(characters = characters)
            is TurnState.ExecutingTool -> TurnState.Streaming(state.sessionId, state.messageId, characters)
            else -> return false
        }
        move(next)
        return true
    }

    /** A tool call is waiting for a decision. Refused when no turn is open. */
    fun awaitApproval(toolName: String): Boolean {
        val state = current
        if (!state.isBusy) return false
        move(TurnState.AwaitingApproval(state.sessionIdOrNull.orEmpty(), state.messageIdOrNull.orEmpty(), toolName))
        return true
    }

    /** A tool started running. Refused when no turn is open. */
    fun executing(toolName: String): Boolean {
        val state = current
        if (!state.isBusy) return false
        move(TurnState.ExecutingTool(state.sessionIdOrNull.orEmpty(), state.messageIdOrNull.orEmpty(), toolName))
        return true
    }

    /** Ends an open turn with a status word. Refused when no turn is open. */
    fun finish(status: String): Boolean {
        val state = current
        if (!state.isBusy) return false
        move(
            TurnState.Finished(
                sessionId = state.sessionIdOrNull.orEmpty(),
                messageId = state.messageIdOrNull.orEmpty(),
                status = status
            )
        )
        return true
    }

    /** Ends an open turn that never produced a reply row. */
    fun fail(reason: String): Boolean {
        val state = current
        if (!state.isBusy) return false
        move(TurnState.Failed(state.sessionIdOrNull.orEmpty(), state.messageIdOrNull, reason))
        return true
    }

    fun reset() {
        move(TurnState.Idle)
    }

    private fun move(next: TurnState) {
        current = next
        onChange(next)
    }
}
