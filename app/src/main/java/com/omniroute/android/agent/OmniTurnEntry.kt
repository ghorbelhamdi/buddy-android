package com.omniroute.android.agent

import com.omniroute.android.loop.ToolRunner
import com.omniroute.android.loop.TurnBudget
import com.omniroute.android.loop.TurnLog
import com.omniroute.android.loop.TurnRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The single entry point buddy's Java calls: everything assembled, nothing decided.
 *
 * The Java side has two facts it cannot avoid knowing - where the provider answers and what buddy calls this chat's run
 * - and two calls it cannot avoid making: `BuddyCore.onEvent` out and `BuddyCore.callTool` in. Everything else is built
 * here, in Kotlin, where the compiler can check it.
 *
 * **No fall-through.** Once a chat's run is ours, a failure is a sentence, not a quiet handover to the CLI: a person who
 * picked an API provider has no Claude Code or Codex installed, and "the helper could not be started" is a worse answer
 * than "the provider refused the key". The one exception is before the core exists at all, and that decision is the
 * caller's (`OmniTurn` returns false there and buddy's own path stays).
 *
 * The work runs on [Dispatchers.IO] and not on the main thread: a tool call is real work - `Tools.call` hops to main
 * itself where it needs the screen - and running it on main would freeze the chat for the length of the call.
 */
object OmniTurnEntry {

    /** The scope every turn runs in: one per process, so a stopped turn is a cancelled job and nothing else. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Starts one turn. Returns the job so buddy can stop it the way it stops an agent.
     *
     * [run] must be buddy's own tag for this chat's run (`McpServer.runTag`), and [token] this run's own token, so the
     * request reaches Relay as the chat it belongs to rather than as an outside client.
     */
    fun start(
        session: String,
        run: String,
        model: String,
        prompt: String,
        url: String,
        token: String,
        toolsJson: String?,
        toolNames: List<String>,
        emit: (String) -> Unit,
        callTool: (String, String) -> String,
        log: TurnLog
    ): Job {
        val port = HttpTurnPort(
            url = url,
            model = model,
            apiKey = { token },
            toolsJson = toolsJson
        )
        val tools: ToolRunner = BuddyToolRunner(
            toolsJson = toolsJson,
            names = toolNames.toSet(),
            call = callTool
        )
        val host = BuddyTurnHost(
            session = session,
            run = run,
            emit = emit,
            port = port,
            tools = tools,
            budget = TurnBudget(),
            log = log
        )
        return startWith(
            host = host,
            session = session,
            run = run,
            model = model,
            emit = emit,
            request = TurnRequest(session, run, run, prompt),
            scope = scope
        )
    }

    /**
     * The ordering that starts a run, separated so it can be asserted rather than trusted.
     *
     * buddy's chat begins a run on `system` (with any subtype but `model`) or on `assistant`, and only then draws what
     * follows; a thinking delta arriving first would leave the run unstarted and the delta dropped by buddy's own check.
     * So `init` goes out here, before the host is started - and because this is the only place that emits it, a test can
     * hold the whole property with a fake port instead of a phone.
     */
    fun startWith(
        host: BuddyTurnHost,
        session: String,
        run: String,
        model: String,
        emit: (String) -> Unit,
        request: TurnRequest,
        scope: CoroutineScope
    ): Job {
        emit(BuddyEvents.init(session, run, model))
        return host.start(scope, request)
    }
}
