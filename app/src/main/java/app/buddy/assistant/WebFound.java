package app.buddy.assistant;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * What a web step gave, in one form for every agent: the words searched, the addresses opened, and the pages found, as
 * the agent listed them. The helper makes it (buddy-run's withweb: "web" on a buddy_result line); Claude Code's own
 * lines and the background browser's answers are read here. Nothing is guessed: a list that couldn't be read is null.
 *
 * Titles are the pages' own words, so they never stand without their site (see site). Plain Java, so
 * tools/web-found-test.sh runs it on a computer.
 */
final class WebFound {
    /** As the helper caps them. */
    private static final int MOST_PAGES = 30, MOST_WORDS = 5, LONG_WORDS = 500, LONG_TITLE = 300, LONG_TEXT = 300, LONG_URL = 2000;
    /** In a chat's file: shorter, and a chat's newest pages only (see budget). */
    static final int KEPT_PAGES = 20, CHAT_PAGES = 600;
    private static final int KEPT_WORDS = 300, KEPT_TITLE = 200, KEPT_URL = 1000;

    /** One page: its address, its title and a few words of it ("" when not told), its date as the agent wrote it. */
    static final class Page {
        final String url, title, text, date;

        Page(String url, String title, String text, String date) {
            this.url = url;
            this.title = title;
            this.text = text;
            this.date = date;
        }
    }

    /** The words searched; the addresses opened. */
    List<String> q = new ArrayList<>(), open = new ArrayList<>();
    /** The pages found (or the one the browser is on), each once; null: not known. */
    List<Page> pages;
    /** How long the agent's list was, before any of it was left out; -1: not known. */
    int n = -1;
    /** Of the addresses opened, those that failed while others didn't, each with the agent's own error (Page.text). */
    List<Page> bad = new ArrayList<>();
    /** The address opened only led to another one: nothing was read there. */
    boolean unread;
    /** Reported as a search, but a page was opened, or looked through: also when its address wasn't told (Codex). */
    boolean page;

    /** From the helper's line, or a chat's file; null when there is nothing in it. */
    static WebFound of(JSONObject web) {
        if (web == null) return null;
        WebFound w = new WebFound();
        w.q = strings(web.optJSONArray("q"), LONG_WORDS);
        for (String u : strings(web.optJSONArray("open"), Integer.MAX_VALUE)) if (usable(u)) w.open.add(u);
        if (web.opt("n") instanceof Number && web.optInt("n") >= 0) w.n = web.optInt("n");
        w.pages = pages(web.optJSONArray("pages"), "u", "t");
        if (w.pages == null && w.n == 0) w.pages = new ArrayList<>();
        w.bad = pages(web.optJSONArray("bad"), "u", "t");
        if (w.bad == null) w.bad = new ArrayList<>();
        w.unread = web.optBoolean("unread");
        w.page = web.optBoolean("page");
        return w.empty() ? null : w;
    }

    private boolean empty() {
        return q.isEmpty() && open.isEmpty() && pages == null && n < 0 && !page;
    }

    /** One begun with these words, or this address; null when there is none. */
    static WebFound asked(String words, String url) {
        WebFound w = new WebFound();
        if (words != null && !words.trim().isEmpty()) w.q.add(cut(words.trim(), LONG_WORDS));
        if (url != null && usable(url.trim())) w.open.add(url.trim());
        return w.empty() ? null : w;
    }

    /** Claude Code's WebSearch: a line "Links: [{"title":…,"url":…}, …]" for each search it made, then its own words. */
    static WebFound claude(String text) {
        if (text == null) return null;
        JSONArray all = new JSONArray();
        boolean list = false, none = false;
        for (String line : text.split("\n")) {
            none |= line.trim().equals("No links found.");
            if (!list(line)) continue;
            JSONArray a = array(line);
            if (a == null) return null; // (cut off, or not what it was: how many there were isn't known)
            list = true;
            for (int i = 0; i < a.length(); i++) all.put(a.opt(i));
        }
        WebFound w = new WebFound();
        if (list) w.pages = pages(all, "url", "title");
        if (none && all.length() == 0) w.pages = new ArrayList<>();
        if (w.pages != null) w.n = all.length();
        return w.empty() ? null : w;
    }

    /** A line that is, or begins, a search's list; "Links: [A](https://…)" is the agent's own words. */
    private static boolean list(String line) {
        return line.startsWith("Links: [{") || line.trim().equals("Links: []");
    }

    /** The text has such a list. */
    static boolean listed(String text) {
        for (String line : text.split("\n")) if (list(line)) return true;
        return false;
    }

    /** The list on a "Links: […]" line; null when the line holds anything else, or only a part of it. */
    private static JSONArray array(String line) {
        String s = line.substring("Links: ".length()).trim();
        if (!s.endsWith("]")) return null;
        try {
            Object o = new JSONTokener(s).nextValue();
            return o instanceof JSONArray ? (JSONArray) o : null;
        } catch (JSONException | StackOverflowError e) {
            return null;
        }
    }

    /** Claude Code's search that failed without saying so in the result itself: its own line, else "". */
    static String claudeError(String text) {
        WebFound w = claude(text);
        if (text != null && (w == null || w.pages.isEmpty()))
            for (String line : text.split("\n")) if (line.startsWith("Web search error: ")) return line.trim();
        return "";
    }

    /** Claude Code's page that led to another site: it says where to, and asks for that address in a step of its own. */
    static boolean elsewhere(String text) {
        return text.startsWith("REDIRECT DETECTED: ");
    }

    /** Claude Code's page that the site refused, told in an ordinary result: that line, else "". */
    static String pageError(String text) {
        return text.startsWith("The server returned HTTP ") && text.contains("response body was not retrieved") ? text.split("\n", 2)[0].trim() : "";
    }

    /** Claude Code's text without its lists, for reading beside them. */
    static String prose(String text) {
        StringBuilder b = new StringBuilder();
        boolean list = false; // (a long text was cut in its middle, which can be in a list: up to that list's end)
        for (String line : text.split("\n", -1)) {
            list |= list(line);
            if (!list) b.append(line).append('\n');
            else if (line.trim().endsWith("]")) list = false;
        }
        return b.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    /**
     * The page the background browser is on, from what it told the agent: its lines "Page: " and "URL: ", one after the
     * other. What comes after "What follows is the page's own text" is the page's words, whatever they look like.
     */
    static WebFound browser(String out) {
        if (out == null) return null;
        String[] l = out.split("\n", 40);
        for (int i = 0; i + 1 < l.length; i++) {
            if (l[i].startsWith("What follows is the page's own text")) return null;
            if (!l[i].startsWith("Page: ") || !l[i + 1].startsWith("URL: ")) continue;
            String url = l[i + 1].substring(5).trim(), title = l[i].substring(6).trim();
            if (!usable(url)) return null;
            WebFound w = new WebFound();
            w.open.add(url);
            w.pages = new ArrayList<>();
            // (a page without a title gives its address as one)
            w.pages.add(new Page(url, title.equals(url) ? "" : cut(clean(title), LONG_TITLE), "", ""));
            return w;
        }
        return null;
    }

    /**
     * The background browser's answer says that its page needs the user (a sign-in, a captcha) or refuses the browser: in
     * Buddy's own lines, before the page's (see BrowserTools.signals).
     */
    static boolean needsUser(String out) {
        for (String l : out == null ? new String[0] : out.split("\n", 60)) {
            if (l.startsWith("What follows is the page's own text")) return false;
            if (l.startsWith("SIGN-IN: ") || l.startsWith("BOT CHECK: ") || l.startsWith("CLOUDFLARE CHECK: ") || l.startsWith("BLOCKED BY THE SITE: ")) return true;
        }
        return false;
    }

    /**
     * What an answer of the background browser says of its page: TRUE, it needs the user (needsUser); FALSE, it names the
     * page and says nothing like it; null, it says nothing of the page (a text typed, a picture of it, a scroll).
     */
    static Boolean waitsOnPage(String out) {
        if (needsUser(out)) return true;
        return browser(out) != null || out != null && out.split("\n", 2)[0].contains(" Now on ") ? false : null;
    }

    /** The form for a chat's file: at most so many pages (0: how many there were stays), without their text and date. */
    JSONObject json(int pagesMost) throws JSONException {
        JSONObject o = new JSONObject();
        JSONArray words = new JSONArray(), opened = new JSONArray();
        for (String s : q) if (words.length() < MOST_WORDS) words.put(cut(s, KEPT_WORDS));
        for (String u : open) if (u.length() <= KEPT_URL && opened.length() < MOST_PAGES) opened.put(u);
        if (words.length() > 0) o.put("q", words);
        if (opened.length() > 0) o.put("open", opened);
        if (n >= 0) o.put("n", n);
        JSONArray found = kept(pages, pagesMost, false), failed = kept(bad, MOST_PAGES, true);
        if (found.length() > 0) o.put("pages", found);
        if (failed.length() > 0) o.put("bad", failed);
        if (unread) o.put("unread", true);
        if (page) o.put("page", true);
        return o;
    }

    private static JSONArray kept(List<Page> l, int most, boolean text) throws JSONException {
        JSONArray a = new JSONArray();
        if (l != null) for (Page p : l) {
            if (a.length() >= most) break;
            if (p.url.length() > KEPT_URL) continue;
            JSONObject o = new JSONObject().put("u", p.url);
            if (!p.title.isEmpty()) o.put("t", cut(p.title, KEPT_TITLE));
            if (text && !p.text.isEmpty()) o.put("s", p.text);
            a.put(o);
        }
        return a;
    }

    /**
     * How many pages each of a chat's steps keeps in its file, given how many each has, oldest first: the newest have
     * theirs, up to CHAT_PAGES in all, and the ones before keep their words only.
     */
    static int[] budget(int[] have) {
        int[] keep = new int[have.length];
        int left = CHAT_PAGES;
        for (int i = have.length - 1; i >= 0; i--) {
            int want = Math.min(have[i], KEPT_PAGES);
            if (want > left) break;
            keep[i] = want;
            left -= want;
        }
        return keep;
    }

    /** A list's pages: http and https ones, each once. Null when there is none to use (an empty list: none in it). */
    private static List<Page> pages(JSONArray a, String url, String title) {
        if (a == null) return null;
        List<Page> l = new ArrayList<>();
        Set<String> had = new HashSet<>();
        for (int i = 0; i < a.length() && l.size() < MOST_PAGES; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String u = string(o, url).trim();
            if (!usable(u) || !had.add(key(u))) continue;
            l.add(new Page(u, cut(clean(string(o, title)), LONG_TITLE), cut(clean(string(o, "s")), LONG_TEXT), cut(clean(string(o, "d")), 100)));
        }
        return l.isEmpty() && a.length() > 0 ? null : l;
    }

    /** (JSON's null isn't the word "null") */
    private static String string(JSONObject o, String k) {
        return o.opt(k) instanceof String ? (String) o.opt(k) : "";
    }

    private static List<String> strings(JSONArray a, int longest) {
        Set<String> l = new LinkedHashSet<>();
        for (int i = 0; a != null && i < a.length(); i++)
            if (a.opt(i) instanceof String && !((String) a.opt(i)).trim().isEmpty() && l.size() < MOST_PAGES) l.add(cut(((String) a.opt(i)).trim(), longest));
        List<String> all = new ArrayList<>(l);
        return longest == LONG_WORDS && all.size() > MOST_WORDS ? new ArrayList<>(all.subList(0, MOST_WORDS)) : all;
    }

    /** Never cut: a part of an address leads somewhere else. */
    private static boolean usable(String url) {
        return url.length() <= LONG_URL && site(url) != null;
    }

    private static String cut(String s, int most) {
        if (s.length() <= most) return s;
        return s.substring(0, Character.isHighSurrogate(s.charAt(most - 1)) ? most - 1 : most);
    }

    // ------------------------------------------------------------------ addresses and titles

    /**
     * The site an address really leads to, without "www."; null when it isn't an http or https address. Read here, as
     * browsers do, and not by java.net.URI, which refuses some addresses that work ("_" in a name, "|" in a query):
     * "https://bank.com@evil.org" is evil.org, and a "\" ends the name like a "/".
     */
    static String site(String url) {
        String rest = rest(url);
        if (rest == null) return null;
        String host = rest.substring(0, end(rest));
        host = host.substring(host.lastIndexOf('@') + 1);
        if (host.startsWith("[")) { // (an address in numbers, IPv6)
            int e = host.indexOf(']');
            return e < 2 || !host.substring(1, e).matches("[0-9A-Fa-f:.]+") ? null : host.substring(0, e + 1).toLowerCase(Locale.ROOT);
        }
        int port = host.indexOf(':');
        if (port >= 0) {
            if (!host.substring(port + 1).matches("[0-9]*")) return null;
            host = host.substring(0, port);
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.startsWith("www.") && host.indexOf('.', 4) > 0) host = host.substring(4);
        // (letters of any script; a sign that isn't one, or a "%", isn't a site's name)
        return host.matches("[\\p{L}\\p{M}\\p{N}_-]+(\\.[\\p{L}\\p{M}\\p{N}_-]+)*") ? host : null;
    }

    /** What follows "https://" or "http://"; null for anything else, and for one with a space or a control character. */
    private static String rest(String url) {
        if (url == null) return null;
        int at = url.regionMatches(true, 0, "https://", 0, 8) ? 8 : url.regionMatches(true, 0, "http://", 0, 7) ? 7 : -1;
        if (at < 0) return null;
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= ' ' || c == 0x7F || Character.isWhitespace(c) || turns(c)) return null;
        }
        return url.substring(at);
    }

    /** Where the name ends in what follows the "//". */
    private static int end(String rest) {
        for (int i = 0; i < rest.length(); i++) if ("/?#\\".indexOf(rest.charAt(i)) >= 0) return i;
        return rest.length();
    }

    /**
     * The same for two addresses of one page: without http or https, "www.", what follows "#", a "/" at the end and
     * utm_ parameters (they say where a visitor came from). All others count. An address that isn't one is itself.
     */
    static String key(String url) {
        String site = site(url), rest = rest(url);
        if (site == null) return url == null ? "" : url;
        String host = rest.substring(0, end(rest)), path = rest.substring(end(rest)), port = "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(":([0-9]+)$").matcher(host);
        if (m.find() && !m.group(1).equals("80") && !m.group(1).equals("443")) port = ":" + m.group(1);
        int hash = path.indexOf('#');
        if (hash >= 0) path = path.substring(0, hash);
        int ask = path.indexOf('?');
        String query = ask < 0 ? "" : path.substring(ask + 1);
        if (ask >= 0) path = path.substring(0, ask);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        StringBuilder b = new StringBuilder();
        for (String p : query.split("&"))
            if (!p.isEmpty() && !p.toLowerCase(Locale.ROOT).startsWith("utm_")) b.append(b.length() > 0 ? '&' : '?').append(p);
        return site + port + path + b;
    }

    /** A title in one line, without the characters that would turn round what stands beside it. */
    static String clean(String title) {
        if (title == null) return "";
        StringBuilder b = new StringBuilder(title.length());
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            if (turns(c)) continue;
            b.append(Character.isISOControl(c) || c == 0x2028 || c == 0x2029 ? ' ' : c);
        }
        return b.toString().replaceAll(" {2,}", " ").trim();
    }

    /** One of the characters that change the direction of the text after them. */
    private static boolean turns(char c) {
        return c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069 || c == 0x200E || c == 0x200F || c == 0x061C;
    }
}
