package app.buddy.assistant;

import android.content.Context;

import java.util.Arrays;
import java.util.List;

import com.omniroute.android.agent.BuddyTools;
import com.omniroute.android.data.activitylog.ActivityWiring;
import com.omniroute.android.agent.RefusalText;
import com.omniroute.android.loop.PromptGate;
import com.omniroute.android.loop.TokenEstimate;
import com.omniroute.android.agent.OmniTurnEntry;

import kotlin.Unit;

/**
 * An API provider's chat, run by our loop where the CLI would have run.
 *
 * buddy does not call a model: it starts a CLI agent and forwards the request to it. This class puts our turn in the
 * agent's place, so nothing in ChatHub, Sessions, the chat screen or the approvals has to change - the chat cannot tell
 * the difference, which is the whole reason the merge works.
 *
 * Four rules, each of them a crash or a silent wrong answer if it is missed:
 *
 *  - **{@link BuddyCore#get()} can be null.** It throws only for the MCP edition; before Edition starts the core it hands
 *    back null, and a call on it is a NullPointerException at launch. Null means "not yet": the run is refused with a
 *    sentence rather than started by us, because {@code start} is package-private and Edition's to call.
 *  - **The run tag and the run token are different things.** {@link McpServer#runTag} is a prefix of the token's SHA-256
 *    and identifies the run in an event; the token is what Relay accepts as the bearer. Both come from buddy, and a tag
 *    of our own would be recorded against something {@code RunEnds} will never match.
 *  - **{@code startRun} is not ours to call.** {@code ChatHub.onEvent} does that reset itself on our first event, which
 *    is why the turn emits {@code init} before anything else.
 *  - **The caller thread-locals are set for every tool call.** {@code Tools.call} and a dozen tools read
 *    {@code McpServer.CALLER_CHAT}; without it a tool behaves as if it were working for another chat - steps not
 *    attributed, approvals not that run's, the screen key falling back to an outside session.
 *
 * The turn itself is Kotlin ({@code OmniTurnEntry}) so everything that can be tested is: this class is the four wirings
 * that cannot be.
 *
 * <p>Three rules for anything this file touches in Kotlin, learned the hard way, all of them compile errors that no test
 * on this side can catch:
 *
 * <ol>
 *   <li><b>A companion member needs {@code @JvmStatic}</b> to be called as {@code Type.member(...)} from Java; without it
 *       the call is {@code Type.Companion.member(...)} and Java does not resolve it. A top-level Kotlin function is
 *       already static.</li>
 *   <li><b>A Kotlin interface method is {@code void} in Java</b>, so a lambda implementing it returns nothing - while a
 *       Kotlin function type really does return {@code Unit}. The two look identical in the source and are not.</li>
 *   <li><b>Every Kotlin type named here needs its import.</b> Without one javac reads it as a package and says so in a
 *       sentence that sounds like a missing module.</li>
 * </ol>
 */
final class OmniTurn {

    private OmniTurn() {
    }

    /** Is this chat's agent one of ours - an API provider - rather than a CLI buddy runs itself? */
    static boolean ours(Sessions.Session ses) {
        return ses != null && !Arrays.asList(Connections.AGENTS).contains(ses.backend);
    }

    /**
     * What a researched message adds to the turn.
     *
     * Short on purpose: what to do, what to do when a page did not load, and the one rule that makes the answer worth
     * trusting - a claim with no page behind it does not go in. The pipeline is not described here because the pipeline
     * is the tool; a prompt that re-described it would be the second system this round exists to avoid.
     */
    private static final String RESEARCH =
            "\n\n[Research mode] Answer with sources. For anything you do not already know, call research_search: it "
                    + "searches and reads the pages for you and gives you their own words. Quote those passages rather than "
                    + "summarising them into your own. If it says some pages did not load, say how many it did read and write "
                    + "the answer from those. A claim you cannot tie to one of those pages does not go in the answer - leave "
                    + "it out and say what you could not confirm. End with one line naming the sources you used.";

