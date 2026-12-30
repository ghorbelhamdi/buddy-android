package app.buddy.assistant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A turn's search of the web, as the chat shows it: what was searched, what was found and opened, and the steps between,
 * in the order they came. Made of the turn's steps (see Sessions.webRun) each time they change; nothing of it is saved,
 * and what isn't known is said to be so (-1, null), never worked out.
 *
 * Plain Java, so tools/web-found-test.sh runs it on a computer.
 */
final class WebRun {
    static final int SEARCH = 0, PAGE = 1, STEP = 2, SAID = 3, THOUGHT = 4;

    /** One message of the turn, as much of it as counts here. */
    static final class Item {
        /** The message itself (Sessions.Msg), for the row that shows it. */
        Object message;
        /** The agent's words, or its thinking; else a step. text: those words, or the step's line. */
        boolean said, thought;
        String text = "";
        /** A web step (Work.isWeb), and a search rather than a page. */
        boolean web, search;
        /** unfinished: its run was stopped before it was over (failed is set too, error says so). */
        boolean running, failed, unfinished;
        /** A page's step did get to a page (the background browser says so; the others by not failing, or leading elsewhere). */
        boolean opened;
        /** The agent's own words for what went wrong; the words searched; the page's address ("" without). */
        String error = "", words = "", url = "", shot = "";
        WebFound found;
        /** How long the step took (-1: not known); on a run's last step, how long the run took (0: not known). */
        long ms = -1, ran;
    }

    /** A page: found by a search, opened, or both. */
    static final class Page {
        String url, site;
        /** Null: not known, the site stands for it. */
        String title;
        /** How long opening and reading it took, all times together; -1: not known. */
        long ms = -1;
        /** Opened, and it worked at least once; being opened now; opened, and it never worked; linked in the answer. */
        boolean read, running, failed, linked;
        /** Never read, and the last try was stopped before it was over: that isn't a failure. */
        boolean unfinished;
        String error = "";
        /** The step that opened it last (Sessions.Msg), null: it was only found. Its last picture, "" without. */
        Object step;
        String shot = "";
    }

    /** A row, in the turn's order. */
    static final class Entry {
        final int kind;
        /** The message (Sessions.Msg) of a SEARCH, STEP, SAID or THOUGHT, and of the PAGE's first opening. */
        final Object message;
        /** SEARCH: the words, "" when not known. SAID, THOUGHT: the text. */
        String text = "";
        long ms = -1;
        /** unfinished: stopped before it was over, which isn't a failure (SEARCH). error: what is said of either. */
        boolean running, failed, unfinished;
        String error = "";
        /** SEARCH: how long the agent's list was, -1: not known, 0: nothing found. */
        int n = -1;
        /** SEARCH: the pages it found that no search before it did (with n above 0 and none here, all were known). */
        final List<Page> pages = new ArrayList<>();
        /** PAGE: the page. */
        Page page;

        Entry(int kind, Object message) {
            this.kind = kind;
            this.message = message;
        }
    }

    final List<Entry> entries = new ArrayList<>();
    /** Searches; those of them that failed; pages read; pages that didn't open. */
    int searches, searchesFailed, read, failed;
    /** Different pages found, by the foundSearches whose list is known; -1: no list is known. */
    int found = -1, foundSearches;
    /** Up to three sites to show for it: those the answer links to first, then those read, then those found. */
    final List<String> sites = new ArrayList<>();
    /** How long the run took; -1: not known. */
    long ms = -1;
    /** Something of it is still going on. */
    boolean running;
    /** For the running card: the search at work, else the last one; null: none yet. */
    Entry search;
    /** What stands under it there: the page or the step at work, else the last that is over (one of the two, or none). */
    Page page;
    Entry step;
    private boolean under;

    private final Map<String, Page> pages = new HashMap<>();

    private WebRun() {
    }

    /** The turn's web search; null when nothing in it is a web step. answer: the text that ends the turn, "" before. */
    static WebRun of(List<Item> turn, String answer) {
        boolean any = false;
        for (Item i : turn) any |= i.web;
        if (!any) return null;
        WebRun r = new WebRun();
        r.search(turn);
        r.open(turn, answer == null ? "" : answer);
        r.count(answer == null ? "" : answer);
        return r;
    }

    private final Map<Item, Entry> searched = new java.util.IdentityHashMap<>();

