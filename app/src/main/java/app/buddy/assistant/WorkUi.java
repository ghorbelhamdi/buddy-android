package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static app.buddy.assistant.Ui.*;

/** An agent's steps in the chat (see Work): a row each while it works, and the card they fold into once it is done. */
final class WorkUi {
    private static final int[][] TINT = { // {its tile, its mark}, by kind: WEB, SEARCH, EDIT, RUN, PHONE, READ, OTHER
            {0xFF16333A, 0xFF8FDCE2}, {0xFF2B2540, 0xFFCDBBFF}, {0xFF3A2D12, 0xFFF0CF78}, {0xFF1B2B4A, 0xFF94BCFF},
            {0xFF3A2434, 0xFFF0A8D4}, {0xFF2B2540, 0xFFCDBBFF}, {0xFF2A2724, 0xFFC9C3B9}};
    private static final int[][] TINT_LIGHT = {
            {0xFFD8EEF0, 0xFF12616A}, {0xFFE9E2FB, 0xFF5A3FA8}, {0xFFF8E9C4, 0xFF7A5600}, {0xFFDDE8FB, 0xFF1F55A8},
            {0xFFF9DFEE, 0xFF97316D}, {0xFFE9E2FB, 0xFF5A3FA8}, {0xFFE9E5DE, 0xFF57524B}};

    private WorkUi() {
    }

    static int[] tint(int kind, boolean failed) {
        if (failed) return DARK ? new int[]{0xFF40221F, 0xFFF5A89B} : new int[]{0xFFFADFDB, 0xFFA33A2A};
        int[][] t = DARK ? TINT : TINT_LIGHT;
        return t[Math.max(0, Math.min(kind, t.length - 1))];
    }

    private static int good() {
        return DARK ? 0xFF7DD3A3 : 0xFF1F7A45;
    }

    static int symbol(Work w) {
        return symbol(w == null ? Work.OTHER : w.kind);
    }

    static int symbol(int kind) {
        switch (kind) {
            case Work.WEB: return R.drawable.ms_public;
            case Work.SEARCH: return R.drawable.ms_search;
            case Work.EDIT: return R.drawable.ms_edit;
            case Work.RUN: return R.drawable.ms_terminal;
            case Work.PHONE: return R.drawable.ms_smartphone;
            case Work.READ: return R.drawable.ms_description;
            default: return R.drawable.ms_build_circle;
        }
    }

    /** "4 s", "1 min 20 s"; "" under a second or when it isn't known. */
    static String time(Context c, long ms) {
        long s = Math.round(ms / 1000.0);
        if (ms < 0 || s < 1) return "";
        return s < 60 ? c.getString(R.string.work_secs, (int) s) : s < 3600 ? c.getString(R.string.work_mins, (int) (s / 60), (int) (s % 60))
                : c.getString(R.string.work_hours, (int) (s / 3600), (int) (s % 3600 / 60));
    }

    /** The colour of what came of a step: red when it failed, green for a command that says it went well. */
    private static int ink(Work w) {
        if (w.failed) return tint(0, true)[1];
        return w.kind == Work.RUN && WorkText.tone(w.sub) > 0 ? good() : MUTED;
    }

    // ------------------------------------------------------------------ a row

    /** What a step's row asks of the chat around it. */
    interface Host {
        /** The step on the whole screen (its live picture there, if it has one). */
        void full(Sessions.Msg m);

        /** A row opened or closed. */
        void opened(Row r);

        /**
         * A tap on the live picture of this step: the page in the browser to use, or the app on the hidden screen with
         * Show on my screen.
         */
        void livePicture(Sessions.Msg m);

        /** The user opened, closed or grew a row: the chat keeps it where it is (it doesn't follow the end). */
        void toggled();

        /** A tap on the running step's row: the run's live panel (Live) shows or goes. */
        void liveToggle();

        /** A tap on the running step's row does something. (In the chat not for one whose picture is in the running card.) */
        default boolean opensLive(Work w) {
            return true;
        }

        /** The run's live panel shows (the running step's row says it is open). */
        boolean liveShown();

        /** Something opens over the chat now (a step's picture in the viewer). */
        default void leaving() {
        }

        /** Words in a step's details: selectable, or copied on a long press where text can't be selected. */
        default void words(TextView v, String text) {
            v.setTextIsSelectable(true);
        }
    }

    /** A step's words without the mark an answer to it starts with ("✓ ", "✗ ", "✎ "): its row has its own. */
    static String bare(String s) {
        return s.startsWith("✓ ") || s.startsWith("✗ ") || s.startsWith("✎ ") ? s.substring(2) : s;
    }

    /** The run's running step: the last of its steps still open (its text shows live under it, see Live). */
    static boolean live(Sessions.Session ses, Sessions.Msg m) {
        if (!ses.running || m.work == null || !m.work.running) return false;
        java.util.List<Work> open = ses.open;
        return !open.isEmpty() && open.get(open.size() - 1) == m.work;
    }

