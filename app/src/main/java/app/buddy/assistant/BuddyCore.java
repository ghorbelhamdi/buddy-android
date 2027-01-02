package app.buddy.assistant;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One core per process. Receivers and activities can start work before Android delivers a service's start
 * command. The server and its run tokens must already be there, and survive the screen service reconnecting.
 */
final class BuddyCore extends ContextWrapper implements McpServer.Handler {
    private static volatile BuddyCore instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    final WorkNotice workNotice = new WorkNotice(this);
    volatile Tools tools = new Tools(this);
    private McpServer server;
    private final InlineCards inline = new InlineCards(this);
    /** The phone's screen while something lends it: phone control's service in the full Buddy, null without it. */
    private volatile ScreenLayer screen;
    volatile int cardTouches;

    private BuddyCore(Context app) {
        super(app);
    }

    static BuddyCore get() {
        // Buddy MCP carries this class without ever starting it: what asks for it there is a mistake, and says so
        if (Edition.MCP) throw new IllegalStateException("Buddy's core doesn't run in Buddy MCP");
        return instance;
    }

    static void start(Context app) {
        instance = new BuddyCore(app);
        instance.start();
    }

    private void start() {
        // pause and Stop run on the main thread's clock, with or without the screen service
        RunControl.setClock(new MainClock());
        RunControl.addListener(new RunEffects());
        RunControl.addListener(new PauseWake(this));
        AssistActivity.syncButtons(this);
        Theme.load(this);
        Models.set("claude", Prefs.claudeModels(this));
        Models.setClaudeDefault(Prefs.claudeDefault(this));
        Models.set("codex", Prefs.codexModels(this));
        Models.set("opencode", Prefs.opencodeModels(this));
        Models.set("agy", Prefs.agyModels(this));
        Models.set("grok", Prefs.grokModels(this));
        Models.set("copilot", Prefs.copilotModels(this));
        Models.set("pi", Prefs.piModels(this));
        Models.set("vibe", Prefs.vibeModels(this));
        Models.set("muse", Prefs.museModels(this));
        Models.set("hermes", Prefs.hermesModels(this));
        new Thread(() -> Attachments.cleanup(this)).start();
        new Thread(() -> OwnModels.start(this), "own-models").start();
        new Thread(() -> { // the services saved in Buddy: the key saved per agent by earlier builds, then fresh model lists
            Providers.migrate(this);
            Providers.rewrite(this); // fields added by this build, before any run reads them
            OnPhone.sync(this); // models on this phone as this build lists them (a context size changed)
            OnPhone.killOrphans(); // an engine left by Buddy's earlier process holds GBs
            OnPhone.installedAt(this); // (noted before this Buddy's engine saves anything: what is older isn't its)
            McpServers.rewrite(this);
            Providers.refresh(this);
        }, "providers").start();
        ChatHub.get(this).addListener(workNotice);
        workNotice.update();
        McpServer.load(this); // the tokens of runs that outlived an earlier process of Buddy's
        server = new McpServer(Prefs.token(this), this);
        server.start();

        main.postDelayed(agentUpdateCheck, 20_000);
        // scheduled tasks' alarms, again after an update or a restart, the events that start them (charger, Wi-Fi,
        // Bluetooth, the day's first unlock), and the sessions from outside that run agents on the phone. With Phone
        // control on they wait for the screen service, as runs do.
        if (!Prefs.accessWanted(this) || SetupState.aside()) startSchedules();
        Maintenance.ensure(this); // the automatic cleanup's jobs, if Android dropped them
        Dream.ensure(this);
        Hindsight.flush(this); // what waited to be saved there
        WarmUp.start(this); // the on-phone engine reads an agent's saved instructions again after an update
        Edition.onCoreStart(this);
        Edition.checkOffList(this); // an Off saved while Android still listed the service: watched while it stands
        // the helper's answer refreshes Codex's model list
        main.postDelayed(() -> {
            if (Linux.installed(this)) {
                try {
                    Helper.run(this, "ping");
                } catch (Exception ignored) {
                }
            }
        }, 8000);
    }

    /**
     * The agents' newest versions, for a dot on a chat's agent chip: AgentUpdates.maybeCheck asks at most once a day.
     * And the background browser's own update, and the on-phone models' engine when an update of Buddy needs a new one.
     */
    private final Runnable agentUpdateCheck = new Runnable() {
        @Override
        public void run() {
            AgentUpdates.maybeCheck(BuddyCore.this);
            Browser.maybeUpdate(BuddyCore.this); // (once a week)
            OnPhone.maybeGetEngine(BuddyCore.this);
            main.postDelayed(this, 6 * 3600_000L);
        }
    };

