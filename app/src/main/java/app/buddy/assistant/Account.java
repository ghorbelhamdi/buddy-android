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
 * One agent (Claude Code, Codex, OpenCode, Kilo, Antigravity, Grok, Copilot, Pi, Mistral Vibe or Muse Code) inside
 * Buddy's built-in Linux: install it, sign in, check the account. Claude Code's and Antigravity's sign-ins show a
 * one-time code in the browser; Buddy reads it off the screen (accessibility), the clipboard, or a paste box. Codex's
 * sign-in returns to a local address inside Linux by itself; Grok's is a device code the user confirms in the browser,
 * Copilot's one they type on GitHub's page. OpenCode needs no sign-in (its free models work right away); from 2.3 on
 * it signs in to an OpenCode account (for Go's and Zen's models) with a device code as Grok does, and takes an
 * OpenCode Go key (OpenCodeGo). Kilo needs no forced sign-in (free / gateway models); other providers are connected
 * in the terminal, as they are for Pi, which has no models of its own. Mistral Vibe runs on a Mistral API key the
 * user pastes in Buddy; Muse Code on a Meta account (a device code, as Grok's) or a Meta API key pasted in Buddy.
 */
final class Account {
    enum Step { CHECKING, NEED_INSTALL, INSTALLING, SIGNED_OUT, WAITING_BROWSER, FINISHING, SIGNED_IN, ERROR }

    interface Listener {
        void onAccountChanged();
    }

    static final Account CLAUDE = new Account("claude");
    static final Account CODEX = new Account("codex");
    static final Account OPENCODE = new Account("opencode");
    static final Account KILO = new Account("kilo");
    static final Account AGY = new Account("agy");
    static final Account GROK = new Account("grok");
    static final Account COPILOT = new Account("copilot");
    static final Account PI = new Account("pi");
    static final Account VIBE = new Account("vibe");
    static final Account MUSE = new Account("muse");
    static final Account[] ALL = {CLAUDE, CODEX, OPENCODE, KILO, AGY, GROK, COPILOT, PI, VIBE, MUSE};

    static Account of(String agent) {
        return "codex".equals(agent) ? CODEX : "opencode".equals(agent) ? OPENCODE : "kilo".equals(agent) ? KILO
                : "agy".equals(agent) ? AGY : "grok".equals(agent) ? GROK : "copilot".equals(agent) ? COPILOT
                : "pi".equals(agent) ? PI : "vibe".equals(agent) ? VIBE : "muse".equals(agent) ? MUSE : CLAUDE;
    }

    /** Is this one of Buddy's agents ("claude", "codex", "opencode", "kilo", "agy", "grok", "copilot", "pi", "vibe" or "muse")? */
    static boolean known(String agent) {
        return of(agent).agent.equals(agent);
    }

    /** The agent's display name: "Claude Code", "Codex", "OpenCode", "Kilo", "Antigravity", "Grok", "Copilot", "Pi",
     *  "Mistral Vibe" or "Muse Code". */
    static String nameOf(String agent) {
        return of(agent).name();
    }

    /** Its command-line name, shown in mono labels: "claude-code", "codex", "opencode", "kilo", "agy", "grok", "copilot",
     *  "pi", "vibe" or "muse". */
    static String cliOf(String agent) {
        return "codex".equals(agent) ? "codex" : "opencode".equals(agent) ? "opencode" : "kilo".equals(agent) ? "kilo"
                : "agy".equals(agent) ? "agy" : "grok".equals(agent) ? "grok" : "copilot".equals(agent) ? "copilot"
                : "pi".equals(agent) ? "pi" : "vibe".equals(agent) ? "vibe" : "muse".equals(agent) ? "muse" : "claude-code";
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

    boolean kilo() {
        return "kilo".equals(agent);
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

    boolean muse() {
        return "muse".equals(agent);
    }

    /** Signs in with an API key pasted in Buddy (useKey): Mistral Vibe always, Muse Code instead of its Meta sign-in. */
    boolean takesKey() {
        return vibe() || muse();
    }

    /** Signs in to providers in its own screen (Buddy's terminal), not through Buddy: OpenCode, Kilo and Pi. */
    boolean connectsInTerminal() {
        return opencode() || kilo() || pi();
    }

    /** OpenCode, Kilo or Pi: providers are connected in the terminal, not via Buddy's OAuth flow. */
    boolean terminalAuth() {
        return connectsInTerminal();
    }

    /** Usable without paying, within limits (OpenCode/Kilo free models, Antigravity's, Grok's, Copilot's and Mistral's
     *  free plans). */
    boolean freeTier() {
        return opencode() || kilo() || agy() || grok() || copilot() || vibe();
    }

    String name() {
        return claude() ? "Claude Code" : opencode() ? "OpenCode" : kilo() ? "Kilo"
                : agy() ? "Antigravity" : grok() ? "Grok" : copilot() ? "Copilot" : pi() ? "Pi"
                : vibe() ? "Mistral Vibe" : muse() ? "Muse Code" : "Codex";
    }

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
     * The plan to show: OpenCode/Kilo's "free models" marker in the user's language, anything else as it is. For
     * OpenCode, its OpenCode account and Go key come first (they aren't in plan, see refresh).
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
                : kilo() ? R.string.account_tagline_kilo : agy() ? R.string.account_tagline_agy : grok() ? R.string.account_tagline_grok
                : copilot() ? R.string.account_tagline_copilot : pi() ? R.string.account_tagline_pi
                : vibe() ? R.string.account_tagline_vibe : muse() ? R.string.account_tagline_muse : R.string.account_tagline_codex);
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
        if (epoch == then) show(s, d);
    }

    private synchronized boolean moved(long then) {
        return epoch != then;
    }

    private void show(Step s, String d) {
        step = s;
        detail = d == null ? "" : d;
        Context a = app;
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
        return step == Step.INSTALLING || step == Step.WAITING_BROWSER || step == Step.FINISHING;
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
                if (!Linux.installed(app)) {
                    settle(then, Step.NEED_INSTALL, "");
                    return;
                }
                if (claude()) {
                    String out = Linux.exec(app, "[ -x /root/.local/bin/claude ] || { echo NOTINSTALLED; exit 0; }; "
                            + "claude auth status 2>/dev/null; echo; echo VER=$(claude --version 2>/dev/null)", 60);
                    if (out.contains("NOTINSTALLED")) {
                        settle(then, Step.NEED_INSTALL, "");
                        return;
                    }
                    version = ver(out);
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
                    String out = Linux.exec(app, "command -v opencode >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "if readlink -f \"$(command -v opencode)\" | grep -q /@opencode/cli/; then echo OC_V2; "
                            + "if l=$(timeout 45 opencode auth list --standalone --format json 2>/dev/null) && r=$(printf '%s\\n' \"$l\" "
                            + "| jq -r '.[] | [\"OC_ROW\", .id, .name, ([.connections[] | select(.type == \"credential\") | .label] | join(\"; \")), "
                            + "([.connections[] | select(.type == \"credential\") | .id] | join(\",\"))] | @tsv'); then echo OC_LIST; "
                            + "printf '%s\\n' \"$r\"; fi; "
                            + "else jq -r 'keys | join(\", \")' /root/.local/share/opencode/auth.json 2>/dev/null; fi; echo OC_OK; "
                            + "echo VER=$(timeout 45 opencode --version 2>/dev/null)", 120);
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
                } else if (kilo()) {
                    // installed means ready; gateway / providers via `kilo auth` in the terminal
                    String out = Linux.exec(app, "command -v kilo >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "timeout 45 kilo auth list --format json 2>/dev/null | jq -r '[.[].name] | join(\", \")' 2>/dev/null; "
                            + "echo KILO_OK; echo VER=$(timeout 45 kilo --version 2>/dev/null)", 120);
                    if (out.contains("NOTINSTALLED")) {
                        set(Step.NEED_INSTALL, "");
                    } else {
                        version = ver(out);
                        int ok = out.indexOf("KILO_OK");
                        String providers = ok < 0 ? "" : out.substring(0, ok).trim();
                        email = "";
                        plan = providers.isEmpty() ? "free models" : providers;
                        set(Step.SIGNED_IN, "");
                        String list = Linux.exec(app, "timeout 60 kilo models 2>/dev/null", 70);
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (String line : list.split("\n")) {
                            String m = line.trim();
                            if (m.matches("[A-Za-z0-9._-]+/\\S+")) {
                                a.put(new org.json.JSONArray().put(m).put(m.substring(m.indexOf('/') + 1)));
                            }
                        }
                        if (a.length() > 0) {
                            Prefs.setKiloModels(app, a.toString());
                            Models.set("kilo", a.toString());
                        }
                    }
                } else if (agy()) {
                    // signed in = its saved Google login (a file: Buddy's Linux has no keyring)
                    String out = Linux.exec(app, "[ -x " + AGY_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "[ -s " + AGY_TOKEN + " ] && echo AGY_SIGNED; echo VER=$(" + AGY_BIN + " --version 2>/dev/null)", 60);
                    version = ver(out);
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
                    version = ver(out);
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
                    String out = Linux.exec(app, "command -v pi >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "echo PI_TYPES=$(jq -r 'to_entries[] | \"\\(.key):\\(.value.type // \"\")\"' " + PI_DIR
                            + "/auth.json 2>/dev/null | paste -sd, -); "
                            + "echo PI_PROVIDERS=$({ jq -r 'keys[]' " + PI_DIR + "/auth.json; jq -r '.providers // {} | keys[]' "
                            + PI_DIR + "/models.json; } 2>/dev/null | sort -u | paste -sd, - | sed 's/,/, /g'); "
                            + "echo VER=$(PI_SKIP_VERSION_CHECK=1 pi --version 2>/dev/null)", 60);
                    version = ver(out);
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
                    version = ver(out);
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
                } else if (muse()) {
                    // signed in = a Meta account's sign-in, or a Meta API key, in its auth.json. The account's sign-in
                    // keeps an api_key there too (with mechanism "oauth" and an access_token): those come first
                    String out = Linux.exec(app, "[ -x " + MUSE_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "echo MUSE_SIGNED=$(jq -r '.providers.meta // {} | if .mechanism == \"oauth\""
                            + " or (.access_token // \"\") != \"\" then \"account\" elif (.api_key // \"\") != \"\" then \"key\""
                            + " else empty end' " + MUSE_AUTH + " 2>/dev/null); "
                            + "echo MUSE_EMAIL=$(jq -r '.providers.meta.user_email // empty' " + MUSE_AUTH + " 2>/dev/null); "
                            + "echo VER=$(MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " --version 2>/dev/null)", 90);
                    version = ver(out);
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
                    String out = Linux.exec(app, "[ -x " + COPILOT_BIN + " ] || { echo NOTINSTALLED; exit 0; }; "
                            + "u=$(sed '/^ *\\/\\//d' " + COPILOT_CONFIG + " 2>/dev/null | jq -r 'select((.authTokens // {}) | length > 0)"
                            + " | .lastLoggedInUser.login // .loggedInUsers[0].login // \"?\"' 2>/dev/null); "
                            + "if [ -n \"$u\" ]; then echo COPILOT_SIGNED=$u; elif grep -qs 'oauth_token:' " + GH_HOSTS + "; then "
                            + "echo COPILOT_GH=$(sed -n 's/^ *user: *//p' " + GH_HOSTS + " | head -1); fi; "
                            + "echo VER=$(" + COPILOT_BIN + " --version 2>/dev/null)", 60);
                    version = ver(out);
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
                    String out = Linux.exec(app, "command -v codex >/dev/null || { echo NOTINSTALLED; exit 0; }; "
                            + "codex login status 2>&1; echo VER=$(codex --version 2>/dev/null)", 60);
                    version = ver(out);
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

    /** Installs Buddy's Linux (4 MB) if needed, then the agent: Claude Code (~230 MB) or Codex. */
    void install(Context c) {
        app = c.getApplicationContext();
        if (busy()) return;
        final Context app = c.getApplicationContext();
        errorDetail = "";
        // an agent, node and Alpine's packages take a few hundred MB: ask for about 1 GB before starting
        long free = new android.os.StatFs(app.getFilesDir().getPath()).getAvailableBytes();
        if (free < 1024L * 1024 * 1024) {
            set(Step.ERROR, app.getString(R.string.account_install_space_needed,
                    android.text.format.Formatter.formatShortFileSize(app, free)));
            return;
        }
        set(Step.INSTALLING, app.getString(R.string.account_setting_up_linux));
        new Thread(() -> {
            try {
                synchronized (Account.class) { // both agents use apk; don't run it twice at once
                    Linux.install(app);
                    Helper.sync(app); // (also points apk and npm at the chosen download server, see Mirrors)
                    set(Step.INSTALLING, app.getString(R.string.account_installing_tools));
                    String o = Linux.exec(app, Linux.apk(240) + "update -q && " + Linux.apk(240) + "add -q bash curl jq libgcc libstdc++ ripgrep git "
                            + "ca-certificates procps coreutils findutils"
                            + (claude() || agy() || grok() || vibe() || muse() ? "" : " nodejs npm")
                            + (agy() ? " util-linux-misc" : "") // script: Antigravity's sign-in needs a terminal
                            + (vibe() ? " python3 zstd" : "") // Vibe's Python side, and zstd for the glibc it runs on
                            + " && echo TOOLS_OK", 1200);
                    if (!o.contains("TOOLS_OK")) throw new IOException(Linux.lockNote(app, tail(o)));
                }
                if (claude()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading_claude));
                    String o = Linux.exec(app, "curl -fsSL https://claude.ai/install.sh -o /tmp/install.sh && bash /tmp/install.sh"
                            + " && /root/.local/bin/claude --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (agy()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // Google's installer picks the Alpine (musl) build and puts agy in ~/.local/bin
                    String o = Linux.exec(app, "curl -fsSL https://antigravity.google/cli/install.sh -o /tmp/agy-install.sh"
                            + " && bash /tmp/agy-install.sh 2>&1 | tail -5 && " + AGY_BIN + " --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (grok()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // xAI's installer fetches one static binary (it runs on Alpine as it is) into ~/.grok/bin and links it
                    // in ~/.local/bin, but only when that folder exists already; otherwise it links in /usr/local/bin.
                    // With Grok as the first agent nothing had made ~/.local/bin yet (Claude Code's installer does), so
                    // Buddy makes it first, and links the binary there itself should the installer not have.
                    String o = Linux.exec(app, "mkdir -p /root/.local/bin"
                            + " && curl -fsSL https://x.ai/cli/install.sh -o /tmp/grok-install.sh"
                            + " && bash /tmp/grok-install.sh 2>&1 | tail -5"
                            + " && { [ -x " + GROK_BIN + " ] || ln -sf /root/.grok/bin/grok " + GROK_BIN + "; }"
                            + " && " + GROK_BIN + " --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (pi()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // as Pi's own guide says for npm: it needs no install scripts
                    String o = Linux.exec(app, "npm install -g --ignore-scripts " + PI_PACKAGE + " >/tmp/npm.log 2>&1;"
                            + " tail -5 /tmp/npm.log; PI_SKIP_VERSION_CHECK=1 pi --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (vibe()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // Buddy's script (linux/buddy-vibe): Vibe's glibc build on Alpine, in a folder of its own
                    String o = Linux.exec(app, "mkdir -p /root/.local/bin && /root/bin/buddy-vibe --buddy-install"
                            + " 2>&1 | tail -8 && ln -sf /root/bin/buddy-vibe " + VIBE_BIN + " && " + VIBE_BIN
                            + " --version && echo AGENT_OK", 2400);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (muse()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // Meta's installer puts its launcher and the binary it downloads (static, so it runs on Alpine as it
                    // is) in one folder: a folder of its own here (the Storage page measures it), its launcher linked in
                    // ~/.local/bin (it finds its folder through the link); the shell profiles stay as they are
                    String o = Linux.exec(app, "mkdir -p /root/.local/bin " + MUSE_DIR + " && curl -fsSL https://dev.meta.ai/install.sh"
                            + " -o /tmp/muse-install.sh && MUSE_INSTALL_DIR=" + MUSE_DIR + " MUSE_NO_MODIFY_PATH=1 bash"
                            + " /tmp/muse-install.sh </dev/null 2>&1 | tail -5 && ln -sf " + MUSE_DIR + "/muse " + MUSE_BIN
                            + " && MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " --version && echo AGENT_OK", 2400);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (copilot()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // npm @github/copilot, always a fresh install (COPILOT_REMOVE), then unpacked (COPILOT_UNPACK)
                    String o = Linux.exec(app, COPILOT_REMOVE + " npm install -g @github/copilot >/tmp/npm.log 2>&1;"
                            + " tail -5 /tmp/npm.log;" + COPILOT_UNPACK + " " + COPILOT_BIN + " --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (opencode()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // OpenCode 2 (npm @opencode/cli): pin the Alpine musl binary before install (same as update)
                    String o = Linux.exec(app, ": >/tmp/npm.log; v=$(npm view @opencode/cli version 2>>/tmp/npm.log);"
                            + " [ -n \"$v\" ] || { tail -5 /tmp/npm.log; exit 0; };"
                            + " npm cache add @opencode/cli@$v @opencode/cli-linux-arm64-musl@$v >>/tmp/npm.log 2>&1"
                            + " || { tail -5 /tmp/npm.log; exit 0; };" + OC_REMOVE
                            + " npm install -g @opencode/cli@$v >>/tmp/npm.log 2>&1;"
                            + " tail -5 /tmp/npm.log;" + OC_GLIBC + " opencode --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else if (kilo()) {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    // Kilo CLI (OpenCode fork): same Alpine musl pin as OpenCode
                    String o = Linux.exec(app, ": >/tmp/npm.log; v=$(npm view @kilocode/cli version 2>>/tmp/npm.log);"
                            + " [ -n \"$v\" ] || { tail -5 /tmp/npm.log; exit 0; };"
                            + " npm cache add @kilocode/cli@$v @kilocode/cli-linux-arm64-musl@$v >>/tmp/npm.log 2>&1"
                            + " || { tail -5 /tmp/npm.log; exit 0; };" + KILO_REMOVE
                            + " npm install -g @kilocode/cli@$v >>/tmp/npm.log 2>&1;"
                            + " tail -5 /tmp/npm.log;" + KILO_GLIBC + " kilo --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                } else {
                    set(Step.INSTALLING, app.getString(R.string.account_downloading, name()));
                    String o = Linux.exec(app, "npm install -g @openai/codex >/tmp/npm.log 2>&1; tail -5 /tmp/npm.log;"
                            + " codex --version && echo AGENT_OK", 1800);
                    if (!o.contains("AGENT_OK")) throw new IOException(tail(o));
                }
                set(Step.SIGNED_OUT, "");
                refresh(app);
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage()), plain = plainError(app, raw);
                // Always keep the installer output for Details — quiet apk used to leave only "[exit 1]".
                errorDetail = raw == null ? "" : raw;
                set(Step.ERROR, plain != null ? plain : app.getString(R.string.account_install_failed, shortError(raw)));
            }
        }).start();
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

    private static final String KILO_REMOVE = " for i in 1 2; do rm -rf /usr/local/lib/node_modules/@kilocode/cli"
            + " /usr/local/lib/node_modules/@kilocode/.cli-* /usr/local/bin/kilo 2>/dev/null; done;";

    /** Same as OC_GLIBC for Kilo's optional glibc platform package. */
    private static final String KILO_GLIBC = " rm -rf /usr/local/lib/node_modules/@kilocode/cli/node_modules/@kilocode/cli-linux-arm64;";

    private static final String AGY_BIN = "/root/.local/bin/agy";
    private static volatile boolean agyModelsBusy;
    private static volatile long agyModelsAt;
    private static final String AGY_TOKEN = "/root/.gemini/antigravity-cli/antigravity-oauth-token";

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

    private static String ver(String out) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("VER=\\D*(\\d+\\.\\d+\\.\\d+)").matcher(out);
        return m.find() ? m.group(1) : "";
    }

    /** OpenCode 1.x is installed (npm opencode-ai): its update moves it to OpenCode 2. */
    boolean oldOpencode() {
        return opencode() && !opencode2 && !version.isEmpty();
    }

    /** Updates the agent to its latest version; {@link #updateNote} says what happened. */
    void update(Context c) {
        app = c.getApplicationContext();
        if (busy()) return;
        final Context app = c.getApplicationContext();
        final String before = version;
        final boolean toV2 = oldOpencode();
        updating = true;
        updateNote = "";
        set(Step.INSTALLING, toV2 ? app.getString(R.string.account_downloading, "OpenCode 2")
                : app.getString(R.string.account_update_checking, name()));
        new Thread(() -> {
            String o;
            try {
                if (claude()) {
                    o = Linux.exec(app, "/root/.local/bin/claude update 2>&1 | tail -3; echo VER=$(/root/.local/bin/claude --version)", 900);
                } else if (agy()) {
                    o = Linux.exec(app, AGY_BIN + " update 2>&1 | tail -3; echo VER=$(" + AGY_BIN + " --version)", 900);
                } else if (grok()) {
                    o = Linux.exec(app, GROK_BIN + " update 2>&1 | tail -3; echo VER=$(" + GROK_BIN + " --version)", 900);
                } else if (pi()) {
                    // npm's latest, when it isn't the one installed (Pi's own `pi update` is for its installer's copy)
                    o = Linux.exec(app, ": >/tmp/npm.log; v=$(npm view " + PI_PACKAGE + " version 2>>/tmp/npm.log);"
                            + " [ -n \"$v\" ] || { tail -3 /tmp/npm.log; exit 0; };"
                            + " [ \"$(PI_SKIP_VERSION_CHECK=1 pi --version 2>/dev/null)\" = \"$v\" ]"
                            + " || npm install -g --ignore-scripts " + PI_PACKAGE + "@$v >>/tmp/npm.log 2>&1;"
                            + " tail -3 /tmp/npm.log; echo VER=$(PI_SKIP_VERSION_CHECK=1 pi --version)", 1800);
                } else if (vibe()) {
                    // Buddy's script brings it to PyPI's newest (Vibe's own updater runs uv, which isn't here)
                    o = Linux.exec(app, "/root/bin/buddy-vibe --buddy-install 2>&1 | tail -3; echo VER=$(" + VIBE_BIN
                            + " --version)", 2400);
                } else if (muse()) {
                    // its launcher's own update, now rather than in the background at its next start
                    o = Linux.exec(app, "MUSE_SYNC_UPDATE=1 " + MUSE_BIN + " --version </dev/null 2>&1 | tail -3;"
                            + " echo VER=$(MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " --version)", 2400);
                } else if (copilot()) {
                    // npm's latest, when it isn't the one unpacked already; the unpacked one keeps working if this fails
                    o = Linux.exec(app, ": >/tmp/npm.log; v=$(npm view @github/copilot version 2>>/tmp/npm.log);"
                            + " [ -n \"$v\" ] || { tail -3 /tmp/npm.log; exit 0; };"
                            + " if [ ! -f /root/.cache/copilot/pkg/linuxmusl-arm64/$v/.extraction-complete ]; then"
                            + COPILOT_REMOVE + " npm install -g @github/copilot@$v >>/tmp/npm.log 2>&1;" + COPILOT_UNPACK + " fi;"
                            + " tail -3 /tmp/npm.log; echo VER=$(" + COPILOT_BIN + " --version)", 1800);
                } else if (opencode()) {
                    // Reinstalls only when npm has a newer version (1.x counts: OpenCode 2 is a new npm package that
                    // keeps 1.x's connected providers). The install removes the old copy first (OC_REMOVE), so it
                    // downloads into npm's cache before that: a failed download leaves the old one working.
                    o = Linux.exec(app, ": >/tmp/npm.log; v=$(npm view @opencode/cli version 2>>/tmp/npm.log);"
                            + " [ -n \"$v\" ] || { tail -3 /tmp/npm.log; exit 0; };"
                            + " if [ \"$(opencode --version 2>/dev/null | grep -oE '[0-9]+[.][0-9]+[.][0-9]+' | head -1)\" != \"$v\" ]; then"
                            + " npm cache add @opencode/cli@$v @opencode/cli-linux-arm64-musl@$v >>/tmp/npm.log 2>&1"
                            + " || { tail -3 /tmp/npm.log; exit 0; };" + OC_REMOVE
                            + " npm install -g @opencode/cli@$v >>/tmp/npm.log 2>&1; fi;"
                            + OC_GLIBC + " tail -3 /tmp/npm.log; echo VER=$(opencode --version)", 1800);
                } else if (kilo()) {
                    o = Linux.exec(app, ": >/tmp/npm.log; v=$(npm view @kilocode/cli version 2>>/tmp/npm.log);"
                            + " [ -n \"$v\" ] || { tail -3 /tmp/npm.log; exit 0; };"
                            + " if [ \"$(kilo --version 2>/dev/null | grep -oE '[0-9]+[.][0-9]+[.][0-9]+' | head -1)\" != \"$v\" ]; then"
                            + " npm cache add @kilocode/cli@$v @kilocode/cli-linux-arm64-musl@$v >>/tmp/npm.log 2>&1"
                            + " || { tail -3 /tmp/npm.log; exit 0; };" + KILO_REMOVE
                            + " npm install -g @kilocode/cli@$v >>/tmp/npm.log 2>&1; fi;"
                            + KILO_GLIBC + " tail -3 /tmp/npm.log; echo VER=$(kilo --version)", 1800);
                } else {
                    o = Linux.exec(app, "npm install -g @openai/codex@latest >/tmp/npm.log 2>&1; tail -3 /tmp/npm.log;"
                            + " echo VER=$(codex --version)", 1800);
                }
                String after = ver(o);
                if (after.isEmpty()) throw new IOException(tail(o));
                updateNote = after.equals(before) ? app.getString(R.string.account_update_latest, after)
                        : before.isEmpty() ? app.getString(R.string.account_updated, after)
                        : app.getString(R.string.account_updated_from, after, before);
                if (toV2 && !after.startsWith("2") && !after.matches("[3-9].*")) updateNote = app.getString(
                        R.string.account_update_opencode2_failed, after);
            } catch (Exception e) {
                updateNote = app.getString(R.string.account_update_failed, e.getMessage());
            }
            updating = false;
            set(Step.CHECKING, "");
            refresh(app);
        }).start();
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
            // Kilo and Pi stay terminal-only; OpenCode 2.3+ can sign in to an OpenCode account here
            if (busy() || login != null || kilo() || pi() || opencode() && !signsInOpencode()) return;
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
                                + " exec script -qec \"" + AGY_BIN + " -p 'Reply with just: ok'\" /dev/null")
                        : grok() ? Linux.builder(app, GROK_BIN, "login", "--device-auth")
                        // (needs no terminal: it prints the code and the link, and waits for the approval)
                        : opencode() ? Linux.builder(app, "opencode", "auth", "login", "opencode", "--method", "device", "--standalone")
                        : muse() ? Linux.builder(app, "/usr/bin/env", "MUSE_NO_AUTO_UPDATE=1", MUSE_BIN, "login")
                        : vibe() ? Linux.builder(app, "/root/bin/buddy-vibe", "--buddy-sign-in")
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
                                    && Linux.exec(app, "[ -s " + AGY_TOKEN + " ] && echo AGY_SIGNED", 20).contains("AGY_SIGNED")) {
                                p.destroy();
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }).start();
                boolean device = grok() || copilot() || opencode() || muse() || onOtherDevice && !claude() && !agy() && !vibe(); // a device code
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
                    // signed in: bring Buddy back from the browser
                    main.post(() -> {
                        try {
                            app.startActivity(new android.content.Intent(app, SignInActivity.class).putExtra("agent", agent)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                        } catch (Exception ignored) {
                        }
                    });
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
            if (opencode() && exitCode != 0 && !loginCancelled) {
                // OpenCode is ready whether signed in or not, so a check would only cover this up: its own words,
                // and the check comes with Try again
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
        if (opencode()) { // with the private server it started (issue #111)
            final Process p = login;
            new Thread(() -> Linux.killTree(p)).start();
        } else {
            login.destroy();
        }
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
            try {
                if (agy()) Linux.exec(app, "rm -f " + AGY_TOKEN, 60); // agy only signs out from its own screen (/logout)
                else if (grok()) Linux.exec(app, GROK_BIN + " logout", 60);
                // (its own command: the key or the account's tokens go; a META_API_KEY of the user's shell isn't Buddy's)
                else if (muse()) Linux.exec(app, "MUSE_NO_AUTO_UPDATE=1 " + MUSE_BIN + " logout", 60);
                // Vibe has no sign-out command for a key: its line in Vibe's .env goes, anything else there stays
                else if (vibe()) Linux.exec(app, "f=" + VIBE_ENV + "; [ -f $f ] && grep -v -e '^MISTRAL_API_KEY=' -e '^"
                        + VIBE_MARK + "$' $f > $f.new;"
                        + " [ -f $f.new ] && chmod 600 $f.new && mv $f.new $f", 60);
                // Copilot has no sign-out command: its saved login goes (the GitHub CLI's, if any, stays)
                else if (copilot()) Linux.exec(app, "f=" + COPILOT_CONFIG + "; [ -f $f ] && sed '/^ *\\/\\//d' $f"
                        + " | jq 'del(.authTokens, .loggedInUsers, .lastLoggedInUser)' > $f.new && mv $f.new $f", 60);
                else if (!connectsInTerminal()) Linux.exec(app, claude() ? "claude auth logout" : "codex logout", 60);
                // a token signs Claude Code in as well: signing out takes it away too
                if (claude()) Linux.exec(app, CLAUDE_SETTINGS + "jq 'del(.env.CLAUDE_CODE_OAUTH_TOKEN) | if (.env // {}) == {} "
                        + "then del(.env) else . end' $f > $f.new && mv $f.new $f", 60);
            } catch (Exception ignored) {
            }
            refresh(app);
        }).start();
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
        if (!claude() || s == null || s.isEmpty()) return null;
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
        return claude() || agy();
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
        if (out.contains("shared libraries") || out.contains("cannot open shared object")
                || out.contains("error while loading shared libraries")
                || out.matches("(?s).*\\.so[: ].*")) {
            return c.getString(R.string.account_install_native_lib);
        }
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
        return s.length() > 1200 ? "…" + s.substring(s.length() - 1200) : s;
    }

    /** One-line summary for the error title; full text stays in {@link #errorDetail}. */
    private static String shortError(String s) {
        if (s == null) return "";
        s = s.trim().replaceAll("\\s+", " ");
        return s.length() > 180 ? "…" + s.substring(s.length() - 180) : s;
    }
}
