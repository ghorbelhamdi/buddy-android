package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;

import static app.buddy.assistant.Ui.*;

/**
 * An agent's update as it goes (Account.update): the chat's agent chip shows it with a ring, and a tap on the chip (or
 * Show progress on the agent's page) opens this sheet: how much of it is done, the versions, a bar, one line that says
 * what goes on, Cancel and Hide. Hide only closes the sheet; the update goes on. Once it is over the sheet says how it
 * went. All it shows is what the update measured (UpdateProgress, linux/buddy-progress): with no size known the bar
 * moves without a share, and there is no percentage. A first install (Account.install) shows the same bar and line where it
 * was started (Status).
 */
final class UpdateSheet {
    private UpdateSheet() {
    }

    /** The update runs, or its last step (the agent's lists looked at again) does. */
    static boolean underWay(Account a) {
        if (a.updating) return true;
        // (that step ends when the agent's look does: a minute at most, should that look never come back)
        return a.updateStep == Account.MODELS && a.updateEndedAt == 0 && a.modelsAt != 0
                && SystemClock.elapsedRealtime() - a.modelsAt < 60_000;
    }

    static UpdateProgress.Look look(Context c, Account a) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        return a.progress.look(SystemClock.elapsedRealtime(), cm == null || cm.getActiveNetwork() != null);
    }

    /** "43%" in the phone's own way, or "" while no share is known. */
    static String percent(UpdateProgress.Look l) {
        // (never 100 while it goes on, and rounded down: 99.6 isn't there yet)
        return l.share < 0 ? "" : NumberFormat.getPercentInstance().format(Math.floor(l.share * 100 + 0.001) / 100);
    }

    /** What goes on now, in a few words. */
    static String what(Context c, Account a, UpdateProgress.Look l) {
        if (l.waiting) return c.getString(R.string.agent_update_waiting);
        switch (l.phase) {
            // (an install's own words for its first steps, up to "Downloading Codex…")
            case UpdateProgress.LINUX:
            case UpdateProgress.TOOLS: return a.detail;
            case UpdateProgress.FIND: return a.updating ? c.getString(R.string.account_update_checking, a.name()) : a.detail;
            case UpdateProgress.DOWNLOAD: return c.getString(R.string.agent_update_downloading);
            case UpdateProgress.PACKAGES: return c.getString(R.string.agent_update_packages);
            case UpdateProgress.CHECK:
            case UpdateProgress.LISTS: return c.getString(R.string.agent_update_step_check);
            default: return c.getString(R.string.agent_update_step_install);
        }
    }

    /** How much of that: "82 of 164 MB · 3.9 MB/s", "64 MB so far", "41 of 88 packages", or "". */
    static String howMuch(Context c, UpdateProgress.Look l) {
        switch (l.phase) {
            case UpdateProgress.TOOLS:
            case UpdateProgress.DOWNLOAD:
            case UpdateProgress.PACKAGES: {
                if (l.done == 0 && l.total == 0) return "";
                String s = l.total == 0 ? c.getString(R.string.agent_update_so_far, Formatter.formatShortFileSize(c, l.done))
                        // (in one unit where both are megabytes; Android's file sizes are decimal too)
                        : c.getString(R.string.agent_update_of, l.total < 1_000_000_000L && l.total >= 1_000_000
                                ? NumberFormat.getIntegerInstance().format(l.done / 1_000_000) : Formatter.formatShortFileSize(c, l.done),
                                Formatter.formatShortFileSize(c, l.total));
                return l.speed <= 0 || l.waiting ? s : s + " · " + c.getString(R.string.agent_update_speed, Formatter.formatShortFileSize(c, l.speed));
            }
            case UpdateProgress.PLACE:
                return l.total == 0 ? "" : c.getString(R.string.agent_update_count_packages, l.done, l.total);
            case UpdateProgress.INSTALL:
                return l.total == 0 ? "" : c.getString(R.string.agent_update_count_files, l.done, l.total);
            default: return "";
        }
    }

    /** Both, and the share, in one line (the web page). */
    static String line(Context c, Account a) {
        UpdateProgress.Look l = look(c, a);
        StringBuilder b = new StringBuilder(what(c, a, l));
        for (String s : new String[]{howMuch(c, l), percent(l)}) if (!s.isEmpty()) b.append(" · ").append(s);
        return b.toString();
    }

    /** Why Cancel can't stop it, or null when it can. */
    static String cantStop(Context c, Account a) {
        if (a.stopping()) return ""; // (Cancel was pressed: it is being stopped)
        if (!a.stoppable) return c.getString(R.string.agent_update_cant_stop, a.name());
        if (!a.updating || a.switching) return c.getString(R.string.agent_update_too_late);
        return null;
    }

    /** Where a piece without a share stands: it runs through every 1.6 s, or stays in place with animations off. */
    private static float moving() {
        return ValueAnimator.areAnimatorsEnabled() ? SystemClock.uptimeMillis() % 1600 / 1600f : 0.5f;
    }

    /** The ring in the agent chip: how much of the update is done, or a piece that goes round. */
    static final class Ring extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float done;
        private boolean waiting;

        Ring(Context c) {
            super(c);
            for (Paint p : new Paint[]{track, arc}) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(c, 2));
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            track.setColor(Theme.withAlpha(ACCENT, 0x40));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(UpdateProgress.Look l) {
            if (l.waiting == waiting && l.share >= 0 && Math.abs(l.share - done) < 0.002f) return;
            done = l.share;
            waiting = l.waiting;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = track.getStrokeWidth() / 2;
            box.set(w, w, getWidth() - w, getHeight() - w);
            c.drawOval(box, track);
            arc.setColor(waiting ? MUTED : ACCENT);
            if (done >= 0) c.drawArc(box, -90, 360 * done, false, arc);
            else {
                c.drawArc(box, -90 + 360 * moving(), 90, false, arc);
                if (!waiting && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation();
            }
        }
    }

    /** The bar: the same, in a line. */
    private static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final android.graphics.Path shape = new android.graphics.Path();
        private float done;
        private boolean waiting;

        Bar(Context c) {
            super(c);
            track.setColor(Theme.withAlpha(ACCENT, 0x33));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(UpdateProgress.Look l) {
            done = l.share;
            waiting = l.waiting;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = getHeight() / 2f, w = getWidth();
            box.set(0, 0, w, getHeight());
            c.drawRoundRect(box, r, r, track);
            fill.setColor(waiting ? MUTED : ACCENT);
            float from = 0, to = w * Math.min(1, done);
            if (done < 0) { // (a piece of it that moves through, cut off at the bar's round ends)
                shape.rewind();
                shape.addRoundRect(box, r, r, android.graphics.Path.Direction.CW);
                c.clipPath(shape);
                from = w * (-0.35f + 1.35f * moving());
                to = from + w * 0.35f;
            }
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            box.set(rtl ? w - to : from, 0, rtl ? w - from : to, getHeight());
            if (to > from) c.drawRoundRect(box, r, r, fill);
            if (done < 0 && !waiting && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation();
        }
    }

    /**
     * The update's share beside its title, the versions, the bar and the line under it, kept up while it is on screen.
     * An install's too, which has no versions to name.
     */
    static final class Status extends LinearLayout {
        private final Account a;
        private final LinearLayout head;
        private final TextView share, versions, what, much;
        private final Bar bar;
        private final Runnable tick = this::tick;

        /** title: the sheet's own ("Updating Codex"), or null where a page has its heading. */
        Status(Activity act, Account a, String title) {
            super(act);
            this.a = a;
            setOrientation(VERTICAL);
            head = row(act);
            head.setGravity(Gravity.CENTER_VERTICAL);
            versions = text(act, "", 14, TEXT2);
            head.addView(title == null ? versions : title(act, title, 20), weight1());
            share = title(act, "", 20);
            share.setFontFeatureSettings("tnum");
            head.addView(share);
            addView(head, full());
            if (title != null) {
                versions.setPaddingRelative(0, dp(act, 2), 0, 0);
                addView(versions, full());
            }
            bar = new Bar(act);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 8));
            bp.topMargin = dp(act, title == null ? 10 : 20);
            addView(bar, bp);
            LinearLayout line = row(act);
            what = text(act, "", 15, TEXT);
            much = text(act, "", 15, MUTED);
            much.setFontFeatureSettings("tnum");
            much.setGravity(Gravity.END);
            much.setPaddingRelative(dp(act, 12), 0, 0, 0);
            // (the numbers keep their line, the words before them wrap where both are long)
            line.addView(what, weight1());
            line.addView(much);
            LinearLayout.LayoutParams lp = full();
            lp.topMargin = dp(act, 12);
            addView(line, lp);
            paint();
        }

        private void paint() {
            UpdateProgress.Look l = look(getContext(), a);
            put(share, percent(l));
            put(versions, a.updateFrom.isEmpty() || a.updateTarget.isEmpty() || a.updateFrom.equals(a.updateTarget) ? a.updateFrom
                    : a.updateFrom + " → " + a.updateTarget);
            // (an install has nothing to say there until a share is known: no gap above the bar)
            head.setVisibility(a.updating || underWay(a) || share.length() > 0 ? VISIBLE : GONE);
            put(what, what(getContext(), a, l));
            put(much, howMuch(getContext(), l));
            bar.set(l);
        }

        private static void put(TextView t, String s) {
            if (!s.contentEquals(t.getText())) t.setText(s);
        }

        private void tick() {
            removeCallbacks(tick);
            if (!isAttachedToWindow() || a.step != Account.Step.INSTALLING && !underWay(a)) return;
            paint();
            postDelayed(tick, 500);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            tick();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(tick);
        }
    }

    /** Opens the progress of the agent's update (nothing when none runs). */
    static void show(Activity act, String agent) {
        final Account a = Account.of(agent);
        if (!underWay(a)) return;
        final int gen = a.updateGen; // (its Cancel is for this update only)
        final LinearLayout c = column(act);
        c.addView(new Status(act, a, act.getString(R.string.agent_updating, a.name())), full());
        TextView why = text(act, "", 13, MUTED);
        why.setPaddingRelative(0, dp(act, 10), 0, 0);
        c.addView(why, full());
        Button cancel = quiet(act, act.getString(R.string.agent_update_cancel));
        cancel.setTextColor(ERR);
        cancel.setBackground(rounded(act, ERR_SOFT, 24));
        Button hide = quiet(act, act.getString(R.string.agent_update_hide));
        c.addView(buttons(act, cancel, hide), gap(act, 24));
        // (only the user stops an update: agents that may tap Buddy's screens can't press these)
        final Dialog d = bottomSheet(act, protect(c));
        hide.setOnClickListener(v -> d.dismiss());
        final Runnable[] tick = new Runnable[1];
        final boolean[] asked = {false}; // (Cancel pressed, its answer not back yet)
        tick[0] = () -> {
            if (!d.isShowing()) return;
            if (a.updateGen != gen) { // (another update of it began meanwhile)
                d.dismiss();
                return;
            }
            c.removeCallbacks(tick[0]);
            if (!underWay(a)) {
                AgentUpdates.check(act);
                over(act, d, c, a);
                return;
            }
            String no = asked[0] ? "" : cantStop(act, a);
            cancel.setEnabled(no == null);
            cancel.setAlpha(no == null ? 1f : 0.4f);
            why.setText(no == null ? "" : no);
            why.setVisibility(no == null || no.isEmpty() ? View.GONE : View.VISIBLE);
            c.postDelayed(tick[0], 500);
        };
        cancel.setOnClickListener(v -> {
            // (at once: the stop itself looks through the phone's processes, off this thread)
            asked[0] = true;
            cancel.setEnabled(false);
            cancel.setAlpha(0.4f);
            a.stopUpdate(gen, ok -> { // (stopped: the sheet says so once what it left is gone)
                asked[0] = ok;
                if (!ok) tick[0].run(); // (too late after all: it says why)
            });
        });
        d.setOnDismissListener(x -> c.removeCallbacks(tick[0]));
        d.show();
        tick[0].run();
    }

    /** The update is over: how it went, in place of its progress. */
    private static void over(Activity act, Dialog d, LinearLayout c, Account a) {
        // (how the chats' line tells it, which also knows an update that left the older version there)
        boolean told = AgentUpdates.showing(a.agent) && AgentUpdates.over;
        boolean stopped = told ? AgentUpdates.stopped : a.stopped, failed = told ? AgentUpdates.failed : a.updateFailed;
        String why = told ? AgentUpdates.why : a.updateNote, now = a.version.isEmpty() ? a.updatedTo : a.version;
        boolean same = !stopped && !failed && !a.updateFrom.isEmpty() && a.updateFrom.equals(now);
        c.removeAllViews();
        LinearLayout head = row(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (!stopped && !failed) {
            head.addView(icon(act, R.drawable.ms_check, OK, 24));
            View s = new View(act);
            head.addView(s, new LinearLayout.LayoutParams(dp(act, 12), 1));
        }
        head.addView(title(act, same ? a.name() : act.getString(stopped ? R.string.agent_update_stopped_title
                : failed ? R.string.agent_update_failed_title : R.string.agent_update_done, a.name()), 20), weight1());
        c.addView(head, full());
        TextView t = text(act, stopped && !a.updateFrom.isEmpty() ? act.getString(R.string.agent_update_stays, a.name(), a.updateFrom)
                : stopped || failed || same || now.isEmpty() ? why : act.getString(R.string.agent_update_done_text, now), 15, TEXT2);
        c.addView(t, gap(act, 8));
        if (failed && !a.updateOutput.isEmpty()) {
            TextView o = title(act, act.getString(R.string.agent_update_show_output), 15);
            o.setTextColor(ACCENT_TEXT);
            o.setGravity(Gravity.CENTER_VERTICAL);
            o.setMinHeight(dp(act, 48));
            o.setBackgroundResource(ripple(act, false));
            o.setOnClickListener(v -> messageSheet(act, act.getString(R.string.agent_update_output, a.name()), a.updateOutput, null, false, null));
            c.addView(o, full());
        }
        Button close = quiet(act, act.getString(R.string.common_close));
        close.setOnClickListener(v -> {
            // (read here: the chats' line needn't say it again; after an update it says which models came with it)
            if ((stopped || failed) && AgentUpdates.showing(a.agent) && AgentUpdates.over) {
                AgentUpdates.close();
                Account.changedNow();
            }
            d.dismiss();
        });
        if (failed) {
            Button again = button(act, act.getString(R.string.signin_try_again), true);
            again.setOnClickListener(v -> {
                d.dismiss();
                if (AgentUpdates.start(act, a.agent)) show(act, a.agent);
                else Toast.makeText(act, act.getString(R.string.agent_update_later, a.name()), Toast.LENGTH_LONG).show();
            });
            c.addView(buttons(act, close, again), gap(act, 12));
        } else {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48));
            p.topMargin = dp(act, 24);
            c.addView(close, p);
        }
    }

    private static Button quiet(Activity act, String s) {
        Button b = button(act, s, false);
        b.setBackground(rounded(act, CARD2, 24));
        return b;
    }

    private static LinearLayout buttons(Activity act, Button one, Button two) {
        LinearLayout r = row(act);
        r.addView(one, new LinearLayout.LayoutParams(0, dp(act, 48), 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(act, 48), 1);
        p.setMarginStart(dp(act, 10));
        r.addView(two, p);
        return r;
    }

    private static LinearLayout.LayoutParams gap(Activity act, int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(act, top);
        return p;
    }
}
