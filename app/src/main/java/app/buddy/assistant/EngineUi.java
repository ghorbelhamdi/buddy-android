package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * What the model on this phone is doing, drawn instead of written out (the one line of text said less and read worse):
 * a bar for the request (the part a saved state gave, the part read, what is left), the speed as a line, the phone's
 * temperature on a scale with where the engine slows and pauses, and that limit as a slider (Buddy's engine only: one
 * that does neither gets the scale alone). The chat's card, the
 * Running now sheet's panel, and the Models page's cards (temperature, "Get ready now") are built from these.
 */
final class EngineUi {
    /** Warmth: the temperature scale and its notes. */
    static final int AMBER = 0xFFE8A04C;

    private EngineUi() {
    }

    static String num(double v, int decimals) {
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance();
        f.setMinimumFractionDigits(decimals);
        f.setMaximumFractionDigits(decimals);
        return f.format(v);
    }

    static String whole(long v) {
        return java.text.NumberFormat.getIntegerInstance().format(v);
    }

    // ------------------------------------------------------------------ drawn pieces

    /** Parts of a whole side by side (fractions of the width), 2dp apart, the bar's ends rounded. */
    static final class SegBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private float[] parts = {};
        private int[] colors = {};

        SegBar(Context c) {
            super(c);
        }

