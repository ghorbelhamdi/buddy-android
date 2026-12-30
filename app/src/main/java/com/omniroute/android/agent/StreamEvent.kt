package com.omniroute.android.agent

/**
 * One thing a stream said, in the vocabulary the turn is made of.
 *
 * Every wire format - an OpenAI-compatible SSE frame, an Anthropic event, a CLI's JSON line - becomes these and
 * nothing else. That is what keeps the loop free of transport: the round it runs sees text arriving, tools being
 * asked for, a cost, an ending, and never a `data:` prefix or a `choices` array.
 */
sealed interface StreamEvent {

    /** Text the model produced, appended to the reply. */
    data class Text(val delta: String) : StreamEvent

    /**
     * The model's private thinking, kept apart from [Text] and never joined with it.
     *
     * Providers stream it as `delta.reasoning_content` (DeepSeek, vLLM, most OpenAI-compatible gateways) or
     * `delta.reasoning` (OpenRouter), usually before any answer. Folding the two together printed a reasoning model's
     * thinking in the message the person reads, which is why they are two events and not one with a flag.
     */
    data class Reasoning(val delta: String) : StreamEvent

    /**
     * A tool call, or a fragment of one.
     *
     * Arguments arrive in pieces whose text is not valid JSON until the stream ends, so nothing may run one here: the
     * accumulator joins them by [index] when the stream closes. [id] and [name] come on the first fragment.
     */
    data class ToolCall(
        val index: Int?,
        val id: String? = null,
        val name: String? = null,
        val argumentsFragment: String? = null
    ) : StreamEvent

    /** A tool the CLI says it is using. The name only: its arguments are inside a process we cannot see. */
    data class ToolStarted(val name: String) : StreamEvent

    /** What the request has cost so far, when the source says. */
    data class Usage(
        val inputTokens: Int? = null,
        val outputTokens: Int? = null,
        val costUsd: Double? = null
    ) : StreamEvent

    /**
     * Which provider answered, when the gateway stamped it.
     *
     * An OpenAI-compatible stream has a `model` field and no place for a provider, so the gateway writes a namespaced
     * `omni_route` object that an outside client ignores. [routeNote] says why a provider was passed over, so a turn
     * that moved because a budget was spent can say so instead of appearing to choose differently for no reason.
     */
    data class Route(val model: String? = null, val provider: String? = null, val note: String? = null) :
        StreamEvent

    /** The stream finished normally. */
    data object Done : StreamEvent

    /** The source said it failed, in its own words. */
    data class Failed(val message: String) : StreamEvent
}
