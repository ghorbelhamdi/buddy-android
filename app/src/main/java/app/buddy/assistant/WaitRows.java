package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Take back and Send now under each message the user added while the agent works, as long as the agent hasn't had it
 * (ChatHub.notePending): in the chat screen and the bubble. Send now stands under the last one, as it sends all that
 * wait. They were only in the menu of a long press, where few found them. Main thread.
 */
final class WaitRows {
    private static final class Row {
        LinearLayout view;
        Button back, now;
        Sessions.Session ses;
        Sessions.Msg msg;
    }

    private final Context c;
    /** The message box; null while another chat's card has it (the bubble has one for all): no Take back then. */
    private final Supplier<EditText> box;
    private final List<Row> rows = new ArrayList<>();

    WaitRows(Context c, Supplier<EditText> box) {
        this.c = c;
        this.box = box;
    }

    /** The chat is drawn anew. */
    void clear() {
        rows.clear();
    }

    /**
     * The message was just drawn at the end of the chat: its row under it, hidden until sync finds that it waits (a new
     * one is drawn a moment before the chat knows).
     */
    void under(LinearLayout messages, Sessions.Session ses, Sessions.Msg m) {
        if (ses == null || m.kind != Kind.USER || !ses.running || !ses.parent.isEmpty()) return;
        boolean last = !ses.messages.isEmpty() && ses.messages.get(ses.messages.size() - 1) == m;
        if (!last && m.noteLine == null) return; // (an earlier one, long with the agent)
        ChatHub hub = ChatHub.get(c);
        Row r = new Row();
        r.ses = ses;
        r.msg = m;
        r.view = new FitRow(c, 0);
        r.view.setGravity(Gravity.END);
        r.back = Ui.textAction(c, c.getString(R.string.chat_take_back), v -> {
            EditText to = box.get();
            if (to != null) ChatActivity.takeBack(c, hub, ses, m, to);
            else sync();
        });
        r.back.setTextColor(Ui.TEXT2);
        r.now = Ui.textAction(c, c.getString(R.string.chat_send_now), v -> {
            ChatActivity.sendNow(c, hub, ses, m);
            sync();
        });
        for (Button b : new Button[]{r.back, r.now}) {
            b.setMinHeight(Ui.dp(c, 44));
            b.setMinimumHeight(Ui.dp(c, 44));
            r.view.addView(b, Ui.wrap());
        }
        r.view.setVisibility(View.GONE);
        rows.add(r);
        messages.addView(r.view, Ui.full());
    }

    /**
     * Shows the rows of the messages that still wait. Each view is set once, to what it ends up as: one hidden for a
     * moment lost the finger's press and a screen reader's focus.
     */
    void sync() {
        if (rows.isEmpty()) return;
        ChatHub hub = ChatHub.get(c);
        Row last = null;
        for (Row r : rows) {
            // (stopped, by Stop or Send now: what waits is on its way already)
            boolean waits = hub.notePending(r.ses, r.msg) && !"stopped".equals(r.ses.outcome);
            r.view.setVisibility(waits ? View.VISIBLE : View.GONE);
            if (waits) last = r;
        }
        boolean can = last != null && hub.canSendNow(last.ses, last.msg), box = this.box.get() != null;
        for (Row r : rows) {
            r.now.setVisibility(r == last && can ? View.VISIBLE : View.GONE);
            r.back.setVisibility(box ? View.VISIBLE : View.GONE);
        }
    }
}
