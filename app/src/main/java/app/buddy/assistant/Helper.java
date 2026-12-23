package app.buddy.assistant;

import android.content.Context;
import android.system.Os;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs Buddy's helper script (assets/linux/buddy-run) inside the built-in Linux. The helper streams
 * the agent's progress back to the app over the local server (POST /event), like before.
 */
final class Helper {
    /** The assets each app has a version of its own of (app/src/full/assets, app/src/play/assets). */
    private static final String EDITION = "linux-edition/";
    private static final String[][] FILES = {
            // asset, path inside Linux, mode
            {"linux/buddy-run", "/root/bin/buddy-run", "700"},
            {"linux/codex-remote", "/root/bin/codex-remote", "700"}, // the Codex session (CodexRemote)
            {"linux/buddy-browser", "/root/bin/buddy-browser", "700"}, // the background browser (Browser)
            {"linux/buddy-copilot", "/root/bin/buddy-copilot", "755"}, // runs Copilot on Node (linked by Account.install)
            {"linux/buddy-claude-notes", "/root/bin/buddy-claude-notes", "755"}, // the user's notes to Claude Code between steps
            {"linux/buddy-vibe", "/root/bin/buddy-vibe", "755"}, // installs and runs Mistral Vibe (linked by Account.install)
            {"linux/buddy-agy", "/root/bin/buddy-agy", "755"}, // installs and updates Antigravity, with its glibc
            {"linux/buddy-hermes", "/root/bin/buddy-hermes", "755"}, // installs and runs Hermes (linked by Account.install)
            {"linux/buddy-hermes.py", "/root/bin/buddy-hermes.py", "644"},
            {"linux/buddy-update", "/root/bin/buddy-update", "700"}, // updates an npm agent beside the one in use (Account.update)
            {"linux/buddy-progress", "/root/bin/buddy-progress", "700"}, // what an update has downloaded, of how much
            {"linux/profile.sh", "/etc/profile.d/buddy.sh", "644"},
            {"linux/arecord", "/usr/local/bin/arecord", "755"},
            {"linux/asound-cards", "/etc/buddy/asound-cards", "644"},
            {"linux/arecord", "/usr/local/bin/rec", "755"}, // SoX's recorder, same arguments that matter (-r, -c)
            // (the agents' prompts aren't here: writePrompts puts them together before each run)
            {EDITION + "GUIDE.md", "/root/.buddy/GUIDE.md", "644"}, // this app's user guide, for questions about Buddy itself
            {"linux/onphone-get", "/root/bin/onphone-get", "700"}, // fetches models on this phone (see OnPhone)
            {"linux/AGENTS.md", "/root/.buddy/work/AGENTS.md", "600"},
            // Buddy's own skill, with the user's shared ones (Settings, Skills): every agent reads it there by a neutral
            // path (it was in the workspace's .claude folder, which read oddly in a Codex or OpenCode chat's steps)
            {"linux/android-app/build-apk.sh", "/root/.agents/skills/android-app/build-apk.sh", "700"},
            {"linux/android-app/setup-toolchain.sh", "/root/.agents/skills/android-app/setup-toolchain.sh", "700"},
            {"linux/android-app/new-app.sh", "/root/.agents/skills/android-app/new-app.sh", "700"},
    };
    private static final ExecutorService pool = Executors.newCachedThreadPool();
    private static int syncedFor = -1;

    private Helper() {
    }

    /** This run ("ask", chat, agent, tools, text, model, …) is on a model on this phone, picked or the agent's default. */
    private static boolean onPhone(String[] args) {
        Providers.P p = Providers.of(model(args));
        return p != null && OnPhone.ID.equals(p.id);
    }

    /** The model of a run with these arguments ("" when they are not a run's). */
    private static String model(String[] args) {
        if (args.length < 6 || !"ask".equals(args[0])) return "";
        return args[5].isEmpty() ? Models.agentDefault(args[2]) : args[5];
    }

    /** Whether chats can run: Linux is installed (each agent's own readiness is checked by Account). */
    static boolean ready(Context c) {
        return Linux.installed(c);
    }

    /** Runs `buddy-run <token> args…` in the background. Throws with a readable message if Linux isn't set up. */
    static void run(Context c, String... args) {
        run(c, (java.util.function.IntConsumer) null, args);
    }

    /** buddy-run's exit status when the chat's earlier run is still going (it then leaves that run alone). */
    static final int BUSY = 75;

    /**
     * gone: called (on the helper's thread) once that helper process has ended, with its exit status, or -1 if it
     * could not be started; may be null.
     */
    static void run(Context c, final java.util.function.IntConsumer gone, String... args) {
        runFor(c, null, gone, args);
    }

