package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * A chat's turns as they are drawn: the agent's steps and words since the user's message (Stream). The screen that
 * draws the chat gives it its list of messages and its own ways (Host).
 *
 * A turn that searched the web has no card in the chat screen: a line under its answer says what was searched and read
 * and opens all of its steps (WebPanel).
 */
final class Turns {
    /** What the turns ask of the screen they are drawn in. */
    interface Host {
        /** The list the messages are drawn in. */
        LinearLayout messages();

        /** The chat drawn. */
        Sessions.Session ses();

        /** What a step's row asks of the screen. */
        WorkUi.Host rows();

        /** The message Search opened the chat at, or null. */
        Sessions.Msg found();

        /** A long press on v copies text. */
        void longPress(View v, java.util.function.Supplier<String> text);

        /** Says a text was copied. */
        void copied();

        /** The page of a run's steps from 2.9.0 and older (FullFeatures.openSteps). */
        void oldSteps();

        /** Each step's row as the user left it, by its message (null: the chat screen's). */
        default java.util.Map<Sessions.Msg, Integer> rowState() {
            return null;
        }

        /**
         * A search of the web has no rows here: the running card has it, then a line under the answer (see WebUi). Else
         * (the bubble) its steps are rows and in the card, as all others.
         */
        default boolean web() {
            return false;
        }

        /** A tap on that line: all of the search of the turn that begins with this message. */
        default void openWeb(Sessions.Msg first) {
        }
    }

    static boolean folds(Sessions.Msg m) {
        return m.files.isEmpty() && m.linux.isEmpty() && m.text.length() <= 280 && !m.text.contains("```")
                && !m.text.contains("\n- ") && !m.text.contains("\n* ") && !m.text.contains("\n1. ") && !m.text.contains("\n|");
    }

    private final Context c;
    private final Host host;
    private Stream stream; // the turn being appended to: the agent's steps and words since the user's last message
    /** Turns whose run still goes on: their steps show as they come, and fold into a card once it ends. */
    private final java.util.List<Stream> streams = new java.util.ArrayList<>();
    /** Turns that have folded, for the mark on the step the window shows. */
    private final java.util.List<Stream> folded = new java.util.ArrayList<>();
    /** Turns with a line for what they searched on the web, by their first message. */
    private final java.util.Map<Sessions.Msg, Stream> lines = new java.util.IdentityHashMap<>();

    Turns(Context c, Host host) {
        this.c = c;
        this.host = host;
    }

    /** The chat drawn from scratch. */
    void clear() {
        stream = null;
        streams.clear();
        folded.clear();
        lines.clear();
    }

    /** What comes next isn't one of the turn's steps in a row. */
    void gap() {
        if (stream != null) stream.gap();
    }

    /** A change while it runs: the run's turns as they are now. */
    void syncLive() {
        for (Stream x : streams) x.sync();
    }

    /** The folded turns the user opened, as they are now. */
    void syncOpen() {
        for (Stream x : folded) if (x.open) x.sync();
    }

    /**
     * v, in the list, is part of a turn that still changes (its card's place, a box of its steps, its words): one
     * running, or the one being appended to. Cut from the list, the turn would fold into a card no longer in it.
     */
    boolean holds(View v) {
        for (Stream x : streams) if (x.has(v)) return true;
        return stream != null && stream.has(v);
    }

    /** The turn being appended to has a step with a picture. */
    boolean pictured() {
        return stream != null && stream.pictured();
    }

    /** The turn m is part of: the one being appended to, or a new one. */
    Stream turn(Sessions.Msg m) {
        Sessions.Session ses = host.ses();
        // another run without a message of the user's before it (Auto's next agent): what it does is its own card
        if (stream != null && m.kind == Kind.STEP
                && (stream.ended() && (m.work != null || m.thought != null) || ses.running && m.madeAt >= ses.runFrom && !streams.contains(stream))) endTurn();
        if (stream == null) {
            stream = new Stream();
            if (ses.running && m.madeAt >= ses.runFrom) streams.add(stream); // (not an earlier turn, drawn again meanwhile)
        }
        return stream;
    }

    /** The user's next message: what comes belongs to it. */
    void endTurn() {
        Sessions.Session ses = host.ses();
        if (stream != null && !(ses.running && streams.contains(stream))) stream.fold();
        stream = null;
    }

