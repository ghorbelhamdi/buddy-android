package app.buddy.assistant;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tells a usage limit from any other error, for Auto (issue #32). Conservative: only the texts each agent is known to
 * give at its limit count, and for a service only an HTTP 429 (or 402, out of credits) the relay saw. Any other text is not a limit, so the
 * error stays an error. Plain Java (no Android), so tools/limits-test.sh can check it on a computer.
 */
final class Limits {
    private Limits() {
    }

    static final long MINUTE = 60_000L, HOUR = 60 * MINUTE;

    /**
     * A limit: until when (wall clock, ms) when the agent or service said so; timed false when it gave no time. busy:
     * not a limit of the plan but the model overloaded right now (free models often are, for seconds or minutes): Auto
     * passes this message on and leaves the agent unmarked, so the list can pick it again. unavailable: not a
     * limit either, the model isn't there for this account (issue #138): passed on and marked as a limit with no time,
     * so it isn't tried again for an hour.
     */
    static final class Limit {
        final long until;
        final boolean timed, busy, unavailable;

        Limit(long until, boolean timed) {
            this(until, timed, false, false);
        }

        private Limit(long until, boolean timed, boolean busy, boolean unavailable) {
            this.until = until;
            this.timed = timed;
            this.busy = busy;
            this.unavailable = unavailable;
        }

        static Limit busy() {
            return new Limit(0, false, true, false);
        }

        static Limit unavailable() {
            return new Limit(0, false, false, true);
        }

        @Override
        public String toString() {
            return busy ? "busy" : unavailable ? "unavailable" : timed ? "limit until " + until : "limit, no time";
        }
    }

    /**
     * The limit an agent's error text says, or null when it isn't one. agent: the backend id the run was on
     * ("agy", "grok", "opencode"…), not a name in the text. now: the wall clock, for a time given as "in 3h".
     */
    static Limit of(String agent, String text, long now) {
        if (agent == null || text == null || text.isEmpty()) return null;
        String low = text.toLowerCase(Locale.ROOT);
        Limit l = limit(agent, text, low, now);
        if (l != null) return l;
        // overloaded right now (an Auto agent's only: the others' texts aren't Auto's): checked after the limits, so a
        // limit text that also says "try again later" stays a limit
        return AUTO_AGENTS.contains(agent) && overloaded(low) ? Limit.busy() : null;
    }

    /**
     * What Claude Code says is used of a plan's window (a fraction, buddy-run passes Codex's on the same way), in
     * percent. Over 1 the window's limit is passed: 1.05 is 105%, not 1%.
     */
    static int percent(double utilization) {
        return (int) Math.round(utilization * 100);
    }

    private static final List<String> AUTO_AGENTS = java.util.Arrays.asList("agy", "grok", "opencode", "copilot");

    /** An HTTP status of an overloaded or unreachable server, as agents print it ("HTTP 503", "status: 529", "(503)"). */
    private static final Pattern BUSY_CODE = Pattern.compile(
            "(?:http|status|error|code)[^0-9a-z]{0,3}(?:code[^0-9a-z]{0,3})?(?:502|503|504|529)\\b|\\((?:502|503|504|529)\\)");

    /** The text says the model or its server is overloaded or briefly unavailable (not a limit of the plan). */
    static boolean overloaded(String low) {
        return low.contains("overloaded") || low.contains("no capacity available") || low.contains("at capacity")
                || low.contains("over capacity") || low.contains("high demand") || low.contains("server is busy")
                || low.contains("temporarily unavailable") || low.contains("service unavailable")
                || low.contains("temporarily rate-limited") || low.contains("rate limited on the current model")
                || low.contains("too many requests") || low.contains("bad gateway") || BUSY_CODE.matcher(low).find();
    }

    /**
     * The model asked for isn't there (unknown, gone, or not offered to this account), in the words the agents and
     * services use: Copilot's 'Model "x" is not available.', OpenCode's "Invalid model reference" and "Model not found",
     * Antigravity's "invalid model selection", "The requested model is not supported." (via Pi), OpenRouter's "No
     * endpoints found for x" and "x is not a valid model ID". Not when it's only overloaded (see overloaded).
     */
    static boolean unavailable(String text) {
        if (text == null || text.isEmpty()) return false;
        String low = text.toLowerCase(Locale.ROOT);
        return !overloaded(low) && UNAVAILABLE.matcher(low).find();
    }

    // ("model" as its own word, not "model.json" or "Model Context Protocol", and the phrase close after it)
    private static final Pattern UNAVAILABLE = Pattern.compile("\\bmodel\\b(?! context)(?!\\.)[^\\n]{0,40}?(?:not found|not available|unavailable"
            + "|not supported|not recognized|does not exist|doesn't exist)|(?:invalid|unknown) model|model_?not_?(?:found|supported)"
            + "|no endpoints found|not a valid model");

    private static Limit limit(String agent, String text, String low, long now) {
        switch (agent) {
            case "agy":
                // (Google having no capacity for the model, at every level the helper tried, is overloaded: of())
                // "Individual quota reached. … Resets in 166h45m35s." (RESOURCE_EXHAUSTED, a 429 under it)
                if (!low.contains("quota reached") && !text.contains("RESOURCE_EXHAUSTED")) return null;
                long in = resetsIn(text);
                return in > 0 ? new Limit(now + in, true) : new Limit(0, false);
            case "grok":
                // "You've reached your free Grok Build usage limit for now" (a rolling window: no time); and, from
                // Grok 1.0.70's own texts: "You hit your weekly limit.", "You've hit the rate limit for your plan",
                // "…credit limit for your plan", "…your spending cap", a 402 "run out of credits"
                return low.contains("usage limit") || low.contains("free-usage-exhausted") || low.contains("weekly limit")
                        || low.contains("rate limit for your plan") || low.contains("credit limit")
                        || low.contains("spending cap") || low.contains("run out of credits") ? new Limit(0, false) : null;
            case "opencode":
                // 2.3: "Free usage limit reached. Connect a provider or subscribe to OpenCode Go…" (its free models),
                // "OpenCode Go <window> usage limit reached…", "Workspace usage limit reached…", "You've reached the
                // spend limit for this model…"; before 2.3 the free models' "free tier" refusal. None gives a time
                return low.contains("free usage limit") || low.contains("usage limit reached") || low.contains("spend limit")
                        || low.contains("free tier") ? new Limit(0, false) : null;
            case "copilot":
                // Copilot Free: "You've used all your Copilot Free chat requests for the month. Upgrade your plan…"
                // (back on the 1st of the month, UTC, as GitHub's quota_reset_date says); "quota exceeded:" and "quota
                // exhausted (…)" without a time
                if (low.contains("requests for the month")) return new Limit(nextMonth(now), true);
                return low.contains("quota exceeded") || low.contains("quota exhausted") ? new Limit(0, false) : null;
            default: // Codex's, Claude Code's and Pi's limit texts aren't Auto's (they aren't its free agents): never guessed
                return null;
        }
    }

    /** The 1st of the next month, 00:00 UTC: when Copilot Free's monthly requests come back. */
    static long nextMonth(long now) {
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), Locale.ROOT);
        c.setTimeInMillis(now);
        c.set(java.util.Calendar.DAY_OF_MONTH, 1);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        c.add(java.util.Calendar.MONTH, 1);
        return c.getTimeInMillis();
    }

    private static final Pattern RESETS = Pattern.compile(
            "(?i)resets?\\s+in\\s+((?:\\d+(?:\\.\\d+)?\\s*(?:days?|hours?|minutes?|mins?|seconds?|secs?|d|h|m|s)\\s*,?\\s*)+)");
    private static final Pattern PART = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(days?|d|hours?|h|minutes?|mins?|m|seconds?|secs?|s)");

    /** "Resets in 166h45m35s" (or "resets in 2 hours 5 minutes") → ms; -1 when the text gives no such time. */
    static long resetsIn(String text) {
        if (text == null) return -1;
        Matcher m = RESETS.matcher(text);
        return m.find() ? duration(m.group(1)) : -1;
    }

    /** "1h2m3.5s", "7 days", "45m" → ms; -1 when nothing in it is a duration. */
    static long duration(String s) {
        Matcher p = PART.matcher(s);
        double ms = 0;
        boolean any = false;
        while (p.find()) {
            double n = Double.parseDouble(p.group(1));
            char u = p.group(2).toLowerCase(Locale.ROOT).charAt(0);
            ms += n * (u == 'd' ? 24 * HOUR : u == 'h' ? HOUR : u == 'm' ? MINUTE : 1000);
            any = true;
        }
        return any ? Math.round(ms) : -1;
    }

    /**
     * A 429 the relay got from a service: until when its headers say (retry-after first, it is about this answer;
     * else the latest of the x-ratelimit reset headers), or a limit without a time. Header names in any case.
     */
    static Limit relay(Map<String, List<String>> headers, long now) {
        long retry = -1, reset = -1;
        if (headers != null) for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
            String n = e.getKey().toLowerCase(Locale.ROOT), v = e.getValue().get(0);
            if (v == null) continue;
            if (n.equals("retry-after")) retry = Math.max(retry, retryAfter(v.trim(), now));
            else if (n.startsWith("x-ratelimit-reset")) reset = Math.max(reset, resetHeader(v.trim(), now));
        }
        long until = retry > now ? retry : reset > now ? reset : 0;
        return until > 0 ? new Limit(until, true) : new Limit(0, false);
    }

    /** retry-after: seconds, or an HTTP date → wall clock ms; -1 when neither. */
    static long retryAfter(String v, long now) {
        if (v.matches("\\d+(\\.\\d+)?")) return now + Math.round(Double.parseDouble(v) * 1000);
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
            return f.parse(v).getTime();
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * An x-ratelimit-reset value → wall clock ms; -1 when it can't be read. Services write it differently: OpenRouter
     * a time in ms, others in seconds since 1970, a number of seconds from now, or a duration ("2m59.56s", Groq).
     */
    static long resetHeader(String v, long now) {
        if (v.matches("\\d+(\\.\\d+)?")) {
            double n = Double.parseDouble(v);
            if (n > 1e12) return Math.round(n); // ms since 1970
            if (n > 1e9) return Math.round(n * 1000); // seconds since 1970
            return now + Math.round(n * 1000); // seconds from now
        }
        long d = duration(v);
        return d >= 0 ? now + d : -1;
    }
}