    /** Is the phone's own screen on (not off, and not the always-on display)? */
    static boolean screenOn(Context c) {
        android.view.Display d = c.getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY);
        return d == null || d.getState() == android.view.Display.STATE_ON;
    }

    void connected(ScreenLayer layer) {
        screen = layer;
        // one in another app keeps nothing of this one alive and holds nothing for it: all goes on as without a screen
        if (!layer.local()) return;
        inline.handOffsGo();
        // (kept up by the user's switch: it may have ended with the process, and nothing else would start it again)
        if (!Edition.ON_DEMAND_SERVICE && Prefs.staysUp(this)) keepRunning();
        else if (!Edition.ON_DEMAND_SERVICE) CoreService.release(); // (Buddy Code's service runs for its reasons, screen or not)
        Cards cards = layer.cards();
        if (cards != null) {
            inline.moveTo(cards);
            if (Triggers.locked(this)) cards.noticeWaitingCard();
        }
        layer.onCallNotifications(NotificationWatcher.active()); // (a call may be on already: it heard of none so far)
        workNotice.update();
        startSchedules();
    }

    void disconnected(ScreenLayer layer) {
        if (screen != layer) return;
        screen = null;
        tools = new Tools(this); // what still waits on the old connection is invalid from here on (see Tools.screen)
        if (!layer.local()) return;
        Cards cards = layer.cards();
        if (cards != null) cards.moveTo(inline);
        keepRunning();
        workNotice.update();
        // the user switched it off (here or in Android's settings): chats go on without the screen, and so do their
        // events. Gone while still wanted, no run could start anyway, so the events and the sessions from outside stop
        // as they always did.
        // (away for a while only, see FullFeatures.aside: they all go on, and what they start waits)
        if (SetupState.aside()) return;
        if (Prefs.accessWanted(this)) stopSchedules();
        else startSchedules();
    }

    /**
     * Phone control was switched on and its service hasn't connected yet: runs wait for it, so the events that start
     * them stop until it does, as they did before chats could work without the screen. The foreground service that
     * kept the chat-only process alive goes too: with Phone control on, only the accessibility service keeps Buddy
     * running, and its ongoing notification would otherwise stay while nothing can run.
     */
    void awaitScreen() {
        if (localScreen() != null) return;
        stopSchedules();
        if (!Edition.ON_DEMAND_SERVICE && !Prefs.staysUp(this)) CoreService.release();
        main.post(workNotice::update); // (one that stays no longer says that phone control is off)
    }

    /**
     * What starts runs while the user isn't in Buddy, as the screen service's start did at 2.9.1: scheduled tasks'
     * alarms set again and the events that start runs heard from now on, then a few seconds later the sessions from
     * outside that the user switched on (Claude's Remote Control, Codex's remote session, the SSH server into Buddy's
     * Linux). With Phone control on, only while its service is connected.
     *
     * Buddy Code's service holds for each of these that is switched on, from here on: after a restart of the phone
     * Android lets it start only for a moment, so it doesn't wait for the servers themselves.
     */
    void startSchedules() {
        if (Edition.ON_DEMAND_SERVICE) {
            if (!CoreService.denied()) CoreService.sayNothing(this); // (an earlier process's: what waits says so again)
            WebDevices.hold(this);
            Tailnet.hold(this);
            OutsideSessions.holdTerminalTools(this);
            Events.hold(this, null);
            // (these let go by themselves when they can't start)
            if (Prefs.sshServer(this)) CoreService.need(this, CoreService.Why.SSH, "ssh", getString(R.string.core_why_ssh));
            if (Prefs.remoteSession(this)) CoreService.need(this, CoreService.Why.REMOTE, "claude",
                    getString(R.string.core_why_remote, "Claude Code"));
            if (Prefs.codexRemote(this)) CoreService.need(this, CoreService.Why.REMOTE, "codex",
                    getString(R.string.core_why_remote, "Codex"));
        }
        WatchLink.start(this);
        Schedules.serviceStarted(this);
        Events.start(this);
        main.removeCallbacks(remotes);
        main.postDelayed(remotes, 4000);
    }

    /**
     * Phone control is on and its service is gone: Buddy's own chats are refused until it is back, so nothing else
     * runs agents on the phone either, as when the service ended at 2.9.1.
     */
    private void stopSchedules() {
        Events.stop(this);
        main.removeCallbacks(remotes);
        RemoteSession.stop();
        SshServer.stop();
        CodexRemote.stop();
    }

    private final Runnable remotes = () -> {
        if (Schedules.noScreen(this) && !SetupState.aside()) return; // (Phone control went on without its service meanwhile)
        RemoteSession.ensure(this);
        SshServer.ensure(this);
        CodexRemote.ensure(this);
    };

    /** The Remote Control sessions once more: those that are on and don't run start (ServerKey). */
    void remotesAgain() {
        main.post(remotes);
    }

    void newServerToken() {
        server.newToken();
    }

    /** A chat screen opened or closed: a card waiting in the chat screens has its notification only while out of sight. */
    void viewChanged() {
        inline.viewChanged();
    }

    /**
     * Keeps the process alive without the screen service (Phone control off): every Buddy screen, run start and
     * wake-up that Android lets start a foreground service calls this, and a refusal is kept for Check Buddy. With
     * Phone control on, Buddy runs as it always has: its accessibility service keeps the process, and runs wait for it.
     *
     * In Buddy Code the service runs only for a reason (CoreService.need): here it is asked for again when Android
     * refused it and the reason still stands.
     */
    void keepRunning() {
        if (Edition.ON_DEMAND_SERVICE) CoreService.retry(this);
        else if (Prefs.staysUp(this) || localScreen() == null && (!Prefs.accessWanted(this) || SetupState.aside())) CoreService.ensure(this);
    }

    /** The user's switch for phones that close Buddy in the background (they are in Buddy now, so its service may start). */
    void stayUp(boolean on) {
        Prefs.setStaysUp(this, on);
        if (on) keepRunning();
        else if (localScreen() != null || Prefs.accessWanted(this) && !SetupState.aside()) CoreService.release(); // (as CoreService decides)
        workNotice.update();
    }

    void runOnMain(Runnable r) {
        main.post(r);
    }

    Handler mainHandler() {
        return main;
    }

    void outsideChanged() {
        workNotice.update();
    }

    /** The screen layer connected now, or null: chats go on without one. */
    ScreenLayer screen() {
        return screen;
    }

    /** The same, if it is this app's own service, which keeps the process, the microphone and the screen on; else null. */
    ScreenLayer localScreen() {
        ScreenLayer s = screen;
        return s != null && s.local() ? s : null;
    }

    /** The screen layer's own cards, over any app; null without a layer, or with one that has none. */
    Cards screenCards() {
        ScreenLayer s = screen;
        return s == null ? null : s.cards();
    }

    /** Where cards show: over any app, else in the chat screens. */
    Cards cards() {
        Cards c = screenCards();
        return c == null ? inline : c;
    }

    String controlRevoked() {
        return RunControl.revoked();
    }

    String awaitResume(String tool, boolean phone) throws InterruptedException {
        return RunControl.awaitResume(tool, phone);
    }

    /** RunControl's time (elapsedRealtime, which counts deep sleep too) and later work, on the main thread. */
    final class MainClock implements RunControl.Clock {
        @Override
        public long now() {
            return android.os.SystemClock.elapsedRealtime();
        }

        @Override
        public void later(Runnable r, long ms) {
            mainHandler().postDelayed(r, ms);
        }

        @Override
        public void cancel(Runnable r) {
            mainHandler().removeCallbacks(r);
        }
    }

    /**
     * What a pause and Stop do in every app, with or without the screen service: a note in the chat at work, a toast,
     * the work notice, live voice ended, and Stop's end of every chat.
     */
    final class RunEffects implements RunControl.Listener {
        @Override
        public boolean mayPauseForBrowser(String key) {
            // not while a card waits, nor while they do what a question asks in the page (ask with browser_highlight):
            // the touch is them doing their part
            if (cards().confirming() || Browser.marks(key) != null) return false;
            // only when an agent works in this very tab: signing in from Settings mustn't hold up another chat
            Sessions.Session ses = Browser.USER.equals(key) ? null : ChatHub.get(BuddyCore.this).sessions.find(key);
            return Browser.agentBusy(key) && (ses == null || ses.running);
        }

        @Override
        public boolean runsGoing() {
            return ChatHub.get(BuddyCore.this).runningCount() > 0;
        }

        @Override
        public void paused(boolean browser, int note, int toast) {
            CodexLive.end(getString(R.string.live_ended_paused)); // the user takes over: the live call ends
            note(browser ? R.string.browser_paused_note : note);
            workNotice.update();
            android.widget.Toast.makeText(BuddyCore.this, browser ? R.string.browser_paused_toast : toast,
                    android.widget.Toast.LENGTH_SHORT).show();
            drawChats();
        }

        @Override
        public void pauseEnded() {
            workNotice.update();
            drawChats();
            Triggers.get(BuddyCore.this).wake(); // rule runs wait while paused
        }

        @Override
        public void resumed() {
            if (screen != null) screen.control(ScreenLayer.RESUME, null);
            note(R.string.service_resumed_note);
        }

        @Override
        public void expired() {
            android.widget.Toast.makeText(BuddyCore.this, R.string.service_pause_expired,
                    android.widget.Toast.LENGTH_LONG).show();
        }

        @Override
        public void stopped() {
            if (screen != null) screen.control(ScreenLayer.STOP, null); // (first: the steps on the phone end before anything else)
            CodexLive.end(getString(R.string.live_ended_paused)); // the user took back control: no voice either
            ChatHub.get(BuddyCore.this).stopAll();
            android.widget.Toast.makeText(BuddyCore.this, R.string.service_stopped_toast,
                    android.widget.Toast.LENGTH_SHORT).show();
        }

        @Override
        public void allowed() {
            if (screen != null) screen.control(ScreenLayer.ALLOW, null);
        }

        @Override
        public void pauseStopped() {
            if (screen != null) screen.control(ScreenLayer.STOP, ScreenLayer.IN_PAUSE);
        }

        @Override
        public void runsEnded() {
            if (screen != null) screen.control(ScreenLayer.RUNS_ENDED, null);
        }

        /**
         * With the screen in another app the open chats say that they are paused, with Continue (ChatActivity). Posted, as
         * a pause can end while the hub is telling them of something else.
         */
        private void drawChats() {
            ScreenLayer s = screen;
            if (s != null && !s.local()) main.post(() -> ChatHub.get(BuddyCore.this).changed());
        }

        /** A line in the chat the pause is about (RunControl.pausedChat): else the one that works now, if one does. */
        private void note(int text) {
            ChatHub hub = ChatHub.get(BuddyCore.this);
            String chat = RunControl.pausedChat();
            Sessions.Session ses = chat == null ? hub.latestRunning() : chat.isEmpty() ? null : hub.sessions.find(chat);
            if (ses != null) hub.note(ses, Kind.STEP, getString(text));
        }
    }

    void onToolActivity(String tool, boolean background) {
        final String chat = McpServer.CALLER_CHAT.get(); // (known on this thread only)
        main.post(() -> ChatHub.get(this).onToolActivity(chat));
        ScreenLayer s = screen;
        if (s != null) s.onToolActivity(tool, background);
    }

    void showActivity(String text, String tab) {
        ScreenLayer s = screen;
        if (s != null) s.showActivity(text, tab);
    }

    void showStatus(String text) {
        ScreenLayer s = screen;
        if (s != null && s.showStatus(text)) return;
        String id = McpServer.CALLER_CHAT.get();
        main.post(() -> {
            ChatHub hub = ChatHub.get(this);
            Sessions.Session chat = id == null ? null : hub.sessions.find(id);
            if (chat != null) {
                chat.status = text;
                hub.changed();
            }
        });
    }

    private void screenChangedByUser() {
        if (screen != null) RunControl.screenChanged();
    }

    // ------------------------------------------------------- MCP handler

    @Override
    public JSONArray listTools() throws JSONException {
        Sessions.Session lite = Lite.caller(this); // a small model's chat: a dozen tools, more on request
        JSONArray all = ToolSwitch.filter(this, tools.list()); // (the ones the user turned off aren't offered)
        return Tools.forAgent(lite != null ? Lite.filter(all, lite) : all);
    }

    @Override
    public JSONObject callTool(String name, JSONObject args) throws Exception {
        return tools.call(name, args);
    }

    @Override
    public java.io.File attachment(String id) {
        return Attachments.file(this, id);
    }

    @Override
    public void onEvent(final JSONObject event) {
        if ("buddy_pong".equals(event.optString("type"))) {
            Prefs.setHelperStatus(this, event.optString("text"));
            Prefs.setHelperVersion(this, event.optInt("helper", 1));
            if (event.has("signed")) Prefs.setSignedAgents(this, event.optString("signed"));
            org.json.JSONArray lm = event.optJSONArray("claude_models");
            if (lm != null && lm.length() > 0) {
                Prefs.setClaudeModels(this, lm.toString(), event.optString("claude_default"));
                Models.set("claude", lm.toString());
                Models.setClaudeDefault(event.optString("claude_default"));
            }
            org.json.JSONArray cm = event.optJSONArray("codex_models");
            if (cm != null && cm.length() > 0) {
                Prefs.setCodexModels(this, cm.toString());
                Models.set("codex", cm.toString());
            }
            org.json.JSONArray om = event.optJSONArray("opencode_models");
            if (om != null && om.length() > 0) {
                Prefs.setOpencodeModels(this, om.toString());
                Models.set("opencode", om.toString());
            }
            org.json.JSONArray am = event.optJSONArray("agy_models");
            if (am != null && am.length() > 0) {
                Prefs.setAgyModels(this, am.toString());
                Models.set("agy", am.toString());
            }
            org.json.JSONArray gm = event.optJSONArray("grok_models");
            if (gm != null && gm.length() > 0) {
                Prefs.setGrokModels(this, gm.toString());
                Models.set("grok", gm.toString());
            }
            org.json.JSONArray pm = event.optJSONArray("copilot_models");
            if (pm != null && pm.length() > 0) {
                Prefs.setCopilotModels(this, pm.toString());
                Models.set("copilot", pm.toString());
            }
            org.json.JSONArray im = event.optJSONArray("pi_models");
            if (im != null && im.length() > 0) {
                Prefs.setPiModels(this, im.toString());
                Models.set("pi", im.toString());
            }
            org.json.JSONArray vm = event.optJSONArray("vibe_models");
            if (vm != null && vm.length() > 0) {
                Prefs.setVibeModels(this, vm.toString());
                Models.set("vibe", vm.toString());
            }
            org.json.JSONArray um = event.optJSONArray("muse_models");
            if (um != null && um.length() > 0) {
                Prefs.setMuseModels(this, um.toString());
                Models.set("muse", um.toString());
            }
            org.json.JSONArray hm = event.optJSONArray("hermes_models");
            if (hm != null && hm.length() > 0) {
                Prefs.setHermesModels(this, hm.toString());
                Models.set("hermes", hm.toString());
            }
            return;
        }
        String t = event.optString("type");
        if ("buddy_procs".equals(t) || "buddy_recent".equals(t) || "buddy_transcript".equals(t)) {
            main.post(() -> ChatHub.get(this).onMonitorEvent(event));
            return;
        }
        main.post(() -> ChatHub.get(this).onEvent(event));
    }

    /**
     * Waits up to ms for a question's answer. Gives up sooner when the agent stops waiting (its tool call timed out or
     * it was stopped): a card nobody waits for would keep blocking every tap. Also as soon as stop has something to
     * say (see askQuestion).
     */
    private static boolean awaitAnswer(CountDownLatch done, long ms, java.util.function.Supplier<String> stop)
            throws InterruptedException {
        java.util.function.BooleanSupplier gone = McpServer.CALLER_GONE.get();
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (done.await(1, TimeUnit.SECONDS)) return true;
            if (gone != null && gone.getAsBoolean()) return false;
            if (stop != null && stop.get() != null) return false;
        }
        return false;
    }

    /** How a card that approved itself (a notification rule's countdown ran out) answers the agent. */
    static final String AUTO_APPROVED = "APPROVED after the countdown: the user didn't stop it, though they may not be "
            + "watching. Go ahead with this, and only this.";

    /** How a message that needs no card (a notification rule set to "Don't ask") is approved, after the second check. */
    static final String RULE_APPROVED = "APPROVED by the user's rule: it sends messages without asking them, and a second "
            + "AI checked this one against the rule. Nobody may be watching. Go ahead with this, and only this.";

    /** Was it approved without the user (a rule's countdown, or its "Don't ask")? Such an OK covers sending only. */
    static boolean selfApproved(String answer) {
        return AUTO_APPROVED.equals(answer) || RULE_APPROVED.equals(answer);
    }

    /** A rule set to "Don't ask" let this through: the chat says so. */
    private void noteRuleApproved(String chat, String summary) {
        runOnMain(() -> {
            ChatHub hub = ChatHub.get(this);
            Sessions.Session s = chat == null ? null : hub.sessions.find(chat);
            if (s != null) hub.note(s, Kind.STEP, getString(R.string.card_note_rule_approved, summary.trim()));
        });
    }

    /** Blocks the calling (tool) thread until the user answers the card. */
    String askConfirm(final String summary) throws InterruptedException {
        return askConfirm(summary, false);
    }

    /**
     * How an approval in a notification rule's run answers when the user isn't there: such a run doesn't wait on
     * them (everything else would wait behind it).
     */
    static final String NOT_NOW = "NOT ANSWERED: the user isn't answering right now, and a notification rule's run doesn't "
            + "wait for them. Don't do it; say in your last reply what you wanted to do. For a message, use "
            + "reply_notification instead: Buddy keeps the reply for them.";

    /** askRuleReply: the user didn't answer in time, so the reply goes to their Waiting list (the rest: why). */
    static final String LATER = "LATER:";
    /** askRuleReply: the conversation moved on while the card waited. */
    static final String STALE = "STALE";
    private static final String TIMED_OUT = "\u0000timed out";

    /**
     * How many cards of a chat wait for the user now (a chat with a team has its members' too): the one notification
     * on a locked phone goes only once none waits.
     */
    private static final java.util.Map<String, Integer> openCards = new java.util.HashMap<>();

    /** Does a card of this chat wait for the user now? (the team's Screens tab puts that member first) */
    static synchronized boolean cardWaiting(String chat) {
        return openCards.containsKey(String.valueOf(chat));
    }

    /** Does a card keep the calling tool from touching anything now? offScreen: it works off the phone's screen (ScreenTurn). */
    boolean cardHolds(boolean offScreen) {
        return ScreenTurn.cardHolds(cards().confirming(), offScreen, Helpers.cardChat(this, McpServer.CALLER_CHAT.get()),
                BuddyCore::cardWaiting);
    }

    private static synchronized int cardsOpen(String chat, int by) {
        String k = String.valueOf(chat);
        int n = Math.max(0, (openCards.containsKey(k) ? openCards.get(k) : 0) + by);
        if (n == 0) openCards.remove(k);
        else openCards.put(k, n);
        return n;
    }

    /**
     * As above. canAuto: the card may approve itself when its chat is a notification rule's run with a countdown
     * (sending a message may; paying, buying or deleting never does). In a rule's run the card waits a minute at most
     * after its countdown, and not at all while the phone is locked: then the answer is NOT_NOW.
     */
    String askConfirm(final String summary, boolean canAuto) throws InterruptedException {
        final String chat = McpServer.CALLER_CHAT.get();
        // a helper only looks things up: no card for it, whatever the step
        if (Helpers.lookOnly(this, chat)) return "DENIED: " + Helpers.refuse("sending, posting, buying, deleting or changing things");
        boolean rule = Triggers.ruleRun(chat);
        int cd = canAuto ? Triggers.countdown(chat) : 0;
        boolean now = canAuto && Triggers.instant(chat); // the rule's "Don't ask": no card when the second check agrees
        String shown = summary;
        if (cd > 0 || now) { // a second agent checks it against the rule first; if it objects, the card waits for the user
            showStatus(getString(R.string.rules_status_checking));
            String why = Triggers.review(this, chat, summary);
            if (why != null) {
                cd = 0;
                now = false;
                shown = getString(R.string.tools_card_detail, summary, why);
            }
        }
        String first = canAuto ? Triggers.first(this, chat) : null; // (then neither the countdown nor "Don't ask" counts)
        if (first != null) shown = getString(R.string.tools_card_detail, summary, first);
        if (now) {
            noteRuleApproved(chat, summary);
            return RULE_APPROVED;
        }
        if (rule && cd == 0 && Triggers.locked(this)) return NOT_NOW;
        // (a team member's or a working sub-agent's: in the chat the user talks to, saying who wants it)
        String answer = card(Helpers.cardText(this, chat, shown), Helpers.cardChat(this, chat), cd,
                rule ? (cd + 60) * 1000L : Math.max(5 * 60_000L, (cd + 60) * 1000L), null);
        if (first != null) Triggers.answered(this, chat, answer);
        if (!TIMED_OUT.equals(answer)) return answer;
        return rule ? NOT_NOW : "DENIED: the user did not answer within 5 minutes. Do not do it.";
    }

    /**
     * A notification rule's reply, for the user's OK, without making everything else wait on them: a countdown card
     * after the second check (no card at all when the rule says "Don't ask"), or else a card that waits a minute at
     * most, and only while the phone is in use.
     * Returns askConfirm's answers, LATER + the second check's objection ("" if none) when the user didn't answer in
     * time, or STALE when stale turns true first (they wrote again, or the user answered them).
     */
    String askRuleReply(String summary, String chat, java.util.function.BooleanSupplier stale) throws InterruptedException {
        int cd = Triggers.countdown(chat);
        boolean now = Triggers.instant(chat);
        String first = Triggers.first(this, chat); // (then neither the countdown nor "Don't ask" counts)
        String shown = first == null ? summary : getString(R.string.tools_card_detail, summary, first), why = first == null ? "" : first;
        if (cd > 0 || now) {
            showStatus(getString(R.string.rules_status_checking));
            String objection = Triggers.review(this, chat, summary);
            if (objection != null) {
                cd = 0;
                now = false;
                why = objection;
                shown = getString(R.string.tools_card_detail, summary, objection);
            }
        }
        if (stale.getAsBoolean()) return STALE;
        if (now) {
            noteRuleApproved(chat, summary);
            return RULE_APPROVED;
        }
        if (cd == 0 && Triggers.locked(this)) return LATER + why;
        String answer = card(shown, chat, cd, (cd + 60) * 1000L, stale);
        if (TIMED_OUT.equals(answer)) return LATER + why;
        Triggers.answered(this, chat, answer);
        return answer;
    }

    /** A yes from a watch while the phone is locked (Card.whileLocked), which the user allowed for that watch. */
    static final String LOCKED_APPROVED = "APPROVED by the user from their watch; the phone is locked, so do only what needs "
            + "no screen. For a step on the phone's screen, ask again once it is unlocked.";

    /** Pick the presenter and its notification together. The screen may have connected since the tool called. */
    private void showCard(Cards.Card card, String key, String from) {
        main.post(() -> {
            Cards host = cards();
            host.showFrom(card, key, from);
            if (host.ownsNotices()) Triggers.approvalShown(this, card, card.countdown,
                    card.options == null, card.open ? card.options : null);
        });
    }

    /**
     * What came of a card that was not to be shown: it would have asked for a step of a call that ended just then, as the
     * app that lends the screen doesn't answer (ScreenLayer.cardComing).
     */
    private static final String NOT_ASKED = "NOT ANSWERED: the app that lends the phone's screen isn't answering, so the "
            + "user wasn't asked. Don't do it.";

    /**
     * Shows an approval card and waits for its answer, at most waitMs (TIMED_OUT, or sooner when the agent stops
     * waiting) or until stale turns true (STALE); the card is then taken down. countdown: seconds after which it
     * approves itself (0: none).
     */
    private String card(String said, String chat, int countdown, long waitMs, java.util.function.BooleanSupplier stale)
            throws InterruptedException {
        final String text = SeenText.of(said); // (as the card has it)
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Boolean> answer = new AtomicReference<>();
        final AtomicReference<String> change = new AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean auto = new java.util.concurrent.atomic.AtomicBoolean();
        final int touches = cardTouches;
        final Cards.ConfirmCallback cb = new Cards.ConfirmCallback() {
            @Override
            public void onAnswer(boolean approved, String wanted) {
                answer.set(approved);
                change.set(wanted);
                done.countDown();
            }

            @Override
            public void onAutoApproved() {
                auto.set(true);
                onAnswer(true, null);
            }
        };
        // from outside Buddy: the card says which computer asks, and Stop on that session denies it
        final String key = OutsideSessions.outsideCaller();
        final String from = McpServer.CALLER_REMOTE.get();
        final String run = McpServer.CALLER_RUN.get(); // (a card never outlives the run that asks)
        final boolean phoneOnly = WebDevices.cardShown(text); // (before it shows: a paired browser never sees it)
        final Cards.Card card = new Cards.Card(text, null, chat, cb, true, countdown);
        card.inBuddyOnly = phoneOnly;
        final ScreenLayer layer = screen(); // (the same one hears of its end)
        card.smallScreen = layer != null && !layer.local() && Cards.screenStep();
        card.onScreen = Cards.onScreen();
        if (layer != null && !layer.cardComing()) {
            if (phoneOnly) main.post(() -> WebDevices.cardGone(text));
            return NOT_ASKED;
        }
        showCard(card, key, from);
        cardsOpen(chat, 1);
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(this, CoreService.Why.CARD, "" + card.id, getString(R.string.core_why_card));
        String ended = null;
        try {
            java.util.function.BooleanSupplier gone = McpServer.CALLER_GONE.get();
            long end = System.currentTimeMillis() + waitMs;
            while (ended == null && !done.await(1, TimeUnit.SECONDS)) {
                if (stale != null && stale.getAsBoolean()) ended = STALE;
                else if (System.currentTimeMillis() >= end || McpServer.over(run) || gone != null && gone.getAsBoolean()) ended = TIMED_OUT;
            }
            if (ended == null && McpServer.over(run)) ended = TIMED_OUT; // (answered just as it was stopped)
        } finally {
            if (done.getCount() != 0) main.post(() -> cards().cancelConfirm(cb));
            if (phoneOnly) main.post(() -> WebDevices.cardGone(text));
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(this, CoreService.Why.CARD, "" + card.id);
            if (cardsOpen(chat, -1) == 0) Triggers.approvalDone(this, chat);
            if (layer != null) layer.control(ScreenLayer.CARD_CLOSED, null);
        }
        if (cardTouches != touches) screenChangedByUser(); // they used the screen meanwhile: ids may be stale
        if (ended != null) return ended;
        if (auto.get()) return AUTO_APPROVED;
        if (change.get() != null) {
            return "CHANGES REQUESTED by the user: \u201c" + change.get() + "\u201d. Don't do it as it was; "
                    + "make these changes (for example, rewrite the text), then call confirm again with the "
                    + "updated version and wait for the answer.";
        }
        String stopped = key == null || Boolean.TRUE.equals(answer.get()) ? null : OutsideSessions.outsideStopped(key);
        if (stopped != null) return stopped; // denied by the user's Stop on the whole session, not just this card
        return Boolean.TRUE.equals(answer.get())
                ? card.whileLocked ? LOCKED_APPROVED : "APPROVED by the user. Go ahead."
                : "DENIED by the user. Do not do it; ask what they want instead.";
    }

    /** How every answer to a tool begins that opened nothing, as only the user's tap could and it didn't come. */
    static final String NOT_STARTED = "NOT STARTED: ";
    /** handOff: Buddy can open the screen itself after all. */
    static final String GO_AHEAD = "GO AHEAD";

    /**
     * A tool's step that opens a screen while Android lets Buddy open none (Foreground.launch): a card with Continue and
     * Cancel in the chat, and a notification while that is out of sight, whose tap does the same as Continue. It
     * approves nothing: what needs the user's OK was asked before. Blocks the calling (tool) thread until the job's
     * screen is open (null) or Buddy can open it itself (GO_AHEAD); else nothing was started, and this is why, for the
     * agent. It waits 5 minutes, a minute in a notification rule's run and not at all in one while the phone is locked,
     * and no longer than the run that asks. what: what the tap does, for the user. chat: the calling chat.
     */
    String handOff(PhoneToolActivity.Job job, String what, String chat) throws InterruptedException {
        final boolean rule = Triggers.ruleRun(chat);
        if (rule && Triggers.locked(this)) return NOT_STARTED + "it needs the user's tap, the phone is locked, and a "
                + "notification rule's run doesn't wait for them. Say in your last reply what you wanted to do.";
        final String key = OutsideSessions.outsideCaller(), from = McpServer.CALLER_REMOTE.get();
        final String run = McpServer.CALLER_RUN.get(); // (as card's: it never outlives the run that asks)
        final java.util.function.BooleanSupplier gone = McpServer.CALLER_GONE.get();
        final Cards.ConfirmCallback cb = (go, none) -> job.tap.answer(go);
        // a team member's or a working sub-agent's: in the chat the user talks to, under its name
        final Sessions.Session s = chat == null ? null : ChatHub.get(this).sessions.find(chat);
        final Cards.Card card = new Cards.Card(s == null || s.parent.isEmpty() ? what : s.title + "\n" + what, null,
                Helpers.cardChat(this, chat), cb, true, 0);
        card.handOff = job.screen(this);
        card.inBuddyOnly = true;
        final ScreenLayer layer = screen(); // (the same one hears of its end)
        if (layer != null && !layer.cardComing()) return NOT_STARTED + "the app that lends the phone's screen isn't answering.";
        main.post(() -> inline.showFrom(card, key, from));
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(this, CoreService.Why.CARD, "" + card.id, getString(R.string.core_why_card));
        final TapWait.End end;
        try {
            end = job.tap.await(rule ? 60_000L : 5 * 60_000L,
                    () -> McpServer.over(run) || gone != null && gone.getAsBoolean());
        } finally {
            main.post(() -> inline.cancelConfirm(cb));
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(this, CoreService.Why.CARD, "" + card.id);
            if (layer != null) layer.control(ScreenLayer.CARD_CLOSED, null);
        }
        if (end == TapWait.End.OPENED) return null;
        if (end == TapWait.End.DIRECT) return GO_AHEAD;
        String stopped = key == null ? null : OutsideSessions.outsideStopped(key);
        if (stopped != null) return stopped; // (the user's Stop on the whole session closed the card)
        return NOT_STARTED + (end == TapWait.End.CLOSED
                ? "the user closed the card that asked for their tap. Don't try it again unless they ask for it."
                : "it needs the user's tap, as Buddy isn't open on their screen, and they didn't tap within "
                + (rule ? "a minute" : "5 minutes") + ". Don't try again by yourself; say in your reply what you wanted to do.");
    }

    /**
     * Blocks the calling (tool) thread until the user picks an option or types an answer. handsOn: the
     * user has a step to do on the screen first (the question comes with marks): the card waits next to the bubble
     * instead of opening over the screen. stepDone (may be null) says once Buddy saw them do that step: then the
     * question closes without waiting for an answer. look: the tool the agent reads again with what the user may have
     * changed meanwhile, or null when there is nothing it could read.
     */
    String askQuestion(final String question, final java.util.List<String> options, boolean handsOn,
                       java.util.function.Supplier<String> stepDone, String look) throws InterruptedException {
        return askQuestion(question, options, handsOn, stepDone, look, true);
    }

    /** skip: false for a question whose own options say "not now" (see Cards.Card.noSkip). */
    String askQuestion(final String asked, final java.util.List<String> options, boolean handsOn,
                       java.util.function.Supplier<String> stepDone, String look, boolean skip) throws InterruptedException {
        final String question = SeenText.of(asked); // (as the card has it)
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Boolean> picked = new AtomicReference<>();
        final AtomicReference<String> answer = new AtomicReference<>();
        final String chat = McpServer.CALLER_CHAT.get();
        boolean rule = Triggers.ruleRun(chat);
        if (rule && Triggers.locked(this)) {
            return "NO ANSWER: the user isn't on the phone right now, and a notification rule's run doesn't wait for "
                    + "them. Don't guess; say in your last reply what you need to know.";
        }
        final int touches = cardTouches;
        final Cards.ConfirmCallback cb = (fromButton, text) -> {
            picked.set(fromButton);
            answer.set(text);
            done.countDown();
        };
        final String key = OutsideSessions.outsideCaller();
        final String from = McpServer.CALLER_REMOTE.get();
        final Cards.Card card = new Cards.Card(question, options, chat, cb, !handsOn, 0);
        card.inBuddyOnly = WebDevices.phoneOnly(question); // (a setup question)
        card.noSkip = !skip;
        final ScreenLayer layer = screen(); // (the same one hears of its end)
        if (layer != null && !layer.cardComing()) return NOT_ASKED;
        showCard(card, key, from);
        cardsOpen(chat, 1);
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(this, CoreService.Why.CARD, "" + card.id, getString(R.string.core_why_card));
        boolean answered;
        try {
            answered = awaitAnswer(done, rule ? 60_000L : 5 * 60_000L, stepDone);
        } finally {
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(this, CoreService.Why.CARD, "" + card.id);
            if (done.getCount() != 0) main.post(() -> cards().cancelConfirm(cb));
            if (cardsOpen(chat, -1) == 0) Triggers.approvalDone(this, chat);
            if (layer != null) layer.control(ScreenLayer.CARD_CLOSED, null);
        }
        boolean usedScreen = handsOn || cardTouches != touches;
        if (usedScreen) screenChangedByUser();
        if (!answered) {
            String step = stepDone == null ? null : stepDone.get();
            if (step != null) {
                return step + " Buddy saw it and closed the question for them."
                        + (look == null ? "" : " Call " + look + " before going on.");
            }
            return "NO ANSWER: the user did not answer within " + (rule ? "a minute" : "5 minutes")
                    + ". Don't guess; stop and ask in your reply.";
        }
        if (answer.get() == null) {
            String stopped = key == null ? null : OutsideSessions.outsideStopped(key);
            if (stopped != null) return stopped; // the user's Stop on the whole session closed it
            return "NO ANSWER: the user closed the question. Don't guess; stop and ask what they want.";
        }
        String then = usedScreen && look != null
                ? " The user may have changed the screen meanwhile: call " + look + " before going on." : "";
        return (Boolean.TRUE.equals(picked.get())
                ? "ANSWER: \u201c" + answer.get() + "\u201d"
                : "ANSWER (typed by the user): \u201c" + answer.get() + "\u201d") + then;
    }
}