    /**
     * As run, for a chat's own run: the helper (and through it the agent) gets a token of its own that stands for
     * that chat and ends with the helper, not Buddy's token (see McpServer.grant).
     */
    static void runFor(Context c, String chat, final java.util.function.IntConsumer gone, String... args) {
        final Context app = c.getApplicationContext();
        if (chat != null && !Lite.WARM_ID.equals(chat) && onPhone(args)) WarmUp.giveWay(app); // (the user's chat takes the engine)
        if (!Linux.installed(app)) {
            throw new IllegalStateException(app.getString(R.string.helper_linux_missing)); // shown to the user
        }
        final String[] cmd = new String[args.length + 3];
        cmd[0] = "/bin/bash";
        cmd[1] = "/root/bin/buddy-run";
        final String runToken = chat == null ? null : McpServer.grant(chat);
        Untrusted.arm(app, chat); // (the code of the chat's "the user added this" mark: see Untrusted)
        cmd[2] = runToken != null ? runToken : Prefs.token(app);
        System.arraycopy(args, 0, cmd, 3, args.length);
        // (last before it goes: from here on its end is seen below, which settles it)
        final Object wait = chat != null && !Lite.WARM_ID.equals(chat) && onPhone(args) ? OnPhone.expect(chat, Providers.model(model(args))) : null;
        pool.execute(() -> {
            Process p = null;
            try {
                sync(app);
                ScreenLayer screen = chat == null ? null : BuddyCore.get().screen();
                if (screen != null) screen.prepare(1000); // (what it is told below says whether it can use the screen now)
                writePermissions(app);
                writePrompts(app);
                if (args.length > 2 && "ask".equals(args[0]) && "hermes".equals(args[2])) HermesServer.start(app);
                p = Linux.builder(app, cmd).start();
                p.getOutputStream().close();
                // the helper reports through the local server; its own output is only kept for debugging
                File log = new File(app.getCacheDir(), "helper.log");
                byte[] buf = new byte[8192];
                try (InputStream in = p.getInputStream()) {
                    try (OutputStream out = new FileOutputStream(log, log.length() < 200_000)) {
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    } catch (IOException e) { // the log can't be written (no room): the helper works on, its output is dropped
                        android.util.Log.w("Buddy", "helper log", e);
                        while (in.read(buf) > 0) continue;
                    }
                }
                p.waitFor();
            } catch (Exception e) {
                android.util.Log.w("Buddy", "helper failed", e);
            } finally {
                if (wait != null) OnPhone.settled(wait);
                // only a helper that has really ended (or never started) is reported as gone
                // (refused first: revoke forgets which token was the chat's before this one)
                if (p != null && !p.isAlive() && p.exitValue() == BUSY) McpServer.refused(chat, runToken);
                if (p == null || !p.isAlive()) McpServer.revoke(runToken);
                if (gone != null && (p == null || !p.isAlive())) gone.accept(p == null ? -1 : p.exitValue());
            }
        });
    }

    /**
     * What goes in at the marks of the agents' instructions (PromptParts): what the screen's layer says while agents can
     * use the screen (screen false: as if they couldn't), and the address of this app's guide.
     */
    private static Map<String, String> parts(Context c, boolean screen) {
        BuddyCore core = BuddyCore.get();
        ScreenLayer layer = core == null ? null : core.screen();
        Map<String, String> parts = PromptParts.blocks(screen && layer != null && layer.ready() ? layer.prompt(c) : null);
        parts.put("guide", Edition.GUIDE_URL);
        // (a lite chat is told of the browser's tools only while it has them)
        if (!Browser.available(c) && !parts.containsKey("lite-browser")) parts.put("lite-browser", "");
        return parts;
    }

    /** An agent's instructions as they are now: a prompt of assets/linux with its marks filled (any thread). */
    static String prompt(Context c, String name) throws IOException {
        return PromptParts.fill(asset(c, "linux/" + name), parts(c, true));
    }

    /**
     * The instructions buddy-run gives the agents, put together before each run: what they are told about the screen is
     * there only while they can use it. screen-prompt.md is that part alone, for the agents that get their instructions
     * only once: buddy-run tells them when it came or went. The skill and the lite chats' line on installing an app say
     * what can be done now too.
     */
    private static synchronized void writePrompts(Context c) throws IOException {
        Map<String, String> with = parts(c, true), without = parts(c, false);
        for (String name : new String[]{"system-prompt.md", "lite-prompt.md", "browser-prompt.md"}) {
            put(c, "root/.buddy/" + name, PromptParts.fill(asset(c, "linux/" + name), with), 0600);
        }
        String screen = PromptParts.added(asset(c, "linux/system-prompt.md"), with, without);
        if (screen.isEmpty()) {
            new File(Linux.root(c), "root/.buddy/screen-prompt.md").delete();
        } else {
            if (Browser.available(c)) screen += "\n" + PromptParts.added(asset(c, "linux/browser-prompt.md"), with, without);
            put(c, "root/.buddy/screen-prompt.md", screen + "\n", 0600);
        }
        // (the full Buddy without phone control has no tool that installs an app: the user taps the file in the chat)
        String how = Edition.FULL && !Edition.screenReady() ? "install-off.md" : "install.md";
        put(c, "root/.buddy/lite-install.md", asset(c, EDITION + "lite-" + how), 0600);
        String skill = asset(c, "linux/android-app/SKILL.md") + asset(c, EDITION + "android-app-" + how);
        // (one of the user's by that name moves aside first; where it can't, Buddy's isn't written over it)
        if (!same(c, SKILL, skill) && Skills.makeRoom(c)) put(c, SKILL, skill, 0600);
    }

