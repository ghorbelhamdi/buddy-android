package app.buddy.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Auto (issue #32): a chat set to it runs on the free agents the user has set up, in a fixed order, and moves on by
 * itself when one hits its limit. The routes and their order, the limits found (kept per route and account, for every
 * chat), the relay's 429s, a waiting chat's alarm and the words for all of it. What follows a limit is decided in
 * AutoPlan and done in ChatHub. Never a pay-per-use key, never a Claude or ChatGPT plan.
 */
final class Auto {
    private Auto() {
    }

    /** The rows of Auto's agents, in the order they come in until the user moves them. */
    static final String[] GROUPS = {"opencode", "agy", "copilot", "grok", "openrouter"};
    private static final String PREFS = "buddy_auto";

    /** The rows in the user's order (one order for every chat; the ticks are per chat). */
    static List<String> order(Context c) {
        List<String> out = new ArrayList<>();
        String saved = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("order", "");
        List<String> known = java.util.Arrays.asList(GROUPS);
        for (String g : saved.split(",")) if (known.contains(g) && !out.contains(g)) out.add(g);
        for (String g : GROUPS) if (!out.contains(g)) out.add(g); // (one added in a later version: at the end)
        return out;
    }

    static void setOrder(Context c, List<String> order) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("order", String.join(",", order)).apply();
    }

    /** Can this chat be set to Auto? Not a team's, a sub-agent's or member's, an incognito one or a rule's. */
    static boolean eligible(Context c, Sessions.Session s) {
        return s != null && s.parent.isEmpty() && !s.incognito && s.team == null && !Triggers.ruleChat(c, s.id);
    }

    /** The chat is set to Auto, and it can be. */
    static boolean applies(Context c, Sessions.Session s) {
        return s != null && s.auto && eligible(c, s);
    }

    /** Auto sends the chat's next message: the chat is on Auto, and no agent picked by hand waits for its work to end. */
    static boolean next(Context c, Sessions.Session s) {
        return applies(c, s) && s.nextAgent.isEmpty();
    }

    // ------------------------------------------------------------------ routes

    /** Every route, in the user's order of the rows, ticked as this chat has them (ses null: all ticked). */
    static List<AutoPlan.Route> routes(Context c, Sessions.Session ses) {
        List<AutoPlan.Route> out = new ArrayList<>();
        // OpenCode's free models: one route each, Big Pickle first (it answers fastest), then as OpenCode lists them
        boolean oc = SetupState.signedIn(c, "opencode");
        List<String[]> free = new ArrayList<>();
        if (oc) for (String[] m : Models.forBackend("opencode")) if (freeOpenCode(c, m[0])) free.add(m);
        for (int i = 0; i < free.size(); i++) {
            if (!"opencode/big-pickle".equals(free.get(i)[0])) continue;
            free.add(0, free.remove(i));
            break;
        }
        for (String[] m : free) {
            String id = m[0].substring(m[0].indexOf('/') + 1);
            String name = m[1] == null || m[1].isEmpty() || m[1].equals(m[0]) || m[1].equals(id) ? Models.readable(id) : m[1];
            // (an agent being updated isn't ready meanwhile: Auto goes on to another, AgentUpdates)
            out.add(new AutoPlan.Route("opencode:" + m[0], "opencode", "opencode", m[0], "OpenCode · " + name,
                    !AgentUpdates.updating("opencode"), false));
        }
        if (free.isEmpty()) out.add(new AutoPlan.Route("opencode", "opencode", "opencode", "", "OpenCode", false, false));
        // the agents' own free plans (their own models: a service can't be their default)
        out.add(agent(c, "agy", "Antigravity"));
        out.add(agent(c, "copilot", "GitHub Copilot"));
        out.add(agent(c, "grok", "Grok"));
        // OpenRouter's free models (":free"), through OpenCode or Pi
        boolean any = false;
        for (Providers.P p : Providers.all()) {
            if (p.off || !p.host().endsWith("openrouter.ai")) continue;
            String model = freeModel(p);
            String agent = model == null ? null : runner(c, p);
            if (agent == null) continue;
            any = true;
            out.add(new AutoPlan.Route("openrouter:" + p.id, "openrouter", agent, Providers.ref(p, model),
                    p.name + " · " + model.replaceAll(":free$", ""), !AgentUpdates.updating(agent), true));
        }
        if (!any) out.add(new AutoPlan.Route("openrouter", "openrouter", "opencode", "", "OpenRouter", false, true));
        if (ses != null) for (AutoPlan.Route r : out) r.on = !ses.autoOff.contains(r.group);
        List<AutoPlan.Route> sorted = new ArrayList<>(); // (the user's order of the rows; a row's own routes as built)
        for (String g : order(c)) for (AutoPlan.Route r : out) if (r.group.equals(g)) sorted.add(r);
        return sorted;
    }

    private static AutoPlan.Route agent(Context c, String agent, String name) {
        return new AutoPlan.Route(agent, agent, agent, "", name, SetupState.signedIn(c, agent) && !AgentUpdates.updating(agent), false);
    }

    /**
     * One of OpenCode's own models that costs nothing. Without an OpenCode account or Zen key it lists only its free
     * ones; with one, Zen's models billed to it are there too, and only the ones that cost nothing count (by the
     * price in OpenCode's catalogue, else by name: Big Pickle, "-free"). Until OpenCode's check has shown there is none (a list that timed out says nothing), only those count.
     */
    static boolean freeOpenCode(Context c, String id) {
        if (id == null || !id.startsWith("opencode/")) return false;
        if (Prefs.opencodeFreeOnly(c)) return true;
        Models.zenPrices(c);
        return Models.freeZen(id);
    }

    /** The service's free model Auto uses: its own pick when that is free, else the first free one offered. */
    private static String freeModel(Providers.P p) {
        String d = p.defaultModel();
        if (d.endsWith(":free")) return d;
        org.json.JSONArray m = p.offered();
        for (int i = 0; i < m.length(); i++) {
            String id = m.optJSONObject(i) == null ? "" : m.optJSONObject(i).optString("id");
            if (id.endsWith(":free")) return id;
        }
        return null;
    }

    /** The agent that runs a service's model for Auto: OpenCode, else Pi; null when neither is set up for it. */
    private static String runner(Context c, Providers.P p) {
        for (String a : new String[]{"opencode", "pi"}) if (SetupState.signedIn(c, a) && p.fits(a)) return a;
        return null;
    }

    static AutoPlan.Route find(List<AutoPlan.Route> routes, String key) {
        for (AutoPlan.Route r : routes) if (r.key.equals(key)) return r;
        return null;
    }

    /** The row's name in the sheets. */
    static String groupName(Context c, String group, List<AutoPlan.Route> routes) {
        switch (group) {
            case "opencode": return c.getString(R.string.auto_route_opencode);
            case "agy": return "Antigravity";
            case "copilot": return "GitHub Copilot";
            case "grok": return "Grok";
            default:
                for (AutoPlan.Route r : routes) {
                    Providers.P p = r.group.equals(group) && r.ready ? Providers.of(r.model) : null;
                    if (p != null) return c.getString(R.string.auto_route_service, p.name);
                }
                return c.getString(R.string.auto_route_service, "OpenRouter");
        }
    }

    /** Is any route set up (else Auto has nothing to run on)? */
    static boolean anyReady(Context c) {
        for (AutoPlan.Route r : routes(c, null)) if (r.ready) return true;
        return false;
    }

    /** The agent a new chat on Auto starts with: its first route's (one not at its limit first); null if none set up. */
    static String firstAgent(Context c) {
        List<AutoPlan.Route> routes = routes(c, null);
        AutoPlan.Route r = AutoPlan.next(routes, marks(c), new java.util.HashSet<>(), System.currentTimeMillis());
        if (r != null) return r.agent;
        for (AutoPlan.Route x : routes) if (x.ready) return x.agent;
        return null;
    }

    /** The route the chat stays with, the one that answered last; "" when the order of the list decides (autoAnew). */
    static String own(Sessions.Session s) {
        return s.autoAnew ? "" : s.autoRoute;
    }

    /** The route a message would go to now, or null: every ticked one is at its limit, or none is set up. */
    static AutoPlan.Route pick(Context c, Sessions.Session s) {
        return AutoPlan.start(routes(c, s), marks(c), own(s), System.currentTimeMillis());
    }

    // ------------------------------------------------------------------- marks

    /**
     * Who a route's limit belongs to: the agent's account (another account has its own), or the service. The account
     * is known only once a check has run since Buddy started (Account.email is "" until then, as after Auto's wake-up
     * alarm restarted Buddy): the last one seen is kept, so marks aren't looked up under "" and missed.
     */
    private static String owner(Context c, AutoPlan.Route r) {
        if (r.service) return "";
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Account a = Account.of(r.agent);
        String now = a.email;
        // (known: an account check has run since Buddy started, whatever it found)
        if (!now.isEmpty() || a.step == Account.Step.SIGNED_IN) {
            if (!now.equals(sp.getString("owner:" + r.agent, null))) sp.edit().putString("owner:" + r.agent, now).apply();
            return now;
        }
        return sp.getString("owner:" + r.agent, "");
    }

    private static String markKey(Context c, AutoPlan.Route r) {
        return "mark:" + r.key + "|" + owner(c, r);
    }

    /** Every route's limit found, by route key, for the accounts signed in now (main thread). */
    static Map<String, AutoPlan.Mark> marks(Context c) {
        Map<String, AutoPlan.Mark> out = new HashMap<>();
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (AutoPlan.Route r : routes(c, null)) {
            String v = sp.getString(markKey(c, r), null);
            if (v == null) continue;
            String[] p = v.split(",");
            try {
                out.put(r.key, new AutoPlan.Mark(Long.parseLong(p[0]), Long.parseLong(p[1]), "1".equals(p[2])));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** Keeps what AutoPlan marked (the marks of routes that aren't limited any more go). */
    static void saveMarks(Context c, List<AutoPlan.Route> routes, Map<String, AutoPlan.Mark> marks) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        long now = System.currentTimeMillis();
        for (AutoPlan.Route r : routes) {
            AutoPlan.Mark m = marks.get(r.key);
            if (m == null || !AutoPlan.limited(m, now)) e.remove(markKey(c, r));
            else e.putString(markKey(c, r), m.at + "," + m.until + "," + (m.timed ? "1" : "0"));
        }
        e.apply();
    }

    /** The agent's own count says nothing is left until "until": its routes are marked so (main thread). */
    static void markOut(Context c, String group, long until) {
        List<AutoPlan.Route> routes = routes(c, null);
        Map<String, AutoPlan.Mark> marks = marks(c);
        long now = System.currentTimeMillis();
        boolean any = false;
        for (AutoPlan.Route r : routes) {
            if (!r.group.equals(group) || !r.ready || AutoPlan.limited(marks.get(r.key), now)) continue;
            marks.put(r.key, new AutoPlan.Mark(now, until, true));
            any = true;
        }
        if (any) saveMarks(c, routes, marks);
    }

    // ----------------------------------------------------------- the relay's 429

    /** The latest 429 the relay got for a chat's run: {service id, Limits.Limit, when (wall clock)}. */
    private static final Map<String, Object[]> relayed = new java.util.concurrent.ConcurrentHashMap<>();

    /** A service answered a chat's request with 429 (the relay's thread). */
    static void relayLimited(String chat, String service, Map<String, List<String>> headers) {
        if (chat == null || service == null) return;
        long now = System.currentTimeMillis();
        relayed.put(chat, new Object[]{service, Limits.relay(headers, now), now});
    }

    /** A service answered a chat's request with 502, 503 or 529, overloaded (the relay's thread). */
    static void relayBusy(String chat, String service) {
        if (chat == null || service == null) return;
        relayed.put(chat, new Object[]{service, Limits.Limit.busy(), System.currentTimeMillis()});
    }

    /** The service answered a chat's request with something other than 429: its earlier 429 was retried past. */
    static void relayAnswered(String chat, String service) {
        if (chat == null || service == null) return;
        Object[] got = relayed.get(chat);
        if (got != null && service.equals(got[0])) relayed.remove(chat, got);
    }

    /**
     * The limit this run of the chat ended on, or null. A service's: a 429 the relay got in this run, its last answer
     * (agents retry one, so it counts only because the run then failed). An agent's: its own words in the run's errors.
     * Either way, a model that isn't available (issue #138) also moves the message on: the errors say so.
     */
    static Limits.Limit limitOf(Sessions.Session ses, AutoPlan.Route r, List<String> errors) {
        if (r == null) return null;
        long now = System.currentTimeMillis();
        if (r.service) {
            Object[] got = relayed.remove(ses.id);
            Providers.P p = Providers.of(r.model);
            if (got != null && p != null && p.id.equals(got[0]) && (Long) got[2] >= ses.runStartedAt) return (Limits.Limit) got[1];
        } else {
            for (String e : errors) {
                Limits.Limit l = Limits.of(r.agent, e, now);
                if (l != null) return l;
            }
        }
        for (String e : errors) if (Limits.unavailable(e)) return Limits.Limit.unavailable();
        return null;
    }

    // ------------------------------------------------------------------- words

    /** "7 days", "3 hours", "45 minutes", in the user's language. */
    static String about(long ms) {
        android.icu.text.MeasureFormat f = android.icu.text.MeasureFormat.getInstance(java.util.Locale.getDefault(),
                android.icu.text.MeasureFormat.FormatWidth.WIDE);
        long min = Math.max(1, (ms + 59_999) / 60_000);
        if (min >= 48 * 60) return f.format(new android.icu.util.Measure(Math.round(min / 1440.0), android.icu.util.MeasureUnit.DAY));
        if (min >= 60) return f.format(new android.icu.util.Measure(Math.round(min / 60.0), android.icu.util.MeasureUnit.HOUR));
        return f.format(new android.icu.util.Measure(min, android.icu.util.MeasureUnit.MINUTE));
    }

    /** The chip under a chat set to Auto: the route in use or next, or that it waits. */
    static String chip(Context c, Sessions.Session s) {
        if (s.autoWaitAt > 0 && !s.running) return c.getString(R.string.auto_chip_waiting);
        AutoPlan.Route r = s.running ? find(routes(c, s), s.autoRoute) : pick(c, s);
        return r == null ? c.getString(R.string.auto_name) : c.getString(R.string.auto_chip, r.name);
    }

    /** A row's state in the sheets: ready, at its limit (back when), not set up. */
    static String state(Context c, String group, List<AutoPlan.Route> routes, Map<String, AutoPlan.Mark> marks) {
        long now = System.currentTimeMillis(), back = Long.MAX_VALUE;
        boolean ready = false, untimed = false;
        for (AutoPlan.Route r : routes) {
            if (!r.group.equals(group) || !r.ready) continue;
            AutoPlan.Mark m = marks.get(r.key);
            if (!AutoPlan.limited(m, now)) return c.getString(R.string.auto_state_ready);
            ready = true;
            if (m.timed) back = Math.min(back, m.until);
            else untimed = true;
        }
        if (!ready) return c.getString(R.string.auto_state_not_set_up);
        if (untimed || back == Long.MAX_VALUE) return c.getString(R.string.auto_state_no_time);
        return c.getString(R.string.auto_state_back, about(back - now));
    }

    // ------------------------------------------------------------------- alarm

    private static PendingIntent alarm(Context c, String chat) {
        // its own address: a chat's schedule and its waiting are two alarms, told apart by their data
        Intent i = new Intent(c, Schedules.class).setAction(Schedules.ACTION_FIRE).setData(Uri.parse("buddy-auto:" + chat))
                .putExtra("id", chat).putExtra("auto", true);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The chat waits until at (wall clock): its alarm, which outlives Buddy's process and, set again, a restart. */
    static void arm(Context c, Sessions.Session s) {
        if (s.autoWaitAt <= 0) {
            cancel(c, s.id);
            return;
        }
        Schedules.setAlarm(c, Math.max(System.currentTimeMillis() + 1000, s.autoWaitAt), alarm(c, s.id));
    }

    static void cancel(Context c, String chat) {
        c.getSystemService(AlarmManager.class).cancel(alarm(c, chat));
    }
}
