package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The phone's screen as the paired app lends it (McpLink): its tools, run over there for this app's agents. It is there
 * for as long as the two are paired, whether the other app answers or not, so the tools stay listed and a call says what
 * is wrong.
 *
 * Listing the tools never waits for the other app: the last list, and what agents are told about the screen, are kept in
 * a file of their own (which no backup takes: Backup.PREFS). They are asked for again as the two are paired, when the
 * other app answers after it didn't, and before a run when they are older than 10 minutes.
 */
final class PairedScreen implements ScreenLayer {
    /** How long a list is good for. */
    private static final long FRESH_MS = 10 * 60_000;
    private static final long LISTS_MS = 5000, FRONT_MS = 2000;
    /** A caller whose own limit isn't known. */
    private static final long CALL_MS = 15 * 60_000;
    private static final int MOST_RUNS = 100;

    /** The one there is; null while no app is paired. Set on the main thread. */
    private static volatile PairedScreen one;

    private final BuddyCore core;
    private final String label;
    private final SharedPreferences kept;
    private volatile McpWire.How how;
    /** The other app's answers to tools/list and initialize; null: never had. */
    private volatile String tools, prompt;
    private volatile JSONObject permissions;
    private volatile Set<String> names = Collections.emptySet();
    // guarded by this
    private Thread asking;
    /** App -> how the other app said it asks there, for the Approvals sheet. */
    private final Map<String, String> modes = new HashMap<>();
    /** The same as heard in incognito chats, which leave nothing behind: never written to the file. */
    private final Map<String, String> unkept = new HashMap<>();

    /** The app each run's last screen step ended in, and what front last said for a run; the oldest go. */
    private final Map<String, String> apps = latest();
    private final Map<String, Front> fronts = latest();

    private static final class Front {
        final JSONObject json;
        final long at;

        Front(JSONObject json, long at) {
            this.json = json;
            this.at = at;
        }
    }

