package app.buddy.assistant;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Buddy MCP around its screen layer. There are no chats, teams, rules or hidden screens here: what the screen layer asks
 * about those gets the answer of an app without them, and what it asks about the caller comes from the call itself.
 */
final class McpScreenHost implements ScreenHost, McpSession.Around {
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final McpCards cards;
    private final McpSession session;
    /** Pause and Stop, between this app and Buddy Code. */
    final McpControl control;
    private final Pairs pairs;
    private final McpHandler handler;
    private final RiskLog log;

    McpScreenHost(Context c, RunControl.Clock clock) {
        app = c.getApplicationContext();
        cards = new McpCards(this);
        session = new McpSession(clock, SystemClock::uptimeMillis, this);
        control = new McpControl(session, clock, note -> note == R.string.service_autopaused_touch ? McpProtocol.WHY_TOUCH
                : note == R.string.service_autopaused_call ? McpProtocol.WHY_CALL : McpProtocol.WHY_USER, () -> {
            ScreenCall by = McpCalls.last();
            return by != null && by.tryIt && (test(by) || McpCalls.testUnderWay());
        }, McpCalls::underWay);
        CallerRules callers = new CallerRules(new Callers(app), Process.myUid(), Edition.KNOWN_CLIENTS);
        pairs = new Pairs(app, callers, session, clock);
        handler = new McpHandler(this, session, clock, callers, pairs);
        // (a file of its own, which no export takes)
        SharedPreferences kept = app.getSharedPreferences("risk_log", Context.MODE_PRIVATE);
        log = new RiskLog(() -> kept.getString("steps", ""), s -> kept.edit().putString("steps", s).apply());
    }

    /** The app's one set of cards; null in a process that just starts. */
    static McpCards cards() {
        ScreenHost host = ScreenHost.get();
        return host == null ? null : ((McpScreenHost) host).cards;
    }

    /** Buddy Code's connection (from the start of the process). */
    static McpSession session() {
        return ((McpScreenHost) ScreenHost.get()).session;
    }

    /** The apps the user lets use the screen (from the start of the process). */
    static Pairs pairs() {
        return ((McpScreenHost) ScreenHost.get()).pairs;
    }

    /** The risky steps that were done after a yes. */
    static RiskLog log() {
        return ((McpScreenHost) ScreenHost.get()).log;
    }

    /** What everybody who binds McpToolService gets. */
    static IBinder door() {
        return ((McpScreenHost) ScreenHost.get()).handler.door;
    }

    // ------------------------------------------------------------------ who uses the phone, for the user

    /** The app whose agents may use the phone's screen through this one. */
    private static final String CLIENT = "app.buddy.code", CLIENT_NAME = "Buddy Code";

    /** Is it a call of Buddy MCP's own test, and not of a routine the user started here? */
    static boolean test(ScreenCall c) {
        return c.tryIt && !ROUTINES.equals(c.key);
    }

    static String client(ScreenCall c) {
        return c != null && c.tryIt ? "Buddy MCP" : CLIENT_NAME;
    }

    /** The app, and its chat where that may be shown: "Buddy Code · Reply to Sam". */
    static String caller(ScreenCall c) {
        String chat = chat(c);
        return chat == null ? client(c) : client(c) + " · " + chat;
    }

    /** An incognito chat's title stays in that chat. */
    static String chat(ScreenCall c) {
        return c == null || c.incognito || c.chatTitle == null || c.chatTitle.trim().isEmpty() ? null : c.chatTitle.trim();
    }

    /** Whose icon a card has: this app's own where the other can't be seen. */
    static String clientPackage(Context c, ScreenCall call) {
        if (call.tryIt) return c.getPackageName();
        try {
            c.getPackageManager().getApplicationInfo(CLIENT, 0);
            return CLIENT;
        } catch (PackageManager.NameNotFoundException e) {
            return c.getPackageName();
        }
    }

    @Override
    public Context context() {
        return app;
    }

    @Override
    public Handler main() {
        return main;
    }

    // ------------------------------------------------------------------ asking the user

