package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A newer version of a chat's agent than the one installed: the agent chip in the chat says so with a dot, and its menu
 * offers the update (the same as Check for updates on the agent's page, Account.update). Looked up at most once a
 * day, beside Buddy's own update check, over HTTPS from here, never with npm in Buddy's Linux: npm's registry for the
 * agents installed from npm, GitHub's latest release for Hermes, Google's own list for Antigravity. Agents that update themselves, or whose newest
 * version can't be asked for this cheaply, aren't looked up. Not on a metered network: the next look is the next day
 * on another one. The answers are kept in Buddy's settings ("agent_latest_<agent>"), a few hundred bytes.
 */
final class AgentUpdates {
    private AgentUpdates() {
    }

    private static final long DAY = 24 * 3600_000L;

    /** Where an agent's newest version is asked for: its npm package, "github:<repo>", or "json:<address>" (its "version"); null when it isn't asked. */
    static String source(String agent) {
        switch (agent) {
            case "codex": return "@openai/codex";
            case "copilot": return "@github/copilot";
            case "opencode": return "@opencode/cli";
            case "pi": return "@earendil-works/pi-coding-agent";
            case "hermes": return "github:NousResearch/hermes-agent";
            // (it updates itself, but one from before 1.6.2 can't any more: see linux/buddy-agy, whose list this is)
            case "agy": return "json:https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/linux_arm64.json";
            default: return null;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("agent_updates", Context.MODE_PRIVATE);
    }

    /** The newest version found for the agent, or "". */
    static String latest(Context c, String agent) {
        return numbers(sp(c).getString("agent_latest_" + agent, "")); // (as numbers: one kept by build 522 may have more)
    }

    /** A newer version than the installed one is out (both known, and the agent's update can bring it). */
    static boolean newer(Context c, String agent) {
        // (installed: Account knows its version; no file looked at, this is asked each time a chat is drawn)
        if (source(agent) == null) return false;
        String have = Account.of(agent).version, out = latest(c, agent);
        return !have.isEmpty() && !out.isEmpty() && compare(out, have) > 0;
    }

    /**
     * A version's numbers as Buddy reads an installed one ("x.y.z", Account.ver), or "": the newest one is kept so
     * too, so the two always compare alike (a "1.0.2-2" out there would stay newer than the "1.0.2" installed).
     */
    static String numbers(String v) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+\\.\\d+\\.\\d+)").matcher(v == null ? "" : v);
        return m.find() ? m.group(1) : "";
    }

    /**
     * Versions compared number by number ("1.10.0" after "1.9.3"); a leading "v" doesn't count. One with words in a
     * part (a test release, "2.0.0-beta.1") counts as older than the same numbers without.
     */
    static int compare(String a, String b) {
        String[] x = a.replaceFirst("^v", "").split("[.+-]"), y = b.replaceFirst("^v", "").split("[.+-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            String p = i < x.length ? x[i] : "", q = i < y.length ? y[i] : "";
            boolean pn = p.matches("\\d{1,9}"), qn = q.matches("\\d{1,9}");
            if (pn && qn) {
                int d = Integer.compare(Integer.parseInt(p), Integer.parseInt(q));
                if (d != 0) return d;
            } else if (pn != qn) {
                // a number against nothing: the longer one is newer ("1.0.1" after "1.0"); against words: the number
                if (p.isEmpty()) return -1;
                if (q.isEmpty()) return 1;
                return pn ? 1 : -1;
            } else if (!p.equals(q)) {
                return p.isEmpty() ? 1 : q.isEmpty() ? -1 : p.compareTo(q);
            }
        }
        return 0;
    }

    /** At most once a day, on a network that isn't metered: each installed agent's newest version. */
    static void maybeCheck(Context c) {
        final Context app = c.getApplicationContext();
        long now = System.currentTimeMillis(); // (_2: Antigravity is among them since, so the first look is at once)
        if (now - sp(app).getLong("checked_at_2", 0) < DAY) return;
        final android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
        if (cm == null || cm.getActiveNetwork() == null || cm.isActiveNetworkMetered()) return;
        new Thread(() -> {
            boolean any = false;
            for (Account a : Account.ALL) {
                String from = source(a.agent);
                if (from == null || !SetupState.installed(app, a.agent)) continue;
                if (cm.getActiveNetwork() == null || cm.isActiveNetworkMetered()) break; // (on mobile data since: later)
                try {
                    String v = numbers(from.startsWith("github:") ? githubLatest(from.substring(7))
                            : from.startsWith("json:") ? new JSONObject(get(from.substring(5), true)).optString("version") : npmLatest(from));
                    if (!v.isEmpty()) {
                        sp(app).edit().putString("agent_latest_" + a.agent, v).apply();
                        any = true;
                    }
                } catch (Exception ignored) { // (offline or refused: the day's look is tried again later)
                }
            }
            if (any) sp(app).edit().putLong("checked_at_2", now).apply();
            Account.changedNow(); // (the chats' agent chips look again)
        }, "agent-updates").start();
    }

    private static String npmLatest(String pkg) throws Exception {
        return new JSONObject(get("https://registry.npmjs.org/" + pkg + "/latest", true)).optString("version");
    }

    /** The tag of a GitHub repository's latest release, from where its "latest" page leads (no API call). */
    private static String githubLatest(String repo) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL("https://github.com/" + repo + "/releases/latest").openConnection();
        h.setInstanceFollowRedirects(false);
        h.setRequestMethod("HEAD");
        h.setConnectTimeout(15_000);
        h.setReadTimeout(15_000);
        try {
            String to = h.getHeaderField("Location");
            int at = to == null ? -1 : to.indexOf("/releases/tag/");
            return at < 0 ? "" : to.substring(at + 14);
        } finally {
            h.disconnect();
        }
    }

    private static String get(String url, boolean json) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15_000);
        h.setReadTimeout(15_000);
        if (json) h.setRequestProperty("Accept", "application/json");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0 && out.size() < 256 * 1024; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    // ------------------------------------------------------------------ an update started from a chat

    /**
     * The update a chat started (ChatActivity): its agent, the models its list had before, and how it went. One at a
     * time; it outlives the chat's screen, and shows in any chat of that agent until it is closed. Main thread.
     */
    static String agent;
    private static Set<String> modelsBefore = new LinkedHashSet<>();
    /** The version the update was to bring, as known when it started (a later daily look doesn't change it). */
    private static String target = "";
    /** Over: done (the version it came to), failed (why, as the update said it) or stopped (Cancel; why says so). */
    static boolean over, failed, stopped;
    /** When it was found over (elapsedRealtime): the chat's agent chip shows the version a few seconds from then. */
    private static long overAt;
    private static final long DONE_SHOWN = 4000;
    /** Its model lists were asked for again once it was over (ChatActivity: once is enough). */
    static boolean modelsAsked;
    static String version = "", why = "";

    /**
     * Starts the agent's update, as Check for updates does: false when it doesn't start (another agent's update runs,
     * one started from a chat or its page, or this agent is busy with its sign-in or install).
     */
    static boolean start(Context c, String a) {
        check(c); // (one started from the agent's page and over since, with no chat open to see it end)
        if (agent != null && !over) return false;
        for (Account x : Account.ALL) if (x.updating || x.busy()) return false;
        if (atWork(c, a)) return false; // (from a chat's menu or the agent's page alike)
        Account acc = Account.of(a);
        Set<String> before = models(a);
        if (!acc.update(c)) return false;
        target = latest(c, a);
        agent = a;
        over = failed = stopped = modelsAsked = false;
        version = why = "";
        modelsBefore = before;
        return true;
    }

    /** Is any chat on this agent at work? Its update waits then (Account.update would change it under the run). */
    static boolean atWork(Context c, String a) {
        for (Sessions.Session s : ChatHub.get(c).sessions.all) if (s.running && a.equals(s.backend)) return true;
        return false;
    }

    /** This agent is being updated or removed now (from a chat or its page): nothing starts on it. */
    static boolean updating(String a) {
        return a != null && (Account.of(a).updating || removing(a));
    }

    private static boolean removing(String a) {
        return Account.of(a).step == Account.Step.REMOVING;
    }

    /** Why nothing starts on it, once updating says so. */
    static String wait(Context c, String a) {
        return c.getString(removing(a) ? R.string.account_removing : R.string.agent_being_updated, Account.nameOf(a));
    }

    /** Is the update under way (or over and not closed) for this agent? */
    static boolean showing(String a) {
        return a != null && a.equals(agent);
    }

    static void close() {
        agent = null;
    }

    /**
     * Looked at when an agent changes: the update that ran has ended (its account looked again since). One that left
     * an older version than the one out (an install that failed while the old program still answers) failed too.
     */
    static void check(Context c) {
        if (agent == null || over) return;
        Account a = Account.of(agent);
        if (a.updating || a.busy() || a.step == Account.Step.CHECKING) return;
        over = true;
        overAt = android.os.SystemClock.elapsedRealtime();
        stopped = a.stopped;
        // (the version it answered with as it ended, should the look after it have come back without one)
        version = a.version.isEmpty() ? a.updatedTo : a.version;
        if (!a.updatedTo.isEmpty() && compare(a.updatedTo, version) > 0) version = a.updatedTo;
        boolean behind = !target.isEmpty() && !version.isEmpty() && compare(target, version) > 0;
        failed = !stopped && (a.updateFailed || behind);
        why = stopped || a.updateFailed ? a.updateNote : behind ? c.getString(R.string.agent_update_not_done, Account.nameOf(agent), version)
                : a.updateNote;
    }

    /** This agent's update came through just now: its chip shows the version it came to, for a few seconds. */
    static boolean justDone(String a) {
        return showing(a) && over && !failed && !stopped && doneLeft() > 0;
    }

    /** How long the chip still shows it, in ms. */
    static long doneLeft() {
        return Math.max(0, overAt + DONE_SHOWN - android.os.SystemClock.elapsedRealtime());
    }

    /** The models the agent's list gained in the update, as their names (none known yet: empty). */
    static List<String> newModels() {
        List<String> out = new ArrayList<>();
        if (agent == null) return out;
        for (String[] m : Models.listed(agent)) {
            if (modelsBefore.contains(m[0])) continue;
            out.add(m.length > 1 && m[1] != null && !m[1].isEmpty() ? m[1] : m[0]);
        }
        return out;
    }

    /** The agent's own models as listed now, by their ids (as they came: no sorting, no Default entry). */
    private static Set<String> models(String a) {
        Set<String> s = new LinkedHashSet<>();
        for (String[] o : Models.listed(a)) s.add(o[0]);
        return s;
    }
}