    private static <V> Map<String, V> latest() {
        return Collections.synchronizedMap(new LinkedHashMap<String, V>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> oldest) {
                return size() > MOST_RUNS;
            }
        });
    }

    // ------------------------------------------------------------------ there, or not

    /** The core starts (main thread). */
    static void start(BuddyCore core) {
        if (!McpLink.paired(core)) return;
        one = new PairedScreen(core);
        // right after the pairing its connection is still open, and it said how things stand before there was one to hear it
        McpLink.sayAgain();
        core.connected(one);
    }

    /** The two apps were paired, again perhaps, or the pairing was removed (any thread). */
    static void follow(Context c) {
        BuddyCore core = BuddyCore.get();
        core.runOnMain(() -> {
            PairedScreen was = one;
            if (McpLink.paired(core)) {
                if (was == null || !was.label.equals(McpLink.label(core))) start(core);
                one.refresh();
            } else if (was != null) {
                one = null;
                was.kept.edit().clear().apply();
                core.disconnected(was);
            } else {
                return;
            }
            ChatHub.get(core).changed(); // (an open chat's line for approvals comes or goes)
        });
    }

    private PairedScreen(BuddyCore core) {
        this.core = core;
        label = McpLink.label(core);
        kept = core.getSharedPreferences("paired_screen", Context.MODE_PRIVATE);
        if (!label.equals(kept.getString("label", null))) kept.edit().clear().putString("label", label).apply();
        McpWire.How last = McpWire.How.UNREACHABLE; // (until it has said more)
        try {
            last = McpWire.How.valueOf(kept.getString("how", last.name()));
        } catch (IllegalArgumentException ignored) { // (a name of another version)
        }
        how = last;
        JSONArray f = array(kept.getString("forget", null));
        List<String> forget = new ArrayList<>();
        for (int i = 0; i < f.length(); i++) forget.add(f.optString(i));
        if (!forget.isEmpty()) McpLink.forgetLater(forget);
        prompt = kept.getString("prompt", null);
        permissions = json(kept.getString("permissions", null));
        listed(kept.getString("tools", null));
        JSONObject m = json(kept.getString("modes", null));
        if (m != null) for (java.util.Iterator<String> i = m.keys(); i.hasNext(); ) {
            String pkg = i.next();
            modes.put(pkg, m.optString(pkg));
        }
    }

    private static JSONObject json(String s) {
        try {
            return s == null ? null : new JSONObject(s);
        } catch (JSONException e) {
            return null;
        }
    }

    private static JSONArray array(String s) {
        try {
            return s == null ? new JSONArray() : new JSONArray(s);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** The deleted chats the other app is still to hear of, for an app that is closed before it did (any thread). */
    static void toForget(List<String> chats) {
        PairedScreen s = one;
        if (s != null) s.kept.edit().putString("forget", new JSONArray(chats).toString()).apply();
    }

    /** How the other app stands, as McpLink has just seen (any thread). */
    static void stands(McpWire.How now) {
        PairedScreen s = one;
        if (s != null) s.now(now);
    }

    private void now(McpWire.How h) {
        McpWire.How was = how;
        if (was == h) return;
        how = h;
        kept.edit().putString("how", h.name()).apply();
        // it answers again: it may be another version of it by now
        if (answers(h) && !answers(was)) refresh();
        core.runOnMain(() -> ChatHub.get(core).changed()); // (the line for approvals)
    }

    private static boolean answers(McpWire.How h) {
        return h == McpWire.How.READY || h == McpWire.How.OFF;
    }

    @Override
    public boolean local() {
        return false;
    }

    /** How it stands for whoever asks here: without its tools and what agents are told of them, it can't be used. */
    private McpWire.How how() {
        McpWire.How h = how;
        return h == McpWire.How.READY && (tools == null || prompt == null) ? McpWire.How.UNREACHABLE : h;
    }

    @Override
    public int state() {
        switch (how()) {
            case READY:
                return READY;
            case UNREACHABLE:
                return UNREACHABLE;
            case MISSING:
                return MISSING;
            case OUTDATED:
                return OUTDATED;
            default: // (also when it doesn't accept this app any more: only the user can change either)
                return OFF;
        }
    }

    @Override
    public String unavailable(Context c) {
        return McpWire.screenOff(how(), label);
    }

    @Override
    public String provider() {
        return label;
    }

    @Override
    public String toolsHeading(Context c) {
        return c.getString(R.string.tools_group_lent, label);
    }

    @Override
    public String modesHint(Context c) {
        return c.getString(R.string.chat_approvals_lent, label);
    }

    @Override
    public Intent opens(Context c) {
        return McpLink.opens(c);
    }

    @Override
    public synchronized String modeOf(String pkg) {
        String heard = unkept.get(pkg);
        return heard != null ? heard : modes.get(pkg);
    }

    // ------------------------------------------------------------------ what it can do

    /** Asks for the tools and what agents are told of them, on a thread of its own: the one that is at it. */
    private synchronized Thread refresh() {
        if (asking != null && asking.isAlive()) return asking;
        asking = new Thread(() -> {
            try {
                JSONObject list = ask(McpProtocol.TOOLS_LIST), said = ask(McpProtocol.INITIALIZE);
                JSONArray all = list == null ? null : list.optJSONArray("tools");
                if (all == null || said == null || one != this) return;
                prompt = said.optString("prompt");
                permissions = said.optJSONObject("permissions");
                listed(all.toString());
                kept.edit().putString("tools", tools).putString("prompt", prompt)
                        .putString("permissions", permissions == null ? null : permissions.toString())
                        .putLong("at", System.currentTimeMillis()).apply();
                core.runOnMain(() -> ChatHub.get(core).changed()); // (without a list nothing counted as ready)
            } catch (InterruptedException ignored) { // (nobody interrupts it)
            }
        }, "screen-lists");
        asking.start();
        return asking;
    }

    private JSONObject ask(String method) throws InterruptedException {
        return McpLink.call(core, method, new JSONObject(), false, SystemClock.elapsedRealtime() + LISTS_MS, () -> null).result;
    }

    private void listed(String all) {
        Set<String> n = new HashSet<>();
        try {
            JSONArray a = all == null ? new JSONArray() : new JSONArray(all);
            for (int i = 0; i < a.length(); i++) n.add(a.getJSONObject(i).getString("name"));
        } catch (JSONException e) { // (nothing that this version understands)
            all = null;
        }
        names = n;
        tools = all;
    }

    @Override
    public void prepare(long ms) throws InterruptedException {
        long age = System.currentTimeMillis() - kept.getLong("at", 0);
        Thread t;
        if (tools == null || prompt == null || age < 0 || age > FRESH_MS) {
            t = refresh();
        } else { // only how it stands now: what comes of it is heard in stands
            t = new Thread(() -> {
                try {
                    McpLink.look(core);
                } catch (InterruptedException ignored) {
                }
            }, "screen-look");
            t.start();
        }
        t.join(ms);
    }

    @Override
    public void list(JSONArray into) throws JSONException {
        String all = tools;
        if (all == null || how == McpWire.How.OUTDATED) return;
        JSONArray a = new JSONArray(all);
        for (int i = 0; i < a.length(); i++) {
            JSONObject t = a.getJSONObject(i);
            // (which screen to look at is a choice only where chats can work on hidden ones)
            JSONObject schema = t.optJSONObject("inputSchema"), props = schema == null ? null : schema.optJSONObject("properties");
            if (props != null && ("read_screen".equals(t.optString("name")) || "screenshot".equals(t.optString("name")))) props.remove("screen");
            into.put(t);
        }
    }

    /** Also one that an agent listed earlier, or that was never listed here. */
    @Override
    public boolean owns(String tool) {
        return names.contains(tool) || Tools.SCREEN.contains(tool);
    }

    /** A team's members have no screen in this app, unlike in the one the text was written for. */
    private static final String OWN_SUB_AGENTS = "[[own-sub-agents]]\n, so give them no phone screen work (that stays with you)\n\n";

    @Override
    public String prompt(Context c) {
        String p = prompt;
        return p == null ? null : OWN_SUB_AGENTS + p; // (of two blocks with one name the first counts)
    }

    @Override
    public JSONObject permissions() {
        return permissions;
    }

    // ------------------------------------------------------------------ calls (the tool's own thread)

    /** What the last call's result said was tapped; null: nothing, or not known. */
    private static final ThreadLocal<String> TOUCHED = new ThreadLocal<>();

    @Override
    public JSONObject call(String tool, JSONObject args, ScreenCall call) throws Exception {
        TOUCHED.remove();
        Supplier<String> stopped = stopped(call);
        McpWire.Answer a;
        begins(call);
        try {
            a = McpLink.tool(core, McpWire.params(tool, args == null ? new JSONObject() : args, by(call)),
                    call.deadlineMs > 0 ? call.deadlineMs : SystemClock.elapsedRealtime() + CALL_MS, stopped,
                    (risk, gone) -> decide(risk, call, () -> gone.getAsBoolean() || stopped.get() != null));
        } finally {
            ends(call);
        }
        if (a.result == null) {
            if (a.stopped) return Tools.text(a.text);
            // (the user removed the pairing while it waited; a step that may have been done is told as such all the same)
            String why = a.how == null || McpLink.paired(core) ? a.text : McpWire.screenOff(McpWire.How.REFUSED, label);
            return Tools.text(why).put("isError", true);
        }
        took(call, a.told);
        return a.result;
    }

    /** Whose call it is, for the other app: an incognito chat's title stays here, and its helpers' work is as private as its own. */
    private JSONObject by(ScreenCall call) throws JSONException {
        JSONObject o = call.toJson();
        ChatHub hub = ChatHub.get(core);
        Sessions.Session s = call.chat == null ? null : hub.sessions.find(call.chat);
        Sessions.Session top = s == null || s.parent.isEmpty() ? null : hub.sessions.find(s.parent);
        if (call.incognito || top != null && top.incognito) {
            o.put("incognito", true);
            o.remove("chatTitle");
        }
        return o;
    }

    /**
     * A risky step of the call waits over there for the user's yes, or for what stands for it here. gone: nobody waits for
     * the answer any more, so a card for it goes too (BuddyCore.card asks CALLER_GONE each second).
     */
    private String decide(Risk r, ScreenCall call, BooleanSupplier gone) throws InterruptedException {
        if (r.searched) Guard.afterSearch(); // (an approval given before that search wasn't for this step)
        BooleanSupplier was = McpServer.CALLER_GONE.get();
        McpServer.CALLER_GONE.set(gone); // (which asks the old one as well: see stopped)
        try {
            return Cards.forScreenStep(() -> Approvals.decide(core, r, call));
        } finally {
            if (was == null) McpServer.CALLER_GONE.remove();
            else McpServer.CALLER_GONE.set(was);
        }
    }

    /** Why nobody wants this call any more, asked again and again on its own thread; null: go on. */
    private Supplier<String> stopped(ScreenCall call) {
        String run = McpServer.CALLER_RUN.get();
        return () -> {
            String why = RunControl.revoked();
            if (why == null) why = Tools.stoppedNow(); // (the user stopped this session outside Buddy)
            if (why == null) why = Tools.shut(this); // (the switch for those went off)
            // (the look at the caller's connection takes a moment: last)
            if (why == null && (McpServer.over(run) || call.gone != null && call.gone.getAsBoolean()))
                why = "STOPPED: nobody waits for this step any more.";
            return why;
        };
    }

    /** What the result said to this app alone. */
    private void took(ScreenCall call, JSONObject told) {
        String app = told.optString("app"), name = told.optString("appName"), mode = told.optString("mode");
        if (hasRun(call)) apps.put(call.run, app);
        // (the Approvals sheet has only the apps that the chat's own runs used)
        boolean own = call.chat != null && !call.rule && !call.helper;
        if (own && !app.isEmpty() && !mode.isEmpty()) mode(app, mode, call.incognito);
        if (own && told.optBoolean("changed") && core.getPackageManager().getLaunchIntentForPackage(app) != null)
            ChatHub.get(core).appUsed(call.chat, app);
        if (told.optBoolean("searched")) Guard.afterSearch();
        TOUCHED.set(told.optString("touched"));
        String picture = told.optString("picture");
        if (!picture.isEmpty()) try {
            StepLog.given(Base64.decode(picture, Base64.DEFAULT), name);
        } catch (IllegalArgumentException ignored) { // (no picture then)
        }
        JSONArray notes = told.optJSONArray("notes");
        for (int i = 0; notes != null && i < notes.length(); i++) {
            String note = notes.optString(i);
            core.runOnMain(() -> {
                ChatHub hub = ChatHub.get(core);
                Sessions.Session s = call.chat == null ? null : hub.sessions.find(call.chat);
                if (s != null) hub.note(s, Kind.STEP, note);
            });
        }
    }

    private synchronized void mode(String app, String mode, boolean incognito) {
        if (incognito) {
            unkept.put(app, mode);
            return;
        }
        unkept.remove(app); // (this is the newer one)
        if (mode.equals(modes.put(app, mode))) return;
        kept.edit().putString("modes", new JSONObject(modes).toString()).apply();
    }

    @Override
    public String answered(String tool, JSONObject args, ScreenCall call, String text, boolean failed) {
        String touched = TOUCHED.get();
        TOUCHED.remove();
        return touched == null || touched.isEmpty() || failed || !Tools.SCREEN.contains(tool) ? null : touched;
    }

    private static boolean hasRun(ScreenCall call) {
        return call.run != null && !call.run.isEmpty() && call.key == null;
    }

    /**
     * Only for a run that works in that app itself: its own last step ended there, and it is in front now. For any other
     * caller what is in front says nothing about what it is about to do, so it gets the card.
     */
    @Override
    public JSONObject front(ScreenCall call) {
        String app = hasRun(call) && !call.helper ? apps.get(call.run) : null;
        if (app == null || app.isEmpty()) return null;
        Front f = fronts.get(call.run);
        long now = SystemClock.elapsedRealtime();
        if (f == null || now - f.at > FRONT_MS) {
            try {
                f = new Front(McpLink.call(core, McpProtocol.FRONT, McpWire.params(null, null, by(call)), false,
                        now + FRONT_MS, stopped(call)).result, now);
            } catch (JSONException e) {
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            fronts.put(call.run, f);
        }
        return f.json != null && app.equals(f.json.optString("pkg")) ? f.json : null;
    }

    // ------------------------------------------------------------------ who is on the screen

    /** How often it is looked at while somebody is. */
    private static final long LOOK_MS = 3000;
    /** What the connection is held for between the calls of a run. */
    private static final String RUNS = "runs";

    /** A chat's run that used the screen: its tag, and when its last call ended. */
    private static final class User {
        final String run;
        long at;

        User(String run) {
            this.run = run;
        }
    }

    // guarded by users, so that "moved on" never leaves between a call's begin and its end
    private final Map<String, User> users = new HashMap<>();
    private final Set<String> outside = new HashSet<>();
    private int underWay;
    /** The other app needn't be told that they are gone: it was, or none has been there. */
    private boolean left = true;
    private boolean looking;

    private void begins(ScreenCall call) {
        synchronized (users) {
            underWay++;
            left = false;
            if (hasRun(call) && call.chat != null) {
                User u = users.get(call.chat);
                if (u == null || !u.run.equals(call.run)) users.put(call.chat, u = new User(call.run));
                u.at = SystemClock.elapsedRealtime();
            } else if (call.key != null) {
                outside.add(call.key);
            }
            if (looking) return;
            looking = true;
        }
        core.mainHandler().postDelayed(this::look, LOOK_MS);
    }

    private void ends(ScreenCall call) {
        synchronized (users) {
            underWay--;
            User u = call.chat == null ? null : users.get(call.chat);
            if (u != null && u.run.equals(call.run)) u.at = SystemClock.elapsedRealtime();
        }
    }

    /**
     * While a run that used the screen goes on, the connection stays, so that Pause and Stop get through between its calls.
     * Once all of them have ended or work on something else the other app is told: a touch is the user's own then.
     */
    private void look() {
        ChatHub hub = ChatHub.get(core);
        List<String> active = OutsideSessions.outsideActive();
        synchronized (users) {
            boolean there = false;
            for (java.util.Iterator<Map.Entry<String, User>> i = users.entrySet().iterator(); i.hasNext(); ) {
                Map.Entry<String, User> e = i.next();
                Sessions.Session s = hub.sessions.find(e.getKey());
                User u = e.getValue();
                if (s == null || !s.running || !u.run.equals(McpServer.runTag(s.id))) i.remove();
                else there |= !ChatHub.movedOn(s, u.at);
            }
            outside.retainAll(active);
            if (!left && underWay == 0 && !there && outside.isEmpty()) {
                left = true;
                McpLink.CONTROL.movedOn();
            }
            boolean any = !users.isEmpty() || !outside.isEmpty();
            // (without its service Android may freeze this app at any moment, and the other one would wait for its word)
            if (any && CoreService.up()) McpLink.hold(RUNS);
            else McpLink.release(RUNS);
            looking = any || underWay > 0;
            if (looking) core.mainHandler().postDelayed(this::look, LOOK_MS);
        }
    }

    // ------------------------------------------------------------------ a question's outlines

    private static final long HIGHLIGHT_MS = 5000;
    private static final int MOST_SAID = 600;
    private static final java.util.concurrent.atomic.AtomicLong OUTLINES = new java.util.concurrent.atomic.AtomicLong();
    /** By the name the other app gave them: who hears that the user did it, and what was heard before anybody asked. Guarded by OUTLINED. */
    private static final Map<String, Consumer<String>> OUTLINED = new HashMap<>();
    private static final Map<String, String> EARLY = latest();

    /** The user did what the other app outlined (main thread). */
    static void marksDone(String token, String said) {
        if (!said.startsWith("DONE")) return;
        String what = said.length() > MOST_SAID ? said.substring(0, MOST_SAID) + "…" : said;
        Consumer<String> done;
        synchronized (OUTLINED) {
            done = OUTLINED.remove(token);
            if (done == null) EARLY.put(token, what);
        }
        if (done != null) done.accept(what);
    }

    /** What stands in the way is told to the agent in place of the question, which would speak of outlines nobody sees. */
    @Override
    public AutoCloseable highlight(JSONArray targets, ScreenCall call, Consumer<String> done) throws JSONException {
        if (targets.length() == 0) return null;
        String why = "outlines " + OUTLINES.incrementAndGet();
        McpLink.hold(why); // (their end has to get through too)
        String token = "";
        try {
            McpWire.Answer a = McpLink.call(core, McpProtocol.HIGHLIGHT, McpWire.highlight(targets, by(call)), true,
                    SystemClock.elapsedRealtime() + HIGHLIGHT_MS, stopped(call));
            if (a.result == null) throw new IllegalArgumentException(a.text);
            if (a.result.optBoolean("isError")) {
                JSONArray content = a.result.optJSONArray("content");
                JSONObject first = content == null ? null : content.optJSONObject(0);
                String text = first == null ? "" : first.optString("text");
                throw new IllegalArgumentException(text.startsWith("Error: ") ? text.substring(7) : text);
            }
            token = a.result.optString("token");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (token.isEmpty()) McpLink.release(why);
        }
        if (token.isEmpty()) return null;
        String it = token, already;
        synchronized (OUTLINED) {
            already = EARLY.remove(it);
            if (already == null) OUTLINED.put(it, done);
        }
        if (already != null) done.accept(already);
        return () -> {
            synchronized (OUTLINED) {
                OUTLINED.remove(it);
            }
            McpLink.unhighlight(it);
            McpLink.release(why);
        };
    }

    // ------------------------------------------------------------------ what the other app does by itself

    /** The other app shows by itself that an agent uses the phone, so nothing here makes room for that. */
    @Override
    public boolean controlActive() {
        return false;
    }

    @Override
    public boolean cardComing() {
        try {
            return McpLink.cardComing();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void control(String op, String about) {
        switch (op) {
            case CARD_CLOSED:
                McpLink.cardGone();
                break;
            case FORGET:
                McpLink.forget(core, about);
                break;
            case ALLOW:
                McpLink.CONTROL.allowed();
                break;
            case RESUME:
                McpLink.CONTROL.resumed();
                break;
            case RUNS_ENDED:
                McpLink.CONTROL.runsEnded();
                break;
            case STOP:
                if (about == null) McpLink.CONTROL.stopped();
                else if (IN_PAUSE.equals(about)) McpLink.CONTROL.stoppedInPause();
                else if (OutsideSessions.outside(about)) McpLink.CONTROL.stopOutside(about);
                else McpLink.CONTROL.stopRun(about);
                break;
            default:
        }
    }
}
