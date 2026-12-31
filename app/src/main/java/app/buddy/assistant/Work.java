package app.buddy.assistant;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A step of an agent's work as the chat shows it: what it is in plain words, what came of it, and what there is to see
 * (a page, a search's hits, a change, a command's output, the phone's screen). Agents tell it in their own ways, and
 * the helper brings them to one (buddy-run: a tool_use with an id, then a buddy_result; Claude Code's tool_result).
 *
 * The chat keeps its few words; the details are files in the run's folder (StepLog: a chat's last 3 runs, deleted with
 * it). An incognito chat's details are in memory only, and none of it is saved while it is one: switched off, the chat is
 * kept from its start, with its steps' words and what its searches found (web), as its messages are.
 */
final class Work {
    static final int WEB = 0, SEARCH = 1, EDIT = 2, RUN = 3, PHONE = 4, READ = 5, OTHER = 6;
    /** How much of an output and of a change is kept: the start and the end (the helper cuts the same way). */
    private static final int MOST = 12_000, HEAD = 3_000, LONG = 200_000;

    /** The agent's own id of the call, until its result has come; the tool's name, without mcp__phone__. */
    String id = "", tool = "";
    int kind = OTHER;
    /** What it does, while it does it and once it has; what came of it, in a line. */
    String now = "", past = "", sub = "";
    boolean running, failed;
    /** The model still writes it (see typed): not begun yet. */
    boolean draft;
    /** Buddy follows it itself, and its agent tells of it only once it is over (see ChatHub.writes); the model has written it. */
    boolean live, written;
    /** When it began (elapsedRealtime), and how long it took (-1: not known). */
    long from, ms = -1;
    /** The file it is about; the lines a change added and removed. */
    String file = "";
    int added, removed;
    /** Its details, and its picture, in Buddy's files/steps: "chat/run/w3.json", "chat/run/3.jpg"; "" without. */
    String ref = "", shot = "";
    /**
     * A web step's words, addresses and pages (see WebFound); null: none of it is known. Kept with the chat, for as long
     * as the chat is there: not one of the details, which go with their run's files.
     */
    WebFound web;
    /** Counts up with every change, for what shows it. */
    int version;

    /** The details, in memory while it is new (see details()). */
    private JSONObject more = new JSONObject();
    /** dropped: they are in its file only; kept: they are there as they are here; leave: to be dropped once they are. */
    private boolean dropped, buddys, kept, leave;
    /** Counts what was put in them, and how many of that the last copy for the file had. */
    private int puts, copied;
    private java.lang.ref.SoftReference<JSONObject> back;
    /** The run was stopped before this was known to be done: what it would have changed may not be there. */
    private boolean unsure;
    private String refusal = "";
    /** A call of Buddy's own tools was found to be this step (see ChatHub.Seen). */
    boolean met;

    private Work() {
    }

    // ------------------------------------------------------------------ made from a step

    /** A step the agent began; null for one that isn't shown. */
    static Work of(String name, JSONObject in, String id) {
        if (in == null) in = new JSONObject();
        String whole = ChatHub.describeTool(name, in, true);
        if (whole == null) return null;
        Work w = new Work();
        w.id = id == null ? "" : id;
        w.tool = name.startsWith(ChatHub.TOOL_PREFIX) ? name.substring(ChatHub.TOOL_PREFIX.length()) : name;
        w.running = true;
        w.buddys = name.startsWith(ChatHub.TOOL_PREFIX);
        w.from = android.os.SystemClock.elapsedRealtime();
        String brief = ChatHub.describeTool(name, in, false);
        w.now = w.past = brief == null ? whole : brief;
        try {
            w.say(in, name.startsWith(ChatHub.TOOL_PREFIX));
        } catch (org.json.JSONException ignored) { // (its plain line stands)
        }
        return w;
    }

    /** One the model is still writing, of which nothing is known yet (see typed). */
    static Work draft(String name, String id) {
        Work w = new Work();
        w.id = id;
        w.tool = name;
        w.kind = EDIT;
        w.running = w.draft = true;
        w.from = android.os.SystemClock.elapsedRealtime();
        return w;
    }

    /** Its input so far. False while there is nothing to tell: no file's name yet, or a command that writes none. */
    boolean typed(String json) {
        java.util.Map<String, String> in = WorkText.partial(json);
        String of, text;
        if ("Bash".equals(tool)) {
            String[] h = WorkText.heredoc(some(in, "command"));
            if (h == null) return false;
            of = h[0];
            text = h[1];
        } else {
            of = some(in, "file_path", "path", "filePath", "notebook_path");
            // (a path still being written ends nowhere yet: the next name tells that it is whole)
            if (of.isEmpty() || in.size() < 2) return false;
            text = in.containsKey("content") ? in.get("content") : in.get("file_text");
        }
        file = of;
        now = past = str(text != null ? R.string.work_writing : R.string.work_changing, name(of));
        if (text != null) {
            wrote(text);
        } else {
            put("old_string", clip(some(in, "old_string", "old_str", "oldText", "oldString")));
            put("new_string", clip(some(in, "new_string", "new_str", "newText", "newString")));
        }
        count();
        version++;
        return true;
    }

    private static String some(java.util.Map<String, String> in, String... names) {
        for (String n : names) if (in.get(n) != null) return in.get(n);
        return "";
    }

    /** The model has written it: what it is from here on (it stays the same step, where the chat shows it). */
    void whole(Work w) {
        draft = false;
        kind = w.kind;
        now = w.now;
        past = w.past;
        file = w.file;
        added = w.added;
        removed = w.removed;
        synchronized (this) {
            more = w.more;
            kept = false;
            puts++;
        }
        version++;
    }

    /** A file's whole text, and how many lines it has (the text is kept in part only). */
    private void wrote(String text) {
        wrote(text, 0);
    }

    /** lines: how many it has, when the helper cut it already (0: as many as there are here). */
    private void wrote(String text, int lines) {
        put("content", clip(text));
        put("lines", String.valueOf(lines > 0 ? lines : WorkText.count(text)));
    }

    private void say(JSONObject in, boolean phone) throws org.json.JSONException {
        switch (tool) {
            case "Bash": {
                kind = RUN;
                String cmd = in.optString("command").trim();
                if (cmd.isEmpty()) {
                    past = str(R.string.work_ran_any);
                    break;
                }
                more.put("cmd", clip(WorkText.bare(cmd)));
                command(cmd, in.optString("description").trim());
                break;
            }
            case "phone_shell":
            case "run_on_computer":
                kind = RUN;
                more.put("cmd", clip(in.optString("command")));
                if ("phone_shell".equals(tool)) command(in.optString("command"), "");
                break;
            case "Edit":
            case "Write":
            case "MultiEdit":
            case "NotebookEdit": {
                kind = EDIT;
                file = in.optString("file_path", in.optString("notebook_path"));
                for (String k : new String[]{"old_string", "new_string", "content", "diff"})
                    if (in.opt(k) instanceof String) more.put(k, clip(in.optString(k)));
                if (in.opt("edits") instanceof JSONArray) more.put("diff", edits(in.optJSONArray("edits")));
                if (file.isEmpty()) {
                    past = str(R.string.work_changed_any);
                } else {
                    boolean made = in.opt("content") instanceof String && !in.has("old_string");
                    now = str(made ? R.string.work_writing : R.string.work_changing, name(file));
                    past = str(made ? R.string.work_wrote : R.string.work_changed, name(file));
                }
                if (in.opt("content") instanceof String) wrote(in.optString("content"), in.optInt("lines"));
                count();
                break;
            }
            case "Read":
                kind = READ;
                file = in.optString("file_path");
                past = str(R.string.work_read, name(file));
                break;
            case "Grep":
            case "Glob":
                if (!in.optString("pattern").trim().isEmpty()) searched(in.optString("pattern"));
                break;
            case "WebSearch":
                kind = WEB;
                web = WebFound.asked(in.optString("query"), null);
                more.put("query", in.optString("query"));
                searchedWeb(in.optString("query"));
                break;
            case "WebFetch":
            case "browser_open": {
                kind = WEB;
                String url = in.optString("url");
                // (the browser's: once it says which page it is on, see found)
                if (tool.equals("WebFetch")) web = WebFound.asked(null, url);
                more.put("url", url);
                now = str(R.string.work_opening, host(url));
                past = str(R.string.work_opened, host(url));
                break;
            }
            default:
                if (!phone) break;
                if (tool.startsWith("browser_")) {
                    kind = WEB;
                    if (tool.equals("browser_read") || tool.equals("browser_screenshot")) past = str(R.string.work_page_read);
                    else if (tool.equals("browser_click")) past = str(R.string.work_page_tapped);
                    else if (tool.equals("browser_type")) past = str(R.string.work_typed, brief(in.optString("text")));
                    else if (tool.equals("browser_scroll")) past = str(R.string.work_page_scrolled);
                    break;
                }
                switch (tool) {
                    case "team": // (what the member was told: there to read from the start, not once it has answered)
                        if (!in.optString("message").trim().isEmpty()) more.put("message", clip(in.optString("message").trim()));
                        break;
                    case "install_apk":
                    case "wait_for_install":
                        now = str(R.string.work_installing);
                        past = str(R.string.work_installer);
                        break;
                    case "read_screen":
                    case "screenshot":
                        kind = PHONE;
                        now = str(R.string.work_looking);
                        past = str(R.string.work_looked);
                        break;
                    case "find":
                        kind = PHONE;
                        if (!in.optString("text").trim().isEmpty()) past = str(R.string.work_searched, brief(in.optString("text")));
                        break;
                    case "tap":
                        kind = PHONE;
                        now = str(R.string.work_tapping); // (an element's number says nothing to the user)
                        past = str(R.string.work_tapped_any);
                        break;
                    case "long_press":
                        kind = PHONE;
                        past = str(R.string.work_pressed_long);
                        break;
                    case "type_text":
                        kind = PHONE;
                        past = str(R.string.work_typed, brief(in.optString("text")));
                        break;
                    case "scroll":
                    case "swipe":
                        kind = PHONE;
                        past = str(R.string.work_scrolled);
                        break;
                    case "open_app":
                        kind = PHONE;
                        String app = Triggers.appName(BuddyApp.context(), in.optString("app")); // (agents may give a package)
                        now = str(R.string.work_opening, app);
                        past = str(R.string.work_opened, app);
                        break;
                    case "open_url":
                        kind = PHONE;
                        past = str(R.string.work_opened, host(in.optString("url")));
                        break;
                    case "do_steps":
                        kind = PHONE;
                        if (in.optJSONArray("steps") != null) past = str(R.string.work_did_steps, in.optJSONArray("steps").length());
                        break;
                    case "press":
                    case "collect":
                    case "wait_for":
                    case "take_photo":
                    case "share":
                        kind = PHONE;
                        break;
                    default:
                }
        }
    }

    private void command(String cmd, String described) {
        WorkText.Command c = WorkText.command(cmd);
        String[] h = WorkText.heredoc(cmd);
        if (h != null) wrote(h[1]);
        if (c.kind.equals("search")) {
            searched(c.name);
        } else if (c.kind.equals("read")) {
            kind = READ;
            file = c.name;
            now = str(R.string.hub_tool_read_file, c.name);
            past = str(R.string.work_read, c.name);
        } else if (c.kind.equals("list")) {
            kind = READ;
            boolean here = c.name.equals(".");
            now = here ? str(R.string.work_listing_here) : str(R.string.work_listing, c.name);
            past = here ? str(R.string.work_listed_here) : str(R.string.work_listed, c.name);
        } else if (c.kind.equals("write") && described.isEmpty()) {
            kind = EDIT;
            file = h == null ? "" : h[0];
            now = str(R.string.work_writing, c.name);
            past = str(R.string.work_wrote, c.name);
            count();
        } else if (!described.isEmpty()) { // the agent's own words for it (Claude Code, Copilot…)
            now = past = brief(described, 70);
        } else if (!c.name.isEmpty()) {
            now = str(R.string.work_running, c.name);
            past = c.wrote.isEmpty() ? str(R.string.work_ran, c.name) : str(R.string.work_wrote_ran, c.wrote, c.name);
        } else {
            now = str(R.string.hub_tool_command_any);
            past = str(R.string.work_ran_any);
        }
    }

    private void searched(String what) {
        kind = SEARCH;
        try {
            more.put("find", what);
        } catch (org.json.JSONException ignored) {
        }
        now = str(R.string.hub_tool_find, brief(what));
        past = str(R.string.work_searched, brief(what));
    }

    /** What a web search is about; "" when its agent doesn't say. */
    private void searchedWeb(String words) {
        now = words.trim().isEmpty() ? str(R.string.web_searching) : str(R.string.hub_tool_web_search, brief(words, 40));
        past = words.trim().isEmpty() ? str(R.string.web_searched) : str(R.string.work_web_searched, brief(words));
    }

    /** Claude Code's MultiEdit: its replacements, one after another. */
    private static String edits(JSONArray a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            b.append(b.length() > 0 ? "\n@@\n" : "@@\n"); // (a gap first: these lines have no numbers)
            b.append(text(WorkText.change(e.optString("old_string"), e.optString("new_string"))));
        }
        return clip(b.toString());
    }

    private static String text(List<WorkText.Line> l) {
        StringBuilder b = new StringBuilder();
        for (WorkText.Line x : l) b.append(b.length() > 0 ? "\n" : "").append(x.sign == '@' ? "@@" : x.sign + x.text);
        return b.toString();
    }

    // ------------------------------------------------------------------ what came of it

    /** Its output so far, while it runs (Pi). */
    void soFar(String text) {
        put("out", clip(text));
        version++;
    }

    /**
     * It is over: its output, whether it failed, how long it took (-1: counted here), the change's diff and what a web
     * step gave, if told (the helper's "web", see WebFound).
     */
    void done(String text, boolean bad, long took, String diff, JSONObject gave) {
        if (!running && has("out")) return;
        if (unsure) { // (it was done after all)
            unsure = failed = false;
            sub = "";
        }
        running = false;
        failed |= bad;
        ms = took >= 0 ? took : from > 0 ? android.os.SystemClock.elapsedRealtime() - from : -1;
        if (isWeb()) found(text == null ? "" : text, gave); // (from the whole text: cut, its list can't be read)
        // (megabytes of output: its start and its end, before anything looks through it)
        String out = text == null ? "" : WorkText.plain(text.length() <= LONG ? text
                : text.substring(0, LONG / 4) + "\n…\n" + text.substring(text.length() - LONG * 3 / 4));
        if (!out.trim().isEmpty()) put("out", clip(out));
        if (diff != null && !diff.trim().isEmpty()) put("diff", clip(diff));
        count();
        String app = sub; // (the app on the screen, if it was seen before the step was over: see picture)
        sub = result(out);
        if (!failed && sub.isEmpty() && kind == PHONE) sub = app;
        if (!failed && tool.contains("install") && out.trim().toLowerCase(java.util.Locale.ROOT).startsWith("installed")) past = str(R.string.work_installed);
        if (buddys && !failed) {
            // the app by its name, as Buddy found it, not the package the agent may have asked for
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^Opened (.+?) (?:\\([\\w.]+\\)|for the user)").matcher(out.trim());
            if ("open_app".equals(tool) && m.find()) past = str(R.string.work_opened, m.group(1));
            // the user's own screen, read only (never kept as a picture): said so
            if ("read_screen".equals(tool) && out.contains("This is the user's real screen")) past = str(R.string.work_looked_yours);
        }
        version++;
    }

    /** What a web step gave: as the helper has it, else read from Claude Code's or the background browser's own text. */
    private void found(String text, JSONObject gave) {
        WebFound w = WebFound.of(gave);
        boolean search = tool.equals("WebSearch");
        if (w == null && search) {
            w = WebFound.claude(text);
            String error = failed ? "" : WebFound.claudeError(text);
            if (!error.isEmpty()) {
                failed = true;
                refusal = error;
            }
        } else if (w == null && tool.equals("WebFetch") && !failed) { // (Claude Code: neither is marked as an error)
            refusal = WebFound.pageError(text);
            failed = !refusal.isEmpty();
            if (web != null) web.unread = WebFound.elsewhere(text);
        } else if (w == null && (tool.equals("browser_open") || tool.equals("browser_read"))) {
            w = WebFound.browser(text);
            String asked = detail("url").trim();
            if (!asked.isEmpty() && !asked.contains("://")) asked = "https://" + asked; // (as the browser takes it)
            // (sent on to another address: the one asked for is what a search listed)
            if (w != null && WebFound.site(asked) != null) w.open = new java.util.ArrayList<>(java.util.Collections.singletonList(asked));
            // (Buddy's own words for a page that didn't open: its answer isn't marked as an error)
            if (w == null && text.startsWith("Couldn't open ")) failed = true;
            if (w == null && failed && tool.equals("browser_open")) web = WebFound.asked(null, asked);
        }
        if (w == null) return;
        if (web != null && w.open.isEmpty()) { // (what it began with stays)
            if (w.q.isEmpty()) w.q = web.q;
            w.open = web.open;
        }
        web = w;
        if (!search) return;
        // (Codex says what it searched, or that it opened a page instead, only now)
        if (!w.open.isEmpty()) {
            put("url", w.open.get(0));
            now = str(R.string.work_opening, host(w.open.get(0)));
            past = str(R.string.work_opened, host(w.open.get(0)));
            return;
        }
        if (w.page) {
            now = past = str(R.string.work_page_read);
            return;
        }
        WebFound had = WebFound.asked(detail("query"), null); // (cut as the new ones are: a long search stays whole)
        if (!w.q.isEmpty() && (had == null || !had.q.equals(w.q))) {
            put("query", words());
            searchedWeb(words());
        }
    }

    /** One of the steps the chat shows as its search of the web. What acts on a page (a tap, a text) is a step like others. */
    boolean isWeb() {
        switch (tool) {
            case "WebSearch":
            case "WebFetch":
            case "browser_open":
            case "browser_read":
            case "browser_screenshot":
            case "browser_scroll":
            case "browser_back":
                return true;
            default:
                return false;
        }
    }

    /** A search, not a page opened: Codex reports both as a search. */
    boolean isSearch() {
        return tool.equals("WebSearch") && (web == null || web.open.isEmpty() && !web.page);
    }

    /** The words of a search, "" when they aren't known. */
    String words() {
        return web == null ? detail("query").trim() : String.join(", ", web.q);
    }

    /** The address of the page it opened or was on: where it really was, else the one asked for; "" when not known. */
    String pageUrl() {
        if (web != null && tool.startsWith("browser_") && web.pages != null && !web.pages.isEmpty()) return web.pages.get(0).url;
        if (web != null && !web.open.isEmpty()) return web.open.get(0);
        String at = detail("at");
        return at.isEmpty() ? detail("url") : at;
    }

    /**
     * A web step's output to read: its pages by title and site, then the agent's own words, where the output is a list
     * for a program (Claude Code's, JSON) or there is none. Any other output as it is.
     */
    String readable() {
        String out = detail("out").trim();
        if (!isSearch() || web == null || web.pages == null) return out;
        boolean claude = WebFound.listed(out);
        if (!out.isEmpty() && !claude && !out.startsWith("{") && !out.startsWith("[")) return out;
        StringBuilder b = new StringBuilder();
        for (WebFound.Page p : web.pages) {
            String site = WebFound.site(p.url);
            b.append(b.length() > 0 ? "\n" : "").append(p.title.isEmpty() ? site : p.title + " – " + site);
        }
        if (web.pages.isEmpty() && web.n == 0) b.append(str(R.string.work_found_none));
        String said = claude ? WebFound.prose(out) : "";
        return b.append(b.length() > 0 && !said.isEmpty() ? "\n\n" : "").append(said).toString();
    }

    /**
     * Over, as far as the chat can tell: the agent went on, or its run ended, without saying what came of it. cut: the
     * run was stopped or failed, so a change it was making may not have been made, nor a page opened.
     */
    void over(boolean cut) {
        if (!running) return;
        running = false;
        if (draft || cut && (kind == EDIT || isWeb())) { // (a draft was never begun)
            draft = false;
            failed = unsure = true;
            sub = str(R.string.work_unfinished);
        }
        ms = from > 0 ? android.os.SystemClock.elapsedRealtime() - from : -1;
        if (sub.isEmpty()) sub = result("");
        version++;
    }

    /** It didn't fail: its run ended before it was over. */
    boolean unfinished() {
        return unsure;
    }

    /** Buddy refused it, or it failed there (ChatHub.stepFailed). */
    void refused(String reason) {
        failed = true;
        // (a step that waited for the user's tap: any of the phone's, also the clock's or the calendar's)
        boolean missed = reason != null && reason.startsWith(BuddyCore.NOT_STARTED);
        if (missed || buddysPhone()) {
            refusal = missed ? str(R.string.tools_handoff_missed) : phoneReason(reason);
            if (!refusal.isEmpty()) sub = refusal;
        }
        version++;
    }

    /** Keep the reason even after the step's picture and output have expired. */
    private static String phoneReason(String answer) {
        String why = WorkText.phoneWhy(answer);
        java.util.regex.Matcher element = java.util.regex.Pattern.compile("^(?:Unknown element|Element) (\\d+)\\b").matcher(why);
        if (element.find()) {
            if (why.contains("other screen's read") || why.contains("read-only screen"))
                return str(R.string.work_other_screen, element.group(1));
            if (why.startsWith("Unknown element") || why.contains("no longer on screen"))
                return str(R.string.work_missing_element, element.group(1));
        }
        if (why.contains("Buddy's own screens") || why.contains("this part of Buddy")) return str(R.string.work_protected);
        if (why.startsWith("No installed app matches ")) return str(R.string.work_app_missing);
        if (why.startsWith("Several apps match ")) { // the apps it could be, by name ("- Amazon Music (com.amazon.mp3)")
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^- (.+?) \\([\\w.]+\\)$").matcher(answer);
            StringBuilder names = new StringBuilder();
            while (m.find() && names.length() < 240) names.append(names.length() > 0 ? ", " : "").append(m.group(1));
            if (names.length() > 0) return str(R.string.work_apps_several, names.toString());
        }
        return brief(why, 320);
    }

    /** What was touched on the screen, by its text (Tools knows it; the agent gave a number). */
    void touched(String label) {
        if (label.isEmpty() || !"tap".equals(tool)) return;
        past = str(R.string.work_tapped, brief(label));
        version++;
    }

    /** app: the one on the screen then, or "". */
    void picture(String path, String app, String url) {
        shot = path;
        if (kind == WEB && !url.isEmpty()) {
            put("at", url); // (where the page really was, for the bar over its picture)
            // (a page the step's own answer named stays: the tab may have gone on to another one meanwhile)
            if (web == null && isWeb() && !failed) web = WebFound.asked(null, url);
        }
        if (kind == PHONE && !failed && sub.isEmpty()) sub = app;
        version++;
    }

    private void count() {
        if (kind != EDIT) return;
        int[] n = WorkText.count(change());
        added = has("content") && !has("diff") ? lines() : n[0]; // (written over an old one, it has a diff)
        removed = n[1];
    }

    private String result(String out) {
        String first = "";
        for (String l : out.split("\n", 60)) {
            if (l.trim().isEmpty()) continue;
            first = l.trim();
            break;
        }
        if (failed && !refusal.isEmpty()) return refusal;
        if (failed && buddysPhone()) return phoneReason(out);
        if (failed) return brief(WorkText.why(out), 160);
        android.content.res.Resources r = BuddyApp.context().getResources();
        switch (kind) {
            case EDIT:
                return added + removed == 0 ? "" : removed == 0 ? r.getQuantityString(R.plurals.work_added, added, added)
                        : str(R.string.work_added_removed, r.getQuantityString(R.plurals.work_added, added, added), removed);
            case RUN:
                return brief(WorkText.outcome(out), 120);
            case SEARCH: {
                int n = WorkText.size(out);
                if (n == 0 || first.startsWith("No files found") || first.startsWith("No matches")) return str(R.string.work_found_none);
                if (first.matches("Found \\d+ .*")) return first;
                return r.getQuantityString(R.plurals.work_found, n, n);
            }
            case READ: {
                int n = out.contains("\n…\n") ? 0 : WorkText.size(out);
                return n == 0 ? "" : r.getQuantityString(R.plurals.work_lines, n, n);
            }
            case WEB: {
                if (first.startsWith("Page: ")) return brief(WebFound.clean(first.substring(6)), 120);
                if (isSearch()) return web == null || web.pages == null ? "" : web.pages.isEmpty() ? web.n == 0 ? str(R.string.work_found_none) : "" : titles();
                String u = detail("url");
                return tool.startsWith("browser_") ? "" : !u.isEmpty() ? brief(shortUrl(u), 120) : "";
            }
            case PHONE: // (its picture says it; what the tool tells the agent is about coordinates and element numbers)
                return "";
            default:
                // (what Buddy's tools answer is for the agent: "Shown.", an element's number)
                return buddys || first.startsWith("{") || first.startsWith("[") ? "" : brief(first, 120);
        }
    }

    /** The pages a web search found, by name (one without a title: by its site). */
    private String titles() {
        StringBuilder b = new StringBuilder();
        for (WebFound.Page p : web.pages) {
            if (b.length() >= 120) break;
            b.append(b.length() > 0 ? " · " : "").append(p.title.isEmpty() ? WebFound.site(p.url) : p.title);
        }
        return brief(b.toString(), 120);
    }

    // ------------------------------------------------------------------ to see

    String title() {
        return running ? now : finishedTitle();
    }

    private String finishedTitle() {
        return unsure || failed && "open_app".equals(tool) ? now : past;
    }

    /** Something can be drawn for it: an output, a change, a picture, or the command that runs. */
    boolean visual() {
        // (another kind of the phone's steps only with its picture of the phone after it: an alarm set, a file saved)
        if (kind == OTHER) return !shot.isEmpty();
        return !shot.isEmpty() || kind == PHONE || kind == WEB || has("cmd") || has("out") || kind == EDIT && added + removed > 0;
    }

    List<WorkText.Line> change() {
        String d = detail("diff");
        if (!d.isEmpty()) return WorkText.diff(d);
        if (draft && !has("content") && !has("new_string")) return new java.util.ArrayList<>(); // (what goes is written before what comes)
        if (has("old_string") || has("new_string")) return WorkText.change(detail("old_string"), detail("new_string"));
        return has("content") ? WorkText.written(detail("content"), lines()) : new java.util.ArrayList<>();
    }

    private int lines() {
        String n = detail("lines");
        return n.isEmpty() ? WorkText.count(detail("content")) : Integer.parseInt(n);
    }

    /**
     * Worth the window by itself: a file being written or changed, the phone, a page in Buddy's browser, a command whose
     * output comes as it runs. What an agent reads, finds or prints on the way is a row, to open with a tap.
     */
    boolean worth() {
        if (kind == EDIT) return !failed && !change().isEmpty();
        if (kind == PHONE || kind == WEB && tool.startsWith("browser_")) return pictureFile() != null;
        return kind == RUN && (has("content") || running && has("out"));
    }

    /**
     * One of Buddy's phone steps without a picture, in a short line for the user: what the tool told the agent (the
     * screen's elements, its notes on how to go on) is never shown. The chat's background screen with nothing on it
     * yet; else the app it was in, if known.
     */
    String noPicture() {
        android.content.Context c = BuddyApp.context();
        if (failed) {
            String why = sub.isEmpty() ? phoneReason(detail("out")) : sub;
            return why.isEmpty() ? c.getString(R.string.work_failed) : why;
        }
        String out = detail("out");
        if (out.contains("background screen: the user doesn't see it") && !out.contains("\n## ")) return c.getString(R.string.work_screen_empty);
        return sub.isEmpty() ? c.getString(R.string.work_no_picture) : c.getString(R.string.work_no_picture_in, sub);
    }

    /** A phone step of Buddy's own tools: show a refusal, never the screen's contents as text. */
    boolean buddysPhone() {
        return buddys && kind == PHONE;
    }

    /** One of Buddy's own tools (their answers are for the agent: "Shown.", an element's number). */
    boolean buddys() {
        return buddys;
    }

    /** A message to the team's members: why it didn't reach them, or some of them; "" when it reached all. */
    String untold() {
        String out = detail("out").trim();
        if (failed) return out;
        StringBuilder b = new StringBuilder();
        for (String s : out.split("\n\n")) { // (those come first, one each: see Team.tool)
            if (!s.contains(Team.UNTOLD)) break;
            b.append(b.length() > 0 ? "\n\n" : "").append(s);
        }
        return b.toString();
    }

    boolean has(String k) {
        return !detail(k).isEmpty();
    }

    /** One of its details: cmd, out, diff, url, query, find, content…; "" when there is none (or no longer). */
    String detail(String k) {
        return details().optString(k, "");
    }

    private synchronized JSONObject details() {
        if (!dropped) return more;
        JSONObject o = back == null ? null : back.get();
        if (o != null) return o;
        o = new JSONObject();
        File f = file(ref);
        try {
            if (f != null && f.isFile()) o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) { // (its run's files are gone: only its words are left)
        }
        back = new java.lang.ref.SoftReference<>(o);
        return o;
    }

    private synchronized void put(String k, String v) {
        if (dropped) { // (something new about it: back in memory until it is in its file again)
            more = details();
            dropped = false;
        }
        kept = false;
        puts++;
        try {
            more.put(k, v);
        } catch (org.json.JSONException ignored) {
        }
    }

    File pictureFile() {
        return pictureFile(shot);
    }

    /** A step's picture (see shot), null when it is no longer there. */
    static File pictureFile(String shot) {
        File f = file(shot);
        return f != null && f.isFile() ? f : null;
    }

    private static File file(String path) {
        if (path.isEmpty() || path.contains("..")) return null;
        Context c = BuddyApp.context();
        return new File(c.getFilesDir(), "steps/" + path);
    }

    // ------------------------------------------------------------------ kept

    /** Its details for its file, as they are now; null when there is nothing to write. */
    synchronized String toKeep() {
        if (dropped || more.length() == 0) return null;
        copied = puts;
        return more.toString();
    }

    /** That copy is in its file now (any thread). */
    synchronized void kept() {
        kept = copied == puts;
        if (leave) free();
    }

    /**
     * Frees its details from memory: they come back from its file. Those on their way there go once they are in it; one
     * without a file (an incognito chat's) goes for good.
     */
    synchronized void drop() {
        leave = true;
        free();
    }

    private void free() {
        if (running || dropped || !kept && !ref.isEmpty()) return;
        more = new JSONObject();
        dropped = true;
        leave = false;
    }

    /** As the chat's file has it; pagesMost: how many of the pages it found (see WebFound.budget). */
    JSONObject toJson(int pagesMost) throws org.json.JSONException {
        JSONObject o = new JSONObject().put("k", kind).put("t", tool).put("p", finishedTitle()).put("ms", running ? -1 : ms);
        if (!sub.isEmpty()) o.put("s", sub);
        if (failed) o.put("f", true);
        if (unsure) o.put("u", true);
        if (buddys) o.put("buddy", true);
        if (!file.isEmpty()) o.put("fi", file);
        if (added + removed > 0) o.put("a", added).put("r", removed);
        if (!ref.isEmpty()) o.put("ref", ref);
        if (!shot.isEmpty()) o.put("sh", shot);
        JSONObject found = web == null ? null : web.json(pagesMost);
        if (found != null && found.length() > 0) o.put("web", found);
        return o;
    }

    static Work fromJson(JSONObject o) {
        Work w = new Work();
        w.kind = o.optInt("k", OTHER);
        w.tool = o.optString("t");
        // Only Buddy's tools made PHONE steps in chats saved before the flag.
        w.buddys = o.optBoolean("buddy", w.kind == PHONE);
        w.now = w.past = o.optString("p");
        w.ms = o.optLong("ms", -1);
        w.sub = o.optString("s");
        w.failed = o.optBoolean("f");
        w.unsure = o.optBoolean("u");
        w.file = o.optString("fi");
        w.added = o.optInt("a");
        w.removed = o.optInt("r");
        w.ref = o.optString("ref");
        w.shot = o.optString("sh");
        w.web = WebFound.of(o.optJSONObject("web")); // (none in a chat saved before 622: see Sessions.webItem)
        w.dropped = true;
        return w;
    }

    // ------------------------------------------------------------------ words

    private static String str(int id, Object... a) {
        return BuddyApp.str(id, a);
    }

    static String name(String path) {
        return WorkText.base(path);
    }

    private static String brief(String s) {
        return brief(s, 48);
    }

    private static String brief(String s, int most) {
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > most ? t.substring(0, most - 1) + "…" : t;
    }

    /** An address without its https://www. */
    static String shortUrl(String url) {
        return url.replaceFirst("^https?://(www\\.)?", "");
    }

    private static String host(String url) {
        try {
            String h = java.net.URI.create(url.contains("://") ? url : "https://" + url).getHost();
            if (h != null) return h.startsWith("www.") ? h.substring(4) : h;
        } catch (IllegalArgumentException ignored) {
        }
        return brief(url);
    }

    private static String clip(String s) {
        return s.length() <= MOST ? s : s.substring(0, HEAD) + "\n…\n" + s.substring(s.length() - (MOST - HEAD));
    }

    /** Claude Code's structuredPatch, as a diff. */
    static String patch(JSONArray hunks) {
        if (hunks == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < hunks.length(); i++) {
            JSONObject h = hunks.optJSONObject(i);
            JSONArray l = h == null ? null : h.optJSONArray("lines");
            if (l == null) continue;
            b.append("@@ -").append(h.optInt("oldStart")).append(" +").append(h.optInt("newStart")).append(" @@\n");
            for (int k = 0; k < l.length(); k++) b.append(l.optString(k)).append('\n');
        }
        return b.toString();
    }
}
