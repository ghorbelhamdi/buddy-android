package app.buddy.assistant;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Auto's choices (issue #32), apart from Android so tools/limits-test.sh can check them on a computer: which route a
 * message goes to, what follows a limit (the next route, or a wait) and when a wait wakes up. Auto.java gathers the
 * routes and keeps the marks; ChatHub does what is decided here.
 */
final class AutoPlan {
    private AutoPlan() {
    }

    /**
     * One way to run a chat for free: an agent and the model it runs (never "" for OpenCode, whose default can be a
     * paid service). group: the row in the sheets ("opencode", "agy", "copilot", "grok", "openrouter"); OpenCode's
     * free models are one row with a route per model, tried in turn before another agent. on: ticked in the chat;
     * ready: set up on this phone.
     */
    static final class Route {
        final String key, group, agent, model, name;
        final boolean ready;
        boolean on = true;
        /** A service's model (through Buddy's relay): its limit is the relay's 429, not a text. */
        final boolean service;

        Route(String key, String group, String agent, String model, String name, boolean ready, boolean service) {
            this.key = key;
            this.group = group;
            this.agent = agent;
            this.model = model;
            this.name = name;
            this.ready = ready;
            this.service = service;
        }
    }

    /** A route found at its limit: when, and until when (timed false: it gave no time, and is tried after an hour). */
    static final class Mark {
        final long at, until;
        final boolean timed;

        Mark(long at, long until, boolean timed) {
            this.at = at;
            this.until = until;
            this.timed = timed;
        }

        static Mark of(Limits.Limit l, long now) {
            return l.timed ? new Mark(now, l.until, true) : new Mark(now, now + Limits.HOUR, false);
        }
    }

    static boolean limited(Mark m, long now) {
        return m != null && now < m.until;
    }

    /** The first ticked route that is set up, not at its limit and not tried for this message yet; null if none. */
    static Route next(List<Route> routes, Map<String, Mark> marks, Set<String> tried, long now) {
        for (Route r : routes) {
            if (r.on && r.ready && !limited(marks.get(r.key), now) && !tried.contains(r.key)) return r;
        }
        return null;
    }

    /**
     * Where a new message goes: the chat stays with the route "own" (the agent that answered last) while that one is
     * ticked, set up and not at its limit, even when one before it in the list is free again: each change of agent
     * starts a conversation anew. Else, or with own "" (the list is to decide), the first free one; null if none.
     */
    static Route start(List<Route> routes, Map<String, Mark> marks, String own, long now) {
        for (Route r : routes) {
            if (r.key.equals(own) && r.on && r.ready && !limited(marks.get(r.key), now)) return r;
        }
        return next(routes, marks, java.util.Collections.emptySet(), now);
    }

    /** What follows a limit: SWITCH (to the route "to", right away) or WAIT (until wakeAt). */
    static final class Outcome {
        static final int SWITCH = 1, WAIT = 2;
        final int kind;
        final Route to;
        /** WAIT: when to try again; and the route that gave the soonest time (null: none gave one). */
        final long wakeAt;
        final Route back;
        /** WAIT: some ticked route gave no time, so the wait tries again every hour. */
        final boolean hourly;
        /** WAIT: some ticked route was only overloaded (not marked), so the wait tries again in a minute. */
        final boolean busy;

        Outcome(int kind, Route to, long wakeAt, Route back, boolean hourly, boolean busy) {
            this.kind = kind;
            this.to = to;
            this.wakeAt = wakeAt;
            this.back = back;
            this.hourly = hourly;
            this.busy = busy;
        }
    }

    /**
     * The route "failed" hit its limit: it is marked (in marks), counted as tried for this message, and the message goes
     * to the next route, or, with none left, waits for the first one back. Overloaded (limit.busy): only counted as
     * tried, never marked, so the list can pick it again when it next decides, and a wait tries again in a minute.
     */
    static Outcome afterLimit(List<Route> routes, Map<String, Mark> marks, Set<String> tried, Route failed,
                              Limits.Limit limit, long now) {
        if (failed != null) {
            if (!limit.busy) marks.put(failed.key, Mark.of(limit, now));
            tried.add(failed.key);
        }
        Route to = next(routes, marks, tried, now);
        if (to != null) return new Outcome(Outcome.SWITCH, to, 0, null, false, false);
        return waiting(routes, marks, now);
    }

    /** Every ticked route is at its limit (or was tried): when to try again, and which one comes back first. */
    static Outcome waiting(List<Route> routes, Map<String, Mark> marks, long now) {
        long wake = Long.MAX_VALUE;
        Route back = null;
        boolean hourly = false, busy = false;
        for (Route r : routes) {
            if (!r.on || !r.ready) continue;
            Mark m = marks.get(r.key);
            long at = limited(m, now) ? m.until : now + Limits.MINUTE; // (tried for this message, not marked: soon)
            wake = Math.min(wake, at);
            if (m != null && m.timed && limited(m, now)) {
                if (back == null || m.until < marks.get(back.key).until) back = r;
            } else if (limited(m, now)) {
                hourly = true;
            } else {
                busy = true;
            }
        }
        if (wake == Long.MAX_VALUE) wake = now + Limits.HOUR; // (nothing ticked and set up: the chat checks hourly)
        return new Outcome(Outcome.WAIT, null, wake, back, hourly, busy);
    }
}
