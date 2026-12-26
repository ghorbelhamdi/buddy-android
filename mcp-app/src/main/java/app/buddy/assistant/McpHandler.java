package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What Buddy MCP does with Buddy Code's messages (see McpProtocol): HELLO on the door, and everything else on the line
 * that the answer to it brings. Who sent a message is asked of Android for each one, before a byte of it is read. No
 * message, and nothing about its sender, goes to the log.
 *
 * A message comes on a binder thread, which Android needs for the accessibility service too: it only notes a cancel, a
 * Stop or a card, and hands the rest on. Each ASK runs on a thread of its own, and what is the main thread's to do goes
 * there.
 */
final class McpHandler {
    private static final String TOO_MANY = "Too many screen steps at once. Wait for one to finish, then try again.";
    private static final String TOO_LONG = "This step is too long. Nothing was done.";
    private static final String ANSWER_TOO_LONG = "The step's result is too long to send. The step may have gone through: call read_screen.";
    private static final byte[] DONE = "{\"result\":{}}".getBytes(StandardCharsets.UTF_8);

    private final McpScreenHost host;
    private final McpSession session;
    private final RunControl.Clock clock;
    private final CallerRules callers;
    private final Pairs pairs;
    /** The one object everybody who binds gets, so all other apps together have one queue here. */
    final IBinder door = new Door();
    /** TELLs that wait for the main thread: a call that came after them waits for them too. */
    private final AtomicInteger telling = new AtomicInteger();
    /** The steps that wait for the user's yes in Buddy Code. */
    final RiskHold hold;
    private static final int RUNS_KEPT = 200;
    /** The runs that called so far, each with its chat: the oldest go. Guarded by itself. */
    private final Set<String> runs = new LinkedHashSet<>();
    /** The call this thread runs, for the risks of its steps; null: none of Buddy Code's (Buddy MCP's own test). */
    static final ThreadLocal<McpSession.Call> CALL = new ThreadLocal<>();

    McpHandler(McpScreenHost host, McpSession session, RunControl.Clock clock, CallerRules callers, Pairs pairs) {
        this.host = host;
        this.session = session;
        this.clock = clock;
        this.callers = callers;
        this.pairs = pairs;
        hold = new RiskHold(clock);
    }

    // ------------------------------------------------------------------ the door

    private final class Door extends McpBinder {
        Door() {
            super(McpProtocol.DOOR, McpProtocol.MAX_INLINE);
        }

        @Override
        boolean takes(int uid) {
            return callers.caller(uid) != null;
        }

        @Override
        void got(int code, long id, McpBody body, IBinder ear) {
            CallerRules.Caller c = code == McpProtocol.HELLO && ear != null ? callers.caller(getCallingUid()) : null;
            if (c != null) hello(c, json(body.read()), ear);
            else body.close();
        }
    }

    private void hello(CallerRules.Caller c, JSONObject o, IBinder ear) {
        String no = null;
        if (o == null || o.optInt("protocol") != McpProtocol.VERSION) {
            no = McpProtocol.OUTDATED;
        } else if (!pairs.allows(c)) {
            boolean asks = o.optBoolean("pair");
            if (asks) pairs.ask(c); // (before the answer, as Buddy Code starts the dialog on it)
            no = asks ? McpProtocol.ASK_USER : McpProtocol.NOT_PAIRED;
        }
        if (no != null) {
            new McpOutbox(new McpBinder.Out(ear, McpProtocol.EAR, null), clock, null).send(McpProtocol.WELCOME, 0, welcome(no));
            return;
        }
        pairs.used(c);
        host.main().post(host::sayAccessOff);
        LineBinder binder = new LineBinder(c.pkg);
        // Android keeps the notice, and with it the whole session, for as long as it is linked; and it drops one whose ear
        // nothing holds any more, which the line does through its outbox
        IBinder.DeathRecipient death = () -> binder.line.died();
        McpSession.Line line = session.line(new McpOutbox(new McpBinder.Out(ear, McpProtocol.EAR, binder), clock, null), () -> {
            try {
                ear.unlinkToDeath(death, 0);
            } catch (RuntimeException ignored) { // (it wasn't linked)
            }
        });
        binder.line = line;
        try {
            ear.linkToDeath(death, 0);
        } catch (RemoteException e) { // (dead already)
            return;
        }
        line.start(() -> welcome(ScreenService.get() != null ? McpProtocol.ON : McpProtocol.OFF));
    }

