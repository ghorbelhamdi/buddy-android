package com.omniroute.android.agent

import com.omniroute.android.loop.StreamEnd
import com.omniroute.android.loop.ToolRunner
import com.omniroute.android.loop.TurnBudget
import com.omniroute.android.loop.TurnLog
import com.omniroute.android.loop.TurnMachine
import com.omniroute.android.loop.TurnOutcome
import com.omniroute.android.loop.TurnPort
import com.omniroute.android.loop.TurnRequest
import com.omniroute.android.loop.TurnRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A turn dressed as the agent buddy's chat already knows how to run.
 *
 * buddy does not call a model: it starts a CLI agent, forwards the request to it, and draws the JSON lines that come
 * back through `ChatHub.onEvent`. This class puts our loop in the agent's place, so nothing in ChatHub, Sessions, the
 * chat screen, approvals or the tool layer has to change - buddy cannot tell the difference, which is the whole reason
 * the merge works.
 *
 * The split is deliberate:
 *
 * - **[BuddyPort]** translates one round as it happens: thinking as it arrives, the round's text as one finished block,
 *   the round's tool calls as finished `tool_use` blocks, and the cost.
 * - **This class** runs the turn and says how it ended, in the three words `RunEnds` knows.
 * - **The Java bridge** (in buddy's package) supplies the two calls it cannot avoid: `BuddyCore.onEvent` out and
 *   `BuddyCore.callTool` in.
 *
 * Everything decided here is testable without a phone: which events are emitted, in what order, and what each ending
 * says. That is the point of keeping the bridge to two calls.
 */
class BuddyTurnHost(
    private val session: String,
    private val run: String,
    private val emit: (String) -> Unit,
    private val port: TurnPort,
    private val tools: ToolRunner,
    private val budget: TurnBudget,
    private val log: TurnLog
) {

    /** Starts the turn and returns its job, so the caller can stop it the way it stops an agent. */
    fun start(scope: CoroutineScope, request: TurnRequest): Job = scope.launch {
        val runner = TurnRunner(
            port = BuddyPort(port, session, run, emit),
            tools = tools,
            budget = budget,
            machine = TurnMachine(),
            log = log
        )
        val outcome = runner.run(request)
        emit(
            when (outcome) {
                is TurnOutcome.Answered -> BuddyEvents.done(session, run)
                is TurnOutcome.Stopped -> BuddyEvents.stopped(session, run)
                is TurnOutcome.Failed -> BuddyEvents.error(session, run, outcome.note)
            }
        )
    }
}

/**
 * One round, seen from buddy's side.
 *
 * Three translations, each for a reason rather than for tidiness:
 *
 * - **Thinking goes out as it arrives**, because buddy grows its live step from `thinking_delta` and a block that only
 *   arrives at the end would sit still for the length of the answer.
 * - **The round's text goes out once, whole.** buddy draws an `assistant` text block as a finished thing; emitting a
 *   block per delta would stack a hundred one-word messages in the chat.
 * - **Tool calls go out when the round ends, joined.** A `tool_use` block with half-written arguments is a step the
 *   person cannot read, and buddy draws it the moment it arrives.
 */
class BuddyPort(
    private val delegate: TurnPort,
    private val session: String,
    private val run: String,
    private val emit: (String) -> Unit
) : TurnPort {

    override suspend fun stream(
        request: TurnRequest,
        conversation: List<com.omniroute.android.loop.TurnMessage>,
        onEvent: suspend (StreamEvent) -> Unit
    ): StreamEnd {
        val text = StringBuilder()
        val calls = ToolCallAccumulator()
        var usage: BuddyEvents.Usage? = null
        val end = delegate.stream(request, conversation) { event ->
            when (event) {
                is StreamEvent.Reasoning -> emit(BuddyEvents.thinkingDelta(session, run, event.delta))
                is StreamEvent.Text -> text.append(event.delta)
                is StreamEvent.ToolCall -> calls.add(event)
                is StreamEvent.Usage -> {
                    val input = event.inputTokens ?: 0
                    val output = event.outputTokens ?: 0
                    if (input > 0 || output > 0) usage = BuddyEvents.Usage(input, output)
                }
                is StreamEvent.ToolStarted, is StreamEvent.Route, StreamEvent.Done, is StreamEvent.Failed -> Unit
            }
            // The loop still sees every event: this is a translation, not a filter.
            onEvent(event)
        }
        if (text.isNotEmpty()) emit(BuddyEvents.text(session, run, text.toString(), usage))
        calls.finish().forEach { emit(BuddyEvents.toolUse(session, run, it)) }
        return end
    }
}
