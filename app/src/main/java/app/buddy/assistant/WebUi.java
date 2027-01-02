package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * An agent's search of the web in the chat (see WebRun): it has no row of its own there. While the agent works the
 * running card has it (Card, in WorkLine), then one line under the answer (line); either opens all of it (WebPanel).
 */
final class WebUi {
    /** A site's letter: {its tile, its letter}, one pair for each site. */
    private static final int[][] TILE = {{0xFF24361F, 0xFFA6D39B}, {0xFF40222D, 0xFFF3A3BE}, {0xFF43291E, 0xFFF0B49A},
            {0xFF3A3018, 0xFFE8C46A}, {0xFF262D47, 0xFF9DB3FF}, {0xFF1C3538, 0xFF7FCBD2}};
    private static final int[][] TILE_LIGHT = {{0xFFDDF0D6, 0xFF2C6420}, {0xFFFADFE8, 0xFF97305A}, {0xFFFAE2D7, 0xFF8F431E},
            {0xFFF8E9C4, 0xFF7A5600}, {0xFFDFE5FC, 0xFF3448A3}, {0xFFD8EEF0, 0xFF12616A}};

    private WebUi() {
    }

    // ------------------------------------------------------------------ a turn's messages

    /**
     * The steps and words of the turn that begins at first, as the chat draws it (see Turns): up to the user's next
     * message, or the next run's first step. run: of the whole run, past what the user added while it went on.
     */
    static List<Sessions.Msg> turn(Sessions.Session ses, Sessions.Msg first, boolean run) {
        List<Sessions.Msg> l = new ArrayList<>(), all = ses.messages;
        int at = first == null ? -1 : all.indexOf(first);
        // ended: the turn's latest step ended a run (as Turns and WebTurns see it); over: one of its steps did
        boolean over = false, ended = false, before = ses.running && first != null && first.madeAt < ses.runFrom;
        for (int i = at; at >= 0 && i < all.size(); i++) {
            Sessions.Msg m = all.get(i);
            boolean step = m.kind == Kind.STEP;
            if (i > at) {
                if ((m.kind == Kind.USER || m.turn) && (!run || over)) break;
                if (step && (ended && (m.work != null || m.thought != null) || before && m.madeAt >= ses.runFrom)) break;
            }
            if (step || said(m)) l.add(m);
            if (step) ended = m.ranMs > 0;
            over |= ended;
        }
        return l;
    }

    /**
     * Where the turn that first is part of really begins: a chat is drawn from one of its latest messages on, which can be
     * in the middle of a turn, and what is counted is the whole of it.
     */
    static Sessions.Msg begin(Sessions.Session ses, Sessions.Msg first) {
        List<Sessions.Msg> all = ses.messages;
        int at = first == null ? -1 : all.indexOf(first), i = at;
        while (i > 0 && !all.get(i).turn && all.get(i - 1).kind != Kind.USER) i--;
        while (i >= 0 && i < at) { // (another run can have begun between, without a message of the user's: see turn)
            Sessions.Msg m = all.get(i);
            if (m.kind != Kind.STEP && !said(m)) {
                i++;
                continue;
            }
            List<Sessions.Msg> l = turn(ses, m, false);
            if (l.contains(first)) return m;
            i = all.indexOf(l.get(l.size() - 1)) + 1;
        }
        return first;
    }

    /** Words of the chat's own agent, not of a member of its team. */
    private static boolean said(Sessions.Msg m) {
        return m.kind == Kind.BUDDY && m.fromName.isEmpty();
    }

