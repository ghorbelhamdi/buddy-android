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
        private boolean base, area;

        /** With a tint under the line. */
        Spark area() {
            area = true;
            return this;
        }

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
            if (area) {
                path.lineTo(lx, h);
                path.lineTo(pad, h);
                path.close();
                fill.setColor(0xff000000);
                fill.setShader(new android.graphics.LinearGradient(0, 0, 0, h, Theme.withAlpha(ACCENT, 0x48), Theme.withAlpha(ACCENT, 0), android.graphics.Shader.TileMode.CLAMP));
                c.drawPath(path, fill);
                fill.setShader(null);
            }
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
        final boolean warm, loading, reading;
        final String note, line;

        Status(Context c, OnPhone.Progress p) {
            loading = "loading".equals(p.phase);
            reading = !loading && !"writing".equals(p.phase);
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
            foldBtn = iconButton(c, R.drawable.ms_expand_more, c.getString(R.string.work_hide), TEXT2);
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
            foldBtn.setImageResource(on ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
            foldBtn.setContentDescription(c.getString(on ? R.string.work_show : R.string.work_hide));
        }

        /** paint reads the engine's progress for the chat: its own run on a model on this phone. */
        static boolean live(Sessions.Session ses, OnPhone.Progress p, boolean next) {
            return p != null && OnPhone.busy()
                    && !"idle".equals(p.phase) && !"preparing".equals(p.phase)
                    && ("loading".equals(p.phase) || OnPhone.serving(ses.id)) && !next;
        }

        /** What the model reads now: what the user wrote, or once it has done something in this run, what came of that. */
        static String readsWhat(Context c, Sessions.Session ses) {
            for (int i = ses.messages.size() - 1; i >= 0 && ses.messages.get(i).madeAt >= ses.runFrom; i--)
                if (ses.messages.get(i).work != null) return c.getString(R.string.engine_title_result);
            return c.getString(R.string.engine_title_reading);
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
            EngineUi.Status now = live ? status : null;
            if (now != null && !now.loading) title.setText(now.reading ? readsWhat(c, ses) : writes(c, ses));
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

    // ------------------------------------------------------------------ Preload

    /** How far the preload that runs has read (0 to 1), or -1 while the model is still starting. */
    private static float preloaded(OnPhone.Progress p) {
        boolean reading = p != null && ("reading".equals(p.phase) || "preparing".equals(p.phase)) && p.total > 0;
        return reading ? Math.min(1, (float) p.done / p.total) : -1;
    }

    /** The thin line between two rows of an open model. */
    static View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        return v;
    }

    /** The round button at the end of a model's row: an icon on a disc, or how far something is as a ring. */
    static final class Dot extends FrameLayout {
        private final Ring ring;
        private final android.widget.ImageView mark;
        private final TextView pct;

        Dot(Context c) {
            super(c);
            FrameLayout.LayoutParams in = new FrameLayout.LayoutParams(dp(c, 40), dp(c, 40), Gravity.CENTER);
            ring = new Ring(c).thin(3);
            addView(ring, in);
            pct = single(title(c, "", 12));
            pct.setTextColor(ACCENT_TEXT);
            addView(pct, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            mark = new android.widget.ImageView(c);
            mark.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            mark.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
            addView(mark, in);
            setForeground(c.getDrawable(ripple(c, true)));
        }

        void icon(int res, int color, int disc) {
            turn(false);
            ring.setVisibility(GONE);
            pct.setVisibility(GONE);
            mark.setVisibility(VISIBLE);
            mark.setImageResource(res);
            mark.setColorFilter(color);
            mark.setBackground(rounded(getContext(), disc, 20));
        }

        /** part < 0: it hasn't begun. */
        void part(float part) {
            mark.setVisibility(GONE);
            ring.setVisibility(VISIBLE);
            pct.setVisibility(VISIBLE);
            // (while the model starts there is nothing to count: a short arc goes round)
            ring.set(0, part < 0 ? 0.22f : part);
            pct.setText(part < 0 ? "" : String.valueOf((int) Math.floor(100 * part)));
            turn(part < 0);
        }

        private android.animation.ObjectAnimator turning;

        private void turn(boolean on) {
            if (on == (turning != null)) return;
            if (on) {
                turning = android.animation.ObjectAnimator.ofFloat(ring, View.ROTATION, 0, 360);
                turning.setDuration(1400);
                turning.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                turning.setInterpolator(new android.view.animation.LinearInterpolator());
                if (isAttachedToWindow()) turning.start();
            } else {
                turning.cancel();
                turning = null;
                ring.setRotation(0);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (turning != null) turning.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (turning != null) turning.cancel(); // (nothing goes on turning on a page that is gone)
            super.onDetachedFromWindow();
        }
    }

    /** Starts this preload; false (and it says why) while the model answers a chat. */
    private static void preload(Context c, String model, boolean dev) {
        if (OnPhone.busy()) android.widget.Toast.makeText(c, R.string.ready_busy, android.widget.Toast.LENGTH_LONG).show();
        else WarmUp.now(c, dev, model);
    }

    /** A speed: "34 tok/s", "7.1 tok/s". */
    static String speed(Context c, double tps) {
        return c.getString(R.string.onphone_work_speed, num(tps, tps < 9.95 ? 1 : 0));
    }

    private static TextView bigSpeed(Context c, int size) {
        TextView t = single(title(c, "", size));
        t.setFontFeatureSettings("tnum"); // (the digits keep their places while it changes)
        return t;
    }

    private static void setSpeed(TextView t, double tps) {
        Context c = t.getContext();
        t.setText(tps > 0 ? valueUnit(c, num(tps, tps < 9.95 ? 1 : 0), c.getString(R.string.engine_unit_tps)) : "–");
    }

    /** How fast a model last wrote and read, side by side in its open row; null when neither is known. */
    static View lastSpeeds(Context c, LastSpeed s) {
        if (s.writing <= 0 && s.reading <= 0) return null;
        LinearLayout r = row(c);
        r.setPaddingRelative(0, dp(c, 6), 0, dp(c, 14));
        for (int i = 0; i < 2; i++) {
            LinearLayout one = column(c);
            TextView t = bigSpeed(c, 22);
            setSpeed(t, i == 0 ? s.writing : s.reading);
            one.addView(t);
            one.addView(text(c, c.getString(i == 0 ? R.string.engine_writing_short : R.string.engine_reading_short), 13, MUTED));
            r.addView(one, weight1());
        }
        return r;
    }

    /**
     * What a model on the phone does now, in its row: what for and how fast, with the speed of the last minutes; else its
     * size and how fast it last wrote.
     */
    static final class WorkRow {
        /** Under the row's head: only while it works. */
        final LinearLayout view;
        /** In the head, in the Preload button's place while it answers a chat. */
        final android.widget.Button stop;
        private final Context c;
        private final OnPhone.Model model;
        private final TextView sub, value, caption;
        private final Spark spark;
        private final Runnable changed;
        private String phase = "";
        private double tps;
        private long seen;
        private boolean working;

        /** changed: after every look (what else the row shows depends on it). */
        WorkRow(Context c, OnPhone.Model model, TextView sub, Runnable changed) {
            this.c = c;
            this.model = model;
            this.sub = sub;
            this.changed = changed;
            stop = protect(button(c, c.getString(R.string.chat_stop), false)); // (an agent doesn't stop another's chat)
            stop.setContentDescription(c.getString(R.string.chat_stop) + ", " + model.name);
            view = row(c);
            view.setGravity(Gravity.BOTTOM);
            view.setPaddingRelative(dp(c, 66), 0, dp(c, 12), dp(c, 14));
            LinearLayout words = column(c);
            value = bigSpeed(c, 30);
            words.addView(value);
            caption = text(c, "", 13, MUTED);
            words.addView(caption);
            view.addView(words, weight1());
            spark = new Spark(c, false).area();
            view.addView(spark, new LinearLayout.LayoutParams(dp(c, 150), dp(c, 52)));
            update(OnPhone.progress(c));
        }

        boolean working() {
            return working;
        }

        void update(OnPhone.Progress p) {
            boolean preload = WarmUp.running() && model.id.equals(WarmUp.model());
            boolean now = preload || model.id.equals(OnPhone.atWork());
            long t = android.os.SystemClock.elapsedRealtime();
            if (now) seen = t;
            // (between two requests of a task there are moments without one: the row stays as it is)
            boolean on = now || working && t - seen < 4000;
            if (on && now) {
                String is = p == null ? "" : p.phase;
                boolean moves = "reading".equals(is) || "preparing".equals(is) || "writing".equals(is);
                if (moves && !is.equals(phase)) tps = 0;
                if (moves) phase = is;
                if ("loading".equals(is)) phase = is;
                if (moves && p.tps > 0) tps = p.tps;
                sub.setText(preload ? R.string.preload_going : R.string.onphone_answering);
                boolean loading = "loading".equals(phase) || phase.isEmpty();
                if (loading) value.setText("–");
                else setSpeed(value, tps);
                caption.setText(p != null && p.cooling ? R.string.engine_note_cooling : loading ? R.string.engine_title_loading
                        : "writing".equals(phase) ? R.string.engine_writing_short : R.string.engine_reading_short);
                // (one or two points are no line yet)
                spark.setVisibility(!loading && p != null && p.speeds.length > 2 ? View.VISIBLE : View.INVISIBLE);
                if (p != null) spark.set(p.speeds);
                String chat = preload ? null : OnPhone.servedChat();
                stop.setVisibility(chat == null ? View.GONE : View.VISIBLE);
                stop.setOnClickListener(chat == null ? null : v -> {
                    Sessions.Session s = ChatHub.get(c).sessions.find(chat);
                    if (s != null) ChatHub.get(c).stop(s);
                });
            }
            if (!on) {
                double last = OnPhone.lastSpeed(c, model.id).writing;
                String size = android.text.format.Formatter.formatShortFileSize(c, model.size);
                sub.setText(last > 0 ? size + " · " + speed(c, last) : size);
                stop.setVisibility(View.GONE);
                phase = "";
                tps = 0;
            }
            view.setVisibility(on ? View.VISIBLE : View.GONE);
            working = on;
            settle();
        }

        /** What else the row shows goes by this. */
        void settle() {
            if (changed != null) changed.run();
        }
    }

    /**
     * A model's Preload button: a bolt (a tap preloads it for the kind of chat it was last used in), how far it is, or a
     * tick. While it runs or is done, a tap opens the model's row, where the other kind and Stop are.
     */
    static final class ReadyDot {
        final Dot view;
        private final Context c;
        private final OnPhone.Model model;
        private String shown = "";

        ReadyDot(Context c, OnPhone.Model model, Runnable open) {
            this.c = c;
            this.model = model;
            view = protect(new Dot(c));
            view.setOnClickListener(v -> {
                boolean[] has = OnPhone.preloaded(c, model.id);
                if (WarmUp.running() || has[0] || has[1]) {
                    open.run();
                    return;
                }
                preload(c, model.id, ChatHub.get(c).usedWithLinux(model.id));
                update();
            });
            update();
        }

        /** Once a second while the page shows. */
        void update() {
            boolean going = WarmUp.running() && model.id.equals(WarmUp.model());
            boolean[] has = going ? new boolean[2] : OnPhone.preloaded(c, model.id);
            float part = going ? preloaded(OnPhone.progress(c)) : -1;
            boolean done = !going && (has[0] || has[1]);
            String says = done ? c.getString(R.string.preload_yes) : !going ? c.getString(R.string.preload_now)
                    : c.getString(R.string.preload_going) + (part < 0 ? "" : " " + (int) Math.floor(100 * part) + "%");
            if (says.equals(shown)) return;
            shown = says;
            if (going) view.part(part);
            else if (done) view.icon(R.drawable.ms_check, OK, Theme.withAlpha(OK, 0x29));
            else view.icon(R.drawable.bd_bolt, TEXT, CARD2);
            view.setContentDescription(says + ", " + model.name);
        }
    }

    /**
     * A model's saved starts, in its open row: a line for each kind of chat (the phone tools only, or with Linux tools as
     * well: the two have different instructions, so each has a saved start of its own). At its end what a tap does, or
     * that it is there.
     */
    static final class ReadyRows {
        final LinearLayout view;
        private final Context c;
        private final String model;
        private String shown = "";
        private TextView at;

        ReadyRows(Context c, String model) {
            this.c = c;
            this.model = model;
            view = column(c);
            update();
        }

        private void kind(boolean dev, boolean has, int going) {
            boolean mine = going == (dev ? 1 : 0);
            view.addView(line(c));
            LinearLayout r = protect(row(c));
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(dp(c, 48));
            String kind = c.getString(dev ? R.string.preload_build : R.string.preload_phone);
            r.addView(text(c, kind, 14, TEXT), weight1());
            TextView end = single(title(c, c.getString(has ? R.string.preload_yes : R.string.preload_now), 14));
            end.setTextColor(mine ? ACCENT_TEXT : has ? OK : going < 0 ? TEXT : MUTED);
            r.addView(end);
            if (mine) {
                at = end;
                r.setOnClickListener(v -> WarmUp.stop(c));
            } else if (going < 0 && !has) {
                r.setOnClickListener(v -> {
                    preload(c, model, dev);
                    update();
                });
            }
            if (r.hasOnClickListeners()) r.setBackgroundResource(ripple(c, false));
            view.addView(r, full());
        }

        /** Once a second while the row is open. */
        void update() {
            boolean mine = model.equals(WarmUp.model());
            int going = WarmUp.running() ? !mine ? 2 : WarmUp.dev() ? 1 : 0 : -1; // (2: another model's)
            boolean[] has = OnPhone.preloaded(c, model);
            String problem = going < 0 && mine ? WarmUp.problem() : "";
            String state = going + " " + has[0] + " " + has[1] + " " + problem;
            if (!state.equals(shown)) {
                shown = state;
                view.removeAllViews();
                at = null;
                kind(false, has[0], going);
                kind(true, has[1], going);
                if (!problem.isEmpty()) {
                    TextView t = text(c, c.getString(R.string.preload_problem, problem), 13, ERR);
                    t.setPaddingRelative(0, 0, 0, dp(c, 10));
                    view.addView(t, full());
                }
            }
            if (at == null) return;
            float part = preloaded(OnPhone.progress(c));
            at.setText((part < 0 ? "" : (int) Math.floor(100 * part) + "% · ") + c.getString(R.string.chat_stop));
        }
    }

    /** How warm the phone may get, as one line and a slider: the mark on it is how warm it is now. */
    static final class HeatRow {
        final LinearLayout view;
        private final Context c;
        private final TextView value;
        private final Bar bar;
        private static final int FROM = 35, LEAST = 45, MOST = 55;

        HeatRow(Context c) {
            this.c = c;
            view = column(c);
            view.setPaddingRelative(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 6));
            LinearLayout head = row(c);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(title(c, c.getString(R.string.onphone_heat), 15));
            value = text(c, "", 13, TEXT2);
            value.setGravity(Gravity.END);
            head.addView(value, weight1());
            view.addView(lead(head, icon(c, R.drawable.bd_thermo, TEXT2, 22)), full());
            bar = protect(new Bar(c)); // the user's own setting: an agent never moves it
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 40));
            p.setMarginStart(dp(c, 34 - 10)); // (the knob's half hangs over the line's ends)
            p.setMarginEnd(-dp(c, 10));
            view.addView(bar, p);
            view.setClipToPadding(false);
            view.setClipChildren(false);
            paint();
        }

        /** p null: no model is loaded, and the temperature isn't known. */
        void update(OnPhone.Progress p) {
            bar.now = p == null || p.limit <= 0 ? Double.NaN : p.skin;
            paint();
        }

        private void paint() {
            int limit = OnPhone.skinLimit(c);
            value.setText(Double.isNaN(bar.now) ? c.getString(R.string.onphone_heat_stop, limit)
                    : c.getString(R.string.onphone_heat_now, (int) Math.round(bar.now), limit));
            bar.setContentDescription(c.getString(R.string.onphone_heat) + ", " + value.getText());
            bar.invalidate();
        }

        /** 35 to 55 °C; the knob goes no lower than 45. */
        private final class Bar extends SeekBar {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            double now = Double.NaN;

            Bar(Context c) {
                super(c);
                setMax(MOST - FROM);
                setProgress(OnPhone.skinLimit(c) - FROM);
                setProgressDrawable(new android.graphics.drawable.ColorDrawable(0));
                setBackground(null);
                android.graphics.drawable.GradientDrawable knob = rounded(c, TEXT, 10);
                knob.setSize(dp(c, 20), dp(c, 20));
                setThumb(knob);
                setThumbOffset(0);
                setSplitTrack(false);
                setPadding(0, 0, 0, 0);
                setOnSeekBarChangeListener(new OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                        if (!fromUser) return;
                        if (progress < LEAST - FROM) s.setProgress(LEAST - FROM);
                        OnPhone.setSkinLimit(c, Math.max(LEAST, FROM + progress));
                        HeatRow.this.paint();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar s) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar s) {
                    }
                });
            }

            @Override
            protected void onDraw(Canvas g) {
                float half = dp(c, 10), from = half, to = getWidth() - half, y = getHeight() / 2f, thick = dp(c, 5) / 2f;
                boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                paint.setShader(new android.graphics.LinearGradient(rtl ? to : from, 0, rtl ? from : to, 0, ACCENT, AMBER, android.graphics.Shader.TileMode.CLAMP));
                g.drawRoundRect(new RectF(from, y - thick, to, y + thick), thick, thick, paint);
                paint.setShader(null);
                if (!Double.isNaN(now)) {
                    float at = (float) Math.max(0, Math.min(1, (now - FROM) / (MOST - FROM))), x = rtl ? to - at * (to - from) : from + at * (to - from);
                    float w = dp(c, 2), h = dp(c, 8), gap = dp(c, 3);
                    paint.setColor(CARD);
                    g.drawRect(x - w - gap, y - thick, x + w + gap, y + thick, paint);
                    paint.setColor(TEXT);
                    g.drawRoundRect(new RectF(x - w, y - h, x + w, y + h), w, w, paint);
                }
                super.onDraw(g);
            }
        }
    }
}