    /** First what the searches found: a page opened stands under the first search that lists it. */
    private void search(List<Item> turn) {
        Set<String> all = new HashSet<>();
        int longest = -1;
        for (Item i : turn) {
            if (!i.web || !i.search) continue;
            Entry e = new Entry(SEARCH, i.message);
            e.text = i.words;
            e.ms = i.ms;
            e.running = i.running;
            e.unfinished = i.unfinished;
            e.failed = i.failed && !i.unfinished;
            e.error = i.error;
            searched.put(i, e);
            searches++;
            if (e.failed) searchesFailed++;
            if (i.found == null || i.failed) continue;
            e.n = i.found.n >= 0 ? i.found.n : i.found.pages == null ? -1 : i.found.pages.size();
            longest = Math.max(longest, e.n);
            if (i.found.pages == null) continue;
            foundSearches++;
            for (WebFound.Page p : i.found.pages) {
                String key = WebFound.key(p.url);
                if (!all.add(key)) continue;
                Page page = page(p.url, p.title);
                pages.put(key, page);
                e.pages.add(page);
            }
        }
        if (foundSearches > 0) found = all.size();
        // (a long list came in part, or an older chat kept only how long it was)
        if (searches == 1 && longest > found) {
            found = longest;
            foundSearches = 1;
        }
    }

    private void open(List<Item> turn, String answer) {
        Page last = null; // (the page the background browser is on)
        int end = turn.size() - 1; // (the answer itself isn't a row)
        while (end >= 0 && !(turn.get(end).said && !answer.isEmpty() && turn.get(end).text.trim().equals(answer.trim()))) end--;
        for (int k = 0; k < turn.size(); k++) {
            Item i = turn.get(k);
            running |= i.running;
            if (i.ran > 0) ms = i.ran;
            if (k == end) continue;
            if (i.said || i.thought) {
                Entry e = new Entry(i.said ? SAID : THOUGHT, i.message);
                e.text = i.text;
                entries.add(e);
            } else if (i.search && i.web) {
                Entry e = searched.get(i);
                entries.add(e);
                if (e.running || search == null || !search.running) search = e;
            } else if (!i.web) {
                Entry e = step(i);
                entries.add(e);
                under(i, null, e);
            } else {
                last = opened(i, last);
                under(i, last, last != null ? null : entries.get(entries.size() - 1));
            }
        }
    }

    private void under(Item i, Page p, Entry e) {
        if (!i.running && under) return; // (one begun before it still goes on)
        under = i.running;
        page = p;
        step = e;
    }

    private static Entry step(Item i) {
        Entry e = new Entry(STEP, i.message);
        e.text = i.text;
        e.ms = i.ms;
        e.running = i.running;
        e.failed = i.failed;
        e.error = i.error;
        return e;
    }

    /** A page's step; returns the page it was on, for the next one that doesn't say. */
    private Page opened(Item i, Page last) {
        List<String> urls = new ArrayList<>();
        if (WebFound.site(i.url) != null) urls.add(i.url);
        // (more than one page in one step: Hermes)
        if (i.found != null && i.found.open.size() > 1) for (String u : i.found.open) if (!urls.contains(u)) urls.add(u);
        if (urls.isEmpty()) {
            // (a page nobody named: a step like any other; and an agent that opens one without saying which isn't on the last)
            if (last != null && !(i.found != null && i.found.page)) {
                add(last, i, true, "");
                return last;
            }
            entries.add(step(i));
            return null;
        }
        boolean one = urls.size() == 1;
        for (String u : urls) {
            String key = WebFound.key(u), title = title(i, key), error = one ? i.error : "";
            Page p = pages.get(key);
            if (p == null && one && i.found != null && i.found.open.size() == 1) {
                p = pages.get(WebFound.key(i.found.open.get(0))); // (sent on from the address a search listed)
                if (p != null) {
                    p.url = u;
                    p.site = WebFound.site(u);
                    p.title = null; // (that was the other address's)
                    pages.put(key, p);
                }
            }
            if (p == null) {
                p = page(u, title);
                pages.put(key, p);
                Entry e = new Entry(PAGE, i.message);
                e.page = p;
                entries.add(e);
            }
            if (!title.isEmpty()) p.title = title;
            boolean bad = i.failed;
            if (i.found != null) for (WebFound.Page b : i.found.bad) if (WebFound.key(b.url).equals(key)) {
                bad = true;
                error = b.text;
            }
            if (bad && error.isEmpty()) error = i.error;
            add(p, i, one, bad ? error.isEmpty() ? " " : error : "");
            last = p;
        }
        return last;
    }

