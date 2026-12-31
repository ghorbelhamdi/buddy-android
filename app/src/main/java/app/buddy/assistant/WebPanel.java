package app.buddy.assistant;

import android.app.Activity;
import android.content.Intent;
import android.text.SpannableStringBuilder;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static app.buddy.assistant.Ui.*;

/**
 * All of a turn's search of the web, over the chat's messages (see WebRun): each search with its whole words and under it
 * the pages it found, those it read and linked by their titles, the others in a line that opens; between them the turn's
 * other steps, as the chat has them. It opens from the running card or from the line under the answer (WebUi), follows
 * the run while it goes on, and stays when it ends. A tap on a page opens it in the user's browser.
 *
 * A title is the page's own word, so the page's real site always stands under it.
 */
final class WebPanel {
    interface Host {
        /** What a step's row asks of the chat. */
        WorkUi.Host rows();

        /** The arrow was tapped. */
        void close();

        /** Says a text was copied. */
        void copied();

        /** The command that runs and its processes. */
        void command();
    }

    /** One entry's place in the list: made again only when what it shows has changed. */
    private static final class Slot {
        String id, state;
        View view;
        WorkUi.Row row;
        WorkUi.Thought thought;
    }

    final LinearLayout view;
    /** The first message of its turn; the whole run, past what the user added meanwhile. */
    final Sessions.Msg first;
    final boolean run;
    private final Activity a;
    private final Sessions.Session ses;
    private final Host host;
    private final TextView head;
    private final LinearLayout list, now;
    private final ScrollView scroll;
    private final List<Slot> slots = new ArrayList<>();
    /** What the user opened: "rest" and "text" of a search, by its place in the turn. */
    private final Set<String> opened = new HashSet<>();
    /** Its steps' rows as the user left them here (the chat's own rows keep theirs). */
    private final Map<Sessions.Msg, Integer> rowState = new java.util.WeakHashMap<>();
    private final WebUi.Kept kept = new WebUi.Kept();
    private CharSequence counts = "";
    private String took = "", headed = "";

