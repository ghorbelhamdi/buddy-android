package app.buddy.assistant;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * The agent's thinking as a row among a run's steps (a step whose Sessions.Msg has a thought), in the chat screen and
 * in the bubble's panel. While the agent thinks: "Thinking…" with a spinner, and the latest of its words under it as
 * they come. Then folded to one line, "Thought for 12 s"; a tap opens all of it, another folds it again (with "Show
 * thinking in full" on it starts open). A long press copies it. Drawn again from its message by sync (each change of
 * the chat), as it grows and when it folds.
 */
final class ThoughtRow {
    /** While it thinks, about this many of its last characters show: the row stays small as the thinking grows. */
    private static final int LIVE_TAIL = 400;

    final Sessions.Msg msg;
    final LinearLayout view;
    private final Context c;
    private final FrameLayout mark;
    private final TextView label, body;
    private final ImageView chevron;
    private boolean open;
    /** What is drawn: -1 nothing yet, 0 thinking, 1 folded, 2 open; and the words it was drawn with. */
    private int drawn = -1;
    private String drawnText;

    /** copied: says the text was copied (each screen has its own way). */
    ThoughtRow(Context c, Sessions.Msg msg, Runnable copied) {
        this.c = c;
        this.msg = msg;
        open = Prefs.thinkingOpen(c);
        view = column(c);
        view.setPaddingRelative(0, dp(c, 4), 0, dp(c, 4));
        LinearLayout head = row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        mark = new FrameLayout(c);
        head.addView(mark, new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16)));
        label = monoText(c, "", 12, TEXT);
        label.setPaddingRelative(dp(c, 8), 0, 0, 0);
        head.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        chevron = icon(c, R.drawable.ms_expand_more, MUTED, 16);
        head.addView(chevron);
        view.addView(head, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        body = text(c, "", 13, MUTED);
        body.setLineSpacing(0, 1.2f);
        body.setPaddingRelative(dp(c, 24), dp(c, 4), 0, 0); // (under the label, past the mark)
        view.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        view.setBackgroundResource(ripple(c, false));
        view.setOnClickListener(v -> {
            if (msg.thinking) return; // (it opens once it is over)
            setOpen(!open);
        });
        view.setOnLongClickListener(v -> {
            String t = msg.thought == null ? "" : msg.thought;
            if (t.isEmpty()) return false;
            c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", t));
            if (copied != null) copied.run();
            return true;
        });
        sync();
    }

    void setOpen(boolean o) {
        open = o;
        sync();
    }

    /** Draws it as its message is now: still growing, folded or open. */
    void sync() {
        String t = msg.thought == null ? "" : msg.thought;
        int state = msg.thinking ? 0 : open ? 2 : 1;
        if (state == drawn && (state == 1 || t.equals(drawnText))) return;
        if (state != drawn) {
            mark.removeAllViews();
            if (state == 0) {
                mark.addView(spinner(c, 14), new FrameLayout.LayoutParams(dp(c, 14), dp(c, 14), Gravity.CENTER));
            } else {
                mark.addView(icon(c, R.drawable.ms_auto_awesome, MUTED, 16),
                        new FrameLayout.LayoutParams(dp(c, 16), dp(c, 16), Gravity.CENTER));
            }
            chevron.setVisibility(state == 0 ? View.GONE : View.VISIBLE);
            chevron.setImageResource(state == 2 ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
        }
        String head = label(c, msg);
        label.setText(head);
        view.setContentDescription(head);
        if (state == 0) {
            body.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
            body.setText(t.length() > LIVE_TAIL ? "…" + t.substring(t.length() - LIVE_TAIL) : t);
        } else if (state == 2) {
            body.setVisibility(View.VISIBLE);
            body.setText(markdown(t, null)); // (a summary may have **headings**, as Codex writes them)
        } else {
            body.setVisibility(View.GONE);
        }
        drawn = state;
        drawnText = t;
    }

    /** Its one line: "Thinking…" while it thinks, then how long it thought. */
    static String label(Context c, Sessions.Msg m) {
        if (m.thinking) return c.getString(R.string.hub_thinking);
        long s = Math.round(m.thoughtMs / 1000.0);
        if (s < 1) return c.getString(R.string.chat_thought_moment);
        if (s < 60) return c.getString(R.string.chat_thought_secs, (int) s);
        return c.getString(R.string.chat_thought_mins, (int) Math.round(s / 60.0));
    }
}
