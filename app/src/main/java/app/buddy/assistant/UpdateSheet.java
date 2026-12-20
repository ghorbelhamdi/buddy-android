package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * An agent's update as it goes (Account.update): the chat's agent chip shows it with a ring, and a tap on the chip (or
 * Show progress on the agent's page) opens this sheet: the versions, a bar, its three steps with their times, the last
 * line it printed, Cancel and Hide. Hide only closes the sheet; the update goes on. Its steps come from what the
 * update prints between them (linux/buddy-update), not from a clock: the ring and the bar fill by step, and within one
 * creep slowly, never into the next one's share before it starts.
 */
final class UpdateSheet {
    private UpdateSheet() {
    }

    /** The update runs, or its last step (the agent's lists looked at again) does. */
    static boolean underWay(Account a) {
        if (a.updating) return true;
        // (that step ends when the agent's look does: a minute at most, should that look never come back)
        return a.updateStep == Account.MODELS && a.updateEndedAt == 0 && a.stepAt[Account.MODELS] != 0
                && SystemClock.elapsedRealtime() - a.stepAt[Account.MODELS] < 60_000;
    }

    /** How far it is, 0 to 1: a third a step. */
    static float progress(Account a) {
        if (!underWay(a)) return 1f;
        int s = Math.min(a.updateStep, Account.MODELS);
        long in = SystemClock.elapsedRealtime() - a.stepAt[s];
        // installing takes minutes, the others seconds: within a step up to 90% of its third, slower and slower
        double scale = s == Account.INSTALL ? 90_000 : 15_000;
        return (float) ((s + 0.9 * (1 - Math.exp(-Math.max(0, in) / scale))) / 3);
    }

    /** "m:ss" since it started (until it ended, once it did). */
    static String elapsed(Account a) {
        long end = underWay(a) || a.updateEndedAt == 0 ? SystemClock.elapsedRealtime() : a.updateEndedAt;
        return clock(end - a.stepAt[Account.INSTALL]);
    }

    private static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    /** Why Cancel can't stop it, or null when it can. */
    static String cantStop(Context c, Account a) {
        if (a.stopping()) return ""; // (Cancel was pressed: it is being stopped)
        if (!a.stoppable) return c.getString(R.string.agent_update_cant_stop, a.name());
        if (!a.updating || a.switching) return c.getString(R.string.agent_update_too_late);
        return null;
    }

    /** The ring in the agent chip: how far the update is. */
    static final class Ring extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float done;

        Ring(Context c) {
            super(c);
            for (Paint p : new Paint[]{track, arc}) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(c, 2));
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            track.setColor(Theme.withAlpha(ACCENT, 0x40));
            arc.setColor(ACCENT);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(float f) {
            if (Math.abs(f - done) < 0.002f) return;
            done = f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = track.getStrokeWidth() / 2;
            box.set(w, w, getWidth() - w, getHeight() - w);
            c.drawOval(box, track);
            c.drawArc(box, -90, 360 * done, false, arc);
        }
    }

    /** The sheet's bar: the same, in a line. */
    private static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float done;

        Bar(Context c) {
            super(c);
            track.setColor(Theme.withAlpha(ACCENT, 0x33));
            fill.setColor(ACCENT);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(float f) {
            done = f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = getHeight() / 2f;
            box.set(0, 0, getWidth(), getHeight());
            c.drawRoundRect(box, r, r, track);
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            float w = getWidth() * Math.max(0, Math.min(1, done));
            box.set(rtl ? getWidth() - w : 0, 0, rtl ? getWidth() : w, getHeight());
            c.drawRoundRect(box, r, r, fill);
        }
    }

    /** Opens the progress of the agent's update (nothing when none runs). */
    static void show(Activity act, String agent) {
        final Account a = Account.of(agent);
        if (!underWay(a)) return;
        final int gen = a.updateGen; // (its Cancel is for this update only)
        LinearLayout c = column(act);
        LinearLayout head = row(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(title(act, act.getString(R.string.agent_updating, a.name()), 18), weight1());
        TextView time = text(act, "", 14, MUTED);
        time.setFontFeatureSettings("tnum");
        head.addView(time);
        c.addView(head, full());
        TextView versions = text(act, "", 14, TEXT2);
        versions.setPaddingRelative(0, dp(act, 2), 0, 0);
        c.addView(versions, full());
        Bar bar = new Bar(act);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 4));
        bp.topMargin = dp(act, 14);
        bp.bottomMargin = dp(act, 6);
        c.addView(bar, bp);
        int[] names = {R.string.agent_update_step_install, R.string.agent_update_step_check, R.string.agent_update_step_models};
        final LinearLayout[] rows = new LinearLayout[3];
        final int[] drawn = {-2, -2, -2};
        for (int i = 0; i < 3; i++) {
            LinearLayout r = row(act);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(dp(act, 44));
            LinearLayout mark = new LinearLayout(act); // (its state's icon, drawn by tick)
            mark.setGravity(Gravity.CENTER);
            r.addView(mark, new LinearLayout.LayoutParams(dp(act, 20), dp(act, 20)));
            TextView label = text(act, act.getString(names[i]), 15, TEXT);
            label.setPaddingRelative(dp(act, 12), 0, 0, 0);
            r.addView(label, weight1());
            TextView t = text(act, "", 13, MUTED);
            t.setFontFeatureSettings("tnum");
            r.addView(t);
            rows[i] = r;
            c.addView(r, full());
        }
        TextView log = single(monoText(act, "", 12, MUTED));
        log.setEllipsize(TextUtils.TruncateAt.END);
        log.setBackground(rounded(act, BG, 12));
        log.setPaddingRelative(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(act, 8);
        c.addView(log, lp);
        TextView why = text(act, "", 13, MUTED);
        why.setPaddingRelative(0, dp(act, 10), 0, 0);
        c.addView(why, full());
        LinearLayout btns = row(act);
        Button cancel = button(act, act.getString(R.string.agent_update_cancel), false);
        cancel.setTextColor(ERR);
        cancel.setBackground(rounded(act, ERR_SOFT, 24));
        Button hide = button(act, act.getString(R.string.agent_update_hide), false);
        hide.setBackground(rounded(act, CARD2, 24));
        btns.addView(cancel, new LinearLayout.LayoutParams(0, dp(act, 48), 1));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, dp(act, 48), 1);
        hp.setMarginStart(dp(act, 10));
        btns.addView(hide, hp);
        LinearLayout.LayoutParams btp = full();
        btp.topMargin = dp(act, 14);
        c.addView(btns, btp);
        // (only the user stops an update: agents that may tap Buddy's screens can't press these)
        final Dialog d = bottomSheet(act, protect(c));
        hide.setOnClickListener(v -> d.dismiss());
        final Runnable[] tick = new Runnable[1];
        final boolean[] asked = {false}; // (Cancel pressed, its answer not back yet)
        tick[0] = () -> {
            if (!d.isShowing()) return;
            if (!underWay(a)) {
                d.dismiss();
                return;
            }
            long now = SystemClock.elapsedRealtime();
            time.setText(elapsed(a));
            versions.setText(a.updateFrom.isEmpty() || a.updateTarget.isEmpty() ? a.updateFrom
                    : a.updateFrom + " → " + a.updateTarget);
            versions.setVisibility(a.updateFrom.isEmpty() ? View.GONE : View.VISIBLE);
            bar.set(progress(a));
            int step = a.updating ? Math.min(a.updateStep, Account.CHECK) : Account.MODELS;
            for (int i = 0; i < 3; i++) {
                int state = i < step ? 1 : i == step ? 0 : -1; // done, under way, to come
                LinearLayout r = rows[i];
                if (drawn[i] != state) {
                    drawn[i] = state;
                    LinearLayout mark = (LinearLayout) r.getChildAt(0);
                    mark.removeAllViews();
                    if (state == 1) mark.addView(icon(act, R.drawable.ms_check, OK, 18));
                    else if (state == 0) mark.addView(spinner(act, 18));
                    else {
                        View o = new View(act);
                        o.setBackground(outlined(act, 0x00000000, 8, MUTED, 2));
                        mark.addView(o, new LinearLayout.LayoutParams(dp(act, 16), dp(act, 16)));
                    }
                    ((TextView) r.getChildAt(1)).setTextColor(state == 0 ? TEXT : state == 1 ? TEXT2 : MUTED);
                }
                long from = a.stepAt[i], to = i < 2 ? a.stepAt[i + 1] : a.updateEndedAt;
                // (a step it went past without stopping at, Checking after a failed install, shows no time)
                ((TextView) r.getChildAt(2)).setText(state == 0 ? clock(now - from)
                        : state == 1 && from != 0 && to >= from ? clock(to - from) : "");
            }
            log.setText(a.updateLine);
            log.setVisibility(a.updateLine.isEmpty() ? View.GONE : View.VISIBLE);
            String no = asked[0] ? "" : cantStop(act, a);
            cancel.setEnabled(no == null);
            cancel.setAlpha(no == null ? 1f : 0.4f);
            why.setText(no == null ? "" : no);
            why.setVisibility(no == null || no.isEmpty() ? View.GONE : View.VISIBLE);
            c.removeCallbacks(tick[0]);
            c.postDelayed(tick[0], 500);
        };
        cancel.setOnClickListener(v -> {
            // (at once: the stop itself looks through the phone's processes, off this thread)
            asked[0] = true;
            cancel.setEnabled(false);
            cancel.setAlpha(0.4f);
            a.stopUpdate(gen, ok -> {
                asked[0] = false;
                if (ok) d.dismiss();
                else tick[0].run(); // (too late after all: it says why)
            });
        });
        d.setOnDismissListener(x -> c.removeCallbacks(tick[0]));
        d.show();
        tick[0].run();
    }
}
