package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

import static app.buddy.assistant.Ui.*;

/**
 * What shows over a chat's message box from the chat's state: a rule's Check again, the card of a run Android cut
 * off, Auto waiting for a free agent, and the messages scheduled for later. The chat screen's, drawn in the bubble too.
 */
final class ChatCards {
    private ChatCards() {
    }

    /** A notification rule's chat: "Check again" has the agent look at the conversation now (see Triggers.recheck). */
    static Button recheck(Context c, Sessions.Session ses) {
        Button b = button(c, c.getString(R.string.rules_recheck), false);
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setOnClickListener(v -> {
            String err = Triggers.recheck(c, ses);
            if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
        });
        return b;
    }

    /** Check again's place: as wide as its words, in the middle. */
    static LinearLayout.LayoutParams recheckParams(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 44));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.bottomMargin = dp(c, 8);
        return p;
    }

    /** Android closed Buddy while the chat's agent worked: Dismiss, or Continue from there. Null when it didn't. */
    static View interrupted(Context c, ChatHub hub, Sessions.Session ses) {
        if (!ses.interrupted || ses.running) return null;
        LinearLayout card = column(c);
        card.setBackground(rounded(c, CARD, 14));
        card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 10));
        card.addView(text(c, c.getString(R.string.chat_interrupted_note, ses.brainName()), 14, TEXT));
        LinearLayout btns = row(c);
        btns.setPaddingRelative(0, dp(c, 10), 0, 0);
        Button dismiss = button(c, c.getString(R.string.chat_interrupted_dismiss), false);
        dismiss.setOnClickListener(v -> hub.dismissInterrupted(ses));
        Button go = button(c, c.getString(R.string.chat_interrupted_continue), true);
        go.setOnClickListener(v -> {
            String err = hub.resume(ses);
            if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(c, 44), 1);
        btns.addView(dismiss, bp);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, dp(c, 44), 1);
        gp.setMarginStart(dp(c, 8));
        btns.addView(go, gp);
        card.addView(btns, full());
        return card;
    }

    /**
     * The agents wait while the user has the phone: why, and Continue. Null without such a pause, and in an app that shows
     * it over the other apps itself.
     */
    static View paused(Context c) {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen == null || screen.local() || !RunControl.paused() || RunControl.pausedForBrowser()) return null;
        LinearLayout card = row(c);
        card.setBackground(rounded(c, CARD, 14));
        card.setPaddingRelative(dp(c, 14), dp(c, 8), dp(c, 8), dp(c, 8));
        card.addView(text(c, c.getString(RunControl.pauseNote()), 14, TEXT), weight1());
        Button go = button(c, c.getString(R.string.browser_continue), true);
        go.setOnClickListener(v -> RunControl.resume());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 44));
        p.setMarginStart(dp(c, 10));
        card.addView(go, p);
        return card;
    }

    /** A chat on Auto waiting for a free agent: when Auto last tried, and Stop waiting. Null when it doesn't wait. */
    static View autoWait(Context c, ChatHub hub, Sessions.Session ses) {
        if (ses.autoWaitAt == 0 || ses.running || !Auto.applies(c, ses)) return null;
        LinearLayout card = column(c);
        card.setBackground(rounded(c, CARD, 14));
        card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 10));
        String said = c.getString(R.string.auto_waiting_card);
        if (ses.autoTriedAt > 0) said += " " + c.getString(R.string.auto_last_tried,
                android.text.format.DateFormat.getTimeFormat(c).format(new java.util.Date(ses.autoTriedAt)));
        card.addView(text(c, said, 14, TEXT));
        Button stop = button(c, c.getString(R.string.auto_stop_waiting), false);
        stop.setOnClickListener(v -> hub.stopWaiting(ses));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 44));
        sp.topMargin = dp(c, 10);
        card.addView(stop, sp);
        return card;
    }

    /**
     * A row per message scheduled for later, into list: when and what. A tap on it, or on its ✕, goes to tap: the
     * sheet with all of it and Cancel message, as one that is gone can't be brought back.
     */
    static void later(Context c, Sessions.Session ses, LinearLayout list, Consumer<Schedules.Later> tap) {
        for (Schedules.Later l : ses.later) {
            LinearLayout r = row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setBackground(rounded(c, CARD, 14));
            r.setPaddingRelative(dp(c, 12), 0, dp(c, 2), 0);
            r.addView(icon(c, R.drawable.ms_schedule, ACCENT_TEXT, 18));
            TextView t = text(c, c.getString(R.string.later_item, Schedules.when(c, l.at), l.text.replace('\n', ' ')), 13, TEXT);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPaddingRelative(dp(c, 8), dp(c, 8), dp(c, 4), dp(c, 8));
            r.setForeground(c.getDrawable(ripple(c, false)));
            r.setOnClickListener(v -> tap.accept(l));
            r.addView(t, weight1());
            ImageButton x = iconButton(c, R.drawable.ms_close, c.getString(cancelLabel(l)), MUTED);
            x.setOnClickListener(v -> tap.accept(l));
            r.addView(x, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
            LinearLayout.LayoutParams rp = full();
            rp.bottomMargin = dp(c, 6);
            list.addView(r, rp);
        }
    }

    static int cancelLabel(Schedules.Later l) {
        return l.remind ? R.string.later_cancel_reminder : R.string.later_cancel;
    }

    /**
     * A message or a reminder scheduled for later: when, all of its text, Close and the red Cancel. protect: from a
     * screen that agents can't touch (Settings → Scheduled).
     */
    static void laterSheet(android.app.Activity a, Sessions.Session ses, Schedules.Later l, boolean protect) {
        String when = Schedules.when(a, l.at);
        messageSheet(a, l.remind ? a.getString(R.string.schedules_reminder) + " · " + when : a.getString(R.string.later_title, when),
                l.text, a.getString(cancelLabel(l)), true, protect, () -> Schedules.cancelLater(a, ses, l.id));
    }
}
