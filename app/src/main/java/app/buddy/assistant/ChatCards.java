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
        b.setMinHeight(dp(c, 40));
        b.setMinimumHeight(dp(c, 40));
        b.setOnClickListener(v -> {
            String err = Triggers.recheck(c, ses);
            if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
        });
        return b;
    }

    /** Check again's place: as wide as its words, in the middle. */
    static LinearLayout.LayoutParams recheckParams(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 40));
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
        card.addView(text(c, c.getString(R.string.chat_interrupted, ses.brainName()), 14, TEXT));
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

    /** One line per message scheduled for later, into list: when and what (a tap on it goes to tap), and ✕ to cancel. */
    static void later(Context c, Sessions.Session ses, LinearLayout list, Consumer<Schedules.Later> tap) {
        for (Schedules.Later l : ses.later) {
            LinearLayout r = row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setBackground(rounded(c, CARD, 14));
            r.setPaddingRelative(dp(c, 12), 0, dp(c, 2), 0);
            r.addView(icon(c, R.drawable.ms_schedule, ACCENT_TEXT, 18));
            TextView t = text(c, c.getString(R.string.later_item, Schedules.when(c, l.at), l.text.replace('\n', ' ')), 13, TEXT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPaddingRelative(dp(c, 8), 0, dp(c, 4), 0);
            t.setOnClickListener(v -> tap.accept(l));
            r.addView(t, weight1());
            ImageButton x = iconButton(c, R.drawable.ms_close, c.getString(R.string.later_cancel), MUTED);
            x.setOnClickListener(v -> Schedules.cancelLater(c, ses, l.id));
            r.addView(x, new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)));
            LinearLayout.LayoutParams rp = full();
            rp.bottomMargin = dp(c, 6);
            list.addView(r, rp);
        }
    }
}