    /** One more step on a page. timed: its time is this page's alone; bad: why it failed (" ": no reason given), or "". */
    private static void add(Page p, Item i, boolean timed, String bad) {
        if (bad.isEmpty() && i.failed) bad = i.error.isEmpty() ? " " : i.error;
        p.step = i.message;
        if (timed && i.ms >= 0) p.ms = Math.max(0, p.ms) + i.ms;
        if (!i.shot.isEmpty()) p.shot = i.shot;
        p.running = i.running;
        if (i.running) return;
        p.unfinished = i.unfinished && !p.read;
        if (!bad.isEmpty()) {
            p.failed = !p.read && !i.unfinished;
            p.error = bad.trim();
        } else if (i.opened) {
            p.read = true;
            p.failed = false;
            p.error = "";
        }
    }

    private static String title(Item i, String key) {
        if (i.found != null && i.found.pages != null) for (WebFound.Page p : i.found.pages) if (WebFound.key(p.url).equals(key)) return p.title;
        return "";
    }

    private static Page page(String url, String title) {
        Page p = new Page();
        p.url = url;
        p.site = WebFound.site(url);
        p.title = title.isEmpty() ? null : title;
        return p;
    }

    private void count(String answer) {
        Set<String> links = links(answer);
        for (Map.Entry<String, Page> e : pages.entrySet()) e.getValue().linked |= links.contains(e.getKey());
        Set<Page> all = new LinkedHashSet<>(); // (in the order of the rows; one page can have two addresses)
        for (Entry e : entries) {
            all.addAll(e.pages);
            if (e.page != null) all.add(e.page);
        }
        for (Page p : all) {
            if (p.read) read++;
            if (p.failed) failed++;
        }
        for (int round = 0; round < 3; round++)
            for (Page p : all)
                if (sites.size() < 3 && (round == 0 ? p.linked : round == 1 ? p.read : !p.failed) && !sites.contains(p.site)) sites.add(p.site);
    }

    /** The pages a text links to, by key: [words](address), <address> and an address by itself. */
    static Set<String> links(String markdown) {
        Set<String> l = new HashSet<>();
        // (parentheses inside an address, one level deep, as the chat's own links have them)
        // (it never goes back over what it took: a very long address would fill the stack)
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("https?://(?:[^\\s<>()\"`]++|\\([^\\s<>()\"`]*+\\))++",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(markdown);
        for (int at = 0; at <= markdown.length() && m.find(at); ) {
            String all = m.group();
            // (Chinese and Japanese go on without a space after their own signs; an address can hold one, so both count)
            int end = 0;
            while (end < all.length() && "。、，；：！？（）【】「」『』《》〈〉“”‘’…".indexOf(all.charAt(end)) < 0) end++;
            link(all, l);
            if (end < all.length()) link(all.substring(0, end), l);
            at = m.start() + end;
        }
        return l;
    }

    private static void link(String url, Set<String> l) {
        String u = url.replaceAll("[.,;:!?*_'\\]|]+$", "");
        if (WebFound.site(u) != null) l.add(WebFound.key(u));
    }

    /**
     * Of a search's pages, those that go into one line: the ones only found. When none of them was opened or linked the
     * first two stand by themselves, and so does one that would be alone in the line.
     */
    static List<Page> folded(List<Page> pages) {
        List<Page> l = new ArrayList<>();
        for (Page p : pages) if (!(p.step != null || p.linked)) l.add(p);
        if (l.size() == pages.size()) l = new ArrayList<>(l.subList(Math.min(2, l.size()), l.size()));
        return l.size() == 1 ? new ArrayList<>() : l;
    }

    /** The sites that line names: the first two that differ. */
    static List<String> named(List<Page> folded) {
        List<String> l = new ArrayList<>();
        for (Page p : folded) if (l.size() < 2 && !l.contains(p.site)) l.add(p.site);
        return l;
    }

    /** How many of them are on other sites than those. */
    static int others(List<Page> folded) {
        List<String> named = named(folded);
        int n = 0;
        for (Page p : folded) if (!named.contains(p.site)) n++;
        return n;
    }

    /** What stands in a text where around has its line break: "a b c" and "a \n c" give "b"; "" when they don't match. */
    static String between(String text, String around) {
        int at = around.indexOf('\n');
        if (at < 0) return "";
        String before = around.substring(0, at), after = around.substring(at + 1);
        return text.length() < before.length() + after.length() || !text.startsWith(before) || !text.endsWith(after) ? ""
                : text.substring(before.length(), text.length() - after.length()).trim();
    }
}
