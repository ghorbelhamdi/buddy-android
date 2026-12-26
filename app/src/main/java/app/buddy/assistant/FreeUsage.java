package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * How much Auto's free agents have left, where the agent or service tells it without a message being spent: Copilot
 * (GitHub's quota for the signed-in account: chat requests a month), Antigravity (`agy usage --json`: the share of the
 * week left) and OpenRouter (free requests today, from its key check). OpenCode's free models and Grok don't say.
 * Kept per agent and account; an agent at 0 is marked in Auto until its reset, so Auto skips it before it fails.
 */
final class FreeUsage {
    private FreeUsage() {
    }

    /** One bar: the share used (0-100), what it says ("120 of 200 chat requests left") and when it resets (0: not said). */
    static final class Gauge {
        final int used;
        final String text;
        /** What it counts alone ("5-hour window"), where text is this and the share left; else null. */
        final String name;
        final long reset;

        Gauge(int used, String text, long reset) {
            this(used, text, reset, null);
        }

        Gauge(int used, String text, long reset, String name) {
            this.name = name;
            this.used = used;
            this.text = text;
            this.reset = reset;
        }
    }

    private static final long EVERY = 3 * 60_000L;
    private static volatile boolean busy;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("free_usage", Context.MODE_PRIVATE);
    }

    /** The row's bars (none when its agent doesn't say, isn't set up, or isn't read yet for this account). */
    static List<Gauge> gauges(Context c, String group) {
        List<Gauge> out = new ArrayList<>();
        if ("openrouter".equals(group)) {
            for (Providers.P p : Providers.all()) {
                if (p.off || !p.host().endsWith("openrouter.ai")) continue;
                out = openrouter(c, p.id);
                if (!out.isEmpty()) break;
            }
            return out;
        }
        String v = sp(c).getString(group, null);
        if (v == null) return out;
        try {
            JSONObject o = new JSONObject(v);
            if (!o.optString("account").equals(Account.of(group).email)) return out; // (another account's numbers)
            JSONArray g = o.getJSONArray("gauges");
            for (int i = 0; i < g.length(); i++) {
                JSONObject x = g.getJSONObject(i);
                long reset = x.optLong("reset");
                if (reset > 0 && reset < System.currentTimeMillis()) continue; // (a window that ended says nothing now)
                out.add(new Gauge(x.optInt("used"), x.optString("text"), reset));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** One OpenRouter key's free requests today (none until its key check has said). */
    static List<Gauge> openrouter(Context c, String id) {
        List<Gauge> out = new ArrayList<>();
        int left = Connections.freeLeft(id), limit = Connections.freeLimit(id);
        if (left >= 0 && limit > 0) out.add(new Gauge(100 - Math.round(100f * Math.min(left, limit) / limit),
                c.getString(R.string.free_usage_today, left, limit), nextUtcDay(System.currentTimeMillis())));
        return out;
    }

    /** When Copilot's and Antigravity's numbers were last asked for (0: never). */
    static long at(Context c) {
        return sp(c).getLong("at", 0);
    }

    /** "resets 1 Jan", "resets 11:35", "resets Thu 11:35", in the phone's format. */
    static String resets(Context c, long t) {
        return c.getString(R.string.free_usage_resets, when(c, t));
    }

    /** "1 Jan", "11:35", "Thu 11:35", in the phone's format. */
    static String when(Context c, long t) {
        int flags;
        if (DateUtils.isToday(t)) flags = DateUtils.FORMAT_SHOW_TIME;
        else if (t - System.currentTimeMillis() < 6 * DateUtils.DAY_IN_MILLIS)
            flags = DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY;
        else flags = DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH;
        return DateUtils.formatDateTime(c, t, flags);
    }

    /**
     * Reads the numbers again in the background (at most every 3 minutes unless now), then runs done on the main
     * thread. Nothing is sent to a model: GitHub's quota answer, `agy usage` and OpenRouter's key check.
     */
    static void refresh(Context c, boolean now, Runnable done) {
        refresh(c, now ? 0 : EVERY, done);
    }

    /** The same, read again when the numbers kept are older than maxAge (ms). */
    static void refresh(Context c, long maxAge, Runnable done) {
        final Context app = c.getApplicationContext();
        boolean now = maxAge <= 0;
        for (Providers.P p : Providers.all()) {
            if (!p.off && p.host().endsWith("openrouter.ai")) Connections.refreshBalance(app, p, now);
        }
        if (busy || System.currentTimeMillis() - sp(app).getLong("at", 0) < maxAge) {
            // (read a moment ago, or being read: what's kept is shown, and OpenRouter's check may still come in)
            if (done != null) new Handler(Looper.getMainLooper()).postDelayed(done, busy ? 5_000 : 0);
            return;
        }
        busy = true;
        sp(app).edit().putLong("at", System.currentTimeMillis()).apply();
        new Thread(() -> {
            try {
                if (SetupState.signedIn(app, "copilot")) save(app, "copilot", copilot(app));
                if (SetupState.signedIn(app, "agy")) save(app, "agy", agy(app));
                if (SetupState.signedIn(app, "vibe")) save(app, "vibe", vibe(app));
            } finally {
                busy = false;
                new Handler(Looper.getMainLooper()).post(() -> {
                    markOut(app, "copilot");
                    markOut(app, "agy");
                    markOut(app, "openrouter"); // (its key check runs on its own: what it last found)
                    if (done != null) done.run();
                });
            }
        }, "free-usage").start();
    }

    private static void save(Context c, String group, JSONArray gauges) {
        if (gauges == null) return; // (not read: the last numbers stay, and say when they were from)
        try {
            sp(c).edit().putString(group, new JSONObject().put("account", Account.of(group).email)
                    .put("gauges", gauges).toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * An agent with nothing left in any of its counts is marked in Auto until the first of them resets (main thread).
     * One empty count among others (Copilot's premium requests, another model group of Antigravity's) isn't enough:
     * the agent may still run on what's left.
     */
    private static void markOut(Context c, String group) {
        List<Gauge> all = gauges(c, group);
        long first = Long.MAX_VALUE, now = System.currentTimeMillis();
        for (Gauge g : all) {
            if (g.used < 100 || g.reset <= now) return;
            first = Math.min(first, g.reset);
        }
        if (!all.isEmpty()) Auto.markOut(c, group, first);
    }

    /**
     * GitHub's quota for the account Copilot uses (its own login, else the GitHub CLI's): chat requests, and premium
     * requests when the plan has any. The token stays inside Buddy's Linux.
     */
    private static JSONArray copilot(Context c) {
        try {
            String out = Linux.exec(c, "t=$(gh auth token 2>/dev/null); [ -n \"$t\" ] || t=$(sed -n 's/^ *oauth_token: *//p' "
                    + "/root/.config/gh/hosts.yml 2>/dev/null | head -1); [ -n \"$t\" ] || t=$(sed '/^ *\\/\\//d' "
                    + "/root/.copilot/config.json 2>/dev/null | jq -r '(.authTokens // {}) | to_entries | .[0].value // empty' 2>/dev/null); "
                    + "[ -n \"$t\" ] || exit 0; printf 'header = \"Authorization: token %s\"\\n' \"$t\" | curl -s -m 20 -K - -H 'Accept: application/json' "
                    + "https://api.github.com/copilot_internal/user | jq -c '{reset: .quota_reset_date_utc, q: .quota_snapshots}'", 40);
            JSONObject o = new JSONObject(out.trim());
            long reset = iso(o.optString("reset"));
            JSONObject q = o.optJSONObject("q");
            if (q == null) return null;
            JSONArray g = new JSONArray();
            for (String id : new String[]{"chat", "premium_interactions"}) {
                JSONObject s = q.optJSONObject(id);
                if (s == null || s.optBoolean("unlimited") || s.optInt("entitlement") <= 0) continue;
                int total = s.optInt("entitlement"), left = Math.max(0, s.optInt("remaining"));
                g.put(new JSONObject().put("used", 100 - Math.round(100f * left / total)).put("reset", reset)
                        .put("text", c.getString("chat".equals(id) ? R.string.free_usage_copilot_chat
                                : R.string.free_usage_copilot_premium, left, total)));
            }
            return g;
        } catch (Exception e) {
            return null;
        }
    }

    /** Antigravity's own count (`agy usage --json`): each bucket's share left and its reset. */
    private static JSONArray agy(Context c) {
        try {
            String out = Linux.exec(c, "timeout 30 /root/.local/bin/agy usage --json 2>/dev/null"
                    + " | jq -c '[.command.data.groups[]?.buckets[]? | {f: .remaining_fraction, r: .reset_time, w: .window}]'", 40);
            JSONArray b = new JSONArray(out.trim());
            JSONArray g = new JSONArray();
            for (int i = 0; i < b.length(); i++) {
                JSONObject x = b.getJSONObject(i);
                if (!x.has("f")) continue;
                int left = (int) Math.round(x.optDouble("f") * 100);
                boolean week = "weekly".equals(x.optString("w"));
                g.put(new JSONObject().put("used", 100 - left).put("reset", iso(x.optString("r")))
                        .put("text", c.getString(week ? R.string.free_usage_week_left : R.string.free_usage_left, left)));
            }
            return g;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Mistral's monthly Vibe allowance (GET /v1/billing/budget with the saved key, as Vibe itself asks): usage_percentage
     * is a percent (Vibe rounds it as one; measured 0.02 on a nearly unused plan). A key without the permission gets
     * 403: nothing then. The key stays inside Buddy's Linux.
     */
    private static JSONArray vibe(Context c) {
        try {
            String out = Linux.exec(c, "k=$(sed -n 's/^MISTRAL_API_KEY=//p' /root/.vibe/.env 2>/dev/null | head -1); [ -n \"$k\" ] || exit 0; "
                    + "printf 'header = \"Authorization: Bearer %s\"\\n' \"$k\" | curl -s -f -m 20 -K - https://api.mistral.ai/v1/billing/budget"
                    + " | jq -c '.vibe_budget // empty | {p: .usage_percentage, r: .reset_at}'", 40);
            JSONObject o = new JSONObject(out.trim());
            if (!o.has("p")) return null;
            int used = (int) Math.max(0, Math.min(100, Math.round(o.optDouble("p"))));
            return new JSONArray().put(new JSONObject().put("used", used).put("reset", iso(o.optString("r")))
                    .put("text", c.getString(R.string.free_usage_month_left, 100 - used)));
        } catch (Exception e) {
            return null;
        }
    }

    static long iso(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            // (with any offset: a program in Buddy's Linux may write the phone's own instead of Z)
            return java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }

    /** OpenRouter's free requests count per day, from 00:00 UTC. */
    static long nextUtcDay(long now) {
        long day = 24 * 3600_000L;
        return (now / day + 1) * day;
    }
}