    WebPanel(Activity a, Sessions.Session ses, Sessions.Msg first, boolean run, Host host) {
        this.a = a;
        this.ses = ses;
        this.first = first;
        this.run = run;
        this.host = host;
        view = column(a);
        view.setBackground(outlined(a, CARD, 26, OUTLINE, 1));
        view.setClipToOutline(true);
        view.setElevation(dp(a, 8)); // (over the chat's button to its end)
        view.setClickable(true); // (nothing behind it is tapped through it)
        view.setSoundEffectsEnabled(false);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout top = row(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(dp(a, 52));
        top.setPaddingRelative(dp(a, 18), dp(a, 4), dp(a, 4), dp(a, 4));
        head = title(a, "", 15);
        head.setAccessibilityHeading(true);
        top.addView(head, weight1());
        ImageButton close = iconButton(a, R.drawable.ms_expand_more, a.getString(R.string.web_close_list), TEXT2);
        close.setOnClickListener(v -> host.close());
        top.addView(close, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
        view.addView(top, full());
        View rule = new View(a);
        rule.setBackgroundColor(LINE);
        view.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1))));
        list = column(a);
        list.setPaddingRelative(dp(a, 13), dp(a, 10), dp(a, 14), dp(a, 14));
        scroll = new ScrollView(a);
        scroll.addView(list);
        view.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // (the running card opens this list: from here on to a command that hangs, and its Stop)
        now = column(a);
        rule = new View(a);
        rule.setBackgroundColor(LINE);
        now.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1))));
        LinearLayout r = beside(icon(a, R.drawable.ms_terminal, TEXT2, 19), 19, 19, Gravity.CENTER_VERTICAL, text(a, a.getString(R.string.cmd_sheet_title), 14, TEXT));
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(a, 48));
        r.setPaddingRelative(dp(a, 13), 0, dp(a, 14), 0);
        r.setForeground(a.getDrawable(ripple(a, false)));
        r.setOnClickListener(v -> host.command());
        WebUi.button(r);
        now.addView(r, full());
        view.addView(now, full());
    }

    /** Its steps' rows: the chat's own ways, but the messages behind it go on following their end. */
    private final WorkUi.Host rows = new WorkUi.Host() {
        @Override
        public void full(Sessions.Msg m) {
            host.rows().full(m);
        }

        @Override
        public void opened(WorkUi.Row r) {
            host.rows().opened(r);
        }

        @Override
        public void livePicture(Sessions.Msg m) {
            host.rows().livePicture(m);
        }

        @Override
        public void toggled() {
        }

        @Override
        public void liveToggle() {
            host.rows().liveToggle();
        }

        @Override
        public boolean opensLive(Work w) {
            return host.rows().opensLive(w);
        }

        @Override
        public boolean liveShown() {
            return host.rows().liveShown();
        }

        @Override
        public void leaving() {
            host.rows().leaving();
        }

        @Override
        public void words(TextView v, String text) {
            host.rows().words(v, text);
        }
    };

    /** A screen reader begins at its heading. */
    void focus() {
        WebUi.focus(head);
    }

    /** What the user opened in it and how far it is scrolled, for the same panel on a screen made again. */
    ArrayList<String> open() {
        return new ArrayList<>(opened);
    }

    int at() {
        return scroll.getScrollY();
    }

    void restore(List<String> open, int at) {
        if (open != null) opened.addAll(open);
        refresh();
        scroll.post(() -> scroll.scrollTo(0, at));
    }

    /** As the turn is now; false: its messages are no longer in the chat, or nothing in it is on the web any more. */
    boolean refresh() {
        List<Sessions.Msg> turn = WebUi.turn(ses, first, run);
        WebRun r = kept.of(ses, turn);
        if (r == null) return false;
        Map<Object, Integer> place = new IdentityHashMap<>();
        for (int i = 0; i < turn.size(); i++) place.put(turn.get(i), i);
        counts = WebUi.head(a, r);
        took = WebUi.took(a, turn);
        tick();
        for (int i = 0; i < r.entries.size(); i++) {
            WebRun.Entry e = r.entries.get(i);
            Integer at = place.get(e.message);
            String id = e.kind + "@" + at + (e.page == null ? "" : e.page.url);
            Slot s = i < slots.size() ? slots.get(i) : null;
            boolean same = s != null && s.id.equals(id);
            if (same && s.row != null) s.row.sync(false);
            else if (same && s.thought != null) s.thought.sync();
            else {
                String state = state(e, String.valueOf(at));
                if (same && s.state.equals(state)) continue;
                Slot now = make(e, String.valueOf(at), i == 0);
                now.id = id;
                now.state = state;
                if (s != null) {
                    drop(s);
                    slots.set(i, now);
                } else slots.add(now);
                list.addView(now.view, i);
            }
        }
        while (slots.size() > r.entries.size()) drop(slots.remove(slots.size() - 1));
        return true;
    }

    private void drop(Slot s) {
        if (s.row != null) s.row.release();
        list.removeView(s.view);
    }

    /** It goes: its rows hold no pictures. */
    void clear() {
        for (Slot s : slots) if (s.row != null) s.row.release();
    }

    /** Its heading; while the run goes on, with how long by now. */
    void tick() {
        now.setVisibility(ses.running && ses.dev && (run || first.madeAt >= ses.runFrom) ? View.VISIBLE : View.GONE);
        String t = took;
        if (t.isEmpty() && ses.running && first.madeAt >= ses.runFrom) t = WorkUi.time(a, android.os.SystemClock.elapsedRealtime() - ses.runFrom);
        String now = counts + "|" + t;
        if (now.equals(headed)) return;
        headed = now;
        SpannableStringBuilder b = new SpannableStringBuilder(counts);
        if (!t.isEmpty()) {
            int from = b.append("  ").length();
            b.append(t);
            b.setSpan(new AbsoluteSizeSpan(sp(12)), from, b.length(), 0);
            b.setSpan(new ForegroundColorSpan(MUTED), from, b.length(), 0);
            b.setSpan(new android.text.style.TypefaceSpan(sans(a, 400)), from, b.length(), 0);
        }
        head.setText(b);
    }

    private int sp(int n) {
        return Math.round(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, n, a.getResources().getDisplayMetrics()));
    }

    // ------------------------------------------------------------------ an entry

    /** All an entry shows, in a string. */
    private String state(WebRun.Entry e, String at) {
        StringBuilder b = new StringBuilder().append(e.text).append('|').append(e.ms).append(e.running).append(e.failed).append(e.unfinished).append(e.error).append(e.n)
                .append(opened.contains("rest" + at)).append(opened.contains("text" + at));
        for (WebRun.Page p : e.pages) state(b, p);
        if (e.page != null) state(b, e.page);
        return b.toString();
    }

    private void state(StringBuilder b, WebRun.Page p) {
        b.append('\n').append(p.url).append('|').append(p.title).append('|').append(p.ms).append(p.read).append(p.running).append(p.failed).append(p.unfinished).append(p.linked)
                .append(p.error).append(p.shot).append(there(p)).append(!p.shot.isEmpty() && Work.pictureFile(p.shot) != null);
    }

    private Slot make(WebRun.Entry e, String at, boolean first) {
        Slot s = new Slot();
        switch (e.kind) {
            case WebRun.SEARCH:
                s.view = search(e, at, first);
                break;
            case WebRun.PAGE: {
                LinearLayout l = column(a);
                l.setPaddingRelative(0, first ? 0 : dp(a, 6), 0, 0);
                l.addView(page(e.page), full());
                s.view = l;
                break;
            }
            case WebRun.THOUGHT: {
                s.thought = new WorkUi.Thought(a, (Sessions.Msg) e.message, host::copied);
                LinearLayout l = column(a);
                l.setPaddingRelative(dp(a, 34), 0, 0, 0);
                l.addView(s.thought.view, full());
                s.view = l;
                break;
            }
            case WebRun.SAID: {
                TextView t = text(a, "", 14, TEXT2);
                t.setText(markdown(e.text, null));
                t.setLineSpacing(0, 1.15f);
                t.setPaddingRelative(dp(a, 42), dp(a, 8), 0, dp(a, 8));
                if (!Turns.folds((Sessions.Msg) e.message)) { // (it is in the chat too, whole: it stays there)
                    t.setMaxLines(6);
                    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }
                s.view = t;
                break;
            }
            default:
                s.row = new WorkUi.Row(a, (Sessions.Msg) e.message, rows, rowState);
                s.view = s.row.view;
        }
        return s;
    }

    /** The column for marks and pictures, 32 dp wide, and what stands beside it. */
    private LinearLayout beside(View mark, int wide, int high, int gravity, View what) {
        LinearLayout r = row(a);
        r.setGravity(Gravity.TOP);
        FrameLayout left = new FrameLayout(a);
        left.addView(mark, new FrameLayout.LayoutParams(dp(a, wide), dp(a, high), gravity | Gravity.CENTER_HORIZONTAL));
        r.addView(left, new LinearLayout.LayoutParams(dp(a, 32), LinearLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams p = weight1();
        p.setMarginStart(dp(a, 10));
        r.addView(what, p);
        return r;
    }

    private View search(WebRun.Entry e, String at, boolean first) {
        LinearLayout l = column(a);
        l.setPaddingRelative(0, first ? 0 : dp(a, 12), 0, 0);
        LinearLayout words = row(a);
        words.setGravity(Gravity.TOP);
        TextView t = title(a, WebUi.words(a, e), 14);
        t.setLineSpacing(0, 1.1f);
        words.addView(t, weight1());
        String took = e.running ? "" : WorkUi.time(a, e.ms);
        if (!took.isEmpty()) {
            TextView s = text(a, took, 12, MUTED);
            LinearLayout.LayoutParams p = wrap();
            p.setMarginStart(dp(a, 10));
            p.topMargin = dp(a, 2);
            words.addView(s, p);
        }
        View mark = e.running ? spinner(a, 18) : icon(a, R.drawable.ms_search, e.failed ? ERR : TEXT2, 19);
        LinearLayout r = beside(mark, 19, 19, Gravity.TOP, words);
        r.setPaddingRelative(0, dp(a, 4), 0, dp(a, 4));
        l.addView(r, full());
        if (e.failed) {
            String why = WebUi.error(e.error, e.message);
            l.addView(note(why.isEmpty() ? a.getString(R.string.work_failed) : why, ERR), full());
            return l;
        }
        if (e.unfinished) {
            l.addView(note(a.getString(R.string.work_unfinished), MUTED), full());
            return l;
        }
        List<WebRun.Page> rest = WebRun.folded(e.pages);
        for (WebRun.Page p : e.pages) if (!rest.contains(p)) l.addView(page(p), full());
        if (!rest.isEmpty()) fold(l, "rest" + at, WebUi.rest(a, rest), () -> {
            LinearLayout more = column(a);
            for (WebRun.Page p : rest) more.addView(page(p), full());
            return more;
        });
        // (0: its agent said there are none; without a list nothing is said about it)
        if (e.n == 0) l.addView(note(a.getString(R.string.work_found_none), MUTED), full());
        else if (e.n > 0 && e.pages.isEmpty()) // (all known from the searches before, or an old one whose pages went)
            l.addView(note(a.getResources().getQuantityString(R.plurals.web_found_pages, e.n, e.n), MUTED), full());
        else if (e.n < 0 && !e.running && e.pages.isEmpty()) {
            Work w = ((Sessions.Msg) e.message).work;
            String said = w == null ? "" : w.readable();
            if (!said.isEmpty()) fold(l, "text" + at, a.getString(R.string.work_came_back), () -> told(said));
        }
        return l;
    }

    private View note(String s, int ink) {
        TextView t = text(a, s, 13, ink);
        t.setTextIsSelectable(true);
        t.setPaddingRelative(dp(a, 42), dp(a, 2), 0, dp(a, 8));
        return t;
    }

    /** What an agent got back from a search in words of its own, not as a list. */
    private View told(String s) {
        TextView t = text(a, "", 13, 0xFFC9C3B9);
        t.setText(s.startsWith("{") || s.startsWith("[") ? s : WorkView.onDark(markdown(s, null)));
        t.setLinkTextColor(0xFF8AB4F8);
        t.setLineSpacing(0, 1.15f);
        t.setTextIsSelectable(true);
        t.setPadding(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));
        t.setBackground(rounded(a, 0xFF0B0A09, 12)); // (dark in both themes, as a step's details are)
        LinearLayout l = column(a);
        l.setPaddingRelative(dp(a, 42), 0, 0, dp(a, 8));
        l.addView(t, full());
        return l;
    }

    /** A line that opens what is under it, and closes it. */
    private void fold(LinearLayout into, String key, String words, java.util.function.Supplier<View> what) {
        ImageView arrow = icon(a, R.drawable.ms_expand_more, MUTED, 18);
        TextView t = text(a, words, 12, MUTED);
        LinearLayout r = beside(arrow, 18, 18, Gravity.CENTER_VERTICAL, t);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(a, 44));
        r.setForeground(a.getDrawable(ripple(a, false)));
        r.setContentDescription(words);
        WebUi.button(r);
        into.addView(r, full());
        FrameLayout box = new FrameLayout(a);
        into.addView(box, full());
        Runnable paint = () -> {
            boolean on = opened.contains(key);
            arrow.setImageResource(on ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
            r.setStateDescription(a.getString(on ? R.string.work_details_open : R.string.work_details_closed));
            box.removeAllViews();
            if (on) box.addView(what.get());
        };
        r.setOnClickListener(v -> {
            if (!opened.remove(key)) opened.add(key);
            paint.run();
            sameNow(into);
        });
        paint.run();
    }

    /** The entry shows what the user opened in it already: not made again at the next refresh, its row keeps the focus. */
    private void sameNow(View of) {
        for (Slot s : slots) if (s.view == of) {
            List<Sessions.Msg> turn = WebUi.turn(ses, first, run);
            WebRun r = kept.of(ses, turn);
            int i = slots.indexOf(s);
            if (r != null && i < r.entries.size()) s.state = state(r.entries.get(i), s.id.substring(s.id.indexOf('@') + 1));
        }
    }

    // ------------------------------------------------------------------ a page

    /** Its tab in the background browser is still on it: it can be seen there, whole and live. */
    private boolean there(WebRun.Page p) {
        Work w = p.step == null ? null : ((Sessions.Msg) p.step).work;
        if (w == null || !w.tool.startsWith("browser_")) return false;
        String key = Browser.key(ses.id);
        String[] on = Browser.hasTab(key) ? Browser.page(key) : null;
        return on != null && WebFound.key(on[0]).equals(WebFound.key(p.url));
    }

    /**
     * A page found or opened: its title (whole when it was opened, else in a line), and under it its real site, whether it
     * was read and for how long. Its picture is the background browser's; any other page has its site's letter.
     */
    private View page(WebRun.Page p) {
        boolean large = p.step != null;
        LinearLayout words = column(a);
        TextView t = text(a, p.title != null ? p.title : WebUi.site(a, p.site), large ? 14 : 13, large ? TEXT : TEXT2);
        if (large) t.setLineSpacing(0, 1.1f);
        else single(t);
        words.addView(t, full());
        CharSequence about = WebUi.about(a, p);
        if (about.length() > 0) {
            TextView s = text(a, "", 12, MUTED);
            s.setText(about);
            s.setFontFeatureSettings("tnum");
            words.addView(s, full());
        }
        String why = p.failed ? WebUi.error(p.error, p.step) : "";
        if (!why.isEmpty()) words.addView(text(a, why, 13, ERR), full());

        File shot = p.shot.isEmpty() ? null : Work.pictureFile(p.shot);
        LinearLayout r;
        if (shot != null) {
            ImageView i = new WorkView.Top(a);
            i.setBackground(rounded(a, CARD2, 5));
            i.setForeground(outlined(a, 0x00000000, 5, OUTLINE, 1));
            i.setClipToOutline(true);
            i.setTag(R.id.thumb_of, shot.getPath() + "@" + dp(a, 32));
            WorkView.loadThumb(shot, i, dp(a, 32), dp(a, 50));
            r = beside(i, 32, 50, Gravity.TOP, words);
            r.setMinimumHeight(dp(a, 60));
            View left = r.getChildAt(0); // (a tap on the picture shows it big; the rest of the row opens the page)
            left.setOnClickListener(v -> PictureActivity.openStep(a, p.shot, shot.getName()));
            left.setContentDescription(a.getString(R.string.work_see_big));
            WebUi.button(left);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) left.getLayoutParams(); // (wide enough for a finger)
            lp.width = dp(a, 44);
            ((FrameLayout.LayoutParams) i.getLayoutParams()).gravity = Gravity.TOP | Gravity.START;
            ((LinearLayout.LayoutParams) words.getLayoutParams()).setMarginStart(-dp(a, 2));
        } else {
            r = beside(WebUi.tile(a, p.site), 22, 22, large ? Gravity.TOP : Gravity.CENTER_VERTICAL, words);
            r.setMinimumHeight(dp(a, 44));
            if (!large) r.setGravity(Gravity.CENTER_VERTICAL);
        }
        r.setPaddingRelative(0, dp(a, 5), 0, dp(a, 5));
        if (there(p)) {
            ImageButton big = iconButton(a, R.drawable.ms_open_in_full, a.getString(R.string.browser_full_screen), TEXT2);
            big.setOnClickListener(v -> a.startActivity(new Intent(a, BrowserActivity.class).putExtra("key", Browser.key(ses.id))));
            r.addView(big, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
        }
        if (WebFound.site(p.url) != null) { // (http and https only)
            r.setForeground(a.getDrawable(ripple(a, false)));
            r.setOnClickListener(v -> openLink(a, p.url));
            WebUi.button(r);
        }
        return r;
    }
}
