package app.buddy.assistant;

import android.app.Activity;
import android.content.Intent;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The chats, in the phone's order: what works, what is pinned, what was last. */
public class WearChats extends WearScreen {
    private final List<WearRow> rows = new ArrayList<>();
    private LinearLayout list;
    private WearRow search;
    private String find = "";

    @Override
    void make() {
        rows.clear();
        list = list(30, 100, 42, 10);
        head(list, find.isEmpty() ? getText(R.string.wear_chats) : find);
        if (find.isEmpty()) {
            list.addView(new WearRow(this, getText(R.string.wear_new_chat)).icon(R.drawable.ms_add, WearUi.DARK).fill(WearUi.ORANGE, WearUi.DARK)
                    .to(() -> WearList.open(this, WearList.FRESH)));
        }
        boolean talks = WearMic.has(this) && link.state != null && link.state.talk;
        search = new WearRow(this, getText(find.isEmpty() ? R.string.wear_search : R.string.wear_all_chats))
                .icon(find.isEmpty() ? R.drawable.ms_search : R.drawable.ms_chat_bubble, WearUi.TEXT);
        search.to(find.isEmpty() ? () -> startActivityForResult(WearTalk.say(this, null, null).putExtra(WearTalk.FIND, true)
                .putExtra(WearTalk.HEAD, R.string.wear_search), 1) : () -> find(""));
        if (talks || !find.isEmpty()) list.addView(search);
        else search = null;
        update();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (result == Activity.RESULT_OK && data != null) find(data.getStringExtra(WearTalk.WORDS));
    }

    private void find(String words) {
        // (dictation likes to end with a full stop)
        find = words == null ? "" : words.replaceAll("[.!?\\u3002]+$", "").trim();
        remake();
    }

    private boolean fits(WearState.Chat x) {
        String all = (x.title + " " + x.preview + " " + x.name).toLowerCase(Locale.getDefault());
        for (String w : find.toLowerCase(Locale.getDefault()).split("\\s+")) if (!all.contains(w)) return false;
        return true;
    }

    @Override
    void state() {
        if (made() && bare && link.state != null) remake(); // (what this phone can do was missing)
        else if (made()) update();
    }

    /** Changes the rows that are there: with every step of an agent the phone sends the whole list again. */
    private void update() {
        if (link.state == null) return;
        int n = 0;
        for (WearState.Chat x : link.state.chats) {
            if (!find.isEmpty() && !fits(x)) continue;
            WearRow r;
            if (n < rows.size()) {
                r = rows.get(n);
            } else {
                r = new WearRow(this, "");
                rows.add(r);
                list.addView(r, search == null ? list.getChildCount() : list.indexOfChild(search));
            }
            n++;
            boolean asks = x.waiting;
            String under = asks ? x.status.isEmpty() ? getString(R.string.wear_waits) : x.status
                    : x.running ? x.status.isEmpty() ? getString(R.string.wear_working) : x.status : x.preview.isEmpty() ? x.ago : x.preview;
            r.title(x.title).tile(WearUi.letters(x.agent), x.color)
                    .sub(under, asks || x.running ? WearUi.ORANGE : x.unread ? WearUi.TEXT : WearUi.MUTED);
            r.to(() -> {
                WearState s = link.state;
                // (what a helper asks waits in this chat, too)
                boolean card = s != null && (s.card != null && s.card.chat.equals(x.id) || x.waiting && (s.card != null || s.phoneCard));
                if (card) startActivity(new Intent(this, WearCard.class));
                else WearChat.open(this, x.id);
            });
        }
        while (rows.size() > n) list.removeView(rows.remove(rows.size() - 1));
    }
}
