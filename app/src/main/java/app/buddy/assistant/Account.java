package app.buddy.assistant;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One agent (Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot, Pi, Mistral Vibe, Muse Code or Hermes) inside Buddy's
 * built-in Linux: install it, sign in, check the account. Claude Code's and Antigravity's sign-ins show a one-time
 * code in the browser; Buddy reads it off the screen (accessibility), the clipboard, or a paste box. Codex's sign-in returns to a local address inside
 * Linux by itself; Grok's is a device code the user confirms in the browser, Copilot's one they type on GitHub's page.
 * OpenCode needs no sign-in (its free models work right away); from 2.3 on it signs in to an OpenCode account (for Go's
 * and Zen's models) with a device code as Grok does, and takes an OpenCode Go key (OpenCodeGo). Other providers are
 * connected in the terminal, as they are for Pi, which has no models of its own. Mistral Vibe runs on a Mistral
 * API key the user pastes in Buddy; Muse Code on a Meta account (a device code, as Grok's) or a Meta API key pasted
 * in Buddy.
 */
final class Account {
    enum Step { CHECKING, NEED_INSTALL, INSTALLING, REMOVING, SIGNED_OUT, WAITING_BROWSER, FINISHING, SIGNED_IN, ERROR }

    interface Listener {
        void onAccountChanged();
    }

    static final Account CLAUDE = new Account("claude");
    static final Account CODEX = new Account("codex");
    static final Account OPENCODE = new Account("opencode");
    static final Account AGY = new Account("agy");
    static final Account GROK = new Account("grok");
    static final Account COPILOT = new Account("copilot");
    static final Account PI = new Account("pi");
    static final Account VIBE = new Account("vibe");
    static final Account HERMES = new Account("hermes");
    static final Account MUSE = new Account("muse");
    static final Account[] ALL = {CLAUDE, CODEX, OPENCODE, AGY, GROK, COPILOT, PI, VIBE, MUSE, HERMES};

    static Account of(String agent) {
        return "codex".equals(agent) ? CODEX : "opencode".equals(agent) ? OPENCODE : "agy".equals(agent) ? AGY
                : "grok".equals(agent) ? GROK : "copilot".equals(agent) ? COPILOT : "pi".equals(agent) ? PI
                : "vibe".equals(agent) ? VIBE : "muse".equals(agent) ? MUSE : "hermes".equals(agent) ? HERMES : CLAUDE;
    }

    /** Is this one of Buddy's agents ("claude", "codex", "opencode", "agy", "grok", "copilot", "pi", "vibe", "muse" or "hermes")? */
    static boolean known(String agent) {
        return of(agent).agent.equals(agent);
    }

    /** The agent's display name: "Claude Code", "Codex", "OpenCode", "Antigravity", "Grok", "Copilot", "Pi",
     *  "Mistral Vibe" or "Muse Code". */
    static String nameOf(String agent) {
        return of(agent).name();
    }

    /** Its command-line name, shown in mono labels: "claude-code", "codex", "opencode", "agy", "grok", "copilot", "pi",
     *  "vibe" or "muse". */
    static String cliOf(String agent) {
        return "codex".equals(agent) ? "codex" : "opencode".equals(agent) ? "opencode" : "agy".equals(agent) ? "agy"
                : "grok".equals(agent) ? "grok" : "copilot".equals(agent) ? "copilot" : "pi".equals(agent) ? "pi"
                : "vibe".equals(agent) ? "vibe" : "muse".equals(agent) ? "muse" : "hermes".equals(agent) ? "hermes" : "claude-code";
    }

    final String agent;
    volatile Step step = Step.CHECKING;
    volatile String detail = "", email = "", plan = "";
    /** The sign-in page to open, and (Claude) the OAuth state that the confirmation code ends with. */
    volatile String url, state;
    /** Signing in from another device: show the link (and Codex's one-time code) instead of opening the browser here. */
    volatile boolean remote;
    /** Codex's device code ("ABCD-12345") in remote mode; Grok's and Copilot's ("ABCD-1234") always. */
    volatile String userCode;
    /** OpenCode 2 (npm @opencode/cli) rather than 1.x: its commands need --standalone, or it leaves a background service. */
    volatile boolean opencode2;
    /** The installed agent's version ("2.1.40"), or "" if unknown. */
    volatile String version = "";
    /**
     * OpenCode 2.3+: signed in to an OpenCode account (OpenCode Console, its credentials' labels: the organization's
     * name), an OpenCode Go key there (the user's own or Buddy's), and Buddy's own among them (OpenCodeGo.ID). As
     * `opencode auth list` last said; a list that timed out leaves them as they were.
     */
    volatile boolean consoleIn, goIn, goBuddy;
    volatile String consoleLabel = "";
    private volatile boolean opencodeLoaded;
    /** The sign-in under way was cancelled: OpenCode's then ends with an error that isn't one. */
    private volatile boolean loginCancelled;
    /** Updating rather than installing (same INSTALLING step), and what the last update did, for the screen. */
    volatile boolean updating;
    volatile String updateNote = "";
    /** The last update failed (updateNote says why). */
    volatile boolean updateFailed;
    /** The version the last update answered with, as it ended ("" when it failed). */
    volatile String updatedTo = "";
    /**
     * The update under way, for its progress (UpdateSheet): its step (INSTALL, CHECK; MODELS once its program is done,
     * while the agent's lists are looked at again: since modelsAt, elapsedRealtime), how much of it is done, the version
     * it brings once it said so, and the one before it. Cancel stops it until it puts the new version in place (switching); some agents' own updaters can't be stopped at all (stoppable false). Stopped: the last one
     * was stopped, and left the version before it.
     */
    static final int INSTALL = 0, CHECK = 1, MODELS = 2;
    volatile int updateStep;
    volatile long modelsAt, updateEndedAt;
    final UpdateProgress progress = new UpdateProgress();
    volatile String updateTarget = "", updateFrom = "";
    /** A failed update's own last lines (updateNote says it in a plain sentence). */
    volatile String updateOutput = "";
    volatile boolean stoppable, switching, stopped;
    private volatile Process updateProc;
    /** Which update this is (one more each time): Cancel names the one it was pressed for. */
    volatile int updateGen;
    private volatile boolean stopAsked;
    /** Signed in with the plan itself (Claude, ChatGPT): what voice, Remote Control and the ChatGPT app need. */
    volatile boolean planIn = true;
    /**
     * Claude Code is signed in with a token (`claude setup-token`, issue #19), not the full sign-in: its own models
     * run chats, but voice and Remote Control, which need the full sign-in, don't.
     */
    volatile boolean token;
    /**
     * Claude Code, Codex or Pi can use a service saved in Buddy (Settings → Agents and models), with or without its
     * own sign-in. (For Pi, planIn says it has a provider of its own: a plan or a key it was signed in to.)
     */
    volatile boolean apiKey;
    /** Copilot is signed in only through the GitHub CLI's login (Settings > GitHub), which it uses too: Buddy's
     *  sign-out can't end that one. */
    volatile boolean viaGh;
    /** A failed install's own output, behind Details when detail says it in plain words ("" otherwise). */
    volatile String errorDetail = "";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile Context app;
    private static final List<Listener> listeners = new ArrayList<>();
    private Process login;
    private OutputStream loginIn;
    private volatile long codeSentAt;

    private Account(String agent) {
        this.agent = agent;
    }

    boolean claude() {
        return "claude".equals(agent);
    }

    boolean opencode() {
        return "opencode".equals(agent);
    }

    boolean agy() {
        return "agy".equals(agent);
    }

    boolean grok() {
        return "grok".equals(agent);
    }

    boolean copilot() {
        return "copilot".equals(agent);
    }

    boolean pi() {
        return "pi".equals(agent);
    }

    boolean vibe() {
        return "vibe".equals(agent);
    }

    /** Hermes's sign-in under way: "claude" or "chatgpt" (its page opens here and comes back by itself). */
    volatile String hermesVia = "chatgpt";

    /** Signs Hermes in to a plan: "claude" or "chatgpt"; code: ChatGPT with a code for any device, not the page here. */
    void startHermesLogin(Context c, String plan, boolean code) {
        if (busy() || login != null) return;
        hermesVia = plan;
        startLogin(c, code);
    }

    /** Signing in to Claude: Claude Code's own sign-in, or Hermes's. The page ends with a code to bring back. */
    boolean toClaude() {
        return claude() || hermes() && "claude".equals(hermesVia);
    }

    boolean hermes() {
        return "hermes".equals(agent);
    }

    boolean muse() {
        return "muse".equals(agent);
    }

    /** Signs in with an API key pasted in Buddy (useKey): Mistral Vibe always, Muse Code instead of its Meta sign-in. */
    boolean takesKey() {
        return vibe() || muse();
    }

    /** Signs in to providers in its own screen (Buddy's terminal), not through Buddy: OpenCode and Pi. */
    boolean connectsInTerminal() {
        return opencode() || pi();
    }

    /** Usable without paying, within limits (OpenCode's free models, Antigravity's, Grok's, Copilot's and Mistral's
     *  free plans). */
    boolean freeTier() {
        return opencode() || agy() || grok() || copilot() || vibe();
    }

    String name() {
        return claude() ? "Claude Code" : opencode() ? "OpenCode" : agy() ? "Antigravity" : grok() ? "Grok"
                : copilot() ? "Copilot" : pi() ? "Pi" : vibe() ? "Mistral Vibe" : muse() ? "Muse Code" : hermes() ? "Hermes" : "Codex";
    }

    /** Pi's names for its providers, as people know them ("anthropic" is their Claude plan or key). */
    /** Pi's sign-ins as "provider:type" (oauth: a plan; api_key), comma-separated; "" when not known. */
    volatile String piTypes = "";

    /** Is Pi signed in to this provider with an account (a plan), not a key? */
    boolean piPlan(String provider) {
        for (String t : piTypes.split(",")) if (t.trim().equals(provider + ":oauth")) return true;
        return false;
    }

    static String piName(String provider) {
        return piNames(provider);
    }

    private static String piNames(String providers) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String p : providers.split(",\\s*")) {
            String n;
            switch (p.trim()) {
                case "anthropic": n = "Claude"; break;
                case "openai-codex": n = "ChatGPT"; break;
                case "github-copilot": n = "GitHub Copilot"; break;
                case "openai": n = "OpenAI"; break;
                case "openrouter": n = "OpenRouter"; break;
                case "google": n = "Google"; break;
                case "xai": n = "xAI"; break;
                case "deepseek": n = "DeepSeek"; break;
                case "opencode": n = "OpenCode"; break;
                case "opencode-go": n = "OpenCode Go"; break;
                default: n = p.trim();
            }
            if (!n.isEmpty() && !out.contains(n)) out.add(n);
        }
        return android.text.TextUtils.join(", ", out);
    }

    /**
     * The plan to show: OpenCode's "free models" marker in the user's language, anything else as it is. For OpenCode,
     * its OpenCode account and Go key come first (they aren't in plan, see refresh).
     */
    String planLabel() {
        if (opencode() && (consoleIn || goIn)) {
            List<String> parts = new ArrayList<>();
            if (consoleIn) parts.add(BuddyApp.str(R.string.agents_opencode_account));
            if (goIn) parts.add(BuddyApp.str(R.string.conn_opencode_go));
            if (!plan.isEmpty() && !"free models".equals(plan)) parts.add(plan);
            return android.text.TextUtils.join(", ", parts);
        }
        return "free models".equals(plan) ? BuddyApp.str(R.string.onboarding_agent_free_models) : plan;
    }

    /** OpenCode signs in to an OpenCode account and takes a Go key through Buddy: OpenCode 2 from 2.3 on, the version
     *  whose commands (auth login --method, auth import, auth list --format json) Buddy was checked against. */
    boolean signsInOpencode() {
        return opencode() && opencode2 && atLeast(version, "2.3.0");
    }

    /** Is version ("2.4.3") at least min? false when it isn't known. */
    static boolean atLeast(String version, String min) {
        if (version == null || !version.matches("\\d+(\\.\\d+)*")) return false;
        String[] a = version.split("\\."), b = min.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? Integer.parseInt(a[i]) : 0, y = i < b.length ? Integer.parseInt(b[i]) : 0;
            if (x != y) return x > y;
        }
        return true;
    }

    /** One line on what the agent runs on, for pickers. */
    String tagline() {
        return BuddyApp.str(claude() ? R.string.account_tagline_claude : opencode() ? R.string.account_tagline_opencode
                : agy() ? R.string.account_tagline_agy : grok() ? R.string.account_tagline_grok
                : copilot() ? R.string.account_tagline_copilot : pi() ? R.string.account_tagline_pi
                : vibe() ? R.string.account_tagline_vibe : muse() ? R.string.account_tagline_muse
                : hermes() ? R.string.account_tagline_hermes : R.string.account_tagline_codex);
    }

    static void addListener(Listener l) {
        listeners.add(l);
    }

    static void removeListener(Listener l) {
        listeners.remove(l);
    }

    /**
     * Goes up each time the step is set by anything but a check (refresh): a sign-in, an install, a sign-out. A check
     * that began before then drops what it found (settle): OpenCode's takes up to two minutes on a slow phone, and its
     * "ready" would cover a sign-in started meanwhile (its code and Cancel gone, and a second one could start).
     */
    private long epoch;

    private void set(Step s, String d) {
        synchronized (this) {
            epoch++;
            show(s, d);
        }
    }

    /** A check's finding, unless the step was set by something else since the check began (epoch then). */
    private synchronized void settle(long then, Step s, String d) {
        if (epoch != then) return;
        // A check that was cut off (the system ended it, or it ran out of time) hasn't found the agent signed out or
        // gone: one that was signed in stays so, and the check is shown as failed (issue #179). Nor has it found the
        // plan's sign-in gone, when a service saved in Buddy still makes it "signed in": what was saved stays too.
        if ((Linux.cut() || Boolean.TRUE.equals(ENDED.get())) && app != null && "SIGNED_IN".equals(Prefs.agentState(app, agent))
                && (s == Step.SIGNED_OUT || s == Step.NEED_INSTALL
                || s == Step.SIGNED_IN && !planIn && Prefs.agentPlan(app, agent))) {
            show(Step.ERROR, app.getString(R.string.account_check_failed, name(), "it was interrupted, please try again."));
            return;
        }
        show(s, d);
    }

    /**
     * A check's own program was ended by a signal while the shell around it went on (ENDED_MARK in its output, from
     * IF_ENDED right after the program): the check was cut off, as when its whole command was (Linux.cut). A check's
     * thread is its own, so nothing sets it back.
     */
    private static final ThreadLocal<Boolean> ENDED = new ThreadLocal<>();
    private static final String ENDED_MARK = "BUDDY_ENDED";
    private static final String IF_ENDED = "[ $? -lt 129 ] || echo " + ENDED_MARK + "; ";

    /** Linux.exec for a check whose command says IF_ENDED. */
    private static String look(Context c, String shell, int timeoutSec) throws Exception {
        String out = Linux.exec(c, shell, timeoutSec);
        if (out.contains(ENDED_MARK)) ENDED.set(true);
        return out;
    }

    private synchronized boolean moved(long then) {
        return epoch != then;
    }

    private void show(Step s, String d) {
        step = s;
        // (an update's last step, its lists looked at again, is over once the agent is)
        if (s != Step.CHECKING && !updating && updateStep == MODELS && updateEndedAt == 0) {
            updateEndedAt = android.os.SystemClock.elapsedRealtime();
        }
        detail = d == null ? "" : d;
        Context a = app;
        if (Edition.ON_DEMAND_SERVICE && a != null) holdService(a, s);
        // remembered, so screens can show progress right away before the next check finishes
        if (a != null && (s == Step.NEED_INSTALL || s == Step.SIGNED_OUT || s == Step.SIGNED_IN)) {
            Prefs.setAgentState(a, agent, s.name());
            if (s == Step.SIGNED_IN) {
                Prefs.setAgentPlan(a, agent, planIn);
                Prefs.setAgentToken(a, agent, token);
            }
        }
        // one word to the screens for a burst of changes: seven agents checked at once each changed twice, and every
        // screen drew itself again each time (taps went missing while a team worked)
        main.removeCallbacks(tell);
        main.postDelayed(tell, 250);
    }

    /** An install or a removal is done, and the check right after it (refresh) is still to come (see holdService). */
    private boolean checkFollows;

    /**
     * Buddy Code: its service runs from the tap that installs, updates, removes or signs in this agent until the step
     * says how it went. The check right after it still belongs to it: cut off, it would leave the page at "checking".
     */
    private void holdService(Context a, Step s) {
        if (s == Step.INSTALLING || s == Step.REMOVING) {
            CoreService.need(a, CoreService.Why.INSTALL, agent, updating ? a.getString(R.string.agent_updating, name())
                    : detail.isEmpty() ? name() : detail);
        } else if (s == Step.WAITING_BROWSER || s == Step.FINISHING) {
            CoreService.need(a, CoreService.Why.SIGNIN, agent, a.getString(R.string.core_why_signin, name()));
        } else if (s != Step.CHECKING) {
            if (checkFollows) { // (what an install or a removal says before its check; the check's own step lets go)
                checkFollows = false;
                return;
            }
            letGo(a);
        }
    }

    private void letGo(Context a) {
        CoreService.release(a, CoreService.Why.INSTALL, agent);
        CoreService.release(a, CoreService.Why.SIGNIN, agent);
    }

    /** The check after an install or a removal ended without a word on the step: nothing else would end the hold. */
    private synchronized void checkEnded(long then) {
        if (epoch == then && !busy() && app != null) letGo(app);
    }

    /** The screens look at the agents again (something else about them changed: AgentUpdates). Any thread. */
    static void changedNow() {
        main.removeCallbacks(tell);
        main.post(tell);
    }

    private static final Runnable tell = () -> {
        for (Listener l : new ArrayList<>(listeners)) l.onAccountChanged();
    };

    /** When this agent was last looked at (refresh), for refreshIfStale. */
    private long refreshedAt;

    /**
     * refresh, unless it was looked at in the last minute and nothing is under way: what a screen does each time it
     * comes back (each look starts the agent's own program in Buddy's Linux).
     */
    void refreshIfStale(Context c) {
        // (only a signed-in one waits: one signed out or not installed is looked at again each time, as the user may
        // have just signed it in or installed it in Buddy's Linux)
        boolean settled = step == Step.SIGNED_IN;
        if (settled && refreshedAt != 0 && android.os.SystemClock.elapsedRealtime() - refreshedAt < 60_000) return;
        refresh(c);
    }

    boolean busy() {
        return step == Step.INSTALLING || step == Step.REMOVING || step == Step.WAITING_BROWSER || step == Step.FINISHING;
    }

    boolean ready() {
        return step == Step.SIGNED_IN;
    }

    /** Works out where things stand: installed? signed in? */
    void refresh(Context c) {
        app = c.getApplicationContext();
        if (busy()) return;
        refreshedAt = android.os.SystemClock.elapsedRealtime();
        final Context app = c.getApplicationContext();
        final long then;
        synchronized (this) {
            then = epoch;
        }
        new Thread(() -> {
            try {
                Linux.watchCuts();
                if (!Linux.installed(app)) {
                    settle(then, Step.NEED_INSTALL, "");
                    return;
                }
                if (claude()) {
                    String out = look(app, "[ -x /root/.local/bin/claude ] || { echo NOTINSTALLED; exit 0; }; "
                            + "claude auth status 2>/dev/null; " + IF_ENDED + "echo; echo VER=$(claude --version 2>/dev/null)", 60);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                        return;
                    }
                    version = verOr(out);
                    int from = out.indexOf('{'), to = out.lastIndexOf('}');
                    if (from < 0 || to < from) { // no status: a slow phone hit the timeout, or claude failed
                        if (out.contains("[timed out")) throw new Exception("it took too long, please try again.");
                        settle(then, Step.SIGNED_OUT, "");
                        return;
                    }
                    JSONObject j = new JSONObject(out.substring(from, to + 1));
                    // signed in = the plan, or a service saved in Buddy that it can use (or both)
                    // a token (in Claude Code's settings, see useToken) signs it in for chats only
                    token = j.optBoolean("loggedIn") && "oauth_token".equals(j.optString("authMethod"));
                    planIn = j.optBoolean("loggedIn") && !"api_key".equals(j.optString("authMethod")) && !token;
                    apiKey = !Providers.forAgent(agent).isEmpty();
                    if (planIn || apiKey || j.optBoolean("loggedIn")) {
                        email = planIn ? j.optString("email", j.optString("emailAddress", "")) : "";
                        plan = planIn || !apiKey ? j.optString("subscriptionType", "") : keyPlan();
                        settle(then, Step.SIGNED_IN, "");
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (opencode()) {
                    // no sign-in needed: installed means ready. Connected providers (if any) are shown as the plan.
                    // 1.x keeps connected providers in auth.json; 2 in its database (it imports auth.json on upgrade).
                    // 2's list comes as rows (id, name, its credentials' labels, their ids): its OpenCode account and
                    // Go key are shown on their own (consoleIn, goIn), the other providers as the plan
                    if (!opencodeLoaded) {
                        consoleIn = Prefs.opencodeAccount(app);
                        goIn = Prefs.opencodeGo(app);
                        opencodeLoaded = true;
                    }
                    String out = Linux.exec(app, RECOVER + "opencode >/dev/null 2>&1 || { echo UPDATE_NOT_SETTLED; exit 0; }; command -v opencode >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "if readlink -f \"$(command -v opencode)\" | grep -q /@opencode/cli/; then echo OC_V2; "
                            + "if l=$(timeout 45 opencode auth list --standalone --format json 2>/dev/null) && r=$(printf '%s\\n' \"$l\" "
                            + "| jq -r '.[] | [\"OC_ROW\", .id, .name, ([.connections[] | select(.type == \"credential\") | .label] | join(\"; \")), "
                            + "([.connections[] | select(.type == \"credential\") | .id] | join(\",\"))] | @tsv'); then echo OC_LIST; "
                            + "printf '%s\\n' \"$r\"; fi; "
                            + "else jq -r 'keys | join(\", \")' /root/.local/share/opencode/auth.json 2>/dev/null; fi; echo OC_OK; "
                            + "echo VER=$(timeout 45 opencode --version 2>/dev/null)", 120);
                    if (out.contains("UPDATE_NOT_SETTLED")) { // (an update of it runs, or one cut off wasn't put right)
                        unsettled(then);
                        return;
                    }
                    if (moved(then)) return; // (a sign-in or sign-out began meanwhile: this says nothing about it)
                    if (out.contains("NOTINSTALLED")) {
                        version = "";
                        settle(then, Step.NEED_INSTALL, "");
                    } else {
                        opencode2 = out.contains("OC_V2");
                        // a slow phone's check may end before the version (issue #9): the last one known stays, or
                        // the sign-in and Go key would go from OpenCode's screen until a check that got it
                        String v = ver(out);
                        if (!v.isEmpty()) version = v;
                        // a slow phone may hit the timeout before OC_OK (issue #9): installed still means ready
                        int ok = out.indexOf("OC_OK");
                        String providers;
                        if (opencode2) {
                            boolean listed = out.contains("OC_LIST");
                            List<String> others = new ArrayList<>();
                            boolean cIn = false, gIn = false, gBuddy = false;
                            String cLabel = "";
                            for (String line : out.split("\n")) {
                                if (!line.startsWith("OC_ROW\t")) continue;
                                String[] f = line.split("\t", -1);
                                if (f.length < 5) continue;
                                boolean creds = !f[4].trim().isEmpty();
                                if ("opencode".equals(f[1]) && creds) {
                                    cIn = true;
                                    cLabel = oneLine(f[3], 60); // (the organization's own name: outside text)
                                } else if ("opencode-go".equals(f[1]) && creds) {
                                    gIn = true;
                                    for (String id : f[4].split(",")) gBuddy |= OpenCodeGo.ours(id.trim());
                                } else if (!f[2].trim().isEmpty()) {
                                    others.add(oneLine(f[2], 60));
                                }
                            }
                            if (listed) { // (a list that timed out says nothing: the last state stays)
                                consoleIn = cIn;
                                consoleLabel = cLabel;
                                goIn = gIn;
                                goBuddy = gBuddy;
                                Prefs.setOpencodeAccounts(app, cIn, gIn);
                            }
                            // (Auto: only a list that answered without an account shows every model listed is free)
                            Prefs.setOpencodeFreeOnly(app, listed && !cIn);
                            providers = listed ? android.text.TextUtils.join(", ", others)
                                    : "free models".equals(plan) ? "" : plan;
                        } else {
                            consoleIn = goIn = goBuddy = false;
                            providers = ok < 0 ? "" : out.substring(0, ok).replace("OC_V2", "").trim();
                            // (Auto: an "opencode" key in auth.json is a Zen key, whose billed models are listed too;
                            // a check that ended before OC_OK shows nothing, so only marked-free ones count until the next)
                            Prefs.setOpencodeFreeOnly(app, ok >= 0 && !java.util.regex.Pattern.compile("(^|[\\s,])opencode([\\s,]|$)")
                                    .matcher(out.substring(0, ok)).find());
                        }
                        email = "";
                        plan = providers.isEmpty() ? "free models" : providers;
                        settle(then, Step.SIGNED_IN, "");
                        // its model list (free ones plus connected providers), for the model picker
                        String list = Linux.exec(app, "timeout 60 opencode models" + (opencode2 ? " --standalone" : "")
                                + " 2>/dev/null", 70);
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (String line : list.split("\n")) {
                            String m = line.trim();
                            if (m.matches("[A-Za-z0-9._-]+/\\S+")) a.put(new org.json.JSONArray().put(m).put(m.substring(m.indexOf('/') + 1)));
                        }
                        if (a.length() > 0) {
                            Prefs.setOpencodeModels(app, a.toString());
                            Models.set("opencode", a.toString());
                        }
                    }
                } else if (agy()) {
                    // signed in = its saved Google login (a file: Buddy's Linux has no keyring)
                    // (first its glibc, should a new Linux around the old home folder lack it; at once when it's there)
                    String out = Linux.exec(app, "[ -x " + AGY_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "[ ! -x /root/bin/buddy-agy ] || /root/bin/buddy-agy --buddy-ready >/dev/null 2>&1; "
                            + AGY_SIGNED + "; echo VER=$(" + AGY_BIN + " --version 2>/dev/null)", 180);
                    version = verOr(out);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                    } else if (out.contains("AGY_SIGNED")) {
                        email = "";
                        plan = "";
                        settle(then, Step.SIGNED_IN, "");
                        // its model list (depends on the plan), for the model picker: one lookup at a time, at most
                        // every 10 minutes (each screen refreshes the account; the helper's ping also updates it)
                        long now = System.currentTimeMillis();
                        if (agyModelsBusy || now - agyModelsAt < 600_000) return;
                        agyModelsBusy = true;
                        String list;
                        try {
                            list = Linux.exec(app, "timeout 40 " + AGY_BIN + " models 2>/dev/null", 50);
                        } finally {
                            agyModelsBusy = false;
                        }
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (String line : list.split("\n")) {
                            String[] f = line.trim().split("\t");
                            if (f.length == 2 && f[0].matches("[A-Za-z0-9._-]+")) a.put(new org.json.JSONArray().put(f[0]).put(f[1].trim()));
                        }
                        if (a.length() > 0) {
                            agyModelsAt = now;
                            Prefs.setAgyModels(app, a.toString());
                            Models.set("agy", a.toString());
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (grok()) {
                    // signed in = its saved login (auth.json, which also has the account's email)
                    String out = Linux.exec(app, "[ -x " + GROK_BIN + " ] || { [ -x /root/.grok/bin/grok ] && mkdir -p /root/.local/bin"
                            + " && ln -sf /root/.grok/bin/grok " + GROK_BIN + "; }; "
                            + "[ -x " + GROK_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "[ -s " + GROK_AUTH + " ] && echo GROK_SIGNED=$(jq -r '[.[].email // empty] | first // empty' "
                            + GROK_AUTH + " 2>/dev/null); echo VER=$(" + GROK_BIN + " --version 2>/dev/null)", 60);
                    version = verOr(out);
                    Matcher signed = Pattern.compile("GROK_SIGNED=(\\S*)").matcher(out);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                    } else if (signed.find()) {
                        email = signed.group(1);
                        plan = "";
                        settle(then, Step.SIGNED_IN, "");
                        // its model list ("  * grok-4.7 (default)" lines), for the model picker: as for Antigravity's,
                        // one lookup at a time, at most every 10 minutes
                        long now = System.currentTimeMillis();
                        if (grokModelsBusy || now - grokModelsAt < 600_000) return;
                        grokModelsBusy = true;
                        String list;
                        try {
                            list = Linux.exec(app, "timeout 40 " + GROK_BIN + " models 2>/dev/null", 50);
                        } finally {
                            grokModelsBusy = false;
                        }
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (String line : list.split("\n")) {
                            Matcher m = Pattern.compile("^\\s*[*-]\\s+([A-Za-z0-9._-]+)").matcher(line);
                            if (m.find()) a.put(new org.json.JSONArray().put(m.group(1)).put(m.group(1)));
                        }
                        if (a.length() > 0) {
                            grokModelsAt = now;
                            Prefs.setGrokModels(app, a.toString());
                            Models.set("grok", a.toString());
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (pi()) {
                    // ready once a provider is connected: a login or key in its auth.json (/login in its own screen), or a
                    // provider of the user's own in its models.json. Those are shown as the plan. Or, as for Claude Code
                    // and Codex, with a service saved in Buddy that it can use: then its chats run on that.
                    String out = Linux.exec(app, RECOVER + "pi >/dev/null 2>&1 || { echo UPDATE_NOT_SETTLED; exit 0; }; command -v pi >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "echo PI_TYPES=$(jq -r 'to_entries[] | \"\\(.key):\\(.value.type // \"\")\"' " + PI_DIR
                            + "/auth.json 2>/dev/null | paste -sd, -); "
                            + "echo PI_PROVIDERS=$({ jq -r 'keys[]' " + PI_DIR + "/auth.json; jq -r '.providers // {} | keys[]' "
                            + PI_DIR + "/models.json; } 2>/dev/null | sort -u | paste -sd, - | sed 's/,/, /g'); "
                            + "echo VER=$(PI_SKIP_VERSION_CHECK=1 pi --version 2>/dev/null)", 60);
                    if (out.contains("UPDATE_NOT_SETTLED")) { // (an update of it runs, or one cut off wasn't put right)
                        unsettled(then);
                        return;
                    }
                    version = verOr(out);
                    Matcher m = Pattern.compile("PI_PROVIDERS=(.*)").matcher(out);
                    String providers = m.find() ? m.group(1).trim() : "";
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                        return;
                    }
                    planIn = !providers.isEmpty();
                    apiKey = !Providers.forAgent(agent).isEmpty();
                    if (planIn || apiKey) {
                        email = "";
                        plan = planIn ? piNames(providers) : keyPlan();
                        Matcher tm = Pattern.compile("PI_TYPES=(.*)").matcher(out);
                        piTypes = planIn && tm.find() ? tm.group(1).trim() : "";
                        settle(then, Step.SIGNED_IN, "");
                        if (!planIn) return; // (no models of its own to list)
                        // the models of the providers connected ("provider  model  context …" rows), for the model
                        // picker; at most every 10 minutes
                        long now = System.currentTimeMillis();
                        if (piModelsBusy || now - piModelsAt < 600_000) return;
                        piModelsBusy = true;
                        String list;
                        try {
                            list = Linux.exec(app, "PI_SKIP_VERSION_CHECK=1 timeout 40 pi --list-models 2>/dev/null", 50);
                        } finally {
                            piModelsBusy = false;
                        }
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (String line : list.split("\n")) {
                            String[] f = line.trim().split("\\s+");
                            if (f.length >= 2 && !"provider".equals(f[0]) && f[0].matches("[A-Za-z0-9._-]+"))
                                a.put(new org.json.JSONArray().put(f[0] + "/" + f[1]).put(f[1]));
                        }
                        if (a.length() > 0) {
                            piModelsAt = now;
                            Prefs.setPiModels(app, a.toString());
                            Models.set("pi", a.toString());
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (vibe()) {
                    // signed in = a Mistral API key in Vibe's own .env (put there by useKey, or by the account's
                    // sign-in, which marks it with VIBE_MARK: planIn)
                    String out = Linux.exec(app, "[ -x " + VIBE_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "grep -qs '^MISTRAL_API_KEY=.' " + VIBE_ENV + " && echo VIBE_SIGNED; "
                            + "grep -qsx '" + VIBE_MARK + "' " + VIBE_ENV + " && echo VIBE_ACCOUNT; "
                            + "echo VER=$(" + VIBE_BIN + " --version 2>/dev/null)", 90);
                    version = verOr(out);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                    } else if (out.contains("VIBE_SIGNED")) {
                        email = "";
                        plan = "";
                        planIn = out.contains("VIBE_ACCOUNT");
                        settle(then, Step.SIGNED_IN, "");
                        // the models it accepts with this key (see vibe_models in buddy-run, which the ping runs too);
                        // at most every 10 minutes
                        long now = System.currentTimeMillis();
                        if (vibeModelsBusy || now - vibeModelsAt < 600_000) return;
                        vibeModelsBusy = true;
                        String list;
                        try {
                            list = Linux.exec(app, "cd /root/.buddy 2>/dev/null; timeout 60 " + VIBE_BIN
                                    + " -p x --model buddy-list-models --output streaming 2>&1 >/dev/null"
                                    + " | sed -n 's/.*Unknown model: .*Available: //p' | head -1; echo; echo CATALOG;"
                                    + " jq -r '.[]?.payload.models[]? | [.id, (.label // .id), ((.parameters.reasoning // [])"
                                    + " | join(\",\"))] | @tsv' /root/.vibe/model_catalog_cache.json 2>/dev/null", 80);
                        } finally {
                            vibeModelsBusy = false;
                        }
                        String a = vibeModels(list);
                        if (a != null) {
                            vibeModelsAt = now;
                            Prefs.setVibeModels(app, a);
                            Models.set("vibe", a);
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (hermes()) {
                    // ready as Pi is: once a provider is connected (a sign-in in its auth.json, or a key in its .env), or
                    // with a service saved in Buddy that it can use
                    // (a reader ended by a signal says so past the list, on the command's own output: 3)
                    String ended = "[ $? -lt 129 ] || echo " + ENDED_MARK + " >&3; ";
                    String out = look(app, "[ -x " + HERMES_BIN + " ] || { echo NOTINSTALLED; exit 0; }; exec 3>&1; "
                            + "echo HERMES_PROVIDERS=$({ jq -r '((.credential_pool // {}) | to_entries[] | select(.value | map(select(.source? != \"claude_code\")) | length > 0)"
                            // (not one borrowed from Claude Code in the terminal: Buddy's chats don't use it)
                            + " | .key), ((.providers // {}) | keys[])' /root/.hermes/auth.json; " + ended + "/root/bin/buddy-hermes"
                            + " --buddy-keys; " + ended + "} 2>/dev/null"
                            + " | sort -u | paste -sd, - | sed 's/,/, /g'); "
                            + "echo VER=$(" + HERMES_BIN + " --version 2>/dev/null)", 60);
                    version = verOr(out);
                    Matcher m = Pattern.compile("HERMES_PROVIDERS=(.*)").matcher(out);
                    String providers = m.find() ? m.group(1).trim() : "";
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                        return;
                    }
                    planIn = !providers.isEmpty();
                    apiKey = !Providers.forAgent(agent).isEmpty();
                    if (planIn || apiKey) {
                        email = "";
                        plan = planIn ? piNames(providers) : keyPlan();
                        settle(then, Step.SIGNED_IN, "");
                        if (!planIn) return; // (no models of its own to list)
                        // the models of the providers connected, as the helper's ping finds them; at most every 10 minutes
                        long now = System.currentTimeMillis();
                        if (hermesModelsBusy || now - hermesModelsAt < 600_000) return;
                        hermesModelsBusy = true;
                        final int signIn = hermesSignIn;
                        String list;
                        try {
                            list = Linux.exec(app, "timeout 120 " + HERMES_BIN + " --buddy-models /root/.buddy/hermes 2>/dev/null"
                                    + " | grep '^\\[\\[' > /root/.buddy/hermes-models.$$ && mv /root/.buddy/hermes-models.$$"
                                    + " /root/.buddy/hermes-models && cat /root/.buddy/hermes-models; rm -f /root/.buddy/hermes-models.$$", 130);
                        } finally {
                            hermesModelsBusy = false;
                        }
                        Matcher rows = Pattern.compile("(?m)^\\[\\[.*\\]\\]\\s*$").matcher(list);
                        if (signIn != hermesSignIn) {
                            // signed out meanwhile: the list is of the providers that are gone, and so is its file,
                            // which this wrote again after the sign-out removed it
                            Linux.exec(app, "rm -f /root/.buddy/hermes-models", 20);
                        } else if (rows.find()) {
                            hermesModelsAt = now;
                            Prefs.setHermesModels(app, rows.group().trim());
                            Models.set("hermes", rows.group().trim());
                        } else {
                            hermesModelsAt = now - 540_000; // (it didn't work this time: again in a minute)
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (muse()) {
                    // signed in = a Meta account's sign-in, or a Meta API key, in its auth.json. The account's sign-in
                    // keeps an api_key there too (with mechanism "oauth" and an access_token): those come first
                    String out = Linux.exec(app, "[ -x " + MUSE_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "echo MUSE_SIGNED=$(jq -r '.providers.meta // {} | if .mechanism == \"oauth\""
                            + " or (.access_token // \"\") != \"\" then \"account\" elif (.api_key // \"\") != \"\" then \"key\""
                            + " else empty end' " + MUSE_AUTH + " 2>/dev/null); "
                            + "echo MUSE_EMAIL=$(jq -r '.providers.meta.user_email // empty' " + MUSE_AUTH + " 2>/dev/null); "
                            + "echo VER=$(MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " --version 2>/dev/null)", 90);
                    version = verOr(out);
                    Matcher signed = Pattern.compile("MUSE_SIGNED=(key|account)").matcher(out);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                    } else if (signed.find()) {
                        planIn = "account".equals(signed.group(1));
                        Matcher em = Pattern.compile("MUSE_EMAIL=(\\S+@\\S+)").matcher(out);
                        email = planIn && em.find() ? em.group(1) : "";
                        plan = "";
                        settle(then, Step.SIGNED_IN, "");
                        // its model list (`muse exec --list-models`, an id a line); at most every 10 minutes
                        long now = System.currentTimeMillis();
                        if (museModelsBusy || now - museModelsAt < 600_000) return;
                        museModelsBusy = true;
                        String list;
                        try {
                            // (kept where the helper keeps it too: a chat on Default runs on muse-spark-1.3 when it's
                            // in there, see run_muse)
                            list = Linux.exec(app, "cd /root/.buddy 2>/dev/null && MUSE_NO_AUTO_UPDATE=1 timeout 60 " + MUSE_BIN
                                    + " exec --list-models 2>/dev/null > muse-models.new && grep -qE '^[A-Za-z0-9._-]+$'"
                                    + " muse-models.new && mv muse-models.new muse-models; cat muse-models 2>/dev/null", 80);
                        } finally {
                            museModelsBusy = false;
                        }
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (String line : list.split("\n")) {
                            String m = line.trim();
                            // (its effort levels are the same for every model)
                            if (m.matches("[A-Za-z0-9._-]+")) a.put(new org.json.JSONArray().put(m).put(m).put(MUSE_EFFORTS));
                        }
                        if (a.length() > 0) {
                            museModelsAt = now;
                            Prefs.setMuseModels(app, a.toString());
                            Models.set("muse", a.toString());
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else if (copilot()) {
                    // signed in = its own saved login (with the account name), or the GitHub CLI's, which it uses too
                    String out = Linux.exec(app, RECOVER + "copilot >/dev/null 2>&1 || { echo UPDATE_NOT_SETTLED; exit 0; }; [ -x " + COPILOT_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "u=$(sed '/^ *\\/\\//d' " + COPILOT_CONFIG + " 2>/dev/null | jq -r 'select((.authTokens // {}) | length > 0)"
                            + " | .lastLoggedInUser.login // .loggedInUsers[0].login // \"?\"' 2>/dev/null); "
                            + "if [ -n \"$u\" ]; then echo COPILOT_SIGNED=$u; elif grep -qs 'oauth_token:' " + GH_HOSTS + "; then "
                            + "echo COPILOT_GH=$(sed -n 's/^ *user: *//p' " + GH_HOSTS + " | head -1); fi; "
                            + "echo VER=$(" + COPILOT_BIN + " --version 2>/dev/null)", 60);
                    if (out.contains("UPDATE_NOT_SETTLED")) { // (an update of it runs, or one cut off wasn't put right)
                        unsettled(then);
                        return;
                    }
                    version = verOr(out);
                    Matcher own = Pattern.compile("COPILOT_SIGNED=(\\S*)").matcher(out);
                    Matcher gh = Pattern.compile("COPILOT_GH=(\\S*)").matcher(out);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                    } else if (own.find() || gh.find()) {
                        viaGh = !own.reset().find();
                        email = viaGh ? gh.group(1) : "?".equals(own.group(1)) ? "" : own.group(1);
                        plan = "";
                        settle(then, Step.SIGNED_IN, "");
                        // the model ids its settings accept (`copilot help config`), as the helper's ping finds them;
                        // at most every 10 minutes
                        long now = System.currentTimeMillis();
                        if (copilotModelsBusy || now - copilotModelsAt < 600_000) return;
                        copilotModelsBusy = true;
                        String list;
                        try {
                            list = Linux.exec(app, "timeout 40 " + COPILOT_BIN + " help config 2>/dev/null", 50);
                        } finally {
                            copilotModelsBusy = false;
                        }
                        org.json.JSONArray a = new org.json.JSONArray();
                        boolean in = false;
                        for (String line : list.split("\n")) {
                            if (line.matches("^\\s*`model`:.*")) in = true;
                            else if (in && line.trim().isEmpty()) break;
                            else if (in) {
                                Matcher m = Pattern.compile("^\\s*- \"([A-Za-z0-9._-]+)\"$").matcher(line);
                                if (m.find()) a.put(new org.json.JSONArray().put(m.group(1)).put(m.group(1)));
                            }
                        }
                        if (a.length() > 0) {
                            copilotModelsAt = now;
                            Prefs.setCopilotModels(app, a.toString());
                            Models.set("copilot", a.toString());
                        }
                    } else {
                        settle(then, Step.SIGNED_OUT, "");
                    }
                } else {
                    String out = look(app, RECOVER + "codex >/dev/null 2>&1 || { echo UPDATE_NOT_SETTLED; exit 0; }; command -v codex >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "codex login status 2>&1; " + IF_ENDED + "echo VER=$(codex --version 2>/dev/null)", 60);
                    if (out.contains("UPDATE_NOT_SETTLED")) { // (an update of it runs, or one cut off wasn't put right)
                        unsettled(then);
                        return;
                    }
                    version = verOr(out);
                    String low = out.toLowerCase(Locale.ROOT);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                    } else {
                        boolean logged = low.contains("logged in") && !low.contains("not logged in");
                        planIn = logged && !low.contains("api key");
                        apiKey = !Providers.forAgent(agent).isEmpty();
                        if (logged || apiKey) {
                            email = "";
                            plan = planIn ? out.contains("ChatGPT") ? "ChatGPT" : "" : apiKey ? keyPlan() : "";
                            settle(then, Step.SIGNED_IN, "");
                        } else {
                            settle(then, Step.SIGNED_OUT, "");
                        }
                    }
                }
            } catch (Exception e) {
                settle(then, Step.ERROR, app.getString(R.string.account_check_failed, name(), e.getMessage()));
            }
        }).start();
    }

    private static volatile long hermesWarmAt;

    /** A chat of this agent was opened: Hermes takes many seconds to start, so it starts now, and ends by itself after
     *  five minutes without a message (linux/buddy-hermes.py). */
    void warm(Context c, String backend) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (!hermes() || !agent.equals(backend) || !SetupState.signedIn(c, agent) || now - hermesWarmAt < 60_000) return;
        hermesWarmAt = now;
        HermesServer.start(c);
    }

    /** What installing this agent downloads, and how much. */
    int installSize() {
        return claude() ? R.string.signin_install_size_claude : opencode() ? R.string.signin_install_size_opencode
                : agy() ? R.string.signin_install_size_agy : grok() ? R.string.signin_install_size_grok
                : copilot() ? R.string.signin_install_size_copilot : pi() ? R.string.signin_install_size_pi
                : vibe() ? R.string.signin_install_size_vibe : muse() ? R.string.signin_install_size_muse
                : hermes() ? R.string.signin_install_size_hermes : R.string.signin_install_size_codex;
    }

    /** The user's Install button: a question first when it would go over mobile data. */
    void askInstall(android.app.Activity a) {
        Ui.askMetered(a, Ui.downloadNote(a, a.getString(installSize())), a.getString(R.string.setup_install), () -> install(a));
    }

    /** Installs Buddy's Linux (4 MB) if needed, then the agent: Claude Code (~230 MB) or Codex. */
    void install(Context c) {
        app = c.getApplicationContext();
        if (busy()) return;
        final Context app = c.getApplicationContext();
        errorDetail = "";
        // without any network it can't begin (not a failed install: Check Buddy has nothing to say of it)
        android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
        if (cm != null && cm.getActiveNetwork() == null) {
            set(Step.ERROR, app.getString(R.string.account_install_network));
            return;
        }
        // an agent, node and Alpine's packages take a few hundred MB: ask for about 1 GB before starting
        long free = new android.os.StatFs(app.getFilesDir().getPath()).getAvailableBytes();
        if (free < 1024L * 1024 * 1024) {
            String needed = app.getString(R.string.account_install_space_needed,
                    android.text.format.Formatter.formatShortFileSize(app, free));
            Prefs.setInstallFailure(app, agent, "", needed);
            set(Step.ERROR, needed);
            return;
        }
        updateFrom = updateTarget = ""; // (an earlier update's: its versions aren't this install's)
        updateStep = INSTALL;
        stopAsked = false;
        progress.install(android.os.SystemClock.elapsedRealtime());
        set(Step.INSTALLING, app.getString(R.string.account_setting_up_linux));
        new Thread(() -> {
            int step = R.string.account_setting_up_linux; // (where it failed, for Check Buddy)
            try {
                synchronized (Account.class) { // both agents use apk; don't run it twice at once
                    Linux.install(app);
                    Helper.sync(app); // (also points apk and npm at the chosen download server, see Mirrors)
                    new java.io.File(Linux.root(app), "tmp/buddy-update-" + agent + ".gate").delete(); // (see runUpdate)
                    progress.tools(android.os.SystemClock.elapsedRealtime());
                    set(Step.INSTALLING, app.getString(step = R.string.account_installing_tools));
                    String o = runUpdate(app, Linux.apk(240) + "update -q && /root/bin/buddy-progress " + Linux.apk(240)
                            + "add -q bash curl jq libgcc libstdc++ ripgrep git ca-certificates procps coreutils findutils"
                            + (claude() || agy() || grok() || vibe() || muse() || hermes() ? "" : " nodejs npm")
                            + (agy() ? " util-linux-misc" : "") // script: Antigravity's sign-in needs a terminal
                            + (Edition.PYTHON || vibe() || hermes() ? " python3" : "") // (Vibe and Hermes are written in it)
                            + (vibe() ? " zstd" : "") // for the glibc it runs on
                            + " && echo TOOLS_OK", 1200);
                    if (!o.contains("TOOLS_OK")) throw new IOException(Linux.lockNote(app, tail(words(o))));
                }
                progress.start(android.os.SystemClock.elapsedRealtime());
                set(Step.INSTALLING, app.getString(step = R.string.account_downloading, name()));
                String o = runUpdate(app, installCommand(), hermes() ? 3600 : vibe() || muse() ? 2400 : 1800);
                if (!o.contains("AGENT_OK")) throw new IOException(tail(words(o)));
                Prefs.setInstallFailure(app, agent, null, null);
                checkFollows = true;
                set(Step.SIGNED_OUT, "");
                refresh(app);
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage()), plain = plainError(app, raw);
                Prefs.setInstallFailure(app, agent, app.getString(step, name()), raw);
                errorDetail = plain == null ? "" : raw;
                set(Step.ERROR, plain != null ? plain : app.getString(R.string.account_install_failed, raw));
            }
        }).start();
    }

    /**
     * What installs this agent in Buddy's Linux, its tools being there. It says how far it is as an update does
     * (linux/buddy-progress), and AGENT_OK once the agent answers.
     */
    private String installCommand() {
        String run = "/root/bin/buddy-progress run ";
        if (claude()) return "curl -fsSL https://claude.ai/install.sh -o /tmp/install.sh && " + run + "installer bash /tmp/install.sh && "
                + answers("/root/.local/bin/claude");
        // Buddy's script (linux/buddy-agy): Google's build is for glibc, and its installer refuses Alpine
        if (agy()) return "/root/bin/buddy-agy --buddy-update && " + answers(AGY_BIN);
        // xAI's installer fetches one static binary (it runs on Alpine as it is) into ~/.grok/bin and links it
        // in ~/.local/bin, but only when that folder exists already; otherwise it links in /usr/local/bin.
        // With Grok as the first agent nothing had made ~/.local/bin yet (Claude Code's installer does), so
        // Buddy makes it first, and links the binary there itself should the installer not have.
        if (grok()) return "mkdir -p /root/.local/bin && curl -fsSL https://x.ai/cli/install.sh -o /tmp/grok-install.sh && { "
                + run + "installer bash /tmp/grok-install.sh; [ -x " + GROK_BIN + " ] || ln -sf /root/.grok/bin/grok " + GROK_BIN + "; "
                + answers(GROK_BIN) + "; }";
        // as Pi's own guide says for npm: it needs no install scripts
        if (pi()) return npm(PI_PACKAGE + " --ignore-scripts") + answers("PI_SKIP_VERSION_CHECK=1 pi");
        // Buddy's script (linux/buddy-vibe): Vibe's glibc build on Alpine, in a folder of its own
        if (vibe()) return "mkdir -p /root/.local/bin && { " + run + "vibe /root/bin/buddy-vibe --buddy-install; ln -sf /root/bin/buddy-vibe "
                + VIBE_BIN + "; " + answers(VIBE_BIN) + "; }";
        // Buddy's script (linux/buddy-hermes): Hermes's release and its packages, in a folder of its own
        // (with the gate it says how far it is, as in an update; nothing else makes that folder in an install)
        if (hermes()) return "mkdir -p /root/.local/bin; BUDDY_UPDATE_GATE=/tmp/buddy-update-hermes.gate /root/bin/buddy-hermes --buddy-install"
                + " && ln -sf /root/bin/buddy-hermes " + HERMES_BIN + " && " + answers(HERMES_BIN);
        // Meta's installer puts its launcher and the binary it downloads (static, so it runs on Alpine as it
        // is) in one folder: a folder of its own here (the Storage page measures it), its launcher linked in
        // ~/.local/bin (it finds its folder through the link); the shell profiles stay as they are
        if (muse()) return "mkdir -p /root/.local/bin " + MUSE_DIR + " && curl -fsSL https://dev.meta.ai/install.sh -o /tmp/muse-install.sh"
                + " && { MUSE_INSTALL_DIR=" + MUSE_DIR + " MUSE_NO_MODIFY_PATH=1 " + run + "muse bash /tmp/muse-install.sh; ln -sf "
                + MUSE_DIR + "/muse " + MUSE_BIN + "; " + answers("MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN) + "; }";
        // npm @github/copilot, always a fresh install (COPILOT_REMOVE), then unpacked (COPILOT_UNPACK)
        if (copilot()) return COPILOT_REMOVE + npm("@github/copilot") + COPILOT_UNPACK + " " + answers(COPILOT_BIN);
        // OpenCode 2 (npm @opencode/cli), always a fresh install (OC_REMOVE), with its install script (see linux/buddy-update)
        if (opencode()) return OC_REMOVE + npm("@opencode/cli", "--allow-scripts=@opencode/cli") + OC_GLIBC + " " + answers("opencode");
        return npm("@openai/codex") + answers("codex");
    }

    /** npm installs it, and beside it, for as long as that takes, what it has fetched is said (as in linux/buddy-update). */
    private static String npm(String spec) {
        return npm(spec, "");
    }

    /** allow: a flag for the install alone (an install that only lists what it would fetch refuses it). */
    private static String npm(String spec, String allow) {
        return " /root/bin/buddy-progress npm " + spec + " 2>/dev/null </dev/null & w=$!; npm install -g " + allow + " " + spec
                + " >/tmp/npm.log 2>&1; kill $w 2>/dev/null; wait $w; echo BUDDY_PROGRESS install 0 0; tail -5 /tmp/npm.log; ";
    }

    private static String answers(String program) {
        return "echo BUDDY_STEP check && " + program + " --version && echo AGENT_OK";
    }

    /** What a command read by runUpdate printed, without the lines that only say how far it was. */
    private static String words(String o) {
        return o.replaceAll("(?m)^(BUDDY_.*)?\\n", "");
    }

    /**
     * Something uses this agent's files, or an install or update of any agent runs (one at a time: they share npm and
     * Alpine's packages), or a backup reads them. Main thread.
     */
    private boolean inUse(Context c) {
        for (Account a : ALL) if (a.busy() || a.updating) return true;
        return AgentUpdates.atWork(c, agent) || Backup.running() || opencode() && WarmUp.running()
                || claude() && (RemoteSession.running() || ClaudeDictation.running())
                || "codex".equals(agent) && (CodexLive.on() || CodexSpeech.active() || CodexDictation.active()
                || CodexRemote.running());
    }

    /**
     * Removes this agent from Buddy's Linux: its saved sign-in first (while its own commands still work), then its
     * program and packages. Its own folder of settings and conversations stays, and so do Buddy's chats: installed
     * again, they go on. False when it can't be now (inUse). Main thread.
     */
    boolean uninstall(Context c) {
        app = c.getApplicationContext();
        if (inUse(app)) return false;
        final Context app = c.getApplicationContext();
        errorDetail = "";
        // (from now on nothing new starts on it: what offers agents asks for a signed-in one)
        Prefs.setAgentState(app, agent, Step.NEED_INSTALL.name());
        set(Step.REMOVING, app.getString(R.string.account_removing, name()));
        new Thread(() -> {
            try {
                if ("codex".equals(agent)) CodexDictation.stopServer();
                clearCredentials(app);
                String o = Linux.exec(app, removeCommand(), 900);
                if (!o.contains("REMOVED_OK")) throw new IOException(tail(o));
                Prefs.setInstallFailure(app, agent, null, null);
                if (opencode()) Prefs.setOpencodeAccounts(app, false, false); // its account and Go key aren't there any more
                version = email = plan = updateNote = updateOutput = updatedTo = "";
                updateFailed = token = apiKey = viaGh = consoleIn = goIn = goBuddy = opencodeLoaded = opencode2 = false;
                consoleLabel = piTypes = "";
                if (hermes()) hermesVia = "chatgpt";
                userCode = url = state = null;
                main.post(() -> {
                    // (new chats would open on an agent that isn't there: they get the next one that is ready)
                    String next = agent.equals(Prefs.backend(app)) ? nextReady(app) : null;
                    if (next != null) Prefs.setBackend(app, next);
                    changedNow();
                });
                checkFollows = true;
                set(Step.NEED_INSTALL, "");
                refresh(app);
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage()), plain = plainError(app, raw);
                errorDetail = plain == null ? "" : raw;
                set(Step.ERROR, plain != null ? plain : app.getString(R.string.account_remove_failed, name(), raw));
            }
        }).start();
        return true;
    }

    /** The agent new chats get once this one, their default, is removed: the first other one signed in, or null. */
    String nextReady(Context c) {
        for (Account a : ALL) if (a != this && SetupState.signedIn(c, a.agent)) return a.agent;
        return null;
    }

    /**
     * What to delete in Buddy's Linux to remove this agent: its program, what it unpacked or left of an update, and the
     * file of its sign-in. Its settings and conversations stay. Buddy's own scripts for it (/root/bin) too: installing
     * it again runs them.
     */
    private String[] files() {
        String npm = "/usr/local/lib/node_modules/", bin = "/usr/local/bin/", home = "/root/";
        if (claude()) return new String[]{home + ".local/bin/claude", bin + "claude", home + ".local/share/claude",
                home + ".cache/claude", home + ".cache/claude-cli-nodejs", home + ".claude/.credentials.json"};
        if (opencode()) return new String[]{npm + "@opencode/cli", npm + "@opencode/cli.old", npm + "@opencode/cli.gone.*",
                npm + "@opencode/.cli-*", npm + "opencode-ai", bin + "opencode", bin + "opencode2",
                home + ".cache/opencode", home + ".local/share/opencode/auth.json"};
        // (the glibc it came with stays: a few MB in the system's folders, and other programs may use it by now)
        if (agy()) return new String[]{AGY_BIN, bin + "agy", home + ".cache/buddy-agy", AGY_TOKEN, AGY_TOKEN_NEW};
        // (its program is in downloads, bin only links to it)
        if (grok()) return new String[]{GROK_BIN, bin + "grok", home + ".grok/bin", home + ".grok/downloads", home + ".grok/auth.json"};
        if (copilot()) return new String[]{npm + "@github/copilot", npm + "@github/copilot.old", npm + "@github/copilot.gone.*",
                bin + "copilot", COPILOT_BIN, home + ".cache/copilot/pkg"};
        if (pi()) return new String[]{npm + "@earendil-works/pi-coding-agent", npm + "@earendil-works/pi-coding-agent.old",
                npm + "@earendil-works/pi-coding-agent.gone.*", bin + "pi", PI_DIR + "/auth.json"};
        if (vibe()) return new String[]{VIBE_BIN, bin + "vibe", home + ".local/share/buddy-vibe"};
        if (muse()) return new String[]{MUSE_BIN, bin + "muse", MUSE_DIR};
        if (hermes()) return new String[]{HERMES_BIN, bin + "hermes", home + ".local/share/buddy-hermes", home + ".hermes/auth.json"};
        return new String[]{npm + "@openai/codex", npm + "@openai/codex.old", npm + "@openai/codex.gone.*", bin + "codex",
                home + ".codex/auth.json"};
    }

    /**
     * Deletes them, and says REMOVED_OK only when none is left. (Twice: under proot removing one name of a hard-linked
     * file renames another. Grok's installer also links its program as "agent".)
     */
    private String removeCommand() {
        String f = String.join(" ", files());
        return (grok() ? "for l in /root/.local/bin/agent /usr/local/bin/agent; do case \"$(readlink $l)\" in *.grok/*|*/grok) rm -f $l ;; esac; done; " : "")
                + "rm -rf /usr/local/lib/buddy-update/" + agent + " " + f + " 2>/dev/null; e=$(rm -rf " + f + " 2>&1);"
                + " for p in " + f + "; do if [ -e $p ] || [ -L $p ]; then echo \"$e\" | tail -n 3; echo \"$p is still there\"; exit 1; fi; done;"
                + " echo REMOVED_OK";
    }

    /**
     * Removes OpenCode (2 or 1.x) before npm installs it again. Its install hard-links the binary, and Buddy's
     * Linux fakes hard links with symlinks (proot --link2symlink): when npm replaces an installed copy and
     * deletes the old links, the new binary goes with them ("opencode: not found"). A fresh install is fine.
     * Twice: the first rm can leave the binary behind as a hidden .l2s file (~200 MB).
     */
    private static final String OC_REMOVE = " for i in 1 2; do rm -rf /usr/local/lib/node_modules/@opencode/cli"
            + " /usr/local/lib/node_modules/@opencode/.cli-* /usr/local/lib/node_modules/opencode-ai"
            + " /usr/local/bin/opencode /usr/local/bin/opencode2 2>/dev/null; done;";

    /** npm also fetches OpenCode's glibc build; Buddy's Alpine only runs the musl one, so drop the other (~200 MB). */
    private static final String OC_GLIBC = " rm -rf /usr/local/lib/node_modules/@opencode/cli/node_modules/@opencode/cli-linux-arm64;";

    private static final String AGY_BIN = "/root/.local/bin/agy";
    private static volatile boolean agyModelsBusy;
    private static volatile long agyModelsAt;
    /** Its Google sign-in, a file as Buddy's Linux has no keyring: since 1.6.2 a new one goes into the second (issue #254). */
    private static final String AGY_TOKEN = "/root/.gemini/antigravity-cli/antigravity-oauth-token", AGY_TOKEN_NEW = AGY_TOKEN + "-unified";
    /** Says AGY_SIGNED when there is one. */
    private static final String AGY_SIGNED = "{ [ -s " + AGY_TOKEN + " ] || [ -s " + AGY_TOKEN_NEW + " ]; } && echo AGY_SIGNED";

    private static final String GROK_BIN = "/root/.local/bin/grok";
    private static final String GROK_AUTH = "/root/.grok/auth.json";
    private static volatile boolean grokModelsBusy;
    private static volatile long grokModelsAt;

    /** Buddy's script (linux/buddy-vibe), linked here once Mistral Vibe is installed: Vibe's own build is for glibc. */
    private static final String VIBE_BIN = "/root/.local/bin/vibe";
    /** Where Vibe reads its API key (MISTRAL_API_KEY=…) when there's no keyring, as in Buddy's Linux. */
    private static final String VIBE_ENV = "/root/.vibe/.env";
    /** The line buddy-vibe --buddy-sign-in puts above the key it got from the account's sign-in (a pasted key has none). */
    private static final String VIBE_MARK = "# buddy: signed in with a Mistral account";
    /** Buddy's script (linux/buddy-hermes), linked here once Hermes is installed. */
    private static final String HERMES_BIN = "/root/.local/bin/hermes";
    private static volatile boolean hermesModelsBusy;
    private static volatile long hermesModelsAt;
    /** Goes up when Hermes is signed out: a list of models made across that is the old providers' (see refresh). */
    private static volatile int hermesSignIn;
    private static volatile boolean vibeModelsBusy;
    private static volatile long vibeModelsAt;

    /** Meta's launcher (a link to it), which runs the newest Muse Code binary it downloaded beside it, in MUSE_DIR. */
    private static final String MUSE_BIN = "/root/.local/bin/muse";
    static final String MUSE_DIR = "/root/.local/share/muse-code";
    /** Its sign-in: a Meta API key, or a Meta account's tokens. */
    private static final String MUSE_AUTH = "/root/.config/muse/auth.json";
    /** The effort levels `muse --reasoning-effort` takes for any model (its "none", "minimal" and "ultra" left out). */
    private static final String MUSE_EFFORTS = "low,medium,high,xhigh,max";
    private static volatile boolean museModelsBusy;
    private static volatile long museModelsAt;

    /**
     * Vibe's model list as JSON [[id, name, thinking levels], …] from what the refresh printed: the ids it accepts on
     * one line ("a, b, c", from its "Unknown model" answer), then "CATALOG" and its catalog's "id&lt;TAB&gt;name&lt;TAB&gt;levels"
     * rows. null when it named none.
     */
    static String vibeModels(String out) {
        int cat = out.indexOf("CATALOG");
        String ids = (cat < 0 ? out : out.substring(0, cat)).trim();
        java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        if (cat >= 0) {
            for (String line : out.substring(cat + 7).split("\n")) {
                String[] f = line.split("\t");
                if (f.length >= 2 && f[0].matches("[A-Za-z0-9._:-]+")) rows.put(f[0], f);
            }
        }
        org.json.JSONArray a = new org.json.JSONArray();
        for (String id : ids.split(",")) {
            id = id.trim();
            if (!id.matches("[A-Za-z0-9._:-]+")) continue;
            String[] r = rows.get(id);
            a.put(new org.json.JSONArray().put(id).put(r != null && !r[1].trim().isEmpty() ? r[1].trim() : id)
                    .put(r != null && r.length > 2 ? r[2].trim() : ""));
        }
        return a.length() == 0 ? null : a.toString();
    }

    private static final String PI_PACKAGE = "@earendil-works/pi-coding-agent";
    private static final String PI_DIR = "/root/.pi/agent";
    private static volatile boolean piModelsBusy;
    private static volatile long piModelsAt;

    /** Buddy's wrapper (linux/buddy-copilot), linked here once Copilot is installed: npm's copilot doesn't run here. */
    private static final String COPILOT_BIN = "/root/.local/bin/copilot";
    /** Its saved login (and its comment lines, which jq can't read); the GitHub CLI's, which it also signs in with. */
    private static final String COPILOT_CONFIG = "/root/.copilot/config.json";
    private static final String GH_HOSTS = "/root/.config/gh/hosts.yml";
    private static volatile boolean copilotModelsBusy;
    private static volatile long copilotModelsAt;

    /** Removes npm's Copilot (its platform package is inside it) before installing it again: the unpack below deletes
     *  its executable, which npm would not bring back for the same version. */
    private static final String COPILOT_REMOVE = " g=$(npm root -g 2>/dev/null)/@github;"
            + " [ \"$g\" = /@github ] || rm -rf $g/copilot; rm -f /usr/local/bin/copilot;";

    /**
     * npm's copilot is a single-file executable that fails under proot ("Node-API symbol ... has not been loaded"). Run
     * once (any command but --version), it unpacks its JavaScript package into Copilot's cache, which Buddy's wrapper
     * runs on Node. Then the executable (~200 MB) and the other unpacked versions (~250 MB each) go.
     */
    private static final String COPILOT_UNPACK = " g=$(npm root -g)/@github; v=$(jq -r .version $g/copilot/package.json 2>/dev/null);"
            + " p=/root/.cache/copilot/pkg/linuxmusl-arm64; e=$g/copilot/node_modules/@github/copilot-linuxmusl-arm64/copilot;"
            + " [ -f $p/$v/.extraction-complete ] || (cd /tmp && $e help >/dev/null 2>&1);"
            + " if [ -n \"$v\" ] && [ -f $p/$v/.extraction-complete ]; then"
            + " mkdir -p /root/.local/bin && ln -sf /root/bin/buddy-copilot " + COPILOT_BIN + ";"
            + " rm -f $e;"
            + " for d in $p/*/; do [ \"$d\" = \"$p/$v/\" ] || rm -rf \"$d\"; done;"
            + " else echo \"Copilot $v did not unpack into $p\"; fi;";

    /** Copilot keeps its login in the system keychain, which Buddy's Linux hasn't got; without this setting it signs in
     *  but saves nothing ("the token was not saved"). The file is the user's settings: only this one key is set. */
    private static final String COPILOT_PLAINTEXT = "f=/root/.copilot/settings.json; mkdir -p /root/.copilot;"
            + " if [ -s $f ]; then sed '/^ *\\/\\//d' $f | jq '.storeTokenPlaintext = true' > $f.new && mv $f.new $f;"
            + " else echo '{\"storeTokenPlaintext\": true}' > $f; fi; chmod 600 $f;";

    /**
     * An npm agent's update cut off as it went in place (the phone restarted midway) is put right before the agent is
     * looked at: the version before it back (linux/buddy-update; nothing when no update was cut off, or one runs).
     */
    private static final String RECOVER = "[ ! -x /root/bin/buddy-update ] || BUDDY_UPDATE_WAIT=5 /root/bin/buddy-update --recover ";

    /**
     * An update of the agent isn't settled (buddy-update --recover said so): nothing is looked at now, the state stays
     * as it was (not "not installed": a half-restored agent isn't missing), and the next look tries again.
     */
    private void unsettled(long then) {
        refreshedAt = 0;
        if (step != Step.CHECKING) {
            if (Edition.ON_DEMAND_SERVICE) checkEnded(then);
            return;
        }
        String was = app == null ? null : Prefs.agentState(app, agent);
        if (was == null) { // (never looked at: nothing says it is signed in, and nothing is saved from this)
            settle(then, Step.ERROR, app == null ? "" : app.getString(R.string.account_check_failed, name(), "its update isn't finished, please try again."));
            return;
        }
        // (what was saved with the sign-in stays as it was saved: show saves these again)
        if ("SIGNED_IN".equals(was)) {
            planIn = Prefs.agentPlan(app, agent);
            token = Prefs.agentToken(app, agent);
        }
        try {
            settle(then, Step.valueOf(was), detail);
        } catch (IllegalArgumentException e) {
            settle(then, Step.SIGNED_IN, detail);
        }
    }

    /** The version the check printed, or the last one known when it printed none (a slow probe that timed out). */
    private String verOr(String out) {
        String v = ver(out);
        return v.isEmpty() ? version : v;
    }

    private static String ver(String out) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("VER=\\D*(\\d+\\.\\d+\\.\\d+)").matcher(out);
        return m.find() ? m.group(1) : "";
    }

    /** OpenCode 1.x is installed (npm opencode-ai): its update moves it to OpenCode 2. */
    boolean oldOpencode() {
        return opencode() && !opencode2 && !version.isEmpty();
    }

    /** Updates the agent to its latest version; {@link #updateNote} says what happened. */
    /**
     * Updates it (Check for updates on its page, or Update in a chat's agent menu, AgentUpdates): false when it can't
     * start now. One agent at a time, whichever screen asked (two npm installs at once got in each other's way), and
     * not while it is busy itself; OpenCode not while it warms up the model on this phone (that runs through it).
     */
    boolean update(Context c) {
        app = c.getApplicationContext();
        synchronized (Account.class) {
            if (busy() || opencode() && WarmUp.running()) return false;
            for (Account x : ALL) if (x.updating) return false;
            synchronized (this) { // (a Cancel meant for an earlier one doesn't reach this one: see stopUpdate)
                updateGen++;
                stopAsked = false;
                updating = true;
            }
        }
        final Context app = c.getApplicationContext();
        final String before = version;
        final boolean toV2 = oldOpencode();
        updateNote = "";
        updateFailed = false;
        updatedTo = "";
        updateTarget = "";
        updateFrom = before;
        updateStep = INSTALL;
        modelsAt = 0;
        progress.start(android.os.SystemClock.elapsedRealtime());
        updateEndedAt = 0;
        // (the npm agents and Hermes are installed beside the one in use: see linux/buddy-update)
        stoppable = pi() || copilot() || opencode() || hermes() || agent.equals("codex");
        switching = stopped = timedOut = false; // (stopAsked: above, with the update's number)
        failCode = updateOutput = "";
        new java.io.File(Linux.root(app), "tmp/buddy-update-" + agent + ".gate").delete();
        set(Step.INSTALLING, toV2 ? app.getString(R.string.account_downloading, "OpenCode 2")
                : app.getString(R.string.account_update_checking, name()));
        new Thread(() -> {
            String o = "";
            try {
                Helper.sync(app); // (buddy-update and buddy-hermes as this version of Buddy has them)
                // (an updater's own exit status through the pipe: after a failed one, no version is said, or the old
                // one answering would read as "up to date")
                String own = "set -o pipefail; ";
                if (claude()) {
                    o = runUpdate(app, own + "/root/bin/buddy-progress run claude /root/.local/bin/claude update 2>&1"
                            + " && { echo BUDDY_STEP check; echo VER=$(/root/.local/bin/claude --version); }", 900);
                } else if (agy()) {
                    // Buddy's script here too: a copy from before 1.6.2 asks for an Alpine build that is gone, and the
                    // newer ones need the glibc it puts in place first
                    o = runUpdate(app, own + "/root/bin/buddy-agy --buddy-update 2>&1 && { echo BUDDY_STEP check; echo VER=$("
                            + AGY_BIN + " --version); }", 1800);
                } else if (grok()) {
                    o = runUpdate(app, own + "/root/bin/buddy-progress run grok " + GROK_BIN + " update 2>&1 && { echo BUDDY_STEP check; echo VER=$("
                            + GROK_BIN + " --version); }", 900);
                } else if (vibe()) {
                    // Buddy's script brings it to PyPI's newest (Vibe's own updater runs uv, which isn't here)
                    o = runUpdate(app, own + "/root/bin/buddy-progress run vibe /root/bin/buddy-vibe --buddy-install 2>&1"
                            + " && { echo BUDDY_STEP check; echo VER=$(" + VIBE_BIN + " --version); }", 2400);
                } else if (hermes()) {
                    // Buddy's script brings it to the newest release (Hermes's own updater is for its installer's copy)
                    // (no version when it failed: the one there before stays, and what it said is shown)
                    o = runUpdate(app, "BUDDY_UPDATE_GATE=/tmp/buddy-update-hermes.gate /root/bin/buddy-hermes --buddy-install 2>&1"
                            + " && echo VER=$(" + HERMES_BIN + " --version)", 3600);
                } else if (muse()) {
                    // its launcher's own update, now rather than in the background at its next start
                    o = runUpdate(app, own + "MUSE_SYNC_UPDATE=1 /root/bin/buddy-progress run muse " + MUSE_BIN + " --version 2>&1"
                            + " && { echo BUDDY_STEP check; echo VER=$(MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " --version); }", 2400);
                } else {
                    // npm's newest (Pi's own `pi update` is for its installer's copy; OpenCode 1.x moves to OpenCode 2,
                    // a new npm package that keeps 1.x's connected providers; Copilot is unpacked to run on Node)
                    o = runUpdate(app, "/root/bin/buddy-update " + agent + " 2>&1", 1800);
                }
                if (stopAsked) throw new Stopped();
                String after = ver(o);
                if (after.isEmpty() || !o.endsWith("[exit 0]")) throw new IOException();
                updatedTo = after; // (what it answered just now: kept, should the check after it come back without one)
                version = after; // (and the agent's version now: a later look that times out keeps it, see verOr)
                updateNote = after.equals(before) ? app.getString(R.string.account_update_latest, after)
                        : before.isEmpty() ? app.getString(R.string.account_updated, after)
                        : app.getString(R.string.account_updated_from, after, before);
                if (toV2 && !after.startsWith("2") && !after.matches("[3-9].*")) {
                    updateNote = app.getString(R.string.account_update_opencode2_failed, after);
                    updateFailed = true;
                }
            } catch (Stopped e) {
                // (what it left goes; the version before it stays, and is said so, once that's sure)
                if (putBack(app)) {
                    stopped = true;
                    updateNote = app.getString(R.string.agent_update_stopped, name(), before);
                } else {
                    updateFailed = true;
                    updateNote = app.getString(R.string.agent_update_stop_unsure, name());
                }
            } catch (Exception e) {
                // (cut off for time: what it left goes, as after Cancel)
                if (timedOut && stoppable) putBack(app);
                updateFailed = true;
                updateOutput = o.isEmpty() ? String.valueOf(e.getMessage()) : said(o);
                updateNote = failNote(app);
            }
            updateProc = null;
            modelsAt = android.os.SystemClock.elapsedRealtime();
            progress.lists();
            updateStep = MODELS;
            updating = false;
            // (its model list may have changed with it: looked at again now, not up to ten minutes later)
            agyModelsAt = grokModelsAt = piModelsAt = vibeModelsAt = hermesModelsAt = museModelsAt = copilotModelsAt = 0;
            Models.lookAgain();
            set(Step.CHECKING, "");
            refresh(app);
            Models.refresh(app); // (and the lists that come from Buddy's Linux at large: Codex's, OpenCode's)
        }).start();
        return true;
    }

    /** Cancel stopped the update (its thread then removes what it left). */
    private static final class Stopped extends Exception {
    }

    /** The update ran out of time (and was ended), and how it said it failed (BUDDY_FAIL), if it did. */
    private volatile boolean timedOut;
    private volatile String failCode = "";

    /** After an update was stopped: what it left goes, and what it moved comes back. False when that isn't sure. */
    private boolean putBack(Context app) {
        try {
            String r = Linux.exec(app, hermes() ? "/root/bin/buddy-hermes --buddy-cancel 2>&1"
                    : "/root/bin/buddy-update --cancel " + agent + " 2>&1", 180);
            return r.trim().endsWith("[exit 0]");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Why the update failed, in a plain sentence (the chat's line, the agent's page): from what the update said it was
     * (BUDDY_FAIL, see linux/buddy-update), else that it couldn't be updated. Its own last lines are in updateOutput.
     */
    private String failNote(Context app) {
        String to = updateTarget;
        if ("find".equals(failCode)) return app.getString(R.string.agent_update_failed_find, name());
        if (to.isEmpty()) return app.getString(R.string.agent_update_failed, name());
        switch (failCode) {
            case "install": return app.getString(R.string.agent_update_failed_install, name(), to);
            case "start": return app.getString(R.string.agent_update_failed_start, name(), to);
            case "back": return app.getString(R.string.agent_update_failed_back, name(), to);
            case "broken": return app.getString(R.string.agent_update_failed_broken, name(), to);
            default: return app.getString(R.string.agent_update_failed, name());
        }
    }

    /**
     * An update's command, run as Linux.exec runs one, and read as it goes: its steps (BUDDY_STEP), how much is done
     * (BUDDY_PROGRESS), the version it brings (BUDDY_TO) and how it failed (BUDDY_FAIL). What it says is kept as it comes:
     * its version line (VER=) and its last 200 lines (npm's can run to thousands). Cancel (stopUpdate) ends it with
     * everything it started. Out of time, it is ended unless it is going in place (the switch has the gate folder,
     * see linux/buddy-update): that isn't cut off halfway, it is waited for.
     */
    private String runUpdate(Context app, String shell, int timeoutSec) throws Exception {
        if (stopAsked) throw new Stopped();
        final Process p = Linux.builder(app, "/bin/sh", "-c", shell).start();
        updateProc = p;
        if (stopAsked) Linux.killTree(p); // (Cancel came as it started)
        p.getOutputStream().close();
        final java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<>();
        final String[] verLine = {""};
        Thread reader = new Thread(() -> {
            try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream(),
                    java.nio.charset.StandardCharsets.UTF_8))) {
                for (String l; (l = in.readLine()) != null; ) {
                    synchronized (tail) {
                        if (l.startsWith("VER=")) verLine[0] = l;
                        else if (!l.startsWith("BUDDY_PROGRESS ")) {
                            tail.addLast(l.length() > 2000 ? l.substring(0, 2000) : l);
                            if (tail.size() > 200) tail.removeFirst();
                        }
                    }
                    progress(l);
                }
            } catch (IOException ignored) {
            }
        });
        reader.start();
        boolean done = p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS);
        if (!done && !new java.io.File(Linux.root(app), "tmp/buddy-update-" + agent + ".gate").mkdir()) {
            done = p.waitFor(600, java.util.concurrent.TimeUnit.SECONDS);
        }
        if (!done) {
            timedOut = true;
            Linux.killTree(p);
        }
        reader.join(2000);
        synchronized (tail) {
            return String.join("\n", tail) + "\n" + verLine[0]
                    + (done ? "\n[exit " + p.exitValue() + "]" : "\n[timed out after " + timeoutSec + "s]");
        }
    }

    private void progress(String l) {
        l = l.trim();
        if (l.startsWith("BUDDY_STEP ")) {
            String step = l.substring(11).trim();
            if (step.equals("check") && updateStep == INSTALL) {
                updateStep = CHECK;
                progress.check();
            } else if (step.equals("switch")) {
                switching = true;
            }
            changedNow();
        } else if (l.startsWith("BUDDY_TO ")) {
            updateTarget = AgentUpdates.numbers(l.substring(9));
            changedNow();
        } else if (l.startsWith("BUDDY_FAIL ")) {
            failCode = l.substring(11).trim();
        } else if (l.startsWith("BUDDY_PROGRESS ")) {
            progress.read(l.substring(15), android.os.SystemClock.elapsedRealtime());
        }
    }

    /**
     * A line of an update's output as a failed one shows it: no terminal colours, and no sign-in in a link nor a
     * token or key after its name (npm prints none, but an agent's own updater might).
     */
    static String shown(String l) {
        l = l.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "").replaceAll("[\\p{Cntrl}&&[^\t]]", "")
                .replaceAll("://[^/\\s@]+@", "://")
                .replaceAll("(?i)\\b((?:token|api[_-]?key|secret|password|passwd|authorization|bearer)\\b[\"']?\\s*[:=]?\\s*)\\S+", "$1…");
        return l.length() > 300 ? l.substring(0, 300) : l;
    }

    /** What an update said last, for its failure: its last lines, not its steps. */
    private static String said(String o) {
        StringBuilder b = new StringBuilder();
        for (String l : o.split("\n")) {
            if (l.trim().isEmpty() || l.startsWith("BUDDY_") || l.startsWith("[exit ") || l.startsWith("VER=")) continue;
            b.append(shown(l)).append('\n');
        }
        String[] lines = b.toString().trim().split("\n");
        return tail(String.join("\n", java.util.Arrays.copyOfRange(lines, Math.max(0, lines.length - 3), lines.length)));
    }

    /** Cancel, off the main thread (it looks through the phone's processes): done hears, on it, whether it stopped. */
    void stopUpdate(int gen, java.util.function.Consumer<Boolean> done) {
        new Thread(() -> {
            boolean ok = stopUpdate(gen);
            main.post(() -> done.accept(ok));
        }, "update-stop").start();
    }

    /** Cancel was pressed: the update is being stopped. */
    boolean stopping() {
        return updating && stopAsked;
    }

    /**
     * Cancel on the update's progress: false when it can't be stopped (any more). The update's own thread then
     * removes what it left, and says the version before it stays. The new version going in place can't be stopped
     * halfway: whichever of the two makes the gate folder first goes ahead (see linux/buddy-update).
     */
    synchronized boolean stopUpdate(int gen) {
        if (gen != updateGen || !updating || !stoppable || switching || stopAsked || app == null) return false;
        if (!new java.io.File(Linux.root(app), "tmp/buddy-update-" + agent + ".gate").mkdir()) {
            switching = true;
            changedNow();
            return false;
        }
        stopAsked = true;
        Process p = updateProc;
        if (p != null) Linux.killTree(p);
        changedNow();
        return true;
    }

    /** Starts the agent's login; the sign-in URL appears in {@link #url} when it's ready. */
    void startLogin(Context c) {
        startLogin(c, false);
    }

    /** remote = sign in on another device: Codex uses its device code; Claude and Antigravity show their link to open
     *  elsewhere. Antigravity has no login command: a one-line prompt asks for the sign-in first, then answers. It only
     *  offers the sign-in on a terminal ("no controlling terminal; cannot complete interactive login"), so it runs
     *  under script, which gives it one. Grok always signs in with a device code: its link carries the code, so here
     *  it opens in the browser and the user confirms the code there; remote shows the link and code as for Codex.
     *  Copilot's device code is typed on GitHub's page, which its link doesn't fill in: it always gets that screen.
     *  OpenCode (2.3+) signs in to an OpenCode account as Grok does: its device code is in the link it prints. Its
     *  other providers are connected in the terminal (opencode auth login), as Pi's are. Muse Code's Meta sign-in
     *  is a device code too, with the code in its link, as Grok's. Mistral Vibe signs in with its own browser sign-in
     *  (buddy-vibe --buddy-sign-in): the link needs no code, Mistral's page signs in and the script, polling, gets an
     *  API key for the account and saves it where a pasted one goes (useKey). */
    void startLogin(Context c, boolean onOtherDevice) {
        app = c.getApplicationContext();
        synchronized (this) { // (one sign-in at a time: a second one would leave the first out of Cancel's reach)
            if (busy() || login != null || pi() || opencode() && !signsInOpencode()) return;
        }
        final Context app = c.getApplicationContext();
        if (opencode()) Prefs.setOpencodeFreeOnly(app, false); // (an account on its way: Auto keeps to marked-free models)
        url = null;
        state = null;
        userCode = null;
        loginCancelled = false;
        remote = onOtherDevice || copilot();
        set(Step.WAITING_BROWSER, app.getString(R.string.signin_starting));
        new Thread(() -> {
            StringBuilder out = new StringBuilder();
            int exitCode = -1;
            try {
                Process p = (claude()
                        ? Linux.builder(app, "/root/.local/bin/claude", "auth", "login", "--claudeai")
                        : agy() ? Linux.builder(app, "/bin/sh", "-c", "command -v script >/dev/null || " + Linux.apk(120) + "add -q util-linux-misc;"
                                + " if " + AGY_BIN + " login --help 2>&1 | grep -q -e --no-browser; then c='login --no-browser'; else c='-p ok'; fi;"
                                // (a message sent signed out asked for the sign-in too, until 1.6.7 only refused it)
                                + " exec script -qec \"" + AGY_BIN + " $c\" /dev/null")
                        : grok() ? Linux.builder(app, GROK_BIN, "login", "--device-auth")
                        // (needs no terminal: it prints the code and the link, and waits for the approval)
                        : opencode() ? Linux.builder(app, "opencode", "auth", "login", "opencode", "--method", "device", "--standalone")
                        : muse() ? Linux.builder(app, "/usr/bin/env", "MUSE_NO_AUTO_UPDATE=1", MUSE_BIN, "login")
                        : vibe() ? Linux.builder(app, "/root/bin/buddy-vibe", "--buddy-sign-in")
                        // a ChatGPT account, with the same pages as Codex's, or a Claude one, with the same as Claude Code's
                        : hermes() ? Linux.builder(app, "/root/bin/buddy-hermes", "--buddy-sign-in",
                                toClaude() ? "claude" : onOtherDevice ? "chatgpt-code" : "chatgpt")
                        : copilot() ? Linux.builder(app, "/bin/sh", "-c", COPILOT_PLAINTEXT + " exec " + COPILOT_BIN
                                + " login --device-code")
                        : onOtherDevice ? Linux.builder(app, "codex", "login", "--device-auth")
                        : Linux.builder(app, "codex", "login")).start();
                synchronized (this) {
                    login = p;
                    loginIn = p.getOutputStream();
                }
                if (agy()) new Thread(() -> {
                    // signed in but agy still busy on its terminal (a first-run question nobody sees): stop it
                    try {
                        while (p.isAlive()) {
                            Thread.sleep(3000);
                            if (step == Step.FINISHING && System.currentTimeMillis() - codeSentAt > 20_000
                                    && Linux.exec(app, AGY_SIGNED, 20).contains("AGY_SIGNED")) {
                                Linux.killTree(p);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }).start();
                boolean device = grok() || copilot() || opencode() || muse() || onOtherDevice && !toClaude() && !agy() && !vibe(); // a device code
                // OpenCode's: only OpenCode's own site, printed after it says the authorization started, and whole
                // (the whitespace after it: output comes in pieces)
                Pattern u = Pattern.compile(opencode() ? "(?s)Authorization started.*?(https://(?:[a-z0-9-]+\\.)*opencode\\.ai/\\S*)\\s"
                        : vibe() ? "VIBE_SIGN_IN_URL (https://console\\.mistral\\.ai/\\S+)\\s"
                        : agy() ? "https://accounts\\.google\\.com/o/oauth2/auth\\?\\S+"
                        : grok() ? "https://accounts\\.x\\.ai/oauth2/device\\S*"
                        : muse() ? "https://auth\\.meta\\.com/\\S*device\\S*"
                        : copilot() ? "https://github\\.com/login/device"
                        : device ? "https://\\S*/codex/device\\S*" : "https://\\S*/oauth/authorize\\?\\S+");
                Pattern code = Pattern.compile("one-time code[^\\n]*\\n\\s*([A-Z0-9][A-Z0-9-]{4,15})");
                try (InputStream in = p.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                        String plain = stripAnsi(out.toString());
                        if (url == null) {
                            Matcher m = u.matcher(plain);
                            if (m.find()) {
                                url = opencode() || vibe() ? m.group(1) : m.group();
                                state = Uri.parse(url).getQueryParameter("state");
                                // a device flow (Codex, Grok, Copilot, OpenCode) also needs its code before the screen
                                // is useful (OpenCode prints the code first: it may have come in an earlier piece)
                                if (!device || userCode != null) set(Step.WAITING_BROWSER, "");
                            }
                        }
                        if (device && userCode == null) {
                            Matcher m = code.matcher(plain);
                            if (opencode()) { // "Enter code: ABCD-1234"
                                m = Pattern.compile("Enter code:\\s*([A-Za-z0-9][A-Za-z0-9-]{3,19})\\s").matcher(plain);
                                if (!m.find()) m = null;
                            } else if (!m.find()) {
                                m = Pattern.compile("\\b([A-Z0-9]{4,5}-[A-Z0-9]{4,6})\\b").matcher(plain);
                                if (!m.find()) m = null;
                            }
                            if (m != null) {
                                userCode = m.group(1);
                                if (url != null) set(Step.WAITING_BROWSER, "");
                            }
                        }
                    }
                }
                int exit = p.waitFor();
                exitCode = exit;
                // nothing printed: the exit code is all there is to show why
                if (exit != 0 && out.toString().trim().isEmpty()) out.append("exit ").append(exit);
                if (exit == 0) {
                    // signed in: bring Buddy back from the browser (or say so, where only the user can)
                    Foreground.open(app, new android.content.Intent(app, SignInActivity.class).putExtra("agent", agent)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                            app.getString(R.string.tools_handoff_signed_in, name()));
                }
            } catch (Exception e) {
                out.append("\n").append(e.getMessage());
            } finally {
                synchronized (this) {
                    login = null;
                    loginIn = null;
                }
            }
            url = null;
            // (Vibe's link carries the sign-in's own token: not in the error shown)
            final String why = tail(stripAnsi(out.toString()).replaceAll("VIBE_SIGN_IN_URL \\S+\\s*", ""));
            if (hermes()) hermesModelsAt = 0; // (another provider: its models are asked for now)
            if ((opencode() || hermes()) && exitCode != 0 && !loginCancelled) {
                // OpenCode is ready whether signed in or not (and Hermes with another provider), so a check would only
                // cover this up: its own words, and the check comes with Try again
                set(Step.ERROR, app.getString(R.string.signin_not_finished, why));
                return;
            }
            step = Step.CHECKING;
            refresh(app);
            main.postDelayed(() -> {
                if (step == Step.SIGNED_OUT) set(Step.ERROR, app.getString(R.string.signin_not_finished, why));
            }, 4000);
        }).start();
    }

    /** Hands Claude's one-time code to Claude Code. Returns false if no sign-in is waiting. */
    synchronized boolean submit(String code) {
        if (loginIn == null || code == null || code.trim().isEmpty()) return false;
        try {
            // Antigravity reads it on a terminal (see startLogin), where Enter is a carriage return
            loginIn.write((code.trim() + (agy() ? "\r" : "\n")).getBytes(StandardCharsets.UTF_8));
            loginIn.flush();
            codeSentAt = System.currentTimeMillis();
            set(Step.FINISHING, BuddyApp.str(R.string.signin_finishing));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    synchronized void cancelLogin() {
        if (login == null) return;
        loginCancelled = true;
        Linux.stop(login); // (with what it started: OpenCode has a private server, issue #111)
    }

    /** Is this a token `claude setup-token` makes (they start "sk-ant-oat")? An API key isn't. */
    static boolean looksLikeToken(String t) {
        return t != null && t.matches("sk-ant-oat[0-9A-Za-z_-]{16,}");
    }

    private static final String CLAUDE_SETTINGS = "f=$HOME/.claude/settings.json; mkdir -p $HOME/.claude; [ -s $f ] || echo '{}' > $f; ";

    /**
     * Signs Claude Code in with a token from `claude setup-token` (issue #19): Claude Code reads it from the env part of
     * its own settings file, in chats and in the terminal alike. It lives in Buddy's Linux, as the full sign-in's
     * credentials do.
     */
    void useToken(Context c, final String t) {
        if (!claude() || !looksLikeToken(t)) return;
        final Context app = c.getApplicationContext();
        set(Step.CHECKING, "");
        new Thread(() -> {
            try {
                Linux.exec(app, CLAUDE_SETTINGS + "jq --arg t '" + t + "' '.env.CLAUDE_CODE_OAUTH_TOKEN=$t' $f > $f.new"
                        + " && mv $f.new $f && chmod 600 $f", 60);
            } catch (Exception ignored) {
            }
            refresh(app);
        }).start();
    }

    /** Could this be an API key? One word of printable characters, long enough: what a paste of the whole key is. */
    static boolean looksLikeKey(String k) {
        return k != null && k.matches("[\\x21-\\x7e]{16,256}");
    }

    /**
     * Signs Mistral Vibe or Muse Code in with an API key the user pasted: Vibe's goes in its own .env (as `vibe --setup`
     * keeps it where there's no keyring), Muse's through its own `muse auth set`, into its auth.json. Both in Buddy's
     * Linux, as the other agents' sign-ins are. The key goes in on the command's input, never on a command line.
     * done gets null when it's saved, else what went wrong (on a background thread).
     */
    void useKey(Context c, final String key, final java.util.function.Consumer<String> done) {
        final Context app = c.getApplicationContext();
        if (!takesKey() || !looksLikeKey(key)) { // (the sheet checks first: still, its caller always hears back)
            if (done != null) done.accept(app.getString(R.string.signin_key_wrong));
            return;
        }
        if (busy()) { // (a sign-in in the browser or an install is under way: its code and Cancel stay on the page)
            if (done != null) done.accept(app.getString(R.string.signin_key_busy));
            return;
        }
        set(Step.CHECKING, "");
        new Thread(() -> {
            String error = null;
            try {
                String cmd = vibe()
                        ? "umask 077; mkdir -p /root/.vibe; f=" + VIBE_ENV + "; IFS= read -r k || [ -n \"$k\" ];"
                        + " { grep -v -e '^MISTRAL_API_KEY=' -e '^" + VIBE_MARK + "$' $f 2>/dev/null; printf 'MISTRAL_API_KEY=%s\\n' \"$k\"; } > $f.new"
                        + " && chmod 600 $f.new && mv $f.new $f && echo KEY_SAVED"
                        : "MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " auth set --api-key-stdin && echo KEY_SAVED";
                Process p = Linux.builder(app, "/bin/sh", "-c", cmd).start();
                try (OutputStream in = p.getOutputStream()) {
                    in.write((key.trim() + "\n").getBytes(StandardCharsets.UTF_8));
                }
                // (read on a thread of its own: reading here until the end would wait as long as the command does,
                // and the 60 s limit below would never come)
                final StringBuffer out = new StringBuffer();
                Thread reader = new Thread(() -> {
                    try (InputStream o = p.getInputStream()) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = o.read(buf)) > 0) if (out.length() < 20000) out.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    } catch (IOException ignored) {
                    }
                });
                reader.start();
                if (!p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
                    Linux.killTree(p);
                    out.append("\n").append(app.getString(R.string.signin_key_timeout));
                }
                reader.join(5000);
                if (!out.toString().contains("KEY_SAVED")) error = tail(stripAnsi(out.toString()));
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            }
            refresh(app);
            if (done != null) done.accept(error);
        }).start();
    }

    /** Signs out of the plan (or the account). Services saved in Buddy stay (Settings → Agents and models). */
    void logout(Context c) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            clearCredentials(app);
            refresh(app);
        }).start();
    }

    /** Removes the saved sign-in in Buddy's Linux. Used by sign-out and by uninstall (before the program goes). */
    private void clearCredentials(Context app) {
        try {
            // agy only signs out from its own screen (/logout). (A chat's run that was stopped may have left its own copy.)
            if (agy()) Linux.exec(app, "rm -f " + AGY_TOKEN + " " + AGY_TOKEN_NEW
                    + " /root/.buddy/sessions/*/agy-home/.gemini/antigravity-cli/antigravity-oauth-token*", 60);
            else if (grok()) Linux.exec(app, GROK_BIN + " logout", 60);
            // (every provider: its sign-ins and its keys in Hermes's .env; what else is there, memory, skills and chats stay)
            else if (hermes()) {
                hermesSignIn++; // (a list of its models being made now isn't kept; nor one begun before this is done)
                Linux.exec(app, "/root/bin/buddy-hermes --buddy-sign-out; rm -f /root/.buddy/hermes-models", 60);
                hermesSignIn++;
                hermesModelsAt = 0;
                Prefs.setHermesModels(app, "");
                Models.clear("hermes");
            }
            // (its own command: the key or the account's tokens go; a META_API_KEY of the user's shell isn't Buddy's)
            else if (muse()) Linux.exec(app, "MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " logout", 60);
            // Vibe has no sign-out command for a key: its line in Vibe's .env goes, anything else there stays
            else if (vibe()) Linux.exec(app, "f=" + VIBE_ENV + "; [ -f $f ] && grep -v -e '^MISTRAL_API_KEY=' -e '^"
                    + VIBE_MARK + "$' $f > $f.new;"
                    + " [ -f $f.new ] && chmod 600 $f.new && mv $f.new $f", 60);
            // Copilot has no sign-out command: its saved login goes (the GitHub CLI's, if any, stays)
            else if (copilot()) Linux.exec(app, "f=" + COPILOT_CONFIG + "; [ -f $f ] && sed '/^ *\\/\\//d' $f"
                    + " | jq 'del(.authTokens, .loggedInUsers, .lastLoggedInUser)' > $f.new && mv $f.new $f", 60);
            else if (claude() || "codex".equals(agent)) Linux.exec(app, claude() ? "claude auth logout" : "codex logout", 60);
            // a token signs Claude Code in as well: signing out takes it away too
            if (claude()) Linux.exec(app, CLAUDE_SETTINGS + "jq 'del(.env.CLAUDE_CODE_OAUTH_TOKEN) | if (.env // {}) == {} "
                    + "then del(.env) else . end' $f > $f.new && mv $f.new $f", 60);
        } catch (Exception ignored) {
        }
    }

    /**
     * Signs OpenCode out of every OpenCode account it has (Buddy's sign-in and one added in the terminal alike: the
     * screen says so). Its Go key and other providers stay. OpenCode's own words when it didn't finish.
     */
    void logoutOpencode(Context c) {
        if (!opencode() || busy()) return;
        final Context app = c.getApplicationContext();
        set(Step.CHECKING, "");
        new Thread(() -> {
            String out;
            try {
                out = Linux.exec(app, "l=$(timeout 45 opencode auth list --standalone --format json 2>/tmp/buddy-oc-list.err)"
                        + " || { cat /tmp/buddy-oc-list.err; rm -f /tmp/buddy-oc-list.err; exit 1; }; rm -f /tmp/buddy-oc-list.err; rc=0; "
                        + "for i in $(printf '%s\\n' \"$l\" | jq -r '.[] | select(.id == \"opencode\") | .connections[]"
                        + " | select(.type == \"credential\") | .id'); do case $i in *[!A-Za-z0-9_-]*) continue;; esac; "
                        + "timeout 45 opencode auth logout opencode \"$i\" --standalone </dev/null 2>&1 || rc=1; done; exit $rc", 200);
            } catch (Exception e) {
                out = String.valueOf(e.getMessage());
            }
            refreshedAt = 0;
            refresh(app); // (OpenCode works on either way: its state comes back as it is, not as an error)
            if (!out.contains("[exit 0]")) { // the reason, in OpenCode's words, on top of what the page shows
                final String why = app.getString(R.string.signin_opencode_sign_out_failed, tail(stripAnsi(out)));
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                        android.widget.Toast.makeText(app, why, android.widget.Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /** One line of at most max characters: text from outside (an organization's name) on Buddy's screens. */
    static String oneLine(String s, int max) {
        s = s == null ? "" : s.replaceAll("\\\\[ntr]", " ").replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return s.length() > max ? s.substring(0, max - 1).trim() + "…" : s;
    }

    /** "Services · DeepSeek, OpenRouter": the services this agent can use, for when it has no plan. */
    private String keyPlan() {
        StringBuilder b = new StringBuilder();
        for (Providers.P p : Providers.forAgent(agent)) b.append(b.length() == 0 ? "" : ", ").append(p.name);
        return BuddyApp.str(R.string.account_plan_api_key_at, b.toString());
    }

    /** The confirmation code if this text contains it, else null: Claude's "&lt;code&gt;#&lt;state&gt;", or the Google
     *  authorization code Antigravity's page shows ("4/0A…"; in the address bar it's URL-encoded, so not matched). */
    String findCode(CharSequence text) {
        if (text == null) return null;
        if (agy()) {
            Matcher m = Pattern.compile("(?<![A-Za-z0-9_/-])4/[0-9A-Za-z_-]{30,}").matcher(text);
            return m.find() ? m.group() : null;
        }
        String s = state;
        if (!toClaude() || s == null || s.isEmpty()) return null;
        Matcher m = Pattern.compile("[A-Za-z0-9_\\-]{16,}#" + Pattern.quote(s)).matcher(text);
        return m.find() ? m.group() : null;
    }

    /** Can run notification rules? A rule's run works for someone else's message and gets no shell, files or web;
     *  Buddy can't yet hold Antigravity to that (only its allow list is known), so its chats are for the user only. */
    boolean runsRules() {
        return !agy();
    }

    /** Signs in with a code pasted from the browser page (Claude Code, Antigravity). */
    boolean pastesCode() {
        return toClaude() || agy();
    }

    boolean waitingForCode() {
        return pastesCode() && step == Step.WAITING_BROWSER && url != null;
    }

    /** The account whose sign-in waits for its code, or null. */
    static Account waiting() {
        for (Account a : ALL) if (a.waitingForCode()) return a;
        return null;
    }

    static String stripAnsi(String s) {
        return s.replaceAll("\u001B\\[[0-9;?]*[ -/]*[@-~]", "").replaceAll("\u001B\\][^\u0007]*\u0007", "");
    }

    /** The common ways an install fails, in plain words (null: none of them; the raw output is shown instead). */
    private static String plainError(Context c, String out) {
        if (out.contains("No space left")) return c.getString(R.string.account_install_no_space);
        if (out.matches("(?s).*(Could not resolve host|curl: \\((6|7|28)\\)|ENOTFOUND|ETIMEDOUT|EAI_AGAIN|ECONNRESET"
                + "|Network is unreachable|temporary error \\(try again later\\)).*")) {
            return c.getString(R.string.account_install_network);
        }
        if (out.matches("(?s).*(error: 403|error: 429|\\b403 Forbidden|\\b429 Too Many|E403|E429).*")) {
            return c.getString(R.string.account_install_refused);
        }
        return null;
    }

    static String tail(String s) {
        s = s.trim();
        return s.length() > 300 ? "…" + s.substring(s.length() - 300) : s;
    }
}
