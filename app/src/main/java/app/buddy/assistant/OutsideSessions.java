package app.buddy.assistant;

import android.content.Context;
import android.view.Display;

/**
 * The sessions outside Buddy that use its phone tools: an agent in this phone's own terminal, or on a paired computer.
 * They have no chat, so what the rest of Buddy needs to know of them is kept here, by the key their calls carry
 * (McpServer.CALLER_KEY): which are at work, their name on a card or a notice, and the user's Stop.
 *
 * Such a session can use the tools of an app without background mode too, so this is apart from background mode, which
 * decides whether one works on a hidden screen (BackgroundMode.onFor), and opens and closes that screen.
 */
final class OutsideSessions {
    /**
     * The hidden screen of sessions outside Buddy (an agent in Termux, or on a PC over Tailscale): they have no chat,
     * so they share this one (a paired computer's have one of their own, or one each by name: OutsideSlot), when the
     * user switched it on (Prefs.outsideBackground). It closes after OUTSIDE_IDLE_MS without a call. A step for the
     * user's own eyes brings its app to the real screen, and the session then works there until it calls
     * return_to_background or has been idle that long.
     */
    static final String OUTSIDE = "outside";
    /** The hidden screen of routines started from Settings → Routines (an outside screen: no chat of their own). */
    static final String ROUTINES = OUTSIDE + "-routines";
    private static final long OUTSIDE_IDLE_MS = 10 * 60_000L;
    /** When each outside screen's session last made a call, and which of them work on the real screen for now (see Background). */
    private static final java.util.Map<String, Long> outsideUsed = new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Set<String> outsideOnScreen = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private OutsideSessions() {
    }

    /** The outside session making this call (read on its thread), or null for a chat's agent. */
    static String outsideCaller() {
        String k = McpServer.CALLER_KEY.get();
        return outside(k) ? k : null;
    }

    /**
     * A hidden screen of sessions outside Buddy: OUTSIDE (this phone's own terminal), OUTSIDE-<computer>, or
     * OUTSIDE-<computer>-<name> (a session of it that named itself, see OutsideSlot).
     */
    static boolean outside(String key) {
        return key != null && (key.equals(OUTSIDE) || key.startsWith(OUTSIDE + "-"));
    }

    /** own: the calls of its own the asker is in (its own call doesn't make it busy). */
    static boolean idle(String key, int own) {
        java.util.concurrent.atomic.AtomicInteger busy = outsideBusy.get(key);
        if (busy != null && busy.get() > own) return false; // another call still going (a card waiting): it stays
        Long at = outsideUsed.get(key);
        return at == null || System.currentTimeMillis() - at > OUTSIDE_IDLE_MS;
    }

    /** An outside session working on the real screen (not its hidden one) now. */
    static boolean outsideWorkingOnRealScreen() {
        for (String k : outsideActive()) if (!outsideHidden(k)) return true;
        return false;
    }

    /** An outside session made a call: its hidden screen (or its turn on the real one) lasts a while longer. */
    static void outsideUsed(String key) {
        outsideUsed.put(key, System.currentTimeMillis());
    }

    /**
     * Hands the real screen back to background immediately, clearing real-screen activity unless a sibling call is
     * still in flight. Returns false if the session wasn't on the real screen or had already timed out.
     */
    static boolean returnToBackground(String key) {
        if (!outside(key)) return false;
        long now = System.currentTimeMillis();
        boolean[] returned = {false};
        boolean[] clearTurn = {false};
        outsideUsed.compute(key, (k, at) -> {
            java.util.concurrent.atomic.AtomicInteger b = outsideBusy.get(k);
            boolean other = b != null && b.get() > 1;
            boolean expired = !other && (at == null || now - at > OUTSIDE_IDLE_MS);
            if (!outsideOnScreen.remove(k) || expired) return at;
            returned[0] = true;
            clearTurn[0] = !other;
            return other ? at : null;
        });
        if (clearTurn[0]) ScreenTurn.forget(key);
        return returned[0];
    }

    /** An outside session counts as working (the Sessions tab, the "working" notification) this long after its last call. */
    static final long OUTSIDE_WORKING_MS = 60_000;
    /** After the user stops an outside session, its calls are refused this long (the agent should stop and ask). */
    private static final long OUTSIDE_STOP_MS = 60_000;
    private static final java.util.Map<String, Long> outsideStopped = new java.util.concurrent.ConcurrentHashMap<>();