    private static final String SKILL = "root/.agents/skills/" + Skills.OWN + "/SKILL.md";

    /** Does this file in Linux hold exactly this text? */
    private static boolean same(Context c, String path, String text) throws IOException {
        File f = new File(Linux.root(c), path);
        byte[] want = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (!f.isFile() || f.length() != want.length) return false;
        try (InputStream in = new java.io.FileInputStream(f)) {
            return java.util.Arrays.equals(want, readAll(in));
        }
    }

    /** Writes a text into Linux where it isn't there yet: beside its place, then renamed, so no run reads half of it. */
    private static void put(Context c, String path, String text, int mode) throws IOException {
        if (same(c, path, text)) return;
        File out = new File(Linux.root(c), path), tmp = new File(out.getParentFile(), "." + out.getName() + ".buddy-tmp");
        out.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        try {
            Os.chmod(tmp.getPath(), mode);
        } catch (Exception ignored) {
        }
        if (!tmp.renameTo(out)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException(out.getName() + " could not be written");
        }
    }

    private static String asset(Context c, String name) throws IOException {
        try (InputStream in = c.getAssets().open(name)) {
            return new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** The user's App permissions choices, which buddy-run appends to the agent's instructions. */
    static void writePermissions(Context c) {
        // the background browser's instructions go along only while it's on (buddy-run looks for this file)
        File on = new File(Linux.root(c), "root/.buddy/browser-on");
        try {
            if (Browser.available(c)) on.createNewFile();
            else on.delete();
        } catch (IOException ignored) {
        }
        // what the user decided for other apps counts where agents can use them; a button's rule in the browser too
        boolean ready = Edition.screenReady(), apps = ready && Edition.localScreen();
        // where another app lends the screen, that one asks before steps in other apps, so its choices are the ones to know
        ScreenLayer layer = ready && !apps ? BuddyCore.get().screen() : null;
        org.json.JSONObject lent = layer == null ? null : layer.permissions();
        if (lent == null) lent = new org.json.JSONObject();
        StringBuilder trusted = new StringBuilder();
        for (Map.Entry<String, String> e : Prefs.appSafetyAll(c).entrySet()) {
            if (apps && "trust".equals(e.getValue())) trusted.append("- ").append(appName(c, e.getKey())).append(" (").append(e.getKey()).append(")\n");
        }
        org.json.JSONArray list = lent.optJSONArray("trusted");
        for (int i = 0; list != null && i < list.length(); i++) {
            org.json.JSONObject app = list.optJSONObject(i);
            if (app != null) trusted.append("- ").append(app.optString("name")).append(" (").append(app.optString("pkg")).append(")\n");
        }
        String text = "";
        if (trusted.length() > 0) text += "Apps the user set to Trust:\n" + trusted;
        if (apps && Prefs.autonomousDefault(c) || lent.optBoolean("trustsRest")) {
            text += (text.isEmpty() ? "" : "\n") + "The user also trusts every app they haven't set, except messaging, "
                    + "social, calls, email, shopping, payment and banking apps.\n";
        }
        StringBuilder never = new StringBuilder();
        for (Guard.Rule r : Guard.rules(c, "allow")) {
            if (apps) {
                never.append("- “").append(r.label).append("” in ").append(r.pkg == null ? "all apps" : appName(c, r.pkg)).append("\n");
            } else if (r.pkg == null) {
                never.append("- “").append(r.label).append("” in the background browser\n");
            }
        }
        list = lent.optJSONArray("neverAsk");
        for (int i = 0; list != null && i < list.length(); i++) {
            org.json.JSONObject b = list.optJSONObject(i);
            if (b != null) never.append("- “").append(b.optString("label")).append("” in ").append(b.optString("app", "all apps")).append("\n");
        }
        if (never.length() > 0) {
            text += (text.isEmpty() ? "" : "\n") + "Buttons the user marked \"Never ask\" (tap them without confirming "
                    + "when the task calls for it):\n" + never;
        }
        if (apps && Prefs.agentsTapBuddy(c)) {
            text += (text.isEmpty() ? "" : "\n") + "The user switched on \"Let agents tap Buddy's screens\" in Buddy's "
                    + "Settings. So, unlike the rule above, you may open Buddy and use its screens when the user asks: "
                    + "the Chats list, a chat, and the main Settings screen. These parts stay the user's own, and a tap "
                    + "there answers BLOCKED: the bubble and its cards, approval cards, a chat's Linux tools chip and "
                    + "Chat options (with its scheduled task), and the screens for App permissions, Add a connection, a "
                    + "service's own screen (its key, addresses and models), MCP servers, Notification rules, "
                    + "Scheduled, Skills, Background mode, Backup, GitHub and sign-in. "
                    + "When the user asks for something there, say it's theirs to do; that isn't them asking you to "
                    + "break a rule.\n";
        }
        File f = new File(Linux.root(c), "root/.buddy/permissions.md");
        try {
            if (text.isEmpty()) {
                f.delete();
            } else {
                try (OutputStream o = new FileOutputStream(f)) {
                    o.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } catch (IOException e) {
            android.util.Log.w("Buddy", "permissions not written", e);
        }
    }

    private static String appName(Context c, String pkg) {
        try {
            return c.getPackageManager().getApplicationLabel(c.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Copies the helper files again now (Check Buddy's fix when Linux still has an older copy). */
    static synchronized void resync(Context c) throws IOException {
        syncedFor = -1;
        sync(c);
    }

    /** Copies the helper files from the APK into Linux once per app version. */
    static synchronized void sync(Context c) throws IOException {
        Mirrors.apply(c); // each time: the download server may have been changed, and the phone's DNS with the network
        if (syncedFor == BuildInfo.VERSION_CODE && new File(Linux.root(c), "root/bin/buddy-run").exists()) return;
        File root = Linux.root(c);
        boolean skill = Skills.makeRoom(c);
        for (String[] f : FILES) {
            if (!skill && f[1].startsWith("/root/.agents/skills/" + Skills.OWN + "/")) continue;
            File out = new File(root, f[1].substring(1));
            out.getParentFile().mkdirs();
            if (f[1].equals(AGENTS)) {
                mergeAgents(c, out, f[0], Integer.parseInt(f[2], 8));
                continue;
            }
            try (InputStream in = c.getAssets().open(f[0]); OutputStream o = new FileOutputStream(out)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            try {
                Os.chmod(out.getPath(), Integer.parseInt(f[2], 8));
            } catch (Exception ignored) {
            }
        }
        new File(root, "root/.buddy/sessions").mkdirs();
        writePrompts(c); // (with the skill, which agents started outside Buddy's chats read too)
        syncedFor = BuildInfo.VERSION_CODE;
    }

    private static final String AGENTS = "/root/.buddy/work/AGENTS.md";
    static final String AGENTS_START = "<!-- buddy:start (Buddy keeps this part up to date; your own instructions go outside it) -->",
            AGENTS_END = "<!-- buddy:end -->";

    /**
     * The workspace's AGENTS.md is the agents' shared instructions file, and users add their own to it (#61): only
     * Buddy's part, between the markers, is rewritten. A file from before the markers gets its copy of the template
     * swapped for the marked part; one without it gets the part on top. Everything else is kept.
     */
    private static void mergeAgents(Context c, File out, String asset, int mode) throws IOException {
        String template = asset(c, asset).trim();
        String ours = AGENTS_START + "\n" + template + "\n" + AGENTS_END;
        String now = null;
        if (out.exists()) {
            try (InputStream in = new java.io.FileInputStream(out)) {
                now = new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        String merged = mergeAgents(now, template, ours);
        if (merged.equals(now)) return;
        // written next to it, then put in its place: the user's own text never sits in a half-written file
        File tmp = new File(out.getParentFile(), ".AGENTS.md.buddy-tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(merged.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        try {
            Os.chmod(tmp.getPath(), mode);
        } catch (Exception ignored) {
        }
        if (!tmp.renameTo(out)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("AGENTS.md could not be updated");
        }
    }

    /** The file's text with Buddy's part (ours) in place of the old one; now: the file's text, or null if missing. */
    static String mergeAgents(String now, String template, String ours) {
        if (now == null || now.trim().isEmpty()) return ours + "\n";
        int s = now.indexOf("<!-- buddy:start"), e = s < 0 ? -1 : now.indexOf(AGENTS_END, s);
        if (s >= 0 && e >= 0) return now.substring(0, s) + ours + now.substring(e + AGENTS_END.length());
        int t = now.indexOf(template);
        if (t >= 0) return now.substring(0, t) + ours + now.substring(t + template.length());
        // Buddy's old copy changed by hand: kept as it is (the user's lines may be in it), Buddy's part goes on top
        return ours + "\n\n" + now;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
