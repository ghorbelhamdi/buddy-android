package app.buddy.assistant;

import java.nio.charset.StandardCharsets;

/**
 * What Buddy Code and Buddy MCP say to each other over Buddy MCP's bound service: the messages, their codes and their
 * limits. Every message is one-way and holds an id (0: none), its bytes (UTF-8 JSON) and a binder or null.
 *
 * Buddy Code finds the service by ACTION and sends HELLO to the door, the one object everybody who binds gets, with a
 * binder of its own, the ear. WELCOME comes back on the ear and brings the line, which is made for this session alone.
 * HELLO and WELCOME keep their code and their form in every later version, so that two versions can always tell each
 * other that they don't match.
 *
 * Plain Java with nothing of Android in it, as are McpPipe, McpOutbox and CallerRules, so the tests run on a computer.
 */
final class McpProtocol {
    /**
     * Two apps with another number don't work together: one says OUTDATED, and no tool is called. It goes up with every new
     * field that limits what may be done (in ScreenCall, Risk or a message here), as an older app would not see the limit
     * and go ahead. A field that only adds something doesn't need it, if one that is missing reads as the strict answer.
     */
    static final int VERSION = 1;
    static final String ACTION = "app.buddy.action.TOOL_SERVER";

    /** The interface names, which each message starts with. */
    static final String DOOR = "app.buddy.tools.Door", LINE = "app.buddy.tools.Line", EAR = "app.buddy.tools.Ear";

    /** To the door: {protocol, version, pair}, and the ear. */
    static final int HELLO = 1;

    /** To the line: {method, params}; the id is the call's, and each is higher than the one before. */
    static final int ASK = 1;
    /**
     * To the line: the answer to a risk of the call with this id: {risk, go, by, said}. risk is the risk's own number; by
     * says with a go how it was approved (Risk.by), said without one what the agent is told. Only on the line the RISK came on.
     */
    static final int VERDICT = 2;
    /** To the line: nobody waits for the call with this id any more. No bytes. */
    static final int CANCEL = 3;
    /** To the line: {op, …}, the TELL_ names below. */
    static final int TELL = 4;
    /** To the line: the session is over. No bytes. */
    static final int BYE = 5;

    /** To the ear: {protocol, version, state, dialog, why}, and the line or null. */
    static final int WELCOME = 1;
    /** To the ear: {result} or {error}, for the call with this id. */
    static final int ANSWER = 2;
    /** To the ear: {risk}, which the call with this id waits for. */
    static final int RISK = 3;
    /** To the ear: {event, …}, the EVENT_ names below. */
    static final int EVENT = 4;

    /** WELCOME's state: screen access is on or off, the user has to allow the app first, or the versions don't match. */
    static final String ON = "on", OFF = "off", ASK_USER = "ask", NOT_PAIRED = "not-paired", OUTDATED = "outdated";

    /** ASK's methods. */
    static final String INITIALIZE = "initialize", TOOLS_LIST = "tools/list", TOOLS_CALL = "tools/call", FRONT = "front",
            HIGHLIGHT = "highlight", CARDS_OPEN = "cards-open";
    /** The _meta key under which tools/call has the ScreenCall. */
    static final String CALL_META = "app.buddy/call";
    /**
     * The _meta key under which a result of tools/call has what Buddy Code goes by, and no agent sees: {touched, app,
     * appName, mode, changed, picture, searched, notes}. app is the one in front after the call, mode the user's choice
     * for it, whoever calls; changed: the call did something on the screen; picture: a small JPEG in
     * base64, at most MAX_PICTURE bytes before that.
     */
    static final String RESULT_META = "app.buddy/result";
    static final int MAX_PICTURE = 60 * 1024;

    /**
     * TELL's op. Buddy Code sends HERE every 2 s while a call is under way; STOP names a run, a session's key, or neither:
     * all. STOP_PAUSED: a chat was stopped in the pause it names, whose waiting calls don't go on. FORGET names a chat,
     * UNHIGHLIGHT the token of HIGHLIGHT's answer. STOP for all, RESUME, RUNS_ENDED and MOVED_ON name the pause of
     * PAUSED that is over in Buddy Code with it: its end is no news there.
     */
    static final String TELL_HERE = "here", TELL_ALLOW = "allow", TELL_STOP = "stop", TELL_STOP_PAUSED = "stop-paused", TELL_RESUME = "resume",
            TELL_RUNS_ENDED = "runs-ended", TELL_MOVED_ON = "moved-on", TELL_FORGET = "forget",
            TELL_CARDS_CLOSED = "cards-closed", TELL_UNHIGHLIGHT = "unhighlight", TELL_UNPAIR = "unpair";

    /**
     * EVENT's event. on and off: screen access came or went. ended: the last word of a session, with why. The next four are
     * what the user did in Buddy MCP, or what came of a pause there: with the chat, the run and the key whose step was the
     * last, and all but stopped with the pause's number. None of what Buddy Code itself asked for is sent back to it.
     * marks-done {token, said}: the user did what HIGHLIGHT outlined.
     */
    static final String EVENT_ON = "on", EVENT_OFF = "off", EVENT_ENDED = "ended", EVENT_PAUSED = "paused", EVENT_RESUMED = "resumed",
            EVENT_STOPPED = "stopped", EVENT_PAUSE_EXPIRED = "pause_expired", EVENT_MARKS_DONE = "marks-done";
    /** Why there is a pause: the user touched the screen, a call came, or they asked for it. */
    static final String WHY_TOUCH = "touch", WHY_CALL = "call", WHY_USER = "user";
    /** Why a pause ended, when it wasn't Continue: nothing was left that it held up. */
    static final String WHY_OVER = "over";
    /** Why a session ended: the app isn't allowed any more, it sent another HELLO, or nothing came from it during a call. */
    static final String WHY_NOT_PAIRED = "not-paired", WHY_REPLACED = "replaced", WHY_SILENT = "silent";

    /**
     * ANSWER's error: there is no screen access; a method this version doesn't know; or a request that is no JSON or
     * couldn't be read.
     */
    static final String ERROR_OFF = "off", ERROR_UNKNOWN = "unknown", ERROR_UNREADABLE = "unreadable";

    /**
     * What a message may hold. All messages that wait for a process share 1 MB, and one-way ones may use half of it, so
     * a message carries at most MAX_INLINE itself, and more in a SharedMemory.
     */
    static final int MAX_INLINE = 16 * 1024, MAX_ASK = 256 * 1024, MAX_ANSWER = 4 * 1024 * 1024;
    /** Calls at once: each has a thread in both apps. */
    static final int MAX_CALLS = 16;

    /** Nothing at all from Buddy Code for this long while a call is under way: a Stop wouldn't get through either. */
    static final long SILENT_MS = 10_000;
    /** Nothing from Buddy Code for this long, and no call: Buddy MCP lets go of the screen. The session stays. */
    static final long QUIET_MS = 10 * 60_000;

    private McpProtocol() {
    }

    /** An EVENT's bytes; why: null for none. */
    static byte[] event(String event, String why) {
        return eventWith(event, "why", why);
    }

    /** The same with more in it: names and their texts by turns; one without a text is left out. */
    static byte[] eventWith(String event, String... more) {
        StringBuilder b = new StringBuilder("{\"event\":").append(quoted(event));
        for (int i = 0; i + 1 < more.length; i += 2)
            if (more[i + 1] != null) b.append(',').append(quoted(more[i])).append(':').append(quoted(more[i + 1]));
        return b.append('}').toString().getBytes(StandardCharsets.UTF_8);
    }

    /** As JSON has it. */
    private static String quoted(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < ' ') b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