    /**
     * Each step's row as the user left it, by its message: rows are made again when the chat is drawn again (a turned
     * phone, the chat redrawn), and keep it so. Flags: opened, expanded, closed by the user, opened by itself, touched.
     */
    private static final java.util.Map<Sessions.Msg, Integer> STATE = new java.util.WeakHashMap<>();
    private static final int OPENED = 1, EXPANDED = 2, SHUT = 4, AUTO = 8, KEPT = 16;

    /** A step's panel, folded: about eight lines of text, a picture's height. */
    private static final int TEXT_DP = 196, PICTURE_DP = 236;
    /** A finished step's small picture: the whole screen, fitted in this. */
    private static final int THUMB_WIDE = 44, THUMB_HIGH = 40;

    /** Same finished step as the user sees it. A series of missed taps can alternate element numbers. */
    static boolean same(Sessions.Msg a, Sessions.Msg b) {
        Work x = a.work, y = b.work;
        if (x == null || y == null || x.running || y.running || x.kind != y.kind || !x.tool.equals(y.tool)
                || !x.title().equals(y.title()) || (x.failed || a.notDone) != (y.failed || b.notDone)) return false;
        if ((x.failed || a.notDone) && x.buddysPhone() && "tap".equals(x.tool)) return true;
        return a.text.equals(b.text) && x.sub.equals(y.sub) && x.file.equals(y.file);
    }

    /** A tap shows the individual rows, each with its own result, timing and picture. */
    static final class Repeats {
        final LinearLayout view;
        private final TextView label;
        private final ImageView arrow;
        private final Sessions.Msg first;
        private String drawn = "";
        boolean open;