    /** The runs are over: their turns fold. */
    void endStreams() {
        for (Stream x : new java.util.ArrayList<>(streams)) x.fold();
        streams.clear();
        if (stream != null) stream.fold();
    }

    /**
     * What the agent did and said since the user's message. While it works: a row a step, its thoughts and its words
     * between them, as they come. Once the run is over they fold into one card (WorkUi.done), which says how long it
     * took and what came of it; its answer stays under it, and so do longer texts on the way and those with files.
     */
    final class Stream {
        /** Steps in a row, or a text the agent said between them. */
        private final class Part {
            final java.util.List<Sessions.Msg> steps = new java.util.ArrayList<>();
            final java.util.List<Object> rows = new java.util.ArrayList<>();
            final java.util.Map<WorkUi.Row, WorkUi.Repeats> groups = new java.util.HashMap<>();
            LinearLayout box;
            Sessions.Msg said;
            View view;
        }

        /** The card's place, above the turn's steps. */
        private final LinearLayout top = column(c);
        private final java.util.List<Part> parts = new java.util.ArrayList<>();
        private Part steps;
        private boolean over, open, placed;
        private String drawn = "";
        /** The line that says what was searched and read, once the run is over (WebUi.line), and its place without an answer. */
        private View webLine;
        private LinearLayout webFoot;
        private final WebUi.Kept kept = new WebUi.Kept();
        /** Where the turn really begins: its first messages may not be drawn (see WebUi.begin). */
        private Sessions.Msg begins;

        /** Its first step or words. */
        private Sessions.Msg first() {
            if (parts.isEmpty()) return null;
            Part p = parts.get(0);
            return p.said != null ? p.said : p.steps.get(0);
        }

        /** The run of its last step is over. */
        boolean ended() {
            for (int i = parts.size() - 1; i >= 0; i--) {
                Part p = parts.get(i);
                if (!p.steps.isEmpty()) return p.steps.get(p.steps.size() - 1).ranMs > 0;
            }
            return false;
        }

        private void place() {
            if (placed) return;
            placed = true;
            top.setVisibility(View.GONE);
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(c, 12);
            // (above the words it began with, which fold too)
            int at = parts.isEmpty() || parts.get(0).view == null ? -1 : host.messages().indexOfChild(parts.get(0).view);
            host.messages().addView(top, at, p);
        }

        void gap() {
            steps = null;
        }

        boolean has(View v) {
            if (v == top || v == webFoot) return true;
            for (Part p : parts) if (p.box == v || p.view == v) return true;
            return false;
        }

        void said(Sessions.Msg m, View v) {
            Part x = new Part();
            x.said = m;
            x.view = v;
            parts.add(x);
            steps = null;
            acts(x, !streams.contains(this)); // (while it works, its words only: the buttons come with the answer)
            if (over) fold(); // (a word after the run's end)
        }

        private void acts(Part p, boolean on) {
            View v = p.view.findViewWithTag("acts");
            if (v != null) v.setVisibility(on ? View.VISIBLE : View.GONE);
        }

        void step(Sessions.Msg m) {
            place();
            if (steps == null) {
                steps = new Part();
                steps.box = column(c);
                LinearLayout.LayoutParams p = full();
                p.topMargin = dp(c, 6);
                host.messages().addView(steps.box, p);
                parts.add(steps);
            }
            steps.steps.add(m);
            boolean show = streams.contains(this) || open;
            if (show) rows(steps);
            steps.box.setVisibility(show && shows(steps) ? View.VISIBLE : View.GONE);
            if (over) fold();
        }

        /** Something of it has a row. */
        private boolean shows(Part p) {
            for (Object o : p.rows) if (!(o instanceof View)) return true;
            return false;
        }