    /** Each outside session's calls still going (one can wait minutes on a card or a phone command). */
    private static final java.util.Map<String, java.util.concurrent.atomic.AtomicInteger> outsideBusy =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** An outside session's call starts (+1) or ends (-1), around the whole call (Tools.call). */
    static void outsideCall(String key, int delta) {
        outsideBusy.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicInteger()).addAndGet(delta);
        if (delta < 0) slots.used(key, System.currentTimeMillis());
    }

    private static final OutsideSlot slots = new OutsideSlot();
    /** Computers whose pairing the user removed: a call of theirs that was still going does nothing more. */
    private static final java.util.Set<String> unpaired = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final OutsideSlot.Work WORK = new OutsideSlot.Work() {
        @Override
        public boolean busy(String key) {
            return !idle(key, 0) || outsideHidden(key) || outsideStopped(key) != null;
        }

        @Override
        public void freed(String key) {
            outsideUsed.remove(key);
            outsideBusy.remove(key);
            outsideOnScreen.remove(key);
        }
    };

    /**
     * A request of a paired computer's session (name: its X-Buddy-Screen, or null) comes in: null when it may go on,
     * else why not.
     */
    static String admit(String device, String name) {
        long now = System.currentTimeMillis();
        OutsideSlot.Answer a = slots.take(device, name, now, WORK);
        if (a == OutsideSlot.Answer.FULL) return OutsideSlot.FULL;
        if (a == OutsideSlot.Answer.IN) return null;
        if (name != null) return STOPPED;
        // one without a name keeps its connection and is told by its tools, as any stopped session
        long until = slots.stoppedUntil(device, now);
        if (until > 0) outsideStopped.put(OutsideSlot.key(device, null), until);
        return null;
    }

    /** The user removed a computer's pairing: its sessions end, as with their Stop, and their hidden screens close. */
    static void unpair(String device) {
        unpaired.add(device); // (first: a call that comes in now is refused, whatever its name)
        java.util.Set<String> keys = new java.util.HashSet<>(outsideUsed.keySet());
        keys.addAll(outsideBusy.keySet());
        keys.addAll(outsideOnScreen);
        keys.addAll(Hidden.hiddenChats());
        for (String k : keys) if (device.equals(OutsideSlot.device(k))) stopOutside(BuddyCore.get(), k);
        slots.forget(device);
    }

    /**
     * The outside sessions at work on the phone, most recent first: a call in the last minute, a call still going
     * (waiting on a card, say), or a hidden screen still open.
     */
    static java.util.List<String> outsideWorking() {
        return outsideSessions(true);
    }

    /** As above, without the ones whose only sign is an open screen: those really at work (notification, pager). */
    static java.util.List<String> outsideActive() {
        return outsideSessions(false);
    }

    /** Buddy Code: its service runs while these are at work (WorkNotice, which looks again every 15 s). Main thread. */
    static void hold(Context c, java.util.List<String> active) {
        for (String k : CoreService.holders(CoreService.Why.OUTSIDE)) // (TERMINAL_TOOLS is a switch's, not a session's)
            if (!TERMINAL_TOOLS.equals(k) && !active.contains(k)) CoreService.release(c, CoreService.Why.OUTSIDE, k);
        for (String k : active) CoreService.need(c, CoreService.Why.OUTSIDE, k, null); // (WorkNotice names them)
    }

    private static final String TERMINAL_TOOLS = "terminal tools";

    /** Buddy Code: the user's switch for that, in Settings or on a paired device's page. */
    static void setTerminalTools(boolean on) {
        Prefs.setTerminalTools(BuddyApp.context(), on);
        holdTerminalTools(BuddyApp.context());
    }

    /** Buddy Code: the switch that keeps Buddy reachable for agents in the user's own terminals, as it is set now. */
    static void holdTerminalTools(Context c) {
        if (Prefs.terminalTools(c)) CoreService.need(c, CoreService.Why.OUTSIDE, TERMINAL_TOOLS, c.getString(R.string.core_why_tools));
        else CoreService.release(c, CoreService.Why.OUTSIDE, TERMINAL_TOOLS);
    }

    private static java.util.List<String> outsideSessions(boolean withScreens) {
        long now = System.currentTimeMillis();
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (java.util.Map.Entry<String, Long> e : outsideUsed.entrySet())
            if (now - e.getValue() < OUTSIDE_WORKING_MS) keys.add(e.getKey());
        // (a call still going counts once the session has used the phone: browser_* calls alone don't touch it)
        for (java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicInteger> e : outsideBusy.entrySet())
            if (e.getValue().get() > 0 && outsideUsed.containsKey(e.getKey())) keys.add(e.getKey());
        if (withScreens) for (String k : Hidden.hiddenChats()) if (outside(k)) keys.add(k);
        // a stopped one isn't at work, even while a call it made before the Stop (a long wait) is still returning
        for (java.util.Map.Entry<String, Long> e : outsideStopped.entrySet()) if (e.getValue() > now) keys.remove(e.getKey());
        java.util.List<String> l = new java.util.ArrayList<>(keys);
        l.sort((a, b) -> Long.compare(outsideLastCall(b), outsideLastCall(a)));
        return l;
    }

    /**
     * An outside session that used the phone on the real screen within ms (and wasn't stopped): it may tap there again
     * after thinking a while, so the user's touch still pauses it (see AutoPause).
     */
    static boolean outsideOnRealScreenWithin(long ms) {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<String, Long> e : outsideUsed.entrySet()) {
            Long stop = outsideStopped.get(e.getKey());
            if (now - e.getValue() < ms && !outsideHidden(e.getKey()) && (stop == null || stop <= now)) return true;
        }
        return false;
    }

    /** Is this outside session among outsideActive() (without building that list)? */
    static boolean outsideIsActive(String key) {
        long now = System.currentTimeMillis();
        Long stop = outsideStopped.get(key);
        if (stop != null && stop > now) return false;
        Long used = outsideUsed.get(key);
        java.util.concurrent.atomic.AtomicInteger busy = outsideBusy.get(key);
        return used != null && (now - used < OUTSIDE_WORKING_MS || busy != null && busy.get() > 0);
    }

    /** When this outside session last made a call (0: never). */
    static long outsideLastCall(String key) {
        Long t = outsideUsed.get(key);
        return t == null ? 0 : t;
    }

    /** Does this outside session work on its hidden screen right now (rather than on the real one)? */
    static boolean outsideHidden(String key) {
        return Hidden.displayOf(key) != Display.DEFAULT_DISPLAY;
    }

    /** Who an outside session is: the paired computer ("PC · name" for one that named itself), or this phone's own terminal. */
    static String outsideName(Context c, String key) {
        if (OUTSIDE.equals(key)) return c.getString(R.string.outside_terminal);
        if (ROUTINES.equals(key)) return c.getString(R.string.routines_title);
        String id = OutsideSlot.device(key), name = OutsideSlot.name(key);
        String computer = computerName(c, id == null ? "" : id);
        return name == null ? computer : named(computer, name);
    }

    /** "PC · name", also on the cards of a session that gave itself a name. */
    static String named(String computer, String name) {
        return computer + " · " + name;
    }

    private static String computerName(Context c, String id) {
        String known = names.get(id); // asked on every repaint: the paired list is read once per computer
        if (known != null) return known;
        for (Tailnet.Device d : Tailnet.devices(c)) {
            if (!d.id.equals(id)) continue;
            names.put(id, d.name);
            return d.name;
        }
        String unknown = c.getString(R.string.outside_computer); // no longer paired: not looked up again
        names.put(id, unknown);
        return unknown;
    }

    /** Paired computers' names, by their id. */
    private static final java.util.Map<String, String> names = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The user stopped an outside session (the Sessions tab, or Stop on the "working" notification): its hidden screen
     * closes, its waiting cards are denied, and its calls are refused for a minute, which tells the agent to stop. The
     * same for sessions of its computer that the user doesn't see at work: the agent could go on as one of those.
     */
    static void stopOutside(BuddyCore svc, String key) {
        long until = System.currentTimeMillis() + OUTSIDE_STOP_MS;
        java.util.List<String> shown = outsideWorking();
        outsideStopped.put(key, until);
        final java.util.List<String> more = slots.stop(key, until, shown); // (nor does it come back as a new session)
        for (String k : more) outsideStopped.put(k, until);
        outsideUsed.remove(key);
        outsideOnScreen.remove(key);
        Hidden.close(svc, key);
        ScreenLayer screen = svc.screen();
        if (screen != null) screen.control(ScreenLayer.STOP, key);
        svc.runOnMain(() -> {
            svc.cards().denyFrom(key);
            for (String k : more) svc.cards().denyFrom(k);
            svc.outsideChanged();
        });
    }

    /** What a stopped outside session's call is told, or null when it isn't stopped. */
    static String outsideStopped(String key) {
        String device = OutsideSlot.device(key);
        if (device != null && unpaired.contains(device)) return STOPPED;
        Long until = outsideStopped.get(key);
        if (until == null) return null;
        if (System.currentTimeMillis() > until) {
            outsideStopped.remove(key);
            return null;
        }
        return STOPPED;
    }

    private static final String STOPPED = "STOPPED: the user stopped your work on the phone from Buddy. Don't use the phone "
            + "tools now; stop and ask the user what they want.";
}
