package com.omniroute.android.loop

/**
 * What a turn is doing right now, as one value.
 *
 * The chat used to infer this from two booleans and a string, which is why the same condition was written out at
 * four call sites. The loop needs a single state it can trust: a tool call is only allowed while a turn is open, and
 * an approval is only meaningful between a call and its execution.
 *
 * Operit models the same thing as `InputProcessingState`; the states here are the subset a chat over a router needs,
 * and the plan and subtask ones stay out until there is a plan to run.
 *
 * The two convenience properties are named `sessionIdOrNull` / `messageIdOrNull` on purpose: several states carry a
 * non-null `sessionId` of their own, and a same-named nullable property on the interface would be an accidental
 * override on every one of them.
 */
sealed interface TurnState {

    data object Idle : TurnState

    /** A request is being assembled and sent; no token yet. */
    data class Preparing(val sessionId: String, val messageId: String) : TurnState

    /** Tokens are arriving. [characters] is how much of the answer exists, for the screen only. */
    data class Streaming(val sessionId: String, val messageId: String, val characters: Int = 0) : TurnState

    /** A tool call is waiting for the person's decision. */
    data class AwaitingApproval(val sessionId: String, val messageId: String, val toolName: String) : TurnState

    /** A tool is running. */
    data class ExecutingTool(val sessionId: String, val messageId: String, val toolName: String) : TurnState

    /** The turn is over. [status] is a message-status word the chat stores. */
    data class Finished(val sessionId: String, val messageId: String, val status: String) : TurnState

    /** The turn ended without a reply row of its own. [messageId] is null when it never got that far. */
    data class Failed(val sessionId: String, val messageId: String?, val reason: String) : TurnState

    /** True while a turn is open: the screen shows a stop control and a send is refused. */
    val isBusy: Boolean
        get() = this is Preparing || this is Streaming || this is AwaitingApproval || this is ExecutingTool

    val sessionIdOrNull: String?
        get() = when (this) {
            Idle -> null
            is Preparing -> sessionId
            is Streaming -> sessionId
            is AwaitingApproval -> sessionId
            is ExecutingTool -> sessionId
            is Finished -> sessionId
            is Failed -> sessionId
        }

    val messageIdOrNull: String?
        get() = when (this) {
            Idle -> null
            is Preparing -> messageId
            is Streaming -> messageId
            is AwaitingApproval -> messageId
            is ExecutingTool -> messageId
            is Finished -> messageId
            is Failed -> messageId
        }
}
