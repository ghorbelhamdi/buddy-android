package com.omniroute.android.loop

import com.omniroute.android.agent.AccumulatedToolCall
import com.omniroute.android.agent.StreamEvent
import com.omniroute.android.agent.ToolCallAccumulator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What one round is asked for. The port decides how it is sent; the runner does not know. */
data class TurnRequest(
    val sessionId: String,
    val messageId: String,
    /** The run this turn belongs to: the activity log's correlation id and the fold's scope. */
    val correlationId: String,
    val prompt: String
)

/** One message in the conversation the round sends. Roles are the provider's words, kept as given. */
data class TurnMessage(val role: String, val text: String)

/** How a round ended, from the source's own point of view. */
sealed interface StreamEnd {
    data object Done : StreamEnd
    data class Failed(val message: String) : StreamEnd
}

/**
 * The seam between the loop and whatever answers it: a hosted provider, a local model, or a CLI relayed over a pipe.
 *
 * **This is the only interface in the loop that a transport implements, and it is one method with no kind on it.**
 * The port owns its own wire format and hands back [StreamEvent]s, so a second way of answering is a second
 * implementation and not a second branch in the round.
 */
interface TurnPort {
    /**
     * Runs one round, reporting events as they arrive.
     *
     * Suspends for the whole round, and must cancel the underlying request when its coroutine is cancelled: a stop tap
     * that leaves a request running has not stopped anything.
     */
    suspend fun stream(
        request: TurnRequest,
        conversation: List<TurnMessage>,
        onEvent: suspend (StreamEvent) -> Unit
    ): StreamEnd
}

/** One tool's answer. [text] is what goes back into the conversation, after clipping. */
data class ToolOutcome(val ok: Boolean, val text: String)

/** Runs a tool the model asked for. The implementation decides what a tool is; the runner only asks. */
interface ToolRunner {
    suspend fun run(call: AccumulatedToolCall): ToolOutcome
}

/**
 * Where the turn reports what it did, one call at a time.
 *
 * One method rather than a dependency on the activity log: the loop says what happened and the app decides where that
 * goes - today the activity queue, tomorrow somewhere else. It is not suspending on purpose, because a round must never
 * wait on its own diagnostics; the queue behind it is what makes that true.
 */
interface TurnLog {
    fun event(
        kind: String,
        summary: String,
        code: String,
        severity: String,
        subject: String = "",
        payload: String? = null,
        correlationId: String? = null
    )
}

/** How a turn ended. Every ending says why, because a turn that fails quietly is worse than one that fails loudly. */
sealed interface TurnOutcome {

    data class Answered(
        val text: String,
        val reasoning: String,
        val inputTokens: Int,
        val outputTokens: Int,
        val rounds: Int
    ) : TurnOutcome

    /** Stopped on purpose: the budget ran out, the model went in circles, or the person pressed stop. */
    data class Stopped(val note: String) : TurnOutcome

    /** Stopped because something failed. [note] is the sentence the person sees. */
    data class Failed(val note: String) : TurnOutcome
}

/**
 * One turn: rounds of asking, running what the model asks for, and going round again until there is an answer.
 *
 * The shape is the one Cline, open-webui, LibreChat, Cherry and Lobe all converge on - a bounded round loop with three
 * things that can end it - and every one of those endings reports before it stops:
 *
 * - **the budget**: rounds, consecutive mistakes, or the clock ([TurnBudget]);
 * - **the repeat guard**: the model asking for the same batch until it is told, then until it is stopped;
 * - **cancellation**: the person pressed stop. A cancelled round returns [TurnOutcome.Stopped] and marks the turn
 *   finished, rather than leaving the screen busy forever.
 *
 * Two rules that are easy to get wrong and are tested here:
 *
 * - **A call whose arguments never became valid JSON is not run.** It is reported, and it counts as an invalid call, so
 *   a model that keeps emitting broken JSON is stopped by the mistake budget instead of being fed its own garbage.
 * - **The diagnostics never block the round.** [TurnLog.event] is a plain call; in the app it posts to a bounded queue,
 *   so a slow or full log cannot make a turn stutter. Losing an event is the queue's problem to report, not the round's
 *   to wait on.
 */