        /**
         * The rows of steps that have none yet (a folded turn's are made when it is opened). A step of a search of the web
         * has an empty view in its place where it isn't a row (Host.web), so each step's row keeps the step's number.
         */
        private void rows(Part p) {
            for (int i = p.rows.size(); i < p.steps.size(); i++) {
                final Sessions.Msg m = p.steps.get(i);
                if (m.thought != null) {
                    WorkUi.Thought t = new WorkUi.Thought(c, m, host::copied);
                    p.rows.add(t);
                    p.box.addView(t.view, full());
                } else if (host.web() && m.work != null && m.work.isWeb()) {
                    View none = new View(c);
                    none.setVisibility(View.GONE);
                    p.rows.add(none);
                    p.box.addView(none, full());
                } else {
                    WorkUi.Row r = new WorkUi.Row(c, m, host.rows(), host.rowState());
                    host.longPress(r.line, () -> m.text); // (one still being written changes)
                    p.rows.add(r);
                    p.box.addView(r.view, full());
                }
            }
        }

        void sync() {
            for (Part p : parts) {
                int through = 0;
                boolean show = true;
                for (int i = 0; i < p.rows.size(); i++) {
                    Object o = p.rows.get(i);
                    if (o instanceof WorkUi.Thought) {
                        ((WorkUi.Thought) o).sync();
                        continue;
                    }
                    if (!(o instanceof WorkUi.Row)) continue;
                    WorkUi.Row r = (WorkUi.Row) o;
                    if (over && !open) {
                        r.release();
                        continue;
                    }
                    // A result or a picture can change a row after the next one has arrived.
                    WorkUi.Repeats group = p.groups.get(r);
                    if (i >= through) {
                        through = i + 1;
                        while (through < p.rows.size() && WorkUi.same(r.msg, p.steps.get(through))) through++;
                        int count = through - i;
                        show = true;
                        if (count > 1) {
                            if (group == null) {
                                group = new WorkUi.Repeats(c, r.msg, () -> {
                                    host.rows().toggled();
                                    sync();
                                });
                                group.open = r.opened();
                                p.groups.put(r, group);
                                p.box.addView(group.view, p.box.indexOfChild(r.view), full());
                            }
                            group.sync(count);
                            show = group.open;
                        } else if (group != null) group.view.setVisibility(View.GONE);
                    } else if (group != null) group.view.setVisibility(View.GONE);
                    if (show) {
                        r.view.setVisibility(View.VISIBLE);
                        r.sync(WorkUi.live(host.ses(), r.msg));
                    } else if (r.view.getVisibility() != View.GONE) {
                        r.view.setVisibility(View.GONE);
                        r.release();
                    }
                }
            }
        }

        boolean pictured() {
            for (Part p : parts) for (Sessions.Msg m : p.steps) if (m.work != null && !m.work.shot.isEmpty()) return true;
            return false;
        }

        /** What was searched and read, in a line: under the answer and over its buttons, else under the turn's last part. */
        private void webLine(WebRun web, java.util.List<Sessions.Msg> turn, Part answer) {
            final Sessions.Msg first = begins;
            String took = WebUi.took(c, turn), state = System.identityHashCode(web) + "|" + took + "|" + (answer == null ? -1 : parts.indexOf(answer)) + "|" + parts.size();
            if (state.equals(drawn)) return;
            drawn = state;
            lines.put(first, this);
            if (webLine != null) ((LinearLayout) webLine.getParent()).removeView(webLine);
            webLine = WebUi.line(c, web, took, () -> host.openWeb(first));
            LinearLayout.LayoutParams p = full();
            View acts = answer == null ? null : answer.view.findViewWithTag("acts");
            if (acts != null && acts.getParent() instanceof LinearLayout) {
                p.topMargin = dp(c, 14);
                ((LinearLayout.LayoutParams) acts.getLayoutParams()).topMargin = 0; // (its icons reach up under a text, not under the line)
                LinearLayout whole = (LinearLayout) acts.getParent();
                whole.addView(webLine, whole.indexOfChild(acts), p);
                return;
            }
            LinearLayout in = host.messages();
            if (webFoot == null) webFoot = column(c);
            if (webFoot.getParent() != null) ((LinearLayout) webFoot.getParent()).removeView(webFoot);
            Part end = parts.get(parts.size() - 1);
            LinearLayout.LayoutParams fp = full();
            fp.topMargin = dp(c, 14);
            int at = in.indexOfChild(end.said != null ? end.view : end.box);
            in.addView(webFoot, at < 0 ? -1 : at + 1, fp);
            webFoot.addView(webLine, p);
        }