    /** How the answer begins when the target isn't there any more as it was. Nothing was done then. */
    static final String CHANGED = "SCREEN CHANGED: ";
    private static final String NOT_ASKED = CHANGED + "what this step was about isn't on the screen any more, so the step was "
            + "not done and the user wasn't asked. Call read_screen and do the step again.",
            NOT_AS_ASKED = CHANGED + "the step was approved, but what it was about isn't on the screen any more as it was when "
            + "it was asked about, so the step was not done. Open the app again if it isn't in front, call read_screen, and do "
            + "the step again if it is still needed; the user is asked again then.";

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Buddy Code decides, and the step waits here for its answer, on the call's own thread: nothing is sent again after it,
     * so nothing is done twice. After a yes the target must still say what it said as the question went out. Only what
     * Buddy MCP does itself, a routine started here or its own test, has its card in this app. The reviewer of Smart works
     * in Buddy Code and knows a chat's request, so there is none for it: Smart is as Ask first then, which lets a tap go that
     * no rule holds back, and asks about Enter.
     */
    @Override
    public String approve(Risk r, ScreenCall c) throws InterruptedException {
        McpSession.Call call = McpHandler.CALL.get();
        final boolean own = c.tryIt || call == null; // (asked here, on a card of this app's own: a routine started on its page)
        if (own && r.review && r.kind == Risk.Kind.TAP) return null;
        ScreenService s = ScreenService.get();
        if (s == null) throw new Tools.Disconnected();
        boolean link = r.kind == Risk.Kind.OPEN_URL; // (which has no window that could go)
        if (!link) ScreenGuard.fresh(s);
        String was = r.seen.get();
        if (!link && !(RiskHold.shows(was, r.label, r.draft) && onScreen(s, was))) return NOT_ASKED;
        boolean justASend = r.send && !r.money && !r.otherRisk;
        if (own) {
            String no = cards.approve(r, c);
            if (no != null) return no;
            return goes(r, c, s, was, justASend, link, Risk.BY_USER);
        }
        r.id = Long.toHexString(RANDOM.nextLong());
        r.searched = searched();
        byte[] risk;
        try {
            risk = new JSONObject().put("risk", r.toJson()).toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        RiskHold.Answer a;
        AccessibilityNodeInfo target = ScreenGuard.TARGET.get();
        handler.hold.park(r.id, call.asker());
        try {
            call.risk(risk); // (when nobody waits for it any more, stopped says so)
            if (target != null) main.post(() -> outline(s, target, app.getString(R.string.mcp_mark_waiting, client(c))));
            a = handler.hold.await(r.id, () -> {
                if (ScreenService.get() != s) throw new Tools.Disconnected();
                return stopped(c);
            });
        } finally {
            if (target != null) main.post(() -> {
                if (ScreenService.get() == s) s.marks().clear();
            });
        }
        if (!a.go) return a.said;
        return goes(r, c, s, was, justASend, link, a.said);
    }

    /** After a yes: the step goes ahead (null) if what it is about still says what it said as the question went out. by: Risk.by. */
    private String goes(Risk r, ScreenCall c, ScreenService s, String was, boolean justASend, boolean link, String by) throws InterruptedException {
        if (!link && !(Risk.BY_USER.equals(by) ? back(s, was, c) : onScreen(s, was)) || !asItWas(s, r, was, justASend, link)) {
            String stopped = stopped(c);
            if (stopped != null) return stopped;
            note(c, app.getString(R.string.mcp_note_changed)); // (they said yes, and it wasn't done)
            return NOT_AS_ASKED;
        }
        Tools.CARD_SHOWN.set(true); // whoever touches the screen after it looks again where the target is
        ScreenGuard.go(() -> log.add(System.currentTimeMillis(), c.incognito, r.kind.name(), r.app, r.label, r.draft, by));
        return null;
    }

    /** Says where the question is (main thread). */
    private static void outline(ScreenService s, AccessibilityNodeInfo target, String label) {
        if (ScreenService.get() != s) return;
        Rect at = new Rect();
        target.getBoundsInScreen(at);
        if (!at.isEmpty()) s.marks().show(Collections.singletonList(new Marks.Mark(target, null, at, label)), "box", 0, null);
    }

    /** Is the window with the target still on the screen? */
    private boolean onScreen(ScreenService s, String was) {
        if (locked()) return false;
        ScreenGuard.fresh(s);
        int window = RiskHold.window(was);
        for (AccessibilityWindowInfo w : s.getWindows()) if (w.getId() == window) return true;
        return false;
    }

    /** Does the target say what it said? A part that can't be read is asked for again, for a moment. */
    private static boolean asItWas(ScreenService s, Risk r, String was, boolean justASend, boolean link) throws InterruptedException {
        for (int i = 0; ; i++) {
            try {
                if (!link) ScreenGuard.fresh(s);
                if (RiskHold.same(was, r.seen.get(), justASend)) return true;
            } catch (ScreenGuard.Unread e) { // (not now)
            }
            if (i == 2) return false;
            Thread.sleep(300); // (it may still be drawn anew, as the keyboard comes back)
        }
    }

    private static final long BACK_MS = 5000, BY_ITSELF_MS = 1000;

    /**
     * The user gave their yes in the notification shade, on Buddy Code's small screen or in its chat: the window with the
     * target comes back to the front as it was. An app that isn't one of Buddy's is left alone, as they went there
     * themselves. True once the window is the one in use.
     */
    private boolean back(ScreenService s, String was, ScreenCall c) throws InterruptedException {
        int window = RiskHold.window(was);
        String held = RiskHold.app(was);
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        long from = SystemClock.elapsedRealtime();
        boolean started = false;
        while (true) {
            long waited = SystemClock.elapsedRealtime() - from;
            try {
                if (!locked()) {
                    ScreenGuard.fresh(s);
                    for (AccessibilityWindowInfo w : s.getWindows()) if (w.getId() == window && w.isActive()) return true;
                    String front = s.foregroundPkg();
                    if (front != null && !front.equals(held) && waited >= BY_ITSELF_MS) { // (the small screen closes by itself)
                        if (!Ids.ours(front)) return false;
                        Intent i = started ? null : app.getPackageManager().getLaunchIntentForPackage(held);
                        // (without RESET_TASK_IF_NEEDED, which could close the conversation that is open there)
                        if (i != null) s.startActivity(i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        started = true;
                    }
                }
            } catch (ScreenGuard.Unread | ActivityNotFoundException e) { // (not now)
            }
            if (waited >= BACK_MS || stopped(c) != null || ScreenService.get() != s) return false;
            Thread.sleep(150);
        }
    }

    @Override
    public String ask(ScreenCall c, String question, List<String> options) throws InterruptedException {
        return cards.ask(c, question, options);
    }

    @Override
    public boolean cardWaiting(ScreenCall c) {
        return cards.waiting() || c != null && c.cardOpen || session.cardOpen();
    }

    @Override
    public boolean locked() {
        if (app.getSystemService(KeyguardManager.class).isKeyguardLocked()) return true;
        Display d = app.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        return d != null && d.getState() != Display.STATE_ON; // (off, or the always-on display)
    }

    // ------------------------------------------------------------------ may this call go on

    @Override
    public String stopped(ScreenCall c) {
        String revoked = RunControl.revoked();
        if (revoked != null) return revoked;
        String stopped = c == null ? null : session.stopped(c.run, c.key);
        if (stopped != null) return stopped;
        return c != null && c.gone != null && c.gone.getAsBoolean() ? "STOPPED: nobody waits for this step any more. Nothing more was done." : null;
    }

    @Override
    public boolean toolOn(ScreenCall c, String tool) {
        return ToolSwitch.on(app, tool) && (c == null || c.off == null || !c.off.contains(tool));
    }

    @Override
    public String countStep(ScreenCall c, String tool, JSONObject args) {
        return McpCalls.step(c, tool, args);
    }

    /** A paired app's chat can't change it while a call goes on: the choice travels with each call. */
    @Override
    public String approvals(ScreenCall c) {
        return c.approvals;
    }

    @Override
    public String takeApp(ScreenCall c, String pkg) {
        return null;
    }

    @Override
    public void releaseApp(ScreenCall c, String pkg) {
    }

    // ------------------------------------------------------------------ what Buddy Code says, and the end of its session

    /** One of Buddy Code's TELLs that is about the whole screen (main thread, in the order they came). */
    void told(String op, JSONObject o) {
        switch (op) {
            case McpProtocol.TELL_FORGET:
                Routines.forget(o.optString("chat", null));
                break;
            case McpProtocol.TELL_UNHIGHLIGHT:
                String token = o.optString("token");
                if (token.equals(outlined)) unhighlight();
                break;
            case McpProtocol.TELL_MOVED_ON:
                control.told(op, o.optLong("pause"), null);
                letGo(runsActive());
                break;
            default: // (nothing happens for what only a newer Buddy Code says)
                control.told(op, o.optLong("pause"), () -> {
                    ScreenService s = ScreenService.get();
                    if (s != null) s.resumeFromShade();
                    else RunControl.resume();
                });
                holdScreenChanged(); // (a run may have gone, and with it the reason to keep the screen on)
        }
    }

    /**
     * Its calls are all gone: one that waits in a pause finds that out as the pause ends, and does nothing more. Their
     * threads may take a while to end, which the chip doesn't wait for. A session that has begun since may be using the
     * screen already: then the chip is its own.
     */
    @Override
    public void released() {
        main.post(() -> {
            RunControl.endPause();
            unhighlight();
            letGo(screenInUse());
        });
    }

    /** A step of Buddy Code's has put the chip up (main thread): it goes again at once if the session ended just before. */
    void stepBegan() {
        letGo(screenInUse());
    }

    /** By the session there is now, or by this app itself. */
    private boolean screenInUse() {
        return session.used() || McpCalls.testUnderWay();
    }

    /** The outlines and a card in Buddy Code stay: they wait for the user, however long that takes. */
    @Override
    public void quiet() {
        main.post(() -> {
            RunControl.runsEnded(); // (not a pause that a call waits in)
            letGo(runsActive());
        });
    }

    private void letGo(boolean inUse) {
        McpAccessService s = McpAccessService.on();
        if (s != null && !inUse) s.letGoOfScreen();
        holdScreenChanged();
    }

    /** Whether the screen is to stay on may have changed (main thread). */
    static void holdScreenChanged() {
        ScreenService s = ScreenService.get();
        if (s != null) s.holdScreenChanged();
    }

    // ------------------------------------------------------------------ what a question of Buddy Code's outlines

    /** The outlines that are up for a question, by the name Buddy Code knows them by; null: none (main thread). */
    private String outlined;
    private static final int MOST_SAID = 500;

    /**
     * Outlines what a question asks the user to do, and returns once that is on the screen (the call's own thread): the
     * outlines' name, or why there are none, for the agent. Buddy Code hears of it when the user has done it all.
     */
    JSONObject highlight(ScreenService s, JSONArray targets, ScreenCall c) throws JSONException, InterruptedException {
        String no = stopped(c);
        if (no == null && locked()) no = "Phone is locked: nothing on it can be pointed out until the user unlocks it.";
        if (no != null) return Tools.text(no).put("isError", true);
        String token = Long.toHexString(RANDOM.nextLong());
        main.post(() -> outlined = token); // (before the outlines are up: they can be done at once)
        boolean up = s.highlight(targets, c, said -> {
            if (token.equals(outlined)) session.tell(McpProtocol.eventWith(McpProtocol.EVENT_MARKS_DONE, "token", token,
                    "said", said.length() > MOST_SAID ? said.substring(0, MOST_SAID) + "…" : said));
        }) != null;
        CountDownLatch shown = new CountDownLatch(1);
        main.post(() -> {
            // (nobody asks any more, and the word that takes them down may have come before they were up)
            if (!up) outlined = null;
            else if (stopped(c) != null) unhighlight();
            shown.countDown();
        });
        shown.await(2, TimeUnit.SECONDS);
        return up ? new JSONObject().put("token", token) : new JSONObject();
    }

    private void unhighlight() {
        if (outlined == null) return;
        outlined = null;
        ScreenService s = ScreenService.get();
        if (s != null) s.marks().clear();
    }

    // ------------------------------------------------------------------ telling

    // The chat is in the app that called, so what is for it goes along with the call's result (McpProtocol.RESULT_META).

    /** What this thread's call has for the app that called, beside its result; null: no call is under way on it. */
    private static final ThreadLocal<JSONObject> TOLD = new ThreadLocal<>();

    /** A call begins on this thread. */
    static void begin() {
        TOLD.set(new JSONObject());
    }

    /** What the call that ends had to tell; the next one starts empty. */
    static JSONObject told() {
        JSONObject told = TOLD.get();
        TOLD.remove();
        return told == null ? new JSONObject() : told;
    }

    /** Adds to it; null adds nothing. */
    static void tell(String what, Object value) {
        JSONObject told = TOLD.get();
        if (told == null) return;
        try {
            told.put(what, value);
        } catch (JSONException ignored) { // (only a number that isn't one doesn't fit)
        }
    }

    @Override
    public void note(ScreenCall c, String line) {
        JSONObject told = TOLD.get();
        JSONArray notes = told == null ? null : told.optJSONArray("notes");
        tell("notes", (notes == null ? new JSONArray() : notes).put(line));
    }

    /** Buddy Code goes by the app in front after the step, which each result names. */
    @Override
    public void appUsed(ScreenCall c, String pkg) {
    }

    /** Did an Enter in a search field go ahead in this thread's call? */
    private static boolean searched() {
        JSONObject told = TOLD.get();
        return told != null && told.optBoolean("searched");
    }

    @Override
    public void searched(ScreenCall c) {
        tell("searched", true);
    }

    @Override
    public String tips(ScreenCall c, String app) {
        return "";
    }

    @Override
    public void showActivity(ScreenCall c, String text) {
    }

    // ------------------------------------------------------------------ the agents' work as a whole

    @Override
    public boolean runsActive() {
        // (a call also while it waits for a card: a touch beside it counts then)
        return McpCalls.underWay() || session.atWork();
    }

    /** Not for a session outside Buddy, which can go on at any moment: its chip goes once it was idle for a while. */
    @Override
    public boolean phoneLeft(long since) {
        return !runsActive() && session.lastByRun();
    }

    @Override
    public boolean holdScreen(boolean locked, boolean atWork) {
        return !locked && atWork && session.awake();
    }

    // ------------------------------------------------------------------ the app's own screens and notices

    @Override
    public Class<? extends Activity> home() {
        return McpMainActivity.class;
    }

    @Override
    public Class<? extends BroadcastReceiver> noticeReceiver() {
        return McpNotice.class;
    }

    /** Android may start this app a moment before its accessibility service: that long after, it says for sure if it's off. */
    static final long STARTS_MS = 10_000;

    /**
     * Buddy Code connects while screen access is off: agents hear it from their calls, and the user from a notice (main
     * thread).
     */
    void sayAccessOff() {
        if (ScreenService.get() != null) return;
        if (!Edition.accessibilityEnabled(app)) {
            if (!pairs.all().isEmpty()) McpNotice.accessOff(app);
        } else {
            main.postDelayed(this::sayAccessOff, STARTS_MS);
        }
    }

    // ------------------------------------------------------------------ the Routines page

    /** Stands for the page where a call has the session it is from. */
    private static final String ROUTINES = "routines";
    private static final long CARD_WAIT_MS = 5 * 60_000;

    /** As if an agent had asked for it, with nothing special about its chat, so with every check a call gets. */
    @Override
    public String runRoutine(String name, JSONObject values) {
        try {
            ScreenCall c = ScreenCall.fromJson(new JSONObject().put("chatTitle", name).put("key", ROUTINES).put("rule", false)
                    .put("scheduled", false).put("helper", false).put("lookOnly", false).put("cardOpen", false).put("approvals", "")
                    .put("incognito", false).put("off", new JSONArray()));
            c.tryIt = true;
            // the user starts something new, so a Stop from just before is over, as with a new message in a chat
            CountDownLatch allowed = new CountDownLatch(1);
            main.post(() -> {
                RunControl.allow();
                allowed.countDown();
            });
            allowed.await();
            for (long until = SystemClock.elapsedRealtime() + CARD_WAIT_MS; cardWaiting(c) && stopped(c) == null
                    && SystemClock.elapsedRealtime() < until; ) Thread.sleep(300); // (it starts once that is answered)
            JSONObject r = McpCalls.call("routine", new JSONObject().put("action", "run").put("name", name)
                    .put("values", values == null ? new JSONObject() : values), c);
            return r == null ? app.getString(R.string.routines_need_access) : r.getJSONArray("content").getJSONObject(0).optString("text");
        } catch (Exception e) {
            return "FAILED: " + e;
        } finally {
            main.post(() -> letGo(screenInUse())); // (the chip goes, unless Buddy Code's agents use the screen)
        }
    }

    @Override
    public boolean hasChats() {
        return false;
    }

    @Override
    public void finishInChat(Activity a, String draft) {
    }

    @Override
    public HiddenDisplays displays() {
        return null;
    }

    /** RunControl's time and later work. In the other apps the core gives it one as it starts, which it never does here. */
    static final class MainClock implements RunControl.Clock {
        private final Handler main = new Handler(Looper.getMainLooper());

        @Override
        public long now() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void later(Runnable r, long ms) {
            main.postDelayed(r, ms);
        }

        @Override
        public void cancel(Runnable r) {
            main.removeCallbacks(r);
        }
    }
}