        void set(float[] parts, int[] colors) {
            this.parts = parts;
            this.colors = colors;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), gap = dp(getContext(), 2);
            clip.reset();
            clip.addRoundRect(new RectF(0, 0, w, h), h / 2, h / 2, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            float x = 0;
            for (int i = 0; i < parts.length; i++) {
                float pw = Math.max(0, parts[i]) * w;
                if (pw <= 0) continue;
                paint.setColor(colors[i]);
                boolean last = i == parts.length - 1 || x + pw >= w - 0.5f;
                c.drawRect(x, 0, last ? w : Math.max(x, x + pw - gap), h, paint);
                x += pw;
            }
            c.restore();
        }
    }

    /** Values over time as a thin line with a dot at the latest; scaled to what it holds. */
    static final class Spark extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float[] v = {};
        private boolean base;

        Spark(Context c, boolean baseline) {
            super(c);
            base = baseline;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(dp(c, 2));
        }

        void set(float[] values) {
            v = values;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), pad = dp(getContext(), 5);
            if (base) {
                fill.setColor(LINE);
                c.drawRect(0, h - 1, w, h, fill);
            }
            if (v.length < 2) return;
            float max = 0;
            for (float x : v) max = Math.max(max, x);
            if (max <= 0) return;
            max *= 1.1f; // (the scale starts at 0: a drop reads as a drop, not as a cliff)
            path.reset();
            float lx = 0, ly = 0;
            for (int i = 0; i < v.length; i++) {
                lx = pad + (w - 2 * pad) * i / (v.length - 1);
                ly = h - pad - (h - 2 * pad) * (v[i] / max);
                if (i == 0) path.moveTo(lx, ly);
                else path.lineTo(lx, ly);
            }
            line.setColor(ACCENT);
            c.drawPath(path, line);
            fill.setColor(ACCENT);
            c.drawCircle(lx, ly, dp(getContext(), 3), fill);
        }
    }

    /** The phone's temperature on a scale from 30 to 56 °C: fine, slower (from 6 below the limit), paused; a mark at now. */
    static final class Heat extends View {
        static final float FROM = 30, TO = 56;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private double now = Double.NaN;
        private int limit = 53;

        Heat(Context c) {
            super(c);
        }

        /** limit 0: the engine neither slows nor pauses, so the scale has no marks for it. */
        void set(double skin, int limit) {
            now = skin;
            this.limit = limit;
            invalidate();
        }

        private float at(double t) {
            return (float) Math.max(0, Math.min(1, (t - FROM) / (TO - FROM))) * getWidth();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), gap = dp(getContext(), 2), bar = Math.min(h, dp(getContext(), 8));
            float top = (h - bar) / 2;
            clip.reset();
            clip.addRoundRect(new RectF(0, top, w, top + bar), bar / 2, bar / 2, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            paint.setColor(Theme.withAlpha(AMBER, 0x40));
            if (limit <= 0) c.drawRect(0, top, w, top + bar, paint);
            else {
                float slow = at(limit - 6), pause = at(limit);
                c.drawRect(0, top, slow - gap, top + bar, paint);
                paint.setColor(Theme.withAlpha(AMBER, 0x99));
                c.drawRect(slow, top, pause - gap, top + bar, paint);
                paint.setColor(AMBER);
                c.drawRect(pause, top, w, top + bar, paint);
            }
            c.restore();
            if (Double.isNaN(now)) return;
            float x = Math.max(dp(getContext(), 2), Math.min(w - dp(getContext(), 2), at(now))), half = dp(getContext(), 2);
            paint.setColor(TEXT);
            c.drawRoundRect(new RectF(x - half, 0, x + half, h), half, half, paint);
        }
    }

    /** A ring for the request: the saved part, then the part read, the rest left open. */
    static final class Ring extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float saved, read;
        private int strokeDp = 10;

        Ring(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
        }

        Ring thin(int dp) {
            strokeDp = dp;
            return this;
        }

        void set(float saved, float read) {
            this.saved = saved;
            this.read = read;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float stroke = dp(getContext(), strokeDp), r = Math.min(getWidth(), getHeight()) / 2f - stroke / 2;
            box.set(getWidth() / 2f - r, getHeight() / 2f - r, getWidth() / 2f + r, getHeight() / 2f + r);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setColor(Theme.blend(TEXT, CARD2, 0.12f));
            c.drawArc(box, 0, 360, false, paint);
            paint.setColor(Theme.withAlpha(ACCENT, 0x73));
            if (saved > 0) c.drawArc(box, -90, 360 * saved, false, paint);
            paint.setColor(ACCENT);
            if (read > 0) c.drawArc(box, -90 + 360 * saved + 1.5f, Math.max(0, 360 * read - 1.5f), false, paint);
        }
    }

    // ------------------------------------------------------------------ small builders

    private static View square(Context c, int color, boolean hollow) {
        View v = new View(c);
        v.setBackground(hollow ? outlined(c, 0x00000000, 2, color, 1) : rounded(c, color, 2));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(c, 8), dp(c, 8));
        p.gravity = Gravity.CENTER_VERTICAL;
        p.setMarginEnd(dp(c, 6));
        v.setLayoutParams(p);
        return v;
    }

    private static LinearLayout.LayoutParams gap(Context c, int topDp) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(c, topDp);
        return p;
    }

    /** A small box with a label, a value and something drawn under it. */
    private static final class Tile {
        final LinearLayout view;
        final TextView label, value, sub;
        final FrameLayout extra;

        Tile(Context c, int bg) {
            view = column(c);
            view.setBackground(rounded(c, bg, 12));
            view.setPaddingRelative(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
            label = single(text(c, "", 11, MUTED));
            view.addView(label);
            value = single(text(c, "", 16, TEXT));
            value.setTypeface(sans(c, 600));
            view.addView(value, gap(c, 2));
            extra = new FrameLayout(c);
            view.addView(extra, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 16)));
            sub = single(text(c, "", 11, MUTED));
            sub.setGravity(Gravity.CENTER_VERTICAL);
            extra.addView(sub, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        void draw(View v) {
            sub.setVisibility(View.GONE);
            extra.addView(v, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
    }

    private static CharSequence valueUnit(Context c, String value, String unit) {
        android.text.SpannableString s = new android.text.SpannableString(value + " " + unit);
        s.setSpan(new android.text.style.RelativeSizeSpan(0.68f), value.length(), s.length(), 0);
        s.setSpan(new android.text.style.ForegroundColorSpan(MUTED), value.length(), s.length(), 0);
        return s;
    }

    private static String heatWord(Context c, OnPhone.Progress p) {
        if (p.cooling || p.skin >= p.limit) return c.getString(R.string.heat_state_pause);
        return c.getString(p.skin >= p.limit - 6 ? R.string.heat_state_warm : R.string.heat_state_cool);
    }

    // ------------------------------------------------------------------ the chat's card

    /** The chats where the user opened the full engine card (in the chat and in the bubble alike). */
    private static final java.util.Set<String> EXPANDED = new java.util.HashSet<>();

    /** The engine card is folded to its line in this chat. */
    static boolean folded(String chat) {
        return !EXPANDED.contains(chat);
    }

    /** The user folds or opens the engine card of this chat. */
    static void toggle(String chat) {
        if (!EXPANDED.remove(chat)) EXPANDED.add(chat);
    }

    /**
     * In the chat (and in the bubble's panel), in place of the running line while a model on this phone loads, reads
     * or writes. Compact, so the steps and a waiting question keep their room: a ring with the share read (or the
     * speed while writing) beside the title and Stop; while reading the request's bar and its legend; while writing
     * the speed's line; then three small tiles (speed or the saved share, time left, the phone's temperature). (A
     * "Loaded, Reading, Writing" row stood on top: it went back and forth with every step and said nothing the title
     * doesn't.)
     */
    static final class Status {
        final boolean warm;
        final String note, line;

        Status(Context c, OnPhone.Progress p) {
            boolean loading = "loading".equals(p.phase), reading = !loading && !"writing".equals(p.phase);
            warm = p.limit > 0 && !Double.isNaN(p.skin) && p.skin >= p.limit - 6;
            note = p.cooling ? c.getString(R.string.engine_note_cooling) : warm ? c.getString(R.string.engine_note_warm) : "";
            // The slim line uses the ring for progress, leaving room for the rate and heat in both phases.
            String phase = c.getString(p.cooling ? R.string.onphone_work_cooling : loading ? R.string.engine_title_loading
                    : reading ? R.string.engine_reading_short : R.string.engine_writing_short);
            String rate = !loading && !p.cooling && p.tps > 0 ? " · " + num(p.tps, 1) + " " + c.getString(R.string.engine_unit_tps) : "";
            String temp = Double.isNaN(p.skin) ? "" : " · " + num(p.skin, 1) + " °C";
            line = phase + rate + temp;
        }
    }

    static final class ChatCard {
        final LinearLayout view;
        private final Context c;
        private final TextView title, under, lead, note, summary;
        private final LinearLayout names;
        private final FrameLayout rf;
        private final Ring ring;
        private final View stopBtn;
        private final ImageButton foldBtn;
        /** All under its first line: away while the user has folded the card (see folded). */
        private final LinearLayout rest;
        private final SegBar bar;
        private final LinearLayout legend, tiles;
        private final TextView[] legendText = new TextView[3];
        private final Spark wide, small;
        private final Tile speed, time, phone;
        private final Heat heat;
        private final SegBar reusedBar;
        /** The chat it was last painted for, and whether it showed that run's progress (it stays through the steps). */
        private String chat;
        private boolean shown;
        /** What the engine did when it was last painted live, or null: the running line says it beside a live picture. */
        Status status;
        /** As it was last folded (see fold): null before. */
        private Boolean foldedDrawn;

        ChatCard(Context c, Runnable stop, Runnable fold) {
            this.c = c;
            view = column(c);
            view.setPaddingRelative(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));

            LinearLayout head = row(c);
            head.setGravity(Gravity.CENTER_VERTICAL);
            rf = new FrameLayout(c);
            ring = new Ring(c).thin(5);
            rf.addView(ring, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            lead = single(text(c, "", 13, TEXT));
            lead.setTypeface(sans(c, 700));
            lead.setGravity(Gravity.CENTER);
            rf.addView(lead, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams rp0 = new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48));
            rp0.setMarginEnd(dp(c, 12));
            head.addView(rf, rp0);
            summary = text(c, "", 12, TEXT);
            head.addView(summary, weight1());
            names = column(c);
            title = text(c, "", 15, TEXT);
            title.setTypeface(sans(c, 600));
            names.addView(title);
            under = text(c, "", 12, MUTED);
            names.addView(under);
            head.addView(names, weight1());
            foldBtn = iconButton(c, R.drawable.ms_expand_less, c.getString(R.string.work_hide), TEXT2);
            foldBtn.setOnClickListener(v -> fold.run());
            head.addView(foldBtn, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
            Button sb = button(c, c.getString(R.string.chat_stop), false);
            sb.setTextColor(ERR);
            sb.setBackground(rounded(c, ERR_SOFT, 12));
            sb.setOnClickListener(v -> stop.run());
            LinearLayout.LayoutParams sp0 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 44));
            sp0.setMarginStart(dp(c, 8));
            head.addView(sb, sp0);
            stopBtn = sb;
            view.addView(head, full());
            rest = column(c);
            view.addView(rest, full());

            bar = new SegBar(c);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 8));
            bp.topMargin = dp(c, 10);
            rest.addView(bar, bp);
            legend = row(c);
            int[] dots = {Theme.withAlpha(ACCENT, 0x73), ACCENT, MUTED};
            for (int i = 0; i < 3; i++) {
                legend.addView(square(c, dots[i], i == 2));
                legendText[i] = single(text(c, "", 12, MUTED));
                LinearLayout.LayoutParams lp = wrap();
                lp.setMarginEnd(dp(c, 12));
                legend.addView(legendText[i], lp);
            }
            rest.addView(legend, gap(c, 6));

            wide = new Spark(c, true);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 32));
            wp.topMargin = dp(c, 8);
            rest.addView(wide, wp);

            tiles = row(c);
            tiles.setGravity(Gravity.TOP);
            speed = new Tile(c, CARD2);
            time = new Tile(c, CARD2);
            phone = new Tile(c, CARD2);
            small = new Spark(c, false);
            speed.draw(small);
            reusedBar = new SegBar(c);
            FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(c, 5), Gravity.CENTER_VERTICAL);
            speed.extra.addView(reusedBar, rp);
            heat = new Heat(c);
            phone.sub.setVisibility(View.GONE);
            phone.extra.addView(heat, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(c, 12), Gravity.CENTER_VERTICAL));
            phone.label.setText(R.string.engine_phone);
            Tile[] all = {speed, time, phone};
            for (int i = 0; i < 3; i++) {
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                if (i > 0) tp.setMarginStart(dp(c, 8));
                tiles.addView(all[i].view, tp);
            }
            rest.addView(tiles, gap(c, 10));

            note = text(c, "", 12, WARN);
            rest.addView(note, gap(c, 8));
        }

        /** What stands left of the title: a share or a time in its ring, or the speed on its own. */
        private void lead(CharSequence what, boolean ringed) {
            ring.setVisibility(ringed ? View.VISIBLE : View.GONE);
            rf.setVisibility(ringed || !Boolean.TRUE.equals(foldedDrawn) ? View.VISIBLE : View.GONE); // (folded, only the ring is left of it)
            lead.setSingleLine(ringed);
            lead.setText(what);
        }

        void fold(boolean on) {
            foldedDrawn = on;
            rf.setVisibility(on && ring.getVisibility() != View.VISIBLE ? View.GONE : View.VISIBLE);
            int edge = dp(c, on ? 2 : 12);
            view.setPaddingRelative(dp(c, 12), edge, dp(c, 12), edge);
            LinearLayout.LayoutParams size = (LinearLayout.LayoutParams) rf.getLayoutParams();
            size.width = size.height = dp(c, on ? 22 : 48);
            size.setMarginEnd(dp(c, on ? 8 : 12));
            rf.setLayoutParams(size);
            ring.thin(on ? 3 : 5);
            lead.setVisibility(on ? View.GONE : View.VISIBLE);
            names.setVisibility(on ? View.GONE : View.VISIBLE);
            summary.setVisibility(on ? View.VISIBLE : View.GONE);
            rest.setVisibility(on ? View.GONE : View.VISIBLE);
            foldBtn.setImageResource(on ? R.drawable.ms_expand_more : R.drawable.ms_expand_less);
            foldBtn.setContentDescription(c.getString(on ? R.string.work_show : R.string.work_hide));
        }

        /** paint reads the engine's progress for the chat: its own run on a model on this phone. */
        static boolean live(Sessions.Session ses, OnPhone.Progress p, boolean next) {
            return p != null && OnPhone.busy()
                    && !"idle".equals(p.phase) && !"preparing".equals(p.phase)
                    && ("loading".equals(p.phase) || OnPhone.serving(ses.id)) && !next;
        }

        /** What the model writes now: its thoughts, a file, a command, else its answer. */
        static String writes(Context c, Sessions.Session ses) {
            if (ses.answer != null && ses.answer.mind != null && ses.answer.mind.thinking) return c.getString(R.string.hub_thinking);
            String command = c.getString(R.string.work_writing_command);
            if (command.equals(ses.status)) return command;
            for (int i = ses.open.size() - 1; i >= 0; i--) if (ses.open.get(i).draft && !ses.open.get(i).written) return ses.open.get(i).now;
            return c.getString(R.string.engine_title_writing);
        }

        static boolean reads(Sessions.Session ses, Sessions.Session busy) {
            return busy == null && ses.running && OnPhone.chat(ses);
        }

        /**
         * A model on this phone at work for this chat (loading, reading the request, writing): the card is live, in
         * place of the running line's words, with the same Stop. busy: the team's member at work (its line stays);
         * next: Auto's Next shows (the line stays); asking: a card waits for the user in the chat. Says if it is live.
         */
        boolean paint(Sessions.Session ses, Sessions.Session busy, boolean next, boolean asking) {
            if (!ses.id.equals(chat)) { // (another chat shown in the same place: its own fold, and nothing kept)
                chat = ses.id;
                shown = false;
            }
            boolean mine = reads(ses, busy);
            OnPhone.Progress p = mine ? OnPhone.progress(c) : null;
            // (its own request's progress: while another chat's is answered, this one waits and keeps its line)
            // (by what the engine itself says it does, not by the chat's last step: after a phone step the engine
            // reads the step's result, a screen of 800 tokens on a warm phone took over two minutes, and the card
            // stood dimmed on its old numbers as if nothing ran)
            boolean live = live(ses, p, next);
            // Between the model's turns (a tool runs, a card waits) the card stays with its last numbers, dimmed,
            // under the step's own line: it went away at every tool call and came back at the next answer, a card
            // that flickered through a task of ten steps.
            // (not while a card waits for the user: the dimmed card, the background picture and the question together
            // were taller than the screen, and the question's buttons were below its edge until the picture was closed)
            boolean kept = !live && shown && p != null && !asking;
            waiting(kept);
            // (before update, which asks whether it is folded: a card made while the model writes hasn't been folded yet)
            boolean folded = folded(ses.id);
            if (foldedDrawn == null || foldedDrawn != folded) fold(folded); // (folded or opened in the other place)
            if (live) update(p);
            if (live && "writing".equals(p.phase)) title.setText(writes(c, ses));
            shown = live || kept || (asking && shown);
            // Between requests the slim working line already says what is happening and has Stop.
            view.setVisibility(live || kept && !folded ? View.VISIBLE : View.GONE);
            return live;
        }

        /** Between the model's turns: the last numbers stay, dimmed, under a title that says so. */
        void waiting(boolean on) {
            if (on) title.setText(R.string.engine_title_between);
            view.setAlpha(on ? 0.55f : 1f);
            // (the step's own line above has the Stop then: two Stop buttons stood in the card)
            stopBtn.setVisibility(on ? View.GONE : View.VISIBLE);
            // (its fold stays: it is the only one, the chat's slim line has none)
            if (on) note.setVisibility(View.GONE);
        }

        void update(OnPhone.Progress p) {
            boolean loading = "loading".equals(p.phase), writing = "writing".equals(p.phase), reading = !loading && !writing;
            int soFar = (int) p.seconds;
            bar.setVisibility(reading ? View.VISIBLE : View.GONE);
            legend.setVisibility(reading ? View.VISIBLE : View.GONE);
            wide.setVisibility(writing ? View.VISIBLE : View.GONE);
            tiles.setVisibility(loading ? View.GONE : View.VISIBLE);
            time.view.setVisibility(reading ? View.VISIBLE : View.GONE);
            small.setVisibility(reading ? View.VISIBLE : View.GONE);
            reusedBar.setVisibility(writing ? View.VISIBLE : View.GONE);
            if (loading) {
                title.setText(R.string.engine_title_loading);
                under.setText(R.string.engine_loading_info);
                under.setVisibility(View.VISIBLE);
                ring.set(0, 0);
                lead(Rules.Rule.duration(c, Math.max(1, soFar)), true);
            } else if (reading) {
                int total = Math.max(1, p.total), reused = Math.min(p.reused, p.done), read = p.done - reused;
                title.setText(R.string.engine_title_reading);
                under.setVisibility(View.GONE);
                ring.set((float) reused / total, (float) read / total);
                lead((int) Math.floor(100.0 * p.done / total) + "%", true);
                bar.set(new float[]{(float) reused / total, (float) read / total, (float) (total - p.done) / total},
                        new int[]{Theme.withAlpha(ACCENT, 0x73), ACCENT, CARD2});
                legendText[0].setText(c.getString(R.string.engine_saved, whole(reused)));
                legendText[1].setText(c.getString(R.string.engine_read, whole(read)));
                legendText[2].setText(c.getString(R.string.engine_left, whole(total - p.done)));
                speed.label.setText(R.string.engine_speed);
                speed.value.setText(valueUnit(c, num(p.tps, 1), c.getString(R.string.engine_unit_tps)));
                small.set(p.speeds);
                int left = p.tps > 0 ? (int) Math.round((total - p.done) / p.tps) : 0;
                time.label.setText(R.string.engine_time_left);
                time.value.setText(left > 0 ? Rules.Rule.duration(c, left) : "…");
                time.sub.setText(c.getString(R.string.engine_so_far, Rules.Rule.duration(c, Math.max(1, soFar))));
            } else {
                title.setText(R.string.engine_title_writing);
                under.setText(c.getString(R.string.engine_tokens_in, whole(p.done), Rules.Rule.duration(c, Math.max(1, soFar))));
                under.setVisibility(View.VISIBLE);
                // (a speed has no end to reach: a ring around it would say nothing)
                android.text.SpannableString s = new android.text.SpannableString(num(p.tps, 1) + "\n" + c.getString(R.string.engine_unit_tps));
                int cut = s.toString().indexOf('\n');
                s.setSpan(new android.text.style.RelativeSizeSpan(1.3f), 0, cut, 0);
                s.setSpan(new android.text.style.RelativeSizeSpan(0.85f), cut, s.length(), 0);
                s.setSpan(new android.text.style.ForegroundColorSpan(MUTED), cut, s.length(), 0);
                lead(s, false);
                wide.set(p.speeds);
                boolean known = p.prompt > 0;
                speed.view.setVisibility(known ? View.VISIBLE : View.GONE);
                if (known && p.context > 0) { // how much of the model's window the request and its answer take
                    float full = Math.min(1f, (float) (p.prompt + p.done) / p.context);
                    speed.label.setText(R.string.chat_context);
                    speed.value.setText(c.getString(R.string.chat_context_full, Math.round(100 * full)));
                    reusedBar.set(new float[]{full, 1 - full}, new int[]{full >= 0.8f ? WARN : ACCENT, Theme.blend(TEXT, CARD2, 0.12f)});
                } else if (known) {
                    float part = Math.min(1f, (float) p.reused / p.prompt);
                    speed.label.setText(R.string.engine_reused_label);
                    speed.value.setText(valueUnit(c, String.valueOf(Math.round(100 * part)), "%"));
                    reusedBar.set(new float[]{part, 1 - part}, new int[]{ACCENT, Theme.blend(TEXT, CARD2, 0.12f)});
                }
            }
            if (reading) speed.view.setVisibility(View.VISIBLE);
            if (!loading) {
                boolean has = !Double.isNaN(p.skin);
                phone.view.setVisibility(has ? View.VISIBLE : View.GONE);
                if (has) {
                    phone.value.setText(valueUnit(c, num(p.skin, 1), "°C"));
                    heat.set(p.skin, p.limit);
                }
            }
            status = new Status(c, p);
            boolean warm = status.warm;
            String n = status.note;
            summary.setText(status.line);
            summary.setTextColor(warm || p.cooling ? WARN : TEXT);
            summary.setContentDescription(summary.getText() + (reading ? ", " + lead.getText() : "") + (n.isEmpty() ? "" : ", " + n));
            note.setText(n);
            note.setVisibility(n.isEmpty() || view.getAlpha() < 1f ? View.GONE : View.VISIBLE);
        }
    }

    // ------------------------------------------------------------------ temperature, with the limit's slider

    /**
     * The phone's temperature on its scale, and how warm it may get (the engine slows 6 °C below, pauses at it). For an
     * engine that does neither, the temperature alone (see temperatureOnly).
     */
    static final class HeatCard {
        private boolean held;
        final LinearLayout view;
        private final Context c;
        private final TextView value, slows, pauses, limitText;
        private final Heat heat;
        private double skin = Double.NaN;
        private boolean cooling;
        /** The marks and the slider: what only means something for an engine that goes by the limit. */
        private final View[] limits;
        private boolean limited = true;

        HeatCard(Context c, int bg) {
            this.c = c;
            view = column(c);
            view.setBackground(rounded(c, bg, 18));
            view.setPaddingRelative(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 10));
            LinearLayout head = row(c);
            head.addView(text(c, c.getString(R.string.heat_title), 12, MUTED), weight1());
            value = single(text(c, "", 16, TEXT));
            value.setTypeface(sans(c, 600));
            head.addView(value);
            view.addView(head, full());
            heat = new Heat(c);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 16));
            hp.topMargin = dp(c, 8);
            view.addView(heat, hp);
            LinearLayout marks = row(c);
            slows = text(c, "", 11, MUTED);
            marks.addView(slows, weight1());
            pauses = text(c, "", 11, MUTED);
            marks.addView(pauses);
            view.addView(marks, gap(c, 6));
            View line = new View(c);
            line.setBackgroundColor(LINE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 1));
            lp.topMargin = dp(c, 12);
            view.addView(line, lp);
            LinearLayout sh = row(c);
            sh.addView(text(c, c.getString(R.string.heat_slider), 13, TEXT2), weight1());
            limitText = single(text(c, "", 16, TEXT));
            limitText.setTypeface(sans(c, 600));
            sh.addView(limitText);
            view.addView(sh, gap(c, 12));
            SeekBar sb = protect(new SeekBar(c)); // the user's own setting: an agent never moves it
            sb.setMax(10);
            sb.setProgress(OnPhone.skinLimit(c) - 45);
            sb.setProgressTintList(android.content.res.ColorStateList.valueOf(AMBER));
            sb.setThumbTintList(android.content.res.ColorStateList.valueOf(AMBER));
            sb.setContentDescription(c.getString(R.string.heat_slider));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    OnPhone.setSkinLimit(c, 45 + progress);
                    paint();
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                    held = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                    held = false;
                }
            });
            view.addView(sb, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 44)));
            LinearLayout ends = row(c);
            ends.addView(text(c, c.getString(R.string.heat_cooler), 11, MUTED), weight1());
            ends.addView(text(c, c.getString(R.string.heat_warmer), 11, MUTED));
            view.addView(ends, full());
            limits = new View[]{marks, line, sh, sb, ends};
            paint();
        }

        /** The engine at work neither slows down nor pauses by the limit: no marks and no slider that would do nothing. */
        void temperatureOnly(boolean on) {
            if (on != limited) return;
            limited = !on;
            for (View v : limits) v.setVisibility(on ? View.GONE : View.VISIBLE);
        }

        /** p null: no model is loaded (the temperature isn't known then: only the limit shows). */
        void update(OnPhone.Progress p) {
            // (the Models page's card is Qwen4's: another engine's temperature isn't told there, its limit isn't kept)
            skin = p == null || limited && p.limit <= 0 ? Double.NaN : p.skin;
            cooling = p != null && p.cooling;
            paint();
        }

        private void paint() {
            int limit = OnPhone.skinLimit(c);
            heat.set(skin, limited ? limit : 0);
            slows.setText(c.getString(R.string.heat_slows, limit - 6));
            pauses.setText(c.getString(R.string.heat_pauses, limit));
            limitText.setText(valueUnit(c, String.valueOf(limit), "°C"));
            if (Double.isNaN(skin)) {
                value.setText("");
                return;
            }
            if (!limited) {
                value.setText(valueUnit(c, num(skin, 1), "°C"));
                return;
            }
            String word = c.getString(cooling || skin >= limit ? R.string.heat_state_pause
                    : skin >= limit - 6 ? R.string.heat_state_warm : R.string.heat_state_cool);
            value.setText(valueUnit(c, num(skin, 1), "°C · " + word));
        }
    }

    // ------------------------------------------------------------------ the Running now sheet's panel

    /** The sheet's view of the model at work: where it is, the request as a ring, the speed over time, the temperature. */
    static final class Panel {
        final LinearLayout view;
        private final Context c;
        private final TextView name, where, pct, under, requestLabel, speedValue;
        private final Ring ring;
        private final TextView[] rows = new TextView[3];
        private final LinearLayout ringCard, speedCard;
        private final Spark spark;
        private final HeatCard heat;

        /** A finger is on the temperature slider: the sheet keeps this panel until it lifts. */
        boolean held() {
            return heat.held;
        }

        Panel(Context c) {
            this.c = c;
            view = column(c);
            LinearLayout head = row(c);
            name = single(text(c, "", 15, TEXT));
            name.setTypeface(sans(c, 500));
            head.addView(name, weight1());
            where = single(text(c, "", 12, ACCENT_TEXT));
            where.setTypeface(sans(c, 600));
            where.setBackground(rounded(c, ACCENT_SOFT, 12));
            where.setPaddingRelative(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
            head.addView(where);
            view.addView(head, full());

            ringCard = row(c);
            ringCard.setBackground(rounded(c, CARD2, 18));
            ringCard.setPaddingRelative(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
            FrameLayout rf = new FrameLayout(c);
            ring = new Ring(c);
            rf.addView(ring, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            LinearLayout mid = column(c);
            mid.setGravity(Gravity.CENTER_HORIZONTAL);
            pct = single(text(c, "", 26, TEXT));
            pct.setTypeface(sans(c, 700));
            pct.setLetterSpacing(-0.02f);
            mid.addView(pct);
            under = single(text(c, "", 11, MUTED));
            mid.addView(under);
            rf.addView(mid, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            ringCard.addView(rf, new LinearLayout.LayoutParams(dp(c, 108), dp(c, 108)));
            LinearLayout list = column(c);
            list.setPaddingRelative(dp(c, 16), 0, 0, 0);
            requestLabel = text(c, "", 12, MUTED);
            list.addView(requestLabel);
            int[] labels = {R.string.engine_from_saved, R.string.engine_read_now, R.string.engine_left_to_read};
            int[] dots = {Theme.withAlpha(ACCENT, 0x73), ACCENT, MUTED};
            for (int i = 0; i < 3; i++) {
                LinearLayout r = row(c);
                r.addView(square(c, dots[i], i == 2));
                r.addView(single(text(c, c.getString(labels[i]), 13, TEXT2)), weight1());
                rows[i] = single(text(c, "", 13, TEXT));
                rows[i].setTypeface(sans(c, 600));
                r.addView(rows[i]);
                list.addView(r, gap(c, 8));
            }
            ringCard.addView(list, weight1());
            view.addView(ringCard, gap(c, 14));

            speedCard = column(c);
            speedCard.setBackground(rounded(c, CARD2, 18));
            speedCard.setPaddingRelative(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 12));
            LinearLayout sh = row(c);
            sh.addView(text(c, c.getString(R.string.engine_speed_recent), 12, MUTED), weight1());
            speedValue = single(text(c, "", 16, TEXT));
            speedValue.setTypeface(sans(c, 600));
            sh.addView(speedValue);
            speedCard.addView(sh, full());
            spark = new Spark(c, true);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 60));
            sp.topMargin = dp(c, 6);
            speedCard.addView(spark, sp);
            view.addView(speedCard, gap(c, 12));

            heat = new HeatCard(c, CARD2);
            view.addView(heat.view, gap(c, 12));
        }

        void update(OnPhone.Progress p, String runningOn) {
            boolean loading = "loading".equals(p.phase), writing = "writing".equals(p.phase);
            name.setText(runningOn == null ? c.getString(R.string.onphone_work_title) : runningOn);
            where.setVisibility(View.GONE); // (runningOn says the model and where it runs in one phrase)
            ringCard.setVisibility(loading ? View.GONE : View.VISIBLE);
            speedCard.setVisibility(loading || p.speeds.length < 2 ? View.GONE : View.VISIBLE);
            if (!loading) {
                int total = writing ? p.prompt : p.total, done = writing ? total : p.done;
                int reused = Math.min(p.reused, done), read = done - reused;
                if (total > 0) {
                    ring.set((float) reused / total, (float) read / total);
                    requestLabel.setText(c.getString(R.string.engine_request, whole(total)));
                } else {
                    ring.set(0, 0);
                    requestLabel.setText("");
                }
                rows[0].setText(whole(reused));
                rows[1].setText(whole(read));
                rows[2].setText(whole(Math.max(0, total - done)));
                if (writing) {
                    pct.setText(whole(p.done));
                    under.setText(R.string.engine_tokens_written);
                } else {
                    pct.setText(valueUnit(c, String.valueOf((int) Math.floor(100.0 * p.done / Math.max(1, p.total))), "%"));
                    int left = p.tps > 0 ? (int) Math.round((p.total - p.done) / p.tps) : 0;
                    under.setText(left > 0 ? c.getString(R.string.engine_time_left_short, Rules.Rule.duration(c, left)) : "");
                }
                speedValue.setText(valueUnit(c, num(p.tps, 1), c.getString(R.string.engine_unit_tps)));
                spark.set(p.speeds);
            }
            heat.temperatureOnly(p.limit <= 0);
            heat.update(p);
            heat.view.setVisibility(p.limit <= 0 && Double.isNaN(p.skin) ? View.GONE : View.VISIBLE);
        }
    }

    // ------------------------------------------------------------------ "Get ready now"

    /**
     * Qwen4's saved starts on the Models page: one row per kind of chat (the phone tools only, or with Linux tools as
     * well: the two have different instructions, so each has a saved start of its own), each with its state and a
     * Preload button; the one being read shows its progress, speed and time left, with Stop.
     */
    static final class ReadyCard {
        final LinearLayout view;
        private final Context c;
        private final int track;
        private String shown = "";
        private TextView pct, facts;
        private SegBar bar;

        ReadyCard(Context c, int bg) {
            this.c = c;
            track = bg == CARD2 ? CARD : CARD2;
            view = column(c);
            view.setBackground(rounded(c, bg, 18));
            view.setPaddingRelative(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
            update();
        }

        private void kind(boolean dev, boolean has, int going) {
            boolean mine = going == (dev ? 1 : 0);
            LinearLayout r = row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(tintTile(c, dev ? R.drawable.ms_terminal : R.drawable.ms_smartphone, dev ? AMBER : ACCENT));
            LinearLayout words = column(c);
            words.addView(single(title(c, c.getString(dev ? R.string.preload_build : R.string.preload_phone), 15)));
            TextView state = single(text(c, c.getString(mine ? R.string.preload_going : has ? R.string.preload_yes : R.string.preload_no), 13,
                    mine ? ACCENT : has ? OK : MUTED));
            words.addView(state);
            r.addView(words, weight1());
            if (mine) {
                pct = single(text(c, "", 22, TEXT));
                pct.setTypeface(sans(c, 700));
                r.addView(pct);
            } else if (going < 0) {
                Button go = protect(button(c, c.getString(has ? R.string.preload_again : R.string.preload_now), !has));
                go.setOnClickListener(v -> {
                    if (OnPhone.busy()) {
                        android.widget.Toast.makeText(c, R.string.ready_busy, android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    WarmUp.now(c, dev);
                    view.postDelayed(this::update, 300);
                });
                r.addView(go, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 40)));
            }
            view.addView(r, gap(c, 14));
            if (!mine) return;
            bar = new SegBar(c);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 10));
            bp.topMargin = dp(c, 12);
            view.addView(bar, bp);
            facts = text(c, "", 13, TEXT2); // time left (or that it pauses to cool) · tokens read of all · speed
            view.addView(facts, gap(c, 10));
            Button stop = protect(button(c, c.getString(R.string.chat_stop), false));
            stop.setTextColor(ERR);
            stop.setBackground(rounded(c, ERR_SOFT, 14));
            stop.setOnClickListener(v -> WarmUp.stop(c));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 46));
            sp.topMargin = dp(c, 12);
            view.addView(stop, sp);
        }

        /** Once a second while the page shows. */
        void update() {
            int going = WarmUp.running() ? (WarmUp.dev() ? 1 : 0) : -1;
            boolean[] has = OnPhone.preloaded(c);
            String problem = going < 0 ? WarmUp.problem() : "";
            String state = going + " " + has[0] + " " + has[1] + " " + problem;
            if (!state.equals(shown)) {
                shown = state;
                view.removeAllViews();
                pct = null;
                bar = null;
                facts = null;
                view.addView(title(c, c.getString(R.string.preload_title), 16), full());
                view.addView(text(c, c.getString(R.string.preload_info), 13, TEXT2), gap(c, 6));
                kind(false, has[0], going);
                kind(true, has[1], going);
                if (!problem.isEmpty()) view.addView(text(c, c.getString(R.string.preload_problem, problem), 13, ERR), gap(c, 14));
                view.addView(text(c, c.getString(going < 0 ? R.string.preload_auto : R.string.ready_takeover), 12, MUTED), gap(c, 14));
            }
            if (going >= 0 && pct != null) {
                OnPhone.Progress p = OnPhone.progress(c);
                boolean reading = p != null && ("reading".equals(p.phase) || "preparing".equals(p.phase)) && p.total > 0;
                if (reading) {
                    float part = (float) p.done / p.total;
                    pct.setText(valueUnit(c, String.valueOf((int) Math.floor(100 * part)), "%"));
                    bar.set(new float[]{part, 1 - part}, new int[]{ACCENT, track});
                    // (how long it takes first; the tokens and the speed after it show that it goes on)
                    String f = c.getString(R.string.ready_tokens, whole(p.done), whole(p.total));
                    if (p.cooling) f = c.getString(R.string.heat_state_pause) + " · " + f;
                    else if (p.tps > 0) {
                        f += " · " + num(p.tps, 1) + " " + c.getString(R.string.engine_unit_tps);
                        int left = (int) Math.round((p.total - p.done) / p.tps);
                        if (left > 0) f = c.getString(R.string.engine_time_left_short, Rules.Rule.duration(c, left)) + " · " + f;
                    }
                    facts.setText(f);
                } else {
                    pct.setText("…");
                    bar.set(new float[]{0, 1}, new int[]{ACCENT, track});
                    facts.setText(R.string.onphone_prepare_starting);
                }
            }
        }
    }
}