        /** The run is over: the card, and under it what stays. */
        void fold() {
            over = true;
            java.util.List<Sessions.Msg> all = new java.util.ArrayList<>();
            boolean worked = false;
            int acted = -1; // (what it said after its last step is its answer, in one piece or several)
            for (int i = 0; i < parts.size(); i++) {
                Part p = parts.get(i);
                all.addAll(p.steps);
                for (Sessions.Msg m : p.steps) if (m.thought == null) {
                    worked = true;
                    acted = i;
                }
            }
            java.util.Set<Part> stay = new java.util.HashSet<>();
            Part last = null;
            for (int i = 0; i < parts.size(); i++) {
                Part p = parts.get(i);
                if (p.said == null) continue;
                last = p;
                // (the message Search opened the chat at stays in sight: folded, it had no place to scroll to)
                if (i > acted || !folds(p.said) || p.said == host.found()) stay.add(p);
            }
            if (last != null) stay.add(last);
            for (Part p : parts) if (p.said != null) acts(p, stay.contains(p));
            if (host.web() && begins == null) begins = WebUi.begin(host.ses(), first());
            if (all.isEmpty() && begins == first()) return;
            java.util.List<Sessions.Msg> turn = !host.web() ? java.util.Collections.emptyList() : WebUi.turn(host.ses(), begins, false);
            WebRun web = kept.of(host.ses(), turn);
            if (web != null) {
                open = false;
                for (Part p : parts) (p.said != null ? p.view : p.box).setVisibility(stay.contains(p) ? View.VISIBLE : View.GONE);
                top.setVisibility(View.GONE);
                sync();
                webLine(web, turn, last != null && parts.indexOf(last) > acted ? last : null);
                return;
            }
            if (all.isEmpty()) return;
            if (!folded.contains(this)) folded.add(this);
            for (Part p : parts) {
                if (p.said != null) {
                    p.view.setVisibility(open || stay.contains(p) ? View.VISIBLE : View.GONE);
                    continue;
                }
                if (open) rows(p);
                p.box.setVisibility(open && worked ? View.VISIBLE : View.GONE);
            }
            sync();
            StringBuilder b = new StringBuilder().append(open);
            for (Sessions.Msg m : all) // (a last picture or result comes after the run's end)
                b.append(' ').append(m.work == null ? 0 : m.work.version).append(m.notDone ? "!" : "").append(m.ranMs > 0 ? m.ranMs + m.ranEnd : "");
            String state = b.toString();
            if (state.equals(drawn)) return;
            drawn = state;
            top.removeAllViews();
            top.setVisibility(View.VISIBLE);
            if (!worked) { // it only thought: that, in a line
                for (Sessions.Msg m : all) top.addView(new ThoughtRow(c, m, host::copied).view, full());
                return;
            }
            top.addView(WorkUi.done(c, all, open, () -> {
                open = !open;
                fold();
            }), full());
            Sessions.Session ses = host.ses();
            boolean known = ses.incognito;
            for (Sessions.Msg m : all) known |= m.work != null;
            if (!known && open && Edition.full() != null && StepLog.dir(c, ses.id).isDirectory()) {
                // a run from before its steps were kept here (2.9.0 and older): their pictures are on a page of their own,
                // which only the full Buddy has
                TextView v = text(c, c.getString(R.string.steps_view), 15, ACCENT_TEXT);
                v.setGravity(Gravity.CENTER_VERTICAL);
                v.setMinHeight(dp(c, 48));
                v.setPaddingRelative(dp(c, 16), 0, dp(c, 16), 0);
                v.setBackgroundResource(ripple(c, false));
                v.setOnClickListener(x -> host.oldSteps());
                top.addView(v, full());
            }
        }
    }

    /** The line under the turn that begins with this message, or null. */
    View webLine(Sessions.Msg first) {
        Stream x = first == null ? null : lines.get(first);
        return x == null ? null : x.webLine;
    }

    /** The row of a step in the run's turns, or null. */
    WorkUi.Row rowOf(Sessions.Msg m) {
        for (Stream x : streams) for (Stream.Part p : x.parts) for (Object o : p.rows) {
            if (o instanceof WorkUi.Row && ((WorkUi.Row) o).msg == m) return (WorkUi.Row) o;
        }
        return null;
    }
}