    /** The first of the running run's steps and words, or null. */
    static Sessions.Msg first(Sessions.Session ses) {
        Sessions.Msg f = null;
        for (int i = ses.messages.size() - 1; ses.running && i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.madeAt < ses.runFrom) break;
            if (m.kind == Kind.STEP || said(m)) f = m;
        }
        return f;
    }

    /** The chat's last run, or the one that goes on, has a web step. */
    static boolean last(Sessions.Session ses) {
        for (int i = ses.messages.size() - 1, from = lastRun(ses); i >= from; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.work != null && m.work.isWeb()) return true;
        }
        return false;
    }

    /** Where the messages of the chat's last run begin, with what the user added while it went on. */
    static int lastRun(Sessions.Session ses) {
        int i = ses.messages.size();
        for (; i > 0; i--) {
            Sessions.Msg m = ses.messages.get(i - 1);
            // (no run since Buddy started: what follows the user's last message)
            if (ses.runFrom > 0 ? m.madeAt < ses.runFrom : m.kind == Kind.USER || m.turn) break;
        }
        return i;
    }

    /** A turn's search of the web (null: it has none), worked out again only when one of its messages has changed. */
    static final class Kept {
        private WebRun run;
        private Sessions.Msg first;
        private long key;

        /** Another one each time one of the turn's messages changes. */
        long key() {
            return key;
        }

        WebRun of(Sessions.Session ses, List<Sessions.Msg> turn) {
            if (turn.isEmpty()) return null;
            boolean now = ses.running && turn.get(0).madeAt >= ses.runFrom, any = false;
            int acted = -1;
            long k = turn.size() * 2 + (now ? 1 : 0);
            for (int i = 0; i < turn.size(); i++) {
                Sessions.Msg m = turn.get(i);
                if (m.kind == Kind.STEP && m.thought == null) acted = i;
                any |= m.work != null && m.work.isWeb();
                k = k * 31 + (m.work == null ? m.text.length() : m.work.version + 7);
                k = k * 31 + (m.notDone ? 1 : 0) + m.ranMs;
            }
            if (!any) return null;
            if (run != null && k == key && first == turn.get(0)) return run;
            key = k;
            first = turn.get(0);
            // (once it is over, what it said after its last step is the answer: in the chat, not in the list)
            StringBuilder answer = new StringBuilder();
            List<Sessions.Msg> l = new ArrayList<>();
            for (int i = 0; i < turn.size(); i++) {
                Sessions.Msg m = turn.get(i);
                if (!now && i > acted && m.kind == Kind.BUDDY) answer.append(m.text).append("\n\n");
                else l.add(m);
            }
            return run = Sessions.webRun(l, answer.toString());
        }
    }

    // ------------------------------------------------------------------ in words

    private static String count(Context c, int plural, int n) {
        return c.getResources().getQuantityString(plural, n, n);
    }

    /** "3 searches, 2 pages read"; only what there was. */
    static String counts(Context c, WebRun r) {
        String s = r.searches > 0 ? count(c, R.plurals.web_searches, r.searches) : "", p = r.read > 0 ? count(c, R.plurals.web_pages_read, r.read) : "";
        if (!s.isEmpty() && !p.isEmpty()) return c.getString(R.string.web_and, s, p);
        return s + p;
    }

    /** "1 failed", or "". */
    static String failed(Context c, WebRun r) {
        int n = r.failed + r.searchesFailed;
        return n == 0 ? "" : count(c, R.plurals.web_failed, n);
    }

    /** Both, as the line and the panel's head have them; how many steps it was where neither says anything. */
    static CharSequence head(Context c, WebRun r) {
        SpannableStringBuilder b = new SpannableStringBuilder(counts(c, r));
        String f = failed(c, r);
        if (!f.isEmpty()) {
            if (b.length() > 0) b.append(" · ");
            int at = b.length();
            b.append(f);
            b.setSpan(new ForegroundColorSpan(ERR), at, b.length(), 0);
        }
        if (b.length() > 0) return b;
        int steps = 0; // (what it thought and said between them is no step)
        for (WebRun.Entry e : r.entries) if (e.kind == WebRun.SEARCH || e.kind == WebRun.PAGE || e.kind == WebRun.STEP) steps++;
        return count(c, R.plurals.work_steps, Math.max(1, steps));
    }

    /** How long a turn took, or after how long it was stopped or failed; "" when that isn't known. */
    static String took(Context c, List<Sessions.Msg> turn) {
        long ms = 0;
        String end = "";
        for (Sessions.Msg m : turn) if (m.ranMs > 0) {
            ms += m.ranMs;
            end = m.ranEnd;
        }
        if (ms == 0) return "";
        String t = WorkUi.time(c, Math.max(1000, ms));
        return "failed".equals(end) ? c.getString(R.string.work_failed_after, t) : "stopped".equals(end) ? c.getString(R.string.work_stopped_after, t) : t;
    }

    /** "Found 17 pages in 2 searches", "Nothing found"; "" while no agent's list is known. */
    static String found(Context c, WebRun r) {
        if (r.found < 0 || r.foundSearches == 0) return "";
        if (r.found == 0) return c.getString(R.string.work_found_none);
        return c.getString(R.string.web_found, count(c, R.plurals.web_found_pages, r.found), count(c, R.plurals.web_in_searches, r.foundSearches));
    }

    /** What a search is about; that the web was searched, when its agent doesn't say for what. */
    static String words(Context c, WebRun.Entry e) {
        return !e.text.isEmpty() ? e.text : c.getString(e.running ? R.string.web_searching : R.string.web_searched);
    }

    /** A site's name among other words, from left to right also in a line that goes the other way. */
    static String site(Context c, String s) {
        return android.text.BidiFormatter.getInstance(rtl(c)).unicodeWrap(s, android.text.TextDirectionHeuristics.LTR);
    }

    /** "a.com, b.org and 6 more": the pages of a search that only stand in one line. */
    static String rest(Context c, List<WebRun.Page> folded) {
        List<String> named = WebRun.named(folded);
        if (named.isEmpty()) return "";
        String s = site(c, named.get(0));
        if (named.size() > 1) s = c.getString(R.string.web_and, s, site(c, named.get(1)));
        int n = WebRun.others(folded);
        return n == 0 ? s : c.getResources().getQuantityString(R.plurals.web_more, n, s, n);
    }

    /** What came of opening a page; "" for one that was only found. */
    private static String state(Context c, WebRun.Page p) {
        return p.read ? c.getString(R.string.web_read) : p.failed ? c.getString(R.string.work_failed) : p.unfinished ? c.getString(R.string.work_unfinished) : "";
    }

    /** Beside a page's title: its real site, always; whether it was read, failed or is linked in the answer; how long. */
    static CharSequence about(Context c, WebRun.Page p) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (p.running) return b.append(c.getString(R.string.hub_tool_web_fetch, site(c, p.site)));
        String state = state(c, p), t = WorkUi.time(c, p.ms);
        b.append(state);
        if (!p.unfinished) b.setSpan(new ForegroundColorSpan(p.failed ? ERR : ACCENT_TEXT), 0, b.length(), 0);
        if (p.title != null) b.append(b.length() > 0 ? " · " : "").append(site(c, p.site)); // (without a title it stands in its place)
        if (p.linked && state.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(c.getString(R.string.web_linked));
        if (!t.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(t);
        return b;
    }

    /** The agent's own words for what went wrong: whole, where the step's line had room for a part only. */
    static String error(String line, Object message) {
        Work w = message instanceof Sessions.Msg ? ((Sessions.Msg) message).work : null;
        if (w == null || !line.endsWith("…")) return line;
        String out = w.detail("out").trim();
        return out.startsWith(line.substring(0, line.length() - 1).trim()) ? out : line;
    }

    // ------------------------------------------------------------------ its parts

    /** A site by its first letter. (Its own icon would have to be asked for on the internet.) */
    static TextView tile(Context c, String site) {
        TextView t = title(c, letter(site), 12);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12); // (the tile doesn't grow with the text)
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER);
        int[] k = (DARK ? TILE : TILE_LIGHT)[colour(site)];
        t.setTextColor(k[1]);
        t.setBackground(rounded(c, k[0], 7));
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));
        return t;
    }

    static String letter(String site) {
        for (int i = 0; i < site.length(); i += Character.charCount(site.codePointAt(i))) {
            int l = site.codePointAt(i);
            if (Character.isLetterOrDigit(l)) return new String(Character.toChars(Character.toUpperCase(l)));
        }
        return "?";
    }

    static int colour(String site) {
        return Math.floorMod(site.hashCode() * 31 + site.length(), TILE.length);
    }

    /** What a tap does is a button's, for a screen reader. */
    static void button(View v) {
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View x, AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(x, i);
                if (x.isClickable()) i.setClassName(Button.class.getName());
            }
        });
    }

    /** The line under an answer: up to three of its sites, what was searched and read, how long it took. */
    static View line(Context c, WebRun r, String took, Runnable open) {
        LinearLayout l = row(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(c, 44));
        l.setPaddingRelative(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        l.setBackground(rounded(c, CARD, 22));
        l.setClipToOutline(true);
        l.setForeground(c.getDrawable(ripple(c, false)));
        for (int i = 0; i < r.sites.size(); i++) {
            TextView t = tile(c, r.sites.get(i));
            if (i == 0) {
                l.addView(t);
                continue;
            }
            FrameLayout ring = new FrameLayout(c); // (over the one before, with a gap in the line's own colour)
            ring.setPadding(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
            ring.setBackground(rounded(c, CARD, 9));
            ring.addView(t, new FrameLayout.LayoutParams(dp(c, 22), dp(c, 22)));
            LinearLayout.LayoutParams p = wrap();
            p.setMarginStart(-dp(c, i == 1 ? 7 : 9));
            l.addView(ring, p);
        }
        FitRow words = new FitRow(c, 0); // (large text, a long language: how long it took goes under it, nothing is cut)
        words.setGravity(Gravity.CENTER_VERTICAL);
        CharSequence head = head(c, r);
        words.addView(text(c, "", 14, TEXT), weight1());
        ((TextView) words.getChildAt(0)).setText(head);
        if (!took.isEmpty()) {
            TextView t = text(c, took, 12, MUTED);
            t.setFontFeatureSettings("tnum");
            LinearLayout.LayoutParams p = wrap();
            p.setMarginStart(dp(c, 8));
            words.addView(t, p);
        }
        LinearLayout.LayoutParams wp = weight1();
        wp.setMarginStart(dp(c, r.sites.isEmpty() ? 4 : r.sites.size() == 1 ? 10 : 8));
        wp.setMarginEnd(dp(c, 6));
        l.addView(words, wp);
        ImageView arrow = icon(c, R.drawable.ms_expand_less, MUTED, 20);
        l.addView(arrow);
        l.setContentDescription(head + (took.isEmpty() ? "" : ", " + took) + ", " + c.getString(R.string.web_open_list));
        l.setOnClickListener(v -> open.run());
        button(l);
        return l;
    }

    // ------------------------------------------------------------------ while the agent works

    /**
     * The running card of a run that searches the web: what it searches, under it the page it reads (or its last other
     * step), then what was found so far, for how long it works, the list (WebPanel) and Stop. Each part has its room
     * whether or not there is something to say, so the card stays as high as it is.
     */
    static final class Card {
        final LinearLayout view;
        final Button skip, stop;
        /** The live picture's place, cut to the page's top (see LiveCard.lend). */
        final FrameLayout place;
        private final Activity a;
        private final View spinner;
        private final ImageView mark;
        private final TextView label, words, under, what, found, time;
        private final FrameLayout tile;
        private final LinearLayout second;
        private final ImageButton bigger, list;
        /** As high as it is (px). */
        private final int high;
        private String tiled = "";
        private Boolean open;

        Card(Activity a, Runnable see, Runnable all, Runnable command) {
            this.a = a;
            view = column(a);
            view.setPaddingRelative(dp(a, 14), dp(a, 14), dp(a, 8), dp(a, 8));
            view.setBackground(outlined(a, CARD, 26, OUTLINE, 1));
            view.setClipToOutline(true);
            view.setForeground(a.getDrawable(ripple(a, false)));
            view.setOnClickListener(v -> all.run());

            LinearLayout one = row(a);
            one.setGravity(Gravity.CENTER_VERTICAL);
            one.setPaddingRelative(0, 0, dp(a, 8), 0);
            FrameLayout left = new FrameLayout(a);
            spinner = spinner(a, 18);
            left.addView(spinner, new FrameLayout.LayoutParams(dp(a, 18), dp(a, 18), Gravity.CENTER));
            mark = icon(a, R.drawable.ms_shield_person, ACCENT_TEXT, 20);
            left.addView(mark, new FrameLayout.LayoutParams(dp(a, 20), dp(a, 20), Gravity.CENTER));
            one.addView(left, new LinearLayout.LayoutParams(dp(a, 32), dp(a, 20)));
            LinearLayout texts = texts(one);
            label = single(line(text(a, "", 12, MUTED), 16));
            texts.addView(label);
            words = line(title(a, "", 14), 20);
            words.setMaxLines(2);
            words.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(words);

            second = row(a);
            second.setGravity(Gravity.CENTER_VERTICAL);
            left = new FrameLayout(a);
            tile = new FrameLayout(a);
            left.addView(tile, new FrameLayout.LayoutParams(dp(a, 32), dp(a, 32), Gravity.CENTER));
            place = new FrameLayout(a);
            place.setOnClickListener(v -> see.run()); // (the button at the row's end does the same, and says so)
            place.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            left.addView(place, new FrameLayout.LayoutParams(dp(a, 32), dp(a, 50), Gravity.CENTER));
            second.addView(left, new LinearLayout.LayoutParams(dp(a, 32), dp(a, 50)));
            LinearLayout page = texts(second);
            under = single(line(text(a, "", 12, MUTED), 16));
            page.addView(under);
            what = single(line(text(a, "", 14, TEXT), 20));
            page.addView(what);
            bigger = iconButton(a, R.drawable.ms_open_in_full, a.getString(R.string.browser_full_screen), TEXT2);
            bigger.setOnClickListener(v -> see.run());
            second.addView(bigger, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
            second.setOnClickListener(v -> command.run());

            LinearLayout foot = row(a);
            foot.setGravity(Gravity.CENTER_VERTICAL);
            list = iconButton(a, R.drawable.ms_expand_less, a.getString(R.string.web_open_list), TEXT2);
            list.setOnClickListener(v -> all.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
            lp.setMarginStart(-dp(a, 6));
            foot.addView(list, lp);
            // (Stop is always whole: what is before it has the room left)
            LinearLayout rest = row(a);
            rest.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout so = column(a);
            so.setPaddingRelative(dp(a, 6), 0, dp(a, 8), 0);
            found = single(line(text(a, "", 13, TEXT2), 18));
            so.addView(found);
            time = single(line(text(a, "", 12, MUTED), 16));
            time.setFontFeatureSettings("tnum"); // (a running clock doesn't jump from side to side)
            so.addView(time);
            rest.addView(so, weight1());
            skip = WorkLine.pill(a, a.getString(R.string.auto_skip), ACCENT_TEXT, ACCENT_SOFT);
            skip.setContentDescription(a.getString(R.string.auto_skip_desc));
            skip.setSingleLine(true);
            skip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44));
            kp.setMarginEnd(dp(a, 6));
            rest.addView(skip, kp);
            foot.addView(rest, weight1());
            stop = dangerButton(a, a.getString(R.string.chat_stop));
            stop.setBackground(rounded(a, ERR_SOFT, 22));
            stop.setPaddingRelative(dp(a, 18), 0, dp(a, 18), 0);
            foot.addView(stop, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44)));

            // each row as high as its texts are at most, whatever they say
            words.setText("A\nA");
            int h1 = Math.max(dp(a, 20), high(texts)), h2 = Math.max(dp(a, 50), high(page)), h3 = Math.max(dp(a, 44), high(so));
            words.setText("");
            view.addView(one, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h1));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h2);
            p.topMargin = dp(a, 14);
            view.addView(second, p);
            View rule = new View(a);
            rule.setBackgroundColor(LINE);
            p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1)));
            p.topMargin = dp(a, 10);
            p.setMarginStart(-dp(a, 6));
            view.addView(rule, p);
            p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h3);
            p.topMargin = dp(a, 8);
            view.addView(foot, p);
            high = h1 + h2 + h3 + dp(a, 14 + 14 + 10 + 1 + 8 + 8);
        }

        private LinearLayout texts(LinearLayout row) {
            LinearLayout l = column(a);
            LinearLayout.LayoutParams p = weight1();
            p.setMarginStart(dp(a, 12));
            row.addView(l, p);
            return l;
        }

        private static TextView line(TextView t, int sp) {
            t.setLineHeight(Math.round(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, t.getResources().getDisplayMetrics())));
            return t;
        }

        private static int high(View v) {
            v.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            return v.getMeasuredHeight();
        }

        /** It leaves the chat enough room: with very large text, or in a low window, the running line stands instead. */
        boolean fits() {
            return high <= dp(a, a.getResources().getConfiguration().screenHeightDp) / 3;
        }

        /**
         * As the run is now. urgent: what goes on instead of the search (it stops, waits for the user or the model, or
         * tries again), or null; user: it waits for the user; engine: what the engine does, with a model on this phone, or
         * null; pictured: the step the live picture is of, if there is one; seen: that picture can be opened big.
         */
        void say(WebRun r, String urgent, boolean user, EngineUi.Status engine, String ran, Object pictured, boolean seen) {
            spinner.setVisibility(user ? View.GONE : View.VISIBLE);
            mark.setVisibility(user ? View.VISIBLE : View.GONE);
            WebRun.Entry s = r.search;
            // (only pages opened: what it does is in the row under it)
            boolean known = s != null && !s.text.isEmpty();
            set(label, !known ? "" : urgent != null ? urgent : a.getString(s.running ? R.string.web_searching : R.string.web_searched));
            set(words, known ? s.text : urgent != null ? urgent : s != null ? words(a, s) : a.getString(R.string.chat_working));

            WebRun.Page p = r.page;
            Object step = p != null ? p.step : r.step != null ? r.step.message : null;
            Work w = step instanceof Sessions.Msg ? ((Sessions.Msg) step).work : null;
            second.setVisibility(step == null ? View.INVISIBLE : View.VISIBLE);
            boolean picture = step != null && step == pictured;
            place.setVisibility(picture ? View.VISIBLE : View.INVISIBLE);
            tile.setVisibility(picture ? View.INVISIBLE : View.VISIBLE);
            bigger.setVisibility(picture && seen ? View.VISIBLE : View.INVISIBLE);
            if (p != null) {
                String state = p.running ? null : state(a, p);
                set(under, state == null ? a.getString(R.string.hub_tool_web_fetch, site(a, p.site)) : (state.isEmpty() ? "" : state + " · ") + site(a, p.site));
                set(what, p.title != null ? p.title : site(a, WebFound.key(p.url)));
                tiled("p" + p.site, p.site, null, false);
            } else if (step != null) {
                boolean bad = r.step.failed;
                String t = w == null ? "" : WorkUi.time(a, w.ms);
                set(under, r.step.running ? a.getString(R.string.work_now) : bad ? a.getString(R.string.work_failed) : w != null && !w.sub.isEmpty() ? w.sub : t);
                set(what, WorkUi.bare(w == null ? r.step.text.trim() : w.title()));
                tiled("s" + WorkUi.symbol(w) + bad, null, w, bad);
            }

            set(found, engine != null ? engine.line : found(a, r));
            found.setTextColor(engine != null && engine.warm ? WARN : TEXT2);
            set(time, ran);
        }

        private void tiled(String key, String site, Work w, boolean bad) {
            if (key.equals(tiled)) return;
            tiled = key;
            tile.removeAllViews();
            View v = site != null ? tile(a, site) : icon(a, WorkUi.symbol(w), WorkUi.tint(w == null ? Work.OTHER : w.kind, bad)[1], 20);
            int d = dp(a, site != null ? 22 : 20);
            tile.addView(v, new FrameLayout.LayoutParams(d, d, Gravity.CENTER));
        }

        private static void set(TextView t, String s) {
            if (!s.contentEquals(t.getText())) t.setText(s);
            t.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
        }

        /** The list is open: the arrow closes it. */
        void open(boolean on) {
            if (open != null && open == on) return;
            open = on;
            list.setImageResource(on ? R.drawable.ms_expand_more : R.drawable.ms_expand_less);
            list.setContentDescription(a.getString(on ? R.string.web_close_list : R.string.web_open_list));
        }

        void focusList() {
            focus(list);
        }
    }

    /** A screen reader goes on here: what it was on is gone. */
    static void focus(View v) {
        if (v != null) v.post(() -> v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
    }
}