class TurnRunner(
    private val port: TurnPort,
    private val tools: ToolRunner,
    private val budget: TurnBudget,
    private val machine: TurnMachine,
    private val log: TurnLog,
    private val repeatGuard: ToolRepeatGuard = ToolRepeatGuard(),
    private val clipBudget: Int = ToolResultClip.DEFAULT_BUDGET
) {

    suspend fun run(request: TurnRequest): TurnOutcome {
        if (!machine.begin(request.sessionId, request.messageId)) {
            return TurnOutcome.Failed("a turn is already open")
        }
        repeatGuard.reset()
        val answer = StringBuilder()
        val reasoning = StringBuilder()
        // The most recent round that actually said something. A round can end with a tool call and no words, and an
        // answer that came two rounds ago is still the turn's answer: reporting the last round's empty text instead
        // would hand the person a blank reply for a turn that answered.
        var lastText = ""
        var inputTokens = 0
        var outputTokens = 0
        val conversation = ArrayList<TurnMessage>().apply { add(TurnMessage("user", request.prompt)) }

        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!budget.beginRound()) {
                    val note = budget.roundLimitNote()
                    machine.finish(STATUS_STOPPED)
                    log.event("model_call", note, "budget_spent", "warning", correlationId = request.correlationId)
                    return TurnOutcome.Stopped(note)
                }

                val accumulator = ToolCallAccumulator()
                var reportedFailure: String? = null
                val end = port.stream(request, conversation.toList()) { event ->
                    when (event) {
                        is StreamEvent.Text -> {
                            answer.append(event.delta)
                            machine.progress(answer.length)
                        }
                        is StreamEvent.Reasoning -> reasoning.append(event.delta)
                        is StreamEvent.ToolCall -> accumulator.add(event)
                        is StreamEvent.ToolStarted -> Unit
                        is StreamEvent.Usage -> {
                            inputTokens += event.inputTokens ?: 0
                            outputTokens += event.outputTokens ?: 0
                        }
                        is StreamEvent.Route -> Unit
                        StreamEvent.Done -> Unit
                        is StreamEvent.Failed -> reportedFailure = event.message
                    }
                }

                val failure = reportedFailure ?: (end as? StreamEnd.Failed)?.message
                if (failure != null) {
                    val note = budget.noteMistake(MistakeReason.API_ERROR)
                    log.event(
                        kind = "model_call",
                        summary = failure,
                        code = "stream_failed",
                        severity = "error",
                        correlationId = request.correlationId
                    )
                    if (note != null) {
                        machine.fail(note)
                        return TurnOutcome.Failed(note)
                    }
                    continue
                }

                if (answer.isNotEmpty()) lastText = answer.toString()

                val calls = accumulator.finish()
                if (calls.isEmpty()) {
                    machine.finish(STATUS_COMPLETE)
                    log.event(
                        kind = "model_call",
                        summary = "answered in ${budget.rounds} round(s)",
                        code = "answered",
                        severity = "info",
                        correlationId = request.correlationId
                    )
                    return TurnOutcome.Answered(
                        text = if (answer.isEmpty()) lastText else answer.toString(),
                        reasoning = reasoning.toString(),
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        rounds = budget.rounds
                    )
                }

                val unusable = calls.filterNot { it.argumentsValid }
                if (unusable.isNotEmpty()) {
                    val note = budget.noteMistake(MistakeReason.INVALID_TOOL_CALL)
                    log.event(
                        kind = "tool_call",
                        summary = "a call to ${unusable.joinToString(", ") { it.name }} could not be read as arguments",
                        code = "invalid_arguments",
                        severity = "error",
                        correlationId = request.correlationId
                    )
                    if (note != null) {
                        machine.fail(note)
                        return TurnOutcome.Failed(note)
                    }
                    continue
                }

                val repeats = repeatGuard.observe(calls.map { ToolCallSignature(it.name, it.argumentsJson) })
                val names = calls.joinToString(", ") { it.name }
                if (repeats >= ToolRepeatGuard.PAUSE_AT) {
                    val note = ToolRepeatGuard.pauseNote(repeats, names)
                    machine.finish(STATUS_STOPPED)
                    log.event("tool_call", note, "repeat_pause", "warning", correlationId = request.correlationId)
                    return TurnOutcome.Stopped(note)
                }
                if (repeats >= ToolRepeatGuard.NUDGE_AT) {
                    conversation += TurnMessage("user", ToolRepeatGuard.nudge(repeats, names))
                    log.event("tool_call", "nudged: $names", "repeat_nudge", "warning", correlationId = request.correlationId)
                }

                answer.setLength(0)
                calls.forEach { call ->
                    machine.executing(call.name)
                    val outcome = tools.run(call)
                    val clipped = ToolResultClip.clip(outcome.text, clipBudget)
                    conversation += TurnMessage("tool", "${call.name}: $clipped")
                    log.event(
                        kind = "tool_result",
                        summary = "${call.name}: " + if (outcome.ok) "ok" else "failed",
                        code = if (outcome.ok) "ok" else "tool_failed",
                        severity = if (outcome.ok) "info" else "warning",
                        subject = call.name,
                        correlationId = request.correlationId
                    )
                }
                budget.noteSuccess()
            }
        } catch (cancelled: CancellationException) {
            machine.finish(STATUS_STOPPED)
            log.event("model_call", "stopped by the person", "stopped", "warning", correlationId = request.correlationId)
            return TurnOutcome.Stopped("Stopped. Send \"continue\" and I will pick up where I stopped.")
        } catch (failure: Throwable) {
            machine.fail(failure.message ?: "the turn failed")
            log.event(
                kind = "model_call",
                summary = failure.message ?: "the turn failed",
                code = "turn_failed",
                severity = "error",
                correlationId = request.correlationId
            )
            return TurnOutcome.Failed(failure.message ?: "the turn failed")
        }
    }

    companion object {
        const val STATUS_COMPLETE = "complete"
        const val STATUS_STOPPED = "stopped"
    }
}