    private static byte[] welcome(String state) {
        try {
            JSONObject o = new JSONObject().put("protocol", McpProtocol.VERSION).put("version", BuildInfo.VERSION).put("state", state);
            // (Buddy Code can't know its name: it finds this app by what its service does)
            if (McpProtocol.ASK_USER.equals(state)) o.put("dialog", McpPairActivity.class.getName());
            return bytes(o);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ the line

    /** Made for one session, and given to that app alone. */
    private final class LineBinder extends McpBinder {
        private final String pkg;
        volatile McpSession.Line line;

        LineBinder(String pkg) {
            super(McpProtocol.LINE, McpProtocol.MAX_ASK);
            this.pkg = pkg;
        }

        @Override
        boolean takes(int uid) {
            CallerRules.Caller c = callers.caller(uid);
            return c != null && line.heard(pairs.allows(c));
        }

        @Override
        void got(int code, long id, McpBody body, IBinder with) {
            if (code == McpProtocol.ASK) {
                ask(line, id, body);
                return;
            }
            JSONObject o = json(body.inline()); // (none of the others needs more than fits in the message)
            body.close();
            if (code == McpProtocol.CANCEL) line.cancel(id);
            else if (code == McpProtocol.VERDICT && o != null) verdict(line, id, o);
            else if (code == McpProtocol.TELL && o != null) tell(line, pkg, o);
            else if (code == McpProtocol.BYE) line.bye();
        }
    }

    /** Whatever isn't a clear go is a no. */
    private void verdict(McpSession.Line line, long id, JSONObject o) {
        McpSession.Call c = line.call(id);
        if (c == null) return; // (it ended meanwhile)
        boolean go = o.optBoolean("go", false);
        hold.answer(o.optString("risk"), c.asker(), go, go ? o.optString("by")
                : o.optString("said", "DENIED: the user did not approve this step, so it was not done. Don't retry it; ask the user what they want."));
    }

    private void tell(McpSession.Line line, String pkg, JSONObject o) {
        String op = o.optString("op");
        switch (op) {
            case McpProtocol.TELL_HERE: // (that it came is all it says)
                return;
            case McpProtocol.TELL_CARDS_CLOSED:
                line.cardsClosed();
                return;
            case McpProtocol.TELL_UNPAIR:
                pairs.remove(pkg); // (which ends the session)
                return;
            case McpProtocol.TELL_STOP: // the steps under way hear of it now, the rest follows on the main thread
                String run = o.optString("run", null), key = o.optString("key", null);
                session.stop(run, key);
                if (run != null || key != null) {
                    host.main().post(McpScreenHost::holdScreenChanged);
                    return;
                }
                break;
            default:
        }
        telling.incrementAndGet();
        host.main().post(() -> {
            try {
                host.told(op, o);
            } finally { // (not before: a call that comes just now has to wait until this has taken effect)
                telling.decrementAndGet();
            }
        });
    }

    private void ask(McpSession.Line line, long id, McpBody body) {
        JSONObject small = json(body.inline());
        if (small != null && McpProtocol.CARDS_OPEN.equals(small.optString("method"))) {
            line.cardsOpen(id, DONE);
            return;
        }
        McpSession.Call call = line.ask(id);
        if (call == null) {
            body.close();
            return;
        }
        if (call.tooMany) {
            body.close();
            call.answer(bytes(said(TOO_MANY)));
            return;
        }
        CountDownLatch told = new CountDownLatch(1); // an "allow" that came before this call counts for it
        if (telling.get() > 0) host.main().post(told::countDown);
        else told.countDown();
        new Thread(() -> {
            CALL.set(call);
            try {
                byte[] answer = bytes(answer(call, small != null ? small : json(body.read()), body.tooLong(), told));
                call.answer(answer.length <= McpProtocol.MAX_ANSWER ? answer : bytes(said(ANSWER_TOO_LONG)));
            } finally {
                call.finished();
            }
        }, "ask").start();
    }

    private JSONObject answer(McpSession.Call call, JSONObject asked, boolean tooLong, CountDownLatch told) {
        try {
            if (tooLong) return said(TOO_LONG);
            if (asked == null) return error(McpProtocol.ERROR_UNREADABLE);
            told.await();
            JSONObject params = asked.optJSONObject("params");
            JSONObject result = result(call, asked.optString("method"), params == null ? new JSONObject() : params);
            return result.has("error") ? result : new JSONObject().put("result", result);
        } catch (Exception e) {
            JSONObject params = asked.optJSONObject("params");
            String tool = params == null ? "" : params.optString("name");
            // (one with words of its own says enough, and they can hold what was on the screen)
            if (e.getMessage() == null) android.util.Log.w("BuddyMcp", "call failed", e);
            return said("Error: " + ToolError.said(e, tool.isEmpty() ? asked.optString("method") : tool));
        }
    }

    /** The answer to a method, or an object with the error. */
    private JSONObject result(McpSession.Call call, String method, JSONObject params) throws Exception {
        switch (method) {
            // these two need no screen access, so that Buddy Code knows the tools before it was ever on
            case McpProtocol.INITIALIZE:
                return new JSONObject().put("prompt", ScreenService.raw(host.context(), R.raw.screen_prompt))
                        .put("permissions", permissions(host.context()));
            case McpProtocol.TOOLS_LIST:
                JSONArray tools = new JSONArray();
                new ScreenTools(host, null).list(tools); // (made for no service: it can list the tools, and run none)
                return new JSONObject().put("tools", tools);
            case McpProtocol.TOOLS_CALL:
                JSONObject args = params.optJSONObject("arguments");
                ScreenCall by = caller(call, params);
                if (newRun(by)) Routines.runStarted(by.screenKey());
                JSONObject r = McpCalls.call(params.optString("name"), args == null ? new JSONObject() : args, by);
                return r == null ? error(McpProtocol.ERROR_OFF) : r;
            case McpProtocol.FRONT:
                ScreenService s = ScreenService.get();
                if (s == null) return error(McpProtocol.ERROR_OFF);
                JSONObject front = s.front(caller(call, params));
                return front != null ? front : ScreenService.get() != s ? error(McpProtocol.ERROR_OFF) : new JSONObject();
            case McpProtocol.HIGHLIGHT:
                ScreenService on = ScreenService.get();
                if (on == null) return error(McpProtocol.ERROR_OFF);
                return host.highlight(on, params.optJSONArray("targets"), caller(call, params));
            default:
                return error(McpProtocol.ERROR_UNKNOWN);
        }
    }

    /** Is this its chat's first call in this run? Then the steps noted for a routine begin anew. */
    private boolean newRun(ScreenCall c) {
        if (c.chat == null || c.run == null) return false; // (a session outside Buddy has no runs)
        synchronized (runs) {
            if (!runs.add(c.chat + "\n" + c.run)) return false;
            if (runs.size() > RUNS_KEPT) runs.remove(runs.iterator().next());
            return true;
        }
    }

    /** What the user allows without being asked, for the agents' instructions (ScreenLayer.permissions). */
    private static JSONObject permissions(Context c) throws JSONException {
        JSONArray trusted = new JSONArray(), never = new JSONArray();
        for (Map.Entry<String, String> e : Prefs.appSafetyAll(c).entrySet())
            if ("trust".equals(e.getValue())) trusted.put(new JSONObject().put("pkg", e.getKey()).put("name", name(c, e.getKey())));
        for (Guard.Rule r : Guard.rules(c, "allow"))
            never.put(new JSONObject().put("label", r.label).put("app", r.pkg == null ? null : name(c, r.pkg)));
        return new JSONObject().put("trusted", trusted).put("trustsRest", Prefs.autonomousDefault(c)).put("neverAsk", never);
    }

    private static String name(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        try {
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    /** Whose call it is, as Buddy Code wrote it; without that, one that may do the least. */
    private static ScreenCall caller(McpSession.Call call, JSONObject params) {
        JSONObject meta = params.optJSONObject("_meta");
        JSONObject by = meta == null ? null : meta.optJSONObject(McpProtocol.CALL_META);
        ScreenCall c = ScreenCall.fromJson(by == null ? new JSONObject() : by);
        c.gone = call::gone;
        call.by(c.run, c.key);
        return c;
    }

    // ------------------------------------------------------------------ bytes

    /** A tool's result that says why nothing was done. */
    private static JSONObject said(String why) {
        try {
            return new JSONObject().put("result", Tools.text(why).put("isError", true));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject error(String which) throws JSONException {
        return new JSONObject().put("error", which);
    }

    /** Null for bytes that are missing or hold no JSON object. */
    private static JSONObject json(byte[] bytes) {
        if (bytes == null) return null;
        try {
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            return null;
        }
    }

    private static byte[] bytes(JSONObject o) {
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }
}