        Repeats(Context c, Sessions.Msg first, Runnable changed) {
            this.first = first;
            view = row(c);
            view.setMinimumHeight(dp(c, 44));
            view.setPaddingRelative(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
            view.addView(icon(c, symbol(first.work), tint(first.work.kind, first.work.failed || first.notDone)[1], 18));
            label = text(c, "", 14, TEXT);
            label.setPaddingRelative(dp(c, 12), 0, dp(c, 8), 0);
            view.addView(label, weight1());
            arrow = icon(c, R.drawable.ms_expand_more, MUTED, 18);
            view.addView(arrow);
            view.setBackgroundResource(ripple(c, false));
            view.setOnClickListener(v -> {
                open = !open;
                changed.run();
            });
        }

        void sync(int count) {
            Context c = view.getContext();
            Work w = first.work;
            view.setVisibility(View.VISIBLE);
            String key = count + "|" + w.version + "|" + open;
            if (drawn.equals(key)) return;
            drawn = key;
            label.setText(repeat(c, first, count));
            view.setContentDescription(label.getText());
            arrow.setImageResource(open ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
            view.setStateDescription(c.getString(open ? R.string.work_details_open : R.string.work_details_closed));
        }
    }

    /**
     * One step in the stream, in a line: its mark, what it did and what came of it, a small picture, how long. A tap
     * opens what it worked on under it (WorkView: the code written, a command and its output, a change, a folder, a
     * file read, the phone or the page as a picture), in a box of about eight lines with "All N lines" to see the
     * rest there and a button for the whole screen; a step with nothing of that kind opens what it asked, what came
     * back and how long it took. The running step shows its text as it comes (Live); its screen or page is in the
     * running card over the message box (LiveCard). Several may be open at once.
     */
    static final class Row {
        final Sessions.Msg msg;
        /** The step: its line, and under it its panel or its details, while open. */
        final LinearLayout view;
        final LinearLayout line;
        private final Context c;
        private final Host host;
        /** Where its state is kept as the user left it (see STATE). */
        private final java.util.Map<Sessions.Msg, Integer> state;
        private final FrameLayout tile;
        private final TextView title, sub, time;
        private final ImageView thumb, arrow;
        private final LinearLayout more, panel, foot;
        private final Box box;
        private final TextView footText;
        private WorkView work;
        /** auto: it opened by itself (the running step); kept: the user opened, closed or grew it since. */
        private boolean opened, expanded, shut, auto, kept, live;
        private String drawn = "", thumbOf = "";
        /** It ran while this row showed it; when it ended: its picture comes a moment later, and has its room until then. */
        private boolean ran;
        private long endedAt;
        private static final long PICTURE_WAIT_MS = 3000;

        Row(Context c, Sessions.Msg msg, Host host) {
            this(c, msg, host, STATE);
        }

        Row(Context c, Sessions.Msg msg, Host host, java.util.Map<Sessions.Msg, Integer> state) {
            this.c = c;
            this.msg = msg;
            this.host = host;
            this.state = state == null ? STATE : state;
            view = column(c);
            line = row(c);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(c, 44));
            line.setPaddingRelative(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
            view.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            tile = new FrameLayout(c);
            line.addView(tile, new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)));
            LinearLayout words = column(c);
            words.setPaddingRelative(dp(c, 10), 0, dp(c, 8), 0);
            title = text(c, "", 14, TEXT);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            words.addView(title);
            sub = text(c, "", 13, MUTED); // (only for a step that failed: why, under it)
            words.addView(sub);
            line.addView(words, weight1());
            // (the phone or the page after it, small)
            thumb = new WorkView.Fit(c, THUMB_WIDE, THUMB_HIGH);
            thumb.setBackground(rounded(c, CARD2, 5));
            thumb.setForeground(outlined(c, 0x00000000, 5, OUTLINE, 1));
            thumb.setClipToOutline(true);
            thumb.setVisibility(View.GONE);
            LinearLayout.LayoutParams tp = wrap();
            tp.setMarginEnd(dp(c, 8));
            line.addView(thumb, tp);
            time = text(c, "", 12, MUTED);
            line.addView(time);
            arrow = icon(c, R.drawable.ms_expand_more, MUTED, 18);
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(c, 18), dp(c, 18));
            ap.setMarginStart(dp(c, 6));
            arrow.setVisibility(View.GONE);
            line.addView(arrow, ap);
            more = column(c);
            more.setPaddingRelative(dp(c, 40), dp(c, 2), dp(c, 12), dp(c, 12));
            more.setVisibility(View.GONE);
            view.addView(more, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            // its work, in a dark box under its line, and under that what more there is
            panel = column(c);
            panel.setBackground(rounded(c, 0xFF0B0A09, 12));
            panel.setClipToOutline(true);
            box = new Box(c);
            panel.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            foot = row(c);
            foot.setGravity(Gravity.CENTER_VERTICAL);
            foot.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                    new android.graphics.drawable.ColorDrawable(0xFF22201E), new android.graphics.drawable.ColorDrawable(0xFF0B0A09)}) {{
                setLayerInset(1, 0, Math.max(1, dp(c, 1)), 0, 0);
            }});
            footText = single(text(c, "", 13, 0xFF8AB4F8));
            footText.setGravity(Gravity.CENTER_VERTICAL);
            footText.setPaddingRelative(dp(c, 12), 0, dp(c, 12), 0);
            footText.setMinHeight(dp(c, 44));
            footText.setBackgroundResource(ripple(c, false));
            footText.setOnClickListener(v -> footTap());
            foot.addView(footText, weight1());
            android.widget.ImageButton big = iconButton(c, R.drawable.ms_open_in_full, c.getString(R.string.work_full_screen), 0xFFC9C3B9);
            big.setOnClickListener(v -> host.full(msg));
            foot.addView(big, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 44)));
            panel.addView(foot, full());
            panel.setVisibility(View.GONE);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pp.setMarginStart(dp(c, 38));
            pp.setMarginEnd(dp(c, 10));
            pp.bottomMargin = dp(c, 10);
            view.addView(panel, pp);
            Integer was = this.state.get(msg); // (the field: the parameter may be null)
            if (was != null) {
                opened = (was & OPENED) != 0;
                expanded = (was & EXPANDED) != 0;
                shut = (was & SHUT) != 0;
                auto = (was & AUTO) != 0;
                kept = (was & KEPT) != 0;
            }
            line.setOnClickListener(v -> {
                host.toggled();
                if (live) { // (its work is in the run's live panel, under it: that shows or goes)
                    host.liveToggle();
                    drawn = "";
                    sync(true);
                    return;
                }
                opened = !opened;
                kept = true;
                if (!opened) {
                    shut = true; // (the running step, closed by the user, stays closed)
                    expanded = false;
                    drop();
                }
                drawn = "";
                sync(live);
                host.opened(this);
            });
            line.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo i) {
                    super.onInitializeAccessibilityNodeInfo(v, i);
                    if (v.isClickable()) i.setClassName(android.widget.Button.class.getName());
                }
            });
            sync(false);
        }

        boolean opened() {
            return opened;
        }

        /** The step's picture comes live while it runs: the phone's hidden screen, or the page in the browser. */
        static boolean livePicture(Work w) {
            return onScreen(w) && w.running;
        }

        /** A step on the phone's screen or on a page in the browser. */
        static boolean onScreen(Work w) {
            return w != null && (w.kind == Work.PHONE || w.kind == Work.WEB && w.tool.startsWith("browser_"));
        }

        /** Something of it for the panel: what WorkView draws, or its live picture while it runs. */
        private static boolean visual(Work w) {
            return WorkView.has(w) || livePicture(w);
        }

        /** Words of an older step without details that its line cuts (it shows six lines): a tap shows them all. */
        private static boolean longWords(String s) {
            return s.length() > 300 || s.split("\n", 8).length > 6;
        }

        /** A tap on it shows something: its panel, or in words what it asked and got (while it runs: what a member was told). */
        static boolean opens(Sessions.Msg m) {
            Work w = m.work;
            if (w == null) return longWords(m.text.trim());
            return visual(w) || !w.running || w.has("message");
        }

        /** Its kept picture, finished (a tap shows it in the picture viewer). */
        private static java.io.File picture(Work w) {
            if (w == null || w.running) return null;
            if (w.kind == Work.PHONE || w.kind == Work.OTHER || w.kind == Work.WEB && (w.tool.startsWith("browser_") || w.pictureFile() != null)) {
                return w.pictureFile();
            }
            return null;
        }

        private void footTap() {
            Work w = msg.work;
            if (w != null && w.running) {
                host.full(msg);
                return;
            }
            host.toggled();
            expanded = !expanded;
            kept = true;
            drawn = "";
            sync(live);
        }

        /** Its panel's pictures and text go (closed, or its run folded): made again when it opens. */
        private void drop() {
            boolean had = work != null;
            if (work != null) work.clear();
            box.removeAllViews();
            work = null;
            if (had) host.opened(this);
        }

        private void save() {
            state.put(msg, (opened ? OPENED : 0) | (expanded ? EXPANDED : 0) | (shut ? SHUT : 0) | (auto ? AUTO : 0) | (kept ? KEPT : 0));
        }

        /** What it asked and what came back, in a few lines under it. */
        private void details(Work w, String shown) {
            more.removeAllViews();
            if (w != null && w.buddysPhone()) { // (its answer was the agent's: a short line instead, and how long)
                TextView v = text(c, w.noPicture(), 13, w.failed || msg.notDone ? tint(0, true)[1] : MUTED);
                more.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                String took = time(c, w.ms);
                if (!took.isEmpty()) pair(R.string.work_took, took, TEXT);
                return;
            }
            if (w == null) return; // (its line shows all its words while it is open)
            if (w.has("message")) { // (told to a member of the team, whose answer is in the chat under its name)
                whole(w.detail("message"));
                String why = w.untold();
                if (!why.isEmpty()) pair(R.string.work_came_back, why, tint(0, true)[1]);
                String took = w.running ? "" : time(c, w.ms);
                if (!took.isEmpty()) pair(R.string.work_took, took, TEXT);
                return;
            }
            String asked = bare(msg.text.trim());
            if (!asked.equals(shown)) pair(R.string.work_asked, asked, TEXT);
            else if (cut()) whole(asked);
            String back = w == null ? "" : w.detail("out").trim();
            String[] lines = back.split("\n", -1);
            if (lines.length > 12) back = String.join("\n", java.util.Arrays.copyOf(lines, 12)) + "\n…";
            boolean failed = msg.notDone || w != null && w.failed;
            // (Buddy's own word to the agent that it was done, "Shown.", "Pressed.", is nothing for the user)
            boolean nod = w != null && w.buddys() && !failed && back.matches("[\\p{L} ]{1,24}\\.?");
            if (!nod) pair(R.string.work_came_back, back.isEmpty() ? c.getString(R.string.work_nothing_back) : back,
                    failed ? tint(0, true)[1] : back.isEmpty() ? MUTED : TEXT);
            String took = w == null ? "" : time(c, w.ms);
            if (!took.isEmpty()) pair(R.string.work_took, took, TEXT);
        }

        /** Its line doesn't show all of its words. */
        private boolean cut() {
            android.text.Layout l = title.getLayout();
            return l == null ? title.getText().length() > 40 : l.getLineCount() > 0 && l.getEllipsisCount(l.getLineCount() - 1) > 0;
        }

        /** Its words in full, above what came back. */
        private void whole(String s) {
            TextView v = text(c, s, 14, TEXT);
            host.words(v, s);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            more.addView(v, p);
        }

        private void pair(int label, String value, int ink) {
            LinearLayout r = row(c);
            TextView l = text(c, c.getString(label), 13, MUTED);
            r.addView(l, new LinearLayout.LayoutParams(dp(c, 88), LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView v = text(c, value, 13, ink);
            host.words(v, value);
            r.addView(v, weight1());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (more.getChildCount() > 0) p.topMargin = dp(c, 6);
            more.addView(r, p);
        }

        /** Its run is folded: closed, and no pictures held (sync brings the thumbnail back when it opens). */
        void release() {
            if (opened) {
                opened = expanded = false;
                drop();
                save();
            }
            thumb.setImageDrawable(null);
            thumb.setTag(R.id.thumb_of, null);
            thumbOf = "";
            drawn = "";
        }

        /** How many lines the panel's text has (for "All N lines"), or 0 when it isn't lines. */
        private static int lines(Work w) {
            // (a page's words on paper are read on the whole screen: in its panel they scroll)
            String s = w.kind == Work.RUN || w.kind == Work.READ || w.kind == Work.SEARCH || w.kind == Work.OTHER
                    || w.kind == Work.PHONE ? w.detail("out") : "";
            if (s.isEmpty()) return 0;
            String t = s.replaceAll("\\s+$", "");
            int n = 1;
            for (int i = 0; i < t.length(); i++) if (t.charAt(i) == '\n') n++;
            return n + (w.kind == Work.RUN && w.has("cmd") ? 1 : 0);
        }

        /** As its step is now; live: it is the run's running step (it opens by itself, once). */
        void sync(boolean running) {
            Work w = msg.work;
            // (one with nothing for the live panel, a member told something, opens its own details meanwhile)
            boolean live = running && visual(w);
            this.live = live;
            boolean failed = msg.notDone || w != null && w.failed, now = w != null && w.running;
            // (its screen or page is in the running card: nothing to open here until it is over)
            boolean still = livePicture(w) && !host.opensLive(w);
            // (the running step has no panel of its own: the run's one live panel is under it, see Live)
            if (live && opened && !kept) opened = false;
            String key = (w == null ? 0 : w.version) + "|" + failed + now + opened + expanded + live + (live && host.liveShown());
            if (key.equals(drawn)) return;
            drawn = key;
            save();
            int[] t = tint(w == null ? Work.OTHER : w.kind, failed);
            tile.removeAllViews();
            tile.addView(icon(c, symbol(w), t[1], 18), new FrameLayout.LayoutParams(dp(c, 18), dp(c, 18), Gravity.CENTER));
            String s = bare(w == null ? msg.text.trim() : w.title());
            String under = w == null ? "" : w.sub;
            if (now) {
                under = w.draft && w.added > 0 ? c.getResources().getQuantityString(R.plurals.work_lines, w.added, w.added)
                        : c.getString(R.string.work_now);
            } else if (failed && (under.isEmpty() || opened && w != null && w.buddysPhone())) {
                // In an open phone step the reason is in its details, even if it has a picture.
                under = c.getString(R.string.work_failed);
            }
            // what came of it on the same line, quieter; why it failed under it, in full
            boolean below = failed && !under.isEmpty();
            android.text.SpannableStringBuilder said = new android.text.SpannableStringBuilder(s);
            if (!under.isEmpty() && !below) {
                int from = said.length();
                said.append(" · ").append(under);
                said.setSpan(new android.text.style.ForegroundColorSpan(now ? ACCENT_TEXT : ink(w)), from, said.length(), 0);
            }
            title.setText(said);
            title.setMaxLines(w != null ? 1 : opened || !longWords(s) ? Integer.MAX_VALUE : 6);
            sub.setText(below ? under : "");
            sub.setMaxLines(opened ? Integer.MAX_VALUE : 3);
            sub.setVisibility(below ? View.VISIBLE : View.GONE);
            sub.setTextColor(tint(0, true)[1]);
            time.setText(now || w == null ? "" : time(c, w.ms));
            java.io.File f = w == null || w.shot.isEmpty() ? null : w.pictureFile();
            if (now) {
                ran = true;
            } else if (ran) {
                ran = false;
                if (f == null && onScreen(w) && !failed) {
                    endedAt = android.os.SystemClock.uptimeMillis();
                    view.postDelayed(() -> { // (none came: its room goes)
                        drawn = ""; // (out of sight now: painted again when the chat is back)
                        if (view.isShown()) sync(this.live);
                    }, PICTURE_WAIT_MS);
                }
            }
            boolean waits = f == null && endedAt > 0 && android.os.SystemClock.uptimeMillis() - endedAt < PICTURE_WAIT_MS;
            // (as high from the start as with its picture)
            line.setMinimumHeight(dp(c, f != null || onScreen(w) ? THUMB_HIGH + 8 : 44));
            String of = f == null ? "" : f.getPath();
            if (!of.equals(thumbOf)) {
                thumbOf = of;
                thumb.setImageDrawable(null);
                int tw = dp(c, THUMB_WIDE);
                thumb.setTag(R.id.thumb_of, f == null ? null : f.getPath() + "@" + tw); // (a late one for another step isn't shown)
                if (f != null) WorkView.loadThumb(f, thumb, tw, dp(c, THUMB_HIGH));
            }
            boolean visual = visual(w);
            thumb.setVisibility(opened && visual ? View.GONE : f != null ? View.VISIBLE : waits ? View.INVISIBLE : View.GONE);
            boolean opens = !still && opens(msg), open = opened && opens;
            arrow.setVisibility(opens ? View.VISIBLE : View.INVISIBLE);
            boolean shows = live ? host.liveShown() : opened;
            arrow.setImageResource(shows ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
            // open: its work in the panel; with nothing of that kind, what it asked and got (not while it runs)
            boolean showPanel = opened && visual && !live && !still, showMore = open && w != null && !visual && !live;
            if (showPanel && failed && w.buddysPhone()) showMore = true; // show the reason with the picture too
            if (showPanel) paintPanel(w);
            else if (work != null) drop();
            panel.setVisibility(showPanel ? View.VISIBLE : View.GONE);
            if (showMore) details(w, s);
            more.setVisibility(showMore ? View.VISIBLE : View.GONE);
            view.setBackground(open ? rounded(c, CARD, 14) : null);
            line.setForeground(opens ? c.getDrawable(ripple(c, false)) : null);
            line.setClickable(opens);
            line.setContentDescription(s + (under.isEmpty() ? "" : ", " + under));
            line.setStateDescription(!opens ? null : c.getString((live ? host.liveShown() : opened) ? R.string.work_details_open : R.string.work_details_closed));
        }

        /** The panel as the step is now: its work view (made when it opens), sized, and its footer. */
        private void paintPanel(Work w) {
            boolean pic = livePicture(w) || picture(w) != null;
            if (work == null) {
                work = new WorkView(c, false);
                // (finished: from its start; running: its end as it comes, and it stays so when it ends: no jump)
                work.tapped = !w.running;
                box.removeAllViews();
                box.addView(work);
                work.setOnClickListener(v -> {
                    java.io.File f = picture(msg.work);
                    if (livePicture(msg.work)) host.livePicture(msg);
                    else if (f != null) {
                        host.leaving();
                        PictureActivity.openStep(c, msg.work.shot, f.getName());
                    } else host.full(msg);
                });
                work.setContentDescription(c.getString(pic ? R.string.work_see_big : R.string.work_full_screen));
            }
            // (a picture whole, on its own; text in the dark box, as wide as the row)
            work.whole(pic ? 1000 : 0, pic ? PICTURE_DP : 0, pic ? 14 : 0);
            work.setLayoutParams(new FrameLayout.LayoutParams(pic ? FrameLayout.LayoutParams.WRAP_CONTENT : FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT));
            panel.setBackground(pic ? null : rounded(c, 0xFF0B0A09, 12));
            work.all = expanded;
            if (!livePicture(w) && WorkView.has(w)) work.show(w);
            box.max = pic ? 0 : expanded ? -1 : dp(c, TEXT_DP);
            box.requestLayout();
            int n = lines(w);
            String label = w.running ? c.getString(R.string.work_follow_full)
                    : w.kind == Work.EDIT ? c.getString(expanded ? R.string.work_less : R.string.work_whole_change)
                    : n > 8 ? (expanded ? c.getString(R.string.work_less) : c.getResources().getQuantityString(R.plurals.work_all_lines, n, n)) : "";
            footText.setText(label);
            footText.setClickable(!label.isEmpty());
            foot.setVisibility(pic && !w.running ? View.GONE : View.VISIBLE);
        }
    }

    /**
     * The run's one live panel, under its running step: the file being written, the command's output as it comes. (The
     * hidden screen or the page it works on is in the running card, see LiveCard.)
     */
    static final class Live {
        final LinearLayout view;
        final WorkView work;
        private final LinearLayout panel;

        Live(Activity c, Runnable full) {
            view = column(c);
            panel = column(c);
            panel.setBackground(rounded(c, 0xFF0B0A09, 12));
            panel.setClipToOutline(true);
            Box box = new Box(c);
            box.max = dp(c, TEXT_DP);
            work = new WorkView(c, false);
            work.setOnClickListener(v -> full.run());
            work.setContentDescription(c.getString(R.string.work_full_screen));
            box.addView(work, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            panel.addView(box, full());
            LinearLayout foot = row(c);
            foot.setGravity(Gravity.CENTER_VERTICAL);
            View rule = new View(c);
            rule.setBackgroundColor(0xFF22201E);
            panel.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
            TextView follow = single(text(c, c.getString(R.string.work_follow_full), 13, 0xFF8AB4F8));
            follow.setGravity(Gravity.CENTER_VERTICAL);
            follow.setPaddingRelative(dp(c, 12), 0, dp(c, 12), 0);
            follow.setMinHeight(dp(c, 44));
            follow.setBackgroundResource(ripple(c, false));
            follow.setOnClickListener(v -> full.run());
            foot.addView(follow, weight1());
            android.widget.ImageButton big = iconButton(c, R.drawable.ms_open_in_full, c.getString(R.string.work_full_screen), 0xFFC9C3B9);
            big.setOnClickListener(v -> full.run());
            foot.addView(big, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 44)));
            panel.addView(foot, full());
            view.addView(panel, full());
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            view.setLayoutParams(vp);
            paint(false);
        }

        /** fresh: there is something of the step to show. */
        void paint(boolean fresh) {
            panel.setVisibility(fresh ? View.VISIBLE : View.GONE);
        }

        /** Out of its row, and nothing held (the run is over, or the chat goes). */
        void reset() {
            if (view.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) view.getParent()).removeView(view);
            work.clear();
            paint(false);
        }

        /** Under this row (the running step's), moved there as it is. */
        void under(Row r) {
            if (view.getParent() == r.view) return;
            if (view.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) view.getParent()).removeView(view);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(view.getContext(), 38));
            lp.setMarginEnd(dp(view.getContext(), 10));
            lp.bottomMargin = dp(view.getContext(), 10);
            r.view.addView(view, lp);
        }
    }

    /** The panel's box: as tall as its content up to max (px; under 1: no limit). */
    private static final class Box extends FrameLayout {
        int max = -1;

        Box(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            if (max > 0) hs = MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST);
            super.onMeasure(ws, hs);
        }
    }

    // ------------------------------------------------------------------ a step on the whole screen

    /**
     * The step on the whole screen, as its panel draws it with the room for all of it. A running one follows as it goes:
     * its text as it comes, its live picture through the chat's live pane (taken from the step's panel meanwhile,
     * and given back when the step ends or the view closes). Its chat screen pauses, resumes and closes it.
     */
    static final class Full {
        private final android.app.Dialog d;
        private final Work w;
        private final WorkPane live;
        private final WorkView v;
        private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable tick = this::tick;
        /** The live pane draws into this view now. */
        private boolean owns, on = true;

        Full(Activity a, Sessions.Msg m, WorkPane live, Host host, Runnable closed) {
            this.w = m.work;
            this.live = live;
            d = new android.app.Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
            LinearLayout col = column(a);
            col.setBackgroundColor(0xFF0B0A09);
            LinearLayout bar = row(a);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setMinimumHeight(dp(a, 56));
            bar.setPaddingRelative(dp(a, 4), 0, dp(a, 12), 0);
            bar.setBackgroundColor(0xFF1C1B19);
            android.widget.ImageButton back = iconButton(a, R.drawable.ms_arrow_back, a.getString(R.string.chat_back), 0xFFF3EFE8);
            back.setOnClickListener(x -> d.dismiss());
            bar.addView(back, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
            TextView t = single(text(a, bare(w.title()), 16, 0xFFF3EFE8));
            t.setPaddingRelative(dp(a, 4), 0, 0, 0);
            bar.addView(t, weight1());
            col.addView(bar, full());
            v = new WorkView(a, false);
            v.tapped = !w.running;
            v.all = true;
            col.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            v.setOnClickListener(x -> {
                java.io.File f = Row.picture(w);
                if (Row.livePicture(w)) host.livePicture(m);
                else if (f != null) PictureActivity.openStep(a, w.shot, f.getName());
            });
            d.setContentView(col);
            d.setOnDismissListener(x -> {
                main.removeCallbacks(tick);
                letGo();
                v.clear();
                if (closed != null) closed.run();
            });
            if (!WorkView.has(w) && !Row.livePicture(w)) v.words(m.text);
            d.show();
            tick();
        }

        private void letGo() {
            if (owns && live != null) live.detach();
            owns = false;
        }

        private void tick() {
            main.removeCallbacks(tick);
            if (!on || !d.isShowing()) return;
            if (Row.livePicture(w) && live != null) {
                live.into(v);
                owns = true;
                live.lookAt(w);
            } else {
                letGo(); // (its live picture is over: no more frames over the step's own)
                if (WorkView.has(w)) v.show(w);
            }
            // (a step that will never end, one dropped while it was written, stops it too: running is off then)
            if (w.running) main.postDelayed(tick, 500);
        }

        /** Its chat screen went away (Home, another app): nothing watched or fetched meanwhile. */
        void pause() {
            on = false;
            main.removeCallbacks(tick);
            letGo();
        }

        void resume() {
            on = true;
            tick();
        }

        /** The chat changed (its step may have ended, the next begun): looked at now, not at the next tick. */
        void check() {
            if (on) tick();
        }

        void close() {
            if (d.isShowing()) d.dismiss();
        }
    }

    // ------------------------------------------------------------------ the agent's thinking, in the stream

    /**
     * Its thoughts as they come, quiet text without a tap; a long one shows its start, and all of it on a tap or with
     * "Show thinking in full" on.
     */
    static final class Thought {
        /** While it thinks, its last characters show; opened, many more, but not all, so a long one stays quick to draw. */
        private static final int LINES = 3, LIVE_TAIL = 170, LIVE_WHOLE = 4000;
        final Sessions.Msg msg;
        final TextView view;
        private String drawn;
        private boolean live, whole;
        /** The thoughts the user opened or closed: a chat drawn again shows them as they were. */
        private static final java.util.Map<Sessions.Msg, Boolean> OPENED = new java.util.WeakHashMap<>();

        Thought(Context c, Sessions.Msg msg, Runnable copied) {
            this.msg = msg;
            Boolean was = OPENED.get(msg);
            whole = was != null ? was : Prefs.thinkingOpen(c);
            view = text(c, "", 15, MUTED);
            view.setLineSpacing(0, 1.15f);
            view.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
            view.setEllipsize(android.text.TextUtils.TruncateAt.END);
            view.setOnClickListener(v -> {
                OPENED.put(msg, whole = !whole);
                drawn = null;
                sync();
            });
            view.setOnLongClickListener(v -> {
                c.getSystemService(android.content.ClipboardManager.class)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Buddy", msg.thought == null ? "" : msg.thought));
                if (copied != null) copied.run();
                return true;
            });
            sync();
        }

        void sync() {
            String t = msg.thought == null ? "" : msg.thought.trim();
            if (t.equals(drawn) && live == msg.thinking) return;
            drawn = t;
            live = msg.thinking;
            if (live) {
                view.setMaxLines(Integer.MAX_VALUE);
                // its latest words, from a whole one; a text without spaces there (Chinese, Japanese, a long address)
                // is cut where the tail begins, at a whole character (an open one too: the next space can be far)
                int at = t.length() - (whole ? LIVE_WHOLE : LIVE_TAIL), word = at <= 0 || whole ? -1 : t.indexOf(' ', at);
                if (at > 0 && Character.isLowSurrogate(t.charAt(at))) at++;
                String end = at <= 0 ? t : word >= 0 ? "… " + t.substring(word + 1) : "… " + t.substring(at);
                view.setText(end.replaceAll("(?m)^\\s*[#*]+\\s*|\\*\\*", "").replaceAll("\n{2,}", "\n"));
            } else {
                view.setMaxLines(whole ? Integer.MAX_VALUE : LINES);
                view.setText(whole ? markdown(t, null) : Ui.copyText(t).replaceAll("(?m)^\\s*[#*]+\\s*|\\*\\*", "").replaceAll("\n{2,}", "\n"));
            }
        }
    }

    // ------------------------------------------------------------------ the card after it

    /**
     * What a run's steps came to, in one line: how it ended and in how long, how many steps, a mark for each kind of
     * thing it did. A tap opens the steps under it (each a row that opens under itself), and closes them.
     */
    static final class Summary {
        final String head, many;
        final Set<Integer> kinds = new LinkedHashSet<>();
        /** known: how it ended was kept (not for the steps of an older Buddy, nor a run Android cut off). */
        final boolean known, bad, stopped;

        Summary(Context a, List<Sessions.Msg> steps) {
            long ms = 0;
            String end = "";
            int count = 0;
            boolean timed = false;
            for (Sessions.Msg m : steps) {
                if (m.ranMs > 0) {
                    ms += m.ranMs;
                    end = m.ranEnd;
                    timed = true;
                }
                if (m.thought == null) count++;
                if (m.work != null) kinds.add(m.work.kind);
            }
            known = timed;
            bad = "failed".equals(end);
            stopped = "stopped".equals(end);
            String took = known ? time(a, Math.max(1000, ms)) : "";
            String n = a.getResources().getQuantityString(R.plurals.work_steps, count, count);
            head = took.isEmpty() ? n : a.getString(bad ? R.string.work_failed_after : stopped ? R.string.work_stopped_after : R.string.work_done_in, took);
            many = took.isEmpty() ? "" : n;
        }
    }

    static String repeat(Context c, Sessions.Msg first, int count) {
        Work w = first.work;
        String name = w.title();
        if (w.failed || first.notDone) name += " · " + c.getString(R.string.work_failed);
        return c.getString(R.string.work_repeat, name, count);
    }

    static View done(Context a, List<Sessions.Msg> steps, boolean open, Runnable all) {
        Summary summary = new Summary(a, steps);
        String head = summary.head, many = summary.many;
        TextView t = text(a, "", 14, MUTED);
        LinearLayout card = new LinearLayout(a) {
            @Override
            protected void onMeasure(int ws, int hs) {
                // Reserve the words, end mark and arrow first. Long translations can wrap even without the icons.
                int room = MeasureSpec.getSize(ws) - getPaddingLeft() - getPaddingRight()
                        - dp(a, 18) - dp(a, 20) - dp(a, 8) - t.getPaddingLeft() - t.getPaddingRight()
                        - (int) Math.ceil(android.text.Layout.getDesiredWidth(t.getText(), t.getPaint()));
                for (int i = 2; i < getChildCount() - 1; i++) {
                    room -= dp(a, 16) + dp(a, 4);
                    getChildAt(i).setVisibility(room >= 0 ? VISIBLE : GONE);
                }
                super.onMeasure(ws, hs);
            }
        };
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(rounded(a, CARD, 16));
        card.setMinimumHeight(dp(a, 44));
        card.setPaddingRelative(dp(a, 12), dp(a, 4), dp(a, 10), dp(a, 4));
        boolean bad = summary.bad, stopped = summary.stopped;
        // (a tick only for a run known to have ended well: one cut off has its own card under it)
        card.addView(icon(a, bad ? R.drawable.ms_error : stopped ? R.drawable.ms_close : summary.known ? R.drawable.ms_check
                : R.drawable.ms_build_circle, bad ? ERR : stopped || !summary.known ? MUTED : OK, 18));
        android.text.SpannableStringBuilder line = new android.text.SpannableStringBuilder(head);
        line.setSpan(new android.text.style.ForegroundColorSpan(TEXT), 0, line.length(), 0);
        if (!many.isEmpty()) line.append(" · ").append(many);
        t.setText(line);
        t.setPaddingRelative(dp(a, 10), 0, dp(a, 8), 0);
        card.addView(t, weight1());
        int shown = 0;
        for (int k : summary.kinds) {
            if (shown++ == 4) break;
            ImageView i = icon(a, symbol(k), tint(k, false)[1], 16);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(a, 16), dp(a, 16));
            ip.setMarginStart(dp(a, 4));
            card.addView(i, ip);
        }
        ImageView arrow = icon(a, open ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, MUTED, 20);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20));
        ap.setMarginStart(dp(a, 8));
        card.addView(arrow, ap);
        card.setForeground(a.getDrawable(ripple(a, false)));
        card.setOnClickListener(v -> all.run());
        card.setContentDescription(line + ", " + a.getString(open ? R.string.work_hide_steps : R.string.work_every_step));
        return card;
    }

}