    /**
     * Starts the turn. Returns null when it is running, or the sentence to show when it could not start.
     *
     * There is no fall-through to the CLI: a person who picked an API provider has no Claude Code or Codex installed, and
     * "the helper could not be started" would be a worse answer than saying what is actually wrong.
     */
    static String start(Context c, Sessions.Session ses, String prompt, String model) {
        BuddyCore core = BuddyCore.get();
        if (core == null) return "Buddy is still starting. Send the message again in a moment.";
        String token = McpServer.runToken(ses.id);
        if (token == null || token.isEmpty()) return "This chat has no run yet. Send the message again.";
        String run = McpServer.runTag(ses.id);
        if (run.isEmpty()) return "This chat's run did not start. Send the message again.";
        // the chat's meter needs the model's window: the agent reports it when it knows it, and the catalog may know it
        // before the agent says anything (a hosted model through this loop reports nothing at all)
        if (ses.ctxWindow <= 0) ses.ctxWindow = OmniCatalog.window("", model);
        // a request bigger than the model's window fails at the far end of a conversation, which is when the person has
        // the most to lose: it is refused here instead, with the size named and a way out. Nothing is trimmed.
        int window = (int) OmniCatalog.window("", model);
        if (window > 0) {
            PromptGate gate = new PromptGate(window, PromptGate.DEFAULT_RESERVE);
            int newestTokens = TokenEstimate.INSTANCE.of(lastUserText(ses));
            if (!gate.newestFits(newestTokens)) return RefusalText.messageTooBig(newestTokens, window);
            int promptTokens = TokenEstimate.INSTANCE.of(prompt);
            if (!gate.fits(promptTokens)) return RefusalText.chatTooLong(window, promptTokens);
        }
        BuddyTools tools = tools(core, ses);
        try {
            OmniTurnEntry.INSTANCE.start(
                    ses.id,
                    run,
                    model,
                    Prefs.research(c, ses.id) ? prompt + RESEARCH : prompt,
                    Relay.url(ses.backend, false),
                    token,
                    tools.openAi(),
                    tools.names(),
                    event -> {
                        // An emitter whose own JSON fails to parse is a bug in the emitter, not a case at runtime: the
                        // event is dropped rather than thrown back into the turn, which is already reporting.
                        try {
                            core.onEvent(new org.json.JSONObject(event));
                        } catch (org.json.JSONException ignored) {
                        }
                        return Unit.INSTANCE;
                    },
                    (name, arguments) -> callTool(core, ses, name, arguments),
                    ActivityWiring.turnLog(c));
            return null;
        } catch (Exception e) {
            return e.getMessage() == null ? "The turn could not start." : e.getMessage();
        }
    }

    /**
     * buddy's tools, as the provider wants them: the same array the CLI agents are offered, converted.
     *
     * `listTools()` reads the chat through the same thread-local a tool call does - `Lite.caller(this)` asks
     * `McpServer.CALLER_CHAT` - so it is set here for the same reason and cleared in the same `finally`. Without it the
     * model would be offered the tools of nobody in particular, which shows up as a turn that simply cannot do anything.
     */
    /** The last thing the person typed: what the too-big-one-message case is measured on. */
    private static String lastUserText(Sessions.Session ses) {
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.kind == Kind.USER && m.text != null) return m.text;
        }
        return "";
    }

    private static BuddyTools tools(BuddyCore core, Sessions.Session ses) {
        McpServer.CALLER_CHAT.set(ses.id);
        McpServer.CALLER_RUN.set(McpServer.runToken(ses.id));
        try {
            return BuddyTools.of(core.listTools().toString());
        } catch (Exception e) {
            // No tools rather than a request the provider refuses: the turn can still answer a question.
            return BuddyTools.of(null);
        } finally {
            McpServer.CALLER_CHAT.remove();
            McpServer.CALLER_RUN.remove();
        }
    }

    /**
     * One tool call, with the caller thread-locals set for its length and cleared afterwards.
     *
     * Called from the turn's own coroutine on a background thread, never from main: a tool is real work, and
     * {@code Tools.call} hops to main itself where it needs the screen.
     */
    private static String callTool(BuddyCore core, Sessions.Session ses, String name, String arguments) {
        McpServer.CALLER_CHAT.set(ses.id);
        McpServer.CALLER_RUN.set(McpServer.runToken(ses.id));
        try {
            return core.callTool(name, new org.json.JSONObject(arguments)).toString();
        } catch (Exception e) {
            return "{\"content\":[{\"type\":\"text\",\"text\":" + org.json.JSONObject.quote(
                    e.getMessage() == null ? name + " failed." : e.getMessage()) + "}]}";
        } finally {
            McpServer.CALLER_CHAT.remove();
            McpServer.CALLER_RUN.remove();
        }
    }
}
